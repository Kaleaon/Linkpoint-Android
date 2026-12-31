package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TrackedFriendLocation
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.MapItemInfo
import app.linkpoint.core.net.MapItemType
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MAP_LABEL_SCRIM_ALPHA
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.mapCartographicPalette
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedViewportOverlay
import app.linkpoint.viewer.ui.components.drawPipBoyMapScopeOverlay
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun WorldMapLiveOverlay(
    viewport: WorldMapViewport,
    canvasSize: IntSize,
    region: RegionInfo,
    trackedFriend: TrackedFriendLocation?,
    agentPositionFlow: StateFlow<Vec3?>,
    nearbyFlow: StateFlow<List<NearbyAvatar>>,
    mapItems: Map<Long, Map<Int, List<MapItemInfo>>> = emptyMap(),
    displayTileSizePx: Float = viewport.tileSizePx,
    overlayLayers: WorldMapOverlayLayers = WorldMapOverlayLayers.DEFAULT,
    photoMemoryPins: List<WorldMapPhotoMemoryPin> = emptyList(),
    onSelectPhotoMemoryPin: (WorldMapPhotoMemoryPin) -> Unit = {},
    onComposed: (() -> Unit)? = null,
    overlayContent: @Composable (
        agentPosState: State<Vec3?>,
        nearbyState: State<List<NearbyAvatar>>,
    ) -> Unit = { agentPosState, nearbyState ->
        WorldMapLiveOverlayContent(
            viewport = viewport,
            canvasSize = canvasSize,
            region = region,
            trackedFriend = trackedFriend,
            agentPosState = agentPosState,
            nearbyState = nearbyState,
            mapItems = mapItems,
            displayTileSizePx = displayTileSizePx,
            overlayLayers = overlayLayers,
            photoMemoryPins = photoMemoryPins,
            onSelectPhotoMemoryPin = onSelectPhotoMemoryPin,
        )
    },
) {
    onComposed?.invoke()
    val agentPosState = agentPositionFlow.collectAsStateWithLifecycle()
    val nearbyState = nearbyFlow.collectAsStateWithLifecycle()
    overlayContent(agentPosState, nearbyState)
}

@Composable
fun WorldMapLiveOverlayContent(
    viewport: WorldMapViewport,
    canvasSize: IntSize,
    region: RegionInfo,
    trackedFriend: TrackedFriendLocation?,
    agentPosState: State<Vec3?>,
    nearbyState: State<List<NearbyAvatar>>,
    mapItems: Map<Long, Map<Int, List<MapItemInfo>>>,
    displayTileSizePx: Float,
    overlayLayers: WorldMapOverlayLayers = WorldMapOverlayLayers.DEFAULT,
    photoMemoryPins: List<WorldMapPhotoMemoryPin> = emptyList(),
    onSelectPhotoMemoryPin: (WorldMapPhotoMemoryPin) -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val isPipBoy = LocalLinkpointLayout.current.navChrome == NavChrome.PIP_BOY
    val highContrast = LocalHighContrastEnabled.current
    val mapPalette = remember(lp, highContrast) { lp.mapCartographicPalette(highContrast = highContrast) }
    val pipBoyTokens = remember(cs, lp, highContrast) {
        resolvePipBoyRuntimeContrastTokens(
            colorScheme = cs,
            isLight = lp.isLight,
            trackOutline = lp.trackOutline,
            highContrast = highContrast,
        )
    }
    val pinPalette = rememberWorldMapPinPalette()
    val reticleHalo = pinPalette.halo
    val reticleInk = cs.primary
    val friendBeaconInk = cs.tertiary

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .testTag("map_center_reticle"),
    ) {
        val cw = size.width
        val ch = size.height

        drawPipBoyMapScopeOverlay(
            isPipBoy = isPipBoy,
            primary = pipBoyTokens.scopeCardinalTick,
            reticleStroke = pipBoyTokens.scopeMinorTick,
            crosshairColor = pipBoyTokens.scopeCrosshair,
            haloColor = pipBoyTokens.scopeHalo,
        )

        // Nearby avatars rendered as green circles on the current region
        if (overlayLayers.showPeople) {
            for (a in nearbyState.value) {
                val ax = region.gridX + (a.x / 256f).coerceIn(0f, 1f)
                val ay = region.gridY + (a.y / 256f).coerceIn(0f, 1f)
                val pt = viewport.gridToScreen(ax, ay, cw, ch)
                drawWorldMapPin(
                    center = pt,
                    shape = WorldMapPinShape.CIRCLE,
                    fillColor = pinPalette.people,
                    haloColor = reticleHalo,
                    radius = 3.8f,
                )
            }
        }

        // Remote region agent dots, infohubs/telehubs, land-for-sale, and rated event markers from MapItemReply
        for ((_, itemsByType) in mapItems) {
            if (overlayLayers.showPeople) {
                val remoteAgents = itemsByType[MapItemType.AGENT_LOCATIONS].orEmpty()
                for (item in remoteAgents) {
                    if (item.gridX == region.gridX && item.gridY == region.gridY) continue
                    val pt = viewport.gridToScreen(
                        item.gridX + (item.localX / 256f).coerceIn(0f, 1f),
                        item.gridY + (item.localY / 256f).coerceIn(0f, 1f),
                        cw,
                        ch,
                    )
                    drawWorldMapPin(
                        center = pt,
                        shape = WorldMapPinShape.CIRCLE,
                        fillColor = pinPalette.people,
                        haloColor = reticleHalo,
                        radius = 3.4f,
                    )
                }
            }
            if (overlayLayers.showInfohubs) {
                for (hubType in listOf(MapItemType.TELEHUB, MapItemType.INFOHUB)) {
                    for (hub in itemsByType[hubType].orEmpty()) {
                        val pt = viewport.gridToScreen(
                            hub.gridX + (hub.localX / 256f).coerceIn(0f, 1f),
                            hub.gridY + (hub.localY / 256f).coerceIn(0f, 1f),
                            cw,
                            ch,
                        )
                        drawWorldMapPin(
                            center = pt,
                            shape = WorldMapPinShape.DIAMOND,
                            fillColor = pinPalette.infohub,
                            haloColor = reticleHalo,
                            radius = 5.2f,
                        )
                    }
                }
            }
            if (overlayLayers.showLandForSale) {
                for (landType in listOf(
                    MapItemType.LAND_FOR_SALE,
                    MapItemType.LAND_FOR_SALE_OLD,
                    MapItemType.ADULT_LAND_FOR_SALE,
                )) {
                    for (land in itemsByType[landType].orEmpty()) {
                        val pt = viewport.gridToScreen(
                            land.gridX + (land.localX / 256f).coerceIn(0f, 1f),
                            land.gridY + (land.localY / 256f).coerceIn(0f, 1f),
                            cw,
                            ch,
                        )
                        drawWorldMapPin(
                            center = pt,
                            shape = WorldMapPinShape.SQUARE,
                            fillColor = pinPalette.landForSale,
                            haloColor = reticleHalo,
                            radius = 4.5f,
                        )
                    }
                }
            }
            if (overlayLayers.showGeneralEvents) {
                for (ev in itemsByType[MapItemType.PG_EVENT].orEmpty()) {
                    val pt = viewport.gridToScreen(
                        ev.gridX + (ev.localX / 256f).coerceIn(0f, 1f),
                        ev.gridY + (ev.localY / 256f).coerceIn(0f, 1f),
                        cw,
                        ch,
                    )
                    drawWorldMapPin(
                        center = pt,
                        shape = WorldMapPinShape.TRIANGLE,
                        fillColor = pinPalette.generalEvent,
                        haloColor = reticleHalo,
                        radius = 5.4f,
                    )
                }
            }
            if (overlayLayers.showModerateEvents) {
                for (ev in itemsByType[MapItemType.MATURE_EVENT].orEmpty()) {
                    val pt = viewport.gridToScreen(
                        ev.gridX + (ev.localX / 256f).coerceIn(0f, 1f),
                        ev.gridY + (ev.localY / 256f).coerceIn(0f, 1f),
                        cw,
                        ch,
                    )
                    drawWorldMapPin(
                        center = pt,
                        shape = WorldMapPinShape.TRIANGLE,
                        fillColor = pinPalette.moderateEvent,
                        haloColor = reticleHalo,
                        radius = 5.4f,
                    )
                }
            }
            if (overlayLayers.showAdultEvents) {
                for (ev in itemsByType[MapItemType.ADULT_EVENT].orEmpty()) {
                    val pt = viewport.gridToScreen(
                        ev.gridX + (ev.localX / 256f).coerceIn(0f, 1f),
                        ev.gridY + (ev.localY / 256f).coerceIn(0f, 1f),
                        cw,
                        ch,
                    )
                    drawWorldMapPin(
                        center = pt,
                        shape = WorldMapPinShape.TRIANGLE,
                        fillColor = pinPalette.adultEvent,
                        haloColor = reticleHalo,
                        radius = 5.4f,
                    )
                }
            }
        }

        // Geo-tagged Photo Memories pins grouped per region
        if (overlayLayers.showPhotoMemories && photoMemoryPins.isNotEmpty()) {
            for (pin in photoMemoryPins) {
                val pt = viewport.gridToScreen(
                    pin.gridX + (pin.representativeX / 256f).coerceIn(0f, 1f),
                    pin.gridY + (pin.representativeY / 256f).coerceIn(0f, 1f),
                    cw,
                    ch,
                )
                drawWorldMapPin(
                    center = pt,
                    shape = WorldMapPinShape.STAR,
                    fillColor = pinPalette.photoMemory,
                    haloColor = reticleHalo,
                    radius = 6.2f,
                )
            }
        }

        // Tracked friend live beacon ring
        val locatedFriend = trackedFriend?.takeIf { it.status == TrackedFriendLocation.Status.LOCATED }
        if (locatedFriend != null) {
            val fx = locatedFriend.gridX + (locatedFriend.localX / 256f).coerceIn(0f, 1f)
            val fy = locatedFriend.gridY + (locatedFriend.localY / 256f).coerceIn(0f, 1f)
            val fPt = viewport.gridToScreen(fx, fy, cw, ch)
            val beaconRadius = (displayTileSizePx * 0.16f).coerceIn(10f, 20f)
            drawCircle(friendBeaconInk.copy(alpha = 0.22f), radius = beaconRadius * 1.45f, center = fPt)
            drawCircle(reticleHalo, radius = beaconRadius, center = fPt, style = Stroke(width = 4.5f))
            drawCircle(friendBeaconInk, radius = beaconRadius, center = fPt, style = Stroke(width = 2.5f))
            drawCircle(friendBeaconInk, radius = 4f, center = fPt)
        }

        // Current avatar reticle
        val selfPos = agentPosState.value
        val selfGridX = region.gridX + (selfPos?.x?.let { (it / 256f).coerceIn(0f, 1f) } ?: 0.5f)
        val selfGridY = region.gridY + (selfPos?.y?.let { (it / 256f).coerceIn(0f, 1f) } ?: 0.5f)
        val selfPt = viewport.gridToScreen(selfGridX, selfGridY, cw, ch)
        val ringRadius = (displayTileSizePx * 0.14f).coerceIn(8f, 18f)
        val tickOuter = ringRadius * 1.5f
        val tickInner = ringRadius * 0.65f

        drawCircle(reticleHalo, radius = ringRadius, center = selfPt, style = Stroke(width = 4f))
        drawCircle(reticleInk, radius = ringRadius, center = selfPt, style = Stroke(width = 2f))
        drawCircle(reticleInk, radius = 3f, center = selfPt)

        val ticks = listOf(
            Offset(selfPt.x - tickOuter, selfPt.y) to Offset(selfPt.x - tickInner, selfPt.y),
            Offset(selfPt.x + tickInner, selfPt.y) to Offset(selfPt.x + tickOuter, selfPt.y),
            Offset(selfPt.x, selfPt.y - tickOuter) to Offset(selfPt.x, selfPt.y - tickInner),
            Offset(selfPt.x, selfPt.y + tickInner) to Offset(selfPt.x, selfPt.y + tickOuter),
        )
        for ((start, end) in ticks) {
            drawLine(reticleHalo, start, end, strokeWidth = 3.5f, cap = StrokeCap.Round)
            drawLine(reticleInk, start, end, strokeWidth = 1.75f, cap = StrokeCap.Round)
        }
    }

    if (overlayLayers.showPhotoMemories && photoMemoryPins.isNotEmpty()) {
        WorldMapPhotoMemoryPinTargets(
            pins = photoMemoryPins,
            viewport = viewport,
            canvasSize = canvasSize,
            onSelectPin = onSelectPhotoMemoryPin,
        )
    }

    // "YOU" badge anchored below current avatar reticle; reads agentPosState in layout phase only
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        modifier = Modifier
            .offset {
                val badgeSelfPos = agentPosState.value
                val selfGridX = region.gridX + (badgeSelfPos?.x?.let { (it / 256f).coerceIn(0f, 1f) } ?: 0.5f)
                val selfGridY = region.gridY + (badgeSelfPos?.y?.let { (it / 256f).coerceIn(0f, 1f) } ?: 0.5f)
                val selfScreen = viewport.gridToScreen(
                    selfGridX,
                    selfGridY,
                    canvasSize.width.toFloat().coerceAtLeast(1f),
                    canvasSize.height.toFloat().coerceAtLeast(1f),
                )
                IntOffset((selfScreen.x - 18f).roundToInt(), (selfScreen.y + 18f).roundToInt())
            }
            .testTag("map_center_badge"),
        shape = look.chipShape,
        containerColor = mapPalette.badgeBackground,
        contentColor = mapPalette.badgeForeground,
        borderColor = mapPalette.badgeForeground,
    ) {
        Text(
            text = stringResource(UiComponentsR.string.world_map_center_badge_you),
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 1.dp),
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            softWrap = false,
        )
    }
}

@Composable
fun MapInspectorSubtitle(
    selectedTarget: MapTapResult.OnlineRegion?,
    region: RegionInfo,
    agentPositionFlow: StateFlow<Vec3?>,
    modifier: Modifier = Modifier,
    resolvedX: Float? = null,
    resolvedY: Float? = null,
    resolvedZ: Float? = null,
    onComposed: (() -> Unit)? = null,
    ratingLabel: @Composable (RegionRatingKind) -> String = { localizedRegionRatingLabel(it) },
    content: @Composable (String) -> Unit = { subtitle ->
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier,
        )
    },
) {
    onComposed?.invoke()
    val agentPosState = agentPositionFlow.collectAsStateWithLifecycle()
    val integerCoords by remember(agentPosState) {
        derivedStateOf {
            agentPosState.value?.let { Triple(it.x.toInt(), it.y.toInt(), it.z.toInt()) }
        }
    }
    val headerSubtitle = if (selectedTarget != null) {
        val sx = (resolvedX ?: selectedTarget.localX).toInt()
        val sy = (resolvedY ?: selectedTarget.localY).toInt()
        val sz = resolvedZ?.toInt() ?: (integerCoords?.third ?: SlurlParser.DEFAULT_Z)
        "${selectedTarget.regionName} ($sx, $sy, $sz) · ${ratingLabel(MapTiles.ratingKind(selectedTarget.access))} · region ${selectedTarget.gridX}, ${selectedTarget.gridY}"
    } else {
        val posText = integerCoords?.let { (ix, iy, iz) -> " ($ix, $iy, $iz)" }.orEmpty()
        "${region.name ?: "—"}$posText · ${ratingLabel(MapTiles.ratingKind(region.access))} · region ${region.gridX}, ${region.gridY}"
    }
    content(headerSubtitle)
}

/**
 * Compact floating bottom-left status chip rendered over the primary [WorldMapCanvasPanel] in
 * `MINI` mode: displays the north-up orientation, active draw distance, nearby resident count,
 * and an optional tile-CDN fallback notice when visible online tiles are unreachable.
 */
@Composable
fun WorldMapMiniStatusChip(
    drawDistanceMetersFlow: StateFlow<Float>,
    nearbyFlow: StateFlow<List<NearbyAvatar>>,
    tileStatus: WorldMapTileStatus,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val drawDistanceMeters by drawDistanceMetersFlow.collectAsStateWithLifecycle()
    val nearbyState = nearbyFlow.collectAsStateWithLifecycle()
    val nearbyCount by remember(nearbyState) {
        derivedStateOf { nearbyState.value.size }
    }
    val drawMeters = if (drawDistanceMeters.isFinite()) drawDistanceMeters.roundToInt() else 0
    val locale = LocalConfiguration.current.locales.get(0)
        ?: LocaleFormatters.defaultLocale()
    val northUpLabel = stringResource(UiComponentsR.string.world_map_mini_status_north_up)
    val drawLabel = stringResource(UiComponentsR.string.world_inline_gfx_draw_label).lowercase(locale)
    val nearbyLabel = pluralStringResource(UiComponentsR.plurals.world_minimap_nearby_avatars, nearbyCount, nearbyCount)
    val statusLine = "$northUpLabel · $drawLabel ${drawMeters}m · $nearbyLabel"
    val isUnavailable = tileStatus == WorldMapTileStatus.CDN_UNREACHABLE

    ThemedViewportOverlay(
        modifier = modifier.testTag("map_mini_status_chip"),
        shape = look.chipShape,
        containerColor = cs.hudOverlaySurface(look),
        borderColor = if (isUnavailable) cs.secondary else null,
    ) {
        val innerCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.padding(
                horizontal = density.listSpacing,
                vertical = look.densityTokens.microSpacing,
            ),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(look.hudStatusIndicatorShape)
                        .background(lp.ok),
                )
                Text(
                    text = statusLine,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = look.monoFontFamily,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = innerCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .linkpointPoliteStatus()
                        .testTag("map_mini_status_line"),
                )
            }
            if (isUnavailable) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
                    modifier = Modifier
                        .semantics(mergeDescendants = true) {}
                        .linkpointPoliteStatus()
                        .testTag("map_mini_tile_fallback_notice"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Status.Warning,
                        contentDescription = null,
                        tint = innerCs.secondary,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = stringResource(UiComponentsR.string.world_map_tile_status_cdn_unreachable),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = look.monoFontFamily,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = innerCs.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

fun resolveWorldMapCanvasBorderColor(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    isPipBoy: Boolean,
    pipBoyAccent: Color,
): Color = when {
    isPipBoy -> pipBoyAccent
    look.isCommandPromptChrome -> (look.panelBorder?.brush as? SolidColor)?.value ?: colorScheme.primary
    else -> colorScheme.outlineVariant
}

fun resolveWorldMapTileBorderColor(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    isCurrent: Boolean,
): Color = when {
    isCurrent -> colorScheme.primary

    look.isCommandPromptChrome -> {
        val wireframePrimary = (look.panelBorder?.brush as? SolidColor)?.value ?: colorScheme.primary
        wireframePrimary.copy(alpha = 0.55f)
    }

    else -> colorScheme.outlineVariant
}

/**
 * Resolves the map badge scrim fill for World Map tile region labels and the Mini-Map North badge:
 * solid `1.0f` alpha when [ResolvedLook.hudOverlaySurfaceAlpha] requests opaque overlays (Brutalist),
 * and [MAP_LABEL_SCRIM_ALPHA] (`0.78f`) for non-Brutalist layout packs.
 */
fun resolveMapBadgeScrimColor(
    overlayScrim: Color,
    look: ResolvedLook,
): Color = overlayScrim.copy(
    alpha = if (look.hudOverlaySurfaceAlpha >= 1f) 1f else MAP_LABEL_SCRIM_ALPHA,
)

@Composable
fun MiniMapNearbyCountBadge(
    nearbyFlow: StateFlow<List<NearbyAvatar>>,
    modifier: Modifier = Modifier,
    onComposed: (() -> Unit)? = null,
    content: @Composable (Int) -> Unit = { nearbyCount ->
        val cs = MaterialTheme.colorScheme
        val look = LocalLinkpointLook.current
        ThemedSurface(
            role = ThemedSurfaceRole.BADGE,
            modifier = modifier,
            shape = look.chipShape,
            containerColor = cs.hudOverlaySurface(look),
        ) {
            Text(
                text = pluralStringResource(UiComponentsR.plurals.world_map_mini_status, nearbyCount, nearbyCount),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
            )
        }
    },
) {
    onComposed?.invoke()
    val nearbyState = nearbyFlow.collectAsStateWithLifecycle()
    val nearbyCount by remember(nearbyState) {
        derivedStateOf { nearbyState.value.size }
    }
    content(nearbyCount)
}

@Composable
fun WorldMapSimInfoSection(
    selectedTarget: MapTapResult.OnlineRegion?,
    region: RegionInfo,
    agentPositionFlow: StateFlow<Vec3?>,
    nearbyFlow: StateFlow<List<NearbyAvatar>>,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    mapItems: Map<Long, Map<Int, List<MapItemInfo>>>,
    overlayLayers: WorldMapOverlayLayers = WorldMapOverlayLayers.DEFAULT,
    activeBeacon: WorldBeacon?,
    mapDestinationBeacon: MapTapResult.OnlineRegion?,
    onTeleport: (WorldMapSimInfoSnapshot) -> Unit,
    onToggleBeacon: (WorldMapSimInfoSnapshot, Boolean) -> Unit,
    onCopySlurl: (WorldMapSimInfoSnapshot) -> Unit,
    onRefreshInfo: (WorldMapSimInfoSnapshot) -> Unit,
    onSelectMapItem: (WorldMapSimInfoSnapshot, MapItemInfo) -> Unit,
) {
    val agentPosState = agentPositionFlow.collectAsStateWithLifecycle()
    val nearbyState = nearbyFlow.collectAsStateWithLifecycle()
    val integerAgentCoords by remember(agentPosState) {
        derivedStateOf {
            val pos = agentPosState.value
            Triple(
                (pos?.x ?: 128f).toInt(),
                (pos?.y ?: 128f).toInt(),
                (pos?.z ?: 30f).toInt(),
            )
        }
    }
    val nearbyCount by remember(nearbyState) {
        derivedStateOf { nearbyState.value.size }
    }
    val (agentX, agentY, agentZ) = integerAgentCoords
    val simInfoSnapshot = remember(
        selectedTarget,
        region,
        agentX,
        agentY,
        agentZ,
        nearbyCount,
        mapBlocks,
        mapItems,
        overlayLayers,
    ) {
        WorldMapSimInfoFormatter.buildSnapshot(
            selectedTarget = selectedTarget,
            currentRegion = region,
            agentLocalX = agentX.toFloat(),
            agentLocalY = agentY.toFloat(),
            agentLocalZ = agentZ.toFloat(),
            nearbyCount = nearbyCount,
            mapBlocks = mapBlocks,
            mapItemsByRegion = mapItems,
            overlayLayers = overlayLayers,
        )
    }
    val isBeaconHere = (activeBeacon != null && simInfoSnapshot.isCurrentRegion) ||
        (mapDestinationBeacon?.regionHandle == simInfoSnapshot.regionHandle)
    WorldMapSimInfoCard(
        snapshot = simInfoSnapshot,
        isBeaconActive = isBeaconHere,
        onTeleport = { onTeleport(simInfoSnapshot) },
        onToggleBeacon = { onToggleBeacon(simInfoSnapshot, isBeaconHere) },
        onCopySlurl = { onCopySlurl(simInfoSnapshot) },
        onRefreshInfo = { onRefreshInfo(simInfoSnapshot) },
        onSelectMapItem = { item -> onSelectMapItem(simInfoSnapshot, item) },
    )
}
