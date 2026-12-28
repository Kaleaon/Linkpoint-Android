package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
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
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.ParcelOverlayGrid
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.parcel.ParcelOverlaySnapshot
import app.linkpoint.core.scene.AltitudeRelation
import app.linkpoint.core.scene.MiniMapAvatarPip
import app.linkpoint.core.scene.MiniMapChatRanges
import app.linkpoint.core.scene.MiniMapMarkColor
import app.linkpoint.core.scene.MiniMapNavigation
import app.linkpoint.core.scene.MiniMapObjectDot
import app.linkpoint.core.scene.MiniMapRelationshipKind
import app.linkpoint.core.scene.MiniMapSpatialPin
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaypointTarget
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.MapTileLoader
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MINIMAP_OVERLAY_SCRIM_ALPHA
import app.linkpoint.viewer.theme.MapCartographicPalette
import app.linkpoint.viewer.theme.RadarPerimeterStyle
import app.linkpoint.viewer.theme.RadarRingStyle
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.mapCartographicPalette
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AutoPilotAnnouncementHelper
import app.linkpoint.viewer.ui.components.AutoPilotAnnouncementTracker
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.NonModalPanelFocusEffect
import app.linkpoint.viewer.ui.components.PIP_BOY_SHOUT_RING_ALPHA
import app.linkpoint.viewer.ui.components.PIP_BOY_WHISPER_RING_ALPHA
import app.linkpoint.viewer.ui.components.PipBoyMapTerrainScrimOverlay
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.TransitionPoliteAnnouncer
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioCustomAccessibilityAction
import app.linkpoint.viewer.ui.components.autoPilotAnnouncementLabels
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.linkpointFocusableHeader
import app.linkpoint.viewer.ui.components.pipBoyMapBackdropColor
import app.linkpoint.viewer.ui.components.rememberHighContrastEnabled
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

internal object MinimapAccessibility {
    const val REGION_CENTER_COORD = 128f
    const val MASKED_RESIDENT_NAME = "A resident"

    fun displayNameForPip(
        pip: MiniMapAvatarPip,
        rlvaCanShowNames: Boolean,
        context: android.content.Context? = null,
        maskedName: String = MASKED_RESIDENT_NAME,
        residentFallback: String = "Resident",
    ): String = if (!rlvaCanShowNames) {
        context?.getString(R.string.world_minimap_masked_resident_name) ?: maskedName
    } else {
        pip.name.takeIf { it.isNotBlank() }
            ?: context?.getString(app.linkpoint.viewer.R.string.world_minimap_resident_fallback)
            ?: residentFallback
    }

    fun relationshipLabel(
        relationship: MiniMapRelationshipKind,
        friendLabel: String = "Friend",
        blockedLabel: String = "Blocked",
        residentLabel: String = "Resident",
    ): String = when (relationship) {
        MiniMapRelationshipKind.FRIEND -> friendLabel
        MiniMapRelationshipKind.BLOCKED -> blockedLabel
        MiniMapRelationshipKind.RESIDENT -> residentLabel
    }

    fun altitudeArrow(altitude: AltitudeRelation): String = when (altitude) {
        AltitudeRelation.ABOVE -> "▲"
        AltitudeRelation.LEVEL -> "●"
        AltitudeRelation.BELOW -> "▼"
    }

    fun formatCalloutMetadata(
        distanceMeters: Int,
        altitude: AltitudeRelation,
        altitudeStatusText: String,
        relationshipLabel: String,
        rlvaCanShowLocation: Boolean,
    ): String = if (rlvaCanShowLocation) {
        "${distanceMeters}m · $altitudeStatusText · $relationshipLabel"
    } else {
        "${altitudeArrow(altitude)} · $relationshipLabel"
    }

    fun formatContentDescription(
        selfPos: Vec3,
        rlvaCanShowLocation: Boolean,
        pipCount: Int,
        zoomLabel: String,
        friendCount: Int = 0,
        blockedCount: Int = 0,
    ): UiText {
        val avatarLabel = UiText.PluralResource(R.plurals.world_minimap_nearby_avatars, pipCount, pipCount)
        val roleBreakdown: UiText? = when {
            friendCount > 0 && blockedCount > 0 -> UiText.StringResource(
                R.string.social_radar_list_join,
                UiText.PluralResource(R.plurals.world_minimap_friend_count, friendCount, friendCount),
                UiText.PluralResource(R.plurals.world_minimap_blocked_count, blockedCount, blockedCount),
            )

            friendCount > 0 -> UiText.PluralResource(R.plurals.world_minimap_friend_count, friendCount, friendCount)

            blockedCount > 0 -> UiText.PluralResource(R.plurals.world_minimap_blocked_count, blockedCount, blockedCount)

            else -> null
        }
        return if (rlvaCanShowLocation) {
            if (roleBreakdown != null) {
                UiText.StringResource(
                    R.string.world_minimap_cd_with_location_roles,
                    selfPos.x.roundToInt(),
                    selfPos.y.roundToInt(),
                    zoomLabel,
                    avatarLabel,
                    roleBreakdown,
                )
            } else {
                UiText.StringResource(
                    R.string.world_minimap_cd_with_location,
                    selfPos.x.roundToInt(),
                    selfPos.y.roundToInt(),
                    zoomLabel,
                    avatarLabel,
                )
            }
        } else {
            if (roleBreakdown != null) {
                UiText.StringResource(
                    R.string.world_minimap_cd_restricted_roles,
                    zoomLabel,
                    avatarLabel,
                    roleBreakdown,
                )
            } else {
                UiText.StringResource(
                    R.string.world_minimap_cd_restricted,
                    zoomLabel,
                    avatarLabel,
                )
            }
        }
    }

    fun formatStateDescription(
        rotateWithCamera: Boolean,
        activeWaypoint: WaypointTarget?,
        rlvaCanShowLocation: Boolean,
        cameraUpLabel: String = "Camera-up",
        northUpLabel: String = "North-up",
        formatWithWaypoint: (String, String) -> String = { orientation, target ->
            "$orientation, waypoint $target"
        },
        formatWithWaypointActive: (String) -> String = { orientation ->
            "$orientation, waypoint active"
        },
    ): String {
        val orientation = if (rotateWithCamera) cameraUpLabel else northUpLabel
        val waypoint = activeWaypoint ?: return orientation
        return if (rlvaCanShowLocation) {
            val target =
                waypoint.label?.takeIf { it.isNotBlank() }
                    ?: "${waypoint.x.roundToInt()}, ${waypoint.y.roundToInt()}"
            formatWithWaypoint(orientation, target)
        } else {
            formatWithWaypointActive(orientation)
        }
    }

    fun findNearestPip(pips: List<MiniMapAvatarPip>, selfPos: Vec3): MiniMapAvatarPip? = pips.minByOrNull { pip ->
        hypot((pip.x - selfPos.x).toDouble(), (pip.y - selfPos.y).toDouble())
    }

    data class MinimapCanvasSemanticsLabels(
        val walkToCenter: String = "Walk to region center",
        val teleportToCenter: String = "Teleport to region center",
        val nearestAvatarFallback: String = "nearest avatar",
        val formatInspectTarget: (String) -> String = { "Inspect $it" },
        val formatWalkTarget: (String) -> String = { "Walk to $it" },
        val formatTeleportTarget: (String) -> String = { "Teleport to $it" },
    ) {
        companion object {
            val DEFAULT = MinimapCanvasSemanticsLabels()
        }
    }

    @Composable
    fun localizedCanvasSemanticsLabels(): MinimapCanvasSemanticsLabels {
        val res = LocalContext.current.resources
        return MinimapCanvasSemanticsLabels(
            walkToCenter = stringResource(R.string.world_minimap_action_walk_center),
            teleportToCenter = stringResource(R.string.world_minimap_action_teleport_center),
            nearestAvatarFallback = stringResource(R.string.world_minimap_nearest_avatar_fallback),
            formatInspectTarget = { target -> res.getString(R.string.world_minimap_action_inspect_target, target) },
            formatWalkTarget = { target -> res.getString(R.string.world_minimap_action_walk_target, target) },
            formatTeleportTarget = { target -> res.getString(R.string.world_minimap_action_teleport_target, target) },
        )
    }

    fun buildMinimapCanvasSemantics(
        description: String,
        state: String,
        nearestPip: MiniMapAvatarPip?,
        onWalkToCenter: () -> Unit,
        onTeleportToCenter: () -> Unit,
        onWalkToNearest: ((MiniMapAvatarPip) -> Unit)? = null,
        onTeleportToNearest: ((MiniMapAvatarPip) -> Unit)? = null,
        rlvaCanShowNames: Boolean = true,
        onSelectNearest: ((MiniMapAvatarPip) -> Unit)? = null,
        labels: MinimapCanvasSemanticsLabels = MinimapCanvasSemanticsLabels.DEFAULT,
        maskedResidentName: String = MASKED_RESIDENT_NAME,
        panNorthLabel: String = "Pan north",
        panSouthLabel: String = "Pan south",
        panEastLabel: String = "Pan east",
        panWestLabel: String = "Pan west",
        onPanNorth: (() -> Unit)? = null,
        onPanSouth: (() -> Unit)? = null,
        onPanEast: (() -> Unit)? = null,
        onPanWest: (() -> Unit)? = null,
        performUiAudio: (UiInteractionSound) -> Unit = {},
    ): SemanticsPropertyReceiver.() -> Unit = {
        contentDescription = description
        stateDescription = state
        customActions = buildList {
            add(
                audioCustomAccessibilityAction(labels.walkToCenter, performUiAudio) {
                    onWalkToCenter()
                    true
                },
            )
            add(
                audioCustomAccessibilityAction(labels.teleportToCenter, performUiAudio) {
                    onTeleportToCenter()
                    true
                },
            )
            if (nearestPip != null) {
                val targetName = if (!rlvaCanShowNames) {
                    maskedResidentName
                } else {
                    nearestPip.name.takeIf { it.isNotBlank() } ?: labels.nearestAvatarFallback
                }
                if (onSelectNearest != null) {
                    add(
                        audioCustomAccessibilityAction(labels.formatInspectTarget(targetName), performUiAudio) {
                            onSelectNearest(nearestPip)
                            true
                        },
                    )
                }
                if (onWalkToNearest != null) {
                    add(
                        audioCustomAccessibilityAction(labels.formatWalkTarget(targetName), performUiAudio) {
                            onWalkToNearest(nearestPip)
                            true
                        },
                    )
                }
                if (onTeleportToNearest != null) {
                    add(
                        audioCustomAccessibilityAction(labels.formatTeleportTarget(targetName), performUiAudio) {
                            onTeleportToNearest(nearestPip)
                            true
                        },
                    )
                }
            }
            if (onPanNorth != null) {
                add(
                    audioCustomAccessibilityAction(panNorthLabel, performUiAudio) {
                        onPanNorth()
                        true
                    },
                )
            }
            if (onPanSouth != null) {
                add(
                    audioCustomAccessibilityAction(panSouthLabel, performUiAudio) {
                        onPanSouth()
                        true
                    },
                )
            }
            if (onPanEast != null) {
                add(
                    audioCustomAccessibilityAction(panEastLabel, performUiAudio) {
                        onPanEast()
                        true
                    },
                )
            }
            if (onPanWest != null) {
                add(
                    audioCustomAccessibilityAction(panWestLabel, performUiAudio) {
                        onPanWest()
                        true
                    },
                )
            }
        }
    }

    fun handleMinimapKeyEvent(
        key: Key,
        type: KeyEventType,
        isShiftPressed: Boolean,
        onWalk: () -> Unit,
        onTeleport: () -> Unit,
        onPanNorth: (() -> Unit)? = null,
        onPanSouth: (() -> Unit)? = null,
        onPanEast: (() -> Unit)? = null,
        onPanWest: (() -> Unit)? = null,
    ): Boolean {
        if (type != KeyEventType.KeyDown) return false
        return when (key) {
            Key.Enter, Key.Spacebar, Key.DirectionCenter -> {
                if (isShiftPressed) onTeleport() else onWalk()
                true
            }

            Key.DirectionUp -> onPanNorth?.let {
                it()
                true
            } ?: false

            Key.DirectionDown -> onPanSouth?.let {
                it()
                true
            } ?: false

            Key.DirectionRight -> onPanEast?.let {
                it()
                true
            } ?: false

            Key.DirectionLeft -> onPanWest?.let {
                it()
                true
            } ?: false

            else -> false
        }
    }
}

internal class MinimapPerfProbe {
    var overlayCompositions: Int = 0
    var headerCompositions: Int = 0
    var menuCompositions: Int = 0
    var bottomChipsCompositions: Int = 0
    var radarCanvasDraws: Int = 0
    var parcelGridRenders: Int = 0
    var parcelOverlayDraws: Int = 0
    var parcelOverlayClears: Int = 0
}

internal val LocalMinimapPerfProbe = staticCompositionLocalOf<MinimapPerfProbe?> { null }

internal data class QuantizedSelfPos(
    val x: Int,
    val y: Int,
    val z: Int,
)

internal data class MinimapAccessibilitySnapshot(
    val nearestPip: MiniMapAvatarPip?,
    val description: String,
    val stateDescription: String,
)
