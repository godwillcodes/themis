package codes.godwill.themis.coach

import android.content.Context
import codes.godwill.themis.chat.ChatPreferences
import codes.godwill.themis.chat.ChatProblem
import codes.godwill.themis.chat.ChatStore
import codes.godwill.themis.chat.ChatStorage
import codes.godwill.themis.chat.ChatTurn
import codes.godwill.themis.chat.TurnResult
import codes.godwill.themis.chat.net.ChatClient
import codes.godwill.themis.core.chat.ChatAnswer
import codes.godwill.themis.core.chat.ChatConversation
import codes.godwill.themis.core.chat.ChatData
import codes.godwill.themis.core.chat.ChatExchange
import codes.godwill.themis.core.chat.ChatTools
import codes.godwill.themis.core.chat.FigureBook
import codes.godwill.themis.core.coach.CoachKind
import codes.godwill.themis.core.coach.CoachPlan
import codes.godwill.themis.core.coach.CoachPrompt
import codes.godwill.themis.core.coach.DailyCoach
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.core.digest.JsonValue
import codes.godwill.themis.digest.DigestPreferences
import codes.godwill.themis.digest.key.AiKeyVault
import kotlinx.coroutines.CancellationException
import java.security.SecureRandom

/**
 * The daily coach's settings, in the chat's preferences file (so the offline build's clean-up
 * removes them with the chat). Both runs are on by default: the owner asked for them. Neither
 * sends anything until the owner has agreed to the chat's consent, which says so, and has a key.
 */
interface CoachPreferences {
    var evening: Boolean
    var morning: Boolean

    /** Minutes after midnight, Nairobi time. */
    var eveningAt: Int
    var morningAt: Int

    /** The owner's monthly budget in minor units, or null when not set (a typical month is used). */
    var budgetMinor: Long?

    /** The newest reading, opened by its notification. */
    var latest: String?

    companion object {
        const val EVENING_DEFAULT = 21 * 60
        const val MORNING_DEFAULT = 7 * 60 + 30
    }
}

class InMemoryCoachPreferences(
    override var evening: Boolean = true,
    override var morning: Boolean = true,
    override var eveningAt: Int = CoachPreferences.EVENING_DEFAULT,
    override var morningAt: Int = CoachPreferences.MORNING_DEFAULT,
    override var budgetMinor: Long? = null,
    override var latest: String? = null,
) : CoachPreferences

class SharedCoachPreferences(context: Context) : CoachPreferences {
    private val prefs = context.applicationContext.getSharedPreferences(codes.godwill.themis.chat.ChatStorage.PREFERENCES, Context.MODE_PRIVATE)

    override var evening: Boolean
        get() = prefs.getBoolean("coach.evening", true)
        set(v) { prefs.edit().putBoolean("coach.evening", v).apply() }
    override var morning: Boolean
        get() = prefs.getBoolean("coach.morning", true)
        set(v) { prefs.edit().putBoolean("coach.morning", v).apply() }
    override var eveningAt: Int
        get() = prefs.getInt("coach.evening_at", CoachPreferences.EVENING_DEFAULT).coerceIn(0, 1439)
        set(v) { prefs.edit().putInt("coach.evening_at", v.coerceIn(0, 1439)).apply() }
    override var morningAt: Int
        get() = prefs.getInt("coach.morning_at", CoachPreferences.MORNING_DEFAULT).coerceIn(0, 1439)
        set(v) { prefs.edit().putInt("coach.morning_at", v.coerceIn(0, 1439)).apply() }
    override var budgetMinor: Long?
        get() = prefs.getLong("coach.budget", -1L).takeIf { it > 0 }
        set(v) { prefs.edit().apply { if (v == null || v <= 0) remove("coach.budget") else putLong("coach.budget", v) }.apply() }
    override var latest: String?
        get() = prefs.getString("coach.latest", null)
        set(v) { prefs.edit().putString("coach.latest", v).apply() }
}

/** How one run went. Carries no text from the request or the reply except the reading itself. */
sealed interface CoachOutcome {
    /** Nothing was sent: turned off, no consent, totals only, no key or no data. */
    data class Skipped(val why: String) : CoachOutcome

    class Done(val conversation: ChatConversation, val plan: CoachPlan, val headline: String) : CoachOutcome {
        override fun toString(): String = "CoachOutcome.Done(hidden)"
    }

    data class Failed(val problem: ChatProblem) : CoachOutcome
}

/**
 * One daily reading: the day's numbers worked out in code ([DailyCoach]), the whole ledger as the
 * chat's cached block, the coach's own system text and read-only tools, and the reading kept as a
 * conversation in Ask Themis, where its figures open and the owner can ask a follow-up.
 */
class DailyCoachRunner(
    private val keys: AiKeyVault,
    private val client: ChatClient,
    private val store: ChatStore,
    private val chat: ChatPreferences,
    private val ai: DigestPreferences,
    private val coach: CoachPreferences,
    private val source: suspend (Long) -> ChatData?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun run(kind: CoachKind): CoachOutcome {
        if (!(if (kind == CoachKind.EVENING) coach.evening else coach.morning)) return CoachOutcome.Skipped("off")
        if (!chat.consentedFull) return CoachOutcome.Skipped("no consent")
        // The coach reads everything; in totals only the owner chose to send no entries, so it stays quiet.
        if (ai.scope != DigestScope.FULL_DETAIL) return CoachOutcome.Skipped("totals only")
        val keyId = keys.list().activeId ?: return CoachOutcome.Skipped("no key")
        val key = keys.read(keyId) ?: return CoachOutcome.Skipped("no key")
        val now = clock()
        val data = source(now) ?: return CoachOutcome.Skipped("no data")
        val plan = DailyCoach.plan(data, kind, coach.budgetMinor)
        val book = FigureBook()
        val first = CoachPrompt.message(plan, book, now)
        val tools = ChatTools(data, DigestScope.FULL_DETAIL, book)
        val model = ai.model
        val result = try {
            ChatTurn(client, model, DigestScope.FULL_DETAIL, key, writer = null, system = CoachPrompt.SYSTEM, readOnly = true)
                .ask(arrayListOf<JsonValue>(first), tools)
        } catch (cancelled: CancellationException) {
            throw cancelled
        }
        return when (result) {
            is TurnResult.Failed -> CoachOutcome.Failed(result.problem)
            is TurnResult.Answered -> {
                val exchange = ChatExchange(CoachPrompt.question(plan), now, answer = result.text, modelId = model.id, costMicroUsd = result.costMicroUsd, toolCalls = result.toolCalls)
                val conversation = ChatConversation(newId(), now, listOf(exchange), book)
                try {
                    store.save(conversation)
                } catch (_: java.io.IOException) {
                    return CoachOutcome.Failed(ChatProblem.NOT_KEPT)
                }
                coach.latest = conversation.id
                CoachOutcome.Done(conversation, plan, headline(result.text, book))
            }
        }
    }

    companion object {
        /** The reading's first line, its figures filled from the app's numbers. */
        fun headline(text: String, book: FigureBook): String =
            ChatAnswer.parse(text, book).plainText().lineSequence().map { it.removePrefix("• ").trim() }.firstOrNull { it.isNotEmpty() }?.take(120).orEmpty()

        private fun newId(): String = ChatStorage.COACH_ID_PREFIX + ByteArray(9).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    }
}
