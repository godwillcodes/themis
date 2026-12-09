package codes.godwill.themis.ui.design

import android.app.UiModeManager
import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.ui.unit.dp
import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.ui.adaptive.Hinge
import codes.godwill.themis.ui.adaptive.ShellLayout
import codes.godwill.themis.ui.components.ChartMath
import codes.godwill.themis.ui.components.CountUp
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.theme.CategorySlot
import codes.godwill.themis.ui.theme.CategoryStyle
import codes.godwill.themis.ui.theme.MotionToken
import codes.godwill.themis.ui.theme.PaletteMix
import codes.godwill.themis.ui.theme.Skin
import codes.godwill.themis.ui.theme.ThemeMode
import codes.godwill.themis.ui.theme.ThemisPalette
import codes.godwill.themis.ui.theme.themisSpec
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The design system's pure parts: light or dark, motion, the count-up and chart arithmetic, the shell's layouts and category looks. */
class DesignSystemTest {

    @Test fun `light or dark follows the choice, and maps to the platform's app night mode`() {
        assertEquals(true, ThemeMode.SYSTEM.isDark(systemDark = true))
        assertEquals(false, ThemeMode.SYSTEM.isDark(systemDark = false))
        assertEquals(false, ThemeMode.LIGHT.isDark(systemDark = true))
        assertEquals(true, ThemeMode.DARK.isDark(systemDark = false))
        // AUTO clears the app's override (the platform maps it to UI_MODE_NIGHT_UNDEFINED): follow the phone.
        assertEquals(UiModeManager.MODE_NIGHT_AUTO, ThemeMode.SYSTEM.uiModeNight)
        assertEquals(UiModeManager.MODE_NIGHT_NO, ThemeMode.LIGHT.uiModeNight)
        assertEquals(UiModeManager.MODE_NIGHT_YES, ThemeMode.DARK.uiModeNight)
    }

    @Test fun `reduced motion snaps every motion token, otherwise they are springs`() {
        for (token in MotionToken.entries) {
            assertIs<SnapSpec<Float>>(themisSpec<Float>(token, reduced = true))
            assertIs<SpringSpec<Float>>(themisSpec<Float>(token, reduced = false))
        }
        // Effects never overshoot; spatial ones may.
        val effects = listOf(MotionToken.FAST_EFFECTS, MotionToken.EFFECTS, MotionToken.SLOW_EFFECTS)
        effects.forEach { assertEquals(1f, (themisSpec<Float>(it, false) as SpringSpec).dampingRatio) }
        assertTrue((themisSpec<Float>(MotionToken.FAST_SPATIAL, false) as SpringSpec).dampingRatio < 1f)
    }

    @Test fun `the theme crossfade starts and ends exactly on the two palettes`() {
        val a = ThemisPalette.of(Skin.INK, false)
        val b = ThemisPalette.of(Skin.NOIR, true)
        assertEquals(a, PaletteMix.palette(a, b, 0f))
        assertEquals(b, PaletteMix.palette(a, b, 1f))
        assertEquals(0xFF808080, PaletteMix.color(0xFF000000, 0xFFFFFFFF, 0.5f))
        val mid = PaletteMix.palette(a, b, 0.5f)
        assertTrue(mid.scheme.surface != a.scheme.surface && mid.scheme.surface != b.scheme.surface)
    }

    @Test fun `the count-up shows whole minor units and lands exactly on the amount`() {
        val target = UiMoney(4_825_037, "KES")
        assertEquals(UiMoney(0, "KES"), CountUp.frame(target, 0f))
        assertEquals(target, CountUp.frame(target, 1f))
        assertEquals(target, CountUp.frame(target, 1.2f))
        val mid = CountUp.frame(target, 0.5f)
        assertEquals(2_412_518, mid.minor)
        assertEquals("KES", mid.currency)
        // Huge amounts do not overflow.
        val huge = UiMoney(Long.MAX_VALUE / 2, "KES")
        assertTrue(CountUp.frame(huge, 0.9999f).minor in 0..huge.minor)
    }

    @Test fun `share of income is a rounded whole percentage, or nothing when nothing came in`() {
        assertEquals(57, CountUp.percent(UiMoney.ksh(48_250), UiMoney.ksh(85_000)))
        assertEquals(50, CountUp.percent(UiMoney(1), UiMoney(2)))
        assertEquals(33, CountUp.percent(UiMoney(1), UiMoney(3)))
        assertEquals(67, CountUp.percent(UiMoney(2), UiMoney(3)))
        assertNull(CountUp.percent(UiMoney.ksh(1), UiMoney.ZERO))
        assertNull(CountUp.percent(UiMoney(1, "USD"), UiMoney(1, "KES")))
        assertEquals(1000, CountUp.percent(UiMoney.ksh(1_000_000), UiMoney.ksh(1)), "above the cap")
        assertEquals(999, CountUp.percent(UiMoney.ksh(999), UiMoney.ksh(100)), "exactly the cap is shown as it is")
    }

    @Test fun `chart shares fill the ring exactly and bars are to scale`() {
        val amounts = listOf(UiMoney(1), UiMoney(1), UiMoney(1))
        val shares = ChartMath.shares(amounts)
        assertEquals(10_000, shares.sum())
        assertEquals(listOf(3334, 3333, 3333), shares)
        assertEquals(listOf(0, 0), ChartMath.shares(listOf(UiMoney.ZERO, UiMoney.ZERO)))
        assertEquals(listOf(10_000, 0), ChartMath.shares(listOf(UiMoney(5), UiMoney.ZERO)))
        assertEquals(listOf(10_000, 5_000, 0), ChartMath.toLargest(listOf(UiMoney(10), UiMoney(5), UiMoney(0))))
        assertEquals(46, ChartMath.percent(4_550))
        assertEquals(45, ChartMath.percent(4_549))
    }

    @Test fun `the shell picks its layout from the window and the fold`() {
        // Pixel 10 Pro Fold, outer screen.
        assertEquals(ShellLayout.Compact, ShellLayout.of(411.dp, 900.dp, null))
        // Inner screen, flat: rail, list and detail.
        val flat = ShellLayout.of(791.dp, 820.dp, null)
        assertIs<ShellLayout.TwoPane>(flat)
        assertEquals(ShellLayout.PaneGap, flat.gap)
        // Half open like a book: the hinge is the gap, and nothing crosses it.
        val book = ShellLayout.of(791.dp, 820.dp, Hinge(388.dp, 0.dp, 404.dp, 820.dp, vertical = true, separating = true, halfOpened = true))
        assertEquals(ShellLayout.TwoPane(listWidth = 388.dp - ShellLayout.RailWidth, gap = 16.dp, split = true), book)
        // Tabletop: top half, the hinge, bottom half.
        val table = ShellLayout.of(820.dp, 791.dp, Hinge(0.dp, 388.dp, 820.dp, 404.dp, vertical = false, separating = true, halfOpened = true))
        assertEquals(ShellLayout.Tabletop(topHeight = 388.dp, gap = 16.dp), table)
        // A flat horizontal fold is not tabletop.
        assertIs<ShellLayout.TwoPane>(ShellLayout.of(820.dp, 791.dp, Hinge(0.dp, 388.dp, 820.dp, 404.dp, vertical = false, separating = false, halfOpened = false)))
    }

    @Test fun `every category family has a look of its own, and unknown labels are shown neutral`() {
        val groups = CategoryTree.groups.map { it.id.value }.toSet()
        assertEquals(groups, CategoryStyle.knownGroups, "every top-level group has a colour and a glyph")
        assertEquals(CategorySlot.ORANGE, CategoryStyle.of("food.groceries").slot)
        assertEquals(CategorySlot.ORANGE, CategoryStyle.ofName("Groceries").slot)
        assertEquals(CategorySlot.BLUE, CategoryStyle.ofName("Transport").slot)
        assertEquals(CategorySlot.NEUTRAL, CategoryStyle.ofName("Something I typed").slot)
        assertEquals(CategorySlot.NEUTRAL, CategoryStyle.of(null).slot)
    }
}
