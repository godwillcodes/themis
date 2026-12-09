package codes.godwill.themis.core.insights

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.EventStatus
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.engine.Figure
import codes.godwill.themis.core.engine.FigureLine
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment
import java.time.LocalDate
import java.time.temporal.ChronoUnit

// ---------------------------------------------------------------- Coming up

/** One recurring charge expected soon. [daysAway] is negative when the expected day has passed. */
data class DueSoon(val charge: RecurringCharge, val expected: LocalDate, val daysAway: Int) {
    override fun toString(): String = "DueSoon(hidden)"
}

/**
 * Recurring charges ([recurring]) that are not stopped and whose next expected day ([RecurringCharge.nextExpected],
 * derived) falls within [HORIZON_DAYS] days from today, or passed within the cadence's tolerance (it
 * may simply be late). Soonest first. Every date here is an expectation from the history, never a
 * due date the provider printed.
 */
data class ComingUp(val due: List<DueSoon>) : HasFigures {
    /** The occurrences too: the card opens them, so their rows must be loaded with the rest. */
    override fun figures(): List<Figure> = due.flatMap { listOf(it.charge.typical, it.charge.latest, it.charge.occurrences) }

    override fun toString(): String = "ComingUp(${due.size})"

    companion object {
        const val HORIZON_DAYS = 7L
    }
}

fun comingUp(ctx: InsightContext, recurring: Recurring): ComingUp = ComingUp(
    recurring.charges.filter { it.status != RecurringStatus.STOPPED }
        .mapNotNull { c ->
            val away = ChronoUnit.DAYS.between(ctx.asOfDate, c.nextExpected)
            if (away in -c.cadence.toleranceDays.toLong()..ComingUp.HORIZON_DAYS) DueSoon(c, c.nextExpected, away.toInt()) else null
        }
        .sortedWith(compareBy<DueSoon> { it.expected }.thenByDescending { it.charge.typical.total.minorUnits }.thenBy { it.charge.merchant }),
)

// ---------------------------------------------------------------- Fees by route

/** The way money left, as far as fees are concerned. */
enum class FeeRoute {
    /** An Airtel Money send that went across to M-PESA (the message prints an M-PESA ID too). */
    SEND_TO_MPESA,

    /** An Airtel Money send that stayed on Airtel Money. */
    SEND_ON_AIRTEL,

    /** An Airtel Money payment that went through M-PESA (a till or paybill on the other network). */
    PAY_VIA_MPESA,

    /** Any other Airtel Money payment: bills, electricity, airtime and bundles. */
    AIRTEL_PAYMENTS,

    /** Money out of the bank. */
    BANK,
}

/** Fees on one route this month so far. [moved] is every payment on the route, with a fee or without. */
data class RouteFees(val route: FeeRoute, val fees: Figure, val moved: Figure, val withFee: Int) {
    val payments: Int get() = moved.lines.size

    override fun toString(): String = "RouteFees($route, $withFee/$payments)"
}

/**
 * Q4 by route, this month so far: which way of moving money the fees came from. Only fees on the
 * entries are counted: printed ones, and a bank's charge inside an Absa debit that the engine split
 * from an own-account transfer (bank charge alerts are on [MovingMoneyCost]); every payment out of an account in any
 * treatment but an unsettled hold is on a route, transfers to the owner's own accounts included,
 * because they cost fees too. A route with no payments is left out. Biggest fees first.
 *
 * Airtel Money prints a second (M-PESA) ID on a payment that crossed to M-PESA, and the engine keeps
 * every ID on the entry, so an Airtel entry with more than one ID crossed networks.
 */
data class FeeRoutes(val routes: List<RouteFees>, val basis: Basis) : HasFigures {
    /** Derived: every route's printed fees added up. */
    val fees: codes.godwill.themis.core.Money
        get() = routes.fold(codes.godwill.themis.core.Money(0, routes.firstOrNull()?.fees?.total?.currency ?: "KES")) { a, r -> a + r.fees.total }

    override fun figures(): List<Figure> = routes.flatMap { listOf(it.fees, it.moved) }

    override fun toString(): String = "FeeRoutes(${routes.size})"
}

private val MONEY_OUT_KINDS = setOf(
    EventKind.SEND_TO_PERSON, EventKind.PAYMENT, EventKind.BUNDLE_PURCHASE, EventKind.AIRTIME_TOP_UP,
    EventKind.CARD_DEBIT, EventKind.ACCOUNT_DEBIT,
)

internal fun routeOf(e: LedgerEntry): FeeRoute? {
    if (e.kind !in MONEY_OUT_KINDS) return null
    if (e.account == Provider.ABSA) return FeeRoute.BANK
    if (e.account != Provider.AIRTEL_MONEY) return null
    val crossed = e.ids.size > 1
    return when (e.kind) {
        EventKind.SEND_TO_PERSON -> if (crossed) FeeRoute.SEND_TO_MPESA else FeeRoute.SEND_ON_AIRTEL
        EventKind.PAYMENT -> if (crossed) FeeRoute.PAY_VIA_MPESA else FeeRoute.AIRTEL_PAYMENTS
        else -> FeeRoute.AIRTEL_PAYMENTS
    }
}

fun feeRoutes(ctx: InsightContext): FeeRoutes {
    val month = ctx.entries.filter {
        it.occurredAtMs in ctx.monthToDate && it.treatment != Treatment.UNSETTLED_HOLD && it.amount.currency == ctx.currency
    }
    val routes = month.groupBy { routeOf(it) }.filterKeys { it != null }.map { (route, es) ->
        val withFee = es.filter { e -> e.fee?.let { it.minorUnits > 0 && it.currency == ctx.currency } == true }
        RouteFees(
            route = route!!,
            fees = ctx.figureOfLines(withFee.map { FigureLine(it.key, it.fee!!) }),
            moved = ctx.figureOfLines(es.map { FigureLine(it.key, it.amount) }),
            withFee = withFee.size,
        )
    }.sortedWith(compareByDescending<RouteFees> { it.fees.total.minorUnits }.thenBy { it.route.ordinal })
    return FeeRoutes(routes, ctx.basisSnapshot(routes.sumOf { it.payments }))
}

// ---------------------------------------------------------------- Failed, then retried

/**
 * Failed attempts this month so far ([FailedAttempt]s, which carry no amount), split into those
 * followed by a completed Airtel Money payment out within [RETRY_WINDOW_MS] (from [LEAD_MS] before,
 * because a printed time is only to the minute) and those that were not. Matched by time only: the
 * failure message names no amount, so "went through on retry" is a likelihood, worded as such.
 * [available] is false when the caller has no record of failed attempts.
 */
data class Retries(val available: Boolean, val retriedOk: Int, val notThrough: List<FailedAttempt>) {
    val attempts: Int get() = retriedOk + notThrough.size

    override fun toString(): String = "Retries($retriedOk ok, ${notThrough.size} not)"

    companion object {
        const val RETRY_WINDOW_MS = 10L * 60 * 1000
        const val LEAD_MS = 2L * 60 * 1000
    }
}

fun retries(ctx: InsightContext): Retries {
    val failed = ctx.input.failedAttempts ?: return Retries(false, 0, emptyList())
    val outs = ctx.entries.filter {
        it.account == Provider.AIRTEL_MONEY && it.kind in MONEY_OUT_KINDS && it.status == EventStatus.COMPLETED &&
            it.treatment != Treatment.UNSETTLED_HOLD
    }.map { it.occurredAtMs }.sorted()
    val month = failed.filter { it.atMs in ctx.monthToDate }.sortedWith(compareBy<FailedAttempt> { it.atMs }.thenBy { it.message.value })
    val (ok, not) = month.partition { f -> outs.any { it >= f.atMs - Retries.LEAD_MS && it <= f.atMs + Retries.RETRY_WINDOW_MS } }
    return Retries(true, ok.size, not)
}

// ---------------------------------------------------------------- Charged twice?

/**
 * Two Absa alerts of the same kind, amount and payee (both unnamed counts as the same) within
 * [WINDOW_MS] of each other. Absa alerts carry
 * no reference, so a resent alert and a real second purchase look the same: both stay counted, and
 * this only asks the owner to look. Each alert is in at most one pair; pairs whose later alert is
 * this month so far are listed, latest first.
 */
data class TwiceCharged(
    val first: Figure,
    val second: Figure,
    val minutesApart: Int,
    /** The merchant identity of the later alert, when it names one. */
    val merchant: String? = null,
) : HasFigures {
    override fun figures(): List<Figure> = listOf(first, second)

    override fun toString(): String = "TwiceCharged(hidden)"

    companion object {
        const val WINDOW_MS = 5L * 60 * 1000
    }
}

data class ChargedTwice(val pairs: List<TwiceCharged>) : HasFigures {
    override fun figures(): List<Figure> = pairs.flatMap { it.figures() }

    override fun toString(): String = "ChargedTwice(${pairs.size})"
}

fun chargedTwice(ctx: InsightContext): ChargedTwice {
    val alerts = ctx.entries.filter {
        it.account == Provider.ABSA && (it.treatment == Treatment.SPENDING || it.treatment == Treatment.PENDING_HOLD)
    }
    val used = HashSet<LedgerEntry>()
    val pairs = mutableListOf<TwiceCharged>()
    for ((i, a) in alerts.withIndex()) {
        if (a in used) continue
        var b: LedgerEntry? = null
        var j = i + 1
        while (j < alerts.size && alerts[j].occurredAtMs - a.occurredAtMs <= TwiceCharged.WINDOW_MS) {
            val c = alerts[j]
            // Same kind, same amount and the same payee: two sends of one amount to two people are not a double charge.
            if (c !in used && c.kind == a.kind && c.amount == a.amount && ctx.merchant(c) == ctx.merchant(a)) { b = c; break }
            j++
        }
        if (b == null) continue
        used += a
        used += b
        if (b.occurredAtMs in ctx.monthToDate) {
            pairs += TwiceCharged(
                first = ctx.figureOfLinesAnyCurrency(a),
                second = ctx.figureOfLinesAnyCurrency(b),
                minutesApart = ((b.occurredAtMs - a.occurredAtMs) / 60_000).toInt(),
                merchant = ctx.merchant(b),
            )
        }
    }
    return ChargedTwice(pairs.sortedByDescending { it.second.lines.single().let { l -> ctx.byKey.getValue(l.key).occurredAtMs } })
}

/** One entry's amount as a one-line figure in its own currency. */
private fun InsightContext.figureOfLinesAnyCurrency(e: LedgerEntry): Figure = Figure.of(e.amount.currency, listOf(FigureLine(e.key, e.amount)))
