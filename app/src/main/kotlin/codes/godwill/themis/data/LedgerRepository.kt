package codes.godwill.themis.data

import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.Outcome
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.GapId
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.OwnIdentity
import codes.godwill.themis.core.engine.ReviewItem
import codes.godwill.themis.core.engine.ReviewReason
import androidx.room.withTransaction
import codes.godwill.themis.data.db.CategoryEditRow
import codes.godwill.themis.data.db.GapReasonEditRow
import codes.godwill.themis.data.db.ReviewDismissalEditRow
import codes.godwill.themis.data.db.LabelEditRow
import codes.godwill.themis.data.db.LedgerEntryAliasRow
import codes.godwill.themis.data.db.LinkEditRow
import codes.godwill.themis.data.db.LinkKind
import codes.godwill.themis.data.db.MessageRow
import codes.godwill.themis.data.db.NoteEditRow
import codes.godwill.themis.data.db.OutcomeKind
import codes.godwill.themis.data.db.ScanStatusRow
import codes.godwill.themis.data.db.ThemisDatabase
import codes.godwill.themis.data.db.TransferMarkEditRow
import codes.godwill.themis.data.db.load
import codes.godwill.themis.data.db.toEntry
import codes.godwill.themis.data.db.toReviewItem
import codes.godwill.themis.data.settings.OwnIdentityStore
import codes.godwill.themis.ingest.Inbox
import codes.godwill.themis.ingest.InboxRead
import codes.godwill.themis.ingest.Ingestor
import codes.godwill.themis.ingest.ScanResult
import codes.godwill.themis.ingest.ScanTrigger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.time.YearMonth

// ---- What the UI sees ----------------------------------------------------------------------------

/** The owner's edits on one transaction, resolved across every key it has been known by. */
data class EntryEdits(
    val category: String? = null,
    val note: String? = null,
    val labels: Set<String> = emptySet(),
    /** True or false when the owner has said whether this is a transfer; null when they have not. */
    val markedAsTransfer: Boolean? = null,
) {
    override fun toString(): String = "EntryEdits(hidden)"

    companion object {
        val NONE = EntryEdits()
    }
}

data class EntryView(val entry: LedgerEntry, val edits: EntryEdits) {
    override fun toString(): String = "EntryView(hidden)"
}

/** One message's metadata. Never its text: [LedgerRepository.readMessageText] reads that live. */
data class MessageInfo(
    val key: MessageKey,
    val sender: String,
    val receivedAtMs: Long,
    val sentAtMs: Long?,
    val outcome: OutcomeKind,
    val template: String?,
    val parserVersion: Int,
) {
    override fun toString(): String = "MessageInfo(hidden)"
}

sealed interface ReviewEntry {
    /** An item the engine raised. [resolvedByOwner] is true once the owner has answered it. */
    data class Ledger(val item: ReviewItem, val resolvedByOwner: Boolean) : ReviewEntry {
        override fun toString(): String = "ReviewEntry.Ledger(${item.reason}, hidden)"
    }

    /** A message no parser recognised. Its text is read live from the inbox, never stored. */
    data class UnknownMessage(val message: MessageInfo, val failureType: String?, val dismissedByOwner: Boolean = false) : ReviewEntry {
        override fun toString(): String = "ReviewEntry.UnknownMessage(hidden)"
    }
}

data class ScanStatus(
    val running: Boolean,
    val trigger: ScanTrigger?,
    val lastResult: ScanResult.Kind?,
    val lastFinishedAtMs: Long?,
    val lastSuccessAtMs: Long?,
    val messagesRead: Int,
    val messagesNew: Int,
    val messagesReread: Int,
    /** The class name behind [lastResult] when it is a failure ("KeyFingerprintMismatch", "KeySecretUnavailable", ...); never a message. */
    val lastErrorType: String? = null,
) {
    /** The latest scan failed: an error, not a missing permission and not a scan that was stopped. */
    val lastFailed: Boolean get() = lastResult in FAILURES

    /**
     * The message-key secret cannot be read, or differs from the one the stored data was made
     * with. Nothing new is read until this is fixed, and retrying will not fix it, so the
     * screens must say so even while older entries are on show.
     */
    val keyUnavailable: Boolean get() = lastResult == ScanResult.Kind.KEY_UNAVAILABLE

    /** A scan is running, none has finished yet, or the latest was stopped before it finished. */
    val loading: Boolean get() = running || lastResult == null || lastResult == ScanResult.Kind.CANCELLED

    companion object {
        val NEVER = ScanStatus(false, null, null, null, null, 0, 0, 0)

        private val FAILURES = setOf(
            ScanResult.Kind.PROVIDER_ERROR, ScanResult.Kind.KEY_UNAVAILABLE, ScanResult.Kind.STORE_FAILED, ScanResult.Kind.LEDGER_FAILED,
        )
    }
}

/** Why a message's text cannot be shown. */
sealed interface MessageText {
    class Found(val text: String) : MessageText {
        override fun toString(): String = "MessageText.Found(hidden)"
    }
    /** Deleted from the phone, or a one-time code whose text is never shown. */
    data object Gone : MessageText
    data object NoPermission : MessageText
    data object Unavailable : MessageText
}

/**
 * The API the screens use. Everything is read from the database as flows; the only text read is
 * [readMessageText], live from the phone's inbox.
 */
class LedgerRepository(
    private val db: ThemisDatabase,
    private val ingestor: Ingestor,
    private val inbox: Inbox,
    private val identityStore: OwnIdentityStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    // ---- Reading -------------------------------------------------------------------------------

    /** Entries whose time falls in [month], with months beginning and ending in Nairobi time, in time order. */
    fun entriesForMonth(month: YearMonth): Flow<List<EntryView>> {
        val from = month.atDay(1).atStartOfDay(NAIROBI).toInstant().toEpochMilli()
        val until = month.plusMonths(1).atDay(1).atStartOfDay(NAIROBI).toInstant().toEpochMilli()
        return combine(db.ledger().entriesBetween(from, until), editsByKey()) { rows, edits ->
            rows.map { row ->
                val entry = row.toEntry()
                EntryView(entry, edits.forEntry(entry))
            }
        }
    }

    /** One entry by its key or any earlier key, with edits; null when there is none. */
    fun entry(key: TransactionKey): Flow<EntryView?> =
        combine(db.ledger().entry(key.value), editsByKey()) { row, edits ->
            row?.toEntry()?.let { EntryView(it, edits.forEntry(it)) }
        }

    /** The messages a transaction was built from, oldest first. Metadata only. */
    fun messagesBehind(key: TransactionKey): Flow<List<MessageInfo>> =
        db.messages().behindEntry(key.value).map { rows -> rows.map { it.toInfo() } }

    /**
     * The whole stored ledger, as the engine built it, read in one transaction each time any
     * part of it changes. The screens' figures come from the engine's totals over this.
     */
    fun ledger(): Flow<Ledger> = db.ledger().changes().conflate().map { db.withTransaction { db.ledger().load() } }

    /** Review items from the engine, then unknown messages, oldest first. */
    fun reviewItems(): Flow<List<ReviewEntry>> = combine(
        db.ledger().reviewItemsFlow(),
        db.messages().unknown(),
        editsByKey(),
    ) { items, unknown, edits ->
        items.map { row -> row.toReviewItem().let { ReviewEntry.Ledger(it, edits.resolves(it)) } } +
            unknown.map { ReviewEntry.UnknownMessage(it.toInfo(), it.failureType, edits.isDismissed(unknownReviewId(it.messageKey))) }
    }

    /** Messages no parser recognised, oldest first. Metadata only. */
    fun unknownMessages(): Flow<List<MessageInfo>> = db.messages().unknown().map { rows -> rows.map { it.toInfo() } }

    /** Template name by message key, for "built from". Never text. */
    fun templates(): Flow<Map<MessageKey, String>> = db.messages().templates().map { rows ->
        rows.mapNotNull { r -> r.template?.let { MessageKey(r.messageKey) to it } }.toMap()
    }

    /** The owner's edits, resolved across aliases, for every entry at once. */
    fun edits(): Flow<OwnerEdits> = editsByKey()

    fun scanStatus(): Flow<ScanStatus> = db.status().status().map { row -> row?.toStatus() ?: ScanStatus.NEVER }

    val ownIdentity: Flow<OwnIdentity> get() = identityStore.identity

    /** The owner's accounts now, so a partial change keeps the rest (such as their names). */
    suspend fun currentOwnIdentity(): OwnIdentity = identityStore.current()

    /** True once onboarding has asked for the owner's accounts. */
    val ownIdentityAsked: Flow<Boolean> get() = identityStore.asked

    /**
     * Reads one message's text live from the phone, for the review screen and for "messages behind
     * this entry". Found by its inbox row id, then by its time if the id changed. Never stored.
     *
     * A candidate is classified afresh with the current parsers and secret, and accepted only if
     * it has the same key and the current parsers do not call it sensitive. So a one-time code
     * stays hidden even when its stored outcome predates the parser that recognises it (the app
     * was updated and has not rescanned yet), and a message ever stored as sensitive stays
     * hidden too, whatever a later parser says.
     */
    suspend fun readMessageText(key: MessageKey): MessageText = withContext(Dispatchers.IO) {
        val row = db.messages().byKey(key.value) ?: return@withContext MessageText.Gone
        if (row.outcome == OutcomeKind.SENSITIVE.name) return@withContext MessageText.Gone
        val senders = setOf(row.sender)
        val reads = buildList {
            row.inboxId?.let { add(inbox.readById(senders, it)) }
            add(inbox.readByDate(senders, row.receivedAtMs))
        }
        for (read in reads) {
            when (read) {
                InboxRead.NoPermission -> return@withContext MessageText.NoPermission
                is InboxRead.Failed -> return@withContext MessageText.Unavailable
                is InboxRead.Rows -> for (candidate in read.rows) {
                    val now = try {
                        ingestor.classifyNow(candidate.toRawMessage())
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        return@withContext MessageText.Unavailable
                    } ?: continue
                    if (now.key.value != key.value) continue
                    return@withContext if (now.outcome is Outcome.Sensitive) MessageText.Gone else MessageText.Found(candidate.body)
                }
            }
        }
        MessageText.Gone
    }

    // ---- Scanning and settings -------------------------------------------------------------------

    suspend fun scanNow(trigger: ScanTrigger = ScanTrigger.MANUAL): ScanResult = ingestor.scan(trigger)

    /** Saves the owner's accounts and rebuilds the ledger with them. */
    suspend fun setOwnIdentity(identity: OwnIdentity): ScanResult {
        identityStore.set(identity)
        return ingestor.rebuildLedger()
    }

    /** The owner skipped the accounts question in onboarding. */
    suspend fun skipOwnIdentity() = identityStore.markAsked()

    // ---- Edits (append-only) ---------------------------------------------------------------------

    suspend fun setCategory(key: TransactionKey, category: String?) =
        db.edits().insert(CategoryEditRow(txKey = key.value, category = category?.trim()?.takeIf { it.isNotEmpty() }, madeAtMs = clock()))

    suspend fun setNote(key: TransactionKey, note: String?) =
        db.edits().insert(NoteEditRow(txKey = key.value, note = note?.trim()?.takeIf { it.isNotEmpty() }, madeAtMs = clock()))

    suspend fun addLabel(key: TransactionKey, label: String) {
        val cleaned = label.trim()
        require(cleaned.isNotEmpty()) { "A label cannot be blank." }
        db.edits().insert(LabelEditRow(txKey = key.value, label = cleaned, present = true, madeAtMs = clock()))
    }

    suspend fun removeLabel(key: TransactionKey, label: String) =
        db.edits().insert(LabelEditRow(txKey = key.value, label = label.trim(), present = false, madeAtMs = clock()))

    // The decisions below change how entries count, so each one rebuilds the ledger with it.

    /**
     * True: this is a transfer to or from an account of the owner's (a one-sided transfer when
     * nothing pairs with it). False: the owner says it is not; the engine has no input for that,
     * so it puts the review item aside. Null: let the engine decide.
     */
    suspend fun markAsTransfer(key: TransactionKey, isTransfer: Boolean?): ScanResult {
        db.edits().insert(TransferMarkEditRow(txKey = key.value, isTransfer = isTransfer, madeAtMs = clock()))
        return ingestor.rebuildLedger(ScanTrigger.OWNER_EDIT)
    }

    /** Confirmed: [refund] undoes [debit]. Not confirmed: it does not, and the engine never links them. */
    suspend fun confirmRefundLink(refund: TransactionKey, debit: TransactionKey, confirmed: Boolean): ScanResult {
        db.edits().insert(LinkEditRow(kind = LinkKind.REFUND.name, fromKey = refund.value, toKey = debit.value, confirmed = confirmed, madeAtMs = clock()))
        return ingestor.rebuildLedger(ScanTrigger.OWNER_EDIT)
    }

    /** Confirmed: [out] and [into] are one transfer. Not confirmed: they are never paired. */
    suspend fun confirmTransferLink(out: TransactionKey, into: TransactionKey, confirmed: Boolean): ScanResult =
        confirmTransferLinks(listOf(out to into), confirmed)

    /** Several answers at once (for example "none of these" on an ambiguous group), with one rebuild. */
    suspend fun confirmTransferLinks(pairs: List<Pair<TransactionKey, TransactionKey>>, confirmed: Boolean): ScanResult {
        val now = clock()
        db.withTransaction {
            for ((out, into) in pairs) {
                db.edits().insert(LinkEditRow(kind = LinkKind.TRANSFER.name, fromKey = out.value, toKey = into.value, confirmed = confirmed, madeAtMs = now))
            }
        }
        return ingestor.rebuildLedger(ScanTrigger.OWNER_EDIT)
    }

    /** The owner's reason for a balance gap (a short code), or null to withdraw it. */
    suspend fun setGapReason(gap: GapId, reasonCode: String?): ScanResult {
        db.edits().insert(GapReasonEditRow(gapId = gap.value, reasonCode = reasonCode?.trim()?.takeIf { it.isNotEmpty() }, madeAtMs = clock()))
        return ingestor.rebuildLedger(ScanTrigger.OWNER_EDIT)
    }

    /**
     * Puts a review item aside without changing how anything counts ("leave as is"), or brings it
     * back. [reviewId] is the engine's ReviewId, or [unknownReviewId] for an unread message.
     */
    suspend fun dismissReview(reviewId: String, dismissed: Boolean = true) =
        db.edits().insert(ReviewDismissalEditRow(reviewId = reviewId, dismissed = dismissed, madeAtMs = clock()))

    // ---- Edit resolution -------------------------------------------------------------------------

    /** All edits, latest first per key, with every alias mapped to its entry's current key. */
    private fun editsByKey(): Flow<OwnerEdits> {
        val e = db.edits()
        val lists = combine(e.categories(), e.notes(), e.labels(), e.transferMarks(), e.links()) { c, n, l, t, k ->
            RawEdits(c, n, l, t, k, emptyList())
        }
        val withDismissals = combine(lists, e.dismissals()) { raw, d -> raw.copy(dismissals = d) }
        return combine(withDismissals, db.ledger().aliases()) { raw, aliases -> OwnerEdits(raw, aliases) }
    }

    internal data class RawEdits(
        val categories: List<CategoryEditRow>,
        val notes: List<NoteEditRow>,
        val labels: List<LabelEditRow>,
        val marks: List<TransferMarkEditRow>,
        val links: List<LinkEditRow>,
        val dismissals: List<ReviewDismissalEditRow>,
    ) {
        override fun toString(): String = "RawEdits(hidden)"
    }

    private fun MessageRow.toInfo() = MessageInfo(
        key = MessageKey(messageKey),
        sender = sender,
        receivedAtMs = receivedAtMs,
        sentAtMs = sentAtMs,
        outcome = OutcomeKind.valueOf(outcome),
        template = template,
        parserVersion = parserVersion,
    )

    private fun ScanStatusRow.toStatus(): ScanStatus {
        // A scan cut short by the process dying leaves "running" behind; it is not running any more.
        val stale = startedAtMs == null || clock() - startedAtMs > STALE_RUNNING_MS
        return ScanStatus(
            running = running && !stale,
            trigger = trigger?.let { name -> ScanTrigger.entries.firstOrNull { it.name == name } },
            lastResult = result?.let { name -> ScanResult.Kind.entries.firstOrNull { it.name == name } },
            lastFinishedAtMs = finishedAtMs,
            lastSuccessAtMs = lastSuccessAtMs,
            messagesRead = messagesRead,
            messagesNew = messagesNew,
            messagesReread = messagesReread,
            lastErrorType = errorType,
        )
    }

    companion object {
        private const val STALE_RUNNING_MS = 10 * 60 * 1000L

        /** The review id of an unread message, for [dismissReview]. */
        fun unknownReviewId(messageKey: String): String = "unknown:$messageKey"
    }
}

/**
 * The owner's edits, resolved. Edits are rows in insertion order (their id, never the phone's clock), so the last
 * row for a key wins. An edit made under an earlier key of an entry (an alias) counts for that entry.
 */
class OwnerEdits internal constructor(raw: LedgerRepository.RawEdits, aliases: List<LedgerEntryAliasRow>) {
    override fun toString(): String = "OwnerEdits(hidden)"

    private val current: Map<String, String> = aliases.groupBy { it.aliasKey }.mapValues { (_, rows) -> rows.minOf { it.txKey } }
    private fun resolve(key: String) = current[key] ?: key

    private val category = raw.categories.associate { resolve(it.txKey) to it.category }
    private val note = raw.notes.associate { resolve(it.txKey) to it.note }
    private val mark = raw.marks.associate { resolve(it.txKey) to it.isTransfer }
    private val labels: Map<String, Set<String>> = raw.labels
        .groupBy { resolve(it.txKey) }
        .mapValues { (_, rows) -> rows.associate { it.label to it.present }.filterValues { it }.keys }
    private val dismissed: Set<String> = raw.dismissals.associate { it.reviewId to it.dismissed }.filterValues { it }.keys

    fun forEntry(entry: LedgerEntry): EntryEdits {
        val k = entry.key.value
        val edits = EntryEdits(category[k], note[k], labels[k].orEmpty(), mark[k])
        return if (edits == EntryEdits.NONE) EntryEdits.NONE else edits
    }

    /** The owner's category for an entry, by its current key or an alias. */
    fun categoryOf(entry: LedgerEntry): String? = category[entry.key.value]

    fun isDismissed(reviewId: String): Boolean = reviewId in dismissed

    /** How many entries carry each category, for suggesting the owner's most used ones first. */
    fun categoryUse(): Map<String, Int> = category.values.filterNotNull().groupingBy { it }.eachCount()

    /**
     * True when the owner has answered [item] in a way the engine cannot apply, so the item is
     * put aside: they left it as is, or said a one-sided transfer is not a transfer. Answers
     * the engine applies (confirmed or rejected links, marks, gap reasons) remove the item
     * from the engine's review list on the next rebuild instead.
     */
    fun resolves(item: ReviewItem): Boolean {
        if (isDismissed(item.id.value)) return true
        val keys = item.entries.map { resolve(it.value) }
        return item.reason == ReviewReason.ONE_SIDED_TRANSFER && keys.any { mark[it] == false }
    }
}
