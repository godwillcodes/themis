package codes.godwill.themis.data

import codes.godwill.themis.notify.NudgeLevel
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

    /** How firmly unlabelled payments are chased. Firm by default. */
    val nudgeLevel: Flow<NudgeLevel>

    fun setNudgeLevel(level: NudgeLevel)

    /** The daily spending update: on, and its time in minutes after midnight (20:30 by default). */
    val dailyUpdate: Flow<Pair<Boolean, Int>>

    /** Saves the setting and schedules or cancels the daily work. */
    fun setDailyUpdate(enabled: Boolean, minute: Int)

    /** The weekly balance check. On by default. */
    val balanceCheck: Flow<Boolean>

    /** Saves the setting and schedules or cancels the daily look. */
    fun setBalanceCheck(enabled: Boolean)

    /** Entries (opaque keys) whose ride question was answered "No". */
    val notRideKeys: Flow<Set<String>> get() = kotlinx.coroutines.flow.flowOf(emptySet())

    /** The owner just gave [account]'s balance: a balance question about it on show is answered. */
    fun balanceGiven(account: codes.godwill.themis.core.Provider) {}
}
