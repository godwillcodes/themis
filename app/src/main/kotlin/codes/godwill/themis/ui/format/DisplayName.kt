package codes.godwill.themis.ui.format

/**
 * How a merchant's or person's name is shown. Banks and wallets print names in capitals
 * ("EXAMPLE SUPERMARKET"); on screen that reads as shouting, so names are shown in title case.
 * Display only: the stored name, every match and every key keep the printed form.
 *
 * Rules, in order, per word:
 * - A word already in mixed case is kept as written ("McDonald's", "iPhone").
 * - Known initialisms keep their capitals ("KPLC", "KFC"); brands with a fixed spelling use it
 *   ("Absa", "M-PESA").
 * - A single letter, or letters joined by dots ("J.", "A.B."), stay capital: they are initials.
 * - Small joining words ("of", "and", "the", "&") are lower case except at the start.
 * - Otherwise the first letter is capital and the rest lower case, also after a hyphen or an
 *   apostrophe at the start of a part ("O'NEIL" → "O'Neil", "KIM-LEE" → "Kim-Lee"). An
 *   apostrophe-s stays lower case ("MAMA'S" → "Mama's").
 * Spacing is collapsed to single spaces. Words with digits are lower-cased after the first
 * letter only when they start with a letter ("SHOP2" → "Shop2"); pure numbers are unchanged.
 */
fun displayName(raw: String): String {
    val words = raw.trim().split(SPACES).filter { it.isNotEmpty() }
    return words.mapIndexed { index, word -> displayWord(word, first = index == 0) }.joinToString(" ")
}

private fun displayWord(word: String, first: Boolean): String {
    val upper = word.uppercase()
    FIXED[upper]?.let { return it }
    if (upper in INITIALISMS) return upper
    if (word.any { it.isLowerCase() } && word.any { it.isUpperCase() }) return word
    if (INITIALS.matches(word)) return upper
    val lower = word.lowercase()
    if (!first && lower in SMALL) return lower
    return titleParts(lower)
}

/** Capitalises the start of the word and of each part after a hyphen, slash or leading apostrophe. */
private fun titleParts(lower: String): String {
    val out = StringBuilder(lower.length)
    var startOfPart = true
    for ((i, c) in lower.withIndex()) {
        if (startOfPart && c.isLetter()) {
            out.append(c.titlecaseChar())
            startOfPart = false
            continue
        }
        out.append(c)
        startOfPart = when (c) {
            '-', '/', '(' -> true
            // O'Neil and D'Souza capitalise after the apostrophe; Mama's does not.
            '\'', '’' -> i == 1 && lower.length > 3
            else -> startOfPart && !c.isLetterOrDigit()
        }
    }
    return out.toString()
}

private val SPACES = Regex("\\s+")
private val INITIALS = Regex("[A-Za-z](?:\\.[A-Za-z])*\\.?")
private val SMALL = setOf("of", "and", "the", "&", "at", "for", "in", "on", "de", "la", "le")
private val INITIALISMS = setOf(
    "KPLC", "KFC", "KCB", "NCBA", "DTB", "I&M", "HF", "NHIF", "SHA", "NSSF", "KRA", "KQ", "KTDA",
    "ATM", "POS", "CBD", "ABC", "BBQ", "TV", "UK", "USA", "EU", "SMS", "ID",
    "II", "III", "IV",
)
private val FIXED = mapOf(
    "ABSA" to "Absa",
    "M-PESA" to "M-PESA",
    "MPESA" to "M-PESA",
    "LTD" to "Ltd",
    "PLC" to "PLC",
    "GOTV" to "GOtv",
    "DSTV" to "DStv",
)
