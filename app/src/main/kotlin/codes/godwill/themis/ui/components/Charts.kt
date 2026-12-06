package codes.godwill.themis.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.CategoryStyle
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.MotionToken
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.themisSpec
import java.math.BigInteger

/**
 * One category's spending for a chart: its name as the owner reads it, the engine's total for
 * it, and its look. [id] is a category or group ID when there is one ("food", "food.groceries"),
 * used for the colour and glyph; [onClick] opens the entries behind the amount.
 */
@Immutable
data class CategorySpend(
    val name: String,
    val amount: UiMoney,
    val id: String? = null,
    val onClick: (() -> Unit)? = null,
) {
    val style: CategoryStyle get() = if (id != null) CategoryStyle.of(id) else CategoryStyle.ofName(name)

    override fun toString(): String = "CategorySpend(hidden)"
}

/** The arithmetic behind the charts, in integers. Pure, so it is tested. */
object ChartMath {
    /** Each amount's share of their sum in basis points (1/100 of a percent), summing to exactly 10,000. */
    fun shares(amounts: List<UiMoney>): List<Int> {
        val total = amounts.fold(BigInteger.ZERO) { acc, m -> acc + BigInteger.valueOf(m.minor.coerceAtLeast(0)) }
        if (total.signum() == 0) return amounts.map { 0 }
        val raw = amounts.map { BigInteger.valueOf(it.minor.coerceAtLeast(0)).multiply(BigInteger.valueOf(10_000)) }
        val floors = raw.map { it.divide(total).toInt() }
        // Largest remainder: hand the leftover basis points to the biggest remainders, so the slices fill the ring exactly.
        var left = 10_000 - floors.sum()
        val order = raw.indices.sortedByDescending { raw[it].mod(total) }
        val out = floors.toMutableList()
        for (i in order) { if (left == 0) break; if (amounts[i].minor > 0) { out[i]++; left-- } }
        return out
    }

    /** Each amount as a fraction of the largest, in basis points, for bars drawn to scale. */
    fun toLargest(amounts: List<UiMoney>): List<Int> {
        val max = amounts.maxOfOrNull { it.minor } ?: return emptyList()
        if (max <= 0) return amounts.map { 0 }
        return amounts.map { BigInteger.valueOf(it.minor.coerceAtLeast(0)).multiply(BigInteger.valueOf(10_000)).divide(BigInteger.valueOf(max)).toInt() }
    }

    /** Basis points as a whole percentage, rounded half up. */
    fun percent(bp: Int): Int = (bp + 50) / 100
}

/**
 * Where the money went, as a ring drawn to scale: one arc per category in its colour, with a
 * small gap between arcs, and the total in the middle. The arcs sweep in on a spring the first
 * time (still when motion is reduced). One TalkBack stop that reads every slice in words.
 */
@Composable
fun SpendingRing(
    slices: List<CategorySpend>,
    total: UiMoney,
    modifier: Modifier = Modifier,
    diameter: Dp = 200.dp,
    thickness: Dp = 18.dp,
) {
    val reduced = LocalReducedMotion.current
    val sweep = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(slices, reduced) { sweep.animateTo(1f, themisSpec(MotionToken.SLOW_EFFECTS, reduced)) }
    val shares = ChartMath.shares(slices.map { it.amount })
    val colours = slices.map { it.style.color }
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val spokenSlices = slices.mapIndexed { i, s ->
        stringResource(R.string.chart_slice_spoken, s.name, SpokenMoney.amount(s.amount), ChartMath.percent(shares[i]))
    }.joinToString("; ")
    val spoken = stringResource(R.string.chart_ring_spoken, spokenSlices)
    Box(modifier.size(diameter).semantics { contentDescription = spoken }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(diameter)) {
            val stroke = thickness.toPx()
            val inset = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            // The track shows only when there is nothing to draw, so the gaps between arcs stay clean.
            if (shares.all { it == 0 }) drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
            val gap = if (shares.count { it > 0 } > 1) 2.2f else 0f
            // Every arc grows from the top together, so the ring is to scale at every frame.
            val progress = sweep.value.coerceIn(0f, 1f)
            var before = 0f
            shares.forEachIndexed { i, bp ->
                val full = bp / 10_000f * 360f
                val visible = (full - gap) * progress
                if (visible > 0f) {
                    drawArc(colours[i], -90f + (before + gap / 2) * progress, visible, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Butt))
                }
                before += full
            }
        }
        Column(Modifier.clearAndSetSemantics {}, horizontalAlignment = Alignment.CenterHorizontally) {
            // Sized to the ring, in dp, so it keeps clear of the arcs at every diameter and text
            // size (the same total is shown large in the hero, and TalkBack reads the ring whole).
            val fit = AmountStyles.Figure.copy(fontSize = with(LocalDensity.current) { (diameter * 0.105f).coerceIn(14.dp, 24.dp).toSp() })
            Text(
                MoneyFormat.format(total),
                style = fit,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            Text(stringResource(R.string.chart_spent_centre), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * The same categories as a ranked list: glyph tile, name, amount, share, and a bar drawn to scale
 * against the largest. Each row is one 56 dp TalkBack stop and, with an [CategorySpend.onClick],
 * a button that opens its entries. Wraps at large text.
 */
@Composable
fun CategoryBreakdown(slices: List<CategorySpend>, modifier: Modifier = Modifier) {
    val shares = ChartMath.shares(slices.map { it.amount })
    val scale = ChartMath.toLargest(slices.map { it.amount })
    val reduced = LocalReducedMotion.current
    val grow = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(slices, reduced) { grow.animateTo(1f, themisSpec(MotionToken.SLOW_EFFECTS, reduced)) }
    val stacked = LocalDensity.current.fontScale >= 1.5f
    Column(modifier) {
        slices.forEachIndexed { i, s ->
            val style = s.style
            val colour = style.color
            val pct = ChartMath.percent(shares[i])
            val spoken = stringResource(R.string.chart_slice_spoken, s.name, SpokenMoney.amount(s.amount), pct)
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .then(if (s.onClick != null) Modifier.clickable(onClickLabel = stringResource(R.string.summary_open_figure), onClick = s.onClick) else Modifier)
                    .semantics(mergeDescendants = true) { contentDescription = spoken }
                    .padding(vertical = Spacing.x1),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CategoryGlyph(style, size = 40.dp)
                Spacer(Modifier.width(Spacing.x1_5))
                Column(Modifier.weight(1f).clearAndSetSemantics {}) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(s.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = if (stacked) 3 else 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (!stacked) {
                            Text("$pct%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(Spacing.x1_5))
                            Text(MoneyFormat.format(s.amount), style = AmountStyles.Small, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.End)
                        }
                    }
                    if (stacked) {
                        Text("${MoneyFormat.format(s.amount)} · $pct%", style = AmountStyles.Small, color = MaterialTheme.colorScheme.onSurface)
                    }
                    Spacer(Modifier.height(6.dp))
                    val track = Themis.look.chartTrack
                    Canvas(Modifier.fillMaxWidth().height(6.dp)) {
                        val r = CornerRadius(size.height / 2)
                        drawRoundRect(track, cornerRadius = r)
                        val w = size.width * (scale[i] / 10_000f) * grow.value.coerceIn(0f, 1f)
                        if (w > 0f) drawRoundRect(colour, size = Size(w.coerceAtLeast(size.height), size.height), cornerRadius = r)
                    }
                }
            }
        }
    }
}

/**
 * The ring with its categories: on a wide pane the full [CategoryBreakdown] beside it; on the
 * outer screen a compact legend beside it (glyph, name, share), which fits 360 dp and wraps at
 * large text, with the breakdown left to the detail.
 */
@Composable
fun SpendingOverview(slices: List<CategorySpend>, total: UiMoney, modifier: Modifier = Modifier, wide: Boolean = false) {
    val stacked = LocalDensity.current.fontScale >= 1.5f
    when {
        wide -> Row(modifier, horizontalArrangement = Arrangement.spacedBy(Spacing.x3), verticalAlignment = Alignment.CenterVertically) {
            SpendingRing(slices, total, diameter = 200.dp)
            CategoryBreakdown(slices, Modifier.weight(1f))
        }
        stacked -> Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
            SpendingRing(slices, total, diameter = 200.dp)
            Spacer(Modifier.height(Spacing.x2))
            CategoryLegend(slices, Modifier.fillMaxWidth())
        }
        else -> Row(modifier, horizontalArrangement = Arrangement.spacedBy(Spacing.x3), verticalAlignment = Alignment.CenterVertically) {
            SpendingRing(slices, total, diameter = 164.dp, thickness = 16.dp)
            CategoryLegend(slices, Modifier.weight(1f))
        }
    }
}

/** A compact key to the ring: each category's glyph, name and share. Hidden from TalkBack (the ring reads it all). */
@Composable
fun CategoryLegend(slices: List<CategorySpend>, modifier: Modifier = Modifier) {
    val shares = ChartMath.shares(slices.map { it.amount })
    Column(modifier.clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(Spacing.x1)) {
        slices.forEachIndexed { i, s ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                CategoryGlyph(s.style, size = 32.dp)
                Spacer(Modifier.width(Spacing.x1_5))
                Column(Modifier.weight(1f)) {
                    Text(s.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${ChartMath.percent(shares[i])}% · ${MoneyFormat.format(s.amount)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
