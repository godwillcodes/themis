package codes.godwill.themis.core.insights

import codes.godwill.themis.core.engine.Figure
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** How often a recurring charge comes. Each has a period and an allowed spread, in days. */
enum class Cadence(val periodDays: Int, val toleranceDays: Int) {
    WEEKLY(7, 2),
    MONTHLY(30, 5),
    ;

    fun fits(days: Long): Boolean = days in (periodDays - toleranceDays).toLong()..(periodDays + toleranceDays).toLong()
}

/** Where a recurring charge stands now. */
enum class RecurringStatus {
    /** Still coming as before. */
    ACTIVE,

    /** First seen recently, and the history is long enough that an earlier charge would have been seen. */
    NEW,

    /** The latest charge differs from the one before by at least [RecurringRules.PRICE_CHANGE_PERCENT] percent. */
    CHANGED_PRICE,

    /** The next charge is overdue by more than the cadence allows. */
    STOPPED,
}

/**
 * The recurring-charge rules.
 *
 * For each merchant or person, the payments within [AMOUNT_SPREAD_PERCENT] percent of their
 * lower-median amount are the candidate series. The series is recurring when it has at least
 * [MIN_WEEKLY] (weekly) or [MIN_MONTHLY] (monthly) payments, the lower median of the gaps between
 * their Nairobi dates fits a cadence, and every gap fits that cadence.
 *
 * A price change larger than the spread takes later payments out of the candidate series, so
 * before anything is called stopped, the payments to the same counterparty after the series are
 * checked: those that carry on the cadence from the series' last date (each gap fitting it,
 * payments that come too early skipped, each within [AMOUNT_SPREAD_PERCENT] percent of the first
 * of them) continue the series at a new price. The latest of them is then the latest payment, and
 * the payment before is the series' last, at the old price, so the status is CHANGED_PRICE for as
 * long as the old price is the series (once the new price is the larger part of the payments, the
 * series is the new price and the change is behind it).
 *
 * Status, first match wins: STOPPED when the days since the latest payment exceed period plus
 * tolerance; CHANGED_PRICE when the latest amount differs from the one before by
 * [PRICE_CHANGE_PERCENT] percent or more; NEW
 * when the first payment came at least period plus tolerance after the history began (so an
 * earlier one would have been seen) and in this calendar month or the one before; else ACTIVE.
 *
 * Confidence: HIGH from [HIGH_OCCURRENCES] payments with at least
 * [ConfidenceRules.COMPARISON_MEDIUM_DAYS] days of history; MEDIUM from [MEDIUM_OCCURRENCES]
 * payments; LOW otherwise (a monthly charge seen twice).
 */
object RecurringRules {
    const val AMOUNT_SPREAD_PERCENT = 25
    const val MIN_WEEKLY = 3
    const val MIN_MONTHLY = 2
    const val PRICE_CHANGE_PERCENT = 5
    const val MEDIUM_OCCURRENCES = 3
    const val HIGH_OCCURRENCES = 4
}

data class RecurringCharge(
    val merchant: String,
    val isPerson: Boolean,
    val cadence: Cadence,
    val occurrences: Figure,
    /** The lower median payment. One line. */
    val typical: Figure,
    /** The latest payment. One line. */
    val latest: Figure,
    /** The payment before the latest. One line. */
    val previous: Figure,
    val status: RecurringStatus,
    val lastDate: LocalDate,
    /** Derived: the latest date plus the median gap. */
    val nextExpected: LocalDate,
    val basis: Basis,
) {
    override fun toString(): String = "RecurringCharge($cadence, $status, hidden)"
}

/** Q6, what repeats. Over gross spending in the whole history, biggest typical amount first. */
data class Recurring(val charges: List<RecurringCharge>) : HasFigures {
    override fun figures(): List<Figure> = charges.flatMap { listOf(it.occurrences, it.typical, it.latest, it.previous) }

    override fun toString(): String = "Recurring(charges=${charges.size})"
}

fun recurring(ctx: InsightContext): Recurring {
    val charges = ctx.spending.filter { ctx.merchant(it.attributed) != null }
        .groupBy { ctx.merchant(it.attributed)!! }
        .mapNotNull { (merchant, all) -> detect(ctx, merchant, all) }
        .sortedWith(compareByDescending<RecurringCharge> { it.typical.total.minorUnits }.thenBy { it.merchant })
    return Recurring(charges)
}

private fun detect(ctx: InsightContext, merchant: String, all: List<SpendLine>): RecurringCharge? {
    if (all.size < RecurringRules.MIN_MONTHLY) return null
    val median = lowerMedian(all.map { it.amount.minorUnits }.sorted())
    val series = all.filter { Math.abs(it.amount.minorUnits - median) * 100 <= median * RecurringRules.AMOUNT_SPREAD_PERCENT }
    if (series.size < RecurringRules.MIN_MONTHLY) return null
    val dates = series.map { InsightContext.date(it.atMs) }
    val gaps = dates.zipWithNext { a, b -> ChronoUnit.DAYS.between(a, b) }
    val medianGap = lowerMedian(gaps.sorted())
    val cadence = Cadence.values().firstOrNull { it.fits(medianGap) } ?: return null
    val min = if (cadence == Cadence.WEEKLY) RecurringRules.MIN_WEEKLY else RecurringRules.MIN_MONTHLY
    if (series.size < min || !gaps.all { cadence.fits(it) }) return null

    val continued = continuation(all.filter { it.atMs > series.last().atMs }, dates.last(), cadence)
    val chain = series + continued
    val latest = chain.last()
    // After a price change the payment before the latest is the last one at the old price.
    val previous = if (continued.isEmpty()) series[series.size - 2] else series.last()
    val last = InsightContext.date(latest.atMs)
    val daysSince = ChronoUnit.DAYS.between(last, ctx.asOfDate)
    val reach = (cadence.periodDays + cadence.toleranceDays).toLong()
    val p = previous.amount.minorUnits
    val status = when {
        daysSince > reach -> RecurringStatus.STOPPED
        Math.abs(latest.amount.minorUnits - p) * 100 >= p * RecurringRules.PRICE_CHANGE_PERCENT -> RecurringStatus.CHANGED_PRICE
        ctx.historyStart != null &&
            ChronoUnit.DAYS.between(ctx.historyStart, dates.first()) >= reach &&
            !YearMonth.from(dates.first()).isBefore(ctx.month.minusMonths(1)) ->
            RecurringStatus.NEW
        else -> RecurringStatus.ACTIVE
    }
    val confidence = when {
        chain.size >= RecurringRules.HIGH_OCCURRENCES && ctx.daysOfHistory >= ConfidenceRules.COMPARISON_MEDIUM_DAYS -> Confidence.HIGH
        chain.size >= RecurringRules.MEDIUM_OCCURRENCES -> Confidence.MEDIUM
        else -> Confidence.LOW
    }
    val byAmount = series.sortedWith(compareBy<SpendLine> { it.amount.minorUnits }.thenBy { it.entry.key.value })
    return RecurringCharge(
        merchant = merchant,
        isPerson = ctx.person(latest.attributed),
        cadence = cadence,
        occurrences = ctx.figure(chain),
        typical = ctx.figure(listOf(lowerMedian(byAmount))),
        latest = ctx.figure(listOf(latest)),
        previous = ctx.figure(listOf(previous)),
        status = status,
        lastDate = last,
        nextExpected = last.plusDays(medianGap),
        basis = Basis(Comparison.REGULAR_INTERVAL, ctx.daysOfHistory, chain.size, confidence),
    )
}

/**
 * The payments among [later] (in time order) that carry on [cadence] from [from]: each one's gap
 * from the one before fits the cadence, a payment that comes too early is skipped, and the chain
 * ends at the first gap too long. Each is within [RecurringRules.AMOUNT_SPREAD_PERCENT] percent of
 * the first, so the continuation is one series at one new price.
 */
private fun continuation(later: List<SpendLine>, from: LocalDate, cadence: Cadence): List<SpendLine> {
    val out = ArrayList<SpendLine>()
    var cur = from
    for (l in later) {
        val d = InsightContext.date(l.atMs)
        val gap = ChronoUnit.DAYS.between(cur, d)
        if (gap < cadence.periodDays - cadence.toleranceDays) continue
        if (!cadence.fits(gap)) break
        val first = out.firstOrNull()?.amount?.minorUnits
        if (first != null && Math.abs(l.amount.minorUnits - first) * 100 > first * RecurringRules.AMOUNT_SPREAD_PERCENT) continue
        out += l
        cur = d
    }
    return out
}
