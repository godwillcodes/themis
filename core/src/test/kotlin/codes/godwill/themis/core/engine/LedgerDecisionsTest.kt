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
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The phase 5 contract: owner decisions, stable IDs and month totals. Made-up data only. */
class LedgerDecisionsTest {
    private val engine = LedgerEngine()
    private val own = OwnIdentity(airtelNumber = "0700000001", absaEnding = "0000", names = listOf("JANE EXAMPLE"))
    private val base = LocalDateTime.of(2026, 3, 10, 10, 0)
    private fun at(m: Long) = base.plusMinutes(m)
    private fun ms(m: Long) = at(m).atZone(NAIROBI).toInstant().toEpochMilli()
    private fun kes(w: Long) = Money(w * 100)
    private fun am(id: String) = TransactionKey.ofAirtelId(id)
    private fun msg(k: String) = TransactionKey.ofMessage(MessageKey(k))

    private fun absa(k: String, template: String, kind: EventKind, amount: Money, sentMs: Long, status: EventStatus = EventStatus.COMPLETED, name: String? = null) =
        ParsedEvent(
            MessageKey(k), Provider.ABSA, TemplateId(template), 1, kind, status, amount, counterpartyName = name,
            accountReference = "XX0000", sentAtMs = sentMs, receivedAtMs = sentMs + 2000,
        )

    private fun debit(k: String, a: Long, t: Long) = absa(k, "absa.account_debit", EventKind.ACCOUNT_DEBIT, kes(a), t)
    private fun credit(k: String, a: Long, t: Long) = absa(k, "absa.account_credit", EventKind.ACCOUNT_CREDIT, kes(a), t)
    private fun card(k: String, a: Long, t: Long, merchant: String, pending: Boolean = false) =
        absa(k, "absa.card_debit", EventKind.CARD_DEBIT, kes(a), t, if (pending) EventStatus.PENDING else EventStatus.COMPLETED, merchant)
    private fun reversal(k: String, a: Long, t: Long) = absa(k, "absa.reversal", EventKind.REVERSAL, kes(a), t)

    private fun airtel(
        k: String, template: String, kind: EventKind, a: Long, id: String, minute: Long, bal: Long, fee: Long = 0, name: String = "JOHN EXAMPLE",
        number: String? = "0700000050",
    ) =
        ParsedEvent(
            MessageKey(k), Provider.AIRTEL_MONEY, TemplateId(template), 1, kind, EventStatus.COMPLETED, kes(a), kes(fee), kes(bal),
            name, number, primaryId = id, printedTime = at(minute), sentAtMs = ms(minute), receivedAtMs = ms(minute) + 1000,
        )

    // Changed in wave 2 (balances): a receipt that prints another phone's number is never the other
    // side of an Absa debit, so the receipts here print no number, as the received template allows.
    private fun receipt(k: String, a: Long, id: String, minute: Long, bal: Long, name: String) =
        airtel(k, "airtel.received", EventKind.RECEIPT, a, id, minute, bal, name = name, number = null)
    private fun send(k: String, a: Long, id: String, minute: Long, bal: Long, fee: Long = 0) =
        airtel(k, "airtel.send_to_person", EventKind.SEND_TO_PERSON, a, id, minute, bal, fee)

    private fun build(events: List<ParsedEvent>, decisions: OwnerDecisions = OwnerDecisions()) = engine.build(events, own, EngineSettings(), decisions)
    private fun Ledger.of(k: TransactionKey) = entries.single { it.key == k }

    private fun assertStableUnderShuffle(events: List<ParsedEvent>, decisions: OwnerDecisions) {
        val expected = build(events, decisions)
        val random = Random(55)
        repeat(20) { assertEquals(expected, build(events.shuffled(random), decisions)) }
        assertEquals(expected, build(events + events.reversed(), decisions))
    }

    // ------------------------------------------------------------ transfers

    private val strangerPair = listOf(debit("d", 3000, ms(0)), receipt("r", 3000, "TEST0000045", 3, 3000, "JOHN EXAMPLE"))

    @Test
    fun `confirming a probable pair makes it a transfer that survives a shuffled rebuild`() {
        assertEquals(Treatment.PROBABLE_TRANSFER, build(strangerPair).of(msg("d")).treatment)
        val decisions = OwnerDecisions(confirmedTransfers = setOf(msg("d") to am("TEST0000045")))
        val ledger = build(strangerPair, decisions)
        assertEquals(listOf(Transfer(msg("d"), am("TEST0000045"), MatchBasis.OWNER_CONFIRMED)), ledger.transfers)
        assertTrue(ledger.entries.all { it.treatment == Treatment.TRANSFER })
        assertEquals(emptyList(), ledger.review)
        assertEquals(emptyList(), ledger.staleDecisions)
        assertStableUnderShuffle(strangerPair, decisions)
    }

    @Test
    fun `a confirmed pair given in money-in, money-out order is still applied`() {
        val ledger = build(strangerPair, OwnerDecisions(confirmedTransfers = setOf(am("TEST0000045") to msg("d"))))
        assertEquals(listOf(Transfer(msg("d"), am("TEST0000045"), MatchBasis.OWNER_CONFIRMED)), ledger.transfers)
    }

    @Test
    fun `a rejected probable pair takes each side's default treatment`() {
        val decisions = OwnerDecisions(rejectedTransfers = setOf(msg("d") to am("TEST0000045")))
        val ledger = build(strangerPair, decisions)
        assertEquals(Treatment.SPENDING, ledger.of(msg("d")).treatment)
        assertEquals(Treatment.INCOME, ledger.of(am("TEST0000045")).treatment)
        assertEquals(emptyList(), ledger.transfers)
        assertEquals(emptyList(), ledger.review)
        assertEquals(emptyList(), ledger.staleDecisions)
        assertStableUnderShuffle(strangerPair, decisions)
    }

    @Test
    fun `a rejected identity pair is not paired, and the owner's receipt stays a one-sided transfer`() {
        val events = listOf(debit("d", 3000, ms(0)), receipt("r", 3000, "TEST0000040", 3, 3000, "JANE EXAMPLE"))
        val ledger = build(events, OwnerDecisions(rejectedTransfers = setOf(am("TEST0000040") to msg("d"))))
        assertEquals(Treatment.SPENDING, ledger.of(msg("d")).treatment)
        assertEquals(listOf(Transfer(null, am("TEST0000040"), MatchBasis.OWN_IDENTITY)), ledger.transfers)
    }

    /**
     * "Not a transfer" now means ordinary money (decided in wave 2): a mark of false the owner
     * made before, when it only set the review item aside, is read with the new meaning. On a
     * receipt from the owner's own name with nothing to pair it, that is income.
     */
    @Test
    fun `an earlier not-a-transfer mark on a one-sided own-identity receipt makes it income`() {
        val events = listOf(receipt("r", 3000, "TEST0000041", 3, 3000, "JANE EXAMPLE"))
        assertEquals(listOf(Transfer(null, am("TEST0000041"), MatchBasis.OWN_IDENTITY)), build(events).transfers, "without the mark: a one-sided transfer")
        val decisions = OwnerDecisions(notTransfers = setOf(am("TEST0000041")))
        val ledger = build(events, decisions)
        assertEquals(emptyList(), ledger.transfers)
        assertEquals(Treatment.INCOME, ledger.of(am("TEST0000041")).treatment)
        assertEquals(emptyList(), ledger.review)
        assertEquals(emptyList(), ledger.staleDecisions)
        assertStableUnderShuffle(events, decisions)
    }

    @Test
    fun `a marked entry is a one-sided transfer with no review item`() {
        val events = listOf(debit("d", 3000, ms(0)))
        val decisions = OwnerDecisions(markedTransfers = setOf(msg("d")))
        val ledger = build(events, decisions)
        assertEquals(listOf(Transfer(msg("d"), null, MatchBasis.OWNER_CONFIRMED)), ledger.transfers)
        assertEquals(Treatment.TRANSFER, ledger.entries.single().treatment)
        assertEquals(emptyList(), ledger.review)
        assertStableUnderShuffle(events, decisions)
    }

    // ------------------------------------------------------------ refunds

    private val twoDebitsOneReversal = listOf(
        card("d-old", 800, ms(0), "EXAMPLE SHOP"),
        card("d-new", 800, ms(60), "EXAMPLE SHOP"),
        reversal("v", 800, ms(120)),
    )

    @Test
    fun `a confirmed refund link is used instead of the guess, with no review item`() {
        assertEquals(msg("d-new"), build(twoDebitsOneReversal).of(msg("v")).refundOf)
        val decisions = OwnerDecisions(confirmedRefundLinks = mapOf(msg("v") to msg("d-old")))
        val ledger = build(twoDebitsOneReversal, decisions)
        val refund = ledger.of(msg("v"))
        assertEquals(msg("d-old"), refund.refundOf)
        assertTrue(refund.refundLinkConfirmed)
        assertEquals(Treatment.REFUND, refund.treatment)
        assertEquals(emptyList(), ledger.review)
        assertStableUnderShuffle(twoDebitsOneReversal, decisions)
    }

    @Test
    fun `a rejected refund link makes the engine guess the next debit, still for review`() {
        val decisions = OwnerDecisions(rejectedRefundLinks = setOf(msg("v") to msg("d-new")))
        val ledger = build(twoDebitsOneReversal, decisions)
        assertEquals(msg("d-old"), ledger.of(msg("v")).refundOf)
        assertFalse(ledger.of(msg("v")).refundLinkConfirmed)
        assertEquals(ReviewReason.UNCONFIRMED_REFUND_LINK, ledger.review.single().reason)
        assertEquals(emptyList(), ledger.staleDecisions)
    }

    @Test
    fun `a confirmed refund link may name a hold by its settlement's key`() {
        val events = listOf(card("h", 1000, ms(0), "UBER * PENDING", pending = true), card("s", 1000, ms(60), "UBER TRIP"), reversal("v", 1000, ms(120)))
        val ledger = build(events, OwnerDecisions(confirmedRefundLinks = mapOf(msg("v") to msg("s"))))
        assertEquals(msg("h"), ledger.of(msg("v")).refundOf)
        assertEquals(emptyList(), ledger.staleDecisions)
    }

    // ------------------------------------------------------------ gaps

    private val gapped = listOf(
        receipt("r", 5000, "TEST0000140", 0, 5000, "JOHN EXAMPLE"),
        send("s", 1000, "TEST0000141", 20, 2970, fee = 30),
    )

    @Test
    fun `a gap reason from the owner is attached to the gap, which leaves review`() {
        val gap = build(gapped).gaps.single()
        val ledger = build(gapped, OwnerDecisions(gapReasons = mapOf(gap.id to "MISSINGSMS")))
        assertEquals("MISSINGSMS", ledger.gaps.single().reasonCode)
        assertEquals(gap.id, ledger.gaps.single().id)
        assertTrue(ledger.review.none { it.reason == ReviewReason.BALANCE_GAP })
    }

    // ------------------------------------------------------------ stale decisions

    @Test
    fun `decisions that match nothing are ignored and listed as stale`() {
        val ghost = msg("ghost")
        val decisions = OwnerDecisions(
            confirmedTransfers = setOf(ghost to am("TEST0000045")),
            rejectedTransfers = setOf(msg("d") to ghost),
            confirmedRefundLinks = mapOf(ghost to msg("d")),
            rejectedRefundLinks = setOf(ghost to msg("d")),
            markedTransfers = setOf(ghost),
            gapReasons = mapOf(GapId("0".repeat(32)) to "MISSINGSMS"),
        )
        val ledger = build(strangerPair, decisions)
        assertEquals(build(strangerPair).copy(staleDecisions = ledger.staleDecisions), ledger, "stale decisions change nothing else")
        assertEquals(
            listOf(
                StaleDecision(DecisionKind.CONFIRMED_TRANSFER, listOf(ghost, am("TEST0000045"))),
                StaleDecision(DecisionKind.REJECTED_TRANSFER, listOf(msg("d"), ghost)),
                StaleDecision(DecisionKind.CONFIRMED_REFUND_LINK, listOf(ghost, msg("d"))),
                StaleDecision(DecisionKind.REJECTED_REFUND_LINK, listOf(ghost, msg("d"))),
                StaleDecision(DecisionKind.MARKED_TRANSFER, listOf(ghost)),
                StaleDecision(DecisionKind.GAP_REASON, gap = GapId("0".repeat(32))),
            ),
            ledger.staleDecisions,
        )
        assertStableUnderShuffle(strangerPair, decisions)
    }

    @Test
    fun `a decision whose entries no longer fit is stale too`() {
        // Two money-out entries cannot be one transfer, and a key cannot be on two confirmed pairs.
        val events = strangerPair + debit("d2", 3000, ms(1))
        val ledger = build(
            events,
            OwnerDecisions(confirmedTransfers = setOf(msg("d") to msg("d2"), msg("d") to am("TEST0000045"), msg("d2") to am("TEST0000045"))),
        )
        assertEquals(listOf(Transfer(msg("d"), am("TEST0000045"), MatchBasis.OWNER_CONFIRMED)), ledger.transfers)
        assertEquals(2, ledger.staleDecisions.size)
        assertTrue(ledger.staleDecisions.all { it.kind == DecisionKind.CONFIRMED_TRANSFER })
    }

    // ------------------------------------------------------------ stable IDs

    @Test
    fun `transfer, review and gap IDs are derived from their keys and survive a rebuild`() {
        val events = strangerPair + gapped
        val a = build(events)
        val b = build(events.shuffled(Random(3)))
        assertEquals(a.review.map { it.id }, b.review.map { it.id })
        assertEquals(a.gaps.map { it.id }, b.gaps.map { it.id })
        val t = Transfer(msg("d"), am("TEST0000045"), MatchBasis.OWN_IDENTITY)
        assertEquals(t.id, t.copy(matchedBy = MatchBasis.OWNER_CONFIRMED).id, "the basis is not part of the identity")
        assertNotEquals(t.id, Transfer(am("TEST0000045"), msg("d"), MatchBasis.OWN_IDENTITY).id, "the direction is")
        assertNotEquals(t.id, Transfer(msg("d"), null, MatchBasis.OWN_IDENTITY).id)
        val item = ReviewItem(ReviewReason.UNCONFIRMED_TRANSFER, listOf(msg("d"), am("TEST0000045")))
        assertEquals(item.id, item.copy(entries = item.entries.reversed()).id, "keys are sorted")
        assertNotEquals(item.id, item.copy(reason = ReviewReason.AMBIGUOUS_TRANSFER).id)
        assertEquals(a.review.map { it.id }.size, a.review.map { it.id }.toSet().size)
    }

    @Test
    fun `IDs and decisions never print what they are made from`() {
        val t = Transfer(am("TEST0000045"), null, MatchBasis.OWN_IDENTITY)
        for (printed in listOf(t.id.toString(), ReviewItem(ReviewReason.ONE_SIDED_TRANSFER, listOf(am("TEST0000045"))).id.toString(),
            Gap(am("TEST0000045"), am("TEST0000046"), Money(5)).id.toString(),
            OwnerDecisions(markedTransfers = setOf(am("TEST0000045")), gapReasons = mapOf(GapId("x") to "MISSINGSMS")).toString())) {
            assertFalse(printed.contains("TEST0000045") || printed.contains(t.id.value) || printed.contains("MISSINGSMS"), printed)
        }
    }

    // ------------------------------------------------------------ totals

    private val month = YearMonth.of(2026, 3)

    private fun monthEvents(): List<ParsedEvent> = listOf(
        receipt("r", 5000, "TEST0000140", 0, 5000, "JOHN EXAMPLE"),
        send("s", 1000, "TEST0000141", 20, 2970, fee = 30),
        debit("d-tr", 2500, ms(60)),
        receipt("r-tr", 2500, "TEST0000142", 62, 5470, "JANE EXAMPLE"),
        debit("d-pr", 900, ms(120)),
        receipt("r-pr", 900, "TEST0000143", 121, 6370, "JOHN EXAMPLE"),
        // Late in the month, so it is still pending against the latest event.
        card("hold", 1000, LocalDateTime.of(2026, 3, 31, 22, 0).atZone(NAIROBI).toInstant().toEpochMilli(), "UBER * PENDING", pending = true),
        card("buy", 800, ms(300), "EXAMPLE SHOP"),
        reversal("v", 800, ms(400)),
        reversal("v-alone", 333, ms(500)),
        credit("c", 12_345, ms(600)),
        absa("loan", "absa.loan_repayment", EventKind.ACCOUNT_DEBIT, kes(100), ms(700)),
        card("usd", 0, ms(800), "EXAMPLE.COM").copy(amount = Money(499, "USD")),
        // The last minutes of March in Nairobi are still March, though already April in some zones.
        debit("late", 77, LocalDateTime.of(2026, 3, 31, 23, 30).atZone(NAIROBI).toInstant().toEpochMilli()),
        debit("april", 88, LocalDateTime.of(2026, 4, 1, 0, 30).atZone(NAIROBI).toInstant().toEpochMilli()),
    )

    @Test
    fun `every non-zero totals figure is the sum of entries that exist`() {
        val ledger = build(monthEvents())
        val totals = totals(ledger, month)
        val byKey = ledger.entries.associateBy { it.key }
        assertEquals(setOf("KES", "USD"), totals.byCurrency.keys)
        var nonZero = 0
        for ((currency, t) in totals.byCurrency) for ((name, figure) in t.figures()) {
            assertEquals(figure.lines.fold(Money(0, currency)) { a, l -> a + l.amount }, figure.total, "$currency $name")
            if (figure.total.minorUnits == 0L && figure.lines.isEmpty()) continue
            nonZero++
            for (line in figure.lines) {
                val entry = byKey[line.key]
                assertTrue(entry != null, "$currency $name names a key that is not an entry")
                when (name) {
                    "fees" -> assertEquals(entry.fee, line.amount)
                    "unexplainedBalanceChange" -> assertTrue(ledger.gaps.any { it.before == line.key && it.difference == line.amount })
                    else -> assertEquals(entry.amount, line.amount, "$currency $name")
                }
            }
        }
        assertTrue(nonZero >= 12, "the scenario touches most figures")

        val k = totals.byCurrency.getValue("KES")
        assertEquals(kes(5000 + 12_345), k.moneyIn.total)
        assertEquals(kes(1000 + 1000 + 800 + 77), k.moneyOut.total, "spending plus the pending hold, provisionally")
        assertEquals(kes(1000), k.pendingHolds.total)
        assertEquals(kes(30), k.fees.total)
        assertEquals(kes(2500), k.transfersOut.total)
        assertEquals(kes(2500), k.transfersIn.total)
        assertEquals(kes(900), k.probableTransfersOut.total)
        assertEquals(kes(900), k.probableTransfersIn.total)
        assertEquals(kes(800), k.refunds.total)
        assertEquals(kes(333), k.uncategorisedRefunds.total)
        assertEquals(kes(100), k.debtRepaid.total)
        assertEquals(Money(0), k.debtReceived.total)
        assertEquals(kes(-1000), k.unexplainedBalanceChange.total)
        assertEquals(Money(499, "USD"), totals.byCurrency.getValue("USD").moneyOut.total)
        assertTrue(k.moneyOut.lines.none { it.key == msg("april") })
        assertEquals(kes(88), totals(ledger, YearMonth.of(2026, 4)).byCurrency.getValue("KES").moneyOut.total)
    }

    @Test
    fun `an unsettled hold is out of totals and a pending credit is never money in`() {
        val day = 24 * 60L
        val events = listOf(
            card("hold", 1000, ms(0), "UBER * PENDING", pending = true),
            absa("pc", "absa.account_credit", EventKind.ACCOUNT_CREDIT, kes(400), ms(8 * day), EventStatus.PENDING),
        )
        val t = totals(build(events), month).byCurrency.getValue("KES")
        assertEquals(Money(0), t.moneyOut.total)
        assertEquals(Money(0), t.moneyIn.total)
        assertEquals(kes(400), t.pendingIncoming.total)
        assertNull(totals(build(events), YearMonth.of(2025, 1)).byCurrency["KES"])
    }
}
