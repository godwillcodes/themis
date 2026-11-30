package codes.godwill.themis.ui.state

import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.categories.Catalog
import codes.godwill.themis.core.categories.CategoryId
import codes.godwill.themis.core.categories.OwnCategorySet
import codes.godwill.themis.core.categories.CategoryResult
import codes.godwill.themis.core.categories.FirstRunGroup
import codes.godwill.themis.core.categories.FirstRunPlan
import codes.godwill.themis.core.categories.PersonMode
import codes.godwill.themis.core.insights.AllInsights
import codes.godwill.themis.core.insights.Insight
import codes.godwill.themis.core.insights.InsightValue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.time.YearMonth

/**
 * What the screens need from the data layer for categories, the first-run pass and insights.
 * The data layer's repository implements it (or an adapter over it does); the view model reads
 * it, and tests and previews use a fake. Every flow emits again when the owner's answers or the
 * ledger change.
 */
interface MeaningSource {
    /** What the app decided for one transaction, with the picker's suggestions. */
    fun categoryFor(key: TransactionKey): Flow<CategoryResult>

    /** The "always this?" mode already chosen for the person [key]'s entry is with; null for a first answer, or no person. */
    fun personModeFor(key: TransactionKey): Flow<PersonMode?> = flowOf(null)

    /** Every entry of [month] with its category, null when it has none. */
    fun monthCategories(month: YearMonth): Flow<Map<TransactionKey, CategoryId?>>

    /**
     * Each of [keys] with its category, null when it has none, from the same memory the insights
     * use (rules, merchant and person answers, and per-entry answers). For the entries behind an
     * insight that fall outside the month on screen. The default maps [categoryFor] over the keys;
     * a data layer can answer it in one query instead.
     */
    fun categoriesFor(keys: Set<TransactionKey>): Flow<Map<TransactionKey, CategoryId?>> =
        if (keys.isEmpty()) {
            flowOf(emptyMap())
        } else {
            val ordered = keys.toList()
            combine(ordered.map { k -> categoryFor(k).map { it.category } }) { categories -> ordered.zip(categories).toMap() }
        }

    /** The owner's answer for one transaction. [personMode] only for a person, and then always given. */
    suspend fun answerCategory(key: TransactionKey, category: CategoryId, personMode: PersonMode?, note: String?)

    fun firstRun(): Flow<FirstRunPlan>

    /**
     * The data layer's opaque id for [group]: never its name or number. Available once [firstRun]
     * has emitted the plan that holds it; null before (a group without one is not shown).
     */
    fun groupIdOf(group: FirstRunGroup): String?

    /** The owner's answer for a whole first-run group, by [groupIdOf]. False when no group has that id any more. */
    suspend fun answerGroup(groupId: String, category: CategoryId, personMode: PersonMode?): Boolean

    fun insights(month: YearMonth): Flow<AllInsights>

    fun headline(month: YearMonth): Flow<List<Insight>>

    /** The owner's name for a merchant or person; null when there is none. */
    fun subjectName(subject: InsightValue.Subject): String?

    /** Spending the app could not label and the owner has not answered. */
    fun unlabelled(): Flow<List<TransactionKey>>

    /** What the picker offers: only categories the owner's data gives a reason for, and the owner's own. */
    fun catalog(): Flow<Catalog> = flowOf(Catalog.EMPTY)

    /** The owner's own categories. */
    fun ownCategories(): Flow<OwnCategorySet> = flowOf(OwnCategorySet.EMPTY)

    /** Makes an own category; its ID, or null when the name or parent was refused. */
    suspend fun createOwnCategory(name: String, parent: CategoryId?): CategoryId? = null

    /** Renames an own category; false when refused. */
    suspend fun renameOwnCategory(id: CategoryId, name: String): Boolean = false

    /** Deletes an own category, moving its labels to [moveTo] or leaving them unlabelled; false when nothing was deleted. */
    suspend fun deleteOwnCategory(id: CategoryId, moveTo: CategoryId?): Boolean = false
}

/** The latest of each [MeaningSource] flow. Null until it first emits, so a slow one never holds the month screen back. */
class MeaningData(
    val monthCategories: Map<TransactionKey, CategoryId?>? = null,
    /** The category of each entry behind an insight, from [MeaningSource.categoriesFor]; null until it emits. */
    val insightCategories: Map<TransactionKey, CategoryId?>? = null,
    /** The open picker's transaction, when the picker is open. */
    val picker: CategoryResult? = null,
    /** The mode already chosen for the open picker's person, null for a first answer. */
    val pickerPersonMode: PersonMode? = null,
    val firstRun: FirstRunPlan? = null,
    val insights: AllInsights? = null,
    val headline: List<Insight>? = null,
    val unlabelled: List<TransactionKey>? = null,
    val subjectName: (InsightValue.Subject) -> String? = { null },
    /** The data layer's id of each first-run group. */
    val groupIdOf: (FirstRunGroup) -> String? = { null },
    /** True when a source is wired; without one the insights screen says it is unavailable. */
    val available: Boolean = false,
    /** What the picker offers; null until it is worked out (the picker then offers only "Add your own category"). */
    val catalog: Catalog? = null,
    /** The owner's own categories, for their names. */
    val own: OwnCategorySet = OwnCategorySet.EMPTY,
) {
    override fun toString(): String = "MeaningData(hidden)"
}
