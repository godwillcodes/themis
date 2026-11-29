package codes.godwill.themis.core

import kotlin.test.Test
import kotlin.test.assertFalse

class LedgerTest {

    private val key = TransactionKey.ofAirtelId("ZZ9QQ8WW7E")

    @Test
    fun `an account never prints its label`() {
        assertFalse(Account(Provider.ABSA, "Current XX9999").toString().contains("XX9999"))
    }

    @Test
    fun `a balance gap never prints the difference`() {
        val gap = BalanceGap(key, TransactionKey.ofAirtelId("YY8PP7VV6D"), Money(987_654))
        assertFalse(gap.toString().contains("987"))
        assertFalse(gap.toString().contains("9876"))
    }

    @Test
    fun `a transaction never prints the counterparty or the amount`() {
        val transaction = Transaction(
            key = key,
            account = Provider.AIRTEL_MONEY,
            kind = EventKind.SEND_TO_PERSON,
            status = EventStatus.COMPLETED,
            amount = Money(987_654),
            fee = Money(4_321),
            occurredAtMs = 0,
            timeIsApproximate = false,
            counterpartyName = "JANE EXAMPLE",
            eventKeys = listOf(MessageKey("abc")),
        )
        val printed = transaction.toString()
        assertFalse(printed.contains("JANE"))
        assertFalse(printed.contains("EXAMPLE"))
        assertFalse(printed.contains("987"))
        assertFalse(printed.contains("4321"))
    }
}
