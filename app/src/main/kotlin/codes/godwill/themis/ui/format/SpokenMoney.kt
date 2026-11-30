package codes.godwill.themis.ui.format

import codes.godwill.themis.ui.model.Flow
import codes.godwill.themis.ui.model.UiMoney

/**
 * What TalkBack says for an amount: "one thousand two hundred and fifty shillings, money out".
 *
 * Spelled out here rather than left to the speech engine, because "KSh 1,250" read raw comes out
 * as "K S H one comma two five zero" on some engines, and the sign and direction get lost.
 * English only, in Kenyan and British style ("two hundred and fifty"), matching the app's copy.
 */
object SpokenMoney {

    fun phrase(money: UiMoney, flow: Flow = Flow.NONE): String {
        val base = amount(money)
        return when (flow) {
            Flow.IN -> "$base, money in"
            Flow.OUT -> "$base, money out"
            Flow.NONE -> base
        }
    }

    /** "minus five hundred shillings", "twelve US dollars and fifty cents". */
    fun amount(money: UiMoney): String {
        val negative = money.minor < 0
        val magnitude = if (negative) 0UL - money.minor.toULong() else money.minor.toULong()
        val whole = magnitude / 100UL
        val cents = magnitude % 100UL
        val unit = units(money.currency)

        val text = buildString {
            if (negative) append("minus ")
            append(words(whole))
            append(' ')
            append(if (whole == 1UL) unit.one else unit.many)
            if (cents != 0UL) {
                append(" and ")
                append(words(cents))
                append(' ')
                append(if (cents == 1UL) unit.centOne else unit.centMany)
            }
        }
        return text
    }

    private data class Unit(val one: String, val many: String, val centOne: String = "cent", val centMany: String = "cents")

    private fun units(currency: String): Unit = when (currency) {
        UiMoney.KES -> Unit("shilling", "shillings")
        "UGX" -> Unit("Ugandan shilling", "Ugandan shillings")
        "TZS" -> Unit("Tanzanian shilling", "Tanzanian shillings")
        "USD" -> Unit("US dollar", "US dollars")
        "EUR" -> Unit("euro", "euros")
        "GBP" -> Unit("pound", "pounds", "penny", "pence")
        // Any other code is spelled out letter by letter, so it is never read as a word.
        else -> currency.toCharArray().joinToString(" ").let { Unit(it, it, "hundredth", "hundredths") }
    }

    private val ONES = arrayOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
        "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen",
    )
    private val TENS = arrayOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
    private val SCALES = arrayOf("", "thousand", "million", "billion", "trillion", "quadrillion", "quintillion")

    /** A whole number in words: 1005 is "one thousand and five". */
    fun words(n: ULong): String {
        if (n == 0UL) return ONES[0]
        val groups = mutableListOf<Int>()
        var rest = n
        while (rest > 0UL) {
            groups += (rest % 1000UL).toInt()
            rest /= 1000UL
        }
        val parts = mutableListOf<String>()
        for (i in groups.indices.reversed()) {
            val g = groups[i]
            if (g == 0) continue
            val chunk = underThousand(g)
            parts += if (SCALES[i].isEmpty()) chunk else "$chunk ${SCALES[i]}"
        }
        // British "and": a last group below one hundred, after a larger group, takes "and".
        val last = groups[0]
        if (groups.size > 1 && last in 1..99) {
            parts[parts.size - 1] = "and " + parts.last()
        }
        return parts.joinToString(" ")
    }

    private fun underThousand(n: Int): String {
        val hundreds = n / 100
        val rest = n % 100
        val restWords = when {
            rest == 0 -> ""
            rest < 20 -> ONES[rest]
            rest % 10 == 0 -> TENS[rest / 10]
            else -> "${TENS[rest / 10]}-${ONES[rest % 10]}"
        }
        return when {
            hundreds == 0 -> restWords
            rest == 0 -> "${ONES[hundreds]} hundred"
            else -> "${ONES[hundreds]} hundred and $restWords"
        }
    }
}
