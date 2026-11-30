package codes.godwill.themis.data.db

import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.categories.CategoryId
import codes.godwill.themis.core.categories.CategoryMemory
import codes.godwill.themis.core.categories.CounterpartyId
import codes.godwill.themis.core.categories.CounterpartyKind
import codes.godwill.themis.core.categories.MoneyDirection
import codes.godwill.themis.core.categories.OwnCategories
import codes.godwill.themis.core.categories.OwnCategoryEdit
import codes.godwill.themis.core.categories.OwnCategorySet
import codes.godwill.themis.core.categories.PersonAnswer
import codes.godwill.themis.core.categories.PersonKey
import codes.godwill.themis.core.categories.PersonMode
import codes.godwill.themis.core.categories.PromptHistory

/*
 * The owner's category memory and prompt record, as the core takes them, built from the
 * append-only tables. Rows are in insertion order (their AUTOINCREMENT id), so the latest row for
 * a key wins. Category text goes through OwnCategorySet.resolve: an ID from the app's earlier
 * starter list is read as its successor (CategoryTree.resolve), an active own category as itself,
 * and text that is neither (a deleted own category included) is left out (never guessed). A row whose key cannot be read is skipped, never a reason to fail.
 */

/** A stored transaction key, or null when the text is not one. */
internal fun txKeyOrNull(value: String): TransactionKey? = runCatching { TransactionKey.restore(value) }.getOrNull()

/** A stored counterparty of [kind], or null when the text is not one. */
internal fun counterpartyOrNull(value: String, kind: CounterpartyKind): CounterpartyId? {
    val prefix = if (kind == CounterpartyKind.MERCHANT) "m:" else "p:"
    if (!value.startsWith(prefix) || value.length <= prefix.length) return null
    return CounterpartyId(value).takeIf { it.kind == kind }
}

internal fun personKeyOrNull(person: String?, direction: String?): PersonKey? {
    val id = person?.let { counterpartyOrNull(it, CounterpartyKind.PERSON) } ?: return null
    val dir = MoneyDirection.entries.firstOrNull { it.name == direction } ?: return null
    return PersonKey(id, dir)
}

/**
 * The memory the categoriser reads. [aliases] maps an entry's earlier keys to its current one,
 * so a per-entry category set under an earlier key and one set under the current key are one
 * answer, and the later wins (as for every other edit, see OwnerEdits).
 */
fun categoryMemory(
    entryCategories: List<CategoryEditRow>,
    merchants: List<MerchantAnswerRow>,
    people: List<PersonAnswerRow>,
    history: List<AnswerHistoryRow>,
    aliases: List<LedgerEntryAliasRow> = emptyList(),
    own: OwnCategorySet = OwnCategorySet.EMPTY,
): CategoryMemory {
    val resolve = own::resolve
    val current: Map<String, String> = aliases.groupBy { it.aliasKey }.mapValues { (_, rows) -> rows.minOf { it.txKey } }

    val entries = LinkedHashMap<String, CategoryId?>()
    for (row in entryCategories) {
        val key = current[row.txKey] ?: row.txKey
        entries.remove(key)
        entries[key] = row.category?.let(resolve)
    }

    val merchantAnswers = LinkedHashMap<CounterpartyId, CategoryId?>()
    for (row in merchants) {
        val id = counterpartyOrNull(row.counterparty, CounterpartyKind.MERCHANT) ?: continue
        merchantAnswers[id] = row.category?.let(resolve)
    }

    val personAnswers = LinkedHashMap<PersonKey, PersonAnswer>()
    for (row in people) {
        val key = personKeyOrNull(row.person, row.direction) ?: continue
        val mode = PersonMode.entries.firstOrNull { it.name == row.mode } ?: continue
        val category = row.category?.let(resolve)
        // "Always this" with no category it can apply is no answer at all.
        if (mode == PersonMode.ALWAYS_THIS && category == null) personAnswers.remove(key) else personAnswers[key] = PersonAnswer(category, mode)
    }

    val counts = LinkedHashMap<CounterpartyId, MutableMap<CategoryId, Int>>()
    for (row in history) {
        val id = counterpartyOrNull(row.counterparty, CounterpartyKind.MERCHANT)
            ?: counterpartyOrNull(row.counterparty, CounterpartyKind.PERSON) ?: continue
        val category = resolve(row.category) ?: continue
        val forId = counts.getOrPut(id) { LinkedHashMap() }
        forId[category] = (forId[category] ?: 0) + 1
    }

    return CategoryMemory(
        entries = entries.mapNotNull { (k, v) -> v?.let { c -> txKeyOrNull(k)?.let { it to c } } }.toMap(),
        merchants = merchantAnswers.mapNotNull { (k, v) -> v?.let { k to it } }.toMap(),
        people = personAnswers,
        history = counts,
    )
}

/** The record of what was asked, as the core's [PromptHistory]. */
fun promptHistory(rows: List<PromptRow>): PromptHistory {
    val entries = LinkedHashSet<TransactionKey>()
    val merchants = LinkedHashSet<CounterpartyId>()
    val people = LinkedHashSet<PersonKey>()
    for (row in rows) {
        txKeyOrNull(row.txKey)?.let { entries += it }
        row.merchant?.let { counterpartyOrNull(it, CounterpartyKind.MERCHANT) }?.let { merchants += it }
        personKeyOrNull(row.person, row.personDirection)?.let { people += it }
    }
    return PromptHistory(counterparties = merchants, entries = entries, people = people)
}

/** The owner's own categories as of the latest of [rows] (stored order). */
fun ownCategorySet(rows: List<OwnCategoryRow>): OwnCategorySet =
    OwnCategories.fold(rows.map { OwnCategoryEdit(it.categoryId, it.name, it.madeAtMs) })
