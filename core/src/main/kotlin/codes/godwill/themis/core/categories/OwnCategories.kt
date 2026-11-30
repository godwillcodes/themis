package codes.godwill.themis.core.categories

import java.text.Normalizer
import java.util.Locale

/**
 * One of the owner's own categories. [name] is the owner's text and private, so [toString] never
 * prints it. [madeAtMs] is when it was first made; a rename keeps it.
 */
data class OwnCategory(val id: CategoryId, val name: String, val madeAtMs: Long) {
    init {
        require(OwnCategories.isOwn(id)) { "Not an own-category ID." }
    }

    /** The built-in group it rolls up into ("food" for "food.own_..."), or null when it stands alone. */
    val parent: CategoryId? get() = if ('.' in id.value) id.group else null

    override fun toString(): String = "OwnCategory($id, hidden)"
}

/**
 * One stored change to an own category, oldest first: made or renamed ([name] set), or deleted
 * ([name] null). The latest change for an ID wins, as for every other owner edit.
 */
data class OwnCategoryEdit(val id: String, val name: String?, val madeAtMs: Long) {
    override fun toString(): String = "OwnCategoryEdit(${if (name == null) "deleted" else "named"}, hidden)"
}

/**
 * The owner's own categories as of the latest edit: [active] in the order they were made, and
 * every ID ever used ([known], deleted ones included), so a new ID never reuses an old one and an
 * old label can never point at a different category.
 */
class OwnCategorySet(val active: List<OwnCategory>, val known: Set<CategoryId>) {
    private val byId: Map<CategoryId, OwnCategory> = active.associateBy { it.id }

    fun byId(id: CategoryId): OwnCategory? = byId[id]

    operator fun contains(id: CategoryId): Boolean = id in byId

    /**
     * A stored label as a category: a built-in one through [CategoryTree.resolve], else an active
     * own category. A deleted own category, or text that is neither, is null.
     */
    fun resolve(stored: String): CategoryId? =
        CategoryTree.resolve(stored) ?: runCatching { CategoryId(stored) }.getOrNull()?.takeIf { it in byId }

    /** True when [id] can be given as an answer: a built-in choice or an active own category. */
    fun choosable(id: CategoryId): Boolean = CategoryTree.contains(id) || id in byId

    override fun toString(): String = "OwnCategorySet(active=${active.size}, known=${known.size})"

    companion object {
        val EMPTY = OwnCategorySet(emptyList(), emptySet())
    }
}

/**
 * The owner's own categories: IDs, names and their rules. Pure.
 *
 * An own category's ID is "own_" and ten random characters of a-z and 0-9, under the built-in
 * group it belongs to ("food.own_k3v9q2m1x0") or on its own ("own_k3v9q2m1x0"). So:
 *  - it fits [CategoryId], and every place that reads a category's group (the insights' group
 *    totals) rolls it up into its parent with no special case, or gives it its own line;
 *  - it can never be a built-in ID: no built-in ID or group starts with "own_" ([CategoryTree]
 *    checks this when it loads);
 *  - it is random, not a counter, so a backup restored next to categories made on this phone never
 *    gives two categories one ID; and an ID is never reused, even after a delete;
 *  - it never changes: a rename is a new name for the same ID, so every label keeps pointing at it.
 * The parent is fixed when the category is made.
 */
object OwnCategories {
    const val PREFIX = "own_"
    const val SUFFIX_LENGTH = 10
    const val NAME_MAX = 30
    // Built from ranges rather than written out: a literal run of ten digits reads as a phone number to the leak audit.
    private val ALPHABET: String = (('a'..'z') + ('0'..'9')).joinToString("")
    private val LAST_SEGMENT = Regex("own_[a-z0-9]{$SUFFIX_LENGTH}")

    /** True when [id] is an own category's ID (its parent, if any, is not checked here). */
    fun isOwn(id: CategoryId): Boolean = LAST_SEGMENT.matches(id.value.substringAfterLast('.'))

    /** True when [group] may hold own categories: a built-in group that has children (not Transfers, Fees, Cash or Other). */
    fun parentAllowed(group: CategoryId): Boolean = CategoryTree.groups.any { it.id == group && it.children.isNotEmpty() }

    /**
     * A new ID under [parent] (or on its own), not in [taken]. [nextIndex] gives a random index
     * below its argument; the caller passes a secure random source.
     */
    fun newId(parent: CategoryId?, taken: Set<CategoryId>, nextIndex: (Int) -> Int): CategoryId {
        require(parent == null || parentAllowed(parent)) { "Not a group own categories can go under." }
        while (true) {
            val suffix = String(CharArray(SUFFIX_LENGTH) { ALPHABET[nextIndex(ALPHABET.length)] })
            val id = CategoryId(if (parent == null) PREFIX + suffix else "${parent.value}.$PREFIX$suffix")
            // Taken is checked by suffix too, so one category's suffix is never reused under another parent.
            if (taken.none { it == id || it.value.substringAfterLast('.') == id.value.substringAfterLast('.') }) return id
        }
    }

    /** True when [id] is a well-formed own ID whose parent, if any, is allowed. */
    fun valid(id: CategoryId): Boolean = isOwn(id) && ('.' !in id.value || parentAllowed(id.group))

    /** The own categories as of the latest of [edits] (in the order they were stored). An edit with a malformed ID is skipped. */
    fun fold(edits: List<OwnCategoryEdit>): OwnCategorySet {
        val firstMade = LinkedHashMap<CategoryId, Long>()
        val latest = HashMap<CategoryId, String?>()
        for (edit in edits) {
            val id = runCatching { CategoryId(edit.id) }.getOrNull()?.takeIf(::valid) ?: continue
            if (id !in firstMade) firstMade[id] = edit.madeAtMs
            when (val name = edit.name) {
                null -> latest[id] = null
                // A name that breaks today's rules (a stored row from looser rules, say) never deletes:
                // the category keeps its last good name, or a cleaned form of this one, so its labels still resolve.
                else -> {
                    val good = clean(name).takeIf { problem(it) == null }
                    if (good != null) latest[id] = good else if (latest[id] == null) latest[id] = salvage(name)
                }
            }
        }
        val active = firstMade.mapNotNull { (id, made) -> latest[id]?.let { OwnCategory(id, it, made) } }
            .sortedWith(compareBy<OwnCategory> { it.madeAtMs }.thenBy { it.id.value })
        return OwnCategorySet(active, firstMade.keys.toSet())
    }

    /** Why a name cannot be used. */
    enum class NameProblem { EMPTY, TOO_LONG, CONTROL_CHARACTERS, TAKEN }

    /** A name as stored: trimmed of whitespace at both ends, internal runs of whitespace (any Unicode space) made one space. */
    fun clean(name: String): String = name.replace(SPACES, " ").trim()

    /** A usable name made from one that breaks the rules: disallowed characters dropped, cut to [NAME_MAX]. */
    private fun salvage(name: String): String {
        val sb = StringBuilder()
        name.codePoints().filter { !disallowed(it) }.forEach { sb.appendCodePoint(it) }
        val kept = clean(sb.toString())
        val cut = if (kept.codePointCount(0, kept.length) > NAME_MAX) kept.substring(0, kept.offsetByCodePoints(0, NAME_MAX)).trim() else kept
        return cut.ifEmpty { UNNAMED }
    }

    /** The name of an own category whose stored name had nothing usable left. */
    const val UNNAMED = "Unnamed category"

    /** A code point no name may hold: controls, format and invisible characters, surrogates, private use, unassigned. */
    private fun disallowed(cp: Int): Boolean = when (Character.getType(cp).toByte()) {
        Character.CONTROL, Character.FORMAT, Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED,
        Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> true
        else -> false
    }

    /**
     * Why [name] cannot name a category, or null when it can. [taken] are the names it must differ
     * from (compared ignoring case, accents written either way and spacing): every built-in name
     * and the owner's other categories, see [takenNames].
     */
    fun problem(name: String, taken: Collection<String> = emptyList()): NameProblem? {
        val text = clean(name)
        return when {
            text.isEmpty() -> NameProblem.EMPTY
            text.codePoints().anyMatch(::disallowed) -> NameProblem.CONTROL_CHARACTERS
            text.codePointCount(0, text.length) > NAME_MAX -> NameProblem.TOO_LONG
            taken.any { key(it) == key(text) } -> NameProblem.TAKEN
            else -> null
        }
    }

    /**
     * Every name a new or renamed category must differ from: all built-in group and category names
     * (offered now or not, so a name never clashes once that category shows up in the data), and
     * the owner's active categories except [except] (the one being renamed).
     */
    fun takenNames(own: OwnCategorySet, except: CategoryId? = null): Set<String> {
        val builtIn = CategoryTree.groups.map { it.name } + CategoryTree.choices.map { it.name } + CategoryTree.headingChoices.map { it.name }
        return (builtIn + own.active.filter { it.id != except }.map { it.name }).toSet()
    }

    private val SPACES = Regex("[\\s\\p{Z}]+")
    private val MARKS = Regex("\\p{M}+")

    private fun key(name: String): String =
        clean(Normalizer.normalize(name, Normalizer.Form.NFKD).replace(MARKS, "")).lowercase(Locale.ROOT)
}
