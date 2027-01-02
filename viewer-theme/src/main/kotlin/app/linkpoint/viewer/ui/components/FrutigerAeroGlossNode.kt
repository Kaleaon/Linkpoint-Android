package app.linkpoint.viewer.ui.components

import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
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
import app.linkpoint.viewer.theme.LocalLinkpointColorScheme
import app.linkpoint.viewer.theme.LocalLinkpointLook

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
    rimColorOverride: Color? = null,
): Modifier = this then ThemedFrutigerAeroGlossElement(
    cornerRadius = cornerRadius,
    tint = tint,
    bottomCornerRadius = bottomCornerRadius,
    drawRim = drawRim,
    cornerRadii = cornerRadii,
    rimColorOverride = rimColorOverride,
)

private data class ThemedFrutigerAeroGlossElement(
    val cornerRadius: Dp,
    val tint: Color,
    val bottomCornerRadius: Dp,
    val drawRim: Boolean,
    val cornerRadii: SurfaceCornerRadii?,
    val rimColorOverride: Color?,
) : ModifierNodeElement<ThemedFrutigerAeroGlossNode>() {

    override fun create(): ThemedFrutigerAeroGlossNode = ThemedFrutigerAeroGlossNode(
        cornerRadius = cornerRadius,
        tint = tint,
        bottomCornerRadius = bottomCornerRadius,
        drawRim = drawRim,
        cornerRadii = cornerRadii,
        rimColorOverride = rimColorOverride,
    )

    override fun update(node: ThemedFrutigerAeroGlossNode) {
        node.update(
            cornerRadius = cornerRadius,
            tint = tint,
            bottomCornerRadius = bottomCornerRadius,
            drawRim = drawRim,
            cornerRadii = cornerRadii,
            rimColorOverride = rimColorOverride,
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
        if (rimColorOverride != null) {
            properties["rimColorOverride"] = rimColorOverride
        }
    }
}

private class ThemedFrutigerAeroGlossNode(
    private var cornerRadius: Dp,
    private var tint: Color,
    private var bottomCornerRadius: Dp,
    private var drawRim: Boolean,
    private var cornerRadii: SurfaceCornerRadii?,
    private var rimColorOverride: Color?,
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
    private var cachedOuterRimColor: Color = Color.Unspecified
    private var cachedRimBase: Color = Color.Unspecified
    private var cachedRimTint: Color = Color.Unspecified
    private var cachedRimHighlight: Color? = null
    private var cachedRimMinRatio: Double = Double.NaN

    fun update(
        cornerRadius: Dp,
        tint: Color,
        bottomCornerRadius: Dp,
        drawRim: Boolean,
        cornerRadii: SurfaceCornerRadii?,
        rimColorOverride: Color?,
    ) {
        val changed = this.cornerRadius != cornerRadius ||
            this.tint != tint ||
            this.bottomCornerRadius != bottomCornerRadius ||
            this.drawRim != drawRim ||
            this.cornerRadii != cornerRadii ||
            this.rimColorOverride != rimColorOverride
        this.cornerRadius = cornerRadius
        this.tint = tint
        this.bottomCornerRadius = bottomCornerRadius
        this.drawRim = drawRim
        this.cornerRadii = cornerRadii
        this.rimColorOverride = rimColorOverride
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
        val rimTint = rimColorOverride
            ?.takeIf { it != Color.Unspecified && it != Color.Transparent }
            ?: accent
        val rimHighlight = if (highContrast) null else highlight
        val outerRimColor = if (cachedOuterRimColor != Color.Unspecified &&
            cachedRimBase == effectiveBase &&
            cachedRimTint == rimTint &&
            cachedRimHighlight == rimHighlight &&
            cachedRimMinRatio == look.chromeFloor
        ) {
            cachedOuterRimColor
        } else {
            resolveFrutigerAeroOuterRimColor(
                base = effectiveBase,
                accent = rimTint,
                minRatio = look.chromeFloor,
                highlight = rimHighlight,
            ).also {
                cachedOuterRimColor = it
                cachedRimBase = effectiveBase
                cachedRimTint = rimTint
                cachedRimHighlight = rimHighlight
                cachedRimMinRatio = look.chromeFloor
            }
        }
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
