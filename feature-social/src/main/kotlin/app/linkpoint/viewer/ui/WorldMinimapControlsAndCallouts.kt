package app.linkpoint.viewer.ui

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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.scene.AltitudeRelation
import app.linkpoint.core.scene.MiniMapAvatarPip
import app.linkpoint.core.scene.MiniMapMarkColor
import app.linkpoint.core.scene.MiniMapNavigation
import app.linkpoint.core.scene.MiniMapRelationshipKind
import app.linkpoint.core.scene.MiniMapSpatialPin
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaypointTarget
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AutoPilotAnnouncementHelper
import app.linkpoint.viewer.ui.components.AutoPilotAnnouncementTracker
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.NonModalPanelFocusEffect
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.TransitionPoliteAnnouncer
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.autoPilotAnnouncementLabels
import app.linkpoint.viewer.ui.components.linkpointFocusableHeader
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import app.linkpoint.feature.social.R as FeatureSocialR

@Composable
fun MinimapExpandedHeader(
    stackExpandedHeader: Boolean,
    state: MiniMapState,
    selfPosState: State<Vec3>,
    rlvaCanShowLocation: Boolean,
    headerFocusRequester: FocusRequester,
    onToggleChatRings: (Boolean) -> Unit,
    onToggleWhisperRing: (Boolean) -> Unit,
    onToggleChatRing: (Boolean) -> Unit,
    onToggleShoutRing: (Boolean) -> Unit,
    onToggleAutoCenter: (Boolean) -> Unit,
    onRecenter: () -> Unit,
    onPanNorth: () -> Unit,
    onPanSouth: () -> Unit,
    onPanEast: () -> Unit,
    onPanWest: () -> Unit,
    onStopTracking: () -> Unit,
    hasMarkedAvatars: Boolean,
    onClearAllAvatarMarkColors: () -> Unit,
    onToggleShowObjects: (Boolean) -> Unit,
    onToggleShowPropertyLines: (Boolean) -> Unit,
    onToggleShowParcelsForSale: (Boolean) -> Unit,
    onOpenAboutLand: () -> Unit,
    onOpenWorldMap: () -> Unit,
    onClose: () -> Unit,
) {
    val actions: @Composable () -> Unit = {
        MinimapOverflowMenuButton(
            state = state,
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
            hasMarkedAvatars = hasMarkedAvatars,
            onClearAllAvatarMarkColors = onClearAllAvatarMarkColors,
            onToggleShowObjects = onToggleShowObjects,
            onToggleShowPropertyLines = onToggleShowPropertyLines,
            onToggleShowParcelsForSale = onToggleShowParcelsForSale,
            onOpenAboutLand = onOpenAboutLand,
            onOpenWorldMap = onOpenWorldMap,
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
    if (stackExpandedHeader) {
        Column(
            modifier = Modifier.fillMaxWidth(),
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
                actions()
            }
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MinimapCoordinateHeader(
                selfPosState = selfPosState,
                rlvaCanShowLocation = rlvaCanShowLocation,
                headerFocusRequester = headerFocusRequester,
                modifier = Modifier.weight(1f),
            )
            actions()
        }
    }
}

@Composable
fun MinimapCoordinateHeader(
    selfPosState: State<Vec3>,
    rlvaCanShowLocation: Boolean,
    headerFocusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    compactVerticalPadding: Boolean = false,
) {
    LocalMinimapPerfProbe.current?.let { it.headerCompositions++ }
    val miniMapLabel = stringResource(ViewerResourceBridge.stringResByName("world_tools_minimap", "Mini-Map"))
    val headerText by remember(selfPosState, rlvaCanShowLocation, miniMapLabel) {
        derivedStateOf {
            if (rlvaCanShowLocation) {
                val pos = selfPosState.value
                "${pos.x.roundToInt()}, ${pos.y.roundToInt()}"
            } else {
                miniMapLabel
            }
        }
    }
    val headerPadding = if (compactVerticalPadding) {
        PaddingValues(
            horizontal = AccessibleControlsDefaults.FOCUSABLE_HEADER_HORIZONTAL_PADDING,
            vertical = 0.dp,
        )
    } else {
        AccessibleControlsDefaults.FOCUSABLE_HEADER_CONTENT_PADDING
    }
    Text(
        text = headerText,
        style = MaterialTheme.typography.labelSmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .linkpointFocusableHeader(headerFocusRequester, contentPadding = headerPadding)
            .testTag("minimap_coords_label"),
    )
}

@Composable
fun MinimapOverflowMenuButton(
    state: MiniMapState,
    onToggleChatRings: (Boolean) -> Unit,
    onToggleWhisperRing: (Boolean) -> Unit,
    onToggleChatRing: (Boolean) -> Unit,
    onToggleShoutRing: (Boolean) -> Unit,
    onToggleAutoCenter: (Boolean) -> Unit,
    onRecenter: () -> Unit,
    onPanNorth: () -> Unit,
    onPanSouth: () -> Unit,
    onPanEast: () -> Unit,
    onPanWest: () -> Unit,
    onStopTracking: () -> Unit,
    hasMarkedAvatars: Boolean,
    onClearAllAvatarMarkColors: () -> Unit,
    onToggleShowObjects: (Boolean) -> Unit,
    onToggleShowPropertyLines: (Boolean) -> Unit,
    onToggleShowParcelsForSale: (Boolean) -> Unit,
    onOpenAboutLand: () -> Unit,
    onOpenWorldMap: () -> Unit,
) {
    LocalMinimapPerfProbe.current?.let { it.menuCompositions++ }
    var menuExpanded by remember { mutableStateOf(false) }
    Box {
        ThemedIconButton(
            onClick = { menuExpanded = true },
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("minimap_menu_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.MoreVertical,
                contentDescription = stringResource(FeatureSocialR.string.world_minimap_menu_cd),
                modifier = Modifier.size(18.dp),
            )
        }
        ThemedDropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            modifier = Modifier.testTag("minimap_overflow_menu"),
        ) {
            ThemedDropdownMenuItem(
                text = { Text(stringResource(FeatureSocialR.string.world_minimap_chat_rings)) },
                leadingIcon = {
                    if (state.showChatRings) {
                        Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                },
                selected = state.showChatRings,
                onClick = { onToggleChatRings(!state.showChatRings) },
                modifier = Modifier.testTag("minimap_menu_chat_rings"),
            )
            ThemedDropdownMenuItem(
                text = { Text(stringResource(FeatureSocialR.string.world_minimap_ring_whisper)) },
                enabled = state.showChatRings,
                leadingIcon = {
                    if (state.showWhisperRing) {
                        Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                },
                selected = state.showWhisperRing,
                onClick = { onToggleWhisperRing(!state.showWhisperRing) },
                modifier = Modifier.testTag("minimap_menu_whisper_ring"),
            )
            ThemedDropdownMenuItem(
                text = { Text(stringResource(FeatureSocialR.string.world_minimap_ring_chat)) },
                enabled = state.showChatRings,
                leadingIcon = {
                    if (state.showChatRing) {
                        Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                },
                selected = state.showChatRing,
                onClick = { onToggleChatRing(!state.showChatRing) },
                modifier = Modifier.testTag("minimap_menu_chat_ring"),
            )
            ThemedDropdownMenuItem(
                text = { Text(stringResource(FeatureSocialR.string.world_minimap_ring_shout)) },
                enabled = state.showChatRings,
                leadingIcon = {
                    if (state.showShoutRing) {
                        Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                },
                selected = state.showShoutRing,
                onClick = { onToggleShoutRing(!state.showShoutRing) },
                modifier = Modifier.testTag("minimap_menu_shout_ring"),
            )
            ThemedHorizontalDivider()
            ThemedDropdownMenuItem(
                text = { Text(stringResource(FeatureSocialR.string.world_minimap_auto_center)) },
                leadingIcon = {
                    if (state.autoCenter) {
                        Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                },
                selected = state.autoCenter,
                onClick = { onToggleAutoCenter(!state.autoCenter) },
                modifier = Modifier.testTag("minimap_menu_auto_center"),
            )
            ThemedDropdownMenuItem(
                text = { Text(stringResource(FeatureSocialR.string.world_minimap_recenter)) },
                leadingIcon = {
                    Icon(LinkpointIcons.World.TargetCrosshair, contentDescription = null, modifier = Modifier.size(18.dp))
                },
                onClick = {
                    menuExpanded = false
                    onRecenter()
                },
                modifier = Modifier.testTag("minimap_menu_recenter"),
            )
            if (state.trackedAvatarId != null) {
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(FeatureSocialR.string.world_minimap_stop_tracking)) },
                    leadingIcon = {
                        Icon(LinkpointIcons.Media.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    onClick = {
                        menuExpanded = false
                        onStopTracking()
                    },
                    modifier = Modifier.testTag("minimap_menu_stop_tracking"),
                )
            }
            ThemedDropdownMenuItem(
                text = { Text(stringResource(FeatureSocialR.string.world_minimap_clear_all_marks)) },
                enabled = hasMarkedAvatars,
                leadingIcon = {
                    Icon(LinkpointIcons.System.ThemeStudio, contentDescription = null, modifier = Modifier.size(18.dp))
                },
                onClick = {
                    menuExpanded = false
                    onClearAllAvatarMarkColors()
                },
                modifier = Modifier.testTag("minimap_menu_clear_all_marks"),
            )
            ThemedHorizontalDivider()
            ThemedDropdownMenuItem(
                text = { Text(stringResource(FeatureSocialR.string.world_minimap_show_objects)) },
                leadingIcon = {
                    if (state.showObjects) {
                        Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                },
                selected = state.showObjects,
                onClick = { onToggleShowObjects(!state.showObjects) },
                modifier = Modifier.testTag("minimap_menu_show_objects"),
            )
            ThemedDropdownMenuItem(
                text = { Text(stringResource(FeatureSocialR.string.world_minimap_show_property_lines)) },
                leadingIcon = {
                    if (state.showPropertyLines) {
                        Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                },
                selected = state.showPropertyLines,
                onClick = { onToggleShowPropertyLines(!state.showPropertyLines) },
                modifier = Modifier.testTag("minimap_menu_show_property_lines"),
            )
            ThemedDropdownMenuItem(
                text = { Text(stringResource(FeatureSocialR.string.world_minimap_show_parcels_for_sale)) },
                leadingIcon = {
                    if (state.showParcelsForSale) {
                        Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                },
                selected = state.showParcelsForSale,
                onClick = { onToggleShowParcelsForSale(!state.showParcelsForSale) },
                modifier = Modifier.testTag("minimap_menu_show_parcels_for_sale"),
            )
            ThemedHorizontalDivider()
            ThemedDropdownMenuItem(
                text = { Text(stringResource(FeatureSocialR.string.world_minimap_about_land)) },
                leadingIcon = {
                    Icon(LinkpointIcons.Nav.WorldMap, contentDescription = null, modifier = Modifier.size(18.dp))
                },
                onClick = {
                    menuExpanded = false
                    onOpenAboutLand()
                },
                modifier = Modifier.testTag("minimap_menu_about_land"),
            )
            ThemedDropdownMenuItem(
                text = { Text(stringResource(ViewerResourceBridge.stringResByName("world_minimap_world_map", "World Map"))) },
                leadingIcon = {
                    Icon(LinkpointIcons.Nav.WorldMap, contentDescription = null, modifier = Modifier.size(18.dp))
                },
                onClick = {
                    menuExpanded = false
                    onOpenWorldMap()
                },
                modifier = Modifier.testTag("minimap_menu_world_map"),
            )
            ThemedHorizontalDivider()
            ThemedDropdownMenuItem(
                text = { Text(stringResource(ViewerResourceBridge.stringResByName("world_map_pan_north_cd", "Pan north"))) },
                leadingIcon = {
                    Icon(LinkpointIcons.Nav.ChevronUp, contentDescription = null, modifier = Modifier.size(18.dp))
                },
                onClick = onPanNorth,
                modifier = Modifier.testTag("minimap_menu_pan_north"),
            )
            ThemedDropdownMenuItem(
                text = { Text(stringResource(ViewerResourceBridge.stringResByName("world_map_pan_south_cd", "Pan south"))) },
                leadingIcon = {
                    Icon(LinkpointIcons.Nav.ChevronDown, contentDescription = null, modifier = Modifier.size(18.dp))
                },
                onClick = onPanSouth,
                modifier = Modifier.testTag("minimap_menu_pan_south"),
            )
            ThemedDropdownMenuItem(
                text = { Text(stringResource(ViewerResourceBridge.stringResByName("world_map_pan_east_cd", "Pan east"))) },
                leadingIcon = {
                    Icon(LinkpointIcons.Nav.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp))
                },
                onClick = onPanEast,
                modifier = Modifier.testTag("minimap_menu_pan_east"),
            )
            ThemedDropdownMenuItem(
                text = { Text(stringResource(ViewerResourceBridge.stringResByName("world_map_pan_west_cd", "Pan west"))) },
                leadingIcon = {
                    Icon(LinkpointIcons.Nav.ChevronLeft, contentDescription = null, modifier = Modifier.size(18.dp))
                },
                onClick = onPanWest,
                modifier = Modifier.testTag("minimap_menu_pan_west"),
            )
        }
    }
}

@Composable
fun MinimapBottomControls(
    state: MiniMapState,
    stackBottomControls: Boolean,
    onRecenter: () -> Unit,
    onCycleZoom: () -> Unit,
    onToggleRotate: () -> Unit,
    minimapScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    LocalMinimapPerfProbe.current?.let { it.bottomChipsCompositions++ }
    val cs = MaterialTheme.colorScheme
    val spacing = LocalLinkpointLook.current.densityTokens.compactSpacing
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(minimapScale)
    val chipMinSize = computeScaledTouchTargetDp(scale = clampedScale)
    if (state.isPanned) {
        ThemedHudChip(
            label = stringResource(FeatureSocialR.string.world_minimap_recenter),
            icon = LinkpointIcons.World.TargetCrosshair,
            active = true,
            accent = cs.primary,
            scale = clampedScale,
            onClick = onRecenter,
            modifier = Modifier.fillMaxWidth().defaultMinSize(minWidth = chipMinSize, minHeight = chipMinSize).testTag("minimap_recenter_button"),
        )
    }
    val zoomChip: @Composable (Modifier) -> Unit = { chipModifier ->
        ThemedHudChip(
            label = state.spanLabel,
            onClick = onCycleZoom,
            accent = cs.primary,
            scale = clampedScale,
            modifier = chipModifier.defaultMinSize(minWidth = chipMinSize, minHeight = chipMinSize).testTag("minimap_zoom_button"),
        )
    }
    val rotateChip: @Composable (Modifier) -> Unit = { chipModifier ->
        ThemedHudChip(
            label = stringResource(if (state.rotateWithCamera) ViewerResourceBridge.stringResByName("world_minimap_rotate_cam_short", "Cam") else ViewerResourceBridge.stringResByName("world_minimap_north_up_short", "N↑")),
            icon = LinkpointIcons.World.Compass,
            checked = !state.rotateWithCamera,
            stateDescription = stringResource(if (state.rotateWithCamera) FeatureSocialR.string.world_minimap_rotate_with_camera else FeatureSocialR.string.world_minimap_north_up),
            accent = cs.primary,
            scale = clampedScale,
            onClick = onToggleRotate,
            modifier = chipModifier.defaultMinSize(minWidth = chipMinSize, minHeight = chipMinSize).testTag("minimap_rotate_button"),
        )
    }
    if (stackBottomControls) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing)) {
            zoomChip(Modifier.fillMaxWidth())
            rotateChip(Modifier.fillMaxWidth())
        }
    } else {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing)) {
            zoomChip(Modifier.weight(1f))
            rotateChip(Modifier.weight(1f))
        }
    }
}

@Composable
internal fun BoxScope.WorldMinimapSelectedPipOverlay(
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
internal fun WorldMinimapParcelInspectionSlot(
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
    initialFocusRequester: FocusRequester? = null,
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
        initialFocusRequester = initialFocusRequester,
    )
}

@Composable
fun MinimapSelectedPipCallout(
    selectedPipId: UUID,
    pipsState: State<List<MiniMapAvatarPip>>,
    selfPosState: State<Vec3>,
    trackedAvatarId: UUID?,
    rlvaCanShowNames: Boolean,
    rlvaCanShowLocation: Boolean,
    onTapWalk: (x: Float, y: Float) -> Unit,
    onLongPressTeleport: (x: Float, y: Float) -> Unit,
    onTeleportToAvatar: ((MiniMapAvatarPip) -> Unit)?,
    onFocusAvatar: (MiniMapAvatarPip) -> Unit,
    onOpenProfile: (MiniMapAvatarPip) -> Unit,
    onStartIm: (MiniMapAvatarPip) -> Unit,
    onStartTracking: (MiniMapAvatarPip) -> Unit,
    onStopTracking: () -> Unit,
    avatarMarkColors: Map<UUID, MiniMapMarkColor>,
    onSetAvatarMarkColor: (UUID, MiniMapMarkColor) -> Unit,
    onClearAvatarMarkColor: (UUID) -> Unit,
    onDismiss: () -> Unit,
    minimapScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    val selectedPip by remember(selectedPipId, pipsState) {
        derivedStateOf { pipsState.value.firstOrNull { it.id == selectedPipId } }
    }
    val pip = selectedPip ?: return
    val distMeters by remember(pip.x, pip.y, selfPosState) {
        derivedStateOf {
            val pos = selfPosState.value
            hypot((pip.x - pos.x).toDouble(), (pip.y - pos.y).toDouble()).roundToInt()
        }
    }
    val quantizedSelfZ by remember(selfPosState) {
        derivedStateOf { selfPosState.value.z.roundToInt().toFloat() }
    }
    val isTracked = trackedAvatarId == pip.id
    MinimapResidentCalloutPill(
        pip = pip,
        distanceMeters = distMeters,
        selfPosZ = quantizedSelfZ,
        rlvaCanShowNames = rlvaCanShowNames,
        rlvaCanShowLocation = rlvaCanShowLocation,
        isTracked = isTracked,
        activeMarkColor = avatarMarkColors[pip.id],
        onWalk = {
            onTapWalk(pip.x, pip.y)
            onDismiss()
        },
        onTeleport = {
            if (onTeleportToAvatar != null) {
                onTeleportToAvatar(pip)
            } else {
                onLongPressTeleport(pip.x, pip.y)
            }
            onDismiss()
        },
        onFocusAvatar = {
            onFocusAvatar(pip)
            onDismiss()
        },
        onOpenProfile = {
            onOpenProfile(pip)
            onDismiss()
        },
        onStartIm = {
            onStartIm(pip)
            onDismiss()
        },
        onToggleTracking = {
            if (isTracked) {
                onStopTracking()
            } else {
                onStartTracking(pip)
            }
            onDismiss()
        },
        onSetMarkColor = { color -> onSetAvatarMarkColor(pip.id, color) },
        onClearMarkColor = { onClearAvatarMarkColor(pip.id) },
        onDismiss = onDismiss,
        minimapScale = minimapScale,
    )
}

@Composable
fun MinimapResidentCalloutPill(
    pip: MiniMapAvatarPip,
    distanceMeters: Int,
    selfPosZ: Float,
    rlvaCanShowNames: Boolean,
    rlvaCanShowLocation: Boolean,
    isTracked: Boolean,
    activeMarkColor: MiniMapMarkColor?,
    onWalk: () -> Unit,
    onTeleport: () -> Unit,
    onFocusAvatar: () -> Unit,
    onOpenProfile: () -> Unit,
    onStartIm: () -> Unit,
    onToggleTracking: () -> Unit,
    onSetMarkColor: (MiniMapMarkColor) -> Unit,
    onClearMarkColor: () -> Unit,
    onDismiss: () -> Unit,
    minimapScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(minimapScale)
    val chipMinSize = computeScaledTouchTargetDp(scale = clampedScale)
    var markPickerExpanded by remember(pip.id) { mutableStateOf(false) }
    val displayName = MinimapAccessibility.displayNameForPip(
        pip,
        rlvaCanShowNames,
        maskedName = stringResource(FeatureSocialR.string.world_minimap_masked_resident_name),
        residentFallback = stringResource(ViewerResourceBridge.stringResByName("world_minimap_resident_fallback", "Resident")),
    )
    val badgeLabel = MinimapAccessibility.relationshipLabel(
        pip.relationship,
        friendLabel = stringResource(FeatureSocialR.string.world_minimap_relationship_friend),
        blockedLabel = stringResource(FeatureSocialR.string.world_minimap_relationship_blocked),
        residentLabel = stringResource(ViewerResourceBridge.stringResByName("world_minimap_resident_fallback", "Resident")),
    )
    val badgeColor = when (pip.relationship) {
        MiniMapRelationshipKind.FRIEND -> lp.ok
        MiniMapRelationshipKind.BLOCKED -> cs.onSurfaceVariant
        MiniMapRelationshipKind.RESIDENT -> cs.onSurfaceVariant
    }
    val deltaMeters = abs((pip.z - selfPosZ).roundToInt()).coerceAtLeast(1)
    val altitudeStatusText = when (pip.altitude) {
        AltitudeRelation.ABOVE -> stringResource(FeatureSocialR.string.world_minimap_altitude_above, deltaMeters)
        AltitudeRelation.BELOW -> stringResource(FeatureSocialR.string.world_minimap_altitude_below, deltaMeters)
        AltitudeRelation.LEVEL -> stringResource(FeatureSocialR.string.world_minimap_altitude_level)
    }
    val metadataText = MinimapAccessibility.formatCalloutMetadata(
        distanceMeters = distanceMeters,
        altitude = pip.altitude,
        altitudeStatusText = altitudeStatusText,
        relationshipLabel = badgeLabel,
        rlvaCanShowLocation = rlvaCanShowLocation,
    )
    val walkLabel = stringResource(FeatureSocialR.string.world_minimap_callout_walk)
    val tpLabel = stringResource(FeatureSocialR.string.world_minimap_callout_tp)
    val lookAtLabel = stringResource(ViewerResourceBridge.stringResByName("social_people_look_at", "Look At"))
    val profileLabel = stringResource(ViewerResourceBridge.stringResByName("social_people_profile", "Profile"))
    val imLabel = stringResource(ViewerResourceBridge.stringResByName("world_minimap_callout_im", "IM"))
    val trackLabel = stringResource(
        if (isTracked) FeatureSocialR.string.world_minimap_stop_tracking else FeatureSocialR.string.world_minimap_track,
    )
    val markLabel = stringResource(ViewerResourceBridge.stringResByName("world_minimap_mark", "Mark"))

    ThemedHudSurface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("minimap_resident_callout"),
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(
                    horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                    vertical = LocalLinkpointDensity.current.compactSpacing,
                ),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = metadataText,
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedIconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("minimap_callout_dismiss_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(FeatureSocialR.string.world_minimap_callout_dismiss_cd),
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            ThemedFlowActionRow(
                horizontalSpacing = 6.dp,
                verticalSpacing = 6.dp,
            ) {
                ThemedHudChip(
                    label = walkLabel,
                    onClick = onWalk,
                    accent = cs.secondary,
                    scale = clampedScale,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        walkLabel,
                        displayName,
                        "resident",
                    ),
                    modifier = Modifier
                        .defaultMinSize(minWidth = chipMinSize, minHeight = chipMinSize)
                        .testTag("minimap_callout_walk_button"),
                )
                ThemedHudChip(
                    label = tpLabel,
                    onClick = onTeleport,
                    accent = cs.primary,
                    active = true,
                    scale = clampedScale,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        tpLabel,
                        displayName,
                        "resident",
                    ),
                    modifier = Modifier
                        .defaultMinSize(minWidth = chipMinSize, minHeight = chipMinSize)
                        .testTag("minimap_callout_tp_button"),
                )
            }
            ThemedFlowActionRow(
                horizontalSpacing = 6.dp,
                verticalSpacing = 6.dp,
            ) {
                ThemedHudChip(
                    label = lookAtLabel,
                    icon = LinkpointIcons.World.FocusCamera,
                    onClick = onFocusAvatar,
                    accent = cs.primary,
                    scale = clampedScale,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        lookAtLabel,
                        displayName,
                        "resident",
                    ),
                    modifier = Modifier
                        .defaultMinSize(minWidth = chipMinSize, minHeight = chipMinSize)
                        .testTag("minimap_callout_cam_button"),
                )
                ThemedHudChip(
                    label = profileLabel,
                    icon = LinkpointIcons.Status.Info,
                    onClick = onOpenProfile,
                    accent = cs.primary,
                    scale = clampedScale,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        profileLabel,
                        displayName,
                        "resident",
                    ),
                    modifier = Modifier
                        .defaultMinSize(minWidth = chipMinSize, minHeight = chipMinSize)
                        .testTag("minimap_callout_profile_button"),
                )
                ThemedHudChip(
                    label = imLabel,
                    icon = LinkpointIcons.Comms.ChatThread,
                    onClick = onStartIm,
                    accent = cs.primary,
                    scale = clampedScale,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        imLabel,
                        displayName,
                        "resident",
                    ),
                    modifier = Modifier
                        .defaultMinSize(minWidth = chipMinSize, minHeight = chipMinSize)
                        .testTag("minimap_callout_im_button"),
                )
                ThemedHudChip(
                    label = trackLabel,
                    icon = if (isTracked) LinkpointIcons.Media.Stop else LinkpointIcons.World.TargetCrosshair,
                    active = isTracked,
                    checked = isTracked,
                    onClick = onToggleTracking,
                    accent = if (isTracked) lp.warn else cs.primary,
                    scale = clampedScale,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        trackLabel,
                        displayName,
                        "resident",
                    ),
                    modifier = Modifier
                        .defaultMinSize(minWidth = chipMinSize, minHeight = chipMinSize)
                        .testTag("minimap_callout_track_button"),
                )
                ThemedHudChip(
                    label = markLabel,
                    icon = LinkpointIcons.System.ThemeStudio,
                    active = markPickerExpanded || activeMarkColor != null,
                    checked = markPickerExpanded,
                    onClick = { markPickerExpanded = !markPickerExpanded },
                    accent = cs.primary,
                    scale = clampedScale,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        markLabel,
                        displayName,
                        "resident",
                    ),
                    modifier = Modifier
                        .defaultMinSize(minWidth = chipMinSize, minHeight = chipMinSize)
                        .testTag("minimap_callout_mark_button"),
                )
            }
            if (markPickerExpanded) {
                AvatarMarkColorPickerStrip(
                    selectedColor = activeMarkColor,
                    onSelectColor = onSetMarkColor,
                    onClearColor = onClearMarkColor,
                    testTagPrefix = "minimap_mark",
                )
            }
        }
    }
}

@Composable
fun MinimapParcelInspectionCallout(
    coords: Pair<Float, Float>,
    inspectedParcel: ParcelInfo?,
    inspectedParcelLoading: Boolean,
    inspectedParcelOwnerName: String?,
    rlvaCanShowLocation: Boolean,
    rlvaCanShowNames: Boolean,
    onOpenAboutLand: () -> Unit,
    onTeleportHere: () -> Unit,
    onDropPinHere: (() -> Unit)?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    minimapScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    initialFocusRequester: FocusRequester? = null,
) {
    var calloutHasFocus by remember { mutableStateOf(false) }
    if (initialFocusRequester != null) {
        NonModalPanelFocusEffect(
            panelFocusRequester = initialFocusRequester,
            focusKey = coords,
            panelHasFocus = { calloutHasFocus },
        )
    }
    BackHandlerWithSoftKey(
        enabled = true,
        priority = SoftKeyPriority.MODAL,
        onBack = onDismiss,
    )
    val cs = MaterialTheme.colorScheme
    val compactSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(minimapScale)
    val chipMinSize = computeScaledTouchTargetDp(scale = clampedScale)
    val coordsLabel = if (rlvaCanShowLocation) {
        "${coords.first.roundToInt()}, ${coords.second.roundToInt()}"
    } else {
        null
    }
    val titleText = when {
        inspectedParcelLoading -> stringResource(FeatureSocialR.string.world_minimap_parcel_loading)

        !rlvaCanShowLocation -> stringResource(
            ViewerResourceBridge.stringResByName("shell_root_location_hidden", "Location Hidden"),
        )

        inspectedParcel != null -> inspectedParcel.name.takeIf { it.isNotBlank() }
            ?: stringResource(FeatureSocialR.string.world_minimap_parcel_unnamed)

        else -> stringResource(FeatureSocialR.string.world_minimap_parcel_unnamed)
    }
    val maskedResidentName = stringResource(FeatureSocialR.string.world_minimap_masked_resident_name)
    val groupOwnedFallback = stringResource(FeatureSocialR.string.world_minimap_parcel_group_owned)
    val ownerDisplay = if (!rlvaCanShowNames) {
        maskedResidentName
    } else {
        inspectedParcelOwnerName?.takeIf { it.isNotBlank() }
            ?: if (inspectedParcel?.isGroupOwned == true) groupOwnedFallback else "—"
    }
    val metadataText = when {
        inspectedParcelLoading -> coordsLabel.orEmpty()

        inspectedParcel != null -> {
            val areaDisplay = if (rlvaCanShowLocation) {
                stringResource(
                    FeatureSocialR.string.world_minimap_parcel_area_sqm,
                    LocaleFormatters.formatInteger(inspectedParcel.areaSqm),
                )
            } else {
                null
            }
            listOfNotNull(ownerDisplay, areaDisplay, coordsLabel).joinToString(" · ")
        }

        else -> coordsLabel.orEmpty()
    }
    val showSaleBadge = rlvaCanShowLocation && !inspectedParcelLoading && inspectedParcel != null && inspectedParcel.salePrice > 0

    ThemedHudSurface(
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { calloutHasFocus = it.hasFocus }
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && (event.key == Key.Back || event.key == Key.Escape)) {
                    onDismiss()
                    true
                } else {
                    false
                }
            }
            .testTag("minimap_long_press_callout"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                    vertical = LocalLinkpointDensity.current.compactSpacing,
                ),
            verticalArrangement = Arrangement.spacedBy(compactSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Text(
                    text = titleText,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("minimap_parcel_callout_title"),
                )
                ThemedIconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("minimap_parcel_callout_dismiss_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(FeatureSocialR.string.world_minimap_parcel_callout_dismiss_cd),
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            if (showSaleBadge) {
                ThemedStatusBadge(
                    label = stringResource(
                        FeatureSocialR.string.world_minimap_parcel_for_sale_price,
                        LocaleFormatters.formatInteger(inspectedParcel.salePrice),
                    ),
                    tone = StatusBadgeTone.WARNING,
                    modifier = Modifier.testTag("minimap_parcel_sale_badge"),
                )
            }
            if (metadataText.isNotEmpty()) {
                Text(
                    text = metadataText,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("minimap_parcel_callout_metadata"),
                )
            }
            ThemedFlowActionRow(
                horizontalSpacing = 6.dp,
                verticalSpacing = 6.dp,
            ) {
                ThemedHudChip(
                    label = stringResource(FeatureSocialR.string.world_minimap_about_land),
                    icon = LinkpointIcons.Nav.WorldMap,
                    accent = cs.primary,
                    active = true,
                    scale = clampedScale,
                    onClick = onOpenAboutLand,
                    modifier = Modifier
                        .then(if (initialFocusRequester != null) Modifier.focusRequester(initialFocusRequester) else Modifier)
                        .defaultMinSize(minWidth = chipMinSize, minHeight = chipMinSize)
                        .testTag("minimap_about_land_action"),
                )
                ThemedHudChip(
                    label = stringResource(FeatureSocialR.string.spatial_pin_minimap_teleport_here),
                    icon = LinkpointIcons.World.Navigation,
                    accent = cs.secondary,
                    scale = clampedScale,
                    onClick = onTeleportHere,
                    modifier = Modifier
                        .defaultMinSize(minWidth = chipMinSize, minHeight = chipMinSize)
                        .testTag("minimap_teleport_here_action"),
                )
                if (onDropPinHere != null) {
                    ThemedHudChip(
                        label = stringResource(FeatureSocialR.string.spatial_pin_minimap_drop_here),
                        icon = LinkpointIcons.World.LandmarkPin,
                        accent = cs.primary,
                        scale = clampedScale,
                        onClick = onDropPinHere,
                        modifier = Modifier
                            .defaultMinSize(minWidth = chipMinSize, minHeight = chipMinSize)
                            .testTag("minimap_drop_pin_action"),
                    )
                }
            }
        }
    }
}

/**
 * Compact **Compass & Waypoint Autopilot Strip** displayed while walking to a Mini-Map or MCP target.
 */
@Composable
fun WaypointAutopilotStrip(
    selfPos: Vec3,
    waypoint: WaypointTarget?,
    autoPilotState: AutoPilotState,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    rlvaCanShowLocation: Boolean = !LocalDisplayPrivacyPolicy.current.hideLocation,
) {
    val hiddenLocationLabel = stringResource(
        ViewerResourceBridge.stringResByName("shell_root_location_hidden", "Location Hidden"),
    )
    val tracker = remember { AutoPilotAnnouncementTracker() }
    var liveAnnouncement by remember { mutableStateOf("") }
    val snapshot = AutoPilotAnnouncementHelper.snapshotForWaypoint(
        waypoint = waypoint,
        autoPilotState = autoPilotState,
        labels = autoPilotAnnouncementLabels(),
        hideLocation = !rlvaCanShowLocation,
        hiddenLocationLabel = hiddenLocationLabel,
    )
    LaunchedEffect(snapshot.key) {
        tracker.onTransition(snapshot)?.let { liveAnnouncement = it }
    }
    TransitionPoliteAnnouncer(
        announcement = liveAnnouncement,
        modifier = Modifier.testTag("waypoint_autopilot_live_status"),
    )
    if (autoPilotState is AutoPilotState.Idle && waypoint == null) return
    val cs = MaterialTheme.colorScheme
    val step = waypoint?.let { MiniMapNavigation.solveAutopilotStep(selfPos, it) }
    val destinationLabel = waypoint?.let { target ->
        target.label?.takeIf { it.isNotBlank() }
            ?: if (rlvaCanShowLocation) {
                "(${target.x.roundToInt()}, ${target.y.roundToInt()})"
            } else {
                hiddenLocationLabel
            }
    }
    val statusText = when {
        step != null && destinationLabel != null ->
            "${step.distanceMeters.roundToInt()}m ${step.cardinal} · $destinationLabel"

        else -> stringResource(FeatureSocialR.string.world_minimap_autopilot_active)
    }

    ThemedHudSurface(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("world_autopilot_strip"),
        accentColor = cs.tertiary,
        containerColorOverride = cs.tertiaryContainer,
        contentColorOverride = cs.onTertiaryContainer,
        borderOverride = resolveAutopilotStripBorder(
            look = LocalLinkpointLook.current,
            colorScheme = cs,
        ),
    ) {
        Row(
            modifier = Modifier.padding(
                start = LocalLinkpointDensity.current.screenPadding,
                end = LocalLinkpointDensity.current.compactSpacing,
                top = LocalLinkpointDensity.current.microSpacing,
                bottom = LocalLinkpointDensity.current.microSpacing,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            Icon(LinkpointIcons.World.Navigation, contentDescription = stringResource(FeatureSocialR.string.world_minimap_autopilot_waypoint_cd), modifier = Modifier.size(16.dp))
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            ThemedIconButton(
                onClick = onStop,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("autopilot_stop_button"),
            ) {
                Icon(LinkpointIcons.Media.Stop, contentDescription = stringResource(FeatureSocialR.string.world_minimap_stop_autopilot_cd), modifier = Modifier.size(18.dp))
            }
        }
    }
}

internal fun Modifier.worldMinimapPointerGestures(
    getSelfPos: () -> Vec3,
    getCameraYawRad: () -> Float,
    getSpanMeters: () -> Float,
    getPanOffsets: () -> Pair<Float, Float>,
    getRotateWithCamera: () -> Boolean,
    getRegionPins: () -> List<MiniMapSpatialPin>,
    getPips: () -> List<MiniMapAvatarPip>,
    getHitRadiusPx: () -> Float,
    hasLongPressCoords: () -> Boolean,
    onClearLongPressCoords: () -> Unit,
    onSetLongPressCoords: (Pair<Float, Float>) -> Unit,
    onSetSelectedPipId: (UUID?) -> Unit,
    onPinchZoomActiveChanged: (Boolean) -> Unit,
    onPinchZoom: (Float, Float, Float) -> Unit,
    onCommitZoomSpan: (Float) -> Unit,
    onPan: (Float, Float) -> Unit,
    getOnSelectPin: () -> ((MiniMapSpatialPin) -> Unit)?,
    onTapWalk: (Float, Float) -> Unit,
    getOnLongPressInspectParcel: () -> ((Float, Float) -> Unit)?,
    getOnLongPressDropPin: () -> ((Float, Float) -> Unit)?,
    onLongPressTeleport: (Float, Float) -> Unit,
    performUiAudio: (UiInteractionSound) -> Unit,
): Modifier = this
    .pointerInput(Unit) {
        val touchSlop = viewConfiguration.touchSlop
        awaitEachGesture {
            var activeSpan = getSpanMeters()
            var (activePanX, activePanY) = getPanOffsets()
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
                                    onPinchZoomActiveChanged(true)
                                }
                                val centroid = event.calculateCentroid(useCurrent = true)
                                val result = MiniMapNavigation.applyPinchZoom(
                                    selfPos = getSelfPos(),
                                    currentSpanMeters = activeSpan,
                                    currentPanOffsetX = activePanX,
                                    currentPanOffsetY = activePanY,
                                    zoomChange = zoomChange,
                                    centroidPxX = centroid.x,
                                    centroidPxY = centroid.y,
                                    canvasWidthPx = size.width.toFloat(),
                                    canvasHeightPx = size.height.toFloat(),
                                    rotateWithCamera = getRotateWithCamera(),
                                    cameraYawRad = getCameraYawRad(),
                                    panDeltaPxX = panChange.x,
                                    panDeltaPxY = panChange.y,
                                )
                                activeSpan = result.spanMeters
                                activePanX = result.panOffsetX
                                activePanY = result.panOffsetY
                                onPinchZoom(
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
                                    selfPos = getSelfPos(),
                                    currentPanOffsetX = activePanX,
                                    currentPanOffsetY = activePanY,
                                    dragDeltaPxX = panChange.x,
                                    dragDeltaPxY = panChange.y,
                                    canvasWidthPx = size.width.toFloat(),
                                    canvasHeightPx = size.height.toFloat(),
                                    spanMeters = activeSpan,
                                    rotateWithCamera = getRotateWithCamera(),
                                    cameraYawRad = getCameraYawRad(),
                                )
                                activePanX = nextX
                                activePanY = nextY
                                onPan(nextX, nextY)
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
                    onPinchZoomActiveChanged(false)
                    onCommitZoomSpan(activeSpan)
                }
            }
        }
    }
    .pointerInput(Unit) {
        detectTapGestures(
            onTap = { offset ->
                val liveSelfPos = getSelfPos()
                val liveCameraYawRad = getCameraYawRad()
                val (panX, panY) = getPanOffsets()
                val (cx, cy) = MiniMapNavigation.viewportCenter(
                    selfPos = liveSelfPos,
                    panOffsetX = panX,
                    panOffsetY = panY,
                )
                if (hasLongPressCoords()) {
                    onClearLongPressCoords()
                }
                val pinHandler = getOnSelectPin()
                val regionPins = getRegionPins()
                val hitPin = if (pinHandler != null && regionPins.isNotEmpty()) {
                    MiniMapNavigation.hitTestPin(
                        pins = regionPins,
                        tapX = offset.x,
                        tapY = offset.y,
                        canvasWidth = size.width.toFloat(),
                        canvasHeight = size.height.toFloat(),
                        centerX = cx,
                        centerY = cy,
                        spanMeters = getSpanMeters(),
                        rotateWithCamera = getRotateWithCamera(),
                        cameraYawRad = liveCameraYawRad,
                        hitRadiusPx = getHitRadiusPx(),
                    )
                } else {
                    null
                }
                if (hitPin != null && pinHandler != null) {
                    performUiAudio(UiInteractionSound.BUTTON_TAP)
                    onSetSelectedPipId(null)
                    pinHandler(hitPin)
                    return@detectTapGestures
                }
                val hit = MiniMapNavigation.hitTestPip(
                    pips = getPips(),
                    tapX = offset.x,
                    tapY = offset.y,
                    canvasWidth = size.width.toFloat(),
                    canvasHeight = size.height.toFloat(),
                    centerX = cx,
                    centerY = cy,
                    spanMeters = getSpanMeters(),
                    rotateWithCamera = getRotateWithCamera(),
                    cameraYawRad = liveCameraYawRad,
                    hitRadiusPx = getHitRadiusPx(),
                )
                if (hit != null) {
                    performUiAudio(UiInteractionSound.BUTTON_TAP)
                    onSetSelectedPipId(hit.id)
                } else {
                    performUiAudio(UiInteractionSound.BUTTON_TAP)
                    onSetSelectedPipId(null)
                    val u = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                    val v = (offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                    val (rx, ry) = MiniMapNavigation.normalizedTapToRegionCoord(
                        u = u,
                        v = v,
                        centerX = cx,
                        centerY = cy,
                        spanMeters = getSpanMeters(),
                        rotateWithCamera = getRotateWithCamera(),
                        cameraYawRad = liveCameraYawRad,
                    )
                    onTapWalk(rx, ry)
                }
            },
            onLongPress = { offset ->
                performUiAudio(UiInteractionSound.BUTTON_TAP)
                onSetSelectedPipId(null)
                val liveSelfPos = getSelfPos()
                val liveCameraYawRad = getCameraYawRad()
                val (panX, panY) = getPanOffsets()
                val (cx, cy) = MiniMapNavigation.viewportCenter(
                    selfPos = liveSelfPos,
                    panOffsetX = panX,
                    panOffsetY = panY,
                )
                val u = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                val v = (offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                val (rx, ry) = MiniMapNavigation.normalizedTapToRegionCoord(
                    u = u,
                    v = v,
                    centerX = cx,
                    centerY = cy,
                    spanMeters = getSpanMeters(),
                    rotateWithCamera = getRotateWithCamera(),
                    cameraYawRad = liveCameraYawRad,
                )
                val inspectHandler = getOnLongPressInspectParcel()
                val dropPinHandler = getOnLongPressDropPin()
                if (inspectHandler != null || dropPinHandler != null) {
                    onSetLongPressCoords(rx to ry)
                    inspectHandler?.invoke(rx, ry)
                } else {
                    onLongPressTeleport(rx, ry)
                }
            },
        )
    }
