package codes.godwill.themis.ui.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * How a figure sits inside running text (the chat's answers): in the text's own ink, semibold, in
 * tabular numerals, on a faint wash of that same ink, with an underline that says it opens. Never
 * in red: in Themis red is the brand and money out is ink, so a red figure would read as an error.
 * A date is set quieter, in the muted ink with a dotted underline and no wash. Each skin keeps its
 * own corner: crisp on Ink, soft on Noir, a full pill on Bold. ContrastTest checks the wash.
 */
object InlineFigure {
    /** How much of the text colour the wash behind a figure takes, over the page. */
    fun washAlpha(skin: Skin, dark: Boolean): Float = when (skin) {
        Skin.INK -> if (dark) 0.14f else 0.07f
        Skin.NOIR -> if (dark) 0.13f else 0.07f
        Skin.BOLD -> if (dark) 0.17f else 0.10f
    }

    /** The wash's corner radius. */
    fun corner(skin: Skin): Dp = when (skin) {
        Skin.INK -> 4.dp
        Skin.NOIR -> 7.dp
        Skin.BOLD -> 100.dp
    }

    /** The "it opens" underline under a figure: the text colour at this alpha, over the wash. */
    const val UNDERLINE_ALPHA = 0.55f
}
