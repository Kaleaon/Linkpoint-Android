package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ChamferSurfaceRole
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.theme.resolveChamferCutSize
import app.linkpoint.viewer.theme.resolveFrostedPrimaryInk
import app.linkpoint.viewer.theme.resolveFrostedSecondaryInk
import app.linkpoint.viewer.ui.components.GlossedBackdropScope
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.artDecoSteppedFrame
import app.linkpoint.viewer.ui.components.cyberpunkTacticalFrameForSurface
import app.linkpoint.viewer.ui.components.drawBottomHairlineRule
import app.linkpoint.viewer.ui.components.drawTopHairlineRule
import app.linkpoint.viewer.ui.components.frutigerAeroGloss
import app.linkpoint.viewer.ui.components.rememberRetroBevelPolarity
import app.linkpoint.viewer.ui.components.rememberSkeuomorphBevelRaised
import app.linkpoint.viewer.ui.components.retroBevelChrome
import app.linkpoint.viewer.ui.components.roundedTactileBevel
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.stargateTacticalFrame

internal data class MoreHubTileModel(
    val testTag: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val badgeCount: Int = 0,
    val badgeTag: String? = null,
    val badgeContentDescription: String? = null,
    val onClick: () -> Unit,
)

internal fun shouldRenderMoreTileSubtitle(
    title: String,
    subtitle: String,
): Boolean = subtitle.isNotBlank() && !subtitle.trim().equals(title.trim(), ignoreCase = true)

internal fun shouldMoreHubTileDrawTopHairlineRule(
    rowIndex: Int,
    suppressFirstRowTopRule: Boolean,
    profileAndTileBorder: BorderStroke?,
    topRuleWidth: Dp,
): Boolean = (rowIndex > 0 || !suppressFirstRowTopRule) && profileAndTileBorder == null && topRuleWidth > 0.dp

@Composable
internal fun MoreHubTileGrid(
    tiles: List<MoreHubTileModel>,
    columns: Int,
    layout: LayoutPack,
    look: ResolvedLook,
    hubChrome: MoreHubChromeConfig,
    tileShape: Shape,
    tileSurfaceColor: Color,
    profileAndTileBorder: BorderStroke?,
    isFrosted: Boolean,
    modifier: Modifier = Modifier,
    suppressFirstRowTopRule: Boolean = false,
) {
    val densityTokens = look.densityTokens
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        tiles.chunked(columns).forEachIndexed { rowIndex, rowItems ->
            val drawTopRule = rowIndex > 0 || !suppressFirstRowTopRule
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                rowItems.forEach { tile ->
                    MoreHubTile(
                        tile = tile,
                        layout = layout,
                        look = look,
                        hubChrome = hubChrome,
                        tileShape = tileShape,
                        tileSurfaceColor = tileSurfaceColor,
                        profileAndTileBorder = profileAndTileBorder,
                        isFrosted = isFrosted,
                        drawTopRule = drawTopRule,
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(columns - rowItems.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
internal fun MoreHubTile(
    tile: MoreHubTileModel,
    layout: LayoutPack,
    look: ResolvedLook,
    hubChrome: MoreHubChromeConfig,
    tileShape: Shape,
    tileSurfaceColor: Color,
    profileAndTileBorder: BorderStroke?,
    isFrosted: Boolean,
    modifier: Modifier = Modifier,
    drawTopRule: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val navChrome = layout.navChrome
    val interactionSource = remember { MutableInteractionSource() }
    val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
    val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
    val isAeroGlossHost = navChrome == NavChrome.FRUTIGER_AERO &&
        hubChrome.useAeroTileGloss &&
        look.surfaceTreatment == SurfaceTreatment.GLOSS
    val tileElevation =
        if (navChrome == NavChrome.SKEUOMORPH || navChrome == NavChrome.MAC_AQUA) {
            look.cardElevation
        } else {
            0.dp
        }
    val tileDecor =
        when {
            isFrosted -> {
                Modifier
            }

            navChrome == NavChrome.WINAMP_CLASSIC ||
                navChrome == NavChrome.WIN95_CLASSIC -> {
                Modifier.retroBevelChrome(
                    look = look,
                    polarity = rememberRetroBevelPolarity(
                        look = look,
                        interactionSource = interactionSource,
                    ),
                )
            }

            navChrome == NavChrome.SKEUOMORPH -> {
                Modifier.roundedTactileBevel(
                    cornerRadius = layout.cornerMedium,
                    raised = rememberSkeuomorphBevelRaised(
                        look = look,
                        interactionSource = interactionSource,
                    ),
                    drawRim = false,
                )
            }

            navChrome == NavChrome.FRUTIGER_AERO -> {
                if (hubChrome.useAeroTileGloss) {
                    Modifier.frutigerAeroGloss(
                        cornerRadius = hubChrome.tileGlossCornerRadius,
                        tint = cs.surfaceContainerHigh,
                    )
                } else {
                    Modifier
                }
            }

            navChrome == NavChrome.STARGATE_COMMAND -> {
                val effectiveHighContrast = LocalHighContrastEnabled.current || look.highContrast
                val tactical = stargateTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = tileSurfaceColor,
                    highContrast = effectiveHighContrast,
                )
                Modifier.stargateTacticalFrame(
                    borderColor = tactical.border,
                    chevronColor = tactical.chevronActive,
                    chamferSize = resolveChamferCutSize(layout, ChamferSurfaceRole.TILE),
                    sideChevronColor = tactical.chevronSide,
                    highContrast = effectiveHighContrast,
                )
            }

            navChrome == NavChrome.CYBERPUNK -> {
                Modifier.cyberpunkTacticalFrameForSurface(
                    accentColor = cs.primary,
                    containerColor = tileSurfaceColor,
                    colorScheme = cs,
                    cutSize = resolveChamferCutSize(layout, ChamferSurfaceRole.TILE),
                    highContrast = LocalLinkpointLook.current.highContrast,
                )
            }

            navChrome == NavChrome.LEFT_RAIL -> {
                Modifier.artDecoSteppedFrame(
                    metallic = lp.metallic,
                    fallbackAccent = cs.primary,
                    surfaceBackground = resolveMoreHubTileArtDecoSurfaceBackground(
                        tileSurfaceColor = tileSurfaceColor,
                        sectionSurfaceColor = hubChrome.sectionSurfaceColor,
                        fallbackBackground = cs.background,
                    ),
                )
            }

            look.toolPanelChrome.surfaceCornerFrame == SurfaceCornerFrame.PIP_BOY_BRACKETS -> {
                Modifier.moreHubCornerFrame(
                    look = look,
                    role = MoreHubCornerFrameRole.TILE,
                    accentColor = cs.primary,
                    surfaceBackground = tileSurfaceColor,
                    fallbackBackground = hubChrome.sectionSurfaceColor.takeIf { it != Color.Unspecified && it.alpha > 0f }
                        ?: cs.background,
                )
            }

            drawTopRule && profileAndTileBorder == null && hubChrome.topRuleWidth > 0.dp -> {
                Modifier.drawTopHairlineRule(
                    width = hubChrome.topRuleWidth,
                    color = hubChrome.topRuleColor,
                )
            }

            profileAndTileBorder == null && hubChrome.bottomRuleWidth > 0.dp -> {
                Modifier.drawBottomHairlineRule(
                    width = hubChrome.bottomRuleWidth,
                    color = hubChrome.bottomRuleColor,
                )
            }

            else -> {
                Modifier
            }
        }
    val densityTokens = look.densityTokens
    val hasCustomTileDecor = isFrosted ||
        navChrome == NavChrome.WINAMP_CLASSIC ||
        navChrome == NavChrome.WIN95_CLASSIC ||
        navChrome == NavChrome.SKEUOMORPH ||
        (navChrome == NavChrome.FRUTIGER_AERO && hubChrome.useAeroTileGloss) ||
        navChrome == NavChrome.STARGATE_COMMAND ||
        navChrome == NavChrome.CYBERPUNK ||
        navChrome == NavChrome.LEFT_RAIL ||
        look.toolPanelChrome.surfaceCornerFrame == SurfaceCornerFrame.PIP_BOY_BRACKETS
    ThemedSurface(
        onClick = tile.onClick,
        role = ThemedSurfaceRole.CARD,
        shape = tileShape,
        containerColor = tileSurfaceColor,
        contentColor = if (isFrosted) look.liquidGlassForeground else null,
        border = profileAndTileBorder,
        useDefaultBorder = false,
        tonalElevation = tileElevation,
        shadowElevation = tileElevation,
        applySurfaceTreatment = !hasCustomTileDecor,
        interactionSource = interactionSource,
        frameModifier = tileDecor,
        modifier =
        modifier
            .defaultMinSize(minHeight = 64.dp)
            .clip(tileShape)
            .semantics {
                role = Role.Button
                tile.badgeContentDescription
                    ?.takeIf { tile.badgeCount > 0 }
                    ?.let { stateDescription = it }
            }
            .testTag(tile.testTag),
    ) {
        CompositionLocalProvider(LocalAeroGlossHost provides isAeroGlossHost) {
            GlossedBackdropScope(
                active = isAeroGlossHost,
                containerColor = cs.surfaceContainerHigh,
            ) {
                val contentCs = MaterialTheme.colorScheme
                val preferredSubtitleColor = resolveFrostedSecondaryInk(isFrosted, look, contentCs.onSurfaceVariant)
                val subtitleColor = remember(
                    isFrosted,
                    tileSurfaceColor,
                    contentCs.surfaceContainerHigh,
                    preferredSubtitleColor,
                    lp.specularHighlight,
                    lp.isLight,
                    overlayColor,
                    overlayOpacity,
                    look.paletteOverlayBlendMode,
                    look.textFloor,
                    navChrome,
                    look.macAquaPinstripeSecondaryForeground,
                ) {
                    resolveMoreHubTileSubtitleColor(
                        isFrosted = isFrosted,
                        tileSurfaceColor = tileSurfaceColor,
                        sectionBaseColor = contentCs.surfaceContainerHigh,
                        preferredSubtitleColor = preferredSubtitleColor,
                        specularHighlight = lp.specularHighlight,
                        isLight = lp.isLight,
                        overlayColor = overlayColor,
                        overlayOpacity = overlayOpacity,
                        overlayBlendMode = look.paletteOverlayBlendMode,
                        minTextContrast = look.textFloor,
                        navChrome = navChrome,
                        macAquaPinstripeSecondaryForeground = look.macAquaPinstripeSecondaryForeground,
                    )
                }
                Row(
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .moreSurfaceInnerBackdrop(moreTileAppliesBackdropInsideSurfaceClip(navChrome))
                        .padding(densityTokens.cardPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
                ) {
                    val badgeColors = contentCs.opaqueContainerColors(ContainerTone.PRIMARY)
                    Box(
                        modifier = Modifier
                            .size(MORE_HUB_TILE_ICON_BOX_SIZE)
                            .clip(
                                resolveMoreQuickTileIconBadgeShape(
                                    navChrome = navChrome,
                                    shapes = MaterialTheme.shapes,
                                ),
                            )
                            .background(badgeColors.container),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = tile.icon,
                            contentDescription = null,
                            tint = badgeColors.content,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        val badgeTag = tile.badgeTag
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                        ) {
                            Text(
                                text = tile.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = resolveFrostedPrimaryInk(isFrosted, look, Color.Unspecified),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (tile.badgeCount > 0 && badgeTag != null) {
                                MoreCountBadge(tile.badgeCount, badgeTag)
                            }
                        }
                        if (shouldRenderMoreTileSubtitle(tile.title, tile.subtitle)) {
                            Text(
                                text = tile.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = subtitleColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
