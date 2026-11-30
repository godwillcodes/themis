package codes.godwill.themis.ui.preview

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import codes.godwill.themis.ui.*
import codes.godwill.themis.ui.components.*
import codes.godwill.themis.ui.model.*
import codes.godwill.themis.ui.model.AccountUi
import codes.godwill.themis.ui.model.TreatmentUi
import codes.godwill.themis.ui.model.Verification
import codes.godwill.themis.ui.screens.*
import codes.godwill.themis.ui.theme.SemanticRole
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons
import codes.godwill.themis.ui.theme.ThemisShape

/* Previews only: the debug source set, never the release build. */

@OptIn(ExperimentalLayoutApi::class)
@ThemisPreviews
@Composable
private fun ChipsPreview() = PreviewSurface {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.x1), verticalArrangement = Arrangement.spacedBy(Spacing.x1)) {
        TreatmentUi.entries.forEach { TreatmentChip(it) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.x1), verticalArrangement = Arrangement.spacedBy(Spacing.x1)) {
        VerificationBadge(Verification.BALANCE_CHECKED, account = AccountUi.AIRTEL_MONEY)
        VerificationBadge(Verification.FROM_ALERTS, account = AccountUi.ABSA)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.x1)) {
        SemanticRole.entries.forEach { SemanticAvatar(it) }
    }
}
