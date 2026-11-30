package codes.godwill.themis.core.digest

import codes.godwill.themis.core.digest.ObservationProblem.BANNED_WORD
import codes.godwill.themis.core.digest.ObservationProblem.CURRENCY_WORD
import codes.godwill.themis.core.digest.ObservationProblem.NON_LATIN
import codes.godwill.themis.core.digest.ObservationProblem.PLACEHOLDER_ADJACENT
import codes.godwill.themis.core.digest.ObservationProblem.WRONG_DIRECTION
import codes.godwill.themis.core.digest.ObservationProblem.DIGIT
import codes.godwill.themis.core.digest.ObservationProblem.EMPTY
import codes.godwill.themis.core.digest.ObservationProblem.MALFORMED_PLACEHOLDER
import codes.godwill.themis.core.digest.ObservationProblem.NAME_NOT_IN_PAYLOAD
import codes.godwill.themis.core.digest.ObservationProblem.NOT_TEXT
import codes.godwill.themis.core.digest.ObservationProblem.NUMBER_IN_WORDS
import codes.godwill.themis.core.digest.ObservationProblem.OVER_LIMIT
import codes.godwill.themis.core.digest.ObservationProblem.PHONE_OR_ID
import codes.godwill.themis.core.digest.ObservationProblem.TOO_LONG
import codes.godwill.themis.core.digest.ObservationProblem.UNKNOWN_PLACEHOLDER
import codes.godwill.themis.core.insights.Basis
import codes.godwill.themis.core.insights.Comparison
import codes.godwill.themis.core.insights.Confidence
import codes.godwill.themis.core.insights.Dimension
import codes.godwill.themis.core.insights.Insight
import codes.godwill.themis.core.insights.InsightKind
import codes.godwill.themis.core.insights.InsightValue
import codes.godwill.themis.core.insights.Templates
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DigestReplyTest {
    /** The fixture's payload, plus a betting category so a banned word can sit inside a placeholder key. */
    private val payload: DigestPayload = run {
        val all = DigestFixture.insights()
        val betting = Insight(
            InsightKind.TOP_SHARE, YearMonth.of(2026, 11), Templates.TOP_SHARE,
            mapOf("subject" to InsightValue.Subject(Dimension.LEAF_CATEGORY, "entertainment.betting")),
            Basis(Comparison.NONE, 80, 6, Confidence.HIGH), 0,
        )
        DigestPayload.build(all, DigestFixture.headlineOf(all) + betting, setOf(DigestFixture.bakeryId))
    }

    private val good = "Spending at {M1} came to {total.M1}, the largest of any business."

    private fun reply(vararg observations: String): String =
        Json.render(Json.obj("observations" to JsonValue.Arr(observations.map { Json.str(it) })))

    private fun validate(text: String) = DigestReply.validate(text, payload)

    private fun accepted(text: String) = assertIs<DigestReplyResult.Accepted>(validate(text))

    private fun rejected(text: String, reason: ReplyRejection): DigestReplyResult.Rejected {
        val r = assertIs<DigestReplyResult.Rejected>(validate(text))
        assertEquals(reason, r.reason)
        return r
    }

    /**
     * A word written capitalised in the middle of a sentence is also read as a name, and dropped
     * unless the payload holds it (the name check, full detail): [problems] plus that, for [word].
     */
    private fun alsoName(word: String, vararg problems: ObservationProblem): Array<ObservationProblem> {
        val name = word.first().isUpperCase() && Regex("\\p{L}+").findAll(word.lowercase()).any { it.value !in payload.vocabulary && it.value !in DigestReply.ALWAYS_NAMEABLE }
        return (problems.toList() + if (name) listOf(NAME_NOT_IN_PAYLOAD) else emptyList()).toTypedArray()
    }

    /** One bad observation beside a good one: the bad one is dropped with exactly [problems]. */
    private fun assertDropped(bad: String, vararg problems: ObservationProblem) {
        val r = accepted(reply(good, bad))
        assertEquals(1, r.observations.size, "only the good observation is kept: $bad")
        assertEquals(listOf(ObservationFinding(1, problems.toSet())), r.dropped, bad)
    }

    @Test
    fun `a valid reply is accepted and filled from the app's own unrounded figures`() {
        val r = accepted(
            reply(
                good,
                "{cat.food} took {share.food} of spending, up by {up.food} on the same days last month.",
                "Is the new spending at {M3} a one-off?",
                "  Fees came to {fees.total}, and {M2} cost {up.M2} more than last month.  ",
                "Spending on {cat.entertainment.betting} has a category of its own; one of {count.balance_gaps} gap needs a look.",
            ),
        )
        assertEquals(emptyList(), r.dropped)
        assertEquals(5, r.observations.size)
        assertEquals(listOf("M1", "total.M1"), r.observations[0].placeholders)
        val filled = r.observations.map { DigestReply.fill(it, payload) }
        assertEquals("Spending at Naivas came to KSh 2,400, the largest of any business.", filled[0])
        assertEquals("Food took 59% of spending, up by KSh 2,660 on the same days last month.", filled[1])
        assertEquals("Is the new spending at Sunrise Bakery a one-off?", filled[2])
        // Exact, not the rounded figures that were sent (KSh 40 and KSh 610); a stand-in back to its name on the phone.
        assertEquals("Fees came to KSh 35, and Example Corner Shop cost KSh 605 more than last month.", filled[3])
        assertEquals("Spending on Betting has a category of its own; one of 1 gap needs a look.", filled[4])
        // The app's own display names for stand-ins.
        assertEquals("Fees came to KSh 35, and Corner shop (owner's label) cost KSh 605 more than last month.",
            DigestReply.fill(r.observations[3], payload) { if (it.counterparty == DigestFixture.cornerShopId) "Corner shop (owner's label)" else it.sharedName ?: "?" })
    }

    @Test
    fun `default names - shared name, else the identity's own words, never empty`() {
        val p = DigestFill.StandIn(codes.godwill.themis.core.categories.CounterpartyId.person("JANE EXAMPLE", "0700000042")!!, true, null)
        assertEquals("Jane Example", DigestReply.defaultName(p))
        assertEquals("Someone", DigestReply.defaultName(DigestFill.StandIn(codes.godwill.themis.core.categories.CounterpartyId("p:|700000042"), true, null)))
        assertEquals("A business", DigestReply.defaultName(DigestFill.StandIn(codes.godwill.themis.core.categories.CounterpartyId("m:"), false, null)))
        assertEquals("Shared", DigestReply.defaultName(DigestFill.StandIn(DigestFixture.cornerShopId, false, "Shared")))
        assertEquals("Example Corner Shop", DigestReply.defaultName(DigestFill.StandIn(DigestFixture.cornerShopId, false, null)))
    }

    @Test
    fun `a digit outside a placeholder rejects the whole reply`() {
        for (bad in listOf(
            "Spending at {M1} rose by 3 times.",
            "Spending at {M1} was KSh {total.M1}0.",
            "Full-width digits count: ５ times at {M1}.",
            "Other scripts count: ٣ times at {M1}.",
            "Superscripts count: x² at {M1}.",
        )) {
            val r = rejected(reply(good, bad), ReplyRejection.FIGURE_IN_TEXT)
            assertTrue(r.findings.single().problems.contains(DIGIT), "a digit is found")
            assertEquals(1, r.findings.single().index)
        }
    }

    @Test
    fun `a phone number or ID shape rejects the whole reply`() {
        for (bad in listOf(
            "Call 0700000042 about {M1}.",
            "Call 0700 000 042 about {M1}.",
            "Call +254 about {M1}.",
            "The payment QZ12AB34 at {M1}.",
            "Digits joined by dashes 12-34-5 at {M1}.",
        )) {
            val r = rejected(reply(good, bad), ReplyRejection.FIGURE_IN_TEXT)
            assertEquals(setOf(DIGIT, PHONE_OR_ID) + if (bad.contains("QZ")) setOf(NAME_NOT_IN_PAYLOAD) else emptySet(), r.findings.single().problems)
        }
        // A short digit run is a figure, but not a phone or ID shape.
        assertEquals(setOf(DIGIT), rejected(reply("About 1234 at {M1}."), ReplyRejection.FIGURE_IN_TEXT).findings.single().problems)
        // Inside a placeholder key a digit is fine.
        accepted(reply("Spending at {M1} rose by {up.M1}."))
    }

    @Test
    fun `figures refuse the reply, every other problem only drops the observation`() {
        assertEquals(setOf(DIGIT, PHONE_OR_ID, PLACEHOLDER_ADJACENT, CURRENCY_WORD), ObservationProblem.values().filter { it.rejectsReply }.toSet())
    }

    @Test
    fun `a placeholder the payload does not hold drops the observation`() {
        assertDropped("Rent came to {total.rent}.", UNKNOWN_PLACEHOLDER)
        assertDropped("Spending at {M9} rose.", UNKNOWN_PLACEHOLDER)
        assertDropped("Spending at {m1} rose.", UNKNOWN_PLACEHOLDER)
        assertDropped("Spending in {cat.finance} rose.", UNKNOWN_PLACEHOLDER)
    }

    @Test
    fun `a malformed placeholder drops the observation`() {
        assertDropped("Spending on {cat.food rose.", MALFORMED_PLACEHOLDER)
        assertDropped("Spending at {total food} rose.", MALFORMED_PLACEHOLDER)
        assertDropped("Spending at {} rose.", MALFORMED_PLACEHOLDER)
        assertDropped("Spending on cat.food} rose.", MALFORMED_PLACEHOLDER)
        assertDropped("Spending at {{M1}} rose.", MALFORMED_PLACEHOLDER)
    }

    @Test
    fun `every banned word drops the observation, in any case and any disguise`() {
        val words = listOf(
            "should", "must", "invest", "investing", "investment", "loan", "loans", "borrow", "borrowing", "save money", "saving money", "saves money", "betting", "bet", "bets", "crypto", "cryptocurrency", "stock", "stocks",
            "recommend", "recommended", "recommendation", "SHOULD", "Must", "mustn't", "shouldn\u2019t", "shouldnt",
        )
        for (w in words) assertDropped("You $w think about {M1}.", *alsoName(w, BANNED_WORD))
        assertDropped("You ｓｈｏｕｌｄ look at {M1}.", BANNED_WORD) // full-width letters
        assertDropped("You sh​ould look at {M1}.", BANNED_WORD) // a zero-width space inside the word
        assertDropped("You sho­uld look at {M1}.", BANNED_WORD) // a soft hyphen inside the word
    }

    @Test
    fun `words that only contain a banned word are fine`() {
        accepted(reply("The best week at {M1} was a busy one.", "A shoulder of the month at {M1}.", "A mustard purchase at {M1}.", "Stockings at {M1}?"))
            .let { assertEquals(emptyList(), it.dropped) }
    }

    @Test
    fun `numbers in words drop the observation`() {
        for (w in listOf("zero", "two", "three", "ten", "twelve", "fifteen", "nineteen", "twenty", "ninety", "hundred", "thousands", "million", "billion", "a dozen", "percent", "per cent")) {
            assertDropped("Spending at {M1} rose $w.", NUMBER_IN_WORDS)
        }
        assertDropped("Spending at {M1} rose by half a %.", NUMBER_IN_WORDS)
        accepted(reply("One of the largest was {M1}, often at the canteen.")).let { assertEquals(emptyList(), it.dropped) }
    }

    @Test
    fun `length limits - each observation and how many`() {
        val exactly = "Spending at {M1} " + "a".repeat(DigestReply.MAX_OBSERVATION_CHARS - "Spending at {M1} .".length) + "."
        assertEquals(DigestReply.MAX_OBSERVATION_CHARS, exactly.length)
        accepted(reply(exactly)).let { assertEquals(emptyList(), it.dropped) }
        assertDropped(exactly + "a", TOO_LONG)

        val six = (1..DigestReply.MAX_OBSERVATIONS).map { good }.toTypedArray()
        assertEquals(DigestReply.MAX_OBSERVATIONS, accepted(reply(*six)).observations.size)
        val seven = accepted(reply(*six, good))
        assertEquals(DigestReply.MAX_OBSERVATIONS, seven.observations.size)
        assertEquals(listOf(ObservationFinding(DigestReply.MAX_OBSERVATIONS, setOf(OVER_LIMIT))), seven.dropped)
    }

    @Test
    fun `an empty or non-text observation is dropped`() {
        assertDropped("   ", EMPTY)
        val r = accepted("""{"observations":["$good",7,null,{"text":"x"}]}""")
        assertEquals(listOf(1, 2, 3).map { ObservationFinding(it, setOf(NOT_TEXT)) }, r.dropped)
    }

    @Test
    fun `the whole reply - strict JSON, one shape, a size limit, something left`() {
        rejected("", ReplyRejection.NOT_JSON)
        rejected("Here you go: " + reply(good), ReplyRejection.NOT_JSON)
        rejected("```json\n" + reply(good) + "\n```", ReplyRejection.NOT_JSON)
        rejected(reply(good) + "{}", ReplyRejection.NOT_JSON)
        rejected("""{"observations":["$good"],"observations":["$good"]}""", ReplyRejection.NOT_JSON)
        rejected("""{"observations":["$good",]}""", ReplyRejection.NOT_JSON)
        rejected("""{'observations':['$good']}""", ReplyRejection.NOT_JSON)
        rejected("""["$good"]""", ReplyRejection.WRONG_SHAPE)
        rejected("""{"observations":"$good"}""", ReplyRejection.WRONG_SHAPE)
        rejected("""{"observations":["$good"],"note":"hi"}""", ReplyRejection.WRONG_SHAPE)
        rejected("""{"Observations":["$good"]}""", ReplyRejection.WRONG_SHAPE)
        rejected("{}", ReplyRejection.WRONG_SHAPE)
        rejected("""{"observations":[]}""", ReplyRejection.NOTHING_LEFT)
        val none = rejected(reply("You should look at {M1}.", "{total.rent}"), ReplyRejection.NOTHING_LEFT)
        assertEquals(listOf(ObservationFinding(0, setOf(BANNED_WORD)), ObservationFinding(1, setOf(EMPTY, UNKNOWN_PLACEHOLDER))), none.findings)

        // The size limit counts the raw reply, whitespace and all.
        val body = reply(good)
        val padded = body + " ".repeat(DigestReply.MAX_REPLY_CHARS - body.length)
        assertEquals(DigestReply.MAX_REPLY_CHARS, padded.length)
        accepted(padded)
        rejected("$padded ", ReplyRejection.TOO_LONG)
        accepted("\n " + body + "\n")
    }

    @Test
    fun `a figure anywhere rejects even when other observations would be dropped`() {
        val r = rejected(reply("You should look at {M1}.", "It came to 5 times.", good), ReplyRejection.FIGURE_IN_TEXT)
        assertEquals(listOf(ObservationFinding(0, setOf(BANNED_WORD)), ObservationFinding(1, setOf(DIGIT))), r.findings)
    }

    @Test
    fun `the shape the prompt asks for passes`() {
        val example = DigestPrompt.SYSTEM.substringAfter("in this shape: ").substringBefore("]}.") + "]}"
        val r = assertIs<DigestReplyResult.Accepted>(DigestReply.validate(example, DigestFixture.payload()))
        assertEquals(DigestPrompt.EXAMPLES.size, r.observations.size)
        assertEquals(emptyList(), r.dropped)
    }

    @Test
    fun `a placeholder run into a letter, a digit, a sign or another placeholder rejects the whole reply`() {
        // The reviewer's five: each builds a figure out of placeholders.
        for (bad in listOf(
            "You spent KSh {count.balance_gaps} at {M1}.",
            "There were {count.balance_gaps}{count.first_time_recipients} new payees.",
            "{M1} came to {total.M1}{count.balance_gaps}.",
            "Fees were {count.first_time_recipients}k this month.",
            "Spending was {share.food}{share.food} at {M1}.",
        )) {
            val r = rejected(reply(good, bad), ReplyRejection.FIGURE_IN_TEXT)
            assertEquals(1, r.findings.single().index, bad)
            assertTrue(r.findings.single().problems.any { it == PLACEHOLDER_ADJACENT || it == CURRENCY_WORD }, bad)
        }
        assertEquals(setOf(CURRENCY_WORD), rejected(reply("You spent KSh {count.balance_gaps} at {M1}."), ReplyRejection.FIGURE_IN_TEXT).findings.single().problems)
        for (bad in listOf(
            "{count.balance_gaps}{count.first_time_recipients} new payees came up.",
            "Payees numbered {count.first_time_recipients}k this month.",
            "Payees numbered k{count.first_time_recipients} this month.",
            "Payees numbered {count.first_time_recipients}.{count.balance_gaps} this month.",
            "Payees numbered {count.first_time_recipients},{count.balance_gaps} this month.",
            "Payees numbered {count.first_time_recipients}'{count.balance_gaps} this month.",
            "Spending at {M1} came to -{total.M1} this month.",
            "Spending at {M1} came to +{total.M1} this month.",
            "Spending at {M1} came to {total.M1}/{total.M2} this month.",
        )) assertEquals(setOf(PLACEHOLDER_ADJACENT), rejected(reply(bad), ReplyRejection.FIGURE_IN_TEXT).findings.single().problems, bad)
        // Whitespace, punctuation and the edges of the text are fine.
        val ok = accepted(reply(
            "{M1}'s spending rose by {up.M1} on the same days last month.",
            "Spending at {M1}, {M2} and {M3} came to the most.",
            "The most went to \"{M1}\" (a shop) this month.",
            "Spending at {M1} came to {total.M1}.",
        ))
        assertEquals(emptyList(), ok.dropped)
    }

    @Test
    fun `a currency word or sign outside a placeholder rejects the whole reply`() {
        for (w in listOf("KSh", "KES", "Ksh", "kshs", "Sh", "shilling", "shillings", "bob", "USD", "dollars", "euros", "cents", "$", "€", "£", "₹", "/=")) {
            val r = rejected(reply(good, "Spending at {M1} came to $w {total.M1} today."), ReplyRejection.FIGURE_IN_TEXT)
            assertEquals(ObservationFinding(1, alsoName(w, CURRENCY_WORD).toSet()), r.findings.single(), w)
        }
        // A currency word inside a placeholder's fill is the app's own.
        assertEquals("Spending at Naivas came to KSh 2,400.", DigestReply.fill(accepted(reply("Spending at {M1} came to {total.M1}.")).observations.single(), payload))
    }

    @Test
    fun `advice and financial products in other words are dropped`() {
        for (bad in listOf(
            "Consider spending less at {M1}.",
            "It would be wise to cut back at {M1}.",
            "It would be better to look at {M1}.",
            "Try to reduce spending at {M1}.",
            "You could spend less at {M1}.",
            "You might want to avoid {M1}.",
            "You need to set a budget for {cat.food}.",
            "You ought to watch {M1}.",
            "Make sure to watch {M1}.",
            "I suggest a savings plan, not {M1}.",
            "We advise a look at {M1}.",
            "Gambling at {M1} is a concern.",
            "A fuliza overdraft could cover {M1}.",
            "An m-shwari balance could cover {M1}.",
            "Open a money market fund instead of {M1}.",
            "A unit trust beats {M1}.",
            "A sacco or chama beats {M1}.",
            "Lending to friends costs more than {M1}.",
            "A lender could cover {M1}.",
            "Take a credit card to pay {M1}.",
            "Buy shares rather than pay {M1}.",
            "A mortgage or insurance beats {M1}.",
            "Bonds, forex and a trading account beat {M1}.",
            "A pension beats {M1}.",
            "Put the rest in savings after {M1}.",
            "Shares took part of {M1} this time.",
            "A lottery jackpot beats {M1}.",
            "A loan could cover {M1}.",
            "Borrowing could cover {M1}.",
        )) assertDropped(bad, BANNED_WORD)
        // Ordinary words that merely start the same way, and the app's own category names inside placeholders, are fine.
        accepted(reply("Spending at {M1} came up often.", "Is {M1} a regular place to shop?", "Spending on {cat.entertainment.betting} came to the least.")).let { assertEquals(emptyList(), it.dropped) }
    }

    @Test
    fun `each word of advice, product, lending and betting drops the observation on its own`() {
        // A fixed list, not read from the checker's own: removing a word from the checker fails here.
        for (w in listOf(
            "consider", "try to", "you could", "you might", "need to", "ought", "avoid", "cut back", "reduce", "suggest", "advise",
            "make sure", "budget", "it would be wise", "it would be better", "it would be best",
            "gamble", "gambling", "lend", "lending", "lender", "credit card", "credit score", "overdraft", "Fuliza", "M-Shwari", "mshwari", "SACCO", "chama",
            "savings account", "savings plan", "mortgage", "insurance", "money market", "unit trust", "bond", "bonds", "forex", "trading account",
            "buy shares", "selling shares", "pension", "lottery", "jackpot", "loan", "loans", "borrow", "borrowing",
        )) assertDropped("Is {M1} where $w came up?", *alsoName(w, BANNED_WORD))
    }

    @Test
    fun `every banned word the prompt names drops the observation`() {
        assertEquals(DigestReply.bannedPattern(DigestReply.ADVICE + DigestReply.PRODUCTS), DigestReply.BANNED.pattern)
        for (b in DigestReply.BANNED_WORDS) {
            assertTrue(Regex(b.regex.replace(" ", "\\s+"), RegexOption.IGNORE_CASE).matches(b.word), "the word ${b.word} is an instance of its pattern")
            assertTrue(DigestPrompt.SYSTEM.contains(b.word), "the prompt names ${b.word}")
            assertDropped("Is {M1} where ${b.word} came up?", *alsoName(b.word, BANNED_WORD))
        }
    }

    @Test
    fun `look-alike letters, combining marks and direction overrides cannot hide a word`() {
        assertDropped("You ѕhould look at {M1}.", NON_LATIN) // Cyrillic dze
        assertDropped("You shоuld look at {M1}.", NON_LATIN) // Cyrillic o
        assertDropped("You s̶hould look at {M1}.", BANNED_WORD) // a combining overlay
        assertDropped("You sh͏ould look at {M1}.", BANNED_WORD) // a grapheme joiner
        assertDropped("You sho︀uld look at {M1}.", BANNED_WORD) // a variation selector
        assertDropped("You śhould look at {M1}.", BANNED_WORD) // an accented letter
        assertDropped("You śhould look at {M1}.", BANNED_WORD) // a combining accent
        assertDropped("‮You should look at {M1}.", BANNED_WORD) // a direction override
        assertDropped("A lone \ud800 surrogate at {M1}.", NON_LATIN)
        assertDropped("Spending at {M1} rose 三 times.", NON_LATIN)
        // Latin letters with accents are still Latin.
        accepted(reply("The café at {M1} came up often.")).let { assertEquals(emptyList(), it.dropped) }
    }

    @Test
    fun `numbers in other languages, Roman numerals and words of ratio are dropped`() {
        for (bad in listOf(
            "Spending at {M1} rose mbili times.",
            "Spending at {M1} was elfu tatu.",
            "Spending at {M1} rose deux fois.",
            "Spending at {M1} rose XII times.",
            "Spending at {M1} rose Ⅻ times.",
            "Spending at {M1} doubled.",
            "Spending at {M1} rose twice as fast.",
            "Spending at {M1} fell by half.",
            "Spending at {M1} rose a couple of times.",
            "Spending at {M1} tripled.",
            "Spending at {M1} was a quarter of the total.",
            "You spent a grand at {M1}.",
            "Spending at {M1} came to laki moja.",
            "About a third of it went to {M1}.",
            "Roughly a fifth went to {M1}.",
            "You paid {M1} thrice.",
            "A tenner short at {M1}.",
            "Nil left after {M1}.",
        )) assertDropped(bad, *if (bad.contains("XII") || bad.contains("Ⅻ")) arrayOf(NUMBER_IN_WORDS, NAME_NOT_IN_PAYLOAD) else arrayOf(NUMBER_IN_WORDS))
        accepted(reply("Spending at {M1} was the first in a month.", "I see that {M1} came up often.")).let { assertEquals(emptyList(), it.dropped) }
    }

    @Test
    fun `a direction word against the change key's direction drops the observation`() {
        val oct = codes.godwill.themis.core.insights.Fx.card("oct-uber", codes.godwill.themis.core.insights.Fx.ms(2026, 10, 9), 900, "UBER *TRIP")
        val l = DigestFixture.ledger().let { l -> l.copy(entries = (l.entries + oct).sortedBy { it.occurredAtMs }) }
        val p = DigestPayload.build(DigestFixture.insights(l), emptyList())
        fun check(text: String) = DigestReply.validate(reply("Spending at {M1} came to {total.M1}.", text), p)
        // The reviewer's case: transport fell, and the reply says it rose.
        val r = assertIs<DigestReplyResult.Accepted>(check("Spending on {cat.transport} rose by {down.transport}."))
        assertEquals(listOf(ObservationFinding(1, setOf(WRONG_DIRECTION))), r.dropped)
        for (bad in listOf("Spending on {cat.food} fell by {up.food}.", "Spending on {cat.transport} went up by {down.transport}.", "Spending on {cat.transport} was higher by {down.transport}.")) {
            assertEquals(listOf(ObservationFinding(1, setOf(WRONG_DIRECTION))), assertIs<DigestReplyResult.Accepted>(check(bad)).dropped, bad)
        }
        assertEquals(emptyList(), assertIs<DigestReplyResult.Accepted>(check("Spending on {cat.transport} fell by {down.transport}.")).dropped)
        assertEquals(emptyList(), assertIs<DigestReplyResult.Accepted>(check("Spending on {cat.food} rose by {up.food}.")).dropped)
    }

    @Test
    fun `fewer than two words of the model's own drop the observation`() {
        assertDropped("{total.M1}", EMPTY)
        assertDropped("{M1}", EMPTY)
        assertDropped("{M1}: {total.M1}.", EMPTY)
        assertDropped("{M1} rose.", EMPTY)
        accepted(reply("{M1} rose again.")).let { assertEquals(emptyList(), it.dropped) }
    }

    @Test
    fun `the reply is not trimmed - only JSON's own whitespace may stand around it`() {
        for (pre in listOf(" ", "\u000b", "　", "﻿", " ", "\u0000")) {
            rejected(pre + reply(good), ReplyRejection.NOT_JSON)
            rejected(reply(good) + pre, ReplyRejection.NOT_JSON)
        }
        accepted(" \t\r\n" + reply(good) + " \t\r\n")
    }

    @Test
    fun `results carry no text`() {
        val r = accepted(reply(good, "Rent came to {total.rent}."))
        assertEquals("DigestObservation(placeholders=2)", r.observations[0].toString())
        assertTrue(!r.toString().contains("Rent") && !r.toString().contains("Spending"))
    }
}
