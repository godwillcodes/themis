package codes.godwill.themis.ui.model

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.EventStatus
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TemplateId
import codes.godwill.themis.core.balances.BalanceAnchor
import codes.godwill.themis.core.balances.Balances
import codes.godwill.themis.core.engine.EngineSettings
import codes.godwill.themis.core.engine.LedgerEngine
import codes.godwill.themis.core.engine.OwnIdentity
import org.junit.Test
import java.time.LocalDateTime
import java.time.YearMonth
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A balance card's visible lines add up: opening + In + Moved in - Out - Moved out - Fees is the
 * closing balance whenever the card says it adds up. Checked on every hand-made fixture the
 * screenshots use, and on cards mapped from the real engine. Synthetic values only.
 */
class BalanceLinesTest {

    private fun months(model: BalancesUi): List<Pair<AccountUi, AccountMonthUi>> = model.accounts.map { it.account to it.month }

    @Test
    fun `every fixture's shown lines reconcile whenever its check says they add up`() {
        var checked = 0
        for ((name, model) in BalanceFixtures.states) for ((account, m) in months(model)) {
            val where = "$name/$account"
            when (m.check) {
                MonthCheck.ADDS_UP, MonthCheck.NOT_CHECKED -> {
                    assertNotNull(m.closing, where)
                    assertEquals(m.closing, m.linesEnd, "$where: the lines must add up to the closing balance")
                    checked++
                }
                MonthCheck.GAP -> {
                    val end = assertNotNull(m.linesEnd, where)
                    val gap = assertNotNull(m.gap, where)
                    assertEquals(m.closing, UiMoney(end.minor + gap.minor, end.currency), "$where: lines plus the gap make the closing balance")
                    checked++
                }
                MonthCheck.OTHER_CURRENCY, MonthCheck.UNKNOWN -> Unit
            }
            // The lines never lose or invent money: they split the engine's totals exactly.
            val ins = m.lines.filter { it.kind == MonthLineKind.IN || it.kind == MonthLineKind.MOVED_IN }.sumOf { it.amount.minor }
            val outs = m.lines.filter { it.kind == MonthLineKind.OUT || it.kind == MonthLineKind.MOVED_OUT }.sumOf { it.amount.minor }
            assertEquals(m.moneyIn.minor, ins, where)
            assertEquals(m.moneyOut.minor, outs, where)
        }
        assertTrue(checked >= 6, "the fixtures cover the checked states")
    }

    @Test
    fun `the fixtures show moves between the owner's accounts, both ways`() {
        val kinds = BalanceFixtures.states.flatMap { (_, m) -> m.accounts.flatMap { a -> a.month.lines.map { it.kind } } }.toSet()
        assertTrue(MonthLineKind.MOVED_IN in kinds)
        assertTrue(MonthLineKind.MOVED_OUT in kinds)
    }

    @Test
    fun `moves and fees show only when there were any, In and Out always`() {
        val m = AccountMonthUi(opening = UiMoney(100_00), closing = UiMoney(100_00), check = MonthCheck.ADDS_UP)
        assertEquals(listOf(MonthLineKind.IN, MonthLineKind.OUT), m.lines.map { it.kind })
        assertEquals(m.closing, m.linesEnd)
        assertNull(AccountMonthUi().linesEnd, "no opening, nothing to add up")
    }

    // ------------------------------------------------------------ from the real engine

    private val nov = YearMonth.of(2026, 11)
    private fun t(day: Int, hour: Int = 10, minute: Int = 0) = LocalDateTime.of(2026, 11, day, hour, minute)
    private fun ms(time: LocalDateTime) = time.atZone(NAIROBI).toInstant().toEpochMilli()
    private fun kes(whole: Long) = Money(whole * 100)
    private var n = 0

    private fun airtel(kind: EventKind, template: String, amount: Long, balance: Long, time: LocalDateTime, fee: Long = 0, name: String, ref: String? = null): ParsedEvent {
        val id = "TEST" + (++n).toString().padStart(7, '0')
        return ParsedEvent(
            MessageKey("am-$id"), Provider.AIRTEL_MONEY, TemplateId(template), 1, kind, EventStatus.COMPLETED, kes(amount),
            fee = kes(fee), balanceAfter = kes(balance), counterpartyName = name, accountReference = ref, primaryId = id,
            printedTime = time, sentAtMs = ms(time) + 20_000, receivedAtMs = ms(time) + 25_000,
        )
    }

    private fun absa(kind: EventKind, template: String, amount: Long, time: LocalDateTime): ParsedEvent {
        val id = "TEST" + (++n).toString().padStart(7, '0')
        return ParsedEvent(
            MessageKey("ab-$id"), Provider.ABSA, TemplateId(template), 1, kind, EventStatus.COMPLETED, kes(amount),
            accountReference = "XX0000", sentAtMs = ms(time), receivedAtMs = ms(time) + 2_000,
        )
    }

    /** KSh 5,000 from Absa to Airtel Money, KSh 2,000 back by paybill, a payment in, a payment out. */
    private fun ledger() = LedgerEngine().build(
        listOf(
            airtel(EventKind.RECEIPT, "airtel.received", 100, 1_100, t(1), name = "JOHN EXAMPLE"),
            absa(EventKind.ACCOUNT_DEBIT, "absa.account_debit", 5_000, t(3)),
            airtel(EventKind.RECEIPT, "airtel.received", 5_000, 6_100, t(3, minute = 1), name = "ABSA BANK KENYA"),
            airtel(EventKind.PAYMENT, "airtel.pay_account", 2_000, 4_070, t(10), fee = 30, name = "ABSA BANK KENYA", ref = "2040000000"),
            absa(EventKind.ACCOUNT_CREDIT, "absa.account_credit", 2_000, t(10, minute = 2)),
            airtel(EventKind.PAYMENT, "airtel.pay_account", 570, 3_500, t(12), name = "EXAMPLE SHOP", ref = "123456"),
        ),
        OwnIdentity(airtelNumber = "0700000001", absaEnding = "0000"),
        EngineSettings(asOfMs = ms(t(30, 23))),
    )

    @Test
    fun `a card mapped from the engine shows the moves and its lines add up to the printed balance`() {
        val now = ms(t(20))
        val ui = BalancesUiMapper.map(Balances.overview(ledger(), nov, now), now)
        val m = ui.of(AccountUi.AIRTEL_MONEY)!!.month
        assertEquals(MonthCheck.ADDS_UP, m.check)
        assertEquals(UiMoney(3_500_00), m.closing)
        assertEquals(m.closing, m.linesEnd)
        assertEquals(UiMoney(5_000_00), m.lines.single { it.kind == MonthLineKind.MOVED_IN }.amount)
        assertEquals(UiMoney(2_000_00), m.lines.single { it.kind == MonthLineKind.MOVED_OUT }.amount)
        assertEquals(UiMoney(100_00), m.lines.single { it.kind == MonthLineKind.IN }.amount)
        assertEquals(UiMoney(570_00), m.lines.single { it.kind == MonthLineKind.OUT }.amount)
    }

    @Test
    fun `a balance the owner gives turns the silent Absa card into a figure carried by the alerts since`() {
        val now = ms(t(20))
        val before = BalancesUiMapper.map(Balances.overview(ledger(), nov, now), now).of(AccountUi.ABSA)!!
        assertNull(before.amount)
        assertEquals(BalanceTrust.UNKNOWN, before.trust)
        // Given on the 2nd, before both moves: 20,000 - 5,000 + 2,000.
        val anchors = listOf(BalanceAnchor(Provider.ABSA, kes(20_000), ms(t(2))))
        val after = BalancesUiMapper.map(Balances.overview(ledger(), nov, now, anchors), now).of(AccountUi.ABSA)!!
        assertEquals(UiMoney(17_000_00), after.amount)
        assertTrue(after.ownerSet)
        assertEquals(after.amount, after.month.closing)
        assertEquals(after.month.closing, after.month.linesEnd, "Absa's month adds up from the owner's figure too")
    }
}
