package codes.godwill.themis.ui.preview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.ThemisTheme

/** A themed surface for component previews. The theme follows the preview's night mode. */
@Composable
internal fun PreviewSurface(content: @Composable ColumnScope.() -> Unit) {
    ThemisTheme {
        Surface(color = MaterialTheme.colorScheme.surface) {
            Column(
                modifier = Modifier.padding(Spacing.x2),
                verticalArrangement = Arrangement.spacedBy(Spacing.x1),
                content = content,
            )
        }
    }
}

/** A themed, full-size surface for screen previews. */
@Composable
internal fun PreviewScreen(content: @Composable () -> Unit) {
    ThemisTheme {
        Surface(color = MaterialTheme.colorScheme.surface, content = content)
    }
}
