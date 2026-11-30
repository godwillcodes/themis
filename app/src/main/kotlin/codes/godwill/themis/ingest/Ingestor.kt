package codes.godwill.themis.ingest

import androidx.room.withTransaction
import codes.godwill.themis.core.Classifier
import codes.godwill.themis.core.KeyMaker
import codes.godwill.themis.core.Outcome
import codes.godwill.themis.core.RawMessage
import codes.godwill.themis.core.SenderParser
import codes.godwill.themis.core.engine.EngineSettings
import codes.godwill.themis.core.engine.LedgerBuilder
import codes.godwill.themis.core.engine.LedgerEngine
import codes.godwill.themis.core.engine.OwnIdentity
import codes.godwill.themis.data.db.EventRow
import codes.godwill.themis.data.db.MessageRow
import codes.godwill.themis.data.db.MetaRow
import codes.godwill.themis.data.db.OutcomeKind
import codes.godwill.themis.data.db.ScanStatusRow
import codes.godwill.themis.data.db.ThemisDatabase
import codes.godwill.themis.data.db.ownerDecisions
import codes.godwill.themis.data.db.toEvent
import codes.godwill.themis.data.db.toRow
import codes.godwill.themis.data.db.toRows
import codes.godwill.themis.data.keys.KeySecretUnavailable
import codes.godwill.themis.data.keys.MessageKeySecretStore
import codes.godwill.themis.data.keys.ReplaceableSecret
import codes.godwill.themis.data.keys.SecretSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What started a scan. Recorded in the scan status; every trigger runs the same read. */
enum class ScanTrigger { FIRST_RUN, APP_OPEN, SMS_RECEIVED, DAILY, MANUAL, SETTINGS_CHANGED, OWNER_EDIT }

data class ScanResult(
    val kind: Kind,
    val messagesRead: Int = 0,
    val messagesNew: Int = 0,
    val messagesReread: Int = 0,
    /** A class name only, never an error message. */
    val errorType: String? = null,
) {
    enum class Kind {
        OK,
        /** READ_SMS is not granted or was revoked. Nothing was changed. */
        NO_PERMISSION,
        /** The SMS provider failed. Nothing was changed. */
        PROVIDER_ERROR,
        /** The message-key secret cannot be read, or differs from the one the database was built with. Nothing was changed. */
        KEY_UNAVAILABLE,
        /** Storing messages failed. Nothing was changed. */
        STORE_FAILED,
        /** Messages were stored but the ledger could not be rebuilt; the previous ledger stays. */
        LEDGER_FAILED,
        /**
         * The scan was stopped before it finished (the app closed, or WorkManager replaced it with
         * a newer scan). Writes are in transactions, so each step either happened or did not; the
         * next scan completes the work. Not a failure: the screens treat it as still loading.
         */
        CANCELLED,
    }

    /** Worth trying again later without anything changing on the phone. */
    val transient: Boolean get() = kind == Kind.PROVIDER_ERROR || kind == Kind.STORE_FAILED || kind == Kind.LEDGER_FAILED
}

/**
 * The single ingestion path. Every trigger (first run, app open, a new SMS, the daily job)
 * calls [scan], which reads the inbox through [Inbox.readAllowed] and is idempotent:
 *
 *  - a message is identified by its key, so a message already stored is never stored again;
 *  - messages and events are never deleted, so a message deleted from the phone keeps its
 *    transaction (the one exception, [restoreSecret], clears them only when every one is still
 *    in the inbox and reads them again at once);
 *  - a stored message whose parser is now newer is read again, if it is still in the inbox;
 *  - the ledger is rebuilt from all stored events by the core engine and replaced in one
 *    transaction. The owner's edits live in their own tables and are never touched; the
 *    decisions among them are passed to the engine on every rebuild, so they survive rescans.
 *
 * Scans never run at the same time within the process.
 */
class Ingestor(
    private val db: ThemisDatabase,
    private val inbox: Inbox,
    private val secrets: SecretSource,
    private val identity: suspend () -> OwnIdentity,
    private val parsers: List<SenderParser>,
    private val clock: () -> Long = System::currentTimeMillis,
    private val engine: LedgerBuilder = LedgerEngine(),
    private val engineSettings: EngineSettings = EngineSettings(),
    /** The moment pending holds are aged against; null ages them against the latest message, as a one-off import does. */
    private val asOf: () -> Long? = clock,
    /**
     * Runs after every successful rebuild, still inside the scan lock: the "what was this for?"
     * pass, which must see merged entries only, never one SMS at a time. It must not throw.
     */
    private val afterRebuild: suspend () -> Unit = {},
) {
    private val mutex = Mutex()

    /** Normalised sender name to the version of the parser that reads it. */
    private val versions: Map<String, Int> =
        parsers.flatMap { p -> p.senders.map { RawMessage.normaliseSender(it) to p.version } }.toMap()

    /** The senders the inbox query is filtered to. The same set the classifier accepts. */
    val allowedSenders: Set<String> = versions.keys

    suspend fun scan(trigger: ScanTrigger): ScanResult = mutex.withLock { tracked(trigger) { scanLocked() } }

    /**
     * Settles a secret change a crash interrupted (see [ReplaceableSecret]): a staged secret whose
     * fingerprint the database holds was committed and is made current; any other never was and
     * is discarded. Runs, under the scan lock, before anything reads the secret, so the first
     * scan after a restart sees the secret and the database agreeing. Failing here only leaves the
     * staged secret for the next try; the key check then reports any mismatch.
     */
    private suspend fun reconcileStagedSecret() {
        val store = secrets as? ReplaceableSecret ?: return
        try {
            val staged = store.stagedFingerprint() ?: return
            if (staged == db.status().meta(META_KEY_FINGERPRINT)) store.promote() else store.discardStaged()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
        }
    }

    /**
     * Rebuilds the ledger from stored events without reading the inbox: after the owner's
     * accounts change, or after an owner decision.
     */
    suspend fun rebuildLedger(trigger: ScanTrigger = ScanTrigger.SETTINGS_CHANGED): ScanResult =
        mutex.withLock { tracked(trigger) { rebuildOrFailure() ?: ScanResult(ScanResult.Kind.OK) } }

    /**
     * Runs [work] with the status marked running, and always records how it ended, so the status
     * never stays "running": a result, [ScanResult.Kind.CANCELLED] when the coroutine was
     * cancelled (rethrown), or [ScanResult.Kind.STORE_FAILED] with the class name for anything
     * unexpected (returned, never thrown, so a worker cannot crash on it).
     */
    private suspend fun tracked(trigger: ScanTrigger, work: suspend () -> ScanResult): ScanResult {
        val startedAt = clock()
        markRunning(trigger, startedAt)
        var result = ScanResult(ScanResult.Kind.CANCELLED)
        try {
            result = try {
                work()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ScanResult(ScanResult.Kind.STORE_FAILED, errorType = error::class.simpleName ?: "Exception")
            }
            return result
        } finally {
            withContext(NonCancellable) { finish(trigger, startedAt, result) }
        }
    }

    /**
     * [message] as the current parsers and secret read it, or null if it is not read at all.
     * Throws [KeySecretUnavailable] when the secret cannot be read.
     */
    fun classifyNow(message: RawMessage): Classifier.Classified? = classifier(secrets.secret()).classify(message)

    /** The key the scan path gives [message], or null if it is not read at all. */
    fun keyOf(message: RawMessage): String? = classifyNow(message)?.key?.value

    internal fun classifier(secret: ByteArray) = Classifier(parsers, KeyMaker(secret))

    private suspend fun scanLocked(): ScanResult {
        reconcileStagedSecret()
        val secret = try {
            secrets.secret()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // MessageKeySecretStore wraps every failure in KeySecretUnavailable; any other source
            // that throws is treated the same, never as a reason to make a new secret.
            return ScanResult(ScanResult.Kind.KEY_UNAVAILABLE, errorType = "KeySecretUnavailable")
        }
        keyCheck(secret)?.let { return it }

        val rows = when (val read = withContext(Dispatchers.IO) { inbox.readAllowed(allowedSenders) }) {
            is InboxRead.Rows -> read.rows
            InboxRead.NoPermission -> return ScanResult(ScanResult.Kind.NO_PERMISSION)
            is InboxRead.Failed -> return ScanResult(ScanResult.Kind.PROVIDER_ERROR, errorType = read.errorType)
        }

        val classified = withContext(Dispatchers.Default) {
            val classifier = classifier(secret)
            // Two identical rows (same sender, times and text) are one message; the lower row id is kept.
            rows.sortedBy { it.id }.mapNotNull { row -> classifier.classify(row.toRawMessage())?.let { row to it } }
                .distinctBy { it.second.key.value }
        }

        val now = clock()
        var added = 0
        var reread = 0
        try {
            db.withTransaction {
                val dao = db.messages()
                val existing = classified.map { it.second.key.value }.chunked(CHUNK)
                    .flatMap { dao.byKeys(it) }.associateBy { it.messageKey }
                val newRows = mutableListOf<MessageRow>()
                val events = mutableListOf<EventRow>()
                val noLongerEvents = mutableListOf<String>()
                for ((row, c) in classified) {
                    val version = versions.getValue(c.sender)
                    val outcome = describe(c.outcome)
                    val inboxId = if (outcome.kind == OutcomeKind.SENSITIVE) null else row.id
                    val stored = existing[c.key.value]
                    when {
                        stored == null -> {
                            added++
                            newRows += MessageRow(
                                messageKey = c.key.value,
                                sender = c.sender,
                                receivedAtMs = row.dateMs,
                                sentAtMs = row.dateSentMs.takeIf { it > 0 },
                                firstSeenAtMs = now,
                                parserVersion = version,
                                outcome = outcome.kind.name,
                                template = outcome.template,
                                failureType = outcome.failureType,
                                inboxId = inboxId,
                            )
                            (c.outcome as? Outcome.Event)?.let { events += it.event.toRow() }
                        }
                        stored.parserVersion < version -> {
                            reread++
                            dao.reclassify(c.key.value, version, outcome.kind.name, outcome.template, outcome.failureType, inboxId)
                            val event = (c.outcome as? Outcome.Event)?.event
                            if (event != null) events += event.toRow() else noLongerEvents += c.key.value
                        }
                        stored.inboxId != inboxId -> dao.setInboxId(c.key.value, inboxId)
                    }
                }
                newRows.chunked(CHUNK).forEach { dao.insert(it) }
                noLongerEvents.chunked(CHUNK).forEach { dao.deleteEvents(it) }
                events.chunked(CHUNK).forEach { dao.upsertEvents(it) }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return ScanResult(ScanResult.Kind.STORE_FAILED, rows.size, errorType = error::class.simpleName)
        }

        rebuildOrFailure()?.let { return it.copy(messagesRead = classified.size, messagesNew = added, messagesReread = reread) }
        return ScanResult(ScanResult.Kind.OK, classified.size, added, reread)
    }

    /** Null on success. */
    private suspend fun rebuildOrFailure(): ScanResult? = try {
        val events = db.messages().allEvents().map { it.toEvent() }
        val decisions = db.edits().ownerDecisions()
        val own = identity()
        val ledger = withContext(Dispatchers.Default) {
            engine.build(events, own, engineSettings.copy(asOfMs = engineSettings.asOfMs ?: asOf()), decisions)
        }
        db.ledger().replace(ledger.toRows())
        afterRebuild()
        null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        ScanResult(ScanResult.Kind.LEDGER_FAILED, errorType = error::class.simpleName)
    }

    // ---- The secret in a label backup -------------------------------------------------------------

    /**
     * The secret the stored keys were made with, for a label backup: null when it cannot be
     * read, or is not the one the database was built with (a backup of it would not match).
     */
    suspend fun secretForBackup(): ByteArray? = mutex.withLock {
        reconcileStagedSecret()
        val secret = currentSecretOrNull() ?: return@withLock null
        val stored = db.status().meta(META_KEY_FINGERPRINT)
        secret.takeIf { stored == null || stored == MessageKeySecretStore.fingerprint(it) }
    }

    /** How [restoreSecret] ended. */
    enum class SecretRestore {
        /** The backup's secret is this install's already; [restoreSecret]'s write ran and the ledger was rebuilt. */
        SAME,
        /** The backup's secret is now this install's; the write ran and the inbox was read again with it. */
        ADOPTED,
        /** This install has data of its own under another secret. Nothing was changed. */
        REFUSED,
        /** The secret could not be saved, or the inbox could not be checked. Nothing was changed. */
        FAILED,
    }

    /**
     * Makes [secret], from the owner's label backup, this install's message-key secret, so that
     * labels on keys made from it (every "msg:" key, such as an Absa alert's) match again after
     * a reinstall, then runs [write] (the import's merge) in the same transaction.
     *
     * Allowed when nothing would be lost or mixed:
     *  - the database was built with [secret] already, or holds no messages: the secret is saved
     *    (when it differs) and nothing else changes;
     *  - otherwise the stored messages were made with another secret. They are replaced only when
     *    [hasOwnerData] is false (nothing the owner made in this install refers to them) and every
     *    one is still in the inbox, read with the current secret, so reading the inbox again with
     *    [secret] stores each of them once more. The messages, their events and the derived
     *    ledger are cleared in the transaction, and the inbox is read again right after.
     *
     * Anything else is [SecretRestore.REFUSED], and nothing is written: two secrets are never mixed
     * in one database. Holds the scan lock throughout, so no scan stores a message in between.
     *
     * Crash-safe: the new secret is staged first, the transaction then records its fingerprint
     * with the write, and only after the commit is the staged secret made current. A crash before
     * the commit leaves the old secret and the old database (the staged one is discarded on the
     * next start); a crash after it leaves a staged secret the database names, promoted on the
     * next start (see [reconcileStagedSecret]).
     */
    suspend fun restoreSecret(
        secret: ByteArray,
        hasOwnerData: suspend () -> Boolean,
        write: suspend (clearedMessages: Boolean) -> Unit,
    ): SecretRestore = mutex.withLock {
        if (secret.size != MessageKeySecretStore.SECRET_BYTES) return@withLock SecretRestore.FAILED
        reconcileStagedSecret()
        val incoming = MessageKeySecretStore.fingerprint(secret)
        val current = currentSecretOrNull()
        val currentFingerprint = current?.let(MessageKeySecretStore::fingerprint)
        val stored = db.status().meta(META_KEY_FINGERPRINT)
        val clear = db.messages().count() > 0 && stored != incoming
        if (clear) {
            if (hasOwnerData()) return@withLock SecretRestore.REFUSED
            // Only messages whose keys this install can make again can be checked against the inbox.
            if (current == null || currentFingerprint != stored) return@withLock SecretRestore.REFUSED
            when (allStoredStillInInbox(current)) {
                null -> return@withLock SecretRestore.FAILED
                false -> return@withLock SecretRestore.REFUSED
                true -> Unit
            }
        }
        val replace = currentFingerprint != incoming
        val store = secrets as? ReplaceableSecret
        if (replace && store == null) return@withLock SecretRestore.FAILED
        val written = withContext(NonCancellable) {
            try {
                if (replace) store!!.stage(secret)
            } catch (_: Exception) {
                return@withContext false
            }
            try {
                db.withTransaction {
                    if (clear) {
                        db.ledger().clear()
                        db.messages().clearAllEventsForNewSecret()
                        db.messages().clearAllForNewSecret()
                    }
                    db.status().putMeta(MetaRow(META_KEY_FINGERPRINT, incoming))
                    write(clear)
                }
            } catch (_: Exception) {
                // Nothing was committed: the old secret is still the current one.
                if (replace) runCatching { store!!.discardStaged() }
                return@withContext false
            }
            // Committed. If this fails, the next scan promotes the staged secret (the database names it).
            if (replace) {
                try {
                    store!!.promote()
                } catch (_: Exception) {
                }
            }
            true
        }
        if (!written) return@withLock SecretRestore.FAILED
        if (clear || replace) {
            tracked(ScanTrigger.SETTINGS_CHANGED) { scanLocked() }
            SecretRestore.ADOPTED
        } else {
            tracked(ScanTrigger.OWNER_EDIT) { rebuildOrFailure() ?: ScanResult(ScanResult.Kind.OK) }
            SecretRestore.SAME
        }
    }

    private fun currentSecretOrNull(): ByteArray? = try {
        secrets.secret()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /** True when every stored message is in the inbox now, by its key under [secret]; null when the inbox cannot be read. */
    private suspend fun allStoredStillInInbox(secret: ByteArray): Boolean? {
        val rows = when (val read = withContext(Dispatchers.IO) { inbox.readAllowed(allowedSenders) }) {
            is InboxRead.Rows -> read.rows
            else -> return null
        }
        val inInbox = withContext(Dispatchers.Default) {
            val classifier = classifier(secret)
            rows.mapNotNullTo(HashSet()) { row -> classifier.classify(row.toRawMessage())?.key?.value }
        }
        return inInbox.containsAll(db.messages().allKeys())
    }

    /** Refuses a secret other than the one the stored keys were made with. Null when it matches. */
    private suspend fun keyCheck(secret: ByteArray): ScanResult? {
        val fingerprint = MessageKeySecretStore.fingerprint(secret)
        val status = db.status()
        val stored = status.meta(META_KEY_FINGERPRINT)
        return when {
            stored == fingerprint -> null
            stored == null && db.messages().count() == 0 -> {
                status.putMeta(MetaRow(META_KEY_FINGERPRINT, fingerprint))
                null
            }
            else -> ScanResult(ScanResult.Kind.KEY_UNAVAILABLE, errorType = "KeyFingerprintMismatch")
        }
    }

    private class Described(val kind: OutcomeKind, val template: String?, val failureType: String?)

    private fun describe(outcome: Outcome): Described = when (outcome) {
        is Outcome.Event -> Described(OutcomeKind.EVENT, outcome.event.template.value, null)
        is Outcome.Ignored -> Described(OutcomeKind.IGNORED, outcome.template.value, null)
        is Outcome.Sensitive -> Described(OutcomeKind.SENSITIVE, outcome.template.value, null)
        is Outcome.Unknown -> Described(OutcomeKind.UNKNOWN, outcome.failure?.template?.value, outcome.failure?.errorType)
    }

    private suspend fun markRunning(trigger: ScanTrigger, startedAt: Long) {
        runCatchingStore {
            val previous = db.status().current()
            db.status().put(
                (previous ?: emptyStatus()).copy(running = true, trigger = trigger.name, startedAtMs = startedAt),
            )
        }
    }

    private suspend fun finish(trigger: ScanTrigger, startedAt: Long, result: ScanResult) {
        runCatchingStore {
            val finishedAt = clock()
            val previous = db.status().current() ?: emptyStatus()
            db.status().put(
                ScanStatusRow(
                    running = false,
                    trigger = trigger.name,
                    startedAtMs = startedAt,
                    finishedAtMs = finishedAt,
                    result = result.kind.name,
                    errorType = result.errorType,
                    messagesRead = result.messagesRead,
                    messagesNew = result.messagesNew,
                    messagesReread = result.messagesReread,
                    lastSuccessAtMs = if (result.kind == ScanResult.Kind.OK) finishedAt else previous.lastSuccessAtMs,
                ),
            )
        }
    }

    /** The status is a convenience; failing to write it never fails a scan. */
    private suspend fun runCatchingStore(block: suspend () -> Unit) {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
        }
    }

    private fun emptyStatus() = ScanStatusRow(
        running = false, trigger = null, startedAtMs = null, finishedAtMs = null, result = null, errorType = null,
        messagesRead = 0, messagesNew = 0, messagesReread = 0, lastSuccessAtMs = null,
    )

    companion object {
        const val META_KEY_FINGERPRINT = "key_fingerprint"
        private const val CHUNK = 400
    }
}
