package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3

/** Resolved 3D bounding-box transform for a highlighted parcel object root. */
internal data class ParcelHighlightTarget(
    val localId: Long,
    val worldPos: Vec3,
    val worldRot: Quat,
    val scale: Vec3,
    val distanceSq: Float,
)

/**
 * Accessible high-contrast cyan palette for About Land parcel object highlights.
 * Matches Linkpoint's primary cyan accent (`#22D3EE` fill / `#8AEBFF` wireframe) so
 * highlighted builds remain clearly legible over dark dusk and bright daylight scenes.
 */
internal object ParcelHighlightOverlayPalette {
    const val FILL_R: Float = 0.133f
    const val FILL_G: Float = 0.827f
    const val FILL_B: Float = 0.933f
    const val FILL_A: Float = 0.16f

    const val WIRE_R: Float = 0.541f
    const val WIRE_G: Float = 0.922f
    const val WIRE_B: Float = 1.000f
    const val WIRE_A: Float = 0.95f
}

/**
 * Collects world-space bounding-box transforms for [highlightedLocalIds], promoting child prims
 * to their linkset root when available, sorting nearest-first, and bounding per-frame draw count
 * by [DeviceTier] to protect frame pacing on crowded parcels.
 */
internal object ParcelHighlightOverlayCollector {
    const val MAX_HIGHLIGHTS_CONSTRAINED: Int = 48
    const val MAX_HIGHLIGHTS_STANDARD: Int = 96
    const val MAX_HIGHLIGHTS_HIGH_END: Int = 192
    private const val BOX_PADDING_METERS: Float = 0.04f
    private const val MIN_BOX_EXTENT_METERS: Float = 0.15f

    fun maxHighlightsForTier(deviceTier: DeviceTier): Int = when (deviceTier) {
        DeviceTier.CONSTRAINED -> MAX_HIGHLIGHTS_CONSTRAINED
        DeviceTier.STANDARD -> MAX_HIGHLIGHTS_STANDARD
        DeviceTier.HIGH_END -> MAX_HIGHLIGHTS_HIGH_END
    }

    fun collect(
        scene: SceneStore,
        highlightedLocalIds: Set<Long>,
        cameraPos: Vec3,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        maxObjects: Int = maxHighlightsForTier(deviceTier),
    ): List<ParcelHighlightTarget> {
        if (highlightedLocalIds.isEmpty() || maxObjects <= 0) return emptyList()

        val seenRoots = HashSet<Long>(highlightedLocalIds.size * 2 + 1)
        val targets = ArrayList<ParcelHighlightTarget>(minOf(highlightedLocalIds.size, maxObjects))

        for (rawLocalId in highlightedLocalIds) {
            val rawObj = scene.get(rawLocalId) ?: continue
            val rootObj = resolveRootObject(scene, rawObj)
            if (rootObj.pcode == PCode.AVATAR) continue
            if (rootObj.attachmentPoint != 0) continue
            if (!seenRoots.add(rootObj.localId)) continue

            val (pos, rot) = scene.worldTransform(rootObj) ?: continue
            val dx = pos.x - cameraPos.x
            val dy = pos.y - cameraPos.y
            val dz = pos.z - cameraPos.z
            val distSq = dx * dx + dy * dy + dz * dz
            if (!distSq.isFinite()) continue

            val sx = (kotlin.math.abs(rootObj.scale.x) + BOX_PADDING_METERS).coerceAtLeast(MIN_BOX_EXTENT_METERS)
            val sy = (kotlin.math.abs(rootObj.scale.y) + BOX_PADDING_METERS).coerceAtLeast(MIN_BOX_EXTENT_METERS)
            val sz = (kotlin.math.abs(rootObj.scale.z) + BOX_PADDING_METERS).coerceAtLeast(MIN_BOX_EXTENT_METERS)
            targets.add(
                ParcelHighlightTarget(
                    localId = rootObj.localId,
                    worldPos = pos,
                    worldRot = rot,
                    scale = Vec3(sx, sy, sz),
                    distanceSq = distSq,
                ),
            )
        }

        if (targets.size <= 1) return targets
        targets.sortBy { it.distanceSq }
        return if (targets.size > maxObjects) {
            targets.subList(0, maxObjects).toList()
        } else {
            targets
        }
    }

    private fun resolveRootObject(scene: SceneStore, obj: SimObject): SimObject {
        var current = obj
        var hops = 0
        while (current.parentId != 0L && hops < 8) {
            val parent = scene.get(current.parentId) ?: break
            if (parent.pcode == PCode.AVATAR) break
            current = parent
            hops++
        }
        return current
    }
}
