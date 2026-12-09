package codes.godwill.themis.ui.preview

import codes.godwill.themis.lock.LockDelay
import codes.godwill.themis.ui.model.BackupStatusUi
import codes.godwill.themis.ui.model.CategoryUi
import codes.godwill.themis.ui.model.Categories
import codes.godwill.themis.ui.model.LockSettingsUi
import codes.godwill.themis.ui.model.MessageReadingUi
import codes.godwill.themis.ui.model.OwnCategoriesUi
import codes.godwill.themis.ui.model.QuietHoursUi
import codes.godwill.themis.ui.model.SenderReadingUi
import codes.godwill.themis.ui.model.SettingsUi
import codes.godwill.themis.ui.theme.Appearance
import java.time.LocalDate

/* Made-up data for the flow screens' previews and screenshots: the debug source set only. */
internal object SampleFlows {
    val today: LocalDate = LocalDate.of(2026, 11, 30)

    private fun sender(
        name: String,
        read: Int,
        transactions: Int,
        evidence: Int = 0,
        ignored: Int = 0,
        sensitive: Int = 0,
        unknown: Int = 0,
        newest: LocalDate? = today,
        quietDays: Int? = null,
        transactionQuietDays: Int? = null,
        ignoredRising: Boolean = false,
    ) = SenderReadingUi(
        name, read, transactions, evidence, ignored, sensitive, unknown, unknownRecent = unknown, unknownWaiting = unknown,
        newest = newest, newestTransaction = newest, quietDays = quietDays, transactionQuietDays = transactionQuietDays,
        ignoredRising = ignoredRising,
    )

    val readingHealthy = MessageReadingUi(
        listOf(
            sender("AbsaBank", read = 412, transactions = 380, ignored = 20, sensitive = 12),
            sender("AirtelMoney", read = 1204, transactions = 1150, ignored = 54, newest = today.minusDays(1)),
            sender("PesaLink", read = 31, transactions = 0, evidence = 31, newest = today.minusDays(3)),
        ),
    )

    val readingNeedsALook = MessageReadingUi(
        listOf(
            sender("AbsaBank", read = 412, transactions = 377, ignored = 20, sensitive = 12, unknown = 3),
            sender("AirtelMoney", read = 1204, transactions = 1150, ignored = 54, newest = today.minusDays(40), quietDays = 40),
            sender("PesaLink", read = 0, transactions = 0, newest = null),
        ),
    )

    val ownCategories = OwnCategoriesUi(
        categories = listOf(
            CategoryUi("own_aaaaaaaaaa", "Boda rides", "Transport", isOwn = true),
            CategoryUi("own_bbbbbbbbbb", "Chama", null, isOwn = true),
        ),
        moveTargets = Categories.groups,
    )

    fun settings(appearance: Appearance = Appearance(), backup: BackupStatusUi = BackupStatusUi.Idle, notifications: Boolean = true, screenLock: Boolean = true, reading: MessageReadingUi = readingHealthy) = SettingsUi(
        notificationsAllowed = notifications,
        quietHours = QuietHoursUi(enabled = true, startMinute = 22 * 60, endMinute = 7 * 60),
        weeklySummary = true,
        backup = backup,
        lock = LockSettingsUi(enabled = true, delay = LockDelay.ONE_MINUTE, phoneHasScreenLock = screenLock),
        messageReading = reading,
        ownCategories = ownCategories,
        appearance = appearance,
        nudges = codes.godwill.themis.ui.model.NudgesUi(codes.godwill.themis.ui.model.NudgeLevelUi.FIRM, dailyOn = true, dailyMinute = 20 * 60 + 30, balanceCheck = true),
    )
}
