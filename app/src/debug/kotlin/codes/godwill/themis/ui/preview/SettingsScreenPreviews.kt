package codes.godwill.themis.ui.preview

import androidx.compose.runtime.Composable
import codes.godwill.themis.ui.model.BackupProblem
import codes.godwill.themis.ui.model.BackupStatusUi
import codes.godwill.themis.ui.model.QuietHoursUi
import codes.godwill.themis.ui.model.SettingsUi
import codes.godwill.themis.ui.screens.BackupPassphraseDialog
import codes.godwill.themis.ui.screens.RestorePassphraseDialog
import codes.godwill.themis.ui.screens.SettingsActions
import codes.godwill.themis.ui.screens.SettingsScreen

/* Previews only: the debug source set, never the release build. */

private val quiet = QuietHoursUi(enabled = true, startMinute = 22 * 60, endMinute = 7 * 60)

@ThemisScreenPreviews
@Composable
private fun SettingsAllowedPreview() = PreviewScreen {
    SettingsScreen(SettingsUi(notificationsAllowed = true, quietHours = quiet, weeklySummary = true), SettingsActions(), onBack = {})
}

@ThemisScreenPreviews
@Composable
private fun SettingsNotificationsOffPreview() = PreviewScreen {
    SettingsScreen(SettingsUi(notificationsAllowed = false, quietHours = quiet, weeklySummary = false), SettingsActions(), onBack = {})
}

@ThemisScreenPreviews
@Composable
private fun SettingsSavedPreview() = PreviewScreen {
    SettingsScreen(
        SettingsUi(notificationsAllowed = true, quietHours = quiet, weeklySummary = false, backup = BackupStatusUi.Saved(42, includesKey = true)),
        SettingsActions(),
        onBack = {},
    )
}

@ThemisScreenPreviews
@Composable
private fun SettingsRestoredPreview() = PreviewScreen {
    SettingsScreen(
        SettingsUi(notificationsAllowed = true, quietHours = quiet.copy(enabled = false), weeklySummary = false, backup = BackupStatusUi.Restored(40, 2, keyRestored = true)),
        SettingsActions(),
        onBack = {},
    )
}

@ThemisScreenPreviews
@Composable
private fun SettingsDifferentInstallPreview() = PreviewScreen {
    SettingsScreen(
        SettingsUi(notificationsAllowed = true, quietHours = quiet, weeklySummary = false, backup = BackupStatusUi.Failed(BackupProblem.DIFFERENT_INSTALL)),
        SettingsActions(),
        onBack = {},
    )
}

@ThemisScreenPreviews
@Composable
private fun SettingsRestoringPreview() = PreviewScreen {
    SettingsScreen(SettingsUi(notificationsAllowed = true, quietHours = quiet, weeklySummary = true, backup = BackupStatusUi.Restoring), SettingsActions(), onBack = {})
}

@ThemisPreviews
@Composable
private fun BackupPassphraseDialogPreview() = PreviewSurface {
    BackupPassphraseDialog(onConfirm = {}, onDismiss = {})
}

@ThemisPreviews
@Composable
private fun RestorePassphraseDialogPreview() = PreviewSurface {
    RestorePassphraseDialog(onConfirm = {}, onDismiss = {})
}
