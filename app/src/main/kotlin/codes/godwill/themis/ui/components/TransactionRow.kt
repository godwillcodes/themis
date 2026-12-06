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
import codes.godwill.themis.ui.theme.ListTreatment
import codes.godwill.themis.ui.format.displayName
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle

/** Treatments ordinary enough that the row does not need to say so. */
private val TreatmentUi.quiet: Boolean get() = this == TreatmentUi.SPENDING || this == TreatmentUi.INCOME

/** Text at or above this scale stacks the amount under the name, so neither is cut off. */
private const val STACK_FONT_SCALE = 1.5f

/**
 * One transaction, in three calm lines of hierarchy: who (the name as people write it, via
 * displayName) and the amount; then when, and one status word; with the category's glyph leading.
 *
 * One status signal, never a stack: a payment that needs a look says so in amber; otherwise a
 * transaction that is not plain spending or income names its treatment in its own colour
 * (outlined mark while provisional); otherwise spending without a label shows a dashed, empty
 * tile where its category will go. The account is a small monogram before the time, quiet.
 *
 * The whole row is one 72 dp touch target and one TalkBack stop that says everything. With a
 * [position], the row wears the skin's list treatment (hairlines, a glass slab, pebbles); with a
 * [containerKey], it grows into its detail (container transform) in the single-column layout.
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
    /** Where the row sits in its run, for the skin's list treatment. Null: a plain row. */
    position: ListPosition? = null,
    /** A key shared with the detail's container, for the container transform. Unique on screen. */
    containerKey: String? = null,
) {
    val title = row.title?.let(::displayName) ?: stringResource(row.kind.label)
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
    val unlabelledShort = stringResource(R.string.row_unlabelled)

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

    // The one status word, by priority.
    val status: Pair<String, Color>? = when {
        row.needsReview -> reviewLabel to Themis.semantic.warning.fg
        !row.treatment.quiet -> treatmentLabel to Themis.semantic[row.treatment.role].fg
        row.category != null -> row.category to MaterialTheme.colorScheme.onSurfaceVariant
        row.unlabelled -> unlabelledShort to MaterialTheme.colorScheme.onSurfaceVariant
        else -> null
    }

    val stacked = LocalDensity.current.fontScale >= STACK_FONT_SCALE
    val selectedFill = MaterialTheme.colorScheme.secondaryContainer
    val corner = Themis.tokens.shapes.card
    val selectedShape = RoundedCornerShape(if (position != null && Themis.look.list == ListTreatment.PEBBLES) Themis.tokens.shapes.tile + 8.dp else corner)

    val outer = if (position != null) {
        modifier.fillMaxWidth().skinListItem(position, inset = 72.dp)
    } else {
        modifier.fillMaxWidth().padding(horizontal = Spacing.x1)
    }
    Row(
        modifier = outer
            .then(if (containerKey != null) Modifier.sharedContainer(containerKey, corner) else Modifier)
            .clip(selectedShape)
            .background(if (selected) selectedFill else Color.Transparent)
            .clickable(onClickLabel = openLabel, onClick = onClick)
            .semantics {
                contentDescription = description
                this.selected = selected
            }
            .heightIn(min = 72.dp)
            .padding(horizontal = Spacing.x1_5, vertical = Spacing.x1_5),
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
                        // Two lines, so a name has room in a narrow pane instead of being cut short.
                        maxLines = if (stacked) 3 else 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = !stacked),
                    )
                    if (!stacked) {
                        Spacer(Modifier.width(Spacing.x1))
                        AmountText(row.amount, flow = flow, color = amountTint, modifier = amountModifier)
                    }
                }
                if (stacked) {
                    AmountText(row.amount, flow = flow, color = amountTint, modifier = amountModifier)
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ProviderMonogram(row.account, size = 14.dp, ring = Color.Transparent)
                    Spacer(Modifier.width(6.dp))
                    val meta = buildAnnotatedString {
                        append(timeText)
                        if (status != null) {
                            append("  ·  ")
                            withStyle(SpanStyle(color = status.second, fontWeight = if (status.second == MaterialTheme.colorScheme.onSurfaceVariant) null else FontWeight.Medium)) { append(status.first) }
                        }
                    }
                    Text(
                        meta,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (stacked) 3 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * The leading mark: the category's glyph on its hue when the entry has one; a dashed, empty tile
 * waiting for a label when it is spending without one; otherwise the treatment's semantic mark
 * (outlined while provisional). Decorative: the row's description already says all of it.
 */
@Composable
private fun RowMark(row: TransactionRowUi) {
    val category = row.category
    when {
        category != null && row.treatment == TreatmentUi.SPENDING -> CategoryGlyph(CategoryStyle.ofName(category), size = 44.dp)
        row.unlabelled -> EmptyLabelTile(44.dp)
        else -> SemanticAvatar(row.treatment.role, size = 44.dp, outlined = row.treatment.provisional)
    }
}

/** A dashed tile with a quiet tag glyph: a label goes here. */
@Composable
private fun EmptyLabelTile(size: androidx.compose.ui.unit.Dp) {
    val edge = MaterialTheme.colorScheme.onSurfaceVariant
    val r = Themis.tokens.shapes.tile * (size / 44.dp)
    Box(
        Modifier.size(size).drawBehind {
            val w = 1.5.dp.toPx()
            drawRoundRect(
                edge,
                topLeft = Offset(w / 2, w / 2),
                size = Size(this.size.width - w, this.size.height - w),
                cornerRadius = CornerRadius(r.toPx()),
                style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))),
            )
        },
        contentAlignment = Alignment.Center,
    ) {
        Icon(ThemisIcons.Label, contentDescription = null, tint = edge, modifier = Modifier.size(size * 0.45f))
    }
}

/** "Fee on KSh 1,250": what the shown amount is part of. [whole] is the formatted or spoken amount. */
@Composable
private fun shareCaption(share: FigureShare, whole: String): String = when (share.figure) {
    Figure.FEES -> stringResource(R.string.row_fee_of, whole)
    Figure.UNEXPLAINED -> stringResource(R.string.row_gap_before, whole)
    else -> stringResource(R.string.row_part_of, whole)
}
