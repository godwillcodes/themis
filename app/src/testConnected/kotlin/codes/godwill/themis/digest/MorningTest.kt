package codes.godwill.themis.digest

import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.digest.DigestPeriod
import codes.godwill.themis.core.digest.SummaryKind
import codes.godwill.themis.digest.key.AiKeyRing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The morning summaries: when they run, what they send, and that nothing is sent twice or without the owner's switch. */
@RunWith(AndroidJUnit4::class)
class MorningTest {
    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int = 0): Long = LocalDateTime.of(y, m, d, h, min).atZone(NAIROBI).toInstant().toEpochMilli()

    private class Client(vararg replies: DigestCallResult) : DigestClient {
        private val queue = replies.toMutableList()
        val bodies = mutableListOf<String>()
        override val canSend = true
        override suspend fun send(body: String, key: ApiKey): DigestCallResult {
            bodies += body
            return if (queue.size > 1) queue.removeAt(0) else queue.first()
        }
    }

    private val ok = DigestCallResult.Reply("""{"observations":["You spent {period.money_out} in that stretch."]}""", 100, 20)

    private val dir = Files.createTempDirectory("themis-morning").toFile()
    private val keys = AiKeyRing(dir, SoftwareAead()).also { it.add("Personal", DigestTestData.KEY_A.toCharArray()) }
    private val store = InMemoryDigestStore()
    private val state = InMemoryMorningState()
    private var now = at(2026, 11, 20, 7, 30)

    /** Made-up entries around the run's own day, unless a test asks for the fixed ledger. */
    private var aroundNow = true

    private fun runner(client: DigestClient, choice: MorningChoice = MorningChoice(daily = true), vault: AiKeyRing = keys) = MorningRunner(
        keys = vault,
        client = client,
        store = store,
        preferences = InMemoryDigestPreferences(morning = choice),
        state = state,
        source = { kind -> if (aroundNow) DigestTestData.inputs(kind, now, DigestTestData.around(DigestPeriod.dateOf(now))) else DigestTestData.inputs(kind, now) },
        clock = { now },
    )

    // ---- Schedule ------------------------------------------------------------------------------

    @Test fun `generation is due at the next 07 30 Nairobi time, whatever the phone's zone`() {
        assertEquals(at(2026, 11, 20, 7, 30), MorningSchedule.nextGenerateAtMs(at(2026, 11, 20, 6, 0)))
        assertEquals(at(2026, 11, 21, 7, 30), MorningSchedule.nextGenerateAtMs(at(2026, 11, 20, 7, 30)))
        assertEquals(at(2026, 12, 1, 7, 30), MorningSchedule.nextGenerateAtMs(at(2026, 11, 30, 22, 0)))
        assertEquals(at(2027, 1, 1, 7, 30), MorningSchedule.nextGenerateAtMs(at(2026, 12, 31, 8, 0)))
        // 23:00 in London on 30 November is 02:00 on 1 December in Nairobi: the next run is that morning.
        val london = LocalDateTime.of(2026, 11, 30, 23, 0).atZone(ZoneId.of("Europe/London")).toInstant().toEpochMilli()
        assertEquals(at(2026, 12, 1, 7, 30), MorningSchedule.nextGenerateAtMs(london))
        // Delivered at 08:00, or at once when later.
        assertEquals(30 * 60_000L, MorningSchedule.deliverDelayMs(at(2026, 11, 20, 7, 30)))
        assertEquals(0L, MorningSchedule.deliverDelayMs(at(2026, 11, 20, 9, 0)))
        assertFalse(MorningSchedule.pastGiveUp(at(2026, 11, 20, 10, 59)))
        assertTrue(MorningSchedule.pastGiveUp(at(2026, 11, 20, 11, 0)))
    }

    @Test fun `the schedule is one unique daily work with a network constraint, and one unique delivery`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        val wm = WorkManager.getInstance(app)
        MorningWork.schedule(app, MorningChoice(daily = true), replace = true, nowMs = at(2026, 11, 20, 6, 0))
        MorningWork.schedule(app, MorningChoice(daily = true), replace = false, nowMs = at(2026, 11, 20, 6, 0))
        val infos = wm.getWorkInfosForUniqueWork(DigestStorage.MORNING_WORK).get()
        assertEquals(1, infos.size, "one unique work, kept across app starts")
        assertEquals(WorkInfo.State.ENQUEUED, infos.single().state)
        assertTrue(infos.single().periodicityInfo != null)
        assertEquals(androidx.work.NetworkType.CONNECTED, infos.single().constraints.requiredNetworkType)
        MorningWork.deliverAfter(app, 1_000)
        MorningWork.deliverAfter(app, 1_000)
        assertEquals(1, wm.getWorkInfosForUniqueWork(DigestStorage.MORNING_DELIVERY_WORK).get().count { !it.state.isFinished })
        // All off: both cancelled.
        MorningWork.schedule(app, MorningChoice(), replace = true)
        assertTrue(wm.getWorkInfosForUniqueWork(DigestStorage.MORNING_WORK).get().all { it.state == WorkInfo.State.CANCELLED })
    }

    // ---- Consent ---------------------------------------------------------------------------------

    @Test fun `with every switch off nothing is read and nothing is sent`() = runBlocking {
        val client = Client(ok)
        var read = 0
        val r = MorningRunner(keys, client, store, InMemoryDigestPreferences(morning = MorningChoice()), state, { read++; null }, { now })
        assertIs<MorningResult.Finished>(r.run(1))
        assertTrue(client.bodies.isEmpty())
        assertEquals(0, read)
        assertNull(r.takeNews(store))
    }

    @Test fun `the controller turns a summary on only through the owner's choice, and the sample sends nothing`() {
        val client = Client(ok)
        val chosen = mutableListOf<MorningChoice>()
        val prefs = InMemoryDigestPreferences()
        val c = DigestController(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            source = { DigestTestData.inputs(it) },
            keys = keys, client = client, store = store, preferences = prefs, clock = { DigestTestData.asOf },
            io = Dispatchers.Unconfined, onMorning = { chosen += it },
        )
        c.previewMorning(MorningChoice(daily = true, weekly = true, monthly = true))
        val sample = c.state.value.morningSample!!
        assertTrue(sample.sample != null)
        assertTrue(sample.typicalMonthMicroUsd > 0 && sample.maxMonthMicroUsd >= sample.typicalMonthMicroUsd)
        assertTrue(chosen.isEmpty(), "the sample turns nothing on")
        c.dismissMorningSample()
        assertEquals(MorningChoice(), prefs.morning)
        c.setMorning(MorningChoice(daily = true))
        assertEquals(MorningChoice(daily = true), prefs.morning)
        assertEquals(listOf(MorningChoice(daily = true)), chosen)
        assertTrue(client.bodies.isEmpty(), "nothing is sent from the page by a switch")
    }

    // ---- The run ---------------------------------------------------------------------------------

    @Test fun `a morning run sends each due summary once, keeps only the filled text, and tells the owner once`() = runBlocking {
        val client = Client(ok)
        val r = runner(client)
        val result = assertIs<MorningResult.Finished>(r.run(1))
        assertEquals(MorningStatus.SENT, result.day.entries[SummaryKind.DAY]?.status)
        assertEquals(1, client.bodies.size)
        assertTrue(client.bodies.single().contains("Here is yesterday"))
        val kept = store.load()!!
        assertTrue(kept.automatic)
        assertEquals(SummaryKind.DAY, kept.kind)
        assertEquals(DigestPeriod.dateOf(now).minusDays(1).toString(), kept.from, "yesterday, as of the run")
        // Yesterday's 120 shillings to the matatu, filled exactly; no placeholder, no raw reply.
        assertEquals("You spent KSh 120 in that stretch.", kept.observations.single())
        assertFalse(kept.observations.single().contains("{"))
        // A second run the same day sends nothing more.
        r.run(1)
        assertEquals(1, client.bodies.size)
        val (made, failed) = r.takeNews(store)!!
        assertEquals(listOf(kept.id), made.map { it.id })
        assertTrue(failed.isEmpty())
        assertNull(r.takeNews(store), "told once")
    }

    @Test fun `Monday the 1st sends the day, the week and the month as separate calls`() = runBlocking {
        now = at(2027, 3, 1, 7, 30)
        val client = Client(ok)
        val r = runner(client, MorningChoice(daily = true, weekly = true, monthly = true))
        r.run(1)
        assertEquals(3, client.bodies.size)
        assertTrue(client.bodies[0].contains("Here is yesterday"))
        assertTrue(client.bodies[1].contains("Here is last week"))
        assertTrue(client.bodies[2].contains("Here is last month"))
        assertEquals(listOf(SummaryKind.DAY, SummaryKind.WEEK, SummaryKind.MONTH), r.takeNews(store)!!.first.map { it.kind })
    }

    @Test fun `a busy server is tried again that morning, and never what was already sent`() = runBlocking {
        now = at(2027, 3, 1, 7, 30)
        val busy = DigestCallResult.Failed(DigestProblem.OVERLOADED)
        val client = Client(ok, busy, busy, ok)
        val r = runner(client, MorningChoice(daily = true, weekly = true))
        assertEquals(MorningResult.Retry, r.run(1))
        assertEquals(2, client.bodies.size)
        assertNull(r.takeNews(store), "nothing is told while a retry is pending")
        now += 10 * 60_000L
        assertEquals(MorningResult.Retry, r.run(2))
        assertEquals(3, client.bodies.size, "only the week is tried again; the day is not sent twice")
        now += 20 * 60_000L
        val done = assertIs<MorningResult.Finished>(r.run(3))
        assertEquals(4, client.bodies.size)
        assertEquals(MorningStatus.SENT, done.day.entries[SummaryKind.WEEK]?.status)
    }

    @Test fun `retries stop at the limit or at 11 00, and the owner is told once`() = runBlocking {
        val busy = DigestCallResult.Failed(DigestProblem.RATE_LIMITED)
        val client = Client(busy)
        val r = runner(client)
        assertEquals(MorningResult.Retry, r.run(1))
        val last = assertIs<MorningResult.Finished>(r.run(MorningSchedule.MAX_ATTEMPTS))
        assertEquals(MorningStatus.FAILED, last.day.entries[SummaryKind.DAY]?.status)
        assertEquals(MorningProblem.BUSY, last.day.entries[SummaryKind.DAY]?.problem)
        val (made, failed) = r.takeNews(store)!!
        assertTrue(made.isEmpty())
        assertEquals(listOf(SummaryKind.DAY to MorningProblem.BUSY), failed)

        // A run that only gets going after 11:00 makes no call at all.
        val late = Client(ok)
        now = at(2026, 11, 21, 11, 5)
        val r2 = runner(late)
        val d = assertIs<MorningResult.Finished>(r2.run(1))
        assertTrue(late.bodies.isEmpty())
        assertEquals(MorningProblem.MISSED, d.day.entries[SummaryKind.DAY]?.problem)
    }

    @Test fun `a timeout or a lost connection is never sent again, it may have been billed`() = runBlocking {
        for (p in listOf(DigestProblem.TIMED_OUT, DigestProblem.NO_CONNECTION)) {
            state.day = null
            val client = Client(DigestCallResult.Failed(p))
            val r = runner(client)
            val d = assertIs<MorningResult.Finished>(r.run(1))
            assertEquals(MorningStatus.FAILED, d.day.entries[SummaryKind.DAY]?.status, p.name)
            r.run(2)
            assertEquals(1, client.bodies.size, p.name)
        }
    }

    @Test fun `a request whose outcome was never recorded is not sent again, and the owner is told it may have been billed`() = runBlocking {
        state.day = MorningDay(LocalDate.of(2026, 11, 20), mapOf(SummaryKind.DAY to MorningEntry(MorningStatus.IN_FLIGHT)))
        val client = Client(ok)
        val r = runner(client)
        r.run(1)
        assertTrue(client.bodies.isEmpty())
        assertEquals(listOf(SummaryKind.DAY to MorningProblem.INTERRUPTED), r.takeNews(store)!!.second)
    }

    @Test fun `a clock that goes forward and back never sends a span twice`() = runBlocking {
        val client = Client(ok)
        val r = runner(client)
        r.run(1)
        now = at(2026, 11, 21, 7, 40)
        r.run(1)
        assertEquals(2, client.bodies.size)
        // Back to the 20th: the saved day is later than today, so nothing is sent.
        now = at(2026, 11, 20, 9, 0)
        r.run(1)
        assertEquals(2, client.bodies.size)
        // A state that has lost the day but kept the spans sent: yesterday's span again is not sent.
        state.day = state.day!!.copy(date = LocalDate.of(2026, 11, 19), entries = emptyMap())
        r.run(1)
        assertEquals(2, client.bodies.size)
    }

    @Test fun `each finished run pins the next one back to 07 30, however late it ran`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        val wm = WorkManager.getInstance(app)
        MorningWork.schedule(app, MorningChoice(daily = true), replace = true, nowMs = at(2026, 11, 20, 6, 0))
        val id = wm.getWorkInfosForUniqueWork(DigestStorage.MORNING_WORK).get().single().id
        MorningWork.pin(app, id, nowMs = at(2026, 11, 20, 10, 5))
        val info = wm.getWorkInfoById(id).get()!!
        assertEquals(at(2026, 11, 21, 7, 30), info.nextScheduleTimeMillis)
    }

    @Test fun `a state file that cannot be read sends nothing more that day`() = runBlocking {
        val file = File(dir, "state.json").apply { writeText("{broken") }
        val client = Client(ok)
        val r = MorningRunner(keys, client, store, InMemoryDigestPreferences(morning = MorningChoice(daily = true)), FileMorningState(file), { DigestTestData.inputs(it, now, DigestTestData.around(DigestPeriod.dateOf(now))) }, { now })
        r.run(1)
        assertTrue(client.bodies.isEmpty())
        // The next day is a fresh start.
        now = at(2026, 11, 21, 7, 30)
        r.run(1)
        assertEquals(1, client.bodies.size)
    }

    @Test fun `key, billing and spend-limit failures are not retried, they need the owner`() = runBlocking {
        for (p in listOf(DigestProblem.KEY_REJECTED, DigestProblem.BILLING, DigestProblem.SPEND_LIMIT)) {
            state.day = null
            val client = Client(DigestCallResult.Failed(p))
            val d = assertIs<MorningResult.Finished>(runner(client).run(1))
            assertEquals(MorningStatus.FAILED, d.day.entries[SummaryKind.DAY]?.status)
            assertEquals(MorningProblem.of(p), d.day.entries[SummaryKind.DAY]?.problem)
        }
        // No key at all: no call.
        state.day = null
        val empty = AiKeyRing(Files.createTempDirectory("themis-nokey").toFile(), SoftwareAead())
        val client = Client(ok)
        val d = assertIs<MorningResult.Finished>(runner(client, vault = empty).run(1))
        assertEquals(MorningProblem.NO_KEY, d.day.entries[SummaryKind.DAY]?.problem)
        assertTrue(client.bodies.isEmpty())
    }

    @Test fun `a quiet day sends nothing and tells nothing`() = runBlocking {
        aroundNow = false
        now = at(2026, 11, 2, 7, 30) // 1 November had no entry
        val client = Client(ok)
        val r = runner(client)
        val d = assertIs<MorningResult.Finished>(r.run(1))
        assertEquals(MorningStatus.NOTHING, d.day.entries[SummaryKind.DAY]?.status)
        assertTrue(client.bodies.isEmpty())
        val (made, failed) = r.takeNews(store)!!
        assertTrue(made.isEmpty() && failed.isEmpty())
    }

    @Test fun `the state file round-trips and holds no content`() {
        val file = File(dir, "morning.json")
        val s = FileMorningState(file)
        val day = MorningDay(LocalDate.of(2026, 11, 20), mapOf(SummaryKind.DAY to MorningEntry(MorningStatus.SENT, digestId = "day:1"), SummaryKind.WEEK to MorningEntry(MorningStatus.FAILED, MorningProblem.BILLING)), notified = true)
        s.save(day)
        assertEquals(day, s.load())
        assertFalse(file.readText().contains("KSh"))
    }

    // ---- Notifications ---------------------------------------------------------------------------

    @Test fun `with the app lock on the notification says only that it is ready, with it off the first observation shows`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val d = StoredDigest(listOf("You spent KSh 120 at MATATU EXAMPLE.", "Quiet otherwise."), now, "claude-haiku-5-5", "2026-11", 0, null, SummaryKind.DAY, "2031-06-17", "2031-06-17", automatic = true)
        val hidden = MorningNotifier.shown(app, d, redact = true)
        assertEquals("Your morning summary is ready", hidden.title)
        assertNull(hidden.text)
        assertTrue(hidden.lines.isEmpty())
        val open = MorningNotifier.shown(app, d, redact = false)
        assertEquals("Yesterday, in a nutshell", open.title)
        assertEquals("You spent KSh 120 at MATATU EXAMPLE.", open.text)
        assertFalse(hidden.toString().contains("KSh") || open.toString().contains("KSh"))
    }

    @Test fun `several summaries on one morning are grouped, on their own channel, and a failure is one calm note`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(NotificationManager::class.java)
        val day = StoredDigest(listOf("Fine."), now, "m", "2026-11", 0, null, SummaryKind.DAY)
        val week = StoredDigest(listOf("Fine too."), now, "m", "2026-11", 0, null, SummaryKind.WEEK)
        MorningNotifier.post(app, listOf(day, week), listOf(SummaryKind.MONTH to MorningProblem.SPEND_LIMIT), redact = false)
        val posted = shadowOf(nm).allNotifications
        assertEquals(4, posted.size, "two summaries, one failure note and the group summary")
        assertTrue(posted.all { it.channelId == DigestStorage.MORNING_CHANNEL })
        assertTrue(posted.all { it.group == "themis.morning" })
        assertEquals("Morning summaries", nm.getNotificationChannel(DigestStorage.MORNING_CHANNEL).name)
        // The lock screen sees the title alone.
        assertTrue(posted.all { it.publicVersion?.extras?.getCharSequence("android.text") == null })
    }

    @Test fun `with notifications not allowed nothing is posted`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).denyPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(NotificationManager::class.java)
        MorningNotifier.post(app, listOf(StoredDigest(listOf("Fine."), now, "m", "2026-11", 0, null, SummaryKind.DAY)), emptyList(), redact = false)
        assertTrue(shadowOf(nm).allNotifications.isEmpty())
        assertFalse(MorningNotifier.permitted(app))
    }

    // ---- History ---------------------------------------------------------------------------------

    @Test fun `the history file keeps filled text only, newest first, and moves the old single digest in`() {
        val legacy = File(dir, DigestStorage.DIGEST_FILE).apply {
            writeText("""{"v":1,"observations":["Old one."],"made_at_ms":5,"model":"claude-haiku-5-5","month":"2026-10","dropped":0}""")
        }
        val s = FileDigestStore(File(dir, FileDigestStore.FILE_NAME), legacy)
        assertEquals(listOf("Old one."), s.load()!!.observations)
        assertFalse(legacy.exists())
        val d = StoredDigest(listOf("You spent KSh 120."), 10, "claude-haiku-5-5", "2026-11", 1, 42, SummaryKind.DAY, "2031-06-17", "2031-06-17", automatic = true)
        s.save(d)
        val again = FileDigestStore(File(dir, FileDigestStore.FILE_NAME)).all()
        assertEquals(listOf(d.id, "month_so_far:5"), again.map { it.id })
        assertEquals("2031-06-17", again.first().from)
        assertTrue(again.first().automatic)
        val text = File(dir, FileDigestStore.FILE_NAME).readText()
        assertFalse(text.contains("{period") || text.contains("observations\":[\"{"), "no placeholder or raw reply")
        s.remove(d.id)
        assertEquals(1, s.all().size)
        repeat(FileDigestStore.MAX_KEPT + 5) { i -> s.save(StoredDigest(listOf("n"), 100L + i, "m", "2026-11", 0, null)) }
        assertEquals(FileDigestStore.MAX_KEPT, s.all().size)
    }
}
