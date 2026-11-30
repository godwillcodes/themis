package codes.godwill.themis.lock

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.BuildConfig
import codes.godwill.themis.notify.AndroidPromptPoster
import codes.godwill.themis.testing.TestApp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The app lock with its stored settings, under Robolectric: links waiting behind the lock, the
 * one-time explanation, and the settings surviving a restart.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class AppLockControllerTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefsName = "test-lock-${System.nanoTime()}"
    private fun store(enabledByDefault: Boolean = true) =
        LockSettingsStore(context.getSharedPreferences(prefsName, Context.MODE_PRIVATE), enabledByDefault)

    private var now = 1_000L
    private var secure = true
    private fun controller(store: LockSettingsStore = store()) = AppLockController(store, { secure }, { now })

    private val label = IncomingLink.Label("opaque-token", 7)

    // ---- Links behind the lock ---------------------------------------------------------------

    @Test fun `a notification's link waits behind the lock and is delivered once, after unlocking`() {
        val c = controller()
        assertIs<LockState.Locked>(c.state.value.lock)
        assertNull(c.offer(label), "nothing is opened while locked")
        c.promptShown()
        assertEquals(label, c.unlockSucceeded())
        assertNull(c.unlockSucceeded(), "delivered once")
        assertEquals(LockState.Open, c.state.value.lock)
    }

    @Test fun `a link that arrives while open is delivered at once`() {
        val c = controller(store(enabledByDefault = false))
        assertEquals(IncomingLink.Insights, c.offer(IncomingLink.Insights))
    }

    @Test fun `the newest link wins`() {
        val c = controller()
        c.offer(label)
        c.offer(IncomingLink.Insights)
        assertEquals(IncomingLink.Insights, c.unlockSucceeded())
    }

    @Test fun `a cancelled prompt delivers nothing and keeps the link for the next unlock`() {
        val c = controller()
        c.offer(label)
        c.promptShown()
        assertNull(c.promptEnded(PromptEnd.CANCELLED))
        assertNull(c.background())
        assertNull(c.foreground())
        assertIs<LockState.Locked>(c.state.value.lock)
        assertEquals(label, c.unlockSucceeded())
    }

    @Test fun `a link that waited is delivered when the phone turns out to have no screen lock`() {
        val c = controller()
        c.offer(label)
        secure = false
        assertEquals(label, c.promptEnded(PromptEnd.NO_CREDENTIAL))
    }

    @Test fun `a no-credential error on a phone that has a screen lock stays locked`() {
        val c = controller()
        c.offer(label)
        assertNull(c.promptEnded(PromptEnd.NO_CREDENTIAL))
        assertIs<LockState.Locked>(c.state.value.lock)
    }

    @Test fun `a link that arrived after the app locked again waits too`() {
        val c = controller()
        c.unlockSucceeded()
        c.background()
        now += LockDelay.ONE_MINUTE.ms
        assertNull(c.foreground())
        assertNull(c.offer(label))
        assertEquals(label, c.unlockSucceeded())
    }

    // ---- Lifecycle -----------------------------------------------------------------------------------

    @Test fun `the prompt is raised by itself once per return to the front`() {
        val c = controller()
        assertTrue(c.shouldAutoPrompt)
        c.promptShown()
        assertFalse(c.shouldAutoPrompt)
        c.promptEnded(PromptEnd.CANCELLED)
        assertFalse(c.shouldAutoPrompt, "not raised again straight after a cancel")
        c.background()
        c.foreground()
        assertTrue(c.shouldAutoPrompt)
        c.unlockSucceeded()
        assertFalse(c.shouldAutoPrompt)
    }

    @Test fun `background time is read from the monotonic clock given`() {
        val c = controller()
        c.unlockSucceeded()
        c.background()
        now += 59_999
        c.foreground()
        assertEquals(LockState.Open, c.state.value.lock)
        c.background()
        now += 60_000
        c.foreground()
        assertIs<LockState.Locked>(c.state.value.lock)
    }

    // ---- No screen lock ------------------------------------------------------------------------------

    @Test fun `a phone with no screen lock is explained once and never locked`() {
        secure = false
        val s = store()
        val c = controller(s)
        assertEquals(LockScreenState(LockState.Open, explainNoScreenLock = true), c.state.value)
        assertFalse(c.settings.value.phoneHasScreenLock)
        c.noScreenLockExplained()
        assertEquals(LockScreenState(LockState.Open, explainNoScreenLock = false), c.state.value)
        // Restarted: still open, and not explained again.
        assertEquals(LockScreenState(LockState.Open, explainNoScreenLock = false), controller(store()).state.value)
    }

    @Test fun `the settings page sees a screen lock set meanwhile`() {
        secure = false
        val c = controller()
        assertFalse(c.settings.value.phoneHasScreenLock)
        secure = true
        c.refreshDevice()
        assertTrue(c.settings.value.phoneHasScreenLock)
    }

    // ---- The setting persists ------------------------------------------------------------------------

    @Test fun `turning the lock off persists, opens, and a restart starts open`() {
        val c = controller()
        c.offer(label)
        // Off can only be chosen from inside the open app; here straight from locked, it still opens and delivers.
        assertEquals(label, c.setEnabled(false))
        assertFalse(c.settings.value.enabled)
        assertFalse(store().policy().enabled)
        assertEquals(LockState.Open, controller().state.value.lock)
    }

    @Test fun `turning the lock on persists and the next cold start locks`() {
        val c = controller(store(enabledByDefault = false))
        assertEquals(LockState.Open, c.state.value.lock)
        c.setEnabled(true)
        assertEquals(LockState.Open, c.state.value.lock, "the owner is holding the phone")
        assertTrue(c.settings.value.enabled)
        assertIs<LockState.Locked>(controller(store(enabledByDefault = false)).state.value.lock)
    }

    @Test fun `the delay persists`() {
        val c = controller()
        c.setDelay(LockDelay.FIVE_MINUTES)
        assertEquals(LockDelay.FIVE_MINUTES, c.settings.value.delay)
        assertEquals(LockPolicy(enabled = true, delay = LockDelay.FIVE_MINUTES), store().policy())
        c.setDelay(LockDelay.IMMEDIATELY)
        assertEquals(LockDelay.IMMEDIATELY, store().policy().delay)
    }

    @Test fun `the lock is on by default with the default delay`() {
        assertEquals(LockPolicy(enabled = true, delay = LockDelay.ONE_MINUTE), store().policy())
        assertEquals(LockPolicy(enabled = false, delay = LockDelay.ONE_MINUTE), store(enabledByDefault = false).policy())
    }

    @Test fun `the device store follows the build's default, off in the debug build`() {
        // The release build's default (true) is checked by verifyReleaseBuildConfig.
        assertEquals(BuildConfig.APP_LOCK_DEFAULT, LockSettingsStore.forDevice(context).policy().enabled)
        assertFalse(BuildConfig.APP_LOCK_DEFAULT)
    }

    // ---- Notification intents -------------------------------------------------------------------------

    @Test fun `a prompt's intent becomes a label link with its token and notification`() {
        val intent = Intent(AndroidPromptPoster.ACTION_LABEL)
            .putExtra(AndroidPromptPoster.EXTRA_LABEL_TOKEN, "opaque-token")
            .putExtra(AndroidPromptPoster.EXTRA_NOTIFICATION_ID, 7)
        assertEquals(IncomingLink.Label("opaque-token", 7), IntentLinks.from(intent))
        val noId = Intent(AndroidPromptPoster.ACTION_LABEL).putExtra(AndroidPromptPoster.EXTRA_LABEL_TOKEN, "opaque-token")
        assertEquals(IncomingLink.Label("opaque-token", null), IntentLinks.from(noId))
        assertNull(IntentLinks.from(Intent(AndroidPromptPoster.ACTION_LABEL)), "no token, nothing to open")
    }

    @Test fun `the weekly summary's intent opens insights, anything else nothing`() {
        assertEquals(IncomingLink.Insights, IntentLinks.from(Intent(AndroidPromptPoster.ACTION_INSIGHTS)))
        assertNull(IntentLinks.from(Intent(Intent.ACTION_MAIN)))
        assertNull(IntentLinks.from(null))
    }

    @Test fun `a label link never prints its token`() {
        assertEquals("IncomingLink.Label(hidden)", label.toString())
    }

    // ---- Review findings (phase 10 third eye) -------------------------------------------------------------

    @Test fun `with the lock off a phone with no screen lock is never explained, coming back included`() {
        secure = false
        val c = controller(store(enabledByDefault = false))
        assertFalse(c.state.value.explainNoScreenLock)
        c.background()
        now += LockDelay.FIVE_MINUTES.ms
        c.foreground()
        assertEquals(LockScreenState(LockState.Open, explainNoScreenLock = false), c.state.value)
        assertFalse(c.state.value.explainNoScreenLock, "nothing to explain while the lock is off")
    }

    @Test fun `three prompts that fail straight away offer the screen lock's own confirmation, which unlocks`() {
        val c = controller()
        c.offer(label)
        repeat(AppLockController.FALLBACK_AFTER) { i ->
            assertFalse(c.state.value.offerFallback, "not before ${AppLockController.FALLBACK_AFTER} (after $i)")
            c.promptShown()
            now += 20
            assertNull(c.promptEnded(PromptEnd.of(androidx.biometric.BiometricPrompt.ERROR_HW_UNAVAILABLE)))
        }
        assertTrue(c.state.value.offerFallback)
        assertIs<LockState.Locked>(c.state.value.lock)
        c.fallbackShown()
        assertFalse(c.shouldAutoPrompt, "the system's prompt is not raised over the confirmation")
        assertEquals(label, c.fallbackEnded(confirmed = true))
        assertEquals(LockState.Open, c.state.value.lock)
        assertFalse(c.state.value.offerFallback)
    }

    @Test fun `a confirmation that is not completed stays locked and keeps offering it`() {
        val c = controller()
        repeat(3) { c.promptShown(); c.promptEnded(PromptEnd.CANCELLED) }
        assertTrue(c.state.value.offerFallback)
        c.fallbackShown()
        assertNull(c.fallbackEnded(confirmed = false))
        assertIs<LockState.Locked>(c.state.value.lock)
        assertTrue(c.state.value.offerFallback)
    }

    @Test fun `a prompt the owner used for a while does not count towards the fallback`() {
        val c = controller()
        repeat(2) { c.promptShown(); c.promptEnded(PromptEnd.CANCELLED) }
        c.promptShown()
        now += AppLockController.IMMEDIATE_MS
        c.promptEnded(PromptEnd.CANCELLED)
        assertFalse(c.state.value.offerFallback, "a second or more on screen reached the owner, and resets the count")
        repeat(2) { c.promptShown(); c.promptEnded(PromptEnd.CANCELLED) }
        assertFalse(c.state.value.offerFallback)
    }

    @Test fun `a no-credential end does not count, and a success resets the fallback count`() {
        val c = controller()
        repeat(2) { c.promptShown(); c.promptEnded(PromptEnd.CANCELLED) }
        c.promptShown()
        c.promptEnded(PromptEnd.NO_CREDENTIAL)
        assertFalse(c.state.value.offerFallback, "\"no screen lock\" is not a failure to show the prompt")
        c.promptShown()
        c.unlockSucceeded()
        c.background()
        now += LockDelay.ONE_MINUTE.ms
        c.foreground()
        repeat(2) { c.promptShown(); c.promptEnded(PromptEnd.CANCELLED) }
        assertFalse(c.state.value.offerFallback)
    }

    @Test fun `a link kept in saved state survives the process and is delivered after unlocking`() {
        val c = controller()
        assertNull(c.offer(label))
        val saved = android.os.Bundle()
        SavedLinks.save(c.pendingLink, saved)
        // The process is killed; a new one starts locked with nothing waiting.
        val next = controller()
        assertNull(next.pendingLink)
        assertNull(next.restorePending(SavedLinks.restore(saved)))
        next.promptShown()
        assertEquals(label, next.unlockSucceeded())
    }

    @Test fun `saved links round trip, and a newer link is not replaced by a saved one`() {
        fun roundTrip(link: IncomingLink?) = android.os.Bundle().also { SavedLinks.save(link, it) }.let(SavedLinks::restore)
        assertEquals(label, roundTrip(label))
        assertEquals(IncomingLink.Label("opaque-token", null), roundTrip(IncomingLink.Label("opaque-token", null)))
        assertEquals(IncomingLink.Insights, roundTrip(IncomingLink.Insights))
        assertNull(roundTrip(null))
        assertNull(SavedLinks.restore(null))
        val c = controller()
        c.offer(IncomingLink.Insights)
        c.restorePending(label)
        assertEquals(IncomingLink.Insights, c.unlockSucceeded())
        // Restored while open (the lock is off): delivered at once.
        assertEquals(label, controller(store(enabledByDefault = false)).restorePending(label))
    }

    @Test fun `a phone without a keyguard service never locks its owner out`() {
        LockSettingsStore.forDevice(context).setEnabled(true)
        val noKeyguard = object : android.content.ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getSystemService(name: String): Any? = if (name == Context.KEYGUARD_SERVICE) null else super.getSystemService(name)
        }
        val model = LockViewModel.Factory(noKeyguard).create(LockViewModel::class.java)
        assertEquals(LockState.Open, model.controller.state.value.lock)
        assertFalse(model.controller.settings.value.phoneHasScreenLock)
        // With a secure keyguard the same settings lock.
        org.robolectric.Shadows.shadowOf(context.getSystemService(android.app.KeyguardManager::class.java)).setIsDeviceSecure(true)
        assertIs<LockState.Locked>(LockViewModel.Factory(context).create(LockViewModel::class.java).controller.state.value.lock)
    }
}
