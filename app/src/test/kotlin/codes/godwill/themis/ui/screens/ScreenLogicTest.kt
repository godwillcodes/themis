package codes.godwill.themis.ui.screens

import codes.godwill.themis.ui.model.PermissionState
import codes.godwill.themis.ui.screens.OnboardingButtons.Button
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenLogicTest {

    @Test fun `when Android may not ask again, settings leads and Allow is still offered`() {
        assertEquals(listOf(Button.OPEN_SETTINGS, Button.ALLOW), OnboardingButtons.of(PermissionState.DENIED_PERMANENTLY))
        assertEquals(listOf(Button.ALLOW, Button.OPEN_SETTINGS), OnboardingButtons.of(PermissionState.DENIED))
        assertEquals(listOf(Button.ALLOW), OnboardingButtons.of(PermissionState.NOT_ASKED))
    }

    @Test fun `the first time at least one account is needed, edited later, both may be cleared`() {
        assertFalse(AccountsInput.canSave("", ""))
        assertTrue(AccountsInput.canSave("", "", isEdit = true))
        assertTrue(AccountsInput.canSave("0000", ""))
        assertFalse(AccountsInput.canSave("00", "", isEdit = true))
        assertTrue(AccountsInput.canSave("", "0700000099"))
    }
}
