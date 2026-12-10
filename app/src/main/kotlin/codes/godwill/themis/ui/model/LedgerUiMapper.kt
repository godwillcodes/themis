package codes.godwill.themis.ui.model

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.CurrencyTotals
import codes.godwill.themis.core.engine.EngineSettings
import codes.godwill.themis.core.engine.TransferPairs
import codes.godwill.themis.core.engine.FigureLine
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.MatchBasis
import codes.godwill.themis.core.engine.MonthTotals
import codes.godwill.themis.core.engine.ReviewReason
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.engine.totals
import codes.godwill.themis.core.income.IncomeSources
import codes.godwill.themis.ui.format.TimeFormat
import java.time.YearMonth
import codes.godwill.themis.core.engine.Figure as EngineFigure

/** An unknown message, as the review screen needs it: its key, never its text. */
data class UnknownMessageRef(val key: MessageKey, val receivedAtMs: Long, val sender: String) {
    override fun toString(): String = "UnknownMessageRef(hidden)"
}

/**
 * Builds UI state from the engine's ledger. Pure: no clock (the caller passes now), no I/O.
 *
 * Every figure comes from the engine's own month totals (core [totals]), and every list behind a
 * figure is the engine's list of entry keys for it, so what the screen shows is exactly what the
 * engine counted. The mapper adds no amounts of its own, except each day header's spending,
 * which is the sum of the engine's money-out lines for that day.
 */
object LedgerUiMapper {

    fun money(m: Money): UiMoney = UiMoney(m.minorUnits, m.currency)

    fun treatment(t: Treatment): TreatmentUi = when (t) {
        Treatment.SPENDING -> TreatmentUi.SPENDING
        Treatment.INCOME -> TreatmentUi.INCOME
        Treatment.TRANSFER -> TreatmentUi.TRANSFER
        Treatment.PROBABLE_TRANSFER -> TreatmentUi.PROBABLE_TRANSFER
        Treatment.REFUND -> TreatmentUi.REFUND
        Treatment.UNCATEGORISED_REFUND -> TreatmentUi.UNCATEGORISED_REFUND
        Treatment.PENDING_HOLD -> TreatmentUi.PENDING_HOLD
        Treatment.UNSETTLED_HOLD -> TreatmentUi.UNSETTLED_HOLD
        Treatment.DEBT_REPAYMENT -> TreatmentUi.DEBT_REPAYMENT
        Treatment.DEBT_DISBURSEMENT -> TreatmentUi.DEBT_DISBURSEMENT
    }

    fun reviewKind(r: ReviewReason): ReviewKind = when (r) {
        ReviewReason.AMBIGUOUS_TRANSFER -> ReviewKind.AMBIGUOUS_TRANSFER
        ReviewReason.UNCONFIRMED_TRANSFER -> ReviewKind.UNCONFIRMED_TRANSFER
        ReviewReason.AMBIGUOUS_EVIDENCE -> ReviewKind.AMBIGUOUS_EVIDENCE
        ReviewReason.EVIDENCE_WITHOUT_ALERT -> ReviewKind.EVIDENCE_WITHOUT_ALERT
        ReviewReason.UNCONFIRMED_REFUND_LINK -> ReviewKind.UNCONFIRMED_REFUND_LINK
        ReviewReason.BALANCE_GAP -> ReviewKind.BALANCE_GAP
        ReviewReason.UNSETTLED_HOLD -> ReviewKind.UNSETTLED_HOLD
        ReviewReason.ONE_SIDED_TRANSFER -> ReviewKind.ONE_SIDED_TRANSFER
        ReviewReason.CONFLICTING_MERGE -> ReviewKind.CONFLICTING_MERGE
        ReviewReason.TRANSFER_PAIR_IMPOSSIBLE -> ReviewKind.TRANSFER_PAIR_IMPOSSIBLE
    }

    fun account(p: Provider): AccountUi = when (p) {
        Provider.AIRTEL_MONEY -> AccountUi.AIRTEL_MONEY
        Provider.ABSA -> AccountUi.ABSA
        Provider.PESALINK -> AccountUi.PESALINK
        Provider.KENYA_POWER -> AccountUi.KENYA_POWER
    }

    fun kind(k: EventKind): KindUi = when (k) {
        EventKind.SEND_TO_PERSON -> KindUi.SEND_TO_PERSON
        EventKind.PAYMENT -> KindUi.PAYMENT
        EventKind.RECEIPT -> KindUi.RECEIPT
        EventKind.BUNDLE_PURCHASE -> KindUi.BUNDLE_PURCHASE
        EventKind.AIRTIME_TOP_UP -> KindUi.AIRTIME_TOP_UP
        EventKind.CARD_DEBIT -> KindUi.CARD_DEBIT
        EventKind.ACCOUNT_DEBIT -> KindUi.ACCOUNT_DEBIT
        EventKind.ACCOUNT_CREDIT -> KindUi.ACCOUNT_CREDIT
        EventKind.REVERSAL -> KindUi.REVERSAL
        EventKind.MERCHANT_REFUND -> KindUi.MERCHANT_REFUND
        EventKind.EVIDENCE_SENT -> KindUi.EVIDENCE_SENT
        EventKind.EVIDENCE_RECEIVED -> KindUi.EVIDENCE_RECEIVED
        EventKind.ELECTRICITY_TOKEN -> KindUi.ELECTRICITY_TOKEN
    }

    /** Kinds that bring money into the account. The same set the engine's totals use. */
    private val INBOUND = setOf(
        EventKind.RECEIPT, EventKind.ACCOUNT_CREDIT, EventKind.REVERSAL,
        EventKind.MERCHANT_REFUND, EventKind.EVIDENCE_RECEIVED,
    )

    fun flow(treatment: Treatment, kind: EventKind): Flow = when (treatment) {
        Treatment.INCOME, Treatment.REFUND, Treatment.UNCATEGORISED_REFUND, Treatment.DEBT_DISBURSEMENT -> Flow.IN
        Treatment.SPENDING, Treatment.UNSETTLED_HOLD, Treatment.DEBT_REPAYMENT -> Flow.OUT
        Treatment.TRANSFER, Treatment.PROBABLE_TRANSFER, Treatment.PENDING_HOLD -> if (kind in INBOUND) Flow.IN else Flow.OUT
    }

    /**
     * The engine figure behind an on-screen figure, in one currency. Null only for [Figure.FOREIGN],
     * which is the engine's money out in every currency but shillings (see [foreignOf]).
     */
    fun engineFigure(f: Figure, t: CurrencyTotals): EngineFigure? = when (f) {
        Figure.MONEY_IN -> t.moneyIn
        Figure.MONEY_OUT -> t.moneyOut
        Figure.PENDING -> t.pendingHolds
        Figure.PENDING_INCOMING -> t.pendingIncoming
        Figure.FEES -> t.fees
        Figure.TRANSFERS_OUT -> t.transfersOut
        Figure.TRANSFERS_IN -> t.transfersIn
        Figure.PROBABLE_TRANSFERS_OUT -> t.probableTransfersOut
        Figure.PROBABLE_TRANSFERS_IN -> t.probableTransfersIn
        Figure.REFUNDS -> t.refunds
        Figure.UNLINKED_REFUNDS -> t.uncategorisedRefunds
        Figure.LOANS_REPAID -> t.debtRepaid
        Figure.LOANS_RECEIVED -> t.debtReceived
        Figure.UNEXPLAINED -> t.unexplainedBalanceChange
        Figure.FOREIGN -> null
    }

    /** The engine's money out in each currency but shillings, sorted by currency. */
    fun foreignOf(totals: MonthTotals): List<EngineFigure> =
        totals.byCurrency.filterKeys { it != UiMoney.KES }.values.map { it.moneyOut }.filter { it.lines.isNotEmpty() }

    /** Which on-screen figures each entry of [totals] is listed in, from the engine's lines. */
    fun figureMembership(totals: MonthTotals): Map<TransactionKey, Set<Figure>> {
        val out = HashMap<TransactionKey, MutableSet<Figure>>()
        totals.byCurrency[UiMoney.KES]?.let { kes ->
            for (f in Figure.entries) {
                val figure = engineFigure(f, kes) ?: continue
                figure.lines.forEach { out.getOrPut(it.key) { mutableSetOf() } += f }
            }
        }
        foreignOf(totals).forEach { fig -> fig.lines.forEach { out.getOrPut(it.key) { mutableSetOf() } += Figure.FOREIGN } }
        return out
    }

    fun row(
        entry: LedgerEntry,
        figures: Set<Figure> = emptySet(),
        category: String? = null,
        needsReview: Boolean = false,
    ): TransactionRowUi = TransactionRowUi(
        key = entry.key.value,
        title = entry.counterpartyName?.takeIf { it.isNotBlank() }
            ?: entry.counterpartyNumber?.takeIf { it.isNotBlank() },
        kind = kind(entry.kind),
        occurredAtMs = entry.occurredAtMs,
        timeApproximate = entry.timeIsApproximate,
        amount = money(entry.amount),
        flow = flow(entry.treatment, entry.kind),
        treatment = treatment(entry.treatment),
        account = account(entry.account),
        fee = entry.fee?.takeIf { it.minorUnits > 0 }?.let(::money),
        category = category,
        needsReview = needsReview || entry.treatment == Treatment.PROBABLE_TRANSFER,
        figures = figures,
    )

    /** Figure membership for entries of any month, computing each month's engine totals once. */
    private class Memberships(private val ledger: Ledger) {
        private val byMonth = HashMap<YearMonth, Map<TransactionKey, Set<Figure>>>()
        fun of(entry: LedgerEntry): Set<Figure> {
            val month = YearMonth.from(TimeFormat.date(entry.occurredAtMs))
            return byMonth.getOrPut(month) { figureMembership(totals(ledger, month)) }[entry.key].orEmpty()
        }
    }

    /**
     * The month view: the engine's totals first, then the month's rows grouped by Nairobi day,
     * newest first. [categories] holds the owner's labels, keyed by transaction key.
     * [reviewCount] is what the review queue shows; by default every engine item plus [unknownCount].
     */
    fun overview(
        ledger: Ledger,
        month: YearMonth,
        nowMs: Long,
        categories: Map<TransactionKey, String> = emptyMap(),
        unknownCount: Int = 0,
        reviewCount: Int = ledger.review.size + unknownCount,
    ): MonthOverviewUi {
        val today = TimeFormat.date(nowMs)
        val monthTotals = totals(ledger, month)
        val membership = figureMembership(monthTotals)
        val inReview = ledger.review.flatMap { it.entries }.toSet()

        val monthEntries = ledger.entries.filter { YearMonth.from(TimeFormat.date(it.occurredAtMs)) == month }
        val rows = monthEntries.map { e -> row(e, membership[e.key].orEmpty(), categories[e.key], e.key in inReview) }

        val figures = linkedMapOf<Figure, UiMoney>()
        val keys = linkedMapOf<Figure, List<String>>()
        val amounts = linkedMapOf<Figure, Map<String, UiMoney>>()
        monthTotals.byCurrency[UiMoney.KES]?.let { kes ->
            for (f in Figure.entries) {
                val figure = engineFigure(f, kes) ?: continue
                if (figure.lines.isEmpty()) continue
                figures[f] = money(figure.total)
                keys[f] = figure.lines.map { it.key.value }.distinct()
                amounts[f] = amountsByKey(figure.lines)
            }
        }
        val foreign = foreignOf(monthTotals)
        if (foreign.isNotEmpty()) {
            keys[Figure.FOREIGN] = foreign.flatMap { fig -> fig.lines.map { it.key.value } }.distinct()
            amounts[Figure.FOREIGN] = amountsByKey(foreign.flatMap { it.lines })
        }

        // Gaps belong to the month of the entry after them, as in the engine's totals.
        val byKey = ledger.entries.associateBy { it.key }
        val gapsByAccount = ledger.gaps.mapNotNull { byKey[it.before] }
            .filter { YearMonth.from(TimeFormat.date(it.occurredAtMs)) == month }
            .groupingBy { it.account }.eachCount()
        val accounts = monthEntries.groupBy { it.account }.map { (p, list) ->
            AccountSummaryUi(account = account(p), transactionCount = list.size, gapCount = gapsByAccount[p] ?: 0)
        }.sortedBy { it.account.ordinal }

        // Each day's spending: the engine's money-out lines for that day.
        val spentByDay = monthTotals.byCurrency[UiMoney.KES]?.moneyOut?.lines.orEmpty()
            .mapNotNull { line -> byKey[line.key]?.let { TimeFormat.date(it.occurredAtMs) to line.amount.minorUnits } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, amounts) -> amounts.fold(0L) { a, b -> Math.addExact(a, b) } }

        val days = rows.groupBy { TimeFormat.date(it.occurredAtMs) }
            .toSortedMap(compareByDescending { it })
            .map { (date, dayRows) ->
                DayGroupUi(
                    date = date,
                    relative = when (date) {
                        today -> RelativeDay.TODAY
                        today.minusDays(1) -> RelativeDay.YESTERDAY
                        else -> null
                    },
                    rows = dayRows.sortedByDescending { it.occurredAtMs },
                    spent = UiMoney(spentByDay[date] ?: 0L),
                )
            }

        // Transfers paired on the bank's name alone, by the month the money arrived on Airtel Money.
        val bankNameMatches = ledger.transfers.filter { it.matchedBy == MatchBasis.OWN_BANK_SENDER }.mapNotNull { t ->
            val into = t.into?.let(byKey::get) ?: return@mapNotNull null
            val date = TimeFormat.date(into.occurredAtMs)
            if (YearMonth.from(date) != month) return@mapNotNull null
            BankNameMatchUi(money(into.amount), date, listOfNotNull(t.out, t.into).map { it.value })
        }.sortedByDescending { it.date }

        return MonthOverviewUi(
            summary = MonthSummaryUi(
                month = month,
                figures = figures,
                keys = keys,
                foreign = foreign.map { money(it.total) },
                accounts = accounts,
                amounts = amounts,
                bankNameMatches = bankNameMatches,
            ),
            days = days,
            today = today,
            reviewCount = reviewCount,
            canGoForward = month < YearMonth.from(today),
            incomeSources = IncomeSourcesUi.of(IncomeSources.forMonth(ledger, month, UiMoney.KES)),
        )
    }

    /** The engine's lines summed per entry key, in the engine's order. A key's lines share one currency. */
    private fun amountsByKey(lines: List<FigureLine>): Map<String, UiMoney> {
        val out = linkedMapOf<String, UiMoney>()
        lines.forEach { line -> out[line.key.value] = out[line.key.value]?.plus(money(line.amount)) ?: money(line.amount) }
        return out
    }

    /**
     * The review queue, grouped into its sections, each section oldest first. [hidden] holds the
     * ids of engine items the owner has put aside (see ReviewItemUi.id).
     */
    fun review(ledger: Ledger, unknown: List<UnknownMessageRef> = emptyList(), hidden: Set<String> = emptySet()): ReviewQueueUi {
        val byKey = ledger.entries.associateBy { it.key }
        val memberships = Memberships(ledger)
        val items = mutableListOf<ReviewItemUi>()

        unknown.sortedBy { it.receivedAtMs }.forEach { u ->
            items += ReviewItemUi(
                id = unknownId(u.key),
                kind = ReviewKind.UNKNOWN_MESSAGE,
                entries = emptyList(),
                messageCount = 1,
                receivedAtMs = u.receivedAtMs,
                sender = u.sender,
                messageKeys = listOf(u.key.value),
            )
        }
        ledger.review.forEach { item ->
            if (item.id.value in hidden) return@forEach
            val entries = item.entries.mapNotNull { byKey[it] }
            val gap = if (item.reason == ReviewReason.BALANCE_GAP) {
                ledger.gaps.firstOrNull { it.after in item.entries && it.before in item.entries }
            } else {
                null
            }
            val rows = entries.map { row(it, memberships.of(it), needsReview = true) }
            items += ReviewItemUi(
                id = item.id.value,
                kind = reviewKind(item.reason),
                entries = rows,
                gapDifference = gap?.difference?.let(::money),
                gapId = gap?.id?.value,
                transferGap = transferGap(item.reason, entries, rows),
                transferNote = transferNote(item.reason, entries, rows),
                messageCount = item.messages.size,
                messageKeys = item.messages.ifEmpty { entries.flatMap { it.messageKeys.sortedBy { k -> k.value } } }.map { it.value },
            )
        }
        val sections = items.groupBy { it.kind.group }
            .toSortedMap(compareBy { it.ordinal })
            .map { (group, list) ->
                ReviewSectionUi(group, list.sortedBy { it.entries.minOfOrNull { e -> e.occurredAtMs } ?: it.receivedAtMs ?: 0L })
            }
        return ReviewQueueUi(sections)
    }

    /**
     * What left less what arrived, for an item of one money-out and one money-in entry in one
     * currency that the owner answers as a pair; null when they are equal or it is not such a pair.
     */
    private fun transferGap(reason: ReviewReason, entries: List<LedgerEntry>, rows: List<TransactionRowUi>): UiMoney? {
        if (reason != ReviewReason.UNCONFIRMED_TRANSFER && reason != ReviewReason.TRANSFER_PAIR_IMPOSSIBLE) return null
        if (entries.size != 2) return null
        val out = entries.indices.singleOrNull { rows[it].flow == Flow.OUT }?.let { entries[it] } ?: return null
        val into = entries.indices.singleOrNull { rows[it].flow == Flow.IN }?.let { entries[it] } ?: return null
        if (out.amount.currency != into.amount.currency) return null
        val diff = Math.subtractExact(out.amount.minorUnits, into.amount.minorUnits)
        return if (diff == 0L) null else UiMoney(diff, out.amount.currency)
    }

    /**
     * The sentence for a pair: on a probable transfer with a charge, the fee; on a pair that can't
     * be one move, the reason the shared rule gives (the time window aside: the owner may pair a
     * late alert), so a gap is only described when the amounts are what is wrong.
     */
    private fun transferNote(reason: ReviewReason, entries: List<LedgerEntry>, rows: List<TransactionRowUi>): TransferNote? {
        if (reason != ReviewReason.UNCONFIRMED_TRANSFER && reason != ReviewReason.TRANSFER_PAIR_IMPOSSIBLE) return null
        if (entries.size != 2) return null
        val out = entries.indices.singleOrNull { rows[it].flow == Flow.OUT }?.let { entries[it] } ?: return null
        val into = entries.indices.singleOrNull { rows[it].flow == Flow.IN }?.let { entries[it] } ?: return null
        val settings = EngineSettings()
        if (reason == ReviewReason.UNCONFIRMED_TRANSFER) {
            return TransferNote.FEE.takeIf { out.amount.currency == into.amount.currency && out.amount.minorUnits > into.amount.minorUnits }
        }
        return when (TransferPairs.problem(out, into, settings.copy(lateMatchWindowMs = Long.MAX_VALUE))) {
            TransferPairs.Problem.NOT_A_TRANSFER_KIND -> TransferNote.NOT_A_TRANSFER_KIND
            TransferPairs.Problem.SAME_ACCOUNT -> TransferNote.SAME_ACCOUNT
            TransferPairs.Problem.AMOUNTS_DIFFER -> {
                val (printed, feePrinted) = TransferPairs.printedOut(out)
                val diff = printed.minorUnits - into.amount.minorUnits
                when {
                    printed.currency != into.amount.currency -> TransferNote.TWO_CURRENCIES
                    diff < 0 -> TransferNote.MORE_IN
                    feePrinted && diff <= settings.transferFeeLimitMinor -> TransferNote.PRINTED_FEE
                    else -> TransferNote.TOO_BIG
                }
            }
            TransferPairs.Problem.TOO_FAR_APART, null -> null
        }
    }

    /** The review id of an unknown message: it has no engine item, so its key stands in. */
    fun unknownId(key: MessageKey): String = "unknown:${key.value}"

    /** A transaction's detail. [templateOf] gives each message's template name, never its text. */
    fun detail(
        ledger: Ledger,
        key: TransactionKey,
        templateOf: (MessageKey) -> String?,
        category: String? = null,
    ): TransactionDetailUi? =
        details(ledger, listOf(key), templateOf, categoryOf = { e -> category.takeIf { e.key == key || key in e.aliases } })[key.value]

    /**
     * Details for several transactions at once, keyed by the key asked for (current or alias).
     * Indexes the ledger once, so asking for every entry of a month stays linear.
     */
    fun details(
        ledger: Ledger,
        keys: Collection<TransactionKey>,
        templateOf: (MessageKey) -> String?,
        /** True for an entry whose ride question was already answered "No". */
        notRide: (TransactionKey) -> Boolean = { false },
        categoryOf: (LedgerEntry) -> String? = { null },
    ): Map<String, TransactionDetailUi> {
        if (keys.isEmpty()) return emptyMap()
        val byKey = ledger.entries.associateBy { it.key }
        val byAlias = ledger.entries.flatMap { e -> e.aliases.map { it to e } }.toMap()
        val memberships = Memberships(ledger)
        val reviewsOf = HashMap<TransactionKey, MutableList<ReviewKind>>()
        ledger.review.forEach { item -> item.entries.forEach { reviewsOf.getOrPut(it) { mutableListOf() } += reviewKind(item.reason) } }
        val partnerOf = HashMap<TransactionKey, TransactionKey>()
        ledger.transfers.forEach { t ->
            if (t.out != null && t.into != null) {
                partnerOf[t.out!!] = t.into!!
                partnerOf[t.into!!] = t.out!!
            }
        }
        fun rowOf(k: TransactionKey?) = k?.let { byKey[it] }?.let { row(it, memberships.of(it), categoryOf(it)) }
        val firstTimers by lazy { codes.godwill.themis.core.categories.newRecipients(ledger.entries) }

        val result = LinkedHashMap<String, TransactionDetailUi>()
        for (asked in keys) {
            val entry = byKey[asked] ?: byAlias[asked] ?: continue
            val reviews = reviewsOf[entry.key].orEmpty().distinct()
            val row = row(entry, memberships.of(entry), categoryOf(entry), reviews.isNotEmpty())
            result[asked.value] = TransactionDetailUi(
                row = row,
                counterpartyNumber = entry.counterpartyNumber?.takeIf { entry.counterpartyName != null },
                institution = entry.counterpartyInstitution,
                reference = entry.accountReference,
                location = entry.location,
                countryCode = entry.countryCode,
                balanceAfter = entry.balanceAfter?.let(::money),
                energyWh = entry.energyWh,
                messageCount = entry.messageKeys.size,
                templates = entry.messageKeys.mapNotNull(templateOf).distinct().sorted(),
                transferPartner = rowOf(partnerOf[entry.key]),
                refundOf = rowOf(entry.refundOf),
                reviews = reviews,
                payer = IncomeSources.payerOf(entry),
                paidIn = entry.treatment == Treatment.INCOME,
                askRide = row.unlabelled && row.category == null && !notRide(entry.key) && entry.key in firstTimers,
            )
        }
        return result
    }
}
