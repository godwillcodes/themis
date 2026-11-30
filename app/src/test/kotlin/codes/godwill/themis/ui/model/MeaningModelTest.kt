package codes.godwill.themis.ui.model

import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.categories.CategoryId
import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.core.categories.CounterpartyId
import codes.godwill.themis.core.categories.FirstRunGroup
import codes.godwill.themis.core.categories.FirstRunPlan
import codes.godwill.themis.ui.preview.SampleMeaning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeaningModelTest {

    private fun key(n: Int) = TransactionKey.ofMessage(MessageKey("t-$n"))

    /** Stands in for the data layer's keyed-hash group id. */
    private fun opaqueId(g: FirstRunGroup): String = "g" + Integer.toHexString(g.counterparty.value.hashCode())

    private fun plan(categorised: Long, totals: List<Long>, unnamed: Long = 0): FirstRunPlan {
        val groups = totals.mapIndexed { i, t ->
            FirstRunGroup(CounterpartyId.merchant("example $i"), listOf(key(i)), Money(t), listOf(CategoryTree.of("food.groceries")))
        }
        val spending = categorised + totals.sum() + unnamed
        return FirstRunPlan("KES", Money(spending), Money(categorised), groups, if (unnamed > 0) listOf(key(999)) else emptyList(), Money(unnamed))
    }

    @Test fun `coverage copy says how far and how many more`() {
        // 72% labelled; 1,800 more of 10,000 reaches 90%: one group of 60 then thirty of 58.
        val ui = FirstRunUiMapper.map(plan(7_200, listOf(60L) + List(30) { 58L } + List(10) { 10L }, unnamed = 900), ::opaqueId, { null })
        assertEquals(7_200, ui.coveredBp)
        assertEquals(31, ui.moreToTarget)
        assertEquals(CoverageCopy.Progress("72%", 31, "90%"), FirstRunUiMapper.copy(ui))
    }

    @Test fun `coverage copy confirms the target once met, and is honest when it cannot be`() {
        val reached = FirstRunUiMapper.map(plan(9_000, listOf(500L, 500L)), ::opaqueId, { null })
        assertEquals(CoverageCopy.Reached("90%"), FirstRunUiMapper.copy(reached))
        // Counted from none labelled: already there means no more are needed, not one.
        assertEquals(0, reached.moreToTarget)
        // Most of the rest names nobody: labelling every group reaches only 60%.
        val short = FirstRunUiMapper.map(plan(5_000, listOf(1_000L), unnamed = 4_000), ::opaqueId, { null })
        assertNull(short.moreToTarget)
        assertEquals(CoverageCopy.Short("50%", "60%"), FirstRunUiMapper.copy(short))
        // 89.99% is not 90%.
        val almost = FirstRunUiMapper.map(plan(8_999, listOf(1_001L)), ::opaqueId, { null })
        assertEquals(CoverageCopy.Progress("89%", 1, "90%"), FirstRunUiMapper.copy(almost))
    }

    @Test fun `first-run groups keep the core's biggest-first order and its suggestions`() {
        val ui = SampleMeaning.firstRun
        assertTrue(ui.groups.isNotEmpty())
        assertEquals(ui.groups.sortedByDescending { it.total.minor }.map { it.id }, ui.groups.map { it.id })
        ui.groups.forEach { assertTrue(it.suggestions.size <= 3) }
    }

    @Test fun `picker suggestions keep the core's order, once each, at most three`() {
        val ids = listOf("people.family", "home.rent", "people.family", "people.gift", "food.groceries").map(CategoryTree::of)
        assertEquals(listOf("people.family", "home.rent", "people.gift"), Categories.suggestions(ids).map { it.id })
        // An ID that is not a choice in the tree (a heading) is left out, never guessed at.
        assertEquals(listOf("home.rent"), Categories.suggestions(listOf(CategoryId("food"), CategoryTree.of("home.rent"))).map { it.id })
    }

    @Test fun `the picker shows the whole tree, and earlier stored IDs show their current names`() {
        assertEquals(CategoryTree.choices.size, Categories.groups.sumOf { it.children.size })
        assertEquals("Electricity", Categories.display("home.electricity"))
        assertEquals("bills.electricity", Categories.byId("home.electricity")?.id)
        assertEquals("Lunch money", Categories.display("Lunch money"))
        assertEquals("Transport", Categories.groupName("transport"))
        assertNull(Categories.groupName("transport.fuel"))
    }

    @Test fun `search matches words from their start, ignoring case and accents`() {
        assertEquals(listOf("transport.ride_hailing"), Categories.search("ride").flatMap { it.children }.map { it.id })
        assertEquals(CategoryTree.groups.first { it.id.value == "food" }.choices.size, Categories.search("FOOD").single().children.size)
        assertEquals(listOf("health.pharmacy"), Categories.search("pharmácy").flatMap { it.children }.map { it.id })
        assertTrue(Categories.search("zzz").isEmpty())
        assertEquals(Categories.groups, Categories.search("  "))
    }

    @Test fun `a row without a category shows as unlabelled only when it is spending`() {
        val row = TransactionRowUi("k", "X", KindUi.PAYMENT, 0, false, UiMoney.ksh(1), Flow.OUT, TreatmentUi.SPENDING, AccountUi.AIRTEL_MONEY)
        assertTrue(row.unlabelled)
        assertTrue(!row.copy(category = "Groceries").unlabelled)
        assertTrue(!row.copy(treatment = TreatmentUi.TRANSFER).unlabelled)
    }
}
