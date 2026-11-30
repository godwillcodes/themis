package codes.godwill.themis.core.insights

import codes.godwill.themis.core.engine.Figure

/*
 * Phase 7: insights. Every calculation in this package is pure: it reads an [InsightContext]
 * (a ledger, the moment "now" as a parameter, and the owner's categories, merchants and notes
 * passed in as functions) and returns a typed result. No clock, no I/O, no randomness, no logging.
 *
 * Every money figure is an engine [Figure]: a total plus the entry lines behind it, and the
 * total is always the sum of the lines, so every number on the insights screen opens the
 * transactions that make it up and that list adds up to it. A value that is not a sum of
 * entries (a difference, an average, a median's threshold) is called derived, is named as such
 * on its type, and is computed only from figures that are listed beside it.
 */

/** How much the owner can lean on an insight. The UI says so when it is not [HIGH]. */
enum class Confidence { LOW, MEDIUM, HIGH }

/** What a figure is compared with. */
enum class Comparison {
    /** A plain statement of what happened, with nothing to compare. */
    NONE,

    /** The same days of the previous month (see [InsightContext.sameDays]). */
    SAME_DAYS_PREVIOUS_MONTH,

    /** The same days of each of the three months before, averaged over the months the history covers. */
    SAME_DAYS_THREE_MONTH_AVERAGE,

    /** The owner's own history up to now. */
    OWN_HISTORY,

    /** The earlier half of the history against the later half, each the same length. */
    HALVES_OF_HISTORY,

    /** A repeating interval found in the history. */
    REGULAR_INTERVAL,

    /** Fees printed on the owner's own past messages. */
    PRINTED_FEES,
}

/** How much data stands behind a result, and how far to trust it. */
data class Basis(
    val comparison: Comparison,
    /** Calendar days from the first entry in the ledger to "now", both counted, in Nairobi time. */
    val daysOfHistory: Int,
    /** How many entries stand behind the result. */
    val entries: Int,
    val confidence: Confidence,
) {
    override fun toString(): String = "Basis($comparison, $confidence)"
}

/**
 * The documented thresholds for [Confidence]. Three families, one per kind of claim.
 *
 * Comparisons across months (change against last month, against the three-month average,
 * recurring status, "unusually large"):
 *  - LOW when the history is shorter than [COMPARISON_MEDIUM_DAYS] (so seven weeks is always
 *    LOW), or fewer than [COMPARISON_MIN_ENTRIES] entries stand behind it, or the history does
 *    not reach back to the start of the window compared with;
 *  - MEDIUM below [COMPARISON_HIGH_DAYS];
 *  - HIGH otherwise.
 *
 * Patterns over the whole history (habits, timing, wallet funding, people, places):
 *  - LOW when the history is shorter than [PATTERN_MEDIUM_DAYS] or fewer than
 *    [PATTERN_MEDIUM_ENTRIES] entries stand behind it;
 *  - MEDIUM when shorter than [PATTERN_HIGH_DAYS] or fewer than [PATTERN_HIGH_ENTRIES] entries;
 *  - HIGH otherwise.
 *
 * Snapshots of this month (fees, purposes, completeness, where it goes and its top share,
 * without the comparison):
 *  - LOW when fewer than [SNAPSHOT_MEDIUM_ENTRIES] entries stand behind it;
 *  - MEDIUM when the history starts after the start of the month, so part of it may be missing;
 *  - HIGH otherwise.
 *
 * First payment to a recipient (one claim of its own: "never paid before" rests only on how far
 * back the history reaches, not on how many entries there are):
 *  - LOW when the history before this month is shorter than [FIRST_TIME_MIN_HISTORY_DAYS] days,
 *    so an earlier payment could have been missed;
 *  - HIGH otherwise.
 *
 * Low confidence is for thin data. Missing data is not a low-confidence claim: a comparison with a
 * window the history does not reach (last month, the three months before) is not made at all.
 */
object ConfidenceRules {
    const val COMPARISON_MEDIUM_DAYS = 90
    const val COMPARISON_HIGH_DAYS = 180
    const val COMPARISON_MIN_ENTRIES = 5

    const val PATTERN_MEDIUM_DAYS = 28
    const val PATTERN_HIGH_DAYS = 84
    const val PATTERN_MEDIUM_ENTRIES = 5
    const val PATTERN_HIGH_ENTRIES = 20

    const val SNAPSHOT_MEDIUM_ENTRIES = 3

    const val FIRST_TIME_MIN_HISTORY_DAYS = 28

    fun comparison(daysOfHistory: Int, entries: Int, windowCovered: Boolean): Confidence = when {
        !windowCovered || daysOfHistory < COMPARISON_MEDIUM_DAYS || entries < COMPARISON_MIN_ENTRIES -> Confidence.LOW
        daysOfHistory < COMPARISON_HIGH_DAYS -> Confidence.MEDIUM
        else -> Confidence.HIGH
    }

    fun pattern(daysOfHistory: Int, entries: Int): Confidence = when {
        daysOfHistory < PATTERN_MEDIUM_DAYS || entries < PATTERN_MEDIUM_ENTRIES -> Confidence.LOW
        daysOfHistory < PATTERN_HIGH_DAYS || entries < PATTERN_HIGH_ENTRIES -> Confidence.MEDIUM
        else -> Confidence.HIGH
    }

    fun snapshot(entries: Int, monthCovered: Boolean): Confidence = when {
        entries < SNAPSHOT_MEDIUM_ENTRIES -> Confidence.LOW
        !monthCovered -> Confidence.MEDIUM
        else -> Confidence.HIGH
    }
}

/** A result whose every money figure can be listed, for checks and for the "open the transactions" action. */
interface HasFigures {
    fun figures(): List<Figure>
}

/** Parts per ten thousand of [whole], rounded half up. Zero when [whole] is not positive. */
internal fun bp(part: Long, whole: Long): Int {
    if (whole <= 0) return 0
    return Math.floorDiv(Math.addExact(Math.multiplyExact(part, 20_000L), whole), Math.multiplyExact(2L, whole)).toInt()
}

/** [value] divided by a positive [divisor], rounded half up. */
internal fun roundDiv(value: Long, divisor: Long): Long {
    require(divisor > 0)
    return Math.floorDiv(Math.addExact(Math.multiplyExact(value, 2L), divisor), Math.multiplyExact(2L, divisor))
}

/** The lower median of a non-empty sorted list: always a value that occurred. */
internal fun <T> lowerMedian(sorted: List<T>): T = sorted[(sorted.size - 1) / 2]
