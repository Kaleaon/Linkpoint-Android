package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.resolveThemedCanvasStrokeWidth
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.edgeDragGestureExclusion
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.viewportBoundedAspectRatio
import kotlin.math.roundToInt
import app.linkpoint.feature.buildstudio.R as BuildStudioR

private const val LOUPE_NUDGE_STEP = 0.03f
private const val LOUPE_ZOOM_FACTOR = 4f

/**
 * Full-frame touch-drag viewport color loupe dialog over a frozen `WorldSurfaceView` snapshot.
 *
 * Samples a 3x3 pixel average around the touch coordinate, renders a magnified loupe circle
 * offset above the finger, and commits the sampled sRGB color when the user releases a drag
 * or taps Apply. Recycles [snapshotBitmap] on close/cancel when [recycleOnDispose] is true.
 */
@Composable
fun ViewportColorLoupeDialog(
    snapshotBitmap: Bitmap,
    onColorSelected: (SampledSrgbColor) -> Unit,
    onDismiss: () -> Unit,
    recycleOnDispose: Boolean = true,
) {
    val density = LocalLinkpointLook.current.densityTokens

    DisposableEffect(snapshotBitmap, recycleOnDispose) {
        onDispose {
            if (recycleOnDispose && !snapshotBitmap.isRecycled) {
                snapshotBitmap.recycle()
            }
        }
    }

    val imageBitmap = remember(snapshotBitmap) { snapshotBitmap.asImageBitmap() }
    val bitmapAspect = remember(snapshotBitmap) {
        val w = snapshotBitmap.width.coerceAtLeast(1).toFloat()
        val h = snapshotBitmap.height.coerceAtLeast(1).toFloat()
        (w / h).coerceIn(0.45f, 2.2f)
    }

    var normX by remember(snapshotBitmap) { mutableFloatStateOf(0.5f) }
    var normY by remember(snapshotBitmap) { mutableFloatStateOf(0.5f) }
    var isDragging by remember(snapshotBitmap) { mutableStateOf(false) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var sampledColor by remember(snapshotBitmap) {
        mutableStateOf(BuildStudioColorSamplerLogic.sampleBitmap3x3Average(snapshotBitmap, 0.5f, 0.5f))
    }

    fun updateSampleAt(nextNormX: Float, nextNormY: Float) {
        val clampedX = nextNormX.coerceIn(0f, 1f)
        val clampedY = nextNormY.coerceIn(0f, 1f)
        normX = clampedX
        normY = clampedY
        sampledColor = BuildStudioColorSamplerLogic.sampleBitmap3x3Average(
            bitmap = snapshotBitmap,
            normX = clampedX,
            normY = clampedY,
        )
    }

    fun updateSampleFromOffset(offset: Offset) {
        val w = canvasSize.width.coerceAtLeast(1).toFloat()
        val h = canvasSize.height.coerceAtLeast(1).toFloat()
        updateSampleAt(offset.x / w, offset.y / h)
    }

    val surfaceDesc = stringResource(BuildStudioR.string.world_build_studio_viewport_loupe_surface_desc)
    val hexLabel = sampledColor.toHexString()
    val rgbLabel = stringResource(BuildStudioR.string.world_build_studio_rgb_channels, sampledColor.red8, sampledColor.green8, sampledColor.blue8)
    val stateDesc = stringResource(BuildStudioR.string.world_build_studio_eyedropper_live_readout_desc, hexLabel, sampledColor.red8, sampledColor.green8, sampledColor.blue8)

    ThemedDialog(
        title = stringResource(BuildStudioR.string.world_build_studio_viewport_loupe_title),
        subtitle = stringResource(BuildStudioR.string.world_build_studio_viewport_loupe_hint),
        onDismissRequest = onDismiss,
        maxWidth = 640.dp,
        maxHeight = 760.dp,
        widthFraction = 0.96f,
        applyReadingMeasure = false,
        scrollableBody = true,
        compactBodyHeaderReserve = 120.dp,
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("viewport_loupe_cancel_btn"),
            ) {
                Text(viewerStringResource("world_build_studio_close", "Close"))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = { onColorSelected(sampledColor) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("viewport_loupe_apply_btn"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Status.Confirm,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(BuildStudioR.string.world_build_studio_eyedropper_apply_color))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("viewport_color_loupe_dialog"),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            // Compact live color readout bar
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                containerColor = contentCs.surfaceContainerHigh,
                shape = LocalLinkpointLook.current.cardShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("viewport_loupe_readout_bar"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(density.cardPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.TILE,
                        containerColor = Color(sampledColor.r, sampledColor.g, sampledColor.b, 1f),
                        shape = LocalLinkpointLook.current.badgeShape,
                        borderColor = contentCs.outline,
                        allowRuleBorderRouting = false,
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("viewport_loupe_swatch_preview"),
                    ) {}
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = hexLabel,
                            style = MaterialTheme.typography.titleSmall,
                            color = contentCs.onSurface,
                            modifier = Modifier.testTag("viewport_loupe_hex_readout"),
                        )
                        Text(
                            text = rgbLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier.testTag("viewport_loupe_rgb_readout"),
                        )
                    }
                }
            }

            // Interactive frozen viewport frame with touch-drag magnified loupe
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                containerColor = contentCs.scrim,
                shape = LocalLinkpointLook.current.cardShape,
                allowRuleBorderRouting = false,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally).viewportBoundedAspectRatio(ratio = bitmapAspect, compactHeightFraction = 0.45f, minHeight = 120.dp),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    val look = LocalLinkpointLook.current
                    val localDensity = LocalDensity.current
                    val loupeStrokeWidth = resolveThemedCanvasStrokeWidth(
                        look = look,
                        baseWidth = 1.5.dp,
                    )
                    val loupeStroke = remember(localDensity, loupeStrokeWidth) {
                        with(localDensity) { Stroke(width = loupeStrokeWidth.toPx()) }
                    }
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .edgeDragGestureExclusion()
                            .onSizeChanged { canvasSize = it }
                            .linkpointDpadCapture(
                                baseStateDescription = stateDesc,
                                onCapturedKeyEvent = { event ->
                                    if (event.type != KeyEventType.KeyDown) return@linkpointDpadCapture false
                                    when (event.key) {
                                        Key.DirectionLeft -> {
                                            updateSampleAt(normX - LOUPE_NUDGE_STEP, normY)
                                            true
                                        }

                                        Key.DirectionRight -> {
                                            updateSampleAt(normX + LOUPE_NUDGE_STEP, normY)
                                            true
                                        }

                                        Key.DirectionUp -> {
                                            updateSampleAt(normX, normY - LOUPE_NUDGE_STEP)
                                            true
                                        }

                                        Key.DirectionDown -> {
                                            updateSampleAt(normX, normY + LOUPE_NUDGE_STEP)
                                            true
                                        }

                                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Spacebar -> {
                                            onColorSelected(sampledColor)
                                            true
                                        }

                                        else -> false
                                    }
                                },
                            )
                            .pointerInput(snapshotBitmap) {
                                // ui-audio-quiet: eyedropper loupe pixel color sample updates preview continuously
                                detectTapGestures { offset ->
                                    updateSampleFromOffset(offset)
                                }
                            }
                            .pointerInput(snapshotBitmap) {
                                detectDragGestures(
                                    onDragStart = { startOffset ->
                                        isDragging = true
                                        updateSampleFromOffset(startOffset)
                                    },
                                    onDragEnd = {
                                        isDragging = false
                                        onColorSelected(sampledColor)
                                    },
                                    onDragCancel = {
                                        isDragging = false
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        updateSampleFromOffset(change.position)
                                    },
                                )
                            }
                            .semantics {
                                contentDescription = surfaceDesc
                                stateDescription = stateDesc
                            }
                            .testTag("viewport_loupe_canvas"),
                    ) {
                        val dstW = size.width.roundToInt().coerceAtLeast(1)
                        val dstH = size.height.roundToInt().coerceAtLeast(1)
                        drawImage(
                            image = imageBitmap,
                            dstSize = IntSize(dstW, dstH),
                        )

                        val touchX = normX * size.width
                        val touchY = normY * size.height
                        val crosshairColor = contentCs.inverseOnSurface
                        val crosshairShadow = contentCs.scrim.copy(alpha = 0.65f)

                        // Touch point reticle
                        val reticleRadius = 10.dp.toPx()
                        drawCircle(
                            color = crosshairShadow,
                            radius = reticleRadius + 1.5.dp.toPx(),
                            center = Offset(touchX, touchY),
                            style = Stroke(width = 3.dp.toPx()),
                        )
                        drawCircle(
                            color = crosshairColor,
                            radius = reticleRadius,
                            center = Offset(touchX, touchY),
                            style = loupeStroke,
                        )

                        // Offset magnified loupe circle above the finger (flips below near top edge)
                        val loupeRadius = 46.dp.toPx()
                        val verticalOffset = 74.dp.toPx()
                        val preferredY = touchY - verticalOffset
                        val loupeCenterY = if (preferredY - loupeRadius >= 4.dp.toPx()) {
                            preferredY
                        } else {
                            (touchY + verticalOffset).coerceAtMost(size.height - loupeRadius - 4.dp.toPx())
                        }.coerceIn(loupeRadius + 4.dp.toPx(), (size.height - loupeRadius - 4.dp.toPx()).coerceAtLeast(loupeRadius))
                        val loupeCenterX = touchX.coerceIn(
                            loupeRadius + 4.dp.toPx(),
                            (size.width - loupeRadius - 4.dp.toPx()).coerceAtLeast(loupeRadius),
                        )
                        val loupeCenter = Offset(loupeCenterX, loupeCenterY)
                        val loupeRect = Rect(
                            left = loupeCenter.x - loupeRadius,
                            top = loupeCenter.y - loupeRadius,
                            right = loupeCenter.x + loupeRadius,
                            bottom = loupeCenter.y + loupeRadius,
                        )
                        val loupePath = Path().apply { addOval(loupeRect) }

                        val bmpW = imageBitmap.width.coerceAtLeast(1)
                        val bmpH = imageBitmap.height.coerceAtLeast(1)
                        val srcSpanW = ((loupeRadius * 2f / size.width.coerceAtLeast(1f)) * bmpW / LOUPE_ZOOM_FACTOR)
                            .roundToInt()
                            .coerceIn(5, bmpW)
                        val srcSpanH = ((loupeRadius * 2f / size.height.coerceAtLeast(1f)) * bmpH / LOUPE_ZOOM_FACTOR)
                            .roundToInt()
                            .coerceIn(5, bmpH)
                        val samplePxX = (normX * (bmpW - 1)).roundToInt()
                        val samplePxY = (normY * (bmpH - 1)).roundToInt()
                        val srcLeft = (samplePxX - srcSpanW / 2).coerceIn(0, (bmpW - srcSpanW).coerceAtLeast(0))
                        val srcTop = (samplePxY - srcSpanH / 2).coerceIn(0, (bmpH - srcSpanH).coerceAtLeast(0))

                        clipPath(loupePath) {
                            drawImage(
                                image = imageBitmap,
                                srcOffset = IntOffset(srcLeft, srcTop),
                                srcSize = IntSize(srcSpanW, srcSpanH),
                                dstOffset = IntOffset(loupeRect.left.roundToInt(), loupeRect.top.roundToInt()),
                                dstSize = IntSize(loupeRect.width.roundToInt().coerceAtLeast(1), loupeRect.height.roundToInt().coerceAtLeast(1)),
                                filterQuality = FilterQuality.None,
                            )
                            // Center pixel crosshair inside magnified loupe
                            val crossHalf = 8.dp.toPx()
                            drawLine(
                                color = crosshairShadow,
                                start = Offset(loupeCenter.x - crossHalf, loupeCenter.y),
                                end = Offset(loupeCenter.x + crossHalf, loupeCenter.y),
                                strokeWidth = 3.dp.toPx(),
                            )
                            drawLine(
                                color = crosshairShadow,
                                start = Offset(loupeCenter.x, loupeCenter.y - crossHalf),
                                end = Offset(loupeCenter.x, loupeCenter.y + crossHalf),
                                strokeWidth = 3.dp.toPx(),
                            )
                            drawLine(
                                color = crosshairColor,
                                start = Offset(loupeCenter.x - crossHalf, loupeCenter.y),
                                end = Offset(loupeCenter.x + crossHalf, loupeCenter.y),
                                strokeWidth = loupeStroke.width,
                            )
                            drawLine(
                                color = crosshairColor,
                                start = Offset(loupeCenter.x, loupeCenter.y - crossHalf),
                                end = Offset(loupeCenter.x, loupeCenter.y + crossHalf),
                                strokeWidth = loupeStroke.width,
                            )
                        }

                        // Colored swatch ring around loupe
                        val ringWidth = if (isDragging) 7.dp.toPx() else 5.dp.toPx()
                        drawCircle(
                            color = Color(sampledColor.r, sampledColor.g, sampledColor.b, 1f),
                            radius = loupeRadius,
                            center = loupeCenter,
                            style = Stroke(width = ringWidth),
                        )
                        drawCircle(
                            color = crosshairShadow,
                            radius = loupeRadius + ringWidth / 2f,
                            center = loupeCenter,
                            style = loupeStroke,
                        )
                    }
                }
            }
        }
    }
}
