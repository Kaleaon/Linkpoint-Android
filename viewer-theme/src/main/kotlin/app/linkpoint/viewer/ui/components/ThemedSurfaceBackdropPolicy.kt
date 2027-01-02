package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.resolveFrostedInsetBorderColor
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor

data class ThemedSurfaceBackdropPolicy(
    val useShaderBackdrop: Boolean,
    val surfaceColor: Color,
    val surfaceBorder: BorderStroke?,
    val tonalElevation: Dp,
    val shadowElevation: Dp,
    val frostedRimBorderColor: Color,
    val frostedRimBorderWidth: Dp = 1.dp,
    val glossRimBorderColor: Color? = null,
)

typealias ThemedCardSurfacePolicy = ThemedSurfaceBackdropPolicy

/**
 * Pure, Android-framework-free shader-backdrop policy shared by [ThemedCard], [ThemedSurface],
 * [ThemedDropdownMenu], and [ThemedExposedDropdownMenu].
 *
 * When a `FROSTED` or `GLOSS` shader owns the container fill:
 * - sets [ThemedSurfaceBackdropPolicy.surfaceColor] to [Color.Transparent]
 * - zeroes [ThemedSurfaceBackdropPolicy.tonalElevation] and [ThemedSurfaceBackdropPolicy.shadowElevation]
 * - on `FROSTED`, makes the Liquid Glass shader rim the sole border owner (`surfaceBorder = null`)
 *   and routes any solid [callerBorder] color and stroke width into [ThemedSurfaceBackdropPolicy.frostedRimBorderColor]
 *   and [ThemedSurfaceBackdropPolicy.frostedRimBorderWidth]
 * - on `GLOSS`, omits the default container border, routes any solid [callerBorder] color into
 *   [ThemedSurfaceBackdropPolicy.glossRimBorderColor] while keeping `surfaceBorder = null` so the
 *   Frutiger Aero specular rim stays active, and preserves non-solid brush borders on the surface
 *
 * When glass effects are disabled, forces an opaque fallback surface color (`alpha = 1.0f`) for
 * translucent non-transparent containers across all surface treatments (`STANDARD`, `BEVEL`,
 * `FROSTED`, `GLOSS`, and `AQUA_PORCELAIN`).
 * Computes a chrome-floor default [ThemedSurfaceBackdropPolicy.frostedRimBorderColor] (WCAG 2.2 AA `>= 3.0:1`, raised under high contrast via [ColorContrast.chromeFloor]).
 */
fun resolveThemedSurfaceBackdropPolicy(
    surfaceTreatment: SurfaceTreatment,
    colorScheme: ColorScheme,
    glassEnabled: Boolean,
    resolvedContainerColor: Color,
    defaultBorder: BorderStroke?,
    callerBorder: BorderStroke? = null,
    useDefaultBorder: Boolean = true,
    tonalElevation: Dp = 0.dp,
    shadowElevation: Dp = 0.dp,
    minBackdropAlpha: Float = 0f,
    inFrostedHost: Boolean = false,
    inAeroGlossHost: Boolean = false,
    isSharpBevel: Boolean = false,
    allowRuleBorderRouting: Boolean = true,
    highContrast: Boolean = false,
    minTextContrast: Double = ColorContrast.textFloor(highContrast),
    minChromeContrast: Double = ColorContrast.chromeFloor(highContrast),
    chromeProfile: ChromeProfile = ChromeProfile.STANDARD,
    allowBorderlessInBrutalist: Boolean = false,
): ThemedSurfaceBackdropPolicy {
    val eligibleForBackdrop = resolvedContainerColor != Color.Transparent &&
        resolvedContainerColor.alpha >= minBackdropAlpha
    val enforceDefaultBorder = useDefaultBorder ||
        (chromeProfile.usesWireframeChromePolicy && !allowBorderlessInBrutalist)
    val resolvedBorder = callerBorder ?: if (enforceDefaultBorder) defaultBorder else null
    val nestedInFrostedHost = inFrostedHost &&
        glassEnabled &&
        surfaceTreatment == SurfaceTreatment.FROSTED
    val nestedInAeroGlossHost = inAeroGlossHost &&
        surfaceTreatment == SurfaceTreatment.GLOSS
    val useShaderBackdrop = !nestedInFrostedHost &&
        !nestedInAeroGlossHost &&
        eligibleForBackdrop &&
        glassEnabled &&
        surfaceTreatment.usesShaderBackdrop()
    val brutalistOpaqueContainer = if (
        chromeProfile.usesWireframeChromePolicy &&
        resolvedContainerColor != Color.Transparent &&
        resolvedContainerColor != Color.Unspecified &&
        resolvedContainerColor.alpha > 0f &&
        resolvedContainerColor.alpha < 1f
    ) {
        ColorContrast.compositeOver(resolvedContainerColor, colorScheme.surface.copy(alpha = 1f)).copy(alpha = 1f)
    } else {
        null
    }
    val contrastRef = when {
        resolvedContainerColor == Color.Transparent -> colorScheme.surface
        brutalistOpaqueContainer != null -> brutalistOpaqueContainer
        else -> resolvedContainerColor.copy(alpha = 1f)
    }
    val isLightBackdrop = ColorContrast.relativeLuminance(contrastRef) >= 0.35
    val opaqueContainer = resolvedContainerColor.copy(alpha = 1f)
    val isNeutralSurfaceContainer = resolvedContainerColor != Color.Transparent &&
        isNeutralSurfaceRoleColor(opaqueContainer, colorScheme)
    val isSemanticSurfaceContainer = resolvedContainerColor != Color.Transparent &&
        isSemanticContainerRoleColor(opaqueContainer, colorScheme)
    val surfaceColor = when {
        useShaderBackdrop -> Color.Transparent

        (nestedInFrostedHost && isNeutralSurfaceContainer) ||
            (nestedInAeroGlossHost && isNeutralSurfaceContainer && !isSemanticSurfaceContainer) ->
            resolveFrostedInsetContainerColor(colorScheme = colorScheme, isLight = isLightBackdrop)

        brutalistOpaqueContainer != null -> brutalistOpaqueContainer

        !glassEnabled &&
            eligibleForBackdrop &&
            resolvedContainerColor != Color.Unspecified ->
            resolvedContainerColor.copy(alpha = 1f)

        else -> resolvedContainerColor
    }
    val defaultFrostedRimBorderColor = if (surfaceTreatment == SurfaceTreatment.FROSTED) {
        val highlight = ColorContrast.defaultLiquidGlassHighlight(colorScheme.onSurface, isLightBackdrop)
        val frostedTint = ColorContrast.resolveLiquidGlassTint(
            baseTint = contrastRef,
            alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
            highlight = highlight,
            isLight = isLightBackdrop,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            minTextContrast = minTextContrast,
            accent = colorScheme.primary,
        )
        ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.outlineVariant,
            backgrounds = listOf(contrastRef) + ColorContrast.liquidGlassCompositeEnvelope(
                tint = frostedTint,
                highlight = highlight,
                isLight = isLightBackdrop,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                accent = colorScheme.primary,
            ),
            minRatio = minChromeContrast,
        )
    } else {
        ColorContrast.ensureMinContrast(
            fg = colorScheme.outlineVariant,
            bg = contrastRef,
            minRatio = minChromeContrast,
        )
    }
    val isFrostedShader = useShaderBackdrop && surfaceTreatment == SurfaceTreatment.FROSTED
    val isGlossShader = useShaderBackdrop && surfaceTreatment == SurfaceTreatment.GLOSS
    val callerSolidColor = (callerBorder?.brush as? SolidColor)?.value
    val routeCallerBorderToFrostedRim = isFrostedShader && callerBorder != null && callerSolidColor != null
    val routeCallerBorderToGlossRim = isGlossShader && callerBorder != null && callerSolidColor != null
    val suppressSharpBevelBorder = isSharpBevel &&
        useDefaultBorder &&
        allowRuleBorderRouting &&
        surfaceTreatment == SurfaceTreatment.BEVEL &&
        resolvedContainerColor != Color.Transparent &&
        (
            callerBorder == null ||
                (
                    callerSolidColor != null &&
                        !isSemanticSharpBevelBorderColor(
                            color = callerSolidColor,
                            colorScheme = colorScheme,
                        )
                    )
            )
    val surfaceBorder = when {
        suppressSharpBevelBorder -> null

        isFrostedShader && callerBorder == null -> null

        routeCallerBorderToFrostedRim -> null

        routeCallerBorderToGlossRim -> null

        (nestedInFrostedHost || nestedInAeroGlossHost) && callerBorder != null -> callerBorder

        (nestedInFrostedHost || nestedInAeroGlossHost) && useDefaultBorder -> LookResolver.borderStroke(
            color = when {
                nestedInFrostedHost -> resolveFrostedInsetBorderColor(
                    rawBorderColor = defaultFrostedRimBorderColor,
                    colorScheme = colorScheme,
                    baseSurface = contrastRef,
                    isLight = isLightBackdrop,
                    minTextContrast = minTextContrast,
                    minChromeContrast = minChromeContrast,
                )

                chromeProfile.usesWireframeChromePolicy || highContrast -> defaultFrostedRimBorderColor

                else -> {
                    val insetFill = resolveFrostedInsetContainerColor(
                        colorScheme = colorScheme,
                        isLight = isLightBackdrop,
                    )
                    val insetOverRef = ColorContrast.compositeOver(insetFill, contrastRef)
                    ColorContrast.ensureMinContrastAgainstAll(
                        fg = ColorContrast.blend(defaultFrostedRimBorderColor, contrastRef, 0.35f),
                        backgrounds = listOf(contrastRef, insetOverRef),
                        minRatio = minChromeContrast,
                    )
                }
            },
            width = 1.dp,
        )

        nestedInFrostedHost || nestedInAeroGlossHost -> null

        useShaderBackdrop -> callerBorder

        else -> resolvedBorder
    }
    val frostedRimBorderColor = if (routeCallerBorderToFrostedRim) {
        callerSolidColor
    } else {
        defaultFrostedRimBorderColor
    }
    val frostedRimBorderWidth = if (routeCallerBorderToFrostedRim) {
        callerBorder.width
    } else {
        1.dp
    }
    val glossRimBorderColor = if (routeCallerBorderToGlossRim) {
        callerSolidColor
    } else {
        null
    }
    val suppressElevation = useShaderBackdrop ||
        nestedInFrostedHost ||
        nestedInAeroGlossHost ||
        resolvedContainerColor == Color.Transparent
    return ThemedSurfaceBackdropPolicy(
        useShaderBackdrop = useShaderBackdrop,
        surfaceColor = surfaceColor,
        surfaceBorder = surfaceBorder,
        tonalElevation = if (suppressElevation) 0.dp else tonalElevation,
        shadowElevation = if (suppressElevation) 0.dp else shadowElevation,
        frostedRimBorderColor = frostedRimBorderColor,
        frostedRimBorderWidth = frostedRimBorderWidth,
        glossRimBorderColor = glossRimBorderColor,
    )
}
