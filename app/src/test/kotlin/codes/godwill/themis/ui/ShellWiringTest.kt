package codes.godwill.themis.ui

import codes.godwill.themis.ui.model.BankNameMatchUi
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.model.LoadState
import androidx.compose.ui.test.performScrollTo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.chat.ChatFeature
import codes.godwill.themis.chat.LocalChat
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.digest.DigestFeature
import codes.godwill.themis.digest.LocalDigest
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.adaptive.LocalIgnoreWindowPosture
import codes.godwill.themis.ui.model.BalanceFixtures
import codes.godwill.themis.ui.preview.SampleData
import codes.godwill.themis.ui.preview.sampleAppState
import codes.godwill.themis.ui.theme.LocalReducedMotion
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The shell's wiring of wave 2: "Ask Themis" opens the chat only when the build has one, the
 * chat's figures open their transactions (loading one from another month first) and its key
 * settings open the digest's keys; the compact balance cards open the full card and its payments.
 * Fakes stand in for the connected build's chat and digest. Made-up data only.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, sdk = [35])
class ShellWiringTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val known = SampleData.details.keys.first()
    private val elsewhere = "msg:TEST0000099"

    private class FakeChat(val entry: String) : ChatFeature {
        override val available = true

        @Composable
        override fun Page(onBack: (() -> Unit)?, onOpenEntry: (TransactionKey) -> Unit, onOpenKeys: () -> Unit) {
            Column {
                Text("Made-up chat page")
                TextButton(onClick = { onOpenEntry(TransactionKey.restore(entry)) }) { Text("Open the entry") }
                TextButton(onClick = onOpenKeys) { Text("Open the keys") }
                if (onBack != null) TextButton(onClick = onBack) { Text("Leave the chat") }
            }
        }
    }

    private object FakeDigest : DigestFeature {
        override val available = true

        @Composable override fun SettingsEntry(onOpen: () -> Unit) = Unit

        @Composable override fun Page(onBack: () -> Unit) = Unit

        @Composable override fun KeysPage(onBack: () -> Unit) {
            Column {
                Text("Made-up keys page")
                TextButton(onClick = onBack) { Text("Back to the chat") }
            }
        }
    }

    private fun show(chat: ChatFeature?, wide: Boolean = false, actions: ThemisActions = ThemisActions(), state: androidx.compose.runtime.State<ThemisAppState>? = null) {
        RuntimeEnvironment.setQualifiers(if (wide) "w791dp-h820dp-land-xxhdpi" else "w411dp-h900dp-xxhdpi")
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            CompositionLocalProvider(
                LocalReducedMotion provides true,
                LocalIgnoreWindowPosture provides true,
                LocalDigest provides FakeDigest,
                *(if (chat != null) arrayOf(LocalChat provides chat) else emptyArray()),
            ) {
                ThemisApp(state?.value ?: sampleAppState().copy(balances = BalanceFixtures.week), actions)
            }
        }
        compose.waitForIdle()
    }

    @Test fun `without a chat there is no way to ask`() {
        show(chat = null)
        compose.onAllNodesWithContentDescription("Ask Themis").assertCountEquals(0)
        show(chat = null, wide = true)
        compose.onAllNodesWithContentDescription("Ask Themis").assertCountEquals(0)
    }

    @Test fun `Ask Themis opens the chat, and the chat's figure opens its transaction`() {
        show(FakeChat(known))
        compose.onNodeWithContentDescription("Ask Themis").performClick()
        compose.onNodeWithText("Made-up chat page").assertExists()
        // On the outer screen the chat takes the bar's place.
        compose.onAllNodesWithContentDescription("Ask Themis").assertCountEquals(0)
        compose.onNodeWithText("Open the entry").performClick()
        compose.waitForIdle()
        // The detail replaces the chat on the outer screen.
        compose.onAllNodesWithText("Made-up chat page").assertCountEquals(0)
    }

    @Test fun `an entry from another month is loaded before it opens`() {
        val asked = mutableListOf<String>()
        show(FakeChat(elsewhere), actions = ThemisActions(onShowEntry = { asked += it }))
        compose.onNodeWithContentDescription("Ask Themis").performClick()
        compose.onNodeWithText("Open the entry").performClick()
        compose.waitForIdle()
        assertEquals(listOf(elsewhere), asked)
        // Not loaded (the made-up state never changes): the chat stays rather than an empty detail.
        compose.onNodeWithText("Made-up chat page").assertExists()
    }

    @Test fun `the chat's key settings open the AI keys, and back returns to the chat`() {
        show(FakeChat(known))
        compose.onNodeWithContentDescription("Ask Themis").performClick()
        compose.onNodeWithText("Open the keys").performClick()
        compose.onNodeWithText("Made-up keys page").assertExists()
        compose.onNodeWithText("Back to the chat").performClick()
        compose.onNodeWithText("Made-up chat page").assertExists()
    }

    @Test fun `on the inner screen the chat sits beside the rail and an entry opens beside it`() {
        show(FakeChat(known), wide = true)
        compose.onNodeWithContentDescription("Ask Themis").performClick()
        compose.onNodeWithText("Made-up chat page").assertExists()
        // The rail stays, with the way back to the tabs.
        compose.onNodeWithContentDescription("Ask Themis").assertExists()
        compose.onNodeWithText("Open the entry").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Made-up chat page").assertExists()
    }

    @Test fun `a compact balance card opens the full card, which opens the account's payments`() {
        show(chat = null)
        compose.onNodeWithText("Show its payments").assertDoesNotExist()
        compose.onAllNodesWithContentDescription("Airtel Money balance", substring = true)[0].performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Show its payments").assertExists().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Show its payments").assertDoesNotExist()
        compose.onNodeWithText("Show everything").assertExists()
    }

    @Test fun `on the inner screen the full card opens in the detail pane`() {
        show(chat = null, wide = true)
        compose.onAllNodesWithContentDescription("Absa balance", substring = true)[0].performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Show its payments").assertExists()
    }

    @Test fun `on the inner screen a tab switch closes the full card`() {
        show(chat = null, wide = true)
        compose.onAllNodesWithContentDescription("Absa balance", substring = true)[0].performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Show its payments").assertExists()
        compose.onAllNodesWithContentDescription("Insights")[0].performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Show its payments").assertDoesNotExist()
    }

    @Test fun `on the outer screen a tab switch forgets a chat entry still loading, so it never opens later`() {
        // The entry is not loaded yet: the made-up state starts without it, and loads it after the switch.
        val loaded = sampleAppState().copy(balances = BalanceFixtures.week)
        val state = androidx.compose.runtime.mutableStateOf(loaded.copy(details = loaded.details - known))
        val asked = mutableListOf<String>()
        show(FakeChat(known), actions = ThemisActions(onShowEntry = { asked += it }), state = state)
        compose.onNodeWithContentDescription("Ask Themis").performClick()
        compose.onNodeWithText("Open the entry").performClick()
        compose.waitForIdle()
        assertEquals(listOf(known), asked)
        // The chat covers the bar on the outer screen: the switch comes from a notification (the weekly summary opens Insights).
        state.value = state.value.copy(openTab = AppTab.INSIGHTS)
        compose.waitForIdle()
        compose.onAllNodesWithText("Made-up chat page").assertCountEquals(0)
        state.value = loaded
        compose.waitForIdle()
        // No detail opened over Insights.
        compose.onAllNodesWithText("The details").assertCountEquals(0)
    }

    @Test fun `Not a transfer offers Undo, which takes the marks off the same two entries`() {
        val base = sampleAppState().copy(balances = BalanceFixtures.week)
        val o = (base.overview as LoadState.Ready).value
        val match = BankNameMatchUi(UiMoney(200_000), java.time.LocalDate.of(2026, 11, 3), listOf("msg:made-up-debit", "am:MADEUP0001"))
        val state = androidx.compose.runtime.mutableStateOf(base.copy(overview = LoadState.Ready(o.copy(summary = o.summary.copy(bankNameMatches = listOf(match))))))
        val marked = mutableListOf<List<String>>()
        val undone = mutableListOf<List<String>>()
        show(chat = null, actions = ThemisActions(onNotTransfer = { marked += it }, onUndoNotTransfer = { undone += it }), state = state)
        compose.onNodeWithText("Not a transfer").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf(match.keys), marked)
        compose.onNodeWithText("Undo").assertExists().performClick()
        compose.waitForIdle()
        assertEquals(listOf(match.keys), undone)
    }
}
