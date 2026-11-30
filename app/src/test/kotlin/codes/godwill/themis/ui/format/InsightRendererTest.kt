package codes.godwill.themis.ui.format

import codes.godwill.themis.core.insights.Templates
import codes.godwill.themis.ui.model.CadenceUi
import codes.godwill.themis.ui.model.ConfidenceUi
import codes.godwill.themis.ui.model.CountNounUi
import codes.godwill.themis.ui.model.InsightSection
import codes.godwill.themis.ui.model.ObservationUi
import codes.godwill.themis.ui.model.SubjectKind
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.model.ValueUi
import codes.godwill.themis.ui.preview.SampleMeaning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import kotlin.test.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** The renderer fills every core template from its values and invents no text with numbers in it. */
class InsightRendererTest {

    /** Plain words, so this test needs no Android resources (PluralsTest checks the real ones). */
    private val words = object : InsightWords {
        override fun count(n: Int, noun: CountNounUi?) = if (noun == null) "$n" else "$n ${noun.name.lowercase()}"
        override fun days(n: Long) = "$n days"
        override fun date(date: LocalDate) = "${date.dayOfMonth} November"
        override fun cadence(c: CadenceUi) = c.name.lowercase()
        override fun unnamed(kind: SubjectKind) = "an unnamed ${kind.name.lowercase()}"
    }

    /** A sample value for a placeholder, by its name, of the type the core puts there. */
    private fun sample(name: String): ValueUi = when (name) {
        "subject" -> ValueUi.Subject("Example Rides", SubjectKind.MERCHANT)
        "share" -> ValueUi.Share(4_230)
        "count" -> ValueUi.Count(3, CountNounUi.PAYMENTS)
        "weekend_days", "weekday_days" -> ValueUi.Count(8, CountNounUi.WEEKEND_DAYS)
        "days" -> ValueUi.Days(9)
        "date" -> ValueUi.Date(LocalDate.of(2026, 11, 3))
        "cadence" -> ValueUi.Every(CadenceUi.MONTHLY)
        "currency" -> ValueUi.Currency("USD")
        else -> ValueUi.Money(UiMoney.ksh(1_250), figureId = "f-$name")
    }

    private val digit = Regex("[0-9]")

    @Test fun `no template has a digit in it`() {
        Templates.ALL.forEach { assertFalse("A template holds a number: $it", digit.containsMatchIn(it)) }
    }

    @Test fun `every template renders with sample values, leaving no placeholder`() {
        assertTrue(Templates.ALL.size >= 29)
        for (t in Templates.ALL) {
            val names = ObservationUi.PLACEHOLDER.findAll(t).map { it.groupValues[1] }.toList()
            assertTrue("A template without placeholders: $t", names.isNotEmpty())
            val rendered = assertNotNull(InsightRenderer.render(t, names.associateWith(::sample), words), t)
            assertFalse("A placeholder is left in: ${rendered.text}", '{' in rendered.text || '}' in rendered.text)
            // Every number on screen came from a value; the template's own text has none.
            rendered.segments.filterIsInstance<Segment.Text>().forEach { assertFalse(digit.containsMatchIn(it.text)) }
            assertEquals(names, rendered.segments.filterIsInstance<Segment.Value>().map { it.placeholder })
        }
    }

    @Test fun `amounts are formatted, open their figure, and are spoken as words`() {
        val r = InsightRenderer.render(Templates.FIRST_TIME_RECIPIENT, mapOf("subject" to sample("subject"), "amount" to sample("amount")), words)!!
        assertEquals("First payment to Example Rides: KSh${MoneyFormat.NBSP}1,250.", r.text)
        val amount = r.segments.filterIsInstance<Segment.Value>().single { it.placeholder == "amount" }
        assertEquals("f-amount", amount.figureId)
        assertTrue(r.spoken.contains("one thousand two hundred and fifty"))
    }

    @Test fun `a sentence that starts with an unnamed subject starts with a capital`() {
        val r = InsightRenderer.render(Templates.TOP_SHARE, mapOf("subject" to ValueUi.Subject(null, SubjectKind.MERCHANT), "share" to ValueUi.Share(430)), words)!!
        assertEquals("An unnamed merchant took 4.3% of your spending so far this month.", r.text)
    }

    @Test fun `a missing value or a value that is not text renders nothing rather than a broken sentence`() {
        assertNull(InsightRenderer.render(Templates.TOP_SHARE, mapOf("subject" to sample("subject")), words))
        assertNull(InsightRenderer.render("{attempts} came close together.", mapOf("attempts" to ValueUi.Messages(3)), words))
    }

    @Test fun `every observation from the core on sample data renders, in its section and in the headline`() {
        val ui = SampleMeaning.insights
        val all = ui.sections.flatMap { it.observations } + ui.headline
        assertTrue("The sample should produce observations", all.size >= 8)
        assertTrue("The sample should produce a headline", ui.headline.isNotEmpty())
        for (o in all) {
            assertTrue(o.template in Templates.ALL)
            val r = assertNotNull(InsightRenderer.render(o, words), o.template)
            assertFalse('{' in r.text)
            r.segments.filterIsInstance<Segment.Text>().forEach { assertFalse(digit.containsMatchIn(it.text)) }
            // Every amount it shows opens a figure the screen knows.
            o.values.values.filterIsInstance<ValueUi.Money>().forEach { assertTrue(it.figureId in ui.figures) }
        }
        // A headline observation is the same observation as in its section.
        val ids = ui.sections.flatMap { s -> s.observations.map { it.id } }.toSet()
        ui.headline.forEach { assertTrue(it.id in ids) }
        assertEquals(InsightSection.entries, ui.sections.map { it.section })
    }

    @Test fun `every figure's entries add up to it, and a derived value lists the figures it came from`() {
        val ui = SampleMeaning.insights
        assertTrue(ui.figures.isNotEmpty())
        for (f in ui.figures.values) {
            for (g in f.groups) {
                assertEquals(0, g.missing)
                assertEquals(g.total.minor, g.lines.sumOf { it.amount.minor })
            }
            if (!f.derived) assertEquals(f.total, f.groups.single().total)
        }
        assertNotNull(SampleMeaning.derivedFigure)
    }

    @Test fun `confidence below high says early days, and a thin comparison is not emphasised`() {
        val o = ObservationUi("x", InsightSection.CHANGES, Templates.MOVER_UP, emptyMap(), ConfidenceUi.LOW, isComparison = true, daysOfHistory = 49)
        assertEquals(49, o.earlyDays)
        assertFalse(o.emphasised)
        assertEquals(49, o.copy(confidence = ConfidenceUi.MEDIUM).earlyDays)
        assertTrue(o.copy(confidence = ConfidenceUi.MEDIUM).emphasised)
        assertNull(o.copy(confidence = ConfidenceUi.HIGH).earlyDays)
        // A plain statement on thin data still says so, but nothing compares, so nothing is overstated.
        assertTrue(o.copy(isComparison = false).emphasised)
        assertEquals(49, o.copy(isComparison = false).earlyDays)
    }
}
