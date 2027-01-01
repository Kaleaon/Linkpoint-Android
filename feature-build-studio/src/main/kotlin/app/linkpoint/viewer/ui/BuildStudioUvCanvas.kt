package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.resolveThemedCanvasStrokeWidth
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToggleChip
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.audioCustomAccessibilityAction
import app.linkpoint.viewer.ui.components.edgeDragGestureExclusion
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.themedInteractiveState
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.viewportBoundedAspectRatio
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.drop
import java.util.UUID
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/**
 * TalkBack custom semantics actions and hardware keyboard / D-pad stepping helpers for
 * [BuildStudioUvCanvasCard], modeled on [TexturePreviewAccessibility].
 */
object BuildStudioUvCanvasAccessibility {
    data class UvCanvasSemanticsLabels(
        val panLeft: String,
        val panRight: String,
        val panUp: String,
        val panDown: String,
        val increaseRepeat: String,
        val decreaseRepeat: String,
        val rotateCw: String,
        val rotateCcw: String,
        val resetUv: String,
    )

    fun buildUvCanvasSemantics(
        enabled: Boolean,
        canvasDescription: String,
        canvasStateDescription: String,
        labels: UvCanvasSemanticsLabels,
        onStepOffset: (deltaU: Float, deltaV: Float) -> Unit,
        onStepRepeat: (delta: Float) -> Unit,
        onStepRotation: (deltaDeg: Float) -> Unit,
        onReset: () -> Unit,
        performUiAudio: (UiInteractionSound) -> Unit = {},
    ): SemanticsPropertyReceiver.() -> Unit = {
        contentDescription = canvasDescription
        stateDescription = canvasStateDescription
        if (enabled) {
            customActions = listOf(
                audioCustomAccessibilityAction(labels.panLeft, performUiAudio) {
                    onStepOffset(-BuildStudioTextureLogic.UV_OFFSET_STEP, 0f)
                    true
                },
                audioCustomAccessibilityAction(labels.panRight, performUiAudio) {
                    onStepOffset(BuildStudioTextureLogic.UV_OFFSET_STEP, 0f)
                    true
                },
                audioCustomAccessibilityAction(labels.panUp, performUiAudio) {
                    onStepOffset(0f, BuildStudioTextureLogic.UV_OFFSET_STEP)
                    true
                },
                audioCustomAccessibilityAction(labels.panDown, performUiAudio) {
                    onStepOffset(0f, -BuildStudioTextureLogic.UV_OFFSET_STEP)
                    true
                },
                audioCustomAccessibilityAction(labels.increaseRepeat, performUiAudio) {
                    onStepRepeat(BuildStudioTextureLogic.UV_REPEAT_STEP)
                    true
                },
                audioCustomAccessibilityAction(labels.decreaseRepeat, performUiAudio) {
                    onStepRepeat(-BuildStudioTextureLogic.UV_REPEAT_STEP)
                    true
                },
                audioCustomAccessibilityAction(labels.rotateCw, performUiAudio) {
                    onStepRotation(BuildStudioTextureLogic.UV_ROTATION_STEP_DEG)
                    true
                },
                audioCustomAccessibilityAction(labels.rotateCcw, performUiAudio) {
                    onStepRotation(-BuildStudioTextureLogic.UV_ROTATION_STEP_DEG)
                    true
                },
                audioCustomAccessibilityAction(labels.resetUv, performUiAudio) {
                    onReset()
                    true
                },
            )
        }
    }

    fun handleUvCanvasKeyEvent(
        key: Key,
        type: KeyEventType,
        enabled: Boolean,
        isCaptured: Boolean,
        onStepOffset: (deltaU: Float, deltaV: Float) -> Unit,
        onStepRepeat: (delta: Float) -> Unit,
        onStepRotation: (deltaDeg: Float) -> Unit,
        onReset: () -> Unit,
    ): Boolean {
        if (!enabled || type != KeyEventType.KeyDown) return false
        when (classifyKeypadZoomKey(key, type)) {
            KeypadZoomAction.ZOOM_IN -> {
                onStepRepeat(BuildStudioTextureLogic.UV_REPEAT_STEP)
                return true
            }

            KeypadZoomAction.ZOOM_OUT -> {
                onStepRepeat(-BuildStudioTextureLogic.UV_REPEAT_STEP)
                return true
            }

            null -> Unit
        }
        return when (key) {
            Key.DirectionLeft -> if (isCaptured) {
                onStepOffset(-BuildStudioTextureLogic.UV_OFFSET_STEP, 0f)
                true
            } else {
                false
            }

            Key.DirectionRight -> if (isCaptured) {
                onStepOffset(BuildStudioTextureLogic.UV_OFFSET_STEP, 0f)
                true
            } else {
                false
            }

            Key.DirectionUp -> if (isCaptured) {
                onStepOffset(0f, BuildStudioTextureLogic.UV_OFFSET_STEP)
                true
            } else {
                false
            }

            Key.DirectionDown -> if (isCaptured) {
                onStepOffset(0f, -BuildStudioTextureLogic.UV_OFFSET_STEP)
                true
            } else {
                false
            }

            Key.LeftBracket, Key.Q -> {
                onStepRotation(-BuildStudioTextureLogic.UV_ROTATION_STEP_DEG)
                true
            }

            Key.RightBracket, Key.E -> {
                onStepRotation(BuildStudioTextureLogic.UV_ROTATION_STEP_DEG)
                true
            }

            Key.Zero, Key.R -> {
                onReset()
                true
            }

            else -> false
        }
    }
}

/**
 * Interactive 2D touch UV canvas card with tiled/rotated texture preview, checkerboard UV wireframe
 * fallback, live tabular readout strip, filter chips (Live Preview, Lock Aspect, Snap 15°,
 * Snap 0.25), Reset UV action, TalkBack custom semantics actions, and D-pad/keyboard stepping.
 */
@Composable
fun BuildStudioUvCanvasCard(
    tagPrefix: String,
    textureId: UUID?,
    uvTransform: UvTransformState,
    enabled: Boolean,
    materialEnv: BuildMaterialEnvironment,
    onTransformChange: (UvTransformState) -> Unit,
    modifier: Modifier = Modifier,
    showLivePreviewToggle: Boolean = false,
    livePreviewEnabled: Boolean = false,
    onLivePreviewToggle: ((Boolean) -> Unit)? = null,
    onGestureActiveChange: (Boolean) -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    var lockAspect by remember(tagPrefix) { mutableStateOf(true) }
    var snapRotation15 by remember(tagPrefix) { mutableStateOf(false) }
    var snapRepeatQuarter by remember(tagPrefix) { mutableStateOf(false) }
    var canvasWidthPx by remember { mutableFloatStateOf(0f) }
    var isGestureActive by remember { mutableStateOf(false) }

    // Unsnapped accumulator during continuous touch gestures so snap chips click cleanly across steps.
    var rawTransform by remember { mutableStateOf(uvTransform) }
    var lastEmitted by remember { mutableStateOf(uvTransform) }
    LaunchedEffect(uvTransform, isGestureActive) {
        if (!isGestureActive && !transformsClose(uvTransform, lastEmitted)) {
            rawTransform = uvTransform
            lastEmitted = uvTransform
        }
    }

    // Bounded async preview bitmap with recycling on replacement, disposal, and memory trim events.
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    val replacePreviewBitmap: (Bitmap?) -> Unit = remember {
        { next ->
            val old = previewBitmap
            previewBitmap = next
            if (old != null && old !== next && !old.isRecycled) {
                old.recycle()
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            replacePreviewBitmap(null)
        }
    }
    LaunchedEffect(materialEnv.previewMemoryTrimEvents) {
        val trimFlow = materialEnv.previewMemoryTrimEvents ?: return@LaunchedEffect
        trimFlow.drop(1).collect {
            replacePreviewBitmap(null)
        }
    }
    val rlvaTextureViewLocked = when (materialEnv) {
        is BuildMaterialEnvironment.Live -> {
            val rlvaEnabled by materialEnv.host.rlvaEnabled.collectAsStateWithLifecycle()
            val rlvaRestrictions by materialEnv.host.session.rlvaRestrictions.collectAsStateWithLifecycle()
            remember(rlvaEnabled, rlvaRestrictions) {
                rlvaEnabled && !materialEnv.host.session.rlva.canViewTexture()
            }
        }

        is BuildMaterialEnvironment.Offline -> false
    }
    LaunchedEffect(textureId, materialEnv, rlvaTextureViewLocked) {
        replacePreviewBitmap(null)
        val id = textureId ?: return@LaunchedEffect
        if (rlvaTextureViewLocked && !LocalTextureRegistry.isLocalTextureId(id)) {
            return@LaunchedEffect
        }
        val loaded = try {
            materialEnv.loadPreviewTextureBitmap(
                textureId = id,
                maxDimensionPx = BuildStudioTextureLogic.DEFAULT_UV_PREVIEW_MAX_PX,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        replacePreviewBitmap(loaded)
    }

    val currentEnabled by rememberUpdatedState(enabled)
    val currentLockAspect by rememberUpdatedState(lockAspect)
    val currentSnapRot by rememberUpdatedState(snapRotation15)
    val currentSnapRep by rememberUpdatedState(snapRepeatQuarter)
    val currentOnTransformChange by rememberUpdatedState(onTransformChange)
    val currentOnGestureActiveChange by rememberUpdatedState(onGestureActiveChange)
    val currentUvTransform by rememberUpdatedState(uvTransform)

    val emitQuantized: (UvTransformState) -> Unit = remember {
        { nextRaw ->
            rawTransform = nextRaw
            val quantized = BuildStudioTextureLogic.quantizeUvTransform(
                state = nextRaw,
                snapRotation15 = currentSnapRot,
                snapRepeatQuarter = currentSnapRep,
            )
            lastEmitted = quantized
            currentOnTransformChange(quantized)
        }
    }

    val stepOffset: (Float, Float) -> Unit = { du, dv ->
        if (currentEnabled) {
            val next = BuildStudioTextureLogic.stepUvOffset(lastEmitted, du, dv)
            rawTransform = next
            lastEmitted = next
            currentOnTransformChange(next)
        }
    }
    val stepRepeat: (Float) -> Unit = { delta ->
        if (currentEnabled) {
            val next = BuildStudioTextureLogic.stepUvRepeat(
                current = lastEmitted,
                deltaU = delta,
                deltaV = delta,
                lockAspect = currentLockAspect,
                snapRepeatQuarter = currentSnapRep,
            )
            rawTransform = next
            lastEmitted = next
            currentOnTransformChange(next)
        }
    }
    val stepRotation: (Float) -> Unit = { deltaDeg ->
        if (currentEnabled) {
            val next = BuildStudioTextureLogic.stepUvRotation(
                current = lastEmitted,
                deltaDeg = deltaDeg,
                snapRotation15 = currentSnapRot,
            )
            rawTransform = next
            lastEmitted = next
            currentOnTransformChange(next)
        }
    }
    val resetUv: () -> Unit = {
        if (currentEnabled) {
            val next = BuildStudioTextureLogic.resetUvTransform()
            rawTransform = next
            lastEmitted = next
            currentOnTransformChange(next)
        }
    }

    val repUFormatted = LocaleFormatters.formatDecimal(uvTransform.repeatU, decimals = 2)
    val repVFormatted = LocaleFormatters.formatDecimal(uvTransform.repeatV, decimals = 2)
    val offUFormatted = formatSignedDecimal(uvTransform.offsetU)
    val offVFormatted = formatSignedDecimal(uvTransform.offsetV)
    val rotFormatted = LocaleFormatters.formatInteger(uvTransform.rotationDeg.roundToInt())
    val canvasStateDescription = stringResource(
        BuildStudioR.string.world_build_studio_uv_canvas_state,
        repUFormatted,
        repVFormatted,
        offUFormatted,
        offVFormatted,
        rotFormatted,
    )
    val canvasDescription = stringResource(BuildStudioR.string.world_build_studio_uv_canvas_cd)
    val semanticsLabels = BuildStudioUvCanvasAccessibility.UvCanvasSemanticsLabels(
        panLeft = stringResource(BuildStudioR.string.world_build_studio_uv_action_pan_left),
        panRight = stringResource(BuildStudioR.string.world_build_studio_uv_action_pan_right),
        panUp = stringResource(BuildStudioR.string.world_build_studio_uv_action_pan_up),
        panDown = stringResource(BuildStudioR.string.world_build_studio_uv_action_pan_down),
        increaseRepeat = stringResource(BuildStudioR.string.world_build_studio_uv_action_increase_repeat),
        decreaseRepeat = stringResource(BuildStudioR.string.world_build_studio_uv_action_decrease_repeat),
        rotateCw = stringResource(BuildStudioR.string.world_build_studio_uv_action_rotate_cw),
        rotateCcw = stringResource(BuildStudioR.string.world_build_studio_uv_action_rotate_ccw),
        resetUv = stringResource(BuildStudioR.string.world_build_studio_uv_action_reset),
    )
    val performUiAudio = rememberUiAudioPerformer()

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            containerColor = cs.surfaceContainerHigh,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("${tagPrefix}_uv_canvas_card"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(density.cardPadding),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                ThemedAdaptiveKeyValueRow(
                    labelWeight = 0.5f,
                    valueWeight = 0.5f,
                    rowVerticalAlignment = Alignment.CenterVertically,
                    stackWidthThreshold = 260.dp,
                    label = { labelModifier ->
                        Text(
                            text = stringResource(BuildStudioR.string.world_build_studio_uv_canvas_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = labelModifier,
                        )
                    },
                    value = { valueModifier ->
                        Text(
                            text = stringResource(
                                if (enabled) {
                                    BuildStudioR.string.world_build_studio_uv_canvas_gesture_hint
                                } else {
                                    BuildStudioR.string.world_build_studio_uv_canvas_readonly_hint
                                },
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = valueModifier,
                        )
                    },
                )

                val shaderMatrix = remember { Matrix() }
                val shaderPaint = remember {
                    Paint().apply {
                        isAntiAlias = true
                        isFilterBitmap = true
                    }
                }
                val activeBitmap = previewBitmap?.takeIf { !it.isRecycled }
                val activeShader = remember(activeBitmap) {
                    activeBitmap?.let { bmp ->
                        BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
                    }
                }

                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    containerColor = contentCs.surfaceContainerLowest,
                    shape = LocalLinkpointLook.current.cardShape,
                    allowRuleBorderRouting = false,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .viewportBoundedAspectRatio(
                            ratio = 1f,
                            compactHeightFraction = 0.50f,
                            minHeight = 140.dp,
                        ),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(LocalLinkpointLook.current.cardShape)
                            .edgeDragGestureExclusion(enabled = enabled)
                            .onSizeChanged { size ->
                                canvasWidthPx = size.width.toFloat().coerceAtLeast(1f)
                            }
                            .linkpointDpadCapture(
                                shape = MaterialTheme.shapes.medium,
                                baseStateDescription = canvasStateDescription,
                                onNavigationKeyEvent = { event ->
                                    BuildStudioUvCanvasAccessibility.handleUvCanvasKeyEvent(
                                        key = event.key,
                                        type = event.type,
                                        enabled = currentEnabled,
                                        isCaptured = false,
                                        onStepOffset = stepOffset,
                                        onStepRepeat = stepRepeat,
                                        onStepRotation = stepRotation,
                                        onReset = resetUv,
                                    )
                                },
                                onCapturedKeyEvent = { event ->
                                    BuildStudioUvCanvasAccessibility.handleUvCanvasKeyEvent(
                                        key = event.key,
                                        type = event.type,
                                        enabled = currentEnabled,
                                        isCaptured = true,
                                        onStepOffset = stepOffset,
                                        onStepRepeat = stepRepeat,
                                        onStepRotation = stepRotation,
                                        onReset = resetUv,
                                    )
                                },
                            )
                            .semantics(
                                properties = BuildStudioUvCanvasAccessibility.buildUvCanvasSemantics(
                                    enabled = enabled,
                                    canvasDescription = canvasDescription,
                                    canvasStateDescription = canvasStateDescription,
                                    labels = semanticsLabels,
                                    onStepOffset = stepOffset,
                                    onStepRepeat = stepRepeat,
                                    onStepRotation = stepRotation,
                                    onReset = resetUv,
                                    performUiAudio = performUiAudio,
                                ),
                            )
                            .pointerInput(enabled) {
                                if (!enabled) return@pointerInput
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        val anyPressed = event.changes.any { it.pressed }
                                        if (anyPressed != isGestureActive) {
                                            isGestureActive = anyPressed
                                            currentOnGestureActiveChange(anyPressed)
                                        }
                                    }
                                }
                            }
                            .pointerInput(enabled) {
                                if (!enabled) return@pointerInput
                                detectTransformGestures { _, pan, zoom, rotation ->
                                    val nextRaw = BuildStudioTextureLogic.applyUvTransformGesture(
                                        raw = rawTransform,
                                        panDeltaX = pan.x,
                                        panDeltaY = pan.y,
                                        canvasSizePx = canvasWidthPx.coerceAtLeast(size.width.toFloat()),
                                        zoomChange = zoom,
                                        rotationDeltaDeg = rotation,
                                        lockAspect = currentLockAspect,
                                    )
                                    emitQuantized(nextRaw)
                                }
                            }
                            .testTag("${tagPrefix}_uv_canvas"),
                    ) {
                        val checkerA = contentCs.surfaceContainerLowest
                        val checkerB = contentCs.surfaceContainerHigh
                        val scrimColor = contentCs.scrim.copy(alpha = 0.20f)
                        val primaryColor = contentCs.primary
                        val primarySoft = contentCs.primary.copy(alpha = 0.80f)
                        val gridLineColor = contentCs.primary.copy(alpha = 0.40f)
                        val ringColor = contentCs.primary.copy(alpha = 0.50f)
                        val centerBg = contentCs.hudOverlaySurface(look)
                        val localDensity = LocalDensity.current
                        val uvBoundaryStrokeWidth = resolveThemedCanvasStrokeWidth(
                            look = look,
                            baseWidth = 1.25.dp,
                        )
                        val uvGridStrokeWidth = resolveThemedCanvasStrokeWidth(
                            look = look,
                            baseWidth = 1.dp,
                        )
                        val uvCrosshairStrokeWidth = resolveThemedCanvasStrokeWidth(
                            look = look,
                            baseWidth = 1.5.dp,
                        )
                        val uvBoundaryStroke = remember(localDensity, uvBoundaryStrokeWidth) {
                            with(localDensity) { Stroke(width = uvBoundaryStrokeWidth.toPx()) }
                        }
                        val uvGridStrokePx = remember(localDensity, uvGridStrokeWidth) {
                            with(localDensity) { uvGridStrokeWidth.toPx() }
                        }
                        val uvRotationRingStroke = remember(localDensity, uvBoundaryStrokeWidth) {
                            with(localDensity) {
                                Stroke(
                                    width = uvBoundaryStrokeWidth.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)),
                                )
                            }
                        }
                        val uvCrosshairStroke = remember(localDensity, uvCrosshairStrokeWidth) {
                            with(localDensity) { Stroke(width = uvCrosshairStrokeWidth.toPx()) }
                        }

                        Canvas(modifier = Modifier.fillMaxSize()) {
                            // 1. Checkerboard backdrop
                            val cell = 14.dp.toPx()
                            val cols = (size.width / cell).toInt() + 1
                            val rows = (size.height / cell).toInt() + 1
                            for (r in 0 until rows) {
                                for (c in 0 until cols) {
                                    drawRect(
                                        color = if ((r + c) % 2 == 0) checkerA else checkerB,
                                        topLeft = Offset(c * cell, r * cell),
                                        size = Size(cell, cell),
                                    )
                                }
                            }

                            val bmp = activeBitmap
                            val shader = activeShader
                            if (bmp != null && shader != null && !bmp.isRecycled) {
                                // 2. Tiled & rotated face texture
                                val repU = BuildStudioTextureLogic.clampUvRepeat(uvTransform.repeatU)
                                val repV = BuildStudioTextureLogic.clampUvRepeat(uvTransform.repeatV)
                                val tileW = size.width / repU
                                val tileH = size.height / repV
                                val sx = tileW / bmp.width.coerceAtLeast(1).toFloat()
                                val sy = tileH / bmp.height.coerceAtLeast(1).toFloat()
                                shaderMatrix.reset()
                                shaderMatrix.setTranslate(-bmp.width / 2f, -bmp.height / 2f)
                                shaderMatrix.postScale(sx, sy)
                                shaderMatrix.postTranslate(
                                    uvTransform.offsetU * size.width,
                                    -uvTransform.offsetV * size.height,
                                )
                                shaderMatrix.postRotate(uvTransform.rotationDeg)
                                shaderMatrix.postTranslate(size.width / 2f, size.height / 2f)
                                shader.setLocalMatrix(shaderMatrix)
                                shaderPaint.shader = shader
                                drawIntoCanvas { canvas ->
                                    canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, shaderPaint)
                                }
                                drawRect(color = scrimColor)
                            } else {
                                // Offline / uncached fallback: orientation arrow rotated by uvTransform.rotationDeg
                                val center = Offset(size.width / 2f, size.height / 2f)
                                val arrowLen = size.minDimension * 0.24f
                                val rad = Math.toRadians((uvTransform.rotationDeg - 90f).toDouble())
                                val tip = Offset(
                                    x = center.x + (cos(rad) * arrowLen).toFloat(),
                                    y = center.y + (sin(rad) * arrowLen).toFloat(),
                                )
                                drawLine(
                                    color = primarySoft,
                                    start = center,
                                    end = tip,
                                    strokeWidth = 2.dp.toPx(),
                                    cap = StrokeCap.Round,
                                )
                                val headLen = 10.dp.toPx()
                                val leftRad = rad + Math.toRadians(150.0)
                                val rightRad = rad - Math.toRadians(150.0)
                                drawLine(
                                    color = primarySoft,
                                    start = tip,
                                    end = Offset(
                                        tip.x + (cos(leftRad) * headLen).toFloat(),
                                        tip.y + (sin(leftRad) * headLen).toFloat(),
                                    ),
                                    strokeWidth = 2.dp.toPx(),
                                    cap = StrokeCap.Round,
                                )
                                drawLine(
                                    color = primarySoft,
                                    start = tip,
                                    end = Offset(
                                        tip.x + (cos(rightRad) * headLen).toFloat(),
                                        tip.y + (sin(rightRad) * headLen).toFloat(),
                                    ),
                                    strokeWidth = 2.dp.toPx(),
                                    cap = StrokeCap.Round,
                                )
                            }

                            // 3. Cyan UV tile boundary & inner repeat grid lines
                            val inset = 20.dp.toPx()
                            val boxW = (size.width - inset * 2f).coerceAtLeast(1f)
                            val boxH = (size.height - inset * 2f).coerceAtLeast(1f)
                            drawRect(
                                color = primarySoft,
                                topLeft = Offset(inset, inset),
                                size = Size(boxW, boxH),
                                style = uvBoundaryStroke,
                            )

                            val subU = abs(uvTransform.repeatU).roundToInt().coerceIn(2, 8)
                            val subV = abs(uvTransform.repeatV).roundToInt().coerceIn(2, 8)
                            val gridStroke = uvGridStrokePx
                            for (i in 1 until subU) {
                                val x = inset + boxW * (i.toFloat() / subU.toFloat())
                                drawLine(
                                    color = gridLineColor,
                                    start = Offset(x, inset),
                                    end = Offset(x, inset + boxH),
                                    strokeWidth = gridStroke,
                                )
                            }
                            for (j in 1 until subV) {
                                val y = inset + boxH * (j.toFloat() / subV.toFloat())
                                drawLine(
                                    color = gridLineColor,
                                    start = Offset(inset, y),
                                    end = Offset(inset + boxW, y),
                                    strokeWidth = gridStroke,
                                )
                            }

                            // Corner ticks
                            val tick = 9.dp.toPx()
                            val tickStroke = 2.25.dp.toPx()
                            val left = inset
                            val top = inset
                            val right = inset + boxW
                            val bottom = inset + boxH
                            drawLine(primaryColor, Offset(left, top), Offset(left + tick, top), tickStroke)
                            drawLine(primaryColor, Offset(left, top), Offset(left, top + tick), tickStroke)
                            drawLine(primaryColor, Offset(right, top), Offset(right - tick, top), tickStroke)
                            drawLine(primaryColor, Offset(right, top), Offset(right, top + tick), tickStroke)
                            drawLine(primaryColor, Offset(left, bottom), Offset(left + tick, bottom), tickStroke)
                            drawLine(primaryColor, Offset(left, bottom), Offset(left, bottom - tick), tickStroke)
                            drawLine(primaryColor, Offset(right, bottom), Offset(right - tick, bottom), tickStroke)
                            drawLine(primaryColor, Offset(right, bottom), Offset(right, bottom - tick), tickStroke)

                            // 4. Dashed rotation ring + live rotation dot + center crosshair handle
                            val center = Offset(size.width / 2f, size.height / 2f)
                            val ringRadius = 38.dp.toPx()
                            drawCircle(
                                color = ringColor,
                                radius = ringRadius,
                                center = center,
                                style = uvRotationRingStroke,
                            )
                            val angleRad = Math.toRadians((uvTransform.rotationDeg - 90f).toDouble())
                            val dotCenter = Offset(
                                x = center.x + (cos(angleRad) * ringRadius).toFloat(),
                                y = center.y + (sin(angleRad) * ringRadius).toFloat(),
                            )
                            drawCircle(color = centerBg, radius = 6.dp.toPx(), center = dotCenter)
                            drawCircle(color = primaryColor, radius = 4.5.dp.toPx(), center = dotCenter)

                            val crosshairRadius = 15.dp.toPx()
                            drawCircle(color = centerBg, radius = crosshairRadius, center = center)
                            drawCircle(
                                color = primaryColor,
                                radius = crosshairRadius,
                                center = center,
                                style = uvCrosshairStroke,
                            )
                            val crossHalf = 6.dp.toPx()
                            drawLine(
                                color = primaryColor,
                                start = Offset(center.x - crossHalf, center.y),
                                end = Offset(center.x + crossHalf, center.y),
                                strokeWidth = uvCrosshairStroke.width,
                            )
                            drawLine(
                                color = primaryColor,
                                start = Offset(center.x, center.y - crossHalf),
                                end = Offset(center.x, center.y + crossHalf),
                                strokeWidth = uvCrosshairStroke.width,
                            )
                        }

                        if (activeBitmap == null) {
                            ThemedSurface(
                                role = ThemedSurfaceRole.TILE,
                                containerColor = contentCs.hudOverlaySurface(look),
                                allowRuleBorderRouting = false,
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(density.listSpacing)
                                    .testTag("${tagPrefix}_uv_canvas_fallback_badge"),
                            ) {
                                Text(
                                    text = stringResource(BuildStudioR.string.world_build_studio_uv_canvas_wireframe_label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = density.listSpacing, vertical = density.microSpacing),
                                )
                            }
                        }

                        if (!lockAspect && enabled) {
                            val uHandleDesc = stringResource(BuildStudioR.string.world_build_studio_uv_axis_u_handle_cd)
                            val vHandleDesc = stringResource(BuildStudioR.string.world_build_studio_uv_axis_v_handle_cd)
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .size(48.dp)
                                    .semantics { contentDescription = uHandleDesc }
                                    .pointerInput(enabled) {
                                        detectDragGestures(
                                            onDragStart = {
                                                isGestureActive = true
                                                currentOnGestureActiveChange(true)
                                            },
                                            onDragEnd = {
                                                isGestureActive = false
                                                currentOnGestureActiveChange(false)
                                            },
                                            onDragCancel = {
                                                isGestureActive = false
                                                currentOnGestureActiveChange(false)
                                            },
                                        ) { change, dragAmount ->
                                            change.consume()
                                            val nextRaw = BuildStudioTextureLogic.applyUvAxisDrag(
                                                raw = rawTransform,
                                                deltaPxU = dragAmount.x,
                                                deltaPxV = 0f,
                                                canvasSizePx = canvasWidthPx.coerceAtLeast(1f),
                                            )
                                            emitQuantized(nextRaw)
                                        }
                                    }
                                    .testTag("${tagPrefix}_uv_axis_u_handle"),
                            ) {
                                ThemedSurface(
                                    role = ThemedSurfaceRole.TILE,
                                    containerColor = contentCs.hudOverlaySurface(look),
                                    shape = look.badgeShape,
                                    borderColor = contentCs.primary,
                                    allowRuleBorderRouting = false,
                                    modifier = Modifier.size(16.dp),
                                ) {}
                            }
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .size(48.dp)
                                    .semantics { contentDescription = vHandleDesc }
                                    .pointerInput(enabled) {
                                        detectDragGestures(
                                            onDragStart = {
                                                isGestureActive = true
                                                currentOnGestureActiveChange(true)
                                            },
                                            onDragEnd = {
                                                isGestureActive = false
                                                currentOnGestureActiveChange(false)
                                            },
                                            onDragCancel = {
                                                isGestureActive = false
                                                currentOnGestureActiveChange(false)
                                            },
                                        ) { change, dragAmount ->
                                            change.consume()
                                            val nextRaw = BuildStudioTextureLogic.applyUvAxisDrag(
                                                raw = rawTransform,
                                                deltaPxU = 0f,
                                                deltaPxV = dragAmount.y,
                                                canvasSizePx = canvasWidthPx.coerceAtLeast(1f),
                                            )
                                            emitQuantized(nextRaw)
                                        }
                                    }
                                    .testTag("${tagPrefix}_uv_axis_v_handle"),
                            ) {
                                ThemedSurface(
                                    role = ThemedSurfaceRole.TILE,
                                    containerColor = contentCs.hudOverlaySurface(look),
                                    shape = look.badgeShape,
                                    borderColor = contentCs.primary,
                                    allowRuleBorderRouting = false,
                                    modifier = Modifier.size(16.dp),
                                ) {}
                            }
                        }
                    }
                }

                // Live tabular readout strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("${tagPrefix}_uv_readout_strip"),
                    horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                ) {
                    UvReadoutCell(
                        label = stringResource(BuildStudioR.string.world_build_studio_uv_readout_repeat),
                        value = stringResource(
                            BuildStudioR.string.world_build_studio_uv_readout_repeat_value,
                            repUFormatted,
                            repVFormatted,
                        ),
                        valueColor = contentCs.onSurface,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("${tagPrefix}_uv_readout_repeat"),
                    )
                    UvReadoutCell(
                        label = stringResource(BuildStudioR.string.world_build_studio_uv_readout_offset),
                        value = stringResource(
                            BuildStudioR.string.world_build_studio_uv_readout_offset_value,
                            offUFormatted,
                            offVFormatted,
                        ),
                        valueColor = contentCs.onSurface,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("${tagPrefix}_uv_readout_offset"),
                    )
                    UvReadoutCell(
                        label = stringResource(BuildStudioR.string.world_build_studio_uv_readout_rot),
                        value = stringResource(
                            BuildStudioR.string.world_build_studio_uv_readout_rot_value,
                            rotFormatted,
                        ),
                        valueColor = contentCs.primary,
                        modifier = Modifier
                            .weight(0.75f)
                            .testTag("${tagPrefix}_uv_readout_rot"),
                    )
                }
            }
        }

        // Interactive filter chips + Reset UV
        BuildStudioUvFilterChipsRow(
            tagPrefix = tagPrefix,
            enabled = enabled,
            showLivePreviewToggle = showLivePreviewToggle,
            livePreviewEnabled = livePreviewEnabled,
            onLivePreviewToggle = onLivePreviewToggle,
            lockAspect = lockAspect,
            onToggleLockAspect = { lockAspect = !lockAspect },
            snapRotation15 = snapRotation15,
            onToggleSnapRotation15 = {
                val next = !snapRotation15
                snapRotation15 = next
                if (next) {
                    val quantized = BuildStudioTextureLogic.quantizeUvTransform(
                        state = uvTransform,
                        snapRotation15 = true,
                        snapRepeatQuarter = snapRepeatQuarter,
                    )
                    rawTransform = quantized
                    lastEmitted = quantized
                    onTransformChange(quantized)
                }
            },
            snapRepeatQuarter = snapRepeatQuarter,
            onToggleSnapRepeatQuarter = {
                val next = !snapRepeatQuarter
                snapRepeatQuarter = next
                if (next) {
                    val quantized = BuildStudioTextureLogic.quantizeUvTransform(
                        state = uvTransform,
                        snapRotation15 = snapRotation15,
                        snapRepeatQuarter = true,
                    )
                    rawTransform = quantized
                    lastEmitted = quantized
                    onTransformChange(quantized)
                }
            },
            onResetUv = resetUv,
        )
    }
}

@Composable
private fun BuildStudioUvFilterChipsRow(
    tagPrefix: String,
    enabled: Boolean,
    showLivePreviewToggle: Boolean,
    livePreviewEnabled: Boolean,
    onLivePreviewToggle: ((Boolean) -> Unit)?,
    lockAspect: Boolean,
    onToggleLockAspect: () -> Unit,
    snapRotation15: Boolean,
    onToggleSnapRotation15: () -> Unit,
    snapRepeatQuarter: Boolean,
    onToggleSnapRepeatQuarter: () -> Unit,
    onResetUv: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        if (showLivePreviewToggle && onLivePreviewToggle != null) {
            ThemedToggleChip(
                checked = livePreviewEnabled && enabled,
                enabled = enabled,
                onClick = { onLivePreviewToggle(!livePreviewEnabled) },
                label = { Text(stringResource(BuildStudioR.string.world_build_studio_uv_chip_live_preview)) },
                modifier = Modifier.testTag("${tagPrefix}_uv_live_preview_chip"),
            )
        }
        ThemedToggleChip(
            checked = lockAspect,
            enabled = enabled,
            onClick = onToggleLockAspect,
            label = { Text(stringResource(BuildStudioR.string.world_build_studio_uv_chip_lock_aspect)) },
            modifier = Modifier.testTag("${tagPrefix}_uv_lock_aspect_chip"),
        )
        ThemedToggleChip(
            checked = snapRotation15,
            enabled = enabled,
            onClick = onToggleSnapRotation15,
            label = { Text(stringResource(BuildStudioR.string.world_build_studio_uv_chip_snap_rotation)) },
            modifier = Modifier.testTag("${tagPrefix}_uv_snap_rotation_chip"),
        )
        ThemedToggleChip(
            checked = snapRepeatQuarter,
            enabled = enabled,
            onClick = onToggleSnapRepeatQuarter,
            label = { Text(stringResource(BuildStudioR.string.world_build_studio_uv_chip_snap_quarter)) },
            modifier = Modifier.testTag("${tagPrefix}_uv_snap_repeat_chip"),
        )
        ThemedButton(
            onClick = onResetUv,
            enabled = enabled,
            variant = ThemedButtonVariant.TEXT,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("${tagPrefix}_uv_reset_button"),
        ) {
            Text(stringResource(BuildStudioR.string.world_build_studio_uv_reset))
        }
    }
}

@Composable
private fun UvReadoutCell(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        containerColor = cs.surfaceContainerLow,
        modifier = modifier.semantics(mergeDescendants = true) {},
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.listSpacing, vertical = density.microSpacing),
            verticalArrangement = Arrangement.spacedBy(density.microSpacing),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Medium,
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Collapsible container for Repeat U/V, Offset U/V, and Rotation numeric controls beneath the
 * interactive 2D Touch UV Canvas.
 */
@Composable
fun BuildStudioPreciseNumericControlsSection(
    tagPrefix: String,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val stateText = stringResource(
        if (expanded) {
            BuildStudioR.string.world_build_studio_uv_numeric_expanded
        } else {
            BuildStudioR.string.world_build_studio_uv_numeric_collapsed
        },
    )
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        val headerShape = LocalLinkpointLook.current.tileShape
        val headerInteractionSource = remember { MutableInteractionSource() }
        ThemedSurface(
            role = ThemedSurfaceRole.TILE,
            containerColor = cs.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(headerShape)
                    .themedInteractiveState(
                        interactionSource = headerInteractionSource,
                        shape = headerShape,
                    )
                    .audioClickable(
                        interactionSource = headerInteractionSource,
                        indication = LocalIndication.current,
                        role = Role.Button,
                        onClick = onToggleExpanded,
                    )
                    .semantics {
                        stateDescription = stateText
                    }
                    .padding(horizontal = density.cardPadding, vertical = density.listSpacing)
                    .testTag("${tagPrefix}_numeric_toggle"),
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_uv_numeric_controls_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = contentCs.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = if (expanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                    contentDescription = null,
                    tint = contentCs.onSurfaceVariant,
                )
            }
        }
        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("${tagPrefix}_numeric_content"),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                content = content,
            )
        }
    }
}

/**
 * Two-column Flip H / Flip V toggle chip row placed beneath Repeat U / Repeat V fields.
 * Active state reflects a negative repeat value on the corresponding axis.
 */
@Composable
fun BuildStudioUvFlipToggleRow(
    tagPrefix: String,
    isFlippedH: Boolean,
    isFlippedV: Boolean,
    enabled: Boolean,
    onFlipH: () -> Unit,
    onFlipV: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val flipHLabel = viewerStringResource("world_build_studio_flip_h", "Flip H")
    val flipVLabel = viewerStringResource("world_build_studio_flip_v", "Flip V")
    val flipHDesc = viewerStringResource("world_build_studio_flip_h_cd", "Flip texture horizontally")
    val flipVDesc = viewerStringResource("world_build_studio_flip_v_cd", "Flip texture vertically")
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        ThemedToggleChip(
            checked = isFlippedH,
            enabled = enabled,
            onClick = onFlipH,
            contentDescription = flipHDesc,
            leadingIcon = {
                Icon(
                    imageVector = LinkpointIcons.Action.SwapVertical,
                    contentDescription = null,
                    modifier = Modifier
                        .size(18.dp)
                        .rotate(90f),
                )
            },
            label = {
                Text(
                    text = flipHLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            modifier = Modifier
                .weight(1f)
                .testTag("${tagPrefix}_flip_h"),
        )
        ThemedToggleChip(
            checked = isFlippedV,
            enabled = enabled,
            onClick = onFlipV,
            contentDescription = flipVDesc,
            leadingIcon = {
                Icon(
                    imageVector = LinkpointIcons.Action.SwapVertical,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            label = {
                Text(
                    text = flipVLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            modifier = Modifier
                .weight(1f)
                .testTag("${tagPrefix}_flip_v"),
        )
    }
}

private fun formatSignedDecimal(value: Float): String {
    val formatted = LocaleFormatters.formatDecimal(value, decimals = 2)
    return if (value > 0.005f && !formatted.startsWith("+")) "+$formatted" else formatted
}

private fun transformsClose(a: UvTransformState, b: UvTransformState): Boolean = abs(a.repeatU - b.repeatU) < 0.005f &&
    abs(a.repeatV - b.repeatV) < 0.005f &&
    abs(a.offsetU - b.offsetU) < 0.005f &&
    abs(a.offsetV - b.offsetV) < 0.005f &&
    abs(a.rotationDeg - b.rotationDeg) < 0.25f
