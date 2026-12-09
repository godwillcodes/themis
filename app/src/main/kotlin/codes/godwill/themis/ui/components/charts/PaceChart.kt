package codes.godwill.themis.ui.components.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import androidx.compose.ui.res.stringResource
import codes.godwill.themis.ui.format.CompactMoney
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.model.PaceChartUi
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.theme.NUMERIC_FEATURES
import java.time.format.TextStyle as DateStyle
import java.util.Locale

/**
 * This month's running total, day by day, against last month's, on one straight scale from zero.
 * This month is the solid line with a soft fill under it and a dot on today; last month is a quiet
 * dashed line. Each line is labelled at its end with its month and amount, so there is no legend.
 * A tap on a day shows that day's exact spending and the total so far, and opens its entries.
 */
@Composable
fun PaceChart(
    pace: PaceChartUi,
    /** Today's day of the month when this is the month running now; null for a past month. */
    today: Int?,
    onOpenFigure: (String) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 188.dp,
) {
    val colors = ChartColors.current()
    val measurer = rememberTextMeasurer()
    val labelStyle = chartText(MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = NUMERIC_FEATURES, color = colors.label))
    val endStyle = chartText(MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = NUMERIC_FEATURES))
    val enter = rememberEnter(pace.month)
    var selected by rememberSaveable(pace.month) { mutableStateOf<Int?>(null) }
    val running = remember(pace) { pace.running }
    val previous = pace.previousDrawn
    val top = maxOf(running.maxOrNull() ?: 0L, previous?.maxOrNull() ?: 0L)
    val bottom = minOf(running.minOrNull() ?: 0L, previous?.minOrNull() ?: 0L, 0L)
    val scale = remember(top, bottom) { ChartScale.of(top, bottom) }
    val n = pace.daysInMonth
    val density = LocalDensity.current
    val endGutter = with(density) { 56.dp.toPx() }
    val thisMonth = pace.month.month.getDisplayName(DateStyle.SHORT, Locale.UK)
    val lastMonth = pace.previousMonth.month.getDisplayName(DateStyle.SHORT, Locale.UK)

    Box(modifier.fillMaxWidth()) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(height)
                .pointerInput(pace) {
                    detectTapGestures { p ->
                        val plotW = size.width - endGutter
                        val i = ((p.x / plotW) * (n - 1) + 0.5f).toInt().coerceIn(0, running.size - 1)
                        selected = if (selected == i || running.isEmpty()) null else i
                    }
                },
        ) {
            val plot = Rect(0f, 18.dp.toPx(), size.width - endGutter, size.height - 20.dp.toPx())
            fun x(day: Int) = plot.left + plot.width * (if (n <= 1) 0f else day.toFloat() / (n - 1))
            fun y(v: Long) = plot.bottom - plot.height * scale.fraction(v)

            grid(scale, plot, colors, measurer, labelStyle)

            // Day labels: the 1st, every week, and the last day.
            val marks = (listOf(0) + (7 until n step 7).toList() + listOf(n - 1)).distinct().filter { it == 0 || it == n - 1 || n - 1 - it >= 3 }
            marks.forEach { d ->
                val text = if (d == 0) "1 $thisMonth" else "${d + 1}"
                val layout = measurer.measure(text, labelStyle)
                val tx = (x(d) - if (d == 0) 0f else layout.size.width / 2f).coerceIn(0f, plot.right - layout.size.width)
                drawText(layout, topLeft = Offset(tx, plot.bottom + 4.dp.toPx()))
            }

            // Last month: a dashed, quiet line over its own days (cut at this month's length).
            if (previous != null && previous.isNotEmpty()) {
                val path = Path()
                val last = minOf(previous.size, n)
                for (d in 0 until last) {
                    val px = x(d)
                    val py = y(previous[d])
                    if (d == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                drawPath(
                    path, colors.comparison,
                    style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))),
                )
                endLabel(lastMonth, previous[last - 1], x(last - 1), y(previous[last - 1]), measurer, endStyle.copy(color = colors.label), plot)
            }

            // This month: the running total so far, revealed left to right on entry.
            if (running.isNotEmpty()) {
                val line = Path()
                running.forEachIndexed { d, v -> if (d == 0) line.moveTo(x(d), y(v)) else line.lineTo(x(d), y(v)) }
                val area = Path().apply {
                    addPath(line)
                    lineTo(x(running.size - 1), y(0))
                    lineTo(x(0), y(0))
                    close()
                }
                val reveal = plot.left + (x(running.size - 1) - plot.left) * enter + 4.dp.toPx()
                clipRect(right = reveal) {
                    drawPath(area, Brush.verticalGradient(listOf(colors.series.copy(alpha = 0.16f), colors.series.copy(alpha = 0f)), startY = plot.top, endY = plot.bottom))
                    drawPath(line, colors.series, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                val endX = x(running.size - 1)
                val endY = y(running.last())
                if (today != null) {
                    // Today: a hairline down to the axis and a ringed dot in the emphasis colour.
                    drawLine(colors.emphasis.copy(alpha = 0.5f), Offset(endX, endY), Offset(endX, plot.bottom), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))
                    drawCircle(colors.card, 6.dp.toPx(), Offset(endX, endY))
                    drawCircle(colors.emphasis, 4.5.dp.toPx(), Offset(endX, endY))
                }
                if (enter >= 0.99f) endLabel(thisMonth, running.last(), endX, endY, measurer, endStyle.copy(color = colors.series), plot, above = true)
            }

            // The selected day: a guide and a dot on each line.
            selected?.let { d ->
                if (d in running.indices) {
                    drawLine(colors.label.copy(alpha = 0.6f), Offset(x(d), plot.top), Offset(x(d), plot.bottom), 1.dp.toPx())
                    previous?.getOrNull(d)?.let { drawCircle(colors.comparison, 3.5.dp.toPx(), Offset(x(d), y(it))) }
                    drawCircle(colors.card, 5.5.dp.toPx(), Offset(x(d), y(running[d])))
                    drawCircle(colors.series, 4.dp.toPx(), Offset(x(d), y(running[d])))
                }
            }
        }
        selected?.let { d ->
            val item = pace.days.getOrNull(d) ?: return@let
            val so = UiMoney(running[d], pace.spent.currency)
            val plotFraction = if (n <= 1) 0f else d.toFloat() / (n - 1)
            ChartTooltip(
                item, anchor = plotFraction * 0.82f, onOpenFigure = onOpenFigure,
                detail = stringResource(R.string.charts_pace_so_far, MoneyFormat.format(so)),
            )
        }
    }
}

/** Light horizontal gridlines with their values above them, at the left, and a firmer zero line. */
internal fun DrawScope.grid(
    scale: ChartScale,
    plot: Rect,
    colors: ChartColors,
    measurer: androidx.compose.ui.text.TextMeasurer,
    style: TextStyle,
    right: Float = plot.right,
) {
    scale.ticks.forEach { t ->
        val y = plot.bottom - plot.height * scale.fraction(t)
        val zero = t == 0L
        drawLine(if (zero) colors.axis else colors.grid, Offset(plot.left, y), Offset(right, y), if (zero) 1.dp.toPx() else 0.75.dp.toPx())
        if (!zero) {
            val layout = measurer.measure(CompactMoney.number(t), style)
            drawText(layout, topLeft = Offset(plot.left, y - layout.size.height - 1.dp.toPx()))
        }
    }
}

/** A line's direct label at its end: the month and its amount, kept inside the drawing. */
private fun DrawScope.endLabel(
    name: String,
    value: Long,
    x: Float,
    y: Float,
    measurer: androidx.compose.ui.text.TextMeasurer,
    style: TextStyle,
    plot: Rect,
    above: Boolean = false,
) {
    val layout = measurer.measure("$name ${CompactMoney.number(value)}", style)
    val lx = (x + 6.dp.toPx()).coerceAtMost(size.width - layout.size.width)
    val ly = if (above) y - layout.size.height - 4.dp.toPx() else y - layout.size.height / 2f
    drawText(layout, topLeft = Offset(lx, ly.coerceIn(0f, plot.bottom - layout.size.height)))
}
