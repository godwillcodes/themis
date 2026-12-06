package codes.godwill.themis.core.insights

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.insights.Fx.card
import codes.godwill.themis.core.insights.Fx.entry
import codes.godwill.themis.core.insights.Fx.kes
import codes.godwill.themis.core.insights.Fx.key
import codes.godwill.themis.core.insights.Fx.ledger
import codes.godwill.themis.core.insights.Fx.ms
import codes.godwill.themis.core.insights.Fx.send
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The "what to do with this month" calculations, on made-up ledgers with known answers. */
class UsefulTest {

    private fun salary(k: String, at: Long, amount: Long = 120_000) =
        entry(k, at, amount, EventKind.ACCOUNT_CREDIT, Provider.ABSA, Treatment.INCOME)

    private fun all(l: codes.godwill.themis.core.engine.Ledger, asOf: Long, failed: List<FailedAttempt>? = null): UsefulInsights {
        val u = Insights.compute(Fx.input(l, asOf, failed = failed)).useful!!
        Fx.assertTraces(u, l)
        return u
    }

    // ------------------------------------------------------------ pay cycle

    @Test
    fun `month-end pay twice makes a payday cycle running to the next expected payday`() {
        val l = ledger(
            listOf(
                salary("s1", ms(2026, 10, 28, 9)),
                salary("s2", ms(2026, 11, 27, 9), 121_000),
                send("a", ms(2026, 12, 2), 500, "0700000010", fee = 7),
            ),
        )
        val c = all(l, ms(2026, 12, 6, 18)).payCycle
        assertEquals(CycleKind.PAYDAY, c.kind)
        assertEquals(LocalDate.of(2026, 11, 27), c.start)
        assertEquals(LocalDate.of(2026, 12, 27), c.nextPayday)
        assertEquals(c.nextPayday, c.end)
        assertEquals(LocalDate.of(2026, 10, 28), c.previousStart)
        assertEquals(listOf(key("s1"), key("s2")), c.paydays.lines.map { it.key })
        assertEquals(Confidence.LOW, c.basis.confidence)
    }

    @Test
    fun `one pay, a pay of a different size, or the wrong gap is no pattern`() {
        val asOf = ms(2026, 12, 6)
        for (entries in listOf(
            listOf(salary("s1", ms(2026, 11, 27))),
            listOf(salary("s1", ms(2026, 10, 28), 60_000), salary("s2", ms(2026, 11, 27), 120_000)),
            listOf(salary("s1", ms(2026, 11, 12)), salary("s2", ms(2026, 11, 27))),
        )) {
            assertEquals(CycleKind.CALENDAR_MONTH, all(ledger(entries), asOf).payCycle.kind)
        }
    }

    @Test
    fun `small regular money in is not pay when a much larger credit exists`() {
        val l = ledger(
            listOf(
                entry("p1", ms(2026, 10, 30), 1_000, EventKind.RECEIPT, treatment = Treatment.INCOME, name = "JOHN EXAMPLE", number = "0700000011"),
                entry("p2", ms(2026, 11, 29), 1_000, EventKind.RECEIPT, treatment = Treatment.INCOME, name = "JOHN EXAMPLE", number = "0700000011"),
                salary("big", ms(2026, 11, 15), 200_000),
            ),
        )
        assertEquals(CycleKind.CALENDAR_MONTH, all(l, ms(2026, 12, 6)).payCycle.kind)
    }

    @Test
    fun `a pay that does not come falls back to the calendar month after the grace days`() {
        val l = ledger(listOf(salary("s1", ms(2026, 9, 28)), salary("s2", ms(2026, 10, 28))))
        // Expected 27 November; still a payday cycle on 2 December, the calendar month after 3 December.
        val onTime = all(l, ms(2026, 12, 2)).payCycle
        assertEquals(CycleKind.PAYDAY, onTime.kind)
        assertEquals(LocalDate.of(2026, 12, 3), onTime.end)
        assertEquals(CycleKind.CALENDAR_MONTH, all(l, ms(2026, 12, 3)).payCycle.kind)
    }

    @Test
    fun `transfers from the owner's own accounts are never pay`() {
        val l = ledger(
            listOf(
                entry("t1", ms(2026, 10, 28), 120_000, EventKind.ACCOUNT_CREDIT, Provider.ABSA, Treatment.TRANSFER),
                entry("t2", ms(2026, 11, 27), 120_000, EventKind.ACCOUNT_CREDIT, Provider.ABSA, Treatment.TRANSFER),
            ),
        )
        assertEquals(CycleKind.CALENDAR_MONTH, all(l, ms(2026, 12, 6)).payCycle.kind)
    }

    @Test
    fun `four steady pays give high confidence`() {
        val l = ledger((0 until 4).map { salary("s$it", ms(2026, 8 + it, 27)) })
        assertEquals(Confidence.HIGH, all(l, ms(2026, 11, 30)).payCycle.basis.confidence)
    }

    // ------------------------------------------------------------ pace

    @Test
    fun `pace adds spending and fees, waits a week, then projects over the cycle`() {
        val sends = (1..9).map { send("x$it", ms(2026, 12, it), 1_000, "0700000020", fee = 13) }
        val l = ledger(sends)
        val early = all(l, ms(2026, 12, 5, 20)).pace
        assertEquals(CycleKind.CALENDAR_MONTH, early.cycle.kind)
        assertEquals(5, early.daysElapsed)
        assertNull(early.projected)
        assertEquals(kes(5_000), early.spent.total)
        assertEquals(kes(65), early.fees.total)

        val p = all(l, ms(2026, 12, 9, 20)).pace
        assertEquals(9, p.daysElapsed)
        assertEquals(kes(9_117), p.outSoFar)
        // 9,117 over 9 days, carried to 31 days: 31,403 exactly (9,117 x 31 / 9 = 31,403).
        assertEquals(kes(31_403), p.projected)
        assertNull(p.previous, "history does not reach back to November")
    }

    @Test
    fun `pace compares with the same days of the last cycle when the history covers it`() {
        val l = ledger(
            listOf(
                salary("s1", ms(2026, 10, 28, 8)), salary("s2", ms(2026, 11, 27, 8)),
                send("o1", ms(2026, 10, 30), 2_000, "0700000021"),
                send("o2", ms(2026, 11, 20), 9_000, "0700000021"), // outside the same days
                send("n1", ms(2026, 11, 29), 3_000, "0700000021"),
            ),
        )
        val p = all(l, ms(2026, 12, 4, 12)).pace
        assertEquals(CycleKind.PAYDAY, p.cycle.kind)
        assertEquals(8, p.daysElapsed)
        assertEquals(kes(3_000), p.spent.total)
        assertEquals(kes(2_000), p.previous!!.total)
    }

    @Test
    fun `a refund in the cycle lowers what went out`() {
        val l = ledger(
            listOf(
                card("c1", ms(2026, 12, 2), 4_000, "EXAMPLE STORE"),
                entry("r1", ms(2026, 12, 3), 1_000, EventKind.MERCHANT_REFUND, Provider.ABSA, Treatment.REFUND, refundOf = "c1"),
            ),
        )
        assertEquals(kes(3_000), all(l, ms(2026, 12, 8)).pace.spent.total)
    }

    // ------------------------------------------------------------ quiet days

    @Test
    fun `quiet days count whole days before today with nothing spent, and the streak runs back from yesterday`() {
        val l = ledger(
            listOf(
                send("a", ms(2026, 12, 1), 100, "0700000030"),
                send("b", ms(2026, 12, 3), 100, "0700000030"),
                send("today", ms(2026, 12, 7, 8), 100, "0700000030"),
            ),
        )
        val q = all(l, ms(2026, 12, 7, 20)).quietDays
        assertEquals(6, q.daysCounted) // 1st to 6th
        assertEquals(4, q.days) // 2nd, 4th, 5th, 6th
        assertEquals(3, q.streak) // 4th to 6th
        assertEquals(listOf(2, 4, 5, 6).map { LocalDate.of(2026, 12, it) }, q.dates)
    }

    @Test
    fun `a transfer is not spending and does not break a quiet day`() {
        val l = ledger(
            listOf(
                send("a", ms(2026, 12, 1), 100, "0700000030"),
                entry("t", ms(2026, 12, 2), 5_000, EventKind.ACCOUNT_DEBIT, Provider.ABSA, Treatment.TRANSFER),
            ),
        )
        assertEquals(1, all(l, ms(2026, 12, 3, 9)).quietDays.days)
    }

    // ------------------------------------------------------------ coming up

    @Test
    fun `a monthly bill expected within a week is coming up, a stopped one is not`() {
        val netflix = (8..11).map { m -> card("n$m", ms(2026, m, 12), 1_100, "NETFLIX.COM", country = "NL") }
        val gym = (5..8).map { m -> card("g$m", ms(2026, m, 3), 3_000, "EXAMPLE GYM") }
        val l = ledger(netflix + gym)
        val due = all(l, ms(2026, 12, 8)).comingUp.due
        // Gaps of 31, 30 and 31 days: the lower median is 31, so the next is expected on 13 December.
        assertEquals(1, due.size)
        assertEquals(LocalDate.of(2026, 12, 13), due.single().expected)
        assertEquals(5, due.single().daysAway)
        assertTrue(all(l, ms(2026, 12, 1)).comingUp.due.isEmpty(), "twelve days away is beyond the horizon")
        assertEquals(-2, all(l, ms(2026, 12, 15)).comingUp.due.single().daysAway, "a little late is still listed")
    }

    // ------------------------------------------------------------ fee routes

    @Test
    fun `fees split by route, with free sends inside Airtel Money counted`() {
        fun crossing(k: String, at: Long, amount: Long, fee: Long, kind: EventKind = EventKind.SEND_TO_PERSON) =
            entry(k, at, amount, kind, fee = fee, name = "JOHN EXAMPLE", number = "0700000040").copy(ids = setOf("AM$k", "MP$k"))
        val l = ledger(
            listOf(
                crossing("m1", ms(2026, 12, 2), 1_000, 13),
                crossing("m2", ms(2026, 12, 3), 2_000, 25),
                send("on", ms(2026, 12, 3), 500, "0700000041"),
                crossing("p1", ms(2026, 12, 4), 800, 10, EventKind.PAYMENT),
                entry("kplc", ms(2026, 12, 4), 1_500, EventKind.PAYMENT, fee = 15, name = "KPLC PREPAID", energyWh = 10_000),
                card("c", ms(2026, 12, 5), 900, "EXAMPLE STORE"),
                send("old", ms(2026, 11, 20), 700, "0700000041", fee = 13),
                entry("hold", ms(2026, 12, 5), 300, EventKind.CARD_DEBIT, Provider.ABSA, Treatment.UNSETTLED_HOLD, name = "EXAMPLE"),
            ),
        )
        val r = all(l, ms(2026, 12, 6)).feeRoutes.routes.associateBy { it.route }
        assertEquals(listOf(FeeRoute.SEND_TO_MPESA, FeeRoute.AIRTEL_PAYMENTS, FeeRoute.PAY_VIA_MPESA, FeeRoute.SEND_ON_AIRTEL, FeeRoute.BANK),
            all(l, ms(2026, 12, 6)).feeRoutes.routes.map { it.route })
        assertEquals(kes(38), r.getValue(FeeRoute.SEND_TO_MPESA).fees.total)
        assertEquals(2, r.getValue(FeeRoute.SEND_TO_MPESA).withFee)
        assertEquals(kes(3_000), r.getValue(FeeRoute.SEND_TO_MPESA).moved.total)
        assertEquals(0, r.getValue(FeeRoute.SEND_ON_AIRTEL).withFee)
        assertEquals(1, r.getValue(FeeRoute.SEND_ON_AIRTEL).payments, "last month's send is not this month's")
        assertEquals(kes(10), r.getValue(FeeRoute.PAY_VIA_MPESA).fees.total)
        assertEquals(kes(15), r.getValue(FeeRoute.AIRTEL_PAYMENTS).fees.total)
        assertEquals(1, r.getValue(FeeRoute.BANK).payments, "an unsettled hold moved nothing")
    }

    // ------------------------------------------------------------ retries

    @Test
    fun `a failure followed by a payment within ten minutes went through on retry`() {
        val l = ledger(listOf(send("ok", ms(2026, 12, 3, 10, 5), 1_000, "0700000050", fee = 13)))
        val failed = listOf(
            FailedAttempt(MessageKey("f1"), ms(2026, 12, 3, 10, 0)),
            FailedAttempt(MessageKey("f2"), ms(2026, 12, 3, 18, 0)),
            FailedAttempt(MessageKey("f0"), ms(2026, 11, 3, 18, 0)), // last month
        )
        val r = all(l, ms(2026, 12, 6), failed).retries
        assertTrue(r.available)
        assertEquals(1, r.retriedOk)
        assertEquals(listOf(MessageKey("f2")), r.notThrough.map { it.message })
        assertEquals(false, all(l, ms(2026, 12, 6)).retries.available)
    }

    @Test
    fun `money in after a failure is not a retry`() {
        val l = ledger(listOf(entry("in", ms(2026, 12, 3, 10, 2), 1_000, EventKind.RECEIPT, treatment = Treatment.INCOME, name = "JOHN EXAMPLE", number = "0700000051")))
        val r = all(l, ms(2026, 12, 6), listOf(FailedAttempt(MessageKey("f1"), ms(2026, 12, 3, 10, 0)))).retries
        assertEquals(0, r.retriedOk)
    }

    // ------------------------------------------------------------ charged twice

    @Test
    fun `two identical bank alerts minutes apart are flagged once, and stay counted`() {
        val l = ledger(
            listOf(
                card("a", ms(2026, 12, 2, 12, 0), 1_250, "EXAMPLE CAFE"),
                card("b", ms(2026, 12, 2, 12, 3), 1_250, "EXAMPLE CAFE"),
                card("c", ms(2026, 12, 2, 12, 4), 1_250, "EXAMPLE CAFE"), // pairs with nothing: a and b are taken
                card("d", ms(2026, 12, 2, 13, 0), 1_250, "EXAMPLE CAFE"),
                card("e", ms(2026, 12, 2, 13, 2), 900, "EXAMPLE CAFE"),
            ),
        )
        val u = all(l, ms(2026, 12, 6))
        assertEquals(1, u.chargedTwice.pairs.size)
        assertEquals(3, u.chargedTwice.pairs.single().minutesApart)
        assertEquals(listOf(key("a")), u.chargedTwice.pairs.single().first.lines.map { it.key })
        assertEquals(kes(5_900), u.pace.spent.total, "nothing is removed from the totals")
    }

    @Test
    fun `airtel payments and transfers are never flagged as charged twice`() {
        val l = ledger(
            listOf(
                send("a", ms(2026, 12, 2, 12, 0), 500, "0700000060"),
                send("b", ms(2026, 12, 2, 12, 1), 500, "0700000060"),
                entry("t1", ms(2026, 12, 2, 12, 0), 5_000, EventKind.ACCOUNT_DEBIT, Provider.ABSA, Treatment.TRANSFER),
                entry("t2", ms(2026, 12, 2, 12, 1), 5_000, EventKind.ACCOUNT_DEBIT, Provider.ABSA, Treatment.TRANSFER),
            ),
        )
        assertTrue(all(l, ms(2026, 12, 6)).chargedTwice.pairs.isEmpty())
    }

    // ------------------------------------------------------------ whole

    @Test
    fun `the useful insights trace and repeat on the large synthetic ledger`() {
        val d = Synthetic.data(2_000)
        val input = InsightInput(d.ledger, d.asOf, categoryOf = Fx.categories(d.categories), failedAttempts = d.failed)
        val a = Insights.compute(input).useful!!
        Fx.assertTraces(a, d.ledger)
        assertEquals(a, Insights.compute(InsightInput(d.ledger, d.asOf, categoryOf = Fx.categories(d.categories), failedAttempts = d.failed.reversed())).useful)
        assertEquals("UsefulInsights(hidden)", a.toString())
    }

    @Test
    fun `an empty ledger gives calm empty results`() {
        val u = all(ledger(emptyList()), ms(2026, 12, 6))
        assertEquals(CycleKind.CALENDAR_MONTH, u.payCycle.kind)
        assertEquals(Money(0), u.pace.outSoFar)
        assertEquals(QuietDays(0, 0, 0), u.quietDays)
        assertTrue(u.comingUp.due.isEmpty() && u.feeRoutes.routes.isEmpty() && u.chargedTwice.pairs.isEmpty())
    }

    // ------------------------------------------------------------ edges the review asked for

    @Test
    fun `a smaller one-off bank credit after payday does not break the payday cycle`() {
        val l = ledger(
            listOf(
                salary("s1", ms(2026, 9, 27)), salary("s2", ms(2026, 10, 27)), salary("s3", ms(2026, 11, 27)),
                salary("x", ms(2026, 11, 29), 70_000),
            ),
        )
        val c = all(l, ms(2026, 12, 6)).payCycle
        assertEquals(CycleKind.PAYDAY, c.kind)
        assertEquals(LocalDate.of(2026, 11, 27), c.start)
        assertEquals(Confidence.MEDIUM, c.basis.confidence)
    }

    @Test
    fun `a one-off windfall, however big, never hides the salary`() {
        val pays = listOf(salary("s1", ms(2026, 9, 27)), salary("s2", ms(2026, 10, 27)), salary("s3", ms(2026, 11, 27)))
        fun windfall(at: Long) = entry("w", at, 300_000, EventKind.RECEIPT, treatment = Treatment.INCOME, name = "JOHN EXAMPLE", number = "0700000011")
        for (at in listOf(ms(2026, 6, 10), ms(2026, 11, 15))) {
            val c = all(ledger(pays + windfall(at)), ms(2026, 12, 6)).payCycle
            assertEquals(CycleKind.PAYDAY, c.kind)
            assertEquals(LocalDate.of(2026, 11, 27), c.start)
        }
    }

    @Test
    fun `pace projects from day 7 exactly`() {
        val l = ledger((1..7).map { send("x$it", ms(2026, 12, it, 9), 1_000, "0700000020") })
        assertNull(all(l, ms(2026, 12, 6, 20)).pace.projected)
        val p = all(l, ms(2026, 12, 7, 20)).pace
        assertEquals(7, p.daysElapsed)
        assertEquals(kes(31_000), p.projected)
    }

    @Test
    fun `the pace headline opens to lines that add up to it`() {
        val l = ledger((1..3).map { send("x$it", ms(2026, 12, it), 1_000, "0700000020", fee = 13) })
        val p = all(l, ms(2026, 12, 4)).pace
        assertEquals(p.outSoFar, p.out.total)
        assertEquals(kes(3_039), p.out.total)
    }

    @Test
    fun `quiet days say where knowledge starts`() {
        val l = ledger(listOf(send("a", ms(2026, 12, 20), 100, "0700000030")))
        val q = all(l, ms(2026, 12, 24)).quietDays
        assertEquals(LocalDate.of(2026, 12, 20), q.firstDay)
        assertEquals(4, q.daysCounted)
        assertEquals(3, q.days)
    }

    @Test
    fun `a regular due exactly a week away is coming up, eight days is not`() {
        val l = ledger((8..11).map { m -> card("n$m", ms(2026, m, 12), 1_100, "NETFLIX.COM", country = "NL") })
        assertEquals(7, all(l, ms(2026, 12, 6)).comingUp.due.single().daysAway)
        assertTrue(all(l, ms(2026, 12, 5)).comingUp.due.isEmpty())
    }

    @Test
    fun `charged twice holds at exactly five minutes and not a second more`() {
        val at = ms(2026, 12, 2, 12, 0)
        val five = ledger(listOf(card("a", at, 1_250, "EXAMPLE CAFE"), card("b", at + 5 * 60_000, 1_250, "EXAMPLE CAFE")))
        assertEquals(5, all(five, ms(2026, 12, 6)).chargedTwice.pairs.single().minutesApart)
        val over = ledger(listOf(card("a", at, 1_250, "EXAMPLE CAFE"), card("b", at + 5 * 60_000 + 1_000, 1_250, "EXAMPLE CAFE")))
        assertTrue(all(over, ms(2026, 12, 6)).chargedTwice.pairs.isEmpty())
    }

    @Test
    fun `the same amount to two different payees is not charged twice`() {
        val l = ledger(
            listOf(
                entry("j", ms(2026, 12, 2, 12, 0), 1_000, EventKind.ACCOUNT_DEBIT, Provider.ABSA, name = "JANE EXAMPLE", number = "0700000070"),
                entry("k", ms(2026, 12, 2, 12, 2), 1_000, EventKind.ACCOUNT_DEBIT, Provider.ABSA, name = "JOHN EXAMPLE", number = "0700000071"),
                card("a", ms(2026, 12, 3, 12, 0), 1_250, "EXAMPLE CAFE"),
                card("b", ms(2026, 12, 3, 12, 1), 1_250, "EXAMPLE SHOP"),
            ),
        )
        assertTrue(all(l, ms(2026, 12, 6)).chargedTwice.pairs.isEmpty())
    }
}
