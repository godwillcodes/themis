package codes.godwill.themis.ui.preview

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.*
import codes.godwill.themis.ui.components.*
import codes.godwill.themis.ui.components.AmountText
import codes.godwill.themis.ui.components.SemanticAvatar
import codes.godwill.themis.ui.components.TransactionRow
import codes.godwill.themis.ui.components.TreatmentChip
import codes.godwill.themis.ui.components.VerificationBadge
import codes.godwill.themis.ui.components.amountColor
import codes.godwill.themis.ui.components.provisional
import codes.godwill.themis.ui.components.sharedAmount
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.format.TimeFormat
import codes.godwill.themis.ui.model.*
import codes.godwill.themis.ui.model.TransactionDetailUi
import codes.godwill.themis.ui.screens.*
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons

/* Previews only: the debug source set, never the release build. */

@ThemisScreenPreviews
@Composable
private fun DetailPreview() = PreviewScreen {
    TransactionDetailScreen(SampleData.details.getValue(SampleData.key(2).value), {}, {}, onBack = {})
}

@ThemisScreenPreviews
@Composable
private fun DetailTransferPreview() = PreviewScreen {
    TransactionDetailScreen(SampleData.details.getValue(SampleData.key(4).value), {}, {}, onBack = {})
}
