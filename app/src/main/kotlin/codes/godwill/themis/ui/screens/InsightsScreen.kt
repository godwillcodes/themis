package codes.godwill.themis.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import codes.godwill.themis.R
import codes.godwill.themis.ui.screens.parts.UsefulComingUpCard
import codes.godwill.themis.ui.screens.parts.UsefulFeeRoutesCard
import codes.godwill.themis.ui.screens.parts.UsefulHeadsUpCard
import codes.godwill.themis.ui.components.BarList
import codes.godwill.themis.ui.components.CoverageBar
import codes.godwill.themis.ui.components.EmptyState
import codes.godwill.themis.ui.components.ButtonEmphasis
import codes.godwill.themis.ui.components.SectionHeader
import codes.godwill.themis.ui.components.ThemisButton
import codes.godwill.themis.ui.components.ThemisCard
import codes.godwill.themis.ui.components.skinBackdrop
import codes.godwill.themis.ui.theme.HeaderTreatment
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.components.HourChart
import codes.godwill.themis.ui.components.ObservationCard
import codes.godwill.themis.ui.components.WeekChart
import codes.godwill.themis.ui.components.rememberInsightWords
import codes.godwill.themis.ui.format.InsightWords
import codes.godwill.themis.ui.format.TimeFormat
import codes.godwill.themis.ui.model.InsightSectionUi
import codes.godwill.themis.ui.model.InsightSection
import codes.godwill.themis.ui.model.InsightsUi
import codes.godwill.themis.ui.model.SmallChartKind
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.ThemisIcons
import java.time.LocalDate

/**
 * Insights, on the skin's backdrop: the handful that changed most this month as cards, then the twelve questions in
 * order, each answered with observations rendered from the core's templates, and charts drawn
 * to scale where a picture says more. Every amount opens the entries behind it.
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
    val empty = state.headline.isEmpty() && state.sections.all { it.isEmpty }
    LazyColumn(modifier.fillMaxSize().skinBackdrop(), state = listState, contentPadding = contentPadding) {
        item(key = "month") { InsightsHeader(state, onPreviousMonth, onNextMonth, canGoBack, canGoForward) }
        if (empty) {
            item(key = "empty") {
                EmptyState(ThemisIcons.Insights, stringResource(R.string.insights_empty_title), stringResource(R.string.insights_empty_body))
            }
            return@LazyColumn
        }
        item(key = "headline-title") { SectionHeader(stringResource(R.string.insights_headline)) }
        if (state.headline.isEmpty()) {
            item(key = "headline-empty") { Quiet(stringResource(R.string.insights_headline_empty)) }
        }
        itemsIndexed(state.headline, key = { _, o -> "h-${o.id}" }) { i, o ->
            ObservationCard(
                o, words, counts, onOpenFigure,
                headline = true,
                modifier = Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1),
            )
        }
        // What to do with this month (the pace is on home): only for the month running now, as each is about today.
        val useful = state.useful.takeIf { state.month == java.time.YearMonth.from(today) }
        if (useful != null) {
            val card = Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1)
            if (useful.comingUp.isNotEmpty()) item(key = "u-coming") { UsefulComingUpCard(useful.comingUp, today, onOpenFigure, card) }
            useful.feeRoutes?.let { f -> item(key = "u-fees") { UsefulFeeRoutesCard(f, onOpenFigure, card) } }
            useful.headsUp?.let { h -> item(key = "u-heads") { UsefulHeadsUpCard(h, onOpenFigure, card) } }
        }
        state.sections.forEach { section ->
            item(key = "s-${section.section}") {
                Section(section, words, counts, onOpenFigure, onLabelRest)
            }
        }
        item(key = "on-device") { OnDevice() }
        item(key = "end") { Spacer(Modifier.height(Spacing.x3)) }
    }
}

/** The month in big type with what this page is, and the month steps. */
@Composable
private fun InsightsHeader(state: InsightsUi, onPreviousMonth: () -> Unit, onNextMonth: () -> Unit, canGoBack: Boolean, canGoForward: Boolean) {
    val bold = Themis.look.header == HeaderTreatment.SHOUT
    Row(
        Modifier.fillMaxWidth().padding(start = Spacing.x2, end = Spacing.half, top = Spacing.x1, bottom = Spacing.x1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.insights_title),
                style = if (bold) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            Text(TimeFormat.month(state.month), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onPreviousMonth, enabled = canGoBack) {
            Icon(ThemisIcons.ChevronLeft, contentDescription = stringResource(R.string.overview_previous_month))
        }
        IconButton(onClick = onNextMonth, enabled = canGoForward) {
            Icon(ThemisIcons.ChevronRight, contentDescription = stringResource(R.string.overview_next_month))
        }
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

@Composable
private fun Quiet(text: String, modifier: Modifier = Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1)) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

/**
 * One question as a card in the skin's material: its title, then what the data says, or one
 * plain line when it says nothing yet. Charts are drawn to scale; every amount opens its entries.
 */
@Composable
private fun Section(
    section: InsightSectionUi,
    words: InsightWords,
    counts: (String) -> Int,
    onOpenFigure: (String) -> Unit,
    onLabelRest: (() -> Unit)?,
) {
    ThemisCard(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1),
        contentPadding = PaddingValues(top = Spacing.x2, bottom = Spacing.x1),
    ) {
        Text(
            stringResource(section.section.title),
            style = if (Themis.look.header == HeaderTreatment.SHOUT) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = Spacing.x2).semantics { heading() },
        )
        if (section.isEmpty) {
            Quiet(stringResource(section.section.empty))
            return@ThemisCard
        }
        // A long section shows its first few, strongest-first as the core orders them, and the rest on request.
        var expanded by rememberSaveable(section.section) { mutableStateOf(false) }
        val shown = if (expanded) section.observations else section.observations.take(SECTION_LIMIT)
        shown.forEach { o -> ObservationCard(o, words, counts, onOpenFigure) }
        val more = section.observations.size - SECTION_LIMIT
        if (more > 0) {
            TextButton(
                onClick = { expanded = !expanded },
                modifier = Modifier.padding(horizontal = Spacing.x1).heightIn(min = Spacing.touchTarget),
            ) { Text(if (expanded) stringResource(R.string.insights_show_fewer) else pluralStringResource(R.plurals.insights_show_more, more, more)) }
        }
        // The labelled share, to scale; the sentence above says it in words.
        section.coverageBp?.let { bp -> CoverageBar(bp, targetBp = null, Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1)) }
        section.charts.forEach { chart ->
            when (chart.kind) {
                SmallChartKind.DAY_OF_WEEK -> WeekChart(chart, onOpenFigure)
                SmallChartKind.HOUR_OF_DAY -> HourChart(chart)
            }
        }
        section.lists.forEach { list -> BarList(list, onOpenFigure, Modifier.padding(top = Spacing.x1)) }
        if (section.section == InsightSection.COMPLETENESS && onLabelRest != null) {
            ThemisButton(
                stringResource(R.string.insights_label_rest),
                onClick = onLabelRest,
                emphasis = ButtonEmphasis.TONAL,
                modifier = Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1),
            )
        }
    }
}

private const val SECTION_LIMIT = 4
