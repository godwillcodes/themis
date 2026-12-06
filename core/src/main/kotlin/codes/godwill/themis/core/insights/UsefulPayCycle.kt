package codes.godwill.themis.core.insights

import codes.godwill.themis.core.Money
import codes.godwill.themis.core.engine.Figure
import codes.godwill.themis.core.engine.FigureLine
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** How "this month" is framed: from payday to payday when a pay pattern shows, else the calendar month. */
enum class CycleKind { PAYDAY, CALENDAR_MONTH }

/**
 * The pay rules. Money in (INCOME, in the home currency) is split into streams by account, kind
 * and counterparty (Absa credits print no counterparty, so they share one stream). A payment
 * *repeats* when its stream holds another one [MIN_GAP_DAYS] to [MAX_GAP_DAYS] days away, before
 * or after, within [AMOUNT_SPREAD_PERCENT] percent of it. The yardstick is the largest repeating
 * payment of the last [LARGE_WINDOW_DAYS] days, so a one-off windfall, however big, never hides
 * the salary. A payment is large when it is at least [LARGE_PERCENT] percent of the yardstick and
 * at least [SHARE_PERCENT] percent of all money in over those days, so a small regular gift is
 * never taken for pay when the bulk of the money in comes some other way.
 *
 * Every large payment is tried as the end of a pay chain built backwards: each earlier link is
 * [MIN_GAP_DAYS] to [MAX_GAP_DAYS] days before the one after it and within [AMOUNT_SPREAD_PERCENT]
 * percent of the chain's end. A chain of [MIN_PAYDAYS] or more is a pay pattern. A chain whose end
 * is itself a link of a longer chain is dropped (it is that chain's past). Of the chains still
 * running (today no more than [GRACE_DAYS] past the next expected pay) the one with the largest
 * end payment wins (ties: the later, then the longer, then the lower key). So a smaller one-off
 * credit landing after payday, in the same stream, does not break the pattern.
 *
 * The pay cycle runs from the latest pay date to the next expected one (the latest plus the lower
 * median of the chain's gaps). Once today is more than [GRACE_DAYS] past the expected date the
 * pattern is taken to have broken and the calendar month is used, so a missed or moved salary
 * never stretches a cycle without end.
 *
 * Confidence: LOW with two paydays, MEDIUM with three, HIGH from four.
 */
object PayRules {
    const val LARGE_PERCENT = 50
    const val MIN_GAP_DAYS = 25L
    const val MAX_GAP_DAYS = 35L
    const val AMOUNT_SPREAD_PERCENT = 15
    const val MIN_PAYDAYS = 2
    const val GRACE_DAYS = 5L
    const val LARGE_WINDOW_DAYS = 100L
    const val SHARE_PERCENT = 10
}

/**
 * The current spending cycle. [start] is its first day and [end] the first day of the next one
 * (exclusive), both Nairobi dates. For [CycleKind.PAYDAY], [paydays] lists the pay payments found,
 * oldest first, and [nextPayday] is derived: the latest plus the lower median of the gaps. For the calendar
 * month both are empty or null.
 */
data class PayCycle(
    val kind: CycleKind,
    val start: LocalDate,
    val end: LocalDate,
    /** Each line is one pay payment. Empty for a calendar month. */
    val paydays: Figure,
    /** Derived. Null for a calendar month. */
    val nextPayday: LocalDate?,
    /** The cycle before this one, when its start is known: the pay before the latest, or last month's first day. */
    val previousStart: LocalDate,
    val basis: Basis,
) : HasFigures {
    /** Days in the cycle, start to end. */
    val lengthDays: Int get() = ChronoUnit.DAYS.between(start, end).toInt()

    override fun figures(): List<Figure> = listOf(paydays)

    override fun toString(): String = "PayCycle($kind, paydays=${paydays.lines.size})"
}

fun payCycle(ctx: InsightContext): PayCycle {
    val income = ctx.entries.filter { it.treatment == Treatment.INCOME && it.amount.currency == ctx.currency }
    val streams = income.groupBy { Triple(it.account, it.kind, ctx.merchant(it)) }.values
        .map { it.sortedWith(compareBy<LedgerEntry> { e -> e.occurredAtMs }.thenBy { e -> e.key.value }) }
    val windowStart = ctx.asOfDate.minusDays(PayRules.LARGE_WINDOW_DAYS)
    val recent = income.filter { !InsightContext.date(it.occurredAtMs).isBefore(windowStart) && it.occurredAtMs <= ctx.asOfMs }
    val recentTotal = recent.fold(0L) { a, e -> Math.addExact(a, e.amount.minorUnits) }
    val recentSet = recent.toHashSet()
    val yardstick = streams.flatMap { stream -> stream.filter { e -> e in recentSet && repeats(e, stream) } }
        .maxOfOrNull { it.amount.minorUnits } ?: 0L
    fun large(e: LedgerEntry) = e.amount.minorUnits * 100 >= yardstick * PayRules.LARGE_PERCENT &&
        e.amount.minorUnits * 100 >= recentTotal * PayRules.SHARE_PERCENT
    val chains = if (yardstick <= 0) emptyList() else streams.flatMap { stream -> stream.filter(::large).mapNotNull { chain(stream, it) } }
    // A chain that ends on a link of another chain is that chain's past.
    val links = chains.flatMap { c -> c.dropLast(1).map { it.key } }.toSet()
    val running = chains.filter { it.last().key !in links }.mapNotNull { c ->
        val dates = c.map { InsightContext.date(it.occurredAtMs) }
        val next = dates.last().plusDays(lowerMedian(dates.zipWithNext { a, b -> ChronoUnit.DAYS.between(a, b) }.sorted()))
        if (ctx.asOfDate.isAfter(next.plusDays(PayRules.GRACE_DAYS)) || ctx.asOfDate.isBefore(dates.last())) null else c to next
    }
    val best = running.maxWithOrNull(
        compareBy<Pair<List<LedgerEntry>, LocalDate>> { it.first.last().amount.minorUnits }
            .thenBy { it.first.last().occurredAtMs }
            .thenBy { it.first.size }
            .thenByDescending { it.first.last().key.value },
    )
    if (best != null) {
        val (chain, next) = best
        val dates = chain.map { InsightContext.date(it.occurredAtMs) }
        val latest = dates.last()
        val end = if (ctx.asOfDate.isBefore(next)) next else ctx.asOfDate.plusDays(1)
        val confidence = when {
            chain.size >= 4 -> Confidence.HIGH
            chain.size == 3 -> Confidence.MEDIUM
            else -> Confidence.LOW
        }
        return PayCycle(
            kind = CycleKind.PAYDAY,
            start = latest,
            end = end,
            paydays = ctx.figureOfLines(chain.map { FigureLine(it.key, it.amount) }),
            nextPayday = next,
            previousStart = dates[dates.size - 2],
            basis = Basis(Comparison.REGULAR_INTERVAL, ctx.daysOfHistory, chain.size, confidence),
        )
    }
    return PayCycle(
        kind = CycleKind.CALENDAR_MONTH,
        start = ctx.month.atDay(1),
        end = ctx.month.plusMonths(1).atDay(1),
        paydays = Figure.of(ctx.currency, emptyList()),
        nextPayday = null,
        previousStart = ctx.month.minusMonths(1).atDay(1),
        basis = ctx.basisSnapshot(0),
    )
}

private fun fits(a: LedgerEntry, b: LedgerEntry, anchor: Long): Boolean =
    Math.abs(ChronoUnit.DAYS.between(InsightContext.date(a.occurredAtMs), InsightContext.date(b.occurredAtMs))) in PayRules.MIN_GAP_DAYS..PayRules.MAX_GAP_DAYS &&
        Math.abs(b.amount.minorUnits - anchor) * 100 <= anchor * PayRules.AMOUNT_SPREAD_PERCENT

/** Whether [e] has a like payment a pay gap away in its [stream], before or after. */
private fun repeats(e: LedgerEntry, stream: List<LedgerEntry>): Boolean =
    stream.any { it !== e && fits(e, it, e.amount.minorUnits) }

/** The pay chain of [stream] ending at [end], oldest first, or null when shorter than the minimum. [stream] is sorted. */
private fun chain(stream: List<LedgerEntry>, end: LedgerEntry): List<LedgerEntry>? {
    val anchor = end.amount.minorUnits
    val out = mutableListOf(end)
    var current = end
    while (true) {
        val c = current
        // The latest earlier payment that fits: right gap and close in amount to the chain's end.
        val previous = stream.lastOrNull { p -> p.occurredAtMs < c.occurredAtMs && fits(c, p, anchor) } ?: break
        out += previous
        current = previous
    }
    return out.reversed().takeIf { it.size >= PayRules.MIN_PAYDAYS }
}

/** The pace rules: a pace is projected only from [MIN_DAYS] days into the cycle, so the first days' noise is not stretched over the month. */
object PaceRules {
    const val MIN_DAYS = 7
}

/**
 * Money out in the current cycle so far, and where it is heading at this pace.
 *
 * [spent] is net spending in the cycle so far, charges included (every "money out" line, plus
 * refunds as negative lines, as the month screen counts them). [fees] is every fee printed on an
 * entry in the cycle, except on an unsettled hold. [projected] is derived: their sum spread over the
 * days so far and carried to the cycle's length, rounded half up; it is null before
 * [PaceRules.MIN_DAYS] days. [previous] and [previousFees] are the same days of the cycle before,
 * given only when the history reaches back to its start.
 */
data class Pace(
    val cycle: PayCycle,
    val window: Window,
    /** Days of the cycle so far, today counted. */
    val daysElapsed: Int,
    val spent: Figure,
    val fees: Figure,
    /** Derived: spent plus fees. */
    val outSoFar: Money,
    /** Derived. Null before [PaceRules.MIN_DAYS] days. */
    val projected: Money?,
    val previous: Figure?,
    val previousFees: Figure?,
    /** Derived: [previous] plus [previousFees]. Null when the cycle before is not covered. */
    val previousOut: Money?,
    val basis: Basis,
) : HasFigures {
    /** The lines behind [outSoFar]: spending and fees together, so the headline opens to exactly what makes it. */
    val out: Figure get() = Figure.of(spent.total.currency, spent.lines + fees.lines)

    override fun figures(): List<Figure> = listOfNotNull(spent, fees, previous, previousFees)

    override fun toString(): String = "Pace(${cycle.kind}, days=$daysElapsed)"
}

fun pace(ctx: InsightContext, cycle: PayCycle): Pace {
    val window = Window(InsightContext.startMs(cycle.start), ctx.asOfMs + 1)
    val days = (ChronoUnit.DAYS.between(cycle.start, ctx.asOfDate) + 1).toInt().coerceAtLeast(1)
    val spent = ctx.figure(ctx.netIn(window))
    val fees = ctx.figureOfLines(feeLines(ctx, window))
    val out = spent.total + fees.total
    val projected = if (days < PaceRules.MIN_DAYS) null else {
        val length = maxOf(cycle.lengthDays, days).toLong()
        Money(roundDiv(Math.multiplyExact(out.minorUnits, length), days.toLong()), ctx.currency)
    }
    val prevStart = InsightContext.startMs(cycle.previousStart)
    val prevEndCap = InsightContext.startMs(cycle.start)
    val prevWindow = Window(prevStart, minOf(prevStart + (window.untilMs - window.fromMs), prevEndCap))
    val covered = ctx.covers(prevWindow)
    val previous = if (covered) ctx.figure(ctx.netIn(prevWindow)) else null
    val previousFees = if (covered) ctx.figureOfLines(feeLines(ctx, prevWindow)) else null
    return Pace(
        cycle = cycle,
        window = window,
        daysElapsed = days,
        spent = spent,
        fees = fees,
        outSoFar = out,
        projected = projected,
        previous = previous,
        previousFees = previousFees,
        previousOut = if (previous != null && previousFees != null) previous.total + previousFees.total else null,
        basis = if (covered) ctx.basisComparison(Comparison.OWN_HISTORY, spent.lines.size, true) else ctx.basisSnapshot(spent.lines.size),
    )
}

/** Every fee printed on an entry in [w], in the home currency, except on an unsettled hold. */
internal fun feeLines(ctx: InsightContext, w: Window): List<FigureLine> = ctx.entries
    .filter { it.occurredAtMs in w && it.treatment != Treatment.UNSETTLED_HOLD }
    .mapNotNull { e -> e.fee?.takeIf { it.minorUnits > 0 && it.currency == ctx.currency }?.let { FigureLine(e.key, it) } }

/**
 * Days with nothing spent: whole Nairobi days of the current cycle before today, from the later of
 * the cycle's start and the history's start, on which no spending line (any currency) fell. Today
 * is never counted, because the day is not over. [streak] is how many of those run back from
 * yesterday without a break.
 */
data class QuietDays(
    val days: Int,
    val streak: Int,
    val daysCounted: Int,
    /** The quiet days themselves, so a day strip can show them. Their count is [days]. */
    val dates: List<LocalDate> = emptyList(),
    /** The first day counted, or null when none was. Days of the cycle before it are unknown, not spent. */
    val firstDay: LocalDate? = null,
) {
    override fun toString(): String = "QuietDays(hidden)"
}

fun quietDays(ctx: InsightContext, cycle: PayCycle): QuietDays {
    // With no history at all, nothing is known about any day.
    val history = ctx.historyStart ?: return QuietDays(0, 0, 0)
    val first = maxOf(cycle.start, history)
    val yesterday = ctx.asOfDate.minusDays(1)
    if (yesterday.isBefore(first)) return QuietDays(0, 0, 0, firstDay = first)
    val spendDays = ctx.spendingAllCurrencies.map { InsightContext.date(it.atMs) }.toSet()
    var d = first
    val quiet = mutableListOf<LocalDate>()
    var counted = 0
    while (!d.isAfter(yesterday)) {
        counted++
        if (d !in spendDays) quiet += d
        d = d.plusDays(1)
    }
    var streak = 0
    d = yesterday
    while (!d.isBefore(first) && d !in spendDays) { streak++; d = d.minusDays(1) }
    return QuietDays(quiet.size, streak, counted, quiet, first)
}
