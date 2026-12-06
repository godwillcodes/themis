package codes.godwill.themis.chat

import codes.godwill.themis.chat.net.AnthropicChatClient
import codes.godwill.themis.chat.net.ChatCallResult
import codes.godwill.themis.chat.net.ChatClient
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.chat.ChatData
import codes.godwill.themis.core.digest.DigestDetail
import codes.godwill.themis.core.insights.InsightDefaults
import codes.godwill.themis.digest.ApiKey
import codes.godwill.themis.digest.DigestTestData
import codes.godwill.themis.digest.key.AiKeyInfo
import codes.godwill.themis.digest.key.AiKeyList
import codes.godwill.themis.digest.key.AiKeyVault
import codes.godwill.themis.digest.key.AiProvider
import codes.godwill.themis.digest.key.KeyEntryProblem
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONObject

/** Made-up data for the chat tests: the digest's synthetic ledger, with a balance and a note. */
object ChatTestData {
    const val NOTE = "birthday cake"

    /** Things that must never be in a request: the person's number, an account ending, a transaction code, a message key. */
    val FORBIDDEN = listOf(DigestTestData.PERSON_NUMBER, "XX0000", "TEST0000001", "msg:", "sk-ant", "TESTKEY")

    fun data(nowMs: Long = DigestTestData.asOf): ChatData {
        val base = DigestTestData.ledger()
        // The last Absa payment prints a balance, so the balances tool has something to read.
        val entries = base.entries.map { e -> if (e.key.value == "msg:nov-shop") e.copy(balanceAfter = Money(5_432_100)) else e }
        val ledger = base.copy(entries = entries)
        val detail = DigestDetail(
            ledger,
            categoryOf = InsightDefaults::categoryOf,
            notes = mapOf(TransactionKey.restore("msg:nov-cafe") to NOTE),
            labels = mapOf(TransactionKey.restore("msg:nov-cafe") to setOf("family")),
        )
        return ChatData(detail, nowMs)
    }

    /** The reference a fresh conversation's first "totals" call gives its total, worked out the way the app will. */
    fun totalRef(input: String, data: ChatData = data()): String {
        val book = codes.godwill.themis.core.chat.FigureBook()
        val out = codes.godwill.themis.core.chat.ChatTools(data, codes.godwill.themis.core.digest.DigestScope.FULL_DETAIL, book)
            .run("totals", codes.godwill.themis.core.digest.Json.parse(input, 10_000))
        val root = codes.godwill.themis.core.digest.Json.parse(out.content, 200_000) as codes.godwill.themis.core.digest.JsonValue.Obj
        val total = root.fields["total"] as codes.godwill.themis.core.digest.JsonValue.Obj
        return (total.fields["ref"] as codes.godwill.themis.core.digest.JsonValue.Str).value
    }

    const val NOVEMBER = """{"from":"2026-11-01","to":"2026-11-30"}"""

    /** A reply that calls tools: (id, name, input JSON) each, after a thinking block that must come back unchanged. */
    fun tools(vararg uses: Triple<String, String, String>): ChatCallResult = AnthropicChatClient.parse(
        """{"id":"msg_test","type":"message","role":"assistant","content":[{"type":"thinking","thinking":"","signature":"c2lnLXRlc3Q="},""" +
            uses.joinToString(",") { (id, name, input) -> """{"type":"tool_use","id":"$id","name":"$name","input":$input}""" } +
            """],"stop_reason":"tool_use","usage":{"input_tokens":3000,"output_tokens":200}}""",
    )

    /** A final answer. */
    fun text(text: String): ChatCallResult = AnthropicChatClient.parse(
        """{"id":"msg_test","type":"message","role":"assistant","content":[{"type":"text","text":${JSONObject.quote(text)}}],""" +
            """"stop_reason":"end_turn","usage":{"input_tokens":3500,"output_tokens":120}}""",
    )
}

/** Records every request body and answers from [replies] in turn (the last repeats). Waits on [gate] first when set. */
class ScriptedClient(vararg replies: ChatCallResult) : ChatClient {
    private val queue = replies.toMutableList()
    val bodies = mutableListOf<String>()
    val keys = mutableListOf<String>()
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun send(body: String, key: ApiKey): ChatCallResult {
        bodies += body
        keys += key.value
        gate?.await()
        return if (queue.size > 1) queue.removeAt(0) else queue.first()
    }
}

/** One made-up key, or none. */
class OneKeyVault(private val has: Boolean = true) : AiKeyVault {
    private val info = AiKeyInfo("abcdefabcdefabcd", "Personal", AiProvider.ANTHROPIC, "sk-ant-…0000", 0)
    var active: String? = if (has) info.id else null
    override fun list(): AiKeyList = if (has) AiKeyList(listOf(info), active) else AiKeyList.EMPTY
    override fun add(name: String?, typed: CharArray, provider: AiProvider): KeyEntryProblem? = null
    override fun read(id: String): ApiKey? = if (has && id == info.id) ApiKey(DigestTestData.KEY_A) else null
    override fun rename(id: String, name: String) = true
    override fun setActive(id: String): Boolean { active = id; return true }
    override fun remove(id: String) = Unit
}
