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
 * from whom; their text is read live from the inbox when the owner asks, never stored.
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
    LazyColumn(modifier.fillMaxSize(), state = listState, contentPadding = contentPadding) {
        item(key = "title") {
            Text(
                stringResource(R.string.review_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x2).semantics { heading() },
            )
        }
        if (queue.isEmpty) {
            item(key = "empty") {
                EmptyState(ThemisIcons.Check, stringResource(R.string.review_empty_title), stringResource(R.string.review_empty_body))
            }
        }
        queue.sections.forEach { section ->
            item(key = "section-${section.group}") {
                Column {
                    SectionHeader(stringResource(section.group.title), trailing = section.items.size.toString())
                    Text(
                        stringResource(section.group.explanation),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = Spacing.x2).padding(bottom = Spacing.x1),
                    )
                }
            }
            items(section.items, key = { it.id }) { item ->
                ReviewCard(item, onAction, onOpenTransaction, today)
            }
        }
        item(key = "end") { Spacer(Modifier.size(Spacing.x3)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewCard(
    item: ReviewItemUi,
    onAction: (ReviewItemUi, ReviewAction) -> Unit,
    onOpenTransaction: (String) -> Unit,
    today: LocalDate,
) {
    val role = item.kind.group.role
    OutlinedCard(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1),
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(vertical = Spacing.x1)) {
            Row(
                Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(role.icon(), contentDescription = null, tint = Themis.semantic[role].fg, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(Spacing.x1))
                Text(
                    stringResource(item.kind.label),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                item.gapDifference?.let {
                    AmountText(it, style = AmountStyles.Small, color = Themis.semantic.warning.fg)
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
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.x1),
                horizontalArrangement = Arrangement.spacedBy(Spacing.x1, Alignment.End),
            ) {
                TextButton(onClick = { onAction(item, item.kind.secondary) }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                    Text(stringResource(item.kind.secondary.label))
                }
                FilledTonalButton(onClick = { onAction(item, item.kind.primary) }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                    Text(stringResource(item.kind.primary.label))
                }
            }
        }
    }
}
