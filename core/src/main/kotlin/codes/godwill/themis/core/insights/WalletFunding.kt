package codes.godwill.themis.core.insights

import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.Figure
import codes.godwill.themis.core.engine.FigureLine
import codes.godwill.themis.core.engine.LedgerEntry

/** One top-up of the wallet, and how many whole days it took for that much to leave the wallet again. */
data class TopUp(val key: TransactionKey, val fromAbsa: Boolean, val lastedDays: Long?) {
    override fun toString(): String = "TopUp(fromAbsa=$fromAbsa, ranOut=${lastedDays != null})"
}

/**
 * Q5, wallet funding. A top-up is an Airtel Money entry that is the money-in side of a transfer
 * between the owner's own accounts. [fromAbsa] are those whose other side is an Absa entry;
 * [fromOtherOwn] arrived from the owner's own identity with no Absa side in the ledger.
 *
 * How long a top-up lasts: the whole days from the top-up until the money that left the wallet
 * after it (amounts and fees of every outgoing Airtel Money entry, in time order) adds up to the
 * top-up's amount. A top-up whose amount has not yet left by now has no figure and is counted in
 * [stillLasting]. [medianDaysBetween] is the lower median of the whole days between consecutive top-ups.
 *
 * [medianDaysLasted] counts every top-up: one that ran out at its whole days, one still lasting at
 * the whole days it has lasted so far, which is a lower bound. Leaving the still-lasting ones out
 * would understate how long a top-up lasts (the longest-lasting are the ones not yet run out), and
 * a lower bound for some values gives a lower bound for the median, so with any still lasting the
 * figure is "at least" ([medianDaysLastedIsAtLeast]).
 *
 * [typical] is over the whole history; [typicalThisMonth] is over this month's top-ups, for
 * anything said about this month.
 */
data class WalletFunding(
    val all: Figure,
    val fromAbsa: Figure,
    val fromOtherOwn: Figure,
    val thisMonth: Figure,
    /** Derived: top-ups per week over the whole history. */
    val perWeek: Double,
    /** The lower median top-up over the whole history. One line; empty with no top-ups. */
    val typical: Figure,
    /** The lower median of this month's top-ups. One line; empty with none this month. */
    val typicalThisMonth: Figure,
    val topUps: List<TopUp>,
    /**
     * Derived: the lower median over every top-up of the whole days it lasted, a still-lasting one
     * counted at the days so far. Null with no top-ups.
     */
    val medianDaysLasted: Long?,
    /** True when some top-up is still lasting, so [medianDaysLasted] is a lower bound. */
    val medianDaysLastedIsAtLeast: Boolean,
    val stillLasting: Int,
    val medianDaysBetween: Long?,
    val basis: Basis,
) : HasFigures {
    override fun figures(): List<Figure> = listOf(all, fromAbsa, fromOtherOwn, thisMonth, typical, typicalThisMonth)

    override fun toString(): String = "WalletFunding(topUps=${topUps.size}, stillLasting=$stillLasting)"
}

fun walletFunding(ctx: InsightContext): WalletFunding {
    val c = ctx.currency
    val topUps = ctx.input.ledger.transfers.mapNotNull { t ->
        val into = t.into?.let { ctx.byKey[it] } ?: return@mapNotNull null
        if (into.account != Provider.AIRTEL_MONEY || into.amount.currency != c || into.occurredAtMs > ctx.asOfMs) return@mapNotNull null
        into to (t.out?.let { ctx.byKey[it] }?.account == Provider.ABSA)
    }.distinctBy { it.first.key }.sortedWith(compareBy<Pair<LedgerEntry, Boolean>> { it.first.occurredAtMs }.thenBy { it.first.key.value })

    // Everything that left the wallet, in time order, with running totals.
    val outflows = ctx.entries.filter { it.account == Provider.AIRTEL_MONEY && it.kind !in INFLOW_KINDS && it.amount.currency == c }
    val prefix = LongArray(outflows.size + 1)
    for (i in outflows.indices) {
        val fee = outflows[i].fee?.takeIf { it.currency == c }?.minorUnits ?: 0L
        prefix[i + 1] = prefix[i] + outflows[i].amount.minorUnits + fee
    }
    fun firstIndexAfter(ms: Long): Int {
        var lo = 0
        var hi = outflows.size
        while (lo < hi) {
            val m = (lo + hi) / 2
            if (outflows[m].occurredAtMs > ms) hi = m else lo = m + 1
        }
        return lo
    }
    fun lasted(e: LedgerEntry): Long? {
        val start = firstIndexAfter(e.occurredAtMs)
        val target = prefix[start] + e.amount.minorUnits
        var lo = start + 1
        var hi = outflows.size + 1
        while (lo < hi) {
            val m = (lo + hi) / 2
            if (prefix[m] >= target) hi = m else lo = m + 1
        }
        if (lo > outflows.size) return null
        return (outflows[lo - 1].occurredAtMs - e.occurredAtMs) / DAY_MS
    }

    val list = topUps.map { (e, absa) -> TopUp(e.key, absa, lasted(e)) }
    val lastedSorted = list.zip(topUps).map { (t, p) -> t.lastedDays ?: ((ctx.asOfMs - p.first.occurredAtMs) / DAY_MS) }.sorted()
    val between = topUps.zipWithNext { a, b ->
        java.time.temporal.ChronoUnit.DAYS.between(InsightContext.date(a.first.occurredAtMs), InsightContext.date(b.first.occurredAtMs))
    }.sorted()
    fun fig(es: List<LedgerEntry>) = Figure.of(c, es.map { FigureLine(it.key, it.amount) })
    val entries = topUps.map { it.first }
    fun typicalOf(es: List<LedgerEntry>) = es.sortedWith(compareBy<LedgerEntry> { it.amount.minorUnits }.thenBy { it.key.value })
        .let { if (it.isEmpty()) emptyList() else listOf(lowerMedian(it)) }
    val thisMonth = entries.filter { it.occurredAtMs in ctx.monthToDate }
    return WalletFunding(
        all = fig(entries),
        fromAbsa = fig(topUps.filter { it.second }.map { it.first }),
        fromOtherOwn = fig(topUps.filter { !it.second }.map { it.first }),
        thisMonth = fig(thisMonth),
        perWeek = entries.size / (maxOf(ctx.daysOfHistory, 1) / 7.0),
        typical = fig(typicalOf(entries)),
        typicalThisMonth = fig(typicalOf(thisMonth)),
        topUps = list,
        medianDaysLasted = if (lastedSorted.isEmpty()) null else lowerMedian(lastedSorted),
        medianDaysLastedIsAtLeast = list.any { it.lastedDays == null },
        stillLasting = list.count { it.lastedDays == null },
        medianDaysBetween = if (between.isEmpty()) null else lowerMedian(between),
        basis = ctx.basisPattern(Comparison.OWN_HISTORY, entries.size),
    )
}
