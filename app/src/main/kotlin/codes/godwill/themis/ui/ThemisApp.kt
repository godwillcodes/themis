package codes.godwill.themis.ui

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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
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
import codes.godwill.themis.ui.components.EmptyState
import codes.godwill.themis.ui.components.ErrorState
import codes.godwill.themis.ui.components.LoadingSkeleton
import codes.godwill.themis.ui.components.LocalSharedScopes
import codes.godwill.themis.ui.components.SharedScopes
import codes.godwill.themis.ui.model.AccountsPromptUi
import codes.godwill.themis.ui.model.CategoryPickerUi
import codes.godwill.themis.ui.model.FailureReason
import codes.godwill.themis.ui.model.GapReasonUi
import codes.godwill.themis.ui.model.MessagePreviewUi
import codes.godwill.themis.ui.model.Figure
import codes.godwill.themis.ui.model.LoadState
import codes.godwill.themis.ui.model.MonthOverviewUi
import codes.godwill.themis.ui.model.OnboardingUi
import codes.godwill.themis.ui.model.PermissionState
import codes.godwill.themis.ui.model.ReviewAction
import codes.godwill.themis.ui.model.ReviewItemUi
import codes.godwill.themis.ui.model.ReviewQueueUi
import codes.godwill.themis.ui.model.ScanHealthUi
import codes.godwill.themis.ui.state.SelectionToken
import codes.godwill.themis.ui.model.TransactionDetailUi
import codes.godwill.themis.ui.screens.AccountsScreen
import codes.godwill.themis.ui.screens.CategoryAnswer
import codes.godwill.themis.ui.screens.ChooseTransferDialog
import codes.godwill.themis.ui.screens.GapReasonDialog
import codes.godwill.themis.ui.screens.MessagePreviewDialog
import codes.godwill.themis.ui.screens.CategoryPickerSheet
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

/** Everything the app shows, as plain state. The data layer builds it with LedgerUiMapper. */
data class ThemisAppState(
    /** Non-null until SMS access is granted. */
    val onboarding: OnboardingUi? = null,
    /** Non-null while the one-time, optional question about the owner's accounts is waiting. */
    val accounts: AccountsPromptUi? = null,
    /** A message being shown, read live from the inbox. */
    val messagePreview: MessagePreviewUi? = null,
    val overview: LoadState<MonthOverviewUi> = LoadState.Loading,
    val review: ReviewQueueUi = ReviewQueueUi(emptyList()),
    /** Details by transaction key. */
    val details: Map<String, TransactionDetailUi> = emptyMap(),
    /** The open "what was this for?" sheet, if any. */
    val picker: CategoryPickerUi? = null,
    /** Nairobi's date today. */
    val today: LocalDate,
    /** How current the ledger is: the last check's problem, if any, and when one last succeeded. */
    val scan: ScanHealthUi = ScanHealthUi(),
    /**
     * Earlier keys of an entry (such as a settlement merged into its hold) to its current key, so
     * a selection made before a rebuild still opens the same transaction.
     */
    val aliases: Map<String, String> = emptyMap(),
    /** The owner can open "Your accounts" to set or change their accounts. True once SMS access is granted. */
    val accountsEditable: Boolean = false,
) {
    /** The detail for [key], current or earlier. Null when the transaction is no longer there. */
    fun detailFor(key: String?): TransactionDetailUi? {
        if (key == null) return null
        return details[key] ?: aliases[key]?.let { details[it] }
    }

    /** Every key a selection can name: current keys and earlier ones. */
    val selectableKeys: Set<String> get() = details.keys + aliases.keys

    override fun toString(): String = "ThemisAppState(hidden)"
}

/** What the app can ask the data layer to do. Every default does nothing, for previews. */
data class ThemisActions(
    val onAllowSms: () -> Unit = {},
    val onOpenSettings: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onPreviousMonth: () -> Unit = {},
    val onNextMonth: () -> Unit = {},
    val onReviewAction: (ReviewItemUi, ReviewAction) -> Unit = { _, _ -> },
    /** Open the category sheet for this transaction key. */
    val onRequestCategory: (String) -> Unit = {},
    val onCategoryAnswer: (String, CategoryAnswer) -> Unit = { _, _ -> },
    val onDismissPicker: () -> Unit = {},
    val onSaveAccounts: (absaEnding: String, airtelNumber: String) -> Unit = { _, _ -> },
    val onSkipAccounts: () -> Unit = {},
    /** Open "Your accounts" again, prefilled, to change them. Saving rebuilds the ledger. */
    val onEditAccounts: () -> Unit = {},
    /** Close "Your accounts" without saving. */
    val onCancelAccounts: () -> Unit = {},
    val onGapReason: (ReviewItemUi, GapReasonUi) -> Unit = { _, _ -> },
    /** The owner picked which out and in entries of an ambiguous group are the transfer. */
    val onChooseTransfer: (out: String, into: String) -> Unit = { _, _ -> },
    val onDismissMessage: () -> Unit = {},
)

enum class AppTab(val label: Int, val icon: ImageVector) {
    MONTH(R.string.nav_overview, ThemisIcons.Overview),
    REVIEW(R.string.nav_review, ThemisIcons.Review),
}

/**
 * The root of the app. MainActivity calls it inside setContent, after enableEdgeToEdge().
 *
 * Under 600 dp (the outer screen) it is one column with a bottom bar, and a detail replaces the
 * list. At 600 dp and wider (the inner screen) it shows a navigation rail, the list and the
 * selected detail side by side (Material 3 list-detail canonical layout). The tab, selection,
 * filter and scroll positions are saved, so folding or unfolding keeps the owner's place.
 */
@Composable
fun ThemisApp(state: ThemisAppState, actions: ThemisActions, dynamicColor: Boolean = false) {
    ThemisTheme(dynamicColor = dynamicColor) {
        CompositionLocalProvider(LocalReducedMotion provides rememberReducedMotion()) {
            ThemisAppContent(state, actions)
        }
    }
}

@Composable
internal fun ThemisAppContent(state: ThemisAppState, actions: ThemisActions) {
    val onboarding = state.onboarding
    if (onboarding != null && onboarding.permission != PermissionState.GRANTED) {
        Scaffold { padding -> OnboardingScreen(onboarding, actions.onAllowSms, actions.onOpenSettings, contentPadding = padding) }
        return
    }
    state.accounts?.let { prompt ->
        BackHandler(enabled = prompt.isEdit, onBack = actions.onCancelAccounts)
        Scaffold { padding ->
            AccountsScreen(
                prompt,
                onSave = actions.onSaveAccounts,
                onSkip = if (prompt.isEdit) actions.onCancelAccounts else actions.onSkipAccounts,
                contentPadding = padding,
            )
        }
        return
    }

    // Selections are saved as short one-way tokens (see SelectionToken), never as transaction keys
    // or review ids, and resolved against the current state on every change.
    val reviewItems = state.review.sections.flatMap { it.items }

    // "Add a reason" and "Choose" open a choice here; every other review answer goes to the data layer.
    var gapToken by rememberSaveable { mutableStateOf<String?>(null) }
    var chooseToken by rememberSaveable { mutableStateOf<String?>(null) }
    val reviewActions = actions.copy(
        onReviewAction = { item, action ->
            when (action) {
                ReviewAction.EXPLAIN_GAP -> gapToken = SelectionToken.of(item.id)
                ReviewAction.CHOOSE_ENTRY -> chooseToken = SelectionToken.of(item.id)
                else -> actions.onReviewAction(item, action)
            }
        },
    )

    var tab by rememberSaveable { mutableStateOf(AppTab.MONTH) }
    var selectedToken by rememberSaveable { mutableStateOf<String?>(null) }
    var filter by rememberSaveable { mutableStateOf<Figure?>(null) }
    val selectable = state.selectableKeys
    val resolved = remember(selectedToken, selectable) { SelectionToken.resolve(selectedToken, selectable) }
    // An earlier key (a settlement since merged into its hold) opens the entry by its current key.
    val selected = resolved?.let { state.aliases[it] ?: it }
    LaunchedEffect(selectedToken, resolved, selected, state.overview) {
        when {
            // The selected transaction is gone (a rescan dropped it): close the detail rather
            // than show an empty one. Not while loading, when nothing is known yet.
            selectedToken != null && resolved == null && state.overview is LoadState.Ready -> selectedToken = null
            // Remember it by its current key from now on.
            selected != null && selected != resolved -> selectedToken = SelectionToken.of(selected)
        }
    }
    val select: (String?) -> Unit = { key -> selectedToken = key?.let(SelectionToken::of) }
    // Hoisted above the layout switch so a fold or unfold keeps each list's scroll position.
    val monthList = rememberLazyListState()
    val reviewList = rememberLazyListState()

    val panes = Panes(
        state = state,
        actions = reviewActions,
        tab = tab,
        selected = selected,
        filter = filter,
        monthList = monthList,
        reviewList = reviewList,
        onSelect = select,
        onFilter = { filter = it },
        onTab = { tab = it },
    )

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val twoPane = maxWidth >= Spacing.twoPaneMinWidth
        Scaffold(
            bottomBar = { if (!twoPane) BottomBar(tab, state.review.count) { tab = it; select(null) } },
        ) { padding ->
            val inner = Modifier.padding(padding).consumeWindowInsets(padding)
            if (twoPane) {
                Row(inner.fillMaxSize()) {
                    Rail(tab, state.review.count) { tab = it }
                    Box(Modifier.weight(1f).fillMaxHeight()) { panes.List() }
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Box(Modifier.weight(1f).fillMaxHeight()) { panes.Detail(onBack = null) }
                }
            } else {
                SinglePane(panes, selected, inner) { select(null) }
            }
        }
    }

    state.picker?.let { picker ->
        CategoryPickerSheet(
            picker,
            onAnswer = { actions.onCategoryAnswer(picker.transaction.key, it) },
            onDismiss = actions.onDismissPicker,
        )
    }
    val gapItem = SelectionToken.resolve(gapToken, reviewItems.map { it.id })?.let { id -> reviewItems.first { it.id == id } }
    if (gapItem != null) {
        GapReasonDialog(
            onReason = { reason -> gapToken = null; actions.onGapReason(gapItem, reason) },
            onDismiss = { gapToken = null },
        )
    }
    val chooseItem = SelectionToken.resolve(chooseToken, reviewItems.map { it.id })?.let { id -> reviewItems.first { it.id == id } }
    if (chooseItem != null) {
        ChooseTransferDialog(
            chooseItem,
            today = state.today,
            onChoose = { out, into -> chooseToken = null; actions.onChooseTransfer(out, into) },
            onDismiss = { chooseToken = null },
        )
    }
    state.messagePreview?.let { MessagePreviewDialog(it, actions.onDismissMessage) }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun SinglePane(panes: Panes, selected: String?, modifier: Modifier, onBack: () -> Unit) {
    BackHandler(enabled = selected != null, onBack = onBack)
    val reduced = LocalReducedMotion.current
    SharedTransitionLayout(modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = selected,
            transitionSpec = {
                if (reduced) {
                    fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                } else {
                    fadeIn(tween(Motion.MEDIUM_MS, easing = Motion.EmphasizedDecelerate)) togetherWith
                        fadeOut(tween(Motion.SHORT_MS, easing = Motion.EmphasizedAccelerate))
                }
            },
            label = "list-detail",
        ) { target ->
            CompositionLocalProvider(LocalSharedScopes provides SharedScopes(this@SharedTransitionLayout, this)) {
                if (target == null) panes.List() else panes.Detail(onBack = onBack, key = target)
            }
        }
    }
}

/** The two panes, shared by the one- and two-column layouts. */
private class Panes(
    val state: ThemisAppState,
    val actions: ThemisActions,
    val tab: AppTab,
    val selected: String?,
    val filter: Figure?,
    val monthList: LazyListState,
    val reviewList: LazyListState,
    val onSelect: (String?) -> Unit,
    val onFilter: (Figure?) -> Unit,
    val onTab: (AppTab) -> Unit,
) {
    @Composable
    fun List() {
        when (tab) {
            AppTab.MONTH -> when (val o = state.overview) {
                LoadState.Loading -> LoadingSkeleton()
                is LoadState.Failed -> if (o.reason == FailureReason.KEY_UNAVAILABLE) {
                    // Trying again cannot help; the app's settings page is where its data can be cleared.
                    ErrorState(
                        stringResource(o.reason.title),
                        stringResource(o.reason.body),
                        stringResource(R.string.scan_key_action),
                        onAction = actions.onOpenSettings,
                    )
                } else {
                    ErrorState(
                        stringResource(o.reason.title),
                        stringResource(o.reason.body),
                        stringResource(R.string.retry),
                        onAction = actions.onRetry,
                    )
                }
                is LoadState.Ready -> MonthOverviewScreen(
                    state = o.value,
                    onFigureClick = { onFilter(it) },
                    onClearFilter = { onFilter(null) },
                    onRowClick = { onSelect(it) },
                    onPreviousMonth = { onFilter(null); actions.onPreviousMonth() },
                    onNextMonth = { onFilter(null); actions.onNextMonth() },
                    onReviewClick = { onTab(AppTab.REVIEW) },
                    scan = state.scan,
                    onRetry = actions.onRetry,
                    onOpenSettings = actions.onOpenSettings,
                    onEditAccounts = if (state.accountsEditable) actions.onEditAccounts else null,
                    filter = filter,
                    selectedKey = selected,
                    listState = monthList,
                )
            }
            AppTab.REVIEW -> ReviewQueueScreen(
                queue = state.review,
                onAction = actions.onReviewAction,
                onOpenTransaction = { onSelect(it) },
                today = state.today,
                listState = reviewList,
            )
        }
    }

    @Composable
    fun Detail(onBack: (() -> Unit)?, key: String? = selected) {
        val detail = state.detailFor(key)
        if (detail == null) {
            EmptyState(
                ThemisIcons.Overview,
                stringResource(R.string.detail_select_prompt_title),
                stringResource(R.string.detail_select_prompt_body),
            )
            return
        }
        key(detail.row.key) {
            TransactionDetailScreen(
                detail = detail,
                onCategoryClick = { actions.onRequestCategory(detail.row.key) },
                onOpenTransaction = { onSelect(it) },
                onBack = onBack,
                scrollState = rememberScrollState(),
            )
        }
    }
}

@Composable
private fun BottomBar(tab: AppTab, reviewCount: Int, onTab: (AppTab) -> Unit) {
    NavigationBar {
        AppTab.entries.forEach { t ->
            NavigationBarItem(
                selected = tab == t,
                onClick = { onTab(t) },
                icon = { TabIcon(t, reviewCount) },
                label = { Text(stringResource(t.label)) },
            )
        }
    }
}

@Composable
private fun Rail(tab: AppTab, reviewCount: Int, onTab: (AppTab) -> Unit) {
    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
        AppTab.entries.forEach { t ->
            NavigationRailItem(
                selected = tab == t,
                onClick = { onTab(t) },
                icon = { TabIcon(t, reviewCount) },
                label = { Text(stringResource(t.label)) },
            )
        }
    }
}

@Composable
private fun TabIcon(t: AppTab, reviewCount: Int) {
    if (t == AppTab.REVIEW && reviewCount > 0) {
        val text = reviewCount.coerceAtMost(99).toString()
        val warning = Themis.semantic.warning
        val spoken = stringResource(R.string.overview_review_banner, reviewCount)
        BadgedBox(badge = { Badge(Modifier.semantics { contentDescription = spoken }, warning.container, warning.onContainer) { Text(text) } }) {
            Icon(t.icon, contentDescription = null)
        }
    } else {
        Icon(t.icon, contentDescription = null)
    }
}
