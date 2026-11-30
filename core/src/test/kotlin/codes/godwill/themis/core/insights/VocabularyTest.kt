package codes.godwill.themis.core.insights

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.categories.CategoryMemory
import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.core.categories.CounterpartyId
import codes.godwill.themis.core.categories.CounterpartyKind
import codes.godwill.themis.core.categories.categorise
import codes.godwill.themis.core.engine.totals
import codes.godwill.themis.core.insights.Fx.card
import codes.godwill.themis.core.insights.Fx.entry
import codes.godwill.themis.core.insights.Fx.kes
import codes.godwill.themis.core.insights.Fx.merchantId
import codes.godwill.themis.core.insights.Fx.ms
import codes.godwill.themis.core.insights.Fx.personId
import codes.godwill.themis.core.insights.Fx.send
import java.io.File
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The insights speak the categories package's vocabulary: its category IDs, its counterparty identities, its person rule. */
class VocabularyTest {

    @Test
    fun `every category ID the insights code and templates mention is in the category tree`() {
        val dir = listOf("src/main/kotlin/codes/godwill/themis/core/insights", "core/src/main/kotlin/codes/godwill/themis/core/insights")
            .map(::File).first { it.isDirectory }
        val literal = Regex("\"([a-z0-9_]+\\.[a-z0-9_]+)\"")
        val mentioned = dir.walk().filter { it.extension == "kt" }.flatMap { f -> literal.findAll(f.readText()).map { it.groupValues[1] } }.toSet()
        assertTrue(mentioned.isNotEmpty(), "the scan finds the category IDs in the insights sources")
        val missing = mentioned.filter { CategoryTree.resolve(it)?.value != it }
        assertEquals(emptyList(), missing, "every category ID mentioned in insights is a current CategoryTree ID")
    }

    @Test
    fun `the defaults are the categories package's rules with an empty memory`() {
        val d = Synthetic.data(3_000)
        var categorised = 0
        for (e in d.ledger.entries) {
            val expected = categorise(e, CategoryMemory()).category
            assertEquals(expected?.value, InsightDefaults.categoryOf(e))
            expected?.let { assertTrue(CategoryTree.contains(it)); categorised++ }
            val id = CounterpartyId.of(e)
            assertEquals(id?.value, InsightDefaults.merchantOf(e))
            assertEquals(id?.kind == CounterpartyKind.PERSON, InsightDefaults.isPerson(e))
        }
        assertTrue(categorised > 0, "the synthetic ledger has entries the rules categorise")
    }

    @Test
    fun `structural categories, identities and the person rule`() {
        val token = entry("kp", ms(2026, 3, 1), 500, energyWh = 12_000)
        val airtime = entry("at", ms(2026, 3, 1), 50, EventKind.AIRTIME_TOP_UP)
        val bundle = entry("bd", ms(2026, 3, 1), 99, EventKind.BUNDLE_PURCHASE)
        assertEquals(CategoryTree.ELECTRICITY.value, InsightDefaults.categoryOf(token))
        assertEquals(CategoryTree.AIRTIME_DATA.value, InsightDefaults.categoryOf(airtime))
        assertEquals(CategoryTree.AIRTIME_DATA.value, InsightDefaults.categoryOf(bundle))

        val s = send("s", ms(2026, 3, 1), 100, "+254 700 000 099")
        assertEquals(personId("0700000099"), InsightDefaults.merchantOf(s))
        assertTrue(InsightDefaults.isPerson(s))
        val receipt = entry("r", ms(2026, 3, 1), 100, EventKind.RECEIPT, name = "JANE EXAMPLE", number = "0700000098")
        assertTrue(InsightDefaults.isPerson(receipt))
        val pesalink = entry("pl", ms(2026, 3, 1), 100, EventKind.ACCOUNT_DEBIT, Provider.ABSA, name = "JANE EXAMPLE", institution = "EXAMPLE BANK")
        assertTrue(InsightDefaults.isPerson(pesalink))
        val c = card("c", ms(2026, 3, 1), 100, "EXAMPLE SHOP")
        assertEquals(merchantId("EXAMPLE SHOP"), InsightDefaults.merchantOf(c))
        assertFalse(InsightDefaults.isPerson(c))
        assertNull(InsightDefaults.merchantOf(airtime))
        assertFalse(InsightDefaults.isPerson(airtime))
    }

    @Test
    fun `a fee is never part of its entry's category - category totals use the amount, fees come from the engine's totals`() {
        val l = Fx.ledger(
            listOf(
                entry("kp", ms(2026, 3, 2), 1000, energyWh = 20_000, fee = 25),
                entry("at", ms(2026, 3, 3), 200, EventKind.AIRTIME_TOP_UP, fee = 5),
                send("s1", ms(2026, 3, 4), 500, "0700000099", fee = 15),
            ),
        )
        val asOf = ms(2026, 3, 10)
        val all = Insights.compute(InsightInput(l, asOf)) // the defaults: categories from the tree
        val leaf = all.whereItGoes.groups.getValue(Dimension.LEAF_CATEGORY).associateBy { it.group }
        assertEquals(kes(1000), leaf.getValue(CategoryTree.ELECTRICITY.value).current.total)
        assertEquals(kes(200), leaf.getValue(CategoryTree.AIRTIME_DATA.value).current.total)
        assertFalse(CategoryTree.FEES.value in leaf.keys, "fees never appear as a spending category")
        assertEquals(kes(1700), all.whereItGoes.total.total)
        assertEquals(kes(1000 + 200), all.completeness.categorised.total)

        val engineFees = totals(l, YearMonth.of(2026, 3)).byCurrency.getValue("KES").fees
        assertEquals(kes(45), engineFees.total)
        assertEquals(engineFees.total, all.movingMoneyCost.fees.total)
        assertEquals(engineFees.lines.map { it.key }.toSet(), all.movingMoneyCost.fees.lines.map { it.key }.toSet())
        Fx.assertTraces(all.whereItGoes, l)
        Fx.assertTraces(all.movingMoneyCost, l)
    }
}
