package codes.godwill.themis.digest.ui

import androidx.compose.foundation.layout.PaddingValues
import codes.godwill.themis.ui.components.ThemisCard
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.digest.DigestController
import codes.godwill.themis.digest.DigestFailure
import codes.godwill.themis.digest.DigestUiState
import codes.godwill.themis.digest.key.AiKeyInfo
import codes.godwill.themis.digest.key.KeyEntryProblem
import codes.godwill.themis.ui.components.PageTopBar
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons

/** "AI keys": every key by its name and hint, one tap to switch, and test, rename, remove and add. */
@Composable
internal fun KeysPage(state: DigestUiState, controller: DigestController, onBack: () -> Unit) {
    var adding by rememberSaveable { mutableStateOf(false) }
    // A key saved ends the adding.
    LaunchedEffect(state.keyVersion) { adding = false }
    val empty = state.keys.keys.isEmpty()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageTopBar(stringResource(R.string.keys_title), onBack = onBack)
        Column(Modifier.widthIn(max = Spacing.maxContentWidth).padding(horizontal = Spacing.x2)) {
            Text(stringResource(R.string.keys_intro), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(Spacing.x3))
            if (empty && !adding && !state.keySaving) {
                ThemisCard(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GlyphDisc(DigestIcons.Key, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, size = 48.dp)
                        Spacer(Modifier.width(Spacing.x2))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.keys_none_title), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.keys_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Spacer(Modifier.height(Spacing.x2))
            }
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(Spacing.x1_5)) {
                state.keys.keys.forEach { key -> KeyCard(key, active = key.id == state.keys.activeId, state, controller) }
            }
            if (!empty) {
                Spacer(Modifier.height(Spacing.x1_5))
                Text(stringResource(R.string.keys_test_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(Spacing.x3))
            if (adding || empty || state.keySaving) {
                KeyEntry(
                    problem = state.keyProblem,
                    saving = state.keySaving,
                    onSave = { typed, name -> controller.saveKey(typed, name) },
                    onEdit = controller::clearKeyProblem,
                    onCancel = if (!empty) ({ adding = false; controller.clearKeyProblem() }) else null,
                )
            } else {
                OutlinedButton(onClick = { adding = true }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                    Icon(DigestIcons.Plus, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(Spacing.x1))
                    Text(stringResource(R.string.keys_add))
                }
            }
            Spacer(Modifier.height(Spacing.x4))
        }
    }
}

/**
 * One key as a card: the radio that makes it the one in use, its name and masked hint, "In use",
 * the result of a test, and Test, Rename and Remove. The key itself is never shown.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeyCard(key: AiKeyInfo, active: Boolean, state: DigestUiState, controller: DigestController) {
    var renaming by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    val test = state.keyTests[key.id]
    val c = MaterialTheme.colorScheme
    ThemisCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 72.dp)
                .selectable(selected = active, role = Role.RadioButton) { controller.setActiveKey(key.id) }
                .padding(start = Spacing.x1, end = Spacing.x2, top = Spacing.x1_5, bottom = Spacing.x1),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = active, onClick = null, modifier = Modifier.padding(horizontal = Spacing.x1))
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(if (active) c.primaryContainer else c.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) { Icon(DigestIcons.Key, contentDescription = null, tint = if (active) c.onPrimaryContainer else c.onSurfaceVariant, modifier = Modifier.size(22.dp)) }
            Spacer(Modifier.width(Spacing.x1_5))
            Column(Modifier.weight(1f)) {
                Text(key.name, style = MaterialTheme.typography.titleMedium)
                Text(key.hint, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace), color = c.onSurfaceVariant)
            }
            if (active) {
                Spacer(Modifier.width(Spacing.x1))
                Surface(shape = CircleShape, color = c.primary, contentColor = c.onPrimary) {
                    Text(stringResource(R.string.keys_active), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = Spacing.x1_5, vertical = Spacing.half))
                }
            }
        }
        if (test != null) {
            val ok = Themis.semantic.moneyIn
            val (line, color, icon) = when {
                test.running -> Triple(stringResource(R.string.keys_testing), c.onSurfaceVariant, DigestIcons.Pulse)
                test.ok -> Triple(stringResource(R.string.keys_test_ok), ok.fg, ThemisIcons.Check)
                else -> Triple(stringResource(R.string.keys_test_failed, stringResource(DigestFailure.Call(test.problem!!).message)), c.error, ThemisIcons.Warning)
            }
            TestLine(line, color, icon)
        }
        FlowRow(Modifier.fillMaxWidth().padding(start = Spacing.x1, end = Spacing.x1, bottom = Spacing.x1), horizontalArrangement = Arrangement.spacedBy(Spacing.half)) {
            KeyAction(DigestIcons.Pulse, stringResource(R.string.keys_test), enabled = test?.running != true) { controller.testKey(key.id) }
            KeyAction(DigestIcons.Pencil, stringResource(R.string.keys_rename)) { renaming = true }
            KeyAction(DigestIcons.Bin, stringResource(R.string.keys_remove)) { removing = true }
        }
    }
    if (renaming) {
        var name by remember { mutableStateOf(key.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            icon = { Icon(DigestIcons.Pencil, contentDescription = null) },
            title = { Text(stringResource(R.string.keys_rename_title)) },
            text = { OutlinedTextField(value = name, onValueChange = { name = it.take(NAME_FIELD_MAX) }, singleLine = true, label = { Text(stringResource(R.string.keys_name_label)) }) },
            confirmButton = { TextButton(onClick = { renaming = false; controller.renameKey(key.id, name) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.keys_save)) } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text(stringResource(R.string.digest_cancel)) } },
        )
    }
    if (removing) {
        AlertDialog(
            onDismissRequest = { removing = false },
            icon = { Icon(DigestIcons.Bin, contentDescription = null) },
            title = { Text(stringResource(R.string.keys_remove_title, key.name)) },
            text = { Text(stringResource(R.string.keys_remove_body)) },
            confirmButton = { TextButton(onClick = { removing = false; controller.removeKey(key.id) }) { Text(stringResource(R.string.keys_remove)) } },
            dismissButton = { TextButton(onClick = { removing = false }) { Text(stringResource(R.string.digest_cancel)) } },
        )
    }
}

@Composable
private fun TestLine(text: String, color: androidx.compose.ui.graphics.Color, icon: ImageVector) {
    Row(
        Modifier.padding(start = 100.dp, end = Spacing.x2, bottom = Spacing.x1).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.Top,
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.padding(top = 2.dp).size(16.dp))
        Spacer(Modifier.width(Spacing.x1))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = color)
    }
}

@Composable
private fun KeyAction(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(Spacing.x1))
        Text(label)
    }
}

/**
 * The key field. Always drawn as dots, on a password keyboard with no suggestions or learning,
 * held only in memory (never in saved state), and emptied as soon as it is saved.
 */
@Composable
private fun KeyEntry(problem: KeyEntryProblem?, saving: Boolean, onSave: (CharArray, String?) -> Unit, onEdit: () -> Unit, onCancel: (() -> Unit)?) {
    var typed by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    ThemisCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlyphDisc(DigestIcons.Plus, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer, size = 36.dp)
            Spacer(Modifier.width(Spacing.x1_5))
            Text(stringResource(R.string.keys_add_title), style = MaterialTheme.typography.titleLarge)
        }
        Spacer(Modifier.height(Spacing.x2))
        listOf(R.string.keys_add_step_1, R.string.keys_add_step_2, R.string.keys_add_step_3).forEachIndexed { i, step ->
            Row(Modifier.padding(bottom = Spacing.x1), verticalAlignment = Alignment.Top) {
                Box(
                    Modifier.size(24.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer).clearAndSetSemantics {},
                    contentAlignment = Alignment.Center,
                ) { Text((i + 1).toString(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSecondaryContainer) }
                Spacer(Modifier.width(Spacing.x1_5))
                Text(stringResource(step), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(top = 2.dp))
            }
        }
        Spacer(Modifier.height(Spacing.x1))
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(NAME_FIELD_MAX) },
            label = { Text(stringResource(R.string.keys_name_label)) },
            singleLine = true,
            enabled = !saving,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(Spacing.x1))
        OutlinedTextField(
            value = typed,
            onValueChange = { typed = it.take(KEY_FIELD_MAX); if (problem != null) onEdit() },
            label = { Text(stringResource(R.string.digest_key_label)) },
            leadingIcon = { Icon(DigestIcons.Key, contentDescription = null) },
            singleLine = true,
            enabled = !saving,
            isError = problem != null,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = apiKeyKeyboardOptions(),
            supportingText = {
                Text(
                    problem?.let { stringResource(it.message) } ?: stringResource(R.string.digest_key_clipboard),
                    modifier = if (problem != null) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
                )
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            Modifier.fillMaxWidth().padding(top = Spacing.x1),
            horizontalArrangement = Arrangement.spacedBy(Spacing.x1, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onCancel != null && !saving) {
                TextButton(onClick = { typed = ""; name = ""; onCancel() }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                    Text(stringResource(R.string.digest_cancel))
                }
            }
            Button(
                onClick = { onSave(typed.toCharArray(), name.takeIf { it.isNotBlank() }); typed = ""; name = "" },
                enabled = typed.isNotBlank() && !saving,
                modifier = Modifier.heightIn(min = Spacing.touchTarget).semantics { if (saving) liveRegion = LiveRegionMode.Polite },
            ) { Text(stringResource(if (saving) R.string.digest_key_saving else R.string.digest_key_save)) }
        }
    }
}

/** A password keyboard: no suggestions, no learned words, no autocorrect, no capitals. */
internal fun apiKeyKeyboardOptions(): KeyboardOptions = KeyboardOptions(
    capitalization = KeyboardCapitalization.None,
    autoCorrectEnabled = false,
    keyboardType = KeyboardType.Password,
    imeAction = ImeAction.Done,
)

private val KeyEntryProblem.message: Int get() = when (this) {
    KeyEntryProblem.EMPTY -> R.string.digest_key_problem_empty
    KeyEntryProblem.NOT_A_KEY -> R.string.digest_key_problem_shape
    KeyEntryProblem.NOT_SAVED -> R.string.digest_key_problem_saved
    KeyEntryProblem.TOO_MANY -> R.string.keys_problem_too_many
}

private const val KEY_FIELD_MAX = 600
internal const val NAME_FIELD_MAX = 40
