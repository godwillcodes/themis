package codes.godwill.themis.core.insights

import codes.godwill.themis.core.engine.Figure

/** Which way spending moved between the two halves of the history. */
enum class Trend { UP, DOWN, FLAT, NOT_ENOUGH_DATA }

/**
 * The trend rule. The history (first entry to now) is cut into two halves of equal length. With
 * at least [MIN_PER_HALF] entries in each half, the later half's total is UP when it exceeds the
 * earlier half's by more than [UP_PERCENT] percent of it, DOWN when below [DOWN_PERCENT] percent
 * of it, and FLAT in between. Fewer entries: NOT_ENOUGH_DATA. No regression is fitted, so a
 * handful of points cannot produce a confident slope.
 */
object TrendRules {
    const val MIN_PER_HALF = 3
    const val UP_PERCENT = 125
    const val DOWN_PERCENT = 80

    fun of(earlierCount: Int, earlier: Long, laterCount: Int, later: Long): Trend = when {
        earlierCount < MIN_PER_HALF || laterCount < MIN_PER_HALF -> Trend.NOT_ENOUGH_DATA
        later * 100 > earlier * UP_PERCENT -> Trend.UP
        later * 100 < earlier * DOWN_PERCENT -> Trend.DOWN
        else -> Trend.FLAT
    }
}

/** How the owner spends with one merchant, person or category. */
data class Habit(
    val dimension: Dimension,
    val group: String,
    /** Every payment in the history. */
    val all: Figure,
    val thisMonth: Figure,
    /**
     * Derived: payments per week over the group's own span, from its first payment's Nairobi date
     * to its last, both counted, and never less than one week (so five rides in five days is five
     * a week, not five over the whole history).
     */
    val perWeek: Double,
    /** The typical payment: the lower median, so it is a payment that happened. One line. */
    val typical: Figure,
    /** The largest payment. One line. */
    val largest: Figure,
    val earlierHalf: Figure,
    val laterHalf: Figure,
    val trend: Trend,
    val basis: Basis,
) {
    val count: Int get() = all.lines.size

    override fun toString(): String = "Habit($dimension, trend=$trend, hidden)"
}

/** Q2, habits: for every merchant, person and category, over gross spending in the whole history. Biggest first. */
data class Habits(val byDimension: Map<Dimension, List<Habit>>) : HasFigures {
    override fun figures(): List<Figure> =
        byDimension.values.flatten().flatMap { listOf(it.all, it.thisMonth, it.typical, it.largest, it.earlierHalf, it.laterHalf) }

    override fun toString(): String = "Habits(hidden)"
}

fun habits(ctx: InsightContext): Habits {
    val lines = ctx.spending
    val mid = ctx.historyStartMs + (ctx.asOfMs + 1 - ctx.historyStartMs) / 2
    val byDimension = Dimension.values().associateWith { d ->
        ctx.grouped(lines, d).entries.mapNotNull { (g, ls) ->
            if (g == null) return@mapNotNull null
            val byAmount = ls.sortedWith(compareBy<SpendLine> { it.amount.minorUnits }.thenBy { it.entry.key.value })
            val earlier = ls.filter { it.atMs < mid }
            val later = ls.filter { it.atMs >= mid }
            val ef = ctx.figure(earlier)
            val lf = ctx.figure(later)
            Habit(
                d, g, ctx.figure(ls), ctx.figure(ls.filter { it.atMs in ctx.monthToDate }),
                perWeek = ls.size / spanWeeks(ls),
                typical = ctx.figure(listOf(lowerMedian(byAmount))),
                largest = ctx.figure(listOf(byAmount.last())),
                earlierHalf = ef, laterHalf = lf,
                trend = TrendRules.of(earlier.size, ef.total.minorUnits, later.size, lf.total.minorUnits),
                basis = ctx.basisPattern(Comparison.HALVES_OF_HISTORY, ls.size),
            )
        }.sortedWith(compareBy(GROUP_ORDER) { it.group to it.all.total.minorUnits })
    }
    return Habits(byDimension)
}

/** Weeks from the first line's Nairobi date to the last's, both counted, at least one. */
private fun spanWeeks(ls: List<SpendLine>): Double {
    val days = java.time.temporal.ChronoUnit.DAYS.between(InsightContext.date(ls.first().atMs), InsightContext.date(ls.last().atMs)) + 1
    return maxOf(days, 7L) / 7.0
}
