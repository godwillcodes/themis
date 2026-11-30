package codes.godwill.themis.ui.preview

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import codes.godwill.themis.ui.*
import codes.godwill.themis.ui.components.*
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.model.*
import codes.godwill.themis.ui.model.Flow
import codes.godwill.themis.ui.model.TreatmentUi
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.screens.*
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.SemanticRole
import codes.godwill.themis.ui.theme.Themis

/* Previews only: the debug source set, never the release build. */

@ThemisPreviews
@Composable
private fun AmountTextPreview() = PreviewSurface {
    AmountText(UiMoney.ksh(1250), flow = Flow.OUT, style = AmountStyles.Hero)
    AmountText(UiMoney.ksh(48_000), flow = Flow.IN, color = Themis.semantic.moneyIn.fg)
    AmountText(UiMoney(125_050), flow = Flow.OUT)
    AmountText(UiMoney(1250, "USD"), flow = Flow.OUT, style = AmountStyles.Figure)
    AmountText(UiMoney.ksh(-300), style = AmountStyles.Small, color = Themis.semantic.warning.fg)
}
