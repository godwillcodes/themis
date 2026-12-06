package codes.godwill.themis.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import codes.godwill.themis.R

/**
 * Tabular, lining figures: every digit the same width and sitting on the baseline, so columns of
 * amounts line up and a count-up does not jitter. CSS syntax, which Android's
 * Paint.setFontFeatureSettings accepts. Space Grotesk carries both features (and "zero", left
 * off: a slashed zero reads as a code, not money).
 */
const val NUMERIC_FEATURES = "\"tnum\", \"lnum\""

/** The weights the app sets. Space Grotesk's wght axis runs from 300 to 700. */
private val Weights = listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)

/** A weight on the face's axis: anything above 700 is set at 700, anything below 300 at 300. */
internal fun axisWeight(w: FontWeight): Int = w.weight.coerceIn(300, 700)

/**
 * The app's one face: Space Grotesk by Florian Karsten, SIL OFL 1.1, the variable file shipped
 * byte for byte from google/fonts (licence in third_party/fonts/space-grotesk, hash pinned in
 * scripts/audit.py). Bundled, never downloaded: the offline build has no network, and a
 * downloadable font would ask Google Play services for it. Each weight is set on the wght axis.
 */
@OptIn(ExperimentalTextApi::class)
val ThemisFontFamily: FontFamily = FontFamily(
    Weights.map { w -> Font(R.font.space_grotesk, weight = w, variationSettings = FontVariation.Settings(FontVariation.weight(axisWeight(w)))) },
)

private fun style(family: FontFamily, size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0) = TextStyle(
    fontFamily = family,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.em,
    fontFeatureSettings = NUMERIC_FEATURES,
)

/**
 * An expressive version of Material 3's type scale (m3.material.io/styles/typography): display
 * and headline sizes a step heavier and tighter, titles in semibold, so the hierarchy reads at a
 * glance on the outer screen. Figures are tabular everywhere: times, counts and dates line up too.
 */
fun themisTypography(): Typography {
    val f = ThemisFontFamily
    return Typography(
        displayLarge = style(f, 57, 60, FontWeight.SemiBold, -0.03),
        displayMedium = style(f, 45, 50, FontWeight.SemiBold, -0.025),
        displaySmall = style(f, 36, 42, FontWeight.SemiBold, -0.02),
        headlineLarge = style(f, 32, 38, FontWeight.SemiBold, -0.02),
        headlineMedium = style(f, 28, 34, FontWeight.SemiBold, -0.015),
        headlineSmall = style(f, 24, 30, FontWeight.SemiBold, -0.01),
        titleLarge = style(f, 22, 28, FontWeight.SemiBold, -0.005),
        titleMedium = style(f, 16, 22, FontWeight.SemiBold),
        titleSmall = style(f, 14, 20, FontWeight.SemiBold),
        bodyLarge = style(f, 16, 24, FontWeight.Normal),
        bodyMedium = style(f, 14, 20, FontWeight.Normal, 0.005),
        bodySmall = style(f, 12, 16, FontWeight.Normal, 0.01),
        labelLarge = style(f, 14, 20, FontWeight.SemiBold, 0.005),
        labelMedium = style(f, 12, 16, FontWeight.SemiBold, 0.02),
        labelSmall = style(f, 11, 16, FontWeight.SemiBold, 0.03),
    )
}

/** The amount styles. Amounts are the most legible thing on any screen. */
@Immutable
data class AmountTypography(
    /** The one number at the top of a screen: the month's money out, a transaction's amount. */
    val hero: TextStyle,
    /** A figure in the month summary. */
    val figure: TextStyle,
    /** An amount at the end of a list row. */
    val row: TextStyle,
    /** A secondary amount: a fee, a day's total. */
    val small: TextStyle,
) {
    companion object {
        fun of(): AmountTypography {
            val f = ThemisFontFamily
            return AmountTypography(
                hero = style(f, 48, 54, FontWeight.SemiBold, -0.035),
                figure = style(f, 24, 30, FontWeight.SemiBold, -0.015),
                row = style(f, 16, 22, FontWeight.SemiBold),
                small = style(f, 14, 20, FontWeight.Medium),
            )
        }
    }
}

/** The app's type scale. */
val ThemisTypography: Typography by lazy { themisTypography() }

/** The amount styles, provided by ThemisTheme. */
val LocalAmountTypography = staticCompositionLocalOf { AmountTypography.of() }

/** The amount styles. */
object AmountStyles {
    val Hero: TextStyle @Composable @ReadOnlyComposable get() = LocalAmountTypography.current.hero
    val Figure: TextStyle @Composable @ReadOnlyComposable get() = LocalAmountTypography.current.figure
    val Row: TextStyle @Composable @ReadOnlyComposable get() = LocalAmountTypography.current.row
    val Small: TextStyle @Composable @ReadOnlyComposable get() = LocalAmountTypography.current.small
}
