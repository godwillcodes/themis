package codes.godwill.themis.ui.theme

import android.app.UiModeManager
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import kotlin.math.roundToInt

/** Light or dark: the owner's choice in Settings, "Follow my phone" by default. */
enum class ThemeMode {
    SYSTEM, LIGHT, DARK;

    /** Whether to draw dark, given whether the phone is in dark theme now. */
    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }

    /**
     * The value for UiModeManager.setApplicationNightMode (Android 12, API 31, and later), which
     * persists the choice for this app so the splash screen, the system bars and the recent-apps
     * preview match it. MODE_NIGHT_AUTO clears the app's override, so it follows the phone: the
     * platform maps it to Configuration.UI_MODE_NIGHT_UNDEFINED (UiModeManagerService,
     * android15-release).
     */
    val uiModeNight: Int
        get() = when (this) {
            SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
            LIGHT -> UiModeManager.MODE_NIGHT_NO
            DARK -> UiModeManager.MODE_NIGHT_YES
        }
}

/** Everything about how the app looks that the owner can choose. Holds nothing private. */
@Immutable
data class Appearance(
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val skin: Skin = Skin.INK,
    /** "Match my wallpaper" (dynamic colour). Off by default: the brand is the default. */
    val matchWallpaper: Boolean = false,
    /**
     * The typeface the owner picked in Appearance (saved with the rest of it); FontChoice.Default
     * until they choose another.
     */
    val font: FontChoice = FontChoice.Default,
)

/** The owner's appearance, provided at the root of the activity. */
val LocalAppearance = staticCompositionLocalOf { Appearance() }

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

/** The hero surface's colours. */
@Immutable
data class HeroColors(
    val container: Color,
    val containerEnd: Color,
    val content: Color,
    val contentMuted: Color,
    val accent: Color,
    val track: Color,
    val glow: Color,
)

/** Everything Themis adds to Material's theme, for the skin and mode in use. */
@Immutable
data class ThemisTokens(
    val skin: Skin,
    val dark: Boolean,
    val semantic: SemanticColors,
    val hero: HeroColors,
    val categories: List<Color>,
    val shapes: SkinShapes,
    val amounts: AmountTypography,
    /** Surfaces, depth, list treatment, headings, chart accents and backdrop of the skin ([SkinLook]). */
    val look: SkinLook,
) {
    fun category(slot: CategorySlot): Color = categories[slot.ordinal]
}

internal fun ThemePalette.tokens(skin: Skin, dark: Boolean, font: FontChoice) = ThemisTokens(
    skin = skin,
    dark = dark,
    semantic = SemanticColors.of(this),
    hero = with(hero) { HeroColors(Color(container), Color(containerEnd), Color(content), Color(contentMuted), Color(accent), Color(track), Color(glow)) },
    categories = categories.map(::Color),
    shapes = SkinShapes.of(skin),
    amounts = AmountTypography.of(font),
    look = SkinLook.of(skin, dark, scheme),
)

internal fun SchemeTokens.toColorScheme(dark: Boolean): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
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
}

/**
 * Mixes two palettes channel by channel in sRGB: [t] 0 is [from], 1 is [to]. Used for the theme
 * switch's crossfade, one animated fraction for every colour at once. Pure, so it is tested.
 */
object PaletteMix {
    fun color(from: Long, to: Long, t: Float): Long {
        if (t <= 0f) return from
        if (t >= 1f) return to
        fun ch(c: Long, shift: Int) = ((c shr shift) and 0xFF).toInt()
        fun mix(shift: Int) = (ch(from, shift) + (ch(to, shift) - ch(from, shift)) * t).roundToInt().coerceIn(0, 255).toLong()
        return (0xFFL shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    fun palette(from: ThemePalette, to: ThemePalette, t: Float): ThemePalette {
        if (t >= 1f) return to
        if (t <= 0f) return from
        fun c(a: Long, b: Long) = color(a, b, t)
        val a = from.scheme
        val b = to.scheme
        val scheme = SchemeTokens(
            c(a.primary, b.primary), c(a.onPrimary, b.onPrimary), c(a.primaryContainer, b.primaryContainer), c(a.onPrimaryContainer, b.onPrimaryContainer),
            c(a.secondary, b.secondary), c(a.onSecondary, b.onSecondary), c(a.secondaryContainer, b.secondaryContainer), c(a.onSecondaryContainer, b.onSecondaryContainer),
            c(a.tertiary, b.tertiary), c(a.onTertiary, b.onTertiary), c(a.tertiaryContainer, b.tertiaryContainer), c(a.onTertiaryContainer, b.onTertiaryContainer),
            c(a.error, b.error), c(a.onError, b.onError), c(a.errorContainer, b.errorContainer), c(a.onErrorContainer, b.onErrorContainer),
            c(a.surface, b.surface), c(a.onSurface, b.onSurface), c(a.surfaceVariant, b.surfaceVariant), c(a.onSurfaceVariant, b.onSurfaceVariant),
            c(a.outline, b.outline), c(a.outlineVariant, b.outlineVariant), c(a.inverseSurface, b.inverseSurface), c(a.inverseOnSurface, b.inverseOnSurface),
            c(a.inversePrimary, b.inversePrimary), c(a.surfaceDim, b.surfaceDim), c(a.surfaceBright, b.surfaceBright),
            c(a.surfaceContainerLowest, b.surfaceContainerLowest), c(a.surfaceContainerLow, b.surfaceContainerLow),
            c(a.surfaceContainer, b.surfaceContainer), c(a.surfaceContainerHigh, b.surfaceContainerHigh),
            c(a.surfaceContainerHighest, b.surfaceContainerHighest),
        )
        val semantic = to.semantic.mapValues { (role, s) ->
            val f = from.swatch(role)
            SemanticSwatch(c(f.fg, s.fg), c(f.container, s.container), c(f.onContainer, s.onContainer))
        }
        val hero = with(to.hero) {
            val h = from.hero
            HeroTokens(c(h.container, container), c(h.containerEnd, containerEnd), c(h.content, content), c(h.contentMuted, contentMuted), c(h.accent, accent), c(h.track, track), c(h.glow, glow))
        }
        return ThemePalette(scheme, semantic, from.categories.zip(to.categories, ::c), hero)
    }
}

private val LocalThemisTokens = staticCompositionLocalOf {
    ThemisPalette.Light.tokens(Skin.INK, dark = false, font = FontChoice.Default)
}

/**
 * The Themis theme.
 *
 * Defaults come from [LocalAppearance]: the owner's light or dark choice, skin and "Match my
 * wallpaper". With the wallpaper on, only Material's brand roles follow it; money, category and
 * hero colours always stay fixed, so their meaning never changes.
 *
 * A change of mode or skin crossfades every colour together over [Motion.THEME_MS] (one animated
 * fraction mixing the old palette into the new), or switches at once when motion is reduced.
 */
@Composable
fun ThemisTheme(
    darkTheme: Boolean = LocalAppearance.current.mode.isDark(isSystemInDarkTheme()),
    dynamicColor: Boolean = LocalAppearance.current.matchWallpaper,
    skin: Skin = LocalAppearance.current.skin,
    font: FontChoice = LocalAppearance.current.font,
    content: @Composable () -> Unit,
) {
    val reduced = LocalReducedMotion.current
    val target = ThemisPalette.of(skin, darkTheme)
    val palette = animatedPalette(target, reduced)
    val scheme = if (dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val context = LocalContext.current
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        palette.scheme.toColorScheme(darkTheme)
    }
    val tokens = remember(palette, skin, darkTheme, font) { palette.tokens(skin, darkTheme, font) }
    val typography = remember(font) { typographyFor(font) }
    CompositionLocalProvider(
        LocalThemisTokens provides tokens,
        LocalAmountTypography provides tokens.amounts,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            shapes = tokens.shapes.material,
            typography = typography,
            content = content,
        )
    }
}

/** The palette on screen: [target], reached by a crossfade from whatever was showing before. */
@Composable
private fun animatedPalette(target: ThemePalette, reduced: Boolean): ThemePalette {
    var ends by remember { mutableStateOf(target to target) }
    val progress = remember { Animatable(1f) }
    LaunchedEffect(target, reduced) {
        // Start from what is on screen now, so a switch in the middle of a switch does not jump.
        val showing = PaletteMix.palette(ends.first, ends.second, progress.value)
        ends = showing to target
        if (reduced || showing == target) {
            progress.snapTo(1f)
        } else {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(Motion.THEME_MS, easing = Motion.Standard))
        }
    }
    return PaletteMix.palette(ends.first, ends.second, progress.value)
}

/** Access to the Themis-only tokens, alongside [MaterialTheme]. */
object Themis {
    val semantic: SemanticColors
        @Composable @ReadOnlyComposable get() = LocalThemisTokens.current.semantic

    /** The skin's look beyond colour roles: surfaces, depth, lists, headings, charts, backdrop. */
    val look: SkinLook
        @Composable @ReadOnlyComposable get() = LocalThemisTokens.current.look

    /** The skin, mode, hero colours, category colours, corners and amount styles in use. */
    val tokens: ThemisTokens
        @Composable @ReadOnlyComposable get() = LocalThemisTokens.current
}
