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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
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
import codes.godwill.themis.ui.model.CategoryPickerUi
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
 * The sheet's content. Add a note or choose the rule first if wanted; then one tap on a category
 * answers, so the common case (a likely category, no note) is a single tap.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun CategoryPickerContent(state: CategoryPickerUi, onAnswer: (CategoryAnswer) -> Unit, modifier: Modifier = Modifier) {
    var note by rememberSaveable(state.transaction.key) { mutableStateOf("") }
    var rule by rememberSaveable(state.transaction.key) { mutableStateOf(PersonRule.ALWAYS) }
    val tx = state.transaction
    val who = tx.title ?: stringResource(tx.kind.label)
    fun answer(c: CategoryUi) = onAnswer(CategoryAnswer(c, note.trim(), if (state.isPerson) rule else null))

    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = Spacing.x3)) {
        Text(
            stringResource(R.string.picker_title),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = Spacing.x3).semantics { heading() },
        )
        Spacer(Modifier.height(Spacing.half))
        // "KSh 3,450 to EXAMPLE SUPERMARKET, 12:10": the plain-copy pattern from the UI bar.
        Text(
            "${MoneyFormat.format(tx.amount)} → $who, ${TimeFormat.time(tx.occurredAtMs)}",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(horizontal = Spacing.x3)
                .semantics { contentDescription = "${SpokenMoney.amount(tx.amount)} to $who, ${TimeFormat.time(tx.occurredAtMs)}" },
        )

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
            state.suggestions.take(3).forEach { c ->
                SuggestionChip(
                    onClick = { answer(c) },
                    label = { Text(c.name, style = MaterialTheme.typography.labelLarge) },
                    icon = { Icon(ThemisIcons.Category, contentDescription = null, modifier = Modifier.size(SuggestionChipDefaults.IconSize)) },
                    modifier = Modifier.heightIn(min = Spacing.touchTarget),
                )
            }
        }

        Spacer(Modifier.height(Spacing.x1))
        OutlinedTextField(
            value = note,
            onValueChange = { note = it.take(NOTE_MAX) },
            label = { Text(stringResource(R.string.picker_note_label)) },
            placeholder = { Text(stringResource(R.string.picker_note_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.x3),
        )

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
                    ) {
                        Text(stringResource(if (r == PersonRule.ALWAYS) R.string.picker_person_always else R.string.picker_person_ask), maxLines = 2)
                    }
                }
            }
        }

        Spacer(Modifier.height(Spacing.x2))
        SectionHeader(stringResource(R.string.picker_all), modifier = Modifier.padding(horizontal = Spacing.x1))
        state.groups.forEach { group ->
            Text(
                group.name,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = Spacing.x3, vertical = Spacing.x1).semantics { heading() },
            )
            group.children.forEach { c ->
                val selected = c.id == state.selectedId
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = Spacing.touchTarget)
                        .clickable(role = Role.Button) { answer(c) }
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
        }
    }
}

private const val NOTE_MAX = 120
