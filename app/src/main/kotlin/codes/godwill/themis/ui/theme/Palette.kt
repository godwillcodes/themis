package codes.godwill.themis.ui.theme

/*
 * The Themis palette as plain ARGB numbers, with no Compose or Android dependency, so the
 * contrast test can check every pair on a plain JVM.
 *
 * Identity: "ink and stone". A deep ink blue for the brand (the colour of a ledger's ruled
 * lines), cool stone neutrals, and a muted bronze tertiary for the rare decorative accent (the
 * scales). Money colours are deliberately not the brand colour and not Material's error red, so
 * that a colour on screen always means one thing.
 */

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

data class ThemePalette(val scheme: SchemeTokens, val semantic: Map<SemanticRole, SemanticSwatch>) {
    fun swatch(role: SemanticRole): SemanticSwatch = semantic.getValue(role)
}

object ThemisPalette {

    val Light = ThemePalette(
        scheme = SchemeTokens(
            primary = 0xFF28578F,
            onPrimary = 0xFFFFFFFF,
            primaryContainer = 0xFFD4E3FF,
            onPrimaryContainer = 0xFF001C3A,
            secondary = 0xFF545F71,
            onSecondary = 0xFFFFFFFF,
            secondaryContainer = 0xFFD8E3F8,
            onSecondaryContainer = 0xFF111C2B,
            tertiary = 0xFF6F5B40,
            onTertiary = 0xFFFFFFFF,
            tertiaryContainer = 0xFFFADEBC,
            onTertiaryContainer = 0xFF271904,
            error = 0xFFBA1A1A,
            onError = 0xFFFFFFFF,
            errorContainer = 0xFFFFDAD6,
            onErrorContainer = 0xFF410002,
            surface = 0xFFF9F9FC,
            onSurface = 0xFF1A1C20,
            surfaceVariant = 0xFFDFE2EB,
            onSurfaceVariant = 0xFF43474E,
            outline = 0xFF73777F,
            outlineVariant = 0xFFC3C6CF,
            inverseSurface = 0xFF2F3035,
            inverseOnSurface = 0xFFF0F0F4,
            inversePrimary = 0xFFA5C8FF,
            surfaceDim = 0xFFD9D9DD,
            surfaceBright = 0xFFF9F9FC,
            surfaceContainerLowest = 0xFFFFFFFF,
            surfaceContainerLow = 0xFFF3F3F7,
            surfaceContainer = 0xFFEDEDF1,
            surfaceContainerHigh = 0xFFE8E8EB,
            surfaceContainerHighest = 0xFFE2E2E6,
        ),
        semantic = mapOf(
            SemanticRole.MONEY_IN to SemanticSwatch(0xFF006A46, 0xFFC4EED9, 0xFF002114),
            SemanticRole.MONEY_OUT to SemanticSwatch(0xFFA33B28, 0xFFFFDAD3, 0xFF3D0700),
            SemanticRole.TRANSFER to SemanticSwatch(0xFF5F4BA6, 0xFFE8DDFF, 0xFF1C0563),
            SemanticRole.FEE to SemanticSwatch(0xFF8E2F6C, 0xFFFFD8EC, 0xFF3A0029),
            SemanticRole.PENDING to SemanticSwatch(0xFF4F5E6E, 0xFFD5E3F5, 0xFF0B1D2D),
            SemanticRole.WARNING to SemanticSwatch(0xFF7F4D00, 0xFFFFDDB7, 0xFF2A1700),
        ),
    )

    val Dark = ThemePalette(
        scheme = SchemeTokens(
            primary = 0xFFA5C8FF,
            onPrimary = 0xFF00315F,
            primaryContainer = 0xFF0B4679,
            onPrimaryContainer = 0xFFD4E3FF,
            secondary = 0xFFBCC7DC,
            onSecondary = 0xFF273141,
            secondaryContainer = 0xFF3D4758,
            onSecondaryContainer = 0xFFD8E3F8,
            tertiary = 0xFFDDC29F,
            onTertiary = 0xFF3E2D15,
            tertiaryContainer = 0xFF56432A,
            onTertiaryContainer = 0xFFFADEBC,
            error = 0xFFFFB4AB,
            onError = 0xFF690005,
            errorContainer = 0xFF93000A,
            onErrorContainer = 0xFFFFDAD6,
            surface = 0xFF111318,
            onSurface = 0xFFE2E2E8,
            surfaceVariant = 0xFF43474E,
            onSurfaceVariant = 0xFFC3C6CF,
            outline = 0xFF8D9199,
            outlineVariant = 0xFF43474E,
            inverseSurface = 0xFFE2E2E8,
            inverseOnSurface = 0xFF2F3035,
            inversePrimary = 0xFF28578F,
            surfaceDim = 0xFF111318,
            surfaceBright = 0xFF37393E,
            surfaceContainerLowest = 0xFF0C0E13,
            surfaceContainerLow = 0xFF1A1C20,
            surfaceContainer = 0xFF1E2024,
            surfaceContainerHigh = 0xFF282A2F,
            surfaceContainerHighest = 0xFF33353A,
        ),
        semantic = mapOf(
            SemanticRole.MONEY_IN to SemanticSwatch(0xFF5FDBA6, 0xFF00513A, 0xFFB9F5D9),
            SemanticRole.MONEY_OUT to SemanticSwatch(0xFFFFB4A5, 0xFF842414, 0xFFFFDAD3),
            SemanticRole.TRANSFER to SemanticSwatch(0xFFCDBDFF, 0xFF47328D, 0xFFE8DDFF),
            SemanticRole.FEE to SemanticSwatch(0xFFFFAED9, 0xFF712054, 0xFFFFD8EC),
            SemanticRole.PENDING to SemanticSwatch(0xFFB7C7D9, 0xFF384858, 0xFFD5E3F5),
            SemanticRole.WARNING to SemanticSwatch(0xFFFFB95E, 0xFF613A00, 0xFFFFDDB7),
        ),
    )
}
