package codes.godwill.themis.ui.preview

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import android.content.res.Configuration.UI_MODE_TYPE_NORMAL
import androidx.compose.ui.tooling.preview.Preview

/*
 * Multipreview annotations for every Themis composable. androidx.compose.ui:ui-tooling-preview
 * provides @Preview; the debug build adds ui-tooling, which Android Studio uses to render them.
 */

/** Light, dark, and both at 200% text, at the outer screen's width. For components. */
@Preview(name = "Light", group = "Component", widthDp = 411, showBackground = true)
@Preview(name = "Dark", group = "Component", widthDp = 411, showBackground = true, uiMode = UI_MODE_NIGHT_YES or UI_MODE_TYPE_NORMAL)
@Preview(name = "Light, 200% text", group = "Component", widthDp = 411, showBackground = true, fontScale = 2f)
@Preview(name = "Dark, 200% text", group = "Component", widthDp = 411, showBackground = true, fontScale = 2f, uiMode = UI_MODE_NIGHT_YES or UI_MODE_TYPE_NORMAL)
annotation class ThemisPreviews

/** Folded (411 dp) and unfolded (720 dp), light and dark, plus folded at 200% text. For screens. */
@Preview(name = "Folded, light", group = "Screen", widthDp = 411, heightDp = 900, showBackground = true)
@Preview(name = "Folded, dark", group = "Screen", widthDp = 411, heightDp = 900, showBackground = true, uiMode = UI_MODE_NIGHT_YES or UI_MODE_TYPE_NORMAL)
@Preview(name = "Unfolded, light", group = "Screen", widthDp = 720, heightDp = 820, showBackground = true)
@Preview(name = "Unfolded, dark", group = "Screen", widthDp = 720, heightDp = 820, showBackground = true, uiMode = UI_MODE_NIGHT_YES or UI_MODE_TYPE_NORMAL)
@Preview(name = "Folded, 200% text", group = "Screen", widthDp = 411, heightDp = 900, showBackground = true, fontScale = 2f)
@Preview(name = "Folded, 200% text, dark", group = "Screen", widthDp = 411, heightDp = 900, showBackground = true, fontScale = 2f, uiMode = UI_MODE_NIGHT_YES or UI_MODE_TYPE_NORMAL)
annotation class ThemisScreenPreviews
