package codes.godwill.themis.chat.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.chat.ChatController
import codes.godwill.themis.chat.EntryLine
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.chat.ChatFigure
import codes.godwill.themis.core.chat.ChatValue
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.digest.DigestModel
import codes.godwill.themis.digest.key.AiKeyList
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.format.displayName
import codes.godwill.themis.ui.model.Flow
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.NUMERIC_FEATURES
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons

/**
 * A sheet drawn inside the page (not a separate window), so it sits under the app's screen
 * protection like everything else and shows in screenshot tests. A tap on the scrim or Back closes it.
 */
@Composable
internal fun ChatSheet(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    BackHandler(onBack = onDismiss)
    val t = Themis.tokens
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = if (t.dark) 0.6f else 0.38f))
                .clickable(interactionSource = remember(), indication = null, onClickLabel = stringResource(R.string.chat_close), onClick = onDismiss),
        )
        Surface(
            shape = RoundedCornerShape(topStart = t.shapes.hero, topEnd = t.shapes.hero),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 2.dp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = Spacing.maxContentWidth)
                .fillMaxWidth()
                .heightIn(max = maxHeight * 0.92f)
                .semantics { paneTitle = title },
        ) {
            Column(Modifier.navigationBarsPadding()) {
                Box(Modifier.fillMaxWidth().padding(top = Spacing.x1), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(width = 36.dp, height = 4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outlineVariant))
                }
                Row(Modifier.fillMaxWidth().padding(start = Spacing.x3, end = Spacing.x1, top = Spacing.x1), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
                    IconButton(onClick = onDismiss) { Icon(ThemisIcons.Close, contentDescription = stringResource(R.string.chat_close)) }
                }
                Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Spacing.x3).padding(bottom = Spacing.x3)) { content() }
            }
        }
    }
}

@Composable
private fun remember(): MutableInteractionSource = androidx.compose.runtime.remember { MutableInteractionSource() }

// ---- Consent ---------------------------------------------------------------------------------------------

/**
 * Shown the first time the owner presses Send, before anything leaves the phone: what goes, what
 * never does, and what it costs. Agreeing sends the question they wrote; nothing else does.
 */
@Composable
internal fun ConsentSheet(scope: DigestScope, model: DigestModel, onAgree: () -> Unit, onDecline: () -> Unit) {
    val full = scope == DigestScope.FULL_DETAIL
    ChatSheet(stringResource(R.string.chat_consent_title), onDismiss = onDecline) {
        Text(stringResource(R.string.chat_consent_body), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(Spacing.x2))
        ConsentGroup(
            ChatIcons.Outgoing,
            stringResource(R.string.chat_consent_goes),
            if (full) {
                listOf(stringResource(R.string.ai_consent_goes_question), stringResource(R.string.ai_consent_goes_full))
            } else {
                listOf(stringResource(R.string.ai_consent_question_totals), stringResource(R.string.chat_consent_goes_totals))
            },
        )
        if (full) {
            Spacer(Modifier.height(Spacing.x1_5))
            ConsentGroup(ChatIcons.Spark, null, listOf(stringResource(R.string.ai_consent_changes), stringResource(R.string.ai_consent_coach)))
        }
        Spacer(Modifier.height(Spacing.x1_5))
        ConsentGroup(
            ChatIcons.Shield,
            stringResource(R.string.chat_consent_stays),
            if (full) {
                listOf(stringResource(R.string.ai_consent_stays_full))
            } else {
                listOf(stringResource(R.string.chat_consent_stays_ids), stringResource(R.string.chat_consent_stays_key))
            },
        )
        Spacer(Modifier.height(Spacing.x1_5))
        val cost = usd(ChatController.typicalAnswerMicroUsd(model, scope)) ?: "$0.0001"
        ConsentGroup(ChatIcons.Coin, null, listOf(stringResource(R.string.chat_consent_cost, cost, model.displayName)))
        Spacer(Modifier.height(Spacing.x3))
        Button(onClick = onAgree, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.chat_consent_agree)) }
        Spacer(Modifier.height(Spacing.x1))
        TextButton(onClick = onDecline, modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.touchTarget)) { Text(stringResource(R.string.chat_consent_decline)) }
    }
}

@Composable
private fun ConsentGroup(icon: ImageVector, heading: String?, lines: List<String>) {
    val t = Themis.tokens
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(t.shapes.card))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(Spacing.x2),
    ) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(Spacing.x1_5))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.half)) {
            heading?.let { Text(it, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() }) }
            lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

// ---- Model and key ---------------------------------------------------------------------------------------

/** The model and the key, both switchable here and shared with the digest. The key itself is never shown. */
@Composable
internal fun SetupSheet(
    keys: AiKeyList,
    model: DigestModel,
    scope: DigestScope,
    onModel: (DigestModel) -> Unit,
    onKey: (String) -> Unit,
    onOpenKeys: () -> Unit,
    onDismiss: () -> Unit,
) {
    ChatSheet(stringResource(R.string.chat_setup_title), onDismiss = onDismiss) {
        Text(stringResource(R.string.chat_setup_shared), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(Spacing.x2))
        Text(stringResource(R.string.chat_setup_model), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        Column(Modifier.selectableGroup()) {
            DigestModel.entries.forEach { m ->
                ChoiceRow(
                    title = m.displayName,
                    body = stringResource(R.string.chat_setup_model_cost, usd(ChatController.typicalAnswerMicroUsd(m)) ?: "$0.0001"),
                    selected = m == model,
                ) { onModel(m) }
            }
        }
        Spacer(Modifier.height(Spacing.x2))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(Spacing.x2))
        Text(stringResource(R.string.chat_setup_key), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        if (keys.keys.isEmpty()) {
            Text(
                stringResource(R.string.chat_no_key_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = Spacing.x1),
            )
        } else {
            Column(Modifier.selectableGroup()) {
                keys.keys.forEach { k -> ChoiceRow(title = k.name, body = k.hint, selected = k.id == keys.activeId, numeric = true) { onKey(k.id) } }
            }
        }
        TextButton(onClick = onOpenKeys, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
            Text(stringResource(if (keys.keys.isEmpty()) R.string.chat_no_key_action else R.string.chat_setup_manage))
        }
        Spacer(Modifier.height(Spacing.x1))
        Text(
            stringResource(if (scope == DigestScope.FULL_DETAIL) R.string.chat_setup_detail_full else R.string.chat_setup_detail_totals),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ChoiceRow(title: String, body: String, selected: Boolean, numeric: Boolean = false, onSelect: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(Themis.tokens.shapes.tile))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(vertical = Spacing.x1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(Spacing.x1_5))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                body,
                style = MaterialTheme.typography.bodySmall.let { if (numeric) it.copy(fontFeatureSettings = NUMERIC_FEATURES) else it },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---- The payments behind a figure ------------------------------------------------------------------------

/**
 * The payments behind a figure, newest first, each opening its transaction. For a sum, what each
 * adds and the total they make, worked out here from the same parts the figure was built from.
 */
@Composable
internal fun FigureSheet(figure: ChatFigure, lines: List<EntryLine>, onOpenEntry: (TransactionKey) -> Unit, onDismiss: () -> Unit) {
    val label = labelText(figure.label)
    ChatSheet(label, onDismiss = onDismiss) {
        val amount = figure.value as? ChatValue.Amount
        val spoken = FigureText.spoken(figure)
        Spacer(Modifier.height(Spacing.x1))
        Text(
            FigureText.shown(figure),
            style = AmountStyles.Figure,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { contentDescription = spoken },
        )
        if (lines.isNotEmpty()) {
            Text(
                pluralStringResource(R.plurals.chat_sheet_payments, lines.size, lines.size),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(Spacing.x2))
        if (lines.isEmpty()) {
            Text(stringResource(R.string.chat_sheet_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@ChatSheet
        }
        if (figure.parts == null) {
            Text(stringResource(R.string.chat_sheet_not_a_sum), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(Spacing.x1))
        }
        Column(
            Modifier.clip(RoundedCornerShape(Themis.tokens.shapes.card)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
        ) {
            lines.forEachIndexed { i, line ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), modifier = Modifier.padding(start = Spacing.x2))
                EntryRow(line) { onOpenEntry(line.key) }
            }
        }
        if (amount != null && figure.parts != null) {
            val sum = lines.sumOf { it.amountMinor }
            val currency = amount.money.currency
            val total = UiMoney(sum, currency)
            Spacer(Modifier.height(Spacing.x1_5))
            val matches = lines.size == figure.entries.distinct().size && sum == amount.money.minorUnits
            val totalSpoken = stringResource(R.string.chat_sheet_adds_up, SpokenMoney.amount(total))
            Text(
                stringResource(R.string.chat_sheet_adds_up, MoneyFormat.format(total)),
                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = NUMERIC_FEATURES),
                modifier = Modifier.clearAndSetSemantics { contentDescription = totalSpoken },
            )
            if (!matches) {
                Spacer(Modifier.height(Spacing.half))
                Text(stringResource(R.string.chat_sheet_changed), style = MaterialTheme.typography.bodySmall, color = Themis.tokens.semantic.warning.fg)
            }
        }
    }
}

@Composable
private fun EntryRow(line: EntryLine, onOpen: () -> Unit) {
    val name = line.name?.takeIf { it.isNotBlank() }?.let(::displayName) ?: stringResource(R.string.chat_sheet_no_name)
    val money = UiMoney(line.amountMinor, line.currency)
    val flow = if (line.inflow) Flow.IN else Flow.OUT
    val shown = MoneyFormat.format(money, flow)
    val spoken = "$name, ${longDate(line.dayMs)}, ${SpokenMoney.phrase(money, flow)}"
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClickLabel = stringResource(R.string.chat_sheet_open), onClick = onOpen)
            .semantics(mergeDescendants = true) { contentDescription = spoken }
            .padding(horizontal = Spacing.x2, vertical = Spacing.x1_5),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 2)
            Text(longDate(line.dayMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(Spacing.x1_5))
        Text(
            shown,
            style = AmountStyles.Row,
            fontWeight = FontWeight.Medium,
            color = if (line.inflow) Themis.tokens.semantic.moneyIn.fg else MaterialTheme.colorScheme.onSurface,
        )
    }
}

// ---- Delete everything -----------------------------------------------------------------------------------

@Composable
internal fun DeleteAllSheet(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ChatSheet(stringResource(R.string.chat_delete_all_title), onDismiss = onDismiss) {
        Text(stringResource(R.string.chat_delete_all_body), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(Spacing.x3))
        Button(
            onClick = onConfirm,
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
        ) { Text(stringResource(R.string.chat_delete_all_confirm)) }
        Spacer(Modifier.height(Spacing.x1))
        TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.touchTarget)) { Text(stringResource(R.string.chat_cancel)) }
    }
}
