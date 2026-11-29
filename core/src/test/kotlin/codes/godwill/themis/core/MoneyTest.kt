package codes.godwill.themis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class MoneyTest {

    @Test
    fun `parses amounts as they appear in messages`() {
        assertEquals(Money(125_000), Money.parse("1,250"))
        assertEquals(Money(125_050), Money.parse("1,250.5"))
        assertEquals(Money(841_055), Money.parse("8410.55"))
        assertEquals(Money(1_300), Money.parse("13"))
        assertEquals(Money(0), Money.parse("0.00"))
    }

    @Test
    fun `tolerates the full stop that ends a sentence`() {
        assertEquals(Money(841_055), Money.parse("8,410.55."))
    }

    @Test
    fun `rejects text that is not a plain amount`() {
        assertNull(Money.parse(""))
        assertNull(Money.parse("12,50"))
        assertNull(Money.parse("1.234"))
        assertNull(Money.parse("-50"))
        assertNull(Money.parse("KES 50"))
    }

    @Test
    fun `adds and subtracts without rounding error`() {
        val total = Money.parse("0.10")!! + Money.parse("0.20")!!
        assertEquals(Money.parse("0.30"), total)
        assertEquals(Money(-500), Money(1_000) - Money(1_500))
    }

    @Test
    fun `refuses to mix currencies`() {
        assertFailsWith<IllegalArgumentException> { Money(100, "KES") + Money(100, "USD") }
    }
}
