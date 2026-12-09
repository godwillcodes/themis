package codes.godwill.themis.ui.components.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import codes.godwill.themis.ui.components.busiestIndex
import codes.godwill.themis.ui.format.CompactMoney
import codes.godwill.themis.ui.model.ChartItemUi
import codes.godwill.themis.ui.theme.NUMERIC_FEATURES

/**
 * Vertical bars on a straight scale from zero, one per item, the biggest in the emphasis colour.
 * With [valueLabels] each bar carries its compact amount on top (direct labels, no axis needed);
 * without, two light gridlines carry the scale. [axisLabels] picks which items name themselves
 * under the axis (all of them for seven days; every sixth hour). A tap selects a bar and shows its
 * exact amount; the tooltip opens its entries.
 */
@Composable
fun ColumnChart(
    items: List<ChartItemUi>,
    onOpenFigure: (String) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 148.dp,
    valueLabels: Boolean = true,
    axisLabels: (Int) -> String? = { items[it].label },
    key: Any? = items,
) {
    val colors = ChartColors.current()
    val measurer = rememberTextMeasurer()
    val labelStyle = chartText(MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = NUMERIC_FEATURES, color = colors.label))
    val valueStyle = chartText(MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = NUMERIC_FEATURES, color = MaterialTheme.colorScheme.onSurface))
    val enter = rememberEnter(key)
    var selected by rememberSaveable(key.hashCode()) { mutableStateOf<Int?>(null) }
    val amounts = items.map { it.amount.minor }
    val busiest = busiestIndex(amounts)
    val scale = ChartScale.of(amounts.maxOrNull() ?: 0L, 0L, steps = 2)
    val top = amounts.maxOrNull()?.coerceAtLeast(1L) ?: 1L
    val n = items.size.coerceAtLeast(1)
    Box(modifier.fillMaxWidth()) {
        Column {
            Spacer(Modifier.height(0.dp))
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(height)
                    .pointerInput(items) {
                        detectTapGestures { p ->
                            val i = ChartHit.slot(p.x, 0f, size.width.toFloat(), n)
                            selected = if (i == null || selected == i) null else i
                        }
                    },
            ) {
                val axisH = 18.dp.toPx()
                val headroom = if (valueLabels) 16.dp.toPx() else 14.dp.toPx()
                val plot = Rect(0f, headroom, size.width, size.height - axisH)
                if (!valueLabels) grid(scale, plot, colors, measurer, labelStyle)
                val slot = plot.width / n
                val w = (slot * if (n > 12) 0.62f else 0.56f).coerceAtMost(36.dp.toPx())
                items.forEachIndexed { i, item ->
                    val cx = plot.left + slot * (i + 0.5f)
                    val x = cx - w / 2f
                    // Value labels use their own scale (the biggest bar fills the plot); gridlines the nice scale.
                    val fraction = if (valueLabels) (item.amount.minor.coerceAtLeast(0L).toDouble() / top).toFloat() else scale.fraction(item.amount.minor.coerceAtLeast(0L))
                    val h = plot.height * fraction * enter
                    val r = CornerRadius(minOf(w / 3f, 6.dp.toPx()))
                    val fill = when {
                        selected == i -> colors.emphasis
                        selected == null && i == busiest -> colors.emphasis
                        else -> colors.series
                    }
                    if (item.amount.minor > 0) {
                        val hh = h.coerceAtLeast(3.dp.toPx())
                        drawRoundRect(fill, Offset(x, plot.bottom - hh), Size(w, hh), r)
                    }
                    if (valueLabels && item.amount.minor != 0L && enter >= 0.99f) {
                        val layout = measurer.measure(CompactMoney.number(item.amount.minor), valueStyle)
                        val ty = (plot.bottom - h - layout.size.height - 2.dp.toPx()).coerceAtLeast(0f)
                        val tx = (cx - layout.size.width / 2f).coerceIn(0f, size.width - layout.size.width)
                        drawText(layout, topLeft = Offset(tx, ty))
                    }
                    axisLabels(i)?.let { text ->
                        val layout = measurer.measure(text, labelStyle)
                        val tx = (cx - layout.size.width / 2f).coerceIn(0f, size.width - layout.size.width)
                        drawText(layout, topLeft = Offset(tx, plot.bottom + 4.dp.toPx()))
                    }
                }
                drawLine(colors.axis, Offset(plot.left, plot.bottom), Offset(plot.right, plot.bottom), 1.dp.toPx())
            }
        }
        selected?.let { i ->
            items.getOrNull(i)?.let { item -> ChartTooltip(item, (i + 0.5f) / n, onOpenFigure) }
        }
    }
}
