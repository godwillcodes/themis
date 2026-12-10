package codes.godwill.themis.ui.model

import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import codes.godwill.themis.R
import codes.godwill.themis.ui.theme.SemanticRole
import java.time.LocalDate
import java.time.YearMonth

/*
 * Plain UI state. Screens take only these types, never engine types, so a screen can be
 * previewed and tested with made-up data, and the engine can change without touching a screen.
 * LedgerUiMapper builds them from the engine's Ledger.
 */

/** Money for display: integer minor units (cents) and an ISO currency code. Never a float. */
@Immutable
data class UiMoney(val minor: Long, val currency: String = KES) {
    val isKes: Boolean get() = currency == KES

    operator fun plus(other: UiMoney): UiMoney {
        require(currency == other.currency) { "Cannot add two currencies." }
        return UiMoney(Math.addExact(minor, other.minor), currency)
    }

    /** Amounts are private: never printed in a log or a failed test. */
    override fun toString(): String = "UiMoney($currency, hidden)"

    companion object {
        const val KES = "KES"
        val ZERO = UiMoney(0)

        /** For previews and tests: whole shillings. */
        fun ksh(shillings: Long) = UiMoney(shillings * 100)
    }
}

/** Which way money moved, for the sign and the spoken phrase. */
enum class Flow { IN, OUT, NONE }

/** How a transaction counts. One per engine Treatment; the mapper test proves none is missing. */
enum class TreatmentUi(@StringRes val label: Int, val role: SemanticRole) {
    SPENDING(R.string.treatment_spending, SemanticRole.MONEY_OUT),
    INCOME(R.string.treatment_income, SemanticRole.MONEY_IN),
    TRANSFER(R.string.treatment_transfer, SemanticRole.TRANSFER),
    PROBABLE_TRANSFER(R.string.treatment_probable_transfer, SemanticRole.TRANSFER),
    REFUND(R.string.treatment_refund, SemanticRole.MONEY_IN),
    UNCATEGORISED_REFUND(R.string.treatment_uncategorised_refund, SemanticRole.MONEY_IN),
    PENDING_HOLD(R.string.treatment_pending_hold, SemanticRole.PENDING),
    UNSETTLED_HOLD(R.string.treatment_unsettled_hold, SemanticRole.WARNING),
    DEBT_REPAYMENT(R.string.treatment_debt_repayment, SemanticRole.MONEY_OUT),
    DEBT_DISBURSEMENT(R.string.treatment_debt_disbursement, SemanticRole.MONEY_IN),
}

/** How an account's figures were checked. Shown as a badge next to the account. */
enum class Verification(@StringRes val label: Int, @StringRes val explanation: Int) {
    /** Every message prints a running balance and the app confirms the arithmetic. */
    BALANCE_CHECKED(R.string.verification_balance_checked, R.string.verification_balance_checked_explained),

    /** No balance is printed, so a missed or repeated alert cannot be detected from SMS alone. */
    FROM_ALERTS(R.string.verification_from_alerts, R.string.verification_from_alerts_explained),
}

enum class AccountUi(@StringRes val label: Int, val verification: Verification) {
    AIRTEL_MONEY(R.string.account_airtel_money, Verification.BALANCE_CHECKED),
    ABSA(R.string.account_absa, Verification.FROM_ALERTS),
    PESALINK(R.string.account_pesalink, Verification.FROM_ALERTS),
    KENYA_POWER(R.string.account_kenya_power, Verification.FROM_ALERTS),
}

/** What kind of message a transaction came from; the title when there is no counterparty name. */
enum class KindUi(@StringRes val label: Int) {
    SEND_TO_PERSON(R.string.kind_send_to_person),
    PAYMENT(R.string.kind_payment),
    RECEIPT(R.string.kind_receipt),
    BUNDLE_PURCHASE(R.string.kind_bundle),
    AIRTIME_TOP_UP(R.string.kind_airtime),
    CARD_DEBIT(R.string.kind_card_debit),
    ACCOUNT_DEBIT(R.string.kind_account_debit),
    ACCOUNT_CREDIT(R.string.kind_account_credit),
    REVERSAL(R.string.kind_reversal),
    MERCHANT_REFUND(R.string.kind_merchant_refund),
    EVIDENCE_SENT(R.string.kind_evidence_sent),
    EVIDENCE_RECEIVED(R.string.kind_evidence_received),
    ELECTRICITY_TOKEN(R.string.kind_electricity_token),
}

/**
 * One figure in the month summary. Each is exactly one figure of the engine's month totals
 * (core `totals(ledger, month)`, shillings), shown as the engine computed it, and opens exactly
 * the entries the engine lists behind it. [FOREIGN] is the engine's money out in each other
 * currency, kept out of shilling totals.
 */
enum class Figure(@StringRes val label: Int, val role: SemanticRole?) {
    MONEY_IN(R.string.figure_money_in, SemanticRole.MONEY_IN),
    MONEY_OUT(R.string.figure_money_out, SemanticRole.MONEY_OUT),
    PENDING(R.string.figure_pending, SemanticRole.PENDING),
    PENDING_INCOMING(R.string.figure_pending_incoming, SemanticRole.PENDING),
    FEES(R.string.figure_fees, SemanticRole.FEE),
    TRANSFERS_OUT(R.string.figure_transfers_out, SemanticRole.TRANSFER),
    TRANSFERS_IN(R.string.figure_transfers_in, SemanticRole.TRANSFER),
    PROBABLE_TRANSFERS_OUT(R.string.figure_probable_transfers_out, SemanticRole.TRANSFER),
    PROBABLE_TRANSFERS_IN(R.string.figure_probable_transfers_in, SemanticRole.TRANSFER),
    REFUNDS(R.string.figure_refunds, SemanticRole.MONEY_IN),
    UNLINKED_REFUNDS(R.string.figure_unlinked_refunds, SemanticRole.MONEY_IN),
    LOANS_REPAID(R.string.figure_loans_repaid, null),
    LOANS_RECEIVED(R.string.figure_loans_received, null),
    UNEXPLAINED(R.string.figure_unexplained, SemanticRole.WARNING),
    FOREIGN(R.string.figure_foreign, null),
}

/**
 * What a row's amount is, when a filtered list shows the part of a transaction that a figure
 * counts rather than the whole of it: its fee under Fees, the balance gap before it under
 * Unexplained. [of] is the whole transaction's amount, shown alongside so neither is mistaken
 * for the other.
 */
@Immutable
data class FigureShare(val figure: Figure, val of: UiMoney)

@Immutable
data class TransactionRowUi(
    /** The stored transaction key. Stable across rescans; never saved as is (see SelectionToken). */
    val key: String,
    /** Merchant or person, cleaned. Null when the message names nobody; [kind] is shown instead. */
    val title: String?,
    val kind: KindUi,
    val occurredAtMs: Long,
    /** The time came from the phone, not the message. Shown with a "≈". */
    val timeApproximate: Boolean,
    /** Always positive; [flow] says which way. */
    val amount: UiMoney,
    val flow: Flow,
    val treatment: TreatmentUi,
    val account: AccountUi,
    val fee: UiMoney? = null,
    val category: String? = null,
    val needsReview: Boolean = false,
    /** Which month-summary figures this row is part of. */
    val figures: Set<Figure> = emptySet(),
    /** Set only in a filtered list, when [amount] is the figure's part of the transaction. */
    val share: FigureShare? = null,
) {
    val pending: Boolean get() = treatment == TreatmentUi.PENDING_HOLD

    /**
     * Spending with no category: the row shows a quiet "Unlabelled" chip. Transfers, refunds,
     * holds and income are labelled by what they are, so they never show it.
     */
    val unlabelled: Boolean get() = category == null && treatment == TreatmentUi.SPENDING

    /** True when the engine counts this entry in the month's money in or money out. */
    val countedInOrOut: Boolean get() = Figure.MONEY_IN in figures || Figure.MONEY_OUT in figures

    /** Names, numbers, labels and amounts are private: never printed in a log or a failed test. */
    override fun toString(): String = "TransactionRowUi(hidden)"
}

enum class RelativeDay { TODAY, YESTERDAY }

@Immutable
data class DayGroupUi(
    val date: LocalDate,
    val relative: RelativeDay?,
    val rows: List<TransactionRowUi>,
    /**
     * Shilling spending that day (money out, pending included), for the day header. Null in a
     * filtered list, where the day's spending is not the figure being looked at.
     */
    val spent: UiMoney?,
) {
    override fun toString(): String = "DayGroupUi(hidden)"
}

@Immutable
data class AccountSummaryUi(val account: AccountUi, val transactionCount: Int, val gapCount: Int)

@Immutable
data class MonthSummaryUi(
    val month: YearMonth,
    /** The engine's shilling totals. A figure with nothing in it is absent. */
    val figures: Map<Figure, UiMoney>,
    /** The engine's entry keys behind each figure, in the engine's order, each key once. */
    val keys: Map<Figure, List<String>>,
    /** The engine's money out in each other currency, one per currency, kept out of shilling totals. */
    val foreign: List<UiMoney>,
    val accounts: List<AccountSummaryUi>,
    /**
     * What each figure counts of each entry behind it: the sum of the engine's lines for that key.
     * The whole amount for most figures; the fee under Fees; the gap before it under Unexplained.
     */
    val amounts: Map<Figure, Map<String, UiMoney>> = emptyMap(),
    /**
     * The month's transfers paired only because an Airtel Money receipt names the bank as its
     * sender: almost always the owner's own top-up, but a friend's send from their Absa account
     * minutes after an Absa debit of the same amount would pair the same way. Shown under
     * "Set aside" with a note and "Not a transfer".
     */
    val bankNameMatches: List<BankNameMatchUi> = emptyList(),
) {
    fun total(f: Figure): UiMoney = figures[f] ?: UiMoney.ZERO
    fun count(f: Figure): Int = keys[f]?.size ?: 0

    override fun toString(): String = "MonthSummaryUi($month, hidden)"
}

/** One transfer paired on the bank's name: its amount, the day the money arrived, and the entry keys of its sides. */
@Immutable
data class BankNameMatchUi(val amount: UiMoney, val date: java.time.LocalDate, val keys: List<String>) {
    override fun toString(): String = "BankNameMatchUi(hidden)"
}

@Immutable
data class MonthOverviewUi(
    val summary: MonthSummaryUi,
    val days: List<DayGroupUi>,
    val today: LocalDate,
    val reviewCount: Int,
    val canGoBack: Boolean = true,
    val canGoForward: Boolean = false,
    /** "Where your money came from": the month's income by payer; null when the month has none. */
    val incomeSources: IncomeSourcesUi? = null,
) {
    val isEmpty: Boolean get() = days.isEmpty()

    /**
     * The days, keeping only the rows the engine lists behind [figure], each showing what the
     * figure counts of it, so the amounts on screen add up to the figure. Day headers carry no
     * spending total in a filtered list.
     */
    fun filtered(figure: Figure?): List<DayGroupUi> {
        if (figure == null) return days
        val keys = summary.keys[figure].orEmpty().toSet()
        val amounts = summary.amounts[figure].orEmpty()
        return days.mapNotNull { d ->
            val rows = d.rows.filter { it.key in keys }.map { row ->
                val part = amounts[row.key] ?: return@map row
                if (part == row.amount) row else row.copy(amount = part, share = FigureShare(figure, row.amount))
            }
            if (rows.isEmpty()) null else d.copy(rows = rows, spent = null)
        }
    }

    /**
     * The days, keeping only the rows on [account] (what a balance card opens), each shown whole.
     * Day headers carry no spending total, as in any filtered list.
     */
    fun onAccount(account: AccountUi): List<DayGroupUi> = days.mapNotNull { d ->
        val rows = d.rows.filter { it.account == account }
        if (rows.isEmpty()) null else d.copy(rows = rows, spent = null)
    }

    override fun toString(): String = "MonthOverviewUi(${summary.month}, hidden)"
}

@Immutable
data class TransactionDetailUi(
    val row: TransactionRowUi,
    val counterpartyNumber: String? = null,
    val institution: String? = null,
    val reference: String? = null,
    val location: String? = null,
    val countryCode: String? = null,
    val balanceAfter: UiMoney? = null,
    val energyWh: Long? = null,
    /** How many messages this transaction was built from. */
    val messageCount: Int,
    /** Template names of those messages, such as "airtel.send_to_person". Never message text. */
    val templates: List<String>,
    /** The other side of a transfer, when it is in the ledger. */
    val transferPartner: TransactionRowUi? = null,
    /** The debit a refund undoes. */
    val refundOf: TransactionRowUi? = null,
    val reviews: List<ReviewKind> = emptyList(),
    /**
     * Who paid, for income: the payer's printed name, or null when the texts name nobody (an Absa
     * credit alert alone). Only meaningful when [paidIn] is true.
     */
    val payer: String? = null,
    /** True for income, where the detail says who it came from (or plainly that no name was printed). */
    val paidIn: Boolean = false,
    /** Unlabelled money to someone never paid before: the screen asks "Was this a ride?" first. */
    val askRide: Boolean = false,
) {
    override fun toString(): String = "TransactionDetailUi(hidden)"
}

/** The review queue's sections, in the order they are shown. */
enum class ReviewGroup(@StringRes val title: Int, @StringRes val explanation: Int, val role: SemanticRole) {
    UNKNOWN_MESSAGES(R.string.review_group_unknown, R.string.review_group_unknown_explained, SemanticRole.WARNING),
    PROBABLE_TRANSFERS(R.string.review_group_probable_transfers, R.string.review_group_probable_transfers_explained, SemanticRole.TRANSFER),
    ONE_SIDED_TRANSFERS(R.string.review_group_one_sided, R.string.review_group_one_sided_explained, SemanticRole.TRANSFER),
    TRANSFERS_THAT_DONT_FIT(R.string.review_group_transfer_amounts, R.string.review_group_transfer_amounts_explained, SemanticRole.WARNING),
    UNCONFIRMED_REFUNDS(R.string.review_group_refunds, R.string.review_group_refunds_explained, SemanticRole.MONEY_IN),
    BALANCE_GAPS(R.string.review_group_gaps, R.string.review_group_gaps_explained, SemanticRole.WARNING),
    CONFLICTING_MESSAGES(R.string.review_group_conflicting, R.string.review_group_conflicting_explained, SemanticRole.WARNING),
    UNSETTLED_HOLDS(R.string.review_group_unsettled, R.string.review_group_unsettled_explained, SemanticRole.PENDING),
    UNMATCHED_EVIDENCE(R.string.review_group_evidence, R.string.review_group_evidence_explained, SemanticRole.PENDING),
}

enum class ReviewAction(@StringRes val label: Int) {
    CONFIRM_TRANSFER(R.string.action_confirm_transfer),
    NOT_A_TRANSFER(R.string.action_not_transfer),
    CONFIRM_LINK(R.string.action_confirm_link),
    NOT_LINKED(R.string.action_not_linked),
    EXPLAIN_GAP(R.string.action_explain_gap),
    SHOW_MESSAGE(R.string.action_show_message),
    CHOOSE_ENTRY(R.string.action_choose_entry),
    LEAVE_AS_IS(R.string.action_leave_as_is),
}

/** One kind of review item: each engine ReviewReason, plus unknown messages from the classifier. */
enum class ReviewKind(
    @StringRes val label: Int,
    val group: ReviewGroup,
    val primary: ReviewAction,
    val secondary: ReviewAction,
) {
    UNKNOWN_MESSAGE(R.string.review_unknown_message, ReviewGroup.UNKNOWN_MESSAGES, ReviewAction.SHOW_MESSAGE, ReviewAction.LEAVE_AS_IS),
    AMBIGUOUS_TRANSFER(R.string.review_ambiguous_transfer, ReviewGroup.PROBABLE_TRANSFERS, ReviewAction.CHOOSE_ENTRY, ReviewAction.NOT_A_TRANSFER),
    UNCONFIRMED_TRANSFER(R.string.review_unconfirmed_transfer, ReviewGroup.PROBABLE_TRANSFERS, ReviewAction.CONFIRM_TRANSFER, ReviewAction.NOT_A_TRANSFER),
    ONE_SIDED_TRANSFER(R.string.review_one_sided_transfer, ReviewGroup.ONE_SIDED_TRANSFERS, ReviewAction.CONFIRM_TRANSFER, ReviewAction.NOT_A_TRANSFER),
    UNCONFIRMED_REFUND_LINK(R.string.review_unconfirmed_refund, ReviewGroup.UNCONFIRMED_REFUNDS, ReviewAction.CONFIRM_LINK, ReviewAction.NOT_LINKED),
    BALANCE_GAP(R.string.review_balance_gap, ReviewGroup.BALANCE_GAPS, ReviewAction.EXPLAIN_GAP, ReviewAction.LEAVE_AS_IS),
    UNSETTLED_HOLD(R.string.review_unsettled_hold, ReviewGroup.UNSETTLED_HOLDS, ReviewAction.LEAVE_AS_IS, ReviewAction.SHOW_MESSAGE),
    AMBIGUOUS_EVIDENCE(R.string.review_ambiguous_evidence, ReviewGroup.UNMATCHED_EVIDENCE, ReviewAction.SHOW_MESSAGE, ReviewAction.LEAVE_AS_IS),
    EVIDENCE_WITHOUT_ALERT(R.string.review_evidence_without_alert, ReviewGroup.UNMATCHED_EVIDENCE, ReviewAction.SHOW_MESSAGE, ReviewAction.LEAVE_AS_IS),
    CONFLICTING_MERGE(R.string.review_conflicting_merge, ReviewGroup.CONFLICTING_MESSAGES, ReviewAction.SHOW_MESSAGE, ReviewAction.LEAVE_AS_IS),
    TRANSFER_PAIR_IMPOSSIBLE(R.string.review_transfer_amounts_differ, ReviewGroup.TRANSFERS_THAT_DONT_FIT, ReviewAction.NOT_A_TRANSFER, ReviewAction.LEAVE_AS_IS),
}

/** Why a balance does not add up, as the owner answers it. [code] is what the engine stores. */
enum class GapReasonUi(val code: String, @StringRes val label: Int) {
    MISSING_MESSAGE("missing_message", R.string.gap_reason_missing_message),
    NO_MESSAGE_SENT("no_message_sent", R.string.gap_reason_no_message_sent),
    NOT_SURE("not_sure", R.string.gap_reason_not_sure),
}

@Immutable
data class ReviewItemUi(
    /** Stable id for list keys and saved state: the reason plus the keys it names. */
    val id: String,
    val kind: ReviewKind,
    /** The ledger entries involved, as rows. Empty for an unknown message. */
    val entries: List<TransactionRowUi>,
    /** For a balance gap: printed balance minus expected. Negative means money left unexplained. */
    val gapDifference: UiMoney? = null,
    /** For a balance gap: the engine's GapId, which the owner's reason is keyed on. */
    val gapId: String? = null,
    /**
     * For a pair of one money-out and one money-in entry: what left less what arrived, when not
     * zero. On a probable transfer it is the bank's charge that stays a fee once confirmed; on a
     * pair whose amounts cannot be one move, how far apart they are (negative: more arrived).
     */
    val transferGap: UiMoney? = null,
    /** For such a pair: which sentence says what the gap means, or why the pair can't be one move. */
    val transferNote: TransferNote? = null,
    /** The messages to show for "show message": those the item names, else those behind its entries. */
    val messageKeys: List<String> = emptyList(),
    /** How many messages the item names directly (unknown or unmatched messages). */
    val messageCount: Int = 0,
    /** For an unknown message: when it arrived, and which allowed sender sent it. */
    val receivedAtMs: Long? = null,
    val sender: String? = null,
) {
    override fun toString(): String = "ReviewItemUi($kind, hidden)"
}

@Immutable
data class ReviewSectionUi(val group: ReviewGroup, val items: List<ReviewItemUi>) {
    override fun toString(): String = "ReviewSectionUi($group, ${items.size} items)"
}

@Immutable
data class ReviewQueueUi(val sections: List<ReviewSectionUi>) {
    val count: Int get() = sections.sumOf { it.items.size }
    val isEmpty: Boolean get() = count == 0

    override fun toString(): String = "ReviewQueueUi($count items)"
}

@Immutable
data class CategoryUi(val id: String, val name: String, val parent: String? = null, val isOwn: Boolean = false) {
    /** "Transport › Ride-hailing" */
    val path: String get() = if (parent == null) name else "$parent › $name"

    /** An own category's name is the owner's text: never printed in a log or a failed test. */
    override fun toString(): String = "CategoryUi($id${if (isOwn) ", own, hidden" else ", $name"})"
}

/** A heading of the category list. [id] is the top-level category ID ("food"), or [Categories.OWN_GROUP_ID]. */
@Immutable
data class CategoryGroupUi(val name: String, val children: List<CategoryUi>, val id: String = name) {
    override fun toString(): String = "CategoryGroupUi($id, $children)"
}

/**
 * What the pickers offer, shared by the transaction picker and the first-run group picker:
 * [groups] on offer, the [parents] an own category can go under, and [takenNames] a new name must
 * differ from (private: the owner's names are in it).
 */
@Immutable
data class CategoryChoicesUi(
    val groups: List<CategoryGroupUi> = emptyList(),
    val parents: List<CategoryGroupUi> = emptyList(),
    val takenNames: Set<String> = emptySet(),
) {
    override fun toString(): String = "CategoryChoicesUi(groups=${groups.size}, hidden)"
}

/** A category the owner is making in the picker: its [name] and the group it goes under ([parentId], null on its own). */
@Immutable
data class NewCategoryUi(val name: String, val parentId: String?) {
    override fun toString(): String = "NewCategoryUi($parentId, hidden)"
}

/** Whether an answer for a person applies from now on, or the app asks again next time. */
enum class PersonRule { ALWAYS, ASK_EACH_TIME }

/** What "what was this for?" is being asked about: one transaction, or a whole group in the first-run pass. */
@Immutable
sealed interface PickerSubject {
    data class Transaction(val row: TransactionRowUi) : PickerSubject {
        override fun toString(): String = "Transaction(hidden)"
    }

    data class Group(val group: FirstRunGroupUi) : PickerSubject {
        override fun toString(): String = "Group(hidden)"
    }
}

@Immutable
data class CategoryPickerUi(
    val subject: PickerSubject,
    /** The likeliest categories, likeliest first, at most three. One tap answers. */
    val suggestions: List<CategoryUi>,
    /** What is on offer. Empty by default: the whole built-in list is never offered, only what the data shows. */
    val groups: List<CategoryGroupUi> = emptyList(),
    /** True when the counterparty is a person, so the app also asks "always this?". */
    val isPerson: Boolean = false,
    val selectedId: String? = null,
    /** For a person: the "always this?" answer to start from (the one chosen before, or "always" for a first answer). */
    val personRule: PersonRule? = if (isPerson) PersonRule.ALWAYS else null,
    /** For a person: no answer was given for them yet, so "always this?" is asked for the first time. */
    val firstAnswerForPerson: Boolean = isPerson,
    /** The groups an own category can be made under ("Add your own category"). */
    val parents: List<CategoryGroupUi> = emptyList(),
    /** Names a new category must differ from. Private. */
    val takenNames: Set<String> = emptySet(),
) {
    constructor(
        transaction: TransactionRowUi,
        suggestions: List<CategoryUi>,
        groups: List<CategoryGroupUi> = emptyList(),
        isPerson: Boolean = false,
        selectedId: String? = null,
        parents: List<CategoryGroupUi> = emptyList(),
        takenNames: Set<String> = emptySet(),
    ) : this(PickerSubject.Transaction(transaction), suggestions, groups, isPerson, selectedId, parents = parents, takenNames = takenNames)

    /** The transaction being labelled, or null for a group. */
    val transaction: TransactionRowUi? get() = (subject as? PickerSubject.Transaction)?.row

    override fun toString(): String = "CategoryPickerUi(hidden)"
}

/**
 * The SMS permission, as the onboarding screen needs to know it.
 *
 * [DENIED_PERMANENTLY] covers every case where Android may no longer show its prompt: a second
 * refusal, "don't ask again", or a dismissed prompt that left no rationale due. Android does not
 * say which, so the screen offers settings first and keeps "Allow" next to it, in case the prompt
 * does still appear.
 */
enum class PermissionState { NOT_ASKED, DENIED, DENIED_PERMANENTLY, GRANTED }

@Immutable
data class OnboardingUi(
    /** The allowed senders, by display name. Only these are ever read. */
    val senders: List<String>,
    val permission: PermissionState = PermissionState.NOT_ASKED,
)

/**
 * The optional question about the owner's own accounts: asked once after SMS access, and open
 * again whenever the owner chooses "Your accounts" from the month screen ([isEdit]), prefilled
 * with what is saved.
 */
@Immutable
data class AccountsPromptUi(
    val absaEnding: String = "",
    val airtelNumber: String = "",
    val isEdit: Boolean = false,
) {
    override fun toString(): String = "AccountsPromptUi(isEdit=$isEdit, hidden)"
}

/** Why the last check for new messages did not finish. Each has its own copy and action. */
enum class ScanProblem(@StringRes val title: Int, @StringRes val body: Int, @StringRes val action: Int, val retryHelps: Boolean) {
    /** The SMS provider failed, or storing failed, or the ledger could not be rebuilt. Worth trying again. */
    READ_FAILED(R.string.scan_failed_title, R.string.scan_failed_body, R.string.retry, retryHelps = true),

    /**
     * The key the app recognises messages by no longer matches the one the ledger was built with.
     * Trying again changes nothing; the action opens the app's settings page.
     */
    KEY_UNAVAILABLE(R.string.scan_key_title, R.string.scan_key_body, R.string.scan_key_action, retryHelps = false),
}

/** A banner over the month: the last check failed, or nothing has been read for over a day. */
sealed interface ScanBanner {
    data class Failed(val problem: ScanProblem) : ScanBanner
    data class Stale(val lastSuccessAtMs: Long) : ScanBanner
}

/** How current the ledger is, from the data layer's scan status. Times only, nothing private. */
@Immutable
data class ScanHealthUi(
    /** When a check last finished without a problem. Null before the first. */
    val lastSuccessAtMs: Long? = null,
    /** Why the latest check failed, when it did. Null when it succeeded, was cancelled or is unknown. */
    val problem: ScanProblem? = null,
    /** A check is running now. */
    val running: Boolean = false,
) {
    /**
     * The banner to show at [nowMs]: a failure first; otherwise a warning when the last good check
     * is over [STALE_AFTER_MS] old. None while a check is running and nothing has failed.
     */
    fun banner(nowMs: Long): ScanBanner? {
        problem?.let { return ScanBanner.Failed(it) }
        if (running) return null
        val last = lastSuccessAtMs ?: return null
        return if (nowMs - last > STALE_AFTER_MS) ScanBanner.Stale(last) else null
    }

    companion object {
        /** The background check runs daily; a day without one means it is not running. */
        const val STALE_AFTER_MS = 24 * 60 * 60 * 1000L
    }
}

/** A message's text, read live from the phone's inbox for the owner to see. Never stored. */
@Immutable
sealed interface MessagePreviewUi {
    data object Loading : MessagePreviewUi
    data class Found(val texts: List<String>) : MessagePreviewUi {
        override fun toString(): String = "Found(hidden)"
    }
    /** Deleted from the phone, or a one-time code that is never shown. */
    data object Gone : MessagePreviewUi
    data object NoPermission : MessagePreviewUi
    data object Unavailable : MessagePreviewUi
}

/** Something being loaded. Each screen designs all three states. */
sealed interface LoadState<out T> {
    data object Loading : LoadState<Nothing>
    data class Failed(val reason: FailureReason) : LoadState<Nothing>
    data class Ready<T>(val value: T) : LoadState<T>
}

enum class FailureReason(@StringRes val title: Int, @StringRes val body: Int) {
    PERMISSION_MISSING(R.string.error_permission_title, R.string.error_permission_body),
    READ_FAILED(R.string.error_read_title, R.string.error_read_body),
    /** See [ScanProblem.KEY_UNAVAILABLE]. Trying again does not help, so its action opens settings. */
    KEY_UNAVAILABLE(R.string.error_key_title, R.string.error_key_body),
    /** No data layer source for insights is wired into this build. */
    INSIGHTS_UNAVAILABLE(R.string.insights_unavailable_title, R.string.insights_unavailable_body),
}

/** What the review screen says under a pair answered as one move. */
enum class TransferNote {
    /** A probable transfer: the charge in [ReviewItemUi.transferGap] stays as the bank's fee. */
    FEE,
    /** Further apart than any bank charge. */
    TOO_BIG,
    /** More came in than went out. */
    MORE_IN,
    /** The payment printed its own fee, so its amount must match what arrived. */
    PRINTED_FEE,
    /** Two currencies. */
    TWO_CURRENCIES,
    /** Both on one account. */
    SAME_ACCOUNT,
    /** One side is a kind of payment that never moves money between accounts. */
    NOT_A_TRANSFER_KIND,
}
