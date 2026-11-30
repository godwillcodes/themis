package codes.godwill.themis.lock

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.LockGate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The lock gate never composes the app's content while locked, and composes it once open. */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class LockGateTest {

    @get:Rule val compose = createEmptyComposeRule()

    @Test fun `while locked the content is never composed, and once open it is`() {
        var lock by mutableStateOf(LockScreenState(LockState.Locked()))
        var compositions = 0
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            LockGate(lock, onUnlock = {}, onNoScreenLockExplained = {}, onOpenSecuritySettings = {}) {
                compositions++
                Text("SECRET CONTENT")
            }
        }
        compose.waitForIdle()
        assertEquals(0, compositions, "nothing of the app is composed behind the lock")
        compose.onNodeWithText("SECRET CONTENT").assertDoesNotExist()
        compose.onNodeWithText("Themis is locked").assertExists()

        lock = LockScreenState(LockState.Open)
        compose.waitForIdle()
        assertTrue(compositions > 0)
        compose.onNodeWithText("SECRET CONTENT").assertExists()

        lock = LockScreenState(LockState.Locked(cancelled = true))
        compose.waitForIdle()
        compose.onNodeWithText("SECRET CONTENT").assertDoesNotExist()
        compose.onNodeWithText("Use screen lock").assertDoesNotExist()

        lock = LockScreenState(LockState.Locked(cancelled = true), offerFallback = true)
        compose.waitForIdle()
        compose.onNodeWithText("Use screen lock").assertExists()
        compose.onNodeWithText("SECRET CONTENT").assertDoesNotExist()
    }
}
