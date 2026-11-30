package codes.godwill.themis.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import codes.godwill.themis.ui.model.AccountUi
import codes.godwill.themis.ui.model.TreatmentUi
import codes.godwill.themis.ui.model.Verification
import codes.godwill.themis.ui.theme.SemanticRole
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons
import codes.godwill.themis.ui.theme.ThemisShape

/** The icon that always travels with a semantic colour. */
fun SemanticRole.icon(): ImageVector = when (this) {
    SemanticRole.MONEY_IN -> ThemisIcons.MoneyIn
    SemanticRole.MONEY_OUT -> ThemisIcons.MoneyOut
    SemanticRole.TRANSFER -> ThemisIcons.Transfer
    SemanticRole.FEE -> ThemisIcons.Fee
    SemanticRole.PENDING -> ThemisIcons.Pending
    SemanticRole.WARNING -> ThemisIcons.Warning
}

/** Provisional treatments are drawn as an outline: not settled, so not solid. */
val TreatmentUi.provisional: Boolean
    get() = this == TreatmentUi.PROBABLE_TRANSFER || this == TreatmentUi.PENDING_HOLD || this == TreatmentUi.UNSETTLED_HOLD

/**
 * A status pill for how a transaction counts. Three signals: colour, icon and words. Settled
 * treatments are filled; provisional ones (probable transfer, pending, never settled) are
 * outlined. Not a button, so it is 24 dp tall, not 48.
 */
@Composable
fun TreatmentChip(treatment: TreatmentUi, modifier: Modifier = Modifier) {
    val c = Themis.semantic[treatment.role]
    val outlined = treatment.provisional
    StatusPill(
        label = stringResource(treatment.label),
        icon = treatment.role.icon(),
        container = if (outlined) Color.Transparent else c.container,
        content = if (outlined) c.fg else c.onContainer,
        border = if (outlined) BorderStroke(1.dp, c.fg) else null,
        shape = ThemisShape.pill,
        modifier = modifier,
    )
}

/**
 * How an account's figures were checked: "Balance-checked" (scales) or "From alerts" (message).
 * Squarer than a treatment pill and in neutral colours, so it never reads as a money state.
 */
@Composable
fun VerificationBadge(verification: Verification, modifier: Modifier = Modifier, account: AccountUi? = null) {
    val label = stringResource(verification.label)
    val text = if (account == null) label else "${stringResource(account.label)} · $label"
    StatusPill(
        label = text,
        icon = if (verification == Verification.BALANCE_CHECKED) ThemisIcons.Scales else ThemisIcons.Message,
        container = MaterialTheme.colorScheme.secondaryContainer,
        content = MaterialTheme.colorScheme.onSecondaryContainer,
        border = null,
        shape = ThemisShape.badge,
        modifier = modifier,
    )
}

/**
 * "Unlabelled": a quiet outlined pill in the neutral text colour. Not a warning: an entry
 * without a category is normal until the owner answers, so it never takes a semantic colour.
 */
@Composable
fun UnlabelledChip(modifier: Modifier = Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    StatusPill(
        label = stringResource(codes.godwill.themis.R.string.row_unlabelled),
        icon = ThemisIcons.Label,
        container = Color.Transparent,
        content = muted,
        // The text colour, at 1 dp: neutral and quiet, and it holds 3:1 on every surface a row
        // sits on, including a selected row (the outline colour does not, in dark).
        border = BorderStroke(1.dp, muted),
        shape = ThemisShape.pill,
        modifier = modifier,
    )
}

@Composable
private fun StatusPill(
    label: String,
    icon: ImageVector,
    container: Color,
    content: Color,
    border: BorderStroke?,
    shape: androidx.compose.ui.graphics.Shape,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = container,
        contentColor = content,
        shape = shape,
        border = border,
        modifier = modifier.semantics(mergeDescendants = true) { contentDescription = label },
    ) {
        Row(
            modifier = Modifier.heightIn(min = 24.dp).padding(horizontal = Spacing.x1, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.half),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 2)
        }
    }
}

/** A tinted tile holding a semantic icon (the skin's tile corners): the leading mark of a row without a category. */
@Composable
fun SemanticAvatar(role: SemanticRole, modifier: Modifier = Modifier, size: Dp = 40.dp, outlined: Boolean = false) {
    val c = Themis.semantic[role]
    Surface(
        shape = RoundedCornerShape(Themis.tokens.shapes.tile * (size / 44.dp)),
        color = if (outlined) Color.Transparent else c.container,
        contentColor = if (outlined) c.fg else c.onContainer,
        border = if (outlined) BorderStroke(1.5.dp, c.fg) else null,
        modifier = modifier.size(size),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(role.icon(), contentDescription = null, modifier = Modifier.size(size * 0.5f))
        }
    }
}
