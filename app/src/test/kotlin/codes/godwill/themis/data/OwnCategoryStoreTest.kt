package codes.godwill.themis.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.categories.CategoryId
import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.core.categories.OwnCategories
import codes.godwill.themis.core.categories.OwnCategorySet
import codes.godwill.themis.core.insights.Dimension
import codes.godwill.themis.core.insights.InsightValue
import codes.godwill.themis.data.db.CategoryEditRow
import codes.godwill.themis.data.db.categoryMemory
import codes.godwill.themis.data.db.load
import codes.godwill.themis.export.ImportResult
import codes.godwill.themis.export.LabelBackup
import codes.godwill.themis.ingest.ScanResult
import codes.godwill.themis.ingest.ScanTrigger
import codes.godwill.themis.testing.Fixtures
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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.time.YearMonth
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The owner's own categories over a real database: what is offered, making, renaming and
 * deleting, how they count, and the label backup. Synthetic messages and names only.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class OwnCategoryStoreTest {

    private lateinit var h: Harness
    private val t0 = Fixtures.at(2026, 2, 1, 13, 0)
    private val february = YearMonth.of(2026, 2)
    private val passphrase = "correct horse battery staple"
    private val food = CategoryId("food")
    private val groceries = CategoryTree.of("food.groceries")

    @Before
    fun setUp() {
        Harness.grantSms()
        h = Harness()
        h.clock.now = LocalDateTime.of(2026, 2, 20, 12, 0).atZone(NAIROBI).toInstant().toEpochMilli()
        listOf(
            airtelPay(11, "EXAMPLE SHOP", 450, 2000, day = 1),
            airtelPay(12, "EXAMPLE SHOP", 300, 1700, day = 2),
            airtelPay(13, "NAIVAS", 200, 1500, day = 3),
            airtelSend(4, 500, 1000, day = 4),
        ).forEachIndexed { i, body -> h.provider.add("AirtelMoney", body, t0 + i * 86_400_000L) }
        scan(h)
    }

    @After
    fun tearDown() = h.close()

    private fun scan(on: Harness) = runBlocking { on.ingestor.scan(ScanTrigger.MANUAL) }.also { assertEquals(ScanResult.Kind.OK, it.kind) }
    private fun keys(on: Harness, name: String): List<TransactionKey> =
        runBlocking { on.database.ledger().load() }.entries.filter { it.counterpartyName == name }.map { it.key }
    private fun store(on: Harness = h) = on.graph.categories
    private fun create(name: String, parent: CategoryId?, on: Harness = h): CategoryId =
        assertIs<CategoryStore.OwnResult.Done>(runBlocking { on.repository.createOwnCategory(name, parent) }).id
    private fun categoryOf(key: TransactionKey, on: Harness = h): CategoryId? = runBlocking { on.repository.categoryFor(key).first() }.category
    private fun own(on: Harness = h): OwnCategorySet = runBlocking { store(on).currentOwn() }
    private fun topTotal(group: String): Long? = runBlocking { h.repository.insights(february).first() }
        .whereItGoes.groups[Dimension.TOP_CATEGORY].orEmpty().firstOrNull { it.group == group }?.current?.total?.minorUnits

    @Test
    fun `the picker is offered only what the data shows - a known brand and a person, nothing invented`() {
        val catalog = runBlocking { h.repository.catalog().first() }
        assertEquals(setOf(groceries, CategoryTree.PEOPLE), catalog.ids)
        for (invented in listOf("people.family", "people.friends", "people.gift", "other", "income.salary", "food.eating_out")) {
            assertFalse(CategoryId(invented) in catalog, invented)
        }
        // The parents a new category can go under are the offered groups with children.
        assertEquals(listOf("food", "people"), catalog.parents.map { it.id?.value })
    }

    @Test
    fun `an own category is made, chosen, offered under its parent, and counts in its parent's total`() {
        val foodBefore = topTotal("food")
        val lunches = create("  Office   lunches ", food)
        assertTrue(OwnCategories.isOwn(lunches))
        assertEquals(food, lunches.group)
        assertEquals("Office lunches", own().byId(lunches)?.name)

        val shop = keys(h, "EXAMPLE SHOP")
        runBlocking { h.repository.answerCategory(shop.first(), lunches, null, null) }
        shop.forEach { assertEquals(lunches, categoryOf(it)) }
        val catalog = runBlocking { h.repository.catalog().first() }
        assertEquals(listOf("food.groceries", lunches.value), catalog.groups.first { it.id == food }.choices.map { it.id.value })

        // Arithmetic in code: the food group now holds NAIVAS (200) and both shop payments (450 + 300).
        assertEquals(20_000L, foodBefore)
        assertEquals(95_000L, topTotal("food"))
        assertEquals("Office lunches", h.repository.subjectName(InsightValue.Subject(Dimension.LEAF_CATEGORY, lunches.value)))
    }

    @Test
    fun `the AI digest names own categories under their parent group or on their own`() {
        val underFood = create("Work lunches", food)
        val alone = create("Side hustle", null)
        val names = runBlocking { h.repository.digestCategoryNames() }
        val a = names.naming(underFood.value)!!
        assertEquals(listOf("Work lunches", "food", "Food"), listOf(a.name, a.groupId, a.groupName))
        val b = names.naming(alone.value)!!
        assertEquals(listOf("Side hustle", alone.value, "Side hustle"), listOf(b.name, b.groupId, b.groupName))
        // Built-in names are unchanged, and an unknown ID names nothing.
        assertEquals("Groceries", names.naming(groceries.value)!!.name)
        assertNull(names.naming("food.own_zzzzzzzzzz"))
    }

    @Test
    fun `an own category on its own is its own line in the totals`() {
        val stock = create("Shop stock", null)
        assertEquals(stock, stock.group)
        runBlocking { h.repository.answerCategory(keys(h, "EXAMPLE SHOP").first(), stock, null, null) }
        assertEquals(75_000L, topTotal(stock.value))
        assertEquals("Shop stock", h.repository.subjectName(InsightValue.Subject(Dimension.TOP_CATEGORY, stock.value)))
        val catalog = runBlocking { h.repository.catalog().first() }
        assertEquals(listOf(stock), catalog.groups.last().choices.map { it.id })
        assertNull(catalog.groups.last().id)
    }

    @Test
    fun `names are checked - empty, too long, control characters, taken by a built-in or another own category`() {
        create("Boda rides", null)
        fun refused(name: String, parent: CategoryId? = null) =
            assertIs<CategoryStore.OwnResult.Refused>(runBlocking { h.repository.createOwnCategory(name, parent) }).problem
        assertEquals(OwnCategories.NameProblem.EMPTY, refused("   "))
        assertEquals(OwnCategories.NameProblem.TOO_LONG, refused("x".repeat(31)))
        assertEquals(OwnCategories.NameProblem.CONTROL_CHARACTERS, refused("Rent\u0000"))
        assertEquals(OwnCategories.NameProblem.TAKEN, refused("GROCERIES"))
        assertEquals(OwnCategories.NameProblem.TAKEN, refused("boda rides"))
        // A group without children cannot hold one.
        assertNull(refused("Bank costs", CategoryId("fees")))
        assertEquals(1, own().active.size)
        // A category that is not choosable is refused as an answer.
        assertFailsWith<IllegalArgumentException> {
            runBlocking { h.repository.answerCategory(keys(h, "NAIVAS").single(), CategoryId("own_zzzzzzzzzz"), null, null) }
        }
    }

    @Test
    fun `a rename keeps the ID and every label`() {
        val id = create("Lunch", food)
        val shop = keys(h, "EXAMPLE SHOP")
        runBlocking { h.repository.answerCategory(shop.first(), id, null, null) }
        assertIs<CategoryStore.OwnResult.Done>(runBlocking { h.repository.renameOwnCategory(id, "Office lunches") })
        assertEquals("Office lunches", own().byId(id)?.name)
        shop.forEach { assertEquals(id, categoryOf(it)) }
        // Renaming to its own name in another case is fine; to a built-in name is not.
        assertIs<CategoryStore.OwnResult.Done>(runBlocking { h.repository.renameOwnCategory(id, "OFFICE LUNCHES") })
        assertIs<CategoryStore.OwnResult.Refused>(runBlocking { h.repository.renameOwnCategory(id, "Eating out") })
    }

    @Test
    fun `deleting moves every label to the chosen category, merchant, person and single entry alike`() {
        val id = create("Mine", null)
        val shop = keys(h, "EXAMPLE SHOP")
        val jane = keys(h, "JANE EXAMPLE").single()
        val naivas = keys(h, "NAIVAS").single()
        runBlocking {
            h.repository.answerCategory(shop.first(), id, null, null)
            h.repository.answerCategory(jane, id, codes.godwill.themis.core.categories.PersonMode.ALWAYS_THIS, null)
            h.database.edits().insert(CategoryEditRow(txKey = naivas.value, category = id.value, madeAtMs = h.clock.now))
        }
        listOf(shop.first(), jane, naivas).forEach { assertEquals(id, categoryOf(it)) }
        assertTrue(runBlocking { h.repository.deleteOwnCategory(id, groceries) })
        (shop + jane + naivas).forEach { assertEquals(groceries, categoryOf(it)) }
        assertTrue(own().active.isEmpty())
        assertTrue(id in own().known, "a deleted ID stays known, so it is never reused")
        assertFalse(id in runBlocking { h.repository.catalog().first() })
    }

    @Test
    fun `deleting can leave its payments unlabelled, and nothing is overwritten - only added`() {
        val id = create("Mine", null)
        val shop = keys(h, "EXAMPLE SHOP")
        runBlocking { h.repository.answerCategory(shop.first(), id, null, null) }
        val merchantRows = runBlocking { h.database.memory().allMerchants() }.size
        assertTrue(runBlocking { h.repository.deleteOwnCategory(id, null) })
        shop.forEach { assertNull(categoryOf(it)) }
        assertEquals(merchantRows + 1, runBlocking { h.database.memory().allMerchants() }.size, "a clearing row is added")
        // A deleted category can no longer be chosen, and deleting it again does nothing.
        assertFailsWith<IllegalArgumentException> { runBlocking { h.repository.answerCategory(shop.first(), id, null, null) } }
        assertFalse(runBlocking { h.repository.deleteOwnCategory(id, null) })
    }

    @Test
    fun `deleting refuses a move to itself or to something that is not a category`() {
        val id = create("Mine", null)
        assertFalse(runBlocking { h.repository.deleteOwnCategory(id, id) })
        assertFalse(runBlocking { h.repository.deleteOwnCategory(id, CategoryId("own_zzzzzzzzzz")) })
        assertFalse(runBlocking { h.repository.deleteOwnCategory(id, CategoryId("food")) })
        assertEquals(listOf(id), own().active.map { it.id })
    }

    @Test
    fun `a later answer for the same entry is never overwritten by a delete`() {
        // The latest answer is groceries; an older one was the own category. Deleting moves nothing.
        val id = create("Mine", null)
        val naivas = keys(h, "NAIVAS").single()
        runBlocking {
            h.database.edits().insert(CategoryEditRow(txKey = naivas.value, category = id.value, madeAtMs = 1))
            h.database.edits().insert(CategoryEditRow(txKey = naivas.value, category = groceries.value, madeAtMs = 2))
        }
        val before = runBlocking { h.database.edits().allCategories() }.size
        assertTrue(runBlocking { h.repository.deleteOwnCategory(id, null) })
        assertEquals(before, runBlocking { h.database.edits().allCategories() }.size)
        assertEquals(groceries, categoryOf(naivas))
    }

    @Test
    fun `an answer under an earlier key of an entry counts as that entry's, so a newer answer under its key is kept`() {
        val id = create("Mine", null)
        val naivas = keys(h, "NAIVAS").single()
        val earlier = TransactionKey.ofAirtelId("TEST0000077").value
        h.database.openHelper.writableDatabase.execSQL("INSERT INTO ledger_entry_aliases (tx_key, alias_key) VALUES ('${naivas.value}', '$earlier')")
        runBlocking {
            h.database.edits().insert(CategoryEditRow(txKey = earlier, category = id.value, madeAtMs = 1))
            h.database.edits().insert(CategoryEditRow(txKey = naivas.value, category = groceries.value, madeAtMs = 2))
        }
        assertEquals(groceries, categoryOf(naivas))
        val before = runBlocking { h.database.edits().allCategories() }.size
        assertTrue(runBlocking { h.repository.deleteOwnCategory(id, null) })
        assertEquals(before, runBlocking { h.database.edits().allCategories() }.size, "nothing added for an entry whose latest answer is not the category")
        assertEquals(groceries, categoryOf(naivas))
    }

    @Test
    fun `an answer under an earlier key that is the entry's latest is moved`() {
        val id = create("Mine", null)
        val naivas = keys(h, "NAIVAS").single()
        val earlier = TransactionKey.ofAirtelId("TEST0000078").value
        h.database.openHelper.writableDatabase.execSQL("INSERT INTO ledger_entry_aliases (tx_key, alias_key) VALUES ('${naivas.value}', '$earlier')")
        runBlocking {
            h.database.edits().insert(CategoryEditRow(txKey = naivas.value, category = groceries.value, madeAtMs = 1))
            h.database.edits().insert(CategoryEditRow(txKey = earlier, category = id.value, madeAtMs = 2))
        }
        assertEquals(id, categoryOf(naivas))
        assertTrue(runBlocking { h.repository.deleteOwnCategory(id, CategoryTree.of("food.eating_out")) })
        assertEquals(CategoryTree.of("food.eating_out"), categoryOf(naivas))
    }

    @Test
    fun `a delete moves a person's answer in its own direction only, and keeps ask each time`() {
        val id = create("Mine", null)
        val person = "p:jane example|700000004"
        runBlocking {
            val m = h.database.memory()
            m.insert(codes.godwill.themis.data.db.PersonAnswerRow(person = person, direction = "OUT", mode = "ALWAYS_THIS", category = id.value, madeAtMs = 1))
            m.insert(codes.godwill.themis.data.db.PersonAnswerRow(person = person, direction = "IN", mode = "ALWAYS_THIS", category = CategoryTree.FROM_PEOPLE.value, madeAtMs = 2))
            m.insert(codes.godwill.themis.data.db.PersonAnswerRow(person = "p:john example|700000005", direction = "OUT", mode = "ASK_EACH_TIME", category = id.value, madeAtMs = 3))
        }
        assertTrue(runBlocking { h.repository.deleteOwnCategory(id, CategoryTree.PEOPLE) })
        val latest = runBlocking { h.database.memory().allPeople() }.groupBy { it.person to it.direction }.mapValues { it.value.last() }
        assertEquals(CategoryTree.PEOPLE.value, latest.getValue(person to "OUT").category)
        assertEquals("ALWAYS_THIS", latest.getValue(person to "OUT").mode)
        assertEquals(CategoryTree.FROM_PEOPLE.value, latest.getValue(person to "IN").category, "the other direction is untouched")
        assertEquals(1, runBlocking { h.database.memory().allPeople() }.count { it.person == person && it.direction == "IN" }, "no row added for money in")
        val john = latest.getValue("p:john example|700000005" to "OUT")
        assertEquals("ASK_EACH_TIME", john.mode, "ask each time stays ask each time")
        assertEquals(CategoryTree.PEOPLE.value, john.category)
    }

    @Test
    fun `labels made before own categories existed resolve and total exactly as before`() {
        // Earlier IDs, "Other", Family and text that is no category: stored as the app stored them before.
        val shop = keys(h, "EXAMPLE SHOP")
        val jane = keys(h, "JANE EXAMPLE").single()
        val naivas = keys(h, "NAIVAS").single()
        val rows = listOf(
            CategoryEditRow(txKey = shop[0].value, category = "other.other", madeAtMs = 1),
            CategoryEditRow(txKey = shop[1].value, category = "home.electricity", madeAtMs = 1),
            CategoryEditRow(txKey = jane.value, category = "people.family", madeAtMs = 1),
            CategoryEditRow(txKey = naivas.value, category = "Lunch money", madeAtMs = 1),
        )
        runBlocking { rows.forEach { h.database.edits().insert(it) } }
        // The memory is what the categoriser reads; with no own categories it is exactly the tree's reading.
        val withOwn = categoryMemory(rows, emptyList(), emptyList(), emptyList(), emptyList(), OwnCategorySet.EMPTY)
        assertEquals(
            mapOf(shop[0] to CategoryTree.OTHER, shop[1] to CategoryTree.of("bills.electricity"), jane to CategoryTree.of("people.family")),
            withOwn.entries,
        )
        assertEquals(CategoryTree.OTHER, categoryOf(shop[0]))
        assertEquals(CategoryTree.of("bills.electricity"), categoryOf(shop[1]))
        assertEquals(CategoryTree.of("people.family"), categoryOf(jane))
        // Text that is no category is left out, as before: the starter map decides NAIVAS.
        assertEquals(groceries, categoryOf(naivas))
        // Totals by group, worked out by hand from the synthetic amounts.
        assertEquals(45_000L, topTotal("other"))
        assertEquals(30_000L, topTotal("bills"))
        assertEquals(50_000L, topTotal("people"))
        assertEquals(20_000L, topTotal("food"))
        // An own category made now changes none of them.
        create("Boda rides", null)
        assertEquals(listOf(45_000L, 30_000L, 50_000L, 20_000L), listOf("other", "bills", "people", "food").map { topTotal(it) })
    }

    // ---- Backup ----------------------------------------------------------------------------------

    private fun export(on: Harness = h): ByteArray =
        ByteArrayOutputStream().also { runBlocking { on.repository.exportLabels(it, passphrase.toCharArray()) } }.toByteArray()

    private fun import(on: Harness, bytes: ByteArray): ImportResult =
        runBlocking { on.repository.importLabels(ByteArrayInputStream(bytes), passphrase.toCharArray()) }

    private fun reinstall(): Harness = Harness(context = h.context, provider = h.provider, clock = h.clock, secrets = h.graph.secrets)

    @Test
    fun `a backup carries own categories, their renames and their labels, and restores them`() {
        val id = create("Lunch", food)
        val gone = create("Gone soon", null)
        runBlocking {
            h.repository.answerCategory(keys(h, "EXAMPLE SHOP").first(), id, null, null)
            h.repository.renameOwnCategory(id, "Office lunches")
            h.repository.deleteOwnCategory(gone, null)
        }
        val file = export()
        assertFalse(String(file, Charsets.ISO_8859_1).contains("Office lunches"), "the name is only inside the encryption")
        val fresh = reinstall()
        try {
            scan(fresh)
            assertIs<ImportResult.Imported>(import(fresh, file))
            val restored = own(fresh)
            assertEquals(listOf(id to "Office lunches"), restored.active.map { it.id to it.name })
            assertTrue(gone in restored.known, "a deleted ID stays known after a restore")
            keys(fresh, "EXAMPLE SHOP").forEach { assertEquals(id, categoryOf(it, fresh)) }
            assertEquals(runBlocking { store().currentMemory() }, runBlocking { store(fresh).currentMemory() })
            // Importing again adds nothing.
            val again = assertIs<ImportResult.Imported>(import(fresh, file))
            assertEquals(0, again.added)
        } finally {
            fresh.close()
        }
    }

    @Test
    fun `restoring an older backup never undoes a newer rename here`() {
        val id = create("Lunch", food)
        val file = export()
        h.clock.now += 60_000
        runBlocking { h.repository.renameOwnCategory(id, "Office lunches") }
        assertIs<ImportResult.Imported>(import(h, file))
        assertEquals("Office lunches", own().byId(id)?.name)
    }

    @Test
    fun `a backup in the old format, without own categories, still restores`() {
        val naivas = keys(h, "NAIVAS").single()
        val v2 = """{"format":"themis-labels","version":2,"exported_at_ms":1,
            "edit_category":[{"tx_key":"${naivas.value}","category":"food.eating_out","at":1}]}"""
        val sealed = LabelBackup.seal(v2.toByteArray(), passphrase.toCharArray(), LabelBackup.ITERATIONS, java.security.SecureRandom())
        assertEquals(ImportResult.Imported(1, 0), import(h, sealed))
        assertEquals(CategoryTree.of("food.eating_out"), categoryOf(naivas))
        assertTrue(own().active.isEmpty())
    }

    @Test
    fun `a backup with a malformed own category writes nothing`() {
        for (row in listOf(
            """{"category_id":"food.groceries","name":"Not mine","at":1}""",
            """{"category_id":"fees.own_aaaaaaaaaa","name":"Under fees","at":1}""",
            """{"category_id":"own_aaaaaaaaaa","name":"Bad\u0007","at":1}""",
            """{"category_id":"own_aaaaaaaaaa","name":"${"x".repeat(31)}","at":1}""",
        )) {
            val json = """{"format":"themis-labels","version":3,"own_category":[$row]}"""
            val sealed = LabelBackup.seal(json.toByteArray(), passphrase.toCharArray(), LabelBackup.ITERATIONS, java.security.SecureRandom())
            assertEquals(ImportResult.NotALabelFile, import(h, sealed), row)
        }
        assertTrue(runBlocking { h.database.memory().allOwnCategories() }.isEmpty())
    }

    @Test
    fun `an own category alone is the owner's own data, so a backup with another secret is refused`() {
        val fresh = Harness(context = h.context, provider = h.provider, clock = h.clock)
        try {
            scan(fresh)
            val file = export()
            create("Mine", null, on = fresh)
            assertEquals(ImportResult.DifferentInstall, import(fresh, file))
            assertEquals(1, runBlocking { fresh.database.memory().allOwnCategories() }.size, "nothing written")
        } finally {
            fresh.close()
        }
    }
}
