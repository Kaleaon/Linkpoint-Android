package app.linkpoint.viewer.ui

import android.content.ClipData
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.MapItemInfo
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.tools.ContiguousRoute
import app.linkpoint.core.tools.ExplorationContinents
import app.linkpoint.core.tools.ExplorationProgressSummary
import app.linkpoint.core.tools.LandmarkAssetParser
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.VisitedRegionRecord
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun MapInspectorTabsSection(
    host: ViewerHost,
    context: android.content.Context,
    uiState: MapUiState,
    isConnected: Boolean,
    disconnectedMsg: String,
    r: RegionInfo,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    mapBlocksFetchedAtMs: Long,
    mapItems: Map<Long, Map<Int, List<MapItemInfo>>>,
    activeBeacon: WorldBeacon?,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    clipboard: androidx.compose.ui.platform.Clipboard,
    onDestinationChange: (String) -> Unit,
    minTileSizePx: Float,
    onWorldZoomLevelChange: (Int) -> Unit,
    activeInspectorTab: String,
    onActiveInspectorTabChange: (String) -> Unit,
    landmarkUnresolvedMsg: String,
    landmarkReadOnlyMsg: String,
    displayLandmarks: List<ResolvedLandmark>,
    syncSelectedCoords: (Float, Float, Float) -> Unit,
    activeMapItemTypes: List<Int>,
    sel: MapTapResult.OnlineRegion?,
    visitedRegions: Map<Pair<Int, Int>, VisitedRegionRecord> = emptyMap(),
    explorationSummary: ExplorationProgressSummary = ExplorationContinents.summarize(emptyMap()),
    activeRoute: ContiguousRoute? = null,
    suppressExplorationOverlays: Boolean = false,
    onPlanRoute: ((WorldMapSimInfoSnapshot) -> Unit)? = null,
    onClearRoute: (() -> Unit)? = null,
    onOpenPassport: (() -> Unit)? = null,
) {
    with(uiState) {
        // Inspector Tabs: Sim Info | Landmarks
        val simInfoTabLabel = stringResource(FeatureWorldToolsR.string.world_map_tab_sim_info)
        val landmarksTabLabel = "${stringResource(FeatureWorldToolsR.string.world_map_tab_landmarks)} (${displayLandmarks.size})"
        val inspectorTabEntries = remember(simInfoTabLabel, landmarksTabLabel) {
            listOf(
                SubViewEntry(id = "sim_info", label = simInfoTabLabel),
                SubViewEntry(id = "landmarks", label = landmarksTabLabel),
            )
        }
        ThemedSegmentedSubViewBar(
            entries = inspectorTabEntries,
            selectedId = activeInspectorTab,
            onSelect = { id ->
                onActiveInspectorTabChange(id)
                if (id == "landmarks") {
                    host.session.loadPlacesFolders()
                    host.session.resolveLandmarksForMap()
                }
            },
            compact = true,
            hideOnLcars = false,
            testTagProvider = { entry -> "map_inspector_tab_${entry.id}" },
        )

        if (activeInspectorTab == "sim_info") {
            WorldMapSimInfoSection(
                selectedTarget = sel,
                region = r,
                agentPositionFlow = host.session.agentPosition,
                nearbyFlow = host.visibleNearby,
                mapBlocks = mapBlocks,
                mapItems = mapItems,
                overlayLayers = overlayLayers,
                activeBeacon = activeBeacon,
                mapDestinationBeacon = mapDestinationBeacon,
                visitedRegions = visitedRegions,
                continentProgressForRegion = { gx, gy ->
                    ExplorationContinents.continentFor(gx, gy)?.let { explorationSummary.progressFor(it) }
                },
                activeRoute = activeRoute,
                isPlanningRoute = isPlanningRoute,
                suppressExplorationOverlays = suppressExplorationOverlays,
                onPlanRoute = onPlanRoute,
                onClearRoute = onClearRoute,
                onOpenPassport = onOpenPassport,
                onTeleport = { simInfoSnapshot ->
                    val label = "${simInfoSnapshot.regionName} (${simInfoSnapshot.localX.toInt()}, ${simInfoSnapshot.localY.toInt()}, ${simInfoSnapshot.localZ.toInt()})"
                    if (runConnectedSessionAction(
                            session = host.session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                        ) {
                            host.session.teleportByRegionHandle(
                                regionHandle = simInfoSnapshot.regionHandle,
                                x = simInfoSnapshot.localX,
                                y = simInfoSnapshot.localY,
                                z = simInfoSnapshot.localZ,
                                destinationLabel = label,
                            )
                        }
                    ) {
                        scope.launch { snack.showSnackbar(context.getString(FeatureWorldToolsR.string.world_map_teleporting_to, label)) }
                    }
                },
                onToggleBeacon = { simInfoSnapshot, isBeaconHere ->
                    if (isBeaconHere) {
                        host.setActiveBeacon(null)
                        mapDestinationBeacon = null
                        scope.launch { snack.showSnackbar(context.getString(FeatureWorldToolsR.string.world_map_beacon_cleared)) }
                    } else {
                        val targetPin = MapTapResult.OnlineRegion(
                            gridX = simInfoSnapshot.gridX,
                            gridY = simInfoSnapshot.gridY,
                            localX = simInfoSnapshot.localX,
                            localY = simInfoSnapshot.localY,
                            regionName = simInfoSnapshot.regionName,
                            access = simInfoSnapshot.access,
                            regionHandle = simInfoSnapshot.regionHandle,
                        )
                        mapDestinationBeacon = targetPin
                        selectedTarget = targetPin
                        syncSelectedCoords(simInfoSnapshot.localX, simInfoSnapshot.localY, simInfoSnapshot.localZ)
                        if (simInfoSnapshot.isCurrentRegion) {
                            host.setActiveBeacon(
                                WorldBeacon(
                                    label = simInfoSnapshot.regionName,
                                    position = Vec3(
                                        simInfoSnapshot.localX,
                                        simInfoSnapshot.localY,
                                        simInfoSnapshot.localZ,
                                    ),
                                ),
                            )
                        }
                        scope.launch {
                            snack.showSnackbar(context.getString(FeatureWorldToolsR.string.world_map_beacon_set_at, simInfoSnapshot.regionName, simInfoSnapshot.localX.toInt(), simInfoSnapshot.localY.toInt()))
                        }
                    }
                },
                onCopySlurl = { simInfoSnapshot ->
                    val slurl = WorldMapSimInfoFormatter.formatSlurl(simInfoSnapshot)
                    scope.launch {
                        clipboard.setClipEntry(
                            ClipData.newPlainText("SLurl", slurl).toClipEntry(),
                        )
                        snack.showSnackbar(context.getString(FeatureWorldToolsR.string.world_map_copied_slurl, slurl))
                    }
                },
                onRefreshInfo = { simInfoSnapshot ->
                    val _ = host.session.requestMapBlocksForViewport(
                        minX = simInfoSnapshot.gridX,
                        maxX = simInfoSnapshot.gridX,
                        minY = simInfoSnapshot.gridY,
                        maxY = simInfoSnapshot.gridY,
                        centerX = simInfoSnapshot.gridX + 0.5f,
                        centerY = simInfoSnapshot.gridY + 0.5f,
                        forceRefresh = true,
                    )
                    if (activeMapItemTypes.isNotEmpty()) {
                        val _ = host.session.requestRegionMapItems(
                            regionHandle = simInfoSnapshot.regionHandle,
                            itemTypes = activeMapItemTypes,
                            forceRefresh = true,
                        )
                    }
                },
                onSelectMapItem = { simInfoSnapshot, item ->
                    val hit = MapTapResult.OnlineRegion(
                        gridX = item.gridX,
                        gridY = item.gridY,
                        localX = item.localX,
                        localY = item.localY,
                        regionName = simInfoSnapshot.regionName,
                        access = simInfoSnapshot.access,
                        regionHandle = item.regionHandle,
                    )
                    selectedTarget = hit
                    syncSelectedCoords(hit.localX, hit.localY, simInfoSnapshot.localZ)
                    onDestinationChange("${hit.regionName}/${hit.localX.toInt()}/${hit.localY.toInt()}/${simInfoSnapshot.localZ.toInt()}")
                },
            )
        } else {
            WorldMapLandmarksPanel(
                landmarks = displayLandmarks,
                mapBlocks = mapBlocks,
                mapBlocksFetchedAtMs = mapBlocksFetchedAtMs,
                onLocateLandmark = { lm: ResolvedLandmark ->
                    val gx = lm.gridX ?: return@WorldMapLandmarksPanel
                    val gy = lm.gridY ?: return@WorldMapLandmarksPanel
                    val blk = mapBlocks[gx to gy]
                    val regionName = lm.regionName?.takeIf { it.isNotBlank() }
                        ?: blk?.name?.takeIf { it.isNotBlank() }
                        ?: context.getString(FeatureWorldToolsR.string.world_map_region_coords_fallback, gx, gy)
                    val handle = lm.regionHandle ?: MapTiles.regionHandle(gx, gy)
                    onWorldZoomLevelChange(1)
                    viewport = viewport.copy(
                        centerGridX = (gx + lm.localX / 256f).coerceIn(0f, 65535f),
                        centerGridY = (gy + lm.localY / 256f).coerceIn(0f, 65535f),
                        tileSizePx = maxOf(viewport.tileSizePx, minTileSizePx),
                    )
                    selectedTarget = MapTapResult.OnlineRegion(
                        gridX = gx,
                        gridY = gy,
                        localX = lm.localX,
                        localY = lm.localY,
                        regionName = regionName,
                        access = blk?.access,
                        regionHandle = handle,
                    )
                    syncSelectedCoords(lm.localX, lm.localY, lm.localZ)
                    onDestinationChange("$regionName/${lm.localX.toInt()}/${lm.localY.toInt()}/${lm.localZ.toInt()}")
                    val _ = host.session.requestMapBlocksForViewport(gx, gx, gy, gy, gx + 0.5f, gy + 0.5f)
                    if (activeMapItemTypes.isNotEmpty()) {
                        val _ = host.session.requestRegionMapItems(
                            regionHandle = handle,
                            itemTypes = activeMapItemTypes,
                        )
                    }
                    onActiveInspectorTabChange("sim_info")
                },
                onTeleportLandmark = { lm: ResolvedLandmark ->
                    when {
                        lm.assetId != null -> {
                            if (runConnectedSessionAction(
                                    session = host.session,
                                    disconnectedMessage = disconnectedMsg,
                                    onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                                ) {
                                    host.session.teleportToLandmark(lm.assetId!!, lm.name)
                                }
                            ) {
                                scope.launch { snack.showSnackbar(context.getString(FeatureWorldToolsR.string.world_map_teleporting_to, lm.name)) }
                            }
                        }

                        lm.regionHandle != null -> {
                            if (runConnectedSessionAction(
                                    session = host.session,
                                    disconnectedMessage = disconnectedMsg,
                                    onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                                ) {
                                    host.session.teleportByRegionHandle(
                                        regionHandle = lm.regionHandle!!,
                                        x = lm.localX,
                                        y = lm.localY,
                                        z = lm.localZ,
                                        destinationLabel = lm.name,
                                    )
                                }
                            ) {
                                scope.launch { snack.showSnackbar(context.getString(FeatureWorldToolsR.string.world_map_teleporting_to, lm.name)) }
                            }
                        }
                    }
                },
                onRefreshLandmarks = {
                    host.session.loadPlacesFolders()
                    host.session.resolveLandmarksForMap(forceRefresh = true)
                },
                canMutateLandmark = { lm: ResolvedLandmark ->
                    val currentInventory = host.session.inventory.value
                    val item = currentInventory.findLandmarkItem(lm.itemId)
                    isConnected && !landmarkDialogs.isMutatingLandmark && item != null &&
                        PlacesUiLogic.canMutateLandmark(item, currentInventory)
                },
                onShareSlurl = { lm: ResolvedLandmark ->
                    val invItem = host.session.inventory.value.findLandmarkItem(lm.itemId)
                    val blockRegion = if (lm.gridX != null && lm.gridY != null) {
                        mapBlocks[lm.gridX to lm.gridY]?.name?.takeIf { it.isNotBlank() }
                    } else {
                        null
                    }
                    val enriched = if (lm.regionName.isNullOrBlank() && blockRegion != null) {
                        lm.copy(regionName = blockRegion)
                    } else {
                        lm
                    }
                    val immediate = PlacesUiLogic.formatLandmarkSlurl(enriched, fallbackItem = null)
                    if (immediate != null) {
                        landmarkDialogs.qrLocationToShare = immediate
                    } else {
                        scope.launch {
                            val assetData = lm.assetId?.let { id ->
                                try {
                                    host.session.fetchLandmarkAsset(id)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    null
                                }
                            }
                            val assetRegion = assetData?.let { data ->
                                val fromBlock = if (data.gridX != null && data.gridY != null) {
                                    mapBlocks[data.gridX to data.gridY]?.name?.takeIf { it.isNotBlank() }
                                } else {
                                    null
                                }
                                fromBlock
                                    ?: r.takeIf { it.handle == data.regionHandle }?.name?.takeIf { it.isNotBlank() }
                                    ?: LandmarkAssetParser.parseLocationHint(lm.name, lm.description)?.regionName
                            }
                            val resolvedPair = if (assetData != null && assetRegion != null) {
                                val sx = assetData.localX.toInt()
                                val sy = assetData.localY.toInt()
                                val sz = assetData.localZ.toInt()
                                PairingPayloadCodec.encodeSlurl(assetRegion, sx, sy, sz)?.let { slurl ->
                                    "$assetRegion ($sx, $sy, $sz)" to slurl
                                }
                            } else {
                                PlacesUiLogic.formatLandmarkSlurl(enriched, fallbackItem = invItem)
                            }
                            if (resolvedPair != null) {
                                landmarkDialogs.qrLocationToShare = resolvedPair
                            } else {
                                snack.showSnackbar(landmarkUnresolvedMsg)
                            }
                        }
                    }
                },
                onEditLandmark = { lm: ResolvedLandmark ->
                    val currentInventory = host.session.inventory.value
                    val item = currentInventory.findLandmarkItem(lm.itemId)
                    if (item == null || !PlacesUiLogic.canMutateLandmark(item, currentInventory)) {
                        scope.launch { snack.showSnackbar(landmarkReadOnlyMsg) }
                    } else {
                        landmarkDialogs.landmarkToEdit = item to PlacesUiLogic.resolveEditableLandmarkTarget(item, currentInventory)
                    }
                },
                onDeleteLandmark = { lm: ResolvedLandmark ->
                    val currentInventory = host.session.inventory.value
                    val item = currentInventory.findLandmarkItem(lm.itemId)
                    if (item == null || !PlacesUiLogic.canMutateLandmark(item, currentInventory)) {
                        scope.launch { snack.showSnackbar(landmarkReadOnlyMsg) }
                    } else {
                        landmarkDialogs.landmarkToDelete = item to PlacesUiLogic.resolveEditableLandmarkTarget(item, currentInventory)
                    }
                },
            )
        }
    }
}
