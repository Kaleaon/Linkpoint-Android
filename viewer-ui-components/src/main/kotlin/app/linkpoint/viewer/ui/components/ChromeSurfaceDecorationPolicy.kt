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

enum class ChromeSurfaceDecorationKind {
    FROSTED,
    GLOSS,
    AQUA_PORCELAIN,
    BEVEL,
    STANDARD,
}

fun resolveChromeSurfaceDecorationKind(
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
 * When [glassEnabled] is `false`, [inFrostedHost] is `true` on a [SurfaceTreatment.FROSTED] pack,
 * or [highContrast] is `true`, the frosted shader is disabled so the caller's container color owns
 * the fill (`false`).
 */
fun chromeSurfaceUsesShaderBackdrop(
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
 * and backdrops never bleed through).
 */
fun resolveChromeSurfaceContainerColor(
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
 * stroke, and restoring [border] when glass effects are disabled, an opaque override is active, or
 * the surface is nested inside an existing frosted backdrop host ([inFrostedHost]).
 */
fun resolveChromeSurfaceBorder(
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
 * Resolves a contrast-calibrated 1dp hairline border for nested chrome surfaces ([ThemedToolPanel]
 * and [ThemedHudSurface]) downgraded to tonal inset containers inside an active frosted backdrop
 * host, meeting [ResolvedLook.chromeFloor] (>= 3.0:1 standard, >= 4.5:1 high contrast) against the
 * worst-case nested frosted inset composite envelope.
 */
fun resolveNestedFrostedChromeInsetBorder(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    isLight: Boolean,
    insetColor: Color = resolveFrostedInsetContainerColor(colorScheme, isLight),
): BorderStroke {
    val rawBorderColor = if (look.liquidGlassRimBorder != Color.Unspecified) {
        look.liquidGlassRimBorder
    } else {
        colorScheme.outlineVariant
    }
    val calibratedBorder = calibrateNestedFrostedForeground(
        rawForeground = rawBorderColor,
        look = look,
        colorScheme = colorScheme,
        isLight = isLight,
        insetColor = insetColor,
        minRatio = look.chromeFloor,
    )
    return look.borderStroke(
        color = calibratedBorder,
        width = 1.dp,
        enforceContrast = false,
    )
}

fun resolvePanelChromeBorder(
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
            look.card == CardStyle.GLOSS -> {
            val effectiveSurface = if (containerColor.alpha == 0f) resolved.panelSurface else containerColor
            val isAquaPanel = resolved.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN ||
                pack.navChrome == NavChrome.MAC_AQUA
            val borderColor = when {
                resolved.highContrast -> {
                    val opaqueSurface = effectiveSurface.copy(alpha = 1f)
                    if (isAquaPanel) {
                        ColorContrast.ensureMinContrastAgainstAll(
                            fg = colorScheme.outlineVariant,
                            backgrounds = listOf(
                                opaqueSurface,
                                colorScheme.surfaceContainerHigh.copy(alpha = 1f),
                            ).distinct(),
                            minRatio = resolved.chromeFloor,
                        )
                    } else {
                        ColorContrast.ensureMinContrast(
                            colorScheme.outlineVariant,
                            opaqueSurface,
                            resolved.chromeFloor,
                        )
                    }
                }

                isAquaPanel -> {
                    val opaquePanel = effectiveSurface.copy(alpha = 1f)
                    val elevatedSurface = colorScheme.surfaceContainerHigh.copy(alpha = 1f)
                    val panelSurfaceBases = buildList {
                        add(opaquePanel)
                        if (effectiveSurface.alpha < 1f) {
                            add(ColorContrast.compositeOver(effectiveSurface, ColorContrast.BLACK))
                            add(ColorContrast.compositeOver(effectiveSurface, ColorContrast.WHITE))
                        }
                        add(elevatedSurface)
                    }.distinct()
                    val porcelainStops = panelSurfaceBases.flatMap { base ->
                        val isLightBackdrop = ColorContrast.isLightSurface(base)
                        ColorContrast.aquaPorcelainCompositeEnvelope(
                            base = base,
                            highlight = ColorContrast.aquaPorcelainHighlightFor(
                                colorScheme = colorScheme,
                                isLightBackdrop = isLightBackdrop,
                                specularHighlight = resolved.specularHighlight,
                            ),
                            shadow = colorScheme.scrim,
                            isLightBackdrop = isLightBackdrop,
                        )
                    }
                    val pinstripeStops = ColorContrast.macAquaPinstripeCompositeEnvelope(
                        base = elevatedSurface,
                        stripeColor = colorScheme.onSurface,
                    )
                    ColorContrast.ensureMinContrastAgainstAll(
                        fg = colorScheme.outlineVariant,
                        backgrounds = (porcelainStops + pinstripeStops).distinct(),
                        minRatio = resolved.chromeFloor,
                    )
                }

                else -> ColorContrast.ensureMinContrast(
                    colorScheme.outlineVariant,
                    effectiveSurface.copy(alpha = 1f),
                    resolved.chromeFloor,
                )
            }
            resolved.borderStroke(
                color = borderColor,
                width = 1.dp,
            )
        }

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
