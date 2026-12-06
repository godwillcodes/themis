package codes.godwill.themis.ui.theme

import androidx.compose.ui.text.font.FontWeight
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The one face's weights stay on its axis, and every style sets figures tabular and lining. */
class TypeTest {
    @Test fun `weights outside Space Grotesk's 300 to 700 axis are set at its ends`() {
        assertEquals(700, axisWeight(FontWeight.Black))
        assertEquals(700, axisWeight(FontWeight.ExtraBold))
        assertEquals(700, axisWeight(FontWeight.Bold))
        assertEquals(600, axisWeight(FontWeight.SemiBold))
        assertEquals(300, axisWeight(FontWeight.Thin))
    }

    @Test fun `every text and amount style sets tabular lining figures`() {
        val t = ThemisTypography
        val styles = listOf(
            t.displayLarge, t.displayMedium, t.displaySmall, t.headlineLarge, t.headlineMedium, t.headlineSmall,
            t.titleLarge, t.titleMedium, t.titleSmall, t.bodyLarge, t.bodyMedium, t.bodySmall, t.labelLarge, t.labelMedium, t.labelSmall,
        ) + AmountTypography.of().let { listOf(it.hero, it.figure, it.row, it.small) }
        for (s in styles) {
            assertEquals(NUMERIC_FEATURES, s.fontFeatureSettings)
            assertTrue(s.fontFamily === ThemisFontFamily)
        }
    }
}
