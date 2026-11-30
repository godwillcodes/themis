package codes.godwill.themis.core.insights

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.categories.CategoryId
import codes.godwill.themis.core.categories.CategoryMemory
import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.core.categories.CounterpartyId
import codes.godwill.themis.core.categories.CounterpartyKind
import codes.godwill.themis.core.categories.categoryOf as categoriesCategoryOf
import codes.godwill.themis.core.engine.CurrencyTotals
import codes.godwill.themis.core.engine.Figure
import codes.godwill.themis.core.engine.FigureLine
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.totals
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** A message the parsers recognised as a failed attempt (a failed transaction, a wrong PIN). Carries no text. */
data class FailedAttempt(val message: MessageKey, val atMs: Long) {
    override fun toString(): String = "FailedAttempt(hidden)"
}

/**
 * The defaults for categories, merchants and people, all from the categories package, so the
 * insights and the category screens speak one vocabulary: category IDs are [CategoryTree] IDs, and
 * a merchant or person is its [CounterpartyId].
 */
object InsightDefaults {
    private val categorise: (LedgerEntry) -> CategoryId? = categoriesCategoryOf(CategoryMemory())

    /** The categories' own rules with nothing remembered from the owner yet. Always a [CategoryTree] ID. */
    fun categoryOf(entry: LedgerEntry): String? = categorise(entry)?.value

    /**
     * The counterparty's stable key ([CounterpartyId.value]): "m:" plus the merchant identity, or
     * "p:" plus a person's clean name and number. Null when the messages name nobody.
     */
    fun merchantOf(entry: LedgerEntry): String? = CounterpartyId.of(entry)?.value

    /** The categories' person rule: the counterparty is a person rather than a merchant. */
    fun isPerson(entry: LedgerEntry): Boolean = CounterpartyId.of(entry)?.kind == CounterpartyKind.PERSON
}

/**
 * Everything the insights read. [asOfMs] is "now", passed in because nothing here reads a clock;
 * entries after it are ignored. [notes] are the owner's notes by entry key: only whether an entry
 * has one is ever read, never the text. [failedAttempts] is null when the caller has no record of
 * failed attempts, and the "run of failed attempts" check then says it was skipped.
 */
class InsightInput(
    val ledger: Ledger,
    val asOfMs: Long,
    val categoryOf: (LedgerEntry) -> String? = InsightDefaults::categoryOf,
    val merchantOf: (LedgerEntry) -> String? = InsightDefaults::merchantOf,
    val isPerson: (LedgerEntry) -> Boolean = InsightDefaults::isPerson,
    val notes: Map<TransactionKey, String> = emptyMap(),
    val failedAttempts: List<FailedAttempt>? = null,
    /** The currency every calculation is in, except the foreign-currency one. */
    val currency: String = "KES",
) {
    override fun toString(): String = "InsightInput(hidden)"
}

/** A time window, from [fromMs] (included) to [untilMs] (excluded). */
data class Window(val fromMs: Long, val untilMs: Long) {
    operator fun contains(ms: Long): Boolean = ms >= fromMs && ms < untilMs

    override fun toString(): String = "Window(hidden)"
}

/** One line of spending: the entry it is on, the entry it is attributed to (a refund's original debit), and the line. */
internal class SpendLine(val entry: LedgerEntry, val attributed: LedgerEntry, val line: FigureLine) {
    val amount: Money get() = line.amount
    val atMs: Long get() = entry.occurredAtMs
}

/** Kinds that bring money in. The same set the engine's totals use. */
internal val INFLOW_KINDS = setOf(
    EventKind.RECEIPT, EventKind.ACCOUNT_CREDIT, EventKind.REVERSAL, EventKind.MERCHANT_REFUND, EventKind.EVIDENCE_RECEIVED,
)

internal const val DAY_MS = 24L * 60 * 60 * 1000

/**
 * The shared, precomputed view every calculation reads. Built once per run by [InsightContext.of].
 *
 * Spending is taken from the engine's [totals]: "money out" lines (spending plus pending card
 * holds) are spending, and refund lines are spending with the sign turned, attributed to the
 * debit each one undoes. So every insight agrees with the month screen.
 */
class InsightContext private constructor(val input: InsightInput) {
    val asOfMs: Long = input.asOfMs
    val currency: String = input.currency
    val asOfDate: LocalDate = date(asOfMs)
    val month: YearMonth = YearMonth.from(asOfDate)

    /** Entries up to now, in time order then key order, so the result does not depend on input order. */
    internal val entries: List<LedgerEntry> = input.ledger.entries.filter { it.occurredAtMs <= asOfMs }
        .sortedWith(compareBy<LedgerEntry> { it.occurredAtMs }.thenBy { it.key.value })

    /** Every entry by its key and by each of its aliases. */
    internal val byKey: Map<TransactionKey, LedgerEntry> = HashMap<TransactionKey, LedgerEntry>().also { map ->
        for (e in input.ledger.entries) {
            map[e.key] = e
            for (a in e.aliases) map.putIfAbsent(a, e)
        }
    }

    val historyStart: LocalDate? = entries.firstOrNull()?.let { date(it.occurredAtMs) }

    /** Days from the first entry to now, both counted. Zero with no history. */
    val daysOfHistory: Int = historyStart?.let { (ChronoUnit.DAYS.between(it, asOfDate) + 1).toInt() } ?: 0

    internal val historyStartMs: Long = historyStart?.let { startMs(it) } ?: asOfMs

    private val categoryCache = HashMap<TransactionKey, String?>()
    private val merchantCache = HashMap<TransactionKey, String?>()
    private val personCache = HashMap<TransactionKey, Boolean>()

    internal fun category(e: LedgerEntry): String? = categoryCache.getOrPut(e.key) { input.categoryOf(e) }
    internal fun topCategory(e: LedgerEntry): String? = category(e)?.substringBefore('.')
    internal fun merchant(e: LedgerEntry): String? = merchantCache.getOrPut(e.key) { input.merchantOf(e) }
    internal fun person(e: LedgerEntry): Boolean = personCache.getOrPut(e.key) { input.isPerson(e) }
    /**
     * A spending line that is itself a charge: its entry is categorised [CategoryTree.FEES] (the
     * categories package gives that category to a charge alert). Such a line is reported once, on
     * the fees figure of [movingMoneyCost], and is left out of where the money goes and what changed.
     */
    internal fun isFeeCharge(l: SpendLine): Boolean = topCategory(l.attributed) == CategoryTree.FEES.value

    internal fun hasNote(e: LedgerEntry): Boolean = e.key in input.notes || e.aliases.any { it in input.notes }

    private val monthTotalsCache = HashMap<YearMonth, Map<String, CurrencyTotals>>()
    private val entriesByMonth: Map<YearMonth, List<LedgerEntry>> = entries.groupBy { YearMonth.from(date(it.occurredAtMs)) }

    /** The engine's totals for [m], over entries up to now only, per currency. */
    internal fun monthTotals(m: YearMonth): Map<String, CurrencyTotals> = monthTotalsCache.getOrPut(m) {
        val sub = Ledger(entriesByMonth[m].orEmpty(), emptyList(), input.ledger.gaps, emptyList(), emptyList())
        totals(sub, m).byCurrency
    }

    /** Gross spending in every currency, in time order: the "money out" lines of every month. */
    internal val spendingAllCurrencies: List<SpendLine> = entriesByMonth.keys.sorted().flatMap { m ->
        monthTotals(m).values.flatMap { t -> t.moneyOut.lines.map { SpendLine(byKey.getValue(it.key), byKey.getValue(it.key), it) } }
    }.sortedWith(compareBy<SpendLine> { it.atMs }.thenBy { it.entry.key.value })

    /** Gross spending in [currency], in time order. */
    internal val spending: List<SpendLine> = spendingAllCurrencies.filter { it.amount.currency == currency }

    /** Refunds in [currency] as negative lines, attributed to the debit each undoes where it is known. */
    internal val refunds: List<SpendLine> = entriesByMonth.keys.sorted().flatMap { m ->
        monthTotals(m)[currency]?.refunds?.lines.orEmpty().map { line ->
            val e = byKey.getValue(line.key)
            SpendLine(e, e.refundOf?.let { byKey[it] } ?: e, FigureLine(line.key, -line.amount))
        }
    }.sortedWith(compareBy<SpendLine> { it.atMs }.thenBy { it.entry.key.value })

    /** Gross spending lines in [w]. */
    internal fun grossIn(w: Window): List<SpendLine> = spending.filter { it.atMs in w }

    /** Net spending lines in [w]: gross spending, plus refunds as negative lines. */
    internal fun netIn(w: Window): List<SpendLine> =
        (spending.filter { it.atMs in w } + refunds.filter { it.atMs in w })
            .sortedWith(compareBy<SpendLine> { it.atMs }.thenBy { it.entry.key.value })

    /** Net spending lines in [w] without the charges (see [isFeeCharge]): what where-it-goes and what-changed divide up. */
    internal fun netSpendingIn(w: Window): List<SpendLine> = netIn(w).filter { !isFeeCharge(it) }

    /** The charges among net spending in [w] (see [isFeeCharge]): the part of the fees figure that is not a printed fee. */
    internal fun feeChargesIn(w: Window): List<SpendLine> = netIn(w).filter { isFeeCharge(it) }

    internal fun figure(lines: List<SpendLine>): Figure = Figure.of(currency, lines.map { it.line })
    internal fun figureOfLines(lines: List<FigureLine>): Figure = Figure.of(currency, lines)

    /** This month so far: from the start of the month to now. */
    val monthToDate: Window = Window(startMs(month.atDay(1)), asOfMs + 1)

    /**
     * The same days of month [m] as this month so far, so a part month is compared like for like:
     * from the start of [m] for as long as this month has run, cut at the end of [m]. On the last
     * day of this month the whole of [m] is used, so a finished month compares with a finished month.
     */
    fun sameDays(m: YearMonth): Window {
        val start = startMs(m.atDay(1))
        val end = startMs(m.plusMonths(1).atDay(1))
        if (asOfDate == month.atEndOfMonth()) return Window(start, end)
        val elapsed = asOfMs + 1 - monthToDate.fromMs
        return Window(start, minOf(start + elapsed, end))
    }

    /** True when the history reaches back to the start of [w], so nothing in it can be missing for want of history. */
    fun covers(w: Window): Boolean = historyStart != null && historyStartMs <= w.fromMs

    internal fun basisComparison(comparison: Comparison, entries: Int, covered: Boolean) =
        Basis(comparison, daysOfHistory, entries, ConfidenceRules.comparison(daysOfHistory, entries, covered))

    internal fun basisPattern(comparison: Comparison, entries: Int) =
        Basis(comparison, daysOfHistory, entries, ConfidenceRules.pattern(daysOfHistory, entries))

    internal fun basisSnapshot(entries: Int) =
        Basis(Comparison.NONE, daysOfHistory, entries, ConfidenceRules.snapshot(entries, covers(monthToDate)))

    companion object {
        fun of(input: InsightInput): InsightContext = InsightContext(input)

        /** The Nairobi date and time of an instant. */
        fun local(ms: Long): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), NAIROBI)

        fun date(ms: Long): LocalDate = local(ms).toLocalDate()

        /** The first millisecond of a Nairobi date. */
        fun startMs(d: LocalDate): Long = d.atStartOfDay(NAIROBI).toInstant().toEpochMilli()
    }
}
