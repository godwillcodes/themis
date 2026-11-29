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
    /** Sender names are compared without regard to capitalisation or surrounding spaces. */
    val normalisedSender: String get() = normaliseSender(sender)

    /**
     * Never prints the text, so a failing test or a stray log line cannot leak a message.
     * A sender with five or more digits, however they are spaced, is hidden too.
     */
    override fun toString(): String {
        // Counted across the whole name, so "+254 700 000 001" and "0700-000-001" are hidden as well.
        val shownSender = if (sender.count { it.isDigit() } >= MIN_HIDDEN_DIGITS) "<number hidden>" else normalisedSender
        return "RawMessage(sender=$shownSender, direction=$direction, body=<${body.length} chars hidden>)"
    }

    companion object {
        private const val MIN_HIDDEN_DIGITS = 5

        /** The one way sender names are normalised, for both registering parsers and looking them up. */
        fun normaliseSender(sender: String): String = sender.trim().lowercase()
    }
}
