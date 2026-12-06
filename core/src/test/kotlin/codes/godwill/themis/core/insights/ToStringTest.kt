package codes.godwill.themis.core.insights

import codes.godwill.themis.core.MessageKey
import java.lang.reflect.Modifier
import java.time.LocalDate
import java.util.IdentityHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * No insight result prints a value: a toString holds kinds and sizes only, so a log line or a crash
 * report cannot carry an amount, a date, a time or a place.
 */
class ToStringTest {
    private val digits = Regex("""\d{4,}""")
    private val isoDate = Regex("""\d{4}-\d{2}-\d{2}""")

    private fun walk(root: Any, countries: Set<String>): Int {
        val countryWord = Regex("""\b(${countries.joinToString("|")})\b""")
        val seen = IdentityHashMap<Any, Unit>()
        val leaks = ArrayList<String>()
        var checked = 0
        fun visit(o: Any?) {
            if (o == null || seen.put(o, Unit) != null) return
            when (o) {
                is Collection<*> -> { o.forEach(::visit); return }
                is Map<*, *> -> { o.forEach { (k, v) -> visit(k); visit(v) }; return }
                is Pair<*, *> -> { visit(o.first); visit(o.second); return }
                is Triple<*, *, *> -> { visit(o.first); visit(o.second); visit(o.third); return }
                is Enum<*> -> return
            }
            val cls = o.javaClass
            val ours = cls.name.startsWith("codes.godwill.themis.core.insights.")
            val engineFigure = cls.name.startsWith("codes.godwill.themis.core.engine.Figure")
            if (!ours && !engineFigure) return
            val s = o.toString()
            checked++
            if (digits.containsMatchIn(s) || isoDate.containsMatchIn(s) || countryWord.containsMatchIn(s)) leaks += "${cls.simpleName}: ${s.take(80)}"
            if (!ours) return
            var c: Class<*>? = cls
            while (c != null && c != Any::class.java) {
                for (f in c.declaredFields) {
                    if (Modifier.isStatic(f.modifiers)) continue
                    f.isAccessible = true
                    visit(f.get(o))
                }
                c = c.superclass
            }
        }
        visit(root)
        assertEquals(emptyList(), leaks.map { it.substringBefore(':') }.distinct(), "types whose toString shows a value")
        return checked
    }

    @Test
    fun `no insight result or value prints a value`() {
        val d = Synthetic.data(2_000, days = 150)
        val countries = d.ledger.entries.mapNotNull { it.countryCode }.toSet()
        assertTrue(countries.isNotEmpty())
        val all = Insights.compute(Synthetic.input(d))
        val obs = observations(all)
        val checked = walk(listOf(all, obs, headline(obs, d.asOf)), countries)
        assertTrue(checked > 1_000, "the walk reaches the results")
        // Each value kind and the small types on their own, with values that would show.
        val extra = listOf(
            InsightValue.Date(LocalDate.of(2026, 3, 4)), InsightValue.Days(1234), InsightValue.Share(9876), InsightValue.Count(4321),
            InsightValue.CurrencyCode("USD"), InsightValue.Every(Cadence.MONTHLY), InsightValue.Messages(listOf(MessageKey("m1234"))),
            FailedAttempt(MessageKey("m1"), Fx.ms(2026, 3, 4, 13, 7)), Window(Fx.ms(2026, 3, 1), Fx.ms(2026, 4, 1)),
            FailedRun(listOf(MessageKey("m1")), Fx.ms(2026, 3, 4, 13), Fx.ms(2026, 3, 4, 14)),
            TopUp(Fx.key("k1234"), true, 4567), ForeignCurrency("USD", all.movingMoneyCost.fees, all.movingMoneyCost.fees, listOf("US")),
            Basis(Comparison.NONE, 4000, 5000, Confidence.HIGH),
            QuietDays(1234, 5678, 9999, listOf(LocalDate.of(2026, 3, 4)), LocalDate.of(2026, 3, 1)),
            TwiceCharged(all.movingMoneyCost.fees, all.movingMoneyCost.fees, 4321, "m:EXAMPLE 1234"),
        )
        // The useful pieces are reached through AllInsights.useful above; this pins that they are there.
        assertTrue(all.useful != null)
        walk(extra, setOf("US", "KE"))
    }
}
