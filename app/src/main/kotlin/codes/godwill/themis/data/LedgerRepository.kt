package codes.godwill.themis.data

import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.Outcome
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.balances.BALANCE_ACCOUNTS
import codes.godwill.themis.core.balances.BalanceAnchor
import codes.godwill.themis.core.balances.BalanceCheck
import codes.godwill.themis.core.balances.BalanceCheckRecord
import codes.godwill.themis.data.db.MetaRow
import codes.godwill.themis.core.engine.GapId
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.OwnIdentity
import codes.godwill.themis.core.engine.ReviewItem
import codes.godwill.themis.core.engine.ReviewReason
import androidx.room.withTransaction
import codes.godwill.themis.data.db.BalanceAnchorRow
import codes.godwill.themis.data.db.CategoryEditRow
import codes.godwill.themis.data.db.MessageStamp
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.shareIn
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import codes.godwill.themis.core.categories.Catalog
import codes.godwill.themis.core.categories.CategoryId
import codes.godwill.themis.core.categories.OwnCategorySet
import codes.godwill.themis.core.categories.CategoryResult
import codes.godwill.themis.core.categories.CounterpartyId
import codes.godwill.themis.core.categories.FirstRunGroup
import codes.godwill.themis.core.categories.FirstRunPlan
import codes.godwill.themis.core.categories.PersonMode
import codes.godwill.themis.core.insights.AllInsights
import codes.godwill.themis.core.insights.Insight
import codes.godwill.themis.core.insights.InsightValue
import codes.godwill.themis.core.insights.headline
import android.content.ContentResolver
import android.net.Uri
import codes.godwill.themis.export.ExportResult
import codes.godwill.themis.export.ImportResult
import codes.godwill.themis.export.LabelBackup
import java.io.InputStream
import java.io.OutputStream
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
    /** The owner's categories, prompts and the insights built on them. */
    val categories: CategoryStore = CategoryStore(db, clock),
    /** Where a notification asked the app to go. */
    val deepLinks: DeepLinks = DeepLinks(),
    /** Called with the entries an answer labelled, so their notifications go away. Must not throw. */
    private val onLabelled: suspend (Collection<TransactionKey>) -> Unit = {},
    /** Quiet hours and the weekly summary; null where notifications are not wired (some tests). */
    val notifications: NotificationControls? = null,
    /** Takes away the notifications with these ids. Must not throw. */
    private val cancelNotifications: suspend (Collection<Int>) -> Unit = {},
    /** Takes away every prompt on show. Must not throw. */
    private val cancelAllPrompts: () -> Unit = {},
    /** Where shared flows run while collected. */
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val backup = LabelBackup(db, ingestor, clock, cancelAllPrompts = cancelAllPrompts)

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

    /** Each stored message's sender, outcome, time and event kind, for the message-reading health screen. Never a key or text. */
    fun messageStamps(): Flow<List<MessageStamp>> = db.messages().stamps()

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

    // ---- Balances the owner gives -------------------------------------------------------------------

    /**
     * Every balance the owner gave, oldest first. A row whose account is not one that carries a
     * balance, or whose currency is not three capital letters, is skipped rather than failing the screen.
     */
    fun balanceAnchors(): Flow<List<BalanceAnchor>> = db.edits().balanceAnchors().map { rows -> rows.mapNotNull(::anchorOf) }

    /**
     * The owner says [account] holds [amount] now. Kept as a new row (an update never erases what an
     * earlier figure said about earlier months); the balances read it from the next state. No
     * rebuild: the ledger does not depend on it. Refuses an account that carries no balance.
     */
    suspend fun setBalanceAnchor(account: Provider, amount: Money) {
        require(account in BALANCE_ACCOUNTS) { "That account carries no balance." }
        db.edits().insert(BalanceAnchorRow(account = account.name, amountMinor = amount.minorUnits, currency = amount.currency, atMs = clock()))
    }

    private fun anchorOf(row: BalanceAnchorRow): BalanceAnchor? {
        val account = Provider.entries.firstOrNull { it.name == row.account }?.takeIf { it in BALANCE_ACCOUNTS } ?: return null
        val amount = runCatching { Money(row.amountMinor, row.currency) }.getOrNull() ?: return null
        return BalanceAnchor(account, amount, row.atMs, confirmed = row.confirmed)
    }

    // ---- The balance check ------------------------------------------------------------------------

    /**
     * What the app remembers about asking each account's balance check (core BalanceCheck): when the
     * owner last answered, and until when "Ask me later" holds. Kept as meta rows, one pair per
     * account; an unreadable value is skipped.
     */
    fun balanceChecks(): Flow<List<BalanceCheckRecord>> = db.status().metaStartingWith(CHECK_PREFIX).map { rows ->
        val values = rows.associate { it.name to it.value.toLongOrNull() }
        BALANCE_ACCOUNTS.mapNotNull { p ->
            val answered = values["$CHECK_PREFIX${p.name}.answered"]
            val snoozed = values["$CHECK_PREFIX${p.name}.snoozed"]
            if (answered == null && snoozed == null) null else BalanceCheckRecord(p, answered, snoozed)
        }
    }

    /**
     * "Right": the owner says [account] holds [amount], the worked-out figure they were shown. Stored
     * as a balance marked confirmed (not typed), and the check is answered for today.
     */
    suspend fun confirmBalance(account: Provider, amount: Money) {
        require(account in BALANCE_ACCOUNTS) { "That account carries no balance." }
        val now = clock()
        db.edits().insert(BalanceAnchorRow(account = account.name, amountMinor = amount.minorUnits, currency = amount.currency, atMs = now, confirmed = true))
        db.status().putMeta(MetaRow("$CHECK_PREFIX${account.name}.answered", now.toString()))
    }

    /**
     * Any other answer to the check: "Not quite" (the owner types the figure through [setBalanceAnchor])
     * or, with [later], "Ask me later", which also holds the question for [BalanceCheck.SNOOZE_DAYS] days.
     */
    suspend fun answerBalanceCheck(account: Provider, later: Boolean) {
        require(account in BALANCE_ACCOUNTS) { "That account carries no balance." }
        val now = clock()
        db.status().putMeta(MetaRow("$CHECK_PREFIX${account.name}.answered", now.toString()))
        if (later) db.status().putMeta(MetaRow("$CHECK_PREFIX${account.name}.snoozed", BalanceCheck.snoozeUntil(now).toString()))
    }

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
     * nothing pairs with it). False: the owner says it is not a transfer at all; the engine never
     * pairs it on its own or makes it a one-sided transfer, so it counts as the spending or income
     * it is ([codes.godwill.themis.core.engine.OwnerDecisions.notTransfers]). A false mark made
     * before this meaning, when it only put the review item aside, is read the same way. Null:
     * let the engine decide.
     */
    suspend fun markAsTransfer(key: TransactionKey, isTransfer: Boolean?): ScanResult {
        db.edits().insert(TransferMarkEditRow(txKey = key.value, isTransfer = isTransfer, madeAtMs = clock()))
        return ingestor.rebuildLedger(ScanTrigger.OWNER_EDIT)
    }

    /** [markAsTransfer] false for each of [keys] (both sides of one transfer), with one rebuild. */
    suspend fun markNotTransfers(keys: List<TransactionKey>): ScanResult = markTransfers(keys, false)

    /** [markAsTransfer] for each of [keys] with one rebuild: null takes the marks off ("Undo" of [markNotTransfers]). */
    suspend fun markTransfers(keys: List<TransactionKey>, isTransfer: Boolean?): ScanResult {
        val now = clock()
        keys.distinct().forEach { db.edits().insert(TransferMarkEditRow(txKey = it.value, isTransfer = isTransfer, madeAtMs = now)) }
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

    /**
     * Confirms [out] and [into] as one transfer and takes back any mark on [clearMarks], in one
     * transaction with one rebuild: both are written, or neither is.
     */
    suspend fun confirmTransferLinkClearingMarks(out: TransactionKey, into: TransactionKey, clearMarks: List<TransactionKey>): ScanResult {
        val now = clock()
        db.withTransaction {
            clearMarks.distinct().forEach { db.edits().insert(TransferMarkEditRow(txKey = it.value, isTransfer = null, madeAtMs = now)) }
            db.edits().insert(LinkEditRow(kind = LinkKind.TRANSFER.name, fromKey = out.value, toKey = into.value, confirmed = true, madeAtMs = now))
        }
        return ingestor.rebuildLedger(ScanTrigger.OWNER_EDIT)
    }

    /** Takes back the owner's answer on [out] and [into] (an Undo): the engine pairs them, or not, on its own again. */
    suspend fun withdrawTransferLink(out: TransactionKey, into: TransactionKey): ScanResult {
        db.edits().insert(LinkEditRow(kind = LinkKind.TRANSFER_CLEAR.name, fromKey = out.value, toKey = into.value, confirmed = false, madeAtMs = clock()))
        return ingestor.rebuildLedger(ScanTrigger.OWNER_EDIT)
    }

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

    // ---- Categories (phase 6) -------------------------------------------------------------------------

    /** What [key]'s entry means now: its category (or null), the rule that decided it, who it was with, and three suggestions. */
    fun categoryFor(key: TransactionKey): Flow<CategoryResult> = categories.categoryFor(key)

    /** The "always this?" mode already chosen for the person [key]'s entry was with; null for a first answer or no person. */
    fun personModeFor(key: TransactionKey): Flow<PersonMode?> = categories.personModeFor(key)

    /** The category of every entry in [month] (Nairobi time), by its current key; null where the app would ask. */
    fun monthCategories(month: YearMonth): Flow<Map<TransactionKey, CategoryId?>> = categories.monthCategories(month)

    /**
     * The owner's answer for [key]'s entry. Stored as the right memory: for a merchant, an answer
     * for that merchant (applied to every entry with it, past and future); for a person, an answer
     * for that person in this direction with [personMode] ("always this" stores the category,
     * "ask each time" labels this entry only); for an entry that names nobody, this entry only.
     * [personMode] null keeps the mode already chosen for the person, or "always this" for a
     * first answer. Every answer also counts towards the counterparty's suggestions. A non-blank
     * [note] is saved with the entry. Categories are not an engine input, so no ledger rebuild is
     * needed: every category flow updates at once. Does nothing when no entry has [key].
     */
    suspend fun answerCategory(key: TransactionKey, category: CategoryId, personMode: PersonMode?, note: String?) {
        answerCategory(key, category, personMode, note, PersonMode.ALWAYS_THIS)
    }

    /** As [answerCategory], with [personDefault] as a person's mode when neither the caller nor the memory gives one. */
    internal suspend fun answerCategory(
        key: TransactionKey,
        category: CategoryId,
        personMode: PersonMode?,
        note: String?,
        personDefault: PersonMode,
    ): Boolean {
        val entry = db.withTransaction { db.ledger().entryNow(key.value) }?.toEntry() ?: return false
        categories.answer(entry, category, personMode, note, personDefault)
        onLabelled(listOf(entry.key) + entry.aliases)
        return true
    }

    /** Entries the AI chat labelled: their "what was this for?" prompts go away, as after an answer here. */
    suspend fun labelled(keys: Collection<TransactionKey>) = onLabelled(keys)

    /** The first-run pass: uncategorised spending grouped by merchant and person, biggest first. */
    fun firstRun(): Flow<FirstRunPlan> = categories.firstRun()

    /** The opaque id of a first-run group, for [answerGroup]; available once [firstRun] has emitted. */
    fun groupIdOf(group: FirstRunGroup): String? = categories.groupIdOf(group.counterparty)

    /** Who a counterparty is, by the name its latest entry printed; available once a category flow has read the ledger. */
    fun counterpartyName(counterparty: CounterpartyId): String? = categories.nameOf(counterparty)

    /**
     * Labels the whole first-run group [groupId] (see [groupIdOf]) with [category]: a merchant
     * answer, or a person answer with [personMode] (null is "always this"). Returns false when no
     * group has that id any more (it was labelled meanwhile).
     */
    suspend fun answerGroup(groupId: String, category: CategoryId, personMode: PersonMode?): Boolean {
        val labelled = categories.answerGroup(groupId, category, personMode)
        if (labelled.isNotEmpty()) onLabelled(labelled)
        return labelled.isNotEmpty()
    }

    /** What the picker offers: categories the ledger gives a reason for, ones the owner used, and the owner's own. */
    fun catalog(): Flow<Catalog> = categories.catalog()

    /** The owner's own categories. */
    fun ownCategories(): Flow<OwnCategorySet> = categories.ownCategories()

    /** Category names for the AI digest, the owner's own categories included. */
    suspend fun digestCategoryNames(): codes.godwill.themis.core.digest.DigestCategoryNames = categories.digestCategoryNames()

    /** Makes an own category; see [CategoryStore.createOwn]. */
    suspend fun createOwnCategory(name: String, parent: CategoryId?): CategoryStore.OwnResult = categories.createOwn(name, parent)

    /** Renames an own category; its ID and labels stay. See [CategoryStore.renameOwn]. */
    suspend fun renameOwnCategory(id: CategoryId, name: String): CategoryStore.OwnResult = categories.renameOwn(id, name)

    /** Deletes an own category, moving its labels to [moveTo] or leaving them unlabelled; see [CategoryStore.deleteOwn]. */
    suspend fun deleteOwnCategory(id: CategoryId, moveTo: CategoryId?): Boolean = categories.deleteOwn(id, moveTo)

    /** Every insight for [month]: as of now while the month runs, as of its last moment once it has ended. */
    fun insights(month: YearMonth): Flow<AllInsights> = monthInsights(month).map { it.all }

    /** The handful of observations that changed most in [month], from the same computation as [insights]. */
    fun headline(month: YearMonth): Flow<List<Insight>> = monthInsights(month).map { it.headline }

    private class MonthInsights(val all: AllInsights, val headline: List<Insight>) {
        override fun toString(): String = "MonthInsights(hidden)"
    }

    private val shared = ConcurrentHashMap<YearMonth, Flow<MonthInsights>>()

    /**
     * Stops the shared computations and waits until they have finished, Room's own clean-up (taking
     * its observers off the database) included. Call it before closing the database: a shared
     * computation stops a moment after its last collector leaves, on another thread, and closing
     * under it makes that clean-up throw there. The app's database is never closed; tests close theirs.
     */
    suspend fun close() {
        closed = true
        scope.coroutineContext[Job]?.cancelAndJoin()
        shared.clear()
    }

    /** Set by [close]: the shared work cannot start again, so asking for it fails at once instead of waiting forever. */
    @Volatile private var closed = false

    /**
     * One computation per change for [month], however many collect it: the screens collect the
     * insights and the headline together, and both come from this one emission. Shared only while
     * someone collects; when the last collector stops, the computation stops and its last value is
     * dropped, so a later collector never starts from a stale one.
     */
    private fun monthInsights(month: YearMonth): Flow<MonthInsights> = shared.also { check(!closed) { "closed" } }.getOrPut(month) {
        categories.insights(month)
            .map { all -> MonthInsights(all, headline(all, all.asOfMs)) }
            .shareIn(scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 0, replayExpirationMillis = 0), replay = 1)
    }

    /**
     * The name to show for an insight's subject: a category's name, or a merchant's or person's
     * name as printed. Null for an id nobody has (or before any insight flow has read the ledger).
     */
    fun subjectName(subject: InsightValue.Subject): String? = categories.subjectName(subject)

    /** Entries waiting for a label, newest first: prompted, held, or collected while notifications were off. */
    fun unlabelled(): Flow<List<TransactionKey>> = categories.unlabelled()

    /** The entry a notification's opaque token stands for, or null. */
    suspend fun resolveLabelToken(token: String): TransactionKey? = categories.resolveToken(token)

    /**
     * The entry a prompt's "Other…" or body tap should open, or null when there is none any more.
     * A prompt that stands for nothing (an unknown token, or an entry no longer in the ledger) is
     * taken away rather than left on show; [notificationId] is the notification's own id.
     */
    suspend fun labelTarget(token: String, notificationId: Int?): TransactionKey? {
        val key = categories.resolveToken(token)
        if (key != null && db.withTransaction { db.ledger().entryNow(key.value) } != null) return key
        dropPrompt(key, notificationId)
        return null
    }

    /**
     * A category button on a prompt: answers its entry (see [answerCategory]) and returns true.
     * When the token stands for nothing or its entry is gone, takes the notification away and
     * returns false, so a button never does nothing.
     */
    internal suspend fun answerPrompt(token: String, category: CategoryId, notificationId: Int?, personDefault: PersonMode): Boolean {
        val key = categories.resolveToken(token)
        val answered = key != null && try {
            answerCategory(key, category, personMode = null, note = null, personDefault = personDefault)
        } catch (_: IllegalArgumentException) {
            false
        }
        if (!answered) dropPrompt(key, notificationId)
        return answered
    }

    private suspend fun dropPrompt(key: TransactionKey?, notificationId: Int?) {
        key?.let { onLabelled(listOf(it)) }
        notificationId?.let { cancelNotifications(listOf(it)) }
    }

    // ---- Label backup (phase 6) ---------------------------------------------------------------------

    /**
     * Writes every owner edit, the category memory and the message-key secret to [out], encrypted
     * with [passphrase] (cleared afterwards). Never message text. See [LabelBackup] for why the
     * secret is included.
     */
    suspend fun exportLabels(out: OutputStream, passphrase: CharArray): ExportResult = backup.export(out, passphrase)

    /**
     * Reads a file made by [exportLabels] and merges it, then rebuilds; on a fresh install it also
     * adopts the file's message-key secret and reads the inbox again. Nothing is written unless
     * the whole file checks out and the install can take it (see [ImportResult.DifferentInstall]).
     */
    suspend fun importLabels(input: InputStream, passphrase: CharArray): ImportResult = backup.import(input, passphrase)

    /** As [exportLabels], to a document the owner chose with the system's file picker. */
    suspend fun exportLabelsTo(resolver: ContentResolver, uri: Uri, passphrase: CharArray): ExportResult = backup.exportTo(resolver, uri, passphrase)

    /** As [importLabels], from a document the owner chose with the system's file picker. */
    suspend fun importLabelsFrom(resolver: ContentResolver, uri: Uri, passphrase: CharArray): ImportResult = backup.importFrom(resolver, uri, passphrase)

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

        /** Meta rows of the balance check: "balance_check.ABSA.answered" and "balance_check.ABSA.snoozed". */
        private const val CHECK_PREFIX = "balance_check."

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
