package codes.godwill.themis.ui.state

import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.categories.CategoryId
import codes.godwill.themis.core.categories.CategoryResult
import codes.godwill.themis.core.categories.CategoryRule
import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.core.categories.FirstRunGroup
import codes.godwill.themis.core.categories.FirstRunPlan
import codes.godwill.themis.core.categories.PersonMode
import codes.godwill.themis.core.insights.AllInsights
import codes.godwill.themis.core.insights.Insight
import codes.godwill.themis.core.insights.InsightValue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.YearMonth

/** The default categoriesFor answers from categoryFor, the same memory the insights use. */
class MeaningSourceTest {

    private val groceries = CategoryTree.of("food.groceries")
    private val labelled = TransactionKey.ofMessage(MessageKey("t-1"))
    private val unlabelled = TransactionKey.ofMessage(MessageKey("t-2"))

    private val source = object : MeaningSource {
        override fun categoryFor(key: TransactionKey): Flow<CategoryResult> =
            flowOf(CategoryResult(if (key == labelled) groceries else null, CategoryRule.NONE, null, emptyList()))
        override fun monthCategories(month: YearMonth): Flow<Map<TransactionKey, CategoryId?>> = flowOf(emptyMap())
        override suspend fun answerCategory(key: TransactionKey, category: CategoryId, personMode: PersonMode?, note: String?) = Unit
        override fun firstRun(): Flow<FirstRunPlan> = emptyFlow()
        override fun groupIdOf(group: FirstRunGroup): String? = null
        override suspend fun answerGroup(groupId: String, category: CategoryId, personMode: PersonMode?): Boolean = false
        override fun insights(month: YearMonth): Flow<AllInsights> = emptyFlow()
        override fun headline(month: YearMonth): Flow<List<Insight>> = emptyFlow()
        override fun subjectName(subject: InsightValue.Subject): String? = null
        override fun unlabelled(): Flow<List<TransactionKey>> = emptyFlow()
    }

    @Test fun `each key gets its category from categoryFor, null when it has none`() {
        val got = runBlocking { source.categoriesFor(setOf(labelled, unlabelled)).first() }
        assertEquals(mapOf(labelled to groceries, unlabelled to null), got)
        assertEquals(emptyMap<TransactionKey, CategoryId?>(), runBlocking { source.categoriesFor(emptySet()).first() })
    }
}
