package codes.godwill.themis.core.insights

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.MatchBasis
import codes.godwill.themis.core.engine.ReviewItem
import codes.godwill.themis.core.engine.ReviewReason
import codes.godwill.themis.core.engine.Transfer
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.insights.Fx.card
import codes.godwill.themis.core.insights.Fx.entry
import codes.godwill.themis.core.insights.Fx.kes
import codes.godwill.themis.core.insights.Fx.key
import codes.godwill.themis.core.insights.Fx.merchantId
import codes.godwill.themis.core.insights.Fx.ms
import codes.godwill.themis.core.insights.Fx.send
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Retests for review findings on the insights: each failed before its fix. */
class ReviewFixesTest {

    @Test
    fun `no comparison with last month when the history does not reach back to it`() {
        // History starts on 1 May; nothing is known of April.
        val es = (1..10).map { card("c$it", ms(2026, 5, it), 1000, "EXAMPLE GROCER") } +
            send("s1", ms(2026, 5, 4), 500, "0700000011", fee = 13)
        val all = Insights.compute(Fx.input(Fx.ledger(es), ms(2026, 5, 10, 18)))
        val obs = observations(all)
        assertEquals(emptyList(), obs.filter { it.kind == InsightKind.MOVER_VS_PREVIOUS })
        assertFalse(all.changes.previousCovered)
        assertFalse(all.movingMoneyCost.previousCovered)
        assertTrue(all.changes.vsPrevious.values.all { it.isEmpty() })
        val fees = obs.single { it.kind == InsightKind.FEES }
        assertFalse("previous" in fees.values, "no previous figure")
        assertFalse("{previous}" in fees.template, "the template does not compare with last month")
        assertEquals(0, fees.magnitudeBp, "nothing changed that can be measured")
    }

    @Test
    fun `with last month covered the fees observation compares`() {
        val es = listOf(
            send("p1", ms(2026, 4, 1, 9), 500, "0700000011", fee = 13),
            send("s1", ms(2026, 5, 4), 500, "0700000011", fee = 25),
        )
        val all = Insights.compute(Fx.input(Fx.ledger(es), ms(2026, 5, 10, 18)))
        assertTrue(all.movingMoneyCost.previousCovered)
        val fees = observations(all).single { it.kind == InsightKind.FEES }
        assertEquals(Templates.FEES, fees.template)
        assertTrue("previous" in fees.values)
    }

    @Test
    fun `a price rise of more than a quarter is a changed price, not a stopped payment`() {
        val es = listOf(1, 2, 3).map { card("n$it", ms(2026, it, 5), 1000, "EXAMPLE STREAMING") } +
            listOf(4, 5).map { card("n$it", ms(2026, it, 5), 1400, "EXAMPLE STREAMING") }
        val all = Insights.compute(Fx.input(Fx.ledger(es), ms(2026, 5, 20)))
        val r = all.recurring.charges.single()
        assertEquals(RecurringStatus.CHANGED_PRICE, r.status)
        assertEquals(kes(1000), r.previous.total)
        assertEquals(kes(1400), r.latest.total)
        assertEquals(key("n5"), r.latest.lines.single().key)
        assertEquals(java.time.LocalDate.of(2026, 5, 5), r.lastDate)
        assertEquals(5, r.occurrences.lines.size)
        val o = observations(all).single { it.kind.name.startsWith("RECURRING") }
        assertEquals(InsightKind.RECURRING_CHANGED_PRICE, o.kind)
        Fx.assertTraces(all.recurring, Fx.ledger(es))
    }

    @Test
    fun `a payment at the old price that then stops at the new price is stopped`() {
        val es = listOf(1, 2, 3).map { card("n$it", ms(2026, it, 5), 1000, "EXAMPLE STREAMING") } +
            card("n4", ms(2026, 4, 5), 1400, "EXAMPLE STREAMING")
        val r = Insights.compute(Fx.input(Fx.ledger(es), ms(2026, 6, 20))).recurring.charges.single()
        assertEquals(RecurringStatus.STOPPED, r.status)
        assertEquals(java.time.LocalDate.of(2026, 4, 5), r.lastDate)
    }

    @Test
    fun `one send is priced only from recent sends, and the wording is per person each day`() {
        val day = ms(2026, 5, 3)
        val es = listOf(
            send("old", ms(2025, 12, 1), 5000, "0700000003", fee = 10), // before the tariff rose, five months ago
            send("a1", day, 1000, "0700000001", fee = 30), send("a2", day + 60_000, 1000, "0700000001", fee = 30),
            send("a3", day + 120_000, 1000, "0700000001", fee = 30),
            send("new", ms(2026, 4, 20), 3000, "0700000004", fee = 60),
        )
        val m = Insights.compute(Fx.input(Fx.ledger(es), ms(2026, 5, 10))).movingMoneyCost
        val g = m.smallSends.single()
        assertEquals(kes(60), g.oneSendFee.total)
        assertEquals(key("new"), g.oneSendFee.lines.single().key)
        assertEquals(kes(30), g.avoidable)

        val two = listOf(
            send("a1", day, 1000, "0700000001", fee = 13), send("a2", day + 60_000, 1000, "0700000001", fee = 13),
            send("b1", day, 1000, "0700000002", fee = 13), send("b2", day + 60_000, 1000, "0700000002", fee = 13),
            send("big", ms(2026, 4, 1), 2000, "0700000003", fee = 5),
        )
        val all = Insights.compute(Fx.input(Fx.ledger(two), ms(2026, 5, 10)))
        assertEquals(2, all.movingMoneyCost.smallSends.size)
        val o = observations(all).single { it.kind == InsightKind.AVOIDABLE_FEES }
        assertTrue("per person each day" in o.template)
        assertTrue("about" in o.template, "labelled an estimate")
        assertEquals(2, (o.values.getValue("count") as InsightValue.Count).count, "the count is of person-days, as the template says")
    }

    @Test
    fun `no three-month average with fewer than three months of history`() {
        val es = listOf(
            card("a0", ms(2026, 4, 1, 0, 30), 10, "EXAMPLE SHOP"),
            card("a", ms(2026, 4, 2), 1000, "EXAMPLE GROCER"), card("b", ms(2026, 5, 2), 1000, "EXAMPLE GROCER"),
            card("c", ms(2026, 6, 2), 5000, "EXAMPLE GROCER"),
        )
        val all = Insights.compute(Fx.input(Fx.ledger(es), ms(2026, 6, 10)))
        assertEquals(2, all.changes.baselineMonths)
        assertEquals(emptyList(), observations(all).filter { it.kind == InsightKind.MOVER_VS_AVERAGE })
        assertTrue(all.changes.vsAverage.values.all { it.isEmpty() })
    }

    private fun topUps(amounts: List<Pair<Long, Long>>): Pair<List<LedgerEntry>, List<Transfer>> {
        val es = mutableListOf<LedgerEntry>()
        val ts = mutableListOf<Transfer>()
        for ((i, p) in amounts.withIndex()) {
            val (at, amt) = p
            es += entry("o$i", at, amt, EventKind.ACCOUNT_DEBIT, Provider.ABSA, Treatment.TRANSFER)
            es += entry("t$i", at + 60_000, amt, EventKind.RECEIPT, Provider.AIRTEL_MONEY, Treatment.TRANSFER)
            ts += Transfer(key("o$i"), key("t$i"), MatchBasis.REFERENCE)
        }
        return es to ts
    }

    @Test
    fun `the typical top-up this month is this month's`() {
        val (es, ts) = topUps(listOf(ms(2026, 3, 1) to 100L, ms(2026, 3, 6) to 100L, ms(2026, 3, 11) to 100L, ms(2026, 5, 4) to 5000L, ms(2026, 5, 5) to 5000L))
        val all = Insights.compute(Fx.input(Fx.ledger(es, ts), ms(2026, 5, 20)))
        val o = observations(all).single { it.kind == InsightKind.WALLET_TOP_UPS }
        assertEquals(kes(5000), (o.values.getValue("typical") as InsightValue.Amount).figure.total)
        assertEquals(kes(5000), all.walletFunding.typicalThisMonth.total)
        assertEquals(kes(100), all.walletFunding.typical.total, "the whole history's typical is still there, named as such")
    }

    @Test
    fun `a charge categorised as fees is in the fees figure and not in spending groups`() {
        val es = listOf(
            card("a", ms(2026, 5, 2), 1000, "EXAMPLE GROCER"),
            entry("chg", ms(2026, 5, 3), 150, EventKind.ACCOUNT_DEBIT, Provider.ABSA, name = "MONTHLY SERVICE CHARGE"),
            send("s", ms(2026, 5, 4), 500, "0700000011", fee = 13),
        )
        val l = Fx.ledger(es)
        val all = Insights.compute(Fx.input(l, ms(2026, 5, 10), mapOf("a" to "food.groceries", "chg" to "fees")))
        val f = all.movingMoneyCost
        assertTrue(f.fees.lines.any { it.key == key("chg") && it.amount == kes(150) }, "the charge is a fee")
        assertEquals(kes(163), f.fees.total)
        assertEquals(listOf(key("chg")), f.charges.lines.map { it.key })
        assertFalse(f.sent.lines.any { it.key == key("chg") }, "a charge is not money sent")
        val w = all.whereItGoes
        assertTrue(w.groups.values.flatten().none { it.group == "fees" })
        val spendingFigures = listOf(w.total, w.previousTotal) + w.groups.values.flatten().flatMap { listOf(it.current, it.previous) }
        assertTrue(spendingFigures.none { fig -> fig.lines.any { it.key == key("chg") } }, "not in spending")
        assertEquals(f.charges, w.feeCharges, "where-it-goes leaves out exactly what the fees figure carries")
        assertEquals(kes(1500), w.total.total)
        assertEquals(10_000, w.groups.getValue(Dimension.TOP_CATEGORY).sumOf { it.shareBp }.let { if (it in 9_999..10_001) 10_000 else it })
        // The two never disagree: what where-it-goes leaves out as fees is exactly the charges on the fees figure.
        val net = InsightContext.of(Fx.input(l, ms(2026, 5, 10), mapOf("a" to "food.groceries", "chg" to "fees"))).let { it.figure(it.netIn(it.monthToDate)) }
        assertEquals(net.total, w.total.total + f.charges.total)
        assertTrue(all.changes.vsPrevious.values.flatten().none { it.group == "fees" })
        Fx.assertTraces(f, l)
        Fx.assertTraces(w, l)
    }

    @Test
    fun `an approximate time is left out of the hour of day and late night, not the day`() {
        val approx = entry("x", ms(2026, 3, 2, 23, 0), 400).copy(timeIsApproximate = true)
        val exact = entry("y", ms(2026, 3, 2, 10, 0), 100)
        val t = timing(Fx.ctx(Fx.ledger(listOf(approx, exact)), ms(2026, 3, 3)))
        assertEquals(0, t.lateNight.lines.size)
        assertEquals(0, t.byHour[23].lines.size)
        assertEquals(kes(500), t.byDayOfWeek.getValue(java.time.DayOfWeek.MONDAY).total)
        assertEquals(kes(500), t.byDayOfMonth[1].total)
        assertEquals(1, t.approximateTimes)
        assertEquals(0, t.lateNightShareBp)
    }

    @Test
    fun `payments per week are over the group's own span`() {
        val es = (0 until 52).map { card("f$it", ms(2025, 6, 1) + it * 7L * DAY_MS, 100, "EXAMPLE FILLER") } +
            (1..5).map { card("r$it", ms(2026, 5, 25 + it), 500, "EXAMPLE RIDES") }
        val h = Insights.compute(Fx.input(Fx.ledger(es), ms(2026, 5, 31, 20))).habits.byDimension.getValue(Dimension.MERCHANT)
        assertEquals(5.0, h.first { it.group == merchantId("EXAMPLE RIDES") }.perWeek, 1e-9) // five in five days: at least a week
        assertEquals(52 / (358 / 7.0), h.first { it.group == merchantId("EXAMPLE FILLER") }.perWeek, 1e-9) // 52 over 357 days plus one
    }

    @Test
    fun `how long a top-up lasts counts the ones still lasting as at least so far`() {
        val (es, ts) = topUps(listOf(ms(2026, 3, 1) to 1000L, ms(2026, 3, 5) to 1000L, ms(2026, 3, 10) to 1000L))
        val spend = send("s1", ms(2026, 3, 2, 12, 5), 1000, "0700000011")
        val all = Insights.compute(Fx.input(Fx.ledger(es + spend, ts), ms(2026, 3, 20, 12, 30)))
        val w = all.walletFunding
        assertEquals(listOf(1L, null, null), w.topUps.map { it.lastedDays })
        assertEquals(2, w.stillLasting)
        assertEquals(10L, w.medianDaysLasted) // 1, at least 10, at least 15
        assertTrue(w.medianDaysLastedIsAtLeast)
        val o = observations(all).single { it.kind == InsightKind.WALLET_LASTS }
        assertEquals(Templates.WALLET_LASTS_AT_LEAST, o.template)
    }

    @Test
    fun `counts in the text are plural keys, so one item reads as one item`() {
        val l = Fx.ledger(
            listOf(entry("in", ms(2026, 3, 2), 100, EventKind.RECEIPT, treatment = Treatment.INCOME)),
            review = listOf(ReviewItem(ReviewReason.UNCONFIRMED_TRANSFER, listOf(key("in")))),
        )
        val o = observations(Insights.compute(Fx.input(l, ms(2026, 3, 3)))).single { it.kind == InsightKind.REVIEW_WAITING }
        assertFalse(Regex("""\{count\} items""").containsMatchIn(o.template), "the noun is not written after the number")
        val c = o.values.getValue("count") as InsightValue.Count
        assertEquals(1, c.count)
        assertEquals(CountNoun.ITEMS, c.noun)
        // Every count that a noun follows carries the noun as a plural key.
        val noun = Regex("""\{[a-z_]*(count|days)\} (items?|times?|payments?|days?|weekdays?|failed|attempts?|groups?)\b""")
        for (t in Templates.ALL) assertFalse(noun.containsMatchIn(t), "no noun after a count in: $t")
    }
}
