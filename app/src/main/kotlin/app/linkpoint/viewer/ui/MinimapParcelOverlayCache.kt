package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.graphics.createBitmap
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.parcel.ParcelOverlayColors
import app.linkpoint.core.parcel.ParcelOverlayFlags
import app.linkpoint.core.parcel.ParcelOverlaySnapshot
import kotlin.math.roundToInt
import app.linkpoint.core.parcel.ParcelOverlayGrid as ParcelOverlayRenderGrid

internal data class ParcelOverlayCacheKey(
    val version: Int,
    val receivedChunkMask: Int,
    val showLandOwners: Boolean,
    val showPropertyLines: Boolean,
    val zoomScaleBucket: Int,
    val widthPx: Int,
    val heightPx: Int,
)

internal fun resolveParcelOverlayRenderDimensions(
    widthPx: Int,
    heightPx: Int,
    deviceTier: DeviceTier,
): IntSize? {
    if (widthPx <= 0 || heightPx <= 0) return null
    val maxDimensionPx = when (deviceTier) {
        DeviceTier.CONSTRAINED -> MinimapParcelOverlayCache.MAX_DIMENSION_CONSTRAINED_PX
        DeviceTier.STANDARD, DeviceTier.HIGH_END -> MinimapParcelOverlayCache.MAX_DIMENSION_STANDARD_PX
    }
    val maxInput = maxOf(widthPx, heightPx)
    if (maxInput <= maxDimensionPx) {
        return IntSize(widthPx, heightPx)
    }
    val scale = maxDimensionPx.toFloat() / maxInput.toFloat()
    return IntSize(
        width = (widthPx * scale).roundToInt().coerceAtLeast(1),
        height = (heightPx * scale).roundToInt().coerceAtLeast(1),
    )
}

internal class MinimapParcelOverlayCache {
    private val propertyLineColor = Color(ParcelOverlayColors.toArgb(ParcelOverlayColors.PROPERTY_LINE, alphaOverride = 0.92f))
    private val ownershipPalette = Array(6) { code ->
        Color(ParcelOverlayColors.toArgb(ParcelOverlayColors.ownershipRgba(code), alphaOverride = 0.36f))
    }
    private val drawScope = CanvasDrawScope()
    private var cachedKey: ParcelOverlayCacheKey? = null
    private var cachedAndroidBitmap: Bitmap? = null
    private var cachedBitmap: ImageBitmap? = null

    var renderCount: Int = 0
        private set

    internal val currentAndroidBitmap: Bitmap?
        get() = cachedAndroidBitmap

    fun getOrRender(
        snapshot: ParcelOverlaySnapshot,
        showLandOwners: Boolean,
        showPropertyLines: Boolean,
        zoomScale: Float,
        widthPx: Int,
        heightPx: Int,
        density: Density,
        layoutDirection: LayoutDirection,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        onGridRender: (() -> Unit)? = null,
    ): ImageBitmap? {
        val renderSize = resolveParcelOverlayRenderDimensions(
            widthPx = widthPx,
            heightPx = heightPx,
            deviceTier = deviceTier,
        ) ?: return null
        val renderWidthPx = renderSize.width
        val renderHeightPx = renderSize.height
        val safeScale = zoomScale.coerceAtLeast(0.5f)
        val key = ParcelOverlayCacheKey(
            version = snapshot.version,
            receivedChunkMask = snapshot.receivedChunkMask,
            showLandOwners = showLandOwners,
            showPropertyLines = showPropertyLines,
            zoomScaleBucket = (safeScale * 100f).roundToInt(),
            widthPx = renderWidthPx,
            heightPx = renderHeightPx,
        )
        val existingAndroid = cachedAndroidBitmap
        if (key == cachedKey && cachedBitmap != null && existingAndroid != null && !existingAndroid.isRecycled) {
            return cachedBitmap
        }
        val targetAndroid: Bitmap
        val targetImage: ImageBitmap
        if (
            existingAndroid != null &&
            !existingAndroid.isRecycled &&
            existingAndroid.isMutable &&
            existingAndroid.width == renderWidthPx &&
            existingAndroid.height == renderHeightPx
        ) {
            existingAndroid.eraseColor(android.graphics.Color.TRANSPARENT)
            targetAndroid = existingAndroid
            targetImage = cachedBitmap ?: existingAndroid.asImageBitmap()
        } else {
            if (existingAndroid != null && !existingAndroid.isRecycled) {
                existingAndroid.recycle()
            }
            targetAndroid = createBitmap(renderWidthPx, renderHeightPx)
            targetImage = targetAndroid.asImageBitmap()
        }
        val canvas = androidx.compose.ui.graphics.Canvas(targetImage)
        val w = renderWidthPx.toFloat()
        val h = renderHeightPx.toFloat()
        val gridSize = ParcelOverlayRenderGrid.GRID_SIZE
        val cellW = w / gridSize
        val cellH = h / gridSize
        val strokePx = (1.25f / safeScale).coerceIn(0.6f, 2.5f)
        drawScope.draw(
            density = density,
            layoutDirection = layoutDirection,
            canvas = canvas,
            size = Size(w, h),
        ) {
            for (cy in 0 until gridSize) {
                val top = (gridSize - 1 - cy) * cellH
                val bottom = top + cellH
                for (cx in 0 until gridSize) {
                    val cell = snapshot.cellAt(cx, cy)
                    val left = cx * cellW
                    if (showLandOwners && snapshot.receivedChunkMask != 0) {
                        val code = ParcelOverlayFlags.ownershipCode(cell)
                        if (code in ownershipPalette.indices) {
                            drawRect(
                                color = ownershipPalette[code],
                                topLeft = Offset(left, top),
                                size = Size(cellW, cellH),
                            )
                        }
                    }
                    if (showPropertyLines) {
                        if (ParcelOverlayFlags.hasWestLine(cell)) {
                            drawLine(
                                color = propertyLineColor,
                                start = Offset(left, top),
                                end = Offset(left, bottom),
                                strokeWidth = strokePx,
                            )
                        }
                        if (ParcelOverlayFlags.hasSouthLine(cell)) {
                            drawLine(
                                color = propertyLineColor,
                                start = Offset(left, bottom),
                                end = Offset(left + cellW, bottom),
                                strokeWidth = strokePx,
                            )
                        }
                    }
                }
            }
        }
        renderCount++
        onGridRender?.invoke()
        cachedKey = key
        cachedAndroidBitmap = targetAndroid
        cachedBitmap = targetImage
        return targetImage
    }

    fun clear() {
        val existing = cachedAndroidBitmap
        cachedKey = null
        cachedAndroidBitmap = null
        cachedBitmap = null
        if (existing != null && !existing.isRecycled) {
            existing.recycle()
        }
    }

    companion object {
        internal const val MAX_DIMENSION_CONSTRAINED_PX = 256
        internal const val MAX_DIMENSION_STANDARD_PX = 512
    }
}
