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
import java.time.LocalDateTime

/**
 * Reads Kenya Power prepaid token messages.
 *
 * The token is redeemable value and the meter number identifies the owner's home,
 * so neither is captured by the pattern, let alone stored in any field.
 *
 * A token message is evidence, never a movement of money: the payment that bought the
 * token arrives separately (as an Airtel Money electricity payment, in the owner's data
 * 7 of 7 within ten minutes with the same amount). See [EventKind.ELECTRICITY_TOKEN].
 */
class KenyaPowerParser : SenderParser {

    override val senders: Set<String> = setOf("kenya power")
    override val version: Int = 1

    override fun parse(message: RawMessage, key: MessageKey): Outcome = try {
        read(message, key)
    } catch (_: Exception) {
        Outcome.Unknown()
    }

    private fun read(message: RawMessage, key: MessageKey): Outcome {
        val body = message.body
        if (body.length > MAX_LENGTH) return Outcome.Unknown(ParserFailure(null, "TooLong"))
        val match = TOKEN.matchEntire(body) ?: return Outcome.Unknown()
        val g = match.groupValues
        val printed = dateTime(g[1], g[2], g[3], g[4], g[5]) ?: return Outcome.Unknown()
        val energy = wattHours(g[6]) ?: return Outcome.Unknown()
        val amount = Money.parse(g[7]) ?: return Outcome.Unknown()
        // Nothing was bought; no real token message prints a zero amount.
        if (amount.minorUnits == 0L) return Outcome.Unknown(ParserFailure(TOKEN_ID, "ZeroAmount"))
        return Outcome.Event(
            ParsedEvent(
                messageKey = key,
                provider = Provider.KENYA_POWER,
                template = TOKEN_ID,
                parserVersion = version,
                kind = EventKind.ELECTRICITY_TOKEN,
                amount = amount,
                energyWh = energy,
                printedTime = printed,
                sentAtMs = message.sentAtMs,
                receivedAtMs = message.receivedAtMs,
            )
        )
    }

    /** "12.3" kWh becomes 12300 Wh. Integer arithmetic only. */
    private fun wattHours(kwh: String): Long? {
        val parts = kwh.split(".")
        val whole = parts[0].toLongOrNull() ?: return null
        val fraction = parts.getOrNull(1)?.padEnd(3, '0')?.toLongOrNull() ?: 0L
        return whole * 1000 + fraction
    }

    /** Null unless a real time this century: a misread "00001105" or "99991105" is not a date. */
    private fun dateTime(year: String, month: String, day: String, hour: String, minute: String): LocalDateTime? = try {
        if (year.toInt() !in 2000..2099) null
        else LocalDateTime.of(year.toInt(), month.toInt(), day.toInt(), hour.toInt(), minute.toInt())
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val MAX_LENGTH = 400
        val TOKEN_ID = TemplateId("kplc.token")

        const val NUMBER = """[0-9][0-9,]{0,12}(?:\.[0-9]{1,2})?"""

        /** The fields are printed one per line; a space is accepted too. */
        const val SEP = """(?:\r?\n|\r| )"""

        // The date is printed as yyyyMMdd HH:mm, with no seconds and no zone.
        val TOKEN = Regex(
            """\s{0,4}Mtr:[0-9]{6,20}${SEP}Token:[0-9]{4}(?:-[0-9]{4}){4}$SEP""" +
                """Date:([0-9]{4})([0-9]{2})([0-9]{2}) ([0-9]{2}):([0-9]{2})$SEP""" +
                """Units:([0-9]{1,6}(?:\.[0-9]{1,3})?)${SEP}Amt:($NUMBER)${SEP}TknAmt:$NUMBER${SEP}OtherCharges:$NUMBER$SEP""" +
                """For Details dial \*[0-9]{3,4}#\s{0,4}"""
        )
    }
}
