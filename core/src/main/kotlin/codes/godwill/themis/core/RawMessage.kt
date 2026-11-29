package codes.godwill.themis.core

enum class Direction { INBOUND, OUTBOUND }

/**
 * One SMS exactly as the phone's message store holds it.
 * This is the only shape in which message text enters the core module.
 */
data class RawMessage(
    val sender: String,
    /** When the phone stored the message, in epoch milliseconds. */
    val receivedAtMs: Long,
    /** When the network says it was sent, if known. */
    val sentAtMs: Long?,
    val direction: Direction,
    val body: String,
) {
    /** Sender names are compared without regard to capitalisation. */
    val normalisedSender: String get() = sender.trim().lowercase()

    /** Never prints the text, so a failing test or a stray log line cannot leak a message. */
    override fun toString(): String =
        "RawMessage(sender=$normalisedSender, direction=$direction, body=<${body.length} chars hidden>)"
}
