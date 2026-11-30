package codes.godwill.themis.ingest

import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.data.keys.KeySecretUnavailable
import codes.godwill.themis.data.keys.MessageKeySecretStore
import codes.godwill.themis.data.keys.ReplaceableSecret
import codes.godwill.themis.data.keys.SecretWrapper
import codes.godwill.themis.export.ImportResult
import codes.godwill.themis.testing.Fixtures
import codes.godwill.themis.testing.Fixtures.airtelPay
import codes.godwill.themis.testing.Harness
import codes.godwill.themis.testing.SoftwareWrapper
import codes.godwill.themis.testing.TestApp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Restoring a backup's message-key secret survives the process dying at any step: the secret
 * file and the database's fingerprint always agree again on the next start.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class SecretReplacementTest {

    /** The process dying: an Error, which no catch for Exception in the app stops. */
    private class Death : Error("process died")

    private val folder: File = Files.createTempDirectory("themis-secret").toFile()
    private val wrapper = SoftwareWrapper()
    private lateinit var h: Harness
    private val backupSecret = ByteArray(MessageKeySecretStore.SECRET_BYTES) { (it * 7 + 3).toByte() }

    private fun store() = MessageKeySecretStore(File(folder, "secret"), wrapper)

    @Before
    fun setUp() {
        Harness.grantSms()
        h = Harness(folder = folder, secrets = store())
        h.clock.now = LocalDateTime.of(2026, 2, 20, 12, 0).atZone(NAIROBI).toInstant().toEpochMilli()
        h.provider.add("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000), Fixtures.at(2026, 2, 1, 13, 5))
        assertEquals(ScanResult.Kind.OK, scan(h).kind)
    }

    @After
    fun tearDown() = h.close()

    private fun scan(on: Harness) = runBlocking { on.ingestor.scan(ScanTrigger.MANUAL) }

    /** The app started again: a new graph over the same database and the same secret files. */
    private fun restart(): Harness =
        Harness(context = h.context, provider = h.provider, folder = folder, clock = h.clock, secrets = store(), database = h.database, identityStore = h.identityStore)

    private fun restore(on: Harness, write: suspend (Boolean) -> Unit) = runBlocking { on.ingestor.restoreSecret(backupSecret, hasOwnerData = { false }, write = write) }

    @Test
    fun `dying before the database commits leaves the old secret, and the next start scans`() {
        val before = h.graph.secrets.secret()
        assertFailsWith<Death> { restore(h) { throw Death() } }
        val again = restart()
        assertEquals(ScanResult.Kind.OK, scan(again).kind)
        assertTrue(again.graph.secrets.secret().contentEquals(before))
        assertFalse(store().stagedFile.exists(), "the uncommitted secret is discarded")
        // And the backup can be restored after all.
        val other = Harness(context = h.context, provider = h.provider, clock = h.clock)
        try {
            assertEquals(ScanResult.Kind.OK, scan(other).kind)
            val file = ByteArrayOutputStream().also { runBlocking { other.repository.exportLabels(it, "correct horse battery".toCharArray()) } }.toByteArray()
            val result = runBlocking { again.repository.importLabels(ByteArrayInputStream(file), "correct horse battery".toCharArray()) }
            assertTrue(assertIs<ImportResult.Imported>(result).keyRestored)
            assertEquals(ScanResult.Kind.OK, scan(again).kind)
            assertTrue(again.graph.secrets.secret().contentEquals(other.graph.secrets.secret()))
        } finally {
            other.database.close()
        }
    }

    @Test
    fun `dying after the database commits leaves a staged secret the next start takes`() {
        val dying = object : ReplaceableSecret by store() {
            override fun promote() = throw Death()
        }
        val first = Harness(context = h.context, provider = h.provider, folder = folder, clock = h.clock, secrets = dying, database = h.database, identityStore = h.identityStore)
        assertFailsWith<Death> { restore(first) {} }
        val again = restart()
        assertEquals(ScanResult.Kind.OK, scan(again).kind)
        assertTrue(again.graph.secrets.secret().contentEquals(backupSecret), "the committed secret is the current one now")
        assertFalse(store().stagedFile.exists())
        assertEquals(1, runBlocking { again.database.messages().count() }, "the message was read again under it")
    }

    @Test
    fun `a write that fails discards the staged secret at once`() {
        val before = h.graph.secrets.secret()
        assertEquals(Ingestor.SecretRestore.FAILED, restore(h) { throw IllegalStateException("no") })
        assertFalse(store().stagedFile.exists())
        assertNull(store().stagedFingerprint())
        assertTrue(h.graph.secrets.secret().contentEquals(before))
        assertEquals(ScanResult.Kind.OK, scan(h).kind)
    }

    @Test
    fun `a secret the database was not built with is never put in a backup`() {
        val other = Harness(context = h.context, provider = h.provider, folder = folder, clock = h.clock, secrets = MessageKeySecretStore(File(folder, "other"), wrapper), database = h.database, identityStore = h.identityStore)
        val file = ByteArrayOutputStream()
        assertFalse(runBlocking { other.repository.exportLabels(file, "correct horse battery".toCharArray()) }.includesKey)
        assertTrue(runBlocking { h.repository.exportLabels(ByteArrayOutputStream(), "correct horse battery".toCharArray()) }.includesKey)
    }

    @Test
    fun `a secret of the wrong length is refused before anything is written`() {
        var wraps = 0
        val counting = object : SecretWrapper by wrapper {
            override fun wrap(plain: ByteArray): SecretWrapper.Wrapped = wrapper.wrap(plain).also { wraps++ }
        }
        val s = MessageKeySecretStore(File(folder, "secret"), counting)
        val before = s.secret()
        assertFailsWith<KeySecretUnavailable> { s.replace(ByteArray(5)) }
        assertFailsWith<KeySecretUnavailable> { s.stage(ByteArray(5)) }
        assertEquals(0, wraps)
        assertFalse(s.stagedFile.exists())
        assertTrue(s.secret().contentEquals(before))
        // The right length goes through stage and promote.
        s.replace(backupSecret)
        assertTrue(MessageKeySecretStore(File(folder, "secret"), wrapper).secret().contentEquals(backupSecret))
    }
}
