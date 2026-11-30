package codes.godwill.themis.ui.theme

import android.animation.ValueAnimator
import android.provider.Settings
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * Motion tokens. Two families, as in Material 3 Expressive (m3.material.io/styles/motion):
 *
 * - **Spatial** springs move things (position, size, shape). They may overshoot a little, which
 *   is what makes a tap feel physical.
 * - **Effects** springs change colour and opacity. They never overshoot.
 *
 * The spring values are Material 3's own expressive tokens, read from androidx.compose.material3
 * 1.4.0 (tokens.ExpressiveMotionTokens). In that stable release MotionScheme, MaterialExpressiveTheme
 * and the expressive components are still internal (public from 1.5.0, which needs compileSdk 37),
 * so Themis's components use these specs directly. Transitions between a summary and
 * its detail stay under 300 ms; the count-up of the hero amount is an effect, not navigation, and
 * runs longer.
 *
 * Reduced motion: when the system's animator duration scale is 0 (Developer options, or
 * Accessibility "Remove animations"), every spec here becomes [snap], so nothing moves.
 */
object Motion {
    const val SHORT_MS = 100
    const val MEDIUM_MS = 200
    const val LONG_MS = 280

    /** The hero amount's count-up: long enough to read as a gesture, short enough not to wait for. */
    const val COUNT_UP_MS = 900

    /** A theme switch crossfade. */
    const val THEME_MS = 450

    val Emphasized: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val EmphasizedDecelerate: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val EmphasizedAccelerate: Easing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
    val Standard: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** Material 3 Expressive spring tokens: damping ratio and stiffness. */
    object Expressive {
        const val FAST_SPATIAL_DAMPING = 0.6f
        const val FAST_SPATIAL_STIFFNESS = 800f
        const val DEFAULT_SPATIAL_DAMPING = 0.8f
        const val DEFAULT_SPATIAL_STIFFNESS = 380f
        const val SLOW_SPATIAL_DAMPING = 0.8f
        const val SLOW_SPATIAL_STIFFNESS = 200f
        const val FAST_EFFECTS_STIFFNESS = 3800f
        const val DEFAULT_EFFECTS_STIFFNESS = 1600f
        const val SLOW_EFFECTS_STIFFNESS = 800f
    }

    /**
     * The duration to use given the system animator scale (Developer options, or "Remove
     * animations" in Accessibility, which sets it to 0). Zero means no animation at all.
     * Android already stretches animator durations by the scale; Compose animations are not
     * stretched, so this is what lets Themis honour the setting.
     */
    fun scaledDuration(baseMs: Int, animatorScale: Float): Int =
        if (animatorScale <= 0f || animatorScale.isNaN()) 0 else (baseMs * animatorScale.coerceAtMost(1f)).toInt()

    /** True when the animator scale asks for no animation. */
    fun isReduced(animatorScale: Float, animatorsEnabled: Boolean): Boolean =
        animatorScale <= 0f || animatorScale.isNaN() || !animatorsEnabled
}

/** Which family and speed a spring belongs to. */
enum class MotionToken { FAST_SPATIAL, SPATIAL, SLOW_SPATIAL, FAST_EFFECTS, EFFECTS, SLOW_EFFECTS }

/** The spring for [token], or a snap when motion is [reduced]. Pure, so it is tested. */
fun <T> themisSpec(token: MotionToken, reduced: Boolean): FiniteAnimationSpec<T> {
    if (reduced) return snap()
    return with(Motion.Expressive) {
        when (token) {
            MotionToken.FAST_SPATIAL -> spring(FAST_SPATIAL_DAMPING, FAST_SPATIAL_STIFFNESS)
            MotionToken.SPATIAL -> spring(DEFAULT_SPATIAL_DAMPING, DEFAULT_SPATIAL_STIFFNESS)
            MotionToken.SLOW_SPATIAL -> spring(SLOW_SPATIAL_DAMPING, SLOW_SPATIAL_STIFFNESS)
            MotionToken.FAST_EFFECTS -> spring(1f, FAST_EFFECTS_STIFFNESS)
            MotionToken.EFFECTS -> spring(1f, DEFAULT_EFFECTS_STIFFNESS)
            MotionToken.SLOW_EFFECTS -> spring(1f, SLOW_EFFECTS_STIFFNESS)
        }
    }
}

/** True when the user asked the system for no animations. Provided once at the root. */
val LocalReducedMotion = compositionLocalOf { false }

/** Reads the system's animator setting once per composition of the root. */
@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        val scale = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)
        Motion.isReduced(scale, ValueAnimator.areAnimatorsEnabled())
    }
}

/** A tween that becomes an instant change when motion is reduced. */
fun <T> themisTween(reduced: Boolean, durationMs: Int = Motion.MEDIUM_MS, easing: Easing = Motion.Emphasized): AnimationSpec<T> =
    if (reduced) snap() else tween(durationMillis = durationMs, easing = easing)
