package codes.godwill.themis.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.Motion
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.ThemisIcons

/** A designed empty state: what will appear here, and what to do, if anything. */
@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = Spacing.x3, vertical = Spacing.x5),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(64.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(32.dp))
        }
        Spacer(Modifier.height(Spacing.x2))
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(Spacing.x1))
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 420.dp),
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(Spacing.x3))
            Button(onClick = onAction, modifier = Modifier.heightIn(min = Spacing.touchTarget)) { Text(actionLabel) }
        }
    }
}

/** A designed error state. Says what went wrong in plain words and offers the one way forward. */
@Composable
fun ErrorState(title: String, body: String, actionLabel: String, onAction: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        EmptyState(ThemisIcons.Warning, title, body, actionLabel = actionLabel, onAction = onAction)
    }
}

/**
 * Placeholder rows in the shape of the real list, so the layout does not jump when data arrives.
 * Pulses gently, or holds still when the system asks for reduced motion.
 */
@Composable
fun LoadingSkeleton(modifier: Modifier = Modifier, rows: Int = 6) {
    val reduced = LocalReducedMotion.current
    val alpha = if (reduced) {
        0.7f
    } else {
        val transition = rememberInfiniteTransition(label = "skeleton")
        transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 0.9f,
            animationSpec = infiniteRepeatable(tween(Motion.LONG_MS * 3, easing = Motion.Standard), RepeatMode.Reverse),
            label = "skeleton-alpha",
        ).value
    }
    val label = stringResource(R.string.loading)
    val block = MaterialTheme.colorScheme.surfaceContainerHighest
    Column(
        modifier
            .fillMaxWidth()
            .clearAndSetSemantics { contentDescription = label; liveRegion = LiveRegionMode.Polite }
            .alpha(alpha),
    ) {
        // Summary card shape.
        Column(
            Modifier.padding(Spacing.x2).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.shapes.large).padding(Spacing.x2),
            verticalArrangement = Arrangement.spacedBy(Spacing.x1),
        ) {
            Box(Modifier.width(96.dp).height(14.dp).background(block, MaterialTheme.shapes.extraSmall))
            Box(Modifier.width(200.dp).height(40.dp).background(block, MaterialTheme.shapes.small))
            Box(Modifier.fillMaxWidth().height(8.dp).background(block, CircleShape))
            Box(Modifier.fillMaxWidth(0.6f).height(8.dp).background(block, CircleShape))
        }
        repeat(rows) {
            Row(Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1_5), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).background(block, CircleShape))
                Spacer(Modifier.width(Spacing.x2))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.x1)) {
                    Box(Modifier.fillMaxWidth(0.55f).height(16.dp).background(block, MaterialTheme.shapes.extraSmall))
                    Box(Modifier.fillMaxWidth(0.35f).height(12.dp).background(block, MaterialTheme.shapes.extraSmall))
                }
                Box(Modifier.width(72.dp).height(16.dp).background(block, MaterialTheme.shapes.extraSmall))
            }
        }
    }
}

/** A list section title, marked as a heading so TalkBack users can jump between sections. */
@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: String? = null,
    trailingDescription: String? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .heightIn(min = 40.dp)
            .padding(horizontal = Spacing.x2, vertical = Spacing.x1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (trailing != null) {
            Text(
                trailing,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = if (trailingDescription != null) Modifier.semantics { contentDescription = trailingDescription } else Modifier,
            )
        }
    }
}
