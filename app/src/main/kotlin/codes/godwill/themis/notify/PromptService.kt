package codes.godwill.themis.notify

import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.categories.CategoryCatalog
import codes.godwill.themis.core.categories.MoneyDirection
import codes.godwill.themis.core.categories.categorise
import codes.godwill.themis.core.categories.prompts
import codes.godwill.themis.core.categories.seenAtMs
import codes.godwill.themis.data.CategoryStore
import codes.godwill.themis.data.PromptRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What one prompt pass did. Counts only. */
data class PromptPassResult(
    val posted: Int,
    /** Prompts kept for after quiet hours; asked again then. */
    val held: Int,
    /** Prompts put on the unlabelled list only, because notifications cannot be shown. */
    val collected: Int,
    val nextCheckAtMs: Long?,
) {
    companion object {
        val NONE = PromptPassResult(0, 0, 0, null)
    }
}

/**
 * The "what was this for?" pass. Runs after every ledger rebuild (never per SMS, so a payment
 * announced by two messages is one merged entry, asked about once and by the merchant's name),
 * and again when [PromptScheduler] wakes it.
 *
 * Nothing is asked until a message is stored: the pass over an empty database records no
 * baseline and posts nothing. Entries the app first saw before the prompt baseline, or more than
 * a day after they happened, are history and are never prompted ([PromptRules.notifiable]); the
 * first-run pass labels them. The rest go through the core's
 * [prompts] with the stored first-seen times. In quiet hours nothing is posted or recorded and
 * the next check is set for the end of quiet hours, so held prompts are asked then. Otherwise each
 * prompt is recorded in the prompt history first and then posted; without the notification
 * permission it is recorded only, and waits on the unlabelled list.
 *
 * Passes never overlap. A failure is swallowed: prompts are a convenience and never fail a scan.
 */
class PromptService(
    private val store: CategoryStore,
    private val poster: PromptPoster,
    private val scheduler: PromptScheduler,
    private val settings: () -> QuietHours,
    private val clock: () -> Long,
) {
    private val mutex = Mutex()

    suspend fun afterRebuild(): PromptPassResult = check()

    suspend fun check(): PromptPassResult = mutex.withLock {
        try {
            pass()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            PromptPassResult.NONE
        }
    }

    private suspend fun pass(): PromptPassResult {
        val now = clock()
        // Nothing stored yet: nothing to ask about, and no baseline is recorded (see promptBaseline).
        val baseline = store.promptBaseline() ?: return PromptPassResult.NONE
        val ledger = store.currentLedger()
        val memory = store.currentMemory()
        val history = store.currentPromptHistory()
        val firstSeen = store.firstSeenLookup()
        val candidates = ledger.entries.filter { PromptRules.notifiable(it, seenAtMs(it, firstSeen), baseline) }
        // Only new entries are asked about, but the rhythm rule (a send on the usual day, the rent hint) reads the whole history.
        val plan = prompts(candidates, memory, history, now, firstSeen, context = ledger.entries)
        // The buttons offer only categories the data gives a reason for, never an invented one.
        val offered = CategoryCatalog.inEvidence(ledger.entries, memory, store.currentOwn())
        val quiet = settings()
        var next = plan.nextCheckAtMs
        var posted = 0
        var held = 0
        var collected = 0
        if (plan.prompts.isNotEmpty() && quiet.contains(now)) {
            held = plan.prompts.size
            val end = quiet.endAfter(now)
            next = next?.let { minOf(it, end) } ?: end
        } else if (plan.prompts.isNotEmpty()) {
            val byKey = ledger.entries.associateBy { it.key }
            val canPost = poster.canPost()
            for (prompt in plan.prompts) {
                val entry = byKey[prompt.entry] ?: continue
                val token = store.recordPrompt(prompt, posted = canPost)
                if (canPost) {
                    poster.post(
                        PromptNotification(token.notificationId, token.token, entry.counterpartyName, entry.amount, offered.offered(prompt.suggestions), MoneyDirection.of(entry)),
                    )
                    posted++
                } else {
                    collected++
                }
            }
        }
        next?.let { scheduler.checkAt(it, now) }
        return PromptPassResult(posted, held, collected, next)
    }

    /**
     * Posts again every prompt on show, in the form the app lock now asks for (see
     * [AndroidPromptPoster]): redacted when the lock was turned on, in full when it was turned
     * off. Each keeps its id and token; one whose entry is gone is taken away instead. The
     * buttons are the entry's suggestions now. Returns how many were posted again.
     */
    suspend fun repost(): Int = mutex.withLock {
        var count = 0
        quietly {
            val ids = poster.shownPromptIds()
            if (ids.isEmpty()) return@quietly
            val tokens = store.tokensForNotifications(ids)
            val byKey = store.currentLedger().entries.associateBy { it.key.value }
            val memory = store.currentMemory()
            val offered = CategoryCatalog.inEvidence(byKey.values.toList(), memory, store.currentOwn())
            val gone = ids.toMutableSet()
            for (token in tokens) {
                val entry = byKey[token.txKey] ?: continue
                poster.post(
                    PromptNotification(
                        token.notificationId, token.token, entry.counterpartyName, entry.amount,
                        offered.offered(categorise(entry, memory).suggestions), MoneyDirection.of(entry),
                    ),
                )
                gone -= token.notificationId
                count++
            }
            if (gone.isNotEmpty()) poster.cancel(gone)
        }
        count
    }

    /** Takes away the notifications for [keys], once they have a category (or no entry has the key any more). */
    suspend fun dismiss(keys: Collection<TransactionKey>) = quietly { poster.cancel(store.notificationIdsFor(keys)) }

    /** Takes away the notifications [ids]: a prompt whose token stands for nothing any more. */
    suspend fun cancel(ids: Collection<Int>) = quietly { poster.cancel(ids) }

    /** Takes away every prompt on show: the message-key secret changed, so no token stands for anything. */
    fun cancelAll() {
        try {
            poster.cancelAllPrompts()
        } catch (_: Exception) {
        }
    }

    private suspend fun quietly(block: suspend () -> Unit) {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
        }
    }
}
