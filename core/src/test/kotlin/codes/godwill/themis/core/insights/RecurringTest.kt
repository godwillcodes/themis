package codes.godwill.themis.core.insights

import codes.godwill.themis.core.insights.Fx.card
import codes.godwill.themis.core.insights.Fx.entry
import codes.godwill.themis.core.insights.Fx.kes
import codes.godwill.themis.core.insights.Fx.merchantId
import codes.godwill.themis.core.insights.Fx.ms
import codes.godwill.themis.core.insights.Fx.personId
import codes.godwill.themis.core.insights.Fx.send
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class RecurringTest {
    private val entries = buildList {
        add(entry("h0", ms(2025, 12, 1, 8), 10, name = "EXAMPLE SHOP"))
        // Monthly, latest price up by about 9%.
        listOf(ms(2025, 12, 5), ms(2026, 1, 5), ms(2026, 2, 5)).forEachIndexed { i, t -> add(card("tv$i", t, 1100, "EXAMPLE STREAMING")) }
        add(card("tv3", ms(2026, 3, 5), 1200, "EXAMPLE STREAMING"))
        // Weekly, last seen early February: stopped.
        listOf(5, 12, 19, 26).forEach { d -> add(card("gym$d", ms(2026, 1, d), 500, "EXAMPLE GYM")) }
        add(card("gym32", ms(2026, 2, 2), 500, "EXAMPLE GYM"))
        // Weekly, first seen this month: new.
        listOf(2, 9, 16).forEach { d -> add(card("news$d", ms(2026, 3, d), 300, "EXAMPLE NEWS")) }
        // Monthly to a person: active.
        listOf(1, 2, 3).forEach { m -> add(send("rent$m", ms(2026, m, 1), 20_000, "0700000095")) }
        // Irregular: never recurring.
        listOf(3, 4, 6, 9, 10, 15, 16, 17).forEach { d -> add(card("ride$d", ms(2026, 3, d), 450, "RIDES CO")) }
    }
    private val ledger = Fx.ledger(entries)

    @Test
    fun `recurring charges - cadence, status and price change from the owner's own history`() {
        val r = recurring(Fx.ctx(ledger, ms(2026, 3, 20)))
        val by = r.charges.associateBy { it.merchant }
        assertEquals(setOf(merchantId("EXAMPLE STREAMING"), merchantId("EXAMPLE GYM"), merchantId("EXAMPLE NEWS"), personId("0700000095")), by.keys)

        val tv = by.getValue(merchantId("EXAMPLE STREAMING"))
        assertEquals(Cadence.MONTHLY, tv.cadence)
        assertEquals(RecurringStatus.CHANGED_PRICE, tv.status)
        assertEquals(kes(1100), tv.previous.total)
        assertEquals(kes(1200), tv.latest.total)
        assertEquals(kes(1100), tv.typical.total)
        assertEquals(4, tv.occurrences.lines.size)
        assertEquals(Confidence.HIGH, tv.basis.confidence) // four charges over 110 days

        val gym = by.getValue(merchantId("EXAMPLE GYM"))
        assertEquals(Cadence.WEEKLY, gym.cadence)
        assertEquals(RecurringStatus.STOPPED, gym.status)
        assertEquals(LocalDate.of(2026, 2, 2), gym.lastDate)

        val news = by.getValue(merchantId("EXAMPLE NEWS"))
        assertEquals(RecurringStatus.NEW, news.status)
        assertEquals(LocalDate.of(2026, 3, 23), news.nextExpected)
        assertEquals(Confidence.MEDIUM, news.basis.confidence)

        val rent = by.getValue(personId("0700000095"))
        assertEquals(true, rent.isPerson)
        assertEquals(RecurringStatus.ACTIVE, rent.status) // an earlier one could not have been seen, so not new
        Fx.assertTraces(r, ledger)
    }

    @Test
    fun `a monthly charge seen twice is LOW, and a short history never calls one new`() {
        val l = Fx.ledger(listOf(card("a", ms(2026, 2, 5), 999, "EXAMPLE APP"), card("b", ms(2026, 3, 5), 999, "EXAMPLE APP")))
        val c = recurring(Fx.ctx(l, ms(2026, 3, 10))).charges.single()
        assertEquals(Confidence.LOW, c.basis.confidence)
        assertEquals(RecurringStatus.ACTIVE, c.status)
    }
}
