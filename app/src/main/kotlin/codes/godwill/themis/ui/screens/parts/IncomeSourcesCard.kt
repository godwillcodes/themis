package codes.godwill.themis.ui.screens.parts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.components.ThemisCard
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.format.displayName
import codes.godwill.themis.ui.model.IncomeSourceUi
import codes.godwill.themis.ui.model.IncomeSourcesUi
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis

/**
 * "Where your money came from": the month's income by payer, the biggest first, each with a bar drawn
 * to scale against the largest, then the income whose texts name nobody, said plainly. Every figure
 * is core IncomeSources', and the lines add up to the money-in figure above them. Transfers between
 * the owner's own accounts are never here.
 */
@Composable
fun IncomeSourcesCard(sources: IncomeSourcesUi, modifier: Modifier = Modifier) {
    val largest = sources.lines.maxOf { it.total.minor }.coerceAtLeast(1L)
    ThemisCard(modifier.fillMaxWidth()) {
        Text(
            stringResource(R.string.engine_income_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        val payers = sources.lines.count { it.payer != null }
        Text(
            if (payers == 0) stringResource(R.string.engine_income_no_payers) else pluralStringResource(R.plurals.engine_income_payers, payers, payers),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(Spacing.x1))
        sources.lines.forEach { line -> SourceLine(line, line.total.minor.toFloat() / largest) }
    }
}

@Composable
private fun SourceLine(line: IncomeSourceUi, share: Float) {
    val name = line.payer?.let(::displayName) ?: stringResource(R.string.engine_income_unnamed)
    val amount = MoneyFormat.format(line.total)
    val count = pluralStringResource(R.plurals.engine_income_payments, line.count, line.count)
    val spoken = stringResource(R.string.engine_income_line_spoken, SpokenMoney.amount(line.total), name, count)
    val inColor = Themis.semantic.moneyIn.fg
    val track = Themis.look.chartTrack
    val named = line.payer != null
    val stacked = LocalDensity.current.fontScale >= 1.5f
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.x1)
            .clearAndSetSemantics { contentDescription = spoken },
    ) {
        if (stacked) {
            Text(
                name,
                style = MaterialTheme.typography.bodyLarge.copy(fontStyle = if (named) FontStyle.Normal else FontStyle.Italic),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(amount, style = AmountStyles.Row, color = MaterialTheme.colorScheme.onSurface)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    name,
                    style = MaterialTheme.typography.bodyLarge.copy(fontStyle = if (named) FontStyle.Normal else FontStyle.Italic),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(Spacing.x1))
                Text(amount, style = AmountStyles.Row, color = MaterialTheme.colorScheme.onSurface)
            }
        }
        Spacer(Modifier.height(6.dp))
        Canvas(Modifier.fillMaxWidth().height(6.dp)) {
            val r = CornerRadius(size.height / 2, size.height / 2)
            drawRoundRect(track, size = size, cornerRadius = r)
            val w = (size.width * share).coerceAtLeast(size.height)
            val left = if (rtl) size.width - w else 0f
            drawRoundRect(
                if (named) inColor else inColor.copy(alpha = 0.45f),
                topLeft = androidx.compose.ui.geometry.Offset(left, 0f),
                size = Size(w, size.height),
                cornerRadius = r,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            if (named) count else stringResource(R.string.engine_income_unnamed_note, count),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
