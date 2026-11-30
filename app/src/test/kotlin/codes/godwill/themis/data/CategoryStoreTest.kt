package codes.godwill.themis.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.categories.CategoryRule
import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.core.categories.CounterpartyKind
import codes.godwill.themis.core.categories.PersonMode
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.insights.Dimension
import codes.godwill.themis.core.insights.InsightValue
import codes.godwill.themis.data.db.CategoryEditRow
import codes.godwill.themis.data.db.MerchantAnswerRow
import codes.godwill.themis.data.db.categoryMemory
import codes.godwill.themis.data.db.load
import codes.godwill.themis.ingest.ScanResult
import codes.godwill.themis.ingest.ScanTrigger
import codes.godwill.themis.testing.Fixtures
import codes.godwill.themis.testing.Fixtures.airtelFailed
import codes.godwill.themis.testing.Fixtures.airtelPay
import codes.godwill.themis.testing.Fixtures.airtelSend
import codes.godwill.themis.testing.Harness
import codes.godwill.themis.testing.TestApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.YearMonth
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The category memory, the first-run pass and the insights, over a real database. Synthetic messages only. */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class CategoryStoreTest {

    private lateinit var h: Harness
    private val t0 = Fixtures.at(2026, 2, 1, 13, 0)
    private val february = YearMonth.of(2026, 2)

    @Before
    fun setUp() {
        Harness.grantSms()
        h = Harness()
        h.clock.now = LocalDateTime.of(2026, 2, 20, 12, 0).atZone(NAIROBI).toInstant().toEpochMilli()
    }

    @After
    fun tearDown() = h.close()

    private fun scan() = runBlocking { h.ingestor.scan(ScanTrigger.MANUAL) }.also { assertEquals(ScanResult.Kind.OK, it.kind) }
    private fun entries(): List<LedgerEntry> = runBlocking { h.database.ledger().load() }.entries
    private fun keysOf(name: String): List<TransactionKey> = entries().filter { it.counterpartyName == name }.map { it.key }

    private fun seed() {
        h.provider.add("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000, day = 1), t0)
        h.provider.add("AirtelMoney", airtelPay(12, "EXAMPLE SHOP", 300, 1700, day = 2), t0 + 86_400_000)
        h.provider.add("AirtelMoney", airtelPay(13, "EXAMPLE TRADERS", 200, 1500, day = 3), t0 + 2 * 86_400_000)
        h.provider.add("AirtelMoney", airtelSend(4, 500, 1000, day = 4), t0 + 3 * 86_400_000)
        scan()
    }

    @Test
    fun `a merchant answer labels every entry with that merchant, past and future, at once`() {
        seed()
        val shop = keysOf("EXAMPLE SHOP")
        val groceries = CategoryTree.of("food.groceries")
        runBlocking { h.repository.answerCategory(shop.first(), groceries, null, null) }
        val month = runBlocking { h.repository.monthCategories(february).first() }
        shop.forEach { assertEquals(groceries, month[it]) }
        assertNull(month[keysOf("EXAMPLE TRADERS").single()])
        val result = runBlocking { h.repository.categoryFor(shop.last()).first() }
        assertEquals(CategoryRule.OWNER_MERCHANT, result.rule)
        assertEquals(groceries, result.suggestions.first(), "the answer comes first in the suggestions")

        h.provider.add("AirtelMoney", airtelPay(14, "EXAMPLE SHOP", 100, 1600, day = 5), t0 + 4 * 86_400_000)
        scan()
        assertEquals(groceries, runBlocking { h.repository.categoryFor(keysOf("EXAMPLE SHOP").last()).first() }.category)
    }

    @Test
    fun `a person answer keeps its mode and direction`() {
        seed()
        val send = keysOf("JANE EXAMPLE").single()
        runBlocking { h.repository.answerCategory(send, CategoryTree.of("people.family"), PersonMode.ALWAYS_THIS, null) }
        assertEquals(CategoryRule.OWNER_PERSON, runBlocking { h.repository.categoryFor(send).first() }.rule)

        // The same person (same number) again; the fixture's ID and number both come from n, so swap the number back.
        h.provider.add("AirtelMoney", airtelSend(5, 200, 800, day = 6).replace("0700000005", "0700000004"), t0 + 5 * 86_400_000)
        scan()
        val next = keysOf("JANE EXAMPLE").last()
        assertEquals(CategoryTree.of("people.family"), runBlocking { h.repository.categoryFor(next).first() }.category)

        // Switching to "ask each time" labels this entry only, and stops labelling later ones.
        runBlocking { h.repository.answerCategory(next, CategoryTree.of("people.gift"), PersonMode.ASK_EACH_TIME, null) }
        assertEquals(CategoryRule.OWNER_ENTRY, runBlocking { h.repository.categoryFor(next).first() }.rule)
        assertNull(runBlocking { h.repository.categoryFor(send).first() }.category)
        val memory = runBlocking { h.graph.categories.currentMemory() }
        assertEquals(PersonMode.ASK_EACH_TIME, memory.people.values.single().mode)
    }

    @Test
    fun `labels stored under the earlier starter list are read through the tree`() {
        seed()
        val key = keysOf("EXAMPLE TRADERS").single()
        runBlocking { h.repository.setCategory(key, "home.electricity") }
        assertEquals(CategoryTree.of("bills.electricity"), runBlocking { h.repository.categoryFor(key).first() }.category)
        runBlocking { h.repository.setCategory(key, "not a category") }
        assertNull(runBlocking { h.repository.categoryFor(key).first() }.category, "unknown text is never guessed")

        val legacy = categoryMemory(
            listOf(CategoryEditRow(1, key.value, "bills.airtime", 1)),
            listOf(MerchantAnswerRow(1, "m:example shop", "other.other", 1), MerchantAnswerRow(2, "m:example shop", null, 2)),
            emptyList(), emptyList(),
        )
        assertEquals(CategoryTree.of("bills.airtime_data"), legacy.entries[key])
        assertTrue(legacy.merchants.isEmpty(), "the later clearing row wins")
    }

    @Test
    fun `the first-run pass groups by merchant and person, and a group is labelled by an opaque id`() {
        seed()
        val plan = runBlocking { h.repository.firstRun().first() }
        assertEquals(3, plan.groups.size)
        val shop = plan.groups.single { it.entries.size == 2 }
        val id = assertNotNull(h.repository.groupIdOf(shop))
        assertFalse(id.contains("example", ignoreCase = true) || id.contains("shop", ignoreCase = true))
        assertEquals(id, h.repository.groupIdOf(shop), "stable")
        assertEquals("EXAMPLE SHOP", h.repository.counterpartyName(shop.counterparty))

        assertTrue(runBlocking { h.repository.answerGroup(id, CategoryTree.of("food.groceries"), null) })
        val after = runBlocking { h.repository.firstRun().first() }
        assertEquals(2, after.groups.size)
        assertFalse(runBlocking { h.repository.answerGroup(id, CategoryTree.of("food.groceries"), null) }, "gone once labelled")

        val person = after.groups.single { it.counterparty.kind == CounterpartyKind.PERSON }
        runBlocking { h.repository.answerGroup(h.repository.groupIdOf(person)!!, CategoryTree.of("people.family"), PersonMode.ALWAYS_THIS) }
        assertEquals(1, runBlocking { h.repository.firstRun().first() }.groups.size)
    }

    @Test
    fun `insights use the owner's categories, record failed attempts and name their subjects`() {
        seed()
        h.provider.add("AirtelMoney", airtelFailed(90), t0 + 3_600_000)
        h.provider.add("AirtelMoney", "Transaction Failed. Wrong PIN entered. Forgot your PIN? To RESET it, dial *100#, select My Account.", t0 + 3_660_000)
        scan()
        runBlocking { h.repository.answerCategory(keysOf("EXAMPLE SHOP").first(), CategoryTree.of("food.groceries"), null, null) }
        val all = runBlocking { h.repository.insights(february).first() }
        assertEquals(february, all.month)
        assertTrue(all.standsOut.failed.available, "failed attempts are recorded, so the check runs")
        val food = all.whereItGoes.groups[Dimension.TOP_CATEGORY].orEmpty().single { it.group == "food" }
        assertEquals(750_00L, food.current.total.minorUnits)

        assertEquals("Food", h.repository.subjectName(InsightValue.Subject(Dimension.TOP_CATEGORY, "food")))
        assertEquals("Groceries", h.repository.subjectName(InsightValue.Subject(Dimension.LEAF_CATEGORY, "food.groceries")))
        assertEquals("EXAMPLE SHOP", h.repository.subjectName(InsightValue.Subject(Dimension.MERCHANT, "m:example shop")))
        assertNull(h.repository.subjectName(InsightValue.Subject(Dimension.MERCHANT, "m:nobody")))
        runBlocking { h.repository.headline(february).first() }
    }

    @Test
    fun `a past month's insights are as of its last moment`() {
        val end = YearMonth.of(2026, 3).atDay(1).atStartOfDay(NAIROBI).toInstant().toEpochMilli() - 1
        assertEquals(end, CategoryStore.asOfFor(february, end + 86_400_000))
        assertEquals(end - 5, CategoryStore.asOfFor(february, end - 5))
    }

    // ---- Review findings ----------------------------------------------------------------------------

    @Test
    fun `the insights and the headline collected together are worked out once per change`() {
        seed()
        val before = h.graph.categories.insightComputations.get()
        runBlocking { kotlinx.coroutines.flow.combine(h.repository.insights(february), h.repository.headline(february)) { a, b -> a to b }.first() }
        assertEquals(1, h.graph.categories.insightComputations.get() - before, "one computation for both")
        // A later collector after both stopped starts afresh, never from a stale value.
        runBlocking { h.repository.answerCategory(keysOf("EXAMPLE SHOP").first(), CategoryTree.of("food.groceries"), null, null) }
        val all = runBlocking { h.repository.insights(february).first() }
        val food = all.whereItGoes.groups[Dimension.TOP_CATEGORY].orEmpty().single { it.group == "food" }
        assertEquals(750_00L, food.current.total.minorUnits)
    }

    @Test
    fun `a merchant answer replaces a category set on that entry alone`() {
        seed()
        val shop = keysOf("EXAMPLE SHOP").first()
        runBlocking { h.repository.setCategory(shop, "shopping.clothes") }
        runBlocking { h.repository.answerCategory(shop, CategoryTree.of("food.groceries"), null, null) }
        assertEquals(CategoryTree.of("food.groceries"), runBlocking { h.repository.categoryFor(shop).first() }.category)
    }

    @Test
    fun `a person answered "ask each time" stays so when the next answer gives no mode`() {
        seed()
        val send = keysOf("JANE EXAMPLE").single()
        runBlocking { h.repository.answerCategory(send, CategoryTree.of("people.gift"), PersonMode.ASK_EACH_TIME, null) }
        runBlocking { h.repository.answerCategory(send, CategoryTree.of("people.family"), null, null) }
        val memory = runBlocking { h.graph.categories.currentMemory() }
        assertEquals(PersonMode.ASK_EACH_TIME, memory.people.values.single().mode)
        assertEquals(CategoryRule.OWNER_ENTRY, runBlocking { h.repository.categoryFor(send).first() }.rule)
    }

    @Test
    fun `only a token in the shape this app makes is looked up`() {
        seed()
        val key = keysOf("EXAMPLE SHOP").first().value
        runBlocking {
            h.database.memory().insert(codes.godwill.themis.data.db.PromptTokenRow("NOT-A-TOKEN", key, 9, 0))
            h.database.memory().insert(codes.godwill.themis.data.db.PromptTokenRow("A".repeat(32), key, 10, 0))
            h.database.memory().insert(codes.godwill.themis.data.db.PromptTokenRow("a".repeat(32), key, 11, 0))
        }
        assertNull(runBlocking { h.repository.resolveLabelToken("NOT-A-TOKEN") })
        assertNull(runBlocking { h.repository.resolveLabelToken("A".repeat(32)) })
        assertEquals(key, runBlocking { h.repository.resolveLabelToken("a".repeat(32)) }?.value)
    }

    @Test
    fun `the memory reads an alias as its entry, latest answer last, and a cleared person answer as none`() {
        seed()
        val shop = keysOf("EXAMPLE SHOP").first()
        val traders = keysOf("EXAMPLE TRADERS").single()
        // An earlier key of the shop's entry.
        val alias = codes.godwill.themis.data.db.LedgerEntryAliasRow(txKey = shop.value, aliasKey = "airtel:TEST0000077")
        val viaAlias = categoryMemory(listOf(CategoryEditRow(1, "airtel:TEST0000077", "food.groceries", 1)), emptyList(), emptyList(), emptyList(), listOf(alias))
        assertEquals(mapOf(shop to CategoryTree.of("food.groceries")), viaAlias.entries)

        val ordered = categoryMemory(
            listOf(CategoryEditRow(1, shop.value, "food.groceries", 1), CategoryEditRow(2, traders.value, "shopping.clothes", 2), CategoryEditRow(3, shop.value, "home.rent", 3)),
            emptyList(), emptyList(), emptyList(),
        )
        assertEquals(listOf(traders, shop), ordered.entries.keys.toList(), "in the order of each entry's latest answer")
        assertEquals(CategoryTree.of("home.rent"), ordered.entries[shop])

        val person = "p:jane example|700000004"
        val cleared = categoryMemory(
            emptyList(), emptyList(),
            listOf(
                codes.godwill.themis.data.db.PersonAnswerRow(1, person, "OUT", "ALWAYS_THIS", "home.rent", 1),
                codes.godwill.themis.data.db.PersonAnswerRow(2, person, "OUT", "ALWAYS_THIS", null, 2),
            ),
            emptyList(),
        )
        assertTrue(cleared.people.isEmpty(), "\"always this\" with no category is no answer")
    }

    @Test
    fun `history slack and the late rule decide which entries are new enough to prompt`() {
        seed()
        val e = entries().first()
        val at = e.occurredAtMs
        val hour = 60 * 60_000L
        // Seen on the first scan (at the baseline): within the hour of slack it is asked about, beyond it not.
        assertTrue(PromptRules.notifiable(e, at + 30 * 60_000L, at + 30 * 60_000L))
        assertFalse(PromptRules.notifiable(e, at + 2 * hour, at + 2 * hour))
        // Seen on a later scan: asked about, unless seen more than a day after it happened.
        assertTrue(PromptRules.notifiable(e, at + 2 * hour, at))
        assertTrue(PromptRules.notifiable(e, at + 24 * hour, at))
        assertFalse(PromptRules.notifiable(e, at + 24 * hour + 1, at))
        assertEquals(hour, PromptRules.HISTORY_SLACK_MS)
    }

    @Test
    fun `an insight's entries whose rows cannot be found are counted as missing, never dropped silently`() {
        seed()
        runBlocking { h.repository.answerCategory(keysOf("EXAMPLE SHOP").first(), CategoryTree.of("food.groceries"), null, null) }
        val all = runBlocking { h.repository.insights(february).first() }
        val ui = codes.godwill.themis.ui.model.InsightUiMapper.map(all, emptyList(), rowOf = { null }, subjectName = { null })
        val groups = ui.figures.values.flatMap { it.groups }
        assertTrue(groups.isNotEmpty())
        assertTrue(groups.any { it.missing > 0 })
        groups.forEach { g -> assertTrue(g.lines.isEmpty()) }
    }
}
