package codes.godwill.themis.core.digest

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.categories.CounterpartyId
import codes.godwill.themis.core.engine.Figure
import codes.godwill.themis.core.engine.FigureLine
import codes.godwill.themis.core.engine.Gap
import codes.godwill.themis.core.insights.AllInsights
import codes.godwill.themis.core.insights.Basis
import codes.godwill.themis.core.insights.Comparison
import codes.godwill.themis.core.insights.Confidence
import codes.godwill.themis.core.insights.Dimension
import codes.godwill.themis.core.insights.Fx
import codes.godwill.themis.core.insights.GroupSpending
import codes.godwill.themis.core.insights.Insight
import codes.godwill.themis.core.insights.InsightKind
import codes.godwill.themis.core.insights.InsightValue
import codes.godwill.themis.core.insights.Templates
import codes.godwill.themis.core.insights.InsightInput
import codes.godwill.themis.core.insights.Insights
import codes.godwill.themis.core.insights.headline as headlineOf
import java.time.YearMonth
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DigestPayloadTest {
    private val month = YearMonth.of(2026, 11)
    private val basis = Basis(Comparison.SAME_DAYS_PREVIOUS_MONTH, 80, 6, Confidence.MEDIUM)

    private fun fig(shillings: Long, currency: String = "KES") =
        Figure.of(currency, listOf(FigureLine(Fx.key("nov-naivas"), Money(shillings * 100, currency))))

    private fun insight(kind: InsightKind, template: String, values: Map<String, InsightValue>, confidence: Confidence = Confidence.MEDIUM) =
        Insight(kind, month, template, values, basis.copy(confidence = confidence), 500)

    private fun values(p: DigestPayload): Map<String, String> =
        (p.json.fields["values"] as JsonValue.Obj).fields.mapValues { (it.value as JsonValue.Str).value }

    private fun isChangeKey(k: String) = k.substringBefore('.', "") in DigestRules.RISE_PREFIXES + DigestRules.FALL_PREFIXES

    private fun headline(p: DigestPayload): List<Map<String, String>> =
        (p.json.fields["headline"] as JsonValue.Arr).items.map { i -> (i as JsonValue.Obj).fields.mapValues { (it.value as JsonValue.Str).value } }

    /** Fails naming only the index of the sentinel, never the text around it. */
    private fun assertNoSentinels(json: String, sentinels: List<String>) {
        val lower = json.lowercase()
        sentinels.forEachIndexed { i, s -> assertFalse(lower.contains(s.lowercase()), "sentinel #$i is in the payload") }
        assertFalse(Regex("\\d{5,}").containsMatchIn(json), "no run of five or more digits")
        assertFalse(Regex("\\d{4}-\\d{2}-\\d{2}").containsMatchIn(json), "no ISO date")
        assertFalse(Regex("\\d{1,2}:\\d{2}").containsMatchIn(json), "no time of day")
        assertFalse(json.contains(DigestFixture.COUNTRY), "no card country")
    }

    @Test
    fun `no person, number, reference, ID, location, balance, custom label or note reaches the payload`() {
        val p = DigestFixture.payload()
        val json = p.toJson()
        assertNoSentinels(json, DigestFixture.SENTINELS)
        // The stand-ins whose names may not be shared appear only as stand-ins.
        for ((key, cp) in p.standIns) {
            val fill = p.fills.getValue(key) as DigestFill.StandIn
            if (fill.sharedName == null) assertFalse(json.lowercase().contains(cp.value.removePrefix("m:").removePrefix("p:")), "stand-in $key is not named")
        }
        // And it is a real payload, not an empty one.
        assertTrue(values(p).keys.containsAll(listOf("total.spending", "total.food", "fees.total", "M1", "total.M1")))
    }

    @Test
    fun `with names off, not even a public brand is named`() {
        val p = DigestFixture.payload(nameBusinesses = false)
        val json = p.toJson().lowercase()
        assertNoSentinels(json, DigestFixture.SENTINELS)
        for (brand in listOf("naivas", "uber", "sunrise", "bakery")) assertFalse(json.contains(brand), "no brand name")
        assertTrue(p.fills.values.filterIsInstance<DigestFill.StandIn>().all { it.sharedName == null })
    }

    @Test
    fun `by default the digest names no business at all, as the build plan requires`() {
        val all = DigestFixture.insights(DigestFixture.ledger())
        val p = DigestPayload.build(all, DigestFixture.headlineOf(all), shareable = setOf(DigestFixture.bakeryId))
        val v = values(p)
        assertTrue(v.filterKeys { it.matches(Regex("M\\d+")) }.values.all { it == "a business" })
        val json = p.toJson().lowercase()
        assertFalse(json.contains("naivas") || json.contains("uber") || json.contains("sunrise"))
    }

    @Test
    fun `public brands and opted-in businesses are named, other businesses are stand-ins`() {
        val v = values(DigestFixture.payload())
        assertEquals(listOf("Naivas", "a business", "Sunrise Bakery", "Uber", "a business"), listOf("M1", "M2", "M3", "M4", "M5").map { v.getValue(it) })
        val p = DigestFixture.payload(shareable = emptySet())
        assertEquals("a business", values(p).getValue("M3"))
        assertFalse(p.toJson().lowercase().contains("sunrise"))
        assertEquals(DigestFixture.bakeryId, p.standIns.getValue("M3"))
        assertEquals(CounterpartyId.merchant("naivas"), p.standIns.getValue("M1"))
        assertEquals(DigestFixture.cornerShopId, p.standIns.getValue("M2"))
    }

    @Test
    fun `a person is never named, even when ticked as shareable or reported as a merchant`() {
        val all = DigestFixture.insights()
        val jane = CounterpartyId.person(DigestFixture.PERSON_NAME, DigestFixture.PERSON_NUMBER)!!
        val head = listOf(
            insight(InsightKind.MOVER_VS_PREVIOUS, Templates.MOVER_DOWN, mapOf("subject" to InsightValue.Subject(Dimension.PERSON, jane.value), "change" to InsightValue.Derived(Money(40_00), emptyList()))),
            // The unusual-payment rule reports its recipient under MERCHANT even when it is a person.
            insight(InsightKind.UNUSUAL_PAYMENT, Templates.UNUSUAL_PAYMENT, mapOf("subject" to InsightValue.Subject(Dimension.MERCHANT, jane.value), "amount" to InsightValue.Amount(fig(70)))),
            insight(InsightKind.FIRST_TIME_RECIPIENT, Templates.FIRST_TIME_RECIPIENT, mapOf("subject" to InsightValue.Subject(Dimension.PERSON, "p:|"), "amount" to InsightValue.Amount(fig(20)))),
        )
        val p = DigestPayload.build(all, head, shareable = setOf(jane, DigestFixture.bakeryId), nameBusinesses = true)
        assertNoSentinels(p.toJson(), DigestFixture.SENTINELS)
        val v = values(p)
        assertEquals("a person", v.getValue("P1"))
        assertEquals("a person", v.getValue("P2"))
        assertEquals(listOf("P1", "P1", "P2"), headline(p).map { it.getValue("subject") })
        assertEquals(jane, p.standIns.getValue("P1"))
        assertEquals("down", headline(p)[0]["direction"])
        assertNull(headline(p)[1]["direction"])
        val fill = p.fills.getValue("P1") as DigestFill.StandIn
        assertTrue(fill.isPerson)
        assertNull(fill.sharedName)

        // The app counts this payee as a person although its key reads as a public brand's: a person still.
        val asPerson = listOf(insight(InsightKind.FIRST_TIME_RECIPIENT, Templates.FIRST_TIME_RECIPIENT, mapOf("subject" to InsightValue.Subject(Dimension.PERSON, "m:carrefour"))))
        val q = DigestPayload.build(all, asPerson, nameBusinesses = true)
        assertEquals("P1", headline(q).single()["subject"])
        assertEquals("a person", values(q)["P1"])
        // Even when the same identity is also one of the month's named businesses.
        val both = DigestPayload.build(all, listOf(insight(InsightKind.FIRST_TIME_RECIPIENT, Templates.FIRST_TIME_RECIPIENT, mapOf("subject" to InsightValue.Subject(Dimension.PERSON, "m:uber")))), nameBusinesses = true)
        assertEquals("Uber", values(both)["M4"])
        assertEquals("P1", headline(both).single()["subject"])
        assertEquals("a person", values(both)["P1"])
    }

    @Test
    fun `a business name is sent only in a clean shape, never with a long digit run`() {
        val all = DigestFixture.insights()
        val longDigits = CounterpartyId.merchant("studio " + "1".repeat(5))
        val shortDigits = CounterpartyId.merchant("studio " + "5".repeat(2))
        val odd = CounterpartyId.merchant("Studio Upper")
        val tooLong = CounterpartyId.merchant("a".repeat(41))
        val longest = CounterpartyId.merchant("b".repeat(40))
        val unknown = "naivas" // a public brand's identity, but not in the "m:" form: not named
        // Opted-in names with punctuation: never sent, as an identity with a separator in it may be more than a name.
        val punctuated = listOf("studio|one", "studio.one", "studio-one", "studio's", "studio/one", "studio_one").map { CounterpartyId("m:$it") }
        val ids = listOf(longDigits, shortDigits, odd, tooLong, longest).map { it.value } + unknown + punctuated.map { it.value }
        val head = ids.map { id ->
            insight(InsightKind.FIRST_TIME_RECIPIENT, Templates.FIRST_TIME_RECIPIENT, mapOf("subject" to InsightValue.Subject(Dimension.MERCHANT, id)))
        }
        val p = DigestPayload.build(all, head, shareable = setOf(longDigits, shortDigits, odd, tooLong, longest, CounterpartyId(unknown)) + punctuated, nameBusinesses = true)
        val names = headline(p).map { values(p).getValue(it.getValue("subject")) }
        assertEquals(listOf("a business", "Studio " + "5".repeat(2), "a business", "a business", "B" + "b".repeat(39), "a business") + punctuated.map { "a business" }, names)
    }

    @Test
    fun `only built-in category IDs and names are sent, and a custom label becomes an unnamed total`() {
        val p = DigestFixture.payload()
        val v = values(p)
        assertEquals("Food", v["cat.food"])
        assertEquals("People", v["cat.people"])
        assertEquals("Groceries", v["cat.food.groceries"])
        assertTrue(v.keys.filter { it.startsWith("cat.") }.all { it.removePrefix("cat.").matches(Regex("[a-z_]+(\\.[a-z_]+)?")) })
        assertEquals("KSh 350", v["total.own_categories"])
        val all = DigestFixture.insights()
        val head = listOf(
            insight(InsightKind.TOP_SHARE, Templates.TOP_SHARE, mapOf("subject" to InsightValue.Subject(Dimension.LEAF_CATEGORY, DigestFixture.CUSTOM_LABEL))),
            insight(InsightKind.TOP_SHARE, Templates.TOP_SHARE, mapOf("subject" to InsightValue.Subject(Dimension.TOP_CATEGORY, "sentinel"))),
            insight(InsightKind.TOP_SHARE, Templates.TOP_SHARE, mapOf("subject" to InsightValue.Subject(Dimension.LEAF_CATEGORY, "food.sentinel"))),
            insight(InsightKind.TOP_SHARE, Templates.TOP_SHARE, mapOf("subject" to InsightValue.Subject(Dimension.LEAF_CATEGORY, "entertainment.betting"))),
            insight(InsightKind.TOP_SHARE, Templates.TOP_SHARE, mapOf("subject" to InsightValue.Subject(Dimension.TOP_CATEGORY, "transfers"))),
        )
        val q = DigestPayload.build(all, head)
        assertNoSentinels(q.toJson(), DigestFixture.SENTINELS + "food.sentinel")
        assertEquals(listOf(null, null, null, "cat.entertainment.betting", "cat.transfers"), headline(q).map { it["subject"] })
        assertEquals("Betting", values(q)["cat.entertainment.betting"])
        assertEquals("Transfers between my accounts", values(q)["cat.transfers"])
        assertEquals(DigestFill.CategoryName("entertainment.betting", "Betting"), q.fills["cat.entertainment.betting"])
    }

    @Test
    fun `exact payload - fixed key order, rounded amounts, month and weekday only`() {
        // People is all one person's payments here, so only its name is sent.
        val expected = """{"schema":"themis.digest.v1","currency":"KES","rounding":"every amount is rounded to the nearest 10 shillings","month":"2026-11","weekday":"friday","history_days":80,""" +
            """"values":{"total.spending":"KSh 6,670","up.spending":"KSh 3,670","cat.food":"Food","total.food":"KSh 3,960","share.food":"59%","up.food":"KSh 2,660",""" +
            """"cat.transport":"Transport","total.transport":"KSh 460","share.transport":"7%","up.transport":"KSh 460","cat.people":"People",""" +
            """"total.own_categories":"KSh 350","fees.total":"KSh 40","share.fees":"1%","up.fees":"KSh 10","count.review.unconfirmed_transfer":"1","count.balance_gaps":"1","count.first_time_recipients":"2",""" +
            """"M1":"Naivas","total.M1":"KSh 2,400","up.M1":"KSh 1,400","M2":"a business","total.M2":"KSh 910","up.M2":"KSh 610","M3":"Sunrise Bakery","total.M3":"KSh 660","up.M3":"KSh 660",""" +
            """"M4":"Uber","total.M4":"KSh 460","up.M4":"KSh 460","M5":"a business","total.M5":"KSh 350","up.M5":"KSh 150","up.h2":"KSh 2,660",""" +
            """"cat.food.groceries":"Groceries","up.h4":"KSh 1,400"},""" +
            // A repeat's latest payment and a first payment are single payments: no amount goes with them.
            """"headline":[{"kind":"recurring_changed_price","confidence":"medium","subject":"M1"},{"kind":"mover_vs_previous","confidence":"low","subject":"cat.food","direction":"up","change":"up.h2"},""" +
            """{"kind":"first_time_recipient","confidence":"high","subject":"M3"},{"kind":"mover_vs_previous","confidence":"low","subject":"cat.food.groceries","direction":"up","change":"up.h4"},""" +
            """{"kind":"first_time_recipient","confidence":"high","subject":"M4"}]}"""
        assertEquals(expected, DigestFixture.payload().toJson())
    }

    @Test
    fun `deterministic - the same insights give the same text, and preview is exactly what is sent`() {
        val a = DigestFixture.payload()
        val b = DigestFixture.payload()
        assertEquals(a.toJson(), b.toJson())
        assertEquals(a.toJson(), a.preview())
        val reordered = DigestFixture.ledger().let { it.copy(entries = it.entries.reversed()) }
        val all = DigestFixture.insights(reordered)
        assertEquals(a.toJson(), DigestPayload.build(all, DigestFixture.headlineOf(all), setOf(DigestFixture.bakeryId), nameBusinesses = true).toJson())
        assertEquals(a.toJson(), Json.render(Json.parse(a.toJson())), "the payload is strict JSON and renders back to itself")
        assertTrue(DigestPrompt.userMessage(a).endsWith("\n" + a.preview()))
    }

    @Test
    fun `every key in values is a placeholder with a private fill, unrounded`() {
        val p = DigestFixture.payload()
        assertEquals(values(p).keys, p.placeholders)
        assertEquals(DigestFill.Amount(Money(3960_00)), p.fills["total.food"])
        assertEquals(DigestFill.Amount(Money(905_00)), p.fills["total.M2"])
        assertEquals(DigestFill.Amount(Money(605_00), unsigned = true), p.fills["up.M2"])
        assertEquals(DigestFill.Amount(Money(35_00)), p.fills["fees.total"])
        assertEquals(DigestFill.Count(1), p.fills["count.balance_gaps"])
        for (h in headline(p)) for (k in listOf("subject", "amount", "change")) h[k]?.let { assertTrue(it in p.placeholders) }
    }

    @Test
    fun `changes are sent only where the window is covered`() {
        // History that starts this month: last month is not covered, so nothing is compared with it.
        val nov = DigestFixture.ledger().let { l -> l.copy(entries = l.entries.filter { it.key.value.contains("nov-") }) }
        val all = DigestFixture.insights(nov)
        assertFalse(all.changes.previousCovered)
        val v = values(DigestPayload.build(all, DigestFixture.headlineOf(all)))
        assertTrue(v.keys.none(::isChangeKey), "no change without a covered window")
        assertTrue("total.food" in v && "fees.total" in v)

        // The fixture covers last month but not three months: no comparison with the average.
        assertTrue(values(DigestFixture.payload()).keys.none { it.startsWith("above_avg.") || it.startsWith("below_avg.") })

        // History from July covers the three months before: the average comparison is sent.
        val longer = DigestFixture.ledger().let { l ->
            l.copy(entries = (l.entries + Fx.card("jul-naivas", Fx.ms(2026, 7, 1), 600, "NAIVAS WESTLANDS 2")).sortedBy { it.occurredAtMs })
        }
        val all3 = DigestFixture.insights(longer)
        assertEquals(3, all3.changes.baselineMonths)
        val v3 = values(DigestPayload.build(all3, DigestFixture.headlineOf(all3)))
        assertTrue((v3["above_avg.food"] ?: v3["below_avg.food"])!!.startsWith("KSh "))
        val avg = v3.keys.filter { it.startsWith("above_avg.") || it.startsWith("below_avg.") }
        assertTrue(avg.isNotEmpty() && avg.all { "cat." + it.substringAfter('.') in v3 })
    }

    @Test
    fun `uncategorised spending is a total of its own, compared only when covered`() {
        val misc = Fx.card("nov-misc", Fx.ms(2026, 11, 9), 120, "ZQXV")
        val covered = DigestFixture.ledger().let { l -> l.copy(entries = (l.entries + misc).sortedBy { it.occurredAtMs }) }
        val v = values(DigestPayload.build(DigestFixture.insights(covered), emptyList()))
        assertEquals("KSh 120", v["total.uncategorised"])
        assertEquals("KSh 120", v["up.uncategorised"])
        val novOnly = covered.copy(entries = covered.entries.filter { it.key.value.contains("nov-") })
        val u = values(DigestPayload.build(DigestFixture.insights(novOnly), emptyList()))
        assertEquals("KSh 120", u["total.uncategorised"])
        assertFalse("up.uncategorised" in u)
    }

    @Test
    fun `the average comparison needs all three months, whatever the lists hold`() {
        val longer = DigestFixture.ledger().let { l ->
            l.copy(entries = (l.entries + Fx.card("jul-naivas", Fx.ms(2026, 7, 1), 600, "NAIVAS WESTLANDS 2")).sortedBy { it.occurredAtMs })
        }
        val all3 = DigestFixture.insights(longer)
        val two = all3.copy(changes = all3.changes.copy(baselineMonths = 2))
        assertTrue(two.changes.vsAverage.values.any { it.isNotEmpty() })
        assertTrue(values(DigestPayload.build(two, emptyList())).keys.none { it.startsWith("above_avg.") || it.startsWith("below_avg.") })
    }

    @Test
    fun `at most five merchants, each with spending this month`() {
        val extra = listOf(
            Fx.card("nov-sixth", Fx.ms(2026, 11, 10), 50, "EXAMPLE SIXTH STALL"),
            Fx.card("nov-seventh", Fx.ms(2026, 11, 10), 40, "EXAMPLE SEVENTH STALL"),
        )
        val more = DigestFixture.ledger().let { l -> l.copy(entries = (l.entries + extra).sortedBy { it.occurredAtMs }) }
        val v = values(DigestPayload.build(DigestFixture.insights(more), emptyList()))
        assertEquals(listOf("M1", "M2", "M3", "M4", "M5"), v.keys.filter { it.matches(Regex("M\\d+")) })

        // A merchant paid only last month is not one of this month's merchants.
        val old = Fx.card("oct-oldshop", Fx.ms(2026, 10, 9), 300, "EXAMPLE OLD SHOP")
        val fewer = DigestFixture.ledger().let { l -> l.copy(entries = (l.entries.filter { !it.key.value.contains("uber") } + old).sortedBy { it.occurredAtMs }) }
        val p = DigestPayload.build(DigestFixture.insights(fewer), emptyList())
        assertEquals(listOf("M1", "M2", "M3", "M4"), values(p).keys.filter { it.matches(Regex("M\\d+")) })
        assertFalse(p.standIns.containsValue(CounterpartyId.merchant("example old shop")))
    }

    @Test
    fun `a fall is sent under a down key, without a sign, and filled without one`() {
        val oct = Fx.card("oct-uber", Fx.ms(2026, 10, 9), 900, "UBER *TRIP")
        val l = DigestFixture.ledger().let { l -> l.copy(entries = (l.entries + oct).sortedBy { it.occurredAtMs }) }
        val p = DigestPayload.build(DigestFixture.insights(l), emptyList())
        assertEquals("KSh 450", values(p)["down.transport"])
        assertFalse("up.transport" in values(p))
        val r = DigestReply.validate("""{"observations":["Spending on {cat.transport} fell by {down.transport}."]}""", p)
        val ok = assertIs<DigestReplyResult.Accepted>(r)
        assertEquals("Spending on Transport fell by KSh 445.", DigestReply.fill(ok.observations.single(), p))
    }

    @Test
    fun `fee change follows the fees' own coverage`() {
        val all = DigestFixture.insights()
        val uncovered = all.copy(movingMoneyCost = all.movingMoneyCost.copy(previousCovered = false))
        val v = values(DigestPayload.build(uncovered, emptyList()))
        assertFalse("up.fees" in v || "down.fees" in v)
        assertTrue("up.spending" in v)
        val noSent = all.copy(movingMoneyCost = all.movingMoneyCost.copy(sent = Figure.of("KES", emptyList())))
        assertFalse("share.fees" in values(DigestPayload.build(noSent, emptyList())))
        val noChanges = all.copy(changes = all.changes.copy(previousCovered = false))
        val nc = values(DigestPayload.build(noChanges, emptyList()))
        assertTrue(nc.keys.none { isChangeKey(it) && it != "up.fees" })
        assertTrue("up.fees" in nc)
    }

    @Test
    fun `counts of warnings by kind, only those that occurred`() {
        val v = values(DigestFixture.payload())
        assertEquals(setOf("count.review.unconfirmed_transfer", "count.balance_gaps", "count.first_time_recipients"), v.keys.filter { it.startsWith("count.") }.toSet())
    }

    @Test
    fun `headline amount - change first, foreign currency left out`() {
        val all = DigestFixture.insights()
        val head = listOf(
            insight(InsightKind.FOREIGN_CURRENCY, Templates.FOREIGN_CURRENCY, mapOf("amount" to InsightValue.Amount(fig(12, "USD")))),
            insight(InsightKind.MOVER_VS_PREVIOUS, Templates.MOVER_UP, mapOf("current" to InsightValue.Amount(fig(90)), "change" to InsightValue.Derived(Money(1234_56), emptyList()), "amount" to InsightValue.Amount(fig(1)))),
            insight(InsightKind.FEES, Templates.FEES, mapOf("fees" to InsightValue.Amount(fig(45)), "share" to InsightValue.Share(120)), Confidence.HIGH),
            insight(InsightKind.REVIEW_WAITING, Templates.REVIEW_WAITING, mapOf("count" to InsightValue.Count(2))),
        )
        val p = DigestPayload.build(all, head)
        val h = headline(p)
        assertNull(h[0]["amount"])
        assertNull(h[1]["amount"])
        assertEquals("up.h2", h[1]["change"])
        assertEquals("KSh 1,230", values(p)["up.h2"])
        assertEquals(DigestFill.Amount(Money(1234_56), unsigned = true), p.fills["up.h2"])
        assertEquals("up", h[1]["direction"])
        assertEquals(DigestFill.Amount(Money(45_00), unsigned = false), p.fills["h3.amount"])
        assertEquals("high", h[2]["confidence"])
        assertEquals("fees", h[2]["kind"])
        assertNull(h[3]["amount"])
        assertEquals(listOf("kind", "confidence"), (p.json.fields["headline"] as JsonValue.Arr).items[3].let { (it as JsonValue.Obj).fields.keys.toList() })
    }

    /** Every filled amount that is not a change, as the phone shows it. */
    private fun plainFills(p: DigestPayload): Map<String, String> =
        p.fills.filter { (k, f) -> f is DigestFill.Amount && !isChangeKey(k) }.mapValues { formatExact((it.value as DigestFill.Amount).money, (it.value as DigestFill.Amount).unsigned) }

    @Test
    fun `no amount goes with a person or with a single payment`() {
        // A new person is paid once; the first payment to them reaches the headline.
        val base = DigestFixture.ledger()
        val newPerson = Fx.entry("nov-newperson", Fx.ms(2026, 11, 9), 3000, EventKind.SEND_TO_PERSON, Provider.AIRTEL_MONEY, fee = 30, name = "MARY EXAMPLE", number = "0700000077")
        val l = base.copy(entries = (base.entries + newPerson).sortedBy { it.occurredAtMs })
        val all = DigestFixture.insights(l)
        val head = headlineOf(all, all.asOfMs)
        assertTrue(head.any { (it.values["subject"] as? InsightValue.Subject)?.dimension == Dimension.PERSON }, "the probe reaches the headline")
        val p = DigestPayload.build(all, head)
        val json = p.toJson()
        assertFalse(json.contains("KSh 3,000"), "the one payment's size is not sent")
        assertFalse(json.contains("mary"), "nor the person")
        val items = headline(p)
        assertTrue(items.any { it["subject"]?.startsWith("P") == true })
        for (h in items) {
            if (h["subject"]?.startsWith("P") == true || h.getValue("kind").uppercase() in DigestRules.SINGLE_PAYMENT_KINDS.map { it.name }) {
                assertNull(h["amount"], "no amount with ${h["kind"]}")
                assertNull(h["change"], "no change with ${h["kind"]}")
            }
        }
        assertTrue(values(p).keys.none { it.matches(Regex("(total|up|down)\\.P\\d+")) })

        // Every single-payment kind, and every item about a person, by its own values.
        val m = InsightValue.Subject(Dimension.MERCHANT, "m:naivas")
        val person = InsightValue.Subject(Dimension.PERSON, "p:mary example|700000077")
        val synthetic = listOf(
            insight(InsightKind.UNUSUAL_PAYMENT, Templates.UNUSUAL_PAYMENT, mapOf("subject" to m, "amount" to InsightValue.Amount(fig(3000)))),
            insight(InsightKind.FIRST_TIME_RECIPIENT, Templates.FIRST_TIME_RECIPIENT, mapOf("subject" to m, "amount" to InsightValue.Amount(fig(3000)))),
            insight(InsightKind.FLAGGED_INCOMING, Templates.FLAGGED_INCOMING_REVIEW, mapOf("amount" to InsightValue.Amount(fig(3000)))),
            insight(InsightKind.RECURRING_NEW, Templates.RECURRING_NEW, mapOf("subject" to m, "typical" to InsightValue.Amount(fig(3000)))),
            insight(InsightKind.RECURRING_CHANGED_PRICE, Templates.RECURRING_CHANGED_PRICE, mapOf("subject" to m, "latest" to InsightValue.Amount(fig(3000)))),
            insight(InsightKind.RECURRING_STOPPED, Templates.RECURRING_STOPPED, mapOf("subject" to m, "typical" to InsightValue.Amount(fig(3000)))),
            insight(InsightKind.TOP_PERSON, Templates.TOP_PERSON, mapOf("subject" to person, "amount" to InsightValue.Amount(fig(3000)))),
            insight(InsightKind.MOVER_VS_PREVIOUS, Templates.MOVER_UP, mapOf("subject" to person, "change" to InsightValue.Derived(Money(3000_00), emptyList()))),
            insight(InsightKind.TOP_SHARE, Templates.TOP_SHARE, mapOf("subject" to InsightValue.Subject(Dimension.MERCHANT, "p:mary example|700000077"), "amount" to InsightValue.Amount(fig(3000)))),
        )
        val q = DigestPayload.build(DigestFixture.insights(), synthetic)
        assertFalse(q.toJson().contains("KSh 3,000"))
        for (h in headline(q)) assertTrue(setOf("kind", "confidence", "subject", "direction").containsAll(h.keys), "${h["kind"]}: ${h.keys}")
        // A plain amount on a business is still sent.
        val top = DigestPayload.build(DigestFixture.insights(), listOf(insight(InsightKind.TOP_SHARE, Templates.TOP_SHARE, mapOf("subject" to m, "amount" to InsightValue.Amount(fig(3000))))))
        assertEquals("KSh 3,000", values(top)["h1.amount"])

        // A category made only of one person's payments is that person's amount: its name is sent, no figure.
        val fixture = values(DigestFixture.payload())
        assertEquals("People", fixture["cat.people"])
        for (k in listOf("total.people", "share.people", "up.people", "down.people")) assertFalse(k in fixture, k)
        // With a second person in it, the category is no longer one person's.
        val second = Fx.entry("nov-second", Fx.ms(2026, 11, 9), 300, EventKind.SEND_TO_PERSON, Provider.AIRTEL_MONEY, fee = 7, name = "JOAN EXAMPLE", number = "0700000055")
        val two = base.copy(entries = (base.entries + second).sortedBy { it.occurredAtMs })
        val twoAll = Insights.compute(InsightInput(two, DigestFixture.asOf, categoryOf = { e -> if (e.key.value.endsWith("second")) "people.family" else DigestFixture.categoryOf(e) }))
        assertEquals("KSh 2,200", values(DigestPayload.build(twoAll, emptyList()))["total.people"])
    }

    @Test
    fun `a person reported among the merchants gets no total or change`() {
        val all = DigestFixture.insights()
        val w = all.whereItGoes
        val b = Basis(Comparison.SAME_DAYS_PREVIOUS_MONTH, 80, 6, Confidence.MEDIUM)
        val person = GroupSpending(Dimension.MERCHANT, "p:mary example|700000077", fig(9000), fig(10), 9000, 1, b)
        val odd = all.copy(whereItGoes = w.copy(groups = w.groups + (Dimension.MERCHANT to listOf(person) + w.groups[Dimension.MERCHANT].orEmpty())))
        val p = DigestPayload.build(odd, emptyList())
        assertFalse(p.toJson().contains("KSh 9,000"))
        assertTrue(p.fills.values.filterIsInstance<DigestFill.StandIn>().none { it.isPerson })
        assertEquals(CounterpartyId.merchant("naivas"), p.standIns.getValue("M1"))
    }

    @Test
    fun `an unexplained balance change is sent as its kind and confidence only`() {
        val base = DigestFixture.ledger()
        val gaps = base.copy(gaps = listOf(Gap(Fx.key("nov-jane-b"), Fx.key("nov-jane-a"), Money(-4321_00))))
        val all = DigestFixture.insights(gaps)
        val head = headlineOf(all, all.asOfMs)
        val at = head.indexOfFirst { it.kind == InsightKind.UNEXPLAINED_BALANCE }
        assertTrue(at >= 0, "the probe reaches the headline")
        val p = DigestPayload.build(all, head)
        assertEquals(listOf("kind", "confidence"), (p.json.fields["headline"] as JsonValue.Arr).items[at].let { (it as JsonValue.Obj).fields.keys.toList() })
        assertFalse(p.toJson().contains("4,320"))
        assertFalse(p.placeholders.any { it.startsWith("h${at + 1}.") || it.endsWith(".h${at + 1}") })
        // By its kind alone: even a positive amount on no one's payments, with a subject and a direction, is not sent.
        val bare = insight(
            InsightKind.UNEXPLAINED_BALANCE, Templates.MOVER_UP,
            mapOf("subject" to InsightValue.Subject(Dimension.TOP_CATEGORY, "food"), "amount" to InsightValue.Amount(fig(4321))),
        )
        val q = DigestPayload.build(DigestFixture.insights(), listOf(bare))
        assertEquals(listOf("kind", "confidence"), (q.json.fields["headline"] as JsonValue.Arr).items.single().let { (it as JsonValue.Obj).fields.keys.toList() })
        assertFalse(q.toJson().contains("4,320"))
    }

    @Test
    fun `plain amounts are never negative and every change names its direction`() {
        val oct = Fx.card("oct-uber", Fx.ms(2026, 10, 9), 900, "UBER *TRIP")
        val l = DigestFixture.ledger().let { l -> l.copy(entries = (l.entries + oct).sortedBy { it.occurredAtMs }) }
        val all = DigestFixture.insights(l)
        // A group whose refunds outweigh its spending: its total would be negative, so it is left out.
        val w = all.whereItGoes
        val b = Basis(Comparison.SAME_DAYS_PREVIOUS_MONTH, 80, 6, Confidence.MEDIUM)
        val refunded = GroupSpending(Dimension.TOP_CATEGORY, "home", fig(-200), fig(100), -300, 10, b)
        val odd = all.copy(whereItGoes = w.copy(groups = w.groups + (Dimension.TOP_CATEGORY to w.groups[Dimension.TOP_CATEGORY].orEmpty() + refunded)))
        for (p in listOf(DigestFixture.payload(), DigestPayload.build(all, DigestFixture.headlineOf(all)), DigestPayload.build(odd, emptyList()))) {
            val v = values(p)
            for ((k, shown) in plainFills(p)) assertFalse(shown.startsWith("-"), "plain amount $k is not negative")
            for ((k, sent) in v) assertFalse(sent.startsWith("-") || sent.startsWith("+"), "no value is sent with a sign: $k")
            for ((k, f) in p.fills) if (f is DigestFill.Amount) assertEquals(isChangeKey(k), f.unsigned, k)
        }
        val v = values(DigestPayload.build(odd, emptyList()))
        assertFalse("total.home" in v || "share.home" in v)
        assertEquals("KSh 300", v["down.home"])
        assertEquals("KSh 450", v["down.transport"])
    }

    @Test
    fun `a change that rounds to zero is left out`() {
        // Uber last month at 451, this month at 455: transport and Uber changed by 4 shillings, which round to 0.
        val oct = Fx.card("oct-uber", Fx.ms(2026, 10, 9), 451, "UBER *TRIP")
        val l = DigestFixture.ledger().let { l -> l.copy(entries = (l.entries + oct).sortedBy { it.occurredAtMs }) }
        val p = DigestPayload.build(DigestFixture.insights(l), emptyList())
        val v = values(p)
        assertEquals("KSh 460", v["total.transport"])
        val uber = p.standIns.entries.single { it.value == CounterpartyId.merchant("uber") }.key
        for (k in listOf("up.transport", "down.transport", "up.$uber", "down.$uber")) assertFalse(k in v, k)
        assertTrue(v.filterKeys(::isChangeKey).values.none { it == "KSh 0" })
    }

    @Test
    fun `a category at zero in both months is not sent`() {
        val all = DigestFixture.insights()
        val w = all.whereItGoes
        val b = Basis(Comparison.SAME_DAYS_PREVIOUS_MONTH, 80, 6, Confidence.MEDIUM)
        val zero = GroupSpending(Dimension.TOP_CATEGORY, "home", Figure.of("KES", emptyList()), Figure.of("KES", emptyList()), 0, 0, b)
        val odd = all.copy(whereItGoes = w.copy(groups = w.groups + (Dimension.TOP_CATEGORY to w.groups[Dimension.TOP_CATEGORY].orEmpty() + zero)))
        val v = values(DigestPayload.build(odd, emptyList()))
        for (k in listOf("cat.home", "total.home", "share.home")) assertFalse(k in v, k)
        assertTrue("cat.food" in v)
    }

    @Test
    fun `the direction of each kind of change`() {
        val all = DigestFixture.insights()
        val food = InsightValue.Subject(Dimension.TOP_CATEGORY, "food")
        val head = listOf(
            Templates.MOVER_UP to InsightKind.MOVER_VS_PREVIOUS, Templates.MOVER_DOWN to InsightKind.MOVER_VS_PREVIOUS,
            Templates.AVERAGE_ABOVE to InsightKind.MOVER_VS_AVERAGE, Templates.AVERAGE_BELOW to InsightKind.MOVER_VS_AVERAGE,
            Templates.TREND_UP to InsightKind.HABIT_TREND, Templates.TREND_DOWN to InsightKind.HABIT_TREND,
        ).map { (t, k) -> insight(k, t, mapOf("subject" to food, "change" to InsightValue.Derived(Money(500_00), emptyList()))) }
        val p = DigestPayload.build(all, head)
        val h = headline(p)
        assertEquals(listOf("up", "down", "up", "down", "up", "down"), h.map { it["direction"] })
        assertEquals(listOf("up.h1", "down.h2", "up.h3", "down.h4", "up.h5", "down.h6"), h.map { it["change"] })
        assertEquals(DigestFill.Amount(Money(-500_00), unsigned = true), p.fills["down.h2"])
        assertEquals("KSh 500", values(p)["down.h2"])
    }

    @Test
    fun `money that went to betting may be said, by placeholder, when it rose`() {
        val all = DigestFixture.insights()
        val betting = insight(
            InsightKind.MOVER_VS_PREVIOUS, Templates.MOVER_UP,
            mapOf("subject" to InsightValue.Subject(Dimension.LEAF_CATEGORY, "entertainment.betting"), "change" to InsightValue.Derived(Money(250_00), emptyList())),
        )
        val p = DigestPayload.build(all, listOf(betting))
        assertEquals("up.h1", headline(p).single()["change"])
        val r = assertIs<DigestReplyResult.Accepted>(DigestReply.validate("""{"observations":["Spending on {cat.entertainment.betting} rose by {up.h1}."]}""", p))
        assertEquals("Spending on Betting rose by KSh 250.", DigestReply.fill(r.observations.single(), p))
        assertTrue(DigestPrompt.SYSTEM.contains("You may say how much went to any category, by placeholder; never advise about it or name a product, lender or bookmaker."))
    }

    @Test
    fun `exact amounts and escapes do not depend on the locale`() {
        val saved = Locale.getDefault()
        try {
            for (tag in listOf("fa", "ar-EG", "hi-IN-u-nu-deva")) {
                Locale.setDefault(Locale.forLanguageTag(tag))
                assertEquals("KSh 1,234.50", formatExact(Money(123450)), tag)
                assertEquals("KSh 0.05", formatExact(Money(5)), tag)
                assertEquals("\"\\u2028\\u0001\"", Json.render(Json.str(" \u0001")), tag)
            }
        } finally {
            Locale.setDefault(saved)
        }
    }

    @Test
    fun `rounding - every amount to the nearest ten shillings, half away from zero`() {
        assertEquals(0L, roundForDigest(0))
        assertEquals(0L, roundForDigest(499))
        assertEquals(1000L, roundForDigest(500))
        assertEquals(123000L, roundForDigest(123499))
        assertEquals(124000L, roundForDigest(123500))
        assertEquals(-124000L, roundForDigest(-123500))
        assertEquals(-123000L, roundForDigest(-123499))
        assertEquals("KSh 1,230", formatRounded(Money(123499), signed = false))
        assertEquals("+KSh 1,240", formatRounded(Money(123500), signed = true))
        assertEquals("-KSh 1,240", formatRounded(Money(-123500), signed = true))
        assertEquals("-KSh 10", formatRounded(Money(-500), signed = false))
        assertEquals("KSh 0", formatRounded(Money(-499), signed = true))
        assertEquals("KSh 0", formatRounded(Money(0), signed = true))
        assertEquals("USD 1,000,000", formatRounded(Money(1000L * 1000 * 100, "USD"), signed = false))
        assertEquals("KSh 1,234.56", formatExact(Money(123456)))
        assertEquals("-KSh 1,234.05", formatExact(Money(-123405)))
        assertEquals("KSh 1,234.05", formatExact(Money(-123405), unsigned = true))
        assertEquals("KSh 999", formatExact(Money(99900)))
        assertEquals("KSh 0.50", formatExact(Money(50)))
        assertEquals("1,000", grouped(1000))
        assertEquals("100", grouped(100))
        assertEquals("12%", formatShare(1249))
        assertEquals("13%", formatShare(1250))
        assertEquals("0%", formatShare(49))
        assertEquals("Java House", titleCase("java  house"))
        assertTrue(DigestRules.ROUNDING_NOTE.contains(DigestRules.ROUND_TO_SHILLINGS.toString()))
    }

    @Test
    fun `nothing private in toString`() {
        val p = DigestFixture.payload()
        assertEquals("DigestPayload(keys=${p.fills.size}, hidden)", p.toString())
        assertFalse(p.fills.values.joinToString().lowercase().let { s -> listOf("naivas", "ksh", "jane").any { it in s } })
    }
}
