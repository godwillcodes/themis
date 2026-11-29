package codes.godwill.themis.core.parsers

import codes.godwill.themis.core.PrivateCorpus
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The pinning helper, on a throwaway notes file. Runs everywhere, including CI. */
class CorpusPinTest {

    private val notes: File = File.createTempFile("pin-test", ".properties").apply { delete() }

    @AfterTest
    fun cleanUp() {
        notes.delete()
    }

    /** Runs [block] and returns what it printed. */
    private fun printed(block: () -> Unit): String {
        val original = System.out
        val buffer = ByteArrayOutputStream()
        System.setOut(PrintStream(buffer, true))
        try {
            block()
        } finally {
            System.setOut(original)
        }
        return buffer.toString().trim()
    }

    @Test
    fun `the first run records, later runs compare, and a changed count fails naming only the count`() {
        notes.writeText("# the owner's own notes\nnote.secret=do-not-print\n")
        val counts = mapOf("absa.card_debit" to 47, "event" to 92)

        assertEquals("pinned example: recorded", printed { PrivateCorpus.pin(notes, "example", counts) })
        assertTrue(notes.readText().startsWith("# the owner's own notes\nnote.secret=do-not-print\n"), "other notes are kept")
        assertTrue("pin.example.absa.card_debit=47" in notes.readText())

        assertEquals("pinned example: matches", printed { PrivateCorpus.pin(notes, "example", counts) })

        var failure: Throwable? = null
        val output = printed {
            failure = runCatching { PrivateCorpus.pin(notes, "example", counts + ("absa.card_debit" to 48)) }.exceptionOrNull()
        }
        assertEquals("pinned example: changed absa.card_debit", output)
        assertTrue(failure is PrivateCorpus.CorpusCheckFailed)
        assertFalse("48" in failure!!.message.orEmpty() || "47" in failure!!.message.orEmpty())
        assertFalse("do-not-print" in output)
    }

    @Test
    fun `a count that appears or disappears is a change`() {
        printed { PrivateCorpus.pin(notes, "example", mapOf("a" to 1, "b" to 2)) }
        assertFailsWith<PrivateCorpus.CorpusCheckFailed> { printed { PrivateCorpus.pin(notes, "example", mapOf("a" to 1)) } }
        assertFailsWith<PrivateCorpus.CorpusCheckFailed> {
            printed { PrivateCorpus.pin(notes, "example", mapOf("a" to 1, "b" to 2, "c" to 0)) }
        }
        // Another check's pins are separate.
        assertEquals("pinned other: recorded", printed { PrivateCorpus.pin(notes, "other", mapOf("a" to 5)) })
        assertEquals("pinned example: matches", printed { PrivateCorpus.pin(notes, "example", mapOf("a" to 1, "b" to 2)) })
    }

    @Test
    fun `names that could carry text are refused`() {
        assertFailsWith<IllegalArgumentException> { PrivateCorpus.pin(notes, "Has Spaces", mapOf("a" to 1)) }
        assertFailsWith<IllegalArgumentException> { PrivateCorpus.pin(notes, "example", mapOf("JANE EXAMPLE" to 1)) }
        assertFalse(notes.exists())
    }
}
