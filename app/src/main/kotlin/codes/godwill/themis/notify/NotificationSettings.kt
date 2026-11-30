package codes.godwill.themis.notify

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import java.time.DayOfWeek

/**
 * The owner's notification settings: quiet hours (on, 22:00 to 07:00 Nairobi time, by default)
 * and the weekly summary (off until turned on). Kept in the app's private preferences, which are
 * excluded from backup like the database. Holds no money and no names.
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

        fun forDevice(context: Context) = NotificationSettings(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE))
    }
}
