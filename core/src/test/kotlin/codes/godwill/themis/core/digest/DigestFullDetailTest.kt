package codes.godwill.themis.core.digest

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.engine.Gap
import codes.godwill.themis.core.engine.MatchBasis
import codes.godwill.themis.core.engine.Transfer
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.insights.Fx
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Full detail: everything useful for insight goes, identifiers never do. Every value is synthetic. */
class DigestFullDetailTest {
    private val asOf = DigestFixture.asOf
    private val today: LocalDate = DigestPeriod.dateOf(asOf)

    /** Sentinels planted in free text and in fields that must never be sent. */
    private val phone = "0700000099"
    private val txId = "TEST0000001"
    private val link = "https://example.test/r/abc"
    private val ending = "XX0000"
    private val noteWithIds = "lunch with JANE, call $phone, ref $txId, receipt $link, acct $ending"

    private fun detail(ledger: codes.godwill.themis.core.engine.Ledger = DigestFixture.ledger()) = DigestDetail(
        ledger,
        categoryOf = DigestFixture::categoryOf,
        notes = ledger.entries.associate { it.key to noteWithIds },
        labels = ledger.entries.associate { it.key to setOf("work trip", "ref $txId") },
    )

    private fun full(kind: SummaryKind = SummaryKind.MONTH_SO_FAR, ledger: codes.godwill.themis.core.engine.Ledger = DigestFixture.ledger()): DigestPayload {
        val all = DigestFixture.insights(ledger)
        return DigestPayload.forPeriod(DigestScope.FULL_DETAIL, DigestPeriod.of(kind, today), asOf, detail(ledger), all, DigestFixture.headlineOf(all))
    }

    private fun entries(p: DigestPayload): List<Map<String, JsonValue>> =
        (p.json.fields["entries"] as JsonValue.Arr).items.map { (it as JsonValue.Obj).fields }

    private fun str(v: JsonValue?) = (v as? JsonValue.Str)?.value

    @Test
    fun `full detail sends names, exact amounts, dates, times, notes, labels and categories`() {
        val p = full()
        val json = p.toJson()
        val list = entries(p)
        assertTrue(list.isNotEmpty())
        val jane = list.first { str(it["counterparty"]) == DigestFixture.PERSON_NAME && str(it["date"]) == "2026-11-04" && str(it["time"]) == "09:00" }
        assertEquals("period", str(jane["span"]))
        // The provider's printed balance goes: it is insight (what is left), not an identifier.
        assertEquals("KSh 98,765.43", str(jane["balance_after"]))
        assertEquals("a person", str(jane["counterparty_is"]))
        assertEquals("KSh 1,500", str(jane["amount"]))
        assertEquals("KSh 25", str(jane["fee"]))
        assertEquals("Airtel Money", str(jane["account"]))
        assertEquals("out", str(jane["direction"]))
        assertEquals("2026-11-04", str(jane["date"]))
        assertEquals("09:00", str(jane["time"]))
        assertEquals("spending", str(jane["counts_as"]))
        assertEquals("Family", str(jane["category"]))
        assertEquals("People", str(jane["category_group"]))
        // The note and labels go, with the identifiers in them taken out.
        assertEquals("lunch with JANE, call, ref, receipt acct", str(jane["note"]))
        assertEquals(listOf("ref", "work trip"), (jane["labels"] as JsonValue.Arr).items.map { str(it) })
        // A card payment's place and country go: where money is spent is insight.
        assertTrue(json.contains(DigestFixture.CARD_LOCATION))
        // Amounts are exact, not rounded: KSh 905 stays 905.
        assertTrue(json.contains("KSh 905\""))
        assertEquals(DigestRules.SCHEMA_FULL, str(p.json.fields["schema"]))
        assertEquals(DigestRules.EXACT_NOTE, str(p.json.fields["amounts"]))
        // A person is named in the values too, with exact totals: nothing is withheld.
        assertTrue(p.fills.values.filterIsInstance<DigestFill.StandIn>().any { it.isPerson && it.sharedName == DigestFixture.PERSON_NAME })
    }

    @Test
    fun `never a phone number, account number or ending, transaction ID, reference or link`() {
        val p = full()
        val json = p.toJson().lowercase()
        for ((i, s) in listOf(
            phone, phone.drop(1), txId, link, "example.test", "https", ending,
            DigestFixture.PERSON_NUMBER, DigestFixture.PERSON_NUMBER.drop(1), DigestFixture.ACCOUNT_REFERENCE, DigestFixture.ACCOUNT_ENDING,
            DigestFixture.TRANSACTION_ID, "msg:",
        ).withIndex()) assertFalse(json.contains(s.lowercase()), "sentinel #$i is not sent")
        assertFalse(Regex("\\d{5,}").containsMatchIn(json.replace(Regex("\"\\d{4}-\\d{2}-\\d{2}"), "")), "no run of five digits outside a date")
        // A month starting on the 2nd of history is not covered for last month against the month before.
        assertFalse(((full(SummaryKind.MONTH).json.fields["comparison"] as JsonValue.Obj).fields["history_covers_it"] as JsonValue.Bool).value)
    }

    @Test
    fun `scrub takes identifiers out of any text and keeps the words`() {
        assertEquals("JANE EXAMPLE", DigestText.scrub("JANE EXAMPLE 0700 000 099", 60))
        assertEquals("JANE EXAMPLE", DigestText.scrub("JANE EXAMPLE +254700000099", 60))
        assertEquals("Paybill acct", DigestText.scrub("Paybill acct XX9999", 60))
        assertEquals("card", DigestText.scrub("card ****9999", 60))
        assertEquals("see", DigestText.scrub("see www.example.test/x?a=1", 60))
        assertEquals("mail", DigestText.scrub("mail jane@example.test", 60))
        assertEquals("ref", DigestText.scrub("ref QZ12AB34CD", 60))
        assertEquals("NAIVAS WESTLANDS 2", DigestText.scrub("NAIVAS WESTLANDS 2", 60))
        assertNull(DigestText.scrub("0700000099", 60))
        assertNull(DigestText.scrub(null, 60))
        assertEquals("a b", DigestText.scrub("a\u0000\nb", 60))
        assertEquals(5, DigestText.scrub("abcdefghij", 5)!!.length)
        // The reviewer's cases: links without a scheme, other separators and scripts, named endings, short references.
        for (bad in listOf(
            "see example.test/pay", "site pay.example.co.ke", "pay bit.ly/abc123x now", "call 0700_000_001", "call 0700,000,001",
            "phone ０７００００００９９", "phone ٠٧٠٠٠٠٠٠٩٩",
            "card ending 9999", "acct ...9999", "acct …9999", "ref AB-1234", "ref ABC12", "mail jane@example",
        )) {
            val out = DigestText.scrub(bad, 280).orEmpty()
            assertFalse(Regex("(?U)\\d{4,}").containsMatchIn(out), bad)
            for (s in listOf("example.test", "bit.ly", ".co.ke", "@", "AB-", "ABC12")) assertFalse(out.contains(s), "$bad -> leaves $s")
        }
        // A business's own name with one dot stays: it is the name printed, not a link.
        assertEquals("AMAZON.COM", DigestText.scrub("AMAZON.COM", 60))
    }

    @Test
    fun `entries have keys the model can cite, filled with the app's own exact values`() {
        val p = full()
        val jane = entries(p).first { str(it["counterparty"]) == DigestFixture.PERSON_NAME && str(it["time"]) == "09:00" }
        val ref = str(jane["ref"])!!
        val reply = """{"observations":["You sent {$ref.counterparty} {$ref.amount} on {$ref.date} at {$ref.time}, plus a {$ref.fee} fee."]}"""
        val r = assertIs<DigestReplyResult.Accepted>(DigestReply.validate(reply, p))
        assertEquals("You sent JANE EXAMPLE KSh 1,500 on Wed 4 Nov at 09:00, plus a KSh 25 fee.", DigestReply.fill(r.observations.single(), p))
        // A key the entry does not have is unknown.
        val noBalance = """{"observations":["Its place was {$ref.place} that day."]}"""
        assertIs<DigestReplyResult.Rejected>(DigestReply.validate(noBalance, p)).let { assertEquals(ReplyRejection.NOTHING_LEFT, it.reason) }
    }

    @Test
    fun `a name the model writes must be one the payload holds`() {
        val p = full()
        val ok = """{"observations":["Your sends to Jane Example came up twice this week, all to {P1}.","Lunch at Sunrise Bakery was a treat."]}"""
        val r = DigestReply.validate(ok, p)
        // "twice" is a number word; the second line is fine: Sunrise Bakery is a name in the payload.
        val accepted = assertIs<DigestReplyResult.Accepted>(r)
        assertEquals(1, accepted.observations.size)
        assertEquals(setOf(ObservationProblem.NUMBER_IN_WORDS), accepted.dropped.single().problems)
        val made = """{"observations":["Lunch at Carrefour was a treat.","Lunch at Sunrise Bakery was a treat."]}"""
        val m = assertIs<DigestReplyResult.Accepted>(DigestReply.validate(made, p))
        assertEquals(setOf(ObservationProblem.NAME_NOT_IN_PAYLOAD), m.dropped.single().problems)
        // A capital at the start of a sentence, a weekday and the providers are always fine.
        val plain = """{"observations":["Friday was quiet on Airtel Money. Then {P1} came up."]}"""
        assertIs<DigestReplyResult.Accepted>(DigestReply.validate(plain, p)).let { assertEquals(emptyList(), it.dropped) }
    }

    @Test
    fun `words of buying and of a credit on the account are fine now, product advice is still dropped`() {
        val p = full()
        val r = assertIs<DigestReplyResult.Accepted>(
            DigestReply.validate(
                """{"observations":["You bought lunch at {M1} on a Friday.","A credit landed on your account after lunch.","Open a savings account instead of {M1}?"]}""",
                p,
            ),
        )
        assertEquals(2, r.observations.size)
        assertEquals(setOf(ObservationProblem.BANNED_WORD), r.dropped.single().problems)
    }

    @Test
    fun `transfers name their other side, refunds the payment they undo, gaps and balances are listed`() {
        val out = Fx.entry("t-out", Fx.ms(2026, 11, 10), 5000, EventKind.ACCOUNT_DEBIT, Provider.ABSA, Treatment.TRANSFER)
        val into = Fx.entry("t-in", Fx.ms(2026, 11, 10, 13), 5000, EventKind.RECEIPT, Provider.AIRTEL_MONEY, Treatment.TRANSFER)
            .copy(balanceAfter = Money(6000_00))
        val refund = Fx.entry("r-1", Fx.ms(2026, 11, 11), 300, EventKind.MERCHANT_REFUND, Provider.ABSA, Treatment.REFUND, refundOf = "nov-naivas", name = "NAIVAS WESTLANDS 2")
        val base = DigestFixture.ledger()
        val ledger = Fx.ledger(
            base.entries + listOf(out, into, refund),
            transfers = listOf(Transfer(out.key, into.key, MatchBasis.OWN_IDENTITY)),
            gaps = base.gaps + Gap(Fx.key("t-in"), Fx.key("r-1"), Money(-50_00)),
        )
        val p = full(ledger = ledger)
        val list = entries(p)
        fun ref(k: String) = list.first { e -> str(e["date"]) != null && list.indexOf(e) >= 0 && str(e["ref"]) == refOf(p, k, ledger) }
        val o = ref("t-out")
        val i = ref("t-in")
        assertEquals(str(i["ref"]), str(o["other_side"]))
        assertEquals(str(o["ref"]), str(i["other_side"]))
        assertTrue(str(o["counts_as"])!!.startsWith("transfer between your own accounts"))
        assertEquals("KSh 6,000", str(i["balance_after"]))
        val r = ref("r-1")
        assertEquals(refOf(p, "nov-naivas", ledger), str(r["undoes"]))
        val gaps = (p.json.fields["balance_gaps"] as JsonValue.Arr).items.map { (it as JsonValue.Obj).fields }
        assertTrue(gaps.any { str(it["amount"]) == "KSh 50" && str(it["direction"])!!.startsWith("money left") })
        val balances = (p.json.fields["latest_balances"] as JsonValue.Arr).items.map { (it as JsonValue.Obj).fields }
        assertTrue(balances.any { str(it["account"]) == "Airtel Money" })
    }

    /** The ref an entry got, worked out the way the builder does: the listed entries in time order. */
    private fun refOf(p: DigestPayload, key: String, ledger: codes.godwill.themis.core.engine.Ledger): String {
        val period = DigestPeriod.of(SummaryKind.MONTH_SO_FAR, today)
        val listed = ledger.entries.filter { it.occurredAtMs <= asOf && it.occurredAtMs >= period.comparison.fromMs }
            .sortedWith(compareBy({ it.occurredAtMs }, { it.key.value }))
        val i = listed.indexOfFirst { it.key == Fx.key(key) }
        assertTrue(i >= 0)
        assertEquals(listed.size, entries(p).size)
        return "e${i + 1}"
    }

    @Test
    fun `too many entries - the newest of the period are listed, the rest counted, and the totals still cover all`() {
        val many = (1..1200).map { i ->
            Fx.entry("bulk-$i", Fx.ms(2026, 11, 1 + (i % 19), i % 24, i % 60), 100 + i.toLong(), name = "SHOP EXAMPLE ${('A' + i % 26)}")
        }
        val ledger = Fx.ledger(many)
        val all = DigestFixture.insights(ledger)
        val period = DigestPeriod.of(SummaryKind.MONTH_SO_FAR, today)
        val p = DigestPayload.forPeriod(DigestScope.FULL_DETAIL, period, asOf, detail(ledger), all, DigestFixture.headlineOf(all))
        val json = p.toJson()
        assertTrue(json.toByteArray(Charsets.UTF_8).size <= DigestRules.MAX_PAYLOAD_BYTES, "within the size budget")
        // With the fixed instructions, under the 100,000 tokens of the cheaper rate even at a token a byte.
        assertTrue(DigestPrompt.requestBody(p).toByteArray(Charsets.UTF_8).size + 1_000 < 100_000)
        val listed = entries(p)
        assertTrue(listed.size in 1..DigestRules.MAX_ENTRIES)
        val left = (p.json.fields["entries_left_out"] as JsonValue.Obj).fields
        assertEquals((many.size - listed.size).toLong(), (left["period"] as JsonValue.Num).text.toLong())
        // The newest are the ones listed.
        val newest = many.sortedWith(compareByDescending<codes.godwill.themis.core.engine.LedgerEntry> { it.occurredAtMs }.thenByDescending { it.key.value }).take(listed.size)
        assertEquals(newest.map { it.amount }.toSet().size, newest.size.coerceAtMost(newest.map { it.amount }.toSet().size))
        assertEquals(DigestPeriod.dateOf(newest.first().occurredAtMs).toString(), str(listed.last()["date"]))
        // The period's money out is the engine's total of every entry, listed or not.
        val total = many.fold(Money(0)) { a, e -> a + e.amount }
        assertEquals(DigestFill.Amount(total), p.fills["period.money_out"])
        assertEquals(formatExact(total), (p.json.fields["values"] as JsonValue.Obj).fields["period.money_out"].let(::str))
    }

    @Test
    fun `totals only for the month is exactly the phase 9 payload`() {
        val all = DigestFixture.insights()
        val head = DigestFixture.headlineOf(all)
        val period = DigestPeriod.of(SummaryKind.MONTH_SO_FAR, today)
        val p = DigestPayload.forPeriod(DigestScope.TOTALS_ONLY, period, asOf, detail(), all, head)
        assertEquals(DigestPayload.build(all, head).toJson(), p.toJson())
        assertEquals(DigestPrompt.userMessage(DigestPayload.build(all, head)), DigestPrompt.userMessage(p))
    }

    @Test
    fun `totals only for a day or a week is rounded, nameless and lists no entry`() {
        val period = DigestPeriod(SummaryKind.WEEK, LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 8))
        val p = DigestPayload.forPeriod(DigestScope.TOTALS_ONLY, period, asOf, detail())
        val json = p.toJson().lowercase()
        assertNull(p.json.fields["entries"])
        for (s in DigestFixture.SENTINELS + listOf("naivas", "uber", "sunrise", "lunch", "work trip")) assertFalse(json.contains(s.lowercase()), s)
        assertEquals(DigestRules.ROUNDING_NOTE, str(p.json.fields["rounding"]))
        val values = (p.json.fields["values"] as JsonValue.Obj).fields.mapValues { str(it.value)!! }
        // KSh 6,665 of money out that week, rounded to the nearest 10 as sent; exact in the fill.
        assertEquals("KSh 6,670", values["period.money_out"])
        assertEquals(DigestFill.Amount(Money(6665_00)), p.fills["period.money_out"])
        // People this week is all one person's payments: its name is not sent and nor is its total.
        assertNull(values["period.total.people"])
        assertTrue(p.standIns.isEmpty())
    }

    @Test
    fun `a period payload is deterministic and its prompt line matches its span`() {
        assertEquals(full(SummaryKind.WEEK).toJson(), full(SummaryKind.WEEK).toJson())
        assertTrue(DigestPrompt.userMessage(full(SummaryKind.DAY)).startsWith(DigestPrompt.ask(SummaryKind.DAY) + "\n"))
        assertTrue(DigestPrompt.userMessage(full(SummaryKind.WEEK)).startsWith("Here is last week"))
        for (k in SummaryKind.entries) assertFalse(Regex("\\d").containsMatchIn(DigestPrompt.ask(k)))
    }

    @Test
    fun `changes are left out when the history does not reach the comparison`() {
        val p = full()
        // History starts on 2 September; this month so far is compared with 1 to 20 October: covered.
        assertEquals(true, (p.json.fields["comparison"] as JsonValue.Obj).fields["history_covers_it"].let { (it as JsonValue.Bool).value })
        val short = Fx.ledger(DigestFixture.ledger().entries.filter { it.occurredAtMs >= Fx.ms(2026, 11, 1) })
        val all = DigestFixture.insights(short)
        val q = DigestPayload.forPeriod(DigestScope.FULL_DETAIL, DigestPeriod.of(SummaryKind.MONTH_SO_FAR, today), asOf, detail(short), all, DigestFixture.headlineOf(all))
        assertFalse(((q.json.fields["comparison"] as JsonValue.Obj).fields["history_covers_it"] as JsonValue.Bool).value)
        assertTrue(q.placeholders.none { it == "up.money_out" || it == "down.money_out" })
        assertNotNull(q.fills["period.money_out"])
    }

    @Test
    fun `nothing private in toString`() {
        assertEquals("DigestDetail(hidden)", detail().toString())
        assertEquals("Text(hidden)", DigestFill.Text("JANE EXAMPLE").toString())
        assertFalse(CategoryNaming("Chama", "own1", "My groups").toString().contains("Chama"))
    }
}
