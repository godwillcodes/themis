package codes.godwill.themis.core

/** Reads the messages of one sender. */
interface SenderParser {
    /** Sender names this parser handles. Compared without regard to capitalisation. */
    val senders: Set<String>

    /** Bumped whenever a template is added or corrected, so old messages can be re-read. */
    val version: Int

    fun parse(message: RawMessage, key: MessageKey): Outcome
}

/**
 * Routes each message to the parser for its sender and guarantees that a parser
 * error can never carry message text out with it.
 */
class Classifier(parsers: List<SenderParser>, private val keyMaker: KeyMaker) {

    private val bySender: Map<String, SenderParser>

    init {
        // Checked before normalising: some non-ASCII letters, such as the Kelvin sign, lower-case to ASCII.
        require(parsers.all { parser -> parser.senders.all { it.trim().isNotEmpty() && isPlainAscii(it.trim()) } }) {
            "Sender names must be plain, non-empty text."
        }
        // One parser may list a name in several capitalisations; it still claims that name once.
        val claims = parsers.flatMap { parser ->
            parser.senders.map { RawMessage.normaliseSender(it) }.distinct().map { it to parser }
        }
        val contested = claims.groupBy({ it.first }, { it.second }).filterValues { it.size > 1 }
        require(contested.isEmpty()) { "Each sender name can belong to one parser only." }
        bySender = claims.toMap()
    }

    val allowedSenders: Set<String> get() = bySender.keys

    class Classified(val key: MessageKey, val sender: String, val outcome: Outcome) {
        override fun toString(): String = "Classified(key=${key.short()}, sender=$sender, outcome=${outcome::class.simpleName})"
    }

    /**
     * Returns null for messages the app does not read at all:
     * anything the owner sent, and anything from a sender that is not allowed.
     */
    fun classify(message: RawMessage): Classified? {
        if (message.direction != Direction.INBOUND) return null
        // Look-alike letters from other alphabets can lower-case into an allowed name.
        if (!isPlainAscii(message.sender.trim())) return null
        val parser = bySender[message.normalisedSender] ?: return null
        val key = keyMaker.messageKey(message)
        val outcome = try {
            val result = parser.parse(message, key)
            if (result is Outcome.Event && (result.event.messageKey != key || result.event.parserVersion != parser.version)) {
                Outcome.Unknown(ParserFailure(null, "ParserContractBroken"))
            } else {
                result
            }
        } catch (error: Throwable) {
            // Out of memory and similar are not the parser's fault and must not be hidden.
            if (error is VirtualMachineError && error !is StackOverflowError) throw error
            // Error messages often quote the text that failed to parse. Keep the type and nothing else.
            Outcome.Unknown(ParserFailure.of(error))
        }
        return Classified(key, message.normalisedSender, outcome)
    }

    private companion object {
        fun isPlainAscii(text: String) = text.all { it.code in 32..126 }
    }
}
