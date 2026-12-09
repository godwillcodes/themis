package codes.godwill.themis.ui.model

import androidx.compose.runtime.Immutable
import java.time.DayOfWeek
import java.time.YearMonth

/*
 * The insights charts, as plain data. Every amount is the core's, in minor units; every bar, cell
 * and point that can be opened carries the ID of an [EntryFigureUi] whose entries add up to it.
 * Each chart also states the total it is drawn from, and InsightChartsTest checks that its parts
 * add up to that total, so a chart can never disagree with the sentence above it.
 */

/** Which way this month compares with the same days of last month, for the sentence at the top. */
enum class HeadlineTone {
    /** Spent less than the same days of last month (by [InsightHeadlineUi.SAME_BAND_PERCENT] or more). */
    LESS,

    /** Spent more than the same days of last month (by [InsightHeadlineUi.SAME_BAND_PERCENT] or more). */
    MORE,

    /** Within a whisker of last month. */
    SAME,

    /** Nothing to compare with yet (the history does not reach back), but something was spent. */
    NO_COMPARISON,

    /** Nothing spent at all this month (so far). */
    NOTHING,

    /** More came back (refunds) than went out: the month's spending is below zero. No percentage. */
    REFUNDED,
}

/**
 * The one sentence at the top, worked out in code: how this month's spending so far compares with
 * the same days of last month. [percent] is the size of the change, rounded half up; null unless
 * [tone] is LESS or MORE and last month had spending to compare with. [leader] is the category that
 * took the most this month, by name, for the wink.
 */
@Immutable
data class InsightHeadlineUi(
    val tone: HeadlineTone,
    val percent: Int?,
    val spent: UiMoney,
    val previous: UiMoney?,
    val daysOfHistory: Int,
    val leader: String?,
) {
    override fun toString(): String = "InsightHeadlineUi($tone)"

    companion object {
        /** A change smaller than this many percent reads as "about the same". */
        const val SAME_BAND_PERCENT = 3

        /**
         * The tone and percentage for [spent] against [previous] (null: not comparable). Integer
         * arithmetic: the percentage is |spent - previous| x 100 / previous, rounded half up.
         */
        fun compare(spent: Long, previous: Long?): Pair<HeadlineTone, Int?> {
            // Below zero is its own story: a percentage "less" than last month would pass 100%.
            if (spent < 0L) return HeadlineTone.REFUNDED to null
            if (spent == 0L) return HeadlineTone.NOTHING to null
            if (previous == null) return HeadlineTone.NO_COMPARISON to null
            if (previous <= 0L) return (if (spent > 0) HeadlineTone.MORE else HeadlineTone.SAME) to null
            val diff = Math.subtractExact(spent, previous)
            val pct = ((Math.abs(diff).toBigInteger() * 200.toBigInteger() + previous.toBigInteger()) / (previous.toBigInteger() * 2.toBigInteger())).toLong()
                .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            return when {
                pct < SAME_BAND_PERCENT -> HeadlineTone.SAME to pct
                diff < 0 -> HeadlineTone.LESS to pct
                else -> HeadlineTone.MORE to pct
            }
        }
    }
}

/** A bar, a cell or a point that can be opened: its label as the owner reads it, the amount, and its figure. */
@Immutable
data class ChartItemUi(
    val label: String,
    val amount: UiMoney,
    /** Opens the entries behind [amount]; null when there are none. */
    val figureId: String?,
    val count: Int = 0,
) {
    override fun toString(): String = "ChartItemUi(hidden)"
}

/**
 * "How much, how fast": this month's spending day by day, as a running total, against last month's.
 * [days] is one item per day so far (index 0 is the 1st), each that day's net spending; the line is
 * their running total, so its last point is [spent]. [previous] is last month's running total, one
 * value per day of last month, when the history covers all of it.
 */
@Immutable
data class PaceChartUi(
    val month: YearMonth,
    val daysInMonth: Int,
    val days: List<ChartItemUi>,
    val previousMonth: YearMonth,
    val previous: List<Long>?,
    val spent: UiMoney,
) {
    /** The running total, day by day, in minor units. */
    val running: List<Long> get() = days.runningFold(0L) { a, d -> Math.addExact(a, d.amount.minor) }.drop(1)

    /**
     * Last month's running total for the days this month has: a longer month's last days fall
     * off the axis, so they set neither the scale nor the end label.
     */
    val previousDrawn: List<Long>? get() = previous?.take(daysInMonth)

    override fun toString(): String = "PaceChartUi($month)"
}

/** One category, payee or group in a ranked bar chart. [id] is a category ID for its glyph and colour. */
@Immutable
data class RankedBarUi(
    val item: ChartItemUi,
    val shareBp: Int,
    val id: String? = null,
    /** "Everything else": the rest rolled into one bar so the bars add up to the total. */
    val rest: Int = 0,
    /** Spending with no category or no name. */
    val unnamed: Boolean = false,
) {
    override fun toString(): String = "RankedBarUi(hidden)"
}

/** Ranked bars that add up to [total]: the biggest first, the rest rolled into one last bar. */
@Immutable
data class RankedChartUi(val bars: List<RankedBarUi>, val total: UiMoney) {
    override fun toString(): String = "RankedChartUi(${bars.size})"
}

/** One group's change against the same days of last month, for the "what moved" bars. */
@Immutable
data class MoverUi(
    val label: String,
    val id: String?,
    val current: UiMoney,
    val previous: UiMoney,
    /** Opens this month's and last month's entries, each under its own total. */
    val figureId: String?,
) {
    /** Derived: [current] minus [previous]. */
    val change: UiMoney get() = UiMoney(Math.subtractExact(current.minor, previous.minor), current.currency)

    override fun toString(): String = "MoverUi(hidden)"
}

/**
 * The month as a calendar: one cell per day, Monday first. [cells] holds every day of the month;
 * the first [known] are the days so far, and any after them are still to come and hold nothing. [levels] is each day's shade, 0 to
 * [HeatScale.LEVELS] (see [HeatScale]).
 */
@Immutable
data class CalendarUi(
    val month: YearMonth,
    val known: Int,
    val cells: List<ChartItemUi>,
    val levels: List<Int>,
    val total: UiMoney,
) {
    /** Blank cells before the 1st, so it falls under its weekday (Monday is 0). */
    val lead: Int get() = month.atDay(1).dayOfWeek.value - DayOfWeek.MONDAY.value

    override fun toString(): String = "CalendarUi($month)"
}

/**
 * One month of money in and out. [spent] is the month view's "Money out" (spending before refunds)
 * and [fees] its "Fees": together they are what went out. [refunds] is what came back; [net], what
 * was left, is money in plus refunds less what went out. Transfers between the owner's own accounts
 * are in none of them. [partial] marks a month the history only partly covers.
 */
@Immutable
data class MonthFlowUi(
    val month: YearMonth,
    val moneyIn: ChartItemUi,
    val spent: ChartItemUi,
    val fees: ChartItemUi,
    val partial: Boolean,
    val current: Boolean,
    /** [spent] and [fees] as one figure: its amount is [out], and it opens the entries behind both. */
    val outAll: ChartItemUi? = null,
    /** Refunds in the month, positive. */
    val refunds: ChartItemUi = ChartItemUi("", UiMoney(0, spent.amount.currency), null),
) {
    val out: UiMoney get() = UiMoney(Math.addExact(spent.amount.minor, fees.amount.minor), spent.amount.currency)
    val net: UiMoney get() = UiMoney(Math.subtractExact(Math.addExact(moneyIn.amount.minor, refunds.amount.minor), out.minor))

    override fun toString(): String = "MonthFlowUi($month)"
}

/**
 * One category's spending month by month, for the small multiples. [months] lines up with
 * [InsightChartsUi.flows]. [average] is the mean of the whole months before this one (a month the
 * history only partly covers is left out), rounded half up; null when there is none.
 */
@Immutable
data class TrendUi(val label: String, val id: String, val months: List<ChartItemUi>, val average: UiMoney?) {
    override fun toString(): String = "TrendUi(hidden)"
}

/**
 * Every chart on the insights screen. [spent] is the month's net spending (after refunds,
 * transfers between the owner's own accounts left out); [fees] the printed fees on top.
 */
@Immutable
data class InsightChartsUi(
    val month: YearMonth,
    val headline: InsightHeadlineUi,
    val spent: ChartItemUi,
    val fees: ChartItemUi,
    val pace: PaceChartUi,
    val categories: RankedChartUi?,
    val movers: List<MoverUi>,
    val weekdays: List<ChartItemUi>,
    val calendar: CalendarUi,
    /** Every hour of the day over the whole history (index 0 is midnight); empty when nothing has an exact time. */
    val hours: List<ChartItemUi>,
    val payees: RankedChartUi?,
    val flows: List<MonthFlowUi>,
    val trends: List<TrendUi>,
    /** This month's money in by who paid it, transfers between own accounts left out; adds up to money in. */
    val incomes: RankedChartUi? = null,
) {
    override fun toString(): String = "InsightChartsUi($month)"
}

/**
 * How a calendar day is shaded. A single big day (rent, school fees) would wash every other day out
 * on a straight scale, so the shades follow the days' own spread: each positive day's shade is its
 * rank among the positive days, cut into [LEVELS] bands, so the biggest day is always the darkest
 * and equal days share a shade. The exact amount is always in the tooltip and the table, so no
 * figure is lost to the shading. A day with nothing (or a net refund) is 0.
 */
object HeatScale {
    const val LEVELS = 4

    fun levels(amounts: List<Long>): List<Int> {
        val positive = amounts.filter { it > 0 }.sorted()
        if (positive.isEmpty()) return amounts.map { 0 }
        val n = positive.size.toLong()
        return amounts.map { a ->
            if (a <= 0) return@map 0
            // How many positive days are this big or smaller, as LEVELS bands, rounded up.
            val atMost = upperBound(positive, a).toLong()
            ((atMost * LEVELS + n - 1) / n).toInt().coerceIn(1, LEVELS)
        }
    }

    private fun upperBound(sorted: List<Long>, value: Long): Int {
        var lo = 0
        var hi = sorted.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (sorted[mid] <= value) lo = mid + 1 else hi = mid
        }
        return lo
    }
}
