package codes.godwill.themis.lock

import androidx.biometric.BiometricPrompt
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The app lock's rules, with no Android: cold start, time in the background, the prompt's results, and a phone with no screen lock. */
class LockMachineTest {

    private val on = LockPolicy(enabled = true, delay = LockDelay.ONE_MINUTE)
    private val off = LockPolicy(enabled = false)

    private fun locked(policy: LockPolicy = on) = LockMachine().apply { coldStart(policy, deviceSecure = true) }

    private fun open(policy: LockPolicy = on) = locked(policy).apply { promptShown(); unlockSucceeded() }

    private fun LockMachine.isOpen() = state == LockState.Open

    // ---- Cold start ------------------------------------------------------------------------------

    @Test fun `nothing shows before the first decision`() {
        assertIs<LockState.Locked>(LockMachine().state)
    }

    @Test fun `a cold start locks when the lock is on and the phone has a screen lock`() {
        val m = locked()
        assertEquals(LockState.Locked(prompting = false, autoPrompt = true, cancelled = false), m.state)
        assertFalse(m.deviceUnprotected)
    }

    @Test fun `a cold start with the lock off opens`() {
        val m = LockMachine().apply { coldStart(off, deviceSecure = true) }
        assertTrue(m.isOpen())
        assertFalse(m.deviceUnprotected)
    }

    @Test fun `a cold start on a phone with no screen lock opens and says so`() {
        val m = LockMachine().apply { coldStart(on, deviceSecure = false) }
        assertTrue(m.isOpen())
        assertTrue(m.deviceUnprotected)
    }

    @Test fun `with the lock off a phone with no screen lock is nothing to explain`() {
        val m = LockMachine().apply { coldStart(off, deviceSecure = false) }
        assertTrue(m.isOpen())
        assertFalse(m.deviceUnprotected)
    }

    // ---- Time in the background --------------------------------------------------------------------

    @Test fun `one minute - back after 59,999 ms stays open, after 60,000 ms locks`() {
        val stay = open().apply { background(1_000); foreground(1_000 + 59_999, on, true) }
        assertTrue(stay.isOpen())
        val lock = open().apply { background(1_000); foreground(1_000 + 60_000, on, true) }
        assertEquals(LockState.Locked(), lock.state)
        val later = open().apply { background(1_000); foreground(1_000 + 60_001, on, true) }
        assertIs<LockState.Locked>(later.state)
    }

    @Test fun `five minutes - back after 299,999 ms stays open, after 300,000 ms locks`() {
        val five = on.copy(delay = LockDelay.FIVE_MINUTES)
        assertTrue(open(five).apply { background(0); foreground(299_999, five, true) }.isOpen())
        assertIs<LockState.Locked>(open(five).apply { background(0); foreground(300_000, five, true) }.state)
    }

    @Test fun `immediately - any time away locks, even none`() {
        val now = on.copy(delay = LockDelay.IMMEDIATELY)
        assertIs<LockState.Locked>(open(now).apply { background(5_000); foreground(5_000, now, true) }.state)
        assertIs<LockState.Locked>(open(now).apply { background(5_000); foreground(5_001, now, true) }.state)
    }

    @Test fun `a clock that runs backwards locks`() {
        val m = open().apply { background(10_000); foreground(9_999, on, true) }
        assertIs<LockState.Locked>(m.state)
    }

    @Test fun `coming to the front without having left changes nothing`() {
        val m = open().apply { foreground(10_000_000, on, true) }
        assertTrue(m.isOpen())
    }

    @Test fun `time away counts from the first time the app left`() {
        val m = open().apply { background(0); background(50_000); foreground(70_000, on, true) }
        assertIs<LockState.Locked>(m.state)
    }

    @Test fun `coming back ends the time away`() {
        val m = open().apply { background(0); foreground(10_000, on, true); foreground(500_000, on, true) }
        assertTrue(m.isOpen())
    }

    @Test fun `the delay is read when the app comes back`() {
        val m = open().apply { background(0) }
        m.foreground(30_000, on.copy(delay = LockDelay.IMMEDIATELY), true)
        assertIs<LockState.Locked>(m.state)
    }

    @Test fun `with the lock off, time away never locks`() {
        val m = LockMachine().apply { coldStart(off, true); background(0); foreground(10_000_000, off, true) }
        assertTrue(m.isOpen())
    }

    @Test fun `a screen lock removed while away opens the app and says so`() {
        val m = locked().apply { background(0); foreground(1, on, deviceSecure = false) }
        assertTrue(m.isOpen())
        assertTrue(m.deviceUnprotected)
    }

    @Test fun `a screen lock set while away clears the explanation`() {
        val m = LockMachine().apply { coldStart(on, false) }
        assertTrue(m.deviceUnprotected)
        m.background(0)
        m.foreground(1_000, on, deviceSecure = true)
        assertFalse(m.deviceUnprotected)
        assertTrue(m.isOpen(), "a second away is less than the minute")
    }

    // ---- The unlock prompt ---------------------------------------------------------------------------

    @Test fun `showing the prompt stops it being raised again by itself`() {
        val m = locked().apply { promptShown() }
        assertEquals(LockState.Locked(prompting = true, autoPrompt = false, cancelled = false), m.state)
    }

    @Test fun `unlocking opens`() {
        val m = locked().apply { promptShown(); unlockSucceeded() }
        assertTrue(m.isOpen())
    }

    @Test fun `a cancelled or failed prompt stays locked and offers Unlock`() {
        val m = locked().apply { promptShown(); unlockCancelled() }
        assertEquals(LockState.Locked(prompting = false, autoPrompt = false, cancelled = true), m.state)
    }

    @Test fun `showing the prompt again clears the cancel`() {
        val m = locked().apply { promptShown(); unlockCancelled(); promptShown() }
        assertEquals(LockState.Locked(prompting = true, autoPrompt = false, cancelled = false), m.state)
    }

    @Test fun `coming back after a cancel raises the prompt again`() {
        val m = locked().apply { promptShown(); unlockCancelled(); background(0); foreground(1, on, true) }
        assertEquals(LockState.Locked(prompting = false, autoPrompt = true, cancelled = true), m.state)
    }

    @Test fun `coming back while the prompt is up changes nothing`() {
        val m = locked().apply { promptShown(); foreground(1, on, true) }
        assertEquals(LockState.Locked(prompting = true, autoPrompt = false, cancelled = false), m.state)
    }

    @Test fun `an unlock that comes while away does not clear the time away`() {
        // On Android 11 and later the PIN is typed inside the prompt's own window, so a real
        // absence that began with the prompt up still counts after the unlock.
        val m = locked().apply { promptShown(); background(0); unlockSucceeded(); foreground(10 * 60_000, on, true) }
        assertIs<LockState.Locked>(m.state)
    }

    @Test fun `an unlock while away, back before the delay, stays open`() {
        val m = locked().apply { promptShown(); background(0); unlockSucceeded(); foreground(59_999, on, true) }
        assertTrue(m.isOpen())
    }

    @Test fun `the prompt's result may come after the app is back in front`() {
        val now = on.copy(delay = LockDelay.IMMEDIATELY)
        val m = locked(now).apply { promptShown(); background(0); foreground(5_000, now, true); unlockSucceeded() }
        assertTrue(m.isOpen())
    }

    @Test fun `unlocking keeps any time away counted while locked`() {
        val m = locked().apply { unlockCancelled(); background(0); unlockSucceeded(); foreground(600_000, on, true) }
        assertIs<LockState.Locked>(m.state)
    }

    @Test fun `prompt results while open change nothing`() {
        val m = open()
        m.promptShown()
        assertTrue(m.isOpen())
        m.unlockCancelled()
        assertTrue(m.isOpen())
        m.unlockSucceeded()
        assertTrue(m.isOpen())
    }

    @Test fun `no screen lock to check opens only when the phone agrees it has none`() {
        val secure = locked().apply { promptShown(); noDeviceCredential(on, deviceSecure = true) }
        assertEquals(LockState.Locked(prompting = false, autoPrompt = false, cancelled = true), secure.state)
        assertFalse(secure.deviceUnprotected)
        val none = locked().apply { promptShown(); noDeviceCredential(on, deviceSecure = false) }
        assertTrue(none.isOpen())
        assertTrue(none.deviceUnprotected)
    }

    // ---- The setting ------------------------------------------------------------------------------

    @Test fun `turning the lock off opens and forgets the time away`() {
        val m = open().apply { background(0); policyChanged(off, true) }
        assertTrue(m.isOpen())
        m.foreground(600_000, on, true)
        assertTrue(m.isOpen(), "the time away before the lock was turned off does not count")
    }

    @Test fun `turning the lock on does not lock there and then`() {
        val m = LockMachine().apply { coldStart(off, true); policyChanged(on, true) }
        assertTrue(m.isOpen())
        m.background(0)
        m.foreground(60_000, on, true)
        assertIs<LockState.Locked>(m.state)
    }

    @Test fun `turning the lock on with no screen lock says so, and off stops saying so`() {
        val m = LockMachine().apply { coldStart(off, false); policyChanged(on, false) }
        assertTrue(m.deviceUnprotected)
        m.policyChanged(off, false)
        assertFalse(m.deviceUnprotected)
    }

    @Test fun `changing the delay while locked keeps the lock`() {
        val m = locked().apply { policyChanged(on.copy(delay = LockDelay.FIVE_MINUTES), true) }
        assertIs<LockState.Locked>(m.state)
    }

    // ---- The prompt's error codes -----------------------------------------------------------------

    @Test fun `only nothing-to-check errors are not a plain cancel`() {
        assertEquals(PromptEnd.NO_CREDENTIAL, PromptEnd.of(BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL))
        assertEquals(PromptEnd.NO_CREDENTIAL, PromptEnd.of(BiometricPrompt.ERROR_NO_BIOMETRICS))
        assertEquals(PromptEnd.NO_CREDENTIAL, PromptEnd.of(BiometricPrompt.ERROR_HW_NOT_PRESENT))
        listOf(
            BiometricPrompt.ERROR_USER_CANCELED, BiometricPrompt.ERROR_CANCELED, BiometricPrompt.ERROR_TIMEOUT,
            BiometricPrompt.ERROR_LOCKOUT, BiometricPrompt.ERROR_LOCKOUT_PERMANENT, BiometricPrompt.ERROR_NEGATIVE_BUTTON,
            BiometricPrompt.ERROR_HW_UNAVAILABLE, BiometricPrompt.ERROR_UNABLE_TO_PROCESS, BiometricPrompt.ERROR_VENDOR, 9_999,
        ).forEach { assertEquals(PromptEnd.CANCELLED, PromptEnd.of(it), "code $it") }
    }

    @Test fun `the delays are what they say`() {
        assertEquals(0L, LockDelay.IMMEDIATELY.ms)
        assertEquals(60_000L, LockDelay.ONE_MINUTE.ms)
        assertEquals(300_000L, LockDelay.FIVE_MINUTES.ms)
        assertEquals(LockDelay.ONE_MINUTE, LockDelay.DEFAULT)
        assertEquals(LockDelay.FIVE_MINUTES, LockDelay.of("FIVE_MINUTES"))
        assertEquals(LockDelay.DEFAULT, LockDelay.of("SOMETIME"))
        assertEquals(LockDelay.DEFAULT, LockDelay.of(null))
    }
}
