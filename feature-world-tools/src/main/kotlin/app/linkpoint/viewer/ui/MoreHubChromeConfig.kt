package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PreviewCardChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.resolveFrostedInsetBorder
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor
import app.linkpoint.viewer.ui.components.pipBoyCornerBrackets
import app.linkpoint.viewer.ui.components.resolvePipBoyTacticalAccentColor
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleStyle

data class MoreHubChromeConfig(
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

fun resolveMoreHubChromeConfig(
    layout: LayoutPack,
    look: ResolvedLook,
    glassEnabled: Boolean,
    inFrostedBackdropHost: Boolean = false,
    colorScheme: ColorScheme? = null,
): MoreHubChromeConfig {
    val navChrome = layout.navChrome
    val isFrosted = look.surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled
    val nestedInFrostedHost = isFrosted && inFrostedBackdropHost
    val standaloneFrosted = isFrosted && !inFrostedBackdropHost
    val frostedInsetFill = if (nestedInFrostedHost) {
        if (colorScheme != null) {
            resolveFrostedInsetContainerColor(colorScheme = colorScheme, isLight = look.isLight)
        } else {
            look.cardSurface
        }
    } else {
        Color.Transparent
    }
    val frostedInsetBorder = if (nestedInFrostedHost) {
        if (colorScheme != null) {
            resolveFrostedInsetBorder(look = look, colorScheme = colorScheme)
        } else {
            look.cardBorder ?: LookResolver.borderStroke(
                color = look.liquidGlassRimBorder.takeIf { it != Color.Unspecified } ?: look.controlBorder,
                width = 1.dp,
            )
        }
    } else {
        null
    }
    val aeroGlossActive = navChrome == NavChrome.FRUTIGER_AERO &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS &&
        !look.highContrast &&
        glassEnabled
    val promoteAeroOpaque = look.highContrast &&
        (navChrome == NavChrome.FRUTIGER_AERO || look.previewCardChrome == PreviewCardChrome.FRUTIGER_AERO_GLOSS)
    val sectionCardBorder =
        when {
            nestedInFrostedHost -> frostedInsetBorder
            standaloneFrosted || look.previewCardChrome == PreviewCardChrome.BEVEL_3D -> null
            else -> look.cardBorder
        }
    val cardRuleStyle = resolveThemedCardRuleStyle(
        look = look,
        accentBarColor = null,
        useDefaultBorder = !isFrosted && look.previewCardChrome != PreviewCardChrome.BEVEL_3D,
        border = sectionCardBorder,
    )
    return MoreHubChromeConfig(
        profileSurfaceColor = when {
            nestedInFrostedHost -> frostedInsetFill

            standaloneFrosted || aeroGlossActive -> Color.Transparent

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
            nestedInFrostedHost -> frostedInsetFill
            standaloneFrosted -> Color.Transparent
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

fun resolveMoreSectionAppliesSurfaceTreatment(
    isFrosted: Boolean,
    navChrome: NavChrome,
    hubChrome: MoreHubChromeConfig,
): Boolean = !isFrosted && navChrome != NavChrome.SKEUOMORPH && !hubChrome.useAeroTileGloss

/**
 * Resolves the content padding for `MoreSectionCard`.
 *
 * Unframed `CardStyle.RULE` wrappers (transparent fill, no card border, non-frosted, and no outer
 * section hairline rules, such as standard Swiss Grid under `HeadStyle.STACK`) zero horizontal
 * padding so child tile hairline rules and content align flush with the profile card and section
 * headers while preserving vertical padding. Boxed, bordered, frosted, and outer-ruled section
 * containers keep [ResolvedLook.densityTokens] `cardContentPadding`.
 */
fun resolveMoreSectionContentPadding(
    look: ResolvedLook,
    hubChrome: MoreHubChromeConfig,
    isFrosted: Boolean,
    drawsSectionTopRule: Boolean,
): PaddingValues {
    val defaultPadding = look.densityTokens.cardContentPadding
    val isTransparentCardSurface =
        look.cardSurface == Color.Transparent ||
            (hubChrome.sectionSurfaceColor != Color.Unspecified && hubChrome.sectionSurfaceColor.alpha == 0f)
    val isUnframedRuleSection =
        look.look.card == CardStyle.RULE &&
            !isFrosted &&
            !look.highContrast &&
            isTransparentCardSurface &&
            hubChrome.sectionCardBorder == null &&
            !drawsSectionTopRule &&
            hubChrome.bottomRuleWidth <= 0.dp
    return if (isUnframedRuleSection) {
        PaddingValues(
            start = 0.dp,
            top = defaultPadding.calculateTopPadding(),
            end = 0.dp,
            bottom = defaultPadding.calculateBottomPadding(),
        )
    } else {
        defaultPadding
    }
}

fun resolveMoreHubTileArtDecoSurfaceBackground(
    tileSurfaceColor: Color,
    sectionSurfaceColor: Color,
    fallbackBackground: Color,
): Color = tileSurfaceColor.takeIf { it != Color.Unspecified && it.alpha > 0f }
    ?: sectionSurfaceColor.takeIf { it != Color.Unspecified && it.alpha > 0f }
    ?: fallbackBackground

/**
 * Semantic hierarchy for More Hub corner-frame ornaments so outer containers (`PROFILE`, `SECTION`)
 * use standard Pip-Boy bracket proportions while nested `TILE` surfaces use compact arms and a
 * lighter stroke to keep nested framing clean and legible.
 */
enum class MoreHubCornerFrameRole(
    val armLength: Dp,
    val strokeWidth: Dp,
) {
    PROFILE(armLength = 10.dp, strokeWidth = 2.dp),
    SECTION(armLength = 10.dp, strokeWidth = 2.dp),
    TILE(armLength = 6.dp, strokeWidth = 1.5.dp),
}

data class MoreHubCornerFrameSpec(
    val cornerFrame: SurfaceCornerFrame,
    val accentColor: Color,
    val armLength: Dp,
    val strokeWidth: Dp,
)

/**
 * Resolves the corner-frame ornament spec for a More Hub surface from
 * [ResolvedLook.toolPanelChrome] so `MoreProfileCard`, `MoreSection`, and `MoreHubTile` share
 * one source of truth for Pip-Boy CRT corner brackets and WCAG 2.1 non-text contrast.
 */
fun resolveMoreHubCornerFrameSpec(
    look: ResolvedLook,
    role: MoreHubCornerFrameRole,
    accentColor: Color,
    surfaceBackground: Color,
    fallbackBackground: Color,
): MoreHubCornerFrameSpec? {
    val cornerFrame = look.toolPanelChrome.surfaceCornerFrame
    if (cornerFrame != SurfaceCornerFrame.PIP_BOY_BRACKETS) return null
    val opaqueSurface = surfaceBackground.takeIf { it != Color.Unspecified && it.alpha > 0f }
        ?: fallbackBackground.takeIf { it != Color.Unspecified && it.alpha > 0f }
        ?: surfaceBackground
    val resolvedAccent = resolvePipBoyTacticalAccentColor(
        accentColor = accentColor,
        surfaceBackground = opaqueSurface.copy(alpha = 1f),
        highContrast = look.highContrast,
    )
    return MoreHubCornerFrameSpec(
        cornerFrame = cornerFrame,
        accentColor = resolvedAccent,
        armLength = role.armLength,
        strokeWidth = role.strokeWidth,
    )
}

/**
 * Applies the shared More Hub corner-frame ornament when [ResolvedLook.toolPanelChrome] requests
 * [SurfaceCornerFrame.PIP_BOY_BRACKETS], without altering layout bounds.
 */
fun Modifier.moreHubCornerFrame(
    look: ResolvedLook,
    role: MoreHubCornerFrameRole,
    accentColor: Color,
    surfaceBackground: Color,
    fallbackBackground: Color,
): Modifier {
    val spec = resolveMoreHubCornerFrameSpec(
        look = look,
        role = role,
        accentColor = accentColor,
        surfaceBackground = surfaceBackground,
        fallbackBackground = fallbackBackground,
    ) ?: return this
    return when (spec.cornerFrame) {
        SurfaceCornerFrame.PIP_BOY_BRACKETS -> pipBoyCornerBrackets(
            color = spec.accentColor,
            armLength = spec.armLength,
            strokeWidth = spec.strokeWidth,
        )

        SurfaceCornerFrame.NONE,
        SurfaceCornerFrame.STARGATE_TACTICAL_FRAME,
        SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS,
        SurfaceCornerFrame.ART_DECO_STEPPED_FRAME,
        -> this
    }
}
