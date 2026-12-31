package app.linkpoint.viewer.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.DraggableState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

val TOAST_SWIPE_DISMISS_THRESHOLD_DP: Dp = 96.dp
const val TOAST_SWIPE_DISMISS_VELOCITY_PX_PER_SEC: Float = 800f
const val TOAST_SWIPE_VELOCITY_MIN_OFFSET_PX: Float = 24f

/**
 * Pure threshold predicate shared by alert toasts and quick-reply toasts for horizontal
 * swipe-to-dismiss gestures.
 */
fun shouldDismissToastSwipe(
    offsetPx: Float,
    velocityPxPerSec: Float,
    dismissThresholdPx: Float,
): Boolean = abs(offsetPx) >= dismissThresholdPx ||
    (
        abs(velocityPxPerSec) >= TOAST_SWIPE_DISMISS_VELOCITY_PX_PER_SEC &&
            abs(offsetPx) >= TOAST_SWIPE_VELOCITY_MIN_OFFSET_PX
        )

/**
 * Shared horizontal swipe-to-dismiss state for floating toast cards.
 *
 * Separating [toastSwipeDismissVisuals] from [toastSwipeDismissGesture] lets multi-region cards
 * like `QuickReplyToastCard` animate the full card while scoping horizontal drag detection to the
 * header row above the inline text field, whereas single-region cards like `AlertToastHost` can
 * attach both via [toastSwipeToDismiss].
 */
@Stable
class ToastSwipeDismissState internal constructor(
    private val dragOffset: Animatable<Float, *>,
    internal val dismissThresholdPx: Float,
    private val coroutineScope: CoroutineScope,
    internal val draggableState: DraggableState,
) {
    val offsetPx: Float get() = dragOffset.value

    internal fun onDragStopped(
        velocityPxPerSec: Float,
        onDismiss: () -> Unit,
    ) {
        val offset = dragOffset.value
        val shouldDismiss = shouldDismissToastSwipe(
            offsetPx = offset,
            velocityPxPerSec = velocityPxPerSec,
            dismissThresholdPx = dismissThresholdPx,
        )
        if (shouldDismiss) {
            onDismiss()
        } else {
            val _ = coroutineScope.launch {
                val _ = dragOffset.animateTo(0f, spring())
            }
        }
    }
}

@Composable
fun rememberToastSwipeDismissState(
    key: Any?,
    dismissThresholdDp: Dp = TOAST_SWIPE_DISMISS_THRESHOLD_DP,
): ToastSwipeDismissState {
    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { dismissThresholdDp.toPx() }
    val dragOffset = remember(key) { Animatable(0f) }
    val coroutineScope = rememberCoroutineScope()
    val draggableState = rememberDraggableState { delta ->
        val _ = coroutineScope.launch {
            dragOffset.snapTo(dragOffset.value + delta)
        }
    }
    return remember(key, dismissThresholdPx, coroutineScope, draggableState) {
        ToastSwipeDismissState(
            dragOffset = dragOffset,
            dismissThresholdPx = dismissThresholdPx,
            coroutineScope = coroutineScope,
            draggableState = draggableState,
        )
    }
}

/** Applies horizontal translation and fade feedback driven by [state]. */
fun Modifier.toastSwipeDismissVisuals(
    state: ToastSwipeDismissState,
): Modifier = graphicsLayer {
    translationX = state.offsetPx
    val progress = if (state.dismissThresholdPx > 0f) {
        (abs(state.offsetPx) / (state.dismissThresholdPx * 2f)).coerceIn(0f, 0.7f)
    } else {
        0f
    }
    alpha = 1f - progress
}

/** Attaches horizontal swipe-to-dismiss drag detection driven by [state]. */
fun Modifier.toastSwipeDismissGesture(
    state: ToastSwipeDismissState,
    onDismiss: () -> Unit,
): Modifier = draggable(
    orientation = Orientation.Horizontal,
    state = state.draggableState,
    onDragStopped = { velocity ->
        state.onDragStopped(velocityPxPerSec = velocity, onDismiss = onDismiss)
    },
)

/** Combines [toastSwipeDismissVisuals] and [toastSwipeDismissGesture] for single-surface toast cards. */
fun Modifier.toastSwipeToDismiss(
    state: ToastSwipeDismissState,
    onDismiss: () -> Unit,
): Modifier = this
    .toastSwipeDismissVisuals(state)
    .toastSwipeDismissGesture(state = state, onDismiss = onDismiss)
