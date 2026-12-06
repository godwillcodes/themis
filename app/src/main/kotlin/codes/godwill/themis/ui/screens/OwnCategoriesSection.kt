package codes.godwill.themis.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import androidx.compose.material3.ButtonDefaults
import codes.godwill.themis.ui.screens.parts.IconTile
import codes.godwill.themis.ui.screens.parts.RowDivider
import codes.godwill.themis.ui.theme.CategoryStyle
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons
import codes.godwill.themis.core.categories.OwnCategories
import codes.godwill.themis.ui.components.SectionHeader
import codes.godwill.themis.ui.model.CategoryUi
import codes.godwill.themis.ui.model.OwnCategoriesUi
import codes.godwill.themis.ui.theme.Spacing

/**
 * Settings: the owner's own categories (the rows of the section's card), each with Rename and Delete. Renaming keeps every label
 * (the ID stays). Deleting asks where its labels go: another offered category, or none.
 * Dialog state is the category's ID only; the names typed are kept with plain remember.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OwnCategoriesSection(state: OwnCategoriesUi, onRename: (id: String, name: String) -> Unit, onDelete: (id: String, moveTo: String?) -> Unit) {
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    if (state.categories.isEmpty()) {
        Row(Modifier.padding(Spacing.x2), verticalAlignment = Alignment.CenterVertically) {
            IconTile(ThemisIcons.Label, Themis.semantic.fee.fg)
            Spacer(Modifier.width(Spacing.x2))
            Text(
                stringResource(R.string.settings_categories_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    state.categories.forEachIndexed { i, c ->
        if (i > 0) RowDivider()
        Row(Modifier.fillMaxWidth().padding(start = Spacing.x2, end = Spacing.x1, top = Spacing.x1_5, bottom = Spacing.half)) {
            IconTile(CategoryStyle.of(null).glyph, Themis.semantic.fee.fg)
            Spacer(Modifier.width(Spacing.x2))
            Column(Modifier.weight(1f)) {
                Text(c.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    c.parent?.let { stringResource(R.string.settings_category_under, it) } ?: stringResource(R.string.settings_category_alone),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow {
                    val renameLabel = stringResource(R.string.settings_category_rename_description, c.name)
                    val deleteLabel = stringResource(R.string.settings_category_delete_description, c.name)
                    TextButton(
                        onClick = { renaming = c.id },
                        modifier = Modifier.heightIn(min = Spacing.touchTarget).semantics { contentDescription = renameLabel },
                    ) { Text(stringResource(R.string.settings_category_rename)) }
                    TextButton(
                        onClick = { deleting = c.id },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.heightIn(min = Spacing.touchTarget).semantics { contentDescription = deleteLabel },
                    ) { Text(stringResource(R.string.settings_category_delete)) }
                }
            }
        }
    }
    state.categories.firstOrNull { it.id == renaming }?.let { c ->
        RenameDialog(c, state.takenNames - c.name, onSave = { name -> renaming = null; onRename(c.id, name) }, onDismiss = { renaming = null })
    }
    state.categories.firstOrNull { it.id == deleting }?.let { c ->
        val targets = state.moveTargets.flatMap { g -> g.children }.filter { it.id != c.id }
        DeleteDialog(c, targets, onDelete = { moveTo -> deleting = null; onDelete(c.id, moveTo) }, onDismiss = { deleting = null })
    }
}

@Composable
private fun RenameDialog(category: CategoryUi, taken: Set<String>, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember(category.id) { mutableStateOf(category.name) }
    val problem = OwnCategories.problem(name, taken)
    fun save() {
        if (problem == null) onSave(OwnCategories.clean(name))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_category_rename_title, category.name)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.settings_category_rename_body))
                Spacer(Modifier.height(Spacing.x1))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(OwnCategories.NAME_MAX + 10) },
                    label = { Text(stringResource(R.string.picker_add_own_name)) },
                    isError = problem != null,
                    supportingText = {
                        val text = when (problem) {
                            null -> stringResource(R.string.picker_add_own_count, OwnCategories.clean(name).let { it.codePointCount(0, it.length) }, OwnCategories.NAME_MAX)
                            OwnCategories.NameProblem.EMPTY -> stringResource(R.string.picker_name_empty)
                            OwnCategories.NameProblem.TOO_LONG -> stringResource(R.string.picker_name_too_long, OwnCategories.NAME_MAX)
                            OwnCategories.NameProblem.CONTROL_CHARACTERS -> stringResource(R.string.picker_name_control)
                            OwnCategories.NameProblem.TAKEN -> stringResource(R.string.picker_name_taken)
                        }
                        Text(text, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { save() }, enabled = problem == null) { Text(stringResource(R.string.settings_category_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_cancel)) } },
    )
}

@Composable
private fun DeleteDialog(category: CategoryUi, targets: List<CategoryUi>, onDelete: (String?) -> Unit, onDismiss: () -> Unit) {
    // Null is "leave them unlabelled", the default: nothing is moved unless the owner picks where.
    var moveTo by rememberSaveable(category.id) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_category_delete_title, category.name)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.settings_category_delete_body))
                Spacer(Modifier.height(Spacing.x2))
                Text(
                    stringResource(R.string.settings_category_move_to),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.semantics { heading() },
                )
                Column(Modifier.selectableGroup()) {
                    ChoiceRow(stringResource(R.string.settings_category_unlabel), selected = moveTo == null) { moveTo = null }
                    targets.forEach { t -> ChoiceRow(t.path, selected = moveTo == t.id) { moveTo = t.id } }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDelete(moveTo) }) { Text(stringResource(R.string.settings_category_delete_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_cancel)) } },
    )
}

@Composable
private fun ChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Spacing.touchTarget)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}
