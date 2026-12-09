package codes.godwill.themis.core.coach

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.chat.ChatData
import codes.godwill.themis.core.chat.ChatValue
import codes.godwill.themis.core.chat.FigureBook
import codes.godwill.themis.core.digest.DigestDetail
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonValue
import codes.godwill.themis.core.engine.Figure
import codes.godwill.themis.core.engine.FigureLine
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.insights.Basis
import codes.godwill.themis.core.insights.Cadence
import codes.godwill.themis.core.insights.Comparison
import codes.godwill.themis.core.insights.Confidence
import codes.godwill.themis.core.insights.Fx
import codes.godwill.themis.core.insights.Recurring
import codes.godwill.themis.core.insights.RecurringCharge
import codes.godwill.themis.core.insights.RecurringStatus
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The daily coach's numbers, worked out in code. Synthetic amounts only. */
class DailyCoachTest {
    private fun data(entries: List<LedgerEntry>, asOf: Long, recurring: Recurring? = null, categories: Map<String, String> = emptyMap()) =
        ChatData(DigestDetail(Fx.ledger(entries), categoryOf = { e -> categories[e.key.value.removePrefix("msg:")] }), asOf, recurring)

    private fun spend(k: String, y: Int, m: Int, d: Int, shillings: Long, h: Int = 12) = Fx.entry(k, Fx.ms(y, m, d, h), shillings)

    /** Three complete months (the history starts on 1 August) of 30,000, 36,000 and 33,000: the typical month is 33,000. */
    private val history = listOf(
        spend("a8", 2026, 8, 1, 30_000),
        spend("a9", 2026, 9, 10, 36_000),
        spend("a10", 2026, 10, 10, 33_000),
    )

    @Test
    fun `with a budget, the target is what is left over the days left, the day included`() {
        // 10 December, evening: 4,000 spent before today, 500 today; budget 31,000. 22 days from the 10th.
        val entries = history + spend("d1", 2026, 12, 2, 4_000) + spend("d2", 2026, 12, 10, 500)
        val p = DailyCoach.plan(data(entries, Fx.ms(2026, 12, 10, 21)), CoachKind.EVENING, budgetMinor = 3_100_000)
        assertEquals(AllowanceBasis.BUDGET, p.basis)
        assertEquals((3_100_000L - 400_000L) / 22, p.targetForDay)
        assertEquals(50_000L, p.spentOnDay)
        assertEquals(450_000L, p.monthToDate)
        assertEquals(50_000L - (3_100_000L - 400_000L) / 22, p.dayVsTarget)
        // Tomorrow: what is left after today over the 21 days left.
        assertEquals((3_100_000L - 450_000L) / 21, p.targetNext)
        assertEquals(21, p.daysLeft)
        assertNull(p.overBy)
    }

    @Test
    fun `with no budget, the allowance is the median of the last three complete months`() {
        val p = DailyCoach.plan(data(history, Fx.ms(2026, 12, 10, 21)), CoachKind.EVENING, budgetMinor = null)
        assertEquals(AllowanceBasis.TYPICAL, p.basis)
        assertEquals(3_300_000L, p.allowance)
    }

    @Test
    fun `with no budget and no complete month there is no target`() {
        val p = DailyCoach.plan(data(listOf(spend("d1", 2026, 12, 2, 100)), Fx.ms(2026, 12, 10, 21)), CoachKind.EVENING, budgetMinor = null)
        assertEquals(AllowanceBasis.NONE, p.basis)
        assertNull(p.targetForDay)
        assertNull(p.targetNext)
        assertNull(p.dayVsTarget)
        val facts = DailyCoach.facts(p, FigureBook())
        assertTrue(facts.fields["allowance"] is JsonValue.Str)
    }

    @Test
    fun `already over the allowance the target is zero and the overspend is said`() {
        val entries = history + spend("d1", 2026, 12, 3, 40_000)
        val p = DailyCoach.plan(data(entries, Fx.ms(2026, 12, 10, 21)), CoachKind.EVENING, budgetMinor = 3_000_000)
        assertEquals(0L, p.targetForDay)
        assertEquals(0L, p.targetNext)
        assertEquals(1_000_000L, p.overBy)
    }

    @Test
    fun `on the first of the month nothing has been spent before it`() {
        val entries = history + spend("d1", 2026, 12, 1, 1_000)
        val p = DailyCoach.plan(data(entries, Fx.ms(2026, 12, 1, 21)), CoachKind.EVENING, budgetMinor = 3_100_000)
        assertEquals(3_100_000L / 31, p.targetForDay)
        assertEquals((3_100_000L - 100_000L) / 30, p.targetNext)
    }

    @Test
    fun `on the last evening of the month tomorrow starts a new month with its full allowance`() {
        val entries = history + spend("n1", 2026, 11, 30, 2_000)
        val p = DailyCoach.plan(data(entries, Fx.ms(2026, 11, 30, 21)), CoachKind.EVENING, budgetMinor = 3_100_000)
        assertEquals(3_100_000L, p.targetForDay)
        assertEquals(0, p.daysLeft)
        // December: 31 days, nothing spent yet.
        assertEquals(3_100_000L / 31, p.targetNext)
    }

    @Test
    fun `the morning reviews yesterday and aims today`() {
        val entries = history + spend("d1", 2026, 12, 9, 700) + spend("d2", 2026, 12, 10, 50, h = 6)
        val p = DailyCoach.plan(data(entries, Fx.ms(2026, 12, 10, 7, 30)), CoachKind.MORNING, budgetMinor = 3_100_000)
        assertEquals(LocalDate.of(2026, 12, 9), p.day)
        assertEquals(70_000L, p.spentOnDay)
        // Today's target counts everything up to and including yesterday.
        assertEquals((3_100_000L - 70_000L) / 22, p.targetNext)
    }

    @Test
    fun `transfers, income and refunds are never spending`() {
        val entries = history +
            spend("d1", 2026, 12, 10, 1_000) +
            Fx.entry("t1", Fx.ms(2026, 12, 10), 50_000, kind = EventKind.ACCOUNT_DEBIT, treatment = Treatment.TRANSFER) +
            Fx.entry("i1", Fx.ms(2026, 12, 10), 90_000, kind = EventKind.RECEIPT, treatment = Treatment.INCOME) +
            Fx.entry("r1", Fx.ms(2026, 12, 10), 300, kind = EventKind.MERCHANT_REFUND, treatment = Treatment.REFUND)
        val p = DailyCoach.plan(data(entries, Fx.ms(2026, 12, 10, 21)), CoachKind.EVENING, budgetMinor = 3_100_000)
        assertEquals(100_000L, p.spentOnDay)
        assertEquals(listOf(Fx.key("d1")), p.dayKeys)
    }

    @Test
    fun `recurring payments still due this month come off the allowance first`() {
        val rent = Figure.of("KES", listOf(FigureLine(Fx.key("a9"), Money(1_000_000))))
        val charge = RecurringCharge(
            "ACME LIMITED", false, Cadence.MONTHLY, rent, rent, rent, rent, RecurringStatus.ACTIVE,
            LocalDate.of(2026, 11, 20), LocalDate.of(2026, 12, 20), Basis(Comparison.NONE, 100, 3, Confidence.HIGH),
        )
        val stopped = charge.copy(merchant = "JANE EXAMPLE", status = RecurringStatus.STOPPED)
        val p = DailyCoach.plan(data(history, Fx.ms(2026, 12, 10, 21), Recurring(listOf(charge, stopped))), CoachKind.EVENING, budgetMinor = 3_100_000)
        assertEquals(1_000_000L, p.upcoming)
        assertEquals((3_100_000L - 1_000_000L) / 22, p.targetForDay)
        // Due on the 20th and not paid by the 21st: still owed, once.
        val late = DailyCoach.plan(data(history, Fx.ms(2026, 12, 21, 21), Recurring(listOf(charge))), CoachKind.EVENING, budgetMinor = 3_100_000)
        assertEquals(1_000_000L, late.upcoming)
        // Paid: the next one is in January, so nothing more is expected in December.
        val paid = charge.copy(lastDate = LocalDate.of(2026, 12, 20), nextExpected = LocalDate.of(2027, 1, 20))
        val after = DailyCoach.plan(data(history, Fx.ms(2026, 12, 21, 21), Recurring(listOf(paid))), CoachKind.EVENING, budgetMinor = 3_100_000)
        assertEquals(0L, after.upcoming)
    }

    @Test
    fun `a repeat payment made on the day is planned for, not counted against the day`() {
        // Rent of 10,000 paid on 10 December; 500 of other spending that day. Budget 31,000, nothing before.
        val rentEntry = spend("rent", 2026, 12, 10, 10_000)
        val other = spend("d2", 2026, 12, 10, 500)
        val line = Figure.of("KES", listOf(FigureLine(rentEntry.key, Money(1_000_000))))
        val charge = RecurringCharge(
            "ACME LIMITED", false, Cadence.MONTHLY, line, line, line, line, RecurringStatus.ACTIVE,
            LocalDate.of(2026, 12, 10), LocalDate.of(2027, 1, 10), Basis(Comparison.NONE, 100, 3, Confidence.HIGH),
        )
        val p = DailyCoach.plan(data(history + rentEntry + other, Fx.ms(2026, 12, 10, 21), Recurring(listOf(charge))), CoachKind.EVENING, budgetMinor = 3_100_000)
        val target = (3_100_000L - 1_000_000L) / 22
        assertEquals(target, p.targetForDay)
        assertEquals(50_000L - target, p.dayVsTarget, "the day reads as over by the rent")
        assertEquals(1_050_000L, p.spentOnDay)
    }

    @Test
    fun `the month the history starts in, part way through, is not a complete month`() {
        // Messages begin on 28 October; three days of 1,000 and one in November. Now: 10 November.
        val e = (28..30).map { spend("p$it", 2026, 10, it, 1_000) } + spend("n1", 2026, 11, 2, 1_000)
        val p = DailyCoach.plan(data(e, Fx.ms(2026, 11, 10, 21)), CoachKind.EVENING, budgetMinor = null)
        assertEquals(AllowanceBasis.NONE, p.basis)
        assertNull(p.targetNext)
    }

    @Test
    fun `a complete month with nothing out counts as zero`() {
        // History from 1 September; nothing out in October.
        val e = listOf(spend("s1", 2026, 9, 1, 30_000), spend("n1", 2026, 11, 2, 1_000))
        val p = DailyCoach.plan(data(e, Fx.ms(2026, 12, 10, 21)), CoachKind.EVENING, budgetMinor = null)
        assertEquals(AllowanceBasis.TYPICAL, p.basis)
        // September 30,000, October 0, November 1,000: the median is 1,000.
        assertEquals(100_000L, p.allowance)
    }

    @Test
    fun `a usual day is the median of the 28 before, zero days included`() {
        val entries = history + (1..10).map { spend("u$it", 2026, 11, 20 + it % 10, 1_000) }
        val p = DailyCoach.plan(data(entries, Fx.ms(2026, 12, 10, 21)), CoachKind.EVENING, budgetMinor = null)
        // Most of the 28 days have nothing: the median day is nothing.
        assertEquals(0L, p.usualDay)
    }

    @Test
    fun `unlabelled payments this month are counted`() {
        val entries = history + spend("d1", 2026, 12, 2, 100) + spend("d2", 2026, 12, 3, 100)
        val p = DailyCoach.plan(data(entries, Fx.ms(2026, 12, 10, 21), categories = mapOf("d1" to "food.groceries")), CoachKind.EVENING, null)
        assertEquals(1, p.unlabelled)
    }

    @Test
    fun `every figure the model reads is a reference in the book, with the app's value`() {
        val entries = history + spend("d1", 2026, 12, 2, 4_000)
        val p = DailyCoach.plan(data(entries, Fx.ms(2026, 12, 10, 21)), CoachKind.EVENING, budgetMinor = 3_100_000)
        val book = FigureBook()
        val facts = DailyCoach.facts(p, book)
        val target = (facts.fields["daily_target_from_next_day"] as JsonValue.Obj).fields["ref"] as JsonValue.Str
        assertEquals(Money(p.targetNext!!), (book[target.value]!!.value as ChatValue.Amount).money)
        val month = (facts.fields["spent_this_month"] as JsonValue.Obj).fields["ref"] as JsonValue.Str
        assertEquals(listOf(Fx.key("d1")), book[month.value]!!.entries)
        // The message carries the facts and not a single amount outside a reference's value.
        val msg = Json.render(CoachPrompt.message(p, FigureBook(), Fx.ms(2026, 12, 10, 21)))
        assertTrue("daily_target_from_next_day" in msg)
    }

    @Test
    fun `another currency is left out of the shilling target`() {
        val entries = history + spend("d1", 2026, 12, 10, 1_000) + Fx.card("c1", Fx.ms(2026, 12, 10), 20, "ACME LIMITED", currency = "USD")
        val p = DailyCoach.plan(data(entries, Fx.ms(2026, 12, 10, 21)), CoachKind.EVENING, budgetMinor = 3_100_000)
        assertEquals(100_000L, p.spentOnDay)
        assertEquals(Provider.AIRTEL_MONEY, entries.first { it.key == Fx.key("d1") }.account)
    }
}
