package codes.godwill.themis.places

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.provider.Telephony
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.places.PlaceSource
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.theme.ThemisTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The manifest, the words, the notification and the two screens of "Where you paid". Made-up coordinates only. */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class, sdk = [35])
class PlacesAppTest {

    @get:Rule val compose = createEmptyComposeRule()

    private fun show(content: @Composable () -> Unit) {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent { ThemisTheme { content() } }
    }

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val r get() = context.resources

    // ---- The manifest -------------------------------------------------------------------------

    @Test
    fun `the app asks for location, background location and the location service type, nothing else new`() {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        val asked = info.requestedPermissions.orEmpty().toSet()
        for (p in listOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_BACKGROUND_LOCATION,
            Manifest.permission.FOREGROUND_SERVICE_LOCATION,
        )) assertTrue(p in asked, p)
    }

    @Test
    fun `the capture service is the app's own and runs as a location service, with a short-service fallback`() {
        val info = context.packageManager.getServiceInfo(ComponentName(context, PlaceCaptureService::class.java), 0)
        assertFalse(info.exported)
        assertTrue(info.foregroundServiceType and ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION != 0)
        assertTrue(info.foregroundServiceType and ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE != 0)
    }

    @Test
    fun `places are off until the owner turns them on`() {
        assertFalse(PlaceSettings.forDevice(context).enabled.value)
    }

    @Test
    fun `a broadcast with no readable sender never sets off a fix`() {
        assertFalse(PlaceTrigger.fromAllowedSender(Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION), setOf("airtelmoney")))
    }

    // ---- The notification ---------------------------------------------------------------------

    @Test
    fun `the capture notification is hidden on the lock screen and never holds a place`() {
        PlaceCaptureService.ensureChannel(context)
        val channel = context.getSystemService(NotificationManager::class.java).getNotificationChannel(PlaceCaptureService.CHANNEL)
        assertEquals(Notification.VISIBILITY_SECRET, channel.lockscreenVisibility)
        val n = PlaceCaptureService.notification(context)
        assertEquals(Notification.VISIBILITY_SECRET, n.visibility)
        assertEquals(null, n.publicVersion)
        val text = listOf(n.extras.getCharSequence(Notification.EXTRA_TITLE), n.extras.getCharSequence(Notification.EXTRA_TEXT)).joinToString(" ")
        assertFalse(Regex("[0-9]").containsMatchIn(text), "no figures, so no coordinates")
    }

    // ---- The words ----------------------------------------------------------------------------

    @Test
    fun `coordinates read with hemispheres, five decimals and a full stop, whatever the locale`() {
        assertEquals("1.28638° S, 36.81722° E", PlaceFormat.coordinates(r, -1.286381, 36.817223))
        assertEquals("51.50073° N, 0.12462° W", PlaceFormat.coordinates(r, 51.500729, -0.124621))
        assertEquals("1.28638 degrees south, 36.81722 degrees east", PlaceFormat.coordinatesSpoken(r, -1.286381, 36.817223))
    }

    @Test
    fun `precision rounds up, never claiming better than the phone did`() {
        assertEquals("Within 8 m", PlaceFormat.accuracy(r, 7.2f))
        assertEquals("Within 1 m", PlaceFormat.accuracy(r, 0.3f))
        assertEquals("Within 1.3 km", PlaceFormat.accuracy(r, 1_234f))
        assertEquals("within 8 metres", PlaceFormat.accuracy(r, 7.2f, spoken = true))
        assertEquals("Precision unknown", PlaceFormat.accuracy(r, null))
        assertEquals("Precision unknown", PlaceFormat.accuracy(r, Float.NaN))
    }

    @Test
    fun `the timing says when the fix was taken against the text`() {
        fun p(offset: Long, source: PlaceSource) = PaymentPlaceUi(0.0, 0.0, 5f, "gps", offset, source)
        assertEquals("Taken 4 s after the text", PlaceFormat.timing(r, p(4_200, PlaceSource.FRESH)))
        assertEquals("Taken as the text arrived", PlaceFormat.timing(r, p(300, PlaceSource.FRESH)))
        assertEquals("Taken 2 s before the text", PlaceFormat.timing(r, p(-2_000, PlaceSource.FRESH)))
        assertEquals("Phone's last fix, 40 s before the text", PlaceFormat.timing(r, p(-40_000, PlaceSource.RECENT)))
        assertEquals("Noted when you opened Themis, 3 min after the text", PlaceFormat.timing(r, p(150_000, PlaceSource.APP_OPEN)))
    }

    @Test
    fun `the target's ring is a round figure at least twice the accuracy`() {
        assertEquals(10, PlaceFormat.scaleM(3f))
        assertEquals(20, PlaceFormat.scaleM(8f))
        assertEquals(200, PlaceFormat.scaleM(60f))
        assertEquals(50, PlaceFormat.scaleM(null))
        assertEquals(50_000, PlaceFormat.scaleM(1e9f))
        assertEquals("2 km", PlaceFormat.scaleLabel(r, 2_000))
    }

    @Test
    fun `the maps link is the point and nothing else`() {
        assertEquals("geo:-1.286381,36.817223?q=-1.286381,36.817223", PlaceFormat.geoUri(-1.286381, 36.817223))
    }

    @Test
    fun `the status follows the steps in order`() {
        assertEquals(PlacesStatus.OFF, PlacesUi(enabled = false, foreground = true, background = true).status)
        assertEquals(PlacesStatus.NEEDS_LOCATION, PlacesUi(enabled = true).status)
        assertEquals(PlacesStatus.LOCATION_OFF, PlacesUi(enabled = true, foreground = true, locationOn = false).status)
        assertEquals(PlacesStatus.NEEDS_ALL_THE_TIME, PlacesUi(enabled = true, foreground = true).status)
        assertEquals(PlacesStatus.READY, PlacesUi(enabled = true, foreground = true, background = true).status)
    }

    // ---- The screens --------------------------------------------------------------------------

    @Test
    fun `the card speaks the place and opens it in maps`() {
        var opened = 0
        val place = PaymentPlaceUi(-1.286381, 36.817223, 7.2f, "gps", 4_000, PlaceSource.FRESH)
        show { PaymentPlaceCard(place, onOpenMaps = { opened++ }) }
        compose.onNode(
            SemanticsMatcher("speaks the place") { node ->
                (if (SemanticsProperties.ContentDescription in node.config) node.config[SemanticsProperties.ContentDescription] else emptyList())
                    .any { it.contains("1.28638 degrees south, 36.81722 degrees east, within 8 metres") }
            },
        ).assertExists()
        // Through the click action rather than an injected touch: an injected touch here made
        // CategoryPickerNoteTest's typed note come back empty when it ran later in the same JVM.
        compose.onNodeWithText("Open in Maps").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, opened)
    }

    @Test
    fun `forgetting asks first, and cannot be asked with nothing saved`() {
        var forgot = 0
        var ui by mutableStateOf(PlacesUi(enabled = true, foreground = true, precise = true, background = true, saved = 3))
        show { PlacesScreen(ui, PlacesActions(onForget = { forgot++ }), onBack = {}) }
        compose.onNodeWithText("Forget all locations").performScrollTo().performClick()
        compose.onNodeWithText("Forget every saved spot?").assertExists()
        compose.onNodeWithText("Keep them").performClick()
        assertEquals(0, forgot)
        compose.onNodeWithText("Forget all locations").performScrollTo().performClick()
        compose.onNodeWithText("Forget all").performClick()
        assertEquals(1, forgot)
        ui = ui.copy(saved = 0)
        compose.onNodeWithText("Forget all locations").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun `the steps show only once places are on, and turning on goes through the toggle`() {
        val toggles = mutableListOf<Boolean>()
        var ui by mutableStateOf(PlacesUi())
        show { PlacesScreen(ui, PlacesActions(onToggle = { toggles += it }), onBack = {}) }
        compose.onNodeWithText("Two quick steps").assertDoesNotExist()
        compose.onNodeWithText("Note where I pay").performClick()
        assertEquals(listOf(true), toggles)
        ui = PlacesUi(enabled = true, foreground = true, precise = true)
        compose.onNodeWithText("Two quick steps").assertExists()
        compose.onNodeWithText("choose “Allow all the time”", substring = true).assertExists()
    }
}
