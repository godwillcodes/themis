package codes.godwill.themis.data

import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.balances.BalanceAnchor
import codes.godwill.themis.core.balances.BalanceCheck
import codes.godwill.themis.core.balances.BalanceCheckRecord
import codes.godwill.themis.core.balances.BalanceQuestionReason
import codes.godwill.themis.ingest.ScanResult
import codes.godwill.themis.ingest.ScanTrigger
import codes.godwill.themis.testing.Fixtures
import codes.godwill.themis.testing.Harness
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.ThemisAppState
import codes.godwill.themis.ui.model.AccountUi
import codes.godwill.themis.ui.model.BalanceCheckAnswer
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The balance check on home, end to end: what is stored for each answer, and when the question
 * shows and goes. Synthetic messages only.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class BalanceCheckStoreTest {

    private lateinit var h: Harness

    @Before
    fun setUp() {
        Harness.grantSms()
        h = Harness()
        // The owner typed KSh 20,000 for Absa on 1 February, then a KSh 1,250 card payment on the 11th.
        h.clock.now = Fixtures.at(2026, 2, 1, 9, 0)
        runBlocking { h.repository.setBalanceAnchor(Provider.ABSA, Money(20_000_00)) }
        h.provider.add("AbsaBank", Fixtures.absaCard(), Fixtures.at(2026, 2, 11, 13, 0))
        h.clock.now = Fixtures.at(2026, 2, 12, 9, 0)
        assertEquals(ScanResult.Kind.OK, runBlocking { h.ingestor.scan(ScanTrigger.MANUAL) }.kind)
    }

    @After
    fun tearDown() = h.close()

    @Test
    fun `Right stores a confirmed balance, not a typed one, and answers the check for today`() = runBlocking<Unit> {
        h.repository.confirmBalance(Provider.ABSA, Money(18_750_00))
        val now = h.clock.now
        assertEquals(BalanceAnchor(Provider.ABSA, Money(18_750_00), now, confirmed = true), h.repository.balanceAnchors().first().last())
        assertEquals(listOf(BalanceCheckRecord(Provider.ABSA, now, null)), h.repository.balanceChecks().first())
    }

    @Test
    fun `Ask me later holds the question three days, and Not quite stores no balance`() = runBlocking<Unit> {
        val now = h.clock.now
        h.repository.answerBalanceCheck(Provider.ABSA, later = true)
        assertEquals(listOf(BalanceCheckRecord(Provider.ABSA, now, BalanceCheck.snoozeUntil(now))), h.repository.balanceChecks().first())
        assertEquals(now + 3 * 86_400_000L, BalanceCheck.snoozeUntil(now))

        h.clock.now += 60_000
        h.repository.answerBalanceCheck(Provider.AIRTEL_MONEY, later = false)
        assertEquals(1, h.repository.balanceAnchors().first().size)
        assertEquals(BalanceCheckRecord(Provider.AIRTEL_MONEY, h.clock.now, null), h.repository.balanceChecks().first().first { it.account == Provider.AIRTEL_MONEY })
        assertFailsWith<IllegalArgumentException> { h.repository.answerBalanceCheck(Provider.PESALINK, later = false) }
        assertFailsWith<IllegalArgumentException> { h.repository.confirmBalance(Provider.PESALINK, Money(1_00)) }
    }

    @Test
    fun `home asks about a worked-out Absa balance over a week old, and Right makes it go and seals the card`() {
        val model = ThemisViewModel(h.repository, h.ingestor.allowedSenders, h.clock)
        model.setPermission(PermissionState.GRANTED)
        model.viewModelScope.launch { model.state.collect {} }
        try {
            val check = model.await { it.balanceCheck }
            assertEquals(AccountUi.ABSA, check.account)
            assertEquals(UiMoney(18_750_00), check.amount)
            assertEquals(BalanceQuestionReason.CONFIRMATION_OLD, check.reason)

            model.actions(onAllowSms = {}, onOpenSettings = {}).onBalanceCheck(check, BalanceCheckAnswer.RIGHT)
            val after = model.await { s -> s.takeIf { it.balanceCheck == null && it.balances.of(AccountUi.ABSA)?.confirmed == true } }
            assertEquals(UiMoney(18_750_00), after.balances.of(AccountUi.ABSA)?.amount)
            val stored = runBlocking { h.repository.balanceAnchors().first() }.last()
            assertTrue(stored.confirmed)
        } finally {
            model.viewModelScope.cancel()
        }
    }

    @Test
    fun `Right on a figure a new message has since moved stores nothing, and the new figure is asked`() {
        val model = ThemisViewModel(h.repository, h.ingestor.allowedSenders, h.clock)
        model.setPermission(PermissionState.GRANTED)
        model.viewModelScope.launch { model.state.collect {} }
        try {
            val drawn = model.await { it.balanceCheck }
            assertEquals(UiMoney(18_750_00), drawn.amount)
            // Another KSh 1,250 card payment arrives before the owner taps.
            h.provider.add("AbsaBank", Fixtures.absaCard(), Fixtures.at(2026, 2, 12, 8, 0))
            assertEquals(ScanResult.Kind.OK, runBlocking { h.ingestor.scan(ScanTrigger.MANUAL) }.kind)
            val moved = model.await { s -> s.balanceCheck?.takeIf { it.amount == UiMoney(17_500_00) } }
            model.actions(onAllowSms = {}, onOpenSettings = {}).onBalanceCheck(drawn, BalanceCheckAnswer.RIGHT)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(200)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(runBlocking { h.repository.balanceAnchors().first() }.none { it.confirmed })
            assertEquals(moved, model.state.value.balanceCheck)
        } finally {
            model.viewModelScope.cancel()
        }
    }

    @Test
    fun `Ask me later hides the question, and it is back three days on`() {
        val model = ThemisViewModel(h.repository, h.ingestor.allowedSenders, h.clock)
        model.setPermission(PermissionState.GRANTED)
        model.viewModelScope.launch { model.state.collect {} }
        try {
            val check = model.await { it.balanceCheck }
            model.actions(onAllowSms = {}, onOpenSettings = {}).onBalanceCheck(check, BalanceCheckAnswer.LATER)
            model.await { s -> s.takeIf { it.balanceCheck == null } }
            assertNull(model.state.value.balanceCheck)
        } finally {
            model.viewModelScope.cancel()
        }
        // Three days and a minute later, a fresh start asks again.
        h.clock.now += 3 * 86_400_000L + 60_000
        val again = ThemisViewModel(h.repository, h.ingestor.allowedSenders, h.clock)
        again.setPermission(PermissionState.GRANTED)
        again.viewModelScope.launch { again.state.collect {} }
        try {
            assertEquals(AccountUi.ABSA, again.await { it.balanceCheck }.account)
        } finally {
            again.viewModelScope.cancel()
        }
    }

    private fun <T : Any> ThemisViewModel.await(found: (ThemisAppState) -> T?): T {
        val deadline = System.currentTimeMillis() + 15_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            found(state.value)?.let { return it }
            check(System.currentTimeMillis() < deadline) { "Timed out" }
            Thread.sleep(5)
        }
    }
}
