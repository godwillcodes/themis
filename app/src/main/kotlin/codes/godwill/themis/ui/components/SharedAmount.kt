package codes.godwill.themis.ui.components

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.Motion

/**
 * The scopes a shared-element transition needs, provided by the single-column navigation only.
 * Previews and the two-pane layout provide none, so the modifier below does nothing there.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
class SharedScopes(val transition: SharedTransitionScope, val visibility: AnimatedVisibilityScope)

val LocalSharedScopes = compositionLocalOf<SharedScopes?> { null }

@OptIn(ExperimentalSharedTransitionApi::class)
private val AmountBounds = BoundsTransform { _, _ -> tween(Motion.LONG_MS, easing = Motion.Emphasized) }

/**
 * Makes an amount fly from its list row into the detail header (Material 3 container-transform
 * idea, applied to the one element that matters). Off when motion is reduced.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun sharedAmount(key: String): Modifier {
    val scopes = LocalSharedScopes.current ?: return Modifier
    if (LocalReducedMotion.current) return Modifier
    return with(scopes.transition) {
        Modifier.sharedBounds(
            sharedContentState = rememberSharedContentState("amount-$key"),
            animatedVisibilityScope = scopes.visibility,
            boundsTransform = AmountBounds,
        )
    }
}
