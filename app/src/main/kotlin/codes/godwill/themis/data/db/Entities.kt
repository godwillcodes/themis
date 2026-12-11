package codes.godwill.themis.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/*
 * The database has four kinds of table.
 *
 *  1. Inputs, append-only: [MessageRow] and [EventRow]. A message row is never deleted, so a
 *     message the owner deletes from the phone keeps its place. Its classification columns are
 *     rewritten only when a newer parser reads it again.
 *  2. The ledger, derived: every table whose name starts with ledger_, transfers, gaps,
 *     uncounted_messages, review_ and stale_decision. Always rebuilt from the events by the core LedgerEngine and
 *     replaced as a whole in one transaction. Never edited in place.
 *  3. The owner's edits, append-only: every table whose name starts with edit_. Keyed by the
 *     stable TransactionKey (or the engine's stable GapId or ReviewId), so they survive every
 *     rebuild. The latest row for a key wins. Every rebuild passes the decisions among them
 *     (transfer and refund links, transfer marks, gap reasons) to the engine as OwnerDecisions.
 *  4. The owner's category memory and prompt record, append-only: tables whose names start with
 *     memory_ and prompt_history, keyed by stable counterparty and transaction keys. prompt_tokens
 *     is bookkeeping for notifications and is never exported.
 *
 * No table holds message text. Enum values are stored by name.
 */

/** One inbound message from an allowed sender, as its key and metadata only. Never its text. */
@Entity(tableName = "messages", indices = [Index("outcome")])
data class MessageRow(
    @PrimaryKey @ColumnInfo(name = "message_key") val messageKey: String,
    /** The sender name, normalised (trimmed, lower-case). */
    @ColumnInfo(name = "sender") val sender: String,
    @ColumnInfo(name = "received_at_ms") val receivedAtMs: Long,
    @ColumnInfo(name = "sent_at_ms") val sentAtMs: Long?,
    @ColumnInfo(name = "first_seen_at_ms") val firstSeenAtMs: Long,
    /** Version of the parser that last read the message. */
    @ColumnInfo(name = "parser_version") val parserVersion: Int,
    /** One of [OutcomeKind]. */
    @ColumnInfo(name = "outcome") val outcome: String,
    @ColumnInfo(name = "template") val template: String?,
    /** For an unknown message: the class name of the parser error, if any. Never its message. */
    @ColumnInfo(name = "failure_type") val failureType: String?,
    /**
     * The inbox row's _id when last seen, so the review screen can read the text live from the
     * phone. Null for a one-time PIN or code, whose text is never shown again.
     */
    @ColumnInfo(name = "inbox_id") val inboxId: Long?,
) {
    override fun toString(): String = "MessageRow(hidden)"
}

enum class OutcomeKind { EVENT, IGNORED, SENSITIVE, UNKNOWN }

/** The parsed fields of one message whose outcome is an event. Rewritten only by a newer parser. */
@Entity(
    tableName = "events",
    foreignKeys = [ForeignKey(entity = MessageRow::class, parentColumns = ["message_key"], childColumns = ["message_key"])],
)
data class EventRow(
    @PrimaryKey @ColumnInfo(name = "message_key") val messageKey: String,
    @ColumnInfo(name = "parser_version") val parserVersion: Int,
    @ColumnInfo(name = "provider") val provider: String,
    @ColumnInfo(name = "template") val template: String,
    @ColumnInfo(name = "kind") val kind: String,
    @ColumnInfo(name = "status") val status: String,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long?,
    @ColumnInfo(name = "amount_currency") val amountCurrency: String?,
    @ColumnInfo(name = "fee_minor") val feeMinor: Long?,
    @ColumnInfo(name = "fee_currency") val feeCurrency: String?,
    @ColumnInfo(name = "balance_minor") val balanceMinor: Long?,
    @ColumnInfo(name = "balance_currency") val balanceCurrency: String?,
    @ColumnInfo(name = "counterparty_name") val counterpartyName: String?,
    @ColumnInfo(name = "counterparty_number") val counterpartyNumber: String?,
    @ColumnInfo(name = "account_reference") val accountReference: String?,
    @ColumnInfo(name = "location") val location: String?,
    @ColumnInfo(name = "country_code") val countryCode: String?,
    @ColumnInfo(name = "counterparty_institution") val counterpartyInstitution: String?,
    @ColumnInfo(name = "energy_wh") val energyWh: Long?,
    @ColumnInfo(name = "primary_id") val primaryId: String?,
    @ColumnInfo(name = "secondary_id") val secondaryId: String?,
    /** ISO local date-time, read as Nairobi time. */
    @ColumnInfo(name = "printed_time") val printedTime: String?,
    @ColumnInfo(name = "sent_at_ms") val sentAtMs: Long?,
    @ColumnInfo(name = "received_at_ms") val receivedAtMs: Long,
) {
    override fun toString(): String = "EventRow(hidden)"
}

// ---- The ledger (derived) -----------------------------------------------------------------------

@Entity(tableName = "ledger_entries", indices = [Index("occurred_at_ms"), Index(value = ["position"], unique = true)])
data class LedgerEntryRow(
    @PrimaryKey @ColumnInfo(name = "tx_key") val txKey: String,
    /** Place in the engine's time order. */
    @ColumnInfo(name = "position") val position: Int,
    @ColumnInfo(name = "account") val account: String,
    @ColumnInfo(name = "kind") val kind: String,
    @ColumnInfo(name = "status") val status: String,
    @ColumnInfo(name = "treatment") val treatment: String,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    @ColumnInfo(name = "amount_currency") val amountCurrency: String,
    @ColumnInfo(name = "fee_minor") val feeMinor: Long?,
    @ColumnInfo(name = "fee_currency") val feeCurrency: String?,
    @ColumnInfo(name = "occurred_at_ms") val occurredAtMs: Long,
    @ColumnInfo(name = "time_is_approximate") val timeIsApproximate: Boolean,
    @ColumnInfo(name = "counterparty_name") val counterpartyName: String?,
    @ColumnInfo(name = "counterparty_number") val counterpartyNumber: String?,
    @ColumnInfo(name = "counterparty_institution") val counterpartyInstitution: String?,
    @ColumnInfo(name = "account_reference") val accountReference: String?,
    @ColumnInfo(name = "location") val location: String?,
    @ColumnInfo(name = "country_code") val countryCode: String?,
    @ColumnInfo(name = "balance_minor") val balanceMinor: Long?,
    @ColumnInfo(name = "balance_currency") val balanceCurrency: String?,
    @ColumnInfo(name = "energy_wh") val energyWh: Long?,
    @ColumnInfo(name = "refund_of") val refundOf: String?,
    /** True when the owner confirmed [refundOf]. */
    @ColumnInfo(name = "refund_link_confirmed") val refundLinkConfirmed: Boolean,
    /** True when the engine took [feeMinor] out of the printed amount rather than reading it beside the amount. */
    @ColumnInfo(name = "fee_inferred", defaultValue = "0") val feeInferred: Boolean = false,
) {
    override fun toString(): String = "LedgerEntryRow(hidden)"
}

/** The messages behind each entry. A message belongs to at most one entry, which the key enforces. */
@Entity(tableName = "ledger_entry_messages", indices = [Index("tx_key")])
data class LedgerEntryMessageRow(
    @PrimaryKey @ColumnInfo(name = "message_key") val messageKey: String,
    @ColumnInfo(name = "tx_key") val txKey: String,
) {
    override fun toString(): String = "LedgerEntryMessageRow(hidden)"
}

/** Earlier keys an entry has been known by, so edits made under them still find it. */
@Entity(tableName = "ledger_entry_aliases", primaryKeys = ["tx_key", "alias_key"], indices = [Index("alias_key")])
data class LedgerEntryAliasRow(
    @ColumnInfo(name = "tx_key") val txKey: String,
    @ColumnInfo(name = "alias_key") val aliasKey: String,
) {
    override fun toString(): String = "LedgerEntryAliasRow(hidden)"
}

/** Provider IDs seen on the messages merged into an entry. */
@Entity(tableName = "ledger_entry_ids", primaryKeys = ["tx_key", "provider_id"])
data class LedgerEntryIdRow(
    @ColumnInfo(name = "tx_key") val txKey: String,
    @ColumnInfo(name = "provider_id") val providerId: String,
) {
    override fun toString(): String = "LedgerEntryIdRow(hidden)"
}

/** A transfer. Either side may be missing (a one-sided transfer), never both. */
@Entity(tableName = "transfers", indices = [Index("transfer_id")])
data class TransferRow(
    @PrimaryKey @ColumnInfo(name = "position") val position: Int,
    /** The engine's TransferId, derived from the two sides. Stored so an edit can find its transfer. */
    @ColumnInfo(name = "transfer_id") val transferId: String,
    @ColumnInfo(name = "out_key") val outKey: String?,
    @ColumnInfo(name = "into_key") val intoKey: String?,
    @ColumnInfo(name = "matched_by") val matchedBy: String,
) {
    override fun toString(): String = "TransferRow(hidden)"
}

@Entity(tableName = "gaps", indices = [Index("gap_id")])
data class GapRow(
    @PrimaryKey @ColumnInfo(name = "position") val position: Int,
    /** The engine's GapId, derived from the entries either side of the gap. Owner reasons are keyed on it. */
    @ColumnInfo(name = "gap_id") val gapId: String,
    /** The entry before the gap. */
    @ColumnInfo(name = "after_key") val afterKey: String,
    /** The entry after the gap. */
    @ColumnInfo(name = "before_key") val beforeKey: String,
    @ColumnInfo(name = "difference_minor") val differenceMinor: Long,
    @ColumnInfo(name = "difference_currency") val differenceCurrency: String,
    /** The owner's reason code, applied by the engine from [GapReasonEditRow]. */
    @ColumnInfo(name = "reason_code") val reasonCode: String?,
) {
    override fun toString(): String = "GapRow(hidden)"
}

/** Messages kept in the ledger but never counted, each with its one reason. */
@Entity(tableName = "uncounted_messages", indices = [Index(value = ["position"], unique = true)])
data class UncountedMessageRow(
    @PrimaryKey @ColumnInfo(name = "message_key") val messageKey: String,
    @ColumnInfo(name = "position") val position: Int,
    @ColumnInfo(name = "kind") val kind: String,
    @ColumnInfo(name = "reason") val reason: String,
) {
    override fun toString(): String = "UncountedMessageRow(hidden)"
}

@Entity(tableName = "review_items", indices = [Index("review_id")])
data class ReviewItemRow(
    @PrimaryKey @ColumnInfo(name = "position") val position: Int,
    /** The engine's ReviewId, derived from the reason and the keys. Stable across rebuilds. */
    @ColumnInfo(name = "review_id") val reviewId: String,
    @ColumnInfo(name = "reason") val reason: String,
) {
    override fun toString(): String = "ReviewItemRow(hidden)"
}

@Entity(tableName = "review_item_entries", primaryKeys = ["item_position", "ordinal"])
data class ReviewItemEntryRow(
    @ColumnInfo(name = "item_position") val itemPosition: Int,
    @ColumnInfo(name = "ordinal") val ordinal: Int,
    @ColumnInfo(name = "tx_key") val txKey: String,
) {
    override fun toString(): String = "ReviewItemEntryRow(hidden)"
}

@Entity(tableName = "review_item_messages", primaryKeys = ["item_position", "ordinal"])
data class ReviewItemMessageRow(
    @ColumnInfo(name = "item_position") val itemPosition: Int,
    @ColumnInfo(name = "ordinal") val ordinal: Int,
    @ColumnInfo(name = "message_key") val messageKey: String,
) {
    override fun toString(): String = "ReviewItemMessageRow(hidden)"
}

/** An owner decision that matched nothing in the latest build, so the engine ignored it. */
@Entity(tableName = "stale_decisions")
data class StaleDecisionRow(
    @PrimaryKey @ColumnInfo(name = "position") val position: Int,
    /** One of the engine's DecisionKind. */
    @ColumnInfo(name = "kind") val kind: String,
    @ColumnInfo(name = "gap_id") val gapId: String?,
) {
    override fun toString(): String = "StaleDecisionRow(hidden)"
}

@Entity(tableName = "stale_decision_keys", primaryKeys = ["decision_position", "ordinal"])
data class StaleDecisionKeyRow(
    @ColumnInfo(name = "decision_position") val decisionPosition: Int,
    @ColumnInfo(name = "ordinal") val ordinal: Int,
    @ColumnInfo(name = "tx_key") val txKey: String,
) {
    override fun toString(): String = "StaleDecisionKeyRow(hidden)"
}

// ---- The owner's edits (append-only) -----------------------------------------------------------
// Order is the AUTOINCREMENT id: the order rows were inserted, which SQLite never reuses or
// reorders. made_at_ms is the phone's clock at the time, kept for display only, because the
// clock can be wrong or move backwards and must never decide which answer is the latest.

/** A category set on a transaction, or cleared (null). */
@Entity(tableName = "edit_category", indices = [Index("tx_key")])
data class CategoryEditRow(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "tx_key") val txKey: String,
    @ColumnInfo(name = "category") val category: String?,
    @ColumnInfo(name = "made_at_ms") val madeAtMs: Long,
) {
    override fun toString(): String = "CategoryEditRow(hidden)"
}

/** A note set on a transaction, or cleared (null). */
@Entity(tableName = "edit_note", indices = [Index("tx_key")])
data class NoteEditRow(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "tx_key") val txKey: String,
    @ColumnInfo(name = "note") val note: String?,
    @ColumnInfo(name = "made_at_ms") val madeAtMs: Long,
) {
    override fun toString(): String = "NoteEditRow(hidden)"
}

/** A label added to (present) or removed from a transaction. */
@Entity(tableName = "edit_label", indices = [Index("tx_key")])
data class LabelEditRow(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "tx_key") val txKey: String,
    @ColumnInfo(name = "label") val label: String,
    @ColumnInfo(name = "present") val present: Boolean,
    @ColumnInfo(name = "made_at_ms") val madeAtMs: Long,
) {
    override fun toString(): String = "LabelEditRow(hidden)"
}

/** The owner marking a transaction as a transfer (true), as not one (false), or clearing the mark (null). */
@Entity(tableName = "edit_transfer_mark", indices = [Index("tx_key")])
data class TransferMarkEditRow(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "tx_key") val txKey: String,
    @ColumnInfo(name = "is_transfer") val isTransfer: Boolean?,
    @ColumnInfo(name = "made_at_ms") val madeAtMs: Long,
) {
    override fun toString(): String = "TransferMarkEditRow(hidden)"
}

/** The owner confirming (or rejecting) a link the engine guessed: a refund to its debit, or two sides of a transfer. */
@Entity(tableName = "edit_link", indices = [Index("from_key"), Index("to_key")])
data class LinkEditRow(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    /** One of [LinkKind]. */
    @ColumnInfo(name = "kind") val kind: String,
    @ColumnInfo(name = "from_key") val fromKey: String,
    @ColumnInfo(name = "to_key") val toKey: String,
    @ColumnInfo(name = "confirmed") val confirmed: Boolean,
    @ColumnInfo(name = "made_at_ms") val madeAtMs: Long,
) {
    override fun toString(): String = "LinkEditRow(hidden)"
}

enum class LinkKind {
    REFUND,
    TRANSFER,

    /** Takes back the owner's answer on a transfer pair (an Undo), so the engine decides it again. */
    TRANSFER_CLEAR,
}

/** The owner's reason for a balance gap, keyed by the engine's GapId, or cleared (null). */
@Entity(tableName = "edit_gap_reason", indices = [Index("gap_id")])
data class GapReasonEditRow(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "gap_id") val gapId: String,
    @ColumnInfo(name = "reason_code") val reasonCode: String?,
    @ColumnInfo(name = "made_at_ms") val madeAtMs: Long,
) {
    override fun toString(): String = "GapReasonEditRow(hidden)"
}

/**
 * The owner putting a review item aside ("leave as is") without changing how anything counts,
 * or bringing it back (dismissed false). Keyed by the engine's ReviewId, or "unknown:" plus the
 * message key for an unread message.
 */
@Entity(tableName = "edit_review_dismissal", indices = [Index("review_id")])
data class ReviewDismissalEditRow(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "review_id") val reviewId: String,
    @ColumnInfo(name = "dismissed") val dismissed: Boolean,
    @ColumnInfo(name = "made_at_ms") val madeAtMs: Long,
) {
    override fun toString(): String = "ReviewDismissalEditRow(hidden)"
}

// ---- Category memory (append-only, the owner's own) ---------------------------------------------
// Keyed by the core's stable CounterpartyId text ("m:" merchant identity, "p:" person), never by a
// message. Order is the AUTOINCREMENT id, as for the edit tables: the latest row for a key wins.
// Category text is read through CategoryTree.resolve, so an answer stored under an earlier ID still
// applies after the list changes; text that resolves to nothing is ignored, never guessed.

/** The owner's category for a merchant identity, or cleared (null). Applies to every entry with it. */
@Entity(tableName = "memory_merchant", indices = [Index("counterparty")])
data class MerchantAnswerRow(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "counterparty") val counterparty: String,
    @ColumnInfo(name = "category") val category: String?,
    @ColumnInfo(name = "made_at_ms") val madeAtMs: Long,
) {
    override fun toString(): String = "MerchantAnswerRow(hidden)"
}

/**
 * The owner's answer for a person in one direction (core PersonKey): "always this" with a
 * category, or "ask each time" (category null). Only "always this" ever categorises anything.
 */
@Entity(tableName = "memory_person", indices = [Index("person", "direction")])
data class PersonAnswerRow(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "person") val person: String,
    /** One of the core MoneyDirection. */
    @ColumnInfo(name = "direction") val direction: String,
    /** One of the core PersonMode. */
    @ColumnInfo(name = "mode") val mode: String,
    @ColumnInfo(name = "category") val category: String?,
    @ColumnInfo(name = "made_at_ms") val madeAtMs: Long,
) {
    override fun toString(): String = "PersonAnswerRow(hidden)"
}

/** One answer given for a counterparty, counted to put the owner's usual categories first in suggestions. */
@Entity(tableName = "memory_answer_history", indices = [Index("counterparty")])
data class AnswerHistoryRow(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "counterparty") val counterparty: String,
    @ColumnInfo(name = "category") val category: String,
    @ColumnInfo(name = "made_at_ms") val madeAtMs: Long,
) {
    override fun toString(): String = "AnswerHistoryRow(hidden)"
}

/**
 * One change to one of the owner's own categories (core OwnCategoryEdit): made or renamed (a
 * name), or deleted (null). Append-only like every owner edit: the latest row for a category ID
 * wins, and the first row is when it was made. The name is the owner's own text, so [toString]
 * never prints it.
 */
@Entity(tableName = "own_category", indices = [Index("category_id")])
data class OwnCategoryRow(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    /** The own category's stable ID ("own_..." or "group.own_..."), never changed by a rename. */
    @ColumnInfo(name = "category_id") val categoryId: String,
    @ColumnInfo(name = "name") val name: String?,
    @ColumnInfo(name = "made_at_ms") val madeAtMs: Long,
) {
    override fun toString(): String = "OwnCategoryRow(hidden)"
}

/**
 * One "what was this for?" prompt the app raised: a posted notification, or (without the
 * notification permission) an entry put on the unlabelled list. Feeds the core PromptHistory:
 * the entry, plus its merchant or its person and direction, are never asked about again.
 */
@Entity(tableName = "prompt_history", indices = [Index("tx_key")])
data class PromptRow(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    @ColumnInfo(name = "tx_key") val txKey: String,
    /** The merchant asked about ("m:..."), or null for a person or an entry that names nobody. */
    @ColumnInfo(name = "merchant") val merchant: String?,
    /** The person asked about ("p:..."), with [personDirection]; null otherwise. */
    @ColumnInfo(name = "person") val person: String?,
    @ColumnInfo(name = "person_direction") val personDirection: String?,
    /** True when a notification was posted; false when the prompt went to the unlabelled list only. */
    @ColumnInfo(name = "posted") val posted: Boolean,
    @ColumnInfo(name = "made_at_ms") val madeAtMs: Long,
) {
    override fun toString(): String = "PromptRow(hidden)"
}

/**
 * The opaque token a notification carries instead of a transaction key: random, made once per
 * prompt, and only meaningful to this database. Never exported.
 */
@Entity(tableName = "prompt_tokens", indices = [Index("tx_key")])
data class PromptTokenRow(
    @PrimaryKey @ColumnInfo(name = "token") val token: String,
    @ColumnInfo(name = "tx_key") val txKey: String,
    /** The notification's id, so an answer given anywhere can take the notification away. */
    @ColumnInfo(name = "notification_id") val notificationId: Int,
    @ColumnInfo(name = "made_at_ms") val madeAtMs: Long,
) {
    override fun toString(): String = "PromptTokenRow(hidden)"
}

// ---- Bookkeeping -------------------------------------------------------------------------------

/** Small named values, such as the fingerprint of the message-key secret. Never a secret itself. */
@Entity(tableName = "meta")
data class MetaRow(
    @PrimaryKey @ColumnInfo(name = "name") val name: String,
    @ColumnInfo(name = "value") val value: String,
) {
    override fun toString(): String = "MetaRow(hidden)"
}

/** The latest scan, as one row, so its status survives the process. */
@Entity(tableName = "scan_status")
data class ScanStatusRow(
    @PrimaryKey @ColumnInfo(name = "id") val id: Int = 0,
    @ColumnInfo(name = "running") val running: Boolean,
    @ColumnInfo(name = "trigger") val trigger: String?,
    @ColumnInfo(name = "started_at_ms") val startedAtMs: Long?,
    @ColumnInfo(name = "finished_at_ms") val finishedAtMs: Long?,
    /** One of ScanResult.Kind, or null before the first scan finishes. */
    @ColumnInfo(name = "result") val result: String?,
    @ColumnInfo(name = "error_type") val errorType: String?,
    @ColumnInfo(name = "messages_read") val messagesRead: Int,
    @ColumnInfo(name = "messages_new") val messagesNew: Int,
    @ColumnInfo(name = "messages_reread") val messagesReread: Int,
    @ColumnInfo(name = "last_success_at_ms") val lastSuccessAtMs: Long?,
)

/**
 * A balance the owner gave for one account (core BalanceAnchor): Absa's alerts print none, so
 * the owner can say what the account holds. True at [atMs], the moment it was entered; the
 * balance walk carries it forward with every later movement until a printed balance (or a newer
 * figure) replaces it. Append-only like every owner edit: an update is a newer row, and earlier
 * rows still say what earlier months held. [amountMinor] may be below zero (an overdrawn
 * account). The amount is private, so [toString] never prints it.
 */
@Entity(tableName = "balance_anchor")
data class BalanceAnchorRow(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "id") val id: Long = 0,
    /** The core Provider's name, such as "ABSA". */
    @ColumnInfo(name = "account") val account: String,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    @ColumnInfo(name = "currency") val currency: String,
    @ColumnInfo(name = "at_ms") val atMs: Long,
    /**
     * True when the owner answered "Right" to the balance check (core BalanceCheck): the amount is
     * the worked-out figure they confirmed, not one they typed. Version 5; older rows are typed.
     */
    @ColumnInfo(name = "confirmed", defaultValue = "0") val confirmed: Boolean = false,
) {
    override fun toString(): String = "BalanceAnchorRow($account, hidden)"
}
