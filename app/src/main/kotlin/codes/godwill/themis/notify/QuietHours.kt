package codes.godwill.themis.notify

import codes.godwill.themis.core.NAIROBI
import java.time.Instant
import java.time.LocalTime

/**
 * The hours in which prompts are held, in Nairobi time, as minutes after midnight. [startMinute]
 * is when holding begins and [endMinute] when it ends; a window that crosses midnight (22:00 to
 * 07:00, the default) is the usual case. Equal start and end, or [enabled] false, holds nothing.
 */
data class QuietHours(
    val enabled: Boolean = true,
    val startMinute: Int = DEFAULT_START,
    val endMinute: Int = DEFAULT_END,
) {
    init {
        require(startMinute in 0 until DAY && endMinute in 0 until DAY) { "Minutes after midnight." }
    }

    /** True when [ms] falls inside the quiet window. */
    fun contains(ms: Long): Boolean {
        if (!enabled || startMinute == endMinute) return false
        return covers(minuteOf(ms))
    }

    /** The first moment at or after [ms] that is outside the window; [ms] itself when it is outside. */
    fun endAfter(ms: Long): Long {
        if (!contains(ms)) return ms
        val zoned = Instant.ofEpochMilli(ms).atZone(NAIROBI)
        var end = zoned.toLocalDate().atTime(LocalTime.of(endMinute / 60, endMinute % 60)).atZone(NAIROBI)
        if (!end.isAfter(zoned)) end = end.plusDays(1)
        return end.toInstant().toEpochMilli()
    }

    /** True when the minute of the day [minute] falls inside the quiet window. */
    fun covers(minute: Int): Boolean {
        if (!enabled || startMinute == endMinute) return false
        return if (startMinute < endMinute) minute in startMinute until endMinute else minute >= startMinute || minute < endMinute
    }

    private fun minuteOf(ms: Long): Int = Instant.ofEpochMilli(ms).atZone(NAIROBI).toLocalTime().let { it.hour * 60 + it.minute }

    companion object {
        const val DAY = 24 * 60
        const val DEFAULT_START = 22 * 60
        const val DEFAULT_END = 7 * 60
    }
}
