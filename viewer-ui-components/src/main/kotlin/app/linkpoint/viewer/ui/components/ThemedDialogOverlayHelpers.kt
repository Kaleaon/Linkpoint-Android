package app.linkpoint.viewer.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal fun resolveThemedDialogViewportBounds(
    adaptiveDialogSpec: AdaptiveDialogSpec,
    windowWidthDp: Dp,
    windowHeightDp: Dp,
    maxWidth: Dp?,
    maxHeight: Dp?,
    widthFraction: Float,
    heightFraction: Float?,
    applyReadingMeasure: Boolean?,
    lookMeasure: Dp?,
    safePane: HingeSafeModalPaneMetrics,
): Pair<Dp, Dp> {
    val effectiveHeightFraction = heightFraction ?: adaptiveDialogSpec.heightFraction
    val effectiveMaxHeight = maxHeight ?: adaptiveDialogSpec.maxHeight
    val baseMaxWidth = resolveThemedDialogBaseMaxWidth(
        adaptiveDialogSpec = adaptiveDialogSpec,
        maxWidth = maxWidth,
        applyReadingMeasure = applyReadingMeasure,
        lookMeasure = lookMeasure,
    )
    val dialogMaxWidth = if (safePane.isConstrained && safePane.paneWidthDp > 0.dp) {
        if (baseMaxWidth != Dp.Unspecified) {
            baseMaxWidth.coerceAtMost(safePane.paneWidthDp)
        } else {
            safePane.paneWidthDp
        }
    } else {
        baseMaxWidth
    }
    val dialogMaxHeight = if (safePane.isConstrained && safePane.paneHeightDp > 0.dp) {
        if (effectiveMaxHeight != Dp.Unspecified) {
            effectiveMaxHeight.coerceAtMost(safePane.paneHeightDp)
        } else {
            safePane.paneHeightDp
        }
    } else {
        effectiveMaxHeight
    }
    val resolvedMaxWidth = resolveThemedDialogMaxWidth(
        windowWidthDp = windowWidthDp,
        dialogMaxWidth = dialogMaxWidth,
        widthFraction = widthFraction,
        safePaneWidthDp = if (safePane.isConstrained) safePane.paneWidthDp else Dp.Unspecified,
    )
    val resolvedMaxHeight = resolveThemedDialogMaxHeight(
        windowHeightDp = windowHeightDp,
        dialogMaxHeight = dialogMaxHeight,
        heightFraction = effectiveHeightFraction,
        safePaneHeightDp = if (safePane.isConstrained) safePane.paneHeightDp else Dp.Unspecified,
    )
    return resolvedMaxWidth to resolvedMaxHeight
}

internal data class DialogOverlayEntryMotion(
    val alpha: Float,
    val scale: Float,
)

internal fun Modifier.applyDialogOverlayEntryMotion(motion: DialogOverlayEntryMotion): Modifier = graphicsLayer {
    alpha = motion.alpha
    scaleX = motion.scale
    scaleY = motion.scale
}

@Composable
internal fun rememberThemedDialogOverlayEntryMotion(): DialogOverlayEntryMotion {
    val motion = rememberEffectiveLinkpointMotion()
    val overlayEntryProgress = remember {
        Animatable(if (motion.isMotionCollapsed) 1f else 0f)
    }
    LaunchedEffect(motion.isMotionCollapsed) {
        if (motion.isMotionCollapsed) {
            overlayEntryProgress.snapTo(1f)
        } else {
            val _ = overlayEntryProgress.animateTo(
                targetValue = 1f,
                animationSpec = motion.overlaySpec(),
            )
        }
    }
    val effectiveEntryProgress = if (motion.isMotionCollapsed) 1f else overlayEntryProgress.value
    val entryStartScale = if (motion.isExpressiveActive) 0.94f else 0.97f
    val entryScale = if (motion.isMotionCollapsed) {
        1f
    } else {
        entryStartScale + (1f - entryStartScale) * effectiveEntryProgress
    }
    return DialogOverlayEntryMotion(
        alpha = effectiveEntryProgress.coerceIn(0f, 1f),
        scale = entryScale,
    )
}
