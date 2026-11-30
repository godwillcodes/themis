package codes.godwill.themis.core.insights

import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.Figure
import java.time.LocalDate
import java.time.YearMonth

/** What an observation is about. */
enum class InsightKind {
    TOP_SHARE,
    MOVER_VS_PREVIOUS,
    MOVER_VS_AVERAGE,
    HABIT_TREND,
    LATE_NIGHT,
    WEEKEND,
    FEES,
    AVOIDABLE_FEES,
    WALLET_TOP_UPS,
    WALLET_LASTS,
    RECURRING_NEW,
    RECURRING_CHANGED_PRICE,
    RECURRING_STOPPED,
    UNUSUAL_PAYMENT,
    FIRST_TIME_RECIPIENT,
    FAILED_RUN,
    FLAGGED_INCOMING,
    UNEXPLAINED_BALANCE,
    TOP_PERSON,
    FOREIGN_CURRENCY,
    CATEGORISED_SHARE,
    REVIEW_WAITING,
}

/**
 * What a count counts, as a key the app turns into the right plural form ("1 item", "2 items").
 * Numbers are never written into a template, so neither is the noun that follows one.
 */
enum class CountNoun { ITEMS, TIMES, PAYMENTS, WEEKEND_DAYS, WEEKDAYS, FAILED_ATTEMPTS, OCCASIONS }

/**
 * A value for one placeholder of a template. The app formats it; the text never holds a number.
 * No value prints what it holds: toString shows the kind only, so a log line cannot carry it.
 */
sealed interface InsightValue {
    /** A figure: shown as its total, and opens its lines. */
    data class Amount(val figure: Figure) : InsightValue {
        override fun toString(): String = "Amount(lines=${figure.lines.size})"
    }

    /** A derived amount (a difference, an average, a threshold) and the figures it comes from, which it opens. */
    data class Derived(val amount: Money, val from: List<Figure>) : InsightValue {
        override fun toString(): String = "Derived(from=${from.size})"
    }

    /** A count, shown with [noun] in the right plural form when it has one. */
    data class Count(val count: Int, val noun: CountNoun? = null) : InsightValue {
        override fun toString(): String = "Count(${noun ?: "plain"}, hidden)"
    }

    /** Parts per ten thousand. */
    data class Share(val bp: Int) : InsightValue {
        override fun toString(): String = "Share(hidden)"
    }

    /** A number of days, shown with its unit in the right plural form ("1 day", "2 days"). */
    data class Days(val days: Long) : InsightValue {
        override fun toString(): String = "Days(hidden)"
    }

    data class Date(val date: LocalDate) : InsightValue {
        override fun toString(): String = "Date(hidden)"
    }

    data class Every(val cadence: Cadence) : InsightValue

    data class CurrencyCode(val code: String) : InsightValue {
        override fun toString(): String = "CurrencyCode(hidden)"
    }

    /** A category ID or a merchant or person identity; the app shows the owner's name for it. */
    data class Subject(val dimension: Dimension, val id: String) : InsightValue {
        override fun toString(): String = "Subject($dimension, hidden)"
    }

    /** Messages behind an observation that moved no money (failed attempts). */
    data class Messages(val keys: List<MessageKey>) : InsightValue {
        override fun toString(): String = "Messages(count=${keys.size})"
    }
}

/**
 * One observation: a short plain-English template with `{name}` placeholders, and a value for
 * each. Observations say what happened and how it compares; none recommends anything.
 */
data class Insight(
    val kind: InsightKind,
    val month: YearMonth,
    val template: String,
    val values: Map<String, InsightValue>,
    val basis: Basis,
    /** The money involved in the change, as parts per ten thousand of the month's spending, at most ten thousand. */
    val magnitudeBp: Int,
) {
    /** See [HeadlineRules]. */
    val score: Long get() = magnitudeBp.toLong() * HeadlineRules.weight(basis.confidence)

    /** Every entry behind the observation. */
    fun keys(): Set<TransactionKey> = values.values.flatMap { v ->
        when (v) {
            is InsightValue.Amount -> v.figure.lines.map { it.key }
            is InsightValue.Derived -> v.from.flatMap { f -> f.lines.map { it.key } }
            else -> emptyList()
        }
    }.toSortedSet(compareBy { it.value })

    /** The placeholders the template uses, in order. */
    fun placeholders(): List<String> = PLACEHOLDER.findAll(template).map { it.groupValues[1] }.toList()

    override fun toString(): String = "Insight(kind=$kind, confidence=${basis.confidence})"

    companion object {
        val PLACEHOLDER = Regex("""\{([a-z_]+)\}""")
    }
}

/** Every template, so that tests can hold them all to the wording rules. */
object Templates {
    const val TOP_SHARE = "{subject} took {share} of your spending so far this month."
    const val MOVER_UP = "Spending on {subject} is up by {change} on the same days last month."
    const val MOVER_DOWN = "Spending on {subject} is down by {change} on the same days last month."
    const val AVERAGE_ABOVE = "Spending on {subject} is {change} above your three-month average for the same days."
    const val AVERAGE_BELOW = "Spending on {subject} is {change} below your three-month average for the same days."
    const val TREND_UP = "Spending on {subject} rose from {earlier} in the earlier half of your history to {later} in the later half."
    const val TREND_DOWN = "Spending on {subject} fell from {earlier} in the earlier half of your history to {later} in the later half."
    const val LATE_NIGHT = "{share} of your spending happens late at night."
    const val WEEKEND = "Weekend spending comes to {weekend} over {weekend_days}, against {weekday} over {weekday_days}."
    const val FEES = "Fees so far this month are {fees}, {share} of the money sent, against {previous} over the same days last month."
    const val FEES_THIS_MONTH = "Fees so far this month are {fees}, {share} of the money sent."
    const val AVOIDABLE_FEES =
        "On {count}, several sends to the same person on one day paid {fees} in fees; " +
            "by your own recent fees, one send per person each day would have paid about {one_send}."
    const val WALLET_TOP_UPS = "The wallet was topped up {count} this month, typically by {typical}."
    const val WALLET_LASTS = "A wallet top-up typically lasts {days}."
    const val WALLET_LASTS_AT_LEAST = "A wallet top-up typically lasts at least {days}, counting the ones not yet spent."
    const val RECURRING_NEW = "A new {cadence} payment to {subject} of about {typical}."
    const val RECURRING_CHANGED_PRICE = "The {cadence} payment to {subject} changed from {previous} to {latest}."
    const val RECURRING_STOPPED = "The {cadence} payment to {subject} has not come since {date}."
    const val UNUSUAL_PAYMENT = "A payment of {amount} to {subject} is well above your usual payment of {usual}."
    const val UNUSUAL_PAYMENT_UNNAMED = "A payment of {amount} is well above your usual payment of {usual}."
    const val FIRST_TIME_RECIPIENT = "First payment to {subject}: {amount}."
    const val FAILED_RUN = "{count} came close together on {date}."
    const val FLAGGED_INCOMING_BALANCE = "Money in of {amount} does not fit the wallet's running balance."
    const val FLAGGED_INCOMING_REVIEW = "Money in of {amount} is waiting for review."
    const val UNEXPLAINED_BALANCE = "The wallet balance moved by {amount} this month with no message to explain it."
    const val TOP_PERSON = "{subject} is the person you pay most: {amount} across {count}."
    const val FOREIGN_CURRENCY = "Payments in {currency} this month come to {amount}."
    const val CATEGORISED_SHARE = "{share} of this month's spending has a category."
    const val REVIEW_WAITING = "{count} waiting for review."

    val ALL: List<String> = listOf(
        TOP_SHARE, MOVER_UP, MOVER_DOWN, AVERAGE_ABOVE, AVERAGE_BELOW, TREND_UP, TREND_DOWN, LATE_NIGHT, WEEKEND, FEES,
        FEES_THIS_MONTH, AVOIDABLE_FEES, WALLET_TOP_UPS, WALLET_LASTS, WALLET_LASTS_AT_LEAST, RECURRING_NEW, RECURRING_CHANGED_PRICE, RECURRING_STOPPED,
        UNUSUAL_PAYMENT, UNUSUAL_PAYMENT_UNNAMED, FIRST_TIME_RECIPIENT, FAILED_RUN, FLAGGED_INCOMING_BALANCE,
        FLAGGED_INCOMING_REVIEW, UNEXPLAINED_BALANCE, TOP_PERSON, FOREIGN_CURRENCY, CATEGORISED_SHARE, REVIEW_WAITING,
    )
}

/**
 * The headline score. Each observation's magnitude is the money involved in what changed (a
 * change against last month or the average, the size of a new, changed or stopped repeat, an
 * unusual or first payment, money in that was flagged, an unexplained balance change, fees that
 * one send would have avoided) as parts per ten thousand of the month's spending, capped at ten
 * thousand; a run of failed attempts counts [FAILED_RUN_MAGNITUDE_BP]. Plain statements with
 * nothing to compare (shares, top person, timing, coverage) have magnitude zero and never
 * headline. Score = magnitude × weight, with weight 1, 2 and 3 for LOW, MEDIUM and HIGH
 * confidence, so a thin comparison needs a three times larger move to outrank a solid one.
 * The headline is the [LIMIT] highest scores of the month of "now", at most [PER_KIND] of each
 * kind; ties go by kind, then template, then the entries behind them.
 */
object HeadlineRules {
    const val LIMIT = 5
    const val PER_KIND = 2
    const val FAILED_RUN_MAGNITUDE_BP = 1000
    const val MAX_MAGNITUDE_BP = 10_000

    fun weight(c: Confidence): Int = when (c) {
        Confidence.LOW -> 1
        Confidence.MEDIUM -> 2
        Confidence.HIGH -> 3
    }
}

/** Every observation the results support, in a fixed order. */
fun observations(all: AllInsights): List<Insight> {
    val out = ArrayList<Insight>()
    val m = all.month
    val c = all.currency
    val denom = maxOf(all.whereItGoes.total.total.minorUnits, all.whereItGoes.previousTotal.total.minorUnits, 1L)
    fun mag(amount: Money): Int =
        if (amount.currency != c) 0 else minOf(HeadlineRules.MAX_MAGNITUDE_BP.toLong(), bp(Math.abs(amount.minorUnits), denom).toLong()).toInt()
    fun abs(x: Money) = if (x.minorUnits < 0) -x else x
    fun add(kind: InsightKind, template: String, values: Map<String, InsightValue>, basis: Basis, magnitude: Int) {
        out += Insight(kind, m, template, values, basis, magnitude)
    }

    all.whereItGoes.groups[Dimension.TOP_CATEGORY].orEmpty().firstOrNull { it.group != null && it.current.total.minorUnits > 0 }?.let { g ->
        add(
            InsightKind.TOP_SHARE, Templates.TOP_SHARE,
            mapOf("subject" to InsightValue.Subject(g.dimension, g.group!!), "share" to InsightValue.Share(g.shareBp), "amount" to InsightValue.Amount(g.current)),
            all.whereItGoes.snapshotBasis, 0,
        )
    }

    for (d in listOf(Dimension.TOP_CATEGORY, Dimension.LEAF_CATEGORY, Dimension.MERCHANT, Dimension.PERSON)) {
        for (mv in all.changes.vsPrevious[d].orEmpty()) {
            add(
                InsightKind.MOVER_VS_PREVIOUS, if (mv.change.minorUnits > 0) Templates.MOVER_UP else Templates.MOVER_DOWN,
                mapOf(
                    "subject" to InsightValue.Subject(d, mv.group),
                    "change" to InsightValue.Derived(abs(mv.change), listOf(mv.current, mv.previous)),
                    "current" to InsightValue.Amount(mv.current), "previous" to InsightValue.Amount(mv.previous),
                ),
                mv.basisPrevious, mag(mv.change),
            )
        }
        for (mv in all.changes.vsAverage[d].orEmpty()) {
            val delta = mv.changeVsAverage ?: continue
            add(
                InsightKind.MOVER_VS_AVERAGE, if (delta.minorUnits > 0) Templates.AVERAGE_ABOVE else Templates.AVERAGE_BELOW,
                mapOf(
                    "subject" to InsightValue.Subject(d, mv.group),
                    "change" to InsightValue.Derived(abs(delta), listOf(mv.current, mv.baseline)),
                    "current" to InsightValue.Amount(mv.current), "baseline" to InsightValue.Amount(mv.baseline),
                ),
                mv.basisAverage, mag(delta),
            )
        }
    }

    for (d in listOf(Dimension.LEAF_CATEGORY, Dimension.MERCHANT)) {
        for (h in all.habits.byDimension[d].orEmpty()) {
            if (h.trend != Trend.UP && h.trend != Trend.DOWN) continue
            add(
                InsightKind.HABIT_TREND, if (h.trend == Trend.UP) Templates.TREND_UP else Templates.TREND_DOWN,
                mapOf("subject" to InsightValue.Subject(d, h.group), "earlier" to InsightValue.Amount(h.earlierHalf), "later" to InsightValue.Amount(h.laterHalf)),
                h.basis, mag(h.laterHalf.total - h.earlierHalf.total),
            )
        }
    }

    val t = all.timing
    if (t.lateNight.lines.isNotEmpty()) {
        add(InsightKind.LATE_NIGHT, Templates.LATE_NIGHT, mapOf("share" to InsightValue.Share(t.lateNightShareBp), "amount" to InsightValue.Amount(t.lateNight)), t.basis, 0)
    }
    if (t.weekend.lines.isNotEmpty() || t.weekday.lines.isNotEmpty()) {
        add(
            InsightKind.WEEKEND, Templates.WEEKEND,
            mapOf(
                "weekend" to InsightValue.Amount(t.weekend), "weekend_days" to InsightValue.Count(t.weekendDays, CountNoun.WEEKEND_DAYS),
                "weekday" to InsightValue.Amount(t.weekday), "weekday_days" to InsightValue.Count(t.weekdayDays, CountNoun.WEEKDAYS),
            ),
            t.basis, 0,
        )
    }

    val f = all.movingMoneyCost
    if (f.fees.lines.isNotEmpty()) {
        val values = mapOf("fees" to InsightValue.Amount(f.fees), "share" to InsightValue.Share(f.feeShareBp), "sent" to InsightValue.Amount(f.sent))
        if (f.previousCovered) {
            add(InsightKind.FEES, Templates.FEES, values + ("previous" to InsightValue.Amount(f.previousFees)), f.basisPrevious, mag(f.fees.total - f.previousFees.total))
        } else {
            // Last month is not in the history: say what this month's fees are, and compare with nothing.
            add(InsightKind.FEES, Templates.FEES_THIS_MONTH, values, f.basis, 0)
        }
    }
    if (f.smallSends.isNotEmpty()) {
        add(
            InsightKind.AVOIDABLE_FEES, Templates.AVOIDABLE_FEES,
            mapOf(
                "fees" to InsightValue.Amount(Figure.of(c, f.smallSends.flatMap { it.fees.lines })),
                "count" to InsightValue.Count(f.smallSends.size, CountNoun.OCCASIONS),
                "one_send" to InsightValue.Derived(
                    f.smallSends.fold(Money(0, c)) { a, s -> a + s.oneSendFee.total }, f.smallSends.map { it.oneSendFee },
                ),
            ),
            f.basis.copy(comparison = Comparison.PRINTED_FEES), mag(f.avoidable),
        )
    }

    val w = all.walletFunding
    if (w.thisMonth.lines.isNotEmpty()) {
        add(
            InsightKind.WALLET_TOP_UPS, Templates.WALLET_TOP_UPS,
            mapOf("count" to InsightValue.Count(w.thisMonth.lines.size, CountNoun.TIMES), "typical" to InsightValue.Amount(w.typicalThisMonth), "top_ups" to InsightValue.Amount(w.thisMonth)),
            w.basis, 0,
        )
    }
    w.medianDaysLasted?.let {
        add(
            InsightKind.WALLET_LASTS, if (w.medianDaysLastedIsAtLeast) Templates.WALLET_LASTS_AT_LEAST else Templates.WALLET_LASTS,
            mapOf("days" to InsightValue.Days(it), "top_ups" to InsightValue.Amount(w.all)), w.basis, 0,
        )
    }

    for (r in all.recurring.charges) {
        val subject = InsightValue.Subject(if (r.isPerson) Dimension.PERSON else Dimension.MERCHANT, r.merchant)
        val every = InsightValue.Every(r.cadence)
        when (r.status) {
            RecurringStatus.NEW -> add(
                InsightKind.RECURRING_NEW, Templates.RECURRING_NEW,
                mapOf("cadence" to every, "subject" to subject, "typical" to InsightValue.Amount(r.typical), "occurrences" to InsightValue.Amount(r.occurrences)),
                r.basis, mag(r.typical.total),
            )
            RecurringStatus.CHANGED_PRICE -> add(
                InsightKind.RECURRING_CHANGED_PRICE, Templates.RECURRING_CHANGED_PRICE,
                mapOf("cadence" to every, "subject" to subject, "previous" to InsightValue.Amount(r.previous), "latest" to InsightValue.Amount(r.latest)),
                r.basis, mag(r.latest.total - r.previous.total),
            )
            RecurringStatus.STOPPED -> add(
                InsightKind.RECURRING_STOPPED, Templates.RECURRING_STOPPED,
                mapOf("cadence" to every, "subject" to subject, "date" to InsightValue.Date(r.lastDate), "occurrences" to InsightValue.Amount(r.occurrences)),
                r.basis, mag(r.typical.total),
            )
            RecurringStatus.ACTIVE -> Unit
        }
    }

    val s = all.standsOut
    for (u in s.unusual) {
        val values = linkedMapOf<String, InsightValue>(
            "amount" to InsightValue.Amount(u.payment), "usual" to InsightValue.Derived(u.median, listOf(s.reference)),
        )
        if (u.recipient != null) values["subject"] = InsightValue.Subject(Dimension.MERCHANT, u.recipient)
        add(InsightKind.UNUSUAL_PAYMENT, if (u.recipient != null) Templates.UNUSUAL_PAYMENT else Templates.UNUSUAL_PAYMENT_UNNAMED, values, u.basis, mag(u.payment.total))
    }
    for (ft in s.firstTime) {
        add(
            InsightKind.FIRST_TIME_RECIPIENT, Templates.FIRST_TIME_RECIPIENT,
            mapOf("subject" to InsightValue.Subject(if (ft.isPerson) Dimension.PERSON else Dimension.MERCHANT, ft.recipient), "amount" to InsightValue.Amount(ft.payment)),
            ft.basis, mag(ft.payment.total),
        )
    }
    for (run in s.failed.runs) {
        add(
            InsightKind.FAILED_RUN, Templates.FAILED_RUN,
            mapOf("count" to InsightValue.Count(run.count, CountNoun.FAILED_ATTEMPTS), "date" to InsightValue.Date(InsightContext.date(run.startMs)), "attempts" to InsightValue.Messages(run.messages)),
            Basis(Comparison.NONE, all.daysOfHistory, 0, Confidence.HIGH), HeadlineRules.FAILED_RUN_MAGNITUDE_BP,
        )
    }
    for (fl in s.flaggedIncoming) {
        add(
            InsightKind.FLAGGED_INCOMING, if (fl.breaksBalance) Templates.FLAGGED_INCOMING_BALANCE else Templates.FLAGGED_INCOMING_REVIEW,
            mapOf("amount" to InsightValue.Amount(fl.entry)),
            Basis(Comparison.NONE, all.daysOfHistory, 1, Confidence.HIGH), mag(fl.entry.total),
        )
    }

    val comp = all.completeness
    if (comp.unexplainedBalanceChange.lines.isNotEmpty() && comp.unexplainedBalanceChange.total.minorUnits != 0L) {
        add(
            InsightKind.UNEXPLAINED_BALANCE, Templates.UNEXPLAINED_BALANCE,
            mapOf("amount" to InsightValue.Amount(comp.unexplainedBalanceChange)),
            comp.basis, mag(comp.unexplainedBalanceChange.total),
        )
    }

    all.people.byTotal.firstOrNull()?.let { p ->
        add(
            InsightKind.TOP_PERSON, Templates.TOP_PERSON,
            mapOf("subject" to InsightValue.Subject(Dimension.PERSON, p.person), "amount" to InsightValue.Amount(p.all), "count" to InsightValue.Count(p.count, CountNoun.PAYMENTS)),
            p.basis, 0,
        )
    }
    for (fc in all.places.foreign) {
        if (fc.thisMonth.lines.isEmpty()) continue
        add(
            InsightKind.FOREIGN_CURRENCY, Templates.FOREIGN_CURRENCY,
            mapOf("currency" to InsightValue.CurrencyCode(fc.currency), "amount" to InsightValue.Amount(fc.thisMonth)),
            all.places.basis, 0,
        )
    }
    if (comp.categorised.lines.isNotEmpty() || comp.uncategorised.lines.isNotEmpty()) {
        add(
            InsightKind.CATEGORISED_SHARE, Templates.CATEGORISED_SHARE,
            mapOf("share" to InsightValue.Share(comp.categorisedShareBp), "categorised" to InsightValue.Amount(comp.categorised), "uncategorised" to InsightValue.Amount(comp.uncategorised)),
            comp.basis, 0,
        )
    }
    if (comp.reviewTotal > 0) {
        add(InsightKind.REVIEW_WAITING, Templates.REVIEW_WAITING, mapOf("count" to InsightValue.Count(comp.reviewTotal, CountNoun.ITEMS)), comp.basis, 0)
    }
    return out
}

/** The handful of observations that changed most in the month of [asOfMs]. See [HeadlineRules]. */
fun headline(insights: List<Insight>, asOfMs: Long): List<Insight> {
    val month = YearMonth.from(InsightContext.date(asOfMs))
    val ranked = insights.filter { it.month == month && it.score > 0 }.sortedWith(
        compareByDescending<Insight> { it.score }.thenBy { it.kind }.thenBy { it.template }
            .thenBy { i -> i.keys().joinToString(",") { it.value } }
            .thenBy { i -> i.values.values.filterIsInstance<InsightValue.Subject>().joinToString(",") { it.id } },
    )
    val perKind = HashMap<InsightKind, Int>()
    val out = ArrayList<Insight>()
    for (i in ranked) {
        if (out.size == HeadlineRules.LIMIT) break
        val n = perKind.getOrDefault(i.kind, 0)
        if (n >= HeadlineRules.PER_KIND) continue
        perKind[i.kind] = n + 1
        out += i
    }
    return out
}

/** The headline straight from the results. */
fun headline(all: AllInsights, asOfMs: Long): List<Insight> = headline(observations(all), asOfMs)
