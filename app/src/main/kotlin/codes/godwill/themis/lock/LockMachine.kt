package codes.godwill.themis.lock

/** How long the app may sit in the background before it asks to be unlocked again. */
enum class LockDelay(val ms: Long) {
    IMMEDIATELY(0L),
    ONE_MINUTE(60_000L),
    FIVE_MINUTES(300_000L),
    ;

    companion object {
        val DEFAULT = ONE_MINUTE

        /** A stored name back to its delay; anything unknown is the default. */
        fun of(name: String?): LockDelay = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

/** The owner's choice: whether the app locks, and after how long in the background. */
data class LockPolicy(val enabled: Boolean, val delay: LockDelay = LockDelay.DEFAULT)

/** Whether the app's content may be shown. */
sealed interface LockState {
    /** The content is shown. */
    data object Open : LockState

    /**
     * The content is hidden behind an opaque surface until the owner unlocks.
     * [prompting]: the system's unlock prompt is up (or the screen lock's own confirmation, see [AppLockController.fallbackShown]). [autoPrompt]: show the
     * prompt by itself the next time the screen is in front; cleared once it is shown, so a
     * cancelled prompt is not raised again and again. [cancelled]: the last prompt ended without
     * unlocking, so the screen offers Unlock.
     */
    data class Locked(val prompting: Boolean = false, val autoPrompt: Boolean = true, val cancelled: Boolean = false) : LockState
}

/**
 * The app lock's rules, with no Android in them, so every transition is tested. The activity
 * feeds it the lifecycle (cold start, background, foreground) and the unlock prompt's results.
 *
 * - A cold start locks, when the lock is on and the phone has a screen lock.
 * - Coming back after at least the chosen delay in the background locks; sooner does not. Time
 *   is the monotonic clock (SystemClock.elapsedRealtime on the phone, which counts deep sleep),
 *   so changing the phone's clock moves nothing. A time that runs backwards locks (fail closed).
 * - On Android 11 and later (minSdk is 31) the PIN, pattern or password is typed inside the
 *   BiometricPrompt window itself, which is not another activity, so the app does not leave
 *   while the owner unlocks. Unlocking therefore never clears a recorded time away: an absence
 *   that began before the unlock still counts when the app next comes to the front.
 * - A phone with no screen lock at all is never locked (the app cannot lock better than the phone,
 *   and must never lock its owner out); [deviceUnprotected] says so, for a one-time explanation.
 * - Turning the lock on never locks there and then: the owner is holding the phone.
 */
class LockMachine {
    /** Locked until [coldStart] says otherwise: nothing shows before the first decision. */
    var state: LockState = LockState.Locked()
        private set

    /** The lock is on but the phone has no screen lock, so the app stays open. */
    var deviceUnprotected: Boolean = false
        private set

    /** When the app last went to the background, on the monotonic clock; null while in front. */
    private var backgroundedAt: Long? = null

    fun coldStart(policy: LockPolicy, deviceSecure: Boolean) {
        backgroundedAt = null
        deviceUnprotected = policy.enabled && !deviceSecure
        state = if (policy.enabled && deviceSecure) LockState.Locked() else LockState.Open
    }

    /**
     * The app left the front. Only the first departure counts until the app is back in front;
     * leaving while the prompt is up is recorded like any other absence, and an unlock that comes
     * while away does not clear it ([unlockSucceeded]).
     */
    fun background(nowMs: Long) {
        if (backgroundedAt == null) backgroundedAt = nowMs
    }

    fun foreground(nowMs: Long, policy: LockPolicy, deviceSecure: Boolean) {
        val since = backgroundedAt
        backgroundedAt = null
        deviceUnprotected = policy.enabled && !deviceSecure
        if (!policy.enabled || !deviceSecure) {
            state = LockState.Open
            return
        }
        val current = state
        if (current is LockState.Locked) {
            // Back in front while still locked: offer the prompt again, unless it is already up.
            if (!current.prompting) state = current.copy(autoPrompt = true)
            return
        }
        if (since != null && (nowMs < since || nowMs - since >= policy.delay.ms)) state = LockState.Locked()
    }

    /** The system's prompt is being shown. */
    fun promptShown() {
        val current = state as? LockState.Locked ?: return
        state = current.copy(prompting = true, autoPrompt = false, cancelled = false)
    }

    /**
     * The owner unlocked. Any time away still being counted is kept: if the app is in the
     * background now, coming back after the delay locks it again.
     */
    fun unlockSucceeded() {
        if (state !is LockState.Locked) return
        state = LockState.Open
    }

    /**
     * The prompt closed without unlocking: cancelled, timed out, too many attempts, or any other
     * error. The content stays hidden and the screen offers Unlock. (A finger the sensor did not
     * recognise is not this: the prompt stays up and nothing changes.)
     */
    fun unlockCancelled() {
        val current = state as? LockState.Locked ?: return
        state = current.copy(prompting = false, autoPrompt = false, cancelled = true)
    }

    /**
     * The prompt said there is no screen lock to check. Only the phone's own answer, read again
     * as [deviceSecure], opens the app; an error alone never does.
     */
    fun noDeviceCredential(policy: LockPolicy, deviceSecure: Boolean) {
        if (deviceSecure) {
            unlockCancelled()
            return
        }
        deviceUnprotected = policy.enabled
        state = LockState.Open
    }

    /** The owner changed the setting, from inside the open app. */
    fun policyChanged(policy: LockPolicy, deviceSecure: Boolean) {
        deviceUnprotected = policy.enabled && !deviceSecure
        if (!policy.enabled) {
            backgroundedAt = null
            state = LockState.Open
        }
    }
}
