package codes.godwill.themis.core.engine

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.EventKind.ACCOUNT_CREDIT
import codes.godwill.themis.core.EventKind.ACCOUNT_DEBIT
import codes.godwill.themis.core.EventKind.AIRTIME_TOP_UP
import codes.godwill.themis.core.EventKind.BUNDLE_PURCHASE
import codes.godwill.themis.core.EventKind.CARD_DEBIT
import codes.godwill.themis.core.EventKind.ELECTRICITY_TOKEN
import codes.godwill.themis.core.EventKind.EVIDENCE_RECEIVED
import codes.godwill.themis.core.EventKind.EVIDENCE_SENT
import codes.godwill.themis.core.EventKind.MERCHANT_REFUND
import codes.godwill.themis.core.EventKind.PAYMENT
import codes.godwill.themis.core.EventKind.RECEIPT
import codes.godwill.themis.core.EventKind.REVERSAL
import codes.godwill.themis.core.EventKind.SEND_TO_PERSON
import codes.godwill.themis.core.EventStatus
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.NAIROBI
import codes.godwill.themis.core.ParsedEvent
import codes.godwill.themis.core.Provider
import codes.godwill.themis.core.TemplateId
import codes.godwill.themis.core.TransactionKey
import java.time.LocalDateTime
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Specification scenarios for phase 4 (PHASE4-RULES.txt and the KDoc in Engine.kt).
 *
 * Written independently of the implementation, from the rules: each test encodes one written
 * rule or contract promise, and where a rule has a boundary or a "never", a scenario tries to
 * break it. All data is made up.
 *
 * Every scenario built with [ledgerOf] also checks three contract promises for free:
 * every message key appears in exactly one entry or one orphan-evidence record, every review
 * item names entries and messages that exist, and the same events in reverse order give an
 * equal ledger.
 *
 * Changed after the fact, by recorded decision or review finding only (each change is
 * commented where it is made):
 *  - D1: unpaired money from the owner's own identity is a one-sided TRANSFER with a
 *    ONE_SIDED_TRANSFER review item, never income. Two scenarios below now expect that.
 *  - D3: every uncounted (orphan) record carries an UncountedReason, so the expected
 *    OrphanEvidence values name one. Nothing else in those scenarios changed.
 *  - Review finding 1: the Absa "money received from M-PESA" message was built here as an
 *    account credit, but the parser emits it as EVIDENCE_RECEIVED beside its own credit
 *    alert. [absaMpesaReceived] now builds the evidence, and the three scenarios that used it
 *    pair it with a credit alert.
 *  - Review finding 2: money sent to an account of the owner's at a bank or wallet the app does
 *    not read is a one-sided transfer, so one scenario's Airtel send to the owner's own name now
 *    expects that.
 */
class LedgerScenariosTest {

    // ===================================================================== fixtures

    private val engine: LedgerBuilder = LedgerEngine()
    private val defaults = EngineSettings()

    /** The owner: an Airtel number, an Absa ending, a printed name and the bank's sender name. */
    private val own = OwnIdentity(
        airtelNumber = "0700000001",
        absaEnding = "0000",
        names = listOf("JANE EXAMPLE", "ABSA BANK"),
    )

    /** A mid-month Thursday morning, Nairobi time. */
    private val base: LocalDateTime = LocalDateTime.of(2026, 1, 15, 10, 0)

    private fun at(day: Long = 0, minute: Long = 0): LocalDateTime = base.plusDays(day).plusMinutes(minute)
    private fun ms(time: LocalDateTime): Long = time.atZone(NAIROBI).toInstant().toEpochMilli()
    private fun kes(shillings: Long, cents: Long = 0): Money = Money(shillings * 100 + cents)

    private fun ofMsg(e: ParsedEvent): TransactionKey = TransactionKey.ofMessage(e.messageKey)
    private fun ofAm(id: String): TransactionKey = TransactionKey.ofAirtelId(id)

    // ---- Airtel Money events, shaped like AirtelMoneyParser output

    private fun airtel(
        key: String,
        kind: EventKind,
        template: String,
        id: String?,
        amount: Money,
        balance: Money?,
        printed: LocalDateTime?,
        fee: Money? = null,
        name: String? = null,
        number: String? = null,
        reference: String? = null,
        secondaryId: String? = null,
        status: EventStatus = EventStatus.COMPLETED,
        sentAtMs: Long? = printed?.let { ms(it) + 20_000L },
        receivedAtMs: Long = (sentAtMs ?: ms(base)) + 5_000L,
    ) = ParsedEvent(
        messageKey = MessageKey(key),
        provider = Provider.AIRTEL_MONEY,
        template = TemplateId(template),
        parserVersion = 1,
        kind = kind,
        status = status,
        amount = amount,
        fee = fee,
        balanceAfter = balance,
        counterpartyName = name,
        counterpartyNumber = number,
        accountReference = reference,
        primaryId = id,
        secondaryId = secondaryId,
        printedTime = printed,
        sentAtMs = sentAtMs,
        receivedAtMs = receivedAtMs,
    )

    private fun receipt(key: String, id: String?, amount: Money, balance: Money, printed: LocalDateTime, name: String, number: String? = null) =
        airtel(key, RECEIPT, "airtel.received", id, amount, balance, printed, name = name, number = number)

    private fun send(key: String, id: String, amount: Money, fee: Money, balance: Money, printed: LocalDateTime, name: String = "JOHN EXAMPLE", number: String = "0700000050", secondaryId: String? = null) =
        airtel(key, SEND_TO_PERSON, "airtel.send_to_person", id, amount, balance, printed, fee = fee, name = name, number = number, secondaryId = secondaryId)

    private fun tillGeneric(key: String, id: String, amount: Money, fee: Money, balance: Money, printed: LocalDateTime) =
        airtel(key, PAYMENT, "airtel.till_generic", id, amount, balance, printed, fee = fee)

    private fun payAccount(key: String, id: String, amount: Money, fee: Money, balance: Money, printed: LocalDateTime, name: String, reference: String, secondaryId: String? = null) =
        airtel(key, PAYMENT, "airtel.pay_account", id, amount, balance, printed, fee = fee, name = name, reference = reference, secondaryId = secondaryId)

    private fun electricity(key: String, id: String, amount: Money, fee: Money, balance: Money, printed: LocalDateTime) =
        airtel(key, PAYMENT, "airtel.electricity", id, amount, balance, printed, fee = fee, name = "KPLC PREPAID")

    private fun bundle(key: String, id: String, amount: Money, balance: Money, printed: LocalDateTime) =
        airtel(key, BUNDLE_PURCHASE, "airtel.bundle", id, amount, balance, printed, name = "EXAMPLE BUNDLES")

    /** The airtime template prints no date, so the time comes from the phone. */
    private fun airtime(key: String, id: String, amount: Money, balance: Money, sentAtMs: Long) =
        airtel(key, AIRTIME_TOP_UP, "airtel.airtime", id, amount, balance, printed = null, number = "0700000002", sentAtMs = sentAtMs)

    // ---- Absa events, shaped like AbsaParser output: no printed time, no balance

    private fun absa(
        key: String,
        kind: EventKind,
        template: String,
        amount: Money,
        sentAtMs: Long,
        status: EventStatus = EventStatus.COMPLETED,
        name: String? = null,
        reference: String? = "XX0000",
        location: String? = null,
        country: String? = null,
        primaryId: String? = null,
        secondaryId: String? = null,
        receivedAtMs: Long = sentAtMs + 3_000L,
    ) = ParsedEvent(
        messageKey = MessageKey(key),
        provider = Provider.ABSA,
        template = TemplateId(template),
        parserVersion = 1,
        kind = kind,
        status = status,
        amount = amount,
        counterpartyName = name,
        accountReference = reference,
        location = location,
        countryCode = country,
        primaryId = primaryId,
        secondaryId = secondaryId,
        printedTime = null,
        sentAtMs = sentAtMs,
        receivedAtMs = receivedAtMs,
    )

    private fun absaDebit(key: String, amount: Money, sentAtMs: Long) =
        absa(key, ACCOUNT_DEBIT, "absa.account_debit", amount, sentAtMs)

    private fun absaCard(key: String, amount: Money, sentAtMs: Long, merchant: String = "EXAMPLE STORE", status: EventStatus = EventStatus.COMPLETED) =
        absa(key, CARD_DEBIT, "absa.card_debit", amount, sentAtMs, status = status, name = merchant, location = "Nairobi", country = "KE")

    private fun absaCredit(key: String, amount: Money, sentAtMs: Long) =
        absa(key, ACCOUNT_CREDIT, "absa.account_credit", amount, sentAtMs)

    /**
     * "You have received ... MPESA ref ... to your account XX0000": evidence of an Absa credit, shaped
     * exactly as AbsaParser emits it (EVIDENCE_RECEIVED, the reference as the secondary ID, the
     * owner's own account as the account reference). Absa sends its own credit alert for the money.
     */
    private fun absaMpesaReceived(key: String, amount: Money, sentAtMs: Long, mpesaRef: String) =
        absa(key, EVIDENCE_RECEIVED, "absa.mpesa_received", amount, sentAtMs, secondaryId = mpesaRef)

    private fun absaReversal(key: String, amount: Money, sentAtMs: Long) =
        absa(key, REVERSAL, "absa.reversal", amount, sentAtMs)

    private fun absaRefund(key: String, amount: Money, sentAtMs: Long, merchant: String = "EXAMPLE STORE") =
        absa(key, MERCHANT_REFUND, "absa.merchant_refund", amount, sentAtMs, name = merchant, location = "Nairobi", country = "KE")

    private fun absaForeignCard(key: String, amount: Money, sentAtMs: Long) =
        absa(key, CARD_DEBIT, "absa.foreign_card_debit", amount, sentAtMs, name = "EXAMPLE.COM", reference = "XXXX0000", country = "US")

    /** "M-PESA payment accepted": evidence of an Absa debit, with a Trans ID and an M-PESA reference. */
    private fun absaMpesaPayment(key: String, amount: Money, sentAtMs: Long, transId: String, mpesaRef: String, recipient: String = "0700000050", name: String = "JOHN EXAMPLE") =
        absa(key, EVIDENCE_SENT, "absa.mpesa_payment", amount, sentAtMs, name = name, reference = recipient, primaryId = transId, secondaryId = mpesaRef)

    // ---- PesaLink and Kenya Power evidence

    private fun pesaLink(
        key: String,
        kind: EventKind,
        amount: Money,
        sentAtMs: Long,
        name: String = "JOHN EXAMPLE",
        institution: String = "EXAMPLE BANK",
        receivedAtMs: Long = sentAtMs + 3_000L,
    ) = ParsedEvent(
        messageKey = MessageKey(key),
        provider = Provider.PESALINK,
        template = TemplateId(if (kind == EVIDENCE_SENT) "pesalink.sent" else "pesalink.received"),
        parserVersion = 1,
        kind = kind,
        amount = amount,
        counterpartyName = name,
        accountReference = "***9999",
        counterpartyInstitution = institution,
        printedTime = null,
        sentAtMs = sentAtMs,
        receivedAtMs = receivedAtMs,
    )

    private fun token(key: String, amount: Money, energyWh: Long, printed: LocalDateTime) = ParsedEvent(
        messageKey = MessageKey(key),
        provider = Provider.KENYA_POWER,
        template = TemplateId("kplc.token"),
        parserVersion = 1,
        kind = ELECTRICITY_TOKEN,
        amount = amount,
        energyWh = energyWh,
        printedTime = printed,
        sentAtMs = ms(printed) + 30_000L,
        receivedAtMs = ms(printed) + 35_000L,
    )

    // ---- Expected entries, for scenarios where every field is determined by one message

    private fun expectedAirtel(e: ParsedEvent, treatment: Treatment) = LedgerEntry(
        key = ofAm(e.primaryId!!),
        aliases = emptySet(),
        account = Provider.AIRTEL_MONEY,
        kind = e.kind,
        status = EventStatus.COMPLETED,
        treatment = treatment,
        amount = e.amount!!,
        fee = e.fee,
        occurredAtMs = e.printedTime?.let { ms(it) } ?: e.sentAtMs ?: e.receivedAtMs,
        timeIsApproximate = e.printedTime == null,
        counterpartyName = e.counterpartyName,
        counterpartyNumber = e.counterpartyNumber,
        counterpartyInstitution = null,
        accountReference = e.accountReference,
        location = null,
        countryCode = null,
        balanceAfter = e.balanceAfter,
        energyWh = null,
        ids = setOfNotNull(e.primaryId, e.secondaryId),
        messageKeys = setOf(e.messageKey),
    )

    private fun expectedAbsa(e: ParsedEvent, treatment: Treatment, refundOf: TransactionKey? = null) = LedgerEntry(
        key = ofMsg(e),
        aliases = emptySet(),
        account = Provider.ABSA,
        kind = e.kind,
        status = e.status,
        treatment = treatment,
        amount = e.amount!!,
        fee = null,
        occurredAtMs = e.sentAtMs!!,
        timeIsApproximate = true,
        counterpartyName = e.counterpartyName,
        counterpartyNumber = null,
        counterpartyInstitution = null,
        accountReference = e.accountReference,
        location = e.location,
        countryCode = e.countryCode,
        balanceAfter = null,
        energyWh = null,
        ids = setOfNotNull(e.primaryId, e.secondaryId),
        messageKeys = setOf(e.messageKey),
        refundOf = refundOf,
    )

    // ---- Building and checking

    /**
     * Builds the ledger and checks the contract promises every ledger must keep:
     * each non-failed message key in exactly one entry or one orphan record, failed
     * messages nowhere, and an identical ledger from the reversed input.
     */
    private fun ledgerOf(vararg events: ParsedEvent, own: OwnIdentity = this.own, settings: EngineSettings = defaults): Ledger {
        val input = events.toList()
        val ledger = engine.build(input, own, settings)
        assertEachMessageOnce(input, ledger)
        assertReviewNamesWhatExists(ledger)
        assertEquals(ledger, engine.build(input.reversed(), own, settings), "The ledger must not depend on the order messages were read in.")
        return ledger
    }

    private fun assertEachMessageOnce(input: List<ParsedEvent>, ledger: Ledger) {
        val expected = input.filter { it.status != EventStatus.FAILED }.map { it.messageKey }.toSet()
        val seen = ledger.entries.flatMap { it.messageKeys } + ledger.orphanEvidence.map { it.message }
        val counts = seen.groupingBy { it }.eachCount()
        for (key in expected) {
            assertEquals(1, counts[key] ?: 0, "Message $key must be in exactly one entry or one orphan-evidence record.")
        }
        val extra = seen.toSet() - expected
        assertTrue(extra.isEmpty(), "The ledger holds messages that were not in the input, or failed ones: $extra")
    }

    private fun assertReviewNamesWhatExists(ledger: Ledger) {
        val keys = ledger.entries.map { it.key }.toSet()
        val uncounted = ledger.orphanEvidence.map { it.message }.toSet()
        for (item in ledger.review) {
            assertTrue(item.entries.all { it in keys }, "A ${item.reason} review item names a key that is not an entry.")
            assertTrue(item.messages.all { it in uncounted }, "A ${item.reason} review item names a message that is not uncounted.")
        }
    }

    /** The one entry built from this message. */
    private fun Ledger.of(e: ParsedEvent): LedgerEntry =
        entries.singleOrNull { e.messageKey in it.messageKeys } ?: fail("No single entry holds ${e.messageKey}.")

    private fun Ledger.reasons(): Set<ReviewReason> = review.map { it.reason }.toSet()

    private fun Ledger.reviewEntries(reason: ReviewReason): Set<TransactionKey> =
        review.filter { it.reason == reason }.flatMap { it.entries }.toSet()

    private fun Ledger.reviewMessages(reason: ReviewReason): Set<MessageKey> =
        review.filter { it.reason == reason }.flatMap { it.messages }.toSet()

    private fun assertQuiet(ledger: Ledger) {
        assertEquals(emptyList(), ledger.gaps, "gaps")
        assertEquals(emptyList(), ledger.orphanEvidence, "orphan evidence")
        assertEquals(emptyList(), ledger.review, "review")
    }

    // ============================================================ contract basics

    @Test
    fun `contract - no events give an empty ledger`() {
        assertEquals(Ledger(emptyList(), emptyList(), emptyList(), emptyList(), emptyList()), ledgerOf())
    }

    @Test
    fun `contract - the default settings are the ones the rules name`() {
        assertEquals(10 * 60 * 1000L, defaults.matchWindowMs)
        assertEquals(7L, defaults.pendingSettleDays)
        assertEquals(15, defaults.pendingTolerancePercent)
        assertEquals(30L, defaults.reversalLookbackDays)
    }

    @Test
    fun `contract - an Airtel entry is keyed by its transaction ID and timed by its printed Nairobi time`() {
        val e = receipt("am-r1", "TEST0000001", kes(1_000), kes(1_000), at(0, 0), name = "JOHN EXAMPLE")
        val ledger = ledgerOf(e)
        assertEquals(listOf(expectedAirtel(e, Treatment.INCOME)), ledger.entries)
        assertEquals(ms(at(0, 0)), ledger.entries.single().occurredAtMs)
        assertFalse(ledger.entries.single().timeIsApproximate)
        assertQuiet(ledger)
    }

    @Test
    fun `contract - a message with no printed time is timed by its sent time and marked approximate`() {
        val e = airtime("am-air1", "TEST0000002", kes(50), kes(950), sentAtMs = ms(at(0, 7)))
        val entry = ledgerOf(e).entries.single()
        assertEquals(ms(at(0, 7)), entry.occurredAtMs)
        assertTrue(entry.timeIsApproximate)
    }

    @Test
    fun `contract - a message with no printed or sent time is timed by its received time`() {
        val e = airtel("am-air2", AIRTIME_TOP_UP, "airtel.airtime", "TEST0000003", kes(50), kes(950), printed = null, sentAtMs = null, receivedAtMs = ms(at(0, 9)))
        val entry = ledgerOf(e).entries.single()
        assertEquals(ms(at(0, 9)), entry.occurredAtMs)
        assertTrue(entry.timeIsApproximate)
    }

    @Test
    fun `contract - a plain Absa debit is keyed by its own message and timed approximately from the phone`() {
        val d = absaDebit("ab-d1", kes(2_000), ms(at(0, 0)))
        val ledger = ledgerOf(d)
        assertEquals(listOf(expectedAbsa(d, Treatment.SPENDING)), ledger.entries)
        assertQuiet(ledger)
    }

    // ===================================================== rule 1: merge by Airtel ID

    @Test
    fun `rule 1 - a two-message Airtel till payment is one entry with the merchant name and both message keys`() {
        val generic = tillGeneric("am-till-generic", "TEST0000010", kes(450), kes(5), kes(545), at(0, 0))
        // The merchant-named message prints no time; the printed time must come from the generic one.
        val named = airtel(
            "am-till-named", PAYMENT, "airtel.pay_account", "TEST0000010", kes(450), kes(545), printed = null,
            fee = kes(5), name = "EXAMPLE SHOP", sentAtMs = ms(at(0, 0)) + 40_000L,
        )
        val ledger = ledgerOf(generic, named)
        val expected = LedgerEntry(
            key = ofAm("TEST0000010"),
            aliases = emptySet(),
            account = Provider.AIRTEL_MONEY,
            kind = PAYMENT,
            status = EventStatus.COMPLETED,
            treatment = Treatment.SPENDING,
            amount = kes(450),
            fee = kes(5),
            occurredAtMs = ms(at(0, 0)),
            timeIsApproximate = false,
            counterpartyName = "EXAMPLE SHOP",
            counterpartyNumber = null,
            counterpartyInstitution = null,
            accountReference = null,
            location = null,
            countryCode = null,
            balanceAfter = kes(545),
            energyWh = null,
            ids = setOf("TEST0000010"),
            messageKeys = setOf(MessageKey("am-till-generic"), MessageKey("am-till-named")),
        )
        assertEquals(listOf(expected), ledger.entries)
        assertEquals(emptyList(), ledger.transfers)
        assertQuiet(ledger)
    }

    @Test
    fun `rule 1 - a merged till payment is one step in the balance ledger, not two`() {
        val r = receipt("am-r", "TEST0000011", kes(1_000), kes(1_000), at(0, 0), name = "JOHN EXAMPLE")
        val generic = tillGeneric("am-tg", "TEST0000012", kes(450), kes(5), kes(545), at(0, 30))
        val named = airtel("am-tn", PAYMENT, "airtel.pay_account", "TEST0000012", kes(450), kes(545), printed = null, fee = kes(5), name = "EXAMPLE SHOP", sentAtMs = ms(at(0, 31)))
        val ledger = ledgerOf(r, generic, named)
        assertEquals(2, ledger.entries.size)
        assertEquals(emptyList(), ledger.gaps)
        assertFalse(ReviewReason.BALANCE_GAP in ledger.reasons())
    }

    @Test
    fun `rule 1 - never merge two Airtel payments with different IDs even with the same amount and minute`() {
        val a = tillGeneric("am-a", "TEST0000013", kes(300), kes(0), kes(700), at(0, 0))
        val b = tillGeneric("am-b", "TEST0000014", kes(300), kes(0), kes(400), at(0, 0))
        val ledger = ledgerOf(a, b)
        assertEquals(setOf(ofAm("TEST0000013"), ofAm("TEST0000014")), ledger.entries.map { it.key }.toSet())
        assertEquals(setOf(MessageKey("am-a")), ledger.of(a).messageKeys)
    }

    // ================================================= rule 3: evidence merging

    @Test
    fun `rule 3 - PesaLink evidence merges into the nearest same-amount Absa debit, which gains the recipient`() {
        val near = absaDebit("ab-near", kes(5_000), ms(at(0, -1)))
        val far = absaDebit("ab-far", kes(5_000), ms(at(0, 4)))
        val ev = pesaLink("pl-1", EVIDENCE_SENT, kes(5_000), ms(at(0, 0)))
        val ledger = ledgerOf(near, far, ev)

        val merged = ledger.entry(ofMsg(near))
        assertEquals(setOf(MessageKey("ab-near"), MessageKey("pl-1")), merged.messageKeys)
        assertEquals("JOHN EXAMPLE", merged.counterpartyName)
        assertEquals("EXAMPLE BANK", merged.counterpartyInstitution)
        assertEquals(Treatment.SPENDING, merged.treatment)
        assertEquals(kes(5_000), merged.amount)
        assertEquals(Provider.ABSA, merged.account)
        assertEquals(ACCOUNT_DEBIT, merged.kind)
        assertEquals(emptySet(), merged.aliases)

        assertEquals(expectedAbsa(far, Treatment.SPENDING), ledger.entry(ofMsg(far)))
        assertEquals(2, ledger.entries.size)
        assertQuiet(ledger)
    }

    @Test
    fun `rule 3 - M-PESA payment accepted evidence merges into the Absa debit and adds its IDs and recipient`() {
        val d = absaDebit("ab-d", kes(1_200), ms(at(0, 0)))
        val ev = absaMpesaPayment("ab-mp", kes(1_200), ms(at(0, 1)), transId = "TEST0000020", mpesaRef = "TESTREF020")
        val ledger = ledgerOf(d, ev)
        val entry = ledger.entries.single()
        assertEquals(ofMsg(d), entry.key)
        assertEquals(setOf(MessageKey("ab-d"), MessageKey("ab-mp")), entry.messageKeys)
        assertEquals("JOHN EXAMPLE", entry.counterpartyName)
        assertEquals(setOf("TEST0000020", "TESTREF020"), entry.ids)
        assertEquals(Treatment.SPENDING, entry.treatment)
        assertEquals(ACCOUNT_DEBIT, entry.kind)
        assertQuiet(ledger)
    }

    @Test
    fun `rule 3 - two equally near debits means nothing merges and the evidence goes to review as ambiguous`() {
        val before = absaDebit("ab-before", kes(5_000), ms(at(0, -2)))
        val after = absaDebit("ab-after", kes(5_000), ms(at(0, 2)))
        val ev = pesaLink("pl-amb", EVIDENCE_SENT, kes(5_000), ms(at(0, 0)))
        val ledger = ledgerOf(before, after, ev)

        assertEquals(expectedAbsa(before, Treatment.SPENDING), ledger.entry(ofMsg(before)))
        assertEquals(expectedAbsa(after, Treatment.SPENDING), ledger.entry(ofMsg(after)))
        // The evidence must still be accounted for once, and it is not in any entry: so it is an orphan record.
        assertEquals(listOf(OrphanEvidence(MessageKey("pl-amb"), EVIDENCE_SENT, UncountedReason.AMBIGUOUS_EVIDENCE)), ledger.orphanEvidence)
        assertTrue(ReviewReason.AMBIGUOUS_EVIDENCE in ledger.reasons())
        assertEquals(setOf(ofMsg(before), ofMsg(after)), ledger.reviewEntries(ReviewReason.AMBIGUOUS_EVIDENCE))
        assertEquals(setOf(MessageKey("pl-amb")), ledger.reviewMessages(ReviewReason.AMBIGUOUS_EVIDENCE))
    }

    @Test
    fun `rule 3 - evidence with no debit is kept as an orphan and creates no entry`() {
        val ev = pesaLink("pl-alone", EVIDENCE_SENT, kes(5_000), ms(at(0, 0)))
        val ledger = ledgerOf(ev)
        assertEquals(emptyList(), ledger.entries)
        assertEquals(listOf(OrphanEvidence(MessageKey("pl-alone"), EVIDENCE_SENT, UncountedReason.EVIDENCE_WITHOUT_ALERT)), ledger.orphanEvidence)
        // Reading: "evidence without an account alert" is a review line, so the owner can see it.
        assertTrue(MessageKey("pl-alone") in ledger.reviewMessages(ReviewReason.EVIDENCE_WITHOUT_ALERT))
    }

    @Test
    fun `rule 3 - M-PESA payment evidence alone is an orphan too, never an entry`() {
        val ev = absaMpesaPayment("ab-mp-alone", kes(900), ms(at(0, 0)), transId = "TEST0000021", mpesaRef = "TESTREF021")
        val ledger = ledgerOf(ev)
        assertEquals(emptyList(), ledger.entries)
        assertEquals(listOf(OrphanEvidence(MessageKey("ab-mp-alone"), EVIDENCE_SENT, UncountedReason.EVIDENCE_WITHOUT_ALERT)), ledger.orphanEvidence)
    }

    @Test
    fun `rule 3 - evidence never merges into a debit of a different amount`() {
        val d = absaDebit("ab-d", kes(5_000), ms(at(0, 0)))
        val ev = pesaLink("pl-diff", EVIDENCE_SENT, kes(5_001), ms(at(0, 1)))
        val ledger = ledgerOf(d, ev)
        assertEquals(listOf(expectedAbsa(d, Treatment.SPENDING)), ledger.entries)
        assertEquals(listOf(OrphanEvidence(MessageKey("pl-diff"), EVIDENCE_SENT, UncountedReason.EVIDENCE_WITHOUT_ALERT)), ledger.orphanEvidence)
    }

    @Test
    fun `rule 3 - evidence never merges outside the matching window`() {
        val d = absaDebit("ab-d", kes(5_000), ms(at(0, 0)))
        val ev = pesaLink("pl-late", EVIDENCE_SENT, kes(5_000), ms(at(0, 11)))
        val ledger = ledgerOf(d, ev)
        assertEquals(listOf(expectedAbsa(d, Treatment.SPENDING)), ledger.entries)
        assertEquals(listOf(OrphanEvidence(MessageKey("pl-late"), EVIDENCE_SENT, UncountedReason.EVIDENCE_WITHOUT_ALERT)), ledger.orphanEvidence)
    }

    @Test
    fun `rule 3 - the matching window is the named setting`() {
        val d = absaDebit("ab-d", kes(5_000), ms(at(0, 0)))
        val ev = pesaLink("pl-3min", EVIDENCE_SENT, kes(5_000), ms(at(0, 3)))
        val narrow = ledgerOf(d, ev, settings = EngineSettings(matchWindowMs = 2 * 60_000L))
        assertEquals(listOf(OrphanEvidence(MessageKey("pl-3min"), EVIDENCE_SENT, UncountedReason.EVIDENCE_WITHOUT_ALERT)), narrow.orphanEvidence)
        val wide = ledgerOf(d, ev, settings = EngineSettings(matchWindowMs = 5 * 60_000L))
        assertEquals(emptyList(), wide.orphanEvidence)
    }

    @Test
    fun `rule 3 - sent evidence never merges into an Airtel movement or an Absa credit`() {
        val airtelSend = send("am-s", "TEST0000022", kes(5_000), kes(0), kes(1_000), at(0, 0))
        val credit = absaCredit("ab-c", kes(5_000), ms(at(0, 1)))
        val ev = pesaLink("pl-x", EVIDENCE_SENT, kes(5_000), ms(at(0, 0)))
        val ledger = ledgerOf(airtelSend, credit, ev)
        assertEquals(setOf(MessageKey("am-s")), ledger.of(airtelSend).messageKeys)
        assertEquals(setOf(MessageKey("ab-c")), ledger.of(credit).messageKeys)
        assertEquals(listOf(OrphanEvidence(MessageKey("pl-x"), EVIDENCE_SENT, UncountedReason.EVIDENCE_WITHOUT_ALERT)), ledger.orphanEvidence)
    }

    @Test
    fun `rule 3 - a PesaLink message arriving after its Absa alert with an earlier time does not change the key`() {
        val d = absaDebit("ab-d", kes(7_000), ms(at(0, 0)))
        // Sent two minutes before the alert, but read three minutes after it.
        val ev = pesaLink("pl-early", EVIDENCE_SENT, kes(7_000), sentAtMs = ms(at(0, -2)), receivedAtMs = ms(at(0, 3)))
        val ledger = ledgerOf(d, ev)
        val entry = ledger.entries.single()
        assertEquals(ofMsg(d), entry.key)
        assertEquals(emptySet(), entry.aliases)
        assertEquals(setOf(MessageKey("ab-d"), MessageKey("pl-early")), entry.messageKeys)
    }

    @Test
    fun `rule 3 - PesaLink received evidence merges into the matching Absa credit`() {
        // Ambiguity: rule 3 speaks only of "the one Absa debit", but a PesaLink "received" notice
        // describes an Absa credit. Reading taken: it merges into the same-amount credit (the mirror),
        // gaining the sender; it never becomes money by itself either way.
        val c = absaCredit("ab-c", kes(8_000), ms(at(0, 0)))
        val ev = pesaLink("pl-in", EVIDENCE_RECEIVED, kes(8_000), ms(at(0, 1)), name = "JOHN EXAMPLE")
        val ledger = ledgerOf(c, ev)
        val entry = ledger.entries.single()
        assertEquals(ofMsg(c), entry.key)
        assertEquals(setOf(MessageKey("ab-c"), MessageKey("pl-in")), entry.messageKeys)
        assertEquals("JOHN EXAMPLE", entry.counterpartyName)
        assertEquals(Treatment.INCOME, entry.treatment)
    }

    // ================================================= rule 3: Kenya Power tokens

    @Test
    fun `rule 3 - a Kenya Power token merges into the Airtel electricity payment and adds the energy`() {
        val p = electricity("am-kp", "TEST0000030", kes(1_000), kes(0), kes(4_000), at(0, 0))
        val t = token("kp-t", kes(1_000), energyWh = 12_300, printed = at(0, 1))
        val ledger = ledgerOf(p, t)
        val expected = expectedAirtel(p, Treatment.SPENDING).copy(
            energyWh = 12_300,
            messageKeys = setOf(MessageKey("am-kp"), MessageKey("kp-t")),
        )
        assertEquals(listOf(expected), ledger.entries)
        assertQuiet(ledger)
    }

    @Test
    fun `rule 3 - a Kenya Power token with no payment is an orphan`() {
        val t = token("kp-alone", kes(1_000), energyWh = 12_300, printed = at(0, 0))
        val ledger = ledgerOf(t)
        assertEquals(emptyList(), ledger.entries)
        assertEquals(listOf(OrphanEvidence(MessageKey("kp-alone"), ELECTRICITY_TOKEN, UncountedReason.EVIDENCE_WITHOUT_ALERT)), ledger.orphanEvidence)
        assertTrue(MessageKey("kp-alone") in ledger.reviewMessages(ReviewReason.EVIDENCE_WITHOUT_ALERT))
    }

    @Test
    fun `rule 3 - a Kenya Power token never merges into a payment of a different amount`() {
        val p = electricity("am-kp", "TEST0000031", kes(1_000), kes(0), kes(4_000), at(0, 0))
        val t = token("kp-t", kes(500), energyWh = 6_100, printed = at(0, 1))
        val ledger = ledgerOf(p, t)
        assertEquals(listOf(expectedAirtel(p, Treatment.SPENDING)), ledger.entries)
        assertEquals(listOf(OrphanEvidence(MessageKey("kp-t"), ELECTRICITY_TOKEN, UncountedReason.EVIDENCE_WITHOUT_ALERT)), ledger.orphanEvidence)
    }

    @Test
    fun `rule 3 - a Kenya Power token never merges outside the window`() {
        val p = electricity("am-kp", "TEST0000032", kes(1_000), kes(0), kes(4_000), at(0, 0))
        val t = token("kp-t", kes(1_000), energyWh = 12_300, printed = at(0, 15))
        val ledger = ledgerOf(p, t)
        assertNull(ledger.of(p).energyWh)
        assertEquals(listOf(OrphanEvidence(MessageKey("kp-t"), ELECTRICITY_TOKEN, UncountedReason.EVIDENCE_WITHOUT_ALERT)), ledger.orphanEvidence)
    }

    @Test
    fun `rule 3 - a Kenya Power token never merges into a payment that is not an electricity payment`() {
        val till = tillGeneric("am-till", "TEST0000033", kes(1_000), kes(0), kes(4_000), at(0, 0))
        val t = token("kp-t", kes(1_000), energyWh = 12_300, printed = at(0, 1))
        val ledger = ledgerOf(till, t)
        assertNull(ledger.of(till).energyWh)
        assertEquals(setOf(MessageKey("am-till")), ledger.of(till).messageKeys)
        assertEquals(listOf(OrphanEvidence(MessageKey("kp-t"), ELECTRICITY_TOKEN, UncountedReason.EVIDENCE_WITHOUT_ALERT)), ledger.orphanEvidence)
    }

    @Test
    fun `rule 3 - a Kenya Power token between two equal electricity payments merges into neither`() {
        // Ambiguity: the token sentence of rule 3 does not repeat "if two fit equally, nothing merges".
        // Reading taken (protective): the same rule applies, so a token never picks one at random.
        val p1 = electricity("am-kp1", "TEST0000034", kes(1_000), kes(0), kes(5_000), at(0, -3))
        val p2 = electricity("am-kp2", "TEST0000035", kes(1_000), kes(0), kes(4_000), at(0, 3))
        val t = token("kp-t", kes(1_000), energyWh = 12_300, printed = at(0, 0))
        val ledger = ledgerOf(p1, p2, t)
        assertNull(ledger.of(p1).energyWh)
        assertNull(ledger.of(p2).energyWh)
        assertEquals(listOf(OrphanEvidence(MessageKey("kp-t"), ELECTRICITY_TOKEN, UncountedReason.AMBIGUOUS_EVIDENCE)), ledger.orphanEvidence)
        assertTrue(ReviewReason.AMBIGUOUS_EVIDENCE in ledger.reasons())
    }

    // ================================ rule 4: transfers, Absa debit to Airtel receipt

    @Test
    fun `rule 4 - an Absa debit and an Airtel receipt from the owner's name are one transfer link and two entries`() {
        val d = absaDebit("ab-d", kes(3_000), ms(at(0, 0)))
        val r = receipt("am-r", "TEST0000040", kes(3_000), kes(3_000), at(0, 3), name = "JANE EXAMPLE")
        val ledger = ledgerOf(d, r)
        assertEquals(listOf(expectedAbsa(d, Treatment.TRANSFER)), ledger.entries.filter { it.account == Provider.ABSA })
        assertEquals(listOf(expectedAirtel(r, Treatment.TRANSFER)), ledger.entries.filter { it.account == Provider.AIRTEL_MONEY })
        assertEquals(listOf(Transfer(out = ofMsg(d), into = ofAm("TEST0000040"), matchedBy = MatchBasis.OWN_IDENTITY)), ledger.transfers)
        assertQuiet(ledger)
    }

    @Test
    fun `rule 4 - own names are compared without regard to case`() {
        val d = absaDebit("ab-d", kes(3_000), ms(at(0, 0)))
        val r = receipt("am-r", "TEST0000041", kes(3_000), kes(3_000), at(0, 3), name = "Jane Example")
        val ledger = ledgerOf(d, r)
        assertEquals(listOf(Transfer(ofMsg(d), ofAm("TEST0000041"), MatchBasis.OWN_IDENTITY)), ledger.transfers)
    }

    @Test
    fun `rule 4 - a bank name listed among own identities counts as the owner`() {
        val d = absaDebit("ab-d", kes(3_000), ms(at(0, 0)))
        val r = receipt("am-r", "TEST0000042", kes(3_000), kes(3_000), at(0, 3), name = "ABSA BANK")
        val ledger = ledgerOf(d, r)
        assertEquals(listOf(Transfer(ofMsg(d), ofAm("TEST0000042"), MatchBasis.OWN_IDENTITY)), ledger.transfers)
        assertEquals(Treatment.TRANSFER, ledger.of(r).treatment)
    }

    @Test
    fun `rule 4 - own names are compared on whole words, so a longer name is not the owner`() {
        val ann = OwnIdentity(names = listOf("ANN EXAMPLE"))
        val d = absaDebit("ab-d", kes(3_000), ms(at(0, 0)))
        val r = receipt("am-r", "TEST0000043", kes(3_000), kes(3_000), at(0, 3), name = "ANNE EXAMPLE")
        val ledger = ledgerOf(d, r, own = ann)
        assertEquals(emptyList(), ledger.transfers)
        assertEquals(Treatment.PROBABLE_TRANSFER, ledger.of(d).treatment)
        assertEquals(Treatment.PROBABLE_TRANSFER, ledger.of(r).treatment)
    }

    @Test
    fun `rule 4 - the owner's Airtel number as the printed sender counts in any layout`() {
        // Reading: the printed sender includes the number, and OwnIdentity.airtelNumber is "compared on its
        // last nine digits", so a receipt printed from +254 700 000 001 is from the owner.
        val d = absaDebit("ab-d", kes(3_000), ms(at(0, 0)))
        val r = receipt("am-r", "TEST0000044", kes(3_000), kes(3_000), at(0, 3), name = "MOBILE WALLET", number = "+254700000001")
        val ledger = ledgerOf(d, r)
        assertEquals(listOf(Transfer(ofMsg(d), ofAm("TEST0000044"), MatchBasis.OWN_IDENTITY)), ledger.transfers)
    }

    @Test
    fun `probable transfers - same amount and window but a stranger as sender is probable, never paired`() {
        // Rule followed: "Probable transfers. Same amount and window but no identity or reference match ...
        // the candidates are marked probable transfer, left out of spending and income". So the debit is
        // not SPENDING and the receipt is not INCOME: both are PROBABLE_TRANSFER until confirmed.
        val d = absaDebit("ab-d", kes(3_000), ms(at(0, 0)))
        val r = receipt("am-r", "TEST0000045", kes(3_000), kes(3_000), at(0, 3), name = "JOHN EXAMPLE")
        val ledger = ledgerOf(d, r)
        assertEquals(emptyList(), ledger.transfers)
        assertEquals(listOf(expectedAbsa(d, Treatment.PROBABLE_TRANSFER)), ledger.entries.filter { it.account == Provider.ABSA })
        assertEquals(listOf(expectedAirtel(r, Treatment.PROBABLE_TRANSFER)), ledger.entries.filter { it.account == Provider.AIRTEL_MONEY })
        assertEquals(setOf(ReviewReason.UNCONFIRMED_TRANSFER), ledger.reasons())
        assertEquals(setOf(ofMsg(d), ofAm("TEST0000045")), ledger.reviewEntries(ReviewReason.UNCONFIRMED_TRANSFER))
    }

    @Test
    fun `probable transfers - two candidate receipts means no pairing and all three are probable`() {
        val d = absaDebit("ab-d", kes(3_000), ms(at(0, 0)))
        val r1 = receipt("am-r1", "TEST0000046", kes(3_000), kes(3_000), at(0, 2), name = "JANE EXAMPLE")
        val r2 = receipt("am-r2", "TEST0000047", kes(3_000), kes(6_000), at(0, 4), name = "JANE EXAMPLE")
        val ledger = ledgerOf(d, r1, r2)
        assertEquals(emptyList(), ledger.transfers)
        for (e in listOf(d, r1, r2)) assertEquals(Treatment.PROBABLE_TRANSFER, ledger.of(e).treatment, "${e.messageKey}")
        assertTrue(ReviewReason.AMBIGUOUS_TRANSFER in ledger.reasons())
        assertEquals(setOf(ofMsg(d), ofAm("TEST0000046"), ofAm("TEST0000047")), ledger.reviewEntries(ReviewReason.AMBIGUOUS_TRANSFER))
    }

    @Test
    fun `probable transfers - two candidate debits for one receipt means no pairing`() {
        val d1 = absaDebit("ab-d1", kes(3_000), ms(at(0, -2)))
        val d2 = absaDebit("ab-d2", kes(3_000), ms(at(0, 1)))
        val r = receipt("am-r", "TEST0000048", kes(3_000), kes(3_000), at(0, 0), name = "JANE EXAMPLE")
        val ledger = ledgerOf(d1, d2, r)
        assertEquals(emptyList(), ledger.transfers)
        for (e in listOf(d1, d2, r)) assertEquals(Treatment.PROBABLE_TRANSFER, ledger.of(e).treatment, "${e.messageKey}")
        assertEquals(setOf(ofMsg(d1), ofMsg(d2), ofAm("TEST0000048")), ledger.reviewEntries(ReviewReason.AMBIGUOUS_TRANSFER))
    }

    @Test
    fun `rule 4 - pairing is strictly one to one`() {
        val d1 = absaDebit("ab-d1", kes(3_000), ms(at(0, 0)))
        val r1 = receipt("am-r1", "TEST0000049", kes(3_000), kes(3_000), at(0, 1), name = "JANE EXAMPLE")
        val d2 = absaDebit("ab-d2", kes(3_000), ms(at(0, 40)))
        val r2 = receipt("am-r2", "TEST0000050", kes(3_000), kes(6_000), at(0, 41), name = "JANE EXAMPLE")
        val ledger = ledgerOf(d1, r1, d2, r2)
        assertEquals(
            setOf(
                Transfer(ofMsg(d1), ofAm("TEST0000049"), MatchBasis.OWN_IDENTITY),
                Transfer(ofMsg(d2), ofAm("TEST0000050"), MatchBasis.OWN_IDENTITY),
            ),
            ledger.transfers.toSet(),
        )
        val sides = ledger.transfers.flatMap { listOf(it.out, it.into) }
        assertEquals(sides.size, sides.toSet().size, "An entry is on at most one transfer.")
        assertQuiet(ledger)
    }

    @Test
    fun `rule 4 - the receipt may be printed a little before the Absa alert`() {
        // Reading: "inside the window" is symmetric; Absa times are approximate and often late.
        val d = absaDebit("ab-d", kes(3_000), ms(at(0, 3)))
        val r = receipt("am-r", "TEST0000051", kes(3_000), kes(3_000), at(0, 0), name = "JANE EXAMPLE")
        assertEquals(listOf(Transfer(ofMsg(d), ofAm("TEST0000051"), MatchBasis.OWN_IDENTITY)), ledgerOf(d, r).transfers)
    }

    @Test
    fun `rule 4 - a pair just inside the window pairs and one just outside does not`() {
        val d = absaDebit("ab-d", kes(3_000), ms(at(0, 0)))
        val inside = receipt("am-in", "TEST0000052", kes(3_000), kes(3_000), at(0, 9), name = "JANE EXAMPLE")
        assertEquals(1, ledgerOf(d, inside).transfers.size)

        val outside = receipt("am-out", "TEST0000053", kes(3_000), kes(3_000), at(0, 11), name = "JANE EXAMPLE")
        // Changed in wave 2 (balances): a confirmed pair may pair late, up to the late window. This
        // scenario is about the near window alone, so the late window is switched off.
        val ledger = ledgerOf(d, outside, settings = EngineSettings(lateMatchWindowMs = 0))
        // Decision D1: money from the owner's own identity that pairs with nothing is a one-sided
        // transfer, never income. So the receipt outside the window is a TRANSFER with no out side,
        // raised for review; the debit is still spending and no two-sided transfer is formed.
        assertEquals(listOf(Transfer(out = null, into = ofAm("TEST0000053"), matchedBy = MatchBasis.OWN_IDENTITY)), ledger.transfers)
        assertTrue(ledger.transfers.none { it.out == ofMsg(d) || it.into == ofMsg(d) })
        assertEquals(Treatment.SPENDING, ledger.of(d).treatment)
        assertEquals(Treatment.TRANSFER, ledger.of(outside).treatment)
        assertEquals(setOf(ofAm("TEST0000053")), ledger.reviewEntries(ReviewReason.ONE_SIDED_TRANSFER))
    }

    @Test
    fun `rule 4 - the transfer window is the named setting`() {
        val d = absaDebit("ab-d", kes(3_000), ms(at(0, 0)))
        val r = receipt("am-r", "TEST0000054", kes(3_000), kes(3_000), at(0, 5), name = "JANE EXAMPLE")
        // Decision D1: with the narrow window nothing pairs, and the owner's receipt is recorded as a
        // one-sided transfer (out = null) rather than none at all. The rule under test is unchanged.
        assertEquals(
            listOf(Transfer(out = null, into = ofAm("TEST0000054"), matchedBy = MatchBasis.OWN_IDENTITY)),
            // Changed in wave 2 (balances): the late window is off, so only the near window is under test.
            ledgerOf(d, r, settings = EngineSettings(matchWindowMs = 2 * 60_000L, lateMatchWindowMs = 0)).transfers,
        )
        assertEquals(1, ledgerOf(d, r, settings = EngineSettings(matchWindowMs = 6 * 60_000L)).transfers.size)
    }

    @Test
    fun `window - a pair that straddles midnight at month end is still one movement`() {
        val d = absaDebit("ab-d", kes(3_000), ms(LocalDateTime.of(2026, 1, 31, 23, 58)))
        val r = receipt("am-r", "TEST0000055", kes(3_000), kes(3_000), LocalDateTime.of(2026, 2, 1, 0, 3), name = "JANE EXAMPLE")
        val ledger = ledgerOf(d, r)
        assertEquals(listOf(Transfer(ofMsg(d), ofAm("TEST0000055"), MatchBasis.OWN_IDENTITY)), ledger.transfers)
    }

    @Test
    fun `rule 4 - a debit that gained a recipient from evidence is no longer a transfer candidate`() {
        val d = absaDebit("ab-d", kes(3_000), ms(at(0, 0)))
        val ev = pesaLink("pl-1", EVIDENCE_SENT, kes(3_000), ms(at(0, 1)), name = "JOHN EXAMPLE")
        val r = receipt("am-r", "TEST0000056", kes(3_000), kes(3_000), at(0, 2), name = "JANE EXAMPLE")
        val ledger = ledgerOf(d, ev, r)
        // Decision D1: the owner's receipt pairs with nothing, so it is a one-sided transfer (no out
        // side) with a review item, never income. The debit stays spending; no two-sided transfer.
        assertEquals(listOf(Transfer(out = null, into = ofAm("TEST0000056"), matchedBy = MatchBasis.OWN_IDENTITY)), ledger.transfers)
        val debit = ledger.entry(ofMsg(d))
        assertEquals(Treatment.SPENDING, debit.treatment)
        assertEquals("JOHN EXAMPLE", debit.counterpartyName)
        assertEquals(setOf(MessageKey("ab-d"), MessageKey("pl-1")), debit.messageKeys)
        assertEquals(Treatment.TRANSFER, ledger.of(r).treatment)
        assertEquals(setOf(ofAm("TEST0000056")), ledger.reviewEntries(ReviewReason.ONE_SIDED_TRANSFER))
        assertFalse(ofMsg(d) in ledger.reviewEntries(ReviewReason.AMBIGUOUS_TRANSFER))
        assertFalse(ofMsg(d) in ledger.reviewEntries(ReviewReason.UNCONFIRMED_TRANSFER))
    }

    @Test
    fun `rule 4 - an Absa debit never pairs with an Airtel outflow of the same amount`() {
        val d = absaDebit("ab-d", kes(3_000), ms(at(0, 0)))
        val s = send("am-s", "TEST0000057", kes(3_000), kes(0), kes(1_000), at(0, 2), name = "JANE EXAMPLE")
        val ledger = ledgerOf(d, s)
        // Review finding 2: a send to the owner's own name goes to an account of theirs the app does
        // not read, so it is a one-sided transfer (into = null) with a review item, never spending.
        // What this scenario is about is unchanged: the two outflows never pair with each other.
        assertEquals(listOf(Transfer(out = ofAm("TEST0000057"), into = null, matchedBy = MatchBasis.OWN_IDENTITY)), ledger.transfers)
        assertTrue(ledger.transfers.none { it.out == ofMsg(d) || it.into == ofMsg(d) })
        assertEquals(listOf(expectedAbsa(d, Treatment.SPENDING)), ledger.entries.filter { it.account == Provider.ABSA })
        assertEquals(listOf(expectedAirtel(s, Treatment.TRANSFER)), ledger.entries.filter { it.account == Provider.AIRTEL_MONEY })
        assertEquals(listOf(ReviewItem(ReviewReason.ONE_SIDED_TRANSFER, listOf(ofAm("TEST0000057")))), ledger.review)
        assertEquals(emptyList(), ledger.gaps)
        assertEquals(emptyList(), ledger.orphanEvidence)
    }

    @Test
    fun `rule 4 - a PesaLink transfer to the owner's name with no Airtel side is a one-sided transfer with a review item`() {
        val d = absaDebit("ab-d", kes(5_000), ms(at(0, 0)))
        val ev = pesaLink("pl-own", EVIDENCE_SENT, kes(5_000), ms(at(0, 1)), name = "JANE EXAMPLE")
        val ledger = ledgerOf(d, ev)
        assertEquals(listOf(Transfer(out = ofMsg(d), into = null, matchedBy = MatchBasis.OWN_IDENTITY)), ledger.transfers)
        val entry = ledger.of(d)
        assertEquals(Treatment.TRANSFER, entry.treatment)
        assertEquals(setOf(MessageKey("ab-d"), MessageKey("pl-own")), entry.messageKeys)
        assertEquals(listOf(ReviewItem(ReviewReason.ONE_SIDED_TRANSFER, listOf(ofMsg(d)))), ledger.review)
    }

    @Test
    fun `rule 4 - EXAMPLE JANE is not JANE EXAMPLE`() {
        // Reading: the configured words must appear in the printed name in order and next to each other.
        val d = absaDebit("ab-d", kes(3_000), ms(at(0, 0)))
        val r = receipt("am-r", "TEST0000059", kes(3_000), kes(3_000), at(0, 3), name = "EXAMPLE JANE")
        val ledger = ledgerOf(d, r)
        assertEquals(emptyList(), ledger.transfers)
        assertEquals(Treatment.PROBABLE_TRANSFER, ledger.of(r).treatment)
    }

    @Test
    fun `rule 4 - JANE MARY EXAMPLE is not JANE EXAMPLE`() {
        // Decision: the words are contiguous, so another word between them makes a different person.
        val d = absaDebit("ab-d", kes(3_000), ms(at(0, 0)))
        val r = receipt("am-r", "TEST0000066", kes(3_000), kes(3_000), at(0, 3), name = "JANE MARY EXAMPLE")
        val ledger = ledgerOf(d, r)
        assertEquals(emptyList(), ledger.transfers)
        assertEquals(Treatment.PROBABLE_TRANSFER, ledger.of(r).treatment)
    }

    @Test
    fun `rule 4 - a bank name inside a longer printed sender still counts as the owner`() {
        val d = absaDebit("ab-d", kes(3_000), ms(at(0, 0)))
        val r = receipt("am-r", "TEST0000067", kes(3_000), kes(3_000), at(0, 3), name = "Absa Bank Kenya")
        assertEquals(listOf(Transfer(ofMsg(d), ofAm("TEST0000067"), MatchBasis.OWN_IDENTITY)), ledgerOf(d, r).transfers)
    }

    @Test
    fun `rule 4 - a foreign-currency debit never pairs with a shilling receipt of the same digits`() {
        val d = absaForeignCard("ab-usd", Money(100_000, "USD"), ms(at(0, 0)))
        val r = receipt("am-r", "TEST0000058", kes(1_000), kes(1_000), at(0, 2), name = "JANE EXAMPLE")
        val ledger = ledgerOf(d, r)
        // Decision D1: the owner's unpaired receipt is a one-sided transfer (out = null); the foreign
        // debit is on no transfer at all, which is what this scenario is about.
        assertEquals(listOf(Transfer(out = null, into = ofAm("TEST0000058"), matchedBy = MatchBasis.OWN_IDENTITY)), ledger.transfers)
        assertEquals(Treatment.SPENDING, ledger.of(d).treatment)
        assertFalse(ReviewReason.AMBIGUOUS_TRANSFER in ledger.reasons())
        assertFalse(ReviewReason.UNCONFIRMED_TRANSFER in ledger.reasons())
    }

    // ============================ rule 4 reverse direction: Airtel paybill to Absa credit

    @Test
    fun `rule 4 reverse - an Airtel payment to the bank paybill with the owner's account number pairs with the Absa credit`() {
        val p = payAccount("am-p", "TEST0000060", kes(4_000), kes(30), kes(1_000), at(0, 0), name = "ABSA BANK", reference = "1000000000")
        val c = absaCredit("ab-c", kes(4_000), ms(at(0, 2)))
        val ledger = ledgerOf(p, c)
        assertEquals(listOf(Transfer(out = ofAm("TEST0000060"), into = ofMsg(c), matchedBy = MatchBasis.PAYBILL_ACCOUNT)), ledger.transfers)
        assertEquals(listOf(expectedAirtel(p, Treatment.TRANSFER)), ledger.entries.filter { it.account == Provider.AIRTEL_MONEY })
        assertEquals(listOf(expectedAbsa(c, Treatment.TRANSFER)), ledger.entries.filter { it.account == Provider.ABSA })
        assertQuiet(ledger)
    }

    @Test
    fun `rule 4 reverse - a paybill payment with someone else's account number is not a confirmed transfer`() {
        val p = payAccount("am-p", "TEST0000061", kes(4_000), kes(30), kes(1_000), at(0, 0), name = "ABSA BANK", reference = "1000009999")
        val c = absaCredit("ab-c", kes(4_000), ms(at(0, 2)))
        val ledger = ledgerOf(p, c)
        assertEquals(emptyList(), ledger.transfers)
        // Changed in wave 2 (balances): with the owner's Absa ending known, a printed account that does
        // not end in it is someone else's account at the bank, so the pair is not even probable: the
        // payment is spending and the credit is income. With no ending known it is still probable.
        assertEquals(Treatment.SPENDING, ledger.of(p).treatment)
        assertEquals(Treatment.INCOME, ledger.of(c).treatment)
        val unknownEnding = engine.build(listOf(p, c), own.copy(absaEnding = null), defaults)
        assertEquals(Treatment.PROBABLE_TRANSFER, unknownEnding.of(p).treatment)
        assertEquals(Treatment.PROBABLE_TRANSFER, unknownEnding.of(c).treatment)
    }

    @Test
    fun `rule 2 - the same M-PESA reference links two messages on that alone, even outside the window`() {
        // Reading: "linked on that alone" means the reference is enough without the time window.
        // Review finding 1: the reference arrives on the M-PESA evidence, which joins its credit alert.
        val p = payAccount("am-p", "TEST0000062", kes(2_000), kes(0), kes(1_000), at(0, 0), name = "EXAMPLE PAYBILL", reference = "ACC0001", secondaryId = "TESTREF062")
        val c = absaCredit("ab-c", kes(2_000), ms(at(0, 25)))
        val ev = absaMpesaReceived("ab-c-ev", kes(2_000), ms(at(0, 26)), mpesaRef = "TESTREF062")
        val ledger = ledgerOf(p, c, ev)
        assertEquals(listOf(Transfer(ofAm("TEST0000062"), ofMsg(c), MatchBasis.REFERENCE)), ledger.transfers)
        assertEquals(Treatment.TRANSFER, ledger.of(p).treatment)
        assertEquals(Treatment.TRANSFER, ledger.of(c).treatment)
        assertEquals(setOf(MessageKey("ab-c"), MessageKey("ab-c-ev")), ledger.of(c).messageKeys)
    }

    @Test
    fun `rule 2 - a reference match beats time order`() {
        // Review finding 1: each credit alert carries its own M-PESA evidence, which holds the reference.
        val p = payAccount("am-p", "TEST0000063", kes(2_000), kes(0), kes(1_000), at(0, 0), name = "EXAMPLE PAYBILL", reference = "ACC0001", secondaryId = "TESTREF063")
        val nearer = absaCredit("ab-near", kes(2_000), ms(at(0, 1)))
        val nearerEv = absaMpesaReceived("ab-near-ev", kes(2_000), ms(at(0, 1)), mpesaRef = "TESTREF999")
        val matching = absaCredit("ab-match", kes(2_000), ms(at(0, 6)))
        val matchingEv = absaMpesaReceived("ab-match-ev", kes(2_000), ms(at(0, 6)), mpesaRef = "TESTREF063")
        val ledger = ledgerOf(p, nearer, nearerEv, matching, matchingEv)
        assertEquals(listOf(Transfer(ofAm("TEST0000063"), ofMsg(matching), MatchBasis.REFERENCE)), ledger.transfers)
        // The nearer credit carries a different M-PESA reference, so it is a different movement, and the
        // only outflow it could pair with is already paired one to one: it stays income.
        assertEquals(
            expectedAbsa(nearer, Treatment.INCOME).copy(ids = setOf("TESTREF999"), messageKeys = setOf(MessageKey("ab-near"), MessageKey("ab-near-ev"))),
            ledger.entry(ofMsg(nearer)),
        )
    }

    @Test
    fun `fees - a fee on a transfer between own accounts stays on the fee field`() {
        val p = payAccount("am-p", "TEST0000064", kes(4_000), kes(30), kes(1_000), at(0, 0), name = "ABSA BANK", reference = "1000000000")
        val c = absaCredit("ab-c", kes(4_000), ms(at(0, 2)))
        val entry = ledgerOf(p, c).of(p)
        assertEquals(Treatment.TRANSFER, entry.treatment)
        assertEquals(kes(4_000), entry.amount)
        assertEquals(kes(30), entry.fee)
    }

    @Test
    fun `fees - a fee is never folded into the amount`() {
        val s = send("am-s", "TEST0000065", kes(1_000), kes(30), kes(3_970), at(0, 0))
        val ledger = ledgerOf(s)
        assertEquals(listOf(expectedAirtel(s, Treatment.SPENDING)), ledger.entries)
        assertEquals(kes(1_000), ledger.entries.single().amount)
        assertEquals(kes(30), ledger.entries.single().fee)
    }

    // ===================================================== ordering and determinism

    /** A ledger with something from every rule, with amounts chosen so the sub-scenarios do not interact. */
    private fun richScenario(): List<ParsedEvent> = listOf(
        // Airtel chain: receipt, merged till pair, send, bundle, airtime, electricity + token
        receipt("x-r1", "TEST0000100", kes(10_000), kes(10_000), at(0, 0), name = "JOHN EXAMPLE"),
        tillGeneric("x-tg", "TEST0000101", kes(450), kes(5), kes(9_545), at(0, 20)),
        airtel("x-tn", PAYMENT, "airtel.pay_account", "TEST0000101", kes(450), kes(9_545), printed = null, fee = kes(5), name = "EXAMPLE SHOP", sentAtMs = ms(at(0, 21))),
        send("x-s", "TEST0000102", kes(1_000), kes(30), kes(8_515), at(0, 40)),
        bundle("x-b", "TEST0000103", kes(99), kes(8_416), at(0, 60)),
        airtime("x-a", "TEST0000104", kes(16), kes(8_400), ms(at(0, 80))),
        electricity("x-e", "TEST0000105", kes(700), kes(0), kes(7_700), at(0, 100)),
        token("x-kp", kes(700), 8_200, at(0, 101)),
        // A failed Airtel message with a nonsense balance
        airtel("x-fail", SEND_TO_PERSON, "airtel.send_to_person", "TEST0000106", kes(5), kes(1), at(0, 110), fee = kes(0), name = "JOHN EXAMPLE", number = "0700000050", status = EventStatus.FAILED),
        // Transfer Absa to Airtel
        absaDebit("x-d-tr", kes(2_500), ms(at(1, 0))),
        receipt("x-r-tr", "TEST0000107", kes(2_500), kes(10_200), at(1, 2), name = "JANE EXAMPLE"),
        // Evidence merge, and orphan evidence
        absaDebit("x-d-pl", kes(6_100), ms(at(1, 30))),
        pesaLink("x-pl", EVIDENCE_SENT, kes(6_100), ms(at(1, 31))),
        pesaLink("x-pl-orphan", EVIDENCE_SENT, kes(6_200), ms(at(1, 50))),
        // Pending hold and its settlement
        absaCard("x-hold", kes(1_000), ms(at(2, 0)), status = EventStatus.PENDING),
        absaCard("x-settle", kes(1_050), ms(at(3, 0))),
        // Reversal of a card debit
        absaCard("x-card", kes(777), ms(at(4, 0)), merchant = "EXAMPLE CAFE"),
        absaReversal("x-rev", kes(777), ms(at(5, 0))),
        // Two Absa alerts with the same sent time
        absaDebit("x-same-b", kes(333), ms(at(6, 0))),
        absaDebit("x-same-a", kes(334), ms(at(6, 0))),
        // Foreign currency
        absaForeignCard("x-usd", Money(499, "USD"), ms(at(7, 0))),
        absaCredit("x-credit", kes(12_345), ms(at(8, 0))),
    )

    @Test
    fun `ordering - the same events in any order give an identical ledger`() {
        val events = richScenario()
        val reference = engine.build(events, own, defaults)
        assertEachMessageOnce(events, reference)
        for (seed in 1..25) {
            val shuffled = events.shuffled(Random(seed))
            assertEquals(reference, engine.build(shuffled, own, defaults), "Shuffle with seed $seed changed the ledger.")
        }
    }

    @Test
    fun `ordering - running the engine twice gives identical output`() {
        val events = richScenario()
        assertEquals(engine.build(events, own, defaults), engine.build(events, own, defaults))
        assertEquals(LedgerEngine().build(events, own, defaults), LedgerEngine().build(events, own, defaults))
    }

    @Test
    fun `ordering - duplicate events give the same ledger as one copy`() {
        val events = richScenario()
        val once = engine.build(events, own, defaults)
        val twice = engine.build(events + events, own, defaults)
        val interleaved = engine.build(events.flatMap { listOf(it, it) }.shuffled(Random(7)), own, defaults)
        assertEquals(once, twice)
        assertEquals(once, interleaved)
    }

    @Test
    fun `ordering - entries are in time order`() {
        val ledger = engine.build(richScenario(), own, defaults)
        val times = ledger.entries.map { it.occurredAtMs }
        assertEquals(times.sorted(), times)
    }

    @Test
    fun `ordering - Airtel is ordered by printed time, not by a late sent time`() {
        // A was printed first but its SMS was sent half an hour late.
        val first = airtel("am-a", RECEIPT, "airtel.received", "TEST0000110", kes(500), kes(1_500), at(0, 5), name = "JOHN EXAMPLE", sentAtMs = ms(at(0, 35)))
        val second = send("am-b", "TEST0000111", kes(200), kes(0), kes(1_300), at(0, 10))
        val ledger = ledgerOf(first, second)
        assertEquals(listOf(ofAm("TEST0000110"), ofAm("TEST0000111")), ledger.entries.map { it.key })
        assertEquals(emptyList(), ledger.gaps)
    }

    @Test
    fun `ordering - two Airtel entries in the same minute are ordered by balance continuity before ID`() {
        val opening = receipt("am-0", "TEST0000120", kes(10_000), kes(10_000), at(0, 0), name = "JOHN EXAMPLE")
        // By ID, TEST0000121 would come first and break the chain; by balance, TEST0000129 comes first.
        val laterId = send("am-9", "TEST0000129", kes(1_000), kes(0), kes(9_000), at(0, 5))
        val earlierId = send("am-1", "TEST0000121", kes(500), kes(0), kes(8_500), at(0, 5))
        val ledger = ledgerOf(opening, laterId, earlierId)
        assertEquals(listOf(ofAm("TEST0000120"), ofAm("TEST0000129"), ofAm("TEST0000121")), ledger.entries.map { it.key })
        assertEquals(emptyList(), ledger.gaps)
        assertQuiet(ledger)
    }

    @Test
    fun `ordering - Absa alerts with the same sent time are ordered by message key`() {
        val b = absaDebit("ab-key-b", kes(333), ms(at(0, 0)))
        val a = absaDebit("ab-key-a", kes(334), ms(at(0, 0)))
        val ledger = ledgerOf(b, a)
        assertEquals(listOf(ofMsg(a), ofMsg(b)), ledger.entries.map { it.key })
    }

    // ============================================================== balance ledger

    @Test
    fun `balance - receipts, sends and payments with fees, bundles and airtime all add up with no gap`() {
        val events = listOf(
            receipt("am-1", "TEST0000130", kes(5_000), kes(5_000), at(0, 0), name = "JOHN EXAMPLE"),
            receipt("am-2", "TEST0000131", kes(1_000), kes(6_000), at(0, 10), name = "JOHN EXAMPLE"),
            send("am-3", "TEST0000132", kes(1_000), kes(30), kes(4_970), at(0, 20)),
            payAccount("am-4", "TEST0000133", kes(970), kes(25, 50), kes(3_974, 50), at(0, 30), name = "EXAMPLE WATER", reference = "ACC0002"),
            bundle("am-5", "TEST0000134", kes(99), kes(3_875, 50), at(0, 40)),
            airtime("am-6", "TEST0000135", kes(75, 50), kes(3_800), ms(at(0, 50))),
            electricity("am-7", "TEST0000136", kes(800), kes(0), kes(3_000), at(0, 60)),
        )
        val ledger = ledgerOf(*events.toTypedArray())
        assertEquals(7, ledger.entries.size)
        assertEquals(emptyList(), ledger.gaps)
        assertFalse(ReviewReason.BALANCE_GAP in ledger.reasons())
    }

    @Test
    fun `balance - a missing outflow is a negative gap of its size and a review item, and no message is rejected`() {
        val r = receipt("am-1", "TEST0000140", kes(5_000), kes(5_000), at(0, 0), name = "JOHN EXAMPLE")
        // Expected 5000 - 1000 - 30 = 3970; printed 2970. KES 1000 left that no message explains.
        val s = send("am-2", "TEST0000141", kes(1_000), kes(30), kes(2_970), at(0, 20))
        val ledger = ledgerOf(r, s)
        assertEquals(listOf(Gap(after = ofAm("TEST0000140"), before = ofAm("TEST0000141"), difference = Money(-100_000))), ledger.gaps)
        assertEquals(setOf(ofAm("TEST0000140"), ofAm("TEST0000141")), ledger.reviewEntries(ReviewReason.BALANCE_GAP))
        assertEquals(listOf(expectedAirtel(r, Treatment.INCOME), expectedAirtel(s, Treatment.SPENDING)), ledger.entries)
    }

    @Test
    fun `balance - a missing inflow is a positive gap`() {
        val s1 = send("am-1", "TEST0000142", kes(100), kes(0), kes(900), at(0, 0))
        // Expected 900 - 200 = 700; printed 1700. KES 1000 arrived with no message.
        val s2 = send("am-2", "TEST0000143", kes(200), kes(0), kes(1_700), at(0, 30))
        val ledger = ledgerOf(s1, s2)
        assertEquals(listOf(Gap(ofAm("TEST0000142"), ofAm("TEST0000143"), Money(100_000))), ledger.gaps)
        assertTrue(ReviewReason.BALANCE_GAP in ledger.reasons())
        assertEquals(2, ledger.entries.size)
    }

    @Test
    fun `balance - failed messages never move balances and never appear in the ledger`() {
        val r = receipt("am-1", "TEST0000144", kes(5_000), kes(5_000), at(0, 0), name = "JOHN EXAMPLE")
        val failed = airtel(
            "am-failed", SEND_TO_PERSON, "airtel.send_to_person", "TEST0000145", kes(4_000), kes(1_000), at(0, 5),
            fee = kes(30), name = "JOHN EXAMPLE", number = "0700000050", status = EventStatus.FAILED,
        )
        val s = send("am-2", "TEST0000146", kes(1_000), kes(0), kes(4_000), at(0, 10))
        val ledger = ledgerOf(r, failed, s)
        assertEquals(listOf(ofAm("TEST0000144"), ofAm("TEST0000146")), ledger.entries.map { it.key })
        assertEquals(emptyList(), ledger.gaps)
        assertQuiet(ledger)
    }

    @Test
    fun `balance - a failed message that shares an ID with a completed one adds nothing to it`() {
        val r = receipt("am-1", "TEST0000147", kes(5_000), kes(5_000), at(0, 0), name = "JOHN EXAMPLE")
        val failedCopy = airtel("am-1-failed", RECEIPT, "airtel.received", "TEST0000147", kes(9_000), kes(9_000), at(0, 0), name = "JOHN EXAMPLE", status = EventStatus.FAILED)
        val ledger = ledgerOf(r, failedCopy)
        assertEquals(listOf(expectedAirtel(r, Treatment.INCOME)), ledger.entries)
    }

    // ====================================================================== money in

    @Test
    fun `money in - an Airtel receipt with an ID and the receipt template is income`() {
        val r = receipt("am-r", "TEST0000150", kes(800), kes(800), at(0, 0), name = "JOHN EXAMPLE", number = "0700000060")
        val ledger = ledgerOf(r)
        assertEquals(listOf(expectedAirtel(r, Treatment.INCOME)), ledger.entries)
    }

    @Test
    fun `money in - an Airtel receipt with no transaction ID is never income`() {
        // Ambiguity: the rules do not say where such a message goes, only that it is not money in.
        // So this checks only the "never": no income comes from it.
        val r = receipt("am-noid", null, kes(800), kes(800), at(0, 0), name = "JOHN EXAMPLE")
        val ledger = engine.build(listOf(r), own, defaults)
        assertTrue(ledger.entries.none { r.messageKey in it.messageKeys && it.treatment == Treatment.INCOME })
        assertTrue(ledger.entries.none { it.treatment == Treatment.INCOME })
    }

    @Test
    fun `money in - bonus-wallet wording never counts, even shaped as a receipt with an ID`() {
        val bonus = airtel("am-bonus", RECEIPT, "airtel.bonus_promo", "TEST0000151", kes(20), null, at(0, 0), name = "AIRTEL")
        val ledger = engine.build(listOf(bonus), own, defaults)
        assertTrue(ledger.entries.none { it.treatment == Treatment.INCOME })
    }

    @Test
    fun `money in - an Absa credit is income from its template alone`() {
        val c = absaCredit("ab-c", kes(12_345), ms(at(0, 0)))
        val ledger = ledgerOf(c)
        assertEquals(listOf(expectedAbsa(c, Treatment.INCOME)), ledger.entries)
        assertQuiet(ledger)
    }

    @Test
    fun `money in - money received from M-PESA into Absa is income`() {
        // Review finding 1: the credit alert is the movement; the M-PESA message is evidence that joins
        // it, adding its reference and nothing else (the owner's own account is not the payer's number).
        val c = absaCredit("ab-mr", kes(2_222), ms(at(0, 0)))
        val ev = absaMpesaReceived("ab-mr-ev", kes(2_222), ms(at(0, 1)), mpesaRef = "TESTREF152")
        val ledger = ledgerOf(c, ev)
        val expected = expectedAbsa(c, Treatment.INCOME).copy(
            ids = setOf("TESTREF152"),
            messageKeys = setOf(MessageKey("ab-mr"), MessageKey("ab-mr-ev")),
        )
        assertEquals(listOf(expected), ledger.entries)
        assertQuiet(ledger)
    }

    @Test
    fun `money in - M-PESA received evidence alone is uncounted, never income`() {
        val ev = absaMpesaReceived("ab-mr-alone", kes(2_222), ms(at(0, 0)), mpesaRef = "TESTREF153")
        val ledger = ledgerOf(ev)
        assertEquals(emptyList(), ledger.entries)
        assertEquals(listOf(OrphanEvidence(MessageKey("ab-mr-alone"), EVIDENCE_RECEIVED, UncountedReason.EVIDENCE_WITHOUT_ALERT)), ledger.orphanEvidence)
    }

    // ======================================================================= pending

    @Test
    fun `pending - a hold and its settlement are one entry with the settled amount, the hold's key and the other as alias`() {
        val hold = absaCard("ab-hold", kes(1_000), ms(at(0, 0)), status = EventStatus.PENDING)
        val settle = absaCard("ab-settle", kes(1_050), ms(at(2, 0)))
        val ledger = ledgerOf(hold, settle)
        val entry = ledger.entries.single()
        assertEquals(ofMsg(hold), entry.key)
        assertEquals(setOf(ofMsg(settle)), entry.aliases)
        assertEquals(setOf(MessageKey("ab-hold"), MessageKey("ab-settle")), entry.messageKeys)
        assertEquals(kes(1_050), entry.amount)
        assertEquals(EventStatus.COMPLETED, entry.status)
        assertEquals(Treatment.SPENDING, entry.treatment)
        assertEquals(CARD_DEBIT, entry.kind)
        assertEquals("EXAMPLE STORE", entry.counterpartyName)
        assertQuiet(ledger)
    }

    @Test
    fun `pending - a settlement lower than the hold within tolerance merges too`() {
        val hold = absaCard("ab-hold", kes(1_000), ms(at(0, 0)), status = EventStatus.PENDING)
        val settle = absaCard("ab-settle", kes(900), ms(at(1, 0)))
        val entry = ledgerOf(hold, settle).entries.single()
        assertEquals(kes(900), entry.amount)
        assertEquals(ofMsg(hold), entry.key)
    }

    @Test
    fun `pending - a settlement exactly at the tolerance merges`() {
        // "may differ ... by up to this many percent": 15 percent of 1000 is 150, so 1150 is inside.
        val hold = absaCard("ab-hold", kes(1_000), ms(at(0, 0)), status = EventStatus.PENDING)
        val settle = absaCard("ab-settle", kes(1_150), ms(at(1, 0)))
        assertEquals(kes(1_150), ledgerOf(hold, settle).entries.single().amount)
    }

    @Test
    fun `pending - a settlement one cent beyond the tolerance stays separate`() {
        val hold = absaCard("ab-hold", kes(1_000), ms(at(0, 0)), status = EventStatus.PENDING)
        val settle = absaCard("ab-settle", kes(1_150, 1), ms(at(1, 0)))
        val ledger = ledgerOf(hold, settle)
        assertEquals(2, ledger.entries.size)
        // The latest event is one day after the hold, inside the seven-day limit: still a pending hold.
        assertEquals(expectedAbsa(hold, Treatment.PENDING_HOLD), ledger.entry(ofMsg(hold)))
        assertEquals(expectedAbsa(settle, Treatment.SPENDING), ledger.entry(ofMsg(settle)))
        assertFalse(ReviewReason.UNSETTLED_HOLD in ledger.reasons())
    }

    @Test
    fun `pending - the tolerance is the named setting`() {
        val hold = absaCard("ab-hold", kes(1_000), ms(at(0, 0)), status = EventStatus.PENDING)
        val settle = absaCard("ab-settle", kes(1_080), ms(at(1, 0)))
        assertEquals(2, ledgerOf(hold, settle, settings = EngineSettings(pendingTolerancePercent = 5)).entries.size)
        assertEquals(1, ledgerOf(hold, settle, settings = EngineSettings(pendingTolerancePercent = 10)).entries.size)
    }

    @Test
    fun `pending - a settlement after the day limit stays separate and the hold becomes unsettled`() {
        val hold = absaCard("ab-hold", kes(1_000), ms(at(0, 0)), status = EventStatus.PENDING)
        val settle = absaCard("ab-settle", kes(1_000), ms(at(8, 0)))
        val ledger = ledgerOf(hold, settle)
        assertEquals(expectedAbsa(hold, Treatment.UNSETTLED_HOLD), ledger.entry(ofMsg(hold)))
        assertEquals(expectedAbsa(settle, Treatment.SPENDING), ledger.entry(ofMsg(settle)))
        assertEquals(setOf(ofMsg(hold)), ledger.reviewEntries(ReviewReason.UNSETTLED_HOLD))
    }

    @Test
    fun `pending - the day limit is the named setting`() {
        val hold = absaCard("ab-hold", kes(1_000), ms(at(0, 0)), status = EventStatus.PENDING)
        val settle = absaCard("ab-settle", kes(1_000), ms(at(3, 0)))
        val short = ledgerOf(hold, settle, settings = EngineSettings(pendingSettleDays = 2))
        assertEquals(2, short.entries.size)
        assertEquals(Treatment.UNSETTLED_HOLD, short.entry(ofMsg(hold)).treatment)
        assertEquals(1, ledgerOf(hold, settle, settings = EngineSettings(pendingSettleDays = 4)).entries.size)
    }

    @Test
    fun `pending - a hold never merges with an alert for a different merchant`() {
        val hold = absaCard("ab-hold", kes(1_000), ms(at(0, 0)), status = EventStatus.PENDING)
        val other = absaCard("ab-other", kes(1_000), ms(at(1, 0)), merchant = "EXAMPLE CAFE")
        val ledger = ledgerOf(hold, other)
        assertEquals(expectedAbsa(hold, Treatment.PENDING_HOLD), ledger.entry(ofMsg(hold)))
        assertEquals(expectedAbsa(other, Treatment.SPENDING), ledger.entry(ofMsg(other)))
    }

    @Test
    fun `pending - a hold never merges with an earlier alert`() {
        val before = absaCard("ab-before", kes(1_000), ms(at(0, 0)))
        val hold = absaCard("ab-hold", kes(1_000), ms(at(1, 0)), status = EventStatus.PENDING)
        val ledger = ledgerOf(before, hold)
        assertEquals(expectedAbsa(before, Treatment.SPENDING), ledger.entry(ofMsg(before)))
        assertEquals(expectedAbsa(hold, Treatment.PENDING_HOLD), ledger.entry(ofMsg(hold)))
    }

    @Test
    fun `pending - a hold merges with at most one later alert`() {
        val hold = absaCard("ab-hold", kes(1_000), ms(at(0, 0)), status = EventStatus.PENDING)
        val s1 = absaCard("ab-s1", kes(1_000), ms(at(1, 0)))
        val s2 = absaCard("ab-s2", kes(1_000), ms(at(2, 0)))
        val ledger = ledgerOf(hold, s1, s2)
        // Ambiguity: "merges only with one later alert" could mean "the first that fits" or "only when
        // exactly one fits". Either way, never with two, and an alert left out is ordinary spending.
        val holdEntry = ledger.of(hold)
        assertFalse(s1.messageKey in holdEntry.messageKeys && s2.messageKey in holdEntry.messageKeys, "A hold merges with one settlement at most.")
        for (s in listOf(s1, s2)) {
            if (s.messageKey !in holdEntry.messageKeys) assertEquals(Treatment.SPENDING, ledger.of(s).treatment, "${s.messageKey}")
        }
    }

    @Test
    fun `pending - a lone hold at the end of the input is still a pending hold`() {
        val hold = absaCard("ab-hold", kes(1_000), ms(at(0, 0)), status = EventStatus.PENDING)
        val ledger = ledgerOf(hold)
        assertEquals(listOf(expectedAbsa(hold, Treatment.PENDING_HOLD)), ledger.entries)
        assertFalse(ReviewReason.UNSETTLED_HOLD in ledger.reasons())
    }

    @Test
    fun `pending - a hold is judged against the latest event in the input, not a clock`() {
        val hold = absaCard("ab-hold", kes(1_000), ms(at(0, 0)), status = EventStatus.PENDING)
        val sixDaysLater = absaCredit("ab-c6", kes(55), ms(at(6, 0)))
        val stillPending = ledgerOf(hold, sixDaysLater)
        assertEquals(Treatment.PENDING_HOLD, stillPending.entry(ofMsg(hold)).treatment)
        assertFalse(ReviewReason.UNSETTLED_HOLD in stillPending.reasons())

        val eightDaysLater = absaCredit("ab-c8", kes(55), ms(at(8, 0)))
        val unsettled = ledgerOf(hold, eightDaysLater)
        assertEquals(Treatment.UNSETTLED_HOLD, unsettled.entry(ofMsg(hold)).treatment)
        assertEquals(setOf(ofMsg(hold)), unsettled.reviewEntries(ReviewReason.UNSETTLED_HOLD))
    }

    @Test
    fun `pending - an Airtel event also counts as the latest event for the day limit`() {
        val hold = absaCard("ab-hold", kes(1_000), ms(at(0, 0)), status = EventStatus.PENDING)
        val later = receipt("am-later", "TEST0000160", kes(55), kes(55), at(9, 0), name = "JOHN EXAMPLE")
        assertEquals(Treatment.UNSETTLED_HOLD, ledgerOf(hold, later).entry(ofMsg(hold)).treatment)
    }

    // ============================================================ reversals and refunds

    @Test
    fun `reversals - link to the most recent unreversed same-amount debit, unconfirmed`() {
        val older = absaDebit("ab-d1", kes(500), ms(at(1, 0)))
        val recent = absaCard("ab-d2", kes(500), ms(at(3, 0)))
        val rev = absaReversal("ab-rev", kes(500), ms(at(5, 0)))
        val ledger = ledgerOf(older, recent, rev)
        assertEquals(expectedAbsa(rev, Treatment.REFUND, refundOf = ofMsg(recent)), ledger.entry(ofMsg(rev)))
        assertEquals(expectedAbsa(older, Treatment.SPENDING), ledger.entry(ofMsg(older)))
        assertEquals(expectedAbsa(recent, Treatment.SPENDING), ledger.entry(ofMsg(recent)))
        assertTrue(ofMsg(rev) in ledger.reviewEntries(ReviewReason.UNCONFIRMED_REFUND_LINK))
    }

    @Test
    fun `reversals - a refund is booked at the reversal's own time, in the month it arrived`() {
        val d = absaCard("ab-d", kes(500), ms(LocalDateTime.of(2026, 1, 28, 12, 0)))
        val rev = absaReversal("ab-rev", kes(500), ms(LocalDateTime.of(2026, 2, 3, 9, 0)))
        val entry = ledgerOf(d, rev).entry(ofMsg(rev))
        assertEquals(Treatment.REFUND, entry.treatment)
        assertEquals(ms(LocalDateTime.of(2026, 2, 3, 9, 0)), entry.occurredAtMs)
    }

    @Test
    fun `reversals - two reversals and two debits link one to one, in arrival order`() {
        // Reversals are taken in the order they arrived; each takes the most recent debit still unreversed.
        val d1 = absaDebit("ab-d1", kes(500), ms(at(1, 0)))
        val d2 = absaDebit("ab-d2", kes(500), ms(at(2, 0)))
        val r1 = absaReversal("ab-r1", kes(500), ms(at(3, 0)))
        val r2 = absaReversal("ab-r2", kes(500), ms(at(4, 0)))
        val ledger = ledgerOf(d1, d2, r1, r2)
        assertEquals(ofMsg(d2), ledger.entry(ofMsg(r1)).refundOf)
        assertEquals(ofMsg(d1), ledger.entry(ofMsg(r2)).refundOf)
    }

    @Test
    fun `reversals - two identical reversals and one debit give one refund and one uncategorised refund`() {
        val d = absaDebit("ab-d", kes(500), ms(at(1, 0)))
        val r1 = absaReversal("ab-r1", kes(500), ms(at(2, 0)))
        val r2 = absaReversal("ab-r2", kes(500), ms(at(2, 5)))
        val ledger = ledgerOf(d, r1, r2)
        assertEquals(expectedAbsa(r1, Treatment.REFUND, refundOf = ofMsg(d)), ledger.entry(ofMsg(r1)))
        assertEquals(expectedAbsa(r2, Treatment.UNCATEGORISED_REFUND), ledger.entry(ofMsg(r2)))
        assertEquals(1, ledger.entries.count { it.refundOf == ofMsg(d) })
    }

    @Test
    fun `reversals - a debit outside the lookback is not a candidate`() {
        val d = absaDebit("ab-d", kes(500), ms(at(0, 0)))
        val rev = absaReversal("ab-rev", kes(500), ms(at(31, 0)))
        assertEquals(expectedAbsa(rev, Treatment.UNCATEGORISED_REFUND), ledgerOf(d, rev).entry(ofMsg(rev)))
    }

    @Test
    fun `reversals - a debit inside the lookback is a candidate`() {
        val d = absaDebit("ab-d", kes(500), ms(at(0, 0)))
        val rev = absaReversal("ab-rev", kes(500), ms(at(29, 0)))
        assertEquals(ofMsg(d), ledgerOf(d, rev).entry(ofMsg(rev)).refundOf)
    }

    @Test
    fun `reversals - the lookback is the named setting`() {
        val d = absaDebit("ab-d", kes(500), ms(at(0, 0)))
        val rev = absaReversal("ab-rev", kes(500), ms(at(6, 0)))
        assertEquals(Treatment.UNCATEGORISED_REFUND, ledgerOf(d, rev, settings = EngineSettings(reversalLookbackDays = 5)).entry(ofMsg(rev)).treatment)
        assertEquals(Treatment.REFUND, ledgerOf(d, rev, settings = EngineSettings(reversalLookbackDays = 7)).entry(ofMsg(rev)).treatment)
    }

    @Test
    fun `reversals - never link to a transfer, even when it is the most recent same-amount debit`() {
        val older = absaDebit("ab-old", kes(500), ms(at(1, 0)))
        val transferOut = absaDebit("ab-tr", kes(500), ms(at(3, 0)))
        val transferIn = receipt("am-tr", "TEST0000170", kes(500), kes(500), at(3, 2), name = "JANE EXAMPLE")
        val rev = absaReversal("ab-rev", kes(500), ms(at(4, 0)))
        val ledger = ledgerOf(older, transferOut, transferIn, rev)
        assertEquals(listOf(Transfer(ofMsg(transferOut), ofAm("TEST0000170"), MatchBasis.OWN_IDENTITY)), ledger.transfers)
        assertEquals(Treatment.TRANSFER, ledger.entry(ofMsg(transferOut)).treatment)
        assertEquals(ofMsg(older), ledger.entry(ofMsg(rev)).refundOf)
    }

    @Test
    fun `reversals - with only a transfer to link to, the reversal is uncategorised`() {
        val transferOut = absaDebit("ab-tr", kes(500), ms(at(3, 0)))
        val transferIn = receipt("am-tr", "TEST0000171", kes(500), kes(500), at(3, 2), name = "JANE EXAMPLE")
        val rev = absaReversal("ab-rev", kes(500), ms(at(4, 0)))
        val ledger = ledgerOf(transferOut, transferIn, rev)
        assertEquals(expectedAbsa(rev, Treatment.UNCATEGORISED_REFUND), ledger.entry(ofMsg(rev)))
        assertEquals(1, ledger.transfers.size)
    }

    @Test
    fun `reversals - never link to a debit of a different amount`() {
        val d = absaDebit("ab-d", kes(500), ms(at(1, 0)))
        val rev = absaReversal("ab-rev", kes(499, 99), ms(at(2, 0)))
        assertEquals(expectedAbsa(rev, Treatment.UNCATEGORISED_REFUND), ledgerOf(d, rev).entry(ofMsg(rev)))
    }

    @Test
    fun `reversals - never link to a debit that came after the reversal`() {
        val rev = absaReversal("ab-rev", kes(500), ms(at(1, 0)))
        val d = absaDebit("ab-d", kes(500), ms(at(2, 0)))
        val ledger = ledgerOf(rev, d)
        assertEquals(expectedAbsa(rev, Treatment.UNCATEGORISED_REFUND), ledger.entry(ofMsg(rev)))
        assertEquals(expectedAbsa(d, Treatment.SPENDING), ledger.entry(ofMsg(d)))
    }

    @Test
    fun `reversals - never link to a debit on another account`() {
        val airtelPayment = tillGeneric("am-p", "TEST0000172", kes(500), kes(0), kes(1_000), at(1, 0))
        val rev = absaReversal("ab-rev", kes(500), ms(at(2, 0)))
        val ledger = ledgerOf(airtelPayment, rev)
        assertEquals(expectedAbsa(rev, Treatment.UNCATEGORISED_REFUND), ledger.entry(ofMsg(rev)))
    }

    @Test
    fun `reversals - never link to a foreign-currency debit of the same digits`() {
        val usd = absaForeignCard("ab-usd", Money(499, "USD"), ms(at(1, 0)))
        val rev = absaReversal("ab-rev", Money(499, "KES"), ms(at(2, 0)))
        assertEquals(Treatment.UNCATEGORISED_REFUND, ledgerOf(usd, rev).entry(ofMsg(rev)).treatment)
    }

    @Test
    fun `reversals - a merchant refund links to the card debit it undoes`() {
        val d = absaCard("ab-d", kes(1_500), ms(at(1, 0)))
        val refund = absaRefund("ab-ref", kes(1_500), ms(at(4, 0)))
        val ledger = ledgerOf(d, refund)
        assertEquals(expectedAbsa(refund, Treatment.REFUND, refundOf = ofMsg(d)), ledger.entry(ofMsg(refund)))
        assertTrue(ofMsg(refund) in ledger.reviewEntries(ReviewReason.UNCONFIRMED_REFUND_LINK))
    }

    @Test
    fun `reversals - a reversal or refund is never income`() {
        val alone = absaReversal("ab-rev", kes(500), ms(at(1, 0)))
        val refundAlone = absaRefund("ab-ref", kes(600), ms(at(2, 0)))
        val ledger = ledgerOf(alone, refundAlone)
        assertEquals(expectedAbsa(alone, Treatment.UNCATEGORISED_REFUND), ledger.entry(ofMsg(alone)))
        assertEquals(expectedAbsa(refundAlone, Treatment.UNCATEGORISED_REFUND), ledger.entry(ofMsg(refundAlone)))
        assertTrue(ledger.entries.none { it.treatment == Treatment.INCOME })
    }

    @Test
    fun `reversals - an unlinked reversal is never paired as a transfer with an Airtel movement`() {
        val rev = absaReversal("ab-rev", kes(500), ms(at(0, 0)))
        val p = payAccount("am-p", "TEST0000173", kes(500), kes(0), kes(1_000), at(0, 2), name = "ABSA BANK", reference = "1000000000")
        val ledger = ledgerOf(rev, p)
        // Decision D1: the payment to the owner's own Absa account pairs with nothing, so it is a
        // one-sided transfer (into = null). The reversal is on no transfer, which is what this checks.
        assertEquals(listOf(Transfer(out = ofAm("TEST0000173"), into = null, matchedBy = MatchBasis.PAYBILL_ACCOUNT)), ledger.transfers)
        assertEquals(Treatment.UNCATEGORISED_REFUND, ledger.entry(ofMsg(rev)).treatment)
    }

    // ============================================================ foreign currency

    @Test
    fun `foreign currency - a charge not in shillings stays in its own currency`() {
        val usd = absaForeignCard("ab-usd", Money(499, "USD"), ms(at(0, 0)))
        val ledger = ledgerOf(usd)
        assertEquals(listOf(expectedAbsa(usd, Treatment.SPENDING)), ledger.entries)
        assertEquals("USD", ledger.entries.single().amount.currency)
        assertEquals(499L, ledger.entries.single().amount.minorUnits)
    }

    @Test
    fun `foreign currency - evidence in shillings never merges into a foreign charge of the same digits`() {
        val usd = absa("ab-usd", ACCOUNT_DEBIT, "absa.account_debit", Money(500_000, "USD"), ms(at(0, 0)))
        val ev = pesaLink("pl-1", EVIDENCE_SENT, kes(5_000), ms(at(0, 1)))
        val ledger = ledgerOf(usd, ev)
        assertEquals(setOf(MessageKey("ab-usd")), ledger.of(usd).messageKeys)
        assertEquals(listOf(OrphanEvidence(MessageKey("pl-1"), EVIDENCE_SENT, UncountedReason.EVIDENCE_WITHOUT_ALERT)), ledger.orphanEvidence)
    }

    // ======================================================================= invariant

    @Test
    fun `invariant - every message key is in exactly one entry or one orphan-evidence record`() {
        val events = richScenario()
        val ledger = engine.build(events, own, defaults)
        assertEachMessageOnce(events, ledger)
        assertEquals(listOf(OrphanEvidence(MessageKey("x-pl-orphan"), EVIDENCE_SENT, UncountedReason.EVIDENCE_WITHOUT_ALERT)), ledger.orphanEvidence)
    }

    @Test
    fun `invariant - a transfer is two entries, one on each account`() {
        val d = absaDebit("ab-d", kes(3_000), ms(at(0, 0)))
        val r = receipt("am-r", "TEST0000180", kes(3_000), kes(3_000), at(0, 3), name = "JANE EXAMPLE")
        val ledger = ledgerOf(d, r)
        assertEquals(2, ledger.entries.size)
        assertEquals(setOf(Provider.ABSA, Provider.AIRTEL_MONEY), ledger.entries.map { it.account }.toSet())
        val t = ledger.transfers.single()
        assertEquals(setOf(t.out, t.into), ledger.entries.map { it.key }.toSet())
    }

    @Test
    fun `invariant - every entry key is unique and amounts are never negative`() {
        val ledger = engine.build(richScenario(), own, defaults)
        val keys = ledger.entries.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        assertTrue(ledger.entries.all { it.amount.minorUnits >= 0 })
        assertTrue(ledger.entries.all { (it.fee?.minorUnits ?: 0) >= 0 })
        // An entry is keyed by its own message or Airtel ID, never by evidence.
        val evidenceKeys = richScenario().filter { it.provider == Provider.PESALINK || it.provider == Provider.KENYA_POWER }
            .map { TransactionKey.ofMessage(it.messageKey) }.toSet()
        assertTrue(ledger.entries.none { it.key in evidenceKeys || it.aliases.any { a -> a in evidenceKeys } })
    }

    // ======================================================================== privacy

    @Test
    fun `privacy - OwnIdentity never prints numbers, endings or names`() {
        val printed = OwnIdentity(airtelNumber = "0700000001", absaEnding = "0000", names = listOf("JANE EXAMPLE")).toString()
        for (secret in listOf("0700000001", "700000001", "0000", "JANE", "EXAMPLE")) {
            assertFalse(printed.contains(secret, ignoreCase = true), "OwnIdentity printed $secret")
        }
    }

    @Test
    fun `privacy - LedgerEntry never prints names, numbers, endings, IDs or amounts`() {
        val entry = LedgerEntry(
            key = ofAm("TEST0000190"),
            aliases = setOf(ofAm("TEST0000191")),
            account = Provider.AIRTEL_MONEY,
            kind = SEND_TO_PERSON,
            status = EventStatus.COMPLETED,
            treatment = Treatment.SPENDING,
            amount = Money(987_654),
            fee = Money(4_321),
            occurredAtMs = 1_768_460_400_000L,
            timeIsApproximate = false,
            counterpartyName = "JANE EXAMPLE",
            counterpartyNumber = "0700000099",
            counterpartyInstitution = "EXAMPLE BANK",
            accountReference = "XX9999",
            location = "Nairobi",
            countryCode = "KE",
            balanceAfter = Money(5_555_555),
            energyWh = 12_345,
            ids = setOf("TEST0000190", "TESTREF190"),
            messageKeys = setOf(MessageKey("secretmessagekey00000000000000")),
        )
        val printed = entry.toString()
        for (secret in listOf("JANE", "EXAMPLE", "0700000099", "XX9999", "9999", "Nairobi", "TEST0000190", "TEST0000191", "TESTREF190", "9876", "4321", "5555", "12345", "secretmessagekey")) {
            assertFalse(printed.contains(secret, ignoreCase = true), "LedgerEntry printed $secret")
        }
    }

    @Test
    fun `privacy - Gap never prints the difference or the IDs`() {
        val printed = Gap(after = ofAm("TEST0000192"), before = ofAm("TEST0000193"), difference = Money(-123_456)).toString()
        for (secret in listOf("1234", "123456", "TEST0000192", "TEST0000193")) {
            assertFalse(printed.contains(secret), "Gap printed $secret")
        }
    }

    @Test
    fun `privacy - printing a whole ledger never shows names, numbers or amounts`() {
        val printed = engine.build(richScenario(), own, defaults).toString()
        for (secret in listOf("JANE", "JOHN", "EXAMPLE", "0700000050", "XX0000", "TEST0000", "TESTREF", "10000", "12345")) {
            assertFalse(printed.contains(secret, ignoreCase = true), "The ledger printed $secret")
        }
    }

    private fun Ledger.entry(key: TransactionKey): LedgerEntry =
        entries.singleOrNull { it.key == key } ?: fail("No single entry with key $key.")
}
