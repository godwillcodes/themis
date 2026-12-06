package codes.godwill.themis.lock

import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.MainActivity
import codes.godwill.themis.notify.AndroidPromptPoster
import codes.godwill.themis.testing.Harness
import codes.godwill.themis.testing.TestApp
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/**
 * The lock in the real activity, under Robolectric: the lifecycle the activity feeds it, a
 * recreation that is not leaving, what shows while locked, and a link kept across process death.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class MainActivityLockTest {

    @get:Rule val compose = createEmptyComposeRule()

    private lateinit var h: Harness
    private val app get() = ApplicationProvider.getApplicationContext<TestApp>()

    @Before
    fun setUp() {
        Harness.grantSms()
        h = Harness()
        app.testGraph = h.graph
        LockSettingsStore.forDevice(app).setEnabled(true)
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
    }

    @After
    fun tearDown() {
        // Lets Compose's global snapshot work posted to the main looper finish, so no state
        // written here is left pending for the next test class in this JVM.
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        // The in-memory database is left open: the activity's flows may still be reading it on a
        // background thread, and closing it under them would throw into the next test. It holds
        // made-up data only and goes with the test's JVM.
        h.folder.deleteRecursively()
    }

    private fun ActivityScenario<MainActivity>.unlock() = onActivity { it.lock.promptShown(); it.lock.unlockSucceeded() }

    private fun ActivityScenario<MainActivity>.lockState(): LockState {
        var state: LockState? = null
        onActivity { state = it.lock.state.value.lock }
        return state!!
    }

    @Test fun `away past the delay, the activity locks when it is back in front`() {
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            assertIs<LockState.Locked>(s.lockState(), "a cold start locks")
            s.unlock()
            assertEquals(LockState.Open, s.lockState())
            s.moveToState(Lifecycle.State.CREATED)
            ShadowSystemClock.advanceBy(Duration.ofMinutes(2))
            s.moveToState(Lifecycle.State.RESUMED)
            assertIs<LockState.Locked>(s.lockState())
            compose.onNodeWithText("Themis is locked").assertExists()
        }
    }

    @Test fun `back in front before the delay, it stays open`() {
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.unlock()
            s.moveToState(Lifecycle.State.CREATED)
            ShadowSystemClock.advanceBy(Duration.ofSeconds(30))
            s.moveToState(Lifecycle.State.RESUMED)
            assertEquals(LockState.Open, s.lockState())
        }
    }

    @Test fun `a recreation (a fold, a rotation) is not leaving, even with the shortest delay`() {
        LockSettingsStore.forDevice(app).setDelay(LockDelay.IMMEDIATELY)
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.unlock()
            s.recreate()
            assertEquals(LockState.Open, s.lockState())
            compose.onNodeWithText("Themis is locked").assertDoesNotExist()
        }
    }

    @Test fun `the notification explanation never shows over the lock`() {
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.unlock()
            s.onActivity { it.explainingNotifications = true }
            compose.onNodeWithText("Want a nudge after you pay?").assertExists()
            s.moveToState(Lifecycle.State.CREATED)
            ShadowSystemClock.advanceBy(Duration.ofMinutes(2))
            s.moveToState(Lifecycle.State.RESUMED)
            assertIs<LockState.Locked>(s.lockState())
            compose.onNodeWithText("Want a nudge after you pay?").assertDoesNotExist()
            compose.onNodeWithText("Themis is locked").assertExists()
            // Unlocked, the question is back, since it was never answered.
            s.unlock()
            compose.onNodeWithText("Want a nudge after you pay?").assertExists()
        }
    }

    @Test fun `a notification's link survives the process being killed behind the lock`() {
        val intent = Intent(app, MainActivity::class.java)
            .setAction(AndroidPromptPoster.ACTION_LABEL)
            .putExtra(AndroidPromptPoster.EXTRA_LABEL_TOKEN, "0".repeat(32))
            .putExtra(AndroidPromptPoster.EXTRA_NOTIFICATION_ID, 7)
        val first = Robolectric.buildActivity(MainActivity::class.java, intent).setup()
        assertIs<LockState.Locked>(first.get().lock.state.value.lock)
        val saved = Bundle()
        first.pause().stop().saveInstanceState(saved).destroy()
        // A new process: a new activity with only the saved state, and a new lock with nothing waiting.
        val second = Robolectric.buildActivity(MainActivity::class.java, intent).setup(saved)
        val lock = second.get().lock
        assertIs<LockState.Locked>(lock.state.value.lock)
        lock.promptShown()
        assertEquals(IncomingLink.Label("0".repeat(32), 7), lock.unlockSucceeded())
        assertNull(lock.unlockSucceeded())
        second.pause().stop().destroy()
    }
}
