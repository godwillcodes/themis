package codes.godwill.themis.ui.format

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.R
import codes.godwill.themis.core.insights.Templates
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.model.CadenceUi
import codes.godwill.themis.ui.model.CountNounUi
import codes.godwill.themis.ui.model.SubjectKind
import codes.godwill.themis.ui.model.ValueUi
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

/** The real plurals and words from strings.xml, as the insights screen shows them. */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class PluralsTest {

    private val res = ApplicationProvider.getApplicationContext<Context>().resources
    private val words = ResourceWords(res, LocalDate.of(2026, 11, 29))

    @Test fun `every count noun has a singular and a plural`() {
        assertEquals("1 payment", words.count(1, CountNounUi.PAYMENTS))
        assertEquals("3 payments", words.count(3, CountNounUi.PAYMENTS))
        assertEquals("1 occasion", words.count(1, CountNounUi.OCCASIONS))
        assertEquals("2 occasions", words.count(2, CountNounUi.OCCASIONS))
        assertEquals("1 weekend day", words.count(1, CountNounUi.WEEKEND_DAYS))
        assertEquals("19 weekdays", words.count(19, CountNounUi.WEEKDAYS))
        assertEquals("4 failed attempts", words.count(4, CountNounUi.FAILED_ATTEMPTS))
        assertEquals("1 time", words.count(1, CountNounUi.TIMES))
        assertEquals("12 items", words.count(12, CountNounUi.ITEMS))
        assertEquals("7", words.count(7, null))
        CountNounUi.entries.forEach { n -> words.count(2, n) }
    }

    @Test fun `days, dates in Nairobi, cadence and fallbacks`() {
        assertEquals("1 day", words.days(1))
        assertEquals("9 days", words.days(9))
        assertEquals("3 November", words.date(LocalDate.of(2026, 11, 3)))
        assertEquals("30 December 2025", words.date(LocalDate.of(2025, 12, 30)))
        assertEquals("weekly", words.cadence(CadenceUi.WEEKLY))
        assertEquals("monthly", words.cadence(CadenceUi.MONTHLY))
        assertEquals("an unnamed person", words.unnamed(SubjectKind.PERSON))
    }

    @Test fun `whole sentences read naturally`() {
        val failed = InsightRenderer.render(
            Templates.FAILED_RUN,
            mapOf("count" to ValueUi.Count(3, CountNounUi.FAILED_ATTEMPTS), "date" to ValueUi.Date(LocalDate.of(2026, 11, 14))),
            words,
        )!!
        assertEquals("3 failed attempts came close together on 14 November.", failed.text)
        val lasts = InsightRenderer.render(Templates.WALLET_LASTS, mapOf("days" to ValueUi.Days(1)), words)!!
        assertEquals("A wallet top-up typically lasts 1 day.", lasts.text)
        val review = InsightRenderer.render(Templates.REVIEW_WAITING, mapOf("count" to ValueUi.Count(1, CountNounUi.ITEMS)), words)!!
        assertEquals("1 item waiting for review.", review.text)
    }

    @Test fun `early days and the coverage line`() {
        assertEquals("Early days: based on 1 day", res.getQuantityString(R.plurals.insights_early_days, 1, 1))
        assertEquals("Early days: based on 49 days", res.getQuantityString(R.plurals.insights_early_days, 49, 49))
        assertEquals("Based on 1 payment", res.getQuantityString(R.plurals.insights_few_entries, 1, 1))
        assertEquals("Based on 3 payments", res.getQuantityString(R.plurals.insights_few_entries, 3, 3))
        val line = res.getString(R.string.firstrun_coverage, "72%") + " " + res.getQuantityString(R.plurals.firstrun_more, 31, 31, "90%")
        assertEquals("72% of your spending is labelled. 31 more answers get you to 90%.", line)
    }
}
