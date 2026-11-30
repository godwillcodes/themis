package codes.godwill.themis.ui.components

import android.view.HapticFeedbackConstants
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.Motion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Haptics for the moments that deserve a tap back: an answer saved (confirm), something refused
 * (reject), a step on a control such as the segmented Appearance picker (tick). Uses the view's
 * haptic feedback, which needs no permission and follows the owner's system haptics setting.
 * CONFIRM and REJECT exist from Android 11 (API 30); minSdk is 31.
 */
@Stable
class Haptics internal constructor(private val view: android.view.View) {
    fun confirm() { view.performHapticFeedback(HapticFeedbackConstants.CONFIRM) }
    fun reject() { view.performHapticFeedback(HapticFeedbackConstants.REJECT) }
    fun tick() { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
}

@Composable
fun rememberHaptics(): Haptics {
    val view = LocalView.current
    return remember(view) { Haptics(view) }
}

/**
 * A summary that opens into its detail, as one container growing into the other (Material's
 * container transform). Put the same [key] on the summary (a hero card, a row) and on the
 * detail's container. Bounds move on an emphasized 280 ms curve, under the 300 ms ceiling; with
 * reduced motion, or outside the single-column layout (no scopes), it does nothing.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedContainer(key: String, cornerRadius: androidx.compose.ui.unit.Dp = 24.dp): Modifier {
    val scopes = LocalSharedScopes.current ?: return this
    if (LocalReducedMotion.current) return this
    return with(scopes.transition) {
        this@sharedContainer.sharedBounds(
            sharedContentState = rememberSharedContentState("container-$key"),
            animatedVisibilityScope = scopes.visibility,
            boundsTransform = { _, _ -> tween(Motion.LONG_MS, easing = Motion.Emphasized) },
            resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
            clipInOverlayDuringTransition = OverlayClip(RoundedCornerShape(cornerRadius)),
        )
    }
}

/**
 * Predictive back for a page over another (a detail over its list): while the back gesture is
 * held, the page shrinks a little and its corners round, following the finger; letting go
 * finishes with [onBack], cancelling springs it back. While this handler is enabled the system's
 * own back animation does not run (the app draws the gesture itself), so the page's own peek is
 * the feedback. With reduced motion the page does not move.
 */
@Composable
fun Modifier.predictiveBack(enabled: Boolean, onBack: () -> Unit): Modifier {
    val progress = remember { Animatable(0f) }
    val reduced = LocalReducedMotion.current
    val scope = rememberCoroutineScope()
    PredictiveBackHandler(enabled) { events: Flow<BackEventCompat> ->
        try {
            events.collect { e -> if (!reduced) progress.snapTo(e.progress) }
            onBack()
            progress.snapTo(0f)
        } catch (e: CancellationException) {
            scope.launch { progress.animateTo(0f, tween(Motion.MEDIUM_MS, easing = Motion.Emphasized)) }
            throw e
        }
    }
    return graphicsLayer {
        val p = progress.value
        val s = 1f - 0.08f * p
        scaleX = s
        scaleY = s
        translationX = 24.dp.toPx() * p
        shape = RoundedCornerShape((28 * p).dp)
        clip = p > 0f
    }
}
