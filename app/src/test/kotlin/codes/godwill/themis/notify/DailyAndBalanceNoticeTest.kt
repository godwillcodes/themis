package codes.godwill.themis.notify

import android.app.Notification
import android.app.NotificationManager
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.daily.DailyUpdate
import codes.godwill.themis.ingest.ScanResult
import codes.godwill.themis.ingest.ScanTrigger
import codes.godwill.themis.lock.IncomingLink
import codes.godwill.themis.lock.IntentLinks
import codes.godwill.themis.lock.SavedLinks
import codes.godwill.themis.testing.Fixtures
import codes.godwill.themis.testing.Harness
import codes.godwill.themis.testing.TestApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import androidx.lifecycle.viewModelScope
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The daily spending update and the balance check, as notifications. Synthetic data only. */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class DailyAndBalanceNoticeTest {

    private lateinit var h: Harness
    private val app get() = ApplicationProvider.getApplicationContext<TestApp>()
    private val evening = LocalDateTime.of(2026, 2, 1, 20, 30).atZone(NAIROBI).toInstant().toEpochMilli()
    private val minute = 60_000L
    private val day = 24 * 60 * minute

    @Before
    fun setUp() {
        Harness.grantSms()
        Harness.grantNotifications()
        h = Harness(notify = true)
        h.clock.now = evening
        app.testGraph = h.graph
        WorkManagerTestInitHelper.initializeTestWorkManager(h.context)
    }

    @After
    fun tearDown() = h.close()

    private val manager get() = h.context.getSystemService(NotificationManager::class.java)
    private fun shown(id: Int): Notification? = shadowOf(manager).activeNotifications.firstOrNull { it.id == id }?.notification
    private fun title(n: Notification) = n.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString()?.replace(' ', ' ')
    private fun text(n: Notification) = n.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString()?.replace(' ', ' ')

    private fun scan() = runBlocking { h.ingestor.scan(ScanTrigger.MANUAL) }.also { assertEquals(ScanResult.Kind.OK, it.kind) }

    private fun update(spent: Long, usual: Long?, biggest: Long?, name: String?, month: Long, lastMonth: Long?) = DailyUpdate(
        LocalDate.of(2026, 2, 1), Money(spent), usual?.let(::Money),
        biggest?.let { DailyUpdate.Biggest(TransactionKey.ofMessage(MessageKey("x")), Money(it), name) }, Money(month), lastMonth?.let(::Money),
    )

    @Test
    fun `the daily update says the day first, then the usual day, the biggest item and the month`() {
        val w = DailyUpdateNotice.words(h.context.resources, update(2_340_00, 2_000_00, 1_250_00, "UBER", 48_000_00, 60_000_00))
        assertEquals("KSh 2,340 spent today", w.title.replace(' ', ' '))
        assertEquals(
            listOf("KSh 340 more than your usual day.", "Biggest: KSh 1,250 to Uber.", "Month so far: KSh 48,000, KSh 12,000 less than this time last month."),
            w.lines.map { it.replace(' ', ' ') },
        )
        val same = DailyUpdateNotice.words(h.context.resources, update(2_050_00, 2_000_00, 2_050_00, null, 10_000_00, 10_100_00))
        assertEquals(listOf("About your usual day (KSh 2,000).", "Biggest: KSh 2,050.", "Month so far: KSh 10,000, about where last month was."), same.lines.map { it.replace(' ', ' ') })
        val none = DailyUpdateNotice.words(h.context.resources, update(0, 1_000_00, null, null, 5_000_00, null))
        assertEquals("Nothing spent today", none.title)
        assertEquals(listOf("Your wallet had the day off.", "Month so far: KSh 5,000."), none.lines.map { it.replace(' ', ' ') })
    }

    @Test
    fun `the daily update runs from the stored ledger, opens today, hides on the lock screen and schedules tomorrow`() {
        h.provider.add("AirtelMoney", Fixtures.airtelPay(11, "EXAMPLE SHOP", 450, 2000), evening - 60 * minute)
        scan()
        assertTrue(runBlocking { DailyUpdateNotice.run(h.context, evening) })
        val n = assertNotNull(shown(DailyUpdateNotice.NOTIFICATION_ID))
        assertEquals("KSh 450 spent today", title(n))
        assertTrue(text(n)!!.contains("Biggest: KSh 450 to Example Shop."))
        assertEquals(AndroidPromptPoster.CHANNEL_DAILY, n.channelId)
        assertEquals(Notification.VISIBILITY_SECRET, n.visibility)
        assertEquals("Your day in money is in.", title(n.publicVersion))
        assertTrue(n.flags and Notification.FLAG_LOCAL_ONLY != 0)
        // The day it reported, so a tap after midnight on the 1st still opens the month it describes.
        assertEquals(IncomingLink.Day(LocalDate.of(2026, 2, 1).toEpochDay()), IntentLinks.from(shadowOf(n.contentIntent).savedIntent, today = LocalDate.of(2026, 2, 2)))
        val next = WorkManager.getInstance(h.context).getWorkInfosForUniqueWork(DailyUpdateNotice.WORK_NAME).get()
        assertTrue(next.any { !it.state.isFinished }, "tomorrow's is scheduled")
    }

    @Test
    fun `the daily update is on by default at half past eight, and off means nothing posts`() {
        assertTrue(h.notificationSettings.dailyUpdateEnabled())
        assertEquals(20 * 60 + 30, h.notificationSettings.dailyUpdateMinute())
        h.repository.notifications!!.setDailyUpdate(false, 21 * 60)
        assertEquals(listOf(false to 21 * 60), h.dailySwitches)
        h.provider.add("AirtelMoney", Fixtures.airtelPay(11, "EXAMPLE SHOP", 450, 2000), evening - 60 * minute)
        scan()
        assertFalse(runBlocking { DailyUpdateNotice.run(h.context, evening) })
        assertNull(shown(DailyUpdateNotice.NOTIFICATION_ID))
    }

    @Test
    fun `with the app lock on the daily update is its public line alone`() {
        DailyUpdateNotice.post(h.context, DailyUpdateNotice.Words("KSh 450 spent today", listOf("Biggest: KSh 450 to Example Shop.")), redact = true)
        val n = assertNotNull(shown(DailyUpdateNotice.NOTIFICATION_ID))
        assertEquals("Your day in money is in.", title(n))
        assertNull(text(n))
    }

    @Test
    fun `the next daily run is the chosen time, strictly after now`() {
        val at = LocalDateTime.of(2026, 2, 1, 20, 30).atZone(NAIROBI).toInstant().toEpochMilli()
        assertEquals(at, DailyUpdateNotice.nextRunAtMs(at - minute, 20 * 60 + 30))
        assertEquals(at + day, DailyUpdateNotice.nextRunAtMs(at, 20 * 60 + 30))
    }

    // ---- The balance check ------------------------------------------------------------------------

    @Test
    fun `a daily gate and quiet hours decide what is asked`() {
        val q = BalanceQuestion(Provider.ABSA, Money(12_400_00))
        val quiet = QuietHours()
        assertEquals(listOf(q), BalanceCheckNotice.toAsk(listOf(q), { null }, evening, quiet))
        assertEquals(emptyList(), BalanceCheckNotice.toAsk(listOf(q), { evening - 6 * 60 * minute }, evening, quiet), "asked earlier today")
        assertEquals(emptyList(), BalanceCheckNotice.toAsk(listOf(q), { evening - day }, evening, quiet), "asked yesterday, not answered: at most weekly")
        assertEquals(emptyList(), BalanceCheckNotice.toAsk(listOf(q), { evening - 6 * day }, evening, quiet), "six days ago")
        assertEquals(listOf(q), BalanceCheckNotice.toAsk(listOf(q), { evening - 7 * day }, evening, quiet), "a week ago, not answered: asked again")
        val night = LocalDateTime.of(2026, 2, 1, 23, 0).atZone(NAIROBI).toInstant().toEpochMilli()
        assertEquals(emptyList(), BalanceCheckNotice.toAsk(listOf(q), { null }, night, quiet))
    }

    @Test
    fun `the notification asks exactly what the home card asks, with the same rules`() {
        val anchorTime = evening - 10 * day
        val absa = codes.godwill.themis.core.balances.BalanceAnchor(Provider.ABSA, Money(20_000_00), anchorTime)
        h.provider.add(
            "AbsaBank",
            "Dear Customer a Debit has been made for KES1,250.00 in Account ending XX0000 EXAMPLE SHOP Nairobi KE. please call 0700000001 for any enquiries",
            evening - 60 * minute,
        )
        scan()
        val after = runBlocking { h.graph.categories.currentLedger() }
        val source = BalanceCheckSource.DEFAULT
        assertEquals(listOf(BalanceQuestion(Provider.ABSA, Money(18_750_00))), source.due(after, listOf(absa), emptyList(), evening))
        // Exactly the engine's list, the one the card shows the first of.
        val overview = codes.godwill.themis.core.balances.Balances.overview(after, java.time.YearMonth.of(2026, 2), evening, listOf(absa))
        assertEquals(
            codes.godwill.themis.core.balances.BalanceCheck.dueAll(after, overview, listOf(absa), emptyList(), evening).map { BalanceQuestion(it.account, it.amount) },
            source.due(after, listOf(absa), emptyList(), evening),
        )
        assertTrue(source.due(after, listOf(absa.copy(atMs = evening - 2 * day)), emptyList(), evening).isEmpty(), "confirmed two days ago")
        val answeredToday = codes.godwill.themis.core.balances.BalanceCheckRecord(Provider.ABSA, lastAnsweredAtMs = evening - 60 * minute)
        assertTrue(source.due(after, listOf(absa), listOf(answeredToday), evening).isEmpty(), "answered in the app today")
        val snoozed = codes.godwill.themis.core.balances.BalanceCheckRecord(Provider.ABSA, snoozedUntilMs = evening + 2 * day)
        assertTrue(source.due(after, listOf(absa), listOf(snoozed), evening).isEmpty(), "Ask me later holds")
        assertEquals(1, source.due(after, listOf(absa), listOf(snoozed), evening + 3 * day).size, "and lets go")
    }

    @Test
    fun `an answer on the home card stops the notification, and Right on the notification stops the card`() {
        runBlocking { h.repository.setBalanceAnchor(Provider.ABSA, Money(20_000_00)) }
        h.provider.add(
            "AbsaBank",
            "Dear Customer a Debit has been made for KES1,250.00 in Account ending XX0000 EXAMPLE SHOP Nairobi KE. please call 0700000001 for any enquiries",
            evening + day,
        )
        scan()
        val lunchtime = LocalDateTime.of(2026, 2, 9, 13, 0).atZone(NAIROBI).toInstant().toEpochMilli()
        // "Ask me later" on the card: the notification has nothing to ask for three days.
        h.clock.now = lunchtime
        runBlocking { h.repository.answerBalanceCheck(Provider.ABSA, later = true) }
        assertEquals(0, runBlocking { BalanceCheckNotice.run(h.context, lunchtime + 60 * minute) })
        assertEquals(0, runBlocking { BalanceCheckNotice.run(h.context, lunchtime + 2 * day) })
        assertEquals(1, runBlocking { BalanceCheckNotice.run(h.context, lunchtime + 3 * day + 60 * minute) })

        // Right on the notification: a confirmed balance and an answered check, so the card has no question.
        val later = lunchtime + 3 * day + 60 * minute
        h.clock.now = later
        assertTrue(runBlocking { BalanceCheckNotice.right(h.context, Provider.ABSA, Money(18_750_00), later) })
        val anchors = runBlocking { h.repository.balanceAnchors().first() }
        assertTrue(anchors.last().confirmed)
        val records = runBlocking { h.repository.balanceChecks().first() }
        assertEquals(later, records.single { it.account == Provider.ABSA }.lastAnsweredAtMs)
        val ledger = runBlocking { h.graph.categories.currentLedger() }
        val overview = codes.godwill.themis.core.balances.Balances.overview(ledger, java.time.YearMonth.of(2026, 2), later, anchors)
        assertTrue(codes.godwill.themis.core.balances.BalanceCheck.dueAll(ledger, overview, anchors, records, later).isEmpty())
    }

    @Test
    fun `the balance check asks with Right and Not quite, Right stores the figure, and a moved figure is asked again`() {
        runBlocking { h.repository.setBalanceAnchor(Provider.ABSA, Money(20_000_00)) }
        h.clock.now = evening
        h.provider.add(
            "AbsaBank",
            "Dear Customer a Debit has been made for KES1,250.00 in Account ending XX0000 EXAMPLE SHOP Nairobi KE. please call 0700000001 for any enquiries",
            evening + day,
        )
        scan()
        // A week and more after the owner's figure: due.
        val lunchtime = LocalDateTime.of(2026, 2, 9, 13, 0).atZone(NAIROBI).toInstant().toEpochMilli()
        assertEquals(1, runBlocking { BalanceCheckNotice.run(h.context, lunchtime) })
        val id = BalanceCheckNotice.notificationId(Provider.ABSA)
        val n = assertNotNull(shown(id))
        assertEquals("Is your Absa balance about KSh 18,750?", title(n))
        assertEquals(listOf("Right", "Not quite"), n.actions.map { it.title.toString() })
        assertEquals(Notification.VISIBILITY_SECRET, n.visibility)
        assertEquals(IncomingLink.Balance("ABSA"), IntentLinks.from(shadowOf(n.actions[1].actionIntent).savedIntent))
        assertEquals(0, runBlocking { BalanceCheckNotice.run(h.context, lunchtime + 60 * minute) }, "once a day at most")

        // A figure that no longer matches is not stored: the question comes again with today's figure.
        h.clock.now = lunchtime
        assertFalse(runBlocking { BalanceCheckNotice.right(h.context, Provider.ABSA, Money(19_000_00), lunchtime) })
        assertEquals("Is your Absa balance about KSh 18,750?", title(shown(id)!!))
        val before = runBlocking { h.repository.balanceAnchors().first() }.size

        val right = shadowOf(n.actions[0].actionIntent).savedIntent
        assertEquals(PromptActionReceiver.ACTION_BALANCE_RIGHT, right.action)
        assertTrue(runBlocking { BalanceCheckNotice.right(h.context, Provider.ABSA, Money(right.getLongExtra(PromptActionReceiver.EXTRA_AMOUNT_MINOR, 0), "KES"), lunchtime) })
        val anchors = runBlocking { h.repository.balanceAnchors().first() }
        assertEquals(before + 1, anchors.size)
        assertEquals(Money(18_750_00), anchors.last().amount)
        assertTrue(anchors.last().confirmed, "stored as confirmed, the card's Right path")
        assertNull(shown(id), "answered")
    }

    @Test
    fun `answering the home card takes the same question off the notification shade`() {
        runBlocking { h.repository.setBalanceAnchor(Provider.ABSA, Money(20_000_00)) }
        h.provider.add(
            "AbsaBank",
            "Dear Customer a Debit has been made for KES1,250.00 in Account ending XX0000 EXAMPLE SHOP Nairobi KE. please call 0700000001 for any enquiries",
            evening + day,
        )
        scan()
        h.clock.now = LocalDateTime.of(2026, 2, 9, 13, 0).atZone(NAIROBI).toInstant().toEpochMilli()
        val model = codes.godwill.themis.ui.state.ThemisViewModel(h.repository, h.ingestor.allowedSenders, h.clock)
        model.setPermission(codes.godwill.themis.ui.model.PermissionState.GRANTED)
        val job = model.viewModelScope.launch { model.state.collect {} }
        try {
            val check = awaitState(model) { it.balanceCheck }
            model.actions(onAllowSms = {}, onOpenSettings = {}).onBalanceCheck(check, codes.godwill.themis.ui.model.BalanceCheckAnswer.NOT_QUITE)
            awaitState(model) { s -> s.takeIf { h.balanceCancels.contains(Provider.ABSA) } }
            assertEquals(0, runBlocking { BalanceCheckNotice.run(h.context, h.clock.now + 60 * minute) }, "answered today: not asked again")
        } finally {
            job.cancel()
            model.viewModelScope.cancel()
        }
    }

    private fun <T : Any> awaitState(model: codes.godwill.themis.ui.state.ThemisViewModel, found: (codes.godwill.themis.ui.ThemisAppState) -> T?): T {
        val deadline = System.currentTimeMillis() + 15_000
        while (true) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            found(model.state.value)?.let { return it }
            check(System.currentTimeMillis() < deadline) { "Timed out" }
            Thread.sleep(5)
        }
    }

    @Test
    fun `with the app lock on the balance check names no figure and offers no Right`() {
        BalanceCheckNotice.post(h.context, BalanceQuestion(Provider.ABSA, Money(18_750_00)), redact = true)
        val n = assertNotNull(shown(BalanceCheckNotice.notificationId(Provider.ABSA)))
        assertEquals("Quick balance check?", title(n))
        assertTrue(n.actions.isNullOrEmpty())
    }

    @Test
    fun `a run long after its time posts nothing, and one just after midnight reports the evening's day`() {
        val due = LocalDateTime.of(2026, 2, 1, 20, 30).atZone(NAIROBI).toInstant().toEpochMilli()
        val m = 20 * 60 + 30
        assertEquals(due, DailyUpdateNotice.reportAtMs(due, m))
        assertEquals(due + 2 * 60 * minute, DailyUpdateNotice.reportAtMs(due + 2 * 60 * minute, m))
        val morning = LocalDateTime.of(2026, 2, 2, 8, 0).atZone(NAIROBI).toInstant().toEpochMilli()
        assertNull(DailyUpdateNotice.reportAtMs(morning, m), "the phone was off all evening: no update about the new day")
        // Due at 23:30, run at 00:20: it reports the 1st up to its last moment, not the 2nd.
        val late = LocalDateTime.of(2026, 2, 2, 0, 20).atZone(NAIROBI).toInstant().toEpochMilli()
        val endOfFirst = LocalDateTime.of(2026, 2, 2, 0, 0).atZone(NAIROBI).toInstant().toEpochMilli() - 1
        assertEquals(endOfFirst, DailyUpdateNotice.reportAtMs(late, 23 * 60 + 30))
        assertEquals(due - 5 * minute, DailyUpdateNotice.reportAtMs(due - 5 * minute, m), "a few minutes early is still this evening's, up to now")
    }

    @Test
    fun `a daily run the morning after posts nothing about the new day`() {
        h.provider.add("AirtelMoney", Fixtures.airtelPay(11, "EXAMPLE SHOP", 450, 2000), evening - 60 * minute)
        scan()
        val morning = LocalDateTime.of(2026, 2, 2, 8, 1).atZone(NAIROBI).toInstant().toEpochMilli()
        assertFalse(runBlocking { DailyUpdateNotice.run(h.context, morning) })
        assertNull(shown(DailyUpdateNotice.NOTIFICATION_ID))
    }

    @Test
    fun `a day with spending only in another currency is not called empty`() {
        val u = update(0, 1_000_00, null, null, 5_000_00, null).copy(otherCurrencyToday = true)
        val w = DailyUpdateNotice.words(h.context.resources, u)
        assertEquals("No shilling spending today", w.title)
        assertFalse(w.lines.any { it.contains("day off") })
        assertTrue(w.lines.last().contains("other currencies"))
    }

    @Test
    fun `turning the app lock on strips the daily update and the balance question on show`() {
        DailyUpdateNotice.post(h.context, DailyUpdateNotice.Words("KSh 450 spent today", listOf("Biggest: KSh 450 to Example Shop.")), redact = false)
        BalanceCheckNotice.post(h.context, BalanceQuestion(Provider.ABSA, Money(18_750_00)), redact = false)
        DailyUpdateNotice.redactShown(h.context, redact = true)
        BalanceCheckNotice.redactShown(h.context, redact = true)
        val daily = shown(DailyUpdateNotice.NOTIFICATION_ID)!!
        assertEquals("Your day in money is in.", title(daily))
        assertNull(text(daily))
        val balance = shown(BalanceCheckNotice.notificationId(Provider.ABSA))!!
        assertEquals("Quick balance check?", title(balance))
        assertTrue(balance.actions.isNullOrEmpty(), "no Right while the app is locked")
        // Nothing on show: nothing posted.
        manager.cancelAll()
        DailyUpdateNotice.redactShown(h.context, redact = true)
        BalanceCheckNotice.redactShown(h.context, redact = true)
        assertTrue(shadowOf(manager).activeNotifications.isEmpty())
    }

    @Test
    fun `giving a balance in the app takes its question away, and only balance accounts open from a link`() {
        h.repository.notifications!!.balanceGiven(Provider.ABSA)
        assertEquals(listOf(Provider.ABSA), h.balanceCancels)
        BalanceCheckNotice.post(h.context, BalanceQuestion(Provider.ABSA, Money(18_750_00)), redact = false)
        BalanceCheckNotice.cancel(h.context, Provider.ABSA)
        assertNull(shown(BalanceCheckNotice.notificationId(Provider.ABSA)))
        val forged = android.content.Intent(h.context, codes.godwill.themis.MainActivity::class.java)
            .setAction(AndroidPromptPoster.ACTION_BALANCE).putExtra(AndroidPromptPoster.EXTRA_ACCOUNT, "PESALINK")
        assertNull(IntentLinks.from(forged))
        assertEquals(IncomingLink.Balance("AIRTEL_MONEY"), IntentLinks.from(forged.putExtra(AndroidPromptPoster.EXTRA_ACCOUNT, "AIRTEL_MONEY")))
    }

    @Test
    fun `the new links survive the lock's saved state`() {
        for (link in listOf(IncomingLink.Unlabelled, IncomingLink.Today, IncomingLink.Balance("ABSA"), IncomingLink.Day(LocalDate.of(2026, 2, 1).toEpochDay()))) {
            val b = android.os.Bundle()
            SavedLinks.save(link, b)
            assertEquals(link, SavedLinks.restore(b))
        }
    }

    // ---- Wave 3 review fixes -----------------------------------------------------------------------

    @Test
    fun `a run a few minutes early schedules tomorrow's update, not this evening's again`() {
        val due = LocalDateTime.of(2026, 2, 1, 20, 30).atZone(NAIROBI).toInstant().toEpochMilli()
        val m = 20 * 60 + 30
        assertEquals(due + day, DailyUpdateNotice.nextAfterRunAtMs(due - 5 * minute, m), "run five minutes early: the next is tomorrow")
        assertEquals(due + day, DailyUpdateNotice.nextAfterRunAtMs(due + 2 * minute, m))
        val late = LocalDateTime.of(2026, 2, 2, 0, 20).atZone(NAIROBI).toInstant().toEpochMilli()
        assertEquals(due + day, DailyUpdateNotice.nextAfterRunAtMs(late, m), "a run after midnight: this evening's")
    }

    @Test
    fun `a daily run that fails still schedules the next one`() {
        runCatching { runBlocking { DailyUpdateNotice.run(h.context, evening, ledger = { throw IllegalStateException("database gone") }) } }
        val next = WorkManager.getInstance(h.context).getWorkInfosForUniqueWork(DailyUpdateNotice.WORK_NAME).get()
        assertTrue(next.any { !it.state.isFinished }, "tomorrow's is scheduled even though this run failed")
    }

    @Test
    fun `a balance look that fails does not throw`() {
        val broken = object : BalanceCheckSource by BalanceCheckSource.DEFAULT {
            override fun due(ledger: codes.godwill.themis.core.engine.Ledger, anchors: List<codes.godwill.themis.core.balances.BalanceAnchor>, records: List<codes.godwill.themis.core.balances.BalanceCheckRecord>, nowMs: Long): List<BalanceQuestion> =
                throw IllegalStateException("engine gone")
        }
        assertEquals(0, runBlocking { BalanceCheckNotice.run(h.context, evening, source = broken) })
    }

    @Test
    fun `a usual day of nothing is never called KSh 0`() {
        val none = DailyUpdateNotice.words(h.context.resources, update(0, 0, null, null, 5_000_00, null))
        assertEquals(listOf("Your wallet had the day off.", "Month so far: KSh 5,000."), none.lines.map { it.replace('\u00A0', ' ') })
        val some = DailyUpdateNotice.words(h.context.resources, update(450_00, 0, 450_00, null, 5_000_00, null))
        assertEquals("Your usual day costs nothing.", some.lines.first())
        assertFalse(some.lines.any { it.replace('\u00A0', ' ').contains("KSh 0") })
    }

    @Test
    fun `an update about yesterday says yesterday`() {
        val u = update(2_340_00, 2_000_00, 1_250_00, "UBER", 48_000_00, null)
        val next = LocalDate.of(2026, 2, 2)
        assertEquals("KSh 2,340 spent yesterday", DailyUpdateNotice.words(h.context.resources, u, today = next).title.replace('\u00A0', ' '))
        assertEquals("Nothing spent yesterday", DailyUpdateNotice.words(h.context.resources, update(0, null, null, null, 0, null), today = next).title)
        assertEquals(
            "No shilling spending yesterday",
            DailyUpdateNotice.words(h.context.resources, update(0, null, null, null, 0, null).copy(otherCurrencyToday = true), today = next).title,
        )
        assertEquals("KSh 2,340 spent today", DailyUpdateNotice.words(h.context.resources, u).title.replace('\u00A0', ' '))
    }

    @Test
    fun `a run just after midnight reports yesterday as yesterday, and its tap opens that day`() {
        h.notificationSettings.setDailyUpdateMinute(23 * 60 + 30)
        h.provider.add("AirtelMoney", Fixtures.airtelPay(11, "EXAMPLE SHOP", 450, 2000), evening - 60 * minute)
        scan()
        val late = LocalDateTime.of(2026, 2, 2, 0, 20).atZone(NAIROBI).toInstant().toEpochMilli()
        assertTrue(runBlocking { DailyUpdateNotice.run(h.context, late) })
        val n = assertNotNull(shown(DailyUpdateNotice.NOTIFICATION_ID))
        assertEquals("KSh 450 spent yesterday", title(n))
        val day = IncomingLink.Day(LocalDate.of(2026, 2, 1).toEpochDay())
        assertEquals(day, IntentLinks.from(shadowOf(n.contentIntent).savedIntent, today = LocalDate.of(2026, 2, 2)))
        // Turning the app lock on keeps the day on the tap.
        DailyUpdateNotice.redactShown(h.context, redact = true)
        val redacted = assertNotNull(shown(DailyUpdateNotice.NOTIFICATION_ID))
        assertEquals("Your day in money is in.", title(redacted))
        assertEquals(day, IntentLinks.from(shadowOf(redacted.contentIntent).savedIntent, today = LocalDate.of(2026, 2, 2)))
        assertEquals(day.epochDay, redacted.extras.getLong(DailyUpdateNotice.EXTRA_DAY, -1), "kept for the next repost")
    }

    @Test
    fun `quiet hours that cover eleven move the balance look to their end`() {
        assertEquals(11 * 60, BalanceCheckNotice.lookMinute(QuietHours()))
        assertEquals(12 * 60, BalanceCheckNotice.lookMinute(QuietHours(enabled = true, startMinute = 22 * 60, endMinute = 12 * 60)))
        assertEquals(11 * 60, BalanceCheckNotice.lookMinute(QuietHours(enabled = false, startMinute = 22 * 60, endMinute = 12 * 60)))
    }

    @Test
    fun `changing quiet hours runs the prompt check again and moves the balance look`() {
        h.scheduler.requests.clear()
        h.repository.notifications!!.setQuietHours(QuietHours(enabled = true, startMinute = 22 * 60, endMinute = 12 * 60))
        assertEquals(listOf(h.clock.now), h.scheduler.requests, "a check now, under the new hours")
        assertEquals(listOf(true), h.balanceSwitches, "the balance look rescheduled")
    }

    @Test
    fun `only a recent day opens from a link, anything else opens today`() {
        val today = LocalDate.of(2026, 2, 2)
        fun link(day: Long) = IntentLinks.from(android.content.Intent(AndroidPromptPoster.ACTION_TODAY).putExtra(DailyUpdateNotice.EXTRA_DAY, day), today)
        assertEquals(IncomingLink.Day(today.minusDays(1).toEpochDay()), link(today.minusDays(1).toEpochDay()))
        assertEquals(IncomingLink.Today, link(0))
        assertEquals(IncomingLink.Today, link(today.plusDays(400).toEpochDay()))
        assertEquals(IncomingLink.Today, IntentLinks.from(android.content.Intent(AndroidPromptPoster.ACTION_TODAY), today))
    }

    @Test
    fun `a look scheduled at eleven before quiet hours could move it is replaced at start`() {
        assertTrue(BalanceCheckNotice.restarts(replace = false, stored = null, minute = 12 * 60), "an upgrade with quiet hours over eleven")
        assertFalse(BalanceCheckNotice.restarts(replace = false, stored = null, minute = 11 * 60))
        assertFalse(BalanceCheckNotice.restarts(replace = false, stored = 12 * 60, minute = 12 * 60))
        assertTrue(BalanceCheckNotice.restarts(replace = false, stored = 12 * 60, minute = 11 * 60))
        assertTrue(BalanceCheckNotice.restarts(replace = true, stored = 11 * 60, minute = 11 * 60))
    }
}
