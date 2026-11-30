package codes.godwill.themis.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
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

    /** A first guess at the floating navigation bar's height, used until the shell has measured it. */
    val floatingBarClearance = 96.dp
}

/**
 * The corner language of a skin. Material 3 Expressive leans on bigger, softer corners for
 * containers that matter; each skin sets its own scale.
 */
@Immutable
data class SkinShapes(
    /** The hero "month at a glance" card. */
    val hero: Dp,
    /** Ordinary cards and tiles. */
    val card: Dp,
    /** A category tile or the avatar square of a row. */
    val tile: Dp,
    /** The floating navigation bar and sheets. */
    val bar: Dp,
) {
    val material: Shapes
        get() = Shapes(
            extraSmall = RoundedCornerShape(tile / 3),
            small = RoundedCornerShape(tile / 2),
            medium = RoundedCornerShape(tile),
            large = RoundedCornerShape(card),
            extraLarge = RoundedCornerShape(bar),
        )

    companion object {
        fun of(skin: Skin): SkinShapes = when (skin) {
            // Paper cards with soft, bookish corners.
            Skin.INK -> SkinShapes(hero = 28.dp, card = 20.dp, tile = 14.dp, bar = 28.dp)
            // Crisper slabs of glass.
            Skin.NOIR -> SkinShapes(hero = 24.dp, card = 16.dp, tile = 12.dp, bar = 24.dp)
            // Plump, expressive pebbles.
            Skin.BOLD -> SkinShapes(hero = 36.dp, card = 28.dp, tile = 18.dp, bar = 32.dp)
        }
    }
}

/** The default skin's Material shape scale. */
val ThemisShapes: Shapes get() = SkinShapes.of(Skin.INK).material

object ThemisShape {
    /** Treatment chips: a full pill, so they read as a status, not a button. */
    val pill = CircleShape

    /** Account badges: a squarer chip, so "how it was checked" never looks like a treatment. */
    val badge = RoundedCornerShape(6.dp)
}
