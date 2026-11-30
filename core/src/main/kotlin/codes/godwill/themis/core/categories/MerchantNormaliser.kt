package codes.godwill.themis.core.categories

import java.text.Normalizer
import java.util.Locale

/**
 * Turns the counterparty text printed on a message into a stable merchant name, so that every way
 * one merchant is printed becomes one identity: "UBER *TRIP", "UBER * PENDING" and "help.uber.com"
 * are all "uber"; "NAIVAS WESTLANDS 2" is "naivas"; "Java House Ltd." is "java house".
 *
 * Pure and deterministic. [clean] applies these rules, in this order:
 *
 *  1. Unicode is decomposed (NFKD) and accents are dropped; everything is lower-cased.
 *  2. "&" becomes "and"; apostrophes are removed ("cj's" is "cjs"); a star is spaced out.
 *  3. A website ("help.uber.com", "https://www.example.co.ke/pay", "bolt.eu/o/2405", or one with
 *     a country code glued on, "help.uber.comnl") is replaced by its brand label: the label just
 *     before its public suffix ("uber", "example", "bolt"), or a listed product subdomain of it
 *     ([SUBDOMAIN_BRANDS]: "aws.amazon.com" is "aws"). The label is the name even when it is also
 *     a noise word ("trip.com" is "trip").
 *  4. A payment-processor star: in "LEFT*RIGHT" the left side is the merchant ("UBER *TRIP" is
 *     "uber"), unless the left side is a processor or a marketplace that bills for others
 *     ([PROCESSORS]: "PAYPAL *EXAMPLE" is "example"). A known sub-brand after the star is kept
 *     ([SUB_BRANDS]: "UBER *EATS" is "uber eats"). Words after a processor's star that hold a
 *     digit are a per-transaction code and are dropped; when nothing else is left, the processor
 *     is the name ("PP*1234CODE" and "PP*5678CODE" are both "pp").
 *  5. Every other character that is not a-z or 0-9 separates words.
 *  6. Noise words are dropped wherever they stand ([NOISE]: "pending", "pos", "lipa na m-pesa"
 *     and the like); "trip" and "trips" only after the first word ("UBER TRIP" is "uber"); and
 *     [LEADING_NOISE] words only at the start ("MERCHANT JUMIA" is "jumia").
 *  7. Trailing tails are dropped, repeatedly, while more than one word is left: words that hold a
 *     digit (branch and reference numbers: "naivas westlands 2", "shop no2", "shop br12 mombasa"),
 *     company forms ("ltd", "limited", "plc", "kenya", "k" from "(K)"), country codes, and known
 *     towns and Nairobi areas ("westlands", "nairobi", "mombasa"). Two guards keep different
 *     merchants apart: a word with a digit is kept when dropping it would leave a single word
 *     ("studio 54" against "studio 7"), and any other tail is kept when dropping it would leave a
 *     single generic word ([GENERIC]: "cafe karen" against "cafe kilimani"). A word with a digit
 *     inside the name, followed by a word that is not a tail, is part of the name ("area 51
 *     lounge").
 *  8. A word repeated straight after itself, or a later repeat of the first word ("uber uber"),
 *     is dropped.
 *
 * What is left, joined by single spaces, is the clean name; nothing left means null.
 * [identity] then reduces a name to a known brand when one is printed at its start ("java house
 * junction" is "java house", "quick mart" is "quickmart"), looking first at the name before rule 7
 * dropped its tails, so that a brand whose name ends in a tail word is still found ("text book
 * centre").
 */
object MerchantNormaliser {

    /**
     * Processors and marketplaces that print their own name before the merchant's, with a star.
     * Short forms are the ones card networks commonly show: "SQ *" (Square), "SP *" (Shopify),
     * "PP*" (PayPal), "DLO*" (dLocal), "FLW*" (Flutterwave).
     */
    private val PROCESSORS = setOf(
        "paypal", "pp", "sq", "sp", "dlo", "dlocal", "flw", "flutterwave", "pesapal", "ipay", "paddle", "fs", "fastspring",
        "stripe", "payu", "cellulant", "dpo", "2co", "checkout",
    )

    /** Words after a star that name a different product of the same brand. */
    private val SUB_BRANDS = mapOf("uber" to setOf("eats"), "bolt" to setOf("food"))

    /** Words that never help name a merchant. */
    private val NOISE = setOf(
        "pending", "pos", "purchase", "ecom", "www", "http", "https",
        "lipa", "na", "mpesa", "pesa", "till", "paybill", "via",
    )

    /** Noise only after the first word: "UBER TRIP" is "uber", but "TRIP ADVISOR" keeps its name. */
    private val NOISE_AFTER_FIRST = setOf("trip", "trips")

    /** Noise only at the start of a name, as some banks print it: "MERCHANT JUMIA" is "jumia". */
    private val LEADING_NOISE = setOf("merchant")

    /**
     * Generic words that are not a merchant on their own. A tail is never dropped when that would
     * leave one of these alone: "CAFE KAREN" and "CAFE KILIMANI" are two merchants, not "cafe".
     */
    private val GENERIC = setOf(
        "cafe", "hotel", "studio", "shop", "bar", "restaurant", "lounge", "salon", "store", "centre", "center", "mall",
    )

    /** Product subdomains that are a brand of their own: "aws.amazon.com" is AWS, not Amazon. */
    private val SUBDOMAIN_BRANDS = mapOf("amazon" to setOf("aws"))

    /** Company forms and country words that end a name. */
    private val COMPANY_TAILS = setOf(
        "ltd", "limited", "plc", "llc", "inc", "incorporated", "co", "company", "corp", "corporation", "gmbh", "bv",
        "pty", "sa", "sarl", "ag", "and", "kenya", "ke", "k", "ea", "africa", "east", "group", "holdings", "international", "intl",
    )

    /** Country codes that end a card descriptor. Only those that are not also common merchant words. */
    private val COUNTRY_TAILS = setOf("ug", "tz", "rw", "us", "usa", "gb", "uk", "nl", "ie", "lu", "de", "fr", "ae", "za", "cn", "sg")

    /** Towns and Nairobi areas that end a name. A word not listed stays in the name. */
    private val PLACE_TAILS = setOf(
        "nairobi", "nbi", "nrb", "mombasa", "msa", "kisumu", "nakuru", "eldoret", "thika", "machakos", "nyeri", "kiambu",
        "nanyuki", "naivasha", "malindi", "kitale", "kericho", "kakamega", "kisii", "meru", "embu", "ruiru", "kikuyu",
        "limuru", "kitengela", "athi", "westlands", "karen", "kilimani", "lavington", "parklands", "gigiri",
        "upperhill", "kileleshwa", "runda", "embakasi", "kasarani", "rongai", "syokimau", "mlolongo", "juja", "ngong",
        "kahawa", "diani", "kilifi", "narok", "kajiado", "utawala", "ruaka", "buruburu", "kangemi", "donholm",
        "kawangware", "kabete", "roysambu", "cbd", "branch", "br", "outlet", "mall", "centre", "center", "plaza",
        "london", "amsterdam", "dublin", "cork", "luxembourg", "paris", "berlin", "singapore", "dubai",
        "kampala", "kigali", "arusha",
    )

    /** Second-level labels of country suffixes: the "co" in "example.co.ke". */
    private val SECOND_LEVEL = setOf("co", "com", "ac", "or", "go", "ne", "net", "org", "gov", "edu", "sc", "me")

    private val COMBINING = Regex("\\p{M}+")
    private val WEBSITE = Regex(
        """(?:https?://)?((?:[a-z0-9-]{1,63}\.){1,5}""" +
            """(?:com|net|org|co|io|ke|uk|nl|lu|ie|eu|app|ai|tv|me|us|de|fr|dev|store|shop|africa|info|biz)(?:[a-z]{2})?)""" +
            """(?:/\S{0,200})?""",
    )
    private val SEPARATOR = Regex("[^a-z0-9]+")
    private val WHITESPACE = Regex("\\s+")
    private val MPESA = Regex("""\bm[\s-]?pesa\b""")
    private val DIGIT = Regex("\\d")

    /** The clean merchant name, or null when nothing of a name is left. See the rules above. */
    fun clean(raw: String?): String? = words(raw)?.let { finish(stripTails(it)) }

    /** The name with rules 1 to 6 and 8 applied but no tails dropped: "text book centre". */
    internal fun unstripped(raw: String?): String? = words(raw)?.let { finish(it) }

    /** Rules 1 to 6: the name's words, before tails and repeats are dropped. Null for blank text. */
    private fun words(raw: String?): List<String>? {
        if (raw.isNullOrBlank()) return null
        var text = fold(raw.take(MAX_LENGTH))
        text = text.replace("&", " and ").replace("'", "").replace("\u2019", "").replace("*", " * ").replace(MPESA, " mpesa ")
        val labels = mutableSetOf<String>()
        text = text.split(WHITESPACE).joinToString(" ") { token -> websiteBrand(token)?.also { labels += it } ?: token }
        text = starSplit(text)
        val words = text.split(SEPARATOR).filter { it.isNotEmpty() }
            .filterIndexed { i, w -> w in labels || (w !in NOISE && (i == 0 || w !in NOISE_AFTER_FIRST)) }
        return words.dropWhile { it in LEADING_NOISE }.ifEmpty { words }
    }

    /** Rule 7, with its two guards. */
    private fun stripTails(words: List<String>): List<String> {
        val list = words.toMutableList()
        while (list.size > 1) {
            val last = list.last()
            if (DIGIT.containsMatchIn(last)) {
                if (list.size == 2) break
            } else if (last in COMPANY_TAILS || last in COUNTRY_TAILS || last in PLACE_TAILS) {
                if (list.size == 2 && list.first() in GENERIC) break
            } else {
                break
            }
            list.removeAt(list.lastIndex)
        }
        return list
    }

    /** Rule 8 and the join. */
    private fun finish(words: List<String>): String? {
        val out = mutableListOf<String>()
        for (w in words) {
            if (out.isNotEmpty() && (out.last() == w || out.first() == w)) continue
            out += w
        }
        return out.joinToString(" ").ifEmpty { null }
    }

    /** Unicode decomposed (NFKD), accents dropped, lower-cased. Also used for people's names. */
    internal fun fold(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFKD).replace(COMBINING, "").lowercase(Locale.ROOT)

    /**
     * The merchant identity: a known brand's ID when the name starts with one of its aliases
     * ([StarterMap.brandOf]; looked up first on the name before its tails were dropped, then on
     * the clean name), else the clean name itself. When the name gives nothing, or gives no known
     * brand but the location is a website of one ("help.uber.com"), the location decides.
     */
    fun identity(raw: String?, location: String? = null): String? {
        unstripped(raw)?.let { StarterMap.brandOf(it) }?.let { return it.id }
        val name = clean(raw)
        name?.let { StarterMap.brandOf(it) }?.let { return it.id }
        val place = location?.let { websiteOnly(it) }
        place?.let { StarterMap.brandOf(it) }?.let { return it.id }
        return name ?: place
    }

    /** The brand label of a location that is a website, or null when it is a town or anything else. */
    internal fun websiteOnly(location: String): String? = websiteBrand(fold(location.trim()))

    /** "help.uber.com" is "uber"; "www.example.co.ke/pay" is "example"; a token that is not a website is null. */
    internal fun websiteBrand(token: String): String? {
        val m = WEBSITE.matchEntire(token) ?: return null
        val labels = m.groupValues[1].split('.').toMutableList()
        if (labels.size < 2) return null
        labels.removeAt(labels.lastIndex) // the top-level domain, with any country code glued on
        if (labels.size >= 2 && labels.last() in SECOND_LEVEL) labels.removeAt(labels.lastIndex)
        var brand = labels.last().trim('-')
        if (labels.size >= 2 && labels[labels.lastIndex - 1] in SUBDOMAIN_BRANDS[brand].orEmpty()) brand = labels[labels.lastIndex - 1]
        return brand.takeIf { it.any(Char::isLetter) }
    }

    private fun starSplit(text: String): String {
        val star = text.indexOf('*')
        if (star < 0) return text
        val left = text.substring(0, star).trim()
        val right = text.substring(star + 1).replace('*', ' ').trim()
        val leftWords = left.split(SEPARATOR).filter { it.isNotEmpty() }
        val rightWords = right.split(SEPARATOR).filter { it.isNotEmpty() && it !in NOISE }
        if (leftWords.isEmpty()) return right
        if (leftWords.joinToString(" ") in PROCESSORS) {
            // A word with a digit after a processor's star is a per-transaction code, not a name.
            val named = rightWords.filter { !DIGIT.containsMatchIn(it) }
            return if (named.isEmpty()) left else named.joinToString(" ")
        }
        val sub = SUB_BRANDS[leftWords.last()]
        if (sub != null && rightWords.firstOrNull() in sub) return "$left ${rightWords.first()}"
        return left
    }

    private const val MAX_LENGTH = 200
}
