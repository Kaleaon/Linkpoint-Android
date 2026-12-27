package app.linkpoint.viewer.ui.components

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalBackdropBlurController
import app.linkpoint.viewer.theme.LocalBackdropBlurEnabled
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointColorScheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.UiEffectsPolicy
import app.linkpoint.viewer.theme.XmbSilkWaveRibbonColors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure AGSL shader source strings for Android 13+ (API 33+) [RuntimeShader] rendering.
 * Kept as public constants so JVM contract tests can validate shader syntax & uniforms.
 */
object LiquidGlassShaderSources {
    /**
     * Optical Liquid Glass panel shader:
     * - Rounded-rectangle signed distance field (SDF) for capsule/card Fresnel bevels
     * - Subtle chromatic edge dispersion derived from theme tint, accent & highlight colors
     * - Curved upper specular meniscus + soft bottom internal caustic reflection
     * - Subtle frosted micro-grain diffusion
     */
    const val REFRACTIVE_GLASS_AGSL: String = """
        uniform float2 uResolution;
        uniform float uCornerRadius;
        uniform float uBottomCornerRadius;
        uniform float4 uCornerRadii;
        uniform float4 uTint;
        uniform float4 uAccent;
        uniform float4 uHighlight;
        uniform float uRefraction;
        uniform float uIsLight;

        float sdRoundBox(float2 p, float2 b, float r) {
            float2 q = abs(p) - b + float2(r);
            return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
        }

        half4 main(float2 fragCoord) {
            float2 res = max(uResolution, float2(1.0, 1.0));
            float2 uv = fragCoord / res;
            float2 halfSize = res * 0.5;
            float2 p = fragCoord - halfSize;
            float maxR = min(halfSize.x, halfSize.y);
            float rTopLeft = clamp(uCornerRadii.x, 0.0, maxR);
            float rTopRight = clamp(uCornerRadii.y, 0.0, maxR);
            float rBottomRight = clamp(uCornerRadii.z, 0.0, maxR);
            float rBottomLeft = clamp(uCornerRadii.w, 0.0, maxR);
            float rTop = (p.x < 0.0) ? rTopLeft : rTopRight;
            float rBottom = (p.x < 0.0) ? rBottomLeft : rBottomRight;
            float r = (p.y < 0.0) ? rTop : rBottom;
            float d = sdRoundBox(p, halfSize, r);

            // Edge Fresnel refraction factor strongest within outer 14px rim
            float rTopSmooth = mix(rTopLeft, rTopRight, smoothstep(-14.0, 14.0, p.x));
            float rBottomSmooth = mix(rBottomLeft, rBottomRight, smoothstep(-14.0, 14.0, p.x));
            float rRim = mix(rTopSmooth, rBottomSmooth, smoothstep(-14.0, 14.0, p.y));
            float edgeDist = clamp(-d / max(14.0, rRim * 0.65), 0.0, 1.0);
            float fresnel = pow(1.0 - edgeDist, 2.2) * uRefraction;

            // Curved upper glass specular meniscus (damped in dark mode and concentrated toward the top edge
            // so additive brightening stays within the WCAG 2.2 AA translucent contrast envelope)
            float meniscusCurve = 0.24 + 0.07 * sin(uv.x * 3.14159);
            float meniscusBand = smoothstep(meniscusCurve, 0.0, uv.y);
            float topSpecular = (meniscusBand * meniscusBand) * (0.06 + 0.14 * uIsLight) * uRefraction;

            // Bottom internal caustic glow
            float bottomCaustic = smoothstep(0.68, 1.0, uv.y) * (1.0 - abs(uv.x - 0.5) * 1.4) * 0.14 * uRefraction;

            // Subtle refractive dispersion shift across left/right edges
            float sideBias = (uv.x - 0.5) * 2.0;
            float3 dispersion = mix(uAccent.rgb, uHighlight.rgb, clamp(0.5 + sideBias * 0.35, 0.0, 1.0));

            // Micro-frosted optical dither
            float grain = fract(sin(dot(fragCoord, float2(12.9898, 78.233))) * 43758.5453) - 0.5;
            float frostNoise = grain * (0.018 * uRefraction);

            float3 rgb = uTint.rgb;
            rgb = mix(rgb, dispersion, fresnel * 0.42);
            rgb += uHighlight.rgb * topSpecular;
            rgb += uAccent.rgb * max(bottomCaustic, 0.0);
            rgb += float3(frostNoise);

            // Crisp 1.5px refractive inner rim highlight on top/left vs cooler edge on bottom/right
            float rimMask = smoothstep(-2.4, -0.4, d) * (1.0 - smoothstep(-0.4, 0.5, d));
            float rimLight = clamp(0.65 - uv.y * 0.55, 0.15, 0.9);
            rgb = mix(rgb, uHighlight.rgb, rimMask * rimLight * 0.65 * uRefraction);

            float alpha = clamp(uTint.a + fresnel * 0.10 + topSpecular * 0.12, 0.0, 0.98);
            return half4(clamp(rgb, 0.0, 1.0) * alpha, alpha);
        }
    """

    /**
     * Frutiger Aero "wet glass" horizon gloss shader:
     * crisp 48% upper specular curve + luminous aurora bottom reflection with luminance-clamped
     * mix blending so dark surfaces cap specular contribution at 0.14 and light surfaces at 0.22.
     */
    const val FRUTIGER_AERO_GLOSS_AGSL: String = """
        uniform float2 uResolution;
        uniform float4 uBase;
        uniform float4 uAccent;
        uniform float4 uHighlight;

        float srgbToLinear(float c) {
            float v = clamp(c, 0.0, 1.0);
            return v <= 0.04045 ? v / 12.92 : pow((v + 0.055) / 1.055, 2.4);
        }

        half4 main(float2 fragCoord) {
            float2 res = max(uResolution, float2(1.0, 1.0));
            float2 uv = fragCoord / res;
            float baseLum = 0.2126 * srgbToLinear(uBase.r)
                + 0.7152 * srgbToLinear(uBase.g)
                + 0.0722 * srgbToLinear(uBase.b);
            float upperPeak = baseLum < 0.20
                ? mix(0.14, 0.02, smoothstep(0.04, 0.14, baseLum))
                : mix(0.02, 0.22, smoothstep(0.20, 0.50, baseLum));
            float upperFloor = upperPeak * 0.35;
            float bottomPeak = mix(0.12, 0.16, smoothstep(0.14, 0.50, baseLum));

            float horizon = 0.46 + 0.05 * cos((uv.x - 0.5) * 3.14159);
            float upperMask = 1.0 - smoothstep(horizon - 0.02, horizon + 0.015, uv.y);
            float upperFalloff = clamp(uv.y / max(horizon, 0.001), 0.0, 1.0);
            float upperGloss = upperMask * mix(upperPeak, upperFloor, upperFalloff);
            float bottomGlow = smoothstep(0.62, 1.0, uv.y) * max(1.0 - abs(uv.x - 0.5) * 1.1, 0.0) * bottomPeak;

            float3 rgb = mix(uBase.rgb, uHighlight.rgb, clamp(upperGloss, 0.0, upperPeak));
            rgb = mix(rgb, uAccent.rgb, clamp(bottomGlow, 0.0, bottomPeak));
            return half4(clamp(rgb, 0.0, 1.0) * uBase.a, uBase.a);
        }
    """
}

internal const val LIQUID_GLASS_MAX_CORNER_RADIUS_PX: Float = 128f

/**
 * Logical four-corner radius specification for surface shaders and chrome decorations.
 * Resolves to physical left/right corners according to [LayoutDirection] without allocations.
 */
@Immutable
data class SurfaceCornerRadii(
    val topStart: Dp,
    val topEnd: Dp,
    val bottomEnd: Dp,
    val bottomStart: Dp,
) {
    fun topLeft(layoutDirection: LayoutDirection): Dp = if (layoutDirection == LayoutDirection.Rtl) topEnd else topStart

    fun topRight(layoutDirection: LayoutDirection): Dp = if (layoutDirection == LayoutDirection.Rtl) topStart else topEnd

    fun bottomRight(layoutDirection: LayoutDirection): Dp = if (layoutDirection == LayoutDirection.Rtl) bottomStart else bottomEnd

    fun bottomLeft(layoutDirection: LayoutDirection): Dp = if (layoutDirection == LayoutDirection.Rtl) bottomEnd else bottomStart

    companion object {
        val Zero: SurfaceCornerRadii = SurfaceCornerRadii(
            topStart = 0.dp,
            topEnd = 0.dp,
            bottomEnd = 0.dp,
            bottomStart = 0.dp,
        )

        fun all(radius: Dp): SurfaceCornerRadii = SurfaceCornerRadii(
            topStart = radius,
            topEnd = radius,
            bottomEnd = radius,
            bottomStart = radius,
        )

        fun topBottom(
            top: Dp,
            bottom: Dp,
        ): SurfaceCornerRadii = SurfaceCornerRadii(
            topStart = top,
            topEnd = top,
            bottomEnd = bottom,
            bottomStart = bottom,
        )
    }
}

private fun hasAsymmetricCorners(
    topLeftRadiusPx: Float,
    topRightRadiusPx: Float,
    bottomRightRadiusPx: Float,
    bottomLeftRadiusPx: Float,
): Boolean = topLeftRadiusPx != topRightRadiusPx ||
    topLeftRadiusPx != bottomRightRadiusPx ||
    topLeftRadiusPx != bottomLeftRadiusPx

/**
 * Clamps a Liquid Glass AGSL shader corner radius in pixels to `[0, min(min(w, h) * 0.5, 128)]`
 * so pill call sites (e.g. `999.dp`) stay within the `skin-contracts.v1.json` 128px uniform bound
 * and degenerate zero/negative dimensions never produce `NaN` in `sdRoundBox`.
 */
internal fun clampLiquidGlassCornerRadiusPx(
    radiusPx: Float,
    widthPx: Float,
    heightPx: Float,
): Float {
    val safeWidth = if (widthPx.isFinite()) widthPx.coerceAtLeast(1f) else 1f
    val safeHeight = if (heightPx.isFinite()) heightPx.coerceAtLeast(1f) else 1f
    val maxAllowed = minOf(minOf(safeWidth, safeHeight) * 0.5f, LIQUID_GLASS_MAX_CORNER_RADIUS_PX)
    if (radiusPx.isNaN()) return 0f
    return radiusPx.coerceIn(0f, maxAllowed)
}

/**
 * Reusable per-surface draw cache for Liquid Glass surfaces, eliminating per-frame [Stroke],
 * [ShaderBrush], [Brush], [Path], WCAG tint, and WCAG border-contrast recomputations.
 */
internal class LiquidGlassDrawCache {
    private var cachedStrokeWidthPx: Float = Float.NaN
    private var cachedRimStroke: Stroke? = null

    private var cachedShaderKey: Any? = null
    private var cachedShaderBrush: Brush? = null

    private var hasCachedBorderContrast: Boolean = false
    private var cachedOutlineVariant: Color = Color.Unspecified
    private var cachedSurfaceContainerHigh: Color = Color.Unspecified
    private var cachedBorderMinChromeContrast: Double = Double.NaN
    private var cachedContrastBorderColor: Color = Color.Unspecified

    private var hasCachedGlassTint: Boolean = false
    private var cachedTintBaseTint: Color = Color.Unspecified
    private var cachedTintPaletteOverlayEnabled: Boolean = false
    private var cachedTintOverlayColor: Color = Color.Unspecified
    private var cachedTintOverlayOpacity: Float = Float.NaN
    private var cachedTintOverlayBlendMode: String? = null
    private var cachedTintAlpha: Float = Float.NaN
    private var cachedTintHighlight: Color = Color.Unspecified
    private var cachedTintIsLight: Boolean = false
    private var cachedTintRefractionStrength: Float = Float.NaN
    private var cachedTintMinTextContrast: Double = Double.NaN
    private var cachedResolvedGlassTint: Color = Color.Unspecified

    private var hasCachedGlassBorderContrast: Boolean = false
    private var cachedGlassOutlineVariant: Color = Color.Unspecified
    private var cachedGlassOpaqueSurface: Color = Color.Unspecified
    private var cachedGlassTint: Color = Color.Unspecified
    private var cachedGlassHighlight: Color = Color.Unspecified
    private var cachedGlassIsLight: Boolean = false
    private var cachedGlassRefractionStrength: Float = Float.NaN
    private var cachedGlassMinChromeContrast: Double = Double.NaN
    private var cachedGlassBorderColor: Color = Color.Unspecified

    private var cachedFallbackFillBrush: Brush? = null
    private var cachedFallbackTint: Color = Color.Unspecified

    private var cachedSpecularCapBrush: Brush? = null
    private var cachedSpecularHighlight: Color = Color.Unspecified
    private var cachedSpecularIsLight: Boolean = false

    private var cachedPathSize: Size = Size.Unspecified
    private var cachedTopLeftRadiusPx: Float = Float.NaN
    private var cachedTopRightRadiusPx: Float = Float.NaN
    private var cachedBottomRightRadiusPx: Float = Float.NaN
    private var cachedBottomLeftRadiusPx: Float = Float.NaN
    private var cachedAsymmetricPath: Path? = null

    fun rimStroke(strokeWidthPx: Float): Stroke {
        val existing = cachedRimStroke
        if (existing != null && cachedStrokeWidthPx == strokeWidthPx) {
            return existing
        }
        return Stroke(width = strokeWidthPx).also {
            cachedStrokeWidthPx = strokeWidthPx
            cachedRimStroke = it
        }
    }

    fun shaderBrush(
        shaderKey: Any,
        createBrush: () -> Brush,
    ): Brush {
        val existing = cachedShaderBrush
        if (existing != null && cachedShaderKey === shaderKey) {
            return existing
        }
        return createBrush().also {
            cachedShaderKey = shaderKey
            cachedShaderBrush = it
        }
    }

    fun resolvedBorderColor(
        explicitBorderColor: Color?,
        outlineVariant: Color,
        surfaceContainerHigh: Color,
        minChromeContrast: Double = ColorContrast.WCAG_AA_CHROME,
        computeContrast: (Color, Color) -> Color = { fg, bg ->
            ColorContrast.ensureMinContrast(
                fg = fg,
                bg = bg,
                minRatio = minChromeContrast,
            )
        },
    ): Color {
        if (explicitBorderColor != null) return explicitBorderColor
        if (!hasCachedBorderContrast ||
            cachedOutlineVariant != outlineVariant ||
            cachedSurfaceContainerHigh != surfaceContainerHigh ||
            cachedBorderMinChromeContrast != minChromeContrast
        ) {
            cachedContrastBorderColor = computeContrast(
                outlineVariant,
                surfaceContainerHigh.copy(alpha = 1f),
            )
            cachedOutlineVariant = outlineVariant
            cachedSurfaceContainerHigh = surfaceContainerHigh
            cachedBorderMinChromeContrast = minChromeContrast
            hasCachedBorderContrast = true
        }
        return cachedContrastBorderColor
    }

    fun resolvedLiquidGlassTint(
        baseTint: Color,
        paletteOverlayEnabled: Boolean,
        overlayColor: Color,
        overlayOpacity: Float,
        overlayBlendMode: String?,
        alpha: Float,
        highlight: Color,
        isLight: Boolean,
        refractionStrength: Float,
        minTextContrast: Double = ColorContrast.WCAG_AA_TEXT,
        computeTint: () -> Color = {
            val rawBaseTint = if (paletteOverlayEnabled) {
                applyLiquidGlassOverlayTint(
                    tint = baseTint,
                    overlayColor = overlayColor,
                    overlayOpacity = overlayOpacity,
                    overlayBlendMode = overlayBlendMode,
                )
            } else {
                baseTint
            }
            ColorContrast.resolveLiquidGlassTint(
                baseTint = rawBaseTint,
                alpha = alpha,
                highlight = highlight,
                isLight = isLight,
                refractionStrength = refractionStrength,
                minTextContrast = minTextContrast,
            )
        },
    ): Color {
        if (!hasCachedGlassTint ||
            cachedTintBaseTint != baseTint ||
            cachedTintPaletteOverlayEnabled != paletteOverlayEnabled ||
            cachedTintOverlayColor != overlayColor ||
            cachedTintOverlayOpacity != overlayOpacity ||
            cachedTintOverlayBlendMode != overlayBlendMode ||
            cachedTintAlpha != alpha ||
            cachedTintHighlight != highlight ||
            cachedTintIsLight != isLight ||
            cachedTintRefractionStrength != refractionStrength ||
            cachedTintMinTextContrast != minTextContrast
        ) {
            cachedResolvedGlassTint = computeTint()
            cachedTintBaseTint = baseTint
            cachedTintPaletteOverlayEnabled = paletteOverlayEnabled
            cachedTintOverlayColor = overlayColor
            cachedTintOverlayOpacity = overlayOpacity
            cachedTintOverlayBlendMode = overlayBlendMode
            cachedTintAlpha = alpha
            cachedTintHighlight = highlight
            cachedTintIsLight = isLight
            cachedTintRefractionStrength = refractionStrength
            cachedTintMinTextContrast = minTextContrast
            hasCachedGlassTint = true
        }
        return cachedResolvedGlassTint
    }

    fun resolvedLiquidGlassBorderColor(
        explicitBorderColor: Color?,
        outlineVariant: Color,
        opaqueSurfaceColor: Color,
        tint: Color,
        highlight: Color,
        isLight: Boolean,
        refractionStrength: Float,
        minChromeContrast: Double = ColorContrast.WCAG_AA_CHROME,
        computeContrast: (() -> Color)? = null,
    ): Color {
        val targetBorderColor = explicitBorderColor ?: outlineVariant
        if (!hasCachedGlassBorderContrast ||
            cachedGlassOutlineVariant != targetBorderColor ||
            cachedGlassOpaqueSurface != opaqueSurfaceColor ||
            cachedGlassTint != tint ||
            cachedGlassHighlight != highlight ||
            cachedGlassIsLight != isLight ||
            cachedGlassRefractionStrength != refractionStrength ||
            cachedGlassMinChromeContrast != minChromeContrast
        ) {
            cachedGlassBorderColor = computeContrast?.invoke() ?: ColorContrast.ensureMinContrastAgainstAll(
                fg = targetBorderColor,
                backgrounds = listOf(opaqueSurfaceColor, tint.copy(alpha = 1f)) +
                    ColorContrast.liquidGlassCompositeEnvelope(
                        tint = tint,
                        highlight = highlight,
                        isLight = isLight,
                        refractionStrength = refractionStrength,
                    ),
                minRatio = minChromeContrast,
            )
            cachedGlassOutlineVariant = targetBorderColor
            cachedGlassOpaqueSurface = opaqueSurfaceColor
            cachedGlassTint = tint
            cachedGlassHighlight = highlight
            cachedGlassIsLight = isLight
            cachedGlassRefractionStrength = refractionStrength
            cachedGlassMinChromeContrast = minChromeContrast
            hasCachedGlassBorderContrast = true
        }
        return cachedGlassBorderColor
    }

    fun fallbackFillBrush(tint: Color): Brush {
        val existing = cachedFallbackFillBrush
        if (existing != null && cachedFallbackTint == tint) {
            return existing
        }
        return liquidGlassFallbackFillBrush(tint).also {
            cachedFallbackFillBrush = it
            cachedFallbackTint = tint
        }
    }

    fun specularCapBrush(
        highlight: Color,
        isLight: Boolean,
    ): Brush {
        val existing = cachedSpecularCapBrush
        if (existing != null && cachedSpecularHighlight == highlight && cachedSpecularIsLight == isLight) {
            return existing
        }
        return liquidGlassSpecularCapBrush(highlight, isLight).also {
            cachedSpecularCapBrush = it
            cachedSpecularHighlight = highlight
            cachedSpecularIsLight = isLight
        }
    }

    fun asymmetricPath(
        size: Size,
        topRadiusPx: Float,
        bottomRadiusPx: Float,
    ): Path? = asymmetricPath(
        size = size,
        topLeftRadiusPx = topRadiusPx,
        topRightRadiusPx = topRadiusPx,
        bottomRightRadiusPx = bottomRadiusPx,
        bottomLeftRadiusPx = bottomRadiusPx,
    )

    fun asymmetricPath(
        size: Size,
        cornerRadii: SurfaceCornerRadii,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Path? {
        val maxRadiusPx = (size.minDimension / 2f).coerceAtLeast(0f)
        val topLeftRadiusPx = with(density) { cornerRadii.topLeft(layoutDirection).toPx() }.coerceIn(0f, maxRadiusPx)
        val topRightRadiusPx = with(density) { cornerRadii.topRight(layoutDirection).toPx() }.coerceIn(0f, maxRadiusPx)
        val bottomRightRadiusPx = with(density) { cornerRadii.bottomRight(layoutDirection).toPx() }.coerceIn(0f, maxRadiusPx)
        val bottomLeftRadiusPx = with(density) { cornerRadii.bottomLeft(layoutDirection).toPx() }.coerceIn(0f, maxRadiusPx)
        return asymmetricPath(
            size = size,
            topLeftRadiusPx = topLeftRadiusPx,
            topRightRadiusPx = topRightRadiusPx,
            bottomRightRadiusPx = bottomRightRadiusPx,
            bottomLeftRadiusPx = bottomLeftRadiusPx,
        )
    }

    fun asymmetricPath(
        size: Size,
        topLeftRadiusPx: Float,
        topRightRadiusPx: Float,
        bottomRightRadiusPx: Float,
        bottomLeftRadiusPx: Float,
    ): Path? {
        if (!hasAsymmetricCorners(topLeftRadiusPx, topRightRadiusPx, bottomRightRadiusPx, bottomLeftRadiusPx)) {
            return null
        }
        val existing = cachedAsymmetricPath
        if (existing != null &&
            cachedPathSize == size &&
            cachedTopLeftRadiusPx == topLeftRadiusPx &&
            cachedTopRightRadiusPx == topRightRadiusPx &&
            cachedBottomRightRadiusPx == bottomRightRadiusPx &&
            cachedBottomLeftRadiusPx == bottomLeftRadiusPx
        ) {
            return existing
        }
        return asymmetricRoundRectPath(
            size = size,
            topLeftRadiusPx = topLeftRadiusPx,
            topRightRadiusPx = topRightRadiusPx,
            bottomRightRadiusPx = bottomRightRadiusPx,
            bottomLeftRadiusPx = bottomLeftRadiusPx,
        ).also {
            cachedAsymmetricPath = it
            cachedPathSize = size
            cachedTopLeftRadiusPx = topLeftRadiusPx
            cachedTopRightRadiusPx = topRightRadiusPx
            cachedBottomRightRadiusPx = bottomRightRadiusPx
            cachedBottomLeftRadiusPx = bottomLeftRadiusPx
        }
    }
}

/**
 * Composites a palette-level [app.linkpoint.viewer.theme.OverlayEffect] tint onto [tint]
 * (preserving [tint]'s alpha) using the declared [overlayBlendMode] (`"screen"`, `"multiply"`,
 * or linear alpha blend). Returns [tint] unchanged when no overlay is active.
 */
internal fun applyLiquidGlassOverlayTint(
    tint: Color,
    overlayColor: Color,
    overlayOpacity: Float,
    overlayBlendMode: String? = "screen",
): Color = ColorContrast.applyLiquidGlassOverlayTint(
    tint = tint,
    overlayColor = overlayColor,
    overlayOpacity = overlayOpacity,
    overlayBlendMode = overlayBlendMode,
)

/**
 * Pure policy helper computing the pixel blur radius for an API 31+ 2D Compose `RenderEffect`
 * backdrop blur pass. Returns `0f` when inactive or disallowed by [UiEffectsPolicy].
 */
internal fun resolveBackdropBlurRadiusPx(
    active: Boolean,
    sdkInt: Int,
    surfaceTreatment: SurfaceTreatment,
    glassEffectsEnabled: Boolean,
    backdropBlurAllowed: Boolean,
    blurRadiusDp: Float,
    density: Float,
): Float {
    if (!active) return 0f
    if (!UiEffectsPolicy.isBackdropBlurEligible(
            sdkInt = sdkInt,
            surfaceTreatment = surfaceTreatment,
            glassEffectsEnabled = glassEffectsEnabled,
            backdropBlurAllowed = backdropBlurAllowed,
            blurRadius = blurRadiusDp,
        )
    ) {
        return 0f
    }
    return (blurRadiusDp * density).coerceAtLeast(0f)
}

/**
 * Applies a gated Android 12+ (API 31+) [RenderEffect.createBlurEffect] blur to a 2D Compose
 * container layer behind [ThemedDialog], modal sheets, and Compose overlays.
 *
 * Strictly targets 2D Compose graphics layers and never performs GPU readbacks or `PixelCopy`
 * captures of `WorldSurfaceView`. Automatically bypasses blur on API < 31, non-[SurfaceTreatment.FROSTED]
 * packs, constrained hardware tiers, active power/thermal throttling, or when glass effects are disabled.
 */
fun Modifier.liquidGlassBackdropBlur(
    active: Boolean,
    surfaceTreatment: SurfaceTreatment,
    glassEffectsEnabled: Boolean,
    backdropBlurAllowed: Boolean,
    blurRadiusDp: Float,
): Modifier {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return this
    if (!active || !UiEffectsPolicy.isBackdropBlurEligible(
            sdkInt = Build.VERSION.SDK_INT,
            surfaceTreatment = surfaceTreatment,
            glassEffectsEnabled = glassEffectsEnabled,
            backdropBlurAllowed = backdropBlurAllowed,
            blurRadius = blurRadiusDp,
        )
    ) {
        return this
    }
    return graphicsLayer {
        val radiusPx = resolveBackdropBlurRadiusPx(
            active = true,
            sdkInt = Build.VERSION.SDK_INT,
            surfaceTreatment = surfaceTreatment,
            glassEffectsEnabled = glassEffectsEnabled,
            backdropBlurAllowed = backdropBlurAllowed,
            blurRadiusDp = blurRadiusDp,
            density = density,
        )
        if (radiusPx > 0f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            renderEffect = RenderEffect
                .createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP)
                .asComposeRenderEffect()
        }
    }
}

/**
 * 2D Compose container wrapper that applies [Modifier.liquidGlassBackdropBlur] whenever an
 * overlay is active (either explicitly via [active] or automatically via [LocalBackdropBlurController]).
 *
 * Must wrap only 2D Compose content layers — never wrap `WorldSurfaceView`.
 */
@Composable
fun LiquidGlassBackdropBlurHost(
    modifier: Modifier = Modifier,
    active: Boolean = LocalBackdropBlurController.current?.hasActiveOverlay == true,
    blurRadiusOverrideDp: Float? = null,
    content: @Composable () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val backdropBlurAllowed = LocalBackdropBlurEnabled.current
    val effectiveRadiusDp = blurRadiusOverrideDp ?: if (look.paletteBlurEnabled) {
        look.paletteBlurRadius
    } else {
        0f
    }
    Box(
        modifier = modifier.liquidGlassBackdropBlur(
            active = active,
            surfaceTreatment = look.surfaceTreatment,
            glassEffectsEnabled = glassEnabled,
            backdropBlurAllowed = backdropBlurAllowed,
            blurRadiusDp = effectiveRadiusDp,
        ),
    ) {
        content()
    }
}

/**
 * Renders a Liquid Glass refractive frosted panel surface using:
 * - Real AGSL [RuntimeShader] (`REFRACTIVE_GLASS_AGSL`) on Android 13+ (API 33+) when [glassEnabled] is true
 * - Multi-stop translucent frosted sheen + specular bevel rim on API 26–32 or software canvases when [glassEnabled] is true
 * - Optional palette [app.linkpoint.viewer.theme.OverlayEffect] tinting composited into both the shader and fallback brushes
 * - Clean opaque (`alpha = 1f`) solid fill + crisp 1dp [borderColor] outline when [glassEnabled] is false
 */
fun Modifier.liquidGlassSurface(
    tint: Color,
    accent: Color,
    highlight: Color,
    cornerRadius: Dp = 22.dp,
    isLight: Boolean = false,
    refractionStrength: Float = 1.0f,
    glassEnabled: Boolean = true,
    borderColor: Color = highlight,
    bottomCornerRadius: Dp = cornerRadius,
    rimWidth: Dp = 1.dp,
    drawRim: Boolean = true,
    overlayColor: Color = Color.Unspecified,
    overlayOpacity: Float = 0f,
    overlayBlendMode: String? = null,
    cornerRadii: SurfaceCornerRadii? = null,
): Modifier = drawWithCache {
    val effectiveTint = applyLiquidGlassOverlayTint(
        tint = tint,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
    )
    val maxRadiusPx = (size.minDimension / 2f).coerceAtLeast(0f)
    val topLeftRadiusPx = (cornerRadii?.topLeft(layoutDirection) ?: cornerRadius).toPx().coerceIn(0f, maxRadiusPx)
    val topRightRadiusPx = (cornerRadii?.topRight(layoutDirection) ?: cornerRadius).toPx().coerceIn(0f, maxRadiusPx)
    val bottomRightRadiusPx = (cornerRadii?.bottomRight(layoutDirection) ?: bottomCornerRadius).toPx().coerceIn(0f, maxRadiusPx)
    val bottomLeftRadiusPx = (cornerRadii?.bottomLeft(layoutDirection) ?: bottomCornerRadius).toPx().coerceIn(0f, maxRadiusPx)
    val topCorner = CornerRadius(topLeftRadiusPx, topLeftRadiusPx)
    val rimStroke = if (drawRim) Stroke(width = rimWidth.toPx()) else null
    val asymmetricPath = if (
        hasAsymmetricCorners(topLeftRadiusPx, topRightRadiusPx, bottomRightRadiusPx, bottomLeftRadiusPx)
    ) {
        asymmetricRoundRectPath(
            size = size,
            topLeftRadiusPx = topLeftRadiusPx,
            topRightRadiusPx = topRightRadiusPx,
            bottomRightRadiusPx = bottomRightRadiusPx,
            bottomLeftRadiusPx = bottomLeftRadiusPx,
        )
    } else {
        null
    }

    if (!glassEnabled) {
        val opaqueFill = tint.copy(alpha = 1f)
        return@drawWithCache onDrawBehind {
            drawOpaqueGlassFallback(
                fillColor = opaqueFill,
                topCorner = topCorner,
                asymmetricPath = asymmetricPath,
                borderColor = borderColor,
                rimStroke = rimStroke,
            )
        }
    }

    val agslShader: RuntimeShader? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        runCatching { RuntimeShader(LiquidGlassShaderSources.REFRACTIVE_GLASS_AGSL) }.getOrNull()
    } else {
        null
    }
    val shaderBrush: Brush? = agslShader?.let(::ShaderBrush)

    val fallbackFillBrush = liquidGlassFallbackFillBrush(effectiveTint)
    val specularCapBrush = liquidGlassSpecularCapBrush(highlight, isLight)

    onDrawBehind {
        drawLiquidGlassSurface(
            agslShader = agslShader,
            shaderBrush = shaderBrush,
            rimStroke = rimStroke,
            tint = effectiveTint,
            accent = accent,
            highlight = highlight,
            topLeftRadiusPx = topLeftRadiusPx,
            topRightRadiusPx = topRightRadiusPx,
            bottomRightRadiusPx = bottomRightRadiusPx,
            bottomLeftRadiusPx = bottomLeftRadiusPx,
            topCorner = topCorner,
            asymmetricPath = asymmetricPath,
            isLight = isLight,
            refractionStrength = refractionStrength,
            borderColor = borderColor,
            fallbackFillBrush = fallbackFillBrush,
            specularCapBrush = specularCapBrush,
        )
    }
}

private fun asymmetricRoundRectPath(
    size: Size,
    topLeftRadiusPx: Float,
    topRightRadiusPx: Float,
    bottomRightRadiusPx: Float,
    bottomLeftRadiusPx: Float,
    insetPx: Float = 0f,
): Path {
    val topLeftCorner = CornerRadius((topLeftRadiusPx - insetPx).coerceAtLeast(0f))
    val topRightCorner = CornerRadius((topRightRadiusPx - insetPx).coerceAtLeast(0f))
    val bottomRightCorner = CornerRadius((bottomRightRadiusPx - insetPx).coerceAtLeast(0f))
    val bottomLeftCorner = CornerRadius((bottomLeftRadiusPx - insetPx).coerceAtLeast(0f))
    return Path().apply {
        addRoundRect(
            RoundRect(
                left = insetPx,
                top = insetPx,
                right = (size.width - insetPx).coerceAtLeast(insetPx),
                bottom = (size.height - insetPx).coerceAtLeast(insetPx),
                topLeftCornerRadius = topLeftCorner,
                topRightCornerRadius = topRightCorner,
                bottomRightCornerRadius = bottomRightCorner,
                bottomLeftCornerRadius = bottomLeftCorner,
            ),
        )
    }
}

private fun liquidGlassFallbackFillBrush(tint: Color): Brush = Brush.verticalGradient(
    colorStops = arrayOf(
        0.0f to tint.copy(alpha = (tint.alpha + 0.06f).coerceAtMost(0.96f)),
        0.42f to tint,
        1.0f to tint.copy(alpha = (tint.alpha + 0.04f).coerceAtMost(0.95f)),
    ),
)

private fun liquidGlassSpecularCapBrush(
    highlight: Color,
    isLight: Boolean,
): Brush = Brush.verticalGradient(
    colorStops = arrayOf(
        0.0f to highlight.copy(alpha = if (isLight) 0.22f else 0.07f),
        0.26f to highlight.copy(alpha = if (isLight) 0.05f else 0.015f),
        1.0f to Color.Transparent,
    ),
)

/** Shared glass-surface round rect (fill or rim stroke) for the fallback/shader paths below. */
private fun DrawScope.drawGlassRoundRect(
    color: Color,
    cornerRadius: CornerRadius,
    style: DrawStyle = Fill,
) {
    drawRoundRect(color = color, cornerRadius = cornerRadius, style = style)
}

private fun DrawScope.drawGlassRoundRect(
    brush: Brush,
    cornerRadius: CornerRadius,
) {
    drawRoundRect(brush = brush, cornerRadius = cornerRadius)
}

private fun DrawScope.drawOpaqueGlassFallback(
    fillColor: Color,
    topCorner: CornerRadius,
    asymmetricPath: Path?,
    borderColor: Color,
    rimStroke: Stroke?,
) {
    val opaqueFill = fillColor.copy(alpha = 1f)
    if (asymmetricPath != null) {
        drawPath(path = asymmetricPath, color = opaqueFill)
        if (rimStroke != null) {
            drawPath(path = asymmetricPath, color = borderColor, style = rimStroke)
        }
    } else {
        drawGlassRoundRect(
            color = opaqueFill,
            cornerRadius = topCorner,
        )
        if (rimStroke != null) {
            drawGlassRoundRect(
                color = borderColor,
                cornerRadius = topCorner,
                style = rimStroke,
            )
        }
    }
}

private fun DrawScope.drawLiquidGlassSurface(
    agslShader: RuntimeShader?,
    shaderBrush: Brush?,
    rimStroke: Stroke?,
    tint: Color,
    accent: Color,
    highlight: Color,
    topLeftRadiusPx: Float,
    topRightRadiusPx: Float,
    bottomRightRadiusPx: Float,
    bottomLeftRadiusPx: Float,
    topCorner: CornerRadius,
    asymmetricPath: Path?,
    isLight: Boolean,
    refractionStrength: Float,
    borderColor: Color,
    fallbackFillBrush: Brush,
    specularCapBrush: Brush,
) {
    // RuntimeShader throws on software canvases (Robolectric draw, bitmap
    // capture, HW acceleration off); fall back to the frosted brushes there.
    if (agslShader != null && shaderBrush != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        drawContext.canvas.nativeCanvas.isHardwareAccelerated
    ) {
        val safeWidth = size.width.coerceAtLeast(1f)
        val safeHeight = size.height.coerceAtLeast(1f)
        val clampedTopLeftRadiusPx = clampLiquidGlassCornerRadiusPx(
            radiusPx = topLeftRadiusPx,
            widthPx = safeWidth,
            heightPx = safeHeight,
        )
        val clampedTopRightRadiusPx = clampLiquidGlassCornerRadiusPx(
            radiusPx = topRightRadiusPx,
            widthPx = safeWidth,
            heightPx = safeHeight,
        )
        val clampedBottomRightRadiusPx = clampLiquidGlassCornerRadiusPx(
            radiusPx = bottomRightRadiusPx,
            widthPx = safeWidth,
            heightPx = safeHeight,
        )
        val clampedBottomLeftRadiusPx = clampLiquidGlassCornerRadiusPx(
            radiusPx = bottomLeftRadiusPx,
            widthPx = safeWidth,
            heightPx = safeHeight,
        )
        agslShader.setFloatUniform("uResolution", safeWidth, safeHeight)
        agslShader.setFloatUniform("uCornerRadius", maxOf(clampedTopLeftRadiusPx, clampedTopRightRadiusPx))
        agslShader.setFloatUniform("uBottomCornerRadius", maxOf(clampedBottomLeftRadiusPx, clampedBottomRightRadiusPx))
        agslShader.setFloatUniform(
            "uCornerRadii",
            clampedTopLeftRadiusPx,
            clampedTopRightRadiusPx,
            clampedBottomRightRadiusPx,
            clampedBottomLeftRadiusPx,
        )
        agslShader.setFloatUniform("uTint", tint.red, tint.green, tint.blue, tint.alpha)
        agslShader.setFloatUniform("uAccent", accent.red, accent.green, accent.blue, accent.alpha)
        agslShader.setFloatUniform("uHighlight", highlight.red, highlight.green, highlight.blue, highlight.alpha)
        agslShader.setFloatUniform("uRefraction", refractionStrength)
        agslShader.setFloatUniform("uIsLight", if (isLight) 1f else 0f)
        if (asymmetricPath != null) {
            drawPath(path = asymmetricPath, brush = shaderBrush)
            if (rimStroke != null) {
                // Outer crisp clamped hairline rim to anchor >= 3.0:1 contrast over panels and 3D scenes
                drawPath(path = asymmetricPath, color = borderColor, style = rimStroke)
            }
        } else {
            drawGlassRoundRect(
                brush = shaderBrush,
                cornerRadius = topCorner,
            )
            if (rimStroke != null) {
                // Outer crisp clamped hairline rim to anchor >= 3.0:1 contrast over panels and 3D scenes
                drawGlassRoundRect(
                    color = borderColor,
                    cornerRadius = topCorner,
                    style = rimStroke,
                )
            }
        }
    } else if (asymmetricPath != null) {
        drawPath(path = asymmetricPath, brush = fallbackFillBrush)
        drawPath(path = asymmetricPath, brush = specularCapBrush)
        if (rimStroke != null) {
            drawPath(path = asymmetricPath, color = borderColor, style = rimStroke)
        }
    } else {
        drawGlassRoundRect(
            brush = fallbackFillBrush,
            cornerRadius = topCorner,
        )
        drawGlassRoundRect(
            brush = specularCapBrush,
            cornerRadius = topCorner,
        )
        if (rimStroke != null) {
            drawRoundRect(
                color = borderColor,
                cornerRadius = topCorner,
                style = rimStroke,
            )
        }
    }
}

internal val FRUTIGER_AERO_GLOSS_DEFAULT_CORNER_RADIUS: Dp = 12.dp

internal data class FrutigerAeroGlossColors(
    val accent: Color,
    val highlight: Color,
)

/**
 * Resolves Frutiger Aero gloss shader color roles: `uAccent` -> `secondary`,
 * `uHighlight` -> luminance-aware specular highlight via [ColorContrast.specularHighlightFor].
 */
internal fun resolveFrutigerAeroGlossColors(
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
): FrutigerAeroGlossColors = FrutigerAeroGlossColors(
    accent = colorScheme.secondary,
    highlight = ColorContrast.specularHighlightFor(colorScheme, extra),
)

/**
 * Resolves the fill base color for Frutiger Aero gloss surfaces, forcing an opaque `alpha = 1f`
 * fallback whenever [glassEnabled] is `false`.
 */
internal fun resolveFrutigerAeroGlossBase(
    base: Color,
    glassEnabled: Boolean,
): Color = if (glassEnabled || base == Color.Transparent) {
    base
} else {
    base.copy(alpha = 1f)
}

/**
 * Resolves the single 1dp outer rim color for [drawFrutigerAeroGloss], clamped to meet
 * at least [minRatio] contrast (defaulting to WCAG 2.2 AA non-text UI contrast `>= 3.0:1`)
 * against the opaque surface [base].
 */
internal fun resolveFrutigerAeroOuterRimColor(
    base: Color,
    accent: Color,
    minRatio: Double = ColorContrast.WCAG_AA_CHROME,
): Color = ColorContrast.ensureMinContrast(
    fg = accent,
    bg = base.copy(alpha = 1f),
    minRatio = minRatio,
)

/**
 * Renders the iconic Frutiger Aero glossy "wet glass" horizon split (curved specular upper 48%
 * + luminous aurora bottom glow + crisp inner white glow border).
 */
fun Modifier.frutigerAeroGloss(
    base: Color,
    accent: Color,
    highlight: Color,
    cornerRadius: Dp = FRUTIGER_AERO_GLOSS_DEFAULT_CORNER_RADIUS,
    glassEnabled: Boolean = true,
    bottomCornerRadius: Dp = cornerRadius,
    drawRim: Boolean = true,
    cornerRadii: SurfaceCornerRadii? = null,
): Modifier = drawWithCache {
    val effectiveBase = resolveFrutigerAeroGlossBase(base, glassEnabled)
    val outerRimColor = resolveFrutigerAeroOuterRimColor(effectiveBase, accent)
    val maxRadiusPx = (size.minDimension / 2f).coerceAtLeast(0f)
    val topLeftRadiusPx = (cornerRadii?.topLeft(layoutDirection) ?: cornerRadius).toPx().coerceIn(0f, maxRadiusPx)
    val topRightRadiusPx = (cornerRadii?.topRight(layoutDirection) ?: cornerRadius).toPx().coerceIn(0f, maxRadiusPx)
    val bottomRightRadiusPx = (cornerRadii?.bottomRight(layoutDirection) ?: bottomCornerRadius).toPx().coerceIn(0f, maxRadiusPx)
    val bottomLeftRadiusPx = (cornerRadii?.bottomLeft(layoutDirection) ?: bottomCornerRadius).toPx().coerceIn(0f, maxRadiusPx)
    val topCorner = CornerRadius(topLeftRadiusPx, topLeftRadiusPx)
    val insetPx = 1.dp.toPx()
    val hasAsymmetricCorners = hasAsymmetricCorners(
        topLeftRadiusPx = topLeftRadiusPx,
        topRightRadiusPx = topRightRadiusPx,
        bottomRightRadiusPx = bottomRightRadiusPx,
        bottomLeftRadiusPx = bottomLeftRadiusPx,
    )
    val outerPath = if (hasAsymmetricCorners) {
        asymmetricRoundRectPath(
            size = size,
            topLeftRadiusPx = topLeftRadiusPx,
            topRightRadiusPx = topRightRadiusPx,
            bottomRightRadiusPx = bottomRightRadiusPx,
            bottomLeftRadiusPx = bottomLeftRadiusPx,
        )
    } else {
        null
    }
    val innerPath = if (hasAsymmetricCorners) {
        asymmetricRoundRectPath(
            size = size,
            topLeftRadiusPx = topLeftRadiusPx,
            topRightRadiusPx = topRightRadiusPx,
            bottomRightRadiusPx = bottomRightRadiusPx,
            bottomLeftRadiusPx = bottomLeftRadiusPx,
            insetPx = insetPx,
        )
    } else {
        null
    }
    val agslShader: RuntimeShader? = if (glassEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        runCatching { RuntimeShader(LiquidGlassShaderSources.FRUTIGER_AERO_GLOSS_AGSL) }.getOrNull()
    } else {
        null
    }
    val upperGloss = frutigerAeroUpperGlossBrush(
        baseLuminance = ColorContrast.relativeLuminance(base),
        accent = accent,
        highlight = highlight,
    )
    onDrawBehind {
        drawFrutigerAeroGloss(
            agslShader = agslShader,
            base = effectiveBase,
            accent = accent,
            highlight = highlight,
            outerRimColor = outerRimColor,
            topRadiusPx = topLeftRadiusPx,
            topCorner = topCorner,
            insetPx = insetPx,
            outerPath = outerPath,
            innerPath = innerPath,
            upperGloss = upperGloss,
            drawRim = drawRim,
        )
    }
}

private fun frutigerAeroUpperGlossBrush(
    baseLuminance: Double,
    accent: Color,
    highlight: Color,
): Brush {
    val upperPeak = ColorContrast.aeroGlossUpperPeak(baseLuminance)
    val upperFloor = upperPeak * ColorContrast.AERO_GLOSS_HORIZON_RATIO
    val bottomPeak = ColorContrast.aeroGlossBottomPeak(baseLuminance)
    return Brush.verticalGradient(
        colorStops = arrayOf(
            0.0f to highlight.copy(alpha = upperPeak),
            0.47f to highlight.copy(alpha = upperFloor),
            0.49f to Color.Transparent,
            1.0f to accent.copy(alpha = bottomPeak),
        ),
    )
}

private fun DrawScope.drawFrutigerAeroGloss(
    agslShader: RuntimeShader?,
    base: Color,
    accent: Color,
    highlight: Color,
    outerRimColor: Color,
    topRadiusPx: Float,
    topCorner: CornerRadius,
    insetPx: Float,
    outerPath: Path?,
    innerPath: Path?,
    upperGloss: Brush,
    drawRim: Boolean = true,
) {
    val rimStroke = Stroke(width = insetPx)
    if (agslShader != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        drawContext.canvas.nativeCanvas.isHardwareAccelerated
    ) {
        agslShader.setFloatUniform("uResolution", size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f))
        agslShader.setFloatUniform("uBase", base.red, base.green, base.blue, base.alpha)
        agslShader.setFloatUniform("uAccent", accent.red, accent.green, accent.blue, accent.alpha)
        agslShader.setFloatUniform("uHighlight", highlight.red, highlight.green, highlight.blue, highlight.alpha)
        val shaderBrush = ShaderBrush(agslShader)
        if (outerPath != null) {
            drawPath(path = outerPath, brush = shaderBrush)
        } else {
            drawGlassRoundRect(brush = shaderBrush, cornerRadius = topCorner)
        }
    } else if (outerPath != null) {
        drawPath(path = outerPath, color = base)
        drawPath(path = outerPath, brush = upperGloss)
    } else {
        drawGlassRoundRect(color = base, cornerRadius = topCorner)
        drawGlassRoundRect(brush = upperGloss, cornerRadius = topCorner)
    }
    if (drawRim) {
        // Signature Aero inner glass highlight + contrast-verified single 1dp outer rim
        if (outerPath != null && innerPath != null) {
            drawPath(
                path = innerPath,
                color = highlight.copy(alpha = 0.42f),
                style = rimStroke,
            )
            drawPath(
                path = outerPath,
                color = outerRimColor,
                style = rimStroke,
            )
        } else {
            drawRoundRect(
                color = highlight.copy(alpha = 0.42f),
                topLeft = Offset(insetPx, insetPx),
                size = Size(
                    (size.width - 2f * insetPx).coerceAtLeast(0f),
                    (size.height - 2f * insetPx).coerceAtLeast(0f),
                ),
                cornerRadius = CornerRadius((topRadiusPx - insetPx).coerceAtLeast(0f)),
                style = rimStroke,
            )
            drawRoundRect(
                color = outerRimColor,
                cornerRadius = topCorner,
                style = rimStroke,
            )
        }
    }
}

/**
 * Luminance-clamped Frutiger Aero gloss weights and resolved base/rim colors shared by
 * [drawFrutigerAeroCanvasGloss] and [drawFrutigerAeroOrbGloss] so Canvas overlays match
 * [Modifier.frutigerAeroGloss] and pass WCAG 2.2 AA contrast across all palettes.
 */
@Immutable
internal data class FrutigerAeroGlossWeights(
    val effectiveBase: Color,
    val upperPeak: Float,
    val upperFloor: Float,
    val bottomPeak: Float,
    val outerRimColor: Color,
)

/**
 * Computes the opaque-aware base color, luminance-clamped upper specular / bottom aurora weights,
 * and WCAG-verified outer rim color for a Frutiger Aero Canvas overlay.
 */
internal fun resolveFrutigerAeroGlossWeights(
    base: Color,
    accent: Color,
    glassEnabled: Boolean,
): FrutigerAeroGlossWeights {
    val effectiveBase = resolveFrutigerAeroGlossBase(base, glassEnabled)
    val baseLum = ColorContrast.relativeLuminance(effectiveBase)
    val upperPeak = ColorContrast.aeroGlossUpperPeak(baseLum)
    return FrutigerAeroGlossWeights(
        effectiveBase = effectiveBase,
        upperPeak = upperPeak,
        upperFloor = upperPeak * ColorContrast.AERO_GLOSS_HORIZON_RATIO,
        bottomPeak = ColorContrast.aeroGlossBottomPeak(baseLum),
        outerRimColor = resolveFrutigerAeroOuterRimColor(effectiveBase, accent),
    )
}

/**
 * Shared `DrawScope` Frutiger Aero gloss helper for rounded-rectangle Canvas overlays
 * (nameplates, hover text pills, tooltips, and caption pills). Renders the Aero base fill,
 * luminance-clamped upper specular horizon gradient + bottom aurora glow, inner highlight rim,
 * and contrast-verified outer rim with zero `Path` or `RuntimeShader` allocations.
 */
internal fun DrawScope.drawFrutigerAeroCanvasGloss(
    topLeft: Offset,
    size: Size,
    cornerRadiusPx: Float,
    base: Color,
    accent: Color,
    highlight: Color,
    glassEnabled: Boolean = true,
    borderColor: Color? = null,
    borderWidthPx: Float = 1.dp.toPx(),
    drawRim: Boolean = true,
    alphaScale: Float = 1f,
) {
    val clampedScale = alphaScale.coerceIn(0f, 1f)
    if (size.width <= 0f || size.height <= 0f || clampedScale <= 0f) return

    val weights = resolveFrutigerAeroGlossWeights(
        base = base,
        accent = accent,
        glassEnabled = glassEnabled,
    )
    val effectiveBase = if (clampedScale < 1f) {
        weights.effectiveBase.copy(alpha = weights.effectiveBase.alpha * clampedScale)
    } else {
        weights.effectiveBase
    }
    val outerRimColor = (borderColor ?: weights.outerRimColor).let { rim ->
        if (clampedScale < 1f) rim.copy(alpha = rim.alpha * clampedScale) else rim
    }
    val maxRadiusPx = (minOf(size.width, size.height) * 0.5f).coerceAtLeast(0f)
    val clampedRadiusPx = cornerRadiusPx.coerceIn(0f, maxRadiusPx)
    val corner = CornerRadius(clampedRadiusPx, clampedRadiusPx)

    val glossBrush = Brush.verticalGradient(
        colorStops = arrayOf(
            0.0f to highlight.copy(alpha = weights.upperPeak * clampedScale),
            0.47f to highlight.copy(alpha = weights.upperFloor * clampedScale),
            0.49f to Color.Transparent,
            1.0f to accent.copy(alpha = weights.bottomPeak * clampedScale),
        ),
        startY = topLeft.y,
        endY = topLeft.y + size.height,
    )

    drawRoundRect(
        color = effectiveBase,
        topLeft = topLeft,
        size = size,
        cornerRadius = corner,
    )
    drawRoundRect(
        brush = glossBrush,
        topLeft = topLeft,
        size = size,
        cornerRadius = corner,
    )
    if (drawRim) {
        val insetPx = 1.dp.toPx()
        if (size.width > 2f * insetPx && size.height > 2f * insetPx) {
            drawRoundRect(
                color = highlight.copy(alpha = 0.42f * clampedScale),
                topLeft = Offset(topLeft.x + insetPx, topLeft.y + insetPx),
                size = Size(
                    (size.width - 2f * insetPx).coerceAtLeast(0f),
                    (size.height - 2f * insetPx).coerceAtLeast(0f),
                ),
                cornerRadius = CornerRadius((clampedRadiusPx - insetPx).coerceAtLeast(0f)),
                style = Stroke(width = insetPx),
            )
        }
        drawRoundRect(
            color = outerRimColor,
            topLeft = topLeft,
            size = size,
            cornerRadius = corner,
            style = Stroke(width = borderWidthPx),
        )
    }
}

/**
 * Pure, JVM-testable Liquid Glass visual and contrast tokens for rounded-rectangle Canvas overlays
 * (tooltips, projected world labels, speech/voice bubbles, and off-screen sound radar caption pills).
 */
@Immutable
internal data class LiquidGlassCanvasTokens(
    val fillTint: Color,
    val highlight: Color,
    val rimBorderColor: Color,
    val isLight: Boolean,
    val compositeEnvelope: List<Color>,
    val glassEnabled: Boolean,
)

/**
 * Resolves calibrated frosted tint, specular highlight, contrast envelope, and WCAG 2.1 AA
 * chrome rim border for Canvas overlays rendered under [SurfaceTreatment.FROSTED].
 *
 * When [glassEnabled] is `true`, applies any active palette overlay tint via
 * [ColorContrast.applyLiquidGlassOverlayTint], calibrates the translucent fill via
 * [ColorContrast.resolveLiquidGlassTint], and builds the full [ColorContrast.liquidGlassCompositeEnvelope]
 * over `#000000` and `#FFFFFF` viewports. When [glassEnabled] is `false`, collapses [fillTint]
 * alpha to `1.0f` and calibrates [rimBorderColor] against the opaque surface.
 */
internal fun resolveLiquidGlassCanvasTokens(
    baseTint: Color,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    extraColors: LinkpointColors? = null,
    glassEnabled: Boolean = true,
    alpha: Float = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
    refractionStrength: Float = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
    rimBorderBaseColor: Color = look.liquidGlassRimBorder,
): LiquidGlassCanvasTokens {
    val opaqueBase = baseTint.copy(alpha = 1f)
    val isLight = extraColors?.isLight ?: ColorContrast.isLightSurface(opaqueBase)
    val highlight = extraColors?.specularHighlight
        ?: ColorContrast.defaultLiquidGlassHighlight(colorScheme.onSurface, isLight)

    if (!glassEnabled || look.highContrast) {
        val opaqueEnvelope = listOf(opaqueBase)
        val rimBorder = ColorContrast.ensureMinContrastAgainstAll(
            fg = rimBorderBaseColor,
            backgrounds = opaqueEnvelope,
            minRatio = look.chromeFloor,
        )
        return LiquidGlassCanvasTokens(
            fillTint = opaqueBase,
            highlight = highlight,
            rimBorderColor = rimBorder,
            isLight = isLight,
            compositeEnvelope = opaqueEnvelope,
            glassEnabled = false,
        )
    }

    val overlaidBase = if (look.paletteOverlayEnabled) {
        ColorContrast.applyLiquidGlassOverlayTint(
            tint = opaqueBase,
            overlayColor = look.paletteOverlayColor,
            overlayOpacity = look.paletteOverlayOpacity,
            overlayBlendMode = look.paletteOverlayBlendMode,
        )
    } else {
        opaqueBase
    }
    val calibratedTint = ColorContrast.resolveLiquidGlassTint(
        baseTint = overlaidBase,
        alpha = alpha,
        highlight = highlight,
        isLight = isLight,
        refractionStrength = refractionStrength,
        minTextContrast = look.textFloor,
    )
    val compositeEnvelope = listOf(opaqueBase) + ColorContrast.liquidGlassCompositeEnvelope(
        tint = calibratedTint,
        highlight = highlight,
        isLight = isLight,
        refractionStrength = refractionStrength,
    )
    val rimBorder = ColorContrast.ensureMinContrastAgainstAll(
        fg = rimBorderBaseColor,
        backgrounds = compositeEnvelope,
        minRatio = look.chromeFloor,
    )
    return LiquidGlassCanvasTokens(
        fillTint = calibratedTint,
        highlight = highlight,
        rimBorderColor = rimBorder,
        isLight = isLight,
        compositeEnvelope = compositeEnvelope,
        glassEnabled = true,
    )
}

/**
 * Shared `DrawScope` Liquid Glass frosted frame helper for rounded-rectangle Canvas overlays
 * (tooltips, projected world labels, speech/voice bubbles, and off-screen sound radar caption pills).
 *
 * Renders the calibrated frosted tint fill, vertical upper specular meniscus + subtle bottom
 * caustic gradient, inner specular highlight stroke, and contrast-verified outer rim stroke with
 * zero `Path` or `RuntimeShader` allocations when [glassEnabled] is `true`. Collapses to an
 * opaque `1.0f` fill (scaled only by [alphaScale] for fade animations) when [glassEnabled] is `false`.
 */
internal fun DrawScope.drawLiquidGlassCanvasFrame(
    topLeft: Offset,
    size: Size,
    cornerRadiusPx: Float,
    fillTint: Color,
    highlight: Color,
    borderColor: Color,
    isLight: Boolean,
    glassEnabled: Boolean = true,
    borderWidthPx: Float = 1.dp.toPx(),
    drawRim: Boolean = true,
    alphaScale: Float = 1f,
) {
    val clampedScale = alphaScale.coerceIn(0f, 1f)
    if (size.width <= 0f || size.height <= 0f || clampedScale <= 0f) return

    val maxRadiusPx = (minOf(size.width, size.height) * 0.5f).coerceAtLeast(0f)
    val clampedRadiusPx = cornerRadiusPx.coerceIn(0f, maxRadiusPx)
    val corner = CornerRadius(clampedRadiusPx, clampedRadiusPx)
    val frameOutline = Outline.Rounded(
        RoundRect(
            left = topLeft.x,
            top = topLeft.y,
            right = topLeft.x + size.width,
            bottom = topLeft.y + size.height,
            cornerRadius = corner,
        ),
    )
    val effectiveBorder = if (clampedScale < 1f) {
        borderColor.copy(alpha = borderColor.alpha * clampedScale)
    } else {
        borderColor
    }

    if (!glassEnabled) {
        drawOutline(
            outline = frameOutline,
            color = fillTint.copy(alpha = clampedScale),
        )
        if (drawRim && borderWidthPx > 0f && effectiveBorder.alpha > 0f) {
            drawOutline(
                outline = frameOutline,
                color = effectiveBorder,
                style = Stroke(width = borderWidthPx),
            )
        }
        return
    }

    val effectiveFill = if (clampedScale < 1f) {
        fillTint.copy(alpha = fillTint.alpha * clampedScale)
    } else {
        fillTint
    }
    drawOutline(
        outline = frameOutline,
        color = effectiveFill,
    )

    val topSpecularAlpha = (if (isLight) 0.18f else 0.06f) * clampedScale
    val midSpecularAlpha = (if (isLight) 0.04f else 0.015f) * clampedScale
    val bottomCausticAlpha = (if (isLight) 0.06f else 0.03f) * clampedScale
    val specularBrush = Brush.verticalGradient(
        colorStops = arrayOf(
            0.0f to highlight.copy(alpha = topSpecularAlpha),
            0.28f to highlight.copy(alpha = midSpecularAlpha),
            0.62f to Color.Transparent,
            1.0f to highlight.copy(alpha = bottomCausticAlpha),
        ),
        startY = topLeft.y,
        endY = topLeft.y + size.height,
    )
    drawOutline(
        outline = frameOutline,
        brush = specularBrush,
    )

    if (drawRim) {
        val insetPx = 1.dp.toPx()
        if (size.width > 2f * insetPx && size.height > 2f * insetPx) {
            val innerStrokeAlpha = (if (isLight) 0.28f else 0.16f) * clampedScale
            val innerOutline = Outline.Rounded(
                RoundRect(
                    left = topLeft.x + insetPx,
                    top = topLeft.y + insetPx,
                    right = topLeft.x + size.width - insetPx,
                    bottom = topLeft.y + size.height - insetPx,
                    cornerRadius = CornerRadius((clampedRadiusPx - insetPx).coerceAtLeast(0f)),
                ),
            )
            drawOutline(
                outline = innerOutline,
                color = highlight.copy(alpha = innerStrokeAlpha),
                style = Stroke(width = insetPx),
            )
        }
        if (borderWidthPx > 0f && effectiveBorder.alpha > 0f) {
            drawOutline(
                outline = frameOutline,
                color = effectiveBorder,
                style = Stroke(width = borderWidthPx),
            )
        }
    }
}

/**
 * Shared `DrawScope` Frutiger Aero gloss helper for circular (`innerRadius == 0f`) and annular
 * (`innerRadius > 0f`) HUD controls (touch joystick disc & knob, radial pie menu ring, and
 * peripheral sound radar ring). Uses stroke-based annular geometry to avoid per-frame `Path`
 * allocations while matching [Modifier.frutigerAeroGloss] luminance-clamped highlights.
 */
internal fun DrawScope.drawFrutigerAeroOrbGloss(
    center: Offset,
    radius: Float,
    base: Color,
    accent: Color,
    highlight: Color,
    innerRadius: Float = 0f,
    glassEnabled: Boolean = true,
    borderColor: Color? = null,
    borderWidthPx: Float = 1.dp.toPx(),
    drawBase: Boolean = true,
    drawRim: Boolean = true,
    drawOuterRim: Boolean = true,
    alphaScale: Float = 1f,
) {
    val clampedScale = alphaScale.coerceIn(0f, 1f)
    if (radius <= 0f || clampedScale <= 0f) return

    val weights = resolveFrutigerAeroGlossWeights(
        base = base,
        accent = accent,
        glassEnabled = glassEnabled,
    )
    val effectiveBase = if (clampedScale < 1f) {
        weights.effectiveBase.copy(alpha = weights.effectiveBase.alpha * clampedScale)
    } else {
        weights.effectiveBase
    }
    val outerRimColor = (borderColor ?: weights.outerRimColor).let { rim ->
        if (clampedScale < 1f) rim.copy(alpha = rim.alpha * clampedScale) else rim
    }
    val glossBrush = Brush.verticalGradient(
        colorStops = arrayOf(
            0.0f to highlight.copy(alpha = weights.upperPeak * clampedScale),
            0.47f to highlight.copy(alpha = weights.upperFloor * clampedScale),
            0.49f to Color.Transparent,
            1.0f to accent.copy(alpha = weights.bottomPeak * clampedScale),
        ),
        startY = center.y - radius,
        endY = center.y + radius,
    )
    val insetPx = 1.dp.toPx()
    val clampedInner = innerRadius.coerceIn(0f, radius)

    if (clampedInner > 0f && clampedInner < radius) {
        val ringWidth = radius - clampedInner
        val midRadius = (radius + clampedInner) * 0.5f
        val ringStroke = Stroke(width = ringWidth)
        if (drawBase) {
            drawCircle(
                color = effectiveBase,
                radius = midRadius,
                center = center,
                style = ringStroke,
            )
        }
        drawCircle(
            brush = glossBrush,
            radius = midRadius,
            center = center,
            style = ringStroke,
        )
        if (drawRim) {
            if (ringWidth > 2f * insetPx) {
                drawCircle(
                    color = highlight.copy(alpha = 0.42f * clampedScale),
                    radius = (radius - insetPx).coerceAtLeast(clampedInner),
                    center = center,
                    style = Stroke(width = insetPx),
                )
            }
            if (drawOuterRim) {
                val rimStroke = Stroke(width = borderWidthPx)
                drawCircle(
                    color = outerRimColor,
                    radius = radius,
                    center = center,
                    style = rimStroke,
                )
                drawCircle(
                    color = outerRimColor,
                    radius = clampedInner,
                    center = center,
                    style = rimStroke,
                )
            }
        }
    } else {
        if (drawBase) {
            drawCircle(
                color = effectiveBase,
                radius = radius,
                center = center,
            )
        }
        drawCircle(
            brush = glossBrush,
            radius = radius,
            center = center,
        )
        if (drawRim) {
            if (radius > insetPx) {
                drawCircle(
                    color = highlight.copy(alpha = 0.42f * clampedScale),
                    radius = (radius - insetPx).coerceAtLeast(0f),
                    center = center,
                    style = Stroke(width = insetPx),
                )
            }
            if (drawOuterRim) {
                drawCircle(
                    color = outerRimColor,
                    radius = radius,
                    center = center,
                    style = Stroke(width = borderWidthPx),
                )
            }
        }
    }
}

/**
 * Theme-aware `Modifier.Node` overload for [frutigerAeroGloss] that resolves accent, highlight,
 * and [LocalGlassEffectsEnabled] from the active theme in the draw phase.
 */
fun Modifier.frutigerAeroGloss(
    cornerRadius: Dp = FRUTIGER_AERO_GLOSS_DEFAULT_CORNER_RADIUS,
    tint: Color,
    bottomCornerRadius: Dp = cornerRadius,
    drawRim: Boolean = true,
    cornerRadii: SurfaceCornerRadii? = null,
): Modifier = this then ThemedFrutigerAeroGlossElement(
    cornerRadius = cornerRadius,
    tint = tint,
    bottomCornerRadius = bottomCornerRadius,
    drawRim = drawRim,
    cornerRadii = cornerRadii,
)

private data class ThemedFrutigerAeroGlossElement(
    val cornerRadius: Dp,
    val tint: Color,
    val bottomCornerRadius: Dp,
    val drawRim: Boolean,
    val cornerRadii: SurfaceCornerRadii?,
) : ModifierNodeElement<ThemedFrutigerAeroGlossNode>() {

    override fun create(): ThemedFrutigerAeroGlossNode = ThemedFrutigerAeroGlossNode(
        cornerRadius = cornerRadius,
        tint = tint,
        bottomCornerRadius = bottomCornerRadius,
        drawRim = drawRim,
        cornerRadii = cornerRadii,
    )

    override fun update(node: ThemedFrutigerAeroGlossNode) {
        node.update(
            cornerRadius = cornerRadius,
            tint = tint,
            bottomCornerRadius = bottomCornerRadius,
            drawRim = drawRim,
            cornerRadii = cornerRadii,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "frutigerAeroGloss"
        properties["cornerRadius"] = cornerRadius
        properties["tint"] = tint
        properties["bottomCornerRadius"] = bottomCornerRadius
        properties["drawRim"] = drawRim
        if (cornerRadii != null) {
            properties["cornerRadii"] = cornerRadii
        }
    }
}

private class ThemedFrutigerAeroGlossNode(
    private var cornerRadius: Dp,
    private var tint: Color,
    private var bottomCornerRadius: Dp,
    private var drawRim: Boolean,
    private var cornerRadii: SurfaceCornerRadii?,
) : Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {

    private var cachedAgslShader: RuntimeShader? = null
    private var shaderInitialized: Boolean = false
    private var cachedUpperGloss: Brush? = null
    private var cachedTint: Color = Color.Unspecified
    private var cachedAccent: Color = Color.Unspecified
    private var cachedHighlight: Color = Color.Unspecified
    private var cachedPathSize: Size = Size.Unspecified
    private var cachedTopLeftRadiusPx: Float = Float.NaN
    private var cachedTopRightRadiusPx: Float = Float.NaN
    private var cachedBottomRightRadiusPx: Float = Float.NaN
    private var cachedBottomLeftRadiusPx: Float = Float.NaN
    private var cachedInsetPx: Float = Float.NaN
    private var cachedOuterPath: Path? = null
    private var cachedInnerPath: Path? = null

    fun update(
        cornerRadius: Dp,
        tint: Color,
        bottomCornerRadius: Dp,
        drawRim: Boolean,
        cornerRadii: SurfaceCornerRadii?,
    ) {
        val changed = this.cornerRadius != cornerRadius ||
            this.tint != tint ||
            this.bottomCornerRadius != bottomCornerRadius ||
            this.drawRim != drawRim ||
            this.cornerRadii != cornerRadii
        this.cornerRadius = cornerRadius
        this.tint = tint
        this.bottomCornerRadius = bottomCornerRadius
        this.drawRim = drawRim
        this.cornerRadii = cornerRadii
        if (changed && isAttached) {
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        val cs = currentValueOf(LocalLinkpointColorScheme)
        val glassEnabled = currentValueOf(LocalGlassEffectsEnabled)
        val (accent, highlight) = resolveFrutigerAeroGlossColors(cs)
        val maxRadiusPx = (size.minDimension / 2f).coerceAtLeast(0f)
        val topLeftRadiusPx = (cornerRadii?.topLeft(layoutDirection) ?: cornerRadius).toPx().coerceIn(0f, maxRadiusPx)
        val topRightRadiusPx = (cornerRadii?.topRight(layoutDirection) ?: cornerRadius).toPx().coerceIn(0f, maxRadiusPx)
        val bottomRightRadiusPx = (cornerRadii?.bottomRight(layoutDirection) ?: bottomCornerRadius).toPx().coerceIn(0f, maxRadiusPx)
        val bottomLeftRadiusPx = (cornerRadii?.bottomLeft(layoutDirection) ?: bottomCornerRadius).toPx().coerceIn(0f, maxRadiusPx)
        val topCorner = CornerRadius(topLeftRadiusPx, topLeftRadiusPx)
        val insetPx = 1.dp.toPx()
        val hasAsymmetricCorners = hasAsymmetricCorners(
            topLeftRadiusPx = topLeftRadiusPx,
            topRightRadiusPx = topRightRadiusPx,
            bottomRightRadiusPx = bottomRightRadiusPx,
            bottomLeftRadiusPx = bottomLeftRadiusPx,
        )

        val (outerPath, innerPath) = if (hasAsymmetricCorners) {
            if (cachedOuterPath == null ||
                cachedInnerPath == null ||
                cachedPathSize != size ||
                cachedTopLeftRadiusPx != topLeftRadiusPx ||
                cachedTopRightRadiusPx != topRightRadiusPx ||
                cachedBottomRightRadiusPx != bottomRightRadiusPx ||
                cachedBottomLeftRadiusPx != bottomLeftRadiusPx ||
                cachedInsetPx != insetPx
            ) {
                cachedOuterPath = asymmetricRoundRectPath(
                    size = size,
                    topLeftRadiusPx = topLeftRadiusPx,
                    topRightRadiusPx = topRightRadiusPx,
                    bottomRightRadiusPx = bottomRightRadiusPx,
                    bottomLeftRadiusPx = bottomLeftRadiusPx,
                )
                cachedInnerPath = asymmetricRoundRectPath(
                    size = size,
                    topLeftRadiusPx = topLeftRadiusPx,
                    topRightRadiusPx = topRightRadiusPx,
                    bottomRightRadiusPx = bottomRightRadiusPx,
                    bottomLeftRadiusPx = bottomLeftRadiusPx,
                    insetPx = insetPx,
                )
                cachedPathSize = size
                cachedTopLeftRadiusPx = topLeftRadiusPx
                cachedTopRightRadiusPx = topRightRadiusPx
                cachedBottomRightRadiusPx = bottomRightRadiusPx
                cachedBottomLeftRadiusPx = bottomLeftRadiusPx
                cachedInsetPx = insetPx
            }
            cachedOuterPath to cachedInnerPath
        } else {
            null to null
        }

        val agslShader = if (glassEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (!shaderInitialized) {
                cachedAgslShader = runCatching { RuntimeShader(LiquidGlassShaderSources.FRUTIGER_AERO_GLOSS_AGSL) }.getOrNull()
                shaderInitialized = true
            }
            cachedAgslShader
        } else {
            null
        }

        val upperGloss = if (cachedUpperGloss == null ||
            cachedTint != tint ||
            cachedAccent != accent ||
            cachedHighlight != highlight
        ) {
            frutigerAeroUpperGlossBrush(
                baseLuminance = ColorContrast.relativeLuminance(tint),
                accent = accent,
                highlight = highlight,
            ).also {
                cachedUpperGloss = it
                cachedTint = tint
                cachedAccent = accent
                cachedHighlight = highlight
            }
        } else {
            cachedUpperGloss!!
        }

        val effectiveBase = resolveFrutigerAeroGlossBase(tint, glassEnabled)
        val outerRimColor = resolveFrutigerAeroOuterRimColor(effectiveBase, accent)
        drawFrutigerAeroGloss(
            agslShader = agslShader,
            base = effectiveBase,
            accent = accent,
            highlight = highlight,
            outerRimColor = outerRimColor,
            topRadiusPx = topLeftRadiusPx,
            topCorner = topCorner,
            insetPx = insetPx,
            outerPath = outerPath,
            innerPath = innerPath,
            upperGloss = upperGloss,
            drawRim = drawRim,
        )
        drawContent()
    }
}

/**
 * Renders classic Mac OS X Jaguar/Panther horizontal brushed pinstripe texture over [base].
 *
 * When [base] or [stripeColor] is omitted, resolves the active theme's `surfaceContainerHigh`
 * and `onSurface` tokens dynamically from [LocalLinkpointColorScheme].
 */
fun Modifier.macAquaPinstripe(
    base: Color? = null,
    stripeColor: Color? = null,
): Modifier = this then ThemedMacAquaPinstripeElement(
    base = base,
    stripeColor = stripeColor,
)

private fun DrawScope.drawMacAquaPinstripe(
    base: Color,
    stripeColor: Color,
) {
    drawRect(color = base)
    val step = 3.dp.toPx().coerceAtLeast(3f)
    var y = 0f
    while (y < size.height) {
        drawLine(
            color = stripeColor.copy(alpha = ColorContrast.MAC_AQUA_PINSTRIPE_ALPHA),
            start = Offset(0f, y),
            end = Offset(size.width, y),
            strokeWidth = 1.dp.toPx().coerceAtLeast(1f),
        )
        y += step
    }
}

private data class ThemedMacAquaPinstripeElement(
    val base: Color? = null,
    val stripeColor: Color? = null,
) : ModifierNodeElement<ThemedMacAquaPinstripeNode>() {

    override fun create(): ThemedMacAquaPinstripeNode = ThemedMacAquaPinstripeNode(
        base = base,
        stripeColor = stripeColor,
    )

    override fun update(node: ThemedMacAquaPinstripeNode) {
        node.base = base
        node.stripeColor = stripeColor
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "macAquaPinstripe"
        properties["base"] = base
        properties["stripeColor"] = stripeColor
    }
}

private class ThemedMacAquaPinstripeNode(
    var base: Color?,
    var stripeColor: Color?,
) : Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {

    override fun ContentDrawScope.draw() {
        val cs = currentValueOf(LocalLinkpointColorScheme)
        val policy = MacAquaAccessibilityPolicy.from(
            highContrast = currentValueOf(LocalHighContrastEnabled),
            glassEnabled = currentValueOf(LocalGlassEffectsEnabled),
        )
        val resolvedBase = base ?: cs.surfaceContainerHigh
        if (policy.allowPinstripe) {
            drawMacAquaPinstripe(
                base = resolvedBase,
                stripeColor = stripeColor ?: cs.onSurface,
            )
        } else {
            drawRect(color = resolvedBase.copy(alpha = 1f))
        }
        drawContent()
    }
}

/**
 * Resolved color stops for [drawMacAquaGel]. Extracted as an internal pure-value helper
 * so JVM unit tests can assert exact alpha scaling and reduced-effects fallback without a GPU.
 */
@Immutable
internal data class MacAquaGelPalette(
    val bodyStops: List<Pair<Float, Color>>,
    val specularStops: List<Color>,
    val bottomBounceStops: List<Color>,
    val flatFillColor: Color?,
)

/**
 * Luminance-safe resolved styling for Mac OS X Aqua liquid-gel capsules, controls, and chrome.
 *
 * Light containers (`relativeLuminance >= 0.45`) are grounded and their specular highlight alpha
 * is attenuated so foreground glyphs and labels maintain [ColorContrast.WCAG_AA_CHROME] or
 * [ColorContrast.WCAG_AA_TEXT] contrast over both [base] and the upper [specularPeakSurface].
 */
@Immutable
internal data class MacAquaGelStyle(
    val base: Color,
    val highlight: Color,
    val contentColor: Color?,
    val specularPeakSurface: Color,
    val cornerRadius: Dp,
)

/**
 * Computes the worst-case opaque composited surface color at the upper specular crescent peak
 * (`0.46f * baseAlpha * highlightAlpha`) of [macAquaGelColorStops].
 */
internal fun macAquaGelSpecularPeak(
    base: Color,
    highlight: Color,
    glassEnabled: Boolean = true,
): Color {
    val opaqueBase = base.copy(alpha = 1f)
    if (!glassEnabled) return opaqueBase
    val baseAlpha = base.alpha.coerceIn(0f, 1f)
    val highlightScale = baseAlpha * highlight.alpha.coerceIn(0f, 1f)
    val peakAlpha = (0.46f * highlightScale).coerceIn(0f, 1f)
    return ColorContrast.blend(opaqueBase, highlight.copy(alpha = 1f), peakAlpha)
}

/**
 * Shared luminance-safe resolver for Mac OS X Aqua gel containers (buttons, native controls,
 * segmented tabs, and HUD chips).
 *
 * Grounds light containers (`relativeLuminance >= 0.45`), deepens pressed states, and—when
 * [foreground] is supplied—selects a legible [MacAquaGelStyle.contentColor] via
 * [ColorContrast.bestOnColor] and attenuates [MacAquaGelStyle.highlight] alpha whenever contrast
 * against the upper specular crescent peak drops below [minContrastRatio].
 */
internal fun resolveMacAquaGelStyle(
    containerColor: Color,
    primary: Color,
    scrim: Color,
    specularHighlight: Color,
    foreground: Color? = null,
    alternateForeground: Color? = null,
    minContrastRatio: Double,
    pressed: Boolean = false,
    cornerRadius: Dp = 999.dp,
    allowSpecular: Boolean = true,
): MacAquaGelStyle {
    val baseAlpha = containerColor.alpha.coerceIn(0f, 1f)
    val opaqueContainer = containerColor.copy(alpha = 1f)
    val opaquePrimary = primary.copy(alpha = 1f)
    val opaqueScrim = scrim.copy(alpha = 1f)
    val containerLuminance = ColorContrast.relativeLuminance(opaqueContainer)
    val isLightContainer = containerLuminance >= 0.45

    val groundedBase = if (isLightContainer) {
        if (opaqueContainer != opaquePrimary && ColorContrast.relativeLuminance(opaquePrimary) < containerLuminance) {
            ColorContrast.blend(opaqueContainer, opaquePrimary, 0.16f)
        } else {
            ColorContrast.blend(opaqueContainer, opaqueScrim, 0.12f)
        }
    } else {
        opaqueContainer
    }
    val pressedBase = if (pressed) {
        ColorContrast.blend(groundedBase, opaqueScrim, if (isLightContainer) 0.10f else 0.18f)
    } else {
        groundedBase
    }
    val resolvedBase = if (baseAlpha < 1f) {
        pressedBase.copy(alpha = baseAlpha)
    } else {
        pressedBase
    }

    val baseHighlightAlpha = if (!allowSpecular) {
        0f
    } else if (isLightContainer) {
        specularHighlight.alpha * 0.50f
    } else {
        specularHighlight.alpha
    }
    val initialHighlightAlpha = (if (pressed) baseHighlightAlpha * 0.60f else baseHighlightAlpha).coerceIn(0f, 1f)

    val resolvedForeground = foreground?.let { preferred ->
        ColorContrast.bestOnColor(
            container = pressedBase,
            preferred = preferred,
            alternate = alternateForeground,
            minRatio = minContrastRatio,
        )
    }

    val resolvedHighlightAlpha = if (allowSpecular && resolvedForeground != null && initialHighlightAlpha > 0f) {
        val initialPeak = macAquaGelSpecularPeak(
            base = resolvedBase,
            highlight = specularHighlight.copy(alpha = initialHighlightAlpha),
        )
        if (ColorContrast.contrastRatio(resolvedForeground, initialPeak) >= minContrastRatio) {
            initialHighlightAlpha
        } else {
            var lo = 0f
            var hi = initialHighlightAlpha
            repeat(16) {
                val mid = (lo + hi) * 0.5f
                val candidatePeak = macAquaGelSpecularPeak(
                    base = resolvedBase,
                    highlight = specularHighlight.copy(alpha = mid),
                )
                if (ColorContrast.contrastRatio(resolvedForeground, candidatePeak) >= minContrastRatio) {
                    lo = mid
                } else {
                    hi = mid
                }
            }
            lo
        }
    } else {
        initialHighlightAlpha
    }

    val adjustedHighlight = specularHighlight.copy(alpha = resolvedHighlightAlpha.coerceIn(0f, 1f))
    val peakSurface = macAquaGelSpecularPeak(
        base = resolvedBase,
        highlight = adjustedHighlight,
        glassEnabled = allowSpecular,
    )

    return MacAquaGelStyle(
        base = resolvedBase,
        highlight = adjustedHighlight,
        contentColor = resolvedForeground,
        specularPeakSurface = peakSurface,
        cornerRadius = cornerRadius,
    )
}

internal fun macAquaGelColorStops(
    base: Color,
    highlight: Color,
    glassEnabled: Boolean,
): MacAquaGelPalette {
    if (!glassEnabled) {
        return MacAquaGelPalette(
            bodyStops = emptyList(),
            specularStops = emptyList(),
            bottomBounceStops = emptyList(),
            flatFillColor = base,
        )
    }
    val baseAlpha = base.alpha.coerceIn(0f, 1f)
    val highlightScale = baseAlpha * highlight.alpha.coerceIn(0f, 1f)
    return MacAquaGelPalette(
        bodyStops = listOf(
            0.0f to base.copy(alpha = baseAlpha * 0.96f),
            0.55f to base,
            1.0f to base.copy(alpha = baseAlpha * 0.88f),
        ),
        specularStops = listOf(
            highlight.copy(alpha = 0.46f * highlightScale),
            highlight.copy(alpha = 0.04f * highlightScale),
        ),
        bottomBounceStops = listOf(
            Color.Transparent,
            highlight.copy(alpha = 0.18f * highlightScale),
        ),
        flatFillColor = null,
    )
}

/**
 * Renders an authentic Mac OS X Aqua liquid-gel capsule fill with top specular crescent
 * and bottom internal caustic sheen, honoring [LocalGlassEffectsEnabled] in the draw phase.
 */
fun Modifier.macAquaGel(
    base: Color,
    highlight: Color,
    cornerRadius: Dp = 999.dp,
): Modifier = this then ThemedMacAquaGelElement(
    tint = base,
    highlight = highlight,
    cornerRadius = cornerRadius,
)

private fun DrawScope.drawMacAquaGel(
    base: Color,
    highlight: Color,
    cornerRadius: Dp,
    glassEnabled: Boolean = true,
    isChamfered: Boolean = false,
) {
    val r = cornerRadius.toPx().coerceAtMost(minOf(size.width, size.height) * 0.5f)
    val palette = macAquaGelColorStops(
        base = base,
        highlight = highlight,
        glassEnabled = glassEnabled,
    )
    val bodyOutline = Outline.Rounded(
        RoundRect(
            left = 0f,
            top = 0f,
            right = size.width,
            bottom = size.height,
            cornerRadius = CornerRadius(r, r),
        ),
    )
    val flatFill = palette.flatFillColor
    if (flatFill != null) {
        if (isChamfered) {
            drawRect(color = flatFill)
        } else {
            drawOutline(
                outline = bodyOutline,
                color = flatFill,
            )
        }
        return
    }
    if (isChamfered) {
        drawRect(brush = Brush.verticalGradient(colorStops = palette.bodyStops.toTypedArray()))
        return
    }
    drawOutline(
        outline = bodyOutline,
        brush = Brush.verticalGradient(
            colorStops = palette.bodyStops.toTypedArray(),
        ),
    )
    // Upper gel crescent highlight
    val insetX = (size.width * 0.08f).coerceAtLeast(3f)
    val capH = (size.height * 0.44f).coerceAtLeast(4f)
    val capTop = 1.5.dp.toPx()
    val capWidth = (size.width - insetX * 2f).coerceAtLeast(0f)
    drawOutline(
        outline = Outline.Rounded(
            RoundRect(
                left = insetX,
                top = capTop,
                right = insetX + capWidth,
                bottom = capTop + capH,
                cornerRadius = CornerRadius(capH * 0.5f, capH * 0.5f),
            ),
        ),
        brush = Brush.verticalGradient(palette.specularStops),
    )
    // Subtle bottom internal light bounce
    drawOutline(
        outline = bodyOutline,
        brush = Brush.verticalGradient(
            palette.bottomBounceStops,
            startY = size.height * 0.6f,
            endY = size.height,
        ),
    )
}

/**
 * Computes the worst-case opaque background surface envelope for a Mac OS X Aqua porcelain
 * Canvas overlay frame, including the grounded base fill, upper porcelain highlight crown,
 * optional [specularPeak], lower luminance falloff, and (when translucent and [glassEnabled]
 * is `true`) composited black and white 3D viewport backdrops.
 */
internal fun resolveMacAquaPorcelainEnvelope(
    fill: Color,
    highlight: Color,
    shadow: Color,
    specularPeak: Color = fill.copy(alpha = 1f),
    isLight: Boolean,
    glassEnabled: Boolean,
): List<Color> {
    val opaqueBase = fill.copy(alpha = 1f)
    if (!glassEnabled) {
        return listOf(opaqueBase)
    }
    val opaqueHighlight = highlight.copy(alpha = 1f)
    val opaqueShadow = shadow.copy(alpha = 1f)
    val topHighlightAlpha = if (isLight) {
        ColorContrast.AQUA_PORCELAIN_LIGHT_HIGHLIGHT_ALPHA
    } else {
        ColorContrast.AQUA_PORCELAIN_DARK_HIGHLIGHT_ALPHA
    }
    val bottomShadowAlpha = if (isLight) {
        ColorContrast.AQUA_PORCELAIN_LIGHT_SHADOW_ALPHA
    } else {
        ColorContrast.AQUA_PORCELAIN_DARK_SHADOW_ALPHA
    }
    val baseAlpha = fill.alpha.coerceIn(0f, 1f)
    return buildList {
        add(opaqueBase)
        add(specularPeak.copy(alpha = 1f))
        add(ColorContrast.blend(opaqueBase, opaqueHighlight, topHighlightAlpha))
        add(ColorContrast.blend(opaqueBase, opaqueShadow, bottomShadowAlpha))
        if (baseAlpha < 1f) {
            val overBlack = ColorContrast.compositeOver(fill, ColorContrast.BLACK)
            val overWhite = ColorContrast.compositeOver(fill, ColorContrast.WHITE)
            add(overBlack)
            add(overWhite)
            add(ColorContrast.blend(overBlack, opaqueHighlight, topHighlightAlpha))
            add(ColorContrast.blend(overWhite, opaqueHighlight, topHighlightAlpha))
            add(ColorContrast.blend(overBlack, opaqueShadow, bottomShadowAlpha))
            add(ColorContrast.blend(overWhite, opaqueShadow, bottomShadowAlpha))
        }
    }
}

/**
 * Shared `DrawScope` Mac OS X Aqua brushed porcelain frame helper for rounded-rectangle Canvas
 * overlays (hover tooltips, projected world labels, speech/voice bubbles, and off-screen sound
 * radar caption pills).
 *
 * Paints a soft top porcelain highlight crown, gentle bottom luminance falloff, subtle inset
 * hairline rim, and contrast-verified outer border stroke with zero per-frame `Path` allocations
 * when [glassEnabled] is `true`. Collapses to an opaque `1.0f` flat fill (scaled only by
 * [alphaScale]) when [glassEnabled] is `false`.
 */
internal fun DrawScope.drawMacAquaPorcelainCanvasFrame(
    topLeft: Offset,
    size: Size,
    cornerRadiusPx: Float,
    fillColor: Color,
    highlight: Color,
    shadow: Color,
    borderColor: Color,
    isLight: Boolean,
    glassEnabled: Boolean = true,
    borderWidthPx: Float = 1.dp.toPx(),
    drawRim: Boolean = true,
    alphaScale: Float = 1f,
) {
    val clampedScale = alphaScale.coerceIn(0f, 1f)
    if (size.width <= 0f || size.height <= 0f || clampedScale <= 0f) return

    val maxRadiusPx = (minOf(size.width, size.height) * 0.5f).coerceAtLeast(0f)
    val clampedRadiusPx = cornerRadiusPx.coerceIn(0f, maxRadiusPx)
    val corner = CornerRadius(clampedRadiusPx, clampedRadiusPx)
    val frameOutline = Outline.Rounded(
        RoundRect(
            left = topLeft.x,
            top = topLeft.y,
            right = topLeft.x + size.width,
            bottom = topLeft.y + size.height,
            cornerRadius = corner,
        ),
    )
    val effectiveBorder = if (clampedScale < 1f) {
        borderColor.copy(alpha = borderColor.alpha * clampedScale)
    } else {
        borderColor
    }

    if (!glassEnabled) {
        drawOutline(
            outline = frameOutline,
            color = fillColor.copy(alpha = clampedScale),
        )
        if (drawRim && borderWidthPx > 0f && effectiveBorder.alpha > 0f) {
            drawOutline(
                outline = frameOutline,
                color = effectiveBorder,
                style = Stroke(width = borderWidthPx),
            )
        }
        return
    }

    val effectiveFill = if (clampedScale < 1f) {
        fillColor.copy(alpha = fillColor.alpha * clampedScale)
    } else {
        fillColor
    }
    drawOutline(
        outline = frameOutline,
        color = effectiveFill,
    )

    val topAlpha = (if (isLight) 0.16f else 0.08f) * clampedScale
    val midAlpha = (if (isLight) 0.04f else 0.02f) * clampedScale
    val bottomShadowAlpha = (if (isLight) 0.04f else 0.08f) * clampedScale
    val porcelainBrush = Brush.verticalGradient(
        colorStops = arrayOf(
            0.0f to highlight.copy(alpha = topAlpha),
            0.24f to highlight.copy(alpha = midAlpha),
            0.55f to Color.Transparent,
            1.0f to shadow.copy(alpha = bottomShadowAlpha),
        ),
        startY = topLeft.y,
        endY = topLeft.y + size.height,
    )
    drawOutline(
        outline = frameOutline,
        brush = porcelainBrush,
    )

    if (drawRim) {
        val insetPx = 1.dp.toPx()
        if (size.width > 2f * insetPx && size.height > 2f * insetPx) {
            val innerRimAlpha = (if (isLight) 0.55f else 0.22f) * clampedScale
            val innerOutline = Outline.Rounded(
                RoundRect(
                    left = topLeft.x + insetPx,
                    top = topLeft.y + insetPx,
                    right = topLeft.x + size.width - insetPx,
                    bottom = topLeft.y + size.height - insetPx,
                    cornerRadius = CornerRadius((clampedRadiusPx - insetPx).coerceAtLeast(0f)),
                ),
            )
            drawOutline(
                outline = innerOutline,
                color = highlight.copy(alpha = innerRimAlpha),
                style = Stroke(width = insetPx),
            )
        }
        if (borderWidthPx > 0f && effectiveBorder.alpha > 0f) {
            drawOutline(
                outline = frameOutline,
                color = effectiveBorder,
                style = Stroke(width = borderWidthPx),
            )
        }
    }
}

/**
 * Shared `DrawScope` Mac OS X Aqua liquid-gel circular orb helper for round HUD controls
 * (touch joystick thumbstick knob and circular gel accents) reusing [macAquaGelColorStops].
 * Collapses to an opaque `1.0f` flat circle fill (scaled only by [alphaScale]) when
 * [glassEnabled] is `false`.
 */
internal fun DrawScope.drawMacAquaGelOrb(
    center: Offset,
    radius: Float,
    base: Color,
    highlight: Color,
    glassEnabled: Boolean = true,
    borderColor: Color? = null,
    borderWidthPx: Float = 1.dp.toPx(),
    drawBase: Boolean = true,
    drawRim: Boolean = true,
    alphaScale: Float = 1f,
) {
    val clampedScale = alphaScale.coerceIn(0f, 1f)
    if (radius <= 0f || clampedScale <= 0f) return

    val effectiveBase = if (!glassEnabled) {
        base.copy(alpha = clampedScale)
    } else if (clampedScale < 1f) {
        base.copy(alpha = base.alpha * clampedScale)
    } else {
        base
    }
    val effectiveBorder = borderColor?.let { rim ->
        if (clampedScale < 1f) rim.copy(alpha = rim.alpha * clampedScale) else rim
    }
    val palette = macAquaGelColorStops(
        base = effectiveBase,
        highlight = highlight,
        glassEnabled = glassEnabled,
    )
    val flatFill = palette.flatFillColor
    if (flatFill != null) {
        if (drawBase) {
            drawCircle(
                color = flatFill,
                radius = radius,
                center = center,
            )
        }
        if (drawRim && effectiveBorder != null && borderWidthPx > 0f && effectiveBorder.alpha > 0f) {
            drawCircle(
                color = effectiveBorder,
                radius = radius,
                center = center,
                style = Stroke(width = borderWidthPx),
            )
        }
        return
    }

    if (drawBase) {
        drawCircle(
            brush = Brush.verticalGradient(
                colorStops = palette.bodyStops.toTypedArray(),
                startY = center.y - radius,
                endY = center.y + radius,
            ),
            radius = radius,
            center = center,
        )
    }

    // Upper gel crescent highlight inside the orb
    val crescentWidth = radius * 1.24f
    val crescentHeight = radius * 0.72f
    val crescentTop = center.y - radius + radius * 0.12f
    drawOval(
        brush = Brush.verticalGradient(
            colors = palette.specularStops,
            startY = crescentTop,
            endY = crescentTop + crescentHeight,
        ),
        topLeft = Offset(center.x - crescentWidth * 0.5f, crescentTop),
        size = Size(crescentWidth, crescentHeight),
    )

    // Subtle bottom internal light bounce
    drawCircle(
        brush = Brush.verticalGradient(
            colors = palette.bottomBounceStops,
            startY = center.y + radius * 0.15f,
            endY = center.y + radius,
        ),
        radius = radius,
        center = center,
    )

    if (drawRim) {
        val insetPx = 1.dp.toPx()
        if (radius > insetPx * 2f) {
            drawCircle(
                color = highlight.copy(alpha = 0.28f * clampedScale),
                radius = radius - insetPx,
                center = center,
                style = Stroke(width = insetPx),
            )
        }
        if (effectiveBorder != null && borderWidthPx > 0f && effectiveBorder.alpha > 0f) {
            drawCircle(
                color = effectiveBorder,
                radius = radius,
                center = center,
                style = Stroke(width = borderWidthPx),
            )
        }
    }
}

/**
 * Convenience overload for [macAquaGel] with a single [tint] color and semantic specular highlight.
 */
fun Modifier.macAquaGel(
    tint: Color,
    cornerRadius: Dp = 999.dp,
): Modifier = this then ThemedMacAquaGelElement(
    tint = tint,
    highlight = null,
    cornerRadius = cornerRadius,
)

private data class ThemedMacAquaGelElement(
    val tint: Color,
    val highlight: Color?,
    val cornerRadius: Dp,
) : ModifierNodeElement<ThemedMacAquaGelNode>() {

    override fun create(): ThemedMacAquaGelNode = ThemedMacAquaGelNode(
        tint = tint,
        highlight = highlight,
        cornerRadius = cornerRadius,
    )

    override fun update(node: ThemedMacAquaGelNode) {
        node.update(
            tint = tint,
            highlight = highlight,
            cornerRadius = cornerRadius,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "macAquaGel"
        properties["tint"] = tint
        if (highlight != null) {
            properties["highlight"] = highlight
        }
        properties["cornerRadius"] = cornerRadius
    }
}

private class ThemedMacAquaGelNode(
    private var tint: Color,
    private var highlight: Color?,
    private var cornerRadius: Dp,
) : Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {

    fun update(
        tint: Color,
        highlight: Color?,
        cornerRadius: Dp,
    ) {
        val changed = this.tint != tint ||
            this.highlight != highlight ||
            this.cornerRadius != cornerRadius
        this.tint = tint
        this.highlight = highlight
        this.cornerRadius = cornerRadius
        if (changed && isAttached) {
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        val resolvedHighlight = highlight ?: currentValueOf(LocalLinkpoint).specularHighlight
        val policy = MacAquaAccessibilityPolicy.from(
            highContrast = currentValueOf(LocalHighContrastEnabled),
            glassEnabled = currentValueOf(LocalGlassEffectsEnabled),
        )
        val effectiveBase = if (policy.forceOpaqueContainer && tint != Color.Transparent) {
            tint.copy(alpha = 1f)
        } else {
            tint
        }
        drawMacAquaGel(
            base = effectiveBase,
            highlight = resolvedHighlight,
            cornerRadius = cornerRadius,
            glassEnabled = policy.allowGelSpecular,
        )
        drawContent()
    }
}

/**
 * Resolved sheen parameters for [Modifier.macAquaPorcelainSurface]. Extracted as an internal
 * pure-value helper so unit tests can assert luminance-aware crown, falloff, and rim alphas
 * directly against [ColorContrast.aquaPorcelainCompositeEnvelope].
 */
@Immutable
internal data class MacAquaPorcelainSheenSpec(
    val isLightBackdrop: Boolean,
    val highlightColor: Color,
    val shadowColor: Color,
    val crownHighlightAlpha: Float,
    val midHighlightAlpha: Float,
    val bottomShadowAlpha: Float,
    val topRimAlpha: Float,
)

internal fun resolveMacAquaPorcelainSheenSpec(
    containerColor: Color,
    fallbackIsLight: Boolean,
    colorScheme: ColorScheme,
    specularHighlight: Color,
): MacAquaPorcelainSheenSpec {
    val isLightBackdrop = if (containerColor != Color.Unspecified && containerColor != Color.Transparent) {
        ColorContrast.isLightSurface(containerColor)
    } else {
        fallbackIsLight
    }
    return MacAquaPorcelainSheenSpec(
        isLightBackdrop = isLightBackdrop,
        highlightColor = ColorContrast.aquaPorcelainHighlightFor(
            colorScheme = colorScheme,
            isLightBackdrop = isLightBackdrop,
            specularHighlight = specularHighlight,
        ),
        shadowColor = colorScheme.scrim,
        crownHighlightAlpha = if (isLightBackdrop) {
            ColorContrast.AQUA_PORCELAIN_LIGHT_HIGHLIGHT_ALPHA
        } else {
            ColorContrast.AQUA_PORCELAIN_DARK_HIGHLIGHT_ALPHA
        },
        midHighlightAlpha = if (isLightBackdrop) {
            ColorContrast.AQUA_PORCELAIN_LIGHT_MID_HIGHLIGHT_ALPHA
        } else {
            ColorContrast.AQUA_PORCELAIN_DARK_MID_HIGHLIGHT_ALPHA
        },
        bottomShadowAlpha = if (isLightBackdrop) {
            ColorContrast.AQUA_PORCELAIN_LIGHT_SHADOW_ALPHA
        } else {
            ColorContrast.AQUA_PORCELAIN_DARK_SHADOW_ALPHA
        },
        topRimAlpha = if (isLightBackdrop) {
            ColorContrast.AQUA_PORCELAIN_LIGHT_RIM_ALPHA
        } else {
            ColorContrast.AQUA_PORCELAIN_DARK_RIM_ALPHA
        },
    )
}

/**
 * Renders an opaque Mac OS X Aqua brushed porcelain surface treatment over the container's native
 * fill without replacing the backdrop shader, preserving `ShadowPolicy.ELEVATED` drop shadows and
 * identical rendering across API 26–35 (including when `LocalGlassEffectsEnabled` is `false`).
 *
 * Paints a soft top porcelain highlight, gentle vertical luminance gradient, and subtle inner
 * top hairline rim derived from the active theme tokens and [containerColor] luminance (falling
 * back to `LocalLinkpoint.current.isLight` when [containerColor] is [Color.Unspecified]).
 */
fun Modifier.macAquaPorcelainSurface(
    cornerRadius: Dp = 14.dp,
    bottomCornerRadius: Dp = cornerRadius,
    cornerRadii: SurfaceCornerRadii? = null,
    containerColor: Color = Color.Unspecified,
): Modifier = this then ThemedMacAquaPorcelainSurfaceElement(
    cornerRadius = cornerRadius,
    bottomCornerRadius = bottomCornerRadius,
    cornerRadii = cornerRadii,
    containerColor = containerColor,
)

private data class ThemedMacAquaPorcelainSurfaceElement(
    val cornerRadius: Dp,
    val bottomCornerRadius: Dp,
    val cornerRadii: SurfaceCornerRadii?,
    val containerColor: Color,
) : ModifierNodeElement<ThemedMacAquaPorcelainSurfaceNode>() {

    override fun create(): ThemedMacAquaPorcelainSurfaceNode = ThemedMacAquaPorcelainSurfaceNode(
        cornerRadius = cornerRadius,
        bottomCornerRadius = bottomCornerRadius,
        cornerRadii = cornerRadii,
        containerColor = containerColor,
    )

    override fun update(node: ThemedMacAquaPorcelainSurfaceNode) {
        node.update(
            cornerRadius = cornerRadius,
            bottomCornerRadius = bottomCornerRadius,
            cornerRadii = cornerRadii,
            containerColor = containerColor,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "macAquaPorcelainSurface"
        properties["cornerRadius"] = cornerRadius
        properties["bottomCornerRadius"] = bottomCornerRadius
        if (cornerRadii != null) {
            properties["cornerRadii"] = cornerRadii
        }
        if (containerColor != Color.Unspecified) {
            properties["containerColor"] = containerColor
        }
    }
}

private class ThemedMacAquaPorcelainSurfaceNode(
    private var cornerRadius: Dp,
    private var bottomCornerRadius: Dp,
    private var cornerRadii: SurfaceCornerRadii?,
    private var containerColor: Color,
) : Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {

    private var cachedSize: Size = Size.Unspecified
    private var cachedTopLeftRadiusPx: Float = Float.NaN
    private var cachedTopRightRadiusPx: Float = Float.NaN
    private var cachedBottomRightRadiusPx: Float = Float.NaN
    private var cachedBottomLeftRadiusPx: Float = Float.NaN
    private var cachedClipPath: Path? = null

    fun update(
        cornerRadius: Dp,
        bottomCornerRadius: Dp,
        cornerRadii: SurfaceCornerRadii?,
        containerColor: Color,
    ) {
        val changed = this.cornerRadius != cornerRadius ||
            this.bottomCornerRadius != bottomCornerRadius ||
            this.cornerRadii != cornerRadii ||
            this.containerColor != containerColor
        this.cornerRadius = cornerRadius
        this.bottomCornerRadius = bottomCornerRadius
        this.cornerRadii = cornerRadii
        this.containerColor = containerColor
        if (changed && isAttached) {
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (size.width <= 0f || size.height <= 0f) return

        val policy = MacAquaAccessibilityPolicy.from(
            highContrast = currentValueOf(LocalHighContrastEnabled),
            glassEnabled = currentValueOf(LocalGlassEffectsEnabled),
        )
        if (!policy.allowPorcelainHighlights) return

        val lp = currentValueOf(LocalLinkpoint)
        val cs = currentValueOf(LocalLinkpointColorScheme)
        val sheen = resolveMacAquaPorcelainSheenSpec(
            containerColor = containerColor,
            fallbackIsLight = lp.isLight,
            colorScheme = cs,
            specularHighlight = lp.specularHighlight,
        )
        val highlight = sheen.highlightColor
        val shadow = sheen.shadowColor

        val maxRadius = minOf(size.width, size.height) * 0.5f
        val topLeftR = (cornerRadii?.topLeft(layoutDirection) ?: cornerRadius).toPx().coerceIn(0f, maxRadius)
        val topRightR = (cornerRadii?.topRight(layoutDirection) ?: cornerRadius).toPx().coerceIn(0f, maxRadius)
        val bottomRightR = (cornerRadii?.bottomRight(layoutDirection) ?: bottomCornerRadius).toPx().coerceIn(0f, maxRadius)
        val bottomLeftR = (cornerRadii?.bottomLeft(layoutDirection) ?: bottomCornerRadius).toPx().coerceIn(0f, maxRadius)

        val clipPath = if (
            cachedClipPath == null ||
            cachedSize != size ||
            cachedTopLeftRadiusPx != topLeftR ||
            cachedTopRightRadiusPx != topRightR ||
            cachedBottomRightRadiusPx != bottomRightR ||
            cachedBottomLeftRadiusPx != bottomLeftR
        ) {
            Path().apply {
                addRoundRect(
                    RoundRect(
                        left = 0f,
                        top = 0f,
                        right = size.width,
                        bottom = size.height,
                        topLeftCornerRadius = CornerRadius(topLeftR, topLeftR),
                        topRightCornerRadius = CornerRadius(topRightR, topRightR),
                        bottomRightCornerRadius = CornerRadius(bottomRightR, bottomRightR),
                        bottomLeftCornerRadius = CornerRadius(bottomLeftR, bottomLeftR),
                    ),
                )
            }.also {
                cachedClipPath = it
                cachedSize = size
                cachedTopLeftRadiusPx = topLeftR
                cachedTopRightRadiusPx = topRightR
                cachedBottomRightRadiusPx = bottomRightR
                cachedBottomLeftRadiusPx = bottomLeftR
            }
        } else {
            cachedClipPath!!
        }

        clipPath(clipPath) {
            // Soft top porcelain highlight (gentle crown, no Frutiger Aero horizon split)
            val highlightHeight = (size.height * 0.36f).coerceAtLeast(1f)
            drawRect(
                brush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to highlight.copy(alpha = sheen.crownHighlightAlpha),
                        0.65f to highlight.copy(alpha = sheen.midHighlightAlpha),
                        1.0f to Color.Transparent,
                    ),
                    startY = 0f,
                    endY = highlightHeight,
                ),
                topLeft = Offset.Zero,
                size = Size(size.width, highlightHeight),
            )

            // Gentle vertical porcelain luminance falloff toward the lower edge
            drawRect(
                brush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to Color.Transparent,
                        0.55f to Color.Transparent,
                        1.0f to shadow.copy(alpha = sheen.bottomShadowAlpha),
                    ),
                ),
            )

            // Subtle inner top hairline rim
            val rimPx = 1.dp.toPx().coerceAtLeast(1f)
            drawRect(
                color = highlight.copy(alpha = sheen.topRimAlpha),
                topLeft = Offset.Zero,
                size = Size(size.width, rimPx),
            )
        }
    }
}

/**
 * Authentic Windows 95 / 98 and Winamp Classic chiseled 3D double-bevel border.
 * When [sunken] is false: bright top/left edges, dark bottom/right edges (raised button/window).
 * When [sunken] is true: dark top/left edges, bright bottom/right edges (pressed button / inset well).
 */
fun Modifier.bevel3DFrame(
    sunken: Boolean = false,
    lightEdge: Color? = null,
    darkEdge: Color? = null,
    innerLight: Color? = null,
    innerDark: Color? = null,
    doubleBevel: Boolean = true,
    strokeWidth: Dp = 1.25.dp,
    cornerRadius: Dp = 0.dp,
    bottomCornerRadius: Dp = cornerRadius,
): Modifier = this then Bevel3DFrameElement(
    sunken = sunken,
    lightEdge = lightEdge,
    darkEdge = darkEdge,
    innerLight = innerLight,
    innerDark = innerDark,
    doubleBevel = doubleBevel,
    strokeWidth = strokeWidth,
    cornerRadius = cornerRadius,
    bottomCornerRadius = bottomCornerRadius,
)

internal data class Bevel3DFrameElement(
    val sunken: Boolean,
    val lightEdge: Color?,
    val darkEdge: Color?,
    val innerLight: Color?,
    val innerDark: Color?,
    val doubleBevel: Boolean,
    val strokeWidth: Dp,
    val cornerRadius: Dp,
    val bottomCornerRadius: Dp,
) : ModifierNodeElement<Bevel3DFrameNode>() {

    override fun create(): Bevel3DFrameNode = Bevel3DFrameNode(
        sunken = sunken,
        lightEdge = lightEdge,
        darkEdge = darkEdge,
        innerLight = innerLight,
        innerDark = innerDark,
        doubleBevel = doubleBevel,
        strokeWidth = strokeWidth,
        cornerRadius = cornerRadius,
        bottomCornerRadius = bottomCornerRadius,
    )

    override fun update(node: Bevel3DFrameNode) {
        node.update(
            sunken = sunken,
            lightEdge = lightEdge,
            darkEdge = darkEdge,
            innerLight = innerLight,
            innerDark = innerDark,
            doubleBevel = doubleBevel,
            strokeWidth = strokeWidth,
            cornerRadius = cornerRadius,
            bottomCornerRadius = bottomCornerRadius,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "bevel3DFrame"
        properties["sunken"] = sunken
        properties["lightEdge"] = lightEdge
        properties["darkEdge"] = darkEdge
        properties["innerLight"] = innerLight
        properties["innerDark"] = innerDark
        properties["doubleBevel"] = doubleBevel
        properties["strokeWidth"] = strokeWidth
        properties["cornerRadius"] = cornerRadius
        properties["bottomCornerRadius"] = bottomCornerRadius
    }
}

internal data class ResolvedBevel3DColors(
    val outerLight: Color,
    val outerDark: Color,
    val innerLight: Color,
    val innerDark: Color,
)

internal fun resolveBevel3DColors(
    isLight: Boolean,
    specularHighlight: Color,
    surfaceBright: Color,
    scrim: Color,
    lightEdge: Color? = null,
    darkEdge: Color? = null,
    innerLight: Color? = null,
    innerDark: Color? = null,
): ResolvedBevel3DColors = if (isLight) {
    ResolvedBevel3DColors(
        outerLight = lightEdge ?: specularHighlight.copy(alpha = 0.72f),
        outerDark = darkEdge ?: scrim.copy(alpha = 0.58f),
        innerLight = innerLight ?: specularHighlight.copy(alpha = 0.34f),
        innerDark = innerDark ?: scrim.copy(alpha = 0.28f),
    )
} else {
    ResolvedBevel3DColors(
        outerLight = lightEdge
            ?: ColorContrast.blend(surfaceBright, specularHighlight, 0.35f).copy(alpha = 0.72f),
        outerDark = darkEdge ?: scrim.copy(alpha = 0.92f),
        innerLight = innerLight
            ?: ColorContrast.blend(surfaceBright, specularHighlight, 0.18f).copy(alpha = 0.42f),
        innerDark = innerDark ?: scrim.copy(alpha = 0.56f),
    )
}

internal fun DrawScope.drawMiteredBevelRing(
    width: Float,
    height: Float,
    inset: Float,
    thickness: Float,
    topLeftColor: Color,
    bottomRightColor: Color,
    topLeftPath: Path,
    bottomRightPath: Path,
) {
    val left = inset
    val top = inset
    val right = width - inset
    val bottom = height - inset
    val innerLeft = left + thickness
    val innerTop = top + thickness
    val innerRight = right - thickness
    val innerBottom = bottom - thickness

    // Unified top + left mitered bevel polygon: seamless top-left corner,
    // 45-degree mitered joins at top-right and bottom-left corners.
    topLeftPath.rewind()
    topLeftPath.moveTo(left, bottom)
    topLeftPath.lineTo(left, top)
    topLeftPath.lineTo(right, top)
    topLeftPath.lineTo(innerRight, innerTop)
    topLeftPath.lineTo(innerLeft, innerTop)
    topLeftPath.lineTo(innerLeft, innerBottom)
    topLeftPath.close()
    drawPath(path = topLeftPath, color = topLeftColor)

    // Unified bottom + right mitered bevel polygon: seamless bottom-right corner,
    // 45-degree mitered joins meeting top-left at top-right and bottom-left corners.
    bottomRightPath.rewind()
    bottomRightPath.moveTo(right, top)
    bottomRightPath.lineTo(right, bottom)
    bottomRightPath.lineTo(left, bottom)
    bottomRightPath.lineTo(innerLeft, innerBottom)
    bottomRightPath.lineTo(innerRight, innerBottom)
    bottomRightPath.lineTo(innerRight, innerTop)
    bottomRightPath.close()
    drawPath(path = bottomRightPath, color = bottomRightColor)
}

internal class Bevel3DFrameNode(
    private var sunken: Boolean,
    private var lightEdge: Color?,
    private var darkEdge: Color?,
    private var innerLight: Color?,
    private var innerDark: Color?,
    private var doubleBevel: Boolean,
    private var strokeWidth: Dp,
    private var cornerRadius: Dp,
    private var bottomCornerRadius: Dp,
) : Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {

    private val outerTopLeftPath = Path()
    private val outerBottomRightPath = Path()
    private val innerTopLeftPath = Path()
    private val innerBottomRightPath = Path()

    fun update(
        sunken: Boolean,
        lightEdge: Color?,
        darkEdge: Color?,
        innerLight: Color?,
        innerDark: Color?,
        doubleBevel: Boolean,
        strokeWidth: Dp,
        cornerRadius: Dp,
        bottomCornerRadius: Dp,
    ) {
        val changed = this.sunken != sunken ||
            this.lightEdge != lightEdge ||
            this.darkEdge != darkEdge ||
            this.innerLight != innerLight ||
            this.innerDark != innerDark ||
            this.doubleBevel != doubleBevel ||
            this.strokeWidth != strokeWidth ||
            this.cornerRadius != cornerRadius ||
            this.bottomCornerRadius != bottomCornerRadius
        this.sunken = sunken
        this.lightEdge = lightEdge
        this.darkEdge = darkEdge
        this.innerLight = innerLight
        this.innerDark = innerDark
        this.doubleBevel = doubleBevel
        this.strokeWidth = strokeWidth
        this.cornerRadius = cornerRadius
        this.bottomCornerRadius = bottomCornerRadius
        if (changed && isAttached) {
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val w = size.width
        val h = size.height
        val rawStroke = strokeWidth.toPx()
        if (w <= 0f || h <= 0f || rawStroke <= 0f) return
        val stroke = rawStroke.coerceAtMost(minOf(w, h) / 2f)

        val lp = currentValueOf(LocalLinkpoint)
        val cs = currentValueOf(LocalLinkpointColorScheme)
        val resolved = resolveBevel3DColors(
            isLight = lp.isLight,
            specularHighlight = lp.specularHighlight,
            surfaceBright = cs.surfaceBright,
            scrim = cs.scrim,
            lightEdge = lightEdge,
            darkEdge = darkEdge,
            innerLight = innerLight,
            innerDark = innerDark,
        )
        val topLeftOuter = if (sunken) resolved.outerDark else resolved.outerLight
        val bottomRightOuter = if (sunken) resolved.outerLight else resolved.outerDark
        val topLeftInner = if (sunken) resolved.innerDark else resolved.innerLight
        val bottomRightInner = if (sunken) resolved.innerLight else resolved.innerDark

        val isSharp = cornerRadius <= 0.dp && bottomCornerRadius <= 0.dp
        if (isSharp) {
            drawMiteredBevelRing(
                width = w,
                height = h,
                inset = 0f,
                thickness = stroke,
                topLeftColor = topLeftOuter,
                bottomRightColor = bottomRightOuter,
                topLeftPath = outerTopLeftPath,
                bottomRightPath = outerBottomRightPath,
            )

            if (doubleBevel && w > stroke * 6f && h > stroke * 6f) {
                drawMiteredBevelRing(
                    width = w,
                    height = h,
                    inset = stroke,
                    thickness = stroke,
                    topLeftColor = topLeftInner,
                    bottomRightColor = bottomRightInner,
                    topLeftPath = innerTopLeftPath,
                    bottomRightPath = innerBottomRightPath,
                )
            }
        } else {
            val topRadiusPx = cornerRadius.toPx().coerceAtLeast(0f)
            val bottomRadiusPx = bottomCornerRadius.toPx().coerceAtLeast(0f)
            drawRoundedBevelRing(
                width = w,
                height = h,
                inset = 0f,
                thickness = stroke,
                topRadiusPx = topRadiusPx,
                bottomRadiusPx = bottomRadiusPx,
                topLeftColor = topLeftOuter,
                bottomRightColor = bottomRightOuter,
                topLeftPath = outerTopLeftPath,
                bottomRightPath = outerBottomRightPath,
            )

            if (doubleBevel && w > stroke * 6f && h > stroke * 6f) {
                drawRoundedBevelRing(
                    width = w,
                    height = h,
                    inset = stroke,
                    thickness = stroke,
                    topRadiusPx = topRadiusPx,
                    bottomRadiusPx = bottomRadiusPx,
                    topLeftColor = topLeftInner,
                    bottomRightColor = bottomRightInner,
                    topLeftPath = innerTopLeftPath,
                    bottomRightPath = innerBottomRightPath,
                )
            }
        }
    }

    private fun DrawScope.drawRoundedBevelRing(
        width: Float,
        height: Float,
        inset: Float,
        thickness: Float,
        topRadiusPx: Float,
        bottomRadiusPx: Float,
        topLeftColor: Color,
        bottomRightColor: Color,
        topLeftPath: Path,
        bottomRightPath: Path,
    ) {
        val left = inset
        val top = inset
        val right = width - inset
        val bottom = height - inset
        val ringW = right - left
        val ringH = bottom - top
        if (ringW <= 0f || ringH <= 0f) return

        val maxOuterR = minOf(ringW, ringH) * 0.5f
        val outerTopR = (topRadiusPx - inset).coerceIn(0f, maxOuterR)
        val outerBottomR = (bottomRadiusPx - inset).coerceIn(0f, maxOuterR)
        if (outerTopR <= 0f && outerBottomR <= 0f) {
            drawMiteredBevelRing(
                width = width,
                height = height,
                inset = inset,
                thickness = thickness,
                topLeftColor = topLeftColor,
                bottomRightColor = bottomRightColor,
                topLeftPath = topLeftPath,
                bottomRightPath = bottomRightPath,
            )
            return
        }

        val innerLeft = left + thickness
        val innerTop = top + thickness
        val innerRight = right - thickness
        val innerBottom = bottom - thickness
        val maxInnerR = minOf((innerRight - innerLeft).coerceAtLeast(0f), (innerBottom - innerTop).coerceAtLeast(0f)) * 0.5f
        val innerTopR = (outerTopR - thickness).coerceIn(0f, maxInnerR)
        val innerBottomR = (outerBottomR - thickness).coerceIn(0f, maxInnerR)

        // Top-left rounded bevel half: outer clockwise from bottom-left 135° to top-right 315°,
        // then inner counter-clockwise from 315° back to 135°.
        topLeftPath.rewind()
        if (outerBottomR > 0f) {
            topLeftPath.arcTo(
                rect = Rect(left, bottom - 2f * outerBottomR, left + 2f * outerBottomR, bottom),
                startAngleDegrees = 135f,
                sweepAngleDegrees = 45f,
                forceMoveTo = true,
            )
        } else {
            topLeftPath.moveTo(left, bottom)
        }
        if (outerTopR > 0f) {
            topLeftPath.arcTo(
                rect = Rect(left, top, left + 2f * outerTopR, top + 2f * outerTopR),
                startAngleDegrees = 180f,
                sweepAngleDegrees = 90f,
                forceMoveTo = false,
            )
            topLeftPath.arcTo(
                rect = Rect(right - 2f * outerTopR, top, right, top + 2f * outerTopR),
                startAngleDegrees = 270f,
                sweepAngleDegrees = 45f,
                forceMoveTo = false,
            )
        } else {
            topLeftPath.lineTo(left, top)
            topLeftPath.lineTo(right, top)
        }
        if (innerTopR > 0f) {
            topLeftPath.arcTo(
                rect = Rect(innerRight - 2f * innerTopR, innerTop, innerRight, innerTop + 2f * innerTopR),
                startAngleDegrees = 315f,
                sweepAngleDegrees = -45f,
                forceMoveTo = false,
            )
            topLeftPath.arcTo(
                rect = Rect(innerLeft, innerTop, innerLeft + 2f * innerTopR, innerTop + 2f * innerTopR),
                startAngleDegrees = 270f,
                sweepAngleDegrees = -90f,
                forceMoveTo = false,
            )
        } else {
            topLeftPath.lineTo(innerRight, innerTop)
            topLeftPath.lineTo(innerLeft, innerTop)
        }
        if (innerBottomR > 0f) {
            topLeftPath.arcTo(
                rect = Rect(innerLeft, innerBottom - 2f * innerBottomR, innerLeft + 2f * innerBottomR, innerBottom),
                startAngleDegrees = 180f,
                sweepAngleDegrees = -45f,
                forceMoveTo = false,
            )
        } else {
            topLeftPath.lineTo(innerLeft, innerBottom)
        }
        topLeftPath.close()
        drawPath(path = topLeftPath, color = topLeftColor)

        // Bottom-right rounded bevel half: outer clockwise from top-right 315° to bottom-left 135°,
        // then inner counter-clockwise from 135° back to 315°.
        bottomRightPath.rewind()
        if (outerTopR > 0f) {
            bottomRightPath.arcTo(
                rect = Rect(right - 2f * outerTopR, top, right, top + 2f * outerTopR),
                startAngleDegrees = 315f,
                sweepAngleDegrees = 45f,
                forceMoveTo = true,
            )
        } else {
            bottomRightPath.moveTo(right, top)
        }
        if (outerBottomR > 0f) {
            bottomRightPath.arcTo(
                rect = Rect(right - 2f * outerBottomR, bottom - 2f * outerBottomR, right, bottom),
                startAngleDegrees = 0f,
                sweepAngleDegrees = 90f,
                forceMoveTo = false,
            )
            bottomRightPath.arcTo(
                rect = Rect(left, bottom - 2f * outerBottomR, left + 2f * outerBottomR, bottom),
                startAngleDegrees = 90f,
                sweepAngleDegrees = 45f,
                forceMoveTo = false,
            )
        } else {
            bottomRightPath.lineTo(right, bottom)
            bottomRightPath.lineTo(left, bottom)
        }
        if (innerBottomR > 0f) {
            bottomRightPath.arcTo(
                rect = Rect(innerLeft, innerBottom - 2f * innerBottomR, innerLeft + 2f * innerBottomR, innerBottom),
                startAngleDegrees = 135f,
                sweepAngleDegrees = -45f,
                forceMoveTo = false,
            )
            bottomRightPath.arcTo(
                rect = Rect(innerRight - 2f * innerBottomR, innerBottom - 2f * innerBottomR, innerRight, innerBottom),
                startAngleDegrees = 90f,
                sweepAngleDegrees = -90f,
                forceMoveTo = false,
            )
        } else {
            bottomRightPath.lineTo(innerLeft, innerBottom)
            bottomRightPath.lineTo(innerRight, innerBottom)
        }
        if (innerTopR > 0f) {
            bottomRightPath.arcTo(
                rect = Rect(innerRight - 2f * innerTopR, innerTop, innerRight, innerTop + 2f * innerTopR),
                startAngleDegrees = 360f,
                sweepAngleDegrees = -45f,
                forceMoveTo = false,
            )
        } else {
            bottomRightPath.lineTo(innerRight, innerTop)
        }
        bottomRightPath.close()
        drawPath(path = bottomRightPath, color = bottomRightColor)
    }
}

/**
 * Convenience overload for [bevel3DFrame] using [raised] polarity, bevel [thickness],
 * an explicit [doubleBevel] toggle, and optional rounded corner radii.
 */
fun Modifier.bevel3DFrame(
    raised: Boolean,
    thickness: Dp = 1.5.dp,
    doubleBevel: Boolean = false,
    cornerRadius: Dp = 0.dp,
    bottomCornerRadius: Dp = cornerRadius,
): Modifier = bevel3DFrame(
    sunken = !raised,
    doubleBevel = doubleBevel,
    strokeWidth = thickness,
    cornerRadius = cornerRadius,
    bottomCornerRadius = bottomCornerRadius,
)

/**
 * Corner-aware tactile rounded bevel modifier for rounded [SurfaceTreatment.BEVEL] layout packs
 * (such as Skeuomorph).
 *
 * Paints a zero-blur, zero-AGSL tactile finish that renders identically across all API levels:
 * - Subtle vertical luminance sheen clipped to the resolved rounded rectangle.
 * - Curved inset top highlight and bottom shadow arcs (flipped when [raised] is `false`) that
 *   follow [cornerRadius] and [bottomCornerRadius] smoothly without protruding 90-degree corners.
 * - Optional single 1dp rounded outer rim ([drawRim]) for containers without an outer `Surface`
 *   border.
 * - When [omitBottomEdgeWhenFlat] is `true` and [bottomCornerRadius] is `0.dp`, omits the bottom
 *   inset shadow arc (and bottom rim segment) so bottom-anchored sheets and docks do not render a
 *   stray bottom bar.
 * - When [enabled] is `false`, scales sheen and arc alphas by `0.38f`.
 */
fun Modifier.roundedTactileBevel(
    cornerRadius: Dp = 12.dp,
    bottomCornerRadius: Dp = cornerRadius,
    raised: Boolean = true,
    drawRim: Boolean = true,
    rimColor: Color? = null,
    omitBottomEdgeWhenFlat: Boolean = true,
    cornerRadii: SurfaceCornerRadii? = null,
    enabled: Boolean = true,
): Modifier = this then RoundedTactileBevelElement(
    cornerRadius = cornerRadius,
    bottomCornerRadius = bottomCornerRadius,
    raised = raised,
    drawRim = drawRim,
    rimColor = rimColor,
    omitBottomEdgeWhenFlat = omitBottomEdgeWhenFlat,
    cornerRadii = cornerRadii,
    enabled = enabled,
)

internal data class RoundedTactileBevelElement(
    val cornerRadius: Dp,
    val bottomCornerRadius: Dp,
    val raised: Boolean,
    val drawRim: Boolean,
    val rimColor: Color?,
    val omitBottomEdgeWhenFlat: Boolean,
    val cornerRadii: SurfaceCornerRadii? = null,
    val enabled: Boolean = true,
) : ModifierNodeElement<RoundedTactileBevelNode>() {

    override fun create(): RoundedTactileBevelNode = RoundedTactileBevelNode(
        cornerRadius = cornerRadius,
        bottomCornerRadius = bottomCornerRadius,
        raised = raised,
        drawRim = drawRim,
        rimColor = rimColor,
        omitBottomEdgeWhenFlat = omitBottomEdgeWhenFlat,
        cornerRadii = cornerRadii,
        enabled = enabled,
    )

    override fun update(node: RoundedTactileBevelNode) {
        node.update(
            cornerRadius = cornerRadius,
            bottomCornerRadius = bottomCornerRadius,
            raised = raised,
            drawRim = drawRim,
            rimColor = rimColor,
            omitBottomEdgeWhenFlat = omitBottomEdgeWhenFlat,
            cornerRadii = cornerRadii,
            enabled = enabled,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "roundedTactileBevel"
        properties["cornerRadius"] = cornerRadius
        properties["bottomCornerRadius"] = bottomCornerRadius
        properties["raised"] = raised
        properties["drawRim"] = drawRim
        if (rimColor != null) {
            properties["rimColor"] = rimColor
        }
        properties["omitBottomEdgeWhenFlat"] = omitBottomEdgeWhenFlat
        if (cornerRadii != null) {
            properties["cornerRadii"] = cornerRadii
        }
        properties["enabled"] = enabled
    }
}

internal class RoundedTactileBevelNode(
    private var cornerRadius: Dp,
    private var bottomCornerRadius: Dp,
    private var raised: Boolean,
    private var drawRim: Boolean,
    private var rimColor: Color?,
    private var omitBottomEdgeWhenFlat: Boolean,
    private var cornerRadii: SurfaceCornerRadii? = null,
    private var enabled: Boolean = true,
) : Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {

    private var cachedSize: Size = Size.Unspecified
    private var cachedTopLeftRadiusPx: Float = Float.NaN
    private var cachedTopRightRadiusPx: Float = Float.NaN
    private var cachedBottomRightRadiusPx: Float = Float.NaN
    private var cachedBottomLeftRadiusPx: Float = Float.NaN
    private var cachedRimPx: Float = Float.NaN
    private var cachedSkipBottom: Boolean = false
    private val clipRoundRectPath = Path()
    private val topArcPath = Path()
    private val bottomArcPath = Path()
    private val rimPath = Path()

    fun update(
        cornerRadius: Dp,
        bottomCornerRadius: Dp,
        raised: Boolean,
        drawRim: Boolean,
        rimColor: Color?,
        omitBottomEdgeWhenFlat: Boolean,
        cornerRadii: SurfaceCornerRadii? = null,
        enabled: Boolean = true,
    ) {
        val changed = this.cornerRadius != cornerRadius ||
            this.bottomCornerRadius != bottomCornerRadius ||
            this.raised != raised ||
            this.drawRim != drawRim ||
            this.rimColor != rimColor ||
            this.omitBottomEdgeWhenFlat != omitBottomEdgeWhenFlat ||
            this.cornerRadii != cornerRadii ||
            this.enabled != enabled
        this.cornerRadius = cornerRadius
        this.bottomCornerRadius = bottomCornerRadius
        this.raised = raised
        this.drawRim = drawRim
        this.rimColor = rimColor
        this.omitBottomEdgeWhenFlat = omitBottomEdgeWhenFlat
        this.cornerRadii = cornerRadii
        this.enabled = enabled
        if (changed && isAttached) {
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return

        val lp = currentValueOf(LocalLinkpoint)
        val cs = currentValueOf(LocalLinkpointColorScheme)
        val highlight = if (lp.isLight) cs.surfaceContainerLowest else lp.specularHighlight
        val shadow = cs.scrim
        val palette = resolveRoundedTactileBevelPalette(
            isLight = lp.isLight,
            highlight = highlight,
            shadow = shadow,
            raised = raised,
            enabled = enabled,
        )

        val maxRadius = minOf(w, h) * 0.5f
        val topLeftR = (cornerRadii?.topLeft(layoutDirection) ?: cornerRadius).toPx().coerceIn(0f, maxRadius)
        val topRightR = (cornerRadii?.topRight(layoutDirection) ?: cornerRadius).toPx().coerceIn(0f, maxRadius)
        val bottomRightR = (cornerRadii?.bottomRight(layoutDirection) ?: bottomCornerRadius).toPx().coerceIn(0f, maxRadius)
        val bottomLeftR = (cornerRadii?.bottomLeft(layoutDirection) ?: bottomCornerRadius).toPx().coerceIn(0f, maxRadius)
        val rimPx = 1.dp.toPx().coerceAtLeast(1f)
        val bottomIsFlat = if (cornerRadii != null) {
            cornerRadii!!.bottomStart <= 0.dp && cornerRadii!!.bottomEnd <= 0.dp
        } else {
            bottomCornerRadius <= 0.dp
        }
        val skipBottomEdge = omitBottomEdgeWhenFlat && bottomIsFlat

        if (
            cachedSize != size ||
            cachedTopLeftRadiusPx != topLeftR ||
            cachedTopRightRadiusPx != topRightR ||
            cachedBottomRightRadiusPx != bottomRightR ||
            cachedBottomLeftRadiusPx != bottomLeftR ||
            cachedRimPx != rimPx ||
            cachedSkipBottom != skipBottomEdge
        ) {
            rebuildPaths(
                w = w,
                h = h,
                topLeftR = topLeftR,
                topRightR = topRightR,
                bottomRightR = bottomRightR,
                bottomLeftR = bottomLeftR,
                rimPx = rimPx,
                skipBottomEdge = skipBottomEdge,
            )
            cachedSize = size
            cachedTopLeftRadiusPx = topLeftR
            cachedTopRightRadiusPx = topRightR
            cachedBottomRightRadiusPx = bottomRightR
            cachedBottomLeftRadiusPx = bottomLeftR
            cachedRimPx = rimPx
            cachedSkipBottom = skipBottomEdge
        }

        clipPath(clipRoundRectPath) {
            // Subtle vertical tactile sheen (zero blur, zero AGSL)
            val midStop = if (raised) 0.5f else 0.45f
            val sheenStops = arrayOf(
                0.0f to palette.topSheen,
                midStop to Color.Transparent,
                1.0f to palette.bottomSheen,
            )
            drawRect(brush = Brush.verticalGradient(colorStops = sheenStops))

            // Curved inset top highlight arc (or shadow when recessed)
            drawPath(
                path = topArcPath,
                color = palette.topArc,
                style = Stroke(width = rimPx, cap = StrokeCap.Round),
            )

            // Curved inset bottom shadow arc (or highlight when recessed), omitted on flat-bottom sheets/docks
            if (!skipBottomEdge) {
                drawPath(
                    path = bottomArcPath,
                    color = palette.bottomArc,
                    style = Stroke(width = rimPx, cap = StrokeCap.Round),
                )
            }
        }

        if (drawRim) {
            val resolvedRimColor = rimColor ?: ColorContrast.ensureMinContrast(
                fg = cs.outlineVariant,
                bg = cs.surfaceContainerHigh,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
            drawPath(
                path = rimPath,
                color = resolvedRimColor,
                style = Stroke(width = rimPx),
            )
        }
    }

    private fun rebuildPaths(
        w: Float,
        h: Float,
        topLeftR: Float,
        topRightR: Float,
        bottomRightR: Float,
        bottomLeftR: Float,
        rimPx: Float,
        skipBottomEdge: Boolean,
    ) {
        clipRoundRectPath.rewind()
        clipRoundRectPath.addRoundRect(
            RoundRect(
                left = 0f,
                top = 0f,
                right = w,
                bottom = h,
                topLeftCornerRadius = CornerRadius(topLeftR, topLeftR),
                topRightCornerRadius = CornerRadius(topRightR, topRightR),
                bottomRightCornerRadius = CornerRadius(bottomRightR, bottomRightR),
                bottomLeftCornerRadius = CornerRadius(bottomLeftR, bottomLeftR),
            ),
        )

        val inset = rimPx * 1.5f
        val left = inset
        val top = inset
        val right = w - inset
        val bottom = h - inset

        topArcPath.rewind()
        bottomArcPath.rewind()
        if (right > left && bottom > top) {
            val innerMaxR = minOf(right - left, bottom - top) * 0.5f
            val innerTopLeftR = (topLeftR - inset).coerceIn(0f, innerMaxR)
            val innerTopRightR = (topRightR - inset).coerceIn(0f, innerMaxR)
            val innerBottomRightR = (bottomRightR - inset).coerceIn(0f, innerMaxR)
            val innerBottomLeftR = (bottomLeftR - inset).coerceIn(0f, innerMaxR)

            topArcPath.moveTo(left, top + innerTopLeftR)
            if (innerTopLeftR > 0f) {
                topArcPath.arcTo(
                    rect = Rect(left, top, left + innerTopLeftR * 2f, top + innerTopLeftR * 2f),
                    startAngleDegrees = 180f,
                    sweepAngleDegrees = 90f,
                    forceMoveTo = false,
                )
            }
            topArcPath.lineTo(right - innerTopRightR, top)
            if (innerTopRightR > 0f) {
                topArcPath.arcTo(
                    rect = Rect(right - innerTopRightR * 2f, top, right, top + innerTopRightR * 2f),
                    startAngleDegrees = 270f,
                    sweepAngleDegrees = 90f,
                    forceMoveTo = false,
                )
            }

            if (!skipBottomEdge) {
                bottomArcPath.moveTo(right, bottom - innerBottomRightR)
                if (innerBottomRightR > 0f) {
                    bottomArcPath.arcTo(
                        rect = Rect(right - innerBottomRightR * 2f, bottom - innerBottomRightR * 2f, right, bottom),
                        startAngleDegrees = 0f,
                        sweepAngleDegrees = 90f,
                        forceMoveTo = false,
                    )
                }
                bottomArcPath.lineTo(left + innerBottomLeftR, bottom)
                if (innerBottomLeftR > 0f) {
                    bottomArcPath.arcTo(
                        rect = Rect(left, bottom - innerBottomLeftR * 2f, left + innerBottomLeftR * 2f, bottom),
                        startAngleDegrees = 90f,
                        sweepAngleDegrees = 90f,
                        forceMoveTo = false,
                    )
                }
            }
        }

        val halfRim = rimPx * 0.5f
        val rLeft = halfRim
        val rTop = halfRim
        val rRight = (w - halfRim).coerceAtLeast(rLeft)
        val rBottom = (h - halfRim).coerceAtLeast(rTop)
        val rimMaxR = minOf(rRight - rLeft, rBottom - rTop) * 0.5f
        val rimTopLeftR = (topLeftR - halfRim).coerceIn(0f, rimMaxR)
        val rimTopRightR = (topRightR - halfRim).coerceIn(0f, rimMaxR)
        val rimBottomRightR = (bottomRightR - halfRim).coerceIn(0f, rimMaxR)
        val rimBottomLeftR = (bottomLeftR - halfRim).coerceIn(0f, rimMaxR)

        rimPath.rewind()
        if (skipBottomEdge) {
            rimPath.moveTo(rLeft, rBottom)
            rimPath.lineTo(rLeft, rTop + rimTopLeftR)
            if (rimTopLeftR > 0f) {
                rimPath.arcTo(
                    rect = Rect(rLeft, rTop, rLeft + rimTopLeftR * 2f, rTop + rimTopLeftR * 2f),
                    startAngleDegrees = 180f,
                    sweepAngleDegrees = 90f,
                    forceMoveTo = false,
                )
            }
            rimPath.lineTo(rRight - rimTopRightR, rTop)
            if (rimTopRightR > 0f) {
                rimPath.arcTo(
                    rect = Rect(rRight - rimTopRightR * 2f, rTop, rRight, rTop + rimTopRightR * 2f),
                    startAngleDegrees = 270f,
                    sweepAngleDegrees = 90f,
                    forceMoveTo = false,
                )
            }
            rimPath.lineTo(rRight, rBottom)
        } else {
            rimPath.addRoundRect(
                RoundRect(
                    left = rLeft,
                    top = rTop,
                    right = rRight,
                    bottom = rBottom,
                    topLeftCornerRadius = CornerRadius(rimTopLeftR, rimTopLeftR),
                    topRightCornerRadius = CornerRadius(rimTopRightR, rimTopRightR),
                    bottomRightCornerRadius = CornerRadius(rimBottomRightR, rimBottomRightR),
                    bottomLeftCornerRadius = CornerRadius(rimBottomLeftR, rimBottomLeftR),
                ),
            )
        }
    }
}

/**
 * Reusable retro sunken input-well bevel modifier.
 * Draws a sharp-cornered sunken 3D bevel (dark top/left edges, bright bottom/right edges)
 * using the canonical bevel [thickness] (2dp double bevel by default for Retro OS, or
 * 1.25dp single bevel for Winamp Classic).
 */
fun Modifier.sunkenWellBevel(
    thickness: Dp = 2.dp,
    doubleBevel: Boolean = thickness >= 2.dp,
    lightEdge: Color? = null,
    darkEdge: Color? = null,
    innerLight: Color? = null,
    innerDark: Color? = null,
): Modifier = bevel3DFrame(
    sunken = true,
    lightEdge = lightEdge,
    darkEdge = darkEdge,
    innerLight = innerLight,
    innerDark = innerDark,
    doubleBevel = doubleBevel,
    strokeWidth = thickness.coerceAtMost(1.5.dp),
)

/**
 * Applies retro (`NavChrome.WIN95_CLASSIC` and `NavChrome.WINAMP_CLASSIC`) sunken input-well
 * styling (sharp corners, `look.inputContainer` background, canonical sunken bevel, inner
 * padding, and optional [testTag]) when [ResolvedLook.retroControlBevel] is enabled; leaves
 * non-bevel themes untouched.
 */
fun Modifier.retroInputWell(
    look: ResolvedLook,
    testTag: String? = null,
): Modifier {
    val retroBevel = look.retroControlBevel
    if (!retroBevel.enabled) return this
    val styled = this
        .clip(RectangleShape)
        .background(look.inputContainer)
        .sunkenWellBevel(
            thickness = retroBevel.thickness,
            doubleBevel = retroBevel.doubleBevel,
        )
        .padding(horizontal = 6.dp, vertical = 4.dp)
    return if (testTag != null) styled.testTag(testTag) else styled
}

/**
 * Reusable circular 3D sunken-bevel modifier for Retro OS circular wells (such as Win95 radio
 * indicators). Draws dark top-left arcs (135°..315°) and bright bottom-right arcs (-45°..135°)
 * matching the inset depth and palette of [bevel3DFrame].
 */
fun Modifier.circularSunkenBevel(
    thickness: Dp = 2.dp,
    sunken: Boolean = true,
    lightEdge: Color? = null,
    darkEdge: Color? = null,
    innerLight: Color? = null,
    innerDark: Color? = null,
): Modifier = this then CircularSunkenBevelElement(
    sunken = sunken,
    lightEdge = lightEdge,
    darkEdge = darkEdge,
    innerLight = innerLight,
    innerDark = innerDark,
    doubleBevel = thickness >= 2.dp,
    strokeWidth = thickness.coerceAtMost(1.5.dp),
)

private data class CircularSunkenBevelElement(
    val sunken: Boolean,
    val lightEdge: Color?,
    val darkEdge: Color?,
    val innerLight: Color?,
    val innerDark: Color?,
    val doubleBevel: Boolean,
    val strokeWidth: Dp,
) : ModifierNodeElement<CircularSunkenBevelNode>() {

    override fun create(): CircularSunkenBevelNode = CircularSunkenBevelNode(
        sunken = sunken,
        lightEdge = lightEdge,
        darkEdge = darkEdge,
        innerLight = innerLight,
        innerDark = innerDark,
        doubleBevel = doubleBevel,
        strokeWidth = strokeWidth,
    )

    override fun update(node: CircularSunkenBevelNode) {
        node.update(
            sunken = sunken,
            lightEdge = lightEdge,
            darkEdge = darkEdge,
            innerLight = innerLight,
            innerDark = innerDark,
            doubleBevel = doubleBevel,
            strokeWidth = strokeWidth,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "circularSunkenBevel"
        properties["sunken"] = sunken
        properties["lightEdge"] = lightEdge
        properties["darkEdge"] = darkEdge
        properties["innerLight"] = innerLight
        properties["innerDark"] = innerDark
        properties["doubleBevel"] = doubleBevel
        properties["strokeWidth"] = strokeWidth
    }
}

private class CircularSunkenBevelNode(
    private var sunken: Boolean,
    private var lightEdge: Color?,
    private var darkEdge: Color?,
    private var innerLight: Color?,
    private var innerDark: Color?,
    private var doubleBevel: Boolean,
    private var strokeWidth: Dp,
) : Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {

    fun update(
        sunken: Boolean,
        lightEdge: Color?,
        darkEdge: Color?,
        innerLight: Color?,
        innerDark: Color?,
        doubleBevel: Boolean,
        strokeWidth: Dp,
    ) {
        val changed = this.sunken != sunken ||
            this.lightEdge != lightEdge ||
            this.darkEdge != darkEdge ||
            this.innerLight != innerLight ||
            this.innerDark != innerDark ||
            this.doubleBevel != doubleBevel ||
            this.strokeWidth != strokeWidth
        this.sunken = sunken
        this.lightEdge = lightEdge
        this.darkEdge = darkEdge
        this.innerLight = innerLight
        this.innerDark = innerDark
        this.doubleBevel = doubleBevel
        this.strokeWidth = strokeWidth
        if (changed && isAttached) {
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val lp = currentValueOf(LocalLinkpoint)
        val cs = currentValueOf(LocalLinkpointColorScheme)
        val resolvedLightEdge = lightEdge ?: lp.specularHighlight.copy(alpha = 0.72f)
        val resolvedDarkEdge = darkEdge ?: cs.scrim.copy(alpha = 0.58f)
        val resolvedInnerLight = innerLight ?: lp.specularHighlight.copy(alpha = 0.34f)
        val resolvedInnerDark = innerDark ?: cs.scrim.copy(alpha = 0.28f)
        val stroke = strokeWidth.toPx()
        val topLeftOuter = if (sunken) resolvedDarkEdge else resolvedLightEdge
        val bottomRightOuter = if (sunken) resolvedLightEdge else resolvedDarkEdge
        val topLeftInner = if (sunken) resolvedInnerDark else resolvedInnerLight
        val bottomRightInner = if (sunken) resolvedInnerLight else resolvedInnerDark

        val diameter = minOf(size.width, size.height)
        val outerInset = stroke / 2f
        val outerSize = Size(
            width = (size.width - stroke).coerceAtLeast(0f),
            height = (size.height - stroke).coerceAtLeast(0f),
        )
        val outerTopLeft = Offset(outerInset, outerInset)
        val arcStroke = Stroke(width = stroke)

        drawArc(
            color = topLeftOuter,
            startAngle = 135f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = outerTopLeft,
            size = outerSize,
            style = arcStroke,
        )
        drawArc(
            color = bottomRightOuter,
            startAngle = -45f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = outerTopLeft,
            size = outerSize,
            style = arcStroke,
        )

        if (doubleBevel && diameter > stroke * 6f) {
            val o = stroke * 1.15f
            val innerInset = o + stroke / 2f
            val innerSize = Size(
                width = (size.width - innerInset * 2f).coerceAtLeast(0f),
                height = (size.height - innerInset * 2f).coerceAtLeast(0f),
            )
            val innerTopLeft = Offset(innerInset, innerInset)
            drawArc(
                color = topLeftInner,
                startAngle = 135f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = innerTopLeft,
                size = innerSize,
                style = arcStroke,
            )
            drawArc(
                color = bottomRightInner,
                startAngle = -45f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = innerTopLeft,
                size = innerSize,
                style = arcStroke,
            )
        }
    }
}

/**
 * Authentic 45-degree chamfered corner [Shape] used by Stargate Command panels and chips.
 */
@Immutable
data class ChamferedCornerShape(val cut: Dp = 8.dp) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val c = minOf(size.width, size.height) * 0.25f
        val cutPx = density.run { cut.toPx() }.coerceAtLeast(0f).coerceAtMost(c)
        val path = Path().apply {
            moveTo(cutPx, 0f)
            lineTo(size.width - cutPx, 0f)
            lineTo(size.width, cutPx)
            lineTo(size.width, size.height - cutPx)
            lineTo(size.width - cutPx, size.height)
            lineTo(cutPx, size.height)
            lineTo(0f, size.height - cutPx)
            lineTo(0f, cutPx)
            close()
        }
        return Outline.Generic(path)
    }
}

/**
 * Draws Vault-Tec Pip-Boy corner L-bracket framing ticks around a panel or dialog.
 */
fun Modifier.pipBoyCornerBrackets(
    color: Color,
    armLength: Dp = 10.dp,
    strokeWidth: Dp = 2.dp,
): Modifier = drawWithContent {
    drawContent()
    val len = armLength.toPx().coerceAtMost(minOf(size.width, size.height) * 0.35f)
    val sw = strokeWidth.toPx()
    val half = sw / 2f
    val w = size.width
    val h = size.height
    // Top-left
    drawLine(color, Offset(half, half), Offset(len, half), sw)
    drawLine(color, Offset(half, half), Offset(half, len), sw)
    // Top-right
    drawLine(color, Offset(w - len, half), Offset(w - half, half), sw)
    drawLine(color, Offset(w - half, half), Offset(w - half, len), sw)
    // Bottom-left
    drawLine(color, Offset(half, h - half), Offset(len, h - half), sw)
    drawLine(color, Offset(half, h - len), Offset(half, h - half), sw)
    // Bottom-right
    drawLine(color, Offset(w - len, h - half), Offset(w - half, h - half), sw)
    drawLine(color, Offset(w - half, h - len), Offset(w - half, h - half), sw)
}

internal data class ResolvedCyberpunkCornerCuts(
    val topLeftPx: Float,
    val topRightPx: Float,
    val bottomLeftPx: Float,
    val bottomRightPx: Float,
)

private fun resolveCyberpunkCornerCutPx(
    cutDp: Dp,
    maxCutPx: Float,
    density: Density,
): Float {
    if (cutDp <= 0.dp || maxCutPx <= 0f) return 0f
    return with(density) { cutDp.toPx() }.coerceIn(0f, maxCutPx)
}

internal fun resolveCyberpunkCornerCuts(
    cutSize: Dp,
    cornerRadii: SurfaceCornerRadii?,
    layoutDirection: LayoutDirection,
    widthPx: Float,
    heightPx: Float,
    density: Density,
): ResolvedCyberpunkCornerCuts {
    if (widthPx <= 0f || heightPx <= 0f) {
        return ResolvedCyberpunkCornerCuts(0f, 0f, 0f, 0f)
    }
    val maxCut = minOf(widthPx, heightPx) * 0.20f
    return ResolvedCyberpunkCornerCuts(
        topLeftPx = resolveCyberpunkCornerCutPx(
            cutDp = cornerRadii?.topLeft(layoutDirection) ?: cutSize,
            maxCutPx = maxCut,
            density = density,
        ),
        topRightPx = resolveCyberpunkCornerCutPx(
            cutDp = cornerRadii?.topRight(layoutDirection) ?: cutSize,
            maxCutPx = maxCut,
            density = density,
        ),
        bottomLeftPx = resolveCyberpunkCornerCutPx(
            cutDp = cornerRadii?.bottomLeft(layoutDirection) ?: cutSize,
            maxCutPx = maxCut,
            density = density,
        ),
        bottomRightPx = resolveCyberpunkCornerCutPx(
            cutDp = cornerRadii?.bottomRight(layoutDirection) ?: cutSize,
            maxCutPx = maxCut,
            density = density,
        ),
    )
}

/**
 * Draws Cyberpunk chamfered corner neon accent ticks around a panel, sheet, or dialog.
 * Top-left and top-right ticks use [topColor] (defaulting to [color]) so windows with a distinct
 * titlebar surface can maintain independent contrast across top and bottom zones.
 * When [cornerRadii] is supplied, each corner resolves its cut size with [LayoutDirection]
 * awareness and skips flat (`<= 0.dp`) corners.
 */
fun Modifier.cyberpunkCornerTicks(
    color: Color,
    cutSize: Dp = 8.dp,
    armLength: Dp = 10.dp,
    strokeWidth: Dp = 2.dp,
    topColor: Color = color,
    cornerRadii: SurfaceCornerRadii? = null,
): Modifier = drawWithContent {
    drawContent()
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return@drawWithContent
    val minDim = minOf(w, h)
    val maxCut = minDim * 0.20f
    val topLeftCut = resolveCyberpunkCornerCutPx(
        cutDp = cornerRadii?.topLeft(layoutDirection) ?: cutSize,
        maxCutPx = maxCut,
        density = this,
    )
    val topRightCut = resolveCyberpunkCornerCutPx(
        cutDp = cornerRadii?.topRight(layoutDirection) ?: cutSize,
        maxCutPx = maxCut,
        density = this,
    )
    val bottomLeftCut = resolveCyberpunkCornerCutPx(
        cutDp = cornerRadii?.bottomLeft(layoutDirection) ?: cutSize,
        maxCutPx = maxCut,
        density = this,
    )
    val bottomRightCut = resolveCyberpunkCornerCutPx(
        cutDp = cornerRadii?.bottomRight(layoutDirection) ?: cutSize,
        maxCutPx = maxCut,
        density = this,
    )
    if (topLeftCut <= 0f && topRightCut <= 0f && bottomLeftCut <= 0f && bottomRightCut <= 0f) {
        return@drawWithContent
    }
    val len = armLength.toPx().coerceAtMost(minDim * 0.25f)
    val sw = strokeWidth.toPx()
    val half = sw / 2f
    // Top-left chamfer + ticks
    if (topLeftCut > 0f) {
        drawLine(topColor, Offset(half, topLeftCut), Offset(topLeftCut, half), sw)
        drawLine(topColor, Offset(topLeftCut, half), Offset(topLeftCut + len, half), sw)
        drawLine(topColor, Offset(half, topLeftCut), Offset(half, topLeftCut + len), sw)
    }
    // Top-right chamfer + ticks
    if (topRightCut > 0f) {
        drawLine(topColor, Offset(w - topRightCut, half), Offset(w - half, topRightCut), sw)
        drawLine(topColor, Offset(w - topRightCut - len, half), Offset(w - topRightCut, half), sw)
        drawLine(topColor, Offset(w - half, topRightCut), Offset(w - half, topRightCut + len), sw)
    }
    // Bottom-left chamfer + ticks
    if (bottomLeftCut > 0f) {
        drawLine(color, Offset(half, h - bottomLeftCut), Offset(bottomLeftCut, h - half), sw)
        drawLine(color, Offset(bottomLeftCut, h - half), Offset(bottomLeftCut + len, h - half), sw)
        drawLine(color, Offset(half, h - bottomLeftCut - len), Offset(half, h - bottomLeftCut), sw)
    }
    // Bottom-right chamfer + ticks
    if (bottomRightCut > 0f) {
        drawLine(color, Offset(w - bottomRightCut, h - half), Offset(w - half, h - bottomRightCut), sw)
        drawLine(color, Offset(w - bottomRightCut - len, h - half), Offset(w - bottomRightCut, h - half), sw)
        drawLine(color, Offset(w - half, h - bottomRightCut - len), Offset(w - half, h - bottomRightCut), sw)
    }
}

@Immutable
private data class XmbSilkWaveRibbonSpec(
    val yCenterFrac: Float,
    val colors: XmbSilkWaveRibbonColors,
    val freq: Float,
)

/**
 * Serene PlayStation PSP XMB undulating silk wave ribbon backdrop.
 * Gently animates when [animate] is true (respecting [LocalGlassEffectsEnabled],
 * [LocalHighContrastEnabled], and [rememberReducedMotionEnabled]), draws a static luminous
 * ribbon curve when animations are paused or reduced motion is active, and suppresses
 * decorative wave painting in favor of a solid theme background when High Contrast is enabled.
 */
@Composable
fun XmbSilkWaveBackdrop(
    modifier: Modifier = Modifier,
    animate: Boolean = LocalGlassEffectsEnabled.current,
    testTag: String = "psp_xmb_wave_backdrop",
) {
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current
    val reducedMotion = rememberReducedMotionEnabled()
    val decorativeMotionAllowed = LocalDecorativeMotionAllowed.current
    val shouldAnimate =
        AccessibleControlsDefaults.shouldRunDecorativeAnimation(
            requested = animate && !highContrast,
            reducedMotion = reducedMotion,
            decorativeMotionAllowed = decorativeMotionAllowed,
        )
    val phaseState: State<Float> = if (shouldAnimate) {
        val transition = rememberInfiniteTransition(label = "xmb_wave")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 12_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "xmb_phase",
        )
    } else {
        remember { mutableFloatStateOf(0.65f) }
    }
    val backdropBrush = remember(cs.background, cs.surfaceContainerLow) {
        Brush.verticalGradient(
            listOf(
                cs.background,
                cs.surfaceContainerLow.copy(alpha = ColorContrast.XMB_WAVE_BACKDROP_MID_ALPHA),
                cs.background,
            ),
        )
    }
    val ribbons = remember(
        cs.background,
        cs.surfaceContainerLow,
        cs.onSurface,
        cs.onSurfaceVariant,
        cs.primary,
        cs.secondary,
        cs.tertiary,
        highContrast,
    ) {
        val clamped = ColorContrast.resolveXmbSilkWaveRibbons(cs, highContrast = highContrast)
        listOf(
            XmbSilkWaveRibbonSpec(0.32f, clamped[0], 1.0f),
            XmbSilkWaveRibbonSpec(0.46f, clamped[1], 1.35f),
            XmbSilkWaveRibbonSpec(0.60f, clamped[2], 0.78f),
        )
    }
    val ribbonPaths = remember { List(XmbSilkWaveMath.RIBBON_COUNT) { Path() } }
    val crestPaths = remember { List(XmbSilkWaveMath.RIBBON_COUNT) { Path() } }
    val topYs = remember { FloatArray(XmbSilkWaveMath.SAMPLE_COUNT) }
    val density = LocalDensity.current
    val crestStroke = remember(density) {
        Stroke(width = with(density) { 1.25.dp.toPx() }, cap = StrokeCap.Round)
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .testTag(testTag),
    ) {
        val w = size.width
        val h = size.height
        if (w <= 1f || h <= 1f) return@Canvas

        if (highContrast) {
            drawRect(color = cs.background)
            return@Canvas
        }

        val phase = phaseState.value

        // Rich atmospheric vertical backdrop sheen
        drawRect(brush = backdropBrush)

        val steps = XmbSilkWaveMath.STEPS
        ribbons.forEachIndexed { idx, ribbon ->
            XmbSilkWaveMath.sampleTopEdgeYs(
                height = h,
                yCenterFrac = ribbon.yCenterFrac,
                freq = ribbon.freq,
                phase = phase,
                ribbonIndex = idx,
                outTopY = topYs,
            )

            val path = ribbonPaths[idx]
            path.rewind()
            for (i in 0..steps) {
                val x = (i.toFloat() / steps) * w
                val y = topYs[i]
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            for (i in steps downTo 0) {
                val t = i.toFloat() / steps
                val x = t * w
                val y = XmbSilkWaveMath.bottomEdgeY(
                    t = t,
                    height = h,
                    yCenterFrac = ribbon.yCenterFrac,
                    freq = ribbon.freq,
                    phase = phase,
                    ribbonIndex = idx,
                )
                path.lineTo(x, y)
            }
            path.close()
            drawPath(path = path, color = ribbon.colors.fillColor)

            // Crisp luminous silk top crest hairline (reuses cached topYs without recomputing sin)
            val crest = crestPaths[idx]
            crest.rewind()
            for (i in 0..steps) {
                val x = (i.toFloat() / steps) * w
                val y = topYs[i]
                if (i == 0) crest.moveTo(x, y) else crest.lineTo(x, y)
            }
            drawPath(
                path = crest,
                color = ribbon.colors.crestColor,
                style = crestStroke,
            )
        }
    }
}

/**
 * Iconic Winamp segmented LED spectrum equalizer bar readout with falling peak-hold caps.
 * Uses theme semantic `ok` (bottom), `warn` (mid), `error` (peak), and `onSurface` (peak cap)
 * colors so it stays 100% palette-orthogonal and contrast-safe. Reads the animation phase
 * [State] only inside [Canvas] draw scope to avoid per-frame recompositions, accepts optional
 * live telemetry [levels], and respects [rememberReducedMotionEnabled] and
 * [LocalDecorativeMotionAllowed] by freezing bars and peak caps on the static pattern.
 */
@Composable
fun WinampEqVisualizer(
    modifier: Modifier = Modifier,
    active: Boolean = true,
    bars: Int = 8,
    levels: FloatArray? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val reducedMotion = rememberReducedMotionEnabled()
    val decorativeMotionAllowed = LocalDecorativeMotionAllowed.current
    val shouldAnimate =
        AccessibleControlsDefaults.shouldRunDecorativeAnimation(
            requested = active,
            reducedMotion = reducedMotion,
            decorativeMotionAllowed = decorativeMotionAllowed,
        )
    val tickState: State<Float>? = if (shouldAnimate) {
        val transition = rememberInfiniteTransition(label = "winamp_eq")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2_400, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "eq_phase",
        )
    } else {
        null
    }
    val bandCount = WinampEqMath.clampBandCount(bars)
    val peaks = remember(bandCount) { FloatArray(bandCount) }
    val peakCapColor = cs.onSurface.copy(alpha = 0.88f)
    val unlitColor = cs.outlineVariant.copy(alpha = 0.22f)

    Canvas(
        modifier = modifier.testTag("winamp_eq_visualizer"),
    ) {
        val tick = tickState?.value ?: WinampEqMath.STATIC_PHASE
        val bands = bandCount
        val segments = WinampEqMath.SEGMENTS
        val gapX = 2.dp.toPx()
        val verticalGeometry = WinampEqMath.resolveVerticalGeometry(
            canvasHeightPx = size.height,
            preferredGapYPx = 1.5.dp.toPx(),
            segments = segments,
        )
        val gapY = verticalGeometry.gapYPx
        val barW = ((size.width - gapX * (bands - 1)) / bands).coerceAtLeast(2f)
        val segH = verticalGeometry.segmentHeightPx
        val peakCapH = verticalGeometry.peakCapHeightPx

        for (b in 0 until bands) {
            val level = WinampEqMath.resolveBandLevel(
                bandIndex = b,
                tick = tick,
                levels = levels,
                animate = shouldAnimate,
            )
            val peak = WinampEqMath.updatePeakHold(
                peaks = peaks,
                bandIndex = b,
                currentLevel = level,
                animate = shouldAnimate,
            )
            val litCount = WinampEqMath.litSegmentCount(level, segments)
            val left = b * (barW + gapX)

            for (s in 0 until segments) {
                val top = size.height - (s + 1) * segH - s * gapY
                val segColor = when {
                    s >= segments - 1 -> cs.error
                    s >= segments - 3 -> lp.warn
                    else -> lp.ok
                }
                drawRect(
                    color = if (s < litCount) segColor else unlitColor,
                    topLeft = Offset(left, top),
                    size = Size(barW, segH),
                )
            }

            if (peak > 0f) {
                val peakTop = (size.height * (1f - peak))
                    .coerceIn(0f, (size.height - peakCapH).coerceAtLeast(0f))
                drawRect(
                    color = peakCapColor,
                    topLeft = Offset(left, peakTop),
                    size = Size(barW, peakCapH),
                )
            }
        }
    }
}

/**
 * Classic Mac OS X Aqua left-aligned decorative translucent traffic-light window gel dots
 * derived purely from semantic `error`, `warn`, and `ok` theme tokens.
 */
@Composable
fun MacAquaTrafficLights(
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val dotColors = listOf(cs.error, lp.warn, lp.ok)
    Row(
        modifier = modifier.testTag("mac_aqua_traffic_lights"),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        dotColors.forEach { color ->
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .macAquaGel(base = color, highlight = lp.specularHighlight, cornerRadius = 6.dp),
            )
        }
    }
}

/**
 * Theme-aware `Modifier.Node` helper for applying Liquid Glass refractive surface
 * using the active theme colors and [LocalGlassEffectsEnabled] in the draw phase.
 */
fun Modifier.themedLiquidGlass(
    cornerRadius: Dp = 22.dp,
    alpha: Float = 0.80f,
    refractionStrength: Float = 1.0f,
    bottomCornerRadius: Dp = cornerRadius,
    borderColor: Color? = null,
    tintOverride: Color? = null,
    rimWidth: Dp = 1.dp,
    drawRim: Boolean = true,
    cornerRadii: SurfaceCornerRadii? = null,
    isLightOverride: Boolean? = null,
): Modifier = this then ThemedLiquidGlassElement(
    cornerRadius = cornerRadius,
    alpha = alpha,
    refractionStrength = refractionStrength,
    bottomCornerRadius = bottomCornerRadius,
    borderColor = borderColor,
    tintOverride = tintOverride,
    rimWidth = rimWidth,
    drawRim = drawRim,
    cornerRadii = cornerRadii,
    isLightOverride = isLightOverride,
)

internal data class ThemedLiquidGlassElement(
    val cornerRadius: Dp,
    val alpha: Float,
    val refractionStrength: Float,
    val bottomCornerRadius: Dp,
    val borderColor: Color?,
    val tintOverride: Color?,
    val rimWidth: Dp,
    val drawRim: Boolean,
    val cornerRadii: SurfaceCornerRadii?,
    val isLightOverride: Boolean?,
) : ModifierNodeElement<ThemedLiquidGlassNode>() {

    override fun create(): ThemedLiquidGlassNode = ThemedLiquidGlassNode(
        cornerRadius = cornerRadius,
        alpha = alpha,
        refractionStrength = refractionStrength,
        bottomCornerRadius = bottomCornerRadius,
        borderColor = borderColor,
        tintOverride = tintOverride,
        rimWidth = rimWidth,
        drawRim = drawRim,
        cornerRadii = cornerRadii,
        isLightOverride = isLightOverride,
    )

    override fun update(node: ThemedLiquidGlassNode) {
        node.update(
            cornerRadius = cornerRadius,
            alpha = alpha,
            refractionStrength = refractionStrength,
            bottomCornerRadius = bottomCornerRadius,
            borderColor = borderColor,
            tintOverride = tintOverride,
            rimWidth = rimWidth,
            drawRim = drawRim,
            cornerRadii = cornerRadii,
            isLightOverride = isLightOverride,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "themedLiquidGlass"
        properties["cornerRadius"] = cornerRadius
        properties["alpha"] = alpha
        properties["refractionStrength"] = refractionStrength
        properties["bottomCornerRadius"] = bottomCornerRadius
        properties["borderColor"] = borderColor
        properties["tintOverride"] = tintOverride
        properties["rimWidth"] = rimWidth
        properties["drawRim"] = drawRim
        if (cornerRadii != null) {
            properties["cornerRadii"] = cornerRadii
        }
        if (isLightOverride != null) {
            properties["isLightOverride"] = isLightOverride
        }
    }
}

internal class ThemedLiquidGlassNode(
    private var cornerRadius: Dp,
    private var alpha: Float,
    private var refractionStrength: Float,
    private var bottomCornerRadius: Dp,
    private var borderColor: Color?,
    private var tintOverride: Color?,
    private var rimWidth: Dp,
    private var drawRim: Boolean,
    private var cornerRadii: SurfaceCornerRadii?,
    private var isLightOverride: Boolean?,
) : Modifier.Node(),
    DrawModifierNode,
    CompositionLocalConsumerModifierNode {

    private var cachedAgslShader: RuntimeShader? = null
    private var shaderInitialized: Boolean = false
    private val drawCache = LiquidGlassDrawCache()

    fun update(
        cornerRadius: Dp,
        alpha: Float,
        refractionStrength: Float,
        bottomCornerRadius: Dp,
        borderColor: Color?,
        tintOverride: Color?,
        rimWidth: Dp,
        drawRim: Boolean,
        cornerRadii: SurfaceCornerRadii?,
        isLightOverride: Boolean?,
    ) {
        val changed = this.cornerRadius != cornerRadius ||
            this.alpha != alpha ||
            this.refractionStrength != refractionStrength ||
            this.bottomCornerRadius != bottomCornerRadius ||
            this.borderColor != borderColor ||
            this.tintOverride != tintOverride ||
            this.rimWidth != rimWidth ||
            this.drawRim != drawRim ||
            this.cornerRadii != cornerRadii ||
            this.isLightOverride != isLightOverride
        this.cornerRadius = cornerRadius
        this.alpha = alpha
        this.refractionStrength = refractionStrength
        this.bottomCornerRadius = bottomCornerRadius
        this.borderColor = borderColor
        this.tintOverride = tintOverride
        this.rimWidth = rimWidth
        this.drawRim = drawRim
        this.cornerRadii = cornerRadii
        this.isLightOverride = isLightOverride
        if (changed && isAttached) {
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        val cs = currentValueOf(LocalLinkpointColorScheme)
        val glassEnabled = currentValueOf(LocalGlassEffectsEnabled)
        val resolvedBaseColor = tintOverride ?: cs.surfaceContainerHigh
        val opaqueSurfaceColor = resolvedBaseColor.copy(alpha = 1f)
        val maxRadiusPx = (size.minDimension / 2f).coerceAtLeast(0f)
        val topLeftRadiusPx = (cornerRadii?.topLeft(layoutDirection) ?: cornerRadius).toPx().coerceIn(0f, maxRadiusPx)
        val topRightRadiusPx = (cornerRadii?.topRight(layoutDirection) ?: cornerRadius).toPx().coerceIn(0f, maxRadiusPx)
        val bottomRightRadiusPx = (cornerRadii?.bottomRight(layoutDirection) ?: bottomCornerRadius).toPx().coerceIn(0f, maxRadiusPx)
        val bottomLeftRadiusPx = (cornerRadii?.bottomLeft(layoutDirection) ?: bottomCornerRadius).toPx().coerceIn(0f, maxRadiusPx)
        val topCorner = CornerRadius(topLeftRadiusPx, topLeftRadiusPx)
        val rimStroke = if (drawRim) drawCache.rimStroke(strokeWidthPx = rimWidth.toPx()) else null
        val asymmetricPath = drawCache.asymmetricPath(
            size = size,
            topLeftRadiusPx = topLeftRadiusPx,
            topRightRadiusPx = topRightRadiusPx,
            bottomRightRadiusPx = bottomRightRadiusPx,
            bottomLeftRadiusPx = bottomLeftRadiusPx,
        )

        val look = currentValueOf(LocalLinkpointLook)
        val highContrast = currentValueOf(LocalHighContrastEnabled) || look.highContrast
        if (!glassEnabled || highContrast) {
            val fallbackWidth = if (highContrast) rimWidth.coerceAtLeast(look.controlBorderWidth.coerceAtLeast(2.dp)) else rimWidth
            val fallbackRimStroke = if (drawRim) drawCache.rimStroke(strokeWidthPx = fallbackWidth.toPx()) else null
            val opaqueBorderColor = drawCache.resolvedBorderColor(
                explicitBorderColor = borderColor,
                outlineVariant = cs.outlineVariant,
                surfaceContainerHigh = opaqueSurfaceColor,
                minChromeContrast = maxOf(look.chromeFloor, ColorContrast.chromeFloor(highContrast)),
            )
            drawOpaqueGlassFallback(
                fillColor = opaqueSurfaceColor,
                topCorner = topCorner,
                asymmetricPath = asymmetricPath,
                borderColor = opaqueBorderColor,
                rimStroke = fallbackRimStroke,
            )
            drawContent()
            return
        }

        val lp = currentValueOf(LocalLinkpoint)
        val highlight = lp.specularHighlight
        val isLight = isLightOverride ?: lp.isLight
        val tint = drawCache.resolvedLiquidGlassTint(
            baseTint = resolvedBaseColor,
            paletteOverlayEnabled = look.paletteOverlayEnabled,
            overlayColor = look.paletteOverlayColor,
            overlayOpacity = look.paletteOverlayOpacity,
            overlayBlendMode = look.paletteOverlayBlendMode,
            alpha = alpha,
            highlight = highlight,
            isLight = isLight,
            refractionStrength = refractionStrength,
            minTextContrast = look.textFloor,
        )
        val resolvedBorderColor = drawCache.resolvedLiquidGlassBorderColor(
            explicitBorderColor = borderColor,
            outlineVariant = cs.outlineVariant,
            opaqueSurfaceColor = opaqueSurfaceColor,
            tint = tint,
            highlight = highlight,
            isLight = isLight,
            refractionStrength = refractionStrength,
            minChromeContrast = look.chromeFloor,
        )

        val (agslShader, shaderBrush) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (!shaderInitialized) {
                cachedAgslShader = runCatching { RuntimeShader(LiquidGlassShaderSources.REFRACTIVE_GLASS_AGSL) }.getOrNull()
                shaderInitialized = true
            }
            val shader = cachedAgslShader
            val brush = shader?.let { activeShader ->
                drawCache.shaderBrush(shaderKey = activeShader) { ShaderBrush(activeShader) }
            }
            shader to brush
        } else {
            null to null
        }

        val fallbackFillBrush = drawCache.fallbackFillBrush(tint)
        val specularCapBrush = drawCache.specularCapBrush(highlight, isLight)

        drawLiquidGlassSurface(
            agslShader = agslShader,
            shaderBrush = shaderBrush,
            rimStroke = rimStroke,
            tint = tint,
            accent = cs.primary,
            highlight = highlight,
            topLeftRadiusPx = topLeftRadiusPx,
            topRightRadiusPx = topRightRadiusPx,
            bottomRightRadiusPx = bottomRightRadiusPx,
            bottomLeftRadiusPx = bottomLeftRadiusPx,
            topCorner = topCorner,
            asymmetricPath = asymmetricPath,
            isLight = isLight,
            refractionStrength = refractionStrength,
            borderColor = resolvedBorderColor,
            fallbackFillBrush = fallbackFillBrush,
            specularCapBrush = specularCapBrush,
        )
        drawContent()
    }
}

internal data class ThemedOutlinedButtonBorderPolicy(
    val useFrostedRimBorder: Boolean,
    val buttonBorder: BorderStroke?,
    val frostedRimBorderColor: Color,
    val frostedRimBorderWidth: Dp,
)

internal fun resolveThemedOutlinedButtonBorderPolicy(
    enabled: Boolean,
    isRetroBevel: Boolean,
    look: ResolvedLook,
    stateTokens: ThemedControlStateTokens,
    glassEnabled: Boolean,
    callerBorder: BorderStroke? = null,
): ThemedOutlinedButtonBorderPolicy {
    val effectiveCallerBorder = if (isRetroBevel && callerBorder?.brush is SolidColor) {
        null
    } else {
        callerBorder
    }
    val resolvedBorder = effectiveCallerBorder ?: resolveThemedOutlinedButtonBorder(
        enabled = enabled,
        isRetroBevel = isRetroBevel,
        look = look,
        stateTokens = stateTokens,
    )
    val defaultRimColor = if (enabled) {
        look.outlinedButtonBorder
    } else {
        stateTokens.buttonOutlinedDisabledBorderColor
    }
    val isFrostedShader = !isRetroBevel &&
        look.surfaceTreatment == SurfaceTreatment.FROSTED &&
        glassEnabled &&
        enabled
    val solidBorderColor = (resolvedBorder?.brush as? SolidColor)?.value
    val routeToFrostedRim = isFrostedShader && (resolvedBorder == null || solidBorderColor != null)
    return ThemedOutlinedButtonBorderPolicy(
        useFrostedRimBorder = routeToFrostedRim,
        buttonBorder = if (routeToFrostedRim) null else resolvedBorder,
        frostedRimBorderColor = solidBorderColor ?: defaultRimColor,
        frostedRimBorderWidth = resolvedBorder?.width ?: look.controlBorderWidth,
    )
}

internal data class FrostedSurfaceTreatmentSpec(
    val tint: Color,
    val highlight: Color,
    val isLight: Boolean,
    val compositeEnvelope: List<Color>,
    val rimBorderColor: Color,
    val contentColor: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val primary: Color,
    val secondary: Color,
    val tertiary: Color,
    val error: Color,
)

/**
 * Pure, JVM-testable resolver for frosted [Modifier.themedSurfaceTreatment] containers.
 * Derives polarity from [resolvedContainer] via [ColorContrast.isLightSurface], applies palette
 * overlays before [ColorContrast.resolveLiquidGlassTint], and calibrates rim, primary content,
 * `onSurface`, `onSurfaceVariant`, `primary`, `secondary`, `tertiary`, and `error` colors against
 * the full frosted composite envelope.
 */
internal fun resolveFrostedSurfaceTreatment(
    resolvedContainer: Color,
    isLight: Boolean,
    colorScheme: ColorScheme,
    frostedRimBorderColor: Color = colorScheme.outlineVariant,
    rawContentColor: Color = colorScheme.onSurface,
    overlayColor: Color = Color.Unspecified,
    overlayOpacity: Float = 0f,
    overlayBlendMode: String? = null,
    alpha: Float = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
    refractionStrength: Float = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
    minTextContrast: Double = ColorContrast.WCAG_AA_TEXT,
    minChromeContrast: Double = ColorContrast.WCAG_AA_CHROME,
): FrostedSurfaceTreatmentSpec {
    val opaqueContainer = resolvedContainer.copy(alpha = 1f)
    val isLightBackdrop = if (resolvedContainer == Color.Unspecified || resolvedContainer == Color.Transparent) {
        isLight
    } else {
        ColorContrast.isLightSurface(opaqueContainer)
    }
    val highlight = ColorContrast.defaultLiquidGlassHighlight(colorScheme.onSurface, isLightBackdrop)
    val overlaidContainer = applyLiquidGlassOverlayTint(
        tint = opaqueContainer,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
    )
    val calibratedTint = ColorContrast.resolveLiquidGlassTint(
        baseTint = overlaidContainer,
        alpha = alpha,
        highlight = highlight,
        isLight = isLightBackdrop,
        refractionStrength = refractionStrength,
        minTextContrast = minTextContrast,
    )
    val envelope = listOf(opaqueContainer) + ColorContrast.liquidGlassCompositeEnvelope(
        tint = calibratedTint,
        highlight = highlight,
        isLight = isLightBackdrop,
        refractionStrength = refractionStrength,
    )
    return FrostedSurfaceTreatmentSpec(
        tint = calibratedTint,
        highlight = highlight,
        isLight = isLightBackdrop,
        compositeEnvelope = envelope,
        rimBorderColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = frostedRimBorderColor,
            backgrounds = envelope,
            minRatio = minChromeContrast,
        ),
        contentColor = ColorContrast.ensureMinContrastAgainstAll(
            fg = rawContentColor,
            backgrounds = envelope,
            minRatio = minTextContrast,
        ),
        onSurface = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurface,
            backgrounds = envelope,
            minRatio = minTextContrast,
        ),
        onSurfaceVariant = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.onSurfaceVariant,
            backgrounds = envelope,
            minRatio = minTextContrast,
        ),
        primary = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.primary,
            backgrounds = envelope,
            minRatio = minTextContrast,
        ),
        secondary = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.secondary,
            backgrounds = envelope,
            minRatio = minTextContrast,
        ),
        tertiary = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.tertiary,
            backgrounds = envelope,
            minRatio = minTextContrast,
        ),
        error = ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.error,
            backgrounds = envelope,
            minRatio = minTextContrast,
        ),
    )
}

internal fun Modifier.themedSurfaceTreatment(
    surfaceTreatment: SurfaceTreatment,
    resolvedContainer: Color,
    isLight: Boolean,
    colorScheme: ColorScheme,
    cornerRadius: Dp,
    bevelThickness: Dp,
    glassEnabled: Boolean,
    useShaderBackdrop: Boolean,
    frostedRimBorderColor: Color = colorScheme.outlineVariant,
    frostedRimBorderWidth: Dp = 1.dp,
    overlayColor: Color = Color.Unspecified,
    overlayOpacity: Float = 0f,
    overlayBlendMode: String? = null,
    isSharpBevel: Boolean = false,
    bottomCornerRadius: Dp = cornerRadius,
    drawRim: Boolean = false,
    cornerRadii: SurfaceCornerRadii? = null,
    doubleBevel: Boolean = bevelThickness >= 2.dp,
    bevelRaised: Boolean = true,
    enabled: Boolean = true,
    minTextContrast: Double = ColorContrast.WCAG_AA_TEXT,
    minChromeContrast: Double = ColorContrast.WCAG_AA_CHROME,
): Modifier {
    val isLightBackdrop = if (resolvedContainer == Color.Unspecified || resolvedContainer == Color.Transparent) {
        isLight
    } else {
        ColorContrast.isLightSurface(resolvedContainer)
    }
    val highlightColor = if (isLightBackdrop) colorScheme.surfaceContainerLowest else colorScheme.onSurface
    return when {
        resolvedContainer == Color.Transparent -> this

        surfaceTreatment == SurfaceTreatment.BEVEL && isSharpBevel ->
            bevel3DFrame(raised = bevelRaised, thickness = bevelThickness, doubleBevel = doubleBevel)

        surfaceTreatment == SurfaceTreatment.BEVEL ->
            roundedTactileBevel(
                cornerRadius = cornerRadius,
                bottomCornerRadius = bottomCornerRadius,
                raised = bevelRaised,
                drawRim = drawRim,
                cornerRadii = cornerRadii,
                enabled = enabled,
            )

        surfaceTreatment == SurfaceTreatment.GLOSS && useShaderBackdrop && glassEnabled -> {
            val glossColors = resolveFrutigerAeroGlossColors(colorScheme)
            frutigerAeroGloss(
                base = resolvedContainer,
                accent = glossColors.accent,
                highlight = glossColors.highlight,
                cornerRadius = cornerRadius,
                glassEnabled = true,
                bottomCornerRadius = bottomCornerRadius,
                drawRim = drawRim,
                cornerRadii = cornerRadii,
            )
        }

        surfaceTreatment == SurfaceTreatment.GLOSS -> {
            val glossHighlight = resolveFrutigerAeroGlossColors(colorScheme).highlight
            val upperPeak = ColorContrast.aeroGlossUpperPeak(ColorContrast.relativeLuminance(resolvedContainer))
            val upperFloor = upperPeak * ColorContrast.AERO_GLOSS_HORIZON_RATIO
            val edgeAlpha = (upperPeak * 1.8f).coerceAtMost(0.42f)
            drawWithCache {
                val sheenHeight = size.height * 0.48f
                val sheenBrush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to glossHighlight.copy(alpha = upperPeak),
                        0.85f to glossHighlight.copy(alpha = upperFloor),
                        1.0f to Color.Transparent,
                    ),
                    startY = 0f,
                    endY = sheenHeight,
                )
                val edgePx = 1.dp.toPx()
                val edgeColor = glossHighlight.copy(alpha = edgeAlpha)
                onDrawBehind {
                    drawRect(
                        brush = sheenBrush,
                        topLeft = Offset.Zero,
                        size = Size(size.width, sheenHeight),
                    )
                    drawRect(
                        color = edgeColor,
                        topLeft = Offset.Zero,
                        size = Size(size.width, edgePx),
                    )
                }
            }
        }

        surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN -> macAquaPorcelainSurface(
            cornerRadius = cornerRadius,
            bottomCornerRadius = bottomCornerRadius,
            cornerRadii = cornerRadii,
            containerColor = resolvedContainer,
        )

        surfaceTreatment == SurfaceTreatment.FROSTED && useShaderBackdrop && glassEnabled -> {
            val frostedSpec = resolveFrostedSurfaceTreatment(
                resolvedContainer = resolvedContainer,
                isLight = isLight,
                colorScheme = colorScheme,
                frostedRimBorderColor = frostedRimBorderColor,
                overlayColor = overlayColor,
                overlayOpacity = overlayOpacity,
                overlayBlendMode = overlayBlendMode,
                minTextContrast = minTextContrast,
                minChromeContrast = minChromeContrast,
            )
            liquidGlassSurface(
                tint = frostedSpec.tint,
                accent = colorScheme.primary,
                highlight = frostedSpec.highlight,
                cornerRadius = cornerRadius,
                isLight = frostedSpec.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                glassEnabled = true,
                borderColor = frostedSpec.rimBorderColor,
                bottomCornerRadius = bottomCornerRadius,
                rimWidth = frostedRimBorderWidth,
                drawRim = drawRim,
                cornerRadii = cornerRadii,
            )
        }

        surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled -> drawBehind {
            val edgePx = 1.dp.toPx()
            drawRect(
                color = highlightColor.copy(alpha = 0.16f),
                topLeft = Offset.Zero,
                size = Size(size.width, edgePx),
            )
        }

        else -> this
    }
}

internal data class WinampEqTelemetry(
    val active: Boolean,
    val levels: FloatArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WinampEqTelemetry) return false
        return active == other.active && levels.contentEquals(other.levels)
    }

    override fun hashCode(): Int = 31 * active.hashCode() + levels.contentHashCode()
}

internal data class WinampEqVerticalGeometry(
    val segmentHeightPx: Float,
    val gapYPx: Float,
    val peakCapHeightPx: Float,
) {
    fun totalHeightPx(segments: Int = WinampEqMath.SEGMENTS): Float {
        val safeSegments = segments.coerceAtLeast(1)
        return safeSegments * segmentHeightPx + (safeSegments - 1) * gapYPx
    }
}

internal object WinampEqMath {
    const val MIN_BANDS: Int = 3
    const val MAX_BANDS: Int = 16
    const val SEGMENTS: Int = 6
    const val STATIC_PHASE: Float = 0.5f
    const val PEAK_DECAY_PER_FRAME: Float = 0.018f
    private const val MIN_SEGMENT_HEIGHT_PX: Float = 1.5f
    private const val PREPARING_STREAM_GAIN: Float = 0.45f
    private const val PLAYING_STREAM_GAIN: Float = 1.0f
    private const val NEUTRAL_FPS_FACTOR: Float = 0.75f
    private const val MIN_FPS_FACTOR: Float = 0.55f
    private const val FPS_REFERENCE: Float = 60f

    private val baseWeights = floatArrayOf(0.85f, 0.95f, 0.72f, 0.90f, 0.68f, 0.82f, 0.58f, 0.76f)

    fun clampBandCount(bars: Int): Int = bars.coerceIn(MIN_BANDS, MAX_BANDS)

    fun resolveVerticalGeometry(
        canvasHeightPx: Float,
        preferredGapYPx: Float,
        segments: Int = SEGMENTS,
        minSegmentHeightPx: Float = MIN_SEGMENT_HEIGHT_PX,
    ): WinampEqVerticalGeometry {
        if (!canvasHeightPx.isFinite() || canvasHeightPx <= 0f) {
            return WinampEqVerticalGeometry(segmentHeightPx = 0f, gapYPx = 0f, peakCapHeightPx = 0f)
        }
        val safeSegments = segments.coerceAtLeast(1)
        val gapCount = safeSegments - 1
        val safePreferredGap = if (preferredGapYPx.isFinite()) preferredGapYPx.coerceAtLeast(0f) else 0f
        val safeMinSeg = if (minSegmentHeightPx.isFinite()) minSegmentHeightPx.coerceAtLeast(0f) else 0f
        val gapY = if (gapCount == 0) {
            0f
        } else {
            val maxGapForMinSeg = ((canvasHeightPx - safeSegments * safeMinSeg) / gapCount).coerceAtLeast(0f)
            minOf(safePreferredGap, maxGapForMinSeg)
        }
        val segH = ((canvasHeightPx - gapCount * gapY) / safeSegments).coerceAtLeast(0f)
        val peakCapH = (segH * 0.55f).coerceAtLeast(minOf(safeMinSeg, segH)).coerceAtMost(canvasHeightPx)
        return WinampEqVerticalGeometry(
            segmentHeightPx = segH,
            gapYPx = gapY,
            peakCapHeightPx = peakCapH,
        )
    }

    fun fromLiveTelemetry(
        parcelAudio: ParcelAudioState,
        audioSettings: AudioSettings,
        connectionState: ConnectionState,
        fps: Int?,
        bars: Int,
    ): WinampEqTelemetry {
        val bandCount = clampBandCount(bars)
        if (connectionState != ConnectionState.CONNECTED) {
            return WinampEqTelemetry(active = false, levels = FloatArray(bandCount))
        }

        val musicGain = streamActivityGain(parcelAudio.music) * audioSettings.effectiveMusicVolume.coerceIn(0f, 1f)
        val mediaGain = streamActivityGain(parcelAudio.mediaStatus) * audioSettings.effectiveMediaVolume.coerceIn(0f, 1f)
        if (musicGain <= 0f && mediaGain <= 0f) {
            return WinampEqTelemetry(active = false, levels = FloatArray(bandCount))
        }

        val fpsFactor = when {
            fps == null || fps <= 0 -> NEUTRAL_FPS_FACTOR
            else -> MIN_FPS_FACTOR + (1f - MIN_FPS_FACTOR) * (fps.coerceIn(0, FPS_REFERENCE.toInt()) / FPS_REFERENCE)
        }
        val levels = FloatArray(bandCount) { bandIndex ->
            val position = if (bandCount <= 1) 0f else bandIndex.toFloat() / (bandCount - 1).toFloat()
            val weight = baseWeights[bandIndex % baseWeights.size]
            val musicBand = musicGain * (1f - 0.30f * position)
            val mediaBand = mediaGain * (0.70f + 0.30f * position)
            val combined = maxOf(musicBand, mediaBand) + 0.20f * minOf(musicBand, mediaBand)
            sanitizeLevel(combined * weight * fpsFactor)
        }
        return WinampEqTelemetry(active = true, levels = levels)
    }

    private fun streamActivityGain(status: StreamStatus): Float = when (status) {
        StreamStatus.PLAYING -> PLAYING_STREAM_GAIN
        StreamStatus.PREPARING -> PREPARING_STREAM_GAIN
        StreamStatus.IDLE, StreamStatus.PAUSED, StreamStatus.ERROR -> 0f
    }

    fun harmonicMultiplier(bandIndex: Int): Int = 1 + (bandIndex.coerceAtLeast(0) % 3)

    private fun harmonicWave(bandIndex: Int, tick: Float): Float {
        val safeBand = bandIndex.coerceAtLeast(0)
        val harmonic = harmonicMultiplier(safeBand)
        val phase = tick.toDouble() * harmonic + safeBand * 0.9
        return abs(sin(phase)).toFloat()
    }

    fun syntheticBandLevel(bandIndex: Int, tick: Float): Float {
        val safeBand = bandIndex.coerceAtLeast(0)
        val weight = baseWeights[safeBand % baseWeights.size]
        val wave = harmonicWave(safeBand, tick)
        return ((0.22f + wave * 0.78f) * weight).coerceIn(0.16f, 1f)
    }

    fun sanitizeLevel(raw: Float): Float = if (raw.isNaN()) 0f else raw.coerceIn(0f, 1f)

    fun resolveBandLevel(
        bandIndex: Int,
        tick: Float,
        levels: FloatArray?,
        animate: Boolean = false,
    ): Float {
        if (levels == null || levels.isEmpty()) {
            return syntheticBandLevel(bandIndex, tick)
        }
        val baseLevel = if (bandIndex in levels.indices) {
            sanitizeLevel(levels[bandIndex])
        } else {
            0f
        }
        if (!animate || baseLevel <= 0f) {
            return baseLevel
        }
        val wave = harmonicWave(bandIndex, tick)
        return sanitizeLevel(baseLevel * (0.22f + wave * 0.78f))
    }

    fun litSegmentCount(level: Float, segments: Int = SEGMENTS): Int {
        val safeSegments = segments.coerceAtLeast(1)
        return (sanitizeLevel(level) * safeSegments).roundToInt().coerceIn(0, safeSegments)
    }

    fun updatePeakHold(
        peaks: FloatArray,
        bandIndex: Int,
        currentLevel: Float,
        animate: Boolean,
        decayStep: Float = PEAK_DECAY_PER_FRAME,
    ): Float {
        val level = sanitizeLevel(currentLevel)
        if (bandIndex !in peaks.indices) return level
        val nextPeak = if (!animate) {
            level
        } else {
            val previous = sanitizeLevel(peaks[bandIndex])
            if (level >= previous) {
                level
            } else {
                (previous - decayStep.coerceAtLeast(0f)).coerceAtLeast(level)
            }
        }
        peaks[bandIndex] = nextPeak
        return nextPeak
    }
}

internal object XmbSilkWaveMath {
    const val RIBBON_COUNT: Int = 3
    const val STEPS: Int = 36
    const val SAMPLE_COUNT: Int = STEPS + 1
    val RIBBON_Y_CENTER_FRACS: FloatArray = floatArrayOf(0.32f, 0.46f, 0.60f)
    val RIBBON_FREQS: FloatArray = floatArrayOf(1.0f, 1.35f, 0.78f)

    fun topEdgeY(
        t: Float,
        height: Float,
        yCenterFrac: Float,
        freq: Float,
        phase: Float,
        ribbonIndex: Int,
    ): Float {
        val baseY = height * yCenterFrac
        val wave = sin(t * PI * 2.0 * freq + phase + ribbonIndex * 1.4).toFloat() * (height * 0.045f)
        return baseY + wave
    }

    fun bottomEdgeY(
        t: Float,
        height: Float,
        yCenterFrac: Float,
        freq: Float,
        phase: Float,
        ribbonIndex: Int,
    ): Float {
        val baseY = height * yCenterFrac
        val bandHeight = height * (0.09f + ribbonIndex * 0.02f)
        val wave = sin(t * PI * 2.0 * freq + phase + ribbonIndex * 1.4 + 0.9f).toFloat() * (height * 0.045f)
        return baseY + wave + bandHeight
    }

    fun sampleTopEdgeYs(
        height: Float,
        yCenterFrac: Float,
        freq: Float,
        phase: Float,
        ribbonIndex: Int,
        outTopY: FloatArray,
    ) {
        require(outTopY.size >= SAMPLE_COUNT) {
            "Expected outTopY size >= $SAMPLE_COUNT, got ${outTopY.size}"
        }
        for (i in 0..STEPS) {
            val t = i.toFloat() / STEPS
            outTopY[i] = topEdgeY(
                t = t,
                height = height,
                yCenterFrac = yCenterFrac,
                freq = freq,
                phase = phase,
                ribbonIndex = ribbonIndex,
            )
        }
    }
}
