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

    @Test
    fun `in totals only a pasted message's numbers, references and account endings never go, in the new question or the earlier ones`() {
        val pasted = "What was this? TEST0000001 Confirmed. KES 1,250.00 sent to JANE EXAMPLE 0700000001 from A/C XX0000 on 2026-11-04. Bal KES 23,456.00. See https://example.com/x"
        val book = FigureBook()
        val earlier = ChatExchange(pasted, 1, answer = "That was a send to a person {f1}.")
        book.add(ChatValue.Amount(Money(125_000)), emptyList(), "x")
        val totals = codes.godwill.themis.core.digest.DigestScope.TOTALS_ONLY
        val p = ChatHistory.prior(ChatConversation("c", 0, listOf(earlier.copyTotals()), book), totals)
        val q = ChatHistory.questionMessage(pasted, Fx.ms(2026, 12, 6), listOf(pasted), totals)
        val sent = (p.messages + q).joinToString("\n") { Json.render(it) }
        for (bad in listOf("0700000001", "TEST0000001", "XX0000", "23,456", "23456", "example.com")) assertTrue(!sent.contains(bad), "sent $bad")
        // What is left reads as the question, with the gaps marked, and a date still goes.
        val shown = ChatHistory.sendable(pasted)
        assertTrue(shown.contains("[removed]"))
        assertTrue(shown.contains("2026-11-04"))
        assertTrue(shown.contains("JANE EXAMPLE"))
        assertEquals(shown, ChatHistory.sendable(shown), "scrubbing twice changes nothing")
        assertTrue(sent.contains(shown))
        // An ordinary question goes as written.
        assertEquals("How much on food in November 2026, 1/11/2026 to 30/11/2026?", ChatHistory.sendable("How much on food in November 2026, 1/11/2026 to 30/11/2026?"))
    }

    private fun ChatExchange.copyTotals() = ChatExchange(question, askedAtMs, answer, problem, modelId, costMicroUsd, toolCalls, totalsOnly = true)

    @Test
    fun `in full detail the question goes as typed, numbers and all`() {
        val typed = "Who is 0700000001? I paid JANE EXAMPLE from XX0000."
        val full = codes.godwill.themis.core.digest.DigestScope.FULL_DETAIL
        val q = Json.render(ChatHistory.questionMessage(typed, Fx.ms(2026, 12, 6), listOf(typed), full))
        for (kept in listOf("0700000001", "XX0000", "JANE EXAMPLE")) assertTrue(q.contains(kept), kept)
        val earlier = ChatExchange(typed, 1, answer = "That is Jane.")
        val p = ChatHistory.prior(ChatConversation("c", 0, listOf(earlier), FigureBook()), full)
        assertTrue(p.messages.joinToString { Json.render(it) }.contains("0700000001"))
    }

    @Test
    fun `a number written in pairs is no date, and invisible characters cannot split a number`() {
        for (q in listOf("Who is 12-11-26-00-01?", "Who is 12.11.26.00.01?", "Who is 12/11/26/00/01?", "Who is 00-01-12-11-26?")) {
            val shown = ChatHistory.sendable(q)
            assertTrue(shown.none { it.isDigit() }, "$q => $shown")
        }
        val zw = "\u200B"
        for (q in listOf("Who is 0712${zw}345${zw}678?", "acct XX${zw}9999", "Ref TEST${zw}0000001 again")) {
            val once = ChatHistory.sendable(q)
            assertEquals(once, ChatHistory.sendable(once), "scrubbing twice changes nothing: $q")
            assertTrue(!Regex("""\d{4}""").containsMatchIn(once), "$q => $once")
        }
        // A date is still a date.
        assertEquals("Spent on 07-12-2026?", ChatHistory.sendable("Spent on 07-12-2026?"))
    }

    @Test
    fun `in totals only a figure made in full detail is never replayed, nor filled in`() {
        val book = FigureBook()
        val single = book.add(ChatValue.Amount(Money(666_500)), emptyList(), "one payment") // full detail
        val total = book.add(ChatValue.Amount(Money(1_250_000)), emptyList(), "money out", rounded = true, totalsOnly = true)
        val c = ChatConversation(
            "c", 0,
            listOf(
                ChatExchange("What was that payment?", 1, answer = "It was {$single}.", totalsOnly = false),
                ChatExchange("And in total?", 2, answer = "Compared with {$single} earlier, {$total} in all.", totalsOnly = true),
            ),
            book,
        )
        val sent = ChatHistory.prior(c, codes.godwill.themis.core.digest.DigestScope.TOTALS_ONLY).messages.joinToString("\n") { Json.render(it) }
        assertTrue(!sent.contains("$single ="), sent)
        assertTrue(!sent.contains("6,665"), sent)
        assertTrue(sent.contains("$total ="), sent)
        // On the phone, the totals-only answer never fills the full-detail reference with its amount.
        val a = ChatAnswer.parse(c.exchanges[1].answer!!, book, totalsOnly = true)
        assertEquals(listOf(total), a.figures.map { it.ref })
        // In full detail both are replayed.
        val full = ChatHistory.prior(c, codes.godwill.themis.core.digest.DigestScope.FULL_DETAIL).messages.joinToString("\n") { Json.render(it) }
        assertTrue(full.contains("$single ="))
    }
}
