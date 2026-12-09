package codes.godwill.themis.core.chat

import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.core.digest.DigestPeriod
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.insights.INFLOW_KINDS
import java.time.YearMonth

/** A suggested first question, built from the owner's own data. The app words it; [arg] is a name or a month. */
data class StarterSeed(val kind: Kind, val arg: String? = null) {
    enum class Kind {
        /** "What went on {category} this month?": the biggest category group so far this month. */
        TOP_CATEGORY_THIS_MONTH,

        /** "Why was {month} pricier than the month before?": last month's money out was higher. */
        WHY_PRICIER,

        /** "How did {month} compare with the month before?": last month's was lower or the same. */
        COMPARE_LAST_MONTH,

        /** "Who did I send the most to in {month}?" (full detail; people in that month). */
        TOP_PERSON,

        /** "What were my biggest payments this week?" (full detail). */
        BIGGEST_THIS_WEEK,

        /** "What do I pay for every month?" (full detail; recurring payments found). */
        RECURRING,

        /** "How's my {account} balance looking?" (full detail; the account prints balances). */
        BALANCE,

        /** "Where did my money go this month?": always there. */
        WHERE_THIS_MONTH,

        /** "Label all my {Uber} rides" (full detail; ride-hailing payments not yet labelled as rides). */
        LABEL_RIDES,

        /** "Who paid me this year?" (full detail; money came in this year). */
        WHO_PAID_ME,

        /** "Where did my money go in {month}?" (full detail; last month had spending). */
        WHERE_LAST_MONTH,

        /** "Label my payments that have no category" (full detail; this month has some). */
        LABEL_UNLABELLED,
    }

    override fun toString(): String = "StarterSeed($kind, hidden)"
}

/**
 * The starter questions, worked out in code from the ledger. Every one is answerable with the
 * tools [scope] offers, and none is offered that would come back empty: a starter about people,
 * payments, recurring charges or balances needs full detail and data of that kind. At most [MAX].
 */
object ChatStarters {
    const val MAX = 4

    /** Ride-hailing brands as printed on Kenyan statements, for the "label my rides" starter. */
    val RIDE_BRANDS = listOf("Uber", "Bolt")

    fun of(data: ChatData, scope: DigestScope): List<StarterSeed> {
        val full = scope == DigestScope.FULL_DETAIL
        val today = DigestPeriod.dateOf(data.asOfMs)
        val month = YearMonth.from(today)
        val last = month.minusMonths(1)
        val entries = data.detail.ledger.entries.filter { it.occurredAtMs <= data.asOfMs }
        fun inMonth(e: LedgerEntry, m: YearMonth) = YearMonth.from(DigestPeriod.dateOf(e.occurredAtMs)) == m
        fun out(e: LedgerEntry) = (e.treatment == Treatment.SPENDING || (e.treatment == Treatment.PENDING_HOLD && e.kind !in INFLOW_KINDS)) &&
            e.amount.currency == data.currency
        fun outIn(m: YearMonth) = entries.filter { inMonth(it, m) && out(it) }.sumOf { it.amount.minorUnits }

        val seeds = ArrayList<StarterSeed>()
        // In full detail the chat can change things: the first starters show that.
        if (full) {
            val rides = entries.filter { out(it) && data.detail.categoryOf(it) != ChatTools.RIDE_HAILING }
                .mapNotNull { e -> e.counterpartyName?.let { n -> RIDE_BRANDS.firstOrNull { n.contains(it, ignoreCase = true) } } }
            rides.groupingBy { it }.eachCount().maxByOrNull { it.value }?.let { seeds += StarterSeed(StarterSeed.Kind.LABEL_RIDES, it.key) }
            if (rides.isEmpty() && entries.any { inMonth(it, month) && out(it) && data.detail.categoryOf(it) == null }) {
                seeds += StarterSeed(StarterSeed.Kind.LABEL_UNLABELLED)
            }
            val yearStart = DigestPeriod.startMs(today.withDayOfYear(1))
            if (entries.any { it.occurredAtMs >= yearStart && it.treatment == Treatment.INCOME }) seeds += StarterSeed(StarterSeed.Kind.WHO_PAID_ME)
            if (outIn(last) > 0) seeds += StarterSeed(StarterSeed.Kind.WHERE_LAST_MONTH, ChatTools.monthText(last).substringBefore(' '))
        }
        // The biggest built-in category group this month, by name.
        val byGroup = entries.filter { inMonth(it, month) && out(it) }.groupBy { e ->
            data.detail.categoryOf(e)?.let { data.detail.categoryNames.naming(it) }?.takeIf { n -> CategoryTree.groups.any { it.id.value == n.groupId } }?.groupName
        }.filterKeys { it != null }
        byGroup.maxByOrNull { (_, l) -> l.sumOf { it.amount.minorUnits } }?.key?.let { seeds += StarterSeed(StarterSeed.Kind.TOP_CATEGORY_THIS_MONTH, it) }

        val lastOut = outIn(last)
        val beforeOut = outIn(last.minusMonths(1))
        val lastName = ChatTools.monthText(last).substringBefore(' ')
        if (lastOut > 0 && beforeOut > 0) {
            seeds += StarterSeed(if (lastOut > beforeOut) StarterSeed.Kind.WHY_PRICIER else StarterSeed.Kind.COMPARE_LAST_MONTH, lastName)
        }
        if (full) {
            val sentToPeople = entries.any { inMonth(it, last) && out(it) && codes.godwill.themis.core.categories.CounterpartyId.of(it)?.kind == codes.godwill.themis.core.categories.CounterpartyKind.PERSON }
            if (sentToPeople) seeds += StarterSeed(StarterSeed.Kind.TOP_PERSON, lastName)
            if (data.recurring?.charges?.isNotEmpty() == true) seeds += StarterSeed(StarterSeed.Kind.RECURRING)
            val weekStart = DigestPeriod.startMs(today.minusDays((today.dayOfWeek.value - 1).toLong()))
            if (entries.count { it.occurredAtMs >= weekStart && out(it) } >= 2) seeds += StarterSeed(StarterSeed.Kind.BIGGEST_THIS_WEEK)
            entries.filter { it.balanceAfter?.currency == data.currency }.maxByOrNull { it.occurredAtMs }?.let { seeds += StarterSeed(StarterSeed.Kind.BALANCE, codes.godwill.themis.core.digest.accountName(it.account)) }
        }
        seeds += StarterSeed(StarterSeed.Kind.WHERE_THIS_MONTH)
        return seeds.distinctBy { it.kind }.take(MAX)
    }
}
