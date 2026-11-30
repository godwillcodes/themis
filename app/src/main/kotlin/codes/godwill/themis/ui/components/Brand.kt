package codes.godwill.themis.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import codes.godwill.themis.R
import codes.godwill.themis.ui.theme.LocalReducedMotion
import kotlin.math.PI
import kotlin.math.sin

/**
 * The Themis mark: a geometric pair of scales. A finial, a beam, two bowls on V-hangers, a
 * pillar and a base, all on a 24-unit grid so it reads at 24 dp and at 48 dp, and in one colour
 * for the monochrome launcher icon. The same geometry is in res/drawable (launcher and splash).
 *
 * The beam is the one moving part: [tiltDegrees] turns it about its centre (clockwise positive)
 * and the bowls ride its ends, so "settling" is the beam swinging to level.
 */
object MarkGeometry {
    const val GRID = 24f
    const val CENTRE_X = 12f
    const val BEAM_Y = 8.8f
    const val BEAM_HALF = 8.8f
    const val ARM = 8f
    const val BOWL_DROP = 4.6f
    const val BOWL_RADIUS = 2.6f
    const val HANGER_SPREAD = 2.4f
}

/** Draws the mark into the current DrawScope, scaled to its size. */
fun DrawScope.drawThemisMark(color: Color, tiltDegrees: Float = 0f) {
    val g = MarkGeometry
    val s = size.minDimension / g.GRID
    scale(s, pivot = Offset.Zero) {
        // Base and pillar.
        drawRoundRect(color, Offset(7.5f, 19.2f), Size(9f, 1.6f), CornerRadius(0.8f))
        drawRect(color, Offset(11.2f, g.BEAM_Y), Size(1.6f, 10.8f))
        // Finial.
        drawCircle(color, 1.7f, Offset(g.CENTRE_X, 5.6f))
        // The beam and its bowls, turned together; each bowl hangs straight down from its end.
        val rad = tiltDegrees * PI.toFloat() / 180f
        val drop = sin(rad) * g.ARM
        rotate(tiltDegrees, pivot = Offset(g.CENTRE_X, g.BEAM_Y)) {
            drawRoundRect(color, Offset(g.CENTRE_X - g.BEAM_HALF, g.BEAM_Y - 0.8f), Size(g.BEAM_HALF * 2, 1.6f), CornerRadius(0.8f))
        }
        for (side in listOf(-1f, 1f)) {
            val x = g.CENTRE_X + side * g.ARM * kotlin.math.cos(rad)
            val top = g.BEAM_Y + side * drop
            val rim = top + g.BOWL_DROP
            val hangers = Path().apply {
                moveTo(x - g.HANGER_SPREAD, rim); lineTo(x, top); lineTo(x + g.HANGER_SPREAD, rim)
            }
            drawPath(hangers, color, style = Stroke(width = 0.9f, cap = StrokeCap.Round))
            val bowl = Path().apply {
                arcTo(Rect(Offset(x, rim), g.BOWL_RADIUS), 0f, 180f, forceMoveTo = true)
                close()
            }
            drawPath(bowl, color)
        }
    }
}

/**
 * The mark as a composable. With [animateIn] the beam swings in from a tilt and settles level
 * on an underdamped spring (about 900 ms), the same gesture as the splash screen; with reduced
 * motion it is simply level. Decorative: TalkBack skips it unless [contentDescription] is given.
 */
@Composable
fun ThemisMark(
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    color: Color = MaterialTheme.colorScheme.primary,
    animateIn: Boolean = false,
    contentDescription: String? = null,
) {
    val reduced = LocalReducedMotion.current
    val tilt = remember { Animatable(if (animateIn && !reduced) -14f else 0f) }
    LaunchedEffect(animateIn, reduced) {
        if (animateIn && !reduced) tilt.animateTo(0f, spring(dampingRatio = 0.32f, stiffness = 90f)) else tilt.snapTo(0f)
    }
    Canvas(
        modifier
            .size(size)
            .clearAndSetSemantics { if (contentDescription != null) this.contentDescription = contentDescription },
    ) { drawThemisMark(color, tilt.value) }
}

/**
 * "Themis" beside its mark: the wordmark for onboarding and the lock screen. The name is set in
 * the face in use at a tight, confident tracking; the mark sits at cap height. Read once by
 * TalkBack as "Themis", a heading.
 */
@Composable
fun ThemisWordmark(
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.displaySmall,
    color: Color = MaterialTheme.colorScheme.onSurface,
    markColor: Color = MaterialTheme.colorScheme.primary,
    animateIn: Boolean = false,
) {
    val name = stringResource(R.string.app_name)
    Row(
        modifier.semantics(mergeDescendants = true) { heading(); contentDescription = name },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val markSize = with(androidx.compose.ui.platform.LocalDensity.current) { (style.fontSize * 1.15f).toDp() }
        ThemisMark(size = markSize, color = markColor, animateIn = animateIn)
        Text(name, style = style.copy(letterSpacing = (-0.03).em), color = color, modifier = Modifier.clearAndSetSemantics {})
    }
}
