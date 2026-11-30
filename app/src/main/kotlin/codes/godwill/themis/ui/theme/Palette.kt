package codes.godwill.themis.ui.theme

/*
 * The Themis palette as plain ARGB numbers, with no Compose or Android dependency, so the
 * contrast test can check every pair on a plain JVM.
 *
 * Identity: one brand red (Airtel's, #E40000: the theme-color of airtelkenya.com and the red of
 * airtel.in; the colour only, never the name, logo or wordmark), warm ink and paper neutrals so
 * the red reads as confident rather than alarming, and a deep petrol tertiary for charts. Three
 * skins dress the same brand: Ink (paper and ink, red as the accent), Noir (near-black and glass,
 * a luminous red) and Bold (red-forward hero surfaces, plump shapes). Each has a light and a dark
 * version, and every pair below is checked by ContrastTest in all six.
 *
 * Money never wears the brand red. Money out is the text colour with a minus sign and an
 * out-arrow; money in is green; transfers violet; fees plum; pending slate; warnings amber. Error
 * is a crimson-rose, darker and cooler than the brand red, and always comes with an icon.
 */

/** The brand colours that never change with the skin. */
object BrandColors {
    /** The seed: Airtel red. White text on it is 4.89:1. */
    const val RED = 0xFFE40000

    /** The deep end of the red gradients. */
    const val RED_DEEP = 0xFF8E0000

    /** The launcher icon's and the splash's ink and paper. */
    const val INK = 0xFF1F1A17
    const val PAPER = 0xFFFCF8F4
}

/** One semantic colour family: text or icon on a surface, plus a tinted container and its content. */
data class SemanticSwatch(
    /** For text and icons drawn straight on any surface or surface container. */
    val fg: Long,
    /** A tinted fill for chips and badges. */
    val container: Long,
    /** Text and icons on [container]. */
    val onContainer: Long,
)

/** What a colour means. Each also has an icon and a label, so colour is never the only signal. */
enum class SemanticRole { MONEY_IN, MONEY_OUT, TRANSFER, FEE, PENDING, WARNING }

/** Every Material 3 colour role, for one theme. */
data class SchemeTokens(
    val primary: Long,
    val onPrimary: Long,
    val primaryContainer: Long,
    val onPrimaryContainer: Long,
    val secondary: Long,
    val onSecondary: Long,
    val secondaryContainer: Long,
    val onSecondaryContainer: Long,
    val tertiary: Long,
    val onTertiary: Long,
    val tertiaryContainer: Long,
    val onTertiaryContainer: Long,
    val error: Long,
    val onError: Long,
    val errorContainer: Long,
    val onErrorContainer: Long,
    val surface: Long,
    val onSurface: Long,
    val surfaceVariant: Long,
    val onSurfaceVariant: Long,
    val outline: Long,
    val outlineVariant: Long,
    val inverseSurface: Long,
    val inverseOnSurface: Long,
    val inversePrimary: Long,
    val surfaceDim: Long,
    val surfaceBright: Long,
    val surfaceContainerLowest: Long,
    val surfaceContainerLow: Long,
    val surfaceContainer: Long,
    val surfaceContainerHigh: Long,
    val surfaceContainerHighest: Long,
) {
    /** Every surface a semantic foreground may be drawn on. */
    val allSurfaces: List<Long>
        get() = listOf(
            surface, surfaceDim, surfaceBright, surfaceContainerLowest, surfaceContainerLow,
            surfaceContainer, surfaceContainerHigh, surfaceContainerHighest,
        )
}

/**
 * The "month at a glance" hero surface of a skin: a fill that runs from [container] to
 * [containerEnd], with [content] for the amount and labels (4.5:1 on both ends), [contentMuted]
 * for secondary words (also 4.5:1) and [accent] for marks and rings (3:1).
 */
data class HeroTokens(
    val container: Long,
    val containerEnd: Long,
    val content: Long,
    val contentMuted: Long,
    val accent: Long,
    /** The track under the accent's ring or bar (the accent is 3:1 on it too). */
    val track: Long,
    /** A soft glow behind the figure, drawn at low alpha; decorative only. */
    val glow: Long,
)

data class ThemePalette(
    val scheme: SchemeTokens,
    val semantic: Map<SemanticRole, SemanticSwatch>,
    /** Category colours by [CategorySlot] ordinal; each is 3:1 on every surface. */
    val categories: List<Long>,
    val hero: HeroTokens,
) {
    fun swatch(role: SemanticRole): SemanticSwatch = semantic.getValue(role)
    fun category(slot: CategorySlot): Long = categories[slot.ordinal]
}

/**
 * The categorical hues, one per spending family, ordered round the colour wheel so neighbours
 * in a chart never look alike. NEUTRAL is for "Other", cash and anything not in the tree.
 */
enum class CategorySlot { RED, ORANGE, GOLD, GREEN, TEAL, CYAN, BLUE, INDIGO, VIOLET, PINK, BROWN, NEUTRAL }

/** A look for the same brand. The owner picks one in Settings; Ink is the default. */
enum class Skin { INK, NOIR, BOLD }

private val SemanticLight = mapOf(
    SemanticRole.MONEY_IN to SemanticSwatch(0xFF006C4C, 0xFFC2F0DA, 0xFF002115),
    SemanticRole.TRANSFER to SemanticSwatch(0xFF5B47B8, 0xFFE6DEFF, 0xFF170065),
    SemanticRole.FEE to SemanticSwatch(0xFF8E2A73, 0xFFFFD7EE, 0xFF3A0030),
    SemanticRole.PENDING to SemanticSwatch(0xFF4B5B6B, 0xFFD4E4F6, 0xFF06192A),
    SemanticRole.WARNING to SemanticSwatch(0xFF875200, 0xFFFFDDB8, 0xFF2B1700),
)

private val SemanticDark = mapOf(
    SemanticRole.MONEY_IN to SemanticSwatch(0xFF5FDBA9, 0xFF005139, 0xFFC2F0DA),
    SemanticRole.TRANSFER to SemanticSwatch(0xFFC9BFFF, 0xFF43309E, 0xFFE6DEFF),
    SemanticRole.FEE to SemanticSwatch(0xFFFFADE0, 0xFF6F0F59, 0xFFFFD7EE),
    SemanticRole.PENDING to SemanticSwatch(0xFFB5C8DB, 0xFF344353, 0xFFD4E4F6),
    SemanticRole.WARNING to SemanticSwatch(0xFFFFB95C, 0xFF663D00, 0xFFFFDDB8),
)

/** Money out is the text colour: plain spending is most of the list and must not shout. */
private fun semanticFor(scheme: SchemeTokens, dark: Boolean): Map<SemanticRole, SemanticSwatch> =
    (if (dark) SemanticDark else SemanticLight) +
        (SemanticRole.MONEY_OUT to SemanticSwatch(scheme.onSurface, scheme.surfaceContainerHighest, scheme.onSurface))

private val CategoriesLight = listOf(
    0xFFC4372E, 0xFFC2501A, 0xFF9A6A00, 0xFF2E7D32, 0xFF00796B, 0xFF00838F,
    0xFF1565C0, 0xFF4E5AC8, 0xFF7B3FB4, 0xFFAD2F7A, 0xFF6D5D52, 0xFF5E6A73,
)
private val CategoriesDark = listOf(
    0xFFFF8A7A, 0xFFFF9E66, 0xFFE8B84A, 0xFF7FD18A, 0xFF4FD1BC, 0xFF56D2E0,
    0xFF7DB6FF, 0xFFA3AEFF, 0xFFCFA3FF, 0xFFFF9ACB, 0xFFC9B6A8, 0xFFAAB8C2,
)

private val InkLight = SchemeTokens(
    primary = 0xFFC00000, onPrimary = 0xFFFFFFFF, primaryContainer = 0xFFFFDAD4, onPrimaryContainer = 0xFF410000,
    secondary = 0xFF775650, onSecondary = 0xFFFFFFFF, secondaryContainer = 0xFFFBE3DD, onSecondaryContainer = 0xFF2C1511,
    tertiary = 0xFF1D5466, onTertiary = 0xFFFFFFFF, tertiaryContainer = 0xFFC2E8F7, onTertiaryContainer = 0xFF001F29,
    error = 0xFFA0174A, onError = 0xFFFFFFFF, errorContainer = 0xFFFFD9E0, onErrorContainer = 0xFF3F0018,
    surface = 0xFFFCF8F4, onSurface = 0xFF1F1A17, surfaceVariant = 0xFFF1E4DE, onSurfaceVariant = 0xFF55433E,
    outline = 0xFF857370, outlineVariant = 0xFFD8C2BC,
    inverseSurface = 0xFF352F2C, inverseOnSurface = 0xFFFAEEEA, inversePrimary = 0xFFFFB4A8,
    surfaceDim = 0xFFE2D8D3, surfaceBright = 0xFFFCF8F4, surfaceContainerLowest = 0xFFFFFFFF,
    surfaceContainerLow = 0xFFF7F1EC, surfaceContainer = 0xFFF2EBE6, surfaceContainerHigh = 0xFFECE5E0,
    surfaceContainerHighest = 0xFFE6DFDA,
)

private val InkDark = SchemeTokens(
    primary = 0xFFFF7466, onPrimary = 0xFF410000, primaryContainer = 0xFF93000A, onPrimaryContainer = 0xFFFFDAD4,
    secondary = 0xFFE7BDB5, onSecondary = 0xFF442925, secondaryContainer = 0xFF43302C, onSecondaryContainer = 0xFFFFDAD4,
    tertiary = 0xFF8DCFE6, onTertiary = 0xFF003544, tertiaryContainer = 0xFF004D61, onTertiaryContainer = 0xFFC2E8F7,
    error = 0xFFFFB0CC, onError = 0xFF5F0029, errorContainer = 0xFF85083D, onErrorContainer = 0xFFFFD9E0,
    surface = 0xFF151110, onSurface = 0xFFEDE0DC, surfaceVariant = 0xFF534340, onSurfaceVariant = 0xFFD8C2BC,
    outline = 0xFFA08C88, outlineVariant = 0xFF534340,
    inverseSurface = 0xFFEDE0DC, inverseOnSurface = 0xFF352F2C, inversePrimary = 0xFFC00000,
    surfaceDim = 0xFF151110, surfaceBright = 0xFF363030, surfaceContainerLowest = 0xFF100C0B,
    surfaceContainerLow = 0xFF1E1918, surfaceContainer = 0xFF221D1C, surfaceContainerHigh = 0xFF2D2726,
    surfaceContainerHighest = 0xFF383230,
)

private val NoirLight = InkLight.copy(
    primary = 0xFFC00000, secondary = 0xFF5E5553, secondaryContainer = 0xFFECE4E2, onSecondaryContainer = 0xFF1D1817,
    surface = 0xFFFAFAF9, onSurface = 0xFF111010, surfaceVariant = 0xFFE9E6E5, onSurfaceVariant = 0xFF4A4645,
    outline = 0xFF7C7775, outlineVariant = 0xFFD2CECC, inverseSurface = 0xFF1C1B1B, inverseOnSurface = 0xFFF4F3F2,
    surfaceDim = 0xFFDCDBDA, surfaceBright = 0xFFFAFAF9, surfaceContainerLowest = 0xFFFFFFFF,
    surfaceContainerLow = 0xFFF4F3F2, surfaceContainer = 0xFFEEEDEC, surfaceContainerHigh = 0xFFE8E7E6,
    surfaceContainerHighest = 0xFFE2E1E0,
)

private val NoirDark = InkDark.copy(
    primary = 0xFFFF6A5C, secondary = 0xFFD9C2BD, onSecondary = 0xFF3B2D2A, secondaryContainer = 0xFF3A2F2D,
    onSecondaryContainer = 0xFFF5DDD8,
    surface = 0xFF0C0B0B, onSurface = 0xFFF2EEEC, surfaceVariant = 0xFF3A3533, onSurfaceVariant = 0xFFC9C1BE,
    outline = 0xFF8E8683, outlineVariant = 0xFF3A3533, inverseSurface = 0xFFF2EEEC, inverseOnSurface = 0xFF1A1817,
    surfaceDim = 0xFF0C0B0B, surfaceBright = 0xFF2F2C2B, surfaceContainerLowest = 0xFF070606,
    surfaceContainerLow = 0xFF141212, surfaceContainer = 0xFF1A1817, surfaceContainerHigh = 0xFF242120,
    surfaceContainerHighest = 0xFF2E2B2A,
)

private val BoldLight = InkLight.copy(
    primary = 0xFFBD0000, secondaryContainer = 0xFFFFDAD4, onSecondaryContainer = 0xFF3B0906,
    surface = 0xFFFFF8F6, onSurface = 0xFF241917, surfaceVariant = 0xFFF5DDD8, onSurfaceVariant = 0xFF5A403C,
    outline = 0xFF8D706B, outlineVariant = 0xFFE2C4BE,
    surfaceDim = 0xFFEBD6D2, surfaceBright = 0xFFFFF8F6, surfaceContainerLowest = 0xFFFFFFFF,
    surfaceContainerLow = 0xFFFFF0ED, surfaceContainer = 0xFFFCE9E5, surfaceContainerHigh = 0xFFF7E3DF,
    surfaceContainerHighest = 0xFFF1DDD9,
)

private val BoldDark = InkDark.copy(
    primary = 0xFFFF8073, secondaryContainer = 0xFF4D2F2B, onSecondaryContainer = 0xFFFFDAD4,
    surface = 0xFF1A0F0E, onSurface = 0xFFF4DEDA, surfaceVariant = 0xFF55403C, onSurfaceVariant = 0xFFDCC0BB,
    outline = 0xFFA68A85, outlineVariant = 0xFF55403C, inverseSurface = 0xFFF4DEDA,
    surfaceDim = 0xFF1A0F0E, surfaceBright = 0xFF432F2C, surfaceContainerLowest = 0xFF140A09,
    surfaceContainerLow = 0xFF231715, surfaceContainer = 0xFF281B19, surfaceContainerHigh = 0xFF332523,
    surfaceContainerHighest = 0xFF3E302D,
)

private fun palette(scheme: SchemeTokens, dark: Boolean, hero: HeroTokens) =
    ThemePalette(scheme, semanticFor(scheme, dark), if (dark) CategoriesDark else CategoriesLight, hero)

object ThemisPalette {

    /** The palette of [skin] in light or dark. */
    fun of(skin: Skin, dark: Boolean): ThemePalette = when (skin) {
        Skin.INK -> if (dark) InkDarkPalette else InkLightPalette
        Skin.NOIR -> if (dark) NoirDarkPalette else NoirLightPalette
        Skin.BOLD -> if (dark) BoldDarkPalette else BoldLightPalette
    }

    /** Every skin in both modes, for the contrast test and the options board. */
    val all: List<Triple<Skin, Boolean, ThemePalette>>
        get() = Skin.entries.flatMap { s -> listOf(false, true).map { d -> Triple(s, d, of(s, d)) } }

    // Ink: a white card on paper, the amount in ink, the red as its one accent.
    private val InkLightPalette = palette(
        InkLight, dark = false,
        HeroTokens(0xFFFFFFFF, 0xFFFFFFFF, 0xFF1F1A17, 0xFF55433E, 0xFFC00000, 0xFFE6DFDA, BrandColors.RED),
    )
    private val InkDarkPalette = palette(
        InkDark, dark = true,
        HeroTokens(0xFF2D2726, 0xFF2D2726, 0xFFEDE0DC, 0xFFD8C2BC, 0xFFFF7466, 0xFF4A403E, BrandColors.RED),
    )

    // Noir: a black glass slab with a red ember glowing through, in both modes.
    private val NoirLightPalette = palette(
        NoirLight, dark = false,
        HeroTokens(0xFF111010, 0xFF2A0E0C, 0xFFFAFAF9, 0xFFCFC9C7, 0xFFFF6A5C, 0xFF3A3533, BrandColors.RED),
    )
    private val NoirDarkPalette = palette(
        NoirDark, dark = true,
        HeroTokens(0xFF1A1817, 0xFF2A1210, 0xFFF2EEEC, 0xFFC9C1BE, 0xFFFF6A5C, 0xFF3A3533, BrandColors.RED),
    )

    // Bold: the brand red itself, deepening to oxblood, with white type.
    private val BoldLightPalette = palette(
        BoldLight, dark = false,
        HeroTokens(BrandColors.RED, 0xFFA30000, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFFFFF, 0xFF7A0000, 0xFFFF6A4D),
    )
    private val BoldDarkPalette = palette(
        BoldDark, dark = true,
        HeroTokens(BrandColors.RED, BrandColors.RED_DEEP, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFFFFF, 0xFF6A0000, 0xFFFF6A4D),
    )

    /** The default skin's light palette (Ink). */
    val Light: ThemePalette get() = InkLightPalette

    /** The default skin's dark palette (Ink). */
    val Dark: ThemePalette get() = InkDarkPalette
}
