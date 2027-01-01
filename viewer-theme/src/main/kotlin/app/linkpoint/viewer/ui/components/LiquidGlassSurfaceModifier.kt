package app.linkpoint.viewer.ui.components

import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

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
): Modifier = this then LiquidGlassSurfaceElement(
    tint = tint,
    accent = accent,
    highlight = highlight,
    cornerRadius = cornerRadius,
    isLight = isLight,
    refractionStrength = refractionStrength,
    glassEnabled = glassEnabled,
    borderColor = borderColor,
    bottomCornerRadius = bottomCornerRadius,
    rimWidth = rimWidth,
    drawRim = drawRim,
    overlayColor = overlayColor,
    overlayOpacity = overlayOpacity,
    overlayBlendMode = overlayBlendMode,
    cornerRadii = cornerRadii,
)

data class LiquidGlassSurfaceElement(
    val tint: Color,
    val accent: Color,
    val highlight: Color,
    val cornerRadius: Dp,
    val isLight: Boolean,
    val refractionStrength: Float,
    val glassEnabled: Boolean,
    val borderColor: Color,
    val bottomCornerRadius: Dp,
    val rimWidth: Dp,
    val drawRim: Boolean,
    val overlayColor: Color,
    val overlayOpacity: Float,
    val overlayBlendMode: String?,
    val cornerRadii: SurfaceCornerRadii?,
) : ModifierNodeElement<LiquidGlassSurfaceNode>() {

    override fun create(): LiquidGlassSurfaceNode = LiquidGlassSurfaceNode(
        tint = tint,
        accent = accent,
        highlight = highlight,
        cornerRadius = cornerRadius,
        isLight = isLight,
        refractionStrength = refractionStrength,
        glassEnabled = glassEnabled,
        borderColor = borderColor,
        bottomCornerRadius = bottomCornerRadius,
        rimWidth = rimWidth,
        drawRim = drawRim,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
        cornerRadii = cornerRadii,
    )

    override fun update(node: LiquidGlassSurfaceNode) {
        node.update(
            tint = tint,
            accent = accent,
            highlight = highlight,
            cornerRadius = cornerRadius,
            isLight = isLight,
            refractionStrength = refractionStrength,
            glassEnabled = glassEnabled,
            borderColor = borderColor,
            bottomCornerRadius = bottomCornerRadius,
            rimWidth = rimWidth,
            drawRim = drawRim,
            overlayColor = overlayColor,
            overlayOpacity = overlayOpacity,
            overlayBlendMode = overlayBlendMode,
            cornerRadii = cornerRadii,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "liquidGlassSurface"
        properties["tint"] = tint
        properties["accent"] = accent
        properties["highlight"] = highlight
        properties["cornerRadius"] = cornerRadius
        properties["isLight"] = isLight
        properties["refractionStrength"] = refractionStrength
        properties["glassEnabled"] = glassEnabled
        properties["borderColor"] = borderColor
        properties["bottomCornerRadius"] = bottomCornerRadius
        properties["rimWidth"] = rimWidth
        properties["drawRim"] = drawRim
        properties["overlayColor"] = overlayColor
        properties["overlayOpacity"] = overlayOpacity
        if (overlayBlendMode != null) {
            properties["overlayBlendMode"] = overlayBlendMode
        }
        if (cornerRadii != null) {
            properties["cornerRadii"] = cornerRadii
        }
    }
}

class LiquidGlassSurfaceNode(
    private var tint: Color,
    private var accent: Color,
    private var highlight: Color,
    private var cornerRadius: Dp,
    private var isLight: Boolean,
    private var refractionStrength: Float,
    private var glassEnabled: Boolean,
    private var borderColor: Color,
    private var bottomCornerRadius: Dp,
    private var rimWidth: Dp,
    private var drawRim: Boolean,
    private var overlayColor: Color,
    private var overlayOpacity: Float,
    private var overlayBlendMode: String?,
    private var cornerRadii: SurfaceCornerRadii?,
) : Modifier.Node(),
    DrawModifierNode {

    private var cachedAgslShader: RuntimeShader? = null
    private var shaderInitialized: Boolean = false
    private val drawCache = LiquidGlassDrawCache()

    fun update(
        tint: Color,
        accent: Color,
        highlight: Color,
        cornerRadius: Dp,
        isLight: Boolean,
        refractionStrength: Float,
        glassEnabled: Boolean,
        borderColor: Color,
        bottomCornerRadius: Dp,
        rimWidth: Dp,
        drawRim: Boolean,
        overlayColor: Color,
        overlayOpacity: Float,
        overlayBlendMode: String?,
        cornerRadii: SurfaceCornerRadii?,
    ) {
        val changed = this.tint != tint ||
            this.accent != accent ||
            this.highlight != highlight ||
            this.cornerRadius != cornerRadius ||
            this.isLight != isLight ||
            this.refractionStrength != refractionStrength ||
            this.glassEnabled != glassEnabled ||
            this.borderColor != borderColor ||
            this.bottomCornerRadius != bottomCornerRadius ||
            this.rimWidth != rimWidth ||
            this.drawRim != drawRim ||
            this.overlayColor != overlayColor ||
            this.overlayOpacity != overlayOpacity ||
            this.overlayBlendMode != overlayBlendMode ||
            this.cornerRadii != cornerRadii
        this.tint = tint
        this.accent = accent
        this.highlight = highlight
        this.cornerRadius = cornerRadius
        this.isLight = isLight
        this.refractionStrength = refractionStrength
        this.glassEnabled = glassEnabled
        this.borderColor = borderColor
        this.bottomCornerRadius = bottomCornerRadius
        this.rimWidth = rimWidth
        this.drawRim = drawRim
        this.overlayColor = overlayColor
        this.overlayOpacity = overlayOpacity
        this.overlayBlendMode = overlayBlendMode
        this.cornerRadii = cornerRadii
        if (changed && isAttached) {
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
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
        val rimStroke = if (drawRim) drawCache.rimStroke(strokeWidthPx = rimWidth.toPx()) else null
        val asymmetricPath = drawCache.asymmetricPath(
            size = size,
            topLeftRadiusPx = topLeftRadiusPx,
            topRightRadiusPx = topRightRadiusPx,
            bottomRightRadiusPx = bottomRightRadiusPx,
            bottomLeftRadiusPx = bottomLeftRadiusPx,
        )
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

        if (!glassEnabled) {
            drawOpaqueGlassFallback(
                fillColor = effectiveTint.copy(alpha = 1f),
                topCorner = topCorner,
                asymmetricPath = asymmetricPath,
                asymmetricRimPath = asymmetricRimPath,
                borderColor = borderColor,
                rimStroke = rimStroke,
            )
            drawContent()
            return
        }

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

        val fallbackFillBrush = drawCache.fallbackFillBrush(effectiveTint)
        val specularCapBrush = drawCache.specularCapBrush(highlight, isLight)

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
            asymmetricRimPath = asymmetricRimPath,
            isLight = isLight,
            refractionStrength = refractionStrength,
            borderColor = borderColor,
            fallbackFillBrush = fallbackFillBrush,
            specularCapBrush = specularCapBrush,
        )
        drawContent()
    }
}
