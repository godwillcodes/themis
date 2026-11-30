package codes.godwill.themis.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import codes.godwill.themis.R
import codes.godwill.themis.ui.theme.ThemisIcons

/**
 * Android 13 and later, after the first scan: why Themis would like to post notifications, before
 * Android's own dialog. [onAllow] goes on to that dialog; [onNotNow] is remembered; [onDismiss]
 * (back, or a tap outside) answers nothing, so it is asked again on a later start. Drawn inside
 * the lock gate, so it never shows over the lock screen.
 */
@Composable
fun NotificationPermissionDialog(onAllow: () -> Unit, onNotNow: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(ThemisIcons.Message, contentDescription = null) },
        title = { Text(stringResource(R.string.notify_permission_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.notify_permission_body), style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = { TextButton(onClick = onAllow) { Text(stringResource(R.string.notify_permission_allow)) } },
        dismissButton = { TextButton(onClick = onNotNow) { Text(stringResource(R.string.notify_permission_not_now)) } },
    )
}
