package codes.godwill.themis.core.chat

/** One piece of an answer as the owner reads it. */
sealed interface AnswerPart {
    /** The model's own words. Hold no figure: every digit and number word was taken out ([ChatAnswer.parse]). */
    data class Words(val text: String) : AnswerPart {
        override fun toString(): String = "Words(hidden)"
    }

    /** A figure filled from the app's own numbers, linked to the entries behind it. */
    data class Figure(val figure: ChatFigure) : AnswerPart {
        override fun toString(): String = "Figure(${figure.ref})"
    }

    /** A figure the model wrote itself, or a reference no tool gave: never shown as a figure. */
    data object Untraced : AnswerPart
}

/** One paragraph, or one item of a list. */
data class AnswerBlock(val parts: List<AnswerPart>, val bullet: Boolean) {
    override fun toString(): String = "AnswerBlock(parts=${parts.size}, bullet=$bullet)"
}

/**
 * A checked answer: its blocks, and how many figures were held back as untraced. The model's text
 * ([template]) is kept as it wrote it, references unfilled, for the conversation's history.
 */
class ChatAnswer(val template: String, val blocks: List<AnswerBlock>, val untraced: Int) {
    /** Every figure the answer shows, in order, each once. */
    val figures: List<ChatFigure> get() = blocks.flatMap { b -> b.parts.filterIsInstance<AnswerPart.Figure>().map { it.figure } }.distinctBy { it.ref }

    /** The answer as plain text with every figure filled: for copying and for TalkBack's summary. */
    fun plainText(untracedText: String): String = blocks.joinToString("\n") { b ->
        (if (b.bullet) "• " else "") + b.parts.joinToString("") { p ->
            when (p) {
                is AnswerPart.Words -> p.text
                is AnswerPart.Figure -> p.figure.display
                AnswerPart.Untraced -> untracedText
            }
        }
    }

    override fun toString(): String = "ChatAnswer(blocks=${blocks.size}, untraced=$untraced)"

    companion object {
        /** The longest answer kept. A longer one is cut at a word, and the reply is still shown. */
        const val MAX_CHARS = 6_000

        /**
         * A reference the model may write: a key in braces, or (a slip the prompt asks it not to
         * make) the bare key. Anything else in braces is not a figure.
         */
        val REFERENCE = Regex("""\{\s*(f\d{1,6})\s*\}|(?<![\p{L}\p{N}{])(f\d{1,6})(?![\p{L}\p{N}}])""")

        /** Anything else in braces, which a well-behaved answer never has: a made-up key. */
        private val BRACED = Regex("""\{[^{}\n]{0,40}\}""")

        /**
         * A figure the model wrote itself: a run of digits in any script, numeric letters
         * included ("Ⅻ"), with the separators of a number and a percent sign, "percent", "k" or
         * "x" after it. Glued to letters too ("KSh12345"): only a name a tool sent keeps its digits.
         */
        private val DIGITS = Regex(
            """[\p{Nd}\p{No}\p{Nl}](?:[\p{Nd}\p{No}\p{Nl},.:/']*[\p{Nd}\p{No}\p{Nl}])?(?:\s?%|\s?(?i:per\s?cent)\b|[kKxX]\b)?""",
        )

        /**
         * A count or a proportion in words: two to ninety-nine ("twenty-five percent"), and words
         * that are a ratio on their own ("twice", "doubled"). "One" is left alone: prose needs it.
         */
        private val NUMBER_WORDS = Regex(
            """(?i)\b(?:(?:two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|dozen|""" +
                """(?:twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety)(?:[\s-](?:one|two|three|four|five|six|seven|eight|nine))?)(?:\s+per\s?cent)?""" +
                """|twice|thrice|doubled?|tripled?|per\s?cent|percent)\b""",
        )

        /** A magnitude written in words ("two thousand", "a million", "laki tatu"): a figure too. */
        private val MAGNITUDE = Regex(
            """(?i)\b(?:(?:a|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|fifteen|twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety|a few|several|hundred)[\s-]+)*(?:hundreds?|thousands?|millions?|billions?|laki|elfu|milioni)\b(?:[\s-]+(?:moja|mbili|tatu|nne|tano|sita|saba|nane|tisa|kumi))?""",
        )

        /** A currency word standing just before a filled amount, which carries its own ("KSh {f3}"). */
        private val CURRENCY_BEFORE = Regex("""(?i)\b(?:k?shs?\.?|kes|ksh\.?)\s*$""")

        private val MARKUP = Regex("""\*\*|__|`|^#{1,6}\s*""", RegexOption.MULTILINE)
        private val BULLET = Regex("""^\s*(?:[-*•]|\d{1,2}[.)])\s+""")

        /**
         * Checks [text] against [book] and splits it into blocks of words and figures:
         * - a reference the book holds becomes the figure, filled from the app's own numbers;
         * - a reference it does not hold, anything else in braces, a run of digits outside a
         *   reference (other than inside a name a tool sent, [FigureBook.namesWithDigits]) and a
         *   magnitude in words each become [AnswerPart.Untraced], counted in [ChatAnswer.untraced];
         * - markdown emphasis and headings are dropped; lines starting "- ", "* ", "• " or "1. "
         *   become list items; blank lines separate paragraphs.
         */
        fun parse(text: String, book: FigureBook): ChatAnswer {
            val cut = if (text.length <= MAX_CHARS) text else text.take(MAX_CHARS).substringBeforeLast(' ') + "…"
            val clean = MARKUP.replace(cut.replace("\r\n", "\n"), "")
            val blocks = ArrayList<AnswerBlock>()
            var untraced = 0
            val paragraph = StringBuilder()
            fun flush(bullet: Boolean) {
                val t = paragraph.toString().trim()
                paragraph.clear()
                if (t.isEmpty()) return
                val (parts, n) = parts(t, book)
                untraced += n
                blocks += AnswerBlock(parts, bullet)
            }
            for (line in clean.split('\n')) {
                val bullet = BULLET.find(line)
                when {
                    line.isBlank() -> flush(false)
                    bullet != null -> {
                        flush(false)
                        paragraph.append(line.substring(bullet.range.last + 1))
                        flush(true)
                    }
                    else -> {
                        if (paragraph.isNotEmpty()) paragraph.append(' ')
                        paragraph.append(line.trim())
                    }
                }
            }
            flush(false)
            return ChatAnswer(cut, blocks, untraced)
        }

        /** The parts of one block, and how many of them are untraced. */
        private fun parts(text: String, book: FigureBook): Pair<List<AnswerPart>, Int> {
            val out = ArrayList<AnswerPart>()
            var untraced = 0
            var i = 0
            for (m in REFERENCE.findAll(text)) {
                untraced += words(text.substring(i, m.range.first), book, out)
                val figure = book[m.groupValues[1].ifEmpty { m.groupValues[2] }]
                if (figure == null) {
                    out += AnswerPart.Untraced
                    untraced++
                } else {
                    // "KSh {f3}" would show the currency twice: the filled amount carries its own.
                    if (figure.value is ChatValue.Amount) {
                        val last = out.lastOrNull() as? AnswerPart.Words
                        if (last != null) {
                            val trimmed = CURRENCY_BEFORE.replace(last.text, "")
                            if (trimmed != last.text) out[out.size - 1] = AnswerPart.Words(trimmed)
                        }
                    }
                    out += AnswerPart.Figure(figure)
                }
                i = m.range.last + 1
            }
            untraced += words(text.substring(i), book, out)
            return merge(out) to untraced
        }

        /** Adds [s] to [out] as words, with every figure in it replaced by [AnswerPart.Untraced]. Returns how many. */
        private fun words(s: String, book: FigureBook, out: MutableList<AnswerPart>): Int {
            if (s.isEmpty()) return 0
            // Names a tool sent keep their digits: each is held out of the scan, then put back.
            val protected = ArrayList<IntRange>()
            for (name in book.namesWithDigits) {
                var from = 0
                while (true) {
                    val at = s.indexOf(name, from, ignoreCase = true)
                    if (at < 0) break
                    protected += at until at + name.length
                    from = at + name.length
                }
            }
            val hits = (BRACED.findAll(s) + DIGITS.findAll(s) + MAGNITUDE.findAll(s) + NUMBER_WORDS.findAll(s))
                .map { it.range }
                .filter { r -> protected.none { p -> r.first >= p.first && r.last <= p.last } }
                .sortedWith(compareBy<IntRange> { it.first }.thenByDescending { it.last })
                .toList()
            var n = 0
            var i = 0
            for (r in hits) {
                if (r.first < i) continue
                if (r.first > i) out += AnswerPart.Words(s.substring(i, r.first))
                out += AnswerPart.Untraced
                n++
                i = r.last + 1
            }
            if (i < s.length) out += AnswerPart.Words(s.substring(i))
            return n
        }

        /** Joins neighbouring words and drops empty ones. */
        private fun merge(parts: List<AnswerPart>): List<AnswerPart> {
            val out = ArrayList<AnswerPart>()
            for (p in parts) {
                val last = out.lastOrNull()
                if (p is AnswerPart.Words && p.text.isEmpty()) continue
                if (p is AnswerPart.Words && last is AnswerPart.Words) out[out.size - 1] = AnswerPart.Words(last.text + p.text) else out += p
            }
            return out
        }
    }
}
