package codes.godwill.themis.core.categories

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.EventStatus
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment

/** Synthetic ledger entries. Every value is made up. */
internal object Fixtures {
    const val MINUTE = 60_000L
    const val T0 = 1_772_000_000_000L

    fun key(name: String) = TransactionKey.ofMessage(MessageKey(name))

    fun entry(
        k: String,
        kind: EventKind = EventKind.CARD_DEBIT,
        treatment: Treatment = Treatment.SPENDING,
        amount: Long = 1_000,
        currency: String = "KES",
        name: String? = null,
        number: String? = null,
        institution: String? = null,
        reference: String? = null,
        location: String? = null,
        country: String? = null,
        energyWh: Long? = null,
        account: Provider = if (kind in AIRTEL_KINDS) Provider.AIRTEL_MONEY else Provider.ABSA,
        status: EventStatus = EventStatus.COMPLETED,
        at: Long = T0,
        aliases: Set<TransactionKey> = emptySet(),
        fee: Long? = null,
    ) = LedgerEntry(
        key = key(k),
        aliases = aliases,
        account = account,
        kind = kind,
        status = status,
        treatment = treatment,
        amount = Money(amount * 100, currency),
        fee = fee?.let { Money(it * 100) },
        occurredAtMs = at,
        timeIsApproximate = false,
        counterpartyName = name,
        counterpartyNumber = number,
        counterpartyInstitution = institution,
        accountReference = reference,
        location = location,
        countryCode = country,
        balanceAfter = null,
        energyWh = energyWh,
        ids = emptySet(),
        messageKeys = setOf(MessageKey(k)),
    )

    private val AIRTEL_KINDS = setOf(
        EventKind.SEND_TO_PERSON, EventKind.PAYMENT, EventKind.RECEIPT, EventKind.BUNDLE_PURCHASE, EventKind.AIRTIME_TOP_UP,
    )

    fun id(value: String) = CategoryTree.of(value)
}
