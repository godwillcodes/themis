package codes.godwill.themis.ui.format

/**
 * Shares in basis points (10000 is all of it) as percentages. Pure and locale-free, like
 * [MoneyFormat]. Integer arithmetic only.
 *
 * Under 10% one decimal is shown, because a fee of 1.4% and one of 1.0% are different
 * observations; from 10% whole percentages, because "72.4% of your spending" adds noise.
 * Rounding never lands on 0% or 100% unless the share is exactly that: a sliver shows as "<0.1%"
 * and nearly all as ">99%", so a figure on screen never claims "none" or "all" when it is not.
 */
object PercentFormat {
    const val FULL = 10_000

    /** Rounded half up, for shares in an observation. */
    fun share(bp: Int): String = format(bp, floor = false)

    /**
     * Rounded down, for progress toward a target: 89.96% is "89%", so "90%" on screen means the
     * target is really met.
     */
    fun progress(bp: Int): String = format(bp, floor = true)

    private fun format(bp: Int, floor: Boolean): String {
        if (bp <= 0) return "0%"
        if (bp >= FULL) return "100%"
        if (bp < 10) return "<0.1%"
        if (bp < 1_000) {
            val tenths = if (floor) bp / 10 else (bp + 5) / 10
            // 9.96% rounds to 10.0%: from there whole percentages apply.
            if (tenths < 100) return "${tenths / 10}.${tenths % 10}%"
        }
        val whole = if (floor) bp / 100 else (bp + 50) / 100
        return if (whole >= 100) ">99%" else "$whole%"
    }
}
