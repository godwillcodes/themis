package codes.godwill.themis.chat

import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.chat.net.AnthropicChatClient
import codes.godwill.themis.chat.net.ChatCallResult
import codes.godwill.themis.chat.net.ChatRequest
import codes.godwill.themis.core.chat.ChatHistory
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonValue
import codes.godwill.themis.digest.ApiKey
import codes.godwill.themis.digest.DigestModel
import codes.godwill.themis.digest.DigestProblem
import codes.godwill.themis.digest.DigestTestData
import codes.godwill.themis.digest.net.HttpResponse
import codes.godwill.themis.digest.net.HttpTransport
import codes.godwill.themis.digest.net.MessagesRequest
import codes.godwill.themis.digest.net.TransportFailure
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The chat's request and the client's reading of every reply and failure, over a made-up transport: no socket is opened. */
@RunWith(AndroidJUnit4::class)
class ChatClientTest {
    private val key = ApiKey(DigestTestData.KEY_A)

    private class FakeTransport(vararg responses: () -> HttpResponse) : HttpTransport {
        private val queue = responses.toMutableList()
        val calls = mutableListOf<Pair<String, Map<String, String>>>()
        override fun post(url: String, headers: Map<String, String>, body: ByteArray): HttpResponse {
            calls += url to headers
            return (if (queue.size > 1) queue.removeAt(0) else queue.first())()
        }
    }

    private fun error(status: Int, type: String, headers: Map<String, String> = emptyMap()) =
        HttpResponse(status, headers, """{"type":"error","error":{"type":"$type","message":"made-up"}}""")

    private fun obj(body: String) = (Json.parse(body, 200_000) as JsonValue.Obj).fields

    @Test fun `the request names the model, the tools, low effort, and forbids tools only on the last round`() {
        val messages = listOf(ChatHistory.message("user", "How much on food?"))
        val body = obj(ChatRequest.body(DigestModel.HAIKU, DigestScope.FULL_DETAIL, messages))
        assertEquals("claude-haiku-5-5", (body["model"] as JsonValue.Str).value)
        assertEquals(ChatRequest.MAX_TOKENS.toString(), (body["max_tokens"] as JsonValue.Num).text)
        assertEquals("low", ((body["output_config"] as JsonValue.Obj).fields["effort"] as JsonValue.Str).value)
        assertNull(body["tool_choice"])
        assertNull(body["temperature"], "no sampling settings: current models refuse them")
        assertNull(body["thinking"], "thinking is left at the model's adaptive default")
        val names = (body["tools"] as JsonValue.Arr).items.map { ((it as JsonValue.Obj).fields["name"] as JsonValue.Str).value }
        assertEquals(
            listOf(
                "overview", "totals", "compare_periods", "list_transactions", "recurring_payments", "balances",
                "search_entries", "get_entry", "income_by_payer", "spending_by",
                "set_category", "set_category_for_all", "create_category", "add_note", "mark_transfer", "mark_not_transfer", "mark_ride",
                "set_balance", "rename_counterparty_display", "dismiss_review_item",
            ),
            names,
        )
        // No tool deletes, exports, or touches a key or the lock.
        assertTrue(names.none { n -> listOf("delete", "export", "key", "lock", "send").any { it in n } })

        val last = obj(ChatRequest.body(DigestModel.HAIKU, DigestScope.FULL_DETAIL, messages, toolsAllowed = false))
        assertEquals("none", ((last["tool_choice"] as JsonValue.Obj).fields["type"] as JsonValue.Str).value)
        assertEquals(body["tools"], last["tools"], "the tools stay declared, so the request's prefix does not change")

        val totals = obj(ChatRequest.body(DigestModel.HAIKU, DigestScope.TOTALS_ONLY, messages))
        val totalsNames = (totals["tools"] as JsonValue.Arr).items.map { ((it as JsonValue.Obj).fields["name"] as JsonValue.Str).value }
        assertEquals(listOf("overview", "totals", "compare_periods"), totalsNames)
    }

    @Test fun `replies are read - text, tool calls, refusals and cut-off answers`() {
        val tools = assertIs<ChatCallResult.Reply>(ChatTestData.tools(Triple("toolu_1", "totals", """{"from":"2026-11-01","to":"2026-11-30"}""")))
        assertEquals("tool_use", tools.stopReason)
        assertEquals(listOf("toolu_1"), tools.toolUses.map { it.id })
        assertEquals("thinking", ((tools.content.items.first() as JsonValue.Obj).fields["type"] as JsonValue.Str).value)
        val text = assertIs<ChatCallResult.Reply>(ChatTestData.text("You spent {f1}."))
        assertEquals("You spent {f1}.", text.text)
        assertEquals(3500L, text.inputTokens)

        fun stop(reason: String) = AnthropicChatClient.parse("""{"content":[{"type":"text","text":"x"}],"stop_reason":"$reason"}""")
        assertEquals(ChatCallResult.Failed(DigestProblem.DECLINED), stop("refusal"))
        assertEquals(ChatCallResult.Failed(DigestProblem.CUT_SHORT), stop("max_tokens"))
        assertEquals(ChatCallResult.Failed(DigestProblem.BAD_RESPONSE), stop("pause_turn"))
        assertEquals(ChatCallResult.Failed(DigestProblem.BAD_RESPONSE), AnthropicChatClient.parse("not json"))
        assertEquals(ChatCallResult.Failed(DigestProblem.BAD_RESPONSE), AnthropicChatClient.parse("""{"content":[],"stop_reason":"end_turn"}"""))
        assertEquals(ChatCallResult.Failed(DigestProblem.BAD_RESPONSE), AnthropicChatClient.parse("""{"content":[{"type":"text","text":"x"}],"stop_reason":"tool_use"}"""))
        assertEquals(ChatCallResult.Failed(DigestProblem.BAD_RESPONSE), AnthropicChatClient.parse("[".repeat(5000)))
    }

    @Test fun `failures map from the status alone, with one retry after a pause and none after a timeout`() = runBlocking {
        val pauses = mutableListOf<Long>()
        suspend fun run(vararg r: () -> HttpResponse): Pair<ChatCallResult, Int> {
            val t = FakeTransport(*r)
            val result = AnthropicChatClient(t) { pauses += it }.send("{}", key)
            return result to t.calls.size
        }
        assertEquals(ChatCallResult.Failed(DigestProblem.KEY_REJECTED) to 1, run({ error(401, "authentication_error") }))
        assertEquals(ChatCallResult.Failed(DigestProblem.NOT_PERMITTED) to 1, run({ error(403, "permission_error") }))
        val (retried, calls) = run({ error(529, "overloaded_error") }, { HttpResponse(200, emptyMap(), """{"content":[{"type":"text","text":"Fine."}],"stop_reason":"end_turn"}""") })
        assertIs<ChatCallResult.Reply>(retried)
        assertEquals(2, calls)
        assertEquals(1, pauses.size)
        assertEquals(ChatCallResult.Failed(DigestProblem.OVERLOADED) to 2, run({ error(529, "overloaded_error") }))
        val timeouts = FakeTransport({ throw TransportFailure(timedOut = true) })
        assertEquals(ChatCallResult.Failed(DigestProblem.TIMED_OUT), AnthropicChatClient(timeouts) { pauses += it }.send("{}", key))
        assertEquals(1, timeouts.calls.size, "never sent again after a timeout: the first may have been billed")
        val offline = FakeTransport({ throw TransportFailure(timedOut = false) })
        assertEquals(ChatCallResult.Failed(DigestProblem.NO_CONNECTION), AnthropicChatClient(offline).send("{}", key))
    }

    @Test fun `the request goes to the Messages API with the key in its header only`() = runBlocking {
        val t = FakeTransport({ HttpResponse(200, emptyMap(), """{"content":[{"type":"text","text":"Fine."}],"stop_reason":"end_turn"}""") })
        AnthropicChatClient(t).send("{}", key)
        val (url, headers) = t.calls.single()
        assertEquals(MessagesRequest.URL, url)
        assertEquals(key.value, headers["x-api-key"])
        assertTrue(url.startsWith("https://api.anthropic.com/"))
        assertFalse(url.contains(key.value))
    }
}
