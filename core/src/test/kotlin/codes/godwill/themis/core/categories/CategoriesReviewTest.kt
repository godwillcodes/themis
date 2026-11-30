package codes.godwill.themis.core.categories

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.categories.Fixtures.MINUTE
import codes.godwill.themis.core.categories.Fixtures.T0
import codes.godwill.themis.core.categories.Fixtures.entry
import codes.godwill.themis.core.categories.Fixtures.id
import codes.godwill.themis.core.categories.Fixtures.key
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Cases where a plausible rule gives the wrong answer: late delivery, ordinary words that are
 * also brands, keywords that misfire, merchants merged by the normaliser, places abroad, and
 * people in two directions. Every value is made up.
 */
class CategoriesReviewTest {

    private val none = CategoryMemory.EMPTY
    private val hour = 60 * MINUTE
    private val unseen: (TransactionKey) -> Long? = { null }

    private fun decided(e: LedgerEntry, memory: CategoryMemory = none) = categorise(e, memory).let { it.category to it.rule }
    private fun categoryOfName(raw: String) = categorise(entry(raw, name = raw), none).category
    private fun identity(raw: String?, location: String? = null) = MerchantNormaliser.identity(raw, location)

    // ------------------------------------------------------------ the wait, from first seen

    @Test
    fun `the wait counts from when the app first saw the entry, not from the printed time`() {
        val e = entry("late", kind = EventKind.PAYMENT, name = "EXAMPLE SHOP", at = T0)
        val seen: (TransactionKey) -> Long? = { if (it == key("late")) T0 + 30 * MINUTE else null }
        val now = T0 + 31 * MINUTE
        assertEquals(AskDecision.WAIT_FOR_SECOND_MESSAGE, shouldAsk(e, categorise(e, none), none, PromptHistory(), now, seen))
        assertEquals(T0 + 40 * MINUTE, prompts(listOf(e), none, PromptHistory(), now, seen).nextCheckAtMs)
        assertEquals(AskDecision.ASK, shouldAsk(e, categorise(e, none), none, PromptHistory(), T0 + 40 * MINUTE, seen))
        // Nothing recorded: the printed time is used.
        assertEquals(AskDecision.ASK, shouldAsk(e, categorise(e, none), none, PromptHistory(), now, unseen))
    }

    @Test
    fun `the latest first-seen time over the key and its aliases counts`() {
        val e = entry("merged", kind = EventKind.PAYMENT, name = "EXAMPLE SHOP", at = T0, aliases = setOf(key("half")))
        val seen: (TransactionKey) -> Long? = { if (it == key("half")) T0 + hour else if (it == key("merged")) T0 + 5 * MINUTE else null }
        assertEquals(T0 + hour, seenAtMs(e, seen))
        assertEquals(AskDecision.WAIT_FOR_SECOND_MESSAGE, shouldAsk(e, categorise(e, none), none, PromptHistory(), T0 + hour + MINUTE, seen))
        // A first-seen time before the printed one never shortens the wait.
        assertEquals(T0, seenAtMs(e) { T0 - hour })
    }

    @Test
    fun `an unnamed generic till payment waits for its named half, up to two hours`() {
        // Only the generic Airtel till message: an Airtel Money payment with no name and no account.
        val generic = entry("g", kind = EventKind.PAYMENT, name = null, at = T0)
        assertTrue(isUnnamedGenericTill(generic))
        val seen: (TransactionKey) -> Long? = { T0 }
        fun at(now: Long) = shouldAsk(generic, categorise(generic, none), none, PromptHistory(), now, seen)
        assertEquals(AskDecision.WAIT_FOR_SECOND_MESSAGE, at(T0 + 11 * MINUTE))
        assertEquals(AskDecision.WAIT_FOR_SECOND_MESSAGE, at(T0 + hour))
        assertEquals(AskDecision.ASK, at(T0 + 2 * hour + MINUTE))
        assertEquals(T0 + 2 * hour, prompts(listOf(generic), none, PromptHistory(), T0 + hour, seen).nextCheckAtMs)
        val asked = prompts(listOf(generic), none, PromptHistory(), T0 + 2 * hour + MINUTE, seen).prompts.single()
        assertNull(asked.counterparty)
        // The list is no longer cut to three in the core; the app keeps what is on offer, then shows three.
        assertTrue(asked.suggestions.size >= 3)
        // Named, or a bank debit with no name, is not held.
        assertFalse(isUnnamedGenericTill(entry("n", kind = EventKind.PAYMENT, name = "EXAMPLE SHOP")))
        assertFalse(isUnnamedGenericTill(entry("b", kind = EventKind.ACCOUNT_DEBIT)))
        assertFalse(isUnnamedGenericTill(entry("r", kind = EventKind.PAYMENT, reference = "ACC1")))
    }

    // ------------------------------------------------------------ brands that are ordinary words

    @Test
    fun `an ordinary word that is also a brand never names a different merchant`() {
        val cases = mapOf(
            "BOLT AND NUT HARDWARE" to "home.repairs",
            "APPLE CITY RESTAURANT" to "food.eating_out",
            "JUBILEE BAKERY" to "food.eating_out",
            "AMAZON BEAUTY SALON" to "shopping.personal_care",
            "NOTION BOUTIQUE" to "shopping.clothes",
            "AAR HOSPITAL" to "health.medical",
            "AGA KHAN ACADEMY" to "work.school_fees",
            "SUBWAY TAILORS" to null,
            "GOOGLE ADS EXAMPLE" to null,
            "KENCHIC EXAMPLE ROAD" to null,
        )
        for ((raw, wanted) in cases) {
            val r = categorise(entry(raw, name = raw), none)
            assertEquals(wanted?.let(::id), r.category, raw)
            assertFalse(r.rule == CategoryRule.STARTER_MAP, raw)
        }
        // The brands themselves still match, with the words they are printed with.
        for ((raw, wanted) in mapOf(
            "BOLT" to "transport.ride_hailing", "BOLT.EU/O/2405" to "transport.ride_hailing", "APPLE.COM/BILL" to "subscriptions.digital",
            "AMAZON MKTPLACE" to "shopping.online", "JUBILEE INSURANCE" to "health.insurance", "NOTION" to "subscriptions.software",
            "SUBWAY" to "food.eating_out", "GOOGLE *YouTube" to "subscriptions.digital",
        )) assertEquals(id(wanted) to CategoryRule.STARTER_MAP, decided(entry(raw, name = raw)), raw)
    }

    @Test
    fun `every brand that is an ordinary word matches only exactly`() {
        for (word in StarterMap.WORD_BRANDS) {
            assertTrue(StarterMap.brands.any { word in it.exactAliases }, word)
            assertTrue(StarterMap.brands.none { b -> b.aliases.any { it.replace(" ", "") == word } }, word)
        }
        // A one-word brand ID is either exact-only or a coined name.
        val coined = StarterMap.brands.filter { ' ' !in it.id && it.id in it.aliases }.map { it.id }.toSet()
        assertTrue(coined.none { it in StarterMap.WORD_BRANDS })
    }

    @Test
    fun `a keyword of a different group after a brand means ask`() {
        assertEquals(null to CategoryRule.NONE, decided(entry("t", name = "TOTALENERGIES CAFE")))
        assertEquals("totalenergies cafe", identity("TOTALENERGIES CAFE"))
        assertEquals(null to CategoryRule.NONE, decided(entry("n", name = "NAIVAS PHARMACY")))
        // Same group is fine.
        assertEquals(id("food.groceries") to CategoryRule.STARTER_MAP, decided(entry("s", name = "NAIVAS SUPERMARKET")))
        assertEquals(id("bills.internet_tv") to CategoryRule.STARTER_MAP, decided(entry("f", name = "SAFARICOM HOME FIBRE")))
    }

    // ------------------------------------------------------------ keywords that misfire

    @Test
    fun `keywords that misfire alone need company or are gone`() {
        val cases = mapOf(
            "JUICE BAR" to null,
            "SALAD BAR" to null,
            "SPORTS BAR" to null,
            "JKIA AIRPORT LOUNGE" to null,
            "SERENA HOTEL LOUNGE" to "food.eating_out",
            "FURNITURE MART" to "home.household",
            "PHONE MART LTD" to "shopping.electronics",
            "AVIS CAR RENTAL" to "transport.travel",
            "SKY RENTALS CARS" to "transport.travel",
            "EXAMPLE HOUSE RENTALS" to "home.rent",
            "EXAMPLE RENTALS" to null,
            "KERINGET WATER" to null,
            "WATER PARK" to null,
            "EXAMPLE WATER AND SEWERAGE COMPANY" to "bills.water",
            "MOMBASA WATER" to "bills.water",
            "KITCHEN APPLIANCES" to "home.household",
            "MAMA EXAMPLE KITCHEN FOODS" to "food.eating_out",
            "EXAMPLE KITCHEN" to null,
            "EXAMPLE MART" to null,
            "EXAMPLE MINI MART" to "food.groceries",
            "EXAMPLE WINES AND SPIRITS BAR" to "entertainment.alcohol",
        )
        for ((raw, wanted) in cases) assertEquals(wanted?.let(::id), categoryOfName(raw), raw)
    }

    @Test
    fun `a two-word keyword needs both words`() {
        assertNull(StarterMap.keywordCategory("example cooking class"))
        assertNull(StarterMap.keywordCategory("example car sales"))
        assertNull(StarterMap.keywordCategory("example service"))
        assertEquals(id("home.gas"), StarterMap.keywordCategory("example cooking gas"))
        assertEquals(null to CategoryRule.NONE, decided(entry("c", name = "EXAMPLE COOKING CLASS")))
    }

    @Test
    fun `a fee keyword on spending is the fees category`() {
        val e = entry("f", name = "EXAMPLE SERVICE CHARGES", treatment = Treatment.SPENDING)
        assertEquals(CategoryTree.FEES to CategoryRule.KEYWORD, decided(e))
        assertEquals(CategoryTree.FEES, categoryOfName("EXAMPLE LATE PAYMENT FEE"))
    }

    // ------------------------------------------------------------ the normaliser keeps merchants apart

    @Test
    fun `a tail is kept when dropping it would leave one generic word`() {
        assertEquals("text book centre", identity("TEXT BOOK CENTRE"))
        assertEquals(id("work.courses") to CategoryRule.STARTER_MAP, decided(entry("t", name = "TEXT BOOK CENTRE")))
        assertEquals("text book centre", identity("TEXT BOOK CENTRE LTD"))
        val cafes = listOf("CAFE KAREN", "CAFE KILIMANI", "CAFE DE PARIS").map { identity(it) }
        assertEquals(3, cafes.toSet().size, "three different cafes")
        assertEquals("cafe karen", identity("CAFE KAREN"))
        assertNotEquals(identity("STUDIO 54"), identity("STUDIO 7"))
        assertNotEquals(identity("AREA 51 LOUNGE"), identity("AREA 52 LOUNGE"))
        // Branches of one merchant are still one.
        assertEquals(identity("EXAMPLE SHOP WESTLANDS 2"), identity("EXAMPLE SHOP KAREN"))
        assertEquals("naivas", identity("NAIVAS 2"))
    }

    @Test
    fun `merchant is a leading noise word`() {
        assertEquals("jumia", identity("MERCHANT JUMIA"))
        assertEquals("aliexpress", identity("MERCHANT aliexpress"))
        assertEquals(id("shopping.online"), categoryOfName("MERCHANT aliexpress"))
        assertEquals("example merchant", identity("EXAMPLE MERCHANT"))
    }

    @Test
    fun `websites, processor codes and accented names`() {
        assertEquals("trip", identity("trip.com"))
        assertEquals("trip", identity("TRIP.COM TRIP"))
        assertEquals("uber", identity("UBER TRIP"))
        val a = "PP*" + "1234" + "CODE"
        val b = "PP*" + "5678" + "CODE"
        assertEquals(identity(a), identity(b))
        assertEquals("pp", identity(a))
        assertEquals("aws", identity("aws.amazon.com"))
        assertEquals(id("subscriptions.software") to CategoryRule.STARTER_MAP, decided(entry("w", name = "aws.amazon.com")))
        assertEquals("amazon", identity("amazon.com"))
        assertEquals(CounterpartyId.person("JOSE EXAMPLE", "0700000001"), CounterpartyId.person("JOSÉ EXAMPLE", "0700000001"))
        assertEquals("p:jose example|", CounterpartyId.person("José Example", null)?.value)
    }

    @Test
    fun `a website location decides when the name is no brand`() {
        assertEquals("uber", identity("EXAMPLE", "help.uber.com"))
        assertEquals(id("transport.ride_hailing") to CategoryRule.STARTER_MAP, decided(entry("l", name = "EXAMPLE", location = "help.uber.com")))
        assertEquals("example", identity("EXAMPLE", "NAIROBI"))
    }

    // ------------------------------------------------------------ abroad

    @Test
    fun `a place visited abroad is asked about, a website abroad is online shopping`() {
        assertEquals(null to CategoryRule.NONE, decided(entry("s", name = "SPEKE RESORT", location = "Kampala", country = "UG")))
        assertEquals(
            id("shopping.online") to CategoryRule.STRUCTURAL_FOREIGN_CARD,
            decided(entry("w", name = "EXAMPLE STORE", location = "www.example.com", country = "GB")),
        )
        assertEquals(id("subscriptions.digital") to CategoryRule.STRUCTURAL_FOREIGN_DIGITAL, decided(entry("d", name = "EXAMPLE APPS", country = "US")))
    }

    // ------------------------------------------------------------ people, by direction

    @Test
    fun `an always-this answer for money to a person never applies to money from them`() {
        val jane = CounterpartyId.person("JANE EXAMPLE", "0700000001")!!
        val out = PersonKey(jane, MoneyDirection.OUT)
        val memory = CategoryMemory(people = mapOf(out to PersonAnswer(id("home.rent"), PersonMode.ALWAYS_THIS)))
        val send = entry("s", kind = EventKind.SEND_TO_PERSON, name = "JANE EXAMPLE", number = "0700000001")
        val receipt = entry("r", kind = EventKind.RECEIPT, treatment = Treatment.INCOME, name = "JANE EXAMPLE", number = "0700000001")
        assertEquals(id("home.rent") to CategoryRule.OWNER_PERSON, decided(send, memory))
        assertEquals(null to CategoryRule.NONE, decided(receipt, memory))
        val asked = PromptHistory(people = setOf(out))
        val later = T0 + hour
        assertEquals(AskDecision.ASK, shouldAsk(receipt, categorise(receipt, memory), memory, asked, later, unseen))
        val prompt = prompts(listOf(receipt), memory, asked, later, unseen).prompts.single()
        assertEquals(PersonKey(jane, MoneyDirection.IN), prompt.person)
        assertTrue(prompt.asksPersonMode)
        assertEquals(id("income.from_people"), prompt.suggestions.first())
        // Asked about money in, a second receipt waits; a send is still known.
        val askedBoth = PromptHistory(people = setOf(out, PersonKey(jane, MoneyDirection.IN)))
        assertEquals(AskDecision.ALREADY_ASKED_COUNTERPARTY, shouldAsk(receipt, categorise(receipt, memory), memory, askedBoth, later, unseen))
        assertEquals(AskDecision.ALREADY_KNOWN, shouldAsk(send, categorise(send, memory), memory, askedBoth, later, unseen))
    }

    @Test
    fun `a person printed with and without a number is one identity when unambiguous`() {
        val numbered = CounterpartyId.person("JANE EXAMPLE", "0700000001")!!
        val nameOnly = CounterpartyId.person("JANE EXAMPLE", null)!!
        val out = PersonKey(numbered, MoneyDirection.OUT)
        val memory = CategoryMemory(people = mapOf(out to PersonAnswer(id("people.family"), PersonMode.ALWAYS_THIS)))
        // A template that prints no number finds the numbered answer, and the other way round.
        val noNumber = entry("a", kind = EventKind.SEND_TO_PERSON, name = "Jane Example")
        assertEquals(id("people.family") to CategoryRule.OWNER_PERSON, decided(noNumber, memory))
        assertEquals(numbered, categorise(noNumber, memory).counterparty)
        val nameMemory = CategoryMemory(people = mapOf(PersonKey(nameOnly, MoneyDirection.OUT) to PersonAnswer(id("people.family"), PersonMode.ALWAYS_THIS)))
        val withNumber = entry("b", kind = EventKind.SEND_TO_PERSON, name = "JANE EXAMPLE", number = "0700000001")
        assertEquals(id("people.family") to CategoryRule.OWNER_PERSON, decided(withNumber, nameMemory))
        // Two Janes with different numbers: a name-only entry joins neither, and numbers never join.
        val other = CounterpartyId.person("JANE EXAMPLE", "0700000002")!!
        val two = CategoryMemory(
            people = mapOf(out to PersonAnswer(id("people.family"), PersonMode.ALWAYS_THIS), PersonKey(other, MoneyDirection.OUT) to PersonAnswer(id("people.friends"), PersonMode.ALWAYS_THIS)),
        )
        assertEquals(null to CategoryRule.NONE, decided(noNumber, two))
        assertEquals(other, other.unifiedWith(listOf(numbered)))
        // Asked about the numbered Jane, the name-only Jane is not asked again.
        val asked = PromptHistory(people = setOf(out))
        assertEquals(AskDecision.ALREADY_ASKED_COUNTERPARTY, shouldAsk(noNumber, categorise(noNumber, none), none, asked, T0 + hour, unseen))
        // And the first-run pass gives one group.
        val plan = firstRunPlan(listOf(noNumber, withNumber), none)
        assertEquals(listOf(numbered), plan.groups.map { it.counterparty })
        assertEquals(listOf(key("a"), key("b")), plan.groups.single().entries)
    }

    @Test
    fun `a seven- or eight-digit bank reference is a merchant, not a person`() {
        for (digits in listOf("1234" + "567", "1234" + "5678")) {
            val e = entry("d$digits", kind = EventKind.ACCOUNT_DEBIT, name = "EXAMPLE SHOP", number = digits)
            assertEquals(CounterpartyKind.MERCHANT, CounterpartyId.of(e)?.kind, "${digits.length} digits")
        }
    }

    // ------------------------------------------------------------ brands that span categories

    @Test
    fun `brands that span several categories ask or are named exactly`() {
        val cases = mapOf(
            "BRITAM" to null,
            "BRITAM UNIT TRUST" to "finance.savings",
            "BRITAM INSURANCE" to "health.insurance",
            "JUBILEE" to "health.insurance",
            "AAR" to null,
            "AAR INSURANCE" to "health.insurance",
            "AGA KHAN" to null,
            "AGA KHAN HOSPITAL" to "health.medical",
            "AGA KHAN UNIVERSITY HOSPITAL" to "health.medical",
            "KENCHIC" to "food.groceries",
            "KENCHIC INN" to "food.eating_out",
            "GOOGLE" to "subscriptions.digital",
            "GOOGLE PLAY" to "subscriptions.digital",
            "GOOGLE CLOUD" to "subscriptions.software",
            "DECATHLON" to "health.fitness",
            "aws.amazon.com" to "subscriptions.software",
            "AMAZON WEB SERVICES" to "subscriptions.software",
            "AMAZON.COM" to "shopping.online",
        )
        for ((raw, wanted) in cases) assertEquals(wanted?.let(::id), categoryOfName(raw), raw)
        // A brand with no category is still one identity.
        assertEquals("britam", identity("BRITAM"))
        assertNull(StarterMap.brand("britam")?.category)
    }
}
