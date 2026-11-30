package codes.godwill.themis.core.digest

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.categories.CounterpartyId
import codes.godwill.themis.core.engine.Gap
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.ReviewItem
import codes.godwill.themis.core.engine.ReviewReason
import codes.godwill.themis.core.insights.AllInsights
import codes.godwill.themis.core.insights.Fx
import codes.godwill.themis.core.insights.Insight
import codes.godwill.themis.core.insights.InsightDefaults
import codes.godwill.themis.core.insights.InsightInput
import codes.godwill.themis.core.insights.Insights
import codes.godwill.themis.core.insights.headline

/**
 * A made-up ledger full of things that must never leave the phone: people's names and numbers,
 * account references and endings, balances, transaction IDs, card locations and countries, an
 * owner's custom category label and notes. Every value is synthetic.
 */
object DigestFixture {
    // People and their numbers. Numbers stay in the made-up range.
    const val PERSON_NAME = "JANE EXAMPLE"
    const val PERSON_NUMBER = "0700000042"

    // Values that must never appear in a payload, in any case.
    const val ACCOUNT_REFERENCE = "SENTREFQZ"
    const val ACCOUNT_ENDING = "XX9999"
    const val TRANSACTION_ID = "QZSENTXID"
    const val CARD_LOCATION = "SENTINEL MALL"
    const val COUNTRY = "QZ"
    const val CUSTOM_LABEL = "SENTINEL STASH"
    const val NOTE = "SENTINEL NOTE ABOUT RENT"
    const val CORNER_SHOP = "EXAMPLE CORNER SHOP"
    const val KIOSK = "SENTINEL KIOSK"
    const val BAKERY = "SUNRISE BAKERY"

    /** A balance whose digits would be a five-digit run if it ever leaked. */
    val BALANCE = Money(9876543)

    val asOf: Long = Fx.ms(2026, 11, 20, 18)

    val bakeryId: CounterpartyId = CounterpartyId.merchant("sunrise bakery")
    val cornerShopId: CounterpartyId = CounterpartyId.merchant("example corner shop")

    private fun hide(e: LedgerEntry) = e.copy(
        accountReference = ACCOUNT_REFERENCE,
        balanceAfter = BALANCE,
        ids = e.ids + TRANSACTION_ID,
        counterpartyNumber = e.counterpartyNumber ?: ACCOUNT_ENDING,
    )

    private fun send(k: String, at: Long, amount: Long, fee: Long) = hide(
        Fx.entry(k, at, amount, EventKind.SEND_TO_PERSON, Provider.AIRTEL_MONEY, fee = fee, name = PERSON_NAME, number = PERSON_NUMBER),
    )

    private fun card(k: String, at: Long, amount: Long, name: String) =
        hide(Fx.card(k, at, amount, name, location = CARD_LOCATION, country = COUNTRY))

    private fun till(k: String, at: Long, amount: Long) = hide(Fx.entry(k, at, amount, EventKind.PAYMENT, fee = 3, name = KIOSK))

    fun ledger(): Ledger {
        val e = listOf(
            card("sep-naivas", Fx.ms(2026, 9, 2), 800, "NAIVAS WESTLANDS 2"),
            card("oct-naivas", Fx.ms(2026, 10, 5), 1000, "NAIVAS WESTLANDS 2"),
            send("oct-jane", Fx.ms(2026, 10, 6), 1500, 25),
            card("oct-corner", Fx.ms(2026, 10, 7), 300, CORNER_SHOP),
            till("oct-kiosk", Fx.ms(2026, 10, 8), 200),
            card("nov-naivas", Fx.ms(2026, 11, 3), 2400, "NAIVAS WESTLANDS 2"),
            send("nov-jane-a", Fx.ms(2026, 11, 4, 9), 1500, 25),
            send("nov-jane-b", Fx.ms(2026, 11, 4, 15), 400, 7),
            card("nov-corner", Fx.ms(2026, 11, 5), 905, CORNER_SHOP),
            card("nov-bakery", Fx.ms(2026, 11, 6), 655, BAKERY),
            till("nov-kiosk", Fx.ms(2026, 11, 7), 350),
            card("nov-uber", Fx.ms(2026, 11, 8), 455, "UBER *TRIP"),
        )
        val review = listOf(ReviewItem(ReviewReason.UNCONFIRMED_TRANSFER, listOf(Fx.key("nov-kiosk"))))
        val gaps = listOf(Gap(Fx.key("nov-jane-b"), Fx.key("nov-jane-a"), Money(-1234)))
        return Fx.ledger(e, gaps = gaps, review = review)
    }

    /** The owner's own labels: a custom label for the kiosk, people.family for the person, the defaults otherwise. */
    fun categoryOf(e: LedgerEntry): String? {
        val k = e.key.value.removePrefix("msg:")
        return when {
            k.endsWith("kiosk") -> CUSTOM_LABEL
            k.contains("jane") -> "people.family"
            k.contains("corner") || k.contains("bakery") -> "food.eating_out"
            else -> InsightDefaults.categoryOf(e)
        }
    }

    fun input(ledger: Ledger = ledger(), asOfMs: Long = asOf) = InsightInput(
        ledger, asOfMs,
        categoryOf = ::categoryOf,
        notes = ledger.entries.associate { it.key to NOTE },
    )

    fun insights(ledger: Ledger = ledger(), asOfMs: Long = asOf): AllInsights = Insights.compute(input(ledger, asOfMs))

    fun headlineOf(all: AllInsights): List<Insight> = headline(all, all.asOfMs)

    fun payload(shareable: Set<CounterpartyId> = setOf(bakeryId), nameBusinesses: Boolean = true): DigestPayload {
        val all = insights()
        return DigestPayload.build(all, headlineOf(all), shareable, nameBusinesses)
    }

    /** Every value that must never be sent, as text to look for in any case. */
    val SENTINELS: List<String> = listOf(
        PERSON_NAME, "jane", "john", PERSON_NUMBER, PERSON_NUMBER.drop(1), ACCOUNT_REFERENCE, ACCOUNT_ENDING, "9999",
        TRANSACTION_ID, CARD_LOCATION, "mall", CUSTOM_LABEL, "stash", NOTE, "rent", CORNER_SHOP, "corner", "example",
        KIOSK, "kiosk", "98765", "98,765", "westlands", "msg:", "nov-", "oct-",
    )
}
