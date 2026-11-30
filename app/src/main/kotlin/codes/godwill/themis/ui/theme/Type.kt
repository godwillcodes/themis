package codes.godwill.themis.ui.theme

import androidx.annotation.FontRes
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
 * Paint.setFontFeatureSettings accepts. Geist has no "lnum" feature because its only figures are
 * lining; asking for it there is harmless.
 */
const val NUMERIC_FEATURES = "\"tnum\", \"lnum\""

/**
 * The bundled faces, all SIL OFL 1.1, shipped byte for byte from google/fonts (licences in
 * third_party/fonts, hashes pinned in scripts/audit.py). Bundled, never downloaded: the offline
 * build has no network, and a downloadable font would ask Google Play services for it.
 */
enum class FontChoice(@FontRes val res: Int, val displayName: String) {
    /** Vercel's Geist: crisp, technical, very 2026. Light on disk (169 KB). */
    GEIST(R.font.geist, "Geist"),

    /**
     * Inter Tight: the closest free face to Neue Haas Grotesk Display (a commercial Monotype
     * family that would need a paid embedding licence): neo-grotesque shapes with display-tight
     * spacing. 582 KB.
     */
    INTER_TIGHT(R.font.inter_tight, "Inter Tight"),

    /** Google Sans Flex: Material 3 Expressive's own face, with a roundness axis. 3.9 MB. */
    GOOGLE_SANS_FLEX(R.font.google_sans_flex, "Google Sans Flex"),
    ;

    companion object {
        /**
         * The face the app ships with: one line to change once the owner has chosen. Geist is the
         * recommendation (see README, Brand).
         */
        val Default = GEIST
    }
}

private val Weights = listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)

/** The variable font as a family with each weight set on its wght axis. */
@OptIn(ExperimentalTextApi::class)
fun FontChoice.family(): FontFamily = FontFamily(
    Weights.map { w ->
        val settings = if (this == FontChoice.GOOGLE_SANS_FLEX) {
            // A touch of roundness: the expressive, friendly cut of the face.
            FontVariation.Settings(FontVariation.weight(w.weight), FontVariation.Setting("ROND", 40f))
        } else {
            FontVariation.Settings(FontVariation.weight(w.weight))
        }
        Font(res, weight = w, variationSettings = settings)
    },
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
fun typographyFor(font: FontChoice): Typography {
    val f = font.family()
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

/** The amount styles for one face. Amounts are the most legible thing on any screen. */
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
        fun of(font: FontChoice): AmountTypography {
            val f = font.family()
            return AmountTypography(
                hero = style(f, 48, 54, FontWeight.SemiBold, -0.035),
                figure = style(f, 24, 30, FontWeight.SemiBold, -0.015),
                row = style(f, 16, 22, FontWeight.SemiBold),
                small = style(f, 14, 20, FontWeight.Medium),
            )
        }
    }
}

/** The default face's type scale. */
val ThemisTypography: Typography by lazy { typographyFor(FontChoice.Default) }

/** The amount styles of the face in use, provided by ThemisTheme. */
val LocalAmountTypography = staticCompositionLocalOf { AmountTypography.of(FontChoice.Default) }

/** The amount styles of the face in use. */
object AmountStyles {
    val Hero: TextStyle @Composable @ReadOnlyComposable get() = LocalAmountTypography.current.hero
    val Figure: TextStyle @Composable @ReadOnlyComposable get() = LocalAmountTypography.current.figure
    val Row: TextStyle @Composable @ReadOnlyComposable get() = LocalAmountTypography.current.row
    val Small: TextStyle @Composable @ReadOnlyComposable get() = LocalAmountTypography.current.small
}
