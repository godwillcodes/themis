package codes.godwill.themis.coach

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.R
import codes.godwill.themis.chat.ChatProblem
import codes.godwill.themis.chat.ChatStorage
import codes.godwill.themis.chat.ChatTestData
import codes.godwill.themis.chat.InMemoryChatPreferences
import codes.godwill.themis.chat.InMemoryChatStore
import codes.godwill.themis.chat.ScriptedClient
import codes.godwill.themis.core.chat.ChatValue
import codes.godwill.themis.core.chat.FigureBook
import codes.godwill.themis.core.coach.CoachKind
import codes.godwill.themis.core.coach.CoachPrompt
import codes.godwill.themis.digest.ApiKey
import codes.godwill.themis.digest.DigestTestData
import codes.godwill.themis.digest.InMemoryDigestPreferences
import codes.godwill.themis.digest.key.AiKeyInfo
import codes.godwill.themis.digest.key.AiKeyList
import codes.godwill.themis.digest.key.AiKeyVault
import codes.godwill.themis.digest.key.AiProvider
import codes.godwill.themis.digest.key.ApiKeyBusy
import codes.godwill.themis.digest.key.ApiKeyUnavailable
import codes.godwill.themis.digest.key.KeyEntryProblem
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The coach's notification and run: privacy on the lock screen and under the app lock, failures and retries. Synthetic data only. */
@RunWith(AndroidJUnit4::class)
class CoachNotifierTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val manager get() = app.getSystemService(NotificationManager::class.java)

    @Before
    fun setUp() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun shown(): Notification? = shadowOf(manager).activeNotifications.firstOrNull { it.notification.channelId == CoachWork.CHANNEL }?.notification
    private fun title(n: Notification) = n.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString()
    private fun text(n: Notification) = n.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString()

    // ---- The app lock turned on while a reading is on show (MUST 2) -------------------------------

    @Test
    fun `turning the app lock on takes the figures off a reading on show`() {
        CoachNotifier.post(app, CoachKind.EVENING, 150_000, "KES", "KSh 1,234 on food today", redact = false)
        assertEquals("KSh 1,234 on food today", title(assertNotNull(shown())))
        CoachNotifier.redactShown(app, redact = true)
        val n = assertNotNull(shown())
        assertEquals(app.getString(R.string.ai_coach_ready_evening), title(n))
        assertNull(text(n))
    }

    @Test
    fun `with the lock off, or nothing on show, redacting changes nothing`() {
        CoachNotifier.redactShown(app, redact = true)
        assertNull(shown(), "nothing on show: nothing is posted")
        CoachNotifier.post(app, CoachKind.MORNING, null, "KES", "A calm morning", redact = false)
        CoachNotifier.redactShown(app, redact = false)
        assertEquals("A calm morning", title(assertNotNull(shown())))
    }

    // ---- Secret on the lock screen, on a new channel (SHOULD 8) -----------------------------------

    @Test
    fun `the reading is secret on the lock screen, on a channel made secret, and the old channel is gone`() {
        manager.createNotificationChannel(NotificationChannel(ChatStorage.LEGACY_COACH_CHANNEL, "Daily coach", NotificationManager.IMPORTANCE_DEFAULT))
        CoachNotifier.post(app, CoachKind.EVENING, null, "KES", "A calm day", redact = false)
        val n = assertNotNull(shown())
        assertEquals(Notification.VISIBILITY_SECRET, n.visibility)
        val channel = assertNotNull(manager.getNotificationChannel(CoachWork.CHANNEL))
        assertEquals(Notification.VISIBILITY_SECRET, channel.lockscreenVisibility)
        assertTrue(CoachWork.CHANNEL != ChatStorage.LEGACY_COACH_CHANNEL)
        assertNull(manager.getNotificationChannel(ChatStorage.LEGACY_COACH_CHANNEL), "the old private channel is deleted")
    }

    @Test
    fun `an owner who had silenced the old channel keeps the coach silenced`() {
        manager.createNotificationChannel(NotificationChannel(ChatStorage.LEGACY_COACH_CHANNEL, "Daily coach", NotificationManager.IMPORTANCE_NONE))
        CoachNotifier.ensureChannel(app)
        assertEquals(NotificationManager.IMPORTANCE_NONE, manager.getNotificationChannel(CoachWork.CHANNEL)?.importance)
    }

    // ---- The headline carries code-computed figures only (SHOULD 17, coach half) ------------------

    private fun book(): Pair<FigureBook, String> {
        val book = FigureBook()
        val ref = book.add(ChatValue.Amount(codes.godwill.themis.core.Money(1_250_00, "KES")), emptyList(), "daily target")
        return book to ref
    }

    @Test
    fun `a headline with a number the model typed never reaches the notification`() {
        val (book, ref) = book()
        assertEquals("", DailyCoachRunner.headline("You spent 4,500 on food today.\n\nMore below.", book))
        assertEquals("", DailyCoachRunner.headline("Aim for {$ref} a day, about 3 coffees.", book), "a typed number beside a figure")
        assertEquals("", DailyCoachRunner.headline("Aim for {f99} a day.", book), "a reference the book does not hold")
        val ok = DailyCoachRunner.headline("Aim for {$ref} a day.\n\nThe rest.", book)
        assertTrue(ok.startsWith("Aim for KSh") && ok.endsWith("a day."), ok)
        assertEquals("A calm day.", DailyCoachRunner.headline("A calm day.", book))
    }

    @Test
    fun `a typed number in the reading's first line falls back to the ready line and the target from code`() = runBlocking {
        val runner = DailyCoachRunner(
            keys = codes.godwill.themis.chat.OneKeyVault(), client = ScriptedClient(ChatTestData.text("You spent 9,999 today.\n\nThe rest.")),
            store = InMemoryChatStore(), chat = InMemoryChatPreferences(true), ai = InMemoryDigestPreferences(),
            coach = InMemoryCoachPreferences(budgetMinor = 3_000_000, eveningAt = EVENING_AT_AS_OF), source = { now -> ChatTestData.data(now) }, clock = { DigestTestData.asOf },
        )
        val done = assertIs<CoachOutcome.Done>(runner.run(CoachKind.EVENING))
        val s = CoachNotifier.shown(app, done.plan, done.headline, redact = false)
        assertFalse(s.title.contains("9,999") || s.title.contains("9999"), s.title)
        assertEquals(app.getString(R.string.ai_coach_ready_evening), s.title)
    }

    @Test
    fun `the coach's system text has the model cite amounts by reference and never add them up`() {
        val coach = CoachPrompt.SYSTEM.substringAfter("THE DAILY COACH")
        assertTrue(coach.contains("{f"), "the coach section itself names the reference form")
        assertTrue(coach.contains("Cite every amount by its reference"))
        assertTrue(coach.contains("never add up"))
        assertTrue(coach.contains("no number of your own"), "the headline rule")
    }

    // ---- A run never throws (SHOULD 16) ------------------------------------------------------------

    private class ThrowingVault(private val listThrows: Exception? = null, private val readThrows: Exception? = null) : AiKeyVault {
        private val info = AiKeyInfo("abcdefabcdefabcd", "Personal", AiProvider.ANTHROPIC, "sk-ant-…0000", 0)
        override fun list(): AiKeyList = listThrows?.let { throw it } ?: AiKeyList(listOf(info), info.id)
        override fun add(name: String?, typed: CharArray, provider: AiProvider): KeyEntryProblem? = null
        override fun read(id: String): ApiKey? = readThrows?.let { throw it } ?: ApiKey(DigestTestData.KEY_A)
        override fun rename(id: String, name: String) = true
        override fun setActive(id: String) = true
        override fun remove(id: String) = Unit
    }

    private fun runner(keys: AiKeyVault, source: suspend (Long) -> codes.godwill.themis.core.chat.ChatData? = { now -> ChatTestData.data(now) }) = DailyCoachRunner(
        keys = keys, client = ScriptedClient(ChatTestData.text("A calm day.")), store = InMemoryChatStore(), chat = InMemoryChatPreferences(true),
        ai = InMemoryDigestPreferences(), coach = InMemoryCoachPreferences(eveningAt = EVENING_AT_AS_OF), source = source, clock = { DigestTestData.asOf },
    )

    @Test
    fun `a key or data that cannot be read is a failed run, not a crash`() = runBlocking {
        assertEquals(ChatProblem.KEY_BUSY, assertIs<CoachOutcome.Failed>(runner(ThrowingVault(listThrows = ApiKeyBusy())).run(CoachKind.EVENING)).problem)
        assertEquals(ChatProblem.KEY_BUSY, assertIs<CoachOutcome.Failed>(runner(ThrowingVault(readThrows = ApiKeyBusy())).run(CoachKind.EVENING)).problem)
        assertEquals(ChatProblem.KEY_UNREADABLE, assertIs<CoachOutcome.Failed>(runner(ThrowingVault(readThrows = ApiKeyUnavailable())).run(CoachKind.EVENING)).problem)
        assertEquals(ChatProblem.KEY_BUSY, assertIs<CoachOutcome.Failed>(runner(ThrowingVault(listThrows = java.io.IOException("x"))).run(CoachKind.EVENING)).problem)
        assertEquals(ChatProblem.NO_DATA, assertIs<CoachOutcome.Failed>(runner(ThrowingVault()) { throw IllegalStateException("db") }.run(CoachKind.EVENING)).problem)
    }

    // ---- Retries match the chat client's rule (NIT 25) ---------------------------------------------

    @Test
    fun `a run is retried only when the request was surely not billed`() {
        assertFalse(CoachWork.retries(ChatProblem.TIMED_OUT, 0), "a timed-out request may have reached the model")
        assertFalse(CoachWork.retries(ChatProblem.NO_CONNECTION, 0), "a lost connection may have reached the model")
        assertTrue(CoachWork.retries(ChatProblem.OVERLOADED, 0))
        assertTrue(CoachWork.retries(ChatProblem.SERVER, 0))
        assertTrue(CoachWork.retries(ChatProblem.RATE_LIMITED, 0))
        assertFalse(CoachWork.retries(ChatProblem.OVERLOADED, CoachWork.MAX_ATTEMPTS - 1), "at most the cap")
        assertFalse(CoachWork.retries(ChatProblem.KEY_BUSY, 0))
    }

    // ---- Third-eye follow-ups ----------------------------------------------------------------------

    @Test
    fun `a run cut off after its request is not sent again that day, one the API turned away is`() = runBlocking {
        val prefs = InMemoryCoachPreferences(eveningAt = EVENING_AT_AS_OF)
        var calls = 0
        val cut = codes.godwill.themis.chat.net.ChatClient { _, _ -> calls++; throw kotlinx.coroutines.CancellationException("network gone") }
        fun runner(client: codes.godwill.themis.chat.net.ChatClient) = DailyCoachRunner(
            keys = codes.godwill.themis.chat.OneKeyVault(), client = client, store = InMemoryChatStore(), chat = InMemoryChatPreferences(true),
            ai = InMemoryDigestPreferences(), coach = prefs, source = { now -> ChatTestData.data(now) }, clock = { DigestTestData.asOf },
        )
        assertTrue(runCatching { runner(cut).run(CoachKind.EVENING) }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertIs<CoachOutcome.Skipped>(runner(cut).run(CoachKind.EVENING))
        assertEquals(1, calls, "the second run sends nothing")

        val busy = ScriptedClient(codes.godwill.themis.chat.net.ChatCallResult.Failed(codes.godwill.themis.digest.DigestProblem.OVERLOADED))
        assertIs<CoachOutcome.Failed>(runner(busy).run(CoachKind.MORNING))
        assertIs<CoachOutcome.Failed>(runner(busy).run(CoachKind.MORNING))
        assertEquals(2, busy.bodies.size, "an overload was not billed: tried again")
    }

    @Test
    fun `turning the lock on takes away a reading still on show under the old id`() {
        val old = NotificationCompat.Builder(app, CoachWork.CHANNEL).setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("KSh 1,234 on food today").build()
        manager.notify(CoachNotifier.LEGACY_ID, old)
        CoachNotifier.redactShown(app, redact = true)
        assertTrue(shadowOf(manager).activeNotifications.none { it.id == CoachNotifier.LEGACY_ID })
    }

    @Test
    fun `digits from any script count as typed numbers`() {
        val (book, _) = book()
        assertEquals("", DailyCoachRunner.headline("Down to ² coffees a day.", book))
    }

    // ---- Second review ------------------------------------------------------------------------------

    @Test
    fun `an evening run held up past midnight is dropped and does not use up that day's evening`() = runBlocking {
        val prefs = InMemoryCoachPreferences()
        fun at(d: Int, h: Int, m: Int) = java.time.LocalDateTime.of(2026, 11, d, h, m).atZone(codes.godwill.themis.core.NAIROBI).toInstant().toEpochMilli()
        val client = ScriptedClient(ChatTestData.text("A calm day."))
        fun runner(now: Long) = DailyCoachRunner(
            keys = codes.godwill.themis.chat.OneKeyVault(), client = client, store = InMemoryChatStore(), chat = InMemoryChatPreferences(true),
            ai = InMemoryDigestPreferences(), coach = prefs, source = { t -> ChatTestData.data(t) }, clock = { now },
        )
        assertEquals(CoachOutcome.Skipped("late"), runner(at(21, 0, 30)).run(CoachKind.EVENING), "the 20th's evening, run at 00:30: the morning brief covers that day")
        assertTrue(client.bodies.isEmpty())
        assertIs<CoachOutcome.Done>(runner(at(21, 21, 0)).run(CoachKind.EVENING), "the 21st's evening reading")
        assertIs<CoachOutcome.Skipped>(runner(at(21, 21, 40)).run(CoachKind.EVENING), "never two readings of one day")
        assertIs<CoachOutcome.Done>(runner(at(22, 7, 30)).run(CoachKind.MORNING))
        assertEquals(2, client.bodies.size)
    }

    // ---- Third review --------------------------------------------------------------------------------

    private fun at(d: Int, h: Int, m: Int) = java.time.LocalDateTime.of(2026, 11, d, h, m).atZone(codes.godwill.themis.core.NAIROBI).toInstant().toEpochMilli()

    private fun coachRunner(prefs: InMemoryCoachPreferences, client: ScriptedClient, now: Long) = DailyCoachRunner(
        keys = codes.godwill.themis.chat.OneKeyVault(), client = client, store = InMemoryChatStore(), chat = InMemoryChatPreferences(true),
        ai = InMemoryDigestPreferences(), coach = prefs, source = { t -> ChatTestData.data(t) }, clock = { now },
    )

    @Test
    fun `an evening run held over to the next morning is dropped and leaves that night's evening`() = runBlocking<Unit> {
        val prefs = InMemoryCoachPreferences()
        val client = ScriptedClient(ChatTestData.text("A calm day."))
        assertEquals(CoachOutcome.Skipped("late"), coachRunner(prefs, client, at(21, 8, 0)).run(CoachKind.EVENING), "the 20th's evening, run at 08:00 on the 21st")
        assertTrue(client.bodies.isEmpty())
        assertIs<CoachOutcome.Done>(coachRunner(prefs, client, at(21, 21, 0)).run(CoachKind.EVENING), "the 21st's own evening")
        // An evening set just after midnight still runs at its time.
        val late = InMemoryCoachPreferences(eveningAt = 30)
        assertIs<CoachOutcome.Done>(coachRunner(late, client, at(22, 0, 35)).run(CoachKind.EVENING))
    }

    @Test
    fun `a morning reading sent before the update is not sent again the same morning, and the next one still goes`() = runBlocking<Unit> {
        // The old build kept the morning's run under the day it ran, not the day it read.
        val prefs = InMemoryCoachPreferences().apply { attempted = "morning:" + java.time.LocalDate.of(2026, 11, 21) }
        val client = ScriptedClient(ChatTestData.text("A calm day."))
        assertIs<CoachOutcome.Skipped>(coachRunner(prefs, client, at(21, 7, 40)).run(CoachKind.MORNING))
        assertTrue(client.bodies.isEmpty(), "the morning was billed twice")
        assertIs<CoachOutcome.Done>(coachRunner(prefs, client, at(22, 7, 30)).run(CoachKind.MORNING), "the next morning was lost")
    }

    @Test
    fun `amounts written in words never reach the notification`() {
        val (book, ref) = book()
        assertEquals("", DailyCoachRunner.headline("Five thousand on food today", book))
        assertEquals("", DailyCoachRunner.headline("Twice your usual day on rides", book))
        assertEquals("", DailyCoachRunner.headline("Half the budget is gone", book))
        assertEquals("", DailyCoachRunner.headline("Twenty-two matatu rides this month", book))
        assertEquals("No one beats a quiet Sunday.", DailyCoachRunner.headline("No one beats a quiet Sunday.", book), "\"one\" alone is kept")
        assertEquals("The one thing today: hold food at ", DailyCoachRunner.headline("The one thing today: hold food at {$ref}.", book).take(34))
        assertEquals("Someone often pays you on Fridays.", DailyCoachRunner.headline("Someone often pays you on Fridays.", book))
    }
}
