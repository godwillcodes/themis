package codes.godwill.themis.ui.model

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import codes.godwill.themis.R
import java.time.LocalDate
import java.time.YearMonth

/*
 * Plain UI state for phases 6 and 7: the first-run pass, the unlabelled list, and the insights
 * screen with the entries behind each of its figures. Built from the core's results by
 * FirstRunUiMapper and InsightUiMapper; no screen sees a core type. Nothing here prints a name,
 * a note, a key or an amount.
 */

// ---------------------------------------------------------------- First-run pass

/** One merchant or person with unlabelled spending. [id] is the data layer's opaque group ID. */
@Immutable
data class FirstRunGroupUi(
    val id: String,
    /** The owner's name for the merchant or person; null when the data layer has none. */
    val name: String?,
    val isPerson: Boolean,
    val total: UiMoney,
    val count: Int,
    val suggestions: List<CategoryUi>,
) {
    override fun toString(): String = "FirstRunGroupUi(person=$isPerson, count=$count, hidden)"
}

/**
 * The first-run pass: unlabelled spending grouped by merchant and person, biggest first, with
 * how much of the spending is labelled now ([coveredBp]) and the target ([targetBp]).
 */
@Immutable
data class FirstRunUi(
    val groups: List<FirstRunGroupUi>,
    val coveredBp: Int,
    /**
     * How many of [groups], from the top, still need a label to reach [targetBp]: zero when it is
     * reached, null when labelling every group here would not reach it.
     */
    val moreToTarget: Int?,
    /** The share labelling every group here would reach. */
    val reachableBp: Int,
    val spending: UiMoney,
    val targetBp: Int = TARGET_BP,
) {
    val reached: Boolean get() = coveredBp >= targetBp

    override fun toString(): String = "FirstRunUi(groups=${groups.size}, covered=$coveredBp)"

    companion object {
        /** The build plan's exit criterion: 90% of spending by value has a category. */
        const val TARGET_BP = 9_000
    }
}

/** The coverage line at the top of the first-run pass, as data, so its wording is tested. */
sealed interface CoverageCopy {
    /** "72% of your spending is labelled. 31 more answers get you to 90%." */
    data class Progress(val covered: String, val more: Int, val target: String) : CoverageCopy

    /** The target is met: a calm confirmation. */
    data class Reached(val covered: String) : CoverageCopy

    /** Labelling every named group would not reach the target; says how far it goes. */
    data class Short(val covered: String, val reachable: String) : CoverageCopy
}

// ---------------------------------------------------------------- Insights

/** How much to trust an observation. Mirrors the core's Confidence. */
enum class ConfidenceUi { LOW, MEDIUM, HIGH }

/** What a count counts, for its plural. Mirrors the core's CountNoun. */
enum class CountNounUi { ITEMS, TIMES, PAYMENTS, WEEKEND_DAYS, WEEKDAYS, FAILED_ATTEMPTS, OCCASIONS }

enum class CadenceUi { WEEKLY, MONTHLY }

/** What a subject names, for its fallback wording when it has no name. */
enum class SubjectKind { CATEGORY, MERCHANT, PERSON }

/** A value for one placeholder of an observation's template, ready to format. Never printed. */
@Immutable
sealed interface ValueUi {
    /**
     * An amount. [figureId] opens the entries behind it. [derived] is true for a value worked out
     * from figures (a difference, an average) rather than a sum of entries.
     */
    data class Money(val amount: UiMoney, val figureId: String?, val derived: Boolean = false) : ValueUi {
        override fun toString(): String = "Money(derived=$derived, hidden)"
    }

    data class Count(val n: Int, val noun: CountNounUi?) : ValueUi {
        override fun toString(): String = "Count(${noun ?: "plain"}, hidden)"
    }

    /** Parts per ten thousand. */
    data class Share(val bp: Int) : ValueUi {
        override fun toString(): String = "Share(hidden)"
    }

    data class Days(val days: Long) : ValueUi {
        override fun toString(): String = "Days(hidden)"
    }

    data class Date(val date: LocalDate) : ValueUi {
        override fun toString(): String = "Date(hidden)"
    }

    data class Every(val cadence: CadenceUi) : ValueUi

    data class Currency(val code: String) : ValueUi {
        override fun toString(): String = "Currency(hidden)"
    }

    /** A category, merchant or person. [name] is null when the owner has no name for it. */
    data class Subject(val name: String?, val kind: SubjectKind) : ValueUi {
        override fun toString(): String = "Subject($kind, hidden)"
    }

    /** Messages behind an observation that moved no money. Not shown in text. */
    data class Messages(val count: Int) : ValueUi {
        override fun toString(): String = "Messages(hidden)"
    }
}

/** The twelve questions, in the order the insights screen asks them. */
enum class InsightSection(@StringRes val title: Int, @StringRes val empty: Int) {
    WHERE_IT_GOES(R.string.insights_section_where, R.string.insights_section_where_empty),
    CHANGES(R.string.insights_section_changes, R.string.insights_section_changes_empty),
    STANDS_OUT(R.string.insights_section_stands_out, R.string.insights_section_stands_out_empty),
    RECURRING(R.string.insights_section_recurring, R.string.insights_section_recurring_empty),
    HABITS(R.string.insights_section_habits, R.string.insights_section_habits_empty),
    TIMING(R.string.insights_section_timing, R.string.insights_section_timing_empty),
    PEOPLE(R.string.insights_section_people, R.string.insights_section_people_empty),
    MOVING_MONEY_COST(R.string.insights_section_fees, R.string.insights_section_fees_empty),
    WALLET_FUNDING(R.string.insights_section_wallet, R.string.insights_section_wallet_empty),
    PURPOSES(R.string.insights_section_purposes, R.string.insights_section_purposes_empty),
    PLACES(R.string.insights_section_places, R.string.insights_section_places_empty),
    COMPLETENESS(R.string.insights_section_completeness, R.string.insights_section_completeness_empty),
}

/** One observation, to be rendered from its [template] by InsightRenderer. */
@Immutable
data class ObservationUi(
    /** Stable for the same observation across rebuilds; never shown or saved as is. */
    val id: String,
    val section: InsightSection,
    val template: String,
    val values: Map<String, ValueUi>,
    val confidence: ConfidenceUi,
    /** True when it compares with something (last month, an average, the owner's history). */
    val isComparison: Boolean,
    val daysOfHistory: Int,
    /** How many entries stand behind it, the core's Basis.entries. */
    val entries: Int = 0,
    /** Why the confidence is below high; null when it is high. See [ConfidenceCauses]. */
    val cause: ConfidenceCause? = null,
) {
    /** The quiet line under an observation that is not on solid ground; null when it is. */
    val note: ConfidenceNote? get() = ConfidenceLabel.note(confidence, cause, daysOfHistory, entries)

    /** "Early days: based on N days", only when the history is what is short. */
    val earlyDays: Int? get() = (note as? ConfidenceNote.EarlyDays)?.days

    /** A comparison on thin data is shown, but never made to stand out. */
    val emphasised: Boolean get() = ConfidenceLabel.emphasised(confidence, isComparison)

    /** Money values the owner can open, in template order first, then any others. */
    fun openable(): List<Pair<String, ValueUi.Money>> {
        val inText = PLACEHOLDER.findAll(template).map { it.groupValues[1] }.toList()
        val money = values.filterValues { it is ValueUi.Money && it.figureId != null }.mapValues { it.value as ValueUi.Money }
        val shown = inText.mapNotNull { p -> money[p]?.let { p to it } }
        // A sentence with no amount in it (a share, a count) still opens what it is about.
        return shown.ifEmpty { money.entries.map { it.key to it.value } }
    }

    override fun toString(): String = "ObservationUi($section, $confidence)"

    companion object {
        val PLACEHOLDER = Regex("""\{([a-z_]+)\}""")
    }
}

/** Why an observation's confidence is below high, as far as the core's Basis shows it. */
enum class ConfidenceCause {
    /** The history is shorter than the rule for this kind of claim asks for. */
    SHORT_HISTORY,

    /** The history is long enough, but too few entries stand behind the claim. */
    FEW_ENTRIES,
}

/** The line shown under an observation on thin data. */
sealed interface ConfidenceNote {
    /** "Early days: based on N days". */
    data class EarlyDays(val days: Int) : ConfidenceNote

    /** "Based on N payments". */
    data class FewEntries(val entries: Int) : ConfidenceNote
}

/** When to say "Early days" or "Based on N payments", and when not to emphasise. */
object ConfidenceLabel {
    /**
     * Null when the confidence is high. Otherwise the payments line when the cause is few
     * entries, and the early-days line when it is the history (or the cause is not known).
     */
    fun note(confidence: ConfidenceUi, cause: ConfidenceCause?, daysOfHistory: Int, entries: Int): ConfidenceNote? = when {
        confidence == ConfidenceUi.HIGH -> null
        cause == ConfidenceCause.FEW_ENTRIES -> ConfidenceNote.FewEntries(entries.coerceAtLeast(0))
        else -> ConfidenceNote.EarlyDays(daysOfHistory.coerceAtLeast(0))
    }

    fun emphasised(confidence: ConfidenceUi, isComparison: Boolean): Boolean = !(isComparison && confidence == ConfidenceUi.LOW)
}

/** One bar of a chart drawn to scale. [label] is null for "no category". */
@Immutable
data class BarUi(
    val label: String?,
    val amount: UiMoney,
    /** Share of the whole the chart describes. */
    val shareBp: Int,
    val figureId: String?,
    /** A second amount shown under the label, such as the part with a note. */
    val note: UiMoney? = null,
    /** A count shown with the amount, such as how many payments. */
    val count: Int? = null,
    /** A typical amount, for habits. */
    val typical: UiMoney? = null,
) {
    override fun toString(): String = "BarUi(hidden)"
}

/** What a list of bars shows, for its heading and wording. */
enum class BarListKind(@StringRes val title: Int) {
    CATEGORIES(R.string.insights_bars_categories),
    HABITS(R.string.insights_bars_habits),
    PEOPLE(R.string.insights_bars_people),
    PURPOSES(R.string.insights_bars_purposes),
    PLACES(R.string.insights_bars_places),
}

@Immutable
data class BarListUi(val kind: BarListKind, val bars: List<BarUi>) {
    override fun toString(): String = "BarListUi($kind, ${bars.size})"
}

/** A small bar chart: seven days of the week, or 24 hours. [labels] go under the bars. */
@Immutable
data class SmallChartUi(val kind: SmallChartKind, val bars: List<BarUi>) {
    override fun toString(): String = "SmallChartUi($kind)"
}

enum class SmallChartKind(@StringRes val title: Int) {
    DAY_OF_WEEK(R.string.insights_chart_week),
    HOUR_OF_DAY(R.string.insights_chart_hours),
}

@Immutable
data class InsightSectionUi(
    val section: InsightSection,
    val observations: List<ObservationUi>,
    val lists: List<BarListUi> = emptyList(),
    val charts: List<SmallChartUi> = emptyList(),
    /** For "how complete is this?": the labelled share of this month's spending. */
    val coverageBp: Int? = null,
) {
    val isEmpty: Boolean get() = observations.isEmpty() && lists.all { it.bars.isEmpty() } && charts.isEmpty() && coverageBp == null

    override fun toString(): String = "InsightSectionUi($section, ${observations.size})"
}

@Immutable
data class InsightsUi(
    val month: YearMonth,
    val daysOfHistory: Int,
    /** The handful that changed most, from the core's headline. */
    val headline: List<ObservationUi>,
    val sections: List<InsightSectionUi>,
    /** Every figure the screen can open, by [EntryFigureUi.id]. */
    val figures: Map<String, EntryFigureUi>,
    /** The "what to do with this month" pieces (pace, coming up, fee routes, heads-up). */
    val useful: UsefulUi = UsefulUi.EMPTY,
    /** The charts, drawn from the core's series; null when the insights were built without one. */
    val charts: InsightChartsUi? = null,
) {
    fun observation(id: String): ObservationUi? =
        headline.firstOrNull { it.id == id } ?: sections.firstNotNullOfOrNull { s -> s.observations.firstOrNull { it.id == id } }

    override fun toString(): String = "InsightsUi($month, figures=${figures.size})"
}

// ---------------------------------------------------------------- The entries behind a figure

/** What a group of entries is, when a derived value is worked out from more than one figure. */
enum class EntryGroupLabel(@StringRes val label: Int) {
    CURRENT(R.string.entries_group_current),
    PREVIOUS(R.string.entries_group_previous),
    BASELINE(R.string.entries_group_baseline),
    REFERENCE(R.string.entries_group_reference),
    RECENT_FEES(R.string.entries_group_recent_fees),
}

/** One entry behind a figure: [amount] is what the figure counts of it, [shareBp] its part of the group. */
@Immutable
data class EntryLineUi(val row: TransactionRowUi, val amount: UiMoney, val shareBp: Int) {
    override fun toString(): String = "EntryLineUi(hidden)"
}

@Immutable
data class EntryGroupUi(
    val label: EntryGroupLabel?,
    /** The sum of every line, as the core computed it. */
    val total: UiMoney,
    val lines: List<EntryLineUi>,
    /** Lines the current ledger could not show yet (a rebuild in progress). */
    val missing: Int = 0,
) {
    override fun toString(): String = "EntryGroupUi($label, ${lines.size})"
}

/** What an entry list is titled with. */
@Immutable
sealed interface FigureTitle {
    /** A value in an observation: the sentence is shown, with this placeholder's value as the figure. */
    data class Observation(val observationId: String, val placeholder: String) : FigureTitle

    /** A bar of a list or chart. [label] null means "no category". */
    data class Bar(val kind: BarListKind?, val label: String?) : FigureTitle {
        override fun toString(): String = "Bar($kind, hidden)"
    }

    /**
     * A figure on one of the useful cards (see [UsefulUi]). [name] is the merchant's or person's
     * display name for a payment coming up or a possible double charge; [route] the way of moving
     * money for a fee route.
     */
    data class Useful(
        val kind: UsefulFigureKind,
        val name: String? = null,
        val route: codes.godwill.themis.core.insights.FeeRoute? = null,
    ) : FigureTitle {
        override fun toString(): String = "Useful($kind, hidden)"
    }
}

/** Which useful card a figure belongs to, for the entries page's title. */
enum class UsefulFigureKind {
    /** Money out since payday. */
    PACE_PAYDAY,

    /** Money out this month so far (no payday found). */
    PACE_MONTH,

    /** The payments a "coming up" guess is based on. */
    COMING_UP,

    /** The fees of one way of moving money. */
    FEE_ROUTE,

    /** Both charges of a possible double charge. */
    CHARGED_TWICE,
}

/**
 * A figure and the entries behind it. For a sum, one group whose lines add up to [total]. For a
 * derived value ([derived]), the groups it was worked out from, each adding up to its own total.
 */
@Immutable
data class EntryFigureUi(
    val id: String,
    val title: FigureTitle,
    val total: UiMoney,
    val derived: Boolean,
    val groups: List<EntryGroupUi>,
    /**
     * The amount the card showed when it is not [total]: a useful card's "usual" payment opens
     * every payment it was worked out from, and a double charge shows one charge but opens both.
     * The page names it and says what [total] is made of, so the tapped figure is never
     * contradicted. Null when the card showed [total].
     */
    val cardFigure: UiMoney? = null,
) {
    val count: Int get() = groups.sumOf { it.lines.size + it.missing }

    override fun toString(): String = "EntryFigureUi(derived=$derived, groups=${groups.size})"
}

// ---------------------------------------------------------------- Unlabelled

/** Spending the app could not label and the owner has not answered, newest first. */
@Immutable
data class UnlabelledUi(val rows: List<TransactionRowUi>) {
    val count: Int get() = rows.size

    override fun toString(): String = "UnlabelledUi(${rows.size})"
}
