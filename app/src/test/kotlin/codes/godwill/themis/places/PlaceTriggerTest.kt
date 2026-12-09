package codes.godwill.themis.places

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Intent
import android.location.LocationManager
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import codes.godwill.themis.testing.Harness
import codes.godwill.themis.testing.TestApp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What a text arriving does with places: nothing when off, without permission or from a person;
 * from a bank, a capture service and a clean-up. Made-up senders and texts only.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class, sdk = [35])
class PlaceTriggerTest {

    private val app: TestApp = ApplicationProvider.getApplicationContext()
    private lateinit var h: Harness
    private val settings get() = PlaceSettings.forDevice(app)

    @Before
    fun setUp() {
        Harness.grantSms()
        WorkManagerTestInitHelper.initializeTestWorkManager(app, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        h = Harness()
        app.testGraph = h.graph
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(true)
    }

    @After
    fun tearDown() {
        settings.setEnabled(false)
        h.close()
    }

    private fun grantLocation(background: Boolean) {
        val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (background) perms += Manifest.permission.ACCESS_BACKGROUND_LOCATION
        shadowOf(app).grantPermissions(*perms.toTypedArray())
    }

    private val noAsync: () -> BroadcastReceiver.PendingResult = { error("goAsync must not be reached here") }

    private fun startedService(): Intent? = shadowOf(app).nextStartedService

    private fun cleanups() = WorkManager.getInstance(app).getWorkInfosForUniqueWork(PlaceCleanup.WORK).get()

    @Test
    fun `only a bank's sender address counts, a person's never does`() {
        val allowed = h.graph.ingestor.allowedSenders
        assertTrue(PlaceTrigger.fromAllowedSender(sms(alpha("AirtelMoney")), allowed))
        assertFalse(PlaceTrigger.fromAllowedSender(sms(number("0700000000")), allowed))
        assertFalse(PlaceTrigger.fromAllowedSender(sms(alpha("ACMELTD")), allowed))
    }

    @Test
    fun `when places is off a bank's text does nothing`() {
        grantLocation(background = true)
        PlaceTrigger.onSms(app, sms(alpha("AirtelMoney")), noAsync)
        assertNull(startedService())
        assertTrue(cleanups().isEmpty())
        assertTrue(runBlocking { h.database.places().pending() }.isEmpty())
    }

    @Test
    fun `without location permission a bank's text does nothing`() {
        settings.setEnabled(true)
        PlaceTrigger.onSms(app, sms(alpha("AirtelMoney")), noAsync)
        assertNull(startedService())
        assertTrue(cleanups().isEmpty())
    }

    @Test
    fun `a personal text never starts a capture`() {
        settings.setEnabled(true)
        grantLocation(background = true)
        PlaceTrigger.onSms(app, sms(number("0700000000")), noAsync)
        assertNull(startedService())
        assertTrue(cleanups().isEmpty())
    }

    @Test
    fun `a bank's text with all the time starts the capture service and schedules the clean-up`() {
        settings.setEnabled(true)
        grantLocation(background = true)
        PlaceTrigger.onSms(app, sms(alpha("AirtelMoney")), noAsync)
        val started = assertNotNull(startedService())
        assertEquals(PlaceCaptureService::class.java.name, started.component?.className)
        val cleanup = cleanups().single()
        assertEquals(PlaceCleanup.DELAY_MS, cleanup.initialDelayMillis)
    }

    @Test
    @Config(sdk = [34])
    fun `on Android 14 a short service that runs out of time stops`() {
        val controller = Robolectric.buildService(PlaceCaptureService::class.java).create()
        @Suppress("DEPRECATION")
        controller.get().onTimeout(1)
        assertTrue(shadowOf(controller.get()).isStoppedBySelf)
    }

    // ---- Made-up SMS-DELIVER PDUs ---------------------------------------------------------------

    private fun sms(pdu: ByteArray) = Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION)
        .putExtra("pdus", arrayOf<Any>(pdu))
        .putExtra("format", "3gpp")

    /** An alphanumeric sender, as banks use. */
    private fun alpha(name: String): ByteArray {
        val packed = pack7(name)
        return deliver(byteArrayOf((packed.size * 2).toByte(), 0xD0.toByte()) + packed)
    }

    /** A phone number sender. */
    private fun number(digits: String): ByteArray {
        val padded = if (digits.length % 2 == 0) digits else digits + "F"
        val bcd = padded.chunked(2).map { ((it[1].digitToInt(16) shl 4) or it[0].digitToInt(16)).toByte() }.toByteArray()
        return deliver(byteArrayOf(digits.length.toByte(), 0x81.toByte()) + bcd)
    }

    private fun deliver(address: ByteArray): ByteArray {
        val body = "Test"
        return byteArrayOf(0x00, 0x04) + address +
            byteArrayOf(0x00, 0x00) + // protocol, 7-bit default alphabet
            byteArrayOf(0x62, 0x20, 0x10, 0x21, 0x00, 0x00, 0x00) + // 1 Feb 2026 12:00
            byteArrayOf(body.length.toByte()) + pack7(body)
    }

    /** GSM 7-bit packing; plain letters and digits share their ASCII codes there. */
    private fun pack7(text: String): ByteArray {
        val out = mutableListOf<Byte>()
        var acc = 0
        var bits = 0
        for (c in text) {
            acc = acc or (c.code and 0x7F shl bits)
            bits += 7
            while (bits >= 8) {
                out += (acc and 0xFF).toByte()
                acc = acc ushr 8
                bits -= 8
            }
        }
        if (bits > 0) out += (acc and 0xFF).toByte()
        return out.toByteArray()
    }
}
