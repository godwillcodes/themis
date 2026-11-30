package codes.godwill.themis.ui.state

import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.categories.Catalog
import codes.godwill.themis.core.categories.CategoryId
import codes.godwill.themis.core.categories.OwnCategorySet
import codes.godwill.themis.data.CategoryStore
import codes.godwill.themis.core.categories.CategoryResult
import codes.godwill.themis.core.categories.FirstRunGroup
import codes.godwill.themis.core.categories.FirstRunPlan
import codes.godwill.themis.core.categories.PersonMode
import codes.godwill.themis.core.insights.AllInsights
import codes.godwill.themis.core.insights.Insight
import codes.godwill.themis.core.insights.InsightValue
import codes.godwill.themis.data.LedgerRepository
import codes.godwill.themis.ui.format.TimeFormat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.time.YearMonth

/**
 * [MeaningSource] over the data layer's [LedgerRepository]: every call is the repository's own.
 * A first-run group is named by the repository's opaque id ([LedgerRepository.groupIdOf], a keyed
 * hash of its counterparty), so no name or number ever reaches the screens' saved state.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RepositoryMeaningSource(private val repository: LedgerRepository) : MeaningSource {
    override fun categoryFor(key: TransactionKey): Flow<CategoryResult> = repository.categoryFor(key)

    override fun personModeFor(key: TransactionKey): Flow<PersonMode?> = repository.personModeFor(key)

    override fun monthCategories(month: YearMonth): Flow<Map<TransactionKey, CategoryId?>> = repository.monthCategories(month)

    /**
     * Through [LedgerRepository.monthCategories] for each month the keys fall in, so the entries
     * behind an insight (which can span the whole history) cost one query per month rather than
     * one per entry, and come from the same memory as the month screen. A key the ledger no
     * longer has is left out.
     */
    override fun categoriesFor(keys: Set<TransactionKey>): Flow<Map<TransactionKey, CategoryId?>> {
        if (keys.isEmpty()) return flowOf(emptyMap())
        return repository.ledger()
            .map { ledger -> ledger.entries.filter { it.key in keys }.map { YearMonth.from(TimeFormat.date(it.occurredAtMs)) }.toSortedSet() }
            .distinctUntilChanged()
            .flatMapLatest { months ->
                if (months.isEmpty()) {
                    flowOf(emptyMap())
                } else {
                    combine(months.map { repository.monthCategories(it) }) { maps -> maps.flatMap { m -> m.entries }.filter { it.key in keys }.associate { it.key to it.value } }
                }
            }
    }

    override suspend fun answerCategory(key: TransactionKey, category: CategoryId, personMode: PersonMode?, note: String?) =
        repository.answerCategory(key, category, personMode, note)

    override fun firstRun(): Flow<FirstRunPlan> = repository.firstRun()

    override fun groupIdOf(group: FirstRunGroup): String? = repository.groupIdOf(group)

    /** False when the group was labelled meanwhile (by a prompt, say); the plan's next emission drops it either way. */
    override suspend fun answerGroup(groupId: String, category: CategoryId, personMode: PersonMode?): Boolean =
        repository.answerGroup(groupId, category, personMode)

    override fun insights(month: YearMonth): Flow<AllInsights> = repository.insights(month)

    override fun headline(month: YearMonth): Flow<List<Insight>> = repository.headline(month)

    override fun subjectName(subject: InsightValue.Subject): String? = repository.subjectName(subject)

    override fun unlabelled(): Flow<List<TransactionKey>> = repository.unlabelled()

    override fun catalog(): Flow<Catalog> = repository.catalog()

    override fun ownCategories(): Flow<OwnCategorySet> = repository.ownCategories()

    override suspend fun createOwnCategory(name: String, parent: CategoryId?): CategoryId? =
        (repository.createOwnCategory(name, parent) as? CategoryStore.OwnResult.Done)?.id

    override suspend fun renameOwnCategory(id: CategoryId, name: String): Boolean =
        repository.renameOwnCategory(id, name) is CategoryStore.OwnResult.Done

    override suspend fun deleteOwnCategory(id: CategoryId, moveTo: CategoryId?): Boolean = repository.deleteOwnCategory(id, moveTo)
}
