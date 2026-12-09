package codes.godwill.themis.ui.state

import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.categories.CategoryId
import codes.godwill.themis.core.categories.CategoryResult
import codes.godwill.themis.core.categories.CategoryRule
import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.core.categories.CounterpartyKind
import codes.godwill.themis.core.categories.FirstRunGroup
import codes.godwill.themis.core.categories.FirstRunPlan
import codes.godwill.themis.core.categories.PersonMode
import codes.godwill.themis.core.insights.AllInsights
import codes.godwill.themis.core.insights.Insight
import codes.godwill.themis.core.insights.InsightValue
import codes.godwill.themis.data.DeepLink
import codes.godwill.themis.data.db.load
import codes.godwill.themis.ingest.ScanResult
import codes.godwill.themis.ingest.ScanTrigger
import codes.godwill.themis.testing.Fixtures
import codes.godwill.themis.testing.Fixtures.absaCard
import codes.godwill.themis.testing.Fixtures.airtelPay
import codes.godwill.themis.testing.Fixtures.airtelSend
import codes.godwill.themis.testing.Harness
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.AppTab
import codes.godwill.themis.ui.ThemisAppState
import codes.godwill.themis.ui.format.TimeFormat
import codes.godwill.themis.ui.model.Categories
import codes.godwill.themis.ui.model.EntryGroupLabel
import codes.godwill.themis.ui.model.InsightUiMapper
import codes.godwill.themis.ui.model.LoadState
import codes.godwill.themis.ui.model.PermissionState
import codes.godwill.themis.ui.model.PersonRule
import codes.godwill.themis.ui.screens.CategoryAnswer
import codes.godwill.themis.ui.model.CategoryUi
import codes.godwill.themis.ui.model.NewCategoryUi
import codes.godwill.themis.core.categories.OwnCategories
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.YearMonth
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The view model over the real repository: the first-run pass by the data layer's opaque group
 * ids, notification deep links, the person "always this?" answer, and the insights screen mapped
 * only when its inputs change. Synthetic messages only.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class ThemisViewModelTest {

    private lateinit var h: Harness
    private val t0 = Fixtures.at(2026, 2, 1, 13, 0)
    private val february = YearMonth.of(2026, 2)
    private val models = mutableListOf<ThemisViewModel>()

    @Before
    fun setUp() {
        Harness.grantSms()
        h = Harness()
        h.clock.now = Fixtures.at(2026, 2, 20, 12, 0)
        listOf(
            "AirtelMoney" to airtelPay(11, "EXAMPLE TRADERS", 450, 2000, day = 1),
            "AirtelMoney" to airtelPay(12, "EXAMPLE TRADERS", 300, 1700, day = 2),
            "AirtelMoney" to airtelSend(1, 500, 1200, day = 3),
            "AbsaBank" to absaCard(merchant = "EXAMPLE CAFE Nairobi KE"),
        ).forEachIndexed { i, (sender, body) -> h.provider.add(sender, body, t0 + i * 86_400_000L) }
        assertEquals(ScanResult.Kind.OK, runBlocking { h.ingestor.scan(ScanTrigger.MANUAL) }.kind)
    }

    @After
    fun tearDown() {
        models.forEach { it.viewModelScope.cancel() }
        h.close()
    }

    /** A view model whose state is being collected, as the screen collects it. */
    private fun model(meaning: MeaningSource?, mapper: InsightsMapper = InsightsMapper(InsightUiMapper::map)): ThemisViewModel {
        val model = ThemisViewModel(h.repository, h.ingestor.allowedSenders, h.clock, meaning, mapper)
        models += model
        model.setPermission(PermissionState.GRANTED)
        model.viewModelScope.launch { model.state.collect {} }
        return model
    }

    /** Runs the main looper (where the view model's state lands) until [found] gives a value. */
    private fun <T : Any> ThemisViewModel.await(what: String, found: (ThemisAppState) -> T?): T {
        val deadline = System.currentTimeMillis() + 15_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            found(state.value)?.let { return it }
            check(System.currentTimeMillis() < deadline) { "Timed out waiting for $what" }
            Thread.sleep(5)
        }
    }

    private fun <T : Any> awaitData(what: String, found: () -> T?): T {
        val deadline = System.currentTimeMillis() + 15_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            found()?.let { return it }
            check(System.currentTimeMillis() < deadline) { "Timed out waiting for $what" }
            Thread.sleep(5)
        }
    }

    /** Lets every pending emission land. */
    private fun settle() {
        repeat(20) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private fun entryKey(name: String): TransactionKey =
        runBlocking { h.database.ledger().load() }.entries.first { it.counterpartyName == name }.key

    private fun answer(id: String, rule: PersonRule? = null) = CategoryAnswer(Categories.byId(id)!!, "", rule)

    @Test
    fun `a first-run group is named by the data layer's opaque id, and answering it labels that group`() {
        val model = model(RepositoryMeaningSource(h.repository))
        val actions = model.actions(onAllowSms = {}, onOpenSettings = {})
        val firstRun = model.await("the first-run pass") { s -> s.firstRun?.takeIf { it.groups.isNotEmpty() } }
        val plan = runBlocking { h.repository.firstRun().first() }

        // Every id on screen is the repository's own, and none carries a name or a number.
        assertEquals(plan.groups.map { h.repository.groupIdOf(it) }, firstRun.groups.map { it.id })
        for (group in plan.groups) {
            val id = checkNotNull(h.repository.groupIdOf(group))
            val raw = group.counterparty.value
            val words = raw.substringAfter(':').substringBefore('|').split(' ').filter { it.length >= 3 }
            assertTrue(words.isNotEmpty())
            words.forEach { assertFalse(id.contains(it, ignoreCase = true), "no name in a group id") }
            val digits = raw.filter(Char::isDigit)
            if (digits.length >= 4) assertFalse(id.contains(digits), "no number in a group id")
            assertFalse(id.contains(raw, ignoreCase = true))
        }

        // The merchant with two payments: answering its group labels both, and nothing else.
        val traders = plan.groups.first { it.counterparty.kind == CounterpartyKind.MERCHANT && it.entries.size == 2 }
        val others = plan.groups.filter { it != traders }.flatMap { it.entries }
        val shown = firstRun.groups.first { it.id == h.repository.groupIdOf(traders) }
        assertEquals("EXAMPLE TRADERS", shown.name, "the name on screen comes from the data layer's names")
        actions.onGroupAnswer(shown.id, answer("shopping.clothes"))
        val clothes = CategoryTree.of("shopping.clothes")
        awaitData("the group's entries labelled") {
            runBlocking { traders.entries.map { h.repository.categoryFor(it).first().category } }.takeIf { all -> all.all { it == clothes } }
        }
        val after = runBlocking { others.map { h.repository.categoryFor(it).first().category } }
        assertTrue(after.none { it == clothes }, "no other group was labelled")
        model.await("the answered group gone from the pass") { s -> s.firstRun?.takeIf { f -> f.groups.none { it.id == shown.id } } }
    }

    @Test
    fun `the picker offers only what the data shows, and a category made in it labels the payment`() {
        val model = model(RepositoryMeaningSource(h.repository))
        val actions = model.actions(onAllowSms = {}, onOpenSettings = {})
        model.await("the month") { s -> (s.overview as? LoadState.Ready)?.value }
        val key = entryKey("EXAMPLE TRADERS")
        actions.onRequestCategory(key.value)
        val picker = model.await("the picker with what is on offer") { s -> s.picker?.takeIf { it.groups.isNotEmpty() } }
        val catalog = runBlocking { h.repository.catalog().first() }
        val offered = picker.groups.flatMap { g -> g.children.map { it.id } }
        assertEquals(catalog.ids.map { it.value }.toSet(), offered.toSet())
        assertTrue("people.family" !in offered && "other" !in offered, "nothing invented")
        assertTrue(picker.suggestions.all { it.id in offered }, "suggestions only from what is on offer")

        val made = NewCategoryUi("Shop stock", null)
        actions.onCategoryAnswer(key.value, CategoryAnswer(CategoryUi("", made.name, null, isOwn = true), "", null, made))
        val id = awaitData("the new category made and chosen") {
            runBlocking { h.repository.categoryFor(key).first().category }?.takeIf { OwnCategories.isOwn(it) }
        }
        assertEquals("Shop stock", runBlocking { h.repository.ownCategories().first() }.byId(id)?.name)
        // Both payments to the merchant carry it, and Settings lists it.
        runBlocking { h.database.ledger().load() }.entries.filter { it.counterpartyName == "EXAMPLE TRADERS" }
            .forEach { assertEquals(id, runBlocking { h.repository.categoryFor(it.key).first().category }) }
        val listed = model.await("settings listing it") { s -> s.settings.ownCategories?.categories?.takeIf { it.isNotEmpty() } }
        assertEquals(listOf(id.value), listed.map { it.id })

        actions.settings.onRenameCategory(id.value, "Stock for the shop")
        awaitData("renamed") { runBlocking { h.repository.ownCategories().first() }.byId(id)?.name?.takeIf { it == "Stock for the shop" } }
        actions.settings.onDeleteCategory(id.value, null)
        awaitData("deleted") { runBlocking { h.repository.ownCategories().first() }.active.takeIf { it.isEmpty() } }
        awaitData("unlabelled") { runBlocking { h.repository.categoryFor(key).first() }.takeIf { it.category == null } }
    }

    @Test
    fun `a category the data layer refuses to make reopens the picker, and nothing is written`() {
        val model = model(RepositoryMeaningSource(h.repository))
        val actions = model.actions(onAllowSms = {}, onOpenSettings = {})
        model.await("the month") { s -> (s.overview as? LoadState.Ready)?.value }
        val key = entryKey("EXAMPLE TRADERS")
        actions.onRequestCategory(key.value)
        model.await("the picker") { s -> s.picker?.takeIf { it.takenNames.isNotEmpty() } }
        val made = NewCategoryUi("Eating out", null)
        actions.onCategoryAnswer(key.value, CategoryAnswer(CategoryUi("", made.name, null, isOwn = true), "", null, made))
        model.await("the picker open again") { s -> s.picker?.takeIf { it.transaction?.key == key.value } }
        settle()
        assertEquals(key.value, model.state.value.picker?.transaction?.key, "the sheet is open again after the refusal")
        assertTrue(runBlocking { h.database.memory().allOwnCategories() }.isEmpty())
        assertNull(runBlocking { h.repository.categoryFor(key).first().category })
    }

    @Test
    fun `a first-run group can be answered with a category made in the picker`() {
        val model = model(RepositoryMeaningSource(h.repository))
        val actions = model.actions(onAllowSms = {}, onOpenSettings = {})
        val firstRun = model.await("the first-run pass") { s -> s.firstRun?.takeIf { it.groups.isNotEmpty() } }
        val group = firstRun.groups.first { it.name == "EXAMPLE TRADERS" }
        val made = NewCategoryUi("Supplies", "shopping")
        actions.onGroupAnswer(group.id, CategoryAnswer(CategoryUi("", made.name, "Shopping", isOwn = true), "", null, made))
        val key = entryKey("EXAMPLE TRADERS")
        val id = awaitData("the group labelled with the new category") {
            runBlocking { h.repository.categoryFor(key).first().category }?.takeIf { OwnCategories.isOwn(it) }
        }
        assertEquals(CategoryId("shopping"), id.group)
    }

    @Test
    fun `a deep link opens the picker for its entry, or the Insights tab, and is consumed`() {
        // The screen is on March; the entry is from February.
        h.clock.now = Fixtures.at(2026, 3, 5, 12, 0)
        val model = model(FakeMeaning())
        val actions = model.actions(onAllowSms = {}, onOpenSettings = {})
        model.await("the month") { s -> (s.overview as? LoadState.Ready)?.value }
        val key = entryKey("EXAMPLE TRADERS")

        h.repository.deepLinks.open(DeepLink.Label(key))
        val picker = model.await("the picker") { s -> s.picker }
        assertEquals(key.value, picker.transaction?.key)
        assertNull(h.repository.deepLinks.pending.value, "consumed once handled")

        h.repository.deepLinks.open(DeepLink.Insights)
        model.await("the Insights tab asked for") { s -> s.openTab?.takeIf { it == AppTab.INSIGHTS } }
        assertNull(model.state.value.picker, "the picker closes for the insights")
        assertNull(h.repository.deepLinks.pending.value)
        actions.onTabOpened()
        model.await("the request cleared once shown") { s -> s.takeIf { it.openTab == null } }
    }

    @Test
    fun `the round-up, the daily update and a balance check open their places, and are consumed`() {
        h.clock.now = Fixtures.at(2026, 3, 5, 12, 0)
        val model = model(FakeMeaning())
        val actions = model.actions(onAllowSms = {}, onOpenSettings = {})
        model.await("the month") { s -> (s.overview as? LoadState.Ready)?.value }
        actions.onPreviousMonth()

        h.repository.deepLinks.open(DeepLink.Today)
        model.await("today's month on the month tab") { s -> s.takeIf { it.openTab == AppTab.MONTH && (it.overview as? LoadState.Ready)?.value?.summary?.month == YearMonth.of(2026, 3) } }
        actions.onTabOpened()

        // A daily update about yesterday, the last day of last month: that month, not this one.
        h.repository.deepLinks.open(DeepLink.Day(java.time.LocalDate.of(2026, 2, 28)))
        model.await("the reported day's month on the month tab") { s -> s.takeIf { it.openTab == AppTab.MONTH && (it.overview as? LoadState.Ready)?.value?.summary?.month == YearMonth.of(2026, 2) } }
        actions.onTabOpened()

        h.repository.deepLinks.open(DeepLink.Unlabelled)
        model.await("the unlabelled list asked for") { s -> s.takeIf { it.openUnlabelled } }
        assertNull(h.repository.deepLinks.pending.value)
        actions.onTabOpened()
        model.await("cleared once shown") { s -> s.takeIf { !it.openUnlabelled } }

        h.repository.deepLinks.open(DeepLink.Balance(codes.godwill.themis.core.Provider.ABSA))
        model.await("Absa's balance asked for") { s -> s.takeIf { it.openBalance == codes.godwill.themis.ui.model.AccountUi.ABSA } }
        actions.onTabOpened()
        model.await("cleared once shown") { s -> s.takeIf { it.openBalance == null } }
    }

    @Test
    fun `a first-time send asks about a ride in its detail, and Yes labels it and asks each time after`() {
        val model = model(RepositoryMeaningSource(h.repository))
        val actions = model.actions(onAllowSms = {}, onOpenSettings = {})
        model.await("the month") { s -> (s.overview as? LoadState.Ready)?.value }
        val jane = entryKey("JANE EXAMPLE")
        assertTrue(model.await("the detail") { s -> s.detailFor(jane.value) }.askRide)
        assertFalse(model.state.value.detailFor(entryKey("EXAMPLE TRADERS").value)!!.askRide, "a merchant is never a ride question")

        actions.onRide(jane.value)
        model.await("labelled ride-hailing") { s -> s.detailFor(jane.value)?.takeIf { !it.askRide && it.row.category != null } }
        assertEquals(codes.godwill.themis.core.categories.RIDE_HAILING, runBlocking { h.repository.categoryFor(jane).first() }.category)
        assertEquals(PersonMode.ASK_EACH_TIME, runBlocking { h.repository.personModeFor(jane).first() })
    }

    @Test
    fun `for a person, ask each time reaches the data layer, and the picker starts from it next time`() {
        val model = model(RepositoryMeaningSource(h.repository))
        val actions = model.actions(onAllowSms = {}, onOpenSettings = {})
        model.await("the month") { s -> (s.overview as? LoadState.Ready)?.value }
        val key = entryKey("JANE EXAMPLE")

        actions.onRequestCategory(key.value)
        val first = model.await("the person picker") { s -> s.picker?.takeIf { it.isPerson } }
        assertTrue(first.firstAnswerForPerson)
        assertEquals(PersonRule.ALWAYS, first.personRule)

        actions.onCategoryAnswer(key.value, answer("home.rent", PersonRule.ASK_EACH_TIME))
        val row = awaitData("the person answer stored") { runBlocking { h.database.memory().allPeople() }.lastOrNull() }
        assertEquals(PersonMode.ASK_EACH_TIME.name, row.mode)
        awaitData("this entry labelled") {
            runBlocking { h.repository.categoryFor(key).first().category }?.takeIf { it == CategoryTree.of("home.rent") }
        }

        actions.onRequestCategory(key.value)
        val again = model.await("the picker with the stored mode") { s -> s.picker?.takeIf { it.isPerson && !it.firstAnswerForPerson } }
        assertEquals(PersonRule.ASK_EACH_TIME, again.personRule)
    }

    @Test
    fun `the insights screen is mapped once, not again for changes it does not read`() {
        val all = runBlocking { h.repository.insights(february).first() }
        val headline = runBlocking { h.repository.headline(february).first() }
        val calls = AtomicInteger()
        val counting = InsightsMapper { a, hl, rowOf, name -> calls.incrementAndGet(); InsightUiMapper.map(a, hl, rowOf, name) }
        val model = model(FakeMeaning(insights = all, headline = headline), counting)
        val actions = model.actions(onAllowSms = {}, onOpenSettings = {})
        model.await("the insights") { s -> (s.insights as? LoadState.Ready)?.value }
        settle()
        val mapped = calls.get()
        assertTrue(mapped >= 1)

        // Two changes the insights do not read: "Your accounts" opens, then a picker opens.
        actions.onEditAccounts()
        model.await("the accounts page") { s -> s.accounts }
        actions.onCancelAccounts()
        actions.onRequestCategory(entryKey("EXAMPLE TRADERS").value)
        model.await("the picker") { s -> s.picker }
        settle()
        assertEquals(mapped, calls.get(), "no new mapping for state the insights do not read")
        assertNotNull((model.state.value.insights as? LoadState.Ready)?.value)
    }

    @Test
    fun `an entry behind an insight from last month is categorised from the merchant's answer`() {
        // A December payment, so the history covers the whole of last month's same days and the
        // insights compare with it; then a January payment to the same merchant, inside those days (1 to 20).
        val december = "TEST0000014. Ksh 100 paid to EXAMPLE KIOSK account 123456 on 31/12/2025 13:05 " +
            "Fee Ksh 0 Bal:Ksh 2650. MPESA ID:TEST0000514"
        h.provider.add("AirtelMoney", december, Fixtures.at(2025, 12, 31, 13, 5))
        val january = "TEST0000013. Ksh 200 paid to EXAMPLE TRADERS account 123456 on 10/01/2026 13:05 " +
            "Fee Ksh 0 Bal:Ksh 2450. MPESA ID:TEST0000513"
        h.provider.add("AirtelMoney", january, Fixtures.at(2026, 1, 10, 13, 5))
        assertEquals(ScanResult.Kind.OK, runBlocking { h.ingestor.scan(ScanTrigger.MANUAL) }.kind)
        val ledger = runBlocking { h.database.ledger().load() }
        val traders = ledger.entries.filter { it.counterpartyName == "EXAMPLE TRADERS" }
        val janKey = traders.single { YearMonth.from(TimeFormat.date(it.occurredAtMs)) == YearMonth.of(2026, 1) }.key
        val febKey = traders.first { YearMonth.from(TimeFormat.date(it.occurredAtMs)) == february }.key
        // The owner answers a February payment; the merchant memory covers the January one.
        runBlocking { h.repository.answerCategory(febKey, CategoryTree.of("food.groceries"), null, null) }
        assertEquals(CategoryTree.of("food.groceries"), runBlocking { h.repository.categoryFor(janKey).first().category })

        val model = model(RepositoryMeaningSource(h.repository))
        val line = model.await("last month's payment behind an insight, labelled") { s ->
            val ui = (s.insights as? LoadState.Ready)?.value ?: return@await null
            val groups = ui.figures.values.flatMap { it.groups }
            val previous = groups.filter { it.label == EntryGroupLabel.PREVIOUS }
            check(previous.isNotEmpty()) { "a figure compares with last month" }
            previous.flatMap { it.lines }.firstOrNull { it.row.key == janKey.value && it.row.category != null }
        }
        assertEquals("Groceries", line.row.category)
    }

    /** A MeaningSource with fixed answers. */
    private class FakeMeaning(
        private val insights: AllInsights? = null,
        private val headline: List<Insight> = emptyList(),
    ) : MeaningSource {
        override fun categoryFor(key: TransactionKey): Flow<CategoryResult> = flowOf(CategoryResult(null, CategoryRule.NONE, null, emptyList()))
        override fun monthCategories(month: YearMonth): Flow<Map<TransactionKey, CategoryId?>> = flowOf(emptyMap())
        override suspend fun answerCategory(key: TransactionKey, category: CategoryId, personMode: PersonMode?, note: String?) = Unit
        override fun firstRun(): Flow<FirstRunPlan> = flowOf(FirstRunPlan("KES", Money(0L), Money(0L), emptyList(), emptyList(), Money(0L)))
        override fun groupIdOf(group: FirstRunGroup): String? = null
        override suspend fun answerGroup(groupId: String, category: CategoryId, personMode: PersonMode?): Boolean = false
        override fun insights(month: YearMonth): Flow<AllInsights> = if (insights != null) flowOf(insights) else kotlinx.coroutines.flow.emptyFlow()
        override fun headline(month: YearMonth): Flow<List<Insight>> = flowOf(headline)
        override fun subjectName(subject: InsightValue.Subject): String? = null
        override fun unlabelled(): Flow<List<TransactionKey>> = flowOf(emptyList())
    }
}
