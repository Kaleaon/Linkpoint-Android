package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MapCartographicPalette
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

const val WORLD_MAP_TILE_HEADER_MIN_SIZE_PX = 64f
const val WORLD_MAP_TILE_METADATA_MIN_SIZE_PX = 96f

/**
 * Minimum tile size for a badge at [fontScale]. Tile overlays are fixed-size
 * cartographic labels: the pill text grows with font scale while the tile
 * does not, so at large type the ONLINE pill ellipsized inside a 112px tile
 * (Roborazzi invariants, CI 52281630659: map/radar at fontScale 2.0x).
 * Scaling the declutter threshold with font scale keeps the badge only on
 * tiles large enough to render it whole; the tile's content description
 * still carries name/status/rating for assistive tech at every zoom.
 */
fun worldMapTileBadgeMinSizePx(baseMinSizePx: Float, fontScale: Float): Float = baseMinSizePx * fontScale.coerceIn(1f, 2.5f)

data class WorldMapTileStatusPillColors(
    val fill: Color,
    val contentColor: Color,
    val indicatorColor: Color,
)

fun resolveWorldMapTileStatusPillColors(
    isOnline: Boolean,
    colorScheme: ColorScheme,
    look: ResolvedLook,
): WorldMapTileStatusPillColors {
    val usesWireframeChrome = look.usesWireframeChromePolicy
    val tone = if (isOnline) ContainerTone.PRIMARY else ContainerTone.ERROR
    val alpha = if (isOnline) 0.18f else 0.22f
    val statusAccent = if (isOnline) colorScheme.primary else colorScheme.error
    val fill = colorScheme.subtleContainerTint(
        tone = tone,
        alpha = alpha,
        highContrast = look.highContrast,
        brutalist = usesWireframeChrome,
    )
    val contentColor = if (usesWireframeChrome) {
        ColorContrast.bestOnColor(
            container = fill,
            preferred = colorScheme.opaqueContainerColors(tone).content,
            alternate = colorScheme.onSurface,
            minRatio = look.textFloor,
        )
    } else {
        statusAccent
    }
    return WorldMapTileStatusPillColors(
        fill = fill,
        contentColor = contentColor,
        indicatorColor = contentColor,
    )
}

data class WorldMapTileStatusPillBorder(
    val color: Color,
    val width: Dp,
)

fun resolveWorldMapTileStatusPillBorder(
    statusAccent: Color,
    look: ResolvedLook,
): WorldMapTileStatusPillBorder {
    val borderAlpha = if (look.usesWireframeHudChrome || look.highContrast) {
        look.hudOverlayBorderAlpha
    } else {
        0.5f
    }
    return WorldMapTileStatusPillBorder(
        color = statusAccent.copy(alpha = borderAlpha),
        width = look.controlBorderWidth,
    )
}

@Composable
fun WorldMapTileStatusPill(
    status: WorldMapTileStatus,
    zoomLevel: Int,
    modifier: Modifier = Modifier,
) {
    if (status == WorldMapTileStatus.HIDDEN) return
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val isUnavailable = status == WorldMapTileStatus.CDN_UNREACHABLE
    val borderColor = if (isUnavailable) cs.secondary else cs.outlineVariant
    val textColor = if (isUnavailable) cs.secondary else cs.onSurface
    val statusText = if (isUnavailable) {
        stringResource(FeatureWorldToolsR.string.world_map_tile_status_cdn_unreachable)
    } else {
        stringResource(FeatureWorldToolsR.string.world_map_tile_status_live, zoomLevel)
    }
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        containerColor = cs.hudOverlaySurface(look),
        borderColor = borderColor,
        modifier = modifier
            .semantics(mergeDescendants = true) {}
            .linkpointPoliteStatus()
            .testTag("map_tile_status_pill"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier.padding(
                horizontal = LocalLinkpointDensity.current.listSpacing,
                vertical = LocalLinkpointLook.current.densityTokens.microSpacing,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            if (isUnavailable) {
                Icon(
                    imageVector = LinkpointIcons.Status.Warning,
                    contentDescription = null,
                    tint = contentCs.secondary,
                    modifier = Modifier.size(14.dp),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(look.hudStatusIndicatorShape)
                        .background(contentCs.primary),
                )
            }
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = look.monoFontFamily,
                    fontWeight = FontWeight.Medium,
                ),
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Compact translucent overlays rendered inside a [WorldMapTile]:
 * - Top-start pill (`tileSizePx >= 64f`): region name paired with an `ONLINE` or `OFFLINE` status
 *   pill (never claims `FULL` since `MapBlockInfo` does not carry region capacity).
 * - Bottom-start pill (`tileSizePx >= 96f` on online regions): maturity rating and resident count
 *   when present (never fabricates a zero resident count when [block] is null).
 */
@Composable
fun BoxScope.WorldMapTileBadges(
    gx: Int,
    gy: Int,
    tileRegionName: String?,
    isOnline: Boolean,
    resolvedAccess: Int?,
    block: MapBlockInfo?,
    tileSizePx: Float,
    mapPalette: MapCartographicPalette,
) {
    val cleanName = tileRegionName?.trim()?.takeIf { it.isNotEmpty() }
    val ratingKind = MapTiles.ratingKind(resolvedAccess)
    val isNamedOffline = !isOnline && ratingKind == RegionRatingKind.OFFLINE && cleanName != null
    if (!isOnline && !isNamedOffline) return

    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val microSpacing = LocalLinkpointDensity.current.microSpacing
    val scrimColor = resolveMapBadgeScrimColor(mapPalette.overlayScrim, look)

    val fontScale = currentEffectiveFontScale()
    if (
        tileSizePx >= worldMapTileBadgeMinSizePx(WORLD_MAP_TILE_HEADER_MIN_SIZE_PX, fontScale) &&
        cleanName != null
    ) {
        val statusLabel = stringResource(
            if (isOnline) {
                FeatureWorldToolsR.string.world_map_sim_status_online
            } else {
                UiComponentsR.string.world_map_sim_status_offline
            },
        ).uppercase(
            LocalConfiguration.current.locales.get(0)
                ?: LocaleFormatters.defaultLocale(),
        )
        val statusAccent = if (isOnline) cs.primary else cs.error
        val statusPillColors = resolveWorldMapTileStatusPillColors(
            isOnline = isOnline,
            colorScheme = cs,
            look = look,
        )
        val statusPillBorder = resolveWorldMapTileStatusPillBorder(statusAccent = statusAccent, look = look)

        ThemedSurface(
            role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
            shape = look.tileShape,
            containerColor = scrimColor,
            allowTacticalFrame = false,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(microSpacing)
                .testTag("map_tile_badge_${gx}_$gy"),
        ) {
            // Stack name over the status pill: in a Row the name was the only
            // weighted child beside the unweighted pill inside a fixed-112px
            // tile, so it ellipsized at every viewport/font scale (catalog
            // Ahern cluster). Full badge width fits the name; long names
            // still ellipsize by design.
            Column(
                verticalArrangement = Arrangement.spacedBy(microSpacing),
                modifier = Modifier.padding(horizontal = microSpacing, vertical = 2.dp),
            ) {
                Text(
                    text = cleanName,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = mapPalette.overlayInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(microSpacing),
                    modifier = Modifier
                        .background(statusPillColors.fill, look.chipShape)
                        .themedBorder(
                            color = statusPillBorder.color,
                            width = statusPillBorder.width,
                            shape = look.chipShape,
                        )
                        .padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 1.dp)
                        .testTag("map_tile_status_${gx}_$gy"),
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(look.hudStatusIndicatorShape)
                            .background(statusPillColors.indicatorColor),
                    )
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = statusPillColors.contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    if (
        tileSizePx >= worldMapTileBadgeMinSizePx(WORLD_MAP_TILE_METADATA_MIN_SIZE_PX, fontScale) &&
        isOnline
    ) {
        val ratingLabel = when (ratingKind) {
            RegionRatingKind.GENERAL,
            RegionRatingKind.MODERATE,
            RegionRatingKind.ADULT,
            -> localizedRegionRatingLabel(ratingKind)

            else -> null
        }
        val residentLabel = block?.let { MapScreenAccessibility.formatResidentCount(it.agents).asString() }
        val metadataText = listOfNotNull(ratingLabel, residentLabel).joinToString(" · ")
        if (metadataText.isNotEmpty()) {
            ThemedSurface(
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                shape = look.chipShape,
                containerColor = scrimColor,
                allowTacticalFrame = false,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(microSpacing),
            ) {
                Text(
                    text = metadataText,
                    style = MaterialTheme.typography.labelSmall,
                    color = mapPalette.overlayInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(horizontal = microSpacing, vertical = 2.dp)
                        .testTag("map_tile_metadata_${gx}_$gy"),
                )
            }
        }
    }
}

@Composable
fun WorldMapSearchClearButton(
    onClear: () -> Unit,
) {
    ThemedIconButton(
        onClick = onClear,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("map_search_clear_button"),
    ) {
        Icon(
            imageVector = LinkpointIcons.Action.Close,
            contentDescription = stringResource(FeatureWorldToolsR.string.world_map_clear_search_cd),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
