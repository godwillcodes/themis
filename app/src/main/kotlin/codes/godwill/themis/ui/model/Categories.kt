package codes.godwill.themis.ui.model

import codes.godwill.themis.core.categories.Catalog
import codes.godwill.themis.core.categories.CategoryId
import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.core.categories.OwnCategories
import codes.godwill.themis.core.categories.OwnCategorySet
import java.text.Normalizer

/**
 * The core [CategoryTree] and the owner's own categories as the picker and the rows show them.
 * Every stored label goes through [CategoryTree.resolve], so a label saved under an earlier ID
 * still shows its current name. Text that is not a category is shown as it is, never dropped.
 *
 * [groups] is the whole built-in list, for names. What the picker offers is [offered]: only the
 * categories the owner's data gives a reason for, and the owner's own ([Catalog]).
 */
object Categories {

    /** The ID of the heading over the owner's categories that stand alone; never a category ID. */
    const val OWN_GROUP_ID = "#own"

    val groups: List<CategoryGroupUi> = CategoryTree.groups.map { g ->
        CategoryGroupUi(
            name = g.name,
            // A group without children is itself the one choice under its heading.
            children = g.choices.map { c -> CategoryUi(c.id.value, c.name, parent = if (g.children.isEmpty()) null else g.name) },
            id = g.id.value,
        )
    }

    private val byId: Map<String, CategoryUi> =
        (groups.flatMap { it.children } + CategoryTree.headingChoices.map { CategoryUi(it.id.value, it.name) }).associateBy { it.id }

    /** The built-in category a stored ID names, current or earlier, or null when it is not in the tree. */
    fun byId(stored: String): CategoryUi? = CategoryTree.resolve(stored)?.let { byId[it.value] }

    fun of(id: CategoryId): CategoryUi? = byId[id.value]

    /** A built-in category, or one of [own], as the picker shows it. */
    fun of(id: CategoryId, own: OwnCategorySet): CategoryUi? = of(id) ?: own.byId(id)?.let { o ->
        CategoryUi(o.id.value, o.name, parent = o.parent?.let { p -> CategoryTree.groupOf(p)?.name }, isOwn = true)
    }

    /** What a stored label shows as: the category's name (built-in or [own]), or the stored text when it is neither. */
    fun display(stored: String, own: OwnCategorySet = OwnCategorySet.EMPTY): String =
        byId(stored)?.name ?: runCatching { CategoryId(stored) }.getOrNull()?.let { own.byId(it)?.name } ?: stored

    /** A top-level group's name ("Transport" for "transport"), for insights grouped by top category. */
    fun groupName(id: String): String? =
        runCatching { CategoryId(id) }.getOrNull()?.let { CategoryTree.groupOf(it) }?.takeIf { it.id.value == id }?.name

    /**
     * The picker's one-tap suggestions: the core's order (most likely first), each once, only
     * categories that exist (built-in or [own]), at most [LIMIT]. Never padded with guesses the core
     * did not make. The caller keeps only those on offer first ([Catalog.offered]).
     */
    fun suggestions(ids: List<CategoryId>, own: OwnCategorySet = OwnCategorySet.EMPTY): List<CategoryUi> =
        ids.mapNotNull { of(it, own) }.distinctBy { it.id }.take(LIMIT)

    /**
     * The offered list as the picker shows it: each built-in group in evidence with its offered
     * choices (own ones after built-in ones), and the owner's standalone categories last under
     * [OWN_GROUP_ID] (the screen names that heading).
     */
    fun offered(catalog: Catalog): List<CategoryGroupUi> = catalog.groups.map { g ->
        val hasChildren = g.id != null && CategoryTree.groups.any { it.id == g.id && it.children.isNotEmpty() }
        CategoryGroupUi(
            name = g.name.orEmpty(),
            children = g.choices.map { c ->
                CategoryUi(c.id.value, c.name, parent = if (hasChildren) g.name else null, isOwn = c.isOwn)
            },
            id = g.id?.value ?: OWN_GROUP_ID,
        )
    }

    /** The groups an own category can be made under, from [Catalog.parents]. */
    fun parents(catalog: Catalog): List<CategoryGroupUi> =
        catalog.parents.map { g -> CategoryGroupUi(g.name.orEmpty(), emptyList(), g.id!!.value) }

    /** Every name a new category must differ from (see [OwnCategories.takenNames]). Private: the owner's names are in it. */
    fun takenNames(own: OwnCategorySet, except: CategoryId? = null): Set<String> = OwnCategories.takenNames(own, except)

    /**
     * The full list filtered by [query]: a group whose name matches keeps all its choices; otherwise
     * only the choices whose name matches. Case, accents and punctuation are ignored, and every
     * word of the query must appear at the start of a word ("ride" finds Ride-hailing).
     */
    fun search(query: String, from: List<CategoryGroupUi> = groups): List<CategoryGroupUi> {
        val words = words(query)
        if (words.isEmpty()) return from
        fun matches(text: String): Boolean {
            val have = words(text)
            return words.all { w -> have.any { it.startsWith(w) } }
        }
        return from.mapNotNull { g ->
            if (matches(g.name)) return@mapNotNull g
            val kept = g.children.filter { matches(it.name) || matches(it.path) }
            if (kept.isEmpty()) null else g.copy(children = kept)
        }
    }

    private val NON_WORD = Regex("[^a-z0-9]+")
    private val MARKS = Regex("\\p{M}+")

    private fun words(text: String): List<String> =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(MARKS, "").split(NON_WORD).filter { it.isNotEmpty() }

    const val LIMIT = 3
}
