package app.linkpoint.viewer.world

import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.shared.FlexiScratchBuffers
import app.linkpoint.viewer.world.shared.SharedFlexiblePrimPolicy
import com.google.android.filament.Box
import java.util.UUID

internal object FilamentFlexiStepper {
    internal inline fun <D, F> deformAndUploadObject(
        d: D,
        flex: FlexibleParams,
        baseFlex: List<MeshFace>,
        faces: List<F>,
        elapsedSeconds: Float,
        windDir: Vec3,
        scratch: FlexiScratchBuffers,
        bounds: FloatArray,
        worldCenterRotOf: (D) -> Quat,
        updateFaceVertices: (F, Int, FloatArray, FloatArray, FloatArray, IntArray, FloatArray) -> Boolean,
        onObjectBoundsUpdated: (D, Float, Float, Float, Float, Float, Float) -> Unit,
    ): Boolean {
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
        }
        return any
    }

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
        maxUpdatesPerFrame: Int = SharedFlexiblePrimPolicy.UNRESTRICTED_MAX_UPDATES_PER_FRAME,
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
        if (flexDrawnIds.isEmpty() || maxUpdatesPerFrame <= 0) return 0
        val hasCam = camPos.size >= 3
        val camX = if (hasCam) camPos[0] else 0f
        val camY = if (hasCam) camPos[1] else 0f
        val camZ = if (hasCam) camPos[2] else 0f
        val bounds = scratch.boundsMinMax
        var updatedObjects = 0
        if (maxUpdatesPerFrame == SharedFlexiblePrimPolicy.UNRESTRICTED_MAX_UPDATES_PER_FRAME) {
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
                if (deformAndUploadObject(
                        d = d,
                        flex = flex,
                        baseFlex = baseFlex,
                        faces = faces,
                        elapsedSeconds = elapsedSeconds,
                        windDir = windDir,
                        scratch = scratch,
                        bounds = bounds,
                        worldCenterRotOf = worldCenterRotOf,
                        updateFaceVertices = updateFaceVertices,
                        onObjectBoundsUpdated = onObjectBoundsUpdated,
                    )
                ) {
                    updatedObjects++
                }
            }
            return updatedObjects
        }

        SharedFlexiblePrimPolicy.beginNearestSelection(scratch, maxUpdatesPerFrame)
        for (localId in flexDrawnIds) {
            val d = drawn[localId] ?: continue
            val o = scene.get(localId) ?: continue
            val flex = o.flexible ?: continue
            val baseFlex = baseFlexMeshOf(d) ?: continue
            val faces = facesOf(d)
            if (baseFlex.size != faces.size) continue
            val distSq = if (hasCam) {
                SharedFlexiblePrimPolicy.evaluateUpdateDistanceSq(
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
            } else if (SharedFlexiblePrimPolicy.shouldStepOnFrame(localId, frameIndex, stepDivisor)) {
                0f
            } else {
                SharedFlexiblePrimPolicy.INELIGIBLE_DISTANCE_SQ
            }
            if (distSq >= 0f) {
                SharedFlexiblePrimPolicy.offerNearestCandidate(scratch, maxUpdatesPerFrame, localId, distSq)
            }
        }
        val selectedCount = SharedFlexiblePrimPolicy.finishNearestSelection(scratch)
        val selectedIds = scratch.candidateIds
        for (idx in 0 until selectedCount) {
            val localId = selectedIds[idx]
            val d = drawn[localId] ?: continue
            val o = scene.get(localId) ?: continue
            val flex = o.flexible ?: continue
            val baseFlex = baseFlexMeshOf(d) ?: continue
            val faces = facesOf(d)
            if (baseFlex.size != faces.size) continue
            if (deformAndUploadObject(
                    d = d,
                    flex = flex,
                    baseFlex = baseFlex,
                    faces = faces,
                    elapsedSeconds = elapsedSeconds,
                    windDir = windDir,
                    scratch = scratch,
                    bounds = bounds,
                    worldCenterRotOf = worldCenterRotOf,
                    updateFaceVertices = updateFaceVertices,
                    onObjectBoundsUpdated = onObjectBoundsUpdated,
                )
            ) {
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
    appliedSpecularColor: Array<UUID?> = emptyArray(),
    appliedClearcoat: Array<UUID?> = emptyArray(),
    appliedClearcoatNormal: Array<UUID?> = emptyArray(),
    appliedSheen: Array<UUID?> = emptyArray(),
    appliedAnisotropy: Array<UUID?> = emptyArray(),
    appliedIridescence: Array<UUID?> = emptyArray(),
    appliedIridescenceThickness: Array<UUID?> = emptyArray(),
    appliedTransmission: Array<UUID?> = emptyArray(),
    appliedThickness: Array<UUID?> = emptyArray(),
    pendingExtendedTextures: Set<UUID>? = null,
): Boolean {
    if (!pendingExtendedTextures.isNullOrEmpty()) {
        for (pendingId in pendingExtendedTextures) {
            if (pendingId in uploaded) {
                return true
            }
        }
    }
    for (i in 0 until faceCount) {
        if (applied[i] in uploaded ||
            appliedNormal[i] in uploaded ||
            appliedMr[i] in uploaded ||
            appliedOcclusion.getOrNull(i) in uploaded ||
            appliedEmissive[i] in uploaded ||
            appliedSpecular.getOrNull(i) in uploaded ||
            appliedSpecularColor.getOrNull(i) in uploaded ||
            appliedClearcoat.getOrNull(i) in uploaded ||
            appliedClearcoatNormal.getOrNull(i) in uploaded ||
            appliedSheen.getOrNull(i) in uploaded ||
            appliedAnisotropy.getOrNull(i) in uploaded ||
            appliedIridescence.getOrNull(i) in uploaded ||
            appliedIridescenceThickness.getOrNull(i) in uploaded ||
            appliedTransmission.getOrNull(i) in uploaded ||
            appliedThickness.getOrNull(i) in uploaded ||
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
