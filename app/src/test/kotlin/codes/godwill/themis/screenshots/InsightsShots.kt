package codes.godwill.themis.screenshots

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.adaptive.LocalIgnoreWindowPosture
import codes.godwill.themis.ui.model.InsightsUi
import codes.godwill.themis.ui.preview.SampleStory
import codes.godwill.themis.ui.screens.InsightsScreen
import codes.godwill.themis.ui.theme.Appearance
import codes.godwill.themis.ui.theme.LocalAppearance
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.Skin
import codes.godwill.themis.ui.theme.ThemeMode
import codes.godwill.themis.ui.theme.ThemisTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The insights story with made-up data (half a year, and a first week), drawn whole on a tall
 * canvas so every chart is in one picture: the outer screen in every skin, light and dark; the
 * unfolded inner screen (two columns beside the rail); the largest text; and a first week of use.
 * Files under insights/.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, sdk = [35])
class InsightsShots {
    @get:Rule val compose = createEmptyComposeRule()

    private fun shot(name: String, qualifiers: String, dark: Boolean = false, skin: Skin = Skin.INK, fontScale: Float = 1f, density: String = "-xhdpi", then: (() -> Unit)? = null, content: @Composable () -> Unit) {
        RuntimeEnvironment.setQualifiers(qualifiers + (if (dark) "-night" else "-notnight") + density)
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller.get().setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalAppearance provides Appearance(mode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT, skin = skin),
                LocalReducedMotion provides true,
                LocalDensity provides Density(density.density, fontScale),
                LocalIgnoreWindowPosture provides true,
            ) {
                ThemisTheme {
                    Surface(color = MaterialTheme.colorScheme.surface) { Box(Modifier.fillMaxSize()) { content() } }
                }
            }
        }
        compose.waitForIdle()
        then?.let { it(); compose.waitForIdle() }
        compose.onRoot().captureRoboImage("$SHOTS/insights/$name.png")
        controller.pause().stop().destroy()
    }

    @Composable
    private fun Screen(state: InsightsUi = SampleStory.insights) {
        InsightsScreen(state, SampleStory.today, {}, {}, {}, canGoBack = true, canGoForward = false, onLabelRest = {})
    }

    private val looks = Skin.entries.flatMap { s -> listOf(false, true).map { d -> s to d } }

    @Test fun outer() = looks.forEach { (skin, dark) ->
        shot("outer_${skin.name.lowercase()}_${if (dark) "dark" else "light"}", TALL_OUTER, dark, skin) { Screen() }
    }

    @Test fun inner() = listOf(Skin.INK to false, Skin.NOIR to true).forEach { (skin, dark) ->
        shot("inner_${skin.name.lowercase()}_${if (dark) "dark" else "light"}", TALL_INNER, dark, skin) {
            // The rail's width beside it, as on the unfolded screen.
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(88.dp).fillMaxHeight())
                Box(Modifier.fillMaxSize()) { Screen() }
            }
        }
    }

    /** The real shell on the unfolded screen: Insights takes both panes, in two columns beside the rail. */
    @Test fun innerShell() = shot("inner_shell_ink_light", "w791dp-h820dp-land", density = "-xxhdpi", then = {
        compose.onAllNodes(androidx.compose.ui.test.hasText("Insights") and androidx.compose.ui.test.hasClickAction()).onFirst().performClick()
    }) {
        CompositionLocalProvider(codes.godwill.themis.ui.adaptive.LocalHingeOverride provides null) {
            codes.godwill.themis.ui.ThemisAppContent(codes.godwill.themis.ui.preview.sampleAppState().copy(today = SampleStory.today, insights = codes.godwill.themis.ui.model.LoadState.Ready(SampleStory.insights)), codes.godwill.themis.ui.ThemisActions())
        }
    }

    @Test fun largestFont() = shot("font_2x_ink_light", TALL_OUTER_2X, fontScale = 2f, density = "-hdpi") { Screen() }

    @Test fun thin() = listOf(Skin.INK to false, Skin.BOLD to true).forEach { (skin, dark) ->
        shot("thin_${skin.name.lowercase()}_${if (dark) "dark" else "light"}", TALL_OUTER, dark, skin) { Screen(SampleStory.thin) }
    }

    /** The story with a refund in November: the money-in-and-out card says refunds count in what was left. */
    private val refunded: InsightsUi by lazy {
        val l = SampleStory.ledger
        val bought = l.entries.last { it.treatment == codes.godwill.themis.core.engine.Treatment.SPENDING && java.time.YearMonth.from(codes.godwill.themis.ui.format.TimeFormat.date(it.occurredAtMs)) == java.time.YearMonth.of(2026, 11) }
        val refund = codes.godwill.themis.ui.preview.SampleData.entry(
            9_000, bought.account, codes.godwill.themis.core.EventKind.MERCHANT_REFUND, codes.godwill.themis.core.engine.Treatment.REFUND,
            bought.amount.minorUnits / 100, codes.godwill.themis.ui.preview.SampleData.ms(2026, 11, 28, 10, 0), name = bought.counterpartyName, refundOf = bought.key,
        )
        SampleStory.ui(l.copy(entries = (l.entries + refund).sortedBy { it.occurredAtMs }))
    }

    @Test fun refunds() = listOf(Skin.INK to false, Skin.NOIR to true).forEach { (skin, dark) ->
        shot("refunds_${skin.name.lowercase()}_${if (dark) "dark" else "light"}", TALL_OUTER, dark, skin) { Screen(refunded) }
    }

    @Test fun refundsLargestFont() = shot("refunds_font_2x_ink_light", TALL_OUTER_2X, fontScale = 2f, density = "-hdpi") { Screen(refunded) }

    @Test fun firstScreenful() = shot("first_screen_ink_light", "w411dp-h900dp-port", density = "-xxhdpi") { Screen() }

    companion object {
        /** The outer screen's width, tall enough to hold the whole story in one picture. */
        const val TALL_OUTER = "w411dp-h7200dp-port"
        const val TALL_OUTER_2X = "w411dp-h13000dp-port"
        const val TALL_INNER = "w791dp-h4600dp-port"
    }
}
