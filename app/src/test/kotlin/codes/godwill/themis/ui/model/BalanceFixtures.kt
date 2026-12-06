package codes.godwill.themis.ui.model

import codes.godwill.themis.core.NAIROBI
import java.time.LocalDateTime

/**
 * The balance cards' made-up states, shared by the screenshots (BalanceCardsShots) and the test
 * that every card's shown lines add up (BalanceLinesTest). Hand-made, so each month is checked:
 * opening + In + Moved in - Out - Moved out - Fees = closing whenever the check says it adds up.
 */
object BalanceFixtures {
    val now: Long = LocalDateTime.of(2026, 11, 20, 18, 30).atZone(NAIROBI).toInstant().toEpochMilli()
    private const val MINUTE = 60_000L
    private const val DAY = 24 * 60 * MINUTE

    fun ksh(whole: Long, cents: Long = 0) = UiMoney(whole * 100 + cents)
    private fun net(open: UiMoney, close: UiMoney) = UiMoney(close.minor - open.minor)

    /** 5,490 + 2,000 in + 5,000 moved in from Absa - 7,890 out - 87.45 fees = 4,512.55. */
    private val airtelMonth = AccountMonthUi(
        opening = ksh(5_490), closing = ksh(4_512, 55), soFar = true, moneyIn = ksh(7_000), moneyOut = ksh(7_890), fees = ksh(87, 45),
        transfersIn = ksh(5_000), net = net(ksh(5_490), ksh(4_512, 55)), check = MonthCheck.ADDS_UP,
    )

    private val absaSilent = AccountBalanceUi(
        AccountUi.ABSA, entries = 14, month = AccountMonthUi(moneyIn = ksh(85_000), moneyOut = ksh(31_250)),
    )

    val empty = BalancesUi(listOf(AccountBalanceUi(AccountUi.AIRTEL_MONEY), AccountBalanceUi(AccountUi.ABSA)), nowMs = now)

    val printed = BalancesUi(
        listOf(
            AccountBalanceUi(
                AccountUi.AIRTEL_MONEY, ksh(4_512, 55), BalanceTrust.PRINTED, asOfMs = now - 12 * MINUTE, lastMessageAtMs = now - 12 * MINUTE,
                entries = 40, month = airtelMonth,
            ),
            absaSilent,
        ),
        nowMs = now,
    )

    /** Airtel: 5,490 + 2,000 + 5,000 - 6,922.55 - 1,500 moved out - 87.45 = 3,980. Absa: 52,000 - 3,700 = 48,300, not checked. */
    val derived = BalancesUi(
        listOf(
            AccountBalanceUi(
                AccountUi.AIRTEL_MONEY, ksh(3_980), BalanceTrust.WORKED_OUT, asOfMs = now - 3 * 60 * MINUTE, movementsSince = 2, entries = 40,
                month = airtelMonth.copy(
                    closing = ksh(3_980), moneyOut = ksh(8_422, 55), transfersOut = ksh(1_500), net = net(ksh(5_490), ksh(3_980)),
                ),
            ),
            AccountBalanceUi(
                AccountUi.ABSA, ksh(48_300), BalanceTrust.WORKED_OUT, ownerSet = true, asOfMs = now - DAY - 2 * 60 * MINUTE, movementsSince = 3, entries = 14,
                month = AccountMonthUi(
                    opening = ksh(52_000), openingWorkedBack = true, closing = ksh(48_300), moneyIn = ksh(0), moneyOut = ksh(3_700),
                    net = net(ksh(52_000), ksh(48_300)), check = MonthCheck.NOT_CHECKED,
                ),
            ),
        ),
        combined = CombinedBalanceUi(ksh(52_280), listOf(AccountUi.AIRTEL_MONEY to ksh(3_980), AccountUi.ABSA to ksh(48_300)), awaitingAlert = ksh(1_000)),
        nowMs = now,
    )

    /** 2,000 - 750 = 1,250. */
    val stale = BalancesUi(
        listOf(
            AccountBalanceUi(
                AccountUi.AIRTEL_MONEY, ksh(1_250), BalanceTrust.STALE, asOfMs = now - 9 * DAY, lastMessageAtMs = now - 9 * DAY, entries = 12,
                month = AccountMonthUi(opening = ksh(2_000), closing = ksh(1_250), moneyOut = ksh(750), net = net(ksh(2_000), ksh(1_250)), check = MonthCheck.ADDS_UP),
            ),
            absaSilent,
        ),
        nowMs = now,
    )

    /** 6,000 - 2,200 = 3,800 by the texts, but 3,000 printed: 800 left with no text. */
    val gap = BalancesUi(
        listOf(
            AccountBalanceUi(
                AccountUi.AIRTEL_MONEY, ksh(3_000), BalanceTrust.PRINTED, asOfMs = now - 40 * MINUTE, entries = 22,
                month = AccountMonthUi(
                    opening = ksh(6_000), closing = ksh(3_000), moneyIn = ksh(0), moneyOut = ksh(2_200), net = net(ksh(6_000), ksh(3_000)),
                    check = MonthCheck.GAP, gap = UiMoney(-ksh(800).minor),
                ),
            ),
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

    /**
     * Airtel: 5,490 + 2,000 + 5,000 moved in - 3,990.25 - 87.45 = 8,412.30.
     * Absa: 54,000 + 85,000 - 72,260 - 5,000 moved out = 61,740, not checked (Absa prints no balance).
     */
    val week = BalancesUi(
        listOf(
            AccountBalanceUi(
                AccountUi.AIRTEL_MONEY, ksh(8_412, 30), BalanceTrust.PRINTED, asOfMs = now - 2 * MINUTE, entries = 120,
                month = airtelMonth.copy(closing = ksh(8_412, 30), moneyOut = ksh(3_990, 25), net = net(ksh(5_490), ksh(8_412, 30))),
                trend = trend(8_412, 1_400).dropLast(1) + ksh(8_412, 30), vsMonthAgo = ksh(2_150),
            ),
            AccountBalanceUi(
                AccountUi.ABSA, ksh(61_740), BalanceTrust.WORKED_OUT, ownerSet = true, asOfMs = now - 5 * 60 * MINUTE, movementsSince = 9, entries = 60,
                month = AccountMonthUi(
                    opening = ksh(54_000), closing = ksh(61_740), moneyIn = ksh(85_000), moneyOut = ksh(77_260), transfersOut = ksh(5_000),
                    net = net(ksh(54_000), ksh(61_740)), check = MonthCheck.NOT_CHECKED,
                ),
                trend = List(8) { null } + trend(61_740, 9_000).drop(8), vsMonthAgo = UiMoney(-ksh(3_100).minor),
            ),
        ),
        combined = CombinedBalanceUi(ksh(70_152, 30), listOf(AccountUi.AIRTEL_MONEY to ksh(8_412, 30), AccountUi.ABSA to ksh(61_740)), inFlight = ksh(2_000)),
        nowMs = now,
    )

    /** Every state, by name, as the screenshots file them. */
    val states: List<Pair<String, BalancesUi>> = listOf(
        "empty" to empty, "printed" to printed, "derived" to derived, "stale" to stale, "gap" to gap, "week" to week,
    )
}
