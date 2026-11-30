package codes.godwill.themis.ui.preview

import androidx.compose.runtime.Composable
import codes.godwill.themis.lock.LockDelay
import codes.godwill.themis.ui.model.LockSettingsUi
import codes.godwill.themis.ui.model.MessageReadingUi
import codes.godwill.themis.ui.model.QuietHoursUi
import codes.godwill.themis.ui.model.SenderReadingUi
import codes.godwill.themis.ui.model.SettingsUi
import codes.godwill.themis.ui.screens.LockScreen
import codes.godwill.themis.ui.screens.MessageReadingScreen
import codes.godwill.themis.ui.screens.NoScreenLockDialog
import codes.godwill.themis.ui.screens.NotificationPermissionDialog
import codes.godwill.themis.ui.screens.SettingsActions
import codes.godwill.themis.ui.screens.SettingsScreen
import java.time.LocalDate

/* Previews only: the debug source set, never the release build. Made-up counts. */

private val today = LocalDate.of(2026, 11, 30)

/** A sender's row with made-up counts; everything not given is the healthy default. */
private fun sender(
    name: String,
    read: Int,
    transactions: Int,
    evidence: Int = 0,
    ignored: Int = 0,
    sensitive: Int = 0,
    unknown: Int = 0,
    unknownRecent: Int = unknown,
    newest: LocalDate? = today,
    newestTransaction: LocalDate? = newest,
    quietDays: Int? = null,
    transactionQuietDays: Int? = null,
    ignoredRising: Boolean = false,
) = SenderReadingUi(
    name, read, transactions, evidence, ignored, sensitive, unknown, unknownRecent, unknownWaiting = unknown,
    newest = newest, newestTransaction = newestTransaction, quietDays = quietDays, transactionQuietDays = transactionQuietDays,
    ignoredRising = ignoredRising,
)

private val healthy = MessageReadingUi(
    listOf(
        sender("AbsaBank", read = 412, transactions = 380, ignored = 20, sensitive = 12),
        sender("AirtelMoney", read = 1204, transactions = 1150, ignored = 54, newest = today.minusDays(1)),
        sender("Kenya Power", read = 24, transactions = 0, evidence = 24, newest = today.minusDays(9)),
        sender("PesaLink", read = 31, transactions = 0, evidence = 31, newest = today.minusDays(3)),
    ),
)

private val needsALook = MessageReadingUi(
    listOf(
        sender("AbsaBank", read = 412, transactions = 377, ignored = 20, sensitive = 12, unknown = 3),
        sender("AirtelMoney", read = 1204, transactions = 1150, ignored = 54, newest = today.minusDays(40), quietDays = 40),
        sender("Kenya Power", read = 30, transactions = 0, evidence = 24, ignored = 6, newestTransaction = today.minusDays(60), transactionQuietDays = 60, ignoredRising = true),
        sender("PesaLink", read = 0, transactions = 0, newest = null),
    ),
)

private val quiet = QuietHoursUi(enabled = true, startMinute = 22 * 60, endMinute = 7 * 60)

@ThemisScreenPreviews
@Composable
private fun LockScreenPreview() = PreviewScreen { LockScreen(cancelled = false, onUnlock = {}) }

@ThemisScreenPreviews
@Composable
private fun LockScreenCancelledPreview() = PreviewScreen { LockScreen(cancelled = true, onUnlock = {}) }

@ThemisScreenPreviews
@Composable
private fun LockScreenFallbackPreview() = PreviewScreen { LockScreen(cancelled = true, onUnlock = {}, offerScreenLock = true) }

@ThemisPreviews
@Composable
private fun NotificationPermissionDialogPreview() = PreviewSurface { NotificationPermissionDialog(onAllow = {}, onNotNow = {}, onDismiss = {}) }

@ThemisPreviews
@Composable
private fun NoScreenLockDialogPreview() = PreviewSurface { NoScreenLockDialog(onDismiss = {}, onOpenSecuritySettings = {}) }

@ThemisScreenPreviews
@Composable
private fun MessageReadingHealthyPreview() = PreviewScreen { MessageReadingScreen(healthy, today, onBack = {}, onOpenReview = {}) }

@ThemisScreenPreviews
@Composable
private fun MessageReadingWarningPreview() = PreviewScreen { MessageReadingScreen(needsALook, today, onBack = {}, onOpenReview = {}) }

@ThemisScreenPreviews
@Composable
private fun SettingsLockOnPreview() = PreviewScreen {
    SettingsScreen(
        SettingsUi(
            notificationsAllowed = true, quietHours = quiet, weeklySummary = false,
            lock = LockSettingsUi(enabled = true, delay = LockDelay.ONE_MINUTE, phoneHasScreenLock = true),
            messageReading = healthy,
        ),
        SettingsActions(),
        onBack = {},
    )
}

@ThemisScreenPreviews
@Composable
private fun SettingsNoScreenLockPreview() = PreviewScreen {
    SettingsScreen(
        SettingsUi(
            notificationsAllowed = true, quietHours = quiet, weeklySummary = false,
            lock = LockSettingsUi(enabled = true, delay = LockDelay.ONE_MINUTE, phoneHasScreenLock = false),
            messageReading = needsALook,
        ),
        SettingsActions(),
        onBack = {},
    )
}
