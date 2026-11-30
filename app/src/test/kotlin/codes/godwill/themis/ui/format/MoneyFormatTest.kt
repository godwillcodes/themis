package codes.godwill.themis.ui.format

import codes.godwill.themis.ui.format.MoneyFormat.Cents
import codes.godwill.themis.ui.format.MoneyFormat.MINUS
import codes.godwill.themis.ui.format.MoneyFormat.NBSP
import codes.godwill.themis.ui.model.Flow
import codes.godwill.themis.ui.model.UiMoney
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MoneyFormatTest {
    private fun ksh(minor: Long) = UiMoney(minor)
    private fun f(m: UiMoney, flow: Flow = Flow.NONE, cents: Cents = Cents.AUTO) = MoneyFormat.format(m, flow, cents)

    @Test fun `groups thousands with commas`() {
        assertEquals("KSh${NBSP}0", f(ksh(0)))
        assertEquals("KSh${NBSP}999", f(ksh(99_900)))
        assertEquals("KSh${NBSP}1,000", f(ksh(100_000)))
        assertEquals("KSh${NBSP}1,250", f(ksh(125_000)))
        assertEquals("KSh${NBSP}12,345", f(ksh(1_234_500)))
        assertEquals("KSh${NBSP}123,456", f(ksh(12_345_600)))
        assertEquals("KSh${NBSP}1,234,567", f(ksh(123_456_700)))
    }

    @Test fun `shows cents only when there are some, unless asked`() {
        assertEquals("KSh${NBSP}1,250.50", f(ksh(125_050)))
        assertEquals("KSh${NBSP}1,250.05", f(ksh(125_005)))
        assertEquals("KSh${NBSP}0.05", f(ksh(5)))
        assertEquals("KSh${NBSP}1,250.00", f(ksh(125_000), cents = Cents.ALWAYS))
    }

    @Test fun `direction signs use a true minus`() {
        assertEquals("${MINUS}KSh${NBSP}1,250", f(ksh(125_000), Flow.OUT))
        assertEquals("+KSh${NBSP}48,000", f(ksh(4_800_000), Flow.IN))
        assertEquals("KSh${NBSP}5,000", f(ksh(500_000), Flow.NONE))
        assertFalse(f(ksh(125_000), Flow.OUT).contains("-"))
    }

    @Test fun `negative values keep their minus`() {
        assertEquals("${MINUS}KSh${NBSP}300", f(ksh(-30_000)))
        assertEquals("${MINUS}KSh${NBSP}0.50", f(ksh(-50)))
    }

    @Test fun `other currencies show their code, never KSh`() {
        assertEquals("USD${NBSP}12.99", f(UiMoney(1_299, "USD")))
        assertEquals("${MINUS}USD${NBSP}1,000", f(UiMoney(100_000, "USD"), Flow.OUT))
        assertEquals("EUR${NBSP}0.99", f(UiMoney(99, "EUR")))
    }

    @Test fun `extreme values do not overflow`() {
        val min = f(UiMoney(Long.MIN_VALUE))
        assertTrue(min.startsWith(MINUS))
        assertEquals("${MINUS}KSh${NBSP}92,233,720,368,547,758.08", min)
        assertEquals("KSh${NBSP}92,233,720,368,547,758.07", f(UiMoney(Long.MAX_VALUE)))
    }

    @Test fun `figures are not affected by the phone's locale`() {
        val saved = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY)
            assertEquals("KSh${NBSP}1,250.50", f(ksh(125_050)))
        } finally {
            java.util.Locale.setDefault(saved)
        }
    }
}
