package codes.godwill.themis.ui.screens

import android.content.res.Resources
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.components.AppearanceSection
import codes.godwill.themis.ui.theme.Skin
import codes.godwill.themis.ui.theme.ThemeMode
import codes.godwill.themis.ui.components.PageTopBar
import codes.godwill.themis.ui.components.SectionHeader
import codes.godwill.themis.lock.LockDelay
import codes.godwill.themis.ui.model.BackupStatusUi
import codes.godwill.themis.ui.model.LockSettingsUi
import codes.godwill.themis.ui.model.MessageReadingUi
import codes.godwill.themis.ui.model.PassphraseRules
import codes.godwill.themis.ui.model.PassphraseStrength
import codes.godwill.themis.ui.model.QuietHoursUi
import codes.godwill.themis.ui.model.SettingsUi
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * What the settings page can ask for. The passphrases are handed over as arrays, which the
 * receiver zeroes once used. That shortens the life of this copy only: the text field held the
 * passphrase as immutable strings, which cannot be cleared and stay in memory until collected.
 */
class SettingsActions(
    val onAllowNotifications: () -> Unit = {},
    val onQuietHours: (QuietHoursUi) -> Unit = {},
    val onWeeklySummary: (Boolean) -> Unit = {},
    /** The passphrase is chosen; the system's "save as" picker comes next. */
    val onBackup: (CharArray) -> Unit = {},
    /** Opens the system's file picker for a backup to restore. */
    val onChooseRestore: () -> Unit = {},
    val onRestore: (CharArray) -> Unit = {},
    val onCancelRestore: () -> Unit = {},
    val onDismissStatus: () -> Unit = {},
    /** Turns the app lock on or off. */
    val onAppLock: (Boolean) -> Unit = {},
    val onLockDelay: (LockDelay) -> Unit = {},
    /** Android's security settings, where a screen lock is set. */
    val onOpenSecuritySettings: () -> Unit = {},
    /** Renames the owner's own category (by ID). */
    val onRenameCategory: (id: String, name: String) -> Unit = { _, _ -> },
    /** Deletes the owner's own category (by ID), moving its labels to [moveTo] or, when null, leaving them unlabelled. */
    val onDeleteCategory: (id: String, moveTo: String?) -> Unit = { _, _ -> },
    /** Light, dark or follow the phone. Applied at once. */
    val onThemeMode: (ThemeMode) -> Unit = {},
    /** The skin. Applied at once. */
    val onSkin: (Skin) -> Unit = {},
    /** "Match my wallpaper" (dynamic colour) on or off. */
    val onMatchWallpaper: (Boolean) -> Unit = {},
)

/**
 * Settings: whether the app may ask "what was this for?", quiet hours, the weekly summary, the
 * app lock, how messages are being read, and the label backup. One column at every width, capped
 * at a readable measure.
 */
@Composable
fun SettingsScreen(
    state: SettingsUi,
    actions: SettingsActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** Opens "Message reading", the parser health page. */
    onOpenMessageReading: () -> Unit = {},
    contentPadding: PaddingValues = PaddingValues(),
    /** The connected build's AI digest row; nothing in the offline build. */
    digestEntry: @Composable () -> Unit = {},
) {
    var backupDialog by rememberSaveable { mutableStateOf(false) }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding)) {
        PageTopBar(stringResource(R.string.settings_title), onBack = onBack)
        Column(Modifier.widthIn(max = Spacing.maxContentWidth)) {
            state.appearance?.let { appearance ->
                SectionHeader(stringResource(R.string.appearance_title), modifier = Modifier.padding(horizontal = Spacing.x1))
                AppearanceSection(appearance, actions.onThemeMode, actions.onSkin, actions.onMatchWallpaper)
                Spacer(Modifier.height(Spacing.x2))
            }
            if (state.quietHours != null || state.weeklySummary != null) {
                SectionHeader(stringResource(R.string.settings_section_notifications), modifier = Modifier.padding(horizontal = Spacing.x1))
                NotificationStatus(state.notificationsAllowed, actions.onAllowNotifications)
                state.quietHours?.let { QuietHoursRows(it, actions.onQuietHours) }
                state.weeklySummary?.let { on -> WeeklyRow(on, state.notificationsAllowed, actions.onWeeklySummary) }
                Spacer(Modifier.height(Spacing.x2))
            }

            state.lock?.let { lock ->
                SectionHeader(stringResource(R.string.settings_section_lock), modifier = Modifier.padding(horizontal = Spacing.x1))
                LockRows(lock, actions)
                Spacer(Modifier.height(Spacing.x2))
            }

            state.messageReading?.let { reading ->
                SectionHeader(stringResource(R.string.settings_section_reading), modifier = Modifier.padding(horizontal = Spacing.x1))
                MessageReadingRow(reading, onOpenMessageReading)
                Spacer(Modifier.height(Spacing.x2))
            }

            state.ownCategories?.let { own ->
                OwnCategoriesSection(own, actions.onRenameCategory, actions.onDeleteCategory)
                Spacer(Modifier.height(Spacing.x2))
            }

            digestEntry()

            SectionHeader(stringResource(R.string.settings_section_backup), modifier = Modifier.padding(horizontal = Spacing.x1))
            Text(
                stringResource(R.string.settings_backup_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1),
            )
            BackupStatus(state.backup, actions.onDismissStatus)
            ActionRow(
                ThemisIcons.Backup,
                stringResource(R.string.settings_backup_action),
                stringResource(R.string.settings_backup_action_body),
                enabled = !state.backup.busy,
            ) { backupDialog = true }
            ActionRow(
                ThemisIcons.Restore,
                stringResource(R.string.settings_restore_action),
                stringResource(R.string.settings_restore_action_body),
                enabled = !state.backup.busy,
                onClick = actions.onChooseRestore,
            )
            Spacer(Modifier.height(Spacing.x3))
        }
    }
    if (backupDialog) {
        BackupPassphraseDialog(
            onConfirm = { passphrase -> backupDialog = false; actions.onBackup(passphrase) },
            onDismiss = { backupDialog = false },
        )
    }
    if (state.restoreAwaitingPassphrase) {
        RestorePassphraseDialog(onConfirm = actions.onRestore, onDismiss = actions.onCancelRestore)
    }
}

@Composable
private fun NotificationStatus(allowed: Boolean, onAllow: () -> Unit) {
    val tone = if (allowed) MaterialTheme.colorScheme.primary else Themis.semantic.warning.fg
    ListItem(
        headlineContent = {
            Text(stringResource(if (allowed) R.string.settings_notifications_on_title else R.string.settings_notifications_off_title))
        },
        supportingContent = {
            Column {
                Text(stringResource(if (allowed) R.string.settings_notifications_on_body else R.string.settings_notifications_off_body))
                if (!allowed) {
                    Spacer(Modifier.height(Spacing.x1))
                    FilledTonalButton(onClick = onAllow, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                        Text(stringResource(R.string.settings_notifications_allow))
                    }
                }
            }
        },
        leadingContent = { Icon(ThemisIcons.Bell, contentDescription = null, tint = tone) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuietHoursRows(quiet: QuietHoursUi, onChange: (QuietHoursUi) -> Unit) {
    SwitchRow(
        stringResource(R.string.settings_quiet_title),
        stringResource(R.string.settings_quiet_body),
        checked = quiet.enabled,
    ) { onChange(quiet.copy(enabled = it)) }
    if (!quiet.enabled) return
    // Which end is being changed: "from" or "until". Saved, so the dialog survives a fold.
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    Row(Modifier.fillMaxWidth().padding(start = Spacing.x6, end = Spacing.x2), horizontalArrangement = Arrangement.spacedBy(Spacing.x1)) {
        TimeChip(stringResource(R.string.settings_quiet_from), quiet.startMinute, R.string.settings_quiet_from_spoken, Modifier.weight(1f)) { picking = FROM }
        TimeChip(stringResource(R.string.settings_quiet_until), quiet.endMinute, R.string.settings_quiet_until_spoken, Modifier.weight(1f)) { picking = UNTIL }
    }
    if (quiet.startMinute == quiet.endMinute) {
        Text(
            stringResource(R.string.settings_quiet_same),
            style = MaterialTheme.typography.bodySmall,
            color = Themis.semantic.warning.fg,
            modifier = Modifier.padding(start = Spacing.x6, end = Spacing.x2, top = Spacing.half),
        )
    }
    picking?.let { which ->
        val minute = if (which == FROM) quiet.startMinute else quiet.endMinute
        val state = rememberTimePickerState(minute / 60, minute % 60, is24Hour = android.text.format.DateFormat.is24HourFormat(LocalContext.current))
        AlertDialog(
            onDismissRequest = { picking = null },
            title = { Text(stringResource(if (which == FROM) R.string.settings_time_pick_from else R.string.settings_time_pick_until)) },
            text = { TimePicker(state) },
            confirmButton = {
                TextButton(onClick = {
                    val chosen = state.hour * 60 + state.minute
                    picking = null
                    onChange(if (which == FROM) quiet.copy(startMinute = chosen) else quiet.copy(endMinute = chosen))
                }) { Text(stringResource(R.string.settings_time_ok)) }
            },
            dismissButton = { TextButton(onClick = { picking = null }) { Text(stringResource(R.string.settings_cancel)) } },
        )
    }
}

@Composable
private fun TimeChip(label: String, minute: Int, spoken: Int, modifier: Modifier, onClick: () -> Unit) {
    val time = formatMinute(minute)
    val description = stringResource(spoken, time)
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.heightIn(min = 64.dp).semantics { contentDescription = description },
    ) {
        Column(Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(time, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun LockRows(lock: LockSettingsUi, actions: SettingsActions) {
    SwitchRow(stringResource(R.string.settings_lock_title), stringResource(R.string.settings_lock_body), checked = lock.enabled, onChange = actions.onAppLock)
    if (!lock.enabled) return
    if (!lock.phoneHasScreenLock) {
        val warning = Themis.semantic.warning
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = warning.container,
            contentColor = warning.onContainer,
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1),
        ) {
            Column(Modifier.padding(Spacing.x2)) {
                StatusHeadline(ThemisIcons.Warning, stringResource(R.string.settings_lock_no_screen_lock_title))
                Text(stringResource(R.string.settings_lock_no_screen_lock_body), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(Spacing.x1))
                FilledTonalButton(onClick = actions.onOpenSecuritySettings, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                    Text(stringResource(R.string.settings_lock_open_security))
                }
            }
        }
        return
    }
    Text(
        stringResource(R.string.settings_lock_after),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = Spacing.x6 + Spacing.x2, end = Spacing.x2, top = Spacing.x1).semantics { heading() },
    )
    Column(Modifier.selectableGroup()) {
        LockDelay.entries.forEach { delay ->
            val selected = delay == lock.delay
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = Spacing.touchTarget)
                    .selectable(selected = selected, role = Role.RadioButton, onClick = { actions.onLockDelay(delay) })
                    .padding(start = Spacing.x6, end = Spacing.x2),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = selected, onClick = null)
                Spacer(Modifier.width(Spacing.x2))
                Text(stringResource(lockDelayLabel(delay)), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = Spacing.x1))
            }
        }
    }
}

/** "Any time, as soon as you leave", "1 minute or more", "5 minutes or more". */
internal fun lockDelayLabel(delay: LockDelay): Int = when (delay) {
    LockDelay.IMMEDIATELY -> R.string.settings_lock_immediately
    LockDelay.ONE_MINUTE -> R.string.settings_lock_one_minute
    LockDelay.FIVE_MINUTES -> R.string.settings_lock_five_minutes
}

/** The settings row's line: senders that need a look first; never "read normally" while a sender has sent nothing. */
internal fun readingSummary(reading: MessageReadingUi, res: Resources): String = when {
    reading.warnings > 0 -> res.getQuantityString(R.plurals.settings_reading_warnings, reading.warnings, reading.warnings)
    reading.withoutMessages > 0 -> res.getQuantityString(R.plurals.settings_reading_some_empty, reading.withoutMessages, reading.withoutMessages)
    else -> res.getString(R.string.settings_reading_ok)
}

@Composable
private fun MessageReadingRow(reading: MessageReadingUi, onOpen: () -> Unit) {
    val warn = reading.warnings > 0
    ListItem(
        headlineContent = { Text(stringResource(R.string.reading_title)) },
        supportingContent = {
            Text(
                readingSummary(reading, LocalContext.current.resources),
                color = if (warn) Themis.semantic.warning.fg else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        leadingContent = {
            Icon(
                if (warn) ThemisIcons.Warning else ThemisIcons.Message,
                contentDescription = null,
                tint = if (warn) Themis.semantic.warning.fg else MaterialTheme.colorScheme.primary,
            )
        },
        trailingContent = { Icon(ThemisIcons.ChevronRight, contentDescription = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.heightIn(min = Spacing.touchTarget).clickable(role = Role.Button, onClick = onOpen),
    )
}

@Composable
private fun WeeklyRow(on: Boolean, notificationsAllowed: Boolean, onChange: (Boolean) -> Unit) {
    val body = stringResource(R.string.settings_weekly_body) +
        if (on && !notificationsAllowed) "\n" + stringResource(R.string.settings_weekly_needs_notifications) else ""
    SwitchRow(stringResource(R.string.settings_weekly_title), body, checked = on, onChange = onChange)
}

@Composable
private fun SwitchRow(title: String, body: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(body) },
        leadingContent = { Spacer(Modifier.width(24.dp)) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
    )
}

@Composable
private fun ActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    body: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(body) },
        leadingContent = { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.heightIn(min = Spacing.touchTarget).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    )
}

/** Where the last backup or restore stands, read out when it changes. Nothing while idle. */
@Composable
private fun BackupStatus(status: BackupStatusUi, onDismiss: () -> Unit) {
    if (status == BackupStatusUi.Idle) return
    val warning = Themis.semantic.warning
    val failed = status is BackupStatusUi.Failed
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (failed) warning.container else MaterialTheme.colorScheme.secondaryContainer,
        contentColor = if (failed) warning.onContainer else MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.x2, vertical = Spacing.x1)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    ) {
        Column(Modifier.padding(Spacing.x2)) {
            when (status) {
                BackupStatusUi.Saving, BackupStatusUi.Restoring -> {
                    Text(
                        stringResource(if (status == BackupStatusUi.Saving) R.string.settings_backup_saving else R.string.settings_backup_restoring),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Spacer(Modifier.height(Spacing.x1))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                is BackupStatusUi.Saved -> {
                    StatusHeadline(ThemisIcons.Check, pluralStringResource(R.plurals.settings_backup_saved, status.rows, status.rows))
                    Text(
                        stringResource(if (status.includesKey) R.string.settings_backup_saved_key else R.string.settings_backup_saved_no_key),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                is BackupStatusUi.Restored -> {
                    StatusHeadline(ThemisIcons.Check, pluralStringResource(R.plurals.settings_restored, status.added, status.added))
                    val more = buildList {
                        if (status.alreadyPresent > 0) add(pluralStringResource(R.plurals.settings_restored_present, status.alreadyPresent, status.alreadyPresent))
                        if (status.keyRestored) add(stringResource(R.string.settings_restored_key))
                    }
                    if (more.isNotEmpty()) Text(more.joinToString(" "), style = MaterialTheme.typography.bodyMedium)
                }
                is BackupStatusUi.Failed -> {
                    StatusHeadline(ThemisIcons.Warning, stringResource(status.problem.title))
                    Text(stringResource(status.problem.body), style = MaterialTheme.typography.bodyMedium)
                }
                BackupStatusUi.Idle -> Unit
            }
            if (!status.busy) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                        Text(stringResource(R.string.settings_status_dismiss))
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusHeadline(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = Spacing.half)) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(Spacing.x1))
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

/**
 * Asks for the backup's passphrase twice, with a strength hint, and warns that it cannot be
 * recovered. The text is kept in memory only (never in saved state) and handed over as an array.
 * Compose holds it as immutable strings, so it is not wiped from memory; it is only kept out of
 * the saved-state Bundle and out of anything written to disk.
 */
@Composable
fun BackupPassphraseDialog(onConfirm: (CharArray) -> Unit, onDismiss: () -> Unit) {
    var passphrase by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var shown by remember { mutableStateOf(false) }
    val strength = PassphraseRules.strength(passphrase)
    val mismatch = again.isNotEmpty() && again != passphrase
    val canSave = PassphraseRules.canSave(passphrase, again)
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(ThemisIcons.Lock, contentDescription = null) },
        title = { Text(stringResource(R.string.backup_dialog_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.backup_dialog_body), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(Spacing.x2))
                PassphraseField(passphrase, { passphrase = it }, stringResource(R.string.backup_dialog_passphrase), shown, ImeAction.Next) {
                    StrengthHint(strength, empty = passphrase.isEmpty())
                }
                Spacer(Modifier.height(Spacing.x1))
                PassphraseField(again, { again = it }, stringResource(R.string.backup_dialog_again), shown, ImeAction.Done, isError = mismatch) {
                    if (mismatch) Text(stringResource(R.string.backup_dialog_mismatch))
                }
                TextButton(onClick = { shown = !shown }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                    Text(stringResource(if (shown) R.string.backup_dialog_hide else R.string.backup_dialog_show))
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(passphrase.toCharArray()); passphrase = ""; again = "" }, enabled = canSave) {
                Text(stringResource(R.string.backup_dialog_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_cancel)) } },
    )
}

/** Asks for the passphrase of the backup being restored. */
@Composable
fun RestorePassphraseDialog(onConfirm: (CharArray) -> Unit, onDismiss: () -> Unit) {
    var passphrase by remember { mutableStateOf("") }
    var shown by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(ThemisIcons.Lock, contentDescription = null) },
        title = { Text(stringResource(R.string.restore_dialog_title)) },
        text = {
            Column {
                Text(stringResource(R.string.restore_dialog_body), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(Spacing.x2))
                PassphraseField(passphrase, { passphrase = it }, stringResource(R.string.backup_dialog_passphrase), shown, ImeAction.Done) {}
                TextButton(onClick = { shown = !shown }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                    Text(stringResource(if (shown) R.string.backup_dialog_hide else R.string.backup_dialog_show))
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(passphrase.toCharArray()); passphrase = "" }, enabled = passphrase.isNotEmpty()) {
                Text(stringResource(R.string.restore_dialog_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_cancel)) } },
    )
}

@Composable
private fun PassphraseField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    shown: Boolean,
    imeAction: ImeAction,
    isError: Boolean = false,
    supporting: @Composable () -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.take(PASSPHRASE_MAX)) },
        label = { Text(label) },
        singleLine = true,
        isError = isError,
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = passphraseKeyboardOptions(shown, imeAction),
        supportingText = supporting,
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * The keyboard for a passphrase, the same whether it is shown or hidden: showing it changes only
 * how it is drawn. A password keyboard keeps it out of the keyboard's suggestions and learned
 * words, and autocorrect is off so it is never changed as it is typed.
 */
@Suppress("UNUSED_PARAMETER")
internal fun passphraseKeyboardOptions(shown: Boolean, imeAction: ImeAction): KeyboardOptions = KeyboardOptions(
    capitalization = KeyboardCapitalization.None,
    autoCorrectEnabled = false,
    keyboardType = KeyboardType.Password,
    imeAction = imeAction,
)

@Composable
private fun StrengthHint(strength: PassphraseStrength, empty: Boolean) {
    if (empty) {
        Text(stringResource(R.string.backup_dialog_hint))
        return
    }
    val color = when (strength) {
        PassphraseStrength.TOO_SHORT, PassphraseStrength.WEAK -> Themis.semantic.warning.fg
        PassphraseStrength.FAIR -> MaterialTheme.colorScheme.onSurfaceVariant
        PassphraseStrength.STRONG -> MaterialTheme.colorScheme.primary
    }
    val text = if (strength == PassphraseStrength.TOO_SHORT) {
        stringResource(strength.label, PassphraseRules.MIN_LENGTH)
    } else {
        stringResource(strength.label)
    }
    Text(text, color = color, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

/** "22:00", or "10:00 PM", as the phone's locale writes times. */
private fun formatMinute(minute: Int): String =
    LocalTime.of(minute / 60, minute % 60).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

private const val FROM = "from"
private const val UNTIL = "until"
private const val PASSPHRASE_MAX = 200
