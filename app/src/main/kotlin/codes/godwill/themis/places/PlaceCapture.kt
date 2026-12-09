package codes.godwill.themis.places

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** One location fix from the phone. Coordinates are private, so [toString] prints none. */
data class Fix(
    val latitude: Double,
    val longitude: Double,
    /** Metres, or null when the provider gave none. */
    val accuracyM: Float?,
    val provider: String,
    /** Wall-clock time of the fix (epoch ms). */
    val timeMs: Long,
    /** Elapsed-realtime of the fix (ms since boot), for an age that a clock change cannot bend. */
    val elapsedMs: Long,
) {
    override fun toString(): String = "Fix($provider, hidden)"
}

/** The phone's location service, as the capture sees it. Tests pass a fake. */
interface LocationSource {
    /** ACCESS_FINE_LOCATION or ACCESS_COARSE_LOCATION is granted (usable now). */
    fun permitted(): Boolean

    /** The enabled providers worth asking, most accurate first (gps, fused, network). Empty when location is off. */
    fun providers(): List<String>

    /** A new fix from [provider], or null if it could not make one within [timeoutMs]. */
    suspend fun current(provider: String, timeoutMs: Long): Fix?

    /** The provider's last fix, however old, or null. Never throws. */
    fun lastKnown(provider: String): Fix?

    /** Elapsed-realtime now (ms since boot). */
    fun elapsedNowMs(): Long
}

/** What a capture found. */
sealed interface Capture {
    /** A new fix, asked for now. */
    data class Fresh(val fix: Fix) : Capture

    /** No new fix in time; the phone's last fix, [ageMs] old, recent enough to stand for now. */
    data class Recent(val fix: Fix, val ageMs: Long) : Capture

    /** Nothing that can be trusted. The payment gets no place; nothing is guessed. */
    data class None(val reason: Reason) : Capture

    enum class Reason { NO_PERMISSION, LOCATION_OFF, NO_FIX }
}

/**
 * Takes one fix for a payment, as accurately as the phone can in [budgetMs]:
 *
 *  1. every enabled provider is asked at once (gps, fused, network). The first fix within
 *     [goodEnoughM] ends the wait; otherwise the most accurate fix that came in by the end of
 *     the budget is used. Satellites usually win outdoors, the fused provider indoors.
 *  2. no new fix at all: the most accurate of the providers' last fixes, if one is at most
 *     [recentMs] old (counted on the phone's elapsed-time clock, so a clock change cannot make an
 *     old fix look new).
 *  3. otherwise none. A place is never guessed.
 *
 * Arithmetic and choice only; the Android calls are behind [LocationSource].
 */
object PlaceCapture {
    /** Long enough for satellites from a warm start on a modern phone; under the system's own cap of about a minute. */
    const val BUDGET_MS = 25_000L

    /** What an SMS broadcast allows when the capture has to run inside the receiver (its limit is 10 s). */
    const val RECEIVER_BUDGET_MS = 5_000L

    /** A fix this tight is as good as it gets on a phone; no need to wait for a better one. */
    const val GOOD_ENOUGH_M = 12f

    /** A last fix older than this no longer says where the payment was made. */
    const val RECENT_MS = 2 * 60_000L

    suspend fun capture(
        source: LocationSource,
        budgetMs: Long = BUDGET_MS,
        goodEnoughM: Float = GOOD_ENOUGH_M,
        recentMs: Long = RECENT_MS,
    ): Capture {
        if (!source.permitted()) return Capture.None(Capture.Reason.NO_PERMISSION)
        val providers = source.providers().distinct()
        if (providers.isEmpty()) return Capture.None(Capture.Reason.LOCATION_OFF)

        val fixes = mutableListOf<Fix>()
        coroutineScope {
            val arrivals = Channel<Fix?>(Channel.UNLIMITED)
            val asks = providers.map { provider ->
                launch {
                    val fix = try {
                        source.current(provider, budgetMs)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                    arrivals.trySend(fix)
                }
            }
            withTimeoutOrNull(budgetMs) {
                repeat(providers.size) {
                    val fix = arrivals.receive() ?: return@repeat
                    fixes += fix
                    if ((fix.accuracyM ?: Float.MAX_VALUE) <= goodEnoughM) return@withTimeoutOrNull
                }
            }
            asks.forEach { it.cancel() }
        }
        best(fixes)?.let { return Capture.Fresh(it) }

        val now = source.elapsedNowMs()
        val recent = providers.mapNotNull { p -> runCatching { source.lastKnown(p) }.getOrNull() }
            .filter { now - it.elapsedMs in 0..recentMs }
        best(recent)?.let { return Capture.Recent(it, now - it.elapsedMs) }
        return Capture.None(Capture.Reason.NO_FIX)
    }

    /** The most accurate; a fix with no accuracy counts as the least accurate; ties go to the first to arrive. */
    private fun best(fixes: List<Fix>): Fix? = fixes.minByOrNull { it.accuracyM ?: Float.MAX_VALUE }
}
