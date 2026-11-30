package codes.godwill.themis.core.insights

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.engine.Gap
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.MatchBasis
import codes.godwill.themis.core.engine.ReviewItem
import codes.godwill.themis.core.engine.ReviewReason
import codes.godwill.themis.core.engine.Transfer
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.core.insights.Fx.card
import codes.godwill.themis.core.insights.Fx.entry
import codes.godwill.themis.core.insights.Fx.key
import codes.godwill.themis.core.insights.Fx.ms
import codes.godwill.themis.core.insights.Fx.send
import kotlin.random.Random

/** A large made-up ledger touching every insight: sends with banded fees, cards, top-ups, refunds, repeats, gaps, review. */
object Synthetic {
    private val CATEGORIES = listOf("transport.ride_hailing", "food.groceries", "food.eating_out", "entertainment.alcohol", "health.pharmacy", "home.rent", "people.support")

    class Data(val ledger: Ledger, val categories: Map<String, String>, val asOf: Long, val failed: List<FailedAttempt>)

    fun fee(amount: Long): Long = when {
        amount <= 100 -> 0
        amount <= 500 -> 7
        amount <= 1000 -> 13
        amount <= 2500 -> 25
        else -> 45
    }

    fun data(n: Int, days: Int = 150, seed: Int = 7): Data {
        val rnd = Random(seed)
        val start = ms(2026, 1, 1, 6)
        val entries = ArrayList<LedgerEntry>(n + 64)
        val transfers = ArrayList<Transfer>()
        val gaps = ArrayList<Gap>()
        val review = ArrayList<ReviewItem>()
        val cats = HashMap<String, String>()
        var lastCard: LedgerEntry? = null
        var lastAirtel: String? = null
        for (i in 0 until n) {
            val at = start + i.toLong() * days * DAY_MS / n + rnd.nextLong(0, 60 * 60 * 1000)
            val a = 50L + rnd.nextLong(0, 300) * 10
            val k = "e$i"
            when (i % 20) {
                0 -> {
                    entries += entry("$k-out", at, a * 3, EventKind.ACCOUNT_DEBIT, Provider.ABSA, Treatment.TRANSFER)
                    entries += entry(k, at + 60_000, a * 3, EventKind.RECEIPT, Provider.AIRTEL_MONEY, Treatment.TRANSFER)
                    transfers += Transfer(key("$k-out"), key(k), MatchBasis.REFERENCE)
                }
                in 1..6 -> {
                    entries += send(k, at, a, "07%08d".format(rnd.nextInt(0, 200)), fee = fee(a))
                    if (rnd.nextInt(4) == 0) cats[k] = "people.support"
                }
                in 7..11 -> {
                    val m = rnd.nextInt(0, 150)
                    val foreign = rnd.nextInt(25) == 0
                    val c = card(
                        k, at, if (foreign) a / 10 + 1 else a, "EXAMPLE MERCHANT $m",
                        location = if (m % 3 == 0) "NAIROBI" else null, country = if (m % 3 == 0) (if (foreign) "US" else "KE") else null,
                        currency = if (foreign) "USD" else "KES",
                    )
                    entries += c
                    cats[k] = CATEGORIES[m % CATEGORIES.size]
                    lastCard = c
                }
                12 -> entries += entry(k, at, a, EventKind.PAYMENT, fee = fee(a) / 2, name = "EXAMPLE TILL ${rnd.nextInt(30)}")
                13 -> entries += entry(k, at, 20 + rnd.nextLong(0, 10) * 10, EventKind.AIRTIME_TOP_UP)
                14 -> lastCard?.let { o ->
                    if (o.amount.currency == "KES") {
                        val orig = o.key.value.removePrefix("msg:")
                        entries += entry(k, at, o.amount.minorUnits / 200 + 1, EventKind.MERCHANT_REFUND, Provider.ABSA, Treatment.REFUND, refundOf = orig)
                    }
                }
                15 -> {
                    entries += entry(k, at, a * 2, EventKind.RECEIPT, treatment = Treatment.INCOME, name = "EXAMPLE PAYER")
                    if (rnd.nextInt(5) == 0) review += ReviewItem(ReviewReason.UNCONFIRMED_TRANSFER, listOf(key(k)))
                }
                else -> entries += entry(k, at, a, EventKind.SEND_TO_PERSON, treatment = Treatment.PROBABLE_TRANSFER, number = "0700000001")
            }
            if (i % 20 in 1..6) {
                lastAirtel?.let { prev -> if (rnd.nextInt(100) == 0) gaps += Gap(key(prev), key(k), Money(-rnd.nextLong(1, 5000) * 100)) }
                lastAirtel = k
            }
        }
        // Repeats: a monthly subscription, a weekly one that stops, monthly rent to a person.
        for (m in 0 until days / 30) {
            entries += card("sub$m", start + m * 30L * DAY_MS + 3 * DAY_MS, 1100, "EXAMPLE STREAMING")
            entries += send("rent$m", start + m * 30L * DAY_MS + DAY_MS, 25_000, "0700000094", fee = 45)
            cats["rent$m"] = "home.rent"
        }
        for (w in 0 until 6) entries += card("gym$w", start + w * 7L * DAY_MS + 2 * DAY_MS, 500, "EXAMPLE GYM")
        // One unusually large payment late in the history.
        val asOf = start + (days - 1) * DAY_MS
        entries += card("big", asOf - 2 * DAY_MS, 250_000, "EXAMPLE JEWELLER")
        val failed = (0 until 4).map { FailedAttempt(codes.godwill.themis.core.MessageKey("fail$it"), asOf - 3 * DAY_MS + it * 5 * 60_000L) }
        return Data(Fx.ledger(entries, transfers, gaps, review), cats, asOf, failed)
    }

    fun input(d: Data, ledger: Ledger = d.ledger) =
        InsightInput(ledger, d.asOf, categoryOf = Fx.categories(d.categories), failedAttempts = d.failed, notes = d.categories.keys.take(50).associate { key(it) to "x" })
}
