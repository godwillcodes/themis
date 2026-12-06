package codes.godwill.themis.core.digest

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.balances.BalanceAnchor
import codes.godwill.themis.core.balances.Balances
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.insights.Fx
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Each account's balance in the full-detail digest: finished numbers by placeholder, no account number. */
class DigestBalancesTest {
    private val asOf = DigestFixture.asOf
    private val today: LocalDate = DigestPeriod.dateOf(asOf)

    private fun str(v: JsonValue?) = (v as? JsonValue.Str)?.value

    private fun payload(ledger: codes.godwill.themis.core.engine.Ledger, anchors: List<BalanceAnchor> = emptyList(), scope: DigestScope = DigestScope.FULL_DETAIL): DigestPayload {
        val all = DigestFixture.insights(ledger)
        val detail = DigestDetail(ledger, categoryOf = DigestFixture::categoryOf, anchors = anchors)
        return DigestPayload.forPeriod(scope, DigestPeriod.of(SummaryKind.MONTH_SO_FAR, today), asOf, detail, all, DigestFixture.headlineOf(all))
    }

    private fun accounts(p: DigestPayload): Map<String, Map<String, JsonValue>> =
        (p.json.fields["account_balances"] as JsonValue.Arr).items.map { (it as JsonValue.Obj).fields }.associateBy { str(it["account"])!! }

    private fun ledger(): codes.godwill.themis.core.engine.Ledger {
        val oct = Fx.entry("oct-in", Fx.ms(2026, 10, 30), 5_000, EventKind.RECEIPT, Provider.AIRTEL_MONEY, Treatment.INCOME).copy(balanceAfter = Money(6_000_00))
        val a = Fx.entry("nov-pay", Fx.ms(2026, 11, 3), 1_000, EventKind.PAYMENT, Provider.AIRTEL_MONEY, Treatment.SPENDING, fee = 10)
            .copy(balanceAfter = Money(4_990_00))
        // A message is missing between these two: KSh 490 left with nothing to say so.
        val b = Fx.entry("nov-pay-2", Fx.ms(2026, 11, 12), 500, EventKind.PAYMENT, Provider.AIRTEL_MONEY, Treatment.SPENDING)
            .copy(balanceAfter = Money(4_000_00))
        val absa = Fx.entry("nov-absa", Fx.ms(2026, 11, 5), 700, EventKind.ACCOUNT_DEBIT, Provider.ABSA, Treatment.SPENDING)
            .copy(accountReference = DigestFixture.ACCOUNT_ENDING)
        return Fx.ledger(listOf(oct, a, absa, b))
    }

    @Test
    fun `each account's opening, closing, change and gap go as placeholders the app fills`() {
        val l = ledger()
        val p = payload(l)
        val am = accounts(p).getValue("Airtel Money")
        assertEquals("a1", str(am["ref"]))
        assertEquals("KSh 6,000", str(am["opening"]))
        assertEquals("the balance just before the period", str(am["opening_from"]))
        assertEquals("KSh 4,000", str(am["closing"]))
        assertEquals(JsonValue.Bool(true), am["closing_is_so_far"])
        assertEquals("down", str(am["change_direction"]))
        assertEquals("KSh 2,000", str(am["change"]))
        assertEquals("KSh 10", str(am["fees"]))
        assertEquals("does not add up: probably missing messages", str(am["check"]))
        assertEquals("KSh 490", str(am["gap"]))
        assertTrue(str(am["gap_direction"])!!.startsWith("money left"))
        // The figures are the app's own, from the same code the balance card uses.
        val span = Balances.span(l, Provider.AIRTEL_MONEY, DigestPeriod.of(SummaryKind.MONTH_SO_FAR, today).fromMs, asOf + 1, asOf)
        assertEquals(DigestFill.Amount(span.opening!!), p.fills["a1.opening"])
        assertEquals(DigestFill.Amount(span.closing!!), p.fills["a1.closing"])
        assertEquals(DigestFill.Amount(Money(490_00)), p.fills["a1.gap"])
        assertEquals(DigestFill.Amount(Money(2_000_00)), p.fills["a1.change"])
    }

    @Test
    fun `an account with no printed balance says so and sends no balance figure`() {
        val ab = accounts(payload(ledger())).getValue("Absa")
        assertEquals("not known: this account's messages print no balance", str(ab["balance_now"]))
        assertNull(ab["opening"])
        assertNull(ab["closing"])
        assertEquals("KSh 700", str(ab["all_money_out"]))
    }

    @Test
    fun `the owner's own Absa figure gives Absa a balance`() {
        val ab = accounts(payload(ledger(), listOf(BalanceAnchor(Provider.ABSA, Money(20_000_00), Fx.ms(2026, 11, 1))))).getValue("Absa")
        assertEquals("KSh 19,300", str(ab["closing"]))
        assertEquals("no balance printed in the period to check against", str(ab["check"]))
    }

    @Test
    fun `an overdrawn balance goes as its size with a flag, never dropped`() {
        val ab = accounts(payload(ledger(), listOf(BalanceAnchor(Provider.ABSA, Money(-500_00), Fx.ms(2026, 11, 1))))).getValue("Absa")
        assertEquals("KSh 1,200", str(ab["closing"]))
        assertEquals(JsonValue.Bool(true), ab["closing_below_zero"])
        assertEquals("KSh 500", str(ab["opening"]))
        assertEquals(JsonValue.Bool(true), ab["opening_below_zero"])
    }

    @Test
    fun `no account number or ending is ever sent, and totals-only sends no balances`() {
        val p = payload(ledger())
        val json = p.toJson()
        assertFalse(json.contains(DigestFixture.ACCOUNT_ENDING))
        assertFalse(json.contains("0000"))
        assertNotNull(p.json.fields["account_balances"])
        assertNull(payload(ledger(), scope = DigestScope.TOTALS_ONLY).json.fields["account_balances"])
    }
}
