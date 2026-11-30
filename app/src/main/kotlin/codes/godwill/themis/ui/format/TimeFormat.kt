package codes.godwill.themis.ui.format

import codes.godwill.themis.core.NAIROBI
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Times and dates, always in Nairobi time (the time every alert is printed in), whatever zone
 * the phone is set to. English formats to match the app's copy. 24-hour clock, as Kenyan bank
 * alerts print it.
 */
object TimeFormat {
    private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)
    private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)
    private val DAY_YEAR = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.UK)
    private val FULL = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH:mm", Locale.UK)
    private val MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.UK)

    fun date(epochMs: Long): LocalDate = Instant.ofEpochMilli(epochMs).atZone(NAIROBI).toLocalDate()

    /** "14:05" */
    fun time(epochMs: Long): String = TIME.format(Instant.ofEpochMilli(epochMs).atZone(NAIROBI))

    /** "Mon 24 Nov", with the year only when it is not the current one. */
    fun day(date: LocalDate, today: LocalDate): String =
        if (date.year == today.year) DAY.format(date) else DAY_YEAR.format(date)

    /** "Monday 24 November 2026, 14:05" */
    fun full(epochMs: Long): String = FULL.format(Instant.ofEpochMilli(epochMs).atZone(NAIROBI))

    /** "November 2026" */
    fun month(month: YearMonth): String = MONTH.format(month)

    /** "Mon 24 Nov, 14:05", with the year only when it is not the current one. */
    fun dayTime(epochMs: Long, today: LocalDate): String = "${day(date(epochMs), today)}, ${time(epochMs)}"

    /** How long ago something happened, in the steps the app says it in. Nairobi days. */
    sealed interface Ago {
        data object JustNow : Ago
        data class Minutes(val n: Int) : Ago
        data class Hours(val n: Int) : Ago
        data class Yesterday(val time: String) : Ago
        data class On(val day: String, val time: String) : Ago
    }

    fun ago(thenMs: Long, nowMs: Long): Ago {
        val elapsed = (nowMs - thenMs).coerceAtLeast(0L)
        val minutes = elapsed / 60_000L
        val thenDay = date(thenMs)
        val today = date(nowMs)
        return when {
            minutes < 1 -> Ago.JustNow
            minutes < 60 -> Ago.Minutes(minutes.toInt())
            thenDay == today -> Ago.Hours((minutes / 60).toInt())
            thenDay == today.minusDays(1) -> Ago.Yesterday(time(thenMs))
            else -> Ago.On(day(thenDay, today), time(thenMs))
        }
    }
}
