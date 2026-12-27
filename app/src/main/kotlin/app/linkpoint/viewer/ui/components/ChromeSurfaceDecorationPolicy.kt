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
): ChromeSurfaceDecorationKind {
    // Keep hasContainerColorOverride for API stability; both FROSTED and GLOSS pass
    // containerColorOverride through as a custom tint instead of skipping their surface decoration.
    val _ = hasContainerColorOverride
    return when (LookResolver.effectiveSurfaceTreatment(pack, highContrast)) {
        SurfaceTreatment.FROSTED -> if (glassEnabled) {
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
 * Returns `true` when [SurfaceTreatment] attaches an `onDrawBehind` shader (`FROSTED` or `GLOSS`)
 * that paints its own backdrop fill, requiring the outer `Surface` or `.background()` to remain
 * [Color.Transparent] with zero drop shadow so the shader is neither occluded nor bled through.
 */
internal fun SurfaceTreatment.usesShaderBackdrop(): Boolean = this == SurfaceTreatment.FROSTED || this == SurfaceTreatment.GLOSS

/**
 * Shared shader-backdrop policy for chrome surfaces decorated by [themedChromeSurfaceDecoration].
 * Keyed on [resolveChromeSurfaceDecorationKind] (which delegates to [LookResolver.effectiveSurfaceTreatment]),
 * returning `true` when an `onDrawBehind` shader owns the container fill.
 *
 * When [hasContainerColorOverride] is `true` or [glassEnabled] is `false` on a
 * [SurfaceTreatment.FROSTED] pack, or when [highContrast] is `true`, the shader is disabled so
 * the caller's opaque container color owns the fill (`false`).
 */
internal fun chromeSurfaceUsesShaderBackdrop(
    pack: LayoutPack,
    hasContainerColorOverride: Boolean = false,
    glassEnabled: Boolean = true,
    highContrast: Boolean = false,
): Boolean = when (resolveChromeSurfaceDecorationKind(pack, hasContainerColorOverride, glassEnabled, highContrast)) {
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
 * and backdrops never bleed through).
 */
internal fun resolveChromeSurfaceContainerColor(
    pack: LayoutPack,
    fallbackContainerColor: Color,
    hasContainerColorOverride: Boolean = false,
    glassEnabled: Boolean = true,
    highContrast: Boolean = false,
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
 * stroke, and restoring [border] when glass effects are disabled or an opaque override is active
 * on frosted packs.
 */
internal fun resolveChromeSurfaceBorder(
    pack: LayoutPack,
    border: BorderStroke?,
    hasContainerColorOverride: Boolean = false,
    glassEnabled: Boolean = true,
    highContrast: Boolean = false,
): BorderStroke? = if (
    LookResolver.toolPanelChromeFor(pack).frameOwnsOuterBorder ||
    resolveChromeSurfaceDecorationKind(pack, hasContainerColorOverride, glassEnabled, highContrast) == ChromeSurfaceDecorationKind.FROSTED
) {
    null
} else {
    border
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
