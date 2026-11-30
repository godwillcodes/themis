package codes.godwill.themis.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.star
import androidx.graphics.shapes.toPath
import codes.godwill.themis.ui.theme.LocalReducedMotion

/** The expressive shapes of the loader and the state blobs, built once (androidx.graphics.shapes). */
internal object ExpressiveShapes {
    /** A soft nine-lobed "cookie". */
    val cookie: RoundedPolygon by lazy { RoundedPolygon.star(9, innerRadius = 0.82f, rounding = CornerRounding(0.32f), innerRounding = CornerRounding(0.32f)) }

    /** A rounded pentagon. */
    val pentagon: RoundedPolygon by lazy { RoundedPolygon(5, rounding = CornerRounding(0.36f)) }

    /** A four-lobed "clover". */
    val clover: RoundedPolygon by lazy { RoundedPolygon.star(4, innerRadius = 0.55f, rounding = CornerRounding(0.42f), innerRounding = CornerRounding(0.2f)) }

    /** A gentle blob, for the empty and error states. */
    val blob: RoundedPolygon by lazy { RoundedPolygon.star(7, innerRadius = 0.88f, rounding = CornerRounding(0.5f), innerRounding = CornerRounding(0.5f)) }
}

/**
 * The loading mark: a shape that morphs cookie → pentagon → clover while it turns, in the brand
 * red, in the spirit of Material 3 Expressive's LoadingIndicator (not public in Material 3
 * 1.4.0). Built by hand on androidx.graphics.shapes. Decorative: the screen says what is loading.
 * With reduced motion it holds still as a cookie.
 */
@Composable
fun MorphingLoader(modifier: Modifier = Modifier, size: Dp = 48.dp, color: Color = MaterialTheme.colorScheme.primary) {
    val reduced = LocalReducedMotion.current
    val morphs = remember {
        listOf(
            Morph(ExpressiveShapes.cookie, ExpressiveShapes.pentagon),
            Morph(ExpressiveShapes.pentagon, ExpressiveShapes.clover),
            Morph(ExpressiveShapes.clover, ExpressiveShapes.cookie),
        )
    }
    val t = if (reduced) 0f else {
        rememberInfiniteTransition(label = "loader").animateFloat(0f, 3f, infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart), label = "loader-t").value
    }
    val path = remember { android.graphics.Path() }
    Canvas(modifier.size(size).clearAndSetSemantics {}) {
        val index = t.toInt().coerceIn(0, 2)
        val local = t - index
        // Each step eases in and out, so the shape rests a beat on every form.
        val eased = (1 - kotlin.math.cos(local * Math.PI).toFloat()) / 2
        path.rewind()
        morphs[index].toPath(eased, path)
        val compose = path.asComposePath()
        val m = Matrix().apply { scale(this@Canvas.size.width / 2, this@Canvas.size.height / 2); translate(1f, 1f) }
        compose.transform(m)
        rotate(t * 140f) { drawPath(compose, color) }
    }
}
