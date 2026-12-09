package codes.godwill.themis.core.daily

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.EventStatus
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The daily spending update's figures. Every name and amount is made up. */
class DailyUpdateTest {

    private fun at(y: Int, m: Int, d: Int, h: Int = 12, min: Int = 0) =
        LocalDateTime.of(y, m, d, h, min).atZone(NAIROBI).toInstant().toEpochMilli()

    private var n = 0

    private fun out(ms: Long, shillings: Long, name: String? = "EXAMPLE SHOP", treatment: Treatment = Treatment.SPENDING, currency: String = "KES") =
        LedgerEntry(
            key = TransactionKey.ofMessage(MessageKey("m${n++}")), aliases = emptySet(), account = Provider.AIRTEL_MONEY,
            kind = EventKind.PAYMENT, status = EventStatus.COMPLETED, treatment = treatment, amount = Money(shillings * 100, currency),
            fee = null, occurredAtMs = ms, timeIsApproximate = false, counterpartyName = name, counterpartyNumber = null,
            counterpartyInstitution = null, accountReference = null, location = null, countryCode = null, balanceAfter = null,
            energyWh = null, ids = emptySet(), messageKeys = emptySet(),
        )

    private fun ledger(vararg e: LedgerEntry) = Ledger(e.sortedBy { it.occurredAtMs }, emptyList(), emptyList(), emptyList(), emptyList())

    private val now = at(2026, 3, 20, 20, 30)

    @Test
    fun `today is money out since midnight, with the biggest item, and transfers never count`() {
        val l = ledger(
            out(at(2026, 3, 19, 23, 59), 999),
            out(at(2026, 3, 20, 0, 0), 200),
            out(at(2026, 3, 20, 9), 1_250, "UBER"),
            out(at(2026, 3, 20, 10), 5_000, "OWNER EXAMPLE", Treatment.TRANSFER),
            out(at(2026, 3, 20, 11), 3_000, "OWNER EXAMPLE", Treatment.PROBABLE_TRANSFER),
            out(at(2026, 3, 20, 12), 40, "EXAMPLE CAFE", currency = "USD"),
        )
        val d = dailyUpdate(l, now)
        assertEquals(LocalDate.of(2026, 3, 20), d.date)
        assertEquals(Money(145_000), d.spent)
        assertEquals(Money(125_000), d.biggest!!.amount)
        assertEquals("UBER", d.biggest!!.name)
    }

    @Test
    fun `a day with nothing spent has no biggest item`() {
        val d = dailyUpdate(ledger(out(at(2026, 3, 1), 100)), now)
        assertEquals(Money(0), d.spent)
        assertNull(d.biggest)
    }

    @Test
    fun `the usual day is the median of the last 28 days, quiet days included`() {
        // 28 days before the 20th: 20 Feb to 19 Mar. Spend 1,000 on 10 of them, nothing on the rest: the median is 0.
        val spends = (1..10).map { out(at(2026, 3, 20 - it), 1_000) } + out(at(2026, 2, 20), 1)
        val d = dailyUpdate(ledger(*spends.toTypedArray()), now)
        assertEquals(Money(0), d.usual)
        // Spend on 20 of the 28 days: the median is 1,000.
        val busy = (1..20).map { out(at(2026, 3, 20).minus(it * 86_400_000L), 1_000) } + out(at(2026, 2, 20), 1)
        assertEquals(Money(100_000), dailyUpdate(ledger(*busy.toTypedArray()), now).usual)
    }

    @Test
    fun `an even count takes the lower half of the two middle values, never a fraction of a cent`() {
        assertEquals(Money(150), median(listOf(100, 201), "KES"))
        assertEquals(Money(5), median(listOf(9, 1, 5), "KES"))
    }

    @Test
    fun `with under a week of history there is no usual day`() {
        val d = dailyUpdate(ledger(out(at(2026, 3, 15), 500), out(at(2026, 3, 20, 9), 700)), now)
        assertNull(d.usual)
        assertNull(d.versusUsual)
        // The first day is only partly covered (the first entry is at noon), so it does not count:
        // from noon on the 13th, the whole days are the 14th to the 19th, six. Still under a week.
        assertNull(dailyUpdate(ledger(out(at(2026, 3, 14), 500)), now).usual)
        assertNull(dailyUpdate(ledger(out(at(2026, 3, 13), 500)), now).usual)
        assertEquals(Money(0), dailyUpdate(ledger(out(at(2026, 3, 12), 500)), now).usual)
        // A ledger that begins at midnight covers that day whole.
        assertEquals(Money(0), dailyUpdate(ledger(out(at(2026, 3, 13, 0, 0), 500)), now).usual)
    }

    @Test
    fun `a first day that is only partly covered does not drag the usual day down`() {
        // The ledger begins at 23:00 on 9 March with one small item; 1,000 a day from the 10th to the
        // 14th, nothing from the 15th to the 19th. Ten whole days: the median is halfway, 500. Counting
        // the hour of the 9th as a day would make it 10.
        val days = (10..14).map { out(at(2026, 3, it), 1_000) }
        val l = ledger(out(at(2026, 3, 9, 23, 0), 10), *days.toTypedArray())
        assertEquals(Money(50_000), dailyUpdate(l, now).usual)
    }

    @Test
    fun `spending in another currency today is flagged, so the day is never called empty`() {
        val d = dailyUpdate(ledger(out(at(2026, 3, 1), 100), out(at(2026, 3, 20, 9), 13, "EXAMPLE STREAMING", currency = "USD")), now)
        assertEquals(Money(0), d.spent)
        kotlin.test.assertTrue(d.otherCurrencyToday)
        kotlin.test.assertFalse(dailyUpdate(ledger(out(at(2026, 3, 20, 9), 13)), now).otherCurrencyToday)
    }

    @Test
    fun `today compares with the usual day, about the same within ten percent, else more or less`() {
        assertEquals(DailyUpdate.Versus.Kind.ABOUT_THE_SAME, DailyUpdate.compare(Money(1_100_00), Money(1_000_00)).kind)
        val more = DailyUpdate.compare(Money(1_500_00), Money(1_000_00))
        assertEquals(DailyUpdate.Versus.Kind.MORE, more.kind)
        assertEquals(Money(500_00), more.difference)
        val less = DailyUpdate.compare(Money(200_00), Money(1_000_00))
        assertEquals(DailyUpdate.Versus.Kind.LESS, less.kind)
        assertEquals(Money(800_00), less.difference)
        assertEquals(DailyUpdate.Versus.Kind.MORE, DailyUpdate.compare(Money(1), Money(0)).kind)
        assertEquals(DailyUpdate.Versus.Kind.ABOUT_THE_SAME, DailyUpdate.compare(Money(0), Money(0)).kind)
    }

    @Test
    fun `month so far compares with last month up to the same point`() {
        val l = ledger(
            out(at(2026, 2, 1, 8), 1_000),
            out(at(2026, 2, 20, 20, 0), 2_000),
            out(at(2026, 2, 20, 21, 0), 4_000), // after the same point (20:30 on the 20th)
            out(at(2026, 3, 2), 500),
            out(at(2026, 3, 20, 9), 700),
        )
        val d = dailyUpdate(l, now)
        assertEquals(Money(120_000), d.monthSoFar)
        assertEquals(Money(300_000), d.lastMonthSoFar)
        assertEquals(DailyUpdate.Versus.Kind.LESS, d.versusLastMonth!!.kind)
        assertEquals(Money(180_000), d.versusLastMonth!!.difference)
    }

    @Test
    fun `a ledger that begins halfway through last month does not compare with it`() {
        val l = ledger(out(at(2026, 2, 15), 1_000), out(at(2026, 3, 20, 9), 700))
        assertNull(dailyUpdate(l, now).lastMonthSoFar)
        val early = ledger(out(at(2026, 2, 3), 1_000), out(at(2026, 3, 20, 9), 700))
        assertEquals(Money(100_000), dailyUpdate(early, now).lastMonthSoFar)
    }

    @Test
    fun `the same point in a shorter month is its last day`() {
        val end = at(2026, 3, 31, 20, 30)
        val l = ledger(out(at(2026, 2, 1), 100), out(at(2026, 2, 28, 20, 0), 200), out(at(2026, 3, 31, 9), 50))
        assertEquals(Money(30_000), dailyUpdate(l, end).lastMonthSoFar)
    }
}
