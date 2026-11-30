package codes.godwill.themis

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.ExistingWorkPolicy
import codes.godwill.themis.data.GraphOwner
import codes.godwill.themis.data.settings.SmsAccess
import codes.godwill.themis.data.settings.SmsPermissionTracker
import codes.godwill.themis.ingest.ScanScheduler
import codes.godwill.themis.ingest.ScanTrigger
import codes.godwill.themis.ui.ThemisApp
import codes.godwill.themis.ui.model.PermissionState
import codes.godwill.themis.ui.state.ThemisViewModel

/**
 * The one activity. Draws edge to edge and renders [ThemisApp] with state built from the
 * repository's flows. Owns the SMS permission request: the onboarding shows while it is missing,
 * and a scan is scheduled as soon as it is granted.
 *
 * The debug (".dev") build never asks for SMS access (its manifest has no SMS permission), so it
 * skips the permission step and shows the app over its own database.
 */
class MainActivity : ComponentActivity() {

    private val graph get() = (application as GraphOwner).graph

    private val model: ThemisViewModel by viewModels {
        ThemisViewModel.Factory(graph.repository, graph.ingestor.allowedSenders)
    }

    private val permission by lazy {
        SmsPermissionTracker(getSharedPreferences(SmsPermissionTracker.PREFS, MODE_PRIVATE))
    }

    /** Whether SMS access was granted when last checked, to notice it being granted. */
    private var granted = false

    private val requestSms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        // A dismissed dialog comes back empty and is not a refusal (see SmsPermissionTracker).
        permission.onResult(results, rationaleDue())
        refreshPermission()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        SecureWindow.apply(this)
        // Already granted at start: the scan on app open covers it.
        granted = smsGranted()
        refreshPermission()
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            val actions = remember { model.actions(onAllowSms = ::askForSms, onOpenSettings = ::openAppSettings) }
            ThemisApp(state, actions)
        }
    }

    override fun onResume() {
        super.onResume()
        // The owner may have allowed (or removed) SMS access in settings while away.
        refreshPermission()
    }

    private fun smsGranted(): Boolean = !BuildConfig.READS_SMS ||
        checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    /**
     * Tells the screens where the permission stands. When it has just been granted (from the
     * dialog or from settings), schedules the first scan; the scan on app open ran without it.
     */
    private fun refreshPermission() {
        val now = smsGranted()
        if (now && !granted && BuildConfig.READS_SMS) {
            ScanScheduler.now(this, ScanTrigger.FIRST_RUN, ExistingWorkPolicy.APPEND_OR_REPLACE)
        }
        granted = now
        // After one refusal Android still shows its dialog and says a rationale is due; after a
        // second it shows nothing, and only settings can grant it. DENIED_PERMANENTLY still offers
        // Allow, because a dismissed dialog on Android 11 and later can look the same.
        val status = permission.status(now, rationaleDue())
        model.setPermission(
            when (status.access) {
                SmsAccess.GRANTED -> PermissionState.GRANTED
                SmsAccess.NOT_ASKED -> PermissionState.NOT_ASKED
                SmsAccess.DENIED -> PermissionState.DENIED
                SmsAccess.DENIED_PERMANENTLY -> PermissionState.DENIED_PERMANENTLY
            },
        )
    }

    private fun rationaleDue(): Boolean = shouldShowRequestPermissionRationale(Manifest.permission.READ_SMS)

    /**
     * Shows Android's dialog. Once Android has answered a request by itself, without a dialog,
     * only settings can grant access, so Allow opens settings instead of doing nothing.
     */
    private fun askForSms() {
        if (permission.status(smsGranted(), rationaleDue()).permanentConfirmed) {
            openAppSettings()
            return
        }
        permission.onLaunch()
        requestSms.launch(arrayOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS))
    }

    private fun openAppSettings() {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }
}
