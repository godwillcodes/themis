package codes.godwill.themis.ui.model

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import codes.godwill.themis.R
import codes.godwill.themis.lock.LockDelay

/** The settings page: notifications, quiet hours, the weekly summary, the app lock, message reading, and the label backup. */
@Immutable
data class SettingsUi(
    /** Prompts would be shown now: the permission is granted and notifications are on. */
    val notificationsAllowed: Boolean = false,
    /** Null where notifications are not wired; the page then leaves those rows out. */
    val quietHours: QuietHoursUi? = null,
    val weeklySummary: Boolean? = null,
    val backup: BackupStatusUi = BackupStatusUi.Idle,
    /** A file to restore from has been chosen; the passphrase is asked next. */
    val restoreAwaitingPassphrase: Boolean = false,
    /** The app lock; null where it is not wired (previews of other parts). */
    val lock: LockSettingsUi? = null,
    /** How each sender's messages were read; null until the messages have been counted. */
    val messageReading: MessageReadingUi? = null,
    /** The owner's own categories, to rename or delete; null where categories are not wired. */
    val ownCategories: OwnCategoriesUi? = null,
    /** Light or dark, the skin and "Match my wallpaper"; null where it is not wired (previews of other parts). */
    val appearance: codes.godwill.themis.ui.theme.Appearance? = null,
    /** How firmly to ask, the daily update and the balance check; null where notifications are not wired. */
    val nudges: NudgesUi? = null,
) {
    override fun toString(): String = "SettingsUi(hidden)"
}

/** The app lock's setting, and whether the phone has a screen lock for it to use. */
@Immutable
data class LockSettingsUi(val enabled: Boolean, val delay: LockDelay, val phoneHasScreenLock: Boolean) {
    override fun toString(): String = "LockSettingsUi(hidden)"
}

/** How firmly unlabelled payments are chased. The same three as the data layer's NudgeLevel. */
enum class NudgeLevelUi(@StringRes val label: Int, @StringRes val body: Int) {
    GENTLE(R.string.settings_nudge_gentle, R.string.settings_nudge_gentle_body),
    FIRM(R.string.settings_nudge_firm, R.string.settings_nudge_firm_body),
    RELENTLESS(R.string.settings_nudge_relentless, R.string.settings_nudge_relentless_body),
}

/** The firmer-prompts settings: the level, the daily spending update (on, and its minute after midnight) and the balance check. */
@Immutable
data class NudgesUi(
    val level: NudgeLevelUi,
    val dailyOn: Boolean,
    val dailyMinute: Int,
    val balanceCheck: Boolean,
    /** Entries (opaque keys) whose ride question the owner answered "No" on a notification: never asked again in the app. */
    val notRide: Set<String> = emptySet(),
) {
    override fun toString(): String = "NudgesUi($level, $dailyOn, $dailyMinute, $balanceCheck, ${notRide.size} not rides)"
}

/** Quiet hours as minutes after midnight, Nairobi time. Equal start and end hold nothing. */
@Immutable
data class QuietHoursUi(val enabled: Boolean, val startMinute: Int, val endMinute: Int)

/** Where the last backup or restore stands. Counts only. */
@Immutable
sealed interface BackupStatusUi {
    data object Idle : BackupStatusUi
    data object Saving : BackupStatusUi
    data object Restoring : BackupStatusUi

    /** [rows] labels and answers were saved; [includesKey] says whether the message key went with them. */
    data class Saved(val rows: Int, val includesKey: Boolean) : BackupStatusUi

    /** [added] were new here, [alreadyPresent] were here already. [keyRestored]: the backup's message key is this install's now. */
    data class Restored(val added: Int, val alreadyPresent: Int, val keyRestored: Boolean) : BackupStatusUi

    data class Failed(val problem: BackupProblem) : BackupStatusUi

    val busy: Boolean get() = this == Saving || this == Restoring
}

/** Why a backup or restore did not happen, each with plain words for the owner. Nothing was written in any of them. */
enum class BackupProblem(@StringRes val title: Int, @StringRes val body: Int) {
    NOT_SAVED(R.string.backup_failed_save_title, R.string.backup_failed_save_body),
    NOT_A_LABEL_FILE(R.string.restore_failed_not_file_title, R.string.restore_failed_not_file_body),
    NEWER_VERSION(R.string.restore_failed_newer_title, R.string.restore_failed_newer_body),
    WRONG_PASSPHRASE(R.string.restore_failed_passphrase_title, R.string.restore_failed_passphrase_body),
    DIFFERENT_INSTALL(R.string.restore_failed_install_title, R.string.restore_failed_install_body),
    NOT_RESTORED(R.string.restore_failed_retry_title, R.string.restore_failed_retry_body),
}

/** How guessable a backup passphrase looks. A file can be tried offline without limit, so length matters most. */
enum class PassphraseStrength(@StringRes val label: Int) {
    TOO_SHORT(R.string.passphrase_too_short),
    WEAK(R.string.passphrase_weak),
    FAIR(R.string.passphrase_fair),
    STRONG(R.string.passphrase_strong),
}

/** The rules the backup dialog applies. Pure, so they are tested. */
object PassphraseRules {
    /** Shorter passphrases are refused. */
    const val MIN_LENGTH = 10

    fun strength(passphrase: CharSequence): PassphraseStrength {
        val length = passphrase.length
        if (length < MIN_LENGTH) return PassphraseStrength.TOO_SHORT
        val classes = listOf(
            passphrase.any { it.isLowerCase() },
            passphrase.any { it.isUpperCase() },
            passphrase.any { it.isDigit() },
            passphrase.any { !it.isLetterOrDigit() },
        ).count { it }
        val words = passphrase.split(' ', '-', '_', '.').count { it.length >= 3 }
        // A repeated character or a run of one class ("aaaaaaaaaaaa") is weak at any length.
        val distinct = passphrase.toSet().size
        return when {
            distinct < 5 -> PassphraseStrength.WEAK
            length >= 20 || (words >= 4 && length >= 16) || (length >= 14 && classes >= 3) -> PassphraseStrength.STRONG
            length >= 14 || classes >= 3 || words >= 3 -> PassphraseStrength.FAIR
            else -> PassphraseStrength.WEAK
        }
    }

    /** The two entries match and the passphrase is long enough to save with. */
    fun canSave(passphrase: CharSequence, again: CharSequence): Boolean =
        strength(passphrase) != PassphraseStrength.TOO_SHORT && passphrase.toString() == again.toString()
}

/**
 * The owner's own categories on the settings page: [categories] in the order they were made, the
 * offered [moveTargets] (for "move its labels to"), and the names a new one must differ from.
 * Every name is the owner's: never printed.
 */
@Immutable
data class OwnCategoriesUi(
    val categories: List<CategoryUi> = emptyList(),
    val moveTargets: List<CategoryGroupUi> = emptyList(),
    /** Every built-in name and every own category's name. A rename must differ from all but the category's own. */
    val takenNames: Set<String> = emptySet(),
) {
    override fun toString(): String = "OwnCategoriesUi(${categories.size}, hidden)"
}
