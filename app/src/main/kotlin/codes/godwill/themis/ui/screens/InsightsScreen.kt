package codes.godwill.themis.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.components.AmountText
import codes.godwill.themis.ui.components.BarList
import codes.godwill.themis.ui.components.ButtonEmphasis
import codes.godwill.themis.ui.components.CoverageBar
import codes.godwill.themis.ui.components.EmptyState
import codes.godwill.themis.ui.components.ObservationCard
import codes.godwill.themis.ui.components.ThemisButton
import codes.godwill.themis.ui.components.ThemisCard
import codes.godwill.themis.ui.components.charts.CalendarHeatmap
import codes.godwill.themis.ui.components.charts.ChartCard
import codes.godwill.themis.ui.components.charts.ChartNote
import codes.godwill.themis.ui.components.charts.ChartTable
import codes.godwill.themis.ui.components.charts.ChartTableUi
import codes.godwill.themis.ui.components.charts.ChartTitle
import codes.godwill.themis.ui.components.charts.ColumnChart
import codes.godwill.themis.ui.components.charts.FlowChart
import codes.godwill.themis.ui.components.charts.MoverBars
import codes.godwill.themis.ui.components.charts.PaceChart
import codes.godwill.themis.ui.components.charts.RankedBars
import codes.godwill.themis.ui.components.charts.SmallMultiples
import codes.godwill.themis.ui.components.charts.TableRowUi
import codes.godwill.themis.ui.components.charts.rankedLabel
import codes.godwill.themis.ui.components.rememberInsightWords
import codes.godwill.themis.ui.components.skinBackdrop
import codes.godwill.themis.ui.format.InsightWords
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.PercentFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.model.ChartItemUi
import codes.godwill.themis.ui.model.HeadlineTone
import codes.godwill.themis.ui.model.InsightChartsUi
import codes.godwill.themis.ui.model.InsightSection
import codes.godwill.themis.ui.model.InsightSectionUi
import codes.godwill.themis.ui.model.InsightsUi
import codes.godwill.themis.ui.model.ObservationUi
import codes.godwill.themis.ui.model.RankedChartUi
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.screens.parts.UsefulComingUpCard
import codes.godwill.themis.ui.screens.parts.UsefulFeeRoutesCard
import codes.godwill.themis.ui.screens.parts.UsefulHeadsUpCard
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.HeaderTreatment
import codes.godwill.themis.ui.theme.NUMERIC_FEATURES
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

/**
 * Insights, as a story told top to bottom, each part a chart drawn to scale with the figure it
 * adds up to stated above it:
 *
 * 1. **How much, how fast**: one sentence in the Themis voice, the month's spending, and its running
 *    total against last month's.
 * 2. **What moved**: the categories that changed most against the same days of last month, with
 *    the observations that changed most.
 * 3. **Where it went**: ranked bars by category. **When**: by day of the week, the month as a
 *    calendar, and the hours of the day. **Who got it**: ranked bars by shop and person.
 * 4. **Money in, money out** by month, and **trends** for the top categories as small multiples.
 * 5. **Fees**, **Coming up** and **Worth a look**: the working cards and their observations.
 *
 * Every bar, cell and point opens the entries behind it; every chart can be read as a table, and
 * reads as one sentence to TalkBack. On a wide screen (the unfolded inner screen) the story runs in
 * two columns under the hero. Transfers between the owner's own accounts are in no chart.
 */
@Composable
fun InsightsScreen(
    state: InsightsUi,
    today: LocalDate,
    onOpenFigure: (String) -> Unit,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    modifier: Modifier = Modifier,
    canGoBack: Boolean = true,
    canGoForward: Boolean = false,
    /** Opens the first-run pass or the unlabelled list from "how complete is this?". Null hides it. */
    onLabelRest: (() -> Unit)? = null,
    listState: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(),
) {
    val words = rememberInsightWords(today)
    val counts: (String) -> Int = { id -> state.figures[id]?.count ?: 0 }
    val charts = state.charts
    val empty = state.headline.isEmpty() && state.sections.all { it.isEmpty } && (charts == null || charts.spent.amount.minor == 0L && charts.flows.all { it.moneyIn.amount.minor == 0L })
    val current = state.month == YearMonth.from(today)
    val ctx = StoryContext(state, words, counts, onOpenFigure, onLabelRest, current, today)
    BoxWithConstraints(modifier.fillMaxSize().skinBackdrop()) {
        val wide = maxWidth >= Spacing.twoPaneMinWidth
        val left = if (empty) emptyList() else leftBlocks(ctx)
        val right = if (empty) emptyList() else rightBlocks(ctx)
        // Folding or unfolding swaps one column of cards for two: keep the owner's place across it.
        val shown = androidx.compose.runtime.remember { booleanArrayOf(wide) }
        if (shown[0] != wide) {
            val keys = insightsKeys(empty, charts != null, wide, interleave(left, right).map { it.first })
            insightsAnchor(listState.layoutInfo.visibleItemsInfo.firstOrNull()?.key, keys)?.let { listState.requestScrollToItem(it) }
            shown[0] = wide
        }
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = contentPadding) {
            item(key = "month") { InsightsHeader(state.month, onPreviousMonth, onNextMonth, canGoBack, canGoForward) }
            if (empty) {
                item(key = "empty") {
                    EmptyState(ThemisIcons.Insights, stringResource(R.string.insights_empty_title), stringResource(R.string.insights_empty_body))
                }
                return@LazyColumn
            }
            val card = Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1)
            if (charts != null) item(key = "hero") { Hero(charts, ctx, card) }
            if (wide) {
                item(key = "columns") {
                    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.x1), verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f)) { left.forEach { (_, b) -> b(Modifier.padding(horizontal = Spacing.x1, vertical = Spacing.x1)) } }
                        Column(Modifier.weight(1f)) { right.forEach { (_, b) -> b(Modifier.padding(horizontal = Spacing.x1, vertical = Spacing.x1)) } }
                    }
                }
            } else {
                // One column: the story in reading order.
                val order = interleave(left, right)
                order.forEach { (key, b) -> item(key = key) { b(card) } }
            }
            item(key = "on-device") { OnDevice() }
            item(key = "end") { Spacer(Modifier.height(Spacing.x3)) }
        }
    }
}

/** What every part of the story reads. */
private class StoryContext(
    val state: InsightsUi,
    val words: InsightWords,
    val counts: (String) -> Int,
    val onOpenFigure: (String) -> Unit,
    val onLabelRest: (() -> Unit)?,
    val current: Boolean,
    val today: LocalDate,
) {
    val charts: InsightChartsUi? get() = state.charts
    fun section(s: InsightSection): InsightSectionUi? = state.sections.firstOrNull { it.section == s }
    fun observations(vararg s: InsightSection): List<ObservationUi> = s.flatMap { section(it)?.observations.orEmpty() }

    /** As [observations], less those already told at the top ("what moved"), so nothing is said twice. */
    fun fresh(vararg s: InsightSection): List<ObservationUi> = observations(*s).filter { o -> state.headline.none { it.id == o.id } }
}

private typealias Block = Pair<String, @Composable (Modifier) -> Unit>

/** Single column: the left and right columns' parts in story order. */
private fun interleave(left: List<Block>, right: List<Block>): List<Block> {
    val order = listOf("moved", "where", "week", "calendar", "who", "income", "flow", "soon", "trends", "regulars", "hours", "fees", "coming", "look", "complete")
    val all = (left + right).associateBy { it.first }
    return order.mapNotNull { all[it] } + (left + right).filter { it.first !in order }
}

/** The unfolded screen's left column: what and who. */
private fun leftBlocks(c: StoryContext): List<Block> = buildList {
    val charts = c.charts
    if (charts?.categories != null || c.observations(InsightSection.WHERE_IT_GOES, InsightSection.PURPOSES).isNotEmpty()) {
        add("where" to { m -> WhereCard(c, m) })
    }
    if (charts?.payees != null || c.observations(InsightSection.PEOPLE, InsightSection.PLACES).isNotEmpty()) {
        add("who" to { m -> WhoCard(c, m) })
    }
    charts?.incomes?.let { incomes -> add("income" to { m -> IncomeCard(incomes, c, m) }) }
    if (listsOf(c, InsightSection.HABITS, InsightSection.PLACES).isNotEmpty() || c.fresh(InsightSection.HABITS).isNotEmpty()) {
        add("regulars" to { m -> RegularsCard(c, m) })
    }
    if (charts != null) {
        if (charts.flows.size >= TREND_MONTHS && charts.trends.isNotEmpty()) add("trends" to { m -> TrendsCard(charts, c, m) })
    }
    add("fees" to { m -> FeesBlock(c, m) })
    add("coming" to { m -> ComingBlock(c, m) })
}

/** The unfolded screen's right column: when, in and out, and what to look at. */
private fun rightBlocks(c: StoryContext): List<Block> = buildList {
    val charts = c.charts
    if (charts != null && (charts.movers.isNotEmpty() || c.state.headline.isNotEmpty() || c.observations(InsightSection.CHANGES).isNotEmpty())) {
        add("moved" to { m -> MovedCard(charts, c, m) })
    }
    if (charts != null && charts.spent.amount.minor != 0L) {
        add("week" to { m -> WeekCard(charts, c, m) })
        add("calendar" to { m -> CalendarCard(charts, c, m) })
    }
    if (charts != null && charts.flows.size >= 2) add("flow" to { m -> FlowCard(charts, c, m) })
    if (charts != null && (charts.flows.size < TREND_MONTHS)) add("soon" to { m -> MoreSoonCard(charts, m) })
    if (charts != null && charts.hours.isNotEmpty()) add("hours" to { m -> HoursCard(charts, c, m) })
    add("look" to { m -> LookBlock(c, m) })
    if (c.section(InsightSection.COMPLETENESS)?.isEmpty == false) add("complete" to { m -> CompleteCard(c, m) })
}

private const val TREND_MONTHS = 3

// ---------------------------------------------------------------- The month header

/** The month in big type, as on home, with "2026 · Insights" under it, and the month steps. */
@Composable
private fun InsightsHeader(month: YearMonth, onPreviousMonth: () -> Unit, onNextMonth: () -> Unit, canGoBack: Boolean, canGoForward: Boolean) {
    val bold = Themis.look.header == HeaderTreatment.SHOUT
    Row(
        Modifier.fillMaxWidth().padding(start = Spacing.x2, end = Spacing.half, top = Spacing.x1, bottom = Spacing.x1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            val full = codes.godwill.themis.ui.format.TimeFormat.month(month)
            Text(
                month.month.getDisplayName(TextStyle.FULL, Locale.UK),
                style = if (bold) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading(); contentDescription = full },
            )
            Text(
                stringResource(R.string.charts_header_sub, month.year.toString()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onPreviousMonth, enabled = canGoBack) {
            Icon(ThemisIcons.ChevronLeft, contentDescription = stringResource(R.string.overview_previous_month))
        }
        IconButton(onClick = onNextMonth, enabled = canGoForward) {
            Icon(ThemisIcons.ChevronRight, contentDescription = stringResource(R.string.overview_next_month))
        }
    }
}

// ---------------------------------------------------------------- How much, how fast

/** The sentence at the top, worked out in code from the month's figures. */
@Composable
internal fun headlineSentence(charts: InsightChartsUi, current: Boolean): String {
    val h = charts.headline
    val pct = h.percent?.let { "$it%" }
    return when (h.tone) {
        HeadlineTone.LESS -> stringResource(if (current) R.string.charts_headline_less_now else R.string.charts_headline_less_past, pct.orEmpty())
        HeadlineTone.MORE -> when {
            pct == null -> stringResource(if (current) R.string.charts_headline_up_from_nothing_now else R.string.charts_headline_up_from_nothing_past)
            h.leader != null -> stringResource(if (current) R.string.charts_headline_more_leader_now else R.string.charts_headline_more_leader_past, pct, h.leader)
            else -> stringResource(if (current) R.string.charts_headline_more_now else R.string.charts_headline_more_past, pct)
        }
        HeadlineTone.SAME -> stringResource(if (current) R.string.charts_headline_same_now else R.string.charts_headline_same_past)
        HeadlineTone.NO_COMPARISON -> {
            val days = h.daysOfHistory.coerceAtLeast(1)
            val first = pluralStringResource(if (current) R.plurals.charts_headline_new else R.plurals.charts_headline_new_past, days, days)
            if (h.leader != null) first + " " + stringResource(if (current) R.string.charts_headline_new_leader else R.string.charts_headline_new_leader_past, h.leader) else first
        }
        HeadlineTone.NOTHING -> stringResource(if (current) R.string.charts_headline_nothing_now else R.string.charts_headline_nothing_past)
        HeadlineTone.REFUNDED -> stringResource(if (current) R.string.charts_headline_refunded_now else R.string.charts_headline_refunded_past)
    }
}

/**
 * The hero: the sentence, the month's spending (opens its entries) with the printed fees on top as
 * a chip, and the running total against last month. Raised, so it reads first.
 */
@Composable
private fun Hero(charts: InsightChartsUi, c: StoryContext, modifier: Modifier) {
    val pace = charts.pace
    var asTable by rememberSaveable(charts.month) { mutableStateOf(false) }
    val todayDay = c.today.dayOfMonth.takeIf { c.current }
    ThemisCard(modifier.fillMaxWidth(), raised = true, contentPadding = PaddingValues(top = Spacing.x2, bottom = Spacing.x1)) {
        Text(
            headlineSentence(charts, c.current),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = Spacing.x2).semantics { heading() },
        )
        Spacer(Modifier.height(Spacing.x2))
        Column(Modifier.padding(horizontal = Spacing.x2)) {
            Text(
                stringResource(if (c.current) R.string.charts_spent_label_now else R.string.charts_spent_label_past),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val spentId = charts.spent.figureId
            Row(verticalAlignment = Alignment.CenterVertically) {
                AmountText(
                    charts.spent.amount,
                    style = AmountStyles.Hero,
                    fitWidth = true,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .then(if (spentId != null) Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.summary_open_figure)) { c.onOpenFigure(spentId) } else Modifier),
                )
            }
            charts.headline.previous?.let { prev ->
                Text(
                    stringResource(if (c.current) R.string.charts_spent_previous_now else R.string.charts_spent_previous_past, MoneyFormat.format(prev)),
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = NUMERIC_FEATURES),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (charts.fees.amount.minor > 0L) {
                Spacer(Modifier.height(Spacing.half))
                FeeChip(charts.fees, c.onOpenFigure)
            }
        }
        Spacer(Modifier.height(Spacing.x2))
        ChartTitle(
            stringResource(R.string.charts_pace_title),
            stringResource(if (pace.previous != null) R.string.charts_pace_stated else R.string.charts_pace_stated_alone),
        )
        Spacer(Modifier.height(Spacing.x1))
        val day = pace.days.size
        val running = pace.running
        val spoken = if (pace.previous != null) {
            stringResource(
                R.string.charts_pace_spoken_previous, codes.godwill.themis.ui.format.TimeFormat.month(pace.month), SpokenMoney.amount(pace.spent), day,
                SpokenMoney.amount(UiMoney(pace.previous.getOrElse(day - 1) { pace.previous.lastOrNull() ?: 0L })),
                SpokenMoney.amount(UiMoney(pace.previous.lastOrNull() ?: 0L)),
            )
        } else {
            stringResource(R.string.charts_pace_spoken, codes.godwill.themis.ui.format.TimeFormat.month(pace.month), SpokenMoney.amount(pace.spent), day)
        }
        if (asTable) {
            ChartTable(
                ChartTableUi(
                    listOf(stringResource(R.string.charts_col_day), stringResource(R.string.charts_col_amount), stringResource(R.string.charts_col_running)),
                    pace.days.mapIndexed { i, d ->
                        TableRowUi(
                            d.label, listOf(MoneyFormat.format(d.amount), MoneyFormat.format(UiMoney(running[i]))),
                            "${d.label}, ${SpokenMoney.amount(d.amount)}, ${SpokenMoney.amount(UiMoney(running[i]))} so far", d.figureId, d.count,
                        )
                    }.asReversed(),
                ),
                c.onOpenFigure,
            )
        } else {
            Column(Modifier.padding(horizontal = Spacing.x2).semantics { contentDescription = spoken }) {
                PaceChart(pace, todayDay, c.onOpenFigure)
            }
            if (pace.previous == null && charts.spent.amount.minor != 0L) ChartNote(stringResource(R.string.charts_pace_no_previous))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.x1), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { asTable = !asTable }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                Text(stringResource(if (asTable) R.string.charts_see_chart else R.string.charts_see_table))
            }
        }
    }
}

/** "+ KSh 320 in fees": the printed fees on top of the spending, a 48 dp chip that opens them. */
@Composable
private fun FeeChip(fees: ChartItemUi, onOpenFigure: (String) -> Unit) {
    val id = fees.figureId
    val spoken = stringResource(R.string.charts_fees_chip, SpokenMoney.amount(fees.amount))
    Row(
        Modifier
            .heightIn(min = Spacing.touchTarget)
            .then(if (id != null) Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.summary_open_figure)) { onOpenFigure(id) } else Modifier)
            .clearAndSetSemantics { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .clip(CircleShape)
                .background(Themis.semantic.fee.container)
                .padding(horizontal = Spacing.x1_5, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(ThemisIcons.Fee, contentDescription = null, tint = Themis.semantic.fee.onContainer, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(R.string.charts_fees_chip, MoneyFormat.format(fees.amount)),
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = NUMERIC_FEATURES),
                color = Themis.semantic.fee.onContainer,
            )
            if (id != null) Icon(ThemisIcons.ChevronRight, contentDescription = null, tint = Themis.semantic.fee.onContainer, modifier = Modifier.size(16.dp))
        }
    }
}

// ---------------------------------------------------------------- What moved

@Composable
private fun MovedCard(charts: InsightChartsUi, c: StoryContext, modifier: Modifier) {
    val movers = charts.movers
    val notes = c.state.headline + c.fresh(InsightSection.CHANGES)
    val summary = stringResource(
        R.string.charts_movers_spoken,
        movers.joinToString("; ") { m -> "${m.label} ${if (m.change.minor > 0) "+" else ""}${SpokenMoney.amount(m.change)}" },
    )
    ChartCard(
        title = stringResource(R.string.charts_movers_title),
        stated = stringResource(R.string.charts_movers_stated),
        summary = summary,
        onOpenFigure = c.onOpenFigure,
        modifier = modifier,
        table = if (movers.isEmpty()) null else ChartTableUi(
            listOf(stringResource(R.string.charts_col_category), stringResource(R.string.charts_col_month), stringResource(R.string.charts_col_change)),
            movers.map { m ->
                TableRowUi(
                    m.label, listOf(MoneyFormat.format(m.current), (if (m.change.minor > 0) "+" else "") + MoneyFormat.format(m.change)),
                    "${m.label}, ${SpokenMoney.amount(m.current)}, change ${SpokenMoney.amount(m.change)}", m.figureId,
                )
            },
        ),
        tableKey = "moved-${charts.month}",
        footer = { Notes(notes, c, limit = 2, title = if (movers.isNotEmpty() && notes.isNotEmpty()) stringResource(R.string.charts_notes_headline) else null) },
    ) {
        if (movers.isNotEmpty()) MoverBars(movers, c.onOpenFigure)
    }
}

// ---------------------------------------------------------------- Where it went

@Composable
private fun WhereCard(c: StoryContext, modifier: Modifier) {
    val chart = c.charts?.categories
    val notes = c.fresh(InsightSection.WHERE_IT_GOES, InsightSection.PURPOSES)
    if (chart == null) {
        NotesCard(stringResource(R.string.charts_where_title), notes, c, modifier, empty = R.string.insights_section_where_empty)
        return
    }
    val named = chart.bars.count { it.rest == 0 && !it.unnamed } + chart.bars.sumOf { it.rest }
    val labels = chart.bars.map { rankedLabel(it, people = false) }
    ChartCard(
        title = stringResource(R.string.charts_where_title),
        stated = pluralStringResource(R.plurals.charts_where_stated, named, named, MoneyFormat.format(chart.total)),
        summary = stringResource(R.string.charts_where_spoken, rankedSpoken(chart, labels)),
        onOpenFigure = c.onOpenFigure,
        modifier = modifier,
        table = rankedTable(chart, labels, stringResource(R.string.charts_col_category)),
        tableKey = "where-${chart.total}",
        footer = { Notes(notes, c, limit = 1) },
    ) {
        RankedBars(chart, c.onOpenFigure, glyphs = true, labelFor = { rankedLabel(it, people = false) })
    }
}

@Composable
private fun rankedTable(chart: RankedChartUi, labels: List<String>, first: String): ChartTableUi = ChartTableUi(
    listOf(first, stringResource(R.string.charts_col_amount), stringResource(R.string.charts_col_share)),
    chart.bars.mapIndexed { i, b ->
        TableRowUi(
            labels[i], listOf(MoneyFormat.format(b.item.amount), PercentFormat.share(b.shareBp)),
            "${labels[i]}, ${SpokenMoney.amount(b.item.amount)}, ${PercentFormat.share(b.shareBp)}", b.item.figureId, b.item.count,
        )
    },
)

private fun rankedSpoken(chart: RankedChartUi, labels: List<String>): String =
    chart.bars.mapIndexed { i, b -> "${labels[i]} ${SpokenMoney.amount(b.item.amount)}, ${PercentFormat.share(b.shareBp)}" }.joinToString("; ")

// ---------------------------------------------------------------- When

@Composable
private fun WeekCard(charts: InsightChartsUi, c: StoryContext, modifier: Modifier) {
    val items = charts.weekdays
    ChartCard(
        title = stringResource(R.string.charts_week_title),
        stated = stringResource(R.string.charts_week_stated),
        summary = stringResource(R.string.charts_week_spoken, items.joinToString("; ") { "${it.label} ${SpokenMoney.amount(it.amount)}" }),
        onOpenFigure = c.onOpenFigure,
        modifier = modifier,
        table = simpleTable(items, stringResource(R.string.charts_col_day)),
        tableKey = "week-${charts.month}",
    ) {
        ColumnChart(items, c.onOpenFigure, key = "week-${charts.month}")
    }
}

@Composable
private fun CalendarCard(charts: InsightChartsUi, c: StoryContext, modifier: Modifier) {
    val cal = charts.calendar
    val known = cal.cells.take(cal.known)
    val top = known.withIndex().filter { it.value.amount.minor > 0 }.maxByOrNull { it.value.amount.minor }
    val monthName = codes.godwill.themis.ui.format.TimeFormat.month(cal.month)
    val stated = top?.let { stringResource(R.string.charts_calendar_stated, it.value.label, MoneyFormat.format(it.value.amount)) }
        ?: stringResource(R.string.charts_calendar_stated_none)
    val spoken = top?.let {
        stringResource(R.string.charts_calendar_spoken, monthName, known.count { d -> d.amount.minor > 0 }, it.value.label, SpokenMoney.amount(it.value.amount))
    } ?: stringResource(R.string.charts_calendar_spoken_none, monthName)
    ChartCard(
        title = stringResource(R.string.charts_calendar_title),
        stated = stated,
        summary = spoken,
        onOpenFigure = c.onOpenFigure,
        modifier = modifier,
        table = simpleTable(known.filter { it.amount.minor != 0L }, stringResource(R.string.charts_col_day)),
        tableKey = "calendar-${charts.month}",
    ) {
        CalendarHeatmap(cal, c.today.dayOfMonth.takeIf { c.current }, c.onOpenFigure)
    }
}

@Composable
private fun HoursCard(charts: InsightChartsUi, c: StoryContext, modifier: Modifier) {
    val items = charts.hours
    val busiest = items.withIndex().filter { it.value.amount.minor > 0 }.sortedByDescending { it.value.amount.minor }.take(3)
        .joinToString("; ") { "${it.value.label} ${SpokenMoney.amount(it.value.amount)}" }
    ChartCard(
        title = stringResource(R.string.charts_hours_title),
        stated = stringResource(R.string.charts_hours_stated),
        summary = stringResource(R.string.charts_hours_spoken, busiest),
        onOpenFigure = c.onOpenFigure,
        modifier = modifier,
        table = simpleTable(items.filter { it.amount.minor != 0L }, stringResource(R.string.charts_col_hour)),
        tableKey = "hours",
        footer = { Notes(c.fresh(InsightSection.TIMING), c, limit = 1) },
    ) {
        ColumnChart(items, c.onOpenFigure, height = 120.dp, valueLabels = false, axisLabels = { i -> if (i % 6 == 0) items[i].label else null }, key = "hours")
    }
}

@Composable
private fun simpleTable(items: List<ChartItemUi>, first: String): ChartTableUi = ChartTableUi(
    listOf(first, stringResource(R.string.charts_col_amount)),
    items.map { TableRowUi(it.label, listOf(MoneyFormat.format(it.amount)), "${it.label}, ${SpokenMoney.amount(it.amount)}", it.figureId, it.count) },
)

// ---------------------------------------------------------------- Who

@Composable
private fun WhoCard(c: StoryContext, modifier: Modifier) {
    val chart = c.charts?.payees
    val notes = c.fresh(InsightSection.PEOPLE, InsightSection.PLACES)
    if (chart == null) {
        NotesCard(stringResource(R.string.charts_who_title), notes, c, modifier, empty = R.string.insights_section_people_empty)
        return
    }
    val labels = chart.bars.map { rankedLabel(it, people = true) }
    ChartCard(
        title = stringResource(R.string.charts_who_title),
        stated = stringResource(R.string.charts_who_stated, MoneyFormat.format(chart.total)),
        summary = stringResource(R.string.charts_who_spoken, rankedSpoken(chart, labels)),
        onOpenFigure = c.onOpenFigure,
        modifier = modifier,
        table = rankedTable(chart, labels, stringResource(R.string.charts_col_who)),
        tableKey = "who-${chart.total}",
        footer = { Notes(notes, c, limit = 1) },
    ) {
        RankedBars(chart, c.onOpenFigure, labelFor = { rankedLabel(it, people = true) })
    }
}

/** Where this month's money came from, by who paid it: the bars add up to the month's money in. */
@Composable
private fun IncomeCard(chart: RankedChartUi, c: StoryContext, modifier: Modifier) {
    val labels = chart.bars.map { rankedLabel(it, people = true) }
    ChartCard(
        title = stringResource(R.string.charts_income_title),
        stated = stringResource(R.string.charts_income_stated, MoneyFormat.format(chart.total)),
        summary = stringResource(R.string.charts_income_spoken, rankedSpoken(chart, labels)),
        onOpenFigure = c.onOpenFigure,
        modifier = modifier,
        table = rankedTable(chart, labels, stringResource(R.string.charts_col_from)),
        tableKey = "income-${chart.total}",
    ) {
        RankedBars(chart, c.onOpenFigure, labelFor = { rankedLabel(it, people = true) })
    }
}

/** The regulars (whole history, by how often) and the places, with the habit observations. */
@Composable
private fun RegularsCard(c: StoryContext, modifier: Modifier) {
    val lists = listsOf(c, InsightSection.HABITS, InsightSection.PLACES)
    ThemisCard(modifier.fillMaxWidth(), contentPadding = PaddingValues(top = Spacing.x2, bottom = Spacing.x1)) {
        ChartTitle(stringResource(R.string.charts_regulars_title), stringResource(R.string.charts_regulars_stated))
        lists.forEach { l -> BarList(l, c.onOpenFigure, Modifier.padding(top = Spacing.half)) }
        Notes(c.fresh(InsightSection.HABITS), c, limit = 1)
    }
}

private fun listsOf(c: StoryContext, vararg s: InsightSection) = s.flatMap { c.section(it)?.lists.orEmpty() }.filter { it.bars.isNotEmpty() }

// ---------------------------------------------------------------- Money in, money out; trends

@Composable
private fun FlowCard(charts: InsightChartsUi, c: StoryContext, modifier: Modifier) {
    val flows = charts.flows
    val rows = flows.map { f ->
        val name = codes.godwill.themis.ui.format.TimeFormat.month(f.month)
        TableRowUi(
            name + if (f.partial) "*" else "",
            listOf(MoneyFormat.format(f.moneyIn.amount), MoneyFormat.format(f.out), MoneyFormat.format(f.net)),
            if (f.refunds.amount.minor != 0L) {
                stringResource(R.string.charts_flow_month_spoken_refunds, name, SpokenMoney.amount(f.moneyIn.amount), SpokenMoney.amount(f.out), SpokenMoney.amount(f.refunds.amount), SpokenMoney.amount(f.net))
            } else {
                stringResource(R.string.charts_flow_month_spoken, name, SpokenMoney.amount(f.moneyIn.amount), SpokenMoney.amount(f.out), SpokenMoney.amount(f.net))
            },
            (f.outAll ?: f.spent).figureId, (f.outAll ?: f.spent).count,
        )
    }
    ChartCard(
        title = stringResource(R.string.charts_flow_title),
        stated = stringResource(R.string.charts_flow_stated),
        summary = stringResource(R.string.charts_flow_spoken, rows.joinToString("; ") { it.spoken }),
        onOpenFigure = c.onOpenFigure,
        modifier = modifier,
        table = ChartTableUi(
            listOf(stringResource(R.string.charts_col_month), stringResource(R.string.charts_col_in), stringResource(R.string.charts_col_out), stringResource(R.string.charts_col_left)),
            rows.asReversed(),
        ),
        tableKey = "flow-${charts.month}",
        footer = {
            if (flows.any { it.partial }) ChartNote(stringResource(R.string.charts_flow_partial))
            // Out is gross, as on Home; what came back is in Left, said so the figures visibly meet.
            if (flows.any { it.refunds.amount.minor != 0L }) ChartNote(stringResource(R.string.charts_flow_refunds_note))
        },
    ) {
        FlowChart(flows, c.onOpenFigure)
    }
}

@Composable
private fun TrendsCard(charts: InsightChartsUi, c: StoryContext, modifier: Modifier) {
    val months = charts.flows.size
    val rows = charts.trends.flatMap { t -> t.months.map { m -> TableRowUi("${t.label}, ${m.label}", listOf(MoneyFormat.format(m.amount)), "${t.label}, ${m.label}, ${SpokenMoney.amount(m.amount)}", m.figureId, m.count) } }
    ChartCard(
        title = stringResource(R.string.charts_trends_title),
        stated = pluralStringResource(R.plurals.charts_trends_stated, months, months),
        summary = stringResource(R.string.charts_trends_title) + ". " + charts.trends.map { t ->
            val latest = SpokenMoney.amount(t.months.last().amount)
            val avg = t.average
            if (avg != null) stringResource(R.string.charts_trends_spoken, t.label, latest, SpokenMoney.amount(avg)) else stringResource(R.string.charts_trends_spoken_new, t.label, latest)
        }.joinToString(". "),
        onOpenFigure = c.onOpenFigure,
        modifier = modifier,
        table = ChartTableUi(listOf(stringResource(R.string.charts_col_category), stringResource(R.string.charts_col_amount)), rows),
        tableKey = "trends-${charts.month}",
    ) {
        SmallMultiples(charts.trends, columns = if (androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.5f) 1 else 2, onOpenFigure = c.onOpenFigure, currentIsRunning = c.current)
    }
}

/** Thin data: what will appear, and when, so a new owner knows the screen grows with them. */
@Composable
private fun MoreSoonCard(charts: InsightChartsUi, modifier: Modifier) {
    ThemisCard(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(ThemisIcons.Spark, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(Spacing.x1))
            Text(stringResource(R.string.charts_more_soon_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        }
        Spacer(Modifier.height(Spacing.x1))
        if (charts.flows.size < 2) {
            Text(stringResource(R.string.charts_more_soon_flows), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(Spacing.half))
        }
        Text(stringResource(R.string.charts_more_soon_trends), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ---------------------------------------------------------------- Fees, coming up, worth a look

@Composable
private fun FeesBlock(c: StoryContext, modifier: Modifier) {
    val useful = c.state.useful.takeIf { c.current }
    val notes = c.fresh(InsightSection.MOVING_MONEY_COST, InsightSection.WALLET_FUNDING)
    Column(Modifier.fillMaxWidth()) {
        useful?.feeRoutes?.let { f -> UsefulFeeRoutesCard(f, c.onOpenFigure, modifier) }
        if (notes.isNotEmpty() || useful?.feeRoutes == null) {
            val fees = c.charts?.fees
            NotesCard(
                stringResource(R.string.charts_fees_title), notes, c, modifier,
                stated = fees?.let { if (it.amount.minor > 0) stringResource(R.string.charts_fees_stated, MoneyFormat.format(it.amount)) else stringResource(R.string.charts_fees_none) },
            )
        }
    }
}

@Composable
private fun ComingBlock(c: StoryContext, modifier: Modifier) {
    val due = c.state.useful.comingUp.takeIf { c.current }.orEmpty()
    val notes = c.fresh(InsightSection.RECURRING)
    Column(Modifier.fillMaxWidth()) {
        if (due.isNotEmpty()) UsefulComingUpCard(due, c.today, c.onOpenFigure, modifier)
        if (notes.isNotEmpty() || due.isEmpty()) NotesCard(stringResource(if (due.isEmpty()) R.string.charts_coming_title else R.string.insights_section_recurring), notes, c, modifier, empty = R.string.insights_section_recurring_empty)
    }
}

@Composable
private fun LookBlock(c: StoryContext, modifier: Modifier) {
    val heads = c.state.useful.headsUp.takeIf { c.current }
    val notes = c.fresh(InsightSection.STANDS_OUT)
    Column(Modifier.fillMaxWidth()) {
        heads?.let { UsefulHeadsUpCard(it, c.onOpenFigure, modifier) }
        if (notes.isNotEmpty() || heads == null) NotesCard(stringResource(R.string.charts_look_title), notes, c, modifier, empty = R.string.insights_section_stands_out_empty)
    }
}

@Composable
private fun CompleteCard(c: StoryContext, modifier: Modifier) {
    val section = c.section(InsightSection.COMPLETENESS) ?: return
    NotesCard(stringResource(R.string.charts_complete_title), section.observations, c, modifier, empty = R.string.insights_section_completeness_empty) {
        section.coverageBp?.let { bp -> CoverageBar(bp, targetBp = null, Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1)) }
        if (c.onLabelRest != null) {
            ThemisButton(
                stringResource(R.string.insights_label_rest),
                onClick = c.onLabelRest,
                emphasis = ButtonEmphasis.TONAL,
                modifier = Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1),
            )
        }
    }
}

// ---------------------------------------------------------------- Observations

/** A card of observations with its title; with nothing to say, the section's own calm line. */
@Composable
private fun NotesCard(
    title: String,
    notes: List<ObservationUi>,
    c: StoryContext,
    modifier: Modifier,
    stated: String? = null,
    /** The calm line when there is nothing to say. */
    empty: Int = R.string.insights_section_fees_empty,
    extra: @Composable ColumnScope.() -> Unit = {},
) {
    ThemisCard(modifier.fillMaxWidth(), contentPadding = PaddingValues(top = Spacing.x2, bottom = Spacing.x1)) {
        ChartTitle(title, stated)
        if (notes.isEmpty() && stated == null) {
            Text(
                stringResource(empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1),
            )
        }
        Notes(notes, c, limit = 3)
        extra()
    }
}

/** Observations as sentences, strongest first, the first [limit] shown and the rest on request. */
@Composable
private fun Notes(notes: List<ObservationUi>, c: StoryContext, limit: Int, title: String? = null) {
    if (notes.isEmpty()) return
    var expanded by rememberSaveable(notes.firstOrNull()?.id) { mutableStateOf(false) }
    if (title != null) {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = Spacing.x2, end = Spacing.x2, top = Spacing.x2).semantics { heading() },
        )
    }
    val shown = if (expanded) notes else notes.take(limit)
    shown.forEach { o -> Note(o, c) }
    val more = notes.size - limit
    if (more > 0) {
        TextButton(
            onClick = { expanded = !expanded },
            modifier = Modifier.padding(horizontal = Spacing.x1).heightIn(min = Spacing.touchTarget),
        ) { Text(if (expanded) stringResource(R.string.insights_show_fewer) else pluralStringResource(R.plurals.insights_show_more, more, more)) }
    }
}

/** "Worked out on this phone": the promise, quietly, with the lock. */
@Composable
private fun OnDevice() {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.x3, vertical = Spacing.x2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(ThemisIcons.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(Spacing.x1))
        Text(stringResource(R.string.insights_on_device), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * One observation under a chart: the sentence (its amounts are links) and a chip per amount, each
 * a 48 dp target that opens the entries, so an inline link is never the only way in. Tighter than
 * a headline card, so the chart stays the hero.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Note(o: ObservationUi, c: StoryContext) {
    val rendered = androidx.compose.runtime.remember(o, c.words) { codes.godwill.themis.ui.format.InsightRenderer.render(o, c.words) } ?: return
    Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1)) {
        codes.godwill.themis.ui.components.ObservationText(rendered, emphasised = o.emphasised, onOpenFigure = c.onOpenFigure, style = MaterialTheme.typography.bodyMedium)
        o.note?.let { codes.godwill.themis.ui.components.ConfidenceNoteLabel(it, Modifier.padding(top = Spacing.half)) }
        val openable = o.openable()
        if (openable.isNotEmpty()) {
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.x1)) {
                openable.forEach { (_, money) -> codes.godwill.themis.ui.components.FigureChip(money.amount, c.counts(money.figureId!!)) { c.onOpenFigure(money.figureId) } }
            }
        }
    }
}

/** The list's item keys, in order, as [InsightsScreen] lays them out one column or two wide. */
internal fun insightsKeys(empty: Boolean, hero: Boolean, wide: Boolean, blocks: List<String>): List<String> = buildList {
    add("month")
    if (empty) { add("empty"); return@buildList }
    if (hero) add("hero")
    if (wide) add("columns") else addAll(blocks)
    add("on-device")
    add("end")
}

/**
 * Where the list should open after switching layouts, given the key at the top before ([top]) and
 * the new layout's [keys]: the same item if it is still there; a card that moved into the two
 * columns, the columns; the columns, the first card. Null to leave the list where it is.
 */
internal fun insightsAnchor(top: Any?, keys: List<String>): Int? {
    if (top == null) return null
    keys.indexOf(top).takeIf { it >= 0 }?.let { return it }
    val fixed = setOf("month", "hero", "on-device", "end", "empty")
    return when {
        top == "columns" -> keys.indexOfFirst { it !in fixed }.takeIf { it >= 0 }
        top !in fixed -> keys.indexOf("columns").takeIf { it >= 0 }
        else -> null
    }
}
