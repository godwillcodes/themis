package codes.godwill.themis.core.engine

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.EventStatus
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TemplateId
import codes.godwill.themis.core.TransactionKey
import java.time.LocalDateTime
import java.time.YearMonth
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Transfers between the owner's own accounts, as the app sees them: the owner registers an Absa
 * ending and an Airtel Money number, and no names (the app has no field for them). Every case is a
 * shape from the real templates in the parser tests, with made-up names, numbers, IDs and amounts.
 *
 * Each test also checks the promise that matters most: a transfer is never spending or income, a
 * fee stays a fee, and the same events in any order give the same ledger.
 */
class TransferMatchingTest {

    private val engine = LedgerEngine()

    /** What the app passes today: no names. */
    private val app = OwnIdentity(airtelNumber = "0700000001", absaEnding = "0000")

    private val base: LocalDateTime = LocalDateTime.of(2026, 11, 10, 10, 0)
    private fun at(minute: Long): LocalDateTime = base.plusMinutes(minute)
    private fun ms(minute: Long): Long = at(minute).atZone(NAIROBI).toInstant().toEpochMilli()
    private fun kes(whole: Long) = Money(whole * 100)

    /** "TEST0000001. You have received Ksh 5,000 from ABSA BANK KENYA on 10/11/26 10:01 AM. Bal: Ksh 6,000." */
    private fun receipt(k: String, amount: Long, id: String, minute: Long, balance: Long?, from: String, number: String? = null) = ParsedEvent(
        messageKey = MessageKey(k), provider = Provider.AIRTEL_MONEY, template = TemplateId("airtel.received"), parserVersion = 1,
        kind = EventKind.RECEIPT, amount = kes(amount), balanceAfter = balance?.let(::kes), counterpartyName = from,
        counterpartyNumber = number, primaryId = id, printedTime = at(minute), sentAtMs = ms(minute) + 20_000, receivedAtMs = ms(minute) + 25_000,
    )

    /** "TEST0000002. Ksh 2,500 paid to ABSA BANK KENYA account 2040000000 on 10/11/2026 10:00 Fee Ksh 30 Bal:Ksh 1,000. MPESA ID:..." */
    private fun paybill(k: String, amount: Long, id: String, minute: Long, balance: Long?, fee: Long, to: String, account: String) = ParsedEvent(
        messageKey = MessageKey(k), provider = Provider.AIRTEL_MONEY, template = TemplateId("airtel.pay_account"), parserVersion = 1,
        kind = EventKind.PAYMENT, amount = kes(amount), fee = kes(fee), balanceAfter = balance?.let(::kes), counterpartyName = to,
        accountReference = account, primaryId = id, printedTime = at(minute), sentAtMs = ms(minute) + 20_000, receivedAtMs = ms(minute) + 25_000,
    )

    /** "TEST0000003. Ksh 1,250 sent to JANE EXAMPLE 0700000012 on 10/11/26 at 10:05 AM. Fee: Ksh 13 Bal: Ksh 8,410.55." */
    private fun send(k: String, amount: Long, id: String, minute: Long, balance: Long?, fee: Long, to: String, number: String) = ParsedEvent(
        messageKey = MessageKey(k), provider = Provider.AIRTEL_MONEY, template = TemplateId("airtel.send_to_person"), parserVersion = 1,
        kind = EventKind.SEND_TO_PERSON, amount = kes(amount), fee = kes(fee), balanceAfter = balance?.let(::kes), counterpartyName = to,
        counterpartyNumber = number, primaryId = id, printedTime = at(minute), sentAtMs = ms(minute) + 20_000, receivedAtMs = ms(minute) + 25_000,
    )

    /** "Dear Customer a Debit has been made for KES5,000.00 on your Account XX0000 VIA Digital/Branch Banking ..." */
    private fun debit(k: String, amount: Long, minute: Long, balance: Long? = null) = ParsedEvent(
        messageKey = MessageKey(k), provider = Provider.ABSA, template = TemplateId("absa.account_debit"), parserVersion = 1,
        kind = EventKind.ACCOUNT_DEBIT, amount = kes(amount), balanceAfter = balance?.let(::kes), accountReference = "XX0000",
        sentAtMs = ms(minute), receivedAtMs = ms(minute) + 2_000,
    )

    /** "Dear Customer a Credit has been made for KES 2,500.00 on your Account XX0000 VIA Digital/Branch Banking ..." */
    private fun credit(k: String, amount: Long, minute: Long, balance: Long? = null) = ParsedEvent(
        messageKey = MessageKey(k), provider = Provider.ABSA, template = TemplateId("absa.account_credit"), parserVersion = 1,
        kind = EventKind.ACCOUNT_CREDIT, amount = kes(amount), balanceAfter = balance?.let(::kes), accountReference = "XX0000",
        sentAtMs = ms(minute), receivedAtMs = ms(minute) + 2_000,
    )

    /** "KES 1,000 sent to JANE EXAMPLE A/C ****9999. EXAMPLE BANK na Pesalink." */
    private fun pesaLinkSent(k: String, amount: Long, minute: Long, to: String) = ParsedEvent(
        messageKey = MessageKey(k), provider = Provider.PESALINK, template = TemplateId("pesalink.sent"), parserVersion = 1,
        kind = EventKind.EVIDENCE_SENT, amount = kes(amount), counterpartyName = to, accountReference = "****9999",
        counterpartyInstitution = "EXAMPLE BANK", sentAtMs = ms(minute), receivedAtMs = ms(minute) + 500,
    )

    private fun build(vararg events: ParsedEvent, own: OwnIdentity = app, decisions: OwnerDecisions = OwnerDecisions(), settings: EngineSettings = EngineSettings()): Ledger {
        val ledger = engine.build(events.toList(), own, settings, decisions)
        // The same events in any order, or twice over, give the same ledger.
        val random = Random(7)
        repeat(8) { assertEquals(ledger, engine.build(events.toList().shuffled(random), own, settings, decisions)) }
        assertEquals(ledger, engine.build(events.toList() + events.toList().reversed(), own, settings, decisions))
        assertNothingDoubleCounted(ledger)
        return ledger
    }

    /** Transfer sides are never in money in or out, and every fee is in the fees line. */
    private fun assertNothingDoubleCounted(ledger: Ledger) {
        val months = ledger.entries.map { YearMonth.from(java.time.Instant.ofEpochMilli(it.occurredAtMs).atZone(NAIROBI)) }.toSet()
        for (m in months) for (t in totals(ledger, m).byCurrency.values) {
            val counted = (t.moneyIn.lines + t.moneyOut.lines).map { it.key }.toSet()
            val transferSides = ledger.entries.filter { it.treatment == Treatment.TRANSFER || it.treatment == Treatment.PROBABLE_TRANSFER }.map { it.key }
            assertTrue(transferSides.none { it in counted }, "a transfer side is counted as money in or out")
            val feeKeys = t.fees.lines.map { it.key }.toSet()
            val inMonth = ledger.entries.filter { YearMonth.from(java.time.Instant.ofEpochMilli(it.occurredAtMs).atZone(NAIROBI)) == m }
            assertTrue(inMonth.filter { (it.fee?.minorUnits ?: 0) > 0 && it.treatment != Treatment.UNSETTLED_HOLD }.all { it.key in feeKeys }, "a fee is missing from fees")
        }
    }

    private fun Ledger.of(k: String): LedgerEntry = entries.single { MessageKey(k) in it.messageKeys }
    private fun Ledger.review(reason: ReviewReason): List<Set<String>> =
        review.filter { it.reason == reason }.map { item -> item.entries.map { k -> entries.single { it.key == k }.messageKeys.single().value }.toSet() }
    private fun am(id: String) = TransactionKey.ofAirtelId(id)
    private fun msg(k: String) = TransactionKey.ofMessage(MessageKey(k))

    // ------------------------------------------------------------ Absa to Airtel Money

    @Test
    fun `a top-up from Absa pairs on the bank's name with no names registered`() {
        // Before this change: both sides were probable transfers waiting for review, every time.
        val ledger = build(debit("d", 5_000, 0), receipt("r", 5_000, "TEST0000001", 1, 6_000, "ABSA BANK KENYA"))
        assertEquals(listOf(Transfer(msg("d"), am("TEST0000001"), MatchBasis.OWN_BANK_SENDER)), ledger.transfers)
        assertEquals(Treatment.TRANSFER, ledger.of("d").treatment)
        assertEquals(Treatment.TRANSFER, ledger.of("r").treatment)
        assertEquals(emptyList(), ledger.review)
    }

    /**
     * The known limit of pairing on the bank's name (decided to keep it; recorded in the build log):
     * the owner's own Absa debit with no recipient printed, and within ten minutes a friend's send
     * of the same amount from their own Absa account to the owner's Airtel Money, which also names
     * the bank. The engine cannot tell this from a top-up, so both sides are set aside as a
     * transfer. The owner's real history has no such case (every receipt naming the bank was a
     * top-up); the month's "Set aside" marks these matches and offers "Not a transfer".
     */
    @Test
    fun `a friend's send from Absa minutes after the owner's own Absa debit of the same amount pairs as a top-up`() {
        val ledger = build(debit("d", 2_000, 0), receipt("r", 2_000, "TEST0000001", 6, 3_000, "ABSA BANK KENYA"))
        assertEquals(listOf(Transfer(msg("d"), am("TEST0000001"), MatchBasis.OWN_BANK_SENDER)), ledger.transfers)
        assertEquals(Treatment.TRANSFER, ledger.of("d").treatment)
        assertEquals(Treatment.TRANSFER, ledger.of("r").treatment)
    }

    @Test
    fun `Not a transfer on a bank-name match makes the debit spending and the receipt income`() {
        val events = arrayOf(debit("d", 2_000, 0), receipt("r", 2_000, "TEST0000001", 6, 3_000, "ABSA BANK KENYA"))
        // What the app's one tap records: a "not a transfer" mark on each side.
        val ledger = build(*events, decisions = OwnerDecisions(notTransfers = setOf(msg("d"), am("TEST0000001"))))
        assertEquals(emptyList(), ledger.transfers)
        assertEquals(Treatment.SPENDING, ledger.of("d").treatment)
        assertEquals(Treatment.INCOME, ledger.of("r").treatment)
        val t = totals(ledger, YearMonth.of(2026, 11)).byCurrency.getValue("KES")
        assertEquals(kes(2_000), t.moneyOut.total)
        assertEquals(kes(2_000), t.moneyIn.total)
        assertEquals(emptyList(), ledger.review)
    }

    @Test
    fun `the bank's name must be a whole word`() {
        // "ABSALOM" is a person, not the bank: the pair stays a probable transfer for review.
        val ledger = build(debit("d", 5_000, 0), receipt("r", 5_000, "TEST0000001", 1, 6_000, "ABSALOM EXAMPLE"))
        assertEquals(emptyList(), ledger.transfers)
        assertEquals(listOf(setOf("d", "r")), ledger.review(ReviewReason.UNCONFIRMED_TRANSFER))
    }

    @Test
    fun `the Airtel side may arrive before the Absa side`() {
        val ledger = build(receipt("r", 5_000, "TEST0000001", 0, 6_000, "ABSA BANK KENYA"), debit("d", 5_000, 4))
        assertEquals(listOf(Transfer(msg("d"), am("TEST0000001"), MatchBasis.OWN_BANK_SENDER)), ledger.transfers)
    }

    @Test
    fun `two top-ups of the same amount minutes apart both pair`() {
        // Before this change: all four were one ambiguous group, so 10,000 sat in review.
        val ledger = build(
            debit("d1", 2_000, 0), receipt("r1", 2_000, "TEST0000001", 1, 3_000, "ABSA BANK KENYA"),
            debit("d2", 2_000, 5), receipt("r2", 2_000, "TEST0000002", 6, 5_000, "ABSA BANK KENYA"),
        )
        assertEquals(
            listOf(
                Transfer(msg("d1"), am("TEST0000001"), MatchBasis.OWN_BANK_SENDER),
                Transfer(msg("d2"), am("TEST0000002"), MatchBasis.OWN_BANK_SENDER),
            ),
            ledger.transfers,
        )
        assertEquals(emptyList(), ledger.review)
    }

    @Test
    fun `two Absa debits and one top-up of the same amount go to review, counted nowhere`() {
        val ledger = build(debit("d1", 2_000, 0), debit("d2", 2_000, 3), receipt("r", 2_000, "TEST0000001", 1, 3_000, "ABSA BANK KENYA"))
        assertEquals(emptyList(), ledger.transfers)
        assertEquals(listOf(setOf("d1", "d2", "r")), ledger.review(ReviewReason.AMBIGUOUS_TRANSFER))
        assertTrue(ledger.entries.all { it.treatment == Treatment.PROBABLE_TRANSFER })
    }

    @Test
    fun `a late Absa alert from the bank goes to review rather than pairing on the bank's name alone`() {
        // Before this change: KSh 5,000 spent at Absa and KSh 5,000 earned on Airtel Money. The bank
        // sends every Absa-to-Airtel payment, so beyond ten minutes its name alone is not enough.
        val ledger = build(receipt("r", 5_000, "TEST0000001", 0, 6_000, "ABSA BANK KENYA"), debit("d", 5_000, 100))
        assertEquals(emptyList(), ledger.transfers)
        assertEquals(listOf(setOf("r", "d")), ledger.review(ReviewReason.UNCONFIRMED_TRANSFER))
        assertEquals(Treatment.PROBABLE_TRANSFER, ledger.of("d").treatment)
    }

    @Test
    fun `a late alert on the owner's own name still pairs`() {
        val named = app.copy(names = listOf("JANE EXAMPLE"))
        val ledger = build(receipt("r", 5_000, "TEST0000001", 0, 6_000, "JANE EXAMPLE"), debit("d", 5_000, 47), own = named)
        assertEquals(listOf(Transfer(msg("d"), am("TEST0000001"), MatchBasis.OWN_IDENTITY)), ledger.transfers)
        assertEquals(emptyList(), ledger.review)
    }

    @Test
    fun `a late alert with two candidates goes to review`() {
        val named = app.copy(names = listOf("JANE EXAMPLE"))
        val ledger = build(receipt("r", 5_000, "TEST0000001", 0, 6_000, "JANE EXAMPLE"), debit("d1", 5_000, 40), debit("d2", 5_000, 70), own = named)
        assertEquals(emptyList(), ledger.transfers)
        assertEquals(listOf(setOf("r", "d1", "d2")), ledger.review(ReviewReason.AMBIGUOUS_TRANSFER))
    }

    @Test
    fun `beyond the late window nothing pairs`() {
        val ledger = build(receipt("r", 5_000, "TEST0000001", 0, 6_000, "ABSA BANK KENYA"), debit("d", 5_000, 121))
        assertEquals(Treatment.SPENDING, ledger.of("d").treatment)
        // The receipt from the bank is still not income: a one-sided transfer for review.
        assertEquals(listOf(Transfer(null, am("TEST0000001"), MatchBasis.OWN_BANK_SENDER)), ledger.transfers)
        assertEquals(listOf(setOf("r")), ledger.review(ReviewReason.ONE_SIDED_TRANSFER))
    }

    @Test
    fun `an unconfirmed pair never pairs late`() {
        // A stranger's receipt (no bank, no own name) 40 minutes from a debit is two ordinary movements.
        val ledger = build(receipt("r", 5_000, "TEST0000001", 0, 6_000, "JOHN EXAMPLE"), debit("d", 5_000, 40))
        assertEquals(Treatment.INCOME, ledger.of("r").treatment)
        assertEquals(Treatment.SPENDING, ledger.of("d").treatment)
        assertEquals(emptyList(), ledger.review)
    }

    @Test
    fun `a top-up whose Absa alert never came is a one-sided transfer, not income`() {
        // Before this change: KSh 5,000 of income that never was.
        val ledger = build(receipt("r", 5_000, "TEST0000001", 0, 6_000, "ABSA BANK KENYA"))
        assertEquals(listOf(Transfer(null, am("TEST0000001"), MatchBasis.OWN_BANK_SENDER)), ledger.transfers)
        assertEquals(listOf(setOf("r")), ledger.review(ReviewReason.ONE_SIDED_TRANSFER))
    }

    @Test
    fun `the owner can say money from the bank was not theirs, and it becomes income`() {
        val r = receipt("r", 5_000, "TEST0000001", 0, 6_000, "ABSA BANK KENYA")
        val ledger = build(r, decisions = OwnerDecisions(notTransfers = setOf(am("TEST0000001"))))
        assertEquals(Treatment.INCOME, ledger.of("r").treatment)
        assertEquals(emptyList(), ledger.transfers)
        assertEquals(emptyList(), ledger.review)
        assertEquals(emptyList(), ledger.staleDecisions)
    }

    @Test
    fun `not a transfer also stops pairing, and a stale answer is listed`() {
        val ledger = build(
            debit("d", 5_000, 0), receipt("r", 5_000, "TEST0000001", 1, 6_000, "ABSA BANK KENYA"),
            decisions = OwnerDecisions(notTransfers = setOf(msg("d"), msg("gone"))),
        )
        assertEquals(Treatment.SPENDING, ledger.of("d").treatment)
        // The receipt still names the bank, so it is a one-sided transfer until the owner answers for it too.
        assertEquals(Treatment.TRANSFER, ledger.of("r").treatment)
        assertEquals(listOf(StaleDecision(DecisionKind.NOT_TRANSFER, listOf(msg("gone")))), ledger.staleDecisions)
    }

    @Test
    fun `the owner's own confirmation wins over not a transfer`() {
        val ledger = build(
            debit("d", 5_000, 0), receipt("r", 5_000, "TEST0000001", 1, 6_000, "JOHN EXAMPLE"),
            decisions = OwnerDecisions(confirmedTransfers = setOf(msg("d") to am("TEST0000001")), notTransfers = setOf(msg("d"))),
        )
        assertEquals(listOf(Transfer(msg("d"), am("TEST0000001"), MatchBasis.OWNER_CONFIRMED)), ledger.transfers)
    }

    // ------------------------------------------------------------ transfers to someone else

    @Test
    fun `money from another phone is never the other side of an Absa debit`() {
        // Same amount, same minute: but the receipt prints a number that is not the owner's.
        val ledger = build(debit("d", 3_000, 0), receipt("r", 3_000, "TEST0000001", 1, 4_000, "JOHN EXAMPLE", number = "0700000050"))
        assertEquals(Treatment.SPENDING, ledger.of("d").treatment)
        assertEquals(Treatment.INCOME, ledger.of("r").treatment)
        assertEquals(emptyList(), ledger.review)
    }

    @Test
    fun `an Absa debit sent to someone else by PesaLink never pairs with a top-up`() {
        val ledger = build(
            debit("d", 3_000, 0), pesaLinkSent("p", 3_000, 0, "JOHN EXAMPLE"), receipt("r", 3_000, "TEST0000001", 1, 4_000, "ABSA BANK KENYA"),
        )
        assertEquals(Treatment.SPENDING, ledger.of("d").treatment)
        assertEquals("JOHN EXAMPLE", ledger.of("d").counterpartyName)
        assertEquals(listOf(Transfer(null, am("TEST0000001"), MatchBasis.OWN_BANK_SENDER)), ledger.transfers)
    }

    @Test
    fun `a payment into someone else's Absa account is spending even beside a same-amount credit`() {
        val ledger = build(
            paybill("p", 2_500, "TEST0000001", 0, 1_000, 30, "ABSA BANK KENYA", "2049999999"), credit("c", 2_500, 1),
        )
        assertEquals(Treatment.SPENDING, ledger.of("p").treatment)
        assertEquals(Treatment.INCOME, ledger.of("c").treatment)
        assertEquals(emptyList(), ledger.review)
    }

    @Test
    fun `a send to a person is never a transfer to Absa`() {
        val ledger = build(send("s", 2_500, "TEST0000001", 0, 1_000, 13, "JANE EXAMPLE", "0700000012"), credit("c", 2_500, 1))
        assertEquals(Treatment.SPENDING, ledger.of("s").treatment)
        assertEquals(Treatment.INCOME, ledger.of("c").treatment)
    }

    // ------------------------------------------------------------ Airtel Money to Absa, and fees

    @Test
    fun `Airtel Money to Absa pairs on the owner's account, and its fee stays a fee`() {
        val ledger = build(paybill("p", 2_500, "TEST0000001", 0, 1_000, 30, "ABSA BANK KENYA", "2040000000"), credit("c", 2_500, 2))
        assertEquals(listOf(Transfer(am("TEST0000001"), msg("c"), MatchBasis.PAYBILL_ACCOUNT)), ledger.transfers)
        val t = totals(ledger, YearMonth.of(2026, 11)).byCurrency.getValue("KES")
        assertEquals(kes(30), t.fees.total)
        assertEquals(kes(0), t.moneyOut.total)
        assertEquals(kes(0), t.moneyIn.total)
        assertEquals(kes(2_500), t.transfersOut.total)
        assertEquals(kes(2_500), t.transfersIn.total)
    }

    @Test
    fun `Airtel Money to Absa with the Absa credit missing is a one-sided transfer whose fee still counts`() {
        val ledger = build(paybill("p", 2_500, "TEST0000001", 0, 1_000, 30, "ABSA BANK KENYA", "2040000000"))
        assertEquals(listOf(Transfer(am("TEST0000001"), null, MatchBasis.PAYBILL_ACCOUNT)), ledger.transfers)
        assertEquals(kes(30), totals(ledger, YearMonth.of(2026, 11)).byCurrency.getValue("KES").fees.total)
    }

    @Test
    fun `round trips on one day pair each way`() {
        val ledger = build(
            debit("d", 4_000, 0), receipt("r", 4_000, "TEST0000001", 1, 5_000, "ABSA BANK KENYA"),
            paybill("p", 4_000, "TEST0000002", 300, 970, 30, "ABSA BANK KENYA", "2040000000"), credit("c", 4_000, 302),
        )
        assertEquals(
            setOf(
                Transfer(msg("d"), am("TEST0000001"), MatchBasis.OWN_BANK_SENDER),
                Transfer(am("TEST0000002"), msg("c"), MatchBasis.PAYBILL_ACCOUNT),
            ),
            ledger.transfers.toSet(),
        )
        assertEquals(emptyList(), ledger.review)
    }

    // ------------------------------------------------------------ PesaLink to the owner's own account

    @Test
    fun `PesaLink to the owner's own name at another bank is a one-sided transfer once the name is known`() {
        val events = arrayOf(debit("d", 10_000, 0), pesaLinkSent("p", 10_000, 0, "JANE EXAMPLE"))
        assertEquals(Treatment.SPENDING, build(*events).of("d").treatment, "with no name registered there is no way to tell")
        val named = build(*events, own = app.copy(names = listOf("JANE EXAMPLE")))
        assertEquals(listOf(Transfer(msg("d"), null, MatchBasis.OWN_IDENTITY)), named.transfers)
    }

    // ------------------------------------------------------------ balance evidence

    @Test
    fun `a late pair from the bank is confirmed when both sides print balances that moved by exactly the amount`() {
        // Absa does not print a balance today; this is the rule for the day a template does.
        val ledger = build(
            debit("d0", 100, 0, balance = 20_000), receipt("r0", 100, "TEST0000009", 0, 1_100, "JOHN EXAMPLE"),
            receipt("r", 5_000, "TEST0000001", 60, 6_100, "ABSA BANK KENYA"), debit("d", 5_000, 100, balance = 15_000),
        )
        assertTrue(Transfer(msg("d"), am("TEST0000001"), MatchBasis.BALANCES) in ledger.transfers)
    }

    @Test
    fun `a balance that did not move by the amount confirms nothing`() {
        val ledger = build(
            debit("d0", 100, 0, balance = 20_000), receipt("r0", 100, "TEST0000009", 0, 1_100, "JOHN EXAMPLE"),
            receipt("r", 5_000, "TEST0000001", 60, 6_100, "ABSA BANK KENYA"), debit("d", 5_000, 100, balance = 14_000),
        )
        assertTrue(ledger.transfers.none { it.out == msg("d") })
        assertTrue(setOf("d", "r") in ledger.review(ReviewReason.UNCONFIRMED_TRANSFER))
    }

    @Test
    fun `balances that add up never make a stranger's money a transfer`() {
        // Balances show no message is missing, not whose money it was.
        val ledger = build(
            debit("d0", 100, 0, balance = 20_000), receipt("r0", 100, "TEST0000009", 0, 1_100, "JOHN EXAMPLE"),
            debit("d", 5_000, 60, balance = 15_000), receipt("r", 5_000, "TEST0000001", 61, 6_100, "JOHN EXAMPLE"),
        )
        assertTrue(ledger.transfers.none { it.out == msg("d") })
        assertTrue(setOf("d", "r") in ledger.review(ReviewReason.UNCONFIRMED_TRANSFER))
    }

    @Test
    fun `an Airtel-only balance check never confirms a pair on its own`() {
        val ledger = build(
            receipt("r0", 100, "TEST0000009", 0, 1_100, "JOHN EXAMPLE"),
            debit("d", 5_000, 60), receipt("r", 5_000, "TEST0000001", 61, 6_100, "JOHN EXAMPLE"),
        )
        assertEquals(listOf(setOf("d", "r")), ledger.review(ReviewReason.UNCONFIRMED_TRANSFER))
    }

    @Test
    fun `a receipt from the bank pairs even when it prints a number that is not the owner's`() {
        val ledger = build(debit("d", 5_000, 0), receipt("r", 5_000, "TEST0000001", 1, 6_000, "ABSA BANK KENYA", number = "0700000050"))
        assertEquals(listOf(Transfer(msg("d"), am("TEST0000001"), MatchBasis.OWN_BANK_SENDER)), ledger.transfers)
    }

    @Test
    fun `pending Absa holds are never transfer candidates`() {
        val hold = debit("d", 5_000, 0).copy(status = EventStatus.PENDING)
        val ledger = build(hold, receipt("r", 5_000, "TEST0000001", 1, 6_000, "ABSA BANK KENYA"))
        assertTrue(ledger.transfers.none { it.out != null })
    }
}
