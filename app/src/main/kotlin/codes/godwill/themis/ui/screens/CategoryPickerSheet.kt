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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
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
import codes.godwill.themis.ui.model.CategoryPickerUi
import codes.godwill.themis.ui.model.PickerSubject
import codes.godwill.themis.ui.model.CategoryUi
import codes.godwill.themis.ui.model.PersonRule
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.ThemisIcons

/** The answer to "what was this for?". [rule] is null unless the counterparty is a person. */
data class CategoryAnswer(val category: CategoryUi, val note: String, val rule: PersonRule?) {
    /** The note is private: never printed in a log or a failed test. */
    override fun toString(): String = "CategoryAnswer(${category.id}, hidden)"
}

/** "What was this for?" as a bottom sheet over the current screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryPickerSheet(state: CategoryPickerUi, onAnswer: (CategoryAnswer) -> Unit, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        CategoryPickerContent(state, onAnswer)
    }
}

/**
 * The sheet's content. The likeliest categories come first, and one tap on any category answers,
 * so the common case (a likely category, no note) is a single tap. A note, and for a person
 * whether the answer always applies, are set before that tap; below them the whole list, with
 * search.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun CategoryPickerContent(state: CategoryPickerUi, onAnswer: (CategoryAnswer) -> Unit, modifier: Modifier = Modifier) {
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
    fun answer(c: CategoryUi) = onAnswer(CategoryAnswer(c, if (takesNote) note.trim() else "", if (state.isPerson) rule else null))
    val shown = remember(query, state.groups) { Categories.search(query, state.groups) }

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
        if (shown.isEmpty()) {
            Text(
                stringResource(R.string.picker_search_empty, query.trim()),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.x3, vertical = Spacing.x2).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        shown.forEach { group ->
            // A group that is itself the one choice ("Cash") needs no heading over itself.
            if (group.children.singleOrNull()?.parent != null || group.children.size > 1) {
                Text(
                    group.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = Spacing.x3, vertical = Spacing.x1).semantics { heading() },
                )
            }
            group.children.forEach { c -> CategoryRow(c, selected = c.id == state.selectedId) { answer(c) } }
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
private const val QUERY_MAX = 40
