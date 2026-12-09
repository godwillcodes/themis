package codes.godwill.themis.places

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.location.LocationRequest
import android.os.CancellationSignal
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/**
 * The platform's own location service (android.location.LocationManager), with no Google Play
 * services: [LocationManager.getCurrentLocation] with a [LocationRequest] (API 31, minSdk is 31)
 * asks a provider for one fresh fix at high accuracy and gives up after the request's duration.
 * Its documentation promises it never returns a fix older than a few seconds, and warns that
 * apps in the background are throttled, which is why a capture runs in a short foreground
 * service (see [PlaceCaptureService]).
 */
class AndroidLocationSource(private val context: Context) : LocationSource {
    private val manager: LocationManager? = context.getSystemService(LocationManager::class.java)

    override fun permitted(): Boolean = PlaceAccess.foreground(context)

    override fun providers(): List<String> {
        val m = manager ?: return emptyList()
        if (!m.isLocationEnabled) return emptyList()
        return ORDER.filter { p -> runCatching { m.hasProvider(p) && m.isProviderEnabled(p) }.getOrDefault(false) }
    }

    override suspend fun current(provider: String, timeoutMs: Long): Fix? {
        val m = manager ?: return null
        val request = LocationRequest.Builder(0L)
            .setQuality(LocationRequest.QUALITY_HIGH_ACCURACY)
            .setDurationMillis(timeoutMs)
            .build()
        return suspendCancellableCoroutine { continuation ->
            val cancel = CancellationSignal()
            continuation.invokeOnCancellation { runCatching { cancel.cancel() } }
            try {
                m.getCurrentLocation(provider, request, cancel, EXECUTOR) { location ->
                    if (continuation.isActive) continuation.resume(location?.toFix())
                }
            } catch (_: SecurityException) {
                // The permission was taken away between the check and the call.
                if (continuation.isActive) continuation.resume(null)
            } catch (_: IllegalArgumentException) {
                // The provider went away.
                if (continuation.isActive) continuation.resume(null)
            }
        }
    }

    override fun lastKnown(provider: String): Fix? = try {
        manager?.getLastKnownLocation(provider)?.toFix()
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    override fun elapsedNowMs(): Long = SystemClock.elapsedRealtime()

    private fun Location.toFix(): Fix? {
        if (latitude.isNaN() || longitude.isNaN()) return null
        return Fix(
            latitude = latitude,
            longitude = longitude,
            accuracyM = if (hasAccuracy()) accuracy else null,
            provider = provider ?: "unknown",
            timeMs = time,
            elapsedMs = elapsedRealtimeNanos / 1_000_000,
        )
    }

    private companion object {
        /** Satellites first: the most accurate. The fused provider (API 31) and the network one are faster indoors. */
        val ORDER = listOf(LocationManager.GPS_PROVIDER, LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER)
        val EXECUTOR = Executors.newSingleThreadExecutor()
    }
}

/** What the phone allows for places right now. */
object PlaceAccess {
    /** Precise or approximate location while the app is in use. */
    fun foreground(context: Context): Boolean = granted(context, Manifest.permission.ACCESS_FINE_LOCATION) || granted(context, Manifest.permission.ACCESS_COARSE_LOCATION)

    fun precise(context: Context): Boolean = granted(context, Manifest.permission.ACCESS_FINE_LOCATION)

    /** "Allow all the time": needed to take a fix when a text arrives with the app closed. */
    fun background(context: Context): Boolean = foreground(context) && granted(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION)

    /** The phone's own location switch. */
    fun locationOn(context: Context): Boolean =
        runCatching { context.getSystemService(LocationManager::class.java)?.isLocationEnabled == true }.getOrDefault(false)

    private fun granted(context: Context, permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
}

/**
 * The owner's switch for places. Off until the owner turns it on. A small preferences file,
 * excluded from backup like every file of the app (allowBackup is false and the extraction rules
 * exclude everything).
 */
class PlaceSettings private constructor(private val prefs: SharedPreferences) {
    private val state = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, false))
    val enabled: StateFlow<Boolean> = state.asStateFlow()

    fun setEnabled(on: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, on).apply()
        state.value = on
    }

    companion object {
        const val PREFS = "places"
        private const val KEY_ENABLED = "enabled"

        @Volatile private var instance: PlaceSettings? = null

        /** One per process, so the screen and the receiver see the same switch. */
        fun forDevice(context: Context): PlaceSettings = instance ?: synchronized(this) {
            instance ?: PlaceSettings(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)).also { instance = it }
        }
    }
}
