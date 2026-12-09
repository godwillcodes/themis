package codes.godwill.themis.ui.components.charts

import kotlin.math.floor

/**
 * Which mark a tap lands on, in pixels. Pure, so it is unit-tested: float division throughout, and
 * a tap outside the marks (a header, a gutter) finds nothing rather than the nearest mark.
 */
internal object ChartHit {
    /** The slot of [n] equal slots across [width] from [left] that [x] falls in, or null outside them. */
    fun slot(x: Float, left: Float, width: Float, n: Int): Int? {
        if (n <= 0 || width <= 0f) return null
        val i = floor((x - left) / (width / n)).toInt()
        return i.takeIf { it in 0 until n }
    }

    /** True when [x] is in the right half of slot [i] (of [n] across [width] from [left]). */
    fun rightHalf(x: Float, left: Float, width: Float, n: Int, i: Int): Boolean = x >= left + width / n * (i + 0.5f)

    /**
     * The day index (0 is the 1st) of the calendar cell at ([x], [y]): cells of [cell] px with [gap]
     * between, under a header [head] px tall, the 1st [lead] cells along. Null on the header, a
     * blank, or a day after [known].
     */
    fun day(x: Float, y: Float, cell: Float, gap: Float, head: Float, lead: Int, known: Int): Int? {
        if (y < head || x < 0f) return null
        val col = floor(x / (cell + gap)).toInt()
        val row = floor((y - head) / (cell + gap)).toInt()
        if (col !in 0..6 || row < 0) return null
        val i = row * 7 + col - lead
        return i.takeIf { it in 0 until known }
    }
}
