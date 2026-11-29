package codes.godwill.themis.core.engine

import codes.godwill.themis.core.Direction
import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.EventStatus
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.Outcome
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.RawMessage
import codes.godwill.themis.core.TemplateId
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.parsers.AbsaParser
import java.time.LocalDateTime
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Regression tests from the phase 4 third-eye review: each finding's proof case, kept as a
 * permanent test, and one test for each code path a mutation survived. Made-up data only.
 */
class LedgerReviewFindingsTest {
    private val engine = LedgerEngine()
    private val own = OwnIdentity(airtelNumber = "0700000001", absaEnding = "0000", names = listOf("JANE EXAMPLE"))
    private val base = LocalDateTime.of(2026, 3, 10, 10, 0)
    private val day = 24 * 60L
    private fun at(m: Long) = base.plusMinutes(m)
    private fun ms(m: Long) = at(m).atZone(NAIROBI).toInstant().toEpochMilli()
    private fun kes(w: Long) = Money(w * 100)
    private fun am(id: String) = TransactionKey.ofAirtelId(id)
    private fun msg(k: String) = TransactionKey.ofMessage(MessageKey(k))

    private fun airtel(
        k: String, template: String, kind: EventKind, amount: Long, id: String?, minute: Long?, balance: Long?,
        fee: Long? = null, name: String? = null, number: String? = null, ref: String? = null,
        secondary: String? = null, sentMs: Long = ms(minute ?: 0), status: EventStatus = EventStatus.COMPLETED,
    ) = ParsedEvent(
        MessageKey(k), Provider.AIRTEL_MONEY, TemplateId(template), 1, kind, status, kes(amount), fee?.let { kes(it) },
        balance?.let { kes(it) }, name, number, ref, primaryId = id, secondaryId = secondary, printedTime = minute?.let { at(it) },
        sentAtMs = sentMs, receivedAtMs = sentMs + 1000,
    )

    private fun absa(
        k: String, template: String, kind: EventKind, amount: Money, sentMs: Long, status: EventStatus = EventStatus.COMPLETED,
        name: String? = null, ref: String? = "XX0000", primary: String? = null, secondary: String? = null,
    ) = ParsedEvent(
        MessageKey(k), Provider.ABSA, TemplateId(template), 1, kind, status, amount, counterpartyName = name,
        accountReference = ref, primaryId = primary, secondaryId = secondary, sentAtMs = sentMs, receivedAtMs = sentMs + 2000,
    )

    private fun debit(k: String, a: Long, t: Long) = absa(k, "absa.account_debit", EventKind.ACCOUNT_DEBIT, kes(a), t)
    private fun credit(k: String, a: Long, t: Long) = absa(k, "absa.account_credit", EventKind.ACCOUNT_CREDIT, kes(a), t)
    private fun card(k: String, a: Long, t: Long, merchant: String, pending: Boolean = false, ref: String = "XX0000") =
        absa(k, "absa.card_debit", EventKind.CARD_DEBIT, kes(a), t, status = if (pending) EventStatus.PENDING else EventStatus.COMPLETED, name = merchant, ref = ref)
    private fun reversal(k: String, a: Long, t: Long) = absa(k, "absa.reversal", EventKind.REVERSAL, kes(a), t)

    /** Exactly what AbsaParser emits for "you have received ... MPESA ref ... to your account XX0000". */
    private fun mpesaReceived(k: String, a: Long, t: Long, ref: String) =
        absa(k, "absa.mpesa_received", EventKind.EVIDENCE_RECEIVED, kes(a), t, secondary = ref)

    private fun pesalink(k: String, kind: EventKind, a: Long, t: Long, name: String) = ParsedEvent(
        MessageKey(k), Provider.PESALINK, TemplateId(if (kind == EventKind.EVIDENCE_SENT) "pesalink.sent" else "pesalink.received"), 1, kind,
        amount = kes(a), counterpartyName = name,
        accountReference = if (kind == EventKind.EVIDENCE_SENT) "****9999" else null,
        counterpartyInstitution = if (kind == EventKind.EVIDENCE_SENT) "EXAMPLE BANK" else null, sentAtMs = t, receivedAtMs = t + 500,
    )

    private fun receipt(k: String, a: Long, id: String, minute: Long, bal: Long, name: String) =
        airtel(k, "airtel.received", EventKind.RECEIPT, a, id, minute, bal, name = name)

    private fun send(k: String, a: Long, id: String, minute: Long, bal: Long, name: String = "JOHN EXAMPLE", number: String = "0700000050") =
        airtel(k, "airtel.send_to_person", EventKind.SEND_TO_PERSON, a, id, minute, bal, fee = 0, name = name, number = number)

    private fun token(k: String, a: Long, minute: Long, wh: Long) = ParsedEvent(
        MessageKey(k), Provider.KENYA_POWER, TemplateId("kplc.token"), 1, EventKind.ELECTRICITY_TOKEN,
        amount = kes(a), energyWh = wh, printedTime = at(minute), sentAtMs = ms(minute), receivedAtMs = ms(minute) + 500,
    )

    private fun build(vararg e: ParsedEvent, identity: OwnIdentity = own, settings: EngineSettings = EngineSettings()) =
        engine.build(e.toList(), identity, settings)

    private fun Ledger.of(k: String) = entries.single { MessageKey(k) in it.messageKeys }

    // ------------------------------------------------ finding 1: M-PESA received is evidence, not a credit

    @Test
    fun `finding 1 - the real parser emits M-PESA received as EVIDENCE_RECEIVED, uncounted on its own`() {
        val o = AbsaParser().parse(
            RawMessage(
                "absabank", ms(0), ms(0), Direction.INBOUND,
                "Dear JANE, you have received KES2,000.00, MPESA ref: TESTREF062 to your account XX0000 from JOHN EXAMPLE, 0700000002",
            ),
            MessageKey("k0"),
        ) as Outcome.Event
        assertEquals(EventKind.EVIDENCE_RECEIVED, o.event.kind)
        assertEquals("XX0000", o.event.accountReference)
        val ledger = build(o.event)
        assertTrue(ledger.entries.isEmpty())
        assertEquals(UncountedReason.EVIDENCE_WITHOUT_ALERT, ledger.orphanEvidence.single().reason)
    }

    @Test
    fun `finding 1 - a credit alert plus M-PESA received evidence is one income entry carrying the reference`() {
        val ledger = build(credit("ab-mr", 2222, ms(0)), mpesaReceived("ab-mr-ev", 2222, ms(1), "TESTREF152"))
        val e = ledger.entries.single()
        assertEquals(Treatment.INCOME, e.treatment)
        assertEquals(setOf("TESTREF152"), e.ids)
        assertEquals(setOf(MessageKey("ab-mr"), MessageKey("ab-mr-ev")), e.messageKeys)
    }

    @Test
    fun `finding 1 - a reference on M-PESA received evidence links a transfer outside the window`() {
        val p = airtel("am-p", "airtel.pay_account", EventKind.PAYMENT, 2000, "TEST0000062", 0, 1000, fee = 0, name = "EXAMPLE PAYBILL", ref = "ACC0001", secondary = "TESTREF062")
        val ledger = build(p, credit("ab-c", 2000, ms(25)), mpesaReceived("ab-c-ev", 2000, ms(26), "TESTREF062"))
        assertEquals(listOf(Transfer(am("TEST0000062"), msg("ab-c"), MatchBasis.REFERENCE)), ledger.transfers)
    }

    @Test
    fun `finding 1 - a reference on M-PESA received evidence beats a nearer credit`() {
        val p = airtel("am-p", "airtel.pay_account", EventKind.PAYMENT, 2000, "TEST0000063", 0, 1000, fee = 0, name = "EXAMPLE PAYBILL", ref = "ACC0001", secondary = "TESTREF063")
        val ledger = build(
            p, credit("ab-near", 2000, ms(1)), mpesaReceived("ab-near-ev", 2000, ms(1), "TESTREF999"),
            credit("ab-match", 2000, ms(6)), mpesaReceived("ab-match-ev", 2000, ms(6), "TESTREF063"),
        )
        assertEquals(listOf(Transfer(am("TEST0000063"), msg("ab-match"), MatchBasis.REFERENCE)), ledger.transfers)
        assertEquals(Treatment.INCOME, ledger.of("ab-near").treatment)
    }

    // ------------------------------------------------ finding 2: own account at a bank the app does not read

    @Test
    fun `finding 2 - a PesaLink transfer to the owner's own name is a one-sided transfer, not spending`() {
        val ledger = build(debit("d", 5000, ms(0)), pesalink("pl", EventKind.EVIDENCE_SENT, 5000, ms(1), "JANE EXAMPLE"))
        assertEquals(Treatment.TRANSFER, ledger.of("d").treatment)
        assertEquals(listOf(Transfer(msg("d"), null, MatchBasis.OWN_IDENTITY)), ledger.transfers)
        assertEquals(ReviewReason.ONE_SIDED_TRANSFER, ledger.review.single().reason)
    }

    @Test
    fun `finding 2 - an Airtel send to the owner's own number is a one-sided transfer`() {
        val ledger = build(send("s", 300, "TEST0000081", 0, 700, name = "MOBILE WALLET", number = "+254700000001"))
        assertEquals(listOf(Transfer(am("TEST0000081"), null, MatchBasis.OWN_IDENTITY)), ledger.transfers)
        assertEquals(Treatment.TRANSFER, ledger.of("s").treatment)
    }

    @Test
    fun `finding 2 - a PesaLink transfer to someone else stays spending`() {
        val ledger = build(debit("d", 5000, ms(0)), pesalink("pl", EventKind.EVIDENCE_SENT, 5000, ms(1), "JOHN EXAMPLE"))
        assertEquals(Treatment.SPENDING, ledger.of("d").treatment)
        assertTrue(ledger.transfers.isEmpty())
    }

    // ------------------------------------------------ finding 4: the owner's account is not the payer's number

    @Test
    fun `finding 4 - M-PESA received evidence never makes the owner's own ending the payer's number`() {
        val ledger = build(credit("c", 2000, ms(0)), mpesaReceived("ev", 2000, ms(1), "TESTREF001"))
        assertNull(ledger.entries.single().counterpartyNumber)
    }

    @Test
    fun `finding 4 - sent evidence still gives the recipient's account as the counterparty number`() {
        val ledger = build(debit("d", 5000, ms(0)), pesalink("pl", EventKind.EVIDENCE_SENT, 5000, ms(1), "JOHN EXAMPLE"))
        assertEquals("****9999", ledger.of("d").counterpartyNumber)
    }

    // ------------------------------------------------ finding 7: evidence goes to its globally nearest fit

    @Test
    fun `finding 7 - two pieces of evidence never cross recipients between two same-amount debits`() {
        // D1 at 0, D2 at 5. A (to ALPHA) at 3; B (to BRAVO) at 6, one minute from D2. Nearest first: B joins D2, A joins D1.
        val ledger = build(
            debit("d1", 1000, ms(0)), debit("d2", 1000, ms(5)),
            pesalink("ea", EventKind.EVIDENCE_SENT, 1000, ms(3), "ALPHA EXAMPLE"),
            pesalink("eb", EventKind.EVIDENCE_SENT, 1000, ms(6), "BRAVO EXAMPLE"),
        )
        assertEquals("ALPHA EXAMPLE", ledger.of("d1").counterpartyName)
        assertEquals("BRAVO EXAMPLE", ledger.of("d2").counterpartyName)
    }

    @Test
    fun `finding 7 - earlier evidence never takes the debit from nearer evidence`() {
        val ledger = build(
            debit("d", 1000, ms(5)),
            pesalink("far", EventKind.EVIDENCE_SENT, 1000, ms(0), "ALPHA EXAMPLE"),
            pesalink("near", EventKind.EVIDENCE_SENT, 1000, ms(5), "BRAVO EXAMPLE"),
        )
        assertEquals("BRAVO EXAMPLE", ledger.of("d").counterpartyName)
        assertEquals(listOf(OrphanEvidence(MessageKey("far"), EventKind.EVIDENCE_SENT, UncountedReason.EVIDENCE_WITHOUT_ALERT)), ledger.orphanEvidence)
    }

    @Test
    fun `finding 7 - two pieces of evidence equally near one debit both go to review`() {
        val ledger = build(
            debit("d", 1000, ms(5)),
            pesalink("before", EventKind.EVIDENCE_SENT, 1000, ms(3), "ALPHA EXAMPLE"),
            pesalink("after", EventKind.EVIDENCE_SENT, 1000, ms(7), "BRAVO EXAMPLE"),
        )
        assertNull(ledger.of("d").counterpartyName)
        assertEquals(setOf(UncountedReason.AMBIGUOUS_EVIDENCE), ledger.orphanEvidence.map { it.reason }.toSet())
        assertEquals(2, ledger.review.count { it.reason == ReviewReason.AMBIGUOUS_EVIDENCE })
    }

    // ------------------------------------------------ finding 8: the mirror direction

    @Test
    fun `finding 8 - a credit that PesaLink says came from a stranger is not the owner's paybill transfer`() {
        val pay = airtel("p", "airtel.pay_account", EventKind.PAYMENT, 2500, "TEST0000005", 0, 1000, fee = 30, name = "ABSA BANK", ref = "2040000000")
        val ledger = build(pay, credit("c", 2500, ms(1)), pesalink("ev", EventKind.EVIDENCE_RECEIVED, 2500, ms(1), "JOHN EXAMPLE"))
        assertTrue(ledger.transfers.none { !it.oneSided })
        assertEquals(Treatment.INCOME, ledger.of("c").treatment)
    }

    @Test
    fun `finding 8 - a till payment that coincides with an Absa credit stays spending and income`() {
        val till = airtel("t", "airtel.pay_account", EventKind.PAYMENT, 500, "TEST0000077", 0, 9500, fee = 0, name = "EXAMPLE SHOP", ref = "123456")
        val ledger = build(till, credit("c", 500, ms(3)))
        assertEquals(Treatment.SPENDING, ledger.of("t").treatment)
        assertEquals(Treatment.INCOME, ledger.of("c").treatment)
    }

    // ------------------------------------------------ finding 9: one ID, disagreeing messages

    @Test
    fun `finding 9 - two messages sharing an Airtel ID with different amounts are one entry raised for review`() {
        val ledger = build(send("a", 1000, "TEST0000001", 0, 9000), send("b", 100, "TEST0000001", 0, 9000))
        val e = ledger.entries.single()
        assertEquals(setOf(MessageKey("a"), MessageKey("b")), e.messageKeys)
        assertEquals(listOf(ReviewItem(ReviewReason.CONFLICTING_MERGE, listOf(am("TEST0000001")))), ledger.review)
    }

    @Test
    fun `finding 9 - two messages sharing an Airtel ID with different kinds are raised for review`() {
        val a = send("a", 1000, "TEST0000001", 0, 9000)
        val b = airtel("b", "airtel.pay_account", EventKind.PAYMENT, 1000, "TEST0000001", 0, 9000, name = "EXAMPLE SHOP", ref = "TILL")
        assertEquals(ReviewReason.CONFLICTING_MERGE, build(a, b).review.single().reason)
    }

    // ------------------------------------------------ finding 6: same-minute Airtel ordering

    @Test
    fun `finding 6 - a receipt and a send in the opening minute are ordered so no gap is invented`() {
        // True order: opening 1000, receive 100 -> 1100, send 100 -> 1000, next minute send 50 -> 950.
        val ledger = build(
            receipt("r", 100, "TEST0000002", 0, 1100, "JOHN EXAMPLE"),
            send("s", 100, "TEST0000001", 0, 1000),
            send("n", 50, "TEST0000009", 1, 950),
        )
        assertEquals(emptyList(), ledger.gaps)
        assertEquals(listOf(am("TEST0000002"), am("TEST0000001"), am("TEST0000009")), ledger.entries.map { it.key })
    }

    @Test
    fun `finding 6 - three entries continuing one balance inside a minute are ordered with no gap`() {
        // 1000 -> receive 50 -> 1050 -> send 50 -> 1000 -> send 100 -> 900, all in minute 1, after a minute-0 entry.
        val ledger = build(
            receipt("p", 1000, "TEST0000010", 0, 1000, "JOHN EXAMPLE"),
            receipt("r", 50, "TEST0000030", 1, 1050, "JOHN EXAMPLE"),
            send("s50", 50, "TEST0000031", 1, 1000),
            send("s100", 100, "TEST0000011", 1, 900),
        )
        assertEquals(emptyList(), ledger.gaps)
    }

    // ------------------------------------------------ finding 12: approximate Airtel times

    @Test
    fun `finding 12 - entries are in time order with an approximate Airtel entry and an Absa alert in one minute`() {
        val absaAlert = debit("d", 777, ms(0) + 30_000)
        val air = airtel("a", "airtel.airtime", EventKind.AIRTIME_TOP_UP, 50, "TEST0000050", null, 950, number = "0700000002", sentMs = ms(0) + 45_000)
        val times = build(absaAlert, air).entries.map { it.occurredAtMs }
        assertEquals(times.sorted(), times)
    }

    @Test
    fun `finding 12 - an Absa alert inside a printed Airtel minute comes after the Airtel entry`() {
        // The printed time stands for the start of its minute, so an alert half a minute in comes after it.
        val air = send("a", 100, "TEST0000051", 0, 900)
        val absaAlert = debit("d", 777, ms(0) + 30_000)
        assertEquals(listOf(am("TEST0000051"), msg("d")), build(absaAlert, air).entries.map { it.key })
    }

    // ------------------------------------------------ finding 13: review keys after a hold merge

    @Test
    fun `finding 13 - a review item never names a key that became an alias in a hold merge`() {
        val hold = card("h", 1000, ms(0), "EXAMPLE SHOP", pending = true)
        val s1 = card("s1", 1000, ms(6), "EXAMPLE SHOP")
        val holdDebit = hold.copy(template = TemplateId("absa.account_debit"), kind = EventKind.ACCOUNT_DEBIT)
        val s1Debit = s1.copy(template = TemplateId("absa.account_debit"), kind = EventKind.ACCOUNT_DEBIT)
        val ledger = build(holdDebit, s1Debit, pesalink("ev", EventKind.EVIDENCE_SENT, 1000, ms(3), "EXAMPLE SHOP"))
        val keys = ledger.entries.map { it.key }.toSet()
        assertTrue(ledger.review.isNotEmpty())
        assertTrue(ledger.review.all { item -> item.entries.all { it in keys } })
        assertEquals(listOf(msg("h")), ledger.review.single { it.reason == ReviewReason.AMBIGUOUS_EVIDENCE }.entries)
    }

    // ------------------------------------------------ finding 14: debt by whole template words

    @Test
    fun `finding 14 - a template name containing prepay is not debt`() {
        val p = airtel("p", "airtel.kplc_prepay", EventKind.PAYMENT, 100, "TEST0000088", 0, 900, fee = 0, name = "EXAMPLE")
        assertEquals(Treatment.SPENDING, build(p).of("p").treatment)
    }

    @Test
    fun `finding 14 - a loan template is debt in the direction of the money`() {
        val out = absa("l1", "absa.loan", EventKind.ACCOUNT_DEBIT, kes(100), ms(0))
        val inn = absa("l2", "absa.loan", EventKind.ACCOUNT_CREDIT, kes(100), ms(1))
        val ledger = build(out, inn)
        assertEquals(Treatment.DEBT_REPAYMENT, ledger.of("l1").treatment)
        assertEquals(Treatment.DEBT_DISBURSEMENT, ledger.of("l2").treatment)
    }

    // ------------------------------------------------ finding 15: owner names are contiguous whole words

    @Test
    fun `finding 15 - JOANN EXAMPLE is not ANN EXAMPLE`() {
        val ann = OwnIdentity(names = listOf("ANN EXAMPLE"))
        val ledger = build(debit("d", 3000, ms(0)), receipt("r", 3000, "TEST0000043", 3, 3000, "JOANN EXAMPLE"), identity = ann)
        assertTrue(ledger.transfers.isEmpty())
        assertEquals(Treatment.PROBABLE_TRANSFER, ledger.of("r").treatment)
    }

    @Test
    fun `finding 15 - a configured name inside a longer printed name, in order, is the owner`() {
        val ledger = build(debit("d", 3000, ms(0)), receipt("r", 3000, "TEST0000044", 3, 3000, "MS JANE EXAMPLE"))
        assertEquals(MatchBasis.OWN_IDENTITY, ledger.transfers.single().matchedBy)
    }

    // ------------------------------------------------ finding 16: zero amounts

    @Test
    fun `finding 16 - an account message with an amount of zero is uncounted with NO_AMOUNT`() {
        val zeroAbsa = absa("z1", "absa.account_debit", EventKind.ACCOUNT_DEBIT, Money(0), ms(0))
        val zeroAirtel = airtel("z2", "airtel.send_to_person", EventKind.SEND_TO_PERSON, 0, "TEST0000072", 0, 1000, fee = 0)
        val ledger = build(zeroAbsa, zeroAirtel)
        assertTrue(ledger.entries.isEmpty())
        assertEquals(setOf(UncountedReason.NO_AMOUNT), ledger.orphanEvidence.map { it.reason }.toSet())
        assertEquals(2, ledger.orphanEvidence.size)
    }

    // ------------------------------------------------ finding 10: one test per surviving mutant

    @Test
    fun `mutant - a settlement exactly seven days after its hold merges`() {
        val ledger = build(card("h", 1000, ms(0), "UBER * PENDING", pending = true), card("s", 1000, ms(7 * day), "UBER TRIP"))
        assertEquals(setOf(msg("s")), ledger.entries.single().aliases)
    }

    @Test
    fun `mutant - a hold on one account ending never merges with a settlement on another`() {
        val ledger = build(
            card("h", 1000, ms(0), "UBER * PENDING", pending = true, ref = "XX0000"),
            card("s", 1000, ms(60), "UBER TRIP", ref = "XX9999"),
        )
        assertEquals(2, ledger.entries.size)
        assertEquals(Treatment.PENDING_HOLD, ledger.of("h").treatment)
    }

    @Test
    fun `mutant - of two settlements at the same time the closer amount wins`() {
        // s1 has the lower key, so only the amount can make s2 win.
        val ledger = build(
            card("h", 1000, ms(0), "UBER * PENDING", pending = true),
            card("s1", 1100, ms(60), "UBER TRIP"),
            card("s2", 1050, ms(60), "UBER TRIP"),
        )
        assertEquals(setOf(msg("s2")), ledger.of("h").aliases)
        assertEquals(kes(1050), ledger.of("h").amount)
    }

    @Test
    fun `mutant - a merged hold shows the settled merchant name`() {
        val ledger = build(card("h", 1000, ms(0), "UBER * PENDING", pending = true), card("s", 1050, ms(60), "UBER TRIP"))
        assertEquals("UBER TRIP", ledger.entries.single().counterpartyName)
    }

    @Test
    fun `mutant - a reversal exactly thirty days after its debit links`() {
        val ledger = build(card("d", 800, ms(0), "EXAMPLE SHOP"), reversal("v", 800, ms(30 * day)))
        assertEquals(msg("d"), ledger.of("v").refundOf)
    }

    @Test
    fun `mutant - a reversal links to a pending hold, but never to an unsettled one`() {
        // Decision: a pending hold counts provisionally, so the reversal that releases it must cancel
        // it in its category; left unlinked, the money would count as spent and again as a refund.
        // An unsettled hold is already out of totals, so linking to it would take money off a
        // category that never had it: the reversal stays uncategorised.
        val pending = build(card("h", 800, ms(0), "EXAMPLE SHOP", pending = true), reversal("v", 800, ms(day)))
        assertEquals(msg("h"), pending.of("v").refundOf)
        assertEquals(Treatment.REFUND, pending.of("v").treatment)
        assertEquals(Treatment.PENDING_HOLD, pending.of("h").treatment)

        val unsettled = build(card("h", 800, ms(0), "EXAMPLE SHOP", pending = true), reversal("v", 800, ms(8 * day)))
        assertEquals(Treatment.UNSETTLED_HOLD, unsettled.of("h").treatment)
        assertEquals(Treatment.UNCATEGORISED_REFUND, unsettled.of("v").treatment)
    }

    @Test
    fun `mutant - PesaLink evidence never merges into a card debit`() {
        val ledger = build(card("k", 5000, ms(0), "EXAMPLE SHOP"), pesalink("pl", EventKind.EVIDENCE_SENT, 5000, ms(1), "JOHN EXAMPLE"))
        assertEquals(setOf(MessageKey("k")), ledger.of("k").messageKeys)
        assertEquals(listOf(OrphanEvidence(MessageKey("pl"), EventKind.EVIDENCE_SENT, UncountedReason.EVIDENCE_WITHOUT_ALERT)), ledger.orphanEvidence)
    }

    @Test
    fun `mutant - three strangers give one ambiguous transfer`() {
        val ledger = build(
            debit("d", 3000, ms(0)),
            receipt("r1", 3000, "TEST0000046", 2, 3000, "JOHN EXAMPLE"),
            receipt("r2", 3000, "TEST0000047", 4, 6000, "JOHN EXAMPLE"),
        )
        val item = ledger.review.single()
        assertEquals(ReviewReason.AMBIGUOUS_TRANSFER, item.reason)
        assertEquals(3, item.entries.size)
    }

    @Test
    fun `mutant - a sent time of zero falls back to the received time`() {
        val d = debit("d", 100, ms(0)).copy(sentAtMs = 0, receivedAtMs = ms(5))
        assertEquals(ms(5), build(d).entries.single().occurredAtMs)
    }

    @Test
    fun `mutant - a merged Airtel entry is completed when any of its messages is`() {
        val named = airtel("t1", "airtel.pay_account", EventKind.PAYMENT, 500, "TEST0000001", 5, 9500, fee = 5, name = "EXAMPLE SHOP", ref = "TILL", status = EventStatus.PENDING)
        val generic = airtel("t2", "airtel.till_generic", EventKind.PAYMENT, 500, "TEST0000001", 5, 9500, fee = 5)
        assertEquals(EventStatus.COMPLETED, build(named, generic).entries.single().status)
    }

    @Test
    fun `mutant - the leading message's fee is kept and a later message never overwrites it`() {
        val named = airtel("t1", "airtel.pay_account", EventKind.PAYMENT, 500, "TEST0000001", 5, 9500, fee = 7, name = "EXAMPLE SHOP", ref = "TILL")
        val generic = airtel("t2", "airtel.till_generic", EventKind.PAYMENT, 500, "TEST0000001", 5, 9500, fee = 9)
        assertEquals(kes(7), build(generic, named).entries.single().fee)
    }

    @Test
    fun `mutant - a pending credit is never income`() {
        val c = absa("c", "absa.account_credit", EventKind.ACCOUNT_CREDIT, kes(700), ms(0), status = EventStatus.PENDING)
        assertEquals(Treatment.PENDING_HOLD, build(c).entries.single().treatment)
    }

    @Test
    fun `mutant - a Kenya Power token joins a paybill payment named Kenya Power`() {
        val bill = airtel("b", "airtel.pay_account", EventKind.PAYMENT, 1000, "TEST0000003", 0, 5000, fee = 0, name = "KENYA POWER", ref = "ACC0003")
        val ledger = build(bill, token("k", 1000, 1, 41_500))
        assertEquals(41_500L, ledger.entries.single().energyWh)
    }

    // ------------------------------------------------ determinism fuzz

    @Test
    fun `fuzz - random sequences give an identical ledger under shuffle and duplication, with every invariant`() {
        val rnd = Random(4242)
        repeat(300) { round ->
            val evs = mutableListOf<ParsedEvent>()
            var bal = 10_000L
            val amounts = listOf(100L, 250L, 500L, 1000L)
            for (i in 0 until 25) {
                val m = rnd.nextLong(0, 40)
                val a = amounts[rnd.nextInt(amounts.size)]
                val id = "TEST%07d".format(round * 100 + i)
                when (rnd.nextInt(12)) {
                    0 -> { bal += a; evs += receipt("r$i", a, id, m, bal, if (rnd.nextBoolean()) "JANE EXAMPLE" else "JOHN EXAMPLE") }
                    1 -> { bal -= a; evs += send("s$i", a, id, m, bal) }
                    2 -> evs += debit("d$i", a, ms(m) + rnd.nextLong(0, 59_000))
                    3 -> evs += credit("c$i", a, ms(m) + rnd.nextLong(0, 59_000))
                    4 -> evs += pesalink("pl$i", EventKind.EVIDENCE_SENT, a, ms(m), if (rnd.nextBoolean()) "JANE EXAMPLE" else "JOHN EXAMPLE")
                    5 -> evs += pesalink("pr$i", EventKind.EVIDENCE_RECEIVED, a, ms(m), "JOHN EXAMPLE")
                    6 -> evs += reversal("v$i", a, ms(m))
                    7 -> evs += card("h$i", a, ms(m), "UBER * PENDING", pending = true)
                    8 -> evs += card("k$i", a, ms(m), "UBER TRIP")
                    9 -> { bal -= a; evs += airtel("p$i", "airtel.pay_account", EventKind.PAYMENT, a, id, m, bal, fee = 0, name = "ABSA BANK", ref = "2040000000") }
                    10 -> evs += mpesaReceived("mr$i", a, ms(m), "MPREF%05d".format(i))
                    else -> { bal -= a; evs += airtel("t$i", "airtel.till_generic", EventKind.PAYMENT, a, id, m, bal, fee = 0) }
                }
            }
            val l = engine.build(evs, own)
            assertEquals(l, engine.build(evs.shuffled(rnd), own), "round $round shuffle")
            assertEquals(l, engine.build(evs + evs.shuffled(rnd), own), "round $round duplicate")
            val placed = l.entries.flatMap { it.messageKeys } + l.orphanEvidence.map { it.message }
            assertEquals(placed.size, placed.toSet().size, "round $round: a message is in two places")
            assertEquals(evs.map { it.messageKey }.toSet(), placed.toSet(), "round $round: a message is missing")
            val keys = l.entries.map { it.key }.toSet()
            val uncounted = l.orphanEvidence.map { it.message }.toSet()
            assertTrue(l.review.all { it.entries.all { k -> k in keys } && it.messages.all { m -> m in uncounted } }, "round $round review key")
            val sides = l.transfers.flatMap { listOfNotNull(it.out, it.into) }
            assertEquals(sides.size, sides.toSet().size, "round $round: an entry is on two transfers")
            assertTrue(l.entries.all { it.amount.minorUnits > 0 }, "round $round: an amount is not positive")
            assertEquals(l.transfers.map { it.id }.size, l.transfers.map { it.id }.toSet().size, "round $round transfer IDs")
        }
    }
}
