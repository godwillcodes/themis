package codes.godwill.themis.digest

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.digest.key.AiKeyRing
import codes.godwill.themis.digest.ui.DigestPage
import codes.godwill.themis.digest.ui.PREVIEW_SUMMARY_TAG
import codes.godwill.themis.digest.ui.SEND_BAR_TAG
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.theme.ThemisTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** On the real screens: every control but Send leaves the client untouched, and Send sends the previewed body once. */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class DigestScreenTest {

    @get:Rule val compose = createEmptyComposeRule()

    private class RecordingClient(val reply: DigestCallResult = DigestCallResult.Reply("""{"observations":["Spending this month came to {total.spending}."]}""", 10, 10)) : DigestClient {
        val bodies = mutableListOf<String>()
        override val canSend = true
        override suspend fun send(body: String, key: ApiKey): DigestCallResult {
            bodies += body
            return reply
        }
    }

    private fun controller(client: DigestClient, twoKeys: Boolean = false): DigestController {
        val keys = AiKeyRing(Files.createTempDirectory("themis-digest-ui").toFile(), SoftwareAead())
        keys.add("Personal", DigestTestData.KEY_A.toCharArray())
        if (twoKeys) keys.add("Work", DigestTestData.KEY_B.toCharArray())
        return DigestController(
            CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), { DigestTestData.inputs(it) },
            keys, client, InMemoryDigestStore(), InMemoryDigestPreferences(), { DigestTestData.asOf },
            io = Dispatchers.Unconfined,
        )
    }

    /** Shows the page while [shown] is true, and something else when it is not. */
    private var shown by mutableStateOf(true)

    private fun show(controller: DigestController) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            ThemisTheme {
                val state by controller.state.collectAsStateWithLifecycle()
                if (shown) DigestPage(state, controller, onBack = {}) else Text("Elsewhere")
            }
        }
    }

    @Test fun `only the Send button sends, and it sends what the screen showed`() {
        val client = RecordingClient()
        val controller = controller(client)
        show(controller)

        compose.onNodeWithText("Using Personal").performScrollTo().assertExists()
        compose.onNodeWithText("Claude Sonnet 5.5").performScrollTo().performClick()
        compose.onNodeWithText("Prepare a digest").performScrollTo().performClick()
        compose.onNodeWithText("What will be sent").assertExists()
        compose.onNodeWithText("Anthropic (api.anthropic.com)").assertExists()
        compose.onNodeWithText("Claude Sonnet 5.5").assertExists()
        compose.onNodeWithText("Personal (sk-ant-api03\u20260000)").assertExists()
        compose.onNodeWithText("Full detail").assertExists()
        compose.onNodeWithText("Going to Claude", substring = true).performScrollTo().assertExists()
        compose.onNodeWithText("Never sent, in any mode", substring = true).performScrollTo().assertExists()
        compose.onNodeWithText("Show the exact text").performScrollTo().performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Prepare a digest").performScrollTo().performClick()
        assertTrue(client.bodies.isEmpty(), "nothing is sent before Send")

        val shownPreview = controller.state.value.step as DigestStep.Preview
        compose.onNodeWithText("Send to Claude").performClick()
        compose.waitForIdle()
        assertEquals(listOf(shownPreview.body), client.bodies)
        // The new digest opens to be read; its figure is held to "KSh" by a no-break space.
        compose.onNodeWithText("Spending this month came to KSh\u00A04,675.").assertExists()
        compose.onNodeWithText("Your month so far").performScrollTo().assertExists()
    }

    @Test fun `the new digest banner stays on screen after Send and is announced`() {
        val controller = controller(RecordingClient())
        show(controller)
        compose.onNodeWithText("Prepare a digest").performScrollTo().performClick()
        compose.onNodeWithText("Send to Claude").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Your new digest is ready. Fresh off the press.").assertExists()
        compose.mainClock.advanceTimeBy(10_000)
        compose.waitForIdle()
        compose.onNodeWithText("Your new digest is ready. Fresh off the press.").assertExists()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion).and(hasTextInMerged("Your new digest is ready. Fresh off the press."))).assertExists()
        // Gone once a new digest is being prepared (back from the reading view to the page first).
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Prepare a digest").performScrollTo().performClick()
        compose.onNodeWithText("Your new digest is ready. Fresh off the press.").assertDoesNotExist()
        // Read again later, it is no longer announced as new.
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Read it").performScrollTo().performClick()
        compose.onNodeWithText("Spending this month came to KSh\u00A04,675.").assertExists()
        compose.onNodeWithText("Your new digest is ready. Fresh off the press.").assertDoesNotExist()
    }

    private fun hasTextInMerged(text: String) = SemanticsMatcher("merged text is $text") { node ->
        node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.any { it.text == text }
    }

    @Test fun `the summary tabs are full touch targets`() {
        show(controller(RecordingClient()))
        for (tab in listOf("Day", "Week", "Month", "On demand")) {
            compose.onNodeWithText(tab).performScrollTo().assertHeightIsAtLeast(48.dp)
        }
    }

    @Test fun `leaving the page and coming back shows no old preview`() {
        val client = RecordingClient()
        val controller = controller(client)
        show(controller)
        compose.onNodeWithText("Prepare a digest").performScrollTo().performClick()
        compose.onNodeWithText("What will be sent").assertExists()
        shown = false
        compose.waitForIdle()
        compose.onNodeWithText("Elsewhere").assertExists()
        assertEquals(DigestStep.Idle, controller.state.value.step)
        shown = true
        compose.waitForIdle()
        compose.onNodeWithText("What will be sent").assertDoesNotExist()
        compose.onNodeWithText("Prepare a digest").performScrollTo().assertIsDisplayed()
        assertTrue(client.bodies.isEmpty())
    }

    @Test fun `the preview lists the headers with the key masked`() {
        show(controller(RecordingClient()))
        compose.onNodeWithText("Prepare a digest").performScrollTo().performClick()
        compose.onNodeWithText("Themis").performScrollTo().assertExists()
        compose.onNodeWithText("(your saved key, not shown)", substring = true).performScrollTo().assertExists()
        compose.onNodeWithText("TESTKEY", substring = true).assertDoesNotExist()
    }

    @Test fun `after a timeout OK comes first, and a new attempt goes through a fresh preview`() {
        val client = RecordingClient(DigestCallResult.Failed(DigestProblem.TIMED_OUT))
        val controller = controller(client)
        show(controller)
        compose.onNodeWithText("Prepare a digest").performScrollTo().performClick()
        compose.onNodeWithText("Send to Claude").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("may still have answered and charged", substring = true).assertExists()
        compose.onNodeWithText("Try again").assertDoesNotExist()
        // OK is the primary (rightmost) button; a new attempt is the secondary one, to its left.
        val ok = compose.onNodeWithText("OK").getBoundsInRoot()
        val again = compose.onNodeWithText("Prepare again").getBoundsInRoot()
        assertTrue(ok.left > again.left, "OK is not the primary button after a timeout")
        compose.onNodeWithText("Prepare again").performScrollTo().performClick()
        compose.onNodeWithText("What will be sent").assertExists()
        assertEquals(1, client.bodies.size, "a new attempt is not sent until Send")
    }

    @Test
    @Config(qualifiers = "w900dp-h800dp")
    fun `on a wide screen the Send bar lines up with the 640dp content`() {
        show(controller(RecordingClient()))
        compose.onNodeWithText("Prepare a digest").performScrollTo().performClick()
        val summary = compose.onNodeWithTag(PREVIEW_SUMMARY_TAG).getBoundsInRoot()
        val bar = compose.onNodeWithTag(SEND_BAR_TAG).getBoundsInRoot()
        val send = compose.onNodeWithText("Send to Claude").getBoundsInRoot()
        val cancel = compose.onNodeWithText("Cancel").getBoundsInRoot()
        assertTrue(abs((send.right - summary.right).value) <= 1f, "Send ends at ${send.right}, the content at ${summary.right}")
        assertTrue(bar.right.value <= 640f + 1f, "the bar is ${bar.right} wide")
        assertTrue(cancel.left >= summary.left, "Cancel starts inside the content")
        assertTrue(summary.right.value <= 640f && summary.right > 600.dp, "the content is ${summary.right}")
    }

    @Test fun `the send screen shows the key it will use and can switch it, sending nothing`() {
        val client = RecordingClient()
        val controller = controller(client, twoKeys = true)
        show(controller)
        compose.onNodeWithText("Prepare a digest").performScrollTo().performClick()
        compose.onNodeWithText("Work (sk-ant-api03\u20260000)").assertExists()
        compose.onNodeWithText("Change").performClick()
        compose.onNodeWithText("Send with which key?").assertExists()
        compose.onNodeWithText("Personal").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Personal (sk-ant-api03\u20260000)").assertExists()
        assertTrue(client.bodies.isEmpty(), "switching keys sends nothing")
        compose.onNodeWithText("Send to Claude").performClick()
        compose.waitForIdle()
        assertEquals(1, client.bodies.size)
    }

    @Test fun `after a spend limit the other key is offered, and Send is still the tap that sends`() {
        val client = RecordingClient(DigestCallResult.Failed(DigestProblem.SPEND_LIMIT))
        val controller = controller(client, twoKeys = true)
        show(controller)
        compose.onNodeWithText("Prepare a digest").performScrollTo().performClick()
        compose.onNodeWithText("Send to Claude").performClick()
        compose.waitForIdle()
        assertEquals(1, client.bodies.size)
        compose.onNodeWithText("Try with Personal").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("What will be sent").assertExists()
        compose.onNodeWithText("Personal (sk-ant-api03\u20260000)").assertExists()
        assertEquals(1, client.bodies.size, "the offer itself sends nothing")
    }
}
