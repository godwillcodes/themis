package codes.godwill.themis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class MoneyTest {

    private fun units(text: String) = Money.parse(text)?.minorUnits

    @Test
    fun `parses amounts as they appear in messages`() {
        assertEquals(125_000, units("1,250"))
        assertEquals(125_050, units("1,250.5"))
        assertEquals(841_055, units("8410.55"))
        assertEquals(1_300, units("13"))
        assertEquals(0, units("0.00"))
        assertEquals(0, units("0"))
        assertEquals(100_000_000, units("1,000,000.00"))
        assertEquals(125_000, units("  1,250  "))
    }

    @Test
    fun `tolerates one full stop that ends a sentence and no more`() {
        assertEquals(841_055, units("8,410.55."))
        assertEquals(500, units("5."))
        assertNull(units("5..."))
        assertNull(units("1,250.."))
        assertNull(units("12.5.."))
    }

    @Test
    fun `rejects text that is not a plain amount`() {
        for (bad in listOf(
            "", ".", "12,50", "1.234", "-50", "+5", "KES 50", "Ksh0.00", "KES1,000.00",
            "1,00,000", "000,123", "007", "0,000", ".50", "1 250", "1e3", "1,250/-", "1,250.00CR",
            "١٢٣", "１２３",
        )) {
            assertNull(units(bad), "expected rejection of case number ${bad.length}:${bad.hashCode()}")
        }
    }

    @Test
    fun `never throws on absurdly large numbers`() {
        assertNull(units("92233720368547758.08"))
        assertNull(units("99999999999999999999999999"))
        assertEquals(999_999_999_999_999, units("9999999999999.99"))
    }

    @Test
    fun `adds and subtracts without rounding error`() {
        assertEquals(Money.parse("0.30"), Money.parse("0.10")!! + Money.parse("0.20")!!)
        assertEquals(-500, (Money(1_000) - Money(1_500)).minorUnits)
    }

    @Test
    fun `refuses to mix currencies and refuses malformed currency codes`() {
        assertFailsWith<IllegalArgumentException> { Money(100, "KES") + Money(100, "USD") }
        assertFailsWith<IllegalArgumentException> { Money(100, "kes") }
        assertFailsWith<IllegalArgumentException> { Money(100, "SHILLINGS") }
        assertNull(Money.parse("100", "kes"))
    }

    @Test
    fun `printing an amount never shows the figure`() {
        assertFalse(Money(123_456_78).toString().contains("123"))
        assertFalse(listOf(Money(987_654)).toString().contains("987"))
    }

    @Test
    fun `a whole part of fourteen digits is refused and thirteen is accepted`() {
        assertNull(units("10000000000000"))
        assertNull(units("10,000,000,000,000"))
        assertEquals(100_000_000_000_000, units("1000000000000"))
        assertEquals(999_999_999_999_900, units("9,999,999,999,999"))
    }
}
