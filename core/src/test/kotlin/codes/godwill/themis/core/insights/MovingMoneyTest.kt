package codes.godwill.themis.core.insights

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.engine.MatchBasis
import codes.godwill.themis.core.engine.Transfer
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.insights.Fx.card
import codes.godwill.themis.core.insights.Fx.entry
import codes.godwill.themis.core.insights.Fx.kes
import codes.godwill.themis.core.insights.Fx.key
import codes.godwill.themis.core.insights.Fx.ms
import codes.godwill.themis.core.insights.Fx.send
import kotlin.test.Test
import kotlin.test.assertEquals

class MovingMoneyTest {

    @Test
    fun `cost of moving money - fees, share of money sent, by kind, and same-day sends priced by printed fees`() {
        val l = Fx.ledger(
            listOf(
                send("f1", ms(2026, 2, 1), 2000, "0700000098", fee = 30),
                send("f2", ms(2026, 2, 2), 600, "0700000098", fee = 15),
                send("m1", ms(2026, 3, 5, 9), 500, "0700000099", fee = 15),
                send("m2", ms(2026, 3, 5, 10), 600, "0700000099", fee = 15),
                send("m3", ms(2026, 3, 5, 11), 700, "0700000099", fee = 15),
                send("big1", ms(2026, 3, 6, 9), 4000, "0700000097", fee = 30),
                send("big2", ms(2026, 3, 6, 10), 5000, "0700000097", fee = 30),
                card("c1", ms(2026, 3, 7), 1000, "EXAMPLE SHOP"),
                entry("p1", ms(2026, 3, 8), 1000, EventKind.PAYMENT, fee = 10, name = "EXAMPLE TILL"),
            ),
        )
        val f = movingMoneyCost(Fx.ctx(l, ms(2026, 3, 20)))
        assertEquals(kes(115), f.fees.total)
        assertEquals(kes(45), f.previousFees.total)
        assertEquals(kes(12_800), f.sent.total)
        assertEquals(90, f.feeShareBp) // 115 of 12,800 is 0.898%
        val sends = f.byKind.first { it.kind == EventKind.SEND_TO_PERSON }
        assertEquals(kes(105), sends.fees.total)
        assertEquals(kes(10_800), sends.sent.total)
        assertEquals(97, sends.shareBp)
        assertEquals(100, f.byKind.first { it.kind == EventKind.PAYMENT }.shareBp)
        assertEquals(0, f.byKind.first { it.account == Provider.ABSA }.shareBp)

        // Three sends of 500, 600 and 700 paid 45; one of 1,800 costs at most what a past send of 2,000 paid.
        val g = f.smallSends.single()
        assertEquals(kes(1800), g.sends.total)
        assertEquals(kes(45), g.fees.total)
        assertEquals(kes(30), g.oneSendFee.total)
        assertEquals(key("f1"), g.oneSendFee.lines.single().key)
        assertEquals(kes(15), g.avoidable)
        assertEquals(kes(15), f.avoidable)
        assertEquals(1, f.smallSendsUnpriced) // 9,000 combined: no past send was that large
        Fx.assertTraces(f, l)
    }

    @Test
    fun `wallet funding - how often, typical size, how long a top-up lasts`() {
        val l = Fx.ledger(
            listOf(
                entry("ab1", ms(2026, 3, 1, 10), 1000, EventKind.ACCOUNT_DEBIT, Provider.ABSA, Treatment.TRANSFER),
                entry("am1", ms(2026, 3, 1, 10, 1), 1000, EventKind.RECEIPT, Provider.AIRTEL_MONEY, Treatment.TRANSFER),
                send("s1", ms(2026, 3, 2, 10, 1), 400, "0700000099"),
                send("s2", ms(2026, 3, 3, 10, 1), 500, "0700000099", fee = 100),
                entry("am2", ms(2026, 3, 10, 10, 1), 2000, EventKind.RECEIPT, Provider.AIRTEL_MONEY, Treatment.TRANSFER),
                send("s3", ms(2026, 3, 11), 300, "0700000099"),
            ),
            transfers = listOf(
                Transfer(key("ab1"), key("am1"), MatchBasis.REFERENCE),
                Transfer(null, key("am2"), MatchBasis.OWN_IDENTITY),
            ),
        )
        val w = walletFunding(Fx.ctx(l, ms(2026, 3, 20)))
        assertEquals(kes(3000), w.all.total)
        assertEquals(kes(1000), w.fromAbsa.total)
        assertEquals(kes(2000), w.fromOtherOwn.total)
        assertEquals(kes(1000), w.typical.total)
        assertEquals(listOf(2L, null), w.topUps.map { it.lastedDays }) // 400, then 500 plus a fee of 100
        assertEquals(2L, w.medianDaysLasted)
        assertEquals(1, w.stillLasting)
        assertEquals(9L, w.medianDaysBetween)
        assertEquals(0.7, w.perWeek, 1e-9) // two over twenty days
        assertEquals(Confidence.LOW, w.basis.confidence)
        Fx.assertTraces(w, l)
    }
}
