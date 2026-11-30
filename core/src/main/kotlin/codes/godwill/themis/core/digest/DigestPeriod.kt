package codes.godwill.themis.core.digest

import codes.godwill.themis.core.NAIROBI
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** What the AI sees: the owner's one setting for every digest and summary. */
enum class DigestScope(val id: String) {
    /** Every entry of the period and the one before, with names, notes, labels and exact amounts. The owner's choice. */
    FULL_DETAIL("full"),

    /** Totals, shares and changes only, rounded, with businesses and people as stand-ins: the phase 9 payload. */
    TOTALS_ONLY("totals"),
    ;

    companion object {
        val DEFAULT = FULL_DETAIL

        fun byId(id: String?): DigestScope = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

/** Which span a digest is about. */
enum class SummaryKind(val id: String) {
    /** This month from the 1st to now: the on-demand digest of phase 9. */
    MONTH_SO_FAR("month_so_far"),

    /** One whole Nairobi day. */
    DAY("day"),

    /** One whole week, Monday to Sunday. */
    WEEK("week"),

    /** One whole calendar month. */
    MONTH("month"),
    ;

    companion object {
        fun byId(id: String?): SummaryKind? = entries.firstOrNull { it.id == id }
    }
}

/**
 * A span of Nairobi calendar days, [from] to [to], both included, and the span it is compared
 * with. Pure: "today" is always passed in.
 */
data class DigestPeriod(val kind: SummaryKind, val from: LocalDate, val to: LocalDate) {
    init {
        require(!to.isBefore(from)) { "A period ends on or after the day it starts." }
    }

    /** The first millisecond of [from], Nairobi time. */
    val fromMs: Long get() = startMs(from)

    /** The first millisecond after [to], Nairobi time. */
    val untilMs: Long get() = startMs(to.plusDays(1))

    val days: Int get() = (ChronoUnit.DAYS.between(from, to) + 1).toInt()

    /**
     * The span this one is compared with: the day, week or month before; for a month so far, the
     * same days of the month before, cut at its end (the 31st is compared with the 30th of a
     * shorter month).
     */
    val comparison: DigestPeriod get() = when (kind) {
        SummaryKind.DAY -> DigestPeriod(kind, from.minusDays(1), to.minusDays(1))
        SummaryKind.WEEK -> DigestPeriod(kind, from.minusWeeks(1), to.minusWeeks(1))
        SummaryKind.MONTH -> from.minusMonths(1).let { DigestPeriod(kind, it, it.with(TemporalAdjusters.lastDayOfMonth())) }
        SummaryKind.MONTH_SO_FAR -> from.minusMonths(1).let { start ->
            val end = start.with(TemporalAdjusters.lastDayOfMonth())
            DigestPeriod(kind, start, minOf(start.plusDays((days - 1).toLong()), end))
        }
    }

    override fun toString(): String = "DigestPeriod($kind, $from..$to)"

    companion object {
        fun startMs(d: LocalDate): Long = d.atStartOfDay(NAIROBI).toInstant().toEpochMilli()

        /** The Nairobi date of an instant, whatever zone the phone is set to. */
        fun dateOf(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(NAIROBI).toLocalDate()

        /** The span of [kind] that a summary written on [today] covers. */
        fun of(kind: SummaryKind, today: LocalDate): DigestPeriod = when (kind) {
            SummaryKind.DAY -> today.minusDays(1).let { DigestPeriod(kind, it, it) }
            SummaryKind.WEEK -> {
                // The Monday to Sunday before the week [today] is in.
                val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(1)
                DigestPeriod(kind, monday, monday.plusDays(6))
            }
            SummaryKind.MONTH -> today.minusMonths(1).withDayOfMonth(1).let { DigestPeriod(kind, it, it.with(TemporalAdjusters.lastDayOfMonth())) }
            SummaryKind.MONTH_SO_FAR -> DigestPeriod(kind, today.withDayOfMonth(1), today)
        }

        /** The morning summaries due on [today], in this order: the day every morning, the week on a Monday, the month on the 1st. */
        fun due(today: LocalDate, daily: Boolean, weekly: Boolean, monthly: Boolean): List<SummaryKind> = buildList {
            if (daily) add(SummaryKind.DAY)
            if (weekly && today.dayOfWeek == DayOfWeek.MONDAY) add(SummaryKind.WEEK)
            if (monthly && today.dayOfMonth == 1) add(SummaryKind.MONTH)
        }
    }
}
