package codes.godwill.themis.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.testing.Fixtures
import codes.godwill.themis.testing.Harness
import codes.godwill.themis.testing.TestApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.YearMonth
import kotlin.test.assertTrue

/**
 * The insights a screen collects are shared on the repository's own scope, and stop a moment after
 * the last collector leaves: Room then takes its observer off the database. Closing the database
 * (as every test's tear-down does) must wait for that, or the clean-up meets a closed database and
 * throws on a background thread, into whatever test runs next (it failed PlacesAppTest with
 * UncaughtExceptionsBeforeTest). runTest fails this test with any such exception.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class RepositoryCloseTest {

    @Test
    fun `close returns only once every shared computation has finished`() = runBlocking {
        Harness.grantSms()
        val h = Harness()
        try {
            val job = SupervisorJob()
            val g = h.graph
            val repository = LedgerRepository(g.database, g.ingestor, g.inbox, g.identityStore, h.clock, g.categories, scope = CoroutineScope(job + Dispatchers.Default))
            repository.insights(YearMonth.of(2026, 2)).first()
            repository.headline(YearMonth.of(2026, 2)).first()
            repository.close()
            assertTrue(job.isCompleted, "nothing of the repository's still runs once close returns")
        } finally {
            h.close()
        }
    }

    /** The same end to end, many times over: the race is narrow, so a single round rarely meets it. */
    @Test
    fun `closing right after a screen stops collecting the insights throws nowhere`() = runTest {
        repeat(800) {
            Harness.grantSms()
            val h = Harness()
            h.clock.now = Fixtures.at(2026, 2, 3, 9, 0)
            h.repository.insights(YearMonth.of(2026, 2)).first()
            h.close()
        }
        // Long enough for any clean-up still running on another thread to finish, on the wall clock.
        withContext(Dispatchers.Default) { delay(500) }
    }
}
