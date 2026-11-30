package codes.godwill.themis.core.insights

import codes.godwill.themis.core.Money
import codes.godwill.themis.core.engine.Figure

/** One group's move: this month so far against the same days of last month and of the three months before. */
data class Mover(
    val dimension: Dimension,
    val group: String,
    val current: Figure,
    val previous: Figure,
    /** The same days of each covered month among the three before this one, added together. */
    val baseline: Figure,
    /** How many of the three months the history covers (0 to 3). The baseline is over these only. */
    val baselineMonths: Int,
    val shareBp: Int,
    val previousShareBp: Int,
    /** Derived: the group's share of the baseline months' spending. Null with no covered month. */
    val baselineShareBp: Int?,
    val basisPrevious: Basis,
    val basisAverage: Basis,
) {
    /** Derived: [current] minus [previous]. */
    val change: Money get() = current.total - previous.total

    /** Derived: [baseline] divided by [baselineMonths], rounded half up. Null with no covered month. */
    val baselineAverage: Money? get() =
        if (baselineMonths == 0) null else Money(roundDiv(baseline.total.minorUnits, baselineMonths.toLong()), baseline.total.currency)

    /** Derived: [current] minus [baselineAverage]. */
    val changeVsAverage: Money? get() = baselineAverage?.let { current.total - it }

    /** Derived: the change in share against last month, in parts per ten thousand. */
    val shareChangeBp: Int get() = shareBp - previousShareBp

    override fun toString(): String = "Mover($dimension, hidden)"
}

/**
 * Q7, what changed. For every named group (uncategorised and unnamed spending is left out: it is
 * not a thing that moved), the [LIMIT] biggest moves in shillings against last month and against
 * the three-month average, each per dimension. Same days throughout (see [InsightContext.sameDays]).
 *
 * A comparison is made only with a window the history fully covers: [vsPrevious] is empty unless
 * [previousCovered], and [vsAverage] is empty unless all three months before are covered
 * ([baselineMonths] is 3). Charges categorised as fees are left out, as in [WhereItGoes]: they are
 * reported once, on the fees figure of [MovingMoneyCost].
 */
data class Changes(
    val total: Figure,
    val previousTotal: Figure,
    val baselineTotal: Figure,
    val baselineMonths: Int,
    /** True when the history reaches back to the start of the same days of last month. */
    val previousCovered: Boolean,
    val vsPrevious: Map<Dimension, List<Mover>>,
    val vsAverage: Map<Dimension, List<Mover>>,
) : HasFigures {
    override fun figures(): List<Figure> = listOf(total, previousTotal, baselineTotal) +
        (vsPrevious.values.flatten() + vsAverage.values.flatten()).flatMap { listOf(it.current, it.previous, it.baseline) }

    override fun toString(): String = "Changes(hidden)"

    companion object {
        const val LIMIT = 5
    }
}

fun changes(ctx: InsightContext): Changes {
    val prevWindow = ctx.sameDays(ctx.month.minusMonths(1))
    val prevCovered = ctx.covers(prevWindow)
    val baseWindows = (1..3L).map { ctx.sameDays(ctx.month.minusMonths(it)) }.filter { ctx.covers(it) }
    val cur = ctx.netSpendingIn(ctx.monthToDate)
    val prev = ctx.netSpendingIn(prevWindow)
    val base = baseWindows.flatMap { ctx.netSpendingIn(it) }
    val total = ctx.figure(cur)
    val previousTotal = ctx.figure(prev)
    val baselineTotal = ctx.figure(base)

    val all = Dimension.values().associateWith { d ->
        val c = ctx.grouped(cur, d)
        val p = ctx.grouped(prev, d)
        val b = ctx.grouped(base, d)
        (c.keys + p.keys + b.keys).filterNotNull().map { g ->
            val cf = ctx.figure(c[g].orEmpty())
            val pf = ctx.figure(p[g].orEmpty())
            val bf = ctx.figure(b[g].orEmpty())
            Mover(
                d, g, cf, pf, bf, baseWindows.size,
                shareBp = bp(cf.total.minorUnits, total.total.minorUnits),
                previousShareBp = bp(pf.total.minorUnits, previousTotal.total.minorUnits),
                baselineShareBp = if (baseWindows.isEmpty()) null else bp(bf.total.minorUnits, baselineTotal.total.minorUnits),
                basisPrevious = ctx.basisComparison(Comparison.SAME_DAYS_PREVIOUS_MONTH, cf.lines.size + pf.lines.size, prevCovered),
                basisAverage = ctx.basisComparison(
                    Comparison.SAME_DAYS_THREE_MONTH_AVERAGE, cf.lines.size + bf.lines.size, baseWindows.size == 3,
                ),
            )
        }
    }
    fun top(list: List<Mover>, by: (Mover) -> Long?) = list.filter { (by(it) ?: 0L) != 0L }
        .sortedWith(compareByDescending<Mover> { Math.abs(by(it)!!) }.thenBy { it.group })
        .take(Changes.LIMIT)
    val averageCovered = baseWindows.size == 3
    return Changes(
        total, previousTotal, baselineTotal, baseWindows.size, prevCovered,
        vsPrevious = all.mapValues { (_, l) -> if (prevCovered) top(l) { it.change.minorUnits } else emptyList() },
        vsAverage = all.mapValues { (_, l) -> if (averageCovered) top(l) { it.changeVsAverage?.minorUnits } else emptyList() },
    )
}
