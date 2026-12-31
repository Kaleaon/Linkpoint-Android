package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PreviewCardChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.applyLiquidGlassOverlayTint

/**
 * The More hub/profile colour, border and badge-shape resolvers and frosted-alpha constants, extracted verbatim from
 * MoreScreens.kt so that file stays within its shrinking
 * file-size ratchet budget. Same package; callers unchanged.
 */
internal const val MORE_SECTION_FROSTED_ALPHA: Float = 0.78f
internal const val MORE_SECTION_FROSTED_REFRACTION: Float = 0.85f
internal const val FROSTED_MORE_TILE_FILL_ALPHA: Float = 0.52f

internal fun resolveMoreHubTileSubtitleColor(
    isFrosted: Boolean,
    tileSurfaceColor: Color,
    sectionBaseColor: Color,
    preferredSubtitleColor: Color,
    specularHighlight: Color,
    isLight: Boolean,
    overlayColor: Color = Color.Unspecified,
    overlayOpacity: Float = 0f,
    overlayBlendMode: String? = null,
    minTextContrast: Double = ColorContrast.WCAG_AA_TEXT,
    navChrome: NavChrome = NavChrome.BOTTOM_DOCK,
    macAquaPinstripeSecondaryForeground: Color = preferredSubtitleColor,
): Color {
    if (!isFrosted) {
        return if (navChrome == NavChrome.MAC_AQUA) {
            macAquaPinstripeSecondaryForeground
        } else if (navChrome == NavChrome.FRUTIGER_AERO) {
            val glossBase = if (tileSurfaceColor.alpha < 1f) {
                tileSurfaceColor.compositeOver(sectionBaseColor.copy(alpha = 1f))
            } else {
                tileSurfaceColor
            }
            val envelope = ColorContrast.aeroGlossCompositeEnvelope(
                base = glossBase,
                highlight = specularHighlight,
                alpha = glossBase.alpha,
            )
            ColorContrast.ensureMinContrastAgainstAll(
                fg = preferredSubtitleColor,
                backgrounds = envelope,
                minRatio = minTextContrast,
            )
        } else {
            preferredSubtitleColor
        }
    }
    val opaqueSectionBase = sectionBaseColor.copy(alpha = 1f)
    val overlaidSectionBase = applyLiquidGlassOverlayTint(
        tint = opaqueSectionBase,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
    )
    val sectionTint = ColorContrast.resolveLiquidGlassTint(
        baseTint = overlaidSectionBase,
        alpha = MORE_SECTION_FROSTED_ALPHA,
        highlight = specularHighlight,
        isLight = isLight,
        refractionStrength = MORE_SECTION_FROSTED_REFRACTION,
        minTextContrast = minTextContrast,
    )
    val envelope = listOf(opaqueSectionBase) + ColorContrast.liquidGlassCompositeEnvelope(
        tint = sectionTint,
        highlight = specularHighlight,
        isLight = isLight,
        refractionStrength = MORE_SECTION_FROSTED_REFRACTION,
    )
    val compositedBackgrounds = envelope.map { sectionBg ->
        tileSurfaceColor.compositeOver(sectionBg)
    }
    return ColorContrast.ensureMinContrastAgainstAll(
        fg = preferredSubtitleColor,
        backgrounds = compositedBackgrounds,
        minRatio = minTextContrast,
    )
}

internal fun resolveMoreProfileSecondaryInk(
    isFrostedProfile: Boolean,
    look: ResolvedLook,
    fallback: Color,
): Color = when {
    isFrostedProfile -> look.liquidGlassSecondaryForeground

    look.previewCardChrome == PreviewCardChrome.MAC_AQUA_PINSTRIPE -> look.macAquaPinstripeSecondaryForeground

    look.previewCardChrome == PreviewCardChrome.FRUTIGER_AERO_GLOSS &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS -> {
        val envelope = (
            ColorContrast.aeroGlossCompositeEnvelope(
                base = look.cardContrastSurface,
                highlight = look.specularHighlight,
            ) + ColorContrast.aeroGlossCompositeEnvelope(
                base = look.panelSurface,
                highlight = look.specularHighlight,
            )
            ).distinct()
        ColorContrast.ensureMinContrastAgainstAll(
            fg = fallback,
            backgrounds = envelope,
            minRatio = look.textFloor,
        )
    }

    else -> fallback
}

internal fun resolveMoreProfileAvatarBorder(
    look: ResolvedLook,
    colorScheme: ColorScheme,
): BorderStroke? = when (look.previewCardChrome) {
    PreviewCardChrome.BRUTALIST_FRAME,
    PreviewCardChrome.SWISS_HAIRLINE,
    PreviewCardChrome.ART_DECO_STEPPED,
    PreviewCardChrome.CYBERPUNK_CHAMFER,
    PreviewCardChrome.STARGATE_COMMAND,
    PreviewCardChrome.CRT_TERMINAL,
    -> look.borderStroke(color = look.controlBorder, width = look.controlBorderWidth)

    PreviewCardChrome.LCARS_CAP -> look.borderStroke(color = look.cardAccentBarColor, width = look.lcars.hudSurfaceBorderWidth)

    PreviewCardChrome.SKEUOMORPH_TACTILE,
    PreviewCardChrome.MAC_AQUA_PINSTRIPE,
    -> look.borderStroke(color = colorScheme.outlineVariant, width = 1.dp)

    PreviewCardChrome.PSP_XMB_FROSTED -> look.cardBorder ?: look.borderStroke(color = look.liquidGlassRimBorder, width = 1.dp)

    PreviewCardChrome.LIQUID_GLASS,
    PreviewCardChrome.BEVEL_3D,
    PreviewCardChrome.FRUTIGER_AERO_GLOSS,
    PreviewCardChrome.METRO_FLAT,
    PreviewCardChrome.STANDARD,
    -> null
}

internal fun resolveMoreQuickTileIconBadgeShape(
    navChrome: NavChrome,
    shapes: Shapes,
): Shape = when (navChrome) {
    NavChrome.LIQUID_GLASS,
    NavChrome.M3_EXPRESSIVE,
    NavChrome.FRUTIGER_AERO,
    NavChrome.ORBITAL_HUD,
    -> shapes.medium

    NavChrome.WINAMP_CLASSIC,
    NavChrome.WIN95_CLASSIC,
    NavChrome.BRUTALIST,
    NavChrome.SWISS_GRID,
    NavChrome.CYBERPUNK,
    NavChrome.TOP_PIVOT,
    -> RectangleShape

    NavChrome.BOTTOM_DOCK,
    NavChrome.LCARS_SPLIT_FRAME,
    NavChrome.LEFT_RAIL,
    NavChrome.BOTTOM_EDITORIAL,
    NavChrome.BOTTOM_TERMINAL,
    NavChrome.COMPACT_DOCK,
    NavChrome.PIP_BOY,
    NavChrome.STARGATE_COMMAND,
    NavChrome.PSP_XMB,
    NavChrome.MAC_AQUA,
    NavChrome.SKEUOMORPH,
    -> shapes.small
}
