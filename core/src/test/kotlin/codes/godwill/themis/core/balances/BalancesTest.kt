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
import codes.godwill.themis.core.engine.totals
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Balances per account, month to month. Every value is made up; ledgers come from the real engine. */
class BalancesTest {

    private val engine = LedgerEngine()
    private val own = OwnIdentity(airtelNumber = "0700000001", absaEnding = "0000")
    private val nov = YearMonth.of(2026, 11)
    private val dec = YearMonth.of(2026, 12)

    private fun t(day: Int, hour: Int = 10, minute: Int = 0, month: Int = 11): LocalDateTime = LocalDateTime.of(2026, month, day, hour, minute)
    private fun ms(time: LocalDateTime): Long = time.atZone(NAIROBI).toInstant().toEpochMilli()
    private fun kes(whole: Long) = Money(whole * 100)

    private var n = 0
    private fun id(): String = "TEST" + (++n).toString().padStart(7, '0')

    private fun airtel(kind: EventKind, template: String, amount: Long, balance: Long?, time: LocalDateTime, fee: Long = 0, name: String = "EXAMPLE SHOP", ref: String? = null): ParsedEvent {
        val i = id()
        return ParsedEvent(
            MessageKey("am-$i"), Provider.AIRTEL_MONEY, TemplateId(template), 1, kind, EventStatus.COMPLETED, kes(amount),
            fee = kes(fee), balanceAfter = balance?.let(::kes), counterpartyName = name, accountReference = ref, primaryId = i,
            printedTime = time, sentAtMs = ms(time) + 20_000, receivedAtMs = ms(time) + 25_000,
        )
    }

    private fun pay(amount: Long, balance: Long?, time: LocalDateTime, fee: Long = 0) = airtel(EventKind.PAYMENT, "airtel.pay_account", amount, balance, time, fee, ref = "123456")
    private fun got(amount: Long, balance: Long?, time: LocalDateTime, from: String = "JOHN EXAMPLE") = airtel(EventKind.RECEIPT, "airtel.received", amount, balance, time, name = from)

    private fun absa(kind: EventKind, template: String, amount: Money, time: LocalDateTime, status: EventStatus = EventStatus.COMPLETED, name: String? = null): ParsedEvent {
        val i = id()
        return ParsedEvent(
            MessageKey("ab-$i"), Provider.ABSA, TemplateId(template), 1, kind, status, amount, counterpartyName = name,
            accountReference = "XX0000", sentAtMs = ms(time), receivedAtMs = ms(time) + 2_000,
        )
    }

    private fun absaDebit(amount: Long, time: LocalDateTime) = absa(EventKind.ACCOUNT_DEBIT, "absa.account_debit", kes(amount), time)
    private fun absaCredit(amount: Long, time: LocalDateTime) = absa(EventKind.ACCOUNT_CREDIT, "absa.account_credit", kes(amount), time)
    private fun card(amount: Money, time: LocalDateTime, pending: Boolean = false) =
        absa(EventKind.CARD_DEBIT, "absa.card_debit", amount, time, if (pending) EventStatus.PENDING else EventStatus.COMPLETED, "EXAMPLE STORE")

    private fun ledger(vararg events: ParsedEvent): Ledger = engine.build(events.toList(), own, EngineSettings(asOfMs = ms(t(30, 23))))

    // ------------------------------------------------------------ current balance

    @Test
    fun `with no messages nothing is known and nothing is invented`() {
        val o = Balances.overview(ledger(), nov, ms(t(15)))
        for (v in o.accounts) {
            assertEquals(BalanceConfidence.UNKNOWN, v.current.confidence)
            assertNull(v.current.amount)
            assertEquals(0, v.current.entries)
            assertFalse(v.hasWeek)
        }
        assertNull(o.combined.total)
        assertEquals(emptyList(), o.combined.missing)
    }

    @Test
    fun `Absa alerts print no balance, so Absa says so, with its movements still counted`() {
        val l = ledger(absaDebit(1_000, t(3)), absaCredit(5_000, t(4)))
        val v = Balances.overview(l, nov, ms(t(5))).of(Provider.ABSA)!!
        assertEquals(BalanceConfidence.UNKNOWN, v.current.confidence)
        assertNull(v.current.amount)
        assertEquals(2, v.current.entries)
        assertEquals(kes(5_000), v.month.moneyIn)
        assertEquals(kes(1_000), v.month.moneyOut)
        assertEquals(ReconciliationStatus.UNKNOWN, v.month.reconciliation.status)
        assertEquals(OpeningSource.UNKNOWN, v.month.openingSource)
        assertNull(v.month.netChange)
    }

    @Test
    fun `the current balance is the latest one printed`() {
        val l = ledger(got(5_000, 6_000, t(1)), pay(1_000, 4_990, t(2), fee = 10), pay(490, 4_500, t(3)))
        val c = Balances.overview(l, nov, ms(t(3, 12))).of(Provider.AIRTEL_MONEY)!!.current
        assertEquals(kes(4_500), c.amount)
        assertEquals(BalanceConfidence.PRINTED, c.confidence)
        assertEquals(BalanceSource.PRINTED, c.source)
        assertEquals(ms(t(3)), c.asOfMs)
        assertEquals(0, c.movementsSince)
    }

    @Test
    fun `movements after the last printed balance carry it forward`() {
        val l = ledger(got(5_000, 6_000, t(1)), pay(1_000, null, t(2), fee = 10), pay(490, null, t(3)))
        val c = Balances.overview(l, nov, ms(t(3, 12))).of(Provider.AIRTEL_MONEY)!!.current
        assertEquals(kes(6_000 - 1_010 - 490), c.amount)
        assertEquals(BalanceConfidence.DERIVED, c.confidence)
        assertEquals(2, c.movementsSince)
        assertEquals(ms(t(1)), c.anchoredAtMs)
        assertEquals(ms(t(3)), c.asOfMs)
    }

    @Test
    fun `a balance with no message for a week is stale but still shown`() {
        val l = ledger(got(5_000, 6_000, t(1)))
        val fresh = Balances.overview(l, nov, ms(t(7, 9))).of(Provider.AIRTEL_MONEY)!!.current
        assertEquals(BalanceConfidence.PRINTED, fresh.confidence)
        val stale = Balances.overview(l, nov, ms(t(8, 10))).of(Provider.AIRTEL_MONEY)!!.current
        assertEquals(BalanceConfidence.STALE, stale.confidence)
        assertEquals(kes(6_000), stale.amount)
    }

    @Test
    fun `the owner's own Absa figure is carried forward by later alerts`() {
        val l = ledger(absaDebit(300, t(2)), absaDebit(1_000, t(5)), absaCredit(2_000, t(6)))
        val anchor = BalanceAnchor(Provider.ABSA, kes(50_000), ms(t(3)))
        val v = Balances.overview(l, nov, ms(t(6, 12)), listOf(anchor)).of(Provider.ABSA)!!
        assertEquals(kes(50_000 - 1_000 + 2_000), v.current.amount)
        assertEquals(BalanceSource.OWNER_SET, v.current.source)
        assertEquals(BalanceConfidence.DERIVED, v.current.confidence)
        assertEquals(2, v.current.movementsSince)
        // Worked back from the owner's figure: the debit before it is undone.
        assertEquals(kes(50_300), v.month.opening)
        assertEquals(OpeningSource.WORKED_BACK, v.month.openingSource)
        // Nothing printed checks it, and that is said rather than claimed as a match.
        assertEquals(ReconciliationStatus.NOT_CHECKED, v.month.reconciliation.status)
    }

    @Test
    fun `a newer figure from the owner keeps what older ones said about earlier months`() {
        val l = ledger(absaDebit(1_000, t(10)), absaCredit(500, t(20)))
        val anchors = listOf(BalanceAnchor(Provider.ABSA, kes(20_000), ms(t(2))), BalanceAnchor(Provider.ABSA, kes(18_000), ms(t(2, month = 12))))
        val novView = Balances.overview(l, nov, ms(t(3, month = 12)), anchors).of(Provider.ABSA)!!
        assertEquals(kes(20_000), novView.month.opening)
        assertEquals(OpeningSource.WORKED_BACK, novView.month.openingSource)
        assertEquals(kes(19_500), novView.month.closing)
        val decView = Balances.overview(l, dec, ms(t(3, month = 12)), anchors).of(Provider.ABSA)!!
        assertEquals(kes(19_500), decView.month.opening)
        assertEquals(OpeningSource.CARRIED_FORWARD, decView.month.openingSource)
        assertEquals(kes(18_000), decView.current.amount)
        // The update disagrees with what the alerts add up to: shown as a gap, never forced.
        assertEquals(ReconciliationStatus.MISSING_MESSAGES, decView.month.reconciliation.status)
        assertEquals(kes(-1_500), decView.month.reconciliation.difference)
    }

    @Test
    fun `two figures from the owner in one month still give a week of history`() {
        val l = ledger(absaDebit(1_000, t(10)))
        val anchors = listOf(BalanceAnchor(Provider.ABSA, kes(20_000), ms(t(1))), BalanceAnchor(Provider.ABSA, kes(19_000), ms(t(20))))
        val v = Balances.overview(l, nov, ms(t(21)), anchors).of(Provider.ABSA)!!
        assertTrue(v.hasWeek)
        assertEquals(kes(20_000), v.trend.single { it.date == LocalDate.of(2026, 11, 5) }.amount)
    }

    @Test
    fun `an anchor in the future is ignored`() {
        val l = ledger(absaDebit(300, t(2)))
        val v = Balances.overview(l, nov, ms(t(3)), listOf(BalanceAnchor(Provider.ABSA, kes(1_000), ms(t(9))))).of(Provider.ABSA)!!
        assertNull(v.current.amount)
    }

    @Test
    fun `a card payment in dollars is left out of a shilling balance and counted`() {
        val l = ledger(card(Money(499, "USD"), t(5)), absaDebit(1_000, t(6)))
        val v = Balances.overview(l, nov, ms(t(6, 12)), listOf(BalanceAnchor(Provider.ABSA, kes(10_000), ms(t(4))))).of(Provider.ABSA)!!
        assertEquals(kes(9_000), v.current.amount)
        assertEquals(1, v.current.leftOut)
        assertEquals(BalanceConfidence.DERIVED, v.current.confidence)
        assertEquals(ReconciliationStatus.OTHER_CURRENCY, v.month.reconciliation.status)
    }

    @Test
    fun `an unsettled card hold never moves the balance`() {
        val l = engine.build(listOf(card(kes(700), t(1), pending = true)), own, EngineSettings(asOfMs = ms(t(20))))
        val v = Balances.overview(l, nov, ms(t(20)), listOf(BalanceAnchor(Provider.ABSA, kes(10_000), ms(t(1, 9))))).of(Provider.ABSA)!!
        assertEquals(kes(10_000), v.current.amount)
    }

    // ------------------------------------------------------------ month to month

    @Test
    fun `a month opens on last month's closing balance and adds up`() {
        val l = ledger(
            got(5_000, 6_000, t(28, month = 10)), pay(500, 5_490, t(30, month = 10), fee = 10),
            pay(1_000, 4_490, t(2)), got(2_000, 6_490, t(9)), pay(1_200, 5_277, t(20), fee = 13),
        )
        val m = Balances.overview(l, nov, ms(t(25))).of(Provider.AIRTEL_MONEY)!!.month
        assertEquals(kes(5_490), m.opening)
        assertEquals(OpeningSource.CARRIED_FORWARD, m.openingSource)
        assertEquals(kes(5_277), m.closing)
        assertTrue(m.closingSoFar)
        assertEquals(kes(2_000), m.moneyIn)
        assertEquals(kes(2_200), m.moneyOut)
        assertEquals(kes(13), m.fees)
        assertEquals(kes(5_277 - 5_490), m.netChange)
        assertEquals(ReconciliationStatus.MATCHES, m.reconciliation.status)
        assertEquals(kes(0), m.reconciliation.difference)
        assertEquals(3, m.entries)
        // October is closed: its closing balance is not "so far".
        val oct = Balances.overview(l, YearMonth.of(2026, 10), ms(t(25))).of(Provider.AIRTEL_MONEY)!!.month
        assertFalse(oct.closingSoFar)
        assertEquals(kes(5_490), oct.closing)
        assertEquals(m.opening, oct.closing, "one month's closing is the next month's opening")
    }

    @Test
    fun `the first month opens on a balance worked back from its first message`() {
        val l = ledger(pay(1_000, 4_490, t(2), fee = 10), got(2_000, 6_490, t(9)))
        val m = Balances.overview(l, nov, ms(t(25))).of(Provider.AIRTEL_MONEY)!!.month
        assertEquals(kes(5_500), m.opening)
        assertEquals(OpeningSource.WORKED_BACK, m.openingSource)
        assertEquals(ReconciliationStatus.MATCHES, m.reconciliation.status)
    }

    @Test
    fun `a missing message shows as a gap of exactly its size, never forced`() {
        // A KSh 800 payment (no fee) never arrived between the 9th and the 20th.
        val l = ledger(got(5_000, 6_000, t(1)), pay(1_000, 5_000, t(9)), pay(1_200, 3_000, t(20)))
        val m = Balances.overview(l, nov, ms(t(25))).of(Provider.AIRTEL_MONEY)!!.month
        assertEquals(kes(3_000), m.closing, "the printed balance stands")
        assertEquals(ReconciliationStatus.MISSING_MESSAGES, m.reconciliation.status)
        assertEquals(kes(-800), m.reconciliation.difference)
        // The same figure the engine's own balance check found.
        assertEquals(totals(l, nov).byCurrency.getValue("KES").unexplainedBalanceChange.total, m.reconciliation.difference)
    }

    @Test
    fun `transfers move balances, and are shown as the part of money in and out they are`() {
        val l = ledger(
            got(100, 1_100, t(1)),
            absaDebit(5_000, t(3)), got(5_000, 6_100, t(3, minute = 1), from = "ABSA BANK KENYA"),
            airtel(EventKind.PAYMENT, "airtel.pay_account", 2_000, 4_070, t(10), fee = 30, name = "ABSA BANK KENYA", ref = "2040000000"),
            absaCredit(2_000, t(10, minute = 2)),
        )
        val v = Balances.overview(l, nov, ms(t(11)), listOf(BalanceAnchor(Provider.ABSA, kes(20_000), ms(t(2))))).of(Provider.AIRTEL_MONEY)!!
        assertEquals(kes(5_100), v.month.moneyIn)
        assertEquals(kes(5_000), v.month.transfersIn)
        assertEquals(kes(2_000), v.month.transfersOut)
        assertEquals(kes(30), v.month.fees)
        assertEquals(ReconciliationStatus.MATCHES, v.month.reconciliation.status)
        val absa = Balances.overview(l, nov, ms(t(11)), listOf(BalanceAnchor(Provider.ABSA, kes(20_000), ms(t(2))))).of(Provider.ABSA)!!
        assertEquals(kes(20_000 - 5_000 + 2_000), absa.current.amount)
    }

    // ------------------------------------------------------------ richer after a week

    @Test
    fun `under a week of balances there is no trend yet`() {
        val l = ledger(got(5_000, 6_000, t(10)), pay(100, 5_900, t(14)))
        val v = Balances.overview(l, nov, ms(t(15))).of(Provider.AIRTEL_MONEY)!!
        assertFalse(v.hasWeek)
        assertEquals(emptyList(), v.trend)
        assertNull(v.vsMonthAgo)
    }

    @Test
    fun `after a week the trend holds each day's closing balance, ending on today's`() {
        val l = ledger(got(5_000, 6_000, t(10)), pay(100, 5_900, t(14)), pay(400, 5_500, t(16, 21)))
        val v = Balances.overview(l, nov, ms(t(16, 22))).of(Provider.AIRTEL_MONEY)!!
        assertTrue(v.hasWeek)
        assertEquals(30, v.trend.size)
        assertEquals(LocalDate.of(2026, 11, 16), v.trend.last().date)
        assertEquals(v.current.amount, v.trend.last().amount)
        assertEquals(kes(5_900), v.trend[v.trend.size - 2].amount)
        assertNull(v.trend.first().amount, "before the first balance nothing is drawn")
        assertEquals(kes(6_000), v.trend.single { it.date == LocalDate.of(2026, 11, 10) }.amount)
        assertNull(v.vsMonthAgo, "a month ago nothing was known")
    }

    @Test
    fun `with a month of history the balance is compared with the same day last month`() {
        val l = ledger(got(5_000, 6_000, t(10, month = 10)), pay(1_000, 5_000, t(20, month = 10)), got(3_000, 8_000, t(5, month = 12)))
        val v = Balances.overview(l, dec, ms(t(6, month = 12))).of(Provider.AIRTEL_MONEY)!!
        assertTrue(v.hasWeek)
        assertEquals(kes(5_000), v.monthAgo)
        assertEquals(kes(3_000), v.vsMonthAgo)
    }

    // ------------------------------------------------------------ together

    @Test
    fun `the combined total adds known balances and keeps money on its way apart`() {
        val l = ledger(
            got(5_000, 6_000, t(1)),
            airtel(EventKind.PAYMENT, "airtel.pay_account", 2_000, 3_970, t(10), fee = 30, name = "ABSA BANK KENYA", ref = "2040000000"),
        )
        val now = ms(t(10, 11))
        val o = Balances.overview(l, nov, now, listOf(BalanceAnchor(Provider.ABSA, kes(20_000), ms(t(9)))))
        assertEquals(kes(23_970), o.combined.total)
        assertEquals(listOf(Provider.AIRTEL_MONEY, Provider.ABSA), o.combined.included)
        assertEquals(kes(2_000), o.combined.inFlight)
        assertEquals(1, o.combined.inFlightCount)
        val tomorrow = Balances.overview(l, nov, ms(t(11, 12)), listOf(BalanceAnchor(Provider.ABSA, kes(20_000), ms(t(9)))))
        assertEquals(kes(0), tomorrow.combined.inFlight, "after a day it is no longer on its way but missing")
    }

    @Test
    fun `a top-up whose Absa alert has not come is counted once in the total`() {
        val l = ledger(got(1_000, 1_000, t(1)), got(5_000, 6_000, t(10), from = "ABSA BANK KENYA"))
        val anchors = listOf(BalanceAnchor(Provider.ABSA, kes(10_000), ms(t(9))))
        val o = Balances.overview(l, nov, ms(t(10, 11)), anchors)
        assertEquals(kes(11_000), o.combined.total)
        assertEquals(kes(5_000), o.combined.awaitingAlert)
        assertEquals(1, o.combined.awaitingAlertCount)
        // Once the owner gives an Absa figure after the top-up, it already reflects it.
        val later = Balances.overview(l, nov, ms(t(10, 12)), anchors + BalanceAnchor(Provider.ABSA, kes(5_000), ms(t(10, 11))))
        assertEquals(kes(11_000), later.combined.total)
        assertEquals(kes(0), later.combined.awaitingAlert)
    }

    @Test
    fun `an account with messages but no balance is named as missing from the total`() {
        val l = ledger(got(5_000, 6_000, t(1)), absaDebit(100, t(2)))
        val o = Balances.overview(l, nov, ms(t(3)))
        assertEquals(kes(6_000), o.combined.total)
        assertEquals(listOf(Provider.AIRTEL_MONEY), o.combined.included)
        assertEquals(listOf(Provider.ABSA), o.combined.missing)
    }

    // ------------------------------------------------------------ properties

    @Test
    fun `over random months the balances add up, and a dropped message is found to the shilling`() {
        val random = Random(42)
        repeat(40) {
            n = 0
            var balance = 10_000L
            val events = mutableListOf<ParsedEvent>()
            val deltas = mutableListOf<Long>()
            var time = t(1, 8, month = 10)
            repeat(random.nextInt(5, 40)) {
                time = time.plusHours(random.nextLong(1, 60))
                if (random.nextBoolean() || balance < 2_000) {
                    val a = random.nextLong(50, 5_000)
                    balance += a
                    events += got(a, balance, time)
                    deltas += a
                } else {
                    val a = random.nextLong(10, balance / 2)
                    val fee = random.nextLong(0, 30)
                    balance -= a + fee
                    events += pay(a, balance, time, fee)
                    deltas += -(a + fee)
                }
            }
            val now = ms(time.plusHours(1))
            val months = events.map { YearMonth.from(it.printedTime!!) }.toSet()
            val full = ledger(*events.toTypedArray())
            for (m in months) {
                val s = Balances.overview(full, m, now).of(Provider.AIRTEL_MONEY)!!.month
                assertEquals(ReconciliationStatus.MATCHES, s.reconciliation.status)
                assertEquals(s.closing, s.opening!! + s.moneyIn - s.moneyOut - s.fees)
            }
            assertEquals(kes(balance), Balances.overview(full, months.max(), now).of(Provider.AIRTEL_MONEY)!!.current.amount)

            if (events.size >= 3) {
                val drop = random.nextInt(1, events.size - 1)
                val dropped = events.filterIndexed { i, _ -> i != drop }
                val l = ledger(*dropped.toTypedArray())
                val m = YearMonth.from(events[drop].printedTime!!)
                val s = Balances.overview(l, m, now).of(Provider.AIRTEL_MONEY)!!.month
                val next = YearMonth.from(events[drop + 1].printedTime!!)
                if (next == m) {
                    assertEquals(kes(deltas[drop]), s.reconciliation.difference)
                    assertEquals(ReconciliationStatus.MISSING_MESSAGES, s.reconciliation.status)
                }
                assertEquals(kes(balance), Balances.overview(l, months.max(), now).of(Provider.AIRTEL_MONEY)!!.current.amount, "the latest printed balance stands")
            }
        }
    }
}
