package codes.godwill.themis.core.engine

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider

/**
 * What two entries must be to be one move between the owner's own accounts, whoever says so: the
 * engine pairing on its own, the owner on the review screen, or the AI chat on the owner's word.
 * One place, so the chat can never confirm a pair the engine would refuse to honour.
 */
object TransferPairs {

    /** Why two entries cannot be confirmed as one move. */
    enum class Problem {
        /** One side is a kind of entry that never moves money between the owner's accounts (a card payment, say). */
        NOT_A_TRANSFER_KIND,

        /** Both sides are on the same account: money cannot move from an account to itself. */
        SAME_ACCOUNT,

        /** Further apart in time than any late alert ([EngineSettings.lateMatchWindowMs]). */
        TOO_FAR_APART,

        /** More arrived than left, the gap is bigger than a bank charge, or two currencies. */
        AMOUNTS_DIFFER,
    }

    /** An entry kind that can be one side of a move between the owner's accounts. */
    fun capable(account: Provider, kind: EventKind): Boolean = when (account) {
        Provider.ABSA -> kind == EventKind.ACCOUNT_DEBIT || kind == EventKind.ACCOUNT_CREDIT
        Provider.AIRTEL_MONEY -> kind in AIRTEL_KINDS
        else -> false
    }

    /**
     * True when [out] can carry [into] plus the bank's charge: one currency, and [out] larger by
     * nothing or by at most [feeLimitMinor]. More arriving than left is never one move.
     */
    fun amountsFit(out: Money, into: Money, feeLimitMinor: Long, feePrinted: Boolean = false): Boolean {
        if (out.currency != into.currency) return false
        val diff = out.minorUnits - into.minorUnits
        // A side that printed its own fee has no charge hidden inside: what left must be what arrived.
        return if (feePrinted) diff == 0L else diff in 0..feeLimitMinor
    }

    /**
     * The money-out side as printed, and whether it printed its own fee. A charge the engine took
     * out of the printed amount ([LedgerEntry.feeInferred]) goes back in; any other fee was printed
     * beside the amount. Absa never prints a fee, so a fee on an Absa entry is always taken out:
     * that holds for a ledger read back from the app's database, which does not keep the flag.
     */
    fun printedOut(out: LedgerEntry): Pair<Money, Boolean> {
        val fee = out.fee?.takeIf { it.minorUnits != 0L && it.currency == out.amount.currency }
        return when {
            fee == null -> out.amount to false
            out.feeInferred || out.account == Provider.ABSA -> Money(Math.addExact(out.amount.minorUnits, fee.minorUnits), out.amount.currency) to false
            else -> out.amount to true
        }
    }

    /**
     * Null when [out] (money out) and [into] (money in) can be confirmed as one move: both of a
     * kind that moves money between accounts, on two different accounts, within the late window of
     * each other, and with amounts that fit ([amountsFit], judged on the debit as printed: see
     * [printedOut]). Otherwise the first problem found. The engine holds an owner-confirmed pair
     * to the same kind, account and amount rules (not the window: the owner may pair a late alert).
     */
    fun problem(out: LedgerEntry, into: LedgerEntry, settings: EngineSettings = EngineSettings()): Problem? = when {
        !capable(out.account, out.kind) || !capable(into.account, into.kind) -> Problem.NOT_A_TRANSFER_KIND
        out.account == into.account -> Problem.SAME_ACCOUNT
        Math.abs(out.occurredAtMs - into.occurredAtMs) > settings.lateMatchWindowMs -> Problem.TOO_FAR_APART
        printedOut(out).let { (amount, feePrinted) -> !amountsFit(amount, into.amount, settings.transferFeeLimitMinor, feePrinted) } -> Problem.AMOUNTS_DIFFER
        else -> null
    }

    private val AIRTEL_KINDS = setOf(EventKind.RECEIPT, EventKind.PAYMENT, EventKind.SEND_TO_PERSON)
}
