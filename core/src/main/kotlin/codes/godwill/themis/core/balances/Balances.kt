package codes.godwill.themis.core.balances

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.MatchBasis
import codes.godwill.themis.core.engine.Treatment
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime

/*
 * Balances per account, now and month by month. Pure: no clock (the caller passes "now"), no I/O,
 * no logging. Every figure is either a balance a message printed, a balance the owner gave, or one
 * of those carried forward or back by movements the ledger holds, in exact minor units. Nothing is
 * guessed: an account with no printed balance has none, and a month whose balances do not add up
 * shows the difference as it is, never forced to fit.
 *
 * The rules:
 *  - Current balance: the latest printed balance on the account (or the owner's own figure, if
 *    later), plus money in and minus money out and fees of every later entry that printed none.
 *  - Opening balance of a span (a month): the balance just before it starts, carried forward from
 *    before; when nothing is known before it, worked back from the first balance printed inside it
 *    (that balance, less the movements up to and including the entry that printed it).
 *  - Closing balance: the balance at the end of the span, by the same rule as the current one.
 *  - Reconciliation: opening + money in - money out - fees should equal closing. When a printed
 *    balance says otherwise, the difference is shown as probably missing messages.
 *  - An unsettled card hold never moved money and is left out. A movement in another currency
 *    cannot be added to a balance in shillings: it is left out and counted, so the screen can say so.
 */

/** The owner's accounts that carry a balance, in the order the screen shows them. */
val BALANCE_ACCOUNTS: List<Provider> = listOf(Provider.AIRTEL_MONEY, Provider.ABSA)

private val INFLOWS = setOf(
    EventKind.RECEIPT, EventKind.ACCOUNT_CREDIT, EventKind.REVERSAL, EventKind.MERCHANT_REFUND, EventKind.EVIDENCE_RECEIVED,
)

private const val DAY_MS = 24L * 60 * 60 * 1000

/** Tunable limits, each one named setting. */
data class BalanceSettings(
    /** A known balance with no message on its account for this many days is shown as stale. */
    val staleAfterDays: Long = 7,
    /** How many days of daily closing balances the trend covers, ending today. */
    val trendDays: Int = 30,
    /** The trend and the month-ago comparison appear once balances are known for this many days. */
    val richAfterDays: Int = 7,
    /** A one-sided transfer from one read account to the other is "on its way" for this long. */
    val inFlightHours: Long = 24,
)

/**
 * A balance the owner gave for one account, true at [atMs]. Treated like a printed balance from
 * then on; a balance printed later replaces it.
 *
 * [confirmed] is true when the owner did not type the figure but answered "Right" to the balance
 * check ([BalanceCheck]): the amount is the worked-out figure at that moment, and the record says it
 * was confirmed, not typed.
 */
data class BalanceAnchor(val account: Provider, val amount: Money, val atMs: Long, val confirmed: Boolean = false) {
    override fun toString(): String = "BalanceAnchor($account, hidden)"
}

/** Where a known balance starts from. */
enum class BalanceSource {
    /** A balance a message printed. */
    PRINTED,

    /** A balance the owner typed ([BalanceAnchor]). */
    OWNER_SET,

    /** A worked-out balance the owner confirmed as right ([BalanceAnchor.confirmed]). */
    OWNER_CONFIRMED,
}

/** How far to trust a current balance. Shown in form on the card, not only in words. */
enum class BalanceConfidence {
    /** The latest message on the account printed it, and nothing has moved since. */
    PRINTED,

    /**
     * The owner confirmed the worked-out figure ([BalanceSource.OWNER_CONFIRMED]) and nothing has
     * moved since: as good as printed, for an account whose texts print none.
     */
    CONFIRMED,

    /** A printed (or owner's) balance, carried forward by later movements that printed none. */
    DERIVED,

    /** Known, but nothing has been heard from the account for [BalanceSettings.staleAfterDays] days or more. */
    STALE,

    /** No balance has been printed (or given) yet. No figure is shown. */
    UNKNOWN,
}

/** One account's balance at one moment, or the fact that it is not known. */
data class AccountBalance(
    val account: Provider,
    /** Null when no balance is known. */
    val amount: Money?,
    val confidence: BalanceConfidence,
    /** What the figure starts from; null when unknown. */
    val source: BalanceSource?,
    /** When the figure was last moved: the time of the latest movement it includes, or of the anchor. */
    val asOfMs: Long?,
    /** When the printed (or owner's) balance it starts from was true. */
    val anchoredAtMs: Long?,
    /** Movements since that anchor that printed no balance and were added to it. */
    val movementsSince: Int,
    /** Movements since that anchor in another currency, which the figure leaves out. */
    val leftOut: Int,
    /** The latest message of any kind on the account; null when there is none. */
    val lastMessageAtMs: Long?,
    /** Entries on the account, in all. */
    val entries: Int,
) {
    override fun toString(): String = "AccountBalance($account, $confidence)"
}

/** How a span's opening balance was found. */
enum class OpeningSource {
    /** The balance just before the span, carried forward. */
    CARRIED_FORWARD,

    /** Worked back from the first balance inside the span: no balance was known before it. */
    WORKED_BACK,

    /** No balance known at the start or inside the span. */
    UNKNOWN,
}

enum class ReconciliationStatus {
    /** Opening plus movements equals the closing balance a message printed. */
    MATCHES,

    /** It does not: [Reconciliation.difference] moved with no message to explain it. */
    MISSING_MESSAGES,

    /** Both ends are known, but no balance was printed in the span to check them against. */
    NOT_CHECKED,

    /** A movement in another currency is in the span, so the arithmetic cannot be done in shillings. */
    OTHER_CURRENCY,

    /** An end is unknown. */
    UNKNOWN,
}

/** Opening + money in - money out - fees, against the closing balance. */
data class Reconciliation(
    val status: ReconciliationStatus,
    /** What the closing balance should be from the opening and the movements; null when unknown. */
    val expected: Money?,
    /** Closing minus expected. Negative: money left with no message. Null unless both ends are known. */
    val difference: Money?,
) {
    override fun toString(): String = "Reconciliation($status)"
}

/** One account over one span of time (a month). All movements count, transfers included. */
data class AccountSpan(
    val account: Provider,
    val fromMs: Long,
    val untilMs: Long,
    val opening: Money?,
    val openingSource: OpeningSource,
    val closing: Money?,
    /** True when the span has not ended yet, so the closing balance is "so far". */
    val closingSoFar: Boolean,
    /** Every movement in: income, transfers in, refunds. */
    val moneyIn: Money,
    /** Every movement out: spending, transfers out, holds, loan repayments. Fees apart. */
    val moneyOut: Money,
    val fees: Money,
    /** The part of [moneyIn] that came from the owner's other accounts (confirmed or probable). */
    val transfersIn: Money,
    /** The part of [moneyOut] that went to the owner's other accounts (confirmed or probable). */
    val transfersOut: Money,
    /** Closing minus opening; null unless both are known. */
    val netChange: Money?,
    val reconciliation: Reconciliation,
    /** Entries on the account in the span. */
    val entries: Int,
    /** Entries in the span that printed a balance. */
    val printedBalances: Int,
) {
    override fun toString(): String = "AccountSpan($account, $openingSource, ${reconciliation.status})"
}

/** The balance at the end of one day; null when not known then. */
data class DayBalance(val date: LocalDate, val amount: Money?) {
    override fun toString(): String = "DayBalance($date, hidden)"
}

/** Everything the balance card shows for one account. */
data class AccountBalanceView(
    val current: AccountBalance,
    val month: AccountSpan,
    /** Closing balance of each of the last [BalanceSettings.trendDays] days, oldest first. Empty until [hasWeek]. */
    val trend: List<DayBalance>,
    /** True once balances have been known for [BalanceSettings.richAfterDays] days. */
    val hasWeek: Boolean,
    /** The balance one month before now, when it was known; for "vs same day last month". */
    val monthAgo: Money?,
    /** Current minus [monthAgo]; null unless both are known and [hasWeek]. */
    val vsMonthAgo: Money?,
) {
    override fun toString(): String = "AccountBalanceView(${current.account})"
}

/** All accounts together. */
data class CombinedBalance(
    /** The sum of every known current balance; null when none is known. */
    val total: Money?,
    /** Accounts whose balance is in [total]. */
    val included: List<Provider>,
    /** Accounts with messages but no known balance, left out of [total]. */
    val missing: List<Provider>,
    /**
     * Money that left one read account for the other in the last [BalanceSettings.inFlightHours]
     * hours and has not arrived yet. In neither balance, so it is not in [total]; shown apart.
     */
    val inFlight: Money,
    val inFlightCount: Int,
    /**
     * Top-ups from Absa that have reached Airtel Money while their Absa alert has not come, in the
     * last [BalanceSettings.inFlightHours] hours. Both balances hold them, so [total] counts them once.
     */
    val awaitingAlert: Money = Money(0),
    val awaitingAlertCount: Int = 0,
) {
    override fun toString(): String = "CombinedBalance(included=$included, missing=$missing)"
}

data class BalanceOverview(
    val accounts: List<AccountBalanceView>,
    val combined: CombinedBalance,
) {
    fun of(account: Provider): AccountBalanceView? = accounts.firstOrNull { it.current.account == account }
}

object Balances {

    /** Every account's card, the month view for [month], and the combined total, as of [nowMs]. */
    fun overview(
        ledger: Ledger,
        month: YearMonth,
        nowMs: Long,
        anchors: List<BalanceAnchor> = emptyList(),
        settings: BalanceSettings = BalanceSettings(),
    ): BalanceOverview {
        val views = BALANCE_ACCOUNTS.map { view(ledger, it, month, nowMs, anchors, settings) }
        return BalanceOverview(views, combined(ledger, views.map { it.current }, nowMs, settings))
    }

    /** One account's card. */
    fun view(
        ledger: Ledger,
        account: Provider,
        month: YearMonth,
        nowMs: Long,
        anchors: List<BalanceAnchor> = emptyList(),
        settings: BalanceSettings = BalanceSettings(),
    ): AccountBalanceView {
        val entries = entriesOf(ledger, account)
        val anchor = anchorsOf(anchors, account, nowMs)
        val current = current(entries, account, anchor, nowMs, settings)
        val span = span(entries, account, monthStart(month), monthStart(month.plusMonths(1)), nowMs, anchor)

        val today = date(nowMs)
        val firstKnown = firstKnownMs(entries, anchor)
        val hasWeek = firstKnown != null && current.amount != null &&
            java.time.temporal.ChronoUnit.DAYS.between(date(firstKnown), today) + 1 >= settings.richAfterDays
        val trend = if (hasWeek) {
            (settings.trendDays - 1 downTo 0).map { back ->
                val d = today.minusDays(back.toLong())
                DayBalance(d, walk(entries, anchor, dayStart(d.plusDays(1)))?.amount)
            }
        } else {
            emptyList()
        }
        val monthAgoMs = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMs), NAIROBI).minusMonths(1).toInstant().toEpochMilli()
        val monthAgo = walk(entries, anchor, monthAgoMs + 1)?.amount
        val now = current.amount
        val vs = if (hasWeek && now != null && monthAgo != null && now.currency == monthAgo.currency) now - monthAgo else null
        return AccountBalanceView(current, span, trend, hasWeek, monthAgo.takeIf { vs != null }, vs)
    }

    /** One account's span from [fromMs] (included) to [untilMs] (excluded). */
    fun span(
        ledger: Ledger,
        account: Provider,
        fromMs: Long,
        untilMs: Long,
        nowMs: Long,
        anchors: List<BalanceAnchor> = emptyList(),
    ): AccountSpan {
        val entries = entriesOf(ledger, account)
        return span(entries, account, fromMs, untilMs, nowMs, anchorsOf(anchors, account, nowMs))
    }

    // ------------------------------------------------------------ the walk

    /** A known balance, as of the last movement the walk took in. */
    private class Known(
        var amount: Money,
        var source: BalanceSource,
        var anchoredAtMs: Long,
        var since: Int = 0,
        var leftOut: Int = 0,
        var asOfMs: Long,
    )

    private fun counts(e: LedgerEntry) = e.treatment != Treatment.UNSETTLED_HOLD

    private fun inflow(e: LedgerEntry) = e.kind in INFLOWS

    /** The entries of one account, in ledger order (time, then balance continuity inside a minute). */
    private fun entriesOf(ledger: Ledger, account: Provider): List<LedgerEntry> = ledger.entries.filter { it.account == account }

    /**
     * Every figure the owner gave for [account] that is not in the future, oldest first. Each one
     * resets the running balance from its moment on, as a printed balance does, so an update never
     * erases what earlier figures said about earlier months; any jump shows as a gap in the month.
     */
    private fun anchorsOf(anchors: List<BalanceAnchor>, account: Provider, nowMs: Long): List<BalanceAnchor> =
        anchors.filter { it.account == account && it.atMs <= nowMs }.sortedWith(compareBy({ it.atMs }, { it.amount.minorUnits }))

    /** The signed movement of [e] in [currency] (fee included); null when it is in another currency. */
    private fun delta(e: LedgerEntry, currency: String): Money? {
        if (e.amount.currency != currency) return null
        var d = if (inflow(e)) e.amount else -e.amount
        val fee = e.fee
        if (fee != null && fee.minorUnits != 0L) {
            if (fee.currency != currency) return null
            d -= fee
        }
        return d
    }

    /**
     * The balance just before [untilMs]: every entry with a time before it, and the anchor if it is
     * before it. Null when nothing is known by then.
     */
    private fun walk(entries: List<LedgerEntry>, anchors: List<BalanceAnchor>, untilMs: Long): Known? {
        var known: Known? = null
        val pending = ArrayDeque(anchors.filter { it.atMs < untilMs })
        fun applyAnchor() {
            val a = pending.removeFirst()
            known = Known(a.amount, if (a.confirmed) BalanceSource.OWNER_CONFIRMED else BalanceSource.OWNER_SET, a.atMs, asOfMs = a.atMs)
        }
        for (e in entries) {
            if (e.occurredAtMs >= untilMs) continue
            while (pending.isNotEmpty() && pending.first().atMs < e.occurredAtMs) applyAnchor()
            if (!counts(e)) continue
            val printed = e.balanceAfter
            val k = known
            when {
                printed != null -> known = Known(printed, BalanceSource.PRINTED, e.occurredAtMs, asOfMs = e.occurredAtMs)
                k != null -> {
                    val d = delta(e, k.amount.currency)
                    if (d == null) k.leftOut++ else {
                        k.amount += d
                        k.since++
                    }
                    k.asOfMs = e.occurredAtMs
                }
            }
        }
        while (pending.isNotEmpty()) applyAnchor()
        return known
    }

    private fun firstKnownMs(entries: List<LedgerEntry>, anchors: List<BalanceAnchor>): Long? =
        listOfNotNull(entries.firstOrNull { counts(it) && it.balanceAfter != null }?.occurredAtMs, anchors.firstOrNull()?.atMs).minOrNull()

    private fun current(entries: List<LedgerEntry>, account: Provider, anchor: List<BalanceAnchor>, nowMs: Long, settings: BalanceSettings): AccountBalance {
        val k = walk(entries, anchor, Long.MAX_VALUE)
        val lastMessage = entries.maxOfOrNull { it.occurredAtMs }
        if (k == null) {
            return AccountBalance(account, null, BalanceConfidence.UNKNOWN, null, null, null, 0, 0, lastMessage, entries.size)
        }
        val heard = listOfNotNull(lastMessage, anchor.lastOrNull()?.atMs).max()
        val confidence = when {
            nowMs - heard >= settings.staleAfterDays * DAY_MS -> BalanceConfidence.STALE
            k.source == BalanceSource.PRINTED && k.since == 0 && k.leftOut == 0 -> BalanceConfidence.PRINTED
            k.source == BalanceSource.OWNER_CONFIRMED && k.since == 0 && k.leftOut == 0 -> BalanceConfidence.CONFIRMED
            else -> BalanceConfidence.DERIVED
        }
        return AccountBalance(account, k.amount, confidence, k.source, k.asOfMs, k.anchoredAtMs, k.since, k.leftOut, lastMessage, entries.size)
    }

    private fun span(
        entries: List<LedgerEntry>,
        account: Provider,
        fromMs: Long,
        untilMs: Long,
        nowMs: Long,
        anchor: List<BalanceAnchor>,
    ): AccountSpan {
        val inside = entries.filter { it.occurredAtMs in fromMs until untilMs }
        val before = walk(entries, anchor, fromMs)
        val closingKnown = walk(entries, anchor, untilMs)
        val currency = closingKnown?.amount?.currency ?: before?.amount?.currency
            ?: inside.firstOrNull { it.balanceAfter != null }?.balanceAfter?.currency ?: "KES"

        var moneyIn = Money(0, currency)
        var moneyOut = Money(0, currency)
        var fees = Money(0, currency)
        var transfersIn = Money(0, currency)
        var transfersOut = Money(0, currency)
        var foreign = 0
        for (e in inside) {
            if (!counts(e)) continue
            val fee = e.fee?.takeIf { it.minorUnits != 0L }
            if (e.amount.currency != currency || (fee != null && fee.currency != currency)) {
                foreign++
                continue
            }
            val transfer = e.treatment == Treatment.TRANSFER || e.treatment == Treatment.PROBABLE_TRANSFER
            if (inflow(e)) {
                moneyIn += e.amount
                if (transfer) transfersIn += e.amount
            } else {
                moneyOut += e.amount
                if (transfer) transfersOut += e.amount
            }
            if (fee != null) fees += fee
        }

        // Opening: carried forward, else worked back from the first balance known inside the span.
        var opening: Money? = before?.amount
        var openingSource = if (opening != null) OpeningSource.CARRIED_FORWARD else OpeningSource.UNKNOWN
        if (opening == null) {
            val anchorInside = anchor.firstOrNull { it.atMs in fromMs until untilMs }
            var sum = Money(0, currency)
            var broken = false
            for (e in inside) {
                if (anchorInside != null && anchorInside.atMs < e.occurredAtMs) {
                    opening = if (anchorInside.amount.currency == currency && !broken) anchorInside.amount - sum else null
                    break
                }
                if (!counts(e)) continue
                val d = delta(e, currency)
                if (d == null) broken = true else sum += d
                val printed = e.balanceAfter
                if (printed != null) {
                    opening = if (printed.currency == currency && !broken) printed - sum else null
                    break
                }
            }
            if (opening == null && anchorInside != null && inside.none { it.occurredAtMs > anchorInside.atMs } && !broken &&
                anchorInside.amount.currency == currency
            ) {
                opening = anchorInside.amount - sum
            }
            if (opening != null) openingSource = OpeningSource.WORKED_BACK
        }

        val closing = closingKnown?.amount
        val printedInside = inside.count { counts(it) && it.balanceAfter != null }
        val expected = opening?.let { it + moneyIn - moneyOut - fees }
        val reconciliation = when {
            opening == null || closing == null || expected == null -> Reconciliation(ReconciliationStatus.UNKNOWN, expected, null)
            foreign > 0 -> Reconciliation(ReconciliationStatus.OTHER_CURRENCY, null, null)
            closing.currency != expected.currency -> Reconciliation(ReconciliationStatus.UNKNOWN, null, null)
            closing != expected -> Reconciliation(ReconciliationStatus.MISSING_MESSAGES, expected, closing - expected)
            printedInside == 0 -> Reconciliation(ReconciliationStatus.NOT_CHECKED, expected, Money(0, currency))
            else -> Reconciliation(ReconciliationStatus.MATCHES, expected, Money(0, currency))
        }
        val net = if (opening != null && closing != null && opening.currency == closing.currency) closing - opening else null
        return AccountSpan(
            account = account,
            fromMs = fromMs,
            untilMs = untilMs,
            opening = opening,
            openingSource = openingSource,
            closing = closing,
            closingSoFar = untilMs > nowMs,
            moneyIn = moneyIn,
            moneyOut = moneyOut,
            fees = fees,
            transfersIn = transfersIn,
            transfersOut = transfersOut,
            netChange = net,
            reconciliation = reconciliation,
            entries = inside.size,
            printedBalances = printedInside,
        )
    }

    private fun combined(ledger: Ledger, current: List<AccountBalance>, nowMs: Long, settings: BalanceSettings): CombinedBalance {
        val known = current.filter { it.amount != null }
        val currency = known.firstOrNull()?.amount?.currency
        val summed = known.filter { it.amount!!.currency == currency }
        val sum = if (currency == null) null else summed.fold(Money(0, currency)) { a, b -> a + b.amount!! }
        val missing = current.filter { it.amount == null && it.entries > 0 }.map { it.account } +
            known.filter { it.amount!!.currency != currency }.map { it.account }
        // Money on its way: the owner's paybill payment into their own Absa account, with no Absa
        // credit yet, inside the last day. It has left one balance and not reached the other.
        val byKey = ledger.entries.associateBy { it.key }
        val since = nowMs - settings.inFlightHours * 60 * 60 * 1000
        val flying = ledger.transfers.filter { it.into == null && it.matchedBy == MatchBasis.PAYBILL_ACCOUNT }
            .mapNotNull { t -> t.out?.let { byKey[it] } }
            .filter { it.occurredAtMs in since..nowMs && it.amount.currency == (currency ?: it.amount.currency) }
        val flyCurrency = currency ?: flying.firstOrNull()?.amount?.currency ?: "KES"
        val inFlight = flying.filter { it.amount.currency == flyCurrency }.fold(Money(0, flyCurrency)) { a, e -> a + e.amount }
        // Counted twice: a top-up from the owner's Absa that has landed on Airtel Money (in the
        // Airtel balance) while its Absa alert has not come (so still in the Absa balance, when that
        // balance was last known before the top-up). Taken off the total once, inside the last day.
        val absa = summed.firstOrNull { it.account == Provider.ABSA }
        val landed = if (absa == null || summed.none { it.account == Provider.AIRTEL_MONEY }) {
            emptyList()
        } else {
            ledger.transfers.filter { it.out == null && (it.matchedBy == MatchBasis.OWN_BANK_SENDER || it.matchedBy == MatchBasis.OWN_IDENTITY) }
                .mapNotNull { t -> t.into?.let { byKey[it] } }
                .filter { it.account == Provider.AIRTEL_MONEY && it.occurredAtMs in since..nowMs && it.amount.currency == currency }
                .filter { e -> absa.anchoredAtMs.let { it == null || it < e.occurredAtMs } }
        }
        val twice = landed.fold(Money(0, currency ?: "KES")) { a, e -> a + e.amount }
        val total = sum?.let { it - twice }
        return CombinedBalance(total, summed.map { it.account }, missing, inFlight, flying.size, twice, landed.size)
    }

    // ------------------------------------------------------------ time

    private fun date(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(NAIROBI).toLocalDate()

    private fun dayStart(d: LocalDate): Long = d.atStartOfDay(NAIROBI).toInstant().toEpochMilli()

    fun monthStart(m: YearMonth): Long = dayStart(m.atDay(1))
}
