package codes.godwill.themis.core.balances

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.EventStatus
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TemplateId
import codes.godwill.themis.core.engine.EngineSettings
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEngine
import codes.godwill.themis.core.engine.OwnIdentity
import java.time.LocalDateTime
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The balance check (wish 1): when Themis asks "Is your Absa balance about KSh 12,340 now?". Made-up values. */
class BalanceCheckTest {

    private val engine = LedgerEngine()
    private val own = OwnIdentity(airtelNumber = "0700000001", absaEnding = "0000")
    private val nov = YearMonth.of(2026, 11)

    private fun t(day: Int, hour: Int = 10, minute: Int = 0): LocalDateTime = LocalDateTime.of(2026, 11, day, hour, minute)
    private fun ms(time: LocalDateTime): Long = time.atZone(NAIROBI).toInstant().toEpochMilli()
    private fun kes(whole: Long) = Money(whole * 100)
    private var n = 0

    private fun absa(kind: EventKind, amount: Long, time: LocalDateTime) = ParsedEvent(
        MessageKey("ab-${++n}"), Provider.ABSA, TemplateId(if (kind == EventKind.ACCOUNT_DEBIT) "absa.account_debit" else "absa.account_credit"), 2, kind,
        EventStatus.COMPLETED, kes(amount), accountReference = "XX0000", sentAtMs = ms(time), receivedAtMs = ms(time) + 2_000,
    )

    private fun airtel(amount: Long, balance: Long, time: LocalDateTime) = ParsedEvent(
        MessageKey("am-${++n}"), Provider.AIRTEL_MONEY, TemplateId("airtel.pay_account"), 1, EventKind.PAYMENT, EventStatus.COMPLETED,
        kes(amount), fee = kes(0), balanceAfter = kes(balance), counterpartyName = "EXAMPLE SHOP", accountReference = "123456",
        primaryId = "TEST" + n.toString().padStart(7, '0'), printedTime = time, sentAtMs = ms(time), receivedAtMs = ms(time) + 1_000,
    )

    private fun ledger(vararg e: ParsedEvent): Ledger = engine.build(e.toList(), own, EngineSettings())

    /** An Absa account given at 10,000 on the 1st, then a credit and a debit: worked out to 12,340. */
    private val absaHistory = arrayOf(absa(EventKind.ACCOUNT_CREDIT, 3_000, t(3)), absa(EventKind.ACCOUNT_DEBIT, 660, t(8)))
    private val typed = BalanceAnchor(Provider.ABSA, kes(10_000), ms(t(1)))

    private fun questions(l: Ledger, anchors: List<BalanceAnchor>, now: Long, records: List<BalanceCheckRecord> = emptyList()) =
        BalanceCheck.dueAll(l, Balances.overview(l, nov, now, anchors), anchors, records, now)

    @Test
    fun `a worked-out Absa balance confirmed over a week ago is asked about, with the figure the card shows`() {
        val l = ledger(*absaHistory)
        val q = questions(l, listOf(typed), ms(t(9))).single()
        assertEquals(Provider.ABSA, q.account)
        assertEquals(kes(12_340), q.amount)
        assertEquals(BalanceQuestionReason.CONFIRMATION_OLD, q.reason)
    }

    @Test
    fun `nothing is asked inside the week, or about a printed balance, or with no figure at all`() {
        val l = ledger(*absaHistory, airtel(100, 900, t(8)))
        // Typed on the 5th: four days on, not due. Airtel's balance is printed: never asked.
        assertEquals(emptyList(), questions(l, listOf(typed.copy(atMs = ms(t(5)))), ms(t(9))))
        // No Absa figure ever given: the card asks the owner to type one instead.
        assertEquals(emptyList(), questions(l, emptyList(), ms(t(9))))
    }

    @Test
    fun `a gap on the account since the last confirmation makes it due early`() {
        // Airtel: 1,000 after the first payment, then a payment printing 500 where 800 was expected.
        val l = ledger(airtel(100, 1_000, t(2)), airtel(100, 800, t(3)), airtel(100, 500, t(4)), airtel(50, 450, t(5)))
        val v = Balances.overview(l, nov, ms(t(5, 12))).of(Provider.AIRTEL_MONEY)!!.current
        val derived = v.copy(confidence = BalanceConfidence.DERIVED)
        val confirmed = ms(t(3, 12))
        assertEquals(BalanceQuestionReason.GAP_SINCE, BalanceCheck.due(derived, confirmed, BalanceCheck.gapSince(l, Provider.AIRTEL_MONEY, confirmed), null, ms(t(5, 12)))?.reason)
        // The same gap before the confirmation does not count.
        assertEquals(false, BalanceCheck.gapSince(l, Provider.AIRTEL_MONEY, ms(t(4, 12))))
    }

    @Test
    fun `a gap the owner has already explained does not make it due early`() {
        val l = ledger(airtel(100, 1_000, t(2)), airtel(100, 800, t(3)), airtel(100, 500, t(4)), airtel(50, 450, t(5)))
        assertEquals(true, BalanceCheck.gapSince(l, Provider.AIRTEL_MONEY, ms(t(3, 12))))
        val explained = l.copy(gaps = l.gaps.map { it.copy(reasonCode = "MISSING_MESSAGE") })
        assertEquals(false, BalanceCheck.gapSince(explained, Provider.AIRTEL_MONEY, ms(t(3, 12))))
    }

    @Test
    fun `never confirmed but worked out from a printed balance is asked`() {
        val v = AccountBalance(Provider.AIRTEL_MONEY, kes(800), BalanceConfidence.STALE, BalanceSource.PRINTED, ms(t(1)), ms(t(1)), 0, 0, ms(t(1)), 3)
        assertEquals(BalanceQuestionReason.NEVER_CONFIRMED, BalanceCheck.due(v, null, false, null, ms(t(9)))?.reason)
    }

    @Test
    fun `never more than once a day per account, and Ask me later waits three days`() {
        val l = ledger(*absaHistory)
        val now = ms(t(9, 18))
        val answeredThisMorning = BalanceCheckRecord(Provider.ABSA, lastAnsweredAtMs = ms(t(9, 8)))
        assertEquals(emptyList(), questions(l, listOf(typed), now, listOf(answeredThisMorning)))
        val answeredYesterday = BalanceCheckRecord(Provider.ABSA, lastAnsweredAtMs = ms(t(8, 23)))
        assertEquals(1, questions(l, listOf(typed), now, listOf(answeredYesterday)).size)

        val snooze = BalanceCheckRecord(Provider.ABSA, lastAnsweredAtMs = now, snoozedUntilMs = BalanceCheck.snoozeUntil(now))
        assertEquals(emptyList(), questions(l, listOf(typed), ms(t(12, 17)), listOf(snooze)))
        assertEquals(1, questions(l, listOf(typed), ms(t(12, 19)), listOf(snooze)).size)
    }

    @Test
    fun `Right stores the figure as confirmed, and the balance reads as confirmed until something moves`() {
        val l = ledger(*absaHistory)
        val now = ms(t(9))
        val q = questions(l, listOf(typed), now).single()
        val anchor = BalanceCheck.confirm(q, now)
        assertEquals(BalanceAnchor(Provider.ABSA, kes(12_340), now, confirmed = true), anchor)
        val after = Balances.overview(l, nov, now + 60_000, listOf(typed, anchor)).of(Provider.ABSA)!!.current
        assertEquals(BalanceConfidence.CONFIRMED, after.confidence)
        assertEquals(BalanceSource.OWNER_CONFIRMED, after.source)
        assertEquals(kes(12_340), after.amount)
        assertEquals(emptyList(), questions(l, listOf(typed, anchor), now + 60_000))

        // A debit after the confirmation: worked out again, from the confirmed figure.
        val moved = ledger(*absaHistory, absa(EventKind.ACCOUNT_DEBIT, 340, t(10)))
        val later = Balances.overview(moved, nov, ms(t(10, 12)), listOf(typed, anchor)).of(Provider.ABSA)!!.current
        assertEquals(BalanceConfidence.DERIVED, later.confidence)
        assertEquals(kes(12_000), later.amount)
        // Asked again only once the confirmation is more than a week old.
        assertEquals(emptyList(), questions(moved, listOf(typed, anchor), ms(t(10, 12))))
        assertEquals(1, questions(moved, listOf(typed, anchor), now + 8 * 86_400_000L).size)
    }

    @Test
    fun `a typed figure counts as the last confirmation too`() {
        assertEquals(ms(t(5)), BalanceCheck.lastConfirmedAtMs(listOf(typed, typed.copy(atMs = ms(t(5)))), Provider.ABSA, ms(t(9))))
        assertNull(BalanceCheck.lastConfirmedAtMs(listOf(typed), Provider.AIRTEL_MONEY, ms(t(9))))
    }
}
