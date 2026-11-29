package codes.godwill.themis.core

import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * Runs against the owner's real messages. Skipped wherever the private settings
 * file is absent. Prints counts only.
 */
class PrivateCorpusTest {

    private val settings = PrivateCorpus.settings()

    private fun corpus(): List<RawMessage> {
        assumeTrue(settings != null, "No private settings on this machine.")
        lateinit var messages: List<RawMessage>
        // A malformed export can make the XML reader quote message text in its error.
        PrivateCorpus.check("the export loads") { messages = PrivateCorpus.load(settings!!) }
        return messages
    }

    @Test
    fun `the corpus is the frozen version the plan refers to`() {
        val messages = corpus()
        PrivateCorpus.check("message totals match the recorded corpus version") {
            assertEquals(settings!!.number("corpus.expected.total"), messages.size)
            assertEquals(settings.number("corpus.expected.inbound"), messages.count { it.direction == Direction.INBOUND })
        }
        println("corpus v${settings!!.text("corpus.version")}: ${messages.size} messages, " +
            "${messages.count { it.direction == Direction.INBOUND }} inbound")
    }

    @Test
    fun `every message has its own key`() {
        val messages = corpus()
        val keyMaker = KeyMaker(settings!!.keySecret)
        val keys = messages.map { keyMaker.messageKey(it) }
        PrivateCorpus.check("message keys are unique") {
            assertEquals(keys.size, keys.toSet().size)
        }
        println("keys: ${keys.size} messages, ${keys.toSet().size} distinct keys")
    }

    @Test
    fun `keys do not depend on the order messages are read in`() {
        val messages = corpus()
        val keyMaker = KeyMaker(settings!!.keySecret)
        PrivateCorpus.check("keys are the same for shuffled input") {
            assertEquals(
                messages.map { keyMaker.messageKey(it) }.toSet(),
                messages.shuffled().map { keyMaker.messageKey(it) }.toSet(),
            )
        }
    }
}

/** Runs everywhere: proves that a failing check on real data cannot print it. */
class PrivateCorpusSafetyTest {

    @Test
    fun `a failed comparison reports the name of the check and nothing else`() {
        val failure = assertFailsWith<PrivateCorpus.CorpusCheckFailed> {
            PrivateCorpus.check("example check") {
                assertEquals("expected SECRET-MARKER 12345", "actual OTHER-MARKER 67890")
            }
        }
        val printed = failure.stackTraceToString()
        assertFalse(printed.contains("SECRET-MARKER"))
        assertFalse(printed.contains("OTHER-MARKER"))
        assertFalse(printed.contains("67890"))
        assertNull(failure.cause)
    }

    @Test
    fun `an unexpected error reports its type and nothing else`() {
        val failure = assertFailsWith<PrivateCorpus.CorpusCheckFailed> {
            PrivateCorpus.check("example check") {
                throw NumberFormatException("For input string: \"SECRET-MARKER\"")
            }
        }
        assertFalse(failure.stackTraceToString().contains("SECRET-MARKER"))
        assertEquals("Private corpus check \"example check\" threw NumberFormatException.", failure.message)
    }
}
