package codes.godwill.themis.core.insights

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.engine.Figure
import codes.godwill.themis.core.engine.MatchBasis
import codes.godwill.themis.core.engine.Transfer
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.insights.Fx.card
import codes.godwill.themis.core.insights.Fx.entry
import codes.godwill.themis.core.insights.Fx.key
import codes.godwill.themis.core.insights.Fx.ms
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The charts' series: every one adds up to the figure the screen states, and transfers never count. */
class SeriesTest {

    private fun sum(figures: List<Figure>): Money = figures.fold(Money(0)) { a, f -> a + f.total }

    @Test
    fun `the days of this month add up to the month's spending, and the last month of the series is this month`() {
        val d = Synthetic.data(6_000)
        val all = Insights.compute(Synthetic.input(d))
        val s = assertNotNull(all.series)
        assertEquals(all.purposes.total.total, sum(s.days))
        assertEquals(all.purposes.total.total, s.months.last().spent.total)
        assertEquals(s.fees.total, s.months.last().fees.total)
        assertEquals(YearMonth.of(2026, 5), s.month)
        assertEquals(s.asOfDate.dayOfMonth, s.days.size)
        // The trends' last month is each category's part of this month, as where-it-goes groups it.
        s.trends.forEach { t ->
            val purpose = all.purposes.byPurpose.getValue(Dimension.TOP_CATEGORY).single { it.purpose == t.category }
            assertEquals(purpose.spent.total, t.byMonth.last().total)
            assertEquals(s.months.size, t.byMonth.size)
        }
        Fx.assertTraces(s, d.ledger)
    }

    @Test
    fun `each earlier month adds up to that month's own insights`() {
        val d = Synthetic.data(6_000)
        val s = assertNotNull(Insights.compute(Synthetic.input(d)).series)
        assertEquals(5, s.months.size, "history starts in January: five months to May")
        for (flow in s.months.dropLast(1)) {
            val end = InsightContext.startMs(flow.month.plusMonths(1).atDay(1)) - 1
            val then = Insights.compute(Synthetic.input(d).let { InsightInput(it.ledger, end, it.categoryOf, it.merchantOf, it.isPerson, it.notes, it.failedAttempts) })
            assertEquals(then.purposes.total.total, flow.spent.total, "spent in ${flow.month}")
            assertEquals(then.series!!.fees.total, flow.fees.total, "fees in ${flow.month}")
        }
        // Last month day by day is last month's own day by day.
        val prev = s.months[s.months.size - 2]
        assertEquals(prev.spent.total, sum(assertNotNull(s.previousDays)))
    }

    @Test
    fun `transfers between your own accounts are neither money in nor spending`() {
        val entries = listOf(
            entry("out", ms(2026, 3, 5, 9), 10_000, EventKind.ACCOUNT_DEBIT, Provider.ABSA, Treatment.TRANSFER),
            entry("in", ms(2026, 3, 5, 9, 1), 10_000, EventKind.RECEIPT, Provider.AIRTEL_MONEY, Treatment.TRANSFER),
            entry("maybe", ms(2026, 3, 6), 3_000, EventKind.SEND_TO_PERSON, treatment = Treatment.PROBABLE_TRANSFER, number = "0700000001"),
            entry("pay", ms(2026, 3, 1), 50_000, EventKind.ACCOUNT_CREDIT, Provider.ABSA, Treatment.INCOME, name = "ACME LIMITED"),
            card("c1", ms(2026, 3, 7), 1_200, "EXAMPLE SHOP"),
        )
        val ledger = Fx.ledger(entries, transfers = listOf(Transfer(key("out"), key("in"), MatchBasis.REFERENCE)))
        val s = assertNotNull(Insights.compute(Fx.input(ledger, ms(2026, 3, 9))).series)
        val march = s.months.single()
        assertEquals(Fx.kes(50_000), march.moneyIn.total)
        assertEquals(Fx.kes(1_200), march.spent.total)
        assertEquals(Fx.kes(1_200), sum(s.days))
        assertTrue(s.days.flatMap { it.lines }.none { it.key == key("out") || it.key == key("in") || it.key == key("maybe") })
    }

    @Test
    fun `a refund bigger than the day's spending makes that day negative, and the sum still holds`() {
        val entries = listOf(
            card("c1", ms(2026, 3, 2), 4_000, "EXAMPLE SHOP"),
            card("c2", ms(2026, 3, 5), 300, "EXAMPLE SHOP"),
            entry("r1", ms(2026, 3, 5, 15), 4_000, EventKind.MERCHANT_REFUND, Provider.ABSA, Treatment.REFUND, refundOf = "c1"),
        )
        val all = Insights.compute(Fx.input(Fx.ledger(entries), ms(2026, 3, 6)))
        val s = assertNotNull(all.series)
        assertEquals(Fx.kes(-3_700), s.days[4].total)
        assertEquals(all.purposes.total.total, sum(s.days))
        assertEquals(Fx.kes(300), sum(s.days))
    }

    @Test
    fun `a first week of history has one part month, no last month and no comparison`() {
        val entries = listOf(card("c1", ms(2026, 3, 20), 900, "EXAMPLE SHOP"))
        val s = assertNotNull(Insights.compute(Fx.input(Fx.ledger(entries), ms(2026, 3, 24))).series)
        assertEquals(1, s.months.size)
        assertTrue(s.months.single().partial)
        assertEquals(20, s.months.single().fromDay)
        assertNull(s.previousDays)
        assertNull(s.previousSameDays)
        assertEquals(24, s.days.size)
        assertEquals(Fx.kes(900), sum(s.days))
    }

    @Test
    fun `no history at all gives empty days and one empty month`() {
        val s = assertNotNull(Insights.compute(Fx.input(Fx.ledger(emptyList()), ms(2026, 3, 4))).series)
        assertEquals(4, s.days.size)
        assertTrue(s.days.all { it.lines.isEmpty() })
        assertEquals(1, s.months.size)
        assertTrue(s.trends.isEmpty())
    }

    @Test
    fun `the series looks back at most six months`() {
        val entries = (0 until 12).map { m -> card("c$m", ms(2025, 1 + m, 10), 100L + m, "EXAMPLE SHOP") } +
            card("now", ms(2026, 1, 3), 50, "EXAMPLE SHOP")
        val s = assertNotNull(Insights.compute(Fx.input(Fx.ledger(entries), ms(2026, 1, 5))).series)
        assertEquals(Series.MONTHS, s.months.size)
        assertEquals(YearMonth.of(2025, 8), s.months.first().month)
        assertTrue(s.months.none { it.partial })
        assertNotNull(s.previousDays)
        assertEquals(31, s.previousDays!!.size)
    }
}
