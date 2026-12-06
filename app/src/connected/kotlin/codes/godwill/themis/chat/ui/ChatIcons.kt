package codes.godwill.themis.chat.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** The chat's own glyphs, drawn on the Themis icon grid (24 units, 2-unit round strokes). */
internal object ChatIcons {
    /** Send: an arrow rising from the composer. */
    val Send: ImageVector by lazy { icon("Send") { moveTo(12f, 19f); lineTo(12f, 5f); moveTo(6f, 11f); lineTo(12f, 5f); lineTo(18f, 11f) } }

    /** Stop: a rounded square. */
    val Stop: ImageVector by lazy { filled("Stop") { moveTo(8f, 7f); lineTo(16f, 7f); quadTo(17f, 7f, 17f, 8f); lineTo(17f, 16f); quadTo(17f, 17f, 16f, 17f); lineTo(8f, 17f); quadTo(7f, 17f, 7f, 16f); lineTo(7f, 8f); quadTo(7f, 7f, 8f, 7f); close() } }

    /** New chat: a speech shape with a plus. */
    val NewChat: ImageVector by lazy {
        icon("NewChat") {
            moveTo(20f, 11.5f); curveTo(20f, 15.6f, 16.4f, 19f, 12f, 19f); curveTo(10.8f, 19f, 9.7f, 18.8f, 8.7f, 18.4f); lineTo(4f, 20f); lineTo(5.3f, 16.2f)
            curveTo(4.5f, 14.9f, 4f, 13.3f, 4f, 11.5f); curveTo(4f, 7.4f, 7.6f, 4f, 12f, 4f)
            moveTo(18f, 3f); lineTo(18f, 9f); moveTo(15f, 6f); lineTo(21f, 6f)
        }
    }

    /** Your chats: stacked lines. */
    val Chats: ImageVector by lazy { icon("Chats") { moveTo(4f, 6f); lineTo(20f, 6f); moveTo(4f, 12f); lineTo(16f, 12f); moveTo(4f, 18f); lineTo(12f, 18f) } }

    /** Delete: a bin. */
    val Delete: ImageVector by lazy {
        icon("Delete") {
            moveTo(4f, 7f); lineTo(20f, 7f); moveTo(9f, 7f); lineTo(9.6f, 4.5f); lineTo(14.4f, 4.5f); lineTo(15f, 7f)
            moveTo(6f, 7f); lineTo(7f, 19.5f); lineTo(17f, 19.5f); lineTo(18f, 7f); moveTo(10f, 11f); lineTo(10f, 16f); moveTo(14f, 11f); lineTo(14f, 16f)
        }
    }

    /** A spark: the mark of an answer. */
    val Spark: ImageVector by lazy {
        filled("Spark") {
            moveTo(12f, 2.5f); curveTo(12.6f, 7.6f, 16.4f, 11.4f, 21.5f, 12f); curveTo(16.4f, 12.6f, 12.6f, 16.4f, 12f, 21.5f)
            curveTo(11.4f, 16.4f, 7.6f, 12.6f, 2.5f, 12f); curveTo(7.6f, 11.4f, 11.4f, 7.6f, 12f, 2.5f); close()
        }
    }

    /** Down chevron, for the model and key switch. */
    val Expand: ImageVector by lazy { icon("Expand") { moveTo(7f, 10f); lineTo(12f, 15f); lineTo(17f, 10f) } }

    /** Shield: what stays on the phone. */
    val Shield: ImageVector by lazy {
        icon("Shield") { moveTo(12f, 3f); lineTo(19f, 6f); lineTo(19f, 11.5f); curveTo(19f, 15.8f, 16f, 19.4f, 12f, 21f); curveTo(8f, 19.4f, 5f, 15.8f, 5f, 11.5f); lineTo(5f, 6f); close(); moveTo(9f, 12f); lineTo(11.2f, 14.2f); lineTo(15.2f, 10f) }
    }

    /** Out-going: what goes to Claude. */
    val Outgoing: ImageVector by lazy { icon("Outgoing") { moveTo(5f, 19f); lineTo(19f, 5f); moveTo(10f, 5f); lineTo(19f, 5f); lineTo(19f, 14f) } }

    /** A coin: the cost. */
    val Coin: ImageVector by lazy {
        icon("Coin") {
            moveTo(3.5f, 12f); arcTo(8.5f, 8.5f, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 20.5f, y1 = 12f)
            arcTo(8.5f, 8.5f, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 3.5f, y1 = 12f); close()
            moveTo(14.5f, 9f); curveTo(14f, 8.2f, 13.1f, 7.8f, 12f, 7.8f); curveTo(10.5f, 7.8f, 9.5f, 8.6f, 9.5f, 9.7f); curveTo(9.5f, 12.4f, 14.5f, 11.2f, 14.5f, 14f)
            curveTo(14.5f, 15.2f, 13.4f, 16.1f, 12f, 16.1f); curveTo(10.8f, 16.1f, 9.8f, 15.6f, 9.4f, 14.8f); moveTo(12f, 6.3f); lineTo(12f, 7.8f); moveTo(12f, 16.1f); lineTo(12f, 17.7f)
        }
    }

    private fun icon(name: String, draw: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder("Themis.Chat.$name", 24.dp, 24.dp, 24f, 24f).path(
            fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = draw,
        ).build()

    private fun filled(name: String, draw: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder("Themis.Chat.$name", 24.dp, 24.dp, 24f, 24f).path(fill = SolidColor(Color.Black), pathBuilder = draw).build()
}
