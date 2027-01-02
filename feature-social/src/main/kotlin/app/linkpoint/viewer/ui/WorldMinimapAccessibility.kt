package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.stateDescription
import app.linkpoint.core.scene.AltitudeRelation
import app.linkpoint.core.scene.MiniMapAvatarPip
import app.linkpoint.core.scene.MiniMapNavigation
import app.linkpoint.core.scene.MiniMapRelationshipKind
import app.linkpoint.core.scene.MiniMapSpatialPin
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaypointTarget
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioCustomAccessibilityAction
import kotlin.math.hypot
import kotlin.math.roundToInt
import app.linkpoint.feature.social.R as FeatureSocialR

object MinimapAccessibility {
    const val REGION_CENTER_COORD = 128f
    const val MASKED_RESIDENT_NAME = "A resident"

    fun displayNameForPip(
        pip: MiniMapAvatarPip,
        rlvaCanShowNames: Boolean,
        context: android.content.Context? = null,
        maskedName: String = MASKED_RESIDENT_NAME,
        residentFallback: String = "Resident",
    ): String = if (!rlvaCanShowNames) {
        context?.getString(FeatureSocialR.string.world_minimap_masked_resident_name) ?: maskedName
    } else {
        pip.name.takeIf { it.isNotBlank() }
            ?: context?.getString(ViewerResourceBridge.stringResByName("world_minimap_resident_fallback", "Resident"))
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
        val avatarLabel = UiText.PluralResource(ViewerResourceBridge.pluralResByName("world_minimap_nearby_avatars", "%1\$d nearby avatar", "%1\$d nearby avatars"), pipCount, pipCount)
        val roleBreakdown: UiText? = when {
            friendCount > 0 && blockedCount > 0 -> UiText.StringResource(
                ViewerResourceBridge.stringResByName("social_radar_list_join", "%1\$s, %2\$s"),
                UiText.PluralResource(ViewerResourceBridge.pluralResByName("world_minimap_friend_count", "%1\$d friend", "%1\$d friends"), friendCount, friendCount),
                UiText.PluralResource(ViewerResourceBridge.pluralResByName("world_minimap_blocked_count", "%1\$d blocked", "%1\$d blocked"), blockedCount, blockedCount),
            )

            friendCount > 0 -> UiText.PluralResource(ViewerResourceBridge.pluralResByName("world_minimap_friend_count", "%1\$d friend", "%1\$d friends"), friendCount, friendCount)

            blockedCount > 0 -> UiText.PluralResource(ViewerResourceBridge.pluralResByName("world_minimap_blocked_count", "%1\$d blocked", "%1\$d blocked"), blockedCount, blockedCount)

            else -> null
        }
        return if (rlvaCanShowLocation) {
            if (roleBreakdown != null) {
                UiText.StringResource(
                    ViewerResourceBridge.stringResByName("world_minimap_cd_with_location_roles", "Mini-Map at %1\$d, %2\$d, zoom %3\$s, %4\$s, %5\$s"),
                    selfPos.x.roundToInt(),
                    selfPos.y.roundToInt(),
                    zoomLabel,
                    avatarLabel,
                    roleBreakdown,
                )
            } else {
                UiText.StringResource(
                    ViewerResourceBridge.stringResByName("world_minimap_cd_with_location", "Mini-Map at %1\$d, %2\$d, zoom %3\$s, %4\$s"),
                    selfPos.x.roundToInt(),
                    selfPos.y.roundToInt(),
                    zoomLabel,
                    avatarLabel,
                )
            }
        } else {
            if (roleBreakdown != null) {
                UiText.StringResource(
                    ViewerResourceBridge.stringResByName("world_minimap_cd_restricted_roles", "Mini-Map, zoom %1\$s, %2\$s, %3\$s"),
                    zoomLabel,
                    avatarLabel,
                    roleBreakdown,
                )
            } else {
                UiText.StringResource(
                    ViewerResourceBridge.stringResByName("world_minimap_cd_restricted", "Mini-Map, zoom %1\$s, %2\$s"),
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
        crosshairCoords: Pair<Float, Float>? = null,
        crosshairPinTitle: String? = null,
        formatCrosshairWithLocation: (Int, Int) -> String = { x, y -> "crosshair $x, $y" },
        crosshairLocationHiddenLabel: String = "crosshair location hidden",
        formatCrosshairPin: (String) -> String = { title -> "pin $title" },
    ): String {
        val orientation = if (rotateWithCamera) cameraUpLabel else northUpLabel
        val base = if (activeWaypoint == null) {
            orientation
        } else if (rlvaCanShowLocation) {
            val target =
                activeWaypoint.label?.takeIf { it.isNotBlank() }
                    ?: "${activeWaypoint.x.roundToInt()}, ${activeWaypoint.y.roundToInt()}"
            formatWithWaypoint(orientation, target)
        } else {
            formatWithWaypointActive(orientation)
        }
        val crosshair = crosshairCoords ?: return base
        val crosshairClause = if (rlvaCanShowLocation) {
            formatCrosshairWithLocation(crosshair.first.roundToInt(), crosshair.second.roundToInt())
        } else {
            crosshairLocationHiddenLabel
        }
        val pinClause = crosshairPinTitle?.takeIf { it.isNotBlank() }?.let(formatCrosshairPin)
        return buildString {
            append(base)
            append(", ")
            append(crosshairClause)
            if (pinClause != null) {
                append(", ")
                append(pinClause)
            }
        }
    }

    fun resolveCrosshairPin(
        pins: List<MiniMapSpatialPin>,
        selfPos: Vec3,
        panOffsetX: Float,
        panOffsetY: Float,
        canvasWidthPx: Float,
        canvasHeightPx: Float,
        spanMeters: Float,
        rotateWithCamera: Boolean,
        cameraYawRad: Float,
        hitRadiusPx: Float,
    ): MiniMapSpatialPin? {
        if (pins.isEmpty() || canvasWidthPx <= 0f || canvasHeightPx <= 0f || hitRadiusPx <= 0f) return null
        val (cx, cy) = MiniMapNavigation.viewportCenter(
            selfPos = selfPos,
            panOffsetX = panOffsetX,
            panOffsetY = panOffsetY,
        )
        return MiniMapNavigation.hitTestPin(
            pins = pins,
            tapX = canvasWidthPx * 0.5f,
            tapY = canvasHeightPx * 0.5f,
            canvasWidth = canvasWidthPx,
            canvasHeight = canvasHeightPx,
            centerX = cx,
            centerY = cy,
            spanMeters = spanMeters,
            rotateWithCamera = rotateWithCamera,
            cameraYawRad = cameraYawRad,
            hitRadiusPx = hitRadiusPx,
        )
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
        val inspectCrosshair: String = "Inspect parcel at crosshair",
        val openPinFallback: String = "Open Pin",
        val formatOpenPin: (String) -> String = { "Open pin $it" },
    ) {
        companion object {
            val DEFAULT = MinimapCanvasSemanticsLabels()
        }
    }

    @Composable
    fun localizedCanvasSemanticsLabels(): MinimapCanvasSemanticsLabels {
        val res = LocalContext.current.resources
        return MinimapCanvasSemanticsLabels(
            walkToCenter = stringResource(FeatureSocialR.string.world_minimap_action_walk_center),
            teleportToCenter = stringResource(FeatureSocialR.string.world_minimap_action_teleport_center),
            nearestAvatarFallback = stringResource(FeatureSocialR.string.world_minimap_nearest_avatar_fallback),
            formatInspectTarget = { target -> res.getString(FeatureSocialR.string.world_minimap_action_inspect_target, target) },
            formatWalkTarget = { target -> res.getString(FeatureSocialR.string.world_minimap_action_walk_target, target) },
            formatTeleportTarget = { target -> res.getString(FeatureSocialR.string.world_minimap_action_teleport_target, target) },
            inspectCrosshair = stringResource(FeatureSocialR.string.world_minimap_action_inspect_crosshair),
            openPinFallback = stringResource(FeatureSocialR.string.world_minimap_soft_key_open_pin),
            formatOpenPin = { title -> res.getString(FeatureSocialR.string.world_minimap_action_open_pin, title) },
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
        crosshairPin: MiniMapSpatialPin? = null,
        onSelectCrosshairPin: ((MiniMapSpatialPin) -> Unit)? = null,
        onInspectCrosshair: (() -> Unit)? = null,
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
            if (crosshairPin != null && onSelectCrosshairPin != null) {
                val pinLabel = crosshairPin.title.takeIf { it.isNotBlank() }
                    ?.let(labels.formatOpenPin)
                    ?: labels.openPinFallback
                add(
                    audioCustomAccessibilityAction(pinLabel, performUiAudio) {
                        onSelectCrosshairPin(crosshairPin)
                        true
                    },
                )
            }
            if (onInspectCrosshair != null) {
                add(
                    audioCustomAccessibilityAction(labels.inspectCrosshair, performUiAudio) {
                        onInspectCrosshair()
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
        onInspect: (() -> Unit)? = null,
    ): Boolean {
        if (type != KeyEventType.KeyDown) return false
        return when (key) {
            Key.Enter, Key.Spacebar, Key.DirectionCenter -> {
                if (isShiftPressed) onTeleport() else onWalk()
                true
            }

            Key.Menu, Key.SoftLeft -> onInspect?.let {
                it()
                true
            } ?: false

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

class MinimapPerfProbe {
    var hudCompositions: Int = 0
    var overlayCompositions: Int = 0
    var headerCompositions: Int = 0
    var menuCompositions: Int = 0
    var bottomChipsCompositions: Int = 0
    var radarCanvasDraws: Int = 0
    var lastDrawnObjectDotCount: Int = 0
    var parcelGridRenders: Int = 0
    var parcelOverlayDraws: Int = 0
    var parcelOverlayClears: Int = 0
}

val LocalMinimapPerfProbe = staticCompositionLocalOf<MinimapPerfProbe?> { null }

data class QuantizedSelfPos(
    val x: Int,
    val y: Int,
    val z: Int,
)

data class MinimapAccessibilitySnapshot(
    val nearestPip: MiniMapAvatarPip?,
    val description: String,
    val stateDescription: String,
)
