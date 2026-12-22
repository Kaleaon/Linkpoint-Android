package app.linkpoint.viewer.world

import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.shared.FlexiScratchBuffers
import app.linkpoint.viewer.world.shared.SharedFlexiblePrimPolicy
import com.google.android.filament.Box
import java.util.UUID
import kotlin.math.abs

internal object FilamentFlexiStepper {
    inline fun <D, F> step(
        flexDrawnIds: Set<Long>,
        drawn: Map<Long, D>,
        scene: SceneStore,
        elapsedSeconds: Float,
        camPos: FloatArray,
        frustumCuller: FrustumCuller?,
        frameIndex: Long,
        stepDivisor: Int,
        scratch: FlexiScratchBuffers,
        maxDistanceMeters: Float = SharedFlexiblePrimPolicy.MAX_FLEXI_DISTANCE_METERS,
        windDir: Vec3 = FlexibleParams.DEFAULT_WIND_DIR,
        baseFlexMeshOf: (D) -> List<MeshFace>?,
        facesOf: (D) -> List<F>,
        worldCenterPosOf: (D) -> Vec3,
        worldCenterRotOf: (D) -> Quat = { Quat.IDENTITY },
        worldHalfExtentsOf: (D) -> Vec3,
        scaleOf: (D) -> Vec3,
        updateFaceVertices: (F, Int, FloatArray, FloatArray, FloatArray, IntArray, FloatArray) -> Boolean,
        onObjectBoundsUpdated: (D, Float, Float, Float, Float, Float, Float) -> Unit,
    ): Int {
        if (flexDrawnIds.isEmpty()) return 0
        val hasCam = camPos.size >= 3
        val camX = if (hasCam) camPos[0] else 0f
        val camY = if (hasCam) camPos[1] else 0f
        val camZ = if (hasCam) camPos[2] else 0f
        val bounds = scratch.boundsMinMax
        var updatedObjects = 0
        for (localId in flexDrawnIds) {
            val d = drawn[localId] ?: continue
            val o = scene.get(localId) ?: continue
            val flex = o.flexible ?: continue
            val baseFlex = baseFlexMeshOf(d) ?: continue
            val faces = facesOf(d)
            if (baseFlex.size != faces.size) continue
            val shouldUpdate = if (hasCam) {
                SharedFlexiblePrimPolicy.shouldUpdateFlexiPrim(
                    localId = localId,
                    worldCenterPos = worldCenterPosOf(d),
                    worldHalfExtents = worldHalfExtentsOf(d),
                    scale = scaleOf(d),
                    flex = flex,
                    camX = camX,
                    camY = camY,
                    camZ = camZ,
                    frustumCuller = frustumCuller,
                    frameIndex = frameIndex,
                    stepDivisor = stepDivisor,
                    maxDistanceMeters = maxDistanceMeters,
                )
            } else {
                SharedFlexiblePrimPolicy.shouldStepOnFrame(localId, frameIndex, stepDivisor)
            }
            if (!shouldUpdate) continue
            var minX = Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var minZ = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            var maxZ = -Float.MAX_VALUE
            var any = false
            val worldRot = worldCenterRotOf(d)
            for (i in baseFlex.indices) {
                val baseFace = baseFlex[i]
                val n = baseFace.vertexCount
                if (n <= 0) continue
                scratch.ensureCapacity(n)
                val written = flex.deformFaceInto(
                    face = baseFace,
                    timeSeconds = elapsedSeconds,
                    outPositions = scratch.positions,
                    outNormals = scratch.normals,
                    windDir = windDir,
                    worldRot = worldRot,
                )
                if (!updateFaceVertices(faces[i], written, scratch.positions, scratch.normals, baseFace.uvs, baseFace.indices, bounds)) {
                    continue
                }
                minX = minOf(minX, bounds[0])
                minY = minOf(minY, bounds[1])
                minZ = minOf(minZ, bounds[2])
                maxX = maxOf(maxX, bounds[3])
                maxY = maxOf(maxY, bounds[4])
                maxZ = maxOf(maxZ, bounds[5])
                any = true
            }
            if (any) {
                onObjectBoundsUpdated(d, minX, minY, minZ, maxX, maxY, maxZ)
                updatedObjects++
            }
        }
        return updatedObjects
    }
}

internal fun buildClampedFlexiAabb(
    minX: Float,
    minY: Float,
    minZ: Float,
    maxX: Float,
    maxY: Float,
    maxZ: Float,
): Box = Box(
    (minX + maxX) / 2f,
    (minY + maxY) / 2f,
    (minZ + maxZ) / 2f,
    ((maxX - minX) / 2f).coerceAtLeast(1e-3f),
    ((maxY - minY) / 2f).coerceAtLeast(1e-3f),
    ((maxZ - minZ) / 2f).coerceAtLeast(1e-3f),
)

internal fun mergeFlexiFaceBounds(boxes: List<Box?>): Box? {
    var minX = Float.MAX_VALUE
    var minY = Float.MAX_VALUE
    var minZ = Float.MAX_VALUE
    var maxX = -Float.MAX_VALUE
    var maxY = -Float.MAX_VALUE
    var maxZ = -Float.MAX_VALUE
    var any = false
    for (box in boxes) {
        if (box == null) continue
        val ctr = box.center
        val h = box.halfExtent
        minX = minOf(minX, ctr[0] - h[0])
        minY = minOf(minY, ctr[1] - h[1])
        minZ = minOf(minZ, ctr[2] - h[2])
        maxX = maxOf(maxX, ctr[0] + h[0])
        maxY = maxOf(maxY, ctr[1] + h[1])
        maxZ = maxOf(maxZ, ctr[2] + h[2])
        any = true
    }
    return if (any) buildClampedFlexiAabb(minX, minY, minZ, maxX, maxY, maxZ) else null
}

/**
 * Pure per-face upload-matching check used by [WorldRenderer.drawnNeedsTextureRefresh].
 * Returns true when any face has an applied or pending desired texture UUID in [uploaded],
 * has an unbound visible base slot, or is awaiting full-res promotion from a preview mip.
 */
internal fun drawnFacesNeedTextureRefresh(
    faceCount: Int,
    applied: Array<UUID?>,
    appliedNormal: Array<UUID?>,
    appliedMr: Array<UUID?>,
    appliedEmissive: Array<UUID?>,
    desiredBase: Array<UUID?>,
    desiredNormal: Array<UUID?>,
    desiredMr: Array<UUID?>,
    desiredEmissive: Array<UUID?>,
    appliedHidden: BooleanArray,
    appliedPreview: BooleanArray,
    appliedPbrPreview: BooleanArray,
    uploaded: Set<UUID>,
    appliedOcclusion: Array<UUID?> = emptyArray(),
    desiredOcclusion: Array<UUID?> = emptyArray(),
    appliedSpecular: Array<UUID?> = emptyArray(),
    desiredSpecular: Array<UUID?> = emptyArray(),
): Boolean {
    for (i in 0 until faceCount) {
        if (applied[i] in uploaded ||
            appliedNormal[i] in uploaded ||
            appliedMr[i] in uploaded ||
            appliedOcclusion.getOrNull(i) in uploaded ||
            appliedEmissive[i] in uploaded ||
            appliedSpecular.getOrNull(i) in uploaded ||
            desiredBase[i] in uploaded ||
            desiredNormal[i] in uploaded ||
            desiredMr[i] in uploaded ||
            desiredOcclusion.getOrNull(i) in uploaded ||
            desiredEmissive[i] in uploaded ||
            desiredSpecular.getOrNull(i) in uploaded
        ) {
            return true
        }
        if ((applied[i] == null && !appliedHidden[i]) || appliedPreview[i] || appliedPbrPreview[i]) {
            return true
        }
    }
    return false
}

internal fun cullingLocalHalfExtentsFromBox(
    rawLocalHalfExtents: Vec3,
    localBoundingBox: Box,
): Vec3 {
    val ctr = localBoundingBox.center
    val he = localBoundingBox.halfExtent
    return Vec3(
        maxOf(abs(rawLocalHalfExtents.x), abs(ctr[0]) + abs(he[0])),
        maxOf(abs(rawLocalHalfExtents.y), abs(ctr[1]) + abs(he[1])),
        maxOf(abs(rawLocalHalfExtents.z), abs(ctr[2]) + abs(he[2])),
    )
}
