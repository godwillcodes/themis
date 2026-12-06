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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import codes.godwill.themis.ui.adaptive.ShellLayout
import codes.godwill.themis.ui.adaptive.currentHinge
import codes.godwill.themis.ui.components.predictiveBack
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import codes.godwill.themis.R
import codes.godwill.themis.digest.LocalDigest
import codes.godwill.themis.ui.components.EmptyState
import codes.godwill.themis.ui.components.ErrorState
import codes.godwill.themis.ui.components.LoadingSkeleton
import codes.godwill.themis.ui.components.LocalSharedScopes
import codes.godwill.themis.ui.components.SharedScopes
import codes.godwill.themis.ui.model.BalancesUi
import codes.godwill.themis.ui.model.AccountUi
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.screens.parts.AccountBalanceCards
import codes.godwill.themis.ui.model.AccountsPromptUi
import codes.godwill.themis.ui.model.CategoryChoicesUi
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
import codes.godwill.themis.ui.model.FirstRunUi
import codes.godwill.themis.ui.model.InsightsUi
import codes.godwill.themis.ui.model.PickerSubject
import codes.godwill.themis.ui.model.UnlabelledUi
import codes.godwill.themis.ui.screens.EntryListScreen
import codes.godwill.themis.ui.screens.FirstRunScreen
import codes.godwill.themis.ui.screens.InsightsScreen
import codes.godwill.themis.ui.screens.UnlabelledScreen
import codes.godwill.themis.ui.screens.SettingsActions
import codes.godwill.themis.ui.screens.SettingsScreen
import codes.godwill.themis.ui.screens.SettingsSection
import codes.godwill.themis.ui.screens.MessageReadingScreen
import codes.godwill.themis.ui.model.SettingsUi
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
    /** What the pickers offer (the first-run group picker reads it; [picker] carries its own copy). */
    val choices: CategoryChoicesUi = CategoryChoicesUi(),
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
    /** The insights for the month on screen. */
    val insights: LoadState<InsightsUi> = LoadState.Loading,
    /** The first-run pass, once the data layer has worked it out. */
    val firstRun: FirstRunUi? = null,
    /** Spending without a label, for when notifications are off. */
    val unlabelled: UnlabelledUi = UnlabelledUi(emptyList()),
    /** A tab a notification asked for (the weekly summary opens Insights), until the screen shows it. */
    val openTab: AppTab? = null,
    /** A morning summary's notification asked for the AI digest page (connected build), until the screen shows it. */
    val openDigest: Boolean = false,
    /** The settings page. */
    val settings: SettingsUi = SettingsUi(),
    /** The balance cards at the top of home: each account now and over the month on screen. */
    val balances: BalancesUi = BalancesUi.Empty,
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
    /** The owner's answer for a whole first-run group, by its opaque ID. */
    val onGroupAnswer: (groupId: String, CategoryAnswer) -> Unit = { _, _ -> },
    /** The screen has shown [ThemisAppState.openTab] or [ThemisAppState.openDigest]. */
    val onTabOpened: () -> Unit = {},
    /** The settings page's own actions. */
    val settings: SettingsActions = SettingsActions(),
    /** The owner gave the balance an account holds now (Absa's texts print none). */
    val onSetBalance: (AccountUi, UiMoney) -> Unit = { _, _ -> },
)

enum class AppTab(val label: Int, val icon: ImageVector) {
    MONTH(R.string.nav_overview, ThemisIcons.Overview),
    INSIGHTS(R.string.nav_insights, ThemisIcons.Insights),
    REVIEW(R.string.nav_review, ThemisIcons.Review),
}

/**
 * The root of the app. MainActivity calls it inside setContent, after enableEdgeToEdge().
 *
 * The adaptive shell (see AdaptiveShell): under 600 dp one column under a floating bar, and a detail replaces the
 * list. At 600 dp and wider (the inner screen) it shows a navigation rail, the list and the
 * selected detail side by side (Material 3 list-detail canonical layout). The tab, selection,
 * filter and scroll positions are saved, so folding or unfolding keeps the owner's place.
 */
@Composable
fun ThemisApp(state: ThemisAppState, actions: ThemisActions) {
    CompositionLocalProvider(LocalReducedMotion provides rememberReducedMotion()) {
        // Light or dark, skin and "Match my wallpaper" come from LocalAppearance, set by the activity.
        ThemisTheme {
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
    // A page over the list pane: the first-run pass, the unlabelled list, or the entries behind an
    // insight's figure (saved as a one-way token of the figure's ID).
    var page by rememberSaveable { mutableStateOf<String?>(null) }
    // The settings section chosen on a wide screen (message reading is a page of its own). Held
    // here, above the layout switch, so it survives a fold and a trip to the AI digest.
    var settingsSection by rememberSaveable { mutableStateOf<String?>(null) }
    // The first-run pass: groups hidden on screen (answered, or skipped), and the one being
    // answered with the full list. Saved as tokens; resolved against the current groups.
    var hiddenGroups by rememberSaveable { mutableStateOf(listOf<String>()) }
    var skippedGroups by rememberSaveable { mutableStateOf(listOf<String>()) }
    var groupPickerToken by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedToken by rememberSaveable { mutableStateOf<String?>(null) }
    var filter by rememberSaveable { mutableStateOf<Figure?>(null) }
    // The account a balance card opened; it and [filter] are never both set.
    var accountFilter by rememberSaveable { mutableStateOf<AccountUi?>(null) }
    // Set by a card tap and cleared once the month list has scrolled to the account's bar, so a
    // tab switch, a fold or a rescan never moves the owner's place again.
    var accountScrollPending by rememberSaveable { mutableStateOf(false) }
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
    // A notification asked for a tab (the weekly summary opens Insights): show it, then say so.
    LaunchedEffect(state.openTab) {
        state.openTab?.let { asked ->
            tab = asked
            page = null
            selectedToken = null
            actions.onTabOpened()
        }
    }
    LaunchedEffect(state.openDigest) {
        if (state.openDigest) {
            page = PAGE_DIGEST
            selectedToken = null
            actions.onTabOpened()
        }
    }
    // Hoisted above the layout switch so a fold or unfold keeps each list's scroll position.
    val monthList = rememberLazyListState()
    val reviewList = rememberLazyListState()
    val insightsList = rememberLazyListState()

    val panes = Panes(
        state = state,
        actions = reviewActions,
        tab = tab,
        selected = selected,
        filter = filter,
        account = accountFilter,
        accountScrollPending = accountScrollPending,
        onAccountScrolled = { accountScrollPending = false },
        monthList = monthList,
        reviewList = reviewList,
        insightsList = insightsList,
        onSelect = select,
        onFilter = { filter = it; accountFilter = null },
        onAccount = { accountFilter = it; accountScrollPending = it != null; if (it != null) filter = null },
        onTab = { tab = it; page = null },
        page = page,
        onPage = { page = it },
        settingsSection = settingsSection,
        onSettingsSection = { settingsSection = it },
        hiddenGroups = hiddenGroups.toSet(),
        skippedCount = skippedGroups.size,
        onHideGroup = { id, skipped ->
            val token = SelectionToken.of(id)
            hiddenGroups = hiddenGroups + token
            if (skipped) skippedGroups = skippedGroups + token
        },
        onShowSkipped = { hiddenGroups = hiddenGroups - skippedGroups.toSet(); skippedGroups = emptyList() },
        onGroupPicker = { groupPickerToken = SelectionToken.of(it) },
    )

    AdaptiveShell(panes, tab, selected, state.review.count, onTab = { tab = it; page = null; select(null) }, onBack = { select(null) })

    state.picker?.let { picker ->
        CategoryPickerSheet(
            picker,
            onAnswer = { answer -> picker.transaction?.let { actions.onCategoryAnswer(it.key, answer) } },
            onDismiss = actions.onDismissPicker,
        )
    }
    val groups = state.firstRun?.groups.orEmpty()
    val pickerGroup = SelectionToken.resolve(groupPickerToken, groups.map { it.id })?.let { id -> groups.first { it.id == id } }
    if (pickerGroup != null) {
        CategoryPickerSheet(
            CategoryPickerUi(
                PickerSubject.Group(pickerGroup), pickerGroup.suggestions, groups = state.choices.groups, isPerson = pickerGroup.isPerson,
                parents = state.choices.parents, takenNames = state.choices.takenNames,
            ),
            onAnswer = { answer ->
                groupPickerToken = null
                hiddenGroups = hiddenGroups + SelectionToken.of(pickerGroup.id)
                actions.onGroupAnswer(pickerGroup.id, answer)
            },
            onDismiss = { groupPickerToken = null },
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

/**
 * The adaptive shell. Chooses the layout from the window and its fold ([ShellLayout.of]):
 *
 * - **Compact** (the outer screen): one column under the floating frosted bar; a detail replaces
 *   the list with a fade and the amount's shared-element flight, and predictive back peels it away.
 * - **TwoPane** (the inner screen): the rail, the list pane and the detail as a card beside it; a
 *   separating vertical hinge becomes the gap between the panes, so nothing crosses the fold.
 * - **Tabletop** (half open on a horizontal fold): the list and its summary on the top half, the
 *   detail and the bar on the bottom half, the hinge between them.
 *
 * Everything the layouts share (tab, selection, page, scroll positions) is hoisted above this,
 * so folding, unfolding or changing posture keeps the owner's place with no flash.
 */
@Composable
private fun AdaptiveShell(panes: Panes, tab: AppTab, selected: String?, reviewCount: Int, onTab: (AppTab) -> Unit, onBack: () -> Unit) {
    val hinge = currentHinge()
    val haze = remember { HazeState() }
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        when (val layout = ShellLayout.of(maxWidth, maxHeight, hinge)) {
            ShellLayout.Compact -> Box(Modifier.fillMaxSize()) {
                // The bar's real height (navigation-bar inset, margin and pill, larger at big text)
                // keeps the end of every list clear of it; a safe guess until it is first measured.
                val density = LocalDensity.current
                var barHeight by remember { mutableStateOf(Spacing.floatingBarClearance) }
                Box(
                    Modifier
                        .fillMaxSize()
                        .haze(haze)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                        .padding(bottom = barHeight + Spacing.x1)
                        .consumeWindowInsets(WindowInsets.safeDrawing),
                ) { SinglePane(panes, selected, Modifier, onBack) }
                FloatingNavBar(
                    tab, reviewCount, onTab, haze,
                    Modifier.align(Alignment.BottomCenter).onSizeChanged { barHeight = with(density) { it.height.toDp() } },
                )
            }
            // The rail carries the mark, so the pages beside it leave theirs out.
            is ShellLayout.TwoPane -> CompositionLocalProvider(LocalMarkInRail provides true) {
                Row(Modifier.fillMaxSize()) {
                    ThemisRail(tab, reviewCount, onTab = onTab)
                    // Settings is a list and detail of its own: it takes both panes.
                    if (panes.WidePage()) return@Row
                    Box(
                        Modifier
                            .width(layout.listWidth)
                            .fillMaxHeight()
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))
                            .consumeWindowInsets(WindowInsets.safeDrawing),
                    ) { panes.List() }
                    Spacer(Modifier.width(layout.gap))
                    DetailCard(Modifier.weight(1f)) { panes.Detail(onBack = null) }
                }
            }
            is ShellLayout.Tabletop -> Column(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .height(layout.topHeight)
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                        .consumeWindowInsets(WindowInsets.safeDrawing),
                ) { panes.List() }
                Spacer(Modifier.height(layout.gap))
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    DetailCard(Modifier.fillMaxSize().padding(bottom = Spacing.floatingBarClearance)) { panes.Detail(onBack = null) }
                    FloatingNavBar(tab, reviewCount, onTab, null, Modifier.align(Alignment.BottomCenter))
                }
            }
        }
    }
}

/** The detail pane on a wide screen: a card with the skin's corners, inset from the edges. */
@Composable
private fun DetailCard(modifier: Modifier, content: @Composable () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(Themis.tokens.shapes.card),
        modifier = modifier
            .fillMaxHeight()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End))
            .padding(top = Spacing.x1, bottom = Spacing.x1, end = Spacing.x1),
    ) { Box(Modifier.consumeWindowInsets(WindowInsets.safeDrawing)) { content() } }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun SinglePane(panes: Panes, selected: String?, modifier: Modifier, onBack: () -> Unit) {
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
                if (target == null) {
                    panes.List()
                } else {
                    // Predictive back: the detail follows the back gesture, then gives way to the list.
                    Box(Modifier.predictiveBack(enabled = selected != null, onBack = onBack)) {
                        panes.Detail(onBack = onBack, key = target)
                    }
                }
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
    val account: AccountUi?,
    val accountScrollPending: Boolean,
    val onAccountScrolled: () -> Unit,
    val monthList: LazyListState,
    val reviewList: LazyListState,
    val insightsList: LazyListState,
    val onSelect: (String?) -> Unit,
    val onFilter: (Figure?) -> Unit,
    val onAccount: (AccountUi?) -> Unit,
    val onTab: (AppTab) -> Unit,
    val page: String?,
    val onPage: (String?) -> Unit,
    val settingsSection: String?,
    val onSettingsSection: (String?) -> Unit,
    val hiddenGroups: Set<String>,
    val skippedCount: Int,
    val onHideGroup: (id: String, skipped: Boolean) -> Unit,
    val onShowSkipped: () -> Unit,
    val onGroupPicker: (String) -> Unit,
) {
    @Composable
    fun List() {
        if (page != null && Page()) return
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
                    // Clears an account filter as well.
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
                    firstRun = state.firstRun,
                    onOpenFirstRun = { onPage(PAGE_FIRST_RUN) },
                    unlabelledCount = state.unlabelled.count,
                    onOpenUnlabelled = { onPage(PAGE_UNLABELLED) },
                    onSettings = if (state.accountsEditable) ({ onPage(PAGE_SETTINGS) }) else null,
                    account = account,
                    scrollToAccount = accountScrollPending,
                    onScrolledToAccount = onAccountScrolled,
                    // The balance cards: each opens its account's rows for the month; Absa, whose
                    // texts print no balance, takes one from the owner.
                    topContent = {
                        AccountBalanceCards(
                            model = state.balances,
                            onOpenAccount = { onAccount(it) },
                            onSetBalance = actions.onSetBalance,
                            modifier = Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1),
                        )
                    },
                )
            }
            AppTab.INSIGHTS -> when (val i = state.insights) {
                LoadState.Loading -> LoadingSkeleton(rows = 4)
                is LoadState.Failed -> EmptyState(ThemisIcons.Insights, stringResource(i.reason.title), stringResource(i.reason.body))
                is LoadState.Ready -> {
                    val overview = (state.overview as? LoadState.Ready)?.value
                    InsightsScreen(
                        state = i.value,
                        today = state.today,
                        onOpenFigure = { onPage(PAGE_FIGURE + SelectionToken.of(it)) },
                        onPreviousMonth = { onFilter(null); actions.onPreviousMonth() },
                        onNextMonth = { onFilter(null); actions.onNextMonth() },
                        canGoBack = overview?.canGoBack ?: false,
                        canGoForward = overview?.canGoForward ?: false,
                        onLabelRest = when {
                            state.firstRun?.let { !it.reached && it.groups.isNotEmpty() } == true -> ({ onPage(PAGE_FIRST_RUN) })
                            state.unlabelled.count > 0 -> ({ onPage(PAGE_UNLABELLED) })
                            else -> null
                        },
                        listState = insightsList,
                    )
                }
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

    /**
     * A page that lays itself out across both panes on a wide screen (settings, with message
     * reading as one of its sections, the first-run pass, and the AI digest in the connected
     * build). False when the page is not one of those.
     */
    @Composable
    fun WidePage(): Boolean {
        // The first-run pass is one focused column: it takes the whole width, centred, rather
        // than a narrow list beside an empty detail.
        if (page == PAGE_FIRST_RUN && state.firstRun != null) {
            Box(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End))
                    .consumeWindowInsets(WindowInsets.safeDrawing),
            ) { Page() }
            return true
        }
        val digest = LocalDigest.current
        // The AI digest (connected build) lays out its own summaries and reading side by side, so
        // it takes both panes too rather than squeezing into the list pane.
        if (page == PAGE_DIGEST && digest.available) {
            Box(
                Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End))
                    .consumeWindowInsets(WindowInsets.safeDrawing),
            ) { digest.Page(onBack = { onPage(PAGE_SETTINGS) }) }
            return true
        }
        if (page != PAGE_SETTINGS && page != PAGE_MESSAGE_READING) return false
        BackHandler { onPage(null) }
        Box(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End))
                .consumeWindowInsets(WindowInsets.safeDrawing),
        ) {
            SettingsScreen(
                state.settings,
                actions.settings,
                onBack = { onPage(null) },
                digestEntry = { if (digest.available) digest.SettingsEntry(onOpen = { onPage(PAGE_DIGEST) }) },
                wide = true,
                today = state.today,
                onOpenReview = { onTab(AppTab.REVIEW) },
                // Message reading is its own page, so folding while it is chosen keeps it on
                // screen; any other section is remembered above the layout switch.
                section = if (page == PAGE_MESSAGE_READING) SettingsSection.READING
                else SettingsSection.entries.firstOrNull { it.name == settingsSection },
                onSection = { s ->
                    if (s == SettingsSection.READING) {
                        onPage(PAGE_MESSAGE_READING)
                    } else {
                        onSettingsSection(s.name)
                        onPage(PAGE_SETTINGS)
                    }
                },
            )
        }
        return true
    }

    /** The page over the list pane. False when it no longer resolves (its figure changed), so the tab shows. */
    @Composable
    private fun Page(): Boolean {
        val p = page ?: return false
        // "Message reading" opens from the settings page and goes back to it.
        BackHandler { onPage(if (p == PAGE_MESSAGE_READING) PAGE_SETTINGS else null) }
        when {
            p == PAGE_FIRST_RUN -> {
                val firstRun = state.firstRun ?: return false
                val hidden = firstRun.groups.map { it.id }.filter { SelectionToken.of(it) in hiddenGroups }.toSet()
                FirstRunScreen(
                    firstRun,
                    onAnswer = { g, c ->
                        onHideGroup(g.id, false)
                        // A one-tap answer asks nothing more: a person keeps the mode chosen before
                        // ("ask each time" stays), and a first answer is "always this". "Other…" asks.
                        actions.onGroupAnswer(g.id, CategoryAnswer(c, "", null))
                    },
                    onOther = { onGroupPicker(it.id) },
                    onSkipGroup = { onHideGroup(it.id, true) },
                    onShowSkipped = onShowSkipped,
                    onClose = { onPage(null) },
                    hidden = hidden,
                    skippedCount = skippedCount,
                )
            }
            p == PAGE_SETTINGS -> {
                val digest = LocalDigest.current
                SettingsScreen(
                    state.settings,
                    actions.settings,
                    onBack = { onPage(null) },
                    onOpenMessageReading = { onPage(PAGE_MESSAGE_READING) },
                    digestEntry = { if (digest.available) digest.SettingsEntry(onOpen = { onPage(PAGE_DIGEST) }) },
                )
            }
            p == PAGE_MESSAGE_READING -> {
                val reading = state.settings.messageReading ?: return false
                MessageReadingScreen(
                    reading,
                    today = state.today,
                    onBack = { onPage(PAGE_SETTINGS) },
                    // Messages that were not understood wait in the review queue.
                    onOpenReview = { onTab(AppTab.REVIEW) },
                )
            }
            // The connected build's AI digest, opened from settings and back to it. Not in the offline build.
            p == PAGE_DIGEST -> {
                val digest = LocalDigest.current
                if (!digest.available) return false
                digest.Page(onBack = { onPage(PAGE_SETTINGS) })
            }
            p == PAGE_UNLABELLED -> UnlabelledScreen(state.unlabelled, onBack = { onPage(null) }, onLabel = actions.onRequestCategory)
            p.startsWith(PAGE_FIGURE) -> {
                val insights = (state.insights as? LoadState.Ready)?.value ?: return false
                val id = SelectionToken.resolve(p.removePrefix(PAGE_FIGURE), insights.figures.keys) ?: return false
                EntryListScreen(
                    insights.figures.getValue(id),
                    insights,
                    today = state.today,
                    onBack = { onPage(null) },
                    onRowClick = { onSelect(it) },
                    selectedKey = selected,
                )
            }
            else -> return false
        }
        return true
    }

    @Composable
    fun Detail(onBack: (() -> Unit)?, key: String? = selected) {
        val detail = state.detailFor(key)
        if (detail == null) {
            EmptyState(
                ThemisIcons.Overview,
                stringResource(R.string.shell_detail_empty_title),
                stringResource(R.string.shell_detail_empty_body),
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

private const val PAGE_FIRST_RUN = "first_run"
private const val PAGE_UNLABELLED = "unlabelled"
private const val PAGE_SETTINGS = "settings"
private const val PAGE_MESSAGE_READING = "message_reading"
private const val PAGE_DIGEST = "digest"
private const val PAGE_FIGURE = "figure:"
