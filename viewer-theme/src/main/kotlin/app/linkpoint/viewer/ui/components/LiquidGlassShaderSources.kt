package app.linkpoint.viewer.ui.components

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointColorScheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.UiEffectsPolicy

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

        fun cyberpunkChamfer(cutSize: Dp = 8.dp): SurfaceCornerRadii = SurfaceCornerRadii(
            topStart = 0.dp,
            topEnd = cutSize,
            bottomEnd = 0.dp,
            bottomStart = cutSize,
        )
    }
}

internal fun hasAsymmetricCorners(
    topLeftRadiusPx: Float,
    topRightRadiusPx: Float,
    bottomRightRadiusPx: Float,
    bottomLeftRadiusPx: Float,
): Boolean = topLeftRadiusPx != topRightRadiusPx ||
    topLeftRadiusPx != bottomRightRadiusPx ||
    topLeftRadiusPx != bottomLeftRadiusPx

/**
 * Clamps a Liquid Glass AGSL shader corner radius in pixels to `[0, min(w, h) * 0.5]`
 * so pill call sites (e.g. `999.dp`) and circular overlays clamp to half the shortest side,
 * matching Compose `drawRoundRect` and `REFRACTIVE_GLASS_AGSL`, while degenerate zero,
 * negative, or non-finite dimensions never produce `NaN` in `sdRoundBox`.
 */
fun clampLiquidGlassCornerRadiusPx(
    radiusPx: Float,
    widthPx: Float,
    heightPx: Float,
): Float {
    val safeWidth = if (widthPx.isFinite()) widthPx.coerceAtLeast(1f) else 1f
    val safeHeight = if (heightPx.isFinite()) heightPx.coerceAtLeast(1f) else 1f
    val maxAllowed = minOf(safeWidth, safeHeight) * 0.5f
    if (radiusPx.isNaN()) return 0f
    return radiusPx.coerceIn(0f, maxAllowed)
}

/**
 * Reusable per-surface draw cache for Liquid Glass surfaces, eliminating per-frame [Stroke],
 * [ShaderBrush], [Brush], [Path], WCAG tint, and WCAG border-contrast recomputations.
 */
class LiquidGlassDrawCache {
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
fun applyLiquidGlassOverlayTint(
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
fun resolveBackdropBlurRadiusPx(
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

internal fun asymmetricRoundRectPath(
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

internal fun liquidGlassFallbackFillBrush(tint: Color): Brush = Brush.verticalGradient(
    colorStops = arrayOf(
        0.0f to tint.copy(alpha = (tint.alpha + 0.06f).coerceAtMost(0.96f)),
        0.42f to tint,
        1.0f to tint.copy(alpha = (tint.alpha + 0.04f).coerceAtMost(0.95f)),
    ),
)

internal fun liquidGlassSpecularCapBrush(
    highlight: Color,
    isLight: Boolean,
): Brush = Brush.verticalGradient(
    colorStops = arrayOf(
        0.0f to highlight.copy(alpha = if (isLight) 0.22f else 0.07f),
        0.26f to highlight.copy(alpha = if (isLight) 0.05f else 0.015f),
        1.0f to Color.Transparent,
    ),
)

private fun chamferedRectPath(
    size: Size,
    cutPx: Float,
    topLeft: Offset = Offset.Zero,
): Path {
    val cut = cutPx.coerceIn(0f, minOf(size.width, size.height) * 0.5f)
    val left = topLeft.x
    val top = topLeft.y
    val right = left + size.width
    val bottom = top + size.height
    return Path().apply {
        moveTo(left + cut, top)
        lineTo(right - cut, top)
        lineTo(right, top + cut)
        lineTo(right, bottom - cut)
        lineTo(right - cut, bottom)
        lineTo(left + cut, bottom)
        lineTo(left, bottom - cut)
        lineTo(left, top + cut)
        close()
    }
}

/** Shared glass-surface round/chamfered rect (fill or rim stroke) for the fallback/shader paths below. */
internal fun DrawScope.drawGlassRoundRect(
    color: Color,
    cornerRadius: CornerRadius,
    style: DrawStyle = Fill,
    topLeft: Offset = Offset.Zero,
    size: Size = this.size,
    isChamfered: Boolean = false,
) {
    if (isChamfered) {
        drawPath(
            path = chamferedRectPath(
                size = size,
                cutPx = maxOf(cornerRadius.x, cornerRadius.y),
                topLeft = topLeft,
            ),
            color = color,
            style = style,
        )
    } else {
        drawRoundRect(
            color = color,
            topLeft = topLeft,
            size = size,
            cornerRadius = cornerRadius,
            style = style,
        )
    }
}

internal fun DrawScope.drawGlassRoundRect(
    brush: Brush,
    cornerRadius: CornerRadius,
    topLeft: Offset = Offset.Zero,
    size: Size = this.size,
    isChamfered: Boolean = false,
) {
    if (isChamfered) {
        drawPath(
            path = chamferedRectPath(
                size = size,
                cutPx = maxOf(cornerRadius.x, cornerRadius.y),
                topLeft = topLeft,
            ),
            brush = brush,
        )
    } else {
        drawRoundRect(
            brush = brush,
            topLeft = topLeft,
            size = size,
            cornerRadius = cornerRadius,
        )
    }
}

internal fun DrawScope.drawOpaqueGlassFallback(
    fillColor: Color,
    topCorner: CornerRadius,
    asymmetricPath: Path?,
    borderColor: Color,
    rimStroke: Stroke?,
    isChamfered: Boolean = false,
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
            isChamfered = isChamfered,
        )
        if (rimStroke != null) {
            drawGlassRoundRect(
                color = borderColor,
                cornerRadius = topCorner,
                style = rimStroke,
                isChamfered = isChamfered,
            )
        }
    }
}

internal fun DrawScope.drawLiquidGlassSurface(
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
    isChamfered: Boolean = false,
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
                isChamfered = isChamfered,
            )
            if (rimStroke != null) {
                // Outer crisp clamped hairline rim to anchor >= 3.0:1 contrast over panels and 3D scenes
                drawGlassRoundRect(
                    color = borderColor,
                    cornerRadius = topCorner,
                    style = rimStroke,
                    isChamfered = isChamfered,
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
            isChamfered = isChamfered,
        )
        drawGlassRoundRect(
            brush = specularCapBrush,
            cornerRadius = topCorner,
            isChamfered = isChamfered,
        )
        if (rimStroke != null) {
            drawGlassRoundRect(
                color = borderColor,
                cornerRadius = topCorner,
                style = rimStroke,
                isChamfered = isChamfered,
            )
        }
    }
}

val FRUTIGER_AERO_GLOSS_DEFAULT_CORNER_RADIUS: Dp = 12.dp

data class FrutigerAeroGlossColors(
    val accent: Color,
    val highlight: Color,
)

/**
 * Resolves Frutiger Aero gloss shader color roles: `uAccent` -> `secondary`,
 * `uHighlight` -> luminance-aware specular highlight via [ColorContrast.specularHighlightFor].
 */
fun resolveFrutigerAeroGlossColors(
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
fun resolveFrutigerAeroGlossBase(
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
fun resolveFrutigerAeroOuterRimColor(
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
    minRimRatio: Double = ColorContrast.WCAG_AA_CHROME,
    highContrast: Boolean = false,
): Modifier = drawWithCache {
    val effectiveGlassEnabled = glassEnabled && !highContrast
    val effectiveBase = resolveFrutigerAeroGlossBase(base, effectiveGlassEnabled)
    val outerRimColor = resolveFrutigerAeroOuterRimColor(
        base = effectiveBase,
        accent = accent,
        minRatio = minRimRatio,
    )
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
    val innerPath = if (hasAsymmetricCorners && !highContrast) {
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
    val agslShader: RuntimeShader? = if (effectiveGlassEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        runCatching { RuntimeShader(LiquidGlassShaderSources.FRUTIGER_AERO_GLOSS_AGSL) }.getOrNull()
    } else {
        null
    }
    val upperGloss = if (highContrast) {
        null
    } else {
        frutigerAeroUpperGlossBrush(
            baseLuminance = ColorContrast.relativeLuminance(base),
            accent = accent,
            highlight = highlight,
        )
    }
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
            highContrast = highContrast,
        )
    }
}

internal fun frutigerAeroUpperGlossBrush(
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

internal fun DrawScope.drawFrutigerAeroGloss(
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
    upperGloss: Brush?,
    drawRim: Boolean = true,
    isChamfered: Boolean = false,
    highContrast: Boolean = false,
) {
    val rimStroke = Stroke(width = insetPx)
    if (!highContrast && agslShader != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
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
            drawGlassRoundRect(brush = shaderBrush, cornerRadius = topCorner, isChamfered = isChamfered)
        }
    } else if (outerPath != null) {
        drawPath(path = outerPath, color = base)
        if (!highContrast && upperGloss != null) {
            drawPath(path = outerPath, brush = upperGloss)
        }
    } else {
        drawGlassRoundRect(color = base, cornerRadius = topCorner, isChamfered = isChamfered)
        if (!highContrast && upperGloss != null) {
            drawGlassRoundRect(brush = upperGloss, cornerRadius = topCorner, isChamfered = isChamfered)
        }
    }
    if (drawRim) {
        // Signature Aero inner glass highlight (suppressed in high contrast) + contrast-verified single 1dp outer rim
        if (outerPath != null) {
            if (!highContrast && innerPath != null) {
                drawPath(
                    path = innerPath,
                    color = highlight.copy(alpha = 0.42f),
                    style = rimStroke,
                )
            }
            drawPath(
                path = outerPath,
                color = outerRimColor,
                style = rimStroke,
            )
        } else {
            if (!highContrast) {
                drawGlassRoundRect(
                    color = highlight.copy(alpha = 0.42f),
                    topLeft = Offset(insetPx, insetPx),
                    size = Size(
                        (size.width - 2f * insetPx).coerceAtLeast(0f),
                        (size.height - 2f * insetPx).coerceAtLeast(0f),
                    ),
                    cornerRadius = CornerRadius((topRadiusPx - insetPx).coerceAtLeast(0f)),
                    style = rimStroke,
                    isChamfered = isChamfered,
                )
            }
            drawGlassRoundRect(
                color = outerRimColor,
                cornerRadius = topCorner,
                style = rimStroke,
                isChamfered = isChamfered,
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
data class FrutigerAeroGlossWeights(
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
fun resolveFrutigerAeroGlossWeights(
    base: Color,
    accent: Color,
    glassEnabled: Boolean,
    minRimRatio: Double = ColorContrast.WCAG_AA_CHROME,
    highContrast: Boolean = false,
): FrutigerAeroGlossWeights {
    val effectiveBase = resolveFrutigerAeroGlossBase(base, glassEnabled && !highContrast)
    val outerRimColor = resolveFrutigerAeroOuterRimColor(
        base = effectiveBase,
        accent = accent,
        minRatio = minRimRatio,
    )
    if (highContrast) {
        return FrutigerAeroGlossWeights(
            effectiveBase = effectiveBase,
            upperPeak = 0f,
            upperFloor = 0f,
            bottomPeak = 0f,
            outerRimColor = outerRimColor,
        )
    }
    val baseLum = ColorContrast.relativeLuminance(effectiveBase)
    val upperPeak = ColorContrast.aeroGlossUpperPeak(baseLum)
    return FrutigerAeroGlossWeights(
        effectiveBase = effectiveBase,
        upperPeak = upperPeak,
        upperFloor = upperPeak * ColorContrast.AERO_GLOSS_HORIZON_RATIO,
        bottomPeak = ColorContrast.aeroGlossBottomPeak(baseLum),
        outerRimColor = outerRimColor,
    )
}

/**
 * Shared `DrawScope` Frutiger Aero gloss helper for rounded-rectangle Canvas overlays
 * (nameplates, hover text pills, tooltips, and caption pills). Renders the Aero base fill,
 * luminance-clamped upper specular horizon gradient + bottom aurora glow, inner highlight rim,
 * and contrast-verified outer rim with zero `Path` or `RuntimeShader` allocations.
 */
fun DrawScope.drawFrutigerAeroCanvasGloss(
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
    isChamfered: Boolean = false,
    minRimRatio: Double = ColorContrast.WCAG_AA_CHROME,
    highContrast: Boolean = false,
) {
    val clampedScale = alphaScale.coerceIn(0f, 1f)
    if (size.width <= 0f || size.height <= 0f || clampedScale <= 0f) return

    val weights = resolveFrutigerAeroGlossWeights(
        base = base,
        accent = accent,
        glassEnabled = glassEnabled,
        minRimRatio = minRimRatio,
        highContrast = highContrast,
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

    drawGlassRoundRect(
        color = effectiveBase,
        topLeft = topLeft,
        size = size,
        cornerRadius = corner,
        isChamfered = isChamfered,
    )
    if (!highContrast) {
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
        drawGlassRoundRect(
            brush = glossBrush,
            topLeft = topLeft,
            size = size,
            cornerRadius = corner,
            isChamfered = isChamfered,
        )
    }
    if (drawRim) {
        if (!highContrast) {
            val insetPx = 1.dp.toPx()
            if (size.width > 2f * insetPx && size.height > 2f * insetPx) {
                drawGlassRoundRect(
                    color = highlight.copy(alpha = 0.42f * clampedScale),
                    topLeft = Offset(topLeft.x + insetPx, topLeft.y + insetPx),
                    size = Size(
                        (size.width - 2f * insetPx).coerceAtLeast(0f),
                        (size.height - 2f * insetPx).coerceAtLeast(0f),
                    ),
                    cornerRadius = CornerRadius((clampedRadiusPx - insetPx).coerceAtLeast(0f)),
                    style = Stroke(width = insetPx),
                    isChamfered = isChamfered,
                )
            }
        }
        drawGlassRoundRect(
            color = outerRimColor,
            topLeft = topLeft,
            size = size,
            cornerRadius = corner,
            style = Stroke(width = borderWidthPx),
            isChamfered = isChamfered,
        )
    }
}

/**
 * Pure, JVM-testable Liquid Glass visual and contrast tokens for rounded-rectangle Canvas overlays
 * (tooltips, projected world labels, speech/voice bubbles, and off-screen sound radar caption pills).
 */
@Immutable
data class LiquidGlassCanvasTokens(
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
fun resolveLiquidGlassCanvasTokens(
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
    val calibratedTint = resolveLiquidGlassCanvasTint(
        baseTint = overlaidBase,
        alpha = alpha,
        highlight = highlight,
        isLight = isLight,
        refractionStrength = refractionStrength,
        minTextContrast = look.textFloor,
    )
    val compositeEnvelope = listOf(opaqueBase) + liquidGlassCanvasCompositeEnvelope(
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

private fun liquidGlassCanvasTopSpecularAlpha(isLight: Boolean): Float = if (isLight) 0.18f else 0.06f

/**
 * Include the actual Canvas source-over specular extremes as well as the shared AGSL model.
 * The Canvas gradient is a separate overlay, not a change to the fill shader's RGB/alpha.
 */
private fun liquidGlassCanvasCompositeEnvelope(
    tint: Color,
    highlight: Color,
    isLight: Boolean,
    refractionStrength: Float,
): List<Color> {
    val plainOverBlack = tint.compositeOver(ColorContrast.BLACK)
    val plainOverWhite = tint.compositeOver(ColorContrast.WHITE)
    val specular = highlight.copy(alpha = liquidGlassCanvasTopSpecularAlpha(isLight))
    return ColorContrast.liquidGlassCompositeEnvelope(tint, highlight, isLight, refractionStrength) +
        listOf(
            plainOverBlack,
            plainOverWhite,
            specular.compositeOver(plainOverBlack),
            specular.compositeOver(plainOverWhite),
        )
}

fun resolveLiquidGlassCanvasTint(
    baseTint: Color,
    alpha: Float,
    highlight: Color,
    isLight: Boolean,
    refractionStrength: Float,
    minTextContrast: Float = ColorContrast.WCAG_AA_TEXT,
): Color {
    val initial = ColorContrast.resolveLiquidGlassTint(
        baseTint,
        alpha,
        highlight,
        isLight,
        refractionStrength,
        minTextContrast = minTextContrast,
    )
    val ink = if (isLight) ColorContrast.BLACK else ColorContrast.WHITE
    fun feasible(tint: Color): Boolean = liquidGlassCanvasCompositeEnvelope(tint, highlight, isLight, refractionStrength).all {
        ColorContrast.contrastRatio(ink, it) >= minTextContrast
    }
    if (feasible(initial)) return initial

    // Only deepen/lighten a tint (and, if necessary, raise opacity) when actual Canvas ink
    // would otherwise fall below the established text contrast floor.
    val target = if (isLight) ColorContrast.WHITE else ColorContrast.BLACK
    fun candidate(t: Float, targetAlpha: Float): Color = Color(
        red = initial.red + (target.red - initial.red) * t,
        green = initial.green + (target.green - initial.green) * t,
        blue = initial.blue + (target.blue - initial.blue) * t,
        alpha = initial.alpha + (targetAlpha - initial.alpha) * t,
    )
    val fixedAlpha = if (feasible(candidate(1f, initial.alpha))) {
        initial.alpha
    } else {
        ColorContrast.LIQUID_GLASS_AGSL_OUTPUT_ALPHA_MAX
    }
    var lo = 0f
    var hi = 1f
    repeat(16) {
        val mid = (lo + hi) * 0.5f
        if (feasible(candidate(mid, fixedAlpha))) hi = mid else lo = mid
    }
    return candidate(hi, fixedAlpha)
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
fun DrawScope.drawLiquidGlassCanvasFrame(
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

    // Both modes use the same rounded frame geometry. Only enabled glass
    // contributes the specular fill and inset highlight before the outer rim.
    val effectiveFill = if (!glassEnabled) {
        fillTint.copy(alpha = clampedScale)
    } else if (clampedScale < 1f) {
        fillTint.copy(alpha = fillTint.alpha * clampedScale)
    } else {
        fillTint
    }
    drawOutline(
        outline = frameOutline,
        color = effectiveFill,
    )

    if (glassEnabled) {
        val topSpecularAlpha = liquidGlassCanvasTopSpecularAlpha(isLight) * clampedScale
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
        }
    }
    if (drawRim && borderWidthPx > 0f && effectiveBorder.alpha > 0f) {
        drawOutline(
            outline = frameOutline,
            color = effectiveBorder,
            style = Stroke(width = borderWidthPx),
        )
    }
}

/**
 * Shared `DrawScope` Frutiger Aero gloss helper for circular (`innerRadius == 0f`) and annular
 * (`innerRadius > 0f`) HUD controls (touch joystick disc & knob, radial pie menu ring, and
 * peripheral sound radar ring). Uses stroke-based annular geometry to avoid per-frame `Path`
 * allocations while matching [Modifier.frutigerAeroGloss] luminance-clamped highlights.
 */
fun DrawScope.drawFrutigerAeroOrbGloss(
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
    minRimRatio: Double = ColorContrast.WCAG_AA_CHROME,
    highContrast: Boolean = false,
) {
    val clampedScale = alphaScale.coerceIn(0f, 1f)
    if (radius <= 0f || clampedScale <= 0f) return

    val weights = resolveFrutigerAeroGlossWeights(
        base = base,
        accent = accent,
        glassEnabled = glassEnabled,
        minRimRatio = minRimRatio,
        highContrast = highContrast,
    )
    val effectiveBase = if (clampedScale < 1f) {
        weights.effectiveBase.copy(alpha = weights.effectiveBase.alpha * clampedScale)
    } else {
        weights.effectiveBase
    }
    val outerRimColor = (borderColor ?: weights.outerRimColor).let { rim ->
        if (clampedScale < 1f) rim.copy(alpha = rim.alpha * clampedScale) else rim
    }
    val glossBrush = if (highContrast) {
        null
    } else {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to highlight.copy(alpha = weights.upperPeak * clampedScale),
                0.47f to highlight.copy(alpha = weights.upperFloor * clampedScale),
                0.49f to Color.Transparent,
                1.0f to accent.copy(alpha = weights.bottomPeak * clampedScale),
            ),
            startY = center.y - radius,
            endY = center.y + radius,
        )
    }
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
        if (glossBrush != null) {
            drawCircle(
                brush = glossBrush,
                radius = midRadius,
                center = center,
                style = ringStroke,
            )
        }
        if (drawRim) {
            if (!highContrast && ringWidth > 2f * insetPx) {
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
        if (glossBrush != null) {
            drawCircle(
                brush = glossBrush,
                radius = radius,
                center = center,
            )
        }
        if (drawRim) {
            if (!highContrast && radius > insetPx) {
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
        val look = currentValueOf(LocalLinkpointLook)
        val glassEnabled = currentValueOf(LocalGlassEffectsEnabled)
        val highContrast = look.highContrast
        val effectiveGlassEnabled = glassEnabled && !highContrast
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

        val agslShader = if (effectiveGlassEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (!shaderInitialized) {
                cachedAgslShader = runCatching { RuntimeShader(LiquidGlassShaderSources.FRUTIGER_AERO_GLOSS_AGSL) }.getOrNull()
                shaderInitialized = true
            }
            cachedAgslShader
        } else {
            null
        }

        val upperGloss = if (highContrast) {
            null
        } else if (cachedUpperGloss == null ||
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
            cachedUpperGloss
        }

        val effectiveBase = resolveFrutigerAeroGlossBase(tint, effectiveGlassEnabled)
        val outerRimColor = resolveFrutigerAeroOuterRimColor(
            base = effectiveBase,
            accent = accent,
            minRatio = look.chromeFloor,
        )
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
            highContrast = highContrast,
        )
        drawContent()
    }
}
