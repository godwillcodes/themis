package codes.godwill.themis.ui.components.charts

/**
 * The value axis of a chart, in minor units: a "nice" top (1, 2, 2.5 or 5 times a power of ten
 * shillings) with evenly spaced gridlines, so the labels read as round numbers. Pure integer
 * arithmetic, tested. Every chart is drawn to a straight (linear) scale from zero: lengths are
 * honest, and a huge outlier stays huge, with the exact amounts printed beside the marks.
 */
data class ChartScale(val min: Long, val max: Long, val step: Long) {
    /** Its bounds come from the owner's spending, so they never print. */
    override fun toString(): String = "ChartScale(hidden)"

    /** Gridline values from [min] to [max], zero always among them when the range spans it. */
    val ticks: List<Long> get() {
        if (step <= 0) return listOf(min, max).distinct()
        val out = ArrayList<Long>()
        var v = min
        while (v <= max) { out += v; v = Math.addExact(v, step) }
        return out
    }

    /** Where [value] sits between [min] (0) and [max] (1). */
    fun fraction(value: Long): Float {
        val span = max - min
        if (span <= 0) return 0f
        return ((value - min).toDouble() / span.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    companion object {
        /** About this many gridlines above zero. */
        const val TARGET_STEPS = 3

        private val NICE = longArrayOf(10, 20, 25, 50)

        /**
         * A scale from zero (or below, when [low] is negative) up past [high]. With nothing to
         * show, a scale of one step of KSh 100 so empty charts still draw a baseline.
         */
        fun of(high: Long, low: Long = 0L, steps: Int = TARGET_STEPS): ChartScale {
            val top = maxOf(high, 0L)
            val bottom = minOf(low, 0L)
            val span = Math.subtractExact(top, bottom)
            if (span <= 0L) return ChartScale(0L, 10_000L, 10_000L)
            val step = niceStep(ceilDiv(span, steps.toLong().coerceAtLeast(1)))
            val max = ceilDiv(top, step) * step
            val min = -ceilDiv(-bottom, step) * step
            return ChartScale(min, max.coerceAtLeast(step), step)
        }

        /** The smallest nice step at or above [raw] minor units, never below one shilling. */
        fun niceStep(raw: Long): Long {
            var magnitude = 10L // a tenth of a shilling, as minor units times ten, for 2.5
            val target = maxOf(raw, 100L) * 10L
            while (true) {
                for (n in NICE) {
                    // 2.5 only from KSh 25 up, so an axis label is always a whole shilling.
                    if (n == 25L && magnitude < 1_000L) continue
                    val candidate = n * magnitude
                    if (candidate >= target) return candidate / 10L
                }
                magnitude = Math.multiplyExact(magnitude, 10L)
            }
        }

        private fun ceilDiv(a: Long, b: Long): Long = -Math.floorDiv(-a, b)
    }
}
