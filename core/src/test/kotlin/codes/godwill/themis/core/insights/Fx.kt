package codes.godwill.themis.core.insights

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.EventStatus
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.categories.CategoryTree
import codes.godwill.themis.core.categories.CounterpartyId
import codes.godwill.themis.core.categories.MerchantNormaliser
import codes.godwill.themis.core.engine.Gap
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.ReviewItem
import codes.godwill.themis.core.engine.Transfer
import codes.godwill.themis.core.engine.Treatment
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Synthetic fixtures for the insight tests. Every name, number and amount is made up. */
object Fx {
    fun ms(y: Int, mo: Int, d: Int, h: Int = 12, mi: Int = 0): Long =
        LocalDateTime.of(y, mo, d, h, mi).atZone(NAIROBI).toInstant().toEpochMilli()

    fun kes(shillings: Long) = Money(shillings * 100)
    fun key(k: String): TransactionKey = TransactionKey.restore("msg:$k")

    fun entry(
        k: String,
        at: Long,
        amount: Long,
        kind: EventKind = EventKind.PAYMENT,
        account: Provider = Provider.AIRTEL_MONEY,
        treatment: Treatment = Treatment.SPENDING,
        fee: Long? = null,
        name: String? = null,
        number: String? = null,
        location: String? = null,
        country: String? = null,
        currency: String = "KES",
        refundOf: String? = null,
        institution: String? = null,
        energyWh: Long? = null,
        minor: Boolean = false,
    ) = LedgerEntry(
        key = key(k), aliases = emptySet(), account = account, kind = kind, status = EventStatus.COMPLETED,
        treatment = treatment,
        amount = Money(if (minor) amount else amount * 100, currency),
        fee = fee?.let { Money(if (minor) it else it * 100, currency) },
        occurredAtMs = at, timeIsApproximate = false, counterpartyName = name, counterpartyNumber = number,
        counterpartyInstitution = institution, accountReference = null, location = location, countryCode = country,
        balanceAfter = null, energyWh = energyWh, ids = setOf(k), messageKeys = setOf(MessageKey(k)),
        refundOf = refundOf?.let { key(it) },
    )

    fun send(k: String, at: Long, amount: Long, number: String, fee: Long? = null, treatment: Treatment = Treatment.SPENDING) =
        entry(k, at, amount, EventKind.SEND_TO_PERSON, Provider.AIRTEL_MONEY, treatment, fee = fee, name = "JOHN EXAMPLE", number = number)

    fun card(k: String, at: Long, amount: Long, name: String, location: String? = null, country: String? = null, currency: String = "KES") =
        entry(k, at, amount, EventKind.CARD_DEBIT, Provider.ABSA, name = name, location = location, country = country, currency = currency)

    fun ledger(
        entries: List<LedgerEntry>,
        transfers: List<Transfer> = emptyList(),
        gaps: List<Gap> = emptyList(),
        review: List<ReviewItem> = emptyList(),
    ) = Ledger(entries.sortedWith(compareBy<LedgerEntry> { it.occurredAtMs }.thenBy { it.key.value }), transfers, gaps, emptyList(), review)

    /** Categories by entry key. Every ID must be a [CategoryTree] ID, so a fixture cannot drift from the tree. */
    fun categories(map: Map<String, String>): (LedgerEntry) -> String? {
        map.values.forEach { CategoryTree.of(it) }
        return { e -> map[e.key.value.removePrefix("msg:")] }
    }

    /** The default merchant identity of a counterparty printed as [name]. */
    fun merchantId(name: String): String = CounterpartyId.merchant(assertNotNull(MerchantNormaliser.identity(name))).value

    /** The default identity of a person: [send] always names "JOHN EXAMPLE". */
    fun personId(number: String, name: String = "JOHN EXAMPLE"): String = assertNotNull(CounterpartyId.person(name, number)).value

    fun input(
        ledger: Ledger,
        asOf: Long,
        categories: Map<String, String> = emptyMap(),
        notes: Map<TransactionKey, String> = emptyMap(),
        failed: List<FailedAttempt>? = null,
    ) = InsightInput(ledger, asOf, categoryOf = categories(categories), notes = notes, failedAttempts = failed)

    fun ctx(ledger: Ledger, asOf: Long, categories: Map<String, String> = emptyMap()) = InsightContext.of(input(ledger, asOf, categories))

    /**
     * Every figure's keys resolve to entries of the ledger, its lines add up to its total, and each
     * line is an entry's amount, its negative (a refund), its fee, or a gap's difference.
     */
    fun assertTraces(result: HasFigures, ledger: Ledger): Int {
        val byKey = ledger.entries.associateBy { it.key }
        val gapDiffs = ledger.gaps.groupBy({ it.before }, { it.difference })
        var lines = 0
        for (f in result.figures()) {
            assertEquals(f.lines.fold(Money(0, f.total.currency)) { a, l -> a + l.amount }, f.total, "a figure is the sum of its lines")
            for (l in f.lines) {
                val e = assertNotNull(byKey[l.key], "a figure line names an entry in the ledger")
                val allowed = listOfNotNull(e.amount, -e.amount, e.fee) + gapDiffs[l.key].orEmpty()
                assertTrue(l.amount in allowed, "a line is an entry's amount, a refund, a fee or a gap")
                lines++
            }
        }
        return lines
    }
}
