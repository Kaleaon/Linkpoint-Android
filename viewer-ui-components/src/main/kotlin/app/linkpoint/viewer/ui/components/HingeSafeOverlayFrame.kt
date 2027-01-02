package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.DEFAULT_MIN_PANE_SIZE_DP
import app.linkpoint.viewer.ui.DEFAULT_MIN_TABLETOP_IME_PANE_HEIGHT_DP
import app.linkpoint.viewer.ui.DevicePostureKind
import app.linkpoint.viewer.ui.HingeSafeOverlayHorizontalAnchor
import app.linkpoint.viewer.ui.HingeSafeOverlayVerticalAnchor
import app.linkpoint.viewer.ui.LocalWindowPosture
import app.linkpoint.viewer.ui.ModalSafePanePx
import app.linkpoint.viewer.ui.resolveHingeSafeModalConsumedInsetsPx
import app.linkpoint.viewer.ui.resolveHingeSafeOverlayPane
import app.linkpoint.viewer.ui.resolveMinHingeGapDp
import kotlin.math.roundToInt

/**
 * Resolved hinge-safe overlay pane metrics in pixels and `Dp`, exposed to children of
 * [HingeSafeOverlayFrame].
 */
data class HingeSafeOverlayPaneMetrics(
    val safePanePx: ModalSafePanePx,
    val paneWidthDp: Dp,
    val paneHeightDp: Dp,
    val consumedLeftInsetPx: Int = 0,
    val consumedTopInsetPx: Int = 0,
    val consumedRightInsetPx: Int = 0,
    val consumedBottomInsetPx: Int = 0,
) {
    val isConstrained: Boolean get() = safePanePx.isConstrained
    val postureKind: DevicePostureKind get() = safePanePx.postureKind
    val isRelocatedAboveHinge: Boolean get() = safePanePx.isRelocatedAboveHinge
    val hasConsumedInsets: Boolean
        get() = consumedLeftInsetPx > 0 ||
            consumedTopInsetPx > 0 ||
            consumedRightInsetPx > 0 ||
            consumedBottomInsetPx > 0
}

/**
 * Resolves the active [HingeSafeOverlayPaneMetrics] from [LocalWindowPosture],
 * [LocalLayoutDirection], [LocalDensity], the host container bounds in window coordinates, and the
 * raw bottom [WindowInsets.ime] inset.
 */
@Composable
fun rememberHingeSafeOverlayPaneMetrics(
    verticalAnchor: HingeSafeOverlayVerticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
    horizontalAnchor: HingeSafeOverlayHorizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
    containerWidthPx: Float = LocalWindowInfo.current.containerSize.width.toFloat(),
    containerHeightPx: Float = LocalWindowInfo.current.containerSize.height.toFloat(),
    containerOriginX: Float = 0f,
    containerOriginY: Float = 0f,
    rawWindowImeBottomPx: Int = WindowInsets.ime.getBottom(LocalDensity.current),
): HingeSafeOverlayPaneMetrics {
    val posture = LocalWindowPosture.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val windowContainerSize = LocalWindowInfo.current.containerSize
    val windowWidthPx = windowContainerSize.width.toFloat()
    val windowHeightPx = windowContainerSize.height.toFloat()
    return remember(
        posture,
        density,
        layoutDirection,
        verticalAnchor,
        horizontalAnchor,
        containerWidthPx,
        containerHeightPx,
        containerOriginX,
        containerOriginY,
        windowWidthPx,
        windowHeightPx,
        rawWindowImeBottomPx,
    ) {
        val minHingeGapPx = with(density) { resolveMinHingeGapDp(posture).dp.toPx() }
        val minPaneSizePx = with(density) { DEFAULT_MIN_PANE_SIZE_DP.dp.toPx() }
        val minUsableImePaneHeightPx = with(density) { DEFAULT_MIN_TABLETOP_IME_PANE_HEIGHT_DP.dp.toPx() }
        val containerBottomToWindowBottomPx =
            (windowHeightPx - (containerOriginY + containerHeightPx)).coerceAtLeast(0f)
        val localImeBottomPx =
            (rawWindowImeBottomPx.toFloat() - containerBottomToWindowBottomPx).coerceAtLeast(0f)
        val safePanePx = resolveHingeSafeOverlayPane(
            posture = posture,
            containerWidthPx = containerWidthPx,
            containerHeightPx = containerHeightPx,
            verticalAnchor = verticalAnchor,
            horizontalAnchor = horizontalAnchor,
            layoutDirection = layoutDirection,
            density = density.density,
            minHingeGapPx = minHingeGapPx,
            minPaneSizePx = minPaneSizePx,
            containerOriginX = containerOriginX,
            containerOriginY = containerOriginY,
            imeBottomPx = localImeBottomPx,
            minUsableImePaneHeightPx = minUsableImePaneHeightPx,
            imeActive = rawWindowImeBottomPx > 0,
        )
        val consumedInsetsPx = resolveHingeSafeModalConsumedInsetsPx(
            safePanePx = safePanePx,
            containerWidthPx = containerWidthPx,
            containerHeightPx = containerHeightPx,
            containerOriginX = containerOriginX,
            containerOriginY = containerOriginY,
            windowWidthPx = windowWidthPx,
            windowHeightPx = windowHeightPx,
        )
        HingeSafeOverlayPaneMetrics(
            safePanePx = safePanePx,
            paneWidthDp = with(density) { safePanePx.widthPx.toDp() },
            paneHeightDp = with(density) { safePanePx.heightPx.toDp() },
            consumedLeftInsetPx = consumedInsetsPx.leftPx,
            consumedTopInsetPx = consumedInsetsPx.topPx,
            consumedRightInsetPx = consumedInsetsPx.rightPx,
            consumedBottomInsetPx = consumedInsetsPx.bottomPx,
        )
    }
}

/**
 * Reusable non-blocking hinge-safe placement container for floating root overlays (toasts,
 * inline quick-reply cards, status banners, and floating chips).
 *
 * - Never renders a blocking scrim or intercepts pointer events outside its visible child bounds.
 * - In [DevicePostureKind.BOOK] posture, constrains [content] to the leading half-pane for
 *   [HingeSafeOverlayHorizontalAnchor.LEADING] (physical left in LTR, physical right in RTL) or
 *   the trailing half-pane for [HingeSafeOverlayHorizontalAnchor.TRAILING] (physical right in LTR,
 *   physical left in RTL), clear of the vertical hinge.
 * - In [DevicePostureKind.TABLETOP] posture, constrains [content] to the upper pane for
 *   [HingeSafeOverlayVerticalAnchor.TOP] or the lower pane for
 *   [HingeSafeOverlayVerticalAnchor.BOTTOM].
 * - In [DevicePostureKind.FLAT] posture (or when hinge bounds do not divide the container into two
 *   usable panes), preserves the full-container layout verbatim.
 *
 * Wraps child content in [movableContentOf] so active text focus, drafts, and scroll positions
 * survive live transitions between flat, book, and tabletop postures.
 */
@Composable
fun HingeSafeOverlayFrame(
    modifier: Modifier = Modifier,
    verticalAnchor: HingeSafeOverlayVerticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
    horizontalAnchor: HingeSafeOverlayHorizontalAnchor = HingeSafeOverlayHorizontalAnchor.TRAILING,
    paneContentAlignment: Alignment = Alignment.TopCenter,
    paneTestTag: String? = null,
    content: @Composable BoxScope.(HingeSafeOverlayPaneMetrics) -> Unit,
) {
    val windowContainerSize = LocalWindowInfo.current.containerSize
    var hostOrigin by remember { mutableStateOf(IntOffset.Zero) }
    var hostSize by remember { mutableStateOf<IntSize?>(null) }

    val effectiveSize = hostSize?.takeIf { it.width > 0 && it.height > 0 } ?: windowContainerSize
    val metrics = rememberHingeSafeOverlayPaneMetrics(
        verticalAnchor = verticalAnchor,
        horizontalAnchor = horizontalAnchor,
        containerWidthPx = effectiveSize.width.toFloat(),
        containerHeightPx = effectiveSize.height.toFloat(),
        containerOriginX = if (hostSize != null) hostOrigin.x.toFloat() else 0f,
        containerOriginY = if (hostSize != null) hostOrigin.y.toFloat() else 0f,
    )

    val currentContent by rememberUpdatedState(content)
    val currentAlignment by rememberUpdatedState(paneContentAlignment)
    val currentPaneTestTag by rememberUpdatedState(paneTestTag)

    val stablePaneContent = remember {
        movableContentOf<HingeSafeOverlayPaneMetrics> { activeMetrics ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (activeMetrics.isConstrained && activeMetrics.hasConsumedInsets) {
                            Modifier.consumeWindowInsets(
                                WindowInsets(
                                    left = activeMetrics.consumedLeftInsetPx,
                                    top = activeMetrics.consumedTopInsetPx,
                                    right = activeMetrics.consumedRightInsetPx,
                                    bottom = activeMetrics.consumedBottomInsetPx,
                                ),
                            )
                        } else {
                            Modifier
                        },
                    )
                    .then(
                        currentPaneTestTag?.let { Modifier.testTag(it) } ?: Modifier,
                    ),
                contentAlignment = currentAlignment,
            ) {
                currentContent(activeMetrics)
            }
        }
    }

    Layout(
        content = { stablePaneContent(metrics) },
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                val pos = coords.positionInWindow()
                val nextOrigin = IntOffset(pos.x.roundToInt(), pos.y.roundToInt())
                val nextSize = coords.size
                if (hostSize == null || nextOrigin != hostOrigin || nextSize != hostSize) {
                    hostOrigin = nextOrigin
                    hostSize = nextSize
                }
            },
    ) { measurables, constraints ->
        val maxW = constraints.maxWidth
        val maxH = constraints.maxHeight
        val safePanePx = metrics.safePanePx
        val paneWidth = if (metrics.isConstrained) {
            safePanePx.widthPx.roundToInt().coerceIn(0, maxW)
        } else {
            maxW
        }
        val paneHeight = if (metrics.isConstrained) {
            safePanePx.heightPx.roundToInt().coerceIn(0, maxH)
        } else {
            maxH
        }
        val paneLeft = if (metrics.isConstrained) {
            safePanePx.leftPx.roundToInt().coerceIn(0, (maxW - paneWidth).coerceAtLeast(0))
        } else {
            0
        }
        val paneTop = if (metrics.isConstrained) {
            safePanePx.topPx.roundToInt().coerceIn(0, (maxH - paneHeight).coerceAtLeast(0))
        } else {
            0
        }
        val placeable = measurables.first().measure(
            Constraints.fixed(width = paneWidth, height = paneHeight),
        )
        layout(maxW, maxH) {
            placeable.place(x = paneLeft, y = paneTop)
        }
    }
}
