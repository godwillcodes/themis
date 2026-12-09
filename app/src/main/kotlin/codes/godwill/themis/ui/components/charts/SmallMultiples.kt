package codes.godwill.themis.ui.components.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.components.CategoryGlyph
import codes.godwill.themis.ui.format.CompactMoney
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.model.TrendUi
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.CategoryStyle
import codes.godwill.themis.ui.theme.NUMERIC_FEATURES
import codes.godwill.themis.ui.theme.Spacing

/**
 * Small multiples: one small column chart per top category, the same months side by side, so the
 * eye compares shapes. Each panel has its own scale (a note says so), because the point is each
 * category's own rise and fall; the amounts are printed, so sizes are never read off the bars. The
 * month running now is drawn outlined ("so far"), never as if it were whole. A panel opens this
 * month's entries for its category.
 */
@Composable
fun SmallMultiples(
    trends: List<TrendUi>,
    columns: Int,
    onOpenFigure: (String) -> Unit,
    modifier: Modifier = Modifier,
    currentIsRunning: Boolean = true,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.x1)) {
        trends.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.x1)) {
                row.forEach { t -> TrendPanel(t, onOpenFigure, Modifier.weight(1f), currentIsRunning) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun TrendPanel(trend: TrendUi, onOpenFigure: (String) -> Unit, modifier: Modifier, currentIsRunning: Boolean) {
    val colors = ChartColors.current()
    val measurer = rememberTextMeasurer()
    val labelStyle = chartText(MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = NUMERIC_FEATURES, color = colors.label))
    val enter = rememberEnter(trend)
    val latest = trend.months.last()
    val id = latest.figureId
    val avg = trend.average
    val spoken = stringResource(
        R.string.charts_trend_spoken, trend.label,
        trend.months.joinToString("; ") { "${it.label} ${SpokenMoney.amount(it.amount)}" },
        avg?.let { SpokenMoney.amount(it) } ?: stringResource(R.string.charts_trend_no_average),
    )
    val max = trend.months.maxOfOrNull { it.amount.minor }?.coerceAtLeast(1L) ?: 1L
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .then(if (id != null) Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.summary_open_figure)) { onOpenFigure(id) } else Modifier)
            .clearAndSetSemantics { contentDescription = spoken }
            .heightIn(min = Spacing.touchTarget)
            .padding(Spacing.x1),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CategoryGlyph(CategoryStyle.of(trend.id), size = 24.dp)
            Spacer(Modifier.width(Spacing.x1))
            Text(trend.label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(6.dp))
        Text(MoneyFormat.format(latest.amount), style = AmountStyles.Small, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
        Text(
            if (avg != null) stringResource(R.string.charts_trend_average, CompactMoney.format(avg)) else stringResource(if (currentIsRunning) R.string.charts_trend_so_far else R.string.charts_trend_month),
            style = MaterialTheme.typography.labelSmall,
            color = colors.label,
            maxLines = 1,
        )
        Spacer(Modifier.height(6.dp))
        Canvas(Modifier.fillMaxWidth().height(56.dp)) {
            val n = trend.months.size
            val axisH = 14.dp.toPx()
            val plotH = size.height - axisH
            val slot = size.width / n
            val w = (slot * 0.62f).coerceAtMost(18.dp.toPx())
            val r = CornerRadius(minOf(w / 3f, 4.dp.toPx()))
            // The average as a faint dashed line across the panel.
            if (avg != null && avg.minor > 0) {
                val ay = plotH - plotH * (avg.minor.toFloat() / max).coerceIn(0f, 1f)
                drawLine(colors.comparison, Offset(0f, ay), Offset(size.width, ay), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))
            }
            trend.months.forEachIndexed { i, m ->
                val cx = slot * (i + 0.5f)
                val h = (plotH * (m.amount.minor.coerceAtLeast(0L).toFloat() / max) * enter).let { if (m.amount.minor > 0) it.coerceAtLeast(2.dp.toPx()) else 0f }
                val last = i == n - 1
                if (last && currentIsRunning) {
                    drawRoundRect(colors.emphasis.copy(alpha = 0.22f), Offset(cx - w / 2, plotH - h), Size(w, h), r)
                    drawRoundRect(colors.emphasis, Offset(cx - w / 2, plotH - h), Size(w, h), r, style = Stroke(1.5.dp.toPx()))
                } else {
                    drawRoundRect(if (last) colors.emphasis else colors.series, Offset(cx - w / 2, plotH - h), Size(w, h), r)
                }
                if (i == 0 || last) {
                    val layout = measurer.measure(m.label, labelStyle)
                    drawText(layout, topLeft = Offset((cx - layout.size.width / 2f).coerceIn(0f, size.width - layout.size.width), plotH + 2.dp.toPx()))
                }
            }
        }
    }
}
