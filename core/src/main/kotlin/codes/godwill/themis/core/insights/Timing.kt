package codes.godwill.themis.core.insights

import codes.godwill.themis.core.engine.Figure
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Q3, when. Gross spending over the whole history by Nairobi day of week, hour of day and day of
 * the month; weekday (Monday to Friday) against weekend; and late night, from 22:00 up to 05:00.
 * [weekdayDays] and [weekendDays] are the calendar days of each kind in the history, so the app can
 * show spending per day of each kind like for like.
 *
 * A payment whose time came from the phone rather than the message ([approximateTimes]) has a
 * reliable day but not a reliable hour: it counts in the day of week, day of month and weekday or
 * weekend figures, and is left out of [byHour], [lateNight] and the share's base.
 */
data class Timing(
    val byDayOfWeek: Map<DayOfWeek, Figure>,
    /** Index 0 to 23 is the Nairobi hour the payment was made in. */
    val byHour: List<Figure>,
    val weekday: Figure,
    val weekend: Figure,
    val weekdayDays: Int,
    val weekendDays: Int,
    val lateNight: Figure,
    /** Derived: [lateNight] as parts per ten thousand of the spending whose time is exact. */
    val lateNightShareBp: Int,
    /** Index 0 is day 1 of the month. Always 31 figures. */
    val byDayOfMonth: List<Figure>,
    /** The days of the month (1 to 31) when most money left, biggest first, at most [TOP_DAYS]. */
    val topDaysOfMonth: List<Int>,
    /** Payments whose time came from the phone, not the message, so the hour may be off. */
    val approximateTimes: Int,
    val basis: Basis,
) : HasFigures {
    override fun figures(): List<Figure> =
        byDayOfWeek.values + byHour + listOf(weekday, weekend, lateNight) + byDayOfMonth

    override fun toString(): String = "Timing(hidden)"

    companion object {
        const val LATE_NIGHT_FROM_HOUR = 22
        const val LATE_NIGHT_UNTIL_HOUR = 5
        const val TOP_DAYS = 3

        fun isLateNight(hour: Int): Boolean = hour >= LATE_NIGHT_FROM_HOUR || hour < LATE_NIGHT_UNTIL_HOUR
        fun isWeekend(day: DayOfWeek): Boolean = day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY
    }
}

fun timing(ctx: InsightContext): Timing {
    val lines = ctx.spending
    val local = lines.map { InsightContext.local(it.atMs) }
    fun pick(p: (Int) -> Boolean) = ctx.figure(lines.filterIndexed { i, _ -> p(i) })
    val byDow = DayOfWeek.values().associateWith { d -> pick { local[it].dayOfWeek == d } }
    fun exact(i: Int) = !lines[i].entry.timeIsApproximate
    val byHour = (0 until 24).map { h -> pick { exact(it) && local[it].hour == h } }
    val byDom = (1..31).map { dom -> pick { local[it].dayOfMonth == dom } }
    val late = pick { exact(it) && Timing.isLateNight(local[it].hour) }
    val exactTotal = pick { exact(it) }
    var weekdayDays = 0
    var weekendDays = 0
    ctx.historyStart?.let { start ->
        var d: LocalDate = start
        while (!d.isAfter(ctx.asOfDate)) {
            if (Timing.isWeekend(d.dayOfWeek)) weekendDays++ else weekdayDays++
            d = d.plusDays(1)
        }
    }
    val top = byDom.withIndex().filter { it.value.lines.isNotEmpty() }
        .sortedWith(compareByDescending<IndexedValue<Figure>> { it.value.total.minorUnits }.thenBy { it.index })
        .take(Timing.TOP_DAYS).map { it.index + 1 }
    return Timing(
        byDayOfWeek = byDow,
        byHour = byHour,
        weekday = pick { !Timing.isWeekend(local[it].dayOfWeek) },
        weekend = pick { Timing.isWeekend(local[it].dayOfWeek) },
        weekdayDays = weekdayDays,
        weekendDays = weekendDays,
        lateNight = late,
        lateNightShareBp = bp(late.total.minorUnits, exactTotal.total.minorUnits),
        byDayOfMonth = byDom,
        topDaysOfMonth = top,
        approximateTimes = lines.count { it.entry.timeIsApproximate },
        basis = ctx.basisPattern(Comparison.OWN_HISTORY, lines.size),
    )
}
