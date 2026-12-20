package app.linkpoint.viewer.ui.lens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.lens.NormalizedCropRect
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.linkpointFocusable
import kotlin.math.hypot

private enum class CropDragHandle {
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
 * then trigger an on-device OCR + QR scan on the framed region.
 */
@OptIn(ExperimentalLayoutApi::class)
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
    val look = LocalLinkpointLook.current
    val cropSurfaceDesc = stringResource(R.string.visual_lens_crop_surface_desc)
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var activeHandle by remember { mutableStateOf(CropDragHandle.NONE) }
    var latestCrop by remember { mutableStateOf(cropRect) }
    latestCrop = cropRect

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(cs.scrim)
            .testTag("visual_lens_crop_overlay"),
    ) {
        Image(
            bitmap = snapshotImage,
            contentDescription = cropSurfaceDesc,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize(),
        )

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { canvasSize = it }
                .semantics { contentDescription = cropSurfaceDesc }
                .linkpointFocusable(shape = look.cardShape)
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    val step = 0.04f
                    val delta = when (event.key) {
                        Key.DirectionLeft -> -step to 0f

                        Key.DirectionRight -> step to 0f

                        Key.DirectionUp -> 0f to -step

                        Key.DirectionDown -> 0f to step

                        Key.Enter, Key.NumPadEnter, Key.DirectionCenter -> {
                            onConfirmScan()
                            return@onKeyEvent true
                        }

                        else -> return@onKeyEvent false
                    }
                    val updated = applyCropDrag(
                        current = latestCrop,
                        handle = CropDragHandle.MOVE,
                        dx = delta.first,
                        dy = delta.second,
                    )
                    latestCrop = updated
                    onCropChange(updated)
                    true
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
                            latestCrop = updated
                            onCropChange(updated)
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

            // Frame outline and corner reticles.
            drawRect(
                color = cs.primary,
                topLeft = Offset(leftPx, topPx),
                size = Size((rightPx - leftPx).coerceAtLeast(1f), (bottomPx - topPx).coerceAtLeast(1f)),
                style = Stroke(width = 2.5.dp.toPx()),
            )
            val cornerLen = 20.dp.toPx()
            val cornerStroke = 4.dp.toPx()
            val accent = cs.primary
            drawLine(accent, Offset(leftPx, topPx), Offset(leftPx + cornerLen, topPx), cornerStroke)
            drawLine(accent, Offset(leftPx, topPx), Offset(leftPx, topPx + cornerLen), cornerStroke)
            drawLine(accent, Offset(rightPx, topPx), Offset(rightPx - cornerLen, topPx), cornerStroke)
            drawLine(accent, Offset(rightPx, topPx), Offset(rightPx, topPx + cornerLen), cornerStroke)
            drawLine(accent, Offset(leftPx, bottomPx), Offset(leftPx + cornerLen, bottomPx), cornerStroke)
            drawLine(accent, Offset(leftPx, bottomPx), Offset(leftPx, bottomPx - cornerLen), cornerStroke)
            drawLine(accent, Offset(rightPx, bottomPx), Offset(rightPx - cornerLen, bottomPx), cornerStroke)
            drawLine(accent, Offset(rightPx, bottomPx), Offset(rightPx, bottomPx - cornerLen), cornerStroke)
        }

        // Top instructional header.
        val density = look.densityTokens
        Surface(
            shape = look.cardShape,
            color = cs.surfaceContainerHigh.copy(alpha = 0.92f),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(density.screenPadding)
                .fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(density.cardContentPadding),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
            ) {
                ThemedSectionTitle(stringResource(R.string.visual_lens_crop_title))
                Text(
                    text = fallbackBannerText ?: stringResource(R.string.visual_lens_crop_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }

        // Bottom action bar.
        Surface(
            shape = look.cardShape,
            color = cs.surfaceContainerHigh.copy(alpha = 0.94f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(density.screenPadding)
                .fillMaxWidth(),
        ) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = density.cardPadding, vertical = density.rowVerticalPadding),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedHudChip(
                    label = stringResource(R.string.visual_lens_crop_cancel),
                    icon = Icons.Filled.Close,
                    onClick = onCancel,
                    playInteractionSound = playCancelInteractionSound,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("visual_lens_crop_cancel"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.visual_lens_crop_reset),
                    icon = Icons.Filled.RestartAlt,
                    onClick = { onCropChange(NormalizedCropRect.DEFAULT) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("visual_lens_crop_reset"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.visual_lens_crop_recapture),
                    icon = Icons.Filled.CameraAlt,
                    onClick = onRecapture,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("visual_lens_crop_recapture"),
                )
                ThemedHudChip(
                    label = stringResource(R.string.visual_lens_crop_scan),
                    icon = Icons.Filled.DocumentScanner,
                    active = true,
                    accent = cs.primary,
                    onClick = onConfirmScan,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("visual_lens_crop_scan"),
                )
            }
        }
    }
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
