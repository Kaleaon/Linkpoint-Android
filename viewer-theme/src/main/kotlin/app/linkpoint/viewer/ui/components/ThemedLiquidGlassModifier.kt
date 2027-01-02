package app.linkpoint.viewer.ui.components

import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointColorScheme
import app.linkpoint.viewer.theme.LocalLinkpointLook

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

data class ThemedLiquidGlassElement(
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

class ThemedLiquidGlassNode(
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
            val fallbackWidth = resolveLiquidGlassFallbackRimWidth(
                rimWidth = rimWidth,
                controlBorderWidth = look.controlBorderWidth,
                highContrast = highContrast,
            )
            val fallbackRimStroke = if (drawRim) drawCache.rimStroke(strokeWidthPx = fallbackWidth.toPx()) else null
            val fallbackAsymmetricRimPath = if (fallbackRimStroke != null && asymmetricPath != null) {
                drawCache.asymmetricRimPath(
                    size = size,
                    topLeftRadiusPx = topLeftRadiusPx,
                    topRightRadiusPx = topRightRadiusPx,
                    bottomRightRadiusPx = bottomRightRadiusPx,
                    bottomLeftRadiusPx = bottomLeftRadiusPx,
                    insetPx = fallbackRimStroke.width / 2f,
                )
            } else {
                null
            }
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
                asymmetricRimPath = fallbackAsymmetricRimPath,
                borderColor = opaqueBorderColor,
                rimStroke = fallbackRimStroke,
            )
            drawContent()
            return
        }

        val rimStroke = if (drawRim) drawCache.rimStroke(strokeWidthPx = rimWidth.toPx()) else null
        val asymmetricRimPath = if (rimStroke != null && asymmetricPath != null) {
            drawCache.asymmetricRimPath(
                size = size,
                topLeftRadiusPx = topLeftRadiusPx,
                topRightRadiusPx = topRightRadiusPx,
                bottomRightRadiusPx = bottomRightRadiusPx,
                bottomLeftRadiusPx = bottomLeftRadiusPx,
                insetPx = rimStroke.width / 2f,
            )
        } else {
            null
        }
        val lp = currentValueOf(LocalLinkpoint)
        val polarity = resolveLiquidGlassPolarity(
            resolvedBaseColor = resolvedBaseColor,
            isLightOverride = isLightOverride,
            themeIsLight = lp.isLight,
            themeSpecularHighlight = lp.specularHighlight,
            onSurface = cs.onSurface,
        )
        val highlight = polarity.highlight
        val isLight = polarity.isLight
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
            accent = cs.primary,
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
            accent = cs.primary,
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
            asymmetricRimPath = asymmetricRimPath,
            isLight = isLight,
            refractionStrength = refractionStrength,
            borderColor = resolvedBorderColor,
            fallbackFillBrush = fallbackFillBrush,
            specularCapBrush = specularCapBrush,
        )
        drawContent()
    }
}

/**
 * Effective container polarity (`isLight`) and specular `highlight` resolved for a Liquid Glass
 * surface inside [ThemedLiquidGlassNode], `hudSurfaceColors`, and `frostedPanelCompositeEnvelope`.
 */
data class ResolvedLiquidGlassPolarity(
    val isLight: Boolean,
    val highlight: Color,
)

/**
 * Pure, JVM-testable resolver for effective container polarity (`isLight`) and specular
 * `highlight` inside [ThemedLiquidGlassNode.draw].
 *
 * Precedence for [ResolvedLiquidGlassPolarity.isLight]:
 * 1. Explicit [isLightOverride] when non-null.
 * 2. Luminance polarity derived via [ColorContrast.isLightSurface] from [resolvedBaseColor]
 *    whenever [resolvedBaseColor] is neither [Color.Unspecified] nor [Color.Transparent].
 * 3. Global theme polarity [themeIsLight] otherwise.
 *
 * Highlight selection preserves [themeSpecularHighlight] whenever effective `isLight` matches
 * [themeIsLight] (and [themeSpecularHighlight] is non-null and specified), and derives
 * [ColorContrast.defaultLiquidGlassHighlight] for `(onSurface, isLight)` when container polarity
 * inverts from [themeIsLight].
 */
fun resolveLiquidGlassPolarity(
    resolvedBaseColor: Color,
    isLightOverride: Boolean?,
    themeIsLight: Boolean,
    themeSpecularHighlight: Color?,
    onSurface: Color,
): ResolvedLiquidGlassPolarity {
    val effectiveIsLight = when {
        isLightOverride != null -> isLightOverride

        resolvedBaseColor != Color.Unspecified && resolvedBaseColor != Color.Transparent ->
            ColorContrast.isLightSurface(resolvedBaseColor.copy(alpha = 1f))

        else -> themeIsLight
    }
    val effectiveHighlight = if (
        effectiveIsLight == themeIsLight &&
        themeSpecularHighlight != null &&
        themeSpecularHighlight != Color.Unspecified
    ) {
        themeSpecularHighlight
    } else {
        ColorContrast.defaultLiquidGlassHighlight(onSurface, effectiveIsLight)
    }
    return ResolvedLiquidGlassPolarity(
        isLight = effectiveIsLight,
        highlight = effectiveHighlight,
    )
}

/**
 * Resolves the rim border width for opaque/High-Contrast Liquid Glass fallback rendering,
 * enforcing at least `max(controlBorderWidth, 2.dp)` when [highContrast] is active.
 */
fun resolveLiquidGlassFallbackRimWidth(
    rimWidth: Dp,
    controlBorderWidth: Dp,
    highContrast: Boolean,
): Dp = if (highContrast) {
    rimWidth.coerceAtLeast(controlBorderWidth.coerceAtLeast(2.dp))
} else {
    rimWidth
}
