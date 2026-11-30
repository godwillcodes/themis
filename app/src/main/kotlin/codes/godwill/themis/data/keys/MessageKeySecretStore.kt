package codes.godwill.themis.data.keys

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import kotlinx.coroutines.CancellationException
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The secret cannot be read. Never answered by making a new one, which would change every key. */
class KeySecretUnavailable(val reason: String) : Exception("The message-key secret is unavailable: $reason")

/** Gives the message-key secret, or throws [KeySecretUnavailable]. */
fun interface SecretSource {
    fun secret(): ByteArray
}

/**
 * A [SecretSource] whose secret can be set to one restored from the owner's label backup. Only
 * [codes.godwill.themis.ingest.Ingestor] changes it, and only when no stored message would be
 * lost or mixed with keys made by another secret.
 *
 * The change is in two steps so that a crash never leaves the secret and the database
 * disagreeing: [stage] saves the new secret beside the current one, the database records the new
 * secret's fingerprint in a transaction, and only then [promote] makes it current. On the next
 * start a staged secret whose fingerprint the database holds is promoted, and any other is
 * discarded (see Ingestor), so whichever step a crash interrupts, the two agree again.
 */
interface ReplaceableSecret : SecretSource {
    /** Saves [secret] as the secret from now on ([stage] then [promote]). Throws [KeySecretUnavailable]; the old one then stays. */
    fun replace(secret: ByteArray)

    /** Saves [secret], wrapped, beside the current secret, which stays in use. Replaces an earlier staged one. Throws [KeySecretUnavailable]. */
    fun stage(secret: ByteArray)

    /** The fingerprint of the staged secret; null when none is staged. A staged secret that cannot be read is discarded. */
    fun stagedFingerprint(): String?

    /** Makes the staged secret the current one, in one rename. Throws [KeySecretUnavailable] when there is none or it cannot be read. */
    fun promote()

    /** Forgets the staged secret, if any. */
    fun discardStaged()
}

/** Encrypts and decrypts a small secret with a key that never leaves secure hardware. */
interface SecretWrapper {
    class Wrapped(val iv: ByteArray, val ciphertext: ByteArray)

    fun wrap(plain: ByteArray): Wrapped
    fun unwrap(wrapped: Wrapped): ByteArray
}

/**
 * The secret behind every message key (see core KeyMaker).
 *
 * Generated once with [SecureRandom], wrapped by an Android Keystore AES-GCM key, and kept in a
 * file in no-backup storage ([Context.getNoBackupFilesDir]), which neither cloud backup nor
 * device transfer ever copies. If the file exists but cannot be read, this fails rather than
 * making a new secret: a new secret would give every message a new key, so a rescan would count
 * each transaction twice and orphan every label.
 */
class MessageKeySecretStore(
    /** Where the wrapped secret is kept. */
    val file: File,
    private val wrapper: SecretWrapper,
    private val random: SecureRandom = SecureRandom(),
) : ReplaceableSecret {

    @Volatile private var cached: ByteArray? = null

    /**
     * Every failure comes out as [KeySecretUnavailable]: a Keystore that is busy or broken
     * (ProviderException, KeyStoreException and the like), a folder that cannot be written, or a
     * file that cannot be read. Callers handle one exception type and never see a raw error.
     */
    @Synchronized
    override fun secret(): ByteArray {
        cached?.let { return it.copyOf() }
        val secret = try {
            if (file.exists()) read() else create()
        } catch (error: KeySecretUnavailable) {
            throw error
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // The class name only: a message could name a path or a key alias.
            throw KeySecretUnavailable("unexpected ${error::class.simpleName}")
        }
        cached = secret
        return secret.copyOf()
    }

    private fun read(from: File = file): ByteArray {
        val wrapped = try {
            DataInputStream(from.inputStream().buffered()).use { input ->
                val magic = ByteArray(MAGIC.size).also { input.readFully(it) }
                if (!magic.contentEquals(MAGIC)) throw KeySecretUnavailable("unrecognised file")
                val iv = ByteArray(input.readUnsignedByte()).also { input.readFully(it) }
                val ciphertext = ByteArray(input.readUnsignedShort()).also { input.readFully(it) }
                if (input.read() != -1) throw KeySecretUnavailable("unrecognised file")
                SecretWrapper.Wrapped(iv, ciphertext)
            }
        } catch (error: IOException) {
            throw KeySecretUnavailable("file unreadable (${error::class.simpleName})")
        }
        val secret = try {
            wrapper.unwrap(wrapped)
        } catch (error: KeySecretUnavailable) {
            throw error
        } catch (error: Exception) {
            throw KeySecretUnavailable("cannot unwrap (${error::class.simpleName})")
        }
        if (secret.size != SECRET_BYTES) throw KeySecretUnavailable("wrong length")
        return secret
    }

    private fun create(): ByteArray = ByteArray(SECRET_BYTES).also { random.nextBytes(it) }.also(::save)

    /** Where a secret waits between [stage] and [promote]: beside the secret, in no-backup storage too. */
    val stagedFile: File get() = File(file.parentFile, file.name + ".staged")

    @Synchronized
    override fun replace(secret: ByteArray) {
        if (secret.size != SECRET_BYTES) throw KeySecretUnavailable("wrong length")
        stageChecked(secret)
        promote()
    }

    @Synchronized
    override fun stage(secret: ByteArray) {
        if (secret.size != SECRET_BYTES) throw KeySecretUnavailable("wrong length")
        stageChecked(secret)
    }

    private fun stageChecked(secret: ByteArray) = failingAsUnavailable { save(secret.copyOf(), stagedFile) }

    @Synchronized
    override fun stagedFingerprint(): String? {
        if (!stagedFile.exists()) return null
        val staged = try {
            failingAsUnavailable { read(stagedFile) }
        } catch (_: KeySecretUnavailable) {
            stagedFile.delete()
            return null
        }
        return fingerprint(staged)
    }

    @Synchronized
    override fun promote() {
        val staged = failingAsUnavailable { if (stagedFile.exists()) read(stagedFile) else throw KeySecretUnavailable("nothing staged") }
        if (!stagedFile.renameTo(file)) throw KeySecretUnavailable("cannot promote")
        cached = staged
    }

    @Synchronized
    override fun discardStaged() {
        stagedFile.delete()
    }

    private fun <T> failingAsUnavailable(block: () -> T): T = try {
        block()
    } catch (error: KeySecretUnavailable) {
        throw error
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        throw KeySecretUnavailable("unexpected ${error::class.simpleName}")
    }

    /** Wraps [secret] and writes it through a temporary file renamed into place, so a reader sees the old file or the new one. */
    private fun save(secret: ByteArray, target: File = file) {
        val wrapped = wrapper.wrap(secret)
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, target.name + ".tmp")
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
            throw KeySecretUnavailable("cannot save (${error::class.simpleName})")
        }
        if (!temp.renameTo(target)) {
            temp.delete()
            throw KeySecretUnavailable("cannot save")
        }
    }

    companion object {
        const val SECRET_BYTES = 32
        const val FILE_NAME = "message-key-secret.v1"
        private val MAGIC = "TMK1".toByteArray(Charsets.US_ASCII)

        fun forDevice(context: Context): MessageKeySecretStore =
            MessageKeySecretStore(File(context.noBackupFilesDir, FILE_NAME), AndroidKeystoreWrapper())

        /**
         * A short, irreversible fingerprint of a secret, stored with the database so that a scan
         * with a different secret (for example after the secret file was lost) is refused
         * instead of storing every message a second time under new keys.
         */
        fun fingerprint(secret: ByteArray): String {
            val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
            return mac.doFinal("themis.key-fingerprint.v1".toByteArray(Charsets.US_ASCII))
                .take(16).joinToString("") { "%02x".format(it) }
        }
    }
}

/**
 * Wraps with an AES-256-GCM key in the Android Keystore, in StrongBox where the phone has it.
 * The key is not bound to the screen being unlocked, because new messages are read in the
 * background while the phone is locked.
 */
class AndroidKeystoreWrapper(private val alias: String = "themis.message-key-wrap.v1") : SecretWrapper {

    override fun wrap(plain: ByteArray): SecretWrapper.Wrapped {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key(createIfMissing = true))
        cipher.updateAAD(AAD)
        val ciphertext = cipher.doFinal(plain)
        return SecretWrapper.Wrapped(cipher.iv, ciphertext)
    }

    override fun unwrap(wrapped: SecretWrapper.Wrapped): ByteArray {
        val key = key(createIfMissing = false) ?: throw KeySecretUnavailable("keystore key missing")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, wrapped.iv))
        cipher.updateAAD(AAD)
        return cipher.doFinal(wrapped.ciphertext)
    }

    private fun key(createIfMissing: Boolean): SecretKey? {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        if (!createIfMissing) return null
        return try {
            generate(strongBox = true)
        } catch (_: StrongBoxUnavailableException) {
            generate(strongBox = false)
        }
    }

    private fun generate(strongBox: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setIsStrongBoxBacked(strongBox)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).apply { init(spec) }.generateKey()
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
        val AAD = "themis.message-key-secret.v1".toByteArray(Charsets.US_ASCII)
    }
}
