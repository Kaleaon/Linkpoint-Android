package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import java.util.UUID

/** Straight-alpha RGBA color for 3D parcel object highlight overlays. */
data class ParcelObjectHighlightColor(
    val r: Float,
    val g: Float,
    val b: Float,
    val a: Float,
)

/**
 * High-contrast luminous cyan palette for 3D parcel object highlight overlays,
 * matching Linkpoint's dark and light theme accessibility and color-vision rules.
 */
object ParcelObjectHighlightPalette {
    // Luminous cyan (#22D3EE) translucent fill and bright cyan (#67E8F9) crisp wireframe outline.
    val FILL_COLOR = ParcelObjectHighlightColor(r = 0.133f, g = 0.827f, b = 0.933f, a = 0.22f)
    val WIRE_COLOR = ParcelObjectHighlightColor(r = 0.404f, g = 0.910f, b = 0.976f, a = 0.96f)
}

/** Single highlighted parcel object transform prepared for 3D bounding-box rendering. */
data class ParcelObjectHighlightTarget(
    val localId: Long,
    val fullId: UUID?,
    val worldPos: Vec3,
    val worldRot: Quat,
    val scale: Vec3,
    val distanceSq: Float,
)

/** Per-frame highlight draw plan emitted by [ParcelObjectHighlightCollector]. */
data class ParcelObjectHighlightFramePlan(
    val targets: List<ParcelObjectHighlightTarget>,
    val totalMatchedCount: Int,
)

/**
 * Resolves `ForceObjectSelect` local IDs against [SceneStore], excludes avatars and attachments,
 * sorts nearest-first, and bounds per-frame draw batches by [DeviceTier] to protect frame pacing
 * on crowded parcels.
 */
object ParcelObjectHighlightCollector {
    const val MAX_OBJECTS_CONSTRAINED: Int = 32
    const val MAX_OBJECTS_STANDARD: Int = 64
    const val MAX_OBJECTS_HIGH_END: Int = 128

    private const val SCALE_INFLATION_FACTOR: Float = 1.02f
    private const val MIN_SCALE_PADDING: Float = 0.02f

    fun maxObjectsForTier(deviceTier: DeviceTier): Int = when (deviceTier) {
        DeviceTier.CONSTRAINED -> MAX_OBJECTS_CONSTRAINED
        DeviceTier.STANDARD -> MAX_OBJECTS_STANDARD
        DeviceTier.HIGH_END -> MAX_OBJECTS_HIGH_END
    }

    fun collect(
        scene: SceneStore,
        highlightedLocalIds: Set<Long>,
        cameraPos: Vec3,
        maxRangeMeters: Float,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): ParcelObjectHighlightFramePlan {
        if (highlightedLocalIds.isEmpty() || !maxRangeMeters.isFinite() || maxRangeMeters <= 0f) {
            return ParcelObjectHighlightFramePlan(emptyList(), 0)
        }
        val maxObjects = maxObjectsForTier(deviceTier)
        val maxRangeSq = maxRangeMeters * maxRangeMeters
        val candidates = ArrayList<ParcelObjectHighlightTarget>(minOf(highlightedLocalIds.size, maxObjects))

        for (localId in highlightedLocalIds) {
            val obj = scene.get(localId) ?: continue
            if (obj.pcode == PCode.AVATAR) continue
            if (obj.attachmentPoint != 0) continue
            val (pos, rot) = scene.worldTransform(obj) ?: continue
            val dx = pos.x - cameraPos.x
            val dy = pos.y - cameraPos.y
            val dz = pos.z - cameraPos.z
            val distSq = dx * dx + dy * dy + dz * dz
            if (!distSq.isFinite() || distSq > maxRangeSq) continue

            val sx = inflateAxis(obj.scale.x)
            val sy = inflateAxis(obj.scale.y)
            val sz = inflateAxis(obj.scale.z)
            candidates.add(
                ParcelObjectHighlightTarget(
                    localId = obj.localId,
                    fullId = obj.fullId,
                    worldPos = pos,
                    worldRot = rot,
                    scale = Vec3(sx, sy, sz),
                    distanceSq = distSq,
                ),
            )
        }

        val totalMatched = candidates.size
        if (totalMatched == 0) {
            return ParcelObjectHighlightFramePlan(emptyList(), 0)
        }

        candidates.sortBy { it.distanceSq }
        val finalTargets = if (totalMatched > maxObjects) {
            candidates.subList(0, maxObjects).toList()
        } else {
            candidates
        }
        return ParcelObjectHighlightFramePlan(
            targets = finalTargets,
            totalMatchedCount = totalMatched,
        )
    }

    private fun inflateAxis(raw: Float): Float {
        val safe = if (raw.isFinite() && raw > 0.01f) raw else 0.01f
        return maxOf(safe * SCALE_INFLATION_FACTOR, safe + MIN_SCALE_PADDING)
    }
}
