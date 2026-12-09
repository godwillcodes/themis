package codes.godwill.themis.ui.components.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.components.CategoryGlyph
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.PercentFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.model.RankedBarUi
import codes.godwill.themis.ui.model.RankedChartUi
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.CategoryStyle
import codes.godwill.themis.ui.theme.Spacing

/**
 * A ranked horizontal bar chart: biggest first, each bar drawn to a straight scale against the
 * biggest, its name and exact amount and share printed with it, so the bars never carry the
 * numbers alone. The first bar takes the emphasis colour; a rolled-up "everything else" and
 * spending with no name are drawn quieter. Each row is one 48 dp TalkBack stop that opens the
 * entries behind its amount. [glyphs] shows each category's glyph tile beside its name.
 */
@Composable
fun RankedBars(
    chart: RankedChartUi,
    onOpenFigure: (String) -> Unit,
    modifier: Modifier = Modifier,
    glyphs: Boolean = false,
    labelFor: @Composable (RankedBarUi) -> String = { it.item.label },
) {
    val colors = ChartColors.current()
    val max = chart.bars.maxOfOrNull { it.item.amount.minor }?.coerceAtLeast(1L) ?: 1L
    val enter = rememberEnter(chart)
    val stacked = LocalDensity.current.fontScale >= 1.5f
    Column(modifier.fillMaxWidth()) {
        chart.bars.forEachIndexed { i, bar ->
            val label = labelFor(bar)
            val share = PercentFormat.share(bar.shareBp)
            val spoken = stringResource(R.string.charts_bar_spoken, label, SpokenMoney.amount(bar.item.amount), share)
            val id = bar.item.figureId
            val quiet = bar.rest > 0 || bar.unnamed
            val fill = when {
                quiet -> colors.comparison
                i == 0 -> colors.emphasis
                else -> colors.series
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = Spacing.touchTarget)
                    .then(if (id != null) Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.summary_open_figure)) { onOpenFigure(id) } else Modifier)
                    .clearAndSetSemantics { contentDescription = spoken }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (glyphs) {
                    CategoryGlyph(CategoryStyle.of(if (quiet) null else bar.id), size = 32.dp)
                    Spacer(Modifier.width(Spacing.x1_5))
                }
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (quiet) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            maxLines = if (stacked) 3 else 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (!stacked) {
                            Spacer(Modifier.width(Spacing.x1))
                            Text(share, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(Spacing.x1))
                            Text(MoneyFormat.format(bar.item.amount), style = AmountStyles.Small, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    if (stacked) {
                        Text("${MoneyFormat.format(bar.item.amount)} · $share", style = AmountStyles.Small, color = MaterialTheme.colorScheme.onSurface)
                    }
                    Spacer(Modifier.height(5.dp))
                    val fraction = (bar.item.amount.minor.coerceAtLeast(0L).toDouble() / max).toFloat()
                    Canvas(Modifier.fillMaxWidth().height(8.dp)) {
                        val r = CornerRadius(size.height / 2f)
                        drawRoundRect(colors.track, cornerRadius = r)
                        val w = size.width * fraction * enter
                        // A sliver still shows, so a small amount is never invisible.
                        if (fraction > 0f) drawRoundRect(fill, size = Size(w.coerceAtLeast(size.height), size.height), cornerRadius = r)
                    }
                }
            }
        }
    }
}

/** The words for a rolled-up or unnamed bar, else its own label. */
@Composable
fun rankedLabel(bar: RankedBarUi, people: Boolean): String = when {
    bar.rest > 0 -> pluralStringResource(if (people) R.plurals.charts_everyone_else else R.plurals.charts_everything_else, bar.rest, bar.rest)
    bar.unnamed -> stringResource(if (people) R.string.charts_unnamed_payee else R.string.charts_unnamed_category)
    else -> bar.item.label
}
