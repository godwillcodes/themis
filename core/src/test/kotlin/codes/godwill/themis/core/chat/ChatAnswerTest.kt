package codes.godwill.themis.core.chat

import codes.godwill.themis.core.Money
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.digest.JsonValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Reference filling, and the rule that no figure is shown unless a tool gave it. */
class ChatAnswerTest {
    private val k1 = TransactionKey.restore("msg:a")
    private val k2 = TransactionKey.restore("msg:b")

    private fun book(): FigureBook = FigureBook().apply {
        add(ChatValue.Amount(Money(1_234_550)), listOf(k1, k2), "money out") // f1: KSh 12,345.50
        add(ChatValue.Count(14), listOf(k1, k2), "payments") // f2
        add(ChatValue.When("Tue 3 Nov 2026"), listOf(k1), "when") // f3
        add(ChatValue.Amount(Money(-50_000), unsigned = true), listOf(k1), "change") // f4
        noteName("Naivas Westlands 2")
    }

    private fun shown(a: ChatAnswer) = a.plainText("[?]")

    @Test
    fun `references are filled with the app's exact figures and keep their entries`() {
        val a = ChatAnswer.parse("Food took {f1} across {f2} payments, the biggest on {f3}. That's down {f4} on October.", book())
        assertEquals("Food took KSh 12,345.50 across 14 payments, the biggest on Tue 3 Nov 2026. That's down KSh 500 on October.", shown(a))
        assertEquals(0, a.untraced)
        assertEquals(listOf("f1", "f2", "f3", "f4"), a.figures.map { it.ref })
        assertEquals(listOf(k1, k2), a.figures.first().entries)
    }

    @Test
    fun `a figure the model wrote itself is never shown`() {
        val cases = listOf(
            "You spent 12,345 on food." to 1,
            "You spent KSh 500 and then 1.5k more." to 2,
            "That was 12% of the month." to 1,
            "On 3/11 you paid {f1}." to 1,
            "Full-width ５００ shillings." to 1,
            "About two thousand went to rent and a million dreams." to 2,
            "Laki tatu ilienda." to 1,
            "It was {f99} in total." to 1,
            "It was {total.food} in total." to 1,
            "You spent KSh12345 on food." to 1,
            "You paid KES2,000 twice." to 2,
            "About 3x more." to 1,
            "Roughly Ⅻ payments." to 1,
            "That is twenty-five percent more than usual." to 1,
            "Spending doubled, with eleven payments." to 2,
            "Up 40 per cent on October." to 1,
        )
        for ((text, n) in cases) {
            val a = ChatAnswer.parse(text, book())
            assertEquals(n, a.untraced, text)
            assertFalse(shown(a).replace("KSh 12,345.50", "").any { it.isDigit() }, text)
        }
    }

    @Test
    fun `a name a tool sent keeps its digits, and digits anywhere else are hidden`() {
        val a = ChatAnswer.parse("Most went to Naivas Westlands 2, about {f1}. One payment was the big one.", book())
        assertEquals(0, a.untraced)
        assertTrue(shown(a).contains("Naivas Westlands 2"))
        assertTrue(shown(a).contains("One payment was the big one."), "one is prose, not a figure")
        val b = ChatAnswer.parse("Your B2B order and the 4G bundle.", book())
        assertEquals(2, b.untraced)
        assertFalse(shown(b).any { it.isDigit() })
    }

    @Test
    fun `a currency word before an amount is dropped, as the figure carries its own`() {
        val a = ChatAnswer.parse("You spent KSh {f1} and Ksh. {f4}.", book())
        assertEquals("You spent KSh 12,345.50 and KSh 500.", shown(a))
    }

    @Test
    fun `bare references are still filled, and markdown becomes paragraphs and lists`() {
        val a = ChatAnswer.parse("**Food** led.\n\n- Total: f1\n- Count: {f2}\n\nSawa?", book())
        assertEquals(4, a.blocks.size)
        assertEquals(listOf(false, true, true, false), a.blocks.map { it.bullet })
        assertEquals("Food led.\n• Total: KSh 12,345.50\n• Count: 14\nSawa?", shown(a))
    }

    @Test
    fun `an overlong answer is cut at a word`() {
        val a = ChatAnswer.parse("word ".repeat(2_000), book())
        assertTrue(a.template.length <= ChatAnswer.MAX_CHARS + 1)
        assertTrue(a.template.endsWith("…"))
    }

    @Test
    fun `parsing never trips on odd input`() {
        for (t in listOf("", "{", "}", "{{f1}}", "{f1}{f2}", "f", "{f}", "\u0000", "١٢٣", "x".repeat(10_000))) ChatAnswer.parse(t, book())
        assertEquals(JsonValue.Null, JsonValue.Null)
    }

    @Test
    fun `numbers in Swahili, fractions, Roman numerals, ordinal dates and other words are hidden whole`() {
        // Each case: the text, and the words that must not be shown.
        val cases = listOf(
            "You spent shilingi mia tano on lunch." to listOf("shilingi", "mia", "tano"),
            "Spent mbili elfu" to listOf("mbili", "elfu"),
            "Kodi: elfu tatu na mia tano." to listOf("elfu", "tatu", "mia", "tano"),
            "Kodi ilikuwa hamsini." to listOf("hamsini"),
            "Half of it went to food." to listOf("Half"),
            "A third of your money went on rent." to listOf("third"),
            "About a quarter went to fees." to listOf("quarter"),
            "Spending rose by a fifth." to listOf("fifth"),
            "Fees ate up a tenth of it." to listOf("tenth"),
            "Three quarters went on food." to listOf("Three", "quarters"),
            "You spent a grand on fuel." to listOf("grand"),
            "That's a ton: XII payments." to listOf("XII"),
            "You sent money on the first, the fifteenth and the thirtieth." to listOf("first", "fifteenth", "thirtieth"),
            "It came on the twenty-first of October." to listOf("twenty-first"),
            "zero" to listOf("zero"),
            "You paid Jane Example one hundred and fifty bob." to listOf("hundred", "fifty", " and "),
            "five hundred bob" to listOf("five", "hundred"),
            "eleven payments" to listOf("eleven"),
            "You have a hundred bob left" to listOf("hundred"),
            "Ulitumia nusu ya mshahara." to listOf("nusu"),
            "Robo ya pesa ilienda kwa chakula." to listOf("Robo"),
            "Salio ni sifuri." to listOf("sifuri"),
            "You paid seven hundred and one bob." to listOf("seven", "hundred", "one"),
            "It came to one and a half thousand." to listOf("one", "half", "thousand"),
        )
        for ((text, gone) in cases) {
            val a = ChatAnswer.parse(text, book())
            assertTrue(a.untraced >= 1, text)
            val shown = shown(a)
            for (g in gone) assertFalse(shown.contains(g, ignoreCase = true), "$text => $shown")
        }
        // A phrase is one hidden figure, not a hidden word beside a shown one.
        assertEquals(1, ChatAnswer.parse("Spent mbili elfu", book()).untraced)
        assertEquals(1, ChatAnswer.parse("You spent shilingi mia tano on lunch.", book()).untraced)
    }

    @Test
    fun `ordinary sentences are left whole`() {
        val prose = listOf(
            "Food took the crown this month.",
            "That was the first time you paid there.",
            "The second card is your Absa one.",
            "This quarter looks calm.",
            "Mia sent you something.",
            "The grand total is {f1}.",
            "Your CV and the DC trip were not in it.",
            "One payment stood out, on behalf of the house.",
            "Sawa, here's your week.",
            "The civic fee and a mixed bag of groceries.",
            "You spent more in the second half of the month.",
            "In the first half of November things were quiet.",
            "Mostly a third-party charge.",
            "A third party collected it.",
            "The MDL payment was not in it.",
        )
        for (text in prose) {
            val a = ChatAnswer.parse(text, book())
            assertEquals(0, a.untraced, text)
            assertEquals(text.replace("{f1}", "KSh 12,345.50"), shown(a), text)
        }
    }
}
