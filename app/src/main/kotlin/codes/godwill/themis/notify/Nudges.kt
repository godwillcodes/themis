package codes.godwill.themis.notify

import codes.godwill.themis.core.NAIROBI
import java.time.Instant
import java.time.LocalTime

/**
 * How firmly Themis chases a payment that has no label yet. The owner picks one in Settings;
 * Firm is the default. Quiet hours hold every one of them: nothing alerts in those hours.
 */
enum class NudgeLevel(
    /** After the first prompt, when each reminder comes, counted from when the prompt was posted. */
    val reminderAfterMs: List<Long>,
    /** Whether a new prompt pops up with sound (heads-up). Gentle prompts arrive silently in the shade. */
    val alerts: Boolean,
    /** Whether a round-up of everything still unlabelled stays in the shade until it is all labelled. */
    val standingRoundUp: Boolean,
) {
    /** One quiet prompt per payment, no reminders, and the evening round-up. */
    GENTLE(emptyList(), alerts = false, standingRoundUp = false),

    /** A prompt that pops up, a reminder after 30 minutes and after 3 hours, and the evening round-up. */
    FIRM(listOf(30 * MINUTE, 3 * HOUR), alerts = true, standingRoundUp = false),

    /** As Firm with a third reminder after 6 hours, and a round-up that stays until everything is labelled. */
    RELENTLESS(listOf(30 * MINUTE, 3 * HOUR, 6 * HOUR), alerts = true, standingRoundUp = true),
    ;

    companion object {
        val DEFAULT = FIRM
    }
}

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE

/**
 * The reminder rules, pure so they can be tested without Android. A prompt's reminders are
 * counted, so each one comes once; a reminder re-alerts the same notification (same id), so a
 * payment never has two notifications.
 */
object Reminders {
    /**
     * A reminder that fell due more than this long ago is skipped, not sent late: one due at
     * 23:00, inside quiet hours, is not sent at 07:00 the next morning. The evening round-up
     * catches what is left.
     */
    const val STALE_MS = 2 * HOUR

    /** When the evening round-up comes, Nairobi time. Before the 20:30 daily update, so the two never arrive together. */
    val ROUND_UP_AT: LocalTime = LocalTime.of(19, 0)

    /** What to do for one prompt now: remind or not, how many reminders it has had after, and when to look again. */
    data class Step(val remindNow: Boolean, val sentAfter: Int, val nextAtMs: Long?)

    /**
     * The step for a prompt posted at [postedAtMs] that has had [sent] reminders, at [nowMs].
     * In quiet hours nothing is sent and nothing is counted: the next look is when they end.
     */
    fun step(level: NudgeLevel, postedAtMs: Long, sent: Int, nowMs: Long, quiet: QuietHours): Step {
        val offsets = level.reminderAfterMs
        if (sent >= offsets.size) return Step(false, sent, null)
        if (quiet.contains(nowMs)) return Step(false, sent, quiet.endAfter(nowMs))
        val due = offsets.indices.filter { it >= sent && postedAtMs + offsets[it] <= nowMs }.maxOrNull()
            ?: return Step(false, sent, postedAtMs + offsets[sent])
        val after = due + 1
        val next = if (after < offsets.size) postedAtMs + offsets[after] else null
        val fresh = nowMs - (postedAtMs + offsets[due]) <= STALE_MS
        return Step(fresh, after, next)
    }

    /** Comes this long before quiet hours when they cover [ROUND_UP_AT]. */
    private const val BEFORE_QUIET_MINUTES = 30

    /**
     * When the round-up comes with these quiet hours: [ROUND_UP_AT], or, when quiet hours cover it
     * (an owner who goes quiet at 18:00), half an hour before they begin, so it is never lost.
     */
    fun roundUpTime(quiet: QuietHours): LocalTime {
        val at = ROUND_UP_AT.hour * 60 + ROUND_UP_AT.minute
        if (!quiet.covers(at)) return ROUND_UP_AT
        val before = Math.floorMod(quiet.startMinute - BEFORE_QUIET_MINUTES, QuietHours.DAY)
        return LocalTime.of(before / 60, before % 60)
    }

    /** True when the evening round-up is due at [nowMs]: past [roundUpTime] today, not yet sent today, and outside quiet hours. */
    fun roundUpDue(nowMs: Long, lastDay: Long?, quiet: QuietHours): Boolean {
        val now = Instant.ofEpochMilli(nowMs).atZone(NAIROBI)
        return !now.toLocalTime().isBefore(roundUpTime(quiet)) && now.toLocalDate().toEpochDay() != lastDay && !quiet.contains(nowMs)
    }

    /** The next moment the round-up could be due: today at [roundUpTime] if that is ahead and today's has not been sent, else tomorrow's. */
    fun nextRoundUpAt(nowMs: Long, lastDay: Long?, quiet: QuietHours = QuietHours()): Long {
        val now = Instant.ofEpochMilli(nowMs).atZone(NAIROBI)
        val today = now.toLocalDate()
        val time = roundUpTime(quiet)
        val todayAt = today.atTime(time).atZone(NAIROBI)
        val at = if (todayAt.isAfter(now) && today.toEpochDay() != lastDay) todayAt else today.plusDays(1).atTime(time).atZone(NAIROBI)
        return at.toInstant().toEpochMilli()
    }

    /** The Nairobi date of [ms], as an epoch day. */
    fun dayOf(ms: Long): Long = Instant.ofEpochMilli(ms).atZone(NAIROBI).toLocalDate().toEpochDay()
}
