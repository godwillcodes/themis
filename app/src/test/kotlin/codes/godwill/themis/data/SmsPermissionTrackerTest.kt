package codes.godwill.themis.data

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.data.settings.SmsAccess
import codes.godwill.themis.data.settings.SmsPermissionStatus
import codes.godwill.themis.data.settings.SmsPermissionTracker
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * The SMS permission request as Android answers it, through the real result contract: a
 * dismissed dialog, a refusal, a refusal Android gives by itself, and a grant.
 */
@RunWith(AndroidJUnit4::class)
class SmsPermissionTrackerTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = context.getSharedPreferences("test-${System.nanoTime()}", Context.MODE_PRIVATE)
    private var now = 1_000_000L
    private val tracker = SmsPermissionTracker(prefs) { now }
    private val contract = ActivityResultContracts.RequestMultiplePermissions()
    private val asked = arrayOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)

    /** The result as the contract parses it from what Android sends back. */
    private fun answer(granted: Boolean?): Map<String, Boolean> = if (granted == null) {
        contract.parseResult(Activity.RESULT_CANCELED, null) // dismissed: Android sends no permissions back
    } else {
        val code = if (granted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
        contract.parseResult(
            Activity.RESULT_OK,
            Intent()
                .putExtra(ActivityResultContracts.RequestMultiplePermissions.EXTRA_PERMISSIONS, asked)
                .putExtra(ActivityResultContracts.RequestMultiplePermissions.EXTRA_PERMISSION_GRANT_RESULTS, intArrayOf(code, code)),
        )
    }

    /** One request: launched, answered after [tookMs], with whether a rationale is due afterwards. */
    private fun request(granted: Boolean?, tookMs: Long, rationaleAfter: Boolean) {
        tracker.onLaunch()
        now += tookMs
        tracker.onResult(answer(granted), rationaleAfter)
    }

    @Test
    fun `a dismissed dialog is not a refusal`() {
        request(granted = null, tookMs = 3_000, rationaleAfter = false)
        val status = tracker.status(granted = false, rationaleDue = false)
        assertNotEquals(SmsAccess.DENIED_PERMANENTLY, status.access)
        assertEquals(SmsAccess.NOT_ASKED, status.access)
    }

    @Test
    fun `a first refusal is DENIED, a second one is permanent but still offers the dialog until Android refuses by itself`() {
        request(granted = false, tookMs = 3_000, rationaleAfter = true)
        assertEquals(SmsPermissionStatus(SmsAccess.DENIED), tracker.status(granted = false, rationaleDue = true))

        // Refused again, or a dismissal that Android reported as a denial: no rationale is due.
        request(granted = false, tookMs = 3_000, rationaleAfter = false)
        assertEquals(SmsPermissionStatus(SmsAccess.DENIED_PERMANENTLY, permanentConfirmed = false), tracker.status(false, false))

        // Allow again: a dialog showed and the owner took their time. Still not confirmed.
        request(granted = false, tookMs = 2_000, rationaleAfter = false)
        assertEquals(false, tracker.status(false, false).permanentConfirmed)

        // Allow again: Android answered at once, showing nothing. Only settings can grant it now.
        request(granted = false, tookMs = 40, rationaleAfter = false)
        assertEquals(SmsPermissionStatus(SmsAccess.DENIED_PERMANENTLY, permanentConfirmed = true), tracker.status(false, false))
    }

    @Test
    fun `being granted clears what was recorded`() {
        request(granted = false, tookMs = 3_000, rationaleAfter = false)
        request(granted = false, tookMs = 10, rationaleAfter = false)
        assertEquals(true, tracker.status(false, false).permanentConfirmed)
        assertEquals(SmsAccess.GRANTED, tracker.status(granted = true, rationaleDue = false).access)
        // Revoked later in settings: Android shows its dialog again, and so does the app.
        assertEquals(SmsPermissionStatus(SmsAccess.NOT_ASKED), tracker.status(granted = false, rationaleDue = false))
    }

    @Test
    fun `a grant from the dialog records no refusal`() {
        request(granted = true, tookMs = 1_000, rationaleAfter = false)
        assertEquals(SmsAccess.NOT_ASKED, tracker.status(granted = false, rationaleDue = false).access)
    }
}
