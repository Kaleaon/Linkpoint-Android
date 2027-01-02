package app.linkpoint.viewer.ui.lens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.lens.NormalizedCropRect
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.viewportDualToneStrokeColors
import app.linkpoint.viewer.ui.HingeSafeOverlayVerticalAnchor
import app.linkpoint.viewer.ui.KeypadZoomAction
import app.linkpoint.viewer.ui.RegisterSoftKeys
import app.linkpoint.viewer.ui.SoftKeyAction
import app.linkpoint.viewer.ui.classifyKeypadZoomKey
import app.linkpoint.viewer.ui.components.AudioPredictiveBackHandler
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.PredictiveBackDefaults
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.accessibleOverlayPane
import app.linkpoint.viewer.ui.components.audioCustomAccessibilityAction
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.shouldDismissOverlayOnKeyEvent
import app.linkpoint.viewer.ui.viewportOverlayBottomSafeAreaPadding
import app.linkpoint.viewer.ui.viewportOverlayTopSafeAreaPadding
import kotlin.math.hypot
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

internal const val CROP_NUDGE_STEP: Float = 0.04f
internal const val CROP_RESIZE_STEP: Float = 0.04f
internal val CROP_CORNER_EXCLUSION_MAX_HALF_HEIGHT = 48.dp
private val CROP_OVERLAY_COMPACT_STACK_HEIGHT_THRESHOLD = 340.dp
private val CROP_OVERLAY_COMPACT_STACK_MAX_WIDTH = 360.dp
private val CROP_OVERLAY_COMPACT_STACK_LARGE_FONT_HEIGHT_THRESHOLD = 720.dp

internal enum class CropDragHandle {
    NONE,
    MOVE,
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT,
}

/**
 * Interactive full-viewport crop overlay displayed over a captured 3D viewport snapshot.
 *
 * Allows the resident to drag inside the frame to reposition it or drag any corner to resize,
 * adjust the frame with single-pointer buttons, keyboard shortcuts, or TalkBack custom actions,
 * and trigger an on-device OCR + QR scan on the framed region.
 */
@Composable
fun VisualLensCropOverlay(
    snapshotImage: ImageBitmap,
    cropRect: NormalizedCropRect,
    onCropChange: (NormalizedCropRect) -> Unit,
    onConfirmScan: () -> Unit,
    onRecapture: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    fallbackBannerText: String? = null,
    playCancelInteractionSound: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val cropStrokeColors = cs.viewportDualToneStrokeColors(
        strokeColor = cs.primary,
        look = look,
        extra = lp,
    )
    val cropTitle = stringResource(R.string.visual_lens_crop_title)
    val cropSurfaceDesc = stringResource(R.string.visual_lens_crop_surface_desc)
    val moveLeftLabel = stringResource(R.string.visual_lens_crop_action_move_left)
    val moveRightLabel = stringResource(R.string.visual_lens_crop_action_move_right)
    val moveUpLabel = stringResource(R.string.visual_lens_crop_action_move_up)
    val moveDownLabel = stringResource(R.string.visual_lens_crop_action_move_down)
    val expandLabel = stringResource(R.string.visual_lens_crop_action_expand)
    val shrinkLabel = stringResource(R.string.visual_lens_crop_action_shrink)
    val resetLabel = stringResource(R.string.visual_lens_crop_reset)
    val scanLabel = stringResource(R.string.visual_lens_crop_scan)

    val normCrop = cropRect.clamped()
    val maxCornerExclusionHalfHeightPx = with(LocalDensity.current) {
        CROP_CORNER_EXCLUSION_MAX_HALF_HEIGHT.toPx()
    }
    val cropStateDesc = stringResource(
        R.string.visual_lens_crop_state_desc,
        (normCrop.width * 100f).roundToInt(),
        (normCrop.height * 100f).roundToInt(),
        (normCrop.left * 100f).roundToInt(),
        (normCrop.top * 100f).roundToInt(),
    )

    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var activeHandle by remember { mutableStateOf(CropDragHandle.NONE) }
    var latestCrop by remember { mutableStateOf(cropRect) }
    latestCrop = cropRect

    val updateCrop: (NormalizedCropRect) -> Unit = { updated ->
        latestCrop = updated
        onCropChange(updated)
    }
    val performUiAudio = rememberUiAudioPerformer()
    val currentPerformUiAudio by rememberUpdatedState(performUiAudio)
    val currentPlayCancelInteractionSound by rememberUpdatedState(playCancelInteractionSound)
    val currentOnConfirmScan by rememberUpdatedState(onConfirmScan)
    val currentOnCancel by rememberUpdatedState(onCancel)
    fun cancelWithAudio(performUiAudio: (UiInteractionSound) -> Unit = currentPerformUiAudio) {
        if (currentPlayCancelInteractionSound) {
            performUiAudio(UiInteractionSound.DRAWER_CLOSE)
        }
        currentOnCancel()
    }
    val selectSoftKeyLabel = stringResource(FeatureWorldToolsR.string.shell_soft_key_select)
    val closeSoftKeyLabel = stringResource(FeatureWorldToolsR.string.shell_soft_key_close)
    RegisterSoftKeys(
        left = SoftKeyAction(
            label = scanLabel,
            onInvoke = { currentOnConfirmScan() },
        ),
        center = SoftKeyAction(
            label = selectSoftKeyLabel,
            legendOnly = true,
        ),
        right = SoftKeyAction(
            label = closeSoftKeyLabel,
            sound = if (playCancelInteractionSound) UiInteractionSound.DRAWER_CLOSE else null,
            allowDuringTextInput = true,
            onInvoke = { currentOnCancel() },
        ),
    )

    val motion = LocalLinkpointMotion.current
    val reducedMotion = rememberReducedMotionEnabled() || motion.isMotionCollapsed
    val previewState = rememberPredictiveBackPreviewState()

    AudioPredictiveBackHandler(
        sound = null,
        onProgress = { event ->
            previewState.onEvent(
                event = event,
                reducedMotion = reducedMotion,
            )
        },
        onCancel = {
            previewState.onCancelled(
                reducedMotion = reducedMotion,
                animationSpec = motion.settleSpec(),
            )
        },
        onCommit = {
            cancelWithAudio(performUiAudio = currentPerformUiAudio)
            previewState.onCompleted()
        },
    )

    val currentProgress = previewState.progress
    val currentEdge = previewState.swipeEdge

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                if (currentProgress > 0f && !reducedMotion) {
                    val transform = PredictiveBackDefaults.computeContentHostTransform(
                        progress = currentProgress,
                        swipeEdge = currentEdge,
                        widthPx = size.width,
                        reducedMotion = false,
                    )
                    translationX = transform.translationX
                    scaleX = transform.scale
                    scaleY = transform.scale
                    alpha = transform.alpha
                }
            }
            .background(cs.scrim)
            .accessibleOverlayPane(title = cropTitle)
            .onKeyEvent { event ->
                if (shouldDismissOverlayOnKeyEvent(event.key, event.type, canDismiss = true)) {
                    cancelWithAudio(performUiAudio = currentPerformUiAudio)
                    true
                } else {
                    false
                }
            }
            .testTag("visual_lens_crop_overlay"),
    ) {
        Image(
            bitmap = snapshotImage,
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize(),
        )

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { canvasSize = it }
                .systemGestureExclusion { layoutCoordinates ->
                    computeCropCornerExclusionRect(
                        cropRect = normCrop,
                        canvasSize = layoutCoordinates.size,
                        handle = CropDragHandle.TOP_LEFT,
                        maxVerticalHalfSpanPx = maxCornerExclusionHalfHeightPx,
                    )
                }
                .systemGestureExclusion { layoutCoordinates ->
                    computeCropCornerExclusionRect(
                        cropRect = normCrop,
                        canvasSize = layoutCoordinates.size,
                        handle = CropDragHandle.TOP_RIGHT,
                        maxVerticalHalfSpanPx = maxCornerExclusionHalfHeightPx,
                    )
                }
                .systemGestureExclusion { layoutCoordinates ->
                    computeCropCornerExclusionRect(
                        cropRect = normCrop,
                        canvasSize = layoutCoordinates.size,
                        handle = CropDragHandle.BOTTOM_LEFT,
                        maxVerticalHalfSpanPx = maxCornerExclusionHalfHeightPx,
                    )
                }
                .systemGestureExclusion { layoutCoordinates ->
                    computeCropCornerExclusionRect(
                        cropRect = normCrop,
                        canvasSize = layoutCoordinates.size,
                        handle = CropDragHandle.BOTTOM_RIGHT,
                        maxVerticalHalfSpanPx = maxCornerExclusionHalfHeightPx,
                    )
                }
                .linkpointDpadCapture(
                    shape = look.cardShape,
                    onNavigationKeyEvent = { event ->
                        if (shouldDismissOverlayOnKeyEvent(event.key, event.type, canDismiss = true)) {
                            onCancel()
                            return@linkpointDpadCapture true
                        }
                        if (event.type != KeyEventType.KeyDown) {
                            return@linkpointDpadCapture false
                        }
                        val zoomAction = classifyKeypadZoomKey(event.key, event.type)
                        val resized = when {
                            event.isShiftPressed && event.key == Key.DirectionLeft ->
                                resizeCropRect(latestCrop, deltaWidth = -CROP_RESIZE_STEP, deltaHeight = 0f)

                            event.isShiftPressed && event.key == Key.DirectionRight ->
                                resizeCropRect(latestCrop, deltaWidth = CROP_RESIZE_STEP, deltaHeight = 0f)

                            event.isShiftPressed && event.key == Key.DirectionUp ->
                                resizeCropRect(latestCrop, deltaWidth = 0f, deltaHeight = -CROP_RESIZE_STEP)

                            event.isShiftPressed && event.key == Key.DirectionDown ->
                                resizeCropRect(latestCrop, deltaWidth = 0f, deltaHeight = CROP_RESIZE_STEP)

                            zoomAction == KeypadZoomAction.ZOOM_IN ->
                                expandCropRect(latestCrop)

                            zoomAction == KeypadZoomAction.ZOOM_OUT ->
                                shrinkCropRect(latestCrop)

                            else -> return@linkpointDpadCapture false
                        }
                        updateCrop(resized)
                        true
                    },
                    onCapturedKeyEvent = { event ->
                        if (event.type != KeyEventType.KeyDown) return@linkpointDpadCapture false
                        val zoomAction = classifyKeypadZoomKey(event.key, event.type)
                        val updated = when {
                            event.isShiftPressed && event.key == Key.DirectionLeft ->
                                resizeCropRect(latestCrop, deltaWidth = -CROP_RESIZE_STEP, deltaHeight = 0f)

                            event.isShiftPressed && event.key == Key.DirectionRight ->
                                resizeCropRect(latestCrop, deltaWidth = CROP_RESIZE_STEP, deltaHeight = 0f)

                            event.isShiftPressed && event.key == Key.DirectionUp ->
                                resizeCropRect(latestCrop, deltaWidth = 0f, deltaHeight = -CROP_RESIZE_STEP)

                            event.isShiftPressed && event.key == Key.DirectionDown ->
                                resizeCropRect(latestCrop, deltaWidth = 0f, deltaHeight = CROP_RESIZE_STEP)

                            zoomAction == KeypadZoomAction.ZOOM_IN ->
                                expandCropRect(latestCrop)

                            zoomAction == KeypadZoomAction.ZOOM_OUT ->
                                shrinkCropRect(latestCrop)

                            event.key == Key.DirectionLeft ->
                                nudgeCropRect(latestCrop, dx = -CROP_NUDGE_STEP, dy = 0f)

                            event.key == Key.DirectionRight ->
                                nudgeCropRect(latestCrop, dx = CROP_NUDGE_STEP, dy = 0f)

                            event.key == Key.DirectionUp ->
                                nudgeCropRect(latestCrop, dx = 0f, dy = -CROP_NUDGE_STEP)

                            event.key == Key.DirectionDown ->
                                nudgeCropRect(latestCrop, dx = 0f, dy = CROP_NUDGE_STEP)

                            event.key == Key.Enter || event.key == Key.NumPadEnter || event.key == Key.DirectionCenter -> {
                                onConfirmScan()
                                return@linkpointDpadCapture true
                            }

                            else -> return@linkpointDpadCapture false
                        }
                        updateCrop(updated)
                        true
                    },
                )
                .semantics {
                    contentDescription = cropSurfaceDesc
                    stateDescription = cropStateDesc
                    customActions = listOf(
                        audioCustomAccessibilityAction(moveLeftLabel, performUiAudio) {
                            updateCrop(nudgeCropRect(latestCrop, dx = -CROP_NUDGE_STEP, dy = 0f))
                            true
                        },
                        audioCustomAccessibilityAction(moveRightLabel, performUiAudio) {
                            updateCrop(nudgeCropRect(latestCrop, dx = CROP_NUDGE_STEP, dy = 0f))
                            true
                        },
                        audioCustomAccessibilityAction(moveUpLabel, performUiAudio) {
                            updateCrop(nudgeCropRect(latestCrop, dx = 0f, dy = -CROP_NUDGE_STEP))
                            true
                        },
                        audioCustomAccessibilityAction(moveDownLabel, performUiAudio) {
                            updateCrop(nudgeCropRect(latestCrop, dx = 0f, dy = CROP_NUDGE_STEP))
                            true
                        },
                        audioCustomAccessibilityAction(expandLabel, performUiAudio) {
                            updateCrop(expandCropRect(latestCrop))
                            true
                        },
                        audioCustomAccessibilityAction(shrinkLabel, performUiAudio) {
                            updateCrop(shrinkCropRect(latestCrop))
                            true
                        },
                        audioCustomAccessibilityAction(resetLabel, performUiAudio) {
                            updateCrop(NormalizedCropRect.DEFAULT)
                            true
                        },
                        audioCustomAccessibilityAction(scanLabel, performUiAudio) {
                            onConfirmScan()
                            true
                        },
                    )
                }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { start ->
                            val w = canvasSize.width.toFloat().coerceAtLeast(1f)
                            val h = canvasSize.height.toFloat().coerceAtLeast(1f)
                            activeHandle = hitTestCropHandle(
                                touch = start,
                                crop = latestCrop,
                                width = w,
                                height = h,
                            )
                        },
                        onDragEnd = { activeHandle = CropDragHandle.NONE },
                        onDragCancel = { activeHandle = CropDragHandle.NONE },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val w = canvasSize.width.toFloat().coerceAtLeast(1f)
                            val h = canvasSize.height.toFloat().coerceAtLeast(1f)
                            val dx = dragAmount.x / w
                            val dy = dragAmount.y / h
                            val updated = applyCropDrag(
                                current = latestCrop,
                                handle = activeHandle,
                                dx = dx,
                                dy = dy,
                            )
                            updateCrop(updated)
                        },
                    )
                }
                .testTag("visual_lens_crop_canvas"),
        ) {
            val w = size.width
            val h = size.height
            val norm = cropRect.clamped()
            val leftPx = norm.left * w
            val topPx = norm.top * h
            val rightPx = norm.right * w
            val bottomPx = norm.bottom * h
            val scrimColor = cs.scrim.copy(alpha = 0.58f)

            // Dim outside the active crop frame (top, bottom, left, right bands).
            drawRect(color = scrimColor, topLeft = Offset.Zero, size = Size(w, topPx))
            drawRect(
                color = scrimColor,
                topLeft = Offset(0f, bottomPx),
                size = Size(w, (h - bottomPx).coerceAtLeast(0f)),
            )
            drawRect(
                color = scrimColor,
                topLeft = Offset(0f, topPx),
                size = Size(leftPx, (bottomPx - topPx).coerceAtLeast(0f)),
            )
            drawRect(
                color = scrimColor,
                topLeft = Offset(rightPx, topPx),
                size = Size((w - rightPx).coerceAtLeast(0f), (bottomPx - topPx).coerceAtLeast(0f)),
            )

            // Frame outline and corner reticles with luminance-opposing halo.
            val frameWidth = (rightPx - leftPx).coerceAtLeast(1f)
            val frameHeight = (bottomPx - topPx).coerceAtLeast(1f)
            val haloPadPx = 2.dp.toPx()
            val frameStrokePx = 2.5.dp.toPx()
            drawRect(
                color = cropStrokeColors.halo,
                topLeft = Offset(leftPx, topPx),
                size = Size(frameWidth, frameHeight),
                style = Stroke(width = frameStrokePx + haloPadPx),
            )
            drawRect(
                color = cropStrokeColors.stroke,
                topLeft = Offset(leftPx, topPx),
                size = Size(frameWidth, frameHeight),
                style = Stroke(width = frameStrokePx),
            )
            val cornerLen = 20.dp.toPx()
            val cornerStroke = 4.dp.toPx()
            val cornerHaloStroke = cornerStroke + haloPadPx
            val cornerHalo = cropStrokeColors.halo
            val accent = cropStrokeColors.stroke
            drawLine(cornerHalo, Offset(leftPx, topPx), Offset(leftPx + cornerLen, topPx), cornerHaloStroke, StrokeCap.Square)
            drawLine(cornerHalo, Offset(leftPx, topPx), Offset(leftPx, topPx + cornerLen), cornerHaloStroke, StrokeCap.Square)
            drawLine(cornerHalo, Offset(rightPx, topPx), Offset(rightPx - cornerLen, topPx), cornerHaloStroke, StrokeCap.Square)
            drawLine(cornerHalo, Offset(rightPx, topPx), Offset(rightPx, topPx + cornerLen), cornerHaloStroke, StrokeCap.Square)
            drawLine(cornerHalo, Offset(leftPx, bottomPx), Offset(leftPx + cornerLen, bottomPx), cornerHaloStroke, StrokeCap.Square)
            drawLine(cornerHalo, Offset(leftPx, bottomPx), Offset(leftPx, bottomPx - cornerLen), cornerHaloStroke, StrokeCap.Square)
            drawLine(cornerHalo, Offset(rightPx, bottomPx), Offset(rightPx - cornerLen, bottomPx), cornerHaloStroke, StrokeCap.Square)
            drawLine(cornerHalo, Offset(rightPx, bottomPx), Offset(rightPx, bottomPx - cornerLen), cornerHaloStroke, StrokeCap.Square)
            drawLine(accent, Offset(leftPx, topPx), Offset(leftPx + cornerLen, topPx), cornerStroke, StrokeCap.Square)
            drawLine(accent, Offset(leftPx, topPx), Offset(leftPx, topPx + cornerLen), cornerStroke, StrokeCap.Square)
            drawLine(accent, Offset(rightPx, topPx), Offset(rightPx - cornerLen, topPx), cornerStroke, StrokeCap.Square)
            drawLine(accent, Offset(rightPx, topPx), Offset(rightPx, topPx + cornerLen), cornerStroke, StrokeCap.Square)
            drawLine(accent, Offset(leftPx, bottomPx), Offset(leftPx + cornerLen, bottomPx), cornerStroke, StrokeCap.Square)
            drawLine(accent, Offset(leftPx, bottomPx), Offset(leftPx, bottomPx - cornerLen), cornerStroke, StrokeCap.Square)
            drawLine(accent, Offset(rightPx, bottomPx), Offset(rightPx - cornerLen, bottomPx), cornerStroke, StrokeCap.Square)
            drawLine(accent, Offset(rightPx, bottomPx), Offset(rightPx, bottomPx - cornerLen), cornerStroke, StrokeCap.Square)
        }

        // Top instructional header & bottom single-pointer adjustment and action bar.
        val density = look.densityTokens
        val headerCard: @Composable (Modifier) -> Unit = { surfaceModifier ->
            ThemedSurface(
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                shape = look.cardShape,
                containerColor = cs.hudOverlaySurface(look),
                modifier = surfaceModifier
                    .viewportOverlayTopSafeAreaPadding()
                    .padding(density.screenPadding)
                    .fillMaxWidth()
                    .testTag("visual_lens_crop_header"),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Column(
                    modifier = Modifier.padding(density.cardContentPadding),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
                ) {
                    ThemedSectionTitle(cropTitle)
                    Text(
                        text = fallbackBannerText ?: stringResource(R.string.visual_lens_crop_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = if (fallbackBannerText != null) {
                            Modifier
                                .linkpointPoliteStatus()
                                .testTag("visual_lens_crop_fallback_banner")
                        } else {
                            Modifier.testTag("visual_lens_crop_hint")
                        },
                    )
                }
            }
        }
        val actionBarCard: @Composable (Modifier) -> Unit = { surfaceModifier ->
            ThemedSurface(
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                shape = look.cardShape,
                containerColor = cs.hudOverlaySurface(look),
                modifier = surfaceModifier
                    .viewportOverlayBottomSafeAreaPadding()
                    .padding(density.screenPadding)
                    .fillMaxWidth()
                    .testTag("visual_lens_crop_action_bar"),
            ) {
                val frostedCs = MaterialTheme.colorScheme
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = density.cardPadding, vertical = density.rowVerticalPadding),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("visual_lens_crop_adjust_row"),
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        ThemedHudChip(
                            label = moveLeftLabel,
                            icon = LinkpointIcons.Nav.ChevronLeft,
                            onClick = { updateCrop(nudgeCropRect(latestCrop, dx = -CROP_NUDGE_STEP, dy = 0f)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("visual_lens_crop_move_left"),
                        )
                        ThemedHudChip(
                            label = moveRightLabel,
                            icon = LinkpointIcons.Nav.ChevronRight,
                            onClick = { updateCrop(nudgeCropRect(latestCrop, dx = CROP_NUDGE_STEP, dy = 0f)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("visual_lens_crop_move_right"),
                        )
                        ThemedHudChip(
                            label = moveUpLabel,
                            icon = LinkpointIcons.Nav.ChevronUp,
                            onClick = { updateCrop(nudgeCropRect(latestCrop, dx = 0f, dy = -CROP_NUDGE_STEP)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("visual_lens_crop_move_up"),
                        )
                        ThemedHudChip(
                            label = moveDownLabel,
                            icon = LinkpointIcons.Nav.ChevronDown,
                            onClick = { updateCrop(nudgeCropRect(latestCrop, dx = 0f, dy = CROP_NUDGE_STEP)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("visual_lens_crop_move_down"),
                        )
                        ThemedHudChip(
                            label = shrinkLabel,
                            icon = LinkpointIcons.Action.Decrease,
                            onClick = { updateCrop(shrinkCropRect(latestCrop)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("visual_lens_crop_shrink"),
                        )
                        ThemedHudChip(
                            label = expandLabel,
                            icon = LinkpointIcons.Action.Add,
                            onClick = { updateCrop(expandCropRect(latestCrop)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("visual_lens_crop_expand"),
                        )
                    }

                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("visual_lens_crop_actions_row"),
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        ThemedHudChip(
                            label = stringResource(R.string.visual_lens_crop_cancel),
                            icon = LinkpointIcons.Action.Close,
                            onClick = onCancel,
                            playInteractionSound = playCancelInteractionSound,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("visual_lens_crop_cancel"),
                        )
                        ThemedHudChip(
                            label = resetLabel,
                            icon = LinkpointIcons.Action.Restart,
                            onClick = { updateCrop(NormalizedCropRect.DEFAULT) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("visual_lens_crop_reset"),
                        )
                        ThemedHudChip(
                            label = stringResource(R.string.visual_lens_crop_recapture),
                            icon = LinkpointIcons.Media.CameraSnapshot,
                            onClick = onRecapture,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("visual_lens_crop_recapture"),
                        )
                        ThemedHudChip(
                            label = scanLabel,
                            icon = LinkpointIcons.Action.ScanDocument,
                            active = true,
                            accent = frostedCs.primary,
                            onClick = onConfirmScan,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("visual_lens_crop_scan"),
                        )
                    }
                }
            }
        }

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val fontScale = currentEffectiveFontScale()
            val useCompactStack = maxHeight < CROP_OVERLAY_COMPACT_STACK_HEIGHT_THRESHOLD ||
                (fontScale >= 1.5f && maxWidth <= CROP_OVERLAY_COMPACT_STACK_MAX_WIDTH) ||
                (fontScale >= 1.8f && maxHeight < CROP_OVERLAY_COMPACT_STACK_LARGE_FONT_HEIGHT_THRESHOLD)
            if (useCompactStack) {
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                    paneContentAlignment = Alignment.TopCenter,
                    paneTestTag = "visual_lens_crop_compact_hinge_pane",
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        headerCard(Modifier)
                        actionBarCard(Modifier)
                    }
                }
            } else {
                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.TOP,
                    paneContentAlignment = Alignment.TopCenter,
                    paneTestTag = "visual_lens_crop_top_hinge_pane",
                    modifier = Modifier.fillMaxSize(),
                ) {
                    headerCard(Modifier.align(Alignment.TopCenter))
                }

                HingeSafeOverlayFrame(
                    verticalAnchor = HingeSafeOverlayVerticalAnchor.BOTTOM,
                    paneContentAlignment = Alignment.BottomCenter,
                    paneTestTag = "visual_lens_crop_bottom_hinge_pane",
                    modifier = Modifier.fillMaxSize(),
                ) {
                    actionBarCard(Modifier.align(Alignment.BottomCenter))
                }
            }
        }
    }
}

internal fun nudgeCropRect(
    current: NormalizedCropRect,
    dx: Float,
    dy: Float,
): NormalizedCropRect = current.clamped().translated(dx, dy).clamped()

internal fun resizeCropRect(
    current: NormalizedCropRect,
    deltaWidth: Float,
    deltaHeight: Float,
): NormalizedCropRect {
    val norm = current.clamped()
    val centerX = (norm.left + norm.right) / 2f
    val centerY = (norm.top + norm.bottom) / 2f
    val newWidth = (norm.width + deltaWidth).coerceIn(NormalizedCropRect.MIN_SPAN, 1f)
    val newHeight = (norm.height + deltaHeight).coerceIn(NormalizedCropRect.MIN_SPAN, 1f)
    return NormalizedCropRect.centeredAround(
        centerX = centerX,
        centerY = centerY,
        boxWidth = newWidth,
        boxHeight = newHeight,
    )
}

internal fun expandCropRect(
    current: NormalizedCropRect,
    step: Float = CROP_RESIZE_STEP,
): NormalizedCropRect = resizeCropRect(
    current = current,
    deltaWidth = step * 2f,
    deltaHeight = step * 2f,
)

internal fun shrinkCropRect(
    current: NormalizedCropRect,
    step: Float = CROP_RESIZE_STEP,
): NormalizedCropRect = resizeCropRect(
    current = current,
    deltaWidth = -step * 2f,
    deltaHeight = -step * 2f,
)

internal fun computeCropCornerExclusionRect(
    cropRect: NormalizedCropRect,
    canvasSize: IntSize,
    handle: CropDragHandle,
    maxVerticalHalfSpanPx: Float,
): Rect {
    if (canvasSize.width <= 0 || canvasSize.height <= 0 || maxVerticalHalfSpanPx <= 0f) {
        return Rect.Zero
    }
    val width = canvasSize.width.toFloat()
    val height = canvasSize.height.toFloat()
    val norm = cropRect.clamped()
    val (cx, cy) = when (handle) {
        CropDragHandle.TOP_LEFT -> norm.left * width to norm.top * height
        CropDragHandle.TOP_RIGHT -> norm.right * width to norm.top * height
        CropDragHandle.BOTTOM_LEFT -> norm.left * width to norm.bottom * height
        CropDragHandle.BOTTOM_RIGHT -> norm.right * width to norm.bottom * height
        CropDragHandle.NONE, CropDragHandle.MOVE -> return Rect.Zero
    }
    val cornerThreshold = minOf(width, height) * 0.10f
    val halfWidth = cornerThreshold
    val halfHeight = minOf(cornerThreshold, maxVerticalHalfSpanPx)
    val left = (cx - halfWidth).coerceIn(0f, width)
    val top = (cy - halfHeight).coerceIn(0f, height)
    val right = (cx + halfWidth).coerceIn(0f, width)
    val bottom = (cy + halfHeight).coerceIn(0f, height)
    if (right <= left || bottom <= top) {
        return Rect.Zero
    }
    return Rect(left = left, top = top, right = right, bottom = bottom)
}

private fun hitTestCropHandle(
    touch: Offset,
    crop: NormalizedCropRect,
    width: Float,
    height: Float,
): CropDragHandle {
    val norm = crop.clamped()
    val left = norm.left * width
    val top = norm.top * height
    val right = norm.right * width
    val bottom = norm.bottom * height
    val cornerThreshold = minOf(width, height) * 0.10f

    if (hypot(touch.x - left, touch.y - top) <= cornerThreshold) return CropDragHandle.TOP_LEFT
    if (hypot(touch.x - right, touch.y - top) <= cornerThreshold) return CropDragHandle.TOP_RIGHT
    if (hypot(touch.x - left, touch.y - bottom) <= cornerThreshold) return CropDragHandle.BOTTOM_LEFT
    if (hypot(touch.x - right, touch.y - bottom) <= cornerThreshold) return CropDragHandle.BOTTOM_RIGHT
    return if (touch.x in left..right && touch.y in top..bottom) {
        CropDragHandle.MOVE
    } else {
        CropDragHandle.NONE
    }
}

private fun applyCropDrag(
    current: NormalizedCropRect,
    handle: CropDragHandle,
    dx: Float,
    dy: Float,
): NormalizedCropRect {
    val minSpan = NormalizedCropRect.MIN_SPAN
    return when (handle) {
        CropDragHandle.NONE -> current

        CropDragHandle.MOVE -> current.translated(dx, dy)

        CropDragHandle.TOP_LEFT -> NormalizedCropRect(
            left = (current.left + dx).coerceIn(0f, current.right - minSpan),
            top = (current.top + dy).coerceIn(0f, current.bottom - minSpan),
            right = current.right,
            bottom = current.bottom,
        )

        CropDragHandle.TOP_RIGHT -> NormalizedCropRect(
            left = current.left,
            top = (current.top + dy).coerceIn(0f, current.bottom - minSpan),
            right = (current.right + dx).coerceIn(current.left + minSpan, 1f),
            bottom = current.bottom,
        )

        CropDragHandle.BOTTOM_LEFT -> NormalizedCropRect(
            left = (current.left + dx).coerceIn(0f, current.right - minSpan),
            top = current.top,
            right = current.right,
            bottom = (current.bottom + dy).coerceIn(current.top + minSpan, 1f),
        )

        CropDragHandle.BOTTOM_RIGHT -> NormalizedCropRect(
            left = current.left,
            top = current.top,
            right = (current.right + dx).coerceIn(current.left + minSpan, 1f),
            bottom = (current.bottom + dy).coerceIn(current.top + minSpan, 1f),
        )
    }.clamped()
}
