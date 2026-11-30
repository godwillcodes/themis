package codes.godwill.themis.core.digest

/**
 * The little JSON the digest needs, with no library: a value type, a compact renderer whose
 * output depends only on the value (objects keep the order they were built in), and a strict
 * parser for replies.
 *
 * Strict means: one value and nothing after it but whitespace; no comments, no trailing commas,
 * no single quotes, no leading zeros, no NaN; a key may appear once per object; nesting is at
 * most [Json.MAX_DEPTH] deep and the text at most [Json.MAX_CHARS] long. Anything else is a
 * [JsonError], which carries a reason code and never any part of the text.
 */
sealed interface JsonValue {
    data class Str(val value: String) : JsonValue {
        override fun toString(): String = "Str(hidden)"
    }

    /** A number, kept as its JSON text. Made only by the parser and [Json.num], so its text is always a valid JSON number. */
    class Num internal constructor(val text: String) : JsonValue {
        init {
            require(NUMBER.matches(text)) { "not a JSON number" }
        }

        override fun equals(other: Any?): Boolean = other is Num && other.text == text
        override fun hashCode(): Int = text.hashCode()
        override fun toString(): String = "Num(hidden)"

        private companion object {
            val NUMBER = Regex("""-?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][+-]?[0-9]+)?""")
        }
    }

    data class Bool(val value: Boolean) : JsonValue

    object Null : JsonValue {
        override fun toString(): String = "Null"
    }

    /** Holds its own unmodifiable copy of [items]: changing the list it was made from changes nothing. */
    class Arr(items: List<JsonValue>) : JsonValue {
        val items: List<JsonValue> = java.util.Collections.unmodifiableList(ArrayList(items))

        override fun equals(other: Any?): Boolean = other is Arr && other.items == items
        override fun hashCode(): Int = items.hashCode()
        override fun toString(): String = "Arr(size=${items.size})"
    }

    /**
     * Keys in insertion order; the renderer keeps that order. Holds its own unmodifiable copy of
     * [fields]: changing the map it was made from, before or after, changes nothing that is sent.
     */
    class Obj(fields: Map<String, JsonValue>) : JsonValue {
        val fields: Map<String, JsonValue> = java.util.Collections.unmodifiableMap(LinkedHashMap(fields))

        override fun equals(other: Any?): Boolean = other is Obj && other.fields == fields
        override fun hashCode(): Int = fields.hashCode()
        override fun toString(): String = "Obj(size=${fields.size})"
    }
}

class JsonError(val reason: String) : Exception(reason)

object Json {
    const val MAX_DEPTH = 16
    const val MAX_CHARS = 20_000

    fun obj(vararg pairs: Pair<String, JsonValue>): JsonValue.Obj = JsonValue.Obj(linkedMapOf(*pairs))
    fun str(s: String): JsonValue.Str = JsonValue.Str(s)
    fun num(n: Long): JsonValue.Num = JsonValue.Num(n.toString())

    fun render(v: JsonValue): String = StringBuilder().also { write(it, v) }.toString()

    private fun write(sb: StringBuilder, v: JsonValue) {
        when (v) {
            is JsonValue.Str -> quote(sb, v.value)
            is JsonValue.Num -> sb.append(v.text)
            is JsonValue.Bool -> sb.append(v.value)
            JsonValue.Null -> sb.append("null")
            is JsonValue.Arr -> {
                sb.append('[')
                v.items.forEachIndexed { i, item ->
                    if (i > 0) sb.append(',')
                    write(sb, item)
                }
                sb.append(']')
            }
            is JsonValue.Obj -> {
                sb.append('{')
                var first = true
                for ((k, item) in v.fields) {
                    if (!first) sb.append(',')
                    first = false
                    quote(sb, k)
                    sb.append(':')
                    write(sb, item)
                }
                sb.append('}')
            }
        }
    }

    private fun quote(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) {
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' || c == ' ' || c == ' ' -> sb.append("\\u").append(Integer.toHexString(c.code).padStart(4, '0'))
                else -> sb.append(c)
            }
        }
        sb.append('"')
    }

    /**
     * Parses [text] strictly. Throws [JsonError] for anything that is not exactly one JSON value.
     * [maxChars] is [MAX_CHARS], a reply's bound, unless a file of the app's own needs more.
     */
    fun parse(text: String, maxChars: Int = MAX_CHARS): JsonValue {
        if (text.length > maxChars) throw JsonError("too_long")
        val p = Parser(text)
        p.ws()
        val v = p.value(0)
        p.ws()
        if (p.i != text.length) throw JsonError("trailing_content")
        return v
    }

    private class Parser(val s: String) {
        var i = 0

        fun ws() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\t' || s[i] == '\n' || s[i] == '\r')) i++
        }

        fun value(depth: Int): JsonValue {
            if (depth >= MAX_DEPTH) throw JsonError("too_deep")
            if (i >= s.length) throw JsonError("unexpected_end")
            return when (val c = s[i]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> JsonValue.Str(string())
                't' -> literal("true", JsonValue.Bool(true))
                'f' -> literal("false", JsonValue.Bool(false))
                'n' -> literal("null", JsonValue.Null)
                else -> if (c == '-' || c in '0'..'9') number() else throw JsonError("unexpected_character")
            }
        }

        fun literal(word: String, v: JsonValue): JsonValue {
            if (!s.startsWith(word, i)) throw JsonError("bad_literal")
            i += word.length
            return v
        }

        fun obj(depth: Int): JsonValue {
            i++
            val fields = LinkedHashMap<String, JsonValue>()
            ws()
            if (i < s.length && s[i] == '}') {
                i++
                return JsonValue.Obj(fields)
            }
            while (true) {
                ws()
                if (i >= s.length || s[i] != '"') throw JsonError("expected_key")
                val k = string()
                if (k in fields) throw JsonError("duplicate_key")
                ws()
                expect(':')
                ws()
                fields[k] = value(depth + 1)
                ws()
                if (i >= s.length) throw JsonError("unexpected_end")
                if (s[i] == ',') {
                    i++
                    continue
                }
                expect('}')
                return JsonValue.Obj(fields)
            }
        }

        fun arr(depth: Int): JsonValue {
            i++
            val items = ArrayList<JsonValue>()
            ws()
            if (i < s.length && s[i] == ']') {
                i++
                return JsonValue.Arr(items)
            }
            while (true) {
                ws()
                items += value(depth + 1)
                ws()
                if (i >= s.length) throw JsonError("unexpected_end")
                if (s[i] == ',') {
                    i++
                    continue
                }
                expect(']')
                return JsonValue.Arr(items)
            }
        }

        fun expect(c: Char) {
            if (i >= s.length || s[i] != c) throw JsonError("expected_${if (c == ':') "colon" else "close"}")
            i++
        }

        fun string(): String {
            i++
            val sb = StringBuilder()
            while (true) {
                if (i >= s.length) throw JsonError("unterminated_string")
                val c = s[i++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (i >= s.length) throw JsonError("unterminated_string")
                        when (s[i++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000c')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) throw JsonError("bad_escape")
                                val hex = s.substring(i, i + 4)
                                if (!hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) throw JsonError("bad_escape")
                                sb.append(hex.toInt(16).toChar())
                                i += 4
                            }
                            else -> throw JsonError("bad_escape")
                        }
                    }
                    c < ' ' -> throw JsonError("control_character")
                    else -> sb.append(c)
                }
            }
        }

        fun number(): JsonValue {
            val start = i
            if (s[i] == '-') i++
            if (i >= s.length) throw JsonError("bad_number")
            if (s[i] == '0') {
                i++
            } else if (s[i] in '1'..'9') {
                while (i < s.length && s[i] in '0'..'9') i++
            } else {
                throw JsonError("bad_number")
            }
            if (i < s.length && s[i] == '.') {
                i++
                val d = i
                while (i < s.length && s[i] in '0'..'9') i++
                if (i == d) throw JsonError("bad_number")
            }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                val d = i
                while (i < s.length && s[i] in '0'..'9') i++
                if (i == d) throw JsonError("bad_number")
            }
            if (i < s.length && s[i] in '0'..'9') throw JsonError("bad_number")
            return JsonValue.Num(s.substring(start, i))
        }
    }
}
