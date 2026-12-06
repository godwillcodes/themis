package codes.godwill.themis.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.components.ThemisMark
import codes.godwill.themis.ui.model.OnboardingUi
import codes.godwill.themis.ui.model.PermissionState
import codes.godwill.themis.ui.screens.parts.FlowCard
import codes.godwill.themis.ui.screens.parts.IconTile
import codes.godwill.themis.ui.screens.parts.heroGlow
import codes.godwill.themis.ui.screens.parts.heroGlowStrength
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons

/**
 * The first screen: what Themis is in one line, three promises (only these senders, nothing
 * leaves the phone, the numbers stay and the texts don't), then the one action, SMS access.
 * On the outer screen one column with the action last; on a wide screen the promise and the
 * action sit on the left and the three facts on the right.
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
    BoxWithConstraints(
        modifier.fillMaxSize().heroGlow(MaterialTheme.colorScheme.primary, heroGlowStrength()).padding(contentPadding),
        contentAlignment = Alignment.TopCenter,
    ) {
        if (maxWidth >= Spacing.twoPaneMinWidth) {
            Row(
                Modifier.widthIn(max = 1040.dp).fillMaxSize().padding(horizontal = Spacing.x5, vertical = Spacing.x4),
                horizontalArrangement = Arrangement.spacedBy(Spacing.x5),
            ) {
                Column(Modifier.weight(1f).fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
                    Promise()
                    Spacer(Modifier.height(Spacing.x4))
                    Actions(state, onAllow, onOpenSettings)
                }
                Column(
                    Modifier.weight(1f).fillMaxSize().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Spacing.x1_5, Alignment.CenterVertically),
                ) { Facts(state) }
            }
        } else {
            // The promise and facts scroll; the action stays in reach at the bottom, so the one
            // thing to do is never below the fold. At the largest font the action scrolls with
            // the rest instead, so it never takes over half the screen.
            val sticky = LocalDensity.current.fontScale < 1.5f
            Column(Modifier.widthIn(max = Spacing.maxContentWidth).fillMaxSize()) {
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = Spacing.x3)
                        .padding(top = Spacing.x4, bottom = Spacing.x2),
                    verticalArrangement = Arrangement.spacedBy(Spacing.x1_5),
                ) {
                    Promise()
                    Spacer(Modifier.height(Spacing.x1_5))
                    Facts(state)
                    if (!sticky) {
                        Spacer(Modifier.height(Spacing.x1_5))
                        Actions(state, onAllow, onOpenSettings)
                    }
                }
                if (sticky) {
                    Surface(color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f), modifier = Modifier.fillMaxWidth()) {
                        Box(Modifier.padding(horizontal = Spacing.x3).padding(top = Spacing.x1_5, bottom = Spacing.x2)) {
                            Actions(state, onAllow, onOpenSettings)
                        }
                    }
                }
            }
        }
    }
}

/** The mark settling, the eyebrow, the headline and the one-line explanation. */
@Composable
private fun Promise() {
    Column {
        ThemisMark(size = 64.dp, animateIn = true)
        Spacer(Modifier.height(Spacing.x3))
        Text(
            stringResource(R.string.onboarding_eyebrow),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.height(Spacing.x1))
        Text(
            stringResource(R.string.onboarding_title),
            style = MaterialTheme.typography.displaySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(Spacing.x1_5))
        Text(stringResource(R.string.onboarding_body), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Facts(state: OnboardingUi) {
    val sendersSpoken = stringResource(R.string.onboarding_senders_spoken, state.senders.joinToString(", "))
    Fact(ThemisIcons.Message, stringResource(R.string.onboarding_reads_title), stringResource(R.string.onboarding_reads_body), MaterialTheme.colorScheme.primary) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.x1),
            verticalArrangement = Arrangement.spacedBy(Spacing.x1),
            modifier = Modifier.semantics(mergeDescendants = true) {}.clearAndSetSemantics { contentDescription = sendersSpoken },
        ) {
            state.senders.forEach { sender ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shape = CircleShape,
                ) {
                    Text(sender, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = Spacing.x1_5, vertical = Spacing.x1))
                }
            }
        }
    }
    Fact(ThemisIcons.NoInternet, stringResource(R.string.onboarding_offline_title), stringResource(R.string.onboarding_offline_body), Themis.semantic.moneyIn.fg)
    Fact(ThemisIcons.Lock, stringResource(R.string.onboarding_storage_title), stringResource(R.string.onboarding_storage_body), Themis.semantic.transfer.fg)
}

@Composable
private fun Actions(state: OnboardingUi, onAllow: () -> Unit, onOpenSettings: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.x1)) {
        if (state.permission == PermissionState.DENIED || state.permission == PermissionState.DENIED_PERMANENTLY) {
            val warning = Themis.semantic.warning
            Surface(
                color = warning.container,
                contentColor = warning.onContainer,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            ) {
                Row(Modifier.padding(Spacing.x2)) {
                    Icon(ThemisIcons.Warning, contentDescription = null, modifier = Modifier.padding(top = 2.dp))
                    Spacer(Modifier.width(Spacing.x1_5))
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.x1)) {
                        Text(stringResource(R.string.onboarding_denied), style = MaterialTheme.typography.bodyMedium)
                        if (state.permission == PermissionState.DENIED_PERMANENTLY) {
                            Text(stringResource(R.string.onboarding_denied_permanently), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            Spacer(Modifier.height(Spacing.x1))
        }
        OnboardingButtons.of(state.permission).forEachIndexed { i, button ->
            val onClick = if (button == OnboardingButtons.Button.ALLOW) onAllow else onOpenSettings
            val label = stringResource(if (button == OnboardingButtons.Button.ALLOW) R.string.onboarding_allow else R.string.onboarding_open_settings)
            if (i == 0) {
                Button(onClick = onClick, shape = CircleShape, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    Text(label, style = MaterialTheme.typography.titleMedium)
                }
            } else {
                OutlinedButton(onClick = onClick, shape = CircleShape, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    Text(label, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
        Text(
            stringResource(R.string.onboarding_permission_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(top = Spacing.half),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
private fun Fact(icon: ImageVector, title: String, body: String, tint: androidx.compose.ui.graphics.Color, extra: (@Composable () -> Unit)? = null) {
    FlowCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(Spacing.x2)) {
            IconTile(icon, tint)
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
