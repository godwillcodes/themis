package codes.godwill.themis.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Themis's own icon set: 24 dp, 2 dp rounded strokes, in the spirit of Material Symbols Rounded.
 * Drawn here rather than pulled from material-icons-extended (a very large artifact) because the
 * money glyphs need to be a matched set, and each one is a second signal next to its colour.
 */
object ThemisIcons {
    val MoneyIn: ImageVector by lazy { icon("MoneyIn") { line(17f, 7f, 7f, 17f); poly(7f to 9f, 7f to 17f, 15f to 17f) } }
    val MoneyOut: ImageVector by lazy { icon("MoneyOut") { line(7f, 17f, 17f, 7f); poly(9f to 7f, 17f to 7f, 17f to 15f) } }
    val Transfer: ImageVector by lazy {
        icon("Transfer") {
            line(4f, 8f, 19f, 8f); poly(15f to 4f, 19f to 8f, 15f to 12f)
            line(20f, 16f, 5f, 16f); poly(9f to 12f, 5f to 16f, 9f to 20f)
        }
    }
    val Fee: ImageVector by lazy {
        icon("Fee") { circle(7.5f, 7.5f, 2.5f); circle(16.5f, 16.5f, 2.5f); line(18f, 6f, 6f, 18f) }
    }
    val Pending: ImageVector by lazy { icon("Pending") { circle(12f, 12f, 9f); poly(12f to 7f, 12f to 12f, 15.5f to 14f) } }
    val Warning: ImageVector by lazy {
        icon("Warning") {
            moveTo(12f, 3.5f); lineTo(21f, 19.5f); lineTo(3f, 19.5f); close()
            line(12f, 9.5f, 12f, 13.5f); line(12f, 16.6f, 12f, 16.7f)
        }
    }

    /** Balance-checked: the scales the app is named after. */
    val Scales: ImageVector by lazy {
        icon("Scales") {
            line(12f, 4f, 12f, 20f); line(8f, 20f, 16f, 20f); line(4f, 7f, 20f, 7f)
            poly(2f to 14f, 4f to 7f, 6f to 14f); moveTo(2f, 14f); quadTo(4f, 17f, 6f, 14f)
            poly(18f to 14f, 20f to 7f, 22f to 14f); moveTo(18f, 14f); quadTo(20f, 17f, 22f, 14f)
        }
    }

    /** From alerts: a message bubble, since the figures come only from the alerts themselves. */
    val Message: ImageVector by lazy {
        icon("Message") {
            moveTo(5f, 5f); lineTo(19f, 5f); lineTo(19f, 15.5f); lineTo(10f, 15.5f); lineTo(6f, 19f)
            lineTo(6f, 15.5f); lineTo(5f, 15.5f); close()
        }
    }
    val Check: ImageVector by lazy { icon("Check") { poly(5f to 12.5f, 10f to 17f, 19f to 7.5f) } }
    val Close: ImageVector by lazy { icon("Close") { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) } }
    val Back: ImageVector by lazy { icon("Back", autoMirror = true) { line(20f, 12f, 4f, 12f); poly(10f to 6f, 4f to 12f, 10f to 18f) } }
    val ChevronLeft: ImageVector by lazy { icon("ChevronLeft", autoMirror = true) { poly(15f to 5f, 8f to 12f, 15f to 19f) } }
    val ChevronRight: ImageVector by lazy { icon("ChevronRight", autoMirror = true) { poly(9f to 5f, 16f to 12f, 9f to 19f) } }
    val Lock: ImageVector by lazy {
        icon("Lock") {
            moveTo(5f, 11f); lineTo(19f, 11f); lineTo(19f, 20f); lineTo(5f, 20f); close()
            moveTo(8f, 11f); lineTo(8f, 8f); quadTo(8f, 4f, 12f, 4f); quadTo(16f, 4f, 16f, 8f); lineTo(16f, 11f)
        }
    }
    val NoInternet: ImageVector by lazy {
        icon("NoInternet") {
            moveTo(2.5f, 9f); quadTo(12f, 1f, 21.5f, 9f)
            moveTo(6f, 12.5f); quadTo(12f, 7.5f, 18f, 12.5f)
            moveTo(9.5f, 16f); quadTo(12f, 14f, 14.5f, 16f)
            line(12f, 19.4f, 12f, 19.5f); line(3f, 3f, 21f, 21f)
        }
    }
    val Overview: ImageVector by lazy {
        icon("Overview") { line(5f, 20f, 5f, 12f); line(10f, 20f, 10f, 6f); line(15f, 20f, 15f, 10f); line(20f, 20f, 20f, 4f) }
    }
    val Review: ImageVector by lazy {
        icon("Review") {
            moveTo(5f, 4f); lineTo(19f, 4f); lineTo(19f, 20f); lineTo(5f, 20f); close()
            poly(8f to 12f, 10.5f to 14.5f, 16f to 9f)
        }
    }
    val Category: ImageVector by lazy {
        icon("Category") {
            moveTo(3.5f, 12f); lineTo(12f, 3.5f); lineTo(20.5f, 3.5f); lineTo(20.5f, 12f); lineTo(12f, 20.5f); close()
            circle(16f, 8f, 1.2f)
        }
    }
    val Inbox: ImageVector by lazy {
        icon("Inbox") {
            moveTo(4f, 13f); lineTo(4f, 20f); lineTo(20f, 20f); lineTo(20f, 13f); lineTo(16.5f, 5f); lineTo(7.5f, 5f); close()
            poly(4f to 13f, 9f to 13f, 10f to 15.5f, 14f to 15.5f, 15f to 13f, 20f to 13f)
        }
    }
    /** Three dots, for an overflow menu. Each dot is a tiny closed circle, drawn by the stroke. */
    val More: ImageVector by lazy { icon("More") { circle(12f, 5f, 0.5f); circle(12f, 12f, 0.5f); circle(12f, 19f, 0.5f) } }
    val Refresh: ImageVector by lazy {
        icon("Refresh") {
            moveTo(19f, 12f); quadTo(19f, 19f, 12f, 19f); quadTo(5f, 19f, 5f, 12f); quadTo(5f, 5f, 12f, 5f); lineTo(17f, 5f)
            poly(14f to 2f, 17f to 5f, 14f to 8f)
        }
    }

    /** A rising line through points over a baseline: insights. */
    val Insights: ImageVector by lazy {
        icon("Insights") {
            line(4f, 20f, 20f, 20f)
            poly(4f to 15f, 9f to 10f, 13f to 13f, 20f to 5f)
            circle(9f, 10f, 0.5f); circle(13f, 13f, 0.5f)
        }
    }
    /** Three sliders: the settings page. */
    val Settings: ImageVector by lazy {
        icon("Settings") {
            line(4f, 6f, 20f, 6f); line(4f, 12f, 20f, 12f); line(4f, 18f, 20f, 18f)
            circle(9f, 6f, 2f); circle(15f, 12f, 2f); circle(8f, 18f, 2f)
        }
    }
    /** A box with an arrow out of it: saving a copy elsewhere. */
    val Backup: ImageVector by lazy {
        icon("Backup") { poly(4f to 13f, 4f to 20f, 20f to 20f, 20f to 13f); line(12f, 16f, 12f, 4f); poly(7.5f to 8.5f, 12f to 4f, 16.5f to 8.5f) }
    }
    /** A box with an arrow into it: putting a saved copy back. */
    val Restore: ImageVector by lazy {
        icon("Restore") { poly(4f to 13f, 4f to 20f, 20f to 20f, 20f to 13f); line(12f, 4f, 12f, 16f); poly(7.5f to 11.5f, 12f to 16f, 16.5f to 11.5f) }
    }
    /** A bell: notifications. */
    val Bell: ImageVector by lazy {
        icon("Bell") {
            moveTo(6f, 16f); lineTo(6f, 10.5f); curveTo(6f, 7f, 8.7f, 4.5f, 12f, 4.5f); curveTo(15.3f, 4.5f, 18f, 7f, 18f, 10.5f); lineTo(18f, 16f); lineTo(19.5f, 17.5f); lineTo(4.5f, 17.5f); close()
            line(10f, 20.5f, 14f, 20.5f)
        }
    }
    val Search: ImageVector by lazy { icon("Search") { circle(10.5f, 10.5f, 6f); line(15f, 15f, 20f, 20f) } }
    /** A label tag with a plus: something still to label. */
    val Label: ImageVector by lazy {
        icon("Label") {
            moveTo(3.5f, 12f); lineTo(12f, 3.5f); lineTo(20.5f, 3.5f); lineTo(20.5f, 12f); lineTo(12f, 20.5f); close()
            line(16f, 6f, 16f, 10f); line(14f, 8f, 18f, 8f)
        }
    }

    private fun icon(name: String, autoMirror: Boolean = false, draw: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = "Themis.$name",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
            autoMirror = autoMirror,
        ).path(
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
