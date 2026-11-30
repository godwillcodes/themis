package codes.godwill.themis.core.insights

import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.Figure
import codes.godwill.themis.core.engine.FigureLine
import codes.godwill.themis.core.engine.ReviewReason

/** How an account's figures were checked. */
enum class CheckMethod {
    /** Every message prints a running balance and the arithmetic is confirmed (Airtel Money). */
    BALANCE_CHECKED,

    /** The messages print no balance, so a missed or repeated alert cannot be detected from SMS alone (Absa). */
    FROM_ALERTS,
}

data class AccountCheck(
    val account: Provider,
    val method: CheckMethod,
    /** Entries on this account this month so far. */
    val entries: Int,
    /** Balance gaps ending this month on this account, and how many the owner has explained. */
    val gaps: Int,
    val gapsExplained: Int,
) {
    override fun toString(): String = "AccountCheck($account, $method)"
}

/**
 * Q12, how complete is this, this month so far. Gross spending with and without a category (by
 * value, so the share answers "how much of my spending is explained"), the same over the whole
 * history, the unexplained balance change from the engine's totals, how each account was checked,
 * and what is waiting for review (the whole review list: review is not tied to a month).
 */
data class Completeness(
    val categorised: Figure,
    val uncategorised: Figure,
    /** Derived: [categorised] as parts per ten thousand of all gross spending this month. */
    val categorisedShareBp: Int,
    val historyCategorised: Figure,
    val historyUncategorised: Figure,
    val historyCategorisedShareBp: Int,
    /** From the engine's totals: each line is a gap's difference, on the entry the gap ends at. */
    val unexplainedBalanceChange: Figure,
    val accounts: List<AccountCheck>,
    val reviewWaiting: Map<ReviewReason, Int>,
    /** Every entry named by an item waiting for review, in key order. */
    val reviewEntries: List<TransactionKey>,
    val basis: Basis,
) : HasFigures {
    val reviewTotal: Int get() = reviewWaiting.values.sum()

    override fun figures(): List<Figure> =
        listOf(categorised, uncategorised, historyCategorised, historyUncategorised, unexplainedBalanceChange)

    override fun toString(): String = "Completeness(hidden)"

    companion object {
        fun methodOf(account: Provider): CheckMethod =
            if (account == Provider.AIRTEL_MONEY) CheckMethod.BALANCE_CHECKED else CheckMethod.FROM_ALERTS
    }
}

fun completeness(ctx: InsightContext): Completeness {
    val month = ctx.grossIn(ctx.monthToDate)
    val (cat, uncat) = month.partition { ctx.category(it.attributed) != null }
    val (hCat, hUncat) = ctx.spending.partition { ctx.category(it.attributed) != null }
    val unexplained = ctx.monthTotals(ctx.month)[ctx.currency]?.unexplainedBalanceChange?.lines.orEmpty()
        .filter { ctx.byKey.getValue(it.key).occurredAtMs in ctx.monthToDate }
        // The engine lists gaps in its own order; put the lines in time order so the figure does not depend on it.
        .sortedWith(compareBy<FigureLine> { ctx.byKey.getValue(it.key).occurredAtMs }.thenBy { it.key.value }.thenBy { it.amount.minorUnits })
    val monthEntries = ctx.entries.filter { it.occurredAtMs in ctx.monthToDate }
    val gapsThisMonth = ctx.input.ledger.gaps.filter { g -> ctx.byKey[g.before]?.let { it.occurredAtMs in ctx.monthToDate } == true }
    val accounts = (monthEntries.map { it.account } + ctx.entries.map { it.account })
        .filter { it == Provider.AIRTEL_MONEY || it == Provider.ABSA }.toSortedSet().map { a ->
            val gaps = gapsThisMonth.filter { ctx.byKey[it.before]?.account == a }
            AccountCheck(a, Completeness.methodOf(a), monthEntries.count { it.account == a }, gaps.size, gaps.count { it.reasonCode != null })
        }
    val review = ctx.input.ledger.review
    return Completeness(
        categorised = ctx.figure(cat),
        uncategorised = ctx.figure(uncat),
        categorisedShareBp = bp(cat.sumOf { it.amount.minorUnits }, month.sumOf { it.amount.minorUnits }),
        historyCategorised = ctx.figure(hCat),
        historyUncategorised = ctx.figure(hUncat),
        historyCategorisedShareBp = bp(hCat.sumOf { it.amount.minorUnits }, ctx.spending.sumOf { it.amount.minorUnits }),
        unexplainedBalanceChange = ctx.figureOfLines(unexplained),
        accounts = accounts,
        reviewWaiting = review.groupingBy { it.reason }.eachCount().toSortedMap(),
        reviewEntries = review.flatMap { it.entries }.mapNotNull { ctx.byKey[it]?.key }.distinct().sortedBy { it.value },
        basis = ctx.basisSnapshot(month.size),
    )
}
