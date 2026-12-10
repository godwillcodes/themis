package codes.godwill.themis.places

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * The capture's choices against a fake location service. Made-up coordinates only. Each test runs
 * on virtual time (runTest), so the providers' delays and the budget are exact whatever the load on
 * the machine: on the wall clock, a busy test JVM once let a 300 ms budget run out before a 10 ms answer.
 */
class PlaceCaptureTest {

    private fun fix(provider: String, acc: Float?, elapsed: Long = 1_000_000L) =
        Fix(-1.28638, 36.81722, acc, provider, 1_800_000_000_000L, elapsed)

    /** Each provider answers after its delay with its fix, or never (null delay). */
    private class Fake(
        val permitted: Boolean = true,
        val providers: List<String> = listOf("gps", "fused", "network"),
        val answers: Map<String, Pair<Long?, Fix?>> = emptyMap(),
        val last: Map<String, Fix> = emptyMap(),
        val now: Long = 1_000_000L,
        val throws: Set<String> = emptySet(),
    ) : LocationSource {
        val asked = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        override fun permitted() = permitted
        override fun providers() = providers
        override suspend fun current(provider: String, timeoutMs: Long): Fix? {
            asked += provider
            if (provider in throws) throw IllegalStateException("provider failed")
            val (wait, fix) = answers[provider] ?: (null to null)
            try {
                if (wait == null) awaitCancellation()
                delay(wait)
                return fix
            } catch (e: kotlinx.coroutines.CancellationException) {
                cancelled += provider
                throw e
            }
        }
        override fun lastKnown(provider: String) = last[provider]
        override fun elapsedNowMs() = now
    }

    @Test
    fun `a precise satellite fix ends the wait at once and the slower providers are cancelled`() = runTest {
        val source = Fake(answers = mapOf("gps" to (10L to fix("gps", 4f)), "fused" to (null to null)))
        val result = PlaceCapture.capture(source, budgetMs = 5_000)
        assertIs<Capture.Fresh>(result)
        assertEquals("gps", result.fix.provider)
        assertEquals(10L, testScheduler.currentTime, "did not wait for the budget")
        assertTrue("fused" in source.cancelled)
    }

    @Test
    fun `without a precise fix the most accurate one in by the end of the budget wins`() = runTest {
        val source = Fake(
            answers = mapOf(
                "network" to (5L to fix("network", 60f)),
                "fused" to (20L to fix("fused", 18f)),
                "gps" to (null to null),
            ),
        )
        val result = PlaceCapture.capture(source, budgetMs = 300)
        assertIs<Capture.Fresh>(result)
        assertEquals("fused", result.fix.provider)
    }

    @Test
    fun `a fix with no accuracy loses to one with an accuracy`() = runTest {
        val source = Fake(answers = mapOf("gps" to (5L to fix("gps", null)), "network" to (10L to fix("network", 900f)), "fused" to (15L to null)))
        val result = PlaceCapture.capture(source, budgetMs = 300)
        assertIs<Capture.Fresh>(result)
        assertEquals("network", result.fix.provider)
    }

    @Test
    fun `no fresh fix in time falls back to a last fix under two minutes old, with its age`() = runTest {
        val now = 10_000_000L
        val source = Fake(
            now = now,
            last = mapOf(
                "gps" to fix("gps", 5f, elapsed = now - 40_000),
                "network" to fix("network", 3f, elapsed = now - PlaceCapture.RECENT_MS - 1),
            ),
        )
        val result = PlaceCapture.capture(source, budgetMs = 50)
        assertIs<Capture.Recent>(result)
        assertEquals("gps", result.fix.provider)
        assertEquals(40_000L, result.ageMs)
    }

    @Test
    fun `a stale last fix is never used, no place rather than a guess`() = runTest {
        val now = 10_000_000L
        val source = Fake(now = now, last = mapOf("gps" to fix("gps", 5f, elapsed = now - PlaceCapture.RECENT_MS - 1)))
        assertEquals(Capture.None(Capture.Reason.NO_FIX), PlaceCapture.capture(source, budgetMs = 50))
    }

    @Test
    fun `a last fix from the future (after a reboot, say) is not trusted`() = runTest {
        val now = 10_000L
        val source = Fake(now = now, last = mapOf("gps" to fix("gps", 5f, elapsed = now + 60_000)))
        assertEquals(Capture.None(Capture.Reason.NO_FIX), PlaceCapture.capture(source, budgetMs = 50))
    }

    @Test
    fun `without the permission nothing is asked`() = runTest {
        val source = Fake(permitted = false, answers = mapOf("gps" to (1L to fix("gps", 3f))))
        assertEquals(Capture.None(Capture.Reason.NO_PERMISSION), PlaceCapture.capture(source, budgetMs = 50))
        assertTrue(source.asked.isEmpty())
    }

    @Test
    fun `with the phone's location off nothing is asked`() = runTest {
        val source = Fake(providers = emptyList())
        assertEquals(Capture.None(Capture.Reason.LOCATION_OFF), PlaceCapture.capture(source, budgetMs = 50))
    }

    @Test
    fun `a provider that fails does not sink the others`() = runTest {
        val source = Fake(throws = setOf("gps"), answers = mapOf("fused" to (5L to fix("fused", 9f))))
        val result = PlaceCapture.capture(source, budgetMs = 300)
        assertIs<Capture.Fresh>(result)
        assertEquals("fused", result.fix.provider)
    }

    @Test
    fun `fixes never print their coordinates`() {
        assertEquals("Fix(gps, hidden)", fix("gps", 3f).toString())
    }
}
