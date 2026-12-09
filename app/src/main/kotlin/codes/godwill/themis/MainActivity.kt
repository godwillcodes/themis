package codes.godwill.themis

import android.Manifest
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import android.graphics.Color
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import codes.godwill.themis.data.settings.AppearanceStore
import codes.godwill.themis.data.settings.NightModeSink
import codes.godwill.themis.ui.theme.Appearance
import codes.godwill.themis.ui.theme.LocalAppearance
import kotlinx.coroutines.runBlocking
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.work.ExistingWorkPolicy
import codes.godwill.themis.data.DeepLink
import codes.godwill.themis.data.GraphOwner
import codes.godwill.themis.data.settings.SmsAccess
import codes.godwill.themis.data.settings.SmsPermissionTracker
import codes.godwill.themis.digest.FlavorDigest
import codes.godwill.themis.digest.LocalDigest
import codes.godwill.themis.chat.FlavorChat
import codes.godwill.themis.chat.LocalChat
import codes.godwill.themis.places.DevicePlaces
import codes.godwill.themis.places.LocalPlaces
import codes.godwill.themis.ingest.ScanScheduler
import codes.godwill.themis.ingest.ScanTrigger
import codes.godwill.themis.lock.IncomingLink
import codes.godwill.themis.lock.IntentLinks
import codes.godwill.themis.lock.LockViewModel
import codes.godwill.themis.lock.PromptEnd
import codes.godwill.themis.lock.SavedLinks
import codes.godwill.themis.ui.LockGate
import codes.godwill.themis.notify.NotificationPrivacy
import codes.godwill.themis.notify.WeeklySummary
import codes.godwill.themis.ui.ThemisApp
import codes.godwill.themis.ui.screens.NotificationPermissionDialog
import codes.godwill.themis.ui.theme.ThemisTheme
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
 *
 * Runs the app lock: the content shows only while [codes.godwill.themis.lock.AppLockController]
 * is open, the system's unlock prompt (BiometricPrompt, a strong biometric or the screen lock's
 * PIN, pattern or password) opens it, and a notification's link waits behind the lock until
 * then (kept in the saved state as its opaque token, so it survives the process being killed in
 * the background). If the prompt keeps failing straight away, the lock screen also offers the
 * screen lock's own confirmation. While the lock is on, notifications hold back amounts and
 * names; turning it on or off posts the ones on show again. A FragmentActivity, because
 * BiometricPrompt hosts its state in a fragment.
 */
class MainActivity : FragmentActivity() {

    private val graph get() = (application as GraphOwner).graph

    private val model: ThemisViewModel by viewModels {
        ThemisViewModel.Factory(graph.repository, graph.ingestor.allowedSenders, meaning = RepositoryMeaningSource(graph.repository))
    }

    private val lockModel: LockViewModel by viewModels { LockViewModel.Factory(applicationContext) }
    internal val lock get() = lockModel.controller

    /** Whether notifications were held back when last checked, to notice the lock or the screen lock changing. */
    private var notificationsRedacted = false

    /**
     * The screen lock's own confirmation (KeyguardManager.createConfirmDeviceCredentialIntent),
     * offered when the system's prompt keeps failing straight away. RESULT_OK means confirmed.
     */
    private val confirmCredential = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        lock.fallbackEnded(result.resultCode == RESULT_OK)?.let(::open)
    }

    /** Made in every onCreate, so a prompt that outlives a fold reports to the new activity. */
    private lateinit var unlockPrompt: BiometricPrompt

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

    /**
     * The notification-permission explanation is due. Drawn by Compose inside the lock gate, so
     * it is never over the lock screen: locked, it is not composed at all, and it comes back once
     * the app is unlocked.
     */
    internal var explainingNotifications by mutableStateOf(false)

    private val requestSms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        // A dismissed dialog comes back empty and is not a refusal (see SmsPermissionTracker).
        permission.onResult(results, rationaleDue())
        refreshPermission()
    }

    /** Light or dark, skin and "Match my wallpaper" (Settings, Look and feel). Holds nothing private. */
    private val appearanceStore by lazy { AppearanceStore.forDevice(applicationContext) }
    private val nightMode by lazy { NightModeSink.of(applicationContext) }
    private var appearance by mutableStateOf(Appearance())

    /** "Where you paid": its permission requests and the app-open catch-up. Made in onCreate, before the activity starts. */
    private lateinit var places: DevicePlaces

    override fun onCreate(savedInstanceState: Bundle?) {
        // The animated splash (the scales settling), then the app's own theme (core-splashscreen).
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Read once before the first frame, so a chosen skin never flashes the default (a small
        // preferences file); then followed for changes.
        appearance = runBlocking { appearanceStore.current() }
        lifecycleScope.launch { appearanceStore.appearance.collect { appearance = it } }
        SecureWindow.apply(this)
        // With the lock on, Overview never shows the unlocked screen, even though screenshots are allowed.
        lifecycleScope.launch { lock.settings.collect { SecureWindow.followLock(this@MainActivity, it.enabled) } }
        places = DevicePlaces(this, graph)
        notificationsRedacted = NotificationPrivacy.redact(this)
        unlockPrompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    lock.unlockSucceeded()?.let(::open)
                }

                // The error text is the system's and is never shown or kept; the code decides.
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    lock.promptEnded(PromptEnd.of(errorCode))?.let(::open)
                }

                // A finger not recognised: the prompt stays up and says so itself.
            },
        )
        // Already granted at start: the scan on app open covers it.
        granted = smsGranted()
        refreshPermission()
        setContent {
            // Collected while stopped too, so the lock decided in onStart is drawn in the first frame back.
            val lockState by lock.state.collectAsState()
            val lockSettings by lock.settings.collectAsStateWithLifecycle()
            val state by model.state.collectAsStateWithLifecycle()
            val actions = remember {
                model.actions(
                    onAllowSms = ::askForSms,
                    onOpenSettings = ::openAppSettings,
                    onAllowNotifications = ::allowNotifications,
                    onCreateBackupFile = { launchSafely { createBackup.launch(getString(R.string.export_file_name)) } },
                    onOpenBackupFile = { launchSafely { openBackup.launch(arrayOf(BACKUP_MIME, "application/*", "*/*")) } },
                    resolver = { applicationContext.contentResolver },
                    onAppLock = { on ->
                        lock.setEnabled(on)?.let(::open)
                        notificationsFollowLock()
                    },
                    onLockDelay = lock::setDelay,
                    onOpenSecuritySettings = ::openSecuritySettings,
                    onThemeMode = { mode ->
                        appearance = appearance.copy(mode = mode)
                        lifecycleScope.launch { appearanceStore.setMode(mode) }
                        nightMode.apply(mode)
                    },
                    onSkin = { skin ->
                        appearance = appearance.copy(skin = skin)
                        lifecycleScope.launch { appearanceStore.setSkin(skin) }
                    },
                    onMatchWallpaper = { on ->
                        appearance = appearance.copy(matchWallpaper = on)
                        lifecycleScope.launch { appearanceStore.setMatchWallpaper(on) }
                    },
                )
            }
            // The system bars' icons follow the app's own light or dark, not only the phone's.
            val dark = appearance.mode.isDark(isSystemInDarkTheme())
            LaunchedEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                )
            }
            CompositionLocalProvider(LocalAppearance provides appearance) {
                LockGate(
                    lockState,
                    onUnlock = ::showUnlockPrompt,
                    onNoScreenLockExplained = lock::noScreenLockExplained,
                    onOpenSecuritySettings = ::openSecuritySettings,
                    onUseScreenLock = ::showScreenLockConfirmation,
                ) {
                    // The connected build's AI digest and chat, behind the lock; the offline build's are NoDigest and
                    // NoChat, which show nothing (and the first call removes what a connected build left behind).
                    CompositionLocalProvider(
                        LocalDigest provides FlavorDigest.feature(application),
                        LocalChat provides FlavorChat.feature(application),
                        LocalPlaces provides places,
                    ) {
                        ThemisApp(state.copy(settings = state.settings.copy(lock = lockSettings, appearance = appearance)), actions)
                    }
                    if (explainingNotifications) {
                        ThemisTheme {
                            NotificationPermissionDialog(
                                onAllow = {
                                    explainingNotifications = false
                                    graph.notificationSettings?.markNotificationPermissionAsked()
                                    requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                                },
                                onNotNow = {
                                    explainingNotifications = false
                                    graph.notificationSettings?.markNotificationPermissionAsked()
                                },
                                // Dismissed without an answer: asked again on a later start.
                                onDismiss = { explainingNotifications = false },
                            )
                        }
                    }
                }
            }
        }
        if (savedInstanceState == null) {
            openFrom(intent)
        } else {
            // A recreated activity has already handled its intent. After the process was killed
            // the new lock starts locked with nothing waiting: the saved link waits again.
            lock.restorePending(SavedLinks.restore(savedInstanceState))?.let(::open)
        }
        askForNotificationsAfterFirstScan()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        SavedLinks.save(lock.pendingLink, outState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // A notification tap can deliver its intent before onStart: the time away is settled
        // first, so a link that arrives after a long absence waits behind the lock.
        lock.foreground()?.let(::open)
        openFrom(intent)
    }

    override fun onStart() {
        super.onStart()
        lock.foreground()?.let(::open)
    }

    override fun onStop() {
        super.onStop()
        // A fold, an unfold or a rotation recreates the activity; that is not leaving the app.
        if (!isChangingConfigurations) lock.background()
    }

    /** A notification's intent, held behind the lock until it opens. */
    private fun openFrom(intent: Intent?) {
        IntentLinks.from(intent)?.let { link -> lock.offer(link)?.let(::open) }
    }

    /** Delivers a link once the app is open. A prompt's token is resolved here; an unknown token opens nothing. */
    private fun open(link: IncomingLink) {
        when (link) {
            is IncomingLink.Label -> lifecycleScope.launch {
                // A prompt whose entry is gone is taken away instead of opening an empty picker.
                graph.repository.labelTarget(link.token, link.notificationId)?.let { graph.deepLinks.open(DeepLink.Label(it)) }
            }
            IncomingLink.Insights -> graph.deepLinks.open(DeepLink.Insights)
            IncomingLink.Unlabelled -> graph.deepLinks.open(DeepLink.Unlabelled)
            IncomingLink.Today -> graph.deepLinks.open(DeepLink.Today)
            is IncomingLink.Day -> graph.deepLinks.open(DeepLink.Day(java.time.LocalDate.ofEpochDay(link.epochDay)))
            is IncomingLink.Balance -> codes.godwill.themis.core.Provider.entries.firstOrNull { it.name == link.account }
                ?.let {
                    // "Not quite": the owner gives the figure in the app, so the question is answered.
                    codes.godwill.themis.notify.BalanceCheckNotice.cancel(this, it)
                    graph.deepLinks.open(DeepLink.Balance(it))
                }
            IncomingLink.Summaries -> {
                FlavorDigest.openSummaries()
                graph.deepLinks.open(DeepLink.Digest)
            }
            IncomingLink.Coach -> {
                codes.godwill.themis.chat.FlavorChat.openCoach()
                graph.deepLinks.open(DeepLink.Chat)
            }
        }
    }

    /**
     * The system's unlock prompt: a strong biometric (the fingerprint sensor on the Pixel) or the
     * screen lock's PIN, pattern or password. With the screen lock allowed there is no cancel
     * button of the app's own, and a sensor lockout falls back to the PIN.
     */
    private fun showUnlockPrompt() {
        if (lock.isOpen || isFinishing) return
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(getString(R.string.lock_prompt_title))
            .setSubtitle(getString(R.string.lock_prompt_subtitle))
            .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
            .setConfirmationRequired(false)
            .build()
        lock.promptShown()
        unlockPrompt.authenticate(info)
    }

    /**
     * The screen lock's own confirmation, for when the system's prompt keeps failing straight
     * away (KeyguardManager.createConfirmDeviceCredentialIntent: deprecated since Android 10 in
     * favour of BiometricPrompt, which is what is failing here, and still supported). It returns
     * null when the phone has no screen lock; that is handed to the lock as "nothing to check",
     * which opens only if the phone agrees.
     */
    @Suppress("DEPRECATION")
    private fun showScreenLockConfirmation() {
        if (lock.isOpen) return
        val intent = getSystemService(KeyguardManager::class.java)
            ?.createConfirmDeviceCredentialIntent(getString(R.string.lock_prompt_title), getString(R.string.lock_prompt_fallback_description))
        if (intent == null) {
            lock.promptEnded(PromptEnd.NO_CREDENTIAL)?.let(::open)
            return
        }
        lock.fallbackShown()
        try {
            confirmCredential.launch(intent)
        } catch (_: ActivityNotFoundException) {
            lock.fallbackEnded(confirmed = false)
        }
    }

    /**
     * Notifications follow the app lock: when it (or the phone's screen lock) changed, the
     * prompts on show are posted again, redacted or in full, and a weekly summary, daily update,
     * coach reading or balance question on show loses its figures (and the balance question its
     * Right button).
     */
    private fun notificationsFollowLock() {
        val redact = NotificationPrivacy.redact(this)
        if (redact == notificationsRedacted) return
        notificationsRedacted = redact
        val app = applicationContext
        lifecycleScope.launch {
            graph.prompts?.repost()
            WeeklySummary.redactShown(app, redact)
            codes.godwill.themis.notify.DailyUpdateNotice.redactShown(app, redact)
            codes.godwill.themis.notify.BalanceCheckNotice.redactShown(app, redact)
            codes.godwill.themis.chat.FlavorChat.redactShown(app, redact)
        }
    }

    /**
     * Where a screen lock is set: Android's enrolment screen for a strong biometric or a screen
     * lock (Android 11 and later), or the security settings if a phone does not offer it.
     */
    private fun openSecuritySettings() {
        val enrol = Intent(Settings.ACTION_BIOMETRIC_ENROLL)
            .putExtra(Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED, BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
        try {
            startActivity(enrol)
        } catch (_: ActivityNotFoundException) {
            launchSafely { startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }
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
            // Shown inside the lock gate, so never over the lock screen, now or after it locks again.
            if (isFinishing || settings.notificationPermissionAsked() || notificationsGranted()) return@launch
            explainingNotifications = true
        }
    }

    private fun notificationsGranted(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    override fun onResume() {
        super.onResume()
        // The owner may have set or removed a screen lock while away.
        lock.refreshDevice()
        notificationsFollowLock()
        if (lock.shouldAutoPrompt) showUnlockPrompt()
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
