package codes.godwill.themis.ui.preview

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.categories.CounterpartyId
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.MatchBasis
import codes.godwill.themis.core.engine.Transfer
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.insights.InsightInput
import codes.godwill.themis.core.insights.InsightValue
import codes.godwill.themis.core.insights.Insights
import codes.godwill.themis.core.insights.headline
import codes.godwill.themis.ui.model.Categories
import codes.godwill.themis.ui.model.InsightUiMapper
import codes.godwill.themis.ui.model.InsightsUi
import codes.godwill.themis.ui.model.LedgerUiMapper
import java.time.LocalDate

/**
 * Made-up history for the insights charts: half a year of invented spending, salary from ACME
 * LIMITED, a client payment from SUNRISE SOLAR LTD, a monthly move from Absa to Airtel Money (a
 * transfer, in no chart), rent to JANE EXAMPLE, rides, groceries, a refund. Passed through the real
 * core and mappers, so the charts show what the app will show. [thin] is a first week of use.
 */
internal object SampleStory {
    val today: LocalDate = LocalDate.of(2026, 12, 9)
    val nowMs: Long = SampleData.ms(2026, 12, 9, 18, 30)

    private val category = mapOf(
        "UBER" to "transport.ride_hailing",
        "BOLT" to "transport.ride_hailing",
        "NAIVAS" to "food.groceries",
        "JANE EXAMPLE" to "home.rent",
        "NETFLIX" to "subscriptions.digital",
        "JAVA HOUSE" to "food.eating_out",
        "KPLC PREPAID" to "bills.electricity",
        "EXAMPLE PHARMACY" to "health.pharmacy",
        "EXAMPLE BAR" to "entertainment.alcohol",
        "ACME LIMITED" to "income.salary",
        "SUNRISE SOLAR LTD" to "income.business",
    )

    private fun build(start: LocalDate, end: LocalDate, endMs: Long): Ledger {
        val out = ArrayList<LedgerEntry>()
        val transfers = ArrayList<Transfer>()
        var n = 500
        fun add(day: LocalDate, h: Int, m: Int, kind: EventKind, t: Treatment, shillings: Long, name: String?, account: Provider = Provider.ABSA, fee: Long? = null, number: String? = null): LedgerEntry {
            val e = SampleData.entry(n++, account, kind, t, shillings, SampleData.ms(day.year, day.monthValue, day.dayOfMonth, h, m), name = name, fee = fee, number = number)
            if (e.occurredAtMs <= endMs) out += e
            return e
        }
        var d = start
        var i = 0
        while (!d.isAfter(end)) {
            val dow = d.dayOfWeek.value
            val mo = d.monthValue
            // Rides on most weekdays; a dearer habit from October.
            if (dow <= 5 && i % 4 != 3) add(d, 8, 10, EventKind.PAYMENT, Treatment.SPENDING, if (mo >= 10) 640L + (i % 3) * 60 else 450L + (i % 3) * 40, if (i % 2 == 0) "UBER" else "BOLT", Provider.AIRTEL_MONEY, fee = 0)
            // Groceries on Saturdays, a big shop at month start.
            if (dow == 6) add(d, 11, 30, EventKind.CARD_DEBIT, Treatment.SPENDING, if (d.dayOfMonth <= 7) 9_800 else 3_200L + (i % 5) * 300, "NAIVAS")
            // Friday nights out, quieter in December.
            if (dow == 5) add(d, 22, 40, EventKind.CARD_DEBIT, Treatment.SPENDING, if (mo == 12) 1_200 else 2_600, "EXAMPLE BAR")
            // Coffee.
            if (dow == 2 || dow == 4) add(d, 10, 5, EventKind.PAYMENT, Treatment.SPENDING, 420, "JAVA HOUSE", Provider.AIRTEL_MONEY, fee = 0)
            // A kiosk the app cannot name a category for.
            if (dow == 3) add(d, 18, 40, EventKind.PAYMENT, Treatment.SPENDING, 150L + (i % 3) * 50, "EXAMPLE KIOSK", Provider.AIRTEL_MONEY, fee = 7)
            when (d.dayOfMonth) {
                1 -> {
                    add(d, 9, 0, EventKind.SEND_TO_PERSON, Treatment.SPENDING, 35_000, "JANE EXAMPLE", Provider.AIRTEL_MONEY, fee = 105, number = "0700000001")
                    add(d, 7, 0, EventKind.CARD_DEBIT, Treatment.SPENDING, 1_100, "NETFLIX")
                }
                5 -> add(d, 19, 0, EventKind.PAYMENT, Treatment.SPENDING, if (mo == 7) 4_000 else 2_000, "KPLC PREPAID", Provider.AIRTEL_MONEY, fee = 0)
                12 -> if (mo % 2 == 0) add(d, 13, 0, EventKind.CARD_DEBIT, Treatment.SPENDING, 2_850, "EXAMPLE PHARMACY")
                25 -> add(d, 10, 0, EventKind.ACCOUNT_CREDIT, Treatment.INCOME, 184_000, "ACME LIMITED")
                26 -> {
                    // Absa to Airtel Money: a transfer between the owner's own accounts, in no chart.
                    val o = add(d, 9, 0, EventKind.ACCOUNT_DEBIT, Treatment.TRANSFER, 20_000, null, Provider.ABSA)
                    val r = add(d, 9, 1, EventKind.RECEIPT, Treatment.TRANSFER, 20_000, null, Provider.AIRTEL_MONEY)
                    if (r.occurredAtMs <= endMs) transfers += Transfer(o.key, r.key, MatchBasis.REFERENCE)
                }
            }
            if (d == LocalDate.of(2026, 9, 18) || d == LocalDate.of(2026, 11, 14)) add(d, 15, 0, EventKind.ACCOUNT_CREDIT, Treatment.INCOME, 45_000, "SUNRISE SOLAR LTD")
            // December so far: a client payment, a credit whose texts name nobody, and a friend paying back.
            if (d == LocalDate.of(2026, 12, 2)) add(d, 14, 0, EventKind.ACCOUNT_CREDIT, Treatment.INCOME, 60_000, "SUNRISE SOLAR LTD")
            if (d == LocalDate.of(2026, 12, 4)) add(d, 11, 0, EventKind.ACCOUNT_CREDIT, Treatment.INCOME, 12_000, null)
            if (d == LocalDate.of(2026, 12, 6)) add(d, 18, 0, EventKind.RECEIPT, Treatment.INCOME, 3_500, "MARY EXAMPLE", Provider.AIRTEL_MONEY)
            // Sends to a friend, with fees.
            if (d.dayOfMonth == 15 && mo >= 8) add(d, 20, 15, EventKind.SEND_TO_PERSON, Treatment.SPENDING, 2_500, "JOHN EXAMPLE", Provider.AIRTEL_MONEY, fee = 33, number = "0700000002")
            d = d.plusDays(1)
            i++
        }
        return Ledger(out.sortedBy { it.occurredAtMs }, transfers, emptyList(), emptyList(), emptyList())
    }

    val ledger: Ledger by lazy { build(LocalDate.of(2026, 6, 1), today, nowMs) }

    /** A first week: messages start on the 3rd of December. */
    val thinLedger: Ledger by lazy { build(LocalDate.of(2026, 12, 3), today, nowMs) }

    private fun names(l: Ledger) = l.entries.mapNotNull { e -> CounterpartyId.of(e)?.let { it.value to titleCase(e.counterpartyName.orEmpty()) } }.toMap()

    private fun titleCase(s: String) = s.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }

    /** Any made-up ledger through the real core and mappers, as of [now]. */
    fun ui(l: Ledger, now: Long = nowMs): InsightsUi {
        val all = Insights.compute(InsightInput(l, now, categoryOf = { category[it.counterpartyName] }))
        val details = LedgerUiMapper.details(l, l.entries.map { it.key }, { null }) { e -> category[e.counterpartyName]?.let(Categories::display) }
        val names = names(l)
        return InsightUiMapper.map(all, headline(all, now), { k -> details[k.value]?.row }) { s: InsightValue.Subject -> names[s.id] }
    }

    val insights: InsightsUi by lazy { ui(ledger) }
    val thin: InsightsUi by lazy { ui(thinLedger) }
}
