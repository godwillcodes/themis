package codes.godwill.themis.data.db

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.EventStatus
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TemplateId
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.DecisionKind
import codes.godwill.themis.core.engine.Gap
import codes.godwill.themis.core.engine.GapId
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.MatchBasis
import codes.godwill.themis.core.engine.OrphanEvidence
import codes.godwill.themis.core.engine.ReviewItem
import codes.godwill.themis.core.engine.ReviewReason
import codes.godwill.themis.core.engine.StaleDecision
import codes.godwill.themis.core.engine.Transfer
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.engine.UncountedReason
import java.time.LocalDateTime

/*
 * Conversions between the core types and the rows. Each is exact: an event or a ledger stored
 * and read back is equal to the original, which IngestionTest checks.
 */

private fun money(minor: Long?, currency: String?): Money? =
    if (minor == null || currency == null) null else Money(minor, currency)

fun ParsedEvent.toRow(): EventRow = EventRow(
    messageKey = messageKey.value,
    parserVersion = parserVersion,
    provider = provider.name,
    template = template.value,
    kind = kind.name,
    status = status.name,
    amountMinor = amount?.minorUnits,
    amountCurrency = amount?.currency,
    feeMinor = fee?.minorUnits,
    feeCurrency = fee?.currency,
    balanceMinor = balanceAfter?.minorUnits,
    balanceCurrency = balanceAfter?.currency,
    counterpartyName = counterpartyName,
    counterpartyNumber = counterpartyNumber,
    accountReference = accountReference,
    location = location,
    countryCode = countryCode,
    counterpartyInstitution = counterpartyInstitution,
    energyWh = energyWh,
    primaryId = primaryId,
    secondaryId = secondaryId,
    printedTime = printedTime?.toString(),
    sentAtMs = sentAtMs,
    receivedAtMs = receivedAtMs,
)

fun EventRow.toEvent(): ParsedEvent = ParsedEvent(
    messageKey = MessageKey(messageKey),
    provider = Provider.valueOf(provider),
    template = TemplateId(template),
    parserVersion = parserVersion,
    kind = EventKind.valueOf(kind),
    status = EventStatus.valueOf(status),
    amount = money(amountMinor, amountCurrency),
    fee = money(feeMinor, feeCurrency),
    balanceAfter = money(balanceMinor, balanceCurrency),
    counterpartyName = counterpartyName,
    counterpartyNumber = counterpartyNumber,
    accountReference = accountReference,
    location = location,
    countryCode = countryCode,
    counterpartyInstitution = counterpartyInstitution,
    energyWh = energyWh,
    primaryId = primaryId,
    secondaryId = secondaryId,
    printedTime = printedTime?.let { LocalDateTime.parse(it) },
    sentAtMs = sentAtMs,
    receivedAtMs = receivedAtMs,
)

fun Ledger.toRows(): DerivedLedger {
    val entryRows = entries.mapIndexed { position, e ->
        LedgerEntryRow(
            txKey = e.key.value,
            position = position,
            account = e.account.name,
            kind = e.kind.name,
            status = e.status.name,
            treatment = e.treatment.name,
            amountMinor = e.amount.minorUnits,
            amountCurrency = e.amount.currency,
            feeMinor = e.fee?.minorUnits,
            feeCurrency = e.fee?.currency,
            occurredAtMs = e.occurredAtMs,
            timeIsApproximate = e.timeIsApproximate,
            counterpartyName = e.counterpartyName,
            counterpartyNumber = e.counterpartyNumber,
            counterpartyInstitution = e.counterpartyInstitution,
            accountReference = e.accountReference,
            location = e.location,
            countryCode = e.countryCode,
            balanceMinor = e.balanceAfter?.minorUnits,
            balanceCurrency = e.balanceAfter?.currency,
            energyWh = e.energyWh,
            refundOf = e.refundOf?.value,
            refundLinkConfirmed = e.refundLinkConfirmed,
            feeInferred = e.feeInferred,
        )
    }
    return DerivedLedger(
        entries = entryRows,
        entryMessages = entries.flatMap { e -> e.messageKeys.map { LedgerEntryMessageRow(it.value, e.key.value) } },
        entryAliases = entries.flatMap { e -> e.aliases.map { LedgerEntryAliasRow(e.key.value, it.value) } },
        entryIds = entries.flatMap { e -> e.ids.map { LedgerEntryIdRow(e.key.value, it) } },
        transfers = transfers.mapIndexed { i, t -> TransferRow(i, t.id.value, t.out?.value, t.into?.value, t.matchedBy.name) },
        gaps = gaps.mapIndexed { i, g ->
            GapRow(i, g.id.value, g.after.value, g.before.value, g.difference.minorUnits, g.difference.currency, g.reasonCode)
        },
        uncounted = orphanEvidence.mapIndexed { i, o -> UncountedMessageRow(o.message.value, i, o.kind.name, o.reason.name) },
        reviewItems = review.mapIndexed { i, r -> ReviewItemRow(i, r.id.value, r.reason.name) },
        reviewEntries = review.flatMapIndexed { i, r -> r.entries.mapIndexed { o, k -> ReviewItemEntryRow(i, o, k.value) } },
        reviewMessages = review.flatMapIndexed { i, r -> r.messages.mapIndexed { o, k -> ReviewItemMessageRow(i, o, k.value) } },
        staleDecisions = staleDecisions.mapIndexed { i, d -> StaleDecisionRow(i, d.kind.name, d.gap?.value) },
        staleDecisionKeys = staleDecisions.flatMapIndexed { i, d -> d.keys.mapIndexed { o, k -> StaleDecisionKeyRow(i, o, k.value) } },
    )
}

fun EntryWithParts.toEntry(): LedgerEntry = LedgerEntry(
    key = TransactionKey.restore(entry.txKey),
    aliases = aliases.map { TransactionKey.restore(it.aliasKey) }.toSet(),
    account = Provider.valueOf(entry.account),
    kind = EventKind.valueOf(entry.kind),
    status = EventStatus.valueOf(entry.status),
    treatment = Treatment.valueOf(entry.treatment),
    amount = Money(entry.amountMinor, entry.amountCurrency),
    fee = money(entry.feeMinor, entry.feeCurrency),
    occurredAtMs = entry.occurredAtMs,
    timeIsApproximate = entry.timeIsApproximate,
    counterpartyName = entry.counterpartyName,
    counterpartyNumber = entry.counterpartyNumber,
    counterpartyInstitution = entry.counterpartyInstitution,
    accountReference = entry.accountReference,
    location = entry.location,
    countryCode = entry.countryCode,
    balanceAfter = money(entry.balanceMinor, entry.balanceCurrency),
    energyWh = entry.energyWh,
    ids = ids.map { it.providerId }.toSet(),
    messageKeys = messages.map { MessageKey(it.messageKey) }.toSet(),
    refundOf = entry.refundOf?.let { TransactionKey.restore(it) },
    refundLinkConfirmed = entry.refundLinkConfirmed,
    feeInferred = entry.feeInferred,
)

fun TransferRow.toTransfer(): Transfer = Transfer(
    out = outKey?.let { TransactionKey.restore(it) },
    into = intoKey?.let { TransactionKey.restore(it) },
    matchedBy = MatchBasis.valueOf(matchedBy),
)

fun GapRow.toGap(): Gap = Gap(
    after = TransactionKey.restore(afterKey),
    before = TransactionKey.restore(beforeKey),
    difference = Money(differenceMinor, differenceCurrency),
    reasonCode = reasonCode,
)

fun UncountedMessageRow.toOrphan(): OrphanEvidence =
    OrphanEvidence(MessageKey(messageKey), EventKind.valueOf(kind), UncountedReason.valueOf(reason))

fun ReviewItemWithParts.toReviewItem(): ReviewItem = ReviewItem(
    reason = ReviewReason.valueOf(item.reason),
    entries = entries.sortedBy { it.ordinal }.map { TransactionKey.restore(it.txKey) },
    messages = messages.sortedBy { it.ordinal }.map { MessageKey(it.messageKey) },
)

fun StaleDecisionWithKeys.toStale(): StaleDecision = StaleDecision(
    kind = DecisionKind.valueOf(decision.kind),
    keys = keys.sortedBy { it.ordinal }.map { TransactionKey.restore(it.txKey) },
    gap = decision.gapId?.let { GapId(it) },
)

/** Reads the whole stored ledger back as the core type. Call inside a transaction for a consistent read. */
suspend fun LedgerDao.load(): Ledger = Ledger(
    entries = allEntries().map { it.toEntry() },
    transfers = transfers().map { it.toTransfer() },
    gaps = gaps().map { it.toGap() },
    orphanEvidence = uncounted().map { it.toOrphan() },
    review = reviewItems().map { it.toReviewItem() },
    staleDecisions = staleDecisions().map { it.toStale() },
)
