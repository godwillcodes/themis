package codes.godwill.themis.data

import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.engine.GapId
import codes.godwill.themis.core.engine.OwnerDecisions
import codes.godwill.themis.data.db.GapReasonEditRow
import codes.godwill.themis.data.db.LinkEditRow
import codes.godwill.themis.data.db.LinkKind
import codes.godwill.themis.data.db.TransferMarkEditRow
import codes.godwill.themis.data.db.ownerDecisions
import org.junit.Test
import kotlin.test.assertEquals

/** The edit rows to OwnerDecisions: the latest answer for each thing wins. Made-up keys only. */
class DecisionRowsTest {
    private val a = TransactionKey.ofAirtelId("TEST0000001")
    private val b = TransactionKey.ofAirtelId("TEST0000002")
    private val c = TransactionKey.ofAirtelId("TEST0000003")
    private var id = 0L
    private fun link(kind: LinkKind, from: TransactionKey, to: TransactionKey, confirmed: Boolean) =
        LinkEditRow(++id, kind.name, from.value, to.value, confirmed, id)
    private fun mark(k: TransactionKey, v: Boolean?) = TransferMarkEditRow(++id, k.value, v, id)
    private fun gap(g: String, code: String?) = GapReasonEditRow(++id, g, code, id)

    @Test
    fun `no edits, no decisions`() {
        assertEquals(OwnerDecisions(), ownerDecisions(emptyList(), emptyList(), emptyList()))
    }

    @Test
    fun `a later transfer answer replaces an earlier one, in either order`() {
        val d = ownerDecisions(
            listOf(link(LinkKind.TRANSFER, a, b, true), link(LinkKind.TRANSFER, b, a, false), link(LinkKind.TRANSFER, a, c, true)),
            emptyList(), emptyList(),
        )
        assertEquals(setOf(a to c), d.confirmedTransfers)
        assertEquals(setOf(b to a), d.rejectedTransfers)
    }

    @Test
    fun `refund links keep the latest answer per pair and one confirmed debit per refund`() {
        val d = ownerDecisions(
            listOf(
                link(LinkKind.REFUND, a, b, true),
                link(LinkKind.REFUND, a, c, true),
                link(LinkKind.REFUND, a, b, false),
            ),
            emptyList(), emptyList(),
        )
        assertEquals(mapOf(a to c), d.confirmedRefundLinks)
        assertEquals(setOf(a to b), d.rejectedRefundLinks)
    }

    @Test
    fun `only a latest mark of true is a marked transfer, and a cleared gap reason is dropped`() {
        val d = ownerDecisions(
            emptyList(),
            listOf(mark(a, true), mark(b, true), mark(b, null), mark(c, false)),
            listOf(gap("g1", "missing_message"), gap("g2", "not_sure"), gap("g2", null), gap("g3", "  ")),
        )
        assertEquals(setOf(a), d.markedTransfers)
        assertEquals(mapOf(GapId("g1") to "missing_message"), d.gapReasons)
    }

    @Test
    fun `the later row wins even when its phone clock time is earlier`() {
        // Rows in insertion order (id), as the edit queries return them; the clock moved back in between.
        val d = ownerDecisions(
            listOf(
                LinkEditRow(1, LinkKind.REFUND.name, a.value, b.value, true, madeAtMs = 2_000),
                LinkEditRow(2, LinkKind.REFUND.name, a.value, c.value, true, madeAtMs = 1_000),
            ),
            listOf(TransferMarkEditRow(3, a.value, true, madeAtMs = 5_000), TransferMarkEditRow(4, a.value, null, madeAtMs = 4_000)),
            listOf(GapReasonEditRow(5, "g1", "not_sure", madeAtMs = 9_000), GapReasonEditRow(6, "g1", "missing_message", madeAtMs = 8_000)),
        )
        assertEquals(mapOf(a to c), d.confirmedRefundLinks)
        assertEquals(emptySet(), d.markedTransfers)
        assertEquals(mapOf(GapId("g1") to "missing_message"), d.gapReasons)
    }

    @Test
    fun `a row with a key that is not a transaction key is skipped`() {
        val bad = LinkEditRow(++id, LinkKind.TRANSFER.name, "not-a-key", b.value, true, id)
        assertEquals(OwnerDecisions(), ownerDecisions(listOf(bad), listOf(TransferMarkEditRow(++id, "nope", true, id)), emptyList()))
    }
}
