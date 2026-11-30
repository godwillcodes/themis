package codes.godwill.themis.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.ThemisIcons

/**
 * What shows while the app is locked: an opaque, branded surface with nothing of the owner's
 * data, and one action. The system's prompt usually comes up over it by itself; Unlock raises it
 * again after a cancel. The content is not composed at all behind it, so no sheet or dialog of
 * the app can show through. When the prompt keeps failing straight away ([offerScreenLock]),
 * a second action unlocks with the screen lock's own confirmation instead.
 */
@Composable
fun LockScreen(
    cancelled: Boolean,
    onUnlock: () -> Unit,
    modifier: Modifier = Modifier,
    offerScreenLock: Boolean = false,
    onUseScreenLock: () -> Unit = {},
) {
    Surface(color = MaterialTheme.colorScheme.surface, modifier = modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.Center) {
            Column(
                Modifier.widthIn(max = 420.dp).verticalScroll(rememberScrollState()).padding(Spacing.x3),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.x2),
            ) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
                    Icon(ThemisIcons.Scales, contentDescription = null, modifier = Modifier.padding(Spacing.x3).size(48.dp))
                }
                Text(
                    stringResource(R.string.lock_title),
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    stringResource(
                        when {
                            offerScreenLock -> R.string.lock_body_fallback
                            cancelled -> R.string.lock_body_cancelled
                            else -> R.string.lock_body
                        },
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                Spacer(Modifier.height(Spacing.x1))
                Button(onClick = onUnlock, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                    Icon(ThemisIcons.Lock, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(Spacing.x1))
                    Text(stringResource(R.string.lock_unlock))
                }
                if (offerScreenLock) {
                    OutlinedButton(onClick = onUseScreenLock, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                        Text(stringResource(R.string.lock_use_screen_lock))
                    }
                }
            }
        }
    }
}

/**
 * Shown once when the lock is on but the phone has no screen lock: the app stays open, says why,
 * and offers Android's security settings. The settings page keeps saying so after this.
 */
@Composable
fun NoScreenLockDialog(onDismiss: () -> Unit, onOpenSecuritySettings: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(ThemisIcons.Lock, contentDescription = null) },
        title = { Text(stringResource(R.string.lock_no_screen_lock_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.lock_no_screen_lock_body), style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.lock_no_screen_lock_ok)) } },
        dismissButton = {
            TextButton(onClick = { onDismiss(); onOpenSecuritySettings() }) { Text(stringResource(R.string.settings_lock_open_security)) }
        },
    )
}
