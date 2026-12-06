package codes.godwill.themis.ui.components

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.theme.HeaderTreatment
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons

/** A page's top row: back, a title that wraps rather than clips, and at most one text action. */
@Composable
fun PageTopBar(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = Spacing.half, vertical = Spacing.x1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) { Icon(ThemisIcons.Back, contentDescription = stringResource(R.string.back)) }
        }
        Text(
            title,
            style = if (Themis.look.header == HeaderTreatment.SHOUT) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = if (onBack == null) Spacing.x1_5 else Spacing.half, end = Spacing.x1)
                .semantics { heading() },
        )
        if (action != null && onAction != null) {
            TextButton(onClick = onAction, modifier = Modifier.heightIn(min = Spacing.touchTarget)) { Text(action) }
        }
    }
}
