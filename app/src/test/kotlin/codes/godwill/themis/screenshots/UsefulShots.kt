package codes.godwill.themis.screenshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.insights.FeeRoute
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.model.DayMark
import codes.godwill.themis.ui.model.DueSoonUi
import codes.godwill.themis.ui.model.FeeRouteUi
import codes.godwill.themis.ui.model.FeeRoutesUi
import codes.godwill.themis.ui.model.HeadsUpUi
import codes.godwill.themis.ui.model.PaceUi
import codes.godwill.themis.ui.model.TwiceUi
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.model.UsefulUi
import codes.godwill.themis.ui.screens.parts.UsefulCards
import codes.godwill.themis.ui.theme.Skin
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/** The "what to do with this month" cards with made-up data: outer light and dark, every skin, inner, largest text. Files under useful/. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, sdk = [35])
class UsefulShots {
    @get:Rule val compose = createEmptyComposeRule()

    private val today = LocalDate.of(2026, 12, 6)

    private val sample = UsefulUi(
        pace = PaceUi(
            payday = true, firstGuess = true, cycleStart = LocalDate.of(2026, 11, 27), nextPayday = LocalDate.of(2026, 12, 27),
            day = 10, cycleDays = 30, outSoFar = UiMoney.ksh(18_420), projected = UiMoney.ksh(55_260), previous = UiMoney.ksh(21_050),
            quietDays = 2, quietStreak = 1,
            days = List(30) { i ->
                when {
                    i == 9 -> DayMark.TODAY
                    i > 9 -> DayMark.AHEAD
                    i == 4 || i == 8 -> DayMark.QUIET
                    else -> DayMark.SPENT
                }
            },
            outFigureId = "p",
        ),
        comingUp = listOf(
            DueSoonUi("Netflix", false, UiMoney.ksh(1_100), LocalDate.of(2026, 12, 7), 1, "d1"),
            DueSoonUi("Jane Example", true, UiMoney.ksh(15_000), LocalDate.of(2026, 12, 11), 5, "d2"),
            DueSoonUi(null, false, UiMoney.ksh(2_500), LocalDate.of(2026, 12, 4), -2, "d3"),
        ),
        feeRoutes = FeeRoutesUi(
            UiMoney.ksh(1_294),
            listOf(
                FeeRouteUi(FeeRoute.SEND_TO_MPESA, UiMoney.ksh(1_105), 31, 32, "f1"),
                FeeRouteUi(FeeRoute.PAY_VIA_MPESA, UiMoney.ksh(144), 6, 17, "f2"),
                FeeRouteUi(FeeRoute.AIRTEL_PAYMENTS, UiMoney.ksh(45), 3, 6, "f3"),
                FeeRouteUi(FeeRoute.SEND_ON_AIRTEL, UiMoney.ZERO, 0, 2, "f4"),
            ),
        ),
        headsUp = HeadsUpUi(retriedOk = 3, notThrough = 1, twice = listOf(TwiceUi(UiMoney.ksh(1_250), "Example Cafe", 3, "t1"))),
    )

    @Composable
    private fun Cards(data: UsefulUi = sample) {
        Box(Modifier.verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 640.dp)) {
            UsefulCards(data, today, onOpenFigure = {})
        }
    }

    @Test fun outer() {
        compose.shoot("useful/outer_light", Device.OUTER) { Cards() }
        compose.shoot("useful/outer_dark", Device.OUTER, dark = true) { Cards() }
    }

    @Test fun skins() {
        for (skin in listOf(Skin.NOIR, Skin.BOLD)) for (dark in listOf(false, true)) {
            compose.shoot("useful/outer_${skin.name.lowercase()}_${if (dark) "dark" else "light"}", Device.OUTER, dark = dark, skin = skin) { Cards() }
        }
    }

    @Test fun inner() {
        compose.shoot("useful/inner_light", Device.INNER) { Cards() }
    }

    @Test fun largestFont() {
        compose.shoot("useful/outer_font200", Device.OUTER, fontScale = 2f) { Cards() }
    }

    @Test fun lowerCards() {
        val lower = sample.copy(pace = null, comingUp = emptyList())
        compose.shoot("useful/lower_light", Device.OUTER) { Cards(lower) }
        compose.shoot("useful/lower_dark", Device.OUTER, dark = true) { Cards(lower) }
        compose.shoot("useful/lower_font200", Device.OUTER, fontScale = 2f) { Cards(lower) }
    }

    @Test fun earlyAndCalm() {
        val calm = UsefulUi(
            pace = sample.pace!!.copy(payday = false, firstGuess = false, nextPayday = null, day = 4, cycleDays = 31, projected = null, previous = null,
                quietDays = 0, quietStreak = 0, days = List(31) { i -> if (i < 2) DayMark.UNKNOWN else if (i < 3) DayMark.SPENT else if (i == 3) DayMark.TODAY else DayMark.AHEAD }),
            feeRoutes = FeeRoutesUi(UiMoney.ZERO, listOf(FeeRouteUi(FeeRoute.SEND_ON_AIRTEL, UiMoney.ZERO, 0, 3, "f"))),
        )
        compose.shoot("useful/early_light", Device.OUTER) { Cards(calm) }
        val due = sample.copy(pace = sample.pace!!.copy(nextPayday = today, day = 31, cycleDays = 31, days = List(31) { i -> if (i == 30) DayMark.TODAY else DayMark.SPENT }))
        compose.shoot("useful/payday_due_dark", Device.OUTER, dark = true) { Cards(due) }
    }

    /** The insights screen as the app shows it, scrolled to where coming up, fee routes and worth a look sit, under the headline. */
    @Composable
    private fun Insights() {
        val insights = codes.godwill.themis.ui.preview.SampleMeaning.insights.copy(month = java.time.YearMonth.from(today), useful = sample)
        val first = 2 + maxOf(insights.headline.size, 1)
        codes.godwill.themis.ui.screens.InsightsScreen(
            insights, today, onOpenFigure = {}, onPreviousMonth = {}, onNextMonth = {},
            listState = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = first),
        )
    }

    @Test fun onTheInsightsScreen() {
        compose.shoot("useful/insights_ink_light", Device.OUTER) { Insights() }
        compose.shoot("useful/insights_noir_dark", Device.OUTER, dark = true, skin = Skin.NOIR) { Insights() }
        compose.shoot("useful/insights_bold_light", Device.OUTER, skin = Skin.BOLD) { Insights() }
        compose.shoot("useful/insights_font_2x", Device.OUTER, fontScale = 2f) { Insights() }
    }
}
