package codes.godwill.themis.core.digest

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.balances.BALANCE_ACCOUNTS
import codes.godwill.themis.core.balances.BalanceAnchor
import codes.godwill.themis.core.balances.BalanceConfidence
import codes.godwill.themis.core.balances.Balances
import codes.godwill.themis.core.balances.OpeningSource
import codes.godwill.themis.core.balances.ReconciliationStatus
import codes.godwill.themis.core.categories.CategoryId
import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.core.categories.CounterpartyId
import codes.godwill.themis.core.categories.CounterpartyKind
import codes.godwill.themis.core.engine.CurrencyTotals
import codes.godwill.themis.core.engine.Figure
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.engine.totalsBetween
import codes.godwill.themis.core.insights.AllInsights
import codes.godwill.themis.core.insights.Cadence
import codes.godwill.themis.core.insights.Dimension
import codes.godwill.themis.core.insights.INFLOW_KINDS
import codes.godwill.themis.core.insights.Insight
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale

/*
 * Full detail: the payload the owner chose, "give the AI all the information it needs". Pure, like
 * the rest of the digest: no clock, no I/O, no logging.
 *
 * Sent: every ledger entry of the period and of the period before it (date and Nairobi time,
 * which way, the exact amount and fee, the account, the other side's name as printed, merchants
 * and people alike, what it counts as, its category and group, the owner's labels and note, the
 * other side of a transfer, the payment a refund undoes, the balance the provider printed), the
 * period's totals and changes, category totals and shares, the biggest counterparties, recurring
 * payments, balance gaps, the latest printed balances, and each account's balance over the period
 * (opening, closing, change, money in and out, fees, how sure the figure is, and any gap), all
 * worked out on the phone by [Balances].
 *
 * Never sent, from any field: phone numbers, account numbers and masked endings, transaction IDs
 * and references, links and e-mail addresses ([DigestText.scrub]), nor the fields that hold only
 * those (the counterparty's number, the account reference, the provider IDs, the message keys).
 * One-time PINs and codes are never stored, so they cannot be sent.
 *
 * Every figure the model states is a placeholder the app fills from its own numbers; the model
 * never computes a total. Totals here are computed by the engine's own [totalsBetween].
 */

/** A category's name and its group's, as the owner sees them. */
data class CategoryNaming(val name: String, val groupId: String, val groupName: String) {
    /** The owner's own category names may be among them. */
    override fun toString(): String = "CategoryNaming(hidden)"
}

/**
 * Where category names come from: the built-in list now; the owner's own categories once they
 * exist (the app passes a source that knows them).
 */
fun interface DigestCategoryNames {
    fun naming(id: String): CategoryNaming?

    companion object {
        /** The built-in [CategoryTree]: a leaf with its group, or a group on its own. */
        val BuiltIn = DigestCategoryNames { id ->
            val cid = runCatching { CategoryId(id) }.getOrNull() ?: return@DigestCategoryNames null
            val group = CategoryTree.groupOf(cid) ?: return@DigestCategoryNames null
            val leaf = CategoryTree.byId(cid)
            when {
                leaf != null -> CategoryNaming(leaf.name, group.id.value, group.name)
                group.id == cid -> CategoryNaming(group.name, group.id.value, group.name)
                else -> null
            }
        }
    }
}

/**
 * What full detail is built from, besides the insights: the ledger, each entry's category, and
 * the owner's notes and labels by entry key. Held on the phone; only [DigestPayload.json] is sent.
 */
class DigestDetail(
    val ledger: Ledger,
    val categoryOf: (LedgerEntry) -> String?,
    val notes: Map<TransactionKey, String> = emptyMap(),
    val labels: Map<TransactionKey, Set<String>> = emptyMap(),
    val categoryNames: DigestCategoryNames = DigestCategoryNames.BuiltIn,
    /** Balances the owner gave for accounts whose messages print none (see [BalanceAnchor]). */
    val anchors: List<BalanceAnchor> = emptyList(),
) {
    override fun toString(): String = "DigestDetail(hidden)"
}

/** Takes out of free text everything that identifies an account or a payment rather than describing it. */
object DigestText {
    const val NAME_CHARS = 60
    const val NOTE_CHARS = 280
    const val LABEL_CHARS = 40

    /** A web address: with a scheme or www., any host followed by a path, or a host of three parts or more. */
    private val URL = Regex("""(?i)(?:\b(?:https?://|www\.)\S+)|(?:\b[\p{L}\p{N}-]+(?:\.[\p{L}\p{N}-]+)+/\S*)|(?:\b[\p{L}\p{N}-]+(?:\.[\p{L}\p{N}-]+){2,}\b)""")
    private val EMAIL = Regex("""\S+@\S+""")

    /** A masked or named account ending: XX0000, ****9999, x-9999, …9999, "ending 9999", "acct 9999". */
    private val MASKED = Regex("""(?i)(?:(?<![\p{L}\p{N}])[x*#•]+|\.{2,}|…|\b(?:ending|ends(?: in)?|a/c|acct|account|no\.?|number)\b)[\s:.-]*\p{Nd}{2,}""")

    /** Five or more digits in any script, with or without spaces, dots, commas, underscores, dashes, slashes or brackets between them. */
    private val LONG_NUMBER = Regex("""\+?\p{Nd}(?:[\s().,_\-/]*\p{Nd}){4,}""")

    /** A reference: five or more letters and digits mixed (TEST0000001, ABC12), or letters, a dash and digits (AB-1234). */
    private val ID = Regex("""(?<![\p{L}\p{N}])(?:(?=[\p{L}\p{N}]*\p{N})(?=[\p{L}\p{N}]*\p{L})[\p{L}\p{N}]{5,}|\p{L}+-\p{Nd}{2,})(?![\p{L}\p{N}])""")
    private val CONTROL = Regex("""[\p{Cc}\p{Cf}  ]+""")
    private val SPACES = Regex("""\s{2,}""")
    private val BEFORE_PUNCTUATION = Regex("""\s+([,.;:])""")

    /** What [marked] leaves where it took an identifier out. */
    const val REMOVED = "[removed]"

    private const val HOLE = "\uE000"
    private val PRIVATE_USE = Regex("""\p{Co}+""")
    private val HOLES = Regex("""\uE000(?:[\s\uE000]*\uE000)?""")

    /**
     * [s] with every identifier [scrub] takes out (links, email addresses, account endings,
     * references, long numbers) replaced by [REMOVED], neighbours as one. Kept as written
     * otherwise: no trimming, no length cap. For text the owner wrote and the app sends, so the
     * owner can be shown exactly what went.
     */
    fun holes(s: String): String {
        // Invisible format characters (zero-width spaces and joiners) go before the scan, so they
        // cannot split a number the scan would take out; other control characters but line
        // breaks and tabs become spaces. Applying it again then changes nothing.
        var t = PRIVATE_USE.replace(java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKC), " ")
        t = OTHER_CONTROL.replace(FORMAT.replace(t, ""), " ")
        // A calendar date ("2026-11-01", "1/11/2026") is no identifier, and a question needs it:
        // held out of the scan, then put back.
        val dates = ArrayList<String>()
        t = DATE.replace(t) { m ->
            if (!plausibleDate(m) || dates.size >= 0x100) return@replace m.value
            dates += m.value
            DATE_MARK + (DATE_INDEX + dates.size - 1).toChar()
        }
        for (r in listOf(URL, EMAIL, MASKED, ID, LONG_NUMBER)) t = r.replace(t, HOLE)
        t = HOLES.replace(t, Regex.escapeReplacement(REMOVED))
        return DATE_BACK.replace(t) { m -> dates.getOrNull(m.value[1].code - DATE_INDEX) ?: REMOVED }
    }

    private val FORMAT = Regex("""\p{Cf}+""")
    private val OTHER_CONTROL = Regex("""[\p{Cc}&&[^\t\n\r]]+""")
    private const val DATE_MARK = "\uE001"
    private const val DATE_INDEX = 0xE100
    // Not part of a longer run of numbers and separators ("12-11-26-00-01" is a number in pairs, not a date).
    private val DATE = Regex("""(?<![\p{L}\p{N}])(?<!\p{N}[/.-])(?:(\d{4})-(\d{1,2})-(\d{1,2})|(\d{1,2})([/.-])(\d{1,2})\5(\d{4}|\d{2}))(?![\p{L}\p{N}])(?![/.-]\p{N})""")
    private val DATE_BACK = Regex("""\uE001[\uE100-\uE1FF]""")

    private fun plausibleDate(m: MatchResult): Boolean {
        val g = m.groupValues
        return if (g[1].isNotEmpty()) {
            g[2].toInt() in 1..12 && g[3].toInt() in 1..31
        } else {
            val a = g[4].toInt()
            val b = g[6].toInt()
            a in 1..31 && b in 1..31 && (a <= 12 || b <= 12)
        }
    }

    /** [holes] on one line, spaces collapsed: a question as it is sent and shown. */
    fun marked(s: String): String = SPACES.replace(CONTROL.replace(holes(s), " "), " ").trim()

    /** [s] without identifiers, on one line, at most [max] characters; null when nothing is left. */
    fun scrub(s: String?, max: Int): String? {
        if (s == null) return null
        // NFKC first, so full-width and other compatibility digits become plain ones.
        var t = CONTROL.replace(java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKC), " ")
        // IDs before long numbers, so a mixed ID is taken whole rather than leaving its letters behind.
        for (r in listOf(URL, EMAIL, MASKED, ID, LONG_NUMBER)) t = r.replace(t, " ")
        t = BEFORE_PUNCTUATION.replace(SPACES.replace(t, " "), "$1").trim().trim(',', ';', ':', '-', '/', '*', '#').trim()
        if (t.none { it.isLetterOrDigit() }) return null
        return if (t.length <= max) t else t.take(max).trimEnd()
    }
}

/** "Airtel Money" for [Provider.AIRTEL_MONEY]. */
internal fun accountName(p: Provider): String = when (p) {
    Provider.AIRTEL_MONEY -> "Airtel Money"
    Provider.ABSA -> "Absa"
    Provider.PESALINK -> "PesaLink"
    Provider.KENYA_POWER -> "Kenya Power"
}

private fun kindName(k: EventKind): String = when (k) {
    EventKind.SEND_TO_PERSON -> "sent to a person"
    EventKind.PAYMENT -> "payment"
    EventKind.RECEIPT -> "received"
    EventKind.BUNDLE_PURCHASE -> "data or call bundle"
    EventKind.AIRTIME_TOP_UP -> "airtime"
    EventKind.CARD_DEBIT -> "card payment"
    EventKind.ACCOUNT_DEBIT -> "account debit"
    EventKind.ACCOUNT_CREDIT -> "account credit"
    EventKind.REVERSAL -> "reversal"
    EventKind.MERCHANT_REFUND -> "merchant refund"
    EventKind.EVIDENCE_SENT -> "transfer sent"
    EventKind.EVIDENCE_RECEIVED -> "transfer received"
    EventKind.ELECTRICITY_TOKEN -> "electricity token"
}

private fun treatmentName(t: Treatment): String = when (t) {
    Treatment.SPENDING -> "spending"
    Treatment.INCOME -> "income"
    Treatment.TRANSFER -> "transfer between your own accounts, not spending or income"
    Treatment.PROBABLE_TRANSFER -> "probably a transfer between your own accounts, not yet confirmed; not counted"
    Treatment.REFUND -> "refund, taken off the spending it undoes"
    Treatment.UNCATEGORISED_REFUND -> "refund with no matching payment; not income"
    Treatment.PENDING_HOLD -> "card hold not yet settled, counted for now"
    Treatment.UNSETTLED_HOLD -> "card hold that never settled; not counted"
    Treatment.DEBT_REPAYMENT -> "loan repayment, not spending"
    Treatment.DEBT_DISBURSEMENT -> "loan received, not income"
}

/** "Tue 3 Nov", for filling a date placeholder. English, whatever the phone's locale, like the rest of the digest. */
internal fun dayText(d: LocalDate): String =
    d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.UK) + " " + d.dayOfMonth + " " + d.month.getDisplayName(TextStyle.SHORT, Locale.UK)

private fun local(ms: Long): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), NAIROBI)

private fun hhmm(t: LocalDateTime): String = t.hour.toString().padStart(2, '0') + ":" + t.minute.toString().padStart(2, '0')

/**
 * Builds a payload for one [period]. Full detail as described at the top of this file; totals only
 * (for a day or a week, which the phase 9 payload does not cover) as rounded period totals,
 * category totals, shares and changes, with no name of a business or a person, no entry, and
 * nothing that is one person's payments alone.
 */
internal class PeriodBuilder(
    val scope: DigestScope,
    val period: DigestPeriod,
    val asOfMs: Long,
    val detail: DigestDetail,
    val all: AllInsights?,
    val headline: List<Insight>,
    val currency: String,
) {
    private val full = scope == DigestScope.FULL_DETAIL
    private val entries: List<LedgerEntry> = detail.ledger.entries.filter { it.occurredAtMs <= asOfMs }
        .sortedWith(compareBy<LedgerEntry> { it.occurredAtMs }.thenBy { it.key.value })
    private val ledger = detail.ledger.copy(entries = entries)
    private val byKey: Map<TransactionKey, LedgerEntry> = HashMap<TransactionKey, LedgerEntry>().also { m ->
        for (e in entries) {
            m[e.key] = e
            for (a in e.aliases) m.putIfAbsent(a, e)
        }
    }

    /** The latest printed name of each counterparty, scrubbed. */
    private val names: Map<String, String> = HashMap<String, String>().also { out ->
        for (e in entries) {
            val name = DigestText.scrub(e.counterpartyName, DigestText.NAME_CHARS) ?: continue
            CounterpartyId.of(e)?.let { out[it.value] = name }
        }
    }

    private val b = Builder(all, currency, full, names)
    private val cut = minOf(period.untilMs, asOfMs + 1)
    private val before = period.comparison
    private val beforeCut = minOf(before.untilMs, asOfMs + 1)

    /** True when the history reaches back to the start of the comparison, so a change is like for like. */
    private val covered = entries.isNotEmpty() && DigestPeriod.startMs(DigestPeriod.dateOf(entries.first().occurredAtMs)) <= before.fromMs

    private fun inPeriod(e: LedgerEntry) = e.occurredAtMs >= period.fromMs && e.occurredAtMs < cut
    private fun inBefore(e: LedgerEntry) = e.occurredAtMs >= before.fromMs && e.occurredAtMs < beforeCut

    private fun isOut(e: LedgerEntry) = e.treatment == Treatment.SPENDING || (e.treatment == Treatment.PENDING_HOLD && e.kind !in INFLOW_KINDS)

    fun build(): DigestPayload {
        val items = if (full && all != null) b.insightValues(headline) else emptyList()
        val now = totalsBetween(ledger, period.fromMs, cut)[currency]
        val then = totalsBetween(ledger, before.fromMs, beforeCut)[currency]
        periodTotals("period", now)
        periodTotals("before", then)
        if (covered) {
            fun total(t: CurrencyTotals?, pick: (CurrencyTotals) -> Figure) = t?.let(pick)?.total ?: Money(0, currency)
            changeOf("money_out", total(now) { it.moneyOut }, total(then) { it.moneyOut }, now?.moneyOut, then?.moneyOut)
            changeOf("money_in", total(now) { it.moneyIn }, total(then) { it.moneyIn }, now?.moneyIn, then?.moneyIn)
            changeOf("period_fees", total(now) { it.fees }, total(then) { it.fees }, now?.fees, then?.fees)
        }
        categories()
        if (full) counterparties()

        val json = LinkedHashMap<String, JsonValue>()
        json["schema"] = Json.str(if (full) DigestRules.SCHEMA_FULL else DigestRules.SCHEMA)
        json["detail"] = Json.str(scope.id)
        json["summary"] = Json.str(period.kind.id)
        json["currency"] = Json.str(currency)
        json[if (full) "amounts" else "rounding"] = Json.str(if (full) DigestRules.EXACT_NOTE else DigestRules.ROUNDING_NOTE)
        json["period"] = Json.obj("from" to Json.str(period.from.toString()), "to" to Json.str(DigestPeriod.dateOf(cut - 1).toString()), "days" to Json.num(period.days.toLong()))
        json["comparison"] = Json.obj(
            "from" to Json.str(before.from.toString()),
            "to" to Json.str(before.to.toString()),
            "history_covers_it" to JsonValue.Bool(covered),
        )
        val written = local(asOfMs)
        json["written"] = Json.obj(
            "date" to Json.str(written.toLocalDate().toString()),
            "weekday" to Json.str(written.dayOfWeek.name.lowercase()),
            "time" to Json.str(hhmm(written)),
        )
        if (full) {
            json["accounts"] = JsonValue.Arr(entries.map { it.account }.distinct().sorted().map { Json.str(accountName(it)) })
            all?.let { json["history_days"] = Json.num(it.daysOfHistory.toLong()) }
        }
        // Recurring payments may add stand-ins to the values, so they are worked out before the values are written.
        val recurring = if (full) recurring() else null
        json["values"] = JsonValue.Obj(b.values)
        if (full) {
            if (all != null) json["headline"] = JsonValue.Arr(items)
            recurring?.let { json["recurring"] = it }
            gaps()?.let { json["balance_gaps"] = it }
            balances()?.let { json["latest_balances"] = it }
            accountBalances()?.let { json["account_balances"] = it }
            entrySection(json)
        }
        return DigestPayload(JsonValue.Obj(json), b.fills, b.standIns, period.kind, scope, period)
    }

    /** The period's totals under [prefix]: money out, in and fees always, the rest when not zero. */
    private fun periodTotals(prefix: String, t: CurrencyTotals?) {
        val zero = Figure(Money(0, currency), emptyList())
        fun put(name: String, f: Figure?, always: Boolean = false) {
            val fig = f ?: zero
            if (!always && fig.total.minorUnits == 0L) return
            if (onePerson(fig)) return
            b.amount("$prefix.$name", fig.total)
        }
        put("money_out", t?.moneyOut, always = true)
        put("money_in", t?.moneyIn, always = true)
        put("fees", t?.fees, always = true)
        put("transfers_out", t?.transfersOut)
        put("transfers_in", t?.transfersIn)
        put("probable_transfers_out", t?.probableTransfersOut)
        put("probable_transfers_in", t?.probableTransfersIn)
        put("pending_holds", t?.pendingHolds)
        put("pending_incoming", t?.pendingIncoming)
        put("refunds", t?.refunds)
        put("uncategorised_refunds", t?.uncategorisedRefunds)
        put("loan_repaid", t?.debtRepaid)
        put("loan_received", t?.debtReceived)
        t?.unexplainedBalanceChange?.total?.let { u ->
            // Signed: negative is money that left with no message to say why. Sent as a size under the key of its direction.
            if (u.minorUnits < 0) b.amount("$prefix.unexplained_money_out", -u) else if (u.minorUnits > 0) b.amount("$prefix.unexplained_money_in", u)
        }
        val count = entries.count { if (prefix == "period") inPeriod(it) else inBefore(it) }
        b.count("$prefix.count.entries", count)
    }

    private fun changeOf(subject: String, a: Money, c: Money, now: Figure?, then: Figure?) {
        val figures = listOfNotNull(now, then)
        if (figures.isNotEmpty() && onePerson(*figures.toTypedArray())) return
        b.change(subject, a - c)
    }

    /**
     * Totals only: true when every line of [figures] (at least one) is a payment with the same
     * person, whose amount must then stay on the phone (the phase 9 rule). Never in full detail.
     */
    private fun onePerson(vararg figures: Figure): Boolean {
        if (full) return false
        val people = figures.flatMap { it.lines }.map { line -> byKey[line.key]?.let(CounterpartyId::of) }
        if (people.isEmpty()) return false
        val first = people.first() ?: return false
        return first.kind == CounterpartyKind.PERSON && people.all { it == first }
    }

    /** Money out by category group: total, share of the period's money out, and change. */
    private fun categories() {
        val now = entries.filter { inPeriod(it) && isOut(it) && it.amount.currency == currency }
        val then = entries.filter { inBefore(it) && isOut(it) && it.amount.currency == currency }
        val total = now.fold(0L) { a, e -> Math.addExact(a, e.amount.minorUnits) }
        val groups = LinkedHashMap<String, Pair<String?, String?>>() // subject to (built-in group id, own name)
        val nowBy = HashMap<String, MutableList<LedgerEntry>>()
        val thenBy = HashMap<String, MutableList<LedgerEntry>>()
        var own = 0
        val ownSubjects = HashMap<String, String>()
        fun subjectOf(e: LedgerEntry): String {
            val id = detail.categoryOf(e) ?: return "uncategorised"
            val naming = detail.categoryNames.naming(id)
            val builtIn = naming?.groupId?.takeIf { g -> CategoryTree.groups.any { it.id.value == g } }
            if (builtIn != null) {
                groups.putIfAbsent(builtIn, builtIn to null)
                return builtIn
            }
            val name = naming?.groupName ?: naming?.name
            val key = ownSubjects.getOrPut(id) { "own${++own}" }
            groups.putIfAbsent(key, null to name)
            return key
        }
        for (e in now) nowBy.getOrPut(subjectOf(e)) { ArrayList() } += e
        for (e in then) thenBy.getOrPut(subjectOf(e)) { ArrayList() } += e
        val subjects = (nowBy.keys + thenBy.keys).sortedWith(
            compareByDescending<String> { s -> nowBy[s].orEmpty().sumOf { it.amount.minorUnits } }.thenBy { it },
        )
        for (s in subjects) {
            if (s == DigestRules.FEES_GROUP) continue // charges are in the fees figure
            val (builtIn, ownName) = groups[s] ?: (null to null)
            when {
                builtIn != null -> b.category(builtIn)
                ownName != null && full -> b.text("cat.$s", DigestText.scrub(ownName, DigestText.LABEL_CHARS) ?: "one of your own categories")
                else -> Unit
            }
            val a = nowBy[s].orEmpty()
            val c = thenBy[s].orEmpty()
            val fa = figureOf(a)
            val fc = figureOf(c)
            if (!onePerson(fa)) {
                if (a.isNotEmpty()) b.amount("period.total.$s", fa.total)
                if (a.isNotEmpty() && total > 0) b.share("period.share.$s", shareBp(fa.total.minorUnits, total))
            }
            if (covered && !onePerson(fa, fc)) b.change("period.$s", fa.total - fc.total)
        }
    }

    private fun figureOf(list: List<LedgerEntry>): Figure =
        Figure.of(currency, list.map { codes.godwill.themis.core.engine.FigureLine(it.key, it.amount) })

    /** [part] of [whole] in parts per ten thousand, rounded half up. */
    private fun shareBp(part: Long, whole: Long): Int = ((Math.multiplyExact(part, 10_000L) + whole / 2) / whole).toInt()

    /** The period's biggest counterparties for money out, and for money in, with totals, counts and changes. */
    private fun counterparties() {
        fun top(pick: (LedgerEntry) -> Boolean, prefix: String, n: Int) {
            val now = entries.filter { inPeriod(it) && pick(it) && it.amount.currency == currency }
            val then = entries.filter { inBefore(it) && pick(it) && it.amount.currency == currency }
            val nowBy = now.groupBy { CounterpartyId.of(it) }.filterKeys { it != null }
            val thenBy = then.groupBy { CounterpartyId.of(it) }
            val ranked = nowBy.entries.sortedWith(
                compareByDescending<Map.Entry<CounterpartyId?, List<LedgerEntry>>> { it.value.sumOf { e -> e.amount.minorUnits } }.thenBy { it.key!!.value },
            ).take(n)
            for ((cp, list) in ranked) {
                val id = cp!!
                val key = b.standIn(if (id.kind == CounterpartyKind.PERSON) Dimension.PERSON else Dimension.MERCHANT, id.value)
                val f = figureOf(list)
                b.amount("$prefix.total.$key", f.total)
                b.count("$prefix.count.$key", list.size)
                if (covered) b.change("$prefix.$key", f.total - figureOf(thenBy[id].orEmpty()).total)
            }
        }
        top(::isOut, "period", DigestRules.TOP_COUNTERPARTIES)
        top({ it.treatment == Treatment.INCOME }, "period_in", DigestRules.TOP_COUNTERPARTIES / 2)
    }

    private fun recurring(): JsonValue? {
        val charges = all?.recurring?.charges.orEmpty().take(MAX_RECURRING)
        if (charges.isEmpty()) return null
        return JsonValue.Arr(
            charges.mapIndexed { i, c ->
                val r = "r${i + 1}"
                val who = b.standIn(if (c.isPerson) Dimension.PERSON else Dimension.MERCHANT, c.merchant)
                val o = linkedMapOf<String, JsonValue>("ref" to Json.str(r), "counterparty" to Json.str(who))
                o["every"] = Json.str(if (c.cadence == Cadence.WEEKLY) "week" else "month")
                o["status"] = Json.str(c.status.name.lowercase())
                fill(o, "typical", "$r.typical", c.typical.total)
                fill(o, "latest", "$r.latest", c.latest.total)
                o["last_paid"] = Json.str(c.lastDate.toString())
                o["next_expected"] = Json.str(c.nextExpected.toString())
                o["confidence"] = Json.str(c.basis.confidence.name.lowercase())
                JsonValue.Obj(o)
            },
        )
    }

    /** Puts an exact amount into an object under [field], with a placeholder [key] for it. */
    private fun fill(o: MutableMap<String, JsonValue>, field: String, key: String, m: Money, sink: MutableMap<String, DigestFill> = b.fills) {
        if (m.minorUnits < 0) return
        o[field] = Json.str(formatExact(m))
        sink[key] = DigestFill.Amount(m)
    }

    private fun gaps(): JsonValue? {
        val list = ledger.gaps.filter { g -> byKey[g.before]?.let(::inPeriod) == true && g.difference.currency == currency }
        if (list.isEmpty()) return null
        return JsonValue.Arr(
            list.mapIndexed { i, g ->
                val e = byKey.getValue(g.before)
                val o = linkedMapOf<String, JsonValue>("ref" to Json.str("g${i + 1}"), "account" to Json.str(accountName(e.account)))
                o["date"] = Json.str(local(e.occurredAtMs).toLocalDate().toString())
                o["direction"] = Json.str(if (g.difference.minorUnits < 0) "money left with no message to explain it" else "money arrived with no message to explain it")
                fill(o, "amount", "g${i + 1}.amount", Money(Math.abs(g.difference.minorUnits), currency))
                DigestText.scrub(g.reasonCode, DigestText.LABEL_CHARS)?.let { o["explained_as"] = Json.str(it) }
                JsonValue.Obj(o)
            },
        )
    }

    private fun balances(): JsonValue? {
        val latest = entries.filter { inPeriod(it) && it.balanceAfter != null && it.balanceAfter.currency == currency }
            .groupBy { it.account }.mapValues { (_, l) -> l.last() }
        if (latest.isEmpty()) return null
        return JsonValue.Arr(
            latest.entries.sortedBy { it.key }.mapIndexed { i, (account, e) ->
                val ref = "b${i + 1}"
                val o = linkedMapOf<String, JsonValue>("ref" to Json.str(ref), "account" to Json.str(accountName(account)))
                o["as_of"] = Json.str(local(e.occurredAtMs).let { it.toLocalDate().toString() + " " + hhmm(it) })
                fill(o, "balance", "$ref.balance", e.balanceAfter!!)
                JsonValue.Obj(o)
            },
        )
    }

    /**
     * Each account's balance over the period, as finished numbers: opening and closing (worked out by
     * [Balances], never by the model), the change and any gap as a size with its direction in words,
     * and how sure the current figure is. An account whose messages print no balance says so. Only
     * accounts with entries; no account number or ending is ever part of it.
     */
    private fun accountBalances(): JsonValue? {
        val month = java.time.YearMonth.from(period.from)
        val items = BALANCE_ACCOUNTS.filter { a -> entries.any { it.account == a } }.mapIndexed { i, account ->
            val ref = "a${i + 1}"
            val s = Balances.span(ledger, account, period.fromMs, cut, asOfMs, detail.anchors)
            val current = Balances.view(ledger, account, month, asOfMs, detail.anchors).current
            val o = linkedMapOf<String, JsonValue>("ref" to Json.str(ref), "account" to Json.str(accountName(account)))
            o["balance_now"] = Json.str(
                when (current.confidence) {
                    BalanceConfidence.PRINTED -> "printed by the latest message"
                    BalanceConfidence.CONFIRMED -> "worked out, and confirmed by you as right, with nothing moved since"
                    BalanceConfidence.DERIVED -> "worked out from the last printed or given balance and the movements since"
                    BalanceConfidence.STALE -> "known, but no message from this account for a week or more"
                    BalanceConfidence.UNKNOWN -> "not known: this account's messages print no balance"
                },
            )
            // A balance can be below zero (an overdrawn account): sent as its size with a flag, since
            // placeholders carry sizes only.
            fun balance(field: String, key: String, m: Money) {
                fill(o, field, key, Money(Math.abs(m.minorUnits), m.currency))
                if (m.minorUnits < 0) o["${field}_below_zero"] = JsonValue.Bool(true)
            }
            val opening = s.opening?.takeIf { it.currency == currency }
            opening?.let { balance("opening", "$ref.opening", it) }
            if (opening != null) {
                o["opening_from"] = Json.str(
                    if (s.openingSource == OpeningSource.CARRIED_FORWARD) "the balance just before the period" else "worked back from the first balance in the period",
                )
            }
            s.closing?.takeIf { it.currency == currency }?.let {
                balance("closing", "$ref.closing", it)
                if (s.closingSoFar) o["closing_is_so_far"] = JsonValue.Bool(true)
            }
            s.netChange?.takeIf { it.currency == currency }?.let { c ->
                o["change_direction"] = Json.str(if (c.minorUnits > 0) "up" else if (c.minorUnits < 0) "down" else "no change")
                if (c.minorUnits != 0L) fill(o, "change", "$ref.change", Money(Math.abs(c.minorUnits), currency))
            }
            if (s.moneyIn.currency == currency) {
                // Every movement on the account, transfers included, unlike the period's money in and out.
                fill(o, "all_money_in", "$ref.in", s.moneyIn)
                fill(o, "all_money_out", "$ref.out", s.moneyOut)
                fill(o, "fees", "$ref.fees", s.fees)
                if (s.transfersIn.minorUnits > 0) fill(o, "from_own_accounts", "$ref.transfers_in", s.transfersIn)
                if (s.transfersOut.minorUnits > 0) fill(o, "to_own_accounts", "$ref.transfers_out", s.transfersOut)
            }
            val r = s.reconciliation
            o["check"] = Json.str(
                when (r.status) {
                    ReconciliationStatus.MATCHES -> "opening plus movements equals the closing balance"
                    ReconciliationStatus.MISSING_MESSAGES -> "does not add up: probably missing messages"
                    ReconciliationStatus.NOT_CHECKED -> "no balance printed in the period to check against"
                    ReconciliationStatus.OTHER_CURRENCY -> "a movement in another currency, so not checked"
                    ReconciliationStatus.UNKNOWN -> "not checked: a balance is not known"
                },
            )
            r.difference?.takeIf { r.status == ReconciliationStatus.MISSING_MESSAGES && it.currency == currency }?.let { d ->
                o["gap_direction"] = Json.str(if (d.minorUnits < 0) "money left with no message to explain it" else "money arrived with no message to explain it")
                fill(o, "gap", "$ref.gap", Money(Math.abs(d.minorUnits), currency))
            }
            JsonValue.Obj(o)
        }
        return if (items.isEmpty()) null else JsonValue.Arr(items)
    }

    /**
     * Every entry of the period, newest first, then of the period before, as many as fit
     * [DigestRules.MAX_ENTRIES] and [DigestRules.MAX_PAYLOAD_BYTES]; listed in time order, each
     * with a reference e1, e2... The payload says how many were left out; the totals cover them all.
     */
    private fun entrySection(json: LinkedHashMap<String, JsonValue>) {
        val now = entries.filter(::inPeriod).asReversed()
        val then = entries.filter(::inBefore).asReversed()
        val ranked = now + then
        val otherSide = HashMap<TransactionKey, TransactionKey>()
        for (t in ledger.transfers) if (t.out != null && t.into != null) {
            otherSide[t.out] = t.into
            otherSide[t.into] = t.out
        }
        val confirmed = ledger.transfers.filter { it.out != null && it.into != null }.flatMap { listOfNotNull(it.out, it.into) }.toSet()
        var n = minOf(ranked.size, DigestRules.MAX_ENTRIES)
        while (true) {
            val chosen = ranked.take(n).sortedWith(compareBy<LedgerEntry> { it.occurredAtMs }.thenBy { it.key.value })
            val refs = chosen.withIndex().associate { (i, e) -> e.key to "e${i + 1}" }
            val sink = LinkedHashMap<String, DigestFill>()
            val items = chosen.map { e -> entryObject(e, refs.getValue(e.key), refs, otherSide, e.key in confirmed, sink) }
            val listedNow = chosen.count(::inPeriod)
            val trial = LinkedHashMap(json)
            trial["entries"] = JsonValue.Arr(items)
            trial["entries_listed"] = Json.obj("period" to Json.num(listedNow.toLong()), "comparison" to Json.num((chosen.size - listedNow).toLong()))
            val leftNow = now.size - listedNow
            val leftThen = then.size - (chosen.size - listedNow)
            if (leftNow + leftThen > 0) {
                trial["entries_left_out"] = Json.obj(
                    "period" to Json.num(leftNow.toLong()),
                    "comparison" to Json.num(leftThen.toLong()),
                    "note" to Json.str("the oldest entries are left out to keep the request small; every total above still includes them"),
                )
            }
            if (n == 0 || Json.render(JsonValue.Obj(trial)).toByteArray(Charsets.UTF_8).size <= DigestRules.MAX_PAYLOAD_BYTES) {
                json.clear()
                json.putAll(trial)
                b.fills.putAll(sink)
                return
            }
            n = n * 3 / 4
        }
    }

    private fun entryObject(
        e: LedgerEntry,
        ref: String,
        refs: Map<TransactionKey, String>,
        otherSide: Map<TransactionKey, TransactionKey>,
        pairConfirmed: Boolean,
        sink: MutableMap<String, DigestFill>,
    ): JsonValue {
        val t = local(e.occurredAtMs)
        val o = linkedMapOf<String, JsonValue>("ref" to Json.str(ref))
        o["span"] = Json.str(if (inPeriod(e)) "period" else "comparison")
        o["date"] = Json.str(t.toLocalDate().toString())
        sink["$ref.date"] = DigestFill.Text(dayText(t.toLocalDate()))
        o["time"] = Json.str(hhmm(t))
        sink["$ref.time"] = DigestFill.Text(hhmm(t))
        o["weekday"] = Json.str(t.dayOfWeek.name.lowercase())
        if (e.timeIsApproximate) o["time_is_approximate"] = JsonValue.Bool(true)
        o["account"] = Json.str(accountName(e.account))
        o["direction"] = Json.str(if (e.kind in INFLOW_KINDS) "in" else "out")
        fill(o, "amount", "$ref.amount", e.amount, sink)
        e.fee?.takeIf { it.minorUnits > 0 }?.let { fill(o, "fee", "$ref.fee", it, sink) }
        o["kind"] = Json.str(kindName(e.kind))
        if (e.status != codes.godwill.themis.core.EventStatus.COMPLETED) o["status"] = Json.str(e.status.name.lowercase())
        o["counts_as"] = Json.str(treatmentName(e.treatment))
        DigestText.scrub(e.counterpartyName, DigestText.NAME_CHARS)?.let { name ->
            o["counterparty"] = Json.str(name)
            sink["$ref.counterparty"] = DigestFill.Text(name)
            CounterpartyId.of(e)?.let { o["counterparty_is"] = Json.str(if (it.kind == CounterpartyKind.PERSON) "a person" else "a business") }
        }
        DigestText.scrub(e.counterpartyInstitution, DigestText.NAME_CHARS)?.let { o["their_bank"] = Json.str(it) }
        DigestText.scrub(e.location, DigestText.NAME_CHARS)?.let { o["place"] = Json.str(it) }
        e.countryCode?.takeIf { it.matches(Regex("[A-Z]{2}")) }?.let { o["country"] = Json.str(it) }
        e.energyWh?.let { o["electricity_kwh"] = Json.str((it / 1000).toString() + "." + (it % 1000 / 100).toString()) }
        detail.categoryOf(e)?.let { id ->
            val naming = detail.categoryNames.naming(id)
            val name = DigestText.scrub(naming?.name, DigestText.LABEL_CHARS) ?: "one of your own categories"
            o["category"] = Json.str(name)
            sink["$ref.category"] = DigestFill.Text(name)
            naming?.groupName?.takeIf { it != naming.name }?.let { g -> DigestText.scrub(g, DigestText.LABEL_CHARS)?.let { o["category_group"] = Json.str(it) } }
        } ?: run { o["category"] = Json.str("not yet labelled") }
        val labels = (detail.labels[e.key].orEmpty() + e.aliases.flatMap { detail.labels[it].orEmpty() })
            .mapNotNull { DigestText.scrub(it, DigestText.LABEL_CHARS) }.distinct().sorted()
        if (labels.isNotEmpty()) o["labels"] = JsonValue.Arr(labels.map { Json.str(it) })
        (detail.notes[e.key] ?: e.aliases.firstNotNullOfOrNull { detail.notes[it] })
            ?.let { DigestText.scrub(it, DigestText.NOTE_CHARS) }?.let { o["note"] = Json.str(it) }
        otherSide[e.key]?.let { other ->
            refs[other]?.let { o["other_side"] = Json.str(it) }
            if (pairConfirmed) o["pair_found"] = JsonValue.Bool(true)
        }
        e.refundOf?.let { undone ->
            byKey[undone]?.let { refs[it.key] }?.let { o["undoes"] = Json.str(it) }
            o["refund_link_confirmed"] = JsonValue.Bool(e.refundLinkConfirmed)
        }
        e.balanceAfter?.takeIf { it.minorUnits >= 0 }?.let { fill(o, "balance_after", "$ref.balance", it, sink) }
        return JsonValue.Obj(o)
    }

    private companion object {
        const val MAX_RECURRING = 15
    }
}
