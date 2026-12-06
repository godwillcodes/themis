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
}
