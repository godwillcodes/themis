package codes.godwill.themis.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.components.ThemisMark
import codes.godwill.themis.ui.screens.parts.heroGlow
import codes.godwill.themis.ui.screens.parts.heroGlowStrength
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons

/**
 * What shows while the app is locked: an opaque, branded stage with nothing of the owner's data,
 * and one action. The stage is the skin's hero surface (paper for Ink, black glass with an ember
 * for Noir, the brand red for Bold), so the lock feels like Themis, not a system dialog. The
 * system's prompt usually comes up over it by itself; Unlock raises it again after a cancel. The
 * content is not composed at all behind it, so no sheet or dialog of the app can show through.
 * When the prompt keeps failing straight away ([offerScreenLock]), a second action unlocks with
 * the screen lock's own confirmation instead.
 */
@Composable
fun LockScreen(
    cancelled: Boolean,
    onUnlock: () -> Unit,
    modifier: Modifier = Modifier,
    offerScreenLock: Boolean = false,
    onUseScreenLock: () -> Unit = {},
) {
    val hero = Themis.tokens.hero
    Surface(color = hero.container, contentColor = hero.content, modifier = modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(hero.container, hero.containerEnd)))
                .heroGlow(hero.glow, heroGlowStrength())
                .windowInsetsPadding(WindowInsets.safeDrawing),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.widthIn(max = 420.dp).verticalScroll(rememberScrollState()).padding(Spacing.x3),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // The brand mark in a halo, its beam settling as the lock appears (still with reduced motion).
                Box(
                    Modifier
                        .size(128.dp)
                        .background(hero.content.copy(alpha = 0.06f), CircleShape)
                        .border(1.dp, hero.content.copy(alpha = 0.12f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    ThemisMark(size = 76.dp, color = hero.accent, animateIn = true)
                }
                Spacer(Modifier.height(Spacing.x4))
                Text(
                    stringResource(R.string.lock_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = hero.content,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(Spacing.x1_5))
                Text(
                    stringResource(
                        when {
                            offerScreenLock -> R.string.lock_body_fallback
                            cancelled -> R.string.lock_body_cancelled
                            else -> R.string.lock_body
                        },
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                    color = hero.contentMuted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                Spacer(Modifier.height(Spacing.x5))
                Button(
                    onClick = onUnlock,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = hero.content, contentColor = hero.container),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                ) {
                    Icon(ThemisIcons.Lock, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(Spacing.x1))
                    Text(stringResource(R.string.lock_unlock), style = MaterialTheme.typography.titleMedium)
                }
                if (offerScreenLock) {
                    Spacer(Modifier.height(Spacing.x1))
                    OutlinedButton(
                        onClick = onUseScreenLock,
                        shape = CircleShape,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = hero.content),
                        border = BorderStroke(1.dp, hero.content.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    ) {
                        Text(stringResource(R.string.lock_use_screen_lock), style = MaterialTheme.typography.titleMedium)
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
