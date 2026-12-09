package codes.godwill.themis.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.AppTab
import codes.godwill.themis.ui.ThemisActions
import codes.godwill.themis.ui.ThemisAppContent
import codes.godwill.themis.ui.adaptive.LocalIgnoreWindowPosture
import codes.godwill.themis.ui.model.BackupProblem
import codes.godwill.themis.ui.model.BackupStatusUi
import codes.godwill.themis.ui.model.PermissionState
import codes.godwill.themis.ui.model.Flow
import codes.godwill.themis.ui.model.PickerSubject
import codes.godwill.themis.ui.model.LedgerUiMapper
import codes.godwill.themis.ui.model.ReviewQueueUi
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.preview.SampleData
import codes.godwill.themis.ui.preview.SampleFlows
import codes.godwill.themis.ui.preview.SampleMeaning
import codes.godwill.themis.ui.preview.sampleAppState
import codes.godwill.themis.ui.screens.CategoryPickerContent
import codes.godwill.themis.ui.screens.FirstRunScreen
import codes.godwill.themis.ui.screens.LockScreen
import codes.godwill.themis.ui.screens.MessageReadingScreen
import codes.godwill.themis.ui.screens.OnboardingScreen
import codes.godwill.themis.ui.screens.ReviewQueueScreen
import codes.godwill.themis.ui.screens.SettingsActions
import codes.godwill.themis.ui.screens.SettingsScreen
import codes.godwill.themis.ui.screens.SettingsSection
import codes.godwill.themis.ui.screens.parts.flowCardColor
import codes.godwill.themis.ui.theme.Appearance
import codes.godwill.themis.ui.theme.Skin
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The flow screens with made-up data: onboarding, the first-run pass, "What was this for?",
 * Review, the lock, Settings and message reading. Each in four looks: the outer screen in Ink
 * light, the outer screen in Noir dark, the inner (unfolded) screen in Bold light, and the outer
 * screen at the largest font (2.0). Files under flows/.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, sdk = [35])
class FlowShots {
    @get:Rule val compose = createEmptyComposeRule()

    private data class Look(val suffix: String, val device: Device, val dark: Boolean, val skin: Skin, val fontScale: Float = 1f)

    private val looks = listOf(
        Look("outer_ink_light", Device.OUTER, false, Skin.INK),
        Look("outer_noir_dark", Device.OUTER, true, Skin.NOIR),
        Look("inner_bold_light", Device.INNER, false, Skin.BOLD),
        Look("outer_ink_font2x", Device.OUTER, false, Skin.INK, 2f),
    )

    /** Renders [content] in every look as flows/[name]_<look>.png. [content] is told whether it is on the inner screen. */
    private fun all(name: String, only: Set<String>? = null, content: @Composable (Look) -> Unit) {
        looks.filter { only == null || it.suffix in only }.forEach { look ->
            compose.shoot("flows/${name}_${look.suffix}", look.device, look.dark, look.skin, fontScale = look.fontScale) { content(look) }
        }
    }

    private fun appearance(look: Look) = Appearance(mode = if (look.dark) ThemeMode.DARK else ThemeMode.LIGHT, skin = look.skin)

    @Test fun onboarding() = all("onboarding") { OnboardingScreen(SampleData.onboarding, {}, {}) }

    @Test fun onboardingDenied() = all("onboarding_denied", setOf("outer_ink_light", "outer_noir_dark")) {
        OnboardingScreen(SampleData.onboarding.copy(permission = PermissionState.DENIED_PERMANENTLY), {}, {})
    }

    @Test fun firstRun() = all("firstrun") { FirstRunScreen(SampleMeaning.firstRun, { _, _ -> }, {}, {}, {}, {}) }

    @Test fun firstRunReached() = all("firstrun_reached", setOf("outer_ink_light", "outer_noir_dark")) {
        FirstRunScreen(SampleMeaning.firstRunReached, { _, _ -> }, {}, {}, {}, {})
    }

    @Test fun firstRunAllSkipped() = all("firstrun_skipped", setOf("outer_ink_light")) {
        FirstRunScreen(SampleMeaning.firstRun, { _, _ -> }, {}, {}, {}, {}, hidden = SampleMeaning.firstRun.groups.map { it.id }.toSet(), skippedCount = 2)
    }

    @Test fun picker() = all("picker") { Sheet { CategoryPickerContent(SampleData.picker, onAnswer = {}, onSkip = {}) } }

    @Test fun pickerPerson() = all("picker_person", setOf("outer_ink_light", "outer_noir_dark")) {
        Sheet { CategoryPickerContent(SampleData.personPicker, onAnswer = {}, onSkip = {}) }
    }

    /** Money in, a seven-figure amount: one line at the largest font, "from" not "to". */
    @Test fun pickerLongIncoming() = all("picker_long_in", setOf("outer_ink_light", "outer_ink_font2x")) {
        val row = SampleData.personPicker.transaction!!.copy(amount = UiMoney(123_456_750), flow = Flow.IN)
        Sheet { CategoryPickerContent(SampleData.personPicker.copy(subject = PickerSubject.Transaction(row)), onAnswer = {}, onSkip = {}) }
    }

    @Test fun pickerGroup() = all("picker_group", setOf("outer_ink_light")) {
        Sheet { CategoryPickerContent(SampleMeaning.groupPicker, onAnswer = {}, onSkip = {}) }
    }

    @Test fun review() = all("review") { look ->
        if (look.device == Device.INNER) {
            CompositionLocalProvider(LocalIgnoreWindowPosture provides true) {
                ThemisAppContent(sampleAppState().copy(openTab = AppTab.REVIEW), ThemisActions())
            }
        } else {
            ReviewQueueScreen(SampleData.review, { _, _ -> }, {}, today = SampleData.overview.today)
        }
    }

    /** A probable transfer with the bank's charge inside the debit, and a confirmed pair whose amounts cannot be one move. */
    @Test fun reviewTransferGaps() = all("review_transfer_gaps") {
        val ms = { d: Int, h: Int, m: Int -> java.time.LocalDateTime.of(2026, 11, d, h, m).atZone(java.time.ZoneId.of("Africa/Nairobi")).toInstant().toEpochMilli() }
        val entries = listOf(
            SampleData.entry(31, codes.godwill.themis.core.Provider.ABSA, codes.godwill.themis.core.EventKind.ACCOUNT_DEBIT, codes.godwill.themis.core.engine.Treatment.PROBABLE_TRANSFER, 5_030, ms(27, 9, 0)),
            SampleData.entry(32, codes.godwill.themis.core.Provider.AIRTEL_MONEY, codes.godwill.themis.core.EventKind.RECEIPT, codes.godwill.themis.core.engine.Treatment.PROBABLE_TRANSFER, 5_000, ms(27, 9, 1), name = "ABSA BANK KENYA"),
            SampleData.entry(33, codes.godwill.themis.core.Provider.ABSA, codes.godwill.themis.core.EventKind.ACCOUNT_DEBIT, codes.godwill.themis.core.engine.Treatment.SPENDING, 50_000, ms(20, 10, 0)),
            SampleData.entry(34, codes.godwill.themis.core.Provider.AIRTEL_MONEY, codes.godwill.themis.core.EventKind.RECEIPT, codes.godwill.themis.core.engine.Treatment.INCOME, 100, ms(23, 18, 30), name = "JANE EXAMPLE", number = "0700000003"),
        )
        val ledger = codes.godwill.themis.core.engine.Ledger(
            entries = entries.sortedBy { it.occurredAtMs }, transfers = emptyList(), gaps = emptyList(), orphanEvidence = emptyList(),
            review = listOf(
                codes.godwill.themis.core.engine.ReviewItem(codes.godwill.themis.core.engine.ReviewReason.UNCONFIRMED_TRANSFER, listOf(SampleData.key(31), SampleData.key(32))),
                codes.godwill.themis.core.engine.ReviewItem(codes.godwill.themis.core.engine.ReviewReason.TRANSFER_PAIR_IMPOSSIBLE, listOf(SampleData.key(33), SampleData.key(34))),
            ),
        )
        ReviewQueueScreen(LedgerUiMapper.review(ledger), { _, _ -> }, {}, today = SampleData.overview.today)
    }

    @Test fun reviewEmpty() = all("review_empty", setOf("outer_ink_light", "outer_noir_dark")) {
        ReviewQueueScreen(ReviewQueueUi(emptyList()), { _, _ -> }, {}, today = SampleData.overview.today)
    }

    @Test fun lock() = all("lock") { LockScreen(cancelled = false, onUnlock = {}) }

    @Test fun lockFallback() = all("lock_fallback", setOf("outer_ink_light", "outer_noir_dark")) {
        LockScreen(cancelled = true, onUnlock = {}, offerScreenLock = true)
    }

    @Test fun settings() = all("settings") { look ->
        SettingsScreen(
            SampleFlows.settings(appearance(look)),
            SettingsActions(),
            onBack = {},
            wide = look.device == Device.INNER,
            today = SampleFlows.today,
        )
    }

    @Test fun settingsTrouble() = all("settings_trouble", setOf("outer_ink_light", "outer_noir_dark", "inner_bold_light")) { look ->
        SettingsScreen(
            SampleFlows.settings(
                appearance(look),
                backup = BackupStatusUi.Failed(BackupProblem.WRONG_PASSPHRASE),
                notifications = false,
                screenLock = false,
                reading = SampleFlows.readingNeedsALook,
            ),
            SettingsActions(),
            onBack = {},
            wide = look.device == Device.INNER,
            today = SampleFlows.today,
            initialSection = SettingsSection.LOCK,
        )
    }

    @Test fun settingsReadingWide() = all("settings_reading", setOf("inner_bold_light")) { look ->
        SettingsScreen(
            SampleFlows.settings(appearance(look), reading = SampleFlows.readingNeedsALook),
            SettingsActions(),
            onBack = {},
            wide = true,
            today = SampleFlows.today,
            initialSection = SettingsSection.READING,
        )
    }

    @Test fun messageReading() = all("reading", setOf("outer_ink_light", "outer_noir_dark", "outer_ink_font2x")) {
        MessageReadingScreen(SampleFlows.readingNeedsALook, SampleFlows.today, onBack = {}, onOpenReview = {})
    }

    /** A bottom sheet as it sits over the app: a scrim, then the sheet with the skin's corners. */
    @Composable
    private fun Sheet(content: @Composable () -> Unit) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.32f)), contentAlignment = Alignment.BottomCenter) {
            Column(
                Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .fillMaxHeight(0.92f)
                    .clip(RoundedCornerShape(topStart = Themis.tokens.shapes.bar, topEnd = Themis.tokens.shapes.bar))
                    .background(flowCardColor())
                    .padding(top = 24.dp),
            ) { content() }
        }
    }
}
