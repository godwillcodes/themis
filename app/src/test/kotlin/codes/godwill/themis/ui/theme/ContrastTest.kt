package codes.godwill.themis.ui.theme

import codes.godwill.themis.ui.components.icon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import androidx.compose.ui.graphics.toArgb

/**
 * WCAG AA for every colour pair Themis draws, in every skin, light and dark. Fails with the list
 * of every pair that falls short, so a palette change shows all its consequences at once.
 */
class ContrastTest {

    private data class Pair(val name: String, val fg: Long, val bg: Long, val min: Double)

    private fun pairs(theme: String, p: ThemePalette): List<Pair> {
        val s = p.scheme
        val surfaces = listOf(
            "surface" to s.surface, "surfaceDim" to s.surfaceDim, "surfaceBright" to s.surfaceBright,
            "surfaceContainerLowest" to s.surfaceContainerLowest, "surfaceContainerLow" to s.surfaceContainerLow,
            "surfaceContainer" to s.surfaceContainer, "surfaceContainerHigh" to s.surfaceContainerHigh,
            "surfaceContainerHighest" to s.surfaceContainerHighest,
            // A selected list row.
            "secondaryContainer" to s.secondaryContainer,
        )
        val out = mutableListOf<Pair>()
        for (role in SemanticRole.entries) {
            val sw = p.swatch(role)
            surfaces.forEach { (n, bg) -> out += Pair("$theme $role fg on $n", sw.fg, bg, Contrast.AA_TEXT) }
            out += Pair("$theme $role onContainer on container", sw.onContainer, sw.container, Contrast.AA_TEXT)
        }
        listOf(
            "onSurface" to s.onSurface, "onSurfaceVariant" to s.onSurfaceVariant, "primary" to s.primary, "error" to s.error,
        ).forEach { (fn, fg) -> surfaces.forEach { (bn, bg) -> out += Pair("$theme $fn on $bn", fg, bg, Contrast.AA_TEXT) } }
        out += Pair("$theme onPrimary on primary", s.onPrimary, s.primary, Contrast.AA_TEXT)
        out += Pair("$theme onPrimaryContainer on primaryContainer", s.onPrimaryContainer, s.primaryContainer, Contrast.AA_TEXT)
        out += Pair("$theme onSecondary on secondary", s.onSecondary, s.secondary, Contrast.AA_TEXT)
        out += Pair("$theme onSecondaryContainer on secondaryContainer", s.onSecondaryContainer, s.secondaryContainer, Contrast.AA_TEXT)
        out += Pair("$theme onTertiary on tertiary", s.onTertiary, s.tertiary, Contrast.AA_TEXT)
        out += Pair("$theme onTertiaryContainer on tertiaryContainer", s.onTertiaryContainer, s.tertiaryContainer, Contrast.AA_TEXT)
        out += Pair("$theme onError on error", s.onError, s.error, Contrast.AA_TEXT)
        out += Pair("$theme onErrorContainer on errorContainer", s.onErrorContainer, s.errorContainer, Contrast.AA_TEXT)
        out += Pair("$theme inverseOnSurface on inverseSurface", s.inverseOnSurface, s.inverseSurface, Contrast.AA_TEXT)
        surfaces.forEach { (bn, bg) ->
            out += Pair("$theme outline on $bn", s.outline, bg, Contrast.AA_NON_TEXT)
            // Charts draw in the tertiary colour.
            out += Pair("$theme tertiary on $bn", s.tertiary, bg, Contrast.AA_NON_TEXT)
            // The unlabelled chip's border (its text colour, onSurfaceVariant, checked above as text).
            out += Pair("$theme unlabelled border on $bn", s.onSurfaceVariant, bg, Contrast.AA_NON_TEXT)
            // Category hues: chart arcs and bars, and the glyph in a tile, on any surface.
            p.categories.forEachIndexed { i, c -> out += Pair("$theme category ${CategorySlot.entries[i]} on $bn", c, bg, Contrast.AA_NON_TEXT) }
        }
        // The scale bars are drawn on surfaceContainerHighest: the bar colour must stand out from its track.
        out += Pair("$theme money-in bar on track", p.swatch(SemanticRole.MONEY_IN).fg, s.surfaceContainerHighest, Contrast.AA_NON_TEXT)
        out += Pair("$theme money-out bar on track", p.swatch(SemanticRole.MONEY_OUT).fg, s.surfaceContainerHighest, Contrast.AA_NON_TEXT)
        out += Pair("$theme chart bar on track", s.primary, s.surfaceContainerHighest, Contrast.AA_NON_TEXT)
        out += Pair("$theme muted bar on track", s.outline, s.surfaceContainerHighest, Contrast.AA_NON_TEXT)
        out += Pair("$theme target tick on track", s.onSurfaceVariant, s.surfaceContainerHighest, Contrast.AA_NON_TEXT)
        out += Pair("$theme target tick on card", s.onSurfaceVariant, s.surfaceContainerLow, Contrast.AA_NON_TEXT)
        // The calm confirmation: a check on primary inside a primaryContainer panel.
        out += Pair("$theme check circle on primaryContainer", s.primary, s.primaryContainer, Contrast.AA_NON_TEXT)
        // The hero card: every word on both ends of its fill, and its ring on the fill and the track.
        val h = p.hero
        for ((end, bg) in listOf("start" to h.container, "end" to h.containerEnd)) {
            out += Pair("$theme hero content on $end", h.content, bg, Contrast.AA_TEXT)
            out += Pair("$theme hero muted on $end", h.contentMuted, bg, Contrast.AA_TEXT)
            out += Pair("$theme hero accent on $end", h.accent, bg, Contrast.AA_NON_TEXT)
        }
        out += Pair("$theme hero accent on track", h.accent, h.track, Contrast.AA_NON_TEXT)
        // The hero's pills: words on the track colour.
        out += Pair("$theme hero content on pill", h.content, h.track, Contrast.AA_TEXT)
        out += Pair("$theme hero muted on pill", h.contentMuted, h.track, Contrast.AA_TEXT)
        // A category glyph on its own tinted tile (CATEGORY_TINT of the hue over the surface).
        p.categories.forEachIndexed { i, c ->
            val tile = PaletteMix.color(s.surface, c, codes.godwill.themis.ui.components.CATEGORY_TINT)
            out += Pair("$theme category ${CategorySlot.entries[i]} glyph on its tile", c, tile, Contrast.AA_NON_TEXT)
        }
        return out
    }

    private val everyTheme = ThemisPalette.all.map { (skin, dark, p) -> "${skin.name.lowercase()}-${if (dark) "dark" else "light"}" to p }

    @Test fun `every pair passes WCAG AA in every skin, light and dark`() {
        val all = everyTheme.flatMap { (name, p) -> pairs(name, p) }
        val failures = all.filter { Contrast.ratio(it.fg, it.bg) < it.min }
            .map { "%s: %.2f < %.1f".format(it.name, Contrast.ratio(it.fg, it.bg), it.min) }
        assertTrue("Contrast failures:\n" + failures.joinToString("\n"), failures.isEmpty())
        assertTrue(all.size > 6 * 250)
    }

    @Test fun `figures in the chat's answers - ink on their wash, the underline, the quieter dates`() {
        val failures = ThemisPalette.all.flatMap { (skin, dark, p) ->
            val s = p.scheme
            val name = "${skin.name.lowercase()}-${if (dark) "dark" else "light"}"
            // The chat's page and its cards: a figure's wash is drawn over either.
            listOf("surface" to s.surface, "surfaceContainerLow" to s.surfaceContainerLow).flatMap { (bn, page) ->
                val wash = PaletteMix.color(page, s.onSurface, InlineFigure.washAlpha(skin, dark))
                val underline = PaletteMix.color(wash, s.onSurface, InlineFigure.UNDERLINE_ALPHA)
                listOf(
                    Pair("$name figure on its wash over $bn", s.onSurface, wash, Contrast.AA_TEXT),
                    Pair("$name figure underline on its wash over $bn", underline, wash, Contrast.AA_NON_TEXT),
                    Pair("$name date on $bn", s.onSurfaceVariant, page, Contrast.AA_TEXT),
                )
            }
        }.filter { Contrast.ratio(it.fg, it.bg) < it.min }.map { "%s: %.2f < %.1f".format(it.name, Contrast.ratio(it.fg, it.bg), it.min) }
        assertTrue("Contrast failures:\n" + failures.joinToString("\n"), failures.isEmpty())
        // The wash is visible: it differs from the page in every skin.
        ThemisPalette.all.forEach { (skin, dark, p) ->
            assertNotEquals(p.scheme.surface, PaletteMix.color(p.scheme.surface, p.scheme.onSurface, InlineFigure.washAlpha(skin, dark)))
        }
    }

    @Test fun `every skin look pair passes - chart bars on their track, chips, illustrations`() {
        val failures = ThemisPalette.all.flatMap { (skin, dark, p) ->
            val look = SkinLook.of(skin, dark, p.scheme)
            fun v(c: androidx.compose.ui.graphics.Color) = c.toArgb().toLong() and 0xFFFFFFFFL
            val name = "${skin.name.lowercase()}-${if (dark) "dark" else "light"}"
            (listOf(
                Pair("$name chartAccent on chartTrack", v(look.chartAccent), v(look.chartTrack), Contrast.AA_NON_TEXT),
                Pair("$name chartHighlight on chartTrack", v(look.chartHighlight), v(look.chartTrack), Contrast.AA_NON_TEXT),
                Pair("$name chartAccent on card", v(look.chartAccent), v(look.card), Contrast.AA_NON_TEXT),
                Pair("$name chartHighlight on card", v(look.chartHighlight), v(look.card), Contrast.AA_NON_TEXT),
                Pair("$name chartAccent on cardRaised", v(look.chartAccent), v(look.cardRaised), Contrast.AA_NON_TEXT),
                Pair("$name chartHighlight on cardRaised", v(look.chartHighlight), v(look.cardRaised), Contrast.AA_NON_TEXT),
                Pair("$name onChip on chip", v(look.onChip), v(look.chip), Contrast.AA_TEXT),
                Pair("$name onIllustration on illustration", v(look.onIllustration), v(look.illustration), Contrast.AA_NON_TEXT),
            ) + run {
                // Text drawn straight on the backdrop (home's month, year and "Updated"): its two
                // gradient ends, each at the accent's full strength on top; and the rows' container,
                // which is clear in Ink and so is the backdrop.
                val s = p.scheme
                val accent = v(look.backdropAccent)
                val grounds = listOf(v(look.backdropTop), v(look.backdropBottom)).flatMap { listOf(it, PaletteMix.color(it, accent, look.backdropAccentAlpha)) }
                val row = look.rowContainer.let { if (it.alpha < 1f) grounds else listOf(v(it)) }
                grounds.flatMapIndexed { i, g ->
                    listOf(
                        Pair("$name onSurface on backdrop $i", s.onSurface, g, Contrast.AA_TEXT),
                        Pair("$name onSurfaceVariant on backdrop $i", s.onSurfaceVariant, g, Contrast.AA_TEXT),
                        Pair("$name primary on backdrop $i", s.primary, g, Contrast.AA_NON_TEXT),
                    )
                } + row.flatMapIndexed { i, g ->
                    listOf(
                        Pair("$name onSurface on row $i", s.onSurface, g, Contrast.AA_TEXT),
                        Pair("$name onSurfaceVariant on row $i", s.onSurfaceVariant, g, Contrast.AA_TEXT),
                    )
                }
            }).filter { Contrast.ratio(it.fg, it.bg) < it.min }.map { "%s: %.2f < %.1f".format(it.name, Contrast.ratio(it.fg, it.bg), it.min) }
        }
        assertTrue("Skin look contrast failures:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun `the insights charts - money in, fees, last month's line and the gridded axis read on every card and track`() {
        val failures = ThemisPalette.all.flatMap { (skin, dark, p) ->
            val look = SkinLook.of(skin, dark, p.scheme)
            fun v(c: androidx.compose.ui.graphics.Color) = c.toArgb().toLong() and 0xFFFFFFFFL
            val name = "${skin.name.lowercase()}-${if (dark) "dark" else "light"}"
            val grounds = listOf("card" to v(look.card), "cardRaised" to v(look.cardRaised), "chartTrack" to v(look.chartTrack))
            grounds.flatMap { (g, bg) ->
                listOf(
                    // Money in (the flow chart's in bars, a smaller mover) and fees (stacked on out).
                    Pair("$name moneyIn on $g", p.swatch(SemanticRole.MONEY_IN).fg, bg, Contrast.AA_NON_TEXT),
                    Pair("$name fee on $g", p.swatch(SemanticRole.FEE).fg, bg, Contrast.AA_NON_TEXT),
                    // Last month's dashed line, the "everything else" bar.
                    Pair("$name comparison (outline) on $g", p.scheme.outline, bg, Contrast.AA_NON_TEXT),
                    // Axis figures and direct labels.
                    Pair("$name chart label on $g", p.scheme.onSurfaceVariant, bg, Contrast.AA_TEXT),
                )
            } + (0..codes.godwill.themis.ui.model.HeatScale.LEVELS).map { level ->
                // The day number on every shade of the calendar, as the calendar draws it: its colour
                // laid over the cell at the colour's own opacity.
                val charts = codes.godwill.themis.ui.components.charts.HEAT_ALPHA
                val ground = if (level == 0) look.chartTrack else codes.godwill.themis.ui.components.charts.blend(look.chartTrack, look.chartAccent, charts[level])
                val ink = codes.godwill.themis.ui.components.charts.dayNumberColor(ground, future = false, label = androidx.compose.ui.graphics.Color(p.scheme.onSurfaceVariant))
                val seen = codes.godwill.themis.ui.components.charts.blend(ground, ink.copy(alpha = 1f), ink.alpha)
                Pair("$name day number on heat $level", v(seen), v(ground), Contrast.AA_TEXT)
            }
        }.filter { Contrast.ratio(it.fg, it.bg) < it.min }.map { "%s: %.2f < %.1f".format(it.name, Contrast.ratio(it.fg, it.bg), it.min) }
        assertTrue("Insights chart contrast failures:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun `a chart highlights exactly one bar, the first of the busiest`() {
        assertEquals(1, codes.godwill.themis.ui.components.busiestIndex(listOf(5L, 9L, 9L, 0L)))
        assertEquals(0, codes.godwill.themis.ui.components.busiestIndex(listOf(5L, 5L, 5L)))
        assertEquals(-1, codes.godwill.themis.ui.components.busiestIndex(listOf(0L, 0L, -3L)))
        assertEquals(-1, codes.godwill.themis.ui.components.busiestIndex(emptyList()))
    }

    @Test fun `the busiest bar always differs from the rest`() {
        for ((skin, dark, p) in ThemisPalette.all) {
            val look = SkinLook.of(skin, dark, p.scheme)
            assertNotEquals("$skin dark=$dark", look.chartAccent, look.chartHighlight)
        }
    }

    @Test fun `there are three skins, each light and dark`() {
        assertEquals(6, everyTheme.size)
        assertEquals(6, everyTheme.map { it.second }.toSet().size)
        assertEquals(ThemisPalette.Light, ThemisPalette.of(Skin.INK, dark = false))
        assertEquals(ThemisPalette.Dark, ThemisPalette.of(Skin.INK, dark = true))
    }

    @Test fun `the checker matches WCAG reference values`() {
        assertEquals(21.0, Contrast.ratio(0xFFFFFFFF, 0xFF000000), 0.001)
        assertEquals(1.0, Contrast.ratio(0xFF777777, 0xFF777777), 0.001)
        // #767676 on white is the classic smallest grey that passes AA: 4.54.
        assertEquals(4.54, Contrast.ratio(0xFF767676, 0xFFFFFFFF), 0.01)
        // Order does not matter.
        assertEquals(Contrast.ratio(0xFF28578F, 0xFFF9F9FC), Contrast.ratio(0xFFF9F9FC, 0xFF28578F), 1e-9)
        // The brand red takes white text at AA.
        assertTrue(Contrast.ratio(0xFFFFFFFF, BrandColors.RED) >= Contrast.AA_TEXT)
    }

    @Test fun `every role has a swatch, no two roles share a colour, and money never wears red`() {
        for ((name, p) in everyTheme) {
            assertEquals(name, SemanticRole.entries.toSet(), p.semantic.keys)
            val fgs = p.semantic.values.map { it.fg }
            assertEquals("Two semantic roles share a colour in $name", fgs.size, fgs.toSet().size)
            // Money colours are never the brand colour or the error colour.
            assertTrue(name, p.scheme.primary !in fgs && BrandColors.RED !in fgs)
            assertTrue(name, p.scheme.error !in fgs)
            // Money out is the plain text colour, never red.
            assertEquals(name, p.scheme.onSurface, p.swatch(SemanticRole.MONEY_OUT).fg)
            // Error is not the brand red: a different hue, and it always comes with an icon.
            assertNotEquals(name, p.scheme.error, p.scheme.primary)
            assertTrue(name, hueDistance(p.scheme.error, BrandColors.RED) >= 15.0)
        }
    }

    @Test fun `category hues are all different within a theme, apart from the neutral family`() {
        for ((name, p) in everyTheme) {
            assertEquals(name, CategorySlot.entries.size, p.categories.size)
            assertEquals(name, p.categories.size, p.categories.toSet().size)
        }
    }

    @Test fun `colour is never the only signal - every role has its own icon`() {
        val names = SemanticRole.entries.map { it.icon().name }
        assertEquals(names.size, names.toSet().size)
    }

    @Test fun `motion honours the animator scale`() {
        assertEquals(0, Motion.scaledDuration(200, 0f))
        assertEquals(200, Motion.scaledDuration(200, 1f))
        assertEquals(100, Motion.scaledDuration(200, 0.5f))
        assertEquals(200, Motion.scaledDuration(200, 10f))
        assertEquals(0, Motion.scaledDuration(200, Float.NaN))
        listOf(Motion.SHORT_MS, Motion.MEDIUM_MS, Motion.LONG_MS).forEach { assertTrue(it < 300) }
        assertTrue(Motion.isReduced(0f, animatorsEnabled = true))
        assertTrue(Motion.isReduced(1f, animatorsEnabled = false))
        assertTrue(!Motion.isReduced(1f, animatorsEnabled = true))
    }

    /** Hue difference in degrees (HSV), for telling two reds apart. */
    private fun hueDistance(a: Long, b: Long): Double {
        fun hue(c: Long): Double {
            val r = ((c shr 16) and 0xFF) / 255.0
            val g = ((c shr 8) and 0xFF) / 255.0
            val bl = (c and 0xFF) / 255.0
            val max = maxOf(r, g, bl)
            val min = minOf(r, g, bl)
            val d = max - min
            if (d == 0.0) return 0.0
            val h = when (max) {
                r -> ((g - bl) / d).mod(6.0)
                g -> (bl - r) / d + 2
                else -> (r - g) / d + 4
            }
            return h * 60
        }
        val d = kotlin.math.abs(hue(a) - hue(b))
        return minOf(d, 360 - d)
    }
}
