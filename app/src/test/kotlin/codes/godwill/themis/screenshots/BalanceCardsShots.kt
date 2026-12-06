package codes.godwill.themis.screenshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.model.BalanceFixtures
import codes.godwill.themis.ui.model.BalancesUi
import codes.godwill.themis.ui.screens.parts.AccountBalanceCards
import codes.godwill.themis.ui.theme.Skin
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The balance cards in every state, made-up figures (BalanceFixtures, each month checked to add up). Files under balances/. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, sdk = [35])
class BalanceCardsShots {
    @get:Rule val compose = createEmptyComposeRule()

    private val week = BalanceFixtures.week

    // Scrolls, as home does, so large text grows the cards past the screen rather than squeezing them.
    @Composable private fun Cards(model: BalancesUi) = Box(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
        AccountBalanceCards(model, onOpenAccount = {}, onSetBalance = { _, _ -> })
    }

    private fun shoot(name: String, model: BalancesUi, device: Device = Device.OUTER, dark: Boolean = false, skin: Skin = Skin.INK, fontScale: Float = 1f) =
        compose.shoot("balances/$name", device, dark = dark, skin = skin, fontScale = fontScale) { Cards(model) }

    private val states = BalanceFixtures.states

    @Test fun everyStateOuterInk() {
        for ((n, m) in states) for (dark in listOf(false, true)) shoot("${n}_outer_ink_${if (dark) "dark" else "light"}", m, dark = dark)
    }

    @Test fun everyStateOuterNoir() {
        for ((n, m) in states) for (dark in listOf(false, true)) shoot("${n}_outer_noir_${if (dark) "dark" else "light"}", m, dark = dark, skin = Skin.NOIR)
    }

    @Test fun bold() {
        for (dark in listOf(false, true)) shoot("week_outer_bold_${if (dark) "dark" else "light"}", week, dark = dark, skin = Skin.BOLD)
    }

    @Test fun inner() {
        for ((n, m) in states) for (dark in listOf(false, true)) shoot("${n}_inner_ink_${if (dark) "dark" else "light"}", m, Device.INNER, dark = dark)
        shoot("week_inner_noir_dark", week, Device.INNER, dark = true, skin = Skin.NOIR)
    }

    @Test fun largestFont() {
        for ((n, m) in states) shoot("${n}_outer_ink_light_font2x", m, fontScale = 2f)
        shoot("week_inner_ink_light_font2x", week, Device.INNER, fontScale = 2f)
    }
}
