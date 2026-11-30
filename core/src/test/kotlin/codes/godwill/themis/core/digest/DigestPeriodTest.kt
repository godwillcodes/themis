package codes.godwill.themis.core.digest

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DigestPeriodTest {
    private fun d(y: Int, m: Int, day: Int) = LocalDate.of(y, m, day)

    @Test
    fun `a day summary covers yesterday and compares with the day before`() {
        val p = DigestPeriod.of(SummaryKind.DAY, d(2026, 12, 1))
        assertEquals(d(2026, 11, 30) to d(2026, 11, 30), p.from to p.to)
        assertEquals(d(2026, 11, 29), p.comparison.from)
        assertEquals(1, p.days)
        // New Year's morning covers New Year's Eve.
        assertEquals(d(2026, 12, 31), DigestPeriod.of(SummaryKind.DAY, d(2027, 1, 1)).from)
    }

    @Test
    fun `a week summary covers the Monday to Sunday before, whatever day it is written`() {
        for (today in listOf(d(2026, 11, 30), d(2026, 12, 2), d(2026, 12, 6))) {
            val p = DigestPeriod.of(SummaryKind.WEEK, today)
            assertEquals(d(2026, 11, 23), p.from, today.toString())
            assertEquals(d(2026, 11, 29), p.to, today.toString())
            assertEquals(d(2026, 11, 16) to d(2026, 11, 22), p.comparison.from to p.comparison.to)
        }
        // Across a year end.
        val p = DigestPeriod.of(SummaryKind.WEEK, d(2027, 1, 4))
        assertEquals(d(2026, 12, 28) to d(2027, 1, 3), p.from to p.to)
    }

    @Test
    fun `a month summary covers last calendar month and compares with the one before`() {
        val p = DigestPeriod.of(SummaryKind.MONTH, d(2027, 3, 1))
        assertEquals(d(2027, 2, 1) to d(2027, 2, 28), p.from to p.to)
        assertEquals(d(2027, 1, 1) to d(2027, 1, 31), p.comparison.from to p.comparison.to)
        assertEquals(d(2026, 12, 1) to d(2026, 12, 31), DigestPeriod.of(SummaryKind.MONTH, d(2027, 1, 1)).let { it.from to it.to })
        // Leap year.
        assertEquals(d(2028, 2, 29), DigestPeriod.of(SummaryKind.MONTH, d(2028, 3, 1)).to)
    }

    @Test
    fun `a month so far compares with the same days of last month, cut at its end`() {
        val p = DigestPeriod.of(SummaryKind.MONTH_SO_FAR, d(2026, 12, 31))
        assertEquals(d(2026, 12, 1) to d(2026, 12, 31), p.from to p.to)
        assertEquals(d(2026, 11, 1) to d(2026, 11, 30), p.comparison.from to p.comparison.to)
        assertEquals(d(2027, 1, 1) to d(2027, 1, 28), DigestPeriod.of(SummaryKind.MONTH_SO_FAR, d(2027, 2, 28)).comparison.let { it.from to it.to })
    }

    @Test
    fun `what is due each morning, Monday the 1st included`() {
        assertEquals(listOf(SummaryKind.DAY, SummaryKind.WEEK, SummaryKind.MONTH), DigestPeriod.due(d(2027, 3, 1), daily = true, weekly = true, monthly = true))
        assertEquals(listOf(SummaryKind.DAY), DigestPeriod.due(d(2027, 3, 2), daily = true, weekly = true, monthly = true))
        assertEquals(listOf(SummaryKind.WEEK), DigestPeriod.due(d(2027, 3, 8), daily = false, weekly = true, monthly = true))
        assertEquals(listOf(SummaryKind.MONTH), DigestPeriod.due(d(2027, 4, 1), daily = false, weekly = true, monthly = true))
        assertEquals(emptyList(), DigestPeriod.due(d(2027, 3, 1), daily = false, weekly = false, monthly = false))
    }

    @Test
    fun `bounds are Nairobi midnights whatever the phone's zone`() {
        val p = DigestPeriod.of(SummaryKind.DAY, d(2026, 12, 1))
        val nairobi = ZoneId.of("Africa/Nairobi")
        assertEquals(LocalDateTime.of(2026, 11, 30, 0, 0).atZone(nairobi).toInstant().toEpochMilli(), p.fromMs)
        assertEquals(LocalDateTime.of(2026, 12, 1, 0, 0).atZone(nairobi).toInstant().toEpochMilli(), p.untilMs)
        // 23:30 in London on 30 Nov is 02:30 on 1 Dec in Nairobi.
        val london = LocalDateTime.of(2026, 11, 30, 23, 30).atZone(ZoneId.of("Europe/London")).toInstant().toEpochMilli()
        assertEquals(d(2026, 12, 1), DigestPeriod.dateOf(london))
    }

    @Test
    fun `a period cannot end before it starts`() {
        assertFailsWith<IllegalArgumentException> { DigestPeriod(SummaryKind.DAY, d(2026, 12, 2), d(2026, 12, 1)) }
        assertEquals(DigestScope.FULL_DETAIL, DigestScope.byId(null))
        assertEquals(DigestScope.TOTALS_ONLY, DigestScope.byId("totals"))
    }
}
