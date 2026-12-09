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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import codes.godwill.themis.ui.format.CompactMoney
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.model.ChartItemUi
import codes.godwill.themis.ui.model.MonthFlowUi
import codes.godwill.themis.ui.theme.NUMERIC_FEATURES
import java.time.format.TextStyle as DateStyle
import java.util.Locale

/**
 * Money in against money out, month by month: for each month a bar of money in (the money-in
 * colour) beside a bar of what went out (the month view's money out in the series colour, with the
 * fees stacked on top in the fee colour), and a line through what was left (in plus refunds minus out), dotted
 * through a month the history only partly covers. Transfers between the owner's own accounts are in
 * none of them. The latest month's bars and the line are labelled where they end, so there is no
 * legend. A tap on a month shows its exact figures.
 */
@Composable
fun FlowChart(
    flows: List<MonthFlowUi>,
    onOpenFigure: (String) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 200.dp,
) {
    val colors = ChartColors.current()
    val measurer = rememberTextMeasurer()
    val labelStyle = chartText(MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = NUMERIC_FEATURES, color = colors.label))
    val enter = rememberEnter(flows.lastOrNull()?.month)
    var selected by rememberSaveable(flows.lastOrNull()?.month) { mutableStateOf<Int?>(null) }
    val n = flows.size.coerceAtLeast(1)
    val high = flows.maxOfOrNull { maxOf(it.moneyIn.amount.minor, it.out.minor) } ?: 0L
    val low = flows.minOfOrNull { minOf(it.net.minor, 0L) } ?: 0L
    val scale = ChartScale.of(high, low)
    val inWord = stringResource(R.string.charts_flow_in_short)
    val outWord = stringResource(R.string.charts_flow_out_short)
    val leftWord = stringResource(R.string.charts_flow_left_short)
    // The bars start after the widest axis figure, so no bar ever sits on a figure.
    val sixDp = with(androidx.compose.ui.platform.LocalDensity.current) { 6.dp.toPx() }
    val gutterPx = scale.ticks.maxOf { measurer.measure(CompactMoney.number(it), labelStyle).size.width }.toFloat() + sixDp
    Box(modifier.fillMaxWidth()) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(height)
                .pointerInput(flows, gutterPx) {
                    detectTapGestures { p ->
                        // A month's left bar is money in, its right bar what went out: each opens its own entries.
                        val w = size.width - gutterPx
                        val i = ChartHit.slot(p.x, gutterPx, w, n)
                        val pick = i?.let { it * 2 + if (ChartHit.rightHalf(p.x, gutterPx, w, n, it)) 1 else 0 }
                        selected = if (pick == null || selected == pick) null else pick
                    }
                },
        ) {
            val plot = Rect(0f, 18.dp.toPx(), size.width, size.height - 20.dp.toPx())
            grid(scale, plot, colors, measurer, labelStyle)
            fun y(v: Long) = plot.bottom - plot.height * scale.fraction(v)
            val zero = y(0)
            val left = gutterPx
            val slot = (plot.width - left) / n
            val bar = (slot * 0.3f).coerceAtMost(22.dp.toPx())
            val pair = 3.dp.toPx()
            val r = CornerRadius(minOf(bar / 3f, 5.dp.toPx()))
            val netPoints = ArrayList<Offset>()
            flows.forEachIndexed { i, f ->
                val cx = plot.left + left + slot * (i + 0.5f)
                val dim = selected != null && selected!! / 2 != i
                val a = if (dim) 0.35f else 1f
                // Money in, left of centre.
                val inH = (zero - y(f.moneyIn.amount.minor.coerceAtLeast(0))) * enter
                drawRoundRect(colors.moneyIn.copy(alpha = a), Offset(cx - pair / 2 - bar, zero - inH), Size(bar, inH), r)
                // Out, right of centre: spending, then fees stacked on top.
                val spentH = (zero - y(f.spent.amount.minor.coerceAtLeast(0))) * enter
                val feeH = (y(f.spent.amount.minor.coerceAtLeast(0)) - y(f.out.minor.coerceAtLeast(0))) * enter
                drawRoundRect(colors.series.copy(alpha = a), Offset(cx + pair / 2, zero - spentH), Size(bar, spentH), r)
                if (feeH > 0.5f) drawRect(colors.fee.copy(alpha = a), Offset(cx + pair / 2, zero - spentH - feeH), Size(bar, feeH))
                netPoints += Offset(cx, y(f.net.minor))
                val month = f.month.month.getDisplayName(DateStyle.SHORT, Locale.UK)
                val layout = measurer.measure(if (f.partial) "$month*" else month, labelStyle)
                drawText(layout, topLeft = Offset(cx - layout.size.width / 2f, plot.bottom + 4.dp.toPx()))
                if (i == flows.size - 1 && enter >= 0.99f && n <= 6) {
                    // Direct labels on the latest month, in place of a legend.
                    val small = labelStyle.copy(color = colors.label)
                    val li = measurer.measure(inWord, small.copy(color = colors.moneyIn))
                    drawText(li, topLeft = Offset((cx - pair / 2 - bar / 2 - li.size.width / 2f).coerceAtLeast(0f), (zero - inH - li.size.height - 1.dp.toPx()).coerceAtLeast(0f)))
                    val lo = measurer.measure(outWord, small)
                    drawText(lo, topLeft = Offset((cx + pair / 2 + bar / 2 - lo.size.width / 2f).coerceAtMost(size.width - lo.size.width), (zero - spentH - feeH - lo.size.height - 1.dp.toPx()).coerceAtLeast(0f)))
                }
            }
            // What was left: a line with a dot per month; a part month is joined with dots, not a line.
            if (netPoints.size > 1) {
                for (i in 1 until netPoints.size) {
                    val partial = flows[i - 1].partial || flows[i].partial
                    drawLine(
                        colors.label, netPoints[i - 1], netPoints[i], 1.5.dp.toPx(), cap = StrokeCap.Round,
                        pathEffect = if (partial) PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 4.dp.toPx())) else null,
                    )
                }
            }
            netPoints.forEach { p ->
                drawCircle(colors.card, 4.5.dp.toPx(), p)
                drawCircle(colors.label, 3.dp.toPx(), p)
            }
            netPoints.lastOrNull()?.let { p ->
                if (enter >= 0.99f) {
                    val layout = measurer.measure(leftWord, labelStyle)
                    // Level with the dot, outside the month's bars on the left, on a card-coloured chip
                    // so it reads even where it meets the month before's bar or the line.
                    val slot = (plot.width - gutterPx) / n
                    val bar = (slot * 0.3f).coerceAtMost(22.dp.toPx())
                    val pad = 2.dp.toPx()
                    val x = (p.x - 1.5.dp.toPx() - bar - 4.dp.toPx() - layout.size.width).coerceAtLeast(gutterPx)
                    val top = (p.y - layout.size.height / 2f).coerceIn(0f, size.height - layout.size.height)
                    drawRoundRect(colors.card, Offset(x - pad, top), Size(layout.size.width + 2 * pad, layout.size.height.toFloat()), CornerRadius(4.dp.toPx()))
                    drawText(layout, topLeft = Offset(x, top))
                }
            }
        }
        selected?.let { pick ->
            val i = pick / 2
            val f = flows.getOrNull(i) ?: return@let
            val month = codes.godwill.themis.ui.format.TimeFormat.month(f.month)
            val item = if (pick % 2 == 0) {
                f.moneyIn.copy(label = stringResource(R.string.charts_flow_tooltip_in, month))
            } else {
                (f.outAll ?: ChartItemUi("", f.out, null)).copy(label = stringResource(R.string.charts_flow_tooltip_out, month))
            }
            ChartTooltip(
                item,
                (i + 0.5f) / n, onOpenFigure,
                detail = if (f.refunds.amount.minor != 0L) {
                    stringResource(R.string.charts_flow_tooltip_left_refunds, MoneyFormat.format(f.net), MoneyFormat.format(f.refunds.amount))
                } else {
                    stringResource(R.string.charts_flow_tooltip_left, MoneyFormat.format(f.net))
                },
            )
        }
    }
}
