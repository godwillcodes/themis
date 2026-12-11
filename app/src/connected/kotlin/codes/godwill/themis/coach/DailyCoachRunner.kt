package codes.godwill.themis.coach

import android.content.Context
import codes.godwill.themis.chat.ChatPreferences
import codes.godwill.themis.chat.ChatProblem
import codes.godwill.themis.chat.ChatStore
import codes.godwill.themis.chat.ChatStorage
import codes.godwill.themis.chat.ChatTurn
import codes.godwill.themis.chat.TurnResult
import codes.godwill.themis.chat.net.ChatClient
import codes.godwill.themis.core.chat.AnswerPart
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
import codes.godwill.themis.digest.key.ApiKeyUnavailable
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

    /**
     * The run last sent ("evening:2026-12-09"), kept from just before its request until the reply
     * says the request was not billed. A run cut off with this set (the worker stopped as the
     * network dropped, say) is not sent again: that request may have reached the model.
     */
    var attempted: String?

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
    override var attempted: String? = null,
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

    // Written with commit(): it must be on disk before the request goes, or a killed process would forget it.
    override var attempted: String?
        get() = prefs.getString("coach.attempted", null)
        set(v) { prefs.edit().putString("coach.attempted", v).commit() }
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
    /** One run. Never throws but for cancellation: a key or data that cannot be read is a [CoachOutcome.Failed]. */
    suspend fun run(kind: CoachKind): CoachOutcome {
        if (!(if (kind == CoachKind.EVENING) coach.evening else coach.morning)) return CoachOutcome.Skipped("off")
        if (!chat.consentedFull) return CoachOutcome.Skipped("no consent")
        // The coach reads everything; in totals only the owner chose to send no entries, so it stays quiet.
        if (ai.scope != DigestScope.FULL_DETAIL) return CoachOutcome.Skipped("totals only")
        val key = try {
            val keyId = keys.list().activeId ?: return CoachOutcome.Skipped("no key")
            keys.read(keyId) ?: return CoachOutcome.Skipped("no key")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: ApiKeyUnavailable) {
            return CoachOutcome.Failed(ChatProblem.KEY_UNREADABLE)
        } catch (_: Exception) {
            // ApiKeyBusy, or the key store could not be read just now: worth another go tomorrow.
            return CoachOutcome.Failed(ChatProblem.KEY_BUSY)
        }
        val now = clock()
        if (lateEvening(kind, now)) return CoachOutcome.Skipped("late")
        val data = try {
            source(now)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return CoachOutcome.Failed(ChatProblem.NO_DATA)
        } ?: return CoachOutcome.Skipped("no data")
        val plan = DailyCoach.plan(data, kind, coach.budgetMinor)
        val book = FigureBook()
        val first = CoachPrompt.message(plan, book, now)
        val tools = ChatTools(data, DigestScope.FULL_DETAIL, book)
        val model = ai.model
        // One request per reading of a day (the day it describes, not the day it runs): a run cut
        // off after its request may have been billed, and a held-up run never uses up the next one.
        val attempt = kind.id + ":" + plan.day
        if (coach.attempted == attempt) return CoachOutcome.Skipped("already sent")
        // A build before this one kept a morning under the day it ran (yesterday's reading, today's
        // date). That reading is this one: it is not sent again, and is kept under the day it read,
        // so tomorrow's morning (whose key would be today's date) still goes.
        if (kind == CoachKind.MORNING && coach.attempted == kind.id + ":" + plan.day.plusDays(1)) {
            coach.attempted = attempt
            return CoachOutcome.Skipped("already sent")
        }
        coach.attempted = attempt
        val result = try {
            ChatTurn(client, model, DigestScope.FULL_DETAIL, key, writer = null, system = CoachPrompt.SYSTEM, readOnly = true)
                .ask(arrayListOf<JsonValue>(first), tools)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return CoachOutcome.Failed(ChatProblem.BAD_RESPONSE)
        }
        return when (result) {
            is TurnResult.Failed -> {
                // Answered without billing: the worker may try this run again.
                if (CoachWork.retries(result.problem, 0)) coach.attempted = null
                CoachOutcome.Failed(result.problem)
            }
            is TurnResult.Answered -> {
                val exchange = ChatExchange(CoachPrompt.question(plan), now, answer = result.text, modelId = model.id, costMicroUsd = result.costMicroUsd, toolCalls = result.toolCalls)
                val conversation = ChatConversation(newId(), now, listOf(exchange), book)
                try {
                    store.save(conversation)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return CoachOutcome.Failed(ChatProblem.NOT_KEPT)
                }
                coach.latest = conversation.id
                CoachOutcome.Done(conversation, plan, headline(result.text, book))
            }
        }
    }

    /**
     * An evening run held up past the day it was for (no network overnight, a backoff): it would
     * review a day that has only just begun, and use up that day's own evening, while the morning
     * brief reviews the day it was for. So it is dropped. The run belongs to the latest evening
     * time at or before now (a few minutes early still counts, for a run a little early); it goes
     * only when that time is today, the day it reviews. An evening set after midnight runs at its
     * time and reviews the day it runs on, as before.
     */
    private fun lateEvening(kind: CoachKind, nowMs: Long): Boolean {
        if (kind != CoachKind.EVENING) return false
        val now = java.time.Instant.ofEpochMilli(nowMs).atZone(codes.godwill.themis.core.NAIROBI)
        val todaysEvening = now.toLocalDate().atTime(coach.eveningAt / 60, coach.eveningAt % 60).atZone(codes.godwill.themis.core.NAIROBI)
        return now.isBefore(todaysEvening.minusMinutes(EARLY_SLACK_MINUTES.toLong()))
    }

    companion object {
        private const val EARLY_SLACK_MINUTES = 10

        /**
         * The notification's headline: the reading's first line, its figures filled from the
         * app's numbers, only when every number in it is such a figure. A digit in the model's own
         * words (an amount it typed or added up, or a reference the book does not hold) means the
         * line is not used: the notification then shows its "ready" line and the target, both from
         * code. Empty when there is no usable line.
         */
        fun headline(text: String, book: FigureBook): String {
            val first = ChatAnswer.parse(text, book).blocks.firstOrNull() ?: return ""
            val typed = first.parts.any { it is AnswerPart.Words && (TYPED_NUMBER.containsMatchIn(it.text) || NUMBER_WORD.containsMatchIn(it.text)) }
            if (typed) return ""
            val line = first.parts.joinToString("") { p ->
                when (p) {
                    is AnswerPart.Words -> p.text
                    is AnswerPart.Figure -> p.figure.display
                }
            }
            return line.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }?.take(120).orEmpty()
        }

        /** Any digit in any script (², ①, ٣ included): a number the model typed. */
        private val TYPED_NUMBER = Regex("""\p{N}""")

        /**
         * An amount or a ratio in English words ("Five thousand on food", "twice your usual day").
         * "one" is left out: "no one", "the one thing" are words, and an amount of one shilling
         * is no headline.
         */
        private val NUMBER_WORD = Regex(
            """(?i)\b(?:two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|""" +
                """twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety|hundred|hundreds|thousand|thousands|million|millions|billion|""" +
                """half|double|twice|triple|thrice|dozen|dozens|quarter)\b""",
        )

        private fun newId(): String = ChatStorage.COACH_ID_PREFIX + ByteArray(9).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    }
}
