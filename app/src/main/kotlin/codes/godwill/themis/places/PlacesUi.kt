package codes.godwill.themis.places

import android.content.res.Resources
import codes.godwill.themis.R
import codes.godwill.themis.core.places.PaymentPlace
import codes.godwill.themis.core.places.PlaceSource
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Where the owner stands with places, in the order the page resolves them. */
enum class PlacesStatus { OFF, NEEDS_LOCATION, LOCATION_OFF, NEEDS_ALL_THE_TIME, READY }

/** The "Where you paid" page's state. Holds no place. */
data class PlacesUi(
    val enabled: Boolean = false,
    /** Location while in use (precise or approximate). */
    val foreground: Boolean = false,
    val precise: Boolean = false,
    /** "Allow all the time". */
    val background: Boolean = false,
    /** The phone's own location switch. */
    val locationOn: Boolean = true,
    /** How many payments have a place. */
    val saved: Int = 0,
) {
    val status: PlacesStatus
        get() = when {
            !enabled -> PlacesStatus.OFF
            !foreground -> PlacesStatus.NEEDS_LOCATION
            !locationOn -> PlacesStatus.LOCATION_OFF
            !background -> PlacesStatus.NEEDS_ALL_THE_TIME
            else -> PlacesStatus.READY
        }
}

/** What the page can do. Every default does nothing, for previews and screenshots. */
data class PlacesActions(
    val onToggle: (Boolean) -> Unit = {},
    val onAllowLocation: () -> Unit = {},
    val onAllowAllTheTime: () -> Unit = {},
    val onOpenAppSettings: () -> Unit = {},
    val onOpenLocationSettings: () -> Unit = {},
    val onForget: () -> Unit = {},
)

/** A payment's place as the transaction screen shows it. Private, so [toString] prints none. */
data class PaymentPlaceUi(
    val latitude: Double,
    val longitude: Double,
    val accuracyM: Float?,
    val provider: String,
    val offsetMs: Long,
    val source: PlaceSource,
) {
    override fun toString(): String = "PaymentPlaceUi(hidden)"

    companion object {
        fun of(place: PaymentPlace) = PaymentPlaceUi(place.latitude, place.longitude, place.accuracyM, place.provider, place.offsetMs, place.source)
    }
}

/** Words and numbers for a place. Pure, so every rule is tested. Decimal points are always "." (coordinates are not money). */
object PlaceFormat {
    /** Five decimals: about a metre at the equator, finer than any phone fix. */
    fun degrees(value: Double): String = String.format(Locale.US, "%.5f", abs(value))

    fun coordinates(r: Resources, lat: Double, lon: Double): String = r.getString(
        R.string.places_coordinates,
        degrees(lat), r.getString(if (lat < 0) R.string.places_south else R.string.places_north),
        degrees(lon), r.getString(if (lon < 0) R.string.places_west else R.string.places_east),
    )

    fun coordinatesSpoken(r: Resources, lat: Double, lon: Double): String = r.getString(
        R.string.places_coordinates_spoken,
        degrees(lat), r.getString(if (lat < 0) R.string.places_south_spoken else R.string.places_north_spoken),
        degrees(lon), r.getString(if (lon < 0) R.string.places_west_spoken else R.string.places_east_spoken),
    )

    /** "Within 8 m", "Within 1.2 km", or that the precision is unknown. Metres round up: never claims better than the phone did. */
    fun accuracy(r: Resources, accuracyM: Float?, spoken: Boolean = false): String {
        if (accuracyM == null || accuracyM.isNaN() || accuracyM < 0f) return r.getString(R.string.places_precision_unknown)
        val metres = kotlin.math.ceil(accuracyM.toDouble()).toInt().coerceAtLeast(1)
        return if (metres < 1000) {
            r.getString(if (spoken) R.string.places_within_m_spoken else R.string.places_within_m, metres)
        } else {
            r.getString(if (spoken) R.string.places_within_km_spoken else R.string.places_within_km, String.format(Locale.US, "%.1f", kotlin.math.ceil(metres / 100.0) / 10.0))
        }
    }

    /** A spot this loose says little about where; the card says so. */
    const val ROUGH_M = 100f

    fun provider(r: Resources, provider: String): String = r.getString(
        when (provider) {
            "gps" -> R.string.places_provider_gps
            "fused" -> R.string.places_provider_fused
            "network" -> R.string.places_provider_network
            else -> R.string.places_provider_other
        },
    )

    /** "12 s" under a minute, else whole minutes rounded. */
    fun duration(r: Resources, ms: Long): String {
        val s = abs(ms) / 1000
        return if (s < 60) r.getString(R.string.places_seconds, s.toInt()) else r.getString(R.string.places_minutes, (s / 60.0).roundToInt())
    }

    /** When the fix was taken, against the text. */
    fun timing(r: Resources, place: PaymentPlaceUi): String = when (place.source) {
        PlaceSource.RECENT -> r.getString(R.string.places_timing_recent, duration(r, place.offsetMs))
        PlaceSource.APP_OPEN -> r.getString(R.string.places_timing_app_open, duration(r, place.offsetMs))
        PlaceSource.FRESH -> when {
            abs(place.offsetMs) < 1000 -> r.getString(R.string.places_timing_same)
            place.offsetMs > 0 -> r.getString(R.string.places_timing_after, duration(r, place.offsetMs))
            else -> r.getString(R.string.places_timing_before, duration(r, place.offsetMs))
        }
    }

    private val SCALES = listOf(10, 20, 50, 100, 200, 500, 1_000, 2_000, 5_000, 10_000, 20_000, 50_000)

    /**
     * The radius, in metres, of the outer ring of the card's target: the smallest round figure at
     * least twice the accuracy, so the accuracy disc is drawn to scale inside it. 50 m when unknown.
     */
    fun scaleM(accuracyM: Float?): Int {
        val a = accuracyM?.takeIf { it.isFinite() && it > 0f } ?: return 50
        return SCALES.firstOrNull { it >= a * 2f } ?: SCALES.last()
    }

    fun scaleLabel(r: Resources, metres: Int): String =
        if (metres < 1000) r.getString(R.string.places_scale, metres) else r.getString(R.string.places_scale_km, String.format(Locale.US, "%.0f", metres / 1000.0))

    /** A geo: link for whichever maps app the owner has (geo:lat,lon?q=lat,lon, the form Android maps apps read). No label: nothing but the point. */
    fun geoUri(lat: Double, lon: Double): String {
        val la = String.format(Locale.US, "%.6f", lat)
        val lo = String.format(Locale.US, "%.6f", lon)
        return "geo:$la,$lo?q=$la,$lo"
    }
}
