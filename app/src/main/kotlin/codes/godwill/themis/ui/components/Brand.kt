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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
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

/**
 * The Themis mark, the Fulcrum T: a balance beam resting on the point of a fulcrum. Together they
 * read as a T (for Themis) and as a balance (her scales, the books balancing), without the stock
 * pair-of-scales icon. Two shapes on a 24-unit grid, so it reads at 24 dp, at 48 dp and in one
 * colour for the themed launcher icon. The same geometry is in res/drawable (launcher layers and
 * the splash), generated from these numbers.
 *
 * The beam is the one moving part: [tiltDegrees] rocks it about the fulcrum's point (clockwise
 * positive), and "settling" is the beam coming to rest level.
 */
object MarkGeometry {
    const val GRID = 24f
    const val CENTRE_X = 12f
    const val BEAM_LEFT = 2.5f
    const val BEAM_RIGHT = 21.5f
    const val BEAM_TOP = 5.0f
    const val BEAM_BOTTOM = 8.6f
    const val BEAM_RADIUS = 1.8f

    /** The fulcrum's point, which the beam rocks on; a hair of air under the beam. */
    const val APEX_Y = 9.6f
    const val FOOT_Y = 19.6f
    const val FOOT_HALF = 4.6f

    /** Corner rounding of the fulcrum: sharp at the point, softer at the feet. */
    const val APEX_ROUND = 0.6f
    const val FOOT_ROUND = 1.0f
}

/** The fulcrum as a rounded triangle, in grid units. */
private fun fulcrumPath(): Path {
    val g = MarkGeometry
    val pts = listOf(Offset(g.CENTRE_X, g.APEX_Y), Offset(g.CENTRE_X + g.FOOT_HALF, g.FOOT_Y), Offset(g.CENTRE_X - g.FOOT_HALF, g.FOOT_Y))
    val radii = listOf(g.APEX_ROUND, g.FOOT_ROUND, g.FOOT_ROUND)
    return Path().apply {
        pts.forEachIndexed { i, p ->
            val a = pts[(i + pts.size - 1) % pts.size]
            val b = pts[(i + 1) % pts.size]
            fun towards(q: Offset): Offset { val d = q - p; return p + d / d.getDistance() * radii[i] }
            val p1 = towards(a)
            val p2 = towards(b)
            if (i == 0) moveTo(p1.x, p1.y) else lineTo(p1.x, p1.y)
            quadraticTo(p.x, p.y, p2.x, p2.y)
        }
        close()
    }
}

/** Draws the mark into the current DrawScope, scaled to its size and centred. */
fun DrawScope.drawThemisMark(color: Color, tiltDegrees: Float = 0f, beamColor: Color = color) {
    val g = MarkGeometry
    val s = size.minDimension / g.GRID
    val left = (size.width - size.minDimension) / 2
    val top = (size.height - size.minDimension) / 2
    translate(left, top) {
        scale(s, pivot = Offset.Zero) {
            drawPath(fulcrumPath(), color)
            rotate(tiltDegrees, pivot = Offset(g.CENTRE_X, g.APEX_Y)) {
                drawRoundRect(
                    beamColor,
                    Offset(g.BEAM_LEFT, g.BEAM_TOP),
                    Size(g.BEAM_RIGHT - g.BEAM_LEFT, g.BEAM_BOTTOM - g.BEAM_TOP),
                    CornerRadius(g.BEAM_RADIUS),
                )
            }
        }
    }
}

/**
 * The mark as a composable. With [animateIn] the beam swings in from a tilt and settles level
 * on an underdamped spring (about 900 ms), the same gesture as the splash screen: the books balance; with reduced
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
