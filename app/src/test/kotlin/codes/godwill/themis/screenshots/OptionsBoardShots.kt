package codes.godwill.themis.screenshots

import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.theme.FontChoice
import codes.godwill.themis.ui.theme.Skin
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The options board for the owner: the same made-up month and transaction list in every face x
 * skin x mode, on the outer screen. Files: board/<face>_<skin>_<light|dark>_{home,list}.png.
 * `-Pthemis.board=quick` (or the system property themis.board) limits it to Geist, for iterating.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, sdk = [35])
class OptionsBoardShots {
    @get:Rule val compose = createEmptyComposeRule()

    private val fonts = if (System.getProperty("themis.board") == "quick") listOf(FontChoice.GEIST) else FontChoice.entries

    @Test fun home() = each("home") { BoardHome() }

    @Test fun list() = each("list") { BoardList() }

    private fun each(what: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        for (font in fonts) for (skin in Skin.entries) for (dark in listOf(false, true)) {
            val name = "board/${font.name.lowercase()}_${skin.name.lowercase()}_${if (dark) "dark" else "light"}_$what"
            compose.shoot(name, Device.OUTER, dark = dark, skin = skin, font = font, content = content)
        }
    }
}
