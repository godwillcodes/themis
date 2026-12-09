package codes.godwill.themis.core.parsers

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.EventStatus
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
 * Reads messages from Absa Bank Kenya ("absabank").
 *
 * Absa card and account alerts print no date, time or balance figure that can be kept, so
 * printedTime is always null and the times come from the phone. The two M-PESA templates
 * do print transaction IDs, and those are kept.
 *
 * Order of checks:
 *  1. the money templates, each anchored at both ends on its known footer. When one matches,
 *     the message is Sensitive if a secret word appears in the template's fixed text, or if
 *     anywhere a secret word sits next to a code-like value ("OTP is 1234"). A merchant that is
 *     merely named with such a word ("CODE ACADEMY", "KPLC PREPAID TOKEN") stays money.
 *     A match is also refused (Unknown) when the text says the transaction was declined,
 *     failed or reversed, or when a non-ASCII letter stands where an ID or currency is read;
 *  2. any other message mentioning a PIN, OTP, code, token or password is Sensitive;
 *  3. known notices, but only when the text carries no amount;
 *  4. everything else is Unknown.
 *
 * Every pattern is anchored, uses bounded quantifiers only and contains no nested
 * unbounded repetition, so no input can make matching slow.
 */
class AbsaParser : SenderParser {

    override val senders: Set<String> = setOf("absabank")
    override val version: Int = VERSION

    override fun parse(message: RawMessage, key: MessageKey): Outcome {
        var template: TemplateId? = null
        return try {
            if (message.body.length > MAX_LENGTH) return Outcome.Unknown(ParserFailure(null, "TooLong"))
            val text = normalise(message.body) ?: return Outcome.Unknown()
            for (reader in readers) {
                val match = reader.pattern.matchEntire(text) ?: continue
                template = reader.template
                if (carriesSecret(text, match)) return Outcome.Sensitive(T_SENSITIVE)
                if (!isPlainOutside(text, match, reader.freeText)) return Outcome.Unknown(ParserFailure(reader.template, "NonAscii"))
                if (NOT_COMPLETED.containsMatchIn(text)) return Outcome.Unknown(ParserFailure(reader.template, "NotCompleted"))
                val event = reader.build(match, Context(message, key, reader.template)) ?: continue
                if (event.amount?.minorUnits == 0L) {
                    // A zero charge on a card is the merchant checking the card: nothing moved.
                    return if (event.kind == EventKind.CARD_DEBIT) Outcome.Ignored(T_CARD_CHECK)
                    else Outcome.Unknown(ParserFailure(reader.template, "ZeroAmount"))
                }
                return Outcome.Event(event)
            }
            template = null
            if (isSensitive(text)) return Outcome.Sensitive(T_SENSITIVE)
            if (!carriesAmount(text)) ignoredTemplate(text)?.let { return Outcome.Ignored(it) }
            Outcome.Unknown()
        } catch (error: Exception) {
            Outcome.Unknown(ParserFailure.of(error, template))
        } catch (error: StackOverflowError) {
            Outcome.Unknown(ParserFailure.of(error, template))
        }
    }

    // ---------------------------------------------------------------- plumbing

    private class Context(val message: RawMessage, val key: MessageKey, val template: TemplateId) {
        fun event(
            kind: EventKind,
            amount: Money?,
            status: EventStatus = EventStatus.COMPLETED,
            template: TemplateId = this.template,
            counterpartyName: String? = null,
            accountReference: String? = null,
            location: String? = null,
            countryCode: String? = null,
            primaryId: String? = null,
            secondaryId: String? = null,
            counterpartyNumber: String? = null,
        ) = ParsedEvent(
            messageKey = key,
            provider = Provider.ABSA,
            template = template,
            parserVersion = VERSION,
            kind = kind,
            status = status,
            amount = amount,
            counterpartyName = counterpartyName,
            counterpartyNumber = counterpartyNumber,
            accountReference = accountReference,
            location = location,
            countryCode = countryCode,
            primaryId = primaryId,
            secondaryId = secondaryId,
            printedTime = null,
            sentAtMs = message.sentAtMs,
            receivedAtMs = message.receivedAtMs,
        )
    }

    private class Reader(
        val template: TemplateId,
        val pattern: Regex,
        /** Groups holding free text such as a merchant or a name; every other matched character must be ASCII. */
        val freeText: Set<Int>,
        /** Returns null when the text matched the shape but a value would not read; the next reader is tried. */
        val build: (MatchResult, Context) -> ParsedEvent?,
    )

    /** A card descriptor split into its parts. Any part may be null. Never printed: it holds a merchant and a place. */
    internal data class Descriptor(
        val merchant: String?,
        val location: String?,
        val countryCode: String?,
        val pending: Boolean,
    ) {
        override fun toString(): String = "Descriptor(hidden)"
    }

    private val readers = listOf(
        // 1. Card debit: "... in Account ending XX0000 <descriptor>. please call <phone> for any enquiries"
        Reader(T_CARD_DEBIT, CARD_DEBIT, freeText = setOf(3)) { m, c ->
            val amount = amount(m.groupValues[1]) ?: return@Reader null
            val d = descriptor(m.groupValues[3])
            c.event(
                kind = EventKind.CARD_DEBIT,
                amount = amount,
                status = if (d.pending) EventStatus.PENDING else EventStatus.COMPLETED,
                counterpartyName = d.merchant,
                accountReference = m.groupValues[2],
                location = d.location,
                countryCode = d.countryCode,
            )
        },
        // 2 and 3. Digital or branch debit or credit on the account.
        Reader(T_ACCOUNT_MOVEMENT, ACCOUNT_MOVEMENT, freeText = emptySet()) { m, c ->
            val amount = amount(m.groupValues[2]) ?: return@Reader null
            val credit = m.groupValues[1].equals("Credit", ignoreCase = true)
            c.event(
                kind = if (credit) EventKind.ACCOUNT_CREDIT else EventKind.ACCOUNT_DEBIT,
                amount = amount,
                template = if (credit) T_ACCOUNT_CREDIT else T_ACCOUNT_DEBIT,
                accountReference = m.groupValues[3],
            )
        },
        // 4. Reversal.
        Reader(T_REVERSAL, REVERSAL, freeText = emptySet()) { m, c ->
            val amount = amount(m.groupValues[1]) ?: return@Reader null
            c.event(EventKind.REVERSAL, amount, accountReference = m.groupValues[2])
        },
        // 5. Foreign-currency card charge:
        // "... transaction of USD 4.99 has been made on your Absa card <ending> at <merchant>. Your available
        // balance to spend is <n>. Call <phone> for queries". The balance prints no currency, so it is not kept.
        Reader(T_FOREIGN_CARD, FOREIGN_CARD, freeText = setOf(4)) { m, c ->
            val currency = m.groupValues[1].uppercase().takeIf { it in CURRENCIES } ?: return@Reader null
            val amount = foreignAmount(m.groupValues[2], currency) ?: return@Reader null
            val d = descriptor(m.groupValues[4], guessCity = false)
            c.event(
                kind = EventKind.CARD_DEBIT,
                amount = amount,
                status = if (d.pending) EventStatus.PENDING else EventStatus.COMPLETED,
                counterpartyName = d.merchant,
                accountReference = m.groupValues[3].takeIf { CARD_ENDING.matches(it) },
                location = d.location,
                countryCode = d.countryCode,
            )
        },
        // 6. Merchant refund.
        Reader(T_MERCHANT_REFUND, MERCHANT_REFUND, freeText = setOf(1)) { m, c ->
            val amount = amount(m.groupValues[2]) ?: return@Reader null
            val d = descriptor(m.groupValues[1])
            c.event(
                kind = EventKind.MERCHANT_REFUND,
                amount = amount,
                counterpartyName = d.merchant,
                accountReference = m.groupValues[3],
                location = d.location,
                countryCode = d.countryCode,
            )
        },
        // 7. M-PESA payment evidence. The customer reference is read past but not kept.
        Reader(T_MPESA_PAYMENT, MPESA_PAYMENT, freeText = setOf(6)) { m, c ->
            val amount = amount(m.groupValues[2]) ?: return@Reader null
            c.event(
                kind = EventKind.EVIDENCE_SENT,
                amount = amount,
                primaryId = m.groupValues[3],
                secondaryId = m.groupValues[4],
                accountReference = m.groupValues[5],
                counterpartyName = m.groupValues[6].trim().trimEnd('.').trim().ifEmpty { null },
            )
        },
        // 8. Money received from M-PESA. Absa also sends its own account credit alert for the same
        // money (in the owner's data, 1 of 1 within ten minutes), so this is evidence only.
        // The greeting name is the owner's and is never kept. The sender after "from" is the payer
        // (version 2): its name, and a phone number printed after it, so the credit can say who
        // the money came from. A sender with no letters is not a name and is not kept.
        Reader(T_MPESA_RECEIVED, MPESA_RECEIVED, freeText = setOf(1, 5)) { m, c ->
            val amount = amount(m.groupValues[2]) ?: return@Reader null
            val (payer, payerNumber) = sender(m.groups[5]?.value)
            c.event(
                kind = EventKind.EVIDENCE_RECEIVED,
                amount = amount,
                secondaryId = m.groupValues[3],
                accountReference = m.groups[4]?.value,
                counterpartyName = payer,
                counterpartyNumber = payerNumber,
            )
        },
    )

    internal companion object {
        /** 2: the M-PESA received notice keeps its sender as the payer. */
        const val VERSION = 2

        val T_SENSITIVE = TemplateId("absa.sensitive")
        val T_CARD_DEBIT = TemplateId("absa.card_debit")
        val T_CARD_CHECK = TemplateId("absa.card_check")
        val T_ACCOUNT_MOVEMENT = TemplateId("absa.account_movement")
        val T_ACCOUNT_DEBIT = TemplateId("absa.account_debit")
        val T_ACCOUNT_CREDIT = TemplateId("absa.account_credit")
        val T_REVERSAL = TemplateId("absa.reversal")
        val T_FOREIGN_CARD = TemplateId("absa.foreign_card_debit")
        val T_MERCHANT_REFUND = TemplateId("absa.merchant_refund")
        val T_MPESA_PAYMENT = TemplateId("absa.mpesa_payment")
        val T_MPESA_RECEIVED = TemplateId("absa.mpesa_received")
        val T_HOLIDAY = TemplateId("absa.holiday_notice")
        val T_SURVEY = TemplateId("absa.survey")
        val T_SERVICE = TemplateId("absa.service_notice")
        val T_FRAUD = TemplateId("absa.fraud_awareness")

        /** Longer than any real alert. Longer input is not read at all. */
        private const val MAX_LENGTH = 1600

        private val WHITESPACE = Regex("""\s+""")
        private val I = RegexOption.IGNORE_CASE

        /**
         * Currencies a card charge may plausibly be printed in. All have two decimal places,
         * which is what [Money] assumes; a currency without cents (UGX, JPY) is left Unknown.
         */
        val CURRENCIES: Set<String> = setOf(
            "KES", "USD", "EUR", "GBP", "AED", "ZAR", "TZS", "CNY", "INR", "CAD", "AUD", "CHF",
            "SEK", "NOK", "DKK", "SAR", "QAR", "ETB", "NGN", "GHS", "EGP", "SGD", "HKD", "NZD",
            "PLN", "TRY", "CZK", "HUF", "MYR", "THB", "BRL", "MXN", "ILS",
        )

        /** "1,250.00", "1250", "12345.5". Validated again by Money.parse. */
        private const val AMT = """(\d[\d,]{0,18}(?:\.\d{1,2})?)"""
        private const val KES = """KES[.:]?\s?"""
        /** An account or card ending such as "XX0000"; a few masked forms are allowed. */
        private const val ENDING = """([X*x]{1,6}\d{2,6})"""
        /** The bank's phone number in a footer, as printed. */
        private const val PHONE_NUMBER = """[+\d][\d ]{5,19}"""

        private val CARD_DEBIT = Regex(
            """^Dear Customer,? a Debit has been made for $KES$AMT in (?:your )?Account ending $ENDING\s?(.{1,200}?)\s?\.?\s?""" +
                """please call $PHONE_NUMBER for any (?:enquiries|queries)\.?$""",
            I,
        )
        private val ACCOUNT_MOVEMENT = Regex(
            """^Dear Customer,? a (Debit|Credit) has been made for $KES$AMT on your Account $ENDING,? """ +
                """VIA (?:Digital|Branch|Digital/Branch) Banking,? please call $PHONE_NUMBER for any (?:enquiries|queries)\.?$""",
            I,
        )
        private val REVERSAL = Regex(
            """^(?:Absa:?\s?)?A reversal of $KES$AMT has been made to (?:your )?account(?: ending)? $ENDING\.? """ +
                """Call $PHONE_NUMBER for (?:any )?(?:queries|enquiries)\.?$""",
            I,
        )
        private val FOREIGN_CARD = Regex(
            """^Dear Customer,? (?:a )?transaction of ([A-Z]{3}) ?(\d{0,13}(?:,\d{3}){0,4}(?:\.\d{1,2})?) has been made on your Absa card(?: ending)? (\S{1,25}) at (.{1,120}?)\s?\.?\s?""" +
                """Your available balance to spend is [\d,.]{1,20}\.? Call $PHONE_NUMBER for (?:any )?(?:queries|enquiries)\.?$""",
            I,
        )
        /** A masked card number such as "X0000" or "XXXX0000". */
        private val CARD_ENDING = Regex("""[X*x-]{0,19}\d{2,6}""")

        private val MERCHANT_REFUND = Regex(
            """^A Credit was made at (.{1,120}?) of $KES$AMT to (?:your )?Account(?: ending)? $ENDING\.? Use your [^.]{1,80}\.?$""",
            I,
        )
        private val MPESA_PAYMENT = Regex(
            """^M-?PESA payment accepted\.?\s?Cust Ref:?\s?(\S{1,40}) Amt KES:?\s?$AMT Trans ID:?\s?([A-Za-z0-9]{1,30}) M-?PESA Ref:?\s?([A-Za-z0-9]{6,20}) Recipient:?\s?(\d{1,20})\s?-\s?(.{1,100})$""",
            I,
        )
        private val MPESA_RECEIVED = Regex(
            """^Dear ([^,]{1,60}), you have received $KES$AMT,? M-?PESA ref:?\s?([A-Za-z0-9]{6,20})""" +
                """(?: to your account(?: ending)?(?: $ENDING)?(?: from (.{1,80}?))?)?\.?$""",
            I,
        )

        /** Words that may name a secret. Broad on purpose: a message that might carry one is never stored. */
        private const val SECRET_WORDS =
            """otp|one[\s-]?time|activation|verification|passcode|password|pass word|code|pin|token|cvv|cvc"""

        /** Word boundaries keep "pin" from matching inside other words. "code" also covers "security code" and the like. */
        private val SENSITIVE = Regex("""\b(?:$SECRET_WORDS)\b""", I)

        /** These words carry a secret even inside a fraud warning, so they are never exempt. */
        private val ALWAYS_SENSITIVE = Regex(
            """\b(?:otp|one[\s-]?time|activation|verification|passcode|password|pass word|token)\b""",
            I,
        )

        /** "PIN is", "code:", the way a message hands over a secret. Never exempt either. */
        private val SECRET_PHRASE = Regex("""\b(?:$SECRET_WORDS)\s?(?:is\b|:)""", I)

        /** A run of four to twenty letters, digits or dashes that holds at least one digit. */
        private const val CODE_VALUE = """(?=[A-Za-z-]{0,19}\d)[A-Za-z0-9][A-Za-z0-9-]{3,19}\b"""

        /**
         * A secret word next to a code-like value, either way round: "OTP is 1234", "PIN: 12-34",
         * "1234 is your one time passcode". Used where a money template matched, so that merchant
         * names such as "PIN POINT SALON" do not count.
         */
        private val SECRET_WITH_VALUE = Regex(
            """\b(?:$SECRET_WORDS)\b\s?(?:(?:is|was|of|=|:|-)\s?)?$CODE_VALUE""" +
                """|\b$CODE_VALUE\s(?:is|as)\s(?:your|the)\b[^.]{0,40}?\b(?:$SECRET_WORDS)\b""",
            I,
        )

        /** Fraud-awareness notices say "never share your PIN"; those carry no secret. */
        private val FRAUD_ADVICE = Regex(
            """\b(?:fraud|scam(?:mer)?s?|never share|do not share|don't share|will never ask)\b""",
            I,
        )
        /** A code-like run of digits that a real OTP message would carry. */
        private val CODE_LIKE = Regex("""\b\d{4,8}\b""")

        /** A transaction that did not go through. No Absa money template contains these words. */
        private val NOT_COMPLETED = Regex("""\b(?:declined|failed|unsuccessful|reversed)\b""", I)

        /** An amount anywhere: a notice never carries one, so text with one is never Ignored. */
        private val AMOUNT_ANYWHERE = Regex(
            """KES[.:]?\s?\d|Ksh ?\d|\b(?:${CURRENCIES.joinToString("|")}) ?\.?\d""",
            I,
        )

        private val HOLIDAY = Regex("""\b(?:Happy|Merry|Season'?s Greetings|Eid Mubarak)\b""", I)
        private val SURVEY = Regex("""\b(?:feedback|survey|Kenya Bankers Association|rate (?:us|our))\b""", I)
        private val SERVICE = Regex(
            """\b(?:interruption|interrupted|restored|restoration|downtime|maintenance|unavailable|intermittent|outage|disruption|resumed|apologi[sz]e for (?:the|any) inconvenience)\b""",
            I,
        )
        private val FRAUD = Regex(
            """\b(?:fraud|scam(?:mer)?s?|never share|do not share|don't share)\b""",
            I,
        )

        fun normalise(body: String): String? {
            val text = body.replace(WHITESPACE, " ").trim()
            return text.ifEmpty { null }
        }

        /** Sensitivity of a message that matched a money template. */
        fun carriesSecret(text: String, match: MatchResult): Boolean =
            SENSITIVE.containsMatchIn(outsideGroups(text, match, (1 until match.groups.size).toSet())) ||
                SECRET_WITH_VALUE.containsMatchIn(text)

        /** Sensitivity of any other message. */
        fun isSensitive(text: String): Boolean {
            if (!SENSITIVE.containsMatchIn(text)) return false
            if (ALWAYS_SENSITIVE.containsMatchIn(text) || SECRET_PHRASE.containsMatchIn(text)) return true
            // A fraud warning that tells the owner to guard a PIN is safe, unless it also carries a code.
            return !(FRAUD_ADVICE.containsMatchIn(text) && !CODE_LIKE.containsMatchIn(text))
        }

        fun carriesAmount(text: String): Boolean = AMOUNT_ANYWHERE.containsMatchIn(text)

        fun ignoredTemplate(text: String): TemplateId? = when {
            FRAUD.containsMatchIn(text) -> T_FRAUD
            SERVICE.containsMatchIn(text) -> T_SERVICE
            SURVEY.containsMatchIn(text) -> T_SURVEY
            HOLIDAY.containsMatchIn(text) -> T_HOLIDAY
            else -> null
        }

        /** The text with the given groups blanked out. */
        private fun outsideGroups(text: String, match: MatchResult, groups: Set<Int>): String {
            val chars = text.toCharArray()
            for (index in groups) {
                val range = match.groups[index]?.range ?: continue
                for (i in range) chars[i] = ' '
            }
            return String(chars)
        }

        /**
         * Case-insensitive matching folds some non-ASCII letters onto ASCII ones (the Kelvin
         * sign onto K, the long s onto s), so an ID or currency could be read from look-alikes.
         * Outside free-text groups, every matched character must be plain ASCII.
         */
        private fun isPlainOutside(text: String, match: MatchResult, freeText: Set<Int>): Boolean =
            outsideGroups(text, match, freeText).all { it.code < 128 }

        /** "JOHN EXAMPLE, 0700000002" ends in a phone number; the name before it may not. */
        private val SENDER_WITH_NUMBER = Regex("""^(.{1,80}?)[,\s]{1,4}(\+?\d{9,13})$""")
        /** A trailing phone number that is masked (with * or X) or spaced: never part of the name. */
        private val SENDER_WITH_PHONE_LIKE = Regex("""^(.{1,80}?)[,\s]{1,4}(\+?\d[\d*Xx ]{5,18}[\d*Xx])$""")
        private val PHONE_ONLY = Regex("""\+?\d{9,13}""")
        private val HAS_LETTER = Regex("""\p{L}""")

        /**
         * The payer printed after "from" on an M-PESA received notice, as a name and a phone number,
         * either null. Trailing punctuation is dropped; a name without a letter is not a name.
         */
        fun sender(raw: String?): Pair<String?, String?> {
            val text = raw?.trim()?.trimEnd('.', ',')?.trim().orEmpty()
            if (text.isEmpty()) return null to null
            // A number on its own is the payer's number, and no name.
            text.replace(" ", "").takeIf { PHONE_ONLY.matches(it) }?.let { return null to it }
            val split = SENDER_WITH_NUMBER.matchEntire(text)
                ?: SENDER_WITH_PHONE_LIKE.matchEntire(text)?.takeIf { m -> m.groupValues[2].count(Char::isDigit) >= 3 }
            val name = (split?.groupValues?.get(1) ?: text).trim().trimEnd(',').trim().replace(WHITESPACE, " ")
            // Only an unmasked number is kept; a masked one is dropped rather than half kept.
            val number = split?.groupValues?.get(2)?.replace(" ", "")?.takeIf { PHONE_ONLY.matches(it) }
            return name.takeIf { HAS_LETTER.containsMatchIn(it) } to number
        }

        /** Null for anything Money cannot read. */
        fun amount(text: String): Money? = Money.parse(text, "KES")

        /** Foreign amounts under one unit are printed without the leading zero, as ".99". */
        fun foreignAmount(text: String, currency: String): Money? =
            Money.parse(if (text.startsWith(".")) "0$text" else text, currency)

        private val COUNTRY = Regex("""[A-Z]{2}""")
        private val WEBSITE_GLUED = Regex("""([A-Za-z0-9-]{1,40}(?:\.[A-Za-z0-9-]{1,40}){0,4}\.[a-z]{2,6})([A-Z]{2})""")
        private val WEBSITE = Regex("""[a-z0-9-]{1,40}(?:\.[a-z0-9-]{1,40}){0,4}\.(?:com|net|org|co|io|ke|uk|nl|lu|ie)(?:/[A-Za-z0-9/._-]{0,40})?""")
        private val PHONE = Regex("""\+?\d{6,15}""")
        /** "*PENDING" or "UBER*PENDING", with any punctuation after it. */
        private val STAR_PENDING = Regex("""\S{0,40}\*PENDING(?:\W\S{0,40})?""", RegexOption.IGNORE_CASE)
        /** "PENDING" as a word of its own, with any punctuation after it. */
        private val WORD_PENDING = Regex("""PENDING(?:\W\S{0,40})?""", RegexOption.IGNORE_CASE)

        /** ISO 3166-1 alpha-2 country codes. */
        private val ISO_COUNTRIES: Set<String> = (
            "AD AE AF AG AI AL AM AO AQ AR AS AT AU AW AX AZ BA BB BD BE BF BG BH BI BJ BL BM BN BO BQ BR BS BT BV BW BY BZ " +
                "CA CC CD CF CG CH CI CK CL CM CN CO CR CU CV CW CX CY CZ DE DJ DK DM DO DZ EC EE EG EH ER ES ET FI FJ FK FM " +
                "FO FR GA GB GD GE GF GG GH GI GL GM GN GP GQ GR GS GT GU GW GY HK HM HN HR HT HU ID IE IL IM IN IO IQ IR IS " +
                "IT JE JM JO JP KE KG KH KI KM KN KP KR KW KY KZ LA LB LC LI LK LR LS LT LU LV LY MA MC MD ME MF MG MH MK ML " +
                "MM MN MO MP MQ MR MS MT MU MV MW MX MY MZ NA NC NE NF NG NI NL NO NP NR NU NZ OM PA PE PF PG PH PK PL PM PN " +
                "PR PS PT PW PY QA RE RO RS RU RW SA SB SC SD SE SG SH SI SJ SK SL SM SN SO SR SS ST SV SX SY SZ TC TD TF TG " +
                "TH TJ TK TL TM TN TO TR TT TV TW TZ UA UG UM US UY UZ VA VC VE VG VI VN VU WF WS YE YT ZA ZM ZW"
            ).split(' ').toSet()

        /**
         * Country codes that are also common words or abbreviations in merchant names ("SHOP NO",
         * "PAY IN", "BE", "MY"). These are read as a country only right after a known city, a
         * website or a phone number.
         */
        private val WORD_LIKE_COUNTRIES = setOf(
            "AD", "AM", "AS", "AT", "BE", "BY", "CO", "DO", "GO", "ID", "IN", "IS", "IT", "LA", "MA", "ME", "MY", "NO",
            "PA", "SO", "ST", "TO",
        )

        /**
         * Places read as a location in any capitalisation. A word not on this list stays in the
         * merchant name ("Java House"), because a merchant word cannot be told from a town.
         */
        private val KNOWN_CITIES = setOf(
            // Kenya
            "NAIROBI", "MOMBASA", "KISUMU", "NAKURU", "ELDORET", "THIKA", "MACHAKOS", "NYERI", "KIAMBU",
            "NANYUKI", "NAIVASHA", "MALINDI", "KITALE", "KERICHO", "KAKAMEGA", "KISII", "MERU", "EMBU",
            "RUIRU", "KIKUYU", "LIMURU", "KITENGELA", "ATHI", "WESTLANDS", "KAREN", "KILIMANI", "LAVINGTON",
            "PARKLANDS", "GIGIRI", "UPPERHILL", "KILELESHWA", "RUNDA", "EMBAKASI", "KASARANI", "RONGAI",
            "SYOKIMAU", "MLOLONGO", "JUJA", "NGONG", "KAHAWA", "DIANI", "WATAMU", "KILIFI", "LAMU", "NAROK",
            "KAJIADO", "VOI", "BUNGOMA", "BUSIA", "KITUI", "MURANGA", "NANYUKI", "ISIOLO", "GARISSA", "NYAHURURU",
            "KAREN", "UTAWALA", "RUAKA", "BURUBURU", "KANGEMI", "DONHOLM", "KAWANGWARE", "KABETE", "ROYSAMBU",
            // Region
            "KAMPALA", "ENTEBBE", "KIGALI", "ARUSHA", "DODOMA", "ZANZIBAR", "MWANZA", "ADDIS", "JUBA", "BUJUMBURA",
            "LAGOS", "ACCRA", "CAIRO", "JOHANNESBURG", "PRETORIA", "DURBAN", "SANDTON", "DUBAI", "DOHA", "RIYADH",
            "ABUDHABI", "SHARJAH", "MUSCAT", "ISTANBUL",
            // Where online merchants commonly bill from
            "LONDON", "AMSTERDAM", "DUBLIN", "CORK", "LUXEMBOURG", "PARIS", "BERLIN", "MUNICH", "FRANKFURT",
            "HAMBURG", "MADRID", "BARCELONA", "LISBON", "ROME", "MILAN", "ZURICH", "GENEVA", "VIENNA", "PRAGUE",
            "WARSAW", "BRUSSELS", "COPENHAGEN", "STOCKHOLM", "OSLO", "HELSINKI", "TALLINN", "RIGA", "VILNIUS",
            "EDINBURGH", "MANCHESTER", "SEATTLE", "REDMOND", "CUPERTINO", "SUNNYVALE", "OAKLAND", "BOSTON",
            "CHICAGO", "AUSTIN", "DENVER", "ATLANTA", "MIAMI", "DALLAS", "HOUSTON", "PHOENIX", "PORTLAND",
            "TORONTO", "VANCOUVER", "MONTREAL", "SYDNEY", "MELBOURNE", "SINGAPORE", "TOKYO", "SEOUL", "SHANGHAI",
            "BEIJING", "SHENZHEN", "MUMBAI", "DELHI", "BANGALORE", "BENGALURU",
        )

        /**
         * Splits "MERCHANT City CC", "UBER * PENDING help.uber.comNL",
         * "EXAMPLE.COM/BILL +0700000000 US" and similar. Leaves a part null rather than guess.
         *
         * A pending hold prints PENDING after the merchant's first word, usually as "* PENDING" or
         * "UBER*PENDING", sometimes without the star and sometimes with punctuation after it; a
         * merchant whose name starts with the word ("PENDING STORES") is not a hold.
         */
        fun descriptor(raw: String, guessCity: Boolean = true): Descriptor {
            val tokens = raw.trim().trimEnd('.').trim().split(' ').filter { it.isNotEmpty() }.toMutableList()
            var country: String? = null
            var location: String? = null
            val pending = tokens.withIndex().any { (i, token) ->
                STAR_PENDING.matches(token) || (i > 0 && WORD_PENDING.matches(token))
            }

            if (tokens.size >= 2) {
                val last = tokens.last()
                val previous = tokens[tokens.size - 2]
                val glued = WEBSITE_GLUED.matchEntire(last)
                when {
                    COUNTRY.matches(last) && last in ISO_COUNTRIES -> {
                        val afterPlace = previous.uppercase() in KNOWN_CITIES || WEBSITE.matches(previous) || PHONE.matches(previous)
                        if (afterPlace || last !in WORD_LIKE_COUNTRIES) {
                            country = last
                            tokens.removeAt(tokens.lastIndex)
                        }
                    }
                    glued != null && glued.groupValues[2] in ISO_COUNTRIES -> {
                        location = glued.groupValues[1]
                        country = glued.groupValues[2]
                        tokens.removeAt(tokens.lastIndex)
                    }
                }
            }
            // A phone number printed before the country belongs to neither merchant nor place.
            if (tokens.size >= 2 && PHONE.matches(tokens.last())) tokens.removeAt(tokens.lastIndex)
            if (location == null && tokens.size >= 2) {
                val last = tokens.last()
                if ((guessCity && last.uppercase() in KNOWN_CITIES) || WEBSITE.matches(last)) {
                    location = last
                    tokens.removeAt(tokens.lastIndex)
                }
            }
            val merchant = tokens.joinToString(" ").trim().ifEmpty { null }
            return Descriptor(merchant, location, country, pending)
        }
    }
}
