package codes.godwill.themis.digest.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import codes.godwill.themis.digest.CostEstimate
import codes.godwill.themis.digest.DigestController
import codes.godwill.themis.digest.DigestFailure
import codes.godwill.themis.digest.DigestModel
import codes.godwill.themis.digest.DigestProblem
import codes.godwill.themis.digest.DigestStep
import codes.godwill.themis.digest.DigestUiState
import codes.godwill.themis.digest.PreviewSectionKind
import codes.godwill.themis.digest.StoredDigest
import codes.godwill.themis.digest.key.KeyEntryProblem
import codes.godwill.themis.digest.net.MessagesRequest
import codes.godwill.themis.ui.components.PageTopBar
import codes.godwill.themis.ui.components.SectionHeader
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons
import android.content.Context
import android.content.ContextWrapper
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** The row on the settings page that opens the digest. */
@Composable
fun DigestSettingsRow(keySaved: Boolean, onOpen: () -> Unit) {
    SectionHeader(stringResource(R.string.digest_settings_section), modifier = Modifier.padding(horizontal = Spacing.x1))
    ListItem(
        headlineContent = { Text(stringResource(R.string.digest_settings_row_title)) },
        supportingContent = {
            Text(stringResource(if (keySaved) R.string.digest_settings_row_body_key else R.string.digest_settings_row_body_no_key))
        },
        leadingContent = { Icon(ThemisIcons.Insights, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        trailingContent = { Icon(ThemisIcons.ChevronRight, contentDescription = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.heightIn(min = Spacing.touchTarget).clickable(role = Role.Button, onClick = onOpen),
    )
    Spacer(Modifier.height(Spacing.x2))
}

/**
 * The digest page: the latest digest, the key, the model, and the path to a new one. When it
 * leaves the screen for good (not a rotation or a fold), a preview left open is dropped, so a
 * stale one can never be sent on a later visit.
 */
@Composable
fun DigestPage(state: DigestUiState, controller: DigestController, onBack: () -> Unit) {
    val activity = LocalContext.current.findActivity()
    DisposableEffect(controller) {
        onDispose { if (activity?.isChangingConfigurations != true) controller.pageClosed() }
    }
    when (val step = state.step) {
        is DigestStep.Preview -> {
            BackHandler(onBack = controller::cancel)
            SendPreviewScreen(
                step,
                onNameBusinesses = controller::setNameBusinesses,
                onCancel = controller::cancel,
                // The one place a digest is sent: this button, naming the preview it sits on.
                onSend = { controller.send(step.id) },
            )
        }
        is DigestStep.Sending -> {
            BackHandler(onBack = controller::cancel)
            SendingScreen(onStop = controller::cancel)
        }
        else -> {
            BackHandler(onBack = onBack)
            DigestHome(state, controller, onBack)
        }
    }
}

@Composable
private fun DigestHome(state: DigestUiState, controller: DigestController, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageTopBar(stringResource(R.string.digest_title), onBack = onBack)
        Column(Modifier.widthIn(max = Spacing.maxContentWidth).padding(horizontal = Spacing.x2)) {
            Text(
                stringResource(R.string.digest_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(Spacing.x2))

            state.last?.let { LatestDigest(it, justMade = state.justMade, onClear = controller::clearDigest) }
                ?: EmptyDigest()
            Spacer(Modifier.height(Spacing.x2))

            when (val step = state.step) {
                is DigestStep.Failed -> FailureNotice(step.failure, onDismiss = controller::dismiss, onRetry = if (state.keySaved) controller::prepare else null)
                DigestStep.NothingToSend -> Notice(
                    title = stringResource(R.string.digest_nothing_title),
                    body = stringResource(R.string.digest_nothing_body),
                    warning = false,
                    action = stringResource(R.string.digest_ok),
                    onAction = controller::dismiss,
                )
                else -> Unit
            }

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
                    onClick = controller::prepare,
                    enabled = state.keySaved,
                    modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.touchTarget),
                ) { Text(stringResource(R.string.digest_prepare)) }
                if (!state.keySaved) {
                    Text(
                        stringResource(R.string.digest_prepare_needs_key),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = Spacing.half),
                    )
                }
            }
            Spacer(Modifier.height(Spacing.x3))
        }

        SectionHeader(stringResource(R.string.digest_key_section), modifier = Modifier.padding(horizontal = Spacing.x1))
        Column(Modifier.widthIn(max = Spacing.maxContentWidth)) {
            KeySection(state, controller)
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
private fun EmptyDigest() {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.x2)) {
            Text(stringResource(R.string.digest_empty_title), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(Spacing.half))
            Text(stringResource(R.string.digest_empty_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun LatestDigest(digest: StoredDigest, justMade: Boolean, onClear: () -> Unit) {
    var confirmClear by remember { mutableStateOf(false) }
    val announce = stringResource(R.string.digest_ready_announce)
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(Spacing.x2)) {
            // Stays until the next prepare or the page closing, and is read out when it appears.
            if (justMade) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                ) {
                    Icon(ThemisIcons.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(Spacing.x1))
                    Text(announce, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.height(Spacing.x1))
            }
            Text(stringResource(R.string.digest_latest_title), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.digest_made, formatMade(digest.madeAtMs), DigestModel.byId(digest.modelId).displayName),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(Spacing.x1_5))
            digest.observations.forEach { line ->
                Row(Modifier.padding(vertical = Spacing.half)) {
                    Text("•", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.width(Spacing.x2))
                    Text(line, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(Spacing.x1_5))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(Spacing.x1))
            val checks = if (digest.dropped == 0) {
                stringResource(R.string.digest_none_dropped)
            } else {
                pluralStringResource(R.plurals.digest_dropped, digest.dropped, digest.dropped)
            }
            Text(checks + " " + stringResource(R.string.digest_figures_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            digest.costMicroUsd?.let(CostEstimate::formatUsd)?.let { cost ->
                Text(stringResource(R.string.digest_cost, cost), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { confirmClear = true }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                    Text(stringResource(R.string.digest_clear))
                }
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.digest_clear_title)) },
            text = { Text(stringResource(R.string.digest_clear_body)) },
            confirmButton = { TextButton(onClick = { confirmClear = false; onClear() }) { Text(stringResource(R.string.digest_clear)) } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.digest_cancel)) } },
        )
    }
}

@Composable
private fun KeySection(state: DigestUiState, controller: DigestController) {
    var replacing by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    // A key saved (or removed) ends a replacement.
    LaunchedEffect(state.keyVersion) { replacing = false }
    if (state.keySaved && !replacing && !state.keySaving) {
        ListItem(
            headlineContent = { Text(stringResource(R.string.digest_key_saved_title)) },
            supportingContent = {
                Column {
                    Text(stringResource(R.string.digest_key_saved_body))
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.x1), modifier = Modifier.padding(top = Spacing.x1)) {
                        OutlinedButton(onClick = { replacing = true }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                            Text(stringResource(R.string.digest_key_replace))
                        }
                        TextButton(onClick = { confirmRemove = true }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                            Text(stringResource(R.string.digest_key_remove))
                        }
                    }
                }
            },
            leadingContent = { Icon(ThemisIcons.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    } else {
        KeyEntry(
            problem = state.keyProblem,
            saving = state.keySaving,
            onSave = controller::saveKey,
            onEdit = controller::clearKeyProblem,
            onCancel = if (replacing) ({ replacing = false; controller.clearKeyProblem() }) else null,
        )
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text(stringResource(R.string.digest_key_remove_title)) },
            text = { Text(stringResource(R.string.digest_key_remove_body)) },
            confirmButton = { TextButton(onClick = { confirmRemove = false; controller.removeKey() }) { Text(stringResource(R.string.digest_key_remove)) } },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.digest_cancel)) } },
        )
    }
}

/**
 * The key field. Always drawn as dots, on a password keyboard with no suggestions or learning,
 * held only in memory (never in saved state), and emptied as soon as it is saved.
 */
@Composable
private fun KeyEntry(problem: KeyEntryProblem?, saving: Boolean, onSave: (CharArray) -> Unit, onEdit: () -> Unit, onCancel: (() -> Unit)?) {
    var typed by remember { mutableStateOf("") }
    Column(Modifier.padding(horizontal = Spacing.x2)) {
        Text(stringResource(R.string.digest_key_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(Spacing.half))
        Text(stringResource(R.string.digest_key_clipboard), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                onClick = { onSave(typed.toCharArray()); typed = "" },
                enabled = typed.isNotBlank() && !saving,
                modifier = Modifier.heightIn(min = Spacing.touchTarget)
                    .semantics { if (saving) liveRegion = LiveRegionMode.Polite },
            ) { Text(stringResource(if (saving) R.string.digest_key_saving else R.string.digest_key_save)) }
            if (onCancel != null && !saving) {
                TextButton(onClick = { typed = ""; onCancel() }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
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
}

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
            Text(
                stringResource(note) + " " +
                    stringResource(R.string.digest_model_price, perMillion(model.inputMicroUsdPerMillion), perMillion(model.outputMicroUsdPerMillion)),
            )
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
private fun FailureNotice(failure: DigestFailure, onDismiss: () -> Unit, onRetry: (() -> Unit)?) {
    val retryable = failure !is DigestFailure.KeyUnreadable && failure != DigestFailure.Call(DigestProblem.KEY_REJECTED) &&
        failure !is DigestFailure.NotStored
    // After a timeout the first request may have been answered and charged, so OK comes first and
    // a new attempt is a deliberate second choice, through a fresh preview, never a silent resend.
    val retryFirst = failure != DigestFailure.Call(DigestProblem.TIMED_OUT)
    val retryLabel = stringResource(
        if (failure == DigestFailure.Call(DigestProblem.TIMED_OUT) || failure == DigestFailure.Stale) {
            R.string.digest_prepare_again
        } else {
            R.string.digest_try_again
        },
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

/**
 * "What will be sent": the exact request, readably, with where it goes, the model, its size and
 * rough price. Nothing is sent from here except by [onSend], the Send button.
 */
@Composable
internal fun SendPreviewScreen(
    preview: DigestStep.Preview,
    onNameBusinesses: (Boolean) -> Unit,
    onCancel: () -> Unit,
    onSend: () -> Unit,
) {
    var exact by remember(preview.id) { mutableStateOf(false) }
    val headers = remember(preview.id) { MessagesRequest.shownHeaders(preview.body.toByteArray(Charsets.UTF_8).size) }
    val numbers = NumberFormat.getIntegerInstance()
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
            }
            ListItem(
                headlineContent = { Text(stringResource(R.string.digest_preview_names_title)) },
                supportingContent = { Text(stringResource(R.string.digest_preview_names_body)) },
                trailingContent = { Switch(checked = preview.nameBusinesses, onCheckedChange = null) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier
                    .widthIn(max = Spacing.maxContentWidth)
                    .padding(top = Spacing.x1)
                    .toggleable(value = preview.nameBusinesses, role = Role.Switch, onValueChange = onNameBusinesses),
            )
            Column(Modifier.widthIn(max = Spacing.maxContentWidth).padding(horizontal = Spacing.x2)) {
                Text(stringResource(R.string.digest_preview_never), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(Spacing.x1))
                Text(stringResource(R.string.digest_preview_legend), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            preview.sections.forEach { section ->
                Spacer(Modifier.height(Spacing.x2))
                SectionHeader(stringResource(section.title.label), modifier = Modifier.padding(horizontal = Spacing.x1))
                Column(Modifier.widthIn(max = Spacing.maxContentWidth).padding(horizontal = Spacing.x2)) {
                    section.rows.forEach { row -> KeyValueRow(row.key, row.value) }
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
                        Text(
                            preview.body,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.padding(Spacing.x1_5),
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            // widthIn before fillMaxWidth: the other way round, the full width wins and the bar runs past the content.
            Modifier.widthIn(max = Spacing.maxContentWidth).fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1)
                .testTag(SEND_BAR_TAG),
            horizontalArrangement = Arrangement.spacedBy(Spacing.x1, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.heightIn(min = Spacing.touchTarget)) { Text(stringResource(R.string.digest_cancel)) }
            Button(onClick = onSend, modifier = Modifier.heightIn(min = Spacing.touchTarget)) { Text(stringResource(R.string.digest_send)) }
        }
    }
}

private val PreviewSectionKind.label: Int get() = when (this) {
    PreviewSectionKind.ABOUT -> R.string.digest_preview_section_about
    PreviewSectionKind.FIGURES -> R.string.digest_preview_section_figures
    PreviewSectionKind.HEADLINE -> R.string.digest_preview_section_headline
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

/** Test tags: the preview's summary card and the Send bar, whose edges line up on every width. */
internal const val PREVIEW_SUMMARY_TAG = "digest_preview_summary"
internal const val SEND_BAR_TAG = "digest_send_bar"

/** The activity this context belongs to, if any. */
private tailrec fun Context.findActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
