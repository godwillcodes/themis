package codes.godwill.themis.ui.screens.parts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.core.balances.BalanceQuestionReason
import codes.godwill.themis.ui.components.ButtonEmphasis
import codes.godwill.themis.ui.components.ProviderMonogram
import codes.godwill.themis.ui.components.ThemisButton
import codes.godwill.themis.ui.components.ThemisCard
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.model.AccountUi
import codes.godwill.themis.ui.model.BalanceCheckAnswer
import codes.godwill.themis.ui.model.BalanceCheckUi
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis

/**
 * The balance check on home: "Is your Absa balance about KSh 12,340 now?", right under the balance
 * cards, when core BalanceCheck says it is due. Three answers, plain verbs:
 *  - Right: the figure shown is stored as confirmed ([BalanceCheckAnswer.RIGHT]);
 *  - Not quite: the balance box opens to type the real figure (saved through [onSetBalance]), and the
 *    check counts as answered for today however the box closes;
 *  - Ask me later: no question for this account for three days.
 *
 * A short line says why it asks: money from M-PESA shows up (a receipt on Airtel Money, a credit on
 * Absa), but money that moves without a text can make the figure drift. Serious enough to be plain,
 * warm enough not to nag; at most once a day per account.
 */
@Composable
fun BalanceCheckCard(
    check: BalanceCheckUi,
    onAnswer: (BalanceCheckAnswer) -> Unit,
    onSetBalance: (AccountUi, UiMoney) -> Unit,
    modifier: Modifier = Modifier,
) {
    var typing by rememberSaveable(check.account) { mutableStateOf(false) }
    val name = stringResource(check.account.label)
    val figure = MoneyFormat.format(check.amount)
    val dark = Themis.tokens.dark
    // The account's own ink, as on its balance card: Absa burgundy, Airtel red.
    val accent = when {
        check.account == AccountUi.ABSA -> if (dark) Color(0xFFF2A7BC) else Color(0xFF8B1538)
        else -> if (dark) Color(0xFFFF7466) else Color(0xFFCC0000)
    }
    // The three answers share one row only at the default text size on a screen wide enough for them
    // (the outer screen is 411dp); otherwise they stack, full width, so none is squeezed or cut.
    val stacked = LocalDensity.current.fontScale > 1.15f || LocalConfiguration.current.screenWidthDp < 380
    ThemisCard(modifier.fillMaxWidth(), raised = true, contentPadding = androidx.compose.foundation.layout.PaddingValues(Spacing.x2)) {
        // The eyebrow: whose balance, and that this is a quick check.
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clearAndSetSemantics {}) {
            Box(contentAlignment = Alignment.Center) {
                // A ring with a tick's worth of gap: the figure is close, not certain.
                Canvas(Modifier.size(30.dp)) {
                    val w = 2.dp.toPx()
                    drawArc(accent.copy(alpha = 0.25f), 0f, 360f, false, style = Stroke(w), topLeft = Offset(w / 2, w / 2), size = size.copy(size.width - w, size.height - w))
                    drawArc(accent, -90f, 300f, false, style = Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round), topLeft = Offset(w / 2, w / 2), size = size.copy(size.width - w, size.height - w))
                }
                ProviderMonogram(check.account, size = 20.dp, ring = Color.Transparent)
            }
            Spacer(Modifier.width(Spacing.x1))
            Text(
                stringResource(R.string.engine_check_eyebrow),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(Spacing.x1))
        val question = buildAnnotatedString {
            append(stringResource(R.string.engine_check_question_start, name))
            append(" ")
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, fontFeatureSettings = "tnum")) { append(figure) }
            append(" ")
            append(stringResource(R.string.engine_check_question_end))
        }
        val spoken = stringResource(R.string.engine_check_question_spoken, name, SpokenMoney.amount(check.amount))
        Text(
            question,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading(); contentDescription = spoken },
        )
        Spacer(Modifier.height(Spacing.half))
        val why = stringResource(
            when (check.reason) {
                BalanceQuestionReason.NEVER_CONFIRMED -> R.string.engine_check_why_first
                BalanceQuestionReason.CONFIRMATION_OLD -> R.string.engine_check_why_week
                BalanceQuestionReason.GAP_SINCE -> R.string.engine_check_why_gap
            },
        )
        val mpesa = stringResource(if (check.account == AccountUi.ABSA) R.string.engine_check_mpesa_absa else R.string.engine_check_mpesa_airtel)
        Text("$why $mpesa", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(Spacing.x1_5))
        if (stacked) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.x1)) {
                ThemisButton(stringResource(R.string.engine_check_right), onClick = { onAnswer(BalanceCheckAnswer.RIGHT) }, modifier = Modifier.fillMaxWidth())
                ThemisButton(stringResource(R.string.engine_check_not_quite), onClick = { typing = true }, modifier = Modifier.fillMaxWidth(), emphasis = ButtonEmphasis.TONAL)
                ThemisButton(stringResource(R.string.engine_check_later), onClick = { onAnswer(BalanceCheckAnswer.LATER) }, modifier = Modifier.fillMaxWidth(), emphasis = ButtonEmphasis.TEXT)
            }
        } else {
            // One row: the two answers, then the way out, quietest last.
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.x1), verticalAlignment = Alignment.CenterVertically) {
                ThemisButton(stringResource(R.string.engine_check_right), onClick = { onAnswer(BalanceCheckAnswer.RIGHT) }, modifier = Modifier.weight(1f))
                ThemisButton(stringResource(R.string.engine_check_not_quite), onClick = { typing = true }, modifier = Modifier.weight(1.2f), emphasis = ButtonEmphasis.TONAL)
                ThemisButton(stringResource(R.string.engine_check_later), onClick = { onAnswer(BalanceCheckAnswer.LATER) }, emphasis = ButtonEmphasis.TEXT)
            }
        }
    }
    if (typing) {
        BalanceDialog(
            check.account,
            onDismiss = { typing = false; onAnswer(BalanceCheckAnswer.NOT_QUITE) },
            onSave = { m -> typing = false; onSetBalance(check.account, m); onAnswer(BalanceCheckAnswer.NOT_QUITE) },
        )
    }
}
