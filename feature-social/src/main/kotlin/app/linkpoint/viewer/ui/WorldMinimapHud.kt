package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelSelectionBounds
import app.linkpoint.core.net.Messages
import app.linkpoint.core.parcel.ParcelPropertiesRequestIntent
import app.linkpoint.core.scene.MiniMapNavigation
import app.linkpoint.core.scene.MiniMapObjectDot
import app.linkpoint.core.scene.MiniMapSpatialPin
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.linkpoint.feature.social.R as FeatureSocialR

@Composable
fun BoxScope.WorldMinimapHud(
    host: ViewerHost,
    miniMapState: MiniMapState,
    cameraYawFlow: StateFlow<Float>,
    rlvaEnabled: Boolean,
    showMinimap: Boolean,
    topClearance: Dp,
    endPadding: Dp = 10.dp,
    useExternalPlacement: Boolean = false,
    compact: Boolean = false,
    widthOverride: Dp? = null,
    canvasSizeOverride: Dp? = null,
    collapsedToPill: Boolean = false,
    maxHeightDp: Dp = Dp.Unspecified,
    showHintLine: Boolean = true,
    minimapScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    minimapRestoreFocusRequester: FocusRequester? = null,
    onOpenAboutLand: () -> Unit = {},
    onOpenAboutLandForInspectedParcel: ((ParcelInfo?) -> Unit)? = null,
    onOpenWorldMap: () -> Unit = {},
    onSelectPin: ((MiniMapSpatialPin) -> Unit)? = null,
    onLongPressDropPin: ((x: Float, y: Float) -> Unit)? = null,
) {
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
    val rlvaCanShowMinimap = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canShowMinimap()
    }
    val rlvaCanShowLocation = remember(rlvaEnabled, rlvaRestrictions, privacyShield.isActive) {
        !privacyShield.effectiveHideLocation(rlvaHidesLocation = rlvaEnabled && !host.session.rlva.canShowLocation())
    }
    val rlvaCanShowNames = remember(rlvaEnabled, rlvaRestrictions, privacyShield.isActive) {
        (!rlvaEnabled || host.session.rlva.canShowNames()) && !privacyShield.isActive
    }
    val canShowNearby by host.canShowNearby.collectAsStateWithLifecycle()
    LaunchedEffect(canShowNearby, miniMapState.trackedAvatarId) {
        if (!canShowNearby && miniMapState.trackedAvatarId != null) {
            host.stopTrackingMiniMapAvatar()
        }
    }
    if (!showMinimap || !miniMapState.visible || !rlvaCanShowMinimap) return
    LocalMinimapPerfProbe.current?.let { it.hudCompositions++ }
    val nearbyAvatarsState = host.visibleNearby.collectAsStateWithLifecycle()
    val agentPosState = host.session.agentPosition.collectAsStateWithLifecycle()
    val selfPosState = remember(agentPosState) {
        derivedStateOf { agentPosState.value ?: Vec3(128f, 128f, 25f) }
    }
    val cameraYawRadState = cameraYawFlow.collectAsStateWithLifecycle()
    val region by host.session.region.collectAsStateWithLifecycle()
    val mapServerUrl by host.session.mapServerUrl.collectAsStateWithLifecycle()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val mutedIds by host.session.mutedIds.collectAsStateWithLifecycle()
    val minimapMaskedResidentName = stringResource(FeatureSocialR.string.world_minimap_masked_resident_name)
    val minimapResidentFallback = stringResource(ViewerResourceBridge.stringResByName("world_minimap_resident_fallback", "Resident"))
    val contactSetState by host.contactSetState.collectAsStateWithLifecycle()
    val avatarMarkColors by host.avatarMarkColors.collectAsStateWithLifecycle()
    val parcelOverlaySnapshot by host.session.parcelOverlaySnapshot.collectAsStateWithLifecycle()
    val showPropertyLines by host.showPropertyLines.collectAsStateWithLifecycle()
    val showLandOwners by host.showLandOwners.collectAsStateWithLifecycle()
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val capabilityProfile by host.session.gridCapabilityProfile.collectAsStateWithLifecycle()
    val parcelOverlay by host.session.parcelOverlay.collectAsStateWithLifecycle()
    val sessionInspectedParcel by host.session.inspectedParcel.collectAsStateWithLifecycle()
    val inspectedParcelRevision by host.session.inspectedParcelPropertiesRevision.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val groups by host.session.groups.collectAsStateWithLifecycle()
    var pendingInspectionBaseRevision by remember { mutableLongStateOf(-1L) }
    var inspectionQueryRequested by remember { mutableStateOf(false) }
    val inspectedParcelLoading = inspectionQueryRequested &&
        pendingInspectionBaseRevision >= 0L &&
        inspectedParcelRevision <= pendingInspectionBaseRevision
    val activeInspectedParcel = if (inspectionQueryRequested && !inspectedParcelLoading) {
        sessionInspectedParcel
    } else {
        null
    }
    val activeInspectedOwnerId = activeInspectedParcel?.ownerId
    val activeInspectedIsGroupOwned = activeInspectedParcel?.isGroupOwned == true
    LaunchedEffect(activeInspectedOwnerId, activeInspectedIsGroupOwned, knownNames, rlvaCanShowNames) {
        val ownerId = activeInspectedOwnerId
        if (rlvaCanShowNames &&
            !activeInspectedIsGroupOwned &&
            ownerId != null &&
            ownerId != Messages.NULL_UUID &&
            knownNames[ownerId].isNullOrBlank()
        ) {
            host.session.requestAvatarNames(listOf(ownerId))
        }
    }
    val inspectedParcelOwnerName = remember(activeInspectedParcel, knownNames, groups, rlvaCanShowNames, minimapMaskedResidentName) {
        if (!rlvaCanShowNames) {
            minimapMaskedResidentName
        } else {
            activeInspectedParcel?.let { parcel ->
                if (parcel.isGroupOwned) {
                    val validGroupId = parcel.groupId?.takeIf { it != Messages.NULL_UUID }
                    validGroupId?.let { gid -> groups.firstOrNull { it.id == gid }?.name?.takeIf { it.isNotBlank() } }
                        ?: parcel.ownerId?.takeIf { it != Messages.NULL_UUID }?.let { oid ->
                            groups.firstOrNull { it.id == oid }?.name?.takeIf { it.isNotBlank() }
                        }
                } else {
                    parcel.ownerId?.takeIf { it != Messages.NULL_UUID }?.let { oid ->
                        knownNames[oid]?.takeIf { it.isNotBlank() }
                    }
                }
            }
        }
    }
    val friendIds = remember(friends) { friends.mapTo(HashSet()) { it.id } }
    val chatRanges = remember(capabilityProfile.serverLimits) {
        MiniMapNavigation.resolveChatRanges(capabilityProfile.serverLimits)
    }
    val scene = host.session.scene
    val sceneObjectsState = produceState<List<MiniMapObjectDot>>(
        initialValue = emptyList(),
        key1 = scene,
        key2 = miniMapState.showObjects,
    ) {
        if (!miniMapState.showObjects) {
            value = emptyList()
            return@produceState
        }
        // StateFlow is inherently conflated, coalescing rapid structuralRevision bursts.
        scene.structuralRevision.collect {
            value = withContext(Dispatchers.Default) {
                MiniMapNavigation.extractSceneObjectDots(scene)
            }
        }
    }
    val regionHandle = region?.handle
    LaunchedEffect(regionHandle) {
        inspectionQueryRequested = false
        pendingInspectionBaseRevision = -1L
        host.recenterMiniMap()
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hostSnack = LocalSnackbarHostState.current
    val fallbackSnack = remember { SnackbarHostState() }
    val snack = hostSnack ?: fallbackSnack
    val miniMapWaypointLabel = stringResource(FeatureSocialR.string.world_minimap_waypoint_label)
    val residentFallbackLabel = stringResource(ViewerResourceBridge.stringResByName("world_minimap_resident_fallback", "Resident"))
    val trackedAvatarId = miniMapState.trackedAvatarId
    LaunchedEffect(trackedAvatarId, canShowNearby, rlvaCanShowNames, residentFallbackLabel, host) {
        if (trackedAvatarId == null || !canShowNearby) return@LaunchedEffect
        var lastSyncedPosition: Vec3? = null
        var lastSyncedLabel: String? = null
        host.visibleNearby.collect { nearby ->
            val av = nearby.firstOrNull { it.id == trackedAvatarId }
            if (av == null) {
                lastSyncedPosition = null
                lastSyncedLabel = null
                return@collect
            }
            val label = if (!rlvaCanShowNames) {
                MinimapAccessibility.MASKED_RESIDENT_NAME
            } else {
                av.name?.takeIf { it.isNotBlank() } ?: residentFallbackLabel
            }
            val position = Vec3(av.x.toFloat(), av.y.toFloat(), av.z.toFloat())
            if (position == lastSyncedPosition && label == lastSyncedLabel) return@collect
            lastSyncedPosition = position
            lastSyncedLabel = label
            host.syncTrackedMiniMapAvatarBeacon(
                avatarId = av.id,
                displayLabel = label,
                position = position,
            )
        }
    }
    WorldMinimapOverlay(
        state = miniMapState,
        selfPosState = selfPosState,
        selfId = host.session.selfId,
        cameraYawRadState = cameraYawRadState,
        nearbyAvatarsState = nearbyAvatarsState,
        rlvaCanShowMinimap = rlvaCanShowMinimap,
        rlvaCanShowLocation = rlvaCanShowLocation,
        rlvaCanShowNames = rlvaCanShowNames,
        region = region,
        mapServerUrl = mapServerUrl,
        mapTileLoader = host.mapTileLoader,
        terrainTileBitmapFlow = host.terrainTileBitmap,
        parcelOverlaySnapshot = parcelOverlaySnapshot,
        showPropertyLines = showPropertyLines,
        showLandOwners = showLandOwners,
        friendIds = friendIds,
        mutedIds = mutedIds,
        contactSetState = contactSetState,
        avatarMarkColors = avatarMarkColors,
        onSetAvatarMarkColor = host::setAvatarMarkColor,
        onClearAvatarMarkColor = host::clearAvatarMarkColor,
        onClearAllAvatarMarkColors = {
            val previousMarks = host.avatarMarkColors.value
            if (previousMarks.isNotEmpty()) {
                host.clearAllAvatarMarkColors()
                val clearedCount = previousMarks.size
                val msg = context.resources.getQuantityString(
                    FeatureSocialR.plurals.world_minimap_cleared_marks_undo,
                    clearedCount,
                    clearedCount,
                )
                val undoLabel = context.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo"))
                scope.launch {
                    val undone = showUndoSnackbar(snack, msg, undoLabel) {}
                    if (undone) {
                        host.restoreAvatarMarkColors(previousMarks)
                    }
                }
            }
        },
        chatRanges = chatRanges,
        parcelOverlay = parcelOverlay,
        sceneObjectsState = sceneObjectsState,
        onTapWalk = { x, y ->
            if (host.session.state.value == ConnectionState.CONNECTED) {
                host.startWalkToWaypoint(x, y, z = null, label = miniMapWaypointLabel)
            }
        },
        onLongPressTeleport = { x, y ->
            if (host.session.state.value == ConnectionState.CONNECTED) {
                val liveZ = (agentPosState.value ?: Vec3(128f, 128f, 25f)).z
                host.session.teleportLocal(x, y, liveZ)
            }
        },
        onTeleportToAvatar = { pip ->
            if (host.session.state.value == ConnectionState.CONNECTED) {
                val _ = host.session.teleportToAvatar(pip.id)
            }
        },
        onFocusAvatar = { pip ->
            host.focusCameraTarget.value = buildResidentCameraFocusTarget(
                scene = host.session.scene,
                residentId = pip.id,
                fallbackX = pip.x,
                fallbackY = pip.y,
                fallbackZ = pip.z,
                displayName = pip.name,
            )
        },
        onOpenProfile = { pip ->
            host.openProfile(pip.id, pip.name)
        },
        onStartIm = { pip ->
            host.imTarget.value = pip.id to pip.name.ifBlank { "—" }
        },
        onPan = host::panMiniMap,
        onRecenter = host::recenterMiniMap,
        onToggleAutoCenter = host::setMiniMapAutoCenter,
        onToggleChatRings = host::setMiniMapShowChatRings,
        onToggleWhisperRing = host::setMiniMapShowWhisperRing,
        onToggleChatRing = host::setMiniMapShowChatRing,
        onToggleShoutRing = host::setMiniMapShowShoutRing,
        onToggleShowObjects = host::setMiniMapShowObjects,
        onToggleShowPropertyLines = host::setMiniMapShowPropertyLines,
        onToggleShowParcelsForSale = host::setMiniMapShowParcelsForSale,
        onStartTracking = { pip ->
            val label = MinimapAccessibility.displayNameForPip(
                pip = pip,
                rlvaCanShowNames = rlvaCanShowNames,
                maskedName = minimapMaskedResidentName,
                residentFallback = minimapResidentFallback,
            )
            host.startTrackingMiniMapAvatar(
                avatarId = pip.id,
                displayLabel = label,
                position = Vec3(pip.x, pip.y, pip.z),
            )
        },
        onStopTracking = host::stopTrackingMiniMapAvatar,
        onOpenAboutLand = onOpenAboutLand,
        onOpenAboutLandForInspectedParcel = { parcel ->
            if (onOpenAboutLandForInspectedParcel != null) {
                onOpenAboutLandForInspectedParcel(parcel)
            } else {
                host.setAboutLandTargetParcel(parcel)
                onOpenAboutLand()
            }
        },
        inspectedParcel = activeInspectedParcel,
        inspectedParcelLoading = inspectedParcelLoading,
        inspectedParcelOwnerName = inspectedParcelOwnerName,
        onLongPressInspectParcel = { rx, ry ->
            val bounds = ParcelSelectionBounds.fromDragPoints(rx, ry, rx, ry)
            val revBefore = host.session.inspectedParcelPropertiesRevision.value
            val sent = host.session.requestParcelProperties(
                west = bounds.west,
                south = bounds.south,
                east = bounds.east,
                north = bounds.north,
                snapSelection = false,
                intent = ParcelPropertiesRequestIntent.INSPECTED_PARCEL_QUERY,
            )
            if (sent) {
                pendingInspectionBaseRevision = revBefore
                inspectionQueryRequested = true
            } else {
                pendingInspectionBaseRevision = -1L
                inspectionQueryRequested = false
            }
        },
        onDismissInspectedParcel = {
            inspectionQueryRequested = false
            pendingInspectionBaseRevision = -1L
        },
        onOpenWorldMap = {
            val regionName = region?.name?.trim().orEmpty()
            if (regionName.isNotEmpty()) {
                host.previewRegionOnMap(regionName)
            } else {
                onOpenWorldMap()
            }
        },
        onCycleZoom = host::cycleMiniMapZoom,
        onPinchZoom = host::updateMiniMapPinchZoom,
        onCommitZoomSpan = host::commitMiniMapSpanMeters,
        onToggleRotate = host::toggleMiniMapRotation,
        onClose = { host.setMiniMapVisible(false) },
        onSelectPin = onSelectPin,
        onLongPressDropPin = onLongPressDropPin,
        deviceTier = deviceTier,
        trimSignalFlow = host.mapTileCacheTrimSignal,
        compact = compact,
        widthOverride = widthOverride,
        canvasSizeOverride = canvasSizeOverride,
        collapsedToPill = collapsedToPill,
        maxHeightDp = maxHeightDp,
        showHintLine = showHintLine,
        minimapScale = minimapScale,
        restoreFocusRequester = minimapRestoreFocusRequester,
        modifier = if (useExternalPlacement) {
            Modifier
        } else {
            Modifier
                .align(Alignment.TopEnd)
                .padding(top = topClearance, end = endPadding)
        },
    )
    if (hostSnack == null) {
        LinkpointSnackbarHost(
            hostState = fallbackSnack,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}
