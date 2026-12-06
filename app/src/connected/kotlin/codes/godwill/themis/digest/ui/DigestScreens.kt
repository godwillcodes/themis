package codes.godwill.themis.digest.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.core.digest.SummaryKind
import codes.godwill.themis.digest.CostEstimate
import codes.godwill.themis.digest.DigestController
import codes.godwill.themis.digest.DigestFailure
import codes.godwill.themis.digest.DigestModel
import codes.godwill.themis.digest.DigestProblem
import codes.godwill.themis.digest.DigestStep
import codes.godwill.themis.digest.DigestUiState
import codes.godwill.themis.digest.MorningChoice
import codes.godwill.themis.digest.MorningNotifier
import codes.godwill.themis.digest.MorningSample
import codes.godwill.themis.digest.PreviewSection
import codes.godwill.themis.digest.PreviewSectionKind
import codes.godwill.themis.digest.StoredDigest
import codes.godwill.themis.digest.key.AiKeyInfo
import codes.godwill.themis.digest.key.KeyEntryProblem
import codes.godwill.themis.digest.net.MessagesRequest
import codes.godwill.themis.ui.components.PageTopBar
import codes.godwill.themis.ui.components.SectionHeader
import codes.godwill.themis.ui.screens.parts.FlowCard
import codes.godwill.themis.ui.screens.parts.RowEnd
import codes.godwill.themis.ui.screens.parts.SettingsRow
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Where the page opens: the digest itself, the keys, the morning summaries, or the summaries' history. */
enum class PageFocus { DIGEST, KEYS, MORNING, SUMMARIES }

/**
 * The one way into the digest from Settings: a single row that says where things stand (no key
 * yet, or which key and whether morning summaries are on) and opens the digest page. Keys and
 * morning summaries are reached from that page.
 */
@Composable
fun DigestSettingsRows(state: DigestUiState, onOpen: (PageFocus) -> Unit) {
    val active = state.activeKey
    val summary = when {
        !state.keySaved || active == null -> stringResource(R.string.digest_settings_row_body_no_key)
        state.morning.any -> stringResource(R.string.digest_entry_key_morning, active.name, morningList(state.morning))
        else -> stringResource(R.string.digest_entry_key, active.name)
    }
    Spacer(Modifier.height(Spacing.x1_5))
    FlowCard(Modifier.fillMaxWidth()) {
        SettingsRow(
            icon = ThemisIcons.Insights,
            title = stringResource(R.string.digest_settings_row_title),
            body = summary,
            end = RowEnd.Chevron,
            onClick = { onOpen(PageFocus.DIGEST) },
        )
    }
    Spacer(Modifier.height(Spacing.x2))
}

@Composable
private fun morningList(choice: MorningChoice): String = listOfNotNull(
    stringResource(R.string.morning_kind_day_short).takeIf { choice.daily },
    stringResource(R.string.morning_kind_week_short).takeIf { choice.weekly },
    stringResource(R.string.morning_kind_month_short).takeIf { choice.monthly },
).joinToString(", ")

@Composable
private fun SettingsLink(title: String, body: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(body) },
        leadingContent = { Icon(ThemisIcons.Insights, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        trailingContent = { Icon(ThemisIcons.ChevronRight, contentDescription = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.heightIn(min = Spacing.touchTarget).clickable(role = Role.Button, onClick = onClick),
    )
}

/**
 * The digest page. When it leaves the screen for good (not a rotation or a fold), a preview left
 * open is dropped, so a stale one can never be sent on a later visit.
 */
@Composable
fun DigestPage(state: DigestUiState, controller: DigestController, focus: PageFocus = PageFocus.DIGEST, onBack: () -> Unit) {
    val activity = LocalContext.current.findActivity()
    DisposableEffect(controller) {
        onDispose { if (activity?.isChangingConfigurations != true) controller.pageClosed() }
    }
    LaunchedEffect(controller) { controller.refresh() }
    var sub by rememberSaveable(focus) { mutableStateOf(focus) }
    when (val step = state.step) {
        is DigestStep.Preview -> {
            BackHandler(onBack = controller::cancel)
            SendPreviewScreen(
                step,
                keys = state.keys.keys,
                onChooseKey = controller::chooseKey,
                onCancel = controller::cancel,
                // The one place a digest is sent from the page: this button, naming the preview it sits on.
                onSend = { controller.send(step.id) },
            )
        }
        is DigestStep.Sending -> {
            BackHandler(onBack = controller::cancel)
            SendingScreen(onStop = controller::cancel)
        }
        else -> when (sub) {
            PageFocus.KEYS -> {
                val back = if (focus == PageFocus.KEYS) onBack else ({ sub = PageFocus.DIGEST })
                BackHandler(onBack = back)
                KeysPage(state, controller, onBack = back)
            }
            PageFocus.MORNING -> {
                val back = if (focus == PageFocus.MORNING) onBack else ({ sub = PageFocus.DIGEST })
                BackHandler(onBack = back)
                MorningPage(state, controller, onBack = back, onKeys = { sub = PageFocus.KEYS })
            }
            else -> {
                BackHandler(onBack = onBack)
                DigestHome(state, controller, onBack, onKeys = { sub = PageFocus.KEYS }, onMorning = { sub = PageFocus.MORNING })
            }
        }
    }
}

@Composable
private fun DigestHome(state: DigestUiState, controller: DigestController, onBack: () -> Unit, onKeys: () -> Unit, onMorning: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageTopBar(stringResource(R.string.digest_title), onBack = onBack)
        Column(Modifier.widthIn(max = Spacing.maxContentWidth).padding(horizontal = Spacing.x2)) {
            Text(stringResource(R.string.digest_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(Spacing.x2))

            when (val step = state.step) {
                is DigestStep.Failed -> FailureNotice(
                    step,
                    onDismiss = controller::dismiss,
                    onRetry = if (state.keySaved) ({ controller.prepare() }) else null,
                    onFallback = controller::tryWithKey,
                )
                DigestStep.NothingToSend -> Notice(
                    title = stringResource(R.string.digest_nothing_title),
                    body = stringResource(R.string.digest_nothing_body),
                    warning = false,
                    action = stringResource(R.string.digest_ok),
                    onAction = controller::dismiss,
                )
                else -> Unit
            }

            History(state, controller)
            Spacer(Modifier.height(Spacing.x3))

            SectionTitle(stringResource(R.string.span_section))
            SpanChips(state.kind, controller::setKind)
            Spacer(Modifier.height(Spacing.x1))
            if (state.step == DigestStep.Preparing) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = Spacing.touchTarget).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.width(Spacing.x1_5))
                    Text(stringResource(R.string.digest_preparing), style = MaterialTheme.typography.bodyLarge)
                }
            } else {
                Button(
                    onClick = { controller.prepare() },
                    enabled = state.keySaved,
                    modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.touchTarget),
                ) { Text(stringResource(R.string.digest_prepare)) }
                if (!state.keySaved) {
                    TextButton(onClick = onKeys, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                        Text(stringResource(R.string.digest_prepare_needs_key))
                    }
                }
            }
            Spacer(Modifier.height(Spacing.x3))
        }

        SectionHeader(stringResource(R.string.scope_section), modifier = Modifier.padding(horizontal = Spacing.x1))
        ScopeChoice(state.scope, controller::setScope)
        Spacer(Modifier.height(Spacing.x2))

        SectionHeader(stringResource(R.string.ai_settings_section), modifier = Modifier.padding(horizontal = Spacing.x1))
        Column(Modifier.widthIn(max = Spacing.maxContentWidth)) {
            SettingsLink(
                stringResource(R.string.keys_row_title),
                state.activeKey?.let { stringResource(R.string.keys_row_active, it.name) } ?: stringResource(R.string.keys_row_none),
                onKeys,
            )
            SettingsLink(
                stringResource(R.string.morning_row_title),
                if (state.morning.any) stringResource(R.string.morning_row_on, morningList(state.morning)) else stringResource(R.string.morning_row_off),
                onMorning,
            )
        }
        Spacer(Modifier.height(Spacing.x2))

        SectionHeader(stringResource(R.string.digest_model_section), modifier = Modifier.padding(horizontal = Spacing.x1))
        Column(Modifier.widthIn(max = Spacing.maxContentWidth).selectableGroup()) {
            DigestModel.entries.forEach { model -> ModelRow(model, selected = model == state.model) { controller.setModel(model) } }
        }
        Spacer(Modifier.height(Spacing.x3))
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = Spacing.half))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpanChips(selected: SummaryKind, onSelect: (SummaryKind) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.x1)) {
        for (kind in listOf(SummaryKind.MONTH_SO_FAR, SummaryKind.DAY, SummaryKind.WEEK, SummaryKind.MONTH)) {
            FilterChip(
                selected = kind == selected,
                onClick = { onSelect(kind) },
                label = { Text(stringResource(kind.spanLabel)) },
                modifier = Modifier.heightIn(min = Spacing.touchTarget),
            )
        }
    }
}

private val SummaryKind.spanLabel: Int get() = when (this) {
    SummaryKind.MONTH_SO_FAR -> R.string.span_month_so_far
    SummaryKind.DAY -> R.string.span_day
    SummaryKind.WEEK -> R.string.span_week
    SummaryKind.MONTH -> R.string.span_month
}

/** "What the AI sees": full detail or totals only, with what each means and what never goes. */
@Composable
internal fun ScopeChoice(scope: DigestScope, onSelect: (DigestScope) -> Unit) {
    Column(Modifier.widthIn(max = Spacing.maxContentWidth).selectableGroup()) {
        for ((value, title, body) in listOf(
            Triple(DigestScope.FULL_DETAIL, R.string.scope_full_title, R.string.scope_full_body),
            Triple(DigestScope.TOTALS_ONLY, R.string.scope_totals_title, R.string.scope_totals_body),
        )) {
            ListItem(
                headlineContent = { Text(stringResource(title)) },
                supportingContent = { Text(stringResource(body)) },
                leadingContent = { RadioButton(selected = value == scope, onClick = null) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.heightIn(min = Spacing.touchTarget).selectable(selected = value == scope, role = Role.RadioButton) { onSelect(value) },
            )
        }
        Text(
            stringResource(R.string.scope_never),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Spacing.x2),
        )
    }
}

/** The kept digests and morning summaries, by span. The newest of the tab is open; the rest open on a tap. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun History(state: DigestUiState, controller: DigestController) {
    SectionTitle(stringResource(R.string.history_section))
    var tab by rememberSaveable { mutableStateOf(state.last?.kind?.id ?: SummaryKind.MONTH_SO_FAR.id) }
    val tabs = listOf(
        SummaryKind.DAY to R.string.history_tab_day,
        SummaryKind.WEEK to R.string.history_tab_week,
        SummaryKind.MONTH to R.string.history_tab_month,
        SummaryKind.MONTH_SO_FAR to R.string.history_tab_on_demand,
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.x1)) {
        for ((kind, label) in tabs) {
            FilterChip(selected = tab == kind.id, onClick = { tab = kind.id }, label = { Text(stringResource(label)) }, modifier = Modifier.heightIn(min = Spacing.touchTarget))
        }
    }
    Spacer(Modifier.height(Spacing.x1))
    val list = state.history.filter { it.kind.id == tab }
    if (list.isEmpty()) {
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(Spacing.x2)) {
                Text(stringResource(R.string.digest_empty_title), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(Spacing.half))
                Text(stringResource(R.string.history_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        return
    }
    list.forEachIndexed { i, d ->
        DigestCard(d, open = i == 0, justMade = state.justMade && d.id == state.last?.id, onRemove = { controller.clearDigest(d.id) })
        Spacer(Modifier.height(Spacing.x1))
    }
}

@Composable
private fun DigestCard(digest: StoredDigest, open: Boolean, justMade: Boolean, onRemove: () -> Unit) {
    var expanded by rememberSaveable(digest.id) { mutableStateOf(open) }
    var confirm by remember { mutableStateOf(false) }
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.x2)) {
            if (justMade) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                    Icon(ThemisIcons.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(Spacing.x1))
                    Text(stringResource(R.string.digest_ready_announce), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.height(Spacing.x1))
            }
            Row(
                Modifier.fillMaxWidth().heightIn(min = Spacing.touchTarget).clickable(role = Role.Button) { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(digest.kind.historyTitle), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(R.string.history_covers, coversText(digest), formatMade(digest.madeAtMs)) +
                            if (digest.automatic) " · " + stringResource(R.string.history_morning) else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(stringResource(if (expanded) R.string.history_hide else R.string.history_show), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            if (expanded) {
                Spacer(Modifier.height(Spacing.x1))
                digest.observations.forEach { line ->
                    Row(Modifier.padding(vertical = Spacing.half)) {
                        Text("•", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.width(Spacing.x2))
                        Text(line, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(Spacing.x1))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.height(Spacing.x1))
                val checks = if (digest.dropped == 0) stringResource(R.string.digest_none_dropped) else pluralStringResource(R.plurals.digest_dropped, digest.dropped, digest.dropped)
                Text(checks + " " + stringResource(R.string.digest_figures_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    stringResource(R.string.digest_made, formatMade(digest.madeAtMs), DigestModel.byId(digest.modelId).displayName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                digest.costMicroUsd?.let(CostEstimate::formatUsd)?.let { cost ->
                    Text(stringResource(R.string.digest_cost, cost), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { confirm = true }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) { Text(stringResource(R.string.history_remove)) }
                }
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.digest_clear_title)) },
            text = { Text(stringResource(R.string.digest_clear_body)) },
            confirmButton = { TextButton(onClick = { confirm = false; onRemove() }) { Text(stringResource(R.string.history_remove)) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.digest_cancel)) } },
        )
    }
}

private val SummaryKind.historyTitle: Int get() = when (this) {
    SummaryKind.DAY -> R.string.morning_title_day
    SummaryKind.WEEK -> R.string.morning_title_week
    SummaryKind.MONTH -> R.string.morning_title_month
    SummaryKind.MONTH_SO_FAR -> R.string.morning_title_month_so_far
}

private fun coversText(d: StoredDigest): String {
    val from = d.from?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val to = d.to?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val f = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    return when {
        from != null && to != null && from == to -> f.format(from)
        from != null && to != null -> f.format(from) + " – " + f.format(to)
        else -> d.month
    }
}

// ---- AI keys ----------------------------------------------------------------------------------------

/** "AI keys": every key by its name and hint, one tap to switch, rename, test, remove, and add. */
@Composable
internal fun KeysPage(state: DigestUiState, controller: DigestController, onBack: () -> Unit) {
    var adding by rememberSaveable { mutableStateOf(false) }
    // A key saved ends the adding.
    LaunchedEffect(state.keyVersion) { adding = false }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageTopBar(stringResource(R.string.keys_title), onBack = onBack)
        Column(Modifier.widthIn(max = Spacing.maxContentWidth).padding(horizontal = Spacing.x2)) {
            Text(stringResource(R.string.keys_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(Spacing.x1))
            Text(stringResource(R.string.keys_test_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(Spacing.x2))
            if (state.keys.keys.isEmpty() && !adding) {
                Text(stringResource(R.string.keys_none), style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(Spacing.x1))
            }
        }
        Column(Modifier.widthIn(max = Spacing.maxContentWidth).selectableGroup()) {
            state.keys.keys.forEach { key -> KeyRow(key, active = key.id == state.keys.activeId, state, controller) }
        }
        Column(Modifier.widthIn(max = Spacing.maxContentWidth).padding(horizontal = Spacing.x2)) {
            Spacer(Modifier.height(Spacing.x2))
            if (adding || state.keys.keys.isEmpty() || state.keySaving) {
                KeyEntry(
                    problem = state.keyProblem,
                    saving = state.keySaving,
                    onSave = { typed, name -> controller.saveKey(typed, name) },
                    onEdit = controller::clearKeyProblem,
                    onCancel = if (state.keys.keys.isNotEmpty()) ({ adding = false; controller.clearKeyProblem() }) else null,
                )
            } else {
                OutlinedButton(onClick = { adding = true }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) { Text(stringResource(R.string.keys_add)) }
            }
            Spacer(Modifier.height(Spacing.x3))
        }
    }
}

@Composable
private fun KeyRow(key: AiKeyInfo, active: Boolean, state: DigestUiState, controller: DigestController) {
    var renaming by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    val test = state.keyTests[key.id]
    ListItem(
        headlineContent = { Text(key.name) },
        supportingContent = {
            Column {
                Text(key.hint, fontFamily = FontFamily.Monospace)
                if (active) Text(stringResource(R.string.keys_active), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                when {
                    test == null -> Unit
                    test.running -> Text(stringResource(R.string.keys_testing), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    test.ok -> Text(stringResource(R.string.keys_test_ok), color = MaterialTheme.colorScheme.primary, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    else -> Text(
                        stringResource(R.string.keys_test_failed, stringResource(DigestFailure.Call(test.problem!!).message)),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.half)) {
                    TextButton(onClick = { controller.testKey(key.id) }, enabled = test?.running != true, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                        Text(stringResource(R.string.keys_test))
                    }
                    TextButton(onClick = { renaming = true }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) { Text(stringResource(R.string.keys_rename)) }
                    TextButton(onClick = { removing = true }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) { Text(stringResource(R.string.keys_remove)) }
                }
            }
        },
        leadingContent = { RadioButton(selected = active, onClick = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.selectable(selected = active, role = Role.RadioButton) { controller.setActiveKey(key.id) },
    )
    if (renaming) {
        var name by remember { mutableStateOf(key.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(stringResource(R.string.keys_rename_title)) },
            text = { OutlinedTextField(value = name, onValueChange = { name = it.take(NAME_FIELD_MAX) }, singleLine = true, label = { Text(stringResource(R.string.keys_name_label)) }) },
            confirmButton = { TextButton(onClick = { renaming = false; controller.renameKey(key.id, name) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.keys_save)) } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text(stringResource(R.string.digest_cancel)) } },
        )
    }
    if (removing) {
        AlertDialog(
            onDismissRequest = { removing = false },
            title = { Text(stringResource(R.string.keys_remove_title, key.name)) },
            text = { Text(stringResource(R.string.keys_remove_body)) },
            confirmButton = { TextButton(onClick = { removing = false; controller.removeKey(key.id) }) { Text(stringResource(R.string.keys_remove)) } },
            dismissButton = { TextButton(onClick = { removing = false }) { Text(stringResource(R.string.digest_cancel)) } },
        )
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
    Column {
        Text(stringResource(R.string.keys_add_title), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(Spacing.half))
        Text(stringResource(R.string.digest_key_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(Spacing.half))
        Text(stringResource(R.string.digest_key_clipboard), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            singleLine = true,
            enabled = !saving,
            isError = problem != null,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = apiKeyKeyboardOptions(),
            supportingText = problem?.let { p -> { Text(stringResource(p.message), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) } },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.x1), modifier = Modifier.padding(top = Spacing.x1)) {
            Button(
                onClick = { onSave(typed.toCharArray(), name.takeIf { it.isNotBlank() }); typed = ""; name = "" },
                enabled = typed.isNotBlank() && !saving,
                modifier = Modifier.heightIn(min = Spacing.touchTarget).semantics { if (saving) liveRegion = LiveRegionMode.Polite },
            ) { Text(stringResource(if (saving) R.string.digest_key_saving else R.string.digest_key_save)) }
            if (onCancel != null && !saving) {
                TextButton(onClick = { typed = ""; name = ""; onCancel() }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                    Text(stringResource(R.string.digest_cancel))
                }
            }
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

// ---- Morning summaries ----------------------------------------------------------------------------------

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
            Text(stringResource(R.string.morning_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(Spacing.x1))
            Text(stringResource(R.string.morning_consent_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(Spacing.x2))
            if (!state.keySaved) {
                Notice(
                    title = stringResource(R.string.keys_row_none),
                    body = stringResource(R.string.morning_needs_key),
                    warning = false,
                    action = stringResource(R.string.keys_add),
                    onAction = onKeys,
                )
                Spacer(Modifier.height(Spacing.x2))
            } else if (state.morning.any && !notificationsOn) {
                Notice(
                    title = stringResource(R.string.morning_title),
                    body = stringResource(R.string.morning_notifications_off),
                    warning = true,
                    action = stringResource(R.string.morning_notifications_allow),
                    onAction = {
                        context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    },
                )
                Spacer(Modifier.height(Spacing.x2))
            }
        }
        val c = state.morning
        Column(Modifier.widthIn(max = Spacing.maxContentWidth)) {
            MorningSwitch(R.string.morning_daily_title, R.string.morning_daily_body, c.daily, enabled = state.keySaved) { on -> change(controller, c, c.copy(daily = on)) }
            MorningSwitch(R.string.morning_weekly_title, R.string.morning_weekly_body, c.weekly, enabled = state.keySaved) { on -> change(controller, c, c.copy(weekly = on)) }
            MorningSwitch(R.string.morning_monthly_title, R.string.morning_monthly_body, c.monthly, enabled = state.keySaved) { on -> change(controller, c, c.copy(monthly = on)) }
        }
        Spacer(Modifier.height(Spacing.x2))
        SectionHeader(stringResource(R.string.scope_section), modifier = Modifier.padding(horizontal = Spacing.x1))
        ScopeChoice(state.scope, controller::setScope)
        Spacer(Modifier.height(Spacing.x3))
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
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        supportingContent = { Text(stringResource(body)) },
        trailingContent = { Switch(checked = on, onCheckedChange = null, enabled = enabled) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.heightIn(min = Spacing.touchTarget).toggleable(value = on, enabled = enabled, role = Role.Switch, onValueChange = onChange),
    )
}

@Composable
private fun MorningConsent(sample: MorningSample, state: DigestUiState, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.morning_consent_title)) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.x1)) {
                Text(
                    stringResource(
                        R.string.morning_consent_what,
                        stringResource(if (state.scope == DigestScope.FULL_DETAIL) R.string.morning_scope_full else R.string.morning_scope_totals),
                    ),
                )
                Text(stringResource(R.string.digest_preview_never), style = MaterialTheme.typography.bodySmall)
                state.activeKey?.let { Text(stringResource(R.string.morning_consent_key, it.name, it.hint)) }
                Text(
                    stringResource(
                        R.string.morning_consent_cost,
                        CostEstimate.formatUsd(sample.typicalMonthMicroUsd) ?: "$0.0000",
                        CostEstimate.formatUsd(sample.maxMonthMicroUsd) ?: "$0.0000",
                    ),
                )
                sample.sample?.let { p ->
                    Text(stringResource(R.string.morning_consent_sample), style = MaterialTheme.typography.bodySmall)
                    p.sections.forEach { section -> CollapsibleSection(section, startOpen = false) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.morning_consent_on)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.morning_consent_not_now)) } },
    )
}

// ---- Models, notices ------------------------------------------------------------------------------------

@Composable
private fun ModelRow(model: DigestModel, selected: Boolean, onSelect: () -> Unit) {
    val note = when (model) {
        DigestModel.HAIKU -> R.string.digest_model_cheapest
        DigestModel.SONNET -> R.string.digest_model_stronger
        DigestModel.OPUS -> R.string.digest_model_strongest
    }
    ListItem(
        headlineContent = { Text(model.displayName) },
        supportingContent = {
            Text(stringResource(note) + " " + stringResource(R.string.digest_model_price, perMillion(model.inputMicroUsdPerMillion), perMillion(model.outputMicroUsdPerMillion)))
        },
        leadingContent = { RadioButton(selected = selected, onClick = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.heightIn(min = Spacing.touchTarget).selectable(selected = selected, role = Role.RadioButton, onClick = onSelect),
    )
}

/** "0.10" for 100,000 micro-dollars. */
internal fun perMillion(microUsd: Long): String {
    val dollars = microUsd / MICRO_PER_DOLLAR
    val cents = (microUsd % MICRO_PER_DOLLAR) / MICRO_PER_CENT
    return "$dollars." + cents.toString().padStart(2, '0')
}

private const val MICRO_PER_DOLLAR = 1_000_000L
private const val MICRO_PER_CENT = MICRO_PER_DOLLAR / 100

@Composable
private fun FailureNotice(step: DigestStep.Failed, onDismiss: () -> Unit, onRetry: (() -> Unit)?, onFallback: (String) -> Unit) {
    val failure = step.failure
    val fallback = step.fallback
    if (fallback != null) {
        // A key, billing or spend-limit failure with another key saved: offered, never done on its own.
        Notice(
            title = stringResource(R.string.digest_failed_title),
            body = stringResource(failure.message),
            warning = true,
            action = stringResource(R.string.digest_try_with, fallback.keyName),
            onAction = { onFallback(fallback.keyId) },
            secondary = stringResource(R.string.digest_ok),
            onSecondary = onDismiss,
        )
        Spacer(Modifier.height(Spacing.x2))
        return
    }
    val retryable = failure !is DigestFailure.KeyUnreadable && failure != DigestFailure.Call(DigestProblem.KEY_REJECTED) &&
        failure !is DigestFailure.NotStored
    // After a timeout the first request may have been answered and charged, so OK comes first and
    // a new attempt is a deliberate second choice, through a fresh preview, never a silent resend.
    val retryFirst = failure != DigestFailure.Call(DigestProblem.TIMED_OUT)
    val retryLabel = stringResource(
        if (failure == DigestFailure.Call(DigestProblem.TIMED_OUT) || failure == DigestFailure.Stale) R.string.digest_prepare_again else R.string.digest_try_again,
    )
    val ok = stringResource(R.string.digest_ok)
    val retry: (() -> Unit)? = if (retryable && onRetry != null) ({ onDismiss(); onRetry() }) else null
    Notice(
        title = stringResource(R.string.digest_failed_title),
        body = stringResource(failure.message),
        warning = true,
        action = if (retry != null && retryFirst) retryLabel else ok,
        onAction = if (retry != null && retryFirst) retry else onDismiss,
        secondary = when {
            retry == null -> null
            retryFirst -> ok
            else -> retryLabel
        },
        onSecondary = if (retry != null && !retryFirst) retry else onDismiss,
    )
    Spacer(Modifier.height(Spacing.x2))
}

internal val DigestFailure.message: Int get() = when (this) {
    is DigestFailure.Rejected -> R.string.digest_problem_rejected
    DigestFailure.KeyUnreadable -> R.string.digest_problem_key_unreadable
    DigestFailure.KeyBusy -> R.string.digest_problem_key_busy
    DigestFailure.Stale -> R.string.digest_problem_stale
    DigestFailure.NoInsights -> R.string.digest_problem_no_insights
    DigestFailure.NotStored -> R.string.digest_problem_not_stored
    is DigestFailure.Call -> when (problem) {
        DigestProblem.NOT_AVAILABLE -> R.string.digest_problem_not_available
        DigestProblem.KEY_REJECTED -> R.string.digest_problem_key_rejected
        DigestProblem.NOT_PERMITTED -> R.string.digest_problem_not_permitted
        DigestProblem.BILLING -> R.string.digest_problem_billing
        DigestProblem.SPEND_LIMIT -> R.string.digest_problem_spend_limit
        DigestProblem.RATE_LIMITED -> R.string.digest_problem_rate_limited
        DigestProblem.OVERLOADED -> R.string.digest_problem_overloaded
        DigestProblem.SERVER -> R.string.digest_problem_server
        DigestProblem.MODEL_UNAVAILABLE -> R.string.digest_problem_model_unavailable
        DigestProblem.REQUEST_REFUSED -> R.string.digest_problem_request_refused
        DigestProblem.NO_CONNECTION -> R.string.digest_problem_no_connection
        DigestProblem.TIMED_OUT -> R.string.digest_problem_timed_out
        DigestProblem.CUT_SHORT -> R.string.digest_problem_cut_short
        DigestProblem.DECLINED -> R.string.digest_problem_declined
        DigestProblem.BAD_RESPONSE -> R.string.digest_problem_bad_response
    }
}

@Composable
private fun Notice(
    title: String,
    body: String,
    warning: Boolean,
    action: String,
    onAction: () -> Unit,
    secondary: String? = null,
    onSecondary: () -> Unit = {},
) {
    val tone = Themis.semantic.warning
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (warning) tone.container else MaterialTheme.colorScheme.secondaryContainer,
        contentColor = if (warning) tone.onContainer else MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(Modifier.padding(Spacing.x2)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (warning) {
                    Icon(ThemisIcons.Warning, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(Spacing.x1))
                }
                Text(title, style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(Spacing.half))
            Text(body, style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (secondary != null) {
                    TextButton(onClick = onSecondary, modifier = Modifier.heightIn(min = Spacing.touchTarget)) { Text(secondary) }
                }
                TextButton(onClick = onAction, modifier = Modifier.heightIn(min = Spacing.touchTarget)) { Text(action) }
            }
        }
    }
}

// ---- What will be sent -------------------------------------------------------------------------------

/**
 * "What will be sent": the exact request, readably, with where it goes, the key, what the AI
 * sees, what it covers, how many transactions, its size and rough price. Nothing is sent from
 * here except by [onSend], the Send button.
 */
@Composable
internal fun SendPreviewScreen(
    preview: DigestStep.Preview,
    keys: List<AiKeyInfo>,
    onChooseKey: (String) -> Unit,
    onCancel: () -> Unit,
    onSend: () -> Unit,
) {
    var exact by remember(preview.id) { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    val headers = remember(preview.id) { MessagesRequest.shownHeaders(preview.body.toByteArray(Charsets.UTF_8).size) }
    val numbers = NumberFormat.getIntegerInstance()
    val key = keys.firstOrNull { it.id == preview.keyId }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            PageTopBar(stringResource(R.string.digest_preview_title), onBack = onCancel)
            Column(Modifier.widthIn(max = Spacing.maxContentWidth).padding(horizontal = Spacing.x2)) {
                Text(stringResource(R.string.digest_preview_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(Spacing.x2))
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().testTag(PREVIEW_SUMMARY_TAG)) {
                    Column(Modifier.padding(Spacing.x2), verticalArrangement = Arrangement.spacedBy(Spacing.x1)) {
                        Fact(stringResource(R.string.digest_preview_to), stringResource(R.string.digest_preview_to_value))
                        Fact(stringResource(R.string.digest_preview_model), preview.model.displayName)
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag(PREVIEW_KEY_TAG)) {
                            Column(Modifier.weight(1f)) {
                                Fact(stringResource(R.string.digest_preview_key), key?.let { stringResource(R.string.digest_preview_key_value, it.name, it.hint) } ?: "")
                            }
                            if (keys.size > 1) {
                                TextButton(onClick = { choosing = true }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) { Text(stringResource(R.string.digest_preview_key_change)) }
                            }
                        }
                        Fact(
                            stringResource(R.string.scope_in_preview),
                            stringResource(if (preview.scope == DigestScope.FULL_DETAIL) R.string.scope_full_title else R.string.scope_totals_title),
                        )
                        preview.payload.period?.let { p ->
                            val f = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                            Fact(
                                stringResource(R.string.digest_preview_covers),
                                stringResource(R.string.digest_preview_covers_value, f.format(p.from), f.format(p.to), f.format(p.comparison.from), f.format(p.comparison.to)),
                            )
                        }
                        if (preview.entries > 0) {
                            Fact(stringResource(R.string.digest_preview_entries_title), pluralStringResource(R.plurals.digest_preview_entries, preview.entries, preview.entries))
                        }
                        Fact(
                            stringResource(R.string.digest_preview_size),
                            stringResource(R.string.digest_preview_size_value, numbers.format(preview.estimate.characters), numbers.format(preview.estimate.inputTokens)),
                        )
                        Fact(
                            stringResource(R.string.digest_preview_cost),
                            stringResource(
                                R.string.digest_preview_cost_value,
                                CostEstimate.formatUsd(preview.estimate.typicalMicroUsd).orEmpty(),
                                CostEstimate.formatUsd(preview.estimate.maxMicroUsd).orEmpty(),
                            ),
                        )
                    }
                }
                Spacer(Modifier.height(Spacing.x2))
                Text(
                    stringResource(if (preview.scope == DigestScope.FULL_DETAIL) R.string.digest_preview_full_sends else R.string.digest_preview_totals_sends),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(Spacing.x1))
                Text(stringResource(R.string.digest_preview_never), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(Spacing.x1))
                Text(stringResource(R.string.digest_preview_legend), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(Modifier.widthIn(max = Spacing.maxContentWidth).padding(horizontal = Spacing.x2)) {
                preview.sections.forEach { section ->
                    Spacer(Modifier.height(Spacing.x1))
                    CollapsibleSection(section, startOpen = section.title != PreviewSectionKind.ENTRIES || section.rows.size <= OPEN_ENTRIES)
                }
            }
            Spacer(Modifier.height(Spacing.x2))
            SectionHeader(stringResource(R.string.digest_preview_section_headers), modifier = Modifier.padding(horizontal = Spacing.x1))
            Column(Modifier.widthIn(max = Spacing.maxContentWidth).padding(horizontal = Spacing.x2)) {
                headers.forEach { (name, value) -> KeyValueRow(name, value) }
                Text(stringResource(R.string.digest_preview_headers_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(Modifier.widthIn(max = Spacing.maxContentWidth).padding(horizontal = Spacing.x2, vertical = Spacing.x2)) {
                TextButton(onClick = { exact = !exact }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                    Text(stringResource(if (exact) R.string.digest_preview_hide_exact else R.string.digest_preview_show_exact))
                }
                if (exact) {
                    Text(stringResource(R.string.digest_preview_exact_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(Spacing.x1))
                    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                        Text(preview.body, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), modifier = Modifier.padding(Spacing.x1_5))
                    }
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            // widthIn before fillMaxWidth: the other way round, the full width wins and the bar runs past the content.
            Modifier.widthIn(max = Spacing.maxContentWidth).fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1).testTag(SEND_BAR_TAG),
            horizontalArrangement = Arrangement.spacedBy(Spacing.x1, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.heightIn(min = Spacing.touchTarget)) { Text(stringResource(R.string.digest_cancel)) }
            Button(onClick = onSend, enabled = key != null, modifier = Modifier.heightIn(min = Spacing.touchTarget)) { Text(stringResource(R.string.digest_send)) }
        }
    }
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text(stringResource(R.string.digest_preview_key_choose)) },
            text = {
                Column(Modifier.selectableGroup()) {
                    keys.forEach { k ->
                        ListItem(
                            headlineContent = { Text(k.name) },
                            supportingContent = { Text(k.hint, fontFamily = FontFamily.Monospace) },
                            leadingContent = { RadioButton(selected = k.id == preview.keyId, onClick = null) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.heightIn(min = Spacing.touchTarget).selectable(selected = k.id == preview.keyId, role = Role.RadioButton) {
                                choosing = false
                                onChooseKey(k.id)
                            },
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.digest_cancel)) } },
        )
    }
}

/** A section of the payload with its row count; a tap folds or unfolds it. Every row is the key and value exactly as sent. */
@Composable
private fun CollapsibleSection(section: PreviewSection, startOpen: Boolean) {
    var open by rememberSaveable(section.title) { mutableStateOf(startOpen) }
    val label = stringResource(section.title.label)
    Row(
        Modifier.fillMaxWidth().heightIn(min = Spacing.touchTarget).clickable(role = Role.Button) { open = !open },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$label (${section.rows.size})", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Text(
            stringResource(if (open) R.string.digest_preview_collapse else R.string.digest_preview_expand, label.lowercase()),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
    if (open) section.rows.forEach { row -> KeyValueRow(row.key, row.value) }
}

private val PreviewSectionKind.label: Int get() = when (this) {
    PreviewSectionKind.ABOUT -> R.string.digest_preview_section_about
    PreviewSectionKind.FIGURES -> R.string.digest_preview_section_figures
    PreviewSectionKind.HEADLINE -> R.string.digest_preview_section_headline
    PreviewSectionKind.ENTRIES -> R.string.digest_preview_section_entries
    PreviewSectionKind.RECURRING -> R.string.digest_preview_section_recurring
    PreviewSectionKind.GAPS -> R.string.digest_preview_section_gaps
    PreviewSectionKind.BALANCES -> R.string.digest_preview_section_balances
    PreviewSectionKind.OTHER -> R.string.digest_preview_section_other
}

@Composable
private fun Fact(label: String, value: String) {
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

/** One key and its value, both exactly as sent, read out together. Wraps rather than clips at large text sizes. */
@Composable
private fun KeyValueRow(key: String, value: String) {
    val spoken = "$key: $value"
    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.half).semantics(mergeDescendants = true) { contentDescription = spoken }) {
        Text(key, style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun SendingScreen(onStop: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(Spacing.x3).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator()
        Spacer(Modifier.height(Spacing.x2))
        Text(stringResource(R.string.digest_sending), style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(Spacing.x2))
        OutlinedButton(onClick = onStop, modifier = Modifier.heightIn(min = Spacing.touchTarget)) { Text(stringResource(R.string.digest_stop)) }
        Spacer(Modifier.height(Spacing.x1))
        Text(stringResource(R.string.digest_stop_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val NAIROBI: ZoneId = ZoneId.of("Africa/Nairobi")

/** "30 Nov 2026, 14:05", in Nairobi time, in the phone's own date style. */
private fun formatMade(ms: Long): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(Instant.ofEpochMilli(ms).atZone(NAIROBI))

private const val KEY_FIELD_MAX = 600
private const val NAME_FIELD_MAX = 40

/** Above this many entries the transactions section starts folded. */
private const val OPEN_ENTRIES = 20

/** Test tags: the preview's summary card, its key line and the Send bar, whose edges line up on every width. */
internal const val PREVIEW_SUMMARY_TAG = "digest_preview_summary"
internal const val PREVIEW_KEY_TAG = "digest_preview_key"
internal const val SEND_BAR_TAG = "digest_send_bar"

/** The activity this context belongs to, if any. */
private tailrec fun Context.findActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
