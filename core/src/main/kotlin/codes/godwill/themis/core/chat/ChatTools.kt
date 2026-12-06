package codes.godwill.themis.core.chat

import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.categories.CounterpartyId
import codes.godwill.themis.core.categories.CounterpartyKind
import codes.godwill.themis.core.digest.DigestDetail
import codes.godwill.themis.core.digest.DigestPeriod
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.core.digest.DigestText
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonValue
import codes.godwill.themis.core.digest.accountName
import codes.godwill.themis.core.engine.Figure
import codes.godwill.themis.core.engine.FigureLine
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.insights.Cadence
import codes.godwill.themis.core.insights.INFLOW_KINDS
import codes.godwill.themis.core.insights.Recurring
import codes.godwill.themis.core.insights.RecurringStatus
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * What the chat's tools run on: the ledger with each entry's category, the owner's notes and
 * labels ([detail]), the moment "now" is ([asOfMs]; the core reads no clock) and the recurring
 * payments the insights found over the whole history. Held on the phone.
 */
class ChatData(
    val detail: DigestDetail,
    val asOfMs: Long,
    val recurring: Recurring? = null,
    val currency: String = "KES",
) {
    override fun toString(): String = "ChatData(hidden)"
}

/** One tool call's outcome: the JSON the model receives, and whether it is an error. */
class ToolOutcome(val content: String, val isError: Boolean) {
    override fun toString(): String = "ToolOutcome(error=$isError, hidden)"
}

/** A tool the model may call, by its API name. [fullOnly]: offered only when the owner chose full detail. */
enum class ChatTool(val id: String, val fullOnly: Boolean) {
    OVERVIEW("overview", false),
    TOTALS("totals", false),
    COMPARE("compare_periods", false),
    TRANSACTIONS("list_transactions", true),
    RECURRING("recurring_payments", true),
    BALANCES("balances", true),
    ;

    companion object {
        fun byId(id: String): ChatTool? = entries.firstOrNull { it.id == id }

        /** The tools offered in [scope]. Totals only offers no tool that lists a payment, a name or a balance. */
        fun offered(scope: DigestScope): List<ChatTool> = entries.filter { scope == DigestScope.FULL_DETAIL || !it.fullOnly }
    }
}

/**
 * The chat's tools: their definitions as the model sees them, and their execution over [ChatData].
 *
 * Every figure in a result is a reference into [book] ({"ref": "f3", "value": "KSh 1,250"}): the
 * model reasons with the value and writes the reference. Every amount is built as a [Figure], so
 * it is the sum of the entries it links to. Results never hold a phone number, an account number
 * or ending, a transaction ID, a link or a message's text: names, notes and labels are passed
 * through [DigestText.scrub], and no field that holds only those (the counterparty's number, the
 * account reference, the provider IDs, the message keys) is ever read.
 *
 * In totals only ([DigestScope.TOTALS_ONLY]) the tools are those of [ChatTool.offered] and they
 * follow the digest's totals-only rules: amounts are sent rounded to ten shillings (the app still
 * shows them exact), no business or person is named, no single payment is listed, own category
 * names are not sent, and a total made only of payments to one person is withheld. No figure
 * withheld can be worked out by adding or taking away the figures of the same result: a
 * comparison whose change is one payment or one person's is withheld whole, and a withheld group
 * is folded into "everything else" or takes the overall total with it ([groups], [compare]).
 * Across calls the conversation's [SentGuard] holds it: a figure that, with any figures this
 * conversation sent before in totals only, would tell one payment or one person's amount is
 * withheld. Figures sent in different conversations are not checked against each other.
 */
class ChatTools(private val data: ChatData, private val scope: DigestScope, private val book: FigureBook) {
    private val full = scope == DigestScope.FULL_DETAIL
    private val currency = data.currency
    private val today: LocalDate = DigestPeriod.dateOf(data.asOfMs)

    /** Entries up to now, in time order then key order. */
    private val entries: List<LedgerEntry> = data.detail.ledger.entries.filter { it.occurredAtMs <= data.asOfMs }
        .sortedWith(compareBy<LedgerEntry> { it.occurredAtMs }.thenBy { it.key.value })

    private val byKey: Map<TransactionKey, LedgerEntry> = entries.associateBy { it.key }

    /** The latest printed name of each counterparty, scrubbed of numbers and IDs. */
    private val names: Map<CounterpartyId, String> = HashMap<CounterpartyId, String>().also { out ->
        for (e in entries) {
            val name = DigestText.scrub(e.counterpartyName, DigestText.NAME_CHARS) ?: continue
            CounterpartyId.of(e)?.let { out[it] = name }
        }
    }

    /** Runs tool [name] with [input]. Never throws for anything the model sends; a bad input is an error result. */
    fun run(name: String, input: JsonValue?): ToolOutcome {
        val tool = ChatTool.byId(name)
        if (tool == null || tool !in ChatTool.offered(scope)) return error("There is no tool called that here.")
        val args = (input as? JsonValue.Obj)?.fields ?: emptyMap()
        return try {
            val result = when (tool) {
                ChatTool.OVERVIEW -> overview()
                ChatTool.TOTALS -> totals(args)
                ChatTool.COMPARE -> compare(args)
                ChatTool.TRANSACTIONS -> transactions(args)
                ChatTool.RECURRING -> recurring()
                ChatTool.BALANCES -> balances(args)
            }
            ToolOutcome(Json.render(result), false)
        } catch (bad: BadInput) {
            error(bad.reason)
        } catch (_: ArithmeticException) {
            error("That span holds more than this tool can add up. Ask for a shorter span.")
        }
    }

    private class BadInput(val reason: String) : Exception(reason)

    private fun error(reason: String) = ToolOutcome(Json.render(Json.obj("error" to Json.str(reason))), true)

    // ---- Inputs ---------------------------------------------------------------------------------

    private fun str(args: Map<String, JsonValue>, key: String): String? = when (val v = args[key]) {
        null, JsonValue.Null -> null
        is JsonValue.Str -> v.value.trim().takeIf { it.isNotEmpty() }
        else -> throw BadInput("$key must be text.")
    }

    private fun int(args: Map<String, JsonValue>, key: String, default: Int, min: Int, max: Int): Int = when (val v = args[key]) {
        null, JsonValue.Null -> default
        is JsonValue.Num -> v.text.toIntOrNull()?.coerceIn(min, max) ?: throw BadInput("$key must be a whole number.")
        else -> throw BadInput("$key must be a whole number.")
    }

    private fun date(args: Map<String, JsonValue>, key: String): LocalDate {
        val s = str(args, key) ?: throw BadInput("$key is needed, as YYYY-MM-DD.")
        if (!DATE.matches(s)) throw BadInput("$key must be a date as YYYY-MM-DD.")
        return try {
            LocalDate.parse(s)
        } catch (_: RuntimeException) {
            throw BadInput("$key is not a real date.")
        }
    }

    /** A span of whole Nairobi days, [from] to [to] included; never past today. */
    private class Span(val from: LocalDate, val to: LocalDate) {
        val fromMs = DigestPeriod.startMs(from)
        val untilMs = DigestPeriod.startMs(to.plusDays(1))
        fun has(e: LedgerEntry) = e.occurredAtMs >= fromMs && e.occurredAtMs < untilMs
    }

    private fun span(args: Map<String, JsonValue>, fromKey: String, toKey: String): Span {
        val from = date(args, fromKey)
        val to = minOf(date(args, toKey), today)
        if (from.isAfter(to)) throw BadInput("$fromKey must be on or before $toKey, and not after today.")
        if (ChronoUnit.DAYS.between(from, to) > MAX_SPAN_DAYS) throw BadInput("A span may be at most three years.")
        return Span(from, to)
    }

    private fun spanText(s: Span): String =
        if (s.from == s.to) dateText(s.from) else dateText(s.from) + " to " + dateText(s.to)

    /** Which money a total adds up. */
    private enum class Flow(val id: String, val words: String) {
        OUT("out", "money out: spending and card holds not yet settled, before refunds; transfers between your own accounts are never in it"),
        IN("in", "money in: income only; transfers from your own accounts and refunds are not in it"),
        FEES("fees", "fees and charges on every payment"),
    }

    private fun flow(args: Map<String, JsonValue>): Flow {
        val s = str(args, "flow") ?: return Flow.OUT
        return Flow.entries.firstOrNull { it.id == s.lowercase(Locale.ROOT) } ?: throw BadInput("flow must be out, in or fees.")
    }

    private fun isOut(e: LedgerEntry) = e.treatment == Treatment.SPENDING || (e.treatment == Treatment.PENDING_HOLD && e.kind !in INFLOW_KINDS)

    /** The amount [e] adds to [flow], or null when it adds nothing (another flow, another currency). */
    private fun amountIn(flow: Flow, e: LedgerEntry): Money? = when (flow) {
        Flow.OUT -> e.amount.takeIf { isOut(e) && it.currency == currency }
        Flow.IN -> e.amount.takeIf { e.treatment == Treatment.INCOME && it.currency == currency }
        Flow.FEES -> e.fee?.takeIf { e.treatment != Treatment.UNSETTLED_HOLD && it.currency == currency && it.minorUnits != 0L }
    }

    /** An entry's category and its group, as the owner sees them. Null names: uncategorised. */
    private class Cat(val leaf: String?, val group: String?, val own: Boolean, val ownGroup: Boolean)

    /**
     * An own category is told from the leaf's id, not its group's: the owner's own category under
     * a built-in group ("Food") has a built-in group but its own name, which totals only never sends.
     */
    private fun cat(e: LedgerEntry): Cat {
        val id = data.detail.categoryOf(e) ?: return Cat(null, null, false, false)
        val naming = data.detail.categoryNames.naming(id) ?: return Cat(null, null, false, false)
        val tree = codes.godwill.themis.core.categories.CategoryTree
        val builtInGroup = tree.groups.any { it.id.value == naming.groupId }
        val builtInLeaf = tree.choices.any { it.id.value == id } || tree.groups.any { it.id.value == id }
        return Cat(naming.name, naming.groupName, !builtInLeaf, !builtInGroup)
    }

    /** The category name as it may be sent: an own category's name only in full detail. */
    private fun sendable(name: String?, own: Boolean): String = when {
        name == null -> UNCATEGORISED
        own && !full -> OWN_CATEGORY
        else -> DigestText.scrub(name, DigestText.LABEL_CHARS) ?: OWN_CATEGORY
    }

    private fun accountOf(s: String): Provider =
        Provider.entries.firstOrNull { accountName(it).equals(s, ignoreCase = true) || it.name.equals(s.replace(' ', '_'), ignoreCase = true) }
            ?: throw BadInput("account must be one of: " + Provider.entries.joinToString(", ") { accountName(it) } + ".")

    /** Entries in [span] that pass the filters in [args], each with the amount it adds to [flow]. */
    private fun select(args: Map<String, JsonValue>, span: Span, flow: Flow?): List<Pair<LedgerEntry, Money?>> {
        val category = str(args, "category")?.lowercase(Locale.ROOT)
        val who = str(args, "counterparty")
        if (who != null && !full) throw BadInput("Names are not shared in totals-only mode.")
        val account = str(args, "account")?.let(::accountOf)
        if (category != null && entries.none { categoryMatches(it, category) }) {
            throw BadInput("No category called that. Ask overview for the category names.")
        }
        val whoFolded = who?.let(::fold)
        if (whoFolded != null && whoFolded.isBlank()) throw BadInput("counterparty needs at least one letter or digit.")
        return entries.filter { e ->
            span.has(e) &&
                (account == null || e.account == account) &&
                (category == null || categoryMatches(e, category)) &&
                (whoFolded == null || nameOf(e)?.let { fold(it).contains(whoFolded) } == true)
        }.map { e -> e to flow?.let { amountIn(it, e) } }
    }

    private fun categoryMatches(e: LedgerEntry, query: String): Boolean {
        val id = data.detail.categoryOf(e)?.lowercase(Locale.ROOT)
        val c = cat(e)
        if (query == "uncategorised" || query == "uncategorized") return c.leaf == null
        if (id != null && (id == query || id.startsWith("$query."))) return true
        // An own category is matched by name only in full detail, where its name was sent.
        val leafMatches = (full || !c.own) && c.leaf?.lowercase(Locale.ROOT) == query
        val groupMatches = (full || !c.ownGroup) && c.group?.lowercase(Locale.ROOT) == query
        return leafMatches || groupMatches
    }

    private fun nameOf(e: LedgerEntry): String? = CounterpartyId.of(e)?.let { names[it] } ?: DigestText.scrub(e.counterpartyName, DigestText.NAME_CHARS)

    // ---- Figures --------------------------------------------------------------------------------

    private fun figure(lines: List<Pair<LedgerEntry, Money?>>): Figure =
        Figure.of(currency, lines.mapNotNull { (e, m) -> m?.let { FigureLine(e.key, it) } })

    private fun keys(f: Figure): List<TransactionKey> = f.lines.map { it.key }.distinct()

    /** An amount's reference, or in totals only [withheld] when, with what this chat sent before, it would tell one person ([SentGuard]). */
    private fun amountRef(f: Figure, label: String): JsonValue.Obj {
        if (!guarded(f.lines.map { it.key }.associateWith { 1 })) return withheld()
        return book.json(book.add(ChatValue.Amount(f.total), f.lines.map { it.key }, label, rounded = !full, parts = f.lines.map { it.amount }, totalsOnly = !full))
    }

    private fun countRef(n: Int, keys: List<TransactionKey>, label: String): JsonValue.Obj {
        if (!guarded(keys.associateWith { 1 })) return withheld()
        return book.json(book.add(ChatValue.Count(n), keys, label, totalsOnly = !full))
    }

    /** Whether a reference is one the model was given, not [withheld]. */
    private fun sent(ref: JsonValue.Obj): Boolean = "ref" in ref.fields

    /**
     * Totals only: whether a figure made of [row] (a coefficient per entry) may go, given every
     * figure this conversation sent in totals only. Always true in full detail.
     */
    private fun guarded(row: Map<TransactionKey, Int>): Boolean = full || book.guard.admits(row, ::who)

    /** Who an entry is with, for [SentGuard]: one text for every payment with one person, a text of its own for any other entry. */
    private fun who(k: TransactionKey): String {
        val id = byKey[k]?.let(CounterpartyId::of)
        if (id == null || id.kind != CounterpartyKind.PERSON) return "entry\u0000" + k.value
        return "person\u0000" + minOf(id.value, id.unifiedWith(people - id).value)
    }

    private fun whenRef(text: String, keys: List<TransactionKey>, label: String): JsonValue.Obj =
        book.json(book.add(ChatValue.When(text), keys, label, totalsOnly = !full))

    /** Every person in the ledger, so one person printed with and without a number counts once. */
    private val people: List<CounterpartyId> by lazy {
        entries.mapNotNull(CounterpartyId::of).filter { it.kind == CounterpartyKind.PERSON }.distinct()
    }

    /**
     * Totals only: true when [figures] (at least one line in all) are a single payment, or are
     * every one a payment with the same person. Such a total would tell one payment or one
     * person's amount, which totals only never shares.
     */
    private fun onePerson(vararg figures: Figure): Boolean = onePersonKeys(figures.flatMap { f -> f.lines.map { it.key } })

    /** [onePerson] over entry keys: true when [keys] are one payment, or are all payments with one person. */
    private fun onePersonKeys(keys: Collection<TransactionKey>): Boolean {
        if (full) return false
        val distinct = keys.distinct()
        if (distinct.isEmpty()) return false
        if (distinct.size == 1) return true
        // Unified both ways round, then the smaller of the pair, so "name only" and "name and number" meet.
        val ids = distinct.map { k -> byKey[k]?.let(CounterpartyId::of)?.let { id -> minOf(id.value, id.unifiedWith(people - id).value) } }
        val first = ids.first() ?: return false
        return CounterpartyId(first).kind == CounterpartyKind.PERSON && ids.all { it == first }
    }

    /**
     * Totals only: true when the pair of totals [a] and [b] would tell one payment or one person's
     * amount: either side on its own, or their difference. The difference is made of the entries
     * in one side and not the other (the ones in both cancel), so two spans a day apart cannot
     * show the one payment between them.
     */
    private fun pairReveals(a: Figure, b: Figure): Boolean {
        if (full) return false
        if (onePerson(a) || onePerson(b)) return true
        val ka = keys(a).toSet()
        val kb = keys(b).toSet()
        return onePersonKeys((ka - kb) + (kb - ka))
    }

    private fun withheld(more: String = "") =
        Json.obj("withheld" to Json.str("a single payment, or made only of payments with one person; not shared in totals-only mode$more"))

    // ---- Grouping -------------------------------------------------------------------------------

    private enum class GroupBy(val id: String, val fullOnly: Boolean) {
        NONE("none", false), CATEGORY("category", false), SUBCATEGORY("subcategory", false), ACCOUNT("account", false),
        WEEKDAY("weekday", false), MONTH("month", false), WHO("who", true), MERCHANT("merchant", true), PERSON("person", true), DAY("day", true),
    }

    private fun groupBy(args: Map<String, JsonValue>): GroupBy {
        val s = str(args, "group_by")?.lowercase(Locale.ROOT) ?: return GroupBy.NONE
        val g = GroupBy.entries.firstOrNull { it.id == s } ?: throw BadInput("group_by is not one of the choices.")
        if (g.fullOnly && !full) throw BadInput("That grouping is not available in totals-only mode.")
        return g
    }

    /** The group [e] falls in under [by], as its sendable name, or null for an entry with no group (no name). */
    private fun groupOf(by: GroupBy, e: LedgerEntry): String = when (by) {
        GroupBy.NONE -> "all"
        GroupBy.CATEGORY -> cat(e).let { sendable(it.group, it.ownGroup) }
        GroupBy.SUBCATEGORY -> cat(e).let { sendable(it.leaf, it.own) }
        GroupBy.ACCOUNT -> accountName(e.account)
        GroupBy.WEEKDAY -> DigestPeriod.dateOf(e.occurredAtMs).dayOfWeek.getDisplayName(TextStyle.FULL, Locale.UK)
        GroupBy.MONTH -> monthText(YearMonth.from(DigestPeriod.dateOf(e.occurredAtMs)))
        GroupBy.DAY -> dateText(DigestPeriod.dateOf(e.occurredAtMs))
        GroupBy.WHO -> nameOf(e) ?: NO_NAME
        GroupBy.MERCHANT -> if (CounterpartyId.of(e)?.kind == CounterpartyKind.MERCHANT) nameOf(e) ?: NO_NAME else NOT_A_BUSINESS
        GroupBy.PERSON -> if (CounterpartyId.of(e)?.kind == CounterpartyKind.PERSON) nameOf(e) ?: NO_NAME else NOT_A_PERSON
    }

    /**
     * Groups are keyed by what identifies them, not by name, so two people printed with the same
     * name but different numbers stay apart; the name sent is the one shown. A weekday, day or
     * month group sorts in calendar order, the rest by size.
     */
    private fun groupKey(by: GroupBy, e: LedgerEntry): String = when (by) {
        GroupBy.WHO, GroupBy.MERCHANT, GroupBy.PERSON -> CounterpartyId.of(e)?.value?.let { groupOf(by, e) + "\u0000" + it } ?: groupOf(by, e)
        else -> groupOf(by, e)
    }

    private fun calendarOrder(by: GroupBy) = by == GroupBy.WEEKDAY || by == GroupBy.MONTH || by == GroupBy.DAY

    // ---- Tools ----------------------------------------------------------------------------------

    private fun overview(): JsonValue.Obj {
        val first = entries.firstOrNull()?.let { DigestPeriod.dateOf(it.occurredAtMs) }
        val out = linkedMapOf<String, JsonValue>(
            "detail" to Json.str(if (full) "full detail: names, notes and single payments may be shared" else "totals only: amounts are rounded, nobody is named"),
            "today" to whenRef(today.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.UK) + " " + dateText(today), emptyList(), "today"),
            "currency" to Json.str(currency),
        )
        if (first != null) {
            out["history"] = Json.obj(
                "from" to whenRef(dateText(first), emptyList(), "first entry"),
                "to" to whenRef(dateText(DigestPeriod.dateOf(entries.last().occurredAtMs)), emptyList(), "latest entry"),
                "entries" to countRef(entries.size, emptyList(), "entries in your history"),
            )
        } else {
            out["history"] = Json.str("no entries yet")
        }
        out["accounts"] = JsonValue.Arr(entries.map { it.account }.distinct().sorted().map { Json.str(accountName(it)) })
        val cats = entries.map { cat(it) }.distinctBy { it.group to it.leaf }
        out["categories"] = JsonValue.Arr(
            cats.groupBy { sendable(it.group, it.ownGroup) }.toSortedMap().map { (group, leaves) ->
                Json.obj(
                    "group" to Json.str(group),
                    "subcategories" to JsonValue.Arr(leaves.map { sendable(it.leaf, it.own) }.distinct().sorted().map { Json.str(it) }),
                )
            },
        )
        out["flows"] = JsonValue.Arr(Flow.entries.map { Json.str(it.id + " = " + it.words) })
        return JsonValue.Obj(out)
    }

    private fun totals(args: Map<String, JsonValue>): JsonValue.Obj {
        val span = span(args, "from", "to")
        val flow = flow(args)
        val by = groupBy(args)
        val top = int(args, "top", DEFAULT_TOP, 1, MAX_TOP)
        val lines = select(args, span, flow).filter { it.second != null }
        val period = spanText(span)
        val label = flowLabel(flow) + ", " + period
        val all = figure(lines)
        val out = linkedMapOf<String, JsonValue>(
            "period" to whenRef(period, emptyList(), "the span asked about"),
            "flow" to Json.str(flow.words),
        )
        if (!full) out["amounts"] = Json.str("rounded to the nearest ten shillings; the app shows the exact figure in place of each reference")
        // Groups first: a withheld group can mean the overall total must be withheld too.
        val grouped = if (by != GroupBy.NONE) groups(by, lines, all, top, label) else null
        if (onePerson(all) || grouped?.hidesTotal == true) {
            out["total"] = withheld()
        } else {
            out["total"] = amountRef(all, label)
            out["count"] = countRef(lines.map { it.first.key }.distinct().size, keys(all), "payments in " + label)
        }
        if (grouped != null) out["groups"] = grouped.json
        return JsonValue.Obj(out)
    }

    /** A total's groups as sent, and whether the overall total must be withheld so no withheld group can be worked out from it. */
    private class Grouped(val json: JsonValue, val hidesTotal: Boolean)

    /**
     * The groups of a total. In totals only, a group that is one payment or one person is withheld
     * and counted in "everything else" with the groups past the top, so the overall total less
     * the groups shown never isolates it. When "everything else" is itself one payment or one
     * person, it is withheld too, and so are the overall total and every share ([Grouped.hidesTotal]):
     * the groups shown then add up to nothing that tells the withheld part.
     */
    private fun groups(by: GroupBy, lines: List<Pair<LedgerEntry, Money?>>, all: Figure, top: Int, label: String): Grouped {
        val grouped = LinkedHashMap<String, MutableList<Pair<LedgerEntry, Money?>>>()
        for (l in lines) grouped.getOrPut(groupKey(by, l.first)) { ArrayList() } += l
        var ordered = grouped.entries.map { it.key to figure(it.value) }
        ordered = if (calendarOrder(by)) {
            ordered.sortedBy { (_, f) -> f.lines.minOf { byKey.getValue(it.key).occurredAtMs } }
        } else {
            ordered.sortedWith(compareByDescending<Pair<String, Figure>> { it.second.total.minorUnits }.thenBy { it.first })
        }
        val shown = ordered.take(top)
        val rest = ordered.drop(top)
        val withheldShown = shown.filter { onePerson(it.second) }
        val elseFigure = Figure.of(currency, (rest + withheldShown).flatMap { it.second.lines })
        val elseGroups = rest.size + withheldShown.size
        val hidesTotal = elseGroups > 0 && onePerson(elseFigure)
        val items = ArrayList<JsonValue>()
        for ((key, f) in shown) {
            val name = key.substringBefore('\u0000')
            book.noteName(name)
            if (onePerson(f)) {
                items += Json.obj("name" to Json.str(name), "total" to withheld(if (hidesTotal) "" else "; counted in everything else"))
                continue
            }
            val total = amountRef(f, "$name, $label")
            val fields = linkedMapOf<String, JsonValue>(
                "name" to Json.str(name),
                "total" to total,
                "count" to countRef(keys(f).size, keys(f), "payments: $name, $label"),
            )
            if (!hidesTotal && sent(total) && all.total.minorUnits > 0) {
                fields["share"] = book.json(book.add(ChatValue.Share(shareBp(f.total.minorUnits, all.total.minorUnits)), keys(f), "share: $name, $label", totalsOnly = !full))
            }
            items += JsonValue.Obj(fields)
        }
        if (elseGroups > 0) {
            val restItem = linkedMapOf<String, JsonValue>("name" to Json.str("everything else"), "groups" to countRef(elseGroups, emptyList(), "other groups, $label"))
            if (!hidesTotal) restItem["total"] = amountRef(elseFigure, "everything else, $label")
            items += JsonValue.Obj(restItem)
        }
        return Grouped(JsonValue.Arr(items), hidesTotal)
    }

    private fun compare(args: Map<String, JsonValue>): JsonValue.Obj {
        val a = span(args, "from", "to")
        val b = span(args, "vs_from", "vs_to")
        val flow = flow(args)
        val by = groupBy(args).let { if (it == GroupBy.DAY) throw BadInput("Compare by day is not offered; use totals with group_by day.") else it }
        val top = int(args, "top", DEFAULT_TOP, 1, MAX_TOP)
        val la = select(args, a, flow).filter { it.second != null }
        val lb = select(args, b, flow).filter { it.second != null }
        val pa = spanText(a)
        val pb = spanText(b)
        val out = linkedMapOf<String, JsonValue>(
            "period" to whenRef(pa, emptyList(), "the span asked about"),
            "compared_with" to whenRef(pb, emptyList(), "the span it is compared with"),
            "flow" to Json.str(flow.words),
        )
        if (!full) out["amounts"] = Json.str("rounded to the nearest ten shillings; the app shows the exact figure in place of each reference")
        val ta = figure(la)
        val tb = figure(lb)
        var groups: JsonValue? = null
        // In totals only, the overall pair less the groups sent must not tell a withheld part either.
        var hideTotal = false
        if (by != GroupBy.NONE) {
            val ga = la.groupBy { groupKey(by, it.first) }
            val gb = lb.groupBy { groupKey(by, it.first) }
            val keys = (ga.keys + gb.keys).sortedWith(
                compareByDescending<String> { k -> maxOf(figure(ga[k].orEmpty()).total.minorUnits, figure(gb[k].orEmpty()).total.minorUnits) }.thenBy { it },
            )
            val listed = keys.take(top)
            listed.forEach { book.noteName(it.substringBefore('\u0000')) }
            val sides = listed.associateWith { k -> figure(ga[k].orEmpty()) to figure(gb[k].orEmpty()) }
            val sent = listed.filter { k -> sides.getValue(k).let { (a, b) -> !pairReveals(a, b) } }.toSet()
            val unsent = keys.filter { it !in sent }
            val hiddenA = Figure.of(currency, unsent.flatMap { k -> figure(ga[k].orEmpty()).lines })
            val hiddenB = Figure.of(currency, unsent.flatMap { k -> figure(gb[k].orEmpty()).lines })
            hideTotal = pairReveals(hiddenA, hiddenB)
            groups = JsonValue.Arr(listed.map { k -> sides.getValue(k).let { (a, b) -> pair(k.substringBefore('\u0000'), a, b, flowLabel(flow), pa, pb) } })
            if (keys.size > top) out["more_groups"] = countRef(keys.size - top, emptyList(), "groups not listed")
        }
        out["total"] = if (hideTotal) Json.obj("name" to Json.str("total"), "totals" to withheld()) else pair("total", ta, tb, flowLabel(flow), pa, pb)
        if (groups != null) out["groups"] = groups
        return JsonValue.Obj(out)
    }

    /** One line of a comparison: both totals and the change, sent as a size with the direction in words. */
    private fun pair(name: String, fa: Figure, fb: Figure, flowLabel: String, pa: String, pb: String): JsonValue.Obj {
        // Each side on its own, and the entries that make the change: any of them being one payment
        // or one person's would show through (in totals only).
        if (pairReveals(fa, fb)) return Json.obj("name" to Json.str(name), "totals" to withheld())
        val change = fa.total - fb.total
        val direction = when {
            change.minorUnits > 0 -> "up"
            change.minorUnits < 0 -> "down"
            else -> "same"
        }
        val inPeriod = amountRef(fa, "$name, $flowLabel, $pa")
        val inCompared = amountRef(fb, "$name, $flowLabel, $pb")
        val fields = linkedMapOf<String, JsonValue>(
            "name" to Json.str(name),
            "in_period" to inPeriod,
            "in_compared" to inCompared,
            "direction" to Json.str(direction),
        )
        // A change goes only beside both its sides: with one withheld it would stand in for it.
        if (!sent(inPeriod) || !sent(inCompared)) {
            if (direction != "same") fields["change"] = withheld()
        } else if (direction != "same") {
            val both = (keys(fa) + keys(fb)).distinct().sortedBy { byKey[it]?.occurredAtMs ?: 0L }
            val row = HashMap<TransactionKey, Int>()
            for (k in keys(fa)) row[k] = (row[k] ?: 0) + 1
            for (k in keys(fb)) row[k] = (row[k] ?: 0) - 1
            fields["change"] = if (guarded(row)) {
                book.json(book.add(ChatValue.Amount(change, unsigned = true), both, "change: $name, $flowLabel", rounded = !full, totalsOnly = !full))
            } else {
                withheld()
            }
        }
        return JsonValue.Obj(fields)
    }

    private fun transactions(args: Map<String, JsonValue>): JsonValue.Obj {
        val span = span(args, "from", "to")
        val flowArg = str(args, "flow")?.lowercase(Locale.ROOT)
        val flow = when (flowArg) {
            null, "any" -> null
            else -> Flow.entries.firstOrNull { it.id == flowArg } ?: throw BadInput("flow must be out, in, fees or any.")
        }
        val sort = str(args, "sort")?.lowercase(Locale.ROOT) ?: "newest"
        if (sort !in setOf("newest", "oldest", "largest")) throw BadInput("sort must be newest, oldest or largest.")
        val limit = int(args, "limit", DEFAULT_LIST, 1, MAX_LIST)
        val matched = select(args, span, flow).filter { flow == null || it.second != null }
        val ordered = when (sort) {
            "oldest" -> matched
            // The ledger's own currency first: amounts in different currencies are never compared.
            "largest" -> matched.sortedWith(
                compareByDescending<Pair<LedgerEntry, Money?>> { (it.second ?: it.first.amount).currency == currency }
                    .thenByDescending { (it.second ?: it.first.amount).minorUnits }
                    .thenByDescending { it.first.occurredAtMs },
            )
            else -> matched.reversed()
        }
        val period = spanText(span)
        val out = linkedMapOf<String, JsonValue>(
            "period" to whenRef(period, emptyList(), "the span asked about"),
            "matching" to countRef(matched.size, matched.map { it.first.key }, "entries matching, $period"),
        )
        if (flow != null) {
            out["total"] = amountRef(figure(matched), flowLabel(flow) + ", " + period)
        } else {
            val outLines = matched.map { it.first to amountIn(Flow.OUT, it.first) }.filter { it.second != null }
            val inLines = matched.map { it.first to amountIn(Flow.IN, it.first) }.filter { it.second != null }
            out["total_out"] = amountRef(figure(outLines), "money out, $period")
            out["total_in"] = amountRef(figure(inLines), "money in, $period")
        }
        val rows = ordered.take(limit).map { (e, m) -> row(e, m ?: e.amount) }
        out["transactions"] = JsonValue.Arr(rows)
        if (matched.size > limit) out["not_listed"] = countRef(matched.size - limit, emptyList(), "entries not listed")
        return JsonValue.Obj(out)
    }

    private fun row(e: LedgerEntry, amount: Money): JsonValue.Obj {
        val d = DigestPeriod.dateOf(e.occurredAtMs)
        val t = java.time.Instant.ofEpochMilli(e.occurredAtMs).atZone(codes.godwill.themis.core.NAIROBI).toLocalTime()
        val time = t.hour.toString().padStart(2, '0') + ":" + t.minute.toString().padStart(2, '0')
        val name = nameOf(e)
        val c = cat(e)
        val fields = linkedMapOf<String, JsonValue>(
            "when" to whenRef(dateText(d) + ", " + time, listOf(e.key), "when"),
            "amount" to book.json(book.add(ChatValue.Amount(amount), listOf(e.key), (name ?: "payment") + ", " + dateText(d), parts = listOf(amount), totalsOnly = !full)),
            "direction" to Json.str(if (e.kind in INFLOW_KINDS) "in" else "out"),
            "counts_as" to Json.str(treatmentWords(e.treatment)),
            "with" to Json.str(name ?: NO_NAME),
            "category" to Json.str(sendable(c.leaf, c.own)),
            "account" to Json.str(accountName(e.account)),
        )
        e.fee?.takeIf { it.minorUnits > 0 && it.currency == currency }?.let {
            fields["fee"] = book.json(book.add(ChatValue.Amount(it), listOf(e.key), "fee, " + dateText(d), parts = listOf(it), totalsOnly = !full))
        }
        data.detail.notes[e.key]?.let { DigestText.scrub(it, DigestText.NOTE_CHARS) }?.let { fields["your_note"] = Json.str(it) }
        data.detail.labels[e.key]?.mapNotNull { DigestText.scrub(it, DigestText.LABEL_CHARS) }?.takeIf { it.isNotEmpty() }?.let { l ->
            fields["your_labels"] = JsonValue.Arr(l.sorted().map { Json.str(it) })
        }
        if (name != null) book.noteName(name)
        return JsonValue.Obj(fields)
    }

    private fun recurring(): JsonValue.Obj {
        val charges = data.recurring?.charges.orEmpty().filter { c -> c.typical.total.currency == currency }
        val items = charges.take(MAX_TOP).map { c ->
            val latestKey = c.latest.lines.firstOrNull()?.key
            val name = latestKey?.let { byKey[it] }?.let(::nameOf) ?: NO_NAME
            book.noteName(name)
            val occurrences = keys(c.occurrences)
            Json.obj(
                "name" to Json.str(name),
                "every" to Json.str(if (c.cadence == Cadence.WEEKLY) "week" else "month"),
                "status" to Json.str(
                    when (c.status) {
                        RecurringStatus.ACTIVE -> "still coming"
                        RecurringStatus.NEW -> "new"
                        RecurringStatus.CHANGED_PRICE -> "price changed"
                        RecurringStatus.STOPPED -> "seems to have stopped"
                    },
                ),
                "typical" to book.json(book.add(ChatValue.Amount(c.typical.total), keys(c.typical), "typical payment, $name", totalsOnly = !full)),
                "latest" to book.json(book.add(ChatValue.Amount(c.latest.total), keys(c.latest), "latest payment, $name", totalsOnly = !full)),
                "times_seen" to countRef(occurrences.size, occurrences, "payments to $name"),
                "last_paid" to whenRef(dateText(c.lastDate), keys(c.latest), "last paid"),
                "next_expected" to whenRef(dateText(c.nextExpected), emptyList(), "next expected"),
            )
        }
        return Json.obj(
            "recurring" to JsonValue.Arr(items),
            "note" to Json.str("found over your whole history: payments of about the same amount, a week or a month apart"),
        )
    }

    private fun balances(args: Map<String, JsonValue>): JsonValue.Obj {
        val only = str(args, "account")?.let(::accountOf)
        val months = int(args, "months", DEFAULT_BALANCE_MONTHS, 1, MAX_BALANCE_MONTHS)
        val withBalance = entries.filter { e -> e.balanceAfter?.currency == currency && (only == null || e.account == only) }
        val accounts = withBalance.map { it.account }.distinct().sorted()
        val items = accounts.map { acct ->
            val list = withBalance.filter { it.account == acct }
            val latest = list.last()
            val name = accountName(acct)
            val byMonth = list.groupBy { YearMonth.from(DigestPeriod.dateOf(it.occurredAtMs)) }.toSortedMap().entries.toList().takeLast(months)
            Json.obj(
                "account" to Json.str(name),
                "latest" to book.json(book.add(ChatValue.Amount(latest.balanceAfter!!), listOf(latest.key), "$name balance", totalsOnly = !full)),
                "as_of" to whenRef(dateText(DigestPeriod.dateOf(latest.occurredAtMs)), listOf(latest.key), "$name balance date"),
                "month_ends" to JsonValue.Arr(
                    byMonth.map { (m, l) ->
                        val last = l.last()
                        Json.obj(
                            "month" to Json.str(monthText(m)),
                            "last_balance" to book.json(book.add(ChatValue.Amount(last.balanceAfter!!), listOf(last.key), "$name balance, ${monthText(m)}", totalsOnly = !full)),
                        )
                    },
                ),
            )
        }
        return Json.obj(
            "balances" to JsonValue.Arr(items),
            "note" to Json.str("each is the balance the provider printed on its latest message of that month; accounts that print no balance are not listed"),
        )
    }

    private fun flowLabel(flow: Flow) = when (flow) {
        Flow.OUT -> "money out"
        Flow.IN -> "money in"
        Flow.FEES -> "fees"
    }

    companion object {
        const val DEFAULT_TOP = 8
        const val MAX_TOP = 20
        const val DEFAULT_LIST = 10
        const val MAX_LIST = 25
        const val DEFAULT_BALANCE_MONTHS = 6
        const val MAX_BALANCE_MONTHS = 12
        const val MAX_SPAN_DAYS = 366L * 3
        const val UNCATEGORISED = "Uncategorised"
        const val OWN_CATEGORY = "one of your own categories"
        const val NO_NAME = "no name on the message"
        const val NOT_A_BUSINESS = "not a business"
        const val NOT_A_PERSON = "not a person"

        private val DATE = Regex("""\d{4}-\d{2}-\d{2}""")
        private val FOLD = Regex("[^\\p{L}\\p{N}]+")

        internal fun fold(s: String): String = FOLD.replace(s.lowercase(Locale.ROOT), " ").trim()

        /** "Tue 3 Nov 2026". English, whatever the phone's locale, like the digest. */
        fun dateText(d: LocalDate): String =
            d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.UK) + " " + d.dayOfMonth + " " + d.month.getDisplayName(TextStyle.SHORT, Locale.UK) + " " + d.year

        fun monthText(m: YearMonth): String = m.month.getDisplayName(TextStyle.FULL, Locale.UK) + " " + m.year

        /** [part] of [whole] in parts per ten thousand, rounded half up. */
        internal fun shareBp(part: Long, whole: Long): Int = ((Math.multiplyExact(part, 10_000L) + whole / 2) / whole).toInt()

        internal fun treatmentWords(t: Treatment): String = when (t) {
            Treatment.SPENDING -> "spending"
            Treatment.INCOME -> "income"
            Treatment.TRANSFER -> "a transfer between your own accounts, not spending or income"
            Treatment.PROBABLE_TRANSFER -> "probably a transfer between your own accounts, not yet confirmed; not counted"
            Treatment.REFUND -> "a refund"
            Treatment.UNCATEGORISED_REFUND -> "a refund with no matching payment; not income"
            Treatment.PENDING_HOLD -> "a card hold not yet settled, counted for now"
            Treatment.UNSETTLED_HOLD -> "a card hold that never settled; not counted"
            Treatment.DEBT_REPAYMENT -> "a loan repayment, not spending"
            Treatment.DEBT_DISBURSEMENT -> "a loan received, not income"
        }
    }
}
