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

    @Query("SELECT message_key, template FROM messages")
    fun templates(): Flow<List<MessageTemplate>>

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

    @Query("SELECT * FROM ledger_entry_aliases")
    abstract fun aliases(): Flow<List<LedgerEntryAliasRow>>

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

    @Query("SELECT * FROM edit_category ORDER BY id") fun categories(): Flow<List<CategoryEditRow>>
    @Query("SELECT * FROM edit_note ORDER BY id") fun notes(): Flow<List<NoteEditRow>>
    @Query("SELECT * FROM edit_label ORDER BY id") fun labels(): Flow<List<LabelEditRow>>
    @Query("SELECT * FROM edit_transfer_mark ORDER BY id") fun transferMarks(): Flow<List<TransferMarkEditRow>>
    @Query("SELECT * FROM edit_link ORDER BY id") fun links(): Flow<List<LinkEditRow>>
    @Query("SELECT * FROM edit_gap_reason ORDER BY id") fun gapReasons(): Flow<List<GapReasonEditRow>>
    @Query("SELECT * FROM edit_review_dismissal ORDER BY id") fun dismissals(): Flow<List<ReviewDismissalEditRow>>

    // One-off reads for the ledger rebuild, which turns these into the engine's OwnerDecisions.
    @Query("SELECT * FROM edit_link ORDER BY id") suspend fun allLinks(): List<LinkEditRow>
    @Query("SELECT * FROM edit_transfer_mark ORDER BY id") suspend fun allTransferMarks(): List<TransferMarkEditRow>
    @Query("SELECT * FROM edit_gap_reason ORDER BY id") suspend fun allGapReasons(): List<GapReasonEditRow>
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
}
