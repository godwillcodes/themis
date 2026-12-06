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
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.model.AccountBalanceUi
import codes.godwill.themis.ui.model.AccountMonthUi
import codes.godwill.themis.ui.model.AccountUi
import codes.godwill.themis.ui.model.BalanceTrust
import codes.godwill.themis.ui.model.BalancesUi
import codes.godwill.themis.ui.model.CombinedBalanceUi
import codes.godwill.themis.ui.model.MonthCheck
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.screens.parts.AccountBalanceCards
import codes.godwill.themis.ui.theme.Skin
import java.time.LocalDateTime
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The balance cards in every state, made-up figures. Files under balances/. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, sdk = [35])
class BalanceCardsShots {
    @get:Rule val compose = createEmptyComposeRule()

    private val now = LocalDateTime.of(2026, 11, 20, 18, 30).atZone(NAIROBI).toInstant().toEpochMilli()
    private val minute = 60_000L
    private val day = 24 * 60 * minute
    private fun ksh(whole: Long, cents: Long = 0) = UiMoney(whole * 100 + cents)

    private val airtelMonth = AccountMonthUi(
        opening = ksh(5_490), closing = ksh(4_512, 55), soFar = true, moneyIn = ksh(7_000), moneyOut = ksh(7_890), fees = ksh(87, 45),
        transfersIn = ksh(5_000), net = UiMoney(ksh(4_512, 55).minor - ksh(5_490).minor), check = MonthCheck.ADDS_UP,
    )
    private val absaSilent = AccountBalanceUi(
        AccountUi.ABSA, entries = 14, month = AccountMonthUi(moneyIn = ksh(85_000), moneyOut = ksh(31_250)),
    )

    private val empty = BalancesUi(
        listOf(AccountBalanceUi(AccountUi.AIRTEL_MONEY), AccountBalanceUi(AccountUi.ABSA)), nowMs = now,
    )
    private val printed = BalancesUi(
        listOf(
            AccountBalanceUi(AccountUi.AIRTEL_MONEY, ksh(4_512, 55), BalanceTrust.PRINTED, asOfMs = now - 12 * minute, lastMessageAtMs = now - 12 * minute, entries = 40, month = airtelMonth),
            absaSilent,
        ),
        nowMs = now,
    )
    private val derived = BalancesUi(
        listOf(
            AccountBalanceUi(
                AccountUi.AIRTEL_MONEY, ksh(3_980), BalanceTrust.WORKED_OUT, asOfMs = now - 3 * 60 * minute, movementsSince = 2, entries = 40,
                month = airtelMonth.copy(closing = ksh(3_980), net = UiMoney(ksh(3_980).minor - ksh(5_490).minor)),
            ),
            AccountBalanceUi(
                AccountUi.ABSA, ksh(48_300), BalanceTrust.WORKED_OUT, ownerSet = true, asOfMs = now - day - 2 * 60 * minute, movementsSince = 3, entries = 14,
                month = AccountMonthUi(opening = ksh(52_000), openingWorkedBack = true, closing = ksh(48_300), moneyIn = ksh(0), moneyOut = ksh(3_700), net = UiMoney(-ksh(3_700).minor), check = MonthCheck.NOT_CHECKED),
            ),
        ),
        combined = CombinedBalanceUi(ksh(52_280), listOf(AccountUi.AIRTEL_MONEY to ksh(3_980), AccountUi.ABSA to ksh(48_300)), awaitingAlert = ksh(1_000)),
        nowMs = now,
    )
    private val stale = BalancesUi(
        listOf(
            AccountBalanceUi(AccountUi.AIRTEL_MONEY, ksh(1_250), BalanceTrust.STALE, asOfMs = now - 9 * day, lastMessageAtMs = now - 9 * day, entries = 12,
                month = AccountMonthUi(opening = ksh(2_000), closing = ksh(1_250), moneyOut = ksh(750), net = UiMoney(-ksh(750).minor), check = MonthCheck.ADDS_UP)),
            absaSilent,
        ),
        nowMs = now,
    )
    private val gap = BalancesUi(
        listOf(
            AccountBalanceUi(AccountUi.AIRTEL_MONEY, ksh(3_000), BalanceTrust.PRINTED, asOfMs = now - 40 * minute, entries = 22,
                month = AccountMonthUi(opening = ksh(6_000), closing = ksh(3_000), moneyIn = ksh(0), moneyOut = ksh(2_200), net = UiMoney(-ksh(3_000).minor), check = MonthCheck.GAP, gap = UiMoney(-ksh(800).minor))),
            absaSilent,
        ),
        nowMs = now,
    )

    /** Thirty days that wander up, with a dip around payday rent. */
    private fun trend(end: Long, swing: Long): List<UiMoney?> = (0 until 30).map { i ->
        val wobble = listOf(0, 3, -2, 5, 1, -4, 2, 6, -1, 3)[i % 10] * swing / 10
        val drift = (i - 29) * swing / 12
        UiMoney((end + drift + wobble) * 100)
    }

    private val week = BalancesUi(
        listOf(
            AccountBalanceUi(
                AccountUi.AIRTEL_MONEY, ksh(8_412, 30), BalanceTrust.PRINTED, asOfMs = now - 2 * minute, entries = 120,
                month = airtelMonth.copy(closing = ksh(8_412, 30), net = UiMoney(ksh(8_412, 30).minor - ksh(5_490).minor)),
                trend = trend(8_412, 1_400).dropLast(1) + ksh(8_412, 30), vsMonthAgo = ksh(2_150),
            ),
            AccountBalanceUi(
                AccountUi.ABSA, ksh(61_740), BalanceTrust.WORKED_OUT, ownerSet = true, asOfMs = now - 5 * 60 * minute, movementsSince = 9, entries = 60,
                month = AccountMonthUi(opening = ksh(54_000), closing = ksh(61_740), moneyIn = ksh(85_000), moneyOut = ksh(77_260), net = ksh(7_740), check = MonthCheck.NOT_CHECKED),
                trend = List(8) { null } + trend(61_740, 9_000).drop(8), vsMonthAgo = UiMoney(-ksh(3_100).minor),
            ),
        ),
        combined = CombinedBalanceUi(ksh(70_152, 30), listOf(AccountUi.AIRTEL_MONEY to ksh(8_412, 30), AccountUi.ABSA to ksh(61_740)), inFlight = ksh(2_000)),
        nowMs = now,
    )

    // Scrolls, as home does, so large text grows the cards past the screen rather than squeezing them.
    @Composable private fun Cards(model: BalancesUi) = Box(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
        AccountBalanceCards(model, onOpenAccount = {}, onSetBalance = { _, _ -> })
    }

    private fun shoot(name: String, model: BalancesUi, device: Device = Device.OUTER, dark: Boolean = false, skin: Skin = Skin.INK, fontScale: Float = 1f) =
        compose.shoot("balances/$name", device, dark = dark, skin = skin, fontScale = fontScale) { Cards(model) }

    private val states = listOf("empty" to empty, "printed" to printed, "derived" to derived, "stale" to stale, "gap" to gap, "week" to week)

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
