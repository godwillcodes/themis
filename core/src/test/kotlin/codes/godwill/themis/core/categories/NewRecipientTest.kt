package codes.godwill.themis.core.categories

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.categories.Fixtures.MINUTE
import codes.godwill.themis.core.categories.Fixtures.T0
import codes.godwill.themis.core.categories.Fixtures.entry
import codes.godwill.themis.core.engine.Treatment
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The "was this a ride?" rule: money to someone never dealt with before. Names and numbers are made up. */
class NewRecipientTest {

    private fun send(k: String, name: String?, number: String?, at: Long, treatment: Treatment = Treatment.SPENDING) =
        entry(k, EventKind.SEND_TO_PERSON, treatment = treatment, amount = 450, name = name, number = number, at = at)

    @Test
    fun `the first payment to a person is new, a repeat is not`() {
        val first = send("a", "JANE EXAMPLE", "0700000011", T0)
        val second = send("b", "JANE EXAMPLE", "0700000011", T0 + 60 * MINUTE)
        val ledger = listOf(first, second)
        assertTrue(isNewRecipient(first, ledger))
        assertFalse(isNewRecipient(second, ledger))
    }

    @Test
    fun `the same number under another name is not new`() {
        val before = send("a", "J EXAMPLE", "0700000012", T0)
        val now = send("b", "JANE EXAMPLE", "+254700000012", T0 + MINUTE)
        assertFalse(isNewRecipient(now, listOf(before, now)))
    }

    @Test
    fun `a name-only payment matches an earlier payment by name, and only by name`() {
        val byName = send("a", "JOHN EXAMPLE", "0700000013", T0)
        val nameOnly = send("b", "JOHN EXAMPLE", null, T0 + MINUTE)
        assertFalse(isNewRecipient(nameOnly, listOf(byName, nameOnly)))
        val stranger = send("c", "MARY EXAMPLE", null, T0 + 2 * MINUTE)
        assertTrue(isNewRecipient(stranger, listOf(byName, nameOnly, stranger)))
        // A number-only payment shares nothing with a name-only one.
        val numberOnly = send("d", null, "0700000014", T0 + 3 * MINUTE)
        assertTrue(isNewRecipient(numberOnly, listOf(byName, nameOnly, stranger, numberOnly)))
    }

    @Test
    fun `transfers are never new and never count as an earlier dealing`() {
        val toOwn = send("a", "OWNER EXAMPLE", "0700000015", T0, Treatment.TRANSFER)
        val probable = send("b", "OWNER EXAMPLE", "0700000015", T0 + MINUTE, Treatment.PROBABLE_TRANSFER)
        val after = send("c", "OWNER EXAMPLE", "0700000015", T0 + 2 * MINUTE)
        val ledger = listOf(toOwn, probable, after)
        assertFalse(isNewRecipient(toOwn, ledger))
        assertFalse(isNewRecipient(probable, ledger))
        assertTrue(isNewRecipient(after, ledger), "only transfers came before, so this is the first real payment")
    }

    @Test
    fun `someone who paid the owner before is known`() {
        val fromThem = entry("a", EventKind.RECEIPT, treatment = Treatment.INCOME, name = "JANE EXAMPLE", number = "0700000016", at = T0)
        val toThem = send("b", "JANE EXAMPLE", "0700000016", T0 + MINUTE)
        assertFalse(isNewRecipient(toThem, listOf(fromThem, toThem)))
    }

    @Test
    fun `merchants, bank accounts and money in are never asked about rides`() {
        val till = entry("a", EventKind.PAYMENT, name = "EXAMPLE SHOP", at = T0)
        val pesalink = entry("b", EventKind.ACCOUNT_DEBIT, name = "JANE EXAMPLE", institution = "EXAMPLE BANK", at = T0)
        val receipt = entry("c", EventKind.RECEIPT, treatment = Treatment.INCOME, name = "JOHN EXAMPLE", number = "0700000017", at = T0)
        listOf(till, pesalink, receipt).forEach { assertFalse(isNewRecipient(it, listOf(it))) }
    }

    @Test
    fun `a later payment does not make an earlier one a repeat, and same-minute order is by key`() {
        val a = send("a", "JANE EXAMPLE", "0700000018", T0)
        val b = send("b", "JANE EXAMPLE", "0700000018", T0)
        assertTrue(isNewRecipient(a, listOf(a, b)))
        assertFalse(isNewRecipient(b, listOf(a, b)))
    }

    @Test
    fun `the whole-ledger pass agrees with the single check`() {
        val ledger = listOf(
            send("a", "JANE EXAMPLE", "0700000011", T0),
            send("b", "JANE EXAMPLE", "0700000011", T0 + MINUTE),
            send("c", "J EXAMPLE", "0700000011", T0 + 2 * MINUTE),
            send("d", "MARY EXAMPLE", null, T0 + 3 * MINUTE),
            send("e", "OWNER EXAMPLE", "0700000015", T0 + 4 * MINUTE, Treatment.TRANSFER),
            send("f", "OWNER EXAMPLE", "0700000015", T0 + 5 * MINUTE),
            send("g", null, "0700000020", T0 + 6 * MINUTE),
            send("h", "PETER EXAMPLE", "0700000021", T0 + 6 * MINUTE),
            send("i", "PETER EXAMPLE", "0700000021", T0 + 6 * MINUTE),
            entry("j", EventKind.RECEIPT, treatment = Treatment.INCOME, name = "ANN EXAMPLE", number = "0700000022", at = T0),
            send("k", "ANN EXAMPLE", null, T0 + 7 * MINUTE),
        )
        val expected = ledger.filter { isNewRecipient(it, ledger) }.map { it.key }.toSet()
        kotlin.test.assertEquals(expected, newRecipients(ledger.shuffled(java.util.Random(7))))
        kotlin.test.assertEquals(setOf("a", "d", "f", "g", "h").map(Fixtures::key).toSet(), expected)
    }
}
