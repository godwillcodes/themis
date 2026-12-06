package codes.godwill.themis.core.chat

import codes.godwill.themis.core.TransactionKey

/**
 * What one conversation has sent in totals only, so no later figure lets the model work out one
 * payment or one person's amount by adding or taking away figures it was given before, in this
 * call or an earlier one (a total grouped by category, then the same total ungrouped, would
 * otherwise tell the one-person group the first call withheld).
 *
 * Each figure sent is a row: a coefficient for each entry behind it (+1 for every entry of a
 * total or a count, +1 and -1 for the two sides of a change). A set of rows tells a part when
 * some combination of them is made only of that part's entries. [admits] keeps every row sent in
 * reduced echelon form and refuses a new row when, with it, some combination would be made only
 * of entries that share a [label]: one payment (an entry no one else shares a label with) or one
 * person's payments. Counts and amounts are treated as the same unknowns, which can only refuse
 * more, never less. Amounts are sent rounded to ten shillings; the guard treats them as exact.
 *
 * Arithmetic is modulo the prime 2^61 - 1, exact for the small coefficients here except with a
 * vanishing chance of a false "safe". Pure; no I/O.
 *
 * The guard holds for one conversation. Figures sent in two different conversations are not
 * compared with each other.
 */
class SentGuard(rows: List<Map<TransactionKey, Int>> = emptyList(), sealed: Boolean = false) {
    private val kept = ArrayList<Map<TransactionKey, Int>>()
    private var basis: List<Map<TransactionKey, Long>> = emptyList()
    private var occurrences = 0

    /**
     * True once the conversation has sent more than the guard keeps ([MAX_OCCURRENCES] entry
     * mentions). A sealed guard admits nothing more, so the conversation shares no further
     * totals-only figure rather than shares one it cannot check.
     */
    var sealed: Boolean = sealed
        private set

    init {
        for (r in rows) {
            val clean = r.filterValues { it != 0 }
            if (clean.isEmpty()) continue
            basis = reduceIn(basis, row(clean)) ?: basis
            kept += clean
            occurrences += clean.size
        }
    }

    /** The rows sent, for the phone to keep with the conversation. */
    val rows: List<Map<TransactionKey, Int>> get() = kept

    /**
     * Whether a figure made of [row] may be sent, given everything this conversation sent before.
     * Records it when it may. [label] names who an entry is with: the same text for every payment
     * with one person, a text of its own for any other entry.
     */
    fun admits(row: Map<TransactionKey, Int>, label: (TransactionKey) -> String): Boolean {
        val clean = row.filterValues { it != 0 }
        if (clean.isEmpty()) return true
        if (sealed) return false
        val next = reduceIn(basis, row(clean)) ?: return true // nothing new: it follows from what was sent
        if (reveals(next, label)) return false
        if (occurrences + clean.size > MAX_OCCURRENCES) {
            sealed = true
            return false
        }
        basis = next
        kept += clean
        occurrences += clean.size
        return true
    }

    override fun toString(): String = "SentGuard(rows=${kept.size}, sealed=$sealed)"

    companion object {
        /** Entry mentions kept per conversation; past it the conversation shares no more totals-only figures. */
        const val MAX_OCCURRENCES = 60_000

        private const val P = (1L shl 61) - 1

        private fun row(r: Map<TransactionKey, Int>): Map<TransactionKey, Long> = r.mapValues { (_, c) -> norm(c.toLong()) }

        private fun norm(x: Long): Long = ((x % P) + P) % P

        private fun sub(a: Long, b: Long): Long = (a - b).let { if (it < 0) it + P else it }

        private fun mul(a: Long, b: Long): Long {
            val hi = Math.multiplyHigh(a, b)
            val lo = a * b
            var r = (hi shl 3) + (lo ushr 61) + (lo and P)
            while (r >= P) r -= P
            return r
        }

        private fun inv(a: Long): Long {
            var result = 1L
            var base = a
            var e = P - 2
            while (e > 0) {
                if (e and 1L == 1L) result = mul(result, base)
                base = mul(base, base)
                e = e shr 1
            }
            return result
        }

        private fun pivotOf(r: Map<TransactionKey, Long>): TransactionKey = r.keys.minBy { it.value }

        /** [rows] with [v] added, kept fully reduced; null when [v] follows from [rows]. Does not change [rows]. */
        private fun reduceIn(rows: List<Map<TransactionKey, Long>>, v: Map<TransactionKey, Long>): List<Map<TransactionKey, Long>>? {
            val w = HashMap(v)
            for (b in rows) {
                val c = w[pivotOf(b)] ?: continue
                for ((k, x) in b) {
                    val y = sub(w[k] ?: 0L, mul(c, x))
                    if (y == 0L) w.remove(k) else w[k] = y
                }
            }
            if (w.isEmpty()) return null
            val p = pivotOf(w)
            val s = inv(w.getValue(p))
            val wn: Map<TransactionKey, Long> = w.mapValues { (_, x) -> mul(x, s) }
            val out = ArrayList<Map<TransactionKey, Long>>(rows.size + 1)
            for (b in rows) {
                val c = b[p]
                if (c == null) {
                    out += b
                    continue
                }
                val nb = HashMap(b)
                for ((k, x) in wn) {
                    val y = sub(nb[k] ?: 0L, mul(c, x))
                    if (y == 0L) nb.remove(k) else nb[k] = y
                }
                out += nb
            }
            out += wn
            return out
        }

        /**
         * True when some combination of the fully reduced [rows] is made only of entries with one
         * label. Only rows whose leading entry has that label can take part; the combination must
         * cancel every other entry outside the label, which is a small rank question.
         */
        private fun reveals(rows: List<Map<TransactionKey, Long>>, label: (TransactionKey) -> String): Boolean {
            val pivots = rows.map(::pivotOf)
            val byLabel = rows.indices.groupBy { label(pivots[it]) }
            for ((l, idx) in byLabel) {
                val q = idx.map { rows[it] }
                val outside = q.flatMap { r -> r.keys.filter { label(it) != l } }.distinct()
                if (rank(q, outside) < q.size) return true
            }
            return false
        }

        /** The rank of [rows] restricted to [cols]. */
        private fun rank(rows: List<Map<TransactionKey, Long>>, cols: List<TransactionKey>): Int {
            if (cols.isEmpty()) return 0
            val m = rows.map { r -> LongArray(cols.size) { j -> r[cols[j]] ?: 0L } }.toMutableList()
            var rank = 0
            for (j in cols.indices) {
                val pr = (rank until m.size).firstOrNull { m[it][j] != 0L } ?: continue
                val t = m[pr]; m[pr] = m[rank]; m[rank] = t
                val s = inv(m[rank][j])
                for (i in m.indices) {
                    if (i == rank || m[i][j] == 0L) continue
                    val f = mul(m[i][j], s)
                    for (c in cols.indices) m[i][c] = sub(m[i][c], mul(f, m[rank][c]))
                }
                rank++
                if (rank == m.size) break
            }
            return rank
        }
    }
}
