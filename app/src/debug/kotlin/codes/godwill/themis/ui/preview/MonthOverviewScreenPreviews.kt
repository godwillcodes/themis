package codes.godwill.themis.ui.preview

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.*
import codes.godwill.themis.ui.components.*
import codes.godwill.themis.ui.components.EmptyState
import codes.godwill.themis.ui.components.MonthSummaryCard
import codes.godwill.themis.ui.components.SectionHeader
import codes.godwill.themis.ui.components.TransactionRow
import codes.godwill.themis.ui.components.sharedAmount
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.format.TimeFormat
import codes.godwill.themis.ui.model.*
import codes.godwill.themis.ui.model.DayGroupUi
import codes.godwill.themis.ui.model.Figure
import codes.godwill.themis.ui.model.MonthOverviewUi
import codes.godwill.themis.ui.model.RelativeDay
import codes.godwill.themis.ui.screens.*
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons

/* Previews only: the debug source set, never the release build. */

@ThemisScreenPreviews
@Composable
private fun MonthOverviewPreview() = PreviewScreen {
    MonthOverviewScreen(SampleData.overview, {}, {}, {}, {}, {}, {})
}

@ThemisScreenPreviews
@Composable
private fun MonthOverviewFilteredPreview() = PreviewScreen {
    MonthOverviewScreen(SampleData.overview, {}, {}, {}, {}, {}, {}, filter = Figure.FEES)
}

@ThemisScreenPreviews
@Composable
private fun MonthOverviewEmptyPreview() = PreviewScreen {
    val empty = SampleData.overview.copy(
        days = emptyList(),
        reviewCount = 0,
        summary = SampleData.overview.summary.copy(figures = emptyMap(), keys = emptyMap(), foreign = emptyList(), accounts = emptyList()),
    )
    Column { MonthOverviewScreen(empty, {}, {}, {}, {}, {}, {}) }
}

@ThemisScreenPreviews
@Composable
private fun MonthOverviewKeyUnavailablePreview() = PreviewScreen {
    MonthOverviewScreen(
        SampleData.overview, {}, {}, {}, {}, {}, {},
        scan = ScanHealthUi(lastSuccessAtMs = SampleData.nowMs - 3 * 60 * 60 * 1000L, problem = ScanProblem.KEY_UNAVAILABLE),
        onEditAccounts = {},
    )
}

@ThemisScreenPreviews
@Composable
private fun MonthOverviewStalePreview() = PreviewScreen {
    MonthOverviewScreen(
        SampleData.overview, {}, {}, {}, {}, {}, {},
        scan = ScanHealthUi(lastSuccessAtMs = SampleData.nowMs - 2 * ScanHealthUi.STALE_AFTER_MS),
        onEditAccounts = {},
    )
}

@ThemisScreenPreviews
@Composable
private fun MonthOverviewUnexplainedPreview() = PreviewScreen {
    MonthOverviewScreen(SampleData.overview, {}, {}, {}, {}, {}, {}, filter = Figure.UNEXPLAINED)
}
