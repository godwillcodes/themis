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
import androidx.compose.ui.graphics.Color
import codes.godwill.themis.ui.model.Flow
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.unit.sp
import codes.godwill.themis.R
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ripple
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import codes.godwill.themis.ui.components.CategoryGlyph
import codes.godwill.themis.ui.components.categoryTint
import codes.godwill.themis.ui.components.rememberHaptics
import codes.godwill.themis.ui.format.displayName
import codes.godwill.themis.ui.screens.parts.flowCardColor
import codes.godwill.themis.ui.screens.parts.springPress
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.CategoryStyle
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.MotionToken
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.themisSpec
import kotlinx.coroutines.delay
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
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = Themis.tokens.shapes.bar, topEnd = Themis.tokens.shapes.bar),
        containerColor = flowCardColor(),
    ) {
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
    val haptics = rememberHaptics()
    fun answer(c: CategoryUi, made: NewCategoryUi? = null) {
        // A tap back that the answer is saved: the one moment in the flow that deserves it.
        haptics.confirm()
        onAnswer(CategoryAnswer(c, if (takesNote) note.trim() else "", if (state.isPerson) rule else null, made))
    }
    val shown = remember(query, state.groups) { Categories.search(query, state.groups) }
    val skipDescription = stringResource(R.string.picker_skip_description)

    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = Spacing.x3)) {
        PickerHeader(state.subject)

        if (state.suggestions.isNotEmpty()) {
            Spacer(Modifier.height(Spacing.x3))
            Text(
                stringResource(R.string.picker_likely),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.x3).semantics { heading() },
            )
            Spacer(Modifier.height(Spacing.x1))
            FlowRow(
                Modifier.padding(horizontal = Spacing.x3),
                horizontalArrangement = Arrangement.spacedBy(Spacing.x1),
                verticalArrangement = Arrangement.spacedBy(Spacing.x1),
            ) {
                state.suggestions.take(Categories.LIMIT).forEachIndexed { i, c ->
                    AnswerChip(c, selected = c.id == state.selectedId, index = i, enterKey = subjectKey) { answer(c) }
                }
            }
        }

        if (takesNote) {
            Spacer(Modifier.height(Spacing.x2))
            OutlinedTextField(
                value = note,
                onValueChange = { note = it.take(NOTE_MAX) },
                label = { Text(stringResource(R.string.picker_note_label)) },
                placeholder = { Text(stringResource(R.string.picker_note_hint)) },
                supportingText = { Text(stringResource(R.string.picker_note_explained)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                shape = MaterialTheme.shapes.large,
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
        Text(
            stringResource(R.string.picker_all),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = Spacing.x3, vertical = Spacing.x1).semantics { heading() },
        )
        Spacer(Modifier.height(Spacing.half))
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
            shape = CircleShape,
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
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = Spacing.x3, end = Spacing.x3, top = Spacing.x2, bottom = Spacing.half).semantics { heading() },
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
            Spacer(Modifier.height(Spacing.x1))
            TextButton(
                onClick = onSkip,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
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
            shape = CircleShape,
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.x3).heightIn(min = 52.dp),
        ) {
            Icon(ThemisIcons.Label, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(Spacing.x1))
            Text(stringResource(R.string.picker_add_own))
        }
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

/**
 * The amount as the sheet's headline: one line always. At the largest font a long figure steps
 * down in size instead of breaking inside the digits.
 */
@Composable
private fun HeroAmount(text: String, color: Color) {
    Text(
        text,
        style = AmountStyles.Hero.copy(fontSize = 40.sp, lineHeight = 46.sp),
        color = color,
        maxLines = 1,
        softWrap = false,
        autoSize = TextAutoSize.StepBased(minFontSize = 18.sp, maxFontSize = 40.sp, stepSize = 2.sp),
    )
}

@Composable
private fun PickerHeader(subject: PickerSubject) {
    Column(Modifier.padding(horizontal = Spacing.x3)) {
        when (subject) {
            is PickerSubject.Transaction -> {
                val tx = subject.row
                val who = tx.title?.let(::displayName) ?: stringResource(tx.kind.label)
                val time = TimeFormat.time(tx.occurredAtMs)
                Text(
                    stringResource(R.string.picker_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(Spacing.x1_5))
                // The fact first: "KSh 3,450 to Example Supermarket, 12:10", read as one sentence.
                // Money in reads "from", everything else "to", on screen and to TalkBack alike.
                val incoming = tx.flow == Flow.IN
                val spoken = stringResource(
                    if (incoming) R.string.picker_subject_spoken_in else R.string.picker_subject_spoken,
                    SpokenMoney.amount(tx.amount), who, time,
                )
                val line = stringResource(if (incoming) R.string.picker_subject_from else R.string.picker_subject_to, who, time)
                Row(
                    Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = spoken },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        HeroAmount(MoneyFormat.format(tx.amount, tx.flow), if (incoming) Themis.semantic.moneyIn.fg else MaterialTheme.colorScheme.onSurface)
                        Text(
                            line,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            is PickerSubject.Group -> {
                val g = subject.group
                val who = g.name?.let(::displayName) ?: stringResource(if (g.isPerson) R.string.firstrun_unnamed_person else R.string.firstrun_unnamed_merchant)
                val count = pluralStringResource(R.plurals.firstrun_group_count, g.count, g.count)
                Text(
                    stringResource(R.string.picker_group_title, who),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(Spacing.x1_5))
                Row(
                    Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "${SpokenMoney.amount(g.total)}. $count" },
                    verticalAlignment = Alignment.Bottom,
                ) {
                    HeroAmount(MoneyFormat.format(g.total), MaterialTheme.colorScheme.onSurface)
                }
                Text(
                    stringResource(R.string.picker_group_body, count),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * A best guess as a big, friendly chip: the category's glyph on its hue and its name. One tap
 * answers. It pops in on a spatial spring when the sheet opens, one after another, and squashes
 * when pressed; with reduced motion it is simply there.
 */
@Composable
private fun AnswerChip(c: CategoryUi, selected: Boolean, index: Int, enterKey: Any, onClick: () -> Unit) {
    val style = CategoryStyle.of(c.id.takeIf { !c.isOwn })
    val hue = style.color
    val reduced = LocalReducedMotion.current
    val enter = remember(enterKey) { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(enterKey, reduced) {
        if (reduced) enter.snapTo(1f) else {
            delay(40L * index)
            enter.animateTo(1f, themisSpec(MotionToken.SPATIAL, false))
        }
    }
    val interaction = remember { MutableInteractionSource() }
    val fill = if (selected) categoryTint(hue, MaterialTheme.colorScheme.surface) else MaterialTheme.colorScheme.surfaceContainerHighest
    Row(
        Modifier
            .graphicsLayer {
                val v = enter.value
                alpha = v.coerceIn(0f, 1f)
                scaleX = 0.85f + 0.15f * v
                scaleY = 0.85f + 0.15f * v
            }
            .springPress(interaction, 0.92f)
            .heightIn(min = 52.dp)
            .clip(CircleShape)
            .background(fill)
            .then(if (selected) Modifier.border(1.5.dp, hue, CircleShape) else Modifier)
            .clickable(interactionSource = interaction, indication = ripple(), role = Role.Button, onClick = onClick)
            .semantics { contentDescription = c.path; this.selected = selected }
            .padding(start = Spacing.x1, end = Spacing.x2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(hue.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            Icon(if (selected) ThemisIcons.Check else style.glyph, contentDescription = null, tint = hue, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(Spacing.x1))
        Text(c.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun CategoryRow(c: CategoryUi, selected: Boolean, onClick: () -> Unit) {
    val style = CategoryStyle.of(c.id.takeIf { !c.isOwn })
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = c.path; this.selected = selected }
            .padding(horizontal = Spacing.x3, vertical = Spacing.x1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CategoryGlyph(style, size = 36.dp)
        Spacer(Modifier.width(Spacing.x1_5))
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
