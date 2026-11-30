package codes.godwill.themis.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import codes.godwill.themis.R
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.TimeFormat
import codes.godwill.themis.ui.model.Flow
import codes.godwill.themis.ui.model.GapReasonUi
import codes.godwill.themis.ui.model.ReviewItemUi
import codes.godwill.themis.ui.model.MessagePreviewUi
import codes.godwill.themis.ui.theme.Spacing
import java.time.LocalDate

/** "Why does this balance not add up?" One tap answers; the amount stays in the unexplained line. */
@Composable
fun GapReasonDialog(onReason: (GapReasonUi) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.gap_reason_title)) },
        text = {
            Column {
                Text(stringResource(R.string.gap_reason_body), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(Spacing.x1))
                GapReasonUi.entries.forEach { reason ->
                    Text(
                        stringResource(reason.label),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = Spacing.touchTarget)
                            .clickable(role = Role.Button) { onReason(reason) }
                            .padding(vertical = Spacing.x1_5),
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}

/**
 * "Which of these is the transfer?" for a group where several entries could pair. Lists every
 * money-out and money-in pair in the group, each side with its day and time (candidates are often
 * days apart); one tap confirms that pair.
 */
@Composable
fun ChooseTransferDialog(item: ReviewItemUi, today: LocalDate, onChoose: (out: String, into: String) -> Unit, onDismiss: () -> Unit) {
    val outs = item.entries.filter { it.flow == Flow.OUT }
    val ins = item.entries.filter { it.flow == Flow.IN }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.choose_transfer_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.choose_transfer_body), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(Spacing.x1))
                for (o in outs) for (i in ins) {
                    val label = stringResource(
                        R.string.choose_transfer_pair,
                        MoneyFormat.format(o.amount),
                        stringResource(o.account.label),
                        TimeFormat.dayTime(o.occurredAtMs, today),
                        stringResource(i.account.label),
                        TimeFormat.dayTime(i.occurredAtMs, today),
                    )
                    Text(
                        label,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = Spacing.touchTarget)
                            .clickable(role = Role.Button) { onChoose(o.key, i.key) }
                            .padding(vertical = Spacing.x1_5),
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}

/** A message's text, read live from the inbox. Shown, never stored. */
@Composable
fun MessagePreviewDialog(state: MessagePreviewUi, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.message_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                when (state) {
                    MessagePreviewUi.Loading -> Text(stringResource(R.string.message_loading))
                    is MessagePreviewUi.Found -> {
                        state.texts.forEachIndexed { i, text ->
                            if (i > 0) HorizontalDivider(Modifier.padding(vertical = Spacing.x1_5))
                            Text(text, style = MaterialTheme.typography.bodyLarge)
                        }
                        Spacer(Modifier.height(Spacing.x2))
                        Text(
                            stringResource(R.string.message_not_stored),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    MessagePreviewUi.Gone -> Text(stringResource(R.string.message_gone))
                    MessagePreviewUi.NoPermission -> Text(stringResource(R.string.message_no_permission))
                    MessagePreviewUi.Unavailable -> Text(stringResource(R.string.message_unavailable))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_close)) } },
    )
}
