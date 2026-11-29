package codes.godwill.themis.core.parsers

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Outcome
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.ParserFailure
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.RawMessage
import codes.godwill.themis.core.SenderParser
import codes.godwill.themis.core.TemplateId

/**
 * Reads PesaLink notices. Each one describes a movement on the owner's Absa account, for which
 * Absa sends its own alert with the same amount (in the owner's data, 6 of 6 within ten minutes),
 * so these are evidence only and never money by themselves.
 *
 * Fields follow [ParsedEvent]: on a sent notice the name, account and bank are the recipient's;
 * on a received notice only the sender's name is the other side. The account and bank a received
 * notice prints are the owner's own, so they are not stored as counterparty details.
 *
 * The receipt link at the end of a notice is never captured or stored.
 */
class PesaLinkParser : SenderParser {

    override val senders: Set<String> = setOf("pesalink")
    override val version: Int = 1

    override fun parse(message: RawMessage, key: MessageKey): Outcome = try {
        read(message, key)
    } catch (_: Exception) {
        Outcome.Unknown()
    }

    private fun read(message: RawMessage, key: MessageKey): Outcome {
        val body = message.body
        if (body.length > MAX_LENGTH) return Outcome.Unknown(ParserFailure(null, "TooLong"))

        SENT.matchEntire(body)?.let { match ->
            return event(message, key, SENT_ID, EventKind.EVIDENCE_SENT, match, ownSide = false)
        }
        RECEIVED.matchEntire(body)?.let { match ->
            return event(message, key, RECEIVED_ID, EventKind.EVIDENCE_RECEIVED, match, ownSide = true)
        }
        return Outcome.Unknown()
    }

    private fun event(
        message: RawMessage,
        key: MessageKey,
        template: TemplateId,
        kind: EventKind,
        match: MatchResult,
        /** True when the printed account and bank are the owner's own (a received notice). */
        ownSide: Boolean,
    ): Outcome {
        if (NOT_COMPLETED.containsMatchIn(match.value)) return Outcome.Unknown(ParserFailure(template, "NotCompleted"))
        val amount = Money.parse(match.groupValues[1]) ?: return Outcome.Unknown()
        if (amount.minorUnits == 0L) return Outcome.Unknown(ParserFailure(template, "ZeroAmount"))
        // NAME starts with a letter, so the name is never empty.
        val name = match.groupValues[2].trim().replace(SPACES, " ")
        return Outcome.Event(
            ParsedEvent(
                messageKey = key,
                provider = Provider.PESALINK,
                template = template,
                parserVersion = version,
                kind = kind,
                amount = amount,
                counterpartyName = name,
                // The recipient's account and bank on a sent notice. On a received notice they are
                // the owner's own and already known from the Absa alert, so they are not kept.
                accountReference = if (ownSide) null else match.groupValues[3],
                counterpartyInstitution = if (ownSide) null else match.groupValues[4].trim().replace(SPACES, " "),
                // The only date in a notice is a day and month inside the advertising text (in the
                // owner's data, 6 of 6 carry one; none carries a year or a time). It is not read:
                // the received time places the event.
                printedTime = null,
                sentAtMs = message.sentAtMs,
                receivedAtMs = message.receivedAtMs,
            )
        )
    }

    private companion object {
        const val MAX_LENGTH = 600

        val SENT_ID = TemplateId("pesalink.sent")
        val RECEIVED_ID = TemplateId("pesalink.received")

        const val AMOUNT = """([0-9][0-9,]{0,15}(?:\.[0-9]{1,2})?)"""
        const val NAME = """([A-Za-z][A-Za-z.'&\- ]{0,79})"""
        const val ACCOUNT = """(\*{1,10}[0-9]{1,8})"""
        const val BANK = """([A-Za-z0-9][A-Za-z0-9.'&()\- ]{0,79})"""
        const val TITLE = """(?:(?:Mr|Mrs|Ms|Miss|Dr)\.? )?"""
        // After the fixed part comes advertising text and then, last, the receipt link (in the
        // owner's data, 6 of 6 end with it). Anything else after the fixed part is not read.
        const val TAIL = """(?:\s[\s\S]{0,300}?Download receipt here: ?https://\S{1,200})?\s?"""

        val SENT = Regex("""KES ?$AMOUNT sent to $NAME A/C $ACCOUNT\.? $BANK na Pesalink\.$TAIL""")
        val RECEIVED = Regex("""KES ?$AMOUNT received from $TITLE$NAME into A/C $ACCOUNT\.? $BANK na Pesalink\.$TAIL""")
        val SPACES = Regex(""" {2,}""")

        /** A transfer that did not go through. Neither template contains these words. */
        val NOT_COMPLETED = Regex("""\b(?:declined|failed|unsuccessful|reversed)\b""", RegexOption.IGNORE_CASE)
    }
}
