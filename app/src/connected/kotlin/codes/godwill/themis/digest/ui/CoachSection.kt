package codes.godwill.themis.digest.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.chat.ChatController
import codes.godwill.themis.chat.SharedChatPreferences
import codes.godwill.themis.coach.CoachPreferences
import codes.godwill.themis.coach.CoachWork
import codes.godwill.themis.coach.SharedCoachPreferences
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.digest.CostEstimate
import codes.godwill.themis.digest.DigestModel
import codes.godwill.themis.ui.components.ThemisCard
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.screens.parts.RowDivider
import codes.godwill.themis.ui.theme.Spacing

/**
 * "Daily coach" in AI settings: the evening review and the morning brief, each a switch with its
 * time, and the monthly budget the daily target is worked out from. Changes reschedule at once.
 */
@Composable
internal fun CoachSection(scope: DigestScope, model: DigestModel, keySaved: Boolean) {
    val context = LocalContext.current
    val prefs = remember { SharedCoachPreferences(context) }
    val consented = remember { SharedChatPreferences(context).consentedFull }
    CoachSectionContent(
        prefs = prefs,
        scope = scope,
        model = model,
        ready = keySaved && consented,
        consented = consented,
        onChanged = { CoachWork.schedule(context, prefs, replace = true) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CoachSectionContent(prefs: CoachPreferences, scope: DigestScope, model: DigestModel, ready: Boolean, consented: Boolean, onChanged: () -> Unit) {
    var evening by remember { mutableStateOf(prefs.evening) }
    var morning by remember { mutableStateOf(prefs.morning) }
    var eveningAt by remember { mutableIntStateOf(prefs.eveningAt) }
    var morningAt by remember { mutableIntStateOf(prefs.morningAt) }
    var budget by remember { mutableStateOf(prefs.budgetMinor) }
    var picking by remember { mutableStateOf<Boolean?>(null) } // true: evening, false: morning
    var editingBudget by remember { mutableStateOf(false) }
    val full = scope == DigestScope.FULL_DETAIL

    Column {
        DigestSectionTitle(stringResource(R.string.ai_coach_title))
        Spacer(Modifier.height(Spacing.x1))
        Text(stringResource(R.string.ai_coach_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(Spacing.x1_5))
        if (!full || !consented) {
            Text(
                stringResource(if (!full) R.string.ai_coach_needs_full else R.string.ai_coach_needs_consent),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(Spacing.x1_5))
        }
        ThemisCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
            val eveningName = stringResource(R.string.ai_coach_evening_title)
            val morningName = stringResource(R.string.ai_coach_morning_title)
            CoachRow(eveningName, stringResource(R.string.ai_coach_evening_body, clock(eveningAt)), evening, onTime = { picking = true }) {
                evening = it
                prefs.evening = it
                onChanged()
            }
            RowDivider(inset = Spacing.x2)
            CoachRow(morningName, stringResource(R.string.ai_coach_morning_body, clock(morningAt)), morning, onTime = { picking = false }) {
                morning = it
                prefs.morning = it
                onChanged()
            }
            RowDivider(inset = Spacing.x2)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(start = Spacing.x2, end = Spacing.x1, top = Spacing.x1_5, bottom = Spacing.x1_5),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.ai_coach_budget_title), style = MaterialTheme.typography.titleMedium)
                    Text(
                        budget?.let { stringResource(R.string.ai_coach_budget_set, MoneyFormat.format(UiMoney(it, "KES"))) } ?: stringResource(R.string.ai_coach_budget_none),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { editingBudget = true }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) { Text(stringResource(R.string.ai_coach_budget_edit)) }
            }
        }
        Spacer(Modifier.height(Spacing.x1_5))
        val cost = CostEstimate.formatUsd(ChatController.typicalAnswerMicroUsd(model, DigestScope.FULL_DETAIL)) ?: "$0.0001"
        Text(stringResource(R.string.ai_coach_cost, cost, model.displayName), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    picking?.let { isEvening ->
        val start = if (isEvening) eveningAt else morningAt
        val state = rememberTimePickerState(start / 60, start % 60, is24Hour = android.text.format.DateFormat.is24HourFormat(LocalContext.current))
        AlertDialog(
            onDismissRequest = { picking = null },
            title = { Text(stringResource(if (isEvening) R.string.ai_coach_evening_title else R.string.ai_coach_morning_title)) },
            text = { TimePicker(state) },
            confirmButton = {
                TextButton(onClick = {
                    val m = state.hour * 60 + state.minute
                    if (isEvening) { eveningAt = m; prefs.eveningAt = m } else { morningAt = m; prefs.morningAt = m }
                    picking = null
                    onChanged()
                }) { Text(stringResource(R.string.ai_coach_budget_save)) }
            },
            dismissButton = { TextButton(onClick = { picking = null }) { Text(stringResource(R.string.ai_coach_budget_cancel)) } },
        )
    }

    if (editingBudget) {
        var typed by remember { mutableStateOf(budget?.let { (it / 100).toString() }.orEmpty()) }
        val parsed = typed.filter { it.isDigit() }.takeIf { it.isNotEmpty() && it.length <= 9 }?.toLong()?.takeIf { it > 0 }?.times(100)
        AlertDialog(
            onDismissRequest = { editingBudget = false },
            title = { Text(stringResource(R.string.ai_coach_budget_title)) },
            text = {
                OutlinedTextField(
                    value = typed,
                    onValueChange = { v -> typed = v.filter { it.isDigit() || it == ',' }.take(12) },
                    label = { Text(stringResource(R.string.ai_coach_budget_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            },
            confirmButton = {
                TextButton(enabled = parsed != null, onClick = {
                    budget = parsed
                    prefs.budgetMinor = parsed
                    editingBudget = false
                }) { Text(stringResource(R.string.ai_coach_budget_save)) }
            },
            dismissButton = {
                Row {
                    if (budget != null) {
                        TextButton(onClick = { budget = null; prefs.budgetMinor = null; editingBudget = false }) { Text(stringResource(R.string.ai_coach_budget_clear)) }
                    }
                    TextButton(onClick = { editingBudget = false }) { Text(stringResource(R.string.ai_coach_budget_cancel)) }
                }
            },
        )
    }
}

@Composable
private fun CoachRow(title: String, body: String, on: Boolean, onTime: () -> Unit, onChange: (Boolean) -> Unit) {
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 72.dp)
                .toggleable(value = on, role = Role.Switch, onValueChange = onChange)
                .padding(horizontal = Spacing.x2, vertical = Spacing.x1_5),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(Spacing.x2))
            Switch(checked = on, onCheckedChange = null)
        }
        if (on) {
            val spoken = stringResource(R.string.ai_coach_change_time_spoken, title.lowercase())
            TextButton(
                onClick = onTime,
                modifier = Modifier.padding(start = Spacing.x1).heightIn(min = Spacing.touchTarget).semantics { contentDescription = spoken },
            ) { Text(stringResource(R.string.ai_coach_change_time)) }
        }
    }
}

/** "21:00", Nairobi time as set. */
private fun clock(minutes: Int): String = "%02d:%02d".format(minutes / 60, minutes % 60)
