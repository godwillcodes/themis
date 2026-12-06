package codes.godwill.themis.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.graphics.shapes.toPath
import codes.godwill.themis.R
import codes.godwill.themis.ui.theme.HeaderTreatment
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons

/**
 * A soft, slowly turning blob behind a glyph: the small illustration of the empty and error
 * states (androidx.graphics.shapes). It turns once a minute, so it reads as alive, not busy;
 * with reduced motion it holds still.
 */
@Composable
private fun StateIllustration(icon: ImageVector, fill: Color, tint: Color, modifier: Modifier = Modifier, shake: Boolean = false) {
    val reduced = LocalReducedMotion.current
    val turn = if (reduced) 0f else rememberInfiniteTransition(label = "blob")
        .animateFloat(0f, 360f, infiniteRepeatable(tween(60_000, easing = LinearEasing), RepeatMode.Restart), label = "blob-turn").value
    // The error's glyph gives one small shake as it appears: something is off, kindly.
    val nudge = remember { Animatable(if (shake && !reduced) 1f else 0f) }
    LaunchedEffect(shake, reduced) { if (shake && !reduced) nudge.animateTo(0f, spring(dampingRatio = 0.25f, stiffness = 500f)) }
    val path = remember { android.graphics.Path().also { ExpressiveShapes.blob.toPath(it) }.asComposePath() }
    Box(modifier.size(96.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(96.dp)) {
            val p = androidx.compose.ui.graphics.Path().apply { addPath(path); transform(Matrix().apply { scale(size.width / 2, size.height / 2); translate(1f, 1f) }) }
            rotate(turn) { drawPath(p, fill) }
        }
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(36.dp).graphicsLayer { translationX = nudge.value * 10.dp.toPx() * kotlin.math.sin(nudge.value * 18f) })
    }
}

/** A designed empty state: what will appear here, and what to do, if anything. */
@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = Spacing.x3, vertical = Spacing.x5),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        StateIllustration(icon, Themis.look.illustration, Themis.look.onIllustration)
        Spacer(Modifier.height(Spacing.x3))
        Text(
            title,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(Spacing.x1))
        Text(
            body,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 420.dp),
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(Spacing.x3))
            ThemisButton(actionLabel, onClick = onAction)
        }
    }
}

/**
 * A designed error state. Says what went wrong in plain words and offers the one way forward.
 * Drawn in the error colours with the warning glyph, never in the brand red, and never colour alone.
 */
@Composable
fun ErrorState(title: String, body: String, actionLabel: String, onAction: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = Spacing.x3, vertical = Spacing.x5).semantics { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        StateIllustration(ThemisIcons.Warning, MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer, shake = true)
        Spacer(Modifier.height(Spacing.x3))
        Text(title, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(Spacing.x1))
        Text(body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 420.dp))
        Spacer(Modifier.height(Spacing.x3))
        ThemisButton(actionLabel, onClick = onAction)
    }
}

/**
 * Placeholder blocks in the shape of the real screen (the hero card, then rows), so nothing
 * jumps when data arrives, with a light sweeping across them and the morphing loader on top.
 * Holds still when the system asks for reduced motion.
 */
@Composable
fun LoadingSkeleton(modifier: Modifier = Modifier, rows: Int = 6) {
    val reduced = LocalReducedMotion.current
    val sweep = if (reduced) -1f else rememberInfiniteTransition(label = "skeleton")
        .animateFloat(-0.5f, 1.5f, infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart), label = "skeleton-sweep").value
    val label = stringResource(R.string.loading)
    val block = MaterialTheme.colorScheme.surfaceContainerHighest
    val shine = MaterialTheme.colorScheme.surfaceContainerLow
    val tokens = Themis.tokens
    val shimmer = Modifier.drawWithCache {
        val brush = if (sweep < 0f) null else Brush.linearGradient(
            listOf(Color.Transparent, shine.copy(alpha = 0.8f), Color.Transparent),
            start = Offset(size.width * (sweep - 0.3f), 0f),
            end = Offset(size.width * (sweep + 0.3f), size.height),
        )
        onDrawWithContent { drawContent(); if (brush != null) drawRect(brush) }
    }
    Column(
        modifier
            .fillMaxWidth()
            .clearAndSetSemantics { contentDescription = label; liveRegion = LiveRegionMode.Polite }
            .then(shimmer),
    ) {
        Box(
            Modifier.padding(Spacing.x2).fillMaxWidth().height(196.dp).background(tokens.look.card, RoundedCornerShape(tokens.shapes.hero)),
            contentAlignment = Alignment.Center,
        ) { MorphingLoader(size = 40.dp) }
        repeat(rows) {
            Row(Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1_5), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).background(block, RoundedCornerShape(tokens.shapes.tile)))
                Spacer(Modifier.width(Spacing.x2))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.x1)) {
                    Box(Modifier.fillMaxWidth(0.55f).height(14.dp).background(block, CircleShape))
                    Box(Modifier.fillMaxWidth(0.35f).height(10.dp).background(block, CircleShape))
                }
                Box(Modifier.width(72.dp).height(14.dp).background(block, CircleShape))
            }
        }
    }
}

/**
 * A list section title, marked as a heading so TalkBack users can jump between sections, in the
 * skin's voice ([codes.godwill.themis.ui.theme.HeaderTreatment]): an editorial overline over a
 * hairline (Ink), a quiet label led by an ember dot (Noir), a big heavy headline (Bold). Close to
 * its content (more space above than below), so sections read as chapters. Its background is the
 * page's, so it can stick to the top of a list.
 */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: String? = null,
    trailingDescription: String? = null,
) {
    val look = Themis.look
    val c = MaterialTheme.colorScheme
    val titleStyle = when (look.header) {
        HeaderTreatment.EDITORIAL -> MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.14.em)
        HeaderTreatment.EMBER_DOT -> MaterialTheme.typography.titleSmall
        HeaderTreatment.SHOUT -> MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.01).em)
    }
    val shown = if (look.header == HeaderTreatment.EDITORIAL) title.uppercase() else title
    Row(
        modifier
            .fillMaxWidth()
            .background(c.surface)
            .heightIn(min = 48.dp)
            .padding(start = Spacing.x2, end = Spacing.x2, top = Spacing.x2, bottom = Spacing.half),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (look.header == HeaderTreatment.EMBER_DOT) {
            Box(Modifier.size(6.dp).background(c.primary, CircleShape))
            Spacer(Modifier.width(Spacing.x1))
        }
        // The title is the weighted child, so the trailing figure is measured first and always keeps
        // its room; a long title wraps instead.
        if (look.header == HeaderTreatment.EDITORIAL) {
            // The rule runs the full width behind the title, and the title's own surface hides it
            // under the words, so the rule always starts where the title ends.
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(look.divider))
                Text(
                    shown,
                    style = titleStyle,
                    color = c.onSurfaceVariant,
                    modifier = Modifier.background(c.surface).padding(end = Spacing.x1_5).semantics { heading(); contentDescription = title },
                )
            }
            if (trailing != null) Spacer(Modifier.width(Spacing.x1_5))
        } else {
            Text(
                shown,
                style = titleStyle,
                color = c.onSurface,
                modifier = Modifier.weight(1f).semantics { heading(); contentDescription = title },
            )
            if (trailing != null) Spacer(Modifier.width(Spacing.x1))
        }
        if (trailing != null) {
            Text(
                trailing,
                style = if (look.header == HeaderTreatment.EDITORIAL) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                color = c.onSurfaceVariant,
                modifier = if (trailingDescription != null) Modifier.semantics { contentDescription = trailingDescription } else Modifier,
            )
        }
    }
}
