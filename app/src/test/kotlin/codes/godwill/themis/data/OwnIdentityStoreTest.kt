package codes.godwill.themis.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.engine.OwnIdentity
import codes.godwill.themis.testing.Harness
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.file.Files
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
class OwnIdentityStoreTest {

    private val store = Harness.identityStore(Files.createTempDirectory("themis-identity").toFile())

    @Test
    fun `nothing is registered at first`() = runBlocking {
        assertEquals(OwnIdentity(), store.current())
    }

    @Test
    fun `accounts are saved, cleaned and cleared`() = runBlocking {
        store.set(OwnIdentity(airtelNumber = " 0700 000 099 ", absaEnding = "XX9999", names = listOf(" JANE EXAMPLE ", "", "EXAMPLE BANK", "JANE EXAMPLE")))
        assertEquals(OwnIdentity(airtelNumber = "0700 000 099", absaEnding = "9999", names = listOf("JANE EXAMPLE", "EXAMPLE BANK")), store.current())
        store.set(OwnIdentity(absaEnding = "0000"))
        assertEquals(OwnIdentity(absaEnding = "0000"), store.current())
    }

    @Test
    fun `the accounts question is asked once, whether answered or skipped`() = runBlocking {
        assertEquals(false, store.asked.first())
        store.markAsked()
        assertEquals(true, store.asked.first())
        assertEquals(OwnIdentity(), store.current(), "skipping stores no account")
        val other = Harness.identityStore(Files.createTempDirectory("themis-identity").toFile())
        other.set(OwnIdentity(absaEnding = "9999"))
        assertEquals(true, other.asked.first())
    }
}
