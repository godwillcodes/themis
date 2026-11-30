package codes.godwill.themis.digest

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import codes.godwill.themis.data.keys.SecretWrapper
import codes.godwill.themis.digest.key.ApiKeyKeystoreWrapper
import codes.godwill.themis.digest.key.ApiKeyStore
import codes.godwill.themis.digest.key.ApiKeyUnavailable
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import javax.crypto.AEADBadTagException

/**
 * The API key's wrapper against the phone's real Android Keystore, which Robolectric does not
 * have. Runs on a phone or an emulator only (connectedConnectedDebugAndroidTest), under its own
 * alias, so it never touches the app's key. A made-up key only.
 */
@RunWith(AndroidJUnit4::class)
class ApiKeyKeystoreTest {

    private val alias = "themis.api-key-wrap.instrumented-test"
    private val wrapper = ApiKeyKeystoreWrapper(alias)
    private val folder: File = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir.resolve("api-key-test")
    private val key = "sk-ant-api03-TESTKEY0000000000000000000000000000"

    @After fun tidy() {
        runCatching { wrapper.destroy() }
        folder.deleteRecursively()
    }

    @Test fun roundTrip() {
        val plain = key.toByteArray(Charsets.UTF_8)
        val wrapped = wrapper.wrap(plain)
        assertEquals(12, wrapped.iv.size)
        assertFalse(String(wrapped.ciphertext, Charsets.ISO_8859_1).contains("TESTKEY"))
        assertArrayEquals(plain, wrapper.unwrap(wrapped))

        val store = ApiKeyStore(folder.resolve(ApiKeyStore.FILE_NAME), wrapper, wrapper::destroy)
        assertNull(store.save(key.toCharArray()))
        assertEquals(ApiKey(key), store.read())
    }

    @Test fun tamperedIvOrCiphertextFails() {
        val wrapped = wrapper.wrap(key.toByteArray(Charsets.UTF_8))
        val iv = wrapped.iv.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        expectBadTag { wrapper.unwrap(SecretWrapper.Wrapped(iv, wrapped.ciphertext)) }
        val ciphertext = wrapped.ciphertext.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        expectBadTag { wrapper.unwrap(SecretWrapper.Wrapped(wrapped.iv, ciphertext)) }
    }

    @Test fun otherAssociatedDataFails() {
        // Made under the same keystore key but with no associated data: must not open as the API key.
        val plain = key.toByteArray(Charsets.UTF_8)
        wrapper.wrap(plain) // creates the keystore key
        val keyStore = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val secret = keyStore.getKey(alias, null) as javax.crypto.SecretKey
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding").apply { init(javax.crypto.Cipher.ENCRYPT_MODE, secret) }
        val noAad = SecretWrapper.Wrapped(cipher.iv, cipher.doFinal(plain))
        expectBadTag { wrapper.unwrap(noAad) }
    }

    @Test fun destroyedKeyIsUnavailable() {
        val store = ApiKeyStore(folder.resolve(ApiKeyStore.FILE_NAME), wrapper, wrapper::destroy)
        assertNull(store.save(key.toCharArray()))
        wrapper.destroy()
        try {
            store.read()
            fail("a key wrapped by a destroyed keystore key was read")
        } catch (_: ApiKeyUnavailable) {
            // Expected: the file can never be read again, so the caller may delete it.
        }
        store.remove()
        assertFalse(store.hasKey())
        assertTrue(!folder.resolve(ApiKeyStore.FILE_NAME).exists())
    }

    private fun expectBadTag(block: () -> Unit) {
        try {
            block()
            fail("a changed IV, ciphertext or associated data was accepted")
        } catch (_: AEADBadTagException) {
            // Expected.
        }
    }
}
