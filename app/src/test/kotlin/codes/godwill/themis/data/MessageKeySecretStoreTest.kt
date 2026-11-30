package codes.godwill.themis.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.data.keys.KeySecretUnavailable
import codes.godwill.themis.data.keys.MessageKeySecretStore
import codes.godwill.themis.data.keys.SecretWrapper
import codes.godwill.themis.testing.SoftwareWrapper
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.file.Files
import java.security.ProviderException
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals

@RunWith(AndroidJUnit4::class)
class MessageKeySecretStoreTest {

    private val folder = Files.createTempDirectory("themis-keys").toFile()
    private val wrapper = SoftwareWrapper()

    @Test
    fun `the secret is made once and read back the same by every later instance`() {
        val file = folder.resolve("secret")
        val first = MessageKeySecretStore(file, wrapper).secret()
        assertEquals(MessageKeySecretStore.SECRET_BYTES, first.size)
        assertContentEquals(first, MessageKeySecretStore(file, wrapper).secret())
        assertContentEquals(first, MessageKeySecretStore(file, wrapper).secret())
    }

    @Test
    fun `the file holds the secret only in wrapped form`() {
        val file = folder.resolve("secret")
        val secret = MessageKeySecretStore(file, wrapper).secret()
        val stored = file.readBytes()
        assertFalse(stored.toList().windowed(secret.size).any { it == secret.toList() })
        assertFalse(folder.resolve("secret.tmp").exists())
    }

    @Test
    fun `two installs get different secrets`() {
        assertNotEquals(
            MessageKeySecretStore(folder.resolve("a"), wrapper).secret().toList(),
            MessageKeySecretStore(folder.resolve("b"), wrapper).secret().toList(),
        )
    }

    @Test
    fun `an unreadable file fails instead of making a new secret`() {
        val file = folder.resolve("secret")
        MessageKeySecretStore(file, wrapper).secret()
        val original = file.readBytes()

        assertFailsWith<KeySecretUnavailable> { MessageKeySecretStore(file, SoftwareWrapper()).secret() }
        assertContentEquals(original, file.readBytes(), "the file is left as it was")

        file.writeBytes(original.copyOf(original.size - 3))
        assertFailsWith<KeySecretUnavailable> { MessageKeySecretStore(file, wrapper).secret() }
        file.writeBytes(byteArrayOf(1, 2, 3))
        assertFailsWith<KeySecretUnavailable> { MessageKeySecretStore(file, wrapper).secret() }
    }

    @Test
    fun `every keystore or file failure comes out as KeySecretUnavailable`() {
        val busy = object : SecretWrapper {
            override fun wrap(plain: ByteArray): SecretWrapper.Wrapped = throw ProviderException("keystore busy")
            override fun unwrap(wrapped: SecretWrapper.Wrapped): ByteArray = throw IllegalStateException()
        }
        assertFailsWith<KeySecretUnavailable> { MessageKeySecretStore(folder.resolve("new"), busy).secret() }
        assertFalse(folder.resolve("new").exists(), "nothing half-made is left behind")

        val file = folder.resolve("secret")
        MessageKeySecretStore(file, wrapper).secret()
        assertFailsWith<KeySecretUnavailable> { MessageKeySecretStore(file, busy).secret() }

        // A folder that cannot be made: its parent is a file.
        val blocker = folder.resolve("blocker").apply { writeText("") }
        assertFailsWith<KeySecretUnavailable> { MessageKeySecretStore(blocker.resolve("secret"), wrapper).secret() }
        // A folder that exists but cannot be written (skipped where the user ignores permissions, as root does).
        val locked = folder.resolve("locked").apply { mkdirs(); setWritable(false) }
        try {
            if (locked.canWrite()) return
            assertFailsWith<KeySecretUnavailable> { MessageKeySecretStore(locked.resolve("secret"), wrapper).secret() }
            assertFalse(locked.resolve("secret.tmp").exists())
        } finally {
            locked.setWritable(true)
        }
    }

    @Test
    fun `on the phone the secret lives in no-backup storage`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(context.noBackupFilesDir, MessageKeySecretStore.forDevice(context).file.parentFile)
    }

    @Test
    fun `the fingerprint is stable and differs between secrets`() {
        val a = ByteArray(32) { 1 }
        val b = ByteArray(32) { 2 }
        assertEquals(MessageKeySecretStore.fingerprint(a), MessageKeySecretStore.fingerprint(a.copyOf()))
        assertNotEquals(MessageKeySecretStore.fingerprint(a), MessageKeySecretStore.fingerprint(b))
        assertEquals(32, MessageKeySecretStore.fingerprint(a).length)
    }
}
