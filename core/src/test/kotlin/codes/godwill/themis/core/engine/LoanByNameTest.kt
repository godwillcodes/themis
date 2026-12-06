package codes.godwill.themis.core.engine

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TemplateId
import codes.godwill.themis.core.categories.CategoryMemory
import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.core.categories.categorise
import java.time.LocalDateTime
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A lender's money arrives in Airtel Money as an ordinary receipt. Counting it as income would
 * invent income, so a receipt or payment whose printed counterparty names a loan is a debt
 * movement. Every name, number and amount here is made up.
 */
class LoanByNameTest {

    private val own = OwnIdentity(airtelNumber = "0700000001", absaEnding = "0000", names = listOf("JANE EXAMPLE", "ABSA BANK"))
    private val base = LocalDateTime.of(2026, 3, 10, 9, 0)
    private fun ms(t: LocalDateTime) = t.atZone(NAIROBI).toInstant().toEpochMilli()

    private fun airtel(key: String, kind: EventKind, template: String, name: String?, amount: Long, number: String? = null, minutes: Long = 0) =
        ParsedEvent(
            messageKey = MessageKey(key), provider = Provider.AIRTEL_MONEY, template = TemplateId(template), parserVersion = 1,
            kind = kind, amount = Money(amount * 100), balanceAfter = null, counterpartyName = name, counterpartyNumber = number,
            primaryId = key.uppercase() + "X1Y2Z3", printedTime = base.plusMinutes(minutes), sentAtMs = ms(base.plusMinutes(minutes)),
            receivedAtMs = ms(base.plusMinutes(minutes)) + 5_000,
        )

    private fun treatmentOf(vararg events: ParsedEvent): List<Treatment> {
        val ledger = LedgerEngine().build(events.toList(), own)
        assertEquals(ledger, LedgerEngine().build(events.reversed(), own))
        return ledger.entries.sortedBy { it.occurredAtMs }.map { it.treatment }
    }

    @Test
    fun `a receipt from a loan disbursement is never income`() {
        val names = listOf("EXAMPLE LOAN DISBURSEMENT", "Example Loans", "EXAMPLE CREDIT DISBURSEMENT", "example-loan ltd")
        for (name in names) {
            assertEquals(listOf(Treatment.DEBT_DISBURSEMENT), treatmentOf(airtel("r1", EventKind.RECEIPT, "airtel.received", name, 2_000)), name)
        }
    }

    @Test
    fun `a payment to a loan account is a repayment, not spending`() {
        for (name in listOf("EXAMPLE LOAN REPAYMENT", "EXAMPLE LOANS", "Example Repayments")) {
            assertEquals(listOf(Treatment.DEBT_REPAYMENT), treatmentOf(airtel("p1", EventKind.PAYMENT, "airtel.pay_account", name, 500)), name)
        }
    }

    @Test
    fun `only whole words count, and ordinary names stay as they were`() {
        assertEquals(listOf(Treatment.INCOME), treatmentOf(airtel("r1", EventKind.RECEIPT, "airtel.received", "JOHN LOANER EXAMPLE", 2_000, "0700000050")))
        assertEquals(listOf(Treatment.INCOME), treatmentOf(airtel("r2", EventKind.RECEIPT, "airtel.received", "EXAMPLE CREDIT SACCO", 2_000)))
        assertEquals(listOf(Treatment.SPENDING), treatmentOf(airtel("p1", EventKind.PAYMENT, "airtel.pay_account", "EXAMPLE DISBURSEMENT SHOP", 500)))
        assertEquals(listOf(Treatment.SPENDING), treatmentOf(airtel("p2", EventKind.PAYMENT, "airtel.pay_account", null, 500)))
    }

    @Test
    fun `a send to a person is never read as a loan, whatever the name`() {
        assertEquals(listOf(Treatment.SPENDING), treatmentOf(airtel("s1", EventKind.SEND_TO_PERSON, "airtel.send_to_person", "LOAN EXAMPLE", 300, "0700000050")))
    }

    @Test
    fun `money from the owner's own identity stays a transfer`() {
        assertEquals(listOf(Treatment.TRANSFER), treatmentOf(airtel("r1", EventKind.RECEIPT, "airtel.received", "JANE EXAMPLE LOAN", 2_000, "0700000001")))
    }

    @Test
    fun `a disbursement sits in the debt lines and the loans category, not in money in`() {
        val ledger = LedgerEngine().build(
            listOf(
                airtel("r1", EventKind.RECEIPT, "airtel.received", "EXAMPLE LOAN DISBURSEMENT", 2_000),
                airtel("r2", EventKind.RECEIPT, "airtel.received", "JOHN EXAMPLE", 700, "0700000050", minutes = 5),
            ),
            own,
        )
        val t = totals(ledger, YearMonth.of(2026, 3)).byCurrency.getValue("KES")
        assertEquals(Money(700 * 100), t.moneyIn.total)
        assertEquals(Money(2_000 * 100), t.debtReceived.total)
        val loan = ledger.entries.single { it.treatment == Treatment.DEBT_DISBURSEMENT }
        assertEquals(CategoryTree.LOANS, categorise(loan, CategoryMemory.EMPTY).category)
    }
}
