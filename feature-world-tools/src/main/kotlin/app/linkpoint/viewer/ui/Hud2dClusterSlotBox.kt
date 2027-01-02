package app.linkpoint.viewer.ui

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.ThemedDashedBorderSpec
import app.linkpoint.viewer.theme.resolveThemedCanvasStrokeWidth
import app.linkpoint.viewer.theme.resolveThemedDashedBorderSpec
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.audioCustomAccessibilityAction
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

val HUD_2D_DRAG_HANDLE_EXCLUSION_MAX_HEIGHT = 48.dp
val HUD_2D_EDGE_GESTURE_ZONE_WIDTH = 48.dp

fun computeHud2dDragExclusionRect(
    handleSize: IntSize,
    handleLeftPx: Float,
    viewportWidthPx: Float,
    edgeZoneWidthPx: Float,
    maxVerticalHeightPx: Float,
): Rect {
    if (
        handleSize.width <= 0 ||
        handleSize.height <= 0 ||
        !handleLeftPx.isFinite() ||
        !viewportWidthPx.isFinite() ||
        viewportWidthPx <= 0f ||
        !edgeZoneWidthPx.isFinite() ||
        edgeZoneWidthPx <= 0f ||
        !maxVerticalHeightPx.isFinite() ||
        maxVerticalHeightPx <= 0f
    ) {
        return Rect.Zero
    }
    val width = handleSize.width.toFloat()
    val height = handleSize.height.toFloat()
    val handleRightPx = handleLeftPx + width
    val touchesLeftEdge = handleLeftPx <= edgeZoneWidthPx && handleRightPx > 0f
    val touchesRightEdge = handleRightPx >= (viewportWidthPx - edgeZoneWidthPx) && handleLeftPx < viewportWidthPx
    if (!touchesLeftEdge && !touchesRightEdge) {
        return Rect.Zero
    }
    val clampedHeight = height.coerceAtMost(maxVerticalHeightPx)
    val centerY = height * 0.5f
    val halfHeight = clampedHeight * 0.5f
    val top = (centerY - halfHeight).coerceIn(0f, height)
    val bottom = (centerY + halfHeight).coerceIn(0f, height)
    if (bottom <= top) {
        return Rect.Zero
    }
    return Rect(left = 0f, top = top, right = width, bottom = bottom)
}

/**
 * Compact placeholder shown inside any of the ten 2D HUD clusters (the six primary clusters:
 * Top Essentials, Movement Pad, Action Cluster, Chat Bar, Minimap, and Performance & Lag; plus
 * the four promoted secondary overlays: Desktop Camera HUD, Macro Strip, Voice Captions, and
 * Hop Itinerary) only while 2D HUD layout edit mode is active and the underlying overlay is
 * currently hidden, so users can still drag and snap all eligible clusters onto the grid.
 */
@Composable
fun Hud2dClusterPlaceholder(
    clusterId: Hud2dClusterId,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(hud2dClusterLabelRes(clusterId))
    ThemedHudSurface(
        modifier = modifier.testTag("world_hud_2d_placeholder_${clusterId.key}"),
    ) {
        Text(
            text = stringResource(FeatureWorldToolsR.string.hud_layout_cluster_hidden_placeholder, label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
        )
    }
}

/**
 * Positions one of the ten 2D HUD clusters either at its default [BoxScope.align] slot (when no
 * custom position is stored and 2D edit mode is off) or at its safe-area clamped normalized grid
 * coordinates. During 2D edit mode, attaches a >= 48dp drag handle with live snap preview and
 * TalkBack nudge actions without intercepting normal touches when edit mode is inactive.
 */
@Composable
fun BoxScope.Hud2dClusterSlotBox(
    clusterId: Hud2dClusterId,
    editMode: Boolean,
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    layoutSettings: HudOverlayLayoutSettings,
    thumbstickPlacement: ThumbstickPlacement,
    protectedTopEndBounds: HudRect?,
    defaultAlignment: Alignment,
    modifier: Modifier = Modifier,
    defaultModeModifier: Modifier = Modifier,
    trailingDrawerClearanceDp: Dp = 0.dp,
    imeBottomInsetDp: Dp = 0.dp,
    sideToolbarStartClearanceDp: Dp = 0.dp,
    sideToolbarEndClearanceDp: Dp = 0.dp,
    resolvedBoundsOverride: HudRect? = null,
    resolvedSnappedPositionOverride: Hud2dClusterPosition? = null,
    dragPreviewContext: WorldHudSlotLayout.Hud2dDragPreviewContext? = null,
    suspendCustomPositions: Boolean = false,
    layoutOrientation: Hud2dLayoutOrientation = Hud2dLayoutOrientation.fromViewport(
        viewportWidthDp = viewportWidthDp.value,
        viewportHeightDp = viewportHeightDp.value,
    ),
    onContentSizeMeasured: ((widthDp: Float, heightDp: Float) -> Unit)? = null,
    onCommitPosition: (Hud2dClusterId, Hud2dClusterPosition) -> Unit,
    onResetClusterPosition: (Hud2dClusterId) -> Unit,
    onDragGuideChange: (Hud2dActiveDragGuide?) -> Unit,
    content: @Composable () -> Unit,
) {
    val customPosition = layoutSettings.clusterPositionFor(clusterId, layoutOrientation)
    val useGridPositioning = !suspendCustomPositions && (editMode || customPosition != null)
    val density = LocalDensity.current
    val latestOnContentSizeMeasured by rememberUpdatedState(onContentSizeMeasured)

    if (!useGridPositioning) {
        Box(
            modifier = Modifier
                .align(defaultAlignment)
                .widthIn(max = viewportWidthDp)
                .then(defaultModeModifier).then(modifier)
                .onSizeChanged { size ->
                    latestOnContentSizeMeasured?.invoke(
                        with(density) { size.width.toDp().value },
                        with(density) { size.height.toDp().value },
                    )
                }
                .testTag("world_hud_2d_cluster_${clusterId.key}"),
        ) {
            content()
        }
        return
    }

    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val outlineStyle = remember(layout, look) { resolveHud2dClusterOutlineStyle(layout, look) }
    val outlinePath = remember { Path() }
    var measuredWidthPx by remember(clusterId) { mutableIntStateOf(0) }
    var measuredHeightPx by remember(clusterId) { mutableIntStateOf(0) }

    val safeArea = rememberHud2dClusterSafeArea(
        viewportWidthDp = viewportWidthDp,
        viewportHeightDp = viewportHeightDp,
        layoutSettings = layoutSettings,
        trailingDrawerClearanceDp = trailingDrawerClearanceDp,
        imeBottomInsetDp = imeBottomInsetDp,
        sideToolbarStartClearanceDp = sideToolbarStartClearanceDp,
        sideToolbarEndClearanceDp = sideToolbarEndClearanceDp,
    )
    val effectivePos = customPosition ?: WorldHudSlotLayout.defaultClusterPosition(
        clusterId = clusterId,
        thumbstickPlacement = thumbstickPlacement,
    )
    val measuredWidthDp = with(density) { measuredWidthPx.toDp().value }.coerceAtLeast(48f)
    val measuredHeightDp = with(density) { measuredHeightPx.toDp().value }.coerceAtLeast(48f)
    val resolvedBounds = resolvedBoundsOverride ?: remember(
        effectivePos,
        measuredWidthDp,
        measuredHeightDp,
        safeArea,
        protectedTopEndBounds,
    ) {
        WorldHudSlotLayout.resolveClusterBounds(
            position = effectivePos,
            clusterWidthDp = measuredWidthDp,
            clusterHeightDp = measuredHeightDp,
            safeArea = safeArea,
            protectedTopEndBounds = protectedTopEndBounds,
        )
    }

    var isDragging by remember(clusterId) { mutableStateOf(false) }
    var dragOffsetXDp by remember(clusterId) { mutableFloatStateOf(resolvedBounds.left) }
    var dragOffsetYDp by remember(clusterId) { mutableFloatStateOf(resolvedBounds.top) }

    val latestResolvedBounds by rememberUpdatedState(resolvedBounds)
    val latestSafeArea by rememberUpdatedState(safeArea)
    val latestProtectedTopEndBounds by rememberUpdatedState(protectedTopEndBounds)
    val latestDragPreviewContext by rememberUpdatedState(dragPreviewContext)
    val latestLayoutSettings by rememberUpdatedState(layoutSettings)
    val latestWidthDp by rememberUpdatedState(measuredWidthDp)
    val latestHeightDp by rememberUpdatedState(measuredHeightDp)
    val latestOnCommit by rememberUpdatedState(onCommitPosition)
    val latestOnDragGuide by rememberUpdatedState(onDragGuideChange)

    val resolvedSnappedPos = resolvedSnappedPositionOverride ?: remember(
        resolvedBounds,
        measuredWidthDp,
        measuredHeightDp,
        safeArea,
        layoutSettings.snapToGrid,
        layoutSettings.gridColumns,
        layoutSettings.gridRows,
    ) {
        normalizedHud2dPosition(
            topLeftXDp = resolvedBounds.left,
            topLeftYDp = resolvedBounds.top,
            clusterWidthDp = resolvedBounds.width.takeIf { it > 0f } ?: measuredWidthDp,
            clusterHeightDp = resolvedBounds.height.takeIf { it > 0f } ?: measuredHeightDp,
            safeArea = safeArea,
            layoutSettings = layoutSettings,
        )
    }
    val latestResolvedSnappedPos by rememberUpdatedState(resolvedSnappedPos)

    val displayXDp = if (isDragging) {
        dragOffsetXDp.coerceIn(
            safeArea.left,
            (safeArea.right - measuredWidthDp).coerceAtLeast(safeArea.left),
        )
    } else {
        resolvedBounds.left
    }
    val displayYDp = if (isDragging) {
        dragOffsetYDp.coerceIn(
            safeArea.top,
            (safeArea.bottom - measuredHeightDp).coerceAtLeast(safeArea.top),
        )
    } else {
        resolvedBounds.top
    }

    val (editOutlineSpec, editOutlineStroke) = rememberHud2dEditOutline(look, cs, density, isDragging)
    val clusterLabel = stringResource(hud2dClusterLabelRes(clusterId))
    val (gridCol, gridRow) = resolvedSnappedPos.cellIndices(
        columns = layoutSettings.gridColumns,
        rows = layoutSettings.gridRows,
    )

    val actualContentWidthDp = if (measuredWidthPx > 0) {
        with(density) { measuredWidthPx.toDp().value }
    } else {
        resolvedBounds.width.coerceAtLeast(48f)
    }
    val clusterCenterXDp = displayXDp + actualContentWidthDp * 0.5f
    val safeAreaCenterXDp = safeArea.left + safeArea.width * 0.5f
    val isRightHalf = clusterCenterXDp > safeAreaCenterXDp
    // Solver coordinates are physical viewport coordinates, including in RTL locales.
    val handleAlignment = if (isRightHalf) AbsoluteAlignment.TopRight else AbsoluteAlignment.TopLeft
    val clusterRightDp = (displayXDp + actualContentWidthDp).coerceAtMost(safeArea.right)
    val maxHandleWidthDp = if (isRightHalf) {
        (clusterRightDp - safeArea.left).coerceAtMost(safeArea.width).coerceAtLeast(48f)
    } else {
        (safeArea.right - displayXDp).coerceAtMost(safeArea.width).coerceAtLeast(48f)
    }

    Box(
        modifier = Modifier
            .align(AbsoluteAlignment.TopLeft)
            .absoluteOffset {
                IntOffset(
                    x = (displayXDp * density.density).roundToInt(),
                    y = (displayYDp * density.density).roundToInt(),
                )
            }
            .testTag("world_hud_2d_cluster_${clusterId.key}"),
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = safeArea.width.coerceAtLeast(1f).dp)
                .heightIn(max = safeArea.height.coerceAtLeast(1f).dp)
                .then(modifier)
                .onSizeChanged { size ->
                    measuredWidthPx = size.width
                    measuredHeightPx = size.height
                    latestOnContentSizeMeasured?.invoke(
                        with(density) { size.width.toDp().value },
                        with(density) { size.height.toDp().value },
                    )
                }
                .then(
                    if (editMode) {
                        Modifier
                            .focusProperties {
                                canFocus = false
                                onEnter = { cancelFocusChange() }
                            }
                            .focusGroup()
                            .clearAndSetSemantics {
                                hideFromAccessibility()
                            }
                            .drawBehind {
                                drawHudOverlayFrame(
                                    cornerStyle = outlineStyle.cornerStyle,
                                    path = outlinePath,
                                    color = editOutlineSpec.color,
                                    topLeft = Offset.Zero,
                                    size = size,
                                    cornerSizePx = outlineStyle.outlineCornerDp.toPx(),
                                    stroke = editOutlineStroke,
                                    chamferMode = outlineStyle.chamferMode,
                                )
                            }
                    } else {
                        Modifier
                    },
                ),
        ) {
            content()
        }
        if (editMode) {
            fun resolveCandidatePreview(
                candidate: Hud2dClusterPosition,
            ): WorldHudSlotLayout.Hud2dDragPreviewResult = resolveHud2dSlotCandidatePreview(
                clusterId = clusterId,
                candidate = candidate,
                dragPreviewContext = latestDragPreviewContext,
                widthDp = latestWidthDp,
                heightDp = latestHeightDp,
                safeArea = latestSafeArea,
                protectedTopEndBounds = latestProtectedTopEndBounds,
                layoutSettings = latestLayoutSettings,
            )
            val handleCd = stringResource(FeatureWorldToolsR.string.hud_layout_edit_2d_handle_cd, clusterLabel, gridCol, gridRow)
            val dragSurfaceSemantics = Modifier.semantics { contentDescription = handleCd }
            val dragModifier = Modifier.pointerInput(clusterId, density) {
                fun previewInputs(candidate: Hud2dClusterPosition): Hud2dDragPreviewInputs = Hud2dDragPreviewInputs(
                    candidate = candidate,
                    context = latestDragPreviewContext,
                    widthDp = latestWidthDp,
                    heightDp = latestHeightDp,
                    safeArea = latestSafeArea,
                    protectedTopEndBounds = latestProtectedTopEndBounds,
                    snapToGrid = latestLayoutSettings.snapToGrid,
                    gridColumns = latestLayoutSettings.gridColumns,
                    gridRows = latestLayoutSettings.gridRows,
                )

                var lastInputs: Hud2dDragPreviewInputs? = null
                detectDragGestures(
                    onDragStart = {
                        isDragging = true
                        dragOffsetXDp = latestResolvedBounds.left
                        dragOffsetYDp = latestResolvedBounds.top
                        val candidate = normalizedHud2dPosition(
                            dragOffsetXDp,
                            dragOffsetYDp,
                            latestWidthDp,
                            latestHeightDp,
                            latestSafeArea,
                            latestLayoutSettings,
                        )
                        val preview = resolveCandidatePreview(candidate)
                        lastInputs = previewInputs(candidate)
                        latestOnDragGuide(
                            Hud2dActiveDragGuide(
                                clusterId = clusterId,
                                snappedPosition = preview.placement.snappedPosition,
                                clusterWidthDp = latestWidthDp,
                                clusterHeightDp = latestHeightDp,
                                previewBounds = preview.placement.bounds,
                                wasDeflected = preview.wasDeflected,
                                rawBounds = preview.rawBounds,
                            ),
                        )
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        val maxX = (latestSafeArea.right - latestWidthDp).coerceAtLeast(latestSafeArea.left)
                        val maxY = (latestSafeArea.bottom - latestHeightDp).coerceAtLeast(latestSafeArea.top)
                        dragOffsetXDp = (dragOffsetXDp + dragAmount.x / density.density)
                            .coerceIn(latestSafeArea.left, maxX)
                        dragOffsetYDp = (dragOffsetYDp + dragAmount.y / density.density)
                            .coerceIn(latestSafeArea.top, maxY)
                        val candidate = normalizedHud2dPosition(
                            dragOffsetXDp,
                            dragOffsetYDp,
                            latestWidthDp,
                            latestHeightDp,
                            latestSafeArea,
                            latestLayoutSettings,
                        )
                        val inputs = previewInputs(candidate)
                        if (inputs != lastInputs) {
                            val preview = resolveCandidatePreview(candidate)
                            lastInputs = inputs
                            latestOnDragGuide(
                                Hud2dActiveDragGuide(
                                    clusterId = clusterId,
                                    snappedPosition = preview.placement.snappedPosition,
                                    clusterWidthDp = latestWidthDp,
                                    clusterHeightDp = latestHeightDp,
                                    previewBounds = preview.placement.bounds,
                                    wasDeflected = preview.wasDeflected,
                                    rawBounds = preview.rawBounds,
                                ),
                            )
                        }
                    },
                    onDragEnd = {
                        val candidate = normalizedHud2dPosition(
                            dragOffsetXDp,
                            dragOffsetYDp,
                            latestWidthDp,
                            latestHeightDp,
                            latestSafeArea,
                            latestLayoutSettings,
                        )
                        // Obstacles and measured geometry can change even within the same grid cell.
                        val preview = resolveCandidatePreview(candidate)
                        lastInputs = null
                        isDragging = false
                        latestOnDragGuide(null)
                        latestOnCommit(clusterId, preview.placement.snappedPosition)
                    },
                    onDragCancel = {
                        lastInputs = null
                        isDragging = false
                        latestOnDragGuide(null)
                    },
                )
            }
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .then(dragSurfaceSemantics)
                    .consumeAllPointerEvents()
                    .then(dragModifier)
                    .testTag("world_hud_2d_drag_surface_${clusterId.key}"),
            )

            val nudgeLeftLabel = stringResource(FeatureWorldToolsR.string.hud_layout_edit_2d_nudge_left, clusterLabel)
            val nudgeRightLabel = stringResource(FeatureWorldToolsR.string.hud_layout_edit_2d_nudge_right, clusterLabel)
            val nudgeUpLabel = stringResource(FeatureWorldToolsR.string.hud_layout_edit_2d_nudge_up, clusterLabel)
            val nudgeDownLabel = stringResource(FeatureWorldToolsR.string.hud_layout_edit_2d_nudge_down, clusterLabel)
            val resetClusterLabel = stringResource(FeatureWorldToolsR.string.hud_layout_edit_2d_reset_cluster, clusterLabel)
            val context = LocalContext.current
            var nudgeAnnouncement by remember(clusterId) { mutableStateOf<String?>(null) }

            fun performDirectionalNudge(dxCells: Int, dyCells: Int) = dispatchHud2dDirectionalNudge(
                context = context,
                clusterId = clusterId,
                clusterLabel = clusterLabel,
                currentSnappedPosition = latestResolvedSnappedPos,
                dxCells = dxCells,
                dyCells = dyCells,
                clusterWidthDp = latestWidthDp,
                clusterHeightDp = latestHeightDp,
                viewportWidthDp = viewportWidthDp.value,
                viewportHeightDp = viewportHeightDp.value,
                safeArea = latestSafeArea,
                layoutSettings = layoutSettings,
                thumbstickPlacement = thumbstickPlacement,
                protectedTopEndBounds = latestProtectedTopEndBounds,
                dragPreviewContext = latestDragPreviewContext,
                onCommit = latestOnCommit,
                onAnnouncement = { nudgeAnnouncement = it },
            )

            nudgeAnnouncement?.let { announcement ->
                Box(
                    modifier = Modifier
                        .size(0.dp)
                        .linkpointPoliteStatus(announcement)
                        .testTag("world_hud_2d_nudge_status_${clusterId.key}"),
                )
            }

            val handleCustomActions = listOf(
                audioCustomAccessibilityAction(nudgeLeftLabel) {
                    performDirectionalNudge(dxCells = -1, dyCells = 0)
                    true
                },
                audioCustomAccessibilityAction(nudgeRightLabel) {
                    performDirectionalNudge(dxCells = 1, dyCells = 0)
                    true
                },
                audioCustomAccessibilityAction(nudgeUpLabel) {
                    performDirectionalNudge(dxCells = 0, dyCells = -1)
                    true
                },
                audioCustomAccessibilityAction(nudgeDownLabel) {
                    performDirectionalNudge(dxCells = 0, dyCells = 1)
                    true
                },
                audioCustomAccessibilityAction(resetClusterLabel) {
                    onResetClusterPosition(clusterId)
                    true
                },
            )

            val viewportWidthPx = with(density) { viewportWidthDp.toPx() }
            val edgeZoneWidthPx = with(density) { HUD_2D_EDGE_GESTURE_ZONE_WIDTH.toPx() }
            val maxHandleExclusionHeightPx = with(density) { HUD_2D_DRAG_HANDLE_EXCLUSION_MAX_HEIGHT.toPx() }
            Box(
                modifier = Modifier.matchParentSize(),
                contentAlignment = handleAlignment,
            ) {
                ThemedHudSurface(
                    accentColor = if (isDragging) cs.tertiary else cs.primary,
                    modifier = Modifier
                        .wrapContentSize(align = handleAlignment, unbounded = true)
                        .widthIn(min = 48.dp, max = maxHandleWidthDp.dp)
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .systemGestureExclusion { layoutCoordinates ->
                            computeHud2dDragExclusionRect(
                                handleSize = layoutCoordinates.size,
                                handleLeftPx = layoutCoordinates.positionInRoot().x,
                                viewportWidthPx = viewportWidthPx,
                                edgeZoneWidthPx = edgeZoneWidthPx,
                                maxVerticalHeightPx = maxHandleExclusionHeightPx,
                            )
                        }
                        .semantics(mergeDescendants = true) {
                            contentDescription = handleCd
                            customActions = handleCustomActions
                        }
                        .linkpointDpadCapture(
                            onCapturedKeyEvent = { event ->
                                if (event.type != KeyEventType.KeyDown) {
                                    false
                                } else {
                                    val nudgeDelta = when (event.key) {
                                        Key.DirectionLeft -> -1 to 0
                                        Key.DirectionRight -> 1 to 0
                                        Key.DirectionUp -> 0 to -1
                                        Key.DirectionDown -> 0 to 1
                                        else -> null
                                    }
                                    if (nudgeDelta != null) {
                                        performDirectionalNudge(
                                            dxCells = nudgeDelta.first,
                                            dyCells = nudgeDelta.second,
                                        )
                                        true
                                    } else {
                                        false
                                    }
                                }
                            },
                        )
                        .consumeAllPointerEvents()
                        .then(dragModifier)
                        .testTag("world_hud_2d_drag_handle_${clusterId.key}"),
                ) {
                    Row(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Layout.DragIndicator,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = clusterLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Text(
                            text = "$gridCol,$gridRow",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            softWrap = false,
                            modifier = Modifier.testTag("world_hud_2d_drag_handle_coords_${clusterId.key}"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberHud2dClusterSafeArea(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    layoutSettings: HudOverlayLayoutSettings,
    trailingDrawerClearanceDp: Dp,
    imeBottomInsetDp: Dp,
    sideToolbarStartClearanceDp: Dp,
    sideToolbarEndClearanceDp: Dp,
): HudRect {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return remember(
        viewportWidthDp,
        viewportHeightDp,
        layoutSettings,
        trailingDrawerClearanceDp,
        imeBottomInsetDp,
        sideToolbarStartClearanceDp,
        sideToolbarEndClearanceDp,
        isRtl,
    ) {
        WorldHudSlotLayout.compute2dSafeArea(
            viewportWidthDp = viewportWidthDp.value,
            viewportHeightDp = viewportHeightDp.value,
            layoutSettings = layoutSettings,
            trailingDrawerClearanceDp = trailingDrawerClearanceDp.value,
            imeBottomInsetDp = imeBottomInsetDp.value,
            sideToolbarStartClearanceDp = sideToolbarStartClearanceDp.value,
            sideToolbarEndClearanceDp = sideToolbarEndClearanceDp.value,
            isRtl = isRtl,
        )
    }
}

internal fun resolveHud2dEditOutlineSpec(
    look: ResolvedLook,
    colorScheme: androidx.compose.material3.ColorScheme,
    isDragging: Boolean,
): ThemedDashedBorderSpec {
    val outlineColor = if (isDragging) colorScheme.tertiary else colorScheme.primary.copy(alpha = 0.72f)
    return resolveThemedDashedBorderSpec(
        look = look,
        colorScheme = colorScheme,
        color = outlineColor,
        width = resolveThemedCanvasStrokeWidth(look, if (isDragging) 2.dp else 1.25.dp),
        dashLength = 5.dp,
        gapLength = 3.dp,
        enforceContrast = false,
    )
}

@Composable
private fun rememberHud2dEditOutline(
    look: ResolvedLook,
    cs: androidx.compose.material3.ColorScheme,
    density: Density,
    isDragging: Boolean,
): Pair<ThemedDashedBorderSpec, Stroke> {
    val spec = resolveHud2dEditOutlineSpec(
        look = look,
        colorScheme = cs,
        isDragging = isDragging,
    )
    val stroke = remember(density, spec) {
        with(density) {
            Stroke(
                width = spec.strokeWidth.toPx(),
                pathEffect = if (spec.dashed) {
                    PathEffect.dashPathEffect(
                        floatArrayOf(spec.dashLength.toPx(), spec.gapLength.toPx()),
                        0f,
                    )
                } else {
                    null
                },
            )
        }
    }
    return spec to stroke
}

private data class Hud2dDragPreviewInputs(
    val candidate: Hud2dClusterPosition,
    val context: WorldHudSlotLayout.Hud2dDragPreviewContext?,
    val widthDp: Float,
    val heightDp: Float,
    val safeArea: HudRect,
    val protectedTopEndBounds: HudRect?,
    val snapToGrid: Boolean,
    val gridColumns: Int,
    val gridRows: Int,
)

private fun normalizedHud2dPosition(
    topLeftXDp: Float,
    topLeftYDp: Float,
    clusterWidthDp: Float,
    clusterHeightDp: Float,
    safeArea: HudRect,
    layoutSettings: HudOverlayLayoutSettings,
): Hud2dClusterPosition = WorldHudSlotLayout.normalizedPositionFromOffset(
    topLeftXDp = topLeftXDp,
    topLeftYDp = topLeftYDp,
    clusterWidthDp = clusterWidthDp,
    clusterHeightDp = clusterHeightDp,
    safeArea = safeArea,
    snapToGrid = layoutSettings.snapToGrid,
    gridColumns = layoutSettings.gridColumns,
    gridRows = layoutSettings.gridRows,
)

private fun resolveHud2dSlotCandidatePreview(
    clusterId: Hud2dClusterId,
    candidate: Hud2dClusterPosition,
    dragPreviewContext: WorldHudSlotLayout.Hud2dDragPreviewContext?,
    widthDp: Float,
    heightDp: Float,
    safeArea: HudRect,
    protectedTopEndBounds: HudRect?,
    layoutSettings: HudOverlayLayoutSettings,
): WorldHudSlotLayout.Hud2dDragPreviewResult {
    if (dragPreviewContext != null) {
        return WorldHudSlotLayout.resolveDragPreview(
            clusterId = clusterId,
            candidatePosition = candidate,
            clusterWidthDp = widthDp,
            clusterHeightDp = heightDp,
            context = dragPreviewContext,
        )
    }
    val unprotectedRaw = WorldHudSlotLayout.resolveClusterBounds(
        position = candidate,
        clusterWidthDp = widthDp,
        clusterHeightDp = heightDp,
        safeArea = safeArea,
        protectedTopEndBounds = null,
    )
    val resolvedRect = WorldHudSlotLayout.resolveClusterBounds(
        position = candidate,
        clusterWidthDp = widthDp,
        clusterHeightDp = heightDp,
        safeArea = safeArea,
        protectedTopEndBounds = protectedTopEndBounds,
    )
    val resolvedSnapped = normalizedHud2dPosition(
        topLeftXDp = resolvedRect.left,
        topLeftYDp = resolvedRect.top,
        clusterWidthDp = resolvedRect.width,
        clusterHeightDp = resolvedRect.height,
        safeArea = safeArea,
        layoutSettings = layoutSettings,
    )
    val wasDeflected =
        kotlin.math.abs(resolvedRect.left - unprotectedRaw.left) > 0.5f ||
            kotlin.math.abs(resolvedRect.top - unprotectedRaw.top) > 0.5f
    return WorldHudSlotLayout.Hud2dDragPreviewResult(
        placement = WorldHudSlotLayout.Hud2dResolvedClusterPlacement(
            clusterId = clusterId,
            bounds = resolvedRect,
            snappedPosition = resolvedSnapped,
            isCustom = true,
        ),
        wasDeflected = wasDeflected,
        rawBounds = unprotectedRaw,
    )
}
