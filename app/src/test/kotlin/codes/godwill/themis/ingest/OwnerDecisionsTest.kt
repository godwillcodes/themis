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
