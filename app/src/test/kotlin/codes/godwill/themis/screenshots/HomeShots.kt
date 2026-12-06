package codes.godwill.themis.screenshots

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.ThemisActions
import codes.godwill.themis.ui.ThemisAppContent
import codes.godwill.themis.ui.adaptive.Hinge
import codes.godwill.themis.ui.adaptive.LocalHingeOverride
import codes.godwill.themis.ui.adaptive.LocalIgnoreWindowPosture
import codes.godwill.themis.ui.model.BalanceFixtures
import codes.godwill.themis.ui.model.DayMark
import codes.godwill.themis.ui.model.LoadState
import codes.godwill.themis.ui.model.PaceUi
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.model.UsefulUi
import codes.godwill.themis.ui.preview.SampleMeaning
import codes.godwill.themis.ui.preview.sampleAppState
import codes.godwill.themis.ui.theme.Appearance
import codes.godwill.themis.ui.theme.LocalAppearance
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.Skin
import codes.godwill.themis.ui.theme.ThemeMode
import codes.godwill.themis.ui.theme.ThemisTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/**
 * Home as the app shows it: the combined balance and the compact account cards above the month,
 * the pace under the hero, with made-up data, on the outer screen (Ink light, Noir dark, Bold
 * light, the largest font), unfolded (Bold light) and tabletop; and a compact card opened, as the
 * sheet on the outer screen and in the detail pane on the inner one. Files under home/.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, sdk = [35])
class HomeShots {
    @get:Rule val compose = createEmptyComposeRule()

    /** Day 3 of a payday cycle that began on 27 November (the sample's today is 29 November). */
    private val pace = PaceUi(
        payday = true, firstGuess = false, cycleStart = LocalDate.of(2026, 11, 27), nextPayday = LocalDate.of(2026, 12, 27),
        day = 3, cycleDays = 30, outSoFar = UiMoney.ksh(4_180), projected = null, previous = UiMoney.ksh(5_020),
        quietDays = 0, quietStreak = 0,
        days = List(30) { i -> if (i < 2) DayMark.SPENT else if (i == 2) DayMark.TODAY else DayMark.AHEAD },
        outFigureId = "p",
    )

    private fun state() = sampleAppState().copy(
        balances = BalanceFixtures.week,
        insights = LoadState.Ready(SampleMeaning.insights.copy(useful = UsefulUi(pace = pace))),
    )

    @Composable
    private fun App(hinge: Hinge? = null) {
        CompositionLocalProvider(LocalIgnoreWindowPosture provides true, LocalHingeOverride provides hinge) {
            ThemisAppContent(state(), ThemisActions())
        }
    }

    @Test fun outerInkLight() = compose.shoot("home/outer_ink_light", Device.OUTER) { App() }

    @Test fun outerNoirDark() = compose.shoot("home/outer_noir_dark", Device.OUTER, dark = true, skin = Skin.NOIR) { App() }

    @Test fun outerBoldLight() = compose.shoot("home/outer_bold_light", Device.OUTER, skin = Skin.BOLD) { App() }

    @Test fun innerBoldLight() = compose.shoot("home/inner_bold_light", Device.INNER, skin = Skin.BOLD) { App() }

    @Test fun outerLargestFont() = compose.shoot("home/outer_font_2x", Device.OUTER, fontScale = 2f) { App() }

    @Test fun tabletop() = compose.shoot("home/tabletop", Device.INNER) {
        App(Hinge(left = 0.dp, top = 402.dp, right = 791.dp, bottom = 418.dp, vertical = false, separating = true, halfOpened = true))
    }

    /** Home with [account]'s compact card tapped. The sheet is a window of its own, so the whole screen is captured. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun opened(name: String, device: Device, account: String, dark: Boolean = false, skin: Skin = Skin.INK, fontScale: Float = 1f) {
        RuntimeEnvironment.setQualifiers(device.qualifiers + (if (dark) "-night" else "-notnight") + "-xxhdpi")
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller.get().setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalAppearance provides Appearance(mode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT, skin = skin),
                LocalReducedMotion provides true,
                LocalDensity provides Density(density.density, fontScale),
            ) {
                ThemisTheme { Surface(color = MaterialTheme.colorScheme.surface) { App() } }
            }
        }
        compose.waitForIdle()
        compose.onAllNodesWithContentDescription("$account balance", substring = true)[0].performClick()
        compose.waitForIdle()
        if (device == Device.OUTER) captureScreenRoboImage("$SHOTS/$name.png") else compose.onRoot().captureRoboImage("$SHOTS/$name.png")
        controller.pause().stop().destroy()
    }

    @Test fun sheetInkLight() = opened("home/balance_sheet_ink_light", Device.OUTER, "Airtel Money")

    @Test fun sheetNoirDark() = opened("home/balance_sheet_noir_dark", Device.OUTER, "Absa", dark = true, skin = Skin.NOIR)

    @Test fun sheetLargestFont() = opened("home/balance_sheet_font_2x", Device.OUTER, "Airtel Money", fontScale = 2f)

    @Test fun innerOpened() = opened("home/inner_balance_detail", Device.INNER, "Absa", skin = Skin.BOLD)
}
