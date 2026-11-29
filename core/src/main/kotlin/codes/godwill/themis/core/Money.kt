package codes.godwill.themis.core

/**
 * An amount of money as a whole number of minor units (cents) plus a currency code.
 * Never a floating-point number: 0.1 + 0.2 must equal 0.3.
 */
data class Money(val minorUnits: Long, val currency: String = "KES") {

    operator fun plus(other: Money): Money {
        requireSameCurrency(other)
        return Money(Math.addExact(minorUnits, other.minorUnits), currency)
    }

    operator fun minus(other: Money): Money {
        requireSameCurrency(other)
        return Money(Math.subtractExact(minorUnits, other.minorUnits), currency)
    }

    operator fun unaryMinus(): Money = Money(Math.negateExact(minorUnits), currency)

    private fun requireSameCurrency(other: Money) {
        require(currency == other.currency) { "Cannot combine $currency with ${other.currency}" }
    }

    companion object {
        private val AMOUNT = Regex("""^\d{1,3}(,\d{3})*(\.\d{1,2})?$|^\d+(\.\d{1,2})?$""")

        /**
         * Parses an amount as it is printed in a message, such as "1,250", "1,250.5" or "8410.55".
         * Returns null when the text is not a plain amount. The failure carries no part of the input.
         */
        fun parse(text: String, currency: String = "KES"): Money? {
            val cleaned = text.trim().trimEnd('.')
            if (!AMOUNT.matches(cleaned)) return null
            val parts = cleaned.replace(",", "").split(".")
            val whole = parts[0].toLongOrNull() ?: return null
            val fraction = parts.getOrNull(1)?.padEnd(2, '0')?.toLongOrNull() ?: 0L
            return Money(Math.addExact(Math.multiplyExact(whole, 100L), fraction), currency)
        }
    }
}
