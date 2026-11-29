package codes.godwill.themis.core

/**
 * An amount of money as a whole number of minor units (cents) plus a currency code.
 * Never a floating-point number: 0.1 + 0.2 must equal 0.3.
 *
 * A Money value may be negative (a balance gap can be). Amounts and fees on a
 * parsed event are never negative: the kind of event says which way money moved.
 */
data class Money(val minorUnits: Long, val currency: String = "KES") {

    init {
        require(CURRENCY.matches(currency)) { "A currency is three capital letters." }
    }

    operator fun plus(other: Money): Money {
        requireSameCurrency(other)
        return Money(Math.addExact(minorUnits, other.minorUnits), currency)
    }

    operator fun minus(other: Money): Money {
        requireSameCurrency(other)
        return Money(Math.subtractExact(minorUnits, other.minorUnits), currency)
    }

    operator fun unaryMinus(): Money = Money(Math.negateExact(minorUnits), currency)

    /** Amounts are private. Printing one, in a log or a failed test, never shows the figure. */
    override fun toString(): String = "Money($currency, hidden)"

    private fun requireSameCurrency(other: Money) {
        require(currency == other.currency) { "Cannot combine two different currencies." }
    }

    companion object {
        private val CURRENCY = Regex("[A-Z]{3}")
        private val GROUPED = Regex("""[1-9]\d{0,2}(,\d{3})+(\.\d{1,2})?""")
        private val PLAIN = Regex("""(0|[1-9]\d*)(\.\d{1,2})?""")
        private const val MAX_WHOLE_DIGITS = 13

        /**
         * Parses an amount as it is printed in a message: "1,250", "1,250.5", "8410.55", "0.00".
         * One full stop that ends a sentence is tolerated. Currency words, signs, spaces inside
         * the number and anything else make it null. Never throws, and a failure carries no
         * part of the input.
         */
        fun parse(text: String, currency: String = "KES"): Money? {
            val cleaned = text.trim().removeSuffix(".")
            if (!GROUPED.matches(cleaned) && !PLAIN.matches(cleaned)) return null
            val parts = cleaned.replace(",", "").split(".")
            if (parts[0].length > MAX_WHOLE_DIGITS) return null
            val whole = parts[0].toLongOrNull() ?: return null
            val fraction = parts.getOrNull(1)?.padEnd(2, '0')?.toLongOrNull() ?: 0L
            return try {
                Money(Math.addExact(Math.multiplyExact(whole, 100L), fraction), currency)
            } catch (_: ArithmeticException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
}
