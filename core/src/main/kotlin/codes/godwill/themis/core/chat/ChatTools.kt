package codes.godwill.themis.core.chat

import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.categories.CounterpartyId
import codes.godwill.themis.core.categories.CounterpartyKind
import codes.godwill.themis.core.categories.MoneyDirection
import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.core.balances.BALANCE_ACCOUNTS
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
    /** Categories, rules, review items, display names and payers: what full detail adds ([ChatPowers]). */
    val extras: ChatExtras = ChatExtras(),
) {
    override fun toString(): String = "ChatData(hidden)"
}

/** One tool call's outcome: the JSON the model receives, and whether it is an error. */
class ToolOutcome(val content: String, val isError: Boolean) {
    override fun toString(): String = "ToolOutcome(error=$isError, hidden)"
}

/**
 * A tool the model may call, by its API name. [fullOnly]: offered only when the owner chose full
 * detail. [write]: it changes something in the app (applied by a [ChatWriter], recorded, undoable);
 * every write tool is full detail only.
 */
enum class ChatTool(val id: String, val fullOnly: Boolean, val write: Boolean = false) {
    OVERVIEW("overview", false),
    TOTALS("totals", false),
    COMPARE("compare_periods", false),
    TRANSACTIONS("list_transactions", true),
    RECURRING("recurring_payments", true),
    BALANCES("balances", true),
    SEARCH("search_entries", true),
    GET_ENTRY("get_entry", true),
    INCOME_BY_PAYER("income_by_payer", true),
    SPENDING_BY("spending_by", true),
    SET_CATEGORY("set_category", true, write = true),
    SET_CATEGORY_FOR_ALL("set_category_for_all", true, write = true),
    CREATE_CATEGORY("create_category", true, write = true),
    ADD_NOTE("add_note", true, write = true),
    MARK_TRANSFER("mark_transfer", true, write = true),
    MARK_NOT_TRANSFER("mark_not_transfer", true, write = true),
    MARK_RIDE("mark_ride", true, write = true),
    SET_BALANCE("set_balance", true, write = true),
    RENAME_COUNTERPARTY("rename_counterparty_display", true, write = true),
    DISMISS_REVIEW("dismiss_review_item", true, write = true),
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

    /** Short ids for the entries, as the ledger block and every result name them. */
    val ids: EntryIds = EntryIds(entries)

    /**
     * What this question has changed so far, so its later calls see it: categories the chat made
     * (usable at once) and review items it dismissed (not dismissed twice). The ledger block stays
     * as it was sent; this only steers the checks in [plan].
     */
    private val madeCategories = ArrayList<CategoryChoice>()
    private val dismissedNow = HashSet<String>()
    private val noTransfer = HashSet<TransactionKey>()

    /** Entries refused as one move in this question: no later call in it marks them as transfers. */
    fun refusedTransfers(keys: Collection<TransactionKey>) {
        noTransfer += keys
    }

    /** The categories the model may choose now: the owner's, and any this question made. */
    private val choices: List<CategoryChoice> get() = data.extras.categories + madeCategories

    /** Records a change the app applied, for the question's later checks. */
    fun record(request: WriteRequest, action: ChatAction) {
        when (request) {
            is WriteRequest.CreateCategory -> action.undo.filterIsInstance<UndoStep.OwnCategory>().firstOrNull()?.let { made ->
                val name = action.subject?.takeIf { it.isNotBlank() } ?: request.name.trim()
                val group = request.parent?.let { p -> CategoryTree.groups.firstOrNull { it.id.value == p }?.name } ?: name
                madeCategories += CategoryChoice(made.id, name, group, own = true)
            }
            is WriteRequest.DismissReview -> dismissedNow += request.reviewId
            else -> Unit
        }
    }

    /** Runs tool [name] with [input]. Never throws for anything the model sends; a bad input is an error result. */
    fun run(name: String, input: JsonValue?): ToolOutcome {
        val tool = ChatTool.byId(name)
        if (tool == null || tool !in ChatTool.offered(scope)) return error("There is no tool called that here.")
        if (tool.write) return error("That tool changes the app; it runs through the app's writer.")
        val args = (input as? JsonValue.Obj)?.fields ?: emptyMap()
        return try {
            val result = when (tool) {
                ChatTool.OVERVIEW -> overview()
                ChatTool.TOTALS -> totals(args)
                ChatTool.COMPARE -> compare(args)
                ChatTool.TRANSACTIONS -> transactions(args)
                ChatTool.RECURRING -> recurring()
                ChatTool.BALANCES -> balances(args)
                ChatTool.SEARCH -> search(args)
                ChatTool.GET_ENTRY -> getEntry(args)
                ChatTool.INCOME_BY_PAYER -> totals(args + mapOf("flow" to Json.str("in"), "group_by" to Json.str("payer")))
                ChatTool.SPENDING_BY -> spendingBy(args)
                else -> throw BadInput("That tool changes the app; it runs through the app's writer.")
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

    private fun nameOf(e: LedgerEntry): String? =
        if (full) displayName(e) else CounterpartyId.of(e)?.let { names[it] } ?: DigestText.scrub(e.counterpartyName, DigestText.NAME_CHARS)

    /** Full detail: the owner's display name for the counterparty if one was given, else the name as stored, on one line. */
    private fun displayName(e: LedgerEntry): String? =
        CounterpartyId.of(e)?.let { data.extras.aliases[it.value] } ?: e.counterpartyName?.let { plain(it, MAX_RAW_NAME) }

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
        WEEK("week", true), PAYER("payer", true),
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
        GroupBy.WEEK -> DigestPeriod.dateOf(e.occurredAtMs).let { d -> "week of " + dateText(d.minusDays((d.dayOfWeek.value - 1).toLong())) }
        GroupBy.PAYER -> data.extras.payers.payerOf(e)?.let { plain(it, MAX_RAW_NAME) } ?: NO_NAME
    }

    /**
     * Groups are keyed by what identifies them, not by name, so two people printed with the same
     * name but different numbers stay apart; the name sent is the one shown. A weekday, day or
     * month group sorts in calendar order, the rest by size.
     */
    private fun groupKey(by: GroupBy, e: LedgerEntry): String = when (by) {
        GroupBy.WHO, GroupBy.MERCHANT, GroupBy.PERSON -> CounterpartyId.of(e)?.value?.let { groupOf(by, e) + "\u0000" + it } ?: groupOf(by, e)
        // One payer however the messages spell it ("Acme Limited", "ACME LIMITED."), as IncomeSources groups them.
        // The name sent is the grouping key itself: capitals, letters and digits only, any title dropped.
        GroupBy.PAYER -> data.extras.payers.payerOf(e)?.let(codes.godwill.themis.core.income.IncomeSources::payerKey)?.takeIf { it.isNotEmpty() }
            ?.let { plain(it, MAX_RAW_NAME) + "\u0000payer" } ?: groupOf(by, e)
        else -> groupOf(by, e)
    }

    private fun calendarOrder(by: GroupBy) = by == GroupBy.WEEKDAY || by == GroupBy.MONTH || by == GroupBy.DAY || by == GroupBy.WEEK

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
        val flow = listFlow(args)
        val matched = select(args, span, flow).filter { flow == null || it.second != null }
        return listing(args, matched, spanText(span), flow, DEFAULT_LIST, MAX_LIST)
    }

    private fun listFlow(args: Map<String, JsonValue>): Flow? = when (val f = str(args, "flow")?.lowercase(Locale.ROOT)) {
        null, "any" -> null
        else -> Flow.entries.firstOrNull { it.id == f } ?: throw BadInput("flow must be out, in, fees or any.")
    }

    /** A list of entries as the tools send it: the matching count and total, then the rows, sorted and cut to the limit. */
    private fun listing(args: Map<String, JsonValue>, matched: List<Pair<LedgerEntry, Money?>>, period: String, flow: Flow?, default: Int, max: Int): JsonValue.Obj {
        val sort = str(args, "sort")?.lowercase(Locale.ROOT) ?: "newest"
        if (sort !in setOf("newest", "oldest", "largest")) throw BadInput("sort must be newest, oldest or largest.")
        val limit = int(args, "limit", default, 1, max)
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
        out["transactions"] = JsonValue.Arr(ordered.take(limit).map { (e, m) -> row(e, m ?: e.amount) })
        if (matched.size > limit) out["not_listed"] = countRef(matched.size - limit, emptyList(), "entries not listed")
        return JsonValue.Obj(out)
    }

    private fun row(e: LedgerEntry, amount: Money): JsonValue.Obj {
        val d = DigestPeriod.dateOf(e.occurredAtMs)
        val time = timeText(e)
        val name = nameOf(e)
        val c = cat(e)
        val fields = linkedMapOf<String, JsonValue>()
        if (full) ids.idOf(e.key)?.let { fields["id"] = Json.str(it) }
        fields["when"] = whenRef(dateText(d) + ", " + time, listOf(e.key), "when")
        fields["amount"] = book.json(book.add(ChatValue.Amount(amount), listOf(e.key), (name ?: "payment") + ", " + dateText(d), parts = listOf(amount), totalsOnly = !full))
        fields["direction"] = Json.str(if (e.kind in INFLOW_KINDS) "in" else "out")
        fields["counts_as"] = Json.str(treatmentWords(e.treatment))
        fields["with"] = Json.str(name ?: NO_NAME)
        if (full) {
            e.counterpartyNumber?.let { fields["number"] = Json.str(plain(it, MAX_RAW_NAME)) }
            if (e.treatment == Treatment.INCOME) data.extras.payers.payerOf(e)?.let { fields["payer"] = Json.str(plain(it, MAX_RAW_NAME)) }
        }
        fields["category"] = Json.str(sendable(c.leaf, c.own))
        fields["account"] = Json.str(accountName(e.account))
        e.fee?.takeIf { it.minorUnits > 0 && it.currency == currency }?.let {
            fields["fee"] = book.json(book.add(ChatValue.Amount(it), listOf(e.key), "fee, " + dateText(d), parts = listOf(it), totalsOnly = !full))
        }
        noteOf(e)?.let { fields["your_note"] = Json.str(it) }
        labelsOf(e).takeIf { it.isNotEmpty() }?.let { l -> fields["your_labels"] = JsonValue.Arr(l.map { Json.str(it) }) }
        return JsonValue.Obj(fields)
    }

    private fun timeText(e: LedgerEntry): String {
        val t = java.time.Instant.ofEpochMilli(e.occurredAtMs).atZone(codes.godwill.themis.core.NAIROBI).toLocalTime()
        return t.hour.toString().padStart(2, '0') + ":" + t.minute.toString().padStart(2, '0')
    }

    private fun noteOf(e: LedgerEntry): String? = data.detail.notes[e.key]?.let { if (full) plain(it, DigestText.NOTE_CHARS) else DigestText.scrub(it, DigestText.NOTE_CHARS) }

    private fun labelsOf(e: LedgerEntry): List<String> =
        data.detail.labels[e.key].orEmpty().mapNotNull { if (full) plain(it, DigestText.LABEL_CHARS) else DigestText.scrub(it, DigestText.LABEL_CHARS) }.sorted()

    private fun recurring(): JsonValue.Obj {
        val charges = data.recurring?.charges.orEmpty().filter { c -> c.typical.total.currency == currency }
        val items = charges.take(MAX_TOP).map { c ->
            val latestKey = c.latest.lines.firstOrNull()?.key
            val name = latestKey?.let { byKey[it] }?.let(::nameOf) ?: NO_NAME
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

    // ---- Full detail: search, one entry, spending by --------------------------------------------

    private fun search(args: Map<String, JsonValue>): JsonValue.Obj {
        val first = entries.firstOrNull()?.let { DigestPeriod.dateOf(it.occurredAtMs) } ?: today
        val span = if (args["from"] == null && args["to"] == null) Span(first, today) else span(
            args + mapOf("from" to (args["from"] ?: Json.str(first.toString())), "to" to (args["to"] ?: Json.str(today.toString()))).filterValues { it != JsonValue.Null },
            "from", "to",
        )
        val flow = listFlow(args)
        val text = str(args, "text")?.let(::fold)?.takeIf { it.isNotBlank() }
        val digits = str(args, "text")?.filter { it.isDigit() }?.takeIf { it.length >= 3 }
        val min = moneyArg(args, "min_amount")
        val max = moneyArg(args, "max_amount")
        val matched = select(args, span, flow).filter { (e, m) ->
            val amount = (m ?: e.amount).minorUnits
            (flow == null || m != null) &&
                (min == null || amount >= min) && (max == null || amount <= max) &&
                (text == null || haystack(e).contains(text) || (digits != null && e.counterpartyNumber.orEmpty().filter { it.isDigit() }.contains(digits)))
        }
        return listing(args, matched, spanText(span), flow, DEFAULT_SEARCH, MAX_SEARCH)
    }

    /** Everything search_entries matches its text against, folded: name, display name, number, note, labels, category. */
    private fun haystack(e: LedgerEntry): String {
        val c = cat(e)
        return fold(listOfNotNull(e.counterpartyName, nameOf(e), e.counterpartyNumber, data.detail.notes[e.key], c.leaf, c.group, data.extras.payers.payerOf(e)).joinToString(" ") + " " + data.detail.labels[e.key].orEmpty().joinToString(" "))
    }

    /** An amount the model gave, in shillings ("1250", "1,250.50"), as minor units; null when absent. */
    private fun moneyArg(args: Map<String, JsonValue>, key: String): Long? {
        val raw = when (val v = args[key]) {
            null, JsonValue.Null -> return null
            is JsonValue.Num -> v.text
            is JsonValue.Str -> v.value
            else -> throw BadInput("$key must be an amount in shillings.")
        }.replace(",", "").trim()
        if (!AMOUNT.matches(raw)) throw BadInput("$key must be an amount in shillings, like 1250 or 1250.50.")
        val parts = raw.split('.')
        val minor = parts[0].toLong() * 100 + (parts.getOrNull(1)?.padEnd(2, '0')?.toLong() ?: 0L)
        if (minor > MAX_AMOUNT_MINOR) throw BadInput("$key is larger than any amount this app holds.")
        return minor
    }

    private fun entryArg(args: Map<String, JsonValue>, key: String): LedgerEntry {
        val id = str(args, key) ?: throw BadInput("$key is needed: an entry id from the ledger, like t3k9x2a.")
        return ids.keyOf(id)?.let { byKey[it] } ?: throw BadInput("No entry has the id $id. Use the ids in the ledger or from search_entries.")
    }

    private fun entriesArg(args: Map<String, JsonValue>, key: String): List<LedgerEntry> {
        val list = when (val v = args[key]) {
            is JsonValue.Arr -> v.items.map { (it as? JsonValue.Str)?.value ?: throw BadInput("$key must be a list of entry ids.") }
            is JsonValue.Str -> listOf(v.value)
            else -> throw BadInput("$key is needed: a list of entry ids from the ledger.")
        }
        if (list.isEmpty()) throw BadInput("$key is empty.")
        if (list.size > MAX_WRITES_PER_CALL) throw BadInput("At most $MAX_WRITES_PER_CALL entries in one call.")
        val unknown = list.filter { ids.keyOf(it)?.let { k -> byKey[k] } == null }
        if (unknown.isNotEmpty()) throw BadInput("No entry has the id " + unknown.take(5).joinToString(", ") + ". Use the ids in the ledger or from search_entries.")
        return list.map { byKey.getValue(ids.keyOf(it)!!) }.distinctBy { it.key }
    }

    private fun getEntry(args: Map<String, JsonValue>): JsonValue.Obj {
        val e = entryArg(args, "id")
        val fields = LinkedHashMap(row(e, e.amount).fields)
        fields["kind"] = Json.str(e.kind.name.lowercase(Locale.ROOT))
        fields["status"] = Json.str(e.status.name.lowercase(Locale.ROOT))
        if (e.timeIsApproximate) fields["time_note"] = Json.str("the message printed no time; this is when the phone received it")
        data.detail.categoryOf(e)?.let { fields["category_id"] = Json.str(it) }
        e.counterpartyInstitution?.let { fields["institution"] = Json.str(plain(it, MAX_RAW_NAME)) }
        e.accountReference?.let { fields["account_reference"] = Json.str(plain(it, MAX_RAW_NAME)) }
        e.location?.let { fields["location"] = Json.str(plain(it, MAX_RAW_NAME)) }
        e.balanceAfter?.takeIf { it.currency == currency }?.let {
            fields["balance_after"] = book.json(book.add(ChatValue.Amount(it), listOf(e.key), accountName(e.account) + " balance after"))
        }
        data.detail.ledger.transfers.firstOrNull { it.out == e.key || it.into == e.key }?.let { t ->
            val other = if (t.out == e.key) t.into else t.out
            fields["transfer_other_side"] = Json.str(other?.let { ids.idOf(it) } ?: "not in the ledger")
        }
        val review = data.extras.review.filter { e.key in it.entries && !it.dismissed }
        if (review.isNotEmpty()) fields["review"] = JsonValue.Arr(review.map { Json.str(it.id + ": " + it.reason) })
        return JsonValue.Obj(fields)
    }

    private fun spendingBy(args: Map<String, JsonValue>): JsonValue.Obj {
        val by = when (str(args, "by")?.lowercase(Locale.ROOT)) {
            "category" -> "category"
            "subcategory" -> "subcategory"
            "counterparty" -> "who"
            "day" -> "day"
            "week" -> "week"
            "month" -> "month"
            else -> throw BadInput("by must be category, subcategory, counterparty, day, week or month.")
        }
        return totals(args.filterKeys { it != "by" } + mapOf("flow" to Json.str("out"), "group_by" to Json.str(by)))
    }

    // ---- Full detail: changes -------------------------------------------------------------------

    /** A write tool's input, checked: the change to apply, or the error the model sees. Nothing is changed here. */
    class Planned private constructor(val request: WriteRequest?, val error: ToolOutcome?) {
        override fun toString(): String = "Planned(${request?.javaClass?.simpleName ?: "error"})"

        companion object {
            fun of(r: WriteRequest) = Planned(r, null)
            fun refused(e: ToolOutcome) = Planned(null, e)
        }
    }

    /** Checks write tool [name]'s [input] against the ledger and the owner's categories. Never throws. */
    fun plan(name: String, input: JsonValue?): Planned {
        val tool = ChatTool.byId(name)
        if (tool == null || !tool.write || tool !in ChatTool.offered(scope)) return Planned.refused(error("There is no tool called that here."))
        val args = (input as? JsonValue.Obj)?.fields ?: emptyMap()
        return try {
            Planned.of(
                when (tool) {
                    ChatTool.SET_CATEGORY -> WriteRequest.SetCategory(entriesArg(args, "entries").map { it.key }, categoryArg(args))
                    ChatTool.MARK_RIDE -> WriteRequest.SetCategory(entriesArg(args, "entries").map { it.key }, RIDE_HAILING, ride = true)
                    ChatTool.SET_CATEGORY_FOR_ALL -> forAll(args)
                    ChatTool.CREATE_CATEGORY -> {
                        val n = str(args, "name") ?: throw BadInput("name is needed.")
                        val parent = str(args, "parent")?.let { p ->
                            CategoryTree.groups.firstOrNull { it.id.value.equals(p, true) || it.name.equals(p, true) }?.id?.value
                                ?: throw BadInput("parent must be one of the built-in groups: " + CategoryTree.groups.joinToString(", ") { it.name } + ".")
                        }
                        if (choices.any { it.name.equals(n.trim(), true) }) throw BadInput("A category called that already exists; use it.")
                        WriteRequest.CreateCategory(n, parent)
                    }
                    ChatTool.ADD_NOTE -> {
                        val e = entryArg(args, "entry")
                        val note = str(args, "note") ?: throw BadInput("note is needed.")
                        if (note.length > DigestText.NOTE_CHARS) throw BadInput("A note may be at most ${DigestText.NOTE_CHARS} characters.")
                        WriteRequest.AddNote(e.key, note)
                    }
                    ChatTool.MARK_TRANSFER -> {
                        val keys = entriesArg(args, "entries").map { it.key }
                        if (keys.any { it in noTransfer }) {
                            throw BadInput("Those entries were refused as one move earlier in this question; they cannot be marked as transfers now. Tell the owner why.")
                        }
                        WriteRequest.MarkTransfer(keys, true)
                    }
                    ChatTool.MARK_NOT_TRANSFER -> WriteRequest.MarkTransfer(entriesArg(args, "entries").map { it.key }, false)
                    ChatTool.SET_BALANCE -> {
                        val account = str(args, "account")?.let(::accountOf) ?: throw BadInput("account is needed.")
                        if (account !in BALANCE_ACCOUNTS) throw BadInput("Only Absa and Airtel Money hold a balance.")
                        val minor = moneyArg(args, "amount") ?: throw BadInput("amount is needed, in shillings.")
                        val at = str(args, "at")?.let { a ->
                            val dateOnly = a.length == 10
                            val d = try {
                                if (dateOnly) LocalDate.parse(a).atTime(23, 59) else java.time.LocalDateTime.parse(a)
                            } catch (_: RuntimeException) {
                                throw BadInput("at must be YYYY-MM-DD or YYYY-MM-DDTHH:MM.")
                            }
                            val ms = d.atZone(codes.godwill.themis.core.NAIROBI).toInstant().toEpochMilli()
                            // A date alone means the end of that day; for today, that is now. A later day stays in the future.
                            val today = java.time.Instant.ofEpochMilli(data.asOfMs).atZone(codes.godwill.themis.core.NAIROBI).toLocalDate()
                            if (dateOnly && d.toLocalDate() == today) minOf(ms, data.asOfMs) else ms
                        } ?: data.asOfMs
                        if (at > data.asOfMs) throw BadInput("at cannot be in the future.")
                        WriteRequest.SetBalance(account, Money(minor, currency), at)
                    }
                    ChatTool.RENAME_COUNTERPARTY -> {
                        val e = entryArg(args, "entry")
                        val id = CounterpartyId.of(e) ?: throw BadInput("That entry names nobody to rename.")
                        val alias = str(args, "display_name")?.let { plain(it, MAX_ALIAS) }
                        WriteRequest.RenameCounterparty(id.value, alias)
                    }
                    ChatTool.DISMISS_REVIEW -> {
                        val id = str(args, "id") ?: throw BadInput("id is needed: a review item id from the ledger.")
                        val item = data.extras.review.firstOrNull { it.id == id } ?: throw BadInput("No review item has that id.")
                        if (item.dismissed || item.id in dismissedNow) throw BadInput("That review item is already dismissed.")
                        WriteRequest.DismissReview(item.id)
                    }
                    else -> throw BadInput("There is no tool called that here.")
                },
            )
        } catch (bad: BadInput) {
            Planned.refused(error(bad.reason))
        }
    }

    private fun categoryArg(args: Map<String, JsonValue>): String {
        val c = str(args, "category") ?: throw BadInput("category is needed: an id or a name from the categories list.")
        return choices.firstOrNull { it.id.equals(c, true) }?.id
            ?: choices.filter { it.name.equals(c, true) }.let { m ->
                when (m.size) {
                    1 -> m.first().id
                    0 -> throw BadInput("No category called $c. Use an id from the categories list, or create_category first.")
                    else -> throw BadInput("More than one category is called $c; use its id: " + m.joinToString(", ") { it.id } + ".")
                }
            }
    }

    private fun forAll(args: Map<String, JsonValue>): WriteRequest {
        val example = entryArg(args, "entry")
        val id = CounterpartyId.of(example) ?: throw BadInput("That entry names nobody, so there is no one to make a rule for. Use set_category.")
        val person = id.kind == CounterpartyKind.PERSON
        // The direction as the categoriser reads it, so the rule covers exactly these entries.
        val direction = MoneyDirection.of(example)
        val all = entries.filter { CounterpartyId.of(it) == id && (!person || MoneyDirection.of(it) == direction) }
        if (all.size > MAX_WRITES_PER_CALL) throw BadInput("That is more than $MAX_WRITES_PER_CALL entries in one change.")
        val future = when (val v = args["include_future"]) {
            null, JsonValue.Null -> true
            is JsonValue.Bool -> v.value
            else -> throw BadInput("include_future must be true or false.")
        }
        return WriteRequest.SetCategoryForAll(id.value, if (person) direction.name else null, all.map { it.key }, categoryArg(args), future)
    }

    /** What a write tool's result says to the model once the app applied it. */
    fun applied(action: ChatAction): ToolOutcome = ToolOutcome(
        Json.render(
            Json.obj(
                "done" to Json.str(action.kind.name.lowercase(Locale.ROOT)),
                "changed" to Json.str(action.count.toString() + " entr" + (if (action.count == 1) "y" else "ies")),
                "note" to Json.str("applied in the app now; the owner sees it in the chat with an Undo button"),
            ),
        ),
        false,
    )

    /** What a write tool's result says when the app refused it. */
    fun refused(reason: String): ToolOutcome = error(reason)

    // ---- Full detail: the whole ledger, sent once and cached -------------------------------------

    /**
     * Everything the app holds, as one compact text block: the accounts, the categories, the
     * owner's rules, every entry (newest first while they fit in [maxChars]; the rest are named
     * and searchable), each account's balance at each month end, recurring payments and review
     * items. Amounts are in shillings with two decimals, as the provider printed them. Depends
     * only on the data, never on the question or the clock, so it is a stable prefix to cache.
     */
    fun ledgerBlock(maxChars: Int = MAX_BLOCK_CHARS): String {
        check(full) { "The ledger block is full detail only." }
        val sb = StringBuilder()
        sb.append("THE OWNER'S LEDGER (everything the app holds, on their phone)\n")
        sb.append("Currency ").append(currency).append(". Amounts are exact, in shillings. Times are Nairobi time. ")
        sb.append("Entry ids (t...) are what the tools take. Cite one entry's amount as {id} and its date and time as {id.when}.\n\n")
        sb.append("## Accounts\n").append(entries.map { accountName(it.account) }.distinct().sorted().joinToString(", ")).append("\n\n")
        sb.append("## Categories (id | name | group)\n")
        for (c in data.extras.categories) sb.append(cell(c.id)).append(" | ").append(cell(c.name)).append(" | ").append(cell(c.group)).append(if (c.own) " | own\n" else "\n")
        if (data.extras.rules.isNotEmpty()) {
            sb.append("\n## The owner's rules (who | direction | category)\n")
            for (r in data.extras.rules) sb.append(r.name?.let { cell(it) } ?: "?").append(" | ").append(r.direction?.lowercase(Locale.ROOT) ?: "any").append(" | ").append(cell(r.category)).append('\n')
        }
        if (data.extras.aliases.isNotEmpty()) {
            sb.append("\n## Display names the owner gave\n")
            val printed = entries.mapNotNull { e -> CounterpartyId.of(e)?.let { it.value to e.counterpartyName } }.toMap()
            for ((cp, alias) in data.extras.aliases.entries.sortedBy { it.value }) {
                sb.append(printed[cp]?.let { cell(it) } ?: "?").append(" -> ").append(cell(alias)).append('\n')
            }
        }
        val tail = StringBuilder()
        balanceTable(tail)
        recurringTable(tail)
        reviewTable(tail)
        sb.append("\n## Entries, newest first\n")
        // The place column is there only when the owner keeps places, so a ledger without them sends the same bytes as before.
        sb.append("id|date time|account|in/out|kind|counts as|amount|fee|name|number|category|note|labels|balance after")
            .append(if (data.extras.places.isEmpty()) "\n" else "|place (latitude,longitude, within metres; and how the spot was taken)\n")
        val budget = maxChars - sb.length - tail.length - 200
        var used = 0
        var listed = 0
        val newest = entries.asReversed()
        for (e in newest) {
            val line = entryLine(e)
            if (used + line.length > budget) break
            sb.append(line)
            used += line.length
            listed++
        }
        if (listed < newest.size) {
            val oldestListed = newest.getOrNull(listed - 1)?.let { dateText(DigestPeriod.dateOf(it.occurredAtMs)) } ?: "today"
            sb.append("(").append(newest.size - listed).append(" older entries, before ").append(oldestListed)
                .append(", are not listed here: use search_entries or list_transactions to read them.)\n")
        }
        sb.append(tail)
        return sb.toString()
    }

    private fun entryLine(e: LedgerEntry): String {
        val d = DigestPeriod.dateOf(e.occurredAtMs)
        val c = cat(e)
        fun cell(s: String?) = s?.replace('|', '/')?.replace('\n', ' ').orEmpty()
        return listOf(
            ids.idOf(e.key).orEmpty(),
            d.toString() + " " + timeText(e),
            accountName(e.account),
            if (e.kind in INFLOW_KINDS) "in" else "out",
            e.kind.name.lowercase(Locale.ROOT),
            treatmentShort(e.treatment),
            plainAmount(e.amount),
            e.fee?.takeIf { it.minorUnits != 0L }?.let(::plainAmount),
            // Every income says who paid it, or plainly that its messages name nobody (never a guess).
            cell(nameOf(e)) + (if (e.treatment == Treatment.INCOME) data.extras.payers.payerOf(e)?.let { " (payer " + cell(it) + ")" } ?: " (no payer named)" else ""),
            cell(e.counterpartyNumber),
            data.detail.categoryOf(e) ?: "",
            cell(noteOf(e)),
            labelsOf(e).joinToString(",") { cell(it) },
            e.balanceAfter?.let(::plainAmount),
        ).let { cells -> if (data.extras.places.isEmpty()) cells else cells + placeText(e) }.joinToString("|") { it ?: "" } + "\n"
    }

    /**
     * A payment's place as stored on the phone: coordinates to 5 places (about a metre), the fix's
     * accuracy, and how it was taken: when the text arrived, the phone's last fix from just before,
     * or when Themis was opened after the text (minutes worked out here, from the stored times).
     */
    private fun placeText(e: LedgerEntry): String? = (data.extras.places[e.key] ?: e.aliases.firstNotNullOfOrNull { data.extras.places[it] })?.let { p ->
        val minutes = Math.abs(p.offsetMs) / 60_000
        val span = if (minutes == 0L) "under a minute" else "$minutes min"
        val how = when (p.source) {
            codes.godwill.themis.core.places.PlaceSource.FRESH -> "when the text arrived"
            codes.godwill.themis.core.places.PlaceSource.RECENT -> "the phone's last fix, $span before the text arrived"
            codes.godwill.themis.core.places.PlaceSource.APP_OPEN -> "taken when Themis was opened, $span after the text arrived"
        }
        String.format(Locale.ROOT, "%.5f,%.5f", p.latitude, p.longitude) + (p.accuracyM?.let { " within " + kotlin.math.ceil(it.toDouble()).toLong() + " m" } ?: "") + "; " + how
    }

    /** Text the owner (or the chat) set, as one cell of the ledger block: one line, no column marks, at most [MAX_RAW_NAME] characters. */
    private fun cell(s: String): String = plain(s, MAX_RAW_NAME).replace('|', '/')

    private fun balanceTable(sb: StringBuilder) {
        val withBalance = entries.filter { it.balanceAfter?.currency == currency }
        if (withBalance.isEmpty() && data.detail.anchors.isEmpty() && data.extras.balanceChecks.isEmpty()) return
        sb.append("\n## Balances: the last one each account printed in each month\n")
        for ((acct, list) in withBalance.groupBy { it.account }.toSortedMap()) {
            val byMonth = list.groupBy { YearMonth.from(DigestPeriod.dateOf(it.occurredAtMs)) }.toSortedMap()
            sb.append(accountName(acct)).append(": ")
            sb.append(byMonth.entries.joinToString("; ") { (m, l) -> m.toString() + " " + plainAmount(l.last().balanceAfter!!) }).append('\n')
        }
        for (a in data.detail.anchors.sortedBy { it.atMs }) {
            // "Confirmed": the owner answered Right to the balance check on the worked-out figure; "said": typed it.
            sb.append(if (a.confirmed) "The owner confirmed " else "The owner said ").append(accountName(a.account)).append(" held ").append(plainAmount(a.amount))
                .append(" on ").append(DigestPeriod.dateOf(a.atMs)).append(if (a.confirmed) " (the worked-out figure, answered Right to the balance check)" else "").append('\n')
        }
        for (r in data.extras.balanceChecks.sortedBy { it.account.name }) {
            sb.append("Balance check, ").append(accountName(r.account)).append(": ")
            sb.append(r.lastAnsweredAtMs?.let { "last answered " + DigestPeriod.dateOf(it) } ?: "never answered")
            r.snoozedUntilMs?.takeIf { it > data.asOfMs }?.let { sb.append("; the owner asked to be asked later, not before ").append(DigestPeriod.dateOf(it)) }
            sb.append('\n')
        }
    }

    private fun recurringTable(sb: StringBuilder) {
        val charges = data.recurring?.charges.orEmpty()
        if (charges.isEmpty()) return
        sb.append("\n## Recurring payments (who | every | typical | last paid | next expected | status)\n")
        for (c in charges) {
            val name = c.latest.lines.firstOrNull()?.key?.let { byKey[it] }?.let(::nameOf) ?: NO_NAME
            sb.append(name).append(" | ").append(if (c.cadence == Cadence.WEEKLY) "week" else "month").append(" | ").append(plainAmount(c.typical.total))
                .append(" | ").append(c.lastDate).append(" | ").append(c.nextExpected).append(" | ").append(c.status.name.lowercase(Locale.ROOT)).append('\n')
        }
    }

    private fun reviewTable(sb: StringBuilder) {
        val open = data.extras.review.filter { !it.dismissed }
        if (open.isEmpty()) return
        sb.append("\n## Waiting for the owner's review (id | reason | entries)\n")
        for (r in open) sb.append(r.id).append(" | ").append(r.reason.lowercase(Locale.ROOT)).append(" | ").append(r.entries.mapNotNull { ids.idOf(it) }.joinToString(",")).append('\n')
    }

    /**
     * The answer with each entry reference ({t3k9x2a} for its amount, {t3k9x2a.when} for its date
     * and time) made a figure in the book, so it is filled from the app's numbers and opens the
     * entry. An id no entry has is left as written.
     */
    fun resolveEntryRefs(text: String): String = ENTRY_REF.replace(text) { m ->
        val e = ids.keyOf(m.groupValues[1])?.let { byKey[it] } ?: return@replace m.value
        val d = DigestPeriod.dateOf(e.occurredAtMs)
        val ref = if (m.groupValues[2] == "when") {
            book.add(ChatValue.When(dateText(d) + ", " + timeText(e)), listOf(e.key), "when")
        } else {
            book.add(ChatValue.Amount(e.amount), listOf(e.key), (nameOf(e) ?: "payment") + ", " + dateText(d), parts = listOf(e.amount), totalsOnly = !full)
        }
        "{$ref}"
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
        const val DEFAULT_SEARCH = 20
        const val MAX_SEARCH = 50
        const val MAX_RAW_NAME = 80
        const val MAX_ALIAS = 60

        /** The most entries one write call may change. */
        const val MAX_WRITES_PER_CALL = 200

        /**
         * The ledger block's size. About sixty thousand tokens: room for a few thousand entries, and
         * with the conversation still under the 100,000-token line past which Haiku 5.5 costs more.
         */
        const val MAX_BLOCK_CHARS = 180_000
        const val MAX_AMOUNT_MINOR = 100_000_000_000L
        const val RIDE_HAILING = "transport.ride_hailing"
        private val AMOUNT = Regex("""\d{1,12}(?:\.\d{1,2})?""")
        val ENTRY_REF = Regex("""\{\s*(t[0-9a-z]{${EntryIds.MIN_LEN},${EntryIds.MAX_LEN}})(?:\.(when))?\s*\}""")

        /** Text as stored, on one line, without control characters, at most [max] characters. */
        internal fun plain(s: String, max: Int): String {
            val t = s.replace(Regex("[\\p{Cc}\\p{Cf}]"), " ").replace(Regex("\\s+"), " ").trim()
            return if (t.length <= max) t else t.take(max).trimEnd()
        }

        /** "1250.00": an amount as the ledger block writes it. */
        internal fun plainAmount(m: Money): String {
            val abs = Math.abs(m.minorUnits)
            return (if (m.minorUnits < 0) "-" else "") + (abs / 100) + "." + (abs % 100).toString().padStart(2, '0') + (if (m.currency != "KES") " " + m.currency else "")
        }

        internal fun treatmentShort(t: Treatment): String = when (t) {
            Treatment.SPENDING -> "spending"
            Treatment.INCOME -> "income"
            Treatment.TRANSFER -> "transfer"
            Treatment.PROBABLE_TRANSFER -> "probable transfer"
            Treatment.REFUND -> "refund"
            Treatment.UNCATEGORISED_REFUND -> "unmatched refund"
            Treatment.PENDING_HOLD -> "pending hold"
            Treatment.UNSETTLED_HOLD -> "unsettled hold"
            Treatment.DEBT_REPAYMENT -> "loan repayment"
            Treatment.DEBT_DISBURSEMENT -> "loan received"
        }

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
