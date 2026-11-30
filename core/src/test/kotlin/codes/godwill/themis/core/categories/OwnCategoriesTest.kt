package codes.godwill.themis.core.categories

import codes.godwill.themis.core.categories.OwnCategories.NameProblem
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OwnCategoriesTest {

    private fun id(v: String) = CategoryId(v)

    @Test
    fun `a new ID fits the category pattern, under its parent or alone`() {
        val random = Random(1)
        val alone = OwnCategories.newId(null, emptySet()) { random.nextInt(it) }
        val food = OwnCategories.newId(id("food"), emptySet()) { random.nextInt(it) }
        assertTrue(Regex("own_[a-z0-9]{10}").matches(alone.value), alone.value)
        assertTrue(Regex("food\\.own_[a-z0-9]{10}").matches(food.value), food.value)
        assertEquals(id("food"), food.group)
        assertEquals(alone, alone.group)
        assertTrue(OwnCategories.isOwn(alone) && OwnCategories.isOwn(food))
    }

    @Test
    fun `no built-in ID or group is an own ID, and none can be made to look like one`() {
        for (c in CategoryTree.choices + CategoryTree.headingChoices) assertFalse(OwnCategories.isOwn(c.id), c.id.value)
        for (g in CategoryTree.groups) assertFalse(OwnCategories.isOwn(g.id), g.id.value)
        // An own ID is never resolved as a built-in one.
        val random = Random(2)
        repeat(500) {
            val own = OwnCategories.newId(null, emptySet()) { random.nextInt(it) }
            assertNull(CategoryTree.resolve(own.value))
            assertFalse(CategoryTree.contains(own))
        }
    }

    @Test
    fun `a new ID is never one already known, even with the same suffix under another parent`() {
        // A source that repeats the same suffix twice, then moves on.
        val sequence = ArrayDeque(List(10) { 0 } + List(10) { 0 } + List(10) { 1 })
        val taken = setOf(id("food.own_aaaaaaaaaa"))
        val made = OwnCategories.newId(null, taken) { sequence.removeFirst() }
        assertEquals("own_bbbbbbbbbb", made.value)
    }

    @Test
    fun `only a group with children can be a parent`() {
        assertTrue(OwnCategories.parentAllowed(id("food")))
        assertTrue(OwnCategories.parentAllowed(id("people")))
        for (g in listOf("transfers", "fees", "cash", "other", "nothing")) assertFalse(OwnCategories.parentAllowed(id(g)), g)
        assertFailsWith<IllegalArgumentException> { OwnCategories.newId(id("fees"), emptySet()) { 0 } }
    }

    @Test
    fun `names - trimmed, 1 to 30 characters, no control characters, unique ignoring case and accents`() {
        assertEquals(NameProblem.EMPTY, OwnCategories.problem("   "))
        assertEquals(NameProblem.EMPTY, OwnCategories.problem(""))
        assertNull(OwnCategories.problem("a"))
        assertNull(OwnCategories.problem("x".repeat(30)))
        assertEquals(NameProblem.TOO_LONG, OwnCategories.problem("x".repeat(31)))
        assertNull(OwnCategories.problem("  ${"x".repeat(30)}  "))
        // Code points, not UTF-16 units: 30 emoji are 30 characters.
        assertNull(OwnCategories.problem("🚕".repeat(30)))
        assertEquals(NameProblem.CONTROL_CHARACTERS, OwnCategories.problem("Rent\u0007"))
        assertEquals(NameProblem.CONTROL_CHARACTERS, OwnCategories.problem("Rent‮evil"))
        assertEquals(NameProblem.CONTROL_CHARACTERS, OwnCategories.problem("a​b"))
        assertEquals("Boda rides", OwnCategories.clean("  Boda \n  rides "))
        val taken = OwnCategories.takenNames(OwnCategorySet.EMPTY)
        assertEquals(NameProblem.TAKEN, OwnCategories.problem("groceries", taken))
        assertEquals(NameProblem.TAKEN, OwnCategories.problem("  FOOD ", taken))
        assertEquals(NameProblem.TAKEN, OwnCategories.problem("people", taken))
        assertNull(OwnCategories.problem("Boda rides", taken))
        assertEquals(NameProblem.TAKEN, OwnCategories.problem("cafe", listOf("Café")))
    }

    @Test
    fun `taken names include the owner's categories except the one being renamed`() {
        val own = OwnCategories.fold(listOf(OwnCategoryEdit("own_aaaaaaaaaa", "Boda rides", 1)))
        assertEquals(NameProblem.TAKEN, OwnCategories.problem("boda RIDES", OwnCategories.takenNames(own)))
        assertNull(OwnCategories.problem("boda RIDES", OwnCategories.takenNames(own, except = id("own_aaaaaaaaaa"))))
    }

    @Test
    fun `fold - the latest edit wins, a rename keeps the ID and the made time, a delete removes it but keeps the ID known`() {
        val set = OwnCategories.fold(
            listOf(
                OwnCategoryEdit("food.own_aaaaaaaaaa", "Lunch", 10),
                OwnCategoryEdit("own_bbbbbbbbbb", "Chama extras", 20),
                OwnCategoryEdit("food.own_aaaaaaaaaa", "Office lunches", 30),
                OwnCategoryEdit("own_bbbbbbbbbb", null, 40),
                OwnCategoryEdit("own_cccccccccc", "Gym", 5),
            ),
        )
        assertEquals(listOf("own_cccccccccc", "food.own_aaaaaaaaaa"), set.active.map { it.id.value })
        val lunch = set.byId(id("food.own_aaaaaaaaaa"))!!
        assertEquals("Office lunches", lunch.name)
        assertEquals(10L, lunch.madeAtMs)
        assertEquals(id("food"), lunch.parent)
        assertNull(set.active.first().parent)
        assertTrue(id("own_bbbbbbbbbb") in set.known)
        assertFalse(id("own_bbbbbbbbbb") in set)
        assertNull(set.resolve("own_bbbbbbbbbb"))
        assertEquals(id("food.own_aaaaaaaaaa"), set.resolve("food.own_aaaaaaaaaa"))
        // Built-in and earlier IDs still resolve through the tree.
        assertEquals(CategoryTree.of("bills.electricity"), set.resolve("home.electricity"))
        assertEquals(CategoryTree.PEOPLE, set.resolve("people"))
        assertNull(set.resolve("Not an id"))
    }

    @Test
    fun `fold skips malformed edits and names that are not allowed`() {
        val set = OwnCategories.fold(
            listOf(
                OwnCategoryEdit("food.groceries", "Not mine", 1),
                OwnCategoryEdit("fees.own_aaaaaaaaaa", "Under fees", 1),
                OwnCategoryEdit("Own_bbbbbbbbbb", "Bad case", 1),
                OwnCategoryEdit("own_cccccccccc", "\u0000", 1),
                OwnCategoryEdit("own_dddddddddd", "Fine", 1),
            ),
        )
        // A stored name that breaks the rules never drops the category: its labels must keep resolving.
        assertEquals(listOf("own_cccccccccc" to OwnCategories.UNNAMED, "own_dddddddddd" to "Fine"), set.active.map { it.id.value to it.name })
    }

    @Test
    fun `an invalid later name keeps the last good one, an invalid first name is cleaned, only a null name deletes`() {
        val kept = OwnCategories.fold(listOf(OwnCategoryEdit("food.own_abcdefghij", "Gym", 1), OwnCategoryEdit("food.own_abcdefghij", "   ", 2)))
        assertEquals(listOf("Gym"), kept.active.map { it.name })
        val long = OwnCategories.fold(listOf(OwnCategoryEdit("own_abcdefghij", "x".repeat(40), 1)))
        assertEquals(listOf("x".repeat(30)), long.active.map { it.name })
        assertEquals(id("own_abcdefghij"), long.resolve("own_abcdefghij"))
        val dirty = OwnCategories.fold(listOf(OwnCategoryEdit("own_abcdefghij", "Gy\u200Bm\u0007", 1)))
        assertEquals(listOf("Gym"), dirty.active.map { it.name })
        val gone = OwnCategories.fold(listOf(OwnCategoryEdit("own_abcdefghij", "Gym", 1), OwnCategoryEdit("own_abcdefghij", null, 2)))
        assertTrue(gone.active.isEmpty())
    }

    @Test
    fun `spacing, supplementary format characters and lone surrogates cannot slip past the name rules`() {
        val taken = OwnCategories.takenNames(OwnCategorySet.EMPTY)
        assertEquals(NameProblem.TAKEN, OwnCategories.problem("Eating  out", taken))
        assertEquals(NameProblem.TAKEN, OwnCategories.problem("Eating\u2003out", taken))
        assertEquals(NameProblem.TAKEN, OwnCategories.problem("Eating\u00A0 out", taken))
        assertEquals(NameProblem.CONTROL_CHARACTERS, OwnCategories.problem("Gym\uDB40\uDC01"))
        assertEquals(NameProblem.CONTROL_CHARACTERS, OwnCategories.problem("Gym\uD800"))
        assertEquals(NameProblem.CONTROL_CHARACTERS, OwnCategories.problem("Gym\uE000"))
        assertEquals("Boda rides", OwnCategories.clean("\u2003Boda\u00A0\u00A0rides\u3000"))
    }

    @Test
    fun `an own category is only ever made with an own ID`() {
        assertFailsWith<IllegalArgumentException> { OwnCategory(CategoryTree.of("food.groceries"), "x", 0) }
        assertFailsWith<IllegalArgumentException> { OwnCategory(id("food"), "x", 0) }
    }

    @Test
    fun `choosable - built-in choices, the People heading, and active own categories`() {
        val set = OwnCategories.fold(listOf(OwnCategoryEdit("own_aaaaaaaaaa", "Mine", 1)))
        assertTrue(set.choosable(CategoryTree.of("food.groceries")))
        assertTrue(set.choosable(CategoryTree.PEOPLE))
        assertTrue(set.choosable(id("own_aaaaaaaaaa")))
        assertFalse(set.choosable(id("food")))
        assertFalse(set.choosable(id("own_zzzzzzzzzz")))
    }

    @Test
    fun `two IDs made from a real random source differ`() {
        val random = java.security.SecureRandom()
        val a = OwnCategories.newId(null, emptySet()) { random.nextInt(it) }
        val b = OwnCategories.newId(null, setOf(a)) { random.nextInt(it) }
        assertNotEquals(a, b)
    }
}
