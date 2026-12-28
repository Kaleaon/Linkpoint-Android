package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor

internal enum class ChromeSurfaceDecorationKind {
    FROSTED,
    GLOSS,
    AQUA_PORCELAIN,
    BEVEL,
    STANDARD,
}

internal fun resolveChromeSurfaceDecorationKind(
    pack: LayoutPack,
    hasContainerColorOverride: Boolean = false,
    glassEnabled: Boolean = true,
    highContrast: Boolean = false,
    inFrostedHost: Boolean = false,
): ChromeSurfaceDecorationKind {
    // Keep hasContainerColorOverride for API stability; both FROSTED and GLOSS pass
    // containerColorOverride through as a custom tint instead of skipping their surface decoration.
    val _ = hasContainerColorOverride
    return when (LookResolver.effectiveSurfaceTreatment(pack, highContrast)) {
        SurfaceTreatment.FROSTED -> if (glassEnabled && !inFrostedHost) {
            ChromeSurfaceDecorationKind.FROSTED
        } else {
            ChromeSurfaceDecorationKind.STANDARD
        }

        SurfaceTreatment.GLOSS -> ChromeSurfaceDecorationKind.GLOSS

        SurfaceTreatment.AQUA_PORCELAIN -> ChromeSurfaceDecorationKind.AQUA_PORCELAIN

        SurfaceTreatment.BEVEL -> ChromeSurfaceDecorationKind.BEVEL

        SurfaceTreatment.STANDARD -> ChromeSurfaceDecorationKind.STANDARD
    }
}

/**
 * Shared shader-backdrop policy for chrome surfaces decorated by [themedChromeSurfaceDecoration].
 * Keyed on [resolveChromeSurfaceDecorationKind] (which delegates to [LookResolver.effectiveSurfaceTreatment]),
 * returning `true` when an `onDrawBehind` shader owns the container fill.
 *
 * When [glassEnabled] is `false`, [inFrostedHost] is `true`, or [highContrast] is `true` on a
 * [SurfaceTreatment.FROSTED] pack, the shader is disabled so the caller's container color owns the
 * fill (`false`).
 */
internal fun chromeSurfaceUsesShaderBackdrop(
    pack: LayoutPack,
    hasContainerColorOverride: Boolean = false,
    glassEnabled: Boolean = true,
    highContrast: Boolean = false,
    inFrostedHost: Boolean = false,
): Boolean = when (
    resolveChromeSurfaceDecorationKind(
        pack = pack,
        hasContainerColorOverride = hasContainerColorOverride,
        glassEnabled = glassEnabled,
        highContrast = highContrast,
        inFrostedHost = inFrostedHost,
    )
) {
    ChromeSurfaceDecorationKind.FROSTED,
    ChromeSurfaceDecorationKind.GLOSS,
    -> true

    ChromeSurfaceDecorationKind.AQUA_PORCELAIN,
    ChromeSurfaceDecorationKind.BEVEL,
    ChromeSurfaceDecorationKind.STANDARD,
    -> false
}

/**
 * Resolves the `Surface` container color for a chrome surface using [chromeSurfaceUsesShaderBackdrop],
 * returning [Color.Transparent] whenever an `onDrawBehind` shader owns the container fill and
 * falling back to [fallbackContainerColor] otherwise (promoted to opaque `alpha = 1f` for disabled
 * or high-contrast [SurfaceTreatment.FROSTED]/[SurfaceTreatment.AQUA_PORCELAIN] and high-contrast
 * [SurfaceTreatment.GLOSS] surfaces with any non-transparent fallback color so elevated shadows
 * and backdrops never bleed through). When [inFrostedHost] is `true` on an active frosted pack,
 * translucent tonal inset fills retain their alpha.
 */
internal fun resolveChromeSurfaceContainerColor(
    pack: LayoutPack,
    fallbackContainerColor: Color,
    hasContainerColorOverride: Boolean = false,
    glassEnabled: Boolean = true,
    highContrast: Boolean = false,
    inFrostedHost: Boolean = false,
): Color {
    val baseTreatment = LookResolver.effectiveSurfaceTreatment(pack, highContrast = false)
    val promoteOpaque = ((!glassEnabled || highContrast) && (baseTreatment == SurfaceTreatment.FROSTED || baseTreatment == SurfaceTreatment.AQUA_PORCELAIN)) ||
        (highContrast && baseTreatment == SurfaceTreatment.GLOSS)
    return when {
        chromeSurfaceUsesShaderBackdrop(
            pack = pack,
            hasContainerColorOverride = hasContainerColorOverride,
            glassEnabled = glassEnabled,
            highContrast = highContrast,
            inFrostedHost = inFrostedHost,
        ) -> Color.Transparent

        promoteOpaque && fallbackContainerColor != Color.Transparent ->
            fallbackContainerColor.copy(alpha = 1f)

        else -> fallbackContainerColor
    }
}

/**
 * Resolves the `Surface` border for a chrome surface decorated by [themedChromeSurfaceDecoration],
 * omitting the outer `Surface` border whenever the frosted shader or a frame-owned corner frame
 * (such as Stargate tactical framing or Art Deco stepped framing) already paints its own perimeter
 * stroke, and restoring [border] when glass effects are disabled, [inFrostedHost] is `true`, or
 * high contrast is active on frosted packs.
 */
internal fun resolveChromeSurfaceBorder(
    pack: LayoutPack,
    border: BorderStroke?,
    hasContainerColorOverride: Boolean = false,
    glassEnabled: Boolean = true,
    highContrast: Boolean = false,
    inFrostedHost: Boolean = false,
): BorderStroke? = if (
    LookResolver.toolPanelChromeFor(pack).frameOwnsOuterBorder ||
    resolveChromeSurfaceDecorationKind(
        pack = pack,
        hasContainerColorOverride = hasContainerColorOverride,
        glassEnabled = glassEnabled,
        highContrast = highContrast,
        inFrostedHost = inFrostedHost,
    ) == ChromeSurfaceDecorationKind.FROSTED
) {
    null
} else {
    border
}

/**
 * Resolves a contrast-calibrated `1.dp` border for a nested chrome container (`ThemedToolPanel` or
 * `ThemedHudSurface`) rendered inside an active frosted glass host (`LocalFrostedBackdropHost == true`).
 *
 * Calibrates the border color against both the outer frosted glass host envelope and the nested
 * tonal inset envelope so it satisfies [ResolvedLook.chromeFloor] (`>= 3.0:1` standard, `>= 4.5:1`
 * high contrast) across all 64 palettes and all 4 frosted packs.
 */
internal fun resolveNestedFrostedChromeBorder(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    isLight: Boolean,
    insetColor: Color = resolveFrostedInsetContainerColor(colorScheme = colorScheme, isLight = isLight),
): BorderStroke {
    val rawBorder = if (look.liquidGlassRimBorder != Color.Unspecified) {
        look.liquidGlassRimBorder
    } else {
        colorScheme.outlineVariant
    }
    val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
    val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
    val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null
    val hostEnvelope = ColorContrast.frostedControlCompositeEnvelope(
        baseSurface = look.cardSurface.copy(alpha = 1f),
        alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
        highlight = look.specularHighlight,
        isLight = isLight,
        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
    ) + ColorContrast.frostedControlCompositeEnvelope(
        baseSurface = colorScheme.surfaceContainerHigh.copy(alpha = 1f),
        alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
        highlight = look.specularHighlight,
        isLight = isLight,
        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
    )
    val insetEnvelope = hostEnvelope.map { bg -> ColorContrast.compositeOver(insetColor, bg) }
    val calibratedBorder = ColorContrast.ensureMinContrastAgainstAll(
        fg = rawBorder.copy(alpha = 1f),
        backgrounds = hostEnvelope + insetEnvelope,
        minRatio = look.chromeFloor,
    )
    return look.borderStroke(
        color = calibratedBorder,
        width = 1.dp,
        enforceContrast = false,
    )
}

internal fun resolvePanelChromeBorder(
    pack: LayoutPack,
    resolved: ResolvedLook,
    colorScheme: ColorScheme,
    accentColor: Color,
    containerColor: Color,
    glassEnabled: Boolean,
): BorderStroke? {
    val look = pack.look
    val chromeProfile = resolved.chromeProfile
    return when {
        (resolved.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled) ||
            resolved.surfaceTreatment == SurfaceTreatment.GLOSS ||
            resolved.toolPanelChrome.frameOwnsOuterBorder -> null

        pack.navChrome == NavChrome.LIQUID_GLASS ||
            pack.navChrome == NavChrome.BOTTOM_DOCK ||
            look.card == CardStyle.FROSTED ||
            look.card == CardStyle.SOFT ||
            look.card == CardStyle.GLOSS ->
            resolved.borderStroke(
                color = if (resolved.highContrast) {
                    ColorContrast.ensureMinContrast(
                        colorScheme.outlineVariant,
                        if (containerColor.alpha == 0f) resolved.panelSurface.copy(alpha = 1f) else containerColor.copy(alpha = 1f),
                        resolved.chromeFloor,
                    )
                } else {
                    colorScheme.outlineVariant
                },
                width = 1.dp,
            )

        chromeProfile == ChromeProfile.TERMINAL_CRT -> resolved.borderStroke(
            color = resolveTerminalCrtBorderColor(
                accentColor = accentColor,
                panelSurface = if (containerColor.alpha == 0f) resolved.panelSurface else containerColor,
                chromeFloor = resolved.chromeFloor,
            ),
            width = pack.borderWidth.coerceAtLeast(1.dp),
        )

        look.card == CardStyle.CHAMFER -> resolved.borderStroke(
            color = ColorContrast.ensureMinContrast(
                accentColor,
                if (containerColor.alpha == 0f) resolved.panelSurface else containerColor,
                resolved.chromeFloor,
            ),
            width = if (resolved.highContrast) resolved.controlBorderWidth else 1.25.dp,
        )

        look.card == CardStyle.FLAT -> resolved.viewportOverlayBorder

        look.card == CardStyle.BEVEL -> resolved.panelBorder

        else -> resolved.panelBorder
    }
}
