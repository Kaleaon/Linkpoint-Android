package app.linkpoint.viewer.world.shared

import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.HeightmapSnapshot
import kotlin.math.abs

internal data class OcclusionPassOutcome(
    val occludedCount: Int,
    val occludedLocalIds: Set<Long>,
    val pendingOcclusionCount: Int,
)

private val EMPTY_OCCLUSION_OUTCOME = OcclusionPassOutcome(0, emptySet(), 0)

internal fun SharedSceneCuller.applySoftwareOcclusionCulling(
    candidates: ArrayList<SceneDrawCandidate>,
    scene: SceneStore,
    camX: Float,
    camY: Float,
    camZ: Float,
    filter: RenderDebugFilter,
    selfLocalId: Long?,
    exemptLocalIds: Set<Long>,
    config: OcclusionCullingConfig,
    scratch: SharedSceneCuller.Scratch,
    sunShadowVolume: SunShadowCullingVolume? = null,
    projectorShadowFrustums: List<FrustumCuller> = emptyList(),
): OcclusionPassOutcome {
    val viewProj = config.viewProj
    if (!config.enabled || viewProj == null || viewProj.size < 16 ||
        !filter.enableOcclusionCulling || filter.isolatedLocalId != null || candidates.isEmpty()
    ) {
        scratch.occlusionHysteresis.clear()
        return EMPTY_OCCLUSION_OUTCOME
    }

    val width = config.width
    val height = config.height
    val hizFloats = KotlinSoftwareOcclusionRasterizer.hizPyramidFloatCount(width, height)
    val maxOccluders = config.maxOccluders.coerceIn(1, 128)
    if (hizFloats <= 0) {
        scratch.occlusionHysteresis.clear()
        return EMPTY_OCCLUSION_OUTCOME
    }

    scratch.ensureOcclusionBuffers(hizFloats, maxOccluders, candidates.size)
    val occScores = scratch.occluderScores
    val occCandIdx = scratch.occluderCandidateIndices
    val occMeshProxies = scratch.occluderMeshProxies
    var selectedOccluders = 0

    // 1. Select conservative opaque box prim and solid mesh proxy occluders sorted by screen coverage.
    for (i in 0 until candidates.size) {
        val c = candidates[i]
        if (c.reflectionOnly || !c.isMainPass) continue
        if (c.ownerAvatar != null || c.obj.isAvatar) continue
        val isBox = SoftwareOcclusionPolicy.isEligibleOpaqueBoxOccluder(
            o = c.obj,
            pbrAlphaModeForFace = config.pbrAlphaModeForFace,
            textureHasAlpha = config.textureHasAlpha,
        )
        val meshProxy = if (isBox) {
            null
        } else {
            SoftwareOcclusionPolicy.resolveEligibleOpaqueMeshOccluderProxyBox(
                o = c.obj,
                pbrAlphaModeForFace = config.pbrAlphaModeForFace,
                textureHasAlpha = config.textureHasAlpha,
                meshOccluderProxyBox = config.meshOccluderProxyBox,
            ) ?: continue
        }
        val sx = if (meshProxy != null) abs(c.obj.scale.x) * meshProxy.extentX else abs(c.obj.scale.x)
        val sy = if (meshProxy != null) abs(c.obj.scale.y) * meshProxy.extentY else abs(c.obj.scale.y)
        val sz = if (meshProxy != null) abs(c.obj.scale.z) * meshProxy.extentZ else abs(c.obj.scale.z)
        val maxFaceArea = maxOf(sx * sy, maxOf(sy * sz, sx * sz))
        val score = maxFaceArea / maxOf(c.distSq, 1f)

        if (selectedOccluders < maxOccluders) {
            var pos = selectedOccluders
            while (pos > 0 && score > occScores[pos - 1]) {
                occScores[pos] = occScores[pos - 1]
                occCandIdx[pos] = occCandIdx[pos - 1]
                occMeshProxies[pos] = occMeshProxies[pos - 1]
                pos--
            }
            occScores[pos] = score
            occCandIdx[pos] = i
            occMeshProxies[pos] = meshProxy
            selectedOccluders++
        } else if (score > occScores[selectedOccluders - 1]) {
            var pos = selectedOccluders - 1
            while (pos > 0 && score > occScores[pos - 1]) {
                occScores[pos] = occScores[pos - 1]
                occCandIdx[pos] = occCandIdx[pos - 1]
                occMeshProxies[pos] = occMeshProxies[pos - 1]
                pos--
            }
            occScores[pos] = score
            occCandIdx[pos] = i
            occMeshProxies[pos] = meshProxy
        }
    }

    val terrainMinHeights = if (filter.showTerrain) {
        config.heightmapSnapshot?.let { snapshot ->
            val regionSize = Heightmap.SIZE.toFloat()
            val inRegionBounds = camX.isFinite() && camY.isFinite() && camZ.isFinite() &&
                camX >= 0f && camX < regionSize && camY >= 0f && camY < regionSize
            val surfaceHeight = if (inRegionBounds) snapshot.at(camX, camY) else null
            if (surfaceHeight != null && surfaceHeight.isFinite() &&
                camZ <= surfaceHeight + HeightmapSnapshot.OCCLUSION_CAMERA_MARGIN_M
            ) {
                null
            } else {
                snapshot.conservativeOcclusionMinHeights()
            }
        }
    } else {
        null
    }
    if (selectedOccluders == 0 && terrainMinHeights == null) {
        scratch.occlusionHysteresis.beginFrame()
        scratch.occlusionHysteresis.endFrame()
        return EMPTY_OCCLUSION_OUTCOME
    }

    // 2. Pack selected occluders and rasterize terrain + occluders -> Hi-Z pyramid.
    val occBoxes = scratch.occluderBoxes
    for (k in 0 until selectedOccluders) {
        val c = candidates[occCandIdx[k]]
        val o = c.obj
        val proxy = occMeshProxies[k]
        occMeshProxies[k] = null
        if (proxy != null) {
            val localCenter = Vec3(
                proxy.centerX * o.scale.x,
                proxy.centerY * o.scale.y,
                proxy.centerZ * o.scale.z,
            )
            val worldCenter = c.pos + c.rot.rotate(localCenter)
            OcclusionViewProj.packObb(
                center = worldCenter,
                rot = c.rot,
                hx = abs(o.scale.x) * proxy.halfExtentX,
                hy = abs(o.scale.y) * proxy.halfExtentY,
                hz = abs(o.scale.z) * proxy.halfExtentZ,
                out = occBoxes,
                offset = k * KotlinSoftwareOcclusionRasterizer.BOX_STRIDE_FLOATS,
            )
        } else {
            OcclusionViewProj.packObb(
                center = c.pos,
                rot = c.rot,
                hx = abs(o.scale.x) * 0.5f,
                hy = abs(o.scale.y) * 0.5f,
                hz = abs(o.scale.z) * 0.5f,
                out = occBoxes,
                offset = k * KotlinSoftwareOcclusionRasterizer.BOX_STRIDE_FLOATS,
            )
        }
    }

    val rasterized = if (terrainMinHeights != null) {
        config.backend.rasterizeWithTerrainAndBuildHiZ(
            width = width,
            height = height,
            viewProj = viewProj,
            occluderBoxes = occBoxes,
            occluderCount = selectedOccluders,
            terrainMinHeights = terrainMinHeights,
            terrainGridDim = HeightmapSnapshot.OCCLUSION_GRID_DIM,
            terrainCellSize = HeightmapSnapshot.OCCLUSION_CELL_SIZE_M,
            terrainSkirtDepth = HeightmapSnapshot.OCCLUSION_SKIRT_DEPTH_M,
            camX = camX,
            camY = camY,
            camZ = camZ,
            cameraClearance = HeightmapSnapshot.OCCLUSION_CAMERA_MARGIN_M,
            hizPyramid = scratch.hizPyramid,
        )
    } else {
        config.backend.rasterizeAndBuildHiZ(
            width = width,
            height = height,
            viewProj = viewProj,
            occluderBoxes = occBoxes,
            occluderCount = selectedOccluders,
            hizPyramid = scratch.hizPyramid,
        )
    }
    if (rasterized <= 0) {
        scratch.occlusionHysteresis.beginFrame()
        scratch.occlusionHysteresis.endFrame()
        return EMPTY_OCCLUSION_OUTCOME
    }

    // 3. Gather non-exempt main-pass candidates to test against the Hi-Z pyramid.
    // Note: occluders themselves cannot self-occlude because their minZ <= frontFaceZ <= maxOccluderZ + bias,
    // while distant box prims behind closer walls can still be occluded cleanly.
    val testBoxes = scratch.testBoxes
    val testCandIdx = scratch.testCandidateIndices
    val cullPosBuf = scratch.cullPos
    var testCount = 0
    for (i in 0 until candidates.size) {
        val c = candidates[i]
        // Preserve non-main (reflection/shadow-only), near-guard, self, exempt, and functional exemptions.
        if (c.reflectionOnly || !c.isMainPass) continue
        if (c.distSq <= NEAR_GUARD_DIST_SQ) continue
        val o = c.obj
        if (selfLocalId != null) {
            if (o.localId == selfLocalId) continue
            if (c.ownerAvatar?.localId == selfLocalId) continue
        }
        if (exemptLocalIds.isNotEmpty() && o.localId in exemptLocalIds) continue
        if (isSizeCullExemptFunctional(o)) continue

        val boxOff = testCount * KotlinSoftwareOcclusionRasterizer.BOX_STRIDE_FLOATS
        if (o.isAvatar) {
            OcclusionViewProj.packAabb(
                cx = c.pos.x,
                cy = c.pos.y,
                cz = c.pos.z,
                hx = maxOf(abs(o.scale.x) * 0.5f, 0.6f),
                hy = maxOf(abs(o.scale.y) * 0.5f, 0.6f),
                hz = maxOf(abs(o.scale.z) * 0.5f, 1.1f),
                out = testBoxes,
                offset = boxOff,
            )
        } else if (c.ownerAvatar != null) {
            val r = maxOf(rawBoundingRadius(o), 0.75f)
            OcclusionViewProj.packAabb(
                cx = c.pos.x,
                cy = c.pos.y,
                cz = c.pos.z,
                hx = r,
                hy = r,
                hz = maxOf(r, 1.2f),
                out = testBoxes,
                offset = boxOff,
            )
        } else {
            val animeshRoot = scene.animeshRoot(o)
            if (o.isAnimesh || animeshRoot != null) {
                val useAnimeshRootBounds =
                    animeshRoot != null && (animeshRoot.localId == o.localId || o.sculpt?.kind == SculptKind.MESH)
                val cx: Float
                val cy: Float
                val cz: Float
                val r: Float
                if (useAnimeshRootBounds) {
                    if (animeshRoot.localId != o.localId && scene.worldPosition(animeshRoot, cullPosBuf, 0)) {
                        cx = cullPosBuf[0]
                        cy = cullPosBuf[1]
                        cz = cullPosBuf[2]
                    } else {
                        cx = c.pos.x
                        cy = c.pos.y
                        cz = c.pos.z
                    }
                    r = scene.spatialBoundingRadius(o, animeshRoot)
                } else {
                    cx = c.pos.x
                    cy = c.pos.y
                    cz = c.pos.z
                    r = worldObjectRadius(o)
                }
                OcclusionViewProj.packAabb(
                    cx = cx,
                    cy = cy,
                    cz = cz,
                    hx = r,
                    hy = r,
                    hz = r,
                    out = testBoxes,
                    offset = boxOff,
                )
            } else {
                OcclusionViewProj.packObb(
                    center = c.pos,
                    rot = c.rot,
                    hx = maxOf(abs(o.scale.x) * 0.5f, 0.05f),
                    hy = maxOf(abs(o.scale.y) * 0.5f, 0.05f),
                    hz = maxOf(abs(o.scale.z) * 0.5f, 0.05f),
                    out = testBoxes,
                    offset = boxOff,
                )
            }
        }
        testCandIdx[testCount] = i
        testCount++
    }

    if (testCount == 0) {
        scratch.occlusionHysteresis.beginFrame()
        scratch.occlusionHysteresis.endFrame()
        return EMPTY_OCCLUSION_OUTCOME
    }

    val testResults = scratch.testResults
    val rawOccludedCount = config.backend.testBoxes(
        width = width,
        height = height,
        viewProj = viewProj,
        hizPyramid = scratch.hizPyramid,
        testBoxes = testBoxes,
        testCount = testCount,
        outOccluded = testResults,
    )
    if (rawOccludedCount < 0) {
        scratch.occlusionHysteresis.clear()
        return EMPTY_OCCLUSION_OUTCOME
    }

    // 4. Apply 2-frame hide hysteresis with immediate unhide on first visible frame.
    val requiredFrames = config.hysteresisFrames.coerceAtLeast(1)
    val occFlags = scratch.occludedCandidateFlags
    for (i in 0 until candidates.size) {
        occFlags[i] = false
    }
    var confirmedOccluded = 0
    var pendingOccluded = 0
    scratch.occlusionHysteresis.beginFrame()
    for (i in 0 until testCount) {
        val candIdx = testCandIdx[i]
        val c = candidates[candIdx]
        val rawOccluded = testResults[i].toInt() != 0
        val streak = scratch.occlusionHysteresis.recordResult(c.obj.localId, rawOccluded)
        if (streak >= requiredFrames) {
            occFlags[candIdx] = true
            confirmedOccluded++
        } else if (streak > 0) {
            pendingOccluded++
        }
    }
    scratch.occlusionHysteresis.endFrame()

    if (confirmedOccluded == 0) {
        return OcclusionPassOutcome(0, emptySet(), pendingOccluded)
    }

    // 5. Compact candidates in-place and collect confirmed-occluded IDs.
    // Objects occluded from the main camera that still intersect an active sun or projector
    // shadow volume are retained with shadow-only pass flags so they continue casting shadows
    // without entering the main color or reflection passes.
    val hasShadowVolumes = sunShadowVolume != null || projectorShadowFrustums.isNotEmpty()
    val occludedIds = HashSet<Long>(confirmedOccluded * 2)
    var writeIdx = 0
    for (readIdx in 0 until candidates.size) {
        val c = candidates[readIdx]
        if (occFlags[readIdx]) {
            val _ = occludedIds.add(c.obj.localId)
            val shadowMask =
                if (hasShadowVolumes) {
                    resolveOccludedShadowMask(
                        candidate = c,
                        sunShadowVolume = sunShadowVolume,
                        projectorShadowFrustums = projectorShadowFrustums,
                    )
                } else {
                    0
                }
            if (shadowMask != 0) {
                candidates[writeIdx] = c.copy(
                    reflectionOnly = false,
                    visibilityMask = shadowMask,
                )
                writeIdx++
            }
        } else {
            if (writeIdx != readIdx) {
                candidates[writeIdx] = c
            }
            writeIdx++
        }
    }
    for (i in candidates.size - 1 downTo writeIdx) {
        val _ = candidates.removeAt(i)
    }
    return OcclusionPassOutcome(confirmedOccluded, occludedIds, pendingOccluded)
}

private fun resolveOccludedShadowMask(
    candidate: SceneDrawCandidate,
    sunShadowVolume: SunShadowCullingVolume?,
    projectorShadowFrustums: List<FrustumCuller>,
): Int {
    val o = candidate.obj
    val cullRadius =
        if (o.isAvatar || candidate.ownerAvatar != null) {
            maxOf(SharedSceneCuller.worldObjectRadius(o), 1.5f)
        } else {
            SharedSceneCuller.worldObjectRadius(o)
        }
    val px = candidate.pos.x
    val py = candidate.pos.y
    val pz = candidate.pos.z
    var mask = 0
    if (sunShadowVolume != null && sunShadowVolume.intersectsSphere(px, py, pz, cullRadius)) {
        val rawRadius = if (o.isAvatar) 1.5f else SharedSceneCuller.rawBoundingRadius(o)
        if (o.isAvatar || !sunShadowVolume.isTinyObjectRejected(rawRadius, candidate.distSq)) {
            mask = mask or SceneDrawCandidate.PASS_SUN_SHADOW
        }
    }
    for (i in projectorShadowFrustums.indices) {
        if (projectorShadowFrustums[i].intersectsSphere(px, py, pz, cullRadius)) {
            mask = mask or SceneDrawCandidate.PASS_PROJECTOR_SHADOW
            break
        }
    }
    return mask
}
