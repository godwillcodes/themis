package codes.godwill.themis.core.daily

import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.totalsBetween
import java.time.Instant
import java.time.LocalDate

/**
 * "A usual day", one rule for the daily spending update and the daily coach, so the notification
 * and the coach's reading never give two different usual days.
 *
 * The median of the daily money out (the engine's own figure: spending plus pending card holds, so a
 * move between the owner's own accounts, a refund or a loan movement is never in it) over the last
 * [DAYS] whole days before [today], days with nothing spent included. Only whole days the ledger
 * covers count (from the day after its first entry: the first day is usually only partly covered);
 * with fewer than [MIN_DAYS] of them there is no usual day. For an even count, the lower half of the
 * two middle values' sum, so never a fraction of a cent. Pure.
 */
data class UsualDay(
    val amount: Money,
    /** The entries of the days counted, so the figure can open them. */
    val keys: List<TransactionKey>,
    /** How many days it is the median of. */
    val days: Int,
) {
    override fun toString(): String = "UsualDay($days days, hidden)"

    companion object {
        const val DAYS = 28
        const val MIN_DAYS = 7

        fun of(ledger: Ledger, today: LocalDate, currency: String = DailyUpdate.CURRENCY): UsualDay? {
            val first = ledger.entries.minOfOrNull { it.occurredAtMs }?.let { first ->
                val day = Instant.ofEpochMilli(first).atZone(NAIROBI).toLocalDate()
                if (first == start(day)) day else day.plusDays(1)
            } ?: return null
            val days = (1..DAYS).map { today.minusDays(it.toLong()) }.filter { !it.isBefore(first) }
            if (days.size < MIN_DAYS) return null
            val figures = days.map { d -> totalsBetween(ledger, start(d), start(d.plusDays(1)))[currency]?.moneyOut }
            val amounts = figures.map { it?.total?.minorUnits ?: 0L }
            return UsualDay(median(amounts, currency), figures.flatMap { f -> f?.lines.orEmpty().map { it.key } }.distinct(), days.size)
        }

        private fun start(day: LocalDate): Long = day.atStartOfDay(NAIROBI).toInstant().toEpochMilli()
    }
}
