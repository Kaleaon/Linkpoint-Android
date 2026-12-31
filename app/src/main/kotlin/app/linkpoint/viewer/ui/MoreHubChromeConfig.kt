package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PreviewCardChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleStyle

internal data class MoreHubChromeConfig(
    val profileSurfaceColor: Color,
    val tileSurfaceColor: Color,
    val sectionSurfaceColor: Color,
    val profileAndTileBorder: BorderStroke?,
    val sectionCardBorder: BorderStroke?,
    val topRuleWidth: Dp,
    val topRuleColor: Color,
    val bottomRuleWidth: Dp,
    val bottomRuleColor: Color,
    val useAeroProfileGloss: Boolean,
    val useAeroTileGloss: Boolean,
    val profileGlossCornerRadius: Dp,
    val tileGlossCornerRadius: Dp,
)

internal fun resolveMoreHubChromeConfig(
    layout: LayoutPack,
    look: ResolvedLook,
    glassEnabled: Boolean,
): MoreHubChromeConfig {
    val navChrome = layout.navChrome
    val isFrosted = look.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled
    val aeroGlossActive = navChrome == NavChrome.FRUTIGER_AERO &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS &&
        !look.highContrast &&
        glassEnabled
    val promoteAeroOpaque = look.highContrast &&
        (navChrome == NavChrome.FRUTIGER_AERO || look.previewCardChrome == PreviewCardChrome.FRUTIGER_AERO_GLOSS)
    val sectionCardBorder =
        if (
            isFrosted ||
            look.previewCardChrome == PreviewCardChrome.BEVEL_3D
        ) {
            null
        } else {
            look.cardBorder
        }
    val cardRuleStyle = resolveThemedCardRuleStyle(
        look = look,
        accentBarColor = null,
        useDefaultBorder = !isFrosted && look.previewCardChrome != PreviewCardChrome.BEVEL_3D,
        border = sectionCardBorder,
    )
    return MoreHubChromeConfig(
        profileSurfaceColor = when {
            isFrosted || aeroGlossActive -> Color.Transparent

            look.surfaceTreatment == SurfaceTreatment.FROSTED || promoteAeroOpaque -> {
                if (look.cardSurface != Color.Transparent) look.cardSurface.copy(alpha = 1f) else look.cardSurface
            }

            else -> look.cardSurface
        },
        tileSurfaceColor = when {
            isFrosted -> look.tileSurface.copy(alpha = FROSTED_MORE_TILE_FILL_ALPHA)

            aeroGlossActive -> Color.Transparent

            look.surfaceTreatment == SurfaceTreatment.FROSTED || promoteAeroOpaque -> {
                if (look.tileSurface != Color.Transparent) look.tileSurface.copy(alpha = 1f) else look.tileSurface
            }

            else -> look.tileSurface
        },
        sectionSurfaceColor = when {
            isFrosted -> Color.Transparent
            look.surfaceTreatment == SurfaceTreatment.FROSTED -> look.sectionSurface.copy(alpha = 1f)
            else -> look.sectionSurface
        },
        profileAndTileBorder = if (
            aeroGlossActive ||
            navChrome == NavChrome.STARGATE_COMMAND ||
            navChrome == NavChrome.LEFT_RAIL
        ) {
            null
        } else {
            sectionCardBorder
        },
        sectionCardBorder = sectionCardBorder,
        topRuleWidth = cardRuleStyle.topRuleWidth,
        topRuleColor = if (cardRuleStyle.topRuleWidth > 0.dp) cardRuleStyle.ruleColor else Color.Transparent,
        bottomRuleWidth = cardRuleStyle.bottomRuleWidth,
        bottomRuleColor = if (cardRuleStyle.bottomRuleWidth > 0.dp) cardRuleStyle.ruleColor else Color.Transparent,
        useAeroProfileGloss = look.previewCardChrome == PreviewCardChrome.FRUTIGER_AERO_GLOSS &&
            look.surfaceTreatment == SurfaceTreatment.GLOSS &&
            !look.highContrast &&
            glassEnabled,
        useAeroTileGloss = aeroGlossActive,
        profileGlossCornerRadius = layout.cornerMedium,
        tileGlossCornerRadius = layout.cornerMedium,
    )
}

internal fun resolveMoreSectionAppliesSurfaceTreatment(
    isFrosted: Boolean,
    navChrome: NavChrome,
    hubChrome: MoreHubChromeConfig,
): Boolean = !isFrosted && navChrome != NavChrome.SKEUOMORPH && !hubChrome.useAeroTileGloss

internal fun resolveMoreHubTileArtDecoSurfaceBackground(
    tileSurfaceColor: Color,
    sectionSurfaceColor: Color,
    fallbackBackground: Color,
): Color = tileSurfaceColor.takeIf { it != Color.Unspecified && it.alpha > 0f }
    ?: sectionSurfaceColor.takeIf { it != Color.Unspecified && it.alpha > 0f }
    ?: fallbackBackground
