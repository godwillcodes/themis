package codes.godwill.themis.ui.theme

import kotlin.math.pow

/** WCAG 2.x contrast, computed from opaque ARGB colours. Pure, so it runs in a plain unit test. */
object Contrast {
    /** WCAG AA for normal-size text. */
    const val AA_TEXT = 4.5

    /** WCAG AA for large text and for non-text parts such as icons and outlines (1.4.11). */
    const val AA_NON_TEXT = 3.0

    fun relativeLuminance(argb: Long): Double {
        fun channel(shift: Int): Double {
            val c = ((argb shr shift) and 0xFF).toDouble() / 255.0
            return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }

    fun ratio(a: Long, b: Long): Double {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        val lighter = maxOf(la, lb)
        val darker = minOf(la, lb)
        return (lighter + 0.05) / (darker + 0.05)
    }
}
