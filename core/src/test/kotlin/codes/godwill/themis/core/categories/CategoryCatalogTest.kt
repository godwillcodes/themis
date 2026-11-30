package codes.godwill.themis.core.categories

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.categories.Fixtures.entry
import codes.godwill.themis.core.categories.Fixtures.id
import codes.godwill.themis.core.categories.Fixtures.key
import codes.godwill.themis.core.engine.Treatment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The offered list is worked out from the ledger alone. Every entry is synthetic. */
class CategoryCatalogTest {

    private fun evidence(vararg entries: codes.godwill.themis.core.engine.LedgerEntry, memory: CategoryMemory = CategoryMemory.EMPTY) =
        CategoryCatalog.evidence(entries.toList(), memory)

    @Test
    fun `an empty ledger offers nothing`() {
        val catalog = CategoryCatalog.inEvidence(emptyList(), CategoryMemory.EMPTY, OwnCategorySet.EMPTY)
        assertTrue(catalog.groups.isEmpty())
        assertTrue(catalog.parents.isEmpty())
    }

    @Test
    fun `a starter-map brand offers its category, nothing else in its group`() {
        val ids = evidence(entry("a", name = "NAIVAS WESTGATE"))
        assertEquals(setOf(id("food.groceries")), ids)
    }

    @Test
    fun `the owner's rule holds - a liquor store is Alcohol and Uber is Ride-hailing, when they are in the data`() {
        val ids = evidence(entry("a", name = "EXAMPLE WINES AND SPIRITS"), entry("b", name = "UBER TRIP", country = "KE"))
        assertTrue(id("entertainment.alcohol") in ids, "alcohol")
        assertTrue(id("transport.ride_hailing") in ids, "ride-hailing")
        assertFalse(id("transport.matatu") in ids)
    }

    @Test
    fun `a keyword offers its category`() {
        assertEquals(setOf(id("home.repairs")), evidence(entry("a", name = "EXAMPLE HARDWARE")))
    }

    @Test
    fun `an unknown merchant offers nothing`() {
        assertTrue(evidence(entry("a", name = "EXAMPLE ENTERPRISES")).isEmpty())
    }

    @Test
    fun `structural rules - airtime, electricity, transfers, fees and loans`() {
        val ids = evidence(
            entry("air", kind = EventKind.AIRTIME_TOP_UP),
            entry("kplc", kind = EventKind.PAYMENT, name = "EXAMPLE PAYBILL", energyWh = 10_000),
            entry("tr", kind = EventKind.ACCOUNT_DEBIT, treatment = Treatment.TRANSFER),
            entry("fee", kind = EventKind.PAYMENT, name = "EXAMPLE ENTERPRISES", fee = 15),
            entry("loan", kind = EventKind.ACCOUNT_DEBIT, treatment = Treatment.DEBT_REPAYMENT),
        )
        assertEquals(
            setOf(CategoryTree.AIRTIME_DATA, CategoryTree.ELECTRICITY, CategoryTree.TRANSFERS, CategoryTree.FEES, CategoryTree.LOANS),
            ids,
        )
    }

    @Test
    fun `a probable transfer offers Transfers, a zero fee does not offer Fees`() {
        val ids = evidence(
            entry("p", kind = EventKind.ACCOUNT_DEBIT, treatment = Treatment.PROBABLE_TRANSFER),
            entry("z", kind = EventKind.PAYMENT, name = "EXAMPLE ENTERPRISES", fee = 0),
        )
        assertEquals(setOf(CategoryTree.TRANSFERS), ids)
    }

    @Test
    fun `cash comes only from an ATM in the data`() {
        assertEquals(setOf(CategoryTree.CASH), evidence(entry("atm", name = "EXAMPLE BANK ATM")))
        assertFalse(CategoryTree.CASH in evidence(entry("a", name = "NAIVAS")))
    }

    @Test
    fun `money to a person offers the People heading, not Family, Friends or Gift`() {
        val ids = evidence(entry("s", kind = EventKind.SEND_TO_PERSON, name = "JANE EXAMPLE", number = "0700000001"))
        assertEquals(setOf(CategoryTree.PEOPLE), ids)
        val catalog = CategoryCatalog.build(ids, OwnCategorySet.EMPTY)
        val people = catalog.groups.single()
        assertEquals("people", people.id?.value)
        assertEquals(listOf("people"), people.choices.map { it.id.value })
    }

    @Test
    fun `money from a person offers From people only when it counts as income`() {
        val income = entry("r", kind = EventKind.RECEIPT, treatment = Treatment.INCOME, name = "JANE EXAMPLE", number = "0700000002")
        assertEquals(setOf(CategoryTree.FROM_PEOPLE), evidence(income))
        val transfer = entry("t", kind = EventKind.RECEIPT, treatment = Treatment.TRANSFER, name = "JANE EXAMPLE", number = "0700000002")
        assertEquals(setOf(CategoryTree.TRANSFERS), evidence(transfer))
        // Salary, business income and other income are never invented.
        assertFalse(id("income.salary") in evidence(income))
        assertFalse(id("income.other") in evidence(income))
    }

    @Test
    fun `Other is not offered as an invented category, but is once the owner has used it`() {
        val shop = entry("a", name = "EXAMPLE ENTERPRISES")
        assertFalse(CategoryTree.OTHER in evidence(shop))
        val memory = CategoryMemory(entries = mapOf(key("a") to CategoryTree.OTHER))
        assertTrue(CategoryTree.OTHER in evidence(shop, memory = memory))
    }

    @Test
    fun `every category the owner has used is offered, even with no entry carrying it now`() {
        val memory = CategoryMemory(
            entries = mapOf(key("gone") to id("people.family")),
            merchants = mapOf(CounterpartyId.merchant("example shop") to id("shopping.clothes")),
            people = mapOf(
                PersonKey(CounterpartyId.person("JANE EXAMPLE", "0700000003")!!, MoneyDirection.OUT) to
                    PersonAnswer(id("people.friends"), PersonMode.ALWAYS_THIS),
            ),
            history = mapOf(CounterpartyId.merchant("example cafe") to mapOf(id("food.eating_out") to 2)),
        )
        val ids = CategoryCatalog.evidence(emptyList(), memory, used = listOf(id("work.courses")))
        assertEquals(
            setOf(id("people.family"), id("shopping.clothes"), id("people.friends"), id("food.eating_out"), id("work.courses")),
            ids,
        )
    }

    @Test
    fun `an answer the owner gave for a merchant is evidence through the categoriser too`() {
        val shop = entry("a", name = "EXAMPLE ENTERPRISES")
        val memory = CategoryMemory(merchants = mapOf(CounterpartyId.merchant("example enterprises") to id("home.household")))
        assertTrue(id("home.household") in evidence(shop, memory = memory))
    }

    @Test
    fun `groups and choices follow the generic list's order, whatever the ledger's order`() {
        val entries = listOf(
            entry("1", name = "EXAMPLE HARDWARE"),
            entry("2", kind = EventKind.AIRTIME_TOP_UP),
            entry("3", name = "NAIVAS"),
            entry("4", name = "JAVA HOUSE"),
            entry("5", kind = EventKind.SEND_TO_PERSON, name = "JANE EXAMPLE", number = "0700000004"),
        )
        val a = CategoryCatalog.inEvidence(entries, CategoryMemory.EMPTY, OwnCategorySet.EMPTY)
        val b = CategoryCatalog.inEvidence(entries.reversed(), CategoryMemory.EMPTY, OwnCategorySet.EMPTY)
        val order = a.groups.map { g -> g.id?.value to g.choices.map { it.id.value } }
        assertEquals(order, b.groups.map { g -> g.id?.value to g.choices.map { it.id.value } })
        assertEquals(
            listOf(
                "food" to listOf("food.groceries", "food.eating_out"),
                "home" to listOf("home.repairs"),
                "bills" to listOf("bills.airtime_data"),
                "people" to listOf("people"),
            ),
            order,
        )
    }

    @Test
    fun `the People heading comes before its children, which appear once used`() {
        val catalog = CategoryCatalog.build(setOf(CategoryTree.PEOPLE, id("people.giving"), id("people.family")), OwnCategorySet.EMPTY)
        assertEquals(listOf("people", "people.family", "people.giving"), catalog.groups.single().choices.map { it.id.value })
    }

    @Test
    fun `own categories are always offered, under their parent after the built-in ones, or alone at the end`() {
        val own = OwnCategories.fold(
            listOf(
                OwnCategoryEdit("own_aaaaaaaaaa", "Side hustle stock", 2),
                OwnCategoryEdit("food.own_bbbbbbbbbb", "Office lunches", 1),
                OwnCategoryEdit("transport.own_cccccccccc", "Boda rides", 3),
            ),
        )
        val catalog = CategoryCatalog.build(setOf(id("food.groceries")), own)
        assertEquals(
            listOf(
                "food" to listOf("food.groceries", "food.own_bbbbbbbbbb"),
                "transport" to listOf("transport.own_cccccccccc"),
                null to listOf("own_aaaaaaaaaa"),
            ),
            catalog.groups.map { g -> g.id?.value to g.choices.map { it.id.value } },
        )
        assertTrue(catalog.groups.last().choices.all { it.isOwn })
        // Parents: groups with children that are on offer.
        assertEquals(listOf("food", "transport"), catalog.parents.map { it.id?.value })
    }

    @Test
    fun `a group without children is never a parent`() {
        val catalog = CategoryCatalog.build(setOf(CategoryTree.TRANSFERS, CategoryTree.CASH, id("food.groceries")), OwnCategorySet.EMPTY)
        assertEquals(listOf("food"), catalog.parents.map { it.id?.value })
    }

    @Test
    fun `offered keeps suggestions on offer only, in order`() {
        val catalog = CategoryCatalog.build(setOf(id("food.groceries"), CategoryTree.PEOPLE), OwnCategorySet.EMPTY)
        assertEquals(
            listOf(CategoryTree.PEOPLE, id("food.groceries")),
            catalog.offered(listOf(id("people.family"), CategoryTree.PEOPLE, id("people.gift"), id("food.groceries"))),
        )
    }

    @Test
    fun `suggestions are kept to what is on offer before they are cut short, so defaults never crowd out what the data shows`() {
        val ledger = listOf(
            entry("air", kind = EventKind.AIRTIME_TOP_UP),
            entry("hw", name = "EXAMPLE HARDWARE"),
            entry("x", name = "EXAMPLE ENTERPRISES"),
            entry("web", name = "EXAMPLESHOP.COM", country = "US"),
        )
        val catalog = CategoryCatalog.inEvidence(ledger, CategoryMemory.EMPTY, OwnCategorySet.EMPTY)
        assertTrue(id("shopping.online") in catalog, "a card charge at a website abroad")
        val offered = catalog.offered(categorise(ledger[2], CategoryMemory.EMPTY).suggestions)
        // Online shopping is the fourth merchant default; the three before it are not in the data.
        assertEquals(listOf(id("shopping.online")), offered)
        assertTrue(offered.all { it in catalog })
    }

    @Test
    fun `toString never prints a name`() {
        val own = OwnCategories.fold(listOf(OwnCategoryEdit("own_aaaaaaaaaa", "Secret thing", 1)))
        val catalog = CategoryCatalog.build(emptySet(), own)
        val printed = listOf(catalog.toString(), catalog.groups.toString(), own.toString(), own.active.toString(), OwnCategoryEdit("own_aaaaaaaaaa", "Secret thing", 1).toString())
        printed.forEach { assertFalse("Secret" in it, it) }
    }

    @Test
    fun `labels whose category is no longer offered still categorise exactly as before`() {
        // "Other" and "Family" are not offered for this ledger, yet an entry labelled with them keeps its label.
        val shop = entry("a", name = "EXAMPLE ENTERPRISES")
        val send = entry("s", kind = EventKind.SEND_TO_PERSON, name = "JANE EXAMPLE", number = "0700000005")
        val memory = CategoryMemory(entries = mapOf(key("a") to CategoryTree.OTHER, key("s") to id("people.family")))
        assertEquals(CategoryTree.OTHER, categorise(shop, memory).category)
        assertEquals(id("people.family"), categorise(send, memory).category)
    }
}
