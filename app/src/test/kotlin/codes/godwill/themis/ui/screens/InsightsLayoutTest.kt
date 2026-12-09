package codes.godwill.themis.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import org.robolectric.Robolectric
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.AppTab
import codes.godwill.themis.ui.insightsTakesBothPanes
import codes.godwill.themis.ui.preview.SampleStory
import codes.godwill.themis.ui.theme.ThemisTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Insights on the unfolded screen: two columns where the panes are one flat surface, the list pane
 * alone when the fold runs between them, and the owner's place kept when the phone folds or opens.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class, sdk = [35], qualifiers = "w900dp-h1600dp")
class InsightsLayoutTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun `insights takes both panes only when no fold runs between them`() {
        assertTrue(insightsTakesBothPanes(AppTab.INSIGHTS, page = null, somethingSelected = false, split = false))
        assertFalse(insightsTakesBothPanes(AppTab.INSIGHTS, page = null, somethingSelected = false, split = true))
        assertFalse(insightsTakesBothPanes(AppTab.INSIGHTS, page = "figure:x", somethingSelected = false, split = false))
        assertFalse(insightsTakesBothPanes(AppTab.INSIGHTS, page = null, somethingSelected = true, split = false))
        assertFalse(insightsTakesBothPanes(AppTab.MONTH, page = null, somethingSelected = false, split = false))
    }

    @Test fun `the anchor follows a card into the columns and back`() {
        val narrow = insightsKeys(empty = false, hero = true, wide = false, blocks = listOf("moved", "where", "calendar"))
        val wide = insightsKeys(empty = false, hero = true, wide = true, blocks = listOf("moved", "where", "calendar"))
        assertEquals(listOf("month", "hero", "moved", "where", "calendar", "on-device", "end"), narrow)
        assertEquals(listOf("month", "hero", "columns", "on-device", "end"), wide)
        assertEquals(2, insightsAnchor("calendar", wide))
        assertEquals(2, insightsAnchor("columns", narrow))
        assertEquals(1, insightsAnchor("hero", wide))
        assertEquals(3, insightsAnchor("on-device", wide))
        assertNull(insightsAnchor(null, wide))
    }

    @Test fun `unfolding keeps the owner's place`() {
        var width by mutableStateOf(411.dp)
        val list = LazyListState()
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            ThemisTheme {
                Box(Modifier.width(width).fillMaxHeight()) {
                    InsightsScreen(SampleStory.insights, SampleStory.today, {}, {}, {}, listState = list)
                }
            }
        }
        compose.waitForIdle()
        compose.onNode(hasScrollToKeyAction()).performScrollToKey("calendar")
        compose.waitForIdle()
        assertEquals("calendar", list.layoutInfo.visibleItemsInfo.first().key)
        width = 900.dp
        compose.waitForIdle()
        assertEquals("columns", list.layoutInfo.visibleItemsInfo.first().key)
        width = 411.dp
        compose.waitForIdle()
        assertEquals("moved", list.layoutInfo.visibleItemsInfo.first().key)
        activity.pause().stop().destroy()
    }

    @Test fun `a finished first month is told in the past tense`() {
        var past = ""
        var now = ""
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            ThemisTheme {
                val charts = SampleStory.thin.charts!!
                past = headlineSentence(charts, current = false)
                now = headlineSentence(charts, current = true)
            }
        }
        compose.waitForIdle()
        assertTrue(past, past.startsWith("Your first month with Themis"))
        assertFalse(past, past.contains("so far") || past.contains("shaping up"))
        assertTrue(now, now.contains("shaping up"))
        activity.pause().stop().destroy()
    }
}
