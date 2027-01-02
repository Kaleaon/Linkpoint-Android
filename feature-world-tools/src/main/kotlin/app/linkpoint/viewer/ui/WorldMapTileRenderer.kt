package app.linkpoint.viewer.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.data.MapTileLoader
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.mapCartographicPalette
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.themedEnabledState
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Immutable
data class WorldMapTileSpec(
    val gx: Int,
    val gy: Int,
    val topLeftX: Int,
    val topLeftY: Int,
    val isCurrent: Boolean,
    val block: MapBlockInfo?,
    val isOnline: Boolean,
    val tileUrl: String?,
    val tileRegionName: String?,
    val resolvedAccess: Int?,
)

@Composable
fun WorldMapTileLayer(
    viewport: WorldMapViewport,
    canvasSize: IntSize,
    region: RegionInfo,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    mapServerUrl: String?,
    localTerrainTile: ImageBitmap?,
    onSelectTile: (MapTapResult) -> Unit,
    doubleTapTeleportEnabled: Boolean = false,
    onDoubleTapTile: (MapTapResult) -> Unit = {},
    mapTileLoader: MapTileLoader? = null,
    worldZoomLevel: Int = 1,
    tileSpan: Int = 1,
    displayTileSizePx: Float = viewport.tileSizePx,
    maxHalfSpan: Int = WorldMapViewport.MAX_RENDER_HALF_SPAN,
    showRegionLabels: Boolean = true,
    onComposed: (() -> Unit)? = null,
    tileSlot: (@Composable (WorldMapTileSpec) -> Unit)? = null,
    onTileLoadStateChange: ((String, MapTileLoadState, Boolean) -> Unit)? = null,
    onTileDisposed: ((String) -> Unit)? = null,
) {
    onComposed?.invoke()
    val cw = canvasSize.width.toFloat().coerceAtLeast(1f)
    val ch = canvasSize.height.toFloat().coerceAtLeast(1f)
    val safeTileSpan = tileSpan.coerceAtLeast(1)
    val safeMaxHalfSpan = maxHalfSpan.coerceAtLeast(1)
    val renderBounds = remember(viewport, cw, ch, safeTileSpan, safeMaxHalfSpan) {
        val visible = viewport.visibleGridBounds(widthPx = cw, heightPx = ch, paddingTiles = safeTileSpan)
        viewport.renderGridBounds(visible, maxHalfSpan = safeMaxHalfSpan * safeTileSpan)
    }
    val alignedStartX = (renderBounds.minX / safeTileSpan) * safeTileSpan
    val alignedEndX = (renderBounds.maxX / safeTileSpan) * safeTileSpan
    val alignedStartY = (renderBounds.minY / safeTileSpan) * safeTileSpan
    val alignedEndY = (renderBounds.maxY / safeTileSpan) * safeTileSpan

    if (tileSlot != null) {
        var gy = alignedStartY
        while (gy <= alignedEndY) {
            var gx = alignedStartX
            while (gx <= alignedEndX) {
                key(gx, gy) {
                    val topLeft = viewport.gridToScreen(gx.toFloat(), (gy + safeTileSpan).toFloat(), cw, ch)
                    val isCurrent = region.gridX in gx until (gx + safeTileSpan) &&
                        region.gridY in gy until (gy + safeTileSpan)
                    val block = if (safeTileSpan == 1) {
                        mapBlocks[gx to gy]
                    } else {
                        mapBlocks.values.firstOrNull {
                            it.x in gx until (gx + safeTileSpan) &&
                                it.y in gy until (gy + safeTileSpan) &&
                                MapTiles.isBlockOnline(it)
                        }
                    }
                    val isOnline = isCurrent || MapTiles.isBlockOnline(block)
                    val tileUrl = if (isOnline || worldZoomLevel > 1) {
                        MapTiles.tileUrl(gx, gy, mapServerUrl, zoomLevel = worldZoomLevel)
                    } else {
                        null
                    }
                    val tileRegionName = block?.name?.takeIf { it.isNotBlank() }
                        ?: if (isCurrent) region.name?.takeIf { it.isNotBlank() } else null
                    val resolvedAccess = block?.access ?: if (isCurrent) region.access else null
                    tileSlot(
                        WorldMapTileSpec(
                            gx = gx,
                            gy = gy,
                            topLeftX = topLeft.x.roundToInt(),
                            topLeftY = topLeft.y.roundToInt(),
                            isCurrent = isCurrent,
                            block = block,
                            isOnline = isOnline,
                            tileUrl = tileUrl,
                            tileRegionName = tileRegionName,
                            resolvedAccess = resolvedAccess,
                        ),
                    )
                }
                gx += safeTileSpan
            }
            gy += safeTileSpan
        }
        return
    }

    val density = LocalDensity.current
    val minTileSizePx = WorldMapViewport.minTileSizePxForDensity(density.density)
    val tileDp = with(density) { displayTileSizePx.coerceAtLeast(minTileSizePx).toDp() }
    val mapGridDescription =
        MapScreenAccessibility.localizedMapGridDescription(region.name, region.gridX, region.gridY)

    // mapGridSummarySemantics keeps TalkBack concise instead of clearing descendant tile semantics
    PhysicalCanvasOverlayBox(
        modifier = Modifier
            .fillMaxSize()
            .mapGridSummarySemantics(mapGridDescription),
    ) {
        var gy = alignedStartY
        while (gy <= alignedEndY) {
            var gx = alignedStartX
            while (gx <= alignedEndX) {
                key(gx, gy) {
                    val topLeft = viewport.gridToScreen(gx.toFloat(), (gy + safeTileSpan).toFloat(), cw, ch)
                    val isCurrent = region.gridX in gx until (gx + safeTileSpan) &&
                        region.gridY in gy until (gy + safeTileSpan)
                    val block = if (safeTileSpan == 1) {
                        mapBlocks[gx to gy]
                    } else {
                        mapBlocks.values.firstOrNull {
                            it.x in gx until (gx + safeTileSpan) &&
                                it.y in gy until (gy + safeTileSpan) &&
                                MapTiles.isBlockOnline(it)
                        }
                    }
                    val isOnline = isCurrent || MapTiles.isBlockOnline(block)
                    val tileUrl = if (isOnline || worldZoomLevel > 1) {
                        MapTiles.tileUrl(gx, gy, mapServerUrl, zoomLevel = worldZoomLevel)
                    } else {
                        null
                    }
                    val tileRegionName = block?.name?.takeIf { it.isNotBlank() }
                        ?: if (isCurrent) region.name?.takeIf { it.isNotBlank() } else null
                    val resolvedAccess = block?.access ?: if (isCurrent) region.access else null
                    WorldMapTile(
                        spec = WorldMapTileSpec(
                            gx = gx,
                            gy = gy,
                            topLeftX = topLeft.x.roundToInt(),
                            topLeftY = topLeft.y.roundToInt(),
                            isCurrent = isCurrent,
                            block = block,
                            isOnline = isOnline,
                            tileUrl = tileUrl,
                            tileRegionName = tileRegionName,
                            resolvedAccess = resolvedAccess,
                        ),
                        tileDp = tileDp,
                        tileSizePx = displayTileSizePx,
                        regionHandle = region.handle,
                        regionGridX = region.gridX,
                        regionGridY = region.gridY,
                        worldZoomLevel = worldZoomLevel,
                        tileSpan = safeTileSpan,
                        localTerrainTile = if (isCurrent) localTerrainTile else null,
                        mapTileLoader = mapTileLoader,
                        showRegionLabels = showRegionLabels,
                        onSelectTile = onSelectTile,
                        doubleTapTeleportEnabled = doubleTapTeleportEnabled,
                        onDoubleTapTile = onDoubleTapTile,
                        onTileLoadStateChange = onTileLoadStateChange,
                        onTileDisposed = onTileDisposed,
                    )
                }
                gx += safeTileSpan
            }
            gy += safeTileSpan
        }
    }
}

fun resolveWorldMapTileBorderWidth(
    look: ResolvedLook,
    isCurrent: Boolean,
): Dp = when {
    isCurrent -> look.emphasisBorderWidth(2.dp)
    look.usesWireframeHudChrome -> look.controlBorderWidth
    else -> 0.5.dp
}

@Composable
fun WorldMapTile(
    spec: WorldMapTileSpec,
    tileDp: Dp,
    tileSizePx: Float,
    regionHandle: Long,
    regionGridX: Int,
    regionGridY: Int,
    worldZoomLevel: Int,
    tileSpan: Int,
    localTerrainTile: ImageBitmap?,
    onSelectTile: (MapTapResult) -> Unit,
    doubleTapTeleportEnabled: Boolean = false,
    onDoubleTapTile: (MapTapResult) -> Unit = {},
    mapTileLoader: MapTileLoader? = null,
    showRegionLabels: Boolean = true,
    onTileLoadStateChange: ((String, MapTileLoadState, Boolean) -> Unit)? = null,
    onTileDisposed: ((String) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val highContrast = LocalHighContrastEnabled.current
    val mapPalette = remember(lp, highContrast) { lp.mapCartographicPalette(highContrast = highContrast) }
    val gx = spec.gx
    val gy = spec.gy
    val isCurrent = spec.isCurrent
    val block = spec.block
    val isOnline = spec.isOnline
    val tileUrl = spec.tileUrl
    val tileRegionName = spec.tileRegionName
    val resolvedAccess = spec.resolvedAccess
    val tileDescription = MapScreenAccessibility.localizedTileContentDescription(
        regionName = tileRegionName,
        gridX = gx,
        gridY = gy,
        isCurrent = isCurrent,
        isOnline = isOnline,
        resolvedAccess = resolvedAccess,
        residentCount = block?.agents,
    )
    val isNamedOfflineRegion = !isOnline && resolvedAccess == 254 && !tileRegionName.isNullOrBlank()
    val targetGx = block?.x ?: if (isCurrent) regionGridX else gx
    val targetGy = block?.y ?: if (isCurrent) regionGridY else gy
    val fallbackTileRegionName = stringResource(FeatureWorldToolsR.string.world_map_region_coords_fallback, targetGx, targetGy)
    val resolveTileTapResult: (Float, Float) -> MapTapResult = { localX, localY ->
        if (isOnline) {
            val resolvedName = tileRegionName ?: fallbackTileRegionName
            MapTapResult.OnlineRegion(
                gridX = targetGx,
                gridY = targetGy,
                localX = localX,
                localY = localY,
                regionName = resolvedName,
                access = resolvedAccess,
                regionHandle = MapScreenAccessibility.regionHandleForGrid(targetGx, targetGy),
            )
        } else {
            MapTapResult.OfflineWater(gx, gy)
        }
    }
    val selectTileCoords: (Float, Float) -> Unit = { localX, localY ->
        onSelectTile(resolveTileTapResult(localX, localY))
    }

    val currentPerformUiAudio by rememberUpdatedState(LocalUiAudioFeedback.current)
    val currentOnSelectTile by rememberUpdatedState(onSelectTile)
    val currentOnDoubleTapTile by rememberUpdatedState(onDoubleTapTile)
    val tileSelectActionLabel = stringResource(FeatureWorldToolsR.string.world_map_select_region_center_teleport_action)
    val keyboardActivation = remember(gx, gy, isOnline) { MapTileKeyboardActivation() }

    Box(
        modifier = Modifier
            .absoluteOffset { IntOffset(spec.topLeftX, spec.topLeftY) }
            .size(tileDp)
            .themedBorder(
                color = resolveWorldMapTileBorderColor(
                    look = look,
                    colorScheme = cs,
                    isCurrent = isCurrent,
                ),
                width = resolveWorldMapTileBorderWidth(look = look, isCurrent = isCurrent),
                shape = RectangleShape,
                allowOnTonal = true,
            )
            .pointerInput(gx, gy, isOnline, block, regionHandle, tileSpan, doubleTapTeleportEnabled) {
                detectTapGestures(
                    onDoubleTap = if (doubleTapTeleportEnabled) {
                        { offset ->
                            val (localX, localY) = MapScreenAccessibility.tileTapToLocalCoords(
                                tapX = offset.x,
                                tapY = offset.y,
                                tileWidth = size.width.toFloat(),
                                tileHeight = size.height.toFloat(),
                            )
                            currentPerformUiAudio(UiInteractionSound.BUTTON_TAP)
                            currentOnDoubleTapTile(resolveTileTapResult(localX, localY))
                        }
                    } else {
                        null
                    },
                    onTap = { offset ->
                        val (localX, localY) = MapScreenAccessibility.tileTapToLocalCoords(
                            tapX = offset.x,
                            tapY = offset.y,
                            tileWidth = size.width.toFloat(),
                            tileHeight = size.height.toFloat(),
                        )
                        currentPerformUiAudio(UiInteractionSound.BUTTON_TAP)
                        currentOnSelectTile(resolveTileTapResult(localX, localY))
                    },
                )
            }
            .themedEnabledState(isOnline)
            .onFocusChanged { focusState ->
                if (!focusState.isFocused) keyboardActivation.reset()
            }
            .onKeyEvent { event ->
                keyboardActivation.handle(event, enabled = isOnline) {
                    currentPerformUiAudio(UiInteractionSound.BUTTON_TAP)
                    selectTileCoords(128f, 128f)
                }
            }
            .linkpointFocusable(shape = RectangleShape, enabled = isOnline)
            .semantics(mergeDescendants = true) {
                contentDescription = tileDescription
                role = Role.Button
                if (isOnline) {
                    onClick(label = tileSelectActionLabel) {
                        currentPerformUiAudio(UiInteractionSound.BUTTON_TAP)
                        selectTileCoords(128f, 128f)
                        true
                    }
                } else {
                    disabled()
                }
            }
            .testTag("map_tile_${gx}_$gy"),
    ) {
        if (isOnline || (worldZoomLevel > 1 && tileUrl != null)) {
            when {
                tileUrl != null && mapTileLoader != null -> {
                    if (onTileDisposed != null) {
                        DisposableEffect(tileUrl, onTileDisposed) {
                            onDispose { onTileDisposed(tileUrl) }
                        }
                    }
                    MapTileImage(
                        tileUrl = tileUrl,
                        mapTileLoader = mapTileLoader,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                        onLoadStateChange = onTileLoadStateChange?.let { callback ->
                            { state -> callback(tileUrl, state, isOnline) }
                        },
                        fallback = {
                            if (isCurrent && localTerrainTile != null) {
                                Image(
                                    bitmap = localTerrainTile,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(cs.surfaceContainerHigh),
                                )
                            }
                        },
                    )
                }

                isCurrent && localTerrainTile != null -> {
                    Image(
                        bitmap = localTerrainTile,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                else -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(cs.surfaceContainerHigh),
                    )
                }
            }
        } else if (isNamedOfflineRegion) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(cs.surfaceContainerLow),
            )
        } else if (showRegionLabels && tileSizePx >= 96f && (gx + gy) % 2 == 0) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_map_offline_water),
                style = MaterialTheme.typography.labelSmall,
                color = mapPalette.waterChromeAccent,
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(mapPalette.water)
                    .padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 1.dp),
            )
        }
        if (showRegionLabels) {
            WorldMapTileBadges(
                gx = gx,
                gy = gy,
                tileRegionName = tileRegionName,
                isOnline = isOnline,
                resolvedAccess = resolvedAccess,
                block = block,
                tileSizePx = tileSizePx,
                mapPalette = mapPalette,
            )
        }
    }
}
