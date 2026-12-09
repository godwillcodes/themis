package codes.godwill.themis.notify

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.categories.CategoryRule
import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.data.db.load
import codes.godwill.themis.ingest.ScanResult
import codes.godwill.themis.ingest.ScanTrigger
import codes.godwill.themis.testing.Fixtures
import codes.godwill.themis.testing.Fixtures.airtelPay
import codes.godwill.themis.testing.Fixtures.airtelSend
import codes.godwill.themis.testing.Fixtures.airtelTillGeneric
import codes.godwill.themis.testing.Fixtures.airtelTillNamed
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
 * The "what was this for?" notification, end to end: synthetic SMS in the fake inbox, a scan,
 * the prompt pass after the rebuild, and the notifications Robolectric records.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class PromptNotificationTest {

    private lateinit var h: Harness

    /** Sunday 1 February 2026, 13:10 in Nairobi: outside quiet hours, minutes after the fixtures' payments (13:00 and 13:05). */
    private val morning = LocalDateTime.of(2026, 2, 1, 13, 10).atZone(NAIROBI).toInstant().toEpochMilli()
    private val minute = 60_000L
    private val settle = 11 * minute

    @Before
    fun setUp() {
        Harness.grantSms()
        Harness.grantNotifications()
        h = Harness(notify = true)
        h.clock.now = morning
        // The first scan stores a message (a failed attempt, which is no entry) and so sets the
        // prompt baseline: what comes after is new.
        h.provider.add("AirtelMoney", Fixtures.airtelFailed(90), morning - 2 * 60 * minute)
        scan()
        assertEquals(morning, runBlocking { h.graph.categories.recordedBaseline() })
    }

    @After
    fun tearDown() = h.close()

    private fun scan() = runBlocking { h.ingestor.scan(ScanTrigger.MANUAL) }.also { assertEquals(ScanResult.Kind.OK, it.kind) }

    private fun sms(sender: String, body: String) {
        h.provider.add(sender, body, h.clock.now - minute)
    }

    /**
     * Payments to two well-known brands, so Groceries and Eating out are on offer: a prompt's
     * buttons offer only categories the data gives a reason for. Both are categorised by the
     * starter map, so neither is asked about.
     */
    private fun brandsInData() {
        sms("AirtelMoney", airtelPay(71, "NAIVAS", 100, 5000))
        sms("AirtelMoney", airtelPay(72, "JAVA HOUSE", 100, 4900))
    }

    /** Lets the settle wait pass and runs the pass a scheduled re-check would run. */
    private fun later(ms: Long = settle): PromptPassResult {
        h.clock.now += ms
        return runBlocking { h.graph.prompts!!.check() }
    }

    /** The prompts on show: one per payment, never the group summary or the round-up, which count them. */
    private fun notifications(): List<Notification> =
        shadowOf(h.context.getSystemService(NotificationManager::class.java)).activeNotifications
            .filter { it.id != AndroidPromptPoster.ROUND_UP_ID && it.id != AndroidPromptPoster.SUMMARY_ID }
            .map { it.notification }

    private fun title(n: Notification) = n.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString()
    private fun text(n: Notification) = n.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString()

    /** The title with ordinary spaces: "KSh 450 to Example Shop". */
    private fun fact(n: Notification) = title(n)?.replace('\u00A0', ' ')

    /** Who the prompt names, from its title ("KSh 450 to Example Shop" gives "Example Shop"). */
    private fun payee(n: Notification) = fact(n)?.substringAfter(" to ")?.substringAfter(" from ")

    private fun keyFor(name: String): TransactionKey =
        runBlocking { h.database.ledger().load() }.entries.first { it.counterpartyName == name }.key

    @Test
    fun `one prompt per new merchant, and none for a second payment to it`() {
        h.clock.now += minute
        sms("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000))
        sms("AirtelMoney", airtelPay(12, "EXAMPLE SHOP", 300, 1700))
        sms("AirtelMoney", airtelPay(13, "EXAMPLE TRADERS", 200, 1500))
        scan()
        assertTrue(notifications().isEmpty(), "nothing before a second message has had time to arrive")
        val pass = later()
        assertEquals(2, pass.posted)
        assertEquals(setOf("Example Shop", "Example Traders"), notifications().map(::payee).toSet())

        sms("AirtelMoney", airtelPay(14, "EXAMPLE SHOP", 100, 1400))
        scan()
        assertEquals(0, later().posted)
        assertEquals(2, notifications().size)
    }

    @Test
    fun `transfers never prompt`() {
        h.clock.now += minute
        val t = codes.godwill.themis.testing.Fixtures.at(2026, 2, 1, 13, 0)
        h.provider.add(
            "AbsaBank",
            "Dear Customer a Debit has been made for KES3,000.00 on your Account XX0000 VIA Digital/Branch Banking please call 0700000001 for any enquiries",
            t,
        )
        h.provider.add("AirtelMoney", "TEST0000045. You have received Ksh 3,000 from JOHN EXAMPLE on 01/02/26 1:03 PM. Bal: Ksh 3,000.", t + 180_000, t + 180_000)
        scan()
        val ledger = runBlocking { h.database.ledger().load() }
        assertTrue(ledger.entries.all { it.treatment == Treatment.PROBABLE_TRANSFER })
        assertEquals(0, later().posted)
        assertTrue(notifications().isEmpty())
    }

    @Test
    fun `a two-message till payment gives one prompt, after the merge, naming the merchant`() {
        h.clock.now += minute
        sms("AirtelMoney", airtelTillGeneric(31, 450, 2000))
        scan()
        assertEquals(0, later().posted, "the unnamed half waits for its named half")
        sms("AirtelMoney", airtelTillNamed(31, "EXAMPLE SHOP", 450, 2000))
        // The rebuild after this scan runs the pass: the first half settled long ago, so it asks now.
        scan()
        assertEquals(1, runBlocking { h.database.ledger().load() }.entries.size, "the two messages are one entry")
        assertEquals("Example Shop", payee(notifications().single()))
        assertEquals(0, later(60 * minute).posted)
    }

    @Test
    fun `on the lock screen the prompt shows nothing, unlocked it says who and how much`() {
        h.clock.now += minute
        brandsInData()
        sms("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000))
        scan()
        later()
        val n = notifications().single()
        assertEquals("Example Shop", payee(n))
        assertEquals("KSh 450 to Example Shop", fact(n))
        assertEquals("What was this one for?", text(n))
        // Locked: nothing at all, and never on a watch.
        assertEquals(Notification.VISIBILITY_SECRET, n.visibility)
        assertTrue(n.flags and Notification.FLAG_LOCAL_ONLY != 0, "local only")
        val public = assertNotNull(n.publicVersion)
        assertEquals("Got a sec? A payment wants a label.", title(public))
        assertNull(text(public))
        assertTrue(public.actions.isNullOrEmpty())
        val shown = public.extras.keySet().mapNotNull { public.extras.get(it)?.toString() }
        assertTrue(shown.none { it.contains("EXAMPLE", ignoreCase = true) || it.contains("450") })
        // Android shows three buttons at most: two suggestions and "Something else".
        assertEquals(3, n.actions.size)
        assertEquals("Something else", n.actions.last().title.toString())
        val channel = h.context.getSystemService(NotificationManager::class.java).getNotificationChannel(AndroidPromptPoster.CHANNEL_PROMPTS)
        assertEquals("What was this for?", channel.name.toString())
        assertEquals(Notification.VISIBILITY_SECRET, channel.lockscreenVisibility)
    }

    @Test
    fun `quiet hours hold prompts and post them after`() {
        val night = LocalDateTime.of(2026, 2, 1, 23, 0).atZone(NAIROBI).toInstant().toEpochMilli()
        h.clock.now = night
        sms("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000))
        scan()
        val held = later()
        assertEquals(0, held.posted)
        assertEquals(1, held.held)
        assertTrue(notifications().isEmpty())
        val seven = LocalDateTime.of(2026, 2, 2, 7, 0).atZone(NAIROBI).toInstant().toEpochMilli()
        assertEquals(seven, held.nextCheckAtMs)
        assertEquals(seven, h.scheduler.requests.last())
        assertTrue(runBlocking { h.database.memory().allPrompts() }.isEmpty(), "a held prompt is not recorded as asked")

        h.clock.now = seven
        assertEquals(1, runBlocking { h.graph.prompts!!.check() }.posted)
        assertEquals("Example Shop", payee(notifications().single()))
    }

    @Test
    fun `the settle wait is scheduled as the next check`() {
        h.clock.now += minute
        sms("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000))
        scan()
        val firstSeen = h.clock.now
        assertEquals(firstSeen + 10 * minute, h.scheduler.requests.last())
    }

    @Test
    fun `a category button records the answer, and the next rebuild asks nothing for that merchant`() {
        h.clock.now += minute
        brandsInData()
        sms("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000))
        scan()
        later()
        val n = notifications().single()
        val button = n.actions.first()
        val intent = shadowOf(button.actionIntent).savedIntent
        assertEquals(ComponentName(h.context, PromptActionReceiver::class.java), intent.component)
        val receiver = h.context.packageManager.getReceiverInfo(ComponentName(h.context, PromptActionReceiver::class.java), 0)
        assertFalse(receiver.exported, "the receiver is reachable from the app only")

        val token = intent.getStringExtra(PromptActionReceiver.EXTRA_TOKEN)!!
        val category = intent.getStringExtra(PromptActionReceiver.EXTRA_CATEGORY)!!
        assertEquals(CategoryTree.byId(CategoryTree.of(category))!!.name, button.title.toString())
        assertTrue(runBlocking { PromptActionReceiver.answer(h.repository, token, category) })

        val key = keyFor("EXAMPLE SHOP")
        val result = runBlocking { h.repository.categoryFor(key).first() }
        assertEquals(CategoryTree.of(category), result.category)
        assertEquals(CategoryRule.OWNER_MERCHANT, result.rule)
        assertTrue(notifications().isEmpty(), "answering takes the notification away")

        sms("AirtelMoney", airtelPay(12, "EXAMPLE SHOP", 300, 1700))
        scan()
        assertEquals(0, later().posted)
        val both = runBlocking { h.database.ledger().load() }.entries.filter { it.counterpartyName == "EXAMPLE SHOP" }.map { it.key }
        assertEquals(2, both.size)
        both.forEach { assertEquals(CategoryTree.of(category), runBlocking { h.repository.categoryFor(it).first() }.category) }
    }

    @Test
    fun `the deep link carries an opaque token that resolves to the entry and is not its key`() {
        h.clock.now += minute
        sms("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000))
        scan()
        later()
        val n = notifications().single()
        val open: Intent = shadowOf(n.contentIntent).savedIntent
        assertEquals(AndroidPromptPoster.ACTION_LABEL, open.action)
        val token = open.getStringExtra(AndroidPromptPoster.EXTRA_LABEL_TOKEN)!!
        val key = keyFor("EXAMPLE SHOP")
        assertEquals(key, runBlocking { h.repository.resolveLabelToken(token) })
        assertTrue(token != key.value && !token.contains("TEST0000011") && !token.contains(":"))
        // Nothing the notification carries names the entry's key.
        val carried = (n.actions.map { shadowOf(it.actionIntent).savedIntent } + open).flatMap { i ->
            i.extras!!.keySet().map { i.extras!!.get(it).toString() } + listOfNotNull(i.dataString)
        }
        assertTrue(carried.none { it.contains(key.value) || it.contains("TEST0000011") })
        // "Something else" opens the same picker.
        assertEquals(token, shadowOf(n.actions.last().actionIntent).savedIntent.getStringExtra(AndroidPromptPoster.EXTRA_LABEL_TOKEN))
        assertNull(runBlocking { h.repository.resolveLabelToken("0".repeat(32)) })
        assertNull(runBlocking { h.repository.resolveLabelToken(key.value) })
    }

    @Test
    fun `without the permission prompts go to the unlabelled list and nothing is posted`() {
        Harness.denyNotifications()
        h.clock.now += minute
        sms("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000))
        scan()
        val pass = later()
        assertEquals(0, pass.posted)
        assertEquals(1, pass.collected)
        assertTrue(notifications().isEmpty())
        val key = keyFor("EXAMPLE SHOP")
        assertEquals(listOf(key), runBlocking { h.repository.unlabelled().first() })
        assertFalse(h.repository.notifications!!.canPost())

        runBlocking { h.repository.answerCategory(key, CategoryTree.of("food.groceries"), null, "weekly shop") }
        assertTrue(runBlocking { h.repository.unlabelled().first() }.isEmpty())
        assertEquals("weekly shop", runBlocking { h.repository.entry(key).first() }!!.edits.note)
    }

    @Test
    fun `history from the first scan is left to the first-run pass`() {
        h.close()
        h = Harness(notify = true)
        // Three hours after the payments: older than the hour of slack before the first scan.
        h.clock.now = morning + 3 * 60 * minute
        sms("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000))
        sms("AirtelMoney", airtelSend(2, 500, 1500))
        scan()
        assertEquals(0, later().posted)
        assertTrue(notifications().isEmpty())
        assertEquals(2, runBlocking { h.repository.firstRun().first() }.groups.size)
    }

    @Test
    fun `a person's prompt answered from the notification labels that payment only`() {
        h.clock.now += minute
        sms("AirtelMoney", airtelSend(2, 500, 1500))
        scan()
        assertEquals(1, later().posted)
        val intent = shadowOf(notifications().single().actions.first().actionIntent).savedIntent
        val category = intent.getStringExtra(PromptActionReceiver.EXTRA_CATEGORY)!!
        assertTrue(runBlocking { PromptActionReceiver.answer(h.repository, intent.getStringExtra(PromptActionReceiver.EXTRA_TOKEN)!!, category) })
        val first = runBlocking { h.database.ledger().load() }.entries.single().key
        assertEquals(CategoryRule.OWNER_ENTRY, runBlocking { h.repository.categoryFor(first).first() }.rule)

        // "Ask each time": the next payment to the same person is asked about again.
        sms("AirtelMoney", airtelSend(3, 200, 1300))
        scan()
        assertEquals(1, later().posted)
    }

    @Test
    fun `the weekly summary is off by default and switches its work`() {
        assertFalse(runBlocking { h.repository.notifications!!.weeklySummary.first() })
        h.repository.notifications!!.setWeeklySummary(true)
        assertTrue(runBlocking { h.repository.notifications!!.weeklySummary.first() })
        h.repository.notifications!!.setWeeklySummary(false)
        assertEquals(listOf(true, false), h.weeklySwitches)
    }

    @Test
    fun `the weekly summary posts a plain line that opens the insights`() {
        assertFalse(WeeklySummary.post(h.context, emptyList()), "nothing to say, nothing posted")
        h.clock.now += minute
        sms("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000))
        scan()
        val insight = codes.godwill.themis.core.insights.Insight(
            codes.godwill.themis.core.insights.InsightKind.FAILED_RUN, java.time.YearMonth.of(2027, 1),
            codes.godwill.themis.core.insights.Templates.FAILED_RUN, emptyMap(),
            codes.godwill.themis.core.insights.Basis(
                codes.godwill.themis.core.insights.Comparison.NONE, 1, 0, codes.godwill.themis.core.insights.Confidence.HIGH,
            ),
            1000,
        )
        assertTrue(WeeklySummary.post(h.context, listOf(insight)))
        val n = notifications().single { it.channelId == AndroidPromptPoster.CHANNEL_WEEKLY }
        assertEquals("Your week at a glance is ready", title(n))
        assertNull(text(n))
        assertEquals(AndroidPromptPoster.ACTION_INSIGHTS, shadowOf(n.contentIntent).savedIntent.action)
    }

    @Test
    fun `quiet hours cross midnight`() {
        val q = QuietHours()
        fun at(h: Int, m: Int) = LocalDateTime.of(2027, 1, 14, h, m).atZone(NAIROBI).toInstant().toEpochMilli()
        assertTrue(q.contains(at(22, 0)))
        assertTrue(q.contains(at(3, 0)))
        assertFalse(q.contains(at(7, 0)))
        assertFalse(q.contains(at(21, 59)))
        assertEquals(at(7, 0), q.endAfter(at(3, 0)))
        assertEquals(at(7, 0) + 24 * 60 * minute, q.endAfter(at(23, 0)))
        assertFalse(QuietHours(enabled = false).contains(at(23, 0)))
    }

    // ---- Review findings: the flood, the direction, dead buttons, the weekly summary ----------------

    @Test
    fun `an empty first scan records no baseline, so history restored later never floods`() {
        h.close()
        h = Harness(notify = true)
        h.clock.now = LocalDateTime.of(2026, 2, 20, 12, 0).atZone(NAIROBI).toInstant().toEpochMilli()
        // A scan before the SMS app has restored the inbox: nothing stored, nothing recorded.
        scan()
        assertNull(runBlocking { h.graph.categories.recordedBaseline() })
        assertEquals(PromptPassResult.NONE, later())
        // Twelve payments of the past weeks arrive afterwards (names no starter rule knows, so each is a first-run group).
        val names = listOf("ALPHA", "BRAVO", "CHARLIE", "DELTA", "ECHO", "FOXTROT", "GOLF", "HOLLY", "INDIA", "JULIET", "KILO", "LIMA")
        names.forEachIndexed { i, name -> sms("AirtelMoney", airtelPay(40 + i, "EXAMPLE $name", 100 + i, 5000 - i * 100, day = 1 + i)) }
        h.clock.now += 5 * minute
        scan()
        assertEquals(0, later().posted)
        assertTrue(notifications().isEmpty())
        assertEquals(12, runBlocking { h.repository.firstRun().first() }.groups.size)
    }

    @Test
    fun `an entry first seen more than a day after it happened is history, after the baseline too`() {
        // Four days after the baseline, a message from the first of the month arrives late, with a new one.
        h.clock.now = LocalDateTime.of(2026, 2, 5, 13, 10).atZone(NAIROBI).toInstant().toEpochMilli()
        sms("AirtelMoney", airtelPay(21, "EXAMPLE OLD", 100, 900, day = 1))
        sms("AirtelMoney", airtelPay(22, "EXAMPLE NEW", 200, 700, day = 5))
        scan()
        assertEquals(1, later().posted)
        assertEquals("Example New", payee(notifications().single()))
        val groups = runBlocking { h.repository.firstRun().first() }.groups
        assertTrue(groups.any { g -> h.repository.counterpartyName(g.counterparty) == "EXAMPLE OLD" })
    }

    @Test
    fun `a steady monthly send to one person offers rent first, from the history before it`() {
        // A month ago: seen only now, long after it happened, so it is history and never asked about.
        val monthAgo = LocalDateTime.of(2026, 1, 2, 13, 0).atZone(NAIROBI).toInstant().toEpochMilli()
        h.provider.add("AirtelMoney", "TEST0000061. Ksh 15000 sent to JANE EXAMPLE 0700000061 on 02/01/26 at 1:00 PM. Fee: Ksh 0 Bal: Ksh 40000.", monthAgo)
        h.clock.now += minute
        sms("AirtelMoney", "TEST0000062. Ksh 15000 sent to JANE EXAMPLE 0700000061 on 01/02/26 at 1:00 PM. Fee: Ksh 0 Bal: Ksh 25000.")
        scan()
        assertEquals(1, later().posted, "only the new send is asked about")
        val n = notifications().single()
        assertEquals("KSh 15,000 to Jane Example", fact(n))
        val first = shadowOf(n.actions.first().actionIntent).savedIntent.getStringExtra(PromptActionReceiver.EXTRA_CATEGORY)
        assertEquals("home.rent", first, "the same amount to the same person a month apart leads with rent")
    }

    @Test
    fun `without a month of history the same send is not called rent`() {
        h.clock.now += minute
        sms("AirtelMoney", "TEST0000062. Ksh 15000 sent to JANE EXAMPLE 0700000061 on 01/02/26 at 1:00 PM. Fee: Ksh 0 Bal: Ksh 25000.")
        scan()
        assertEquals(1, later().posted)
        val categories = notifications().single().actions.map { shadowOf(it.actionIntent).savedIntent.getStringExtra(PromptActionReceiver.EXTRA_CATEGORY) }
        assertFalse("home.rent" in categories, "no rhythm, no rent")
    }

    @Test
    fun `money out and money in with the same person read differently`() {
        h.clock.now += minute
        sms("AirtelMoney", airtelSend(2, 500, 1500))
        sms("AirtelMoney", "TEST0000045. You have received Ksh 500 from JANE EXAMPLE on 01/02/26 1:03 PM. Bal: Ksh 2,000.")
        scan()
        assertEquals(2, later().posted)
        val texts = notifications().map { fact(it)!! }.toSet()
        assertEquals(setOf("KSh 500 to Jane Example", "KSh 500 from Jane Example"), texts)
        assertTrue(notifications().all { it.flags and Notification.FLAG_LOCAL_ONLY != 0 })
    }

    @Test
    fun `a button whose entry is gone takes its notification away`() {
        h.clock.now += minute
        brandsInData()
        sms("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000))
        scan()
        later()
        val button = shadowOf(notifications().single().actions.first().actionIntent).savedIntent
        // The ledger is rebuilt without the entry (here: cleared outright).
        runBlocking { h.database.ledger().clear() }
        val answered = runBlocking {
            PromptActionReceiver.answer(
                h.repository, button.getStringExtra(PromptActionReceiver.EXTRA_TOKEN)!!, button.getStringExtra(PromptActionReceiver.EXTRA_CATEGORY)!!,
                button.getIntExtra(PromptActionReceiver.EXTRA_NOTIFICATION_ID, -1),
            )
        }
        assertFalse(answered)
        assertTrue(notifications().isEmpty(), "no dead button stays on show")
    }

    @Test
    fun `a token this database never made takes its notification away by its id`() {
        h.clock.now += minute
        sms("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000))
        scan()
        later()
        val open = shadowOf(notifications().single().contentIntent).savedIntent
        val id = open.getIntExtra(AndroidPromptPoster.EXTRA_NOTIFICATION_ID, -1)
        assertNull(runBlocking { h.repository.labelTarget("f".repeat(32), id) })
        assertTrue(notifications().isEmpty())
    }

    @Test
    fun `opening a prompt whose entry is gone opens nothing and takes it away`() {
        h.clock.now += minute
        sms("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000))
        scan()
        later()
        val open = shadowOf(notifications().single().contentIntent).savedIntent
        val token = open.getStringExtra(AndroidPromptPoster.EXTRA_LABEL_TOKEN)!!
        assertEquals(keyFor("EXAMPLE SHOP"), runBlocking { h.repository.labelTarget(token, null) }, "the entry is there: it opens")
        assertEquals(1, notifications().size)
        runBlocking { h.database.ledger().clear() }
        assertNull(runBlocking { h.repository.labelTarget(token, null) })
        assertTrue(notifications().isEmpty())
    }

    @Test
    fun `adopting a backup's secret takes every prompt away and forgets their tokens`() {
        h.clock.now += minute
        sms("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000))
        scan()
        later()
        assertEquals(1, notifications().size)
        val token = shadowOf(notifications().single().contentIntent).savedIntent.getStringExtra(AndroidPromptPoster.EXTRA_LABEL_TOKEN)!!
        // Another install over the same inbox, with its own secret, makes the backup.
        val other = Harness(context = h.context, provider = h.provider, clock = h.clock)
        try {
            scan(other)
            val file = java.io.ByteArrayOutputStream().also { runBlocking { other.repository.exportLabels(it, "correct horse battery".toCharArray()) } }.toByteArray()
            val result = runBlocking { h.repository.importLabels(java.io.ByteArrayInputStream(file), "correct horse battery".toCharArray()) }
            assertTrue((result as codes.godwill.themis.export.ImportResult.Imported).keyRestored)
        } finally {
            other.database.close()
        }
        assertTrue(notifications().isEmpty(), "no prompt from before stays on show")
        assertNull(runBlocking { h.repository.resolveLabelToken(token) })
        assertEquals(0, runBlocking { h.database.memory().maxNotificationId() })
    }

    private fun scan(on: Harness) = runBlocking { on.ingestor.scan(ScanTrigger.MANUAL) }.also { assertEquals(ScanResult.Kind.OK, it.kind) }

    @Test
    fun `Other is never one of the buttons`() {
        val groceries = CategoryTree.of("food.groceries")
        val rent = CategoryTree.of("home.rent")
        assertEquals(listOf(groceries, rent), AndroidPromptPoster.buttons(listOf(CategoryTree.OTHER, groceries, rent)))
        val n = h.poster.build(PromptNotification(5, "a".repeat(32), "EXAMPLE SHOP", codes.godwill.themis.core.Money(45_000), listOf(CategoryTree.OTHER, groceries)))
        assertEquals(listOf("Groceries", "Something else"), n.actions.map { it.title.toString() })
    }

    @Test
    fun `amounts are written with a sign, a grouping and cents only when there are some`() {
        fun t(minor: Long, currency: String = "KES") = NotificationText.amount(codes.godwill.themis.core.Money(minor, currency)).replace(' ', ' ')
        assertEquals("KSh 1,250", t(1_250_00))
        assertEquals("−KSh 1,500", t(-1_500_00))
        assertEquals("USD 12.05", t(12_05, "USD"))
    }

    @Test
    fun `the weekly summary is first due on the chosen day at six in the evening`() {
        val thursday = LocalDateTime.of(2027, 1, 14, 11, 0).atZone(NAIROBI).toInstant().toEpochMilli()
        val sunday = LocalDateTime.of(2027, 1, 17, 18, 0).atZone(NAIROBI).toInstant().toEpochMilli()
        assertEquals(sunday, WeeklySummary.nextRunAtMs(thursday, java.time.DayOfWeek.SUNDAY))
        assertEquals(sunday + 7 * 24 * 60 * minute, WeeklySummary.nextRunAtMs(sunday, java.time.DayOfWeek.SUNDAY), "strictly after")
        assertEquals(java.time.DayOfWeek.SUNDAY, h.notificationSettings.weeklySummaryDay())

        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(h.context)
        WeeklySummary.schedule(h.context, true, replace = true, nowMs = thursday, day = java.time.DayOfWeek.SUNDAY)
        val info = androidx.work.WorkManager.getInstance(h.context).getWorkInfosForUniqueWork(WeeklySummary.WORK_NAME).get().single()
        assertEquals(sunday - thursday, info.initialDelayMillis)
        assertTrue(info.initialDelayMillis > 0)
    }

    @Test
    fun `the weekly summary lists the top observations in the core's words, and only its title when locked`() {
        val month = java.time.YearMonth.of(2026, 2)
        val basis = codes.godwill.themis.core.insights.Basis(codes.godwill.themis.core.insights.Comparison.NONE, 20, 0, codes.godwill.themis.core.insights.Confidence.HIGH)
        val share = codes.godwill.themis.core.insights.Insight(
            codes.godwill.themis.core.insights.InsightKind.TOP_SHARE, month, codes.godwill.themis.core.insights.Templates.TOP_SHARE,
            mapOf(
                "subject" to codes.godwill.themis.core.insights.InsightValue.Subject(codes.godwill.themis.core.insights.Dimension.TOP_CATEGORY, "food"),
                "share" to codes.godwill.themis.core.insights.InsightValue.Share(4_200),
            ),
            basis, 4_200,
        )
        val categorised = codes.godwill.themis.core.insights.Insight(
            codes.godwill.themis.core.insights.InsightKind.CATEGORISED_SHARE, month, codes.godwill.themis.core.insights.Templates.CATEGORISED_SHARE,
            mapOf("share" to codes.godwill.themis.core.insights.InsightValue.Share(7_500)), basis, 100,
        )
        // A template whose value is missing cannot be written, so it is left out rather than shown wrong.
        val broken = categorised.copy(values = emptyMap())
        val lines = SummaryText.lines(h.context.resources, java.time.LocalDate.of(2026, 2, 20), listOf(share, broken, categorised)) { null }
        assertEquals(2, lines.size)
        assertTrue(lines[0].startsWith("Food took 42") && lines[0].endsWith("of your spending so far this month."), lines[0])
        assertTrue(lines[1].startsWith("75") && lines[1].endsWith("of this month's spending has a category."), lines[1])
        assertTrue(lines.none { it.contains("{") })

        assertTrue(WeeklySummary.post(h.context, listOf(share, categorised), lines))
        val n = notifications().single { it.channelId == AndroidPromptPoster.CHANNEL_WEEKLY }
        assertEquals(lines, n.extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)!!.map { it.toString() })
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        assertTrue(n.flags and Notification.FLAG_LOCAL_ONLY != 0, "local only")
        val public = assertNotNull(n.publicVersion)
        assertEquals("Your week at a glance is ready", title(public))
        assertNull(public.extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES))
    }

    @Test
    fun `quiet hours that do not cross midnight end on their last minute, and an empty window holds nothing`() {
        fun at(h: Int, m: Int) = LocalDateTime.of(2026, 2, 1, h, m).atZone(NAIROBI).toInstant().toEpochMilli()
        val lunch = QuietHours(true, 13 * 60, 14 * 60)
        assertTrue(lunch.contains(at(13, 0)))
        assertTrue(lunch.contains(at(13, 59)))
        assertFalse(lunch.contains(at(14, 0)))
        assertFalse(lunch.contains(at(12, 59)))
        assertEquals(at(14, 0), lunch.endAfter(at(13, 30)))
        val none = QuietHours(true, 10 * 60, 10 * 60)
        assertFalse(none.contains(at(11, 0)))
        assertFalse(none.contains(at(9, 0)))
        assertEquals(at(11, 0), none.endAfter(at(11, 0)))
    }

    @Test
    fun `in quiet hours the next check is the sooner of a settling entry and the end of the hours`() {
        val night = LocalDateTime.of(2026, 2, 1, 23, 0).atZone(NAIROBI).toInstant().toEpochMilli()
        h.clock.now = night
        sms("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000))
        scan()
        h.clock.now = night + 10 * minute
        // A second payment, still settling, while the first is ready but held.
        sms("AirtelMoney", airtelPay(12, "EXAMPLE TRADERS", 300, 1700))
        scan()
        val pass = runBlocking { h.graph.prompts!!.check() }
        assertEquals(1, pass.held)
        assertEquals(night + 20 * minute, pass.nextCheckAtMs)
        assertEquals(night + 20 * minute, h.scheduler.requests.last())
    }

    @Test
    fun `a prompt collected without the permission is recorded as not posted`() {
        Harness.denyNotifications()
        h.clock.now += minute
        sms("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000))
        scan()
        assertEquals(1, later().collected)
        assertFalse(runBlocking { h.database.memory().allPrompts() }.single().posted)
    }

    // ---- The app lock covers notifications (phase 10 third eye) --------------------------------------

    private fun lockOn(secure: Boolean = true) {
        codes.godwill.themis.lock.LockSettingsStore.forDevice(h.context).setEnabled(true)
        shadowOf(h.context.getSystemService(android.app.KeyguardManager::class.java)).setIsDeviceSecure(secure)
    }

    private fun lockOff() = codes.godwill.themis.lock.LockSettingsStore.forDevice(h.context).setEnabled(false)

    /** Every text the notification carries, from every extra. */
    private fun everything(n: Notification): List<String> = n.extras.keySet().mapNotNull { key ->
        when (val v = n.extras.get(key)) {
            is Array<*> -> v.joinToString(" ")
            null -> null
            else -> v.toString()
        }
    }

    private fun assertRedacted(n: Notification) {
        assertEquals("Got a sec? A payment wants a label.", title(n))
        assertNull(text(n))
        assertNull(n.extras.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT))
        assertTrue(n.actions.isNullOrEmpty(), "no category buttons")
        assertTrue(everything(n).none { it.contains("EXAMPLE", ignoreCase = true) || it.contains("450") }, "no name, no amount")
        // A tap opens the app (behind its lock), where the picker opens once unlocked.
        assertEquals(AndroidPromptPoster.ACTION_LABEL, shadowOf(n.contentIntent).savedIntent.action)
        assertEquals(Notification.VISIBILITY_SECRET, n.visibility)
    }

    @Test
    fun `with the app lock on a prompt holds no amount, no name and no buttons`() {
        lockOn()
        h.clock.now += minute
        sms("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000))
        scan()
        assertEquals(1, later().posted)
        assertRedacted(notifications().single())
    }

    @Test
    fun `with the app lock on but no screen lock the prompt is in full, as the app is open`() {
        lockOn(secure = false)
        h.clock.now += minute
        brandsInData()
        sms("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000))
        scan()
        later()
        val n = notifications().single()
        assertEquals("Example Shop", payee(n))
        assertEquals(3, n.actions.size)
    }

    @Test
    fun `turning the lock on and off posts the prompts on show again`() {
        h.clock.now += minute
        brandsInData()
        sms("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000))
        scan()
        later()
        val full = notifications().single()
        assertEquals("KSh 450 to Example Shop", fact(full))
        val id = shadowOf(h.context.getSystemService(NotificationManager::class.java)).activeNotifications.single().id

        lockOn()
        assertEquals(1, runBlocking { h.graph.prompts!!.repost() })
        val redacted = notifications().single()
        assertRedacted(redacted)
        assertEquals(id, shadowOf(h.context.getSystemService(NotificationManager::class.java)).activeNotifications.single().id, "the same notification, updated")

        lockOff()
        assertEquals(1, runBlocking { h.graph.prompts!!.repost() })
        val back = notifications().single()
        assertEquals("Example Shop", payee(back))
        assertEquals("KSh 450 to Example Shop", fact(back))
        assertEquals(3, back.actions.size)
        // The token still opens the same entry.
        val token = shadowOf(back.contentIntent).savedIntent.getStringExtra(AndroidPromptPoster.EXTRA_LABEL_TOKEN)!!
        assertEquals(keyFor("EXAMPLE SHOP"), runBlocking { h.repository.resolveLabelToken(token) })
    }

    @Test
    fun `a prompt on show whose entry is gone is taken away when posted again`() {
        h.clock.now += minute
        sms("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000))
        scan()
        later()
        runBlocking { h.database.ledger().clear() }
        assertEquals(0, runBlocking { h.graph.prompts!!.repost() })
        assertTrue(notifications().isEmpty())
    }

    private fun anInsight() = codes.godwill.themis.core.insights.Insight(
        codes.godwill.themis.core.insights.InsightKind.FAILED_RUN, java.time.YearMonth.of(2027, 1),
        codes.godwill.themis.core.insights.Templates.FAILED_RUN, emptyMap(),
        codes.godwill.themis.core.insights.Basis(
            codes.godwill.themis.core.insights.Comparison.NONE, 1, 0, codes.godwill.themis.core.insights.Confidence.HIGH,
        ),
        1000,
    )

    private fun weekly() = notifications().single { it.channelId == AndroidPromptPoster.CHANNEL_WEEKLY }

    @Test
    fun `with the app lock on the weekly summary is its title alone`() {
        lockOn()
        val lines = listOf("EXAMPLE SHOP took KSh 450 this week.")
        assertTrue(WeeklySummary.post(h.context, listOf(anInsight()), lines))
        val n = weekly()
        assertEquals("Your week at a glance is ready", title(n))
        assertNull(n.extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES))
        assertTrue(everything(n).none { it.contains("EXAMPLE", ignoreCase = true) || it.contains("450") })

        // Off: the lines are back.
        lockOff()
        assertTrue(WeeklySummary.post(h.context, listOf(anInsight()), lines))
        assertEquals(lines, weekly().extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)!!.map { it.toString() })
    }

    @Test
    fun `turning the lock on strips the lines from a weekly summary on show`() {
        val lines = listOf("EXAMPLE SHOP took KSh 450 this week.")
        assertTrue(WeeklySummary.post(h.context, listOf(anInsight()), lines))
        assertTrue(weekly().extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES) != null)
        lockOn()
        WeeklySummary.redactShown(h.context)
        assertNull(weekly().extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES))
        // Nothing on show: nothing is posted.
        h.context.getSystemService(NotificationManager::class.java).cancelAll()
        WeeklySummary.redactShown(h.context)
        assertTrue(notifications().none { it.channelId == AndroidPromptPoster.CHANNEL_WEEKLY })
    }

    @Test
    fun `notifications are held back only when the lock is on and the phone has a screen lock`() {
        assertFalse(NotificationPrivacy.redact(h.context), "lock off (the debug default)")
        lockOn(secure = false)
        assertFalse(NotificationPrivacy.redact(h.context), "no screen lock: the app is open too")
        lockOn(secure = true)
        assertTrue(NotificationPrivacy.redact(h.context))
        // A phone without a keyguard service counts as having no screen lock, as for the lock itself.
        val noKeyguard = object : android.content.ContextWrapper(h.context) {
            override fun getApplicationContext(): android.content.Context = this
            override fun getSystemService(name: String): Any? =
                if (name == android.content.Context.KEYGUARD_SERVICE) null else super.getSystemService(name)
        }
        assertFalse(NotificationPrivacy.redact(noKeyguard))
    }

    // ---- Wave 3 review fixes -----------------------------------------------------------------------

    @Test
    fun `a prompt whose payment got a category another way is taken away by the next pass`() {
        h.clock.now += minute
        sms("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000))
        scan()
        later()
        assertEquals(1, notifications().size)
        // A rule made outside the prompt (the chat, say), with no dismiss of its own.
        val merchant = runBlocking { h.database.memory().allPrompts() }.single().merchant!!
        runBlocking { h.database.memory().insert(codes.godwill.themis.data.db.MerchantAnswerRow(counterparty = merchant, category = "food.groceries", madeAtMs = h.clock.now)) }
        val pass = later(minute)
        assertEquals(0, pass.waiting, "answered by the rule")
        assertTrue(notifications().isEmpty(), "the payment is not waiting any more")
    }

    @Test
    fun `a prompt whose payment became a transfer is taken away`() {
        h.clock.now += minute
        sms("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000))
        scan()
        later()
        assertEquals(1, notifications().size)
        val key = keyFor("EXAMPLE SHOP")
        runBlocking { h.database.edits().insert(codes.godwill.themis.data.db.TransferMarkEditRow(txKey = key.value, isTransfer = true, madeAtMs = h.clock.now)) }
        runBlocking { h.ingestor.rebuildLedger(ScanTrigger.OWNER_EDIT) }
        assertEquals(Treatment.TRANSFER, runBlocking { h.database.ledger().load() }.entries.single { it.key == key }.treatment)
        assertTrue(notifications().isEmpty())
    }

    @Test
    fun `taking every prompt away forgets their reminders and ride answers too`() {
        h.notificationSettings.setRemindersSent(1, 2)
        h.notificationSettings.markNotRide(1)
        h.graph.prompts!!.cancelAll()
        assertEquals(0, h.notificationSettings.remindersSent(1), "prompt ids start again from 1")
        assertFalse(h.notificationSettings.notRide(1))
    }

    @Test
    fun `a prompt pass that fails still books a later check`() {
        val broken = object : PromptPoster by h.poster {
            override fun canPost(): Boolean = throw IllegalStateException("notification service gone")
            override fun cancelRoundUps() = throw IllegalStateException("notification service gone")
        }
        val scheduler = codes.godwill.themis.testing.RecordingScheduler()
        val service = PromptService(h.graph.categories, broken, scheduler, h.notificationSettings, h.clock)
        assertEquals(PromptPassResult.NONE, runBlocking { service.check() })
        assertEquals(listOf(h.clock.now + PromptService.RETRY_AFTER_FAILURE_MS), scheduler.requests, "the chain of checks goes on")
    }

    @Test
    fun `the fixed notification ids sit far above any prompt id and never collide`() {
        val fixed = listOf(
            codes.godwill.themis.places.PlaceCaptureService.NOTIFICATION_ID,
            DailyUpdateNotice.NOTIFICATION_ID, WeeklySummary.NOTIFICATION_ID, AndroidPromptPoster.ROUND_UP_ID, AndroidPromptPoster.SUMMARY_ID,
        ) + codes.godwill.themis.core.Provider.entries.map(BalanceCheckNotice::notificationId)
        assertEquals(fixed.size, fixed.toSet().size)
        assertTrue(fixed.all { it > Int.MAX_VALUE - 1_000 }, "prompt ids count up from 1")
    }

    @Test
    fun `only the prompt whose payment stopped waiting goes, the other stays`() {
        h.clock.now += minute
        sms("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000))
        sms("AirtelMoney", airtelPay(12, "EXAMPLE TRADERS", 200, 1800))
        scan()
        later()
        assertEquals(2, notifications().size)
        val rows = runBlocking { h.database.memory().allPrompts() }
        val shop = rows.single { it.txKey == keyFor("EXAMPLE SHOP").value }.merchant!!
        runBlocking { h.database.memory().insert(codes.godwill.themis.data.db.MerchantAnswerRow(counterparty = shop, category = "food.groceries", madeAtMs = h.clock.now)) }
        val pass = later(minute)
        assertEquals(1, pass.waiting)
        assertEquals(listOf("Example Traders"), notifications().map(::payee))
    }

    @Test
    fun `a failed pass keeps a sooner check booked before it`() {
        var broken = false
        val poster = object : PromptPoster by h.poster {
            override fun canPost(): Boolean = if (broken) throw IllegalStateException("gone") else h.poster.canPost()
            override fun cancelRoundUps() = if (broken) throw IllegalStateException("gone") else h.poster.cancelRoundUps()
        }
        val scheduler = codes.godwill.themis.testing.RecordingScheduler()
        val service = PromptService(h.graph.categories, poster, scheduler, h.notificationSettings, h.clock)
        h.clock.now += minute
        sms("AirtelMoney", airtelPay(11, "EXAMPLE SHOP", 450, 2000))
        runBlocking { h.ingestor.scan(ScanTrigger.MANUAL) }
        h.clock.now += settle
        runBlocking { service.check() }
        val booked = scheduler.requests.last()
        h.clock.now = booked - 5 * minute
        broken = true
        runBlocking { service.check() }
        assertEquals(booked, scheduler.requests.last(), "the check five minutes away is not pushed back half an hour")
    }
}
