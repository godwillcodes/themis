package codes.godwill.themis.ui.components.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.model.CalendarUi
import codes.godwill.themis.ui.model.HeatScale
import codes.godwill.themis.ui.theme.NUMERIC_FEATURES
import codes.godwill.themis.ui.theme.Spacing
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale

/** The shade of each level, as the series colour's strength over the track. Level 0 is the bare track. */
internal val HEAT_ALPHA = floatArrayOf(0f, 0.22f, 0.45f, 0.7f, 1f)

/**
 * The month as a calendar, Monday first, each day shaded by how much went out (see [HeatScale]:
 * shades follow the days' ranks, so one huge day does not wash the rest out). Days still to come
 * are outlined only; today has a ring in the emphasis colour. A tap shows the day's exact amount,
 * and its tooltip opens the entries. A key under it reads "less" to "more".
 */
@Composable
fun CalendarHeatmap(
    calendar: CalendarUi,
    /** Today's day of the month when this month is running now; null for a past month. */
    today: Int?,
    onOpenFigure: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ChartColors.current()
    val measurer = rememberTextMeasurer()
    val enter = rememberEnter(calendar.month)
    val numberStyle = chartText(MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = NUMERIC_FEATURES))
    val headStyle = chartText(MaterialTheme.typography.labelSmall.copy(color = colors.label))
    var selected by rememberSaveable(calendar.month) { mutableStateOf<Int?>(null) }
    val lead = calendar.lead
    val days = calendar.cells.size
    val rows = (lead + days + 6) / 7
    val gap = 4.dp
    val headH = 20.dp
    val density = LocalDensity.current
    val cellMax = 44.dp
    val dark = colors.card.luminance() < 0.5f
    val heads = DayOfWeek.entries.map { it.getDisplayName(TextStyle.NARROW, Locale.UK) }
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth()) {
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
                val cell = ((maxWidth - gap * 6) / 7).coerceAtMost(cellMax)
                val gridW = cell * 7 + gap * 6
                val height = headH + cell * rows + gap * (rows - 1)
                Canvas(
                    Modifier
                        .width(gridW)
                        .height(height)
                        .align(Alignment.Center)
                        .pointerInput(calendar) {
                            detectTapGestures { p ->
                                val c = with(density) { cell.toPx() }
                                val g = with(density) { gap.toPx() }
                                val i = ChartHit.day(p.x, p.y, c, g, with(density) { headH.toPx() }, lead, calendar.known)
                                selected = if (i == null || selected == i) null else i
                            }
                        },
                ) {
                    val c = cell.toPx()
                    val g = gap.toPx()
                    val top = headH.toPx()
                    heads.forEachIndexed { i, h ->
                        val layout = measurer.measure(h, headStyle)
                        drawText(layout, topLeft = Offset(i * (c + g) + (c - layout.size.width) / 2f, 0f))
                    }
                    val r = CornerRadius(minOf(c * 0.28f, 8.dp.toPx()))
                    for (i in 0 until days) {
                        val slot = i + lead
                        val x = (slot % 7) * (c + g)
                        val y = top + (slot / 7) * (c + g)
                        val future = i >= calendar.known
                        val level = calendar.levels[i]
                        if (future) {
                            // Still to come: a faint ghost of a day, so the month's shape shows without shouting.
                            drawRoundRect(colors.track.copy(alpha = 0.45f), Offset(x, y), Size(c, c), r)
                        } else {
                            drawRoundRect(colors.track, Offset(x, y), Size(c, c), r)
                            if (level > 0) drawRoundRect(colors.series.copy(alpha = HEAT_ALPHA[level] * enter), Offset(x, y), Size(c, c), r)
                        }
                        if (selected == i || (selected == null && today == i + 1)) {
                            drawRoundRect(colors.emphasis, Offset(x - 1.5.dp.toPx(), y - 1.5.dp.toPx()), Size(c + 3.dp.toPx(), c + 3.dp.toPx()), CornerRadius(r.x + 1.5.dp.toPx()), style = Stroke(2.dp.toPx()))
                        }
                        // The day's number: dark on light shades, light on dark ones, so it always reads.
                        val ground = if (future || level == 0) colors.track else blend(colors.track, colors.series, HEAT_ALPHA[level])
                        val layout = measurer.measure("${i + 1}", numberStyle.copy(color = dayNumberColor(ground, future, colors.label)))
                        drawText(layout, topLeft = Offset(x + (c - layout.size.width) / 2f, y + (c - layout.size.height) / 2f))
                    }
                }
            }
            selected?.let { i ->
                val item = calendar.cells.getOrNull(i) ?: return@let
                val col = (i + lead) % 7
                ChartTooltip(item, (col + 0.5f) / 7f, onOpenFigure)
            }
        }
        Spacer(Modifier.height(Spacing.x1))
        // The key: less to more, in the same shades.
        Row(
            Modifier.fillMaxWidth().padding(top = 2.dp).clearAndSetSemantics {},
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.charts_heat_less), style = MaterialTheme.typography.labelSmall, color = colors.label)
            Spacer(Modifier.width(6.dp))
            for (level in 0..HeatScale.LEVELS) {
                Swatch(if (level == 0) colors.track else blend(colors.track, colors.series, HEAT_ALPHA[level]))
                Spacer(Modifier.width(3.dp))
            }
            Spacer(Modifier.width(3.dp))
            Text(stringResource(R.string.charts_heat_more), style = MaterialTheme.typography.labelSmall, color = colors.label)
        }
    }
}

/** [a] with [b] laid over it at [alpha], as an opaque colour. */
/**
 * The day number's colour on a cell of [ground]: near-black or near-white, whichever reads better
 * (measured by WCAG contrast, not guessed from lightness, so mid shades in every skin pass).
 */
internal fun dayInk(ground: Color): Color {
    fun argb(c: Color) = c.toArgb().toLong() and 0xFFFFFFFFL
    val dark = Color(0xFF000000)
    val light = Color(0xFFFFFFFF)
    return if (codes.godwill.themis.ui.theme.Contrast.ratio(argb(dark), argb(ground)) >= codes.godwill.themis.ui.theme.Contrast.ratio(argb(light), argb(ground))) dark else light
}

/** The day number exactly as drawn on a cell of [ground]: a day still to come is quiet, a known one in full ink. */
internal fun dayNumberColor(ground: Color, future: Boolean, label: Color): Color = if (future) label else dayInk(ground)

internal fun blend(a: Color, b: Color, alpha: Float): Color = Color(
    red = a.red + (b.red - a.red) * alpha,
    green = a.green + (b.green - a.green) * alpha,
    blue = a.blue + (b.blue - a.blue) * alpha,
    alpha = 1f,
)
