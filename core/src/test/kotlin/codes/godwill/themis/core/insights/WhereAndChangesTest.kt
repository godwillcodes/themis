package codes.godwill.themis.core.insights

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.insights.Fx.card
import codes.godwill.themis.core.insights.Fx.entry
import codes.godwill.themis.core.insights.Fx.kes
import codes.godwill.themis.core.insights.Fx.merchantId
import codes.godwill.themis.core.insights.Fx.ms
import codes.godwill.themis.core.insights.Fx.personId
import codes.godwill.themis.core.insights.Fx.send
import codes.godwill.themis.core.engine.Treatment
import kotlin.test.Test
import kotlin.test.assertEquals

class WhereAndChangesTest {
    private val cats = mapOf(
        "a1" to "transport.ride_hailing", "a2" to "food.groceries", "a3" to "people.support", "b1" to "transport.ride_hailing",
        "b2" to "transport.ride_hailing", "h0" to "home.rent", "j1" to "transport.ride_hailing", "d1" to "transport.ride_hailing",
    )

    private val ledger = Fx.ledger(
        listOf(
            entry("h0", ms(2025, 12, 1, 9), 100, name = "EXAMPLE LANDLORD"), // starts the history
            entry("d1", ms(2025, 12, 3), 3000, name = "RIDES CO"),
            entry("j1", ms(2026, 1, 4), 2000, name = "RIDES CO"),
            entry("b1", ms(2026, 2, 5), 2000, name = "RIDES CO"),
            entry("b2", ms(2026, 2, 25), 9999, name = "RIDES CO"), // after the same days of February: not compared
            card("a1", ms(2026, 3, 2), 1000, "RIDES CO"),
            card("a2", ms(2026, 3, 4), 3000, "EXAMPLE GROCER"),
            send("a3", ms(2026, 3, 6), 1000, "0700000041"),
            entry("r1", ms(2026, 3, 10), 500, EventKind.MERCHANT_REFUND, Provider.ABSA, Treatment.REFUND, refundOf = "a2"),
            entry("t1", ms(2026, 3, 11), 7000, EventKind.SEND_TO_PERSON, treatment = Treatment.TRANSFER, number = "0700000001"),
            card("late", ms(2026, 3, 25), 400, "EXAMPLE GROCER"), // after now
        ),
    )
    private val asOf = ms(2026, 3, 20)

    @Test
    fun `where it goes - net spending by group, with shares and the same days of last month`() {
        val w = whereItGoes(Fx.ctx(ledger, asOf, cats))
        assertEquals(kes(4500), w.total.total) // 1000 + 3000 + 1000 - 500; the transfer and the later payment are out
        assertEquals(kes(2000), w.previousTotal.total) // b1 only: b2 is after 20 February noon
        val top = w.groups.getValue(Dimension.TOP_CATEGORY).associateBy { it.group }
        assertEquals(kes(2500), top.getValue("food").current.total) // the refund is booked against groceries
        assertEquals(kes(1000), top.getValue("transport").current.total)
        assertEquals(kes(2000), top.getValue("transport").previous.total)
        assertEquals(kes(-1000), top.getValue("transport").change)
        assertEquals(2222, top.getValue("transport").shareBp)
        assertEquals(10_000, top.getValue("transport").previousShareBp)
        assertEquals(5556, top.getValue("food").shareBp)
        assertEquals(listOf("food", "people", "transport"), w.groups.getValue(Dimension.TOP_CATEGORY).map { it.group })
        val merchants = w.groups.getValue(Dimension.MERCHANT).associateBy { it.group }
        assertEquals(kes(2500), merchants.getValue(merchantId("EXAMPLE GROCER")).current.total)
        val people = w.groups.getValue(Dimension.PERSON)
        assertEquals(listOf(personId("0700000041")), people.map { it.group })
        // Merchants and people together make up the month.
        assertEquals(10_000, (w.groups.getValue(Dimension.MERCHANT) + people).sumOf { it.shareBp }, "shares add up")
        Fx.assertTraces(w, ledger)
    }

    @Test
    fun `the same days of last month are like for like, and the whole month on the last day`() {
        val c = Fx.ctx(ledger, ms(2026, 3, 15, 8))
        val w = c.sameDays(c.month.minusMonths(1))
        assertEquals(ms(2026, 2, 1, 0), w.fromMs)
        assertEquals(ms(2026, 2, 15, 8) + 1, w.untilMs)
        val end = Fx.ctx(ledger, ms(2026, 3, 31, 23, 59))
        val full = end.sameDays(end.month.minusMonths(1))
        assertEquals(ms(2026, 3, 1, 0), full.untilMs)
        // 30 April: the last day, so all of March, 31 days, is compared.
        val april = Fx.ctx(ledger, ms(2026, 4, 30, 10))
        assertEquals(ms(2026, 4, 1, 0), april.sameDays(april.month.minusMonths(1)).untilMs)
        // 31 March against February: cut at the end of February.
        val m31 = Fx.ctx(ledger, ms(2026, 3, 30, 10))
        assertEquals(ms(2026, 3, 1, 0), m31.sameDays(m31.month.minusMonths(1)).untilMs)
    }

    @Test
    fun `what changed - against last month and the three-month average, in shillings and share`() {
        val l = Fx.ledger(
            listOf(
                entry("d1", ms(2025, 12, 1, 9), 3000, name = "RIDES CO"),
                entry("j1", ms(2026, 1, 4), 2000, name = "RIDES CO"),
                entry("b1", ms(2026, 2, 5), 1000, name = "RIDES CO"),
                entry("a1", ms(2026, 3, 2), 3000, name = "RIDES CO"),
                entry("a2", ms(2026, 3, 3), 1000, name = "EXAMPLE GROCER"),
                entry("u1", ms(2026, 3, 3), 50), // no name, no category: never a mover
            ),
        )
        val ch = changes(Fx.ctx(l, ms(2026, 3, 20), mapOf("d1" to "transport.ride_hailing", "j1" to "transport.ride_hailing", "b1" to "transport.ride_hailing", "a1" to "transport.ride_hailing")))
        assertEquals(3, ch.baselineMonths)
        val t = ch.vsPrevious.getValue(Dimension.TOP_CATEGORY).single()
        assertEquals("transport", t.group)
        assertEquals(kes(2000), t.change)
        assertEquals(kes(6000), t.baseline.total)
        assertEquals(kes(2000), t.baselineAverage)
        assertEquals(kes(1000), t.changeVsAverage)
        assertEquals(7407, t.shareBp) // 3000 of 4050
        assertEquals(10_000, t.previousShareBp)
        val wholeMonthBp = 10_000
        assertEquals(7407 - wholeMonthBp, t.shareChangeBp)
        val merchants = ch.vsPrevious.getValue(Dimension.MERCHANT).map { it.group }
        assertEquals(listOf(merchantId("RIDES CO"), merchantId("EXAMPLE GROCER")), merchants)
        Fx.assertTraces(ch, l)
    }

    @Test
    fun `with seven weeks of history every month-on-month comparison says LOW`() {
        val start = ms(2026, 2, 1, 9)
        val entries = (0 until 49).map { d -> entry("e$d", start + d * DAY_MS, 100, name = "RIDES CO") }
        val l = Fx.ledger(entries)
        val now = start + 48 * DAY_MS
        val all = Insights.compute(Fx.input(l, now, entries.associate { it.key.value.removePrefix("msg:") to "transport.ride_hailing" }))
        assertEquals(49, all.daysOfHistory)
        assertEquals(Confidence.LOW, all.whereItGoes.basis.confidence)
        assertEquals(true, all.whereItGoes.groups.values.flatten().all { it.basis.confidence == Confidence.LOW })
        assertEquals(true, all.changes.vsPrevious.values.flatten().all { it.basisPrevious.confidence == Confidence.LOW })
        assertEquals(true, all.changes.vsAverage.values.flatten().all { it.basisAverage.confidence == Confidence.LOW })
        assertEquals(1, all.changes.baselineMonths) // only February is covered, so the average is not a three-month one
    }
}
