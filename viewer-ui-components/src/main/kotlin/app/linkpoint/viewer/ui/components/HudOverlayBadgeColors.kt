package app.linkpoint.viewer.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface

/**
 * Scene-safe, contrast-verified container, foreground, and border colors for floating 3D HUD
 * badges, pills, and chips rendered over arbitrary `#000000`..`#FFFFFF` viewports.
 *
 * Preserves wet-glass [SurfaceTreatment.GLOSS] in standard Frutiger Aero mode (keeping backdrop
 * alpha at or above `HUD_OVERLAY_SURFACE_ALPHA` / `0.95f`, well above `minBackdropAlpha = 0.7f`)
 * while collapsing to opaque `1.0f` fills with 7.0:1 text and 4.5:1 border floors in High Contrast
 * mode.
 */
@Immutable
data class HudOverlayBadgeColors(
    val containerColor: Color,
    val contentColor: Color,
    val borderColor: Color,
)

/**
 * Pure-Kotlin contrast resolver for floating 3D HUD badges, pills, and chips.
 *
 * - Anchors every floating badge container on [ColorScheme.hudOverlaySurface] (`>= 0.95f` alpha in
 *   standard Aero; opaque `1.0f` in High Contrast, Brutalist, or when [glassEnabled] is `false`).
 * - For tinted active badges ([containerTint] with [containerTintAlpha] > 0f), blends the accent
 *   tint onto the opaque base surface before applying `hudOverlaySurfaceAlpha` so backdrop alpha
 *   stays above `minBackdropAlpha` (`0.7f`) and preserves [SurfaceTreatment.GLOSS].
 * - For nested badges inside another floating pill ([parentContainerColor] != null), composites
 *   the subtle nested tint over the parent `hudOverlaySurface` envelope before calibrating
 *   foreground ink.
 * - Calibrates [preferredContentColor] via [ColorContrast.ensureMinContrastAgainstAll] at
 *   [ResolvedLook.textFloor] across `#000000`/`#FFFFFF` composited backdrops (and their peak
 *   [ColorContrast.aeroGlossCompositedSurface] envelopes when [SurfaceTreatment.GLOSS] is active)
 *   to preserve semantic hue identity.
 * - Resolves [HudOverlayBadgeColors.borderColor] via [ColorScheme.hudOverlayBorderColor] against
 *   the resolved [HudOverlayBadgeColors.containerColor] so borders meet [ResolvedLook.chromeFloor].
 */
fun resolveHudOverlayBadgeColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    extra: LinkpointColors? = null,
    preferredContentColor: Color = colorScheme.onSurface,
    preferredBorderColor: Color = colorScheme.outlineVariant,
    containerTint: Color? = null,
    containerTintAlpha: Float = 0f,
    parentContainerColor: Color? = null,
    glassEnabled: Boolean = true,
): HudOverlayBadgeColors {
    val clampedTintAlpha = containerTintAlpha.coerceIn(0f, 1f)
    val isGloss = look.surfaceTreatment == SurfaceTreatment.GLOSS && glassEnabled
    val isAquaPorcelain = look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN && glassEnabled
    val glossHighlight = ColorContrast.specularHighlightFor(colorScheme, extra)
    val tintOpaque = containerTint?.copy(alpha = 1f)
    val baseOpaque = when {
        parentContainerColor != null -> parentContainerColor.copy(alpha = 1f)

        tintOpaque != null && clampedTintAlpha > 0f -> colorScheme.hudOverlaySurface(
            look = look,
            glassEnabled = false,
        ).copy(alpha = 1f)

        else -> null
    }

    fun buildContainer(tintAlpha: Float): Color = when {
        baseOpaque != null && tintOpaque != null && tintAlpha > 0f -> {
            val blended = ColorContrast.blend(baseOpaque, tintOpaque, tintAlpha)
            colorScheme.hudOverlaySurface(
                look = look,
                baseColor = blended,
                glassEnabled = glassEnabled,
            )
        }

        parentContainerColor != null -> colorScheme.hudOverlaySurface(
            look = look,
            baseColor = parentContainerColor.copy(alpha = 1f),
            glassEnabled = glassEnabled,
        )

        else -> colorScheme.hudOverlaySurface(
            look = look,
            glassEnabled = glassEnabled,
        )
    }

    fun buildEnvelope(candidateContainer: Color): List<Color> {
        val baseBackdrops = buildList {
            val opaqueContainer = candidateContainer.copy(alpha = 1f)
            if (candidateContainer.alpha >= 1f) {
                add(opaqueContainer)
            } else {
                add(opaqueContainer)
                add(ColorContrast.compositeOver(candidateContainer, ColorContrast.BLACK))
                add(ColorContrast.compositeOver(candidateContainer, ColorContrast.WHITE))
                if (parentContainerColor != null) {
                    val parentOverBlack = if (parentContainerColor.alpha >= 1f) {
                        parentContainerColor.copy(alpha = 1f)
                    } else {
                        ColorContrast.compositeOver(parentContainerColor, ColorContrast.BLACK)
                    }
                    val parentOverWhite = if (parentContainerColor.alpha >= 1f) {
                        parentContainerColor.copy(alpha = 1f)
                    } else {
                        ColorContrast.compositeOver(parentContainerColor, ColorContrast.WHITE)
                    }
                    add(ColorContrast.compositeOver(candidateContainer, parentOverBlack))
                    add(ColorContrast.compositeOver(candidateContainer, parentOverWhite))
                }
            }
        }
        return when {
            isGloss -> baseBackdrops + baseBackdrops.map { bg ->
                ColorContrast.aeroGlossCompositedSurface(base = bg, highlight = glossHighlight)
            }

            isAquaPorcelain -> baseBackdrops.flatMap { bg ->
                val isLightBackdrop = ColorContrast.isLightSurface(bg)
                ColorContrast.aquaPorcelainCompositeEnvelope(
                    base = bg,
                    highlight = ColorContrast.aquaPorcelainHighlightFor(
                        colorScheme = colorScheme,
                        isLightBackdrop = isLightBackdrop,
                        specularHighlight = glossHighlight,
                    ),
                    shadow = colorScheme.scrim,
                    isLightBackdrop = isLightBackdrop,
                )
            }.distinct()

            else -> baseBackdrops
        }
    }

    var effectiveTintAlpha = clampedTintAlpha
    var containerColor = buildContainer(effectiveTintAlpha)
    var contrastEnvelope = buildEnvelope(containerColor)
    var contentColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = preferredContentColor,
        backgrounds = contrastEnvelope,
        minRatio = look.textFloor,
    )

    // If blending an accent tint pushed the container into a mid-tone WCAG luminance dead zone
    // where no foreground can meet look.textFloor across the full envelope (e.g. 7.0:1 High
    // Contrast or glossed light/dark extremes), dial back the tint weight toward the anchored
    // base surface until the contrast floor is satisfied.
    if (tintOpaque != null && effectiveTintAlpha > 0f) {
        while (
            effectiveTintAlpha > 0f &&
            contrastEnvelope.any { bg -> ColorContrast.contrastRatio(contentColor, bg) < look.textFloor }
        ) {
            effectiveTintAlpha = (effectiveTintAlpha - 0.02f).coerceAtLeast(0f)
            containerColor = buildContainer(effectiveTintAlpha)
            contrastEnvelope = buildEnvelope(containerColor)
            contentColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = preferredContentColor,
                backgrounds = contrastEnvelope,
                minRatio = look.textFloor,
            )
        }
    }

    val rawBorderColor = colorScheme.hudOverlayBorderColor(
        look = look,
        baseColor = preferredBorderColor,
        surfaceBackground = containerColor,
        glassEnabled = glassEnabled,
    )
    val borderColor = if (isAquaPorcelain) {
        ColorContrast.ensureMinContrastAgainstAll(
            fg = rawBorderColor,
            backgrounds = contrastEnvelope,
            minRatio = look.chromeFloor,
        )
    } else {
        rawBorderColor
    }
    return HudOverlayBadgeColors(
        containerColor = containerColor,
        contentColor = contentColor,
        borderColor = borderColor,
    )
}
