package codes.godwill.themis.data

import androidx.room.withTransaction
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.balances.BALANCE_ACCOUNTS
import codes.godwill.themis.core.categories.CategoryId
import codes.godwill.themis.core.categories.CounterpartyId
import codes.godwill.themis.core.categories.CounterpartyKind
import codes.godwill.themis.core.categories.MoneyDirection
import codes.godwill.themis.core.categories.PersonKey
import codes.godwill.themis.core.categories.PersonMode
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.data.db.BalanceAnchorRow
import codes.godwill.themis.data.db.MerchantAnswerRow
import codes.godwill.themis.data.db.MetaRow
import codes.godwill.themis.data.db.PersonAnswerRow
import codes.godwill.themis.data.db.ThemisDatabase
import codes.godwill.themis.data.db.latestTransferAnswers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * The edits the AI chat makes, and what each one replaced so it can be undone. A thin layer over
 * [LedgerRepository] and [CategoryStore], the repositories the screens use: every change is a new
 * row in the same append-only tables (the one exception: undoing a balance the chat recorded takes
 * that one row away). Nothing here deletes an entry, reads a message or touches a key.
 */
class ChatEdits(
    private val db: ThemisDatabase,
    private val repository: LedgerRepository,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val categories: CategoryStore get() = repository.categories

    // ---- What is there now ----------------------------------------------------------------------

    /**
     * The ledger and the category memory, read once: a change to two hundred entries looks each up
     * here instead of loading the whole ledger again for every one.
     */
    class Now(val ledger: codes.godwill.themis.core.engine.Ledger, val memory: codes.godwill.themis.core.categories.CategoryMemory) {
        private val byKey = HashMap<TransactionKey, LedgerEntry>().also { m ->
            ledger.entries.forEach { m[it.key] = it }
            ledger.entries.forEach { e -> e.aliases.forEach { m.putIfAbsent(it, e) } }
        }

        fun entry(key: TransactionKey): LedgerEntry? = byKey[key]

        /** The category set on this entry alone, or null when none. */
        fun override(entry: LedgerEntry): String? =
            (memory.entries[entry.key] ?: entry.aliases.sortedBy { it.value }.firstNotNullOfOrNull { memory.entries[it] })?.value

        fun merchantRule(counterparty: String): String? = memory.merchants[CounterpartyId(counterparty)]?.value

        fun personRule(person: String, direction: String): Pair<String, String?>? =
            memory.people[PersonKey(CounterpartyId(person), MoneyDirection.valueOf(direction))]?.let { it.mode.name to it.category?.value }

        /** True when any entry or rule has [category] now. */
        fun uses(category: String): Boolean = memory.entries.values.any { it.value == category } ||
            memory.merchants.values.any { it.value == category } || memory.people.values.any { it.category?.value == category }
    }

    suspend fun now(): Now = Now(categories.currentLedger(), categories.currentMemory())

    suspend fun entryNow(key: TransactionKey): LedgerEntry? = categories.currentLedger().entries.firstOrNull { it.key == key || key in it.aliases }

    /** The category the owner (or the chat) set on this entry alone, or null when none. */
    suspend fun entryOverride(entry: LedgerEntry): String? = categories.currentMemory().let { m ->
        m.entries[entry.key] ?: entry.aliases.sortedBy { it.value }.firstNotNullOfOrNull { m.entries[it] }
    }?.value

    suspend fun merchantRule(counterparty: String): String? =
        categories.currentMemory().merchants[CounterpartyId(counterparty)]?.value

    /** A person's answer in one direction: its mode and category, or null when there is none. */
    suspend fun personRule(person: String, direction: String): Pair<String, String?>? =
        categories.currentMemory().people[PersonKey(CounterpartyId(person), MoneyDirection.valueOf(direction))]?.let { it.mode.name to it.category?.value }

    suspend fun note(entry: LedgerEntry): String? = repository.edits().first().forEntry(entry).note

    suspend fun transferMark(entry: LedgerEntry): Boolean? = repository.edits().first().forEntry(entry).markedAsTransfer

    suspend fun dismissed(reviewId: String): Boolean = repository.edits().first().isDismissed(reviewId)

    suspend fun alias(counterparty: String): String? = db.status().meta(ALIAS + counterparty)

    /** Every display name, by counterparty id. */
    fun aliases(): Flow<Map<String, String>> = db.status().aliases().map { rows -> rows.associate { it.name.removePrefix(ALIAS) to it.value } }

    suspend fun currentAliases(): Map<String, String> = db.status().allAliases().associate { it.name.removePrefix(ALIAS) to it.value }

    // ---- Changes ---------------------------------------------------------------------------------

    /** Sets (or with null, clears) the category of these entries alone. Their "what was this for?" prompts go away. */
    suspend fun setEntryCategories(keys: List<TransactionKey>, category: String?) {
        db.withTransaction { keys.forEach { repository.setCategory(it, category) } }
        if (category != null) repository.labelled(keys)
    }

    suspend fun setMerchantRule(counterparty: String, category: String?) =
        db.memory().insert(MerchantAnswerRow(counterparty = counterparty, category = category, madeAtMs = clock()))

    /** "Always this" for a person in one direction; [mode] null with [category] null removes the answer. */
    suspend fun setPersonRule(person: String, direction: String, mode: String?, category: String?) =
        db.memory().insert(
            PersonAnswerRow(person = person, direction = direction, mode = mode ?: PersonMode.ALWAYS_THIS.name, category = category, madeAtMs = clock()),
        )

    suspend fun setNote(key: TransactionKey, note: String?) = repository.setNote(key, note)

    /** One rebuild for every entry that gets the same mark. */
    suspend fun setTransferMarks(marks: Map<TransactionKey, Boolean?>) {
        marks.entries.groupBy({ it.value }, { it.key }).forEach { (mark, keys) -> repository.markTransfers(keys, mark) }
    }

    /**
     * Confirms [out] and [into] as one move between the owner's accounts, the way the review screen
     * does (an owner-confirmed pair: a debit larger than what arrived keeps the difference as a fee).
     */
    suspend fun confirmTransferPair(out: TransactionKey, into: TransactionKey) = repository.confirmTransferLink(out, into, true)

    /**
     * [confirmTransferPair], with the marks on [clearMarks] taken back in the same transaction and
     * one rebuild: a failure part-way never leaves the owner's marks gone and the pair unconfirmed.
     */
    suspend fun confirmTransferPair(out: TransactionKey, into: TransactionKey, clearMarks: List<TransactionKey>) =
        repository.confirmTransferLinkClearingMarks(out, into, clearMarks)

    suspend fun withdrawTransferPair(out: TransactionKey, into: TransactionKey) = repository.withdrawTransferLink(out, into)

    /** Gives [confirmed] as the answer on the pair again (an Undo putting back the owner's earlier answer). */
    suspend fun answerTransferPair(out: TransactionKey, into: TransactionKey, confirmed: Boolean) = repository.confirmTransferLink(out, into, confirmed)

    /**
     * The latest answer on the pair, in either order: true one transfer, false not a transfer, null
     * none. An answer stored under a key either entry was known by before a rescan counts too, and
     * the answer given last wins whichever keys it was given under. [state]: the ledger already
     * read, if the caller has it.
     */
    suspend fun transferAnswer(out: TransactionKey, into: TransactionKey, state: Now? = null): Boolean? {
        val answers = latestTransferAnswers(db.edits().allLinks())
        val now = state ?: now()
        fun c(k: String) = runCatching { TransactionKey.restore(k) }.getOrNull()?.let { now.entry(it)?.key ?: it }
        val pair = setOf(now.entry(out)?.key ?: out, now.entry(into)?.key ?: into)
        return answers.lastOrNull { setOf(c(it.fromKey), c(it.toKey)) == pair }?.confirmed
    }

    /**
     * "That was a ride", stored the way the ride question's Yes stores it (in the app and on the
     * notification): for a person with no standing answer, the payment gets ride-hailing and the
     * person is asked each time from now on (a driver is rarely the same twice). A person with a
     * standing answer keeps it, and a business or nameless payment gets the category on its own.
     * Either way the payment's "what was this for?" prompt goes. All in one transaction: a Stop or
     * a crash never leaves half the rides labelled. Returns the people who got "ask each time"
     * from this (they had no answer before), so an Undo can take that answer away again.
     */
    suspend fun markRides(keys: List<TransactionKey>): List<PersonKey> {
        val labelled = LinkedHashSet<TransactionKey>()
        val asked = LinkedHashSet<PersonKey>()
        db.withTransaction {
            val memory = categories.currentMemory()
            val ledger = categories.currentLedger()
            val byKey = HashMap<TransactionKey, LedgerEntry>().also { m -> ledger.entries.forEach { e -> m[e.key] = e; e.aliases.forEach { m.putIfAbsent(it, e) } } }
            val single = ArrayList<TransactionKey>()
            for (key in keys) {
                val e = byKey[key]
                val person = e?.let { codes.godwill.themis.core.categories.categorise(it, memory).counterparty }?.takeIf { it.kind == CounterpartyKind.PERSON }
                val personKey = person?.let { PersonKey(it, MoneyDirection.of(e)) }
                val stored = personKey?.let { memory.people[it]?.mode }
                if (e != null && personKey != null && (stored == null || stored == PersonMode.ASK_EACH_TIME)) {
                    categories.answer(e, codes.godwill.themis.core.categories.RIDE_HAILING, PersonMode.ASK_EACH_TIME, null)
                    labelled += e.key
                    labelled += e.aliases
                    if (stored == null) asked += personKey
                } else {
                    single += key
                }
            }
            single.forEach { repository.setCategory(it, codes.godwill.themis.core.categories.RIDE_HAILING.value) }
            labelled += single
        }
        if (labelled.isNotEmpty()) repository.labelled(labelled)
        return asked.toList()
    }

    /** Records a balance and returns its row id, for the undo. */
    suspend fun addBalance(account: Provider, amount: Money, atMs: Long): Long {
        require(account in BALANCE_ACCOUNTS) { "That account carries no balance." }
        return db.edits().insertAnchor(BalanceAnchorRow(account = account.name, amountMinor = amount.minorUnits, currency = amount.currency, atMs = atMs))
    }

    suspend fun removeBalance(rowId: Long) = db.edits().deleteAnchor(rowId)

    suspend fun setAlias(counterparty: String, alias: String?) {
        if (alias.isNullOrBlank()) db.status().deleteMeta(ALIAS + counterparty) else db.status().putMeta(MetaRow(ALIAS + counterparty, alias.trim()))
    }

    suspend fun setDismissed(reviewId: String, dismissed: Boolean) = repository.dismissReview(reviewId, dismissed)

    suspend fun createCategory(name: String, parent: String?): CategoryStore.OwnResult =
        repository.createOwnCategory(name, parent?.let { CategoryId(it) })

    suspend fun deleteCategory(id: String): Boolean = repository.deleteOwnCategory(CategoryId(id), null)

    /** True when [category] can be chosen now (built in, or the owner's own and not deleted). */
    suspend fun choosable(category: String): Boolean = runCatching { categories.currentOwn().choosable(CategoryId(category)) }.getOrDefault(false)

    /** The counterparty an answer for [entry] is kept under, as the picker would keep it; null when it names nobody. */
    suspend fun counterpartyOf(entry: LedgerEntry): CounterpartyId? =
        codes.godwill.themis.core.categories.categorise(entry, categories.currentMemory()).counterparty

    fun isPerson(id: CounterpartyId) = id.kind == CounterpartyKind.PERSON

    companion object {
        const val ALIAS = "alias:"
    }
}
