package codes.godwill.themis.digest.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.MotionToken
import codes.godwill.themis.ui.theme.Skin
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons
import codes.godwill.themis.ui.theme.themisSpec
import kotlinx.coroutines.delay

/*
 * The digest's own small kit: the skin-aware surfaces, the kicker label, the notice, the settings
 * group and a few glyphs the shared set does not have yet. Private to the digest screens; each is
 * a candidate for ui/components once the shared design system takes it in (listed in the build log).
 */

/** Glyphs for the digest, drawn like ThemisIcons: 24 dp, 2 dp rounded strokes. */
internal object DigestIcons {
    /** A key: AI keys. */
    val Key: ImageVector by lazy {
        icon("Key") { circle(8f, 15f, 4f); line(10.8f, 12.2f, 19.5f, 3.5f); line(16f, 7f, 18.5f, 9.5f); line(18.5f, 4.5f, 20.5f, 6.5f) }
    }

    /** The sun on the horizon: morning summaries. */
    val Sunrise: ImageVector by lazy {
        icon("Sunrise") {
            line(3f, 18f, 21f, 18f); line(7f, 21f, 17f, 21f)
            moveTo(7.5f, 18f); curveTo(7.5f, 15.5f, 9.5f, 13.5f, 12f, 13.5f); curveTo(14.5f, 13.5f, 16.5f, 15.5f, 16.5f, 18f)
            line(12f, 6f, 12f, 9f); line(4.6f, 10.6f, 6.4f, 12.4f); line(19.4f, 10.6f, 17.6f, 12.4f)
        }
    }

    /** A four-point spark: an on-demand digest. */
    val Spark: ImageVector by lazy {
        icon("Spark") {
            moveTo(12f, 3f); curveTo(12.6f, 8.2f, 15.8f, 11.4f, 21f, 12f); curveTo(15.8f, 12.6f, 12.6f, 15.8f, 12f, 21f)
            curveTo(11.4f, 15.8f, 8.2f, 12.6f, 3f, 12f); curveTo(8.2f, 11.4f, 11.4f, 8.2f, 12f, 3f); close()
        }
    }

    /** A shield with a tick: figures that come from the app, privacy. */
    val Shield: ImageVector by lazy {
        icon("Shield") {
            moveTo(12f, 3f); lineTo(19.5f, 6f); lineTo(19.5f, 11.5f); curveTo(19.5f, 16f, 16.3f, 19.6f, 12f, 21f)
            curveTo(7.7f, 19.6f, 4.5f, 16f, 4.5f, 11.5f); lineTo(4.5f, 6f); close()
            poly(8.5f to 12f, 11f to 14.5f, 15.5f to 9.5f)
        }
    }

    /** A paper plane: sending. */
    val Send: ImageVector by lazy {
        icon("Send") { poly(3.5f to 11f, 20.5f to 3.5f, 13f to 20.5f, 10.5f to 13.5f); close(); line(10.5f, 13.5f, 20.5f, 3.5f) }
    }

    /** An eye: what Claude sees. */
    val Eye: ImageVector by lazy {
        icon("Eye") {
            moveTo(2.5f, 12f); curveTo(5f, 7.5f, 8.3f, 5.5f, 12f, 5.5f); curveTo(15.7f, 5.5f, 19f, 7.5f, 21.5f, 12f)
            curveTo(19f, 16.5f, 15.7f, 18.5f, 12f, 18.5f); curveTo(8.3f, 18.5f, 5f, 16.5f, 2.5f, 12f); close()
            circle(12f, 12f, 3f)
        }
    }

    /** A pencil: rename. */
    val Pencil: ImageVector by lazy {
        icon("Pencil") { poly(4f to 20f, 4.5f to 16f, 16f to 4.5f, 19.5f to 8f, 8f to 19.5f); close(); line(13.5f, 7f, 17f, 10.5f) }
    }

    /** A bin: remove. */
    val Bin: ImageVector by lazy {
        icon("Bin") {
            line(4f, 7f, 20f, 7f); poly(9f to 7f, 9.5f to 4f, 14.5f to 4f, 15f to 7f)
            poly(6f to 7f, 7f to 20f, 17f to 20f, 18f to 7f); line(10f, 11f, 10f, 16f); line(14f, 11f, 14f, 16f)
        }
    }

    /** A pulse line: test a key. */
    val Pulse: ImageVector by lazy { icon("Pulse") { poly(3f to 12f, 7f to 12f, 9.5f to 6f, 14f to 18f, 16.5f to 12f, 21f to 12f) } }

    /** A plus: add. */
    val Plus: ImageVector by lazy { icon("Plus") { line(12f, 5f, 12f, 19f); line(5f, 12f, 19f, 12f) } }

    private fun icon(name: String, draw: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name = "Digest.$name", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = draw,
            ).build()

    private fun PathBuilder.line(x1: Float, y1: Float, x2: Float, y2: Float) {
        moveTo(x1, y1); lineTo(x2, y2)
    }

    private fun PathBuilder.poly(vararg points: Pair<Float, Float>) {
        points.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x, y) else lineTo(x, y) }
    }

    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy)
        arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = cx + r, y1 = cy)
        arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = cx - r, y1 = cy)
        close()
    }
}

/**
 * How each skin dresses an ordinary card, so the skins differ across the whole page and not only
 * in the hero: Ink is white paper with a hairline rule, Noir is smoked glass with a lit top edge,
 * Bold is a plump tonal pebble with no outline.
 */
internal data class CardDress(val color: Color, val border: BorderStroke?, val shape: Shape, val sheen: Boolean)

@Composable
internal fun cardDress(): CardDress {
    val t = Themis.tokens
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(t.shapes.card)
    return when (t.skin) {
        Skin.INK -> CardDress(if (t.dark) c.surfaceContainer else c.surfaceContainerLowest, BorderStroke(1.dp, c.outlineVariant), shape, sheen = false)
        Skin.NOIR -> CardDress(c.surfaceContainer, BorderStroke(1.dp, if (t.dark) Color.White.copy(alpha = 0.09f) else c.outlineVariant), shape, sheen = t.dark)
        Skin.BOLD -> CardDress(c.surfaceContainerHigh, null, shape, sheen = false)
    }
}

/** A card in the skin's dress. */
@Composable
internal fun SkinCard(modifier: Modifier = Modifier, padding: Dp = Spacing.x2, content: @Composable ColumnScope.() -> Unit) {
    val d = cardDress()
    Surface(shape = d.shape, color = d.color, border = d.border, modifier = modifier.fillMaxWidth()) {
        Box {
            if (d.sheen) {
                Canvas(Modifier.matchParentSize()) {
                    drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.05f), Color.Transparent), endY = size.height * 0.4f))
                }
            }
            Column(Modifier.padding(padding), content = content)
        }
    }
}

/**
 * The masthead surface: the skin's hero colours (paper on Ink, glass on Noir, the brand red on
 * Bold) with the soft glow in the top corner, as on the month's hero card.
 */
@Composable
internal fun Masthead(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val t = Themis.tokens
    val hero = t.hero
    val shape = RoundedCornerShape(t.shapes.hero)
    val border = when (t.skin) {
        Skin.INK -> MaterialTheme.colorScheme.outlineVariant
        Skin.NOIR -> Color.White.copy(alpha = 0.10f)
        Skin.BOLD -> Color.Transparent
    }
    Box(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.linearGradient(listOf(hero.container, hero.containerEnd), start = Offset.Zero, end = Offset.Infinite))
            .border(1.dp, border, shape),
    ) {
        Canvas(Modifier.matchParentSize()) {
            val alpha = when (t.skin) { Skin.INK -> if (t.dark) 0.22f else 0.08f; Skin.NOIR -> 0.40f; Skin.BOLD -> 0.50f }
            val centre = Offset(size.width * 0.95f, 0f)
            drawCircle(Brush.radialGradient(listOf(hero.glow.copy(alpha = alpha), Color.Transparent), center = centre, radius = size.maxDimension * 0.8f), radius = size.maxDimension, center = centre)
            if (t.skin == Skin.NOIR) drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.07f), Color.Transparent), endY = size.height * 0.35f))
        }
        Column(Modifier.padding(horizontal = Spacing.x3, vertical = Spacing.x3), content = content)
    }
}

/** A small spaced-out label above a title, magazine style, with an optional glyph. */
@Composable
internal fun Kicker(text: String, color: Color, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(Spacing.x1))
        }
        Text(
            text.uppercase(java.util.Locale.UK),
            style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.14.em, fontWeight = FontWeight.SemiBold),
            color = color,
        )
    }
}

/** A section title for the digest's pages: a heading, close to what it introduces. */
@Composable
internal fun DigestSectionTitle(text: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().heightIn(min = Spacing.touchTarget).padding(top = Spacing.x1), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f).semantics { heading() })
        trailing?.invoke()
    }
}

/** A glyph in a soft tinted disc, leading a row or a notice. */
@Composable
internal fun GlyphDisc(icon: ImageVector, container: Color, tint: Color, size: Dp = 40.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(container), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(size * 0.5f))
    }
}

/** A tappable settings row inside a [SkinCard] group: glyph, title, one line of state, chevron. */
@Composable
internal fun GroupRow(icon: ImageVector, title: String, body: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = Spacing.x2, vertical = Spacing.x1_5),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphDisc(icon, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
        Spacer(Modifier.width(Spacing.x2))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(Spacing.x1))
        Icon(ThemisIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A hairline between rows of a group, inset to the text. */
@Composable
internal fun GroupDivider(inset: Dp = 72.dp) {
    HorizontalDivider(Modifier.padding(start = inset), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
}

/** How a notice reads: a plain note, or something that went wrong (amber, with the triangle). */
internal enum class NoticeTone { NOTE, WARNING }

/**
 * A notice: what happened and what to do. A warning wears the amber with its triangle, never the
 * brand red and never colour alone. The [action] is the primary button, [secondary] a text button
 * to its left.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Notice(
    title: String,
    body: String,
    tone: NoticeTone,
    action: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    secondary: String? = null,
    onSecondary: () -> Unit = {},
    icon: ImageVector? = null,
) {
    val warning = tone == NoticeTone.WARNING
    val swatch = Themis.semantic.warning
    val container = if (warning) swatch.container else MaterialTheme.colorScheme.secondaryContainer
    val content = if (warning) swatch.onContainer else MaterialTheme.colorScheme.onSecondaryContainer
    Surface(
        shape = RoundedCornerShape(Themis.tokens.shapes.card),
        color = container,
        contentColor = content,
        modifier = modifier.fillMaxWidth().semantics(mergeDescendants = false) { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(Modifier.padding(Spacing.x2)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(icon ?: if (warning) ThemisIcons.Warning else DigestIcons.Spark, contentDescription = null, modifier = Modifier.padding(top = 2.dp).size(20.dp))
                Spacer(Modifier.width(Spacing.x1_5))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(Spacing.half))
                    Text(body, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Spacer(Modifier.height(Spacing.x1_5))
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.x1, Alignment.End), verticalArrangement = Arrangement.spacedBy(Spacing.x1)) {
                if (secondary != null) {
                    TextButton(onClick = onSecondary, modifier = Modifier.heightIn(min = Spacing.touchTarget)) { Text(secondary, color = content) }
                }
                if (warning) {
                    // In the amber's own ink, so the brand red never stands in for a warning.
                    Button(
                        onClick = onAction,
                        colors = ButtonDefaults.buttonColors(containerColor = content, contentColor = container),
                        modifier = Modifier.heightIn(min = Spacing.touchTarget),
                    ) { Text(action) }
                } else {
                    FilledTonalButton(onClick = onAction, modifier = Modifier.heightIn(min = Spacing.touchTarget)) { Text(action) }
                }
            }
        }
    }
}

/**
 * Lets [content] rise into place once, [index] steps after its siblings: a short fade and a lift
 * on Material's slow spatial spring, when [play] is true (the caller decides it once, so a fold or
 * a recomposition does not replay it); still when the system asks for reduced motion.
 */
@Composable
internal fun Modifier.riseIn(index: Int, play: Boolean, stepMs: Long = 70L): Modifier {
    val reduced = LocalReducedMotion.current
    val animate = play && !reduced
    val progress = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(animate) {
        if (animate) {
            delay(index * stepMs)
            progress.animateTo(1f, themisSpec(MotionToken.SLOW_SPATIAL, reduced = false))
        } else {
            progress.snapTo(1f)
        }
    }
    return graphicsLayer {
        val p = progress.value
        alpha = p.coerceIn(0f, 1f)
        translationY = (1f - p) * 24.dp.toPx()
    }
}
