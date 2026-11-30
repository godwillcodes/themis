package codes.godwill.themis.core.engine

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.TransactionKey
import java.time.Instant
import java.time.YearMonth

/** One amount behind a figure: the entry it comes from, and how much of the figure it is. */
data class FigureLine(val key: TransactionKey, val amount: Money)

/**
 * One figure in a month's totals, with the lines behind it. [total] is always the sum of the
 * lines' amounts, so every figure can be traced to the entries that make it up.
 */
data class Figure(val total: Money, val lines: List<FigureLine>) {
    init {
        require(lines.all { it.amount.currency == total.currency }) { "A figure is in one currency." }
        require(lines.fold(Money(0, total.currency)) { a, l -> a + l.amount } == total) { "A figure is the sum of its lines." }
    }

    companion object {
        fun of(currency: String, lines: List<FigureLine>): Figure =
            Figure(lines.fold(Money(0, currency)) { a, l -> a + l.amount }, lines)
    }
}

/**
 * A month's totals in one currency. Every figure is positive except [unexplainedBalanceChange].
 * Each line is an entry's amount, except in [fees] (the entry's fee) and in
 * [unexplainedBalanceChange] (a gap's difference, on the entry after the gap).
 */
data class CurrencyTotals(
    val currency: String,
    /** INCOME. */
    val moneyIn: Figure,
    /** SPENDING, plus pending holds, which count provisionally (they are also listed in [pendingHolds]). */
    val moneyOut: Figure,
    /** The fee of every entry in the month, whatever its treatment, except unsettled holds. */
    val fees: Figure,
    /** TRANSFER entries that left an account. Not in money in or out. */
    val transfersOut: Figure,
    /** TRANSFER entries that arrived in an account. Not in money in or out. */
    val transfersIn: Figure,
    /** PROBABLE_TRANSFER entries that left an account. Not in money in or out until the owner decides. */
    val probableTransfersOut: Figure,
    /** PROBABLE_TRANSFER entries that arrived. Not in money in or out until the owner decides. */
    val probableTransfersIn: Figure,
    /** Money-out PENDING_HOLD entries. Already counted in [moneyOut]. */
    val pendingHolds: Figure,
    /** Money-in PENDING_HOLD entries: money not yet arrived, so never in [moneyIn]. */
    val pendingIncoming: Figure,
    /** REFUND entries, booked in this month against the category of the debit each undoes. */
    val refunds: Figure,
    /** UNCATEGORISED_REFUND entries: their own line, never income. */
    val uncategorisedRefunds: Figure,
    /** DEBT_REPAYMENT entries. Never spending. */
    val debtRepaid: Figure,
    /** DEBT_DISBURSEMENT entries. Never income. */
    val debtReceived: Figure,
    /** The sum of balance gap differences in the month: money that moved with no message to say why. */
    val unexplainedBalanceChange: Figure,
) {
    /** Every figure, by name, for checks and reports. */
    fun figures(): Map<String, Figure> = linkedMapOf(
        "moneyIn" to moneyIn, "moneyOut" to moneyOut, "fees" to fees,
        "transfersOut" to transfersOut, "transfersIn" to transfersIn,
        "probableTransfersOut" to probableTransfersOut, "probableTransfersIn" to probableTransfersIn,
        "pendingHolds" to pendingHolds, "pendingIncoming" to pendingIncoming,
        "refunds" to refunds, "uncategorisedRefunds" to uncategorisedRefunds,
        "debtRepaid" to debtRepaid, "debtReceived" to debtReceived,
        "unexplainedBalanceChange" to unexplainedBalanceChange,
    )
}

/** A month's totals, per currency, keyed and sorted by currency code. */
data class MonthTotals(val month: YearMonth, val byCurrency: Map<String, CurrencyTotals>)

private fun monthOf(ms: Long): YearMonth = YearMonth.from(Instant.ofEpochMilli(ms).atZone(NAIROBI))

private val INFLOWS = setOf(
    EventKind.RECEIPT, EventKind.ACCOUNT_CREDIT, EventKind.REVERSAL, EventKind.MERCHANT_REFUND, EventKind.EVIDENCE_RECEIVED,
)

/**
 * The totals for one month, in Nairobi time. Pure: reads only the ledger. An entry belongs to
 * the month of its time; a gap to the month of the entry after it.
 */
fun totals(ledger: Ledger, month: YearMonth): MonthTotals =
    MonthTotals(month, totalsWhere(ledger) { monthOf(it) == month })

/**
 * The same totals for any span of time: every entry whose time is in [fromMs] (included) to
 * [untilMs] (excluded), and every gap whose later entry is. Keyed and sorted by currency code.
 */
fun totalsBetween(ledger: Ledger, fromMs: Long, untilMs: Long): Map<String, CurrencyTotals> =
    totalsWhere(ledger) { it >= fromMs && it < untilMs }

private fun totalsWhere(ledger: Ledger, inSpan: (Long) -> Boolean): Map<String, CurrencyTotals> {
    val inMonth = ledger.entries.filter { inSpan(it.occurredAtMs) }
    val byKey = ledger.entries.associateBy { it.key }
    val gaps = ledger.gaps.filter { g -> byKey[g.before]?.let { inSpan(it.occurredAtMs) } == true }

    val currencies = (inMonth.map { it.amount.currency } + inMonth.mapNotNull { it.fee?.currency } + gaps.map { it.difference.currency })
        .toSortedSet()
    val result = sortedMapOf<String, CurrencyTotals>()
    for (c in currencies) {
        val entries = inMonth.filter { it.amount.currency == c }
        fun figure(pick: (LedgerEntry) -> Boolean) = Figure.of(c, entries.filter(pick).map { FigureLine(it.key, it.amount) })
        val inflow: (LedgerEntry) -> Boolean = { it.kind in INFLOWS }
        result[c] = CurrencyTotals(
            currency = c,
            moneyIn = figure { it.treatment == Treatment.INCOME },
            moneyOut = figure { it.treatment == Treatment.SPENDING || (it.treatment == Treatment.PENDING_HOLD && !inflow(it)) },
            fees = Figure.of(
                c,
                inMonth.filter { it.treatment != Treatment.UNSETTLED_HOLD && it.fee?.currency == c && (it.fee?.minorUnits ?: 0L) != 0L }
                    .map { FigureLine(it.key, it.fee!!) },
            ),
            transfersOut = figure { it.treatment == Treatment.TRANSFER && !inflow(it) },
            transfersIn = figure { it.treatment == Treatment.TRANSFER && inflow(it) },
            probableTransfersOut = figure { it.treatment == Treatment.PROBABLE_TRANSFER && !inflow(it) },
            probableTransfersIn = figure { it.treatment == Treatment.PROBABLE_TRANSFER && inflow(it) },
            pendingHolds = figure { it.treatment == Treatment.PENDING_HOLD && !inflow(it) },
            pendingIncoming = figure { it.treatment == Treatment.PENDING_HOLD && inflow(it) },
            refunds = figure { it.treatment == Treatment.REFUND },
            uncategorisedRefunds = figure { it.treatment == Treatment.UNCATEGORISED_REFUND },
            debtRepaid = figure { it.treatment == Treatment.DEBT_REPAYMENT },
            debtReceived = figure { it.treatment == Treatment.DEBT_DISBURSEMENT },
            unexplainedBalanceChange = Figure.of(c, gaps.filter { it.difference.currency == c }.map { FigureLine(it.before, it.difference) }),
        )
    }
    return result
}
