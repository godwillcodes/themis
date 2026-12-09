package codes.godwill.themis.chat

import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.chat.AnswerPart
import codes.godwill.themis.core.chat.ChatAnswer
import codes.godwill.themis.core.chat.ChatConversation
import codes.godwill.themis.core.chat.ChatTool
import codes.godwill.themis.core.chat.ChatTools
import codes.godwill.themis.core.chat.ChatPrompt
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

    /** Messages without their cache marks, which move to the newest block each round. */
    private fun unmarked(list: List<Map<String, JsonValue>>): String = Json.render(JsonValue.Arr(list.map { JsonValue.Obj(it) })).replace(""","cache_control":{"type":"ephemeral"}""", "")
        .replace(Regex(""""content":\[\{"type":"text","text":("(?:[^"\\]|\\.)*")\}\]"""), "\"content\":$1")

    private val everyTool = arrayOf(
        Triple("toolu_a", "overview", "{}"),
        Triple("toolu_b", "totals", """{"from":"2026-09-01","to":"2026-11-30","group_by":"who"}"""),
        Triple("toolu_c", "compare_periods", """{"from":"2026-11-01","to":"2026-11-30","vs_from":"2026-10-01","vs_to":"2026-10-31","group_by":"person"}"""),
        Triple("toolu_d", "list_transactions", """{"from":"2026-09-01","to":"2026-11-30","flow":"any","limit":25}"""),
        Triple("toolu_e", "recurring_payments", "{}"),
        Triple("toolu_f", "balances", "{}"),
        Triple("toolu_g", "totals", """{"from":"2026-09-01","to":"2026-11-30","flow":"fees","group_by":"account"}"""),
    )

    @Test fun `in full detail every request carries the whole ledger as a cached block, and never a key, a message key or a code`() = runBlocking {
        val client = ScriptedClient(ChatTestData.tools(*everyTool), ChatTestData.text("You spent {f2} in all."))
        val book = FigureBook()
        val c = ChatConversation("c1", DigestTestData.asOf, emptyList(), book)
        val steps = mutableListOf<ChatTool>()
        val result = ChatTurn(client, DigestModel.HAIKU, DigestScope.FULL_DETAIL, key).ask(c, "Where did my money go?", ChatTestData.data(), onTool = { steps += it })
        assertIs<TurnResult.Answered>(result)
        assertEquals(2, client.bodies.size)
        assertEquals(7, steps.size)
        val ledgerBlocks = mutableSetOf<String>()
        for (body in client.bodies) {
            for (bad in listOf("TEST0000001", "msg:", "sk-ant", "TESTKEY")) assertFalse(body.contains(bad, ignoreCase = true), "a request held $bad")
            val system = (obj(body)["system"] as JsonValue.Arr).items.map { (it as JsonValue.Obj).fields }
            assertEquals(2, system.size)
            assertNull(system[0]["cache_control"])
            assertEquals(Json.obj("type" to Json.str("ephemeral")), system[1]["cache_control"])
            val ledger = (system[1]["text"] as JsonValue.Str).value
            assertTrue(ledger.startsWith("THE OWNER'S LEDGER"))
            ledgerBlocks += ledger
            // The conversation's last block is the second breakpoint.
            val lastContent = messages(body).last()["content"] as JsonValue.Arr
            assertEquals(Json.obj("type" to Json.str("ephemeral")), (lastContent.items.last() as JsonValue.Obj).fields["cache_control"])
        }
        assertEquals(1, ledgerBlocks.size, "the same bytes every round, so the cache is read")
        // Full detail sends names and numbers as printed, the owner's notes and labels: the consent says so.
        val last = client.bodies.last()
        assertTrue(last.contains(DigestTestData.PERSON))
        assertTrue(last.contains(DigestTestData.PERSON_NUMBER))
        assertTrue(last.contains(ChatTestData.NOTE))
        assertTrue(client.keys.all { it == key.value })
    }

    @Test fun `in totals only there is no ledger block and no cache mark`() = runBlocking {
        val client = ScriptedClient(ChatTestData.text("Done."))
        ChatTurn(client, DigestModel.HAIKU, DigestScope.TOTALS_ONLY, key).ask(conversation(), "Where did my money go?", ChatTestData.data())
        val body = client.bodies.single()
        assertIs<JsonValue.Str>(obj(body)["system"])
        assertFalse(body.contains("cache_control"))
        assertFalse(body.contains("THE OWNER'S LEDGER"))
    }

    @Test fun `in totals only a pasted message sends none of its numbers, codes or endings, and in full detail it goes as typed`() = runBlocking {
        val pasted = "TEST0000001 Confirmed. KES 1,250.00 sent to JANE EXAMPLE 0700000001 from XX0000. What was this for?"
        val earlier = codes.godwill.themis.core.chat.ChatExchange(pasted, DigestTestData.asOf - 1, answer = "A send to a person.", totalsOnly = true)
        val c = ChatConversation("c1", DigestTestData.asOf, listOf(earlier), FigureBook())
        val client = ScriptedClient(ChatTestData.text("Looks like a send."))
        ChatTurn(client, DigestModel.HAIKU, DigestScope.TOTALS_ONLY, key).ask(c, pasted, ChatTestData.data())
        val body = client.bodies.single()
        for (bad in listOf("0700000001", "TEST0000001", "XX0000")) assertFalse(body.contains(bad), "the request held $bad")
        assertTrue(body.contains("[removed]"))
        assertTrue(body.contains("What was this for?"))
        val full = ScriptedClient(ChatTestData.text("Looks like a send."))
        ChatTurn(full, DigestModel.HAIKU, DigestScope.FULL_DETAIL, key).ask(conversation(), pasted, ChatTestData.data())
        assertTrue(Json.render(JsonValue.Obj(messages(full.bodies.single()).last())).contains("0700000001"))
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
        // Only the cache mark moves (to the newest block); the earlier messages are otherwise only appended to.
        assertEquals(unmarked(messages(client.bodies[0])), unmarked(second.take(1)), "the earlier messages are only appended to")
        val assistant = second[1]
        assertEquals("assistant", (assistant["role"] as JsonValue.Str).value)
        val content = (assistant["content"] as JsonValue.Arr).items.map { (it as JsonValue.Obj).fields }
        assertEquals("c2lnLXRlc3Q=", (content[0]["signature"] as JsonValue.Str).value, "the thinking block went back as it came")
        val results = (second[2]["content"] as JsonValue.Arr).items.map { (it as JsonValue.Obj).fields }
        assertEquals(listOf("toolu_1", "toolu_2"), results.map { (it["tool_use_id"] as JsonValue.Str).value })
        assertTrue(results.all { (it["type"] as JsonValue.Str).value == "tool_result" })
    }

    @Test fun `a model that never stops calling tools is cut off at the round cap, the last forbidding tools`() = runBlocking {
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
        val many = (1..ChatTurn.MAX_TOOL_CALLS + 2).map { Triple("toolu_$it", "overview", "{}") }.toTypedArray()
        val client = ScriptedClient(ChatTestData.tools(*many), ChatTestData.text("Done."))
        var ran = 0
        ChatTurn(client, DigestModel.HAIKU, DigestScope.FULL_DETAIL, key).ask(conversation(), "Many?", ChatTestData.data(), onTool = { ran++ })
        assertEquals(ChatTurn.MAX_TOOL_CALLS, ran)
        val results = (messages(client.bodies[1]).last()["content"] as JsonValue.Arr).items.map { (it as JsonValue.Obj).fields }
        assertEquals(ChatTurn.MAX_TOOL_CALLS + 2, results.size)
        assertEquals(2, results.count { it["is_error"] == JsonValue.Bool(true) })
    }

    @Test fun `the answer's figure is the app's own total, and the model's other words are shown as written`() = runBlocking {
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
        assertTrue(answer.plainText().contains("about 6,000 more than {f99}"))
    }

    /** Applies nothing; records what it was asked. */
    private class FakeWriter : codes.godwill.themis.core.chat.ChatWriter {
        val applied = mutableListOf<codes.godwill.themis.core.chat.WriteRequest>()
        override suspend fun apply(request: codes.godwill.themis.core.chat.WriteRequest, actionId: String): codes.godwill.themis.core.chat.WriteOutcome {
            applied += request
            val entries = (request as? codes.godwill.themis.core.chat.WriteRequest.SetCategory)?.entries.orEmpty()
            return codes.godwill.themis.core.chat.WriteOutcome.Applied(
                codes.godwill.themis.core.chat.ChatAction(actionId, codes.godwill.themis.core.chat.ActionKind.LABEL, request.size, "Groceries", 1L, entries, emptyList()),
            )
        }
        override suspend fun undo(action: codes.godwill.themis.core.chat.ChatAction) = true
    }

    private fun idOf(name: String): String {
        val data = ChatTestData.data()
        val tools = codes.godwill.themis.core.chat.ChatTools(data, DigestScope.FULL_DETAIL, FigureBook())
        return tools.ids.idOf(data.detail.ledger.entries.first { it.counterpartyName == name }.key)!!
    }

    @Test fun `a write the model asks for is checked, applied and logged, and a bad one is an error it reads`() = runBlocking {
        val id = idOf(DigestTestData.PERSON)
        val client = ScriptedClient(
            ChatTestData.tools(
                Triple("toolu_1", "set_category", """{"entries":["$id"],"category":"food.groceries"}"""),
                Triple("toolu_2", "set_category", """{"entries":["tnotanentry"],"category":"food.groceries"}"""),
            ),
            ChatTestData.text("Done: labelled it."),
        )
        val writer = FakeWriter()
        val logged = mutableListOf<codes.godwill.themis.core.chat.ChatAction>()
        val result = ChatTurn(client, DigestModel.HAIKU, DigestScope.FULL_DETAIL, key, writer).ask(conversation(), "Label it", ChatTestData.data(), onAction = { logged += it })
        val answered = assertIs<TurnResult.Answered>(result)
        assertEquals(1, writer.applied.size)
        assertEquals(1, answered.actions.size)
        assertEquals(answered.actions, logged)
        val results = (messages(client.bodies[1]).last()["content"] as JsonValue.Arr).items.map { (it as JsonValue.Obj).fields }
        assertNull(results[0]["is_error"])
        assertTrue((results[0]["content"] as JsonValue.Str).value.contains("done", ignoreCase = true) || (results[0]["content"] as JsonValue.Str).value.contains("changed", ignoreCase = true))
        assertEquals(JsonValue.Bool(true), results[1]["is_error"])
    }

    @Test fun `no more than the cap of changes in one question, however the model splits them`() = runBlocking {
        val data = ChatTestData.data()
        val ids = codes.godwill.themis.core.chat.ChatTools(data, DigestScope.FULL_DETAIL, FigureBook()).ids
        val two = data.detail.ledger.entries.take(3).map { ids.idOf(it.key)!! }
        val client = ScriptedClient(
            ChatTestData.tools(Triple("toolu_1", "set_category", """{"entries":["${two[0]}","${two[1]}"],"category":"food.groceries"}""")),
            ChatTestData.tools(Triple("toolu_2", "mark_ride", """{"entries":["${two[2]}"]}""")),
            ChatTestData.text("Stopped at the limit."),
        )
        val writer = FakeWriter()
        val turn = ChatTurn(client, DigestModel.HAIKU, DigestScope.FULL_DETAIL, key, writer, maxWrites = 2)
        val result = assertIs<TurnResult.Answered>(turn.ask(conversation(), "Label everything", data))
        assertEquals(1, writer.applied.size, "the change past the cap never reached the repositories")
        assertEquals(1, result.actions.size)
        val refused = (messages(client.bodies[2]).last()["content"] as JsonValue.Arr).items.single() as JsonValue.Obj
        assertEquals(JsonValue.Bool(true), refused.fields["is_error"])
        assertTrue((refused.fields["content"] as JsonValue.Str).value.contains("limit"))
        assertEquals(ChatPrompt.MAX_WRITES_PER_QUESTION, 200)
    }

    @Test fun `a read-only turn never offers or applies a change`() = runBlocking {
        val id = idOf(DigestTestData.PERSON)
        val client = ScriptedClient(ChatTestData.tools(Triple("toolu_1", "set_category", """{"entries":["$id"],"category":"food.groceries"}""")), ChatTestData.text("Read only."))
        val writer = FakeWriter()
        ChatTurn(client, DigestModel.HAIKU, DigestScope.FULL_DETAIL, key, writer, readOnly = true).ask(conversation(), "Coach me", ChatTestData.data())
        assertTrue(writer.applied.isEmpty())
        val tools = (obj(client.bodies[0])["tools"] as JsonValue.Arr).items.map { ((it as JsonValue.Obj).fields["name"] as JsonValue.Str).value }
        assertFalse("set_category" in tools)
        assertTrue("search_entries" in tools)
    }

    @Test fun `cache reads and writes are priced at their own rates`() = runBlocking {
        val reply = codes.godwill.themis.chat.net.AnthropicChatClient.parse(
            """{"id":"m","type":"message","role":"assistant","content":[{"type":"text","text":"Hi."}],"stop_reason":"end_turn",""" +
                """"usage":{"input_tokens":1000,"output_tokens":100,"cache_creation_input_tokens":40000,"cache_read_input_tokens":50000}}""",
        )
        val result = assertIs<TurnResult.Answered>(ChatTurn(ScriptedClient(reply), DigestModel.HAIKU, DigestScope.FULL_DETAIL, key).ask(conversation(), "Hi", ChatTestData.data()))
        // Haiku 5.5 up to 100,000 prompt tokens: $0.10/M in, $0.50/M out, $0.125/M cache write, $0.01/M cache read.
        assertEquals(100L + 50L + 5_000L + 500L, result.costMicroUsd)
    }

    @Test fun `a request past Haiku's long-prompt line is priced at the long rates, request by request`() = runBlocking {
        fun reply(stop: String, read: Int) = codes.godwill.themis.chat.net.AnthropicChatClient.parse(
            """{"id":"m","type":"message","role":"assistant","content":[""" +
                (if (stop == "tool_use") """{"type":"tool_use","id":"toolu_1","name":"overview","input":{}}""" else """{"type":"text","text":"Hi."}""") +
                """],"stop_reason":"$stop","usage":{"input_tokens":1000,"output_tokens":100,"cache_creation_input_tokens":40000,"cache_read_input_tokens":$read}}""",
        )
        val long = assertIs<TurnResult.Answered>(ChatTurn(ScriptedClient(reply("end_turn", 80_000)), DigestModel.HAIKU, DigestScope.FULL_DETAIL, key).ask(conversation(), "Hi", ChatTestData.data()))
        // 121,000 prompt tokens: $0.50/M in, $2.50/M out, $0.625/M cache write, $0.05/M cache read.
        assertEquals(500L + 250L + 25_000L + 4_000L, long.costMicroUsd)
        // Two requests of 91,000 each: each under the line, so both at the short rates, though together they pass it.
        val two = assertIs<TurnResult.Answered>(ChatTurn(ScriptedClient(reply("tool_use", 50_000), reply("end_turn", 50_000)), DigestModel.HAIKU, DigestScope.FULL_DETAIL, key).ask(conversation(), "Hi", ChatTestData.data()))
        assertEquals(2 * (100L + 50L + 5_000L + 500L), two.costMicroUsd)
    }

    @Test fun `a category made earlier in the question can be used at once, and a review item cannot be dismissed twice`() = runBlocking {
        val id = idOf(DigestTestData.PERSON)
        val base = ChatTestData.data()
        val data = codes.godwill.themis.core.chat.ChatData(
            base.detail, base.asOfMs,
            extras = codes.godwill.themis.core.chat.ChatExtras(review = listOf(codes.godwill.themis.core.chat.ChatReviewItem("r1", "UNCONFIRMED_TRANSFER", emptyList(), dismissed = false))),
        )
        val client = ScriptedClient(
            ChatTestData.tools(Triple("toolu_1", "create_category", """{"name":"Gym"}""")),
            ChatTestData.tools(Triple("toolu_2", "set_category", """{"entries":["$id"],"category":"Gym"}""")),
            ChatTestData.tools(Triple("toolu_3", "dismiss_review_item", """{"id":"r1"}""")),
            ChatTestData.tools(Triple("toolu_4", "dismiss_review_item", """{"id":"r1"}""")),
            ChatTestData.text("Done."),
        )
        val applied = mutableListOf<codes.godwill.themis.core.chat.WriteRequest>()
        val writer = object : codes.godwill.themis.core.chat.ChatWriter {
            override suspend fun apply(request: codes.godwill.themis.core.chat.WriteRequest, actionId: String): codes.godwill.themis.core.chat.WriteOutcome {
                applied += request
                val undo = if (request is codes.godwill.themis.core.chat.WriteRequest.CreateCategory) listOf(codes.godwill.themis.core.chat.UndoStep.OwnCategory("own.gym")) else emptyList()
                val kind = when (request) {
                    is codes.godwill.themis.core.chat.WriteRequest.CreateCategory -> codes.godwill.themis.core.chat.ActionKind.CREATE_CATEGORY
                    is codes.godwill.themis.core.chat.WriteRequest.DismissReview -> codes.godwill.themis.core.chat.ActionKind.DISMISS
                    else -> codes.godwill.themis.core.chat.ActionKind.LABEL
                }
                return codes.godwill.themis.core.chat.WriteOutcome.Applied(codes.godwill.themis.core.chat.ChatAction(actionId, kind, 1, "Gym", 1L, emptyList(), undo))
            }
            override suspend fun undo(action: codes.godwill.themis.core.chat.ChatAction) = true
        }
        ChatTurn(client, DigestModel.HAIKU, DigestScope.FULL_DETAIL, key, writer).ask(conversation(), "Make a Gym category and use it", data)
        fun result(body: Int) = (messages(client.bodies[body]).last()["content"] as JsonValue.Arr).items.single() as JsonValue.Obj
        assertNull(result(2).fields["is_error"], "the new category was refused: " + (result(2).fields["content"] as JsonValue.Str).value)
        assertEquals("own.gym", (applied[1] as codes.godwill.themis.core.chat.WriteRequest.SetCategory).category)
        assertNull(result(3).fields["is_error"])
        assertEquals(JsonValue.Bool(true), result(4).fields["is_error"], "one review item was dismissed twice")
        assertEquals(3, applied.size)
    }

    @Test fun `a pair refused as one move cannot be marked one entry at a time later in the question`() = runBlocking {
        val data = ChatTestData.data()
        val ids = codes.godwill.themis.core.chat.ChatTools(data, DigestScope.FULL_DETAIL, FigureBook()).ids
        val two = data.detail.ledger.entries.take(2)
        val (a, b) = two.map { ids.idOf(it.key)!! }
        val client = ScriptedClient(
            ChatTestData.tools(Triple("toolu_1", "mark_transfer", """{"entries":["$a","$b"]}""")),
            ChatTestData.tools(Triple("toolu_2", "mark_transfer", """{"entries":["$a"]}"""), Triple("toolu_3", "mark_transfer", """{"entries":["$b"]}""")),
            ChatTestData.text("Couldn't."),
        )
        val applied = mutableListOf<codes.godwill.themis.core.chat.WriteRequest>()
        val writer = object : codes.godwill.themis.core.chat.ChatWriter {
            override suspend fun apply(request: codes.godwill.themis.core.chat.WriteRequest, actionId: String): codes.godwill.themis.core.chat.WriteOutcome {
                applied += request
                val r = request as codes.godwill.themis.core.chat.WriteRequest.MarkTransfer
                return if (r.entries.size == 2) codes.godwill.themis.core.chat.WriteOutcome.Refused("not one move", noTransfer = r.entries)
                else codes.godwill.themis.core.chat.WriteOutcome.Applied(codes.godwill.themis.core.chat.ChatAction(actionId, codes.godwill.themis.core.chat.ActionKind.TRANSFER, 1, null, 1L, r.entries, emptyList()))
            }
            override suspend fun undo(action: codes.godwill.themis.core.chat.ChatAction) = true
        }
        val result = ChatTurn(client, DigestModel.HAIKU, DigestScope.FULL_DETAIL, key, writer).ask(conversation(), "Those are transfers", data)
        assertEquals(1, applied.size, "a refused pair was marked one entry at a time")
        assertTrue(result.actions.isEmpty())
    }
}
