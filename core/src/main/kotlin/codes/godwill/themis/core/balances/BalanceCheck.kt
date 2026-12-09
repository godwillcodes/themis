package codes.godwill.themis.core.balances

import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.engine.Ledger
import java.time.Instant

/*
 * The balance check: Themis works an account's balance out from its history, then now and again asks
 * the owner whether the figure is right ("Is your Absa balance about KSh 12,340 now?").
 *
 * Why it asks: a worked-out balance is only as good as the texts behind it. Money from M-PESA shows
 * up (as a receipt on Airtel Money, as a credit on Absa), but money that moves outside these accounts
 * with no text, a charge the bank never texts about, or a text that never arrived makes the figure
 * drift. The owner's answer pins it again.
 *
 * Pure: no clock (the caller passes "now"), no I/O, no logging. The home card and the notifications
 * both decide through [BalanceCheck.due], so they can never disagree about whether to ask.
 */

/**
 * What the app remembers about asking for one account. Stored by the app (it is not a balance);
 * both fields null when it has never asked.
 */
data class BalanceCheckRecord(
    val account: Provider,
    /** The last time the owner answered the check for this account (any answer). */
    val lastAnsweredAtMs: Long? = null,
    /** "Ask me later": no question for this account before this moment. */
    val snoozedUntilMs: Long? = null,
) {
    override fun toString(): String = "BalanceCheckRecord($account)"
}

/** Why the check is due. */
enum class BalanceQuestionReason {
    /** The owner has never given or confirmed this account's balance. */
    NEVER_CONFIRMED,

    /** The last figure the owner gave or confirmed is more than [BalanceCheck.RECHECK_AFTER_DAYS] days old. */
    CONFIRMATION_OLD,

    /** Since the last figure the owner gave or confirmed, the printed balances stopped adding up (a gap). */
    GAP_SINCE,
}

/** One question to put to the owner: "Is your [account] balance about [amount] now?" */
data class BalanceQuestion(
    val account: Provider,
    /** The worked-out figure, exactly as the balance card shows it. */
    val amount: Money,
    /** When that figure last moved. */
    val asOfMs: Long?,
    val reason: BalanceQuestionReason,
) {
    override fun toString(): String = "BalanceQuestion($account, $reason)"
}

object BalanceCheck {

    /** A confirmation older than this is asked again. */
    const val RECHECK_AFTER_DAYS = 7L

    /** "Ask me later" waits this long. */
    const val SNOOZE_DAYS = 3L

    private const val DAY_MS = 24L * 60 * 60 * 1000

    /**
     * The question to ask about one account now, or null when there is none.
     *
     * Asks only when all of these hold:
     *  - a figure is known and it is worked out, not printed: confidence [BalanceConfidence.DERIVED]
     *    or [BalanceConfidence.STALE] (a printed or just-confirmed balance needs no check, and an
     *    unknown one has no figure to ask about: the balance card asks the owner to type it);
     *  - the owner has never given or confirmed a figure ([lastConfirmedAtMs] null), or the last one is
     *    more than [RECHECK_AFTER_DAYS] days old, or [gapSinceConfirmed];
     *  - the owner has not answered for this account earlier the same day (Nairobi time): never more
     *    than once per account per day;
     *  - it is not snoozed ("Ask me later" sets [BalanceCheckRecord.snoozedUntilMs], [SNOOZE_DAYS] on).
     *
     * @param lastConfirmedAtMs the latest balance the owner typed or confirmed for the account
     *   ([BalanceAnchor.atMs]); see [lastConfirmedAtMs] to read it from the anchors.
     * @param gapSinceConfirmed true when the ledger found a balance gap on the account after that
     *   moment; see [gapSince].
     */
    fun due(
        view: AccountBalance,
        lastConfirmedAtMs: Long?,
        gapSinceConfirmed: Boolean,
        record: BalanceCheckRecord?,
        nowMs: Long,
    ): BalanceQuestion? {
        val amount = view.amount ?: return null
        if (view.confidence != BalanceConfidence.DERIVED && view.confidence != BalanceConfidence.STALE) return null
        val reason = when {
            lastConfirmedAtMs == null -> BalanceQuestionReason.NEVER_CONFIRMED
            gapSinceConfirmed -> BalanceQuestionReason.GAP_SINCE
            nowMs - lastConfirmedAtMs > RECHECK_AFTER_DAYS * DAY_MS -> BalanceQuestionReason.CONFIRMATION_OLD
            else -> return null
        }
        if (record != null) {
            val snoozed = record.snoozedUntilMs
            if (snoozed != null && nowMs < snoozed) return null
            val answered = record.lastAnsweredAtMs
            if (answered != null && answered <= nowMs && sameDay(answered, nowMs)) return null
        }
        return BalanceQuestion(view.account, amount, view.asOfMs, reason)
    }

    /**
     * Every account's question, in the order the balance cards show them, from the same inputs the
     * cards are built from. The app shows the first; a notification may name any.
     */
    fun dueAll(
        ledger: Ledger,
        overview: BalanceOverview,
        anchors: List<BalanceAnchor>,
        records: List<BalanceCheckRecord>,
        nowMs: Long,
    ): List<BalanceQuestion> = overview.accounts.mapNotNull { v ->
        val account = v.current.account
        val confirmed = lastConfirmedAtMs(anchors, account, nowMs)
        due(v.current, confirmed, gapSince(ledger, account, confirmed), records.lastOrNull { it.account == account }, nowMs)
    }

    /** The moment of the latest figure the owner typed or confirmed for [account], up to [nowMs]. */
    fun lastConfirmedAtMs(anchors: List<BalanceAnchor>, account: Provider, nowMs: Long): Long? =
        anchors.filter { it.account == account && it.atMs <= nowMs }.maxOfOrNull { it.atMs }

    /**
     * True when the ledger has a balance gap on [account] whose later entry is after [sinceMs] (any
     * gap when [sinceMs] is null) that the owner has not explained: the printed balances stopped
     * adding up, so the figure may be off. Only Airtel Money prints balances, so only it has gaps.
     */
    fun gapSince(ledger: Ledger, account: Provider, sinceMs: Long?): Boolean {
        val byKey = ledger.entries.associateBy { it.key }
        return ledger.gaps.any { g ->
            // A gap the owner has explained is settled; it is no reason to ask again.
            if (g.reasonCode != null) return@any false
            val e = byKey[g.before] ?: return@any false
            e.account == account && (sinceMs == null || e.occurredAtMs > sinceMs)
        }
    }

    /** "Ask me later": the moment the snooze ends. */
    fun snoozeUntil(nowMs: Long): Long = nowMs + SNOOZE_DAYS * DAY_MS

    /**
     * "Right": the anchor to store, the figure the owner was shown, confirmed at [nowMs] and marked as
     * confirmed rather than typed. From then on the account's confidence is [BalanceConfidence.CONFIRMED]
     * until something moves.
     */
    fun confirm(question: BalanceQuestion, nowMs: Long): BalanceAnchor =
        BalanceAnchor(question.account, question.amount, nowMs, confirmed = true)

    private fun sameDay(a: Long, b: Long): Boolean =
        Instant.ofEpochMilli(a).atZone(NAIROBI).toLocalDate() == Instant.ofEpochMilli(b).atZone(NAIROBI).toLocalDate()
}
