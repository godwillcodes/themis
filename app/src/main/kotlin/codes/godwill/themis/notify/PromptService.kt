package codes.godwill.themis.notify

import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.categories.AskDecision
import codes.godwill.themis.core.categories.CategoryCatalog
import codes.godwill.themis.core.categories.CategoryMemory
import codes.godwill.themis.core.categories.MoneyDirection
import codes.godwill.themis.core.categories.PromptHistory
import codes.godwill.themis.core.categories.categorise
import codes.godwill.themis.core.categories.isNewRecipient
import codes.godwill.themis.core.categories.prompts
import codes.godwill.themis.core.categories.seenAtMs
import codes.godwill.themis.core.categories.shouldAsk
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.data.CategoryStore
import codes.godwill.themis.data.PromptRules
import codes.godwill.themis.data.db.PromptTokenRow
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
    /** Prompts asked again by a reminder (the same notification, alerting again). */
    val reminded: Int = 0,
    /** Payments waiting for a label after the pass: the round-up's count. */
    val waiting: Int = 0,
    /** True when the evening round-up was posted by this pass. */
    val roundUp: Boolean = false,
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
 * Money sent to someone never dealt with before ([isNewRecipient]) is asked "Was this a ride?"
 * first; "No" turns it into the usual question ([notRide]).
 *
 * After the new prompts, the pass follows up on the ones still waiting, as firmly as the owner
 * chose ([NudgeLevel]): a reminder re-alerts the same notification (one notification per payment,
 * always), two or more prompts get a group summary, and the evening round-up counts every payment
 * still without a label. Nothing alerts in quiet hours. The next check is the soonest of a
 * settling entry, the end of quiet hours, the next reminder and the next round-up.
 *
 * Passes never overlap. A failure is swallowed: prompts are a convenience and never fail a scan.
 */
class PromptService(
    private val store: CategoryStore,
    private val poster: PromptPoster,
    private val scheduler: PromptScheduler,
    private val settings: NotificationSettings,
    private val clock: () -> Long,
) {
    private val mutex = Mutex()

    /** The next check this service booked, so a failed pass never pushes a sooner one back. */
    @Volatile private var bookedAt: Long? = null

    companion object {
        /** A pass that failed asks for another this much later, so the reminders and the round-up never stop for good. */
        const val RETRY_AFTER_FAILURE_MS = 30 * 60 * 1000L
    }

    /**
     * Prompts this service took away whose removal the system may not have reported yet (posting
     * and cancelling reach the notification service asynchronously). Left out of what is on show
     * until the system agrees.
     */
    private val cancelledLately = HashSet<Int>()

    /** The prompts on show as far as this service knows: the system's list, less what it just took away. */
    private fun shownNow(): MutableSet<Int> {
        val shown = poster.shownPromptIds().toMutableSet()
        synchronized(cancelledLately) {
            cancelledLately.retainAll(shown)
            shown.removeAll(cancelledLately)
        }
        return shown
    }

    /** Posts a prompt: one posted again after a cancel is on show once more. */
    private fun postPrompt(n: PromptNotification) {
        synchronized(cancelledLately) { cancelledLately.remove(n.id) }
        poster.post(n)
    }

    private fun cancelPrompts(ids: Collection<Int>) {
        synchronized(cancelledLately) { cancelledLately.addAll(ids) }
        poster.cancel(ids)
    }

    suspend fun afterRebuild(): PromptPassResult = check()

    suspend fun check(): PromptPassResult = mutex.withLock {
        try {
            pass()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The pass books the next check itself; a failed one could not, so it is booked here.
            // A sooner check booked before is kept (the booking replaces it).
            try {
                val now = clock()
                val retry = now + RETRY_AFTER_FAILURE_MS
                val at = bookedAt?.takeIf { it > now }?.let { minOf(it, retry) } ?: retry
                scheduler.checkAt(at, now)
                bookedAt = at
            } catch (_: Exception) {
            }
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
        val quiet = settings.quietHours()
        val level = settings.nudgeLevel()
        var next = plan.nextCheckAtMs
        var posted = 0
        var held = 0
        var collected = 0
        val postedIds = HashSet<Int>()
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
                    postPrompt(
                        PromptNotification(
                            token.notificationId, token.token, entry.counterpartyName, entry.amount, offered.offered(prompt.suggestions), MoneyDirection.of(entry),
                            ride = isNewRecipient(entry, ledger.entries),
                            alert = if (level.alerts) PromptAlert.FIRST else PromptAlert.SILENT,
                        ),
                    )
                    posted++
                    postedIds += token.notificationId
                } else {
                    collected++
                }
            }
        }
        val follow = followUp(now, ledger, memory, firstSeen, baseline, quiet, level, offered, postedIds)
        next = listOfNotNull(next, follow.nextAtMs).minOrNull()
        next?.let {
            scheduler.checkAt(it, now)
            bookedAt = it
        }
        return PromptPassResult(posted, held, collected, next, follow.reminded, follow.waiting, follow.roundUp)
    }

    private class FollowUp(val reminded: Int, val waiting: Int, val roundUp: Boolean, val nextAtMs: Long?)

    /**
     * Every payment waiting for a label: what the unlabelled list shows ([CategoryStore.unlabelled]),
     * whether or not it was prompted.
     */
    private fun waiting(ledger: Ledger, memory: CategoryMemory, firstSeen: (TransactionKey) -> Long?, baseline: Long, now: Long): List<LedgerEntry> =
        ledger.entries.filter {
            PromptRules.notifiable(it, seenAtMs(it, firstSeen), baseline) &&
                shouldAsk(it, categorise(it, memory), memory, PromptHistory(), now, firstSeen) == AskDecision.ASK
        }

    /**
     * Reminders, the group summary and the round-up. Each waiting payment with a prompt gets the
     * reminders its [NudgeLevel] allows, counted so each comes once ([Reminders.step]); a reminder
     * posts the same notification again, alerting. Without the permission nothing is posted.
     */
    private suspend fun followUp(
        now: Long,
        ledger: Ledger,
        memory: CategoryMemory,
        firstSeen: (TransactionKey) -> Long?,
        baseline: Long,
        quiet: QuietHours,
        level: NudgeLevel,
        offered: codes.godwill.themis.core.categories.Catalog,
        postedIds: Set<Int>,
    ): FollowUp {
        val waiting = waiting(ledger, memory, firstSeen, baseline, now)
        if (waiting.isEmpty()) {
            // Nothing waits: a prompt still on show was answered another way (a rule from the chat,
            // a transfer, "always this" on another payment), so it goes.
            cancelPrompts(shownNow() - postedIds)
            poster.cancelRoundUps()
            settings.forgetRemindersExcept(emptyList())
            return FollowUp(0, 0, false, null)
        }
        val tokens = latestTokens(waiting)
        // A prompt on show whose payment no longer waits (or an older prompt for one that does) goes.
        val stale = shownNow() - postedIds - tokens.map { it.second.notificationId }.toSet()
        if (stale.isNotEmpty()) cancelPrompts(stale)
        if (!poster.canPost()) return FollowUp(0, waiting.size, false, null)
        var next: Long? = null
        var reminded = 0
        for ((entry, token) in tokens) {
            val sent = settings.remindersSent(token.notificationId)
            val step = Reminders.step(level, token.madeAtMs, sent, now, quiet)
            if (step.sentAfter != sent) settings.setRemindersSent(token.notificationId, step.sentAfter)
            if (step.remindNow) {
                postPrompt(notificationFor(entry, token, memory, offered, ledger, PromptAlert.AGAIN, reminder = true))
                reminded++
            }
            step.nextAtMs?.let { at -> next = next?.let { minOf(it, at) } ?: at }
        }
        settings.forgetRemindersExcept(tokens.map { it.second.notificationId })
        val shown = shownNow().apply { addAll(postedIds) }
        if (shown.size >= 2) poster.postGroupSummary(waiting.size) else poster.cancelGroupSummary()
        // The round-up is for payments with no prompt on show (swiped away, or never asked): when
        // every waiting payment has its prompt in view, it would only be a second notification
        // about the same payment, so there is none.
        val inView = tokens.count { it.second.notificationId in shown }
        var roundUp = false
        val lastDay = settings.lastRoundUpDay()
        if (inView >= waiting.size) {
            poster.cancelRoundUp()
        } else if (Reminders.roundUpDue(now, lastDay, quiet)) {
            poster.postRoundUp(waiting.size, alert = true, standing = level.standingRoundUp)
            settings.setLastRoundUpDay(Reminders.dayOf(now))
            roundUp = true
        } else if (!quiet.contains(now) && (level.standingRoundUp || poster.roundUpShown())) {
            // Keeps the count right without a sound: Relentless keeps it on show, the others only update one already there.
            poster.postRoundUp(waiting.size, alert = false, standing = level.standingRoundUp)
        }
        val nextRoundUp = Reminders.nextRoundUpAt(now, settings.lastRoundUpDay(), quiet)
        next = next?.let { minOf(it, nextRoundUp) } ?: nextRoundUp
        return FollowUp(reminded, waiting.size, roundUp, next)
    }

    /** Each waiting entry with its newest prompt token, by its key or an alias. Entries never prompted are left out. */
    private suspend fun latestTokens(entries: List<LedgerEntry>): List<Pair<LedgerEntry, PromptTokenRow>> {
        val owner = HashMap<String, LedgerEntry>()
        entries.forEach { e -> owner[e.key.value] = e; e.aliases.forEach { owner[it.value] = e } }
        val rows = store.tokensFor(entries.flatMap { listOf(it.key) + it.aliases })
        return rows.groupBy { owner[it.txKey] }
            .mapNotNull { (entry, list) -> entry?.let { it to list.maxWith(compareBy<PromptTokenRow> { r -> r.madeAtMs }.thenBy { r -> r.notificationId }) } }
            .sortedBy { it.second.notificationId }
    }

    /** The prompt for [entry] as it should look now: the ride question unless the owner said "No" to it. */
    private fun notificationFor(
        entry: LedgerEntry,
        token: PromptTokenRow,
        memory: CategoryMemory,
        offered: codes.godwill.themis.core.categories.Catalog,
        ledger: Ledger,
        alert: PromptAlert,
        reminder: Boolean = false,
    ) = PromptNotification(
        token.notificationId, token.token, entry.counterpartyName, entry.amount,
        offered.offered(categorise(entry, memory).suggestions), MoneyDirection.of(entry),
        ride = !settings.notRide(token.notificationId) && entry.key.value !in settings.notRideKeys() && isNewRecipient(entry, ledger.entries),
        alert = alert,
        reminder = reminder,
    )

    /**
     * "No" on the ride question: the same notification becomes the usual question, silently, with
     * the category buttons. Remembered, so a reminder or a repost asks the usual question too. A
     * token that stands for nothing takes its notification away.
     */
    suspend fun notRide(token: String, notificationId: Int?) = mutex.withLock {
        quietly {
            notificationId?.let(settings::markNotRide)
            val key = store.resolveToken(token)
            val ledger = store.currentLedger()
            val entry = key?.let { k -> ledger.entries.firstOrNull { it.key == k || k in it.aliases } }
            val row = notificationId?.let { store.tokensForNotifications(listOf(it)).firstOrNull() }
            if (entry == null || row == null || row.token != token) {
                notificationId?.let { cancelPrompts(listOf(it)) }
                return@quietly
            }
            // The app's own page for the entry stops asking too.
            settings.markNotRideKey(entry.key.value)
            val memory = store.currentMemory()
            val offered = CategoryCatalog.inEvidence(ledger.entries, memory, store.currentOwn())
            postPrompt(notificationFor(entry, row, memory, offered, ledger, PromptAlert.SILENT))
        }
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
            val ids = shownNow()
            if (ids.isEmpty()) return@quietly
            val tokens = store.tokensForNotifications(ids)
            val ledger = store.currentLedger()
            val byKey = ledger.entries.associateBy { it.key.value }
            val memory = store.currentMemory()
            val offered = CategoryCatalog.inEvidence(ledger.entries, memory, store.currentOwn())
            val gone = ids.toMutableSet()
            for (token in tokens) {
                val entry = byKey[token.txKey] ?: continue
                postPrompt(notificationFor(entry, token, memory, offered, ledger, PromptAlert.SILENT))
                gone -= token.notificationId
                count++
            }
            if (gone.isNotEmpty()) cancelPrompts(gone)
        }
        count
    }

    /**
     * Takes away the notifications for [keys], once they have a category (or no entry has the key
     * any more), then runs the pass again so the round-up and the summary count what is left (and
     * go when nothing is).
     */
    suspend fun dismiss(keys: Collection<TransactionKey>) {
        quietly { cancelPrompts(store.notificationIdsFor(keys)) }
        check()
    }

    /** Takes away the notifications [ids]: a prompt whose token stands for nothing any more. */
    suspend fun cancel(ids: Collection<Int>) = quietly { cancelPrompts(ids) }

    /**
     * Takes away every prompt on show: the message-key secret changed, so no token stands for
     * anything. Their reminder and "not a ride" records go too: notification ids start again from
     * 1, and a new prompt must not inherit an old one's.
     */
    fun cancelAll() {
        try {
            poster.cancelAllPrompts()
        } catch (_: Exception) {
        }
        try {
            settings.forgetRemindersExcept(emptyList())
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
