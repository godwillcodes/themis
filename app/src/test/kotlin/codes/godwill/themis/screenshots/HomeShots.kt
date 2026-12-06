package codes.godwill.themis.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.ThemisActions
import codes.godwill.themis.ui.ThemisAppContent
import codes.godwill.themis.ui.adaptive.Hinge
import codes.godwill.themis.ui.adaptive.LocalHingeOverride
import codes.godwill.themis.ui.adaptive.LocalIgnoreWindowPosture
import codes.godwill.themis.ui.model.BalanceFixtures
import codes.godwill.themis.ui.preview.sampleAppState
import codes.godwill.themis.ui.theme.Skin
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Home as the app shows it: the account balance cards above the month, with made-up data, on
 * the outer screen (Ink light, Noir dark, the largest font), unfolded (Bold light) and tabletop.
 * Files under home/.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, sdk = [35])
class HomeShots {
    @get:Rule val compose = createEmptyComposeRule()

    @Composable
    private fun App(hinge: Hinge? = null) {
        CompositionLocalProvider(LocalIgnoreWindowPosture provides true, LocalHingeOverride provides hinge) {
            ThemisAppContent(sampleAppState().copy(balances = BalanceFixtures.week), ThemisActions())
        }
    }

    @Test fun outerInkLight() = compose.shoot("home/outer_ink_light", Device.OUTER) { App() }

    @Test fun outerNoirDark() = compose.shoot("home/outer_noir_dark", Device.OUTER, dark = true, skin = Skin.NOIR) { App() }

    @Test fun innerBoldLight() = compose.shoot("home/inner_bold_light", Device.INNER, skin = Skin.BOLD) { App() }

    @Test fun outerLargestFont() = compose.shoot("home/outer_font_2x", Device.OUTER, fontScale = 2f) { App() }

    @Test fun tabletop() = compose.shoot("home/tabletop", Device.INNER) {
        App(Hinge(left = 0.dp, top = 402.dp, right = 791.dp, bottom = 418.dp, vertical = false, separating = true, halfOpened = true))
    }
}
