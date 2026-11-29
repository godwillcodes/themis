package codes.godwill.themis.core

/** One of the owner's accounts. Only these carry a ledger. */
data class Account(val provider: Provider, val label: String) {
    /** The label may hold an account ending, so it is not printed. */
    override fun toString(): String = "Account(provider=$provider)"
}

/** One movement of money on one account, built from one or more events. */
data class Transaction(
    val key: TransactionKey,
    val account: Provider,
    val kind: EventKind,
    val status: EventStatus,
    val amount: Money,
    val fee: Money?,
    /** Best known time, in epoch milliseconds. */
    val occurredAtMs: Long,
    /** True when the time came from the phone and not from the message itself. */
    val timeIsApproximate: Boolean,
    val counterpartyName: String?,
    /** Every message this transaction was built from. */
    val eventKeys: List<MessageKey>,
    /** Earlier keys this transaction has also been known by, so labels still find it. */
    val aliases: List<TransactionKey> = emptyList(),
) {
    override fun toString(): String = "Transaction(key=$key, account=$account, kind=$kind, status=$status)"
}

/** Joins the two sides of a transfer between the owner's own accounts. */
data class TransferLink(val from: TransactionKey, val to: TransactionKey, val confirmed: Boolean) {
    override fun toString(): String = "TransferLink(from=$from, to=$to, confirmed=$confirmed)"
}

/** A place where the printed balances do not add up, which usually means a missing message. */
data class BalanceGap(
    val after: TransactionKey,
    val before: TransactionKey,
    val difference: Money,
    val reasonCode: String? = null,
) {
    override fun toString(): String = "BalanceGap(after=$after, before=$before, reason=$reasonCode)"
}
