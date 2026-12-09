package codes.godwill.themis.screenshots.digest

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.digest.SummaryKind
import codes.godwill.themis.digest.ApiKey
import codes.godwill.themis.digest.DigestCallResult
import codes.godwill.themis.digest.DigestClient
import codes.godwill.themis.digest.DigestController
import codes.godwill.themis.digest.DigestFeature
import codes.godwill.themis.digest.LocalDigest
import codes.godwill.themis.ui.ThemisActions
import codes.godwill.themis.ui.ThemisAppContent
import codes.godwill.themis.ui.adaptive.LocalIgnoreWindowPosture
import codes.godwill.themis.ui.preview.sampleAppState
import androidx.compose.runtime.Composable
import codes.godwill.themis.digest.DigestProblem
import codes.godwill.themis.digest.DigestStep
import codes.godwill.themis.digest.DigestTestData
import codes.godwill.themis.digest.InMemoryDigestPreferences
import codes.godwill.themis.digest.InMemoryDigestStore
import codes.godwill.themis.digest.MorningChoice
import codes.godwill.themis.digest.SoftwareAead
import codes.godwill.themis.digest.StoredDigest
import codes.godwill.themis.digest.key.AiKeyRing
import codes.godwill.themis.digest.ui.DigestPage
import codes.godwill.themis.digest.ui.PageFocus
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.theme.Appearance
import codes.godwill.themis.ui.theme.LocalAppearance
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.Skin
import codes.godwill.themis.ui.theme.ThemeMode
import codes.godwill.themis.ui.theme.ThemisTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.nio.file.Files

/**
 * The connected build's AI digest screens with made-up data, every scene in every look that
 * matters: the outer screen in light and dark, the inner (unfolded) screen in light and dark, the
 * largest font (2.0), the Noir skin in dark and the Bold skin in light, and the whole page on a
 * tall outer screen. Files under digest/<scene>/. Run with `./gradlew :app:recordDigestScreenshots`.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, sdk = [35])
class DigestShots {
    @get:Rule val compose = createEmptyComposeRule()

    private class Look(val name: String, val qualifiers: String, val dark: Boolean = false, val skin: Skin = Skin.INK, val fontScale: Float = 1f)

    private val looks = listOf(
        Look("outer_light", "w411dp-h900dp-port"),
        Look("outer_dark", "w411dp-h900dp-port", dark = true),
        Look("inner_light", "w791dp-h820dp-land"),
        Look("inner_dark", "w791dp-h820dp-land", dark = true),
        Look("outer_font_2x", "w411dp-h900dp-port", fontScale = 2f),
        Look("outer_noir_dark", "w411dp-h900dp-port", dark = true, skin = Skin.NOIR),
        Look("outer_bold_light", "w411dp-h900dp-port", skin = Skin.BOLD),
        Look("outer_full", "w411dp-h2400dp-port"),
    )

    /** One scene: a fresh controller driven into its state, shown on the page opened at [focus]. */
    private class Scene(val controller: DigestController, val focus: PageFocus = PageFocus.DIGEST)

    @OptIn(ExperimentalRoborazziApi::class)
    private fun shots(name: String, scene: () -> Scene) {
        for (look in looks) {
            val s = scene()
            RuntimeEnvironment.setQualifiers(look.qualifiers + (if (look.dark) "-night" else "-notnight") + "-xxhdpi")
            val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
            activity.get().setContent {
                val appearance = Appearance(mode = if (look.dark) ThemeMode.DARK else ThemeMode.LIGHT, skin = look.skin)
                val density = LocalDensity.current
                CompositionLocalProvider(
                    LocalAppearance provides appearance,
                    LocalReducedMotion provides true,
                    LocalDensity provides Density(density.density, look.fontScale),
                ) {
                    ThemisTheme {
                        Surface(color = MaterialTheme.colorScheme.surface) {
                            val state by s.controller.state.collectAsStateWithLifecycle()
                            DigestPage(state, s.controller, s.focus, onBack = {})
                        }
                    }
                }
            }
            compose.waitForIdle()
            captureScreenRoboImage("build/outputs/roborazzi/digest/$name/${look.name}.png")
            activity.pause().stop().destroy()
        }
    }

    // ---- The scenes ----

    @Test fun home() = shots("home") { Scene(controller(history = sampleHistory(), twoKeys = true, morning = MorningChoice(daily = true, weekly = true))) }

    @Test fun homeFirstTime() = shots("home_first") { Scene(controller()) }

    @Test fun homeNoKey() = shots("home_no_key") { Scene(controller(keys = 0)) }

    @Test fun readingDay() = shots("reading_day") { Scene(controller(history = sampleHistory()), PageFocus.SUMMARIES) }

    @Test fun readingMonth() = shots("reading_month") {
        Scene(controller(history = sampleHistory().filter { it.kind == SummaryKind.MONTH || it.kind == SummaryKind.MONTH_SO_FAR }), PageFocus.SUMMARIES)
    }

    @Test fun justMade() = shots("just_made") {
        val c = controller(history = sampleHistory().drop(1), client = ReplyClient())
        c.prepare()
        c.send((c.state.value.step as DigestStep.Preview).id)
        Scene(c)
    }

    @Test fun preview() = shots("preview") {
        val c = controller(twoKeys = true)
        c.prepare()
        Scene(c)
    }

    @Test fun sending() = shots("sending") {
        val c = controller(client = HangingClient())
        c.prepare()
        c.send((c.state.value.step as DigestStep.Preview).id)
        Scene(c)
    }

    @Test fun failedTimeout() = shots("failed_timeout") {
        val c = controller(history = sampleHistory(), client = FailingClient(DigestProblem.TIMED_OUT))
        c.prepare()
        c.send((c.state.value.step as DigestStep.Preview).id)
        Scene(c)
    }

    @Test fun failedOfferOtherKey() = shots("failed_other_key") {
        val c = controller(history = sampleHistory(), twoKeys = true, client = FailingClient(DigestProblem.SPEND_LIMIT))
        c.prepare()
        c.send((c.state.value.step as DigestStep.Preview).id)
        Scene(c)
    }

    @Test fun keys() = shots("keys") {
        val c = controller(twoKeys = true, client = CheckingClient())
        val ids = c.state.value.keys.keys.map { it.id }
        ids.forEach(c::testKey)
        Scene(c, PageFocus.KEYS)
    }

    @Test fun keysEmpty() = shots("keys_empty") { Scene(controller(keys = 0), PageFocus.KEYS) }

    @Test fun morning() = shots("morning") { Scene(controller(morning = MorningChoice(daily = true)), PageFocus.MORNING) }

    @Test fun morningConsent() = shots("morning_consent") {
        val c = controller()
        c.previewMorning(MorningChoice(daily = true, weekly = true))
        Scene(c, PageFocus.MORNING)
    }

    /**
     * The digest as the app shows it on the unfolded phone: inside the shell, beside the rail,
     * taking both panes (the shell's wide page), so the summaries and the one being read sit side by side.
     */
    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun innerInShell() {
        for ((name, dark) in listOf("inner_shell_light" to false, "inner_shell_dark" to true)) {
            val c = controller(history = sampleHistory(), twoKeys = true, morning = MorningChoice(daily = true, weekly = true))
            val feature = object : DigestFeature {
                override val available = true

                @Composable override fun SettingsEntry(onOpen: () -> Unit) = Unit

                @Composable override fun Page(onBack: () -> Unit) {
                    val state by c.state.collectAsStateWithLifecycle()
                    DigestPage(state, c, PageFocus.SUMMARIES, onBack = onBack)
                }

                @Composable override fun KeysPage(onBack: () -> Unit) = Unit
            }
            RuntimeEnvironment.setQualifiers("w791dp-h820dp-land" + (if (dark) "-night" else "-notnight") + "-xxhdpi")
            val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
            activity.get().setContent {
                CompositionLocalProvider(
                    LocalAppearance provides Appearance(mode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT),
                    LocalReducedMotion provides true,
                    LocalDigest provides feature,
                    LocalIgnoreWindowPosture provides true,
                ) {
                    ThemisTheme {
                        Surface(color = MaterialTheme.colorScheme.surface) {
                            ThemisAppContent(sampleAppState().copy(openDigest = true), ThemisActions())
                        }
                    }
                }
            }
            compose.waitForIdle()
            captureScreenRoboImage("build/outputs/roborazzi/digest/home/$name.png")
            activity.pause().stop().destroy()
        }
    }

    /** Settings with "Where you paid" and the AI rows side by side in the one slot they share. */
    @Test fun settingsWithPlaces() {
        val looks = listOf(
            Triple("settings_places_outer_light", "w411dp-h1500dp-port", false),
            Triple("settings_places_outer_dark", "w411dp-h1500dp-port", true),
            Triple("settings_places_inner_light", "w791dp-h1100dp-land", false),
        )
        for ((name, qualifiers, dark) in looks) {
            val c = controller(history = sampleHistory(), twoKeys = true, morning = MorningChoice(daily = true, weekly = true))
            RuntimeEnvironment.setQualifiers(qualifiers + (if (dark) "-night" else "-notnight") + "-xxhdpi")
            val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
            activity.get().setContent {
                val appearance = Appearance(mode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT)
                CompositionLocalProvider(LocalAppearance provides appearance, LocalReducedMotion provides true) {
                    ThemisTheme {
                        Surface(color = MaterialTheme.colorScheme.surface) {
                            val state by c.state.collectAsStateWithLifecycle()
                            codes.godwill.themis.ui.screens.SettingsScreen(
                                codes.godwill.themis.ui.preview.SampleFlows.settings(appearance),
                                codes.godwill.themis.ui.screens.SettingsActions(),
                                onBack = {},
                                wide = qualifiers.contains("land"),
                                today = codes.godwill.themis.ui.preview.SampleFlows.today,
                                digestEntry = {
                                    codes.godwill.themis.places.PlacesEntry(
                                        codes.godwill.themis.places.PlacesUi(enabled = true, foreground = true, precise = true, background = true, saved = 42),
                                        onOpen = {},
                                    )
                                    codes.godwill.themis.digest.ui.DigestSettingsRows(state, onOpen = {})
                                },
                            )
                        }
                    }
                }
            }
            compose.waitForIdle()
            captureScreenRoboImage("build/outputs/roborazzi/digest/settings/$name.png")
            activity.pause().stop().destroy()
        }
    }

    // ---- Made-up data ----

    private fun controller(
        history: List<StoredDigest> = emptyList(),
        keys: Int = 1,
        twoKeys: Boolean = false,
        client: DigestClient = ReplyClient(),
        morning: MorningChoice = MorningChoice(),
    ): DigestController {
        val ring = AiKeyRing(Files.createTempDirectory("themis-digest-shots").toFile(), SoftwareAead())
        if (keys > 0) ring.add("Personal", DigestTestData.KEY_A.toCharArray())
        if (twoKeys) ring.add("Work", DigestTestData.KEY_B.toCharArray())
        val store = InMemoryDigestStore()
        history.reversed().forEach(store::save)
        return DigestController(
            CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), { DigestTestData.inputs(it) },
            ring, client, store, InMemoryDigestPreferences(morning = morning), { DigestTestData.asOf },
            io = Dispatchers.Unconfined,
        )
    }

    private class ReplyClient : DigestClient {
        override val canSend = true
        override suspend fun send(body: String, key: ApiKey): DigestCallResult = DigestCallResult.Reply(
            """{"observations":["Spending this month came to {total.spending}, a calm stretch so far.","Most of it went on groceries and a send to a friend; the rest was small stuff.","No fees worth worrying about."]}""",
            1_800, 120,
        )
    }

    private class HangingClient : DigestClient {
        override val canSend = true
        override suspend fun send(body: String, key: ApiKey): DigestCallResult = awaitCancellation()
    }

    private class FailingClient(val problem: DigestProblem) : DigestClient {
        override val canSend = true
        override suspend fun send(body: String, key: ApiKey): DigestCallResult = DigestCallResult.Failed(problem)
    }

    /** The first key tested works; the next is turned down. */
    private class CheckingClient : DigestClient {
        private var calls = 0
        override val canSend = true
        override suspend fun send(body: String, key: ApiKey): DigestCallResult = DigestCallResult.Failed(DigestProblem.NOT_AVAILABLE)
        override suspend fun check(key: ApiKey, modelId: String): DigestProblem? = if (calls++ == 0) null else DigestProblem.KEY_REJECTED
    }

    /** Four summaries, newest first, written as the app keeps them: the figures already filled in. */
    private fun sampleHistory(): List<StoredDigest> = listOf(
        StoredDigest(
            observations = listOf(
                "Yesterday came to KSh 2,340, and most of it went in one stop: KSh 1,850 at Naivas Westlands just after six. A proper weekend shop.",
                "Getting around cost KSh 360, all of it on matatus. Your legs did the rest.",
                "Fees stayed small at KSh 23, every one of them on Airtel Money.",
                "Nothing came in, which is normal for a Saturday.",
            ),
            madeAtMs = DigestTestData.ms(2026, 12, 6, 8), modelId = "claude-haiku-5-5", month = "2026-12", dropped = 0,
            costMicroUsd = 1_240, kind = SummaryKind.DAY, from = "2026-12-05", to = "2026-12-05", automatic = true,
        ),
        StoredDigest(
            observations = listOf(
                "December so far comes to KSh 9,870, a calm start next to November.",
                "Eating out leads at KSh 3,150, just ahead of groceries at KSh 2,890.",
            ),
            madeAtMs = DigestTestData.ms(2026, 12, 4, 14), modelId = "claude-sonnet-5-5", month = "2026-12", dropped = 0,
            costMicroUsd = 18_400, kind = SummaryKind.MONTH_SO_FAR, from = "2026-12-01", to = "2026-12-04", automatic = false,
        ),
        StoredDigest(
            observations = listOf(
                "November came to KSh 61,250, and food took the crown at KSh 18,400, or 30% of the month.",
                "Your salary of KSh 85,000 landed on payday, so the month closed KSh 23,750 ahead.",
                "Subscriptions crept up to KSh 2,150 after a new streaming plan joined the line-up.",
                "Fees came to KSh 640, mostly on Airtel Money sends to Jane Example.",
            ),
            madeAtMs = DigestTestData.ms(2026, 12, 1, 8), modelId = "claude-haiku-5-5", month = "2026-11", dropped = 1,
            costMicroUsd = 2_960, kind = SummaryKind.MONTH, from = "2026-11-01", to = "2026-11-30", automatic = true,
        ),
        StoredDigest(
            observations = listOf(
                "Your week came to KSh 14,920, about 18% less than the week before. Food led the way at KSh 6,410.",
                "The biggest single payment was KSh 3,200 to Jane Example on Wednesday.",
                "Transport held steady at KSh 1,480, close to your usual.",
            ),
            madeAtMs = DigestTestData.ms(2026, 11, 30, 8), modelId = "claude-haiku-5-5", month = "2026-11", dropped = 0,
            costMicroUsd = 1_760, kind = SummaryKind.WEEK, from = "2026-11-23", to = "2026-11-29", automatic = true,
        ),
    )
}
