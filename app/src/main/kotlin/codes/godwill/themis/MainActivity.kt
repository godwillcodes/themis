package codes.godwill.themis

import android.Manifest
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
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
import androidx.lifecycle.lifecycleScope
import androidx.work.ExistingWorkPolicy
import codes.godwill.themis.data.DeepLink
import codes.godwill.themis.data.GraphOwner
import codes.godwill.themis.data.settings.SmsAccess
import codes.godwill.themis.data.settings.SmsPermissionTracker
import codes.godwill.themis.ingest.ScanScheduler
import codes.godwill.themis.ingest.ScanTrigger
import codes.godwill.themis.notify.AndroidPromptPoster
import codes.godwill.themis.ui.ThemisApp
import codes.godwill.themis.ui.model.PermissionState
import codes.godwill.themis.ui.state.RepositoryMeaningSource
import codes.godwill.themis.ui.state.ThemisViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The one activity. Draws edge to edge and renders [ThemisApp] with state built from the
 * repository's flows. Owns the SMS permission request: the onboarding shows while it is missing,
 * and a scan is scheduled as soon as it is granted.
 *
 * The debug (".dev") build never asks for SMS access (its manifest has no SMS permission), so it
 * skips the permission step and shows the app over its own database.
 *
 * Also opens what a notification asked for (the category picker for a prompt, by its opaque
 * token, or the insights), through [codes.godwill.themis.data.DeepLinks], which the view model
 * watches; on Android 13 and later asks once for the notification permission after the first
 * scan, with a plain explanation; and runs the system's file pickers for the label backup.
 */
class MainActivity : ComponentActivity() {

    private val graph get() = (application as GraphOwner).graph

    private val model: ThemisViewModel by viewModels {
        ThemisViewModel.Factory(graph.repository, graph.ingestor.allowedSenders, meaning = RepositoryMeaningSource(graph.repository))
    }

    private val permission by lazy {
        SmsPermissionTracker(getSharedPreferences(SmsPermissionTracker.PREFS, MODE_PRIVATE))
    }

    /** Whether SMS access was granted when last checked, to notice it being granted. */
    private var granted = false

    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        // Either answer works: granted, prompts are posted; refused, they wait in the Unlabelled list.
        model.refreshNotifications()
    }

    /** "Back up labels": where to save the file. The passphrase is already with the view model. */
    private val createBackup = registerForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_MIME)) { uri ->
        model.backupFileChosen(applicationContext.contentResolver, uri)
    }

    /** "Restore labels": which file. The passphrase is asked next. */
    private val openBackup = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        model.restoreFileChosen(uri)
    }

    /** The explanation is on screen, so it is not shown twice. */
    private var explainingNotifications = false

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
            val actions = remember {
                model.actions(
                    onAllowSms = ::askForSms,
                    onOpenSettings = ::openAppSettings,
                    onAllowNotifications = ::allowNotifications,
                    onCreateBackupFile = { launchSafely { createBackup.launch(getString(R.string.export_file_name)) } },
                    onOpenBackupFile = { launchSafely { openBackup.launch(arrayOf(BACKUP_MIME, "application/*", "*/*")) } },
                    resolver = { applicationContext.contentResolver },
                )
            }
            ThemisApp(state, actions)
        }
        // A recreated activity (a fold, a theme change) has already handled its intent.
        if (savedInstanceState == null) openFrom(intent)
        askForNotificationsAfterFirstScan()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openFrom(intent)
    }

    /** Turns a notification's intent into a deep link. A prompt's token is resolved here; an unknown token opens nothing. */
    private fun openFrom(intent: Intent?) {
        when (intent?.action) {
            AndroidPromptPoster.ACTION_LABEL -> {
                val token = intent.getStringExtra(AndroidPromptPoster.EXTRA_LABEL_TOKEN) ?: return
                val id = intent.getIntExtra(AndroidPromptPoster.EXTRA_NOTIFICATION_ID, Int.MIN_VALUE).takeIf { it != Int.MIN_VALUE }
                lifecycleScope.launch {
                    // A prompt whose entry is gone is taken away instead of opening an empty picker.
                    graph.repository.labelTarget(token, id)?.let { graph.deepLinks.open(DeepLink.Label(it)) }
                }
            }
            AndroidPromptPoster.ACTION_INSIGHTS -> graph.deepLinks.open(DeepLink.Insights)
        }
    }

    /**
     * Android 13 and later: once the first scan has finished, explains why the app would like to
     * post notifications and then shows Android's dialog. Asked once; "Not now" is remembered too,
     * and the setting stays in the system's app settings.
     */
    private fun askForNotificationsAfterFirstScan() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val settings = graph.notificationSettings ?: return
        if (settings.notificationPermissionAsked() || notificationsGranted()) return
        lifecycleScope.launch {
            graph.repository.scanStatus().first { it.lastSuccessAtMs != null || (!BuildConfig.READS_SMS && it.lastFinishedAtMs != null) }
            if (isFinishing || explainingNotifications || settings.notificationPermissionAsked() || notificationsGranted()) return@launch
            explainingNotifications = true
            AlertDialog.Builder(this@MainActivity)
                .setTitle(R.string.notify_permission_title)
                .setMessage(R.string.notify_permission_body)
                .setPositiveButton(R.string.notify_permission_allow) { _, _ ->
                    settings.markNotificationPermissionAsked()
                    requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                .setNegativeButton(R.string.notify_permission_not_now) { _, _ -> settings.markNotificationPermissionAsked() }
                .setOnDismissListener { explainingNotifications = false }
                .show()
        }
    }

    private fun notificationsGranted(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    override fun onResume() {
        super.onResume()
        // The owner may have allowed (or removed) SMS access or notifications in settings while away.
        refreshPermission()
        model.refreshNotifications()
    }

    /**
     * "Allow notifications" on the settings page. On Android 13 and later, Android's dialog while
     * it can still be shown; otherwise (refused twice, or an older Android with notifications
     * turned off) the app's notification settings, the only place left to turn them on.
     */
    private fun allowNotifications() {
        val canAsk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationsGranted() &&
            (graph.notificationSettings?.notificationPermissionAsked() != true ||
                shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))
        if (canAsk) {
            graph.notificationSettings?.markNotificationPermissionAsked()
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        launchSafely { startActivity(intent) }
    }

    /** A phone without a document picker or a settings screen for this: nothing happens rather than a crash. */
    private fun launchSafely(block: () -> Unit) {
        try {
            block()
        } catch (_: ActivityNotFoundException) {
        }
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

    private companion object {
        /** The backup is an opaque encrypted file; no registered type fits it better. */
        const val BACKUP_MIME = "application/octet-stream"
    }
}
