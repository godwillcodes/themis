package codes.godwill.themis.ingest

import android.content.Intent
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import codes.godwill.themis.core.parsers.Parsers
import codes.godwill.themis.data.AppGraph
import codes.godwill.themis.testing.Fixtures
import codes.godwill.themis.testing.Harness
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.testing.dump
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class ReceiverPathTest {

    private val app: TestApp = ApplicationProvider.getApplicationContext()
    private lateinit var h: Harness
    private val t0 = Fixtures.at(2026, 2, 1, 13, 0)

    @Before
    fun setUp() {
        Harness.grantSms()
        WorkManagerTestInitHelper.initializeTestWorkManager(app, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        h = Harness()
        app.testGraph = h.graph
    }

    @After
    fun tearDown() = h.close()

    private fun smsBroadcast() = Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION)
        // A PDU that says something else entirely: the receiver must never read it.
        .putExtra("pdus", arrayOf<Any>(byteArrayOf(0, 1, 2, 3)))
        .putExtra("format", "3gpp")

    private fun pending() = WorkManager.getInstance(app).getWorkInfosForUniqueWork(ScanScheduler.WORK_AFTER_SMS).get()

    private fun runToEnd(id: UUID) {
        WorkManagerTestInitHelper.getTestDriver(app)!!.setInitialDelayMet(id)
        awaitFinished(id)
    }

    /**
     * Waits for work already running to finish. A scan runs on its own thread: a test that ends
     * while one is opening the database closes the database under it, and Room can deadlock there.
     */
    private fun awaitFinished(id: UUID) {
        val deadline = System.currentTimeMillis() + 20_000
        // A work replaced by newer unique work is deleted, so no info means it is over.
        while (WorkManager.getInstance(app).getWorkInfoById(id).get()?.state?.isFinished == false) {
            check(System.currentTimeMillis() < deadline) { "The scan did not finish." }
            Thread.sleep(20)
        }
    }

    @Test
    fun `the receiver schedules the same scan a few seconds later and the result equals a direct scan`() {
        h.provider.add("AirtelMoney", Fixtures.airtelSend(1, 100, 900), t0, t0 - 5_000)
        // A long message, already joined by the phone, as the inbox holds it.
        h.provider.add("AbsaBank", Fixtures.absaCard(merchant = "EXAMPLE SHOP WITH A VERY LONG NAME THAT SPANS TWO PARTS Nairobi KE"), t0 + 60_000)
        h.provider.add("absabank", Fixtures.UNKNOWN_ABSA, t0 + 120_000)

        SmsReceivedReceiver().onReceive(app, smsBroadcast())
        val work = pending().single()
        assertEquals(WorkInfo.State.ENQUEUED, work.state)
        assertEquals(ScanScheduler.AFTER_SMS_DELAY_SECONDS * 1000, work.initialDelayMillis)
        assertTrue(h.provider.queries.isEmpty(), "nothing is read when the broadcast arrives")
        runToEnd(work.id)
        assertEquals(WorkInfo.State.SUCCEEDED, WorkManager.getInstance(app).getWorkInfoById(work.id).get()!!.state)

        val direct = Harness(provider = h.provider, secrets = h.graph.secrets, clock = h.clock)
        try {
            assertEquals(ScanResult.Kind.OK, runBlocking { direct.ingestor.scan(ScanTrigger.SMS_RECEIVED) }.kind)
            val viaReceiver = h.database.dump()
            assertEquals(3, viaReceiver.getValue("messages").size)
            assertEquals(viaReceiver, direct.database.dump(), "same keys, same events, same ledger, same status")
        } finally {
            direct.close()
        }
    }

    private fun stored() = h.database.dump().getValue("messages").size

    @Test
    fun `a message the SMS app stores after the first scan is read by the follow-up check`() {
        SmsReceivedReceiver().onReceive(app, smsBroadcast())
        runToEnd(pending().single().id)
        assertEquals(0, stored(), "not in the inbox yet at the first scan")

        val followUp = WorkManager.getInstance(app).getWorkInfosForUniqueWork(ScanScheduler.WORK_SMS_FOLLOW_UP).get().single()
        assertEquals(WorkInfo.State.ENQUEUED, followUp.state)
        assertEquals(ScanScheduler.FOLLOW_UP_DELAY_SECONDS * 1000, followUp.initialDelayMillis)
        h.provider.add("AirtelMoney", Fixtures.airtelSend(1, 100, 900), t0, t0) // written late by the SMS app
        runToEnd(followUp.id)
        assertEquals(WorkInfo.State.SUCCEEDED, WorkManager.getInstance(app).getWorkInfoById(followUp.id).get()!!.state)
        assertEquals(1, stored())
        // The follow-up schedules nothing further.
        assertTrue(WorkManager.getInstance(app).getWorkInfosForUniqueWork(ScanScheduler.WORK_SMS_FOLLOW_UP).get().all { it.state.isFinished })
    }

    @Test
    fun `an SMS that arrives while the scan for an earlier one is running is still read`() {
        h.provider.add("AirtelMoney", Fixtures.airtelSend(1, 100, 900), t0, t0)
        val telephony = TelephonyInbox(app)
        var arrived = false
        val inbox = object : Inbox by telephony {
            override fun readAllowed(senders: Set<String>): InboxRead {
                val read = telephony.readAllowed(senders)
                if (!arrived) {
                    // A second SMS lands just after this scan read the inbox.
                    arrived = true
                    h.provider.add("AirtelMoney", Fixtures.airtelSend(2, 200, 700, time = "2:00 PM"), t0 + 3_600_000, t0 + 3_600_000)
                    SmsReceivedReceiver().onReceive(app, smsBroadcast())
                }
                return read
            }
        }
        app.testGraph = AppGraph(h.database, inbox, h.graph.secrets, h.identityStore, Parsers.all(), h.clock)

        SmsReceivedReceiver().onReceive(app, smsBroadcast())
        runToEnd(pending().single().id)
        val waiting = pending().filter { it.state == WorkInfo.State.ENQUEUED }
        assertEquals(1, waiting.size, "the second SMS has a scan of its own waiting")
        runToEnd(waiting.single().id)
        assertEquals(2, stored())
    }

    @Test
    fun `a scan that failed for a reason that can pass is retried, a few times`() {
        fun run(attempt: Int): ListenableWorker.Result {
            h.provider.failOnQuery = { IllegalStateException("provider down") }
            val worker = TestListenableWorkerBuilder<ScanWorker>(app)
                .setInputData(workDataOf(ScanScheduler.KEY_TRIGGER to ScanTrigger.DAILY.name))
                .setRunAttemptCount(attempt)
                .build()
            return runBlocking { worker.doWork() }
        }
        assertEquals(ListenableWorker.Result.retry(), run(0))
        assertEquals(ListenableWorker.Result.retry(), run(2))
        assertEquals(ListenableWorker.Result.success(), run(3), "gives up until the next trigger")
        assertEquals(ScanResult.Kind.PROVIDER_ERROR, runBlocking { h.repository.scanStatus().first() }.lastResult)
    }

    @Test
    fun `a burst of messages leaves one scan waiting`() {
        repeat(3) { SmsReceivedReceiver().onReceive(app, smsBroadcast()) }
        val infos = pending()
        assertEquals(1, infos.count { !it.state.isFinished })
    }

    @Test
    fun `other broadcasts are ignored`() {
        SmsReceivedReceiver().onReceive(app, Intent("android.intent.action.SOMETHING_ELSE"))
        assertTrue(pending().isEmpty())
    }

    @Test
    fun `the daily scan and the app-open scan are unique work`() {
        ScanScheduler.daily(app)
        ScanScheduler.daily(app)
        assertEquals(1, WorkManager.getInstance(app).getWorkInfosForUniqueWork(ScanScheduler.WORK_DAILY).get().size)
        ScanScheduler.now(app, ScanTrigger.APP_OPEN)
        val now = WorkManager.getInstance(app).getWorkInfosForUniqueWork(ScanScheduler.WORK_NOW).get()
        assertEquals(1, now.size)
        // The app-open scan has no delay, so it is already running: it finishes before the database closes.
        awaitFinished(now.single().id)
        assertEquals(WorkInfo.State.SUCCEEDED, WorkManager.getInstance(app).getWorkInfoById(now.single().id).get()!!.state)
    }
}
