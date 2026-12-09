package codes.godwill.themis.core.chat

/** One piece of an answer as the owner reads it. */
sealed interface AnswerPart {
    /** The model's own words, shown as it wrote them. */
    data class Words(val text: String) : AnswerPart {
        override fun toString(): String = "Words(hidden)"
    }

    /** A figure filled from the app's own numbers, linked to the entries behind it. */
    data class Figure(val figure: ChatFigure) : AnswerPart {
        override fun toString(): String = "Figure(${figure.ref})"
    }
}

/** One paragraph, or one item of a list. */
data class AnswerBlock(val parts: List<AnswerPart>, val bullet: Boolean) {
    override fun toString(): String = "AnswerBlock(parts=${parts.size}, bullet=$bullet)"
}

/**
 * A checked answer: its blocks of words and figures. The model's text ([template]) is kept as it
 * wrote it, references unfilled, for the conversation's history.
 *
 * Nothing the model writes is blanked out (the owner's choice, 2026-12-09): its words, numbers and
 * dates are shown as written. Exact figures still come from code: the prompt has the model cite
 * every amount it was given as a reference ({f12}), which the app fills with its own exact figure
 * and links to the payments behind it.
 */
class ChatAnswer(val template: String, val blocks: List<AnswerBlock>) {
    /** Every figure the answer shows, in order, each once. */
    val figures: List<ChatFigure> get() = blocks.flatMap { b -> b.parts.filterIsInstance<AnswerPart.Figure>().map { it.figure } }.distinctBy { it.ref }

    /** The answer as plain text with every figure filled: for copying and for TalkBack's summary. */
    fun plainText(): String = blocks.joinToString("\n") { b ->
        (if (b.bullet) "• " else "") + b.parts.joinToString("") { p ->
            when (p) {
                is AnswerPart.Words -> p.text
                is AnswerPart.Figure -> p.figure.display
            }
        }
    }

    override fun toString(): String = "ChatAnswer(blocks=${blocks.size})"

    companion object {
        /** The longest answer kept. A longer one is cut at a word, and the reply is still shown. */
        const val MAX_CHARS = 6_000

        /** A reference the model may write: a key in braces, or (a slip the prompt asks it not to make) the bare key. */
        val REFERENCE = Regex("""\{\s*(f\d{1,6})\s*\}|(?<![\p{L}\p{N}{])(f\d{1,6})(?![\p{L}\p{N}}])""")

        /** A currency word standing just before a filled amount, which carries its own ("KSh {f3}"). */
        private val CURRENCY_BEFORE = Regex("""(?i)\b(?:k?shs?\.?|kes|ksh\.?)\s*$""")

        private val MARKUP = Regex("""\*\*|__|`|^#{1,6}\s*""", RegexOption.MULTILINE)
        private val BULLET = Regex("""^\s*(?:[-*•]|\d{1,2}[.)])\s+""")

        /**
         * Splits [text] into blocks of words and figures:
         * - a reference the book holds becomes the figure, filled from the app's own numbers (in
         *   [totalsOnly], only a figure made in totals only);
         * - anything else, a reference the book does not hold included, is shown as written;
         * - markdown emphasis and headings are dropped; lines starting "- ", "* ", "• " or "1. "
         *   become list items; blank lines separate paragraphs.
         */
        fun parse(text: String, book: FigureBook, totalsOnly: Boolean = false): ChatAnswer {
            val cut = if (text.length <= MAX_CHARS) text else text.take(MAX_CHARS).substringBeforeLast(' ') + "…"
            val clean = MARKUP.replace(cut.replace("\r\n", "\n"), "")
            val blocks = ArrayList<AnswerBlock>()
            val paragraph = StringBuilder()
            fun flush(bullet: Boolean) {
                val t = paragraph.toString().trim()
                paragraph.clear()
                if (t.isEmpty()) return
                blocks += AnswerBlock(parts(t, book, totalsOnly), bullet)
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
            return ChatAnswer(cut, blocks)
        }

        private fun parts(text: String, book: FigureBook, totalsOnly: Boolean): List<AnswerPart> {
            val out = ArrayList<AnswerPart>()
            var i = 0
            for (m in REFERENCE.findAll(text)) {
                val figure = book[m.groupValues[1].ifEmpty { m.groupValues[2] }]?.takeIf { !totalsOnly || it.totalsOnly } ?: continue
                out += AnswerPart.Words(text.substring(i, m.range.first))
                // "KSh {f3}" would show the currency twice: the filled amount carries its own.
                if (figure.value is ChatValue.Amount) {
                    val last = out.last() as AnswerPart.Words
                    out[out.size - 1] = AnswerPart.Words(CURRENCY_BEFORE.replace(last.text, ""))
                }
                out += AnswerPart.Figure(figure)
                i = m.range.last + 1
            }
            out += AnswerPart.Words(text.substring(i))
            return merge(out)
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
