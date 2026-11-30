package codes.godwill.themis.ui.format

import android.content.res.Resources
import codes.godwill.themis.R
import codes.godwill.themis.ui.model.CadenceUi
import codes.godwill.themis.ui.model.CountNounUi
import codes.godwill.themis.ui.model.ObservationUi
import codes.godwill.themis.ui.model.SubjectKind
import codes.godwill.themis.ui.model.ValueUi
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The words a rendered observation needs that come from resources: plurals, units and fallbacks. */
interface InsightWords {
    /** "3 payments", "once"; a plain number when [noun] is null. */
    fun count(n: Int, noun: CountNounUi?): String

    /** "1 day", "12 days". */
    fun days(n: Long): String

    /** A Nairobi calendar date. */
    fun date(date: LocalDate): String

    /** "weekly", "monthly". */
    fun cadence(c: CadenceUi): String

    /** What a subject with no name is called: "an unnamed merchant". */
    fun unnamed(kind: SubjectKind): String
}

/** One run of a rendered observation: template text, or a filled placeholder. */
sealed interface Segment {
    val text: String

    data class Text(override val text: String) : Segment {
        override fun toString(): String = "Text(hidden)"
    }

    /** A filled placeholder. [figureId] is set when the value opens the entries behind it. */
    data class Value(val placeholder: String, override val text: String, val spoken: String, val figureId: String?) : Segment {
        override fun toString(): String = "Value($placeholder, hidden)"
    }
}

data class RenderedInsight(val segments: List<Segment>) {
    val text: String get() = segments.joinToString("") { it.text }

    /** For TalkBack: amounts as words. */
    val spoken: String get() = segments.joinToString("") { if (it is Segment.Value) it.spoken else it.text }

    override fun toString(): String = "RenderedInsight(hidden)"
}

/**
 * Turns an observation's template into text. Pure: every word comes from the template or from
 * [InsightWords]; every number comes from a value, formatted here. Nothing is invented, so a
 * template with a placeholder that has no value, or a value that cannot be written as text,
 * renders as null and the observation is not shown rather than shown wrong.
 */
object InsightRenderer {

    fun render(observation: ObservationUi, words: InsightWords): RenderedInsight? = render(observation.template, observation.values, words)

    fun render(template: String, values: Map<String, ValueUi>, words: InsightWords): RenderedInsight? {
        val out = ArrayList<Segment>()
        var at = 0
        for (m in ObservationUi.PLACEHOLDER.findAll(template)) {
            if (m.range.first > at) out += Segment.Text(template.substring(at, m.range.first))
            val name = m.groupValues[1]
            val value = values[name] ?: return null
            val (text, spoken) = format(value, words) ?: return null
            out += Segment.Value(name, text, spoken, (value as? ValueUi.Money)?.figureId)
            at = m.range.last + 1
        }
        if (at < template.length) out += Segment.Text(template.substring(at))
        // A sentence that starts with a value ("an unnamed merchant took…") starts with a capital.
        val first = out.firstOrNull()
        if (first is Segment.Value && first.text.firstOrNull()?.isLowerCase() == true) {
            out[0] = first.copy(text = first.text.capitalised(), spoken = first.spoken.capitalised())
        }
        return RenderedInsight(out)
    }

    /** A value as shown and as spoken, or null when it is not shown in text. */
    fun format(value: ValueUi, words: InsightWords): Pair<String, String>? = when (value) {
        is ValueUi.Money -> MoneyFormat.format(value.amount) to SpokenMoney.amount(value.amount)
        is ValueUi.Count -> words.count(value.n, value.noun).let { it to it }
        is ValueUi.Share -> PercentFormat.share(value.bp).let { it to it }
        is ValueUi.Days -> words.days(value.days).let { it to it }
        is ValueUi.Date -> words.date(value.date).let { it to it }
        is ValueUi.Every -> words.cadence(value.cadence).let { it to it }
        is ValueUi.Currency -> value.code to value.code
        is ValueUi.Subject -> (value.name?.takeIf { it.isNotBlank() } ?: words.unnamed(value.kind)).let { it to it }
        is ValueUi.Messages -> null
    }

    private fun String.capitalised(): String = replaceFirstChar { it.titlecase(Locale.UK) }
}

/** [InsightWords] from the app's string and plurals resources. */
class ResourceWords(private val resources: Resources, private val today: LocalDate) : InsightWords {

    override fun count(n: Int, noun: CountNounUi?): String {
        val id = when (noun) {
            null -> return n.toString()
            CountNounUi.ITEMS -> R.plurals.count_items
            CountNounUi.TIMES -> R.plurals.count_times
            CountNounUi.PAYMENTS -> R.plurals.count_payments
            CountNounUi.WEEKEND_DAYS -> R.plurals.count_weekend_days
            CountNounUi.WEEKDAYS -> R.plurals.count_weekdays
            CountNounUi.FAILED_ATTEMPTS -> R.plurals.count_failed_attempts
            CountNounUi.OCCASIONS -> R.plurals.count_occasions
        }
        return resources.getQuantityString(id, n, n)
    }

    override fun days(n: Long): String {
        val q = n.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
        return resources.getQuantityString(R.plurals.count_days, q, n)
    }

    override fun date(date: LocalDate): String = (if (date.year == today.year) DAY_MONTH else DAY_MONTH_YEAR).format(date)

    override fun cadence(c: CadenceUi): String = resources.getString(
        when (c) {
            CadenceUi.WEEKLY -> R.string.cadence_weekly
            CadenceUi.MONTHLY -> R.string.cadence_monthly
        },
    )

    override fun unnamed(kind: SubjectKind): String = resources.getString(
        when (kind) {
            SubjectKind.CATEGORY -> R.string.insights_unnamed_category
            SubjectKind.MERCHANT -> R.string.insights_unnamed_merchant
            SubjectKind.PERSON -> R.string.insights_unnamed_person
        },
    )

    private companion object {
        val DAY_MONTH: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM", Locale.UK)
        val DAY_MONTH_YEAR: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.UK)
    }
}
