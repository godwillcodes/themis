package codes.godwill.themis.ui.preview

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.categories.CategoryMemory
import codes.godwill.themis.core.categories.CounterpartyId
import codes.godwill.themis.core.categories.FirstRunPlan
import codes.godwill.themis.core.categories.firstRunPlan
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.insights.AllInsights
import codes.godwill.themis.core.insights.InsightInput
import codes.godwill.themis.core.insights.InsightValue
import codes.godwill.themis.core.insights.Insights
import codes.godwill.themis.core.insights.headline
import codes.godwill.themis.ui.model.Categories
import codes.godwill.themis.ui.model.CategoryPickerUi
import codes.godwill.themis.ui.model.EntryFigureUi
import codes.godwill.themis.ui.model.FirstRunUi
import codes.godwill.themis.ui.model.FirstRunUiMapper
import codes.godwill.themis.ui.model.InsightUiMapper
import codes.godwill.themis.ui.model.InsightsUi
import codes.godwill.themis.ui.model.LedgerUiMapper
import codes.godwill.themis.ui.model.PickerSubject
import codes.godwill.themis.ui.model.UnlabelledUi
import java.time.LocalDate

/**
 * Made-up history for the phase 6 and 7 previews and tests: three months of invented spending
 * (EXAMPLE merchants, JANE and JOHN EXAMPLE, round amounts), passed through the real core
 * calculations and the real mappers, so previews show what the app will show.
 */
internal object SampleMeaning {
    private val start: LocalDate = LocalDate.of(2026, 9, 1)
    val nowMs: Long = SampleData.nowMs
    val today: LocalDate = LocalDate.of(2026, 11, 29)

    private val category = mapOf(
        "EXAMPLE RIDES" to "transport.ride_hailing",
        "EXAMPLE SUPERMARKET" to "food.groceries",
        "JANE EXAMPLE" to "home.rent",
        "EXAMPLE STREAMING" to "subscriptions.digital",
        "EXAMPLE BAR" to "entertainment.alcohol",
        "EXAMPLE CAFE" to "food.eating_out",
        "EXAMPLE EMPLOYER LTD" to "income.salary",
    )

    val ledger: Ledger by lazy {
        val out = ArrayList<LedgerEntry>()
        var n = 100
        fun add(day: LocalDate, h: Int, m: Int, kind: EventKind, t: Treatment, shillings: Long, name: String, account: Provider = Provider.ABSA, fee: Long? = null, number: String? = null) {
            out += SampleData.entry(
                n++, account, kind, t, shillings, SampleData.ms(day.year, day.monthValue, day.dayOfMonth, h, m),
                name = name, fee = fee, number = number,
            )
        }
        var d = start
        var i = 0
        while (!d.isAfter(today)) {
            val dow = d.dayOfWeek.value
            // A ride most weekdays, dearer in November.
            if (dow <= 5 && i % 3 != 2) add(d, 8, 15, EventKind.CARD_DEBIT, Treatment.SPENDING, if (d.monthValue == 11) 650 else 480, "EXAMPLE RIDES")
            // Groceries on Saturdays.
            if (dow == 6) add(d, 11, 30, EventKind.CARD_DEBIT, Treatment.SPENDING, 3_000L + (i % 4) * 250, "EXAMPLE SUPERMARKET")
            // Friday nights out.
            if (dow == 5) add(d, 23, 10, EventKind.CARD_DEBIT, Treatment.SPENDING, 1_800, "EXAMPLE BAR")
            // Coffee twice a week.
            if (dow == 2 || dow == 4) add(d, 10, 5, EventKind.PAYMENT, Treatment.SPENDING, 350, "EXAMPLE CAFE", Provider.AIRTEL_MONEY, fee = 0)
            // A kiosk the app cannot label.
            if (dow == 3) add(d, 18, 40, EventKind.PAYMENT, Treatment.SPENDING, 200L + (i % 3) * 100, "EXAMPLE KIOSK", Provider.AIRTEL_MONEY)
            if (d.dayOfMonth == 1) {
                add(d, 9, 0, EventKind.SEND_TO_PERSON, Treatment.SPENDING, 25_000, "JANE EXAMPLE", Provider.AIRTEL_MONEY, fee = 105, number = "0700000001")
                add(d, 7, 0, EventKind.CARD_DEBIT, Treatment.SPENDING, if (d.monthValue == 11) 1_300 else 1_100, "EXAMPLE STREAMING")
            }
            if (d.dayOfMonth == 25) add(d, 10, 0, EventKind.ACCOUNT_CREDIT, Treatment.INCOME, 85_000, "EXAMPLE EMPLOYER LTD")
            d = d.plusDays(1)
            i++
        }
        // Several small sends to one person on one day.
        listOf(9 to 5, 9 to 40, 12 to 10).forEach { (h, m) ->
            add(LocalDate.of(2026, 11, 14), h, m, EventKind.SEND_TO_PERSON, Treatment.SPENDING, 500, "JOHN EXAMPLE", Provider.AIRTEL_MONEY, fee = 13, number = "0700000002")
        }
        // One large, first-time payment.
        add(LocalDate.of(2026, 11, 20), 15, 0, EventKind.CARD_DEBIT, Treatment.SPENDING, 12_000, "EXAMPLE HARDWARE")
        Ledger(out.sortedBy { it.occurredAtMs }, emptyList(), emptyList(), emptyList(), emptyList())
    }

    private fun categoryOf(e: LedgerEntry): String? = category[e.counterpartyName]

    /** Display names by counterparty identity, as the data layer would give them. */
    private val names: Map<String, String> by lazy {
        ledger.entries.mapNotNull { e -> CounterpartyId.of(e)?.let { it.value to titleCase(e.counterpartyName.orEmpty()) } }.toMap()
    }

    fun subjectName(s: InsightValue.Subject): String? = names[s.id]

    private fun titleCase(s: String) = s.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }

    val all: AllInsights by lazy { Insights.compute(InsightInput(ledger, nowMs, categoryOf = ::categoryOf)) }

    private val details by lazy {
        LedgerUiMapper.details(ledger, ledger.entries.map { it.key }, { null }) { e -> categoryOf(e)?.let(Categories::display) }
    }

    val insights: InsightsUi by lazy {
        InsightUiMapper.map(all, headline(all, nowMs), { k -> details[k.value]?.row }, ::subjectName)
    }

    /** The same month with nothing in it: every section's empty line. */
    val emptyInsights: InsightsUi by lazy { insights.copy(headline = emptyList(), sections = insights.sections.map { it.copy(observations = emptyList(), lists = emptyList(), charts = emptyList(), coverageBp = null) }) }

    val plan: FirstRunPlan by lazy { firstRunPlan(ledger.entries, CategoryMemory()) }

    val firstRun: FirstRunUi by lazy {
        FirstRunUiMapper.map(plan, idOf = { g -> "group-" + plan.groups.indexOf(g) }, nameOf = { g -> names[g.counterparty.value] })
    }

    /** The pass once the owner has answered enough. */
    val firstRunReached: FirstRunUi by lazy { firstRun.copy(groups = firstRun.groups.drop(3), coveredBp = 9_240, moreToTarget = 0) }

    val unlabelled: UnlabelledUi by lazy {
        UnlabelledUi(details.values.map { it.row }.filter { it.unlabelled }.sortedByDescending { it.occurredAtMs }.take(8))
    }

    /** A plain figure (a sum) and a derived one (a difference), for the entry list. */
    val sumFigure: EntryFigureUi by lazy { insights.figures.values.first { !it.derived && it.groups.single().lines.size > 2 } }
    val derivedFigure: EntryFigureUi? by lazy { insights.figures.values.firstOrNull { it.derived && it.groups.size > 1 } }

    val groupPicker: CategoryPickerUi by lazy {
        val g = firstRun.groups.first()
        CategoryPickerUi(PickerSubject.Group(g), g.suggestions, groups = Categories.groups, isPerson = g.isPerson)
    }
}
