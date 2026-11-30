package codes.godwill.themis.digest

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import java.io.File

/** The offline build's digest is the no-op: nothing to show, nothing that can send. */
@RunWith(AndroidJUnit4::class)
class OfflineDigestTest {

    @Test fun `the offline client is the no-op and answers every call as not available`() = runBlocking {
        assertSame(OfflineDigestClient, FlavorDigest.client)
        assertFalse(FlavorDigest.client.canSend)
        assertEquals(
            DigestCallResult.Failed(DigestProblem.NOT_AVAILABLE),
            FlavorDigest.client.send("{}", ApiKey("sk-ant-api03-TESTKEY0000000000000000000000000000")),
        )
    }

    @Test fun `the offline feature shows nothing`() {
        val feature = FlavorDigest.feature(ApplicationProvider.getApplicationContext<Application>())
        assertSame(NoDigest, feature)
        assertFalse(feature.available)
    }

    @Test fun `no network class of the connected build is on the offline class path`() {
        for (name in listOf(
            "codes.godwill.themis.digest.net.AnthropicDigestClient",
            "codes.godwill.themis.digest.net.HttpsTransport",
            "codes.godwill.themis.digest.key.ApiKeyStore",
            "codes.godwill.themis.digest.key.AiKeyRing",
            "codes.godwill.themis.digest.MorningWorker",
            "codes.godwill.themis.digest.MorningRunner",
        )) {
            val found = runCatching { Class.forName(name) }.isSuccess
            assertFalse(found, name)
        }
    }

    @Test fun `the offline build deletes everything the connected build kept, keystore key included`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val noBackup = app.noBackupFilesDir
        val names = listOf(
            DigestStorage.KEY_FILE, DigestStorage.DIGEST_FILE, DigestStorage.KEYS_INDEX, DigestStorage.HISTORY_FILE, DigestStorage.MORNING_STATE_FILE,
            DigestStorage.KEY_ENTRY_PREFIX + "abcdefabcdefabcd" + DigestStorage.KEY_ENTRY_SUFFIX,
        )
        val files = names.flatMap { listOf(it, it + DigestStorage.TEMP_SUFFIX) }
            .map { File(noBackup, it).apply { writeText("made up") } }
        app.getSharedPreferences(DigestStorage.PREFERENCES, Context.MODE_PRIVATE).edit().putString("model", "claude-opus-5-5").commit()
        val other = File(noBackup, "message-key.v1").apply { writeText("kept") }
        val deleted = mutableListOf<String>()
        val cancelled = mutableListOf<String>()

        OfflineDigestCleanup.run(app, deleteKeystoreEntry = { deleted += it }, cancelWork = { cancelled += it })

        files.forEach { assertFalse(it.exists(), it.name) }
        assertFalse(app.getSharedPreferences(DigestStorage.PREFERENCES, Context.MODE_PRIVATE).contains("model"))
        assertEquals(listOf(DigestStorage.KEY_ALIAS), deleted)
        assertEquals(listOf(DigestStorage.MORNING_WORK, DigestStorage.MORNING_DELIVERY_WORK), cancelled, "the morning schedule is cancelled")
        assertTrue(other.exists(), "nothing else is touched")
        // A keystore that cannot be opened (Robolectric has none) is no failure.
        OfflineDigestCleanup.run(app)
    }

    @Test fun `the cleanup runs once, when the feature is first asked for`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val key = File(app.noBackupFilesDir, DigestStorage.KEY_FILE).apply { writeText("made up") }
        FlavorDigest.cleaned = false
        FlavorDigest.feature(app)
        val until = System.currentTimeMillis() + 10_000
        while (key.exists() && System.currentTimeMillis() < until) Thread.sleep(5)
        assertFalse(key.exists())
        // Not again in the same process.
        key.writeText("made up")
        FlavorDigest.feature(app)
        Thread.sleep(100)
        assertTrue(key.exists())
        key.delete()
    }
}
