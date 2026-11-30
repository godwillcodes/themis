package codes.godwill.themis.core.insights

import codes.godwill.themis.core.insights.Fx.entry
import codes.godwill.themis.core.insights.Fx.kes
import codes.godwill.themis.core.insights.Fx.merchantId
import codes.godwill.themis.core.insights.Fx.ms
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

class HabitsTimingTest {

    @Test
    fun `habits - how often, typical, largest and the trend over halves of the history`() {
        val earlier = listOf(6, 10, 14, 18).mapIndexed { i, d -> entry("r${i + 1}", ms(2026, 1, d), 100, name = "RIDES CO") }
        val later = listOf(10, 14, 18, 22).mapIndexed { i, d -> entry("r${i + 5}", ms(2026, 2, d), 200, name = "RIDES CO") }
        val start = entry("s0", ms(2026, 1, 5, 8), 50, name = "EXAMPLE SHOP")
        val l = Fx.ledger(earlier + later + start)
        val h = habits(Fx.ctx(l, ms(2026, 3, 1), (earlier + later).associate { it.key.value.removePrefix("msg:") to "transport.ride_hailing" }))
        val rides = h.byDimension.getValue(Dimension.MERCHANT).first { it.group == merchantId("RIDES CO") }
        assertEquals(8, rides.count)
        assertEquals(8 / (48 / 7.0), rides.perWeek, 1e-9) // 8 rides from 6 January to 22 February, 48 days
        assertEquals(kes(100), rides.typical.total)
        assertEquals(kes(200), rides.largest.total)
        assertEquals(Fx.key("r8"), rides.largest.lines.single().key)
        assertEquals(kes(400), rides.earlierHalf.total)
        assertEquals(kes(800), rides.laterHalf.total)
        assertEquals(Trend.UP, rides.trend)
        assertEquals(Confidence.MEDIUM, rides.basis.confidence) // 56 days: between 28 and 84
        assertEquals(Trend.NOT_ENOUGH_DATA, h.byDimension.getValue(Dimension.MERCHANT).first { it.group == merchantId("EXAMPLE SHOP") }.trend)
        assertEquals(kes(1200), h.byDimension.getValue(Dimension.TOP_CATEGORY).single().all.total)
        Fx.assertTraces(h, l)
    }

    @Test
    fun `the trend rule needs three in each half and a quarter's move`() {
        assertEquals(Trend.NOT_ENOUGH_DATA, TrendRules.of(2, 100, 5, 900))
        assertEquals(Trend.FLAT, TrendRules.of(3, 100, 3, 125))
        assertEquals(Trend.UP, TrendRules.of(3, 100, 3, 126))
        assertEquals(Trend.FLAT, TrendRules.of(3, 100, 3, 80))
        assertEquals(Trend.DOWN, TrendRules.of(3, 100, 3, 79))
    }

    @Test
    fun `timing - Nairobi day and hour boundaries, late night and days of the month`() {
        val t1 = entry("t1", ms(2026, 3, 1, 0, 30), 100) // Sunday, 21:30 UTC on 28 February
        val t2 = entry("t2", ms(2026, 3, 2, 21, 59), 200)
        val t3 = entry("t3", ms(2026, 3, 2, 22, 0), 300)
        val t4 = entry("t4", ms(2026, 3, 3, 4, 59), 400)
        val t5 = entry("t5", ms(2026, 3, 3, 5, 0), 500)
        assertEquals(2, Instant.ofEpochMilli(t1.occurredAtMs).atOffset(ZoneOffset.UTC).monthValue)
        val l = Fx.ledger(listOf(t1, t2, t3, t4, t5))
        val c = Fx.ctx(l, ms(2026, 3, 3))
        val t = timing(c)
        assertEquals(kes(800), t.lateNight.total) // 00:30, 22:00 and 04:59; not 21:59 or 05:00
        assertEquals(kes(100), t.weekend.total)
        assertEquals(kes(1400), t.weekday.total)
        assertEquals(1, t.weekendDays)
        assertEquals(2, t.weekdayDays)
        assertEquals(kes(100), t.byDayOfWeek.getValue(DayOfWeek.SUNDAY).total)
        assertEquals(kes(500), t.byDayOfWeek.getValue(DayOfWeek.MONDAY).total)
        assertEquals(kes(100), t.byHour[0].total)
        assertEquals(kes(200), t.byHour[21].total)
        assertEquals(kes(300), t.byHour[22].total)
        assertEquals(kes(400), t.byHour[4].total)
        assertEquals(kes(500), t.byHour[5].total)
        assertEquals(listOf(3, 2, 1), t.topDaysOfMonth)
        assertEquals(31, t.byDayOfMonth.size)
        assertEquals(5333, t.lateNightShareBp) // 800 of 1500
        // The payment at half past midnight on the first belongs to March, not February.
        assertEquals(kes(1500), whereItGoes(c).total.total)
        Fx.assertTraces(t, l)
    }
}
