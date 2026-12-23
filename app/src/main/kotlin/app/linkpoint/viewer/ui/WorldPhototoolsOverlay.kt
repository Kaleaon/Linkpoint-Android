package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.DeviceTier
import app.linkpoint.viewer.world.CropRect
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.VideoResolution
import kotlin.math.roundToInt

internal fun computeCompositionOverlayCropRect(
    canvasWidth: Int,
    canvasHeight: Int,
    captureMode: PhototoolsCaptureMode,
    snapshotResolution: SnapshotResolution,
    customSnapshotSize: CustomSnapshotSize,
    videoResolution: VideoResolution,
    deviceTier: DeviceTier,
): CropRect {
    val (targetW, targetH) = if (captureMode == PhototoolsCaptureMode.VIDEO) {
        val clamped = VideoResolution.clampForTier(videoResolution, deviceTier)
        clamped.width to clamped.height
    } else {
        SnapshotCapture.computeTargetDimensions(
            srcWidth = canvasWidth,
            srcHeight = canvasHeight,
            resolution = snapshotResolution,
            deviceTier = deviceTier,
            customSize = customSnapshotSize,
        )
    }
    return SnapshotCapture.computeCenterCropRect(
        srcWidth = canvasWidth,
        srcHeight = canvasHeight,
        targetWidth = targetW,
        targetHeight = targetH,
    )
}

@Composable
internal fun PhototoolsCompositionOverlay(
    visible: Boolean,
    guideMode: CompositionGuideMode,
    showAspectFrameMask: Boolean,
    resolution: SnapshotResolution,
    customSnapshotSize: CustomSnapshotSize,
    deviceTier: DeviceTier,
    modifier: Modifier = Modifier,
    captureMode: PhototoolsCaptureMode = PhototoolsCaptureMode.PHOTO,
    videoResolution: VideoResolution = VideoResolution.HD_720P,
) {
    if (!visible || (guideMode == CompositionGuideMode.OFF && !showAspectFrameMask)) return
    val cs = MaterialTheme.colorScheme
    val scrimColor = cs.surface.copy(alpha = 0.60f)
    val haloColor = cs.scrim.copy(alpha = 0.58f)
    val lineColor = cs.onSurface.copy(alpha = 0.78f)
    val borderColor = cs.onSurface
    Canvas(
        modifier = modifier
            .fillMaxSize()
            .testTag("world_phototools_composition_overlay"),
    ) {
        val canvasW = size.width.roundToInt()
        val canvasH = size.height.roundToInt()
        if (canvasW <= 0 || canvasH <= 0) return@Canvas

        val crop = computeCompositionOverlayCropRect(
            canvasWidth = canvasW,
            canvasHeight = canvasH,
            captureMode = captureMode,
            snapshotResolution = resolution,
            customSnapshotSize = customSnapshotSize,
            videoResolution = videoResolution,
            deviceTier = deviceTier,
        )
        val frameLeft = crop.left.toFloat()
        val frameTop = crop.top.toFloat()
        val frameW = crop.width.toFloat()
        val frameH = crop.height.toFloat()
        val frameRight = frameLeft + frameW
        val frameBottom = frameTop + frameH

        if (showAspectFrameMask) {
            if (frameTop > 0f) {
                drawRect(
                    color = scrimColor,
                    topLeft = Offset.Zero,
                    size = Size(size.width, frameTop),
                )
            }
            if (frameBottom < size.height) {
                drawRect(
                    color = scrimColor,
                    topLeft = Offset(0f, frameBottom),
                    size = Size(size.width, size.height - frameBottom),
                )
            }
            if (frameLeft > 0f) {
                drawRect(
                    color = scrimColor,
                    topLeft = Offset(0f, frameTop),
                    size = Size(frameLeft, frameH),
                )
            }
            if (frameRight < size.width) {
                drawRect(
                    color = scrimColor,
                    topLeft = Offset(frameRight, frameTop),
                    size = Size(size.width - frameRight, frameH),
                )
            }
            drawRect(
                color = haloColor,
                topLeft = Offset(frameLeft, frameTop),
                size = Size(frameW, frameH),
                style = Stroke(width = 3.dp.toPx()),
            )
            drawRect(
                color = borderColor,
                topLeft = Offset(frameLeft, frameTop),
                size = Size(frameW, frameH),
                style = Stroke(width = 1.5.dp.toPx()),
            )
        }

        val haloWidth = 2.5.dp.toPx()
        val lineWidth = 1.dp.toPx()

        fun drawDualLine(start: Offset, end: Offset) {
            drawLine(color = haloColor, start = start, end = end, strokeWidth = haloWidth)
            drawLine(color = lineColor, start = start, end = end, strokeWidth = lineWidth)
        }

        when (guideMode) {
            CompositionGuideMode.OFF -> Unit

            CompositionGuideMode.RULE_OF_THIRDS -> {
                val fractions = floatArrayOf(1f / 3f, 2f / 3f)
                for (f in fractions) {
                    val x = frameLeft + frameW * f
                    drawDualLine(Offset(x, frameTop), Offset(x, frameBottom))
                    val y = frameTop + frameH * f
                    drawDualLine(Offset(frameLeft, y), Offset(frameRight, y))
                }
            }

            CompositionGuideMode.GOLDEN_RATIO -> {
                val fractions = floatArrayOf(0.381966f, 0.618034f)
                for (f in fractions) {
                    val x = frameLeft + frameW * f
                    drawDualLine(Offset(x, frameTop), Offset(x, frameBottom))
                    val y = frameTop + frameH * f
                    drawDualLine(Offset(frameLeft, y), Offset(frameRight, y))
                }
            }

            CompositionGuideMode.CENTER_CROSSHAIR -> {
                val cx = frameLeft + frameW * 0.5f
                val cy = frameTop + frameH * 0.5f
                drawDualLine(Offset(cx, frameTop), Offset(cx, frameBottom))
                drawDualLine(Offset(frameLeft, cy), Offset(frameRight, cy))
                val radius = 10.dp.toPx()
                drawCircle(
                    color = haloColor,
                    radius = radius,
                    center = Offset(cx, cy),
                    style = Stroke(width = haloWidth),
                )
                drawCircle(
                    color = lineColor,
                    radius = radius,
                    center = Offset(cx, cy),
                    style = Stroke(width = lineWidth),
                )
            }
        }
    }
}
