package codes.godwill.themis.core.engine

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.EventStatus
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TransactionKey

/**
 * The phase 4 implementation.
 *
 * Steps, in the order of the build plan:
 *  1. merge Airtel Money events by transaction ID;
 *  2. find references printed on both sides (M-PESA IDs);
 *  3. merge evidence (PesaLink, Absa "M-PESA payment accepted" and "received", Kenya Power
 *     tokens) into the one account entry it describes;
 *  4. pair transfers between the owner's accounts, strictly one to one, else mark them probable;
 *  then pending holds, reversals and refunds, ordering and the Airtel Money balance ledger.
 * The owner's decisions are applied inside the same steps.
 *
 * Pure: the only inputs are the arguments. Every choice that could depend on input order is
 * made over a sorted list, so the same events in any order give the same ledger. Lookups go
 * through time-sorted indexes, so the build is close to linear in the number of events.
 */
class LedgerEngine : LedgerBuilder {
    override fun build(events: List<ParsedEvent>, own: OwnIdentity, settings: EngineSettings, decisions: OwnerDecisions): Ledger =
        Run(events, own, settings, decisions).ledger()
}

private const val MINUTE_MS = 60_000L
private const val DAY_MS = 24 * 60 * MINUTE_MS

/**
 * Up to this many Airtel Money entries printed in one minute, every order of them is tried and
 * the one with the fewest balance breaks kept. Real minutes hold one to three; beyond the cap
 * (8! orders) the greedy continuity order is used instead.
 */
private const val MAX_EXHAUSTIVE_MINUTE = 8

private val INFLOW_KINDS = setOf(
    EventKind.RECEIPT, EventKind.ACCOUNT_CREDIT, EventKind.REVERSAL, EventKind.MERCHANT_REFUND,
    EventKind.EVIDENCE_RECEIVED,
)
private val REFUND_KINDS = setOf(EventKind.REVERSAL, EventKind.MERCHANT_REFUND)
private val EVIDENCE_KINDS = setOf(EventKind.EVIDENCE_SENT, EventKind.EVIDENCE_RECEIVED, EventKind.ELECTRICITY_TOKEN)

/** Evidence templates whose account reference is the recipient's account or number. */
private val RECIPIENT_REFERENCE_TEMPLATES = setOf("pesalink.sent", "absa.mpesa_payment")

/** The Absa notice of money received through M-PESA; its name is the M-PESA sender. */
private const val MPESA_RECEIVED_TEMPLATE = "absa.mpesa_received"

/** Whole words of a template name (split on '.' and '_') that say it is a loan movement. */
private val REPAYMENT_WORDS = setOf("repayment", "repay")
private val DISBURSEMENT_WORDS = setOf("disbursement")
private const val LOAN_WORD = "loan"

/** Whole words of a printed counterparty name that make an Airtel Money receipt a loan disbursement. */
private val LOAN_IN_NAME_WORDS = setOf("loan", "loans", "disbursement", "disbursements")

/** Whole words of a printed counterparty name that make an Airtel Money payment a loan repayment. */
private val LOAN_OUT_NAME_WORDS = setOf("loan", "loans", "repayment", "repayments")

private val NON_LETTERS = Regex("[^a-z]+")

private fun isInflow(kind: EventKind) = kind in INFLOW_KINDS

/** Best known time of one message: printed time read as Nairobi time, else sent time, else received time. */
private fun timeOf(e: ParsedEvent): Long =
    e.printedTime?.atZone(NAIROBI)?.toInstant()?.toEpochMilli()
        ?: e.sentAtMs?.takeIf { it > 0 }
        ?: e.receivedAtMs

private fun hasAmount(m: Money?) = m != null && m.minorUnits > 0

/** One entry under construction. */
private class Draft(
    var key: TransactionKey,
    val account: Provider,
    var kind: EventKind,
    var status: EventStatus,
    var amount: Money,
    var time: Long,
    var approximate: Boolean,
) {
    val templates = sortedSetOf<String>()
    val aliases = mutableSetOf<TransactionKey>()
    var fee: Money? = null
    /** True when [fee] is a charge the engine took out of the printed amount, not one the message printed. */
    var feeInferred = false
    var counterpartyName: String? = null
    var counterpartyNumber: String? = null
    var counterpartyInstitution: String? = null
    var accountReference: String? = null
    var location: String? = null
    var countryCode: String? = null
    var balanceAfter: Money? = null
    var energyWh: Long? = null
    val ids = sortedSetOf<String>()
    val messageKeys = mutableSetOf<MessageKey>()
    var refundOf: TransactionKey? = null
    var refundConfirmed = false
    var treatment: Treatment? = null
    var refunded = false
    /**
     * The counterparty name came from an M-PESA received notice: the person who sent the money
     * through M-PESA. It says who paid, not that the credit cannot be the owner's own transfer.
     */
    var nameFromMpesa = false

    val inflow get() = isInflow(kind)

    /** Signed effect on an Airtel Money balance, fee included. */
    fun delta(): Money {
        val signed = if (inflow) amount else -amount
        val f = fee
        return if (f != null && f.currency == signed.currency) signed - f else signed
    }

    /** The balance this entry started from, worked back from the printed one. */
    fun balanceBefore(): Money? {
        val b = balanceAfter ?: return null
        val d = delta()
        return if (b.currency == d.currency) b - d else null
    }

    fun absorbFields(e: ParsedEvent) {
        if (fee == null) fee = e.fee
        if (counterpartyName == null) counterpartyName = e.counterpartyName
        if (counterpartyNumber == null) counterpartyNumber = e.counterpartyNumber
        if (counterpartyInstitution == null) counterpartyInstitution = e.counterpartyInstitution
        if (accountReference == null) accountReference = e.accountReference
        if (location == null) location = e.location
        if (countryCode == null) countryCode = e.countryCode
        if (balanceAfter == null) balanceAfter = e.balanceAfter
        if (energyWh == null) energyWh = e.energyWh
        e.primaryId?.takeIf { it.isNotBlank() }?.let { ids += it.trim().uppercase() }
        e.secondaryId?.takeIf { it.isNotBlank() }?.let { ids += it.trim().uppercase() }
        templates += e.template.value
        messageKeys += e.messageKey
    }

    fun toEntry() = LedgerEntry(
        key = key,
        aliases = aliases.toSet(),
        account = account,
        kind = kind,
        status = status,
        treatment = treatment ?: Treatment.SPENDING,
        amount = amount,
        fee = fee,
        feeInferred = feeInferred,
        occurredAtMs = time,
        timeIsApproximate = approximate,
        counterpartyName = counterpartyName,
        counterpartyNumber = counterpartyNumber,
        counterpartyInstitution = counterpartyInstitution,
        accountReference = accountReference,
        location = location,
        countryCode = countryCode,
        balanceAfter = balanceAfter,
        energyWh = energyWh,
        ids = ids.toSet(),
        messageKeys = messageKeys.toSet(),
        refundOf = refundOf,
        refundLinkConfirmed = refundConfirmed,
    )
}

private val BY_TIME: Comparator<Draft> = compareBy<Draft>({ it.time }, { it.key.value })

/** Index of the first draft at or after [t] in a list sorted [BY_TIME]. */
private fun lowerBound(list: List<Draft>, t: Long): Int {
    var lo = 0
    var hi = list.size
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (list[mid].time < t) lo = mid + 1 else hi = mid
    }
    return lo
}

/** Drafts grouped by a key, each group in time order, for windowed lookups by binary search. */
private class TimeIndex<K : Any>(drafts: Iterable<Draft>, key: (Draft) -> K) {
    private val groups: Map<K, List<Draft>> = drafts.groupBy(key).mapValues { (_, v) -> v.sortedWith(BY_TIME) }

    fun group(k: K): List<Draft> = groups[k].orEmpty()

    /** Drafts of group [k] whose time is in [from, to], in time order. */
    fun window(k: K, from: Long, to: Long): List<Draft> {
        val list = groups[k] ?: return emptyList()
        val out = ArrayList<Draft>()
        var i = lowerBound(list, from)
        while (i < list.size && list[i].time <= to) out += list[i++]
        return out
    }
}

private class Run(
    input: List<ParsedEvent>,
    private val own: OwnIdentity,
    private val settings: EngineSettings,
    private val decisions: OwnerDecisions,
) {

    private val events: List<ParsedEvent> = dedupe(input)
    /** Holds are aged against the caller's "now" when given, else against the latest event in the input. */
    private val asOf: Long = settings.asOfMs ?: events.maxOfOrNull { timeOf(it) } ?: 0L

    private val drafts = mutableListOf<Draft>()
    private val orphans = mutableListOf<OrphanEvidence>()
    private val review = mutableListOf<ReviewItem>()
    private val stale = mutableListOf<StaleDecision>()
    /** A transfer under construction; one side is null for a one-sided transfer. */
    private class Link(val out: Draft?, val into: Draft?, val basis: MatchBasis)

    private val transfers = mutableListOf<Link>()
    private val gaps = mutableListOf<Gap>()

    fun ledger(): Ledger {
        val (accountEvents, evidence) = events.partition { isAccountEvent(it) }
        buildAirtel(accountEvents.filter { it.provider == Provider.AIRTEL_MONEY })
        buildAbsa(accountEvents.filter { it.provider == Provider.ABSA })
        markDebt()
        mergeEvidence(evidence)
        pairTransfers()
        settleHolds()
        linkRefunds()
        defaultTreatments()
        val ordered = order()
        balanceLedger(ordered)
        applyGapReasons()

        // A review item raised before a hold merged may name the settlement's key, which is now an
        // alias: it is rewritten to the entry that carries it.
        val aliasOf = HashMap<TransactionKey, TransactionKey>()
        for (d in drafts) for (a in d.aliases) aliasOf[a] = d.key
        val reviewed = review.map { item ->
            if (item.entries.none { it in aliasOf }) item else item.copy(entries = item.entries.map { aliasOf[it] ?: it }.distinct())
        }

        val position = ordered.withIndex().associate { it.value.key to it.index }
        return Ledger(
            entries = ordered.map { it.toEntry() },
            transfers = transfers
                .map { Transfer(it.out?.key, it.into?.key, it.basis) }
                .sortedWith(
                    compareBy<Transfer> { t -> listOfNotNull(t.out, t.into).minOf { position.getValue(it) } }
                        .thenBy { t -> t.out?.let { position.getValue(it) } ?: -1 }
                        .thenBy { t -> t.into?.let { position.getValue(it) } ?: -1 },
                ),
            gaps = gaps.toList(),
            orphanEvidence = orphans.sortedWith(compareBy({ it.message.value }, { it.kind.ordinal }, { it.reason.ordinal })),
            review = reviewed.distinct().sortedWith(
                compareBy<ReviewItem>({ it.reason.ordinal })
                    .thenBy { item -> item.entries.minOfOrNull { position[it] ?: Int.MAX_VALUE } ?: Int.MAX_VALUE }
                    .thenBy { item -> item.entries.joinToString(",") { it.value } }
                    .thenBy { item -> item.messages.joinToString(",") { it.value } },
            ),
            staleDecisions = stale.distinct().sortedWith(
                compareBy<StaleDecision>({ it.kind.ordinal }, { s -> s.keys.joinToString(",") { it.value } }, { it.gap?.value.orEmpty() }),
            ),
        )
    }

    // ------------------------------------------------------------ input

    /**
     * A message seen twice counts once: the copy from the newest parser version is taken (the
     * other fields only break ties, so the choice never depends on input order). If that copy
     * is FAILED, the message is ignored, even when an older parser read it as completed.
     */
    private fun dedupe(input: List<ParsedEvent>): List<ParsedEvent> =
        input.groupBy { it.messageKey }
            .map { (_, copies) ->
                copies.minWith(
                    compareByDescending<ParsedEvent> { it.parserVersion }
                        .thenBy { it.template.value }
                        .thenBy { it.kind.ordinal }
                        .thenBy { it.status.ordinal }
                        .thenBy { it.amount?.minorUnits ?: Long.MIN_VALUE }
                        .thenBy { it.amount?.currency.orEmpty() }
                        .thenBy { it.receivedAtMs }
                        .thenBy { it.sentAtMs ?: Long.MIN_VALUE }
                        .thenBy { it.primaryId.orEmpty() }
                        .thenBy { it.secondaryId.orEmpty() }
                        .thenBy { it.fee?.minorUnits ?: Long.MIN_VALUE }
                        .thenBy { it.balanceAfter?.minorUnits ?: Long.MIN_VALUE }
                        .thenBy { it.counterpartyName.orEmpty() }
                        .thenBy { it.counterpartyNumber.orEmpty() }
                        .thenBy { it.accountReference.orEmpty() },
                )
            }
            .filter { it.status != EventStatus.FAILED }
            .sortedWith(compareBy({ timeOf(it) }, { it.messageKey.value }))

    private fun isAccountEvent(e: ParsedEvent): Boolean =
        (e.provider == Provider.AIRTEL_MONEY || e.provider == Provider.ABSA) && e.kind !in EVIDENCE_KINDS

    /** Keeps a message that is never counted, with the one reason why. */
    private fun orphan(e: ParsedEvent, reason: UncountedReason) {
        orphans += OrphanEvidence(e.messageKey, e.kind, reason)
    }

    // ------------------------------------------------------------ step 1: merge by Airtel ID

    private fun buildAirtel(list: List<ParsedEvent>) {
        val (uncountable, usable) = list.partition { it.kind == EventKind.RECEIPT && !isCountableReceipt(it) }
        // Money in needs a transaction ID and the receipt template; anything else is kept but never counted.
        // Bonus wording is the more specific reason, so it wins over a missing ID.
        uncountable.forEach { orphan(it, if (isBonus(it)) UncountedReason.PROMOTION_OR_BONUS else UncountedReason.RECEIPT_WITHOUT_ID) }

        val groups = usable.groupBy { e ->
            e.primaryId?.takeIf { it.isNotBlank() }?.let { TransactionKey.ofAirtelId(it) }
                ?: TransactionKey.ofMessage(e.messageKey)
        }
        for ((key, group) in groups.toSortedMap(compareBy { it.value })) {
            // The message with the most to say leads; the generic till wording never leads.
            val ordered = group.sortedWith(
                compareBy<ParsedEvent> { if (it.template.value.endsWith("till_generic")) 1 else 0 }
                    .thenByDescending { filled(it) }
                    .thenBy { it.messageKey.value },
            )
            val amount = ordered.map { it.amount }.firstOrNull { hasAmount(it) }
            if (amount == null) {
                group.forEach { orphan(it, UncountedReason.NO_AMOUNT) }
                continue
            }
            val lead = ordered.first()
            val printed = ordered.mapNotNull { e -> e.printedTime?.let { timeOf(e) } }.minOrNull()
            val draft = Draft(
                key = key,
                account = Provider.AIRTEL_MONEY,
                kind = lead.kind,
                status = if (ordered.any { it.status == EventStatus.COMPLETED }) EventStatus.COMPLETED else lead.status,
                amount = amount,
                time = printed ?: ordered.minOf { timeOf(it) },
                approximate = printed == null,
            )
            ordered.forEach { draft.absorbFields(it) }
            drafts += draft
            // One ID is one movement, so the messages stay one entry; but if they disagree on what
            // moved, the owner is asked rather than one message silently winning.
            val amounts = ordered.mapNotNull { it.amount }.filter { it.minorUnits > 0 }.toSet()
            if (amounts.size > 1 || ordered.map { it.kind }.toSet().size > 1) {
                review += ReviewItem(ReviewReason.CONFLICTING_MERGE, listOf(key))
            }
        }
    }

    private fun isCountableReceipt(e: ParsedEvent): Boolean = !e.primaryId.isNullOrBlank() && !isBonus(e)

    private fun isBonus(e: ParsedEvent): Boolean = e.template.value.contains("bonus")

    private fun filled(e: ParsedEvent): Int = listOf(
        e.counterpartyName, e.counterpartyNumber, e.accountReference, e.fee, e.balanceAfter,
        e.secondaryId, e.printedTime, e.location, e.countryCode, e.counterpartyInstitution,
    ).count { it != null }

    private fun buildAbsa(list: List<ParsedEvent>) {
        for (e in list) {
            val amount = e.amount
            if (amount == null || !hasAmount(amount)) {
                orphan(e, UncountedReason.NO_AMOUNT)
                continue
            }
            val draft = Draft(
                key = TransactionKey.ofMessage(e.messageKey),
                account = Provider.ABSA,
                kind = e.kind,
                status = e.status,
                amount = amount,
                time = timeOf(e),
                approximate = e.printedTime == null,
            )
            draft.absorbFields(e)
            drafts += draft
        }
    }

    /**
     * Loans are their own kind. The contract has no loan EventKind, so the template name says it,
     * read as whole words split on '.' and '_' ("airtel.kplc_prepay" is not a repayment).
     *
     * An Airtel Money receipt or payment whose printed counterparty names a loan is one too
     * ([loanByName]): a lender's disbursement arrives as an ordinary receipt ("received ... from
     * EXAMPLE LOAN DISBURSEMENT"), and counting it as income would invent income.
     */
    private fun markDebt() {
        for (d in drafts) {
            val words = d.templates.flatMap { it.split('.', '_') }.toSet()
            d.treatment = when {
                words.any { it in REPAYMENT_WORDS } -> Treatment.DEBT_REPAYMENT
                words.any { it in DISBURSEMENT_WORDS } -> Treatment.DEBT_DISBURSEMENT
                LOAN_WORD in words -> if (d.inflow) Treatment.DEBT_DISBURSEMENT else Treatment.DEBT_REPAYMENT
                else -> loanByName(d)
            }
        }
    }

    /**
     * The loan treatment an Airtel Money entry gets from its printed counterparty name, or null.
     * Whole words only, any case: a receipt from a name with "loan(s)" or "disbursement(s)" is a
     * disbursement; a payment to a name with "loan(s)" or "repayment(s)" is a repayment. A send
     * to a person, a card charge and anything on Absa are never read this way, and neither is
     * money from or to the owner's own identity (a transfer, decided later).
     */
    private fun loanByName(d: Draft): Treatment? {
        if (d.account != Provider.AIRTEL_MONEY || isOwnSender(d)) return null
        val nameWords = d.counterpartyName?.lowercase()?.split(NON_LETTERS)?.filter { it.isNotEmpty() }?.toSet() ?: return null
        return when (d.kind) {
            EventKind.RECEIPT -> if (nameWords.any { it in LOAN_IN_NAME_WORDS }) Treatment.DEBT_DISBURSEMENT else null
            EventKind.PAYMENT -> if (nameWords.any { it in LOAN_OUT_NAME_WORDS }) Treatment.DEBT_REPAYMENT else null
            else -> null
        }
    }

    // ------------------------------------------------------------ step 3: evidence

    private fun withinWindow(a: Long, b: Long) = Math.abs(a - b) <= settings.matchWindowMs

    private class Fit(val evidence: ParsedEvent, val draft: Draft, val distance: Long)

    /**
     * Each piece of evidence joins the account entry it fits best, judged over all evidence at
     * once: every fitting (evidence, entry) pair is gathered, and pairs are taken nearest first.
     * At each distance, a pair whose evidence and entry have no other pair at that distance is
     * merged. Evidence that fits two free entries equally joins neither (AMBIGUOUS_EVIDENCE),
     * and when two pieces of evidence fit one free entry equally, neither joins it and the entry
     * takes no evidence after that, so a farther message never wins over two nearer ones.
     */
    private fun mergeEvidence(evidence: List<ParsedEvent>) {
        val byAmount = TimeIndex(drafts) { it.account to it.amount }
        val fitsFound = ArrayList<Fit>()
        for (e in evidence) {
            val amount = e.amount
            val fits: (Draft) -> Boolean = when {
                amount == null -> { _ -> false }
                e.kind == EventKind.ELECTRICITY_TOKEN || e.provider == Provider.KENYA_POWER -> { d ->
                    d.account == Provider.AIRTEL_MONEY && isElectricityPayment(d)
                }
                e.kind == EventKind.EVIDENCE_SENT -> { d ->
                    d.account == Provider.ABSA && d.kind == EventKind.ACCOUNT_DEBIT
                }
                e.kind == EventKind.EVIDENCE_RECEIVED -> { d ->
                    d.account == Provider.ABSA && d.kind == EventKind.ACCOUNT_CREDIT
                }
                else -> { _ -> false }
            }
            if (amount == null) continue
            val t = timeOf(e)
            val w = settings.matchWindowMs
            for (account in listOf(Provider.AIRTEL_MONEY, Provider.ABSA)) {
                for (d in byAmount.window(account to amount, t - w, t + w)) {
                    if (fits(d) && d.amount == amount && withinWindow(d.time, t)) fitsFound += Fit(e, d, Math.abs(d.time - t))
                }
            }
        }
        fitsFound.sortWith(compareBy<Fit>({ it.distance }, { it.evidence.messageKey.value }, { it.draft.key.value }))

        val placed = HashSet<MessageKey>()
        val taken = HashSet<Draft>()
        val blocked = HashSet<Draft>()
        var i = 0
        while (i < fitsFound.size) {
            var j = i
            while (j < fitsFound.size && fitsFound[j].distance == fitsFound[i].distance) j++
            val live = fitsFound.subList(i, j).filter { it.evidence.messageKey !in placed && it.draft !in taken && it.draft !in blocked }
            val perEvidence = live.groupBy { it.evidence.messageKey }
            val perDraft = live.groupBy { it.draft }
            for (fit in live) {
                val e = fit.evidence
                if (e.messageKey in placed) continue
                val drafts = perEvidence.getValue(e.messageKey)
                val rivals = perDraft.getValue(fit.draft)
                when {
                    drafts.size > 1 -> {
                        placed += e.messageKey
                        orphan(e, UncountedReason.AMBIGUOUS_EVIDENCE)
                        review += ReviewItem(ReviewReason.AMBIGUOUS_EVIDENCE, drafts.map { it.draft.key }.sortedBy { it.value }, listOf(e.messageKey))
                    }
                    rivals.size > 1 -> {
                        placed += e.messageKey
                        blocked += fit.draft
                        orphan(e, UncountedReason.AMBIGUOUS_EVIDENCE)
                        review += ReviewItem(ReviewReason.AMBIGUOUS_EVIDENCE, listOf(fit.draft.key), listOf(e.messageKey))
                    }
                    else -> {
                        placed += e.messageKey
                        taken += fit.draft
                        absorbEvidence(fit.draft, e)
                    }
                }
            }
            i = j
        }
        for (e in evidence) {
            if (e.messageKey in placed) continue
            orphan(e, UncountedReason.EVIDENCE_WITHOUT_ALERT)
            review += ReviewItem(ReviewReason.EVIDENCE_WITHOUT_ALERT, emptyList(), listOf(e.messageKey))
        }
    }

    private fun isElectricityPayment(d: Draft): Boolean =
        d.kind == EventKind.PAYMENT &&
            (d.templates.any { it.endsWith("electricity") } ||
                d.counterpartyName?.lowercase()?.startsWith("kenya power") == true)

    private fun absorbEvidence(d: Draft, e: ParsedEvent) {
        d.messageKeys += e.messageKey
        e.primaryId?.takeIf { it.isNotBlank() }?.let { d.ids += it.trim().uppercase() }
        e.secondaryId?.takeIf { it.isNotBlank() }?.let { d.ids += it.trim().uppercase() }
        if (d.counterpartyName == null && e.counterpartyName != null) {
            d.counterpartyName = e.counterpartyName
            d.nameFromMpesa = e.template.value == MPESA_RECEIVED_TEMPLATE
        }
        if (d.counterpartyInstitution == null) d.counterpartyInstitution = e.counterpartyInstitution
        // On sent evidence (PesaLink sent, Absa "M-PESA payment accepted") the account reference is
        // the recipient's account or number, so it is the far side. On received evidence it is the
        // owner's own account ("to your account XX0000"), which is never the payer.
        val recipientReference = e.kind == EventKind.EVIDENCE_SENT && e.template.value in RECIPIENT_REFERENCE_TEMPLATES
        if (d.counterpartyNumber == null) d.counterpartyNumber = e.counterpartyNumber ?: e.accountReference?.takeIf { recipientReference }
        if (d.energyWh == null) d.energyWh = e.energyWh
    }

    // ------------------------------------------------------------ steps 2 and 4: references and transfers

    private fun digits(s: String?) = s?.filter { it.isDigit() }.orEmpty()

    private fun isOwnNumber(number: String?): Boolean {
        val mine = digits(own.airtelNumber)
        val theirs = digits(number)
        return mine.length >= 9 && theirs.length >= 9 && mine.takeLast(9) == theirs.takeLast(9)
    }

    /** Whole words, ASCII letters folded to upper case; anything not a letter or digit separates. */
    private fun words(s: String): List<String> =
        s.map { c -> if (c in 'a'..'z') c - 32 else c }.joinToString("")
            .split(Regex("[^A-Z0-9]+")).filter { it.isNotEmpty() }

    /** True when the configured words appear in [name] in order and next to each other. */
    private fun isOwnName(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        val theirs = words(name)
        return own.names.any { n ->
            val mine = words(n)
            mine.isNotEmpty() && (0..theirs.size - mine.size).any { start -> theirs.subList(start, start + mine.size) == mine }
        }
    }

    private fun isOwnSender(d: Draft) = isOwnName(d.counterpartyName) || isOwnNumber(d.counterpartyNumber)

    /** The payee is the owner's bank. */
    private fun paysOwnBank(d: Draft): Boolean = d.counterpartyName?.contains("absa", ignoreCase = true) == true

    /** The owner's own Absa account printed as the account reference on a payment to the bank. */
    private fun isOwnAbsaPaybill(d: Draft): Boolean {
        val ending = digits(own.absaEnding)
        if (ending.length < 3) return false
        val ref = digits(d.accountReference)
        return d.kind == EventKind.PAYMENT && ref.length >= ending.length && ref.endsWith(ending) && paysOwnBank(d)
    }

    private fun open(d: Draft) = d.treatment == null && d.status != EventStatus.PENDING

    /**
     * The bank's charge folded into [out] when it is larger than [into] by no more than
     * [EngineSettings.transferFeeLimitMinor], in one currency; null otherwise (an exact pair included).
     */
    private fun charge(out: Draft, into: Draft): Money? {
        if (out.amount.currency != into.amount.currency) return null
        val diff = out.amount.minorUnits - into.amount.minorUnits
        return if (diff in 1..settings.transferFeeLimitMinor) Money(diff, out.amount.currency) else null
    }

    /** Entries the owner said are not a transfer; filled by [applyOwnerTransfers]. */
    private val notTransfer = HashSet<Draft>()

    /** Open, and the owner has not ruled out a transfer: the engine may pair it on its own. */
    private fun auto(d: Draft) = open(d) && d !in notTransfer

    /** Whole words of a printed sender that name the owner's bank. The owner banks with Absa only. */
    private val ownBankWords = setOf("ABSA")

    /** An Airtel Money receipt whose printed sender is the owner's bank: a top-up from their own account. */
    private fun isOwnBankSender(d: Draft) = d.account == Provider.AIRTEL_MONEY && d.kind == EventKind.RECEIPT &&
        d.counterpartyName?.let { n -> words(n).any { it in ownBankWords } } == true

    /**
     * A receipt that prints a sender's phone number that is not the owner's, when the owner's number
     * is known: money from another phone, so never the other side of a bank debit of the owner's.
     */
    private fun fromAnotherPhone(d: Draft): Boolean {
        val mine = digits(own.airtelNumber)
        val theirs = digits(d.counterpartyNumber)
        return mine.length >= 9 && theirs.length >= 9 && mine.takeLast(9) != theirs.takeLast(9)
    }

    /**
     * A payment to the bank's paybill whose account is printed and is not the owner's, when the
     * owner's Absa ending is known: money to someone else's Absa account, never a transfer.
     */
    private fun paysSomeoneElsesAccount(d: Draft): Boolean {
        val ending = digits(own.absaEnding)
        val ref = digits(d.accountReference)
        return ending.length >= 3 && ref.isNotEmpty() && !ref.endsWith(ending)
    }

    /** An Absa debit that may be the outgoing side of a transfer to Airtel Money. */
    private fun absaOut(d: Draft) = d.account == Provider.ABSA && d.kind == EventKind.ACCOUNT_DEBIT && auto(d) &&
        (d.counterpartyName == null || isOwnSender(d))

    private fun airtelIn(d: Draft) = d.account == Provider.AIRTEL_MONEY && d.kind == EventKind.RECEIPT && auto(d)

    /**
     * An Absa credit that may be the incoming side; like [absaOut], evidence naming someone else rules
     * it out. A name from an M-PESA received notice does not rule it out on its own (before Absa parser
     * version 2 such a credit was a candidate), but it is never confirmed by the paybill alone: the
     * notice says the money came through M-PESA from that payer, so a pair with it goes to review.
     */
    private fun absaIn(d: Draft) = d.account == Provider.ABSA && d.kind == EventKind.ACCOUNT_CREDIT && auto(d) &&
        (d.counterpartyName == null || d.nameFromMpesa || isOwnSender(d))

    private fun airtelPaybill(d: Draft) = d.account == Provider.AIRTEL_MONEY && d.kind == EventKind.PAYMENT &&
        d.accountReference != null && auto(d)

    /**
     * Money leaving for an account of the owner's at a bank or wallet the app does not read: an
     * Absa debit whose evidence names the owner as the recipient, or an Airtel Money send to the
     * owner's own name or number. Payments are left out: their payee is a business, and a bank
     * name configured as an own identity would otherwise turn every bill paid to that bank into
     * a transfer.
     */
    private fun ownOutflow(d: Draft) = auto(d) && isOwnSender(d) &&
        ((d.account == Provider.ABSA && d.kind == EventKind.ACCOUNT_DEBIT) ||
            (d.account == Provider.AIRTEL_MONEY && d.kind == EventKind.SEND_TO_PERSON))

    private class Edge(val out: Draft, val into: Draft, val basis: MatchBasis?) {
        fun copy(basis: MatchBasis?) = Edge(out, into, basis)
    }

    private val draftByKey: Map<TransactionKey, Draft> by lazy { drafts.associateBy { it.key } }

    private fun rejected(a: Draft, b: Draft): Boolean {
        val r = decisions.rejectedTransfers
        if (r.isEmpty()) return false
        val hit = Pair(a.key, b.key) in r || Pair(b.key, a.key) in r
        if (hit) usedRejections += if (Pair(a.key, b.key) in r) Pair(a.key, b.key) else Pair(b.key, a.key)
        return hit
    }

    private val usedRejections = HashSet<Pair<TransactionKey, TransactionKey>>()

    private fun transferCapable(d: Draft) = TransferPairs.capable(d.account, d.kind)

    /** The owner's confirmed pairs and marked transfers come before anything the engine would guess. */
    private fun applyOwnerTransfers() {
        for (k in decisions.notTransfers.sortedBy { it.value }) {
            val d = draftByKey[k]
            if (d == null || !transferCapable(d)) stale += StaleDecision(DecisionKind.NOT_TRANSFER, listOf(k)) else notTransfer += d
        }
        for ((a, b) in decisions.confirmedTransfers.sortedWith(compareBy({ it.first.value }, { it.second.value }))) {
            val x = draftByKey[a]
            val y = draftByKey[b]
            val (out, into) = when {
                x == null || y == null || x === y -> null to null
                !x.inflow && y.inflow -> x to y
                x.inflow && !y.inflow -> y to x
                else -> null to null
            }
            if (out == null || into == null || !open(out) || !open(into)) {
                stale += StaleDecision(DecisionKind.CONFIRMED_TRANSFER, listOf(a, b))
                continue
            }
            // The owner vouched for the pair, but it must be able to be one move: two kinds that move
            // money between accounts, on two different accounts, and only the bank's charge between
            // the amounts: a debit larger than what arrived by up to [EngineSettings.transferFeeLimitMinor]
            // keeps the rest as a fee (a side that printed its own fee must match exactly). More
            // arrived than left, a bigger gap, two currencies, one account or a card payment:
            // never one move, so neither side is folded into a fee or a transfer. Both count as
            // printed (spending, income, or whatever the engine makes of them on its own) and the
            // owner is asked again.
            val feePrinted = out.fee?.let { it.minorUnits != 0L } == true
            if (!transferCapable(out) || !transferCapable(into) || out.account == into.account ||
                !TransferPairs.amountsFit(out.amount, into.amount, settings.transferFeeLimitMinor, feePrinted)
            ) {
                review += ReviewItem(ReviewReason.TRANSFER_PAIR_IMPOSSIBLE, listOf(out, into).sortedWith(BY_TIME).map { it.key })
                continue
            }
            if (!feePrinted && out.amount.minorUnits > into.amount.minorUnits) {
                out.fee = Money(out.amount.minorUnits - into.amount.minorUnits, out.amount.currency)
                out.feeInferred = true
                out.amount = into.amount
            }
            transfers += Link(out, into, MatchBasis.OWNER_CONFIRMED)
            out.treatment = Treatment.TRANSFER
            into.treatment = Treatment.TRANSFER
        }
        for (k in decisions.markedTransfers.sortedBy { it.value }) {
            val d = draftByKey[k]
            if (d == null || !open(d)) {
                stale += StaleDecision(DecisionKind.MARKED_TRANSFER, listOf(k))
                continue
            }
            transfers += if (d.inflow) Link(null, d, MatchBasis.OWNER_CONFIRMED) else Link(d, null, MatchBasis.OWNER_CONFIRMED)
            d.treatment = Treatment.TRANSFER
        }
    }

    /**
     * Entries whose printed balance moved by exactly their own movement (amount, and fee where
     * printed) from the printed balance of the entry just before them on the same account. Worked
     * out once, before pairing, in the same order the balance ledger uses.
     */
    private val balanceChecked: Set<Draft> by lazy {
        val out = HashSet<Draft>()
        val airtel = orderAirtel(drafts.filter { it.account == Provider.AIRTEL_MONEY })
        val others = drafts.filter { it.account != Provider.AIRTEL_MONEY }.groupBy { it.account }.values
            .map { l -> l.sortedWith(compareBy({ it.time }, { it.key.value })) }
        for (list in listOf(airtel) + others) {
            var previous: Draft? = null
            for (d in list) {
                val before = previous?.balanceAfter
                val after = d.balanceAfter
                val delta = d.delta()
                if (before != null && after != null && before.currency == after.currency && delta.currency == after.currency &&
                    before + delta == after
                ) {
                    out += d
                }
                previous = d
            }
        }
        out
    }

    private fun pairTransfers() {
        applyOwnerTransfers()
        val sorted = drafts.sortedWith(BY_TIME)
        val resolved = HashSet<Draft>()
        val probable = mutableListOf<Edge>()
        val w = settings.matchWindowMs

        fun link(edge: Edge, basis: MatchBasis) {
            // A debit that printed the amount and the bank's charge as one figure: the part that
            // arrived is the transfer, and the rest stays a fee, never spending.
            if (edge.out.fee == null) {
                charge(edge.out, edge.into)?.let { c ->
                    edge.out.fee = c
                    edge.out.feeInferred = true
                    edge.out.amount = edge.into.amount
                }
            }
            transfers += Link(edge.out, edge.into, basis)
            edge.out.treatment = Treatment.TRANSFER
            edge.into.treatment = Treatment.TRANSFER
            resolved += edge.out
            resolved += edge.into
        }

        /** Connected groups of [edges], each as its entries and its edges, in time order of their first entry. */
        fun components(edges: List<Edge>): List<Pair<Set<Draft>, List<Edge>>> {
            val adjacency = HashMap<Draft, MutableList<Edge>>()
            for (edge in edges) {
                adjacency.getOrPut(edge.out) { mutableListOf() } += edge
                adjacency.getOrPut(edge.into) { mutableListOf() } += edge
            }
            val seen = HashSet<Draft>()
            val out = mutableListOf<Pair<Set<Draft>, List<Edge>>>()
            for (start in sorted) {
                if (start in seen || start !in adjacency) continue
                val component = linkedSetOf(start)
                val queue = ArrayDeque(listOf(start))
                val componentEdges = LinkedHashSet<Edge>()
                while (queue.isNotEmpty()) {
                    val node = queue.removeFirst()
                    for (edge in adjacency.getValue(node)) {
                        componentEdges += edge
                        for (other in listOf(edge.out, edge.into)) if (component.add(other)) queue += other
                    }
                }
                seen += component
                out += component to componentEdges.toList()
            }
            return out
        }

        /**
         * Pairs what the evidence settles and leaves the rest as probable:
         *  1. a confirmed edge whose two entries have no other edge pairs on its own;
         *  2. a group joined only by confirmed edges, with as many money-out entries as money-in
         *     ones, the money-out ones all of one amount and the money-in ones all of one amount,
         *     pairs in time order (the k-th out with the k-th in) when every such pair is itself an
         *     edge. Which of two same-amount top-ups pairs with which changes no figure; that both
         *     are transfers is what the evidence says.
         * Anything else stays a candidate for review.
         */
        fun settle(edges: List<Edge>) {
            val live = edges.filter { it.out !in resolved && it.into !in resolved }
            val degree = HashMap<Draft, Int>()
            live.forEach { degree.merge(it.out, 1, Int::plus); degree.merge(it.into, 1, Int::plus) }
            for (edge in live) {
                val basis = edge.basis ?: continue
                if (degree[edge.out] == 1 && degree[edge.into] == 1) link(edge, basis)
            }
            val rest = live.filter { it.out !in resolved && it.into !in resolved }
            for ((nodes, group) in components(rest)) {
                if (group.any { it.basis == null }) continue
                val outs = nodes.filter { !it.inflow }.sortedWith(BY_TIME)
                val ins = nodes.filter { it.inflow }.sortedWith(BY_TIME)
                if (outs.size != ins.size || outs.map { it.amount }.toSet().size != 1 || ins.map { it.amount }.toSet().size != 1) continue
                val zipped = outs.indices.map { k -> group.firstOrNull { it.out === outs[k] && it.into === ins[k] } }
                if (zipped.any { it == null }) continue
                zipped.forEach { link(it!!, it.basis!!) }
            }
            probable += rest.filter { it.out !in resolved && it.into !in resolved }
        }

        // Step 2: a reference printed on both sides links them on that alone.
        val insById = HashMap<String, MutableList<Draft>>()
        for (d in sorted) {
            if (auto(d) && d.inflow && d.ids.isNotEmpty() && transferCapable(d)) d.ids.forEach { insById.getOrPut(it) { mutableListOf() } += d }
        }
        val referenceEdges = sorted.filter { auto(it) && !it.inflow && it.ids.isNotEmpty() && transferCapable(it) }.flatMap { o ->
            o.ids.flatMap { insById[it].orEmpty() }.distinct().sortedWith(BY_TIME)
                .filter { i -> i.account != o.account && !rejected(o, i) }
                .map { Edge(o, it, MatchBasis.REFERENCE) }
        }
        settle(referenceEdges)
        val referenced = HashSet<Draft>()
        referenceEdges.forEach { referenced += it.out; referenced += it.into }

        // Step 4: identity, bank-name and paybill confirmations, same amount inside the window. The
        // mirror direction only considers payments to the owner's bank: a till or a stranger's paybill
        // that happens to match an Absa credit is ordinary spending, and so is a payment to someone
        // else's account at the owner's bank.
        fun forwardBasis(i: Draft): MatchBasis? = when {
            isOwnSender(i) -> MatchBasis.OWN_IDENTITY
            isOwnBankSender(i) -> MatchBasis.OWN_BANK_SENDER
            else -> null
        }
        val forwardOuts = sorted.filter { absaOut(it) && it !in referenced }
        // The bank's name outranks a printed number: a receipt from the bank is the bank's, whatever number it shows.
        val forwardIns = sorted.filter { airtelIn(it) && it !in referenced && (isOwnBankSender(it) || !fromAnotherPhone(it)) }
        val mirrorOuts = sorted.filter { airtelPaybill(it) && paysOwnBank(it) && !paysSomeoneElsesAccount(it) && it !in referenced }
        val mirrorIns = sorted.filter { absaIn(it) && it !in referenced }

        fun edgesWithin(window: Long, outs: List<Draft>, ins: List<Draft>): List<Edge> {
            val forwardIndex = TimeIndex(ins.filter { it.account == Provider.AIRTEL_MONEY }) { it.amount }
            val mirrorIndex = TimeIndex(ins.filter { it.account == Provider.ABSA }) { it.amount }
            return outs.flatMap { o ->
                if (o.account == Provider.ABSA) {
                    forwardIndex.window(o.amount, o.time - window, o.time + window).filter { !rejected(o, it) }.map { i -> Edge(o, i, forwardBasis(i)) }
                } else {
                    mirrorIndex.window(o.amount, o.time - window, o.time + window).filter { !rejected(o, it) }.map { i ->
                        val namedByMpesa = i.nameFromMpesa && !isOwnSender(i)
                        Edge(o, i, if (isOwnAbsaPaybill(o) && !namedByMpesa) MatchBasis.PAYBILL_ACCOUNT else null)
                    }
                }
            }
        }
        val near = edgesWithin(w, forwardOuts + mirrorOuts, forwardIns + mirrorIns)
        settle(near)

        // A charge inside the debit: Absa may print the amount sent and its own charge as one debit,
        // so the debit is larger than the receipt by the charge. A candidate only when the debit prints
        // no fee of its own, the difference is no more than the named limit, inside the match window,
        // and neither side was in any exact-amount candidate. It pairs on its own only when the receipt
        // names the owner; the bank's name alone is on every Absa-to-Airtel payment (someone else's
        // money, or a bill beside it), so such a pair is a probable transfer for review, and once the
        // owner confirms it the charge stays a fee (see link and applyOwnerTransfers).
        val nearTouched = HashSet<Draft>()
        (referenceEdges + near).forEach { nearTouched += it.out; nearTouched += it.into }
        fun free(d: Draft) = d !in nearTouched && d !in resolved
        val charged = run {
            val ins = forwardIns.filter(::free).sortedWith(BY_TIME)
            forwardOuts.filter { free(it) && it.fee == null }.flatMap { o ->
                val out = ArrayList<Edge>()
                var i = lowerBound(ins, o.time - w)
                while (i < ins.size && ins[i].time <= o.time + w) {
                    val r = ins[i++]
                    val basis = forwardBasis(r) ?: continue
                    if (charge(o, r) != null && !rejected(o, r)) out += Edge(o, r, basis.takeIf { it == MatchBasis.OWN_IDENTITY })
                }
                out
            }
        }
        settle(charged)

        // A late alert: an entry that nothing could pair with inside the window may pair farther
        // away, up to the late window. The owner's own name or account still confirms there. The
        // bank's name alone does not: the bank is the sender of every Absa-to-Airtel payment, so a
        // late pair on it goes to review, unless both sides print a balance that moved by exactly
        // the amount (no message missing in between on either side). A stranger never pairs late.
        val touched = HashSet<Draft>()
        (referenceEdges + near + charged).forEach { touched += it.out; touched += it.into }
        fun late(d: Draft) = d !in touched && d !in resolved
        val far = edgesWithin(
            settings.lateMatchWindowMs,
            (forwardOuts + mirrorOuts).filter(::late),
            (forwardIns + mirrorIns).filter(::late),
        ).mapNotNull { e ->
            when (e.basis) {
                null -> null
                MatchBasis.OWN_BANK_SENDER ->
                    if (e.out in balanceChecked && e.into in balanceChecked) e.copy(basis = MatchBasis.BALANCES) else e.copy(basis = null)
                else -> e
            }
        }
        settle(far)

        // Whatever could pair but did not is a probable transfer, grouped into connected candidates.
        // Balances that add up never confirm a pair on their own: they show no message is missing,
        // not whose money it was.
        val remaining = probable.filter { it.out !in resolved && it.into !in resolved }.distinct()
        for ((nodes, group) in components(remaining)) {
            nodes.forEach { it.treatment = Treatment.PROBABLE_TRANSFER }
            val reason = if (nodes.size == 2 && group.all { it.basis == null }) {
                ReviewReason.UNCONFIRMED_TRANSFER
            } else {
                ReviewReason.AMBIGUOUS_TRANSFER
            }
            review += ReviewItem(reason, nodes.sortedWith(BY_TIME).map { it.key })
        }

        // Money from or to the owner's own identity, or from the owner's bank, with nothing to pair
        // against is a one-sided transfer: never income or spending, recorded with its other side
        // missing, and raised for review so the owner can find the missing alert or say it is not theirs.
        for (d in sorted) {
            if (!auto(d)) continue
            val link = when {
                airtelIn(d) && isOwnSender(d) -> Link(null, d, MatchBasis.OWN_IDENTITY)
                airtelIn(d) && isOwnBankSender(d) -> Link(null, d, MatchBasis.OWN_BANK_SENDER)
                absaIn(d) && isOwnSender(d) -> Link(null, d, MatchBasis.OWN_IDENTITY)
                airtelPaybill(d) && isOwnAbsaPaybill(d) -> Link(d, null, MatchBasis.PAYBILL_ACCOUNT)
                ownOutflow(d) -> Link(d, null, MatchBasis.OWN_IDENTITY)
                else -> continue
            }
            d.treatment = Treatment.TRANSFER
            transfers += link
            review += ReviewItem(ReviewReason.ONE_SIDED_TRANSFER, listOf(d.key))
        }

        for (pair in decisions.rejectedTransfers.sortedWith(compareBy({ it.first.value }, { it.second.value }))) {
            if (pair !in usedRejections) stale += StaleDecision(DecisionKind.REJECTED_TRANSFER, listOf(pair.first, pair.second))
        }
    }

    // ------------------------------------------------------------ pending holds

    private val noise = setOf("PENDING", "*")

    /**
     * A merchant name as comparable tokens: upper case, split on anything not a letter or digit,
     * without the "PENDING" and "*" markers a hold adds, and without one-character tokens.
     */
    private fun merchantWords(name: String?): List<String> =
        name.orEmpty().uppercase().split(Regex("[^A-Z0-9]+"))
            .filter { it !in noise && it.length >= 2 }

    /**
     * The same merchant when the shorter token list is the start of the longer one: "UBER" is
     * "UBER TRIP", but "EXAMPLE SHOP" is not "EXAMPLE CAFE".
     */
    private fun sameMerchant(a: Draft, b: Draft): Boolean {
        val x = merchantWords(a.counterpartyName)
        val y = merchantWords(b.counterpartyName)
        if (x.isEmpty() || y.isEmpty()) return false
        val (shorter, longer) = if (x.size <= y.size) x to y else y to x
        return longer.subList(0, shorter.size) == shorter
    }

    private fun withinTolerance(hold: Money, settled: Money): Boolean {
        if (hold.currency != settled.currency) return false
        val diff = Math.abs(settled.minorUnits - hold.minorUnits)
        return diff * 100 <= settings.pendingTolerancePercent.toLong() * Math.abs(hold.minorUnits)
    }

    private fun settleHolds() {
        val limit = settings.pendingSettleDays * DAY_MS
        val holds = drafts.filter { it.status == EventStatus.PENDING && !it.inflow && it.treatment == null }
            .sortedWith(BY_TIME)
        if (holds.isEmpty()) return
        val settled = TimeIndex(drafts.filter { it.status != EventStatus.PENDING }) { it.account to it.kind }
        val absorbed = HashSet<Draft>()
        for (hold in holds) {
            val settlement = settled.window(hold.account to hold.kind, hold.time, hold.time + limit).asSequence()
                .filter { it !== hold && it !in absorbed && it.status != EventStatus.PENDING }
                .filter { it.account == hold.account && it.kind == hold.kind && it.treatment == null }
                .filter { it.accountReference == null || hold.accountReference == null || it.accountReference == hold.accountReference }
                .filter { it.time >= hold.time && it.time - hold.time <= limit }
                .filter { sameMerchant(hold, it) && withinTolerance(hold.amount, it.amount) }
                .minWithOrNull(
                    compareBy<Draft> { it.time - hold.time }
                        .thenBy { Math.abs(it.amount.minorUnits - hold.amount.minorUnits) }
                        .thenBy { it.key.value },
                )
            if (settlement != null) {
                absorbed += settlement
                // The settled amount wins; the earlier key stays, the other becomes an alias.
                hold.amount = settlement.amount
                hold.status = settlement.status
                hold.aliases += settlement.key
                hold.aliases += settlement.aliases
                hold.messageKeys += settlement.messageKeys
                hold.ids += settlement.ids
                hold.templates += settlement.templates
                if (settlement.counterpartyName != null && merchantWords(settlement.counterpartyName).size >=
                    merchantWords(hold.counterpartyName).size && hold.counterpartyName?.contains("PENDING", true) == true
                ) {
                    hold.counterpartyName = settlement.counterpartyName
                }
                hold.fee = hold.fee ?: settlement.fee
                hold.location = hold.location ?: settlement.location
                hold.countryCode = hold.countryCode ?: settlement.countryCode
                hold.counterpartyNumber = hold.counterpartyNumber ?: settlement.counterpartyNumber
                hold.counterpartyInstitution = hold.counterpartyInstitution ?: settlement.counterpartyInstitution
                hold.balanceAfter = settlement.balanceAfter ?: hold.balanceAfter
            } else if (asOf - hold.time > limit) {
                hold.treatment = Treatment.UNSETTLED_HOLD
                review += ReviewItem(ReviewReason.UNSETTLED_HOLD, listOf(hold.key))
            } else {
                hold.treatment = Treatment.PENDING_HOLD
            }
        }
        drafts.removeAll(absorbed)
    }

    // ------------------------------------------------------------ reversals and refunds

    private val lookback = settings.reversalLookbackDays * DAY_MS

    /**
     * A debit this refund may undo. A pending hold is a candidate: it counts provisionally, so a
     * reversal of it must cancel it in its category, or the money would count as spent and then
     * again as an uncategorised refund. An unsettled hold is not: it is already out of totals, and
     * a refund linked to it would take money off a category that never had it.
     */
    private fun refundCandidate(refund: Draft, it: Draft): Boolean =
        !it.inflow && !it.refunded && it.account == refund.account && it.amount == refund.amount &&
            (it.treatment == null || it.treatment == Treatment.PENDING_HOLD) &&
            it.time <= refund.time && refund.time - it.time <= lookback

    private fun linkRefunds() {
        val keyed = drafts.associateBy { it.key }
        val aliasOf = HashMap<TransactionKey, Draft>()
        for (d in drafts) for (a in d.aliases) aliasOf[a] = d
        fun find(k: TransactionKey) = keyed[k] ?: aliasOf[k]

        for ((r, k) in decisions.confirmedRefundLinks.entries.sortedBy { it.key.value }.map { it.key to it.value }) {
            val refund = find(r)
            val debit = find(k)
            if (refund == null || debit == null || refund === debit || refund.kind !in REFUND_KINDS ||
                refund.treatment != null || debit.inflow || debit.refunded
            ) {
                stale += StaleDecision(DecisionKind.CONFIRMED_REFUND_LINK, listOf(r, k))
                continue
            }
            debit.refunded = true
            refund.refundOf = debit.key
            refund.refundConfirmed = true
            refund.treatment = Treatment.REFUND
        }

        val rejected = HashSet<Pair<Draft, Draft>>()
        for ((r, k) in decisions.rejectedRefundLinks.sortedWith(compareBy({ it.first.value }, { it.second.value }))) {
            val refund = find(r)
            val debit = find(k)
            val fits = refund != null && debit != null && refund.kind in REFUND_KINDS && !debit.inflow &&
                debit.account == refund.account && debit.amount == refund.amount &&
                debit.time <= refund.time && refund.time - debit.time <= lookback
            if (!fits) stale += StaleDecision(DecisionKind.REJECTED_REFUND_LINK, listOf(r, k)) else rejected += refund!! to debit!!
        }

        val outflows = TimeIndex(drafts.filter { !it.inflow }) { it.account to it.amount }
        val refunds = drafts.filter { it.kind in REFUND_KINDS && it.treatment == null }.sortedWith(BY_TIME)
        for (refund in refunds) {
            // The most recent fitting debit; of several at that time, the lowest key.
            val list = outflows.group(refund.account to refund.amount)
            var i = lowerBound(list, refund.time + 1) - 1
            var debit: Draft? = null
            while (i >= 0 && list[i].time >= refund.time - lookback) {
                val d = list[i]
                if (debit != null && d.time != debit.time) break
                if (refundCandidate(refund, d) && (refund to d) !in rejected) debit = d
                i--
            }
            if (debit != null) {
                debit.refunded = true
                refund.refundOf = debit.key
                refund.treatment = Treatment.REFUND
                review += ReviewItem(ReviewReason.UNCONFIRMED_REFUND_LINK, listOf(refund.key, debit.key))
            } else {
                refund.treatment = Treatment.UNCATEGORISED_REFUND
            }
        }
    }

    private fun defaultTreatments() {
        for (d in drafts) {
            if (d.treatment != null) continue
            d.treatment = when {
                d.kind in REFUND_KINDS -> Treatment.UNCATEGORISED_REFUND
                d.status == EventStatus.PENDING -> Treatment.PENDING_HOLD
                d.inflow -> Treatment.INCOME
                else -> Treatment.SPENDING
            }
        }
    }

    // ------------------------------------------------------------ ordering and the balance ledger

    /**
     * Where an Airtel entry sits on the time line when merging with Absa alerts: a printed time
     * is only to the minute, so it stands for the start of that minute; a time from the phone is
     * exact, so it stands for itself.
     */
    private fun airtelSortTime(d: Draft): Long = if (d.approximate) d.time else Math.floorDiv(d.time, MINUTE_MS) * MINUTE_MS

    /**
     * Airtel Money: printed time (to the minute), then balance continuity inside a shared minute,
     * then transaction ID. Absa: sent time, then message key. The two are then merged by time.
     */
    private fun order(): List<Draft> {
        val airtel = orderAirtel(drafts.filter { it.account == Provider.AIRTEL_MONEY })
        val others = drafts.filter { it.account != Provider.AIRTEL_MONEY }
            .sortedWith(compareBy({ it.time }, { it.account.ordinal }, { it.key.value }))
        val out = ArrayList<Draft>(drafts.size)
        var i = 0
        var j = 0
        while (i < airtel.size || j < others.size) {
            val takeOther = when {
                i >= airtel.size -> true
                j >= others.size -> false
                else -> others[j].time < airtelSortTime(airtel[i])
            }
            if (takeOther) out += others[j++] else out += airtel[i++]
        }
        return out
    }

    /** The running balance after [d], from its printed balance or, failing that, its movement. */
    private fun advance(running: Money?, d: Draft): Money? = d.balanceAfter ?: running?.let { c ->
        val delta = d.delta()
        if (c.currency == delta.currency) c + delta else c
    }

    /** True when [d] does not start from [running]: the balance ledger would record a gap before it. */
    private fun breaks(running: Money?, d: Draft): Boolean {
        val before = d.balanceBefore() ?: return false
        return running != null && before.currency == running.currency && before != running
    }

    private fun orderAirtel(list: List<Draft>): List<Draft> {
        val buckets = list.groupBy { Math.floorDiv(it.time, MINUTE_MS) }.toSortedMap().values.map { b -> b.sortedBy { it.key.value } }
        val out = ArrayList<Draft>(list.size)
        var running: Money? = null
        for ((index, bucket) in buckets.withIndex()) {
            val chosen = when {
                bucket.size == 1 -> bucket
                bucket.size <= MAX_EXHAUSTIVE_MINUTE -> {
                    val next = buckets.getOrNull(index + 1).orEmpty().mapNotNull { it.balanceBefore() }.toSet()
                    bestOrder(bucket, running, next)
                }
                else -> greedyOrder(bucket, running)
            }
            for (d in chosen) {
                out += d
                running = advance(running, d)
            }
        }
        return out
    }

    /**
     * Every order of one minute's entries, keeping the one with the fewest balance breaks; then
     * the one whose closing balance is where the next minute starts; then the first in key order
     * (the search runs in key order and only a strictly better order replaces the best so far).
     */
    private fun bestOrder(bucket: List<Draft>, start: Money?, nextStarts: Set<Money>): List<Draft> {
        val n = bucket.size
        val used = BooleanArray(n)
        val current = IntArray(n)
        var best = IntArray(n) { it }
        var bestBreaks = Int.MAX_VALUE
        var bestTail = Int.MAX_VALUE

        fun search(depth: Int, running: Money?, count: Int) {
            if (count > bestBreaks) return
            if (depth == n) {
                val tail = if (nextStarts.isEmpty() || (running != null && running in nextStarts)) 0 else 1
                if (count < bestBreaks || (count == bestBreaks && tail < bestTail)) {
                    bestBreaks = count
                    bestTail = tail
                    best = current.copyOf()
                }
                return
            }
            for (i in 0 until n) {
                if (used[i]) continue
                used[i] = true
                current[depth] = i
                val d = bucket[i]
                search(depth + 1, advance(running, d), count + if (breaks(running, d)) 1 else 0)
                used[i] = false
            }
        }
        search(0, start, 0)
        return best.map { bucket[it] }
    }

    /** For an unusually full minute: take the entry that continues the balance, else a chain head, else the lowest key. */
    private fun greedyOrder(bucket: List<Draft>, start: Money?): List<Draft> {
        val remaining = bucket.toMutableList()
        val out = mutableListOf<Draft>()
        var running = start
        while (remaining.isNotEmpty()) {
            val current = running
            val next = remaining.firstOrNull { current != null && it.balanceBefore() == current }
                ?: remaining.firstOrNull { r ->
                    val before = r.balanceBefore()
                    before == null || remaining.none { o -> o !== r && o.balanceAfter == before }
                }
                ?: remaining.first()
            remaining.remove(next)
            out += next
            running = advance(current, next)
        }
        return out
    }

    /** Previous balance plus money in, minus money out and fee, must equal the printed balance. */
    private fun balanceLedger(ordered: List<Draft>) {
        var previous: Draft? = null
        var running: Money? = null
        for (d in ordered) {
            if (d.account != Provider.AIRTEL_MONEY) continue
            val printed = d.balanceAfter
            val current = running
            if (current != null && previous != null) {
                val delta = d.delta()
                if (printed != null && printed.currency == current.currency && delta.currency == current.currency) {
                    val expected = current + delta
                    if (expected != printed) {
                        gaps += Gap(after = previous.key, before = d.key, difference = printed - expected)
                        review += ReviewItem(ReviewReason.BALANCE_GAP, listOf(previous.key, d.key))
                    }
                }
                running = printed ?: if (delta.currency == current.currency) current + delta else current
            } else {
                running = printed
            }
            previous = d
        }
    }

    /** The owner's reason for a gap is attached to it, and an explained gap leaves review. */
    private fun applyGapReasons() {
        val reasons = decisions.gapReasons
        if (reasons.isEmpty()) return
        val used = HashSet<GapId>()
        for ((i, gap) in gaps.withIndex()) {
            val reason = reasons[gap.id] ?: continue
            used += gap.id
            gaps[i] = gap.copy(reasonCode = reason)
            review.remove(ReviewItem(ReviewReason.BALANCE_GAP, listOf(gap.after, gap.before)))
        }
        for (id in reasons.keys.sortedBy { it.value }) if (id !in used) stale += StaleDecision(DecisionKind.GAP_REASON, gap = id)
    }
}
