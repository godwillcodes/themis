package codes.godwill.themis.digest.key

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import codes.godwill.themis.data.keys.SecretWrapper
import codes.godwill.themis.digest.ApiKey
import codes.godwill.themis.digest.DigestStorage
import kotlinx.coroutines.CancellationException
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Why a key typed in was not saved. */
enum class KeyEntryProblem {
    EMPTY,

    /** Not the shape of an Anthropic API key ("sk-ant-..." in plain ASCII, no spaces). */
    NOT_A_KEY,

    /** The phone's keystore could not encrypt it, or the file could not be written. */
    NOT_SAVED,

    /** There are already [AiKeyRing.MAX_KEYS] keys. */
    TOO_MANY,
}

/**
 * Thrown when a saved key can never be read again: the file is damaged, its authentication tag
 * does not match, or the keystore key that wrapped it is gone. The key has to be entered again.
 * Names nothing.
 */
class ApiKeyUnavailable : Exception("The saved API key cannot be read.")

/**
 * Thrown when a saved key could not be read just now, for a reason that may pass: the keystore
 * was busy or refused the operation, or the file could not be opened. The key is kept. Names nothing.
 */
class ApiKeyBusy : Exception("The saved API key cannot be read just now.")

/** What the digest needs from the key store. Tests use a fake or a software wrapper. */
interface ApiKeyVault {
    fun hasKey(): Boolean

    /** Saves [typed] (trimmed), then wipes the array. Null when saved. */
    fun save(typed: CharArray): KeyEntryProblem?

    /**
     * The saved key, or null when none is saved. Throws [ApiKeyUnavailable] when one is saved but
     * can never be read (only then may the caller delete it), and [ApiKeyBusy] when it could not be
     * read just now.
     */
    fun read(): ApiKey?

    /** Forgets the key: the file and the keystore key that wrapped it. */
    fun remove()
}

/** The shape an Anthropic API key has. Checked before saving, so a mistyped paste is caught at once. */
object ApiKeyRules {
    const val PREFIX = "sk-ant-"
    const val MIN_LENGTH = 20
    const val MAX_LENGTH = 512

    fun check(key: CharSequence): KeyEntryProblem? = when {
        key.isEmpty() -> KeyEntryProblem.EMPTY
        key.length !in MIN_LENGTH..MAX_LENGTH -> KeyEntryProblem.NOT_A_KEY
        !key.startsWith(PREFIX) -> KeyEntryProblem.NOT_A_KEY
        key.any { it.code !in 0x21..0x7E } -> KeyEntryProblem.NOT_A_KEY
        else -> null
    }
}

/**
 * The single key of the first connected build, kept only to move it into [AiKeyRing] ("My key")
 * and to read it there once. New keys are saved by [AiKeyRing].
 *
 * The owner's Anthropic API key, encrypted with an AES-256-GCM key held in the Android Keystore
 * (StrongBox where the phone has one) and kept in a file in no-backup storage
 * ([Context.getNoBackupFilesDir]), which cloud backup and device transfer never copy; the
 * backup and data-extraction rules exclude every domain besides. Platform APIs only: Jetpack's
 * EncryptedSharedPreferences is deprecated (security-crypto 1.1.0) in favour of exactly this.
 *
 * The key is never shown again once saved, never written anywhere else, and held as a String
 * only while a call is made. [remove] deletes the file and the keystore key, so a copied file
 * could no longer be decrypted on this phone either.
 */
class ApiKeyStore(private val file: File, private val wrapper: SecretWrapper, private val destroyWrappingKey: () -> Unit = {}) : ApiKeyVault {

    @Synchronized
    override fun hasKey(): Boolean = file.exists()

    @Synchronized
    override fun save(typed: CharArray): KeyEntryProblem? {
        var start = 0
        var end = typed.size
        while (start < end && typed[start].isWhitespace()) start++
        while (end > start && typed[end - 1].isWhitespace()) end--
        val trimmed = CharBuffer.wrap(typed, start, end - start)
        ApiKeyRules.check(trimmed)?.let { typed.fill('\u0000'); return it }
        val bytes = Charsets.UTF_8.encode(trimmed).let { buffer -> ByteArray(buffer.remaining()).also { buffer.get(it) } }
        typed.fill('\u0000')
        return try {
            write(wrapper.wrap(bytes))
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
    override fun read(): ApiKey? {
        if (!file.exists()) return null
        try {
            val wrapped = DataInputStream(file.inputStream().buffered()).use { input ->
                val magic = ByteArray(MAGIC.size).also { input.readFully(it) }
                if (!magic.contentEquals(MAGIC)) throw ApiKeyUnavailable()
                val iv = ByteArray(input.readUnsignedByte()).also { input.readFully(it) }
                // AES-GCM's IV is 12 bytes; any other length is a damaged file, which no retry mends.
                if (iv.size != GCM_IV_BYTES) throw ApiKeyUnavailable()
                val ciphertext = ByteArray(input.readUnsignedShort()).also { input.readFully(it) }
                if (input.read() != -1) throw ApiKeyUnavailable()
                SecretWrapper.Wrapped(iv, ciphertext)
            }
            val plain = wrapper.unwrap(wrapped)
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
            // The tag does not match: a damaged file, another key's file, or changed associated data.
            throw ApiKeyUnavailable()
        } catch (_: KeyPermanentlyInvalidatedException) {
            throw ApiKeyUnavailable()
        } catch (_: java.io.EOFException) {
            // The file ends before its lengths say: damaged, never readable.
            throw ApiKeyUnavailable()
        } catch (_: Exception) {
            // The keystore was busy (KeyStoreException, ProviderException) or the file could not be
            // opened: may pass, so the key is kept. The class is dropped too: nothing about the key
            // or the file leaves this method.
            throw ApiKeyBusy()
        }
    }

    @Synchronized
    override fun remove() {
        File(file.parentFile, file.name + DigestStorage.TEMP_SUFFIX).delete()
        file.delete()
        try {
            destroyWrappingKey()
        } catch (_: Exception) {
            // The file is gone, which is what matters; a wrapping key left behind protects nothing.
        }
    }

    private fun write(wrapped: SecretWrapper.Wrapped) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + DigestStorage.TEMP_SUFFIX)
        try {
            FileOutputStream(temp).use { stream ->
                DataOutputStream(stream).apply {
                    write(MAGIC)
                    writeByte(wrapped.iv.size)
                    write(wrapped.iv)
                    writeShort(wrapped.ciphertext.size)
                    write(wrapped.ciphertext)
                    flush()
                }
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

    override fun toString(): String = "ApiKeyStore(hidden)"

    companion object {
        const val FILE_NAME = DigestStorage.KEY_FILE
        private val MAGIC = "TAK1".toByteArray(Charsets.US_ASCII)
        private const val GCM_IV_BYTES = 12

        fun forDevice(context: Context): ApiKeyStore {
            val wrapper = ApiKeyKeystoreWrapper()
            return ApiKeyStore(File(context.noBackupFilesDir, FILE_NAME), wrapper, wrapper::destroy)
        }
    }
}

/**
 * AES-256-GCM in the Android Keystore, its own key and its own associated data, apart from the
 * message-key wrapper. Not bound to the screen lock, like that one: the app lock decides who may
 * open the app, and a digest is only ever sent from inside it. On Android 15 and later the key is
 * usable only while the phone is unlocked ([KeyGenParameterSpec.Builder.setUnlockedDeviceRequired]);
 * see [generate] for why not earlier.
 *
 * StrongBox is tried first. A phone without it throws StrongBoxUnavailableException, and some
 * phones with it fail with another ProviderException or a KeyStoreException; either way the key
 * is made again in the ordinary keystore.
 */
class ApiKeyKeystoreWrapper(
    private val alias: String = DigestStorage.KEY_ALIAS,
    /** Makes the keystore key, StrongBox or not. Tests pass one that fails to check the fallback. */
    private val generator: (alias: String, strongBox: Boolean) -> SecretKey = ::generate,
) : SecretWrapper, AeadWrapper {

    override fun wrap(plain: ByteArray): SecretWrapper.Wrapped = seal(key(createIfMissing = true)!!, plain)

    /** [AiKeyRing]'s keys: the same keystore key, with each key's own associated data. */
    override fun seal(plain: ByteArray, aad: ByteArray): SecretWrapper.Wrapped = seal(key(createIfMissing = true)!!, plain, aad)

    override fun open(wrapped: SecretWrapper.Wrapped, aad: ByteArray): ByteArray {
        val key = key(createIfMissing = false) ?: throw ApiKeyUnavailable()
        return open(key, wrapped, aad)
    }

    override fun unwrap(wrapped: SecretWrapper.Wrapped): ByteArray {
        val key = key(createIfMissing = false) ?: throw ApiKeyUnavailable()
        return open(key, wrapped)
    }

    fun destroy() {
        KeyStore.getInstance(PROVIDER).apply { load(null) }.deleteEntry(alias)
    }

    private fun key(createIfMissing: Boolean): SecretKey? {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        if (!createIfMissing) return null
        return createWithFallback(alias, generator) { runCatching { store.deleteEntry(alias) } }
    }

    companion object {
        private const val PROVIDER = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128

        /** Bound into every tag, so a ciphertext made for anything else never opens as the API key. */
        val AAD: ByteArray get() = "themis.anthropic-api-key.v1".toByteArray(Charsets.US_ASCII)

        /** Encrypts [plain] under [key] with [AAD]. Separate from the keystore so a unit test can check the associated data. */
        internal fun seal(key: SecretKey, plain: ByteArray, aad: ByteArray = AAD): SecretWrapper.Wrapped {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            cipher.updateAAD(aad)
            return SecretWrapper.Wrapped(cipher.iv, cipher.doFinal(plain))
        }

        /** Decrypts what [seal] made. Throws AEADBadTagException if the ciphertext, the IV or the associated data differ. */
        internal fun open(key: SecretKey, wrapped: SecretWrapper.Wrapped, aad: ByteArray = AAD): ByteArray {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, wrapped.iv))
            cipher.updateAAD(aad)
            return cipher.doFinal(wrapped.ciphertext)
        }

        /**
         * StrongBox first, then the ordinary keystore if StrongBox fails in any way
         * (StrongBoxUnavailableException is a ProviderException). [discard] removes whatever the
         * failed attempt may have left under the alias before the second try.
         */
        internal fun createWithFallback(alias: String, generator: (String, Boolean) -> SecretKey, discard: () -> Unit): SecretKey =
            try {
                generator(alias, true)
            } catch (_: ProviderException) {
                discard()
                generator(alias, false)
            } catch (_: GeneralSecurityException) {
                discard()
                generator(alias, false)
            }

        private fun generate(alias: String, strongBox: Boolean): SecretKey {
            val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setIsStrongBoxBacked(strongBox)
                .apply {
                    // Usable only while the phone is unlocked. Available from API 28, but the
                    // reference page reports bugs with it on Android 12 to 14 and advises using it
                    // from Android 15 only; a key the keystore wrongly refuses would have to be
                    // entered again, so it is set from Android 15 (API 35).
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) setUnlockedDeviceRequired(true)
                }
                .build()
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).apply { init(spec) }.generateKey()
        }
    }
}
