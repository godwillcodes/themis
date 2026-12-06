package codes.godwill.themis.ui.screens

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.BuildConfig
import codes.godwill.themis.R
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.model.CategoryPickerUi
import codes.godwill.themis.ui.model.Flow
import codes.godwill.themis.ui.preview.SampleData
import codes.godwill.themis.ui.preview.SampleFlows
import codes.godwill.themis.ui.preview.SampleMeaning
import codes.godwill.themis.ui.theme.ThemisTheme
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The flow screens say only what is true in each build, say which way money went, keep their
 * targets at 48dp at the largest font, and hand the chosen settings section to the shell.
 * Synthetic data only.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class FlowScreensTest {

    @get:Rule val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val activities = mutableListOf<org.robolectric.android.controller.ActivityController<ComponentActivity>>()

    @After fun tearDown() {
        activities.forEach { it.pause().stop().destroy() }
    }

    private fun show(fontScale: Float = 1f, content: @Composable () -> Unit) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activities += controller
        controller.get().setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                ThemisTheme { content() }
            }
        }
    }

    // --- Copy that has to stay true ---

    @Test fun `the note is not promised to stay on the phone, since a sent digest carries it`() {
        assertFalse(context.getString(R.string.picker_note_explained).contains("only on this phone"))
    }

    @Test fun `the weekly nudge does not claim to hold no amounts or names`() {
        assertFalse(context.getString(R.string.settings_weekly_body).contains("No amounts", ignoreCase = true))
    }

    @Test fun `quiet hours hold questions until they end, whatever hours are chosen`() {
        assertTrue(context.getString(R.string.settings_quiet_body).contains("until they end"))
    }

    @Test fun `onboarding never says nothing goes online or to the cloud when something can`() {
        val storage = context.getString(R.string.onboarding_storage_body)
        assertFalse(storage.contains("Nothing goes to the cloud"))
        val offline = context.getString(R.string.onboarding_offline_body)
        if (BuildConfig.FLAVOR == "connected") {
            assertFalse(offline.contains("no internet permission", ignoreCase = true))
            assertTrue(offline.contains("AI digest"))
            assertTrue(offline.contains("test your key"))
        }
    }

    // --- Direction ---

    @Test fun `money received is spoken and shown as from the sender`() {
        val row = SampleData.personPicker.transaction!!.copy(flow = Flow.IN)
        show { CategoryPickerContent(CategoryPickerUi(row, emptyList()), onAnswer = {}, onSkip = {}) }
        compose.onNode(hasContentDescription(" from ", substring = true)).assertExists()
        compose.onNode(hasContentDescription(" to ", substring = true)).assertDoesNotExist()
        compose.onNode(hasText("From ", substring = true), useUnmergedTree = true).assertExists()
    }

    @Test fun `money paid out is spoken and shown as to the payee`() {
        val row = SampleData.picker.transaction!!.copy(flow = Flow.OUT)
        show { CategoryPickerContent(CategoryPickerUi(row, emptyList()), onAnswer = {}, onSkip = {}) }
        compose.onNode(hasContentDescription(" to ", substring = true)).assertExists()
        compose.onNode(hasText("To ", substring = true), useUnmergedTree = true).assertExists()
    }

    // --- Initials ---

    @Test fun `initials take whole letters and skip words without one`() {
        assertEquals("JE", initials("Jane Example"))
        assertEquals("E", initials("😀 Example"))
        assertEquals("E", initials("& Example"))
        assertEquals("ÉE", initials("élan Example"))
        assertEquals("", initials("& 123"))
    }

    // --- 48dp targets at the largest font ---

    private fun SemanticsNodeInteractionCollection.allAtLeast48() {
        // The node's own size (not clipped by the scroll viewport), or its touch area where the
        // platform pads a smaller control out to the minimum touch target.
        fun height(node: SemanticsNode) = with(Density(context)) {
            maxOf(node.size.height.toDp(), node.touchBoundsInRoot.height.toDp())
        }
        val short = fetchSemanticsNodes().filter { height(it) < 47.5.dp }.map { node ->
            val c = node.config
            val label = (c.getOrNull(SemanticsProperties.ContentDescription) ?: c.getOrNull(SemanticsProperties.Text) ?: emptyList<Any>()).joinToString()
            "$label (${height(node)})"
        }
        assertTrue(short.isEmpty(), "Targets under 48dp: $short")
    }

    @Test fun `every target in the picker is at least 48dp tall at the largest font`() {
        show(2f) { CategoryPickerContent(SampleData.picker, onAnswer = {}, onSkip = {}) }
        compose.onAllNodes(hasClickAction()).allAtLeast48()
    }

    @Test fun `every target in the first-run pass is at least 48dp tall at the largest font`() {
        show(2f) { FirstRunScreen(SampleMeaning.firstRun, { _, _ -> }, {}, {}, {}, {}) }
        compose.onAllNodes(hasClickAction()).allAtLeast48()
    }

    @Test fun `every target in onboarding is at least 48dp tall at the largest font`() {
        show(2f) { OnboardingScreen(SampleData.onboarding, {}, {}) }
        compose.onAllNodes(hasClickAction()).allAtLeast48()
    }

    @Test fun `every target in Settings is at least 48dp tall at the largest font`() {
        show(2f) { SettingsScreen(SampleFlows.settings(codes.godwill.themis.ui.theme.Appearance()), SettingsActions(), onBack = {}, today = SampleFlows.today) }
        compose.onAllNodes(hasClickAction()).allAtLeast48()
    }

    // --- The wide settings section belongs to the shell ---

    @Test fun `on a wide screen the chosen section goes to the shell, which decides what shows`() {
        val picked = mutableListOf<SettingsSection>()
        show {
            SettingsScreen(
                SampleFlows.settings(codes.godwill.themis.ui.theme.Appearance()),
                SettingsActions(),
                onBack = {},
                wide = true,
                today = SampleFlows.today,
                section = SettingsSection.LOCK,
                onSection = { picked += it },
            )
        }
        compose.onNodeWithText(context.getString(SettingsSection.BACKUP.title)).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf(SettingsSection.BACKUP), picked)
    }
}
