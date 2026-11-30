package codes.godwill.themis.ui.format

import codes.godwill.themis.ui.format.TimeFormat.Ago
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class TimeFormatTest {
    private fun at(d: Int, h: Int, m: Int) =
        LocalDateTime.of(2026, 11, d, h, m).atZone(ZoneId.of("Africa/Nairobi")).toInstant().toEpochMilli()

    @Test fun `ago counts in minutes, then hours today, then yesterday, then the day`() {
        val now = at(29, 18, 0)
        assertEquals(Ago.JustNow, TimeFormat.ago(now - 30_000, now))
        assertEquals(Ago.Minutes(5), TimeFormat.ago(at(29, 17, 55), now))
        assertEquals(Ago.Hours(3), TimeFormat.ago(at(29, 14, 30), now))
        assertEquals(Ago.Yesterday("23:10"), TimeFormat.ago(at(28, 23, 10), now))
        assertEquals(Ago.On("Tue 24 Nov", "08:05"), TimeFormat.ago(at(24, 8, 5), now))
        // A clock that moved back reads as just now, never as the future.
        assertEquals(Ago.JustNow, TimeFormat.ago(now + 60_000, now))
    }

    @Test fun `day and time names the day, with the year only when it is not this one`() {
        assertEquals("Tue 24 Nov, 08:05", TimeFormat.dayTime(at(24, 8, 5), LocalDate.of(2026, 11, 29)))
        assertEquals("Tue 24 Nov 2026, 08:05", TimeFormat.dayTime(at(24, 8, 5), LocalDate.of(2027, 1, 2)))
    }
}
