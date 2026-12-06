package codes.godwill.themis.ui.model

import codes.godwill.themis.ui.screens.parts.parseBalance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** The balance cards' model: amounts the owner types, and no figure in a log line. Synthetic values only. */
class BalancesUiTest {

    @Test
    fun `a typed balance reads with or without the currency and grouping`() {
        assertEquals(UiMoney(12_500_00), parseBalance("12,500"))
        assertEquals(UiMoney(12_500_50), parseBalance("KSh 12500.50"))
        assertEquals(UiMoney(0), parseBalance("0"))
        assertEquals(UiMoney(3_000_00), parseBalance("ksh 3,000"))
        assertEquals(UiMoney(-1_200_00), parseBalance("-1,200"))
    }

    @Test
    fun `anything that is not an amount is refused rather than guessed`() {
        assertNull(parseBalance(""))
        assertNull(parseBalance("abc"))
        assertNull(parseBalance("-"))
        assertNull(parseBalance("12,50,0"))
        assertNull(parseBalance("99999999999999999999"))
    }

    @Test
    fun `no balance model prints a figure`() {
        val amount = UiMoney(987_654_32)
        val month = AccountMonthUi(opening = amount, closing = amount, moneyIn = amount, net = amount, check = MonthCheck.GAP, gap = amount)
        val card = AccountBalanceUi(AccountUi.AIRTEL_MONEY, amount, BalanceTrust.PRINTED, month = month, trend = listOf(amount), vsMonthAgo = amount)
        val combined = CombinedBalanceUi(amount, listOf(AccountUi.AIRTEL_MONEY to amount), inFlight = amount)
        val text = listOf(month, card, combined, BalancesUi(listOf(card), combined)).joinToString { it.toString() }
        for (s in listOf("987654", "987,654", "98765432")) assertFalse(s, text.contains(s))
    }
}
