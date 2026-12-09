package codes.godwill.themis.ui.model

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.ui.components.charts.ChartScale
import codes.godwill.themis.ui.format.CompactMoney
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.preview.SampleData
import codes.godwill.themis.ui.preview.SampleStory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.YearMonth

/**
 * The insights charts as the screen gets them, built from made-up ledgers through the real core and
 * mappers. Every chart sums to the figure it states, transfers between the owner's accounts are in
 * none of them, and odd months (one entry, one day, more refunded than spent, a huge outlier) still
 * add up.
 */
class InsightChartsTest {
    private fun charts(l: Ledger, now: Long = SampleStory.nowMs): InsightChartsUi =
        SampleStory.ui(l, now).charts ?: throw AssertionError("no charts")

    /** Every chart against the hero figure, and each against its own stated total. */
    private fun assertAddsUp(c: InsightChartsUi) {
        val spent = c.spent.amount.minor
        assertEquals("headline", spent, c.headline.spent.minor)
        c.categories?.let { r ->
            assertEquals("categories total", spent, r.total.minor)
            assertEquals("category bars", r.total.minor, r.bars.sumOf { it.item.amount.minor })
            assertTrue("shares within 100%", r.bars.all { it.shareBp in -1_000_000..1_000_000 })
        }
        c.payees?.let { r -> assertEquals("payee bars", r.total.minor, r.bars.sumOf { it.item.amount.minor }) }
        assertEquals("pace ends at the total", spent, c.pace.running.lastOrNull() ?: 0L)
        assertEquals("calendar cells", spent, c.calendar.cells.sumOf { it.amount.minor })
        assertEquals("calendar total", spent, c.calendar.total.minor)
        assertEquals("calendar has every day", c.month.lengthOfMonth(), c.calendar.cells.size)
        assertEquals("weekdays", spent, c.weekdays.sumOf { it.amount.minor })
        assertEquals(7, c.weekdays.size)
        // This month's out is gross (home's money out); less what came back, it is the month's spending after refunds.
        c.flows.lastOrNull()?.let { assertEquals("this month's out less refunds", spent, it.spent.amount.minor - it.refunds.amount.minor) }
        c.flows.forEach { f -> assertEquals(f.moneyIn.amount.minor + f.refunds.amount.minor - f.spent.amount.minor - f.fees.amount.minor, f.net.minor) }
        c.trends.forEach { t ->
            val bar = c.categories?.bars?.firstOrNull { it.id == t.id } ?: return@forEach
            assertEquals("trend's latest month is the bar", bar.item.amount.minor, t.months.last().amount.minor)
        }
        c.movers.forEach { m -> assertEquals(m.current.minor - m.previous.minor, m.change.minor) }
    }

    @Test fun theStoryAddsUp() {
        val c = SampleStory.insights.charts!!
        assertAddsUp(c)
        assertEquals(YearMonth.of(2026, 12), c.month)
        assertEquals(6, c.flows.size)
        assertTrue(c.trends.isNotEmpty())
        assertNotNull(c.categories)
        assertNotNull(c.pace.previous)
    }

    @Test fun aFirstWeekAddsUpAndComparesWithNothing() {
        val c = SampleStory.thin.charts!!
        assertAddsUp(c)
        assertNull("no earlier month to draw", c.pace.previous)
        assertEquals(HeadlineTone.NO_COMPARISON, c.headline.tone)
        assertEquals(1, c.flows.size)
        assertTrue(c.flows.single().partial)
        assertTrue(c.movers.isEmpty())
        // One month of trend each; the screen shows trends from the third month.
        assertTrue(c.trends.all { it.months.size == 1 && it.average == null })
    }

    @Test fun transfersBetweenOwnAccountsAreInNoChart() {
        // Each month moves KSh 20,000 from Absa to Airtel Money on the 26th. November's money in is
        // the salary and the client payment only.
        val nov = SampleStory.insights.charts!!.flows.single { it.month == YearMonth.of(2026, 11) }
        assertEquals((184_000L + 45_000L) * 100, nov.moneyIn.amount.minor)
        // December has no salary yet, only a client, a nameless credit and a friend: the transfer pair is not counted.
        val dec = SampleStory.insights.charts!!.flows.last()
        assertEquals((60_000L + 12_000L + 3_500L) * 100, dec.moneyIn.amount.minor)
        val named = SampleStory.insights.charts!!.payees!!.bars.map { it.item.label }
        assertFalse(named.any { it.contains("Absa", true) || it.contains("Airtel", true) })
    }

    // Where the money came from.

    @Test fun incomeByPayerAddsUpToMoneyInWithTheUnnamedAsItsOwnBarAndNoTransfer() {
        val c = SampleStory.insights.charts!!
        assertNotNull(c.incomes)
        val incomes = c.incomes!!
        val dec = c.flows.last()
        assertEquals("sums to money in", dec.moneyIn.amount.minor, incomes.total.minor)
        assertEquals("bars add up", incomes.total.minor, incomes.bars.sumOf { it.item.amount.minor })
        assertEquals(listOf("Sunrise Solar Ltd", "Mary Example", InsightChartsMapper.UNNAMED_PAYER), incomes.bars.map { it.item.label })
        assertEquals(listOf(false, false, true), incomes.bars.map { it.unnamed })
        // Ranked: biggest first among the named; the unnamed bar after the named ones.
        assertEquals(6_000_000L, incomes.bars.first().item.amount.minor)
        assertTrue("every bar opens its entries", incomes.bars.all { it.item.figureId != null })
        // No transfer is a payer: November's bars are ACME and SUNRISE only.
        val nov = SampleStory.ui(SampleStory.ledger, SampleData.ms(2026, 11, 30, 23, 0)).charts!!.incomes!!
        assertEquals(listOf("Acme Limited", "Sunrise Solar Ltd"), nov.bars.map { it.item.label })
        assertEquals((184_000L + 45_000L) * 100, nov.total.minor)
    }

    @Test fun manyPayersRollIntoOneBarAndStillAddUp() {
        val incomes = (1..9).map { i ->
            SampleData.entry(n++, Provider.ABSA, EventKind.ACCOUNT_CREDIT, Treatment.INCOME, 1_000L * i, SampleData.ms(2026, 12, i, 9, 0), name = "PAYER $i LTD")
        }
        val move = SampleData.entry(n++, Provider.AIRTEL_MONEY, EventKind.RECEIPT, Treatment.TRANSFER, 50_000, SampleData.ms(2026, 12, 2, 9, 0), name = "ABSA BANK KENYA")
        val c = charts(ledger(*(incomes + move + spend(3, 100)).toTypedArray()))
        val r = c.incomes!!
        assertEquals(45_000L * 100, r.total.minor)
        assertEquals(r.total.minor, r.bars.sumOf { it.item.amount.minor })
        assertEquals(InsightChartsMapper.TOP + 1, r.bars.size)
        assertEquals(3, r.bars.last().rest)
        assertFalse(r.bars.any { it.item.label.contains("Absa", true) })
    }

    @Test fun noIncomeMeansNoIncomeChart() {
        assertNull(charts(ledger(spend(4, 500))).incomes)
    }

    // Odd months.

    private var n = 900
    private fun spend(d: Int, shillings: Long, name: String = "NAIVAS", h: Int = 12, mo: Int = 12) =
        SampleData.entry(n++, Provider.ABSA, EventKind.CARD_DEBIT, Treatment.SPENDING, shillings, SampleData.ms(2026, mo, d, h, 0), name = name)

    private fun ledger(vararg e: LedgerEntry) = Ledger(e.sortedBy { it.occurredAtMs }, emptyList(), emptyList(), emptyList(), emptyList())

    @Test fun oneEntry() {
        val c = charts(ledger(spend(4, 500)))
        assertAddsUp(c)
        assertEquals(50_000L, c.spent.amount.minor)
        assertEquals(HeatScale.LEVELS, c.calendar.levels[3])
        assertEquals(1, c.calendar.levels.count { it > 0 })
    }

    @Test fun everythingOnOneDay() {
        val c = charts(ledger(spend(6, 300, h = 8), spend(6, 1_200, "UBER", 9), spend(6, 50, "JAVA HOUSE", 22), spend(6, 9_000, "JANE EXAMPLE", 23)))
        assertAddsUp(c)
        assertEquals(1, c.weekdays.count { it.amount.minor != 0L })
        assertEquals(listOf(HeatScale.LEVELS), c.calendar.levels.filter { it > 0 })
    }

    @Test fun moreRefundedThanSpentGivesANegativeMonthThatStillAddsUp() {
        val bought = spend(20, 5_000, "EXAMPLE SHOP", mo = 11)
        val refund = SampleData.entry(n++, Provider.ABSA, EventKind.MERCHANT_REFUND, Treatment.REFUND, 5_000, SampleData.ms(2026, 12, 3, 10, 0), name = "EXAMPLE SHOP", refundOf = bought.key)
        val c = charts(ledger(bought, refund, spend(5, 1_000)))
        assertAddsUp(c)
        assertTrue("spent is below zero", c.spent.amount.minor < 0)
        // The refund day is level 0, never a dark "big spending" day.
        assertEquals(0, c.calendar.levels[2])
        // A scale for it reaches below zero.
        val scale = ChartScale.of(0L, c.pace.running.min())
        assertTrue(scale.min <= c.pace.running.min())
    }

    @Test fun eachMonthOfMoneyInAndOutShowsHomesMoneyOutFeesAndRefunds() {
        // November: KSh 5,000 bought and KSh 2,000 of it refunded in the same month; December: spending only.
        val bought = spend(20, 5_000, "EXAMPLE SHOP", mo = 11)
        val refund = SampleData.entry(n++, Provider.ABSA, EventKind.MERCHANT_REFUND, Treatment.REFUND, 2_000, SampleData.ms(2026, 11, 25, 10, 0), name = "EXAMPLE SHOP", refundOf = bought.key)
        val l = ledger(bought, refund, spend(5, 1_000))
        val c = charts(l)
        assertAddsUp(c)
        for (f in c.flows) {
            val home = LedgerUiMapper.overview(l, f.month, SampleStory.nowMs).summary
            assertEquals("out in ${f.month} is home's money out", home.total(Figure.MONEY_OUT).minor, f.spent.amount.minor)
            assertEquals("fees in ${f.month} are home's fees", home.total(Figure.FEES).minor, f.fees.amount.minor)
            assertEquals("refunds in ${f.month} are home's refunds", home.total(Figure.REFUNDS).minor, f.refunds.amount.minor)
        }
        val nov = c.flows.single { it.month == YearMonth.of(2026, 11) }
        assertEquals(500_000L, nov.spent.amount.minor)
        assertEquals(200_000L, nov.refunds.amount.minor)
        assertEquals("left counts the refund back", -300_000L, nov.net.minor)
    }

    @Test fun aHugeOutlierStaysHugeAndTheRestStillShowOnTheCalendar() {
        val days = (1..9).map { spend(it, 100) } + spend(5, 5_000_000, "JANE EXAMPLE")
        val c = charts(ledger(*days.toTypedArray()))
        assertAddsUp(c)
        // Linear scale: the axis reaches past the outlier, so its bar is the full height.
        val scale = ChartScale.of(c.weekdays.maxOf { it.amount.minor })
        assertTrue(scale.max >= 5_000_100L * 100)
        // Ranked shading: the outlier day is the darkest, but the ordinary days are not washed out to nothing.
        assertEquals(HeatScale.LEVELS, c.calendar.levels[4])
        assertTrue(c.calendar.levels.take(9).filterIndexed { i, _ -> i != 4 }.all { it >= 1 })
    }

    @Test fun nothingAtAllIsZeroEverywhere() {
        // An empty history still gets charts, all at zero, so the screen shows its empty state.
        val c = SampleStory.ui(ledger()).charts!!
        assertAddsUp(c)
        assertEquals(0L, c.spent.amount.minor)
        assertEquals(HeadlineTone.NOTHING, c.headline.tone)
        assertNull(c.categories)
        assertNull(c.payees)
        assertTrue(c.flows.all { it.moneyIn.amount.minor == 0L && it.out.minor == 0L })
        assertTrue(c.calendar.levels.all { it == 0 })
    }

    // Values, not only sums: each would stay green against a chart that adds up but says the wrong thing.

    @Test fun aWednesdayLandsOnWednesday() {
        // 2 December 2026 is a Wednesday; Monday is index 0.
        val c = charts(ledger(spend(2, 700)))
        assertEquals(70_000L, c.weekdays[2].amount.minor)
        assertEquals(listOf(0L, 0L, 70_000L, 0L, 0L, 0L, 0L), c.weekdays.map { it.amount.minor })
    }

    @Test fun theCalendarStartsUnderTheRightWeekday() {
        // 1 December 2026 is a Tuesday: one blank (Monday) before it.
        assertEquals(1, charts(ledger(spend(2, 700))).calendar.lead)
        assertEquals(6, CalendarUi(YearMonth.of(2026, 11), 0, emptyList(), emptyList(), UiMoney(0)).lead)
    }

    @Test fun theHeadlineComparesTheSameDaysNotTheWholeOfLastMonth() {
        // On the 10th, last month's big spend on the 28th is not yet "this time last month".
        val now = SampleData.ms(2026, 12, 10, 12, 0)
        val c = charts(ledger(spend(30, 100, mo = 10), spend(2, 1_000, mo = 11), spend(28, 50_000, mo = 11), spend(3, 1_000)), now)
        assertEquals(100_000L, c.headline.previous?.minor)
        assertEquals(HeadlineTone.SAME, c.headline.tone)
    }

    @Test fun lastMonthsLineStartsOnItsFirstDay() {
        val now = SampleData.ms(2026, 12, 10, 12, 0)
        val c = charts(ledger(spend(30, 100, mo = 10), spend(1, 700, mo = 11), spend(3, 1_000)), now)
        val previous = c.pace.previous!!
        assertEquals(30, previous.size)
        assertEquals(70_000L, previous[0])
        assertEquals(70_000L, previous.last())
    }

    @Test fun aLongerLastMonthIsClippedToThisMonthsDays() {
        val pace = PaceChartUi(YearMonth.of(2027, 2), 28, emptyList(), YearMonth.of(2027, 1), (1L..31L).map { it * 100 }, UiMoney(0))
        assertEquals(28, pace.previousDrawn!!.size)
        assertEquals(2_800L, pace.previousDrawn!!.last())
    }

    @Test fun theBiggestCategoriesAndTrendsComeFirst() {
        val c = SampleStory.insights.charts!!
        val named = c.categories!!.bars.filter { it.rest == 0 && !it.unnamed }.map { it.item.amount.minor }
        assertEquals(named.sortedDescending(), named)
        assertEquals("Home", c.categories!!.bars.first().item.label)
        val totals = c.trends.map { t -> t.months.sumOf { it.amount.minor } }
        assertEquals(totals.sortedDescending(), totals)
        assertTrue(c.trends.size > 1)
    }

    @Test fun withMoreThanSixCategoriesTheSmallestRollUp() {
        // Seven categories of different sizes: the six biggest get bars, the smallest is "everything else".
        val c = charts(ledger(
            spend(2, 7_000, "JANE EXAMPLE"), spend(2, 6_000, "NAIVAS"), spend(3, 5_000, "UBER"), spend(3, 4_000, "KPLC PREPAID"),
            spend(4, 3_000, "EXAMPLE PHARMACY"), spend(4, 2_000, "EXAMPLE BAR"), spend(5, 1_000, "NETFLIX"),
        ))
        assertAddsUp(c)
        val bars = c.categories!!.bars
        assertEquals(listOf(700_000L, 600_000L, 500_000L, 400_000L, 300_000L, 200_000L, 100_000L), bars.map { it.item.amount.minor })
        assertEquals(1, bars.last().rest)
        assertEquals(6, bars.count { it.rest == 0 && !it.unnamed })
    }

    @Test fun aTrendsUsualMonthLeavesOutThePartMonthAndRoundsHalfUp() {
        val now = SampleData.ms(2026, 12, 10, 12, 0)
        fun minor(mo: Int, d: Int, m: Long) = SampleData.entry(n++, Provider.ABSA, EventKind.CARD_DEBIT, Treatment.SPENDING, 0, SampleData.ms(2026, mo, d, 12, 0), name = "NAIVAS", minor = m)
        val c = charts(ledger(minor(9, 15, 999_900), minor(10, 10, 1_000_001), minor(11, 10, 1_000_000), minor(12, 3, 10_000)), now)
        val t = c.trends.single()
        // September is only partly covered (history starts on the 15th) and December is running.
        assertEquals(1_000_001L, t.average?.minor)
    }

    @Test fun noMoversWhenLastMonthIsNotFullyKnown() {
        val now = SampleData.ms(2026, 12, 10, 12, 0)
        val c = charts(ledger(spend(20, 500, mo = 11), spend(3, 800)), now)
        assertTrue(c.movers.isEmpty())
    }

    @Test fun moneyInIsInShillingsOnly() {
        val usd = SampleData.entry(n++, Provider.ABSA, EventKind.ACCOUNT_CREDIT, Treatment.INCOME, 0, SampleData.ms(2026, 11, 5, 9, 0), name = "ACME LIMITED", currency = "USD", minor = 10_000)
        val kes = SampleData.entry(n++, Provider.ABSA, EventKind.ACCOUNT_CREDIT, Treatment.INCOME, 50_000, SampleData.ms(2026, 11, 25, 9, 0), name = "ACME LIMITED")
        val c = charts(ledger(spend(30, 100, mo = 10), usd, kes, spend(3, 800)))
        assertEquals(5_000_000L, c.flows.single { it.month == YearMonth.of(2026, 11) }.moneyIn.amount.minor)
    }

    @Test fun whatWentOutOpensEntriesThatAddUpToIt() {
        val ui = SampleStory.insights
        ui.charts!!.flows.forEach { f ->
            val out = f.outAll!!
            assertEquals(f.out.minor, out.amount.minor)
            if (f.out.minor != 0L) assertEquals(f.out.minor, ui.figures[out.figureId!!]!!.total.minor)
        }
    }

    // The pieces.

    @Test fun heatLevels() {
        assertEquals(listOf(0, 0, 0), HeatScale.levels(listOf(0, -5, 0)))
        assertEquals(listOf(4), HeatScale.levels(listOf(7)))
        assertEquals(listOf(4, 4, 0), HeatScale.levels(listOf(9, 9, 0)))
        assertEquals(listOf(1, 2, 3, 4), HeatScale.levels(listOf(1, 2, 3, 4)))
        // Two equal days share a level; the outlier takes the top one alone.
        assertEquals(listOf(4, 3, 3, 0), HeatScale.levels(listOf(1_000_000, 10, 10, -3)))
    }

    @Test fun headlineComparison() {
        assertEquals(HeadlineTone.NO_COMPARISON to null, InsightHeadlineUi.compare(1_000, null))
        // Spending against a month with none: more, with no percentage to claim.
        assertEquals(HeadlineTone.MORE to null, InsightHeadlineUi.compare(1_000, 0))
        assertEquals(HeadlineTone.NOTHING to null, InsightHeadlineUi.compare(0, null))
        assertEquals(HeadlineTone.SAME to 2, InsightHeadlineUi.compare(10_249, 10_000))
        assertEquals(HeadlineTone.MORE to 3, InsightHeadlineUi.compare(10_250, 10_000))
        assertEquals(HeadlineTone.MORE to 4, InsightHeadlineUi.compare(10_350, 10_000))
        assertEquals(HeadlineTone.LESS to 50, InsightHeadlineUi.compare(5_000, 10_000))
        assertEquals(HeadlineTone.MORE to 1_000, InsightHeadlineUi.compare(110_000, 10_000))
        // More refunded than spent: no "150% less".
        assertEquals(HeadlineTone.REFUNDED to null, InsightHeadlineUi.compare(-50_000, 100_000))
        assertEquals(HeadlineTone.REFUNDED to null, InsightHeadlineUi.compare(-100, null))
        assertEquals(HeadlineTone.NOTHING to null, InsightHeadlineUi.compare(0, 100_000))
    }

    @Test fun compactMoney() {
        val m = MoneyFormat.MINUS
        assertEquals("0", CompactMoney.number(0))
        assertEquals("850", CompactMoney.number(85_000))
        assertEquals("1K", CompactMoney.number(99_999))
        assertEquals("12.4K", CompactMoney.number(1_240_000))
        assertEquals("184K", CompactMoney.number(18_400_000))
        assertEquals("1M", CompactMoney.number(99_999_900))
        assertEquals("1.2M", CompactMoney.number(120_000_000))
        assertEquals("${m}2K", CompactMoney.number(-200_000))
        assertEquals("0", CompactMoney.number(-10))
        // Rounded once, from the exact amount.
        assertEquals("1K", CompactMoney.number(104_950))
        assertEquals("99.9K", CompactMoney.number(9_994_950))
        assertEquals("184K", CompactMoney.number(18_445_000))
        assertEquals("185K", CompactMoney.number(18_450_000))
        CompactMoney.number(Long.MIN_VALUE)
        CompactMoney.number(Long.MAX_VALUE)
    }

    @Test fun chartScale() {
        val s = ChartScale.of(8_720_000)
        assertEquals(0L, s.min)
        assertTrue(s.max >= 8_720_000)
        assertEquals(listOf(0L, 5_000_000L, 10_000_000L), s.ticks)
        val neg = ChartScale.of(30_000_000, -5_000_000)
        assertTrue(neg.min <= -5_000_000 && 0L in neg.ticks)
        assertEquals(ChartScale(0L, 10_000L, 10_000L), ChartScale.of(0))
        // Every step is a whole shilling.
        listOf(1L, 99L, 2_400L, 77_777L, 123_456_789L).forEach { assertEquals(0L, ChartScale.niceStep(it) % 100) }
    }

    @Test fun tapsFindTheMarkUnderTheFinger() {
        val hit = codes.godwill.themis.ui.components.charts.ChartHit
        // 24 hours across 1,000 px: 945 px is in bar 22 (916.7 to 958.3).
        assertEquals(22, hit.slot(945f, 0f, 1_000f, 24))
        assertEquals(23, hit.slot(999f, 0f, 1_000f, 24))
        assertNull(hit.slot(-1f, 0f, 1_000f, 24))
        assertNull(hit.slot(10f, 40f, 960f, 6))
        // The calendar: a tap on the weekday header is no day.
        assertNull(hit.day(115f, 5f, 100f, 10f, 50f, lead = 1, known = 9))
        assertEquals(0, hit.day(115f, 55f, 100f, 10f, 50f, lead = 1, known = 9))
        assertNull(hit.day(5f, 55f, 100f, 10f, 50f, lead = 1, known = 9))
        assertNull(hit.day(115f + 110f * 2, 55f + 110f, 100f, 10f, 50f, lead = 1, known = 9))
    }

    @Test fun hourLabelsAreTheSameInEveryLocale() {
        val before = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-EG"))
            val c = charts(ledger(spend(2, 700, h = 9)))
            assertEquals("09:00", c.hours[9].label)
        } finally {
            java.util.Locale.setDefault(before)
        }
    }
}
