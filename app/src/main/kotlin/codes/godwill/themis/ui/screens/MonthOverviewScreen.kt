package codes.godwill.themis.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.LocalMarkInRail
import codes.godwill.themis.ui.components.ButtonEmphasis
import codes.godwill.themis.ui.components.CoverageBar
import codes.godwill.themis.ui.components.EmptyState
import codes.godwill.themis.ui.components.ListPosition
import codes.godwill.themis.ui.components.MonthHeroCard
import codes.godwill.themis.ui.components.MonthSetAsideCard
import codes.godwill.themis.ui.components.SectionHeader
import codes.godwill.themis.ui.components.ThemisButton
import codes.godwill.themis.ui.components.ThemisCard
import codes.godwill.themis.ui.components.ThemisMark
import codes.godwill.themis.ui.components.TransactionRow
import codes.godwill.themis.ui.components.sharedAmount
import codes.godwill.themis.ui.components.skinBackdrop
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.PercentFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.format.TimeFormat
import codes.godwill.themis.ui.model.AccountUi
import codes.godwill.themis.ui.model.DayGroupUi
import codes.godwill.themis.ui.model.Figure
import codes.godwill.themis.ui.model.FirstRunUi
import codes.godwill.themis.ui.model.MonthOverviewUi
import codes.godwill.themis.ui.model.MonthSummaryUi
import codes.godwill.themis.ui.model.RelativeDay
import codes.godwill.themis.ui.model.ScanBanner
import codes.godwill.themis.ui.model.ScanHealthUi
import codes.godwill.themis.ui.theme.HeaderTreatment
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
import codes.godwill.themis.ui.screens.parts.IncomeSourcesCard

/**
 * Home: the month. Summary first, then every transaction grouped by Nairobi day, newest first.
 *
 * Top to bottom: the bar (the Themis mark, the month, when it was last updated, month steps and a
 * menu); [topContent], a slot for the balance cards; anything that needs the owner (a failed
 * check, payments to review); the hero (money out, counting up, with money in and fees); a nudge
 * to label; what was kept out of in and out; then the days. Tapping any figure filters the list
 * to exactly the transactions behind it, and the list adds up to the figure.
 *
 * Everything sits on the skin's backdrop, and rows wear its list treatment.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MonthOverviewScreen(
    state: MonthOverviewUi,
    onFigureClick: (Figure) -> Unit,
    onClearFilter: () -> Unit,
    onRowClick: (String) -> Unit,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onReviewClick: () -> Unit,
    modifier: Modifier = Modifier,
    scan: ScanHealthUi = ScanHealthUi(),
    onRetry: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    /** Opens "Your accounts". Null hides the menu item. */
    onEditAccounts: (() -> Unit)? = null,
    /** Opens the settings page (notifications, quiet hours, label backup); null leaves it out of the menu. */
    onSettings: (() -> Unit)? = null,
    filter: Figure? = null,
    selectedKey: String? = null,
    listState: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(),
    /** The first-run pass, offered until 90% of spending is labelled. Null hides it. */
    firstRun: FirstRunUi? = null,
    onOpenFirstRun: () -> Unit = {},
    /** Spending without a label, for when notifications are off. */
    unlabelledCount: Int = 0,
    onOpenUnlabelled: () -> Unit = {},
    /**
     * The first block of home, above the month's summary: the slot for the Airtel Money and Absa
     * balance cards (built elsewhere). Full width on the outer screen, about 160 to 200 dp tall;
     * the cards inside choose their own side-by-side layout on the inner screen. Empty by default.
     */
    topContent: @Composable () -> Unit = {},
    /**
     * Right under the month's summary, while nothing is filtered: the slot for the pace since
     * payday (built elsewhere, shown only when it has something to say). Empty by default.
     */
    belowHero: @Composable () -> Unit = {},
    /**
     * The account a balance card opened: the list keeps only its rows for the month, under a bar
     * that says so. Takes the place of [filter]; [onClearFilter] clears it too.
     */
    account: AccountUi? = null,
    /** True once after a card tap: scroll the account's bar to the top, then call [onScrolledToAccount]. */
    scrollToAccount: Boolean = false,
    onScrolledToAccount: () -> Unit = {},
    /** "Not a transfer" on a transfer paired on the bank's name, with the entry keys of its sides. */
    onNotTransfer: (List<String>) -> Unit = {},
) {
    val days = if (account != null) state.onAccount(account) else state.filtered(filter)
    val now by rememberNow()
    val banner = scan.banner(now)
    val summary = state.summary
    val filtering = filter != null || account != null
    // A balance card sits above the hero, so its rows start well below the fold: bring the bar that
    // names the account to the top. Items in order: header, the cards, the scan banner and the
    // review banner when shown, the summary, then the bar.
    val accountBarIndex = 3 + (if (banner != null) 1 else 0) + (if (state.reviewCount > 0) 1 else 0)
    val reduced = LocalReducedMotion.current
    // Once per tap ([scrollToAccount] is cleared after): coming back from another tab, a fold or a
    // rescan keeps the owner's place.
    LaunchedEffect(account, scrollToAccount) {
        if (account != null && scrollToAccount) {
            if (reduced) listState.scrollToItem(accountBarIndex) else listState.animateScrollToItem(accountBarIndex)
            onScrolledToAccount()
        }
    }
    LazyColumn(modifier.fillMaxSize().skinBackdrop(), state = listState, contentPadding = contentPadding) {
        item(key = "header") {
            MonthHeader(state, scan, now, onPreviousMonth, onNextMonth, onEditAccounts, onSettings)
        }
        item(key = "top-content") { topContent() }
        if (banner != null) {
            item(key = "scan-banner") { ScanBannerCard(banner, now, running = scan.running, onRetry = onRetry, onOpenSettings = onOpenSettings) }
        }
        if (state.reviewCount > 0) {
            item(key = "review-banner") { ReviewBanner(state.reviewCount, onReviewClick) }
        }
        item(key = "summary") {
            MonthHeroCard(
                summary,
                monthName = MONTH_NAME.format(summary.month),
                onFigureClick = onFigureClick,
                modifier = Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1),
            )
        }
        // Only while nothing is filtered, so the account bar's place above stays as counted.
        if (!filtering) {
            item(key = "below-hero") { belowHero() }
        }
        if (account != null) {
            item(key = "filter") { AccountFilterBar(account, days.sumOf { it.rows.size }, onClearFilter) }
        } else if (filter != null) {
            item(key = "filter") { FilterBar(filter, summary, onClearFilter) }
            // Money in, opened: who it came from, above the payments themselves.
            val sources = state.incomeSources
            if (filter == Figure.MONEY_IN && sources != null) {
                item(key = "income-sources") {
                    IncomeSourcesCard(sources, Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1))
                }
            }
        }
        if (firstRun != null && !firstRun.reached && firstRun.groups.isNotEmpty() && !filtering) {
            item(key = "first-run") { FirstRunCard(firstRun, onOpenFirstRun) }
        } else if (unlabelledCount > 0 && !filtering) {
            item(key = "unlabelled") { UnlabelledLine(unlabelledCount, onOpenUnlabelled) }
        }
        if (!filtering) {
            item(key = "set-aside") {
                MonthSetAsideCard(summary, onFigureClick, Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1), onNotTransfer = onNotTransfer)
            }
        }
        if (state.isEmpty) {
            item(key = "empty") {
                EmptyState(ThemisIcons.Inbox, stringResource(R.string.overview_empty_title), stringResource(R.string.overview_empty_body))
            }
        } else if (days.isEmpty()) {
            item(key = "filter-empty") {
                EmptyState(ThemisIcons.Check, stringResource(R.string.overview_filter_empty_title), stringResource(R.string.overview_filter_empty))
            }
        }
        days.forEach { day ->
            stickyHeader(key = "day-${day.date}") { DayHeader(day, state) }
            itemsIndexed(day.rows, key = { _, r -> r.key }) { i, row ->
                TransactionRow(
                    row,
                    onClick = { onRowClick(row.key) },
                    selected = row.key == selectedKey,
                    amountModifier = sharedAmount(row.key),
                    position = ListPosition.of(i, day.rows.size),
                    containerKey = row.key,
                )
            }
        }
        item(key = "end") { Spacer(Modifier.size(Spacing.x3)) }
    }
}

/** "November", for the bar and the hero's "Spent in November". */
private val MONTH_NAME: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM", Locale.UK)
private val YEAR: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy", Locale.UK)

/** "Showing money in, 4 transactions" and the way back to everything. */
@Composable
private fun FilterBar(filter: Figure, summary: MonthSummaryUi, onClear: () -> Unit) =
    FilterBar(stringResource(filter.label), summary.count(filter), onClear)

/** "Just Absa, 14 transactions": the month's rows on the account a balance card opened. */
@Composable
private fun AccountFilterBar(account: AccountUi, count: Int, onClear: () -> Unit) =
    FilterBar(stringResource(account.label), count, onClear)

@Composable
private fun FilterBar(label: String, count: Int, onClear: () -> Unit) {
    val look = Themis.look
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
            Text(
                stringResource(R.string.overview_showing, label),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                pluralStringResource(R.plurals.summary_transaction_count, count, count),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(Spacing.x1))
        Row(
            Modifier
                .heightIn(min = Spacing.touchTarget)
                .clip(CircleShape)
                .background(look.chip)
                .border(1.dp, look.chipBorder, CircleShape)
                .clickable(role = Role.Button, onClick = onClear)
                .padding(horizontal = Spacing.x2),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(ThemisIcons.Close, contentDescription = null, tint = look.onChip, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(Spacing.x1))
            Text(stringResource(R.string.overview_clear_filter), style = MaterialTheme.typography.labelLarge, color = look.onChip)
        }
    }
}

/** The current time, ticking each minute, for "Updated 5 min ago" and the stale check. */
@Composable
private fun rememberNow(): State<Long> = produceState(System.currentTimeMillis()) {
    while (true) {
        delay(TICK_MS)
        value = System.currentTimeMillis()
    }
}

private const val TICK_MS = 60_000L

/**
 * The top bar: the Themis mark, the month in big type with the year and "Updated 5 min ago" under
 * it ("Checking for new messages" while a check runs), the month steps and the menu.
 */
@Composable
private fun MonthHeader(
    state: MonthOverviewUi,
    scan: ScanHealthUi,
    now: Long,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onEditAccounts: (() -> Unit)?,
    onSettings: (() -> Unit)?,
) {
    val month = state.summary.month
    val last = scan.lastSuccessAtMs
    val updated = when {
        scan.running -> stringResource(R.string.overview_checking)
        last == null -> null
        else -> stringResource(R.string.overview_updated, updatedAgo(last, now))
    }
    val bold = Themis.look.header == HeaderTreatment.SHOUT
    Row(
        Modifier.fillMaxWidth().padding(start = Spacing.x2, end = Spacing.half, top = Spacing.x1, bottom = Spacing.x1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!LocalMarkInRail.current) {
            ThemisMark(size = 30.dp)
            Spacer(Modifier.width(Spacing.x1_5))
        }
        Column(Modifier.weight(1f)) {
            val full = TimeFormat.month(month)
            Text(
                MONTH_NAME.format(month),
                style = if (bold) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading(); contentDescription = full },
            )
            // Not a live region: it changes every minute, and TalkBack would read it each time.
            Text(
                listOfNotNull(YEAR.format(month), updated).joinToString("  ·  "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
        }
        IconButton(onClick = onPreviousMonth, enabled = state.canGoBack) {
            Icon(ThemisIcons.ChevronLeft, contentDescription = stringResource(R.string.overview_previous_month))
        }
        IconButton(onClick = onNextMonth, enabled = state.canGoForward) {
            Icon(ThemisIcons.ChevronRight, contentDescription = stringResource(R.string.overview_next_month))
        }
        if (onEditAccounts != null || onSettings != null) {
            var open by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { open = true }) {
                    Icon(ThemisIcons.More, contentDescription = stringResource(R.string.overview_more))
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    if (onEditAccounts != null) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.overview_your_accounts)) },
                            onClick = { open = false; onEditAccounts() },
                            leadingIcon = { Icon(ThemisIcons.Lock, contentDescription = null) },
                        )
                    }
                    if (onSettings != null) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.overview_settings)) },
                            onClick = { open = false; onSettings() },
                            leadingIcon = { Icon(ThemisIcons.Settings, contentDescription = null) },
                        )
                    }
                }
            }
        }
    }
}

/** "just now", "5 min ago", "3 hours ago", "yesterday at 14:05", "Mon 24 Nov at 14:05". */
@Composable
private fun updatedAgo(thenMs: Long, nowMs: Long): String = when (val ago = TimeFormat.ago(thenMs, nowMs)) {
    TimeFormat.Ago.JustNow -> stringResource(R.string.ago_just_now)
    is TimeFormat.Ago.Minutes -> pluralStringResource(R.plurals.ago_minutes, ago.n, ago.n)
    is TimeFormat.Ago.Hours -> pluralStringResource(R.plurals.ago_hours, ago.n, ago.n)
    is TimeFormat.Ago.Yesterday -> stringResource(R.string.ago_yesterday, ago.time)
    is TimeFormat.Ago.On -> stringResource(R.string.ago_on, ago.day, ago.time)
}

/**
 * The last check for new messages failed, or none has succeeded for over a day. Stays until a
 * check succeeds, because what is on screen may be missing recent payments. Warm and plain, in
 * the warning colours with the triangle, never the brand red.
 */
@Composable
private fun ScanBannerCard(banner: ScanBanner, now: Long, running: Boolean, onRetry: () -> Unit, onOpenSettings: () -> Unit) {
    val warning = Themis.semantic.warning
    val title: String
    val body: String
    val actionLabel: String
    val onAction: () -> Unit
    when (banner) {
        is ScanBanner.Failed -> {
            title = stringResource(banner.problem.title)
            body = stringResource(banner.problem.body)
            actionLabel = stringResource(banner.problem.action)
            onAction = if (banner.problem.retryHelps) onRetry else onOpenSettings
        }
        is ScanBanner.Stale -> {
            title = stringResource(R.string.scan_stale_title, updatedAgo(banner.lastSuccessAtMs, now))
            body = stringResource(R.string.scan_stale_body)
            actionLabel = stringResource(R.string.scan_stale_action)
            onAction = onRetry
        }
    }
    val retrying = running && (banner !is ScanBanner.Failed || banner.problem.retryHelps)
    ThemisCard(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1),
        color = warning.container,
        contentPadding = PaddingValues(start = Spacing.x2, end = Spacing.x1, top = Spacing.x2, bottom = Spacing.x1),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(ThemisIcons.Warning, contentDescription = null, tint = warning.onContainer, modifier = Modifier.padding(top = 2.dp).size(20.dp))
            Spacer(Modifier.width(Spacing.x1_5))
            Column(Modifier.weight(1f).padding(end = Spacing.x1)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    color = warning.onContainer,
                    modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite },
                )
                Spacer(Modifier.height(Spacing.half))
                Text(body, style = MaterialTheme.typography.bodyMedium, color = warning.onContainer)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(
                onClick = onAction,
                enabled = !retrying,
                modifier = Modifier.heightIn(min = Spacing.touchTarget),
                colors = ButtonDefaults.textButtonColors(contentColor = warning.onContainer, disabledContentColor = warning.onContainer.copy(alpha = 0.6f)),
            ) {
                Text(if (retrying) stringResource(R.string.overview_checking) else actionLabel)
            }
        }
    }
}

/** An invitation to the first-run pass: the labelled share now, to scale, and one action. */
@Composable
private fun FirstRunCard(state: FirstRunUi, onOpen: () -> Unit) {
    ThemisCard(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1),
        contentPadding = PaddingValues(start = Spacing.x2, end = Spacing.x2, top = Spacing.x2, bottom = Spacing.x1_5),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(ThemisIcons.Label, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(Spacing.x1))
            Text(
                stringResource(R.string.firstrun_card_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
        }
        Spacer(Modifier.height(Spacing.half))
        Text(
            stringResource(R.string.firstrun_card_body, PercentFormat.progress(state.coveredBp)),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(Spacing.x1_5))
        CoverageBar(state.coveredBp, state.targetBp)
        Spacer(Modifier.height(Spacing.x1_5))
        ThemisButton(stringResource(R.string.firstrun_card_action), onClick = onOpen, emphasis = ButtonEmphasis.TONAL)
    }
}

/** "12 payments without a label": a quiet line with a plain action, not a warning. */
@Composable
private fun UnlabelledLine(count: Int, onOpen: () -> Unit) {
    val text = pluralStringResource(R.plurals.overview_unlabelled, count, count)
    ThemisCard(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1),
        onClick = onOpen,
        onClickLabel = stringResource(R.string.overview_unlabelled_action),
        contentPadding = PaddingValues(horizontal = Spacing.x2, vertical = Spacing.x1_5),
    ) {
        Row(Modifier.heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(ThemisIcons.Label, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(Spacing.x1_5))
            Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(Spacing.x1))
            Text(stringResource(R.string.overview_unlabelled_action), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
    }
}

/** Payments that need a look: one amber line with the count and a plain action. */
@Composable
private fun ReviewBanner(count: Int, onReviewClick: () -> Unit) {
    val warning = Themis.semantic.warning
    ThemisCard(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1),
        color = warning.container,
        onClick = onReviewClick,
        onClickLabel = stringResource(R.string.overview_review_banner_action),
        contentPadding = PaddingValues(start = Spacing.x2, end = Spacing.x2, top = Spacing.x1_5, bottom = Spacing.x1_5),
    ) {
        Row(Modifier.heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(ThemisIcons.Warning, contentDescription = null, tint = warning.onContainer, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(Spacing.x1_5))
            Text(
                pluralStringResource(R.plurals.overview_review_count, count, count),
                style = MaterialTheme.typography.titleSmall,
                color = warning.onContainer,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(Spacing.x1))
            // At large text the count needs the width; the chevron and the click label still say where it goes.
            if (LocalDensity.current.fontScale < 1.5f) {
                Text(stringResource(R.string.overview_review_banner_action), style = MaterialTheme.typography.labelLarge, color = warning.onContainer)
            }
            Icon(ThemisIcons.ChevronRight, contentDescription = null, tint = warning.onContainer, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun DayHeader(day: DayGroupUi, state: MonthOverviewUi) {
    val label = when (day.relative) {
        RelativeDay.TODAY -> stringResource(R.string.overview_today)
        RelativeDay.YESTERDAY -> stringResource(R.string.overview_yesterday)
        null -> TimeFormat.day(day.date, state.today)
    }
    val spent = day.spent?.takeIf { it.minor != 0L }
    SectionHeader(
        title = label,
        trailing = spent?.let { stringResource(R.string.overview_day_spent, MoneyFormat.format(it)) },
        trailingDescription = spent?.let { stringResource(R.string.overview_day_spent, SpokenMoney.amount(it)) },
        modifier = Modifier.padding(top = Spacing.x1),
    )
}
