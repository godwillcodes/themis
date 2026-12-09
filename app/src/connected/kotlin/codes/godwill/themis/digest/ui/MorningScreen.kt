package codes.godwill.themis.digest.ui

import codes.godwill.themis.ui.screens.parts.RowDivider
import androidx.compose.foundation.layout.PaddingValues
import codes.godwill.themis.ui.components.ThemisCard
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.digest.CostEstimate
import codes.godwill.themis.digest.DigestController
import codes.godwill.themis.digest.DigestUiState
import codes.godwill.themis.digest.MorningChoice
import codes.godwill.themis.digest.MorningNotifier
import codes.godwill.themis.digest.MorningSample
import codes.godwill.themis.ui.components.PageTopBar
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis

/**
 * "Morning summaries": three switches. Turning one on opens the consent dialog first: what goes,
 * which key, the cost a month, and a sample request built on the phone. Nothing is sent from here.
 */
@Composable
internal fun MorningPage(state: DigestUiState, controller: DigestController, onBack: () -> Unit, onKeys: () -> Unit) {
    val context = LocalContext.current
    val notificationsOn = remember(state.morning) { MorningNotifier.permitted(context) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageTopBar(stringResource(R.string.morning_title), onBack = onBack)
        Column(Modifier.widthIn(max = Spacing.maxContentWidth).padding(horizontal = Spacing.x2)) {
            Masthead {
                val hero = Themis.tokens.hero
                Kicker(stringResource(R.string.morning_kicker), color = hero.accent, icon = DigestIcons.Sunrise)
                Spacer(Modifier.height(Spacing.x1_5))
                Text(stringResource(R.string.morning_hero_title), style = MaterialTheme.typography.headlineMedium, color = hero.content)
                Spacer(Modifier.height(Spacing.x1))
                Text(stringResource(R.string.morning_intro), style = MaterialTheme.typography.bodyLarge, color = hero.contentMuted)
            }
            Spacer(Modifier.height(Spacing.x3))
            if (!state.keySaved) {
                Notice(
                    title = stringResource(R.string.morning_needs_key_title),
                    body = stringResource(R.string.morning_needs_key),
                    tone = NoticeTone.NOTE,
                    action = stringResource(R.string.keys_add),
                    onAction = onKeys,
                    icon = DigestIcons.Key,
                )
                Spacer(Modifier.height(Spacing.x2))
            } else if (state.morning.any && !notificationsOn) {
                Notice(
                    title = stringResource(R.string.morning_notifications_title),
                    body = stringResource(R.string.morning_notifications_off),
                    tone = NoticeTone.WARNING,
                    action = stringResource(R.string.morning_notifications_allow),
                    onAction = {
                        context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    },
                )
                Spacer(Modifier.height(Spacing.x2))
            }
            val c = state.morning
            ThemisCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
                MorningSwitch(R.string.morning_daily_title, R.string.morning_daily_body, c.daily, enabled = state.keySaved) { on -> change(controller, c, c.copy(daily = on)) }
                RowDivider(inset = Spacing.x2)
                MorningSwitch(R.string.morning_weekly_title, R.string.morning_weekly_body, c.weekly, enabled = state.keySaved) { on -> change(controller, c, c.copy(weekly = on)) }
                RowDivider(inset = Spacing.x2)
                MorningSwitch(R.string.morning_monthly_title, R.string.morning_monthly_body, c.monthly, enabled = state.keySaved) { on -> change(controller, c, c.copy(monthly = on)) }
            }
            Spacer(Modifier.height(Spacing.x1_5))
            Text(stringResource(R.string.morning_consent_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(Spacing.x3))
            DigestSectionTitle(stringResource(R.string.scope_section))
            Spacer(Modifier.height(Spacing.x1))
            ScopeChoice(state.scope, controller::setScope)
            Spacer(Modifier.height(Spacing.x3))
            CoachSection(state.scope, state.model, state.keySaved)
            Spacer(Modifier.height(Spacing.x4))
        }
    }
    state.morningSample?.let { sample -> MorningConsent(sample, state, onConfirm = { controller.setMorning(sample.choice) }, onDismiss = controller::dismissMorningSample) }
}

/** A switch turned off takes effect at once; one turned on asks first. */
private fun change(controller: DigestController, from: MorningChoice, to: MorningChoice) {
    val turnedOn = (to.daily && !from.daily) || (to.weekly && !from.weekly) || (to.monthly && !from.monthly)
    if (turnedOn) controller.previewMorning(to) else controller.setMorning(to)
}

@Composable
private fun MorningSwitch(title: Int, body: Int, on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .toggleable(value = on, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = Spacing.x2, vertical = Spacing.x1_5),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(Spacing.x2))
        Switch(checked = on, onCheckedChange = null, enabled = enabled)
    }
}

/** Before any morning summary goes on its own: what goes, with which key, what it costs a month, and a sample. */
@Composable
private fun MorningConsent(sample: MorningSample, state: DigestUiState, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(DigestIcons.Sunrise, contentDescription = null) },
        title = { Text(stringResource(R.string.morning_consent_title)) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.x1_5)) {
                ConsentFact(
                    stringResource(R.string.morning_consent_what_title),
                    stringResource(if (state.scope == DigestScope.FULL_DETAIL) R.string.morning_scope_full else R.string.morning_scope_totals),
                )
                state.activeKey?.let { ConsentFact(stringResource(R.string.morning_consent_key_title), stringResource(R.string.morning_consent_key, it.name, it.hint)) }
                ConsentFact(
                    stringResource(R.string.morning_consent_cost_title),
                    stringResource(
                        R.string.morning_consent_cost,
                        CostEstimate.formatUsd(sample.typicalMonthMicroUsd) ?: "$0.0000",
                        CostEstimate.formatUsd(sample.maxMonthMicroUsd) ?: "$0.0000",
                    ),
                )
                Text(stringResource(R.string.digest_preview_never), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                sample.sample?.let { p ->
                    Text(stringResource(R.string.morning_consent_sample), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    p.sections.forEach { section -> CollapsibleSection(section, startOpen = false) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.morning_consent_on)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.morning_consent_not_now)) } },
    )
}

@Composable
private fun ConsentFact(label: String, value: String) {
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
