package codes.godwill.themis.ui.theme

import android.animation.ValueAnimator
import android.provider.Settings
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * Motion tokens. Every duration is under 300 ms: Themis is a tool, and motion only explains where
 * something came from. Easings are Material 3's (m3.material.io/styles/motion/easing-and-duration).
 */
object Motion {
    const val SHORT_MS = 100
    const val MEDIUM_MS = 200
    const val LONG_MS = 280

    val Emphasized: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val EmphasizedDecelerate: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val EmphasizedAccelerate: Easing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
    val Standard: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /**
     * The duration to use given the system animator scale (Developer options, or "Remove
     * animations" in Accessibility, which sets it to 0). Zero means no animation at all.
     * Android already stretches animator durations by the scale; Compose animations are not
     * stretched, so this is what lets Themis honour the setting.
     */
    fun scaledDuration(baseMs: Int, animatorScale: Float): Int =
        if (animatorScale <= 0f || animatorScale.isNaN()) 0 else (baseMs * animatorScale.coerceAtMost(1f)).toInt()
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
        scale == 0f || !ValueAnimator.areAnimatorsEnabled()
    }
}

/** A tween that becomes an instant change when motion is reduced. */
fun <T> themisTween(reduced: Boolean, durationMs: Int = Motion.MEDIUM_MS, easing: Easing = Motion.Emphasized): AnimationSpec<T> =
    if (reduced) snap() else tween(durationMillis = durationMs, easing = easing)
