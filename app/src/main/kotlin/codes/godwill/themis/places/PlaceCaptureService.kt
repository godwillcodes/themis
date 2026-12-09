package codes.godwill.themis.places

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.SystemClock
import android.provider.Telephony
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import codes.godwill.themis.R
import codes.godwill.themis.core.RawMessage
import codes.godwill.themis.data.GraphOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Where a place capture starts when a text arrives (called by the SMS receiver).
 *
 * Why a foreground service: apps in the background get location only a few times an hour, and
 * LocationManager.getCurrentLocation's documentation says background callers often get no fix.
 * A foreground service of type "location" makes the app foreground for those seconds, so a fresh
 * fix comes at full accuracy. Starting one from the background is refused on Android 12 and later,
 * except in listed cases; Android's own SMS dispatcher (InboundSmsHandler, AOSP telephony) puts the
 * receiving app on the temporary allowlist with TEMPORARY_ALLOWLIST_TYPE_FOREGROUND_SERVICE_ALLOWED
 * (reason REASON_EVENT_SMS) for exactly this. From Android 14 a location service started from the
 * background must also hold location "all the time" (ACCESS_BACKGROUND_LOCATION), or creating it
 * throws: so the service is used only then.
 *
 * Every path is a fallback for the one before: the service; if the system refuses it, a short
 * capture inside the receiver's own time (an SMS broadcast is a foreground broadcast, so the
 * receiver has 10 seconds); without "all the time", only a note that a text arrived, which the
 * app fills if it is opened within a few minutes. Never a guess.
 */
object PlaceTrigger {

    fun onSms(context: Context, intent: Intent, goAsync: () -> BroadcastReceiver.PendingResult) {
        // The receiver's 10 seconds started before this call: everything below fits well inside them.
        val deadline = SystemClock.uptimeMillis() + RECEIVER_DEADLINE_MS
        val app = context.applicationContext
        if (!PlaceSettings.forDevice(app).enabled.value) return
        if (!PlaceAccess.foreground(app)) return
        val graph = (app as? GraphOwner)?.graph ?: return
        if (!fromAllowedSender(intent, graph.ingestor.allowedSenders)) return
        val heardAt = System.currentTimeMillis()
        // Whatever happens next, a fix that matches no payment is deleted about ten minutes from now.
        runCatching { PlaceCleanup.schedule(app) }
        // With location switched off the service could only fail; the text is noted for the app-open catch-up instead.
        if (PlaceAccess.background(app) && PlaceAccess.locationOn(app)) {
            val started = try {
                app.startForegroundService(Intent(app, PlaceCaptureService::class.java).putExtra(EXTRA_HEARD_AT, heardAt))
                true
            } catch (_: Exception) {
                // ForegroundServiceStartNotAllowedException, or a SecurityException: capture here instead.
                false
            }
            if (started) return
        }
        // No service: note the text, and try a quick fix within the receiver's time if allowed.
        val pending = goAsync()
        val tryNow = PlaceAccess.background(app)
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull((deadline - SystemClock.uptimeMillis()).coerceAtLeast(0)) {
                    val store = graph.places
                    val id = store.heard(heardAt) ?: return@withTimeoutOrNull
                    if (tryNow) {
                        val budget = (deadline - SystemClock.uptimeMillis() - STORE_MARGIN_MS).coerceAtMost(PlaceCapture.RECEIVER_BUDGET_MS)
                        if (budget > 0) store.fill(listOf(id), PlaceCapture.capture(AndroidLocationSource(app), budgetMs = budget))
                    }
                }
            } catch (_: Exception) {
            } finally {
                pending.finish()
            }
        }
    }

    /**
     * Whether the broadcast's sender is one Themis reads. Android decodes the whole message in
     * memory, but only the sender's address is compared, so a personal text never sets off a fix.
     */
    internal fun fromAllowedSender(intent: Intent, allowed: Set<String>): Boolean = try {
        Telephony.Sms.Intents.getMessagesFromIntent(intent).orEmpty().any { message ->
            message?.originatingAddress?.let { RawMessage.normaliseSender(it) in allowed } == true
        }
    } catch (_: Exception) {
        false
    }

    const val EXTRA_HEARD_AT = "heard_at"

    /** From the start of [onSms] to the receiver's finish: 7 of the broadcast's 10 seconds. */
    internal const val RECEIVER_DEADLINE_MS = 7_000L

    /** Kept free after a fix for writing it. */
    private const val STORE_MARGIN_MS = 1_000L
}

/**
 * A few seconds in the foreground to take one location fix for a payment, then gone. Its
 * notification is hidden on the lock screen and never shows a place.
 */
class PlaceCaptureService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    /** Waiting rows the running capture's fix goes to. */
    private val waiting = mutableListOf<Long>()

    /** Starts whose waiting row is not written yet; the service stays while any is outstanding. */
    private var starting = 0
    private var lastStartId = 0
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Counted before going foreground, so a capture finishing on another thread right now
        // sees this start and does not stop the service under it.
        synchronized(lock) {
            starting++
            lastStartId = startId
        }
        if (!goForeground()) {
            synchronized(lock) { starting-- }
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val heardAt = intent?.getLongExtra(PlaceTrigger.EXTRA_HEARD_AT, 0L)?.takeIf { it > 0 } ?: System.currentTimeMillis()
        val store = (application as GraphOwner).graph.places
        scope.launch {
            val id = runCatching { store.heard(heardAt) }.getOrNull()
            synchronized(lock) {
                starting--
                if (id != null) waiting += id
            }
            startCapture()
        }
        return START_NOT_STICKY
    }

    /** One capture at a time; texts that arrive during it share the next one. Stops once nothing waits. */
    private fun startCapture() {
        synchronized(lock) {
            if (job?.isActive == true) return
            if (waiting.isEmpty()) {
                if (starting == 0) finish()
                return
            }
            val ids = waiting.toList().also { waiting.clear() }
            job = scope.launch {
                val store = (application as GraphOwner).graph.places
                try {
                    store.fill(ids, PlaceCapture.capture(AndroidLocationSource(applicationContext)))
                    store.link()
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                }
                synchronized(lock) { job = null }
                startCapture()
            }
        }
    }

    /** Called with [lock] held. stopSelf(id) does nothing if a newer start has come in since. */
    private fun finish() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf(lastStartId)
    }

    /**
     * Type "location" first. Should the system still refuse it, type "shortService" keeps the
     * promise startForegroundService made (a service that never goes foreground crashes the app);
     * the fix is then taken as a background one. False only if both are refused; Android then
     * ends the app, which the trigger makes unlikely by starting the service only with location
     * "all the time" granted and location switched on.
     */
    private fun goForeground(): Boolean {
        ensureChannel(this)
        val notification = notification(this)
        return try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            true
        } catch (_: Exception) {
            try {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE)
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    /** A short service that runs out of time (3 minutes) is stopped, as Android asks (Android 15 and later). */
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    /** The same on Android 14, which calls this form. */
    @Deprecated("Android 14 form; Android 15 calls onTimeout(startId, fgsType).")
    override fun onTimeout(startId: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL = "places"
        /** Reserved near the top of the id range, like the app's other fixed notifications: prompt ids count up from 1. */
        const val NOTIFICATION_ID = Int.MAX_VALUE - 5

        fun ensureChannel(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.places_channel), NotificationManager.IMPORTANCE_MIN).apply {
                    description = context.getString(R.string.places_channel_body)
                    lockscreenVisibility = Notification.VISIBILITY_SECRET
                    setShowBadge(false)
                },
            )
        }

        /** Says what is happening and nothing else: no amount, no name, no place. Hidden on the lock screen. */
        internal fun notification(context: Context): Notification =
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_label)
                .setContentTitle(context.getString(R.string.places_capturing_title))
                .setContentText(context.getString(R.string.places_capturing_body))
                .setVisibility(NotificationCompat.VISIBILITY_SECRET)
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setOngoing(true)
                .setSilent(true)
                .build()
    }
}
