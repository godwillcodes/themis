package codes.godwill.themis.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import codes.godwill.themis.ui.theme.CategoryStyle
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.format.TimeFormat
import codes.godwill.themis.ui.model.Figure
import codes.godwill.themis.ui.model.FigureShare
import codes.godwill.themis.ui.model.Flow
import codes.godwill.themis.ui.model.TransactionRowUi
import codes.godwill.themis.ui.model.TreatmentUi
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons

/** Treatments ordinary enough that the row does not need a pill to say so. */
private val TreatmentUi.quiet: Boolean get() = this == TreatmentUi.SPENDING || this == TreatmentUi.INCOME

/** Text at or above this scale stacks the amount under the name, so neither is cut off. */
private const val STACK_FONT_SCALE = 1.5f

/**
 * One transaction: who, when (Nairobi time), which account, the amount, and a pill when it is
 * not plain spending or income. The whole row is one 72 dp touch target and one TalkBack stop.
 */
@Composable
fun TransactionRow(
    row: TransactionRowUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    amountModifier: Modifier = Modifier,
    /** A line under the title, such as an entry's share of the figure it is listed under. */
    caption: String? = null,
) {
    val title = row.title ?: stringResource(row.kind.label)
    val time = TimeFormat.time(row.occurredAtMs)
    val timeText = if (row.timeApproximate) "≈$time" else time
    val account = stringResource(row.account.label)
    val treatmentLabel = stringResource(row.treatment.label)
    val reviewLabel = stringResource(R.string.row_needs_review)
    val spokenTime = if (row.timeApproximate) stringResource(R.string.row_approximate_time_spoken, time) else time
    val openLabel = stringResource(R.string.row_open)
    // In a filtered list the amount may be the figure's part of the transaction: say whose.
    val share = row.share
    val flow = if (share?.figure == Figure.UNEXPLAINED) Flow.NONE else row.flow
    val amountTint = share?.figure?.role?.let { Themis.semantic[it].fg } ?: amountColor(row.treatment, row.flow)
    val shareText = listOfNotNull(share?.let { shareCaption(it, MoneyFormat.format(it.of)) }, caption).joinToString(" · ").ifEmpty { null }
    val shareSpoken = listOfNotNull(share?.let { shareCaption(it, SpokenMoney.amount(it.of)) }, caption).joinToString(", ").ifEmpty { null }
    val unlabelledSpoken = stringResource(R.string.row_unlabelled_spoken)

    val description = buildList {
        add(title)
        add(SpokenMoney.phrase(row.amount, flow))
        shareSpoken?.let(::add)
        add(spokenTime)
        add(account)
        if (!row.treatment.quiet) add(treatmentLabel)
        row.category?.let(::add)
        if (row.unlabelled) add(unlabelledSpoken)
        if (row.needsReview) add(reviewLabel)
    }.joinToString(", ")

    val stacked = LocalDensity.current.fontScale >= STACK_FONT_SCALE
    val background = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
    val selectedShape = RoundedCornerShape(Themis.tokens.shapes.card)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.x1)
            .clip(selectedShape)
            .background(background)
            .clickable(onClickLabel = openLabel, onClick = onClick)
            .semantics {
                contentDescription = description
                this.selected = selected
            }
            .heightIn(min = 72.dp)
            .padding(horizontal = Spacing.x1, vertical = Spacing.x1_5),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The content below is described once, above; its own nodes are hidden from TalkBack.
        Row(Modifier.clearAndSetSemantics {}, verticalAlignment = Alignment.CenterVertically) {
            RowMark(row)
            Spacer(Modifier.width(Spacing.x1_5))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = if (stacked) 3 else 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = !stacked),
                    )
                    if (!stacked) {
                        Spacer(Modifier.width(Spacing.x1))
                        RowAmount(row, flow, amountTint, amountModifier)
                    }
                }
                if (stacked) {
                    RowAmount(row, flow, amountTint, amountModifier)
                }
                if (shareText != null) {
                    Text(
                        shareText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (stacked) 3 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.size(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.x1)) {
                    if (row.needsReview) {
                        Icon(
                            ThemisIcons.Warning,
                            contentDescription = null,
                            tint = Themis.semantic.warning.fg,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(
                        listOfNotNull(timeText, account, row.category).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (stacked) 3 else 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = !stacked),
                    )
                    if (!row.treatment.quiet && !stacked) TreatmentChip(row.treatment)
                    if (row.unlabelled && !stacked) UnlabelledChip()
                }
                if (!row.treatment.quiet && stacked) {
                    Spacer(Modifier.size(Spacing.half))
                    TreatmentChip(row.treatment)
                }
                if (row.unlabelled && stacked) {
                    Spacer(Modifier.size(Spacing.half))
                    UnlabelledChip()
                }
            }
        }
    }
}

/**
 * The leading mark: the category's glyph on its hue when the entry has one, otherwise the
 * treatment's semantic mark (outlined while provisional), with the account's monogram tucked
 * into the corner. Decorative: the row's description already says all of it.
 */
@Composable
private fun RowMark(row: TransactionRowUi) {
    Box(Modifier.size(52.dp)) {
        val category = row.category
        if (category != null && row.treatment == TreatmentUi.SPENDING) {
            CategoryGlyph(CategoryStyle.ofName(category), Modifier.align(Alignment.TopStart), size = 44.dp)
        } else {
            SemanticAvatar(row.treatment.role, Modifier.align(Alignment.TopStart), size = 44.dp, outlined = row.treatment.provisional)
        }
        ProviderMonogram(row.account, Modifier.align(Alignment.BottomEnd).clearAndSetSemantics {}, size = 18.dp)
    }
}

/** The amount with a direction arrow: out in the text colour, in in green, never red. */
@Composable
private fun RowAmount(row: TransactionRowUi, flow: Flow, tint: Color, modifier: Modifier) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val arrow = when (flow) {
            Flow.IN -> ThemisIcons.MoneyIn
            Flow.OUT -> ThemisIcons.MoneyOut
            Flow.NONE -> null
        }
        if (arrow != null) {
            Icon(arrow, contentDescription = null, tint = if (flow == Flow.OUT) MaterialTheme.colorScheme.onSurfaceVariant else tint, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(2.dp))
        }
        AmountText(row.amount, flow = flow, color = tint, modifier = modifier)
    }
}

/** "Fee on KSh 1,250": what the shown amount is part of. [whole] is the formatted or spoken amount. */
@Composable
private fun shareCaption(share: FigureShare, whole: String): String = when (share.figure) {
    Figure.FEES -> stringResource(R.string.row_fee_of, whole)
    Figure.UNEXPLAINED -> stringResource(R.string.row_gap_before, whole)
    else -> stringResource(R.string.row_part_of, whole)
}
