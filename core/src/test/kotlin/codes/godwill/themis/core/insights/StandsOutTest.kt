package codes.godwill.themis.core.insights

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.engine.Gap
import codes.godwill.themis.core.engine.ReviewItem
import codes.godwill.themis.core.engine.ReviewReason
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.insights.Fx.card
import codes.godwill.themis.core.insights.Fx.entry
import codes.godwill.themis.core.insights.Fx.key
import codes.godwill.themis.core.insights.Fx.merchantId
import codes.godwill.themis.core.insights.Fx.ms
import codes.godwill.themis.core.insights.Fx.personId
import codes.godwill.themis.core.insights.Fx.send
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class StandsOutTest {
    private val history = (0 until 25).map { i -> card("ref$i", ms(2026, 2, 1 + i), 100L + i, "EXAMPLE SHOP") }
    private val entries = history + listOf(
        card("big", ms(2026, 3, 3), 1000, "EXAMPLE JEWELLER"),
        send("new", ms(2026, 3, 4), 150, "0700000096"),
        card("again", ms(2026, 3, 4, 13), 110, "EXAMPLE SHOP"),
        entry("in1", ms(2026, 3, 6), 500, EventKind.RECEIPT, treatment = Treatment.INCOME),
        entry("in2", ms(2026, 3, 7), 700, EventKind.RECEIPT, treatment = Treatment.INCOME),
        entry("in3", ms(2026, 3, 8), 900, EventKind.RECEIPT, treatment = Treatment.INCOME),
    )
    private val ledger = Fx.ledger(
        entries,
        gaps = listOf(Gap(key("in1"), key("in2"), Money(-5000))),
        review = listOf(ReviewItem(ReviewReason.UNCONFIRMED_TRANSFER, listOf(key("in1")))),
    )
    private val asOf = ms(2026, 3, 10)

    private fun attempt(k: String, at: Long) = FailedAttempt(MessageKey(k), at)

    @Test
    fun `unusually large against the owner's own median and MAD`() {
        val s = standsOut(Fx.ctx(ledger, asOf))
        val u = s.unusual.single()
        assertEquals(key("big"), u.payment.lines.single().key)
        assertEquals(Money(11_200), u.median) // the lower median of 28 payments
        // The logs barely spread, so their MAD is raised to its floor: about three times the median.
        assertEquals(Money(Math.floor(Math.exp(Math.log(11_200.0) + 3.0 * 1.4826 * 0.25)).toLong()), u.threshold)
        assertEquals(true, u.threshold.minorUnits in 33_000..35_000)
        assertEquals(merchantId("EXAMPLE JEWELLER"), u.recipient)
        assertEquals(Confidence.LOW, u.basis.confidence) // 38 days of history
        assertEquals(28, s.reference.lines.size)
        Fx.assertTraces(s, ledger)
    }

    @Test
    fun `too little history flags nothing as unusual`() {
        val l = Fx.ledger(history.take(10) + card("big", ms(2026, 2, 20), 100_000, "EXAMPLE JEWELLER"))
        assertEquals(emptyList(), standsOut(Fx.ctx(l, ms(2026, 2, 21))).unusual)
    }

    @Test
    fun `first-time recipients this month, people and merchants`() {
        val s = standsOut(Fx.ctx(ledger, asOf))
        assertEquals(listOf(merchantId("EXAMPLE JEWELLER") to false, personId("0700000096") to true), s.firstTime.map { it.recipient to it.isPerson })
        assertEquals(Confidence.HIGH, s.firstTime.first().basis.confidence) // 28 days of history before this month
    }

    @Test
    fun `a run of failed attempts, and the check says when it was skipped`() {
        val failed = listOf(
            attempt("f1", ms(2026, 3, 5, 10, 0)), attempt("f2", ms(2026, 3, 5, 10, 10)), attempt("f3", ms(2026, 3, 5, 10, 25)),
            attempt("f4", ms(2026, 3, 5, 12, 0)),
            attempt("g1", ms(2026, 2, 20, 9, 0)), attempt("g2", ms(2026, 2, 20, 9, 1)), attempt("g3", ms(2026, 2, 20, 9, 2)),
        )
        val s = standsOut(InsightContext.of(Fx.input(ledger, asOf, failed = failed.reversed())))
        assertEquals(true, s.failed.available)
        assertEquals(4, s.failed.thisMonth)
        assertEquals(listOf(listOf("f1", "f2", "f3")), s.failed.runs.map { r -> r.messages.map { it.value } })
        val skipped = standsOut(Fx.ctx(ledger, asOf)).failed
        assertFalse(skipped.available)
        assertEquals(emptyList(), skipped.runs)
    }

    @Test
    fun `money in flagged by review or by a break in the balance sequence`() {
        val s = standsOut(Fx.ctx(ledger, asOf))
        assertEquals(listOf(key("in1"), key("in2")), s.flaggedIncoming.map { it.entry.lines.single().key })
        assertEquals(listOf(ReviewReason.UNCONFIRMED_TRANSFER), s.flaggedIncoming[0].reasons)
        assertEquals(false, s.flaggedIncoming[0].breaksBalance)
        assertEquals(true, s.flaggedIncoming[1].breaksBalance)
    }
}
