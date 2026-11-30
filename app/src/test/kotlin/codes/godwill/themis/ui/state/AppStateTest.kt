package codes.godwill.themis.ui.state

import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.engine.totals
import codes.godwill.themis.ingest.ScanResult
import codes.godwill.themis.ingest.ScanTrigger
import codes.godwill.themis.testing.Fixtures
import codes.godwill.themis.testing.Fixtures.absaCard
import codes.godwill.themis.testing.Fixtures.airtelSend
import codes.godwill.themis.testing.Harness
import codes.godwill.themis.testing.SoftwareWrapper
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.data.keys.MessageKeySecretStore
import codes.godwill.themis.ui.model.FailureReason
import codes.godwill.themis.ui.model.ScanBanner
import codes.godwill.themis.ui.model.ScanHealthUi
import codes.godwill.themis.ui.model.ScanProblem
import java.io.File
import kotlin.test.assertFalse
import codes.godwill.themis.ui.model.Figure
import codes.godwill.themis.ui.model.LedgerUiMapper
import codes.godwill.themis.ui.model.LoadState
import codes.godwill.themis.ui.model.PermissionState
import codes.godwill.themis.ui.model.ReviewAction
import codes.godwill.themis.ui.model.ReviewKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.YearMonth
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The app's state, built from the repository's flows, against the engine. Synthetic messages only. */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class AppStateTest {

    private lateinit var h: Harness

    @Before
    fun setUp() {
        Harness.grantSms()
        h = Harness()
        h.clock.now = Fixtures.at(2026, 2, 3, 9, 0)
    }

    @After
    fun tearDown() = h.close()

    private val t0 = Fixtures.at(2026, 2, 1, 13, 0)
    private val february = YearMonth.of(2026, 2)

    private fun data(): AppData = runBlocking {
        val r = h.repository
        AppData(r.ledger().first(), r.edits().first(), r.unknownMessages().first(), r.templates().first(), r.scanStatus().first(), r.ownIdentityAsked.first())
    }

    private fun state(permission: PermissionState = PermissionState.GRANTED, ui: AppUi = AppUi(february, permission)) =
        AppStateBuilder.build(data(), ui, h.ingestor.allowedSenders, h.clock.now)

    /** The same phone and database, but a message-key secret that is not the one the ledger was built with. */
    private fun withAnotherKey() = Harness(
        context = h.context, provider = h.provider, folder = h.folder, clock = h.clock,
        secrets = MessageKeySecretStore(File(h.folder, "another-secret"), SoftwareWrapper()),
        database = h.database, identityStore = h.identityStore,
    )

    private fun stateOf(harness: Harness): codes.godwill.themis.ui.ThemisAppState = runBlocking {
        val r = harness.repository
        val d = AppData(r.ledger().first(), r.edits().first(), r.unknownMessages().first(), r.templates().first(), r.scanStatus().first(), r.ownIdentityAsked.first())
        AppStateBuilder.build(d, AppUi(february, PermissionState.GRANTED), harness.ingestor.allowedSenders, h.clock.now)
    }

    private fun seed() {
        h.provider.add("AirtelMoney", airtelSend(1, 100, 900), t0, t0)
        h.provider.add("AirtelMoney", airtelSend(2, 200, 600, time = "2:00 PM"), t0 + 3_600_000, t0 + 3_600_000)
        h.provider.add("AbsaBank", absaCard(), t0 + 7_200_000)
        h.provider.add("absabank", Fixtures.UNKNOWN_ABSA, t0 + 10_800_000)
        assertEquals(ScanResult.Kind.OK, runBlocking { h.ingestor.scan(ScanTrigger.MANUAL) }.kind)
    }

    @Test
    fun `every figure on screen is the engine's figure for the month, with the engine's keys`() {
        seed()
        val ledger = data().ledger
        val engine = totals(ledger, february).byCurrency.getValue("KES")
        val overview = assertIs<LoadState.Ready<codes.godwill.themis.ui.model.MonthOverviewUi>>(state().overview).value
        for (f in Figure.entries) {
            val e = LedgerUiMapper.engineFigure(f, engine) ?: continue
            assertEquals(e.total.minorUnits, overview.summary.total(f).minor, "$f")
            assertEquals(e.lines.map { it.key.value }.distinct(), overview.summary.keys[f].orEmpty(), "$f")
        }
        // 100 + 200 + 1,250, and the 100 the balances cannot explain.
        assertEquals(1_550_00, overview.summary.total(Figure.MONEY_OUT).minor)
        assertEquals(-100_00, overview.summary.total(Figure.UNEXPLAINED).minor)
        // A detail exists for every row the month shows.
        val s = state()
        overview.days.flatMap { it.rows }.forEach { assertNotNull(s.details[it.key]) }
    }

    @Test
    fun `the review queue counts engine items and unknown messages, and a dismissal hides one`() {
        seed()
        val s = state()
        val kinds = s.review.sections.flatMap { it.items }.map { it.kind }.toSet()
        assertEquals(setOf(ReviewKind.UNKNOWN_MESSAGE, ReviewKind.BALANCE_GAP), kinds)
        val unknown = s.review.sections.flatMap { it.items }.single { it.kind == ReviewKind.UNKNOWN_MESSAGE }
        assertEquals("AbsaBank", unknown.sender)
        assertEquals(s.review.count, (s.overview as LoadState.Ready).value.reviewCount)

        runBlocking { ReviewAnswers.answer(h.repository, unknown, ReviewAction.LEAVE_AS_IS) }
        val after = state()
        assertTrue(after.review.sections.flatMap { it.items }.none { it.kind == ReviewKind.UNKNOWN_MESSAGE })
        assertEquals(s.review.count - 1, after.review.count)
    }

    @Test
    fun `onboarding shows until SMS access is granted, then the accounts question once`() {
        val asking = state(PermissionState.NOT_ASKED)
        assertNotNull(asking.onboarding)
        assertEquals(listOf("AbsaBank", "AirtelMoney", "Kenya Power", "PesaLink"), asking.onboarding!!.senders)
        assertNull(asking.accounts)

        val granted = state()
        assertNull(granted.onboarding)
        assertNotNull(granted.accounts)

        runBlocking { h.repository.skipOwnIdentity() }
        assertNull(state().accounts)
    }

    @Test
    fun `saving the owner's accounts stores them and answers the question`() {
        runBlocking {
            h.repository.setOwnIdentity(h.repository.currentOwnIdentity().copy(absaEnding = "0000", airtelNumber = "0700000099"))
        }
        assertNull(state().accounts)
        val own = runBlocking { h.repository.currentOwnIdentity() }
        assertEquals("0000", own.absaEnding)
        assertEquals("0700000099", own.airtelNumber)
    }

    @Test
    fun `before the first scan finishes the month is loading, after it an empty inbox is an empty month`() {
        assertIs<LoadState.Loading>(state().overview)
        assertEquals(ScanResult.Kind.OK, runBlocking { h.ingestor.scan(ScanTrigger.FIRST_RUN) }.kind)
        val ready = assertIs<LoadState.Ready<codes.godwill.themis.ui.model.MonthOverviewUi>>(state().overview)
        assertTrue(ready.value.isEmpty)
    }

    @Test
    fun `a category answer is shown on the row by its name`() {
        seed()
        val key = data().ledger.entries.first().key
        runBlocking { h.repository.setCategory(key, "food.groceries") }
        val row = (state().overview as LoadState.Ready).value.days.flatMap { it.rows }.single { it.key == key.value }
        assertEquals("Groceries", row.category)
    }

    // --- Scan health -----------------------------------------------------------------------

    @Test
    fun `with entries on screen, a key that no longer matches is shown as its own failure`() {
        seed()
        val other = withAnotherKey()
        assertEquals(ScanResult.Kind.KEY_UNAVAILABLE, runBlocking { other.ingestor.scan(ScanTrigger.APP_OPEN) }.kind)
        val s = stateOf(other)
        // The month is still shown: the stored ledger is safe.
        assertIs<LoadState.Ready<codes.godwill.themis.ui.model.MonthOverviewUi>>(s.overview)
        assertEquals(ScanProblem.KEY_UNAVAILABLE, s.scan.problem)
        assertEquals(ScanBanner.Failed(ScanProblem.KEY_UNAVAILABLE), s.scan.banner(h.clock.now))
        assertFalse(ScanProblem.KEY_UNAVAILABLE.retryHelps)
        assertNotNull(s.scan.lastSuccessAtMs)
    }

    @Test
    fun `with no transactions yet, a key that no longer matches says so instead of a generic read failure`() {
        // Only a message no parser knows: stored, but the ledger has no entries.
        h.provider.add("absabank", Fixtures.UNKNOWN_ABSA, t0)
        assertEquals(ScanResult.Kind.OK, runBlocking { h.ingestor.scan(ScanTrigger.FIRST_RUN) }.kind)
        assertTrue(data().ledger.entries.isEmpty())
        val other = withAnotherKey()
        assertEquals(ScanResult.Kind.KEY_UNAVAILABLE, runBlocking { other.ingestor.scan(ScanTrigger.APP_OPEN) }.kind)
        assertEquals(LoadState.Failed(FailureReason.KEY_UNAVAILABLE), stateOf(other).overview)
    }

    @Test
    fun `a transient failure with entries on screen shows a retry banner, and success clears it`() {
        seed()
        assertNull(state().scan.banner(h.clock.now))
        val ok = state().scan.lastSuccessAtMs
        assertNotNull(ok)
        // Other failures map to the retryable problem; no permission is onboarding's to show.
        assertEquals(ScanProblem.READ_FAILED, AppStateBuilder.problemOf(ScanResult.Kind.PROVIDER_ERROR))
        assertEquals(ScanProblem.READ_FAILED, AppStateBuilder.problemOf(ScanResult.Kind.STORE_FAILED))
        assertEquals(ScanProblem.READ_FAILED, AppStateBuilder.problemOf(ScanResult.Kind.LEDGER_FAILED))
        assertEquals(ScanProblem.KEY_UNAVAILABLE, AppStateBuilder.problemOf(ScanResult.Kind.KEY_UNAVAILABLE))
        assertNull(AppStateBuilder.problemOf(ScanResult.Kind.NO_PERMISSION))
        assertNull(AppStateBuilder.problemOf(ScanResult.Kind.OK))
        assertNull(AppStateBuilder.problemOf(null))
        assertTrue(ScanProblem.READ_FAILED.retryHelps)
    }

    @Test
    fun `no successful check for over a day shows when the month was last updated`() {
        seed()
        val last = assertNotNull(state().scan.lastSuccessAtMs)
        assertNull(state().scan.banner(last + ScanHealthUi.STALE_AFTER_MS))
        assertEquals(ScanBanner.Stale(last), state().scan.banner(last + ScanHealthUi.STALE_AFTER_MS + 60_000))
        // Not while a check is running.
        assertNull(ScanHealthUi(lastSuccessAtMs = last, running = true).banner(last + 2 * ScanHealthUi.STALE_AFTER_MS))
    }

    // --- Your accounts, later ---------------------------------------------------------------

    @Test
    fun `after skipping, the accounts can still be set later, and saving stores them and rebuilds`() {
        seed()
        runBlocking { h.repository.skipOwnIdentity() }
        val skipped = state()
        assertNull(skipped.accounts)
        assertTrue(skipped.accountsEditable)

        // "Your accounts" from the month screen opens the same question, as an edit.
        val editing = state(ui = AppUi(february, PermissionState.GRANTED, editingAccounts = true))
        val prompt = assertNotNull(editing.accounts)
        assertTrue(prompt.isEdit)

        val before = data().ledger
        runBlocking { AccountAnswers.save(h.repository, "0000", " 0700000099 ") }
        val own = runBlocking { h.repository.currentOwnIdentity() }
        assertEquals("0000", own.absaEnding)
        assertEquals("0700000099", own.airtelNumber)
        assertEquals(ScanResult.Kind.OK, data().status.lastResult)
        assertEquals(before.entries.map { it.key }, data().ledger.entries.map { it.key })

        // Opened again, it is prefilled with what was saved.
        val d = runBlocking { data().let { AppData(it.ledger, it.edits, it.unknown, it.templates, it.status, it.identityAsked, h.repository.currentOwnIdentity()) } }
        val reopened = AppStateBuilder.build(d, AppUi(february, PermissionState.GRANTED, editingAccounts = true), h.ingestor.allowedSenders, h.clock.now)
        assertEquals("0000", reopened.accounts?.absaEnding)
        assertEquals("0700000099", reopened.accounts?.airtelNumber)
        // Not before SMS access: onboarding comes first.
        assertFalse(state(PermissionState.NOT_ASKED).accountsEditable)
    }

    // --- Selections that survive a rebuild --------------------------------------------------

    @Test
    fun `a selected settlement still opens its transaction after the hold merges into it`() {
        h.provider.add("AbsaBank", absaCard("KES1,050.00", "UBER help.uber.comNL"), t0 + 7_200_000)
        assertEquals(ScanResult.Kind.OK, runBlocking { h.ingestor.scan(ScanTrigger.MANUAL) }.kind)
        val settlement = data().ledger.entries.single().key.value
        val token = SelectionToken.of(settlement)
        assertEquals(settlement, SelectionToken.resolve(token, state().selectableKeys))

        // The hold, read late, merges with it: the merged entry takes the hold's key.
        h.provider.add("AbsaBank", absaCard("KES1,000.00", "UBER * PENDING help.uber.comNL"), t0)
        assertEquals(ScanResult.Kind.OK, runBlocking { h.ingestor.scan(ScanTrigger.MANUAL) }.kind)
        val merged = data().ledger.entries.single()
        assertTrue(merged.key.value != settlement && settlement in merged.aliases.map { it.value }, "the settlement is an alias now")

        val s = state()
        val resolved = SelectionToken.resolve(token, s.selectableKeys)
        assertEquals(settlement, resolved)
        val detail = assertNotNull(s.detailFor(resolved))
        assertEquals(merged.key.value, detail.row.key)
        // A key no longer in the ledger resolves to nothing, and the detail closes.
        assertNull(SelectionToken.resolve(SelectionToken.of("absa:gone"), s.selectableKeys))
        assertNull(s.detailFor("absa:gone"))
    }

    @Test
    fun `the app state and its inputs print nothing private`() {
        seed()
        val d = data()
        val s = state()
        val key = d.ledger.entries.first().key.value
        listOf(d.toString(), s.toString()).forEach { text ->
            assertFalse("JANE EXAMPLE" in text)
            assertFalse("0700000001" in text)
            assertFalse(key in text)
        }
    }

    @Test
    fun `an insight entry's category arriving later re-maps the insights, and its row shows it`() {
        seed()
        val all = runBlocking { h.repository.insights(february).first() }
        val d = data()
        val cache = InsightsUiCache()
        val ui = AppUi(february, PermissionState.GRANTED)
        fun insightsWith(meaning: MeaningData) =
            assertIs<LoadState.Ready<codes.godwill.themis.ui.model.InsightsUi>>(
                AppStateBuilder.build(d.withMeaning(meaning), ui, h.ingestor.allowedSenders, h.clock.now, cache).insights,
            ).value
        val before = insightsWith(MeaningData(insights = all, available = true))
        val line = before.figures.values.flatMap { it.groups }.flatMap { it.lines }.first()
        assertNull(line.row.category)
        val key = codes.godwill.themis.core.TransactionKey.restore(line.row.key)
        val groceries = codes.godwill.themis.core.categories.CategoryTree.of("food.groceries")
        // The same insights, ledger and edits: only the categories of the insight entries are new.
        val after = insightsWith(MeaningData(insights = all, insightCategories = mapOf(key to groceries), available = true))
        val shown = after.figures.values.flatMap { it.groups }.flatMap { it.lines }.filter { it.row.key == line.row.key }
        assertTrue(shown.isNotEmpty())
        shown.forEach { assertEquals("Groceries", it.row.category) }
    }
}
