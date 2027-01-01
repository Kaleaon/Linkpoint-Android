package app.linkpoint.viewer.world

import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.MeshLod
import app.linkpoint.core.scene.MeshRequestPriority
import java.util.UUID

/**
 * Tracks active mesh LOD requests per scene object `localId` across Filament scene sync passes.
 *
 * Responsibilities:
 * - Computes continuous [MeshRequestPriority] scores from avatar ownership, distance, and
 *   `meshRadius(o)` without blocking the render thread.
 * - Cancels superseded queued LOD requests immediately when a visible object switches desired LOD.
 * - Cancels queued requests for objects that leave the frustum or visibility budget at the end of
 *   each sync pass, passing `ownerId = localId` so shared `(assetId, lod)` requests still needed
 *   by another visible object remain active.
 */
internal class WorldMeshRequestTracker {
    private val activeRequestsByLocalId = HashMap<Long, Pair<UUID, String>>()
    private val seenThisSync = HashSet<Long>()

    val trackedCount: Int
        get() = activeRequestsByLocalId.size

    fun beginSync() {
        seenThisSync.clear()
    }

    /**
     * Marks a visible mesh candidate at its current desired `(assetId, lod)`.
     * If this `localId` previously had a queued request for a different `(assetId, lod)`, the
     * superseded request is cancelled immediately.
     */
    fun markVisible(
        localId: Long,
        assetId: UUID,
        lod: String,
        meshes: MeshFetcher,
    ) {
        val _ = seenThisSync.add(localId)
        val prev = activeRequestsByLocalId[localId] ?: return
        if (prev.first != assetId || prev.second != lod) {
            val _ = activeRequestsByLocalId.remove(localId)
            val _ = meshes.cancelQueued(prev.first, prev.second, ownerId = localId)
        }
    }

    /**
     * Records a pending mesh request for [localId] at `(assetId, lod)`, cancelling any superseded
     * queued request previously owned by the same [localId].
     */
    fun recordRequested(
        localId: Long,
        assetId: UUID,
        lod: String,
        meshes: MeshFetcher,
    ) {
        val _ = seenThisSync.add(localId)
        val next = assetId to lod
        val prev = activeRequestsByLocalId.put(localId, next)
        if (prev != null && prev != next) {
            val _ = meshes.cancelQueued(prev.first, prev.second, ownerId = localId)
        }
    }

    /**
     * Cancels queued requests owned by objects that were not seen in the current sync pass
     * (e.g., culled behind the camera or outside draw distance).
     */
    fun cancelUnseen(meshes: MeshFetcher) {
        if (activeRequestsByLocalId.isEmpty()) return
        val it = activeRequestsByLocalId.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (entry.key !in seenThisSync) {
                it.remove()
                val _ = meshes.cancelQueued(entry.value.first, entry.value.second, ownerId = entry.key)
            }
        }
    }

    fun clear(meshes: MeshFetcher? = null) {
        if (meshes != null) {
            for ((localId, key) in activeRequestsByLocalId) {
                val _ = meshes.cancelQueued(key.first, key.second, ownerId = localId)
            }
        }
        activeRequestsByLocalId.clear()
        seenThisSync.clear()
    }

    companion object {
        fun priorityForWorldMesh(
            distanceMeters: Float,
            meshRadiusMeters: Float,
            foregroundDistanceMeters: Float = WorldRenderer.AVATAR_SKIN_DISTANCE,
            fovDegrees: Float = app.linkpoint.core.scene.CameraRig.DEFAULT_FOV_DEGREES,
            maxFovZoomMultiplier: Float = MeshLod.MAX_FOV_ZOOM_MULTIPLIER,
            allowForegroundPriorityBoost: Boolean = true,
        ): MeshRequestPriority = MeshRequestPriority.forSceneObject(
            isSelfAvatar = false,
            isOtherAvatarOrHud = false,
            distanceMeters = distanceMeters,
            meshRadiusMeters = meshRadiusMeters,
            foregroundDistanceMeters = foregroundDistanceMeters,
            fovDegrees = fovDegrees,
            maxFovZoomMultiplier = maxFovZoomMultiplier,
            allowForegroundPriorityBoost = allowForegroundPriorityBoost,
        )

        fun priorityForAvatarOrAnimesh(
            isSelfAvatar: Boolean,
            isAvatarAttachment: Boolean,
            progressiveAvatarStreaming: Boolean,
            distanceMeters: Float,
            meshRadiusMeters: Float,
            foregroundDistanceMeters: Float = WorldRenderer.AVATAR_SKIN_DISTANCE,
            fovDegrees: Float = app.linkpoint.core.scene.CameraRig.DEFAULT_FOV_DEGREES,
            maxFovZoomMultiplier: Float = MeshLod.MAX_FOV_ZOOM_MULTIPLIER,
            allowForegroundPriorityBoost: Boolean = true,
        ): MeshRequestPriority {
            val isSelf = progressiveAvatarStreaming && isSelfAvatar
            val isOther = progressiveAvatarStreaming && isAvatarAttachment && !isSelfAvatar
            return MeshRequestPriority.forSceneObject(
                isSelfAvatar = isSelf,
                isOtherAvatarOrHud = isOther,
                distanceMeters = distanceMeters,
                meshRadiusMeters = meshRadiusMeters,
                foregroundDistanceMeters = foregroundDistanceMeters,
                fovDegrees = fovDegrees,
                maxFovZoomMultiplier = maxFovZoomMultiplier,
                allowForegroundPriorityBoost = allowForegroundPriorityBoost,
            )
        }
    }
}
