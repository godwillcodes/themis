package codes.godwill.themis.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.model.NudgeLevelUi
import codes.godwill.themis.ui.model.NudgesUi
import codes.godwill.themis.ui.preview.SampleData
import codes.godwill.themis.ui.preview.SampleFlows
import codes.godwill.themis.ui.screens.SettingsActions
import codes.godwill.themis.ui.screens.SettingsScreen
import codes.godwill.themis.ui.screens.SettingsSection
import codes.godwill.themis.ui.screens.TransactionDetailScreen
import codes.godwill.themis.ui.screens.parts.FlowCard
import codes.godwill.themis.ui.screens.parts.NudgeRows
import codes.godwill.themis.ui.theme.Appearance
import codes.godwill.themis.ui.theme.Skin
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The firmer-prompts settings and the ride question, with made-up data. The settings rows as the
 * notifications card shows them on the outer screen (Ink light, Noir dark, the largest font), each
 * level once; the whole settings page on the inner screen with notifications open; and a
 * first-time send's detail asking "Was this a ride?". Files under notif/.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, sdk = [35])
class NotifShots {
    @get:Rule val compose = createEmptyComposeRule()

    private fun nudges(level: NudgeLevelUi = NudgeLevelUi.FIRM, daily: Boolean = true) =
        NudgesUi(level, dailyOn = daily, dailyMinute = 20 * 60 + 30, balanceCheck = true)

    @Composable
    private fun Card(n: NudgesUi) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = Spacing.x2)) {
            FlowCard(Modifier.fillMaxWidth().padding(horizontal = Spacing.x2)) {
                NudgeRows(n, {}, { _, _ -> }, {})
            }
        }
    }

    @Test fun firmLight() = compose.shoot("notif/nudges_firm_outer_ink_light") { Card(nudges()) }

    @Test fun relentlessDark() = compose.shoot("notif/nudges_relentless_outer_noir_dark", dark = true, skin = Skin.NOIR) {
        Card(nudges(NudgeLevelUi.RELENTLESS))
    }

    @Test fun gentleBold() = compose.shoot("notif/nudges_gentle_outer_bold_light", skin = Skin.BOLD) { Card(nudges(NudgeLevelUi.GENTLE, daily = false)) }

    @Test fun firmFont2x() = compose.shoot("notif/nudges_firm_outer_ink_font2x", fontScale = 2f) { Card(nudges()) }

    @Test fun settingsInner() = compose.shoot("notif/settings_notifications_inner_bold_light", Device.INNER, skin = Skin.BOLD) {
        SettingsScreen(
            SampleFlows.settings(Appearance(mode = ThemeMode.LIGHT, skin = Skin.BOLD)),
            SettingsActions(),
            onBack = {},
            wide = true,
            today = SampleFlows.today,
            initialSection = SettingsSection.NOTIFICATIONS,
        )
    }

    @Test fun settingsInnerDark() = compose.shoot("notif/settings_notifications_inner_noir_dark", Device.INNER, dark = true, skin = Skin.NOIR) {
        SettingsScreen(
            SampleFlows.settings(Appearance(mode = ThemeMode.DARK, skin = Skin.NOIR)),
            SettingsActions(),
            onBack = {},
            wide = true,
            today = SampleFlows.today,
            initialSection = SettingsSection.NOTIFICATIONS,
        )
    }

    private val ride get() = SampleData.details.values.first { it.row.title == "JANE EXAMPLE" }.let { it.copy(row = it.row.copy(category = null), askRide = true) }

    @Test fun rideLight() = compose.shoot("notif/ride_detail_outer_ink_light") { TransactionDetailScreen(ride, {}, {}, onBack = {}) }

    @Test fun rideDark() = compose.shoot("notif/ride_detail_outer_noir_dark", dark = true, skin = Skin.NOIR) { TransactionDetailScreen(ride, {}, {}, onBack = {}) }

    @Test fun rideInner() = compose.shoot("notif/ride_detail_inner_bold_light", Device.INNER, skin = Skin.BOLD) { TransactionDetailScreen(ride, {}, {}, onBack = {}) }

    @Test fun rideFont2x() = compose.shoot("notif/ride_detail_outer_ink_font2x", fontScale = 2f) { TransactionDetailScreen(ride, {}, {}, onBack = {}) }
}
