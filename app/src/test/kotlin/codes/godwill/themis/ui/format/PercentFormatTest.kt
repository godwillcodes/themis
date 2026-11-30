package codes.godwill.themis.ui.format

import org.junit.Assert.assertEquals
import org.junit.Test

class PercentFormatTest {

    @Test fun `under ten percent shows one decimal, rounded half up`() {
        assertEquals("4.3%", PercentFormat.share(430))
        assertEquals("7.3%", PercentFormat.share(725))
        assertEquals("1.0%", PercentFormat.share(100))
        assertEquals("0.1%", PercentFormat.share(10))
        assertEquals("9.9%", PercentFormat.share(994))
    }

    @Test fun `from ten percent whole numbers`() {
        assertEquals("10%", PercentFormat.share(995))
        assertEquals("10%", PercentFormat.share(1_000))
        assertEquals("73%", PercentFormat.share(7_250))
        assertEquals("42%", PercentFormat.share(4_230))
    }

    @Test fun `never claims none or all unless it is`() {
        assertEquals("0%", PercentFormat.share(0))
        assertEquals("<0.1%", PercentFormat.share(4))
        // Up to 0.09%: half up would print 0.1%, which overstates a sliver.
        assertEquals("<0.1%", PercentFormat.share(5))
        assertEquals("<0.1%", PercentFormat.share(9))
        assertEquals("<0.1%", PercentFormat.progress(9))
        assertEquals(">99%", PercentFormat.share(9_960))
        assertEquals("100%", PercentFormat.share(10_000))
    }

    @Test fun `progress rounds down, so the target is only met when it is`() {
        assertEquals("89%", PercentFormat.progress(8_999))
        assertEquals("90%", PercentFormat.progress(9_000))
        assertEquals("9.9%", PercentFormat.progress(999))
        assertEquals("99%", PercentFormat.progress(9_999))
    }
}
