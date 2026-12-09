package codes.godwill.themis.core.insights

import codes.godwill.themis.core.engine.Figure
import java.time.YearMonth

/** Every insight for one moment, each from its own calculation. */
data class AllInsights(
    val asOfMs: Long,
    val month: YearMonth,
    val currency: String,
    val daysOfHistory: Int,
    val whereItGoes: WhereItGoes,
    val habits: Habits,
    val timing: Timing,
    val movingMoneyCost: MovingMoneyCost,
    val walletFunding: WalletFunding,
    val recurring: Recurring,
    val changes: Changes,
    val standsOut: StandsOut,
    val people: People,
    val places: Places,
    val purposes: Purposes,
    val completeness: Completeness,
    /** What to do with this month: pay cycle, pace, coming up, fee routes and more. Null only when built by hand. */
    val useful: UsefulInsights? = null,
    /** The day-by-day and month-by-month series the charts are drawn from. Null only when built by hand. */
    val series: Series? = null,
    /**
     * This month's money in by who paid it ([IncomeSources]), built from exactly the lines of the
     * series' money-in figure for the month, so it adds up to the "money in" bar. Null when there is
     * no series.
     */
    val incomeSources: codes.godwill.themis.core.income.IncomeSourcesView? = null,
) : HasFigures {
    /** Each calculation by its name, in question order. */
    fun sections(): Map<String, HasFigures> = linkedMapOf(
        "where_it_goes" to whereItGoes, "habits" to habits, "timing" to timing, "moving_money_cost" to movingMoneyCost,
        "wallet_funding" to walletFunding, "recurring" to recurring, "changes" to changes, "stands_out" to standsOut,
        "people" to people, "places" to places, "purposes" to purposes, "completeness" to completeness,
    )

    /** Every figure, the useful pieces' included, so the rows behind any of them can be loaded. */
    override fun figures(): List<Figure> = sections().values.flatMap { it.figures() } + (useful?.figures().orEmpty()) + (series?.figures().orEmpty())

    override fun toString(): String = "AllInsights(hidden)"
}

object Insights {
    /** Runs every calculation once over one shared context. Pure. */
    fun compute(input: InsightInput): AllInsights {
        val ctx = InsightContext.of(input)
        val recurring = recurring(ctx)
        val series = series(ctx)
        return AllInsights(
            asOfMs = ctx.asOfMs,
            month = ctx.month,
            currency = ctx.currency,
            daysOfHistory = ctx.daysOfHistory,
            whereItGoes = whereItGoes(ctx),
            habits = habits(ctx),
            timing = timing(ctx),
            movingMoneyCost = movingMoneyCost(ctx),
            walletFunding = walletFunding(ctx),
            recurring = recurring,
            changes = changes(ctx),
            standsOut = standsOut(ctx),
            people = people(ctx),
            places = places(ctx),
            purposes = purposes(ctx),
            completeness = completeness(ctx),
            useful = useful(ctx, recurring),
            series = series,
            incomeSources = series?.months?.firstOrNull { it.month == ctx.month }?.moneyIn?.let { f ->
                codes.godwill.themis.core.income.IncomeSources.ofLines(input.ledger, f.lines.map { it.key to it.amount }, ctx.currency)
            },
        )
    }
}
