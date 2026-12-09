package codes.godwill.themis.core.income

import codes.godwill.themis.core.Direction
import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.Outcome
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.RawMessage
import codes.godwill.themis.core.TemplateId
import codes.godwill.themis.core.engine.EngineSettings
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEngine
import codes.godwill.themis.core.engine.OwnIdentity
import codes.godwill.themis.core.engine.ReviewReason
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.engine.totals
import codes.godwill.themis.core.parsers.AbsaParser
import java.time.LocalDateTime
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Income by payer (wish 3): "KES 184,000 from ACME LIMITED". Made-up names and amounts. */
class IncomeSourcesTest {

    private val engine = LedgerEngine()
    private val own = OwnIdentity(airtelNumber = "0700000001", absaEnding = "0000")
    private val nov = YearMonth.of(2026, 11)

    private fun t(day: Int, minute: Int = 0): LocalDateTime = LocalDateTime.of(2026, 11, day, 10, minute)
    private fun ms(time: LocalDateTime): Long = time.atZone(NAIROBI).toInstant().toEpochMilli()
    private fun kes(whole: Long) = Money(whole * 100)
    private var n = 0

    private fun credit(amount: Long, time: LocalDateTime) = ParsedEvent(
        MessageKey("ab-${++n}"), Provider.ABSA, TemplateId("absa.account_credit"), 2, EventKind.ACCOUNT_CREDIT,
        amount = kes(amount), accountReference = "XX0000", sentAtMs = ms(time), receivedAtMs = ms(time) + 2_000,
    )

    private fun pesaLink(amount: Long, time: LocalDateTime, from: String) = ParsedEvent(
        MessageKey("pl-${++n}"), Provider.PESALINK, TemplateId("pesalink.received"), 1, EventKind.EVIDENCE_RECEIVED,
        amount = kes(amount), counterpartyName = from, sentAtMs = ms(time) + 30_000, receivedAtMs = ms(time) + 31_000,
    )

    private fun receipt(amount: Long, time: LocalDateTime, from: String) = ParsedEvent(
        MessageKey("am-${++n}"), Provider.AIRTEL_MONEY, TemplateId("airtel.received"), 1, EventKind.RECEIPT,
        amount = kes(amount), balanceAfter = kes(amount), counterpartyName = from, counterpartyNumber = "0700000050",
        primaryId = "TEST" + n.toString().padStart(7, '0'), printedTime = time, sentAtMs = ms(time), receivedAtMs = ms(time),
    )

    private fun ledger(vararg e: ParsedEvent): Ledger = engine.build(e.toList(), own, EngineSettings())

    @Test
    fun `income groups by payer, largest first, with unnamed income its own line, adding up to money in`() {
        val l = ledger(
            credit(184_000, t(1)), pesaLink(184_000, t(1), "ACME LIMITED"),
            credit(289_000, t(12)), pesaLink(289_000, t(12), "SUNRISE SOLAR LTD"),
            credit(1_000, t(14)), pesaLink(1_000, t(14), "Acme Limited."),
            credit(5_000, t(20)),
            receipt(700, t(21), "JANE EXAMPLE"),
        )
        val v = IncomeSources.forMonth(l, nov)
        assertEquals(listOf("SUNRISE SOLAR LTD", "ACME LIMITED", "JANE EXAMPLE"), v.sources.map { it.payer })
        assertEquals(listOf(kes(289_000), kes(185_000), kes(700)), v.sources.map { it.total })
        assertEquals(2, v.sources[1].count)
        assertEquals(kes(5_000), v.unnamed?.total)
        assertNull(v.unnamed?.payer)
        assertEquals(totals(l, nov).byCurrency.getValue("KES").moneyIn.total, v.total)
        assertEquals(kes(479_700), v.total)
    }

    @Test
    fun `an M-PESA deposit into Absa names its sender as the payer`() {
        val body = "Dear JANE, you have received KES2,000.00, MPESA ref: TESTREF001 to your account XX0000 from JOHN EXAMPLE, 0700000002"
        val evidence = (AbsaParser().parse(RawMessage("absabank", ms(t(5, 1)), ms(t(5, 1)), Direction.INBOUND, body), MessageKey("ev")) as Outcome.Event).event
        val l = ledger(credit(2_000, t(5)), evidence)
        val entry = l.entries.single()
        assertEquals(Treatment.INCOME, entry.treatment)
        assertEquals("JOHN EXAMPLE", IncomeSources.payerOf(entry))
        assertEquals(listOf("JOHN EXAMPLE"), IncomeSources.forMonth(l, nov).sources.map { it.payer })
    }

    @Test
    fun `a named M-PESA deposit beside the owner's paybill transfer is asked about, never swallowed or counted`() {
        // The owner pays their own Absa account from Airtel Money, and a same-amount Absa credit comes
        // with an M-PESA notice naming someone. It may be the transfer, or that person's money: asked.
        val body = "Dear JANE, you have received KES2,500.00, MPESA ref: TESTREF002 to your account XX0000 from EXAMPLE CHANNEL"
        val evidence = (AbsaParser().parse(RawMessage("absabank", ms(t(6, 1)), ms(t(6, 1)), Direction.INBOUND, body), MessageKey("ev2")) as Outcome.Event).event
        val paybill = ParsedEvent(
            MessageKey("am-p"), Provider.AIRTEL_MONEY, TemplateId("airtel.pay_account"), 1, EventKind.PAYMENT,
            amount = kes(2_500), fee = kes(30), counterpartyName = "ABSA BANK KENYA", accountReference = "2040000000",
            primaryId = "TEST0000999", printedTime = t(6), sentAtMs = ms(t(6)), receivedAtMs = ms(t(6)),
        )
        val l = ledger(paybill, credit(2_500, t(6, 2)), evidence)
        assertEquals(emptyList(), l.transfers)
        assertEquals(listOf(ReviewReason.UNCONFIRMED_TRANSFER), l.review.map { it.reason })
        assertEquals(true, IncomeSources.forMonth(l, nov).isEmpty)
    }

    @Test
    fun `a payer is never invented, and a month with no income is empty`() {
        val l = ledger(credit(5_000, t(3)))
        assertNull(IncomeSources.payerOf(l.entries.single()))
        val v = IncomeSources.forMonth(l, nov)
        assertEquals(emptyList(), v.sources)
        assertEquals(kes(5_000), v.unnamed?.total)
        assertEquals(true, IncomeSources.forMonth(l, YearMonth.of(2026, 10)).isEmpty)
    }

    @Test
    fun `titles and spacing do not split one payer`() {
        assertEquals("JOHN EXAMPLE", IncomeSources.payerKey("Mr. John  Example"))
        assertEquals(IncomeSources.payerKey("ACME LIMITED"), IncomeSources.payerKey("acme limited."))
    }
}
