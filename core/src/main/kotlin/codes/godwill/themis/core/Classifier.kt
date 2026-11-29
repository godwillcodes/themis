package codes.godwill.themis.core

/** Reads the messages of one sender. */
interface SenderParser {
    /** Sender names this parser handles, in lower case. */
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

    private val bySender: Map<String, SenderParser> =
        parsers.flatMap { parser -> parser.senders.map { it.lowercase() to parser } }.toMap()

    val allowedSenders: Set<String> get() = bySender.keys

    data class Classified(val key: MessageKey, val sender: String, val outcome: Outcome)

    /**
     * Returns null for messages the app does not read at all:
     * anything the owner sent, and anything from a sender that is not allowed.
     */
    fun classify(message: RawMessage): Classified? {
        if (message.direction != Direction.INBOUND) return null
        val parser = bySender[message.normalisedSender] ?: return null
        val key = keyMaker.messageKey(message)
        val outcome = try {
            parser.parse(message, key)
        } catch (error: Exception) {
            // System error messages often quote the text that failed to parse.
            // Keep the type of the error and nothing else.
            Outcome.Unknown(ParserFailure(template = null, errorType = error::class.simpleName ?: "Exception"))
        }
        return Classified(key, message.normalisedSender, outcome)
    }
}
