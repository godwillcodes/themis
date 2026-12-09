package codes.godwill.themis.ui.model

import codes.godwill.themis.core.balances.BalanceQuestion
import codes.godwill.themis.core.balances.BalanceQuestionReason

/** The owner's answer to the balance check on home. */
enum class BalanceCheckAnswer {
    /** The worked-out figure is right: it is stored as confirmed. */
    RIGHT,

    /** It is not: the owner types the real figure (or closes the box without one). */
    NOT_QUITE,

    /** "Ask me later": no question for this account for three days. */
    LATER,
}

/**
 * "Is your Absa balance about KSh 12,340 now?": the first account whose check is due (core
 * BalanceCheck decides), with the figure exactly as its balance card shows it.
 */
data class BalanceCheckUi(
    val account: AccountUi,
    val amount: UiMoney,
    /** When the figure last moved. */
    val asOfMs: Long?,
    val reason: BalanceQuestionReason,
) {
    override fun toString(): String = "BalanceCheckUi($account, $reason)"

    companion object {
        fun of(q: BalanceQuestion) = BalanceCheckUi(
            account = BalancesUiMapper.accountOf(q.account),
            amount = UiMoney(q.amount.minorUnits, q.amount.currency),
            asOfMs = q.asOfMs,
            reason = q.reason,
        )
    }
}
