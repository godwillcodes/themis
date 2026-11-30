package codes.godwill.themis.core.digest

import codes.godwill.themis.core.Money
import codes.godwill.themis.core.categories.CategoryId
import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.core.categories.CounterpartyId
import codes.godwill.themis.core.categories.StarterMap
import codes.godwill.themis.core.insights.AllInsights
import codes.godwill.themis.core.engine.Figure
import codes.godwill.themis.core.insights.Dimension
import codes.godwill.themis.core.insights.GroupSpending
import codes.godwill.themis.core.insights.Insight
import codes.godwill.themis.core.insights.InsightContext
import codes.godwill.themis.core.insights.InsightKind
import codes.godwill.themis.core.insights.InsightValue
import codes.godwill.themis.core.insights.Templates
import codes.godwill.themis.core.engine.ReviewReason
import java.util.Locale

/*
 * Phase 9: the AI digest, the part that decides what may leave the phone and how a reply is
 * checked. Pure: no clock, no I/O, no randomness, no logging, and no network code.
 *
 * The payload is built only from the phase 7 insights. It holds, by placeholder key:
 *  - totals, shares and month-on-month changes for the built-in categories ([CategoryTree] IDs and
 *    display names only), each change only where the insights say the window compared is covered;
 *  - fee totals, the fee share of money sent, and the change in fees where last month is covered;
 *  - counts of warnings by kind;
 *  - merchants and people only as stand-ins (M1, M2, P1...), each with a name only for a business
 *    in the public [StarterMap] or in the owner's opt-in set; people are never named;
 *  - the headline's kinds and confidence, each pointing at the keys above.
 *
 * Keys say what their value means, so the model never has to read a sign:
 *  - a plain amount (total., fees.total, hN.amount) is never negative; one that would be is left out;
 *  - a change is sent without a sign under a key that names its direction: up.X or down.X against
 *    the same days last month, above_avg.X or below_avg.X against the three-month average, and
 *    up.hN or down.hN for a headline item. A change that rounds to zero is left out.
 *
 * Nothing paid to one person is sent as an amount: a total, share or change made only of one
 * person's payments (a category that is all one relative, say) is left out, its name kept.
 * The headline never carries the amount of one payment, nor anything paid to or by a person: an
 * item about a person ([Dimension.PERSON] or a "p:" identity) or of a kind in
 * [DigestRules.SINGLE_PAYMENT_KINDS] is sent as its kind, confidence, subject and direction only,
 * and an item of a kind in [DigestRules.BARE_KINDS] as its kind and confidence only.
 *
 * Every amount is rounded to the nearest [DigestRules.ROUND_TO_SHILLINGS] shillings, and the
 * payload says so. Dates are the month and the day of the week only.
 */

/** The digest's fixed rules, named once. */
object DigestRules {
    /** Every amount sent is rounded to the nearest this many shillings, half away from zero. */
    const val ROUND_TO_SHILLINGS = 10L

    /** The same in minor units. */
    const val ROUND_TO_MINOR = ROUND_TO_SHILLINGS * 100

    /** How many of the month's biggest merchants are sent, as stand-ins. */
    const val TOP_MERCHANTS = 5

    /** A business name is sent only in this shape: clean lower-case words, short, and no run of five digits. */
    internal val SHAREABLE_NAME = Regex("[a-z][a-z0-9 ]{0,39}")
    internal val LONG_DIGIT_RUN = Regex("\\d{5,}")

    /**
     * Kinds whose amount is one payment (or one repeat of one): their headline item carries no
     * amount, so a single payment's size never leaves the phone.
     */
    val SINGLE_PAYMENT_KINDS: Set<InsightKind> = setOf(
        InsightKind.UNUSUAL_PAYMENT,
        InsightKind.FIRST_TIME_RECIPIENT,
        InsightKind.FLAGGED_INCOMING,
        InsightKind.RECURRING_NEW,
        InsightKind.RECURRING_CHANGED_PRICE,
        InsightKind.RECURRING_STOPPED,
    )

    /** Kinds sent as their kind and confidence only: an unexplained balance change is derived from balances alone. */
    val BARE_KINDS: Set<InsightKind> = setOf(InsightKind.UNEXPLAINED_BALANCE)

    /** Key prefixes of a change, by the direction they name. Every change key is one of these, a dot and its subject. */
    val RISE_PREFIXES = listOf("up", "above_avg")
    val FALL_PREFIXES = listOf("down", "below_avg")

    /** The top category fees are charged under: reported once, as fees.total, never as a category. */
    const val FEES_GROUP = "fees"

    const val SCHEMA = "themis.digest.v1"
    const val ROUNDING_NOTE = "every amount is rounded to the nearest 10 shillings"
    const val BUSINESS = "a business"
    const val PERSON = "a person"
}

/** What one placeholder stands for. Held on the phone; only its rounded or public form is sent. */
sealed interface DigestFill {
    /** An amount. [unsigned]: a change, shown without its sign, because its key and the words around it say up or down. */
    data class Amount(val money: Money, val unsigned: Boolean = false) : DigestFill {
        override fun toString(): String = "Amount(hidden)"
    }

    data class Share(val bp: Int) : DigestFill {
        override fun toString(): String = "Share(hidden)"
    }

    data class Count(val count: Int) : DigestFill {
        override fun toString(): String = "Count(hidden)"
    }

    /** A built-in category: its [CategoryTree] ID and display name, both public. */
    data class CategoryName(val id: String, val name: String) : DigestFill

    /** A merchant or person behind a stand-in. [sharedName] is the name sent, when one may be. */
    data class StandIn(val counterparty: CounterpartyId, val isPerson: Boolean, val sharedName: String?) : DigestFill {
        override fun toString(): String = "StandIn(${if (isPerson) "person" else "business"}, hidden)"
    }
}

/**
 * The digest payload. [json] is exactly what is sent. [fills] (every placeholder key the payload
 * holds, and what it stands for, unrounded) and [standIns] (stand-in to identity) never leave the
 * phone.
 */
class DigestPayload internal constructor(
    val json: JsonValue.Obj,
    val fills: Map<String, DigestFill>,
    val standIns: Map<String, CounterpartyId>,
) {
    /** The placeholder keys a reply may use. */
    val placeholders: Set<String> get() = fills.keys

    /** The compact JSON that is sent. Deterministic: the same insights give the same text. */
    fun toJson(): String = Json.render(json)

    /** The exact text for the "what will be sent" screen: the same string [toJson] sends. */
    fun preview(): String = toJson()

    override fun toString(): String = "DigestPayload(keys=${fills.size}, hidden)"

    companion object {
        /**
         * Builds the payload from the insights and the headline. [shareable] is the owner's set of
         * businesses ticked as "fine to share"; a person in it is ignored. With [nameBusinesses]
         * false no name is sent at all, not even a public brand's.
         */
        fun build(
            all: AllInsights,
            headline: List<Insight>,
            shareable: Set<CounterpartyId> = emptySet(),
            nameBusinesses: Boolean = false,
        ): DigestPayload = Builder(all, shareable, nameBusinesses).build(headline)
    }
}

/** Rounds minor units to the nearest [DigestRules.ROUND_TO_MINOR], half away from zero. */
fun roundForDigest(minorUnits: Long): Long {
    val unit = DigestRules.ROUND_TO_MINOR
    val a = Math.abs(minorUnits)
    val r = Math.multiplyExact(Math.addExact(a, unit / 2) / unit, unit)
    return if (minorUnits < 0) -r else r
}

/** "KSh" for shillings, else the currency code. */
internal fun currencyPrefix(currency: String): String = if (currency == "KES") "KSh" else currency

/** Whole units with thousands grouped by commas: 1234567 is "1,234,567". Never negative. */
internal fun grouped(whole: Long): String {
    val s = whole.toString()
    val sb = StringBuilder()
    for ((i, c) in s.withIndex()) {
        if (i > 0 && (s.length - i) % 3 == 0) sb.append(',')
        sb.append(c)
    }
    return sb.toString()
}

/** An exact amount for the phone: "KSh 1,234" or "KSh 1,234.50", with a minus sign unless [unsigned]. */
fun formatExact(m: Money, unsigned: Boolean = false): String {
    val a = Math.abs(m.minorUnits)
    val cents = a % 100
    // Built by hand, not with String.format, so no locale can change the digits.
    val body = currencyPrefix(m.currency) + " " + grouped(a / 100) + if (cents == 0L) "" else "." + cents.toString().padStart(2, '0')
    return if (m.minorUnits < 0 && !unsigned) "-$body" else body
}

/** A rounded amount as sent: "KSh 1,230"; a change carries its sign ("+KSh 120", "-KSh 120"). */
internal fun formatRounded(m: Money, signed: Boolean): String {
    val r = roundForDigest(m.minorUnits)
    val body = currencyPrefix(m.currency) + " " + grouped(Math.abs(r) / 100)
    return when {
        r < 0 -> "-$body"
        signed && r > 0 -> "+$body"
        else -> body
    }
}

/** A share in parts per ten thousand as a whole percent, rounded half up: "12%". */
internal fun formatShare(bp: Int): String = "${Math.floorDiv(bp + 50, 100)}%"

/** "java house" is "Java House". */
internal fun titleCase(words: String): String =
    words.split(' ').filter { it.isNotEmpty() }.joinToString(" ") { w -> w.replaceFirstChar { it.titlecase(Locale.ROOT) } }

private class Builder(val all: AllInsights, val shareable: Set<CounterpartyId>, val nameBusinesses: Boolean) {
    val values = LinkedHashMap<String, JsonValue>()
    val fills = LinkedHashMap<String, DigestFill>()
    val standIns = LinkedHashMap<String, CounterpartyId>()
    private val standInById = HashMap<String, String>()
    private var merchants = 0

    /** The lines of each person's payments, this month and last. */
    private val personLines: List<Set<String>> = all.whereItGoes.groups[Dimension.PERSON].orEmpty()
        .filter { it.group != null }
        .map { g -> (g.current.lines + g.previous.lines).map { it.key.value }.toSet() }
    private var people = 0
    val currency = all.currency

    fun put(key: String, public: String, fill: DigestFill) {
        if (key in fills) return
        values[key] = Json.str(public)
        fills[key] = fill
    }

    /** A plain amount: left out when negative, so no plain amount is ever read as a fall. */
    fun amount(key: String, m: Money) {
        if (m.minorUnits >= 0) put(key, formatRounded(m, signed = false), DigestFill.Amount(m))
    }

    /**
     * A change of [subject], sent without its sign under the key of its direction ([rise] or
     * [fall], a dot, then [subject]). Left out when it rounds to zero. Returns the key.
     */
    fun change(subject: String, m: Money, rise: String = "up", fall: String = "down"): String? {
        val r = roundForDigest(m.minorUnits)
        if (r == 0L) return null
        val key = (if (r > 0) rise else fall) + "." + subject
        put(key, formatRounded(Money(Math.abs(r), m.currency), signed = false), DigestFill.Amount(m, unsigned = true))
        return key
    }

    fun share(key: String, bp: Int) {
        if (bp >= 0) put(key, formatShare(bp), DigestFill.Share(bp))
    }
    fun count(key: String, n: Int) {
        if (n > 0) put(key, n.toString(), DigestFill.Count(n))
    }

    /** The placeholder of a built-in category, or null for anything that is not a [CategoryTree] ID. */
    fun category(id: String): String? {
        val group = CategoryTree.groups.firstOrNull { it.id.value == id }
        val name = group?.name ?: runCatching { CategoryId(id) }.getOrNull()?.let { CategoryTree.byId(it)?.name } ?: return null
        val key = "cat.$id"
        put(key, name, DigestFill.CategoryName(id, name))
        return key
    }

    /** The stand-in of a merchant or person identity, made on first use: M1, M2... and P1, P2... */
    fun standIn(dimension: Dimension, id: String): String {
        val isPerson = dimension == Dimension.PERSON || id.startsWith("p:")
        // Keyed by kind as well, so an identity reported once as a person never takes a business's named stand-in.
        val seen = (if (isPerson) "person " else "business ") + id
        standInById[seen]?.let { return it }
        val key = if (isPerson) "P${++people}" else "M${++merchants}"
        val cp = CounterpartyId(id)
        val name = if (isPerson) null else businessName(cp)
        standInById[seen] = key
        standIns[key] = cp
        put(key, name ?: if (isPerson) DigestRules.PERSON else DigestRules.BUSINESS, DigestFill.StandIn(cp, isPerson, name))
        return key
    }

    /** The name a business may be sent under, or null. Never a person's. */
    fun businessName(cp: CounterpartyId): String? {
        if (!nameBusinesses || !cp.value.startsWith("m:")) return null
        val identity = cp.value.removePrefix("m:")
        val allowed = StarterMap.brand(identity) != null || cp in shareable
        if (!allowed) return null
        if (!DigestRules.SHAREABLE_NAME.matches(identity) || DigestRules.LONG_DIGIT_RUN.containsMatchIn(identity)) return null
        return titleCase(identity)
    }

    fun build(headline: List<Insight>): DigestPayload {
        val w = all.whereItGoes
        val covered = all.changes.previousCovered

        if (!ofOnePerson(w.total)) amount("total.spending", w.total.total)
        if (covered && !ofOnePerson(w.total, w.previousTotal)) change("spending", w.total.total - w.previousTotal.total)

        val tops = w.groups[Dimension.TOP_CATEGORY].orEmpty()
        for (g in CategoryTree.groups) {
            if (g.id.value == DigestRules.FEES_GROUP) continue
            val s = tops.firstOrNull { it.group == g.id.value } ?: continue
            if (s.current.total.minorUnits == 0L && s.previous.total.minorUnits == 0L) continue
            val id = g.id.value
            category(id)
            groupFigures(id, s)
        }
        tops.firstOrNull { it.group == null }?.let { s -> groupFigures("uncategorised", s) }
        val own = tops.filter { s -> s.group != null && CategoryTree.groups.none { it.id.value == s.group } }
        if (own.isNotEmpty() && !ofOnePerson(*own.map { it.current }.toTypedArray())) {
            amount("total.own_categories", own.fold(Money(0, currency)) { a, s -> a + s.current.total })
        }

        if (all.changes.baselineMonths == 3) {
            for (mv in all.changes.vsAverage[Dimension.TOP_CATEGORY].orEmpty()) {
                val delta = mv.changeVsAverage ?: continue
                if (category(mv.group) == null || ofOnePerson(mv.current, mv.baseline)) continue
                change(mv.group, delta, rise = "above_avg", fall = "below_avg")
            }
        }

        val f = all.movingMoneyCost
        amount("fees.total", f.fees.total)
        if (f.sent.lines.isNotEmpty()) share("share.fees", f.feeShareBp)
        if (f.previousCovered) change("fees", f.fees.total - f.previousFees.total)

        val comp = all.completeness
        for (reason in ReviewReason.values()) count("count.review.${reason.name.lowercase()}", comp.reviewWaiting[reason] ?: 0)
        count("count.balance_gaps", comp.accounts.sumOf { it.gaps })
        val s = all.standsOut
        count("count.unusual_payments", s.unusual.size)
        count("count.first_time_recipients", s.firstTime.size)
        count("count.failed_runs", s.failed.runs.size)
        count("count.flagged_incoming", s.flaggedIncoming.size)
        count("count.same_day_sends", f.smallSends.size)

        // A person reported among merchants is never one of them: no total or change is sent for a person.
        val shops = w.groups[Dimension.MERCHANT].orEmpty().filter { it.group != null && !it.group.startsWith("p:") && it.current.total.minorUnits > 0 }
        for (m in shops.take(DigestRules.TOP_MERCHANTS)) {
            val key = standIn(Dimension.MERCHANT, m.group!!)
            amount("total.$key", m.current.total)
            if (covered) change(key, m.change)
        }

        val items = ArrayList<JsonValue>()
        for ((i, ins) in headline.withIndex()) {
            val item = linkedMapOf<String, JsonValue>(
                "kind" to Json.str(ins.kind.name.lowercase()),
                "confidence" to Json.str(ins.basis.confidence.name.lowercase()),
            )
            if (ins.kind in DigestRules.BARE_KINDS) {
                items += JsonValue.Obj(item)
                continue
            }
            val sub = ins.values["subject"] as? InsightValue.Subject
            if (sub != null) {
                val key = when (sub.dimension) {
                    Dimension.TOP_CATEGORY, Dimension.LEAF_CATEGORY -> category(sub.id)
                    Dimension.MERCHANT, Dimension.PERSON -> standIn(sub.dimension, sub.id)
                }
                if (key != null) item["subject"] = Json.str(key)
            }
            val dir = direction(ins)
            dir?.let { item["direction"] = Json.str(it) }
            val aboutPerson = sub != null && (sub.dimension == Dimension.PERSON || sub.id.startsWith("p:"))
            if (!aboutPerson && ins.kind !in DigestRules.SINGLE_PAYMENT_KINDS) {
                principal(ins)?.takeIf { (_, _, figures) -> !ofOnePerson(*figures.toTypedArray()) }?.let { (m, isChange) ->
                    val h = "h${i + 1}"
                    if (isChange) {
                        // Held as its size; the direction is the observation's own, else the sign's.
                        val size = Math.abs(m.minorUnits)
                        val signed = when (dir) {
                            "up" -> size
                            "down" -> -size
                            else -> m.minorUnits
                        }
                        change(h, Money(signed, m.currency))?.let { item["change"] = Json.str(it) }
                    } else if (m.minorUnits >= 0) {
                        amount("$h.amount", m)
                        item["amount"] = Json.str("$h.amount")
                    }
                }
            }
            items += JsonValue.Obj(item)
        }

        val json = Json.obj(
            "schema" to Json.str(DigestRules.SCHEMA),
            "currency" to Json.str(currency),
            "rounding" to Json.str(DigestRules.ROUNDING_NOTE),
            "month" to Json.str(all.month.toString()),
            "weekday" to Json.str(InsightContext.date(all.asOfMs).dayOfWeek.name.lowercase()),
            "history_days" to Json.num(all.daysOfHistory.toLong()),
            "values" to JsonValue.Obj(values),
            "headline" to JsonValue.Arr(items),
        )
        return DigestPayload(json, fills, standIns)
    }

    /**
     * The one amount an observation is about, and whether it is a change: its change (a derived
     * difference, sent under the key of its direction), else its amount, fees, typical or latest
     * figure. Null when it has none in the digest's currency.
     */
    fun principal(ins: Insight): Triple<Money, Boolean, List<Figure>>? {
        for (name in PRINCIPAL) {
            val (m, figures) = when (val v = ins.values[name]) {
                is InsightValue.Amount -> v.figure.total to listOf(v.figure)
                is InsightValue.Derived -> v.amount to v.from
                else -> null
            } ?: continue
            if (m.currency != currency) return null
            return Triple(m, name == "change", figures)
        }
        return null
    }

    /** A group's total, share and change, each left out when it is made only of one person's payments. */
    fun groupFigures(subject: String, s: GroupSpending) {
        if (!ofOnePerson(s.current)) {
            amount("total.$subject", s.current.total)
            share("share.$subject", s.shareBp)
        }
        if (all.changes.previousCovered && !ofOnePerson(s.current, s.previous)) change(subject, s.change)
    }

    /**
     * True when every line of [figures] (at least one) is a payment to the same person: such a
     * total is that person's amount, and nothing paid to a person leaves the phone.
     */
    fun ofOnePerson(vararg figures: Figure): Boolean {
        val keys = figures.flatMap { f -> f.lines.map { it.key.value } }.toSet()
        return keys.isNotEmpty() && personLines.any { it.containsAll(keys) }
    }

    /** "up" or "down" for an observation of a change, whose amount is held without its sign. */
    fun direction(ins: Insight): String? = when (ins.template) {
        Templates.MOVER_UP, Templates.AVERAGE_ABOVE, Templates.TREND_UP -> "up"
        Templates.MOVER_DOWN, Templates.AVERAGE_BELOW, Templates.TREND_DOWN -> "down"
        else -> null
    }

    companion object {
        val PRINCIPAL = listOf("change", "amount", "fees", "typical", "latest")
    }
}
