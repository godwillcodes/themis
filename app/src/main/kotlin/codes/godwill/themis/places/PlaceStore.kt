package codes.godwill.themis.places

import androidx.room.withTransaction
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.places.PaymentPlace
import codes.godwill.themis.core.places.PaymentPlaces
import codes.godwill.themis.core.places.PendingFix
import codes.godwill.themis.core.places.PlaceCandidate
import codes.godwill.themis.core.places.PlaceSource
import codes.godwill.themis.data.db.PaymentLocationRow
import codes.godwill.themis.data.db.PendingLocationRow
import codes.godwill.themis.data.db.ThemisDatabase
import codes.godwill.themis.data.db.toPlaces
import codes.godwill.themis.ingest.ScanResult
import codes.godwill.themis.ingest.ScanTrigger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Where each payment happened, on the phone only. A text from an allowed sender is "heard"
 * ([heard]), a fix is taken for it ([fill]), and once the scan has stored that text's payment the
 * fix is moved onto the payment's message ([link]). A fix whose text is found but is not a payment
 * (money in, a promotion) is deleted then; one whose text is never found is deleted after
 * [KEEP_UNMATCHED_MS] (a clean-up runs then, [PlaceCleanup]); a text heard without a fix waits
 * [APP_OPEN_WINDOW_MS] for the app to be opened, then is dropped.
 */
class PlaceStore(
    private val db: ThemisDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
    /** The owner's switch. While it is off nothing is written and anything waiting is dropped. */
    private val enabled: () -> Boolean = { true },
) {
    private val dao = db.places()
    private val mutex = Mutex()

    /** Every stored place, by the message it belongs to. */
    fun places(): Flow<Map<MessageKey, PaymentPlace>> = dao.places().map { it.toPlaces() }

    /** Every entry of the ledger that has a place. This is the field an export (the AI chat's data) reads. */
    fun byEntry(ledger: Flow<Ledger>): Flow<Map<TransactionKey, PaymentPlace>> =
        combine(ledger, places()) { l, p -> PaymentPlaces.byEntry(l, p) }

    fun count(): Flow<Int> = dao.count()

    /**
     * The places an export may carry (the connected build's Ask Themis and coach, with the owner's
     * key): every entry's place while the owner's switch is on, none while it is off, even though
     * what was saved stays on the phone until forgotten.
     */
    suspend fun forExport(ledger: Ledger): Map<TransactionKey, PaymentPlace> =
        if (!enabled()) emptyMap() else PaymentPlaces.byEntry(ledger, places().first())

    /** A text arrived at [atMs]. Returns the waiting row's id. */
    suspend fun heard(atMs: Long = clock()): Long? = if (enabled()) dao.insertPending(PendingLocationRow(heardAtMs = atMs)) else null

    /** Gives the waiting rows [ids] the [capture]'s fix. Rows that already have one keep it. Nothing happens for [Capture.None]. */
    suspend fun fill(ids: List<Long>, capture: Capture, appOpen: Boolean = false) {
        val (fix, source) = when (capture) {
            is Capture.Fresh -> capture.fix to if (appOpen) PlaceSource.APP_OPEN else PlaceSource.FRESH
            is Capture.Recent -> capture.fix to if (appOpen) PlaceSource.APP_OPEN else PlaceSource.RECENT
            is Capture.None -> return
        }
        mutex.withLock {
            if (!enabled()) return
            val waiting = dao.pending().filter { it.id in ids && !it.hasFix }.map { it.id }
            for (id in waiting) dao.fillPending(id, fix.latitude, fix.longitude, fix.accuracyM, fix.provider, fix.timeMs, source.name)
        }
    }

    /**
     * Texts heard within the last [APP_OPEN_WINDOW_MS] that still have no fix: the app-open
     * catch-up's work. Rows younger than [minAgeMs] are left to a capture that may still be running.
     */
    suspend fun waitingForAppOpen(minAgeMs: Long = 0): List<Long> {
        val now = clock()
        return dao.pending().filter { !it.hasFix && now - it.heardAtMs in minAgeMs..APP_OPEN_WINDOW_MS }.map { it.id }
    }

    /**
     * Moves each fix onto the payment its text became, and drops what can no longer match. Safe to
     * run at any time and more than once; never throws (it runs after every ledger rebuild).
     */
    suspend fun link(insideScan: Boolean = false) {
        try {
            mutex.withLock { linkLocked(insideScan) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A place is a nicety: failing to link leaves the fix for the next run, or for the clean-up.
        }
    }

    private suspend fun linkLocked(insideScan: Boolean) {
        // A place whose message is gone can never be shown or forgotten one by one: deleted whatever the switch says.
        dao.deleteOrphans()
        if (!enabled()) {
            // Turned off: nothing waits, nothing more is attached.
            dao.clearPending()
            return
        }
        val pending = dao.pending()
        if (pending.isEmpty()) return
        val now = clock()
        val readAt = inboxReadAt(insideScan)
        // A row is matched only once a scan that started well after the text was heard has stored
        // it: before that, the text that set the fix off may not be stored yet, and the closest
        // message could be another one.
        val settled = pending.filter { readAt != null && readAt >= it.heardAtMs + PaymentPlaces.MATCH_AFTER_MS }
        val rows = mutableListOf<PaymentLocationRow>()
        val consumed = mutableListOf<Long>()
        if (settled.isNotEmpty()) {
            val from = settled.minOf { it.heardAtMs } - PaymentPlaces.MATCH_BEFORE_MS
            val to = settled.maxOf { it.heardAtMs } + PaymentPlaces.MATCH_AFTER_MS
            val candidates = dao.candidates(from, to, PaymentPlaces.OUT_KINDS.map { it.name })
                .map { PlaceCandidate(
                    MessageKey(it.messageKey), it.receivedAtMs, out = it.out, located = it.located,
                    sentAtMs = it.sentAtMs, printedAtMs = it.printedAtMs,
                ) }
            val byKey = candidates.associateBy { it.messageKey }
            val byId = settled.associateBy { it.id }
            for ((id, key) in PaymentPlaces.pair(settled.map { PendingFix(it.id, it.heardAtMs) }, candidates)) {
                val p = byId.getValue(id)
                val candidate = byKey.getValue(key)
                // A row with no fix yet keeps waiting for the app-open catch-up; it is matched again then.
                if (!p.hasFix) continue
                if (PaymentPlaces.keeps(candidate)) {
                    rows += PaymentLocationRow(
                        messageKey = key.value,
                        latitude = p.latitude!!,
                        longitude = p.longitude!!,
                        accuracyM = p.accuracyM,
                        provider = p.provider!!,
                        fixAtMs = p.fixAtMs!!,
                        smsAtMs = candidate.receivedAtMs,
                        source = p.source!!,
                    )
                }
                // Its text is found: a place for a payment, or nothing for any other text. Either way the fix is done.
                consumed += id
            }
        }
        val expired = pending.filter { it.id !in consumed }.filter { row ->
            val age = now - row.heardAtMs
            // A clock set back far makes an age very negative: such a row cannot be trusted to match, so it goes too.
            age < -KEEP_UNMATCHED_MS || if (row.hasFix) age > KEEP_UNMATCHED_MS else age > APP_OPEN_WINDOW_MS + FILL_GRACE_MS
        }.map { it.id }
        db.withTransaction {
            if (rows.isNotEmpty()) dao.insertPlaces(rows)
            (consumed + expired).chunked(CHUNK).forEach { dao.deletePending(it) }
        }
    }

    /**
     * When the inbox was last read and stored: the start of the latest scan. A running scan
     * counts only from inside it ([insideScan], after it has stored what it read); outside, a
     * running scan may not have stored the new text yet. Null if unknown: rows then wait.
     */
    private suspend fun inboxReadAt(insideScan: Boolean): Long? {
        val status = db.status().current() ?: return null
        if (status.trigger in NO_INBOX_READ) return null
        if (status.running) return if (insideScan) status.startedAtMs else null
        if (status.result != ScanResult.Kind.OK.name) return null
        return status.startedAtMs
    }

    /** "Forget all locations": every stored place and every waiting fix, gone. */
    suspend fun forgetAll() = mutex.withLock { dao.forgetAll() }

    /** Turning places off: what is waiting is dropped at once; stored places stay until forgotten. */
    suspend fun dropPending() = mutex.withLock { dao.clearPending() }

    companion object {
        /** How long a fix waits for its payment to be stored (the scan's follow-up runs a minute after the text). */
        const val KEEP_UNMATCHED_MS = 10 * 60_000L

        /** How soon after a text opening the app still says where the payment was made. */
        const val APP_OPEN_WINDOW_MS = 3 * 60_000L

        /** Time for a capture started at the edge of the window to finish. */
        const val FILL_GRACE_MS = 60_000L

        private const val CHUNK = 400

        /** Triggers that rebuild the ledger without reading the inbox (Ingestor.rebuildLedger). */
        private val NO_INBOX_READ = setOf(ScanTrigger.OWNER_EDIT.name, ScanTrigger.SETTINGS_CHANGED.name)
    }
}
