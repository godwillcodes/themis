package codes.godwill.themis.ui.format

import codes.godwill.themis.ui.model.Flow
import codes.godwill.themis.ui.model.UiMoney
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SpokenMoneyTest {
    private fun say(minor: Long, currency: String = "KES", flow: Flow = Flow.NONE) =
        SpokenMoney.phrase(UiMoney(minor, currency), flow)

    @Test fun `the example from the UI bar`() {
        assertEquals("one thousand two hundred and fifty shillings, money out", say(125_000, flow = Flow.OUT))
        assertEquals("one thousand two hundred and fifty shillings, money in", say(125_000, flow = Flow.IN))
    }

    @Test fun `singular and zero`() {
        assertEquals("one shilling", say(100))
        assertEquals("zero shillings", say(0))
        assertEquals("zero shillings and one cent", say(1))
    }

    @Test fun `British and`() {
        assertEquals("one hundred shillings", say(10_000))
        assertEquals("one hundred and five shillings", say(10_500))
        assertEquals("one thousand and five shillings", say(100_500))
        assertEquals("one thousand shillings", say(100_000))
        assertEquals("one million and one shillings", say(100_000_100))
        assertEquals("two million one hundred thousand shillings", say(210_000_000))
        assertEquals("forty-eight thousand shillings", say(4_800_000))
        assertEquals("eighty-five thousand shillings", say(8_500_000))
        assertEquals("nineteen thousand nine hundred and ninety-nine shillings", say(1_999_900))
    }

    @Test fun `cents`() {
        assertEquals("one thousand two hundred and fifty shillings and fifty cents", say(125_050))
        assertEquals("twelve US dollars and ninety-nine cents", say(1_299, "USD"))
        assertEquals("one US dollar", say(100, "USD"))
        assertEquals("three pounds and one penny", say(301, "GBP"))
    }

    @Test fun `negative amounts say minus`() {
        assertEquals("minus three hundred shillings", say(-30_000))
    }

    @Test fun `unknown currencies are spelled letter by letter`() {
        assertEquals("five Z A R", say(500, "ZAR"))
    }

    @Test fun `no digits or symbols reach the speech engine`() {
        listOf(0L, 5L, 99L, 100_000L, 123_456_789L, Long.MAX_VALUE, Long.MIN_VALUE).forEach {
            val text = say(it, flow = Flow.OUT)
            assertFalse(text, text.any { c -> c.isDigit() })
        }
    }

    @Test fun `largest values have words`() {
        assertEquals(
            "minus ninety-two quadrillion two hundred and thirty-three trillion seven hundred and twenty billion " +
                "three hundred and sixty-eight million five hundred and forty-seven thousand seven hundred and fifty-eight shillings " +
                "and eight cents",
            say(Long.MIN_VALUE),
        )
    }
}
