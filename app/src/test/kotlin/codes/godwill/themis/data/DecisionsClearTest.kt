package codes.godwill.themis.data

import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.data.db.LinkEditRow
import codes.godwill.themis.data.db.LinkKind
import codes.godwill.themis.data.db.ownerDecisions
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A clear row (the chat's Undo of a confirmed pair) takes the pair's answer back, in either order; a later answer counts again. */
class DecisionsClearTest {
    private val out = TransactionKey.restore("msg:out")
    private val into = TransactionKey.restore("msg:in")
    private fun row(kind: LinkKind, from: TransactionKey, to: TransactionKey, confirmed: Boolean) =
        LinkEditRow(kind = kind.name, fromKey = from.value, toKey = to.value, confirmed = confirmed, madeAtMs = 0)

    @Test
    fun `a clear takes back a confirmed pair, and a later answer stands`() {
        val confirmed = row(LinkKind.TRANSFER, out, into, true)
        assertEquals(setOf(out to into), ownerDecisions(listOf(confirmed), emptyList(), emptyList()).confirmedTransfers)
        val cleared = ownerDecisions(listOf(confirmed, row(LinkKind.TRANSFER_CLEAR, into, out, false)), emptyList(), emptyList())
        assertTrue(cleared.confirmedTransfers.isEmpty())
        assertTrue(cleared.rejectedTransfers.isEmpty(), "taken back is not the same as refused")
        val again = ownerDecisions(listOf(confirmed, row(LinkKind.TRANSFER_CLEAR, out, into, false), row(LinkKind.TRANSFER, out, into, false)), emptyList(), emptyList())
        assertEquals(setOf(out to into), again.rejectedTransfers)
    }
}
