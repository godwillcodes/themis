package codes.godwill.themis.ui.design

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.data.settings.AppearanceStore
import codes.godwill.themis.ui.components.MonthHeroCard
import codes.godwill.themis.ui.model.UiMoney
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import codes.godwill.themis.data.settings.NightModeSink
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.theme.Appearance
import codes.godwill.themis.ui.theme.LocalAppearance
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.Skin
import codes.godwill.themis.ui.theme.ThemeMode
import codes.godwill.themis.ui.theme.ThemisPalette
import codes.godwill.themis.ui.theme.ThemisTheme
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals

/** The Appearance setting: saved and read back, sent to the platform, and followed by the theme at once. */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class AppearanceTest {

    @get:Rule val compose = createEmptyComposeRule()

    private fun store(folder: File) = AppearanceStore(AppearanceStore.create { File(folder, "appearance.preferences_pb") })

    @Test fun `the choice is saved and restored, with defaults until then`() = runBlocking {
        val folder = Files.createTempDirectory("themis-appearance").toFile()
        val first = store(folder)
        assertEquals(Appearance(), first.current(), "follow the phone, Ink, wallpaper off")
        first.setMode(ThemeMode.DARK)
        first.setSkin(Skin.NOIR)
        first.setMatchWallpaper(true)
        assertEquals(Appearance(ThemeMode.DARK, Skin.NOIR, matchWallpaper = true), first.current())
    }

    @Test fun `a damaged settings file reads as the defaults instead of crashing the launch`() = runBlocking {
        val folder = Files.createTempDirectory("themis-appearance").toFile()
        val file = File(folder, "appearance.preferences_pb")
        file.writeBytes(byteArrayOf(0x0a, 0x7f, 0x01, 0x02))
        val store = AppearanceStore(AppearanceStore.create { file })
        assertEquals(Appearance(), store.current())
        store.setSkin(Skin.BOLD)
        assertEquals(Skin.BOLD, store.current().skin, "and it can be written again")
    }

    @Test fun `TalkBack reads the hero's amount once, with what is still on its way`() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            CompositionLocalProvider(LocalReducedMotion provides true) {
                ThemisTheme {
                    MonthHeroCard("November", UiMoney.ksh(48_250), UiMoney.ksh(85_000), UiMoney.ksh(25), pending = UiMoney.ksh(640), onOpenSpent = {})
                }
            }
        }
        compose.waitForIdle()
        val node = compose.onNode(hasClickAction() and hasContentDescription("Spent in November", substring = true)).fetchSemanticsNode()
        val said = node.config[SemanticsProperties.ContentDescription]
        assertEquals(1, said.size, "one description, not the amount twice")
        assert(said.single().contains("six hundred and forty")) { "the pending amount is read too" }
    }

    @Test fun `the choice is handed to the platform as the app's night mode`() {
        val sent = mutableListOf<ThemeMode>()
        val sink = NightModeSink { sent += it }
        ThemeMode.entries.forEach(sink::apply)
        assertEquals(ThemeMode.entries.toList(), sent.toList())
        // The real sink does not throw under Robolectric (the system service may be a stub).
        NightModeSink.of(org.robolectric.RuntimeEnvironment.getApplication()).apply(ThemeMode.DARK)
    }

    @Test fun `the theme follows the choice, and with reduced motion it switches at once`() {
        var appearance by mutableStateOf(Appearance(mode = ThemeMode.LIGHT))
        val seen = mutableListOf<Color>()
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            CompositionLocalProvider(LocalAppearance provides appearance, LocalReducedMotion provides true) {
                ThemisTheme { seen += MaterialTheme.colorScheme.surface }
            }
        }
        compose.waitForIdle()
        val light = Color(ThemisPalette.of(Skin.INK, dark = false).scheme.surface)
        val boldDark = Color(ThemisPalette.of(Skin.BOLD, dark = true).scheme.surface)
        assertEquals(light, seen.last())
        seen.clear()
        appearance = Appearance(mode = ThemeMode.DARK, skin = Skin.BOLD)
        compose.waitForIdle()
        assertEquals(boldDark, seen.last())
        // Snapped: no colour in between was ever drawn.
        assertEquals(emptyList(), seen.filter { it != light && it != boldDark })
    }

    @Test fun `without reduced motion the switch crossfades through mixed colours and settles on the new palette`() {
        var appearance by mutableStateOf(Appearance(mode = ThemeMode.LIGHT))
        val seen = mutableListOf<Color>()
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            CompositionLocalProvider(LocalAppearance provides appearance, LocalReducedMotion provides false) {
                ThemisTheme { seen += MaterialTheme.colorScheme.surface }
            }
        }
        compose.waitForIdle()
        val light = Color(ThemisPalette.of(Skin.INK, dark = false).scheme.surface)
        val dark = Color(ThemisPalette.of(Skin.INK, dark = true).scheme.surface)
        assertEquals(light, seen.last())
        seen.clear()
        appearance = Appearance(mode = ThemeMode.DARK)
        compose.waitForIdle()
        assertEquals(dark, seen.last())
        assert(seen.any { it != light && it != dark }) { "the switch passed through mixed colours" }
    }
}
