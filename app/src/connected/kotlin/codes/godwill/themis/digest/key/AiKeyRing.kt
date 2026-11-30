package codes.godwill.themis.digest.key

import android.content.Context
import android.security.keystore.KeyPermanentlyInvalidatedException
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonValue
import codes.godwill.themis.data.keys.SecretWrapper
import codes.godwill.themis.digest.ApiKey
import codes.godwill.themis.digest.DigestStorage
import kotlinx.coroutines.CancellationException
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException

/**
 * Who a key is for. Only Anthropic now; the field is stored with every key so another provider
 * can be added later without moving any data.
 */
enum class AiProvider(val id: String, val displayName: String) {
    ANTHROPIC("anthropic", "Anthropic"),
    ;

    companion object {
        fun byId(id: String?): AiProvider? = entries.firstOrNull { it.id == id }
    }
}

/**
 * One saved key, as the app may show it: the owner's name for it and a [hint] (the key's public
 * prefix and its last four characters). Never the key itself.
 */
data class AiKeyInfo(val id: String, val name: String, val provider: AiProvider, val hint: String, val addedAtMs: Long) {
    override fun toString(): String = "AiKeyInfo(provider=$provider, hidden)"
}

/** Every saved key, oldest first, and which one is used. */
data class AiKeyList(val keys: List<AiKeyInfo>, val activeId: String?) {
    val active: AiKeyInfo? get() = keys.firstOrNull { it.id == activeId }

    override fun toString(): String = "AiKeyList(keys=${keys.size})"

    companion object {
        val EMPTY = AiKeyList(emptyList(), null)
    }
}

/** AES-GCM with associated data, so each key's ciphertext opens only as that key. */
interface AeadWrapper {
    fun seal(plain: ByteArray, aad: ByteArray): SecretWrapper.Wrapped
    fun open(wrapped: SecretWrapper.Wrapped, aad: ByteArray): ByteArray
}

/** The owner's AI keys. Blocking: the controller and the morning worker call it off the main thread. */
interface AiKeyVault {
    fun list(): AiKeyList

    /**
     * Saves [typed] (trimmed) under [name] (a default name when blank) and makes it the active
     * key, then wipes the array. Null when saved.
     */
    fun add(name: String?, typed: CharArray, provider: AiProvider = AiProvider.ANTHROPIC): KeyEntryProblem?

    /**
     * The key [id], or null when no key has that id. Throws [ApiKeyUnavailable] when it is saved
     * but can never be read (only then may the caller remove it), and [ApiKeyBusy] when it could
     * not be read just now.
     */
    fun read(id: String): ApiKey?

    fun rename(id: String, name: String): Boolean

    fun setActive(id: String): Boolean

    /** Forgets key [id]: its file, and with the last key the keystore key that wrapped them all. */
    fun remove(id: String)
}

/**
 * Several named keys, each encrypted on its own in no-backup storage ([Context.getNoBackupFilesDir],
 * which backup and device transfer never copy), under one AES-256-GCM key in the Android Keystore.
 * Each key's file has its own random IV, and its associated data names its id, so a file copied
 * over another's never opens. The list (ids, names, providers, hints, which is active) is a small
 * JSON file beside them, holding no key.
 *
 * A key saved by the single-key build before ([legacy], "anthropic-api-key.v1") is moved in once as
 * "My key", under the same keystore key, and its old file deleted.
 */
class AiKeyRing(
    private val dir: File,
    private val aead: AeadWrapper,
    private val legacy: ApiKeyStore? = null,
    private val legacyFile: File? = null,
    private val destroyWrappingKey: () -> Unit = {},
    private val random: SecureRandom = SecureRandom(),
    private val clock: () -> Long = System::currentTimeMillis,
) : AiKeyVault {

    private class Index(val keys: List<AiKeyInfo>, val activeId: String?, val migrated: Boolean)

    private val indexFile get() = File(dir, DigestStorage.KEYS_INDEX)

    private fun entryFile(id: String) = File(dir, DigestStorage.KEY_ENTRY_PREFIX + id + DigestStorage.KEY_ENTRY_SUFFIX)

    @Synchronized
    override fun list(): AiKeyList {
        val index = migrate(load())
        return AiKeyList(index.keys, index.activeId)
    }

    @Synchronized
    override fun add(name: String?, typed: CharArray, provider: AiProvider): KeyEntryProblem? {
        var start = 0
        var end = typed.size
        while (start < end && typed[start].isWhitespace()) start++
        while (end > start && typed[end - 1].isWhitespace()) end--
        val trimmed = CharBuffer.wrap(typed, start, end - start)
        ApiKeyRules.check(trimmed)?.let { typed.fill('\u0000'); return it }
        val index = migrate(load())
        if (index.keys.size >= MAX_KEYS) {
            typed.fill('\u0000')
            return KeyEntryProblem.TOO_MANY
        }
        // The hint first: encoding consumes the buffer.
        val hint = hintOf(trimmed)
        val bytes = Charsets.UTF_8.encode(trimmed).let { b -> ByteArray(b.remaining()).also { b.get(it) } }
        typed.fill('\u0000')
        return try {
            val id = newId(index)
            writeEntry(id, aead.seal(bytes, aadOf(id)))
            val info = AiKeyInfo(id, cleanName(name) ?: defaultName(index), provider, hint, clock())
            save(Index(index.keys + info, id, index.migrated))
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            KeyEntryProblem.NOT_SAVED
        } finally {
            bytes.fill(0)
        }
    }

    @Synchronized
    override fun read(id: String): ApiKey? {
        val index = load()
        if (index.keys.none { it.id == id }) return null
        val file = entryFile(id)
        // Listed but its file is gone: it can never be read again.
        if (!file.exists()) throw ApiKeyUnavailable()
        try {
            val wrapped = DataInputStream(file.inputStream().buffered()).use { input ->
                val magic = ByteArray(MAGIC.size).also { input.readFully(it) }
                if (!magic.contentEquals(MAGIC)) throw ApiKeyUnavailable()
                val iv = ByteArray(input.readUnsignedByte()).also { input.readFully(it) }
                if (iv.size != GCM_IV_BYTES) throw ApiKeyUnavailable()
                val ciphertext = ByteArray(input.readUnsignedShort()).also { input.readFully(it) }
                if (input.read() != -1) throw ApiKeyUnavailable()
                SecretWrapper.Wrapped(iv, ciphertext)
            }
            val plain = aead.open(wrapped, aadOf(id))
            try {
                val key = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(plain)).toString()
                if (ApiKeyRules.check(key) != null) throw ApiKeyUnavailable()
                return ApiKey(key)
            } finally {
                plain.fill(0)
            }
        } catch (error: ApiKeyUnavailable) {
            throw error
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: AEADBadTagException) {
            throw ApiKeyUnavailable()
        } catch (_: KeyPermanentlyInvalidatedException) {
            throw ApiKeyUnavailable()
        } catch (_: EOFException) {
            throw ApiKeyUnavailable()
        } catch (_: Exception) {
            // Busy keystore or a file that could not be opened: may pass, so the key is kept. Nothing about it leaves here.
            throw ApiKeyBusy()
        }
    }

    @Synchronized
    override fun rename(id: String, name: String): Boolean {
        val index = load()
        val clean = cleanName(name) ?: return false
        if (index.keys.none { it.id == id }) return false
        save(Index(index.keys.map { if (it.id == id) it.copy(name = clean) else it }, index.activeId, index.migrated))
        return true
    }

    @Synchronized
    override fun setActive(id: String): Boolean {
        val index = load()
        if (index.keys.none { it.id == id }) return false
        save(Index(index.keys, id, index.migrated))
        return true
    }

    @Synchronized
    override fun remove(id: String) {
        val index = load()
        val rest = index.keys.filter { it.id != id }
        // The list first, so a key half removed is never offered; then its file.
        val active = if (index.activeId == id) rest.lastOrNull()?.id else index.activeId
        save(Index(rest, active, index.migrated))
        entryFile(id).delete()
        File(dir, entryFile(id).name + DigestStorage.TEMP_SUFFIX).delete()
        if (rest.isEmpty()) {
            try {
                destroyWrappingKey()
            } catch (_: Exception) {
                // The files are gone, which is what matters; a wrapping key left behind protects nothing.
            }
        }
    }

    override fun toString(): String = "AiKeyRing(hidden)"

    /** Moves the single-key build's key in, once. A key that can never be read is dropped; a busy keystore waits for next time. */
    private fun migrate(index: Index): Index {
        val old = legacyFile ?: return index
        if (!old.exists()) return index
        if (index.migrated) {
            old.delete()
            return index
        }
        val key = try {
            legacy?.read()
        } catch (_: ApiKeyUnavailable) {
            null
        } catch (_: ApiKeyBusy) {
            return index
        } catch (_: Exception) {
            return index
        }
        var next = Index(index.keys, index.activeId, migrated = true)
        if (key != null && index.keys.size < MAX_KEYS) {
            val chars = key.value.toCharArray()
            val bytes = key.value.toByteArray(Charsets.UTF_8)
            try {
                val id = newId(index)
                writeEntry(id, aead.seal(bytes, aadOf(id)))
                val info = AiKeyInfo(id, MIGRATED_NAME, AiProvider.ANTHROPIC, hintOf(CharBuffer.wrap(chars)), clock())
                next = Index(index.keys + info, index.activeId ?: id, migrated = true)
            } catch (_: Exception) {
                return index
            } finally {
                chars.fill('\u0000')
                bytes.fill(0)
            }
        }
        save(next)
        old.delete()
        File(old.parentFile, old.name + DigestStorage.TEMP_SUFFIX).delete()
        return next
    }

    private fun load(): Index {
        val file = indexFile
        if (!file.exists()) return Index(emptyList(), null, migrated = false)
        // A list that cannot be opened just now throws (IOException): the keys are kept for next time.
        val text = file.readText(Charsets.UTF_8)
        return try {
            val root = Json.parse(text) as JsonValue.Obj
            val f = root.fields
            require((f["v"] as JsonValue.Num).text == "1")
            val keys = (f["keys"] as JsonValue.Arr).items.map { item ->
                val o = (item as JsonValue.Obj).fields
                fun s(n: String) = (o[n] as JsonValue.Str).value
                val id = s("id")
                require(ID.matches(id))
                AiKeyInfo(id, s("name"), requireNotNull(AiProvider.byId(s("provider"))), s("hint"), (o["added_ms"] as JsonValue.Num).text.toLong())
            }
            val active = (f["active"] as? JsonValue.Str)?.value?.takeIf { a -> keys.any { it.id == a } }
            Index(keys, active, (f["migrated"] as? JsonValue.Bool)?.value == true)
        } catch (_: Exception) {
            // A list that is damaged (not the JSON written here) lists nothing; the owner adds a key again. Files it no longer names are removed.
            dir.listFiles()?.filter { it.name.startsWith(DigestStorage.KEY_ENTRY_PREFIX) }?.forEach { it.delete() }
            file.delete()
            Index(emptyList(), null, migrated = true)
        }
    }

    private fun save(index: Index) {
        val keys = index.keys.map { k ->
            Json.obj(
                "id" to Json.str(k.id), "name" to Json.str(k.name), "provider" to Json.str(k.provider.id),
                "hint" to Json.str(k.hint), "added_ms" to Json.num(k.addedAtMs),
            )
        }
        val fields = linkedMapOf<String, JsonValue>("v" to Json.num(1), "keys" to JsonValue.Arr(keys), "migrated" to JsonValue.Bool(index.migrated))
        index.activeId?.let { fields["active"] = Json.str(it) }
        writeAtomically(indexFile, Json.render(JsonValue.Obj(fields)).toByteArray(Charsets.UTF_8))
    }

    private fun writeEntry(id: String, wrapped: SecretWrapper.Wrapped) {
        val bytes = ByteArrayOutputStream().also { out ->
            DataOutputStream(out).apply {
                write(MAGIC)
                writeByte(wrapped.iv.size)
                write(wrapped.iv)
                writeShort(wrapped.ciphertext.size)
                write(wrapped.ciphertext)
                flush()
            }
        }.toByteArray()
        writeAtomically(entryFile(id), bytes)
    }

    private fun writeAtomically(file: File, bytes: ByteArray) {
        dir.mkdirs()
        val temp = File(dir, file.name + DigestStorage.TEMP_SUFFIX)
        try {
            FileOutputStream(temp).use { stream ->
                stream.write(bytes)
                stream.fd.sync()
            }
        } catch (error: IOException) {
            temp.delete()
            throw error
        }
        if (!temp.renameTo(file)) {
            temp.delete()
            throw IOException("rename")
        }
    }

    private fun newId(index: Index): String {
        while (true) {
            val b = ByteArray(8).also { random.nextBytes(it) }
            val id = b.joinToString("") { Integer.toHexString(it.toInt() and 0xff).padStart(2, '0') }
            if (index.keys.none { it.id == id } && !entryFile(id).exists()) return id
        }
    }

    private fun defaultName(index: Index): String {
        if (index.keys.isEmpty()) return MIGRATED_NAME
        var n = index.keys.size + 1
        while (index.keys.any { it.name == "Key $n" }) n++
        return "Key $n"
    }

    companion object {
        const val MAX_KEYS = 10
        const val MAX_NAME = 30
        const val MIGRATED_NAME = "My key"
        private val MAGIC = "TAK2".toByteArray(Charsets.US_ASCII)
        private const val GCM_IV_BYTES = 12
        private val ID = Regex("[0-9a-f]{16}")

        /** Bound into each key's tag: its ciphertext opens only as key [id], never as another key or as anything else. */
        fun aadOf(id: String): ByteArray = "themis.ai-key.v1:$id".toByteArray(Charsets.US_ASCII)

        /**
         * What the owner sees of a key: its public prefix and its last four characters, "sk-ant-api03…ABCD".
         * A key shorter than 40 characters shows only "sk-ant-", so the hint never holds most of it.
         */
        fun hintOf(key: CharSequence): String {
            val last = key.subSequence(maxOf(0, key.length - 4), key.length).toString()
            val prefix = if (key.length >= 40) key.subSequence(0, 12).toString() else ApiKeyRules.PREFIX
            return "$prefix…$last"
        }

        /** A name the owner typed: one line, no control characters, at most [MAX_NAME] characters; null when blank. */
        fun cleanName(name: String?): String? = name
            ?.replace(Regex("[\\p{Cc}\\p{Cf}\\u2028\\u2029]"), " ")
            ?.replace(Regex("\\s+"), " ")?.trim()
            ?.take(MAX_NAME)?.trim()
            ?.takeIf { it.isNotEmpty() }

        private var device: AiKeyRing? = null

        /** One per process, so the page and the morning worker never write the list at once. */
        @Synchronized
        fun forDevice(context: Context): AiKeyRing = device ?: run {
            val app = context.applicationContext
            val wrapper = ApiKeyKeystoreWrapper()
            val legacyFile = File(app.noBackupFilesDir, DigestStorage.KEY_FILE)
            AiKeyRing(app.noBackupFilesDir, wrapper, ApiKeyStore(legacyFile, wrapper), legacyFile, wrapper::destroy).also { device = it }
        }
    }
}
