package codes.godwill.themis.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import codes.godwill.themis.R
import codes.godwill.themis.ui.components.AmountText
import codes.godwill.themis.ui.components.EmptyState
import codes.godwill.themis.ui.components.ListPosition
import codes.godwill.themis.ui.components.ThemisCard
import codes.godwill.themis.ui.components.skinBackdrop
import codes.godwill.themis.ui.theme.ThemisIcons
import codes.godwill.themis.ui.components.ObservationText
import codes.godwill.themis.ui.components.PageTopBar
import codes.godwill.themis.ui.components.SectionHeader
import codes.godwill.themis.ui.components.TransactionRow
import codes.godwill.themis.ui.components.rememberInsightWords
import codes.godwill.themis.ui.format.InsightRenderer
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.PercentFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.model.EntryFigureUi
import codes.godwill.themis.ui.model.EntryLineUi
import codes.godwill.themis.ui.model.FigureTitle
import codes.godwill.themis.ui.model.InsightsUi
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.Spacing
import java.time.LocalDate

/**
 * The entries behind one insight figure: the figure at the top, then each entry with the part of
 * it the figure counts and that part's share, so the list visibly adds up to the figure. A
 * derived value lists the figures it was worked out from, each under its own total.
 */
@Composable
fun EntryListScreen(
    figure: EntryFigureUi,
    insights: InsightsUi,
    today: LocalDate,
    onBack: () -> Unit,
    onRowClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    selectedKey: String? = null,
    listState: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(),
) {
    val words = rememberInsightWords(today)
    val unlabelled = stringResource(R.string.insights_unlabelled)
    LazyColumn(modifier.fillMaxSize().skinBackdrop(), state = listState, contentPadding = contentPadding) {
        item(key = "top") { PageTopBar(stringResource(R.string.entries_title), onBack = onBack) }
        item(key = "figure") {
            ThemisCard(Modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1), raised = true) {
                when (val t = figure.title) {
                    is FigureTitle.Observation -> {
                        val o = insights.observation(t.observationId)
                        val rendered = remember(o, words) { o?.let { InsightRenderer.render(it, words) } }
                        if (rendered != null) ObservationText(rendered, emphasised = o!!.emphasised, onOpenFigure = {})
                    }
                    is FigureTitle.Bar -> Text(
                        t.label ?: unlabelled,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Spacer(Modifier.height(Spacing.x1_5))
                AmountText(figure.total, style = AmountStyles.Hero, fitWidth = true)
                Text(
                    if (figure.derived) {
                        stringResource(R.string.entries_derived)
                    } else {
                        pluralStringResource(R.plurals.entries_count, figure.count, figure.count)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (figure.groups.all { it.lines.isEmpty() && it.missing == 0 }) {
            item(key = "empty") {
                EmptyState(ThemisIcons.Inbox, stringResource(R.string.entries_empty_title), stringResource(R.string.entries_empty))
            }
        }
        figure.groups.forEachIndexed { i, group ->
            // A sum has one group, and the figure above is its total: no header needed.
            if (figure.groups.size > 1 || group.label != null) {
                item(key = "g$i") {
                    SectionHeader(
                        title = group.label?.let { stringResource(it.label) } ?: pluralStringResource(R.plurals.entries_count, group.lines.size, group.lines.size),
                        trailing = MoneyFormat.format(group.total),
                        trailingDescription = SpokenMoney.amount(group.total),
                    )
                }
            }
            itemsIndexed(group.lines, key = { _, l -> "g$i-${l.row.key}" }) { n, line ->
                TransactionRow(
                    line.row.copy(amount = line.amount, share = null),
                    onClick = { onRowClick(line.row.key) },
                    selected = line.row.key == selectedKey,
                    caption = lineCaption(line),
                    position = ListPosition.of(n, group.lines.size),
                )
            }
            if (group.missing > 0) {
                item(key = "g$i-missing") {
                    Text(
                        pluralStringResource(R.plurals.entries_missing, group.missing, group.missing),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1),
                    )
                }
            }
        }
        item(key = "end") { Spacer(Modifier.height(Spacing.x3)) }
    }
}

/** "42% of this figure · Part of KSh 1,250", when the figure counts only part of the entry. */
@Composable
private fun lineCaption(line: EntryLineUi): String? = listOfNotNull(
    line.shareBp.takeIf { it > 0 }?.let { stringResource(R.string.entries_share, PercentFormat.share(it)) },
    line.row.amount.takeIf { it != line.amount }?.let { stringResource(R.string.row_part_of, MoneyFormat.format(it)) },
).joinToString(" · ").ifEmpty { null }
