package codes.godwill.themis.core.insights

import codes.godwill.themis.core.engine.Figure

/**
 * The calculations that turn the history into what to do with this month: the pay cycle and the
 * pace within it, quiet days, what is coming up, which way of moving money the fees came from,
 * failed payments that did or did not go through on a retry, and bank alerts that may have
 * charged twice. Each is pure and separately tested, and every money figure traces to entries.
 */
data class UsefulInsights(
    val payCycle: PayCycle,
    val pace: Pace,
    val quietDays: QuietDays,
    val comingUp: ComingUp,
    val feeRoutes: FeeRoutes,
    val retries: Retries,
    val chargedTwice: ChargedTwice,
) : HasFigures {
    override fun figures(): List<Figure> =
        payCycle.figures() + pace.figures() + comingUp.figures() + feeRoutes.figures() + chargedTwice.figures()

    override fun toString(): String = "UsefulInsights(hidden)"
}

/** Every useful calculation over one context. [recurring] is the one already computed for [ctx]. */
fun useful(ctx: InsightContext, recurring: Recurring = recurring(ctx)): UsefulInsights {
    val cycle = payCycle(ctx)
    return UsefulInsights(
        payCycle = cycle,
        pace = pace(ctx, cycle),
        quietDays = quietDays(ctx, cycle),
        comingUp = comingUp(ctx, recurring),
        feeRoutes = feeRoutes(ctx),
        retries = retries(ctx),
        chargedTwice = chargedTwice(ctx),
    )
}
