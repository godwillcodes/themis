package codes.godwill.themis.data

import android.content.Context
import codes.godwill.themis.core.SenderParser
import codes.godwill.themis.core.parsers.Parsers
import codes.godwill.themis.data.db.ThemisDatabase
import codes.godwill.themis.data.keys.MessageKeySecretStore
import codes.godwill.themis.data.keys.SecretSource
import codes.godwill.themis.data.settings.OwnIdentityStore
import codes.godwill.themis.ingest.Inbox
import codes.godwill.themis.ingest.Ingestor
import codes.godwill.themis.ingest.TelephonyInbox
import codes.godwill.themis.notify.AndroidPromptPoster
import codes.godwill.themis.core.Provider
import codes.godwill.themis.notify.BalanceCheckNotice
import codes.godwill.themis.notify.DailyUpdateNotice
import codes.godwill.themis.notify.NudgeLevel
import codes.godwill.themis.notify.NotificationSettings
import codes.godwill.themis.notify.PromptPoster
import codes.godwill.themis.notify.PromptScheduler
import codes.godwill.themis.notify.PromptService
import codes.godwill.themis.notify.QuietHours
import codes.godwill.themis.notify.WeeklySummary
import codes.godwill.themis.notify.WorkManagerPromptScheduler
import codes.godwill.themis.places.PlaceSettings
import codes.godwill.themis.places.PlaceStore
import kotlinx.coroutines.flow.Flow

/** The Application implements this, so workers and screens reach the one graph of the process. */
interface GraphOwner {
    val graph: AppGraph
}

/** What the prompts need from Android. Tests pass a recording scheduler and their own weekly switch. */
class NotifyParts(
    val poster: PromptPoster,
    val scheduler: PromptScheduler,
    val settings: NotificationSettings,
    /** Schedules (true) or cancels (false) the weekly summary work. */
    val scheduleWeekly: (Boolean) -> Unit,
    /** Schedules (on, at the minute) or cancels the daily spending update, starting again from the next time. */
    val scheduleDaily: (Boolean, Int) -> Unit = { _, _ -> },
    /** Schedules (true) or cancels (false) the balance check's daily look. */
    val scheduleBalanceCheck: (Boolean) -> Unit = {},
    /** Takes a balance question about the account away (the owner gave the balance in the app). */
    val cancelBalanceCheck: (Provider) -> Unit = {},
)

/**
 * The app's objects, made once per process. Tests build one with an in-memory database, a fake
 * inbox and a software key wrapper; the phone uses [forDevice]. Without [notify] no prompt is
 * ever raised (most tests), and [LedgerRepository.notifications] is null.
 */
class AppGraph(
    val database: ThemisDatabase,
    val inbox: Inbox,
    val secrets: SecretSource,
    val identityStore: OwnIdentityStore,
    parsers: List<SenderParser> = Parsers.all(),
    clock: () -> Long = System::currentTimeMillis,
    notify: NotifyParts? = null,
    /** The owner's "Note where I pay" switch; places write nothing while it is off. */
    placesEnabled: () -> Boolean = { true },
) {
    val categories = CategoryStore(database, clock)

    val notificationSettings: NotificationSettings? = notify?.settings

    /** The "what was this for?" pass; null without [notify]. */
    val prompts: PromptService? = notify?.let { PromptService(categories, it.poster, it.scheduler, it.settings, clock) }

    /** Where each payment happened (opt-in); linked to payments after every rebuild. */
    val places = PlaceStore(database, clock, placesEnabled)

    val ingestor = Ingestor(
        db = database,
        inbox = inbox,
        secrets = secrets,
        identity = { identityStore.current() },
        parsers = parsers,
        clock = clock,
        afterRebuild = {
            places.link(insideScan = true)
            prompts?.afterRebuild()
        },
    )

    val deepLinks = DeepLinks()

    /** What the screens use. */
    val repository = LedgerRepository(
        db = database,
        ingestor = ingestor,
        inbox = inbox,
        identityStore = identityStore,
        clock = clock,
        categories = categories,
        deepLinks = deepLinks,
        onLabelled = { keys -> prompts?.dismiss(keys) },
        notifications = notify?.let { parts -> Controls(parts, clock) },
        cancelNotifications = { ids -> prompts?.cancel(ids) },
        cancelAllPrompts = { prompts?.cancelAll() },
    )

    /** The AI chat's changes and their undo, over [repository]. */
    val chatEdits = ChatEdits(database, repository, clock)

    private class Controls(private val parts: NotifyParts, private val clock: () -> Long) : NotificationControls {
        override val quietHours: Flow<QuietHours> get() = parts.settings.quietHoursFlow

        /**
         * Saves the hours, then asks for a prompt check now (prompts held by the old hours are
         * posted, or new ones held, under the new) and moves the balance look out of them.
         */
        override fun setQuietHours(value: QuietHours) {
            parts.settings.setQuietHours(value)
            val now = clock()
            parts.scheduler.checkAt(now, now)
            if (parts.settings.balanceCheckEnabled()) parts.scheduleBalanceCheck(true)
        }
        override val weeklySummary: Flow<Boolean> get() = parts.settings.weeklySummaryFlow
        override fun setWeeklySummary(enabled: Boolean) {
            parts.settings.setWeeklySummaryEnabled(enabled)
            parts.scheduleWeekly(enabled)
        }
        override fun canPost(): Boolean = parts.poster.canPost()
        override val nudgeLevel: Flow<NudgeLevel> get() = parts.settings.nudgeLevelFlow
        override fun setNudgeLevel(level: NudgeLevel) = parts.settings.setNudgeLevel(level)
        override val dailyUpdate: Flow<Pair<Boolean, Int>> get() = parts.settings.dailyUpdateFlow
        override fun setDailyUpdate(enabled: Boolean, minute: Int) {
            parts.settings.setDailyUpdateEnabled(enabled)
            parts.settings.setDailyUpdateMinute(minute)
            parts.scheduleDaily(enabled, minute)
        }
        override val balanceCheck: Flow<Boolean> get() = parts.settings.balanceCheckFlow
        override fun setBalanceCheck(enabled: Boolean) {
            parts.settings.setBalanceCheckEnabled(enabled)
            parts.scheduleBalanceCheck(enabled)
        }
        override fun balanceGiven(account: Provider) = parts.cancelBalanceCheck(account)
        override val notRideKeys: Flow<Set<String>> get() = parts.settings.notRideKeysFlow
    }

    companion object {
        fun forDevice(context: Context): AppGraph {
            val app = context.applicationContext
            return AppGraph(
                database = ThemisDatabase.open(app),
                inbox = TelephonyInbox(app),
                secrets = MessageKeySecretStore.forDevice(app),
                identityStore = OwnIdentityStore.forDevice(app),
                notify = NotifyParts(
                    poster = AndroidPromptPoster(app),
                    scheduler = WorkManagerPromptScheduler(app),
                    settings = NotificationSettings.forDevice(app),
                    // The owner turned it on (or off): the schedule starts again from the next chosen day.
                    scheduleWeekly = { enabled -> WeeklySummary.schedule(app, enabled, replace = true) },
                    scheduleDaily = { enabled, minute -> DailyUpdateNotice.schedule(app, enabled, minute, replace = true) },
                    scheduleBalanceCheck = { enabled -> BalanceCheckNotice.schedule(app, enabled, replace = true) },
                    cancelBalanceCheck = { account -> BalanceCheckNotice.cancel(app, account) },
                ),
                placesEnabled = { PlaceSettings.forDevice(app).enabled.value },
            )
        }
    }
}
