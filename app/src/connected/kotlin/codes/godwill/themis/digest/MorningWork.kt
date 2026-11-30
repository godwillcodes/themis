package codes.godwill.themis.digest

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import codes.godwill.themis.MainActivity
import codes.godwill.themis.R
import codes.godwill.themis.core.digest.SummaryKind
import codes.godwill.themis.digest.key.AiKeyRing
import codes.godwill.themis.digest.net.AnthropicDigestClient
import codes.godwill.themis.notify.AndroidPromptPoster
import codes.godwill.themis.notify.NotificationPrivacy
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The morning summaries' schedule, on WorkManager (persisted, so it survives a reboot and an app
 * update; re-registered with KEEP on every app start):
 *  - one unique daily work, [DigestStorage.MORNING_WORK], due at the next 07:30 Nairobi time
 *    (the phone's own zone changes nothing). WorkManager would count each next period from when
 *    the last one finished, so a late morning would carry over; each finished run therefore pins
 *    the next one back to 07:30 with a schedule-time override ([pin]). It runs only with a
 *    network, and retries with an exponential backoff from 10 minutes while something may still
 *    work that morning;
 *  - one unique one-time work, [DigestStorage.MORNING_DELIVERY_WORK], that posts what was made
 *    at 08:00 (at once when the summaries were made later than that).
 *
 * No exact alarm: SCHEDULE_EXACT_ALARM is denied by default to apps targeting Android 14 and later,
 * USE_EXACT_ALARM is for alarm clocks and calendars, and a summary a few minutes late under Doze
 * costs nothing. The permissions stay exactly as the build checks list them.
 */
object MorningWork {
    fun schedule(context: Context, choice: MorningChoice, replace: Boolean, nowMs: Long = System.currentTimeMillis()) {
        val work = WorkManager.getInstance(context.applicationContext)
        if (!choice.any) {
            work.cancelUniqueWork(DigestStorage.MORNING_WORK)
            work.cancelUniqueWork(DigestStorage.MORNING_DELIVERY_WORK)
            return
        }
        val request = daily(nowMs).build()
        // UPDATE (the owner changed the switches) moves the next run to the coming 07:30; KEEP (every app start) leaves a schedule in place.
        // WorkManager allows a schedule-time override with these two only.
        val policy = if (replace) ExistingPeriodicWorkPolicy.UPDATE else ExistingPeriodicWorkPolicy.KEEP
        work.enqueueUniquePeriodicWork(DigestStorage.MORNING_WORK, policy, request)
    }

    /** The daily work, next due at the 07:30 after [nowMs]. */
    private fun daily(nowMs: Long) = PeriodicWorkRequestBuilder<MorningWorker>(24, TimeUnit.HOURS)
        .setNextScheduleTimeOverride(MorningSchedule.nextGenerateAtMs(nowMs))
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_MINUTES, TimeUnit.MINUTES)

    /**
     * Puts the daily work [id] back on the next 07:30 after [nowMs]. Called at the end of each
     * finished run: WorkManager keeps an override set while the work runs (it clears only one of
     * the generation the run started with), so the next period starts at 07:30, not 24 hours
     * after this one ended.
     */
    fun pin(context: Context, id: java.util.UUID, nowMs: Long = System.currentTimeMillis()) {
        WorkManager.getInstance(context.applicationContext).updateWork(daily(nowMs).setId(id).build())
    }

    fun deliverAfter(context: Context, delayMs: Long) {
        val request = OneTimeWorkRequestBuilder<MorningDeliveryWorker>().setInitialDelay(delayMs, TimeUnit.MILLISECONDS).build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(DigestStorage.MORNING_DELIVERY_WORK, ExistingWorkPolicy.REPLACE, request)
    }

    const val BACKOFF_MINUTES = 10L

    fun runner(context: Context): MorningRunner {
        val app = context.applicationContext
        return MorningRunner(
            keys = AiKeyRing.forDevice(app),
            client = AnthropicDigestClient(),
            store = FileDigestStore.forDevice(app),
            preferences = SharedDigestPreferences(app),
            state = FileMorningState(File(app.noBackupFilesDir, DigestStorage.MORNING_STATE_FILE)),
            source = { kind -> DigestSources.inputs(app, kind, System.currentTimeMillis()) },
        )
    }
}

/** Makes the summaries due this morning. See [MorningRunner] for what it sends, and when it never sends. */
class MorningWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = when (val r = MorningWork.runner(applicationContext).run(runAttemptCount + 1)) {
        MorningResult.Retry -> Result.retry()
        is MorningResult.Finished -> {
            if (!r.day.notified) MorningWork.deliverAfter(applicationContext, MorningSchedule.deliverDelayMs(System.currentTimeMillis()))
            runCatching { MorningWork.pin(applicationContext, id) }
            Result.success()
        }
    }
}

/** Posts this morning's summaries, and once any that were given up, at 08:00. */
class MorningDeliveryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext
        val (made, failed) = MorningWork.runner(app).takeNews(FileDigestStore.forDevice(app)) ?: return Result.success()
        MorningNotifier.post(app, made, failed)
        return Result.success()
    }
}

/**
 * The morning summaries' notifications, on their own channel ("Morning summaries"), local only.
 * While the app lock is on ([NotificationPrivacy]) each says only that a summary is ready, and the
 * summary opens behind the lock; with it off, the first observation shows, and all of them when
 * expanded. The lock screen always shows the title alone. Several on one morning are grouped.
 */
object MorningNotifier {
    private const val GROUP = "themis.morning"
    private const val BASE_ID = 0x7E000
    private const val SUMMARY_ID = BASE_ID + 9
    private const val FAILED_ID = BASE_ID + 10

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(DigestStorage.MORNING_CHANNEL, context.getString(R.string.morning_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = context.getString(R.string.morning_channel_description)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
            },
        )
    }

    fun permitted(context: Context): Boolean = (
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) && NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** The title of a summary of [kind]. */
    fun titleOf(context: Context, kind: SummaryKind): String = context.getString(
        when (kind) {
            SummaryKind.DAY -> R.string.morning_title_day
            SummaryKind.WEEK -> R.string.morning_title_week
            SummaryKind.MONTH -> R.string.morning_title_month
            SummaryKind.MONTH_SO_FAR -> R.string.morning_title_month_so_far
        },
    )

    /** What a notification shows: [redact] leaves only the plain "ready" line. Pure, so it is tested without a phone. */
    class Shown(val title: String, val text: String?, val lines: List<String>) {
        override fun toString(): String = "Shown(hidden)"
    }

    fun shown(context: Context, digest: StoredDigest, redact: Boolean): Shown =
        if (redact) {
            Shown(context.getString(R.string.morning_ready), null, emptyList())
        } else {
            Shown(titleOf(context, digest.kind), digest.observations.firstOrNull(), digest.observations)
        }

    fun post(context: Context, made: List<StoredDigest>, failed: List<Pair<SummaryKind, MorningProblem>>, redact: Boolean = NotificationPrivacy.redact(context)) {
        if (!permitted(context)) return
        ensureChannel(context)
        val manager = NotificationManagerCompat.from(context)
        val grouped = made.size + (if (failed.isEmpty()) 0 else 1) > 1
        try {
            for (d in made) {
                val s = shown(context, d, redact)
                val b = base(context)
                    .setContentTitle(s.title)
                    .apply { s.text?.let { setContentText(it) } }
                    .apply { if (s.lines.isNotEmpty()) setStyle(NotificationCompat.BigTextStyle().bigText(s.lines.joinToString("\n") { "• $it" })) }
                if (grouped) b.setGroup(GROUP)
                manager.notify(BASE_ID + d.kind.ordinal, b.build())
            }
            if (failed.isNotEmpty()) {
                val problem = failed.first().second
                val b = base(context)
                    .setContentTitle(context.getString(R.string.morning_failed_title))
                    .setContentText(context.getString(failedText(problem)))
                    .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(failedText(problem))))
                if (grouped) b.setGroup(GROUP)
                manager.notify(FAILED_ID, b.build())
            }
            if (grouped) {
                manager.notify(
                    SUMMARY_ID,
                    base(context).setContentTitle(context.getString(R.string.morning_ready)).setGroup(GROUP).setGroupSummary(true).build(),
                )
            }
        } catch (_: SecurityException) {
            // The permission was taken away between the check and the post: nothing is shown.
        }
    }

    fun failedText(problem: MorningProblem): Int = when (problem) {
        MorningProblem.NO_KEY -> R.string.morning_failed_no_key
        MorningProblem.KEY_UNREADABLE -> R.string.morning_failed_key_unreadable
        MorningProblem.KEY_REJECTED -> R.string.morning_failed_key_rejected
        MorningProblem.BILLING -> R.string.morning_failed_billing
        MorningProblem.SPEND_LIMIT -> R.string.morning_failed_spend_limit
        MorningProblem.NO_CONNECTION -> R.string.morning_failed_no_connection
        MorningProblem.TIMED_OUT -> R.string.morning_failed_timed_out
        MorningProblem.BUSY -> R.string.morning_failed_busy
        MorningProblem.REFUSED -> R.string.morning_failed_refused
        MorningProblem.MISSED -> R.string.morning_failed_missed
        MorningProblem.INTERRUPTED -> R.string.morning_failed_interrupted
    }

    private fun base(context: Context): NotificationCompat.Builder {
        val open = PendingIntent.getActivity(
            context, BASE_ID,
            Intent(context, MainActivity::class.java).setAction(DigestLinks.ACTION_SUMMARIES)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val public = NotificationCompat.Builder(context, DigestStorage.MORNING_CHANNEL)
            .setSmallIcon(AndroidPromptPoster.SMALL_ICON)
            .setContentTitle(context.getString(R.string.morning_ready))
            .setLocalOnly(true)
            .build()
        return NotificationCompat.Builder(context, DigestStorage.MORNING_CHANNEL)
            .setSmallIcon(AndroidPromptPoster.SMALL_ICON)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setLocalOnly(true)
            .setAutoCancel(true)
            .setContentIntent(open)
    }
}
