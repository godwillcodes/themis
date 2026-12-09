package codes.godwill.themis.chat

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.places.PlaceSource
import codes.godwill.themis.data.db.PaymentLocationRow
import codes.godwill.themis.ingest.ScanResult
import codes.godwill.themis.ingest.ScanTrigger
import codes.godwill.themis.testing.Fixtures
import codes.godwill.themis.testing.Harness
import codes.godwill.themis.testing.TestApp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Ask Themis carries a payment's place only while the owner's "Where you paid" switch is on:
 * turning it off stops places going to the AI at once, even those still saved. Made-up data.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class ChatSourcesPlacesTest {

    private val app: TestApp = ApplicationProvider.getApplicationContext()
    private lateinit var h: Harness
    private var on = true
    private val t0 = Fixtures.at(2026, 2, 1, 13, 0)

    @Before
    fun setUp() {
        Harness.grantSms()
        h = Harness(placesEnabled = { on })
        app.testGraph = h.graph
        h.clock.now = t0 + 60_000
        h.provider.add("AirtelMoney", Fixtures.airtelSend(1, 100, 900), t0)
        assertEquals(ScanResult.Kind.OK, runBlocking { h.ingestor.scan(ScanTrigger.MANUAL) }.kind)
        val key = runBlocking { h.database.messages().allKeys() }.single()
        runBlocking {
            h.database.places().insertPlaces(listOf(PaymentLocationRow(key, -1.0, 36.0, 5f, "gps", t0, t0, PlaceSource.FRESH.name)))
        }
    }

    @After
    fun tearDown() = h.close()

    @Test
    fun `a saved place goes to the chat while places are on, and not once they are off`() = runBlocking {
        val withOn = assertNotNull(ChatSources.load(app, t0 + 60_000))
        assertEquals(1, withOn.extras?.places?.size)
        on = false
        val withOff = assertNotNull(ChatSources.load(app, t0 + 60_000))
        assertTrue(withOff.extras?.places.isNullOrEmpty())
    }
}
