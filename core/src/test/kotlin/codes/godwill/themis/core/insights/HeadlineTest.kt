package codes.godwill.themis.core.insights

import codes.godwill.themis.core.insights.Fx.ms
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HeadlineTest {
    /** Words that would turn an observation into advice, or point at financial products. */
    private val banned = listOf(
        "should", "invest", "loan", "buy", "recommend", "consider", "advice", "advise", "try", "must", "need", "save",
        "saving", "switch", "better", "worse", "borrow", "lend", "credit", "stock", "crypto", "insurance", "fund", "ought",
        "cut", "reduce", "avoid", "stop", "!",
    )

    @Test
    fun `every template is an observation - no numbers, no advice, no product`() {
        assertTrue(Templates.ALL.size >= 20)
        for (t in Templates.ALL) {
            assertTrue(t.none { it.isDigit() }, "a template carries no number")
            val words = Regex("[a-z!]+").findAll(t.replace(Insight.PLACEHOLDER, " ").lowercase()).map { it.value }.toSet()
            for (b in banned) assertTrue(b !in words, "a template does not say \"$b\"")
            assertTrue(Regex("""\{[^}]*\}""").findAll(t).all { Insight.PLACEHOLDER.matches(it.value) }, "placeholders are {snake_case}")
            assertTrue(t.endsWith("."), "a template is a sentence")
        }
    }

    @Test
    fun `every observation uses a known template and has a value for each placeholder`() {
        val d = Synthetic.data(6_000)
        val all = Insights.compute(Synthetic.input(d))
        val obs = observations(all)
        assertTrue(obs.map { it.kind }.toSet().size >= 12, "the synthetic ledger reaches most kinds")
        val keys = d.ledger.entries.map { it.key }.toSet()
        for (o in obs) {
            assertTrue(o.template in Templates.ALL)
            for (p in o.placeholders()) assertTrue(p in o.values, "placeholder has a value")
            assertTrue(o.keys().all { it in keys }, "every key behind an observation is an entry")
            assertTrue(o.magnitudeBp in 0..HeadlineRules.MAX_MAGNITUDE_BP)
        }
    }

    private fun insight(kind: InsightKind, magnitude: Int, confidence: Confidence, month: YearMonth = YearMonth.of(2026, 3)) =
        Insight(kind, month, Templates.REVIEW_WAITING, mapOf("count" to InsightValue.Count(magnitude)), Basis(Comparison.NONE, 100, 10, confidence), magnitude)

    @Test
    fun `headline - score is magnitude times confidence weight, at most two per kind, this month only`() {
        val now = ms(2026, 3, 20)
        val list = listOf(
            insight(InsightKind.MOVER_VS_PREVIOUS, 3000, Confidence.LOW), // 3000
            insight(InsightKind.MOVER_VS_PREVIOUS, 1100, Confidence.HIGH), // 3300
            insight(InsightKind.MOVER_VS_PREVIOUS, 5000, Confidence.MEDIUM), // 10000, but a third of its kind
            insight(InsightKind.MOVER_VS_PREVIOUS, 9000, Confidence.HIGH), // 27000
            insight(InsightKind.UNUSUAL_PAYMENT, 900, Confidence.LOW), // 900
            insight(InsightKind.FEES, 0, Confidence.HIGH), // zero: never headlines
            insight(InsightKind.RECURRING_NEW, 2000, Confidence.MEDIUM), // 4000
            insight(InsightKind.FAILED_RUN, 9999, Confidence.HIGH, YearMonth.of(2026, 2)), // another month
            insight(InsightKind.FIRST_TIME_RECIPIENT, 100, Confidence.HIGH), // 300
        )
        val h = headline(list, now)
        assertEquals(listOf(27_000L, 10_000L, 4_000L, 900L, 300L), h.map { it.score })
        assertEquals(
            listOf(InsightKind.MOVER_VS_PREVIOUS, InsightKind.MOVER_VS_PREVIOUS, InsightKind.RECURRING_NEW, InsightKind.UNUSUAL_PAYMENT, InsightKind.FIRST_TIME_RECIPIENT),
            h.map { it.kind },
        )
        assertEquals(headline(list.reversed(), now), h, "the headline does not depend on input order")
    }

    @Test
    fun `headline on a synthetic ledger is a handful, ranked, and repeatable`() {
        val d = Synthetic.data(6_000)
        val all = Insights.compute(Synthetic.input(d))
        val h = headline(all, d.asOf)
        assertTrue(h.isNotEmpty() && h.size <= HeadlineRules.LIMIT)
        assertTrue(h.zipWithNext().all { (a, b) -> a.score >= b.score })
        assertTrue(h.groupingBy { it.kind }.eachCount().values.all { it <= HeadlineRules.PER_KIND })
        assertEquals(h, headline(Insights.compute(Synthetic.input(d)), d.asOf))
    }
}
