package codes.godwill.themis.core.coach

import codes.godwill.themis.core.Money
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.chat.ChatData
import codes.godwill.themis.core.chat.ChatTools
import codes.godwill.themis.core.chat.ChatValue
import codes.godwill.themis.core.chat.FigureBook
import codes.godwill.themis.core.digest.DigestPeriod
import codes.godwill.themis.core.digest.Json
import codes.godwill.themis.core.digest.JsonValue
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.insights.Cadence
import codes.godwill.themis.core.insights.INFLOW_KINDS
import codes.godwill.themis.core.insights.RecurringStatus
import java.time.LocalDate
import java.time.YearMonth

/** Which daily run: the evening review of the day just spent, or the morning brief for the day ahead. */
enum class CoachKind(val id: String) { EVENING("evening"), MORNING("morning") }

/** Where the month's allowance came from. */
enum class AllowanceBasis {
    /** The monthly budget the owner set in Settings. */
    BUDGET,

    /** The median money out of the last complete months with data (up to [DailyCoach.TYPICAL_MONTHS]). */
    TYPICAL,

    /** Neither: no budget and no complete month yet, so there is no target. */
    NONE,
}

/**
 * The day's numbers, all worked out here (the model never computes). Amounts in minor units of
 * [currency]; every one lists the entries it comes from, so a tap opens them.
 *
 * The daily target ("aim to spend at most this a day for the rest of the month"):
 *
 *     target = (allowance - spent this month before the day - recurring payments still expected
 *               this month from the day on) / days left in the month, the day included
 *
 * floored to the cent, and never below zero: when the month is already over its allowance,
 * [overBy] holds by how much and the target is zero. Allowance is the owner's monthly budget if
 * set, else the median of the last complete months' money out ([AllowanceBasis.TYPICAL]).
 * Money out is spending plus card holds not yet settled (the chat's and the insights' rule):
 * transfers between the owner's own accounts, income, refunds and loan movements are never in it;
 * fees are left out, as in every spending total of the app.
 */
class CoachPlan(
    val kind: CoachKind,
    val day: LocalDate,
    val currency: String,
    val basis: AllowanceBasis,
    val allowance: Long?,
    /** The day itself: what was spent on it (the evening's day; the morning's yesterday). */
    val spentOnDay: Long,
    val dayKeys: List<TransactionKey>,
    val monthToDate: Long,
    val monthKeys: List<TransactionKey>,
    /** The target for [day] (worked out from before it), and for the day after (from after it). */
    val targetForDay: Long?,
    val targetNext: Long?,
    /** [spentOnDay] minus [targetForDay]: positive is over, negative under. */
    val dayVsTarget: Long?,
    val overBy: Long?,
    val upcoming: Long,
    val upcomingKeys: List<TransactionKey>,
    val daysLeft: Int,
    /**
     * A usual day before [day] ([codes.godwill.themis.core.daily.UsualDay], the daily update's rule):
     * the median of the 28 before, zero days included; null with under a week of history.
     */
    val usualDay: Long?,
    val usualKeys: List<TransactionKey>,
    /** This month to [day] against last month over the same days. */
    val lastMonthSameDays: Long,
    val lastMonthKeys: List<TransactionKey>,
    val unlabelled: Int,
    val unlabelledKeys: List<TransactionKey>,
) {
    override fun toString(): String = "CoachPlan($kind, $basis)"
}

object DailyCoach {
    const val TYPICAL_MONTHS = 3
    const val USUAL_DAYS = codes.godwill.themis.core.daily.UsualDay.DAYS

    /**
     * The plan for [kind] at [data]'s moment. The evening reviews today and aims tomorrow; the
     * morning reviews yesterday and aims today. [budgetMinor]: the owner's monthly budget, if set.
     */
    fun plan(data: ChatData, kind: CoachKind, budgetMinor: Long?): CoachPlan {
        val currency = data.currency
        val now = DigestPeriod.dateOf(data.asOfMs)
        val day = if (kind == CoachKind.EVENING) now else now.minusDays(1)
        val entries = data.detail.ledger.entries.filter { it.occurredAtMs <= data.asOfMs }
        val out = entries.filter { isOut(it) && it.amount.currency == currency }
        fun on(d: LocalDate) = out.filter { DigestPeriod.dateOf(it.occurredAtMs) == d }
        fun between(from: LocalDate, to: LocalDate) = out.filter { DigestPeriod.dateOf(it.occurredAtMs).let { d -> !d.isBefore(from) && !d.isAfter(to) } }
        fun sum(l: List<LedgerEntry>) = l.sumOf { it.amount.minorUnits }

        // The first day the history covers: a month that began before it is not a complete month.
        val historyStart = entries.minOfOrNull { DigestPeriod.dateOf(it.occurredAtMs) }
        val month = YearMonth.from(day)
        val beforeDay = between(month.atDay(1), day.minusDays(1))
        val throughDay = between(month.atDay(1), day)

        val (basis, allowance) = when {
            budgetMinor != null && budgetMinor > 0 -> AllowanceBasis.BUDGET to budgetMinor
            else -> typical(out, month, historyStart)?.let { AllowanceBasis.TYPICAL to it } ?: (AllowanceBasis.NONE to null)
        }

        val upcomingFromDay = upcoming(data, day, month)
        val upcomingAfterDay = upcoming(data, day.plusDays(1), month)
        val daysLeftFromDay = month.lengthOfMonth() - day.dayOfMonth + 1

        fun target(allow: Long?, spent: Long, upcoming: Long, days: Int): Long? =
            if (allow == null || days <= 0) null else maxOf(0L, Math.floorDiv(allow - spent - upcoming, days.toLong()))

        // A repeat payment made on the day (the rent) was due that day: it is planned for like one still
        // to come, and the day is judged on what else went.
        val repeatKeys = data.recurring?.charges.orEmpty().filter { it.status != RecurringStatus.STOPPED }.flatMap { c -> c.occurrences.lines.map { it.key } }.toSet()
        val dayList = on(day)
        val repeatOnDay = sum(dayList.filter { it.key in repeatKeys })
        val targetForDay = target(allowance, sum(beforeDay), upcomingFromDay.first + repeatOnDay, daysLeftFromDay)
        // The day after: the same month while days are left, else a fresh month with its full allowance.
        val next = day.plusDays(1)
        val targetNext = if (YearMonth.from(next) == month) {
            target(allowance, sum(throughDay), upcomingAfterDay.first, daysLeftFromDay - 1)
        } else {
            val nm = YearMonth.from(next)
            val nextAllowance = if (basis == AllowanceBasis.BUDGET) allowance else typical(out, nm, historyStart)
            target(nextAllowance, 0L, upcoming(data, next, nm).first, nm.lengthOfMonth())
        }
        val remainingAfter = allowance?.let { it - sum(throughDay) - upcomingAfterDay.first }
        val overBy = remainingAfter?.takeIf { it < 0 }?.let { -it }

        // The same usual day as the daily spending update (one shared rule), so the two never disagree.
        val usual = codes.godwill.themis.core.daily.UsualDay.of(
            codes.godwill.themis.core.engine.Ledger(entries, emptyList(), emptyList(), emptyList(), emptyList()), day, currency,
        )

        val last = month.minusMonths(1)
        val lastSame = between(last.atDay(1), last.atDay(minOf(day.dayOfMonth, last.lengthOfMonth())))

        val unlabelled = between(month.atDay(1), day).filter { data.detail.categoryOf(it) == null }

        return CoachPlan(
            kind = kind, day = day, currency = currency, basis = basis, allowance = allowance,
            spentOnDay = sum(dayList), dayKeys = dayList.map { it.key },
            monthToDate = sum(throughDay), monthKeys = throughDay.map { it.key },
            targetForDay = targetForDay, targetNext = targetNext,
            dayVsTarget = targetForDay?.let { sum(dayList) - repeatOnDay - it },
            overBy = overBy,
            upcoming = upcomingAfterDay.first, upcomingKeys = upcomingAfterDay.second,
            daysLeft = daysLeftFromDay - 1,
            usualDay = usual?.amount?.minorUnits, usualKeys = usual?.keys.orEmpty(),
            lastMonthSameDays = sum(lastSame), lastMonthKeys = lastSame.map { it.key },
            unlabelled = unlabelled.size, unlabelledKeys = unlabelled.map { it.key },
        )
    }

    private fun isOut(e: LedgerEntry) = e.treatment == Treatment.SPENDING || (e.treatment == Treatment.PENDING_HOLD && e.kind !in INFLOW_KINDS)

    /**
     * The median money out of the last complete months before [month], at most [TYPICAL_MONTHS]. A
     * month is complete when the history ([historyStart] on) covers all of it: the month the
     * messages begin in, part way through, is not one. A covered month with nothing out counts as zero.
     */
    internal fun typical(out: List<LedgerEntry>, month: YearMonth, historyStart: LocalDate?): Long? {
        if (historyStart == null) return null
        val byMonth = out.groupBy { YearMonth.from(DigestPeriod.dateOf(it.occurredAtMs)) }
        val first = YearMonth.from(historyStart).let { if (historyStart.dayOfMonth == 1) it else it.plusMonths(1) }
        val months = generateSequence(month.minusMonths(1)) { it.minusMonths(1) }.takeWhile { !it.isBefore(first) }.take(TYPICAL_MONTHS).toList()
        if (months.isEmpty()) return null
        val totals = months.map { m -> byMonth[m].orEmpty().sumOf { it.amount.minorUnits } }.sorted()
        val n = totals.size
        return if (n % 2 == 1) totals[n / 2] else (totals[n / 2 - 1] + totals[n / 2] + 1) / 2
    }

    /**
     * Recurring payments still expected in [month] from [from] on, at their typical amount: a
     * monthly one once if its next date falls there, a weekly one once for each week it falls.
     * One that seems to have stopped is not expected.
     */
    internal fun upcoming(data: ChatData, from: LocalDate, month: YearMonth): Pair<Long, List<TransactionKey>> {
        var total = 0L
        val keys = ArrayList<TransactionKey>()
        for (c in data.recurring?.charges.orEmpty()) {
            if (c.status == RecurringStatus.STOPPED || c.typical.total.currency != data.currency) continue
            var d = c.nextExpected
            val step = if (c.cadence == Cadence.WEEKLY) 7L else 0L
            // A monthly one that is late (due before [from], this month or last, not paid since) is still owed: once.
            if (step == 0L && d.isBefore(from) && !YearMonth.from(d).isBefore(month.minusMonths(1))) {
                total += c.typical.total.minorUnits
                keys += c.typical.lines.map { it.key }
                continue
            }
            while (!d.isAfter(month.atEndOfMonth())) {
                if (!d.isBefore(from) && YearMonth.from(d) == month) {
                    total += c.typical.total.minorUnits
                    keys += c.typical.lines.map { it.key }
                }
                if (step == 0L) break
                d = d.plusDays(step)
            }
        }
        return total to keys
    }

    /** The plan's figures as the model reads them, each a reference in [book]. */
    fun facts(plan: CoachPlan, book: FigureBook): JsonValue.Obj {
        fun amount(minor: Long, keys: List<TransactionKey>, label: String, unsigned: Boolean = false): JsonValue.Obj =
            book.json(book.add(ChatValue.Amount(Money(minor, plan.currency), unsigned), keys, label))
        fun count(n: Int, keys: List<TransactionKey>, label: String) = book.json(book.add(ChatValue.Count(n), keys, label))
        val dayName = ChatTools.dateText(plan.day)
        val out = linkedMapOf<String, JsonValue>(
            "run" to Json.str(if (plan.kind == CoachKind.EVENING) "evening review of today" else "morning brief: yesterday, and today ahead"),
            "day_reviewed" to book.json(book.add(ChatValue.When(dayName), emptyList(), "the day reviewed")),
            "spent_that_day" to amount(plan.spentOnDay, plan.dayKeys, "spent, $dayName"),
            "spent_this_month" to amount(plan.monthToDate, plan.monthKeys, "spent this month"),
            "usual_day" to (plan.usualDay?.let { amount(it, plan.usualKeys, "a usual day: the median of the last 28") } ?: Json.str("not yet: under a week of history")),
            "last_month_same_days" to amount(plan.lastMonthSameDays, plan.lastMonthKeys, "last month over the same days"),
            "pace" to Json.str(
                when {
                    plan.lastMonthSameDays == 0L -> "no spending last month over the same days to compare"
                    plan.monthToDate > plan.lastMonthSameDays -> "ahead of last month's pace"
                    plan.monthToDate < plan.lastMonthSameDays -> "behind last month's pace"
                    else -> "level with last month's pace"
                },
            ),
            "unlabelled_this_month" to count(plan.unlabelled, plan.unlabelledKeys, "payments without a category"),
        )
        when (plan.basis) {
            AllowanceBasis.BUDGET -> out["allowance"] = Json.obj("basis" to Json.str("the owner's monthly budget"), "amount" to amount(plan.allowance!!, emptyList(), "your monthly budget"))
            AllowanceBasis.TYPICAL -> out["allowance"] = Json.obj("basis" to Json.str("no budget set: a typical month, the median of recent complete months"), "amount" to amount(plan.allowance!!, emptyList(), "a typical month"))
            AllowanceBasis.NONE -> out["allowance"] = Json.str("no budget set and no complete month yet, so there is no daily target; suggest setting a monthly budget in Settings")
        }
        if (plan.upcoming > 0) out["recurring_still_due_this_month"] = amount(plan.upcoming, plan.upcomingKeys, "recurring payments still due this month")
        plan.targetForDay?.let { out["target_that_day"] = amount(it, emptyList(), "daily target, $dayName") }
        plan.dayVsTarget?.let { d ->
            out["that_day_vs_target"] = Json.obj(
                "direction" to Json.str(if (d > 0) "over" else if (d < 0) "under" else "on target"),
                "by" to amount(Math.abs(d), plan.dayKeys, "against the daily target", unsigned = true),
            )
        }
        plan.targetNext?.let { out["daily_target_from_next_day"] = amount(it, emptyList(), "daily target from " + ChatTools.dateText(plan.day.plusDays(1))) }
        plan.overBy?.let { out["month_over_allowance_by"] = amount(it, plan.monthKeys, "over this month's allowance", unsigned = true) }
        out["days_left_in_month_after_that_day"] = count(plan.daysLeft, emptyList(), "days left this month")
        return JsonValue.Obj(out)
    }
}
