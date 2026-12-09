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
 * schedule-time override and pinned back to it after each run, only with a network, retried
 * with a backoff. No exact alarm, no new permission.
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
}

/** One run of the coach: the reading, then its notification. A run with nothing to send just ends. */
class CoachWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val kind = CoachWork.kindOf(inputData.getString("kind")) ?: return Result.success()
        val outcome = CoachWork.runner(applicationContext).run(kind)
        val retry = outcome is CoachOutcome.Failed && outcome.problem.retryable() && runAttemptCount + 1 < CoachWork.MAX_ATTEMPTS
        if (retry) return Result.retry()
        if (outcome is CoachOutcome.Done) CoachNotifier.postOrHold(applicationContext, outcome.plan, outcome.headline)
        runCatching { CoachWork.pin(applicationContext, id, kind) }
        return Result.success()
    }

    private fun codes.godwill.themis.chat.ChatProblem.retryable() = this in setOf(
        codes.godwill.themis.chat.ChatProblem.NO_CONNECTION, codes.godwill.themis.chat.ChatProblem.TIMED_OUT,
        codes.godwill.themis.chat.ChatProblem.OVERLOADED, codes.godwill.themis.chat.ChatProblem.SERVER, codes.godwill.themis.chat.ChatProblem.RATE_LIMITED,
    )
}

/**
 * The coach's notification, on its own channel ("Daily coach"), local only: the reading's
 * headline and the daily target (worked out in code). While the app lock is on
 * ([NotificationPrivacy]) it says only that the reading is ready. The lock screen always shows
 * the title alone. A tap opens the reading in Ask Themis.
 */
object CoachNotifier {
    private const val ID = 0x7E100

    /** The intent action of the coach's notification: opens Ask Themis on the newest reading. */
    const val ACTION_COACH = codes.godwill.themis.chat.ChatLinks.ACTION_COACH

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.ai_coach_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = context.getString(R.string.ai_coach_channel_description)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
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

    internal fun post(context: Context, kind: CoachKind, targetNext: Long?, currency: String, headline: String, redact: Boolean = NotificationPrivacy.redact(context)) {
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
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setLocalOnly(true)
            .setAutoCancel(true)
            .setContentIntent(open)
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
