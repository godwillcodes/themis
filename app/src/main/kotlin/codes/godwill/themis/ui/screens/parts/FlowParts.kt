package codes.godwill.themis.ui.screens.parts

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.MotionToken
import codes.godwill.themis.ui.theme.Skin
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons
import codes.godwill.themis.ui.theme.themisSpec
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/*
 * Building blocks of the flow screens (onboarding, first run, the picker, Review, the lock and
 * Settings). Each takes its look from the skin, so Ink, Noir and Bold differ across the whole
 * screen, not only on the hero card:
 *
 * - Ink: paper cards on paper, a hairline edge, soft square icon tiles.
 * - Noir: glass slabs with a faint top sheen and a lit edge, round glowing icon tiles.
 * - Bold: plump, borderless, filled tiles in the brand colour.
 *
 * Candidates for ui/components once the design system takes them in.
 */

/** The container shape of a flow card for the skin in use. */
@Composable
fun flowCardShape(): Shape = RoundedCornerShape(Themis.tokens.shapes.card)

/** The fill of a flow card for the skin in use. */
@Composable
fun flowCardColor(): Color = when (Themis.tokens.skin) {
    Skin.INK -> if (Themis.tokens.dark) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surfaceContainerLowest
    Skin.NOIR -> MaterialTheme.colorScheme.surfaceContainer
    Skin.BOLD -> MaterialTheme.colorScheme.surfaceContainerHigh
}

/**
 * A card of the flow screens. [onClick] makes the whole card one button that squashes a little
 * on press (a spatial spring; still when motion is reduced).
 */
@Composable
fun FlowCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    color: Color = flowCardColor(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = Themis.tokens
    val shape = flowCardShape()
    val interaction = remember { MutableInteractionSource() }
    val edge = when (tokens.skin) {
        Skin.INK -> BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (tokens.dark) 0.5f else 0.7f))
        Skin.NOIR -> BorderStroke(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = if (tokens.dark) 0.14f else 0.5f), Color.Transparent)))
        Skin.BOLD -> null
    }
    val sheen = tokens.skin == Skin.NOIR
    Column(
        modifier
            .then(if (onClick != null) Modifier.springPress(interaction) else Modifier)
            .clip(shape)
            .background(color)
            .then(
                if (sheen) {
                    Modifier.drawBehind {
                        drawRect(Brush.verticalGradient(0f to Color.White.copy(alpha = if (tokens.dark) 0.05f else 0.35f), 0.5f to Color.Transparent))
                    }
                } else {
                    Modifier
                },
            )
            .then(if (edge != null) Modifier.border(edge, shape) else Modifier)
            .then(if (onClick != null) Modifier.clickable(interactionSource = interaction, indication = androidx.compose.material3.ripple(), role = Role.Button, onClick = onClick) else Modifier),
        content = content,
    )
}

/** Scales the element down a touch while pressed, on a fast spatial spring (overshoots a little on release). */
@Composable
fun Modifier.springPress(interaction: MutableInteractionSource, pressedScale: Float = 0.97f): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val reduced = LocalReducedMotion.current
    val scale by animateFloatAsState(if (pressed && !reduced) pressedScale else 1f, themisSpec(MotionToken.FAST_SPATIAL, reduced), label = "press")
    return graphicsLayer { scaleX = scale; scaleY = scale }
}

/**
 * An icon on a tile, dressed by the skin: a soft square of [tint] (Ink), a glowing circle (Noir),
 * or a solid pebble (Bold). Decorative.
 */
@Composable
fun IconTile(icon: ImageVector, tint: Color, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val tokens = Themis.tokens
    val (fill, glyph, shape) = when (tokens.skin) {
        Skin.INK -> Triple(tint.copy(alpha = if (tokens.dark) 0.20f else 0.12f), tint, RoundedCornerShape(tokens.shapes.tile * 0.8f))
        Skin.NOIR -> Triple(tint.copy(alpha = if (tokens.dark) 0.16f else 0.12f), tint, CircleShape)
        Skin.BOLD -> Triple(tint, if (tokens.dark) MaterialTheme.colorScheme.surface else Color.White, RoundedCornerShape(tokens.shapes.tile))
    }
    Box(
        modifier
            .size(size)
            .then(
                if (tokens.skin == Skin.NOIR) {
                    Modifier.drawBehind { drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = 0.28f), Color.Transparent)), radius = this.size.minDimension * 0.75f) }
                } else {
                    Modifier
                },
            )
            .clip(shape)
            .background(fill)
            .then(if (tokens.skin == Skin.NOIR) Modifier.border(1.dp, tint.copy(alpha = 0.35f), shape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = glyph, modifier = Modifier.size(size * 0.5f))
    }
}

/** What sits at the end of a settings row. */
sealed interface RowEnd {
    data object Chevron : RowEnd
    data object Nothing : RowEnd
    data class Toggle(val checked: Boolean) : RowEnd
    data class Value(val text: String) : RowEnd
}

/**
 * One row of a settings card: an [IconTile], a title, an optional line under it, and [end]. A
 * [RowEnd.Toggle] makes the whole row one switch for TalkBack; otherwise [onClick] makes it a
 * button. At least 64 dp tall; wraps at the largest font.
 */
@Composable
fun SettingsRow(
    icon: ImageVector?,
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    bodyColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    tint: Color = MaterialTheme.colorScheme.primary,
    end: RowEnd = RowEnd.Nothing,
    selected: Boolean = false,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    onToggle: ((Boolean) -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val action = when {
        end is RowEnd.Toggle && onToggle != null -> Modifier.toggleable(
            value = end.checked, enabled = enabled, role = Role.Switch, interactionSource = interaction,
            indication = androidx.compose.material3.ripple(), onValueChange = onToggle,
        )
        onClick != null -> Modifier.clickable(enabled = enabled, role = Role.Button, interactionSource = interaction, indication = androidx.compose.material3.ripple(), onClick = onClick)
        else -> Modifier
    }
    val highlight = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .background(highlight)
            .then(action)
            .padding(horizontal = Spacing.x2, vertical = Spacing.x1_5),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            IconTile(icon, tint)
            Spacer(Modifier.width(Spacing.x2))
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
            )
            if (body != null) {
                Spacer(Modifier.height(2.dp))
                Text(body, style = MaterialTheme.typography.bodyMedium, color = bodyColor)
            }
        }
        when (end) {
            RowEnd.Chevron -> {
                Spacer(Modifier.width(Spacing.x1))
                Icon(ThemisIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
            is RowEnd.Toggle -> {
                Spacer(Modifier.width(Spacing.x1_5))
                Switch(checked = end.checked, onCheckedChange = null, enabled = enabled)
            }
            is RowEnd.Value -> {
                Spacer(Modifier.width(Spacing.x1))
                Text(end.text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            RowEnd.Nothing -> Unit
        }
    }
}

/** The hairline between two rows of a card, inset to line up with the text. */
@Composable
fun RowDivider(inset: Dp = Spacing.x2 + 40.dp + Spacing.x2) {
    HorizontalDivider(Modifier.padding(start = inset), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
}

/**
 * The labelled share as a thick bar, with a tick and a quiet label at the goal. The fill grows
 * on a slow spatial spring each time the share changes; with reduced motion it simply moves.
 * Decorative: the sentence beside it says the same.
 */
@Composable
fun GoalBar(
    fraction: Float,
    goal: Float,
    modifier: Modifier = Modifier,
    height: Dp = 14.dp,
    /** The bar's colours; on the goal card's hero surface, the hero's accent, track and ink. */
    fill: Color = MaterialTheme.colorScheme.primary,
    track: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    tick: Color = MaterialTheme.colorScheme.onSurface,
) {
    val reduced = LocalReducedMotion.current
    val shown by animateFloatAsState(fraction.coerceIn(0f, 1f), themisSpec(MotionToken.SLOW_SPATIAL, reduced), label = "goal-bar")
    Canvas(modifier.fillMaxWidth().height(height + 8.dp).clearAndSetSemantics {}) {
        val h = height.toPx()
        val top = (size.height - h) / 2
        val r = androidx.compose.ui.geometry.CornerRadius(h / 2, h / 2)
        drawRoundRect(track, Offset(0f, top), Size(size.width, h), r)
        if (shown > 0f) drawRoundRect(fill, Offset(0f, top), Size((size.width * shown).coerceAtLeast(h), h), r)
        val x = size.width * goal.coerceIn(0f, 1f)
        drawLine(tick, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
    }
}

/**
 * A one-off burst of confetti in the brand red and the category hues, for a real celebration
 * (the first-run goal reached). Plays once per [key]; with reduced motion it draws nothing.
 * Decorative.
 */
@Composable
fun CelebrationBurst(key: Any, modifier: Modifier = Modifier) {
    val reduced = LocalReducedMotion.current
    // Played once per visit: scrolling the card away and back, or rotating, does not replay it.
    var played by rememberSaveable(key) { mutableStateOf(false) }
    if (reduced || played) return
    val progress = remember(key) { Animatable(0f) }
    LaunchedEffect(key) {
        progress.animateTo(1f, tween(1400, easing = FastOutSlowInEasing))
        played = true
    }
    val colors = listOf(MaterialTheme.colorScheme.primary) + Themis.tokens.categories.take(10)
    val pieces = remember { List(36) { i -> Random(i * 31 + 7).let { r -> Piece(r.nextFloat() * 360f, 0.45f + r.nextFloat() * 0.55f, r.nextFloat() * 720f - 360f, i % 3) } } }
    Canvas(modifier.clearAndSetSemantics {}) {
        val t = progress.value
        if (t >= 1f) return@Canvas
        val origin = Offset(size.width / 2, size.height * 0.35f)
        val reach = size.minDimension * 0.62f
        pieces.forEachIndexed { i, p ->
            val angle = Math.toRadians(p.angle.toDouble())
            val d = reach * p.speed * t
            val fall = size.height * 0.25f * t * t
            val c = Offset(origin.x + (cos(angle) * d).toFloat(), origin.y + (sin(angle) * d).toFloat() + fall)
            val alpha = (1f - t).coerceIn(0f, 1f)
            val color = colors[i % colors.size].copy(alpha = alpha)
            rotate(p.spin * t, c) {
                when (p.shape) {
                    0 -> drawRect(color, Offset(c.x - 5f, c.y - 9f), Size(10f, 18f))
                    1 -> drawCircle(color, 6f, c)
                    else -> drawRoundRect(color, Offset(c.x - 9f, c.y - 4f), Size(18f, 8f), androidx.compose.ui.geometry.CornerRadius(4f))
                }
            }
        }
    }
}

private data class Piece(val angle: Float, val speed: Float, val spin: Float, val shape: Int)

/**
 * A soft glow of [color] behind the content: the backdrop of the lock and onboarding heroes.
 * Ink keeps it faint, Noir lets it bloom, Bold fills the stage with the brand colour.
 */
fun Modifier.heroGlow(color: Color, strength: Float): Modifier = drawBehind {
    drawCircle(
        Brush.radialGradient(listOf(color.copy(alpha = strength), Color.Transparent), center = Offset(size.width / 2, size.height * 0.3f), radius = size.maxDimension * 0.6f),
        radius = size.maxDimension * 0.6f,
        center = Offset(size.width / 2, size.height * 0.3f),
    )
}

/** How strongly the hero glow shows for the skin in use. */
@Composable
fun heroGlowStrength(): Float = when (Themis.tokens.skin) {
    Skin.INK -> if (Themis.tokens.dark) 0.16f else 0.10f
    Skin.NOIR -> if (Themis.tokens.dark) 0.34f else 0.16f
    Skin.BOLD -> if (Themis.tokens.dark) 0.30f else 0.22f
}

/** A row of evenly spaced items, used for a card's actions; stacks at large text via FlowRow callers. */
val ActionsArrangement = Arrangement.spacedBy(Spacing.x1, Alignment.End)
