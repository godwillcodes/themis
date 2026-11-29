package codes.godwill.themis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull

class ClassifierTest {

    private val keyMaker = KeyMaker("an-example-secret-of-enough-length".toByteArray())

    private fun message(sender: String, body: String, direction: Direction = Direction.INBOUND) =
        RawMessage(sender, 1_800_000_000_000, null, direction, body)

    private class FixedParser(private val outcome: Outcome) : SenderParser {
        override val senders = setOf("examplebank")
        override val version = 1
        override fun parse(message: RawMessage, key: MessageKey) = outcome
    }

    private class ExplodingParser : SenderParser {
        override val senders = setOf("examplebank")
        override val version = 1
        override fun parse(message: RawMessage, key: MessageKey): Outcome =
            throw NumberFormatException("For input string: \"${message.body}\"")
    }

    @Test
    fun `messages from senders that are not allowed are not read at all`() {
        val classifier = Classifier(listOf(FixedParser(Outcome.Ignored("notice"))), keyMaker)
        assertNull(classifier.classify(message("SomeoneElse", "hello")))
    }

    @Test
    fun `messages the owner sent are skipped`() {
        val classifier = Classifier(listOf(FixedParser(Outcome.Ignored("notice"))), keyMaker)
        assertNull(classifier.classify(message("ExampleBank", "hello", Direction.OUTBOUND)))
    }

    @Test
    fun `sender names match without regard to capitalisation`() {
        val classifier = Classifier(listOf(FixedParser(Outcome.Ignored("notice"))), keyMaker)
        assertEquals(Outcome.Ignored("notice"), classifier.classify(message("EXAMPLEBANK", "hello"))?.outcome)
        assertEquals(Outcome.Ignored("notice"), classifier.classify(message("examplebank", "hello"))?.outcome)
    }

    @Test
    fun `a parser that throws produces an unknown outcome that carries no message text`() {
        val classifier = Classifier(listOf(ExplodingParser()), keyMaker)
        val result = classifier.classify(message("ExampleBank", "SECRET-MARKER 12345"))

        val unknown = assertIs<Outcome.Unknown>(result?.outcome)
        assertEquals("NumberFormatException", unknown.failure?.errorType)
        assertFalse(result.toString().contains("SECRET-MARKER"))
        assertFalse(unknown.toString().contains("12345"))
    }
}
