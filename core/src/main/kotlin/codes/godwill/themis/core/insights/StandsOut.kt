package codes.godwill.themis.core.insights

import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.Figure
import codes.godwill.themis.core.engine.FigureLine
import codes.godwill.themis.core.engine.ReviewReason

/**
 * The "unusually large" rule. The reference is every gross payment in the history up to now, in
 * the home currency. Payment sizes are multiplicative (a few large payments among many small
 * ones), so the rule works on the logarithm of each amount: with at least [MIN_REFERENCE]
 * payments, a payment is unusual when its log exceeds median + [K] × 1.4826 × MAD of the logs
 * (the median absolute deviation, scaled so that it estimates a standard deviation). A MAD below
 * [MIN_LOG_MAD] is raised to it, so a history of near-identical payments does not flag every
 * slightly larger one (the threshold is then about three times the median). Both medians are
 * lower medians, so the median shown is a payment that happened. Robust: the outliers themselves
 * barely move the median or the MAD. The threshold is turned back into whole minor units, rounded down.
 */
object UnusualRules {
    const val MIN_REFERENCE = 20
    const val K = 3.0
    const val MAD_SCALE = 1.4826
    const val MIN_LOG_MAD = 0.25
    /** See [ConfidenceRules]: the first-payment rule. */
    const val FIRST_TIME_MIN_HISTORY_DAYS = ConfidenceRules.FIRST_TIME_MIN_HISTORY_DAYS
    /** A run of failed attempts: at least this many, each within [RUN_GAP_MS] of the one before. */
    const val RUN_MIN_ATTEMPTS = 3
    const val RUN_GAP_MS = 30L * 60 * 1000
}

data class UnusualPayment(
    /** The payment. One line. */
    val payment: Figure,
    val recipient: String?,
    /** Derived from the reference payments: the lower median payment, and the size above which a payment is unusual. */
    val median: Money,
    val threshold: Money,
    val basis: Basis,
) {
    override fun toString(): String = "UnusualPayment(hidden)"
}

data class FirstTimeRecipient(
    val recipient: String,
    val isPerson: Boolean,
    /** The first payment. One line. */
    val payment: Figure,
    val basis: Basis,
) {
    override fun toString(): String = "FirstTimeRecipient(isPerson=$isPerson, hidden)"
}

/** Failed attempts in a run. Messages, not entries: a failed attempt moved no money. */
data class FailedRun(val messages: List<MessageKey>, val startMs: Long, val endMs: Long) {
    val count: Int get() = messages.size

    override fun toString(): String = "FailedRun(count=$count)"
}

/** [available] is false when the caller passed no record of failed attempts: the check was skipped, and says so. */
data class FailedAttempts(val available: Boolean, val thisMonth: Int, val runs: List<FailedRun>) {
    override fun toString(): String = "FailedAttempts(available=$available, runs=${runs.size})"
}

/** Money in this month that the ledger flagged: named in a review item, or the entry a balance gap ends at. */
data class FlaggedIncoming(
    /** The money in. One line. */
    val entry: Figure,
    val reasons: List<ReviewReason>,
    /** True when the wallet's printed balance does not add up at this entry. */
    val breaksBalance: Boolean,
) {
    override fun toString(): String = "FlaggedIncoming(reasons=$reasons, breaksBalance=$breaksBalance)"
}

/** Q8, what stands out this month so far. */
data class StandsOut(
    val unusual: List<UnusualPayment>,
    /** The reference payments the threshold came from. */
    val reference: Figure,
    val firstTime: List<FirstTimeRecipient>,
    val failed: FailedAttempts,
    val flaggedIncoming: List<FlaggedIncoming>,
    val basis: Basis,
) : HasFigures {
    override fun figures(): List<Figure> =
        listOf(reference) + unusual.map { it.payment } + firstTime.map { it.payment } + flaggedIncoming.map { it.entry }

    override fun toString(): String = "StandsOut(unusual=${unusual.size}, firstTime=${firstTime.size})"
}

fun standsOut(ctx: InsightContext): StandsOut {
    val c = ctx.currency
    val reference = ctx.spending
    val sorted = reference.map { it.amount.minorUnits }.sorted()
    val unusual = if (sorted.size < UnusualRules.MIN_REFERENCE) emptyList() else {
        val median = lowerMedian(sorted)
        val logMedian = Math.log(median.toDouble())
        val logMad = maxOf(lowerMedian(sorted.map { Math.abs(Math.log(it.toDouble()) - logMedian) }.sorted()), UnusualRules.MIN_LOG_MAD)
        val threshold = Math.floor(Math.exp(logMedian + UnusualRules.K * UnusualRules.MAD_SCALE * logMad)).toLong()
        val basis = ctx.basisComparison(Comparison.OWN_HISTORY, sorted.size, true)
        ctx.grossIn(ctx.monthToDate).filter { it.amount.minorUnits > threshold }.map {
            UnusualPayment(ctx.figure(listOf(it)), ctx.merchant(it.attributed), Money(median, c), Money(threshold, c), basis)
        }.sortedWith(compareByDescending<UnusualPayment> { it.payment.total.minorUnits }.thenBy { it.payment.lines.first().key.value })
    }

    // First payment ever to a recipient, among this month's payments.
    val seen = HashSet<String>()
    val firstTime = ArrayList<FirstTimeRecipient>()
    val firstTimeConfidence = if (ctx.daysOfHistory - ctx.monthDaysElapsed() < UnusualRules.FIRST_TIME_MIN_HISTORY_DAYS) Confidence.LOW else Confidence.HIGH
    for (l in reference) {
        val who = ctx.merchant(l.attributed) ?: continue
        if (seen.add(who) && l.atMs in ctx.monthToDate) {
            firstTime += FirstTimeRecipient(
                who, ctx.person(l.attributed), ctx.figure(listOf(l)),
                Basis(Comparison.OWN_HISTORY, ctx.daysOfHistory, 1, firstTimeConfidence),
            )
        }
    }

    val failed = ctx.input.failedAttempts?.let { list ->
        val attempts = list.filter { it.atMs <= ctx.asOfMs }.sortedWith(compareBy<FailedAttempt> { it.atMs }.thenBy { it.message.value })
        val runs = ArrayList<FailedRun>()
        var run = ArrayList<FailedAttempt>()
        fun close() {
            if (run.size >= UnusualRules.RUN_MIN_ATTEMPTS && run.last().atMs in ctx.monthToDate) {
                runs += FailedRun(run.map { it.message }, run.first().atMs, run.last().atMs)
            }
            run = ArrayList()
        }
        for (a in attempts) {
            if (run.isNotEmpty() && a.atMs - run.last().atMs > UnusualRules.RUN_GAP_MS) close()
            run += a
        }
        close()
        FailedAttempts(true, attempts.count { it.atMs in ctx.monthToDate }, runs)
    } ?: FailedAttempts(false, 0, emptyList())

    val reasonsByEntry = HashMap<TransactionKey, MutableSet<ReviewReason>>()
    for (item in ctx.input.ledger.review) for (k in item.entries) {
        val e = ctx.byKey[k] ?: continue
        reasonsByEntry.getOrPut(e.key) { sortedSetOf() }.add(item.reason)
    }
    val gapEnds = ctx.input.ledger.gaps.mapNotNull { ctx.byKey[it.before]?.key }.toSet()
    val flagged = ctx.entries.filter {
        it.kind in INFLOW_KINDS && it.occurredAtMs in ctx.monthToDate && (it.key in reasonsByEntry || it.key in gapEnds)
    }.map { e ->
        FlaggedIncoming(
            Figure.of(e.amount.currency, listOf(FigureLine(e.key, e.amount))),
            reasonsByEntry[e.key].orEmpty().sorted(),
            e.key in gapEnds,
        )
    }
    return StandsOut(
        unusual, ctx.figure(reference), firstTime, failed, flagged,
        ctx.basisComparison(Comparison.OWN_HISTORY, sorted.size, true),
    )
}

/** Days of this month so far, both ends counted. */
internal fun InsightContext.monthDaysElapsed(): Int = asOfDate.dayOfMonth
