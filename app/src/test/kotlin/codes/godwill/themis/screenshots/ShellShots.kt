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
import codes.godwill.themis.ui.preview.SampleData
import codes.godwill.themis.ui.preview.sampleAppState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The app shell with made-up data on the Pixel 10 Pro Fold's two screens: outer light and dark,
 * inner (unfolded) light and dark with a transaction open, tabletop (half open on a horizontal
 * fold), and the outer screen at the largest font scale (2.0). Files under shell/.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, sdk = [35])
class ShellShots {
    @get:Rule val compose = createEmptyComposeRule()

    private val openKey = SampleData.rows.first().key

    @Composable
    private fun App(hinge: Hinge? = null, selectFirst: Boolean = false) {
        CompositionLocalProvider(LocalIgnoreWindowPosture provides true, LocalHingeOverride provides hinge) {
            ThemisAppContent(sampleAppState(), ThemisActions())
        }
    }

    @Test fun outerLight() = compose.shoot("shell/outer_light", Device.OUTER) { App() }

    @Test fun outerDark() = compose.shoot("shell/outer_dark", Device.OUTER, dark = true) { App() }

    @Test fun innerLight() = compose.shoot("shell/inner_light", Device.INNER) { App() }

    @Test fun innerDark() = compose.shoot("shell/inner_dark", Device.INNER, dark = true) { App() }

    @Test fun tabletop() = compose.shoot("shell/tabletop", Device.INNER) {
        App(Hinge(left = 0.dp, top = 402.dp, right = 791.dp, bottom = 418.dp, vertical = false, separating = true, halfOpened = true))
    }

    @Test fun outerLargestFont() = compose.shoot("shell/outer_font_2x", Device.OUTER, fontScale = 2f) { App() }
}
