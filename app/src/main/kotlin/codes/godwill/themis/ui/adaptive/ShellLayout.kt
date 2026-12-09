package codes.godwill.themis.ui.adaptive

import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A fold in window coordinates, in dp: from Jetpack WindowManager's FoldingFeature, through
 * material3-adaptive's Posture (currentWindowAdaptiveInfo().windowPosture.hingeList).
 */
@Immutable
data class Hinge(
    val left: Dp,
    val top: Dp,
    val right: Dp,
    val bottom: Dp,
    /** The fold runs top to bottom (a book), as on the inner screen of a Pixel Fold held normally. */
    val vertical: Boolean,
    /** Content cannot sensibly cross it: the phone is half open, or the hinge hides pixels. */
    val separating: Boolean,
    /** Half open (FoldingFeature.State.HALF_OPENED), so not flat. */
    val halfOpened: Boolean,
)

/** How the app shell is laid out for the window it has. */
@Immutable
sealed interface ShellLayout {
    /** One column with the floating bottom bar: the outer screen, or a narrow window. */
    data object Compact : ShellLayout

    /**
     * Navigation rail, then the list pane [listWidth] wide, a [gap], then the detail pane: the
     * inner screen. With a separating vertical hinge the gap is the hinge itself, so nothing
     * is drawn across the fold, and [split] is true: a page that would otherwise take both panes
     * keeps to the list pane instead.
     */
    data class TwoPane(val listWidth: Dp, val gap: Dp, val split: Boolean = false) : ShellLayout

    /**
     * Half open on a horizontal fold, standing like a laptop: the summary and charts on the top
     * half ([topHeight]), the hinge as a [gap], and the detail and controls on the bottom half.
     */
    data class Tabletop(val topHeight: Dp, val gap: Dp) : ShellLayout

    companion object {
        /** The navigation rail's width on the inner screen. */
        val RailWidth: Dp = 88.dp

        /** Material 3's medium window class starts here: list and detail side by side. */
        val TwoPaneMinWidth: Dp = 600.dp

        /** The gap between the two panes when no hinge sets it. */
        val PaneGap: Dp = 12.dp

        /**
         * The layout for a window [width] x [height] with an optional [hinge]. Pure, so every fold,
         * unfold and posture is tested on a plain JVM.
         */
        fun of(width: Dp, height: Dp, hinge: Hinge?): ShellLayout {
            if (hinge != null && !hinge.vertical && hinge.halfOpened && hinge.top > 160.dp && height - hinge.bottom > 160.dp) {
                return Tabletop(topHeight = hinge.top, gap = hinge.bottom - hinge.top)
            }
            if (width < TwoPaneMinWidth) return Compact
            if (hinge != null && hinge.vertical && hinge.separating && hinge.left > RailWidth + 240.dp && width - hinge.right > 240.dp) {
                return TwoPane(listWidth = hinge.left - RailWidth, gap = hinge.right - hinge.left, split = true)
            }
            // A flat inner screen: the list gets a readable measure, the detail the rest.
            val content = width - RailWidth - PaneGap
            val list = (content * 0.46f).coerceIn(320.dp, 480.dp)
            return TwoPane(listWidth = list, gap = PaneGap)
        }
    }
}

/** Previews and screenshot tests set a hinge here; null means "ask the window". */
val LocalHingeOverride = staticCompositionLocalOf<Hinge?> { null }

/** Set by previews and tests that have no real window posture; the shell then uses [LocalHingeOverride] only. */
val LocalIgnoreWindowPosture = staticCompositionLocalOf { false }

/** The first fold the window reports, in dp, or the override. */
@Composable
fun currentHinge(): Hinge? {
    LocalHingeOverride.current?.let { return it }
    if (LocalIgnoreWindowPosture.current) return null
    val posture = currentWindowAdaptiveInfo().windowPosture
    val info = posture.hingeList.firstOrNull() ?: return null
    val density = LocalDensity.current
    return with(density) {
        Hinge(
            left = info.bounds.left.toDp(),
            top = info.bounds.top.toDp(),
            right = info.bounds.right.toDp(),
            bottom = info.bounds.bottom.toDp(),
            vertical = info.isVertical,
            separating = info.isSeparating,
            halfOpened = !info.isFlat,
        )
    }
}
