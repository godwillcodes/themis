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
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Synthetic scenarios, one per rule. Every value is made up. */
class LedgerEngineTest {

    private val engine = LedgerEngine()
    private val own = OwnIdentity(airtelNumber = "0700000001", absaEnding = "0000", names = listOf("JANE EXAMPLE"))

    // ------------------------------------------------------------ builders

    private val base: LocalDateTime = LocalDateTime.of(2026, 3, 10, 10, 0)
    private fun at(minutes: Long): LocalDateTime = base.plusMinutes(minutes)
    private fun ms(minutes: Long): Long = at(minutes).atZone(NAIROBI).toInstant().toEpochMilli()
    private fun kes(whole: Long) = Money(whole * 100)
    private fun key(name: String) = MessageKey(name)

    private fun airtel(
        k: String,
        template: String,
        kind: EventKind,
        amount: Long,
        id: String?,
        minute: Long?,
        balance: Long?,
        fee: Long? = null,
        name: String? = null,
        number: String? = null,
        ref: String? = null,
        secondary: String? = null,
        sentMinute: Long = minute ?: 0,
        status: EventStatus = EventStatus.COMPLETED,
    ) = ParsedEvent(
        messageKey = key(k), provider = Provider.AIRTEL_MONEY, template = TemplateId(template), parserVersion = 1,
        kind = kind, status = status, amount = kes(amount), fee = fee?.let { kes(it) }, balanceAfter = balance?.let { kes(it) },
        counterpartyName = name, counterpartyNumber = number, accountReference = ref,
        primaryId = id, secondaryId = secondary, printedTime = minute?.let { at(it) },
        sentAtMs = ms(sentMinute), receivedAtMs = ms(sentMinute) + 1000,
    )

    private fun absa(
        k: String,
        template: String,
        kind: EventKind,
        amount: Money,
        sentMs: Long,
        status: EventStatus = EventStatus.COMPLETED,
        name: String? = null,
        ref: String? = "XX0000",
        primary: String? = null,
        secondary: String? = null,
    ) = ParsedEvent(
        messageKey = key(k), provider = Provider.ABSA, template = TemplateId(template), parserVersion = 1,
        kind = kind, status = status, amount = amount, counterpartyName = name, accountReference = ref,
        primaryId = primary, secondaryId = secondary, sentAtMs = sentMs, receivedAtMs = sentMs + 2000,
    )

    private fun absaDebit(k: String, amount: Long, sentMs: Long) =
        absa(k, "absa.account_debit", EventKind.ACCOUNT_DEBIT, kes(amount), sentMs)

    private fun absaCredit(k: String, amount: Long, sentMs: Long) =
        absa(k, "absa.account_credit", EventKind.ACCOUNT_CREDIT, kes(amount), sentMs)

    private fun card(k: String, amount: Money, sentMs: Long, merchant: String, pending: Boolean = false) =
        absa(
            k, "absa.card_debit", EventKind.CARD_DEBIT, amount, sentMs,
            status = if (pending) EventStatus.PENDING else EventStatus.COMPLETED, name = merchant,
        )

    private fun receipt(k: String, amount: Long, id: String, minute: Long, balance: Long, name: String, number: String? = null) =
        airtel(k, "airtel.received", EventKind.RECEIPT, amount, id, minute, balance, name = name, number = number)

    private fun pesalinkSent(k: String, amount: Long, sentMs: Long, name: String = "JOHN SAMPLE") = ParsedEvent(
        messageKey = key(k), provider = Provider.PESALINK, template = TemplateId("pesalink.sent"), parserVersion = 1,
        kind = EventKind.EVIDENCE_SENT, amount = kes(amount), counterpartyName = name, accountReference = "****9999",
        counterpartyInstitution = "EXAMPLE BANK", sentAtMs = sentMs, receivedAtMs = sentMs + 500,
    )

    private fun token(k: String, amount: Long, minute: Long, wh: Long) = ParsedEvent(
        messageKey = key(k), provider = Provider.KENYA_POWER, template = TemplateId("kplc.token"), parserVersion = 1,
        kind = EventKind.ELECTRICITY_TOKEN, amount = kes(amount), energyWh = wh, printedTime = at(minute),
        sentAtMs = ms(minute), receivedAtMs = ms(minute) + 500,
    )

    private fun build(vararg events: ParsedEvent, identity: OwnIdentity = own, settings: EngineSettings = EngineSettings()) =
        engine.build(events.toList(), identity, settings)

    private fun Ledger.entry(k: String): LedgerEntry = entries.single { key(k) in it.messageKeys }
    private fun msgKey(k: String) = TransactionKey.ofMessage(key(k))

    private fun assertEveryMessageOnce(ledger: Ledger, events: List<ParsedEvent>) {
        val placed = ledger.entries.flatMap { it.messageKeys } + ledger.orphanEvidence.map { it.message }
        assertEquals(placed.size, placed.toSet().size, "a message appears twice")
        assertEquals(events.filter { it.status != EventStatus.FAILED }.map { it.messageKey }.toSet(), placed.toSet())
    }

    // ------------------------------------------------------------ rule 1: merge by ID

    @Test
    fun `two till messages with one ID become one entry with the merchant name`() {
        val generic = airtel("t1", "airtel.till_generic", EventKind.PAYMENT, 500, "TEST0000001", 5, 9500, fee = 0, secondary = "MPX0000001")
        val named = airtel(
            "t2", "airtel.pay_account", EventKind.PAYMENT, 500, "TEST0000001", null, 9500,
            fee = 0, name = "EXAMPLE SHOP", ref = "TILL", secondary = "MPX0000001", sentMinute = 6,
        )
        val ledger = build(named, generic)
        val e = ledger.entries.single()
        assertEquals(TransactionKey.ofAirtelId("TEST0000001"), e.key)
        assertEquals("EXAMPLE SHOP", e.counterpartyName)
        assertEquals(setOf(key("t1"), key("t2")), e.messageKeys)
        assertEquals(ms(5), e.occurredAtMs, "the printed time comes from the message that has one")
        assertEquals(false, e.timeIsApproximate)
        assertEquals(setOf("TEST0000001", "MPX0000001"), e.ids)
        assertEquals(Treatment.SPENDING, e.treatment)
    }

    // ------------------------------------------------------------ rule 2: match by reference

    @Test
    fun `a reference printed on both sides links a transfer on that alone`() {
        val pay = airtel(
            "p1", "airtel.pay_account", EventKind.PAYMENT, 2000, "TEST0000002", 0, 8000,
            fee = 20, name = "SOME PAYBILL", ref = "ACC1", secondary = "MPREF00001",
        )
        // Different amount and far outside the window: the reference alone links them. The reference
        // arrives on the M-PESA evidence (EVIDENCE_RECEIVED, as the parser emits it), which joins the credit.
        val credit = absaCredit("c1", 1980, ms(90))
        val evidence = absa("c1-ev", "absa.mpesa_received", EventKind.EVIDENCE_RECEIVED, kes(1980), ms(91), secondary = "MPREF00001")
        val ledger = build(pay, credit, evidence)
        assertEquals(setOf(key("c1"), key("c1-ev")), ledger.entry("c1").messageKeys)
        val t = ledger.transfers.single()
        assertEquals(MatchBasis.REFERENCE, t.matchedBy)
        assertEquals(TransactionKey.ofAirtelId("TEST0000002"), t.out)
        assertEquals(msgKey("c1"), t.into)
        assertTrue(ledger.entries.all { it.treatment == Treatment.TRANSFER })
        assertEquals(kes(20), ledger.entry("p1").fee, "a fee on a transfer stays on the fee field")
    }

    // ------------------------------------------------------------ rule 3: evidence

    @Test
    fun `PesaLink evidence merges into the nearest same-amount debit and never changes its key`() {
        val near = absaDebit("d1", 3000, ms(10))
        val far = absaDebit("d2", 3000, ms(2))
        // Arrives after the alert but carries an earlier time.
        val evidence = pesalinkSent("e1", 3000, ms(9))
        val ledger = build(evidence, far, near)
        val merged = ledger.entry("e1")
        assertEquals(msgKey("d1"), merged.key)
        assertEquals("JOHN SAMPLE", merged.counterpartyName)
        assertEquals("EXAMPLE BANK", merged.counterpartyInstitution)
        assertEquals(setOf(key("d1"), key("e1")), merged.messageKeys)
        assertEquals(ms(10), merged.occurredAtMs)
        assertNull(ledger.entry("d2").counterpartyName)
        assertTrue(ledger.orphanEvidence.isEmpty())
    }

    @Test
    fun `evidence that fits two debits equally merges into neither and goes to review`() {
        val a = absaDebit("d1", 3000, ms(5))
        val b = absaDebit("d2", 3000, ms(15))
        val evidence = pesalinkSent("e1", 3000, ms(10))
        val ledger = build(a, b, evidence)
        assertTrue(ledger.entries.all { it.counterpartyName == null })
        assertEquals(listOf(OrphanEvidence(key("e1"), EventKind.EVIDENCE_SENT, UncountedReason.AMBIGUOUS_EVIDENCE)), ledger.orphanEvidence)
        val item = ledger.review.single { it.reason == ReviewReason.AMBIGUOUS_EVIDENCE }
        assertEquals(setOf(msgKey("d1"), msgKey("d2")), item.entries.toSet())
        assertEquals(listOf(key("e1")), item.messages)
        assertEveryMessageOnce(ledger, listOf(a, b, evidence))
    }

    @Test
    fun `evidence without an account alert is kept apart and out of totals`() {
        val evidence = pesalinkSent("e1", 3000, ms(0))
        val outside = absaDebit("d1", 3000, ms(30))
        val ledger = build(evidence, outside)
        assertEquals(listOf(OrphanEvidence(key("e1"), EventKind.EVIDENCE_SENT, UncountedReason.EVIDENCE_WITHOUT_ALERT)), ledger.orphanEvidence)
        assertEquals(ReviewReason.EVIDENCE_WITHOUT_ALERT, ledger.review.single().reason)
        assertEquals(1, ledger.entries.size)
    }

    @Test
    fun `an Absa M-PESA confirmation merges into the debit and gains recipient and references`() {
        val debit = absaDebit("d1", 1500, ms(0))
        val confirmation = absa(
            "e1", "absa.mpesa_payment", EventKind.EVIDENCE_SENT, kes(1500), ms(1),
            name = "EXAMPLE STORE", ref = "0700000050", primary = "TEST0000009", secondary = "MPREF00009",
        )
        val ledger = build(debit, confirmation)
        val e = ledger.entries.single()
        assertEquals(msgKey("d1"), e.key)
        assertEquals("EXAMPLE STORE", e.counterpartyName)
        assertEquals("0700000050", e.counterpartyNumber)
        assertEquals(setOf("TEST0000009", "MPREF00009"), e.ids)
        assertEquals(Treatment.SPENDING, e.treatment)
    }

    @Test
    fun `a Kenya Power token enriches the electricity payment of the same amount`() {
        val bill = airtel("b1", "airtel.electricity", EventKind.PAYMENT, 1000, "TEST0000003", 0, 5000, fee = 0, name = "KENYA POWER PREPAID")
        val kp = token("k1", 1000, 1, 41_500)
        val ledger = build(kp, bill)
        val e = ledger.entries.single()
        assertEquals(41_500L, e.energyWh)
        assertEquals(setOf(key("b1"), key("k1")), e.messageKeys)
        assertEquals(TransactionKey.ofAirtelId("TEST0000003"), e.key)
    }

    // ------------------------------------------------------------ rule 4: transfers

    @Test
    fun `an Absa debit pairs with an Airtel receipt from the owner`() {
        val debit = absaDebit("d1", 4000, ms(0))
        val rec = receipt("r1", 4000, "TEST0000004", 2, 4000, "Jane Example")
        val ledger = build(debit, rec)
        assertEquals(Transfer(msgKey("d1"), TransactionKey.ofAirtelId("TEST0000004"), MatchBasis.OWN_IDENTITY), ledger.transfers.single())
        assertTrue(ledger.entries.all { it.treatment == Treatment.TRANSFER })
        assertTrue(ledger.review.isEmpty())
    }

    @Test
    fun `the owner's number also confirms a transfer`() {
        val debit = absaDebit("d1", 4000, ms(0))
        val rec = receipt("r1", 4000, "TEST0000004", 2, 4000, "SOMEONE", number = "254700000001")
        assertEquals(MatchBasis.OWN_IDENTITY, build(debit, rec).transfers.single().matchedBy)
    }

    @Test
    fun `a receipt from someone else is only a probable transfer`() {
        val debit = absaDebit("d1", 4000, ms(0))
        val rec = receipt("r1", 4000, "TEST0000004", 2, 4000, "JOHN SAMPLE")
        val ledger = build(debit, rec)
        assertTrue(ledger.transfers.isEmpty())
        assertTrue(ledger.entries.all { it.treatment == Treatment.PROBABLE_TRANSFER })
        val item = ledger.review.single()
        assertEquals(ReviewReason.UNCONFIRMED_TRANSFER, item.reason)
        assertEquals(2, item.entries.size)
    }

    @Test
    fun `two candidates pair nothing`() {
        val d1 = absaDebit("d1", 4000, ms(0))
        val d2 = absaDebit("d2", 4000, ms(3))
        val rec = receipt("r1", 4000, "TEST0000004", 2, 4000, "JANE EXAMPLE")
        val ledger = build(d1, d2, rec)
        assertTrue(ledger.transfers.isEmpty())
        assertTrue(ledger.entries.all { it.treatment == Treatment.PROBABLE_TRANSFER })
        assertEquals(ReviewReason.AMBIGUOUS_TRANSFER, ledger.review.single().reason)
        assertEquals(3, ledger.review.single().entries.size)
    }

    @Test
    fun `a debit that gained a recipient from evidence does not pair`() {
        val debit = absaDebit("d1", 4000, ms(0))
        val evidence = pesalinkSent("e1", 4000, ms(0))
        val rec = receipt("r1", 4000, "TEST0000004", 2, 4000, "JANE EXAMPLE")
        val ledger = build(debit, evidence, rec)
        // The owner's receipt pairs with nothing, so it is a one-sided transfer (decision D1).
        assertEquals(listOf(Transfer(null, TransactionKey.ofAirtelId("TEST0000004"), MatchBasis.OWN_IDENTITY)), ledger.transfers)
        assertEquals(Treatment.SPENDING, ledger.entry("d1").treatment)
        assertEquals(Treatment.TRANSFER, ledger.entry("r1").treatment)
        assertEquals(listOf(TransactionKey.ofAirtelId("TEST0000004")), ledger.review.single { it.reason == ReviewReason.ONE_SIDED_TRANSFER }.entries)
    }

    @Test
    fun `outside the window nothing pairs`() {
        val debit = absaDebit("d1", 4000, ms(0))
        val rec = receipt("r1", 4000, "TEST0000004", 11, 4000, "JOHN SAMPLE")
        val ledger = build(debit, rec)
        assertEquals(Treatment.SPENDING, ledger.entry("d1").treatment)
        assertEquals(Treatment.INCOME, ledger.entry("r1").treatment)
    }

    @Test
    fun `an Airtel payment to the bank paybill with the owner's account pairs with the Absa credit`() {
        val pay = airtel(
            "p1", "airtel.pay_account", EventKind.PAYMENT, 2500, "TEST0000005", 0, 1000,
            fee = 30, name = "ABSA BANK KENYA", ref = "2040000000",
        )
        val credit = absaCredit("c1", 2500, ms(1))
        val ledger = build(pay, credit)
        assertEquals(Transfer(TransactionKey.ofAirtelId("TEST0000005"), msgKey("c1"), MatchBasis.PAYBILL_ACCOUNT), ledger.transfers.single())
        assertEquals(kes(30), ledger.entry("p1").fee)
    }

    @Test
    fun `pairing is one to one`() {
        val d1 = absaDebit("d1", 4000, ms(0))
        val r1 = receipt("r1", 4000, "TEST0000004", 1, 4000, "JANE EXAMPLE")
        val d2 = absaDebit("d2", 4000, ms(30))
        val r2 = receipt("r2", 4000, "TEST0000006", 31, 8000, "JANE EXAMPLE")
        val ledger = build(d1, r1, d2, r2)
        assertEquals(2, ledger.transfers.size)
        assertEquals(4, ledger.transfers.flatMap { listOf(it.out, it.into) }.toSet().size)
    }

    // ------------------------------------------------------------ ordering and balances

    @Test
    fun `entries in one minute are ordered by balance continuity, not by ID`() {
        val first = airtel("a1", "airtel.send_to_person", EventKind.SEND_TO_PERSON, 100, "TEST0000099", 0, 900, fee = 0, name = "JOHN SAMPLE", number = "0700000010")
        val second = airtel("a2", "airtel.send_to_person", EventKind.SEND_TO_PERSON, 100, "TEST0000050", 0, 800, fee = 0, name = "JOHN SAMPLE", number = "0700000010")
        val third = airtel("a3", "airtel.send_to_person", EventKind.SEND_TO_PERSON, 100, "TEST0000001", 0, 700, fee = 0, name = "JOHN SAMPLE", number = "0700000010")
        val ledger = build(third, first, second)
        assertEquals(listOf("TEST0000099", "TEST0000050", "TEST0000001"), ledger.entries.map { it.ids.single() })
        assertTrue(ledger.gaps.isEmpty())
    }

    @Test
    fun `Absa is ordered by sent time then message key`() {
        val b = absaDebit("kb", 10, ms(1))
        val a = absaDebit("ka", 10, ms(1))
        val c = absaDebit("kc", 10, ms(0))
        val ledger = build(b, a, c)
        assertEquals(listOf(msgKey("kc"), msgKey("ka"), msgKey("kb")), ledger.entries.map { it.key })
    }

    @Test
    fun `a balance that does not add up becomes a gap and nothing is rejected`() {
        val one = receipt("r1", 1000, "TEST0000010", 0, 1000, "JOHN SAMPLE")
        val two = airtel("s1", "airtel.send_to_person", EventKind.SEND_TO_PERSON, 200, "TEST0000011", 10, 750, fee = 50, name = "JOHN SAMPLE", number = "0700000010")
        // A message is missing between these two: 750 - 300 should be 450, printed 400.
        val three = airtel("s2", "airtel.send_to_person", EventKind.SEND_TO_PERSON, 300, "TEST0000012", 20, 400, fee = 0, name = "JOHN SAMPLE", number = "0700000010")
        val failed = airtel("f1", "airtel.send_to_person", EventKind.SEND_TO_PERSON, 999, "TEST0000013", 15, 1, status = EventStatus.FAILED)
        val ledger = build(three, one, failed, two)
        assertEquals(3, ledger.entries.size, "the failed event is ignored")
        val gap = ledger.gaps.single()
        assertEquals(TransactionKey.ofAirtelId("TEST0000011"), gap.after)
        assertEquals(TransactionKey.ofAirtelId("TEST0000012"), gap.before)
        assertEquals(kes(-50), gap.difference)
        assertEquals(ReviewReason.BALANCE_GAP, ledger.review.single().reason)
    }

    // ------------------------------------------------------------ money in

    @Test
    fun `a receipt without a transaction ID never counts as income`() {
        val noId = airtel("r1", "airtel.received", EventKind.RECEIPT, 20, null, 0, 20, name = "AIRTEL")
        val ledger = build(noId)
        assertTrue(ledger.entries.isEmpty())
        assertEquals(listOf(OrphanEvidence(key("r1"), EventKind.RECEIPT, UncountedReason.RECEIPT_WITHOUT_ID)), ledger.orphanEvidence)
    }

    @Test
    fun `Absa credits count as income from their template alone`() {
        assertEquals(Treatment.INCOME, build(absaCredit("c1", 700, ms(0))).entries.single().treatment)
    }

    // ------------------------------------------------------------ pending holds

    @Test
    fun `a pending hold merges with its later settlement and the settled amount wins`() {
        val hold = card("h1", kes(1000), ms(0), "UBER * PENDING", pending = true)
        val settled = card("s1", kes(1100), ms(2 * 24 * 60), "UBER TRIP")
        val ledger = build(settled, hold)
        val e = ledger.entries.single()
        assertEquals(msgKey("h1"), e.key)
        assertEquals(setOf(msgKey("s1")), e.aliases)
        assertEquals(kes(1100), e.amount)
        assertEquals(Treatment.SPENDING, e.treatment)
        assertEquals(setOf(key("h1"), key("s1")), e.messageKeys)
    }

    @Test
    fun `a hold does not merge outside the tolerance or with another merchant`() {
        val hold = card("h1", kes(1000), ms(0), "UBER * PENDING", pending = true)
        val tooMuch = card("s1", kes(1200), ms(60), "UBER TRIP")
        val other = card("s2", kes(1000), ms(60), "BOLT RIDE")
        val ledger = build(hold, tooMuch, other)
        assertEquals(3, ledger.entries.size)
        assertEquals(Treatment.PENDING_HOLD, ledger.entry("h1").treatment)
    }

    @Test
    fun `a hold with no settlement after the limit becomes an unsettled hold, measured from the latest event`() {
        val hold = card("h1", kes(1000), ms(0), "UBER * PENDING", pending = true)
        val later = absaCredit("c1", 5, ms(8 * 24 * 60))
        val ledger = build(hold, later)
        assertEquals(Treatment.UNSETTLED_HOLD, ledger.entry("h1").treatment)
        assertEquals(ReviewReason.UNSETTLED_HOLD, ledger.review.single().reason)

        val soon = build(hold, absaCredit("c1", 5, ms(6 * 24 * 60)))
        assertEquals(Treatment.PENDING_HOLD, soon.entry("h1").treatment)
        assertTrue(soon.review.isEmpty())
    }

    // ------------------------------------------------------------ reversals and refunds

    @Test
    fun `a reversal links one to one to the most recent unreversed debit`() {
        val older = card("d1", kes(800), ms(0), "EXAMPLE SHOP")
        val newer = card("d2", kes(800), ms(60), "EXAMPLE SHOP")
        val rev1 = absa("v1", "absa.reversal", EventKind.REVERSAL, kes(800), ms(120))
        val rev2 = absa("v2", "absa.reversal", EventKind.REVERSAL, kes(800), ms(180))
        val rev3 = absa("v3", "absa.reversal", EventKind.REVERSAL, kes(800), ms(240))
        val ledger = build(rev3, rev2, older, rev1, newer)
        assertEquals(msgKey("d2"), ledger.entry("v1").refundOf)
        assertEquals(msgKey("d1"), ledger.entry("v2").refundOf)
        assertEquals(Treatment.REFUND, ledger.entry("v1").treatment)
        assertEquals(Treatment.UNCATEGORISED_REFUND, ledger.entry("v3").treatment)
        assertNull(ledger.entry("v3").refundOf)
        assertEquals(2, ledger.review.count { it.reason == ReviewReason.UNCONFIRMED_REFUND_LINK })
    }

    @Test
    fun `a reversal never links to a transfer, another account, or a debit beyond the lookback`() {
        val transferOut = absaDebit("d1", 4000, ms(0))
        val rec = receipt("r1", 4000, "TEST0000004", 1, 4000, "JANE EXAMPLE")
        val old = card("d2", kes(4000), ms(-31L * 24 * 60), "EXAMPLE SHOP")
        val airtelSend = airtel("a1", "airtel.send_to_person", EventKind.SEND_TO_PERSON, 4000, "TEST0000020", 5, 0, fee = 0, name = "JOHN SAMPLE", number = "0700000010")
        val rev = absa("v1", "absa.reversal", EventKind.REVERSAL, kes(4000), ms(10))
        val ledger = build(transferOut, rec, old, airtelSend, rev)
        assertEquals(Treatment.UNCATEGORISED_REFUND, ledger.entry("v1").treatment)
    }

    @Test
    fun `a merchant refund with no debit is uncategorised, never income`() {
        val refund = absa("m1", "absa.merchant_refund", EventKind.MERCHANT_REFUND, kes(300), ms(0), name = "EXAMPLE SHOP")
        assertEquals(Treatment.UNCATEGORISED_REFUND, build(refund).entries.single().treatment)
    }

    // ------------------------------------------------------------ currency and debt

    @Test
    fun `a foreign charge stays in its own currency`() {
        val usd = card("u1", Money(499, "USD"), ms(0), "EXAMPLE.COM")
        val kesReversal = absa("v1", "absa.reversal", EventKind.REVERSAL, Money(499), ms(10))
        val ledger = build(usd, kesReversal)
        val e = ledger.entry("u1")
        assertEquals("USD", e.amount.currency)
        assertEquals(Treatment.SPENDING, e.treatment)
        assertEquals(Treatment.UNCATEGORISED_REFUND, ledger.entry("v1").treatment)
    }

    @Test
    fun `loan templates are debt, never spending or income`() {
        val out = absa("l1", "absa.loan_repayment", EventKind.ACCOUNT_DEBIT, kes(100), ms(0))
        val inn = absa("l2", "absa.loan_disbursement", EventKind.ACCOUNT_CREDIT, kes(100), ms(1))
        val ledger = build(out, inn)
        assertEquals(Treatment.DEBT_REPAYMENT, ledger.entry("l1").treatment)
        assertEquals(Treatment.DEBT_DISBURSEMENT, ledger.entry("l2").treatment)
        assertTrue(ledger.transfers.isEmpty())
    }

    // ------------------------------------------------------------ D1: one-sided transfers

    @Test
    fun `a transfer needs at least one side`() {
        assertFailsWith<IllegalArgumentException> { Transfer(null, null, MatchBasis.OWN_IDENTITY) }
        assertTrue(Transfer(null, msgKey("x"), MatchBasis.OWN_IDENTITY).oneSided)
        assertFalse(Transfer(msgKey("x"), msgKey("y"), MatchBasis.REFERENCE).oneSided)
    }

    @Test
    fun `an unpaired receipt from the owner is a one-sided transfer, never income`() {
        val rec = receipt("r1", 4000, "TEST0000004", 0, 4000, "JANE EXAMPLE")
        val ledger = build(rec)
        assertEquals(Treatment.TRANSFER, ledger.entry("r1").treatment)
        assertEquals(listOf(Transfer(null, TransactionKey.ofAirtelId("TEST0000004"), MatchBasis.OWN_IDENTITY)), ledger.transfers)
        assertEquals(listOf(ReviewItem(ReviewReason.ONE_SIDED_TRANSFER, listOf(TransactionKey.ofAirtelId("TEST0000004")))), ledger.review)
    }

    @Test
    fun `an unpaired receipt from the owner's number is a one-sided transfer too`() {
        val rec = receipt("r1", 4000, "TEST0000004", 0, 4000, "MOBILE WALLET", number = "0700000001")
        assertEquals(Treatment.TRANSFER, build(rec).entry("r1").treatment)
    }

    @Test
    fun `an unpaired payment to the owner's own Absa account is a one-sided transfer, never spending`() {
        val pay = airtel("p1", "airtel.pay_account", EventKind.PAYMENT, 2500, "TEST0000005", 0, 1000, fee = 30, name = "ABSA BANK", ref = "2040000000")
        val ledger = build(pay)
        assertEquals(Treatment.TRANSFER, ledger.entry("p1").treatment)
        assertEquals(kes(30), ledger.entry("p1").fee, "the fee still goes to the fees line")
        assertEquals(listOf(Transfer(TransactionKey.ofAirtelId("TEST0000005"), null, MatchBasis.PAYBILL_ACCOUNT)), ledger.transfers)
        assertEquals(ReviewReason.ONE_SIDED_TRANSFER, ledger.review.single().reason)
    }

    @Test
    fun `a paybill payment to the bank with someone else's account is spending`() {
        val pay = airtel("p1", "airtel.pay_account", EventKind.PAYMENT, 2500, "TEST0000005", 0, 1000, fee = 30, name = "ABSA BANK", ref = "2040009999")
        val ledger = build(pay)
        assertEquals(Treatment.SPENDING, ledger.entry("p1").treatment)
        assertTrue(ledger.transfers.isEmpty())
    }

    @Test
    fun `a paybill payment with the owner's ending to another payee is spending`() {
        val pay = airtel("p1", "airtel.pay_account", EventKind.PAYMENT, 2500, "TEST0000005", 0, 1000, fee = 30, name = "EXAMPLE SACCO", ref = "2040000000")
        assertEquals(Treatment.SPENDING, build(pay).entry("p1").treatment)
    }

    @Test
    fun `an unpaired receipt from a stranger is income and raises nothing`() {
        val ledger = build(receipt("r1", 4000, "TEST0000004", 0, 4000, "JOHN SAMPLE"))
        assertEquals(Treatment.INCOME, ledger.entry("r1").treatment)
        assertTrue(ledger.transfers.isEmpty())
        assertTrue(ledger.review.isEmpty())
    }

    @Test
    fun `a two-sided transfer raises no one-sided review and the one-sided one sorts by its side`() {
        val d1 = absaDebit("d1", 4000, ms(0))
        val r1 = receipt("r1", 4000, "TEST0000004", 1, 4000, "JANE EXAMPLE")
        val lone = receipt("r2", 700, "TEST0000006", 60, 4700, "JANE EXAMPLE")
        val ledger = build(lone, r1, d1)
        assertEquals(
            listOf(
                Transfer(msgKey("d1"), TransactionKey.ofAirtelId("TEST0000004"), MatchBasis.OWN_IDENTITY),
                Transfer(null, TransactionKey.ofAirtelId("TEST0000006"), MatchBasis.OWN_IDENTITY),
            ),
            ledger.transfers,
        )
        assertEquals(listOf(TransactionKey.ofAirtelId("TEST0000006")), ledger.review.single().entries)
    }

    // ------------------------------------------------------------ D2: pending-hold merchant matching

    private fun holdMerges(holdName: String, settledName: String): Boolean {
        val hold = card("h1", kes(1000), ms(0), holdName, pending = true)
        val settled = card("s1", kes(1000), ms(60), settledName)
        return build(hold, settled).entries.size == 1
    }

    @Test
    fun `a hold merges when one merchant name starts the other, token by token`() {
        assertTrue(holdMerges("UBER * PENDING", "UBER TRIP"))
        assertTrue(holdMerges("UBER TRIP", "UBER"))
        assertTrue(holdMerges("EXAMPLE SHOP PENDING", "EXAMPLE SHOP NAIROBI"))
        assertTrue(holdMerges("Example Shop", "EXAMPLE SHOP"), "case does not matter")
        assertTrue(holdMerges("EXAMPLE*SHOP", "EXAMPLE SHOP"), "punctuation splits tokens")
        assertTrue(holdMerges("X EXAMPLE SHOP", "EXAMPLE SHOP"), "one-character tokens are dropped")
        assertTrue(holdMerges("PENDING EXAMPLE SHOP", "EXAMPLE SHOP"), "the PENDING marker is dropped anywhere")
    }

    @Test
    fun `a hold never merges when the names part after a shared first word`() {
        assertFalse(holdMerges("EXAMPLE SHOP", "EXAMPLE CAFE"))
        assertFalse(holdMerges("SHOP", "EXAMPLE SHOP"), "a later token is not a prefix")
        assertFalse(holdMerges("EXAMPLE SHOP TWO", "EXAMPLE SHOP THREE"))
        assertFalse(holdMerges("UBER", "UBERX"), "tokens are compared whole")
        assertFalse(holdMerges("* PENDING", "EXAMPLE SHOP"), "a name of markers only matches nothing")
    }

    // ------------------------------------------------------------ D3: why a message is uncounted

    @Test
    fun `bonus wording is uncounted as a promotion, even without an ID`() {
        val withId = airtel("b1", "airtel.bonus_promo", EventKind.RECEIPT, 20, "TEST0000070", 0, 20, name = "AIRTEL")
        val withoutId = airtel("b2", "airtel.bonus_promo", EventKind.RECEIPT, 20, null, 1, 40, name = "AIRTEL")
        val ledger = build(withId, withoutId)
        assertTrue(ledger.entries.isEmpty())
        assertEquals(
            listOf(
                OrphanEvidence(key("b1"), EventKind.RECEIPT, UncountedReason.PROMOTION_OR_BONUS),
                OrphanEvidence(key("b2"), EventKind.RECEIPT, UncountedReason.PROMOTION_OR_BONUS),
            ),
            ledger.orphanEvidence,
        )
    }

    @Test
    fun `an account message without an amount is uncounted with its reason`() {
        val noAmount = ParsedEvent(
            messageKey = key("n1"), provider = Provider.ABSA, template = TemplateId("absa.account_debit"), parserVersion = 1,
            kind = EventKind.ACCOUNT_DEBIT, sentAtMs = ms(0), receivedAtMs = ms(0),
        )
        val airtelNoAmount = ParsedEvent(
            messageKey = key("n2"), provider = Provider.AIRTEL_MONEY, template = TemplateId("airtel.send_to_person"), parserVersion = 1,
            kind = EventKind.SEND_TO_PERSON, primaryId = "TEST0000071", sentAtMs = ms(0), receivedAtMs = ms(0),
        )
        val ledger = build(noAmount, airtelNoAmount)
        assertTrue(ledger.entries.isEmpty())
        assertEquals(
            listOf(
                OrphanEvidence(key("n1"), EventKind.ACCOUNT_DEBIT, UncountedReason.NO_AMOUNT),
                OrphanEvidence(key("n2"), EventKind.SEND_TO_PERSON, UncountedReason.NO_AMOUNT),
            ),
            ledger.orphanEvidence,
        )
    }

    @Test
    fun `a review item always names an entry or a message`() {
        assertFailsWith<IllegalArgumentException> { ReviewItem(ReviewReason.BALANCE_GAP, emptyList()) }
        val ledger = engine.build(scenario(), own)
        assertTrue(ledger.review.all { it.entries.isNotEmpty() || it.messages.isNotEmpty() })
        val keys = ledger.entries.map { it.key }.toSet()
        val messages = ledger.orphanEvidence.map { it.message }.toSet()
        assertTrue(ledger.review.all { item -> item.entries.all { it in keys } && item.messages.all { it in messages } })
    }

    // ------------------------------------------------------------ D4: gap reason codes

    @Test
    fun `the engine never fills a gap reason code, and a gap never prints one`() {
        val one = receipt("r1", 1000, "TEST0000010", 0, 1000, "JOHN SAMPLE")
        val two = airtel("s1", "airtel.send_to_person", EventKind.SEND_TO_PERSON, 300, "TEST0000012", 20, 400, fee = 0, name = "JOHN SAMPLE", number = "0700000010")
        val gap = build(one, two).gaps.single()
        assertNull(gap.reasonCode)
        assertFalse(gap.copy(reasonCode = "MISSINGSMS").toString().contains("MISSINGSMS"))
    }

    // ------------------------------------------------------------ D5: hold ageing against a given time

    @Test
    fun `holds are aged against asOf when it is given`() {
        val hold = card("h1", kes(1000), ms(0), "UBER * PENDING", pending = true)
        val day = 24 * 60L
        // No later event at all: the latest event is the hold itself, so it is still pending...
        assertEquals(Treatment.PENDING_HOLD, build(hold).entry("h1").treatment)
        // ...but eight days on from a caller's "now", it is unsettled.
        val aged = build(hold, settings = EngineSettings(asOfMs = ms(8 * day)))
        assertEquals(Treatment.UNSETTLED_HOLD, aged.entry("h1").treatment)
        assertEquals(ReviewReason.UNSETTLED_HOLD, aged.review.single().reason)
        // Exactly at the limit it is still pending; one millisecond more and it is not.
        assertEquals(Treatment.PENDING_HOLD, build(hold, settings = EngineSettings(asOfMs = ms(7 * day))).entry("h1").treatment)
        assertEquals(Treatment.UNSETTLED_HOLD, build(hold, settings = EngineSettings(asOfMs = ms(7 * day) + 1)).entry("h1").treatment)
    }

    @Test
    fun `asOf wins over the latest event, in both directions`() {
        val hold = card("h1", kes(1000), ms(0), "UBER * PENDING", pending = true)
        val later = absaCredit("c1", 5, ms(8 * 24 * 60))
        assertEquals(Treatment.UNSETTLED_HOLD, build(hold, later).entry("h1").treatment)
        assertEquals(Treatment.PENDING_HOLD, build(hold, later, settings = EngineSettings(asOfMs = ms(24 * 60))).entry("h1").treatment)
    }

    // ------------------------------------------------------------ boundaries found by mutation testing

    @Test
    fun `the matching window includes its own edge`() {
        val debit = absaDebit("d1", 4000, ms(0))
        val atEdge = receipt("r1", 4000, "TEST0000004", 10, 4000, "JANE EXAMPLE")
        assertEquals(MatchBasis.OWN_IDENTITY, build(debit, atEdge).transfers.single { !it.oneSided }.matchedBy)
        val evidence = pesalinkSent("e1", 4000, ms(10))
        assertEquals(setOf(key("d1"), key("e1")), build(debit, evidence).entry("d1").messageKeys)
    }

    @Test
    fun `one debit takes at most one piece of evidence`() {
        val debit = absaDebit("d1", 3000, ms(0))
        val first = pesalinkSent("e1", 3000, ms(1))
        val second = pesalinkSent("e2", 3000, ms(2), name = "OTHER SAMPLE")
        val ledger = build(second, debit, first)
        assertEquals(setOf(key("d1"), key("e1")), ledger.entry("d1").messageKeys)
        assertEquals("JOHN SAMPLE", ledger.entry("d1").counterpartyName)
        assertEquals(listOf(OrphanEvidence(key("e2"), EventKind.EVIDENCE_SENT, UncountedReason.EVIDENCE_WITHOUT_ALERT)), ledger.orphanEvidence)
    }

    @Test
    fun `a number sharing only its last digits with the owner's is not the owner`() {
        val debit = absaDebit("d1", 4000, ms(0))
        // Made up. Shares only its last four digits with the owner's number, so it has to sit
        // outside the reserved 07000000xx range; it is built here so no phone-shaped literal is committed.
        val lookalike = listOf("07", "1111", "0001").joinToString("")
        val rec = receipt("r1", 4000, "TEST0000004", 2, 4000, "SOMEONE", number = lookalike)
        val ledger = build(debit, rec)
        assertTrue(ledger.transfers.isEmpty())
        // Changed in wave 2 (balances): a receipt printing another phone's number is money from that
        // phone, never the other side of the owner's Absa debit, so it is income and not a candidate.
        assertEquals(Treatment.INCOME, ledger.entry("r1").treatment)
        assertEquals(Treatment.SPENDING, ledger.entry("d1").treatment)
    }

    @Test
    fun `a reference shared by two entries on one account links nothing`() {
        val out = absa("d1", "absa.account_debit", EventKind.ACCOUNT_DEBIT, kes(2000), ms(0), secondary = "MPREF00020")
        val inn = absa("c1", "absa.account_credit", EventKind.ACCOUNT_CREDIT, kes(2000), ms(60), secondary = "MPREF00020")
        val ledger = build(out, inn)
        assertTrue(ledger.transfers.isEmpty())
        assertEquals(Treatment.SPENDING, ledger.entry("d1").treatment)
        assertEquals(Treatment.INCOME, ledger.entry("c1").treatment)
    }

    @Test
    fun `a hold with two fitting settlements takes the earliest`() {
        val hold = card("h1", kes(1000), ms(0), "UBER * PENDING", pending = true)
        val early = card("s1", kes(1000), ms(60), "UBER TRIP")
        val late = card("s2", kes(1000), ms(120), "UBER TRIP")
        val ledger = build(late, hold, early)
        assertEquals(setOf(msgKey("s1")), ledger.entry("h1").aliases)
        assertEquals(Treatment.SPENDING, ledger.entry("s2").treatment)
    }

    @Test
    fun `a reversal between two equal debits at the same time takes the lower key`() {
        val a = card("d1", kes(800), ms(0), "EXAMPLE SHOP")
        val b = card("d2", kes(800), ms(0), "EXAMPLE SHOP")
        val rev = absa("v1", "absa.reversal", EventKind.REVERSAL, kes(800), ms(60))
        assertEquals(msgKey("d1"), build(b, rev, a).entry("v1").refundOf)
    }

    @Test
    fun `inside one minute the entry that continues the previous balance comes first`() {
        val prev = airtel("a0", "airtel.send_to_person", EventKind.SEND_TO_PERSON, 100, "TEST0000090", 0, 1000, fee = 0, name = "JOHN SAMPLE", number = "0700000010")
        // Both are heads inside minute 1 (neither continues the other). The higher ID continues 1000.
        val continues = airtel("a1", "airtel.send_to_person", EventKind.SEND_TO_PERSON, 100, "TEST0000099", 1, 900, fee = 0, name = "JOHN SAMPLE", number = "0700000010")
        val after = airtel("a2", "airtel.send_to_person", EventKind.SEND_TO_PERSON, 100, "TEST0000011", 1, 1900, fee = 0, name = "JOHN SAMPLE", number = "0700000010")
        val ledger = build(after, prev, continues)
        assertEquals(listOf("TEST0000090", "TEST0000099", "TEST0000011"), ledger.entries.map { it.ids.single() })
        val gap = ledger.gaps.single()
        assertEquals(TransactionKey.ofAirtelId("TEST0000099"), gap.after)
        assertEquals(kes(1100), gap.difference)
    }

    @Test
    fun `the named till message leads even when the generic one has more fields`() {
        val generic = airtel("t1", "airtel.till_generic", EventKind.PAYMENT, 500, "TEST0000001", 5, 9500, fee = 10, secondary = "MPX0000001", ref = "GENERIC")
        val named = airtel("t2", "airtel.pay_account", EventKind.PAYMENT, 500, "TEST0000001", null, 9500, name = "EXAMPLE SHOP", ref = "TILL", sentMinute = 6)
        val e = build(generic, named).entries.single()
        assertEquals("TILL", e.accountReference)
        assertEquals(kes(10), e.fee, "a field only the generic message has still joins")
    }

    @Test
    fun `a pending account debit is never a transfer side`() {
        val pending = absa("d1", "absa.account_debit", EventKind.ACCOUNT_DEBIT, kes(4000), ms(0), status = EventStatus.PENDING)
        val rec = receipt("r1", 4000, "TEST0000004", 2, 4000, "JANE EXAMPLE")
        val ledger = build(pending, rec)
        assertTrue(ledger.transfers.none { it.out == msgKey("d1") })
        assertEquals(Treatment.PENDING_HOLD, ledger.entry("d1").treatment)
    }

    @Test
    fun `an Airtel entry keeps its printed time even when another message was sent earlier`() {
        val generic = airtel("t1", "airtel.till_generic", EventKind.PAYMENT, 500, "TEST0000001", 5, 9500, fee = 0)
        val named = airtel("t2", "airtel.pay_account", EventKind.PAYMENT, 500, "TEST0000001", null, 9500, name = "EXAMPLE SHOP", ref = "TILL", sentMinute = 3)
        val e = build(generic, named).entries.single()
        assertEquals(ms(5), e.occurredAtMs)
        assertEquals(false, e.timeIsApproximate)
    }

    @Test
    fun `a message read by two parser versions is taken from the newer one`() {
        val v1 = absaDebit("d1", 100, ms(0)).copy(parserVersion = 1)
        val v2 = absaDebit("d1", 200, ms(0)).copy(parserVersion = 2)
        assertEquals(kes(200), build(v1, v2).entries.single().amount)
        assertEquals(kes(200), build(v2, v1).entries.single().amount)
    }

    @Test
    fun `a newer parser that reads a message as failed wins over an older completed copy`() {
        // Review finding 3: the newest parser version is chosen first, and only then is a FAILED copy dropped.
        val v1 = absaDebit("d1", 100, ms(0))
        val v2 = v1.copy(parserVersion = 2, status = EventStatus.FAILED)
        assertTrue(build(v1, v2).entries.isEmpty())
        assertTrue(build(v2, v1).orphanEvidence.isEmpty())
        // The other way round, the newer completed copy is counted.
        val v3 = v1.copy(parserVersion = 3)
        assertEquals(1, build(v2, v3).entries.size)
    }

    // ------------------------------------------------------------ determinism and idempotency

    private fun scenario(): List<ParsedEvent> = listOf(
        airtel("t1", "airtel.till_generic", EventKind.PAYMENT, 500, "TEST0000001", 5, 9500, fee = 0, secondary = "MPX0000001"),
        airtel("t2", "airtel.pay_account", EventKind.PAYMENT, 500, "TEST0000001", 5, 9500, fee = 0, name = "EXAMPLE SHOP", ref = "TILL", secondary = "MPX0000001"),
        receipt("r0", 10_000, "TEST0000000", 0, 10_000, "JOHN SAMPLE"),
        airtel("x1", "airtel.send_to_person", EventKind.SEND_TO_PERSON, 100, "TEST0000031", 5, 9400, fee = 0, name = "JOHN SAMPLE", number = "0700000010"),
        airtel("x2", "airtel.send_to_person", EventKind.SEND_TO_PERSON, 100, "TEST0000032", 5, 9300, fee = 0, name = "JOHN SAMPLE", number = "0700000010"),
        absaDebit("d1", 4000, ms(30)),
        receipt("r1", 4000, "TEST0000004", 31, 13_300, "JANE EXAMPLE"),
        absaDebit("d2", 3000, ms(60)),
        pesalinkSent("e1", 3000, ms(59)),
        absaDebit("d3", 3000, ms(40)),
        pesalinkSent("e2", 7000, ms(0)),
        airtel("b1", "airtel.electricity", EventKind.PAYMENT, 1000, "TEST0000003", 90, 12_000, fee = 0, name = "KENYA POWER PREPAID"),
        token("k1", 1000, 91, 41_500),
        airtel("g1", "airtel.send_to_person", EventKind.SEND_TO_PERSON, 50, "TEST0000040", 120, 11_000, fee = 0, name = "JOHN SAMPLE", number = "0700000010"),
        card("h1", kes(1000), ms(200), "UBER * PENDING", pending = true),
        card("h2", kes(1050), ms(300), "UBER TRIP"),
        card("c1", kes(800), ms(400), "EXAMPLE SHOP"),
        absa("v1", "absa.reversal", EventKind.REVERSAL, kes(800), ms(500)),
        card("u1", Money(499, "USD"), ms(600), "EXAMPLE.COM"),
        absaDebit("dx", 900, ms(700)),
        receipt("r2", 900, "TEST0000041", 702, 11_900, "JOHN SAMPLE"),
        airtel("f1", "airtel.send_to_person", EventKind.SEND_TO_PERSON, 999, "TEST0000013", 15, 1, status = EventStatus.FAILED),
    )

    @Test
    fun `shuffled input gives the same ledger every time`() {
        val events = scenario()
        val expected = engine.build(events, own)
        val random = Random(20260310)
        repeat(50) {
            assertEquals(expected, engine.build(events.shuffled(random), own))
        }
    }

    @Test
    fun `duplicate events and a second run change nothing`() {
        val events = scenario()
        val once = engine.build(events, own)
        assertEquals(once, engine.build(events + events.reversed(), own))
        assertEquals(once, engine.build(events, own))
    }

    @Test
    fun `every message belongs to exactly one entry or one evidence record`() {
        val events = scenario()
        val ledger = engine.build(events, own)
        assertEveryMessageOnce(ledger, events)
        val keys = ledger.entries.map { it.key } + ledger.entries.flatMap { it.aliases }
        assertEquals(keys.size, keys.toSet().size, "a key or alias is used twice")
    }

    @Test
    fun `the scenario comes out as each rule says`() {
        val ledger = engine.build(scenario(), own)
        assertEquals(setOf(key("t1"), key("t2")), ledger.entry("t1").messageKeys)
        assertEquals(Treatment.TRANSFER, ledger.entry("d1").treatment)
        assertEquals("JOHN SAMPLE", ledger.entry("d2").counterpartyName)
        assertEquals(listOf(OrphanEvidence(key("e2"), EventKind.EVIDENCE_SENT, UncountedReason.EVIDENCE_WITHOUT_ALERT)), ledger.orphanEvidence)
        assertEquals(41_500L, ledger.entry("k1").energyWh)
        assertEquals(kes(1050), ledger.entry("h1").amount)
        assertEquals(msgKey("c1"), ledger.entry("v1").refundOf)
        assertEquals(Treatment.PROBABLE_TRANSFER, ledger.entry("dx").treatment)
        assertEquals(Treatment.PROBABLE_TRANSFER, ledger.entry("r2").treatment)
        // The receipt from the owner raised the balance by 4000 to 13300, then the bill and a send leave a gap.
        assertTrue(ledger.gaps.isNotEmpty())
        val times = ledger.entries.map { it.occurredAtMs / 60_000 }
        assertEquals(times.sorted(), times, "entries are in time order")
    }
}
