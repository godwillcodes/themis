package codes.godwill.themis.core.insights

import codes.godwill.themis.core.insights.Fx.entry
import codes.godwill.themis.core.insights.Fx.ms
import org.junit.jupiter.api.Tag
import codes.godwill.themis.core.testing.CpuTime
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class InsightPropertiesTest {

    @Test
    fun `every figure of every insight traces to entries that add up to it`() {
        val d = Synthetic.data(8_000)
        val all = Insights.compute(Synthetic.input(d))
        for ((name, section) in all.sections()) {
            val lines = Fx.assertTraces(section, d.ledger)
            assertTrue(lines > 0 || name == "places", "section $name has figures")
        }
    }

    @Test
    fun `the same ledger in any order gives the same insights and the same headline`() {
        val d = Synthetic.data(4_000)
        val base = Insights.compute(Synthetic.input(d))
        val random = Random(42)
        repeat(3) {
            val shuffled = d.ledger.copy(
                entries = d.ledger.entries.shuffled(random),
                transfers = d.ledger.transfers.shuffled(random),
                gaps = d.ledger.gaps.shuffled(random),
                review = d.ledger.review.shuffled(random),
            )
            val again = Insights.compute(Synthetic.input(d, shuffled))
            assertEquals(base, again)
            assertEquals(observations(base), observations(again))
            assertEquals(headline(base, d.asOf), headline(again, d.asOf))
        }
    }

    @Test
    fun `confidence thresholds`() {
        assertEquals(Confidence.LOW, ConfidenceRules.comparison(49, 100, true)) // seven weeks
        assertEquals(Confidence.LOW, ConfidenceRules.comparison(89, 100, true))
        assertEquals(Confidence.MEDIUM, ConfidenceRules.comparison(90, 100, true))
        assertEquals(Confidence.MEDIUM, ConfidenceRules.comparison(179, 100, true))
        assertEquals(Confidence.HIGH, ConfidenceRules.comparison(180, 5, true))
        assertEquals(Confidence.LOW, ConfidenceRules.comparison(400, 4, true))
        assertEquals(Confidence.LOW, ConfidenceRules.comparison(400, 100, false))
        assertEquals(Confidence.LOW, ConfidenceRules.pattern(27, 100))
        assertEquals(Confidence.LOW, ConfidenceRules.pattern(100, 4))
        assertEquals(Confidence.MEDIUM, ConfidenceRules.pattern(28, 5))
        assertEquals(Confidence.MEDIUM, ConfidenceRules.pattern(100, 19))
        assertEquals(Confidence.HIGH, ConfidenceRules.pattern(84, 20))
        assertEquals(Confidence.LOW, ConfidenceRules.snapshot(2, true))
        assertEquals(Confidence.MEDIUM, ConfidenceRules.snapshot(3, false))
        assertEquals(Confidence.HIGH, ConfidenceRules.snapshot(3, true))
    }

    @Test
    fun `first-time recipient confidence - LOW below 28 days of history before this month, HIGH from 28`() {
        assertEquals(28, ConfidenceRules.FIRST_TIME_MIN_HISTORY_DAYS)
        fun firstTime(firstDay: Int): Confidence {
            val es = listOf(Fx.card("x", ms(2026, 4, firstDay), 100, "EXAMPLE SHOP"), Fx.card("y", ms(2026, 5, 2), 100, "EXAMPLE OTHER"))
            val s = Insights.compute(Fx.input(Fx.ledger(es), ms(2026, 5, 2, 18))).standsOut
            return s.firstTime.single { it.recipient == Fx.merchantId("EXAMPLE OTHER") }.basis.confidence
        }
        assertEquals(Confidence.HIGH, firstTime(3)) // 3 to 30 April: 28 days before May
        assertEquals(Confidence.LOW, firstTime(4)) // 27 days
    }

    @Test
    fun `a share of this month is a snapshot - its confidence is the snapshot rule, not a comparison's`() {
        // Seven weeks of history, this month fully covered: a comparison is LOW, a snapshot of the month is HIGH.
        val start = ms(2026, 2, 1, 9)
        val es = (0 until 49).map { d -> entry("e$d", start + d * DAY_MS, 100, name = "RIDES CO") }
        val all = Insights.compute(Fx.input(Fx.ledger(es), start + 48 * DAY_MS, es.associate { it.key.value.removePrefix("msg:") to "transport.ride_hailing" }))
        assertEquals(Confidence.LOW, all.whereItGoes.basis.confidence)
        val top = observations(all).single { it.kind == InsightKind.TOP_SHARE }
        assertEquals(Comparison.NONE, top.basis.comparison)
        assertEquals(Confidence.HIGH, top.basis.confidence)
        assertEquals(ConfidenceRules.snapshot(top.basis.entries, true), top.basis.confidence)
    }

    @Test
    fun `an empty ledger gives empty insights, not errors`() {
        val all = Insights.compute(InsightInput(Fx.ledger(emptyList()), ms(2026, 3, 1)))
        assertEquals(0, all.daysOfHistory)
        assertEquals(0, all.figures().sumOf { it.lines.size })
        assertEquals(emptyList(), headline(all, ms(2026, 3, 1)))
        assertEquals(Confidence.LOW, all.whereItGoes.basis.confidence)
    }

    @Test
    fun `entries after now are ignored everywhere`() {
        val l = Fx.ledger(listOf(entry("a", ms(2026, 3, 1), 100, name = "EXAMPLE SHOP"), entry("b", ms(2026, 3, 5), 900, name = "EXAMPLE SHOP")))
        val all = Insights.compute(InsightInput(l, ms(2026, 3, 2)))
        assertTrue(all.figures().all { f -> f.lines.none { it.key == Fx.key("b") } })
    }

    @Tag("performance")
    @Test
    fun `performance - every insight on 50,000 entries in under a second`() {
        val d = Synthetic.data(50_000, days = 365)
        val input = Synthetic.input(d)
        repeat(2) { headline(Insights.compute(input), d.asOf) } // warm the JIT
        // The fastest of five, in this thread's CPU time: a busy machine slows the wall clock, not this.
        val best = CpuTime.bestMs {
            val all = Insights.compute(Synthetic.input(d))
            headline(all, d.asOf)
        }
        println("insights performance: entries=${d.ledger.entries.size} bestCpuMs=$best")
        assertTrue(best < 1_000, "all insights on 50,000 entries take under a second of CPU time, took $best ms")
    }
}
