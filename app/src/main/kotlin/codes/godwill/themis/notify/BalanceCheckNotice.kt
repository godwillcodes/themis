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
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.balances.BALANCE_ACCOUNTS
import codes.godwill.themis.core.balances.BalanceAnchor
import codes.godwill.themis.core.balances.BalanceCheck
import codes.godwill.themis.core.balances.BalanceCheckRecord
import codes.godwill.themis.core.balances.Balances
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.data.GraphOwner
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.LocalTime
import java.time.YearMonth
import java.util.concurrent.TimeUnit

/** An account whose worked-out balance is due a check with the owner, and the figure to ask about. */
data class BalanceQuestion(val account: Provider, val amount: Money) {
    override fun toString(): String = "BalanceQuestion($account, hidden)"
}

/**
 * Which balances to check with the owner. The default is the engine's own rule (core
 * [BalanceCheck.dueAll]), the same one the home card uses, from the same inputs: the in-app card and
 * this notification can never disagree about whether to ask, or about the figure.
 */
interface BalanceCheckSource {
    /** The accounts due a check at [nowMs], with the figure to ask about. Pure. */
    fun due(ledger: Ledger, anchors: List<BalanceAnchor>, records: List<BalanceCheckRecord>, nowMs: Long): List<BalanceQuestion>

    /** The figure the app holds for [account] now (the one the balance card shows), to check a "Right" against. */
    fun current(ledger: Ledger, anchors: List<BalanceAnchor>, account: Provider, nowMs: Long): Money?

    companion object {
        val DEFAULT: BalanceCheckSource = EngineBalanceCheck
    }
}

/**
 * Core [BalanceCheck]: asked when the figure is worked out (not printed or just confirmed) and the
 * owner has never confirmed it, confirmed it more than [BalanceCheck.RECHECK_AFTER_DAYS] days ago, or
 * the printed balances stopped adding up since; never twice for one account on one day, and not while
 * "Ask me later" ([BalanceCheck.SNOOZE_DAYS] days) holds. Answers are the meta rows the repository keeps
 * (balance_check.<ACCOUNT>.answered/.snoozed), shared with the card.
 */
object EngineBalanceCheck : BalanceCheckSource {
    private fun overview(ledger: Ledger, anchors: List<BalanceAnchor>, nowMs: Long) =
        Balances.overview(ledger, YearMonth.from(Instant.ofEpochMilli(nowMs).atZone(NAIROBI)), nowMs, anchors)

    override fun due(ledger: Ledger, anchors: List<BalanceAnchor>, records: List<BalanceCheckRecord>, nowMs: Long): List<BalanceQuestion> =
        BalanceCheck.dueAll(ledger, overview(ledger, anchors, nowMs), anchors, records, nowMs)
            .filter { it.account in BALANCE_ACCOUNTS && it.amount.minorUnits >= 0 }
            .map { BalanceQuestion(it.account, it.amount) }

    override fun current(ledger: Ledger, anchors: List<BalanceAnchor>, account: Provider, nowMs: Long): Money? =
        overview(ledger, anchors, nowMs).accounts.firstOrNull { it.current.account == account }?.current?.amount
}

/**
 * The balance check: "Is your Absa balance about KSh 12,400?" with Right and Not quite. Asks
 * what the engine says is due ([BalanceCheckSource.DEFAULT], the home card's rule), at most once a
 * week per account (an unanswered question is not asked again for [ASK_EVERY_DAYS] days; the home
 * card keeps asking meanwhile), never in quiet hours, and only while the owner has it on. Right stores the figure as the owner's balance (an anchor), after checking the app still
 * holds that figure; Not quite opens the app on the account's balance, ready to type the right
 * one. Nothing shows on the lock screen; with the app lock on it is "Quick balance check?" with no
 * buttons (a Right would confirm a figure unseen). Local only.
 */
object BalanceCheckNotice {
    const val WORK_NAME = "themis.balance-check"

    /** The time of day the daily look happens, Nairobi time: late morning, after the morning's texts. */
    val AT: LocalTime = LocalTime.of(11, 0)

    /** One account is asked about at most once in this many days, answered or not. */
    const val ASK_EVERY_DAYS = 7L

    /**
     * The minute of the day the look happens: [AT], or the end of the owner's quiet hours when
     * they cover it (a look inside them would ask nothing, every day).
     */
    fun lookMinute(quiet: QuietHours): Int {
        val at = AT.hour * 60 + AT.minute
        return if (quiet.covers(at)) quiet.endMinute else at
    }

    fun notificationId(account: Provider): Int = Int.MAX_VALUE - 10 - account.ordinal

    /**
     * Schedules (enabled) or cancels the daily look, at [lookMinute] for the owner's quiet hours.
     * [replace] starts it again from that time (the setting or the quiet hours changed).
     */
    fun schedule(
        context: Context,
        enabled: Boolean,
        replace: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
        quiet: QuietHours = NotificationSettings.forDevice(context).quietHours(),
    ) {
        val work = WorkManager.getInstance(context.applicationContext)
        if (!enabled) {
            work.cancelUniqueWork(WORK_NAME)
            return
        }
        val minute = lookMinute(quiet)
        val settings = NotificationSettings.forDevice(context)
        val request = PeriodicWorkRequestBuilder<BalanceCheckWorker>(1, TimeUnit.DAYS)
            .setInitialDelay(DailyUpdateNotice.nextRunAtMs(nowMs, minute) - nowMs, TimeUnit.MILLISECONDS)
            .build()
        val restart = restarts(replace, settings.balanceLookMinute(), minute)
        work.enqueueUniquePeriodicWork(WORK_NAME, if (restart) ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE else ExistingPeriodicWorkPolicy.KEEP, request)
        settings.setBalanceLookMinute(minute)
    }

    /**
     * Whether the look scheduled before must be replaced: asked to, or it is at another minute
     * than the quiet hours now call for (a look scheduled at 11:00 before quiet hours could move
     * it, kept by every app start, would ask nothing ever). [stored] null is a look from before the
     * minute was kept: it is at [AT]. Pure, for the tests.
     */
    fun restarts(replace: Boolean, stored: Int?, minute: Int): Boolean = replace || (stored ?: (AT.hour * 60 + AT.minute)) != minute

    /**
     * Which of [due] to ask about at [nowMs]: those not asked about in the last [ASK_EVERY_DAYS]
     * days (Nairobi dates, so a week later at any hour counts). Nothing in quiet hours. Pure, for
     * the tests.
     */
    fun toAsk(due: List<BalanceQuestion>, askedAt: (Provider) -> Long?, nowMs: Long, quiet: QuietHours): List<BalanceQuestion> {
        if (quiet.contains(nowMs)) return emptyList()
        return due.filter { q -> askedAt(q.account)?.let { it > nowMs || daysBetween(it, nowMs) >= ASK_EVERY_DAYS } ?: true }
    }

    private fun daysBetween(a: Long, b: Long): Long =
        java.time.temporal.ChronoUnit.DAYS.between(Instant.ofEpochMilli(a).atZone(NAIROBI).toLocalDate(), Instant.ofEpochMilli(b).atZone(NAIROBI).toLocalDate())

    /**
     * One look: asks about every account due, and records when. Returns how many were asked. A
     * failure asks nothing and never throws: the periodic look comes again tomorrow.
     */
    suspend fun run(context: Context, nowMs: Long = System.currentTimeMillis(), source: BalanceCheckSource = BalanceCheckSource.DEFAULT): Int = try {
        val graph = (context.applicationContext as GraphOwner).graph
        val settings = graph.notificationSettings
        if (settings == null || !settings.balanceCheckEnabled() || !permitted(context.applicationContext)) {
            0
        } else {
            val ledger = graph.categories.currentLedger()
            val anchors = graph.repository.balanceAnchors().first()
            val records = graph.repository.balanceChecks().first()
            val ask = toAsk(source.due(ledger, anchors, records, nowMs), { settings.balanceAskedAt(it.name) }, nowMs, settings.quietHours())
            ask.forEach { q ->
                post(context, q)
                settings.setBalanceAskedAt(q.account.name, nowMs)
            }
            ask.size
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        0
    }

    /**
     * "Right": stores [amount] as the owner's confirmed balance for [account] (the same path as the
     * card's Right, which also marks the check answered for today, so the card goes too) when the app
     * still holds that figure now. When it has moved since (a payment came in between), the question is asked
     * again, silently, with the new figure. Returns true when stored.
     */
    suspend fun right(context: Context, account: Provider, amount: Money, nowMs: Long = System.currentTimeMillis(), source: BalanceCheckSource = BalanceCheckSource.DEFAULT): Boolean {
        val graph = (context.applicationContext as GraphOwner).graph
        if (account !in BALANCE_ACCOUNTS) return false
        val ledger = graph.categories.currentLedger()
        val now = source.current(ledger, graph.repository.balanceAnchors().first(), account, nowMs)
        val manager = NotificationManagerCompat.from(context.applicationContext)
        if (now == amount) {
            graph.repository.confirmBalance(account, amount)
            manager.cancel(notificationId(account))
            return true
        }
        if (now != null && now.minorUnits >= 0) post(context, BalanceQuestion(account, now), silent = true) else manager.cancel(notificationId(account))
        return false
    }

    /** Takes the question about [account] away, if it is on show. */
    fun cancel(context: Context, account: Provider) = NotificationManagerCompat.from(context.applicationContext).cancel(notificationId(account))

    /**
     * With the app lock just turned on, a question on show loses its figure and its Right button:
     * posted again as the public line alone (a tap still opens the balance, behind the lock).
     */
    fun redactShown(context: Context, redact: Boolean = NotificationPrivacy.redact(context)) {
        if (!redact) return
        val app = context.applicationContext
        val system = app.getSystemService(android.app.NotificationManager::class.java) ?: return
        for (account in BALANCE_ACCOUNTS) {
            if (system.activeNotifications.none { it.id == notificationId(account) && it.tag == null }) continue
            post(app, BalanceQuestion(account, Money(0)), redact = true, silent = true)
        }
    }

    fun post(context: Context, q: BalanceQuestion, redact: Boolean = NotificationPrivacy.redact(context), silent: Boolean = false) {
        val app = context.applicationContext
        if (!permitted(app)) return
        AndroidPromptPoster.ensureChannels(app)
        val id = notificationId(q.account)
        val open = PendingIntent.getActivity(
            app, id,
            Intent(app, MainActivity::class.java).setAction(AndroidPromptPoster.ACTION_BALANCE)
                .putExtra(AndroidPromptPoster.EXTRA_ACCOUNT, q.account.name)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val publicTitle = app.getString(R.string.notify_balance_public)
        val public = NotificationCompat.Builder(app, AndroidPromptPoster.CHANNEL_BALANCE)
            .setSmallIcon(AndroidPromptPoster.SMALL_ICON)
            .setContentTitle(publicTitle)
            .setLocalOnly(true)
            .build()
        val builder = NotificationCompat.Builder(app, AndroidPromptPoster.CHANNEL_BALANCE)
            .setSmallIcon(AndroidPromptPoster.SMALL_ICON)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setPublicVersion(public)
            .setLocalOnly(true)
            .setAutoCancel(true)
            .setSilent(silent)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(open)
        if (redact) {
            builder.setContentTitle(publicTitle)
        } else {
            val name = app.getString(if (q.account == Provider.ABSA) R.string.account_absa else R.string.account_airtel_money)
            builder.setContentTitle(app.getString(R.string.notify_balance_title, name, NotificationText.amount(q.amount)))
                .setContentText(app.getString(R.string.notify_balance_text))
            val right = Intent(app, PromptActionReceiver::class.java)
                .setAction(PromptActionReceiver.ACTION_BALANCE_RIGHT)
                .putExtra(PromptActionReceiver.EXTRA_ACCOUNT, q.account.name)
                .putExtra(PromptActionReceiver.EXTRA_AMOUNT_MINOR, q.amount.minorUnits)
                .putExtra(PromptActionReceiver.EXTRA_CURRENCY, q.amount.currency)
            builder.addAction(0, app.getString(R.string.notify_balance_right), PendingIntent.getBroadcast(app, id, right, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            builder.addAction(0, app.getString(R.string.notify_balance_not_quite), open)
        }
        NotificationManagerCompat.from(app).notify(id, builder.build())
    }

    private fun permitted(app: Context): Boolean = (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
        NotificationManagerCompat.from(app).areNotificationsEnabled()
}

class BalanceCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        BalanceCheckNotice.run(applicationContext)
        return Result.success()
    }
}
