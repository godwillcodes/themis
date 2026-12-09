package codes.godwill.themis.ui.format

import codes.godwill.themis.ui.model.UiMoney

/**
 * Short amounts for chart labels and axes: "KSh 850", "KSh 12.4K", "KSh 184K", "KSh 1.2M".
 * Integer arithmetic on whole shillings, rounded half up, so a label never claims a figure that
 * the exact amount (always one tap away, and in the table) does not round to. Locale-free, like
 * [MoneyFormat]. Only for labels next to a drawn mark: sentences and totals use [MoneyFormat].
 */
object CompactMoney {

    /** "KSh 12.4K", or without the prefix for an axis ("12.4K"). */
    fun format(money: UiMoney, prefix: Boolean = true): String {
        val number = number(money.minor)
        return if (prefix) {
            val sign = if (number.startsWith(MoneyFormat.MINUS)) MoneyFormat.MINUS else ""
            sign + MoneyFormat.currencyPrefix(money.currency) + MoneyFormat.NBSP + number.removePrefix(MoneyFormat.MINUS)
        } else {
            number
        }
    }

    /** The figure alone, from minor units: whole shillings below 1,000, then K, M and B. */
    fun number(minor: Long): String {
        val negative = minor < 0
        val magnitude = if (negative) 0UL - minor.toULong() else minor.toULong()
        // Whole shillings, rounded half up.
        val whole = (magnitude + 50UL) / 100UL
        val text = when {
            whole < 1_000UL -> whole.toString()
            else -> scaled(magnitude, UNITS.indexOfLast { whole >= it.first })
        }
        return if (negative && text != "0") MoneyFormat.MINUS + text else text
    }

    private val UNITS = listOf(1_000UL to "K", 1_000_000UL to "M", 1_000_000_000UL to "B")

    /**
     * [magnitude] minor units in unit [index]: one decimal under 100 of the unit ("12.4K"), none
     * from 100 ("184K"), a trailing ".0" dropped. Each is rounded half up once, straight from the
     * minor units, so a label never claims a figure the exact amount does not round to.
     */
    private tailrec fun scaled(magnitude: ULong, index: Int): String {
        val (unit, suffix) = UNITS[index]
        val minorPerUnit = unit * 100UL
        val tenths = (magnitude + minorPerUnit / 20UL) / (minorPerUnit / 10UL)
        if (tenths < 1_000UL) {
            return if (tenths % 10UL == 0UL) (tenths / 10UL).toString() + suffix else "${tenths / 10UL}.${tenths % 10UL}$suffix"
        }
        val units = (magnitude + minorPerUnit / 2UL) / minorPerUnit
        // 999,950 shillings is 1,000K: that is 1M.
        if (units >= 1_000UL && index < UNITS.size - 1) return scaled(magnitude, index + 1)
        return units.toString() + suffix
    }
}
