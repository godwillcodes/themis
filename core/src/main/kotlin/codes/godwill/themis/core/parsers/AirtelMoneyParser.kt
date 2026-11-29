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
import java.time.DateTimeException
import java.time.LocalDateTime

/**
 * Reads Airtel Money (Kenya) confirmation messages.
 *
 * Every money template must match the whole message (matchEntire), and every notice
 * pattern is anchored at the start; all use bounded quantifiers only, so a hostile or
 * very long message cannot make matching slow.
 *
 * The four known notices (a failed transaction, a wrong PIN, the bonus-wallet promotion
 * "Congratulations! You have received KES 20 in your BONUS wallet" and the tariff notice)
 * are recognised before any money template is tried. Beyond that, a receipt whose sender
 * names a bonus wallet or a reversal ("from BONUS wallet", "from Airtel Money Reversal")
 * is Unknown rather than income, and so is any money message that says it was declined,
 * failed or reversed. Other bonus or reversal wordings are not known and fall to Unknown
 * only if no money template matches them.
 */
class AirtelMoneyParser : SenderParser {

    override val senders: Set<String> = setOf("airtelmoney")

    override val version: Int = 1

    override fun parse(message: RawMessage, key: MessageKey): Outcome = try {
        read(message, key)
    } catch (error: Exception) {
        // Never expected. The failure keeps the error type and nothing of the text.
        Outcome.Unknown(ParserFailure.of(error))
    }

    private fun read(message: RawMessage, key: MessageKey): Outcome {
        if (message.body.length > MAX_BODY) return Outcome.Unknown(ParserFailure(null, "TooLong"))
        val text = normalise(message.body)
        if (text.isEmpty()) return Outcome.Unknown()

        for ((pattern, template) in IGNORED) {
            if (pattern.containsMatchIn(text)) return Outcome.Ignored(template)
        }

        SEND.matchEntire(text)?.let { m ->
            return build(message, key, SEND_ID, EventKind.SEND_TO_PERSON, m, nameGroup = 3) { g ->
                Fields(
                    primaryId = g[1], amount = g[2], counterpartyName = g[3], counterpartyNumber = g[4],
                    date = g.subList(5, 11), fee = g[11], balance = g[12], secondaryId = g[13],
                )
            }
        }
        TILL_GENERIC.matchEntire(text)?.let { m ->
            return build(message, key, TILL_GENERIC_ID, EventKind.PAYMENT, m, nameGroup = null) { g ->
                Fields(
                    primaryId = g[1], amount = g[2],
                    date = g.subList(3, 9), fee = g[9], balance = g[10], secondaryId = g[11],
                )
            }
        }
        PAY_ACCOUNT.matchEntire(text)?.let { m ->
            return build(message, key, PAY_ACCOUNT_ID, EventKind.PAYMENT, m, nameGroup = 3) { g ->
                Fields(
                    primaryId = g[1], amount = g[2], counterpartyName = g[3], accountReference = g[4],
                    date = g.subList(5, 11), fee = g[11], balance = g[12], secondaryId = g[13],
                )
            }
        }
        RECEIVED.matchEntire(text)?.let { m ->
            // A credit from the bonus wallet or a reversal is not income from a person.
            if (NOT_INCOME.containsMatchIn(m.groupValues[3])) return failed(RECEIVED_ID, "NotIncome")
            return build(message, key, RECEIVED_ID, EventKind.RECEIPT, m, nameGroup = 3) { g ->
                Fields(
                    primaryId = g[1], amount = g[2], counterpartyName = g[3], counterpartyNumber = g[4],
                    date = g.subList(5, 11), balance = g[11],
                )
            }
        }
        BILL.matchEntire(text)?.let { m ->
            return build(message, key, BILL_ID, EventKind.PAYMENT, m, nameGroup = 3) { g ->
                Fields(
                    primaryId = g[1], amount = g[2], counterpartyName = g[3],
                    date = g.subList(4, 10), fee = g[10], balance = g[11],
                )
            }
        }
        BUNDLE.matchEntire(text)?.let { m ->
            return build(message, key, BUNDLE_ID, EventKind.BUNDLE_PURCHASE, m, nameGroup = 3) { g ->
                Fields(
                    primaryId = g[1], amount = g[2], counterpartyName = g[3],
                    date = g.subList(4, 10), balance = g[10],
                )
            }
        }
        AIRTIME.matchEntire(text)?.let { m ->
            return build(message, key, AIRTIME_ID, EventKind.AIRTIME_TOP_UP, m, nameGroup = null) { g ->
                Fields(primaryId = g[1], counterpartyNumber = g[2], amount = g[3], balance = g[4])
            }
        }
        return Outcome.Unknown()
    }

    /** Captured text, before conversion. An empty string means the group did not take part. */
    private class Fields(
        val primaryId: String,
        val amount: String,
        val balance: String,
        val fee: String = "",
        val counterpartyName: String = "",
        val counterpartyNumber: String = "",
        val accountReference: String = "",
        val secondaryId: String = "",
        /** day, month, year, hour, minute, AM/PM; or empty when no date is printed. */
        val date: List<String> = emptyList(),
    )

    private inline fun build(
        message: RawMessage,
        key: MessageKey,
        template: TemplateId,
        kind: EventKind,
        match: MatchResult,
        nameGroup: Int?,
        pick: (List<String>) -> Fields,
    ): Outcome {
        // Case-insensitive matching folds some non-ASCII letters onto ASCII ones (the Kelvin sign
        // onto K, the long s onto s). Outside the name, every matched character must be plain ASCII.
        val nameRange = nameGroup?.let { match.groups[it]?.range }
        val text = match.value
        if (text.indices.any { i -> text[i].code >= 128 && (nameRange == null || i !in nameRange) }) {
            return failed(template, "NonAscii")
        }
        if (NOT_COMPLETED.containsMatchIn(text)) return failed(template, "NotCompleted")
        val f = pick(match.groupValues)
        val amount = Money.parse(f.amount) ?: return failed(template, "BadAmount")
        // Nothing moved; no real confirmation prints a zero amount.
        if (amount.minorUnits == 0L) return failed(template, "ZeroAmount")
        val balance = Money.parse(f.balance) ?: return failed(template, "BadBalance")
        val fee = if (f.fee.isEmpty()) null else Money.parse(f.fee) ?: return failed(template, "BadFee")
        val printedTime = if (f.date.isEmpty()) null else toTime(f.date) ?: return failed(template, "BadDate")
        return Outcome.Event(
            ParsedEvent(
                messageKey = key,
                provider = Provider.AIRTEL_MONEY,
                template = template,
                parserVersion = version,
                kind = kind,
                amount = amount,
                fee = fee,
                balanceAfter = balance,
                counterpartyName = f.counterpartyName.trim().ifEmpty { null },
                counterpartyNumber = f.counterpartyNumber.ifEmpty { null },
                accountReference = f.accountReference.ifEmpty { null },
                primaryId = f.primaryId.uppercase(),
                secondaryId = f.secondaryId.ifEmpty { null }?.uppercase(),
                printedTime = printedTime,
                sentAtMs = message.sentAtMs,
                receivedAtMs = message.receivedAtMs,
            )
        )
    }

    private fun failed(template: TemplateId, reason: String) = Outcome.Unknown(ParserFailure(template, reason))

    private companion object {
        const val MAX_BODY = 2_000

        val SEND_ID = TemplateId("airtel.send_to_person")
        val TILL_GENERIC_ID = TemplateId("airtel.till_generic")
        val PAY_ACCOUNT_ID = TemplateId("airtel.pay_account")
        val RECEIVED_ID = TemplateId("airtel.received")
        val BILL_ID = TemplateId("airtel.electricity")
        val BUNDLE_ID = TemplateId("airtel.bundle")
        val AIRTIME_ID = TemplateId("airtel.airtime")

        private val WHITESPACE = Regex("""\s+""")

        /** A sender name that marks a credit as a bonus or a reversal rather than income. */
        private val NOT_INCOME = Regex("""bonus|reversal|reversed""", RegexOption.IGNORE_CASE)

        /** A transaction that did not go through. No Airtel money template contains these words. */
        private val NOT_COMPLETED = Regex("""\b(?:declined|failed|unsuccessful|reversed)\b""", RegexOption.IGNORE_CASE)

        /** Collapses runs of spaces and line breaks. The stored text is never changed. */
        fun normalise(body: String): String = body.replace(WHITESPACE, " ").trim()

        private val OPTIONS = setOf(RegexOption.IGNORE_CASE)

        // Building blocks. Every repetition is bounded.
        private const val ID = """([A-Z0-9]{6,20})"""
        private const val ID_END = """(?:\. ?| )"""
        private const val KSH = """(?:Ksh|KES)\.? ?"""
        private const val AMOUNT = """(\d{1,3}(?:,\d{3}){1,4}(?:\.\d{1,2})?|\d{1,13}(?:\.\d{1,2})?)"""
        private const val PHONE = """(\+?\d{9,12})"""

        /** Day-first date, two- or four-digit year, optional "at", 12- or 24-hour clock. */
        private const val DATE_TIME =
            """(\d{1,2})/(\d{1,2})/(\d{4}|\d{2}),? (?:at )?(\d{1,2}):(\d{2})(?::\d{2})?(?: ?([AP]M))?"""
        private const val FEE = """\.? ?Fee:? ?$KSH$AMOUNT"""
        private const val BAL = """\.? ?Bal(?:ance)?:? ?$KSH$AMOUNT\.?"""
        private const val MPESA_ID = """(?: ?MPESA ID: ?$ID\.?)?"""

        val SEND = Regex(
            "$ID$ID_END$KSH$AMOUNT sent to ([^0-9]{1,80}?) $PHONE on $DATE_TIME$FEE$BAL$MPESA_ID",
            OPTIONS,
        )
        val TILL_GENERIC = Regex(
            "$ID$ID_END$KSH$AMOUNT paid to Lipa Na M-?Pesa via Airtel Money on $DATE_TIME$FEE$BAL$MPESA_ID",
            OPTIONS,
        )
        val PAY_ACCOUNT = Regex(
            "$ID$ID_END$KSH$AMOUNT paid to (.{1,80}?) account ([A-Z0-9-]{1,40}) on $DATE_TIME$FEE$BAL$MPESA_ID",
            OPTIONS,
        )
        val RECEIVED = Regex(
            "$ID$ID_END(?:You have )?received $KSH$AMOUNT from ([^0-9]{1,80}?)(?: $PHONE)? on $DATE_TIME$BAL",
            OPTIONS,
        )
        val BILL = Regex(
            "$ID$ID_END?Confirmed\\.? ?$KSH$AMOUNT successfully paid to (.{1,80}?) on $DATE_TIME$FEE$BAL",
            OPTIONS,
        )
        val BUNDLE = Regex(
            "$ID$ID_END?Confirmed\\.? ?Bundle purchase successful of $KSH$AMOUNT via (.{1,80}?) on $DATE_TIME$BAL",
            OPTIONS,
        )
        val AIRTIME = Regex(
            "$ID$ID_END?Successful\\.? ?Airtime top up for line $PHONE of $KSH$AMOUNT is successful$BAL" +
                """(?: To check your airtime balance,? dial \*\d{1,6}#\.?)?""",
            OPTIONS,
        )

        /** Checked first. Each is anchored at the start of the message. */
        val IGNORED: List<Pair<Regex, TemplateId>> = listOf(
            Regex("""^Your transaction has failed\.""", OPTIONS) to TemplateId("airtel.failed"),
            Regex("""^Transaction Failed\.? ?Wrong PIN entered""", OPTIONS) to TemplateId("airtel.wrong_pin"),
            Regex("""^Congratulations!? ?You have received $KSH$AMOUNT in your BONUS wallet""", OPTIONS) to
                TemplateId("airtel.bonus_promo"),
            Regex("""^As we enhance our services, charges for sending money""", OPTIONS) to TemplateId("airtel.notice"),
        )

        /** Reads day, month, year, hour, minute and an optional AM/PM marker. Null if not a real time. */
        fun toTime(parts: List<String>): LocalDateTime? {
            val day = parts[0].toIntOrNull() ?: return null
            val month = parts[1].toIntOrNull() ?: return null
            val yearText = parts[2]
            val year = (yearText.toIntOrNull() ?: return null).let { if (yearText.length == 2) 2000 + it else it }
            if (year !in 2000..2099) return null
            var hour = parts[3].toIntOrNull() ?: return null
            val minute = parts[4].toIntOrNull() ?: return null
            when (parts[5].uppercase()) {
                "AM" -> { if (hour !in 1..12) return null; if (hour == 12) hour = 0 }
                "PM" -> { if (hour !in 1..12) return null; if (hour != 12) hour += 12 }
                else -> if (hour !in 0..23) return null
            }
            return try {
                LocalDateTime.of(year, month, day, hour, minute)
            } catch (_: DateTimeException) {
                null
            }
        }
    }
}
