package codes.godwill.themis.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import codes.godwill.themis.lock.LockScreenState
import codes.godwill.themis.lock.LockState
import codes.godwill.themis.ui.screens.LockScreen
import codes.godwill.themis.ui.screens.NoScreenLockDialog
import codes.godwill.themis.ui.theme.ThemisTheme

/**
 * Shows [content] only while the lock is open. While locked the content is not composed at all
 * (so none of its sheets or dialogs, which are windows of their own, can show), and its saved
 * state (tab, selection, scroll positions) is kept by a state holder, so unlocking returns the
 * owner to where they were.
 */
@Composable
fun LockGate(
    lock: LockScreenState,
    onUnlock: () -> Unit,
    onNoScreenLockExplained: () -> Unit,
    onOpenSecuritySettings: () -> Unit,
    onUseScreenLock: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val holder = rememberSaveableStateHolder()
    when (val state = lock.lock) {
        is LockState.Locked -> ThemisTheme {
            LockScreen(cancelled = state.cancelled, onUnlock = onUnlock, offerScreenLock = lock.offerFallback, onUseScreenLock = onUseScreenLock)
        }
        LockState.Open -> {
            holder.SaveableStateProvider(CONTENT_KEY) { content() }
            if (lock.explainNoScreenLock) {
                ThemisTheme { NoScreenLockDialog(onDismiss = onNoScreenLockExplained, onOpenSecuritySettings = onOpenSecuritySettings) }
            }
        }
    }
}

private const val CONTENT_KEY = "app"
