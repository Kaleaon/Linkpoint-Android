package app.linkpoint.viewer.world

import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.FlexiScratchBuffers
import app.linkpoint.viewer.world.shared.SharedFlexiblePrimPolicy
import com.google.android.filament.Box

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
