package codes.godwill.themis.core.daily

import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.engine.totalsBetween
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime

/**
 * The daily spending update's figures, worked out in code (a language model never adds them up).
 * Every figure is "money out" as the month's totals count it ([totalsBetween]: spending plus
 * pending card holds), in [DailyUpdate.CURRENCY] only, so a transfer between the owner's own
 * accounts, a loan movement or a refund is never spending. Pure: "now" is passed in.
 */
data class DailyUpdate(
    val date: LocalDate,
    /** Money out today, midnight to now, Nairobi time. */
    val spent: Money,
    /**
     * The usual day: the median of the daily money out over the last [USUAL_DAYS] whole days
     * before today, days with nothing spent included. Only whole days the ledger covers count (from
     * the day after its first entry: the first day is usually only partly covered), and with fewer
     * than [MIN_USUAL_DAYS] of them there is no usual day.
     */
    val usual: Money?,
    /** The biggest single item of money out today, or null when nothing went out. */
    val biggest: Biggest?,
    /** Money out from the first of this month to now. */
    val monthSoFar: Money,
    /**
     * Money out last month from its first day to the same point (the same day of the month and
     * time, or the month's last day when last month was shorter). Null unless the ledger reaches
     * back to within [LAST_MONTH_SLACK_DAYS] days of last month's first day: a ledger that begins
     * halfway through last month would undercount it, and the comparison would be wrong.
     */
    val lastMonthSoFar: Money?,
    /**
     * Money went out today in another currency (a card charged in dollars, say). Those are not in
     * [spent], so the update must not say nothing was spent.
     */
    val otherCurrencyToday: Boolean = false,
) {
    /** Today against the usual day, in words a notification can use. Null without a usual day. */
    val versusUsual: Versus?
        get() = usual?.let { compare(spent, it) }

    /** This month so far against last month at the same point. Null without last month. */
    val versusLastMonth: Versus?
        get() = lastMonthSoFar?.let { compare(monthSoFar, it) }

    override fun toString(): String = "DailyUpdate($date, hidden)"

    /** One item: its entry and amount, and who it went to as printed (null when nobody is named). */
    data class Biggest(val key: TransactionKey, val amount: Money, val name: String?) {
        override fun toString(): String = "Biggest(hidden)"
    }

    /** How one figure compares with another: [difference] is always positive (or zero for [Kind.ABOUT_THE_SAME]). */
    data class Versus(val kind: Kind, val difference: Money) {
        enum class Kind { MORE, LESS, ABOUT_THE_SAME }
    }

    companion object {
        const val CURRENCY = "KES"
        const val USUAL_DAYS = 28
        const val MIN_USUAL_DAYS = 7

        /**
         * Within this many percent either way (of the figure compared with) reads as "about the
         * same": a few shillings either side of the usual day is not news.
         */
        const val SAME_PERCENT = 10L

        /** A ledger whose first entry is this many days into last month still compares with it (a quiet first few days). */
        const val LAST_MONTH_SLACK_DAYS = 3L

        fun compare(value: Money, reference: Money): Versus {
            val diff = value.minorUnits - reference.minorUnits
            val magnitude = Math.abs(diff)
            return when {
                magnitude * 100 <= reference.minorUnits * SAME_PERCENT -> Versus(Versus.Kind.ABOUT_THE_SAME, Money(magnitude, value.currency))
                diff > 0 -> Versus(Versus.Kind.MORE, Money(magnitude, value.currency))
                else -> Versus(Versus.Kind.LESS, Money(magnitude, value.currency))
            }
        }
    }
}

/** The day's figures as of [nowMs]. See [DailyUpdate]. */
fun dailyUpdate(ledger: Ledger, nowMs: Long): DailyUpdate {
    val now = Instant.ofEpochMilli(nowMs).atZone(NAIROBI)
    val today = now.toLocalDate()
    val startOfToday = start(today)
    val until = nowMs + 1
    val currency = DailyUpdate.CURRENCY

    fun out(from: Long, to: Long): Money = totalsBetween(ledger, from, to)[currency]?.moneyOut?.total ?: Money(0, currency)

    val todayTotals = totalsBetween(ledger, startOfToday, until)
    val todayLines = todayTotals[currency]?.moneyOut?.lines.orEmpty()
    val otherCurrency = todayTotals.any { (c, t) -> c != currency && t.moneyOut.total.minorUnits > 0 }
    val spent = todayLines.fold(Money(0, currency)) { a, l -> a + l.amount }
    val byKey = ledger.entries.associateBy { it.key }
    val biggest = todayLines.maxWithOrNull(compareBy<codes.godwill.themis.core.engine.FigureLine> { it.amount.minorUnits }.thenByDescending { it.key.value })
        ?.let { line -> DailyUpdate.Biggest(line.key, line.amount, byKey[line.key]?.counterpartyName?.trim()?.takeIf { it.isNotEmpty() }) }

    // The usual day: whole days before today that the ledger covers, at most the last 28.
    val firstDay = ledger.entries.minOfOrNull { it.occurredAtMs }?.let { first ->
        val day = Instant.ofEpochMilli(first).atZone(NAIROBI).toLocalDate()
        if (first == start(day)) day else day.plusDays(1)
    }
    val usual = firstDay?.let { first ->
        val days = (1..DailyUpdate.USUAL_DAYS).map { today.minusDays(it.toLong()) }.filter { !it.isBefore(first) }
        if (days.size < DailyUpdate.MIN_USUAL_DAYS) null else median(days.map { d -> out(start(d), start(d.plusDays(1))).minorUnits }, currency)
    }

    val monthStart = start(today.withDayOfMonth(1))
    val monthSoFar = out(monthStart, until)
    val lastStart = start(today.withDayOfMonth(1).minusMonths(1))
    val reachesBack = ledger.entries.any { counts(it) && it.occurredAtMs < start(today.withDayOfMonth(1).minusMonths(1).plusDays(DailyUpdate.LAST_MONTH_SLACK_DAYS)) }
    val lastMonthSoFar = if (!reachesBack) null else {
        val samePoint: ZonedDateTime = now.minusMonths(1)
        out(lastStart, samePoint.toInstant().toEpochMilli() + 1)
    }
    return DailyUpdate(today, spent, usual, biggest, monthSoFar, lastMonthSoFar, otherCurrency)
}

private fun start(day: LocalDate): Long = day.atStartOfDay(NAIROBI).toInstant().toEpochMilli()

/** Any entry in the update's currency: the ledger had begun by then. */
private fun counts(e: LedgerEntry): Boolean = e.amount.currency == DailyUpdate.CURRENCY && e.treatment != Treatment.UNSETTLED_HOLD

/** The median in minor units; for an even count the lower half of the two middle values' sum, so never a fraction of a cent. */
internal fun median(values: List<Long>, currency: String): Money {
    val sorted = values.sorted()
    val n = sorted.size
    val m = if (n % 2 == 1) sorted[n / 2] else Math.floorDiv(sorted[n / 2 - 1] + sorted[n / 2], 2L)
    return Money(m, currency)
}
