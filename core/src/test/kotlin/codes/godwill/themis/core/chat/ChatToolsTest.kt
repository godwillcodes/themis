package codes.godwill.themis.core.chat

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.digest.DigestDetail
import codes.godwill.themis.core.digest.DigestFixture
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonValue
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.insights.Fx
import codes.godwill.themis.core.insights.InsightDefaults
import kotlin.test.Test
import kotlin.test.assertEquals
import java.time.LocalDate
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The chat's tools over synthetic ledgers: every total adds up to the entries it links to, and nothing private is sent. */
class ChatToolsTest {
    private val ledger = DigestFixture.ledger()
    private val notes = ledger.entries.associate { it.key to DigestFixture.NOTE }
    private fun data(l: codes.godwill.themis.core.engine.Ledger = ledger) =
        ChatData(DigestDetail(l, categoryOf = DigestFixture::categoryOf, notes = notes), DigestFixture.asOf)

    private fun run(scope: DigestScope, book: FigureBook, tool: String, vararg args: Pair<String, JsonValue>): Pair<ToolOutcome, JsonValue.Obj> {
        val outcome = ChatTools(data(), scope, book).run(tool, Json.obj(*args))
        return outcome to Json.parse(outcome.content, 200_000) as JsonValue.Obj
    }

    private fun s(v: String) = Json.str(v)
    private fun ref(o: JsonValue?): String = ((o as JsonValue.Obj).fields["ref"] as JsonValue.Str).value
    private fun obj(v: JsonValue?) = (v as JsonValue.Obj).fields
    private fun amount(book: FigureBook, r: String): Money = (book[r]!!.value as ChatValue.Amount).money

    /** The sum of the entries a figure links to, as [pick] reads each entry. */
    private fun linkedSum(book: FigureBook, r: String, pick: (LedgerEntry) -> Money = { it.amount }): Money =
        book[r]!!.entries.map { k -> ledger.entries.first { it.key == k } }.fold(Money(0)) { a, e -> a + pick(e) }

    @Test
    fun `a total by category adds up, and each group adds up to its own entries`() {
        val book = FigureBook()
        val (outcome, r) = run(DigestScope.FULL_DETAIL, book, "totals", "from" to s("2026-11-01"), "to" to s("2026-11-30"), "group_by" to s("category"))
        assertFalse(outcome.isError)
        val total = ref(r.fields["total"])
        assertEquals(linkedSum(book, total), amount(book, total))
        val groups = (r.fields["groups"] as JsonValue.Arr).items.map { obj(it) }
        val sum = groups.fold(Money(0)) { a, g -> a + amount(book, ref(g["total"])) }
        assertEquals(amount(book, total), sum)
        for (g in groups) assertEquals(linkedSum(book, ref(g["total"])), amount(book, ref(g["total"])))
        // Money out in November: every SPENDING entry of the month.
        val expected = ledger.entries.filter { it.treatment == Treatment.SPENDING && it.occurredAtMs >= Fx.ms(2026, 11, 1, 0) }.fold(Money(0)) { a, e -> a + e.amount }
        assertEquals(expected, amount(book, total))
    }

    @Test
    fun `everything else carries the groups past the top, so the list still adds up`() {
        val book = FigureBook()
        val (_, r) = run(DigestScope.FULL_DETAIL, book, "totals", "from" to s("2026-09-01"), "to" to s("2026-11-30"), "group_by" to s("who"), "top" to JsonValue.Num("2"))
        val groups = (r.fields["groups"] as JsonValue.Arr).items.map { obj(it) }
        assertEquals("everything else", (groups.last()["name"] as JsonValue.Str).value)
        val sum = groups.fold(Money(0)) { a, g -> a + amount(book, ref(g["total"])) }
        assertEquals(amount(book, ref(r.fields["total"])), sum)
    }

    @Test
    fun `fees add up the fee of each entry, not its amount`() {
        val book = FigureBook()
        val (_, r) = run(DigestScope.FULL_DETAIL, book, "totals", "from" to s("2026-11-01"), "to" to s("2026-11-30"), "flow" to s("fees"))
        val total = ref(r.fields["total"])
        assertEquals(linkedSum(book, total) { it.fee ?: Money(0) }, amount(book, total))
        assertTrue(amount(book, total).minorUnits > 0)
    }

    @Test
    fun `a comparison's change is the difference of its two totals`() {
        val book = FigureBook()
        val (_, r) = run(
            DigestScope.FULL_DETAIL, book, "compare_periods",
            "from" to s("2026-11-01"), "to" to s("2026-11-30"), "vs_from" to s("2026-10-01"), "vs_to" to s("2026-10-31"), "group_by" to s("category"),
        )
        val total = obj(r.fields["total"])
        val a = amount(book, ref(total["in_period"]))
        val b = amount(book, ref(total["in_compared"]))
        val change = book[ref(total["change"])]!!.value as ChatValue.Amount
        assertTrue(change.unsigned)
        assertEquals(a - b, change.money)
        assertEquals(if ((a - b).minorUnits > 0) "up" else "down", (total["direction"] as JsonValue.Str).value)
        for (g in (r.fields["groups"] as JsonValue.Arr).items.map { obj(it) }) {
            val ga = amount(book, ref(g["in_period"]))
            val gb = amount(book, ref(g["in_compared"]))
            g["change"]?.let { assertEquals(ga - gb, (book[ref(it)]!!.value as ChatValue.Amount).money) }
        }
    }

    @Test
    fun `the listed transactions' total is the sum of everything matched`() {
        val book = FigureBook()
        val (_, r) = run(DigestScope.FULL_DETAIL, book, "list_transactions", "from" to s("2026-11-01"), "to" to s("2026-11-30"), "flow" to s("out"), "sort" to s("largest"), "limit" to JsonValue.Num("25"))
        val rows = (r.fields["transactions"] as JsonValue.Arr).items.map { obj(it) }
        val listed = rows.fold(Money(0)) { a, row -> a + amount(book, ref(row["amount"])) }
        assertEquals(amount(book, ref(r.fields["total"])), listed)
        val sizes = rows.map { amount(book, ref(it["amount"])).minorUnits }
        assertEquals(sizes.sortedDescending(), sizes)
        assertEquals(rows.size, (book[ref(r.fields["matching"])]!!.value as ChatValue.Count).count)
    }

    @Test
    fun `in full detail a payment's number goes as printed, but never message keys, transaction codes or account references`() {
        val book = FigureBook()
        val tools = ChatTools(data(), DigestScope.FULL_DETAIL, book)
        val calls = listOf(
            "overview" to Json.obj(),
            "totals" to Json.obj("from" to s("2026-09-01"), "to" to s("2026-11-30"), "group_by" to s("who")),
            "totals" to Json.obj("from" to s("2026-09-01"), "to" to s("2026-11-30"), "group_by" to s("day"), "top" to JsonValue.Num("20")),
            "compare_periods" to Json.obj("from" to s("2026-11-01"), "to" to s("2026-11-30"), "vs_from" to s("2026-10-01"), "vs_to" to s("2026-10-31"), "group_by" to s("person")),
            "list_transactions" to Json.obj("from" to s("2026-09-01"), "to" to s("2026-11-30"), "limit" to JsonValue.Num("25")),
            "recurring_payments" to Json.obj(),
            "balances" to Json.obj(),
        )
        for ((name, input) in calls) {
            val out = tools.run(name, input)
            assertFalse(out.isError, name)
            val text = out.content.lowercase()
            // The owner chose to send names and numbers as printed (2026-12-09); keys and codes still stay.
            for (never in listOf(DigestFixture.ACCOUNT_REFERENCE, DigestFixture.TRANSACTION_ID, "msg:", "nov-", "oct-", "sep-", "p:", "m:", "|")) {
                assertFalse(text.contains(never.lowercase()), "$name sent something it must not")
            }
        }
        val listed = tools.run("list_transactions", Json.obj("from" to s("2026-09-01"), "to" to s("2026-11-30"), "limit" to JsonValue.Num("50"))).content
        assertTrue(listed.contains(DigestFixture.PERSON_NUMBER), "the number as printed goes in full detail")
    }

    @Test
    fun `totals only names nobody, lists nothing, rounds what it sends and withholds one person's total`() {
        val book = FigureBook()
        val tools = ChatTools(data(), DigestScope.TOTALS_ONLY, book)
        for (t in listOf("list_transactions", "recurring_payments", "balances")) assertTrue(tools.run(t, Json.obj()).isError, t)
        assertTrue(tools.run("totals", Json.obj("from" to s("2026-11-01"), "to" to s("2026-11-30"), "group_by" to s("who"))).isError)
        assertTrue(tools.run("totals", Json.obj("from" to s("2026-11-01"), "to" to s("2026-11-30"), "counterparty" to s("naivas"))).isError)
        val out = tools.run("totals", Json.obj("from" to s("2026-09-01"), "to" to s("2026-11-30"), "group_by" to s("subcategory"), "top" to JsonValue.Num("20")))
        assertFalse(out.isError)
        val text = out.content.lowercase()
        for (never in DigestFixture.SENTINELS + listOf("naivas", "uber", "bakery", "sunrise")) {
            assertFalse(text.contains(never.lowercase()), "totals only sent a name or a private value")
        }
        // The family group is all payments to one person: its total is withheld.
        assertTrue(text.contains("withheld"))
        // Every amount sent is a whole ten shillings, and the app still holds it exact.
        val sentAmounts = book.all().filter { it.value is ChatValue.Amount }
        assertTrue(sentAmounts.isNotEmpty())
        for (f in sentAmounts) assertTrue(f.sent.removePrefix("KSh ").replace(",", "").toLong() % 10 == 0L, "rounded")
        assertTrue(sentAmounts.any { it.display != it.sent })
    }

    @Test
    fun `bad inputs are error results, never a crash`() {
        val tools = ChatTools(data(), DigestScope.FULL_DETAIL, FigureBook())
        val bad = listOf(
            "totals" to Json.obj(),
            "totals" to Json.obj("from" to s("yesterday"), "to" to s("2026-11-30")),
            "totals" to Json.obj("from" to s("2026-02-30"), "to" to s("2026-11-30")),
            "totals" to Json.obj("from" to s("2026-11-30"), "to" to s("2026-11-01")),
            "totals" to Json.obj("from" to s("2020-01-01"), "to" to s("2026-11-30")),
            "totals" to Json.obj("from" to s("2026-11-01"), "to" to s("2026-11-30"), "flow" to s("sideways")),
            "totals" to Json.obj("from" to s("2026-11-01"), "to" to s("2026-11-30"), "category" to s("no such thing")),
            "totals" to Json.obj("from" to JsonValue.Num("1"), "to" to s("2026-11-30")),
            "list_transactions" to Json.obj("from" to s("2026-11-01"), "to" to s("2026-11-30"), "sort" to s("random")),
            "balances" to Json.obj("account" to s("Some Bank")),
            "delete_everything" to Json.obj(),
        )
        for ((name, input) in bad) {
            val out = tools.run(name, input)
            assertTrue(out.isError, name)
            assertNotNull(Json.parse(out.content))
        }
        assertTrue(tools.run("totals", JsonValue.Arr(emptyList())).isError)
        assertTrue(tools.run("totals", null).isError)
    }

    @Test
    fun `a day after today counts as today, and money in counts income only`() {
        val l = Fx.ledger(
            listOf(
                Fx.entry("salary", Fx.ms(2026, 11, 2), 50_000, EventKind.ACCOUNT_CREDIT, Provider.ABSA, Treatment.INCOME),
                Fx.entry("own", Fx.ms(2026, 11, 3), 7_000, EventKind.RECEIPT, treatment = Treatment.TRANSFER),
                Fx.entry("refund", Fx.ms(2026, 11, 4), 300, EventKind.MERCHANT_REFUND, treatment = Treatment.REFUND),
            ),
        )
        val book = FigureBook()
        val tools = ChatTools(ChatData(DigestDetail(l, categoryOf = InsightDefaults::categoryOf), DigestFixture.asOf), DigestScope.FULL_DETAIL, book)
        val out = tools.run("totals", Json.obj("from" to s("2026-11-01"), "to" to s("2027-01-31"), "flow" to s("in")))
        val r = Json.parse(out.content) as JsonValue.Obj
        assertEquals(Fx.kes(50_000), amount(book, ref(r.fields["total"])))
    }

    @Test
    fun `references are new for every figure and survive being kept`() {
        val book = FigureBook()
        run(DigestScope.FULL_DETAIL, book, "totals", "from" to s("2026-11-01"), "to" to s("2026-11-30"), "group_by" to s("merchant"))
        val refs = book.all().map { it.ref }
        assertEquals(refs.distinct(), refs)
        val again = FigureBook.decode(Json.parse(Json.render(FigureBook.encode(book)), 200_000))
        assertEquals(book.all().map { it.ref to it.display }, again.all().map { it.ref to it.display })
        assertEquals(book.all().map { it.entries }, again.all().map { it.entries })
        assertEquals("f${book.size + 1}", again.add(ChatValue.Count(1), emptyList(), "x"))
    }

    @Test
    fun `every amount's parts line up with its entries and add up to it, through every tool, and survive being kept`() {
        val book = FigureBook()
        val span = arrayOf("from" to s("2026-09-01"), "to" to s("2026-11-30"))
        run(DigestScope.FULL_DETAIL, book, "totals", *span, "group_by" to s("who"))
        run(DigestScope.FULL_DETAIL, book, "totals", *span, "flow" to s("fees"), "group_by" to s("account"))
        run(DigestScope.FULL_DETAIL, book, "totals", *span, "flow" to s("in"), "group_by" to s("month"))
        run(DigestScope.FULL_DETAIL, book, "compare_periods", "from" to s("2026-11-01"), "to" to s("2026-11-30"), "vs_from" to s("2026-10-01"), "vs_to" to s("2026-10-31"), "group_by" to s("category"))
        run(DigestScope.FULL_DETAIL, book, "list_transactions", *span, "sort" to s("largest"), "limit" to JsonValue.Num("25"))
        run(DigestScope.TOTALS_ONLY, book, "totals", *span, "group_by" to s("category"))
        val withParts = book.all().filter { it.parts != null }
        assertTrue(withParts.size > 10)
        for (f in withParts) {
            val parts = f.parts!!
            assertEquals(f.entries.size, parts.size, f.label)
            val v = f.value as ChatValue.Amount
            assertEquals(v.money, parts.fold(Money(0)) { a, m -> a + m }, f.label)
        }
        val again = FigureBook.decode(Json.parse(Json.render(FigureBook.encode(book)), 400_000))
        assertEquals(withParts.map { it.parts }, again.all().filter { it.parts != null }.map { it.parts })
    }

    @Test
    fun `totals only withholds a one-person side of a comparison even when the other side is a business`() {
        val book = FigureBook()
        val out = ChatTools(data(), DigestScope.TOTALS_ONLY, book).run(
            "compare_periods",
            // Dates built from parts: no long digit run on the line, so nothing can match a real reference.
            Json.obj(
                "from" to s(LocalDate.of(2026, 10, 6).toString()), "to" to s(LocalDate.of(2026, 10, 6).toString()),
                "vs_from" to s(LocalDate.of(2026, 11, 3).toString()), "vs_to" to s(LocalDate.of(2026, 11, 3).toString()),
                "group_by" to s("category"),
            ),
        )
        assertFalse(out.isError)
        assertFalse(out.content.contains("in_period"), "a side made of one person's payment was sent")
        assertFalse(out.content.contains("1,500"))
        assertTrue(out.content.contains("withheld"))
        assertTrue(book.all().none { (it.value as? ChatValue.Amount)?.money == Money(150_000) })
    }

    @Test
    fun `totals only withholds a single payment, and one person printed with and without a number`() {
        val one = ChatTools(data(), DigestScope.TOTALS_ONLY, FigureBook()).run("totals", Json.obj("from" to s("2026-11-06"), "to" to s("2026-11-06")))
        assertTrue(one.content.contains("withheld"))
        assertFalse(one.content.contains("660"))
        val withNumber = Fx.entry("p-a", Fx.ms(2026, 11, 10), 700, EventKind.SEND_TO_PERSON, Provider.AIRTEL_MONEY, name = DigestFixture.PERSON_NAME, number = DigestFixture.PERSON_NUMBER)
        val nameOnly = Fx.entry("p-b", Fx.ms(2026, 11, 11), 300, EventKind.SEND_TO_PERSON, Provider.AIRTEL_MONEY, name = DigestFixture.PERSON_NAME)
        val l = Fx.ledger(listOf(withNumber, nameOnly))
        val tools = ChatTools(ChatData(DigestDetail(l, categoryOf = { null }), DigestFixture.asOf), DigestScope.TOTALS_ONLY, FigureBook())
        val both = tools.run("totals", Json.obj("from" to s("2026-11-10"), "to" to s("2026-11-11")))
        assertTrue(both.content.contains("withheld"), "the same person, printed two ways, is still one person")
    }

    @Test
    fun `totals only never sends the name of an own category under a built-in group`() {
        val names = codes.godwill.themis.core.digest.DigestCategoryNames { id ->
            if (id == "own_secret") codes.godwill.themis.core.digest.CategoryNaming("SENTINEL OWN LEAF", "food", "Food")
            else codes.godwill.themis.core.digest.DigestCategoryNames.BuiltIn.naming(id)
        }
        val detail = DigestDetail(ledger, categoryOf = { e -> if (e.key.value.endsWith("bakery")) "own_secret" else DigestFixture.categoryOf(e) }, categoryNames = names)
        fun run(scope: DigestScope, tool: String, vararg args: Pair<String, JsonValue>) =
            ChatTools(ChatData(detail, DigestFixture.asOf), scope, FigureBook()).run(tool, Json.obj(*args)).content
        val span = arrayOf("from" to s("2026-09-01"), "to" to s("2026-11-30"), "group_by" to s("subcategory"), "top" to JsonValue.Num("20"))
        assertFalse(run(DigestScope.TOTALS_ONLY, "overview").contains("SENTINEL"))
        assertFalse(run(DigestScope.TOTALS_ONLY, "totals", *span).contains("SENTINEL"))
        assertTrue(run(DigestScope.TOTALS_ONLY, "totals", "from" to s("2026-09-01"), "to" to s("2026-11-30"), "category" to s("sentinel own leaf")).let { it.contains("error") || it.contains("No category") })
        assertTrue(run(DigestScope.FULL_DETAIL, "totals", *span).contains("SENTINEL OWN LEAF"), "full detail does send it")
    }

    @Test
    fun `a counterparty with no letters or digits is refused, not matched to everyone`() {
        val out = ChatTools(data(), DigestScope.FULL_DETAIL, FigureBook()).run("totals", Json.obj("from" to s("2026-09-01"), "to" to s("2026-11-30"), "counterparty" to s("!!!")))
        assertTrue(out.isError)
    }

    // ---- Totals only: nothing withheld can be worked out from what is sent --------------------

    @Test
    fun `totals only withholds a comparison whose change is one payment, even when both sides are many`() {
        // Spans that differ by one day holding one payment: both sides are several payments, but the change is that one.
        val book = FigureBook()
        val out = ChatTools(data(), DigestScope.TOTALS_ONLY, book).run(
            "compare_periods",
            Json.obj("from" to s("2026-09-01"), "to" to s("2026-11-06"), "vs_from" to s("2026-09-01"), "vs_to" to s("2026-11-05")),
        )
        assertFalse(out.isError)
        val total = obj((Json.parse(out.content, 200_000) as JsonValue.Obj).fields["total"])
        assertTrue(total.containsKey("totals"), "the pair is withheld whole")
        assertFalse(total.containsKey("change"))
        assertFalse(total.containsKey("in_period"))
        // The bakery payment of that day (KSh 655) is in no figure sent, alone or as a difference of two.
        val sent = book.all().mapNotNull { (it.value as? ChatValue.Amount)?.money?.minorUnits }
        assertTrue(sent.none { it == 65_500L })
        assertTrue(sent.none { a -> sent.any { b -> a - b == 65_500L } })
    }

    @Test
    fun `totals only withholds the overall total when it less the groups shown would tell a withheld group`() {
        val span = arrayOf("from" to s("2026-09-01"), "to" to s("2026-11-30"), "group_by" to s("subcategory"))
        val janeTotal = 340_000L // 1,500 + 1,500 + 400: the family group, all payments to one person.
        // Without the one Uber trip, the family group is the only group withheld.
        val noUber = Fx.ledger(ledger.entries.filterNot { it.key.value.endsWith("uber") })
        for (top in listOf(20, 2)) {
            val book = FigureBook()
            val out = ChatTools(data(noUber), DigestScope.TOTALS_ONLY, book).run("totals", Json.obj(*span, "top" to JsonValue.Num(top.toString())))
            val r = Json.parse(out.content, 200_000) as JsonValue.Obj
            val groups = (r.fields["groups"] as JsonValue.Arr).items.map { obj(it) }
            val shownGroups = groups.mapNotNull { g -> (g["total"] as? JsonValue.Obj)?.fields?.get("ref")?.let { amount(book, ref(g["total"])).minorUnits } }
            val total = (r.fields["total"] as JsonValue.Obj).fields["ref"]?.let { amount(book, ref(r.fields["total"])).minorUnits }
            if (total != null) {
                assertTrue(total - shownGroups.sum() != janeTotal, "top=$top: total less the groups shown is the withheld group")
                assertTrue(shownGroups.none { it == janeTotal })
            }
            assertTrue(book.all().none { (it.value as? ChatValue.Amount)?.money?.minorUnits == janeTotal }, "top=$top")
            if (top == 20) {
                // Every other group is listed, so "everything else" would be the family group alone: the total and shares go too.
                assertTrue(total == null, "the overall total is withheld")
                assertTrue(groups.none { it.containsKey("share") })
            } else {
                // Past the top there are other groups to fold it into: the family group is counted in "everything else".
                assertTrue(total != null)
                val rest = groups.last()
                assertEquals("everything else", (rest["name"] as JsonValue.Str).value)
                assertTrue(amount(book, ref(rest["total"])).minorUnits > janeTotal)
            }
        }
    }

    /**
     * For random synthetic ledgers and random totals-only calls, no single payment's amount and
     * no one person's payments can be had by adding and taking away the amounts one result sends.
     * Each amount sent is a sum over its entries; the change of a pair is its first side less its
     * second. A part is derivable when some combination of those sums is made of that part's
     * entries alone: rank of the figures drops when the part's entries are taken out.
     */
    @Test
    fun `property - no single payment or one person's total is derivable from one totals-only result`() {
        val people = listOf("0700000011" to "JANE EXAMPLE", "0700000012" to "JOHN EXAMPLE", "0700000013" to "MARY EXAMPLE")
        val shops = listOf("NAIVAS WESTLANDS", "SUNRISE BAKERY", "EXAMPLE CORNER SHOP")
        val cats = listOf("food.groceries", "food.eating_out", "people.family", "people.friends", "bills.airtime", null)
        val groupings = listOf("none", "category", "subcategory", "account", "weekday", "month")
        var checked = 0
        for (seed in 1..60) {
            val rnd = java.util.Random(seed.toLong())
            val n = 2 + rnd.nextInt(14)
            val entries = (0 until n).map { i ->
                val at = Fx.ms(2026, 10 + rnd.nextInt(2), 1 + rnd.nextInt(20), 8 + rnd.nextInt(10))
                val amount = 50L + rnd.nextInt(3000)
                when (rnd.nextInt(3)) {
                    0 -> people[rnd.nextInt(people.size)].let { (num, name) ->
                        Fx.entry("r$seed-$i", at, amount, EventKind.SEND_TO_PERSON, Provider.AIRTEL_MONEY, fee = 1L + rnd.nextInt(30), name = name, number = num)
                    }
                    1 -> Fx.card("r$seed-$i", at, amount, shops[rnd.nextInt(shops.size)])
                    else -> Fx.entry("r$seed-$i", at, amount, EventKind.ACCOUNT_CREDIT, Provider.ABSA, Treatment.INCOME, name = people[rnd.nextInt(people.size)].second)
                }
            }
            val l = Fx.ledger(entries)
            val catOf = entries.associate { it.key to cats[rnd.nextInt(cats.size)] }
            val personOf = entries.associate { e ->
                e.key to codes.godwill.themis.core.categories.CounterpartyId.of(e)?.takeIf { it.kind == codes.godwill.themis.core.categories.CounterpartyKind.PERSON }?.value
            }
            fun day() = "2026-" + (10 + rnd.nextInt(2)) + "-" + (1 + rnd.nextInt(20)).toString().padStart(2, '0')
            fun spanArgs(fromKey: String, toKey: String): Array<Pair<String, JsonValue>> {
                val a = day()
                val b = day()
                return arrayOf(fromKey to s(minOf(a, b)), toKey to s(maxOf(a, b)))
            }
            repeat(8) {
                val book = FigureBook()
                val tools = ChatTools(ChatData(DigestDetail(l, categoryOf = { e -> catOf[e.key] }), DigestFixture.asOf), DigestScope.TOTALS_ONLY, book)
                val common = arrayOf(
                    "flow" to s(listOf("out", "in", "fees")[rnd.nextInt(3)]),
                    "group_by" to s(groupings[rnd.nextInt(groupings.size)]),
                    "top" to JsonValue.Num((1 + rnd.nextInt(5)).toString()),
                )
                val out = if (rnd.nextBoolean()) {
                    tools.run("totals", Json.obj(*spanArgs("from", "to"), *common))
                } else {
                    // Overlapping spans half the time: the difference of the two sides is the attack.
                    val a = spanArgs("from", "to")
                    val b = if (rnd.nextBoolean()) spanArgs("vs_from", "vs_to") else arrayOf("vs_from" to a[0].second, "vs_to" to s(day()))
                    val bFixed = if ((b[0].second as JsonValue.Str).value > (b[1].second as JsonValue.Str).value) arrayOf(b[0].first to b[1].second, b[1].first to b[0].second) else b
                    tools.run("compare_periods", Json.obj(*a, *bFixed, *common))
                }
                if (out.isError) return@repeat
                val parsed = Json.parse(out.content, 400_000) as JsonValue.Obj
                // A share is a group's amount over the total: sent only beside a total that is sent.
                if (out.content.contains("\"share\"")) assertTrue((parsed.fields["total"] as JsonValue.Obj).fields.containsKey("ref"), "seed $seed: a share without its total")
                val vectors = sentVectors(parsed, book)
                val leaks = derivableParts(vectors, personOf)
                assertTrue(leaks.isEmpty(), "seed $seed: a withheld part is derivable from one result")
                checked++
            }
        }
        assertTrue(checked > 200, "enough calls ran: $checked")
    }

    /**
     * The third-eye finding: a grouped call withholds the family group (and the total), then the
     * same span ungrouped would send the total, and total less the groups shown is the family.
     * The conversation's guard withholds the second total.
     */
    @Test
    fun `totals only - a second call cannot be subtracted from the first to tell a withheld group`() {
        val span = arrayOf("from" to s("2026-09-01"), "to" to s("2026-11-30"))
        val noUber = Fx.ledger(ledger.entries.filterNot { it.key.value.endsWith("uber") })
        val personOf = noUber.entries.associate { e ->
            e.key to codes.godwill.themis.core.categories.CounterpartyId.of(e)?.takeIf { it.kind == codes.godwill.themis.core.categories.CounterpartyKind.PERSON }?.value
        }
        val book = FigureBook()
        val tools = ChatTools(data(noUber), DigestScope.TOTALS_ONLY, book)
        val vectors = ArrayList<Map<String, Int>>()
        for (args in listOf(Json.obj(*span, "group_by" to s("subcategory"), "top" to JsonValue.Num("20")), Json.obj(*span), Json.obj(*span, "category" to s("people")))) {
            val out = tools.run("totals", args)
            vectors += sentVectors(Json.parse(out.content, 200_000), book)
        }
        assertEquals(emptyList(), derivableParts(vectors, personOf))
        assertTrue(book.all().none { (it.value as? ChatValue.Amount)?.money?.minorUnits == 340_000L })
        // Still useful: the groups of the first call were sent.
        assertTrue(vectors.size >= 3)
    }

    /** The guard is kept with the conversation: a book read back from the phone refuses the same subtraction. */
    @Test
    fun `totals only - the guard survives the conversation being saved and read back`() {
        val span = arrayOf("from" to s("2026-09-01"), "to" to s("2026-11-30"))
        val noUber = Fx.ledger(ledger.entries.filterNot { it.key.value.endsWith("uber") })
        val first = FigureBook()
        ChatTools(data(noUber), DigestScope.TOTALS_ONLY, first).run("totals", Json.obj(*span, "group_by" to s("subcategory"), "top" to JsonValue.Num("20")))
        val back = FigureBook.decode(Json.parse(Json.render(FigureBook.encode(first.keeping(emptySet(), 10))), 2_000_000))
        assertEquals(first.guard.rows.size, back.guard.rows.size)
        val out = Json.parse(ChatTools(data(noUber), DigestScope.TOTALS_ONLY, back).run("totals", Json.obj(*span)).content, 200_000) as JsonValue.Obj
        assertTrue((out.fields["total"] as JsonValue.Obj).fields.containsKey("withheld"))
        // A guard that cannot be read shares nothing more rather than something it cannot check.
        val broken = FigureBook.decode(Json.obj("guard" to Json.str("not a guard")))
        assertTrue(broken.guard.sealed)
    }

    /** Across a whole conversation of random totals-only calls, nothing withheld can be had from everything sent. */
    @Test
    fun `property - no single payment or one person's total is derivable from a whole totals-only conversation`() {
        val people = listOf("0700000011" to "JANE EXAMPLE", "0700000012" to "JOHN EXAMPLE", "0700000013" to "MARY EXAMPLE")
        val shops = listOf("NAIVAS WESTLANDS", "SUNRISE BAKERY", "EXAMPLE CORNER SHOP")
        val cats = listOf("food.groceries", "food.eating_out", "people.family", "people.friends", "bills.airtime", null)
        val groupings = listOf("none", "category", "subcategory", "account", "weekday", "month")
        var sentAny = 0
        for (seed in 1..40) {
            val rnd = java.util.Random(1000L + seed)
            val n = 2 + rnd.nextInt(14)
            val entries = (0 until n).map { i ->
                val at = Fx.ms(2026, 10 + rnd.nextInt(2), 1 + rnd.nextInt(20), 8 + rnd.nextInt(10))
                val amount = 50L + rnd.nextInt(3000)
                when (rnd.nextInt(3)) {
                    0 -> people[rnd.nextInt(people.size)].let { (num, name) ->
                        Fx.entry("c$seed-$i", at, amount, EventKind.SEND_TO_PERSON, Provider.AIRTEL_MONEY, fee = 1L + rnd.nextInt(30), name = name, number = num)
                    }
                    1 -> Fx.card("c$seed-$i", at, amount, shops[rnd.nextInt(shops.size)])
                    else -> Fx.entry("c$seed-$i", at, amount, EventKind.ACCOUNT_CREDIT, Provider.ABSA, Treatment.INCOME, name = people[rnd.nextInt(people.size)].second)
                }
            }
            val l = Fx.ledger(entries)
            val catOf = entries.associate { it.key to cats[rnd.nextInt(cats.size)] }
            val personOf = entries.associate { e ->
                e.key to codes.godwill.themis.core.categories.CounterpartyId.of(e)?.takeIf { it.kind == codes.godwill.themis.core.categories.CounterpartyKind.PERSON }?.value
            }
            fun day() = "2026-" + (10 + rnd.nextInt(2)) + "-" + (1 + rnd.nextInt(20)).toString().padStart(2, '0')
            fun spanArgs(fromKey: String, toKey: String): Array<Pair<String, JsonValue>> {
                val a = day()
                val b = day()
                return arrayOf(fromKey to s(minOf(a, b)), toKey to s(maxOf(a, b)))
            }
            val book = FigureBook()
            val vectors = ArrayList<Map<String, Int>>()
            repeat(10) {
                val tools = ChatTools(ChatData(DigestDetail(l, categoryOf = { e -> catOf[e.key] }), DigestFixture.asOf), DigestScope.TOTALS_ONLY, book)
                val common = arrayOf(
                    "flow" to s(listOf("out", "in", "fees")[rnd.nextInt(3)]),
                    "group_by" to s(groupings[rnd.nextInt(groupings.size)]),
                    "top" to JsonValue.Num((1 + rnd.nextInt(5)).toString()),
                )
                val out = if (rnd.nextBoolean()) {
                    tools.run("totals", Json.obj(*spanArgs("from", "to"), *common))
                } else {
                    val a = spanArgs("from", "to")
                    val b = spanArgs("vs_from", "vs_to")
                    tools.run("compare_periods", Json.obj(*a, *b, *common))
                }
                if (out.isError) return@repeat
                vectors += sentVectors(Json.parse(out.content, 400_000), book)
            }
            sentAny += vectors.size
            assertEquals(emptyList(), derivableParts(vectors, personOf), "seed $seed: a withheld part is derivable from the conversation")
        }
        assertTrue(sentAny > 100, "the guard still lets figures through: $sentAny")
    }

    /** Each amount sent in [result], as the entries it adds (+1) and takes away (-1). A pair's change is its first side less its second. */
    private fun sentVectors(result: JsonValue, book: FigureBook): List<Map<String, Int>> {
        val out = ArrayList<Map<String, Int>>()
        fun vec(r: String): Map<String, Int>? = book[r]?.takeIf { it.value is ChatValue.Amount && it.parts != null }?.entries?.associate { it.value to 1 }
        fun walk(v: JsonValue) {
            when (v) {
                is JsonValue.Obj -> {
                    val f = v.fields
                    if (f.containsKey("in_period") && f.containsKey("in_compared") && (f["change"] as? JsonValue.Obj)?.fields?.containsKey("ref") == true) {
                        val a = vec(ref(f["in_period"])).orEmpty()
                        val b = vec(ref(f["in_compared"])).orEmpty()
                        if (f.containsKey("change")) out += (a.keys + b.keys).associateWith { (a[it] ?: 0) - (b[it] ?: 0) }.filterValues { it != 0 }
                    }
                    val r = (f["ref"] as? JsonValue.Str)?.value
                    if (r != null) vec(r)?.let { out += it }
                    f.values.forEach(::walk)
                }
                is JsonValue.Arr -> v.items.forEach(::walk)
                else -> Unit
            }
        }
        walk(result)
        return out
    }

    /** The parts (one entry, or one person's entries) some combination of [vectors] is made of alone. */
    private fun derivableParts(vectors: List<Map<String, Int>>, personOf: Map<codes.godwill.themis.core.TransactionKey, String?>): List<String> {
        if (vectors.isEmpty()) return emptyList()
        val keys = vectors.flatMap { it.keys }.distinct()
        fun rank(cols: List<String>): Int {
            val m = vectors.map { v -> cols.map { (v[it] ?: 0).toDouble() }.toDoubleArray() }.toMutableList()
            var rank = 0
            for (c in cols.indices) {
                val pivot = (rank until m.size).firstOrNull { Math.abs(m[it][c]) > 1e-9 } ?: continue
                m[rank] = m[pivot].also { m[pivot] = m[rank] }
                for (r in m.indices) if (r != rank && Math.abs(m[r][c]) > 1e-9) {
                    val k = m[r][c] / m[rank][c]
                    for (j in cols.indices) m[r][j] -= k * m[rank][j]
                }
                rank++
            }
            return rank
        }
        val full = rank(keys)
        val parts = keys.map { listOf(it) } + keys.groupBy { k -> personOf.entries.firstOrNull { it.key.value == k }?.value }.filterKeys { it != null }.values
        return parts.filter { part -> rank(keys - part.toSet()) < full }.map { it.size.toString() + " entries" }
    }
}
