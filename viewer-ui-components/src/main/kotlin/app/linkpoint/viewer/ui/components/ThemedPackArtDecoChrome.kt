package app.linkpoint.viewer.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.MAX_PALETTE_SHIMMER_SPEED
import app.linkpoint.viewer.theme.MIN_PALETTE_SHIMMER_SPEED
import app.linkpoint.viewer.theme.MetallicEffect
import app.linkpoint.viewer.theme.ShimmerEffect
import kotlin.math.roundToInt

/**
 * Resolves the specular shimmer sweep phase (`0f..1f`) for Art Deco metallic chrome.
 *
 * Returns a static `0f` [State] without allocating an infinite transition whenever shimmer is
 * disabled, the surface is unfocused, reduced motion is active, high contrast is active, or
 * [LocalDecorativeMotionAllowed] is `false`.
 */
@Composable
internal fun rememberArtDecoShimmerPhase(
    style: ArtDecoMetallicStyle,
    isFocused: Boolean = true,
): State<Float> {
    val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
    val highContrast = rememberHighContrastEnabled()
    val shouldAnimate = style.shimmerEnabled &&
        isFocused &&
        !highContrast &&
        AccessibleControlsDefaults.shouldRunDecorativeAnimation(
            requested = true,
            reducedMotion = reducedMotion,
            decorativeMotionAllowed = LocalDecorativeMotionAllowed.current,
        )
    if (!shouldAnimate) {
        return remember { mutableFloatStateOf(0f) }
    }
    val durationMillis = (style.shimmerSpeed.coerceIn(MIN_PALETTE_SHIMMER_SPEED, MAX_PALETTE_SHIMMER_SPEED) * 1000f)
        .roundToInt()
        .coerceAtLeast(500)
    val transition = rememberInfiniteTransition(label = "art_deco_shimmer")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = durationMillis,
                easing = LinearEasing,
            ),
            repeatMode = RepeatMode.Restart,
        ),
        label = "art_deco_shimmer_phase",
    )
}

/**
 * Resolves a separate [ArtDecoMetallicStyle] calibrated against [topSurfaceBackground] (composited
 * over [surfaceBackground] when translucent) whenever the effective top surface differs from
 * [surfaceBackground], or returns `null` when single-surface calibration suffices.
 */
fun resolveArtDecoSteppedFrameTopStyle(
    metallic: MetallicEffect?,
    fallbackAccent: Color,
    reducedMotion: Boolean,
    highContrast: Boolean,
    isFocused: Boolean,
    surfaceBackground: Color,
    topSurfaceBackground: Color?,
    shimmer: ShimmerEffect? = null,
): ArtDecoMetallicStyle? {
    val specifiedTop = topSurfaceBackground?.takeIf { it != Color.Unspecified } ?: return null
    val specifiedBody = surfaceBackground.takeIf { it != Color.Unspecified }
    val effectiveTop = if (specifiedBody != null) {
        specifiedTop.compositeOver(specifiedBody)
    } else {
        specifiedTop
    }
    if (effectiveTop == specifiedBody) return null
    return resolveArtDecoMetallicStyle(
        metallic = metallic,
        fallbackAccent = fallbackAccent,
        reducedMotion = reducedMotion,
        highContrast = highContrast,
        isFocused = isFocused,
        surfaceBackground = effectiveTop,
        shimmer = shimmer,
    )
}

/**
 * Draws a thin (1-2 dp) Art Deco geometric stepped corner frame with metallic gold hairline
 * highlights around a surface without intruding into content or touch targets.
 *
 * When [topStyle] is non-null and differs from [style], the top outer perimeter, the two top
 * stepped corners, and the vertical side segments within [topZoneHeight] are painted with
 * [topStyle], while the bottom perimeter, bottom stepped corners, and lower vertical side
 * segments use [style].
 */
fun Modifier.artDecoSteppedFrame(
    style: ArtDecoMetallicStyle,
    outerStrokeWidth: Dp = 1.dp,
    bracketStrokeWidth: Dp = 1.5.dp,
    stepOuterLength: Dp = 10.dp,
    stepInnerLength: Dp = 5.dp,
    stepInset: Dp = 3.dp,
    drawOuterPerimeter: Boolean = true,
    topStyle: ArtDecoMetallicStyle? = null,
    topZoneHeight: Dp = 0.dp,
    shimmerPhase: () -> Float = { 0f },
): Modifier = drawWithContent {
    drawContent()
    val phase = if (style.shimmerEnabled || topStyle?.shimmerEnabled == true) shimmerPhase() else 0f
    drawArtDecoSteppedFrame(
        style = style,
        outerStrokeWidth = outerStrokeWidth,
        bracketStrokeWidth = bracketStrokeWidth,
        stepOuterLength = stepOuterLength,
        stepInnerLength = stepInnerLength,
        stepInset = stepInset,
        drawOuterPerimeter = drawOuterPerimeter,
        topStyle = topStyle,
        topZoneHeight = topZoneHeight,
        shimmerPhase = phase,
    )
}

/**
 * Theme-aware convenience overload for [artDecoSteppedFrame] reading [LocalLinkpoint],
 * [LocalLinkpointMotion], reduced motion, and high-contrast accessibility state.
 *
 * When [topSurfaceBackground] is provided and differs from [surfaceBackground] (after compositing
 * any translucency over [surfaceBackground]), a separate top [ArtDecoMetallicStyle] is calibrated
 * against [topSurfaceBackground] and applied to the top border, top stepped corners, and vertical
 * side segments inside [topZoneHeight].
 */
@Composable
fun Modifier.artDecoSteppedFrame(
    metallic: MetallicEffect? = LocalLinkpoint.current.metallic,
    fallbackAccent: Color = MaterialTheme.colorScheme.primary,
    outerStrokeWidth: Dp = 1.dp,
    bracketStrokeWidth: Dp = 1.5.dp,
    stepOuterLength: Dp = 10.dp,
    stepInnerLength: Dp = 5.dp,
    stepInset: Dp = 3.dp,
    isFocused: Boolean = true,
    drawOuterPerimeter: Boolean = true,
    surfaceBackground: Color = MaterialTheme.colorScheme.surface,
    topSurfaceBackground: Color? = null,
    topZoneHeight: Dp = 0.dp,
    shimmer: ShimmerEffect? = LocalLinkpoint.current.shimmer,
): Modifier {
    val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
    val highContrast = rememberHighContrastEnabled()
    val style = remember(
        metallic,
        shimmer,
        fallbackAccent,
        reducedMotion,
        highContrast,
        isFocused,
        surfaceBackground,
    ) {
        resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = fallbackAccent,
            reducedMotion = reducedMotion,
            highContrast = highContrast,
            isFocused = isFocused,
            surfaceBackground = surfaceBackground,
            shimmer = shimmer,
        )
    }
    val topStyle = remember(
        metallic,
        shimmer,
        fallbackAccent,
        reducedMotion,
        highContrast,
        isFocused,
        surfaceBackground,
        topSurfaceBackground,
    ) {
        resolveArtDecoSteppedFrameTopStyle(
            metallic = metallic,
            fallbackAccent = fallbackAccent,
            reducedMotion = reducedMotion,
            highContrast = highContrast,
            isFocused = isFocused,
            surfaceBackground = surfaceBackground,
            topSurfaceBackground = topSurfaceBackground,
            shimmer = shimmer,
        )
    }
    val shimmerPhaseState = rememberArtDecoShimmerPhase(
        style = style,
        isFocused = isFocused,
    )
    return artDecoSteppedFrame(
        style = style,
        outerStrokeWidth = outerStrokeWidth,
        bracketStrokeWidth = bracketStrokeWidth,
        stepOuterLength = stepOuterLength,
        stepInnerLength = stepInnerLength,
        stepInset = stepInset,
        drawOuterPerimeter = drawOuterPerimeter,
        topStyle = topStyle,
        topZoneHeight = topZoneHeight,
        shimmerPhase = { shimmerPhaseState.value },
    )
}

private fun DrawScope.drawArtDecoSteppedFrame(
    style: ArtDecoMetallicStyle,
    outerStrokeWidth: Dp,
    bracketStrokeWidth: Dp,
    stepOuterLength: Dp,
    stepInnerLength: Dp,
    stepInset: Dp,
    drawOuterPerimeter: Boolean = true,
    topStyle: ArtDecoMetallicStyle? = null,
    topZoneHeight: Dp = 0.dp,
    shimmerPhase: Float = 0f,
) {
    val w = size.width
    val h = size.height
    if (w <= 4f || h <= 4f) return

    val outerPx = outerStrokeWidth.toPx().coerceIn(1f, 2.dp.toPx())
    val bracketPx = bracketStrokeWidth.toPx().coerceIn(1f, 2.dp.toPx())
    val hasDistinctTopStyle = topStyle != null && topStyle != style
    val splitY = if (hasDistinctTopStyle) topZoneHeight.toPx().coerceIn(0f, h) else 0f
    val bodyBrush = style.strokeBrush(size, shimmerPhase)
    val topBrush = if (hasDistinctTopStyle) {
        topStyle.strokeBrush(Size(w, splitY.coerceAtLeast(1f)), shimmerPhase)
    } else {
        bodyBrush
    }

    // 1. Thin outer hairline perimeter using the calibrated perimeter color at full alpha
    if (drawOuterPerimeter) {
        val halfOuter = outerPx / 2f
        val bodyPerimeterColor = style.perimeterColor ?: style.subtleColor
        if (!hasDistinctTopStyle) {
            drawRect(
                color = bodyPerimeterColor,
                topLeft = Offset(halfOuter, halfOuter),
                size = Size((w - outerPx).coerceAtLeast(1f), (h - outerPx).coerceAtLeast(1f)),
                style = Stroke(width = outerPx),
            )
        } else {
            val topPerimeterColor = topStyle.perimeterColor ?: topStyle.subtleColor
            // Top horizontal border
            drawLine(
                color = topPerimeterColor,
                start = Offset(0f, halfOuter),
                end = Offset(w, halfOuter),
                strokeWidth = outerPx,
            )
            // Bottom horizontal border
            drawLine(
                color = bodyPerimeterColor,
                start = Offset(0f, h - halfOuter),
                end = Offset(w, h - halfOuter),
                strokeWidth = outerPx,
            )
            // Vertical side segments inside the titlebar top zone
            val topVerticalEnd = splitY.coerceAtMost(h - outerPx)
            if (topVerticalEnd > outerPx) {
                drawLine(
                    color = topPerimeterColor,
                    start = Offset(halfOuter, outerPx),
                    end = Offset(halfOuter, topVerticalEnd),
                    strokeWidth = outerPx,
                )
                drawLine(
                    color = topPerimeterColor,
                    start = Offset(w - halfOuter, outerPx),
                    end = Offset(w - halfOuter, topVerticalEnd),
                    strokeWidth = outerPx,
                )
            }
            // Lower vertical side segments along the window body
            val bottomVerticalStart = splitY.coerceAtLeast(outerPx)
            if (bottomVerticalStart < h - outerPx) {
                drawLine(
                    color = bodyPerimeterColor,
                    start = Offset(halfOuter, bottomVerticalStart),
                    end = Offset(halfOuter, h - outerPx),
                    strokeWidth = outerPx,
                )
                drawLine(
                    color = bodyPerimeterColor,
                    start = Offset(w - halfOuter, bottomVerticalStart),
                    end = Offset(w - halfOuter, h - outerPx),
                    strokeWidth = outerPx,
                )
            }
        }
    }

    // 2. Stepped geometric L-brackets at all 4 corners (outer + recessed inner tier)
    val maxCornerSpan = (minOf(w, h) * 0.22f).coerceAtLeast(2f)
    val outerLen = stepOuterLength.toPx().coerceAtMost(maxCornerSpan)
    val insetPx = stepInset.toPx().coerceAtMost(maxCornerSpan * 0.45f)
    val innerLen = stepInnerLength.toPx().coerceAtMost((maxCornerSpan - insetPx).coerceAtLeast(0f))
    val halfBracket = bracketPx / 2f

    fun drawCorner(cornerX: Float, cornerY: Float, dirX: Float, dirY: Float, cornerBrush: Brush) {
        val ox = cornerX + dirX * halfBracket
        val oy = cornerY + dirY * halfBracket
        drawLine(
            brush = cornerBrush,
            start = Offset(ox, oy),
            end = Offset(ox + dirX * outerLen, oy),
            strokeWidth = bracketPx,
        )
        drawLine(
            brush = cornerBrush,
            start = Offset(ox, oy),
            end = Offset(ox, oy + dirY * outerLen),
            strokeWidth = bracketPx,
        )
        if (innerLen >= 2f) {
            val ix = ox + dirX * insetPx
            val iy = oy + dirY * insetPx
            drawLine(
                brush = cornerBrush,
                start = Offset(ix, iy),
                end = Offset(ix + dirX * innerLen, iy),
                strokeWidth = outerPx,
            )
            drawLine(
                brush = cornerBrush,
                start = Offset(ix, iy),
                end = Offset(ix, iy + dirY * innerLen),
                strokeWidth = outerPx,
            )
        }
    }

    drawCorner(0f, 0f, 1f, 1f, topBrush)
    drawCorner(w, 0f, -1f, 1f, topBrush)
    drawCorner(0f, h, 1f, -1f, bodyBrush)
    drawCorner(w, h, -1f, -1f, bodyBrush)
}
