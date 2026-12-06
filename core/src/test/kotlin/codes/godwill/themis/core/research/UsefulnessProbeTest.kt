package codes.godwill.themis.core.research

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.KeyMaker
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.Outcome
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.PrivateCorpus
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.RawMessage
import codes.godwill.themis.core.categories.CategoryMemory
import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.core.categories.CounterpartyId
import codes.godwill.themis.core.categories.CounterpartyKind
import codes.godwill.themis.core.categories.PromptHistory
import codes.godwill.themis.core.categories.categorise
import codes.godwill.themis.core.categories.prompts
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEngine
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.OwnIdentity
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.parsers.Parsers
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.test.Test

/**
 * Research probes: which "make it more useful" ideas does the owner's real data support?
 *
 * Skipped wherever the private settings file is absent. Each probe prints lines of the form
 * `useful probe: <name>=<count>` and nothing else. Names are fixed strings built in this file from
 * enum names, template names and fixed bucket labels; [emit] refuses any other shape. Every value is
 * a count of messages, entries, people or days (or a whole-number percentage of such counts). Never
 * an amount, a share of value, a name, a number, a date, a body or any parsed value. Each probe runs
 * through [PrivateCorpus.check], which strips detail from any failure. Nothing is pinned or written.
 *
 * Message bodies are read in memory in two probes only (keyword classes over Unknown and Ignored
 * messages, and identical-body repeats of Absa alerts); what leaves is a count per fixed label.
 * Sensitive messages (one-time codes) are never read.
 */
class UsefulnessProbeTest {

    private class Corpus(
        val messages: List<RawMessage>,
        val classified: List<Pair<RawMessage, codes.godwill.themis.core.Classifier.Classified>>,
        val events: List<ParsedEvent>,
        val ledger: Ledger,
        val ownDigits: String?,
    )

    private fun corpus(): Corpus? {
        val settings = PrivateCorpus.settings() ?: return null
        lateinit var c: Corpus
        PrivateCorpus.check("probe: the corpus loads") {
            val classifier = Parsers.classifier(KeyMaker(settings.keySecret))
            val messages = PrivateCorpus.load(settings)
            val classified = messages.mapNotNull { m -> classifier.classify(m)?.let { m to it } }
            val events = classified.mapNotNull { (it.second.outcome as? Outcome.Event)?.event }
            val own = OwnIdentity(
                airtelNumber = settings.text("own.airtel.number"),
                absaEnding = settings.text("own.absa.account.ending"),
                names = settings.text("own.names")?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty(),
            )
            val ownDigits = own.airtelNumber?.filter { it.isDigit() }?.takeLast(9)?.takeIf { it.length == 9 }
            c = Corpus(messages, classified, events, LedgerEngine().build(events, own), ownDigits)
        }
        return c
    }

    private fun load(): Corpus {
        val c = corpus()
        assumeTrue(c != null, "No private settings on this machine.")
        return c!!
    }

    // ------------------------------------------------------------------ helpers

    /** Prints one count. The name must be a fixed label; anything else is refused. */
    private fun emit(name: String, count: Int) {
        require(NAME.matches(name)) { "Probe names are fixed labels." }
        println("useful probe: $name=$count")
    }

    private fun pct(part: Int, whole: Int): Int = if (whole == 0) 0 else (part * 100 + whole / 2) / whole

    private fun date(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(NAIROBI).toLocalDate()

    private fun hour(ms: Long): Int = Instant.ofEpochMilli(ms).atZone(NAIROBI).hour

    private val outKinds = setOf(
        EventKind.SEND_TO_PERSON, EventKind.PAYMENT, EventKind.BUNDLE_PURCHASE, EventKind.AIRTIME_TOP_UP,
        EventKind.CARD_DEBIT, EventKind.ACCOUNT_DEBIT,
    )

    private fun lower(e: Enum<*>) = e.name.lowercase()

    /** Fixed label for a sender the classifier accepted; anything unexpected becomes "other". */
    private fun senderLabel(normalised: String): String = when (normalised) {
        in KNOWN_SENDERS -> normalised.replace(Regex("[^a-z0-9]"), "_").take(20)
        else -> "other"
    }

    private fun within(a: Long, b: Long, pct: Int): Boolean = abs(a - b) * 100 <= maxOf(a, b) * pct

    // ------------------------------------------------------------------ probes

    /** P1. What the parsers turn away, by template and reason. Template names and error types only. */
    @Test
    fun `p1 unread and ignored messages by template and reason`() {
        val c = load()
        PrivateCorpus.check("p1") {
            val counts = sortedMapOf<String, Int>()
            for ((_, cl) in c.classified) {
                val s = senderLabel(cl.sender)
                val label = when (val o = cl.outcome) {
                    is Outcome.Event -> "p1.event.$s"
                    is Outcome.Ignored -> "p1.ignored.${o.template.value}"
                    is Outcome.Sensitive -> "p1.sensitive.$s"
                    is Outcome.Unknown -> "p1.unknown.$s.${o.failure?.template?.value ?: "none"}.${o.failure?.errorType?.lowercase() ?: "nomatch"}"
                }
                counts.merge(label, 1, Int::plus)
            }
            counts.forEach { (k, v) -> emit(k, v) }
        }
    }

    /**
     * P2. Keyword classes over messages the parsers did not turn into money (Unknown and Ignored only;
     * Sensitive messages are never read). Tells which missing templates matter: withdrawals, loans,
     * salary, reversals, charges. Prints a count per sender label, outcome and fixed keyword class.
     */
    @Test
    fun `p2 keyword classes in messages not read as money`() {
        val c = load()
        PrivateCorpus.check("p2") {
            val counts = sortedMapOf<String, Int>()
            for ((m, cl) in c.classified) {
                val outcome = when (cl.outcome) {
                    is Outcome.Unknown -> "unknown"
                    is Outcome.Ignored -> "ignored"
                    else -> continue
                }
                val s = senderLabel(cl.sender)
                for ((label, pattern) in KEYWORD_CLASSES) {
                    if (pattern.containsMatchIn(m.body)) counts.merge("p2.$s.$outcome.$label", 1, Int::plus)
                }
            }
            // Other Airtel-branded alphanumeric senders (loans may come from one). Name never printed.
            val airtelish = c.messages.filter { m ->
                m.direction == codes.godwill.themis.core.Direction.INBOUND &&
                    m.normalisedSender.none { it.isDigit() } &&
                    m.normalisedSender.contains("airtel") && m.normalisedSender !in KNOWN_SENDERS
            }
            counts["p2.other_airtel_senders.messages"] = airtelish.size
            for ((label, pattern) in KEYWORD_CLASSES) {
                val n = airtelish.count { pattern.containsMatchIn(it.body) }
                if (n > 0) counts["p2.other_airtel_senders.$label"] = n
            }
            counts.forEach { (k, v) -> emit(k, v) }
        }
    }

    /** P3. Reversals and refunds: linked, guessed or alone; and the Airtel reversal receipts turned away (see P1 NotIncome). */
    @Test
    fun `p3 reversals and refunds`() {
        val c = load()
        PrivateCorpus.check("p3") {
            val refundKinds = setOf(EventKind.REVERSAL, EventKind.MERCHANT_REFUND)
            val counts = sortedMapOf<String, Int>()
            for (e in c.ledger.entries.filter { it.kind in refundKinds }) {
                val link = when {
                    e.refundOf == null -> "unlinked"
                    e.refundLinkConfirmed -> "confirmed"
                    else -> "guessed"
                }
                counts.merge("p3.${lower(e.account)}.${lower(e.kind)}.${lower(e.treatment)}.$link", 1, Int::plus)
            }
            // A reversal with an outgoing entry of the same amount in the 3 days before it (any account).
            val outs = c.ledger.entries.filter { it.kind in outKinds }
            counts["p3.reversal_with_same_amount_debit_within_3d"] = c.ledger.entries.filter { it.kind == EventKind.REVERSAL }.count { r ->
                outs.any { o -> o.amount == r.amount && o.occurredAtMs <= r.occurredAtMs && r.occurredAtMs - o.occurredAtMs <= 3 * DAY }
            }
            counts["p3.reversal_with_same_amount_plus_fee_debit_within_3d"] = c.ledger.entries.filter { it.kind == EventKind.REVERSAL }.count { r ->
                outs.any { o -> o.fee != null && o.amount.currency == r.amount.currency && o.fee.currency == r.amount.currency && o.amount + o.fee == r.amount &&
                    o.occurredAtMs <= r.occurredAtMs && r.occurredAtMs - o.occurredAtMs <= 3 * DAY }
            }
            counts.forEach { (k, v) -> emit(k, v) }
        }
    }

    /** P4. Failed then retried: a failed attempt followed by a successful Airtel money-out entry soon after. */
    @Test
    fun `p4 failed attempts followed by a success`() {
        val c = load()
        PrivateCorpus.check("p4") {
            val failed = c.classified.filter { (_, cl) ->
                val o = cl.outcome
                o is Outcome.Ignored && (o.template.value == "airtel.failed" || o.template.value == "airtel.wrong_pin")
            }.map { (m, cl) -> (cl.outcome as Outcome.Ignored).template.value to (m.sentAtMs ?: m.receivedAtMs) }
            val outs = c.ledger.entries.filter { it.account == Provider.AIRTEL_MONEY && it.kind in outKinds }.map { it.occurredAtMs }
            emit("p4.failed_attempts", failed.size)
            for (minutes in listOf(2, 10, 30, 120)) {
                val n = failed.count { (_, at) -> outs.any { it >= at - 60_000 && it - at <= minutes * 60_000L } }
                emit("p4.followed_by_success_within_${minutes}m", n)
            }
            // Failed attempts on days with no successful Airtel money-out at all.
            val outDays = outs.map { date(it) }.toSet()
            emit("p4.failed_on_days_without_success", failed.count { (_, at) -> date(at) !in outDays })
        }
    }

    /**
     * P5. Possible duplicate alerts. Absa alerts carry no ID, so a resent SMS would count twice.
     * Counts Absa entries with an earlier entry of the same kind and amount within a window, and
     * word-for-word repeated Absa money messages by how far apart they arrived.
     */
    @Test
    fun `p5 possible duplicate absa alerts`() {
        val c = load()
        PrivateCorpus.check("p5") {
            val absa = c.ledger.entries.filter { it.account == Provider.ABSA }.sortedBy { it.occurredAtMs }
            emit("p5.absa_entries", absa.size)
            for ((label, ms) in listOf("1m" to 60_000L, "5m" to 300_000L, "60m" to 3_600_000L, "24h" to DAY)) {
                val n = absa.withIndex().count { (i, e) ->
                    absa.subList(0, i).any { p -> p.kind == e.kind && p.amount == e.amount && e.occurredAtMs - p.occurredAtMs <= ms }
                }
                emit("p5.absa_same_kind_amount_within_$label", n)
            }
            // Identical bodies among Absa messages that became events, by time apart (received time).
            val absaEventMsgs = c.classified.filter { (_, cl) -> cl.outcome is Outcome.Event && (cl.outcome as Outcome.Event).event.provider == Provider.ABSA }
                .map { it.first }
            val buckets = sortedMapOf<String, Int>()
            absaEventMsgs.groupBy { it.body }.values.filter { it.size > 1 }.forEach { group ->
                val times = group.map { it.receivedAtMs }.sorted()
                for (i in 1 until times.size) {
                    val gap = times[i] - times[i - 1]
                    val b = when {
                        gap <= 10_000 -> "le10s"
                        gap <= 120_000 -> "le2m"
                        gap <= 3_600_000 -> "le1h"
                        gap <= DAY -> "le1d"
                        else -> "gt1d"
                    }
                    buckets.merge("p5.identical_body_repeat.$b", 1, Int::plus)
                }
            }
            buckets.forEach { (k, v) -> emit(k, v) }
            // Same for exact sent-time equality: a resent SMS often keeps the original sent time.
            emit("p5.identical_body_and_sent_time", absaEventMsgs.groupBy { it.body to it.sentAtMs }.values.sumOf { maxOf(0, it.size - 1) })
        }
    }

    /** P6. Airtime and bundles: for the owner's own line or for someone else. */
    @Test
    fun `p6 airtime for self or others`() {
        val c = load()
        PrivateCorpus.check("p6") {
            val airtime = c.ledger.entries.filter { it.kind == EventKind.AIRTIME_TOP_UP }
            emit("p6.airtime_entries", airtime.size)
            emit("p6.own_number_known", if (c.ownDigits != null) 1 else 0)
            emit("p6.airtime_own_line", airtime.count { e -> c.ownDigits != null && e.counterpartyNumber?.filter { it.isDigit() }?.takeLast(9) == c.ownDigits })
            emit("p6.airtime_other_line", airtime.count { e ->
                val d = e.counterpartyNumber?.filter { it.isDigit() }?.takeLast(9)
                c.ownDigits != null && d != null && d != c.ownDigits
            })
            emit("p6.airtime_no_number", airtime.count { it.counterpartyNumber.isNullOrBlank() })
            emit("p6.airtime_other_distinct_lines", airtime.mapNotNull { e ->
                e.counterpartyNumber?.filter { it.isDigit() }?.takeLast(9)?.takeIf { it != c.ownDigits }
            }.distinct().size)
            emit("p6.bundle_entries", c.ledger.entries.count { it.kind == EventKind.BUNDLE_PURCHASE })
        }
    }

    /**
     * P7. What carries a fee. Sends and payments split by whether they went across to M-PESA (a
     * second ID is printed) or stayed on Airtel Money, and whether a fee above zero was printed.
     */
    @Test
    fun `p7 fees by route`() {
        val c = load()
        PrivateCorpus.check("p7") {
            val counts = sortedMapOf<String, Int>()
            for (e in c.events.filter { it.provider == Provider.AIRTEL_MONEY && it.kind in outKinds }) {
                val route = if (e.secondaryId != null) "to_mpesa" else "on_airtel"
                val fee = if ((e.fee?.minorUnits ?: 0L) > 0) "fee" else "free"
                counts.merge("p7.${e.template.value}.$route.$fee", 1, Int::plus)
            }
            // PesaLink evidence joined to an Absa debit: sends from the bank that could replace wallet sends.
            counts["p7.absa_debits_with_pesalink_evidence"] = c.ledger.entries.count { e ->
                e.account == Provider.ABSA && e.kind == EventKind.ACCOUNT_DEBIT && e.messageKeys.size > 1
            }
            counts["p7.absa_debits_alone"] = c.ledger.entries.count { e ->
                e.account == Provider.ABSA && e.kind == EventKind.ACCOUNT_DEBIT && e.messageKeys.size == 1
            }
            counts["p7.absa_debits_without_counterparty"] = c.ledger.entries.count { e ->
                e.account == Provider.ABSA && e.kind == EventKind.ACCOUNT_DEBIT && e.counterpartyName.isNullOrBlank() && e.treatment == Treatment.SPENDING
            }
            // Same-day repeat sends to one person (each with its own fee): days and sends.
            val sends = c.ledger.entries.filter { it.kind == EventKind.SEND_TO_PERSON && it.treatment == Treatment.SPENDING }
            val sameDay = sends.groupBy { (CounterpartyId.of(it)?.value ?: "") to date(it.occurredAtMs) }.filter { it.key.first.isNotEmpty() && it.value.size > 1 }
            counts["p7.same_day_multi_send_groups"] = sameDay.size
            counts["p7.same_day_multi_send_entries"] = sameDay.values.sumOf { it.size }
            counts.forEach { (k, v) -> emit(k, v) }
        }
    }

    /**
     * P8. Money in: salary-like and payday patterns. Counts of income entries by account and kind,
     * and of income streams that repeat about monthly at a steady amount. No amount, no date.
     */
    @Test
    fun `p8 income and payday`() {
        val c = load()
        PrivateCorpus.check("p8") {
            val income = c.ledger.entries.filter { it.treatment == Treatment.INCOME && it.amount.currency == "KES" }
            val counts = sortedMapOf<String, Int>()
            income.groupingBy { "p8.income.${lower(it.account)}.${lower(it.kind)}" }.eachCount().forEach { (k, v) -> counts[k] = v }
            counts["p8.income_total"] = income.size
            counts["p8.income_from_people"] = income.count { CounterpartyId.of(it)?.kind == CounterpartyKind.PERSON }
            counts["p8.income_unnamed"] = income.count { CounterpartyId.of(it) == null }
            // How dominant the largest money-in is: entries at least half of the largest, and at least a quarter.
            val max = income.maxOfOrNull { it.amount.minorUnits } ?: 0L
            counts["p8.income_ge_half_of_largest"] = income.count { max > 0 && it.amount.minorUnits * 2 >= max }
            counts["p8.income_ge_quarter_of_largest"] = income.count { max > 0 && it.amount.minorUnits * 4 >= max }
            // Those large ones, by position in the month (fixed buckets, no dates).
            income.filter { max > 0 && it.amount.minorUnits * 2 >= max }.forEach { e ->
                val d = date(e.occurredAtMs)
                val b = when {
                    d.dayOfMonth >= d.lengthOfMonth() - 6 -> "last7days"
                    d.dayOfMonth <= 5 -> "first5days"
                    else -> "midmonth"
                }
                counts.merge("p8.large_income_position.$b", 1, Int::plus)
                counts.merge("p8.large_income_kind.${lower(e.account)}.${lower(e.kind)}", 1, Int::plus)
            }
            // Pairs of money-in of the same account and kind, 25 to 35 days apart, amounts within 10%.
            val monthlyPairs = income.withIndex().count { (i, a) ->
                income.drop(i + 1).any { b ->
                    b.account == a.account && b.kind == a.kind &&
                        ChronoUnit.DAYS.between(date(a.occurredAtMs), date(b.occurredAtMs)) in 25..35 &&
                        within(a.amount.minorUnits, b.amount.minorUnits, 10)
                }
            }
            counts["p8.monthly_like_income_pairs"] = monthlyPairs
            // Absa credits that are not transfers from the owner's own wallet.
            counts["p8.absa_credits_income"] = c.ledger.entries.count { it.account == Provider.ABSA && it.kind == EventKind.ACCOUNT_CREDIT && it.treatment == Treatment.INCOME }
            counts["p8.absa_credits_transfer"] = c.ledger.entries.count { it.account == Provider.ABSA && it.kind == EventKind.ACCOUNT_CREDIT && it.treatment in setOf(Treatment.TRANSFER, Treatment.PROBABLE_TRANSFER) }
            counts.forEach { (k, v) -> emit(k, v) }
        }
    }

    /** P9. Time edge cases: late delivery, after-midnight messages, month boundaries, approximate times. */
    @Test
    fun `p9 time edges`() {
        val c = load()
        PrivateCorpus.check("p9") {
            val counts = sortedMapOf<String, Int>()
            for (e in c.events) {
                val p = lower(e.provider)
                val received = date(e.receivedAtMs)
                val printed = e.printedTime?.toLocalDate()
                if (printed != null) {
                    if (printed != received) counts.merge("p9.$p.printed_day_differs_from_received", 1, Int::plus)
                    if (YearMonth.from(printed) != YearMonth.from(received)) counts.merge("p9.$p.printed_month_differs_from_received", 1, Int::plus)
                }
                val sent = e.sentAtMs
                if (sent != null) {
                    val delay = e.receivedAtMs - sent
                    val b = when {
                        delay < 0 -> "negative"
                        delay <= 60_000 -> "le1m"
                        delay <= 600_000 -> "le10m"
                        delay <= 3_600_000 -> "le1h"
                        else -> "gt1h"
                    }
                    counts.merge("p9.$p.delivery_delay.$b", 1, Int::plus)
                    if (YearMonth.from(date(sent)) != YearMonth.from(received)) counts.merge("p9.$p.sent_month_differs_from_received", 1, Int::plus)
                } else {
                    counts.merge("p9.$p.no_sent_time", 1, Int::plus)
                }
            }
            // Spending between midnight and 04:59, by whether the time is exact.
            val spend = c.ledger.entries.filter { it.treatment == Treatment.SPENDING }
            counts["p9.spending_00_to_05_exact"] = spend.count { !it.timeIsApproximate && hour(it.occurredAtMs) < 5 }
            counts["p9.spending_00_to_05_approx"] = spend.count { it.timeIsApproximate && hour(it.occurredAtMs) < 5 }
            counts["p9.spending_total"] = spend.size
            counts["p9.spending_approx_time"] = spend.count { it.timeIsApproximate }
            counts.forEach { (k, v) -> emit(k, v) }
        }
    }

    /** P10. People: regulars, two-way money, rent-like steady sends. */
    @Test
    fun `p10 people patterns`() {
        val c = load()
        PrivateCorpus.check("p10") {
            val sends = c.ledger.entries.filter { it.treatment == Treatment.SPENDING && CounterpartyId.of(it)?.kind == CounterpartyKind.PERSON }
            val byPerson = sends.groupBy { CounterpartyId.of(it)!!.value }
            emit("p10.people_paid", byPerson.size)
            emit("p10.person_payments", sends.size)
            emit("p10.people_paid_3plus", byPerson.count { it.value.size >= 3 })
            emit("p10.people_paid_5plus", byPerson.count { it.value.size >= 5 })
            emit("p10.people_paid_in_2plus_weeks", byPerson.count { (_, es) ->
                es.map { date(it.occurredAtMs).let { d -> d.year * 100 + d.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR) } }.distinct().size >= 2
            })
            val top5 = byPerson.values.map { it.size }.sortedDescending().take(5).sum()
            emit("p10.top5_people_share_of_person_payments_pct", pct(top5, sends.size))
            // Steady amount, repeated: at least two payments within 5% of each other, 25 to 35 days apart.
            emit("p10.people_with_monthly_steady_amount", byPerson.count { (_, es) ->
                es.any { a -> es.any { b -> b !== a && ChronoUnit.DAYS.between(date(a.occurredAtMs), date(b.occurredAtMs)) in 25..35 && within(a.amount.minorUnits, b.amount.minorUnits, 5) } }
            })
            // Money both ways with the same person.
            val incomeFrom = c.ledger.entries.filter { it.treatment == Treatment.INCOME && CounterpartyId.of(it)?.kind == CounterpartyKind.PERSON }
                .mapNotNull { CounterpartyId.of(it)?.value }.toSet()
            emit("p10.people_paying_owner", incomeFrom.size)
            emit("p10.people_both_ways", byPerson.keys.count { it in incomeFrom })
            // People who got different amounts on different payments (the purpose may vary: "ask each time" candidates).
            emit("p10.people_paid_2plus_distinct_amounts", byPerson.count { (_, es) -> es.map { it.amount }.distinct().size >= 2 })
        }
    }

    /** P11. History and cycles: days, complete months, weekday and weekend spread. */
    @Test
    fun `p11 history and calendar`() {
        val c = load()
        PrivateCorpus.check("p11") {
            val es = c.ledger.entries
            if (es.isEmpty()) { emit("p11.entries", 0); return@check }
            val first = date(es.minOf { it.occurredAtMs })
            val last = date(es.maxOf { it.occurredAtMs })
            emit("p11.days_of_history", (ChronoUnit.DAYS.between(first, last) + 1).toInt())
            var m = YearMonth.from(first)
            var complete = 0
            while (!m.isAfter(YearMonth.from(last))) {
                if (!m.atDay(1).isBefore(first) && !m.atEndOfMonth().isAfter(last)) complete++
                m = m.plusMonths(1)
            }
            emit("p11.complete_calendar_months", complete)
            val spend = es.filter { it.treatment == Treatment.SPENDING }
            emit("p11.spending_weekend", spend.count { date(it.occurredAtMs).dayOfWeek in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) })
            emit("p11.spending_weekday", spend.count { date(it.occurredAtMs).dayOfWeek !in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) })
            emit("p11.spending_days", spend.map { date(it.occurredAtMs) }.distinct().size)
            emit("p11.no_spend_days", (ChronoUnit.DAYS.between(first, last) + 1).toInt() - spend.map { date(it.occurredAtMs) }.distinct().size)
        }
    }

    /** P12. Cash, loans and charges, by keyword on parsed names (counts only). */
    @Test
    fun `p12 cash loans and charges`() {
        val c = load()
        PrivateCorpus.check("p12") {
            val counts = sortedMapOf<String, Int>()
            for (e in c.ledger.entries) {
                val name = e.counterpartyName ?: continue
                for ((label, pattern) in NAME_CLASSES) {
                    if (pattern.containsMatchIn(name)) counts.merge("p12.${lower(e.account)}.${lower(e.kind)}.${lower(e.treatment)}.$label", 1, Int::plus)
                }
            }
            counts["p12.category_fees_entries"] = c.ledger.entries.count { categorise(it, CategoryMemory.EMPTY).category == CategoryTree.FEES }
            counts["p12.entries_with_printed_fee"] = c.ledger.entries.count { (it.fee?.minorUnits ?: 0) > 0 }
            counts["p12.foreign_currency_entries"] = c.ledger.entries.count { it.amount.currency != "KES" }
            counts["p12.foreign_currencies"] = c.ledger.entries.map { it.amount.currency }.filter { it != "KES" }.distinct().size
            counts["p12.card_debits_kes"] = c.ledger.entries.count { it.kind == EventKind.CARD_DEBIT && it.amount.currency == "KES" }
            counts["p12.card_debits_abroad_country"] = c.ledger.entries.count { it.kind == EventKind.CARD_DEBIT && it.countryCode != null && it.countryCode != "KE" }
            counts["p12.electricity_with_token"] = c.ledger.entries.count { it.energyWh != null }
            counts.forEach { (k, v) -> emit(k, v) }
        }
    }

    /**
     * P13. The "what was this for?" load: how many prompts the whole history would have raised if
     * asked live, per week, who they are about, and how many are small. Buckets are fixed and coarse.
     */
    @Test
    fun `p13 ask load`() {
        val c = load()
        PrivateCorpus.check("p13") {
            val es = c.ledger.entries
            if (es.isEmpty()) return@check
            val latest = es.maxOf { it.occurredAtMs }
            val plan = prompts(es, CategoryMemory.EMPTY, PromptHistory(), latest + DAY, { null })
            val byKey = es.associateBy { it.key }
            val weeks = maxOf(1L, ChronoUnit.WEEKS.between(date(es.minOf { it.occurredAtMs }), date(latest)) + 1).toInt()
            emit("p13.prompts", plan.prompts.size)
            emit("p13.weeks", weeks)
            emit("p13.prompts_person", plan.prompts.count { it.counterparty?.kind == CounterpartyKind.PERSON })
            emit("p13.prompts_merchant", plan.prompts.count { it.counterparty?.kind == CounterpartyKind.MERCHANT })
            emit("p13.prompts_unnamed", plan.prompts.count { it.counterparty == null })
            // Prompt-eligible entries (spending or income, no category), by coarse size bucket.
            val eligible = es.filter { (it.treatment == Treatment.SPENDING || it.treatment == Treatment.INCOME) && categorise(it, CategoryMemory.EMPTY).category == null }
            emit("p13.uncategorised_entries", eligible.size)
            val buckets = eligible.groupingBy { e ->
                val shillings = e.amount.minorUnits / 100
                when {
                    shillings < 100 -> "p13.uncategorised_size.under_100"
                    shillings < 1_000 -> "p13.uncategorised_size.under_1000"
                    shillings < 10_000 -> "p13.uncategorised_size.under_10000"
                    else -> "p13.uncategorised_size.10000_plus"
                }
            }.eachCount().toSortedMap()
            buckets.forEach { (k, v) -> emit(k, v) }
            // Prompts in the hours the owner is likely asleep (22:00 to 06:59), by entry time.
            emit("p13.prompts_night", plan.prompts.count { p -> byKey[p.entry]?.let { h -> hour(h.occurredAtMs).let { it >= 22 || it < 7 } } == true })
        }
    }

    /** P14. Recurring outflows and the wallet rhythm, beyond what Recurring already finds: same merchant on similar day of month. */
    @Test
    fun `p14 bills and rhythm`() {
        val c = load()
        PrivateCorpus.check("p14") {
            val spend = c.ledger.entries.filter { it.treatment == Treatment.SPENDING && it.amount.currency == "KES" }
            val byCp = spend.groupBy { CounterpartyId.of(it)?.value }.filterKeys { it != null }
            emit("p14.counterparties", byCp.size)
            emit("p14.counterparties_in_2plus_months", byCp.count { (_, es) -> es.map { YearMonth.from(date(it.occurredAtMs)) }.distinct().size >= 2 })
            emit("p14.counterparties_2plus_months_similar_day", byCp.count { (_, es) ->
                es.any { a -> es.any { b -> YearMonth.from(date(a.occurredAtMs)) != YearMonth.from(date(b.occurredAtMs)) &&
                    abs(date(a.occurredAtMs).dayOfMonth - date(b.occurredAtMs).dayOfMonth) <= 3 } }
            })
            emit("p14.merchants_paybill_with_account", spend.count { it.kind == EventKind.PAYMENT && !it.accountReference.isNullOrBlank() })
            emit("p14.merchants_till_unnamed", spend.count { it.kind == EventKind.PAYMENT && it.counterpartyName.isNullOrBlank() })
            // Top-ups from the bank: count and the median whole days between them.
            val topUps = c.ledger.entries.filter { it.account == Provider.AIRTEL_MONEY && it.treatment == Treatment.TRANSFER && it.kind == EventKind.RECEIPT }
                .map { date(it.occurredAtMs) }.sorted()
            emit("p14.wallet_top_ups", topUps.size)
            val gaps = topUps.zipWithNext { a, b -> ChronoUnit.DAYS.between(a, b).toInt() }.sorted()
            emit("p14.wallet_top_up_median_gap_days", if (gaps.isEmpty()) -1 else gaps[(gaps.size - 1) / 2])
            // Gaps the ledger found, next to which kind (already pinned elsewhere; repeated here for the bundle question).
            val byKey = c.ledger.entries.associateBy { it.key }
            emit("p14.gaps", c.ledger.gaps.size)
            emit("p14.gaps_touching_bundle", c.ledger.gaps.count { g -> listOf(g.after, g.before).any { byKey[it]?.kind == EventKind.BUNDLE_PURCHASE } })
            emit("p14.gaps_touching_airtime", c.ledger.gaps.count { g -> listOf(g.after, g.before).any { byKey[it]?.kind == EventKind.AIRTIME_TOP_UP } })
        }
    }

    private companion object {
        const val DAY = 24L * 60 * 60 * 1000
        val NAME = Regex("[a-z0-9_.-]{1,90}")
        val KNOWN_SENDERS: Set<String> = Parsers.all().flatMap { p -> p.senders.map { RawMessage.normaliseSender(it) } }.toSet()

        /** Fixed keyword classes. Only the label of a class that matched is ever printed. */
        val KEYWORD_CLASSES: List<Pair<String, Regex>> = listOf(
            "withdraw" to Regex("""\bwithdr[ae]w""", RegexOption.IGNORE_CASE),
            "deposit" to Regex("""\bdeposit""", RegexOption.IGNORE_CASE),
            "loan" to Regex("""\b(?:loan|kopa|overdraft|okoa|advance|disburs|repay)""", RegexOption.IGNORE_CASE),
            "salary" to Regex("""\b(?:salary|payroll|wages?)\b""", RegexOption.IGNORE_CASE),
            "reversal" to Regex("""\brevers""", RegexOption.IGNORE_CASE),
            "charge" to Regex("""\b(?:charge|excise|duty|ledger fee|maintenance fee)""", RegexOption.IGNORE_CASE),
            "atm" to Regex("""\bATM\b""", RegexOption.IGNORE_CASE),
            "insufficient" to Regex("""\binsufficient""", RegexOption.IGNORE_CASE),
            "pending" to Regex("""\bpending\b""", RegexOption.IGNORE_CASE),
            "amount" to Regex("""\b(?:KES|Ksh)\.?\s?\d""", RegexOption.IGNORE_CASE),
        )

        /** Fixed keyword classes over parsed counterparty names. */
        val NAME_CLASSES: List<Pair<String, Regex>> = listOf(
            "atm_or_cash" to Regex("""\b(?:ATM|cash|withdraw)""", RegexOption.IGNORE_CASE),
            "agent" to Regex("""\bagent\b""", RegexOption.IGNORE_CASE),
            "loan" to Regex("""\b(?:loan|kopa|credit|okoa|advance|disburs|fuliza)""", RegexOption.IGNORE_CASE),
            "charge" to Regex("""\b(?:charge|excise|duty|fee)""", RegexOption.IGNORE_CASE),
            "airtel_own" to Regex("""\bairtel\b""", RegexOption.IGNORE_CASE),
            "bank" to Regex("""\bbank\b""", RegexOption.IGNORE_CASE),
        )
    }
}
