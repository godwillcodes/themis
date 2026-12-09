package codes.godwill.themis.screenshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.balances.BalanceQuestionReason
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.ThemisActions
import codes.godwill.themis.ui.ThemisAppContent
import codes.godwill.themis.ui.adaptive.LocalIgnoreWindowPosture
import codes.godwill.themis.ui.model.AccountUi
import codes.godwill.themis.ui.model.BalanceCheckUi
import codes.godwill.themis.ui.model.BalanceFixtures
import codes.godwill.themis.ui.model.Figure
import codes.godwill.themis.ui.model.IncomeSourceUi
import codes.godwill.themis.ui.model.IncomeSourcesUi
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.preview.SampleData
import codes.godwill.themis.ui.preview.sampleAppState
import codes.godwill.themis.ui.screens.MonthOverviewScreen
import codes.godwill.themis.ui.screens.TransactionDetailScreen
import codes.godwill.themis.ui.screens.parts.BalanceCheckCard
import codes.godwill.themis.ui.screens.parts.IncomeSourcesCard
import codes.godwill.themis.ui.theme.Skin
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The balance check on home, "Where your money came from" and the payer on a transaction, with
 * made-up figures: outer light and dark, Noir and Bold, unfolded, and the largest font. Files under engine/.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, sdk = [35])
class EngineShots {
    @get:Rule val compose = createEmptyComposeRule()

    private val absaCheck = BalanceCheckUi(AccountUi.ABSA, UiMoney.ksh(12_340), null, BalanceQuestionReason.CONFIRMATION_OLD)
    private val airtelCheck = BalanceCheckUi(AccountUi.AIRTEL_MONEY, UiMoney.ksh(4_575), null, BalanceQuestionReason.GAP_SINCE)

    /** A month with four payers and income no text names; the lines add up to KSh 486,200. */
    private val sources = IncomeSourcesUi(
        total = UiMoney.ksh(486_200),
        lines = listOf(
            IncomeSourceUi("SUNRISE SOLAR LTD", UiMoney.ksh(289_000), 1, listOf("a")),
            IncomeSourceUi("ACME LIMITED", UiMoney.ksh(184_000), 1, listOf("b")),
            IncomeSourceUi("JANE EXAMPLE", UiMoney.ksh(6_500), 3, listOf("c", "d", "e")),
            IncomeSourceUi(null, UiMoney.ksh(6_700), 2, listOf("f", "g")),
        ),
    )

    @Composable private fun Column(content: @Composable () -> Unit) =
        Box(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) { content() }

    @Composable private fun Check(c: BalanceCheckUi) = Column { BalanceCheckCard(c, onAnswer = {}, onSetBalance = { _, _ -> }) }

    @Composable private fun Sources() = Column { IncomeSourcesCard(sources) }

    @Composable private fun Home() = CompositionLocalProvider(LocalIgnoreWindowPosture provides true) {
        // The figure the Absa card shows, as the app would ask it.
        ThemisAppContent(sampleAppState().copy(balances = BalanceFixtures.week, balanceCheck = absaCheck.copy(amount = UiMoney.ksh(61_740))), ThemisActions())
    }

    @Test fun checkCard() {
        for (dark in listOf(false, true)) compose.shoot("engine/check_absa_outer_ink_${if (dark) "dark" else "light"}", dark = dark) { Check(absaCheck) }
        compose.shoot("engine/check_airtel_outer_noir_dark", dark = true, skin = Skin.NOIR) { Check(airtelCheck) }
        compose.shoot("engine/check_absa_outer_bold_light", skin = Skin.BOLD) { Check(absaCheck) }
        compose.shoot("engine/check_absa_outer_ink_light_font2x", fontScale = 2f) { Check(absaCheck) }
        compose.shoot("engine/check_absa_outer_ink_light_font1_3x", fontScale = 1.3f) { Check(absaCheck) }
    }

    @Test fun checkOnHome() {
        compose.shoot("engine/home_check_outer_ink_light") { Home() }
        compose.shoot("engine/home_check_outer_noir_dark", dark = true, skin = Skin.NOIR) { Home() }
        compose.shoot("engine/home_check_inner_ink_light", Device.INNER) { Home() }
        compose.shoot("engine/home_check_outer_ink_light_font2x", fontScale = 2f) { Home() }
    }

    @Test fun incomeSources() {
        for (dark in listOf(false, true)) compose.shoot("engine/income_outer_ink_${if (dark) "dark" else "light"}", dark = dark) { Sources() }
        compose.shoot("engine/income_outer_noir_dark", dark = true, skin = Skin.NOIR) { Sources() }
        compose.shoot("engine/income_outer_bold_light", skin = Skin.BOLD) { Sources() }
        compose.shoot("engine/income_inner_ink_light", Device.INNER) { Sources() }
        compose.shoot("engine/income_outer_ink_light_font2x", fontScale = 2f) { Sources() }
    }

    @Test fun moneyInOpened() {
        // The month's real mapping: the sample's one income, its payer, adding up to money in.
        compose.shoot("engine/home_money_in_outer_ink_light") {
            MonthOverviewScreen(SampleData.overview, {}, {}, {}, {}, {}, {}, filter = Figure.MONEY_IN)
        }
        compose.shoot("engine/home_money_in_outer_noir_dark", dark = true, skin = Skin.NOIR) {
            MonthOverviewScreen(SampleData.overview, {}, {}, {}, {}, {}, {}, filter = Figure.MONEY_IN)
        }
    }

    @Test fun payerOnDetail() {
        val income = SampleData.details.values.first { it.paidIn }
        compose.shoot("engine/detail_payer_outer_ink_light") { TransactionDetailScreen(income, {}, {}, onBack = {}) }
        compose.shoot("engine/detail_payer_outer_noir_dark", dark = true, skin = Skin.NOIR) { TransactionDetailScreen(income, {}, {}, onBack = {}) }
        compose.shoot("engine/detail_no_payer_outer_ink_light") { TransactionDetailScreen(income.copy(payer = null), {}, {}, onBack = {}) }
        compose.shoot("engine/detail_no_payer_outer_ink_light_font2x", fontScale = 2f) { TransactionDetailScreen(income.copy(payer = null), {}, {}, onBack = {}) }
    }
}
