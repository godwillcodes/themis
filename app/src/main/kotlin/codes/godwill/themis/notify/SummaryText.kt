package codes.godwill.themis.notify

import android.content.res.Resources
import codes.godwill.themis.core.insights.Insight
import codes.godwill.themis.core.insights.InsightValue
import codes.godwill.themis.ui.format.InsightRenderer
import codes.godwill.themis.ui.format.InsightWords
import codes.godwill.themis.ui.format.ResourceWords
import codes.godwill.themis.ui.model.InsightUiMapper
import codes.godwill.themis.ui.model.LedgerUiMapper
import codes.godwill.themis.ui.model.ValueUi
import java.time.LocalDate

/**
 * The weekly summary's lines: each observation's core template with its placeholders filled.
 * Plain text only (no figures to open), so the values are mapped here the way the insights
 * screen maps them, and the text is made by the screen's own [InsightRenderer] with the same
 * words, so a line in the notification reads exactly as on the screen. An observation that
 * cannot be written as text (a placeholder with no value, or one shown only as a list of
 * messages) is left out rather than shown wrong.
 */
object SummaryText {

    fun lines(resources: Resources, today: LocalDate, top: List<Insight>, subjectName: (InsightValue.Subject) -> String?): List<String> =
        lines(ResourceWords(resources, today), top, subjectName)

    fun lines(words: InsightWords, top: List<Insight>, subjectName: (InsightValue.Subject) -> String?): List<String> =
        top.mapNotNull { insight -> InsightRenderer.render(insight.template, insight.values.mapValues { (_, v) -> value(v, subjectName) }, words)?.text }

    private fun value(v: InsightValue, subjectName: (InsightValue.Subject) -> String?): ValueUi = when (v) {
        is InsightValue.Amount -> ValueUi.Money(LedgerUiMapper.money(v.figure.total), figureId = null)
        is InsightValue.Derived -> ValueUi.Money(LedgerUiMapper.money(v.amount), figureId = null, derived = true)
        is InsightValue.Count -> ValueUi.Count(v.count, v.noun?.let(InsightUiMapper::noun))
        is InsightValue.Share -> ValueUi.Share(v.bp)
        is InsightValue.Days -> ValueUi.Days(v.days)
        is InsightValue.Date -> ValueUi.Date(v.date)
        is InsightValue.Every -> ValueUi.Every(InsightUiMapper.cadence(v.cadence))
        is InsightValue.CurrencyCode -> ValueUi.Currency(v.code)
        is InsightValue.Subject -> InsightUiMapper.subject(v, subjectName)
        is InsightValue.Messages -> ValueUi.Messages(v.keys.size)
    }
}
