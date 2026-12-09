package codes.godwill.themis.core.income

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.engine.totals
import codes.godwill.themis.core.engine.totalsBetween
import java.time.YearMonth

/**
 * Where the money came from: one span's income, grouped by who paid it.
 *
 * Built from the engine's own "money in" figure ([codes.godwill.themis.core.engine.CurrencyTotals.moneyIn]),
 * so it is exactly the INCOME entries of the span: moves between the owner's own accounts (confirmed
 * or probable), refunds, loans and money not yet arrived are never in it. [total] is always the sum
 * of [sources] and [unnamed], and equals the month screen's money-in figure.
 *
 * The payer is the name printed in the messages ([IncomeSources.payerOf]). Income whose messages print no
 * payer (an Absa credit alert with no PesaLink or M-PESA notice beside it) is never given an
 * invented one: it is the [unnamed] line.
 *
 * Pure: no clock, no I/O, no logging. For the AI tools, insights and screens alike.
 */
data class IncomeSourcesView(
    val currency: String,
    /** All income in the span: the sum of every source and the unnamed line. */
    val total: Money,
    /** One line per payer, largest first (then by name, so the order is stable). */
    val sources: List<IncomeSource>,
    /** Income whose messages name no payer; null when there is none. */
    val unnamed: IncomeSource?,
) {
    init {
        val sum = (sources + listOfNotNull(unnamed)).fold(Money(0, currency)) { a, s -> a + s.total }
        require(sum == total) { "Income sources add up to the income total." }
        require(unnamed == null || unnamed.payer == null) { "The unnamed line has no payer." }
        require(sources.all { it.payer != null }) { "A named source has a payer." }
    }

    /** Every line, named ones first, then the unnamed one. */
    val lines: List<IncomeSource> get() = sources + listOfNotNull(unnamed)

    val isEmpty: Boolean get() = total.minorUnits == 0L

    override fun toString(): String = "IncomeSourcesView(${sources.size} payers, unnamed=${unnamed != null})"
}

/**
 * One payer's income in the span. [payer] is the name as printed (the most common spelling across
 * its entries), or null on the unnamed line. Show it with the app's display-name rules.
 */
data class IncomeSource(
    val payer: String?,
    val total: Money,
    /** The entries behind [total], in time order. Each is one INCOME entry. */
    val entries: List<TransactionKey>,
) {
    val count: Int get() = entries.size

    override fun toString(): String = "IncomeSource(named=${payer != null}, count=$count)"
}

object IncomeSources {

    /** Kinds whose counterparty is the one who paid. */
    private val PAID_IN = setOf(EventKind.RECEIPT, EventKind.ACCOUNT_CREDIT)

    /** Titles printed before a name ("MR JOHN EXAMPLE"), dropped when grouping so both spellings meet. */
    private val TITLES = setOf("MR", "MRS", "MS", "MISS", "DR")

    /**
     * The printed payer of [entry], or null when its messages name none. Only money paid in (an
     * Airtel Money receipt, an Absa credit with its PesaLink or M-PESA notice) has a payer; the
     * name is exactly as printed, never inferred.
     */
    fun payerOf(entry: LedgerEntry): String? =
        entry.counterpartyName?.trim()?.takeIf { entry.kind in PAID_IN && it.isNotEmpty() && it.any(Char::isLetter) }

    /**
     * The grouping key for a payer: upper case, letters and digits only, single spaces, any leading
     * title dropped. "Acme Limited", "ACME  LIMITED" and "ACME LIMITED." are one payer.
     */
    fun payerKey(name: String): String {
        val words = name.uppercase().split(Regex("[^\\p{L}\\p{N}&]+")).filter { it.isNotEmpty() }
        val trimmed = if (words.size > 1 && words.first() in TITLES) words.drop(1) else words
        return trimmed.joinToString(" ")
    }

    /** One month's income by payer, in Nairobi time, in [currency]. */
    fun forMonth(ledger: Ledger, month: YearMonth, currency: String = "KES"): IncomeSourcesView =
        of(ledger, totals(ledger, month).byCurrency[currency]?.moneyIn?.lines?.map { it.key to it.amount }.orEmpty(), currency)

    /** Income by payer for any span: [fromMs] included, [untilMs] excluded. */
    fun between(ledger: Ledger, fromMs: Long, untilMs: Long, currency: String = "KES"): IncomeSourcesView =
        of(ledger, totalsBetween(ledger, fromMs, untilMs)[currency]?.moneyIn?.lines?.map { it.key to it.amount }.orEmpty(), currency)

    /**
     * Income by payer for lines already taken from a money-in figure (the insights' month flow, say),
     * so the view adds up to exactly that figure. Every line must be an INCOME entry of [ledger].
     */
    fun ofLines(ledger: Ledger, lines: List<Pair<TransactionKey, Money>>, currency: String): IncomeSourcesView = of(ledger, lines, currency)

    private fun of(ledger: Ledger, lines: List<Pair<TransactionKey, Money>>, currency: String): IncomeSourcesView {
        val byKey = ledger.entries.associateBy { it.key }
        val named = LinkedHashMap<String, MutableList<Pair<LedgerEntry, Money>>>()
        val unnamed = mutableListOf<Pair<LedgerEntry, Money>>()
        for ((key, amount) in lines) {
            val entry = byKey[key] ?: continue
            check(entry.treatment == Treatment.INCOME) { "Money in is income only." }
            val payer = payerOf(entry)
            val k = payer?.let(::payerKey)?.takeIf { it.isNotEmpty() }
            if (k == null) unnamed += entry to amount else named.getOrPut(k) { mutableListOf() } += entry to amount
        }
        fun source(payer: String?, items: List<Pair<LedgerEntry, Money>>) = IncomeSource(
            payer = payer,
            total = items.fold(Money(0, currency)) { a, (_, m) -> a + m },
            entries = items.sortedWith(compareBy({ it.first.occurredAtMs }, { it.first.key.value })).map { it.first.key },
        )
        val sources = named.map { (_, items) ->
            // The spelling printed most often; ties go to the alphabetically first, so it is stable.
            val spelling = items.mapNotNull { payerOf(it.first) }.groupingBy { it }.eachCount().entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).first().key
            source(spelling, items)
        }.sortedWith(compareByDescending<IncomeSource> { it.total.minorUnits }.thenBy { payerKey(it.payer!!) })
        val rest = unnamed.takeIf { it.isNotEmpty() }?.let { source(null, it) }
        val total = (sources + listOfNotNull(rest)).fold(Money(0, currency)) { a, s -> a + s.total }
        return IncomeSourcesView(currency, total, sources, rest)
    }
}
