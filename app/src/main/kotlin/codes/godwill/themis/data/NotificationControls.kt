package codes.godwill.themis.data

import codes.godwill.themis.notify.QuietHours
import kotlinx.coroutines.flow.Flow

/** The notification settings the screens show and change. */
interface NotificationControls {
    /** Default on, 22:00 to 07:00 Nairobi time. Prompts are held in these hours and posted after. */
    val quietHours: Flow<QuietHours>

    fun setQuietHours(value: QuietHours)

    /** The weekly summary notification. Off until the owner turns it on. */
    val weeklySummary: Flow<Boolean>

    /** Saves the setting and schedules or cancels the weekly work. */
    fun setWeeklySummary(enabled: Boolean)

    /** True when a prompt would be shown now (permission granted, notifications on). False: prompts go to the unlabelled list. */
    fun canPost(): Boolean
}
