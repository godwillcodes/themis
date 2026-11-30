package codes.godwill.themis.core.insights

import codes.godwill.themis.core.engine.Figure

/** What one person received, in total and split by the purpose (category) of each payment. */
data class PersonPaid(
    val person: String,
    val all: Figure,
    val thisMonth: Figure,
    /** By category ID; the null key is payments with no category. Biggest first. */
    val byCategory: List<Pair<String?, Figure>>,
    val basis: Basis,
) {
    val count: Int get() = all.lines.size

    override fun toString(): String = "PersonPaid(hidden)"
}

/**
 * Q9, who do I pay. Gross spending to people over the whole history (payments to the owner's own
 * accounts are transfers and never appear). [byTotal] is biggest first; [byFrequency] lists the
 * same people, most payments first (ties by total, then identity).
 */
data class People(val byTotal: List<PersonPaid>, val byFrequency: List<String>) : HasFigures {
    override fun figures(): List<Figure> = byTotal.flatMap { p -> listOf(p.all, p.thisMonth) + p.byCategory.map { it.second } }

    override fun toString(): String = "People(count=${byTotal.size})"
}

fun people(ctx: InsightContext): People {
    val list = ctx.grouped(ctx.spending, Dimension.PERSON).entries.mapNotNull { (who, ls) ->
        if (who == null) return@mapNotNull null
        val byCat = ls.groupBy { ctx.category(it.attributed) }.map { (cat, cl) -> cat to ctx.figure(cl) }
            .sortedWith(compareBy(GROUP_ORDER) { it.first to it.second.total.minorUnits })
        PersonPaid(who, ctx.figure(ls), ctx.figure(ls.filter { it.atMs in ctx.monthToDate }), byCat, ctx.basisPattern(Comparison.OWN_HISTORY, ls.size))
    }.sortedWith(compareBy(GROUP_ORDER) { it.person to it.all.total.minorUnits })
    val byFrequency = list.sortedWith(
        compareByDescending<PersonPaid> { it.count }.thenByDescending { it.all.total.minorUnits }.thenBy { it.person },
    ).map { it.person }
    return People(list, byFrequency)
}
