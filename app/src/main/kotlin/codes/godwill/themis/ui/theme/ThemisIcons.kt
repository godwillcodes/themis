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

    // ---- Category glyphs: one per top-level family, same 24 dp grid and 2 dp stroke. ----

    /** A bowl with steam: food. */
    val Food: ImageVector by lazy {
        icon("Food") {
            moveTo(3.5f, 12f); lineTo(20.5f, 12f); curveTo(20.5f, 16.5f, 16.8f, 20f, 12f, 20f); curveTo(7.2f, 20f, 3.5f, 16.5f, 3.5f, 12f); close()
            moveTo(9f, 8.5f); quadTo(8f, 6.5f, 9f, 4.5f); moveTo(13f, 8.5f); quadTo(12f, 6.5f, 13f, 4.5f)
        }
    }

    /** A car seen from the front: transport. */
    val Transport: ImageVector by lazy {
        icon("Transport") {
            moveTo(4f, 17f); lineTo(4f, 12.5f); lineTo(6.5f, 6.5f); lineTo(17.5f, 6.5f); lineTo(20f, 12.5f); lineTo(20f, 17f); close()
            line(4f, 12.5f, 20f, 12.5f); line(6.5f, 17f, 6.5f, 19.5f); line(17.5f, 17f, 17.5f, 19.5f)
            circle(8f, 14.8f, 0.4f); circle(16f, 14.8f, 0.4f)
        }
    }

    /** A house: home. */
    val Home: ImageVector by lazy {
        icon("Home") { poly(4f to 11f, 12f to 4f, 20f to 11f); poly(6f to 9.5f, 6f to 20f, 18f to 20f, 18f to 9.5f); poly(10f to 20f, 10f to 14f, 14f to 14f, 14f to 20f) }
    }

    /** A lightning bolt: bills and utilities. */
    val Bills: ImageVector by lazy { icon("Bills") { poly(13.5f to 3f, 5.5f to 13.5f, 11.5f to 13.5f, 10.5f to 21f, 18.5f to 10.5f, 12.5f to 10.5f); close() } }

    /** A heart with a pulse: health. */
    val Health: ImageVector by lazy {
        icon("Health") {
            moveTo(12f, 20f); curveTo(5f, 15.5f, 3f, 12f, 3f, 8.8f); curveTo(3f, 6.1f, 5.1f, 4f, 7.6f, 4f); curveTo(9.4f, 4f, 11f, 5f, 12f, 6.6f)
            curveTo(13f, 5f, 14.6f, 4f, 16.4f, 4f); curveTo(18.9f, 4f, 21f, 6.1f, 21f, 8.8f); curveTo(21f, 12f, 19f, 15.5f, 12f, 20f); close()
            poly(6.5f to 11.5f, 9.5f to 11.5f, 11f to 9f, 13f to 14f, 14.5f to 11.5f, 17.5f to 11.5f)
        }
    }

    /** A ticket: entertainment. */
    val Entertainment: ImageVector by lazy {
        icon("Entertainment") {
            moveTo(3.5f, 7f); lineTo(20.5f, 7f); lineTo(20.5f, 10f); quadTo(18.5f, 10f, 18.5f, 12f); quadTo(18.5f, 14f, 20.5f, 14f); lineTo(20.5f, 17f)
            lineTo(3.5f, 17f); lineTo(3.5f, 14f); quadTo(5.5f, 14f, 5.5f, 12f); quadTo(5.5f, 10f, 3.5f, 10f); close()
            line(14f, 8.5f, 14f, 9.5f); line(14f, 11.5f, 14f, 12.5f); line(14f, 14.5f, 14f, 15.5f)
        }
    }

    /** A shopping bag: shopping. */
    val Shopping: ImageVector by lazy {
        icon("Shopping") {
            poly(5f to 8f, 19f to 8f, 18f to 20f, 6f to 20f); close()
            moveTo(9f, 10.5f); lineTo(9f, 7f); quadTo(9f, 4f, 12f, 4f); quadTo(15f, 4f, 15f, 7f); lineTo(15f, 10.5f)
        }
    }

    /** A circular repeat with a play mark: subscriptions. */
    val Subscriptions: ImageVector by lazy {
        icon("Subscriptions") {
            moveTo(19.5f, 12f); quadTo(19.5f, 19.5f, 12f, 19.5f); quadTo(4.5f, 19.5f, 4.5f, 12f); quadTo(4.5f, 4.5f, 12f, 4.5f); lineTo(16.5f, 4.5f)
            poly(14f to 2f, 16.5f to 4.5f, 14f to 7f)
            poly(10.5f to 9.5f, 14.5f to 12f, 10.5f to 14.5f); close()
        }
    }

    /** Two people: people. */
    val People: ImageVector by lazy {
        icon("People") {
            circle(9f, 8f, 3f); moveTo(3.5f, 19.5f); quadTo(3.5f, 14f, 9f, 14f); quadTo(14.5f, 14f, 14.5f, 19.5f)
            moveTo(15.5f, 5.3f); quadTo(18f, 5.8f, 18f, 8f); quadTo(18f, 10.2f, 15.5f, 10.7f); moveTo(17f, 14.3f); quadTo(20.5f, 15f, 20.5f, 19.5f)
        }
    }

    /** A briefcase: work and education. */
    val Work: ImageVector by lazy {
        icon("Work") { moveTo(3.5f, 8f); lineTo(20.5f, 8f); lineTo(20.5f, 19.5f); lineTo(3.5f, 19.5f); close(); poly(9f to 8f, 9f to 5f, 15f to 5f, 15f to 8f); line(3.5f, 13f, 20.5f, 13f) }
    }

    /** A stack of coins: savings and loans. */
    val Savings: ImageVector by lazy {
        icon("Savings") {
            moveTo(4f, 7f); quadTo(4f, 4.5f, 11f, 4.5f); quadTo(18f, 4.5f, 18f, 7f); quadTo(18f, 9.5f, 11f, 9.5f); quadTo(4f, 9.5f, 4f, 7f); close()
            moveTo(4f, 7f); lineTo(4f, 11f); quadTo(4f, 13.5f, 11f, 13.5f); quadTo(18f, 13.5f, 18f, 11f); lineTo(18f, 7f)
            moveTo(6f, 15f); lineTo(6f, 17f); quadTo(6f, 19.5f, 13f, 19.5f); quadTo(20f, 19.5f, 20f, 17f); lineTo(20f, 12.5f)
        }
    }

    /** An arrow into a tray: income. */
    val Income: ImageVector by lazy { icon("Income") { poly(4f to 14f, 4f to 20f, 20f to 20f, 20f to 14f); line(12f, 3.5f, 12f, 15f); poly(7.5f to 10.5f, 12f to 15f, 16.5f to 10.5f) } }

    /** A banknote: cash. */
    val Cash: ImageVector by lazy {
        icon("Cash") { moveTo(3f, 6.5f); lineTo(21f, 6.5f); lineTo(21f, 17.5f); lineTo(3f, 17.5f); close(); circle(12f, 12f, 2.5f); circle(6.5f, 12f, 0.4f); circle(17.5f, 12f, 0.4f) }
    }

    /** Four dots in a grid: other. */
    val Other: ImageVector by lazy { icon("Other") { circle(7.5f, 7.5f, 2f); circle(16.5f, 7.5f, 2f); circle(7.5f, 16.5f, 2f); circle(16.5f, 16.5f, 2f) } }

    // ---- Appearance ----

    /** A sun: light. */
    val Sun: ImageVector by lazy {
        icon("Sun") {
            circle(12f, 12f, 4f)
            line(12f, 2.5f, 12f, 4f); line(12f, 20f, 12f, 21.5f); line(2.5f, 12f, 4f, 12f); line(20f, 12f, 21.5f, 12f)
            line(5.3f, 5.3f, 6.4f, 6.4f); line(17.6f, 17.6f, 18.7f, 18.7f); line(5.3f, 18.7f, 6.4f, 17.6f); line(17.6f, 6.4f, 18.7f, 5.3f)
        }
    }

    /** A crescent moon: dark. */
    val Moon: ImageVector by lazy {
        icon("Moon") { moveTo(20f, 14.5f); curveTo(18.8f, 18f, 15.6f, 20.5f, 11.8f, 20.5f); curveTo(7f, 20.5f, 3.5f, 17f, 3.5f, 12.2f); curveTo(3.5f, 8.4f, 6f, 5.2f, 9.5f, 4f); curveTo(8.9f, 5.2f, 8.6f, 6.4f, 8.6f, 7.8f); curveTo(8.6f, 12.1f, 11.9f, 15.4f, 16.2f, 15.4f); curveTo(17.6f, 15.4f, 18.8f, 15.1f, 20f, 14.5f); close() }
    }

    /** A phone: follow the phone's setting. */
    val Phone: ImageVector by lazy {
        icon("Phone") { moveTo(7f, 3f); lineTo(17f, 3f); lineTo(17f, 21f); lineTo(7f, 21f); close(); line(10.5f, 18f, 13.5f, 18f) }
    }

    /** A palette: the skin. */
    val Palette: ImageVector by lazy {
        icon("Palette") {
            moveTo(12f, 3.5f); curveTo(7f, 3.5f, 3.5f, 7.3f, 3.5f, 12f); curveTo(3.5f, 16.7f, 7.3f, 20.5f, 12f, 20.5f); curveTo(13.3f, 20.5f, 13.8f, 19.6f, 13.3f, 18.6f)
            curveTo(12.6f, 17.2f, 13.4f, 15.5f, 15f, 15.5f); lineTo(17f, 15.5f); curveTo(19f, 15.5f, 20.5f, 14f, 20.5f, 12f); curveTo(20.5f, 7.3f, 16.7f, 3.5f, 12f, 3.5f); close()
            circle(8f, 11f, 0.6f); circle(10.5f, 7.5f, 0.6f); circle(15f, 7.8f, 0.6f)
        }
    }

    /** A four-point spark: Themis answering (the chat), filled rather than stroked so it reads as a mark. */
    val Spark: ImageVector by lazy {
        ImageVector.Builder(name = "Themis.Spark", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 2.5f); curveTo(12.6f, 7.6f, 16.4f, 11.4f, 21.5f, 12f); curveTo(16.4f, 12.6f, 12.6f, 16.4f, 12f, 21.5f)
                curveTo(11.4f, 16.4f, 7.6f, 12.6f, 2.5f, 12f); curveTo(7.6f, 11.4f, 11.4f, 7.6f, 12f, 2.5f); close()
            }.build()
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
