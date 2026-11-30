package codes.godwill.themis.core.insights

import codes.godwill.themis.core.engine.Figure

/** Spending for one purpose this month, and the part of it the owner wrote a note on. */
data class Purpose(
    val dimension: Dimension,
    /** Category ID or top-level category; null is spending with no category. */
    val purpose: String?,
    val spent: Figure,
    /** The lines of [spent] whose entry has a note. Only the presence of a note is read, never its text. */
    val noted: Figure,
    val shareBp: Int,
) {
    override fun toString(): String = "Purpose($dimension, hidden)"
}

/**
 * Q11, why: net spending this month so far by the owner's purposes (top-level categories and
 * categories), each with the part that carries a note. Notes are never grouped or read by their
 * text: the category is the purpose, and a note only marks an entry as explained in the owner's words.
 */
data class Purposes(val total: Figure, val noted: Figure, val byPurpose: Map<Dimension, List<Purpose>>, val basis: Basis) : HasFigures {
    override fun figures(): List<Figure> = listOf(total, noted) + byPurpose.values.flatten().flatMap { listOf(it.spent, it.noted) }

    override fun toString(): String = "Purposes(hidden)"
}

fun purposes(ctx: InsightContext): Purposes {
    val cur = ctx.netIn(ctx.monthToDate)
    val total = ctx.figure(cur)
    val by = listOf(Dimension.TOP_CATEGORY, Dimension.LEAF_CATEGORY).associateWith { d ->
        ctx.grouped(cur, d).map { (g, ls) ->
            val spent = ctx.figure(ls)
            Purpose(d, g, spent, ctx.figure(ls.filter { ctx.hasNote(it.entry) }), bp(spent.total.minorUnits, total.total.minorUnits))
        }.sortedWith(compareBy(GROUP_ORDER) { it.purpose to it.spent.total.minorUnits })
    }
    return Purposes(total, ctx.figure(cur.filter { ctx.hasNote(it.entry) }), by, ctx.basisSnapshot(cur.size))
}
