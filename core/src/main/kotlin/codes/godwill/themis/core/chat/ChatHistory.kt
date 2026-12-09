package codes.godwill.themis.core.chat

import codes.godwill.themis.core.digest.DigestPeriod
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.core.digest.DigestText
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonValue
import java.time.format.TextStyle
import java.util.Locale

/**
 * One question and what came of it. [answer] is the model's text as it wrote it, references
 * unfilled; null when no answer came ([problem] says why, as a code the app maps to words).
 */
class ChatExchange(
    val question: String,
    val askedAtMs: Long,
    val answer: String? = null,
    val problem: String? = null,
    val modelId: String? = null,
    /** What the answer cost, from the replies' own token counts; null when they gave none. */
    val costMicroUsd: Long? = null,
    /** How many tool calls the answer took. */
    val toolCalls: Int = 0,
    /** Asked in totals-only mode. Only such exchanges are ever sent again in totals only. */
    val totalsOnly: Boolean = false,
    /** What the chat changed in the app while answering, in order; each can be undone. */
    val actions: List<ChatAction> = emptyList(),
) {
    fun withActions(list: List<ChatAction>) = ChatExchange(question, askedAtMs, answer, problem, modelId, costMicroUsd, toolCalls, totalsOnly, list)

    override fun toString(): String = "ChatExchange(answered=${answer != null}, hidden)"
}

/**
 * One conversation, as the phone keeps it: its exchanges, oldest first, and every figure its tools
 * gave ([book]). Its title is the first question, cut short.
 */
class ChatConversation(
    val id: String,
    val createdAtMs: Long,
    val exchanges: List<ChatExchange>,
    val book: FigureBook,
) {
    val title: String get() = exchanges.firstOrNull()?.question?.let { ChatHistory.titleOf(it) }.orEmpty()
    val updatedAtMs: Long get() = exchanges.lastOrNull()?.askedAtMs ?: createdAtMs

    override fun toString(): String = "ChatConversation(exchanges=${exchanges.size}, hidden)"
}

/**
 * The part of a conversation sent with a new question, decided in code, the same way every time:
 *  - only answered exchanges, newest first, while they fit in [MAX_EXCHANGES] and [MAX_CHARS];
 *  - each as the question and the answer as the model wrote it, followed by the values (as they
 *    were sent) of the references it used, so a follow-up ("and the month before?") has them;
 *  - the earlier questions left out are named in the new message, each cut to [NOTE_QUESTION_CHARS]
 *    characters, at most [MAX_NOTED] of them, so the model knows the thread without their answers.
 * No earlier tool call, tool result or thinking is sent again: each question's tools run afresh.
 *
 * In totals only, every question, new or earlier, goes as [sendable]: a pasted message's phone
 * numbers, account endings, references, links and balances are taken out first, so they never
 * leave the phone. In full detail the owner's words go as typed: the owner chose to give the
 * model everything, names and numbers included (2026-12-09), and a question about a number
 * ("who is 0700000001?") would be unanswerable with it taken out.
 */
object ChatHistory {
    const val MAX_EXCHANGES = 6
    const val MAX_CHARS = 8_000
    const val MAX_QUESTION_CHARS = 600
    const val NOTE_QUESTION_CHARS = 80
    const val MAX_NOTED = 5
    const val TITLE_CHARS = 48

    /**
     * A question as it is sent and shown: every identifier the digest never sends replaced by
     * [codes.godwill.themis.core.digest.DigestText.REMOVED], on one line. Applying it again changes nothing.
     */
    fun sendable(question: String): String = DigestText.marked(question)

    /** An answer as it goes back: its words scrubbed the same way, its references left whole. */
    private fun sendableAnswer(answer: String): String {
        val sb = StringBuilder()
        var i = 0
        for (m in ChatAnswer.REFERENCE.findAll(answer)) {
            sb.append(DigestText.holes(answer.substring(i, m.range.first))).append(m.value)
            i = m.range.last + 1
        }
        return sb.append(DigestText.holes(answer.substring(i))).toString()
    }

    /** A conversation's title from its first question: one line, cut at a word. */
    fun titleOf(question: String): String {
        val line = question.replace(Regex("\\s+"), " ").trim()
        if (line.length <= TITLE_CHARS) return line
        return line.take(TITLE_CHARS).substringBeforeLast(' ').ifEmpty { line.take(TITLE_CHARS) } + "…"
    }

    /**
     * The answer as it goes back to the model: its text, then the values of the references it used.
     * In [totalsOnly], only figures made in totals only are given values: one made in full detail
     * may be a single payment or name a person.
     */
    fun replayed(answer: String, book: FigureBook, totalsOnly: Boolean = false): String {
        val refs = ChatAnswer.REFERENCE.findAll(answer).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.distinct()
            .mapNotNull { book[it] }.filter { !totalsOnly || it.totalsOnly }.toList()
        val words = if (totalsOnly) sendableAnswer(answer) else answer
        if (refs.isEmpty()) return words
        return words + "\n\n(References used above: " + refs.joinToString("; ") { "${it.ref} = ${it.sent}" } + ")"
    }

    /**
     * The messages sent before the new question: alternating user and assistant text, oldest first.
     * In totals only, an exchange answered in full detail is never sent again, nor named: its
     * answer may hold names and exact amounts that totals only does not share.
     */
    fun prior(conversation: ChatConversation, scope: DigestScope = DigestScope.FULL_DETAIL): Prior {
        val totals = scope == DigestScope.TOTALS_ONLY
        val answered = conversation.exchanges.filter { it.answer != null && (!totals || it.totalsOnly) }
        val kept = ArrayList<Pair<String, String>>()
        var chars = 0
        for (x in answered.asReversed()) {
            if (kept.size >= MAX_EXCHANGES) break
            val a = replayed(x.answer!!, conversation.book, totalsOnly = totals)
            val q = if (totals) sendable(x.question) else x.question
            val size = q.length + a.length
            if (chars + size > MAX_CHARS) break
            chars += size
            kept += q to a
        }
        kept.reverse()
        val left = answered.dropLast(kept.size).map { if (totals) sendable(it.question) else it.question }
        val messages = kept.flatMap { (q, a) -> listOf(message("user", q), message("assistant", a)) }
        return Prior(messages, left)
    }

    /** What [prior] gives: the messages, and the questions left out, oldest first. */
    class Prior(val messages: List<JsonValue.Obj>, val leftOut: List<String>) {
        override fun toString(): String = "Prior(messages=${messages.size}, leftOut=${leftOut.size})"
    }

    /**
     * The new question's message: today's date (Nairobi), a note naming the questions [leftOut],
     * then the question, cut to [MAX_QUESTION_CHARS].
     */
    fun questionMessage(question: String, asOfMs: Long, leftOut: List<String>, scope: DigestScope = DigestScope.TOTALS_ONLY): JsonValue.Obj {
        val clean: (String) -> String = if (scope == DigestScope.TOTALS_ONLY) ::sendable else { s -> s }
        val today = DigestPeriod.dateOf(asOfMs)
        val sb = StringBuilder()
        sb.append("Today is ").append(today.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.UK)).append(' ').append(today).append(", Nairobi time.")
        if (leftOut.isNotEmpty()) {
            val noted = leftOut.takeLast(MAX_NOTED)
            sb.append("\nEarlier in this chat, not repeated here, I asked: ")
            sb.append(noted.joinToString("; ") { "\"" + oneLine(clean(it), NOTE_QUESTION_CHARS) + "\"" })
            if (leftOut.size > noted.size) sb.append(" and earlier questions")
            sb.append('.')
        }
        sb.append("\n\nMy question: ").append(oneLine(clean(question), MAX_QUESTION_CHARS))
        return message("user", sb.toString())
    }

    private fun oneLine(s: String, max: Int): String {
        val line = s.replace(Regex("\\s+"), " ").trim()
        return if (line.length <= max) line else line.take(max).trimEnd() + "…"
    }

    fun message(role: String, text: String): JsonValue.Obj = Json.obj("role" to Json.str(role), "content" to Json.str(text))
}
