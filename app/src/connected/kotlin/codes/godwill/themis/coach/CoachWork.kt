package codes.godwill.themis.coach

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import codes.godwill.themis.MainActivity
import codes.godwill.themis.R
import codes.godwill.themis.chat.ChatSources
import codes.godwill.themis.chat.FileChatStore
import codes.godwill.themis.chat.SharedChatPreferences
import codes.godwill.themis.chat.net.AnthropicChatClient
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.coach.CoachKind
import codes.godwill.themis.core.coach.CoachPlan
import codes.godwill.themis.digest.MorningNotifier
import codes.godwill.themis.digest.SharedDigestPreferences
import codes.godwill.themis.digest.key.AiKeyRing
import codes.godwill.themis.notify.AndroidPromptPoster
import codes.godwill.themis.notify.NotificationPrivacy
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.model.UiMoney
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** When the coach's runs are due: the next given time of day, Nairobi time, after now. Pure, so it is tested without a phone. */
object CoachSchedule {
    fun nextAtMs(nowMs: Long, minutesOfDay: Int): Long {
        val now = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMs), NAIROBI)
        val at = LocalTime.of(minutesOfDay / 60, minutesOfDay % 60)
        var next = now.toLocalDate().atTime(at).atZone(NAIROBI)
        if (!next.isAfter(now)) next = next.plusDays(1)
        return next.toInstant().toEpochMilli()
    }
}

/**
 * The daily coach on WorkManager, as the morning summaries: one unique daily work per run
 * ([EVENING_WORK] at 21:00, [MORNING_WORK] at 07:30 by default), due at its time with a
 * schedule-time override and pinned back to it after each run, whatever happened, only with a
 * network. Retried with a backoff only when the failed request was surely not billed ([retries]).
 * No exact alarm, no new permission.
 */
object CoachWork {
    const val EVENING_WORK = codes.godwill.themis.chat.ChatStorage.COACH_EVENING_WORK
    const val MORNING_WORK = codes.godwill.themis.chat.ChatStorage.COACH_MORNING_WORK
    const val CHANNEL = codes.godwill.themis.chat.ChatStorage.COACH_CHANNEL
    private const val KIND = "kind"

    fun schedule(context: Context, prefs: CoachPreferences, replace: Boolean, nowMs: Long = System.currentTimeMillis()) {
        val work = WorkManager.getInstance(context.applicationContext)
        for (kind in CoachKind.entries) {
            val name = nameOf(kind)
            val on = if (kind == CoachKind.EVENING) prefs.evening else prefs.morning
            if (!on) {
                work.cancelUniqueWork(name)
                continue
            }
            val policy = if (replace) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP
            work.enqueueUniquePeriodicWork(name, policy, request(kind, prefs, nowMs).build())
        }
    }

    fun nameOf(kind: CoachKind) = if (kind == CoachKind.EVENING) EVENING_WORK else MORNING_WORK

    private fun request(kind: CoachKind, prefs: CoachPreferences, nowMs: Long) = PeriodicWorkRequestBuilder<CoachWorker>(24, TimeUnit.HOURS)
        .setNextScheduleTimeOverride(CoachSchedule.nextAtMs(nowMs, if (kind == CoachKind.EVENING) prefs.eveningAt else prefs.morningAt))
        .setInputData(workDataOf(KIND to kind.id))
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES)

    /** Puts the work back on its next time after a run (WorkManager would count 24 hours from the end). */
    fun pin(context: Context, id: java.util.UUID, kind: CoachKind, nowMs: Long = System.currentTimeMillis()) {
        WorkManager.getInstance(context.applicationContext).updateWork(request(kind, SharedCoachPreferences(context), nowMs).setId(id).build())
    }

    fun kindOf(id: String?): CoachKind? = CoachKind.entries.firstOrNull { it.id == id }

    fun runner(context: Context): DailyCoachRunner {
        val app = context.applicationContext
        return DailyCoachRunner(
            keys = AiKeyRing.forDevice(app),
            client = AnthropicChatClient(),
            store = FileChatStore.forDevice(app),
            chat = SharedChatPreferences(app),
            ai = SharedDigestPreferences(app),
            coach = SharedCoachPreferences(app),
            source = { now -> ChatSources.load(app, now) },
        )
    }

    internal const val MAX_ATTEMPTS = 4

    /**
     * Whether a failed run is tried again, the chat client's rule ([codes.godwill.themis.chat.net.AnthropicChatClient]):
     * only a rate limit, an overload or a server error, which the API answered without billing;
     * never a timeout or a lost connection, since that request may have reached the model and
     * every call is billed. At most [MAX_ATTEMPTS] runs in all.
     */
    internal fun retries(problem: codes.godwill.themis.chat.ChatProblem, runAttemptCount: Int): Boolean = problem in setOf(
        codes.godwill.themis.chat.ChatProblem.OVERLOADED, codes.godwill.themis.chat.ChatProblem.SERVER, codes.godwill.themis.chat.ChatProblem.RATE_LIMITED,
    ) && runAttemptCount + 1 < MAX_ATTEMPTS
}

/**
 * One run of the coach: the reading, then its notification. A run with nothing to send just ends.
 * Unless it is retried, the work is pinned back to its next time whatever happened, so one bad
 * run never ends the chain.
 */
class CoachWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val kind = CoachWork.kindOf(inputData.getString("kind")) ?: return Result.success()
        var retry = false
        try {
            val outcome = try {
                CoachWork.runner(applicationContext).run(kind)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                CoachOutcome.Failed(codes.godwill.themis.chat.ChatProblem.BAD_RESPONSE)
            }
            retry = outcome is CoachOutcome.Failed && CoachWork.retries(outcome.problem, runAttemptCount)
            if (retry) return Result.retry()
            if (outcome is CoachOutcome.Done) runCatching { CoachNotifier.postOrHold(applicationContext, outcome.plan, outcome.headline) }
        } finally {
            if (!retry && !isStopped) runCatching { CoachWork.pin(applicationContext, id, kind) }
        }
        return Result.success()
    }

}

/**
 * The coach's notification, on its own channel ("Daily coach"), local only: the reading's
 * headline (its figures filled in code; see [DailyCoachRunner.headline]) and the daily target
 * (worked out in code). While the app lock is on ([NotificationPrivacy]) it says only that the
 * reading is ready, and a reading on show loses its figures when the lock is turned on
 * ([redactShown]). The lock screen shows nothing of it (secret, as the daily update). A tap opens
 * the reading in Ask Themis.
 */
object CoachNotifier {
    /** Reserved near the top of the id range, like the app's other fixed notifications: prompt ids count up from 1. */
    internal const val ID = Int.MAX_VALUE - 6

    /** The id the coach's notification had at first, inside the prompts' range. */
    internal const val LEGACY_ID = 0x7E100

    /** The run the notification on show is about, kept in its extras so a redacted repost keeps its "ready" line. */
    private const val EXTRA_KIND = "codes.godwill.themis.coach.KIND"

    /** The intent action of the coach's notification: opens Ask Themis on the newest reading. */
    const val ACTION_COACH = codes.godwill.themis.chat.ChatLinks.ACTION_COACH

    /**
     * Creates the coach's channel, secret on the lock screen. The first channel was private, and
     * Android keeps a channel's visibility once made, so it is deleted and this new one made; an
     * owner who had switched the old one off keeps the coach off.
     */
    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val legacy = manager.getNotificationChannel(codes.godwill.themis.chat.ChatStorage.LEGACY_COACH_CHANNEL)
        val blocked = legacy?.importance == NotificationManager.IMPORTANCE_NONE && manager.getNotificationChannel(CHANNEL) == null
        if (legacy != null) manager.deleteNotificationChannel(codes.godwill.themis.chat.ChatStorage.LEGACY_COACH_CHANNEL)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL, context.getString(R.string.ai_coach_channel),
                if (blocked) NotificationManager.IMPORTANCE_NONE else NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = context.getString(R.string.ai_coach_channel_description)
                lockscreenVisibility = android.app.Notification.VISIBILITY_SECRET
            },
        )
    }

    private const val CHANNEL = CoachWork.CHANNEL

    /** What the notification shows. Pure, so it is tested without a phone. */
    class Shown(val title: String, val text: String?) {
        override fun toString(): String = "Shown(hidden)"
    }

    fun shown(context: Context, plan: CoachPlan, headline: String, redact: Boolean): Shown =
        shown(context, plan.kind, plan.targetNext, plan.currency, headline, redact)

    private fun shown(context: Context, kind: CoachKind, targetNext: Long?, currency: String, headline: String, redact: Boolean): Shown {
        val ready = context.getString(if (kind == CoachKind.EVENING) R.string.ai_coach_ready_evening else R.string.ai_coach_ready_morning)
        if (redact) return Shown(ready, null)
        val target = targetNext?.let { context.getString(R.string.ai_coach_target, MoneyFormat.format(UiMoney(it, currency))) }
        return Shown(headline.ifBlank { ready }, target)
    }

    /**
     * With the app lock just turned on, a reading on show loses its figures: it is posted again,
     * silently, as its "ready" line alone. A reading still on show under the first id (from before
     * this id was moved) is taken away. Nothing to do when none is on show or the lock is off.
     */
    fun redactShown(context: Context, redact: Boolean = NotificationPrivacy.redact(context)) {
        if (!redact) return
        val app = context.applicationContext
        val system = app.getSystemService(NotificationManager::class.java) ?: return
        if (system.activeNotifications.any { it.id == LEGACY_ID && it.tag == null }) system.cancel(LEGACY_ID)
        val on = system.activeNotifications.firstOrNull { it.id == ID && it.tag == null } ?: return
        val kind = CoachWork.kindOf(on.notification.extras.getString(EXTRA_KIND)) ?: CoachKind.EVENING
        post(app, kind, null, "KES", "", redact = true, silent = true)
    }

    /**
     * When the reading's notification must wait: the end of the owner's quiet hours (the same ones
     * every other notification keeps) when [nowMs] is inside them, else null. Pure, for the tests.
     */
    fun heldUntil(nowMs: Long, quiet: codes.godwill.themis.notify.QuietHours?): Long? =
        quiet?.takeIf { it.contains(nowMs) }?.endAfter(nowMs)

    /**
     * Posts the reading now, or, inside quiet hours, holds it: a one-off work posts it when they end
     * (the reading itself is already in Ask Themis). Returns the moment it is held until, or null.
     */
    fun postOrHold(context: Context, plan: CoachPlan, headline: String, nowMs: Long = System.currentTimeMillis()): Long? {
        val quiet = (context.applicationContext as? codes.godwill.themis.data.GraphOwner)?.graph?.notificationSettings?.quietHours()
        val until = heldUntil(nowMs, quiet)
        if (until == null) {
            post(context, plan.kind, plan.targetNext, plan.currency, headline)
            return null
        }
        val data = androidx.work.Data.Builder()
            .putString(CoachHeldWorker.KIND, plan.kind.id)
            .putString(CoachHeldWorker.HEADLINE, headline)
            .putString(CoachHeldWorker.CURRENCY, plan.currency)
            .apply { plan.targetNext?.let { putLong(CoachHeldWorker.TARGET, it) } }
            .build()
        val request = androidx.work.OneTimeWorkRequestBuilder<CoachHeldWorker>()
            .setInitialDelay(until - nowMs, TimeUnit.MILLISECONDS)
            .setInputData(data)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(CoachHeldWorker.NAME, androidx.work.ExistingWorkPolicy.REPLACE, request)
        return until
    }

    fun post(context: Context, plan: CoachPlan, headline: String, redact: Boolean = NotificationPrivacy.redact(context)) =
        post(context, plan.kind, plan.targetNext, plan.currency, headline, redact)

    internal fun post(
        context: Context,
        kind: CoachKind,
        targetNext: Long?,
        currency: String,
        headline: String,
        redact: Boolean = NotificationPrivacy.redact(context),
        silent: Boolean = false,
    ) {
        if (!MorningNotifier.permitted(context)) return
        ensureChannel(context)
        val s = shown(context, kind, targetNext, currency, headline, redact)
        val open = PendingIntent.getActivity(
            context, ID,
            Intent(context, MainActivity::class.java).setAction(ACTION_COACH).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val ready = context.getString(if (kind == CoachKind.EVENING) R.string.ai_coach_ready_evening else R.string.ai_coach_ready_morning)
        val public = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(AndroidPromptPoster.SMALL_ICON).setContentTitle(ready).setLocalOnly(true).build()
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(AndroidPromptPoster.SMALL_ICON)
            .setContentTitle(s.title)
            .apply { s.text?.let { setContentText(it) } }
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setPublicVersion(public)
            .setLocalOnly(true)
            .setAutoCancel(true)
            .setSilent(silent)
            .setContentIntent(open)
            .addExtras(android.os.Bundle().apply { putString(EXTRA_KIND, kind.id) })
            .build()
        try {
            NotificationManagerCompat.from(context).notify(ID, n)
        } catch (_: SecurityException) {
            // The permission was taken away between the check and the post: nothing is shown.
        }
    }
}

/** Posts a coach reading held through quiet hours, once they end. The app lock is read at posting time. */
class CoachHeldWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val kind = CoachWork.kindOf(inputData.getString(KIND)) ?: return Result.success()
        val headline = inputData.getString(HEADLINE).orEmpty()
        val currency = inputData.getString(CURRENCY) ?: return Result.success()
        val target = if (inputData.hasKeyWithValueOfType(TARGET, java.lang.Long::class.java)) inputData.getLong(TARGET, 0L) else null
        CoachNotifier.post(applicationContext, kind, target, currency, headline)
        return Result.success()
    }

    companion object {
        const val NAME = "themis.coach-held"
        const val KIND = "kind"
        const val HEADLINE = "headline"
        const val CURRENCY = "currency"
        const val TARGET = "target"
    }
}
