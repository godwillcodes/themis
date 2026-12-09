package codes.godwill.themis.ui.components.charts

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.components.ThemisCard
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.model.ChartItemUi
import codes.godwill.themis.ui.theme.HeaderTreatment
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.MotionToken
import codes.godwill.themis.ui.theme.NUMERIC_FEATURES
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons
import codes.godwill.themis.ui.theme.themisSpec

/**
 * The colours every chart draws with, from the skin's own checked colours (ContrastTest covers
 * each against the card): one series colour, one emphasis colour for the bar or point that
 * matters, a quiet dashed comparison, light gridlines, and money in and fees in their semantic
 * colours. Series are told apart by lightness, dash and position as well as hue, so no chart
 * depends on telling red from green.
 */
@Immutable
data class ChartColors(
    val series: Color,
    val emphasis: Color,
    val comparison: Color,
    val track: Color,
    val grid: Color,
    val axis: Color,
    val label: Color,
    val moneyIn: Color,
    val fee: Color,
    val card: Color,
) {
    companion object {
        @Composable
        fun current(): ChartColors {
            val look = Themis.look
            val c = MaterialTheme.colorScheme
            return ChartColors(
                series = look.chartAccent,
                emphasis = look.chartHighlight,
                comparison = c.outline,
                track = look.chartTrack,
                grid = c.outlineVariant.copy(alpha = 0.6f),
                axis = c.outlineVariant,
                label = c.onSurfaceVariant,
                moneyIn = Themis.semantic.moneyIn.fg,
                fee = Themis.semantic.fee.fg,
                card = look.card,
            )
        }
    }
}

/** Grows from 0 to 1 once, on a spring; already 1 when motion is reduced. Keyed so new data grows again. */
@Composable
fun rememberEnter(key: Any?): Float {
    val reduced = LocalReducedMotion.current
    val progress = remember(key) { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(key, reduced) { progress.animateTo(1f, themisSpec(MotionToken.SLOW_EFFECTS, reduced)) }
    return progress.value.coerceIn(0f, 1f)
}

/** One row of a chart's table: what it is, its figures as shown, how TalkBack reads it, and what it opens. */
@Immutable
data class TableRowUi(val label: String, val values: List<String>, val spoken: String, val figureId: String? = null, val count: Int = 0) {
    override fun toString(): String = "TableRowUi(hidden)"
}

/** A table for a chart: column names (the first is the label column) and rows. */
@Immutable
data class ChartTableUi(val columns: List<String>, val rows: List<TableRowUi>) {
    override fun toString(): String = "ChartTableUi(${rows.size})"
}

/**
 * The frame every chart sits in: a card with its question as the title, the figure it adds up to
 * stated under it, the chart (one TalkBack stop that reads [summary]), then anything below it
 * ([footer]: notes, observations) and a "See as a table" switch when there is a [table]. The
 * table lists every figure exactly, each row opening its entries.
 */
@Composable
fun ChartCard(
    title: String,
    summary: String,
    onOpenFigure: (String) -> Unit,
    modifier: Modifier = Modifier,
    stated: String? = null,
    table: ChartTableUi? = null,
    tableKey: String = title,
    footer: @Composable ColumnScope.() -> Unit = {},
    chart: @Composable () -> Unit,
) {
    var asTable by rememberSaveable(tableKey) { mutableStateOf(false) }
    ThemisCard(modifier.fillMaxWidth(), contentPadding = PaddingValues(top = Spacing.x2, bottom = Spacing.x1)) {
        ChartTitle(title, stated)
        Spacer(Modifier.height(Spacing.x1_5))
        if (asTable && table != null) {
            ChartTable(table, onOpenFigure)
        } else {
            Box(Modifier.fillMaxWidth().padding(horizontal = Spacing.x2).semantics(mergeDescendants = false) { contentDescription = summary }) { chart() }
        }
        footer()
        if (table != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.x1), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { asTable = !asTable }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                    Text(stringResource(if (asTable) R.string.charts_see_chart else R.string.charts_see_table))
                }
            }
        } else {
            Spacer(Modifier.height(Spacing.x1))
        }
    }
}

/** A chart's question as its title, and the total it adds up to. The title is a heading for TalkBack. */
@Composable
fun ChartTitle(title: String, stated: String?, modifier: Modifier = Modifier) {
    val shout = Themis.look.header == HeaderTreatment.SHOUT
    Column(modifier.padding(horizontal = Spacing.x2)) {
        Text(
            title,
            style = if (shout) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        if (stated != null) {
            Spacer(Modifier.height(2.dp))
            Text(stated, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The chart as a table: a header, then one row per figure, each a 48 dp button when it opens entries. */
@Composable
fun ChartTable(table: ChartTableUi, onOpenFigure: (String) -> Unit, modifier: Modifier = Modifier) {
    val numeric = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = NUMERIC_FEATURES)
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.half).clearAndSetSemantics {}) {
            table.columns.forEachIndexed { i, c ->
                Text(
                    c,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = if (i == 0) TextAlign.Start else TextAlign.End,
                    modifier = Modifier.weight(if (i == 0) 1.4f else 1f),
                )
            }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = Spacing.x2).height(1.dp).background(Themis.look.divider))
        table.rows.forEach { r ->
            val id = r.figureId
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = Spacing.touchTarget)
                    .then(if (id != null) Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.summary_open_figure)) { onOpenFigure(id) } else Modifier)
                    .clearAndSetSemantics { contentDescription = r.spoken }
                    .padding(horizontal = Spacing.x2, vertical = Spacing.half),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    r.label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1.4f),
                )
                r.values.forEach { v ->
                    Text(v, style = numeric, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
                }
                if (id != null) {
                    Icon(ThemisIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                } else {
                    Spacer(Modifier.width(16.dp))
                }
            }
        }
    }
}

/**
 * The tooltip of a selected bar, cell or point: what it is, its exact amount, and (when it has
 * entries) a 48 dp button that opens them. Placed over the chart at [anchor] (0 at the left edge,
 * 1 at the right), kept inside the chart's width.
 */
@Composable
fun ChartTooltip(
    item: ChartItemUi,
    anchor: Float,
    onOpenFigure: (String) -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
) {
    Layout(
        content = { TooltipBody(item, detail, onOpenFigure) },
        modifier = modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val p = measurables.single().measure(constraints.copy(minWidth = 0))
        val width = constraints.maxWidth
        val x = (anchor * width - p.width / 2f).toInt().coerceIn(0, (width - p.width).coerceAtLeast(0))
        layout(width, p.height) { p.place(x, 0) }
    }
}

@Composable
private fun TooltipBody(item: ChartItemUi, detail: String?, onOpenFigure: (String) -> Unit) {
    val id = item.figureId
    val shape = RoundedCornerShape(Themis.tokens.shapes.tile)
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        shadowElevation = 3.dp,
        modifier = Modifier.widthIn(max = 280.dp),
    ) {
        Column(
            Modifier
                .then(if (id != null) Modifier.clickable(role = Role.Button) { onOpenFigure(id) } else Modifier)
                .semantics(mergeDescendants = true) {}
                .padding(horizontal = Spacing.x1_5, vertical = Spacing.x1),
        ) {
            Text(item.label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                MoneyFormat.format(item.amount),
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = NUMERIC_FEATURES),
                modifier = Modifier.semantics { contentDescription = SpokenMoney.amount(item.amount) },
            )
            if (detail != null) Text(detail, style = MaterialTheme.typography.labelMedium)
            if (id != null && item.count > 0) {
                Row(Modifier.heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        pluralStringResource(R.plurals.charts_show_entries, item.count, item.count),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.inversePrimary,
                    )
                    Icon(ThemisIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.inversePrimary, modifier = Modifier.size(14.dp))
                }
            }
        }
    }
}

/** A quiet line under a chart: why something is missing, or what the shading means. */
@Composable
fun ChartNote(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(horizontal = Spacing.x2, vertical = Spacing.half),
    )
}

/** A small swatch and its word, for the rare key a chart needs inline (the calendar's less-to-more). */
@Composable
fun Swatch(color: Color, size: Dp = 10.dp, outline: Color? = null) {
    Box(
        Modifier
            .size(size)
            .background(color, RoundedCornerShape(3.dp))
            .then(if (outline != null) Modifier.border(1.dp, outline, RoundedCornerShape(3.dp)) else Modifier),
    )
}

/** Text drawn inside a chart grows with the font setting no further than this. */
internal const val CHART_TEXT_MAX_SCALE = 1.3f

/**
 * [style] for text drawn on a chart's canvas: it follows the font setting up to
 * [CHART_TEXT_MAX_SCALE] and no further, so axis figures never run into each other. Anyone who
 * needs it bigger has every figure in "See as a table", which grows without limit.
 */
@Composable
internal fun chartText(style: androidx.compose.ui.text.TextStyle): androidx.compose.ui.text.TextStyle {
    val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
    return if (scale <= CHART_TEXT_MAX_SCALE || !style.fontSize.isSp) style else style.copy(fontSize = style.fontSize * (CHART_TEXT_MAX_SCALE / scale))
}
