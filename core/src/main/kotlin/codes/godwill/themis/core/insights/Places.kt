package codes.godwill.themis.core.insights

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.engine.Figure

/** Card spending at one place, in one currency. */
data class CardPlace(
    /** Two-letter country code as printed, or null when the alert printed none. */
    val country: String?,
    /** City or website as printed, in capitals with single spaces, or null. */
    val location: String?,
    val currency: String,
    val spent: Figure,
) {
    override fun toString(): String = "CardPlace(hidden)"
}

/** Spending in one currency other than the home one. Never converted, never added to shilling totals. */
data class ForeignCurrency(val currency: String, val spent: Figure, val thisMonth: Figure, val countries: List<String>) {
    override fun toString(): String = "ForeignCurrency(countries=${countries.size}, hidden)"
}

/**
 * Q10, where and in what currency, over the whole history. Card payments that print a place,
 * grouped by country and place in each currency, biggest first within a currency; and every
 * currency other than the home one on its own.
 */
data class Places(val cardPlaces: List<CardPlace>, val cardWithoutPlace: Int, val foreign: List<ForeignCurrency>, val basis: Basis) : HasFigures {
    override fun figures(): List<Figure> = cardPlaces.map { it.spent } + foreign.flatMap { listOf(it.spent, it.thisMonth) }

    override fun toString(): String = "Places(hidden)"
}

private val SPACES = Regex("""\s+""")

fun places(ctx: InsightContext): Places {
    val card = ctx.spendingAllCurrencies.filter { it.entry.kind == EventKind.CARD_DEBIT }
    fun place(l: SpendLine) = l.entry.location?.trim()?.replace(SPACES, " ")?.uppercase()?.takeIf { it.isNotEmpty() }
    fun country(l: SpendLine) = l.entry.countryCode?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
    val placed = card.filter { place(it) != null || country(it) != null }
    val cardPlaces = placed.groupBy { Triple(country(it), place(it), it.amount.currency) }.map { (k, ls) ->
        CardPlace(k.first, k.second, k.third, Figure.of(k.third, ls.map { it.line }))
    }.sortedWith(
        compareBy<CardPlace> { it.currency }.thenByDescending { it.spent.total.minorUnits }
            .thenBy(nullsLast()) { it.country }.thenBy(nullsLast()) { it.location },
    )
    val foreign = ctx.spendingAllCurrencies.filter { it.amount.currency != ctx.currency }.groupBy { it.amount.currency }
        .toSortedMap().map { (cur, ls) ->
            ForeignCurrency(
                cur, Figure.of(cur, ls.map { it.line }), Figure.of(cur, ls.filter { it.atMs in ctx.monthToDate }.map { it.line }),
                ls.mapNotNull { country(it) }.toSortedSet().toList(),
            )
        }
    return Places(cardPlaces, card.size - placed.size, foreign, ctx.basisPattern(Comparison.NONE, card.size))
}
