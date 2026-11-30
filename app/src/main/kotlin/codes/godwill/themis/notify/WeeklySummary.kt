package codes.godwill.themis.notify

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import codes.godwill.themis.MainActivity
import codes.godwill.themis.R
import codes.godwill.themis.core.insights.Insight
import codes.godwill.themis.data.GraphOwner
import codes.godwill.themis.core.NAIROBI
import kotlinx.coroutines.flow.first
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.TimeUnit

/**
 * The weekly summary: off until the owner turns it on. Once a week, on the owner's chosen day
 * ([NotificationSettings.weeklySummaryDay], Sunday by default) at 18:00 Nairobi time, when the
 * month's headline holds at least one observation, posts "Your weekly summary is ready", which
 * opens the insights screen. Expanded, it lists the top three observations, chosen by the core's
 * headline rules and worded by the core's templates ([SummaryText]); they hold amounts and
 * names, so the lock screen shows only the title (a public version with nothing else), and the
 * notification is local only, never bridged to a watch. While the app lock is on (and the phone
 * has a screen lock, [NotificationPrivacy]) it is the title alone everywhere, unlocked too.
 */
object WeeklySummary {
    const val WORK_NAME = "themis.weekly-summary"
    const val NOTIFICATION_ID = Int.MAX_VALUE - 1
    const val TOP = 3

    /** The time of day the summary comes, in Nairobi time. */
    val AT: LocalTime = LocalTime.of(18, 0)

    /**
     * Schedules (enabled) or cancels the weekly work, first due at the next [day] at [AT] after
     * [nowMs]. [replace] starts the schedule again from that moment (the owner just turned the
     * summary on or changed its day); otherwise a schedule already in place is kept, as on every
     * app start.
     */
    fun schedule(
        context: Context,
        enabled: Boolean,
        replace: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
        day: DayOfWeek = NotificationSettings.forDevice(context).weeklySummaryDay(),
    ) {
        val work = WorkManager.getInstance(context.applicationContext)
        if (!enabled) {
            work.cancelUniqueWork(WORK_NAME)
            return
        }
        val request = PeriodicWorkRequestBuilder<WeeklySummaryWorker>(7, TimeUnit.DAYS)
            .setInitialDelay(nextRunAtMs(nowMs, day) - nowMs, TimeUnit.MILLISECONDS)
            .build()
        val policy = if (replace) ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE else ExistingPeriodicWorkPolicy.KEEP
        work.enqueueUniquePeriodicWork(WORK_NAME, policy, request)
    }

    /** The first [day] at [AT], Nairobi time, strictly after [nowMs]. */
    fun nextRunAtMs(nowMs: Long, day: DayOfWeek): Long {
        val now = Instant.ofEpochMilli(nowMs).atZone(NAIROBI)
        var at = now.toLocalDate().with(TemporalAdjusters.nextOrSame(day)).atTime(AT).atZone(NAIROBI)
        if (!at.isAfter(now)) at = at.plusWeeks(1)
        return at.toInstant().toEpochMilli()
    }

    /** The observations the summary is about: the headline's first [TOP]. */
    fun top(headline: List<Insight>): List<Insight> = headline.take(TOP)

    /**
     * Posts the summary when there is something to say and it may be shown. [lines] are the
     * observations as text (see [SummaryText]); with none that can be written, or with [redact]
     * (the app lock is on), the notification is the plain title alone. Returns true when posted.
     */
    fun post(
        context: Context,
        top: List<Insight>,
        lines: List<String> = emptyList(),
        redact: Boolean = NotificationPrivacy.redact(context),
    ): Boolean {
        if (top.isEmpty()) return false
        val app = context.applicationContext
        if (!permitted(app)) return false
        notify(app, if (redact) emptyList() else lines)
        return true
    }

    /**
     * The app lock was turned on: a summary on show now is posted again as its title alone. One
     * that is not on show stays away; with the lock off nothing changes (its lines are not kept).
     */
    fun redactShown(context: Context, redact: Boolean = NotificationPrivacy.redact(context)) {
        if (!redact) return
        val app = context.applicationContext
        val system = app.getSystemService(android.app.NotificationManager::class.java) ?: return
        if (!permitted(app) || system.activeNotifications.none { it.id == NOTIFICATION_ID && it.tag == null }) return
        notify(app, emptyList())
    }

    private fun permitted(app: Context): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun notify(app: Context, lines: List<String>) {
        AndroidPromptPoster.ensureChannels(app)
        val open = PendingIntent.getActivity(
            app, NOTIFICATION_ID,
            Intent(app, MainActivity::class.java).setAction(AndroidPromptPoster.ACTION_INSIGHTS)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val title = app.getString(R.string.notify_weekly_title)
        val public = NotificationCompat.Builder(app, AndroidPromptPoster.CHANNEL_WEEKLY)
            .setSmallIcon(AndroidPromptPoster.SMALL_ICON)
            .setContentTitle(title)
            .setLocalOnly(true)
            .build()
        val builder = NotificationCompat.Builder(app, AndroidPromptPoster.CHANNEL_WEEKLY)
            .setSmallIcon(AndroidPromptPoster.SMALL_ICON)
            .setContentTitle(title)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setLocalOnly(true)
            .setAutoCancel(true)
            .setContentIntent(open)
        val shown = lines.take(TOP)
        if (shown.isNotEmpty()) {
            builder.setStyle(NotificationCompat.InboxStyle().setBigContentTitle(title).also { style -> shown.forEach { style.addLine(it) } })
        }
        NotificationManagerCompat.from(app).notify(NOTIFICATION_ID, builder.build())
    }
}

class WeeklySummaryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val graph = (applicationContext as GraphOwner).graph
        if (graph.notificationSettings?.weeklySummaryEnabled() != true) return Result.success()
        val today = LocalDate.now(NAIROBI)
        val top = WeeklySummary.top(graph.repository.headline(YearMonth.from(today)).first())
        val lines = SummaryText.lines(applicationContext.resources, today, top, graph.repository::subjectName)
        WeeklySummary.post(applicationContext, top, lines)
        return Result.success()
    }
}
