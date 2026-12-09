package codes.godwill.themis.notify

import codes.godwill.themis.core.NAIROBI
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The reminder and round-up rules, without Android. */
class RemindersTest {
    private fun at(day: Int, h: Int, m: Int = 0) = LocalDateTime.of(2026, 2, day, h, m).atZone(NAIROBI).toInstant().toEpochMilli()
    private val minute = 60_000L
    private val hour = 60 * minute
    private val quiet = QuietHours()

    @Test
    fun `firm reminds after 30 minutes and 3 hours, once each, then stops`() {
        val posted = at(2, 10)
        val before = Reminders.step(NudgeLevel.FIRM, posted, 0, posted + 29 * minute, quiet)
        assertFalse(before.remindNow)
        assertEquals(posted + 30 * minute, before.nextAtMs)

        val first = Reminders.step(NudgeLevel.FIRM, posted, 0, posted + 30 * minute, quiet)
        assertTrue(first.remindNow)
        assertEquals(1, first.sentAfter)
        assertEquals(posted + 3 * hour, first.nextAtMs)

        val again = Reminders.step(NudgeLevel.FIRM, posted, 1, posted + 31 * minute, quiet)
        assertFalse(again.remindNow, "the 30-minute reminder comes once")

        val second = Reminders.step(NudgeLevel.FIRM, posted, 1, posted + 3 * hour, quiet)
        assertTrue(second.remindNow)
        assertEquals(2, second.sentAfter)
        assertNull(second.nextAtMs)

        val done = Reminders.step(NudgeLevel.FIRM, posted, 2, posted + 10 * hour, quiet)
        assertFalse(done.remindNow)
        assertNull(done.nextAtMs)
    }

    @Test
    fun `a late look sends only the latest reminder due, never a burst`() {
        val posted = at(2, 10)
        val late = Reminders.step(NudgeLevel.FIRM, posted, 0, posted + 3 * hour + 5 * minute, quiet)
        assertTrue(late.remindNow)
        assertEquals(2, late.sentAfter, "the 30-minute one is passed over: one reminder, not two")
    }

    @Test
    fun `gentle never reminds and relentless reminds three times`() {
        val posted = at(2, 10)
        assertEquals(Reminders.Step(false, 0, null), Reminders.step(NudgeLevel.GENTLE, posted, 0, posted + 5 * hour, quiet))
        val sent = listOf(30 * minute, 3 * hour, 6 * hour).count { Reminders.step(NudgeLevel.RELENTLESS, posted, NudgeLevel.RELENTLESS.reminderAfterMs.indexOf(it), posted + it, quiet).remindNow }
        assertEquals(3, sent)
        assertTrue(NudgeLevel.RELENTLESS.standingRoundUp)
        assertFalse(NudgeLevel.FIRM.standingRoundUp)
        assertFalse(NudgeLevel.GENTLE.alerts)
        assertEquals(NudgeLevel.FIRM, NudgeLevel.DEFAULT)
    }

    @Test
    fun `nothing is sent in quiet hours, and a reminder that fell in them is skipped in the morning`() {
        val posted = at(2, 21, 50)
        val night = Reminders.step(NudgeLevel.FIRM, posted, 0, at(2, 22, 20), quiet)
        assertFalse(night.remindNow)
        assertEquals(0, night.sentAfter, "nothing counted in quiet hours")
        assertEquals(at(3, 7), night.nextAtMs)

        val morning = Reminders.step(NudgeLevel.FIRM, posted, 0, at(3, 7), quiet)
        assertFalse(morning.remindNow, "due at 00:50, far too stale for 07:00")
        assertEquals(2, morning.sentAfter)
    }

    @Test
    fun `a reminder a little late is still sent`() {
        val posted = at(2, 10)
        assertTrue(Reminders.step(NudgeLevel.FIRM, posted, 0, posted + 30 * minute + Reminders.STALE_MS, quiet).remindNow)
        assertFalse(Reminders.step(NudgeLevel.FIRM, posted, 0, posted + 30 * minute + Reminders.STALE_MS + 1, QuietHours(enabled = false)).let { it.remindNow && it.sentAfter == 1 })
    }

    @Test
    fun `the round-up is due once a day from seven, outside quiet hours`() {
        assertFalse(Reminders.roundUpDue(at(2, 18, 59), null, quiet))
        assertTrue(Reminders.roundUpDue(at(2, 19), null, quiet))
        val today = Reminders.dayOf(at(2, 19))
        assertFalse(Reminders.roundUpDue(at(2, 20), today, quiet), "once a day")
        assertTrue(Reminders.roundUpDue(at(3, 19), today, quiet))
        assertFalse(Reminders.roundUpDue(at(2, 22, 30), null, quiet), "quiet hours")
        assertFalse(Reminders.roundUpDue(at(3, 6), null, quiet), "not before seven")
    }

    @Test
    fun `the next round-up is today at seven, or tomorrow once today's is sent or past`() {
        assertEquals(at(2, 19), Reminders.nextRoundUpAt(at(2, 10), null))
        assertEquals(at(3, 19), Reminders.nextRoundUpAt(at(2, 10), Reminders.dayOf(at(2, 10))))
        assertEquals(at(3, 19), Reminders.nextRoundUpAt(at(2, 19, 30), null))
    }

    @Test
    fun `quiet hours that cover seven bring the round-up to half an hour before them, so it still comes`() {
        val early = QuietHours(true, 18 * 60, 8 * 60)
        assertEquals(java.time.LocalTime.of(17, 30), Reminders.roundUpTime(early))
        assertEquals(Reminders.ROUND_UP_AT, Reminders.roundUpTime(QuietHours()))
        assertEquals(Reminders.ROUND_UP_AT, Reminders.roundUpTime(QuietHours(enabled = false, startMinute = 18 * 60, endMinute = 8 * 60)))
        assertTrue(Reminders.roundUpDue(at(2, 17, 30), null, early))
        assertFalse(Reminders.roundUpDue(at(2, 17, 29), null, early))
        assertEquals(at(2, 17, 30), Reminders.nextRoundUpAt(at(2, 10), null, early))
        // Some moment of the day reaches it: never lost.
        assertTrue((0 until 24 * 60).any { Reminders.roundUpDue(at(2, it / 60, it % 60), null, early) })
    }
}
