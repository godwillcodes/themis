package codes.godwill.themis.core.insights

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.engine.Gap
import codes.godwill.themis.core.engine.ReviewItem
import codes.godwill.themis.core.engine.ReviewReason
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.insights.Fx.card
import codes.godwill.themis.core.insights.Fx.entry
import codes.godwill.themis.core.insights.Fx.kes
import codes.godwill.themis.core.insights.Fx.key
import codes.godwill.themis.core.insights.Fx.ms
import codes.godwill.themis.core.insights.Fx.personId
import codes.godwill.themis.core.insights.Fx.send
import kotlin.test.Test
import kotlin.test.assertEquals

class PeoplePlacesPurposesTest {

    @Test
    fun `who do I pay - ranked by total and by frequency, split by purpose`() {
        val l = Fx.ledger(
            listOf(
                send("a1", ms(2026, 3, 1), 100, "0700000099"),
                send("a2", ms(2026, 3, 2), 100, "+254 700 000 099"), // the same person, written differently
                send("a3", ms(2026, 3, 3), 100, "0700000099"),
                send("b1", ms(2026, 3, 4), 1000, "0700000098"),
                send("own", ms(2026, 3, 5), 5000, "0700000001", treatment = Treatment.TRANSFER),
                card("m1", ms(2026, 3, 5), 300, "EXAMPLE SHOP"),
            ),
        )
        val p = people(Fx.ctx(l, ms(2026, 3, 10), mapOf("a1" to "people.support", "a2" to "people.support")))
        assertEquals(listOf(personId("0700000098"), personId("0700000099")), p.byTotal.map { it.person })
        assertEquals(listOf(personId("0700000099"), personId("0700000098")), p.byFrequency)
        val a = p.byTotal.last()
        assertEquals(3, a.count)
        assertEquals(listOf("people.support" to kes(200), null to kes(100)), a.byCategory.map { it.first to it.second.total })
        Fx.assertTraces(p, l)
    }

    @Test
    fun `where and in what currency - card places and foreign charges on their own`() {
        val l = Fx.ledger(
            listOf(
                card("k1", ms(2026, 3, 1), 500, "EXAMPLE SHOP", location = "Nairobi", country = "KE"),
                card("k2", ms(2026, 3, 2), 300, "EXAMPLE CAFE", location = " NAIROBI ", country = "ke"),
                card("k3", ms(2026, 3, 3), 100, "EXAMPLE KIOSK"),
                card("f1", ms(2026, 2, 3), 20, "EXAMPLE SITE", location = "London", country = "GB", currency = "GBP"),
                card("f2", ms(2026, 3, 3), 15, "EXAMPLE SITE", location = "London", country = "GB", currency = "GBP"),
            ),
        )
        val p = places(Fx.ctx(l, ms(2026, 3, 10)))
        val ke = p.cardPlaces.single { it.currency == "KES" }
        assertEquals("KE" to "NAIROBI", ke.country to ke.location)
        assertEquals(kes(800), ke.spent.total)
        assertEquals(1, p.cardWithoutPlace)
        val gbp = p.foreign.single()
        assertEquals("GBP", gbp.currency)
        assertEquals(Money(3500, "GBP"), gbp.spent.total)
        assertEquals(Money(1500, "GBP"), gbp.thisMonth.total)
        assertEquals(listOf("GB"), gbp.countries)
        // Foreign charges never reach shilling totals.
        assertEquals(kes(900), whereItGoes(Fx.ctx(l, ms(2026, 3, 10))).total.total)
        Fx.assertTraces(p, l)
    }

    @Test
    fun `why - totals by purpose, with the noted part, never reading a note`() {
        val l = Fx.ledger(
            listOf(
                card("w1", ms(2026, 3, 1), 1000, "EXAMPLE CAFE"),
                card("w2", ms(2026, 3, 2), 500, "EXAMPLE CAFE"),
                send("f1", ms(2026, 3, 3), 2000, "0700000099"),
                card("u1", ms(2026, 3, 4), 500, "EXAMPLE KIOSK"),
            ),
        )
        // A note whose text would break anything that tried to parse it.
        val notes = mapOf(key("w1") to "\u0000{not:json", key("f1") to "")
        val p = purposes(
            InsightContext.of(
                Fx.input(l, ms(2026, 3, 10), mapOf("w1" to "work.work_costs", "w2" to "work.work_costs", "f1" to "people.support"), notes = notes),
            ),
        )
        val top = p.byPurpose.getValue(Dimension.TOP_CATEGORY).associateBy { it.purpose }
        assertEquals(kes(1500), top.getValue("work").spent.total)
        assertEquals(kes(1000), top.getValue("work").noted.total)
        assertEquals(kes(2000), top.getValue("people").noted.total)
        assertEquals(kes(500), top.getValue(null).spent.total)
        assertEquals(listOf("people", "work", null), p.byPurpose.getValue(Dimension.TOP_CATEGORY).map { it.purpose })
        assertEquals(kes(3000), p.noted.total)
        assertEquals(5000, top.getValue("people").shareBp)
        Fx.assertTraces(p, l)
    }

    @Test
    fun `how complete - category coverage, unexplained balance change, how each account was checked, review`() {
        val l = Fx.ledger(
            listOf(
                send("s1", ms(2026, 3, 1), 900, "0700000099"),
                send("s2", ms(2026, 3, 2), 100, "0700000099"),
                card("c1", ms(2026, 3, 3), 1000, "EXAMPLE SHOP"),
                entry("r1", ms(2026, 3, 4), 50, EventKind.RECEIPT, treatment = Treatment.INCOME),
                entry("old", ms(2026, 2, 4), 50, EventKind.PAYMENT, Provider.AIRTEL_MONEY),
            ),
            gaps = listOf(Gap(key("s1"), key("s2"), Money(-1234)), Gap(key("s2"), key("r1"), Money(500), reasonCode = "missing")),
            review = listOf(ReviewItem(ReviewReason.BALANCE_GAP, listOf(key("s1"), key("s2"))), ReviewItem(ReviewReason.ONE_SIDED_TRANSFER, listOf(key("r1")))),
        )
        val c = completeness(Fx.ctx(l, ms(2026, 3, 10), mapOf("s1" to "people.support", "old" to "bills.airtime_data")))
        assertEquals(kes(900), c.categorised.total)
        assertEquals(kes(1100), c.uncategorised.total)
        assertEquals(4500, c.categorisedShareBp)
        assertEquals(4634, c.historyCategorisedShareBp) // 950 of 2,050
        assertEquals(Money(-734), c.unexplainedBalanceChange.total)
        assertEquals(
            listOf(Completeness.methodOf(Provider.AIRTEL_MONEY) to 3, Completeness.methodOf(Provider.ABSA) to 1),
            c.accounts.map { it.method to it.entries },
        )
        assertEquals(CheckMethod.BALANCE_CHECKED, c.accounts.first().method)
        assertEquals(CheckMethod.FROM_ALERTS, c.accounts.last().method)
        assertEquals(2, c.accounts.first().gaps)
        assertEquals(1, c.accounts.first().gapsExplained)
        assertEquals(2, c.reviewTotal)
        assertEquals(3, c.reviewEntries.size)
        Fx.assertTraces(c, l)
    }
}
