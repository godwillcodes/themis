package codes.godwill.themis.core.research

import codes.godwill.themis.core.Direction
import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.KeyMaker
import codes.godwill.themis.core.Outcome
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.PrivateCorpus
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.RawMessage
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEngine
import codes.godwill.themis.core.engine.OwnIdentity
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.parsers.Parsers
import org.junit.jupiter.api.Assumptions.assumeTrue
import kotlin.test.Test

/**
 * Follow-up research probes, same rules as [UsefulnessProbeTest]: skipped without the private
 * settings file; prints only `useful probe: <fixed label>=<count>`; never an amount, a name, a
 * number, a date, a body or a parsed value; every probe inside [PrivateCorpus.check].
 *
 * F1 reads the bodies of messages from other Airtel-branded alphanumeric senders (the loan sender
 * the first probes found), in memory, and counts which fixed shape features they have, so a loan
 * parser can be designed from shape alone. F2 and F3 read only the ledger.
 */
class UsefulnessFollowUpProbeTest {

    private class Corpus(val messages: List<RawMessage>, val events: List<ParsedEvent>, val ledger: Ledger, val ownNames: List<String>)

    private fun load(): Corpus {
        val settings = PrivateCorpus.settings()
        assumeTrue(settings != null, "No private settings on this machine.")
        settings!!
        lateinit var c: Corpus
        PrivateCorpus.check("follow-up: the corpus loads") {
            val classifier = Parsers.classifier(KeyMaker(settings.keySecret))
            val messages = PrivateCorpus.load(settings)
            val events = messages.mapNotNull { (classifier.classify(it)?.outcome as? Outcome.Event)?.event }
            val names = settings.text("own.names")?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
            val own = OwnIdentity(settings.text("own.airtel.number"), settings.text("own.absa.account.ending"), names)
            c = Corpus(messages, events, LedgerEngine().build(events, own), names)
        }
        return c
    }

    private fun emit(name: String, count: Int) {
        require(NAME.matches(name)) { "Probe names are fixed labels." }
        println("useful probe: $name=$count")
    }

    /** F1. Shape features of the loan sender's messages. Counts per fixed feature only. */
    @Test
    fun `f1 loan sender shapes`() {
        val c = load()
        PrivateCorpus.check("f1") {
            val loanish = c.messages.filter { m ->
                m.direction == Direction.INBOUND && m.normalisedSender.none { it.isDigit() } &&
                    m.normalisedSender.contains("airtel") && m.normalisedSender !in KNOWN_SENDERS
            }
            emit("f1.messages", loanish.size)
            emit("f1.distinct_sender_names", loanish.map { it.normalisedSender }.distinct().size)
            for ((label, pattern) in FEATURES) emit("f1.feature.$label", loanish.count { pattern.containsMatchIn(it.body) })
            // How many distinct "shapes": the body with every digit run and every capitalised word blanked.
            val shapes = loanish.map { SHAPE_DIGITS.replace(SHAPE_CAPS.replace(it.body, "W"), "9") }
            emit("f1.distinct_shapes", shapes.distinct().size)
            emit("f1.shapes_seen_3plus", shapes.groupingBy { it }.eachCount().count { it.value >= 3 })
            // Loan-sender messages within 10 minutes of an Airtel Money receipt (a disbursement) or payment (a repayment).
            val receipts = c.events.filter { it.provider == Provider.AIRTEL_MONEY && it.kind == EventKind.RECEIPT }.map { it.receivedAtMs }
            val payments = c.events.filter { it.provider == Provider.AIRTEL_MONEY && it.kind in setOf(EventKind.PAYMENT, EventKind.SEND_TO_PERSON) }.map { it.receivedAtMs }
            emit("f1.near_airtel_receipt_10m", loanish.count { m -> receipts.any { kotlin.math.abs(it - m.receivedAtMs) <= 600_000 } })
            emit("f1.near_airtel_payment_10m", loanish.count { m -> payments.any { kotlin.math.abs(it - m.receivedAtMs) <= 600_000 } })
            // Airtel Money receipts and payments now treated as debt by the name rule.
            emit("f1.ledger.debt_disbursement", c.ledger.entries.count { it.treatment == Treatment.DEBT_DISBURSEMENT })
            emit("f1.ledger.debt_repayment", c.ledger.entries.count { it.treatment == Treatment.DEBT_REPAYMENT })
            // Which whole word of the name made it a loan, for each debt entry.
            for (word in listOf("loan", "loans", "disbursement", "disbursements", "repayment", "repayments")) {
                emit("f1.ledger.debt_name_word.$word", c.ledger.entries.count { e ->
                    (e.treatment == Treatment.DEBT_DISBURSEMENT || e.treatment == Treatment.DEBT_REPAYMENT) &&
                        e.counterpartyName.orEmpty().lowercase().split(Regex("[^a-z]+")).contains(word)
                })
            }
        }
    }

    /** F2. The two balance gaps next to bundles: which side the bundle is on, and whether the gap equals the bundle's amount. */
    @Test
    fun `f2 bundle gaps`() {
        val c = load()
        PrivateCorpus.check("f2") {
            val counts = sortedMapOf<String, Int>()
            fun add(k: String, n: Int = 1) { counts.merge(k, n, Int::plus) }
            val byKey = c.ledger.entries.associateBy { it.key }
            for (g in c.ledger.gaps) {
                val after = byKey[g.after] ?: continue
                val before = byKey[g.before] ?: continue
                val side = when {
                    before.kind == EventKind.BUNDLE_PURCHASE && after.kind == EventKind.BUNDLE_PURCHASE -> "both"
                    before.kind == EventKind.BUNDLE_PURCHASE -> "bundle_is_later"
                    after.kind == EventKind.BUNDLE_PURCHASE -> "bundle_is_earlier"
                    else -> "no_bundle"
                }
                val bundle = listOf(after, before).firstOrNull { it.kind == EventKind.BUNDLE_PURCHASE }
                val d = g.difference.minorUnits
                val rel = when {
                    bundle == null -> "na"
                    d == bundle.amount.minorUnits -> "plus_bundle_amount"
                    d == -bundle.amount.minorUnits -> "minus_bundle_amount"
                    d > 0 -> "other_positive"
                    else -> "other_negative"
                }
                add("f2.gap.$side.$rel")
                add("f2.gap.$side.same_minute", if (after.occurredAtMs / 60_000 == before.occurredAtMs / 60_000) 1 else 0)
                add("f2.gap.$side.later_has_balance", if (before.balanceAfter != null) 1 else 0)
            }
            counts.forEach { (k, v) -> emit(k, v) }
            val bundles = c.ledger.entries.filter { it.kind == EventKind.BUNDLE_PURCHASE }
            emit("f2.bundles", bundles.size)
            emit("f2.bundles_with_balance", bundles.count { it.balanceAfter != null })
            // Bundles whose printed balance equals the balance printed on the Airtel entry just before (nothing deducted).
            val airtel = c.ledger.entries.filter { it.account == Provider.AIRTEL_MONEY }
            emit("f2.bundles_balance_unchanged", bundles.count { b ->
                val i = airtel.indexOf(b)
                i > 0 && airtel[i - 1].balanceAfter != null && airtel[i - 1].balanceAfter == b.balanceAfter
            })
            emit("f2.bundles_same_minute_as_neighbour", bundles.count { b ->
                val i = airtel.indexOf(b)
                listOfNotNull(airtel.getOrNull(i - 1), airtel.getOrNull(i + 1)).any { it.occurredAtMs / 60_000 == b.occurredAtMs / 60_000 }
            })
        }
    }

    /** F3. Why Absa reversals stay unlinked: what the same-amount debit before each one is. */
    @Test
    fun `f3 reversal candidates`() {
        val c = load()
        PrivateCorpus.check("f3") {
            val counts = sortedMapOf<String, Int>()
            fun add(k: String, n: Int = 1) { counts.merge(k, n, Int::plus) }
            val refunds = c.ledger.entries.filter { it.kind == EventKind.REVERSAL || it.kind == EventKind.MERCHANT_REFUND }
            for (r in refunds) {
                val state = if (r.refundOf != null) "linked" else "unlinked"
                val candidates = c.ledger.entries.filter { o ->
                    o !== r && o.amount == r.amount && o.occurredAtMs <= r.occurredAtMs && r.occurredAtMs - o.occurredAtMs <= 30 * DAY &&
                        o.kind !in setOf(EventKind.RECEIPT, EventKind.ACCOUNT_CREDIT, EventKind.REVERSAL, EventKind.MERCHANT_REFUND)
                }
                add("f3.${r.kind.name.lowercase()}.$state.refunds")
                add("f3.${r.kind.name.lowercase()}.$state.candidates_30d", candidates.size)
                for (o in candidates) {
                    val days = (r.occurredAtMs - o.occurredAtMs) / DAY
                    val age = when { days < 1 -> "lt1d"; days < 3 -> "lt3d"; days < 10 -> "lt10d"; else -> "le30d" }
                    add("f3.${r.kind.name.lowercase()}.$state.candidate.${o.account.name.lowercase()}.${o.kind.name.lowercase()}.${o.treatment.name.lowercase()}.$age")
                }
                // The same debit already undone by another refund.
                val shared = candidates.count { o -> refunds.any { it !== r && it.refundOf == o.key } }
                add("f3.${r.kind.name.lowercase()}.$state.candidates_already_refunded", shared)
            }
            counts.forEach { (k, v) -> emit(k, v) }
            // Refunds whose amount equals a debit's amount plus a small part (a refund of a fee-inclusive charge): within 2%.
            emit("f3.refunds_with_near_amount_debit_30d", refunds.count { r ->
                c.ledger.entries.any { o -> o.account == r.account && o.kind == EventKind.CARD_DEBIT && o.amount.currency == r.amount.currency &&
                    o.amount != r.amount && kotlin.math.abs(o.amount.minorUnits - r.amount.minorUnits) * 50 <= o.amount.minorUnits &&
                    o.occurredAtMs <= r.occurredAtMs && r.occurredAtMs - o.occurredAtMs <= 30 * DAY }
            })
        }
    }

    private companion object {
        const val DAY = 24L * 60 * 60 * 1000
        val NAME = Regex("[a-z0-9_.-]{1,120}")
        val KNOWN_SENDERS: Set<String> = Parsers.all().flatMap { p -> p.senders.map { RawMessage.normaliseSender(it) } }.toSet()
        val SHAPE_CAPS = Regex("""\b[A-Z][A-Za-z]{1,30}\b""")
        val SHAPE_DIGITS = Regex("""\d[\d,.:/]*""")

        /** Fixed shape features. Only the label of each feature and how many messages have it are printed. */
        val FEATURES: List<Pair<String, Regex>> = listOf(
            "has_amount" to Regex("""\b(?:KES|Ksh)\.?\s?\d""", RegexOption.IGNORE_CASE),
            "two_amounts" to Regex("""(?:KES|Ksh)\.?\s?\d.*(?:KES|Ksh)\.?\s?\d""", RegexOption.IGNORE_CASE),
            "word_loan" to Regex("""\bloan""", RegexOption.IGNORE_CASE),
            "word_disbursed" to Regex("""\b(?:disburs|credited|deposited|sent to your)""", RegexOption.IGNORE_CASE),
            "word_repaid" to Regex("""\b(?:repaid|repayment|paid|received your payment|cleared)""", RegexOption.IGNORE_CASE),
            "word_due" to Regex("""\bdue\b""", RegexOption.IGNORE_CASE),
            "word_outstanding" to Regex("""\b(?:outstanding|balance|owe)""", RegexOption.IGNORE_CASE),
            "word_limit" to Regex("""\b(?:limit|qualify|eligible)""", RegexOption.IGNORE_CASE),
            "word_overdue" to Regex("""\b(?:overdue|late|penalt|default)""", RegexOption.IGNORE_CASE),
            "word_interest_fee" to Regex("""\b(?:interest|fee|charge|facilitation)""", RegexOption.IGNORE_CASE),
            "date_like" to Regex("""\b\d{1,2}[/-]\d{1,2}[/-]\d{2,4}\b"""),
            "id_like" to Regex("""\b[A-Z0-9]{8,14}\b"""),
            "airtel_money_named" to Regex("""\bAirtel ?Money\b""", RegexOption.IGNORE_CASE),
            "promo_like" to Regex("""\b(?:dial|offer|get up to|now available|apply)""", RegexOption.IGNORE_CASE),
        )
    }
}
