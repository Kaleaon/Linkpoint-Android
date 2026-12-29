package app.linkpoint.viewer.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.UiInteractionSound
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

object RadarAccessibility {
    const val EMPTY_SUMMARY = "Region radar: 0 other avatars nearby"
    const val EMPTY_OBJECT_SUMMARY = "Region radar: 0 nearby objects detected"
    const val WHISPER_RANGE_METERS = 10f
    const val SAY_RANGE_METERS = 20f
    const val SHOUT_RANGE_METERS = 100f
    const val REGION_SIZE_METERS = 256f
    const val POLAR_RADIUS_FRACTION = 0.44f

    fun resolveMarkerKind(
        avatarId: UUID,
        friendIds: Set<UUID>,
        mutedIds: Set<UUID>,
    ): RadarMarkerKind = when {
        avatarId in mutedIds -> RadarMarkerKind.BLOCKED
        avatarId in friendIds -> RadarMarkerKind.FRIEND
        else -> RadarMarkerKind.RESIDENT
    }

    /**
     * In chat range only for a usable wire distance: a negative or
     * non-finite distance is unknown (see [classifyDistanceBand]'s
     * OUT_OF_RANGE), never "within 20 m" just because -5 <= 20.
     */
    fun isInChatRange(distanceMeters: Float): Boolean = distanceMeters.isFinite() && distanceMeters >= 0f &&
        distanceMeters <= SAY_RANGE_METERS

    /**
     * Rounded meters for a distance chip, or null (unknown) for a
     * negative/non-finite wire distance: "-5m" is a fabricated
     * measurement, while a genuine 0 still renders as 0.
     */
    fun displayRoundedMeters(distanceMeters: Float): Int? = if (distanceMeters.isFinite() && distanceMeters >= 0f) {
        saturatingRoundedMeters(distanceMeters)
    } else {
        null
    }

    fun classifyDistanceBand(distanceMeters: Float): RadarDistanceBand = when {
        !distanceMeters.isFinite() || distanceMeters < 0f -> RadarDistanceBand.OUT_OF_RANGE
        distanceMeters <= WHISPER_RANGE_METERS -> RadarDistanceBand.WHISPER
        distanceMeters <= SAY_RANGE_METERS -> RadarDistanceBand.CHAT
        distanceMeters <= SHOUT_RANGE_METERS -> RadarDistanceBand.SHOUT
        else -> RadarDistanceBand.OUT_OF_RANGE
    }

    private val COMPASS_DIRECTIONS = arrayOf(
        ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_COMPASS_NORTH),
        ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_COMPASS_NORTH_EAST),
        ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_COMPASS_EAST),
        ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_COMPASS_SOUTH_EAST),
        ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_COMPASS_SOUTH),
        ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_COMPASS_SOUTH_WEST),
        ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_COMPASS_WEST),
        ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_COMPASS_NORTH_WEST),
    )

    /**
     * Round a meter value for display without ever throwing: Kotlin's
     * roundToInt throws on NaN and on magnitudes outside the Int range,
     * and radar distances come from the wire, where a corrupt or hostile
     * value (NaN position, 1e30 explicit distance) must not crash the
     * radar. NaN is unknown (null); infinities and overflow saturate to
     * the Int bounds; in-range values round exactly as roundToInt does.
     */
    fun saturatingRoundedMeters(meters: Double): Int? = when {
        meters.isNaN() -> null
        meters >= Int.MAX_VALUE.toDouble() -> Int.MAX_VALUE
        meters <= Int.MIN_VALUE.toDouble() -> Int.MIN_VALUE
        else -> meters.roundToInt()
    }

    fun saturatingRoundedMeters(meters: Float): Int? = saturatingRoundedMeters(meters.toDouble())

    /**
     * Maps Second Life horizontal offset ([dx] East, [dy] North) to an 8-point compass bearing.
     * 0° = North (+Y), 90° = East (+X), 180° = South (-Y), 270° = West (-X).
     * Null when the offset is non-finite or zero: no bearing is known
     * (a same-position target has no direction, never North).
     */
    fun compassBearing(dx: Double, dy: Double): Int? {
        // A non-finite offset has no bearing; atan2(NaN, ..) would
        // silently report North, inventing a direction.
        if (!dx.isFinite() || !dy.isFinite()) return null
        if (dx == 0.0 && dy == 0.0) return null
        val deg = Math.toDegrees(atan2(dx, dy))
        val normalized = ((deg % 360.0) + 360.0) % 360.0
        val sector = floor((normalized + 22.5) / 45.0).toInt() % 8
        return COMPASS_DIRECTIONS[sector]
    }

    /** Maximum pixel radius of the outer 100m polar scope ring on a canvas of [canvasWidth] × [canvasHeight]. */
    fun polarScopeMaxRadiusPx(canvasWidth: Float, canvasHeight: Float): Float = min(canvasWidth, canvasHeight).coerceAtLeast(1f) * POLAR_RADIUS_FRACTION

    /** Pixel radius for a concentric ring at [rangeMeters] under square-root polar scaling. */
    fun polarRingRadiusPx(
        rangeMeters: Float,
        canvasWidth: Float,
        canvasHeight: Float,
        maxRangeMeters: Float = SHOUT_RANGE_METERS,
    ): Float {
        val maxR = polarScopeMaxRadiusPx(canvasWidth, canvasHeight)
        val frac = (rangeMeters / maxRangeMeters.coerceAtLeast(1f)).coerceIn(0f, 1f)
        return sqrt(frac) * maxR
    }

    /**
     * Self-centered square-root polar projection matching canonical `RadarScope.jsx`.
     * Self is always plotted at the canvas center `(canvasWidth / 2, canvasHeight / 2)`,
     * expanding nearby whisper/chat targets and preventing edge clipping near region borders.
     */
    fun polarCoordsToCanvasOffset(
        targetX: Float,
        targetY: Float,
        selfX: Float,
        selfY: Float,
        canvasWidth: Float,
        canvasHeight: Float,
        maxRangeMeters: Float = SHOUT_RANGE_METERS,
    ): Offset {
        val cx = canvasWidth / 2f
        val cy = canvasHeight / 2f
        val dx = targetX - selfX
        val dy = targetY - selfY
        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (!dist.isFinite() || dist <= 1e-4f) return Offset(cx, cy)
        val r = polarRingRadiusPx(dist, canvasWidth, canvasHeight, maxRangeMeters)
        val ux = dx / dist
        val uy = dy / dist
        // +X East -> right (+canvasX), +Y North -> up (-canvasY)
        return Offset(cx + ux * r, cy - uy * r)
    }

    /** Inverse square-root polar mapping from a canvas tap ([tapX], [tapY]) to clamped region coordinates (0..256). */
    fun polarCanvasOffsetToRegionCoords(
        tapX: Float,
        tapY: Float,
        selfX: Float,
        selfY: Float,
        canvasWidth: Float,
        canvasHeight: Float,
        maxRangeMeters: Float = SHOUT_RANGE_METERS,
    ): Pair<Float, Float> {
        val cx = canvasWidth / 2f
        val cy = canvasHeight / 2f
        val vx = tapX - cx
        val vy = cy - tapY
        val rPx = hypot(vx.toDouble(), vy.toDouble()).toFloat()
        if (!rPx.isFinite() || rPx <= 1e-4f) {
            return selfX.coerceIn(0f, REGION_SIZE_METERS) to selfY.coerceIn(0f, REGION_SIZE_METERS)
        }
        val maxR = polarScopeMaxRadiusPx(canvasWidth, canvasHeight)
        val normR = (rPx / maxR).coerceIn(0f, 1f)
        val distMeters = normR * normR * maxRangeMeters
        val rx = (selfX + (vx / rPx) * distMeters).coerceIn(0f, REGION_SIZE_METERS)
        val ry = (selfY + (vy / rPx) * distMeters).coerceIn(0f, REGION_SIZE_METERS)
        return rx to ry
    }

    /** Find the nearest avatar dot within [hitRadiusPx] of a polar canvas tap, or null if none was hit. */
    fun hitTestAvatarOnCanvas(
        tapX: Float,
        tapY: Float,
        selfX: Float,
        selfY: Float,
        canvasWidth: Float,
        canvasHeight: Float,
        nearby: List<NearbyAvatar>,
        hitRadiusPx: Float,
    ): NearbyAvatar? {
        var best: NearbyAvatar? = null
        var bestDist = hitRadiusPx
        for (a in nearby) {
            val pos = polarCoordsToCanvasOffset(
                targetX = a.x.toFloat(),
                targetY = a.y.toFloat(),
                selfX = selfX,
                selfY = selfY,
                canvasWidth = canvasWidth,
                canvasHeight = canvasHeight,
            )
            val dist = hypot((pos.x - tapX).toDouble(), (pos.y - tapY).toDouble()).toFloat()
            if (dist <= bestDist) {
                bestDist = dist
                best = a
            }
        }
        return best
    }

    /** Find the nearest object blip within [hitRadiusPx] of a polar canvas tap, or null if none was hit. */
    fun hitTestObjectOnCanvas(
        tapX: Float,
        tapY: Float,
        selfX: Float,
        selfY: Float,
        canvasWidth: Float,
        canvasHeight: Float,
        nearbyObjects: List<AreaSearchItem>,
        hitRadiusPx: Float,
    ): AreaSearchItem? {
        var best: AreaSearchItem? = null
        var bestDist = hitRadiusPx
        for (obj in nearbyObjects) {
            val pos = polarCoordsToCanvasOffset(
                targetX = obj.worldPos.x,
                targetY = obj.worldPos.y,
                selfX = selfX,
                selfY = selfY,
                canvasWidth = canvasWidth,
                canvasHeight = canvasHeight,
            )
            val dist = hypot((pos.x - tapX).toDouble(), (pos.y - tapY).toDouble()).toFloat()
            if (dist <= bestDist) {
                bestDist = dist
                best = obj
            }
        }
        return best
    }

    fun summarizeRadarObjects(
        nearbyObjects: List<AreaSearchItem>,
        selfPosition: FloatArray?,
    ): UiText {
        if (nearbyObjects.isEmpty()) return UiText.StringResource(ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_EMPTY_OBJECTS))
        val countLabel = UiText.PluralResource(
            ViewerResourceBridge.pluralRes(ViewerHostPluralKey.SOCIAL_RADAR_OBJECTS_NEARBY),
            nearbyObjects.size,
            nearbyObjects.size,
        )
        val nearest = findNearestObject(nearbyObjects)
            ?: return UiText.StringResource(ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_SUMMARY_BASE), countLabel)
        val meters = saturatingRoundedMeters(nearest.distanceMeters)
            ?: return UiText.StringResource(ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_SUMMARY_BASE), countLabel)
        val metersLabel = UiText.PluralResource(ViewerResourceBridge.pluralRes(ViewerHostPluralKey.SOCIAL_RADAR_METERS), meters, meters)
        val self = selfPosition?.takeIf { it.size >= 2 && it[0].isFinite() && it[1].isFinite() }
            ?: return UiText.StringResource(ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_SUMMARY_NEAREST), countLabel, metersLabel)
        val dx = (nearest.worldPos.x - self[0]).toDouble()
        val dy = (nearest.worldPos.y - self[1]).toDouble()
        return if (dx == 0.0 && dy == 0.0) {
            UiText.StringResource(ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_SUMMARY_NEAREST_HERE), countLabel, metersLabel)
        } else {
            val bearing = compassBearing(dx, dy)
            if (bearing == null) {
                UiText.StringResource(ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_SUMMARY_NEAREST), countLabel, metersLabel)
            } else {
                UiText.StringResource(ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_SUMMARY_NEAREST_BEARING), countLabel, metersLabel, UiText.StringResource(bearing))
            }
        }
    }

    /**
     * Nearest object by a usable distance only: a non-finite or negative
     * wire distance is unknown, not "farthest", so an all-unknown list
     * has no nearest instead of reporting a corrupt entry.
     */
    fun findNearestObject(nearbyObjects: List<AreaSearchItem>): AreaSearchItem? = nearbyObjects
        .filter { it.distanceMeters.isFinite() && it.distanceMeters >= 0f }
        .minByOrNull { it.distanceMeters }

    fun summarizeRadar(
        nearby: List<NearbyAvatar>,
        selfPosition: FloatArray?,
        friendIds: Set<UUID> = emptySet(),
        mutedIds: Set<UUID> = emptySet(),
    ): UiText {
        if (nearby.isEmpty()) return UiText.StringResource(ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_EMPTY_AVATARS))

        val countLabel = UiText.PluralResource(
            ViewerResourceBridge.pluralRes(ViewerHostPluralKey.SOCIAL_RADAR_AVATARS_NEARBY),
            nearby.size,
            nearby.size,
        )

        val friendCount = if (friendIds.isNotEmpty()) {
            nearby.count { it.id in friendIds && it.id !in mutedIds }
        } else {
            0
        }
        val blockedCount = if (mutedIds.isNotEmpty()) {
            nearby.count { it.id in mutedIds }
        } else {
            0
        }
        val roleBreakdown: UiText? = when {
            friendCount > 0 && blockedCount > 0 -> UiText.StringResource(
                ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_LIST_JOIN),
                UiText.PluralResource(ViewerResourceBridge.pluralRes(ViewerHostPluralKey.SOCIAL_RADAR_FRIENDS_COUNT), friendCount, friendCount),
                UiText.PluralResource(ViewerResourceBridge.pluralRes(ViewerHostPluralKey.SOCIAL_RADAR_BLOCKED_COUNT), blockedCount, blockedCount),
            )

            friendCount > 0 -> UiText.PluralResource(ViewerResourceBridge.pluralRes(ViewerHostPluralKey.SOCIAL_RADAR_FRIENDS_COUNT), friendCount, friendCount)

            blockedCount > 0 -> UiText.PluralResource(ViewerResourceBridge.pluralRes(ViewerHostPluralKey.SOCIAL_RADAR_BLOCKED_COUNT), blockedCount, blockedCount)

            else -> null
        }

        fun baseSummary(): UiText = if (roleBreakdown != null) {
            UiText.StringResource(ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_SUMMARY_WITH_ROLES), countLabel, roleBreakdown)
        } else {
            UiText.StringResource(ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_SUMMARY_BASE), countLabel)
        }

        fun nearestSummary(metersLabel: UiText): UiText = if (roleBreakdown != null) {
            UiText.StringResource(ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_SUMMARY_NEAREST_ROLES), countLabel, metersLabel, roleBreakdown)
        } else {
            UiText.StringResource(ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_SUMMARY_NEAREST), countLabel, metersLabel)
        }

        val self = selfPosition?.takeIf {
            it.size >= 2 && it[0].isFinite() && it[1].isFinite()
        }

        fun effectiveDistance(avatar: NearbyAvatar): Double? {
            avatar.distance?.takeIf { it.isFinite() && it >= 0.0 }?.let { return it }
            if (self == null) return null
            val dx = (avatar.x - self[0]).toDouble()
            val dy = (avatar.y - self[1]).toDouble()
            val computed = if (self.size >= 3 && self[2].isFinite()) {
                val dz = (avatar.z - self[2]).toDouble()
                hypot(hypot(dx, dy), dz)
            } else {
                hypot(dx, dy)
            }
            // A non-finite computed distance is unknown; letting it into
            // the min comparison would poison the nearest pick.
            return computed.takeIf { it.isFinite() }
        }

        val nearest = nearby.minByOrNull { effectiveDistance(it) ?: Double.MAX_VALUE }
            ?: return baseSummary()

        val nearestDistance = effectiveDistance(nearest)
        if (self == null) {
            if (nearestDistance == null) return baseSummary()
            val meters = saturatingRoundedMeters(nearestDistance) ?: return baseSummary()
            return nearestSummary(UiText.PluralResource(ViewerResourceBridge.pluralRes(ViewerHostPluralKey.SOCIAL_RADAR_METERS), meters, meters))
        }

        val dx = (nearest.x - self[0]).toDouble()
        val dy = (nearest.y - self[1]).toDouble()
        val meters = saturatingRoundedMeters(nearestDistance ?: hypot(dx, dy)) ?: return baseSummary()
        val metersLabel = UiText.PluralResource(ViewerResourceBridge.pluralRes(ViewerHostPluralKey.SOCIAL_RADAR_METERS), meters, meters)
        return if (dx == 0.0 && dy == 0.0) {
            if (roleBreakdown != null) {
                UiText.StringResource(
                    ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_SUMMARY_NEAREST_HERE_ROLES),
                    countLabel,
                    metersLabel,
                    roleBreakdown,
                )
            } else {
                UiText.StringResource(ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_SUMMARY_NEAREST_HERE), countLabel, metersLabel)
            }
        } else {
            val bearing = compassBearing(dx, dy)
            if (bearing == null) {
                nearestSummary(metersLabel)
            } else if (roleBreakdown != null) {
                UiText.StringResource(
                    ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_SUMMARY_NEAREST_BEARING_ROLES),
                    countLabel,
                    metersLabel,
                    UiText.StringResource(bearing),
                    roleBreakdown,
                )
            } else {
                UiText.StringResource(
                    ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_RADAR_SUMMARY_NEAREST_BEARING),
                    countLabel,
                    metersLabel,
                    UiText.StringResource(bearing),
                )
            }
        }
    }

    fun findNearestAvatar(nearby: List<NearbyAvatar>, selfPosition: FloatArray?): NearbyAvatar? {
        if (nearby.isEmpty()) return null
        val self = selfPosition?.takeIf {
            it.size >= 2 && it[0].isFinite() && it[1].isFinite()
        }
        return nearby
            .mapNotNull { avatar ->
                val distance = avatar.distance?.takeIf { it.isFinite() && it >= 0.0 }
                    ?: if (self != null) {
                        hypot(
                            (avatar.x - self[0]).toDouble(),
                            (avatar.y - self[1]).toDouble(),
                        ).takeIf { it.isFinite() }
                    } else {
                        null
                    }
                distance?.let { avatar to it }
            }
            .minByOrNull { it.second }
            ?.first
    }

    data class RadarCanvasSemanticsLabels(
        val nearestObjectFallback: String = "nearest object",
        val nearestResidentFallback: String = "nearest resident",
        val formatSelectTarget: (String) -> String = { "Select $it" },
        val teleportToCenter: String = "Teleport to region center",
        val walkToCenter: String = "Walk to region center",
        val objectRadarMode: String = "Object radar mode",
        val tapModeTeleport: String = "Tap mode: Teleport",
        val tapModeWalkTo: String = "Tap mode: Walk To",
    ) {
        companion object {
            val DEFAULT = RadarCanvasSemanticsLabels()
        }
    }

    fun buildRadarCanvasSemantics(
        summary: String,
        nearestAvatar: NearbyAvatar? = null,
        nearestObject: AreaSearchItem? = null,
        isObjectMode: Boolean = false,
        tapToTeleportMode: Boolean = false,
        hideNames: Boolean = false,
        onSelectNearest: ((NearbyAvatar) -> Unit)? = null,
        onSelectNearestObject: ((AreaSearchItem) -> Unit)? = null,
        onActivateCenter: (() -> Unit)? = null,
        labels: RadarCanvasSemanticsLabels = RadarCanvasSemanticsLabels.DEFAULT,
        performUiAudio: (UiInteractionSound) -> Unit = {},
    ): SemanticsPropertyReceiver.() -> Unit = {
        contentDescription = summary
        val actions = buildList {
            if (isObjectMode) {
                if (nearestObject != null && onSelectNearestObject != null) {
                    val objName = nearestObject.name.takeIf { it.isNotBlank() } ?: labels.nearestObjectFallback
                    add(
                        radarAudioAccessibilityAction(labels.formatSelectTarget(objName), performUiAudio) {
                            onSelectNearestObject(nearestObject)
                            true
                        },
                    )
                }
            } else {
                if (nearestAvatar != null && onSelectNearest != null) {
                    val targetName = if (hideNames) {
                        labels.nearestResidentFallback
                    } else {
                        nearestAvatar.name?.takeIf { it.isNotBlank() } ?: labels.nearestResidentFallback
                    }
                    add(
                        radarAudioAccessibilityAction(labels.formatSelectTarget(targetName), performUiAudio) {
                            onSelectNearest(nearestAvatar)
                            true
                        },
                    )
                }
                if (onActivateCenter != null) {
                    val centerLabel = if (tapToTeleportMode) {
                        labels.teleportToCenter
                    } else {
                        labels.walkToCenter
                    }
                    add(
                        radarAudioAccessibilityAction(centerLabel, performUiAudio) {
                            onActivateCenter()
                            true
                        },
                    )
                }
            }
        }
        if (actions.isNotEmpty()) {
            stateDescription = when {
                isObjectMode -> labels.objectRadarMode
                tapToTeleportMode -> labels.tapModeTeleport
                else -> labels.tapModeWalkTo
            }
            customActions = actions
        } else {
            role = Role.Image
        }
    }

    private fun radarAudioAccessibilityAction(
        label: String,
        performUiAudio: (UiInteractionSound) -> Unit,
        action: () -> Boolean,
    ): CustomAccessibilityAction {
        // ui-audio-primitive: radarAudioAccessibilityAction delegates to CustomAccessibilityAction with UI audio
        return CustomAccessibilityAction(label = label) {
            performUiAudio(UiInteractionSound.BUTTON_TAP)
            action()
        }
    }

    fun handleRadarKeyEvent(
        key: Key,
        type: KeyEventType,
        onActivate: () -> Unit,
    ): Boolean {
        if (type != KeyEventType.KeyDown) return false
        return when (key) {
            Key.Enter, Key.Spacebar, Key.DirectionCenter -> {
                onActivate()
                true
            }

            else -> false
        }
    }
}
