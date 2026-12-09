package codes.godwill.themis.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import androidx.core.app.NotificationCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.categories.CategoryRule
import codes.godwill.themis.core.categories.PersonMode
import codes.godwill.themis.core.categories.RIDE_HAILING
import codes.godwill.themis.data.db.load
import codes.godwill.themis.ingest.ScanResult
import codes.godwill.themis.ingest.ScanTrigger
import codes.godwill.themis.testing.Fixtures
import codes.godwill.themis.testing.Fixtures.airtelPay
import codes.godwill.themis.testing.Fixtures.airtelSend
import codes.godwill.themis.testing.Harness
import codes.godwill.themis.testing.TestApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The firmer prompts end to end: reminders, the round-up, the group summary, the ride question and
 * the channel move. Synthetic SMS only.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class NudgeNotificationTest {

    private lateinit var h: Harness

    /** Sunday 1 February 2026, 13:10 Nairobi time. */
    private val noon = LocalDateTime.of(2026, 2, 1, 13, 10).atZone(NAIROBI).toInstant().toEpochMilli()
    private val minute = 60_000L
    private val settle = 11 * minute

    @Before
    fun setUp() {
        Harness.grantSms()
        Harness.grantNotifications()
        h = Harness(notify = true)
        h.clock.now = noon
        h.provider.add("AirtelMoney", Fixtures.airtelFailed(90), noon - 2 * 60 * minute)
        scan()
    }

    @After
    fun tearDown() = h.close()

    private fun scan() = runBlocking { h.ingestor.scan(ScanTrigger.MANUAL) }.also { assertEquals(ScanResult.Kind.OK, it.kind) }

    private fun sms(body: String) = h.provider.add("AirtelMoney", body, h.clock.now - minute)

    private fun at(ms: Long): PromptPassResult {
        h.clock.now = ms
        return runBlocking { h.graph.prompts!!.check() }
    }

    private fun later(ms: Long) = at(h.clock.now + ms)

    private val manager get() = h.context.getSystemService(NotificationManager::class.java)

    private fun all(): List<Notification> = shadowOf(manager).allNotifications

    /** The prompts on show: one per payment, never the summary or the round-up. */
    private fun prompts(): List<Notification> =
        shadowOf(manager).activeNotifications.filter { it.id != AndroidPromptPoster.ROUND_UP_ID && it.id != AndroidPromptPoster.SUMMARY_ID }.map { it.notification }

    private fun shown(id: Int): Notification? = shadowOf(manager).activeNotifications.firstOrNull { it.id == id }?.notification

    private fun title(n: Notification) = n.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString()?.replace(' ', ' ')
    private fun text(n: Notification) = n.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString()

    private fun newShopPrompt(n: Int = 11, name: String = "EXAMPLE SHOP"): PromptPassResult {
        h.clock.now += minute
        sms(airtelPay(n, name, 450, 2000))
        scan()
        return later(settle)
    }

    @Test
    fun `prompts go to a new high-importance channel, grouped, and the old channel is deleted`() {
        manager.createNotificationChannel(NotificationChannel(AndroidPromptPoster.LEGACY_CHANNEL_PROMPTS, "old", NotificationManager.IMPORTANCE_LOW))
        assertEquals(1, newShopPrompt().posted)
        val channel = assertNotNull(manager.getNotificationChannel(AndroidPromptPoster.CHANNEL_PROMPTS))
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
        assertEquals(Notification.VISIBILITY_SECRET, channel.lockscreenVisibility)
        assertNull(manager.getNotificationChannel(AndroidPromptPoster.LEGACY_CHANNEL_PROMPTS), "the old channel, with the owner's old settings, is gone")
        val n = prompts().single()
        assertEquals(AndroidPromptPoster.CHANNEL_PROMPTS, n.channelId)
        assertEquals(AndroidPromptPoster.GROUP_PROMPTS, n.group)
        assertEquals(Notification.VISIBILITY_SECRET, n.visibility)
        assertTrue(n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0, "a new prompt alerts once")
    }

    @Test
    fun `firm reminds at 30 minutes and 3 hours on the same notification, then stops`() {
        newShopPrompt()
        val id = shadowOf(manager).activeNotifications.single().id
        val posted = h.clock.now
        assertEquals(0, at(posted + 29 * minute).reminded)
        val first = at(posted + 30 * minute)
        assertEquals(1, first.reminded)
        val n = prompts().single()
        assertEquals(id, shadowOf(manager).activeNotifications.single { it.notification === n }.id, "a reminder is the same notification")
        assertEquals("Still without a label. What was this one for?", text(n))
        assertEquals(0, n.flags and Notification.FLAG_ONLY_ALERT_ONCE, "a reminder alerts again")
        assertEquals(0, at(posted + 31 * minute).reminded)
        assertEquals(1, at(posted + 3 * 60 * minute).reminded)
        assertEquals(0, at(posted + 6 * 60 * minute).reminded, "firm stops after two")
        assertEquals(1, prompts().size, "never two notifications for one payment")
    }

    @Test
    fun `the next check is the next reminder`() {
        newShopPrompt()
        val posted = h.clock.now
        assertEquals(posted + 30 * minute, h.scheduler.requests.last())
    }

    @Test
    fun `gentle prompts arrive silently and never remind, relentless reminds a third time`() {
        h.notificationSettings.setNudgeLevel(NudgeLevel.GENTLE)
        newShopPrompt()
        val n = prompts().single()
        assertEquals(Notification.GROUP_ALERT_SUMMARY, n.groupAlertBehavior, "gentle is silent: a child of a group that alerts only through its summary, which never does")
        val posted = h.clock.now
        assertEquals(0, at(posted + 30 * minute).reminded)
        h.notificationSettings.setNudgeLevel(NudgeLevel.RELENTLESS)
        assertEquals(1, at(posted + 3 * 60 * minute).reminded)
        assertEquals(1, at(posted + 6 * 60 * minute).reminded)
    }

    /** The owner swipes the prompt [n] away. */
    private fun swipe(n: Notification) {
        val id = shadowOf(manager).activeNotifications
            .single { it.id != AndroidPromptPoster.ROUND_UP_ID && it.id != AndroidPromptPoster.SUMMARY_ID && tokenOf(it.notification) == tokenOf(n) }.id
        manager.cancel(id)
    }

    private fun tokenOf(n: Notification) = shadowOf(n.contentIntent).savedIntent.getStringExtra(AndroidPromptPoster.EXTRA_LABEL_TOKEN)!!

    @Test
    fun `answering takes the prompt, the summary and the round-up away, and forgets its reminders`() {
        newShopPrompt(11, "EXAMPLE SHOP")
        newShopPrompt(12, "EXAMPLE TRADERS")
        assertEquals(2, prompts().size)
        assertNotNull(shown(AndroidPromptPoster.SUMMARY_ID), "two prompts are grouped under a summary")
        val traders = prompts().single { title(it)!!.contains("Traders") }
        val tradersToken = tokenOf(traders)
        swipe(traders)
        val evening = LocalDateTime.of(2026, 2, 1, 19, 0).atZone(NAIROBI).toInstant().toEpochMilli()
        val pass = at(evening)
        assertTrue(pass.roundUp, "one payment has no prompt in view: the round-up counts both")
        val roundUp = assertNotNull(shown(AndroidPromptPoster.ROUND_UP_ID))
        assertEquals("2 payments still need a label", title(roundUp))
        assertEquals(2, roundUp.number)

        assertTrue(runBlocking { PromptActionReceiver.answer(h.repository, tokenOf(prompts().single()), "shopping.online") })
        assertTrue(prompts().isEmpty(), "the answered prompt is gone")
        assertNull(shown(AndroidPromptPoster.SUMMARY_ID), "no prompt, no summary")
        assertEquals("1 payment still needs a label", title(shown(AndroidPromptPoster.ROUND_UP_ID)!!), "the round-up counts what is left, silently")

        assertTrue(runBlocking { PromptActionReceiver.answer(h.repository, tradersToken, "shopping.online") })
        assertTrue(shadowOf(manager).activeNotifications.isEmpty(), "nothing left: no prompt, no summary, no round-up")
    }

    @Test
    fun `with every waiting payment's prompt in view there is no round-up, on firm at seven or on relentless`() {
        newShopPrompt()
        val evening = LocalDateTime.of(2026, 2, 1, 19, 0).atZone(NAIROBI).toInstant().toEpochMilli()
        assertFalse(at(evening).roundUp)
        assertNull(shown(AndroidPromptPoster.ROUND_UP_ID), "the prompt itself is the reminder: never a second notification for one payment")
        h.notificationSettings.setNudgeLevel(NudgeLevel.RELENTLESS)
        later(minute)
        assertNull(shown(AndroidPromptPoster.ROUND_UP_ID))
        assertEquals(1, shadowOf(manager).activeNotifications.size)
    }

    @Test
    fun `the evening round-up comes once a day and never in quiet hours`() {
        newShopPrompt()
        swipe(prompts().single())
        val evening = LocalDateTime.of(2026, 2, 1, 19, 5).atZone(NAIROBI).toInstant().toEpochMilli()
        assertTrue(at(evening).roundUp)
        assertFalse(at(evening + 30 * minute).roundUp, "once a day")
        assertFalse(shown(AndroidPromptPoster.ROUND_UP_ID)!!.flags and Notification.FLAG_ONGOING_EVENT != 0, "firm's round-up can be swiped away")
        val night = LocalDateTime.of(2026, 2, 2, 23, 0).atZone(NAIROBI).toInstant().toEpochMilli()
        assertFalse(at(night).roundUp, "quiet hours")
        val nextEvening = LocalDateTime.of(2026, 2, 2, 19, 0).atZone(NAIROBI).toInstant().toEpochMilli()
        assertFalse(at(nextEvening - minute).roundUp)
        assertTrue(at(nextEvening).roundUp)
    }

    @Test
    fun `quiet hours that cover seven move the round-up to before they begin`() {
        h.notificationSettings.setQuietHours(QuietHours(true, 18 * 60, 8 * 60))
        newShopPrompt()
        val before = LocalDateTime.of(2026, 2, 1, 17, 30).atZone(NAIROBI).toInstant().toEpochMilli()
        at(before - 2 * minute) // the 3-hour reminder brings the prompt back; then it is swiped away
        swipe(prompts().single())
        assertFalse(at(before - minute).roundUp)
        assertTrue(at(before).roundUp)
    }

    @Test
    fun `relentless keeps a standing round-up until everything is labelled`() {
        h.notificationSettings.setNudgeLevel(NudgeLevel.RELENTLESS)
        newShopPrompt()
        swipe(prompts().single())
        later(minute)
        val r = assertNotNull(shown(AndroidPromptPoster.ROUND_UP_ID))
        assertTrue(r.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals("1 payment still needs a label", title(r))
    }

    @Test
    fun `answering one of two prompts drops the summary even before the system reports the cancel`() {
        newShopPrompt(11, "EXAMPLE SHOP")
        newShopPrompt(12, "EXAMPLE TRADERS")
        h.lagging.lag = true
        h.lagging.summaryCalls.clear()
        assertTrue(runBlocking { PromptActionReceiver.answer(h.repository, tokenOf(prompts().first()), "shopping.online") })
        assertEquals(false, h.lagging.summaryCalls.last(), "one prompt left: no summary")
        // And a repost (the app lock turned on) never brings the answered prompt back.
        runBlocking { h.graph.prompts!!.repost() }
        h.lagging.flush()
        assertEquals(1, prompts().size)
    }

    @Test
    fun `an owner who had switched the old questions off keeps them off`() {
        manager.createNotificationChannel(NotificationChannel(AndroidPromptPoster.LEGACY_CHANNEL_PROMPTS, "old", NotificationManager.IMPORTANCE_NONE))
        AndroidPromptPoster.ensureChannels(h.context)
        assertEquals(NotificationManager.IMPORTANCE_NONE, manager.getNotificationChannel(AndroidPromptPoster.CHANNEL_PROMPTS)!!.importance)
        assertNull(manager.getNotificationChannel(AndroidPromptPoster.LEGACY_CHANNEL_PROMPTS))
    }

    @Test
    fun `No on the notification stops the app's own page asking about a ride`() {
        h.clock.now += minute
        sms(airtelSend(2, 500, 1500))
        scan()
        later(settle)
        val n = prompts().single()
        val id = shadowOf(manager).activeNotifications.single().id
        val no = shadowOf(n.actions[1].actionIntent).savedIntent
        runBlocking { h.graph.prompts!!.notRide(no.getStringExtra(PromptActionReceiver.EXTRA_TOKEN)!!, id) }
        val key = runBlocking { h.database.ledger().load() }.entries.single().key
        assertEquals(setOf(key.value), h.notificationSettings.notRideKeys())
        val ledger = runBlocking { h.graph.categories.currentLedger() }
        val asked = codes.godwill.themis.ui.model.LedgerUiMapper.details(ledger, listOf(key), { null })
        assertTrue(asked.getValue(key.value).askRide, "before: the page would ask")
        val after = codes.godwill.themis.ui.model.LedgerUiMapper.details(ledger, listOf(key), { null }, notRide = { it.value in h.notificationSettings.notRideKeys() })
        assertFalse(after.getValue(key.value).askRide)
    }

    @Test
    fun `quiet hours hold reminders, and one that fell in them is not sent in the morning`() {
        val evening = LocalDateTime.of(2026, 2, 1, 21, 40).atZone(NAIROBI).toInstant().toEpochMilli()
        h.clock.now = evening
        sms(airtelPay(11, "EXAMPLE SHOP", 450, 2000))
        scan()
        at(evening + settle)
        assertEquals(1, prompts().size)
        val night = at(evening + settle + 30 * minute)
        assertEquals(0, night.reminded)
        val seven = LocalDateTime.of(2026, 2, 2, 7, 0).atZone(NAIROBI).toInstant().toEpochMilli()
        assertEquals(seven, night.nextCheckAtMs)
        assertEquals(0, at(seven).reminded, "stale reminders are skipped, not sent at seven")
    }

    @Test
    fun `money to someone new asks about a ride, and Yes labels it ride-hailing and asks each time after`() {
        h.clock.now += minute
        sms(airtelSend(2, 500, 1500))
        scan()
        assertEquals(1, later(settle).posted)
        val n = prompts().single()
        assertEquals("KSh 500 to Jane Example", title(n))
        assertEquals("Was this a ride? Uber, Bolt and the like.", text(n))
        assertEquals(listOf("Yes, a ride", "No"), n.actions.map { it.title.toString() })

        val yes = shadowOf(n.actions[0].actionIntent).savedIntent
        assertEquals(RIDE_HAILING.value, yes.getStringExtra(PromptActionReceiver.EXTRA_CATEGORY))
        assertTrue(runBlocking { PromptActionReceiver.answer(h.repository, yes.getStringExtra(PromptActionReceiver.EXTRA_TOKEN)!!, RIDE_HAILING.value) })
        val first = runBlocking { h.database.ledger().load() }.entries.single()
        val result = runBlocking { h.repository.categoryFor(first.key).first() }
        assertEquals(RIDE_HAILING, result.category)
        assertEquals(CategoryRule.OWNER_ENTRY, result.rule)
        assertEquals(PersonMode.ASK_EACH_TIME, runBlocking { h.repository.personModeFor(first.key).first() })
        assertTrue(prompts().isEmpty())

        // The same driver again: not new, so the usual question, with ride offered first. Suggested, never silent.
        sms("TEST0000003. Ksh 300 sent to JANE EXAMPLE 0700000002 on 01/02/26 at 1:15 PM. Fee: Ksh 0 Bal: Ksh 1200.")
        scan()
        assertEquals(1, later(settle).posted)
        val again = prompts().single()
        assertEquals("What was this one for?", text(again))
        assertEquals("Ride-hailing", again.actions.first().title.toString())
    }

    @Test
    fun `No to the ride question turns the same notification into the usual question`() {
        h.clock.now += minute
        sms(airtelSend(2, 500, 1500))
        scan()
        later(settle)
        val n = prompts().single()
        val id = shadowOf(manager).activeNotifications.single().id
        val no = shadowOf(n.actions[1].actionIntent).savedIntent
        assertEquals(PromptActionReceiver.ACTION_NOT_RIDE, no.action)
        runBlocking { h.graph.prompts!!.notRide(no.getStringExtra(PromptActionReceiver.EXTRA_TOKEN)!!, id) }
        val usual = prompts().single()
        assertEquals(id, shadowOf(manager).activeNotifications.single().id)
        assertEquals("What was this one for?", text(usual))
        assertEquals("Something else", usual.actions.last().title.toString())
        // A reminder keeps the usual question.
        assertEquals(1, later(30 * minute).reminded)
        assertEquals("Still without a label. What was this one for?", text(prompts().single()))
    }

    @Test
    fun `a forged No with another prompt's id does nothing to it`() {
        h.clock.now += minute
        sms(airtelSend(2, 500, 1500))
        scan()
        later(settle)
        val id = shadowOf(manager).activeNotifications.single().id
        runBlocking { h.graph.prompts!!.notRide("0".repeat(32), id) }
        assertTrue(prompts().isEmpty(), "a token that stands for nothing takes its notification away")
    }

    @Test
    fun `with the app lock on a reminder still shows no amount, no name and no buttons`() {
        val locked = AndroidPromptPoster(h.context) { true }
        val n = locked.build(PromptNotification(3, "a".repeat(32), "JANE EXAMPLE", codes.godwill.themis.core.Money(50_000), emptyList(), ride = true, alert = PromptAlert.AGAIN, reminder = true))
        assertEquals("Got a sec? A payment wants a label.", title(n))
        assertNull(text(n))
        assertTrue(n.actions.isNullOrEmpty())
    }
}
