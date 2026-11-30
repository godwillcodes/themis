package codes.godwill.themis.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.model.OnboardingUi
import codes.godwill.themis.ui.model.PermissionState
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons
import codes.godwill.themis.ui.theme.ThemisShape

/**
 * Asks for SMS access after saying plainly what is read (only these senders, inbound only),
 * what is kept, and that the app has no internet access. One primary action.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingScreen(
    state: OnboardingUi,
    onAllow: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    Box(modifier.fillMaxSize().padding(contentPadding), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = Spacing.maxContentWidth)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.x3, vertical = Spacing.x4),
        ) {
            Box(
                Modifier.size(56.dp).background(MaterialTheme.colorScheme.tertiaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(ThemisIcons.Scales, contentDescription = null, tint = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(32.dp))
            }
            Spacer(Modifier.height(Spacing.x3))
            Text(
                stringResource(R.string.onboarding_title),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(Spacing.x1_5))
            Text(stringResource(R.string.onboarding_body), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Spacer(Modifier.height(Spacing.x4))
            Fact(ThemisIcons.Message, stringResource(R.string.onboarding_reads_title), stringResource(R.string.onboarding_reads_body)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.x1), verticalArrangement = Arrangement.spacedBy(Spacing.x1)) {
                    state.senders.forEach { sender ->
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            shape = ThemisShape.badge,
                        ) {
                            Text(sender, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = Spacing.x1_5, vertical = Spacing.x1))
                        }
                    }
                }
            }
            Fact(ThemisIcons.NoInternet, stringResource(R.string.onboarding_offline_title), stringResource(R.string.onboarding_offline_body))
            Fact(ThemisIcons.Lock, stringResource(R.string.onboarding_storage_title), stringResource(R.string.onboarding_storage_body))

            Spacer(Modifier.height(Spacing.x3))
            if (state.permission == PermissionState.DENIED || state.permission == PermissionState.DENIED_PERMANENTLY) {
                Text(
                    stringResource(R.string.onboarding_denied),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Themis.semantic.warning.fg,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                Spacer(Modifier.height(Spacing.x2))
            }
            if (state.permission == PermissionState.DENIED_PERMANENTLY) {
                Text(
                    stringResource(R.string.onboarding_denied_permanently),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(Spacing.x2))
            }
            OnboardingButtons.of(state.permission).forEachIndexed { i, button ->
                val onClick = if (button == OnboardingButtons.Button.ALLOW) onAllow else onOpenSettings
                val label = stringResource(if (button == OnboardingButtons.Button.ALLOW) R.string.onboarding_allow else R.string.onboarding_open_settings)
                if (i == 0) {
                    Button(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(label) }
                } else {
                    Spacer(Modifier.height(Spacing.x1))
                    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.touchTarget)) { Text(label) }
                }
            }
            Spacer(Modifier.height(Spacing.x1_5))
            Text(
                stringResource(R.string.onboarding_permission_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Fact(icon: ImageVector, title: String, body: String, extra: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = Spacing.x1_5)) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(Spacing.x2))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(Spacing.half))
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (extra != null) {
                Spacer(Modifier.height(Spacing.x1_5))
                extra()
            }
        }
    }
}

/** Which buttons the permission step shows, the primary one first. */
internal object OnboardingButtons {
    enum class Button { ALLOW, OPEN_SETTINGS }

    fun of(permission: PermissionState): List<Button> = when (permission) {
        PermissionState.NOT_ASKED, PermissionState.GRANTED -> listOf(Button.ALLOW)
        PermissionState.DENIED -> listOf(Button.ALLOW, Button.OPEN_SETTINGS)
        // Android may not show its prompt again (after a second refusal, or a dismissed prompt) and
        // does not say which. Settings always works, so it leads; Allow stays for when the prompt
        // does still appear.
        PermissionState.DENIED_PERMANENTLY -> listOf(Button.OPEN_SETTINGS, Button.ALLOW)
    }
}
