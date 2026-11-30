package codes.godwill.themis.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/** The 8 dp grid. Half steps exist only for tight icon-to-label gaps. */
object Spacing {
    val half = 4.dp
    val x1 = 8.dp
    val x1_5 = 12.dp
    val x2 = 16.dp
    val x3 = 24.dp
    val x4 = 32.dp
    val x5 = 40.dp
    val x6 = 48.dp

    /** Side margin of a screen on the outer display (Material 3 compact window: 16 dp). */
    val screenCompact = x2

    /** Side margin of a pane on the inner display (Material 3 medium and expanded: 24 dp). */
    val screenExpanded = x3

    /** Minimum touch target, from Material 3 and Android accessibility guidance. */
    val touchTarget = 48.dp

    /** Width at which a list and its detail sit side by side (Material 3 "medium" breakpoint). */
    val twoPaneMinWidth = 600.dp

    /** Readable line length cap for a single column on a wide screen. */
    val maxContentWidth = 640.dp
}

/** Material 3 shape scale (m3.material.io/styles/shape/corner-radius-scale). */
val ThemisShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

object ThemisShape {
    /** Treatment chips: a full pill, so they read as a status, not a button. */
    val pill = CircleShape

    /** Account badges: a squarer chip, so "how it was checked" never looks like a treatment. */
    val badge = RoundedCornerShape(6.dp)
}
