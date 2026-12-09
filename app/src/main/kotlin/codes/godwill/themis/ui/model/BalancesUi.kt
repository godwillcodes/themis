package codes.godwill.themis.ui.model

import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.balances.AccountBalanceView
import codes.godwill.themis.core.balances.BalanceConfidence
import codes.godwill.themis.core.balances.BalanceOverview
import codes.godwill.themis.core.balances.BalanceSource
import codes.godwill.themis.core.balances.OpeningSource
import codes.godwill.themis.core.balances.ReconciliationStatus

/** How far to trust a balance, as the card shows it in form (a seal, a half disc, a faded ring). */
enum class BalanceTrust {
    /** The latest text printed it. */
    PRINTED,

    /** Worked out from a printed (or the owner's) balance and the texts since. */
    WORKED_OUT,

    /** Known, but nothing heard from the account for a week or more. */
    STALE,

    /** No balance yet. */
    UNKNOWN,
}

/** Whether a month's balances add up. */
enum class MonthCheck {
    /** Opening plus movements equals the closing balance a text printed. */
    ADDS_UP,

    /** They do not: [AccountMonthUi.gap] moved with no text to explain it. */
    GAP,

    /** Both ends known, but no text this month printed a balance to check against. */
    NOT_CHECKED,

    /** A payment in another currency is in the month, so it cannot be checked in shillings. */
    OTHER_CURRENCY,

    /** An end is not known. */
    UNKNOWN,
}

/** One line of an account's month on its card, and which way it moves the balance. */
enum class MonthLineKind(val sign: Int) {
    /** Money in from anyone but the owner's own accounts. */
    IN(+1),

    /** Moved in from another of the owner's accounts. */
    MOVED_IN(+1),

    /** Money out to anyone but the owner's own accounts. */
    OUT(-1),

    /** Moved out to another of the owner's accounts. */
    MOVED_OUT(-1),
    FEES(-1),
}

data class MonthLine(val kind: MonthLineKind, val amount: UiMoney) {
    override fun toString(): String = "MonthLine($kind, hidden)"
}

/** One account over the month on screen. Every figure is the engine's, through [codes.godwill.themis.core.balances.Balances]. */
data class AccountMonthUi(
    val opening: UiMoney? = null,
    /** True when the opening balance was worked back from the first balance of the month (nothing earlier known). */
    val openingWorkedBack: Boolean = false,
    val closing: UiMoney? = null,
    /** The month has not ended, so the closing balance is "so far". */
    val soFar: Boolean = true,
    val moneyIn: UiMoney = UiMoney.ZERO,
    val moneyOut: UiMoney = UiMoney.ZERO,
    val fees: UiMoney = UiMoney.ZERO,
    val transfersIn: UiMoney = UiMoney.ZERO,
    val transfersOut: UiMoney = UiMoney.ZERO,
    /** Closing minus opening. */
    val net: UiMoney? = null,
    val check: MonthCheck = MonthCheck.UNKNOWN,
    /** For [MonthCheck.GAP]: closing minus what the texts add up to. Negative: money left with no text. */
    val gap: UiMoney? = null,
) {
    /**
     * The lines the card shows between the opening and the closing balance, in order. In and Out
     * always show; moves between the owner's own accounts and fees only when not zero. They split
     * the engine's totals exactly ([moneyIn] = In + Moved in, [moneyOut] = Out + Moved out), so
     * opening + the lines = closing whenever [check] is [MonthCheck.ADDS_UP]: a reader can do the sum.
     */
    val lines: List<MonthLine>
        get() = buildList {
            add(MonthLine(MonthLineKind.IN, UiMoney(Math.subtractExact(moneyIn.minor, transfersIn.minor), moneyIn.currency)))
            if (transfersIn.minor != 0L) add(MonthLine(MonthLineKind.MOVED_IN, transfersIn))
            add(MonthLine(MonthLineKind.OUT, UiMoney(Math.subtractExact(moneyOut.minor, transfersOut.minor), moneyOut.currency)))
            if (transfersOut.minor != 0L) add(MonthLine(MonthLineKind.MOVED_OUT, transfersOut))
            if (fees.minor != 0L) add(MonthLine(MonthLineKind.FEES, fees))
        }

    /** The opening balance plus every line, in minor units; null when the opening is not known or a currency differs. */
    val linesEnd: UiMoney?
        get() {
            val start = opening ?: return null
            if (lines.any { it.amount.currency != start.currency }) return null
            return UiMoney(lines.fold(start.minor) { sum, l -> Math.addExact(sum, l.kind.sign * l.amount.minor) }, start.currency)
        }

    override fun toString(): String = "AccountMonthUi($check)"
}

/** One account's balance card. */
data class AccountBalanceUi(
    val account: AccountUi,
    /** Null when no balance is known: the card says so and shows no figure. */
    val amount: UiMoney? = null,
    val trust: BalanceTrust = BalanceTrust.UNKNOWN,
    /** The figure starts from a balance the owner gave, not one a text printed. */
    val ownerSet: Boolean = false,
    /**
     * The owner confirmed the worked-out figure (the balance check's "Right") and nothing has moved
     * since: drawn with the printed seal, and said as "You checked it".
     */
    val confirmed: Boolean = false,
    /** When the figure last moved. */
    val asOfMs: Long? = null,
    /** The latest text of any kind on the account. */
    val lastMessageAtMs: Long? = null,
    /** Texts since the last printed (or given) balance that were added to it. */
    val movementsSince: Int = 0,
    /** Movements in another currency the figure leaves out. */
    val leftOut: Int = 0,
    /** Texts on the account in all; 0 means nothing has arrived yet. */
    val entries: Int = 0,
    val month: AccountMonthUi = AccountMonthUi(),
    /** Daily closing balances for the last thirty days, oldest first; empty until a week of balances. Null: not known that day. */
    val trend: List<UiMoney?> = emptyList(),
    /** Now minus the same moment last month; null until a week of balances and a balance a month ago. */
    val vsMonthAgo: UiMoney? = null,
) {
    val hasTrend: Boolean get() = trend.count { it != null } >= 2

    override fun toString(): String = "AccountBalanceUi($account, $trust)"
}

/** Every known balance added up, with money on its way between the two accounts kept apart. */
data class CombinedBalanceUi(
    val total: UiMoney,
    /** Each account in the total, with its balance, for the composition bar. */
    val parts: List<Pair<AccountUi, UiMoney>>,
    /** Accounts with texts but no balance, left out of [total]. */
    val missing: List<AccountUi> = emptyList(),
    /** Money that left one account for the other in the last day and has not arrived. Not in [total]. */
    val inFlight: UiMoney? = null,
    /** Top-ups from Absa that have landed while their Absa alert has not come; [total] counts them once. */
    val awaitingAlert: UiMoney? = null,
) {
    override fun toString(): String = "CombinedBalanceUi(parts=${parts.map { it.first }}, missing=$missing)"
}

/** The balance cards at the top of home. Empty until the first scan. */
data class BalancesUi(
    val accounts: List<AccountBalanceUi> = emptyList(),
    /** Null unless two or more accounts have a known balance: one account's total is its own card. */
    val combined: CombinedBalanceUi? = null,
    /** Now, for "as of" lines. */
    val nowMs: Long = 0L,
) {
    fun of(account: AccountUi): AccountBalanceUi? = accounts.firstOrNull { it.account == account }

    override fun toString(): String = "BalancesUi(${accounts.size} accounts)"

    companion object {
        val Empty = BalancesUi()
    }
}

/**
 * Maps the core's balance overview to the cards. Pure; no arithmetic here except unit changes (the
 * card's lines split the core's totals into the parts it reports, in [AccountMonthUi.lines]).
 */
object BalancesUiMapper {

    fun map(overview: BalanceOverview, nowMs: Long): BalancesUi {
        val accounts = overview.accounts.map(::account)
        val c = overview.combined
        val known = accounts.filter { it.amount != null }
        val combined = if (c.total != null && c.included.size >= 2) {
            CombinedBalanceUi(
                total = ui(c.total!!),
                parts = c.included.mapNotNull { p -> accounts.firstOrNull { it.account == accountOf(p) }?.amount?.let { accountOf(p) to it } },
                missing = c.missing.map(::accountOf),
                inFlight = c.inFlight.takeIf { it.minorUnits > 0 }?.let(::ui),
                awaitingAlert = c.awaitingAlert.takeIf { it.minorUnits > 0 }?.let(::ui),
            )
        } else {
            null
        }
        return BalancesUi(accounts = accounts, combined = combined.takeIf { known.size >= 2 }, nowMs = nowMs)
    }

    private fun account(v: AccountBalanceView): AccountBalanceUi {
        val cur = v.current
        val m = v.month
        return AccountBalanceUi(
            account = accountOf(cur.account),
            amount = cur.amount?.let(::ui),
            trust = when (cur.confidence) {
                BalanceConfidence.PRINTED, BalanceConfidence.CONFIRMED -> BalanceTrust.PRINTED
                BalanceConfidence.DERIVED -> BalanceTrust.WORKED_OUT
                BalanceConfidence.STALE -> BalanceTrust.STALE
                BalanceConfidence.UNKNOWN -> BalanceTrust.UNKNOWN
            },
            ownerSet = cur.source == BalanceSource.OWNER_SET || cur.source == BalanceSource.OWNER_CONFIRMED,
            confirmed = cur.confidence == BalanceConfidence.CONFIRMED,
            asOfMs = cur.asOfMs,
            lastMessageAtMs = cur.lastMessageAtMs,
            movementsSince = cur.movementsSince,
            leftOut = cur.leftOut,
            entries = cur.entries,
            month = AccountMonthUi(
                opening = m.opening?.let(::ui),
                openingWorkedBack = m.openingSource == OpeningSource.WORKED_BACK,
                closing = m.closing?.let(::ui),
                soFar = m.closingSoFar,
                moneyIn = ui(m.moneyIn),
                moneyOut = ui(m.moneyOut),
                fees = ui(m.fees),
                transfersIn = ui(m.transfersIn),
                transfersOut = ui(m.transfersOut),
                net = m.netChange?.let(::ui),
                check = when (m.reconciliation.status) {
                    ReconciliationStatus.MATCHES -> MonthCheck.ADDS_UP
                    ReconciliationStatus.MISSING_MESSAGES -> MonthCheck.GAP
                    ReconciliationStatus.NOT_CHECKED -> MonthCheck.NOT_CHECKED
                    ReconciliationStatus.OTHER_CURRENCY -> MonthCheck.OTHER_CURRENCY
                    ReconciliationStatus.UNKNOWN -> MonthCheck.UNKNOWN
                },
                gap = m.reconciliation.difference?.takeIf { m.reconciliation.status == ReconciliationStatus.MISSING_MESSAGES }?.let(::ui),
            ),
            trend = v.trend.map { d -> d.amount?.let(::ui) },
            vsMonthAgo = v.vsMonthAgo?.let(::ui),
        )
    }

    fun accountOf(p: Provider): AccountUi = when (p) {
        Provider.AIRTEL_MONEY -> AccountUi.AIRTEL_MONEY
        Provider.ABSA -> AccountUi.ABSA
        Provider.PESALINK -> AccountUi.PESALINK
        Provider.KENYA_POWER -> AccountUi.KENYA_POWER
    }

    fun providerOf(a: AccountUi): Provider = when (a) {
        AccountUi.AIRTEL_MONEY -> Provider.AIRTEL_MONEY
        AccountUi.ABSA -> Provider.ABSA
        AccountUi.PESALINK -> Provider.PESALINK
        AccountUi.KENYA_POWER -> Provider.KENYA_POWER
    }

    private fun ui(m: Money) = UiMoney(m.minorUnits, m.currency)
}
