package codes.godwill.themis.chat

import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.categories.CounterpartyKind
import codes.godwill.themis.core.categories.MoneyDirection
import codes.godwill.themis.core.categories.OwnCategories
import codes.godwill.themis.core.chat.ActionKind
import codes.godwill.themis.core.chat.ChatAction
import codes.godwill.themis.core.chat.ChatWriter
import codes.godwill.themis.core.chat.UndoStep
import codes.godwill.themis.core.chat.WriteOutcome
import codes.godwill.themis.core.chat.WriteRequest
import codes.godwill.themis.data.CategoryStore
import codes.godwill.themis.data.ChatEdits

/**
 * The chat's changes, applied through [ChatEdits] (and so through the repositories the screens
 * use): each records what it replaced first, so [undo] puts exactly that back. A change to an
 * entry that is no longer in the ledger, or to a category that cannot be chosen, is refused.
 */
class RepositoryChatWriter(
    private val edits: ChatEdits,
    private val clock: () -> Long = System::currentTimeMillis,
    /** The category names the chat shows on its chips ("Ride-hailing"). */
    private val categoryName: suspend (String) -> String? = { null },
) : ChatWriter {

    override suspend fun apply(request: WriteRequest, actionId: String): WriteOutcome {
        val now = clock()
        fun action(kind: ActionKind, entries: List<TransactionKey>, subject: String?, undo: List<UndoStep>, count: Int = entries.size) =
            WriteOutcome.Applied(ChatAction(actionId, kind, count, subject, now, entries, undo))
        return when (request) {
            is WriteRequest.SetCategory -> {
                if (!edits.choosable(request.category)) return WriteOutcome.Refused("That category cannot be chosen. Use one from the list.")
                val found = request.entries.map { it to edits.entryNow(it) }
                if (found.any { it.second == null }) return WriteOutcome.Refused("Some of those entries are no longer in the ledger. Search again.")
                val undo = found.map { (k, e) -> UndoStep.EntryCategory(k, edits.entryOverride(e!!)) }
                edits.setEntryCategories(request.entries, request.category)
                action(if (request.ride) ActionKind.RIDE else ActionKind.LABEL, request.entries, categoryName(request.category), undo)
            }
            is WriteRequest.SetCategoryForAll -> {
                if (!edits.choosable(request.category)) return WriteOutcome.Refused("That category cannot be chosen. Use one from the list.")
                val example = request.entries.firstOrNull()?.let { edits.entryNow(it) } ?: return WriteOutcome.Refused("That entry is no longer in the ledger.")
                val counterparty = edits.counterpartyOf(example) ?: return WriteOutcome.Refused("That entry names nobody to make a rule for.")
                val entries = request.entries.mapNotNull { edits.entryNow(it) }
                val undo = ArrayList<UndoStep>()
                if (request.includeFuture) {
                    if (counterparty.kind == CounterpartyKind.MERCHANT) {
                        undo += UndoStep.MerchantRule(counterparty.value, edits.merchantRule(counterparty.value))
                        edits.setMerchantRule(counterparty.value, request.category)
                    } else {
                        val direction = MoneyDirection.of(example).name
                        val before = edits.personRule(counterparty.value, direction)
                        undo += UndoStep.PersonRule(counterparty.value, direction, before?.first, before?.second)
                        edits.setPersonRule(counterparty.value, direction, null, request.category)
                    }
                    // An entry labelled on its own would still win over the rule: it takes the rule's category too.
                    val overridden = entries.filter { edits.entryOverride(it) != null }
                    overridden.forEach { undo += UndoStep.EntryCategory(it.key, edits.entryOverride(it)) }
                    edits.setEntryCategories(overridden.map { it.key }, request.category)
                } else {
                    entries.forEach { undo += UndoStep.EntryCategory(it.key, edits.entryOverride(it)) }
                    edits.setEntryCategories(entries.map { it.key }, request.category)
                }
                action(ActionKind.RULE, entries.map { it.key }, categoryName(request.category), undo)
            }
            is WriteRequest.CreateCategory -> when (val r = edits.createCategory(request.name, request.parent)) {
                is CategoryStore.OwnResult.Done -> action(ActionKind.CREATE_CATEGORY, emptyList(), OwnCategories.clean(request.name), listOf(UndoStep.OwnCategory(r.id.value)), count = 1)
                is CategoryStore.OwnResult.Refused -> WriteOutcome.Refused("That name can't be used for a category: it is empty, too long or taken.")
            }
            is WriteRequest.AddNote -> {
                val e = edits.entryNow(request.entry) ?: return WriteOutcome.Refused("That entry is no longer in the ledger.")
                val undo = listOf(UndoStep.Note(request.entry, edits.note(e)))
                edits.setNote(request.entry, request.note)
                action(ActionKind.NOTE, listOf(request.entry), null, undo)
            }
            is WriteRequest.MarkTransfer -> {
                val found = request.entries.map { it to edits.entryNow(it) }
                if (found.any { it.second == null }) return WriteOutcome.Refused("Some of those entries are no longer in the ledger. Search again.")
                val undo = found.map { (k, e) -> UndoStep.TransferMark(k, edits.transferMark(e!!)) }
                edits.setTransferMarks(request.entries.associateWith { request.isTransfer })
                action(if (request.isTransfer) ActionKind.TRANSFER else ActionKind.NOT_TRANSFER, request.entries, null, undo)
            }
            is WriteRequest.SetBalance -> {
                val row = edits.addBalance(request.account, request.amount, request.atMs)
                action(ActionKind.BALANCE, emptyList(), accountWord(request.account), listOf(UndoStep.BalanceAnchor(row)), count = 1)
            }
            is WriteRequest.RenameCounterparty -> {
                val undo = listOf(UndoStep.Alias(request.counterparty, edits.alias(request.counterparty)))
                edits.setAlias(request.counterparty, request.alias)
                action(ActionKind.RENAME, emptyList(), request.alias, undo, count = 1)
            }
            is WriteRequest.DismissReview -> {
                val undo = listOf(UndoStep.Review(request.reviewId, edits.dismissed(request.reviewId)))
                edits.setDismissed(request.reviewId, true)
                action(ActionKind.DISMISS, emptyList(), null, undo, count = 1)
            }
        }
    }

    /** Puts every step back, newest change first. */
    override suspend fun undo(action: ChatAction): Boolean {
        if (action.undone) return false
        val marks = LinkedHashMap<TransactionKey, Boolean?>()
        for (step in action.undo.asReversed()) {
            when (step) {
                is UndoStep.EntryCategory -> edits.setEntryCategories(listOf(step.key), step.previous)
                is UndoStep.MerchantRule -> edits.setMerchantRule(step.counterparty, step.previous)
                is UndoStep.PersonRule -> edits.setPersonRule(step.person, step.direction, step.previousMode, step.previousCategory)
                is UndoStep.Note -> edits.setNote(step.key, step.previous)
                is UndoStep.TransferMark -> marks[step.key] = step.previous
                is UndoStep.BalanceAnchor -> edits.removeBalance(step.rowId)
                is UndoStep.Alias -> edits.setAlias(step.counterparty, step.previous)
                is UndoStep.Review -> edits.setDismissed(step.reviewId, step.previouslyDismissed)
                is UndoStep.OwnCategory -> edits.deleteCategory(step.id)
            }
        }
        if (marks.isNotEmpty()) edits.setTransferMarks(marks)
        return true
    }

    private fun accountWord(p: codes.godwill.themis.core.Provider) = when (p) {
        codes.godwill.themis.core.Provider.AIRTEL_MONEY -> "Airtel Money"
        codes.godwill.themis.core.Provider.ABSA -> "Absa"
        codes.godwill.themis.core.Provider.PESALINK -> "PesaLink"
        codes.godwill.themis.core.Provider.KENYA_POWER -> "Kenya Power"
    }
}
