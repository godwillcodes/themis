package codes.godwill.themis.data.db

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE message_key IN (:keys)")
    suspend fun byKeys(keys: List<String>): List<MessageRow>

    @Query("SELECT * FROM messages WHERE message_key = :key")
    suspend fun byKey(key: String): MessageRow?

    @Query("SELECT COUNT(*) FROM messages")
    suspend fun count(): Int

    @Query("SELECT message_key FROM messages")
    suspend fun allKeys(): List<String>

    /**
     * Only for adopting the message-key secret of a label backup on a fresh install, where every
     * stored message is still in the inbox and is read again at once (see Ingestor.restoreSecret).
     * Nothing else ever deletes a message.
     */
    @Query("DELETE FROM messages")
    suspend fun clearAllForNewSecret()

    /** As [clearAllForNewSecret], for the events made from those messages. */
    @Query("DELETE FROM events")
    suspend fun clearAllEventsForNewSecret()

    /** Never replaces: a message already seen keeps its row. */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(rows: List<MessageRow>)

    @Query(
        "UPDATE messages SET parser_version = :parserVersion, outcome = :outcome, template = :template, " +
            "failure_type = :failureType, inbox_id = :inboxId WHERE message_key = :key",
    )
    suspend fun reclassify(key: String, parserVersion: Int, outcome: String, template: String?, failureType: String?, inboxId: Long?)

    @Query("UPDATE messages SET inbox_id = :inboxId WHERE message_key = :key")
    suspend fun setInboxId(key: String, inboxId: Long?)

    @Query("SELECT * FROM messages WHERE outcome = 'UNKNOWN' ORDER BY received_at_ms, message_key")
    fun unknown(): Flow<List<MessageRow>>

    @Query(
        "SELECT m.* FROM messages m JOIN ledger_entry_messages em ON em.message_key = m.message_key " +
            "WHERE em.tx_key = :key OR em.tx_key IN (SELECT tx_key FROM ledger_entry_aliases WHERE alias_key = :key) " +
            "ORDER BY m.received_at_ms, m.message_key",
    )
    fun behindEntry(key: String): Flow<List<MessageRow>>

    @Query("SELECT * FROM events")
    suspend fun allEvents(): List<EventRow>

    /**
     * Every stored message as its sender, outcome, time and the kind of event it became (null
     * for anything but an event), for the message-reading health screen: no key, no template, no
     * text, no amount.
     */
    @Query(
        "SELECT m.sender AS sender, m.outcome AS outcome, m.received_at_ms AS received_at_ms, e.kind AS event_kind " +
            "FROM messages m LEFT JOIN events e ON e.message_key = m.message_key",
    )
    fun stamps(): Flow<List<MessageStamp>>

    @Query("SELECT message_key, template FROM messages")
    fun templates(): Flow<List<MessageTemplate>>

    /**
     * The first time the app saw each current ledger entry: the earliest first_seen_at_ms over the
     * messages behind it. Kept with the message from the scan that first stored it.
     */
    @Query(
        "SELECT em.tx_key AS tx_key, MIN(m.first_seen_at_ms) AS first_seen_at_ms FROM ledger_entry_messages em " +
            "JOIN messages m ON m.message_key = em.message_key GROUP BY em.tx_key",
    )
    suspend fun firstSeenByEntry(): List<EntryFirstSeen>

    @Query(
        "SELECT em.tx_key AS tx_key, MIN(m.first_seen_at_ms) AS first_seen_at_ms FROM ledger_entry_messages em " +
            "JOIN messages m ON m.message_key = em.message_key GROUP BY em.tx_key",
    )
    fun firstSeenByEntryFlow(): Flow<List<EntryFirstSeen>>

    /** The first time any message was stored, or null before the first. */
    @Query("SELECT MIN(first_seen_at_ms) FROM messages")
    suspend fun firstMessageSeenAtMs(): Long?

    /**
     * Messages the parsers recognised and ignored as a failed attempt (a failed transaction, a
     * wrong PIN): their keys and times only. [templates] names the templates.
     */
    @Query("SELECT message_key, received_at_ms FROM messages WHERE outcome = 'IGNORED' AND template IN (:templates) ORDER BY received_at_ms, message_key")
    fun failedAttempts(templates: List<String>): Flow<List<MessageTime>>

    @Upsert
    suspend fun upsertEvents(rows: List<EventRow>)

    @Query("DELETE FROM events WHERE message_key IN (:keys)")
    suspend fun deleteEvents(keys: List<String>)
}

/** An entry with its messages, aliases and provider IDs. */
data class EntryWithParts(
    @Embedded val entry: LedgerEntryRow,
    @Relation(parentColumn = "tx_key", entityColumn = "tx_key") val messages: List<LedgerEntryMessageRow>,
    @Relation(parentColumn = "tx_key", entityColumn = "tx_key") val aliases: List<LedgerEntryAliasRow>,
    @Relation(parentColumn = "tx_key", entityColumn = "tx_key") val ids: List<LedgerEntryIdRow>,
) {
    override fun toString(): String = "EntryWithParts(hidden)"
}

data class ReviewItemWithParts(
    @Embedded val item: ReviewItemRow,
    @Relation(parentColumn = "position", entityColumn = "item_position") val entries: List<ReviewItemEntryRow>,
    @Relation(parentColumn = "position", entityColumn = "item_position") val messages: List<ReviewItemMessageRow>,
) {
    override fun toString(): String = "ReviewItemWithParts(hidden)"
}

data class StaleDecisionWithKeys(
    @Embedded val decision: StaleDecisionRow,
    @Relation(parentColumn = "position", entityColumn = "decision_position") val keys: List<StaleDecisionKeyRow>,
) {
    override fun toString(): String = "StaleDecisionWithKeys(hidden)"
}

/** A message's key and template name. Never its text. */
data class MessageTemplate(
    @androidx.room.ColumnInfo(name = "message_key") val messageKey: String,
    @androidx.room.ColumnInfo(name = "template") val template: String?,
) {
    override fun toString(): String = "MessageTemplate(hidden)"
}

data class EntryFirstSeen(
    @androidx.room.ColumnInfo(name = "tx_key") val txKey: String,
    @androidx.room.ColumnInfo(name = "first_seen_at_ms") val firstSeenAtMs: Long,
) {
    override fun toString(): String = "EntryFirstSeen(hidden)"
}

/**
 * A message's sender, outcome, time and event kind: what the health screen counts. Never its key
 * or text; [toString] prints none of the fields.
 */
data class MessageStamp(
    @androidx.room.ColumnInfo(name = "sender") val sender: String,
    @androidx.room.ColumnInfo(name = "outcome") val outcome: String,
    @androidx.room.ColumnInfo(name = "received_at_ms") val receivedAtMs: Long,
    /** The kind of event the message became (an EventKind name); null when it became none. */
    @androidx.room.ColumnInfo(name = "event_kind") val eventKind: String? = null,
) {
    override fun toString(): String = "MessageStamp(hidden)"
}

/** A message's key and the time it arrived. Never its text. */
data class MessageTime(
    @androidx.room.ColumnInfo(name = "message_key") val messageKey: String,
    @androidx.room.ColumnInfo(name = "received_at_ms") val receivedAtMs: Long,
) {
    override fun toString(): String = "MessageTime(hidden)"
}

/** Everything a rebuild writes, replaced as a whole. */
class DerivedLedger(
    val entries: List<LedgerEntryRow>,
    val entryMessages: List<LedgerEntryMessageRow>,
    val entryAliases: List<LedgerEntryAliasRow>,
    val entryIds: List<LedgerEntryIdRow>,
    val transfers: List<TransferRow>,
    val gaps: List<GapRow>,
    val uncounted: List<UncountedMessageRow>,
    val reviewItems: List<ReviewItemRow>,
    val reviewEntries: List<ReviewItemEntryRow>,
    val reviewMessages: List<ReviewItemMessageRow>,
    val staleDecisions: List<StaleDecisionRow>,
    val staleDecisionKeys: List<StaleDecisionKeyRow>,
)

@Dao
abstract class LedgerDao {
    /** Replaces the whole derived ledger in one transaction: a reader sees the old one or the new one. */
    @Transaction
    open suspend fun replace(ledger: DerivedLedger) {
        clearStaleDecisionKeys(); clearStaleDecisions()
        clearReviewMessages(); clearReviewEntries(); clearReviewItems()
        clearUncounted(); clearGaps(); clearTransfers()
        clearEntryIds(); clearEntryAliases(); clearEntryMessages(); clearEntries()
        insertEntries(ledger.entries)
        insertEntryMessages(ledger.entryMessages)
        insertEntryAliases(ledger.entryAliases)
        insertEntryIds(ledger.entryIds)
        insertTransfers(ledger.transfers)
        insertGaps(ledger.gaps)
        insertUncounted(ledger.uncounted)
        insertReviewItems(ledger.reviewItems)
        insertReviewEntries(ledger.reviewEntries)
        insertReviewMessages(ledger.reviewMessages)
        insertStaleDecisions(ledger.staleDecisions)
        insertStaleDecisionKeys(ledger.staleDecisionKeys)
    }

    /** Empties the derived ledger, for a new message-key secret; the rescan that follows rebuilds it. */
    @Transaction
    open suspend fun clear() = replace(DerivedLedger(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList()))

    /**
     * Emits whenever any derived ledger table changes (Room re-runs a query on every change to
     * the tables it reads, without comparing results). The value itself means nothing; readers
     * reload the whole ledger in one transaction on each emission.
     */
    @Query(
        "SELECT (SELECT COUNT(*) FROM ledger_entries) + (SELECT COUNT(*) FROM ledger_entry_messages) + " +
            "(SELECT COUNT(*) FROM ledger_entry_aliases) + (SELECT COUNT(*) FROM ledger_entry_ids) + " +
            "(SELECT COUNT(*) FROM transfers) + (SELECT COUNT(*) FROM gaps) + (SELECT COUNT(*) FROM uncounted_messages) + " +
            "(SELECT COUNT(*) FROM review_items) + (SELECT COUNT(*) FROM review_item_entries) + " +
            "(SELECT COUNT(*) FROM review_item_messages) + (SELECT COUNT(*) FROM stale_decisions) + " +
            "(SELECT COUNT(*) FROM stale_decision_keys)",
    )
    abstract fun changes(): Flow<Long>

    @Transaction
    @Query("SELECT * FROM stale_decisions ORDER BY position")
    abstract suspend fun staleDecisions(): List<StaleDecisionWithKeys>

    @Transaction
    @Query("SELECT * FROM ledger_entries WHERE occurred_at_ms >= :fromMs AND occurred_at_ms < :untilMs ORDER BY position")
    abstract fun entriesBetween(fromMs: Long, untilMs: Long): Flow<List<EntryWithParts>>

    @Transaction
    @Query("SELECT * FROM ledger_entries ORDER BY position")
    abstract suspend fun allEntries(): List<EntryWithParts>

    @Transaction
    @Query(
        "SELECT * FROM ledger_entries WHERE tx_key = :key OR tx_key IN " +
            "(SELECT tx_key FROM ledger_entry_aliases WHERE alias_key = :key) ORDER BY (tx_key = :key) DESC, tx_key LIMIT 1",
    )
    abstract fun entry(key: String): Flow<EntryWithParts?>

    @Transaction
    @Query(
        "SELECT * FROM ledger_entries WHERE tx_key = :key OR tx_key IN " +
            "(SELECT tx_key FROM ledger_entry_aliases WHERE alias_key = :key) ORDER BY (tx_key = :key) DESC, tx_key LIMIT 1",
    )
    abstract suspend fun entryNow(key: String): EntryWithParts?

    @Query("SELECT * FROM ledger_entry_aliases")
    abstract fun aliases(): Flow<List<LedgerEntryAliasRow>>

    @Query("SELECT * FROM ledger_entry_aliases")
    abstract suspend fun allAliases(): List<LedgerEntryAliasRow>

    @Query("SELECT * FROM transfers ORDER BY position")
    abstract suspend fun transfers(): List<TransferRow>

    @Query("SELECT * FROM gaps ORDER BY position")
    abstract suspend fun gaps(): List<GapRow>

    @Query("SELECT * FROM uncounted_messages ORDER BY position")
    abstract suspend fun uncounted(): List<UncountedMessageRow>

    @Transaction
    @Query("SELECT * FROM review_items ORDER BY position")
    abstract suspend fun reviewItems(): List<ReviewItemWithParts>

    @Transaction
    @Query("SELECT * FROM review_items ORDER BY position")
    abstract fun reviewItemsFlow(): Flow<List<ReviewItemWithParts>>

    @Query("DELETE FROM ledger_entries") protected abstract suspend fun clearEntries()
    @Query("DELETE FROM ledger_entry_messages") protected abstract suspend fun clearEntryMessages()
    @Query("DELETE FROM ledger_entry_aliases") protected abstract suspend fun clearEntryAliases()
    @Query("DELETE FROM ledger_entry_ids") protected abstract suspend fun clearEntryIds()
    @Query("DELETE FROM transfers") protected abstract suspend fun clearTransfers()
    @Query("DELETE FROM gaps") protected abstract suspend fun clearGaps()
    @Query("DELETE FROM uncounted_messages") protected abstract suspend fun clearUncounted()
    @Query("DELETE FROM review_items") protected abstract suspend fun clearReviewItems()
    @Query("DELETE FROM review_item_entries") protected abstract suspend fun clearReviewEntries()
    @Query("DELETE FROM review_item_messages") protected abstract suspend fun clearReviewMessages()
    @Query("DELETE FROM stale_decisions") protected abstract suspend fun clearStaleDecisions()
    @Query("DELETE FROM stale_decision_keys") protected abstract suspend fun clearStaleDecisionKeys()

    @Insert protected abstract suspend fun insertEntries(rows: List<LedgerEntryRow>)
    @Insert protected abstract suspend fun insertEntryMessages(rows: List<LedgerEntryMessageRow>)
    @Insert protected abstract suspend fun insertEntryAliases(rows: List<LedgerEntryAliasRow>)
    @Insert protected abstract suspend fun insertEntryIds(rows: List<LedgerEntryIdRow>)
    @Insert protected abstract suspend fun insertTransfers(rows: List<TransferRow>)
    @Insert protected abstract suspend fun insertGaps(rows: List<GapRow>)
    @Insert protected abstract suspend fun insertUncounted(rows: List<UncountedMessageRow>)
    @Insert protected abstract suspend fun insertReviewItems(rows: List<ReviewItemRow>)
    @Insert protected abstract suspend fun insertReviewEntries(rows: List<ReviewItemEntryRow>)
    @Insert protected abstract suspend fun insertReviewMessages(rows: List<ReviewItemMessageRow>)
    @Insert protected abstract suspend fun insertStaleDecisions(rows: List<StaleDecisionRow>)
    @Insert protected abstract suspend fun insertStaleDecisionKeys(rows: List<StaleDecisionKeyRow>)
}

/** The owner's edits. Only inserts: an edit is changed or undone by adding a newer row. */
@Dao
interface EditDao {
    @Insert suspend fun insert(row: CategoryEditRow)
    @Insert suspend fun insert(row: NoteEditRow)
    @Insert suspend fun insert(row: LabelEditRow)
    @Insert suspend fun insert(row: TransferMarkEditRow)
    @Insert suspend fun insert(row: LinkEditRow)
    @Insert suspend fun insert(row: GapReasonEditRow)
    @Insert suspend fun insert(row: ReviewDismissalEditRow)
    @Insert suspend fun insert(row: BalanceAnchorRow)

    /** As [insert], returning the new row's id, so the chat's undo can take exactly that row away. */
    @Insert suspend fun insertAnchor(row: BalanceAnchorRow): Long

    /** Takes away one balance the chat recorded (its Undo). The only delete on the owner's edits. */
    @Query("DELETE FROM balance_anchor WHERE id = :id") suspend fun deleteAnchor(id: Long)

    @Query("SELECT * FROM edit_category ORDER BY id") fun categories(): Flow<List<CategoryEditRow>>
    @Query("SELECT * FROM edit_note ORDER BY id") fun notes(): Flow<List<NoteEditRow>>
    @Query("SELECT * FROM edit_label ORDER BY id") fun labels(): Flow<List<LabelEditRow>>
    @Query("SELECT * FROM edit_transfer_mark ORDER BY id") fun transferMarks(): Flow<List<TransferMarkEditRow>>
    @Query("SELECT * FROM edit_link ORDER BY id") fun links(): Flow<List<LinkEditRow>>
    @Query("SELECT * FROM edit_gap_reason ORDER BY id") fun gapReasons(): Flow<List<GapReasonEditRow>>
    @Query("SELECT * FROM edit_review_dismissal ORDER BY id") fun dismissals(): Flow<List<ReviewDismissalEditRow>>
    @Query("SELECT * FROM balance_anchor ORDER BY id") fun balanceAnchors(): Flow<List<BalanceAnchorRow>>
    @Query("SELECT * FROM balance_anchor ORDER BY id") suspend fun allBalanceAnchors(): List<BalanceAnchorRow>

    // One-off reads for the ledger rebuild, which turns these into the engine's OwnerDecisions.
    @Query("SELECT * FROM edit_link ORDER BY id") suspend fun allLinks(): List<LinkEditRow>
    @Query("SELECT * FROM edit_transfer_mark ORDER BY id") suspend fun allTransferMarks(): List<TransferMarkEditRow>
    @Query("SELECT * FROM edit_gap_reason ORDER BY id") suspend fun allGapReasons(): List<GapReasonEditRow>

    // One-off reads for the label export.
    @Query("SELECT * FROM edit_category ORDER BY id") suspend fun allCategories(): List<CategoryEditRow>
    @Query("SELECT * FROM edit_note ORDER BY id") suspend fun allNotes(): List<NoteEditRow>
    @Query("SELECT * FROM edit_label ORDER BY id") suspend fun allLabels(): List<LabelEditRow>
    @Query("SELECT * FROM edit_review_dismissal ORDER BY id") suspend fun allDismissals(): List<ReviewDismissalEditRow>
}

/** The owner's category memory and the prompt record. Only inserts, apart from the notification tokens. */
@Dao
interface MemoryDao {
    @Insert suspend fun insert(row: MerchantAnswerRow)
    @Insert suspend fun insert(row: PersonAnswerRow)
    @Insert suspend fun insert(row: AnswerHistoryRow)
    @Insert suspend fun insert(row: PromptRow)
    @Insert suspend fun insert(row: PromptTokenRow)
    @Insert suspend fun insert(row: OwnCategoryRow)

    @Query("SELECT * FROM memory_merchant ORDER BY id") fun merchants(): Flow<List<MerchantAnswerRow>>
    @Query("SELECT * FROM memory_person ORDER BY id") fun people(): Flow<List<PersonAnswerRow>>
    @Query("SELECT * FROM memory_answer_history ORDER BY id") fun history(): Flow<List<AnswerHistoryRow>>
    @Query("SELECT * FROM prompt_history ORDER BY id") fun prompts(): Flow<List<PromptRow>>

    @Query("SELECT * FROM memory_merchant ORDER BY id") suspend fun allMerchants(): List<MerchantAnswerRow>
    @Query("SELECT * FROM memory_person ORDER BY id") suspend fun allPeople(): List<PersonAnswerRow>
    @Query("SELECT * FROM memory_answer_history ORDER BY id") suspend fun allHistory(): List<AnswerHistoryRow>
    @Query("SELECT * FROM prompt_history ORDER BY id") suspend fun allPrompts(): List<PromptRow>

    @Query("SELECT * FROM own_category ORDER BY id") fun ownCategories(): Flow<List<OwnCategoryRow>>
    @Query("SELECT * FROM own_category ORDER BY id") suspend fun allOwnCategories(): List<OwnCategoryRow>

    @Query("SELECT * FROM prompt_tokens WHERE token = :token") suspend fun token(token: String): PromptTokenRow?
    @Query("SELECT * FROM prompt_tokens WHERE tx_key IN (:keys)") suspend fun tokensFor(keys: List<String>): List<PromptTokenRow>
    @Query("SELECT * FROM prompt_tokens WHERE notification_id IN (:ids)") suspend fun tokensForNotifications(ids: List<Int>): List<PromptTokenRow>
    @Query("SELECT COALESCE(MAX(notification_id), 0) FROM prompt_tokens") suspend fun maxNotificationId(): Int

    /** Forgets every notification token: after the message-key secret changed, none stands for an entry any more. */
    @Query("DELETE FROM prompt_tokens") suspend fun clearTokens()
}

@Dao
interface StatusDao {
    @Query("SELECT * FROM scan_status WHERE id = 0")
    fun status(): Flow<ScanStatusRow?>

    @Query("SELECT * FROM scan_status WHERE id = 0")
    suspend fun current(): ScanStatusRow?

    @Upsert
    suspend fun put(row: ScanStatusRow)

    @Query("SELECT value FROM meta WHERE name = :name")
    suspend fun meta(name: String): String?

    @Upsert
    suspend fun putMeta(row: MetaRow)

    @Query("DELETE FROM meta WHERE name = :name")
    suspend fun deleteMeta(name: String)

    /** Every meta row whose name starts with [prefix] (no wildcards of its own), as they change. */
    @Query("SELECT * FROM meta WHERE substr(name, 1, length(:prefix)) = :prefix ORDER BY name")
    fun metaStartingWith(prefix: String): Flow<List<MetaRow>>

    /** Display names given to counterparties ("alias:" + counterparty id), on every change. */
    @Query("SELECT * FROM meta WHERE name LIKE 'alias:%'")
    fun aliases(): Flow<List<MetaRow>>

    @Query("SELECT * FROM meta WHERE name LIKE 'alias:%'")
    suspend fun allAliases(): List<MetaRow>
}
