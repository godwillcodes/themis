package codes.godwill.themis.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.model.ReviewKind
import codes.godwill.themis.ui.model.TransferNote
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.format.MoneyFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.ui.draw.clip
import codes.godwill.themis.ui.components.rememberHaptics
import codes.godwill.themis.ui.model.ReviewGroup
import codes.godwill.themis.ui.screens.parts.FlowCard
import codes.godwill.themis.ui.screens.parts.IconTile
import codes.godwill.themis.ui.components.AmountText
import codes.godwill.themis.ui.components.EmptyState
import codes.godwill.themis.ui.components.SectionHeader
import codes.godwill.themis.ui.components.TransactionRow
import codes.godwill.themis.ui.components.icon
import codes.godwill.themis.ui.format.TimeFormat
import codes.godwill.themis.ui.model.ReviewAction
import codes.godwill.themis.ui.model.ReviewItemUi
import codes.godwill.themis.ui.model.ReviewQueueUi
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons
import java.time.LocalDate

/**
 * Everything Themis could not settle on its own, grouped by what kind of decision it needs.
 * Each item has one primary answer and one alternative. Unknown messages show only when and
 * from whom; their text is read live from the inbox when the owner asks, never stored. On a
 * wide screen an entry opens beside the list.
 */
@Composable
fun ReviewQueueScreen(
    queue: ReviewQueueUi,
    onAction: (ReviewItemUi, ReviewAction) -> Unit,
    onOpenTransaction: (String) -> Unit,
    /** Nairobi's date today, from the caller: screens read no clock. */
    today: LocalDate,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(),
) {
    val haptics = rememberHaptics()
    val answer: (ReviewItemUi, ReviewAction) -> Unit = { item, action -> haptics.confirm(); onAction(item, action) }
    LazyColumn(modifier.fillMaxSize(), state = listState, contentPadding = contentPadding) {
        item(key = "title") {
            Column(Modifier.padding(start = Spacing.x2, end = Spacing.x2, top = Spacing.x3, bottom = Spacing.x1)) {
                Text(
                    stringResource(R.string.review_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { heading() },
                )
                if (!queue.isEmpty) {
                    Spacer(Modifier.height(Spacing.half))
                    Text(
                        pluralStringResource(R.plurals.review_subtitle, queue.count, queue.count),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        if (queue.isEmpty) {
            item(key = "empty") {
                EmptyState(ThemisIcons.Check, stringResource(R.string.review_empty_title), stringResource(R.string.review_empty_body))
            }
        }
        queue.sections.forEach { section ->
            item(key = "section-${section.group}") {
                SectionTitle(section.group, section.items.size)
            }
            items(section.items, key = { it.id }) { item ->
                ReviewCard(item, answer, onAction, onOpenTransaction, today, Modifier.animateItem())
            }
        }
        item(key = "end") { Spacer(Modifier.size(Spacing.x3)) }
    }
}

/** A group's heading: its mark, its name, how many wait, and one line on what it means. */
@Composable
private fun SectionTitle(group: ReviewGroup, count: Int) {
    val role = group.role
    Column(Modifier.padding(start = Spacing.x2, end = Spacing.x2, top = Spacing.x3, bottom = Spacing.x1)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics(mergeDescendants = true) { heading() }) {
            IconTile(role.icon(), Themis.semantic[role].fg, size = 32.dp)
            Spacer(Modifier.width(Spacing.x1_5))
            Text(
                stringResource(group.title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(Spacing.x1))
            Box(
                Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(horizontal = Spacing.x1_5, vertical = Spacing.half),
            ) {
                Text(count.toString(), style = AmountStyles.Small, color = MaterialTheme.colorScheme.onSurface)
            }
        }
        Spacer(Modifier.height(Spacing.x1))
        Text(
            stringResource(group.explanation),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewCard(
    item: ReviewItemUi,
    onAnswer: (ReviewItemUi, ReviewAction) -> Unit,
    onAction: (ReviewItemUi, ReviewAction) -> Unit,
    onOpenTransaction: (String) -> Unit,
    today: LocalDate,
    modifier: Modifier = Modifier,
) {
    FlowCard(modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1)) {
        Column(Modifier.padding(vertical = Spacing.x1)) {
            Row(
                Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(item.kind.label),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                item.gapDifference?.let {
                    val warning = Themis.semantic.warning
                    Box(Modifier.clip(CircleShape).background(warning.container).padding(horizontal = Spacing.x1_5, vertical = Spacing.half)) {
                        AmountText(it, style = AmountStyles.Small, color = warning.onContainer)
                    }
                }
            }
            if (item.receivedAtMs != null && item.sender != null) {
                val date = TimeFormat.date(item.receivedAtMs)
                Text(
                    stringResource(R.string.review_from_sender, item.sender, "${TimeFormat.day(date, today)}, ${TimeFormat.time(item.receivedAtMs)}"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.x2),
                )
            } else if (item.entries.isEmpty() && item.messageCount > 0) {
                Text(
                    pluralStringResource(R.plurals.review_message_count, item.messageCount, item.messageCount),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.x2),
                )
            }
            item.entries.forEach { row -> TransactionRow(row, onClick = { onOpenTransaction(row.key) }) }
            item.transferNote?.let { note ->
                val amount = item.transferGap?.let { MoneyFormat.format(UiMoney(Math.abs(it.minor), it.currency)) }
                val text = when (note) {
                    TransferNote.FEE -> amount?.let { stringResource(R.string.review_transfer_gap_fee, it) }
                    TransferNote.TOO_BIG -> amount?.let { stringResource(R.string.review_transfer_gap_too_big, it) }
                    TransferNote.MORE_IN -> amount?.let { stringResource(R.string.review_transfer_gap_more_in, it) }
                    TransferNote.PRINTED_FEE -> amount?.let { stringResource(R.string.review_transfer_gap_printed_fee, it) }
                    TransferNote.TWO_CURRENCIES -> stringResource(R.string.review_transfer_two_currencies)
                    TransferNote.SAME_ACCOUNT -> stringResource(R.string.review_transfer_same_account)
                    TransferNote.NOT_A_TRANSFER_KIND -> stringResource(R.string.review_transfer_not_a_transfer_kind)
                }
                if (text != null) {
                    Text(
                        text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.half),
                    )
                }
            }
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.x1_5, vertical = Spacing.half),
                horizontalArrangement = Arrangement.spacedBy(Spacing.x1, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(Spacing.half),
            ) {
                // Showing a message or opening a choice is not an answer: no tap back for those.
                val secondary = item.kind.secondary
                TextButton(
                    onClick = { if (secondary.answers) onAnswer(item, secondary) else onAction(item, secondary) },
                    modifier = Modifier.heightIn(min = Spacing.touchTarget),
                ) { Text(stringResource(secondary.label)) }
                val primary = item.kind.primary
                Button(
                    onClick = { if (primary.answers) onAnswer(item, primary) else onAction(item, primary) },
                    shape = CircleShape,
                    modifier = Modifier.heightIn(min = Spacing.touchTarget),
                ) { Text(stringResource(primary.label)) }
            }
        }
    }
}

/** Whether the action settles the item there and then (and so earns the haptic confirm). */
private val ReviewAction.answers: Boolean
    get() = when (this) {
        ReviewAction.SHOW_MESSAGE, ReviewAction.EXPLAIN_GAP, ReviewAction.CHOOSE_ENTRY -> false
        else -> true
    }
