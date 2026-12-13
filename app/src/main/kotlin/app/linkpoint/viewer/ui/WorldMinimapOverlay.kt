package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.AltitudeRelation
import app.linkpoint.core.scene.MiniMapAvatarPip
import app.linkpoint.core.scene.MiniMapNavigation
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaypointTarget
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AutoPilotAnnouncementHelper
import app.linkpoint.viewer.ui.components.AutoPilotAnnouncementTracker
import app.linkpoint.viewer.ui.components.NonModalPanelFocusEffect
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.TransitionPoliteAnnouncer
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.ui.components.linkpointFocusableHeader
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

internal object MinimapAccessibility {
    const val REGION_CENTER_COORD = 128f

    fun formatContentDescription(
        selfPos: Vec3,
        rlvaCanShowLocation: Boolean,
        pipCount: Int,
        zoomLabel: String,
    ): String {
        val avatarLabel = when (pipCount) {
            0 -> "0 nearby avatars"
            1 -> "1 nearby avatar"
            else -> "$pipCount nearby avatars"
        }
        return if (rlvaCanShowLocation) {
            "Mini-Map at ${selfPos.x.roundToInt()}, ${selfPos.y.roundToInt()}, zoom $zoomLabel, $avatarLabel"
        } else {
            "Mini-Map, zoom $zoomLabel, $avatarLabel"
        }
    }

    fun formatStateDescription(
        rotateWithCamera: Boolean,
        activeWaypoint: WaypointTarget?,
        rlvaCanShowLocation: Boolean,
    ): String {
        val orientation = if (rotateWithCamera) "Camera-up" else "North-up"
        val waypointText = activeWaypoint?.let { wp ->
            if (rlvaCanShowLocation) {
                val target = wp.label?.takeIf { it.isNotBlank() } ?: "${wp.x.roundToInt()}, ${wp.y.roundToInt()}"
                ", waypoint $target"
            } else {
                ", waypoint active"
            }
        } ?: ""
        return "$orientation$waypointText"
    }

    fun findNearestPip(pips: List<MiniMapAvatarPip>, selfPos: Vec3): MiniMapAvatarPip? = pips.minByOrNull { pip ->
        hypot((pip.x - selfPos.x).toDouble(), (pip.y - selfPos.y).toDouble())
    }

    fun buildMinimapCanvasSemantics(
        description: String,
        state: String,
        nearestPip: MiniMapAvatarPip?,
        onWalkToCenter: () -> Unit,
        onTeleportToCenter: () -> Unit,
        onWalkToNearest: ((MiniMapAvatarPip) -> Unit)? = null,
        onTeleportToNearest: ((MiniMapAvatarPip) -> Unit)? = null,
    ): SemanticsPropertyReceiver.() -> Unit = {
        contentDescription = description
        stateDescription = state
        customActions = buildList {
            add(
                CustomAccessibilityAction("Walk to region center") {
                    onWalkToCenter()
                    true
                },
            )
            add(
                CustomAccessibilityAction("Teleport to region center") {
                    onTeleportToCenter()
                    true
                },
            )
            if (nearestPip != null) {
                val targetName = nearestPip.name.takeIf { it.isNotBlank() } ?: "nearest avatar"
                if (onWalkToNearest != null) {
                    add(
                        CustomAccessibilityAction("Walk to $targetName") {
                            onWalkToNearest(nearestPip)
                            true
                        },
                    )
                }
                if (onTeleportToNearest != null) {
                    add(
                        CustomAccessibilityAction("Teleport to $targetName") {
                            onTeleportToNearest(nearestPip)
                            true
                        },
                    )
                }
            }
        }
    }

    fun handleMinimapKeyEvent(
        key: Key,
        type: KeyEventType,
        isShiftPressed: Boolean,
        onWalk: () -> Unit,
        onTeleport: () -> Unit,
    ): Boolean {
        if (type != KeyEventType.KeyDown) return false
        return when (key) {
            Key.Enter, Key.Spacebar, Key.DirectionCenter -> {
                if (isShiftPressed) onTeleport() else onWalk()
                true
            }

            else -> false
        }
    }
}

/**
 * Floating 3D Mini-Map HUD overlay modeled on Firestorm & Lumiya:
 * - Translucent radar canvas with region border, camera FOV cone, and rotating/North-up modes
 * - Altitude-coded avatar pips (`▲` above, `●` level, `▼` below)
 * - Tap to walk via autopilot; long-press to local teleport
 * - Respects RLVa `@showminimap=n` and `@showloc=n`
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
    canvasSizeOverride: Dp? = null,
    collapsedToPill: Boolean = false,
    restoreFocusRequester: FocusRequester? = null,
) {
    if (!state.visible || !rlvaCanShowMinimap) return
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val headerFocusRequester = remember { FocusRequester() }
    NonModalPanelFocusEffect(
        panelFocusRequester = headerFocusRequester,
        restoreFocusRequester = restoreFocusRequester,
        focusKey = state.visible,
    )
    val currentSelfPos by rememberUpdatedState(selfPos)
    val currentCameraYawRad by rememberUpdatedState(cameraYawRad)
    val currentZoom by rememberUpdatedState(state.zoom)
    val currentRotateWithCamera by rememberUpdatedState(state.rotateWithCamera)
    val currentOnTapWalk by rememberUpdatedState(onTapWalk)
    val currentOnLongPressTeleport by rememberUpdatedState(onLongPressTeleport)
    val pips = remember(nearbyAvatars, selfId, selfPos.z) {
        MiniMapNavigation.buildAvatarPips(nearbyAvatars, selfId, selfPos.z)
    }

    val widthModifier = if (compact) Modifier.width(168.dp) else Modifier.width(196.dp)
    val radarCanvasSize = canvasSizeOverride ?: if (compact) HUD_MINIMAP_COMPACT_CANVAS else HUD_MINIMAP_STANDARD_CANVAS

    if (collapsedToPill) {
        ThemedHudSurface(
            modifier = modifier
                .then(widthModifier)
                .defaultMinSize(minHeight = 48.dp)
                .semantics { paneTitle = "Mini-Map" }
                .testTag("world_minimap_overlay"),
            accentColor = cs.primary,
            showTopStrip = true,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (rlvaCanShowLocation) {
                        "${selfPos.x.roundToInt()}, ${selfPos.y.roundToInt()}"
                    } else {
                        "Mini-Map"
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .linkpointFocusableHeader(headerFocusRequester),
                )
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("minimap_close_button"),
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Close Mini-Map", modifier = Modifier.size(18.dp))
                }
            }
        }
        return
    }

    ThemedHudSurface(
        modifier = modifier
            .then(widthModifier)
            .semantics { paneTitle = "Mini-Map" }
            .testTag("world_minimap_overlay"),
        accentColor = cs.primary,
        showTopStrip = true,
    ) {
        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (rlvaCanShowLocation) {
                        "${selfPos.x.roundToInt()}, ${selfPos.y.roundToInt()}"
                    } else {
                        "Mini-Map"
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    modifier = Modifier.linkpointFocusableHeader(headerFocusRequester),
                )
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("minimap_close_button"),
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Close Mini-Map", modifier = Modifier.size(18.dp))
                }
            }

            val nearestPip = remember(pips, selfPos) {
                MinimapAccessibility.findNearestPip(pips, selfPos)
            }
            val minimapDescription = remember(selfPos, rlvaCanShowLocation, pips.size, state.zoom.label) {
                MinimapAccessibility.formatContentDescription(
                    selfPos = selfPos,
                    rlvaCanShowLocation = rlvaCanShowLocation,
                    pipCount = pips.size,
                    zoomLabel = state.zoom.label,
                )
            }
            val minimapState = remember(state.rotateWithCamera, state.activeWaypoint, rlvaCanShowLocation) {
                MinimapAccessibility.formatStateDescription(
                    rotateWithCamera = state.rotateWithCamera,
                    activeWaypoint = state.activeWaypoint,
                    rlvaCanShowLocation = rlvaCanShowLocation,
                )
            }

            Box(
                modifier = Modifier
                    .size(radarCanvasSize)
                    .align(Alignment.CenterHorizontally)
                    .linkpointFocusable(shape = look.tileShape)
                    .onKeyEvent { event ->
                        MinimapAccessibility.handleMinimapKeyEvent(
                            key = event.key,
                            type = event.type,
                            isShiftPressed = event.isShiftPressed,
                            onWalk = {
                                val target = nearestPip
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
                                val target = nearestPip
                                if (target != null) {
                                    onLongPressTeleport(target.x, target.y)
                                } else {
                                    onLongPressTeleport(
                                        MinimapAccessibility.REGION_CENTER_COORD,
                                        MinimapAccessibility.REGION_CENTER_COORD,
                                    )
                                }
                            },
                        )
                    }
                    .semantics(
                        properties = MinimapAccessibility.buildMinimapCanvasSemantics(
                            description = minimapDescription,
                            state = minimapState,
                            nearestPip = nearestPip,
                            onWalkToCenter = {
                                onTapWalk(
                                    MinimapAccessibility.REGION_CENTER_COORD,
                                    MinimapAccessibility.REGION_CENTER_COORD,
                                )
                            },
                            onTeleportToCenter = {
                                onLongPressTeleport(
                                    MinimapAccessibility.REGION_CENTER_COORD,
                                    MinimapAccessibility.REGION_CENTER_COORD,
                                )
                            },
                            onWalkToNearest = { pip -> onTapWalk(pip.x, pip.y) },
                            onTeleportToNearest = { pip -> onLongPressTeleport(pip.x, pip.y) },
                        ),
                    )
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { offset ->
                                val u = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                val v = (offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                                val (rx, ry) = MiniMapNavigation.normalizedTapToRegionCoord(
                                    u = u,
                                    v = v,
                                    centerX = currentSelfPos.x,
                                    centerY = currentSelfPos.y,
                                    zoom = currentZoom,
                                    rotateWithCamera = currentRotateWithCamera,
                                    cameraYawRad = currentCameraYawRad,
                                )
                                currentOnTapWalk(rx, ry)
                            },
                            onLongPress = { offset ->
                                val u = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                val v = (offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                                val (rx, ry) = MiniMapNavigation.normalizedTapToRegionCoord(
                                    u = u,
                                    v = v,
                                    centerX = currentSelfPos.x,
                                    centerY = currentSelfPos.y,
                                    zoom = currentZoom,
                                    rotateWithCamera = currentRotateWithCamera,
                                    cameraYawRad = currentCameraYawRad,
                                )
                                currentOnLongPressTeleport(rx, ry)
                            },
                        )
                    }
                    .testTag("minimap_canvas"),
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val center = Offset(w * 0.5f, h * 0.5f)

                    // Clamped >= 3.0:1 radar grid rings and crosshairs
                    drawCircle(color = lp.trackOutline, radius = w * 0.25f, center = center, style = Stroke(1f))
                    drawCircle(color = lp.trackOutline, radius = w * 0.48f, center = center, style = Stroke(1f))
                    drawLine(lp.trackOutline, Offset(0f, h * 0.5f), Offset(w, h * 0.5f), strokeWidth = 1f)
                    drawLine(lp.trackOutline, Offset(w * 0.5f, 0f), Offset(w * 0.5f, h), strokeWidth = 1f)

                    // Camera FOV cone
                    val coneAngle = if (state.rotateWithCamera) {
                        -PI.toFloat() * 0.5f
                    } else {
                        -cameraYawRad
                    }
                    val coneLen = w * 0.34f
                    val halfFov = 0.42f
                    val conePath = Path().apply {
                        moveTo(center.x, center.y)
                        lineTo(center.x + cos(coneAngle - halfFov) * coneLen, center.y + sin(coneAngle - halfFov) * coneLen)
                        lineTo(center.x + cos(coneAngle + halfFov) * coneLen, center.y + sin(coneAngle + halfFov) * coneLen)
                        close()
                    }
                    drawPath(conePath, color = cs.primary.copy(alpha = 0.22f))

                    // Active Waypoint Beacon
                    state.activeWaypoint?.let { wp ->
                        val (wu, wv) = MiniMapNavigation.projectToNormalized(
                            worldX = wp.x,
                            worldY = wp.y,
                            centerX = selfPos.x,
                            centerY = selfPos.y,
                            zoom = state.zoom,
                            rotateWithCamera = state.rotateWithCamera,
                            cameraYawRad = cameraYawRad,
                        )
                        val wpPt = Offset(wu.coerceIn(0.05f, 0.95f) * w, wv.coerceIn(0.05f, 0.95f) * h)
                        drawLine(cs.tertiary.copy(alpha = 0.65f), center, wpPt, strokeWidth = 2f)
                        drawCircle(cs.tertiary, radius = 5f, center = wpPt)
                    }

                    // Height-coded nearby avatar pips
                    for (pip in pips) {
                        val (u, v) = MiniMapNavigation.projectToNormalized(
                            worldX = pip.x,
                            worldY = pip.y,
                            centerX = selfPos.x,
                            centerY = selfPos.y,
                            zoom = state.zoom,
                            rotateWithCamera = state.rotateWithCamera,
                            cameraYawRad = cameraYawRad,
                        )
                        if (u !in 0.04f..0.96f || v !in 0.04f..0.96f) continue
                        val pt = Offset(u * w, v * h)
                        when (pip.altitude) {
                            AltitudeRelation.LEVEL -> drawCircle(cs.secondary, radius = 4f, center = pt)

                            AltitudeRelation.ABOVE -> {
                                val tri = Path().apply {
                                    moveTo(pt.x, pt.y - 5f)
                                    lineTo(pt.x - 4.5f, pt.y + 4f)
                                    lineTo(pt.x + 4.5f, pt.y + 4f)
                                    close()
                                }
                                drawPath(tri, color = cs.secondary)
                            }

                            AltitudeRelation.BELOW -> {
                                val tri = Path().apply {
                                    moveTo(pt.x, pt.y + 5f)
                                    lineTo(pt.x - 4.5f, pt.y - 4f)
                                    lineTo(pt.x + 4.5f, pt.y - 4f)
                                    close()
                                }
                                drawPath(tri, color = cs.secondary)
                            }
                        }
                    }

                    // Self dot
                    drawCircle(cs.primary, radius = 5f, center = center)
                    drawCircle(cs.onPrimary, radius = 2f, center = center)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ThemedHudChip(
                    label = state.zoom.label,
                    onClick = onCycleZoom,
                    accent = cs.primary,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("minimap_zoom_button"),
                )
                ThemedHudChip(
                    label = if (state.rotateWithCamera) "Cam" else "N↑",
                    icon = Icons.Filled.Explore,
                    checked = !state.rotateWithCamera,
                    stateDescription = if (state.rotateWithCamera) "Rotate with camera" else "North up",
                    accent = cs.primary,
                    onClick = onToggleRotate,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("minimap_rotate_button"),
                )
            }

            Text(
                text = stringResource(R.string.world_world_minimap_tap_walk_hold_tp),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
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
) {
    val tracker = remember { AutoPilotAnnouncementTracker() }
    var liveAnnouncement by remember { mutableStateOf("") }
    val snapshot = AutoPilotAnnouncementHelper.snapshotForWaypoint(waypoint, autoPilotState)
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
    val statusText = when {
        step != null -> "${step.distanceMeters.roundToInt()}m ${step.cardinal} · ${waypoint.label ?: "(${waypoint.x.roundToInt()}, ${waypoint.y.roundToInt()})"}"
        else -> "Autopilot Active"
    }

    ThemedHudSurface(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("world_autopilot_strip"),
        accentColor = cs.tertiary,
        containerColorOverride = cs.tertiaryContainer,
        contentColorOverride = cs.onTertiaryContainer,
        borderOverride = BorderStroke(1.dp, cs.tertiary),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Filled.Navigation, contentDescription = "Autopilot Waypoint", modifier = Modifier.size(16.dp))
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            IconButton(
                onClick = onStop,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("autopilot_stop_button"),
            ) {
                Icon(Icons.Filled.Stop, contentDescription = "Stop Autopilot", modifier = Modifier.size(18.dp))
            }
        }
    }
}
