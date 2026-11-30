package codes.godwill.themis.core.insights

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.engine.MatchBasis
import codes.godwill.themis.core.engine.Transfer
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.insights.Fx.card
import codes.godwill.themis.core.insights.Fx.entry
import codes.godwill.themis.core.insights.Fx.kes
import codes.godwill.themis.core.insights.Fx.key
import codes.godwill.themis.core.insights.Fx.merchantId
import codes.godwill.themis.core.insights.Fx.ms
import codes.godwill.themis.core.insights.Fx.send
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The edges of every rule: one step either side of each threshold. */
class BoundaryTest {
    private val day0: LocalDate = LocalDate.of(2026, 1, 5)
    private fun at(d: LocalDate) = Fx.ms(d.year, d.monthValue, d.dayOfMonth)

    /** Payments of [amounts] to one merchant, [gaps] days apart, with "now" [after] days after the last. */
    private fun charges(gaps: List<Long>, amounts: List<Long> = List(gaps.size + 1) { 1000L }, after: Long = 1): RecurringCharge? {
        val dates = gaps.runningFold(day0) { d, g -> d.plusDays(g) }
        val es = dates.mapIndexed { i, d -> card("c$i", at(d), amounts[i], "EXAMPLE STREAMING") }
        return recurring(Fx.ctx(Fx.ledger(es), at(dates.last().plusDays(after)))).charges.singleOrNull()
    }

    @Test
    fun `monthly gaps of 25 and 35 days fit, 36 does not`() {
        assertEquals(Cadence.MONTHLY, charges(listOf(25L))?.cadence)
        assertEquals(Cadence.MONTHLY, charges(listOf(35L))?.cadence)
        assertNull(charges(listOf(36L)))
        assertNull(charges(listOf(24L, 24L, 24L)))
    }

    @Test
    fun `weekly gaps of 5 and 9 days fit, 10 does not`() {
        assertEquals(Cadence.WEEKLY, charges(listOf(5L, 5L))?.cadence)
        assertEquals(Cadence.WEEKLY, charges(listOf(9L, 9L))?.cadence)
        assertNull(charges(listOf(10L, 10L)))
    }

    @Test
    fun `an exact five percent change is a changed price, just under is not`() {
        assertEquals(RecurringStatus.CHANGED_PRICE, charges(listOf(30L, 30L), listOf(1000, 1000, 1050))?.status)
        assertEquals(RecurringStatus.ACTIVE, charges(listOf(30L, 30L), listOf(1000, 1000, 1049))?.status)
    }

    @Test
    fun `exactly period plus tolerance since the last charge is not yet stopped`() {
        assertEquals(RecurringStatus.ACTIVE, charges(listOf(30L, 30L), after = 35)?.status)
        assertEquals(RecurringStatus.STOPPED, charges(listOf(30L, 30L), after = 36)?.status)
        assertEquals(RecurringStatus.ACTIVE, charges(listOf(7L, 7L), after = 9)?.status)
        assertEquals(RecurringStatus.STOPPED, charges(listOf(7L, 7L), after = 10)?.status)
    }

    @Test
    fun `one irregular gap in a regular series means it is not recurring`() {
        assertEquals(Cadence.MONTHLY, charges(listOf(30L, 30L, 30L, 30L))?.cadence)
        assertNull(charges(listOf(30L, 30L, 50L, 30L)))
    }

    @Test
    fun `failed attempts exactly thirty minutes apart are one run`() {
        val t = ms(2026, 3, 5, 10)
        val gap = UnusualRules.RUN_GAP_MS
        val l = Fx.ledger(listOf(card("x", ms(2026, 3, 1), 100, "EXAMPLE SHOP")))
        fun runs(step: Long) = standsOut(
            InsightContext.of(Fx.input(l, ms(2026, 3, 10), failed = (0 until 3).map { FailedAttempt(MessageKey("f$it"), t + it * step) })),
        ).failed.runs.size
        assertEquals(1, runs(gap))
        assertEquals(0, runs(gap + 1))
    }

    @Test
    fun `an outflow at the top-up's own millisecond is not money that left after it`() {
        val t = ms(2026, 3, 1, 10)
        val l = Fx.ledger(
            listOf(
                entry("ab", t - 60_000, 1000, EventKind.ACCOUNT_DEBIT, Provider.ABSA, Treatment.TRANSFER),
                entry("am", t, 1000, EventKind.RECEIPT, Provider.AIRTEL_MONEY, Treatment.TRANSFER),
                send("same", t, 1000, "0700000011"),
                send("later", t + 3 * DAY_MS, 1000, "0700000011"),
            ),
            transfers = listOf(Transfer(key("ab"), key("am"), MatchBasis.REFERENCE)),
        )
        assertEquals(listOf<Long?>(3L), walletFunding(Fx.ctx(l, ms(2026, 3, 20))).topUps.map { it.lastedDays })
    }

    private fun cost(vararg es: codes.godwill.themis.core.engine.LedgerEntry) = movingMoneyCost(Fx.ctx(Fx.ledger(es.toList()), ms(2026, 5, 10)))

    @Test
    fun `a past send of exactly the combined amount prices one send`() {
        val day = ms(2026, 5, 3)
        val m = cost(
            send("a1", day, 500, "0700000011", fee = 15), send("a2", day + 60_000, 500, "0700000011", fee = 15),
            send("ref", ms(2026, 4, 20), 1000, "0700000012", fee = 13),
        )
        assertEquals(kes(13), m.smallSends.single().oneSendFee.total)
        assertEquals(0, m.smallSendsUnpriced)
    }

    @Test
    fun `a single send is never avoidable, and a group with no saving is not listed`() {
        val day = ms(2026, 5, 3)
        val single = cost(send("a1", day, 1000, "0700000011", fee = 30), send("ref", ms(2026, 4, 20), 3000, "0700000012", fee = 13))
        assertEquals(emptyList(), single.smallSends)
        val noSaving = cost(
            send("a1", day, 100, "0700000011", fee = 10), send("a2", day + 60_000, 100, "0700000011", fee = 10),
            send("ref", ms(2026, 4, 20), 300, "0700000012", fee = 25),
        )
        assertEquals(emptyList(), noSaving.smallSends)
        assertEquals(0, noSaving.smallSendsUnpriced)
    }

    @Test
    fun `a card alert with a country and no place is placed`() {
        val l = Fx.ledger(listOf(card("k", ms(2026, 3, 2), 100, "EXAMPLE SHOP", country = "KE"), card("n", ms(2026, 3, 3), 100, "EXAMPLE SHOP")))
        val p = places(Fx.ctx(l, ms(2026, 3, 10)))
        assertEquals(listOf("KE" to null), p.cardPlaces.map { it.country to it.location })
        assertEquals(1, p.cardWithoutPlace)
    }

    @Test
    fun `a Saturday entry is weekend spending`() {
        val l = Fx.ledger(listOf(entry("sat", ms(2026, 3, 7), 100), entry("fri", ms(2026, 3, 6), 200)))
        val t = timing(Fx.ctx(l, ms(2026, 3, 8)))
        assertEquals(java.time.DayOfWeek.SATURDAY, InsightContext.date(ms(2026, 3, 7)).dayOfWeek)
        assertEquals(kes(100), t.weekend.total)
        assertEquals(kes(200), t.weekday.total)
    }

    @Test
    fun `a note keyed by an alias of the entry is found`() {
        val e = entry("main", ms(2026, 3, 2), 100, name = "EXAMPLE SHOP").copy(aliases = setOf(key("alias")))
        val p = purposes(InsightContext.of(Fx.input(Fx.ledger(listOf(e)), ms(2026, 3, 10), notes = mapOf(key("alias") to "x"))))
        assertEquals(listOf(key("main")), p.noted.lines.map { it.key })
    }

    @Test
    fun `an entry exactly at the middle of the history belongs to the later half`() {
        val start = ms(2026, 1, 1, 0, 0)
        val mid = ms(2026, 1, 15, 0, 0)
        val l = Fx.ledger(listOf(entry("s", start, 100, name = "RIDES CO"), entry("m", mid, 200, name = "RIDES CO")))
        val h = habits(Fx.ctx(l, ms(2026, 1, 29, 0, 0) - 1)).byDimension.getValue(Dimension.MERCHANT).single()
        assertEquals(listOf(key("m")), h.laterHalf.lines.map { it.key })
        assertEquals(listOf(key("s")), h.earlierHalf.lines.map { it.key })
    }

    @Test
    fun `with two months covered of three the average comparison is LOW`() {
        val es = listOf(
            card("s", ms(2026, 4, 1, 0, 30), 10, "EXAMPLE SHOP"), // the history starts on 1 April
            card("ap", ms(2026, 4, 10), 1000, "EXAMPLE GROCER"),
            card("my", ms(2026, 5, 10), 1000, "EXAMPLE GROCER"),
            card("j1", ms(2026, 6, 5), 1000, "EXAMPLE GROCER"), card("j2", ms(2026, 6, 6), 1000, "EXAMPLE GROCER"),
            card("j3", ms(2026, 6, 7), 1000, "EXAMPLE GROCER"),
        )
        val ch = changes(Fx.ctx(Fx.ledger(es), ms(2026, 6, 30, 12)))
        assertEquals(2, ch.baselineMonths)
        assertTrue(ConfidenceRules.comparison(91, 5, true) == Confidence.MEDIUM, "91 days and five entries would be MEDIUM if covered")
        val mv = ch.vsPrevious.getValue(Dimension.MERCHANT).first { it.group == merchantId("EXAMPLE GROCER") }
        assertEquals(5, mv.basisAverage.entries)
        assertEquals(91, mv.basisAverage.daysOfHistory)
        assertEquals(Confidence.LOW, mv.basisAverage.confidence)
    }
}
