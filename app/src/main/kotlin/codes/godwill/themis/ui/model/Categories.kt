package codes.godwill.themis.ui.model

import codes.godwill.themis.core.categories.CategoryId
import codes.godwill.themis.core.categories.CategoryTree
import java.text.Normalizer

/**
 * The core [CategoryTree] as the picker and the rows show it. Every stored label goes through
 * [CategoryTree.resolve], so a label saved under an earlier ID still shows its current name.
 * Text that is not a category in the tree is shown as it is, never dropped.
 */
object Categories {

    val groups: List<CategoryGroupUi> = CategoryTree.groups.map { g ->
        CategoryGroupUi(
            name = g.name,
            // A group without children is itself the one choice under its heading.
            children = g.choices.map { c -> CategoryUi(c.id.value, c.name, parent = if (g.children.isEmpty()) null else g.name) },
            id = g.id.value,
        )
    }

    private val byId: Map<String, CategoryUi> = groups.flatMap { it.children }.associateBy { it.id }

    /** The category a stored ID names, current or earlier, or null when it is not in the tree. */
    fun byId(stored: String): CategoryUi? = CategoryTree.resolve(stored)?.let { byId[it.value] }

    fun of(id: CategoryId): CategoryUi? = byId[id.value]

    /** What a stored label shows as: the category's name, or the stored text when it is not in the tree. */
    fun display(stored: String): String = byId(stored)?.name ?: stored

    /** A top-level group's name ("Transport" for "transport"), for insights grouped by top category. */
    fun groupName(id: String): String? =
        runCatching { CategoryId(id) }.getOrNull()?.let { CategoryTree.groupOf(it) }?.takeIf { it.id.value == id }?.name

    /**
     * The picker's one-tap suggestions: the core's order (most likely first), each once, only
     * categories in the tree, at most [LIMIT]. Never padded with guesses the core did not make.
     */
    fun suggestions(ids: List<CategoryId>): List<CategoryUi> = ids.mapNotNull(::of).distinctBy { it.id }.take(LIMIT)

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
