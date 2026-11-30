package codes.godwill.themis.ui.preview

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.EventStatus
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.Gap
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.LedgerEntry
import codes.godwill.themis.core.engine.MatchBasis
import codes.godwill.themis.core.engine.ReviewItem
import codes.godwill.themis.core.engine.ReviewReason
import codes.godwill.themis.core.engine.Transfer
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.ui.model.CategoryGroupUi
import codes.godwill.themis.ui.model.CategoryPickerUi
import codes.godwill.themis.ui.model.CategoryUi
import codes.godwill.themis.ui.model.LedgerUiMapper
import codes.godwill.themis.ui.model.OnboardingUi
import codes.godwill.themis.ui.model.UnknownMessageRef
import java.time.LocalDateTime
import java.time.YearMonth

/**
 * Made-up data for previews and tests. Every name, number and amount is invented: names like
 * JANE EXAMPLE, phone numbers in 0700000000 to 0700000099, round shilling amounts. Built as an
 * engine Ledger and passed through the real mapper, so previews show what the app will show.
 */
internal object SampleData {
    val month: YearMonth = YearMonth.of(2026, 11)
    val nowMs: Long = ms(2026, 11, 29, 18, 0)

    fun ms(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long =
        LocalDateTime.of(y, mo, d, h, mi).atZone(NAIROBI).toInstant().toEpochMilli()

    fun key(n: Int): TransactionKey = TransactionKey.ofMessage(MessageKey("sample-%02d".format(n)))
    fun msg(n: Int, part: Char = 'a'): MessageKey = MessageKey("sample-%02d-%c".format(n, part))

    fun entry(
        n: Int,
        account: Provider,
        kind: EventKind,
        treatment: Treatment,
        shillings: Long,
        at: Long,
        name: String? = null,
        number: String? = null,
        fee: Long? = null,
        currency: String = "KES",
        minor: Long? = null,
        approximate: Boolean = false,
        balanceAfter: Long? = null,
        messages: Int = 1,
        refundOf: TransactionKey? = null,
        status: EventStatus = EventStatus.COMPLETED,
        reference: String? = null,
        country: String? = null,
    ) = LedgerEntry(
        key = key(n),
        aliases = emptySet(),
        account = account,
        kind = kind,
        status = status,
        treatment = treatment,
        amount = Money(minor ?: (shillings * 100), currency),
        fee = fee?.let { Money(it * 100) },
        occurredAtMs = at,
        timeIsApproximate = approximate,
        counterpartyName = name,
        counterpartyNumber = number,
        counterpartyInstitution = null,
        accountReference = reference,
        location = null,
        countryCode = country,
        balanceAfter = balanceAfter?.let { Money(it * 100) },
        energyWh = null,
        ids = emptySet(),
        messageKeys = (0 until messages).map { msg(n, 'a' + it) }.toSet(),
        refundOf = refundOf,
    )

    val ledger: Ledger by lazy {
        val entries = listOf(
            entry(1, Provider.ABSA, EventKind.CARD_DEBIT, Treatment.SPENDING, 3_450, ms(2026, 11, 29, 12, 10), name = "EXAMPLE SUPERMARKET", reference = "XX0000"),
            entry(2, Provider.AIRTEL_MONEY, EventKind.SEND_TO_PERSON, Treatment.SPENDING, 1_250, ms(2026, 11, 29, 9, 30), name = "JANE EXAMPLE", number = "0700000001", fee = 15, balanceAfter = 8_200),
            entry(3, Provider.ABSA, EventKind.CARD_DEBIT, Treatment.PENDING_HOLD, 640, ms(2026, 11, 28, 22, 15), name = "EXAMPLE RIDES", status = EventStatus.PENDING, messages = 2),
            entry(4, Provider.ABSA, EventKind.ACCOUNT_DEBIT, Treatment.TRANSFER, 5_000, ms(2026, 11, 28, 8, 0), name = "AIRTEL MONEY"),
            entry(5, Provider.AIRTEL_MONEY, EventKind.RECEIPT, Treatment.TRANSFER, 5_000, ms(2026, 11, 28, 8, 1), name = "ABSA BANK", balanceAfter = 9_465),
            entry(6, Provider.ABSA, EventKind.ACCOUNT_CREDIT, Treatment.INCOME, 85_000, ms(2026, 11, 25, 10, 0), name = "EXAMPLE EMPLOYER LTD"),
            entry(7, Provider.AIRTEL_MONEY, EventKind.RECEIPT, Treatment.PROBABLE_TRANSFER, 2_000, ms(2026, 11, 24, 19, 20), name = "JOHN EXAMPLE", number = "0700000002", balanceAfter = 4_465),
            entry(8, Provider.ABSA, EventKind.MERCHANT_REFUND, Treatment.REFUND, 500, ms(2026, 11, 23, 15, 45), name = "EXAMPLE SHOP", refundOf = key(9)),
            entry(9, Provider.ABSA, EventKind.CARD_DEBIT, Treatment.SPENDING, 1_500, ms(2026, 11, 20, 13, 5), name = "EXAMPLE SHOP"),
            entry(10, Provider.AIRTEL_MONEY, EventKind.AIRTIME_TOP_UP, Treatment.SPENDING, 100, ms(2026, 11, 22, 7, 40), approximate = true, balanceAfter = 2_465),
            entry(11, Provider.ABSA, EventKind.CARD_DEBIT, Treatment.SPENDING, 0, ms(2026, 11, 21, 3, 0), name = "EXAMPLE STREAMING", currency = "USD", minor = 1_299, country = "US"),
            entry(12, Provider.AIRTEL_MONEY, EventKind.PAYMENT, Treatment.SPENDING, 2_000, ms(2026, 11, 19, 18, 30), name = "KENYA POWER PREPAID", fee = 10, balanceAfter = 2_565, messages = 2),
            entry(13, Provider.ABSA, EventKind.CARD_DEBIT, Treatment.UNSETTLED_HOLD, 4_000, ms(2026, 11, 10, 21, 0), name = "EXAMPLE HOTEL", status = EventStatus.PENDING),
            entry(14, Provider.AIRTEL_MONEY, EventKind.RECEIPT, Treatment.TRANSFER, 3_000, ms(2026, 11, 15, 11, 0), name = "ABSA BANK", balanceAfter = 4_575),
        )
        Ledger(
            entries = entries.sortedBy { it.occurredAtMs },
            transfers = listOf(
                Transfer(out = key(4), into = key(5), matchedBy = MatchBasis.OWN_IDENTITY),
                Transfer(out = null, into = key(14), matchedBy = MatchBasis.OWN_IDENTITY),
            ),
            // The gap sits after entry 5 and before entry 2, the next Airtel Money message.
            gaps = listOf(Gap(after = key(5), before = key(2), difference = Money(-30_000))),
            orphanEvidence = emptyList(),
            review = listOf(
                ReviewItem(ReviewReason.UNCONFIRMED_TRANSFER, listOf(key(7))),
                ReviewItem(ReviewReason.UNCONFIRMED_REFUND_LINK, listOf(key(8), key(9))),
                ReviewItem(ReviewReason.BALANCE_GAP, listOf(key(5), key(2))),
                ReviewItem(ReviewReason.UNSETTLED_HOLD, listOf(key(13))),
                ReviewItem(ReviewReason.ONE_SIDED_TRANSFER, listOf(key(14))),
                ReviewItem(ReviewReason.EVIDENCE_WITHOUT_ALERT, emptyList(), listOf(MessageKey("sample-ev-1"))),
            ),
        )
    }

    val unknown = listOf(
        UnknownMessageRef(MessageKey("sample-unknown-1"), ms(2026, 11, 27, 16, 2), "Airtel Money"),
        UnknownMessageRef(MessageKey("sample-unknown-2"), ms(2026, 11, 18, 9, 12), "Absa"),
    )

    val categories: Map<TransactionKey, String> = mapOf(
        key(1) to "Groceries",
        key(9) to "Household",
        key(12) to "Electricity",
    )

    /** Template names for made-up messages, chosen by account and kind. */
    fun templateOf(k: MessageKey): String? {
        val entry = ledger.entries.firstOrNull { k in it.messageKeys } ?: return null
        val base = when (entry.account) {
            Provider.AIRTEL_MONEY -> "airtel"
            Provider.ABSA -> "absa"
            Provider.PESALINK -> "pesalink"
            Provider.KENYA_POWER -> "kplc"
        }
        val part = if (k.value.endsWith("-b")) ".settled" else ""
        return "$base.${entry.kind.name.lowercase()}$part"
    }

    val overview by lazy { LedgerUiMapper.overview(ledger, month, nowMs, categories, unknown.size) }
    val review by lazy { LedgerUiMapper.review(ledger, unknown) }
    val rows by lazy { overview.days.flatMap { it.rows } }
    val details by lazy {
        ledger.entries.associate { e ->
            e.key.value to LedgerUiMapper.detail(ledger, e.key, ::templateOf, categories[e.key])!!
        }
    }

    val onboarding = OnboardingUi(senders = listOf("Airtel Money", "Absa", "PesaLink", "Kenya Power"))

    private val groceries = CategoryUi("food.groceries", "Groceries", "Food")
    private val eatingOut = CategoryUi("food.eating_out", "Eating out", "Food")
    private val household = CategoryUi("home.household", "Household", "Home")

    val categoryGroups = listOf(
        CategoryGroupUi("Food", listOf(groceries, eatingOut)),
        CategoryGroupUi("Transport", listOf(CategoryUi("transport.ride_hailing", "Ride-hailing", "Transport"), CategoryUi("transport.fuel", "Fuel", "Transport"), CategoryUi("transport.matatu", "Matatu", "Transport"))),
        CategoryGroupUi("Home", listOf(household, CategoryUi("home.rent", "Rent", "Home"), CategoryUi("home.electricity", "Electricity", "Home"))),
        CategoryGroupUi("Entertainment", listOf(CategoryUi("fun.alcohol", "Alcohol", "Entertainment"), CategoryUi("fun.streaming", "Streaming", "Entertainment"))),
        CategoryGroupUi("Health", listOf(CategoryUi("health.pharmacy", "Pharmacy", "Health"))),
        CategoryGroupUi("People", listOf(CategoryUi("people.family", "Family", "People"), CategoryUi("people.gift", "Gift", "People"))),
    )

    val picker by lazy {
        CategoryPickerUi(
            transaction = rows.first { it.title == "EXAMPLE SUPERMARKET" },
            suggestions = listOf(groceries, household, eatingOut),
            groups = categoryGroups,
        )
    }

    val personPicker by lazy {
        CategoryPickerUi(
            transaction = rows.first { it.title == "JANE EXAMPLE" },
            suggestions = listOf(CategoryUi("people.family", "Family", "People"), CategoryUi("home.rent", "Rent", "Home"), CategoryUi("people.gift", "Gift", "People")),
            groups = categoryGroups,
            isPerson = true,
        )
    }
}
