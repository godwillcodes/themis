package codes.godwill.themis.ingest

import androidx.test.ext.junit.runners.AndroidJUnit4
import codes.godwill.themis.core.Money
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.Ledger
import codes.godwill.themis.core.engine.MatchBasis
import codes.godwill.themis.core.engine.ReviewReason
import codes.godwill.themis.core.engine.Transfer
import codes.godwill.themis.core.engine.Treatment
import codes.godwill.themis.data.db.load
import codes.godwill.themis.testing.Fixtures
import codes.godwill.themis.testing.Fixtures.absaCard
import codes.godwill.themis.testing.Fixtures.airtelSend
import codes.godwill.themis.testing.Harness
import codes.godwill.themis.testing.TestApp
import codes.godwill.themis.ui.model.LedgerUiMapper
import codes.godwill.themis.ui.model.ReviewAction
import codes.godwill.themis.ui.model.ReviewKind
import codes.godwill.themis.ui.state.ReviewAnswers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Owner decisions flow from the append-only edit tables into every engine build, so an answer
 * changes how entries count and survives rescans. Synthetic messages only.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = TestApp::class)
class OwnerDecisionsTest {

    private lateinit var h: Harness

    @Before
    fun setUp() {
        Harness.grantSms()
        h = Harness()
    }

    @After
    fun tearDown() = h.close()

    private val t0 = Fixtures.at(2026, 2, 1, 13, 0)
    private fun scan() = runBlocking { h.ingestor.scan(ScanTrigger.MANUAL) }.also { assertEquals(ScanResult.Kind.OK, it.kind) }
    private fun ledger(): Ledger = runBlocking { h.database.ledger().load() }
    private fun reviewUi() = LedgerUiMapper.review(ledger())

    /** An Absa debit and an Airtel Money receipt of the same amount three minutes apart, from a stranger's name. */
    private fun seedProbablePair() {
        h.provider.add(
            "AbsaBank",
            "Dear Customer a Debit has been made for KES3,000.00 on your Account XX0000 VIA Digital/Branch Banking please call 0700000001 for any enquiries",
            t0,
        )
        h.provider.add(
            "AirtelMoney",
            "TEST0000045. You have received Ksh 3,000 from JOHN EXAMPLE on 01/02/26 1:03 PM. Bal: Ksh 3,000.",
            t0 + 180_000,
            t0 + 180_000,
        )
    }

    @Test
    fun `confirming a probable pair makes both sides TRANSFER, and it survives a rescan`() {
        seedProbablePair()
        scan()
        assertTrue(ledger().entries.all { it.treatment == Treatment.PROBABLE_TRANSFER })
        val item = reviewUi().sections.flatMap { it.items }.single { it.kind == ReviewKind.UNCONFIRMED_TRANSFER }

        runBlocking { ReviewAnswers.answer(h.repository, item, ReviewAction.CONFIRM_TRANSFER) }

        fun check(l: Ledger) {
            assertEquals(2, l.entries.size)
            assertTrue(l.entries.all { it.treatment == Treatment.TRANSFER })
            val out = l.entries.single { it.account.name == "ABSA" }.key
            assertEquals(listOf(Transfer(out, TransactionKey.ofAirtelId("TEST0000045"), MatchBasis.OWNER_CONFIRMED)), l.transfers)
            assertTrue(l.review.none { it.reason == ReviewReason.UNCONFIRMED_TRANSFER })
            assertEquals(emptyList(), l.staleDecisions)
        }
        check(ledger())
        scan()
        check(ledger())
        // A fresh ingestor over the same database (the app reopened) rebuilds the same way.
        runBlocking { h.withParsers(codes.godwill.themis.core.parsers.Parsers.all()).ingestor.rebuildLedger() }
        check(ledger())
    }

    @Test
    fun `a pair confirmed with amounts that cannot be one move shows how far apart they are, and Not a transfer settles it`() {
        h.provider.add("AbsaBank", "Dear Customer a Debit has been made for KES3,000.00 on your Account XX0000 VIA Digital/Branch Banking please call 0700000001 for any enquiries", t0)
        h.provider.add("AirtelMoney", "TEST0000045. You have received Ksh 1,000 from JOHN EXAMPLE on 01/02/26 1:03 PM. Bal: Ksh 1,000.", t0 + 180_000, t0 + 180_000)
        scan()
        val out = ledger().entries.single { it.account.name == "ABSA" }.key
        runBlocking { h.repository.confirmTransferLink(out, TransactionKey.ofAirtelId("TEST0000045"), true) }
        val l = ledger()
        assertEquals(emptyList(), l.transfers)
        assertTrue(l.entries.none { it.treatment == Treatment.TRANSFER })
        val item = reviewUi().sections.flatMap { it.items }.single { it.kind == ReviewKind.TRANSFER_PAIR_IMPOSSIBLE }
        assertEquals(codes.godwill.themis.ui.model.UiMoney(2_000_00, "KES"), item.transferGap)
        assertEquals(codes.godwill.themis.ui.model.TransferNote.TOO_BIG, item.transferNote)
        runBlocking { ReviewAnswers.answer(h.repository, item, ReviewAction.NOT_A_TRANSFER) }
        assertTrue(ledger().review.none { it.reason == ReviewReason.TRANSFER_PAIR_IMPOSSIBLE })
    }

    @Test
    fun `a charge the engine took out of an Airtel payment is still known as taken out once the ledger is read back`() {
        // KSh 5,400 paid from Airtel Money with no fee printed, and KSh 5,000 into Absa a minute later.
        h.provider.add("AirtelMoney", Fixtures.airtelPay(21, "EXAMPLE PAYBILL", 5_400, 600), t0)
        h.provider.add("AbsaBank", "Dear Customer a Credit has been made for KES 5,000.00 on your Account XX0000 VIA Digital/Branch Banking please call 0700000001 for any enquiries", t0 + 60_000, t0 + 60_000)
        scan()
        val es = ledger().entries
        val out = es.single { it.amount.minorUnits == 5_400_00L }.key
        val into = es.single { it.amount.minorUnits == 5_000_00L && it.account.name == "ABSA" }.key
        runBlocking { h.repository.confirmTransferLink(out, into, true) }
        val back = runBlocking { h.graph.chatEdits.now() }.entry(out)!!
        assertEquals(Money(400_00), back.fee)
        assertEquals(Money(5_400_00) to false, codes.godwill.themis.core.engine.TransferPairs.printedOut(back), "the charge read back as one the payment printed")
    }

    @Test
    fun `a confirmed pair on one account is told why by its reason, not as a gap bigger than a bank charge`() {
        h.provider.add("AbsaBank", "Dear Customer a Debit has been made for KES1,030.00 on your Account XX0000 VIA Digital/Branch Banking please call 0700000001 for any enquiries", t0)
        h.provider.add("AbsaBank", "Dear Customer a Credit has been made for KES 1,000.00 on your Account XX0000 VIA Digital/Branch Banking please call 0700000001 for any enquiries", t0 + 180_000, t0 + 180_000)
        scan()
        val es = ledger().entries
        val out = es.single { it.amount.minorUnits == 1_030_00L }.key
        val into = es.single { it.amount.minorUnits == 1_000_00L }.key
        runBlocking { h.repository.confirmTransferLink(out, into, true) }
        val item = reviewUi().sections.flatMap { it.items }.single { it.kind == ReviewKind.TRANSFER_PAIR_IMPOSSIBLE }
        assertEquals(codes.godwill.themis.ui.model.TransferNote.SAME_ACCOUNT, item.transferNote, "a same-account pair was described as a gap bigger than a bank charge")
    }

    @Test
    fun `a probable pair with the bank's charge inside the debit shows the charge before it is confirmed`() {
        h.provider.add("AbsaBank", "Dear Customer a Debit has been made for KES3,030.00 on your Account XX0000 VIA Digital/Branch Banking please call 0700000001 for any enquiries", t0)
        h.provider.add("AirtelMoney", "TEST0000045. You have received Ksh 3,000 from ABSA BANK KENYA on 01/02/26 1:03 PM. Bal: Ksh 3,000.", t0 + 180_000, t0 + 180_000)
        scan()
        val item = reviewUi().sections.flatMap { it.items }.single { it.kind == ReviewKind.UNCONFIRMED_TRANSFER }
        assertEquals(codes.godwill.themis.ui.model.UiMoney(30_00, "KES"), item.transferGap)
        assertEquals(codes.godwill.themis.ui.model.TransferNote.FEE, item.transferNote)
    }

    @Test
    fun `saying a probable pair is not a transfer stops the engine pairing it`() {
        seedProbablePair()
        scan()
        val item = reviewUi().sections.flatMap { it.items }.single { it.kind == ReviewKind.UNCONFIRMED_TRANSFER }
        runBlocking { ReviewAnswers.answer(h.repository, item, ReviewAction.NOT_A_TRANSFER) }
        scan()
        val l = ledger()
        assertTrue(l.entries.none { it.treatment == Treatment.PROBABLE_TRANSFER || it.treatment == Treatment.TRANSFER })
        assertEquals(emptyList(), l.transfers)
        assertTrue(l.review.none { it.reason == ReviewReason.UNCONFIRMED_TRANSFER })
    }

    /**
     * The coordinator's decision on pairing by the bank's name: kept, shown under the month's
     * "Set aside" with a note, and one tap on "Not a transfer" makes the debit spending and the
     * receipt income (a friend's send from Absa looks the same as a top-up).
     */
    @Test
    fun `a transfer paired on the bank's name is listed under Set aside, and Not a transfer makes it spending and income`() {
        h.provider.add(
            "AbsaBank",
            "Dear Customer a Debit has been made for KES2,000.00 on your Account XX0000 VIA Digital/Branch Banking please call 0700000001 for any enquiries",
            t0,
        )
        h.provider.add("AirtelMoney", "TEST0000046. You have received Ksh 2,000 from ABSA BANK KENYA on 01/02/26 1:06 PM. Bal: Ksh 2,000.", t0 + 360_000, t0 + 360_000)
        scan()
        assertTrue(ledger().entries.all { it.treatment == Treatment.TRANSFER })
        val month = java.time.YearMonth.of(2026, 2)
        val match = LedgerUiMapper.overview(ledger(), month, t0 + 3_600_000).summary.bankNameMatches.single()
        assertEquals(2, match.keys.size)
        assertEquals(200_000L, match.amount.minor)

        runBlocking { h.repository.markNotTransfers(match.keys.map(TransactionKey::restore)) }
        fun check(l: Ledger) {
            assertEquals(Treatment.SPENDING, l.entries.single { it.account.name == "ABSA" }.treatment)
            assertEquals(Treatment.INCOME, l.entries.single { it.account.name == "AIRTEL_MONEY" }.treatment)
            assertEquals(emptyList(), l.transfers)
            assertTrue(LedgerUiMapper.overview(l, month, t0 + 3_600_000).summary.bankNameMatches.isEmpty())
        }
        check(ledger())
        scan()
        check(ledger())
    }

    /** The snackbar's Undo takes both marks off: the engine pairs the two again, and the line is back under Set aside. */
    @Test
    fun `Undo after Not a transfer pairs the bank's-name match again`() {
        h.provider.add(
            "AbsaBank",
            "Dear Customer a Debit has been made for KES2,000.00 on your Account XX0000 VIA Digital/Branch Banking please call 0700000001 for any enquiries",
            t0,
        )
        h.provider.add("AirtelMoney", "TEST0000046. You have received Ksh 2,000 from ABSA BANK KENYA on 01/02/26 1:06 PM. Bal: Ksh 2,000.", t0 + 360_000, t0 + 360_000)
        scan()
        val month = java.time.YearMonth.of(2026, 2)
        val keys = LedgerUiMapper.overview(ledger(), month, t0 + 3_600_000).summary.bankNameMatches.single().keys.map(TransactionKey::restore)
        runBlocking { h.repository.markNotTransfers(keys) }
        assertTrue(ledger().entries.none { it.treatment == Treatment.TRANSFER })
        runBlocking { h.repository.markTransfers(keys, null) }
        fun check(l: Ledger) {
            assertTrue(l.entries.all { it.treatment == Treatment.TRANSFER })
            assertEquals(1, LedgerUiMapper.overview(l, month, t0 + 3_600_000).summary.bankNameMatches.size)
        }
        check(ledger())
        scan()
        check(ledger())
    }

    @Test
    fun `rejecting a refund link makes the engine choose the other debit, and confirming it removes the review`() {
        // Two card debits of the same amount, then one reversal: the engine guesses the latest debit.
        h.provider.add("AbsaBank", absaCard("KES500.00", "EXAMPLE SHOP Nairobi KE"), t0)
        h.provider.add("AbsaBank", absaCard("KES500.00", "EXAMPLE CAFE Nairobi KE"), t0 + 3_600_000)
        h.provider.add("AbsaBank", "Absa: A reversal of KES500.00 has been made to account ending XX0000 Call 0700000001 for any queries.", t0 + 7_200_000)
        scan()
        val first = ledger()
        val refund = first.entries.single { it.treatment == Treatment.REFUND }
        val shop = first.entries.single { it.counterpartyName?.contains("SHOP") == true }.key
        val cafe = first.entries.single { it.counterpartyName?.contains("CAFE") == true }.key
        assertEquals(cafe, refund.refundOf, "the latest fitting debit is the first guess")

        val guess = reviewUi().sections.flatMap { it.items }.single { it.kind == ReviewKind.UNCONFIRMED_REFUND_LINK }
        runBlocking { ReviewAnswers.answer(h.repository, guess, ReviewAction.NOT_LINKED) }
        scan()
        val second = ledger()
        val again = second.entries.single { it.key == refund.key }
        assertEquals(shop, again.refundOf, "the rejected debit is never chosen again")
        assertNotEquals(cafe, again.refundOf)
        assertTrue(second.review.any { it.reason == ReviewReason.UNCONFIRMED_REFUND_LINK && it.entries == listOf(refund.key, shop) })

        val newGuess = reviewUi().sections.flatMap { it.items }.single { it.kind == ReviewKind.UNCONFIRMED_REFUND_LINK }
        runBlocking { ReviewAnswers.answer(h.repository, newGuess, ReviewAction.CONFIRM_LINK) }
        scan()
        val third = ledger().entries.single { it.key == refund.key }
        assertEquals(shop, third.refundOf)
        assertTrue(third.refundLinkConfirmed)
        assertTrue(ledger().review.none { it.reason == ReviewReason.UNCONFIRMED_REFUND_LINK })
    }

    @Test
    fun `a gap reason removes its review item, is carried by the gap, and survives a rescan`() {
        // 900 after the first send; the second prints 600 where 700 was expected.
        h.provider.add("AirtelMoney", airtelSend(1, 100, 900), t0, t0)
        h.provider.add("AirtelMoney", airtelSend(2, 200, 600, time = "2:00 PM"), t0 + 3_600_000, t0 + 3_600_000)
        scan()
        val gap = ledger().gaps.single()
        assertEquals(Money(-10_000), gap.difference)
        val item = reviewUi().sections.flatMap { it.items }.single { it.kind == ReviewKind.BALANCE_GAP }
        assertEquals(gap.id.value, item.gapId)

        assertEquals(ScanResult.Kind.OK, runBlocking { h.repository.setGapReason(gap.id, "missing_message") }.kind)
        fun check() {
            val l = ledger()
            assertEquals("missing_message", l.gaps.single().reasonCode)
            assertTrue(l.review.none { it.reason == ReviewReason.BALANCE_GAP })
        }
        check()
        scan()
        check()
        // Withdrawing the reason brings the item back.
        runBlocking { h.repository.setGapReason(gap.id, null) }
        assertTrue(ledger().review.any { it.reason == ReviewReason.BALANCE_GAP })
    }

    @Test
    fun `leaving an item as is puts it aside without changing how anything counts`() {
        seedProbablePair()
        scan()
        val before = ledger()
        val item = reviewUi().sections.flatMap { it.items }.single { it.kind == ReviewKind.UNCONFIRMED_TRANSFER }
        runBlocking { ReviewAnswers.answer(h.repository, item, ReviewAction.LEAVE_AS_IS) }
        scan()
        assertEquals(before, ledger())
        val listed = runBlocking { h.repository.reviewItems().first() }
            .filterIsInstance<codes.godwill.themis.data.ReviewEntry.Ledger>().single { it.item.id.value == item.id }
        assertTrue(listed.resolvedByOwner)
    }

    @Test
    fun `a decision that matches nothing is listed as stale and changes nothing`() {
        seedProbablePair()
        scan()
        val before = ledger()
        runBlocking {
            h.repository.confirmRefundLink(TransactionKey.ofAirtelId("TEST0000099"), TransactionKey.ofAirtelId("TEST0000098"), true)
        }
        val after = ledger()
        assertEquals(before.entries, after.entries)
        assertEquals(1, after.staleDecisions.size)
    }
}
