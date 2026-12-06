package codes.godwill.themis.ui.screens

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.components.SectionHeader
import codes.godwill.themis.ui.model.Figure
import codes.godwill.themis.ui.preview.SampleData
import codes.godwill.themis.ui.preview.SampleMeaning
import codes.godwill.themis.ui.theme.Appearance
import codes.godwill.themis.ui.theme.LocalAppearance
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.Skin
import codes.godwill.themis.ui.theme.ThemeMode
import codes.godwill.themis.ui.theme.ThemisTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The money screens compose without crashing in every skin, light and dark, at normal and at the
 * largest text size, with made-up data; and the layout promises the screenshots can only show:
 * a section's trailing figure keeps its room, big amounts stay inside their page, the filter's way
 * out is a button.
 */
@RunWith(AndroidJUnit4::class)
// Real text measurement, so widths in the layout checks are a device's.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, sdk = [35])
class MoneyScreensTest {
    @get:Rule val compose = createEmptyComposeRule()

    private var last: ActivityController<ComponentActivity>? = null

    private fun show(skin: Skin = Skin.INK, dark: Boolean = false, fontScale: Float = 1f, reduced: Boolean = true, content: @Composable () -> Unit) {
        last?.pause()?.stop()?.destroy()
        RuntimeEnvironment.setQualifiers("w360dp-h800dp" + (if (dark) "-night" else "-notnight") + "-xxhdpi")
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().also { last = it }
        controller.get().setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalAppearance provides Appearance(mode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT, skin = skin),
                LocalReducedMotion provides reduced,
                LocalDensity provides Density(density.density, fontScale),
            ) {
                ThemisTheme { Surface(color = MaterialTheme.colorScheme.surface) { content() } }
            }
        }
        compose.waitForIdle()
    }

    private val looks = Skin.entries.flatMap { s -> listOf(false, true).flatMap { d -> listOf(1f, 2f).map { f -> Triple(s, d, f) } } }

    @Test fun `home composes in every skin, mode and text size`() = looks.forEach { (s, d, f) ->
        show(s, d, f) { MonthOverviewScreen(SampleData.overview, {}, {}, {}, {}, {}, {}) }
    }

    @Test fun `a filtered home and an empty home compose`() {
        show(Skin.BOLD, fontScale = 2f) { MonthOverviewScreen(SampleData.overview, {}, {}, {}, {}, {}, {}, filter = Figure.MONEY_IN) }
        show(Skin.NOIR, dark = true) { MonthOverviewScreen(SampleData.overview.copy(days = emptyList()), {}, {}, {}, {}, {}, {}) }
    }

    @Test fun `every sample detail composes in every skin, at both text sizes`() = looks.forEach { (s, d, f) ->
        SampleData.details.values.forEach { detail -> show(s, d, f) { TransactionDetailScreen(detail, {}, {}, onBack = {}) } }
    }

    @Test fun `insights and the entries behind a figure compose in every skin, at both text sizes`() = looks.forEach { (s, d, f) ->
        show(s, d, f) { InsightsScreen(SampleMeaning.insights, SampleMeaning.today, {}, {}, {}) }
        show(s, d, f) { InsightsScreen(SampleMeaning.emptyInsights, SampleMeaning.today, {}, {}, {}) }
    }

    @Test fun `a section's trailing figure keeps its room beside a long title at the largest text`() {
        val trailing = "KSh 1,234,567 spent"
        Skin.entries.forEach { skin ->
            show(skin, fontScale = 2f) { SectionHeader("Wednesday 25 November 2026, a long day", trailing = trailing) }
            val bounds = compose.onNodeWithText(trailing).getBoundsInRoot()
            val root = compose.onRoot().getBoundsInRoot()
            assertTrue("$skin: trailing squeezed to ${bounds.width} in $bounds, root $root", bounds.width > 40.dp)
            assertTrue("$skin: trailing past the edge", bounds.right <= root.right)
        }
    }

    @Test fun `the filter's way back to everything is a button`() {
        show { MonthOverviewScreen(SampleData.overview, {}, {}, {}, {}, {}, {}, filter = Figure.MONEY_OUT) }
        compose.onNodeWithText("Show everything").assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
    }
}
