package app.linkpoint.viewer.world.shared

import android.content.Context
import app.linkpoint.core.diagnostics.RenderMetadataOverlay
import app.linkpoint.core.scene.AvatarPose
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.WorldHostBridge
import app.linkpoint.viewer.world.WorldPluralKey
import app.linkpoint.viewer.world.WorldStringKey
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Localized label templates for projected 3D render metadata overlays. */
data class RenderMetadataOverlayStrings(
    val lodTemplate: String = "LOD %1\$s",
    val lodHigh: String = "3 (High)",
    val lodMed: String = "2 (Med)",
    val lodLow: String = "1 (Low)",
    val lodMin: String = "0 (Min)",
    val trianglesFormatter: (Int) -> String = { count -> if (count == 1) "$count tri" else "$count tris" },
    val trianglesThousandsTemplate: String = "%1\$sk tris",
    val textureDensityTemplate: String = "%1\$d px/m",
) {
    companion object {
        val DEFAULT = RenderMetadataOverlayStrings()

        fun fromContext(context: Context): RenderMetadataOverlayStrings = RenderMetadataOverlayStrings(
            lodTemplate = WorldHostBridge.getString(context, WorldStringKey.WORLD_RENDER_METADATA_LOD),
            lodHigh = WorldHostBridge.getString(context, WorldStringKey.WORLD_RENDER_METADATA_LOD_HIGH),
            lodMed = WorldHostBridge.getString(context, WorldStringKey.WORLD_RENDER_METADATA_LOD_MED),
            lodLow = WorldHostBridge.getString(context, WorldStringKey.WORLD_RENDER_METADATA_LOD_LOW),
            lodMin = WorldHostBridge.getString(context, WorldStringKey.WORLD_RENDER_METADATA_LOD_MIN),
            trianglesFormatter = { count ->
                WorldHostBridge.getQuantityString(context, WorldPluralKey.WORLD_RENDER_METADATA_TRIS, count, count)
            },
            trianglesThousandsTemplate = WorldHostBridge.getString(context, WorldStringKey.WORLD_RENDER_METADATA_TRIS_K),
            textureDensityTemplate = WorldHostBridge.getString(context, WorldStringKey.WORLD_RENDER_METADATA_TEXTURE_DENSITY),
        )

        fun resolveForMask(
            context: Context,
            renderMetadataMask: Int,
        ): RenderMetadataOverlayStrings = if ((renderMetadataMask and RenderMetadataOverlay.PROJECTED_LABEL_MASK) != 0) {
            fromContext(context)
        } else {
            DEFAULT
        }
    }
}

/** Linear RGBA color for a 3D Render Metadata line batch. */
data class RenderMetadataColorRgba(
    val r: Float,
    val g: Float,
    val b: Float,
    val a: Float,
)

/** Last raycast / pick sample visualized when [RenderMetadataOverlay.RAYCAST] is active. */
data class RenderMetadataRaycastSample(
    val origin: Vec3,
    val hitPoint: Vec3,
    val hitNormal: Vec3? = null,
)

/**
 * Contiguous world-space `LINES` segment batch (`segmentCount * 6` floats:
 * `x0, y0, z0, x1, y1, z1` per segment) shared by both Filament and OpenGL ES renderers.
 */
class RenderMetadataLineBatch(
    val overlay: RenderMetadataOverlay,
    val color: RenderMetadataColorRgba,
    val endpoints: FloatArray,
    val segmentCount: Int,
) {
    val vertexCount: Int get() = segmentCount * 2
}

/** Collection result for one frame of 3D Render Metadata overlay evaluation. */
data class RenderMetadataOverlayFramePlan(
    val batches: List<RenderMetadataLineBatch>,
    val signature: Long,
    val totalSegmentCount: Int,
    val collectedObjectCount: Int,
    val collectedNormalNeedleCount: Int,
    val collectedAvatarCount: Int,
    val collectedLightCount: Int,
    val collectedProbeCount: Int,
) {
    val isEmpty: Boolean get() = totalSegmentCount == 0

    companion object {
        val EMPTY = RenderMetadataOverlayFramePlan(
            batches = emptyList(),
            signature = 0L,
            totalSegmentCount = 0,
            collectedObjectCount = 0,
            collectedNormalNeedleCount = 0,
            collectedAvatarCount = 0,
            collectedLightCount = 0,
            collectedProbeCount = 0,
        )
    }
}

/**
 * Backend-agnostic, bounded nearest-first collector for the 3D Render Metadata overlay suite
 * (Bounding Boxes, Surface Normals, Avatar Joints, Collision Skeleton, Lights, Reflection Probes,
 * and Raycast), plus shared projected-label metric formatting for LOD Info, Triangle Count, and
 * Texture Density.
 *
 * Guarantees zero scene queries and zero allocations when `effectiveMask` has no active 3D flags.
 */
object RenderMetadataOverlayCollector {
    const val DEFAULT_MAX_OBJECTS: Int = 64
    const val DEFAULT_MAX_NORMAL_SAMPLES_PER_OBJECT: Int = 12
    const val DEFAULT_MAX_TOTAL_NORMAL_NEEDLES: Int = 512
    const val DEFAULT_MAX_AVATARS: Int = 12
    const val DEFAULT_MAX_LIGHTS: Int = 32
    const val DEFAULT_MAX_PROBES: Int = 24
    const val DEFAULT_MAX_METADATA_LABELS: Int = 24

    /**
     * Exact segment count emitted per avatar by [emitAvatarJoints] (3 pivot-cross segments per
     * non-collision skeleton joint plus 1 bone segment per non-root skeleton joint = 531 for
     * [AvatarRig.JOINTS]'s 133 skeleton joints).
     */
    internal val AVATAR_JOINT_SEGMENTS_PER_AVATAR: Int = run {
        var segments = 0
        for (i in AvatarRig.JOINTS.indices) {
            if (AvatarRig.isCollisionVolume(i)) continue
            segments += 3
            val parentIdx = AvatarRig.parentIndex(i)
            if (parentIdx >= 0 && !AvatarRig.isCollisionVolume(parentIdx)) {
                segments += 1
            }
        }
        segments
    }

    @Volatile
    internal var lastAvatarJointBufferReallocations: Int = 0
        private set

    private const val RING_SEGMENTS: Int = 16
    private const val JOINT_PIVOT_HALF_SIZE: Float = 0.035f
    private const val LIGHT_CENTER_HALF_SIZE: Float = 0.18f
    private const val RAYCAST_MARKER_HALF_SIZE: Float = 0.12f
    private const val RAYCAST_DEFAULT_PROBE_LENGTH: Float = 12f
    private const val MIN_NORMAL_NEEDLE_METERS: Float = 0.12f
    private const val MAX_NORMAL_NEEDLE_METERS: Float = 0.45f

    private val COLOR_BOUNDING_BOX = RenderMetadataColorRgba(0.22f, 0.74f, 0.97f, 0.92f)
    private val COLOR_SURFACE_NORMAL = RenderMetadataColorRgba(0.29f, 0.87f, 0.50f, 0.92f)
    private val COLOR_AVATAR_JOINT = RenderMetadataColorRgba(0.98f, 0.80f, 0.08f, 0.95f)
    private val COLOR_COLLISION_SKELETON = RenderMetadataColorRgba(0.96f, 0.45f, 0.71f, 0.90f)
    private val COLOR_LIGHT = RenderMetadataColorRgba(0.99f, 0.88f, 0.28f, 0.88f)
    private val COLOR_REFLECTION_PROBE = RenderMetadataColorRgba(0.75f, 0.52f, 0.99f, 0.90f)
    private val COLOR_RAYCAST = RenderMetadataColorRgba(0.98f, 0.44f, 0.52f, 0.95f)

    private val UNIT_BOX_CORNERS = floatArrayOf(
        -0.5f, -0.5f, -0.5f,
        0.5f, -0.5f, -0.5f,
        0.5f, 0.5f, -0.5f,
        -0.5f, 0.5f, -0.5f,
        -0.5f, -0.5f, 0.5f,
        0.5f, -0.5f, 0.5f,
        0.5f, 0.5f, 0.5f,
        -0.5f, 0.5f, 0.5f,
    )

    private val UNIT_BOX_EDGES = intArrayOf(
        0, 1, 1, 2, 2, 3, 3, 0,
        4, 5, 5, 6, 6, 7, 7, 4,
        0, 4, 1, 5, 2, 6, 3, 7,
    )

    private val UNIT_BOX_FACE_CENTERS = floatArrayOf(
        0.5f, 0f, 0f,
        -0.5f, 0f, 0f,
        0f, 0.5f, 0f,
        0f, -0.5f, 0f,
        0f, 0f, 0.5f,
        0f, 0f, -0.5f,
    )

    private val UNIT_BOX_FACE_NORMALS = floatArrayOf(
        1f, 0f, 0f,
        -1f, 0f, 0f,
        0f, 1f, 0f,
        0f, -1f, 0f,
        0f, 0f, 1f,
        0f, 0f, -1f,
    )

    private val RING_COS = FloatArray(RING_SEGMENTS + 1) { i ->
        cos((2.0 * PI * i) / RING_SEGMENTS).toFloat()
    }
    private val RING_SIN = FloatArray(RING_SEGMENTS + 1) { i ->
        sin((2.0 * PI * i) / RING_SEGMENTS).toFloat()
    }

    private data class RankedObject(
        val obj: SimObject,
        val worldPos: Vec3,
        val worldRot: Quat,
        val distSq: Float,
    )

    internal class SegmentBuffer(initialSegments: Int = 64) {
        private var data = FloatArray(max(16, initialSegments) * 6)
        var segmentCount: Int = 0
            private set
        var reallocationCount: Int = 0
            private set

        fun add(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float) {
            if (!x0.isFinite() || !y0.isFinite() || !z0.isFinite() ||
                !x1.isFinite() || !y1.isFinite() || !z1.isFinite()
            ) {
                return
            }
            val needed = (segmentCount + 1) * 6
            if (needed > data.size) {
                data = data.copyOf(max(needed, data.size * 2))
                reallocationCount++
            }
            val off = segmentCount * 6
            data[off] = x0
            data[off + 1] = y0
            data[off + 2] = z0
            data[off + 3] = x1
            data[off + 4] = y1
            data[off + 5] = z1
            segmentCount++
        }

        fun toBatch(overlay: RenderMetadataOverlay, color: RenderMetadataColorRgba): RenderMetadataLineBatch? {
            if (segmentCount <= 0) return null
            val used = segmentCount * 6
            val out = if (used == data.size) data else data.copyOf(used)
            return RenderMetadataLineBatch(overlay, color, out, segmentCount)
        }
    }

    fun collect(
        scene: SceneStore,
        cameraPos: Vec3,
        cameraForward: Vec3 = Vec3(1f, 0f, 0f),
        effectiveMask: Int,
        maxRangeMeters: Float,
        avatarPoseProvider: (Long) -> AvatarPose? = { null },
        meshFacesProvider: (SimObject) -> List<MeshFace>? = { null },
        lastRaycast: RenderMetadataRaycastSample? = null,
        budget: RenderMetadataOverlayBudget = RenderMetadataOverlayBudget.STANDARD,
        maxObjects: Int = budget.maxObjects,
        maxNormalSamplesPerObject: Int = budget.maxNormalSamplesPerObject,
        maxTotalNormalNeedles: Int = budget.maxTotalNormalNeedles,
        maxAvatars: Int = budget.maxAvatars,
        maxLights: Int = budget.maxLights,
        maxProbes: Int = budget.maxProbes,
    ): RenderMetadataOverlayFramePlan {
        val geoMask = effectiveMask and RenderMetadataOverlay.GEOMETRY_3D_MASK
        if (geoMask == 0 || !maxRangeMeters.isFinite() || maxRangeMeters <= 0f) {
            return RenderMetadataOverlayFramePlan.EMPTY
        }
        val maxRangeSq = maxRangeMeters * maxRangeMeters
        val batches = ArrayList<RenderMetadataLineBatch>(7)
        var signature = 17L * 31L + geoMask.toLong()
        signature = signature * 31L + maxRangeMeters.toBits().toLong()

        val wantBoxes = (geoMask and RenderMetadataOverlay.BOUNDING_BOXES.bit) != 0
        val wantNormals = (geoMask and RenderMetadataOverlay.SURFACE_NORMALS.bit) != 0
        var collectedObjects = 0
        var collectedNormals = 0

        if ((wantBoxes || wantNormals) && maxObjects > 0) {
            val ranked = collectNearestWorldObjects(scene, cameraPos, maxRangeMeters, maxRangeSq, maxObjects)
            collectedObjects = ranked.size
            val boxBuf = if (wantBoxes) SegmentBuffer(ranked.size * 12) else null
            val normalBuf = if (wantNormals && maxTotalNormalNeedles > 0 && maxNormalSamplesPerObject > 0) {
                SegmentBuffer(minOf(ranked.size * maxNormalSamplesPerObject, maxTotalNormalNeedles))
            } else {
                null
            }
            for (entry in ranked) {
                val obj = entry.obj
                signature = mixObjectSignature(signature, obj.localId, entry.worldPos, entry.worldRot, obj.scale)
                if (boxBuf != null) {
                    emitOrientedBox(boxBuf, entry.worldPos, entry.worldRot, obj.scale)
                }
                if (normalBuf != null && collectedNormals < maxTotalNormalNeedles) {
                    val remaining = maxTotalNormalNeedles - collectedNormals
                    val budgetForObject = minOf(maxNormalSamplesPerObject, remaining)
                    val added = emitSurfaceNormals(
                        out = normalBuf,
                        obj = obj,
                        worldPos = entry.worldPos,
                        worldRot = entry.worldRot,
                        faces = meshFacesProvider(obj),
                        maxSamples = budgetForObject,
                    )
                    collectedNormals += added
                }
            }
            boxBuf?.toBatch(RenderMetadataOverlay.BOUNDING_BOXES, COLOR_BOUNDING_BOX)?.let { batches.add(it) }
            normalBuf?.toBatch(RenderMetadataOverlay.SURFACE_NORMALS, COLOR_SURFACE_NORMAL)?.let { batches.add(it) }
        }

        val wantJoints = (geoMask and RenderMetadataOverlay.AVATAR_JOINTS.bit) != 0
        val wantCollisionSkeleton = (geoMask and RenderMetadataOverlay.COLLISION_SKELETON.bit) != 0
        var collectedAvatars = 0
        if ((wantJoints || wantCollisionSkeleton) && maxAvatars > 0) {
            val avatars = collectNearestAvatars(scene, cameraPos, maxRangeSq, maxAvatars)
            collectedAvatars = avatars.size
            val jointBuf = if (wantJoints) SegmentBuffer(avatars.size * AVATAR_JOINT_SEGMENTS_PER_AVATAR) else null
            val collBuf = if (wantCollisionSkeleton) SegmentBuffer(avatars.size * 26 * 12) else null
            for (entry in avatars) {
                val pose = avatarPoseProvider(entry.obj.localId) ?: continue
                signature = mixObjectSignature(signature, entry.obj.localId, entry.worldPos, entry.worldRot, entry.obj.scale)
                signature = signature * 31L + pose.pelvisZ.toBits().toLong()
                signature = signature * 31L + pose.jointPosZ(AvatarRig.IDX_CHEST).toBits().toLong()
                if (jointBuf != null) {
                    emitAvatarJoints(jointBuf, entry.worldPos, entry.worldRot, pose)
                }
                if (collBuf != null) {
                    emitCollisionSkeleton(collBuf, entry.worldPos, entry.worldRot, pose)
                }
            }
            if (jointBuf != null) {
                lastAvatarJointBufferReallocations = jointBuf.reallocationCount
            }
            jointBuf?.toBatch(RenderMetadataOverlay.AVATAR_JOINTS, COLOR_AVATAR_JOINT)?.let { batches.add(it) }
            collBuf?.toBatch(RenderMetadataOverlay.COLLISION_SKELETON, COLOR_COLLISION_SKELETON)?.let { batches.add(it) }
        }

        var collectedLights = 0
        if ((geoMask and RenderMetadataOverlay.LIGHTS.bit) != 0 && maxLights > 0) {
            val lights = collectNearestLights(scene, cameraPos, maxRangeSq, maxLights)
            collectedLights = lights.size
            val lightBuf = SegmentBuffer(lights.size * (RING_SEGMENTS * 3 + 3))
            for (entry in lights) {
                val light = entry.obj.light ?: continue
                val radius = if (light.radius.isFinite() && light.radius > 0f) {
                    light.radius.coerceIn(0.25f, 20f)
                } else {
                    1f
                }
                signature = mixObjectSignature(signature, entry.obj.localId, entry.worldPos, entry.worldRot, Vec3(radius, radius, radius))
                emitCross(lightBuf, entry.worldPos, LIGHT_CENTER_HALF_SIZE)
                emitEllipsoidRings(lightBuf, entry.worldPos, Quat.IDENTITY, radius, radius, radius)
            }
            lightBuf.toBatch(RenderMetadataOverlay.LIGHTS, COLOR_LIGHT)?.let { batches.add(it) }
        }

        var collectedProbes = 0
        if ((geoMask and RenderMetadataOverlay.REFLECTION_PROBES.bit) != 0 && maxProbes > 0) {
            val probes = collectNearestProbes(scene, cameraPos, maxRangeSq, maxProbes)
            collectedProbes = probes.size
            val probeBuf = SegmentBuffer(probes.size * (RING_SEGMENTS * 3))
            for (entry in probes) {
                val probe = entry.obj.reflectionProbe ?: continue
                val scale = entry.obj.scale
                signature = mixObjectSignature(signature, entry.obj.localId, entry.worldPos, entry.worldRot, scale)
                signature = signature * 31L + (if (probe.isBox) 1L else 0L)
                if (probe.isBox) {
                    emitOrientedBox(probeBuf, entry.worldPos, entry.worldRot, scale)
                } else {
                    emitEllipsoidRings(
                        out = probeBuf,
                        center = entry.worldPos,
                        rot = entry.worldRot,
                        rx = max(0.1f, abs(scale.x) * 0.5f),
                        ry = max(0.1f, abs(scale.y) * 0.5f),
                        rz = max(0.1f, abs(scale.z) * 0.5f),
                    )
                }
            }
            probeBuf.toBatch(RenderMetadataOverlay.REFLECTION_PROBES, COLOR_REFLECTION_PROBE)?.let { batches.add(it) }
        }

        if ((geoMask and RenderMetadataOverlay.RAYCAST.bit) != 0) {
            val rayBuf = SegmentBuffer(8)
            if (lastRaycast != null) {
                signature = mixVec3(signature, lastRaycast.origin)
                signature = mixVec3(signature, lastRaycast.hitPoint)
                rayBuf.add(
                    lastRaycast.origin.x,
                    lastRaycast.origin.y,
                    lastRaycast.origin.z,
                    lastRaycast.hitPoint.x,
                    lastRaycast.hitPoint.y,
                    lastRaycast.hitPoint.z,
                )
                emitCross(rayBuf, lastRaycast.hitPoint, RAYCAST_MARKER_HALF_SIZE)
                lastRaycast.hitNormal?.let { n ->
                    val tip = lastRaycast.hitPoint + n * 0.4f
                    rayBuf.add(
                        lastRaycast.hitPoint.x,
                        lastRaycast.hitPoint.y,
                        lastRaycast.hitPoint.z,
                        tip.x,
                        tip.y,
                        tip.z,
                    )
                }
            } else {
                val fwdLen = sqrt(
                    cameraForward.x * cameraForward.x +
                        cameraForward.y * cameraForward.y +
                        cameraForward.z * cameraForward.z,
                )
                val dir = if (fwdLen > 1e-5f) {
                    Vec3(cameraForward.x / fwdLen, cameraForward.y / fwdLen, cameraForward.z / fwdLen)
                } else {
                    Vec3(1f, 0f, 0f)
                }
                val origin = Vec3(cameraPos.x, cameraPos.y, cameraPos.z - 0.15f)
                val probeDist = minOf(maxRangeMeters, RAYCAST_DEFAULT_PROBE_LENGTH)
                val end = origin + dir * probeDist
                signature = mixVec3(signature, origin)
                signature = mixVec3(signature, end)
                rayBuf.add(origin.x, origin.y, origin.z, end.x, end.y, end.z)
                emitCross(rayBuf, end, RAYCAST_MARKER_HALF_SIZE)
            }
            rayBuf.toBatch(RenderMetadataOverlay.RAYCAST, COLOR_RAYCAST)?.let { batches.add(it) }
        }

        var totalSegments = 0
        for (i in 0 until batches.size) {
            totalSegments += batches[i].segmentCount
        }
        return RenderMetadataOverlayFramePlan(
            batches = batches,
            signature = signature,
            totalSegmentCount = totalSegments,
            collectedObjectCount = collectedObjects,
            collectedNormalNeedleCount = collectedNormals,
            collectedAvatarCount = collectedAvatars,
            collectedLightCount = collectedLights,
            collectedProbeCount = collectedProbes,
        )
    }

    /**
     * Formats a concise, readable projected numeric tag for active label overlays
     * ([RenderMetadataOverlay.LOD_INFO], [RenderMetadataOverlay.TRIANGLE_COUNT],
     * [RenderMetadataOverlay.TEXTURE_DENSITY]). Returns `null` when no label overlay is active.
     */
    fun formatProjectedMetadataText(
        obj: SimObject,
        effectiveMask: Int,
        distanceMeters: Float,
        lodLabel: String? = null,
        triangleCount: Int? = null,
        texturePixelsPerMeter: Float? = null,
        strings: RenderMetadataOverlayStrings = RenderMetadataOverlayStrings.DEFAULT,
        locale: Locale = Locale.getDefault(),
    ): String? {
        val labelMask = effectiveMask and RenderMetadataOverlay.PROJECTED_LABEL_MASK
        if (labelMask == 0) return null
        val parts = ArrayList<String>(3)
        if ((labelMask and RenderMetadataOverlay.LOD_INFO.bit) != 0) {
            val lod = lodLabel?.takeIf { it.isNotBlank() } ?: estimateLodLevel(obj.scale, distanceMeters, strings)
            parts.add(String.format(locale, strings.lodTemplate, lod))
        }
        if ((labelMask and RenderMetadataOverlay.TRIANGLE_COUNT.bit) != 0) {
            val tris = (triangleCount ?: estimateTriangleCount(obj)).coerceAtLeast(0)
            parts.add(formatTriangleCount(tris, strings = strings, locale = locale))
        }
        if ((labelMask and RenderMetadataOverlay.TEXTURE_DENSITY.bit) != 0) {
            val density = (texturePixelsPerMeter ?: estimateTextureDensityPxPerMeter(obj))
                .coerceAtLeast(0f)
            parts.add(String.format(locale, strings.textureDensityTemplate, density.roundToInt()))
        }
        return if (parts.isEmpty()) null else parts.joinToString(" · ")
    }

    internal fun estimateLodLevel(
        scale: Vec3,
        distanceMeters: Float,
        strings: RenderMetadataOverlayStrings = RenderMetadataOverlayStrings.DEFAULT,
    ): String {
        val radius = (
            sqrt(scale.x * scale.x + scale.y * scale.y + scale.z * scale.z) * 0.5f
            ).coerceAtLeast(0.05f)
        val safeDist = distanceMeters.coerceAtLeast(0.1f)
        val ratio = radius / safeDist
        return when {
            ratio >= 0.12f -> strings.lodHigh
            ratio >= 0.05f -> strings.lodMed
            ratio >= 0.02f -> strings.lodLow
            else -> strings.lodMin
        }
    }

    internal fun estimateTriangleCount(obj: SimObject): Int = when {
        obj.sculpt != null -> 256
        obj.params.profileCurve == 0 || obj.params.pathCurve != 0x10 -> 108
        else -> 12
    }

    internal fun estimateTextureDensityPxPerMeter(obj: SimObject): Float {
        val maxDim = maxOf(abs(obj.scale.x), abs(obj.scale.y), abs(obj.scale.z), 0.1f)
        val defaultTex = obj.textures?.default
        val repeatU = defaultTex?.repeatU?.let { abs(it) }?.takeIf { it.isFinite() && it > 0.01f } ?: 1f
        val repeatV = defaultTex?.repeatV?.let { abs(it) }?.takeIf { it.isFinite() && it > 0.01f } ?: 1f
        val avgRepeat = (repeatU + repeatV) * 0.5f
        return (512f * avgRepeat / maxDim).coerceIn(1f, 8192f)
    }

    internal fun formatTriangleCount(
        tris: Int,
        strings: RenderMetadataOverlayStrings = RenderMetadataOverlayStrings.DEFAULT,
        locale: Locale = Locale.getDefault(),
    ): String {
        val safeTris = tris.coerceAtLeast(0)
        return if (safeTris >= 1_000) {
            val thousands = String.format(locale, "%.1f", safeTris / 1000f)
            String.format(locale, strings.trianglesThousandsTemplate, thousands)
        } else {
            strings.trianglesFormatter(safeTris)
        }
    }

    private fun collectNearestWorldObjects(
        scene: SceneStore,
        cameraPos: Vec3,
        maxRangeMeters: Float,
        maxRangeSq: Float,
        maxObjects: Int,
    ): List<RankedObject> {
        val nearby = ArrayList<SimObject>()
        scene.queryVisibleWorldObjects(
            camX = cameraPos.x,
            camY = cameraPos.y,
            camZ = cameraPos.z,
            maxDistanceMeters = maxRangeMeters,
            culler = null,
            outObjects = nearby,
        )
        val candidates = ArrayList<RankedObject>(minOf(nearby.size, maxObjects * 2))
        for (i in 0 until nearby.size) {
            val obj = nearby[i]
            if (obj.pcode == PCode.AVATAR) continue
            if (obj.attachmentPoint != 0) continue
            val (pos, rot) = scene.worldTransform(obj) ?: continue
            val distSq = distanceSq(pos, cameraPos)
            if (!distSq.isFinite() || distSq > maxRangeSq) continue
            candidates.add(RankedObject(obj, pos, rot, distSq))
        }
        candidates.sortBy { it.distSq }
        return if (candidates.size > maxObjects) candidates.subList(0, maxObjects) else candidates
    }

    private fun collectNearestAvatars(
        scene: SceneStore,
        cameraPos: Vec3,
        maxRangeSq: Float,
        maxAvatars: Int,
    ): List<RankedObject> {
        val avatars = scene.avatars()
        if (avatars.isEmpty()) return emptyList()
        val candidates = ArrayList<RankedObject>(avatars.size)
        for (av in avatars) {
            val (pos, rot) = scene.worldTransform(av) ?: continue
            val distSq = distanceSq(pos, cameraPos)
            if (!distSq.isFinite() || distSq > maxRangeSq) continue
            candidates.add(RankedObject(av, pos, rot, distSq))
        }
        candidates.sortBy { it.distSq }
        return if (candidates.size > maxAvatars) candidates.subList(0, maxAvatars) else candidates
    }

    private fun collectNearestLights(
        scene: SceneStore,
        cameraPos: Vec3,
        maxRangeSq: Float,
        maxLights: Int,
    ): List<RankedObject> {
        val candidates = ArrayList<RankedObject>()
        scene.forEachLightObject { obj ->
            val (pos, rot) = scene.worldTransform(obj) ?: return@forEachLightObject
            val distSq = distanceSq(pos, cameraPos)
            if (!distSq.isFinite() || distSq > maxRangeSq) return@forEachLightObject
            candidates.add(RankedObject(obj, pos, rot, distSq))
        }
        candidates.sortBy { it.distSq }
        return if (candidates.size > maxLights) candidates.subList(0, maxLights) else candidates
    }

    private fun collectNearestProbes(
        scene: SceneStore,
        cameraPos: Vec3,
        maxRangeSq: Float,
        maxProbes: Int,
    ): List<RankedObject> {
        val candidates = ArrayList<RankedObject>()
        scene.forEachReflectionProbe { obj ->
            val (pos, rot) = scene.worldTransform(obj) ?: return@forEachReflectionProbe
            val distSq = distanceSq(pos, cameraPos)
            if (!distSq.isFinite() || distSq > maxRangeSq) return@forEachReflectionProbe
            candidates.add(RankedObject(obj, pos, rot, distSq))
        }
        candidates.sortBy { it.distSq }
        return if (candidates.size > maxProbes) candidates.subList(0, maxProbes) else candidates
    }

    private fun emitOrientedBox(
        out: SegmentBuffer,
        center: Vec3,
        rot: Quat,
        scale: Vec3,
    ) {
        val sx = scale.x
        val sy = scale.y
        val sz = scale.z
        val wx = FloatArray(8)
        val wy = FloatArray(8)
        val wz = FloatArray(8)
        for (i in 0 until 8) {
            val c3 = i * 3
            val local = Vec3(
                UNIT_BOX_CORNERS[c3] * sx,
                UNIT_BOX_CORNERS[c3 + 1] * sy,
                UNIT_BOX_CORNERS[c3 + 2] * sz,
            )
            val rotated = rot.rotate(local)
            wx[i] = center.x + rotated.x
            wy[i] = center.y + rotated.y
            wz[i] = center.z + rotated.z
        }
        var e = 0
        while (e < UNIT_BOX_EDGES.size) {
            val a = UNIT_BOX_EDGES[e]
            val b = UNIT_BOX_EDGES[e + 1]
            out.add(wx[a], wy[a], wz[a], wx[b], wy[b], wz[b])
            e += 2
        }
    }

    private fun emitSurfaceNormals(
        out: SegmentBuffer,
        obj: SimObject,
        worldPos: Vec3,
        worldRot: Quat,
        faces: List<MeshFace>?,
        maxSamples: Int,
    ): Int {
        if (maxSamples <= 0) return 0
        val scale = obj.scale
        val avgExtent = (abs(scale.x) + abs(scale.y) + abs(scale.z)) / 3f
        val needleLen = (avgExtent * 0.22f).coerceIn(MIN_NORMAL_NEEDLE_METERS, MAX_NORMAL_NEEDLE_METERS)

        if (!faces.isNullOrEmpty()) {
            var totalVerts = 0
            for (f in faces) totalVerts += f.vertexCount
            if (totalVerts > 0) {
                val stride = max(1, totalVerts / maxSamples)
                var emitted = 0
                var cursor = 0
                for (f in faces) {
                    val vCount = f.vertexCount
                    val posArr = f.positions
                    val normArr = f.normals
                    if (normArr.size < vCount * 3) continue
                    var v = cursor
                    while (v < vCount && emitted < maxSamples) {
                        val v3 = v * 3
                        val localPos = Vec3(
                            posArr[v3] * scale.x,
                            posArr[v3 + 1] * scale.y,
                            posArr[v3 + 2] * scale.z,
                        )
                        val worldOrigin = worldPos + worldRot.rotate(localPos)
                        val nLocal = Vec3(normArr[v3], normArr[v3 + 1], normArr[v3 + 2])
                        val nWorld = worldRot.rotate(nLocal)
                        val nLen = sqrt(nWorld.x * nWorld.x + nWorld.y * nWorld.y + nWorld.z * nWorld.z)
                        if (nLen > 1e-4f) {
                            val inv = needleLen / nLen
                            out.add(
                                worldOrigin.x,
                                worldOrigin.y,
                                worldOrigin.z,
                                worldOrigin.x + nWorld.x * inv,
                                worldOrigin.y + nWorld.y * inv,
                                worldOrigin.z + nWorld.z * inv,
                            )
                            emitted++
                        }
                        v += stride
                    }
                    cursor = (v - vCount).coerceAtLeast(0)
                    if (emitted >= maxSamples) break
                }
                if (emitted > 0) return emitted
            }
        }

        // Fallback: 6 oriented face-center normals on the object's bounding box.
        val count = minOf(6, maxSamples)
        for (i in 0 until count) {
            val i3 = i * 3
            val localCenter = Vec3(
                UNIT_BOX_FACE_CENTERS[i3] * scale.x,
                UNIT_BOX_FACE_CENTERS[i3 + 1] * scale.y,
                UNIT_BOX_FACE_CENTERS[i3 + 2] * scale.z,
            )
            val nLocal = Vec3(
                UNIT_BOX_FACE_NORMALS[i3],
                UNIT_BOX_FACE_NORMALS[i3 + 1],
                UNIT_BOX_FACE_NORMALS[i3 + 2],
            )
            val origin = worldPos + worldRot.rotate(localCenter)
            val dir = worldRot.rotate(nLocal)
            out.add(
                origin.x,
                origin.y,
                origin.z,
                origin.x + dir.x * needleLen,
                origin.y + dir.y * needleLen,
                origin.z + dir.z * needleLen,
            )
        }
        return count
    }

    private fun emitAvatarJoints(
        out: SegmentBuffer,
        avatarWorldPos: Vec3,
        avatarWorldRot: Quat,
        pose: AvatarPose,
    ) {
        val count = AvatarRig.JOINTS.size
        val wx = FloatArray(count)
        val wy = FloatArray(count)
        val wz = FloatArray(count)
        for (i in 0 until count) {
            if (AvatarRig.isCollisionVolume(i)) continue
            val local = Vec3(pose.jointPosX(i), pose.jointPosY(i), pose.jointPosZ(i))
            val world = avatarWorldPos + avatarWorldRot.rotate(local)
            wx[i] = world.x
            wy[i] = world.y
            wz[i] = world.z
            emitCross(out, world, JOINT_PIVOT_HALF_SIZE)
            val parentIdx = AvatarRig.parentIndex(i)
            if (parentIdx >= 0 && !AvatarRig.isCollisionVolume(parentIdx)) {
                out.add(wx[parentIdx], wy[parentIdx], wz[parentIdx], world.x, world.y, world.z)
            }
        }
    }

    private fun emitCollisionSkeleton(
        out: SegmentBuffer,
        avatarWorldPos: Vec3,
        avatarWorldRot: Quat,
        pose: AvatarPose,
    ) {
        val joints = AvatarRig.JOINTS
        for (i in joints.indices) {
            if (!AvatarRig.isCollisionVolume(i)) continue
            val def = joints[i]
            val localCenter = Vec3(pose.jointPosX(i), pose.jointPosY(i), pose.jointPosZ(i))
            val worldCenter = avatarWorldPos + avatarWorldRot.rotate(localCenter)
            val localRot = Quat(pose.jointRotX(i), pose.jointRotY(i), pose.jointRotZ(i), pose.jointRotW(i))
            val worldRot = avatarWorldRot * localRot
            val boxScale = Vec3(
                max(0.04f, abs(def.scale.x * pose.jointScaleX(i)) * 2f),
                max(0.04f, abs(def.scale.y * pose.jointScaleY(i)) * 2f),
                max(0.04f, abs(def.scale.z * pose.jointScaleZ(i)) * 2f),
            )
            emitOrientedBox(out, worldCenter, worldRot, boxScale)
        }
    }

    private fun emitEllipsoidRings(
        out: SegmentBuffer,
        center: Vec3,
        rot: Quat,
        rx: Float,
        ry: Float,
        rz: Float,
    ) {
        for (i in 0 until RING_SEGMENTS) {
            val c0 = RING_COS[i]
            val s0 = RING_SIN[i]
            val c1 = RING_COS[i + 1]
            val s1 = RING_SIN[i + 1]

            // XY ring
            val xy0 = center + rot.rotate(Vec3(c0 * rx, s0 * ry, 0f))
            val xy1 = center + rot.rotate(Vec3(c1 * rx, s1 * ry, 0f))
            out.add(xy0.x, xy0.y, xy0.z, xy1.x, xy1.y, xy1.z)

            // XZ ring
            val xz0 = center + rot.rotate(Vec3(c0 * rx, 0f, s0 * rz))
            val xz1 = center + rot.rotate(Vec3(c1 * rx, 0f, s1 * rz))
            out.add(xz0.x, xz0.y, xz0.z, xz1.x, xz1.y, xz1.z)

            // YZ ring
            val yz0 = center + rot.rotate(Vec3(0f, c0 * ry, s0 * rz))
            val yz1 = center + rot.rotate(Vec3(0f, c1 * ry, s1 * rz))
            out.add(yz0.x, yz0.y, yz0.z, yz1.x, yz1.y, yz1.z)
        }
    }

    private fun emitCross(out: SegmentBuffer, center: Vec3, halfSize: Float) {
        out.add(center.x - halfSize, center.y, center.z, center.x + halfSize, center.y, center.z)
        out.add(center.x, center.y - halfSize, center.z, center.x, center.y + halfSize, center.z)
        out.add(center.x, center.y, center.z - halfSize, center.x, center.y, center.z + halfSize)
    }

    private fun distanceSq(a: Vec3, b: Vec3): Float {
        val dx = a.x - b.x
        val dy = a.y - b.y
        val dz = a.z - b.z
        return dx * dx + dy * dy + dz * dz
    }

    private fun mixVec3(sig: Long, v: Vec3): Long {
        var h = sig * 31L + v.x.toBits().toLong()
        h = h * 31L + v.y.toBits().toLong()
        return h * 31L + v.z.toBits().toLong()
    }

    private fun mixObjectSignature(
        sig: Long,
        localId: Long,
        pos: Vec3,
        rot: Quat,
        scale: Vec3,
    ): Long {
        var h = sig * 31L + localId
        h = mixVec3(h, pos)
        h = h * 31L + rot.hashCode().toLong()
        return mixVec3(h, scale)
    }
}
