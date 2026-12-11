package codes.godwill.themis.chat

import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.categories.CounterpartyId
import codes.godwill.themis.core.categories.CounterpartyKind
import codes.godwill.themis.core.categories.MoneyDirection
import codes.godwill.themis.core.categories.OwnCategories
import codes.godwill.themis.core.categories.PersonMode
import codes.godwill.themis.core.chat.ActionKind
import codes.godwill.themis.core.chat.ChatAction
import codes.godwill.themis.core.chat.ChatWriter
import codes.godwill.themis.core.chat.UndoStep
import codes.godwill.themis.core.chat.WriteOutcome
import codes.godwill.themis.core.chat.WriteRequest
import codes.godwill.themis.core.engine.EngineSettings
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.engine.TransferPairs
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
                val state = edits.now()
                val found = request.entries.map { it to state.entry(it) }
                if (found.any { it.second == null }) return WriteOutcome.Refused("Some of those entries are no longer in the ledger. Search again.")
                val undo = ArrayList<UndoStep>(found.map { (k, e) -> UndoStep.EntryCategory(k, state.override(e!!), request.category) })
                // A ride is stored as the ride question's Yes stores it, so the app and the notification agree.
                // A person it gave "ask each time" (they had no answer) loses that answer again on Undo.
                if (request.ride) {
                    edits.markRides(request.entries).forEach { p ->
                        undo += UndoStep.PersonRule(p.person.value, p.direction.name, null, null, null, appliedMode = PersonMode.ASK_EACH_TIME.name)
                    }
                } else {
                    edits.setEntryCategories(request.entries, request.category)
                }
                action(if (request.ride) ActionKind.RIDE else ActionKind.LABEL, request.entries, categoryName(request.category), undo)
            }
            is WriteRequest.SetCategoryForAll -> {
                if (!edits.choosable(request.category)) return WriteOutcome.Refused("That category cannot be chosen. Use one from the list.")
                val state = edits.now()
                if (request.entries.isEmpty() || request.entries.any { state.entry(it) == null }) {
                    return WriteOutcome.Refused("Some of those entries are no longer in the ledger. Search again.")
                }
                val entries = request.entries.map { state.entry(it)!! }
                // The rule is kept under the counterparty and direction the request was checked for,
                // so it covers exactly the entries it lists and counted towards the cap.
                val counterparty = CounterpartyId(request.counterparty)
                val undo = ArrayList<UndoStep>()
                if (request.includeFuture) {
                    if (counterparty.kind == CounterpartyKind.MERCHANT) {
                        undo += UndoStep.MerchantRule(counterparty.value, state.merchantRule(counterparty.value), request.category)
                        edits.setMerchantRule(counterparty.value, request.category)
                    } else {
                        val direction = request.direction ?: return WriteOutcome.Refused("A rule for a person needs a direction.")
                        val before = state.personRule(counterparty.value, direction)
                        undo += UndoStep.PersonRule(counterparty.value, direction, before?.first, before?.second, request.category)
                        edits.setPersonRule(counterparty.value, direction, null, request.category)
                    }
                    // An entry labelled on its own would still win over the rule: it takes the rule's category too.
                    val overridden = entries.filter { state.override(it) != null }
                    overridden.forEach { undo += UndoStep.EntryCategory(it.key, state.override(it), request.category) }
                    edits.setEntryCategories(overridden.map { it.key }, request.category)
                } else {
                    entries.forEach { undo += UndoStep.EntryCategory(it.key, state.override(it), request.category) }
                    edits.setEntryCategories(entries.map { it.key }, request.category)
                }
                action(ActionKind.RULE, entries.map { it.key }, categoryName(request.category), undo)
            }
            is WriteRequest.CreateCategory -> when (val r = edits.createCategory(request.name, request.parent)) {
                is CategoryStore.OwnResult.Done -> action(ActionKind.CREATE_CATEGORY, emptyList(), OwnCategories.clean(request.name), listOf(UndoStep.OwnCategory(r.id.value)), count = 1)
                is CategoryStore.OwnResult.Refused -> WriteOutcome.Refused("That name can't be used for a category: it is empty, too long or taken.")
            }
            is WriteRequest.AddNote -> {
                val e = edits.now().entry(request.entry) ?: return WriteOutcome.Refused("That entry is no longer in the ledger.")
                val undo = listOf(UndoStep.Note(request.entry, edits.note(e), request.note))
                edits.setNote(request.entry, request.note)
                action(ActionKind.NOTE, listOf(request.entry), null, undo)
            }
            is WriteRequest.MarkTransfer -> {
                val state = edits.now()
                val found = request.entries.map { it to state.entry(it) }
                if (found.any { it.second == null }) return WriteOutcome.Refused("Some of those entries are no longer in the ledger. Search again.")
                // Two entries, one out and one in, in one currency: one move, confirmed as a pair through the
                // engine's own decision (the review screen's path), so a bank charge inside the debit stays a fee.
                val entries = found.map { it.second!! }
                val outs = entries.filter { MoneyDirection.of(it) == MoneyDirection.OUT }
                val ins = entries.filter { MoneyDirection.of(it) == MoneyDirection.IN }
                if (request.isTransfer && outs.isNotEmpty() && ins.isNotEmpty() && entries.size != 2) {
                    // Money out and money in together are a pair to check, never a batch of one-sided marks.
                    return WriteOutcome.Refused(
                        "Money out and money in marked together must be one pair: one money-out and one money-in entry, in a call of their own, so it can be checked. Nothing was changed.",
                    )
                }
                if (!request.isTransfer && entries.size == 2 && outs.size == 1 && ins.size == 1 && edits.transferAnswer(outs[0].key, ins[0].key) == true) {
                    // A pair confirmed as one move is undone as a pair, the review screen's Not a transfer: marks alone would not undo it.
                    edits.answerTransferPair(outs[0].key, ins[0].key, false)
                    return action(ActionKind.NOT_TRANSFER, request.entries, null, listOf(UndoStep.TransferLink(outs[0].key, ins[0].key, previous = true, applied = false)))
                }
                if (request.isTransfer && entries.size == 2 && outs.size == 1 && ins.size == 1) {
                    // Only a pair that can be the same money: the rule the engine holds every confirmed pair to.
                    TransferPairs.problem(outs[0], ins[0])?.let { return WriteOutcome.Refused(pairRefusal(it), noTransfer = request.entries) }
                    // A mark the owner gave either side is cleared in the same change (one transaction, so a
                    // failure never loses the marks alone), so the pair (and the charge inside the debit) is
                    // what counts; Undo puts the marks back.
                    val cleared = entries.mapNotNull { e -> edits.transferMark(e)?.let { UndoStep.TransferMark(e.key, it, null) } }
                    val previous = edits.transferAnswer(outs[0].key, ins[0].key, state)
                    edits.confirmTransferPair(outs[0].key, ins[0].key, cleared.map { it.key })
                    return action(ActionKind.TRANSFER, request.entries, null, cleared + UndoStep.TransferLink(outs[0].key, ins[0].key, previous))
                }
                if (request.isTransfer) {
                    // One side alone leaves its amount out of every total with nothing to check it against:
                    // while an entry that could be the other side is near, the two are confirmed as a pair instead.
                    partnerNear(state, entries)?.let { return WriteOutcome.Refused(it) }
                }
                val undo = found.map { (k, e) -> UndoStep.TransferMark(k, edits.transferMark(e!!), request.isTransfer) }
                edits.setTransferMarks(request.entries.associateWith { request.isTransfer })
                action(if (request.isTransfer) ActionKind.TRANSFER else ActionKind.NOT_TRANSFER, request.entries, null, undo)
            }
            is WriteRequest.SetBalance -> {
                val row = edits.addBalance(request.account, request.amount, request.atMs)
                action(ActionKind.BALANCE, emptyList(), accountWord(request.account), listOf(UndoStep.BalanceAnchor(row)), count = 1)
            }
            is WriteRequest.RenameCounterparty -> {
                val undo = listOf(UndoStep.Alias(request.counterparty, edits.alias(request.counterparty), request.alias?.trim()?.ifEmpty { null }))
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

    /**
     * Puts every step back, newest change first, where the value is still what the chat set: what
     * the owner (or a later question) changed since stays. A category the chat made is taken away
     * only while nothing uses it; otherwise nothing is undone and false is returned.
     */
    override suspend fun undo(action: ChatAction): Boolean {
        if (action.undone) return false
        val state = edits.now()
        val made = action.undo.filterIsInstance<UndoStep.OwnCategory>()
        if (made.any { state.uses(it.id) }) return false
        val marks = LinkedHashMap<TransactionKey, Boolean?>()
        for (step in action.undo.asReversed()) {
            when (step) {
                is UndoStep.EntryCategory -> {
                    val e = state.entry(step.key)
                    if (e == null || state.override(e) == step.applied) edits.setEntryCategories(listOf(step.key), step.previous)
                }
                is UndoStep.MerchantRule -> if (state.merchantRule(step.counterparty) == step.applied) edits.setMerchantRule(step.counterparty, step.previous)
                is UndoStep.PersonRule -> if (state.personRule(step.person, step.direction).let { r -> r?.second == step.applied && (step.appliedMode == null || r?.first == step.appliedMode) }) {
                    edits.setPersonRule(step.person, step.direction, step.previousMode, step.previousCategory)
                }
                is UndoStep.Note -> {
                    val e = state.entry(step.key)
                    if (e == null || edits.note(e) == step.applied) edits.setNote(step.key, step.previous)
                }
                is UndoStep.TransferMark -> {
                    val e = state.entry(step.key)
                    if (e == null || edits.transferMark(e) == step.applied) marks[step.key] = step.previous
                }
                // Only while the chat's confirmation is still the latest answer: the owner's earlier one comes back.
                is UndoStep.TransferLink -> if (edits.transferAnswer(step.out, step.into) == step.applied && step.previous != step.applied) {
                    when (val previous = step.previous) {
                        null -> edits.withdrawTransferPair(step.out, step.into)
                        else -> edits.answerTransferPair(step.out, step.into, previous)
                    }
                }
                is UndoStep.BalanceAnchor -> edits.removeBalance(step.rowId)
                is UndoStep.Alias -> if (edits.alias(step.counterparty) == step.applied) edits.setAlias(step.counterparty, step.previous)
                is UndoStep.Review -> edits.setDismissed(step.reviewId, step.previouslyDismissed)
                is UndoStep.OwnCategory -> if (!edits.deleteCategory(step.id)) return false
            }
        }
        if (marks.isNotEmpty()) edits.setTransferMarks(marks)
        return true
    }

    /**
     * The refusal for marking [entries] as transfers one side at a time, when one of them has an
     * entry near it that could be its other side: one the engine would accept as the same money
     * ([TransferPairs.problem]: the opposite direction, another of the owner's accounts, a kind that
     * moves money between accounts, within the late window, amounts that fit), not already a
     * transfer, not marked "not a transfer" by the owner, and not a pair the owner said no to.
     * Null when none has.
     */
    private suspend fun partnerNear(state: ChatEdits.Now, entries: List<LedgerEntry>): String? {
        val window = EngineSettings().lateMatchWindowMs
        val chosen = entries.map { it.key }.toSet()
        val near = entries.filter { it.treatment != Treatment.TRANSFER && TransferPairs.capable(it.account, it.kind) }.any { e ->
            val dir = MoneyDirection.of(e)
            state.ledger.entries.any { o ->
                if (o.key in chosen || o.treatment == Treatment.TRANSFER || MoneyDirection.of(o) == dir) return@any false
                val (out, into) = if (dir == MoneyDirection.OUT) e to o else o to e
                TransferPairs.problem(out, into) == null && edits.transferMark(o) != false &&
                    edits.transferAnswer(out.key, into.key, state) != false
            }
        }
        if (!near) return null
        return "Nothing was changed. An entry on another of the owner's accounts, within ${window / 3_600_000} hours, could be the other side " +
            "of this move. Show the owner that entry and ask the owner whether it is the other side. Only if they say yes, mark the two " +
            "together as one pair (one money-out and one money-in entry in one call), so the amounts are checked. Never pair it on your own " +
            "guess: it may be someone else's money. If they say it is not, tell them this one cannot be marked alone while it is there."
    }

    override suspend fun canonicalKeys(): (TransactionKey) -> TransactionKey {
        val now = edits.now()
        return { k -> now.entry(k)?.key ?: k }
    }

    /** What the model reads when a pair cannot be one move: why, and what it may do instead. */
    private fun pairRefusal(problem: TransferPairs.Problem): String {
        val why = when (problem) {
            TransferPairs.Problem.NOT_A_TRANSFER_KIND -> "one of them is a kind of payment that never moves money between the owner's accounts"
            TransferPairs.Problem.SAME_ACCOUNT -> "both are on the same account"
            TransferPairs.Problem.TOO_FAR_APART -> "they are more than ${EngineSettings().lateMatchWindowMs / 3_600_000} hours apart"
            TransferPairs.Problem.AMOUNTS_DIFFER ->
                "the money out must equal the money in, or be larger by at most a bank charge of KSh ${EngineSettings().transferFeeLimitMinor / 100}"
        }
        return "Those two cannot be one move between the owner's accounts: $why. Nothing was changed, and they stay as they count now. Tell the owner why."
    }

    private fun accountWord(p: codes.godwill.themis.core.Provider) = when (p) {
        codes.godwill.themis.core.Provider.AIRTEL_MONEY -> "Airtel Money"
        codes.godwill.themis.core.Provider.ABSA -> "Absa"
        codes.godwill.themis.core.Provider.PESALINK -> "PesaLink"
        codes.godwill.themis.core.Provider.KENYA_POWER -> "Kenya Power"
    }
}
