package codes.godwill.themis.core.engine

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.EventStatus
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TransactionKey
import java.security.MessageDigest

/*
 * Phase 4 contract: turns parsed events into a ledger.
 *
 * This file is the agreed interface between the engine and its tests.
 * Types and signatures here are fixed; the implementation lives in LedgerEngine.kt.
 * Rules are specified in the build plan, phase 4, which the owner keeps locally outside the
 * repository; each rule is restated on the type it governs.
 */

/** Who the owner is, from the private settings file. Matching transfers needs it. */
data class OwnIdentity(
    /** The owner's Airtel Money number, any layout. Compared on its last nine digits. */
    val airtelNumber: String? = null,
    /** The owner's Absa account ending, digits only, such as "0000". */
    val absaEnding: String? = null,
    /**
     * Names under which the owner's own money arrives: the owner's printed name, and
     * any bank or wallet name that appears as the sender on a top-up from their own
     * account.
     *
     * A configured name matches a printed name when its words appear in the printed name in
     * the same order and next to each other, each compared as a whole word with ASCII letters
     * in any case: "JANE EXAMPLE" matches "Jane Example" and "MS JANE EXAMPLE", but not
     * "EXAMPLE JANE", "JANE MARY EXAMPLE" or "JOANN EXAMPLE".
     *
     * A bank name configured here makes every top-up printed as coming from that bank count as
     * the owner's own money, whoever sent it through the bank. The owner has accepted that.
     */
    val names: List<String> = emptyList(),
) {
    override fun toString(): String = "OwnIdentity(hidden)"
}

/** Tunable limits. Each is one named setting so it can be checked against real data. */
data class EngineSettings(
    /** Two messages about one movement arrive within this time of each other. */
    val matchWindowMs: Long = 10 * 60 * 1000L,
    /**
     * A late alert: the two sides of a transfer the printed sender confirms (the owner's own name or
     * number, or the owner's bank) may arrive up to this far apart, when nothing else could pair with
     * either side in that time. Anything wider is never paired by the engine.
     */
    val lateMatchWindowMs: Long = 2 * 60 * 60 * 1000L,
    /**
     * The most a bank's charge may be, in minor units, when it prints the amount sent and its charge
     * as one debit on a move to the owner's Airtel Money (the debit is then larger than the receipt by
     * the charge). Inside the match window such a pair is linked on its own when the receipt names the
     * owner, and is a probable transfer for review when it names only the bank; once linked or
     * confirmed, the difference is the debit's fee, never spending. KES 500 is a generous cap that has
     * not been checked against real Absa charges (a count on the owner's messages is pending). A real
     * charge above it leaves the receipt a one-sided transfer for review (never income) and the debit
     * as spending until the owner confirms the pair, which then keeps the difference as a fee.
     */
    val transferFeeLimitMinor: Long = 50_000,
    /** A pending card hold settles within this many days, or becomes an unsettled hold. */
    val pendingSettleDays: Long = 7,
    /** A settled amount may differ from its pending hold by up to this many percent. */
    val pendingTolerancePercent: Int = 15,
    /** A reversal looks back this many days for the debit it undoes. */
    val reversalLookbackDays: Long = 30,
    /**
     * The moment pending holds are aged against, in epoch milliseconds. The engine reads no clock,
     * so the caller passes "now" here. When null, holds are aged against the latest event time in
     * the input, which is what a one-off import of an export wants.
     */
    val asOfMs: Long? = null,
)

/**
 * How a transaction counts in totals. Exactly one per transaction.
 * Totals are always kept per currency.
 */
enum class Treatment {
    /** Money out that counts as spending. */
    SPENDING,

    /** Money in that counts as income. */
    INCOME,

    /** One side of a confirmed movement between two of the owner's own accounts. Excluded from totals. */
    TRANSFER,

    /** Looks like a transfer but could not be confirmed. Excluded from totals and shown for review. */
    PROBABLE_TRANSFER,

    /** A reversal or merchant refund. Booked in its own month as a negative in the category of the debit it undoes. */
    REFUND,

    /** A reversal or refund with no debit to link to. Its own line; never income. */
    UNCATEGORISED_REFUND,

    /**
     * A card hold not yet settled. Counts provisionally and is flagged. A pending inflow is given
     * this too, so that money not yet arrived is never income; totals keep it apart from money in.
     */
    PENDING_HOLD,

    /** A pending hold that never settled within the limit. Excluded from totals. */
    UNSETTLED_HOLD,

    /**
     * Repaying a loan. Never spending. No parser emits a loan message yet, so the engine gives
     * this to an account event whose template name says it is a loan, and to an Airtel Money
     * payment whose printed counterparty names a loan or a repayment (whole words).
     */
    DEBT_REPAYMENT,

    /**
     * Receiving a loan. Never income. Given as for [DEBT_REPAYMENT], and to an Airtel Money
     * receipt whose printed counterparty names a loan or a disbursement (whole words).
     */
    DEBT_DISBURSEMENT,
}

/** One movement of money on one of the owner's accounts. */
data class LedgerEntry(
    val key: TransactionKey,
    /** Earlier keys this entry has been known by, so labels attached to them still find it. */
    val aliases: Set<TransactionKey>,
    val account: Provider,
    val kind: EventKind,
    val status: EventStatus,
    val treatment: Treatment,
    /**
     * Never negative, never zero: an account message without an amount, or with an amount of
     * zero, is uncounted with [UncountedReason.NO_AMOUNT]. The treatment and kind say which way
     * it moved.
     */
    val amount: Money,
    /** Always goes to the fees line, never into a category. */
    val fee: Money?,
    /**
     * True when [fee] is a charge the engine took out of the printed amount (a transfer that
     * arrived smaller), so the amount as printed was [amount] plus [fee]; false when the message
     * printed the fee itself.
     */
    val feeInferred: Boolean = false,
    /** Best known time: printed time read as Nairobi time, else sent time, else received time. */
    val occurredAtMs: Long,
    /** True when the time came from the phone rather than from the message. */
    val timeIsApproximate: Boolean,
    val counterpartyName: String?,
    val counterpartyNumber: String?,
    val counterpartyInstitution: String?,
    val accountReference: String?,
    val location: String?,
    val countryCode: String?,
    /** Balance printed after this movement, where the provider prints one. */
    val balanceAfter: Money?,
    val energyWh: Long?,
    /** Every provider ID seen on any message merged into this entry. */
    val ids: Set<String>,
    /** Every message this entry was built from. Each message belongs to exactly one entry or one uncounted record. */
    val messageKeys: Set<MessageKey>,
    /** For a REFUND: the entry it undoes. The link is unconfirmed until the owner confirms it. */
    val refundOf: TransactionKey? = null,
    /** True when the owner confirmed [refundOf] (see [OwnerDecisions.confirmedRefundLinks]). */
    val refundLinkConfirmed: Boolean = false,
) {
    override fun toString(): String = "LedgerEntry(key=$key, account=$account, kind=$kind, treatment=$treatment)"
}

/** A stable identity derived from the keys an item is about, so the app can attach labels and decisions. */
@JvmInline
value class TransferId(val value: String) {
    override fun toString(): String = "TransferId(…)"
}

/** See [TransferId]. */
@JvmInline
value class ReviewId(val value: String) {
    override fun toString(): String = "ReviewId(…)"
}

/** See [TransferId]. */
@JvmInline
value class GapId(val value: String) {
    override fun toString(): String = "GapId(…)"
}

/** A one-way digest of the parts, the same on every run and every device. */
internal fun stableId(kind: String, parts: List<String>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    for (part in listOf(kind) + parts) {
        val bytes = part.toByteArray(Charsets.UTF_8)
        digest.update(bytes.size.toString().toByteArray(Charsets.UTF_8))
        digest.update(0)
        digest.update(bytes)
    }
    return digest.digest().joinToString("") { "%02x".format(it) }.take(32)
}

/**
 * A movement between two of the owner's own accounts.
 *
 * Two-sided: both entries are in the ledger and joined here. One-sided: only one side is in
 * the ledger, and the other is null. That happens when:
 *  - money arrives from the owner's own identity (an Airtel Money receipt, or an Absa credit
 *    whose evidence names the owner) and no alert for the other side pairs with it;
 *  - an Airtel Money receipt names the owner's bank as the sender ([MatchBasis.OWN_BANK_SENDER])
 *    and no Absa debit pairs with it;
 *  - money leaves for the owner's own Absa account through the bank's paybill and no Absa
 *    credit pairs with it;
 *  - money leaves for an account of the owner's at a bank or wallet the app does not read: an
 *    Absa debit whose PesaLink or M-PESA evidence names the owner, or an Airtel Money send to
 *    the owner's own name or number;
 *  - the owner marked the entry as a transfer ([OwnerDecisions.markedTransfers]).
 *
 * The owner can say an entry is not a transfer ([OwnerDecisions.notTransfers]); the engine then
 * leaves it out of every automatic transfer, one-sided or paired.
 *
 * Unpaired money from or to the owner's own identity is never income or spending; it is a
 * one-sided transfer, recorded here and raised for review as [ReviewReason.ONE_SIDED_TRANSFER]
 * (except when the owner marked it, which needs no review).
 */
data class Transfer(val out: TransactionKey?, val into: TransactionKey?, val matchedBy: MatchBasis) {
    init {
        require(out != null || into != null) { "A transfer has at least one side." }
    }

    val oneSided: Boolean get() = out == null || into == null

    /** Derived from the two sides, so it is the same on every rebuild that finds the same transfer. */
    val id: TransferId get() = TransferId(stableId("transfer", listOf(out?.value.orEmpty(), into?.value.orEmpty())))
}

enum class MatchBasis {
    /** The same M-PESA reference is printed on both sides. */
    REFERENCE,

    /** The Airtel Money receipt's printed sender (or the evidence's printed recipient) is one of the owner's identities. */
    OWN_IDENTITY,

    /** An Airtel Money payment to the bank's paybill carries the owner's own account number. */
    PAYBILL_ACCOUNT,

    /** The owner confirmed it ([OwnerDecisions.confirmedTransfers] or [OwnerDecisions.markedTransfers]). */
    OWNER_CONFIRMED,

    /**
     * The Airtel Money receipt names the owner's bank (Absa) as the sender: a top-up from the
     * owner's own bank account. The owner banks with Absa only, so the bank's name on a receipt that
     * pairs with a recipientless Absa debit inside the match window is the owner's own money
     * moving; a late pair on the bank's name alone goes to review. Unpaired, it is a
     * one-sided transfer raised for review, never income.
     */
    OWN_BANK_SENDER,

    /**
     * A receipt from the owner's bank that pairs with an Absa debit beyond the match window but
     * inside the late window, confirmed because both sides print a balance that moved by exactly
     * the amount (and the fee, where printed) from the balance before it: no message is missing on
     * either side. Balances alone never confirm a pair; they show completeness, not whose money it
     * was. Absa alerts print no balance today, so this waits for a template that does; until then
     * such a late pair goes to review.
     */
    BALANCES,
}

/** Why an item is waiting for the owner. */
enum class ReviewReason {
    /** Several entries could pair; nothing was paired. */
    AMBIGUOUS_TRANSFER,

    /** Same amount and window, but no reference or identity to confirm it. */
    UNCONFIRMED_TRANSFER,

    /** Evidence (PesaLink, M-PESA confirmation) fit more than one account entry equally. */
    AMBIGUOUS_EVIDENCE,

    /** Evidence with no account entry to join. Left out of totals. */
    EVIDENCE_WITHOUT_ALERT,

    /** A refund whose link to a debit is a guess. */
    UNCONFIRMED_REFUND_LINK,

    /** Airtel Money balances do not add up between two entries. */
    BALANCE_GAP,

    /** A pending hold that never settled. */
    UNSETTLED_HOLD,

    /** Money from or to the owner's own account whose other side is not in the ledger. See [Transfer]. */
    ONE_SIDED_TRANSFER,

    /**
     * Messages sharing one Airtel Money transaction ID disagree on the amount or the kind. They are
     * still one entry (the ID says so), built from the message with the most to say.
     */
    CONFLICTING_MERGE,

    /**
     * The owner confirmed two entries as one transfer, but they cannot be one move: more arrived
     * than left, the debit is larger by more than any bank charge
     * ([EngineSettings.transferFeeLimitMinor]) or printed its own fee and still differs, two
     * currencies, one account, or a kind of entry that never moves money between accounts. Neither is folded
     * into a transfer or a fee; both count as printed until the owner answers again.
     */
    TRANSFER_PAIR_IMPOSSIBLE,
}

/** One item waiting for the owner. Always names at least one entry or one message. */
data class ReviewItem(
    val reason: ReviewReason,
    val entries: List<TransactionKey>,
    val messages: List<MessageKey> = emptyList(),
) {
    init {
        require(entries.isNotEmpty() || messages.isNotEmpty()) { "A review item names its entries or messages." }
    }

    /** Derived from the reason and the sorted keys involved. */
    val id: ReviewId
        get() = ReviewId(
            stableId("review", listOf(reason.name) + entries.map { it.value }.sorted() + "|" + messages.map { it.value }.sorted()),
        )
}

/** Airtel Money balances that do not add up: previous ± amount − fee ≠ printed balance. */
data class Gap(
    val after: TransactionKey,
    val before: TransactionKey,
    /** Printed balance minus expected balance. Negative means money left that no message explains. */
    val difference: Money,
    /**
     * Why the balances do not add up, as a code (for example a missing message). The engine
     * cannot know it: it is filled only from the owner's own decision, [OwnerDecisions.gapReasons],
     * keyed on [id].
     */
    val reasonCode: String? = null,
) {
    /** Derived from the two entries around the gap. */
    val id: GapId get() = GapId(stableId("gap", listOf(after.value, before.value)))

    override fun toString(): String = "Gap(after=$after, before=$before, hasReason=${reasonCode != null})"
}

/** Why a message is kept but never counted. Exactly one per uncounted message. */
enum class UncountedReason {
    /** Evidence (PesaLink, M-PESA confirmation, Kenya Power token) with no account entry to join. */
    EVIDENCE_WITHOUT_ALERT,

    /** Evidence that fit more than one account entry equally, so it joined none. */
    AMBIGUOUS_EVIDENCE,

    /** An Airtel Money receipt with no transaction ID: money in needs one. */
    RECEIPT_WITHOUT_ID,

    /** Bonus-wallet or promotional money, which never counts as income. */
    PROMOTION_OR_BONUS,

    /** An account message that carries no amount, or an amount of zero, so there is nothing to count. */
    NO_AMOUNT,
}

/**
 * An uncounted message: kept in the ledger, so that every message has one place, but left out
 * of every total. [kind] is what the parser said; [reason] is why it is not counted.
 */
data class OrphanEvidence(val message: MessageKey, val kind: EventKind, val reason: UncountedReason)

/**
 * What the owner has decided about items the engine could not settle. An optional input to
 * [LedgerBuilder.build], applied inside the pure build, so a rebuild with the same decisions
 * gives the same ledger whatever the order of the events. Keys may be an entry's current key or
 * one of its aliases.
 *
 * A decision that no longer matches anything (its entries are gone, or no longer fit) is
 * ignored and listed in [Ledger.staleDecisions].
 */
data class OwnerDecisions(
    /**
     * Pairs (out, into) the owner says are one transfer. Both sides become TRANSFER with
     * [MatchBasis.OWNER_CONFIRMED], before any automatic pairing. Needs an open money-out entry
     * and an open money-in entry, neither already on a confirmed pair.
     */
    val confirmedTransfers: Set<Pair<TransactionKey, TransactionKey>> = emptySet(),
    /**
     * Pairs (out, into) the owner says are not one transfer. The engine never pairs them, by
     * reference, identity or paybill, and never groups them as probable; each side then gets the
     * treatment it would have without that pair. Either order is accepted.
     */
    val rejectedTransfers: Set<Pair<TransactionKey, TransactionKey>> = emptySet(),
    /** Refund to debit links the owner confirmed. The refund is a REFUND of that debit, with no review item. */
    val confirmedRefundLinks: Map<TransactionKey, TransactionKey> = emptyMap(),
    /**
     * Pairs (refund, debit) the owner says are not linked. The engine never links that refund to
     * that debit; it may still guess another debit, which is raised for review as usual.
     */
    val rejectedRefundLinks: Set<Pair<TransactionKey, TransactionKey>> = emptySet(),
    /**
     * Entries the owner says are a transfer to or from an account of theirs that the app does
     * not read. Each becomes a one-sided TRANSFER with [MatchBasis.OWNER_CONFIRMED] and no review item.
     */
    val markedTransfers: Set<TransactionKey> = emptySet(),
    /** The owner's reason code for a balance gap. The gap carries it and leaves review. */
    val gapReasons: Map<GapId, String> = emptyMap(),
    /**
     * Entries the owner says are not a transfer at all. The engine never pairs them automatically
     * and never makes them one-sided transfers; each gets the treatment it would have as an
     * ordinary movement (spending or income). The owner's own [confirmedTransfers] still apply.
     */
    val notTransfers: Set<TransactionKey> = emptySet(),
) {
    override fun toString(): String = "OwnerDecisions(hidden)"
}

/** Which kind of owner decision went stale. */
enum class DecisionKind {
    CONFIRMED_TRANSFER,
    REJECTED_TRANSFER,
    CONFIRMED_REFUND_LINK,
    REJECTED_REFUND_LINK,
    MARKED_TRANSFER,
    GAP_REASON,
    NOT_TRANSFER,
}

/** An owner decision that matched nothing in this build, and was ignored. */
data class StaleDecision(val kind: DecisionKind, val keys: List<TransactionKey> = emptyList(), val gap: GapId? = null)

data class Ledger(
    /** In time order. Deterministic: the same events in any order give the same ledger. */
    val entries: List<LedgerEntry>,
    /** Two-sided and one-sided transfers, in the order of their earliest side. */
    val transfers: List<Transfer>,
    val gaps: List<Gap>,
    /** Uncounted messages (the name is historical): each with the one reason it is not counted. */
    val orphanEvidence: List<OrphanEvidence>,
    val review: List<ReviewItem>,
    /** Owner decisions that matched nothing, in a fixed order. Empty when every decision applied. */
    val staleDecisions: List<StaleDecision> = emptyList(),
)

/**
 * Builds the ledger. Pure: no clock, no I/O, no randomness, no logging.
 * Events of the same message key appearing twice are treated as one: the copy from the newest
 * parser version is taken, and if that copy is FAILED the message is ignored. Other FAILED
 * events are ignored too.
 */
interface LedgerBuilder {
    fun build(
        events: List<ParsedEvent>,
        own: OwnIdentity,
        settings: EngineSettings = EngineSettings(),
        decisions: OwnerDecisions = OwnerDecisions(),
    ): Ledger
}
