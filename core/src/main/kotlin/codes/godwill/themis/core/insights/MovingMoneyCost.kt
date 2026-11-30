package codes.godwill.themis.core.insights

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.engine.Figure
import codes.godwill.themis.core.engine.FigureLine
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment
import java.time.LocalDate
import java.time.YearMonth

/** Fees printed on one kind of payment from one account, against the money sent that way. */
data class FeesByKind(
    val account: Provider,
    val kind: EventKind,
    /** Each line is an entry's fee. */
    val fees: Figure,
    /** Each line is an entry's amount: every payment of this kind, with a fee or without. */
    val sent: Figure,
    /** Derived: [fees] as parts per ten thousand of [sent]. */
    val shareBp: Int,
) {
    override fun toString(): String = "FeesByKind($account, $kind, hidden)"
}

/**
 * Several sends to one person on one day, each paying its own fee, and an estimate of what one
 * send of the combined amount would have cost by the owner's own recent printed fees.
 */
data class SmallSends(
    val recipient: String,
    val day: LocalDate,
    /** Each line is a send's amount. */
    val sends: Figure,
    /** Each line is a send's fee. */
    val fees: Figure,
    /**
     * One line: the fee printed on the owner's own recent send that stands as the estimated price
     * of one send of the combined amount (see [movingMoneyCost] for how it is chosen, and the
     * assumption behind it).
     */
    val oneSendFee: Figure,
) {
    /** Derived, an estimate: [fees] minus [oneSendFee]. Always positive: groups that would not save are not listed. */
    val avoidable: Money get() = fees.total - oneSendFee.total

    override fun toString(): String = "SmallSends(hidden)"
}

/**
 * Q4, the cost of moving money, this month so far.
 *
 * [fees] is everything the owner paid to move money: the month's fee line from the engine's totals
 * (every fee printed on an entry, whatever the treatment, except unsettled holds) plus [charges],
 * the spending lines whose entry is categorised as fees (a charge alert is itself a fee; see
 * [InsightContext.isFeeCharge]). Those charge lines are left out of [WhereItGoes] and [Changes], so
 * a charge is counted once, here. [sent] is every payment that left an account, in any treatment
 * but an unsettled hold, except the charges, which are not money sent. [previousFees] is the same
 * over the same days of last month, and is compared with only when [previousCovered].
 */
data class MovingMoneyCost(
    val fees: Figure,
    /** The part of [fees] that is charges categorised as fees, rather than fees printed on a payment. */
    val charges: Figure,
    val previousFees: Figure,
    /** True when the history reaches back to the start of the same days of last month, so [previousFees] is complete. */
    val previousCovered: Boolean,
    val sent: Figure,
    /** Derived: [fees] as parts per ten thousand of [sent]. */
    val feeShareBp: Int,
    /** Fees printed on payments, by account and kind. [charges] are not in it. */
    val byKind: List<FeesByKind>,
    val smallSends: List<SmallSends>,
    /** Same-day groups for which no recent send was large enough to price one send of the combined amount. */
    val smallSendsUnpriced: Int,
    val basis: Basis,
    /** For the comparison of [fees] with [previousFees]. */
    val basisPrevious: Basis,
) : HasFigures {
    /** Derived, an estimate: the sum of [SmallSends.avoidable]. */
    val avoidable: Money get() = smallSends.fold(Money(0, fees.total.currency)) { a, s -> a + s.avoidable }

    override fun figures(): List<Figure> = listOf(fees, charges, previousFees, sent) +
        byKind.flatMap { listOf(it.fees, it.sent) } + smallSends.flatMap { listOf(it.sends, it.fees, it.oneSendFee) }

    override fun toString(): String = "MovingMoneyCost(kinds=${byKind.size}, smallSends=${smallSends.size}, hidden)"

    companion object {
        /** How far back a past send may be and still price one send: tariffs change, so only recent fees are used. */
        const val PRICE_WINDOW_DAYS = 90L
    }
}

/** A send that counts as money sent: out of an account, in any treatment except an unsettled hold. */
private fun LedgerEntry.isMoneySent(): Boolean = kind !in INFLOW_KINDS && treatment != Treatment.UNSETTLED_HOLD

/**
 * How one send of a combined amount is priced, without a hard-coded tariff. This is an estimate,
 * made under one assumption: that over the price window a single tariff applied, under which the
 * fee never falls as the amount rises. Under that assumption the fee for amount X is at most the
 * fee printed on any of the owner's own sends of X or more, so the price used is the lowest such
 * printed fee, among the owner's sends in the [MovingMoneyCost.PRICE_WINDOW_DAYS] days up to the
 * group's day, of the same kind, from the same account, to the same recipient network where the
 * message names it (the counterparty institution), that carried a fee.
 *
 * Where the assumption fails, the estimate is wrong: a tariff that changed within the window (a
 * fee printed before a rise prices too low), and sends to another network or of another kind that
 * the messages do not tell apart (a different tariff entirely). The window keeps the first small;
 * matching account, kind and network keeps the second small; neither removes them, which is why
 * the result is worded "about".
 *
 * When no recent send was that large, the group is not priced and is counted in
 * [MovingMoneyCost.smallSendsUnpriced]. Sends are grouped by recipient and Nairobi day, and only
 * sends that each paid a fee are grouped, so the estimate never assumes a free send.
 */
fun movingMoneyCost(ctx: InsightContext): MovingMoneyCost {
    val c = ctx.currency
    val window = ctx.monthToDate
    val previousWindow = ctx.sameDays(ctx.month.minusMonths(1))
    fun feeLines(w: Window): List<FigureLine> =
        ctx.monthTotals(YearMonth.from(InsightContext.date(w.fromMs)))[c]?.fees?.lines.orEmpty()
            .filter { ctx.byKey.getValue(it.key).occurredAtMs in w } +
            ctx.feeChargesIn(w).map { it.line }
    val fees = feeLines(window)
    val chargeLines = ctx.feeChargesIn(window)
    val chargeKeys = chargeLines.map { it.entry.key }.toSet()
    val sentEntries = ctx.entries.filter { it.occurredAtMs in window && it.amount.currency == c && it.isMoneySent() && it.key !in chargeKeys }

    val printedFeeByKey = ctx.monthTotals(ctx.month)[c]?.fees?.lines.orEmpty().filter { ctx.byKey.getValue(it.key).occurredAtMs in window }.associateBy { it.key }
    val byKind = sentEntries.groupBy { it.account to it.kind }.map { (k, es) ->
        val kindFees = es.mapNotNull { printedFeeByKey[it.key] }
        val sentFig = Figure.of(c, es.map { FigureLine(it.key, it.amount) })
        val feeFig = Figure.of(c, kindFees)
        FeesByKind(k.first, k.second, feeFig, sentFig, bp(feeFig.total.minorUnits, sentFig.total.minorUnits))
    }.sortedWith(compareByDescending<FeesByKind> { it.fees.total.minorUnits }.thenBy { it.account }.thenBy { it.kind })

    fun paidFee(e: LedgerEntry) = e.fee != null && e.fee.currency == c && e.fee.minorUnits > 0
    fun schedule(e: LedgerEntry) = Triple(e.account, e.kind, e.counterpartyInstitution?.trim()?.uppercase())

    // The owner's own printed fees: per schedule, in time order.
    val observed = ctx.entries.filter { it.kind == EventKind.SEND_TO_PERSON && it.amount.currency == c && it.isMoneySent() && paidFee(it) }
        .groupBy { schedule(it) }
    fun price(e: LedgerEntry, day: LocalDate, amount: Long): LedgerEntry? {
        val byTime = observed[schedule(e)] ?: return null
        val fromMs = InsightContext.startMs(day.minusDays(MovingMoneyCost.PRICE_WINDOW_DAYS))
        val untilMs = InsightContext.startMs(day.plusDays(1))
        fun firstAtOrAfter(ms: Long): Int {
            var a = 0
            var b = byTime.size
            while (a < b) {
                val mid = (a + b) / 2
                if (byTime[mid].occurredAtMs >= ms) b = mid else a = mid + 1
            }
            return a
        }
        val sorted = byTime.subList(firstAtOrAfter(fromMs), firstAtOrAfter(untilMs))
            .sortedWith(compareBy<LedgerEntry> { it.amount.minorUnits }.thenBy { it.key.value })
        var lo = 0
        var hi = sorted.size
        while (lo < hi) {
            val m = (lo + hi) / 2
            if (sorted[m].amount.minorUnits >= amount) hi = m else lo = m + 1
        }
        // The lowest fee among sends of the amount or more; ties go to the smaller send, then the key.
        return sorted.subList(lo, sorted.size).minWithOrNull(compareBy<LedgerEntry> { it.fee!!.minorUnits })
    }

    var unpriced = 0
    val groups = sentEntries.filter { it.kind == EventKind.SEND_TO_PERSON && paidFee(it) && ctx.merchant(it) != null }
        .groupBy { Triple(ctx.merchant(it)!!, InsightContext.date(it.occurredAtMs), schedule(it)) }
        .filterValues { it.size >= 2 }
        .mapNotNull { (k, es) ->
            val combined = es.sumOf { it.amount.minorUnits }
            val ref = price(es.first(), k.second, combined)
            if (ref == null) {
                unpriced++
                return@mapNotNull null
            }
            val group = SmallSends(
                k.first, k.second,
                Figure.of(c, es.map { FigureLine(it.key, it.amount) }),
                Figure.of(c, es.map { FigureLine(it.key, it.fee!!) }),
                Figure.of(c, listOf(FigureLine(ref.key, ref.fee!!))),
            )
            group.takeIf { it.avoidable.minorUnits > 0 }
        }
        .sortedWith(compareByDescending<SmallSends> { it.avoidable.minorUnits }.thenBy { it.day }.thenBy { it.recipient })

    val previousFeeLines = feeLines(previousWindow)
    val previousCovered = ctx.covers(previousWindow)
    val feeFig = Figure.of(c, fees)
    val sentFig = Figure.of(c, sentEntries.map { FigureLine(it.key, it.amount) })
    return MovingMoneyCost(
        fees = feeFig,
        charges = ctx.figure(chargeLines),
        previousFees = Figure.of(c, previousFeeLines),
        previousCovered = previousCovered,
        sent = sentFig,
        feeShareBp = bp(feeFig.total.minorUnits, sentFig.total.minorUnits),
        byKind = byKind,
        smallSends = groups,
        smallSendsUnpriced = unpriced,
        basis = ctx.basisSnapshot(fees.size),
        basisPrevious = ctx.basisComparison(Comparison.SAME_DAYS_PREVIOUS_MONTH, fees.size + previousFeeLines.size, previousCovered),
    )
}
