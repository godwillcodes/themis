package codes.godwill.themis.ui.preview

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import codes.godwill.themis.R
import codes.godwill.themis.ui.*
import codes.godwill.themis.ui.components.*
import codes.godwill.themis.ui.components.EmptyState
import codes.godwill.themis.ui.components.ErrorState
import codes.godwill.themis.ui.components.LoadingSkeleton
import codes.godwill.themis.ui.components.LocalSharedScopes
import codes.godwill.themis.ui.components.SharedScopes
import codes.godwill.themis.ui.model.*
import codes.godwill.themis.ui.model.AccountsPromptUi
import codes.godwill.themis.ui.model.CategoryPickerUi
import codes.godwill.themis.ui.model.Figure
import codes.godwill.themis.ui.model.GapReasonUi
import codes.godwill.themis.ui.model.LoadState
import codes.godwill.themis.ui.model.MessagePreviewUi
import codes.godwill.themis.ui.model.MonthOverviewUi
import codes.godwill.themis.ui.model.OnboardingUi
import codes.godwill.themis.ui.model.PermissionState
import codes.godwill.themis.ui.model.ReviewAction
import codes.godwill.themis.ui.model.ReviewItemUi
import codes.godwill.themis.ui.model.ReviewQueueUi
import codes.godwill.themis.ui.model.TransactionDetailUi
import codes.godwill.themis.ui.screens.*
import codes.godwill.themis.ui.screens.AccountsScreen
import codes.godwill.themis.ui.screens.CategoryAnswer
import codes.godwill.themis.ui.screens.CategoryPickerSheet
import codes.godwill.themis.ui.screens.ChooseTransferDialog
import codes.godwill.themis.ui.screens.GapReasonDialog
import codes.godwill.themis.ui.screens.MessagePreviewDialog
import codes.godwill.themis.ui.screens.MonthOverviewScreen
import codes.godwill.themis.ui.screens.OnboardingScreen
import codes.godwill.themis.ui.screens.ReviewQueueScreen
import codes.godwill.themis.ui.screens.TransactionDetailScreen
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.Motion
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons
import codes.godwill.themis.ui.theme.ThemisTheme
import codes.godwill.themis.ui.theme.rememberReducedMotion
import java.time.LocalDate

/* Previews only: the debug source set, never the release build. */

/** Sample state for previews. */
internal fun sampleAppState(overview: LoadState<MonthOverviewUi> = LoadState.Ready(SampleData.overview)) = ThemisAppState(
    overview = overview,
    review = SampleData.review,
    details = SampleData.details,
    today = SampleData.overview.today,
)

@ThemisScreenPreviews
@Composable
private fun ThemisAppPreview() = PreviewScreen { ThemisAppContent(sampleAppState(), ThemisActions()) }

@ThemisScreenPreviews
@Composable
private fun ThemisAppLoadingPreview() = PreviewScreen { ThemisAppContent(sampleAppState(LoadState.Loading), ThemisActions()) }

@ThemisScreenPreviews
@Composable
private fun ThemisAppErrorPreview() = PreviewScreen {
    ThemisAppContent(sampleAppState(LoadState.Failed(codes.godwill.themis.ui.model.FailureReason.READ_FAILED)), ThemisActions())
}

@ThemisScreenPreviews
@Composable
private fun ThemisAppOnboardingPreview() = PreviewScreen {
    ThemisAppContent(sampleAppState().copy(onboarding = SampleData.onboarding), ThemisActions())
}

@ThemisScreenPreviews
@Composable
private fun ThemisAppAccountsPreview() = PreviewScreen {
    ThemisAppContent(sampleAppState().copy(accounts = AccountsPromptUi()), ThemisActions())
}

@ThemisScreenPreviews
@Composable
private fun ThemisAppEditAccountsPreview() = PreviewScreen {
    ThemisAppContent(sampleAppState().copy(accounts = AccountsPromptUi("0000", "0700000099", isEdit = true)), ThemisActions())
}

@ThemisScreenPreviews
@Composable
private fun ThemisAppKeyUnavailablePreview() = PreviewScreen {
    ThemisAppContent(sampleAppState(LoadState.Failed(FailureReason.KEY_UNAVAILABLE)), ThemisActions())
}
