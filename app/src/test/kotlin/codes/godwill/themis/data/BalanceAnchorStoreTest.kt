package codes.godwill.themis.data

import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.balances.BalanceAnchor
import codes.godwill.themis.data.db.BalanceAnchorRow
import codes.godwill.themis.ingest.ScanResult
import codes.godwill.themis.ingest.ScanTrigger
import codes.godwill.themis.testing.Fixtures
import codes.godwill.themis.testing.Harness
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.model.AccountUi
import codes.godwill.themis.ui.model.BalanceTrust
import codes.godwill.themis.ui.model.PermissionState
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.state.ThemisViewModel
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The balances the owner gives (Absa's alerts print none): kept in the database append-only,
 * read back in order, carried into the Absa card, and never printed. Synthetic messages only.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class BalanceAnchorStoreTest {

    private lateinit var h: Harness
    private val t0 = Fixtures.at(2026, 2, 1, 13, 0)

    @Before
    fun setUp() {
        Harness.grantSms()
        h = Harness()
        h.clock.now = Fixtures.at(2026, 2, 3, 9, 0)
        // A KSh 1,250 card payment on Absa on the 1st, and an Airtel Money payment.
        h.provider.add("AbsaBank", Fixtures.absaCard(), t0)
        h.provider.add("AirtelMoney", Fixtures.airtelPay(11, "EXAMPLE TRADERS", 450, 2000, day = 1), t0 + 60_000)
        assertEquals(ScanResult.Kind.OK, runBlocking { h.ingestor.scan(ScanTrigger.MANUAL) }.kind)
    }

    @After
    fun tearDown() = h.close()

    @Test
    fun `a given balance is stored with its moment, read back in order, and an update adds a row`() = runBlocking {
        assertEquals(emptyList(), h.repository.balanceAnchors().first())
        h.repository.setBalanceAnchor(Provider.ABSA, Money(50_000_00))
        h.clock.now += 60_000
        h.repository.setBalanceAnchor(Provider.ABSA, Money(-1_200_00))
        assertEquals(
            listOf(
                BalanceAnchor(Provider.ABSA, Money(50_000_00), Fixtures.at(2026, 2, 3, 9, 0)),
                BalanceAnchor(Provider.ABSA, Money(-1_200_00), Fixtures.at(2026, 2, 3, 9, 1)),
            ),
            h.repository.balanceAnchors().first(),
        )
        assertEquals(2, h.database.edits().allBalanceAnchors().size)
    }

    @Test
    fun `an account that carries no balance is refused, and a damaged row is skipped rather than shown`() = runBlocking {
        assertFailsWith<IllegalArgumentException> { h.repository.setBalanceAnchor(Provider.PESALINK, Money(100_00)) }
        h.database.edits().insert(BalanceAnchorRow(account = "NOT_AN_ACCOUNT", amountMinor = 1, currency = "KES", atMs = 1))
        h.database.edits().insert(BalanceAnchorRow(account = "ABSA", amountMinor = 1, currency = "kes", atMs = 1))
        h.database.edits().insert(BalanceAnchorRow(account = "KENYA_POWER", amountMinor = 1, currency = "KES", atMs = 1))
        assertEquals(emptyList(), h.repository.balanceAnchors().first())
    }

    @Test
    fun `a stored row never prints its amount`() {
        val text = BalanceAnchorRow(account = "ABSA", amountMinor = 98_765_432, currency = "KES", atMs = 1).toString()
        assertFalse(text.contains("98765432") || text.contains("987654"), text)
    }

    @Test
    fun `entering a balance from the card turns the Absa card into a figure, carried by later alerts`() {
        val model = ThemisViewModel(h.repository, h.ingestor.allowedSenders, h.clock)
        model.setPermission(PermissionState.GRANTED)
        model.viewModelScope.launch { model.state.collect {} }
        try {
            val before = model.await { s -> s.balances.of(AccountUi.ABSA)?.takeIf { it.entries > 0 } }
            assertNull(before.amount)
            assertEquals(BalanceTrust.UNKNOWN, before.trust)

            model.actions(onAllowSms = {}, onOpenSettings = {}).onSetBalance(AccountUi.ABSA, UiMoney(20_000_00))
            val given = model.await { s -> s.balances.of(AccountUi.ABSA)?.takeIf { it.amount != null } }
            assertEquals(UiMoney(20_000_00), given.amount)
            assertTrue(given.ownerSet)

            // A later Absa alert carries it: 20,000 - 1,250.
            h.clock.now = Fixtures.at(2026, 2, 3, 12, 0)
            h.provider.add("AbsaBank", Fixtures.absaCard(), Fixtures.at(2026, 2, 3, 11, 0))
            assertEquals(ScanResult.Kind.OK, runBlocking { h.ingestor.scan(ScanTrigger.MANUAL) }.kind)
            val carried = model.await { s -> s.balances.of(AccountUi.ABSA)?.takeIf { it.amount == UiMoney(18_750_00) } }
            assertEquals(1, carried.movementsSince)
        } finally {
            model.viewModelScope.cancel()
        }
    }

    @Test
    fun `a balance for an account that carries none is ignored, not stored and not a crash`() {
        val model = ThemisViewModel(h.repository, h.ingestor.allowedSenders, h.clock)
        model.setPermission(PermissionState.GRANTED)
        model.viewModelScope.launch { model.state.collect {} }
        try {
            model.await { s -> s.balances.of(AccountUi.ABSA)?.takeIf { it.entries > 0 } }
            val actions = model.actions(onAllowSms = {}, onOpenSettings = {})
            actions.onSetBalance(AccountUi.PESALINK, UiMoney(100_00))
            actions.onSetBalance(AccountUi.KENYA_POWER, UiMoney(100_00))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0, runBlocking { h.database.edits().allBalanceAnchors() }.size)
        } finally {
            model.viewModelScope.cancel()
        }
    }

    @Test
    fun `a card's account list holds that account's rows only, every one of them, with no day totals`() {
        val model = ThemisViewModel(h.repository, h.ingestor.allowedSenders, h.clock)
        model.setPermission(PermissionState.GRANTED)
        model.viewModelScope.launch { model.state.collect {} }
        try {
            val overview = model.await { s ->
                (s.overview as? codes.godwill.themis.ui.model.LoadState.Ready)?.value?.takeIf { o -> o.days.sumOf { it.rows.size } >= 2 }
            }
            val all = overview.days.flatMap { it.rows }
            for (account in listOf(AccountUi.ABSA, AccountUi.AIRTEL_MONEY)) {
                val days = overview.onAccount(account)
                val rows = days.flatMap { it.rows }
                assertTrue(rows.isNotEmpty(), "$account has rows")
                assertTrue(rows.all { it.account == account })
                assertEquals(all.count { it.account == account }, rows.size)
                assertTrue(days.all { it.spent == null && it.rows.isNotEmpty() })
            }
            assertEquals(emptyList(), overview.onAccount(AccountUi.PESALINK))
        } finally {
            model.viewModelScope.cancel()
        }
    }

    private fun <T : Any> ThemisViewModel.await(found: (codes.godwill.themis.ui.ThemisAppState) -> T?): T {
        val deadline = System.currentTimeMillis() + 15_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            found(state.value)?.let { return it }
            check(System.currentTimeMillis() < deadline) { "Timed out" }
            Thread.sleep(5)
        }
    }
}
