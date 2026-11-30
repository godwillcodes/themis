package codes.godwill.themis.digest

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.EventStatus
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.digest.DigestPayload
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.insights.InsightDefaults
import codes.godwill.themis.core.insights.InsightInput
import codes.godwill.themis.core.insights.Insights
import codes.godwill.themis.core.insights.headline
import java.time.LocalDateTime

/** A small made-up ledger for the digest tests. Every name, number and amount is synthetic. */
object DigestTestData {
    const val PERSON = "JANE EXAMPLE"
    const val PERSON_NUMBER = "0700000042"

    val asOf: Long = ms(2026, 11, 20, 18)

    fun ms(y: Int, mo: Int, d: Int, h: Int = 12): Long = LocalDateTime.of(y, mo, d, h, 0).atZone(NAIROBI).toInstant().toEpochMilli()

    private fun entry(k: String, at: Long, shillings: Long, kind: EventKind, account: Provider, name: String, number: String? = null) = LedgerEntry(
        key = TransactionKey.restore("msg:$k"), aliases = emptySet(), account = account, kind = kind, status = EventStatus.COMPLETED,
        treatment = Treatment.SPENDING, amount = Money(shillings * 100), fee = if (account == Provider.AIRTEL_MONEY) Money(1000) else null,
        occurredAtMs = at, timeIsApproximate = false, counterpartyName = name, counterpartyNumber = number,
        counterpartyInstitution = null, accountReference = null, location = null, countryCode = null,
        balanceAfter = null, energyWh = null, ids = setOf(k), messageKeys = setOf(MessageKey(k)), refundOf = null,
    )

    fun ledger(): Ledger {
        val entries = listOf(
            entry("sep-shop", ms(2026, 9, 2), 800, EventKind.CARD_DEBIT, Provider.ABSA, "NAIVAS WESTLANDS 2"),
            entry("oct-shop", ms(2026, 10, 5), 1000, EventKind.CARD_DEBIT, Provider.ABSA, "NAIVAS WESTLANDS 2"),
            entry("oct-jane", ms(2026, 10, 6), 1500, EventKind.SEND_TO_PERSON, Provider.AIRTEL_MONEY, PERSON, PERSON_NUMBER),
            entry("nov-shop", ms(2026, 11, 3), 2400, EventKind.CARD_DEBIT, Provider.ABSA, "NAIVAS WESTLANDS 2"),
            entry("nov-jane", ms(2026, 11, 4), 1500, EventKind.SEND_TO_PERSON, Provider.AIRTEL_MONEY, PERSON, PERSON_NUMBER),
            entry("nov-cafe", ms(2026, 11, 6), 655, EventKind.CARD_DEBIT, Provider.ABSA, "SUNRISE BAKERY"),
        ).sortedWith(compareBy<LedgerEntry> { it.occurredAtMs }.thenBy { it.key.value })
        return Ledger(entries, emptyList(), emptyList(), emptyList(), emptyList())
    }

    fun inputs(): DigestInputs {
        val all = Insights.compute(InsightInput(ledger(), asOf, categoryOf = InsightDefaults::categoryOf))
        return DigestInputs(all, headline(all, all.asOfMs))
    }

    fun payload(nameBusinesses: Boolean = false): DigestPayload {
        val i = inputs()
        return DigestPayload.build(i.all, i.headline, nameBusinesses = nameBusinesses)
    }
}
