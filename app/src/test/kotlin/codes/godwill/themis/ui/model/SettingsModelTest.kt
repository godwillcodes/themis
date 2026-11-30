package codes.godwill.themis.ui.model

import codes.godwill.themis.export.ImportResult
import codes.godwill.themis.ui.state.ThemisViewModel
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The settings page's pure rules: the passphrase hint, and what each import result says. */
class SettingsModelTest {

    @Test fun `a passphrase shorter than the minimum is refused, and length counts most`() {
        assertEquals(PassphraseStrength.TOO_SHORT, PassphraseRules.strength(""))
        assertEquals(PassphraseStrength.TOO_SHORT, PassphraseRules.strength("a".repeat(PassphraseRules.MIN_LENGTH - 1)))
        assertEquals(PassphraseStrength.WEAK, PassphraseRules.strength("a".repeat(30)), "one repeated character is weak at any length")
        assertEquals(PassphraseStrength.WEAK, PassphraseRules.strength("abcdefghij"))
        // The documented minimum is ten characters: nine, however varied, are refused.
        assertEquals(10, PassphraseRules.MIN_LENGTH)
        assertEquals(PassphraseStrength.TOO_SHORT, PassphraseRules.strength("Ab1!cd2?e"))
        assertFalse(PassphraseRules.canSave("Ab1!cd2?e", "Ab1!cd2?e"))
        assertEquals(PassphraseStrength.FAIR, PassphraseRules.strength("abcdefghijklmn"))
        assertEquals(PassphraseStrength.FAIR, PassphraseRules.strength("Abcdefgh1!"))
        assertEquals(PassphraseStrength.STRONG, PassphraseRules.strength("correct horse battery staple"))
        assertEquals(PassphraseStrength.STRONG, PassphraseRules.strength("Kettle-9-Window!"))
    }

    @Test fun `saving needs both entries to match and the passphrase to be long enough`() {
        assertTrue(PassphraseRules.canSave("correct horse battery", "correct horse battery"))
        assertFalse(PassphraseRules.canSave("correct horse battery", "correct horse batter"))
        assertFalse(PassphraseRules.canSave("short", "short"))
    }

    @Test fun `every import result is said plainly`() {
        assertEquals(BackupStatusUi.Restored(3, 1, true), ThemisViewModel.restoreStatus(ImportResult.Imported(3, 1, keyRestored = true)))
        assertEquals(BackupStatusUi.Failed(BackupProblem.NOT_A_LABEL_FILE), ThemisViewModel.restoreStatus(ImportResult.NotALabelFile))
        assertEquals(BackupStatusUi.Failed(BackupProblem.NEWER_VERSION), ThemisViewModel.restoreStatus(ImportResult.NewerVersion))
        assertEquals(BackupStatusUi.Failed(BackupProblem.WRONG_PASSPHRASE), ThemisViewModel.restoreStatus(ImportResult.WrongPassphraseOrDamaged))
        assertEquals(BackupStatusUi.Failed(BackupProblem.DIFFERENT_INSTALL), ThemisViewModel.restoreStatus(ImportResult.DifferentInstall))
        assertEquals(BackupStatusUi.Failed(BackupProblem.NOT_RESTORED), ThemisViewModel.restoreStatus(ImportResult.NotRestored))
        // Each problem has its own words.
        assertEquals(BackupProblem.entries.size, BackupProblem.entries.map { it.title }.toSet().size)
    }
}
