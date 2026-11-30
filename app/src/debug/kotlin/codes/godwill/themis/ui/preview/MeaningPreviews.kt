package codes.godwill.themis.ui.preview

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import codes.godwill.themis.ui.components.BarList
import codes.godwill.themis.ui.components.CoverageBar
import codes.godwill.themis.ui.components.HourChart
import codes.godwill.themis.ui.components.ObservationCard
import codes.godwill.themis.ui.components.UnlabelledChip
import codes.godwill.themis.ui.components.WeekChart
import codes.godwill.themis.ui.components.rememberInsightWords
import codes.godwill.themis.ui.model.ConfidenceUi
import codes.godwill.themis.ui.model.InsightSection
import codes.godwill.themis.ui.model.SmallChartKind
import codes.godwill.themis.ui.screens.CategoryPickerContent
import codes.godwill.themis.ui.screens.EntryListScreen
import codes.godwill.themis.ui.screens.FirstRunScreen
import codes.godwill.themis.ui.screens.InsightsScreen
import codes.godwill.themis.ui.screens.UnlabelledScreen
import codes.godwill.themis.ui.model.UnlabelledUi

/* Previews only: the debug source set, never the release build. Data from SampleMeaning. */

@ThemisScreenPreviews
@Composable
private fun InsightsScreenPreview() = PreviewScreen {
    InsightsScreen(SampleMeaning.insights, SampleMeaning.today, onOpenFigure = {}, onPreviousMonth = {}, onNextMonth = {}, onLabelRest = {})
}

@ThemisScreenPreviews
@Composable
private fun InsightsScreenQuietMonthPreview() = PreviewScreen {
    InsightsScreen(SampleMeaning.emptyInsights, SampleMeaning.today, onOpenFigure = {}, onPreviousMonth = {}, onNextMonth = {})
}

@ThemisScreenPreviews
@Composable
private fun EntryListSumPreview() = PreviewScreen {
    EntryListScreen(SampleMeaning.sumFigure, SampleMeaning.insights, SampleMeaning.today, onBack = {}, onRowClick = {})
}

@ThemisScreenPreviews
@Composable
private fun EntryListDerivedPreview() = PreviewScreen {
    val figure = SampleMeaning.derivedFigure ?: SampleMeaning.sumFigure
    EntryListScreen(figure, SampleMeaning.insights, SampleMeaning.today, onBack = {}, onRowClick = {})
}

@ThemisScreenPreviews
@Composable
private fun FirstRunPreview() = PreviewScreen {
    FirstRunScreen(SampleMeaning.firstRun, onAnswer = { _, _ -> }, onOther = {}, onSkipGroup = {}, onShowSkipped = {}, onClose = {})
}

@ThemisScreenPreviews
@Composable
private fun FirstRunReachedPreview() = PreviewScreen {
    FirstRunScreen(SampleMeaning.firstRunReached, onAnswer = { _, _ -> }, onOther = {}, onSkipGroup = {}, onShowSkipped = {}, onClose = {})
}

@ThemisScreenPreviews
@Composable
private fun FirstRunAllSkippedPreview() = PreviewScreen {
    val s = SampleMeaning.firstRun
    FirstRunScreen(s, onAnswer = { _, _ -> }, onOther = {}, onSkipGroup = {}, onShowSkipped = {}, onClose = {}, hidden = s.groups.map { it.id }.toSet(), skippedCount = s.groups.size)
}

@ThemisScreenPreviews
@Composable
private fun UnlabelledPreview() = PreviewScreen {
    UnlabelledScreen(SampleMeaning.unlabelled, onBack = {}, onLabel = {})
}

@ThemisScreenPreviews
@Composable
private fun UnlabelledEmptyPreview() = PreviewScreen {
    UnlabelledScreen(UnlabelledUi(emptyList()), onBack = {}, onLabel = {})
}

@ThemisScreenPreviews
@Composable
private fun GroupPickerPreview() = PreviewScreen {
    CategoryPickerContent(SampleMeaning.groupPicker, onAnswer = {})
}

@ThemisPreviews
@Composable
private fun ObservationCardsPreview() = PreviewSurface {
    val words = rememberInsightWords(SampleMeaning.today)
    val all = SampleMeaning.insights
    val headline = all.headline.firstOrNull() ?: all.sections.flatMap { it.observations }.first()
    ObservationCard(headline, words, { all.figures[it]?.count ?: 0 }, {}, headline = true)
    // The same observation on thin data: labelled "Early days", figures not emphasised.
    ObservationCard(headline.copy(confidence = ConfidenceUi.LOW, isComparison = true), words, { 0 }, {}, headline = true)
}

@ThemisPreviews
@Composable
private fun ChartsPreview() = PreviewSurface {
    val sections = SampleMeaning.insights.sections
    Column {
        sections.first { it.section == InsightSection.WHERE_IT_GOES }.lists.forEach { BarList(it, {}) }
        sections.first { it.section == InsightSection.TIMING }.charts.forEach {
            if (it.kind == SmallChartKind.DAY_OF_WEEK) WeekChart(it, {}) else HourChart(it)
        }
    }
}

@ThemisPreviews
@Composable
private fun CoverageAndChipPreview() = PreviewSurface {
    CoverageBar(7_200, 9_000)
    CoverageBar(9_400, 9_000)
    UnlabelledChip()
}
