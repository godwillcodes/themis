package codes.godwill.themis.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * What lies behind a page: the skin's backdrop, drawn by `Modifier.skinBackdrop()`.
 * Decorative only; text never depends on it (every text colour is checked against the plain
 * surfaces the backdrop is made from).
 */
enum class Backdrop {
    /** Ink: paper. A faint, even grain and a warm wash at the top, like a printed page. */
    PAPER,

    /** Noir: black glass. Deep surface with slow red ember glows bleeding in from the edges. */
    EMBER,

    /** Bold: big soft shapes of the brand red floating behind the page. */
    BLOOM,
}

/** How a list of rows sits on the page: `Modifier.skinListItem()` draws it. */
enum class ListTreatment {
    /** Ink: flat rows separated by inset hairlines, as in a ledger. */
    HAIRLINE,

    /** Noir: rows grouped in one slab of glass, with faint inset dividers. */
    GLASS_GROUP,

    /** Bold: every row its own rounded pebble, with air between them. */
    PEBBLES,
}

/** How a section heading speaks: `SectionHeader` reads it. */
enum class HeaderTreatment {
    /** Ink: an editorial overline, small capitals with wide tracking over a hairline rule. */
    EDITORIAL,

    /** Noir: a quiet label led by a small ember dot. */
    EMBER_DOT,

    /** Bold: a big, heavy headline. */
    SHOUT,
}

/**
 * Everything a skin changes beyond colour roles and corners: surfaces, depth, list treatment,
 * headings, chart accents, chips, buttons and the page backdrop. Built from the skin's own
 * scheme by [of], so a theme switch crossfades it with everything else, and every colour here is
 * one of the scheme's checked colours (ContrastTest covers them), never a new unchecked one.
 *
 * Read it as `Themis.look`. Shared components (ThemisCard, SectionHeader, PageTopBar,
 * TransactionRow, the charts, chips, buttons, empty and error states) already follow it, so a
 * screen built from them changes with the skin without any code of its own.
 */
@Immutable
data class SkinLook(
    /** The page backdrop's kind. */
    val backdrop: Backdrop,
    /** The backdrop's base colour, top of the page. */
    val backdropTop: Color,
    /** The backdrop's base colour, bottom of the page (a vertical wash between the two). */
    val backdropBottom: Color,
    /** The backdrop's decoration (grain, ember glow, bloom), drawn at [backdropAccentAlpha]. */
    val backdropAccent: Color,
    val backdropAccentAlpha: Float,
    /** An ordinary card's fill (ThemisCard). */
    val card: Color,
    /** A card that should stand forward: the headline insight, the active banner. */
    val cardRaised: Color,
    /** The card's edge: a hairline (Ink), a glass rim (Noir) or none (Bold, transparent). */
    val cardBorder: Color,
    /** The card's shadow depth: none for paper and glass, a soft lift for Bold's pebbles. */
    val cardElevation: Dp,
    /** A light along the card's top edge: Noir's specular rim. Transparent elsewhere. */
    val cardSheen: Color,
    /** How rows sit in a list. */
    val list: ListTreatment,
    /** The fill under a grouped row (Noir) or a pebble (Bold); transparent for Ink. */
    val rowContainer: Color,
    /** The hairline between rows. */
    val divider: Color,
    /** Space between pebbles (Bold) or 0 dp. */
    val rowGap: Dp,
    /** How section headings speak. */
    val header: HeaderTreatment,
    /** A single-series chart's bars (week, hour, coverage, bar lists): 3:1 on [chartTrack] and on every surface. */
    val chartAccent: Color,
    /** The track behind a chart's bars. */
    val chartTrack: Color,
    /**
     * The one bar a chart highlights (the biggest day). Always differs from [chartAccent]: red among
     * ink (Ink), an ember among ash (Noir), ink among red (Bold).
     */
    val chartHighlight: Color,
    /** A chip's fill, content and edge (FigureChip, filters). */
    val chip: Color,
    val onChip: Color,
    val chipBorder: Color,
    /** The corner of a button (ThemisButton): crisp for Ink, softer for Noir, a full pill for Bold. */
    val buttonCorner: Dp,
    /** A bottom sheet's fill and its top corner. */
    val sheet: Color,
    val sheetCorner: Dp,
    /** The empty and error states' blob behind the glyph, and the glyph. */
    val illustration: Color,
    val onIllustration: Color,
) {
    companion object {
        /** The look of [skin] for the [scheme] in use (light or dark per [dark]). */
        fun of(skin: Skin, dark: Boolean, scheme: SchemeTokens): SkinLook {
            fun c(v: Long) = Color(v)
            val s = scheme
            return when (skin) {
                Skin.INK -> SkinLook(
                    backdrop = Backdrop.PAPER,
                    backdropTop = c(s.surfaceContainerLow),
                    backdropBottom = c(s.surface),
                    backdropAccent = c(s.onSurface),
                    backdropAccentAlpha = if (dark) 0.045f else 0.035f,
                    card = c(if (dark) s.surfaceContainerLow else s.surfaceContainerLowest),
                    cardRaised = c(if (dark) s.surfaceContainer else s.surfaceContainerLowest),
                    cardBorder = c(s.outlineVariant),
                    cardElevation = 0.dp,
                    cardSheen = Color.Transparent,
                    list = ListTreatment.HAIRLINE,
                    rowContainer = Color.Transparent,
                    divider = c(s.outlineVariant),
                    rowGap = 0.dp,
                    header = HeaderTreatment.EDITORIAL,
                    chartAccent = c(s.onSurface),
                    chartTrack = c(s.surfaceContainerHighest),
                    chartHighlight = c(s.primary),
                    chip = c(if (dark) s.surfaceContainerLow else s.surfaceContainerLowest),
                    onChip = c(s.onSurface),
                    chipBorder = c(s.outline),
                    buttonCorner = 10.dp,
                    sheet = c(if (dark) s.surfaceContainerLow else s.surfaceContainerLowest),
                    sheetCorner = 20.dp,
                    illustration = c(s.surfaceContainerHigh),
                    onIllustration = c(s.onSurface),
                )
                Skin.NOIR -> SkinLook(
                    backdrop = Backdrop.EMBER,
                    backdropTop = c(s.surface),
                    backdropBottom = c(s.surfaceContainerLowest),
                    backdropAccent = c(BrandColors.RED),
                    backdropAccentAlpha = if (dark) 0.22f else 0.08f,
                    card = c(s.surfaceContainer),
                    cardRaised = c(s.surfaceContainerHigh),
                    cardBorder = if (dark) Color.White.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.07f),
                    cardElevation = 0.dp,
                    cardSheen = Color.White.copy(alpha = if (dark) 0.06f else 0.5f),
                    list = ListTreatment.GLASS_GROUP,
                    rowContainer = c(s.surfaceContainer),
                    divider = if (dark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.06f),
                    rowGap = 0.dp,
                    header = HeaderTreatment.EMBER_DOT,
                    chartAccent = c(s.onSurfaceVariant),
                    chartTrack = c(s.surfaceContainerHighest),
                    chartHighlight = c(s.primary),
                    chip = c(s.surfaceContainerHigh),
                    onChip = c(s.onSurface),
                    chipBorder = if (dark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.1f),
                    buttonCorner = 14.dp,
                    sheet = c(s.surfaceContainer),
                    sheetCorner = 24.dp,
                    illustration = c(s.surfaceContainerHigh),
                    onIllustration = c(s.primary),
                )
                Skin.BOLD -> SkinLook(
                    backdrop = Backdrop.BLOOM,
                    backdropTop = c(s.surfaceContainerLow),
                    backdropBottom = c(s.surface),
                    backdropAccent = c(BrandColors.RED),
                    backdropAccentAlpha = if (dark) 0.16f else 0.07f,
                    card = c(s.surfaceContainerLow),
                    cardRaised = c(s.surfaceContainerHigh),
                    cardBorder = Color.Transparent,
                    cardElevation = if (dark) 0.dp else 2.dp,
                    cardSheen = Color.Transparent,
                    list = ListTreatment.PEBBLES,
                    rowContainer = c(s.surfaceContainerLow),
                    divider = Color.Transparent,
                    rowGap = 6.dp,
                    header = HeaderTreatment.SHOUT,
                    chartAccent = c(s.primary),
                    chartTrack = c(s.surfaceContainerHighest),
                    chartHighlight = c(s.onSurface),
                    chip = c(s.primaryContainer),
                    onChip = c(s.onPrimaryContainer),
                    chipBorder = Color.Transparent,
                    buttonCorner = 100.dp,
                    sheet = c(s.surfaceContainerLow),
                    sheetCorner = 32.dp,
                    illustration = c(s.primaryContainer),
                    onIllustration = c(s.onPrimaryContainer),
                )
            }
        }
    }
}
