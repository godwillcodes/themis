package codes.godwill.themis.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.components.SectionHeader
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.format.TimeFormat
import codes.godwill.themis.ui.model.Categories
import codes.godwill.themis.core.categories.OwnCategories
import codes.godwill.themis.ui.model.CategoryGroupUi
import codes.godwill.themis.ui.model.CategoryPickerUi
import codes.godwill.themis.ui.model.NewCategoryUi
import codes.godwill.themis.ui.model.PickerSubject
import codes.godwill.themis.ui.model.CategoryUi
import codes.godwill.themis.ui.model.PersonRule
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.ThemisIcons

/**
 * The answer to "what was this for?". [rule] is null unless the counterparty is a person. With
 * [newCategory], the owner made a category in the picker: it is made first, then chosen.
 */
data class CategoryAnswer(val category: CategoryUi, val note: String, val rule: PersonRule?, val newCategory: NewCategoryUi? = null) {
    /** The note is private: never printed in a log or a failed test. */
    override fun toString(): String = "CategoryAnswer(${category.id}, hidden)"
}

/** "What was this for?" as a bottom sheet over the current screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryPickerSheet(state: CategoryPickerUi, onAnswer: (CategoryAnswer) -> Unit, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        // "Not sure yet" closes the sheet and leaves the payment unlabelled, as dismissing does.
        CategoryPickerContent(state, onAnswer, onSkip = onDismiss)
    }
}

/**
 * The sheet's content. The likeliest categories come first, and one tap on any category answers,
 * so the common case (a likely category, no note) is a single tap. A note, and for a person
 * whether the answer always applies, are set before that tap; below them the list of what is on
 * offer (only categories the owner's data gives a reason for, and their own), with search; then
 * "Add your own category" and, with [onSkip], "Not sure yet".
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun CategoryPickerContent(
    state: CategoryPickerUi,
    onAnswer: (CategoryAnswer) -> Unit,
    modifier: Modifier = Modifier,
    onSkip: (() -> Unit)? = null,
) {
    val subjectKey = when (val s = state.subject) {
        is PickerSubject.Transaction -> s.row.key
        is PickerSubject.Group -> s.group.id
    }
    // The note is private, so plain remember: never in the saved-state Bundle, which the system may
    // write to disk. It is lost if the process is killed with the sheet open; the category is not.
    var note by remember(subjectKey) { mutableStateOf("") }
    // Starts from the answer chosen before for this person, so a quick tap never changes it unseen.
    var rule by rememberSaveable(subjectKey, state.personRule) { mutableStateOf(state.personRule ?: PersonRule.ALWAYS) }
    var query by rememberSaveable(subjectKey) { mutableStateOf("") }
    val takesNote = state.subject is PickerSubject.Transaction
    fun answer(c: CategoryUi, made: NewCategoryUi? = null) =
        onAnswer(CategoryAnswer(c, if (takesNote) note.trim() else "", if (state.isPerson) rule else null, made))
    val shown = remember(query, state.groups) { Categories.search(query, state.groups) }
    val skipDescription = stringResource(R.string.picker_skip_description)

    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = Spacing.x3)) {
        PickerHeader(state.subject)

        if (state.suggestions.isNotEmpty()) {
            Spacer(Modifier.height(Spacing.x2))
            Text(
                stringResource(R.string.picker_likely),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.x3),
            )
            FlowRow(
                Modifier.padding(horizontal = Spacing.x3),
                horizontalArrangement = Arrangement.spacedBy(Spacing.x1),
            ) {
                state.suggestions.take(Categories.LIMIT).forEach { c ->
                    SuggestionChip(
                        onClick = { answer(c) },
                        label = { Text(c.name, style = MaterialTheme.typography.labelLarge) },
                        icon = { Icon(ThemisIcons.Category, contentDescription = null, modifier = Modifier.size(SuggestionChipDefaults.IconSize)) },
                        modifier = Modifier.heightIn(min = Spacing.touchTarget).semantics { contentDescription = c.path },
                    )
                }
            }
        }

        if (takesNote) {
            Spacer(Modifier.height(Spacing.x1))
            OutlinedTextField(
                value = note,
                onValueChange = { note = it.take(NOTE_MAX) },
                label = { Text(stringResource(R.string.picker_note_label)) },
                placeholder = { Text(stringResource(R.string.picker_note_hint)) },
                supportingText = { Text(stringResource(R.string.picker_note_explained)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.x3),
            )
        }

        if (state.isPerson) {
            Spacer(Modifier.height(Spacing.x2))
            Text(
                stringResource(R.string.picker_person_question),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.x3),
            )
            Spacer(Modifier.height(Spacing.x1))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = Spacing.x3)) {
                PersonRule.entries.forEachIndexed { i, r ->
                    SegmentedButton(
                        selected = rule == r,
                        onClick = { rule = r },
                        shape = SegmentedButtonDefaults.itemShape(i, PersonRule.entries.size),
                        modifier = Modifier.heightIn(min = Spacing.touchTarget),
                    ) {
                        Text(stringResource(if (r == PersonRule.ALWAYS) R.string.picker_person_always else R.string.picker_person_ask), maxLines = 2)
                    }
                }
            }
        }

        Spacer(Modifier.height(Spacing.x2))
        SectionHeader(stringResource(R.string.picker_all), modifier = Modifier.padding(horizontal = Spacing.x1))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it.take(QUERY_MAX) },
            label = { Text(stringResource(R.string.picker_search_label)) },
            leadingIcon = { Icon(ThemisIcons.Search, contentDescription = null) },
            trailingIcon = if (query.isNotEmpty()) {
                { IconButton(onClick = { query = "" }) { Icon(ThemisIcons.Close, contentDescription = stringResource(R.string.picker_search_clear)) } }
            } else {
                null
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.x3),
        )
        Spacer(Modifier.height(Spacing.x1))
        if (state.groups.isEmpty()) {
            Text(
                stringResource(R.string.picker_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.x3, vertical = Spacing.x2),
            )
        } else if (shown.isEmpty()) {
            Text(
                stringResource(R.string.picker_search_empty, query.trim()),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.x3, vertical = Spacing.x2).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        shown.forEach { group ->
            // A group that is itself the one choice ("Cash") needs no heading over itself.
            val own = group.id == Categories.OWN_GROUP_ID
            if (own || group.children.singleOrNull()?.parent != null || group.children.size > 1) {
                Text(
                    if (own) stringResource(R.string.picker_own_heading) else group.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = Spacing.x3, vertical = Spacing.x1).semantics { heading() },
                )
            }
            group.children.forEach { c -> CategoryRow(c, selected = c.id == state.selectedId) { answer(c) } }
        }

        Spacer(Modifier.height(Spacing.x2))
        AddOwnCategory(state.parents, state.takenNames, subjectKey) { made ->
            val parentName = state.parents.firstOrNull { it.id == made.parentId }?.name
            answer(CategoryUi(id = "", name = made.name, parent = parentName, isOwn = true), made)
        }
        if (onSkip != null) {
            TextButton(
                onClick = onSkip,
                modifier = Modifier
                    .padding(horizontal = Spacing.x2)
                    .heightIn(min = Spacing.touchTarget)
                    .semantics { contentDescription = skipDescription },
            ) { Text(stringResource(R.string.picker_skip)) }
        }
    }
}

/**
 * "Add your own category": a button that opens a short form, a name and the group it goes under
 * (one of [parents], or on its own). The name is checked as it is typed ([OwnCategories.problem]
 * against [takenNames]); a valid one is made and chosen for this payment in one tap. The name is
 * the owner's text, so it is kept with plain remember, never in the saved-state Bundle.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddOwnCategory(parents: List<CategoryGroupUi>, takenNames: Set<String>, resetKey: Any, onAdd: (NewCategoryUi) -> Unit) {
    var open by rememberSaveable(resetKey) { mutableStateOf(false) }
    var name by remember(resetKey) { mutableStateOf("") }
    var parentId by rememberSaveable(resetKey) { mutableStateOf<String?>(null) }
    var tried by remember(resetKey) { mutableStateOf(false) }
    if (!open) {
        OutlinedButton(
            onClick = { open = true },
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.x3).heightIn(min = Spacing.touchTarget),
        ) { Text(stringResource(R.string.picker_add_own)) }
        return
    }
    val problem = OwnCategories.problem(name, takenNames)
    // An empty name is only an error once the owner tries to add it.
    val shownProblem = problem?.takeIf { it != OwnCategories.NameProblem.EMPTY || tried }
    val length = OwnCategories.clean(name).let { it.codePointCount(0, it.length) }
    fun submit() {
        tried = true
        if (problem == null) onAdd(NewCategoryUi(OwnCategories.clean(name), parentId))
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.x3)) {
        Text(
            stringResource(R.string.picker_add_own_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(Spacing.x1))
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(NAME_INPUT_MAX) },
            label = { Text(stringResource(R.string.picker_add_own_name)) },
            placeholder = { Text(stringResource(R.string.picker_add_own_hint)) },
            isError = shownProblem != null,
            supportingText = {
                Text(
                    when (shownProblem) {
                        null -> stringResource(R.string.picker_add_own_count, length, OwnCategories.NAME_MAX)
                        OwnCategories.NameProblem.EMPTY -> stringResource(R.string.picker_name_empty)
                        OwnCategories.NameProblem.TOO_LONG -> stringResource(R.string.picker_name_too_long, OwnCategories.NAME_MAX)
                        OwnCategories.NameProblem.CONTROL_CHARACTERS -> stringResource(R.string.picker_name_control)
                        OwnCategories.NameProblem.TAKEN -> stringResource(R.string.picker_name_taken)
                    },
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(Spacing.x1))
        Text(
            stringResource(R.string.picker_add_own_parent),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.x1)) {
            FilterChip(
                selected = parentId == null,
                onClick = { parentId = null },
                label = { Text(stringResource(R.string.picker_add_own_alone)) },
                modifier = Modifier.heightIn(min = Spacing.touchTarget),
            )
            parents.forEach { g ->
                FilterChip(
                    selected = parentId == g.id,
                    onClick = { parentId = g.id },
                    label = { Text(g.name) },
                    modifier = Modifier.heightIn(min = Spacing.touchTarget),
                )
            }
        }
        Spacer(Modifier.height(Spacing.x1))
        // A FlowRow, so the two buttons stack rather than clip at the largest font size.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.x1)) {
            TextButton(
                onClick = { open = false; name = ""; tried = false },
                modifier = Modifier.heightIn(min = Spacing.touchTarget),
            ) { Text(stringResource(R.string.dialog_cancel)) }
            Button(onClick = { submit() }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                Text(stringResource(R.string.picker_add_own_save))
            }
        }
    }
}

@Composable
private fun PickerHeader(subject: PickerSubject) {
    when (subject) {
        is PickerSubject.Transaction -> {
            val tx = subject.row
            val who = tx.title ?: stringResource(tx.kind.label)
            Text(
                stringResource(R.string.picker_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = Spacing.x3).semantics { heading() },
            )
            Spacer(Modifier.height(Spacing.half))
            // "KSh 3,450 → EXAMPLE SUPERMARKET, 12:10": the plain-copy pattern from the UI bar.
            Text(
                "${MoneyFormat.format(tx.amount)} → $who, ${TimeFormat.time(tx.occurredAtMs)}",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .padding(horizontal = Spacing.x3)
                    .semantics { contentDescription = "${SpokenMoney.amount(tx.amount)} to $who, ${TimeFormat.time(tx.occurredAtMs)}" },
            )
        }
        is PickerSubject.Group -> {
            val g = subject.group
            val who = g.name ?: stringResource(if (g.isPerson) R.string.firstrun_unnamed_person else R.string.firstrun_unnamed_merchant)
            val count = pluralStringResource(R.plurals.firstrun_group_count, g.count, g.count)
            Text(
                stringResource(R.string.picker_group_title, who),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = Spacing.x3).semantics { heading() },
            )
            Spacer(Modifier.height(Spacing.half))
            Text(
                "${MoneyFormat.format(g.total)} · ${stringResource(R.string.picker_group_body, count)}",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .padding(horizontal = Spacing.x3)
                    .semantics { contentDescription = "${SpokenMoney.amount(g.total)}. ${count}" },
            )
        }
    }
}

@Composable
private fun CategoryRow(c: CategoryUi, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Spacing.touchTarget)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = c.path; this.selected = selected }
            .padding(horizontal = Spacing.x3, vertical = Spacing.x1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            c.name,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Spacer(Modifier.width(Spacing.x1))
            Icon(ThemisIcons.Check, contentDescription = stringResource(R.string.picker_selected), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        }
    }
}

private const val NOTE_MAX = 120

/** A little past the limit, so "too long" can be shown rather than the text silently cut. */
private const val NAME_INPUT_MAX = OwnCategories.NAME_MAX + 10
private const val QUERY_MAX = 40
