package app.linkpoint.viewer.ui.components

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path

/**
 * Inset rim geometry for centered Compose `Stroke` borders so the full stroke width renders
 * strictly inside `[0, size.width] x [0, size.height]` without clipping or exterior bleed.
 */
data class LiquidGlassInsetRimGeometry(
    val topLeft: Offset,
    val size: Size,
    val cornerRadius: CornerRadius,
    val insetPx: Float,
)

/**
 * Resolves a safe half-stroke inset distance in pixels for [size], returning `0f` when
 * [insetPx] is non-positive/non-finite or when [size] is too small (`width <= insetPx * 2f`
 * or `height <= insetPx * 2f`) to inset without collapsing to zero or negative bounds.
 */
internal fun resolveSafeLiquidGlassRimInsetPx(
    size: Size,
    insetPx: Float,
): Float {
    if (!insetPx.isFinite() || insetPx <= 0f) return 0f
    if (!size.width.isFinite() || !size.height.isFinite()) return 0f
    val doubleInset = insetPx * 2f
    if (size.width <= doubleInset || size.height <= doubleInset) return 0f
    return insetPx
}

/**
 * Computes inset uniform-corner rim bounds for a centered stroke of [strokeWidthPx] inside [size].
 *
 * Shifts `topLeft` by `strokeWidthPx / 2f`, shrinks width and height by `strokeWidthPx`, and
 * shrinks corner radii by `strokeWidthPx / 2f` clamped to `>= 0f`. Falls back safely to un-inset
 * bounds when [size] cannot fit [strokeWidthPx] (`width <= strokeWidthPx` or `height <= strokeWidthPx`).
 */
fun computeLiquidGlassInsetRimGeometry(
    size: Size,
    cornerRadius: CornerRadius,
    strokeWidthPx: Float,
): LiquidGlassInsetRimGeometry {
    if (!strokeWidthPx.isFinite() || strokeWidthPx <= 0f) {
        return LiquidGlassInsetRimGeometry(
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = cornerRadius,
            insetPx = 0f,
        )
    }
    val halfStroke = resolveSafeLiquidGlassRimInsetPx(size = size, insetPx = strokeWidthPx / 2f)
    if (halfStroke <= 0f) {
        return LiquidGlassInsetRimGeometry(
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = cornerRadius,
            insetPx = 0f,
        )
    }
    return LiquidGlassInsetRimGeometry(
        topLeft = Offset(halfStroke, halfStroke),
        size = Size(
            width = size.width - strokeWidthPx,
            height = size.height - strokeWidthPx,
        ),
        cornerRadius = CornerRadius(
            x = (cornerRadius.x - halfStroke).coerceAtLeast(0f),
            y = (cornerRadius.y - halfStroke).coerceAtLeast(0f),
        ),
        insetPx = halfStroke,
    )
}

internal fun asymmetricRoundRectPath(
    size: Size,
    topLeftRadiusPx: Float,
    topRightRadiusPx: Float,
    bottomRightRadiusPx: Float,
    bottomLeftRadiusPx: Float,
    insetPx: Float = 0f,
): Path {
    val safeInsetPx = resolveSafeLiquidGlassRimInsetPx(size = size, insetPx = insetPx)
    val topLeftCorner = CornerRadius((topLeftRadiusPx - safeInsetPx).coerceAtLeast(0f))
    val topRightCorner = CornerRadius((topRightRadiusPx - safeInsetPx).coerceAtLeast(0f))
    val bottomRightCorner = CornerRadius((bottomRightRadiusPx - safeInsetPx).coerceAtLeast(0f))
    val bottomLeftCorner = CornerRadius((bottomLeftRadiusPx - safeInsetPx).coerceAtLeast(0f))
    return Path().apply {
        addRoundRect(
            RoundRect(
                left = safeInsetPx,
                top = safeInsetPx,
                right = (size.width - safeInsetPx).coerceAtLeast(safeInsetPx),
                bottom = (size.height - safeInsetPx).coerceAtLeast(safeInsetPx),
                topLeftCornerRadius = topLeftCorner,
                topRightCornerRadius = topRightCorner,
                bottomRightCornerRadius = bottomRightCorner,
                bottomLeftCornerRadius = bottomLeftCorner,
            ),
        )
    }
}

/**
 * Single-slot cache for an asymmetric rounded-rect [Path], keyed by [Size], all four physical
 * corner radii, and [insetPx].
 */
internal class AsymmetricPathCacheSlot {
    private var cachedSize: Size = Size.Unspecified
    private var cachedTopLeftRadiusPx: Float = Float.NaN
    private var cachedTopRightRadiusPx: Float = Float.NaN
    private var cachedBottomRightRadiusPx: Float = Float.NaN
    private var cachedBottomLeftRadiusPx: Float = Float.NaN
    private var cachedInsetPx: Float = Float.NaN
    private var cachedPath: Path? = null

    fun getOrCreate(
        size: Size,
        topLeftRadiusPx: Float,
        topRightRadiusPx: Float,
        bottomRightRadiusPx: Float,
        bottomLeftRadiusPx: Float,
        insetPx: Float,
    ): Path? {
        if (!hasAsymmetricCorners(topLeftRadiusPx, topRightRadiusPx, bottomRightRadiusPx, bottomLeftRadiusPx)) {
            return null
        }
        val safeInsetPx = resolveSafeLiquidGlassRimInsetPx(size = size, insetPx = insetPx)
        val existing = cachedPath
        if (existing != null &&
            cachedSize == size &&
            cachedTopLeftRadiusPx == topLeftRadiusPx &&
            cachedTopRightRadiusPx == topRightRadiusPx &&
            cachedBottomRightRadiusPx == bottomRightRadiusPx &&
            cachedBottomLeftRadiusPx == bottomLeftRadiusPx &&
            cachedInsetPx == safeInsetPx
        ) {
            return existing
        }
        return asymmetricRoundRectPath(
            size = size,
            topLeftRadiusPx = topLeftRadiusPx,
            topRightRadiusPx = topRightRadiusPx,
            bottomRightRadiusPx = bottomRightRadiusPx,
            bottomLeftRadiusPx = bottomLeftRadiusPx,
            insetPx = safeInsetPx,
        ).also {
            cachedPath = it
            cachedSize = size
            cachedTopLeftRadiusPx = topLeftRadiusPx
            cachedTopRightRadiusPx = topRightRadiusPx
            cachedBottomRightRadiusPx = bottomRightRadiusPx
            cachedBottomLeftRadiusPx = bottomLeftRadiusPx
            cachedInsetPx = safeInsetPx
        }
    }
}
