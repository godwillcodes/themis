package codes.godwill.themis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull

class ClassifierTest {

    private val keyMaker = KeyMaker("an-example-secret-of-enough-length".toByteArray())
    private val notice = TemplateId("example.notice")

    private fun message(sender: String, body: String, direction: Direction = Direction.INBOUND) =
        RawMessage(sender, 1_800_000_000_000, null, direction, body)

    private class FixedParser(
        private val outcome: Outcome,
        override val senders: Set<String> = setOf("examplebank"),
    ) : SenderParser {
        override val version = 1
        override fun parse(message: RawMessage, key: MessageKey) = outcome
    }

    private class ThrowingParser(private val make: (RawMessage) -> Throwable) : SenderParser {
        override val senders = setOf("examplebank")
        override val version = 1
        override fun parse(message: RawMessage, key: MessageKey): Outcome = throw make(message)
    }

    @Test
    fun `messages from senders that are not allowed are not read at all`() {
        val classifier = Classifier(listOf(FixedParser(Outcome.Ignored(notice))), keyMaker)
        assertNull(classifier.classify(message("SomeoneElse", "hello")))
    }

    @Test
    fun `messages the owner sent are skipped`() {
        val classifier = Classifier(listOf(FixedParser(Outcome.Ignored(notice))), keyMaker)
        assertNull(classifier.classify(message("ExampleBank", "hello", Direction.OUTBOUND)))
    }

    @Test
    fun `sender names match without regard to capitalisation or surrounding spaces`() {
        val classifier = Classifier(listOf(FixedParser(Outcome.Ignored(notice), setOf(" ExampleBank "))), keyMaker)
        assertEquals(Outcome.Ignored(notice), classifier.classify(message("EXAMPLEBANK", "hello"))?.outcome)
        assertEquals(Outcome.Ignored(notice), classifier.classify(message("examplebank ", "hello"))?.outcome)
    }

    @Test
    fun `a look-alike sender written with letters from another alphabet is not allowed`() {
        val classifier = Classifier(listOf(FixedParser(Outcome.Ignored(notice))), keyMaker)
        // The last letter is the Kelvin sign, which lower-cases to an ordinary k.
        assertNull(classifier.classify(message("EXAMPLEBANK", "hello")))
    }

    @Test
    fun `two parsers cannot claim the same sender`() {
        assertFailsWith<IllegalArgumentException> {
            Classifier(listOf(FixedParser(Outcome.Ignored(notice)), FixedParser(Outcome.Unknown(), setOf("EXAMPLEBANK"))), keyMaker)
        }
    }

    @Test
    fun `any kind of failure in a parser becomes an unknown outcome that carries no message text`() {
        val failures: List<(RawMessage) -> Throwable> = listOf(
            { m -> NumberFormatException("For input string: \"${m.body}\"") },
            { m -> NotImplementedError("cannot parse ${m.body}") },
            { m -> AssertionError("bad ${m.body}") },
            { _ -> StackOverflowError() },
        )
        for (make in failures) {
            val result = Classifier(listOf(ThrowingParser(make)), keyMaker)
                .classify(message("ExampleBank", "SECRET-MARKER 12345"))
            val unknown = assertIs<Outcome.Unknown>(result?.outcome)
            assertFalse(result.toString().contains("SECRET-MARKER"))
            assertFalse(unknown.toString().contains("12345"))
            assertFalse(unknown.toString().contains("SECRET"))
        }
    }

    @Test
    fun `running out of memory is not hidden`() {
        val classifier = Classifier(listOf(ThrowingParser { OutOfMemoryError() }), keyMaker)
        assertFailsWith<OutOfMemoryError> { classifier.classify(message("ExampleBank", "hello")) }
    }

    @Test
    fun `an event with the wrong key or parser version is refused`() {
        val wrongKey = ParsedEvent(
            messageKey = MessageKey("not-the-right-key"),
            provider = Provider.ABSA,
            template = TemplateId("example.debit"),
            parserVersion = 1,
            kind = EventKind.ACCOUNT_DEBIT,
            receivedAtMs = 0,
        )
        val result = Classifier(listOf(FixedParser(Outcome.Event(wrongKey))), keyMaker).classify(message("ExampleBank", "hello"))
        assertEquals("ParserContractBroken", assertIs<Outcome.Unknown>(result?.outcome).failure?.errorType)
    }

    @Test
    fun `an event with the right key but the wrong parser version is refused`() {
        val sent = message("ExampleBank", "hello")
        val event = ParsedEvent(
            messageKey = keyMaker.messageKey(sent),
            provider = Provider.ABSA,
            template = TemplateId("example.debit"),
            parserVersion = 2,
            kind = EventKind.ACCOUNT_DEBIT,
            receivedAtMs = 0,
        )
        val result = Classifier(listOf(FixedParser(Outcome.Event(event))), keyMaker).classify(sent)
        assertEquals("ParserContractBroken", assertIs<Outcome.Unknown>(result?.outcome).failure?.errorType)
    }

    @Test
    fun `an event with the right key and parser version is passed through`() {
        val sent = message("ExampleBank", "hello")
        val event = ParsedEvent(
            messageKey = keyMaker.messageKey(sent),
            provider = Provider.ABSA,
            template = TemplateId("example.debit"),
            parserVersion = 1,
            kind = EventKind.ACCOUNT_DEBIT,
            receivedAtMs = 0,
        )
        val result = Classifier(listOf(FixedParser(Outcome.Event(event))), keyMaker).classify(sent)
        assertEquals(Outcome.Event(event), result?.outcome)
    }

    @Test
    fun `a parser that registers a sender name with non-ASCII letters is refused`() {
        assertFailsWith<IllegalArgumentException> {
            Classifier(listOf(FixedParser(Outcome.Ignored(notice), setOf("EXAMPLEBAN\u212A"))), keyMaker)
        }
        assertFailsWith<IllegalArgumentException> {
            Classifier(listOf(FixedParser(Outcome.Ignored(notice), setOf("examplebänk"))), keyMaker)
        }
    }

    @Test
    fun `one parser may list the same sender in different capitalisations`() {
        val classifier = Classifier(listOf(FixedParser(Outcome.Ignored(notice), setOf("ExampleBank", "examplebank"))), keyMaker)
        assertEquals(setOf("examplebank"), classifier.allowedSenders)
        assertEquals(Outcome.Ignored(notice), classifier.classify(message("EXAMPLEBANK", "hello"))?.outcome)
        assertFailsWith<IllegalArgumentException> {
            Classifier(
                listOf(
                    FixedParser(Outcome.Ignored(notice), setOf("ExampleBank", "examplebank")),
                    FixedParser(Outcome.Unknown(), setOf("EXAMPLEBANK")),
                ),
                keyMaker,
            )
        }
    }

    @Test
    fun `a parsed event with a negative fee is refused`() {
        assertFailsWith<IllegalArgumentException> {
            ParsedEvent(MessageKey("k"), Provider.ABSA, TemplateId("x"), 1, EventKind.ACCOUNT_DEBIT, fee = Money(-1), receivedAtMs = 0)
        }
        ParsedEvent(MessageKey("k"), Provider.ABSA, TemplateId("x"), 1, EventKind.ACCOUNT_DEBIT, fee = Money(0), receivedAtMs = 0)
    }

    private class Weird_Failure : RuntimeException()
    private class AnErrorClassWithAVeryLongNameThatGoesPastTheSixtyCharacterLimit : RuntimeException()

    @Test
    fun `an error with no class name or an unusual one is reported as Error`() {
        val anonymous = object : RuntimeException() {}
        assertEquals("Error", ParserFailure.of(anonymous).errorType)
        assertEquals("Error", ParserFailure.of(Weird_Failure()).errorType)
        assertEquals("Error", ParserFailure.of(AnErrorClassWithAVeryLongNameThatGoesPastTheSixtyCharacterLimit()).errorType)
        assertEquals("IllegalStateException", ParserFailure.of(IllegalStateException("x")).errorType)
    }

    @Test
    fun `template names and error types cannot carry free text`() {
        assertFailsWith<IllegalArgumentException> { TemplateId("sent 1,250 to SOMEONE") }
        assertFailsWith<IllegalArgumentException> { ParserFailure(null, "bad thing: 12345") }
        assertFailsWith<IllegalArgumentException> {
            ParsedEvent(MessageKey("k"), Provider.ABSA, TemplateId("x"), 1, EventKind.ACCOUNT_DEBIT, amount = Money(-1), receivedAtMs = 0)
        }
    }
}
