package codes.godwill.themis.coach

import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.notify.QuietHours
import org.junit.Test
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The coach's notification keeps the owner's quiet hours, like every other notification. */
class CoachQuietHoursTest {
    private fun at(h: Int, m: Int = 0, d: Int = 9) = LocalDateTime.of(2026, 12, d, h, m).atZone(NAIROBI).toInstant().toEpochMilli()

    @Test
    fun `a reading inside quiet hours waits for their end, one outside goes now`() {
        val quiet = QuietHours(enabled = true, startMinute = 21 * 60, endMinute = 7 * 60)
        assertEquals(at(7, d = 10), CoachNotifier.heldUntil(at(21, 5), quiet), "the 21:00 evening reading inside 21:00-07:00 waits for the morning")
        assertNull(CoachNotifier.heldUntil(at(7, 30), quiet), "the 07:30 morning brief is outside the default quiet hours")
        assertNull(CoachNotifier.heldUntil(at(21, 5), quiet.copy(enabled = false)))
        assertNull(CoachNotifier.heldUntil(at(23), null), "no notification settings: nothing to keep")
    }

    @Test
    fun `the default quiet hours let both coach runs through`() {
        val defaults = QuietHours()
        assertNull(CoachNotifier.heldUntil(at(21), defaults))
        assertNull(CoachNotifier.heldUntil(at(7, 30), defaults))
    }
}
