package codes.godwill.themis.ui.model

import androidx.compose.runtime.Immutable
import codes.godwill.themis.core.engine.Figure
import codes.godwill.themis.core.insights.Confidence
import codes.godwill.themis.core.insights.CycleKind
import codes.godwill.themis.core.insights.FeeRoute
import codes.godwill.themis.core.insights.UsefulInsights
import codes.godwill.themis.ui.format.displayName
import java.time.LocalDate

/** How one day of the cycle reads on the day strip. UNKNOWN is a day before the messages start: nothing is known of it. */
enum class DayMark { SPENT, QUIET, TODAY, AHEAD, UNKNOWN }

/**
 * The pace card: money out in the cycle so far and where it is heading. Every amount is the
 * core's; nothing here is added up. [projected] is null before the core's minimum days.
 */
@Immutable
data class PaceUi(
    val payday: Boolean,
    val firstGuess: Boolean,
    val cycleStart: LocalDate,
    val nextPayday: LocalDate?,
    val day: Int,
    val cycleDays: Int,
    val outSoFar: UiMoney,
    val projected: UiMoney?,
    val previous: UiMoney?,
    val quietDays: Int,
    val quietStreak: Int,
    val days: List<DayMark>,
    /** Opens the lines behind [outSoFar]: spending and fees together, so they add up to it. */
    val outFigureId: String,
) {
    override fun toString(): String = "PaceUi(day=$day/$cycleDays)"
}

@Immutable
data class DueSoonUi(val name: String?, val isPerson: Boolean, val usual: UiMoney, val expected: LocalDate, val daysAway: Int, val figureId: String) {
    override fun toString(): String = "DueSoonUi($daysAway)"
}

@Immutable
data class FeeRouteUi(val route: FeeRoute, val fees: UiMoney, val withFee: Int, val payments: Int, val figureId: String) {
    override fun toString(): String = "FeeRouteUi($route)"
}

@Immutable
data class FeeRoutesUi(val total: UiMoney, val routes: List<FeeRouteUi>) {
    /** Sends that stayed on Airtel Money this month, and none paid a fee. */
    val freeOnAirtel: Int get() = routes.firstOrNull { it.route == FeeRoute.SEND_ON_AIRTEL && it.withFee == 0 }?.payments ?: 0

    override fun toString(): String = "FeeRoutesUi(${routes.size})"
}

@Immutable
data class TwiceUi(val amount: UiMoney, val name: String?, val minutesApart: Int, val figureId: String) {
    override fun toString(): String = "TwiceUi($minutesApart)"
}

/** Things worth a look: failed payments that did or did not go through on a retry, and possible double charges. */
@Immutable
data class HeadsUpUi(val retriedOk: Int, val notThrough: Int, val twice: List<TwiceUi>) {
    val isEmpty: Boolean get() = retriedOk == 0 && notThrough == 0 && twice.isEmpty()

    override fun toString(): String = "HeadsUpUi($retriedOk, $notThrough, ${twice.size})"
}

/**
 * The "what to do with this month" pieces, ready to draw. [figures] holds every figure the pieces
 * can open, by the ids used above, for the screen's entries list. Empty by default.
 */
@Immutable
data class UsefulUi(
    val pace: PaceUi? = null,
    val comingUp: List<DueSoonUi> = emptyList(),
    val feeRoutes: FeeRoutesUi? = null,
    val headsUp: HeadsUpUi? = null,
    val figures: Map<String, Figure> = emptyMap(),
) {
    override fun toString(): String = "UsefulUi(hidden)"

    companion object {
        val EMPTY = UsefulUi()
    }
}

/** Turns the core's useful insights into [UsefulUi]. Display names only; stored data is never changed. */
object UsefulUiMapper {
    /** [nameOf] gives the printed name of a merchant or person id ("m:…", "p:…"), when known. */
    fun map(u: UsefulInsights?, today: LocalDate, nameOf: (String) -> String?): UsefulUi {
        if (u == null) return UsefulUi.EMPTY
        val figures = LinkedHashMap<String, Figure>()
        fun money(f: Figure) = UiMoney(f.total.minorUnits, f.total.currency)

        val pace = u.pace.let { p ->
            val out = p.out
            check(out.total == p.outSoFar) { "The pace headline is the sum of its lines." }
            figures[PACE_OUT] = out
            val quiet = u.quietDays.dates.toSet()
            val known = u.quietDays.firstDay
            val start = p.cycle.start
            val length = maxOf(p.cycle.lengthDays, p.daysElapsed)
            val marks = (0 until length).map { i ->
                val d = start.plusDays(i.toLong())
                when {
                    d == today -> DayMark.TODAY
                    d.isAfter(today) -> DayMark.AHEAD
                    known == null || d.isBefore(known) -> DayMark.UNKNOWN
                    d in quiet -> DayMark.QUIET
                    else -> DayMark.SPENT
                }
            }
            PaceUi(
                payday = p.cycle.kind == CycleKind.PAYDAY,
                firstGuess = p.cycle.kind == CycleKind.PAYDAY && p.cycle.basis.confidence == Confidence.LOW,
                cycleStart = start,
                nextPayday = p.cycle.nextPayday,
                day = p.daysElapsed,
                cycleDays = length,
                outSoFar = UiMoney(p.outSoFar.minorUnits, p.outSoFar.currency),
                projected = p.projected?.let { UiMoney(it.minorUnits, it.currency) },
                previous = p.previousOut?.let { UiMoney(it.minorUnits, it.currency) },
                quietDays = u.quietDays.days,
                quietStreak = u.quietDays.streak,
                days = marks,
                outFigureId = PACE_OUT,
            )
        }

        val due = u.comingUp.due.mapIndexed { i, d ->
            val id = "useful.due.$i"
            figures[id] = d.charge.occurrences
            DueSoonUi(
                name = nameOf(d.charge.merchant)?.let(::displayName),
                isPerson = d.charge.isPerson,
                usual = money(d.charge.typical),
                expected = d.expected,
                daysAway = d.daysAway,
                figureId = id,
            )
        }

        val routes = u.feeRoutes.routes.map { r ->
            val id = "useful.fees.${r.route.name.lowercase()}"
            figures[id] = r.fees
            FeeRouteUi(r.route, money(r.fees), r.withFee, r.payments, id)
        }
        val feeRoutes = if (routes.isEmpty()) null else FeeRoutesUi(UiMoney(u.feeRoutes.fees.minorUnits, u.feeRoutes.fees.currency), routes)

        val twice = u.chargedTwice.pairs.mapIndexed { i, t ->
            val id = "useful.twice.$i"
            figures[id] = Figure.of(t.first.total.currency, t.first.lines + t.second.lines)
            TwiceUi(money(t.second), t.merchant?.let(nameOf)?.let(::displayName), t.minutesApart, id)
        }
        val heads = HeadsUpUi(u.retries.retriedOk, u.retries.notThrough.size, twice).takeIf { !it.isEmpty }

        return UsefulUi(pace, due, feeRoutes, heads, figures)
    }

    const val PACE_OUT = "useful.pace.out"
}
