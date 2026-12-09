package codes.godwill.themis.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.chat.UndoNotice
import codes.godwill.themis.chat.UndoRefusal
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import codes.godwill.themis.core.chat.ActionKind
import codes.godwill.themis.core.chat.ChatAction
import codes.godwill.themis.ui.theme.Skin
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons

/**
 * What the chat changed while answering, one line each, newest last: a tick, what was done in
 * plain words, and Undo. An undone line stays, struck through, so the record is complete. Shown
 * under the answer (or under the problem when the answer failed after changing things), and live
 * under the working card while the changes happen.
 */
@Composable
internal fun ActionLog(actions: List<ChatAction>, onUndo: ((ChatAction) -> Unit)?, notice: UndoNotice? = null) {
    if (actions.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val t = Themis.tokens
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(t.shapes.tile))
            .background(scheme.surfaceContainerLow)
            .padding(start = Spacing.x1_5, end = Spacing.half, top = Spacing.x1, bottom = Spacing.half),
    ) {
        Text(
            stringResource(R.string.ai_actions_heading),
            style = MaterialTheme.typography.labelMedium,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
            actions.forEach { a ->
                ActionRow(a, onUndo)
                if (notice != null && notice.actionId == a.id && !a.undone) UndoRefused(notice.reason)
            }
        }
    }
}

@Composable
private fun ActionRow(action: ChatAction, onUndo: ((ChatAction) -> Unit)?) {
    val scheme = MaterialTheme.colorScheme
    val text = actionText(action)
    val accent = if (Themis.tokens.skin == Skin.INK) scheme.onSurface else scheme.primary
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(20.dp).clip(CircleShape).background(if (action.undone) scheme.surfaceContainerHighest else accent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(ThemisIcons.Check, contentDescription = null, tint = if (action.undone) scheme.onSurfaceVariant else accent, modifier = Modifier.size(14.dp))
        }
        Spacer(Modifier.width(Spacing.x1_5))
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (action.undone) scheme.onSurfaceVariant else scheme.onSurface,
            textDecoration = if (action.undone) TextDecoration.LineThrough else null,
            modifier = Modifier.weight(1f).padding(vertical = Spacing.x1),
        )
        when {
            action.undone -> Text(
                stringResource(R.string.ai_action_undone),
                style = MaterialTheme.typography.labelLarge,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.x1_5),
            )
            onUndo != null -> {
                val spoken = stringResource(R.string.ai_action_undo_spoken, text)
                TextButton(onClick = { onUndo(action) }, modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = spoken }) {
                    Text(stringResource(R.string.ai_action_undo), style = MaterialTheme.typography.labelLarge)
                }
            }
            else -> Spacer(Modifier.width(Spacing.x1))
        }
    }
}

/** Why an Undo did nothing, under its line, read out as it appears. */
@Composable
private fun UndoRefused(reason: UndoRefusal) {
    Text(
        stringResource(if (reason == UndoRefusal.NEWER_CHANGE) R.string.chat_undo_newer_first else R.string.chat_undo_failed),
        style = MaterialTheme.typography.bodySmall,
        color = Themis.tokens.semantic.warning.fg,
        modifier = Modifier.padding(start = 20.dp + Spacing.x1_5, end = Spacing.x1, bottom = Spacing.x1).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** "Labelled 12 payments as Ride-hailing": what one change did, in the owner's words. */
@Composable
internal fun actionText(a: ChatAction): String {
    val subject = a.subject.orEmpty()
    return when (a.kind) {
        ActionKind.LABEL -> pluralStringResource(R.plurals.ai_action_label, a.count, a.count, subject)
        ActionKind.RIDE -> pluralStringResource(R.plurals.ai_action_ride, a.count, a.count)
        ActionKind.RULE -> pluralStringResource(R.plurals.ai_action_rule, a.count, a.count, subject)
        ActionKind.CREATE_CATEGORY -> stringResource(R.string.ai_action_create, subject)
        ActionKind.NOTE -> stringResource(R.string.ai_action_note)
        ActionKind.TRANSFER -> pluralStringResource(R.plurals.ai_action_transfer, a.count, a.count)
        ActionKind.NOT_TRANSFER -> pluralStringResource(R.plurals.ai_action_not_transfer, a.count, a.count)
        ActionKind.BALANCE -> stringResource(R.string.ai_action_balance, subject)
        ActionKind.RENAME -> if (a.subject == null) stringResource(R.string.ai_action_rename_clear) else stringResource(R.string.ai_action_rename, subject)
        ActionKind.DISMISS -> stringResource(R.string.ai_action_dismiss)
    }
}
