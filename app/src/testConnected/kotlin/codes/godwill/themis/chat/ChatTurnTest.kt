package codes.godwill.themis.chat

import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.chat.AnswerPart
import codes.godwill.themis.core.chat.ChatAnswer
import codes.godwill.themis.core.chat.ChatConversation
import codes.godwill.themis.core.chat.ChatTool
import codes.godwill.themis.core.chat.ChatValue
import codes.godwill.themis.core.chat.FigureBook
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonValue
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.digest.ApiKey
import codes.godwill.themis.digest.DigestModel
import codes.godwill.themis.digest.DigestTestData
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** One question's loop, and the rule that nothing identifying leaves the phone in any request. */
@RunWith(AndroidJUnit4::class)
class ChatTurnTest {
    private val key = ApiKey(DigestTestData.KEY_A)
    private fun conversation() = ChatConversation("c1", DigestTestData.asOf, emptyList(), FigureBook())
    private fun obj(s: String) = (Json.parse(s, 2_000_000) as JsonValue.Obj).fields
    private fun messages(body: String) = (obj(body)["messages"] as JsonValue.Arr).items.map { (it as JsonValue.Obj).fields }

    private val everyTool = arrayOf(
        Triple("toolu_a", "overview", "{}"),
        Triple("toolu_b", "totals", """{"from":"2026-09-01","to":"2026-11-30","group_by":"who"}"""),
        Triple("toolu_c", "compare_periods", """{"from":"2026-11-01","to":"2026-11-30","vs_from":"2026-10-01","vs_to":"2026-10-31","group_by":"person"}"""),
        Triple("toolu_d", "list_transactions", """{"from":"2026-09-01","to":"2026-11-30","flow":"any","limit":25}"""),
        Triple("toolu_e", "recurring_payments", "{}"),
        Triple("toolu_f", "balances", "{}"),
        Triple("toolu_g", "totals", """{"from":"2026-09-01","to":"2026-11-30","flow":"fees","group_by":"account"}"""),
    )

    @Test fun `every request of a full-detail answer is free of numbers, account endings, codes, keys and message keys`() = runBlocking {
        val client = ScriptedClient(ChatTestData.tools(*everyTool), ChatTestData.text("You spent {f2} in all."))
        val book = FigureBook()
        val c = ChatConversation("c1", DigestTestData.asOf, emptyList(), book)
        val steps = mutableListOf<ChatTool>()
        val result = ChatTurn(client, DigestModel.HAIKU, DigestScope.FULL_DETAIL, key).ask(c, "Where did my money go?", ChatTestData.data()) { steps += it }
        assertIs<TurnResult.Answered>(result)
        assertEquals(2, client.bodies.size)
        assertEquals(7, steps.size)
        for (body in client.bodies) {
            for (bad in ChatTestData.FORBIDDEN) assertFalse(body.contains(bad, ignoreCase = true), "a request held a forbidden value")
            assertFalse(Regex("""https?://|www\.""").containsMatchIn(body.substringAfter("\"messages\"")), "a request held a link")
        }
        // Full detail does send names as printed, the owner's notes and labels: the consent says so.
        val last = client.bodies.last()
        assertTrue(last.contains(DigestTestData.PERSON))
        assertTrue(last.contains(ChatTestData.NOTE))
        assertTrue(client.keys.all { it == key.value })
    }

    @Test fun `a pasted message in the question, new or earlier, sends none of its numbers, codes or endings`() = runBlocking {
        val pasted = "TEST0000001 Confirmed. KES 1,250.00 sent to JANE EXAMPLE 0700000001 from XX0000. What was this for?"
        val earlier = codes.godwill.themis.core.chat.ChatExchange(pasted, DigestTestData.asOf - 1, answer = "A send to a person.")
        val c = ChatConversation("c1", DigestTestData.asOf, listOf(earlier), FigureBook())
        val client = ScriptedClient(ChatTestData.text("Looks like a send."))
        ChatTurn(client, DigestModel.HAIKU, DigestScope.FULL_DETAIL, key).ask(c, pasted, ChatTestData.data())
        val body = client.bodies.single()
        for (bad in listOf("0700000001", "TEST0000001", "XX0000")) assertFalse(body.contains(bad), "the request held $bad")
        assertTrue(body.contains("[removed]"))
        assertTrue(body.contains("What was this for?"))
    }

    @Test fun `totals only offers three tools, names nobody and refuses a listing even when asked for one`() = runBlocking {
        val client = ScriptedClient(ChatTestData.tools(*everyTool), ChatTestData.text("All done."))
        ChatTurn(client, DigestModel.HAIKU, DigestScope.TOTALS_ONLY, key).ask(conversation(), "Where did my money go?", ChatTestData.data())
        for (body in client.bodies) {
            for (bad in ChatTestData.FORBIDDEN + listOf(DigestTestData.PERSON, "NAIVAS", "SUNRISE", "MATATU", ChatTestData.NOTE, "family")) {
                assertFalse(body.contains(bad, ignoreCase = true), "a totals-only request held a name, a note or an identifier")
            }
        }
        val results = messages(client.bodies.last()).last()["content"] as JsonValue.Arr
        val byId = results.items.associate { r -> val f = (r as JsonValue.Obj).fields; (f["tool_use_id"] as JsonValue.Str).value to f }
        for (id in listOf("toolu_d", "toolu_e", "toolu_f")) assertEquals(JsonValue.Bool(true), byId.getValue(id)["is_error"], "a full-detail tool ran in totals only")
        assertEquals(JsonValue.Bool(true), byId.getValue("toolu_b")["is_error"], "grouping by who is not offered in totals only")
        assertNull(byId.getValue("toolu_a")["is_error"])
    }

    @Test fun `the assistant's content goes back unchanged, then one result per call with its id`() = runBlocking {
        val client = ScriptedClient(
            ChatTestData.tools(Triple("toolu_1", "totals", """{"from":"2026-11-01","to":"2026-11-30"}"""), Triple("toolu_2", "overview", "{}")),
            ChatTestData.text("You spent {f1}."),
        )
        ChatTurn(client, DigestModel.HAIKU, DigestScope.FULL_DETAIL, key).ask(conversation(), "How much in November?", ChatTestData.data())
        val second = messages(client.bodies[1])
        assertEquals(messages(client.bodies[0]), second.take(1), "the earlier messages are only appended to")
        val assistant = second[1]
        assertEquals("assistant", (assistant["role"] as JsonValue.Str).value)
        val content = (assistant["content"] as JsonValue.Arr).items.map { (it as JsonValue.Obj).fields }
        assertEquals("c2lnLXRlc3Q=", (content[0]["signature"] as JsonValue.Str).value, "the thinking block went back as it came")
        val results = (second[2]["content"] as JsonValue.Arr).items.map { (it as JsonValue.Obj).fields }
        assertEquals(listOf("toolu_1", "toolu_2"), results.map { (it["tool_use_id"] as JsonValue.Str).value })
        assertTrue(results.all { (it["type"] as JsonValue.Str).value == "tool_result" })
    }

    @Test fun `a model that never stops calling tools is cut off at six requests, the last forbidding tools`() = runBlocking {
        val client = ScriptedClient(ChatTestData.tools(Triple("toolu_x", "overview", "{}")))
        val result = ChatTurn(client, DigestModel.HAIKU, DigestScope.FULL_DETAIL, key).ask(conversation(), "Loop?", ChatTestData.data())
        val failed = assertIs<TurnResult.Failed>(result)
        assertEquals(ChatProblem.TOO_MANY_STEPS, failed.problem)
        assertEquals(ChatTurn.MAX_ROUNDS, client.bodies.size)
        client.bodies.dropLast(1).forEach { assertNull(obj(it)["tool_choice"]) }
        assertEquals(Json.obj("type" to Json.str("none")), obj(client.bodies.last())["tool_choice"])
        assertTrue(failed.costMicroUsd!! > 0, "the requests that were made are billed, and shown")
    }

    @Test fun `tool calls past the cap get an error result and never run`() = runBlocking {
        val many = (1..14).map { Triple("toolu_$it", "overview", "{}") }.toTypedArray()
        val client = ScriptedClient(ChatTestData.tools(*many), ChatTestData.text("Done."))
        var ran = 0
        ChatTurn(client, DigestModel.HAIKU, DigestScope.FULL_DETAIL, key).ask(conversation(), "Many?", ChatTestData.data()) { ran++ }
        assertEquals(ChatTurn.MAX_TOOL_CALLS, ran)
        val results = (messages(client.bodies[1]).last()["content"] as JsonValue.Arr).items.map { (it as JsonValue.Obj).fields }
        assertEquals(14, results.size)
        assertEquals(2, results.count { it["is_error"] == JsonValue.Bool(true) })
    }

    @Test fun `the answer's figure is the app's own total, and a number the model wrote is hidden`() = runBlocking {
        val client = ScriptedClient(
            ChatTestData.tools(Triple("toolu_1", "totals", ChatTestData.NOVEMBER)),
            ChatTestData.text("You spent {${ChatTestData.totalRef(ChatTestData.NOVEMBER)}}, about 6,000 more than {f99}."),
        )
        val c = conversation()
        val data = ChatTestData.data()
        val result = assertIs<TurnResult.Answered>(ChatTurn(client, DigestModel.HAIKU, DigestScope.FULL_DETAIL, key).ask(c, "November?", data))
        val answer = ChatAnswer.parse(result.text, c.book)
        val figure = answer.blocks.flatMap { it.parts }.filterIsInstance<AnswerPart.Figure>().single().figure
        val expected = data.detail.ledger.entries
            .filter { it.treatment == Treatment.SPENDING && it.occurredAtMs >= DigestTestData.ms(2026, 11, 1, 0) && it.occurredAtMs <= DigestTestData.asOf }
            .fold(Money(0)) { a, e -> a + e.amount }
        assertEquals(expected, (figure.value as ChatValue.Amount).money)
        assertEquals(expected.minorUnits, figure.parts!!.sumOf { it.minorUnits })
        assertEquals(2, answer.untraced)
        assertFalse(answer.plainText("hidden").contains("6,000"))
    }
}
