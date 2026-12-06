package codes.godwill.themis.screenshots

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.R
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.ThemisActions
import codes.godwill.themis.ui.ThemisAppContent
import codes.godwill.themis.ui.adaptive.Hinge
import codes.godwill.themis.ui.adaptive.LocalHingeOverride
import codes.godwill.themis.ui.adaptive.LocalIgnoreWindowPosture
import codes.godwill.themis.ui.components.ThemisMark
import codes.godwill.themis.ui.components.ThemisWordmark
import codes.godwill.themis.ui.components.drawThemisMark
import codes.godwill.themis.ui.format.displayName
import codes.godwill.themis.ui.model.Figure
import codes.godwill.themis.ui.model.FailureReason
import codes.godwill.themis.ui.model.LoadState
import codes.godwill.themis.ui.preview.SampleData
import codes.godwill.themis.ui.preview.SampleMeaning
import codes.godwill.themis.ui.preview.sampleAppState
import codes.godwill.themis.ui.model.AccountsPromptUi
import codes.godwill.themis.ui.screens.AccountsScreen
import codes.godwill.themis.ui.screens.EntryListScreen
import codes.godwill.themis.ui.screens.InsightsScreen
import codes.godwill.themis.ui.screens.MonthOverviewScreen
import codes.godwill.themis.ui.screens.TransactionDetailScreen
import codes.godwill.themis.ui.theme.Appearance
import codes.godwill.themis.ui.theme.BrandColors
import codes.godwill.themis.ui.theme.LocalAppearance
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.Skin
import codes.godwill.themis.ui.theme.ThemeMode
import codes.godwill.themis.ui.theme.ThemisTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The money screens (home, insights, the entries behind a figure, a transaction's detail, your
 * accounts) and the brand (mark, wordmark, launcher, splash), with made-up data, in every skin,
 * light and dark, on the outer screen, unfolded (two panes, a payment open), in tabletop and at
 * the largest font scale. Files under money/.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, sdk = [35])
class MoneyShots {
    @get:Rule val compose = createEmptyComposeRule()

    private val looks = Skin.entries.flatMap { s -> listOf(false, true).map { d -> s to d } }

    private fun Pair<Skin, Boolean>.tag() = "${first.name.lowercase()}_${if (second) "dark" else "light"}"

    /** As [shoot], with a step (a tap) between the first frame and the capture. */
    private fun shot(
        name: String,
        device: Device = Device.OUTER,
        dark: Boolean = false,
        skin: Skin = Skin.INK,
        fontScale: Float = 1f,
        then: (ComposeTestRule.() -> Unit)? = null,
        content: @Composable () -> Unit,
    ) {
        RuntimeEnvironment.setQualifiers(device.qualifiers + (if (dark) "-night" else "-notnight") + "-xxhdpi")
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller.get().setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalAppearance provides Appearance(mode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT, skin = skin),
                LocalReducedMotion provides true,
                LocalDensity provides Density(density.density, fontScale),
                LocalIgnoreWindowPosture provides true,
            ) {
                ThemisTheme {
                    Surface(color = MaterialTheme.colorScheme.surface) {
                        if (device == Device.COMPONENT) content() else Box(Modifier.fillMaxSize()) { content() }
                    }
                }
            }
        }
        compose.waitForIdle()
        then?.invoke(compose)
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("$SHOTS/money/$name.png")
        controller.pause().stop().destroy()
    }

    private val firstTitle by lazy { SampleData.rows.first { it.title != null }.title!!.let(::displayName) }

    private val openFirst: ComposeTestRule.() -> Unit = {
        val target = hasContentDescription(firstTitle, substring = true) and hasClickAction()
        onAllNodes(hasScrollAction()).onFirst().performScrollToNode(target)
        onAllNodes(target).onFirst().performClick()
        // Back to the top, so the pane shows the month and the detail side by side.
        onAllNodes(hasScrollAction()).onFirst().performScrollToIndex(0)
    }

    @Composable
    private fun App(hinge: Hinge? = null, state: codes.godwill.themis.ui.ThemisAppState = sampleAppState()) {
        CompositionLocalProvider(LocalHingeOverride provides hinge) { ThemisAppContent(state, ThemisActions()) }
    }

    @Test fun home() = looks.forEach { l -> shot("home_${l.tag()}", dark = l.second, skin = l.first) { App() } }

    @Test fun homeScrolled() = looks.forEach { l ->
        shot("home_rows_${l.tag()}", dark = l.second, skin = l.first) {
            MonthOverviewScreen(
                SampleData.overview, {}, {}, {}, {}, {}, {},
                listState = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = 4),
            )
        }
    }

    @Test fun homeLargestFont() = listOf(Skin.INK, Skin.BOLD).forEach { s ->
        shot("home_font_2x_${s.name.lowercase()}", skin = s, fontScale = 2f) { App() }
    }

    @Test fun homeFiltered() = shot("home_filtered_ink_light") {
        MonthOverviewScreen(SampleData.overview, {}, {}, {}, {}, {}, {}, filter = Figure.MONEY_IN)
    }

    @Test fun homeEmpty() = listOf(false, true).forEach { d ->
        shot("home_empty_${if (d) "dark" else "light"}", dark = d, skin = Skin.NOIR) {
            MonthOverviewScreen(SampleData.overview.copy(days = emptyList()), {}, {}, {}, {}, {}, {})
        }
    }

    @Test fun loadingAndError() {
        shot("home_loading_bold_light", skin = Skin.BOLD) { App(state = sampleAppState(LoadState.Loading)) }
        shot("home_error_ink_dark", dark = true) { App(state = sampleAppState(LoadState.Failed(FailureReason.READ_FAILED))) }
    }

    @Test fun inner() = looks.forEach { l -> shot("inner_${l.tag()}", Device.INNER, dark = l.second, skin = l.first, then = openFirst) { App() } }

    @Test fun tabletop() = listOf(Skin.INK, Skin.NOIR).forEach { s ->
        shot("tabletop_${s.name.lowercase()}", Device.INNER, dark = s == Skin.NOIR, skin = s, then = openFirst) {
            App(Hinge(left = 0.dp, top = 402.dp, right = 791.dp, bottom = 418.dp, vertical = false, separating = true, halfOpened = true))
        }
    }

    @Test fun detail() = looks.forEach { l ->
        shot("detail_${l.tag()}", dark = l.second, skin = l.first) {
            val d = SampleData.details.values.first { it.row.unlabelled }
            TransactionDetailScreen(d, {}, {}, onBack = {})
        }
    }

    @Test fun detailLabelled() = shot("detail_labelled_ink_light") {
        val d = SampleData.details.values.first { it.row.category != null }
        TransactionDetailScreen(d, {}, {}, onBack = {})
    }

    @Test fun detailTransfer() = shot("detail_transfer_noir_dark", dark = true, skin = Skin.NOIR) {
        val d = SampleData.details.values.firstOrNull { it.transferPartner != null } ?: SampleData.details.values.first()
        TransactionDetailScreen(d, {}, {}, onBack = {})
    }

    @Test fun detailLargestFont() = shot("detail_font_2x_ink_light", fontScale = 2f) {
        TransactionDetailScreen(SampleData.details.values.first { it.row.unlabelled }, {}, {}, onBack = {})
    }

    @Test fun insights() = looks.forEach { l ->
        shot("insights_${l.tag()}", dark = l.second, skin = l.first) {
            InsightsScreen(SampleMeaning.insights, SampleMeaning.today, {}, {}, {})
        }
    }

    @Test fun insightsCharts() = looks.forEach { l ->
        shot("insights_charts_${l.tag()}", dark = l.second, skin = l.first) {
            val ins = SampleMeaning.insights
            // month, headline title, the headline cards, then the sections: open on the first with a chart.
            val first = 2 + ins.headline.size.coerceAtLeast(1) + ins.sections.indexOfFirst { it.charts.isNotEmpty() }.coerceAtLeast(0)
            InsightsScreen(
                ins, SampleMeaning.today, {}, {}, {},
                listState = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = first),
            )
        }
    }

    @Test fun insightsEmptyAndFont() {
        shot("insights_empty_bold_dark", dark = true, skin = Skin.BOLD) { InsightsScreen(SampleMeaning.emptyInsights, SampleMeaning.today, {}, {}, {}) }
        shot("insights_font_2x_ink_light", fontScale = 2f) { InsightsScreen(SampleMeaning.insights, SampleMeaning.today, {}, {}, {}) }
    }

    @Test fun entryList() = looks.forEach { l ->
        shot("list_${l.tag()}", dark = l.second, skin = l.first) {
            EntryListScreen(SampleMeaning.sumFigure, SampleMeaning.insights, SampleMeaning.today, {}, {})
        }
    }

    @Test fun entryListDerived() = shot("list_derived_ink_light") {
        EntryListScreen(SampleMeaning.derivedFigure ?: SampleMeaning.sumFigure, SampleMeaning.insights, SampleMeaning.today, {}, {})
    }

    @Test fun accounts() = listOf(Skin.INK to false, Skin.NOIR to true, Skin.BOLD to false).forEach { l ->
        shot("accounts_${l.tag()}", dark = l.second, skin = l.first) { AccountsScreen(AccountsPromptUi(), { _, _ -> }, {}) }
    }

    @Test fun appearanceLargestFont() = shot("appearance_font_2x_ink_light", fontScale = 2f) {
        codes.godwill.themis.ui.components.AppearanceSection(Appearance(), {}, {}, {}, Modifier.padding(top = 24.dp))
    }

    @Test fun brand() {
        shot("brand_marks", Device.COMPONENT) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                ThemisWordmark()
                ThemisWordmark(style = MaterialTheme.typography.titleLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    ThemisMark(size = 16.dp); ThemisMark(size = 24.dp); ThemisMark(size = 48.dp); ThemisMark(size = 96.dp)
                }
            }
        }
        shot("launcher", Device.COMPONENT) {
            Row(Modifier.padding(24.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                for (shape in listOf(CircleShape, RoundedCornerShape(36.dp))) {
                    Box(Modifier.size(120.dp).clip(shape)) {
                        Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.size(120.dp))
                        Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.size(120.dp))
                    }
                }
                Box(Modifier.size(120.dp).clip(CircleShape).background(Color(0xFFDCE6F2))) {
                    Image(painterResource(R.drawable.ic_launcher_monochrome), null, Modifier.size(120.dp), colorFilter = ColorFilter.tint(Color(0xFF1B3A5C)))
                }
            }
        }
        for (dark in listOf(false, true)) {
            shot("splash_${if (dark) "dark" else "light"}", Device.COMPONENT, dark = dark) {
                val bg = if (dark) Color(0xFF151110) else Color(BrandColors.RED)
                val mark = if (dark) Color(0xFFFF6A5C) else Color.White
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Frames of the splash: the beam lands tilted and rocks to level.
                    for (tilt in listOf(-16f, 10f, -4.5f, 0f)) {
                        androidx.compose.foundation.Canvas(Modifier.size(width = 72.dp, height = 140.dp).clip(RoundedCornerShape(16.dp))) {
                            drawRect(bg)
                            val s = 56.dp.toPx()
                            val left = (size.width - s) / 2
                            val top = (size.height - s) / 2
                            inset(left, top, size.width - left - s, size.height - top - s) { drawThemisMark(mark, tilt) }
                        }
                    }
                    // The real splash drawable (res/drawable/splash_mark.xml), level.
                    Box(Modifier.size(width = 72.dp, height = 140.dp).clip(RoundedCornerShape(16.dp)).background(bg), contentAlignment = Alignment.Center) {
                        Image(painterResource(R.drawable.splash_mark), null, Modifier.size(120.dp))
                    }
                }
            }
        }
    }
}
