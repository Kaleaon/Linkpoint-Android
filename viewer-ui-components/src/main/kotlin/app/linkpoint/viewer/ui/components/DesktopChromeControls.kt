package app.linkpoint.viewer.ui.components

import android.graphics.BlurMaskFilter
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.withSave
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DesktopShadowSpec
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment

/**
 * Android minimum touch target size (48dp x 48dp) for desktop chrome controls
 * (top menu bar headers, telemetry triggers, inline chat input/submit, and taskbar buttons).
 */
val DESKTOP_MIN_TARGET_SIZE: Dp = 48.dp

/**
 * Contrast-verified foreground colors for persistent desktop bars ([app.linkpoint.viewer.ui.DesktopMenuBar]
 * and [app.linkpoint.viewer.ui.DesktopTaskbar]) across all 5 [SurfaceTreatment] variants.
 */
data class DesktopBarForegroundColors(
    val primaryText: Color,
    val secondaryText: Color,
    val accentText: Color,
    val expandedContent: Color,
)

/**
 * Resolves a WCAG 2.2 AA (`>= 4.5:1`) foreground color against a desktop bar or bar-control
 * surface under [surfaceTreatment], accounting for peak gloss sheen (`GLOSS`), frosted glass
 * composite envelopes (`FROSTED` when [glassEnabled] is `true`), Aqua porcelain top highlights
 * (`AQUA_PORCELAIN`), and opaque fallback surfaces when glass effects are disabled.
 */
fun resolveDesktopSurfaceForegroundColor(
    surfaceTreatment: SurfaceTreatment,
    containerColor: Color,
    colorScheme: ColorScheme,
    specularHighlight: Color,
    isLight: Boolean,
    glassEnabled: Boolean,
    preferred: Color,
    alternate: Color? = null,
    minRatio: Double = ColorContrast.WCAG_AA_TEXT,
    frostedAlpha: Float = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
    frostedRefractionStrength: Float = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
    paletteOverlayColor: Color = Color.Unspecified,
    paletteOverlayOpacity: Float = 0f,
    paletteOverlayBlendMode: String? = null,
): Color {
    val opaqueBase = if (containerColor == Color.Transparent || containerColor.alpha == 0f) {
        colorScheme.surface.copy(alpha = 1f)
    } else {
        containerColor.copy(alpha = 1f)
    }
    return when {
        surfaceTreatment == SurfaceTreatment.GLOSS -> {
            val highlight = if (glassEnabled) {
                specularHighlight
            } else {
                resolveFrutigerAeroGlossColors(colorScheme).highlight
            }
            ColorContrast.bestOnGlossedColor(
                base = opaqueBase,
                highlight = highlight,
                preferred = preferred,
                alternate = alternate,
                minRatio = minRatio,
            )
        }

        surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled -> {
            val backgrounds = ColorContrast.frostedControlCompositeEnvelope(
                baseSurface = opaqueBase,
                alpha = frostedAlpha,
                highlight = specularHighlight,
                isLight = isLight,
                refractionStrength = frostedRefractionStrength,
                overlayColor = paletteOverlayColor,
                overlayOpacity = paletteOverlayOpacity,
                overlayBlendMode = paletteOverlayBlendMode,
                minTextContrast = minRatio,
            )
            pickContrastColorAgainstAll(
                preferred = preferred,
                alternate = alternate,
                backgrounds = backgrounds,
                minRatio = minRatio,
            )
        }

        surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN -> {
            val porcelainHighlight = if (isLight) {
                colorScheme.surfaceContainerLowest
            } else {
                specularHighlight
            }
            val porcelainPeakAlpha = if (isLight) 0.16f else 0.08f
            val porcelainPeak = ColorContrast.compositeOver(
                foreground = porcelainHighlight.copy(alpha = porcelainPeakAlpha),
                background = opaqueBase,
            )
            pickContrastColorAgainstAll(
                preferred = preferred,
                alternate = alternate,
                backgrounds = listOf(opaqueBase, porcelainPeak),
                minRatio = minRatio,
            )
        }

        else -> {
            pickContrastColorAgainstAll(
                preferred = preferred,
                alternate = alternate,
                backgrounds = listOf(opaqueBase),
                minRatio = minRatio,
            )
        }
    }
}

private fun pickContrastColorAgainstAll(
    preferred: Color,
    alternate: Color?,
    backgrounds: List<Color>,
    minRatio: Double,
): Color {
    val pref = preferred.copy(alpha = 1f)
    if (backgrounds.all { bg -> ColorContrast.contrastRatio(pref, bg) >= minRatio }) {
        return pref
    }
    if (alternate != null) {
        val alt = alternate.copy(alpha = 1f)
        if (backgrounds.all { bg -> ColorContrast.contrastRatio(alt, bg) >= minRatio }) {
            return alt
        }
    }
    return ColorContrast.ensureMinContrastAgainstAll(
        fg = pref,
        backgrounds = backgrounds,
        minRatio = minRatio,
    )
}

fun resolveDesktopBarForegroundColors(
    surfaceTreatment: SurfaceTreatment,
    barContainerColor: Color,
    colorScheme: ColorScheme,
    specularHighlight: Color,
    isLight: Boolean,
    glassEnabled: Boolean,
    frostedAlpha: Float = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
    frostedRefractionStrength: Float = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
    paletteOverlayColor: Color = Color.Unspecified,
    paletteOverlayOpacity: Float = 0f,
    paletteOverlayBlendMode: String? = null,
    minTextContrast: Double = ColorContrast.WCAG_AA_TEXT,
): DesktopBarForegroundColors {
    val primaryText = resolveDesktopSurfaceForegroundColor(
        surfaceTreatment = surfaceTreatment,
        containerColor = barContainerColor,
        colorScheme = colorScheme,
        specularHighlight = specularHighlight,
        isLight = isLight,
        glassEnabled = glassEnabled,
        minRatio = minTextContrast,
        frostedAlpha = frostedAlpha,
        frostedRefractionStrength = frostedRefractionStrength,
        paletteOverlayColor = paletteOverlayColor,
        paletteOverlayOpacity = paletteOverlayOpacity,
        paletteOverlayBlendMode = paletteOverlayBlendMode,
        preferred = colorScheme.onSurface,
        alternate = colorScheme.onBackground,
    )
    val secondaryText = resolveDesktopSurfaceForegroundColor(
        surfaceTreatment = surfaceTreatment,
        containerColor = barContainerColor,
        colorScheme = colorScheme,
        specularHighlight = specularHighlight,
        isLight = isLight,
        glassEnabled = glassEnabled,
        minRatio = minTextContrast,
        frostedAlpha = frostedAlpha,
        frostedRefractionStrength = frostedRefractionStrength,
        paletteOverlayColor = paletteOverlayColor,
        paletteOverlayOpacity = paletteOverlayOpacity,
        paletteOverlayBlendMode = paletteOverlayBlendMode,
        preferred = colorScheme.onSurfaceVariant,
        alternate = primaryText,
    )
    val accentText = resolveDesktopSurfaceForegroundColor(
        surfaceTreatment = surfaceTreatment,
        containerColor = barContainerColor,
        colorScheme = colorScheme,
        specularHighlight = specularHighlight,
        isLight = isLight,
        glassEnabled = glassEnabled,
        minRatio = minTextContrast,
        frostedAlpha = frostedAlpha,
        frostedRefractionStrength = frostedRefractionStrength,
        paletteOverlayColor = paletteOverlayColor,
        paletteOverlayOpacity = paletteOverlayOpacity,
        paletteOverlayBlendMode = paletteOverlayBlendMode,
        preferred = colorScheme.primary,
        alternate = primaryText,
    )
    val expandedContent = resolveDesktopSurfaceForegroundColor(
        surfaceTreatment = surfaceTreatment,
        containerColor = colorScheme.primaryContainer,
        colorScheme = colorScheme,
        specularHighlight = specularHighlight,
        isLight = isLight,
        glassEnabled = glassEnabled,
        minRatio = minTextContrast,
        paletteOverlayColor = paletteOverlayColor,
        paletteOverlayOpacity = paletteOverlayOpacity,
        paletteOverlayBlendMode = paletteOverlayBlendMode,
        preferred = colorScheme.onPrimaryContainer,
        alternate = colorScheme.onSurface,
    )
    return DesktopBarForegroundColors(
        primaryText = primaryText,
        secondaryText = secondaryText,
        accentText = accentText,
        expandedContent = expandedContent,
    )
}

/**
 * Applies a [DesktopShadowSpec] to desktop chrome surfaces (floaters, dropdowns, and camera HUD).
 * Caches the shape outline per size change via [drawWithCache] and renders both hard-offset
 * (`blurRadius <= 0.dp`) and blurred soft shadows (`blurRadius > 0.dp`) translated by
 * [DesktopShadowSpec.offsetX] and [DesktopShadowSpec.offsetY].
 */
fun Modifier.desktopShadow(
    spec: DesktopShadowSpec,
    shape: Shape,
): Modifier {
    if (!spec.enabled || spec.color.alpha <= 0f) return this
    return this.drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val offsetXPx = spec.offsetX.toPx()
        val offsetYPx = spec.offsetY.toPx()
        val blurPx = spec.blurRadius.toPx()
        if (!blurPx.isFinite() || blurPx <= 0f) {
            onDrawBehind {
                translate(left = offsetXPx, top = offsetYPx) {
                    drawOutline(outline = outline, color = spec.color)
                }
            }
        } else {
            val paint = Paint().apply {
                isAntiAlias = true
                color = spec.color
                asFrameworkPaint().maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
            }
            onDrawBehind {
                drawIntoCanvas { canvas ->
                    canvas.withSave {
                        canvas.translate(offsetXPx, offsetYPx)
                        canvas.drawOutline(outline, paint)
                    }
                }
            }
        }
    }
}

/**
 * Resolves whether desktop chrome controls should stroke a flat interactive hover/press border
 * via [Modifier.themedInteractiveState]. Suppresses flat borders when a custom frame modifier is
 * installed or when the active look renders a sharp retro bevel or rounded Skeuomorph tactile
 * bevel, matching [Modifier.themedInteractiveState]'s default bevel policy.
 */
fun shouldDrawDesktopChromeInteractiveBorder(
    look: ResolvedLook,
    isSharpBevel: Boolean,
    hasCustomFrameModifier: Boolean,
): Boolean {
    val isRoundedBevel = look.surfaceTreatment == SurfaceTreatment.BEVEL && !isSharpBevel
    return !hasCustomFrameModifier &&
        !isSharpBevel &&
        !isRoundedBevel &&
        !look.usesSkeuomorphTactileBevel()
}

/**
 * Applies Skeuomorph rounded tactile bevel chrome to compact desktop chrome buttons
 * ([DesktopStatusActionButton] and desktop overflow chevron buttons) when [look] uses
 * Skeuomorph tactile bevels and high-contrast mode is disabled.
 *
 * Suppresses tactile bevel attachment whenever [highContrast] or [ResolvedLook.highContrast]
 * is active, and leaves non-Skeuomorph looks (including sharp retro bevel packs) untouched.
 */
@Composable
fun Modifier.desktopSkeuomorphTactileBevelChrome(
    look: ResolvedLook,
    interactionSource: MutableInteractionSource,
    shape: Shape,
    fallbackCornerRadius: Dp = look.desktopAdaptation.windowChrome.controlRadius.coerceAtLeast(8.dp),
    selectedOrActive: Boolean = false,
    enabled: Boolean = true,
    drawRim: Boolean = true,
    clipToShape: Boolean = true,
    highContrast: Boolean = LocalHighContrastEnabled.current,
): Modifier {
    val effectiveHighContrast = highContrast || look.highContrast
    if (!look.usesSkeuomorphTactileBevel() || effectiveHighContrast) {
        return this
    }
    val raised = rememberBevelRaised(
        look = look,
        interactionSource = interactionSource,
        selectedOrActive = selectedOrActive,
        enabled = enabled,
    )
    return skeuomorphRoundedBevelForShape(
        shape = shape,
        fallbackCornerRadius = fallbackCornerRadius,
        raised = raised,
        drawRim = drawRim,
        omitBottomEdgeWhenFlat = false,
        clipToShape = clipToShape,
        enabled = enabled,
    )
}
