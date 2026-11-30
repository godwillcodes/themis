package codes.godwill.themis.screenshots

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import codes.godwill.themis.ui.theme.Appearance
import codes.godwill.themis.ui.theme.FontChoice
import codes.godwill.themis.ui.theme.LocalAppearance
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.Skin
import codes.godwill.themis.ui.theme.ThemeMode
import codes.godwill.themis.ui.theme.ThemisTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment

/**
 * The screens Themis is designed for, in dp. The Pixel 10 Pro Fold's panels are 1080 x 2364 px
 * (outer) and 2076 x 2152 px (inner) (store.google.com, Pixel 10 Pro Fold specs); at the
 * Pixel's default density of 420 dpi (2.625 px per dp, an assumption: the phone's display-size
 * setting changes it) that is about 411 x 900 dp and 791 x 820 dp.
 */
enum class Device(val qualifiers: String) {
    OUTER("w411dp-h900dp-port"),
    INNER("w791dp-h820dp-land"),
    /** A component on its own, on the outer screen's width. */
    COMPONENT("w411dp-h900dp-port"),
}

/** Where every PNG goes: app/build/outputs/roborazzi (build output, never committed). */
const val SHOTS = "build/outputs/roborazzi"

/**
 * Renders [content] on [device] in the given look and saves it as [name].png. Motion is off, so
 * every count-up and chart is captured at its final, true value.
 */
fun ComposeTestRule.shoot(
    name: String,
    device: Device = Device.OUTER,
    dark: Boolean = false,
    skin: Skin = Skin.INK,
    font: FontChoice = FontChoice.Default,
    fontScale: Float = 1f,
    content: @Composable () -> Unit,
) {
    RuntimeEnvironment.setQualifiers(device.qualifiers + (if (dark) "-night" else "-notnight") + "-xxhdpi")
    val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    controller.get().setContent {
        val appearance = Appearance(mode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT, skin = skin, font = font)
        val density = LocalDensity.current
        CompositionLocalProvider(
            LocalAppearance provides appearance,
            LocalReducedMotion provides true,
            LocalDensity provides Density(density.density, fontScale),
        ) {
            ThemisTheme {
                Surface(color = MaterialTheme.colorScheme.surface) {
                    if (device == Device.COMPONENT) content() else Box(Modifier.fillMaxSize()) { content() }
                }
            }
        }
    }
    waitForIdle()
    onRoot().captureRoboImage("$SHOTS/$name.png")
    controller.pause().stop().destroy()
}
