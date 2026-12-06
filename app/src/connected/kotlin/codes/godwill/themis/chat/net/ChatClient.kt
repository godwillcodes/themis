package codes.godwill.themis.chat.net

import codes.godwill.themis.core.chat.ChatPrompt
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonError
import codes.godwill.themis.core.digest.JsonValue
import codes.godwill.themis.digest.ApiKey
import codes.godwill.themis.digest.DigestModel
import codes.godwill.themis.digest.DigestProblem
import codes.godwill.themis.digest.net.AnthropicDigestClient
import codes.godwill.themis.digest.net.HttpTransport
import codes.godwill.themis.digest.net.HttpsTransport
import codes.godwill.themis.digest.net.MessagesRequest
import codes.godwill.themis.digest.net.TransportFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible

/**
 * The chat's Messages API request: the same raw HTTPS as the digest ([HttpsTransport], the
 * platform's own stack, api.anthropic.com only), never the Java SDK, whose built-in HTTP logger,
 * OkHttp and reflection the build checks forbid (see [AnthropicDigestClient]).
 *
 * - Not streamed: [HttpsTransport] reads one whole response, and a chat answer is a few
 *   sentences. The screen shows each tool the model calls while it works instead.
 * - Thinking is left at the model's default (adaptive); effort "low", Anthropic's suggested
 *   level for chat, keeps each answer quick and cheap.
 * - No forced tool choice: the current models refuse one; the prompt says when to call tools.
 * - The system text and tools are fixed for a conversation (only the detail setting picks
 *   them), so the prefix the model's thinking is bound to never changes within a question.
 */
object ChatRequest {
    /** Room for the model's thinking, its tool calls and an answer of a few sentences. */
    const val MAX_TOKENS = 4096L
    const val EFFORT = "low"

    /**
     * The request. With [toolsAllowed] false the tools are still declared (the prefix stays the
     * same) but tool choice "none" makes the model answer with what it has.
     */
    fun body(model: DigestModel, scope: DigestScope, messages: List<JsonValue>, toolsAllowed: Boolean = true): String {
        val fields = linkedMapOf<String, JsonValue>(
            "model" to Json.str(model.id),
            "max_tokens" to Json.num(MAX_TOKENS),
            "system" to Json.str(ChatPrompt.system(scope)),
            "tools" to JsonValue.Arr(ChatPrompt.tools(scope)),
            "messages" to JsonValue.Arr(messages),
            "output_config" to Json.obj("effort" to Json.str(EFFORT)),
        )
        if (!toolsAllowed) fields["tool_choice"] = Json.obj("type" to Json.str("none"))
        return Json.render(JsonValue.Obj(fields))
    }
}

/** One tool call the model asked for. Its input is the model's, checked by the tool before use. */
class ToolUse(val id: String, val name: String, val input: JsonValue) {
    override fun toString(): String = "ToolUse($name, hidden)"
}

/** What one request gave back. */
sealed interface ChatCallResult {
    /**
     * A reply: why it stopped, its content exactly as it came (sent back unchanged when the model
     * called tools, thinking blocks and all), its text and its tool calls.
     */
    class Reply(
        val stopReason: String,
        val content: JsonValue.Arr,
        val text: String,
        val toolUses: List<ToolUse>,
        val inputTokens: Long?,
        val outputTokens: Long?,
    ) : ChatCallResult {
        override fun toString(): String = "Reply($stopReason, tools=${toolUses.size}, hidden)"
    }

    data class Failed(val problem: DigestProblem) : ChatCallResult
}

/** Sends one chat request. Tests pass a fake. */
fun interface ChatClient {
    suspend fun send(body: String, key: ApiKey): ChatCallResult
}

/**
 * Posts with [transport] and maps failures from the status and error type only, as the digest
 * does ([AnthropicDigestClient.problemOf]); nothing the server says is shown. At most one retry,
 * after a pause, for a short rate limit, an overload or a server error; never after a timeout or
 * a lost connection, since the first request may have reached the model and every call is billed.
 */
class AnthropicChatClient(
    private val transport: HttpTransport = HttpsTransport(),
    private val pause: suspend (Long) -> Unit = { delay(it) },
) : ChatClient {
    override suspend fun send(body: String, key: ApiKey): ChatCallResult {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val headers = MessagesRequest.headers(key.value)
        var attempt = 0
        while (true) {
            attempt++
            val response = try {
                runInterruptible(Dispatchers.IO) { transport.post(MessagesRequest.URL, headers, bytes) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: TransportFailure) {
                return ChatCallResult.Failed(if (failure.timedOut) DigestProblem.TIMED_OUT else DigestProblem.NO_CONNECTION)
            } catch (_: Exception) {
                return ChatCallResult.Failed(DigestProblem.NO_CONNECTION)
            }
            if (response.status in 200..299) return parse(response.body)
            val problem = AnthropicDigestClient.problemOf(response)
            val wait = AnthropicDigestClient.retryDelayMs(response, problem)
            if (attempt >= AnthropicDigestClient.MAX_ATTEMPTS || wait == null) return ChatCallResult.Failed(problem)
            pause(wait)
        }
    }

    companion object {
        /**
         * The reply, or why there is none. A refusal and a reply cut at the token cap are failures:
         * neither is shown, and no tool of a cut reply is run. Never throws.
         */
        fun parse(body: String): ChatCallResult = try {
            val root = Json.parse(body, HttpsTransport.MAX_BODY_BYTES) as? JsonValue.Obj ?: throw JsonError("not_object")
            val stop = (root.fields["stop_reason"] as? JsonValue.Str)?.value.orEmpty()
            when (stop) {
                "refusal" -> ChatCallResult.Failed(DigestProblem.DECLINED)
                "max_tokens" -> ChatCallResult.Failed(DigestProblem.CUT_SHORT)
                "end_turn", "tool_use", "stop_sequence" -> {
                    val content = root.fields["content"] as? JsonValue.Arr ?: throw JsonError("no_content")
                    val text = StringBuilder()
                    val tools = ArrayList<ToolUse>()
                    for (block in content.items) {
                        val b = (block as? JsonValue.Obj)?.fields ?: continue
                        when ((b["type"] as? JsonValue.Str)?.value) {
                            "text" -> (b["text"] as? JsonValue.Str)?.value?.let { text.append(it) }
                            "tool_use" -> {
                                val id = (b["id"] as? JsonValue.Str)?.value ?: throw JsonError("tool_without_id")
                                val name = (b["name"] as? JsonValue.Str)?.value ?: throw JsonError("tool_without_name")
                                tools += ToolUse(id, name, b["input"] ?: JsonValue.Null)
                            }
                        }
                    }
                    if (stop == "tool_use" && tools.isEmpty()) throw JsonError("tool_use_without_tool")
                    if (stop != "tool_use" && text.isBlank()) throw JsonError("empty")
                    val usage = (root.fields["usage"] as? JsonValue.Obj)?.fields
                    fun tokens(k: String) = (usage?.get(k) as? JsonValue.Num)?.text?.toLongOrNull()?.takeIf { it >= 0 }
                    ChatCallResult.Reply(stop, content, text.toString(), tools, tokens("input_tokens"), tokens("output_tokens"))
                }
                else -> ChatCallResult.Failed(DigestProblem.BAD_RESPONSE)
            }
        } catch (_: JsonError) {
            ChatCallResult.Failed(DigestProblem.BAD_RESPONSE)
        } catch (_: RuntimeException) {
            ChatCallResult.Failed(DigestProblem.BAD_RESPONSE)
        } catch (_: StackOverflowError) {
            ChatCallResult.Failed(DigestProblem.BAD_RESPONSE)
        }
    }
}
