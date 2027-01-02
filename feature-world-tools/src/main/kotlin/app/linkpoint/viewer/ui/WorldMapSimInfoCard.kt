package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.MapItemInfo
import app.linkpoint.core.net.MapItemType
import app.linkpoint.core.tools.ContiguousRoute
import app.linkpoint.core.tools.ExplorationContinentProgress
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.RegionFlagKind
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Aggregated display snapshot for a simulator selected on the World Map. */
data class WorldMapSimInfoSnapshot(
    val regionName: String,
    val gridX: Int,
    val gridY: Int,
    val localX: Float,
    val localY: Float,
    val localZ: Float,
    val regionHandle: Long,
    val isCurrentRegion: Boolean,
    val isOnline: Boolean,
    val access: Int?,
    val maturityKind: RegionRatingKind,
    val residentCount: Int?,
    val waterHeightLabel: String,
    val regionFlags: List<RegionFlagKind>,
    val agentDots: List<MapItemInfo>,
    val mapItems: List<MapItemInfo>,
)

/** Pure formatter/aggregator for World Map sim (region) information. */
object WorldMapSimInfoFormatter {
    fun buildSnapshot(
        selectedTarget: MapTapResult.OnlineRegion?,
        currentRegion: RegionInfo,
        agentLocalX: Float,
        agentLocalY: Float,
        agentLocalZ: Float,
        nearbyCount: Int,
        mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
        mapItemsByRegion: Map<Long, Map<Int, List<MapItemInfo>>>,
        overlayLayers: WorldMapOverlayLayers = WorldMapOverlayLayers.DEFAULT,
    ): WorldMapSimInfoSnapshot {
        val gridX = selectedTarget?.gridX ?: currentRegion.gridX
        val gridY = selectedTarget?.gridY ?: currentRegion.gridY
        val handle = selectedTarget?.regionHandle ?: currentRegion.handle
        val isCurrent = gridX == currentRegion.gridX && gridY == currentRegion.gridY
        val block = mapBlocks[gridX to gridY]
        val isOnline = isCurrent || MapTiles.isBlockOnline(block)

        val currentRegionName = if (isCurrent) currentRegion.name?.takeIf { it.isNotBlank() } else null
        val regionName = selectedTarget?.regionName?.takeIf { it.isNotBlank() }
            ?: block?.name?.takeIf { it.isNotBlank() }
            ?: currentRegionName
            ?: "—"

        val access = block?.access ?: selectedTarget?.access ?: if (isCurrent) currentRegion.access else null
        val maturityKind = MapTiles.ratingKind(access)

        val itemsByType = mapItemsByRegion[handle].orEmpty()
        val agentDots = itemsByType[MapItemType.AGENT_LOCATIONS].orEmpty()
        val agentDotCount = agentDots.sumOf { it.extra.coerceAtLeast(1) }

        val residentCount: Int? = when {
            isCurrent -> maxOf(nearbyCount + 1, block?.agents ?: 0, agentDotCount)
            block != null -> maxOf(block.agents.coerceAtLeast(0), agentDotCount)
            agentDotCount > 0 -> agentDotCount
            else -> null
        }

        val waterHeightMeters: Int? = block?.waterHeight?.takeIf { it > 0 }
            ?: if (isCurrent) currentRegion.waterHeight?.toInt() else null
        val waterHeightLabel = waterHeightMeters?.let { "$it m" } ?: "—"

        val decodedFlags = block?.regionFlags?.let { MapTiles.decodeRegionFlagKinds(it) }.orEmpty()

        val notableItems = ArrayList<MapItemInfo>()
        for (type in listOf(
            MapItemType.TELEHUB,
            MapItemType.INFOHUB,
            MapItemType.LAND_FOR_SALE,
            MapItemType.LAND_FOR_SALE_OLD,
            MapItemType.ADULT_LAND_FOR_SALE,
            MapItemType.PG_EVENT,
            MapItemType.MATURE_EVENT,
            MapItemType.ADULT_EVENT,
            MapItemType.POPULAR,
            MapItemType.CLASSIFIED,
        )) {
            if (overlayLayers.isItemTypeVisible(type)) {
                notableItems += itemsByType[type].orEmpty()
            }
        }

        val localX = selectedTarget?.localX ?: agentLocalX
        val localY = selectedTarget?.localY ?: agentLocalY
        val localZ = agentLocalZ

        return WorldMapSimInfoSnapshot(
            regionName = regionName,
            gridX = gridX,
            gridY = gridY,
            localX = localX,
            localY = localY,
            localZ = localZ,
            regionHandle = handle,
            isCurrentRegion = isCurrent,
            isOnline = isOnline,
            access = access,
            maturityKind = maturityKind,
            residentCount = residentCount,
            waterHeightLabel = waterHeightLabel,
            regionFlags = decodedFlags,
            agentDots = agentDots,
            mapItems = notableItems,
        )
    }

    fun formatSlurl(snapshot: WorldMapSimInfoSnapshot): String = MapTiles.formatSlurl(
        regionName = snapshot.regionName,
        localX = snapshot.localX.toInt(),
        localY = snapshot.localY.toInt(),
        localZ = snapshot.localZ.toInt(),
    )
}

/** Localized region-flag chip label; English resources are byte-identical to core labels. */
@Composable
fun localizedRegionFlagLabel(kind: RegionFlagKind): String = stringResource(
    when (kind) {
        RegionFlagKind.DAMAGE -> FeatureWorldToolsR.string.world_map_sim_flag_damage
        RegionFlagKind.ALLOW_LANDMARK -> FeatureWorldToolsR.string.world_map_sim_flag_allow_landmark
        RegionFlagKind.ALLOW_SET_HOME -> FeatureWorldToolsR.string.world_map_sim_flag_allow_set_home
        RegionFlagKind.FIXED_SUN -> FeatureWorldToolsR.string.world_map_sim_flag_fixed_sun
        RegionFlagKind.NO_COLLISIONS -> FeatureWorldToolsR.string.world_map_sim_flag_no_collisions
        RegionFlagKind.NO_SCRIPTS -> FeatureWorldToolsR.string.world_map_sim_flag_no_scripts
        RegionFlagKind.NO_PHYSICS -> FeatureWorldToolsR.string.world_map_sim_flag_no_physics
        RegionFlagKind.SANDBOX -> FeatureWorldToolsR.string.world_map_sim_flag_sandbox
        RegionFlagKind.NO_FLY -> FeatureWorldToolsR.string.world_map_sim_flag_no_fly
        RegionFlagKind.DIRECT_TP -> FeatureWorldToolsR.string.world_map_sim_flag_direct_tp
        RegionFlagKind.NO_PUSH -> FeatureWorldToolsR.string.world_map_sim_flag_no_push
        RegionFlagKind.VOICE -> FeatureWorldToolsR.string.world_map_sim_flag_voice
    },
)

/** Localized map-item type label; English resources are byte-identical to core labels. */
@Composable
fun localizedMapItemTypeLabel(itemType: Int): String = stringResource(
    when (itemType) {
        MapItemType.TELEHUB -> FeatureWorldToolsR.string.world_map_item_type_telehub
        MapItemType.PG_EVENT -> FeatureWorldToolsR.string.world_map_item_type_general_event
        MapItemType.MATURE_EVENT -> FeatureWorldToolsR.string.world_map_item_type_moderate_event
        MapItemType.ADULT_EVENT -> FeatureWorldToolsR.string.world_map_item_type_adult_event
        MapItemType.POPULAR -> FeatureWorldToolsR.string.world_map_item_type_popular_place
        MapItemType.INFOHUB -> FeatureWorldToolsR.string.world_map_item_type_infohub
        MapItemType.LAND_FOR_SALE_OLD, MapItemType.LAND_FOR_SALE -> FeatureWorldToolsR.string.world_map_item_type_land_for_sale
        MapItemType.ADULT_LAND_FOR_SALE -> FeatureWorldToolsR.string.world_map_item_type_adult_land_for_sale
        MapItemType.AGENT_LOCATIONS -> FeatureWorldToolsR.string.world_map_item_type_residents
        MapItemType.CLASSIFIED -> FeatureWorldToolsR.string.world_map_item_type_classified
        else -> FeatureWorldToolsR.string.world_map_item_type_unknown
    },
)

@Composable
fun WorldMapSimInfoCard(
    snapshot: WorldMapSimInfoSnapshot,
    isBeaconActive: Boolean,
    onTeleport: () -> Unit,
    onToggleBeacon: () -> Unit,
    onCopySlurl: () -> Unit,
    onRefreshInfo: () -> Unit,
    onSelectMapItem: (MapItemInfo) -> Unit,
    modifier: Modifier = Modifier,
    visitCount: Int = 0,
    continentProgress: ExplorationContinentProgress? = null,
    activeRoute: ContiguousRoute? = null,
    isPlanningRoute: Boolean = false,
    suppressExplorationOverlays: Boolean = false,
    onPlanRoute: (() -> Unit)? = null,
    onClearRoute: (() -> Unit)? = null,
    onOpenPassport: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val statusText = when {
        snapshot.isOnline -> stringResource(FeatureWorldToolsR.string.world_map_sim_status_online)
        snapshot.access == 254 -> stringResource(UiComponentsR.string.world_map_sim_status_offline)
        else -> stringResource(UiComponentsR.string.world_map_sim_status_water)
    }
    val statusTone = if (snapshot.isOnline) StatusBadgeTone.POSITIVE else StatusBadgeTone.ERROR

    ThemedSurface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("world_map_sim_info_card"),
        role = ThemedSurfaceRole.CARD,
        shape = look.cardShape,
        containerColor = cs.surfaceContainer,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.padding(LocalLinkpointDensity.current.cardPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                    Text(
                        text = snapshot.regionName,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("sim_info_region_name"),
                    )
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_map_sim_grid_coords, snapshot.gridX, snapshot.gridY) +
                            " · (${snapshot.localX.toInt()}, ${snapshot.localY.toInt()}, ${snapshot.localZ.toInt()})",
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                    )
                }
                ThemedIconButton(
                    onClick = onRefreshInfo,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("sim_info_refresh_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Refresh,
                        contentDescription = stringResource(FeatureWorldToolsR.string.world_map_sim_refresh_info),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            // Status, maturity, resident count, and water height badges
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                ThemedStatusBadge(
                    label = statusText,
                    tone = statusTone,
                    surface = contentCs.surfaceContainer,
                )
                SimInfoBadge(label = localizedRegionRatingLabel(snapshot.maturityKind), containerColor = contentCs.secondaryContainer, contentColor = contentCs.onSecondaryContainer)
                SimInfoBadge(
                    label = snapshot.residentCount?.let { MapScreenAccessibility.formatResidentCount(it).asString() } ?: "—",
                    containerColor = contentCs.surfaceContainerHigh,
                    contentColor = contentCs.onSurfaceVariant,
                )
                SimInfoBadge(
                    label = stringResource(FeatureWorldToolsR.string.world_map_sim_water_height, snapshot.waterHeightLabel),
                    containerColor = contentCs.surfaceContainerHigh,
                    contentColor = contentCs.onSurfaceVariant,
                )
                if (!suppressExplorationOverlays && visitCount > 0) {
                    SimInfoBadge(
                        label = stringResource(FeatureWorldToolsR.string.world_map_sim_visited_count, visitCount),
                        containerColor = contentCs.secondaryContainer,
                        contentColor = contentCs.onSecondaryContainer,
                        modifier = Modifier.testTag("sim_info_visited_badge"),
                    )
                }
            }

            if (!suppressExplorationOverlays && continentProgress != null) {
                ContinentCompletionBar(
                    progress = continentProgress,
                    modifier = Modifier.testTag("sim_info_continent_progress"),
                )
            }

            if (!suppressExplorationOverlays && activeRoute != null && activeRoute.totalCrossings > 0) {
                val crossingsLabel = pluralStringResource(
                    FeatureWorldToolsR.plurals.world_map_route_crossings_count,
                    activeRoute.totalCrossings,
                    activeRoute.totalCrossings,
                )
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.chipShape,
                    containerColor = contentCs.surfaceContainerHigh,
                    contentColor = contentCs.onSurface,
                    borderColor = contentCs.primary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sim_info_active_route_summary"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = look.densityTokens.listSpacing,
                                vertical = look.densityTokens.microSpacing,
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.World.Navigation,
                            contentDescription = null,
                            tint = contentCs.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(
                                FeatureWorldToolsR.string.world_map_route_summary_line,
                                crossingsLabel,
                                activeRoute.estimatedDistanceMeters,
                            ),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Decoded region flags
            if (snapshot.regionFlags.isNotEmpty()) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_map_sim_flags_heading),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = contentCs.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    for (flag in snapshot.regionFlags) {
                        SimInfoBadge(
                            label = localizedRegionFlagLabel(flag),
                            containerColor = contentCs.surfaceContainerHighest,
                            contentColor = contentCs.onSurfaceVariant,
                        )
                    }
                }
            }

            // Map items (Telehubs, Infohubs, Events, Popular/Classifieds)
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_map_sim_items_heading),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = contentCs.onSurfaceVariant,
            )
            if (snapshot.mapItems.isEmpty()) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_map_sim_items_empty),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                    snapshot.mapItems.take(8).forEach { item ->
                        val typeLabel = localizedMapItemTypeLabel(item.itemType)
                        val title = item.name.takeIf { it.isNotBlank() } ?: typeLabel
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .minimumInteractiveComponentSize()
                                .themedAudioClickable(drawBorder = false, role = Role.Button) { onSelectMapItem(item) }
                                .padding(vertical = LocalLinkpointDensity.current.microSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                    color = contentCs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "$typeLabel · (${item.localX.toInt()}, ${item.localY.toInt()})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            // Actions: Plan/Clear Route, Teleport, Passport, Set/Clear Beacon, Copy SLurl
            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = 8.dp,
                verticalSpacing = 8.dp,
            ) {
                if (!suppressExplorationOverlays && (activeRoute != null && onClearRoute != null)) {
                    ThemedButton(
                        onClick = onClearRoute,
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("sim_info_clear_route_button"),
                    ) {
                        Icon(LinkpointIcons.Action.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(look.densityTokens.microSpacing))
                        Text(stringResource(FeatureWorldToolsR.string.world_map_route_clear))
                    }
                } else if (!suppressExplorationOverlays && onPlanRoute != null && !snapshot.isCurrentRegion) {
                    ThemedButton(
                        enabled = snapshot.isOnline && !isPlanningRoute,
                        onClick = onPlanRoute,
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("sim_info_plan_route_button"),
                    ) {
                        Icon(LinkpointIcons.World.Navigation, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(look.densityTokens.microSpacing))
                        Text(
                            stringResource(
                                if (isPlanningRoute) FeatureWorldToolsR.string.world_map_route_planning else FeatureWorldToolsR.string.world_map_route_plan,
                            ),
                        )
                    }
                }
                ThemedButton(
                    enabled = snapshot.isOnline,
                    onClick = onTeleport,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("sim_info_teleport_button"),
                ) {
                    Icon(LinkpointIcons.World.TeleportZap, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.world_map_landmarks_teleport))
                }
                if (!suppressExplorationOverlays && onOpenPassport != null) {
                    ThemedButton(
                        onClick = onOpenPassport,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("sim_info_passport_button"),
                    ) {
                        Icon(LinkpointIcons.World.TravelExplore, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(look.densityTokens.microSpacing))
                        Text(stringResource(FeatureWorldToolsR.string.world_map_passport_button))
                    }
                }
                ThemedButton(
                    onClick = onToggleBeacon,
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("sim_info_beacon_button"),
                ) {
                    Icon(LinkpointIcons.World.LocationPlace, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(
                        stringResource(
                            if (isBeaconActive) FeatureWorldToolsR.string.world_map_sim_clear_beacon else FeatureWorldToolsR.string.world_map_sim_set_beacon,
                        ),
                    )
                }
                ThemedButton(
                    onClick = onCopySlurl,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("sim_info_copy_slurl_button"),
                ) {
                    Icon(LinkpointIcons.Action.Copy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.world_map_sim_copy_slurl))
                }
            }
        }
    }
}

@Composable
private fun SimInfoBadge(
    label: String,
    containerColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    val look = LocalLinkpointLook.current
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        modifier = modifier,
        shape = look.chipShape,
        containerColor = containerColor,
        contentColor = contentColor,
        useDefaultBorder = false,
        allowBorderlessInBrutalist = false,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
