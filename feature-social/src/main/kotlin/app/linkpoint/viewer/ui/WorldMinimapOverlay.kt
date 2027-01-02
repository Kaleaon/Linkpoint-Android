package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelOverlayGrid
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.parcel.ParcelOverlaySnapshot
import app.linkpoint.core.scene.MiniMapAvatarPip
import app.linkpoint.core.scene.MiniMapChatRanges
import app.linkpoint.core.scene.MiniMapMarkColor
import app.linkpoint.core.scene.MiniMapNavigation
import app.linkpoint.core.scene.MiniMapObjectDot
import app.linkpoint.core.scene.MiniMapRelationshipKind
import app.linkpoint.core.scene.MiniMapSpatialPin
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.MapTileLoader
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MINIMAP_OVERLAY_SCRIM_ALPHA
import app.linkpoint.viewer.theme.RadarPerimeterStyle
import app.linkpoint.viewer.theme.RadarRingStyle
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.mapCartographicPalette
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.NonModalPanelFocusEffect
import app.linkpoint.viewer.ui.components.PIP_BOY_SHOUT_RING_ALPHA
import app.linkpoint.viewer.ui.components.PIP_BOY_WHISPER_RING_ALPHA
import app.linkpoint.viewer.ui.components.PipBoyMapTerrainScrimOverlay
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.pipBoyMapBackdropColor
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import app.linkpoint.viewer.ui.components.rememberHighContrastEnabled
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import app.linkpoint.feature.social.R as FeatureSocialR

val MINIMAP_PAN_EXCLUSION_MAX_HEIGHT = 200.dp

private val EmptySceneObjectsState: State<List<MiniMapObjectDot>> =
    object : State<List<MiniMapObjectDot>> {
        override val value: List<MiniMapObjectDot> get() = emptyList()
    }

fun resolveMinimapPanExclusionRect(
    canvasSize: IntSize,
    maxVerticalHeightPx: Float,
): Rect {
    if (
        canvasSize.width <= 0 ||
        canvasSize.height <= 0 ||
        !maxVerticalHeightPx.isFinite() ||
        maxVerticalHeightPx <= 0f
    ) {
        return Rect.Zero
    }
    val width = canvasSize.width.toFloat()
    val height = canvasSize.height.toFloat()
    val clampedHeight = height.coerceAtMost(maxVerticalHeightPx)
    val centerY = height * 0.5f
    val halfHeight = clampedHeight * 0.5f
    val top = (centerY - halfHeight).coerceIn(0f, height)
    val bottom = (centerY + halfHeight).coerceIn(0f, height)
    if (bottom <= top) {
        return Rect.Zero
    }
    return Rect(left = 0f, top = top, right = width, bottom = bottom)
}

/**
 * Floating 3D Mini-Map HUD overlay modeled on Firestorm & Lumiya:
 * - Translucent radar canvas with aligned region map tile or procedural terrain backdrop, camera FOV cone, and rotating/North-up modes
 * - Relationship- and altitude-coded avatar pips (friend diamond, blocked crossed square, resident `▲`/`●`/`▼`)
 * - Tap an avatar pip to inspect with Walk/TP callout pill; tap empty terrain to walk via autopilot; long-press to local teleport
 * - Respects RLVa `@showminimap=n`, `@showloc=n`, and `@shownames=n`
 *
 * Backward-compatible overload accepting raw [selfPos] and [cameraYawRad] values.
 */
@Composable
fun WorldMinimapOverlay(
    state: MiniMapState,
    selfPos: Vec3,
    selfId: UUID?,
    cameraYawRad: Float,
    nearbyAvatars: List<NearbyAvatar>,
    rlvaCanShowMinimap: Boolean,
    rlvaCanShowLocation: Boolean,
    onTapWalk: (x: Float, y: Float) -> Unit,
    onLongPressTeleport: (x: Float, y: Float) -> Unit,
    onCycleZoom: () -> Unit,
    onToggleRotate: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    widthOverride: Dp? = null,
    canvasSizeOverride: Dp? = null,
    collapsedToPill: Boolean = false,
    maxHeightDp: Dp = Dp.Unspecified,
    showHintLine: Boolean = true,
    minimapScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    restoreFocusRequester: FocusRequester? = null,
    rlvaCanShowNames: Boolean = true,
    region: RegionInfo? = null,
    mapServerUrl: String? = null,
    mapTileLoader: MapTileLoader? = null,
    terrainTileBitmapFlow: StateFlow<Bitmap?>? = null,
    parcelOverlaySnapshot: ParcelOverlaySnapshot? = null,
    showPropertyLines: Boolean = false,
    showLandOwners: Boolean = false,
    friendIds: Set<UUID> = emptySet(),
    mutedIds: Set<UUID> = emptySet(),
    contactSetState: ContactSetState = ContactSetState.EMPTY,
    avatarMarkColors: Map<UUID, MiniMapMarkColor> = emptyMap(),
    onSetAvatarMarkColor: (UUID, MiniMapMarkColor) -> Unit = { _, _ -> },
    onClearAvatarMarkColor: (UUID) -> Unit = {},
    onClearAllAvatarMarkColors: () -> Unit = {},
    onTeleportToAvatar: ((MiniMapAvatarPip) -> Unit)? = null,
    onFocusAvatar: (MiniMapAvatarPip) -> Unit = {},
    onOpenProfile: (MiniMapAvatarPip) -> Unit = {},
    onStartIm: (MiniMapAvatarPip) -> Unit = {},
    chatRanges: MiniMapChatRanges = MiniMapChatRanges(),
    parcelOverlay: ParcelOverlayGrid = ParcelOverlayGrid.EMPTY,
    sceneObjects: List<MiniMapObjectDot> = emptyList(),
    onPan: (panOffsetX: Float, panOffsetY: Float) -> Unit = { _, _ -> },
    onPinchZoom: (spanMeters: Float, panOffsetX: Float, panOffsetY: Float) -> Unit = { _, _, _ -> },
    onCommitZoomSpan: (spanMeters: Float) -> Unit = {},
    onRecenter: () -> Unit = {},
    onToggleAutoCenter: (Boolean) -> Unit = {},
    onToggleChatRings: (Boolean) -> Unit = {},
    onToggleWhisperRing: (Boolean) -> Unit = {},
    onToggleChatRing: (Boolean) -> Unit = {},
    onToggleShoutRing: (Boolean) -> Unit = {},
    onToggleShowObjects: (Boolean) -> Unit = {},
    onToggleShowPropertyLines: (Boolean) -> Unit = {},
    onToggleShowParcelsForSale: (Boolean) -> Unit = {},
    onStartTracking: (MiniMapAvatarPip) -> Unit = {},
    onStopTracking: () -> Unit = {},
    onOpenAboutLand: () -> Unit = {},
    onOpenWorldMap: () -> Unit = {},
    onSelectPin: ((MiniMapSpatialPin) -> Unit)? = null,
    onLongPressDropPin: ((x: Float, y: Float) -> Unit)? = null,
    inspectedParcel: ParcelInfo? = null,
    inspectedParcelLoading: Boolean = false,
    inspectedParcelOwnerName: String? = null,
    onLongPressInspectParcel: ((x: Float, y: Float) -> Unit)? = null,
    onDismissInspectedParcel: () -> Unit = {},
    onOpenAboutLandForInspectedParcel: ((ParcelInfo?) -> Unit)? = null,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    trimSignalFlow: StateFlow<Long>? = null,
) {
    val selfPosState = rememberUpdatedState(selfPos)
    val cameraYawRadState = rememberUpdatedState(cameraYawRad)
    val nearbyAvatarsState = rememberUpdatedState(nearbyAvatars)
    val sceneObjectsState = rememberUpdatedState(sceneObjects)
    WorldMinimapOverlay(
        state = state,
        selfPosState = selfPosState,
        selfId = selfId,
        cameraYawRadState = cameraYawRadState,
        nearbyAvatarsState = nearbyAvatarsState,
        rlvaCanShowMinimap = rlvaCanShowMinimap,
        rlvaCanShowLocation = rlvaCanShowLocation,
        onTapWalk = onTapWalk,
        onLongPressTeleport = onLongPressTeleport,
        onCycleZoom = onCycleZoom,
        onToggleRotate = onToggleRotate,
        onClose = onClose,
        modifier = modifier,
        compact = compact,
        widthOverride = widthOverride,
        canvasSizeOverride = canvasSizeOverride,
        collapsedToPill = collapsedToPill,
        maxHeightDp = maxHeightDp,
        showHintLine = showHintLine,
        minimapScale = minimapScale,
        restoreFocusRequester = restoreFocusRequester,
        rlvaCanShowNames = rlvaCanShowNames,
        region = region,
        mapServerUrl = mapServerUrl,
        mapTileLoader = mapTileLoader,
        terrainTileBitmapFlow = terrainTileBitmapFlow,
        parcelOverlaySnapshot = parcelOverlaySnapshot,
        showPropertyLines = showPropertyLines,
        showLandOwners = showLandOwners,
        friendIds = friendIds,
        mutedIds = mutedIds,
        contactSetState = contactSetState,
        avatarMarkColors = avatarMarkColors,
        onSetAvatarMarkColor = onSetAvatarMarkColor,
        onClearAvatarMarkColor = onClearAvatarMarkColor,
        onClearAllAvatarMarkColors = onClearAllAvatarMarkColors,
        onTeleportToAvatar = onTeleportToAvatar,
        onFocusAvatar = onFocusAvatar,
        onOpenProfile = onOpenProfile,
        onStartIm = onStartIm,
        chatRanges = chatRanges,
        parcelOverlay = parcelOverlay,
        sceneObjectsState = sceneObjectsState,
        onPan = onPan,
        onPinchZoom = onPinchZoom,
        onCommitZoomSpan = onCommitZoomSpan,
        onRecenter = onRecenter,
        onToggleAutoCenter = onToggleAutoCenter,
        onToggleChatRings = onToggleChatRings,
        onToggleWhisperRing = onToggleWhisperRing,
        onToggleChatRing = onToggleChatRing,
        onToggleShoutRing = onToggleShoutRing,
        onToggleShowObjects = onToggleShowObjects,
        onToggleShowPropertyLines = onToggleShowPropertyLines,
        onToggleShowParcelsForSale = onToggleShowParcelsForSale,
        onStartTracking = onStartTracking,
        onStopTracking = onStopTracking,
        onOpenAboutLand = onOpenAboutLand,
        onOpenWorldMap = onOpenWorldMap,
        onSelectPin = onSelectPin,
        onLongPressDropPin = onLongPressDropPin,
        inspectedParcel = inspectedParcel,
        inspectedParcelLoading = inspectedParcelLoading,
        inspectedParcelOwnerName = inspectedParcelOwnerName,
        onLongPressInspectParcel = onLongPressInspectParcel,
        onDismissInspectedParcel = onDismissInspectedParcel,
        onOpenAboutLandForInspectedParcel = onOpenAboutLandForInspectedParcel,
        deviceTier = deviceTier,
        trimSignalFlow = trimSignalFlow,
    )
}

/**
 * Floating 3D Mini-Map HUD overlay accepting [State] holders for [selfPosState],
 * [cameraYawRadState], [nearbyAvatarsState], and [sceneObjectsState] so high-frequency pose, yaw,
 * nearby avatar, and scene-object dot updates stay in the draw/graphics-layer and pointer-input
 * phases without recomposing the surrounding HUD chrome.
 */
@Composable
fun WorldMinimapOverlay(
    state: MiniMapState,
    selfPosState: State<Vec3>,
    selfId: UUID?,
    cameraYawRadState: State<Float>,
    nearbyAvatarsState: State<List<NearbyAvatar>>,
    rlvaCanShowMinimap: Boolean,
    rlvaCanShowLocation: Boolean,
    onTapWalk: (x: Float, y: Float) -> Unit,
    onLongPressTeleport: (x: Float, y: Float) -> Unit,
    onCycleZoom: () -> Unit,
    onToggleRotate: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    widthOverride: Dp? = null,
    canvasSizeOverride: Dp? = null,
    collapsedToPill: Boolean = false,
    maxHeightDp: Dp = Dp.Unspecified,
    showHintLine: Boolean = true,
    minimapScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    restoreFocusRequester: FocusRequester? = null,
    rlvaCanShowNames: Boolean = true,
    region: RegionInfo? = null,
    mapServerUrl: String? = null,
    mapTileLoader: MapTileLoader? = null,
    terrainTileBitmapFlow: StateFlow<Bitmap?>? = null,
    parcelOverlaySnapshot: ParcelOverlaySnapshot? = null,
    showPropertyLines: Boolean = false,
    showLandOwners: Boolean = false,
    friendIds: Set<UUID> = emptySet(),
    mutedIds: Set<UUID> = emptySet(),
    contactSetState: ContactSetState = ContactSetState.EMPTY,
    avatarMarkColors: Map<UUID, MiniMapMarkColor> = emptyMap(),
    onSetAvatarMarkColor: (UUID, MiniMapMarkColor) -> Unit = { _, _ -> },
    onClearAvatarMarkColor: (UUID) -> Unit = {},
    onClearAllAvatarMarkColors: () -> Unit = {},
    onTeleportToAvatar: ((MiniMapAvatarPip) -> Unit)? = null,
    onFocusAvatar: (MiniMapAvatarPip) -> Unit = {},
    onOpenProfile: (MiniMapAvatarPip) -> Unit = {},
    onStartIm: (MiniMapAvatarPip) -> Unit = {},
    chatRanges: MiniMapChatRanges = MiniMapChatRanges(),
    parcelOverlay: ParcelOverlayGrid = ParcelOverlayGrid.EMPTY,
    sceneObjectsState: State<List<MiniMapObjectDot>> = EmptySceneObjectsState,
    onPan: (panOffsetX: Float, panOffsetY: Float) -> Unit = { _, _ -> },
    onPinchZoom: (spanMeters: Float, panOffsetX: Float, panOffsetY: Float) -> Unit = { _, _, _ -> },
    onCommitZoomSpan: (spanMeters: Float) -> Unit = {},
    onRecenter: () -> Unit = {},
    onToggleAutoCenter: (Boolean) -> Unit = {},
    onToggleChatRings: (Boolean) -> Unit = {},
    onToggleWhisperRing: (Boolean) -> Unit = {},
    onToggleChatRing: (Boolean) -> Unit = {},
    onToggleShoutRing: (Boolean) -> Unit = {},
    onToggleShowObjects: (Boolean) -> Unit = {},
    onToggleShowPropertyLines: (Boolean) -> Unit = {},
    onToggleShowParcelsForSale: (Boolean) -> Unit = {},
    onStartTracking: (MiniMapAvatarPip) -> Unit = {},
    onStopTracking: () -> Unit = {},
    onOpenAboutLand: () -> Unit = {},
    onOpenWorldMap: () -> Unit = {},
    onSelectPin: ((MiniMapSpatialPin) -> Unit)? = null,
    onLongPressDropPin: ((x: Float, y: Float) -> Unit)? = null,
    inspectedParcel: ParcelInfo? = null,
    inspectedParcelLoading: Boolean = false,
    inspectedParcelOwnerName: String? = null,
    onLongPressInspectParcel: ((x: Float, y: Float) -> Unit)? = null,
    onDismissInspectedParcel: () -> Unit = {},
    onOpenAboutLandForInspectedParcel: ((ParcelInfo?) -> Unit)? = null,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    trimSignalFlow: StateFlow<Long>? = null,
) {
    if (!state.visible || !rlvaCanShowMinimap) return
    val perfProbe = LocalMinimapPerfProbe.current
    perfProbe?.let { it.overlayCompositions++ }
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val highContrast = LocalHighContrastEnabled.current
    val mapPalette = remember(lp, highContrast) { lp.mapCartographicPalette(highContrast = highContrast) }
    val look = LocalLinkpointLook.current
    val headerFocusRequester = remember { FocusRequester() }
    var panelHasFocus by remember { mutableStateOf(false) }
    NonModalPanelFocusEffect(
        panelFocusRequester = headerFocusRequester,
        restoreFocusRequester = restoreFocusRequester,
        focusKey = state.visible,
        panelHasFocus = { panelHasFocus },
    )
    val currentSelfPosState by rememberUpdatedState(selfPosState)
    val currentCameraYawRadState by rememberUpdatedState(cameraYawRadState)
    val currentPanOffsetX by rememberUpdatedState(state.panOffsetX)
    val currentPanOffsetY by rememberUpdatedState(state.panOffsetY)
    val currentSpanMeters by rememberUpdatedState(state.effectiveSpanMeters)
    val currentRotateWithCamera by rememberUpdatedState(state.rotateWithCamera)
    val currentOnTapWalk by rememberUpdatedState(onTapWalk)
    val currentPerformUiAudio by rememberUpdatedState(LocalUiAudioFeedback.current)
    val currentOnLongPressTeleport by rememberUpdatedState(onLongPressTeleport)
    val currentOnSelectPin by rememberUpdatedState(onSelectPin)
    val currentOnLongPressDropPin by rememberUpdatedState(onLongPressDropPin)
    val currentOnLongPressInspectParcel by rememberUpdatedState(onLongPressInspectParcel)
    val currentOnDismissInspectedParcel by rememberUpdatedState(onDismissInspectedParcel)
    val currentRegionPins by rememberUpdatedState(state.regionPins)
    val currentOnPan by rememberUpdatedState(onPan)
    val currentOnPinchZoom by rememberUpdatedState(onPinchZoom)
    val currentOnCommitZoomSpan by rememberUpdatedState(onCommitZoomSpan)
    var isPinchZoomActive by remember { mutableStateOf(false) }
    var showPinchScalePill by remember { mutableStateOf(false) }
    val quantizedSelfZState = remember(selfPosState) {
        derivedStateOf { selfPosState.value.z.roundToInt() }
    }
    val quantizedSelfPosState = remember(selfPosState) {
        derivedStateOf {
            val pos = selfPosState.value
            QuantizedSelfPos(
                x = pos.x.roundToInt(),
                y = pos.y.roundToInt(),
                z = pos.z.roundToInt(),
            )
        }
    }
    val pipsState = remember(
        nearbyAvatarsState,
        selfId,
        friendIds,
        mutedIds,
        contactSetState,
        avatarMarkColors,
        quantizedSelfZState,
    ) {
        derivedStateOf {
            MiniMapNavigation.buildAvatarPips(
                nearby = nearbyAvatarsState.value,
                selfId = selfId,
                selfZ = quantizedSelfZState.value.toFloat(),
                friendIds = friendIds,
                mutedIds = mutedIds,
                contactSetState = contactSetState,
                avatarMarkColors = avatarMarkColors,
            )
        }
    }
    val currentPipsState by rememberUpdatedState(pipsState)
    val hitRadiusPx = with(LocalDensity.current) { 24.dp.toPx() }
    val currentHitRadiusPx by rememberUpdatedState(hitRadiusPx)
    var selectedPipId by remember { mutableStateOf<UUID?>(null) }
    var longPressCoords by remember { mutableStateOf<Pair<Float, Float>?>(null) }

    val regionHandle = region?.handle
    val regionGridX = region?.gridX
    val regionGridY = region?.gridY
    val backdropUrl = remember(regionHandle, regionGridX, regionGridY, mapServerUrl) {
        if (region != null && region.handle != 0L) {
            MapTiles.tileUrl(region.gridX, region.gridY, mapServerUrl)
        } else {
            null
        }
    }

    val effectiveFontScaleValue = currentEffectiveFontScale()
    val largeTypeEnabled = LocalLargeTypeEnabled.current
    val overlayWidthDp = widthOverride ?: if (compact) HUD_MINIMAP_COMPACT_WIDTH else HUD_MINIMAP_STANDARD_WIDTH
    val chromeMetrics = computeMinimapChromeMetrics(
        overlayWidthDp = overlayWidthDp,
        fontScale = effectiveFontScaleValue,
        largeTypeEnabled = largeTypeEnabled,
        densityTokens = look.densityTokens,
        isPanned = state.isPanned,
        topStripHeightDp = LookResolver.toolPanelChromeFor(LocalLinkpointLayout.current.navChrome).topStripHeight,
    )
    val widthModifier = Modifier.width(overlayWidthDp)
    val heightConstraintModifier = if (maxHeightDp.isSpecified) Modifier.heightIn(max = maxHeightDp) else Modifier
    val radarCanvasSize = canvasSizeOverride ?: if (compact) HUD_MINIMAP_COMPACT_CANVAS else HUD_MINIMAP_STANDARD_CANVAS

    val miniMapLabel = stringResource(ViewerResourceBridge.stringResByName("world_tools_minimap"))
    val panNorthLabel = stringResource(ViewerResourceBridge.stringResByName("world_map_pan_north_cd"))
    val panSouthLabel = stringResource(ViewerResourceBridge.stringResByName("world_map_pan_south_cd"))
    val panEastLabel = stringResource(ViewerResourceBridge.stringResByName("world_map_pan_east_cd"))
    val panWestLabel = stringResource(ViewerResourceBridge.stringResByName("world_map_pan_west_cd"))
    val maskedResidentName = stringResource(FeatureSocialR.string.world_minimap_masked_resident_name)
    val stepPan: (stepRight: Float, stepUp: Float) -> Unit = { stepRight, stepUp ->
        val (nextX, nextY) = MiniMapNavigation.applyStepPan(
            selfPos = currentSelfPosState.value,
            currentPanOffsetX = currentPanOffsetX,
            currentPanOffsetY = currentPanOffsetY,
            stepRight = stepRight,
            stepUp = stepUp,
            spanMeters = currentSpanMeters,
            rotateWithCamera = currentRotateWithCamera,
            cameraYawRad = currentCameraYawRadState.value,
        )
        currentOnPan(nextX, nextY)
    }
    val onPanNorth: () -> Unit = { stepPan(0f, 1f) }
    val onPanSouth: () -> Unit = { stepPan(0f, -1f) }
    val onPanEast: () -> Unit = { stepPan(1f, 0f) }
    val onPanWest: () -> Unit = { stepPan(-1f, 0f) }

    if (collapsedToPill) {
        WorldMinimapCollapsedPill(
            stackCollapsedHeader = chromeMetrics.stackCollapsedHeader,
            selfPosState = selfPosState,
            rlvaCanShowLocation = rlvaCanShowLocation,
            headerFocusRequester = headerFocusRequester,
            miniMapLabel = miniMapLabel,
            onClose = onClose,
            modifier = modifier
                .onFocusChanged { panelHasFocus = it.hasFocus }
                .then(widthModifier)
                .then(heightConstraintModifier),
        )
        return
    }

    val terrainRawBitmap: Bitmap? = if (backdropUrl == null && terrainTileBitmapFlow != null) {
        terrainTileBitmapFlow.collectAsStateWithLifecycle().value
    } else {
        null
    }
    val terrainBitmap: ImageBitmap? = remember(terrainRawBitmap) {
        terrainRawBitmap?.asImageBitmap()
    }

    val stackExpandedHeader = chromeMetrics.stackExpandedHeader

    val context = LocalContext.current
    val minimapLabels = MinimapAccessibility.localizedCanvasSemanticsLabels()
    val accessibilitySnapshotState = remember(context, quantizedSelfPosState, pipsState, rlvaCanShowLocation, state.spanLabel, state.rotateWithCamera, state.activeWaypoint) {
        derivedStateOf {
            val qPos = quantizedSelfPosState.value
            val quantizedVec = Vec3(qPos.x.toFloat(), qPos.y.toFloat(), qPos.z.toFloat())
            val pips = pipsState.value
            val nearestPip = MinimapAccessibility.findNearestPip(pips, quantizedVec)
            val friendCount = pips.count { it.relationship == MiniMapRelationshipKind.FRIEND }
            val blockedCount = pips.count { it.relationship == MiniMapRelationshipKind.BLOCKED }
            val description = MinimapAccessibility.formatContentDescription(
                selfPos = quantizedVec,
                rlvaCanShowLocation = rlvaCanShowLocation,
                pipCount = pips.size,
                zoomLabel = state.spanLabel,
                friendCount = friendCount,
                blockedCount = blockedCount,
            ).asString(context)
            val stateDescription = MinimapAccessibility.formatStateDescription(
                rotateWithCamera = state.rotateWithCamera,
                activeWaypoint = state.activeWaypoint,
                rlvaCanShowLocation = rlvaCanShowLocation,
                cameraUpLabel = context.getString(FeatureSocialR.string.world_minimap_state_camera_up),
                northUpLabel = context.getString(FeatureSocialR.string.world_minimap_state_north_up),
                formatWithWaypoint = { orientation, target ->
                    context.getString(FeatureSocialR.string.world_minimap_state_with_waypoint, orientation, target)
                },
                formatWithWaypointActive = { orientation ->
                    context.getString(FeatureSocialR.string.world_minimap_state_with_waypoint_active, orientation)
                },
            )
            MinimapAccessibilitySnapshot(
                nearestPip = nearestPip,
                description = description,
                stateDescription = stateDescription,
            )
        }
    }

    ThemedHudSurface(
        modifier = modifier
            .onFocusChanged { panelHasFocus = it.hasFocus }
            .then(widthModifier)
            .then(heightConstraintModifier)
            .semantics { paneTitle = miniMapLabel }
            .testTag("world_minimap_overlay"),
        accentColor = cs.primary,
        showTopStrip = true,
    ) {
        BoxWithConstraints {
            val verticalPadding = LocalLinkpointDensity.current.menuItemVerticalPadding
            val chromeBudgetDp = if (stackExpandedHeader) 220.dp else 132.dp
            val effectiveRadarCanvasSize = if (maxHeight.value.isFinite() && maxHeight < radarCanvasSize + chromeBudgetDp) {
                (maxHeight - chromeBudgetDp).coerceIn(48.dp, radarCanvasSize)
            } else {
                radarCanvasSize
            }
            val needsCompactScroll = maxHeight.value.isFinite() &&
                (maxHeight <= effectiveRadarCanvasSize + chromeBudgetDp || longPressCoords != null)
            Column(
                modifier = Modifier
                    .then(if (needsCompactScroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                    .padding(verticalPadding),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                MinimapExpandedHeader(
                    stackExpandedHeader = stackExpandedHeader,
                    state = state,
                    selfPosState = selfPosState,
                    rlvaCanShowLocation = rlvaCanShowLocation,
                    headerFocusRequester = headerFocusRequester,
                    onToggleChatRings = onToggleChatRings,
                    onToggleWhisperRing = onToggleWhisperRing,
                    onToggleChatRing = onToggleChatRing,
                    onToggleShoutRing = onToggleShoutRing,
                    onToggleAutoCenter = onToggleAutoCenter,
                    onRecenter = onRecenter,
                    onPanNorth = onPanNorth,
                    onPanSouth = onPanSouth,
                    onPanEast = onPanEast,
                    onPanWest = onPanWest,
                    onStopTracking = onStopTracking,
                    hasMarkedAvatars = avatarMarkColors.isNotEmpty(),
                    onClearAllAvatarMarkColors = onClearAllAvatarMarkColors,
                    onToggleShowObjects = onToggleShowObjects,
                    onToggleShowPropertyLines = onToggleShowPropertyLines,
                    onToggleShowParcelsForSale = onToggleShowParcelsForSale,
                    onOpenAboutLand = onOpenAboutLand,
                    onOpenWorldMap = onOpenWorldMap,
                    onClose = onClose,
                )

                val navChrome = LocalLinkpointLayout.current.navChrome
                val highContrast = rememberHighContrastEnabled()
                val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
                LaunchedEffect(isPinchZoomActive, reducedMotion) {
                    if (isPinchZoomActive) {
                        showPinchScalePill = true
                    } else if (showPinchScalePill) {
                        delay(if (reducedMotion) 250L else 600L)
                        showPinchScalePill = false
                    }
                }
                val isBrutalist = look.chromeProfile == ChromeProfile.BRUTALIST
                val radarProfile = LookResolver.radarChromeProfileFor(navChrome)
                val isPipBoyScope = radarProfile.perimeterStyle == RadarPerimeterStyle.PIP_BOY_SCOPE
                val isPipBoyRings = radarProfile.ringStyle == RadarRingStyle.PIP_BOY
                val radarBackdropColor = if (isPipBoyScope) cs.background else cs.surfaceContainerLow
                val radarChromeTokens = remember(
                    navChrome,
                    cs,
                    lp,
                    reducedMotion,
                    highContrast,
                    isBrutalist,
                    radarBackdropColor,
                ) {
                    resolveMinimapRadarChromeTokens(
                        navChrome = navChrome,
                        colorScheme = cs,
                        extra = lp,
                        reducedMotion = reducedMotion,
                        highContrast = highContrast,
                        brutalist = isBrutalist,
                        radarSurfaceColor = radarBackdropColor,
                    )
                }
                val maxPanExclusionHeightPx = with(LocalDensity.current) { MINIMAP_PAN_EXCLUSION_MAX_HEIGHT.toPx() }
                Box(
                    modifier = Modifier
                        .size(effectiveRadarCanvasSize)
                        .align(Alignment.CenterHorizontally)
                        .clip(look.tileShape)
                        .background(pipBoyMapBackdropColor(isPipBoy = isPipBoyScope, background = cs.background))
                        .systemGestureExclusion { layoutCoordinates ->
                            resolveMinimapPanExclusionRect(
                                canvasSize = layoutCoordinates.size,
                                maxVerticalHeightPx = maxPanExclusionHeightPx,
                            )
                        }
                        .linkpointDpadCapture(
                            shape = look.tileShape,
                            onNavigationKeyEvent = { event ->
                                if (event.isShiftPressed &&
                                    event.type == KeyEventType.KeyDown &&
                                    (event.key == Key.Enter || event.key == Key.Spacebar || event.key == Key.DirectionCenter)
                                ) {
                                    MinimapAccessibility.handleMinimapKeyEvent(
                                        key = event.key,
                                        type = event.type,
                                        isShiftPressed = true,
                                        onWalk = {},
                                        onTeleport = {
                                            val target = accessibilitySnapshotState.value.nearestPip
                                            if (target != null) {
                                                if (onTeleportToAvatar != null) {
                                                    onTeleportToAvatar(target)
                                                } else {
                                                    onLongPressTeleport(target.x, target.y)
                                                }
                                            } else {
                                                onLongPressTeleport(
                                                    MinimapAccessibility.REGION_CENTER_COORD,
                                                    MinimapAccessibility.REGION_CENTER_COORD,
                                                )
                                            }
                                        },
                                    )
                                } else {
                                    false
                                }
                            },
                            onCapturedKeyEvent = { event ->
                                MinimapAccessibility.handleMinimapKeyEvent(
                                    key = event.key,
                                    type = event.type,
                                    isShiftPressed = event.isShiftPressed,
                                    onWalk = {
                                        val target = accessibilitySnapshotState.value.nearestPip
                                        if (target != null) {
                                            onTapWalk(target.x, target.y)
                                        } else {
                                            onTapWalk(
                                                MinimapAccessibility.REGION_CENTER_COORD,
                                                MinimapAccessibility.REGION_CENTER_COORD,
                                            )
                                        }
                                    },
                                    onTeleport = {
                                        val target = accessibilitySnapshotState.value.nearestPip
                                        if (target != null) {
                                            if (onTeleportToAvatar != null) {
                                                onTeleportToAvatar(target)
                                            } else {
                                                onLongPressTeleport(target.x, target.y)
                                            }
                                        } else {
                                            onLongPressTeleport(
                                                MinimapAccessibility.REGION_CENTER_COORD,
                                                MinimapAccessibility.REGION_CENTER_COORD,
                                            )
                                        }
                                    },
                                    onPanNorth = onPanNorth,
                                    onPanSouth = onPanSouth,
                                    onPanEast = onPanEast,
                                    onPanWest = onPanWest,
                                )
                            },
                        )
                        .semantics {
                            val snapshot = accessibilitySnapshotState.value
                            MinimapAccessibility.buildMinimapCanvasSemantics(
                                description = snapshot.description,
                                state = snapshot.stateDescription,
                                nearestPip = snapshot.nearestPip,
                                onWalkToCenter = { onTapWalk(MinimapAccessibility.REGION_CENTER_COORD, MinimapAccessibility.REGION_CENTER_COORD) },
                                onTeleportToCenter = { onLongPressTeleport(MinimapAccessibility.REGION_CENTER_COORD, MinimapAccessibility.REGION_CENTER_COORD) },
                                onWalkToNearest = { pip -> onTapWalk(pip.x, pip.y) },
                                onTeleportToNearest = { pip ->
                                    if (onTeleportToAvatar != null) {
                                        onTeleportToAvatar(pip)
                                    } else {
                                        onLongPressTeleport(pip.x, pip.y)
                                    }
                                },
                                rlvaCanShowNames = rlvaCanShowNames,
                                onSelectNearest = { pip -> selectedPipId = pip.id },
                                labels = minimapLabels,
                                maskedResidentName = maskedResidentName,
                                panNorthLabel = panNorthLabel,
                                panSouthLabel = panSouthLabel,
                                panEastLabel = panEastLabel,
                                panWestLabel = panWestLabel,
                                onPanNorth = onPanNorth,
                                onPanSouth = onPanSouth,
                                onPanEast = onPanEast,
                                onPanWest = onPanWest,
                                performUiAudio = { currentPerformUiAudio(it) },
                            ).invoke(this)
                        }
                        .pointerInput(Unit) {
                            val touchSlop = viewConfiguration.touchSlop
                            awaitEachGesture {
                                var activeSpan = currentSpanMeters
                                var activePanX = currentPanOffsetX
                                var activePanY = currentPanOffsetY
                                var accumulatedZoom = 1f
                                var accumulatedPan = Offset.Zero
                                var pastTouchSlop = false
                                var didPinch = false
                                val _ = awaitFirstDown(requireUnconsumed = false)
                                try {
                                    do {
                                        val event = awaitPointerEvent()
                                        val canceled = event.changes.any { it.isConsumed }
                                        if (!canceled) {
                                            val zoomChange = event.calculateZoom()
                                            val panChange = event.calculatePan()
                                            val pressedCount = event.changes.count { it.pressed }
                                            if (!pastTouchSlop) {
                                                accumulatedZoom *= zoomChange
                                                accumulatedPan += panChange
                                                val centroidSize = event.calculateCentroidSize(useCurrent = false)
                                                val zoomMotion = abs(1f - accumulatedZoom) * centroidSize
                                                val panMotion = accumulatedPan.getDistance()
                                                if (zoomMotion > touchSlop || panMotion > touchSlop) {
                                                    pastTouchSlop = true
                                                }
                                            }
                                            if (pastTouchSlop) {
                                                val isPinchingStep = pressedCount >= 2 && zoomChange != 1f
                                                if (isPinchingStep) {
                                                    if (!didPinch) {
                                                        didPinch = true
                                                        isPinchZoomActive = true
                                                    }
                                                    val centroid = event.calculateCentroid(useCurrent = true)
                                                    val result = MiniMapNavigation.applyPinchZoom(
                                                        selfPos = currentSelfPosState.value,
                                                        currentSpanMeters = activeSpan,
                                                        currentPanOffsetX = activePanX,
                                                        currentPanOffsetY = activePanY,
                                                        zoomChange = zoomChange,
                                                        centroidPxX = centroid.x,
                                                        centroidPxY = centroid.y,
                                                        canvasWidthPx = size.width.toFloat(),
                                                        canvasHeightPx = size.height.toFloat(),
                                                        rotateWithCamera = currentRotateWithCamera,
                                                        cameraYawRad = currentCameraYawRadState.value,
                                                        panDeltaPxX = panChange.x,
                                                        panDeltaPxY = panChange.y,
                                                    )
                                                    activeSpan = result.spanMeters
                                                    activePanX = result.panOffsetX
                                                    activePanY = result.panOffsetY
                                                    currentOnPinchZoom(
                                                        result.spanMeters,
                                                        result.panOffsetX,
                                                        result.panOffsetY,
                                                    )
                                                    event.changes.forEach { change ->
                                                        if (change.positionChanged()) {
                                                            change.consume()
                                                        }
                                                    }
                                                } else if (panChange != Offset.Zero) {
                                                    val (nextX, nextY) = MiniMapNavigation.applyDragPan(
                                                        selfPos = currentSelfPosState.value,
                                                        currentPanOffsetX = activePanX,
                                                        currentPanOffsetY = activePanY,
                                                        dragDeltaPxX = panChange.x,
                                                        dragDeltaPxY = panChange.y,
                                                        canvasWidthPx = size.width.toFloat(),
                                                        canvasHeightPx = size.height.toFloat(),
                                                        spanMeters = activeSpan,
                                                        rotateWithCamera = currentRotateWithCamera,
                                                        cameraYawRad = currentCameraYawRadState.value,
                                                    )
                                                    activePanX = nextX
                                                    activePanY = nextY
                                                    currentOnPan(nextX, nextY)
                                                    event.changes.forEach { change ->
                                                        if (change.positionChanged()) {
                                                            change.consume()
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    } while (!canceled && event.changes.any { it.pressed })
                                } finally {
                                    if (didPinch) {
                                        isPinchZoomActive = false
                                        currentOnCommitZoomSpan(activeSpan)
                                    }
                                }
                            }
                        }
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onTap = { offset ->
                                    val liveSelfPos = currentSelfPosState.value
                                    val liveCameraYawRad = currentCameraYawRadState.value
                                    val (cx, cy) = MiniMapNavigation.viewportCenter(
                                        selfPos = liveSelfPos,
                                        panOffsetX = currentPanOffsetX,
                                        panOffsetY = currentPanOffsetY,
                                    )
                                    if (longPressCoords != null) {
                                        longPressCoords = null
                                        currentOnDismissInspectedParcel()
                                    }
                                    val pinHandler = currentOnSelectPin
                                    val hitPin = if (pinHandler != null && currentRegionPins.isNotEmpty()) {
                                        MiniMapNavigation.hitTestPin(
                                            pins = currentRegionPins,
                                            tapX = offset.x,
                                            tapY = offset.y,
                                            canvasWidth = size.width.toFloat(),
                                            canvasHeight = size.height.toFloat(),
                                            centerX = cx,
                                            centerY = cy,
                                            spanMeters = currentSpanMeters,
                                            rotateWithCamera = currentRotateWithCamera,
                                            cameraYawRad = liveCameraYawRad,
                                            hitRadiusPx = currentHitRadiusPx,
                                        )
                                    } else {
                                        null
                                    }
                                    if (hitPin != null && pinHandler != null) {
                                        currentPerformUiAudio(UiInteractionSound.BUTTON_TAP)
                                        selectedPipId = null
                                        pinHandler(hitPin)
                                        return@detectTapGestures
                                    }
                                    val hit = MiniMapNavigation.hitTestPip(
                                        pips = currentPipsState.value,
                                        tapX = offset.x,
                                        tapY = offset.y,
                                        canvasWidth = size.width.toFloat(),
                                        canvasHeight = size.height.toFloat(),
                                        centerX = cx,
                                        centerY = cy,
                                        spanMeters = currentSpanMeters,
                                        rotateWithCamera = currentRotateWithCamera,
                                        cameraYawRad = liveCameraYawRad,
                                        hitRadiusPx = currentHitRadiusPx,
                                    )
                                    if (hit != null) {
                                        currentPerformUiAudio(UiInteractionSound.BUTTON_TAP)
                                        selectedPipId = hit.id
                                    } else {
                                        currentPerformUiAudio(UiInteractionSound.BUTTON_TAP)
                                        selectedPipId = null
                                        val u = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                        val v = (offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                                        val (rx, ry) = MiniMapNavigation.normalizedTapToRegionCoord(
                                            u = u,
                                            v = v,
                                            centerX = cx,
                                            centerY = cy,
                                            spanMeters = currentSpanMeters,
                                            rotateWithCamera = currentRotateWithCamera,
                                            cameraYawRad = liveCameraYawRad,
                                        )
                                        currentOnTapWalk(rx, ry)
                                    }
                                },
                                onLongPress = { offset ->
                                    currentPerformUiAudio(UiInteractionSound.BUTTON_TAP)
                                    selectedPipId = null
                                    val liveSelfPos = currentSelfPosState.value
                                    val liveCameraYawRad = currentCameraYawRadState.value
                                    val (cx, cy) = MiniMapNavigation.viewportCenter(
                                        selfPos = liveSelfPos,
                                        panOffsetX = currentPanOffsetX,
                                        panOffsetY = currentPanOffsetY,
                                    )
                                    val u = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                    val v = (offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                                    val (rx, ry) = MiniMapNavigation.normalizedTapToRegionCoord(
                                        u = u,
                                        v = v,
                                        centerX = cx,
                                        centerY = cy,
                                        spanMeters = currentSpanMeters,
                                        rotateWithCamera = currentRotateWithCamera,
                                        cameraYawRad = liveCameraYawRad,
                                    )
                                    if (currentOnLongPressInspectParcel != null || currentOnLongPressDropPin != null) {
                                        longPressCoords = rx to ry
                                        currentOnLongPressInspectParcel?.invoke(rx, ry)
                                    } else {
                                        currentOnLongPressTeleport(rx, ry)
                                    }
                                },
                            )
                        }
                        .testTag("minimap_canvas"),
                ) {
                    WorldMinimapCanvasLayers(
                        state = state,
                        selfPosState = selfPosState,
                        cameraYawRadState = cameraYawRadState,
                        pipsState = pipsState,
                        selectedPipId = selectedPipId,
                        inspectedCoords = longPressCoords,
                        parcelOverlay = parcelOverlay,
                        parcelOverlaySnapshot = parcelOverlaySnapshot,
                        sceneObjectsState = sceneObjectsState,
                        chatRanges = chatRanges,
                        terrainBitmap = terrainBitmap,
                        backdropUrl = backdropUrl,
                        mapTileLoader = mapTileLoader,
                        showLandOwners = showLandOwners,
                        showPropertyLines = showPropertyLines,
                        trimSignalFlow = trimSignalFlow,
                        deviceTier = deviceTier,
                        perfProbe = perfProbe,
                        isPipBoyScope = isPipBoyScope,
                        isPipBoyRings = isPipBoyRings,
                        radarChromeTokens = radarChromeTokens,
                        radarBackdropColor = radarBackdropColor,
                        highContrast = highContrast,
                        reducedMotion = reducedMotion,
                        showPinchScalePill = showPinchScalePill,
                    )
                }

                longPressCoords?.let { coords ->
                    WorldMinimapParcelInspectionSlot(
                        coords = coords,
                        inspectedParcel = inspectedParcel,
                        inspectedParcelLoading = inspectedParcelLoading,
                        inspectedParcelOwnerName = inspectedParcelOwnerName,
                        rlvaCanShowLocation = rlvaCanShowLocation,
                        rlvaCanShowNames = rlvaCanShowNames,
                        onOpenAboutLand = onOpenAboutLand,
                        onOpenAboutLandForInspectedParcel = onOpenAboutLandForInspectedParcel,
                        onLongPressTeleport = onLongPressTeleport,
                        onLongPressDropPin = onLongPressDropPin,
                        minimapScale = minimapScale,
                        onDismiss = {
                            longPressCoords = null
                            onDismissInspectedParcel()
                        },
                    )
                }

                MinimapBottomControls(
                    state = state,
                    stackBottomControls = chromeMetrics.stackBottomControls,
                    onRecenter = onRecenter,
                    onCycleZoom = onCycleZoom,
                    onToggleRotate = onToggleRotate,
                    minimapScale = minimapScale,
                )

                WorldMinimapHintLine(showHintLine = showHintLine)
            }

            val activeSelectedPipId = selectedPipId
            if (activeSelectedPipId != null) {
                WorldMinimapSelectedPipOverlay(
                    selectedPipId = activeSelectedPipId,
                    pipsState = pipsState,
                    selfPosState = selfPosState,
                    trackedAvatarId = state.trackedAvatarId,
                    rlvaCanShowNames = rlvaCanShowNames,
                    rlvaCanShowLocation = rlvaCanShowLocation,
                    onTapWalk = onTapWalk,
                    onLongPressTeleport = onLongPressTeleport,
                    onTeleportToAvatar = onTeleportToAvatar,
                    onFocusAvatar = onFocusAvatar,
                    onOpenProfile = onOpenProfile,
                    onStartIm = onStartIm,
                    onStartTracking = onStartTracking,
                    onStopTracking = onStopTracking,
                    avatarMarkColors = avatarMarkColors,
                    onSetAvatarMarkColor = onSetAvatarMarkColor,
                    onClearAvatarMarkColor = onClearAvatarMarkColor,
                    minimapScale = minimapScale,
                    onDismiss = { selectedPipId = null },
                )
            }
        }
    }
}

@Composable
private fun BoxScope.WorldMinimapSelectedPipOverlay(
    selectedPipId: UUID,
    pipsState: State<List<MiniMapAvatarPip>>,
    selfPosState: State<Vec3>,
    trackedAvatarId: UUID?,
    rlvaCanShowNames: Boolean,
    rlvaCanShowLocation: Boolean,
    onTapWalk: (Float, Float) -> Unit,
    onLongPressTeleport: (Float, Float) -> Unit,
    onTeleportToAvatar: ((MiniMapAvatarPip) -> Unit)?,
    onFocusAvatar: (MiniMapAvatarPip) -> Unit,
    onOpenProfile: (MiniMapAvatarPip) -> Unit,
    onStartIm: (MiniMapAvatarPip) -> Unit,
    onStartTracking: (MiniMapAvatarPip) -> Unit,
    onStopTracking: () -> Unit,
    avatarMarkColors: Map<UUID, MiniMapMarkColor>,
    onSetAvatarMarkColor: (UUID, MiniMapMarkColor) -> Unit,
    onClearAvatarMarkColor: (UUID) -> Unit,
    minimapScale: Float,
    onDismiss: () -> Unit,
) {
    Box(
        modifier = Modifier
            .matchParentSize()
            .padding(LocalLinkpointDensity.current.compactSpacing),
        contentAlignment = Alignment.BottomCenter,
    ) {
        MinimapSelectedPipCallout(
            selectedPipId = selectedPipId,
            pipsState = pipsState,
            selfPosState = selfPosState,
            trackedAvatarId = trackedAvatarId,
            rlvaCanShowNames = rlvaCanShowNames,
            rlvaCanShowLocation = rlvaCanShowLocation,
            onTapWalk = onTapWalk,
            onLongPressTeleport = onLongPressTeleport,
            onTeleportToAvatar = onTeleportToAvatar,
            onFocusAvatar = onFocusAvatar,
            onOpenProfile = onOpenProfile,
            onStartIm = onStartIm,
            onStartTracking = onStartTracking,
            onStopTracking = onStopTracking,
            avatarMarkColors = avatarMarkColors,
            onSetAvatarMarkColor = onSetAvatarMarkColor,
            onClearAvatarMarkColor = onClearAvatarMarkColor,
            onDismiss = onDismiss,
            minimapScale = minimapScale,
        )
    }
}

@Composable
private fun ColumnScope.WorldMinimapHintLine(showHintLine: Boolean) {
    if (!showHintLine) return
    Text(
        text = stringResource(ViewerResourceBridge.stringResByName("world_world_minimap_tap_walk_hold_tp")),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.align(Alignment.CenterHorizontally),
    )
}

@Composable
private fun BoxScope.WorldMinimapCanvasLayers(
    state: MiniMapState,
    selfPosState: State<Vec3>,
    cameraYawRadState: State<Float>,
    pipsState: State<List<MiniMapAvatarPip>>,
    selectedPipId: UUID?,
    inspectedCoords: Pair<Float, Float>?,
    parcelOverlay: ParcelOverlayGrid,
    parcelOverlaySnapshot: ParcelOverlaySnapshot?,
    sceneObjectsState: State<List<MiniMapObjectDot>>,
    chatRanges: MiniMapChatRanges,
    terrainBitmap: ImageBitmap?,
    backdropUrl: String?,
    mapTileLoader: MapTileLoader?,
    showLandOwners: Boolean,
    showPropertyLines: Boolean,
    trimSignalFlow: StateFlow<Long>?,
    deviceTier: DeviceTier,
    perfProbe: MinimapPerfProbe?,
    isPipBoyScope: Boolean,
    isPipBoyRings: Boolean,
    radarChromeTokens: MinimapRadarChromeTokens,
    radarBackdropColor: Color,
    highContrast: Boolean,
    reducedMotion: Boolean,
    showPinchScalePill: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val mapPalette = remember(lp, highContrast) { lp.mapCartographicPalette(highContrast = highContrast) }
    val backdropModifier = Modifier
        .fillMaxSize()
        .graphicsLayer {
            val liveSelfPos = selfPosState.value
            val (cx, cy) = MiniMapNavigation.viewportCenter(
                selfPos = liveSelfPos,
                panOffsetX = state.panOffsetX,
                panOffsetY = state.panOffsetY,
            )
            val backdropTransform = MiniMapNavigation.computeBackdropTransform(
                centerX = cx,
                centerY = cy,
                spanMeters = state.effectiveSpanMeters,
                rotateWithCamera = state.rotateWithCamera,
                cameraYawRad = cameraYawRadState.value,
            )
            transformOrigin = TransformOrigin.Center
            scaleX = backdropTransform.scale
            scaleY = backdropTransform.scale
            rotationZ = backdropTransform.rotationDeg
            translationX = backdropTransform.translationFractionX * size.width
            translationY = backdropTransform.translationFractionY * size.height
        }
    if (terrainBitmap != null) {
        Image(
            bitmap = terrainBitmap,
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = backdropModifier,
        )
    }
    if (backdropUrl != null && mapTileLoader != null) {
        MapTileImage(backdropUrl, mapTileLoader, ContentScale.FillBounds, backdropModifier)
    }
    if (parcelOverlaySnapshot != null && parcelOverlaySnapshot.hasData && (showLandOwners || showPropertyLines)) {
        val parcelOverlayCache = remember { MinimapParcelOverlayCache() }
        var trimEpoch by remember { mutableIntStateOf(0) }
        DisposableEffect(parcelOverlayCache) {
            onDispose {
                parcelOverlayCache.clear()
                perfProbe?.let { it.parcelOverlayClears++ }
            }
        }
        LaunchedEffect(trimSignalFlow, parcelOverlayCache) {
            trimSignalFlow?.drop(1)?.collect {
                parcelOverlayCache.clear()
                perfProbe?.let { it.parcelOverlayClears++ }
                trimEpoch++
            }
        }
        val zoomScale = MiniMapNavigation.REGION_SIZE_METERS / state.effectiveSpanMeters
        Box(
            modifier = backdropModifier
                .testTag("minimap_parcel_overlay")
                .drawWithCache {
                    val widthPx = size.width.roundToInt()
                    val heightPx = size.height.roundToInt()
                    val cachedBitmap = if (trimEpoch >= 0) {
                        parcelOverlayCache.getOrRender(
                            snapshot = parcelOverlaySnapshot,
                            showLandOwners = showLandOwners,
                            showPropertyLines = showPropertyLines,
                            zoomScale = zoomScale,
                            widthPx = widthPx,
                            heightPx = heightPx,
                            density = this,
                            layoutDirection = layoutDirection,
                            deviceTier = deviceTier,
                            onGridRender = { perfProbe?.let { it.parcelGridRenders++ } },
                        )
                    } else {
                        null
                    }
                    onDrawBehind {
                        perfProbe?.let { it.parcelOverlayDraws++ }
                        if (
                            cachedBitmap != null &&
                            !cachedBitmap.asAndroidBitmap().isRecycled &&
                            widthPx > 0 &&
                            heightPx > 0
                        ) {
                            drawImage(
                                image = cachedBitmap,
                                dstSize = IntSize(widthPx, heightPx),
                            )
                        }
                    }
                },
        )
    }
    PipBoyMapTerrainScrimOverlay(
        isPipBoy = isPipBoyScope,
        background = cs.background,
        defaultScrimColor = mapPalette.overlayScrim.copy(alpha = MINIMAP_OVERLAY_SCRIM_ALPHA),
        isLight = lp.isLight,
    )

    WorldMinimapRadarCanvas(
        state = state,
        selfPosState = selfPosState,
        cameraYawRadState = cameraYawRadState,
        pipsState = pipsState,
        selectedPipId = selectedPipId,
        inspectedCoords = inspectedCoords,
        parcelOverlay = parcelOverlay,
        sceneObjectsState = sceneObjectsState,
        chatRanges = chatRanges,
        isPipBoyRings = isPipBoyRings,
        radarChromeTokens = radarChromeTokens,
        radarBackdropColor = radarBackdropColor,
        highContrast = highContrast,
    )

    val effectiveMotion = rememberEffectiveLinkpointMotion(reducedMotionOverride = reducedMotion)
    androidx.compose.animation.AnimatedVisibility(
        visible = showPinchScalePill,
        enter = effectiveMotion.bannerEnterTransition(),
        exit = effectiveMotion.bannerExitTransition(),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .padding(top = LocalLinkpointDensity.current.compactSpacing),
    ) {
        ThemedHudSurface(
            accentColor = cs.primary,
            containerColorOverride = cs.hudOverlaySurface(look),
            shapeOverride = look.badgeShape,
            showTopStrip = false,
            modifier = Modifier.testTag("minimap_pinch_scale_pill"),
        ) {
            Text(
                text = state.spanLabel,
                style = MaterialTheme.typography.labelSmall,
                color = cs.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(
                    horizontal = LocalLinkpointDensity.current.compactSpacing,
                    vertical = 2.dp,
                ),
            )
        }
    }
}

@Composable
private fun WorldMinimapParcelInspectionSlot(
    coords: Pair<Float, Float>,
    inspectedParcel: ParcelInfo?,
    inspectedParcelLoading: Boolean,
    inspectedParcelOwnerName: String?,
    rlvaCanShowLocation: Boolean,
    rlvaCanShowNames: Boolean,
    onOpenAboutLand: () -> Unit,
    onOpenAboutLandForInspectedParcel: ((ParcelInfo?) -> Unit)?,
    onLongPressTeleport: (Float, Float) -> Unit,
    onLongPressDropPin: ((Float, Float) -> Unit)?,
    minimapScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    onDismiss: () -> Unit,
) {
    val (lpx, lpy) = coords
    MinimapParcelInspectionCallout(
        coords = coords,
        inspectedParcel = inspectedParcel,
        inspectedParcelLoading = inspectedParcelLoading,
        inspectedParcelOwnerName = inspectedParcelOwnerName,
        rlvaCanShowLocation = rlvaCanShowLocation,
        rlvaCanShowNames = rlvaCanShowNames,
        onOpenAboutLand = {
            val resolved = if (inspectedParcelLoading) null else inspectedParcel
            onDismiss()
            val parcelHandler = onOpenAboutLandForInspectedParcel
            if (parcelHandler != null) {
                parcelHandler(resolved)
            } else {
                onOpenAboutLand()
            }
        },
        onTeleportHere = {
            onDismiss()
            onLongPressTeleport(lpx, lpy)
        },
        onDropPinHere = onLongPressDropPin?.let { handler ->
            {
                onDismiss()
                handler(lpx, lpy)
            }
        },
        onDismiss = onDismiss,
        minimapScale = minimapScale,
    )
}

@Composable
private fun WorldMinimapCollapsedPill(
    stackCollapsedHeader: Boolean,
    selfPosState: State<Vec3>,
    rlvaCanShowLocation: Boolean,
    headerFocusRequester: FocusRequester,
    miniMapLabel: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    ThemedHudSurface(
        modifier = modifier
            .defaultMinSize(minHeight = HUD_MINIMAP_COLLAPSED_PILL_HEIGHT)
            .semantics { paneTitle = miniMapLabel }
            .testTag("world_minimap_overlay"),
        accentColor = cs.primary,
        // Collapsed pill budget has no room for the decorative top strip;
        // rendering it squeezed the 48dp close button below touch target.
        showTopStrip = false,
    ) {
        if (stackCollapsedHeader) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                MinimapCoordinateHeader(
                    selfPosState = selfPosState,
                    rlvaCanShowLocation = rlvaCanShowLocation,
                    headerFocusRequester = headerFocusRequester,
                    compactVerticalPadding = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedIconButton(
                        onClick = onClose,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("minimap_close_button"),
                    ) {
                        Icon(LinkpointIcons.Action.Close, contentDescription = stringResource(FeatureSocialR.string.world_minimap_close_cd), modifier = Modifier.size(18.dp))
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = LocalLinkpointDensity.current.listSpacing, end = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MinimapCoordinateHeader(
                    selfPosState = selfPosState,
                    rlvaCanShowLocation = rlvaCanShowLocation,
                    headerFocusRequester = headerFocusRequester,
                    modifier = Modifier.weight(1f, fill = false),
                )
                ThemedIconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("minimap_close_button"),
                ) {
                    Icon(LinkpointIcons.Action.Close, contentDescription = stringResource(FeatureSocialR.string.world_minimap_close_cd), modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun WorldMinimapRadarCanvas(
    state: MiniMapState,
    selfPosState: State<Vec3>,
    cameraYawRadState: State<Float>,
    pipsState: State<List<MiniMapAvatarPip>>,
    selectedPipId: UUID?,
    inspectedCoords: Pair<Float, Float>?,
    parcelOverlay: ParcelOverlayGrid,
    sceneObjectsState: State<List<MiniMapObjectDot>>,
    chatRanges: MiniMapChatRanges,
    isPipBoyRings: Boolean,
    radarChromeTokens: MinimapRadarChromeTokens,
    radarBackdropColor: Color,
    highContrast: Boolean,
) {
    val perfProbe = LocalMinimapPerfProbe.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val ambientHighContrast = LocalHighContrastEnabled.current
    val mapPalette = remember(lp, ambientHighContrast) { lp.mapCartographicPalette(highContrast = ambientHighContrast) }
    val parcelGeometry = remember(parcelOverlay.revision) {
        MiniMapNavigation.buildParcelGeometry(parcelOverlay)
    }
    val haloColor = cs.background
    val colorVisionMode = app.linkpoint.viewer.theme.LocalColorVisionMode.current
    val friendColor = lp.ok
    val blockedColor = if (colorVisionMode.isActive) cs.error else cs.outlineVariant
    val residentColor = cs.secondary
    val radarColors = rememberMinimapRadarContrastColors(
        colorScheme = cs,
        extra = lp,
        mapPalette = mapPalette,
        radarSurfaceColor = radarBackdropColor,
    )
    val pipBoyShoutRingColor = remember(radarColors, cs.background, highContrast) {
        resolvePipBoyMinimapRingColor(
            ringColor = radarColors.shoutRingColor,
            preferredAlpha = PIP_BOY_SHOUT_RING_ALPHA,
            ringHalo = radarColors.shoutRingHalo,
            minimapBackdrop = cs.background,
            highContrast = highContrast,
        )
    }
    val pipBoyWhisperRingColor = remember(radarColors, cs.background, highContrast) {
        resolvePipBoyMinimapRingColor(
            ringColor = radarColors.whisperRingColor,
            preferredAlpha = PIP_BOY_WHISPER_RING_ALPHA,
            ringHalo = radarColors.whisperRingHalo,
            minimapBackdrop = cs.background,
            highContrast = highContrast,
        )
    }
    val forSaleFillColor = lp.warn.copy(alpha = 0.34f)
    val auctionFillColor = cs.tertiary.copy(alpha = 0.34f)
    val resolvedRegionPinColors = remember(state.regionPins, haloColor, highContrast) {
        if (state.regionPins.isEmpty()) {
            emptyList()
        } else {
            val byArgb = HashMap<Int, SpatialPinMarkerColors>(4)
            List(state.regionPins.size) { index ->
                val argb = state.regionPins[index].colorArgb
                byArgb.getOrPut(argb) {
                    resolveSpatialPinMarkerColors(
                        pinColorArgb = argb,
                        haloBackdrop = haloColor,
                        highContrast = highContrast,
                    )
                }
            }
        }
    }
    val shoutDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(6f, 4f), 0f) }
    val whisperDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(3f, 3f), 0f) }
    val shoutHaloStroke = remember(shoutDashEffect) { Stroke(width = 3.25f, pathEffect = shoutDashEffect) }
    val shoutStroke = remember(shoutDashEffect) { Stroke(width = 1.25f, pathEffect = shoutDashEffect) }
    val chatHaloStroke = remember { Stroke(width = 3.4f) }
    val chatStroke = remember { Stroke(width = 1.4f) }
    val whisperHaloStroke = remember(whisperDashEffect) { Stroke(width = 3.25f, pathEffect = whisperDashEffect) }
    val whisperStroke = remember(whisperDashEffect) { Stroke(width = 1.25f, pathEffect = whisperDashEffect) }
    val fovConeHaloStroke = remember { Stroke(width = 3.25f) }
    val fovConeOutlineStroke = remember { Stroke(width = 1.4f) }
    val trackingReticleHaloStroke = remember { Stroke(width = 3.6f) }
    val trackingReticleStroke = remember { Stroke(width = 2f) }
    val scratchForSaleQuadPath = remember { Path() }
    val scratchConePath = remember { Path() }
    val scratchPipHaloPath = remember { Path() }
    val scratchPipFillPath = remember { Path() }
    Canvas(modifier = Modifier.fillMaxSize()) {
        perfProbe?.let { it.radarCanvasDraws++ }
        val w = size.width
        val h = size.height
        val liveSelfPos = selfPosState.value
        val liveCameraYawRad = cameraYawRadState.value
        val (viewCenterX, viewCenterY) = MiniMapNavigation.viewportCenter(
            selfPos = liveSelfPos,
            panOffsetX = state.panOffsetX,
            panOffsetY = state.panOffsetY,
        )
        val pips = pipsState.value
        val selectedId = selectedPipId
        val spanMeters = state.effectiveSpanMeters
        val (selfU, selfV) = MiniMapNavigation.projectToNormalized(
            worldX = liveSelfPos.x,
            worldY = liveSelfPos.y,
            centerX = viewCenterX,
            centerY = viewCenterY,
            spanMeters = spanMeters,
            rotateWithCamera = state.rotateWithCamera,
            cameraYawRad = liveCameraYawRad,
        )
        val selfPt = Offset(selfU * w, selfV * h)

        // 2D Parcels for Sale / Auction overlay (rotated quad per 4m cell)
        if (state.showParcelsForSale && parcelGeometry.forSaleCells.isNotEmpty()) {
            for (cell in parcelGeometry.forSaleCells) {
                val (u1, v1) = MiniMapNavigation.projectToNormalized(
                    cell.westX,
                    cell.southY,
                    viewCenterX,
                    viewCenterY,
                    spanMeters,
                    state.rotateWithCamera,
                    liveCameraYawRad,
                )
                val (u2, v2) = MiniMapNavigation.projectToNormalized(
                    cell.eastX,
                    cell.southY,
                    viewCenterX,
                    viewCenterY,
                    spanMeters,
                    state.rotateWithCamera,
                    liveCameraYawRad,
                )
                val (u3, v3) = MiniMapNavigation.projectToNormalized(
                    cell.eastX,
                    cell.northY,
                    viewCenterX,
                    viewCenterY,
                    spanMeters,
                    state.rotateWithCamera,
                    liveCameraYawRad,
                )
                val (u4, v4) = MiniMapNavigation.projectToNormalized(
                    cell.westX,
                    cell.northY,
                    viewCenterX,
                    viewCenterY,
                    spanMeters,
                    state.rotateWithCamera,
                    liveCameraYawRad,
                )
                val minU = minOf(u1, u2, u3, u4)
                val maxU = maxOf(u1, u2, u3, u4)
                val minV = minOf(v1, v2, v3, v4)
                val maxV = maxOf(v1, v2, v3, v4)
                if (maxU < 0f || minU > 1f || maxV < 0f || minV > 1f) continue
                scratchForSaleQuadPath.reset()
                scratchForSaleQuadPath.moveTo(u1 * w, v1 * h)
                scratchForSaleQuadPath.lineTo(u2 * w, v2 * h)
                scratchForSaleQuadPath.lineTo(u3 * w, v3 * h)
                scratchForSaleQuadPath.lineTo(u4 * w, v4 * h)
                scratchForSaleQuadPath.close()
                drawPath(scratchForSaleQuadPath, color = if (cell.isAuction) auctionFillColor else forSaleFillColor)
            }
        }

        // 2D Parcel Property Lines (precomputed merged segments)
        if (state.showPropertyLines && parcelGeometry.boundarySegments.isNotEmpty()) {
            for (seg in parcelGeometry.boundarySegments) {
                val (u1, v1) = MiniMapNavigation.projectToNormalized(
                    seg.x1,
                    seg.y1,
                    viewCenterX,
                    viewCenterY,
                    spanMeters,
                    state.rotateWithCamera,
                    liveCameraYawRad,
                )
                val (u2, v2) = MiniMapNavigation.projectToNormalized(
                    seg.x2,
                    seg.y2,
                    viewCenterX,
                    viewCenterY,
                    spanMeters,
                    state.rotateWithCamera,
                    liveCameraYawRad,
                )
                if ((u1 < -0.1f && u2 < -0.1f) || (u1 > 1.1f && u2 > 1.1f) ||
                    (v1 < -0.1f && v2 < -0.1f) || (v1 > 1.1f && v2 > 1.1f)
                ) {
                    continue
                }
                val segStart = Offset(u1 * w, v1 * h)
                val segEnd = Offset(u2 * w, v2 * h)
                drawLine(
                    color = radarColors.propertyLineHalo,
                    start = segStart,
                    end = segEnd,
                    strokeWidth = 3.4f,
                )
                drawLine(
                    color = radarColors.propertyLineColor,
                    start = segStart,
                    end = segEnd,
                    strokeWidth = 1.4f,
                )
            }
        }

        // 2D Scene Objects overlay (culled to visible canvas bounds)
        var drawnObjectDots = 0
        if (state.showObjects) {
            val sceneObjects = sceneObjectsState.value
            for (obj in sceneObjects) {
                val (ou, ov) = MiniMapNavigation.projectToNormalized(
                    worldX = obj.x,
                    worldY = obj.y,
                    centerX = viewCenterX,
                    centerY = viewCenterY,
                    spanMeters = spanMeters,
                    rotateWithCamera = state.rotateWithCamera,
                    cameraYawRad = liveCameraYawRad,
                )
                if (ou !in 0.02f..0.98f || ov !in 0.02f..0.98f) continue
                val dotCenter = Offset(ou * w, ov * h)
                drawCircle(color = radarColors.objectDotHalo, radius = 3.0f, center = dotCenter)
                drawCircle(color = radarColors.objectDotColor, radius = 1.8f, center = dotCenter)
                drawnObjectDots++
            }
        }
        perfProbe?.let { it.lastDrawnObjectDotCount = drawnObjectDots }

        // Shared RadarChromeProfile crosshairs and tactical perimeter accents
        drawMinimapRadarChrome(
            tokens = radarChromeTokens,
            primary = cs.primary,
            secondary = cs.secondary,
            trackOutline = lp.trackOutline,
            reticleHalo = lp.reticleHalo,
            specularHighlight = lp.specularHighlight,
            radarSurfaceColor = radarBackdropColor,
        )

        // Meter-scaled simulator Whisper, Chat, and Shout rings centered on projected user avatar
        if (state.showChatRings) {
            val canvasSpanPx = minOf(w, h)
            if (state.showShoutRing) {
                val shoutPx = MiniMapNavigation.metersToPixels(chatRanges.shoutMeters, canvasSpanPx, spanMeters)
                if (shoutPx > 1f) {
                    val shoutColor = if (isPipBoyRings) {
                        pipBoyShoutRingColor
                    } else {
                        radarColors.shoutRingColor
                    }
                    drawCircle(color = radarColors.shoutRingHalo, radius = shoutPx, center = selfPt, style = shoutHaloStroke)
                    drawCircle(color = shoutColor, radius = shoutPx, center = selfPt, style = shoutStroke)
                }
            }
            if (state.showChatRing) {
                val chatPx = MiniMapNavigation.metersToPixels(chatRanges.sayMeters, canvasSpanPx, spanMeters)
                if (chatPx > 1f) {
                    drawCircle(color = radarColors.chatRingHalo, radius = chatPx, center = selfPt, style = chatHaloStroke)
                    drawCircle(color = radarColors.chatRingColor, radius = chatPx, center = selfPt, style = chatStroke)
                }
            }
            if (state.showWhisperRing) {
                val whisperPx = MiniMapNavigation.metersToPixels(chatRanges.whisperMeters, canvasSpanPx, spanMeters)
                if (whisperPx > 1f) {
                    val whisperColor = if (isPipBoyRings) {
                        pipBoyWhisperRingColor
                    } else {
                        radarColors.whisperRingColor
                    }
                    drawCircle(color = radarColors.whisperRingHalo, radius = whisperPx, center = selfPt, style = whisperHaloStroke)
                    drawCircle(color = whisperColor, radius = whisperPx, center = selfPt, style = whisperStroke)
                }
            }
        }

        // Camera FOV cone centered on projected user avatar
        val coneAngle = if (state.rotateWithCamera) {
            -PI.toFloat() * 0.5f
        } else {
            -liveCameraYawRad
        }
        val coneLen = w * 0.34f
        val halfFov = 0.42f
        scratchConePath.reset()
        scratchConePath.moveTo(selfPt.x, selfPt.y)
        scratchConePath.lineTo(selfPt.x + cos(coneAngle - halfFov) * coneLen, selfPt.y + sin(coneAngle - halfFov) * coneLen)
        scratchConePath.lineTo(selfPt.x + cos(coneAngle + halfFov) * coneLen, selfPt.y + sin(coneAngle + halfFov) * coneLen)
        scratchConePath.close()
        drawPath(scratchConePath, color = radarColors.fovConeFillColor)
        drawPath(scratchConePath, color = radarColors.fovConeOutlineHalo, style = fovConeHaloStroke)
        drawPath(scratchConePath, color = radarColors.fovConeOutlineColor, style = fovConeOutlineStroke)

        // Active Waypoint Beacon
        state.activeWaypoint?.let { wp ->
            val (wu, wv) = MiniMapNavigation.projectToNormalized(
                worldX = wp.x,
                worldY = wp.y,
                centerX = viewCenterX,
                centerY = viewCenterY,
                spanMeters = spanMeters,
                rotateWithCamera = state.rotateWithCamera,
                cameraYawRad = liveCameraYawRad,
            )
            val wpPt = Offset(wu.coerceIn(0.05f, 0.95f) * w, wv.coerceIn(0.05f, 0.95f) * h)
            drawLine(radarColors.waypointLineHalo, selfPt, wpPt, strokeWidth = 3.6f)
            drawLine(radarColors.waypointLineColor, selfPt, wpPt, strokeWidth = 2f)
            drawCircle(radarColors.waypointLineHalo, radius = 6.5f, center = wpPt)
            drawCircle(radarColors.waypointLineColor, radius = 5f, center = wpPt)
        }

        // Persistent 3D Spatial Pin markers
        if (state.regionPins.isNotEmpty()) {
            for (index in state.regionPins.indices) {
                val pin = state.regionPins[index]
                val (pu, pv) = MiniMapNavigation.projectToNormalized(
                    worldX = pin.x,
                    worldY = pin.y,
                    centerX = viewCenterX,
                    centerY = viewCenterY,
                    spanMeters = spanMeters,
                    rotateWithCamera = state.rotateWithCamera,
                    cameraYawRad = liveCameraYawRad,
                )
                if (pu !in 0.02f..0.98f || pv !in 0.02f..0.98f) continue
                val pinPt = Offset(pu * w, pv * h)
                val pinColors = resolvedRegionPinColors[index]
                drawCircle(color = pinColors.haloColor, radius = 6.2f, center = pinPt)
                drawCircle(color = pinColors.fillColor, radius = 4.6f, center = pinPt)
                drawCircle(color = pinColors.innerDotColor, radius = 1.6f, center = pinPt)
            }
        }

        // Live tracked resident indicator line & reticle
        val trackedPip = state.trackedAvatarId?.let { id -> pips.firstOrNull { it.id == id } }
        if (trackedPip != null) {
            val (tu, tv) = MiniMapNavigation.projectToNormalized(
                worldX = trackedPip.x,
                worldY = trackedPip.y,
                centerX = viewCenterX,
                centerY = viewCenterY,
                spanMeters = spanMeters,
                rotateWithCamera = state.rotateWithCamera,
                cameraYawRad = liveCameraYawRad,
            )
            val clampedTrackPt = Offset(tu.coerceIn(0.05f, 0.95f) * w, tv.coerceIn(0.05f, 0.95f) * h)
            drawLine(
                color = radarColors.trackingLineHalo,
                start = selfPt,
                end = clampedTrackPt,
                strokeWidth = 3.6f,
            )
            drawLine(
                color = radarColors.trackingLineColor,
                start = selfPt,
                end = clampedTrackPt,
                strokeWidth = 2f,
            )
            drawCircle(
                color = radarColors.trackingLineHalo,
                radius = 9f,
                center = clampedTrackPt,
                style = trackingReticleHaloStroke,
            )
            drawCircle(
                color = radarColors.trackingLineColor,
                radius = 9f,
                center = clampedTrackPt,
                style = trackingReticleStroke,
            )
        }

        // Relationship- and altitude-coded nearby avatar pips
        drawMiniMapAvatarPips(
            pips = pips,
            selectedId = selectedId,
            viewCenterX = viewCenterX,
            viewCenterY = viewCenterY,
            spanMeters = spanMeters,
            rotateWithCamera = state.rotateWithCamera,
            cameraYawRad = liveCameraYawRad,
            friendColor = friendColor,
            blockedColor = blockedColor,
            residentColor = residentColor,
            haloColor = haloColor,
            scratchPipHaloPath = scratchPipHaloPath,
            scratchPipFillPath = scratchPipFillPath,
            colorVisionMode = colorVisionMode,
            chromeFloor = look.chromeFloor,
        )

        // Inspected parcel reticle at long-press coordinates
        inspectedCoords?.let { (ix, iy) ->
            val (iu, iv) = MiniMapNavigation.projectToNormalized(
                worldX = ix,
                worldY = iy,
                centerX = viewCenterX,
                centerY = viewCenterY,
                zoom = state.zoom,
                rotateWithCamera = state.rotateWithCamera,
                cameraYawRad = liveCameraYawRad,
            )
            if (iu in 0.0f..1.0f && iv in 0.0f..1.0f) {
                val inspectPt = Offset(iu * w, iv * h)
                drawCircle(color = haloColor, radius = 10.5f, center = inspectPt, style = Stroke(width = 3.2f))
                drawCircle(color = cs.secondary, radius = 10.5f, center = inspectPt, style = Stroke(width = 1.6f))
                drawCircle(color = haloColor, radius = 3.6f, center = inspectPt)
                drawCircle(color = cs.secondary, radius = 2.4f, center = inspectPt)
            }
        }

        // Self dot at projected user avatar position
        if (selfU in -0.05f..1.05f && selfV in -0.05f..1.05f) {
            drawCircle(haloColor, radius = 6.5f, center = selfPt)
            drawCircle(cs.primary, radius = 5f, center = selfPt)
            drawCircle(cs.onPrimary, radius = 2f, center = selfPt)
        }
    }
}
