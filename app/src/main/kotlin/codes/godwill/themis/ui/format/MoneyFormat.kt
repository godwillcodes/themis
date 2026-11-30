package codes.godwill.themis.ui.format

import codes.godwill.themis.ui.model.Flow
import codes.godwill.themis.ui.model.UiMoney

/**
 * Formats money for the screen. Pure and locale-free on purpose: Kenyan usage is fixed (comma
 * groups of three, a full stop before cents, "KSh" before the figure), and a phone set to another
 * locale must not turn KSh 1,250 into "1.250".
 */
object MoneyFormat {
    /** U+2212, a true minus sign: the same width as "+", unlike a hyphen. */
    const val MINUS = "−"

    /** No-break space, so "KSh" never wraps away from its figure. */
    const val NBSP = " "

    enum class Cents {
        /** Show cents only when there are some. Most mobile-money amounts are whole shillings. */
        AUTO,

        /** Always show two decimals. */
        ALWAYS,
    }

    /**
     * [flow] adds a direction sign to a magnitude: "+" for money in, "−" for money out, nothing for
     * [Flow.NONE]. With [Flow.NONE], a negative value (a balance gap) still shows its minus sign.
     */
    fun format(money: UiMoney, flow: Flow = Flow.NONE, cents: Cents = Cents.AUTO): String {
        val negative = money.minor < 0
        val magnitude = if (negative) 0UL - money.minor.toULong() else money.minor.toULong()
        val whole = magnitude / 100UL
        val fraction = (magnitude % 100UL).toInt()

        val number = buildString {
            append(group(whole))
            if (fraction != 0 || cents == Cents.ALWAYS) {
                append('.')
                append(fraction.toString().padStart(2, '0'))
            }
        }
        val sign = when (flow) {
            Flow.IN -> "+"
            Flow.OUT -> MINUS
            Flow.NONE -> if (negative) MINUS else ""
        }
        return sign + currencyPrefix(money.currency) + NBSP + number
    }

    /** "KSh" for shillings; any other currency by its ISO code, so USD 12 never reads as KSh 12. */
    fun currencyPrefix(currency: String): String = if (currency == UiMoney.KES) "KSh" else currency

    /** "1250000" to "1,250,000". */
    fun group(value: ULong): String {
        val digits = value.toString()
        val first = digits.length % 3
        return buildString {
            digits.forEachIndexed { i, c ->
                if (i > 0 && (i - first) % 3 == 0) append(',')
                append(c)
            }
        }
    }
}
