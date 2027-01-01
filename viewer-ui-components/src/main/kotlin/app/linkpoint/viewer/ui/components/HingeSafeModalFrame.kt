package app.linkpoint.viewer.ui.components

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.COMPACT_HEIGHT_MIN_DP
import app.linkpoint.viewer.ui.DEFAULT_MIN_CREASE_GAP_DP
import app.linkpoint.viewer.ui.DEFAULT_MIN_PANE_SIZE_DP
import app.linkpoint.viewer.ui.DEFAULT_MIN_TABLETOP_IME_PANE_HEIGHT_DP
import app.linkpoint.viewer.ui.DevicePostureKind
import app.linkpoint.viewer.ui.LocalWindowPosture
import app.linkpoint.viewer.ui.ModalSafePanePx
import app.linkpoint.viewer.ui.resolveHingeSafeModalConsumedInsetsPx
import app.linkpoint.viewer.ui.resolveHingeSafeModalPane
import kotlin.math.roundToInt

/**
 * Resolved hinge-safe modal pane metrics in pixels and `Dp`, exposed to children of
 * [HingeSafeModalFrame].
 */
data class HingeSafeModalPaneMetrics(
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

private const val HINGE_SAFE_MODAL_LOG_TAG = "HingeSafeModalFrame"

/**
 * Exposes the active [HingeSafeModalPaneMetrics] provided by the nearest enclosing
 * [HingeSafeModalFrame], or `null` when outside any [HingeSafeModalFrame].
 *
 * Nested [HingeSafeModalFrame] calls observe this local and pass through using the ancestor's
 * metrics instead of re-measuring or double-offsetting inside an already-constrained pane.
 */
val LocalHingeSafeModalPaneMetrics = compositionLocalOf<HingeSafeModalPaneMetrics?> { null }

/**
 * Resolves the active [HingeSafeModalPaneMetrics] from [LocalWindowPosture],
 * [LocalWindowInfo], [LocalLayoutDirection], [LocalDensity], container origin/size in window
 * coordinates, and the raw bottom [WindowInsets.ime] inset.
 */
@Composable
fun rememberHingeSafeModalPaneMetrics(
    containerOriginInWindow: Offset = Offset.Zero,
    containerSizePx: IntSize = IntSize.Zero,
    rawWindowImeBottomPx: Int = WindowInsets.ime.getBottom(LocalDensity.current),
): HingeSafeModalPaneMetrics {
    val posture = LocalWindowPosture.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val windowContainerSize = LocalWindowInfo.current.containerSize
    val effectiveContainerSize =
        if (containerSizePx.width > 0 && containerSizePx.height > 0) {
            containerSizePx
        } else {
            windowContainerSize
        }
    return remember(
        posture,
        density,
        layoutDirection,
        windowContainerSize,
        containerOriginInWindow,
        effectiveContainerSize,
        rawWindowImeBottomPx,
    ) {
        val minHingeGapPx = with(density) { DEFAULT_MIN_CREASE_GAP_DP.dp.toPx() }
        val minPaneSizePx = with(density) { DEFAULT_MIN_PANE_SIZE_DP.dp.toPx() }
        val minUsableImePaneHeightPx = with(density) { DEFAULT_MIN_TABLETOP_IME_PANE_HEIGHT_DP.dp.toPx() }
        val containerBottomToWindowBottomPx =
            (windowContainerSize.height.toFloat() - (containerOriginInWindow.y + effectiveContainerSize.height.toFloat()))
                .coerceAtLeast(0f)
        val localImeBottomPx =
            (rawWindowImeBottomPx.toFloat() - containerBottomToWindowBottomPx).coerceAtLeast(0f)
        val safePanePx = resolveHingeSafeModalPane(
            posture = posture,
            windowWidthPx = effectiveContainerSize.width.toFloat(),
            windowHeightPx = effectiveContainerSize.height.toFloat(),
            layoutDirection = layoutDirection,
            minHingeGapPx = minHingeGapPx,
            minPaneSizePx = minPaneSizePx,
            containerOriginX = containerOriginInWindow.x,
            containerOriginY = containerOriginInWindow.y,
            imeBottomPx = localImeBottomPx,
            minUsableImePaneHeightPx = minUsableImePaneHeightPx,
        )
        val consumedInsetsPx = resolveHingeSafeModalConsumedInsetsPx(
            safePanePx = safePanePx,
            containerWidthPx = effectiveContainerSize.width.toFloat(),
            containerHeightPx = effectiveContainerSize.height.toFloat(),
            containerOriginX = containerOriginInWindow.x,
            containerOriginY = containerOriginInWindow.y,
            windowWidthPx = windowContainerSize.width.toFloat(),
            windowHeightPx = windowContainerSize.height.toFloat(),
        )
        HingeSafeModalPaneMetrics(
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
 * Resolved responsive bounds for centered tablet/desktop modal containers hosted inside
 * [HingeSafeModalFrame].
 *
 * Phone viewports (`< 600.dp`) and compact-height viewports (`< 480.dp`) set [isBoundedTabletModal]
 * to `false` so callers preserve their existing full-width or full-screen dialog framing.
 */
data class TabletModalBounds(
    val isBoundedTabletModal: Boolean,
    val maxWidth: Dp,
    val maxHeight: Dp,
)

/**
 * Pure, JVM-testable resolver computing bounded tablet/desktop modal dimensions while honoring
 * compact-height phone viewports and foldable safe-pane clamping.
 */
fun resolveTabletModalBounds(
    windowWidthDp: Dp,
    windowHeightDp: Dp,
    safePaneWidthDp: Dp = Dp.Unspecified,
    safePaneHeightDp: Dp = Dp.Unspecified,
    tabletMaxWidthDp: Dp = 680.dp,
    desktopMaxWidthDp: Dp = 760.dp,
    tabletMaxHeightDp: Dp = Dp.Unspecified,
    phoneMaxHeightDp: Dp = Dp.Unspecified,
): TabletModalBounds {
    val isBounded = windowWidthDp >= ADAPTIVE_SHEET_TABLET_MIN_WIDTH_DP &&
        windowHeightDp >= COMPACT_HEIGHT_MIN_DP.dp
    val baseMaxWidth = when {
        !isBounded -> Dp.Unspecified
        windowWidthDp >= ADAPTIVE_SHEET_DESKTOP_MIN_WIDTH_DP -> desktopMaxWidthDp
        else -> tabletMaxWidthDp
    }
    val resolvedMaxWidth = if (safePaneWidthDp != Dp.Unspecified && safePaneWidthDp > 0.dp) {
        if (baseMaxWidth != Dp.Unspecified) {
            baseMaxWidth.coerceAtMost(safePaneWidthDp)
        } else {
            safePaneWidthDp
        }
    } else {
        baseMaxWidth
    }
    val baseMaxHeight = if (isBounded) tabletMaxHeightDp else phoneMaxHeightDp
    val resolvedMaxHeight = if (safePaneHeightDp != Dp.Unspecified && safePaneHeightDp > 0.dp) {
        if (baseMaxHeight != Dp.Unspecified) {
            baseMaxHeight.coerceAtMost(safePaneHeightDp)
        } else {
            safePaneHeightDp
        }
    } else {
        baseMaxHeight
    }
    return TabletModalBounds(
        isBoundedTabletModal = isBounded,
        maxWidth = resolvedMaxWidth,
        maxHeight = resolvedMaxHeight,
    )
}

/**
 * Shared hinge-safe placement container for modal dialogs, adaptive sheets, and system dialog
 * sheets.
 *
 * - In [DevicePostureKind.BOOK] posture, constrains [content] to the trailing half-pane clear of
 *   the vertical hinge (physical right in LTR, physical left in RTL).
 * - In [DevicePostureKind.TABLETOP] posture, constrains [content] to the lower half-pane below the
 *   horizontal crease, or relocates to the upper half-pane when the active soft keyboard leaves
 *   insufficient usable height below the crease.
 * - In [DevicePostureKind.FLAT] posture (or when hinge bounds do not divide the container into two
 *   usable panes), preserves the unconstrained layout verbatim.
 *
 * Uses [movableContentOf] so child scroll state, focus, and unsaved form inputs survive live
 * transitions between flat, book, and tabletop postures and tabletop keyboard open/close toggles.
 */
@Composable
fun HingeSafeModalFrame(
    modifier: Modifier = Modifier,
    paneContentAlignment: Alignment = Alignment.Center,
    fillWindowWhenUnconstrained: Boolean = false,
    scrimColor: Color = Color.Unspecified,
    scrimTestTag: String? = null,
    onScrimClick: (() -> Unit)? = null,
    paneTestTag: String? = null,
    metrics: HingeSafeModalPaneMetrics? = null,
    content: @Composable BoxScope.(HingeSafeModalPaneMetrics) -> Unit,
) {
    val ancestorMetrics = LocalHingeSafeModalPaneMetrics.current
    if (ancestorMetrics != null) {
        val effectiveMetrics = metrics ?: ancestorMetrics
        val hasNestedScrim = scrimColor != Color.Unspecified || onScrimClick != null
        LaunchedEffect(hasNestedScrim) {
            if (hasNestedScrim) {
                val _ = Log.w(
                    HINGE_SAFE_MODAL_LOG_TAG,
                    "Nested HingeSafeModalFrame detected with scrimColor or onScrimClick; " +
                        "reusing ancestor pane metrics without re-offsetting or rendering a nested scrim.",
                )
            }
        }
        Box(
            modifier = Modifier
                .then(
                    if (effectiveMetrics.isConstrained) {
                        Modifier.fillMaxSize()
                    } else if (fillWindowWhenUnconstrained) {
                        modifier.fillMaxSize()
                    } else {
                        modifier
                    },
                )
                .then(paneTestTag?.let { Modifier.testTag(it) } ?: Modifier),
            contentAlignment = paneContentAlignment,
        ) {
            CompositionLocalProvider(LocalHingeSafeModalPaneMetrics provides effectiveMetrics) {
                if (effectiveMetrics.isConstrained) {
                    Box(
                        modifier = modifier,
                        contentAlignment = paneContentAlignment,
                    ) {
                        content(effectiveMetrics)
                    }
                } else {
                    content(effectiveMetrics)
                }
            }
        }
        return
    }

    val windowContainerSize = LocalWindowInfo.current.containerSize
    var measuredOriginInWindow by remember(windowContainerSize) { mutableStateOf(Offset.Zero) }
    var measuredContainerSize by remember(windowContainerSize) { mutableStateOf(IntSize.Zero) }
    val rawWindowImeBottomPx = WindowInsets.ime.getBottom(LocalDensity.current)
    val resolvedMetrics = metrics ?: rememberHingeSafeModalPaneMetrics(
        containerOriginInWindow = measuredOriginInWindow,
        containerSizePx = measuredContainerSize,
        rawWindowImeBottomPx = rawWindowImeBottomPx,
    )

    val currentContent by rememberUpdatedState(content)
    val currentAlignment by rememberUpdatedState(paneContentAlignment)
    val currentFillWindowWhenUnconstrained by rememberUpdatedState(fillWindowWhenUnconstrained)
    val currentPaneTestTag by rememberUpdatedState(paneTestTag)
    val currentOnScrimClick by rememberUpdatedState(onScrimClick)
    val currentModifier by rememberUpdatedState(modifier)

    val stablePaneContent = remember {
        movableContentOf<HingeSafeModalPaneMetrics> { activeMetrics ->
            CompositionLocalProvider(LocalHingeSafeModalPaneMetrics provides activeMetrics) {
                Box(
                    modifier = Modifier
                        .then(
                            if (activeMetrics.isConstrained || currentFillWindowWhenUnconstrained) {
                                Modifier.fillMaxSize()
                            } else {
                                Modifier
                            },
                        )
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
                    Box(
                        modifier = if (activeMetrics.isConstrained) currentModifier else Modifier,
                        contentAlignment = currentAlignment,
                    ) {
                        currentContent(activeMetrics)
                    }
                }
            }
        }
    }

    val measureHostContainerModifier = Modifier.onGloballyPositioned { coords ->
        val origin = coords.positionInWindow()
        val size = coords.size
        if (origin != measuredOriginInWindow) {
            measuredOriginInWindow = origin
        }
        if (size != measuredContainerSize) {
            measuredContainerSize = size
        }
    }

    if (!resolvedMetrics.isConstrained) {
        if (!fillWindowWhenUnconstrained) {
            Box(
                modifier = modifier.then(measureHostContainerModifier),
                contentAlignment = paneContentAlignment,
            ) {
                stablePaneContent(resolvedMetrics)
            }
        } else {
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .then(measureHostContainerModifier),
                contentAlignment = paneContentAlignment,
            ) {
                if (scrimColor != Color.Unspecified || onScrimClick != null) {
                    HingeSafeModalScrim(
                        scrimColor = scrimColor,
                        scrimTestTag = scrimTestTag,
                        onScrimClick = if (onScrimClick != null) {
                            { currentOnScrimClick?.invoke() }
                        } else {
                            null
                        },
                    )
                }
                stablePaneContent(resolvedMetrics)
            }
        }
        return
    }

    val safePanePx = resolvedMetrics.safePanePx
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(measureHostContainerModifier),
    ) {
        if (scrimColor != Color.Unspecified || onScrimClick != null) {
            HingeSafeModalScrim(
                scrimColor = scrimColor,
                scrimTestTag = scrimTestTag,
                onScrimClick = if (onScrimClick != null) {
                    { currentOnScrimClick?.invoke() }
                } else {
                    null
                },
            )
        }
        Layout(
            content = { stablePaneContent(resolvedMetrics) },
            modifier = Modifier.fillMaxSize(),
        ) { measurables, constraints ->
            val maxW = if (constraints.hasBoundedWidth) {
                constraints.maxWidth
            } else {
                (safePanePx.leftPx + safePanePx.widthPx).roundToInt().coerceAtLeast(0)
            }
            val rawPaneLeft = safePanePx.leftPx.roundToInt().coerceIn(0, maxW)
            val rawPaneWidth = safePanePx.widthPx.roundToInt().coerceIn(0, (maxW - rawPaneLeft).coerceAtLeast(0))
            val (paneLeft, paneWidth) = if (rawPaneWidth == 0 && maxW > 0) {
                0 to maxW
            } else {
                rawPaneLeft to rawPaneWidth
            }
            if (constraints.hasBoundedHeight) {
                val maxH = constraints.maxHeight
                val paneTop = safePanePx.topPx.roundToInt().coerceIn(0, maxH)
                val paneHeight = safePanePx.heightPx.roundToInt().coerceIn(0, (maxH - paneTop).coerceAtLeast(0))
                val placeable = measurables.first().measure(
                    Constraints.fixed(width = paneWidth, height = paneHeight),
                )
                layout(maxW, maxH) {
                    placeable.place(x = paneLeft, y = paneTop)
                }
            } else {
                val placeable = measurables.first().measure(
                    Constraints(
                        minWidth = paneWidth,
                        maxWidth = paneWidth,
                        minHeight = 0,
                        maxHeight = Constraints.Infinity,
                    ),
                )
                layout(maxW, placeable.height) {
                    placeable.place(x = paneLeft, y = 0)
                }
            }
        }
    }
}

@Composable
private fun HingeSafeModalScrim(
    scrimColor: Color,
    scrimTestTag: String?,
    onScrimClick: (() -> Unit)?,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(if (scrimColor != Color.Unspecified) Modifier.background(scrimColor) else Modifier)
            .then(
                if (onScrimClick != null) {
                    Modifier.pointerInput(Unit) {
                        // ui-audio-quiet: modal scrim tap delegates dismiss audio to hosting modal overlay
                        detectTapGestures {
                            onScrimClick()
                        }
                    }
                } else {
                    Modifier
                },
            )
            .then(scrimTestTag?.let { Modifier.testTag(it) } ?: Modifier),
    )
}
