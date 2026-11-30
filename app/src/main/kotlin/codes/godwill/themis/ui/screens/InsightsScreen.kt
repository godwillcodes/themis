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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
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
import codes.godwill.themis.ui.components.BarList
import codes.godwill.themis.ui.components.CoverageBar
import codes.godwill.themis.ui.components.EmptyState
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
 * The insights: the handful that changed most this month as cards, then the twelve questions in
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
    LazyColumn(modifier.fillMaxSize(), state = listState, contentPadding = contentPadding) {
        item(key = "month") {
            Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.x1, vertical = Spacing.x1), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onPreviousMonth, enabled = canGoBack) {
                    Icon(ThemisIcons.ChevronLeft, contentDescription = stringResource(R.string.overview_previous_month))
                }
                Text(
                    TimeFormat.month(state.month),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                IconButton(onClick = onNextMonth, enabled = canGoForward) {
                    Icon(ThemisIcons.ChevronRight, contentDescription = stringResource(R.string.overview_next_month))
                }
            }
        }
        if (empty) {
            item(key = "empty") {
                EmptyState(ThemisIcons.Insights, stringResource(R.string.insights_empty_title), stringResource(R.string.insights_empty_body))
            }
            return@LazyColumn
        }
        item(key = "headline-title") { BigHeading(stringResource(R.string.insights_headline)) }
        if (state.headline.isEmpty()) {
            item(key = "headline-empty") { Quiet(stringResource(R.string.insights_headline_empty)) }
        }
        items(state.headline, key = { "h-${it.id}" }) { o ->
            ObservationCard(
                o, words, counts, onOpenFigure,
                headline = true,
                modifier = Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1),
            )
        }
        item(key = "on-device") { Quiet(stringResource(R.string.insights_on_device)) }

        state.sections.forEach { section ->
            item(key = "s-${section.section}") {
                Section(section, words, counts, onOpenFigure, onLabelRest)
            }
        }
        item(key = "end") { Spacer(Modifier.height(Spacing.x3)) }
    }
}

@Composable
private fun BigHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(start = Spacing.x2, end = Spacing.x2, top = Spacing.x2, bottom = Spacing.x1).semantics { heading() },
    )
}

@Composable
private fun Quiet(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1),
    )
}

/** One question: its title, then what the data says, or a plain line when it says nothing yet. */
@Composable
private fun Section(
    section: InsightSectionUi,
    words: InsightWords,
    counts: (String) -> Int,
    onOpenFigure: (String) -> Unit,
    onLabelRest: (() -> Unit)?,
) {
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(Modifier.padding(top = Spacing.x2), color = MaterialTheme.colorScheme.outlineVariant)
        BigHeading(stringResource(section.section.title))
        if (section.isEmpty) {
            Quiet(stringResource(section.section.empty))
            return@Column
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
            TextButton(
                onClick = onLabelRest,
                modifier = Modifier.padding(horizontal = Spacing.x1).heightIn(min = Spacing.touchTarget),
            ) { Text(stringResource(R.string.insights_label_rest)) }
        }
    }
}

private const val SECTION_LIMIT = 4
