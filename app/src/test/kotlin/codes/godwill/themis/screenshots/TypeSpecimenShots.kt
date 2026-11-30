package codes.godwill.themis.screenshots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.FontChoice
import codes.godwill.themis.ui.theme.Themis
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** One type specimen per bundled face: amounts in tabular figures, headings, body, labels. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, sdk = [35])
class TypeSpecimenShots {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun specimens() {
        FontChoice.entries.forEach { font ->
            compose.shoot("board/type_${font.name.lowercase()}", Device.COMPONENT, font = font) { Specimen(font) }
        }
    }
}

@Composable
private fun Specimen(font: FontChoice) {
    val c = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(font.displayName.uppercase(), style = MaterialTheme.typography.labelMedium, color = Themis.tokens.hero.accent)
        Text("KSh 48,250", style = AmountStyles.Hero, color = c.onSurface)
        Text("Your month, at a glance", style = MaterialTheme.typography.headlineMedium, color = c.onSurface)
        Text(
            "KSh 1,250 to EXAMPLE RIDES, 2 minutes ago. Your legs got the day off.",
            style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        HorizontalDivider(color = c.outlineVariant)
        listOf("Groceries" to "−KSh 3,450", "Matatu and bus" to "−KSh 120", "Salary" to "+KSh 85,000", "Electricity" to "−KSh 2,000", "Airtime" to "−KSh 1,111").forEach { (n, a) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text(n, style = MaterialTheme.typography.titleMedium, color = c.onSurface, modifier = Modifier.weight(1f))
                Text(a, style = AmountStyles.Row, color = c.onSurface, textAlign = TextAlign.End)
            }
        }
        HorizontalDivider(color = c.outlineVariant)
        Text("11:11 · 29 Nov · 7,890 · 456", style = MaterialTheme.typography.titleLarge, color = c.onSurface)
        Text("DISPLAY  HEADLINE  TITLE  BODY  LABEL", style = MaterialTheme.typography.labelLarge, color = c.onSurfaceVariant)
    }
}
