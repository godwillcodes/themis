package codes.godwill.themis.ingest

import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.engine.totals
import codes.godwill.themis.data.db.OutcomeKind
import codes.godwill.themis.testing.Fixtures
import codes.godwill.themis.testing.Fixtures.airtelSend
import codes.godwill.themis.testing.Harness
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.model.Figure
import codes.godwill.themis.ui.model.LoadState
import codes.godwill.themis.ui.model.MonthOverviewUi
import codes.godwill.themis.ui.model.PermissionState
import codes.godwill.themis.ui.model.ReviewKind
import codes.godwill.themis.ui.state.AppData
import codes.godwill.themis.ui.state.AppStateBuilder
import codes.godwill.themis.ui.state.AppUi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Phase 10's exit criterion: a provider that changes its wording shows up on the health screen as
 * messages not understood, not as missing money. The whole path: the fake inbox, a scan, the
 * stored outcomes, and the app's state built from them.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class ChangedTemplateTest {

    private lateinit var h: Harness

    @Before
    fun setUp() {
        Harness.grantSms()
        h = Harness()
    }

    @After
    fun tearDown() = h.close()

    private val t0 = Fixtures.at(2026, 2, 1, 13, 0)
    private val february = YearMonth.of(2026, 2)

    /**
     * An Airtel Money send in a wording the parser has never seen: "transferred" for "sent",
     * "Charge" for "Fee", "Balance" for "Bal". Made up, with a phone number from the reserved range.
     */
    private fun reworded(n: Int, amount: Int, balance: Int) =
        "TEST00000${n.toString().padStart(2, '0')}. Ksh $amount transferred to JANE EXAMPLE 07000000${n.toString().padStart(2, '0')} " +
            "on 01/02/26 at 3:00 PM. Charge: Ksh 0 Balance: Ksh $balance."

    private fun state(): codes.godwill.themis.ui.ThemisAppState = runBlocking {
        val r = h.repository
        val data = AppData(
            r.ledger().first(), r.edits().first(), r.unknownMessages().first(), r.templates().first(), r.scanStatus().first(),
            r.ownIdentityAsked.first(), stamps = r.messageStamps().first(),
        )
        AppStateBuilder.build(data, AppUi(february, PermissionState.GRANTED), h.ingestor.allowedSenders, h.clock.now)
    }

    @Test fun `a changed template shows as not understood on the health screen and never as money`() {
        h.clock.now = t0 + 86_400_000L
        h.provider.add("AirtelMoney", airtelSend(1, 100, 900), t0, t0)
        h.provider.add("AirtelMoney", reworded(2, 250, 650), t0 + 7_200_000, t0 + 7_200_000)
        assertEquals(ScanResult.Kind.OK, runBlocking { h.ingestor.scan(ScanTrigger.MANUAL) }.kind)

        val stamps = runBlocking { h.repository.messageStamps().first() }
        assertEquals(listOf(OutcomeKind.EVENT.name, OutcomeKind.UNKNOWN.name), stamps.sortedBy { it.receivedAtMs }.map { it.outcome })

        val s = state()
        val airtel = s.settings.messageReading!!.senders.single { it.name == "AirtelMoney" }
        assertEquals(2, airtel.read)
        assertEquals(1, airtel.transactions)
        assertEquals(0, airtel.evidence)
        assertEquals(1, airtel.unknown)
        assertEquals(1, airtel.unknownRecent)
        assertTrue(airtel.warning)
        assertEquals(LocalDate.of(2026, 2, 1), airtel.newest)
        assertEquals(1, s.settings.messageReading!!.warnings)

        // Not money: only the send the parser knows is in the ledger and in money out.
        val ledger = runBlocking { h.repository.ledger().first() }
        assertEquals(1, ledger.entries.size)
        assertEquals(100_00L, totals(ledger, february).byCurrency.getValue("KES").moneyOut.total.minorUnits)
        val overview = assertIs<LoadState.Ready<MonthOverviewUi>>(s.overview).value
        assertEquals(100_00L, overview.summary.total(Figure.MONEY_OUT).minor)

        // And it waits in the review queue, where the health screen sends the owner.
        val unknown = s.review.sections.flatMap { it.items }.filter { it.kind == ReviewKind.UNKNOWN_MESSAGE }
        assertEquals(1, unknown.size)
        assertEquals("AirtelMoney", unknown.single().sender)
    }

    @Test fun `a PesaLink confirmation counts as confirming a transaction, not as one`() {
        h.clock.now = t0 + 86_400_000L
        val body = "KES 1,000 sent to JANE EXAMPLE A/C ****0000 EXAMPLE BANK na Pesalink." +
            " Ambia HR atume salo Direct from bank, 12/5, EXAMPLE APP-NOW. Download receipt here: https://r.pesalink.co.ke/r?=AbCdEfGh"
        h.provider.add("PesaLink", body, t0, t0)
        assertEquals(ScanResult.Kind.OK, runBlocking { h.ingestor.scan(ScanTrigger.MANUAL) }.kind)
        val stamps = runBlocking { h.repository.messageStamps().first() }
        assertEquals(listOf("EVIDENCE_SENT"), stamps.map { it.eventKind })
        val pesalink = state().settings.messageReading!!.senders.single { it.name == "PesaLink" }
        assertEquals(1, pesalink.read)
        assertEquals(0, pesalink.transactions)
        assertEquals(1, pesalink.evidence)
        assertEquals(LocalDate.of(2026, 2, 1), pesalink.newestTransaction)
    }

    @Test fun `an unknown message dismissed in Review no longer waits there`() {
        h.clock.now = t0 + 40 * 86_400_000L
        h.provider.add("AirtelMoney", reworded(4, 300, 600), t0, t0)
        runBlocking { h.ingestor.scan(ScanTrigger.MANUAL) }
        val before = state().settings.messageReading!!.senders.single { it.name == "AirtelMoney" }
        assertEquals(0, before.unknownRecent, "older than 30 days")
        assertEquals(1, before.unknownWaiting)
        assertTrue(before.warning, "still waiting in Review")
        val item = state().review.sections.flatMap { it.items }.single { it.kind == ReviewKind.UNKNOWN_MESSAGE }
        runBlocking { h.repository.dismissReview(item.id) }
        val after = state().settings.messageReading!!.senders.single { it.name == "AirtelMoney" }
        assertEquals(0, after.unknownWaiting)
        assertEquals(1, after.unknown, "still counted")
        assertTrue(!after.warning)
    }

    @Test fun `the health screen holds counts only, with no message text`() {
        h.clock.now = t0 + 86_400_000L
        h.provider.add("AirtelMoney", reworded(3, 400, 500), t0, t0)
        runBlocking { h.ingestor.scan(ScanTrigger.MANUAL) }
        val reading = state().settings.messageReading!!
        val printed = reading.toString()
        listOf("transferred", "JANE", "TEST0000003", "Charge", "400").forEach { word ->
            assertTrue(word !in printed, "the health model never carries message text")
        }
    }
}
