package codes.godwill.themis.core.engine

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TemplateId
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.income.IncomeSources
import java.time.LocalDateTime
import java.time.YearMonth
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Moves between the owner's own accounts (wish 2): the outgoing side pairs with the incoming side by
 * amount and time, and both stay out of spending and income everywhere (the month's totals and the
 * income-by-payer view are checked on every case). One test per case the owner named, each from the
 * real template shapes with made-up names, numbers, IDs and amounts.
 */
class OwnTransfersTest {

    private val engine = LedgerEngine()
    private val own = OwnIdentity(airtelNumber = "0700000001", absaEnding = "0000")
    private val month = YearMonth.of(2026, 11)

    private val base: LocalDateTime = LocalDateTime.of(2026, 11, 10, 10, 0)
    private fun at(minute: Long): LocalDateTime = base.plusMinutes(minute)
    private fun ms(minute: Long): Long = at(minute).atZone(NAIROBI).toInstant().toEpochMilli()
    private fun kes(whole: Long) = Money(whole * 100)

    /** "TEST0000001. You have received Ksh 5,000 from ABSA BANK KENYA on 10/11/26 10:01 AM. Bal: Ksh 6,000." */
    private fun receipt(k: String, amount: Long, id: String, minute: Long, from: String = "ABSA BANK KENYA", balance: Long? = null) = ParsedEvent(
        messageKey = MessageKey(k), provider = Provider.AIRTEL_MONEY, template = TemplateId("airtel.received"), parserVersion = 1,
        kind = EventKind.RECEIPT, amount = kes(amount), balanceAfter = balance?.let(::kes), counterpartyName = from,
        primaryId = id, printedTime = at(minute), sentAtMs = ms(minute) + 20_000, receivedAtMs = ms(minute) + 25_000,
    )

    /** "TEST0000002. Ksh 2,500 paid to ABSA BANK KENYA account 2040000000 on 10/11/2026 10:00 Fee Ksh 30 Bal:Ksh 1,000." */
    private fun paybill(k: String, amount: Long, id: String, minute: Long, fee: Long, account: String = "2040000000") = ParsedEvent(
        messageKey = MessageKey(k), provider = Provider.AIRTEL_MONEY, template = TemplateId("airtel.pay_account"), parserVersion = 1,
        kind = EventKind.PAYMENT, amount = kes(amount), fee = kes(fee), counterpartyName = "ABSA BANK KENYA",
        accountReference = account, primaryId = id, printedTime = at(minute), sentAtMs = ms(minute) + 20_000, receivedAtMs = ms(minute) + 25_000,
    )

    /** "Dear Customer a Debit has been made for KES5,030.00 on your Account XX0000 VIA Digital/Branch Banking ..." */
    private fun debit(k: String, amount: Long, minute: Long) = ParsedEvent(
        messageKey = MessageKey(k), provider = Provider.ABSA, template = TemplateId("absa.account_debit"), parserVersion = 2,
        kind = EventKind.ACCOUNT_DEBIT, amount = kes(amount), accountReference = "XX0000", sentAtMs = ms(minute), receivedAtMs = ms(minute) + 2_000,
    )

    /** "Dear Customer a Credit has been made for KES 2,500.00 on your Account XX0000 VIA Digital/Branch Banking ..." */
    private fun credit(k: String, amount: Long, minute: Long) = ParsedEvent(
        messageKey = MessageKey(k), provider = Provider.ABSA, template = TemplateId("absa.account_credit"), parserVersion = 2,
        kind = EventKind.ACCOUNT_CREDIT, amount = kes(amount), accountReference = "XX0000", sentAtMs = ms(minute), receivedAtMs = ms(minute) + 2_000,
    )

    /** "KES 184,000 received from ACME LIMITED into A/C ****0000. ABSA BANK na Pesalink." */
    private fun pesaLinkIn(k: String, amount: Long, minute: Long, from: String) = ParsedEvent(
        messageKey = MessageKey(k), provider = Provider.PESALINK, template = TemplateId("pesalink.received"), parserVersion = 1,
        kind = EventKind.EVIDENCE_RECEIVED, amount = kes(amount), counterpartyName = from, sentAtMs = ms(minute), receivedAtMs = ms(minute) + 500,
    )

    private fun build(vararg events: ParsedEvent, decisions: OwnerDecisions = OwnerDecisions(), own: OwnIdentity = this.own): Ledger {
        val ledger = engine.build(events.toList(), own, EngineSettings(), decisions)
        val random = Random(11)
        repeat(8) { assertEquals(ledger, engine.build(events.toList().shuffled(random), own, EngineSettings(), decisions)) }
        assertTransfersOutOfInAndOut(ledger)
        return ledger
    }

    /** No transfer side is in money in, money out or income by payer; the totals and the payer view agree. */
    private fun assertTransfersOutOfInAndOut(ledger: Ledger) {
        val t = totals(ledger, month).byCurrency["KES"] ?: return
        val sides = ledger.entries.filter { it.treatment == Treatment.TRANSFER || it.treatment == Treatment.PROBABLE_TRANSFER }.map { it.key }.toSet()
        assertTrue((t.moneyIn.lines + t.moneyOut.lines).none { it.key in sides }, "a transfer side counts as money in or out")
        val income = IncomeSources.forMonth(ledger, month)
        assertEquals(t.moneyIn.total, income.total)
        assertTrue(income.lines.flatMap { it.entries }.none { it in sides }, "a transfer side is income from a payer")
    }

    private fun Ledger.of(k: String): LedgerEntry = entries.single { MessageKey(k) in it.messageKeys }
    private fun am(id: String) = TransactionKey.ofAirtelId(id)
    private fun msg(k: String) = TransactionKey.ofMessage(MessageKey(k))

    @Test
    fun `a bank charge inside the Absa debit, matched only by the bank's name, is asked about, and once confirmed stays a fee`() {
        // Absa debits KSh 5,030 (5,000 sent plus a 30 charge, as one figure); Airtel receives 5,000
        // "from ABSA BANK KENYA". The bank's name is on every Absa-to-Airtel payment, so this is a
        // probable transfer for review, counted in neither money out nor money in.
        val asked = build(debit("d", 5_030, 0), receipt("r", 5_000, "TEST0000001", 1))
        assertEquals(emptyList(), asked.transfers)
        assertEquals(Treatment.PROBABLE_TRANSFER, asked.of("d").treatment)
        assertEquals(Treatment.PROBABLE_TRANSFER, asked.of("r").treatment)
        assertEquals(kes(5_030), asked.of("d").amount)
        assertEquals(listOf(ReviewItem(ReviewReason.UNCONFIRMED_TRANSFER, listOf(msg("d"), am("TEST0000001")))), asked.review)
        val before = totals(asked, month).byCurrency.getValue("KES")
        assertEquals(Money(0), before.moneyOut.total)
        assertEquals(Money(0), before.moneyIn.total)

        // The owner confirms it: the 5,000 is the transfer and the 30 a fee.
        val ledger = build(debit("d", 5_030, 0), receipt("r", 5_000, "TEST0000001", 1), decisions = OwnerDecisions(confirmedTransfers = setOf(msg("d") to am("TEST0000001"))))
        assertEquals(listOf(Transfer(msg("d"), am("TEST0000001"), MatchBasis.OWNER_CONFIRMED)), ledger.transfers)
        val d = ledger.of("d")
        assertEquals(Treatment.TRANSFER, d.treatment)
        assertEquals(kes(5_000), d.amount)
        assertEquals(kes(30), d.fee)
        val t = totals(ledger, month).byCurrency.getValue("KES")
        assertEquals(kes(30), t.fees.total)
        assertEquals(kes(5_000), t.transfersOut.total)
        assertEquals(kes(5_000), t.transfersIn.total)
        assertEquals(Money(0), t.moneyOut.total)
        assertEquals(Money(0), t.moneyIn.total)
        assertEquals(emptyList(), ledger.review)
    }

    @Test
    fun `a bill paid from Absa beside an ABSA receipt is never silently a transfer with part of it a fee`() {
        // A KSh 1,200 bill and, four minutes later, someone's KSh 1,000 sent through Absa to Airtel.
        val ledger = build(debit("bill", 1_200, 0), receipt("r", 1_000, "TEST0000001", 4))
        assertEquals(emptyList(), ledger.transfers)
        assertEquals(kes(1_200), ledger.of("bill").amount)
        assertNull(ledger.of("bill").fee)
        assertEquals(listOf(ReviewReason.UNCONFIRMED_TRANSFER), ledger.review.map { it.reason })
        assertEquals(Money(0), totals(ledger, month).byCurrency.getValue("KES").fees.total)
    }

    @Test
    fun `a charge inside the debit pairs on its own when the receipt names the owner`() {
        val mine = own.copy(names = listOf("JANE EXAMPLE"))
        val ledger = build(debit("d", 5_030, 0), receipt("r", 5_000, "TEST0000001", 1, from = "JANE EXAMPLE"), own = mine)
        assertEquals(listOf(Transfer(msg("d"), am("TEST0000001"), MatchBasis.OWN_IDENTITY)), ledger.transfers)
        assertEquals(kes(5_000), ledger.of("d").amount)
        assertEquals(kes(30), ledger.of("d").fee)
        assertEquals(emptyList(), ledger.review)
    }

    @Test
    fun `an owner-confirmed pair whose debit is larger keeps the difference as a fee, whatever its size`() {
        val big = build(
            debit("d", 5_600, 0), receipt("r", 5_000, "TEST0000001", 1),
            decisions = OwnerDecisions(confirmedTransfers = setOf(msg("d") to am("TEST0000001"))),
        )
        val t = totals(big, month).byCurrency.getValue("KES")
        assertEquals(kes(600), t.fees.total)
        assertEquals(t.transfersIn.total, t.transfersOut.total)
        assertEquals(kes(600), big.of("d").fee)

        // Two receipts could be the one; the owner picks the first.
        val picked = build(
            debit("d", 5_030, 0), receipt("r1", 5_000, "TEST0000001", 1), receipt("r2", 5_000, "TEST0000002", 2),
            decisions = OwnerDecisions(confirmedTransfers = setOf(msg("d") to am("TEST0000001"))),
        )
        assertEquals(kes(30), picked.of("d").fee)
        assertEquals(kes(5_000), picked.of("d").amount)

        // A smaller debit than the receipt is no charge: it stays as printed.
        val smaller = build(
            debit("d", 4_900, 0), receipt("r", 5_000, "TEST0000001", 1),
            decisions = OwnerDecisions(confirmedTransfers = setOf(msg("d") to am("TEST0000001"))),
        )
        assertEquals(kes(4_900), smaller.of("d").amount)
        assertNull(smaller.of("d").fee)
    }

    @Test
    fun `a debit caught in an undecided exact-amount group never pairs by charge on the side`() {
        // Two exact KSh 1,030 receipts make the debit ambiguous; a KSh 1,000 one is nearby too.
        val ledger = build(
            debit("d", 1_030, 0), receipt("r1", 1_030, "TEST0000001", 1), receipt("r2", 1_030, "TEST0000002", 2),
            receipt("r3", 1_000, "TEST0000003", 3),
        )
        assertEquals(1, ledger.review.count { msg("d") in it.entries })
        assertEquals(ReviewReason.AMBIGUOUS_TRANSFER, ledger.review.single { msg("d") in it.entries }.reason)
        assertEquals(kes(1_030), ledger.of("d").amount)
        assertNull(ledger.of("d").fee)
        assertEquals(listOf(ReviewReason.ONE_SIDED_TRANSFER), ledger.review.filter { am("TEST0000003") in it.entries }.map { it.reason })
    }

    @Test
    fun `an exact-amount debit wins over one that differs by a charge`() {
        val ledger = build(debit("charged", 5_030, 0), debit("exact", 5_000, 2), receipt("r", 5_000, "TEST0000001", 1))
        assertEquals(listOf(Transfer(msg("exact"), am("TEST0000001"), MatchBasis.OWN_BANK_SENDER)), ledger.transfers)
        assertEquals(Treatment.SPENDING, ledger.of("charged").treatment)
        assertEquals(kes(5_030), ledger.of("charged").amount)
        assertNull(ledger.of("charged").fee)
    }

    @Test
    fun `a difference above the charge limit or a receipt from a stranger never pairs by charge`() {
        val tooMuch = build(debit("d", 5_600, 0), receipt("r", 5_000, "TEST0000001", 1))
        assertEquals(Treatment.SPENDING, tooMuch.of("d").treatment)
        assertEquals(kes(5_600), tooMuch.of("d").amount)
        assertEquals(listOf(Transfer(null, am("TEST0000001"), MatchBasis.OWN_BANK_SENDER)), tooMuch.transfers)

        val stranger = build(debit("d", 5_030, 0), receipt("r", 5_000, "TEST0000001", 1, from = "JOHN EXAMPLE"))
        assertEquals(emptyList(), stranger.transfers)
        assertEquals(Treatment.SPENDING, stranger.of("d").treatment)
        assertEquals(Treatment.INCOME, stranger.of("r").treatment)
    }

    @Test
    fun `three same-amount top-ups close together pair in time order`() {
        val ledger = build(
            debit("d1", 1_000, 0), receipt("r1", 1_000, "TEST0000001", 1),
            debit("d2", 1_000, 2), receipt("r2", 1_000, "TEST0000002", 3),
            debit("d3", 1_000, 4), receipt("r3", 1_000, "TEST0000003", 5),
        )
        assertEquals(
            listOf(
                Transfer(msg("d1"), am("TEST0000001"), MatchBasis.OWN_BANK_SENDER),
                Transfer(msg("d2"), am("TEST0000002"), MatchBasis.OWN_BANK_SENDER),
                Transfer(msg("d3"), am("TEST0000003"), MatchBasis.OWN_BANK_SENDER),
            ),
            ledger.transfers,
        )
        assertEquals(emptyList(), ledger.review)
    }

    @Test
    fun `two same-amount top-ups with a charge each are asked about together, then pair as confirmed`() {
        val events = arrayOf(
            debit("d1", 2_030, 0), receipt("r1", 2_000, "TEST0000001", 1),
            debit("d2", 2_030, 3), receipt("r2", 2_000, "TEST0000002", 4),
        )
        val asked = build(*events)
        assertEquals(emptyList(), asked.transfers)
        assertEquals(listOf(ReviewReason.AMBIGUOUS_TRANSFER), asked.review.map { it.reason })
        assertEquals(Money(0), totals(asked, month).byCurrency.getValue("KES").moneyOut.total)

        val ledger = build(*events, decisions = OwnerDecisions(confirmedTransfers = setOf(msg("d1") to am("TEST0000001"), msg("d2") to am("TEST0000002"))))
        assertEquals(
            listOf(
                Transfer(msg("d1"), am("TEST0000001"), MatchBasis.OWNER_CONFIRMED),
                Transfer(msg("d2"), am("TEST0000002"), MatchBasis.OWNER_CONFIRMED),
            ),
            ledger.transfers,
        )
        assertEquals(kes(60), totals(ledger, month).byCurrency.getValue("KES").fees.total)
    }

    @Test
    fun `the Absa credit may arrive before the Airtel payment that sent it`() {
        val ledger = build(credit("c", 2_500, 0), paybill("p", 2_500, "TEST0000009", 3, fee = 30, account = "2040000000"))
        assertEquals(listOf(Transfer(am("TEST0000009"), msg("c"), MatchBasis.PAYBILL_ACCOUNT)), ledger.transfers)
        assertEquals(kes(30), ledger.of("p").fee)
        assertEquals(kes(30), totals(ledger, month).byCurrency.getValue("KES").fees.total)
    }

    @Test
    fun `a top-up whose debit came later still pairs, and one with a charge is asked about`() {
        val exact = build(receipt("r", 3_000, "TEST0000001", 0), debit("d", 3_000, 6))
        assertEquals(listOf(Transfer(msg("d"), am("TEST0000001"), MatchBasis.OWN_BANK_SENDER)), exact.transfers)
        val charged = build(receipt("r", 3_000, "TEST0000001", 0), debit("d", 3_050, 6))
        assertEquals(listOf(ReviewItem(ReviewReason.UNCONFIRMED_TRANSFER, listOf(am("TEST0000001"), msg("d")))), charged.review)
    }

    @Test
    fun `one side missing is a one-sided transfer for review, never income or spending`() {
        val inOnly = build(receipt("r", 4_000, "TEST0000001", 0))
        assertEquals(Treatment.TRANSFER, inOnly.of("r").treatment)
        assertEquals(listOf(ReviewReason.ONE_SIDED_TRANSFER), inOnly.review.map { it.reason })

        val outOnly = build(paybill("p", 4_000, "TEST0000002", 0, fee = 30))
        assertEquals(Treatment.TRANSFER, outOnly.of("p").treatment)
        assertEquals(listOf(ReviewReason.ONE_SIDED_TRANSFER), outOnly.review.map { it.reason })
        assertEquals(kes(30), totals(outOnly, month).byCurrency.getValue("KES").fees.total)
    }

    @Test
    fun `an owner-confirmed pair outside every window is one transfer with no review`() {
        val events = arrayOf(debit("d", 7_000, 0), receipt("r", 7_000, "TEST0000001", 400, from = "JOHN EXAMPLE"))
        val ledger = build(*events, decisions = OwnerDecisions(confirmedTransfers = setOf(msg("d") to am("TEST0000001"))))
        assertEquals(listOf(Transfer(msg("d"), am("TEST0000001"), MatchBasis.OWNER_CONFIRMED)), ledger.transfers)
        assertEquals(emptyList(), ledger.review)
    }

    @Test
    fun `Not a transfer on a charge pair keeps the debit whole as spending and the receipt as income`() {
        val ledger = build(
            debit("d", 5_030, 0), receipt("r", 5_000, "TEST0000001", 1),
            decisions = OwnerDecisions(notTransfers = setOf(msg("d"), am("TEST0000001"))),
        )
        assertEquals(emptyList(), ledger.transfers)
        assertEquals(kes(5_030), ledger.of("d").amount)
        assertNull(ledger.of("d").fee)
        assertEquals(Treatment.INCOME, ledger.of("r").treatment)
    }

    @Test
    fun `salary by PesaLink is income from its payer while a top-up beside it is not`() {
        val ledger = build(
            credit("salary", 184_000, 0), pesaLinkIn("salary-ev", 184_000, 1, "ACME LIMITED"),
            debit("d", 10_000, 30), receipt("r", 10_000, "TEST0000001", 31),
        )
        assertEquals(Treatment.INCOME, ledger.of("salary").treatment)
        val income = IncomeSources.forMonth(ledger, month)
        assertEquals(kes(184_000), income.total)
        assertEquals(listOf("ACME LIMITED"), income.sources.map { it.payer })
        assertNull(income.unnamed)
    }
}
