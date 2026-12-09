package codes.godwill.themis.places

import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.places.PlaceSource
import codes.godwill.themis.data.db.PaymentLocationRow
import codes.godwill.themis.ingest.ScanTrigger
import codes.godwill.themis.testing.Fixtures
import codes.godwill.themis.testing.Fixtures.airtelSend
import codes.godwill.themis.testing.Harness
import codes.godwill.themis.testing.TestApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Places through the real ingestion path: a payment text lands, a fix is taken for it, the scan
 * stores the payment, and the fix moves onto it. Made-up texts and coordinates.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class PlaceStoreTest {

    private lateinit var h: Harness
    private val t0 = Fixtures.at(2026, 2, 1, 13, 0)
    private val receipt = "TEST0000009. You have received Ksh 2,000 from JANE EXAMPLE on 01/02/26 1:20 PM. Bal: Ksh 3,000."

    @Before
    fun setUp() {
        Harness.grantSms()
        h = Harness()
        h.clock.now = t0
    }

    @After
    fun tearDown() = h.close()

    private val store get() = h.graph.places

    private fun fresh(acc: Float = 6f, at: Long = t0 + 3_000) = Capture.Fresh(Fix(-1.28638, 36.81722, acc, "gps", at, 0L))

    private fun places() = runBlocking { store.places().first() }

    private fun pendingCount() = runBlocking { h.database.places().pending().size }

    /** A scan that starts at [atMs] (the follow-up scan runs about a minute after a text). */
    private fun scanAt(atMs: Long, trigger: ScanTrigger = ScanTrigger.SMS_RECEIVED) = runBlocking {
        h.clock.now = atMs
        h.ingestor.scan(trigger)
    }

    private fun heard(atMs: Long): Long = runBlocking { checkNotNull(store.heard(atMs)) }

    @Test
    fun `a payment's fix lands on its message once a later scan has stored it`() = runBlocking {
        h.provider.add("AirtelMoney", airtelSend(1, 100, 900), t0)
        val id = heard(t0 + 1_000)
        store.fill(listOf(id), fresh())
        // Before the scan the payment is not stored: the fix waits.
        store.link()
        assertTrue(places().isEmpty())
        // The first scan, five seconds after the text, may not have the text yet: it still waits.
        scanAt(t0 + 6_000)
        assertTrue(places().isEmpty())
        assertEquals(1, pendingCount())

        scanAt(t0 + 66_000) // the follow-up scan; its rebuild links (AppGraph's afterRebuild)
        val stored = places()
        assertEquals(1, stored.size)
        val place = stored.values.single()
        assertEquals(PlaceSource.FRESH, place.source)
        assertEquals(t0, place.smsAtMs)
        assertEquals(3_000L, place.offsetMs)
        assertEquals(0, pendingCount())

        // And the entry has it, through its messages.
        val ledger = h.repository.ledger().first()
        val byEntry = store.byEntry(h.repository.ledger()).first()
        assertEquals(setOf(ledger.entries.single().key), byEntry.keys)
    }

    @Test
    fun `money coming in is never located, and its fix is deleted once its text is stored`() = runBlocking {
        h.provider.add("AirtelMoney", receipt, t0)
        store.fill(listOf(heard(t0 + 1_000)), fresh())
        scanAt(t0 + 66_000)
        assertTrue(places().isEmpty())
        assertEquals(0, pendingCount())
    }

    @Test
    fun `a fix taken for money in never lands on an earlier payment that has no place`() = runBlocking {
        // A payment with no fix (indoors, or places was off), then money in a minute and a half later.
        h.provider.add("AirtelMoney", airtelSend(1, 100, 900), t0)
        scanAt(t0 + 66_000)
        h.provider.add("AirtelMoney", receipt, t0 + 90_000)
        store.fill(listOf(heard(t0 + 91_000)), fresh(at = t0 + 93_000))
        store.link() // the capture's own link, before any scan has the receipt
        scanAt(t0 + 96_000) // five seconds on: not settled yet
        scanAt(t0 + 156_000)
        assertTrue(places().isEmpty())
        assertEquals(0, pendingCount())
    }

    @Test
    fun `a fix that never finds its text is deleted by the clean-up after ten minutes`() = runBlocking {
        store.fill(listOf(heard(t0 + 1_000)), fresh())
        h.clock.now = t0 + 1_000 + PlaceStore.KEEP_UNMATCHED_MS - 1
        store.link()
        assertEquals(1, pendingCount())
        h.clock.now = t0 + 1_000 + PlaceStore.KEEP_UNMATCHED_MS + 1
        store.link()
        assertEquals(0, pendingCount())
    }

    @Test
    fun `a fix far from any payment's time is not attached to it`() = runBlocking {
        h.provider.add("AirtelMoney", airtelSend(1, 100, 900), t0)
        scanAt(t0 + 66_000)
        store.fill(listOf(heard(t0 + 10 * 60_000)), fresh())
        scanAt(t0 + 11 * 60_000)
        assertTrue(places().isEmpty())
    }

    @Test
    fun `a text heard without a fix waits three minutes for the app, then is dropped`() = runBlocking {
        val id = heard(t0)
        h.clock.now = t0 + 60_000
        assertEquals(listOf(id), store.waitingForAppOpen())
        // A capture that may still be running keeps its newest rows.
        assertTrue(store.waitingForAppOpen(minAgeMs = 90_000).isEmpty())
        h.clock.now = t0 + PlaceStore.APP_OPEN_WINDOW_MS + 1
        assertTrue(store.waitingForAppOpen().isEmpty())
        h.clock.now = t0 + PlaceStore.APP_OPEN_WINDOW_MS + PlaceStore.FILL_GRACE_MS + 1
        store.link()
        assertEquals(0, pendingCount())
    }

    @Test
    fun `the app-open catch-up is marked as such and its delay is kept`() = runBlocking {
        h.provider.add("AirtelMoney", airtelSend(1, 100, 900), t0)
        val id = heard(t0 + 1_000)
        h.clock.now = t0 + 2 * 60_000
        store.fill(store.waitingForAppOpen(), fresh(at = t0 + 2 * 60_000), appOpen = true)
        scanAt(t0 + 2 * 60_000, ScanTrigger.APP_OPEN)
        val place = places().values.single()
        assertEquals(PlaceSource.APP_OPEN, place.source)
        assertEquals(2 * 60_000L, place.offsetMs)
        assertTrue(id > 0)
    }

    @Test
    fun `nothing is filled for no fix, and a row keeps its first fix`() = runBlocking {
        val id = heard(t0)
        store.fill(listOf(id), Capture.None(Capture.Reason.NO_FIX))
        assertTrue(store.waitingForAppOpen().contains(id))
        store.fill(listOf(id), fresh(acc = 5f))
        store.fill(listOf(id), fresh(acc = 900f))
        assertEquals(5f, h.database.places().pending().single().accuracyM)
    }

    @Test
    fun `two payments a minute apart each get their own fix`() = runBlocking {
        h.provider.add("AirtelMoney", airtelSend(1, 100, 900), t0)
        h.provider.add("AirtelMoney", airtelSend(2, 200, 700, time = "1:01 PM"), t0 + 60_000)
        store.fill(listOf(heard(t0 + 1_000)), Capture.Fresh(Fix(-1.0, 36.0, 5f, "gps", t0 + 2_000, 0L)))
        store.fill(listOf(heard(t0 + 61_000)), Capture.Fresh(Fix(-2.0, 37.0, 5f, "gps", t0 + 62_000, 0L)))
        scanAt(t0 + 126_000)
        val byTime = places().values.sortedBy { it.smsAtMs }
        assertEquals(listOf(-1.0, -2.0), byTime.map { it.latitude })
    }

    @Test
    fun `forgetting deletes every place and every waiting fix, turning off drops only what waits`() = runBlocking {
        h.provider.add("AirtelMoney", airtelSend(1, 100, 900), t0)
        store.fill(listOf(heard(t0 + 1_000)), fresh())
        scanAt(t0 + 66_000)
        heard(t0 + 70_000)
        assertEquals(1, store.count().first())
        store.dropPending()
        assertEquals(0, pendingCount())
        assertEquals(1, store.count().first())
        heard(t0 + 71_000)
        store.forgetAll()
        assertEquals(0, store.count().first())
        assertEquals(0, pendingCount())
        // The payment itself is untouched.
        assertEquals(1, h.repository.ledger().first().entries.size)
    }

    @Test
    fun `with places turned off nothing is written, and what was waiting is dropped`() = runBlocking {
        h.provider.add("AirtelMoney", airtelSend(1, 100, 900), t0)
        val waiting = heard(t0 + 1_000) // heard while on
        var on = false
        val off = PlaceStore(h.database, h.clock) { on }
        assertNull(off.heard(t0 + 2_000))
        off.fill(listOf(waiting), fresh())
        assertTrue(h.database.places().pending().none { it.hasFix })
        h.clock.now = t0 + 66_000
        off.link()
        assertEquals(0, pendingCount())
        assertTrue(places().isEmpty())
        on = true
        assertTrue(off.heard(t0 + 70_000) != null)
    }

    @Test
    fun `a place whose message is no longer stored is deleted`() = runBlocking {
        h.database.places().insertPlaces(
            listOf(PaymentLocationRow("f".repeat(64), -1.0, 36.0, 5f, "gps", t0, t0, PlaceSource.FRESH.name)),
        )
        assertEquals(1, store.count().first())
        store.link()
        assertEquals(0, store.count().first())
    }

    @Test
    fun `a payment text that arrives hours after it was sent gets no place, and its fix is done`() = runBlocking {
        // Delivered late (the phone was off, or the network held it): where the text arrived is not where the payment was.
        h.provider.add("AirtelMoney", airtelSend(1, 100, 900, time = "10:00 AM"), t0, dateSentMs = t0 - 3 * 60 * 60_000L)
        store.fill(listOf(heard(t0 + 1_000)), fresh())
        scanAt(t0 + 66_000)
        assertTrue(places().isEmpty())
        assertEquals(0, pendingCount())
    }

    @Test
    fun `a payment text whose printed time is far from its arrival gets no place, even with no sent time`() = runBlocking {
        h.provider.add("AirtelMoney", airtelSend(1, 100, 900, time = "11:30 AM"), t0)
        store.fill(listOf(heard(t0 + 1_000)), fresh())
        scanAt(t0 + 66_000)
        assertTrue(places().isEmpty())
        assertEquals(0, pendingCount())
    }

    @Test
    fun `a payment text sent a minute before it arrived is located as usual`() = runBlocking {
        h.provider.add("AirtelMoney", airtelSend(1, 100, 900), t0 + 60_000, dateSentMs = t0)
        store.fill(listOf(heard(t0 + 61_000)), fresh(at = t0 + 63_000))
        scanAt(t0 + 126_000)
        assertEquals(1, places().size)
    }

    @Test
    fun `a place whose message is no longer stored is deleted even while places are off`() = runBlocking {
        h.database.places().insertPlaces(
            listOf(PaymentLocationRow("f".repeat(64), -1.0, 36.0, 5f, "gps", t0, t0, PlaceSource.FRESH.name)),
        )
        val off = PlaceStore(h.database, h.clock) { false }
        off.link()
        assertEquals(0, store.count().first())
    }

    @Test
    fun `a rescan never moves or duplicates a place`() = runBlocking {
        h.provider.add("AirtelMoney", airtelSend(1, 100, 900), t0)
        store.fill(listOf(heard(t0 + 1_000)), fresh())
        scanAt(t0 + 66_000)
        val before = places()
        assertEquals(1, before.size)
        h.ingestor.scan(ScanTrigger.MANUAL)
        h.ingestor.rebuildLedger()
        assertEquals(before, places())
        assertNull(runBlocking { h.database.places().pending().firstOrNull() })
    }
}
