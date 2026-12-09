package codes.godwill.themis.core.insights

import codes.godwill.themis.core.engine.Figure
import codes.godwill.themis.core.engine.FigureLine
import java.time.LocalDate
import java.time.YearMonth

/**
 * One month of money in and out, for the "money in against money out" chart.
 *
 * [moneyIn] is the engine's money in (income only: transfers between the owner's own accounts,
 * refunds and loans are never in it). [spent] is net spending (every "money out" line, charges
 * included, less refunds), the same as [Purposes.total] for that month; [fees] every fee printed
 * on an entry of the month, as the pace counts them. Transfers between the owner's own accounts are
 * in none of the three. [fromDay] is the first day the history covers when it began during the
 * month (so the month is only partly known), else 1.
 *
 * [moneyOut] is the engine's money out (gross spending, before refunds: the month view's "Money
 * out") and [refunds] the engine's refunds, positive; [spent] is [moneyOut] less [refunds]. The
 * chart draws [moneyOut] and [fees] as what went out, so its bar is the figure the month view shows.
 */
data class MonthFlow(
    val month: YearMonth,
    val moneyIn: Figure,
    val spent: Figure,
    val fees: Figure,
    val fromDay: Int,
    val moneyOut: Figure = spent,
    val refunds: Figure = Figure.of(spent.total.currency, emptyList()),
) {
    /** True when the history began after the month's first day, so the month is only partly known. */
    val partial: Boolean get() = fromDay > 1

    override fun toString(): String = "MonthFlow(hidden)"
}

/** One top-level category's net spending in each month of [Series.months], in the same order. */
data class CategoryTrend(val category: String, val byMonth: List<Figure>) {
    override fun toString(): String = "CategoryTrend(hidden)"
}

/**
 * The series the insights charts are drawn from. Pure arithmetic over the same lines every other
 * insight reads, so each chart adds up to the figure the screen states:
 *
 * - [days]: net spending on each day of this month so far (index 0 is the 1st; one figure per day
 *   up to and including today). Their sum is [Purposes.total]. A day with a refund larger than its
 *   spending is negative.
 * - [previousDays]: the same for every day of last month, given only when the history reaches back
 *   to its start (a part month would draw a line that looks low for want of messages).
 * - [previousSameDays]: net spending over the same days of last month (see
 *   [InsightContext.sameDays]), for "less than this time last month"; null when not covered.
 * - [months]: up to [MONTHS] months, oldest first and this one last, from the month the history
 *   starts in. The last one is [days] again.
 * - [trends]: the top categories by net spending over [months] (at most [TRENDS]), each by month.
 * - [fees]: this month's printed fees (on top of [days]), as the pace counts them.
 */
data class Series(
    val month: YearMonth,
    val asOfDate: LocalDate,
    val days: List<Figure>,
    val previousDays: List<Figure>?,
    val previousSameDays: Figure?,
    val months: List<MonthFlow>,
    val trends: List<CategoryTrend>,
    val fees: Figure,
) : HasFigures {
    override fun figures(): List<Figure> =
        days + previousDays.orEmpty() + listOfNotNull(previousSameDays, fees) +
            months.flatMap { listOf(it.moneyIn, it.spent, it.fees, it.moneyOut, it.refunds) } + trends.flatMap { it.byMonth }

    override fun toString(): String = "Series(hidden)"

    companion object {
        /** How many months the in-and-out chart and the trends look back over, this one included. */
        const val MONTHS = 6

        /** How many categories get a trend of their own. */
        const val TRENDS = 4
    }
}

fun series(ctx: InsightContext): Series {
    val month = ctx.month
    val today = ctx.asOfDate
    val history = ctx.historyStart

    // This month, day by day: one pass over the month's lines.
    val monthLines = ctx.netIn(ctx.monthToDate)
    val byDay = monthLines.groupBy { InsightContext.date(it.atMs).dayOfMonth }
    val days = (1..today.dayOfMonth).map { d -> ctx.figure(byDay[d].orEmpty()) }

    // Last month, day by day, only when the history covers it from its first day.
    val prev = month.minusMonths(1)
    val prevWindow = Window(InsightContext.startMs(prev.atDay(1)), InsightContext.startMs(month.atDay(1)))
    val previousDays = if (ctx.covers(prevWindow)) {
        val prevByDay = ctx.netIn(prevWindow).groupBy { InsightContext.date(it.atMs).dayOfMonth }
        (1..prev.lengthOfMonth()).map { d -> ctx.figure(prevByDay[d].orEmpty()) }
    } else {
        null
    }
    val sameDays = ctx.sameDays(prev)
    val previousSameDays = if (ctx.covers(sameDays)) ctx.figure(ctx.netIn(sameDays)) else null

    // The months the history reaches, at most MONTHS, this one last.
    val first = history?.let { YearMonth.from(it) } ?: month
    val months = (Series.MONTHS - 1 downTo 0).map { month.minusMonths(it.toLong()) }.filter { !it.isBefore(first) }
    val windows = months.map { m ->
        val start = InsightContext.startMs(m.atDay(1))
        val end = if (m == month) ctx.asOfMs + 1 else InsightContext.startMs(m.plusMonths(1).atDay(1))
        Window(start, end)
    }
    val flows = months.mapIndexed { i, m ->
        val w = windows[i]
        val spent = if (m == month) ctx.figure(monthLines) else ctx.figure(ctx.netIn(w))
        val income = ctx.monthTotals(m)[ctx.currency]?.moneyIn?.lines.orEmpty().filter { it.amount.currency == ctx.currency }
        val fromDay = if (history != null && YearMonth.from(history) == m) history.dayOfMonth else 1
        val gross = ctx.figure(ctx.grossIn(w))
        val refunds = ctx.figureOfLines(ctx.refunds.filter { it.atMs in w }.map { FigureLine(it.line.key, -it.line.amount) })
        MonthFlow(m, ctx.figureOfLines(income), spent, ctx.figureOfLines(feeLines(ctx, w)), fromDay, moneyOut = gross, refunds = refunds)
    }

    // The biggest categories over those months, each month by month.
    val perMonth = windows.mapIndexed { i, w ->
        val lines = if (months[i] == month) monthLines else ctx.netIn(w)
        lines.groupBy { ctx.topCategory(it.attributed) }
    }
    val totals = HashMap<String, Long>()
    perMonth.forEach { g ->
        g.forEach { (cat, ls) ->
            if (cat != null) totals[cat] = Math.addExact(totals[cat] ?: 0L, ls.fold(0L) { a, l -> Math.addExact(a, l.amount.minorUnits) })
        }
    }
    val top = totals.entries.filter { it.value > 0 }
        .sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
        .take(Series.TRENDS).map { it.key }
    val trends = top.map { cat -> CategoryTrend(cat, perMonth.map { g -> ctx.figure(g[cat].orEmpty()) }) }

    return Series(
        month = month,
        asOfDate = today,
        days = days,
        previousDays = previousDays,
        previousSameDays = previousSameDays,
        months = flows,
        trends = trends,
        fees = ctx.figureOfLines(feeLines(ctx, ctx.monthToDate)),
    )
}
