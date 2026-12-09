package codes.godwill.themis.lock

import androidx.biometric.BiometricPrompt
import codes.godwill.themis.ui.model.LockSettingsUi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What a notification tap or other intent asked the app to open. Held behind the lock until it opens. */
sealed interface IncomingLink {
    /** A prompt's category picker, by its opaque token (never a transaction key). */
    data class Label(val token: String, val notificationId: Int?) : IncomingLink {
        override fun toString(): String = "IncomingLink.Label(hidden)"
    }

    /** The insights screen (the weekly summary). */
    data object Insights : IncomingLink

    /** The AI digest page, on its summaries (a morning summary; the connected build only). */
    data object Summaries : IncomingLink

    /** The list of payments waiting for a label (the round-up). */
    data object Unlabelled : IncomingLink

    /** Today's payments (the daily update). */
    data object Today : IncomingLink

    /** A past day's payments: a daily update that reported yesterday (it ran after midnight). [epochDay] as [java.time.LocalDate.toEpochDay]. */
    data class Day(val epochDay: Long) : IncomingLink

    /** An account's balance, ready to type the right figure ("Not quite" on a balance check). [account] is a provider's name. */
    data class Balance(val account: String) : IncomingLink

    /** Ask Themis, on the daily coach's newest reading (the connected build only). */
    data object Coach : IncomingLink
}

/**
 * What the lock screen shows: the lock itself, whether to explain once that the phone has no
 * screen lock, and whether to offer the screen lock's own confirmation ([offerFallback]) because
 * the system's prompt keeps failing straight away.
 */
data class LockScreenState(val lock: LockState, val explainNoScreenLock: Boolean = false, val offerFallback: Boolean = false) {
    override fun toString(): String = "LockScreenState(hidden)"
}

/** How an unlock prompt ended without unlocking. */
enum class PromptEnd {
    /** Cancelled, timed out, too many attempts, or anything else: stay locked and offer Unlock. */
    CANCELLED,

    /** The prompt found no screen lock to check. Opens only if the phone agrees it has none. */
    NO_CREDENTIAL,
    ;

    companion object {
        /** BiometricPrompt's error codes, sorted. Only "there is nothing to check" is not a plain cancel. */
        fun of(errorCode: Int): PromptEnd = when (errorCode) {
            BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL,
            BiometricPrompt.ERROR_NO_BIOMETRICS,
            BiometricPrompt.ERROR_HW_NOT_PRESENT,
            -> NO_CREDENTIAL
            else -> CANCELLED
        }
    }
}

/**
 * The app lock for one activity's life (kept in a ViewModel, so a fold or rotation keeps it, and
 * a new process starts locked). Wraps [LockMachine] with the stored settings, the phone's answer
 * to "is there a screen lock?" ([deviceSecure], read fresh each time), the monotonic clock, and
 * the link waiting behind the lock.
 *
 * Every call that can open the app returns the link that was waiting, once, for the caller to
 * deliver; a link offered while open is returned at once. The waiting link is also handed to the
 * activity's saved state ([pendingLink], [restorePending]), so it survives the process being
 * killed in the background.
 *
 * Owner lockout: if the system's prompt ends with an error (other than "no screen lock to
 * check") within [IMMEDIATE_MS] of being shown, [FALLBACK_AFTER] times in a row, the prompt
 * itself cannot run (a sensor or prompt that is unavailable). The lock screen then also offers
 * the screen lock's own confirmation (KeyguardManager.createConfirmDeviceCredentialIntent),
 * so the owner is never locked out of their own data.
 */
class AppLockController(
    private val store: LockSettingsStore,
    private val deviceSecure: () -> Boolean,
    private val now: () -> Long,
) {
    private val machine = LockMachine()
    private var pending: IncomingLink? = null

    /** When the prompt was last shown, on the monotonic clock; null when it is not up. */
    private var promptShownAt: Long? = null

    /** Prompt ends in a row that came straight after the prompt was shown. */
    private var immediateFailures = 0

    private val screen = MutableStateFlow(LockScreenState(machine.state))
    val state: StateFlow<LockScreenState> = screen.asStateFlow()

    private val settingsState = MutableStateFlow(settingsUi(deviceSecure()))
    val settings: StateFlow<LockSettingsUi> = settingsState.asStateFlow()

    init {
        machine.coldStart(store.policy(), deviceSecure())
        publish()
    }

    val isOpen: Boolean get() = machine.state == LockState.Open

    /** A link arrived. Returned when the app is open; otherwise kept (the newest wins) until it opens. */
    fun offer(link: IncomingLink): IncomingLink? {
        if (isOpen) return link
        pending = link
        return null
    }

    /** The link waiting behind the lock, for the activity's saved state; null when none waits. */
    val pendingLink: IncomingLink? get() = pending

    /**
     * A link from the saved state of an activity whose process was killed. Kept behind the lock
     * like any other; a link offered since (newer) is not replaced.
     */
    fun restorePending(link: IncomingLink?): IncomingLink? {
        if (link == null || pending != null) return null
        return offer(link)
    }

    fun background(): IncomingLink? {
        machine.background(now())
        return publish()
    }

    fun foreground(): IncomingLink? {
        machine.foreground(now(), store.policy(), deviceSecure())
        return publish()
    }

    /** The prompt should be raised now by itself: locked, in front, and not raised already. */
    val shouldAutoPrompt: Boolean get() = (machine.state as? LockState.Locked)?.let { it.autoPrompt && !it.prompting } ?: false

    fun promptShown() {
        if (machine.state is LockState.Locked) promptShownAt = now()
        machine.promptShown()
        publish()
    }

    fun unlockSucceeded(): IncomingLink? {
        promptShownAt = null
        immediateFailures = 0
        machine.unlockSucceeded()
        return publish()
    }

    fun promptEnded(end: PromptEnd): IncomingLink? {
        val shownAt = promptShownAt
        promptShownAt = null
        when (end) {
            PromptEnd.CANCELLED -> {
                val at = now()
                val immediate = shownAt != null && at >= shownAt && at - shownAt < IMMEDIATE_MS
                immediateFailures = if (immediate) immediateFailures + 1 else 0
                machine.unlockCancelled()
            }
            PromptEnd.NO_CREDENTIAL -> machine.noDeviceCredential(store.policy(), deviceSecure())
        }
        return publish()
    }

    /** The screen lock's own confirmation is being shown instead of the prompt. */
    fun fallbackShown() {
        machine.promptShown()
        publish()
    }

    /**
     * The screen lock's own confirmation ended: [confirmed] when the owner entered it, which
     * unlocks; otherwise the app stays locked and offers Unlock again.
     */
    fun fallbackEnded(confirmed: Boolean): IncomingLink? {
        if (confirmed) return unlockSucceeded()
        machine.unlockCancelled()
        return publish()
    }

    fun setEnabled(enabled: Boolean): IncomingLink? {
        store.setEnabled(enabled)
        machine.policyChanged(store.policy(), deviceSecure())
        return publish()
    }

    fun setDelay(delay: LockDelay) {
        store.setDelay(delay)
        machine.policyChanged(store.policy(), deviceSecure())
        publish()
    }

    /** The owner read the "no screen lock" explanation; it is not shown again. */
    fun noScreenLockExplained() {
        store.markNoScreenLockExplained()
        publish()
    }

    /** Reads the phone's screen lock again (the owner may have set one in settings meanwhile). */
    fun refreshDevice() {
        settingsState.value = settingsUi(deviceSecure())
    }

    private fun settingsUi(secure: Boolean): LockSettingsUi {
        val policy = store.policy()
        return LockSettingsUi(enabled = policy.enabled, delay = policy.delay, phoneHasScreenLock = secure)
    }

    private fun publish(): IncomingLink? {
        val explain = machine.deviceUnprotected && !store.noScreenLockExplained()
        val fallback = machine.state is LockState.Locked && immediateFailures >= FALLBACK_AFTER
        screen.value = LockScreenState(machine.state, explain, fallback)
        settingsState.value = settingsUi(deviceSecure())
        if (machine.state != LockState.Open) return null
        return pending.also { pending = null }
    }

    companion object {
        /** A prompt that ends sooner than this after being shown never reached the owner. */
        const val IMMEDIATE_MS = 1_000L

        /** How many such ends in a row before the screen lock's own confirmation is offered. */
        const val FALLBACK_AFTER = 3
    }
}
