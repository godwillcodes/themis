package codes.godwill.themis.core.places

import codes.godwill.themis.core.EventKind
import codes.godwill.themis.core.MessageKey
import codes.godwill.themis.core.insights.Fx
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Synthetic places only: made-up coordinates near a public landmark, made-up keys. */
class PaymentPlacesTest {

    private val t0 = 1_800_000_000_000L
    private fun place(acc: Float?, at: Long = t0) = PaymentPlace(-1.28638, 36.81722, acc, "gps", at, t0, PlaceSource.FRESH)

    @Test
    fun `a fix pairs with the closest message in its window and never with one outside it`() {
        val fixes = listOf(PendingFix(1, t0))
        val near = PlaceCandidate(MessageKey("a"), t0 - 3_000)
        val nearer = PlaceCandidate(MessageKey("b"), t0 - 1_000)
        val tooEarly = PlaceCandidate(MessageKey("c"), t0 - PaymentPlaces.MATCH_BEFORE_MS - 1)
        val tooLate = PlaceCandidate(MessageKey("d"), t0 + PaymentPlaces.MATCH_AFTER_MS + 1)
        assertEquals(mapOf(1L to MessageKey("b")), PaymentPlaces.pair(fixes, listOf(near, nearer, tooEarly, tooLate)))
        assertEquals(emptyMap(), PaymentPlaces.pair(fixes, listOf(tooEarly, tooLate)))
    }

    @Test
    fun `a fix taken for money in pairs with that text, never with an earlier unlocated payment`() {
        val fixes = listOf(PendingFix(1, t0))
        val payment = PlaceCandidate(MessageKey("pay"), t0 - 90_000, out = true)
        val receipt = PlaceCandidate(MessageKey("in"), t0 - 500, out = false)
        val pairs = PaymentPlaces.pair(fixes, listOf(payment, receipt))
        assertEquals(mapOf(1L to MessageKey("in")), pairs)
        assertFalse(PaymentPlaces.keeps(receipt))
        assertTrue(PaymentPlaces.keeps(payment))
        assertFalse(PaymentPlaces.keeps(payment.copy(located = true)))
    }

    @Test
    fun `two payments a minute apart each keep their own fix`() {
        val fixes = listOf(PendingFix(2, t0 + 60_000), PendingFix(1, t0))
        val first = PlaceCandidate(MessageKey("first"), t0 - 500)
        val second = PlaceCandidate(MessageKey("second"), t0 + 59_500)
        assertEquals(mapOf(1L to MessageKey("first"), 2L to MessageKey("second")), PaymentPlaces.pair(fixes, listOf(second, first)))
    }

    @Test
    fun `one message never takes two fixes`() {
        val fixes = listOf(PendingFix(1, t0), PendingFix(2, t0 + 1_000))
        val only = PlaceCandidate(MessageKey("only"), t0)
        assertEquals(mapOf(1L to MessageKey("only")), PaymentPlaces.pair(fixes, listOf(only)))
    }

    @Test
    fun `money in never has a place, money out takes its most accurate message's`() {
        val pay = Fx.entry("pay", t0, 500, kind = EventKind.PAYMENT).copy(messageKeys = setOf(MessageKey("m1"), MessageKey("m2")))
        val income = Fx.entry("in", t0, 500, kind = EventKind.RECEIPT)
        val places = mapOf(MessageKey("m1") to place(40f), MessageKey("m2") to place(6f), MessageKey("in") to place(3f))
        assertEquals(6f, PaymentPlaces.of(pay, places)?.accuracyM)
        assertNull(PaymentPlaces.of(income, places))
        val byEntry = PaymentPlaces.byEntry(Fx.ledger(listOf(pay, income)), places)
        assertTrue(pay.key in byEntry)
        assertFalse(income.key in byEntry)
    }

    @Test
    fun `the offset is worked out in code and the place never prints itself`() {
        val p = PaymentPlace(-1.0, 36.0, 5f, "gps", fixAtMs = t0 - 40_000, smsAtMs = t0, source = PlaceSource.RECENT)
        assertEquals(-40_000L, p.offsetMs)
        assertEquals("PaymentPlace(hidden)", p.toString())
    }

    @Test
    fun `a payment text that arrived late is never located, a prompt one is`() {
        fun c(sent: Long? = null, printed: Long? = null) = PlaceCandidate(MessageKey("a"), t0, sentAtMs = sent, printedAtMs = printed)
        assertTrue(PaymentPlaces.keeps(c()))
        assertTrue(PaymentPlaces.keeps(c(sent = t0 - PaymentPlaces.LATE_SENT_MS)))
        assertFalse(PaymentPlaces.keeps(c(sent = t0 - PaymentPlaces.LATE_SENT_MS - 1)))
        // A sent time a little after arrival is clock skew, not lateness.
        assertTrue(PaymentPlaces.keeps(c(sent = t0 + 20_000)))
        assertTrue(PaymentPlaces.keeps(c(printed = t0 - PaymentPlaces.LATE_PRINTED_MS)))
        assertFalse(PaymentPlaces.keeps(c(printed = t0 - PaymentPlaces.LATE_PRINTED_MS - 1)))
        assertFalse(PaymentPlaces.keeps(c(printed = t0 + PaymentPlaces.LATE_PRINTED_MS + 1)))
        assertFalse(PaymentPlaces.keeps(c(sent = t0 - 1_000, printed = t0 - 3 * 60 * 60_000L)))
    }
}
