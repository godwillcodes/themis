package codes.godwill.themis.notify

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import codes.godwill.themis.MainActivity
import codes.godwill.themis.R
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.daily.DailyUpdate
import codes.godwill.themis.core.daily.dailyUpdate
import codes.godwill.themis.data.GraphOwner
import codes.godwill.themis.ui.format.displayName
import java.time.Instant
import java.time.LocalTime
import java.util.concurrent.TimeUnit

/**
 * The daily spending update: on by default, at 20:30 Nairobi time unless the owner picks another
 * time. "KSh 2,340 spent today", then how that compares with the usual day, the biggest item and
 * the month so far against the same point last month. Every figure comes from [dailyUpdate] in
 * the core; nothing here adds anything up, and no language model is asked (the connected build
 * sends nothing for it either). Tapping it opens the reported day's month on the month tab (even
 * when tapped after midnight); an update run after midnight says "yesterday".
 *
 * On the lock screen it shows nothing (the channel and the notification are secret; the public
 * version says only that it is in). With the app lock on ([NotificationPrivacy]) it is that line
 * alone everywhere. Local only, never on a watch. In quiet hours it arrives silently.
 *
 * Scheduled as one unique piece of one-off work for the next time of day, and each run schedules
 * the next: a periodic request cannot hold a time of day and drifts. WorkManager may run it a
 * little late when the phone is dozing; that is the price of needing no exact-alarm permission.
 */
object DailyUpdateNotice {
    const val WORK_NAME = "themis.daily-update"
    const val NOTIFICATION_ID = Int.MAX_VALUE - 4

    /** On the tap's intent and in the notification's extras: the day reported, as [java.time.LocalDate.toEpochDay]. */
    const val EXTRA_DAY = "codes.godwill.themis.extra.DAY"

    /** 20:30. */
    const val DEFAULT_MINUTE = 20 * 60 + 30

    /**
     * Schedules (enabled) or cancels the update, due at the next [minute] after [nowMs]. [replace]
     * starts again from that moment (the owner changed the time, or a run is scheduling the next);
     * otherwise work already in place is kept, as on every app start. [fromRun] is a run scheduling
     * the next: it is appended after the running work, since replacing would cancel the run itself.
     */
    fun schedule(
        context: Context,
        enabled: Boolean,
        minute: Int,
        replace: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
        fromRun: Boolean = false,
    ) {
        val work = WorkManager.getInstance(context.applicationContext)
        if (!enabled) {
            work.cancelUniqueWork(WORK_NAME)
            return
        }
        val at = if (fromRun) nextAfterRunAtMs(nowMs, minute) else nextRunAtMs(nowMs, minute)
        val request = OneTimeWorkRequestBuilder<DailyUpdateWorker>()
            .setInitialDelay(at - nowMs, TimeUnit.MILLISECONDS)
            .build()
        val policy = when {
            fromRun -> ExistingWorkPolicy.APPEND_OR_REPLACE
            replace -> ExistingWorkPolicy.REPLACE
            else -> ExistingWorkPolicy.KEEP
        }
        work.enqueueUniqueWork(WORK_NAME, policy, request)
    }

    /** The first moment at [minute] past midnight, Nairobi time, strictly after [nowMs]. */
    fun nextRunAtMs(nowMs: Long, minute: Int): Long {
        val now = Instant.ofEpochMilli(nowMs).atZone(NAIROBI)
        var at = now.toLocalDate().atTime(LocalTime.of(minute / 60, minute % 60)).atZone(NAIROBI)
        if (!at.isAfter(now)) at = at.plusDays(1)
        return at.toInstant().toEpochMilli()
    }

    /**
     * When the run after one at [nowMs] is due: the next [minute] after the time this run was for.
     * A run a few minutes early ([reportAtMs] counts it as this evening's) schedules tomorrow's,
     * never this evening's again, which would post the update twice.
     */
    fun nextAfterRunAtMs(nowMs: Long, minute: Int): Long = nextRunAtMs(maxOf(nowMs, dueAtMs(nowMs, minute)), minute)

    /**
     * The update's words: a title and the lines under it. Amounts as on the screens ("KSh 1,250").
     * [day] is the day reported: its tap opens that day's month, even when tapped after midnight.
     */
    data class Words(val title: String, val lines: List<String>, val day: java.time.LocalDate? = null) {
        override fun toString(): String = "Words(hidden)"
    }

    /**
     * The words for [update]. When its day is before [today] (a run after midnight reports the
     * evening before), the title says "yesterday" and the words carry the day for the tap. A usual
     * day of nothing is said in words, never as "KSh 0".
     */
    fun words(resources: Resources, update: DailyUpdate, today: java.time.LocalDate = update.date): Words {
        val money = NotificationText::amount
        val lines = mutableListOf<String>()
        val past = update.date.isBefore(today)
        val title = if (update.spent.minorUnits == 0L && update.otherCurrencyToday) {
            resources.getString(if (past) R.string.notify_daily_title_no_shillings_yesterday else R.string.notify_daily_title_no_shillings)
        } else if (update.spent.minorUnits == 0L) {
            lines += resources.getString(R.string.notify_daily_nothing_wink)
            resources.getString(if (past) R.string.notify_daily_title_nothing_yesterday else R.string.notify_daily_title_nothing)
        } else {
            resources.getString(if (past) R.string.notify_daily_title_yesterday else R.string.notify_daily_title, money(update.spent))
        }
        val usual = update.usual
        val v = update.versusUsual
        if (usual != null && v != null) {
            if (usual.minorUnits == 0L) {
                // Half the days or more cost nothing: "KSh 0 more than your usual day" says nothing, so it is said plainly.
                if (update.spent.minorUnits != 0L) lines += resources.getString(R.string.notify_daily_usual_zero)
            } else if (update.spent.minorUnits != 0L || v.kind != DailyUpdate.Versus.Kind.LESS) {
                lines += when (v.kind) {
                    DailyUpdate.Versus.Kind.ABOUT_THE_SAME -> resources.getString(R.string.notify_daily_usual_same, money(usual))
                    DailyUpdate.Versus.Kind.MORE -> resources.getString(R.string.notify_daily_usual_more, money(v.difference))
                    DailyUpdate.Versus.Kind.LESS -> resources.getString(R.string.notify_daily_usual_less, money(v.difference))
                }
            }
        }
        update.biggest?.let { b ->
            val name = b.name?.let(::displayName)
            lines += if (name != null) resources.getString(R.string.notify_daily_biggest, money(b.amount), name)
            else resources.getString(R.string.notify_daily_biggest_unnamed, money(b.amount))
        }
        val month = money(update.monthSoFar)
        lines += when (val v = update.versusLastMonth) {
            null -> resources.getString(R.string.notify_daily_month, month)
            else -> when (v.kind) {
                DailyUpdate.Versus.Kind.ABOUT_THE_SAME -> resources.getString(R.string.notify_daily_month_same, month)
                DailyUpdate.Versus.Kind.MORE -> resources.getString(R.string.notify_daily_month_more, month, money(v.difference))
                DailyUpdate.Versus.Kind.LESS -> resources.getString(R.string.notify_daily_month_less, month, money(v.difference))
            }
        }
        if (update.otherCurrencyToday) lines += resources.getString(R.string.notify_daily_other_currency)
        return Words(title, lines, day = update.date)
    }

    /**
     * Posts the update. With [redact] (the app lock is on) only the public line is shown. [silent]
     * in quiet hours. Returns true when posted.
     */
    fun post(context: Context, words: Words, redact: Boolean = NotificationPrivacy.redact(context), silent: Boolean = false): Boolean {
        val app = context.applicationContext
        if (!permitted(app)) return false
        AndroidPromptPoster.ensureChannels(app)
        val open = PendingIntent.getActivity(
            app, NOTIFICATION_ID,
            Intent(app, MainActivity::class.java).setAction(AndroidPromptPoster.ACTION_TODAY)
                .apply { words.day?.let { putExtra(EXTRA_DAY, it.toEpochDay()) } }
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val publicTitle = app.getString(R.string.notify_daily_public)
        val public = NotificationCompat.Builder(app, AndroidPromptPoster.CHANNEL_DAILY)
            .setSmallIcon(AndroidPromptPoster.SMALL_ICON)
            .setContentTitle(publicTitle)
            .setLocalOnly(true)
            .build()
        val builder = NotificationCompat.Builder(app, AndroidPromptPoster.CHANNEL_DAILY)
            .setSmallIcon(AndroidPromptPoster.SMALL_ICON)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setPublicVersion(public)
            .setLocalOnly(true)
            .setAutoCancel(true)
            .setSilent(silent)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(open)
        words.day?.let { builder.addExtras(android.os.Bundle().apply { putLong(EXTRA_DAY, it.toEpochDay()) }) }
        if (redact) {
            builder.setContentTitle(publicTitle)
        } else {
            val body = words.lines.joinToString(" ")
            builder.setContentTitle(words.title).setContentText(body).setStyle(NotificationCompat.BigTextStyle().bigText(body))
        }
        NotificationManagerCompat.from(app).notify(NOTIFICATION_ID, builder.build())
        return true
    }

    /**
     * With the app lock just turned on, an update on show loses its figures: it is posted again as
     * its public line alone. Nothing to do when it is not on show or the lock is off.
     */
    fun redactShown(context: Context, redact: Boolean = NotificationPrivacy.redact(context)) {
        if (!redact) return
        val app = context.applicationContext
        val system = app.getSystemService(android.app.NotificationManager::class.java) ?: return
        val on = system.activeNotifications.firstOrNull { it.id == NOTIFICATION_ID && it.tag == null } ?: return
        // The day it reported stays on the tap.
        val day = on.notification.extras.getLong(EXTRA_DAY, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }?.let(java.time.LocalDate::ofEpochDay)
        post(app, Words("", emptyList(), day), redact = true, silent = true)
    }

    private fun permitted(app: Context): Boolean = (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
        NotificationManagerCompat.from(app).areNotificationsEnabled()

    /** A run this long after its time is not posted: the day it would describe is over. */
    const val LATE_LIMIT_MS = 3 * 60 * 60 * 1000L
    private const val EARLY_SLACK_MS = 10 * 60 * 1000L

    /**
     * The moment a run at [nowMs] reports up to, for an update due at [minute] past midnight: the
     * latest due time at or before now, and the report covers that time's day up to now, or to the
     * day's end when the run came after midnight. Null when the run is more than [LATE_LIMIT_MS]
     * after its time (the phone was off all evening, say): a morning run must never call the new
     * day's few shillings "today", and yesterday's update is old news by then.
     */
    fun reportAtMs(nowMs: Long, minute: Int): Long? {
        val due = dueAtMs(nowMs, minute)
        if (nowMs - due > LATE_LIMIT_MS) return null
        val endOfDueDay = Instant.ofEpochMilli(due).atZone(NAIROBI).toLocalDate().plusDays(1).atStartOfDay(NAIROBI).toInstant().toEpochMilli()
        return minOf(nowMs, endOfDueDay - 1)
    }

    /** The time a run at [nowMs] is for: the latest due time at or before now, or one a few minutes ahead (the run came early). */
    private fun dueAtMs(nowMs: Long, minute: Int): Long {
        val next = nextRunAtMs(nowMs, minute)
        // A run a few minutes early (the clock nudged, say) is that evening's run, not yesterday's.
        return if (next - nowMs <= EARLY_SLACK_MS) next else Instant.ofEpochMilli(next).atZone(NAIROBI).minusDays(1).toInstant().toEpochMilli()
    }

    /**
     * One run: posts the update when it is on, on time ([reportAtMs]) and the ledger holds
     * anything. Whatever happens, even a failure reading the ledger, the next run is scheduled
     * ([nextAfterRunAtMs]), so one bad run never ends the chain. Returns true when posted.
     */
    suspend fun run(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
        ledger: (suspend () -> codes.godwill.themis.core.engine.Ledger)? = null,
    ): Boolean {
        val graph = (context.applicationContext as GraphOwner).graph
        val settings = graph.notificationSettings ?: return false
        if (!settings.dailyUpdateEnabled()) return false
        val minute = settings.dailyUpdateMinute()
        var posted = false
        try {
            val reportAt = reportAtMs(nowMs, minute)
            val current = if (reportAt == null) null else (ledger ?: { graph.categories.currentLedger() })()
            if (reportAt != null && current != null && current.entries.isNotEmpty()) {
                val today = Instant.ofEpochMilli(nowMs).atZone(NAIROBI).toLocalDate()
                val words = words(context.resources, dailyUpdate(current, reportAt), today)
                posted = post(context, words, silent = settings.quietHours().contains(nowMs))
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Nothing is posted today; tomorrow's run is still scheduled below.
        } finally {
            runCatching { schedule(context, true, minute, nowMs = nowMs, fromRun = true) }
        }
        return posted
    }
}

class DailyUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        try {
            DailyUpdateNotice.run(applicationContext)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // run() schedules the next run itself, whatever happened.
        }
        return Result.success()
    }
}
