package codes.godwill.themis.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.TimeFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.model.BankNameMatchUi
import codes.godwill.themis.ui.model.Figure
import codes.godwill.themis.ui.model.Flow
import codes.godwill.themis.ui.model.MonthSummaryUi
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.NUMERIC_FEATURES
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons

/** How many set-aside figures show before "Show more". */
private const val SET_ASIDE_SHOWN = 3

/** The figures listed under "kept out of in and out", in order. Each is shown only when non-empty. */
private val KEPT_APART = listOf(
    Figure.TRANSFERS_OUT, Figure.TRANSFERS_IN, Figure.PROBABLE_TRANSFERS_OUT, Figure.PROBABLE_TRANSFERS_IN,
    Figure.PENDING_INCOMING, Figure.REFUNDS, Figure.UNLINKED_REFUNDS, Figure.LOANS_REPAID, Figure.LOANS_RECEIVED,
    Figure.UNEXPLAINED,
)

/**
 * The month at a glance, every figure as the engine's totals give it. Money out first and largest (the number most people open the app
 * for), then money in and fees side by side, then everything that is kept out of in and out,
 * then how each account was checked. Every figure is a button that opens its transactions.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MonthSummaryCard(
    summary: MonthSummaryUi,
    onFigureClick: (Figure) -> Unit,
    modifier: Modifier = Modifier,
) {
    ThemisCard(modifier = modifier.fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
        Column(Modifier.padding(vertical = Spacing.x1)) {
            // The hero figure.
            FigureButton(Figure.MONEY_OUT, summary, onFigureClick) {
                Column(Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1)) {
                    Text(
                        stringResource(R.string.figure_money_out),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    AmountText(summary.total(Figure.MONEY_OUT), style = AmountStyles.Hero)
                    val pending = summary.total(Figure.PENDING)
                    if (pending.minor != 0L) {
                        Text(
                            stringResource(R.string.summary_includes_pending, MoneyFormat.format(pending)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Themis.semantic.pending.fg,
                        )
                    }
                }
            }
            InOutBar(
                moneyIn = summary.total(Figure.MONEY_IN),
                moneyOut = summary.total(Figure.MONEY_OUT),
                modifier = Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1),
            )
            // Side by side normally; stacked at large text sizes so neither figure is cut off.
            val perRow = if (LocalDensity.current.fontScale >= 1.5f) 1 else 2
            FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = perRow) {
                SmallFigure(Figure.MONEY_IN, summary, onFigureClick, Modifier.weight(1f), Flow.IN)
                SmallFigure(Figure.FEES, summary, onFigureClick, Modifier.weight(1f))
            }

            val apart = KEPT_APART.filter { summary.count(it) > 0 }
            if (apart.isNotEmpty() || summary.foreign.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = Spacing.x1), color = Themis.look.divider)
                Text(
                    stringResource(R.string.summary_kept_apart),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.half).semantics { heading() },
                )
                apart.forEach { FigureLine(it, summary.total(it), summary.count(it), onFigureClick) }
                if (summary.foreign.isNotEmpty()) {
                    FigureLine(Figure.FOREIGN, null, summary.count(Figure.FOREIGN), onFigureClick, summary.foreign)
                }
            }

            if (summary.accounts.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = Spacing.x1), color = Themis.look.divider)
                Text(
                    stringResource(R.string.summary_accounts),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.half).semantics { heading() },
                )
                summary.accounts.forEach { a ->
                    Column(Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1)) {
                        VerificationBadge(a.account.verification, account = a.account)
                        Spacer(Modifier.height(Spacing.half))
                        val parts = buildList {
                            add(pluralStringResource(R.plurals.summary_transaction_count, a.transactionCount, a.transactionCount))
                            if (a.gapCount > 0) add(pluralStringResource(R.plurals.summary_gap_count, a.gapCount, a.gapCount))
                        }
                        Text(
                            parts.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Everything the month keeps out of money in and money out (transfers between the owner's own
 * accounts, refunds, loans, money on its way, unexplained changes, other currencies), as one
 * quiet card under the hero, and how each account was checked as a footnote. Each line is a
 * button that opens exactly the entries behind its figure. Nothing to show: nothing drawn.
 */
@Composable
fun MonthSetAsideCard(
    summary: MonthSummaryUi,
    onFigureClick: (Figure) -> Unit,
    modifier: Modifier = Modifier,
    /** "Not a transfer" on a transfer paired on the bank's name: the entry keys of its sides. */
    onNotTransfer: (List<String>) -> Unit = {},
) {
    val apart = KEPT_APART.filter { summary.count(it) > 0 }
    if (apart.isEmpty() && summary.foreign.isEmpty() && summary.accounts.isEmpty()) return
    ThemisCard(modifier = modifier.fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = Spacing.x1)) {
        if (apart.isNotEmpty() || summary.foreign.isNotEmpty()) {
            Text(
                stringResource(R.string.summary_kept_apart),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(start = Spacing.x2, end = Spacing.x2, top = Spacing.x1).semantics { heading() },
            )
            Text(
                stringResource(R.string.summary_kept_apart_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.half),
            )
            // The first few, then the rest on request, so the month's own payments stay near the top.
            val lines: List<@Composable () -> Unit> = apart.map { f -> @Composable { FigureLine(f, summary.total(f), summary.count(f), onFigureClick) } } +
                if (summary.foreign.isNotEmpty()) listOf(@Composable { FigureLine(Figure.FOREIGN, null, summary.count(Figure.FOREIGN), onFigureClick, summary.foreign) }) else emptyList()
            var expanded by rememberSaveable { mutableStateOf(false) }
            val shown = if (expanded || lines.size <= SET_ASIDE_SHOWN + 1) lines else lines.take(SET_ASIDE_SHOWN)
            shown.forEach { it() }
            if (lines.size > SET_ASIDE_SHOWN + 1) {
                val more = lines.size - SET_ASIDE_SHOWN
                TextButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier.padding(horizontal = Spacing.x1).heightIn(min = Spacing.touchTarget),
                ) {
                    Text(if (expanded) stringResource(R.string.insights_show_fewer) else pluralStringResource(R.plurals.insights_show_more, more, more))
                }
            }
            summary.bankNameMatches.forEach { BankNameMatchLine(it, onNotTransfer) }
        }
        if (summary.accounts.isNotEmpty()) {
            if (apart.isNotEmpty() || summary.foreign.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1), color = Themis.look.divider)
            }
            Column(Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1), verticalArrangement = Arrangement.spacedBy(Spacing.x1)) {
                summary.accounts.forEach { a ->
                    val parts = buildList {
                        add(pluralStringResource(R.plurals.summary_transaction_count, a.transactionCount, a.transactionCount))
                        if (a.gapCount > 0) add(pluralStringResource(R.plurals.summary_gap_count, a.gapCount, a.gapCount))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ProviderMonogram(a.account, size = 18.dp, ring = Color.Transparent)
                        Spacer(Modifier.width(Spacing.x1))
                        Text(
                            stringResource(a.account.label) + " · " + stringResource(a.account.verification.label),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            parts.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (a.gapCount > 0) Themis.semantic.warning.fg else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/**
 * A transfer paired only on the bank's name, under the transfers line: the amount and day, a
 * quiet note saying how it was matched, and one tap to say it was not a transfer (it then counts
 * as the spending and income it is).
 */
@Composable
private fun BankNameMatchLine(match: BankNameMatchUi, onNotTransfer: (List<String>) -> Unit) {
    val day = TimeFormat.day(match.date, match.date)
    val what = stringResource(R.string.set_aside_bank_match, MoneyFormat.format(match.amount), day)
    val note = stringResource(R.string.set_aside_bank_match_note)
    val spoken = stringResource(R.string.set_aside_bank_match, SpokenMoney.amount(match.amount), day) + ". " + note
    Row(
        Modifier.fillMaxWidth().padding(start = Spacing.x2 + 20.dp + Spacing.x1_5, end = Spacing.x1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = spoken }) {
            Text(what, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = NUMERIC_FEATURES), color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.clearAndSetSemantics {})
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.clearAndSetSemantics {})
        }
        TextButton(
            onClick = { onNotTransfer(match.keys) },
            modifier = Modifier.heightIn(min = Spacing.touchTarget),
        ) {
            Text(stringResource(R.string.set_aside_not_transfer))
        }
    }
}

@Composable
private fun FigureButton(
    figure: Figure,
    summary: MonthSummaryUi,
    onFigureClick: (Figure) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val enabled = summary.count(figure) > 0
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = Spacing.touchTarget)
            .clickable(enabled = enabled, onClickLabel = stringResource(R.string.summary_open_figure)) { onFigureClick(figure) },
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
private fun SmallFigure(figure: Figure, summary: MonthSummaryUi, onFigureClick: (Figure) -> Unit, modifier: Modifier, flow: Flow = Flow.NONE) {
    val role = figure.role
    FigureButton(figure, summary, onFigureClick, modifier) {
        Column(Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (role != null) {
                    Icon(role.icon(), contentDescription = null, tint = Themis.semantic[role].fg, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(Spacing.half))
                }
                Text(stringResource(figure.label), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            AmountText(
                summary.total(figure),
                flow = flow,
                style = AmountStyles.Figure,
                color = if (role != null && figure != Figure.FEES) Themis.semantic[role].fg else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun FigureLine(
    figure: Figure,
    total: UiMoney?,
    count: Int,
    onFigureClick: (Figure) -> Unit,
    foreign: List<UiMoney> = emptyList(),
) {
    val role = figure.role
    val label = stringResource(figure.label)
    val countText = pluralStringResource(R.plurals.summary_transaction_count, count, count)
    val amounts = if (total != null) listOf(total) else foreign
    val spoken = listOf(label, countText) + amounts.map { SpokenMoney.amount(it) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Spacing.touchTarget)
            .clickable(onClickLabel = stringResource(R.string.summary_open_figure)) { onFigureClick(figure) }
            .semantics { contentDescription = spoken.joinToString(", ") }
            .padding(horizontal = Spacing.x2, vertical = Spacing.x1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.clearAndSetSemantics {}, verticalAlignment = Alignment.CenterVertically) {
            if (role != null) {
                Icon(role.icon(), contentDescription = null, tint = Themis.semantic[role].fg, modifier = Modifier.size(20.dp))
            } else {
                Icon(ThemisIcons.Category, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(Spacing.x1_5))
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                Text(countText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(Spacing.x1))
            Column(horizontalAlignment = Alignment.End) {
                amounts.forEach { AmountText(it, style = AmountStyles.Small) }
            }
        }
    }
}

/**
 * The engine's money in against its money out, drawn to scale on one shared axis and labelled,
 * so the two can be compared at a glance on the outer screen. One TalkBack stop.
 */
@Composable
fun InOutBar(moneyIn: UiMoney, moneyOut: UiMoney, modifier: Modifier = Modifier) {
    val max = maxOf(moneyIn.minor, moneyOut.minor, 1L).toFloat()
    val inLabel = stringResource(R.string.figure_money_in)
    val outLabel = stringResource(R.string.figure_money_out)
    val description = "$inLabel ${SpokenMoney.amount(moneyIn)}, $outLabel ${SpokenMoney.amount(moneyOut)}"
    Column(
        modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = description },
        verticalArrangement = Arrangement.spacedBy(Spacing.x1),
    ) {
        ScaleBar(inLabel, moneyIn.minor / max, Themis.semantic.moneyIn.fg)
        ScaleBar(outLabel, moneyOut.minor / max, Themis.semantic.moneyOut.fg)
    }
}

/** A label over a bar. Every bar starts at the same edge and spans the same width, so lengths compare. */
@Composable
private fun ScaleBar(label: String, fraction: Float, color: Color) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(2.dp))
        Canvas(Modifier.fillMaxWidth().height(8.dp)) {
            val radius = CornerRadius(size.height / 2, size.height / 2)
            drawRoundRect(track, Offset.Zero, size, radius)
            val w = size.width * fraction.coerceIn(0f, 1f)
            if (w > 0f) drawRoundRect(color, Offset(if (rtl) size.width - w else 0f, 0f), Size(w, size.height), radius)
        }
    }
}
