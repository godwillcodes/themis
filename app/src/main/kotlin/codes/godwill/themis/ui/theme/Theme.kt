package codes.godwill.themis.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/** A [SemanticSwatch] as Compose colours. */
@Immutable
data class SemanticColor(val fg: Color, val container: Color, val onContainer: Color)

/** The money colours for the current theme. Never taken from dynamic colour. */
@Immutable
data class SemanticColors(private val byRole: Map<SemanticRole, SemanticColor>) {
    operator fun get(role: SemanticRole): SemanticColor = byRole.getValue(role)
    val moneyIn get() = get(SemanticRole.MONEY_IN)
    val moneyOut get() = get(SemanticRole.MONEY_OUT)
    val transfer get() = get(SemanticRole.TRANSFER)
    val fee get() = get(SemanticRole.FEE)
    val pending get() = get(SemanticRole.PENDING)
    val warning get() = get(SemanticRole.WARNING)

    companion object {
        fun of(palette: ThemePalette) = SemanticColors(
            palette.semantic.mapValues { (_, s) -> SemanticColor(Color(s.fg), Color(s.container), Color(s.onContainer)) },
        )
    }
}

internal fun SchemeTokens.toColorScheme(dark: Boolean): ColorScheme =
    if (dark) dark() else light()

private fun SchemeTokens.light(): ColorScheme =
    lightColorScheme(
        primary = Color(primary),
        onPrimary = Color(onPrimary),
        primaryContainer = Color(primaryContainer),
        onPrimaryContainer = Color(onPrimaryContainer),
        inversePrimary = Color(inversePrimary),
        secondary = Color(secondary),
        onSecondary = Color(onSecondary),
        secondaryContainer = Color(secondaryContainer),
        onSecondaryContainer = Color(onSecondaryContainer),
        tertiary = Color(tertiary),
        onTertiary = Color(onTertiary),
        tertiaryContainer = Color(tertiaryContainer),
        onTertiaryContainer = Color(onTertiaryContainer),
        surfaceVariant = Color(surfaceVariant),
        onSurfaceVariant = Color(onSurfaceVariant),
        inverseSurface = Color(inverseSurface),
        inverseOnSurface = Color(inverseOnSurface),
        error = Color(error),
        onError = Color(onError),
        errorContainer = Color(errorContainer),
        onErrorContainer = Color(onErrorContainer),
        outline = Color(outline),
        outlineVariant = Color(outlineVariant),
        surfaceBright = Color(surfaceBright),
        surfaceContainer = Color(surfaceContainer),
        surfaceContainerHigh = Color(surfaceContainerHigh),
        surfaceContainerHighest = Color(surfaceContainerHighest),
        surfaceContainerLow = Color(surfaceContainerLow),
        surfaceContainerLowest = Color(surfaceContainerLowest),
        surfaceDim = Color(surfaceDim),
        background = Color(surface),
        onBackground = Color(onSurface),
        surface = Color(surface),
        onSurface = Color(onSurface),
        surfaceTint = Color(primary),
        scrim = Color(0xFF000000),
    )

private fun SchemeTokens.dark(): ColorScheme =
    darkColorScheme(
        primary = Color(primary),
        onPrimary = Color(onPrimary),
        primaryContainer = Color(primaryContainer),
        onPrimaryContainer = Color(onPrimaryContainer),
        inversePrimary = Color(inversePrimary),
        secondary = Color(secondary),
        onSecondary = Color(onSecondary),
        secondaryContainer = Color(secondaryContainer),
        onSecondaryContainer = Color(onSecondaryContainer),
        tertiary = Color(tertiary),
        onTertiary = Color(onTertiary),
        tertiaryContainer = Color(tertiaryContainer),
        onTertiaryContainer = Color(onTertiaryContainer),
        surfaceVariant = Color(surfaceVariant),
        onSurfaceVariant = Color(onSurfaceVariant),
        inverseSurface = Color(inverseSurface),
        inverseOnSurface = Color(inverseOnSurface),
        error = Color(error),
        onError = Color(onError),
        errorContainer = Color(errorContainer),
        onErrorContainer = Color(onErrorContainer),
        outline = Color(outline),
        outlineVariant = Color(outlineVariant),
        surfaceBright = Color(surfaceBright),
        surfaceContainer = Color(surfaceContainer),
        surfaceContainerHigh = Color(surfaceContainerHigh),
        surfaceContainerHighest = Color(surfaceContainerHighest),
        surfaceContainerLow = Color(surfaceContainerLow),
        surfaceContainerLowest = Color(surfaceContainerLowest),
        surfaceDim = Color(surfaceDim),
        background = Color(surface),
        onBackground = Color(onSurface),
        surface = Color(surface),
        onSurface = Color(onSurface),
        surfaceTint = Color(primary),
        scrim = Color(0xFF000000),
    )

private val LocalSemanticColors = staticCompositionLocalOf { SemanticColors.of(ThemisPalette.Light) }

/**
 * The Themis theme.
 *
 * [dynamicColor] is off by default: wallpaper colours could make the brand blue look like the
 * transfer violet or the money-in green. When it is on, only the brand roles follow the
 * wallpaper; money colours always stay fixed, so their meaning never changes.
 */
@Composable
fun ThemisTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) ThemisPalette.Dark else ThemisPalette.Light
    val scheme = if (dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val context = LocalContext.current
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        palette.scheme.toColorScheme(darkTheme)
    }
    CompositionLocalProvider(LocalSemanticColors provides SemanticColors.of(palette)) {
        MaterialTheme(colorScheme = scheme, typography = ThemisTypography, shapes = ThemisShapes, content = content)
    }
}

/** Access to the Themis-only tokens, alongside [MaterialTheme]. */
object Themis {
    val semantic: SemanticColors
        @Composable @ReadOnlyComposable get() = LocalSemanticColors.current
}
