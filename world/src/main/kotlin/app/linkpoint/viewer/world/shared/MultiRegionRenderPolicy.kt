package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.RegionWorldEntry
import app.linkpoint.core.RegionWorldStore
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

/**
 * Collision-free render key scoping region-local object IDs by 64-bit simulator region handle.
 * Guarantees objects and avatars in neighboring simulators never collide with each other or with
 * the active root region even when both simulators assign the same `localId`.
 */
data class RegionObjectKey(
    val regionHandle: Long,
    val localId: Long,
)

/** Per-tier draw count caps for neighboring simulator objects, avatars, and terrain regions. */
data class NeighborRenderCaps(
    val maxNeighborObjects: Int,
    val maxNeighborAvatars: Int,
    val maxNeighborRegions: Int,
) {
    companion object {
        val ZERO = NeighborRenderCaps(
            maxNeighborObjects = 0,
            maxNeighborAvatars = 0,
            maxNeighborRegions = 0,
        )
    }
}

internal const val NEIGHBOR_TRIM_COOLDOWN_NS: Long = 30L * 1_000_000_000L

/**
 * Bounded, wraparound-safe suppression window activated by [app.linkpoint.core.MemoryTrimTier.AGGRESSIVE]
 * so active frames do not immediately rebuild evicted neighbor terrains and neighbor objects.
 * Cleared on region change, renderer teardown, or when [durationNanos] elapses.
 */
internal class NeighborTrimCooldown(
    private val durationNanos: Long = NEIGHBOR_TRIM_COOLDOWN_NS,
) {
    private var active: Boolean = false
    private var suppressUntilNanos: Long = 0L

    val isActive: Boolean
        get() = active

    fun activate(nowNanos: Long) {
        if (durationNanos <= 0L) {
            active = false
            return
        }
        active = true
        suppressUntilNanos = nowNanos + durationNanos
    }

    fun clear() {
        active = false
        suppressUntilNanos = 0L
    }

    fun isSuppressed(nowNanos: Long): Boolean {
        if (!active) return false
        if (nowNanos - suppressUntilNanos >= 0L) {
            active = false
            return false
        }
        return true
    }
}

/** One culled, offset-positioned neighbor object or avatar ready for Filament or GLES sync. */
data class NeighborRenderCandidate(
    val key: RegionObjectKey,
    val obj: SimObject,
    val worldPos: Vec3,
    val worldRot: Quat,
    val distSq: Float,
    val offsetX: Float,
    val offsetY: Float,
    val regionScene: SceneStore,
)

/**
 * Pure-Kotlin multi-region neighbor visibility, distance culling, and per-device-tier budget policy
 * shared by both Filament ([app.linkpoint.viewer.world.WorldRenderer]) and GLES
 * ([app.linkpoint.viewer.world.gles.GlesWorldRenderer]).
 */
object MultiRegionRenderPolicy {
    fun resolveCaps(
        deviceTier: DeviceTier,
        budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        batterySaverEnabled: Boolean = false,
        thermalThrottling: Boolean = false,
        gpuOverloaded: Boolean = false,
        memoryTrimSuppressed: Boolean = false,
    ): NeighborRenderCaps {
        val conserve = budgetTier == AdaptiveFrameGovernor.BudgetTier.CONSERVE
        if (memoryTrimSuppressed) return NeighborRenderCaps.ZERO
        if (deviceTier == DeviceTier.CONSTRAINED &&
            (thermalThrottling || gpuOverloaded || batterySaverEnabled || conserve)
        ) {
            return NeighborRenderCaps.ZERO
        }
        if (conserve && (thermalThrottling || gpuOverloaded)) {
            return NeighborRenderCaps.ZERO
        }

        val (baseObjects, baseAvatars, baseRegions) = when (deviceTier) {
            DeviceTier.CONSTRAINED -> Triple(64, 8, 3)
            DeviceTier.STANDARD -> Triple(160, 16, 8)
            DeviceTier.HIGH_END -> Triple(320, 32, 8)
        }
        var scale = when (budgetTier) {
            AdaptiveFrameGovernor.BudgetTier.CONSERVE -> 0.35f
            AdaptiveFrameGovernor.BudgetTier.BALANCED -> 0.65f
            AdaptiveFrameGovernor.BudgetTier.FULL -> 1.0f
        }
        if (batterySaverEnabled) scale = min(scale, 0.5f)
        if (thermalThrottling) scale = min(scale, 0.35f)
        if (gpuOverloaded) scale = min(scale, 0.5f)

        val anyPressure = batterySaverEnabled || thermalThrottling || gpuOverloaded || conserve
        return NeighborRenderCaps(
            maxNeighborObjects = max(16, (baseObjects * scale).toInt()),
            maxNeighborAvatars = max(4, (baseAvatars * scale).toInt()),
            maxNeighborRegions = if (anyPressure) {
                min(baseRegions, 3)
            } else {
                baseRegions
            },
        )
    }

    /**
     * Returns true when any point inside the axis-aligned XY footprint
     * `[offsetX, offsetX + sizeX] x [offsetY, offsetY + sizeY]` lies within [drawDistanceMeters]
     * of `(camX, camY)`.
     */
    fun isNeighborRegionWithinDrawDistance(
        offsetX: Float,
        offsetY: Float,
        sizeX: Float,
        sizeY: Float,
        camX: Float,
        camY: Float,
        drawDistanceMeters: Float,
    ): Boolean {
        if (!camX.isFinite() || !camY.isFinite() || !drawDistanceMeters.isFinite() || drawDistanceMeters <= 0f) {
            return false
        }
        val clampedX = camX.coerceIn(offsetX, offsetX + sizeX)
        val clampedY = camY.coerceIn(offsetY, offsetY + sizeY)
        val dx = camX - clampedX
        val dy = camY - clampedY
        return dx * dx + dy * dy <= drawDistanceMeters * drawDistanceMeters
    }

    /** Squared horizontal distance from `(camX, camY)` to the nearest point of a region's XY footprint. */
    fun regionDistanceSq(
        offsetX: Float,
        offsetY: Float,
        sizeX: Float,
        sizeY: Float,
        camX: Float,
        camY: Float,
    ): Float {
        val clampedX = camX.coerceIn(offsetX, offsetX + sizeX)
        val clampedY = camY.coerceIn(offsetY, offsetY + sizeY)
        val dx = camX - clampedX
        val dy = camY - clampedY
        return dx * dx + dy * dy
    }

    /**
     * Collect visible neighboring objects and avatars from [worldRegions], translated into the active
     * root region's world coordinate frame, excluding self-avatar and HUD attachments, and enforcing
     * per-device-tier [caps] prioritized closest-first.
     */
    fun collectVisibleNeighborCandidates(
        rootHandle: Long,
        worldRegions: RegionWorldStore,
        camX: Float,
        camY: Float,
        camZ: Float,
        drawDistanceMeters: Float,
        culler: FrustumCuller?,
        selfAvatarId: UUID?,
        derenderedIds: Set<UUID>,
        caps: NeighborRenderCaps,
        nowNanos: Long,
    ): List<NeighborRenderCandidate> {
        if (rootHandle == 0L || drawDistanceMeters <= 0f) return emptyList()
        if (caps.maxNeighborRegions <= 0 || (caps.maxNeighborObjects <= 0 && caps.maxNeighborAvatars <= 0)) return emptyList()
        val neighbors = worldRegions.neighborEntries(excludeHandle = rootHandle)
        if (neighbors.isEmpty()) return emptyList()

        val maxDistSq = drawDistanceMeters * drawDistanceMeters
        val visibleNeighbors = ArrayList<Pair<RegionWorldEntry, Float>>(neighbors.size)
        for (entry in neighbors) {
            val regionScene = entry.sceneOrNull ?: continue
            if (regionScene.size == 0) continue
            val offset = RegionWorldStore.computeOffsetMeters(rootHandle, entry.handle)
            val dSq = regionDistanceSq(offset.dx, offset.dy, entry.regionSizeX, entry.regionSizeY, camX, camY)
            if (dSq <= maxDistSq) {
                val _ = visibleNeighbors.add(entry to dSq)
            }
        }
        if (visibleNeighbors.isEmpty()) return emptyList()
        visibleNeighbors.sortBy { it.second }

        val avatarCandidates = ArrayList<NeighborRenderCandidate>()
        val objectCandidates = ArrayList<NeighborRenderCandidate>()
        val regionLimit = min(visibleNeighbors.size, caps.maxNeighborRegions)

        for (rIdx in 0 until regionLimit) {
            val entry = visibleNeighbors[rIdx].first
            val regionScene = entry.sceneOrNull ?: continue
            val offset = RegionWorldStore.computeOffsetMeters(rootHandle, entry.handle)
            val offsetX = offset.dx
            val offsetY = offset.dy
            regionScene.forEachObject { obj ->
                if (AttachmentPoint.isHud(obj.attachmentPoint)) return@forEachObject
                val fullId = obj.fullId
                if (fullId != null) {
                    if (selfAvatarId != null && fullId == selfAvatarId) return@forEachObject
                    if (fullId in derenderedIds) return@forEachObject
                }
                val wt = regionScene.interpolatedWorldTransform(obj, nowNanos) ?: return@forEachObject
                val (localPos, worldRot) = wt
                val wx = localPos.x + offsetX
                val wy = localPos.y + offsetY
                val wz = localPos.z
                if (!wx.isFinite() || !wy.isFinite() || !wz.isFinite()) return@forEachObject
                val dx = wx - camX
                val dy = wy - camY
                val dz = wz - camZ
                val distSq = dx * dx + dy * dy + dz * dz
                if (distSq > maxDistSq) return@forEachObject
                val radius = maxOf(obj.scale.x, obj.scale.y, obj.scale.z, 0.5f) * 0.87f
                if (culler != null && !culler.intersectsSphere(wx, wy, wz, radius)) return@forEachObject

                val candidate = NeighborRenderCandidate(
                    key = RegionObjectKey(entry.handle, obj.localId),
                    obj = obj,
                    worldPos = Vec3(wx, wy, wz),
                    worldRot = worldRot,
                    distSq = distSq,
                    offsetX = offsetX,
                    offsetY = offsetY,
                    regionScene = regionScene,
                )
                if (obj.isAvatar) {
                    val _ = avatarCandidates.add(candidate)
                } else {
                    val _ = objectCandidates.add(candidate)
                }
            }
        }

        avatarCandidates.sortBy { it.distSq }
        objectCandidates.sortBy { it.distSq }

        val avatarCount = min(avatarCandidates.size, caps.maxNeighborAvatars)
        val objectCount = min(objectCandidates.size, caps.maxNeighborObjects)
        val result = ArrayList<NeighborRenderCandidate>(avatarCount + objectCount)
        for (i in 0 until avatarCount) {
            val _ = result.add(avatarCandidates[i])
        }
        for (i in 0 until objectCount) {
            val _ = result.add(objectCandidates[i])
        }
        return result
    }
}
