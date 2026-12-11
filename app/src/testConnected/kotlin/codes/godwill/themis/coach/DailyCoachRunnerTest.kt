package codes.godwill.themis.coach

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.chat.ChatPreferences
import codes.godwill.themis.chat.ChatProblem
import codes.godwill.themis.chat.ChatTestData
import codes.godwill.themis.chat.InMemoryChatPreferences
import codes.godwill.themis.chat.InMemoryChatStore
import codes.godwill.themis.chat.OneKeyVault
import codes.godwill.themis.chat.ScriptedClient
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.coach.CoachKind
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonValue
import codes.godwill.themis.digest.DigestTestData
import codes.godwill.themis.digest.InMemoryDigestPreferences
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The evening time for a run at [DigestTestData.asOf] (18:00): an evening run then is that day's own, not one held over. */
internal const val EVENING_AT_AS_OF = 18 * 60

/** The daily coach: when it sends nothing, what it sends, where the reading is kept, and its schedule. Synthetic data only. */
@RunWith(AndroidJUnit4::class)
class DailyCoachRunnerTest {
    private fun runner(
        client: ScriptedClient,
        store: InMemoryChatStore = InMemoryChatStore(),
        consented: Boolean = true,
        scope: DigestScope = DigestScope.FULL_DETAIL,
        coach: CoachPreferences = InMemoryCoachPreferences(budgetMinor = 3_000_000, eveningAt = EVENING_AT_AS_OF),
        key: Boolean = true,
        chat: ChatPreferences = InMemoryChatPreferences(consented),
    ) = DailyCoachRunner(
        keys = OneKeyVault(key), client = client, store = store, chat = chat,
        ai = InMemoryDigestPreferences(scope = scope), coach = coach,
        source = { now -> ChatTestData.data(now) }, clock = { DigestTestData.asOf },
    )

    @Test fun `nothing is sent when off, without consent, in totals only or without a key`() = runBlocking {
        val client = ScriptedClient(ChatTestData.text("x"))
        assertIs<CoachOutcome.Skipped>(runner(client, coach = InMemoryCoachPreferences(evening = false)).run(CoachKind.EVENING))
        assertIs<CoachOutcome.Skipped>(runner(client, consented = false).run(CoachKind.EVENING))
        // Agreed in totals only, then switched to full detail: that agreement never named the coach.
        assertIs<CoachOutcome.Skipped>(runner(client, chat = InMemoryChatPreferences(consented = true, consentedFull = false)).run(CoachKind.EVENING))
        assertIs<CoachOutcome.Skipped>(runner(client, scope = DigestScope.TOTALS_ONLY).run(CoachKind.MORNING))
        assertIs<CoachOutcome.Skipped>(runner(client, key = false).run(CoachKind.EVENING))
        assertTrue(client.bodies.isEmpty())
    }

    @Test fun `the reading carries the whole ledger cached, the day's numbers as references, read-only tools and the coach's voice`() = runBlocking {
        val client = ScriptedClient(ChatTestData.text("Aim for {f1} a day.\n\nToday was quiet."))
        val store = InMemoryChatStore()
        val prefs = InMemoryCoachPreferences(budgetMinor = 3_000_000, eveningAt = EVENING_AT_AS_OF)
        val done = assertIs<CoachOutcome.Done>(runner(client, store, coach = prefs).run(CoachKind.EVENING))
        val body = Json.parse(client.bodies.single(), 2_000_000) as JsonValue.Obj
        val system = (body.fields["system"] as JsonValue.Arr).items.map { (it as JsonValue.Obj).fields }
        assertTrue((system[0]["text"] as JsonValue.Str).value.contains("THE DAILY COACH"))
        assertTrue((system[0]["text"] as JsonValue.Str).value.contains("Never recommend an investment"))
        assertEquals(Json.obj("type" to Json.str("ephemeral")), system[1]["cache_control"])
        assertTrue((system[1]["text"] as JsonValue.Str).value.startsWith("THE OWNER'S LEDGER"))
        val tools = (body.fields["tools"] as JsonValue.Arr).items.map { ((it as JsonValue.Obj).fields["name"] as JsonValue.Str).value }
        assertFalse(tools.any { it.startsWith("set_") || it.startsWith("mark_") || it == "add_note" })
        val message = Json.render((body.fields["messages"] as JsonValue.Arr).items.single())
        assertTrue(message.contains("daily_target_from_next_day"))
        // Kept as a conversation in Ask Themis, its figures in the book, opened by the notification.
        val kept = store.all().single()
        assertEquals(kept.id, prefs.latest)
        assertTrue(kept.exchanges.single().question.startsWith("Evening review"))
        assertTrue(kept.book.all().isNotEmpty())
        assertFalse(done.headline.contains("{f"), "the headline's figures are filled")
    }

    @Test fun `a failed reading keeps nothing`() = runBlocking {
        val failed = codes.godwill.themis.chat.net.ChatCallResult.Failed(codes.godwill.themis.digest.DigestProblem.NO_CONNECTION)
        val store = InMemoryChatStore()
        val out = runner(ScriptedClient(failed), store).run(CoachKind.MORNING)
        assertEquals(ChatProblem.NO_CONNECTION, assertIs<CoachOutcome.Failed>(out).problem)
        assertTrue(store.all().isEmpty())
    }

    @Test fun `each run is due at its next time of day, Nairobi time`() {
        fun at(d: Int, h: Int, m: Int) = LocalDateTime.of(2026, 12, d, h, m).atZone(NAIROBI).toInstant().toEpochMilli()
        assertEquals(at(9, 21, 0), CoachSchedule.nextAtMs(at(9, 12, 0), 21 * 60))
        assertEquals(at(10, 21, 0), CoachSchedule.nextAtMs(at(9, 21, 0), 21 * 60))
        assertEquals(at(10, 7, 30), CoachSchedule.nextAtMs(at(9, 22, 0), 7 * 60 + 30))
        assertEquals(at(9, 7, 30), CoachSchedule.nextAtMs(at(9, 0, 5), 7 * 60 + 30))
    }

    @Test fun `the notification shows the headline and the target, or only that it is ready while the lock is on`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val done = assertIs<CoachOutcome.Done>(runner(ScriptedClient(ChatTestData.text("A calm day."))).run(CoachKind.EVENING))
        val open = CoachNotifier.shown(app, done.plan, done.headline, redact = false)
        assertEquals("A calm day.", open.title)
        assertTrue(open.text!!.startsWith("Aim for"))
        val locked = CoachNotifier.shown(app, done.plan, done.headline, redact = true)
        assertEquals(app.getString(codes.godwill.themis.R.string.ai_coach_ready_evening), locked.title)
        assertNull(locked.text)
    }
}
