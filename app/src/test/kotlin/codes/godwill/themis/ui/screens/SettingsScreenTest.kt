package codes.godwill.themis.ui.screens

import android.content.Context
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.R
import codes.godwill.themis.testing.TestApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The backup passphrase field's keyboard, and the restore dialog's promise. */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class SettingsScreenTest {

    @Test fun `the passphrase keyboard is a password keyboard whether the passphrase is shown or hidden`() {
        for (shown in listOf(false, true)) {
            for (ime in listOf(ImeAction.Next, ImeAction.Done)) {
                val options = passphraseKeyboardOptions(shown, ime)
                assertEquals("shown=$shown", KeyboardType.Password, options.keyboardType)
                assertEquals("shown=$shown: no autocorrect", false, options.autoCorrectEnabled)
                assertEquals(KeyboardCapitalization.None, options.capitalization)
                assertEquals(ime, options.imeAction)
            }
        }
    }

    @Test fun `the restore dialog says newer labels here are kept, not that nothing changes`() {
        val res = ApplicationProvider.getApplicationContext<Context>().resources
        assertEquals(
            "Restoring keeps your newer labels: anything you changed here after the backup was made stays as it is. Nothing is removed.",
            res.getString(R.string.restore_dialog_body),
        )
    }

    @Test fun `the message-reading row never says every sender is normal while one has sent nothing`() {
        val res = ApplicationProvider.getApplicationContext<Context>().resources
        fun sender(name: String, read: Int) = codes.godwill.themis.ui.model.SenderReadingUi(
            name, read, transactions = read, evidence = 0, ignored = 0, sensitive = 0, unknown = 0, unknownRecent = 0, unknownWaiting = 0,
            newest = if (read > 0) java.time.LocalDate.of(2026, 11, 30) else null, newestTransaction = null, quietDays = null,
            transactionQuietDays = null, ignoredRising = false,
        )
        val all = codes.godwill.themis.ui.model.MessageReadingUi(listOf(sender("AbsaBank", 3), sender("AirtelMoney", 5)))
        assertEquals("Every sender is being read normally", readingSummary(all, res))
        val oneSilent = codes.godwill.themis.ui.model.MessageReadingUi(listOf(sender("AbsaBank", 3), sender("PesaLink", 0)))
        assertEquals("Nothing needs a look. 1 sender has sent no messages yet", readingSummary(oneSilent, res))
    }
}
