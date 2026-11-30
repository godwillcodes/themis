package codes.godwill.themis.core.categories

import codes.godwill.themis.core.Money
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment

/** One merchant or person with uncategorised spending, for the first-run pass. Hides who it is. */
data class FirstRunGroup(
    val counterparty: CounterpartyId,
    /** The uncategorised spending entries, oldest first. */
    val entries: List<TransactionKey>,
    val total: Money,
    val suggestions: List<CategoryId>,
) {
    override fun toString(): String = "FirstRunGroup(${counterparty.kind}, entries=${entries.size}, total=$total)"
}

/**
 * The first-run pass through history: uncategorised spending in one currency, grouped by merchant
 * and person, biggest total first, so that labelling the first twenty covers most of it.
 *
 * Spending is every SPENDING entry's amount in [currency] (fees are their own line and excluded).
 * Entries that name nobody cannot be labelled as a group, so they are kept apart in [unnamed].
 * A person printed with a number on some entries and without on others is one group when that is
 * unambiguous ([CounterpartyId.unifiedWith] over the people in the pass).
 */
data class FirstRunPlan(
    val currency: String,
    val spending: Money,
    /** Spending already categorised by the rules or the owner. */
    val categorised: Money,
    val groups: List<FirstRunGroup>,
    val unnamed: List<TransactionKey>,
    val unnamedTotal: Money,
) {
    /**
     * The share of spending, in basis points (10000 is all of it), that has a category once the
     * owner labels the first [n] groups. With no spending it is 10000.
     */
    fun coverageAfter(n: Int): Int {
        if (spending.minorUnits == 0L) return FULL
        val labelled = groups.take(n.coerceAtLeast(0)).fold(categorised.minorUnits) { sum, g -> Math.addExact(sum, g.total.minorUnits) }
        return (Math.multiplyExact(labelled, FULL.toLong()) / spending.minorUnits).toInt()
    }

    override fun toString(): String = "FirstRunPlan(currency=$currency, groups=${groups.size}, unnamed=${unnamed.size})"

    private companion object {
        const val FULL = 10_000
    }
}

/** Builds the [FirstRunPlan] for [entries] (a whole ledger) under the owner's [memory]. Pure. */
fun firstRunPlan(entries: List<LedgerEntry>, memory: CategoryMemory, currency: String = "KES"): FirstRunPlan {
    val zero = Money(0, currency)
    var spending = zero
    var categorised = zero
    var unnamedTotal = zero
    val unnamed = mutableListOf<TransactionKey>()
    val grouped = LinkedHashMap<CounterpartyId, MutableList<Pair<LedgerEntry, CategoryResult>>>()
    for (entry in entries.sortedWith(compareBy<LedgerEntry> { it.occurredAtMs }.thenBy { it.key.value })) {
        if (entry.treatment != Treatment.SPENDING || entry.amount.currency != currency) continue
        spending += entry.amount
        val result = categorise(entry, memory)
        when {
            result.category != null -> categorised += entry.amount
            result.counterparty == null -> { unnamed += entry.key; unnamedTotal += entry.amount }
            else -> grouped.getOrPut(result.counterparty) { mutableListOf() } += entry to result
        }
    }
    val people = grouped.keys.filter { it.kind == CounterpartyKind.PERSON }
    if (people.isNotEmpty()) {
        val merged = LinkedHashMap<CounterpartyId, MutableList<Pair<LedgerEntry, CategoryResult>>>()
        for ((counterparty, items) in grouped) {
            // Only a name-only group joins the one numbered group with its name; numbered groups stay as they are.
            val into = if (counterparty.personDigits.isEmpty()) counterparty.unifiedWith(people - counterparty) else counterparty
            merged.getOrPut(into) { mutableListOf() } += items
        }
        for (items in merged.values) items.sortWith(compareBy<Pair<LedgerEntry, CategoryResult>> { it.first.occurredAtMs }.thenBy { it.first.key.value })
        grouped.clear()
        grouped.putAll(merged)
    }
    val groups = grouped.map { (counterparty, items) ->
        FirstRunGroup(
            counterparty = counterparty,
            entries = items.map { it.first.key },
            total = items.fold(zero) { sum, (e, _) -> sum + e.amount },
            suggestions = items.first().second.suggestions,
        )
    }.sortedWith(
        compareByDescending<FirstRunGroup> { it.total.minorUnits }.thenByDescending { it.entries.size }.thenBy { it.counterparty.value },
    )
    return FirstRunPlan(currency, spending, categorised, groups, unnamed, unnamedTotal)
}
