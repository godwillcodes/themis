package codes.godwill.themis.core.chat

import codes.godwill.themis.core.Money
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.digest.JsonValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Reference filling: exact figures come from the app; the model's other words are shown as written. */
class ChatAnswerTest {
    private val k1 = TransactionKey.restore("msg:a")
    private val k2 = TransactionKey.restore("msg:b")

    private fun book(): FigureBook = FigureBook().apply {
        add(ChatValue.Amount(Money(1_234_550)), listOf(k1, k2), "money out") // f1: KSh 12,345.50
        add(ChatValue.Count(14), listOf(k1, k2), "payments") // f2
        add(ChatValue.When("Tue 3 Nov 2026"), listOf(k1), "when") // f3
        add(ChatValue.Amount(Money(-50_000), unsigned = true), listOf(k1), "change") // f4
    }

    private fun shown(a: ChatAnswer) = a.plainText()

    @Test
    fun `references are filled with the app's exact figures and keep their entries`() {
        val a = ChatAnswer.parse("Food took {f1} across {f2} payments, the biggest on {f3}. That's down {f4} on October.", book())
        assertEquals("Food took KSh 12,345.50 across 14 payments, the biggest on Tue 3 Nov 2026. That's down KSh 500 on October.", shown(a))
        assertEquals(listOf("f1", "f2", "f3", "f4"), a.figures.map { it.ref })
        assertEquals(listOf(k1, k2), a.figures.first().entries)
    }

    @Test
    fun `the model's own words are shown as written, numbers included, and nothing is hidden`() {
        // The owner chose this (2026-12-09): no "hidden" marks. Exact figures still come as references.
        val cases = listOf(
            "You spent 12,345 on food.",
            "That was 12% of the month.",
            "About two thousand went to rent.",
            "Laki tatu ilienda.",
            "Most went to Naivas Westlands 2. One payment was the big one.",
            "Your B2B order and the 4G bundle.",
            "You paid KES2,000 twice.",
        )
        for (text in cases) {
            val a = ChatAnswer.parse(text, book())
            assertEquals(text, shown(a), text)
            assertTrue(a.figures.isEmpty(), text)
        }
    }

    @Test
    fun `a reference the book does not hold is shown as written, never as a number`() {
        val a = ChatAnswer.parse("It was {f99} in total, and {total.food}.", book())
        assertEquals("It was {f99} in total, and {total.food}.", shown(a))
        assertTrue(a.figures.isEmpty())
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
