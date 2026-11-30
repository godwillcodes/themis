package codes.godwill.themis.digest

import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.data.keys.SecretWrapper
import codes.godwill.themis.digest.key.ApiKeyBusy
import codes.godwill.themis.digest.key.ApiKeyKeystoreWrapper
import codes.godwill.themis.digest.key.ApiKeyRules
import codes.godwill.themis.digest.key.ApiKeyStore
import codes.godwill.themis.digest.key.ApiKeyUnavailable
import codes.godwill.themis.digest.key.KeyEntryProblem
import codes.godwill.themis.testing.SoftwareWrapper
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.file.Files
import java.security.KeyStoreException
import java.security.ProviderException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The API key store, with a software AES-GCM wrapper standing in for the Android Keystore (Robolectric has none). */
@RunWith(AndroidJUnit4::class)
class ApiKeyStoreTest {

    private val folder = Files.createTempDirectory("themis-api-key").toFile()
    private val file = folder.resolve(ApiKeyStore.FILE_NAME)
    private val wrapper = SoftwareWrapper()

    /** A made-up key of the right shape. */
    private val key = "sk-ant-api03-TESTKEY0000000000000000000000000000"

    @Test fun `a saved key reads back the same from a later instance`() {
        val store = ApiKeyStore(file, wrapper)
        assertFalse(store.hasKey())
        assertNull(store.save(key.toCharArray()))
        assertTrue(store.hasKey())
        assertEquals(ApiKey(key), ApiKeyStore(file, wrapper).read())
    }

    @Test fun `spaces and line breaks around a pasted key are trimmed`() {
        val store = ApiKeyStore(file, wrapper)
        assertNull(store.save("  \n$key\t ".toCharArray()))
        assertEquals(ApiKey(key), store.read())
    }

    @Test fun `the file holds the key only encrypted`() {
        ApiKeyStore(file, wrapper).save(key.toCharArray())
        val stored = String(file.readBytes(), Charsets.ISO_8859_1)
        assertFalse(stored.contains("sk-ant"))
        assertFalse(stored.contains("TESTKEY"))
        assertFalse(folder.resolve(ApiKeyStore.FILE_NAME + ".tmp").exists())
    }

    @Test fun `the typed characters are wiped once used, saved or refused`() {
        val typed = key.toCharArray()
        ApiKeyStore(file, wrapper).save(typed)
        assertTrue(typed.all { it == '\u0000' })
        val refused = "not a key".toCharArray()
        ApiKeyStore(file, wrapper).save(refused)
        assertTrue(refused.all { it == '\u0000' })
    }

    @Test fun `a key of the wrong shape is refused and nothing is written`() {
        val store = ApiKeyStore(file, wrapper)
        assertEquals(KeyEntryProblem.EMPTY, store.save("   ".toCharArray()))
        assertEquals(KeyEntryProblem.NOT_A_KEY, store.save("sk-ant-short".toCharArray()))
        assertEquals(KeyEntryProblem.NOT_A_KEY, store.save("sk-proj-0000000000000000000000000000".toCharArray()))
        assertEquals(KeyEntryProblem.NOT_A_KEY, store.save("sk-ant-api03-TEST KEY 0000000000000000".toCharArray()))
        assertEquals(KeyEntryProblem.NOT_A_KEY, store.save("sk-ant-api03-TESTKEY00000000000000é".toCharArray()))
        assertEquals(KeyEntryProblem.NOT_A_KEY, store.save(("sk-ant-" + "0".repeat(ApiKeyRules.MAX_LENGTH)).toCharArray()))
        assertFalse(store.hasKey())
        assertFalse(file.exists())
    }

    @Test fun `a keystore that cannot encrypt reports not saved and leaves no file`() {
        val broken = object : SecretWrapper {
            override fun wrap(plain: ByteArray): SecretWrapper.Wrapped = throw java.security.ProviderException("busy")
            override fun unwrap(wrapped: SecretWrapper.Wrapped): ByteArray = throw java.security.ProviderException("busy")
        }
        assertEquals(KeyEntryProblem.NOT_SAVED, ApiKeyStore(file, broken).save(key.toCharArray()))
        assertFalse(file.exists())
    }

    @Test fun `replacing a key keeps only the new one`() {
        val store = ApiKeyStore(file, wrapper)
        store.save(key.toCharArray())
        val second = key.replace("TESTKEY", "TESTTWO")
        store.save(second.toCharArray())
        assertEquals(ApiKey(second), store.read())
    }

    @Test fun `remove deletes the file and the wrapping key`() {
        var destroyed = 0
        val store = ApiKeyStore(file, wrapper) { destroyed++ }
        store.save(key.toCharArray())
        store.remove()
        assertFalse(store.hasKey())
        assertFalse(file.exists())
        assertNull(store.read())
        assertEquals(1, destroyed)
    }

    @Test fun `a file another key wrapped, or a damaged one, fails without naming anything`() {
        ApiKeyStore(file, wrapper).save(key.toCharArray())
        val error = assertFailsWith<ApiKeyUnavailable> { ApiKeyStore(file, SoftwareWrapper()).read() }
        assertFalse(error.message.orEmpty().contains("sk-ant"))
        assertNull(error.cause)

        file.writeBytes(byteArrayOf(1, 2, 3))
        assertFailsWith<ApiKeyUnavailable> { ApiKeyStore(file, wrapper).read() }
    }

    @Test fun `nothing prints the key`() {
        val store = ApiKeyStore(file, wrapper)
        store.save(key.toCharArray())
        val read = store.read()!!
        for (text in listOf(read.toString(), store.toString(), "$read", listOf(read).toString())) {
            assertFalse(text.contains("sk-ant"), text)
            assertFalse(text.contains("TESTKEY"), text)
        }
    }

    @Test fun `a keystore that is only busy keeps the key, and a tag that does not match does not`() {
        ApiKeyStore(file, wrapper).save(key.toCharArray())
        for (busy in listOf<Exception>(KeyStoreException("busy"), ProviderException("busy"), java.io.IOException("io"))) {
            val failing = object : SecretWrapper by wrapper {
                override fun unwrap(wrapped: SecretWrapper.Wrapped): ByteArray = throw busy
            }
            val error = assertFailsWith<ApiKeyBusy> { ApiKeyStore(file, failing).read() }
            assertNull(error.cause)
            assertTrue(file.exists())
        }
        val tampered = object : SecretWrapper by wrapper {
            override fun unwrap(wrapped: SecretWrapper.Wrapped): ByteArray = throw AEADBadTagException("tag")
        }
        assertFailsWith<ApiKeyUnavailable> { ApiKeyStore(file, tampered).read() }
        // And once the keystore answers again, the same file reads back.
        assertEquals(ApiKey(key), ApiKeyStore(file, wrapper).read())
    }

    @Test fun `a file with an IV of the wrong length is damaged for good`() {
        // Well formed but for an 8-byte IV, which the Android Keystore refuses with
        // InvalidAlgorithmParameterException: that must not read as "busy, keep it" for ever.
        val out = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(out).apply {
            write("TAK1".toByteArray(Charsets.US_ASCII))
            writeByte(8); write(ByteArray(8))
            writeShort(32); write(ByteArray(32))
        }
        file.writeBytes(out.toByteArray())
        val keystoreLike = object : SecretWrapper by wrapper {
            override fun unwrap(wrapped: SecretWrapper.Wrapped): ByteArray =
                if (wrapped.iv.size != 12) throw java.security.InvalidAlgorithmParameterException("iv") else wrapper.unwrap(wrapped)
        }
        assertFailsWith<ApiKeyUnavailable> { ApiKeyStore(file, keystoreLike).read() }
    }

    private fun softwareKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test fun `the wrapper binds its own associated data into every tag`() {
        val secret = softwareKey()
        val plain = key.toByteArray(Charsets.UTF_8)
        val sealed = ApiKeyKeystoreWrapper.seal(secret, plain)
        assertContentEquals(plain, ApiKeyKeystoreWrapper.open(secret, sealed))
        fun decrypt(aad: ByteArray?): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, sealed.iv))
            aad?.let(::updateAAD)
            doFinal(sealed.ciphertext)
        }
        // The exact associated data opens it; none, or any other, does not.
        assertContentEquals(plain, decrypt("themis.anthropic-api-key.v1".toByteArray(Charsets.US_ASCII)))
        assertFailsWith<AEADBadTagException> { decrypt(null) }
        assertFailsWith<AEADBadTagException> { decrypt("themis.message-key.v1".toByteArray(Charsets.US_ASCII)) }
        // And a ciphertext made without it never opens as the API key.
        val plainCipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secret) }
        val noAad = SecretWrapper.Wrapped(plainCipher.iv, plainCipher.doFinal(plain))
        assertFailsWith<AEADBadTagException> { ApiKeyKeystoreWrapper.open(secret, noAad) }
        val iv = sealed.iv.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertFailsWith<AEADBadTagException> { ApiKeyKeystoreWrapper.open(secret, SecretWrapper.Wrapped(iv, sealed.ciphertext)) }
    }

    @Test fun `a StrongBox that fails in any way falls back to the ordinary keystore`() {
        for (failure in listOf<Exception>(ProviderException("no StrongBox"), KeyStoreException("StrongBox busy"))) {
            val attempts = mutableListOf<Boolean>()
            var discarded = 0
            val made = ApiKeyKeystoreWrapper.createWithFallback("alias", { _, strongBox ->
                attempts += strongBox
                if (strongBox) throw failure
                softwareKey()
            }) { discarded++ }
            assertEquals(listOf(true, false), attempts)
            assertEquals(1, discarded)
            assertEquals("AES", made.algorithm)
        }
        val attempts = mutableListOf<Boolean>()
        ApiKeyKeystoreWrapper.createWithFallback("alias", { _, strongBox -> attempts += strongBox; softwareKey() }) {}
        assertEquals(listOf(true), attempts, "StrongBox is used when it works")
    }
}
