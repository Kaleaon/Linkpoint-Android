package app.linkpoint.viewer.ui.components

import android.app.UiModeManager
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.MetallicEffect
import app.linkpoint.viewer.theme.MetallicVariant

/**
 * Resolved metallic hairline and stepped corner styling for Art Deco chrome.
 *
 * When [useGradient] is `true`, [gradientStops] holds the specular stops derived from
 * [MetallicEffect.gradient]. When reduced motion or high-contrast accessibility mode is
 * active (or the palette has no enabled metallic effect), [useGradient] is `false` and
 * callers render with [solidColor] directly.
 */
@Immutable
data class ArtDecoMetallicStyle(
    val useGradient: Boolean,
    val solidColor: Color,
    val subtleColor: Color,
    val gradientStops: List<Color>,
    val variant: MetallicVariant?,
    val intensity: Float,
) {
    /** Builds a linear [Brush] across `(0, 0) -> (width, height)` or a [SolidColor] fallback. */
    fun strokeBrush(size: Size): Brush = if (useGradient && gradientStops.size >= 2) {
        Brush.linearGradient(
            colors = gradientStops,
            start = Offset.Zero,
            end = Offset(size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f)),
        )
    } else {
        SolidColor(solidColor)
    }

    /** Builds a horizontal [Brush] across `(0, 0) -> (width, 0)` or a [SolidColor] fallback. */
    fun horizontalBrush(width: Float): Brush = if (useGradient && gradientStops.size >= 2) {
        Brush.horizontalGradient(
            colors = gradientStops,
            startX = 0f,
            endX = width.coerceAtLeast(1f),
        )
    } else {
        SolidColor(solidColor)
    }
}

/**
 * Pure, JVM-testable resolver translating a palette's [MetallicEffect] into Art Deco chrome
 * colors and gradient stops, degrading gracefully to solid accent gold when [reducedMotion]
 * or [highContrast] is enabled.
 */
fun resolveArtDecoMetallicStyle(
    metallic: MetallicEffect?,
    fallbackAccent: Color,
    reducedMotion: Boolean = false,
    highContrast: Boolean = false,
): ArtDecoMetallicStyle {
    val active = metallic?.takeIf { it.enabled }
    if (active == null) {
        return ArtDecoMetallicStyle(
            useGradient = false,
            solidColor = fallbackAccent,
            subtleColor = fallbackAccent.copy(alpha = 0.55f),
            gradientStops = listOf(fallbackAccent),
            variant = null,
            intensity = 0f,
        )
    }

    val clampedIntensity = active.intensity.coerceIn(0f, 1f)
    val baseColor = Color(active.gradient.base)
    val shadowColor = Color(active.gradient.shadow)
    val highlightColor = Color(active.gradient.highlight)
    val shimmerColor = Color(active.gradient.shimmer)
    val useGradient = !reducedMotion && !highContrast && clampedIntensity > 0f
    val stops = if (useGradient) {
        listOf(
            shadowColor,
            baseColor,
            highlightColor,
            shimmerColor,
            baseColor,
        )
    } else {
        listOf(baseColor)
    }

    return ArtDecoMetallicStyle(
        useGradient = useGradient,
        solidColor = baseColor,
        subtleColor = baseColor.copy(alpha = (0.45f + 0.35f * clampedIntensity).coerceIn(0.45f, 0.85f)),
        gradientStops = stops,
        variant = active.variant,
        intensity = clampedIntensity,
    )
}

/**
 * Returns `true` when Android's system high-contrast mode (API 34+ `UiModeManager.contrast`)
 * is active (`>= 0.5f`). Falls back safely to `false` on older APIs or preview/test hosts.
 */
@Composable
fun rememberHighContrastEnabled(): Boolean {
    if (LocalInspectionMode.current) return false
    val context = LocalContext.current
    return remember(context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                val uiModeManager = context.getSystemService(UiModeManager::class.java)
                (uiModeManager?.contrast ?: 0f) >= 0.5f
            }.getOrDefault(false)
        } else {
            false
        }
    }
}

/**
 * Draws a thin (1-2 dp) Art Deco geometric stepped corner frame with metallic gold hairline
 * highlights around a surface without intruding into content or touch targets.
 */
fun Modifier.artDecoSteppedFrame(
    style: ArtDecoMetallicStyle,
    outerStrokeWidth: Dp = 1.dp,
    bracketStrokeWidth: Dp = 1.5.dp,
    stepOuterLength: Dp = 10.dp,
    stepInnerLength: Dp = 5.dp,
    stepInset: Dp = 3.dp,
): Modifier = drawWithContent {
    drawContent()
    drawArtDecoSteppedFrame(
        style = style,
        outerStrokeWidth = outerStrokeWidth,
        bracketStrokeWidth = bracketStrokeWidth,
        stepOuterLength = stepOuterLength,
        stepInnerLength = stepInnerLength,
        stepInset = stepInset,
    )
}

/**
 * Theme-aware convenience overload for [artDecoSteppedFrame] reading [LocalLinkpoint],
 * [LocalLinkpointMotion], reduced motion, and high-contrast accessibility state.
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
): Modifier {
    val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
    val highContrast = rememberHighContrastEnabled()
    val style = remember(metallic, fallbackAccent, reducedMotion, highContrast) {
        resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = fallbackAccent,
            reducedMotion = reducedMotion,
            highContrast = highContrast,
        )
    }
    return artDecoSteppedFrame(
        style = style,
        outerStrokeWidth = outerStrokeWidth,
        bracketStrokeWidth = bracketStrokeWidth,
        stepOuterLength = stepOuterLength,
        stepInnerLength = stepInnerLength,
        stepInset = stepInset,
    )
}

private fun DrawScope.drawArtDecoSteppedFrame(
    style: ArtDecoMetallicStyle,
    outerStrokeWidth: Dp,
    bracketStrokeWidth: Dp,
    stepOuterLength: Dp,
    stepInnerLength: Dp,
    stepInset: Dp,
) {
    val w = size.width
    val h = size.height
    if (w <= 4f || h <= 4f) return

    val outerPx = outerStrokeWidth.toPx().coerceIn(1f, 2.dp.toPx())
    val bracketPx = bracketStrokeWidth.toPx().coerceIn(1f, 2.dp.toPx())
    val brush = style.strokeBrush(size)
    val subtleBrush = if (style.useGradient) brush else SolidColor(style.subtleColor)

    // 1. Thin outer hairline perimeter
    val halfOuter = outerPx / 2f
    drawRect(
        brush = subtleBrush,
        topLeft = Offset(halfOuter, halfOuter),
        size = Size((w - outerPx).coerceAtLeast(1f), (h - outerPx).coerceAtLeast(1f)),
        alpha = if (style.useGradient) 0.72f else 1f,
        style = Stroke(width = outerPx),
    )

    // 2. Stepped geometric L-brackets at all 4 corners (outer + recessed inner tier)
    val maxCornerSpan = (minOf(w, h) * 0.22f).coerceAtLeast(2f)
    val outerLen = stepOuterLength.toPx().coerceAtMost(maxCornerSpan)
    val insetPx = stepInset.toPx().coerceAtMost(maxCornerSpan * 0.45f)
    val innerLen = stepInnerLength.toPx().coerceAtMost((maxCornerSpan - insetPx).coerceAtLeast(0f))
    val halfBracket = bracketPx / 2f

    fun drawCorner(cornerX: Float, cornerY: Float, dirX: Float, dirY: Float) {
        val ox = cornerX + dirX * halfBracket
        val oy = cornerY + dirY * halfBracket
        drawLine(
            brush = brush,
            start = Offset(ox, oy),
            end = Offset(ox + dirX * outerLen, oy),
            strokeWidth = bracketPx,
        )
        drawLine(
            brush = brush,
            start = Offset(ox, oy),
            end = Offset(ox, oy + dirY * outerLen),
            strokeWidth = bracketPx,
        )
        if (innerLen >= 2f) {
            val ix = ox + dirX * insetPx
            val iy = oy + dirY * insetPx
            drawLine(
                brush = brush,
                start = Offset(ix, iy),
                end = Offset(ix + dirX * innerLen, iy),
                strokeWidth = outerPx,
            )
            drawLine(
                brush = brush,
                start = Offset(ix, iy),
                end = Offset(ix, iy + dirY * innerLen),
                strokeWidth = outerPx,
            )
        }
    }

    drawCorner(0f, 0f, 1f, 1f)
    drawCorner(w, 0f, -1f, 1f)
    drawCorner(0f, h, 1f, -1f)
    drawCorner(w, h, -1f, -1f)
}

/**
 * Stepped geometric Art Deco double-hairline rule divider tinted by the active palette's
 * metallic gold tokens (degrading to solid accent gold in reduced-motion or high-contrast mode).
 */
@Composable
fun ArtDecoRuleHeaderDivider(
    modifier: Modifier = Modifier,
    metallic: MetallicEffect? = LocalLinkpoint.current.metallic,
    fallbackAccent: Color = MaterialTheme.colorScheme.primary,
    showSteppedTicks: Boolean = true,
) {
    val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
    val highContrast = rememberHighContrastEnabled()
    val style = remember(metallic, fallbackAccent, reducedMotion, highContrast) {
        resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = fallbackAccent,
            reducedMotion = reducedMotion,
            highContrast = highContrast,
        )
    }
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(if (showSteppedTicks) 6.dp else 4.dp),
    ) {
        val w = size.width
        val h = size.height
        if (w <= 2f || h <= 2f) return@Canvas
        val primaryStroke = 1.5.dp.toPx().coerceAtLeast(1f)
        val secondaryStroke = 1.dp.toPx().coerceAtLeast(1f)
        val brush = style.horizontalBrush(w)
        val topY = primaryStroke / 2f
        val bottomY = (h - secondaryStroke / 2f).coerceAtLeast(topY + primaryStroke)

        // Primary upper metallic hairline
        drawLine(
            brush = brush,
            start = Offset(0f, topY),
            end = Offset(w, topY),
            strokeWidth = primaryStroke,
        )

        // Inset lower stepped hairline
        val stepInset = if (showSteppedTicks) 8.dp.toPx().coerceAtMost(w * 0.15f) else 0f
        drawLine(
            brush = brush,
            start = Offset(stepInset, bottomY),
            end = Offset((w - stepInset).coerceAtLeast(stepInset), bottomY),
            strokeWidth = secondaryStroke,
            alpha = if (style.useGradient) 0.78f else 0.85f,
        )

        if (showSteppedTicks && stepInset >= 3f) {
            drawLine(
                brush = brush,
                start = Offset(stepInset, topY),
                end = Offset(stepInset, bottomY),
                strokeWidth = secondaryStroke,
            )
            drawLine(
                brush = brush,
                start = Offset(w - stepInset, topY),
                end = Offset(w - stepInset, bottomY),
                strokeWidth = secondaryStroke,
            )
        }
    }
}
