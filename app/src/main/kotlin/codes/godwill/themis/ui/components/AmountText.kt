package codes.godwill.themis.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.model.Flow
import codes.godwill.themis.ui.model.TreatmentUi
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.SemanticRole
import codes.godwill.themis.ui.theme.Themis

/**
 * An amount, formatted ("−KSh 1,250", "USD 12.50") in tabular figures, and read by TalkBack as
 * words with its direction ("one thousand two hundred and fifty shillings, money out").
 */
@Composable
fun AmountText(
    amount: UiMoney,
    modifier: Modifier = Modifier,
    flow: Flow = Flow.NONE,
    style: TextStyle = AmountStyles.Row,
    color: Color = Color.Unspecified,
    cents: MoneyFormat.Cents = MoneyFormat.Cents.AUTO,
    spokenSuffix: String? = null,
) {
    val spoken = SpokenMoney.phrase(amount, flow).let { if (spokenSuffix == null) it else "$it, $spokenSuffix" }
    Text(
        text = MoneyFormat.format(amount, flow, cents),
        modifier = modifier.semantics { contentDescription = spoken },
        style = style,
        color = if (color == Color.Unspecified) MaterialTheme.colorScheme.onSurface else color,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Visible,
    )
}

/**
 * The colour of a row's amount. Ordinary spending stays in the text colour: it is most of the
 * list, and colouring all of it would make colour mean nothing. Money in is green; anything that
 * is not plain spending or income takes its treatment's colour, so it stands apart from totals.
 */
@Composable
fun amountColor(treatment: TreatmentUi, flow: Flow): Color {
    val semantic = Themis.semantic
    return when {
        treatment == TreatmentUi.SPENDING || treatment == TreatmentUi.PENDING_HOLD -> MaterialTheme.colorScheme.onSurface
        treatment.role == SemanticRole.MONEY_OUT -> MaterialTheme.colorScheme.onSurface
        flow == Flow.IN && treatment.role == SemanticRole.MONEY_IN -> semantic.moneyIn.fg
        else -> semantic[treatment.role].fg
    }
}
