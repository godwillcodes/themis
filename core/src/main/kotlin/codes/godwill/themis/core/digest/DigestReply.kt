package codes.godwill.themis.core.digest

import java.text.Normalizer

/** Why a whole reply was refused. */
enum class ReplyRejection {
    /** Longer than [DigestReply.MAX_REPLY_CHARS]. */
    TOO_LONG,

    /** Not exactly one strict JSON value. */
    NOT_JSON,

    /** Not an object whose one key is "observations", holding an array. */
    WRONG_SHAPE,

    /**
     * An observation wrote a figure, or built one: a digit, a phone-number or ID shape or a
     * currency word outside a placeholder, or a placeholder run into a letter, a digit or another
     * placeholder.
     */
    FIGURE_IN_TEXT,

    /** No observation was left after the drops. */
    NOTHING_LEFT,
}

/** What is wrong with one observation. A problem that [rejectsReply] refuses the whole reply. */
enum class ObservationProblem(val rejectsReply: Boolean) {
    /** A digit, in any script, outside a placeholder. */
    DIGIT(true),

    /** Something shaped like a phone number, a long number or a transaction ID outside a placeholder. */
    PHONE_OR_ID(true),

    /** A placeholder with a letter, digit, sign or another placeholder against it, so that it would build a figure. */
    PLACEHOLDER_ADJACENT(true),

    /** A currency word or sign outside a placeholder ([DigestReply.CURRENCY]): only a placeholder may carry money. */
    CURRENCY_WORD(true),

    /** The item is not a string. */
    NOT_TEXT(false),

    /** Fewer than [DigestReply.MIN_OWN_WORDS] words of the model's own, outside placeholders. */
    EMPTY(false),

    /** Longer than [DigestReply.MAX_OBSERVATION_CHARS]. */
    TOO_LONG(false),

    /** Beyond the first [DigestReply.MAX_OBSERVATIONS]. */
    OVER_LIMIT(false),

    /** A brace that is not part of a well-formed placeholder. */
    MALFORMED_PLACEHOLDER(false),

    /** A placeholder whose key the payload does not hold. */
    UNKNOWN_PLACEHOLDER(false),

    /** A word of advice or of a financial product ([DigestReply.BANNED]). */
    BANNED_WORD(false),

    /** A number written in words, a Roman numeral, or a percent sign ([DigestReply.NUMBER_WORDS], [DigestReply.ROMAN]). */
    NUMBER_IN_WORDS(false),

    /** A letter outside the Latin script (a look-alike, say), or a character that is not text. */
    NON_LATIN(false),

    /**
     * A capitalised word in the model's own words (a name, it seems) that is in no text of the
     * payload: a name it made up or got wrong. Names belong in placeholders, or exactly as sent.
     */
    NAME_NOT_IN_PAYLOAD(false),

    /** A word of rising beside a fall's key, or of falling beside a rise's key ([DigestReply.RISE_WORDS], [DigestReply.FALL_WORDS]). */
    WRONG_DIRECTION(false),
}

/** One observation with its problems; [index] is its place in the reply. Carries no text. */
data class ObservationFinding(val index: Int, val problems: Set<ObservationProblem>)

/** A checked observation: text with placeholders, every one a key of the payload. */
data class DigestObservation(val template: String, val placeholders: List<String>) {
    override fun toString(): String = "DigestObservation(placeholders=${placeholders.size})"
}

sealed interface DigestReplyResult {
    /** [dropped] lists every observation left out, each with its problems. */
    data class Accepted(val observations: List<DigestObservation>, val dropped: List<ObservationFinding>) : DigestReplyResult

    /** [findings] lists each observation's problems, where the reply got that far. */
    data class Rejected(val reason: ReplyRejection, val findings: List<ObservationFinding>) : DigestReplyResult
}

/**
 * Checks a reply strictly and fills it from the app's own figures.
 *
 * The reply must be exactly `{"observations":[ "...", ... ]}`, with only JSON's own whitespace
 * around it. Every observation's text is normalised first (decomposed, every combining mark and
 * invisible format character removed, then NFKC, so full-width letters and digits are plain
 * ones and an accent or overlay cannot hide a word), then checked with its placeholders taken out:
 *  - a digit, a phone-number, long-number or ID shape, a currency word, or a placeholder run into
 *    a letter, a digit or another placeholder refuses the whole reply: the model is never allowed
 *    to write or build a figure;
 *  - an observation with fewer than two words of its own, too long, beyond the limit, using a
 *    placeholder the payload does not hold or a malformed one, a banned word, a number in words,
 *    a letter outside the Latin script, or a direction word against its change key's direction,
 *    is dropped, with its reasons.
 * A reply with nothing left is refused.
 */
object DigestReply {
    const val MAX_REPLY_CHARS = 4000
    const val MAX_OBSERVATIONS = 6
    const val MAX_OBSERVATION_CHARS = 200

    /** An observation needs at least this many words of its own, outside placeholders. */
    const val MIN_OWN_WORDS = 2

    /** A placeholder: a payload key in braces. */
    val PLACEHOLDER = Regex("""\{([A-Za-z0-9_.]{1,60})\}""")

    /**
     * A banned word or phrase: [regex] is matched case-insensitively on word boundaries, a space
     * standing for any run of whitespace; [word] is how the prompt names it, and an instance of it.
     */
    class Banned(val regex: String, val word: String)

    /** Advice, in any of its usual phrasings. */
    val ADVICE: List<Banned> = listOf(
        Banned("""should(?:n['’]?t)?""", "should"),
        Banned("""must(?:n['’]?t)?""", "must"),
        Banned("""recommend\w*""", "recommend"),
        Banned("""consider\w*""", "consider"),
        Banned("""try(?:ing)? to""", "try to"),
        Banned("""you could""", "you could"),
        Banned("""you might""", "you might"),
        Banned("""need(?:s|ed)? to""", "need to"),
        Banned("""ought""", "ought"),
        Banned("""avoid\w*""", "avoid"),
        Banned("""cut(?:s|ting)? back""", "cut back"),
        Banned("""reduc\w*""", "reduce"),
        Banned("""suggest\w*""", "suggest"),
        Banned("""advi[sc]\w*""", "advise"),
        Banned("""make sure""", "make sure"),
        Banned("""budget\w*""", "budget"),
        Banned("""it would be (?:wise|better|best)""", "it would be wise"),
        Banned("""sav(?:e|es|ing) money""", "save money"),
    )

    /** Financial products, lending and betting. */
    val PRODUCTS: List<Banned> = listOf(
        Banned("""invest\w*""", "invest"),
        Banned("""loan\w*""", "loan"),
        Banned("""borrow\w*""", "borrow"),
        Banned("""lend\w*""", "lend"),
        Banned("""credit (?:cards?|scores?|lines?|facilit\w*)""", "credit card"),
        Banned("""overdrafts?""", "overdraft"),
        Banned("""fuliza""", "Fuliza"),
        Banned("""m[-‐‑]?shwari""", "M-Shwari"),
        Banned("""saccos?""", "SACCO"),
        Banned("""chamas?""", "chama"),
        Banned("""savings (?:accounts?|plans?|products?|schemes?)""", "savings account"),
        Banned("""(?:in|into|to) (?:your |a |the )?savings""", "into savings"),
        Banned("""mortgages?""", "mortgage"),
        Banned("""insurance""", "insurance"),
        Banned("""money markets?""", "money market"),
        Banned("""unit trusts?""", "unit trust"),
        Banned("""bonds?""", "bond"),
        Banned("""forex""", "forex"),
        Banned("""trading accounts?""", "trading account"),
        Banned("""shares""", "shares"),
        Banned("""pensions?""", "pension"),
        Banned("""lotter(?:y|ies)""", "lottery"),
        Banned("""jackpots?""", "jackpot"),
        Banned("""gambl\w*""", "gamble"),
        Banned("""bets?|betting""", "bet"),
        Banned("""crypto\w*""", "crypto"),
        Banned("""stocks?""", "stock"),
    )

    /** Every banned word and phrase. The prompt names each by its [Banned.word]. */
    val BANNED_WORDS: List<Banned> = ADVICE + PRODUCTS

    internal fun bannedPattern(list: List<Banned>): String =
        list.joinToString("|", prefix = """\b(?:""", postfix = """)\b""") { "(?:" + it.regex.replace(" ", """\s+""") + ")" }

    /** Advice and financial products, as words ([BANNED_WORDS]). Matched case-insensitively, on word boundaries. */
    val BANNED = Regex(bannedPattern(BANNED_WORDS), setOf(RegexOption.IGNORE_CASE))

    /**
     * Numbers in words, in English, Swahili and French, words of ratio, and the percent sign.
     * "one" and "first" are left out: they are ordinary English ("one of", "the first time").
     */
    val NUMBER_WORDS = Regex(
        """\b(zero|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety|hundreds?|thousands?|millions?|billions?|dozens?|percent|per cent""" +
            """|moja|mbili|tatu|nne|tano|sita|saba|nane|tisa|kumi|ishirini|thelathini|arobaini|hamsini|sitini|sabini|themanini|tisini|mia|elfu|laki|milioni""" +
            """|deux|trois|quatre|cinq|mille""" +
            """|double\w*|twice|thrice|triple\w*|half|halved|halves|quarter\w*|couple|grand|nil|tenner|fiver""" +
            """|thirds?|fourths?|fifths?|sixths?|sevenths?|eighths?|ninths?|tenths?|hundredths?|thousandths?)\b|%""",
        setOf(RegexOption.IGNORE_CASE),
    )

    /** A Roman numeral: two or more of its capitals as a word ("XII"). A lone "I" is the pronoun. */
    val ROMAN = Regex("""\b[IVXLCDM]{2,}\b""")

    /** Currency words and signs. Only a placeholder may carry money. ("cent" alone is left to "per cent", a number word.) */
    val CURRENCY = Regex(
        """\b(k?shs?|kes|usd|eur|gbp|ugx|tzs|dollars?|euros?|pounds?|cents|shillings?|bob|bucks?)\b|\p{Sc}|/=""",
        setOf(RegexOption.IGNORE_CASE),
    )

    /** Words of rising and of falling, checked against the direction a change key names. */
    val RISE_WORDS = Regex("""\b(rose|rise[sn]?|rising|up|increase\w*|higher|more|grew|grow\w*|jump\w*|climb\w*|above)\b""", setOf(RegexOption.IGNORE_CASE))
    val FALL_WORDS = Regex("""\b(fell|fall\w*|down|decrease\w*|lower|less|drop|drops|dropp\w*|declin\w*|below)\b""", setOf(RegexOption.IGNORE_CASE))

    /** Phone numbers, long numbers (digits with separators) and ID tokens (capitals mixed with digits). */
    val PHONE_OR_ID = listOf(
        Regex("""(?U)\d(?:[\s().\-/]*\d){4,}"""),
        Regex("""(?U)\+\s*\d"""),
        Regex("""(?U)\b(?=[A-Z0-9]*\d)(?=[A-Z0-9]*[A-Z])[A-Z0-9]{6,}\b"""),
    )

    private val DIGIT = Regex("""(?U)\d""")
    private val WORD = Regex("""\p{L}+""")

    /** What may stand just before a placeholder, and just after one, besides whitespace and the edge of the text. */
    private const val BEFORE_PLACEHOLDER = "([\"'“‘—{"
    private const val AFTER_PLACEHOLDER = ".,;:!?)]\"'”’—}"

    /**
     * Capitalised words the model may write although the payload does not hold them: the days and
     * months, the providers, the app and the model, the places and holidays of an ordinary
     * Kenyan month. Anything else capitalised mid-sentence must be a word of the payload.
     */
    val ALWAYS_NAMEABLE: Set<String> = setOf(
        "monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday",
        "january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december",
        "themis", "claude", "anthropic", "absa", "airtel", "money", "pesalink", "kenya", "power", "kplc", "mpesa", "pesa", "m",
        "nairobi", "christmas", "easter", "eid", "diwali", "madaraka", "mashujaa", "jamhuri", "new", "year", "day", "ok",
    )

    private val CAPITALISED = Regex("""(?<![\p{L}'’\-])\p{Lu}[\p{L}'’\-]*""")
    private val SENTENCE_END = setOf('.', '!', '?', ':', ';', '—', '"', '“', '(', '\n')

    /**
     * True when a capitalised word that does not start a sentence is neither in [ALWAYS_NAMEABLE]
     * nor made only of words the payload holds ([DigestPayload.vocabulary]). "I" is the pronoun.
     */
    private fun unknownName(words: String, payload: DigestPayload): Boolean {
        for (m in CAPITALISED.findAll(words)) {
            val before = words.substring(0, m.range.first).trimEnd()
            if (before.isEmpty() || before.last() in SENTENCE_END) continue
            if (m.value == "I") continue
            val parts = WORD.findAll(m.value.lowercase()).map { it.value }.toList()
            if (parts.all { it in ALWAYS_NAMEABLE || it in payload.vocabulary }) continue
            return true
        }
        return false
    }

    /** The scripts a letter may be in. */
    private val SCRIPTS = setOf(Character.UnicodeScript.LATIN, Character.UnicodeScript.COMMON, Character.UnicodeScript.INHERITED)

    fun validate(reply: String, payload: DigestPayload): DigestReplyResult {
        if (reply.length > MAX_REPLY_CHARS) return DigestReplyResult.Rejected(ReplyRejection.TOO_LONG, emptyList())
        // Not trimmed: only JSON's own whitespace may stand around the value, and the parser allows exactly that.
        val root = try {
            Json.parse(reply)
        } catch (_: JsonError) {
            return DigestReplyResult.Rejected(ReplyRejection.NOT_JSON, emptyList())
        }
        val list = (root as? JsonValue.Obj)?.takeIf { it.fields.keys == setOf("observations") }?.fields?.get("observations") as? JsonValue.Arr
            ?: return DigestReplyResult.Rejected(ReplyRejection.WRONG_SHAPE, emptyList())

        val kept = ArrayList<DigestObservation>()
        val findings = ArrayList<ObservationFinding>()
        for ((i, item) in list.items.withIndex()) {
            val problems = sortedSetOf<ObservationProblem>()
            val text = (item as? JsonValue.Str)?.value?.let(::normalise)
            if (text == null) problems += ObservationProblem.NOT_TEXT else problems += check(text, payload)
            if (i >= MAX_OBSERVATIONS) problems += ObservationProblem.OVER_LIMIT
            if (problems.isEmpty()) {
                kept += DigestObservation(text!!, PLACEHOLDER.findAll(text).map { it.groupValues[1] }.toList())
            } else {
                findings += ObservationFinding(i, problems)
            }
        }
        if (findings.any { f -> f.problems.any { it.rejectsReply } }) return DigestReplyResult.Rejected(ReplyRejection.FIGURE_IN_TEXT, findings)
        if (kept.isEmpty()) return DigestReplyResult.Rejected(ReplyRejection.NOTHING_LEFT, findings)
        return DigestReplyResult.Accepted(kept, findings)
    }

    /**
     * Decomposed (NFD), with every combining mark (Mn, Me) and invisible format character (Cf)
     * removed, then NFKC, trimmed. An accent, an overlay, a variation selector, a zero-width
     * space or a direction override can then never hide a word.
     */
    internal fun normalise(s: String): String {
        val bare = strip(Normalizer.normalize(s, Normalizer.Form.NFD))
        return strip(Normalizer.normalize(bare, Normalizer.Form.NFKC)).trim()
    }

    private fun strip(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val type = Character.getType(cp)
            if (type != Character.NON_SPACING_MARK.toInt() && type != Character.ENCLOSING_MARK.toInt() && type != Character.FORMAT.toInt()) sb.appendCodePoint(cp)
            i += Character.charCount(cp)
        }
        return sb.toString()
    }

    /** True when [s] holds a letter outside [SCRIPTS], or a character that is not text: unpaired surrogate, private use, unassigned. */
    private fun hasForeignCharacter(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val type = Character.getType(cp)
            if (type == Character.SURROGATE.toInt() || type == Character.PRIVATE_USE.toInt() || type == Character.UNASSIGNED.toInt()) return true
            if (Character.isLetter(cp) && Character.UnicodeScript.of(cp) !in SCRIPTS) return true
            i += Character.charCount(cp)
        }
        return false
    }

    /**
     * True when a placeholder would build a figure with what touches it: a letter, digit, sign or
     * anything else outside [BEFORE_PLACEHOLDER] and [AFTER_PLACEHOLDER] against it, or another
     * placeholder with no whitespace between them.
     */
    private fun placeholderAdjacent(text: String): Boolean {
        var previousEnd = -1
        for (m in PLACEHOLDER.findAll(text)) {
            val start = m.range.first
            val end = m.range.last + 1
            if (previousEnd >= 0 && text.substring(previousEnd, start).none { it.isWhitespace() }) return true
            if (start > 0 && !text[start - 1].isWhitespace() && text[start - 1] !in BEFORE_PLACEHOLDER) return true
            if (end < text.length && !text[end].isWhitespace() && text[end] !in AFTER_PLACEHOLDER) return true
            previousEnd = end
        }
        return false
    }

    private fun direction(key: String): Boolean? {
        val prefix = key.substringBefore('.', "")
        return when (prefix) {
            in DigestRules.RISE_PREFIXES -> true
            in DigestRules.FALL_PREFIXES -> false
            else -> null
        }
    }

    /** The problems of one observation's (normalised) text. */
    internal fun check(text: String, payload: DigestPayload): Set<ObservationProblem> {
        val out = sortedSetOf<ObservationProblem>()
        if (text.length > MAX_OBSERVATION_CHARS) out += ObservationProblem.TOO_LONG
        val keys = PLACEHOLDER.findAll(text).map { it.groupValues[1] }.toList()
        for (k in keys) if (k !in payload.placeholders) out += ObservationProblem.UNKNOWN_PLACEHOLDER
        if (placeholderAdjacent(text)) out += ObservationProblem.PLACEHOLDER_ADJACENT
        // Each placeholder becomes a space, so that what is left is only the model's own words.
        val words = PLACEHOLDER.replace(text, " ")
        if (WORD.findAll(words).count() < MIN_OWN_WORDS) out += ObservationProblem.EMPTY
        if ('{' in words || '}' in words) out += ObservationProblem.MALFORMED_PLACEHOLDER
        if (DIGIT.containsMatchIn(words)) out += ObservationProblem.DIGIT
        if (PHONE_OR_ID.any { it.containsMatchIn(words) }) out += ObservationProblem.PHONE_OR_ID
        if (CURRENCY.containsMatchIn(words)) out += ObservationProblem.CURRENCY_WORD
        if (hasForeignCharacter(words)) out += ObservationProblem.NON_LATIN
        if (BANNED.containsMatchIn(words)) out += ObservationProblem.BANNED_WORD
        if (unknownName(words, payload)) out += ObservationProblem.NAME_NOT_IN_PAYLOAD
        if (NUMBER_WORDS.containsMatchIn(words) || ROMAN.containsMatchIn(words)) out += ObservationProblem.NUMBER_IN_WORDS
        val directions = keys.mapNotNull(::direction).toSet()
        if ((false in directions && RISE_WORDS.containsMatchIn(words)) || (true in directions && FALL_WORDS.containsMatchIn(words))) {
            out += ObservationProblem.WRONG_DIRECTION
        }
        return out
    }

    /**
     * The observation as the owner reads it, filled from the app's own figures: exact amounts
     * (never the rounded ones that were sent), shares, counts, category names, and each stand-in
     * as [name] gives it (by default the name that may be shared, else the identity's own words).
     */
    fun fill(
        observation: DigestObservation,
        payload: DigestPayload,
        name: (DigestFill.StandIn) -> String = ::defaultName,
    ): String = PLACEHOLDER.replace(observation.template) { m ->
        when (val f = requireNotNull(payload.fills[m.groupValues[1]]) { "A checked observation uses only the payload's keys." }) {
            is DigestFill.Amount -> formatExact(f.money, f.unsigned)
            is DigestFill.Share -> formatShare(f.bp)
            is DigestFill.Count -> f.count.toString()
            is DigestFill.CategoryName -> f.name
            is DigestFill.Text -> f.text
            is DigestFill.StandIn -> name(f)
        }
    }

    /** The shared name, else the merchant's identity or the person's clean name, in title case. */
    fun defaultName(s: DigestFill.StandIn): String {
        s.sharedName?.let { return it }
        val v = s.counterparty.value
        val words = if (s.isPerson) v.removePrefix("p:").substringBefore('|') else v.removePrefix("m:")
        return titleCase(words).ifEmpty { if (s.isPerson) "Someone" else "A business" }
    }
}
