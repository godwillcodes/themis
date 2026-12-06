package codes.godwill.themis.core.chat

import codes.godwill.themis.core.Money
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonValue
import codes.godwill.themis.core.insights.Fx
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The history sent with a question: trimmed in code, the same every time. */
class ChatHistoryTest {
    private fun conversation(n: Int, answerChars: Int = 40): ChatConversation {
        val book = FigureBook()
        val r = book.add(ChatValue.Amount(Money(12_000)), emptyList(), "x")
        val exchanges = (1..n).map { i ->
            ChatExchange("Question $i?", Fx.ms(2026, 12, 1) + i, answer = "Answer $i was {$r} " + "x".repeat(answerChars))
        }
        return ChatConversation("c", 0, exchanges, book)
    }

    private fun text(m: JsonValue.Obj) = (m.fields["content"] as JsonValue.Str).value

    @Test
    fun `the newest exchanges are kept, at most six, and the rest are named`() {
        val p = ChatHistory.prior(conversation(9))
        assertEquals(12, p.messages.size)
        assertEquals("Question 4?", text(p.messages.first()))
        assertEquals(listOf("Question 1?", "Question 2?", "Question 3?"), p.leftOut)
        val q = text(ChatHistory.questionMessage("And now?", Fx.ms(2026, 12, 6), p.leftOut))
        assertTrue(q.startsWith("Today is Sunday 2026-12-06, Nairobi time."))
        assertTrue(q.contains("\"Question 1?\"; \"Question 2?\"; \"Question 3?\""))
        assertTrue(q.endsWith("My question: And now?"))
    }

    @Test
    fun `the character budget trims long answers first, and the result does not change between runs`() {
        val c = conversation(5, answerChars = 3_000)
        val a = ChatHistory.prior(c)
        val b = ChatHistory.prior(c)
        assertEquals(a.messages.map { Json.render(it) }, b.messages.map { Json.render(it) })
        assertEquals(4, a.messages.size)
        assertEquals(3, a.leftOut.size)
        assertTrue(a.messages.sumOf { text(it).length } <= ChatHistory.MAX_CHARS)
    }

    @Test
    fun `a replayed answer carries the values of its references as they were sent`() {
        val p = ChatHistory.prior(conversation(1))
        assertTrue(text(p.messages[1]).endsWith("(References used above: f1 = KSh 120)"))
    }

    @Test
    fun `unanswered questions are not sent back, and a long question is cut`() {
        val c = ChatConversation("c", 0, listOf(ChatExchange("Failed one?", 1, problem = "NO_CONNECTION")), FigureBook())
        assertEquals(0, ChatHistory.prior(c).messages.size)
        val q = text(ChatHistory.questionMessage("y".repeat(5_000), 0, emptyList()))
        assertTrue(q.length < 800)
    }

    @Test
    fun `titles are one line, cut at a word`() {
        assertEquals("How much on food?", ChatHistory.titleOf("How much\non   food?"))
        assertTrue(ChatHistory.titleOf("Who did I send the most money to in November and why was it so much").endsWith("…"))
    }
}
