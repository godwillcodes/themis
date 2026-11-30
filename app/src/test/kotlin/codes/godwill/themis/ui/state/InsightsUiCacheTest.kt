package codes.godwill.themis.ui.state

import codes.godwill.themis.ui.model.InsightsUi
import codes.godwill.themis.ui.preview.SampleMeaning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.time.YearMonth

/** The insights screen is mapped again for a month switch or any input it reads, and only then. */
class InsightsUiCacheTest {

    private var calls = 0
    private val cache = InsightsUiCache { a, _, _, _ -> calls++; InsightsUi(a.month, a.daysOfHistory, emptyList(), emptyList(), emptyMap()) }
    private val all = SampleMeaning.all
    private val month = all.month

    // Stand-ins for the ledger, the owner's edits, the month's categories and the insight entries' categories.
    private val ledger = Any()
    private val edits = Any()
    private val categories = HashMap<Any, Any?>()
    private val insightCategories = HashMap<Any, Any?>()

    private fun get(
        all: codes.godwill.themis.core.insights.AllInsights = this.all,
        month: YearMonth = this.month,
        rowsFrom: List<Any?> = listOf(ledger, edits, categories, insightCategories),
    ): InsightsUi = cache.get(all, null, month, rowsFrom, rowOf = { null }, subjectName = { null })

    @Test fun `the same inputs map once, even with new row and name functions`() {
        val first = get()
        assertSame(first, get())
        assertEquals(1, calls)
    }

    @Test fun `a month switch maps again`() {
        get()
        get(month = month.minusMonths(1))
        assertEquals(2, calls)
        // And back again is a change too.
        get()
        assertEquals(3, calls)
    }

    @Test fun `a rebuild of the insights maps again`() {
        get()
        get(all = all.copy())
        assertEquals(2, calls)
    }

    @Test fun `a new ledger, new edits or new categories map again`() {
        get()
        // Each a new object, as each flow emits one when its data changes.
        get(rowsFrom = listOf(Any(), edits, categories, insightCategories))
        assertEquals(2, calls)
        get(rowsFrom = listOf(ledger, Any(), categories, insightCategories))
        assertEquals(3, calls)
        get(rowsFrom = listOf(ledger, edits, HashMap<Any, Any?>(), insightCategories))
        assertEquals(4, calls)
        val newer = HashMap<Any, Any?>()
        get(rowsFrom = listOf(ledger, edits, categories, newer))
        assertEquals(5, calls)
        // Settled on the last inputs: the same objects again do not map.
        get(rowsFrom = listOf(ledger, edits, categories, newer))
        assertEquals(5, calls)
    }
}
