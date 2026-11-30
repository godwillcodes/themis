package codes.godwill.themis.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * Tabular, lining figures: every digit the same width and sitting on the baseline, so columns of
 * amounts line up and a changing number does not jitter. CSS syntax, which Android's
 * Paint.setFontFeatureSettings accepts.
 */
const val NUMERIC_FEATURES = "\"tnum\", \"lnum\""

/**
 * The system sans (Roboto on Pixel). A bundled brand face would add a binary to the repository
 * for little gain; the hierarchy here comes from size and weight, not from the face.
 */
private val Sans = FontFamily.SansSerif

private fun style(size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0) = TextStyle(
    fontFamily = Sans,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.em,
    fontFeatureSettings = NUMERIC_FEATURES,
)

/**
 * Material 3's type scale (m3.material.io/styles/typography/type-scale-tokens), with figures
 * made tabular everywhere: times, counts and dates line up too, not only amounts.
 */
val ThemisTypography = Typography(
    displayLarge = style(57, 64, FontWeight.Normal, -0.004),
    displayMedium = style(45, 52, FontWeight.Normal),
    displaySmall = style(36, 44, FontWeight.Normal),
    headlineLarge = style(32, 40, FontWeight.Normal),
    headlineMedium = style(28, 36, FontWeight.Normal),
    headlineSmall = style(24, 32, FontWeight.Normal),
    titleLarge = style(22, 28, FontWeight.Medium),
    titleMedium = style(16, 24, FontWeight.Medium, 0.009),
    titleSmall = style(14, 20, FontWeight.Medium, 0.007),
    bodyLarge = style(16, 24, FontWeight.Normal, 0.031),
    bodyMedium = style(14, 20, FontWeight.Normal, 0.018),
    bodySmall = style(12, 16, FontWeight.Normal, 0.033),
    labelLarge = style(14, 20, FontWeight.Medium, 0.007),
    labelMedium = style(12, 16, FontWeight.Medium, 0.042),
    labelSmall = style(11, 16, FontWeight.Medium, 0.045),
)

/** Amount styles. Amounts are the most legible thing on any screen, so they sit a step heavier. */
object AmountStyles {
    /** The one number at the top of a screen: the month's money out, a transaction's amount. */
    val Hero = style(40, 48, FontWeight.SemiBold, -0.01)

    /** A figure in the month summary. */
    val Figure = style(22, 28, FontWeight.SemiBold)

    /** An amount at the end of a list row. */
    val Row = style(16, 24, FontWeight.SemiBold)

    /** A secondary amount: a fee, a day's total. */
    val Small = style(14, 20, FontWeight.Medium)
}
