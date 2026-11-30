package codes.godwill.themis.core.categories

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.categories.Fixtures.entry
import codes.godwill.themis.core.categories.Fixtures.id
import codes.godwill.themis.core.categories.Fixtures.key
import codes.godwill.themis.core.engine.Treatment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** One test per rule, and for the order between them. Every value is made up. */
class CategoriserTest {

    private val none = CategoryMemory.EMPTY
    private val jane = CounterpartyId.person("JANE EXAMPLE", "0700000001")!!
    private val janeOut = PersonKey(jane, MoneyDirection.OUT)

    private fun decided(e: codes.godwill.themis.core.engine.LedgerEntry, memory: CategoryMemory = none) =
        categorise(e, memory).let { it.category to it.rule }

    // ------------------------------------------------------------ the tree

    @Test
    fun `the tree is two levels with stable unique IDs`() {
        val ids = CategoryTree.choices.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(16, CategoryTree.groups.size)
        assertEquals(48, CategoryTree.choices.size)
        for (g in CategoryTree.groups) for (c in g.children) assertEquals(g.id, c.id.group)
        for (wanted in listOf(
            "transport.ride_hailing", "entertainment.alcohol", "food.groceries", "food.eating_out", "bills.electricity",
            "bills.airtime_data", "health.pharmacy", "shopping.online", "subscriptions.digital", "people.family",
            "people.friends", "home.rent", "transfers", "fees", "cash", "income.salary", "other",
        )) assertTrue(CategoryTree.contains(CategoryId(wanted)), wanted)
        assertNull(CategoryTree.byId(CategoryId("food")), "a heading with children is not choosable")
    }

    @Test
    fun `every ID of the app's earlier starter list resolves`() {
        val earlier = listOf(
            "food.groceries", "food.eating_out", "transport.ride_hailing", "transport.matatu", "transport.fuel", "home.rent",
            "home.electricity", "home.water", "home.household", "bills.airtime", "bills.subscriptions", "bills.bank_charges",
            "health.pharmacy", "health.medical", "entertainment.alcohol", "entertainment.outings", "entertainment.streaming",
            "shopping.clothes", "shopping.electronics", "people.family", "people.friends", "people.gift", "work.school_fees",
            "work.work_costs", "other.savings", "other.other",
        )
        for (old in earlier) assertNotNull(CategoryTree.resolve(old), old)
        assertEquals(id("bills.electricity"), CategoryTree.resolve("home.electricity"))
        assertEquals(id("fees"), CategoryTree.resolve("bills.bank_charges"))
        assertNull(CategoryTree.resolve("lunch with a client"))
        assertNull(CategoryTree.resolve("food"))
    }

    @Test
    fun `every starter brand and keyword names a category in the tree`() {
        for (b in StarterMap.brands) b.category?.let { assertTrue(CategoryTree.contains(it), b.id) }
        for (rule in StarterMap.keywords) assertTrue(CategoryTree.contains(rule.category))
        assertEquals(StarterMap.brands.size, StarterMap.brands.map { it.id }.toSet().size)
    }

    // ------------------------------------------------------------ (a) the owner's answers

    @Test
    fun `the owner's answer for one transaction wins over everything, by key or alias`() {
        val e = entry("a", treatment = Treatment.TRANSFER, name = "UBER *TRIP")
        assertEquals(id("other") to CategoryRule.OWNER_ENTRY, decided(e, CategoryMemory(entries = mapOf(key("a") to id("other")))))
        val aliased = entry("b", name = "UBER *TRIP", aliases = setOf(key("old")))
        assertEquals(id("other") to CategoryRule.OWNER_ENTRY, decided(aliased, CategoryMemory(entries = mapOf(key("old") to id("other")))))
    }

    @Test
    fun `a remembered merchant applies to every form of its name, before the starter map`() {
        val memory = CategoryMemory(merchants = mapOf(CounterpartyId.merchant("uber") to id("work.work_costs")))
        for (raw in listOf("UBER *TRIP", "UBER * PENDING", "UBER")) {
            assertEquals(id("work.work_costs") to CategoryRule.OWNER_MERCHANT, decided(entry(raw, name = raw), memory))
        }
        val shop = CategoryMemory(merchants = mapOf(CounterpartyId.merchant("example shop") to id("food.groceries")))
        assertEquals(id("food.groceries") to CategoryRule.OWNER_MERCHANT, decided(entry("s", name = "EXAMPLE SHOP WESTLANDS 2"), shop))
    }

    @Test
    fun `a person's always-this answer applies, ask-each-time never does`() {
        val send = entry("p", kind = EventKind.SEND_TO_PERSON, name = "JANE EXAMPLE", number = "0700000001")
        val always = CategoryMemory(people = mapOf(janeOut to PersonAnswer(id("home.rent"), PersonMode.ALWAYS_THIS)))
        assertEquals(id("home.rent") to CategoryRule.OWNER_PERSON, decided(send, always))
        val each = CategoryMemory(people = mapOf(janeOut to PersonAnswer(id("home.rent"), PersonMode.ASK_EACH_TIME)))
        assertEquals(null to CategoryRule.NONE, decided(send, each))
        // The number is compared on its last nine digits, the name in clean words.
        val other = entry("q", kind = EventKind.SEND_TO_PERSON, name = "Jane  Example", number = "+254700000001")
        assertEquals(id("home.rent") to CategoryRule.OWNER_PERSON, decided(other, always))
        // A merchant answer never applies to a person with the same name.
        val merchantOnly = CategoryMemory(merchants = mapOf(CounterpartyId.merchant("jane example") to id("food.groceries")))
        assertEquals(null to CategoryRule.NONE, decided(send, merchantOnly))
    }

    @Test
    fun `people are told from merchants by the shape of the entry`() {
        assertEquals(CounterpartyKind.PERSON, CounterpartyId.of(entry("1", kind = EventKind.SEND_TO_PERSON, name = "JANE EXAMPLE"))?.kind)
        assertEquals(CounterpartyKind.PERSON, CounterpartyId.of(entry("2", kind = EventKind.RECEIPT, name = "JANE EXAMPLE"))?.kind)
        assertEquals(
            CounterpartyKind.PERSON,
            CounterpartyId.of(entry("3", kind = EventKind.ACCOUNT_DEBIT, name = "JANE EXAMPLE", institution = "EXAMPLE BANK"))?.kind,
        )
        assertEquals(
            CounterpartyKind.PERSON,
            CounterpartyId.of(entry("4", kind = EventKind.ACCOUNT_DEBIT, name = "JANE EXAMPLE", number = "254700000002"))?.kind,
        )
        assertEquals(
            CounterpartyKind.MERCHANT,
            CounterpartyId.of(entry("5", kind = EventKind.ACCOUNT_DEBIT, name = "EXAMPLE SHOP", number = "123456"))?.kind,
        )
        assertEquals(CounterpartyKind.MERCHANT, CounterpartyId.of(entry("6", kind = EventKind.PAYMENT, name = "EXAMPLE SHOP"))?.kind)
        assertNull(CounterpartyId.of(entry("7", kind = EventKind.ACCOUNT_DEBIT)))
        assertNull(CounterpartyId.of(entry("8", kind = EventKind.AIRTIME_TOP_UP, number = "0700000003").copy(counterpartyNumber = null)))
    }

    // ------------------------------------------------------------ (b) starter map

    @Test
    fun `well-known brands are categorised with no memory`() {
        val cases = mapOf(
            "UBER *TRIP" to "transport.ride_hailing",
            "BOLT.EU/O/2405" to "transport.ride_hailing",
            "UBER *EATS" to "food.delivery",
            "GLOVO" to "food.delivery",
            "NAIVAS WESTLANDS 2" to "food.groceries",
            "QUICK MART EXAMPLE" to "food.groceries",
            "CARREFOUR EXAMPLE MALL" to "food.groceries",
            "JAVA HOUSE LTD" to "food.eating_out",
            "KFC EXAMPLE" to "food.eating_out",
            "KPLC PREPAID" to "bills.electricity",
            "KENYA POWER" to "bills.electricity",
            "SAFARICOM POSTPAID" to "bills.airtime_data",
            "AIRTEL MONEY" to "bills.airtime_data",
            "ZUKU" to "bills.internet_tv",
            "NETFLIX.COM" to "subscriptions.digital",
            "SPOTIFY" to "subscriptions.digital",
            "GOOGLE *YouTube" to "subscriptions.digital",
            "APPLE.COM/BILL" to "subscriptions.digital",
            "ALIEXPRESS" to "shopping.online",
            "JUMIA" to "shopping.online",
            "GOODLIFE PHARMACY" to "health.pharmacy",
        )
        for ((raw, wanted) in cases) assertEquals(id(wanted) to CategoryRule.STARTER_MAP, decided(entry(raw, name = raw)), raw)
        // A brand printed only as the location still decides.
        assertEquals(id("transport.ride_hailing") to CategoryRule.STARTER_MAP, decided(entry("l", name = null, location = "help.uber.com")))
    }

    @Test
    fun `the starter map and keywords never apply to people`() {
        val send = entry("p", kind = EventKind.SEND_TO_PERSON, name = "NAIVAS EXAMPLE", number = "0700000004")
        assertEquals(null to CategoryRule.NONE, decided(send))
        val bar = entry("q", kind = EventKind.SEND_TO_PERSON, name = "JANE BAR", number = "0700000005")
        assertEquals(null to CategoryRule.NONE, decided(bar))
    }

    // ------------------------------------------------------------ (c) keywords

    @Test
    fun `keywords in the clean name decide`() {
        val cases = mapOf(
            "EXAMPLE WINES AND SPIRITS" to "entertainment.alcohol",
            "EXAMPLE LIQUOR STORE" to "entertainment.alcohol",
            "EXAMPLE BAR AND RESTAURANT" to "food.eating_out",
            "EXAMPLE PUB" to "entertainment.alcohol",
            "EXAMPLE PHARMACY" to "health.pharmacy",
            "EXAMPLE CHEMIST" to "health.pharmacy",
            "EXAMPLE SUPERMARKET" to "food.groceries",
            "EXAMPLE MINI MART" to "food.groceries",
            "EXAMPLE FOOD MART" to "food.groceries",
            "EXAMPLE HOTEL" to "food.eating_out",
            "EXAMPLE RESTAURANT" to "food.eating_out",
            "EXAMPLE CAFE" to "food.eating_out",
            "EXAMPLE PETROL STATION" to "transport.fuel",
            "EXAMPLE HOSPITAL" to "health.medical",
            "EXAMPLE PROPERTIES" to "home.rent",
            "EXAMPLE SCHOOL FEES" to "work.school_fees",
            "EXAMPLE CHURCH" to "people.giving",
            "EXAMPLE SALON" to "shopping.personal_care",
            "EXAMPLE HARDWARE" to "home.repairs",
            "EXCISE DUTY" to "fees",
            "EXAMPLE ATM" to "cash",
        )
        for ((raw, wanted) in cases) assertEquals(id(wanted) to CategoryRule.KEYWORD, decided(entry(raw, name = raw)), raw)
        // Whole words only: "barber" is not "bar", "walmart" is not "mart".
        assertEquals(id("shopping.personal_care"), categorise(entry("b", name = "EXAMPLE BARBER"), none).category)
        assertEquals(null to CategoryRule.NONE, decided(entry("w", name = "EXAMPLEMART")))
    }

    // ------------------------------------------------------------ (d) structure

    @Test
    fun `a transfer is a transfer whatever it is called, and a debt movement is a loan`() {
        val e = entry("t", kind = EventKind.PAYMENT, treatment = Treatment.TRANSFER, name = "NAIVAS")
        val memory = CategoryMemory(merchants = mapOf(CounterpartyId.merchant("naivas") to id("other")))
        assertEquals(id("transfers") to CategoryRule.STRUCTURAL_TRANSFER, decided(e, memory))
        assertEquals(id("finance.loans") to CategoryRule.STRUCTURAL_DEBT, decided(entry("d", treatment = Treatment.DEBT_REPAYMENT)))
    }

    @Test
    fun `airtime and bundles are airtime and data`() {
        assertEquals(
            id("bills.airtime_data") to CategoryRule.STRUCTURAL_AIRTIME,
            decided(entry("a", kind = EventKind.AIRTIME_TOP_UP, number = "0700000006")),
        )
        assertEquals(id("bills.airtime_data") to CategoryRule.STRUCTURAL_AIRTIME, decided(entry("b", kind = EventKind.BUNDLE_PURCHASE)))
    }

    @Test
    fun `a payment that bought electricity is electricity`() {
        assertEquals(
            id("bills.electricity") to CategoryRule.STRUCTURAL_ELECTRICITY,
            decided(entry("e", kind = EventKind.PAYMENT, name = "EXAMPLE PREPAID", energyWh = 12_300)),
        )
    }

    @Test
    fun `a card charge abroad is digital when it reads so, else online shopping`() {
        assertEquals(
            id("subscriptions.digital") to CategoryRule.STRUCTURAL_FOREIGN_DIGITAL,
            decided(entry("d", name = "EXAMPLE APPS", country = "US")),
        )
        assertEquals(
            id("shopping.online") to CategoryRule.STRUCTURAL_FOREIGN_CARD,
            decided(entry("w", name = "EXAMPLE", location = "example.com", country = "IE")),
        )
        assertEquals(
            id("shopping.online") to CategoryRule.STRUCTURAL_FOREIGN_CARD,
            decided(entry("x", name = "EXAMPLE.COM", country = "IE")),
        )
        // Not digital and not a website: a place visited abroad, so the app asks.
        assertEquals(null to CategoryRule.NONE, decided(entry("o", name = "EXAMPLE SHOP", country = "GB")))
        assertEquals(null to CategoryRule.NONE, decided(entry("c", name = "EXAMPLE SHOP", currency = "USD")))
        // A known brand abroad keeps its brand's category; a charge at home is not abroad.
        assertEquals(id("transport.ride_hailing") to CategoryRule.STARTER_MAP, decided(entry("u", name = "UBER *TRIP", country = "NL")))
        assertEquals(null to CategoryRule.NONE, decided(entry("k", name = "EXAMPLE SHOP", country = "KE")))
    }

    @Test
    fun `nothing applies to an unknown merchant or a new person`() {
        assertEquals(null to CategoryRule.NONE, decided(entry("u", kind = EventKind.PAYMENT, name = "EXAMPLE SHOP")))
        assertEquals(null to CategoryRule.NONE, decided(entry("p", kind = EventKind.SEND_TO_PERSON, name = "JANE EXAMPLE", number = "0700000001")))
        assertEquals(null to CategoryRule.NONE, decided(entry("n", kind = EventKind.ACCOUNT_DEBIT)))
    }

    // ------------------------------------------------------------ suggestions

    @Test
    fun `suggestions come from memory frequency, then the rule, then defaults`() {
        val shop = CounterpartyId.merchant("example shop")
        val memory = CategoryMemory(
            history = mapOf(shop to mapOf(id("home.household") to 2, id("food.groceries") to 5)),
        )
        assertEquals(
            listOf(id("food.groceries"), id("home.household"), id("food.eating_out")),
            categorise(entry("s", name = "EXAMPLE SHOP"), memory).suggestions.take(3),
        )
        // The rule's answer comes before the defaults.
        assertEquals(
            listOf(id("health.pharmacy"), id("food.groceries"), id("food.eating_out")),
            categorise(entry("p", name = "EXAMPLE PHARMACY"), none).suggestions.take(3),
        )
        // A person and money in get their own defaults; transfers and fees are never offered. "People"
        // comes first: the data shows a person, not a relationship (the app keeps only what is on offer).
        assertEquals(
            listOf(CategoryTree.PEOPLE, id("people.family"), id("people.friends")),
            categorise(entry("q", kind = EventKind.SEND_TO_PERSON, name = "JANE EXAMPLE"), none).suggestions.take(3),
        )
        assertEquals(
            listOf(id("income.from_people"), id("income.salary"), id("income.business")),
            categorise(entry("r", kind = EventKind.RECEIPT, treatment = Treatment.INCOME, name = "JANE EXAMPLE"), none).suggestions.take(3),
        )
        val t = categorise(entry("t", treatment = Treatment.TRANSFER), none)
        assertTrue(t.suggestions.size >= 3)
        assertEquals(t.suggestions.distinct(), t.suggestions, "each once")
        assertFalse(id("transfers") in t.suggestions)
    }

    @Test
    fun `the plain function gives the same category`() {
        val f = categoryOf(none)
        assertEquals(id("transport.ride_hailing"), f(entry("u", name = "UBER *TRIP")))
        assertNull(f(entry("x", name = "EXAMPLE SHOP")))
    }

    // ------------------------------------------------------------ privacy

    @Test
    fun `nothing that holds a name prints it`() {
        val e = entry("p", kind = EventKind.SEND_TO_PERSON, name = "JANE EXAMPLE", number = "0700000001")
        val memory = CategoryMemory(
            merchants = mapOf(CounterpartyId.merchant("example shop") to id("food.groceries")),
            people = mapOf(janeOut to PersonAnswer(id("people.family"), PersonMode.ALWAYS_THIS)),
            history = mapOf(jane to mapOf(id("people.family") to 1)),
        )
        val result = categorise(e, memory)
        val plan = firstRunPlan(listOf(entry("s", name = "EXAMPLE SHOP")), CategoryMemory.EMPTY)
        val prompt = prompts(listOf(entry("s", name = "EXAMPLE SHOP")), CategoryMemory.EMPTY, PromptHistory(), Fixtures.T0 + 60 * Fixtures.MINUTE, { null })
        val printed = listOf(
            jane.toString(), CounterpartyId.merchant("example shop").toString(), memory.toString(), result.toString(),
            plan.toString(), plan.groups.toString(), prompt.toString(), PromptHistory(setOf(jane)).toString(),
            janeOut.toString(), PromptHistory(people = setOf(janeOut)).toString(),
        ).joinToString(" ").lowercase()
        for (secret in listOf("jane", "example", "0700000001", "700000001")) assertFalse(secret in printed, secret)
    }
}
