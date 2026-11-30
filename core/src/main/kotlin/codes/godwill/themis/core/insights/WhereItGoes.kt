package codes.godwill.themis.core.insights

import codes.godwill.themis.core.Money
import codes.godwill.themis.core.engine.Figure
import java.time.YearMonth

/** The ways spending is grouped. */
enum class Dimension {
    /** The part of the category ID before the dot: "transport" of "transport.ride_hailing". */
    TOP_CATEGORY,

    /** The whole category ID. */
    LEAF_CATEGORY,

    /** The merchant identity, for entries that are not payments to a person. */
    MERCHANT,

    /** The person's identity, for payments to a person. */
    PERSON,
}

/** Which group of [dimension] an entry falls in; null for "none" (uncategorised, unnamed). */
internal fun InsightContext.groupOf(dimension: Dimension, line: SpendLine): String? = when (dimension) {
    Dimension.TOP_CATEGORY -> topCategory(line.attributed)
    Dimension.LEAF_CATEGORY -> category(line.attributed)
    Dimension.MERCHANT, Dimension.PERSON -> merchant(line.attributed)
}

/** Whether an entry belongs in [dimension] at all: merchants and people split spending between them. */
internal fun InsightContext.inDimension(dimension: Dimension, line: SpendLine): Boolean = when (dimension) {
    Dimension.MERCHANT -> !person(line.attributed)
    Dimension.PERSON -> person(line.attributed)
    else -> true
}

/** Lines grouped by [dimension], groups in first-seen order of the (time-ordered) lines. */
internal fun InsightContext.grouped(lines: List<SpendLine>, dimension: Dimension): Map<String?, List<SpendLine>> {
    val out = LinkedHashMap<String?, MutableList<SpendLine>>()
    for (l in lines) if (inDimension(dimension, l)) out.getOrPut(groupOf(dimension, l)) { ArrayList() }.add(l)
    return out
}

/** Biggest first; ties by name, with "none" last. Deterministic. */
internal val GROUP_ORDER: Comparator<Pair<String?, Long>> =
    compareByDescending<Pair<String?, Long>> { it.second }.thenBy(nullsLast()) { it.first }

/** One group's spending this month so far and over the same days of last month. */
data class GroupSpending(
    val dimension: Dimension,
    /** Category ID, top-level category, or merchant or person identity. Null: uncategorised or unnamed. */
    val group: String?,
    val current: Figure,
    val previous: Figure,
    /** [current] as parts per ten thousand of the month's spending so far. */
    val shareBp: Int,
    /** [previous] as parts per ten thousand of last month's spending over the same days. */
    val previousShareBp: Int,
    val basis: Basis,
) {
    /** Derived: [current] minus [previous]. */
    val change: Money get() = current.total - previous.total

    override fun toString(): String = "GroupSpending($dimension, hidden)"
}

/**
 * Q1, where does it go. Net spending (gross spending less refunds, each refund in the group of the
 * debit it undoes) this month so far, by top category, category, merchant and person, each with
 * its share of the month and the change from the same days of last month. Shares of the merchant
 * and person groups are of the whole month, so merchants and people together make up the month.
 *
 * Charges categorised as fees (a charge alert is itself a fee) are not spending on a purpose and
 * are left out of [total], the groups and their shares: they are reported once, on the fees figure
 * of [MovingMoneyCost], and listed here in [feeCharges] so that [total] plus [feeCharges] is the
 * month's net spending, the same lines the fees figure carries.
 */
data class WhereItGoes(
    val month: YearMonth,
    val currency: String,
    val total: Figure,
    val previousTotal: Figure,
    val groups: Map<Dimension, List<GroupSpending>>,
    /** For the comparison with the same days of last month. */
    val basis: Basis,
    /** For a plain share of this month, with nothing compared ([ConfidenceRules] snapshot family). */
    val snapshotBasis: Basis,
    /** This month's charges categorised as fees: left out of [total], carried on [MovingMoneyCost.charges]. */
    val feeCharges: Figure,
) : HasFigures {
    override fun figures(): List<Figure> =
        listOf(total, previousTotal, feeCharges) + groups.values.flatten().flatMap { listOf(it.current, it.previous) }

    override fun toString(): String = "WhereItGoes(hidden)"
}

fun whereItGoes(ctx: InsightContext): WhereItGoes {
    val previousWindow = ctx.sameDays(ctx.month.minusMonths(1))
    val covered = ctx.covers(previousWindow)
    val cur = ctx.netSpendingIn(ctx.monthToDate)
    val prev = ctx.netSpendingIn(previousWindow)
    val total = ctx.figure(cur)
    val previousTotal = ctx.figure(prev)
    val groups = Dimension.values().associateWith { d ->
        val c = ctx.grouped(cur, d)
        val p = ctx.grouped(prev, d)
        (c.keys + p.keys).map { g ->
            val cf = ctx.figure(c[g].orEmpty())
            val pf = ctx.figure(p[g].orEmpty())
            GroupSpending(
                d, g, cf, pf,
                shareBp = bp(cf.total.minorUnits, total.total.minorUnits),
                previousShareBp = bp(pf.total.minorUnits, previousTotal.total.minorUnits),
                basis = ctx.basisComparison(Comparison.SAME_DAYS_PREVIOUS_MONTH, cf.lines.size + pf.lines.size, covered),
            )
        }.sortedWith(compareBy(GROUP_ORDER) { it.group to it.current.total.minorUnits })
    }
    return WhereItGoes(
        ctx.month, ctx.currency, total, previousTotal, groups,
        ctx.basisComparison(Comparison.SAME_DAYS_PREVIOUS_MONTH, cur.size + prev.size, covered),
        ctx.basisSnapshot(cur.size),
        ctx.figure(ctx.feeChargesIn(ctx.monthToDate)),
    )
}
