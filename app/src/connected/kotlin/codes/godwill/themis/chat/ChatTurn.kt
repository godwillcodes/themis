package codes.godwill.themis.chat

import codes.godwill.themis.chat.net.ChatCallResult
import codes.godwill.themis.chat.net.ChatClient
import codes.godwill.themis.chat.net.ChatRequest
import codes.godwill.themis.core.chat.ChatConversation
import codes.godwill.themis.core.chat.ChatData
import codes.godwill.themis.core.chat.ChatHistory
import codes.godwill.themis.core.chat.ChatTool
import codes.godwill.themis.core.chat.ChatTools
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonValue
import codes.godwill.themis.digest.ApiKey
import codes.godwill.themis.digest.CostEstimate
import codes.godwill.themis.digest.DigestModel
import codes.godwill.themis.digest.DigestProblem
import codes.godwill.themis.core.digest.DigestScope

/** Why a question got no answer. Stored by name with the exchange; carries no text from anywhere. */
enum class ChatProblem {
    NO_KEY, KEY_UNREADABLE, KEY_BUSY, NO_DATA, TOO_MANY_STEPS,
    KEY_REJECTED, NOT_PERMITTED, BILLING, SPEND_LIMIT, RATE_LIMITED, OVERLOADED, SERVER, MODEL_UNAVAILABLE,
    REQUEST_REFUSED, NO_CONNECTION, TIMED_OUT, CUT_SHORT, DECLINED, BAD_RESPONSE, NOT_KEPT,
    ;

    companion object {
        fun of(p: DigestProblem): ChatProblem = when (p) {
            DigestProblem.NOT_AVAILABLE -> BAD_RESPONSE
            DigestProblem.KEY_REJECTED -> KEY_REJECTED
            DigestProblem.NOT_PERMITTED -> NOT_PERMITTED
            DigestProblem.BILLING -> BILLING
            DigestProblem.SPEND_LIMIT -> SPEND_LIMIT
            DigestProblem.RATE_LIMITED -> RATE_LIMITED
            DigestProblem.OVERLOADED -> OVERLOADED
            DigestProblem.SERVER -> SERVER
            DigestProblem.MODEL_UNAVAILABLE -> MODEL_UNAVAILABLE
            DigestProblem.REQUEST_REFUSED -> REQUEST_REFUSED
            DigestProblem.NO_CONNECTION -> NO_CONNECTION
            DigestProblem.TIMED_OUT -> TIMED_OUT
            DigestProblem.CUT_SHORT -> CUT_SHORT
            DigestProblem.DECLINED -> DECLINED
            DigestProblem.BAD_RESPONSE -> BAD_RESPONSE
        }

        fun byName(name: String?): ChatProblem? = entries.firstOrNull { it.name == name }
    }
}

/** How one question went. */
sealed interface TurnResult {
    /** [text] is the answer as the model wrote it, references unfilled. */
    class Answered(val text: String, val costMicroUsd: Long?, val toolCalls: Int) : TurnResult {
        override fun toString(): String = "Answered(tools=$toolCalls, hidden)"
    }

    data class Failed(val problem: ChatProblem, val costMicroUsd: Long?, val toolCalls: Int) : TurnResult
}

/**
 * One question, answered: the request, the tools the model asks for (run here, on the phone,
 * against [data]), their results sent back, until the model answers.
 *
 * - The model's content is sent back exactly as it came, thinking blocks included, and later
 *   messages are only ever appended, so its thinking stays valid within the question.
 * - At most [MAX_ROUNDS] requests. The last one forbids tools (tool choice "none", which every
 *   current model accepts), so the model must answer with what it has.
 * - At most [MAX_TOOL_CALLS] tool calls in all; a call past that gets an error result, never a run.
 * - Every figure the tools make goes into the conversation's book, so the answer's references
 *   can be filled and its figures opened.
 */
class ChatTurn(
    private val client: ChatClient,
    private val model: DigestModel,
    private val scope: DigestScope,
    private val key: ApiKey,
) {
    suspend fun ask(conversation: ChatConversation, question: String, data: ChatData, onTool: (ChatTool) -> Unit = {}): TurnResult {
        val prior = ChatHistory.prior(conversation, scope)
        val messages = ArrayList<JsonValue>(prior.messages)
        messages += ChatHistory.questionMessage(question, data.asOfMs, prior.leftOut)
        val tools = ChatTools(data, scope, conversation.book)
        val tally = Tally()
        return try {
            loop(messages, tools, tally, onTool)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Whatever went wrong, the requests already made were billed: the cost is still shown.
            TurnResult.Failed(ChatProblem.BAD_RESPONSE, tally.cost(), tally.calls)
        }
    }

    /** What the question has used so far. */
    private inner class Tally {
        var input = 0L
        var output = 0L
        var usageKnown = true
        var calls = 0
        fun cost(): Long? = if (usageKnown) CostEstimate.actual(input, output, model) else null
    }

    private suspend fun loop(messages: ArrayList<JsonValue>, tools: ChatTools, t: Tally, onTool: (ChatTool) -> Unit): TurnResult {
        for (round in 1..MAX_ROUNDS) {
            val body = ChatRequest.body(model, scope, messages, toolsAllowed = round < MAX_ROUNDS)
            val reply = client.send(body, key)
            if (reply is ChatCallResult.Failed) return TurnResult.Failed(ChatProblem.of(reply.problem), t.cost().takeIf { round > 1 }, t.calls)
            reply as ChatCallResult.Reply
            if (reply.inputTokens == null || reply.outputTokens == null) t.usageKnown = false
            t.input += reply.inputTokens ?: 0
            t.output += reply.outputTokens ?: 0
            if (reply.stopReason != "tool_use") return TurnResult.Answered(reply.text, t.cost(), t.calls)
            if (round == MAX_ROUNDS) break
            messages += Json.obj("role" to Json.str("assistant"), "content" to reply.content)
            val results = reply.toolUses.map { use ->
                t.calls++
                val outcome = if (t.calls > MAX_TOOL_CALLS) {
                    codes.godwill.themis.core.chat.ToolOutcome(Json.render(Json.obj("error" to Json.str("Too many tool calls for one question. Answer with what you have."))), true)
                } else {
                    ChatTool.byId(use.name)?.let(onTool)
                    tools.run(use.name, use.input)
                }
                val fields = linkedMapOf<String, JsonValue>(
                    "type" to Json.str("tool_result"),
                    "tool_use_id" to Json.str(use.id),
                    "content" to Json.str(outcome.content),
                )
                if (outcome.isError) fields["is_error"] = JsonValue.Bool(true)
                JsonValue.Obj(fields)
            }
            messages += Json.obj("role" to Json.str("user"), "content" to JsonValue.Arr(results))
        }
        return TurnResult.Failed(ChatProblem.TOO_MANY_STEPS, t.cost(), t.calls)
    }

    companion object {
        const val MAX_ROUNDS = 6
        const val MAX_TOOL_CALLS = 12
    }
}
