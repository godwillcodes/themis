package codes.godwill.themis.ui.model

import codes.godwill.themis.core.insights.Basis
import codes.godwill.themis.core.insights.Comparison
import codes.godwill.themis.core.insights.Confidence
import codes.godwill.themis.core.insights.ConfidenceRules
import codes.godwill.themis.core.insights.RecurringRules

/**
 * Why a [Basis] is below [Confidence.HIGH], worked out from its days of history and entries
 * against the core's documented thresholds ([ConfidenceRules], [RecurringRules]). Pure.
 *
 * The Basis does not say which rule family set its confidence, so each family that could have
 * produced it (given its [Comparison]) is asked for its cause:
 *  - comparisons across months: LOW below [ConfidenceRules.COMPARISON_MEDIUM_DAYS] days is the
 *    history, otherwise below [ConfidenceRules.COMPARISON_MIN_ENTRIES] entries it is the entries,
 *    otherwise the history did not reach the window compared with; MEDIUM is always the history;
 *  - patterns over the history: below the family's days threshold it is the history, otherwise
 *    the entries;
 *  - snapshots of the month: LOW is the entries, MEDIUM the history not reaching the month's start;
 *  - a first payment to a recipient: only the history, and only while it is short enough to be it;
 *  - a recurring charge: the occurrences, unless there are enough for HIGH and only the days fall short.
 * When the families that fit disagree, the history wins: "early days" is the cautious reading,
 * and it is only said while the history is below a threshold that could have caused it.
 */
object ConfidenceCauses {

    private enum class Family { COMPARISON, PATTERN, SNAPSHOT, FIRST_TIME, RECURRING }

    private const val MAX_MONTH_DAYS = 31

    /** The families that set a basis with this [Comparison], from where the core builds each. */
    private fun families(c: Comparison): List<Family> = when (c) {
        Comparison.NONE -> listOf(Family.SNAPSHOT, Family.PATTERN)
        Comparison.SAME_DAYS_PREVIOUS_MONTH, Comparison.SAME_DAYS_THREE_MONTH_AVERAGE -> listOf(Family.COMPARISON)
        Comparison.OWN_HISTORY -> listOf(Family.PATTERN, Family.COMPARISON, Family.FIRST_TIME)
        Comparison.HALVES_OF_HISTORY -> listOf(Family.PATTERN)
        Comparison.REGULAR_INTERVAL -> listOf(Family.RECURRING)
        Comparison.PRINTED_FEES -> listOf(Family.SNAPSHOT, Family.COMPARISON)
    }

    fun of(basis: Basis): ConfidenceCause? {
        if (basis.confidence == Confidence.HIGH) return null
        val causes = families(basis.comparison).mapNotNull { cause(it, basis.confidence, basis.daysOfHistory, basis.entries) }.toSet()
        return when {
            causes.isEmpty() -> ConfidenceCause.SHORT_HISTORY
            ConfidenceCause.SHORT_HISTORY in causes -> ConfidenceCause.SHORT_HISTORY
            else -> ConfidenceCause.FEW_ENTRIES
        }
    }

    /** The cause under [family], or null when that family could not have given [confidence] for these numbers. */
    private fun cause(family: Family, confidence: Confidence, days: Int, entries: Int): ConfidenceCause? = with(ConfidenceRules) {
        when (family) {
            Family.COMPARISON -> when (confidence) {
                Confidence.LOW -> when {
                    days < COMPARISON_MEDIUM_DAYS -> ConfidenceCause.SHORT_HISTORY
                    entries < COMPARISON_MIN_ENTRIES -> ConfidenceCause.FEW_ENTRIES
                    else -> ConfidenceCause.SHORT_HISTORY
                }
                Confidence.MEDIUM ->
                    ConfidenceCause.SHORT_HISTORY.takeIf { days in COMPARISON_MEDIUM_DAYS until COMPARISON_HIGH_DAYS && entries >= COMPARISON_MIN_ENTRIES }
                Confidence.HIGH -> null
            }
            Family.PATTERN -> when (pattern(days, entries)) {
                confidence -> if (days < (if (confidence == Confidence.LOW) PATTERN_MEDIUM_DAYS else PATTERN_HIGH_DAYS)) {
                    ConfidenceCause.SHORT_HISTORY
                } else {
                    ConfidenceCause.FEW_ENTRIES
                }
                else -> null
            }
            Family.SNAPSHOT -> when (confidence) {
                Confidence.LOW -> ConfidenceCause.FEW_ENTRIES.takeIf { entries < SNAPSHOT_MEDIUM_ENTRIES }
                Confidence.MEDIUM -> ConfidenceCause.SHORT_HISTORY.takeIf { entries >= SNAPSHOT_MEDIUM_ENTRIES }
                Confidence.HIGH -> null
            }
            // One payment, LOW only when the history before this month (at most 31 of its days) is under the threshold.
            Family.FIRST_TIME -> ConfidenceCause.SHORT_HISTORY.takeIf {
                confidence == Confidence.LOW && entries == 1 && days < FIRST_TIME_MIN_HISTORY_DAYS + MAX_MONTH_DAYS
            }
            Family.RECURRING -> when (confidence) {
                Confidence.LOW -> ConfidenceCause.FEW_ENTRIES
                Confidence.MEDIUM ->
                    if (entries >= RecurringRules.HIGH_OCCURRENCES && days < COMPARISON_MEDIUM_DAYS) ConfidenceCause.SHORT_HISTORY else ConfidenceCause.FEW_ENTRIES
                Confidence.HIGH -> null
            }
        }
    }
}
