package codes.godwill.themis.digest

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.balances.BalanceAnchor
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.core.digest.SummaryKind
import codes.godwill.themis.ingest.ScanResult
import codes.godwill.themis.ingest.ScanTrigger
import codes.godwill.themis.testing.Fixtures
import codes.godwill.themis.testing.Harness
import codes.godwill.themis.testing.TestApp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The digest's inputs carry the balances the owner gave, so it knows Absa's balance as the card
 * does. Built through the same path the page and the morning worker use. Synthetic messages only;
 * the payload is checked for its words, never printed.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class DigestAnchorsTest {

    private val app: TestApp = ApplicationProvider.getApplicationContext()
    private lateinit var h: Harness

    @Before
    fun setUp() {
        Harness.grantSms()
        h = Harness()
        app.testGraph = h.graph
        h.clock.now = Fixtures.at(2026, 2, 3, 9, 0)
        h.provider.add("AbsaBank", Fixtures.absaCard(), Fixtures.at(2026, 2, 2, 13, 0))
        h.provider.add("AirtelMoney", Fixtures.airtelPay(11, "EXAMPLE TRADERS", 450, 2000, day = 2), Fixtures.at(2026, 2, 2, 13, 5))
        assertEquals(ScanResult.Kind.OK, runBlocking { h.ingestor.scan(ScanTrigger.MANUAL) }.kind)
    }

    @After
    fun tearDown() = h.close()

    private fun absaLine(json: String): String {
        val section = json.indexOf("\"account_balances\"").also { assertTrue(it >= 0, "the payload has the balances") }
        val at = json.indexOf("\"Absa\"", section).also { assertTrue(it >= 0, "the balances name the Absa account") }
        return json.substring(at, minOf(json.length, at + 400))
    }

    @Test
    fun `a balance the owner gave reaches the digest's inputs and its payload`() = runBlocking {
        // A week's digest covers last week, Monday to Sunday: the messages and the owner's figure
        // fall in the week of Monday 2 February, and the digest is made the Tuesday after.
        val now = Fixtures.at(2026, 2, 10, 10, 0)
        val without = DigestSources.inputs(app, SummaryKind.WEEK, now)
        assertEquals(emptyList(), assertNotNull(without.detail).anchors)
        val before = assertNotNull(DigestPipeline.payloadOf(without, DigestScope.FULL_DETAIL)).toJson()
        assertTrue(absaLine(before).contains("not known"), "with no figure, Absa's balance is not known")

        h.repository.setBalanceAnchor(Provider.ABSA, Money(30_000_00))
        val with = DigestSources.inputs(app, SummaryKind.WEEK, now)
        assertEquals(listOf(BalanceAnchor(Provider.ABSA, Money(30_000_00), Fixtures.at(2026, 2, 3, 9, 0))), assertNotNull(with.detail).anchors)
        val after = assertNotNull(DigestPipeline.payloadOf(with, DigestScope.FULL_DETAIL)).toJson()
        assertFalse(absaLine(after).contains("not known"), "with the owner's figure, Absa's balance is known")
    }
}
