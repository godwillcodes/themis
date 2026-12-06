package codes.godwill.themis.core.chat

import codes.godwill.themis.core.Money
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonValue
import codes.godwill.themis.core.digest.formatExact
import codes.godwill.themis.core.digest.formatRounded
import codes.godwill.themis.core.digest.formatShare

/*
 * The AI chat: the owner asks about their money and the model answers in words. Pure, like the
 * digest: no clock, no I/O, no randomness, no logging, and no network code.
 *
 * Arithmetic happens in code. The model never sees a figure it could quote as its own: every
 * figure a tool gives it comes with a reference ("f12"), and the model writes the reference in
 * curly braces ("{f12}") where the figure belongs. The app fills each reference from its own
 * numbers ([ChatFigure.display], always exact) and links it to the entries behind it. A figure
 * the model writes itself, or a reference no tool gave, is never shown as a figure
 * ([ChatAnswer.parse]).
 */

/** What a reference stands for. Held on the phone; only [ChatFigure.sent] went to the model. */
sealed interface ChatValue {
    /** An amount. [unsigned]: a change, shown without its sign, because the words around it say up or down. */
    data class Amount(val money: Money, val unsigned: Boolean = false) : ChatValue {
        override fun toString(): String = "Amount(hidden)"
    }

    data class Count(val count: Int) : ChatValue {
        override fun toString(): String = "Count(hidden)"
    }

    /** A share in parts per ten thousand. */
    data class Share(val bp: Int) : ChatValue {
        override fun toString(): String = "Share(hidden)"
    }

    /** A date, a span of dates or a time, as the owner reads it ("Tue 3 Nov 2026"). */
    data class When(val text: String) : ChatValue {
        override fun toString(): String = "When(hidden)"
    }
}

/**
 * One figure a tool gave the model. [entries] are the ledger entries behind it, in time order,
 * so a tap on the figure opens exactly the payments that make it up: for an amount, its lines
 * add up to it ([ChatTools] builds every amount from [codes.godwill.themis.core.engine.Figure]).
 */
class ChatFigure(
    val ref: String,
    val value: ChatValue,
    /** The text the model was given: exact in full detail, rounded to ten shillings in totals only. */
    val sent: String,
    val entries: List<TransactionKey>,
    /** What it is, in the tool's words ("money out, food"), for the sheet that lists its entries. */
    val label: String,
    /**
     * For an amount built from entries: what each of [entries] adds to it, in the same order (an
     * entry's fee, for a total of fees). They add up to the amount. Null for any other figure.
     */
    val parts: List<Money>? = null,
    /**
     * Made in totals only. A totals-only answer may use only such figures: one made in full detail
     * is never sent again, nor filled in, once the chat is in totals only.
     */
    val totalsOnly: Boolean = false,
) {
    /** The figure as the owner reads it: always the exact value, never the rounded one that was sent. */
    val display: String
        get() = when (val v = value) {
            is ChatValue.Amount -> formatExact(v.money, v.unsigned)
            is ChatValue.Count -> v.count.toString()
            is ChatValue.Share -> formatShare(v.bp)
            is ChatValue.When -> v.text
        }

    override fun toString(): String = "ChatFigure($ref, hidden)"
}

/**
 * Every figure of one conversation, by reference. References are "f1", "f2"... in the order the
 * tools made them, never reused, so an answer can still use a figure from an earlier question.
 */
class FigureBook(
    initial: Collection<ChatFigure> = emptyList(),
    names: Collection<String> = emptyList(),
    nextRef: Int = 1,
    /** Everything this conversation sent in totals only, so no later figure can be subtracted to tell one person ([ChatTools]). */
    val guard: SentGuard = SentGuard(),
) {
    private val byRef = LinkedHashMap<String, ChatFigure>()
    private var next = maxOf(1, nextRef)
    private val digitNames = LinkedHashSet<String>(names)

    /**
     * Names the tools sent that hold a digit ("Naivas Westlands 2"). The answer checker lets the
     * model write these as they were sent; any other digit is a figure it made up.
     */
    val namesWithDigits: Set<String> get() = digitNames

    /** Notes a name a tool sent, for [namesWithDigits]. */
    fun noteName(name: String) {
        if (name.any { Character.isDigit(it) }) digitNames += name
    }

    init {
        for (f in initial) {
            byRef[f.ref] = f
            f.ref.removePrefix(PREFIX).toIntOrNull()?.let { if (it >= next) next = it + 1 }
        }
    }

    val size: Int get() = byRef.size

    operator fun get(ref: String): ChatFigure? = byRef[ref]

    fun all(): List<ChatFigure> = byRef.values.toList()

    /**
     * Adds a figure and returns its reference. [rounded] sends an amount rounded to ten shillings;
     * [totalsOnly] marks a figure made in totals only.
     */
    fun add(
        value: ChatValue,
        entries: List<TransactionKey>,
        label: String,
        rounded: Boolean = false,
        parts: List<Money>? = null,
        totalsOnly: Boolean = false,
    ): String {
        require(parts == null || parts.size == entries.size) { "One part per entry." }
        val ref = PREFIX + next++
        val sent = when (value) {
            is ChatValue.Amount -> if (rounded) {
                formatRounded(if (value.unsigned) Money(Math.abs(value.money.minorUnits), value.money.currency) else value.money, signed = false)
            } else {
                formatExact(value.money, value.unsigned)
            }
            is ChatValue.Count -> value.count.toString()
            is ChatValue.Share -> formatShare(value.bp)
            is ChatValue.When -> value.text
        }
        byRef[ref] = ChatFigure(ref, value, sent, entries, label, parts, totalsOnly)
        return ref
    }

    /** What a tool result carries for a figure: its reference and the text the model may reason with. */
    fun json(ref: String): JsonValue.Obj = Json.obj("ref" to Json.str(ref), "value" to Json.str(byRef.getValue(ref).sent))

    /**
     * The book with only the figures in [refs] (the ones kept answers use), each with at most
     * [maxEntries] entries, the newest. References are still never reused.
     */
    fun keeping(refs: Set<String>, maxEntries: Int): FigureBook {
        val kept = byRef.values.filter { it.ref in refs }.map { f ->
            if (f.entries.size <= maxEntries) {
                f
            } else {
                ChatFigure(f.ref, f.value, f.sent, f.entries.takeLast(maxEntries), f.label, f.parts?.takeLast(maxEntries), f.totalsOnly)
            }
        }
        return FigureBook(kept, digitNames, next, guard)
    }

    override fun toString(): String = "FigureBook(figures=${byRef.size})"

    companion object {
        const val PREFIX = "f"

        /** The book as the phone keeps it. Holds amounts and entry keys: kept in no-backup storage only. */
        fun encode(book: FigureBook): JsonValue = Json.obj(
            "names" to JsonValue.Arr(book.namesWithDigits.map { Json.str(it) }),
            "next" to Json.num(book.next.toLong()),
            "figures" to encodeFigures(book),
            "guard" to encodeGuard(book.guard),
        )

        /**
         * The guard's rows: a table of the entry keys, then each row as "index:coefficient" pairs,
         * so a key mentioned by many rows is written once.
         */
        private fun encodeGuard(g: SentGuard): JsonValue {
            val index = LinkedHashMap<TransactionKey, Int>()
            val rows = g.rows.map { r ->
                Json.str(r.entries.joinToString(" ") { (k, c) -> index.getOrPut(k) { index.size }.toString(36) + ":" + c })
            }
            return Json.obj(
                "keys" to JsonValue.Arr(index.keys.map { Json.str(it.value) }),
                "rows" to JsonValue.Arr(rows),
                "sealed" to JsonValue.Bool(g.sealed),
            )
        }

        /**
         * The guard from [encodeGuard]'s form. A guard that cannot be read in full is sealed, so the
         * conversation shares no more totals-only figures rather than shares one it cannot check.
         */
        private fun decodeGuard(v: JsonValue?): SentGuard {
            if (v == null) return SentGuard()
            val o = (v as? JsonValue.Obj)?.fields ?: return SentGuard(sealed = true)
            return try {
                val keys = (o["keys"] as JsonValue.Arr).items.map { TransactionKey.restore((it as JsonValue.Str).value) }
                val rows = (o["rows"] as JsonValue.Arr).items.map { r ->
                    (r as JsonValue.Str).value.split(' ').filter { it.isNotEmpty() }.associate { pair ->
                        val (i, c) = pair.split(':')
                        keys[i.toInt(36)] to c.toInt()
                    }
                }
                SentGuard(rows, (o["sealed"] as? JsonValue.Bool)?.value == true)
            } catch (_: RuntimeException) {
                SentGuard(sealed = true)
            }
        }

        private fun encodeFigures(book: FigureBook): JsonValue = JsonValue.Arr(
            book.all().map { f ->
                val v = f.value
                val fields = linkedMapOf<String, JsonValue>("ref" to Json.str(f.ref), "sent" to Json.str(f.sent), "label" to Json.str(f.label))
                when (v) {
                    is ChatValue.Amount -> {
                        fields["kind"] = Json.str("amount")
                        fields["minor"] = Json.str(v.money.minorUnits.toString())
                        fields["currency"] = Json.str(v.money.currency)
                        fields["unsigned"] = JsonValue.Bool(v.unsigned)
                    }
                    is ChatValue.Count -> { fields["kind"] = Json.str("count"); fields["n"] = Json.num(v.count.toLong()) }
                    is ChatValue.Share -> { fields["kind"] = Json.str("share"); fields["bp"] = Json.num(v.bp.toLong()) }
                    is ChatValue.When -> { fields["kind"] = Json.str("when"); fields["text"] = Json.str(v.text) }
                }
                fields["entries"] = JsonValue.Arr(f.entries.map { Json.str(it.value) })
                if (f.totalsOnly) fields["totals_only"] = JsonValue.Bool(true)
                f.parts?.let { p -> fields["parts"] = JsonValue.Arr(p.map { Json.str(it.minorUnits.toString() + " " + it.currency) }) }
                JsonValue.Obj(fields)
            },
        )

        /** The book from [encode]'s form. A figure that cannot be read is left out; the rest are kept. */
        fun decode(v: JsonValue?): FigureBook {
            val root = (v as? JsonValue.Obj)?.fields
            val names = (root?.get("names") as? JsonValue.Arr)?.items.orEmpty().mapNotNull { (it as? JsonValue.Str)?.value }
            val items = (root?.get("figures") as? JsonValue.Arr)?.items.orEmpty()
            val out = ArrayList<ChatFigure>()
            for (item in items) {
                val o = (item as? JsonValue.Obj)?.fields ?: continue
                fun s(k: String) = (o[k] as? JsonValue.Str)?.value
                fun n(k: String) = (o[k] as? JsonValue.Num)?.text?.toLongOrNull()
                val ref = s("ref") ?: continue
                val value: ChatValue = try {
                    when (s("kind")) {
                        "amount" -> ChatValue.Amount(Money(s("minor")!!.toLong(), s("currency")!!), (o["unsigned"] as? JsonValue.Bool)?.value == true)
                        "count" -> ChatValue.Count(n("n")!!.toInt())
                        "share" -> ChatValue.Share(n("bp")!!.toInt())
                        "when" -> ChatValue.When(s("text")!!)
                        else -> null
                    }
                } catch (_: RuntimeException) {
                    null
                } ?: continue
                val entries = (o["entries"] as? JsonValue.Arr)?.items.orEmpty().mapNotNull { e ->
                    (e as? JsonValue.Str)?.value?.let { runCatching { TransactionKey.restore(it) }.getOrNull() }
                }
                val parts = (o["parts"] as? JsonValue.Arr)?.items?.map { e ->
                    val t = ((e as? JsonValue.Str)?.value ?: "").split(' ')
                    runCatching { Money(t[0].toLong(), t[1]) }.getOrNull()
                }
                val whole = parts?.takeIf { p -> p.size == entries.size && p.all { it != null } }?.map { it!! }
                val totalsOnly = (o["totals_only"] as? JsonValue.Bool)?.value == true
                out += ChatFigure(ref, value, s("sent") ?: continue, entries, s("label").orEmpty(), whole, totalsOnly)
            }
            val next = (root?.get("next") as? JsonValue.Num)?.text?.toIntOrNull() ?: 1
            return FigureBook(out, names, next, decodeGuard(root?.get("guard")))
        }
    }
}
