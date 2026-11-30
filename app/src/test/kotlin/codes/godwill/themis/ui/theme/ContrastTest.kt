package codes.godwill.themis.ui.theme

import codes.godwill.themis.ui.components.icon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WCAG AA for every colour pair Themis draws, in both themes. Fails with the list of every pair
 * that falls short, so a palette change shows all its consequences at once.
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
            // The container must stand apart from the card it sits on (non-text contrast is not
            // required for a fill that also has text, but the outline variant must).
        }
        listOf(
            "onSurface" to s.onSurface, "onSurfaceVariant" to s.onSurfaceVariant, "primary" to s.primary,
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
        out += Pair("$theme outline on surface", s.outline, s.surface, Contrast.AA_NON_TEXT)
        out += Pair("$theme outline on surfaceContainerLow", s.outline, s.surfaceContainerLow, Contrast.AA_NON_TEXT)
        // The scale bars in the month summary are drawn on surfaceContainerHighest inside a
        // surfaceContainerLow card: the bar colour must stand out from its track.
        out += Pair("$theme money-in bar on track", p.swatch(SemanticRole.MONEY_IN).fg, s.surfaceContainerHighest, Contrast.AA_NON_TEXT)
        out += Pair("$theme money-out bar on track", p.swatch(SemanticRole.MONEY_OUT).fg, s.surfaceContainerHighest, Contrast.AA_NON_TEXT)
        // Insights charts and coverage bars: brand bars on the same track, the muted bar for
        // spending with no category, and the target tick on the coverage bar.
        out += Pair("$theme chart bar on track", s.primary, s.surfaceContainerHighest, Contrast.AA_NON_TEXT)
        out += Pair("$theme muted bar on track", s.outline, s.surfaceContainerHighest, Contrast.AA_NON_TEXT)
        out += Pair("$theme target tick on track", s.onSurfaceVariant, s.surfaceContainerHighest, Contrast.AA_NON_TEXT)
        out += Pair("$theme target tick on card", s.onSurfaceVariant, s.surfaceContainerLow, Contrast.AA_NON_TEXT)
        // The calm confirmation: a check on primary inside a primaryContainer panel.
        out += Pair("$theme check circle on primaryContainer", s.primary, s.primaryContainer, Contrast.AA_NON_TEXT)
        // The unlabelled chip's border (its text colour, onSurfaceVariant, checked above as text).
        surfaces.forEach { (bn, bg) -> out += Pair("$theme unlabelled border on $bn", s.onSurfaceVariant, bg, Contrast.AA_NON_TEXT) }
        return out
    }

    @Test fun `every pair passes WCAG AA in light and dark`() {
        val all = pairs("light", ThemisPalette.Light) + pairs("dark", ThemisPalette.Dark)
        val failures = all.filter { Contrast.ratio(it.fg, it.bg) < it.min }
            .map { "%s: %.2f < %.1f".format(it.name, Contrast.ratio(it.fg, it.bg), it.min) }
        assertTrue("Contrast failures:\n" + failures.joinToString("\n"), failures.isEmpty())
        assertTrue(all.size > 150)
    }

    @Test fun `the checker matches WCAG reference values`() {
        assertEquals(21.0, Contrast.ratio(0xFFFFFFFF, 0xFF000000), 0.001)
        assertEquals(1.0, Contrast.ratio(0xFF777777, 0xFF777777), 0.001)
        // #767676 on white is the classic smallest grey that passes AA: 4.54.
        assertEquals(4.54, Contrast.ratio(0xFF767676, 0xFFFFFFFF), 0.01)
        // Order does not matter.
        assertEquals(Contrast.ratio(0xFF28578F, 0xFFF9F9FC), Contrast.ratio(0xFFF9F9FC, 0xFF28578F), 1e-9)
    }

    @Test fun `every role has a swatch in both themes and no two roles share a colour`() {
        for (p in listOf(ThemisPalette.Light, ThemisPalette.Dark)) {
            assertEquals(SemanticRole.entries.toSet(), p.semantic.keys)
            val fgs = p.semantic.values.map { it.fg }
            assertEquals("Two semantic roles share a colour", fgs.size, fgs.toSet().size)
            // Money colours are never the brand colour or the error colour.
            assertTrue(p.scheme.primary !in fgs)
            assertTrue(p.scheme.error !in fgs)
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
    }
}
