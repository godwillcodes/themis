package codes.godwill.themis.places

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** The place glyphs, drawn in the same 24 dp, 2 dp rounded-stroke style as ThemisIcons. */
object PlaceIcons {
    /** A map pin. */
    val Pin: ImageVector by lazy {
        icon("Pin") {
            moveTo(12f, 21f)
            curveTo(12f, 21f, 5f, 14.6f, 5f, 9.5f)
            curveTo(5f, 5.6f, 8.1f, 2.8f, 12f, 2.8f)
            curveTo(15.9f, 2.8f, 19f, 5.6f, 19f, 9.5f)
            curveTo(19f, 14.6f, 12f, 21f, 12f, 21f)
            close()
            circle(12f, 9.5f, 2.5f)
        }
    }

    /** A target: how precise a fix is. */
    val Target: ImageVector by lazy {
        icon("Target") {
            circle(12f, 12f, 8f)
            circle(12f, 12f, 3f)
            moveTo(12f, 1.5f); lineTo(12f, 4f)
            moveTo(12f, 20f); lineTo(12f, 22.5f)
            moveTo(1.5f, 12f); lineTo(4f, 12f)
            moveTo(20f, 12f); lineTo(22.5f, 12f)
        }
    }

    private fun icon(name: String, draw: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name = "Themis.$name", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = draw)
            .build()

    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy)
        arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = cx + r, y1 = cy)
        arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = cx - r, y1 = cy)
        close()
    }
}
