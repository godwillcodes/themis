package codes.godwill.themis.ui.state

import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.insights.AllInsights
import codes.godwill.themis.core.insights.Insight
import codes.godwill.themis.core.insights.InsightValue
import codes.godwill.themis.ui.model.InsightUiMapper
import codes.godwill.themis.ui.model.InsightsUi
import codes.godwill.themis.ui.model.TransactionRowUi
import java.time.YearMonth

/** Builds the insights screen's state; [InsightUiMapper.map] in the app, a counting one in tests. */
fun interface InsightsMapper {
    fun map(
        all: AllInsights,
        headline: List<Insight>,
        rowOf: (TransactionKey) -> TransactionRowUi?,
        subjectName: (InsightValue.Subject) -> String?,
    ): InsightsUi
}

/**
 * The last mapped insights screen, kept while its inputs are the same objects. The app's state is
 * rebuilt on every change, including ones the insights do not read (a sheet opening, a dialog
 * closing); this keeps those from mapping every observation and figure again. Inputs are compared
 * by identity: each flow emits a new object when its data changes, so an equal-but-new value only
 * costs one extra mapping, and a changed one is never missed.
 *
 * Called from the view model's state flow, which runs on [kotlinx.coroutines.Dispatchers.Default].
 */
class InsightsUiCache(private val mapper: InsightsMapper = InsightsMapper(InsightUiMapper::map)) {
    private var inputs: List<Any?>? = null
    private var month: YearMonth? = null
    private var value: InsightsUi? = null

    /**
     * The insights screen for [all] and [headline] in [month]. [rowsFrom] are the objects the
     * rows of [rowOf] are built from (the ledger, the owner's edits, the month's categories).
     */
    @Synchronized
    fun get(
        all: AllInsights,
        headline: List<Insight>?,
        month: YearMonth,
        rowsFrom: List<Any?>,
        rowOf: (TransactionKey) -> TransactionRowUi?,
        subjectName: (InsightValue.Subject) -> String?,
    ): InsightsUi {
        val key = listOf<Any?>(all, headline) + rowsFrom
        val last = inputs
        val cached = value
        if (cached != null && last != null && this.month == month && last.size == key.size && last.indices.all { last[it] === key[it] }) {
            return cached
        }
        return mapper.map(all, headline.orEmpty(), rowOf, subjectName).also {
            inputs = key
            this.month = month
            value = it
        }
    }
}
