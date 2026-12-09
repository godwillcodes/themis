package codes.godwill.themis.notify

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import java.time.DayOfWeek

/**
 * The owner's notification settings: quiet hours (on, 22:00 to 07:00 Nairobi time, by default),
 * how firmly payments are chased ([NudgeLevel], Firm by default), the daily spending update (on,
 * 20:30, by default), the weekly balance check (on) and the weekly summary (off until turned on).
 * Also the small record the reminders keep: which reminder each prompt has had, the day of the
 * last evening round-up, the prompts answered "not a ride" and when each balance was last asked
 * about. Kept in the app's private preferences, which are excluded from backup like the database.
 * Holds no money and no names: notification ids, times and account names only.
 */
class NotificationSettings(private val prefs: SharedPreferences) {

    fun quietHours(): QuietHours = QuietHours(
        enabled = prefs.getBoolean(KEY_QUIET_ON, true),
        startMinute = prefs.getInt(KEY_QUIET_START, QuietHours.DEFAULT_START).coerceIn(0, QuietHours.DAY - 1),
        endMinute = prefs.getInt(KEY_QUIET_END, QuietHours.DEFAULT_END).coerceIn(0, QuietHours.DAY - 1),
    )

    fun setQuietHours(value: QuietHours) {
        prefs.edit().putBoolean(KEY_QUIET_ON, value.enabled).putInt(KEY_QUIET_START, value.startMinute)
            .putInt(KEY_QUIET_END, value.endMinute).apply()
    }

    val quietHoursFlow: Flow<QuietHours> get() = watch { quietHours() }

    fun weeklySummaryEnabled(): Boolean = prefs.getBoolean(KEY_WEEKLY, false)

    /** Saves the setting only. [codes.godwill.themis.notify.WeeklySummary.schedule] schedules or cancels the work. */
    fun setWeeklySummaryEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WEEKLY, enabled).apply()
    }

    val weeklySummaryFlow: Flow<Boolean> get() = watch { weeklySummaryEnabled() }

    /** The day the weekly summary comes, at 18:00 Nairobi time. Sunday until the owner picks another. */
    fun weeklySummaryDay(): DayOfWeek =
        prefs.getInt(KEY_WEEKLY_DAY, DayOfWeek.SUNDAY.value).let { v -> DayOfWeek.entries.firstOrNull { it.value == v } ?: DayOfWeek.SUNDAY }

    /** Saves the day only; scheduling it again is [codes.godwill.themis.notify.WeeklySummary.schedule] with replace. */
    fun setWeeklySummaryDay(day: DayOfWeek) {
        prefs.edit().putInt(KEY_WEEKLY_DAY, day.value).apply()
    }

    /** How firmly unlabelled payments are chased. Firm until the owner picks another. */
    fun nudgeLevel(): NudgeLevel = NudgeLevel.entries.firstOrNull { it.name == prefs.getString(KEY_NUDGE, null) } ?: NudgeLevel.DEFAULT

    fun setNudgeLevel(level: NudgeLevel) {
        prefs.edit().putString(KEY_NUDGE, level.name).apply()
    }

    val nudgeLevelFlow: Flow<NudgeLevel> get() = watch { nudgeLevel() }

    /** The daily spending update: on until the owner turns it off. */
    fun dailyUpdateEnabled(): Boolean = prefs.getBoolean(KEY_DAILY, true)

    /** Saves the setting only; [DailyUpdateNotice.schedule] schedules or cancels the work. */
    fun setDailyUpdateEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DAILY, enabled).apply()
    }

    /** When the daily update comes, in minutes after midnight, Nairobi time. 20:30 until the owner picks another. */
    fun dailyUpdateMinute(): Int = prefs.getInt(KEY_DAILY_MINUTE, DailyUpdateNotice.DEFAULT_MINUTE).coerceIn(0, QuietHours.DAY - 1)

    fun setDailyUpdateMinute(minute: Int) {
        prefs.edit().putInt(KEY_DAILY_MINUTE, minute.coerceIn(0, QuietHours.DAY - 1)).apply()
    }

    val dailyUpdateFlow: Flow<Pair<Boolean, Int>> get() = watch { dailyUpdateEnabled() to dailyUpdateMinute() }

    /** "Is your Absa balance about KSh X?", at most weekly per account ([BalanceCheckNotice.ASK_EVERY_DAYS]). On until the owner turns it off. */
    fun balanceCheckEnabled(): Boolean = prefs.getBoolean(KEY_BALANCE_CHECK, true)

    fun setBalanceCheckEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BALANCE_CHECK, enabled).apply()
    }

    val balanceCheckFlow: Flow<Boolean> get() = watch { balanceCheckEnabled() }

    /** The minute of the day the balance look was last scheduled for; null before it was first kept. */
    fun balanceLookMinute(): Int? = prefs.getInt(KEY_BALANCE_LOOK, -1).takeIf { it in 0 until QuietHours.DAY }

    fun setBalanceLookMinute(minute: Int) {
        prefs.edit().putInt(KEY_BALANCE_LOOK, minute).apply()
    }

    // ---- The reminders' own record ----------------------------------------------------------------

    /** How many reminders the prompt [notificationId] has had. */
    fun remindersSent(notificationId: Int): Int = prefs.getInt(KEY_REMINDED + notificationId, 0)

    fun setRemindersSent(notificationId: Int, count: Int) {
        prefs.edit().putInt(KEY_REMINDED + notificationId, count).apply()
    }

    /** Forgets every prompt's record except [keep]'s: answered prompts need none. */
    fun forgetRemindersExcept(keep: Collection<Int>) {
        val keepKeys = keep.map { KEY_REMINDED + it }.toSet() + keep.map { KEY_NOT_RIDE + it }
        val stale = prefs.all.keys.filter { (it.startsWith(KEY_REMINDED) || it.startsWith(KEY_NOT_RIDE)) && it !in keepKeys }
        if (stale.isNotEmpty()) prefs.edit().apply { stale.forEach(::remove) }.apply()
    }

    /** The Nairobi date (epoch day) of the last evening round-up; null before the first. */
    fun lastRoundUpDay(): Long? = prefs.getLong(KEY_ROUNDUP_DAY, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }

    fun setLastRoundUpDay(epochDay: Long) {
        prefs.edit().putLong(KEY_ROUNDUP_DAY, epochDay).apply()
    }

    /** True once the owner said the payment behind prompt [notificationId] was not a ride: it is asked about normally from then on. */
    fun notRide(notificationId: Int): Boolean = prefs.getBoolean(KEY_NOT_RIDE + notificationId, false)

    fun markNotRide(notificationId: Int) {
        prefs.edit().putBoolean(KEY_NOT_RIDE + notificationId, true).apply()
    }

    /** The entries (opaque keys) whose ride question the owner answered "No", from a notification. */
    fun notRideKeys(): Set<String> = prefs.getStringSet(KEY_NOT_RIDE_KEYS, null).orEmpty().toSet()

    fun markNotRideKey(key: String) {
        prefs.edit().putStringSet(KEY_NOT_RIDE_KEYS, notRideKeys() + key).apply()
    }

    val notRideKeysFlow: Flow<Set<String>> get() = watch { notRideKeys() }

    /** When the balance of [account] (a provider's name) was last asked about; null if never. */
    fun balanceAskedAt(account: String): Long? = prefs.getLong(KEY_BALANCE_ASKED + account, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }

    fun setBalanceAskedAt(account: String, atMs: Long) {
        prefs.edit().putLong(KEY_BALANCE_ASKED + account, atMs).apply()
    }

    /** True once the app has explained and asked for the notification permission. */
    fun notificationPermissionAsked(): Boolean = prefs.getBoolean(KEY_PERMISSION_ASKED, false)

    fun markNotificationPermissionAsked() {
        prefs.edit().putBoolean(KEY_PERMISSION_ASKED, true).apply()
    }

    private fun <T> watch(read: () -> T): Flow<T> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(read()) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(read())
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    companion object {
        const val PREFS = "themis_notifications"
        private const val KEY_QUIET_ON = "quiet_on"
        private const val KEY_QUIET_START = "quiet_start_minute"
        private const val KEY_QUIET_END = "quiet_end_minute"
        private const val KEY_WEEKLY = "weekly_summary"
        private const val KEY_WEEKLY_DAY = "weekly_summary_day"
        private const val KEY_PERMISSION_ASKED = "notification_permission_asked"
        private const val KEY_NUDGE = "nudge_level"
        private const val KEY_DAILY = "daily_update"
        private const val KEY_DAILY_MINUTE = "daily_update_minute"
        private const val KEY_BALANCE_CHECK = "balance_check"
        private const val KEY_REMINDED = "reminded."
        private const val KEY_NOT_RIDE = "not_ride."
        private const val KEY_NOT_RIDE_KEYS = "not_ride_keys"
        private const val KEY_ROUNDUP_DAY = "roundup_day"
        private const val KEY_BALANCE_ASKED = "balance_asked."
        private const val KEY_BALANCE_LOOK = "balance_look_minute"

        fun forDevice(context: Context) = NotificationSettings(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE))
    }
}
