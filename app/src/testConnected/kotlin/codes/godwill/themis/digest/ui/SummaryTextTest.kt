package codes.godwill.themis.digest.ui

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import codes.godwill.themis.core.digest.SummaryKind
import codes.godwill.themis.digest.DigestTestData
import codes.godwill.themis.digest.StoredDigest
import org.junit.Test
import java.time.LocalDate
import kotlin.test.assertEquals

/** The reading view's pure helpers: the words are never changed, only the app's own figures are set and spoken. */
class SummaryTextTest {
    private val bold = SpanStyle(fontWeight = FontWeight.SemiBold)

    @Test fun `figures are set heavier and kept with their currency, the words untouched`() {
        val text = "Food took KSh 18,400, or 30% of the month, up +KSh 120 on -KSh 1,234.50 before."
        val styled = ObservationText.styled(text, bold)
        assertEquals(text, styled.text.replace(' ', ' '))
        val spans = styled.spanStyles.map { styled.text.substring(it.start, it.end) }
        assertEquals(listOf("KSh 18,400", "30%", "+KSh 120", "-KSh 1,234.50"), spans)
    }

    @Test fun `a signed share is set whole`() {
        val styled = ObservationText.styled("down -4% overall", bold)
        assertEquals(listOf("-4%"), styled.spanStyles.map { styled.text.substring(it.start, it.end) })
    }

    @Test fun `text with no figures is left as it is`() {
        val styled = ObservationText.styled("Nothing came in.", bold)
        assertEquals("Nothing came in.", styled.text)
        assertEquals(0, styled.spanStyles.size)
    }

    @Test fun `amounts are read aloud as words, with their sign`() {
        assertEquals("You spent one thousand two hundred and fifty shillings.", ObservationText.spoken("You spent KSh 1,250."))
        assertEquals("Up plus one hundred and twenty shillings.", ObservationText.spoken("Up +KSh 120."))
        assertEquals("minus twelve shillings and fifty cents", ObservationText.spoken("-KSh 12.50"))
        // Out of range is left as written rather than read wrongly.
        assertEquals("KSh 99,999,999,999,999,999,999", ObservationText.spoken("KSh 99,999,999,999,999,999,999"))
    }

    private fun digest(kind: SummaryKind, from: String?, to: String?, month: String = "2026-11") = StoredDigest(
        listOf("x"), DigestTestData.ms(2026, 12, 6, 8), "claude-haiku-5-5", month, 0, null, kind, from, to,
    )

    @Test fun `datelines read in British style`() {
        assertEquals("Saturday 5 December 2026", SummaryDates.dateline(digest(SummaryKind.DAY, "2026-12-05", "2026-12-05")))
        assertEquals("23 – 29 Nov 2026", SummaryDates.dateline(digest(SummaryKind.WEEK, "2026-11-23", "2026-11-29")))
        assertEquals("30 Nov – 6 Dec 2026", SummaryDates.dateline(digest(SummaryKind.WEEK, "2026-11-30", "2026-12-06")))
        assertEquals("November 2026", SummaryDates.dateline(digest(SummaryKind.MONTH, "2026-11-01", "2026-11-30")))
        assertEquals("November 2026", SummaryDates.dateline(digest(SummaryKind.MONTH_SO_FAR, null, null)))
        assertEquals("29 Dec 2025 – 4 Jan 2026", SummaryDates.range(LocalDate.of(2025, 12, 29), LocalDate.of(2026, 1, 4)))
        assertEquals("6 Dec 2026, 08:00", SummaryDates.madeFull(DigestTestData.ms(2026, 12, 6, 8)))
    }
}
