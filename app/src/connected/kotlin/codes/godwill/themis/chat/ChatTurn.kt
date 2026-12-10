package codes.godwill.themis.chat

import codes.godwill.themis.chat.net.ChatCallResult
import codes.godwill.themis.chat.net.ChatClient
import codes.godwill.themis.chat.net.ChatRequest
import codes.godwill.themis.core.chat.ChatConversation
import codes.godwill.themis.core.chat.ChatData
import codes.godwill.themis.core.chat.ChatHistory
import codes.godwill.themis.core.chat.ChatTool
import codes.godwill.themis.core.chat.ChatTools
import codes.godwill.themis.core.chat.ChatAction
import codes.godwill.themis.core.chat.ChatPrompt
import codes.godwill.themis.core.chat.ChatWriter
import codes.godwill.themis.core.chat.ToolOutcome
import codes.godwill.themis.core.chat.WriteOutcome
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonValue
import codes.godwill.themis.digest.ApiKey
import codes.godwill.themis.digest.CostEstimate
import codes.godwill.themis.digest.DigestModel
import codes.godwill.themis.digest.DigestProblem
import codes.godwill.themis.core.digest.DigestScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Why a question got no answer. Stored by name with the exchange; carries no text from anywhere. */
enum class ChatProblem {
    NO_KEY, KEY_UNREADABLE, KEY_BUSY, NO_DATA, TOO_MANY_STEPS,
    KEY_REJECTED, NOT_PERMITTED, BILLING, SPEND_LIMIT, RATE_LIMITED, OVERLOADED, SERVER, MODEL_UNAVAILABLE,
    REQUEST_REFUSED, NO_CONNECTION, TIMED_OUT, CUT_SHORT, DECLINED, BAD_RESPONSE, NOT_KEPT,

    /** Stop was pressed after the chat had already changed something: the changes are kept, with their Undo. */
    STOPPED,

    /** The app closed while the chat was changing things: the changes made are kept, with their Undo. */
    INTERRUPTED,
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

/** How one question went. [actions]: what the chat changed in the app on the way, kept even when the answer failed. */
sealed interface TurnResult {
    val actions: List<ChatAction>

    /** [text] is the answer as the model wrote it, entry references made figures, others unfilled. */
    class Answered(val text: String, val costMicroUsd: Long?, val toolCalls: Int, override val actions: List<ChatAction> = emptyList()) : TurnResult {
        override fun toString(): String = "Answered(tools=$toolCalls, actions=${actions.size}, hidden)"
    }

    data class Failed(val problem: ChatProblem, val costMicroUsd: Long?, val toolCalls: Int, override val actions: List<ChatAction> = emptyList()) : TurnResult
}

/**
 * One question, answered: the request, the tools the model asks for (run here, on the phone,
 * against [data]), their results sent back, until the model answers.
 *
 * - In full detail the whole ledger goes with every request as a cached block ([ChatTools.ledgerBlock]).
 * - The model's content is sent back exactly as it came, thinking blocks included, and later
 *   messages are only ever appended, so its thinking stays valid within the question.
 * - At most [MAX_ROUNDS] requests. The last one forbids tools (tool choice "none", which every
 *   current model accepts), so the model must answer with what it has.
 * - At most [MAX_TOOL_CALLS] tool calls in all; a call past that gets an error result, never a run.
 * - A write tool is checked here ([ChatTools.plan]) and applied by [writer], at most
 *   [ChatPrompt.MAX_WRITES_PER_QUESTION] changes per question; past that every write is refused
 *   and the model is told to summarise. Each change applied is an [ChatAction] the owner can undo.
 * - Every figure the tools make goes into the conversation's book, so the answer's references
 *   can be filled and its figures opened.
 */
class ChatTurn(
    private val client: ChatClient,
    private val model: DigestModel,
    private val scope: DigestScope,
    private val key: ApiKey,
    private val writer: ChatWriter? = null,
    private val newActionId: () -> String = { java.util.UUID.randomUUID().toString() },
    /** The system prompt; the daily coach brings its own. */
    private val system: String = ChatPrompt.system(scope),
    /** No tool that changes anything is offered (the daily coach). */
    private val readOnly: Boolean = false,
    /** Changes allowed in one question. */
    private val maxWrites: Int = ChatPrompt.MAX_WRITES_PER_QUESTION,
) {
    suspend fun ask(conversation: ChatConversation, question: String, data: ChatData, onTool: (ChatTool) -> Unit = {}, onAction: (ChatAction) -> Unit = {}): TurnResult {
        val prior = ChatHistory.prior(conversation, scope)
        val messages = ArrayList<JsonValue>(prior.messages)
        messages += ChatHistory.questionMessage(question, data.asOfMs, prior.leftOut, scope)
        val tools = ChatTools(data, scope, conversation.book)
        return ask(messages, tools, onTool, onAction)
    }

    /** Runs the loop on [messages] as they are: the coach passes its own first message. */
    suspend fun ask(messages: ArrayList<JsonValue>, tools: ChatTools, onTool: (ChatTool) -> Unit = {}, onAction: (ChatAction) -> Unit = {}): TurnResult {
        val tally = Tally()
        val ledger = if (scope == DigestScope.FULL_DETAIL) tools.ledgerBlock() else null
        return try {
            loop(messages, tools, ledger, tally, onTool, onAction)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Whatever went wrong, the requests already made were billed: the cost is still shown.
            TurnResult.Failed(ChatProblem.BAD_RESPONSE, tally.cost(), tally.calls, tally.actions.toList())
        }
    }

    /** What the question has used so far. */
    private inner class Tally {
        var input = 0L
        var output = 0L
        var cacheWrite = 0L
        var cacheRead = 0L
        /** Priced request by request: the long-prompt line is per request. */
        var micro = 0L
        var usageKnown = true
        var calls = 0
        var writes = 0
        val actions = ArrayList<ChatAction>()
        fun cost(): Long? = if (usageKnown) micro else null
    }

    private suspend fun loop(
        messages: ArrayList<JsonValue>,
        tools: ChatTools,
        ledger: String?,
        t: Tally,
        onTool: (ChatTool) -> Unit,
        onAction: (ChatAction) -> Unit,
    ): TurnResult {
        for (round in 1..MAX_ROUNDS) {
            val body = ChatRequest.body(model, scope, messages, toolsAllowed = round < MAX_ROUNDS, ledger = ledger, system = system, readOnly = readOnly)
            // Stopped while a change was being written: no further request goes.
            currentCoroutineContext().ensureActive()
            val reply = client.send(body, key)
            if (reply is ChatCallResult.Failed) return TurnResult.Failed(ChatProblem.of(reply.problem), t.cost().takeIf { round > 1 }, t.calls, t.actions.toList())
            reply as ChatCallResult.Reply
            if (reply.inputTokens == null || reply.outputTokens == null) t.usageKnown = false
            t.input += reply.inputTokens ?: 0
            t.output += reply.outputTokens ?: 0
            t.cacheWrite += reply.cacheWriteTokens
            t.cacheRead += reply.cacheReadTokens
            t.micro += CostEstimate.actual(reply.inputTokens ?: 0, reply.outputTokens ?: 0, reply.cacheWriteTokens, reply.cacheReadTokens, model)
            if (reply.stopReason != "tool_use") {
                val text = if (scope == DigestScope.FULL_DETAIL) tools.resolveEntryRefs(reply.text) else reply.text
                return TurnResult.Answered(text, t.cost(), t.calls, t.actions.toList())
            }
            if (round == MAX_ROUNDS) break
            messages += Json.obj("role" to Json.str("assistant"), "content" to reply.content)
            val results = ArrayList<JsonValue>()
            for (use in reply.toolUses) {
                t.calls++
                val tool = ChatTool.byId(use.name)
                val outcome = when {
                    t.calls > MAX_TOOL_CALLS -> ToolOutcome(Json.render(Json.obj("error" to Json.str("Too many tool calls for one question. Answer with what you have."))), true)
                    tool?.write == true -> {
                        // Stopped during an earlier change in this reply: the rest are not made.
                        currentCoroutineContext().ensureActive()
                        onTool(tool)
                        write(tools, use.name, use.input, t, onAction)
                    }
                    else -> {
                        tool?.let(onTool)
                        tools.run(use.name, use.input)
                    }
                }
                val fields = linkedMapOf<String, JsonValue>(
                    "type" to Json.str("tool_result"),
                    "tool_use_id" to Json.str(use.id),
                    "content" to Json.str(outcome.content),
                )
                if (outcome.isError) fields["is_error"] = JsonValue.Bool(true)
                results += JsonValue.Obj(fields)
            }
            messages += Json.obj("role" to Json.str("user"), "content" to JsonValue.Arr(results))
        }
        return TurnResult.Failed(ChatProblem.TOO_MANY_STEPS, t.cost(), t.calls, t.actions.toList())
    }

    /** Checks and applies one write; every refusal is a tool error the model reads. */
    private suspend fun write(tools: ChatTools, name: String, input: JsonValue, t: Tally, onAction: (ChatAction) -> Unit): ToolOutcome {
        val w = writer?.takeIf { !readOnly } ?: return tools.refused("Changes are not available here.")
        val planned = tools.plan(name, input)
        val request = planned.request ?: return planned.error!!
        if (t.writes + request.size > maxWrites) {
            return tools.refused(
                "That would pass the limit of $maxWrites changes for one question. Stop here, tell the owner what you changed " +
                    "and what is left, and they can ask again to carry on.",
            )
        }
        // Once a change starts it finishes and is recorded, Stop or not: a change applied with no
        // record would have no Undo. Stop takes effect at the next request.
        return withContext(NonCancellable) {
            when (val outcome = w.apply(request, newActionId())) {
                is WriteOutcome.Applied -> {
                    t.writes += request.size
                    t.actions += outcome.action
                    onAction(outcome.action)
                    tools.record(request, outcome.action)
                    tools.applied(outcome.action)
                }
                is WriteOutcome.Refused -> {
                    tools.refusedTransfers(outcome.noTransfer)
                    tools.refused(outcome.reason)
                }
            }
        }
    }

    companion object {
        const val MAX_ROUNDS = 8
        const val MAX_TOOL_CALLS = 30
    }
}
