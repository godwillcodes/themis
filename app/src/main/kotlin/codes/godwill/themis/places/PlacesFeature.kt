package codes.godwill.themis.places

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.places.PaymentPlaces
import codes.godwill.themis.data.AppGraph
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/** What the rest of the app knows about "Where you paid". The screens call these; [NoPlaces] draws nothing. */
interface PlacesFeature {
    /** The row in Settings that opens the page. */
    @Composable
    fun SettingsEntry(onOpen: () -> Unit)

    /** The page itself. */
    @Composable
    fun Page(onBack: () -> Unit)

    /** The place card on a transaction, if it has a place; nothing otherwise. */
    @Composable
    fun DetailCard(entryKey: String)
}

/** For previews, screenshots and tests: no places at all. */
object NoPlaces : PlacesFeature {
    @Composable override fun SettingsEntry(onOpen: () -> Unit) = Unit
    @Composable override fun Page(onBack: () -> Unit) = Unit
    @Composable override fun DetailCard(entryKey: String) = Unit
}

val LocalPlaces = staticCompositionLocalOf<PlacesFeature> { NoPlaces }

/**
 * The phone's places, owned by the activity: it asks for the permissions (only after the owner
 * turns places on and taps a step), reads them again whenever the app comes back, and, on every
 * start, takes a fix for a payment text heard in the last few minutes that the phone did not
 * allow to be located in the background. Created before the activity starts (it registers for
 * permission results).
 */
class DevicePlaces(private val activity: ComponentActivity, private val graph: AppGraph) : PlacesFeature {
    private val settings = PlaceSettings.forDevice(activity)
    private val access = MutableStateFlow(readAccess())

    private val askLocation = activity.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refresh()
        catchUp()
    }
    private val askAllTheTime = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }

    init {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = catchUp()
            override fun onResume(owner: LifecycleOwner) = refresh()
        })
    }

    private fun readAccess() = PlacesUi(
        foreground = PlaceAccess.foreground(activity),
        precise = PlaceAccess.precise(activity),
        background = PlaceAccess.background(activity),
        locationOn = PlaceAccess.locationOn(activity),
    )

    private fun refresh() {
        access.value = readAccess()
    }

    /** The app-open catch-up: texts heard in the last few minutes that have no fix yet get one now, marked as taken late. */
    private fun catchUp() {
        if (!settings.enabled.value || !PlaceAccess.foreground(activity)) return
        val store = graph.places
        // With "all the time" the service may still be taking a fix for the newest texts: leave those to it.
        val minAge = if (PlaceAccess.background(activity)) PlaceCapture.BUDGET_MS + SERVICE_SLACK_MS else 0L
        activity.lifecycleScope.launch {
            val ids = store.waitingForAppOpen(minAge)
            if (ids.isNotEmpty()) {
                store.fill(ids, PlaceCapture.capture(AndroidLocationSource(activity.applicationContext)), appOpen = true)
            }
            store.link()
        }
    }

    private val ui: Flow<PlacesUi> = combine(settings.enabled, access, graph.places.count()) { on, a, n -> a.copy(enabled = on, saved = n) }

    private val actions = PlacesActions(
        onToggle = { on ->
            settings.setEnabled(on)
            if (on) {
                if (!PlaceAccess.foreground(activity)) askForLocation()
            } else {
                runCatching { activity.stopService(Intent(activity, PlaceCaptureService::class.java)) }
                activity.lifecycleScope.launch { graph.places.dropPending() }
            }
        },
        onAllowLocation = ::askForLocation,
        onAllowAllTheTime = {
            // On Android 11 and later this opens the app's location page, where "Allow all the time" is one choice.
            runCatching { askAllTheTime.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }.onFailure { openAppSettings() }
        },
        onOpenAppSettings = ::openAppSettings,
        onOpenLocationSettings = { start(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
        onForget = { activity.lifecycleScope.launch { graph.places.forgetAll() } },
    )

    private fun askForLocation() {
        askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    private fun openAppSettings() {
        start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null)))
    }

    private fun start(intent: Intent): Boolean = try {
        activity.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    @Composable
    override fun SettingsEntry(onOpen: () -> Unit) {
        val state by ui.collectAsStateWithLifecycle(PlacesUi(enabled = settings.enabled.value))
        PlacesEntry(state, onOpen)
    }

    @Composable
    override fun Page(onBack: () -> Unit) {
        val state by ui.collectAsStateWithLifecycle(PlacesUi(enabled = settings.enabled.value))
        PlacesScreen(state, actions, onBack)
    }

    @Composable
    override fun DetailCard(entryKey: String) {
        val flow = remember(entryKey) {
            val key = runCatching { TransactionKey.restore(entryKey) }.getOrNull()
            if (key == null) {
                flowOf(null)
            } else {
                combine(graph.repository.entry(key), graph.places.places()) { view, places ->
                    view?.let { PaymentPlaces.of(it.entry, places) }?.let(PaymentPlaceUi::of)
                }
            }
        }
        val place by flow.collectAsStateWithLifecycle(null)
        var mapsMissing by remember(entryKey) { mutableStateOf(false) }
        place?.let { p ->
            PaymentPlaceCard(
                p,
                onOpenMaps = { mapsMissing = !start(Intent(Intent.ACTION_VIEW, Uri.parse(PlaceFormat.geoUri(p.latitude, p.longitude)))) },
                mapsMissing = mapsMissing,
            )
        }
    }

    private companion object {
        /** Time for the service to start and write its fix after its own budget. */
        const val SERVICE_SLACK_MS = 15_000L
    }
}
