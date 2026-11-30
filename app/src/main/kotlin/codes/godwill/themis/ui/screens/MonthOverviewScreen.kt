package codes.godwill.themis.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import androidx.compose.foundation.clickable
import codes.godwill.themis.ui.components.CoverageBar
import codes.godwill.themis.ui.components.EmptyState
import codes.godwill.themis.ui.format.PercentFormat
import codes.godwill.themis.ui.model.FirstRunUi
import codes.godwill.themis.ui.components.MonthSummaryCard
import codes.godwill.themis.ui.components.SectionHeader
import codes.godwill.themis.ui.components.TransactionRow
import codes.godwill.themis.ui.components.sharedAmount
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.format.TimeFormat
import codes.godwill.themis.ui.model.DayGroupUi
import codes.godwill.themis.ui.model.Figure
import codes.godwill.themis.ui.model.MonthOverviewUi
import codes.godwill.themis.ui.model.RelativeDay
import codes.godwill.themis.ui.model.ScanBanner
import codes.godwill.themis.ui.model.ScanHealthUi
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons

/**
 * The month: summary first, then every transaction grouped by Nairobi day, newest first.
 * Tapping a figure filters the list to exactly the transactions behind it.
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
) {
    val days = state.filtered(filter)
    val now by rememberNow()
    val banner = scan.banner(now)
    LazyColumn(modifier.fillMaxSize(), state = listState, contentPadding = contentPadding) {
        item(key = "header") {
            MonthHeader(state, onPreviousMonth, onNextMonth, onEditAccounts, onSettings)
        }
        item(key = "updated") { UpdatedLine(scan, now) }
        if (banner != null) {
            item(key = "scan-banner") { ScanBannerCard(banner, now, running = scan.running, onRetry = onRetry, onOpenSettings = onOpenSettings) }
        }
        if (state.reviewCount > 0) {
            item(key = "review-banner") { ReviewBanner(state.reviewCount, onReviewClick) }
        }
        item(key = "summary") {
            MonthSummaryCard(
                state.summary,
                onFigureClick = onFigureClick,
                modifier = Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1),
            )
        }
        if (firstRun != null && !firstRun.reached && firstRun.groups.isNotEmpty() && filter == null) {
            item(key = "first-run") { FirstRunCard(firstRun, onOpenFirstRun) }
        }
        if (unlabelledCount > 0 && filter == null) {
            item(key = "unlabelled") { UnlabelledLine(unlabelledCount, onOpenUnlabelled) }
        }
        if (filter != null) {
            item(key = "filter") {
                Row(Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1)) {
                    InputChip(
                        selected = true,
                        onClick = onClearFilter,
                        label = { Text(stringResource(R.string.overview_showing, stringResource(filter.label))) },
                        trailingIcon = {
                            Icon(ThemisIcons.Close, contentDescription = stringResource(R.string.overview_clear_filter), modifier = Modifier.size(InputChipDefaults.IconSize))
                        },
                    )
                }
            }
        }
        if (state.isEmpty) {
            item(key = "empty") {
                EmptyState(ThemisIcons.Inbox, stringResource(R.string.overview_empty_title), stringResource(R.string.overview_empty_body))
            }
        } else if (days.isEmpty()) {
            item(key = "filter-empty") {
                Text(
                    stringResource(R.string.overview_filter_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(Spacing.x3),
                )
            }
        }
        days.forEach { day ->
            stickyHeader(key = "day-${day.date}") { DayHeader(day, state) }
            items(day.rows, key = { it.key }) { row ->
                TransactionRow(
                    row,
                    onClick = { onRowClick(row.key) },
                    selected = row.key == selectedKey,
                    amountModifier = sharedAmount(row.key),
                )
            }
        }
        item(key = "end") { Spacer(Modifier.size(Spacing.x3)) }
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

@Composable
private fun MonthHeader(
    state: MonthOverviewUi,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onEditAccounts: (() -> Unit)?,
    onSettings: (() -> Unit)?,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.x1, vertical = Spacing.x1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onPreviousMonth, enabled = state.canGoBack) {
            Icon(ThemisIcons.ChevronLeft, contentDescription = stringResource(R.string.overview_previous_month))
        }
        Text(
            TimeFormat.month(state.summary.month),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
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

/** "Updated 5 min ago", quietly, under the month. "Checking for new messages" while a check runs. */
@Composable
private fun UpdatedLine(scan: ScanHealthUi, now: Long) {
    val last = scan.lastSuccessAtMs
    val text = when {
        scan.running -> stringResource(R.string.overview_checking)
        last == null -> return
        else -> stringResource(R.string.overview_updated, updatedAgo(last, now))
    }
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        // Not a live region: it changes every minute, and TalkBack would read it each time.
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.x2),
    )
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
 * check succeeds, because what is on screen may be missing recent payments.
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
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1),
        colors = CardDefaults.cardColors(containerColor = warning.container, contentColor = warning.onContainer),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(Modifier.padding(start = Spacing.x2, end = Spacing.x2, top = Spacing.x2, bottom = Spacing.x1)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(ThemisIcons.Warning, contentDescription = null, modifier = Modifier.padding(top = 2.dp).size(20.dp))
                Spacer(Modifier.width(Spacing.x1_5))
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite },
                    )
                    Spacer(Modifier.height(Spacing.half))
                    Text(body, style = MaterialTheme.typography.bodyMedium)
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
}

/** An invitation to the first-run pass: the labelled share now, to scale, and one action. */
@Composable
private fun FirstRunCard(state: FirstRunUi, onOpen: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.padding(start = Spacing.x2, end = Spacing.x1, top = Spacing.x2, bottom = Spacing.x1)) {
            Text(
                stringResource(R.string.firstrun_card_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(Spacing.half))
            Text(
                stringResource(R.string.firstrun_card_body, PercentFormat.progress(state.coveredBp)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = Spacing.x1),
            )
            Spacer(Modifier.height(Spacing.x1_5))
            CoverageBar(state.coveredBp, state.targetBp, Modifier.padding(end = Spacing.x1))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onOpen, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                    Text(stringResource(R.string.firstrun_card_action))
                }
            }
        }
    }
}

/** "12 payments without a label", quietly: a row, not a warning. */
@Composable
private fun UnlabelledLine(count: Int, onOpen: () -> Unit) {
    val text = pluralStringResource(R.plurals.overview_unlabelled, count, count)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = stringResource(R.string.overview_unlabelled_action), onClick = onOpen)
            .heightIn(min = 56.dp)
            .padding(horizontal = Spacing.x2, vertical = Spacing.x1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(ThemisIcons.Label, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(Spacing.x1_5))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
        Text(stringResource(R.string.overview_unlabelled_action), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun ReviewBanner(count: Int, onReviewClick: () -> Unit) {
    val warning = Themis.semantic.warning
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1),
        colors = CardDefaults.cardColors(containerColor = warning.container, contentColor = warning.onContainer),
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            Modifier.heightIn(min = 56.dp).padding(start = Spacing.x2, end = Spacing.x1, top = Spacing.x1, bottom = Spacing.x1),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(ThemisIcons.Warning, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(Spacing.x1_5))
            Text(
                stringResource(R.string.overview_review_banner, count),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onReviewClick, colors = ButtonDefaults.textButtonColors(contentColor = warning.onContainer)) {
                Text(stringResource(R.string.overview_review_banner_action))
            }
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
    )
}
