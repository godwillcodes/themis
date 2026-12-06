package codes.godwill.themis.core.categories

import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment

/** One category the picker offers. [name] may be the owner's own text, so [toString] prints the ID only. */
data class CatalogChoice(val id: CategoryId, val name: String, val isOwn: Boolean) {
    override fun toString(): String = "CatalogChoice($id)"
}

/**
 * A heading of the offered list: a built-in group ([id] and [name] set), or the owner's categories
 * that stand alone ([id] and [name] null, named by the app).
 */
data class CatalogGroup(val id: CategoryId?, val name: String?, val choices: List<CatalogChoice>) {
    override fun toString(): String = "CatalogGroup($id, choices=${choices.size})"
}

/** What the picker offers, built by [CategoryCatalog.inEvidence]. */
class Catalog(val groups: List<CatalogGroup>) {
    /** Every offered ID. */
    val ids: Set<CategoryId> = groups.flatMap { g -> g.choices.map { it.id } }.toSet()

    /**
     * The groups an own category may be made under: built-in groups with children that are on
     * offer, in list order. Empty until the data shows anything.
     */
    val parents: List<CatalogGroup> = groups.filter { g -> g.id != null && OwnCategories.parentAllowed(g.id) }

    operator fun contains(id: CategoryId): Boolean = id in ids

    /** [suggestions] kept only where they are on offer, in their order. */
    fun offered(suggestions: List<CategoryId>): List<CategoryId> = suggestions.filter { it in ids }

    override fun toString(): String = "Catalog(groups=${groups.size}, choices=${ids.size})"

    companion object {
        val EMPTY = Catalog(emptyList())
    }
}

/**
 * The categories worth offering, worked out on the phone from the owner's own ledger: never a list
 * kept in the repository, and never a category the data gives no reason for. Pure.
 */
object CategoryCatalog {

    /**
     * The built-in categories the data gives a reason for. A category is in evidence when:
     *  (a) the categoriser gives it to at least one entry of [entries] (the starter map, a keyword,
     *      a structural rule, or an answer the owner gave), including
     *  (b) the structural kinds the ledger holds: a transfer between the owner's accounts (or a
     *      probable one) makes "Transfers"; a printed fee makes "Fees"; money from a person counted
     *      as income makes "From people"; money to a person counted as spending makes "People" (the
     *      heading itself: the data shows a person, not a relationship); airtime and bundles,
     *      electricity, loans and cash come from the categoriser's own rules;
     *  (c) the owner has labelled anything with it: any category in [memory], or in [used];
     *  (d) "home.rent" when one person was paid a steady amount a month apart (the rhythm the
     *      "what was this for?" buttons lead with, see [rhythmHint]).
     * Nothing else is offered: not Family, Friends or Gift, not Salary, and not "Other", until the
     * owner has used them.
     */
    fun evidence(entries: List<LedgerEntry>, memory: CategoryMemory, used: Collection<CategoryId> = emptyList()): Set<CategoryId> {
        val out = HashSet<CategoryId>()
        for (e in entries) {
            categorise(e, memory).category?.let { out += it }
            when (e.treatment) {
                Treatment.TRANSFER, Treatment.PROBABLE_TRANSFER -> out += CategoryTree.TRANSFERS
                else -> Unit
            }
            if ((e.fee?.minorUnits ?: 0L) > 0L) out += CategoryTree.FEES
            val person = CounterpartyId.of(e)?.kind == CounterpartyKind.PERSON
            if (person && e.treatment == Treatment.INCOME && MoneyDirection.of(e) == MoneyDirection.IN) out += CategoryTree.FROM_PEOPLE
            if (person && e.treatment == Treatment.SPENDING && MoneyDirection.of(e) == MoneyDirection.OUT) out += CategoryTree.PEOPLE
        }
        if (RENT !in out && hasMonthlyPersonRhythm(entries)) out += RENT
        out += memory.entries.values
        out += memory.merchants.values
        out += memory.people.values.mapNotNull { it.category }
        memory.history.values.forEach { out += it.keys }
        out += used
        return out
    }

    /**
     * The offered list: the built-in categories in [evidence] (see [evidence]) in the generic list's
     * order, each group's own categories ([own]) after its built-in ones, and own categories that
     * stand alone last, as a group with no ID. A group appears only when one of its choices is on
     * offer; every active own category is always on offer. Own categories are in the order they were made.
     */
    fun inEvidence(entries: List<LedgerEntry>, memory: CategoryMemory, own: OwnCategorySet, used: Collection<CategoryId> = emptyList()): Catalog =
        build(evidence(entries, memory, used), own)

    /** The offered list for an already worked-out [evidence] set. */
    fun build(evidence: Set<CategoryId>, own: OwnCategorySet): Catalog {
        val groups = ArrayList<CatalogGroup>()
        for (g in CategoryTree.groups) {
            val heading = CategoryTree.headingChoices.filter { it.id == g.id && it.id in evidence }
            val builtIn = (heading + g.choices).filter { it.id in evidence }.distinctBy { it.id }
                .map { CatalogChoice(it.id, it.name, isOwn = false) }
            val mine = own.active.filter { it.parent == g.id }.map { CatalogChoice(it.id, it.name, isOwn = true) }
            val choices = builtIn + mine
            if (choices.isNotEmpty()) groups += CatalogGroup(g.id, g.name, choices)
        }
        val alone = own.active.filter { it.parent == null }.map { CatalogChoice(it.id, it.name, isOwn = true) }
        if (alone.isNotEmpty()) groups += CatalogGroup(null, null, alone)
        return Catalog(groups)
    }
}
