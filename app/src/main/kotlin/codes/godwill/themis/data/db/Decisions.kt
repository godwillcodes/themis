package codes.godwill.themis.data.db

import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.GapId
import codes.godwill.themis.core.engine.OwnerDecisions

/*
 * The owner's decisions, as the engine takes them, built from the append-only edit tables on
 * every rebuild. The rows are in the order they were inserted (their AUTOINCREMENT id, never
 * the phone's clock, which can move backwards), so for each thing decided the latest row wins and an earlier answer can be changed or withdrawn.
 */

/** Reads the edit tables and builds the decisions the next ledger build applies. */
suspend fun EditDao.ownerDecisions(): OwnerDecisions =
    ownerDecisions(allLinks(), allTransferMarks(), allGapReasons())

/**
 * Pure, for tests.
 *
 *  - A transfer link answers for its two entries in either order: confirmed, they are one
 *    transfer (from_key is the money-out side, to_key the money-in side); not confirmed, they
 *    are never paired. A clear row takes the pair's answer back (Undo), so the engine decides it.
 *  - A refund link answers for its (refund, debit) pair. A refund keeps at most one confirmed
 *    debit, the latest confirmed.
 *  - A transfer mark of true makes the entry a one-sided transfer. False says it is not a
 *    transfer at all ([OwnerDecisions.notTransfers]): the engine never makes it one on its own,
 *    so it counts as the spending or income it is. Null withdraws the answer.
 *  - A gap reason, when not null, is the gap's reason code.
 *
 * A row whose key is not a stored transaction key is skipped rather than failing the rebuild.
 */
fun ownerDecisions(
    links: List<LinkEditRow>,
    marks: List<TransferMarkEditRow>,
    gapReasons: List<GapReasonEditRow>,
): OwnerDecisions {
    fun key(value: String): TransactionKey? = runCatching { TransactionKey.restore(value) }.getOrNull()

    val transferAnswers = latestTransferAnswers(links)
    val refundAnswers = LinkedHashMap<Pair<String, String>, LinkEditRow>()
    for (row in links) {
        if (row.fromKey == row.toKey) continue
        when (row.kind) {
            LinkKind.REFUND.name -> {
                val pair = row.fromKey to row.toKey
                refundAnswers.remove(pair)
                refundAnswers[pair] = row
            }
        }
    }

    val confirmedTransfers = linkedSetOf<Pair<TransactionKey, TransactionKey>>()
    val rejectedTransfers = linkedSetOf<Pair<TransactionKey, TransactionKey>>()
    for (row in transferAnswers) {
        val out = key(row.fromKey) ?: continue
        val into = key(row.toKey) ?: continue
        if (row.confirmed) confirmedTransfers += out to into else rejectedTransfers += out to into
    }

    val confirmedRefunds = LinkedHashMap<TransactionKey, TransactionKey>()
    val rejectedRefunds = linkedSetOf<Pair<TransactionKey, TransactionKey>>()
    // In the order the answers were last given (the map re-inserts a pair on each answer), so the
    // latest confirmation for a refund wins.
    for (row in refundAnswers.values) {
        val refund = key(row.fromKey) ?: continue
        val debit = key(row.toKey) ?: continue
        if (row.confirmed) confirmedRefunds[refund] = debit else rejectedRefunds += refund to debit
    }

    val marked = LinkedHashMap<String, Boolean?>()
    for (row in marks) marked[row.txKey] = row.isTransfer
    val markedTransfers = marked.filterValues { it == true }.keys.mapNotNull(::key).toSet()
    val notTransfers = marked.filterValues { it == false }.keys.mapNotNull(::key).toSet()

    val reasons = LinkedHashMap<String, String?>()
    for (row in gapReasons) reasons[row.gapId] = row.reasonCode?.trim()?.takeIf { it.isNotEmpty() }
    val gapReasonMap = reasons.filterValues { it != null }.map { (id, code) -> GapId(id) to code!! }.toMap()

    return OwnerDecisions(
        confirmedTransfers = confirmedTransfers,
        rejectedTransfers = rejectedTransfers,
        confirmedRefundLinks = confirmedRefunds,
        rejectedRefundLinks = rejectedRefunds,
        markedTransfers = markedTransfers,
        gapReasons = gapReasonMap,
        notTransfers = notTransfers,
    )
}

/**
 * The answer standing on each pair of stored keys (in either order), oldest answer first: a later
 * answer replaces an earlier one, and a clear row takes the pair's answer back. The last row in
 * the list is the latest answer given.
 */
fun latestTransferAnswers(links: List<LinkEditRow>): List<LinkEditRow> {
    val answers = LinkedHashMap<Set<String>, LinkEditRow>()
    for (row in links) {
        if (row.fromKey == row.toKey) continue
        when (row.kind) {
            LinkKind.TRANSFER.name -> {
                val pair = setOf(row.fromKey, row.toKey)
                answers.remove(pair)
                answers[pair] = row
            }
            // The answer on the pair is taken back: neither confirmed nor refused.
            LinkKind.TRANSFER_CLEAR.name -> answers.remove(setOf(row.fromKey, row.toKey))
        }
    }
    return answers.values.toList()
}
