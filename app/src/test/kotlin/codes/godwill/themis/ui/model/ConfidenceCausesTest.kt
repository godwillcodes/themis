package codes.godwill.themis.ui.model

import codes.godwill.themis.core.insights.Basis
import codes.godwill.themis.core.insights.Comparison
import codes.godwill.themis.core.insights.Confidence
import codes.godwill.themis.core.insights.Insight
import codes.godwill.themis.core.insights.InsightKind
import codes.godwill.themis.core.insights.InsightValue
import codes.godwill.themis.core.insights.Templates
import codes.godwill.themis.ui.preview.SampleMeaning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** "Early days" only when the history is short; "Based on N payments" when the entries are few. */
class ConfidenceCausesTest {

    private fun cause(c: Comparison, conf: Confidence, days: Int, entries: Int) = ConfidenceCauses.of(Basis(c, days, entries, conf))

    private fun observation(basis: Basis) = ObservationUi(
        "x", InsightSection.CHANGES, Templates.MOVER_UP, emptyMap(), InsightUiMapper.confidence(basis.confidence),
        isComparison = basis.comparison != Comparison.NONE, daysOfHistory = basis.daysOfHistory,
        entries = basis.entries, cause = ConfidenceCauses.of(basis),
    )

    @Test fun `a low basis with a long history and few entries names the payments, not early days`() {
        for (c in Comparison.entries) {
            val o = observation(Basis(c, 400, 3, Confidence.LOW))
            assertNull("$c: no early-days label with 400 days", o.earlyDays)
            assertEquals("$c", ConfidenceNote.FewEntries(3), o.note)
        }
    }

    @Test fun `a short history says early days`() {
        assertEquals(ConfidenceNote.EarlyDays(49), observation(Basis(Comparison.SAME_DAYS_PREVIOUS_MONTH, 49, 40, Confidence.LOW)).note)
        assertEquals(ConfidenceNote.EarlyDays(20), observation(Basis(Comparison.HALVES_OF_HISTORY, 20, 3, Confidence.LOW)).note)
        // A comparison at 120 days is MEDIUM for its history whatever the entries.
        assertEquals(ConfidenceCause.SHORT_HISTORY, cause(Comparison.SAME_DAYS_PREVIOUS_MONTH, Confidence.MEDIUM, 120, 50))
        // A month's snapshot at MEDIUM: the history starts after the month did.
        assertEquals(ConfidenceCause.SHORT_HISTORY, cause(Comparison.NONE, Confidence.MEDIUM, 12, 8))
        // A first payment to someone on a short history.
        assertEquals(ConfidenceCause.SHORT_HISTORY, cause(Comparison.OWN_HISTORY, Confidence.LOW, 30, 1))
    }

    @Test fun `few entries on a long enough history name the payments`() {
        // A pattern at 100 days is past its history thresholds; 10 entries is what holds it at MEDIUM.
        assertEquals(ConfidenceCause.FEW_ENTRIES, cause(Comparison.HALVES_OF_HISTORY, Confidence.MEDIUM, 100, 10))
        assertEquals(ConfidenceCause.FEW_ENTRIES, cause(Comparison.SAME_DAYS_PREVIOUS_MONTH, Confidence.LOW, 200, 4))
        assertEquals(ConfidenceCause.FEW_ENTRIES, cause(Comparison.NONE, Confidence.LOW, 100, 2))
        assertEquals(ConfidenceCause.FEW_ENTRIES, cause(Comparison.REGULAR_INTERVAL, Confidence.MEDIUM, 400, 3))
        // A first payment on a long history is not LOW for its history, so a LOW one there is the pattern's entries.
        assertEquals(ConfidenceCause.FEW_ENTRIES, cause(Comparison.OWN_HISTORY, Confidence.LOW, 400, 1))
    }

    @Test fun `the mapper carries the cause from the core's basis`() {
        val all = SampleMeaning.all
        val thin = Insight(
            InsightKind.CATEGORISED_SHARE, all.month, Templates.CATEGORISED_SHARE, mapOf("share" to InsightValue.Share(5_000)),
            Basis(Comparison.NONE, 400, 3, Confidence.LOW), 0,
        )
        val shown = InsightUiMapper.map(all, listOf(thin), rowOf = { null }, subjectName = { null }).headline.single()
        assertEquals(ConfidenceCause.FEW_ENTRIES, shown.cause)
        assertEquals(3, shown.entries)
        assertNull(shown.earlyDays)
        assertEquals(ConfidenceNote.FewEntries(3), shown.note)
    }

    @Test fun `a high basis has no note`() {
        assertNull(cause(Comparison.NONE, Confidence.HIGH, 400, 3))
        assertNull(observation(Basis(Comparison.NONE, 400, 3, Confidence.HIGH)).note)
    }
}
