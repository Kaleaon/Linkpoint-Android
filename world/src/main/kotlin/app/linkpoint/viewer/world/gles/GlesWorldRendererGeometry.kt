package app.linkpoint.viewer.world.gles

import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.AvatarPose
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.ClassicVertexMorphWeights
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshLod
import app.linkpoint.core.scene.MeshSkinner
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PlanarUvCacheKey
import app.linkpoint.core.scene.PlanarUvProjector
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.Sculpt
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.Geometry
import app.linkpoint.viewer.world.GlesRiggedMeshCacheKey
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.gles.GlesWorldRenderer.GlesDynamicGeometryStepper
import app.linkpoint.viewer.world.shared.AvatarLoadPhase
import app.linkpoint.viewer.world.shared.RegionObjectKey
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedAvatarRevealCoordinator
import app.linkpoint.viewer.world.shared.SharedFlexiblePrimPolicy
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.SplitAvatarBodyOwnership
import app.linkpoint.viewer.world.shared.TextureColorSpace
import java.util.UUID

internal fun GlesWorldRenderer.buildDrawnObject(
    o: SimObject,
    sig: Int,
    lod: String?,
    ownerAv: SimObject?,
    attachRoot: SimObject?,
    selfLocalId: Long?,
    canGpuSkin: Boolean,
    maxBonesSupported: Int,
    forceJellyDoll: Boolean = false,
): GlesDrawnObject? {
    val isEs3 = useEs3Pipeline
    val supportsUintIndices = glContext.supportsUintIndices
    val attName = attachRoot?.let { AttachmentPoint.of(it.attachmentPoint)?.name }
    val isSelfAtt = attachRoot != null && ownerAv?.localId == selfLocalId

    val retainWireframe = renderDebugFilter.showWireframe
    if (o.isAvatar) {
        val isSelfAv = o.localId == selfLocalId
        val isJellyAv = forceJellyDoll || (!isSelfAv && avatarTracker.isJellyDolled(o.localId))
        if (isJellyAv) {
            val silhouetteBufs = DeferredSharedBufferRetirement.resolveOrUpload(
                current = jellyDollSilhouetteBufs,
                pendingRetirement = pendingRetiredJellyDollSilhouetteBufs,
                canReuse = { existing ->
                    !retainWireframe || existing.all { it.wireframeTriangleIndices != null }
                },
                setCurrent = { jellyDollSilhouetteBufs = it },
                upload = {
                    GlesGeometryBuilder.uploadStaticFaces(
                        face = AvatarBodyMesh.JELLYDOLL_SILHOUETTE_FACE,
                        dynamicUsage = false,
                        isEs3 = isEs3,
                        supportsUintIndices = supportsUintIndices,
                        retainWireframeIndices = retainWireframe,
                    )
                },
            )
            if (silhouetteBufs.isEmpty()) return null
            val pos = AvatarBodyMesh.JELLYDOLL_SILHOUETTE_FACE.positions
            var hx = 0.25f
            var hy = 0.25f
            var hz = 0.5f
            var idx = 0
            while (idx + 2 < pos.size) {
                val ax = kotlin.math.abs(pos[idx])
                val ay = kotlin.math.abs(pos[idx + 1])
                val az = kotlin.math.abs(pos[idx + 2])
                if (ax > hx) hx = ax
                if (ay > hy) hy = ay
                if (az > hz) hz = az
                idx += 3
            }
            val silhouetteHalf = Vec3(hx, hy, hz)
            return GlesDrawnObject(
                localId = o.localId,
                signature = sig,
                faces = silhouetteBufs,
                apps = listOf(null),
                ownsFaces = false,
                ownerAvatarLocalId = o.localId,
                isGpuSkinned = false,
                boneCount = 0,
                isSelfAvatar = false,
                geometryKind = "AvatarJellyDoll",
                localHalfExtents = silhouetteHalf,
            ).also {
                it.appliedJellyDoll = true
            }
        }
        val avatarState = avatarTracker.stateFor(o.localId)
        val pose = avatarState?.pose ?: AvatarRig.computePose(o.scale.z)
        val skin = AvatarBodyMesh.SKIN
        val poseRev = avatarState?.poseRevision ?: -1L
        val vertexMorphs = if (isSelfAv) {
            avatarState?.cachedBodyMorphWeights ?: ClassicVertexMorphWeights.NEUTRAL
        } else {
            avatarState?.effectiveVertexMorphs ?: ClassicVertexMorphWeights.NEUTRAL
        }
        val morphRev = avatarState?.vertexMorphRevision ?: 0L
        val needsDedicatedGpuBody = isSelfAv || !vertexMorphs.isNeutral
        val bindFaces = if (needsDedicatedGpuBody) {
            AvatarBodyMesh.bindFacesFor(vertexMorphs)
        } else {
            AvatarBodyMesh.FACES
        }
        when (val bodyPlan = planGlesAvatarBodySkinning(canGpuSkin, maxBonesSupported, faces = bindFaces)) {
            is GlesRiggedSkinningPlan.DirectGpu -> {
                val cacheKey = GlesRiggedMeshCacheKey(
                    assetId = SharedGeometryKey.RiggedMesh.AVATAR_BODY_MESH_ASSET_ID,
                    lod = SharedGeometryKey.RiggedMesh.AVATAR_BODY_LOD,
                    maxBoneIndex = bodyPlan.boneCount - 1,
                    maxBonesLimit = maxBonesSupported,
                    isEs3 = isEs3,
                )
                val sharedNeutralBufs = riggedMeshCache.getOrPut(cacheKey) {
                    uploadRiggedShared(
                        assetId = SharedGeometryKey.RiggedMesh.AVATAR_BODY_MESH_ASSET_ID,
                        lod = SharedGeometryKey.RiggedMesh.AVATAR_BODY_LOD,
                        faces = AvatarBodyMesh.FACES,
                        maxBoneIndex = bodyPlan.boneCount - 1,
                        maxBonesLimit = maxBonesSupported,
                        isEs3 = isEs3,
                    )
                } ?: emptyList()
                val bufs: List<GlesMeshBuffer>
                var ownedFacesMask: BooleanArray? = null
                if (needsDedicatedGpuBody) {
                    val maxBoneIdx = (bodyPlan.boneCount - 1).coerceAtLeast(0)
                    val dedicatedMorphBufs = bodyPlan.faces
                        .filter { AvatarBodyMesh.isMorphableFaceIndex(it.faceIndex) }
                        .flatMap { f ->
                            GlesGeometryBuilder.uploadRiggedFaces(
                                face = f,
                                maxBoneIndex = maxBoneIdx,
                                dynamicUsage = true,
                                isEs3 = isEs3,
                                scratchPool = sharedPool.geometryScratchPool,
                                supportsUintIndices = supportsUintIndices,
                                retainWireframeIndices = retainWireframe,
                            )
                        }
                    val split = SplitAvatarBodyOwnership.assembleSplitBody(
                        sharedNeutralFaces = sharedNeutralBufs,
                        dedicatedMorphableFaces = dedicatedMorphBufs,
                        faceIndexOf = { it.faceIndex },
                    )
                    if (split != null) {
                        bufs = split.faces
                        ownedFacesMask = split.ownedFaces
                    } else {
                        for (b in dedicatedMorphBufs) b.destroy()
                        bufs = bodyPlan.faces.flatMap { f ->
                            GlesGeometryBuilder.uploadRiggedFaces(
                                face = f,
                                maxBoneIndex = maxBoneIdx,
                                dynamicUsage = true,
                                isEs3 = isEs3,
                                scratchPool = sharedPool.geometryScratchPool,
                                supportsUintIndices = supportsUintIndices,
                                retainWireframeIndices = retainWireframe,
                            )
                        }
                    }
                } else {
                    bufs = sharedNeutralBufs
                }
                if (bufs.isNotEmpty()) {
                    val hasRiggedFace = bufs.any { it.isRigged }
                    val fallbackAvatarHalf = Vec3(0.35f, 0.35f, (o.scale.z * 0.5f).coerceIn(0.4f, 2.2f))
                    val initialAvatarHalf = computeGlesInitialPosedHalfExtents(
                        jointBounds = AvatarBodyMesh.JOINT_BOUNDS,
                        skin = skin,
                        pose = pose,
                        flattenBonePalette = { s, p ->
                            avatarTracker.flattenBonePalette(s, p, initialPaletteScratch).also { initialPaletteScratch = it }
                        },
                        boundsScratch = posedBoundsScratch,
                        fallback = fallbackAvatarHalf,
                    )
                    return GlesDrawnObject(
                        localId = o.localId,
                        signature = sig,
                        faces = bufs,
                        apps = bufs.map { o.textures?.face(it.faceIndex) },
                        ownsFaces = needsDedicatedGpuBody && ownedFacesMask == null,
                        ownedFaces = ownedFacesMask,
                        ownerAvatarLocalId = o.localId,
                        jointBounds = AvatarBodyMesh.JOINT_BOUNDS,
                        isGpuSkinned = hasRiggedFace,
                        boneCount = if (hasRiggedFace) bodyPlan.boneCount else 0,
                        isSelfAvatar = isSelfAv,
                        geometryKind = "AvatarBody",
                        localHalfExtents = initialAvatarHalf,
                    ).also { drawnObj ->
                        val _ = updateRiggedPose(drawnObj, skin, pose, bindFaces)
                        drawnObj.appliedPoseRevision = poseRev
                        drawnObj.appliedVertexMorphRevision = morphRev
                        drawnObj.appliedVertexMorphs = vertexMorphs
                    }
                }
            }

            is GlesRiggedSkinningPlan.PerFaceCompacted -> {
                if (bodyPlan.allFacesCompacted) {
                    val compactedFaces = bodyPlan.compactedFaces.map { it!! }
                    val maxCompactedIdx =
                        ((compactedFaces.maxOfOrNull { it.activeJointIndices.size } ?: 1) - 1)
                            .coerceAtLeast(
                                0,
                            )
                    val cacheKey = GlesRiggedMeshCacheKey(
                        assetId = SharedGeometryKey.RiggedMesh.AVATAR_BODY_MESH_ASSET_ID,
                        lod = SharedGeometryKey.RiggedMesh.AVATAR_BODY_LOD,
                        maxBoneIndex = maxCompactedIdx,
                        maxBonesLimit = maxBonesSupported,
                        isEs3 = isEs3,
                    )
                    val cachedBufs = riggedMeshCache[cacheKey]
                    val cachedActiveJoints = riggedCompactedActiveJoints[cacheKey]
                    val sharedNeutralBufs: List<GlesMeshBuffer>
                    val sharedNeutralActiveJoints: List<IntArray?>
                    if (cachedBufs != null && cachedActiveJoints != null && cachedActiveJoints.size == cachedBufs.size) {
                        sharedNeutralBufs = cachedBufs
                        sharedNeutralActiveJoints = cachedActiveJoints
                    } else {
                        val neutralPlan = if (bindFaces === AvatarBodyMesh.FACES) {
                            compactedFaces
                        } else {
                            val neutralCompactedPlan = planGlesAvatarBodySkinning(
                                canGpuSkin = canGpuSkin,
                                maxBonesSupported = maxBonesSupported,
                                faces = AvatarBodyMesh.FACES,
                            ) as? GlesRiggedSkinningPlan.PerFaceCompacted
                            neutralCompactedPlan?.compactedFaces?.mapNotNull { it } ?: compactedFaces
                        }
                        sharedNeutralBufs =
                            uploadRiggedShared(
                                assetId = SharedGeometryKey.RiggedMesh.AVATAR_BODY_MESH_ASSET_ID,
                                lod = SharedGeometryKey.RiggedMesh.AVATAR_BODY_LOD,
                                faces = neutralPlan.map { it.face },
                                maxBoneIndex = maxCompactedIdx,
                                maxBonesLimit = maxBonesSupported,
                                isEs3 = isEs3,
                            )
                        sharedNeutralActiveJoints =
                            sharedNeutralBufs.map { b ->
                                neutralPlan
                                    .firstOrNull { it.face.faceIndex == b.faceIndex }
                                    ?.activeJointIndices
                            }
                        if (sharedNeutralBufs.isNotEmpty()) {
                            riggedMeshCache[cacheKey] = sharedNeutralBufs
                            riggedCompactedActiveJoints[cacheKey] = sharedNeutralActiveJoints
                        }
                    }
                    val bufs: List<GlesMeshBuffer>
                    val activeJoints: List<IntArray?>
                    var ownedFacesMask: BooleanArray? = null
                    if (needsDedicatedGpuBody) {
                        val dedicatedMorphBufs = compactedFaces
                            .filter { AvatarBodyMesh.isMorphableFaceIndex(it.face.faceIndex) }
                            .flatMap { cf ->
                                GlesGeometryBuilder.uploadRiggedFaces(
                                    face = cf.face,
                                    maxBoneIndex = maxCompactedIdx,
                                    dynamicUsage = true,
                                    isEs3 = isEs3,
                                    scratchPool = sharedPool.geometryScratchPool,
                                    supportsUintIndices = supportsUintIndices,
                                    retainWireframeIndices = retainWireframe,
                                )
                            }
                        val split = SplitAvatarBodyOwnership.assembleSplitBody(
                            sharedNeutralFaces = sharedNeutralBufs,
                            dedicatedMorphableFaces = dedicatedMorphBufs,
                            faceIndexOf = { it.faceIndex },
                        )
                        if (split != null && split.faces.size == sharedNeutralActiveJoints.size) {
                            bufs = split.faces
                            ownedFacesMask = split.ownedFaces
                            activeJoints = List(bufs.size) { idx ->
                                if (split.ownedFaces[idx]) {
                                    compactedFaces
                                        .firstOrNull { it.face.faceIndex == bufs[idx].faceIndex }
                                        ?.activeJointIndices
                                        ?: sharedNeutralActiveJoints[idx]
                                } else {
                                    sharedNeutralActiveJoints[idx]
                                }
                            }
                        } else {
                            for (b in dedicatedMorphBufs) b.destroy()
                            bufs = compactedFaces.flatMap { cf ->
                                GlesGeometryBuilder.uploadRiggedFaces(
                                    face = cf.face,
                                    maxBoneIndex = maxCompactedIdx,
                                    dynamicUsage = true,
                                    isEs3 = isEs3,
                                    scratchPool = sharedPool.geometryScratchPool,
                                    supportsUintIndices = supportsUintIndices,
                                    retainWireframeIndices = retainWireframe,
                                )
                            }
                            activeJoints = bufs.map { b ->
                                compactedFaces
                                    .firstOrNull { it.face.faceIndex == b.faceIndex }
                                    ?.activeJointIndices
                            }
                        }
                    } else {
                        bufs = sharedNeutralBufs
                        activeJoints = sharedNeutralActiveJoints
                    }
                    if (bufs.isNotEmpty()) {
                        val boneCounts = IntArray(bufs.size) { idx -> activeJoints[idx]?.size ?: 0 }
                        val fallbackAvatarHalf = Vec3(0.35f, 0.35f, (o.scale.z * 0.5f).coerceIn(0.4f, 2.2f))
                        val initialAvatarHalf = computeGlesInitialPosedHalfExtents(
                            jointBounds = AvatarBodyMesh.JOINT_BOUNDS,
                            skin = skin,
                            pose = pose,
                            flattenBonePalette = { s, p ->
                                avatarTracker.flattenBonePalette(s, p, initialPaletteScratch).also { initialPaletteScratch = it }
                            },
                            boundsScratch = posedBoundsScratch,
                            fallback = fallbackAvatarHalf,
                        )
                        return GlesDrawnObject(
                            localId = o.localId,
                            signature = sig,
                            faces = bufs,
                            apps = bufs.map { o.textures?.face(it.faceIndex) },
                            ownsFaces = needsDedicatedGpuBody && ownedFacesMask == null,
                            ownedFaces = ownedFacesMask,
                            ownerAvatarLocalId = o.localId,
                            jointBounds = AvatarBodyMesh.JOINT_BOUNDS,
                            isGpuSkinned = bufs.any { it.isRigged },
                            boneCount = boneCounts.maxOrNull() ?: 0,
                            faceActiveJoints = activeJoints,
                            faceBoneCounts = boneCounts,
                            isSelfAvatar = isSelfAv,
                            geometryKind = "AvatarBody",
                            localHalfExtents = initialAvatarHalf,
                        ).also { drawnObj ->
                            val _ = updateRiggedPose(drawnObj, skin, pose, bindFaces)
                            drawnObj.appliedPoseRevision = poseRev
                            drawnObj.appliedVertexMorphRevision = morphRev
                            drawnObj.appliedVertexMorphs = vertexMorphs
                        }
                    }
                }
            }

            is GlesRiggedSkinningPlan.MeshCompacted,
            GlesRiggedSkinningPlan.CpuOnly,
            -> Unit
        }
        val bufs =
            AvatarBodyMesh.skinFor(pose, vertexMorphs).flatMap {
                GlesGeometryBuilder.uploadStaticFaces(
                    it,
                    dynamicUsage = true,
                    isEs3 = isEs3,
                    supportsUintIndices = supportsUintIndices,
                    retainWireframeIndices = retainWireframe,
                )
            }
        if (bufs.isEmpty()) return null
        val fallbackAvatarHalf = Vec3(0.35f, 0.35f, (o.scale.z * 0.5f).coerceIn(0.4f, 2.2f))
        var initialPosedCenter: Vec3? = null
        val initialAvatarHalf = computeGlesInitialPosedHalfExtents(
            jointBounds = AvatarBodyMesh.COMPACTED_JOINT_BOUNDS,
            skin = AvatarBodyMesh.SKIN,
            pose = pose,
            flattenBonePalette = { s, p ->
                avatarTracker.flattenCompactedBonePalette(
                    s,
                    p,
                    AvatarBodyMesh.COMPACTED_MESH.activeJointIndices,
                    initialPaletteScratch,
                ).also { initialPaletteScratch = it }
            },
            boundsScratch = posedBoundsScratch,
            fallback = fallbackAvatarHalf,
            onPosedBoundsEvaluated = { cx, cy, cz, _, _, _ ->
                if (cx.isFinite() && cy.isFinite() && cz.isFinite()) {
                    initialPosedCenter = Vec3(cx, cy, cz)
                }
            },
        )
        return GlesDrawnObject(
            localId = o.localId,
            signature = sig,
            faces = bufs,
            apps = bufs.map { o.textures?.face(it.faceIndex) },
            ownsFaces = true,
            ownerAvatarLocalId = o.localId,
            jointBounds = AvatarBodyMesh.COMPACTED_JOINT_BOUNDS,
            isSelfAvatar = isSelfAv,
            geometryKind = "AvatarBody",
            localHalfExtents = initialAvatarHalf,
        ).also {
            initialPosedCenter?.let { c ->
                it.localPosedCenter[0] = c.x
                it.localPosedCenter[1] = c.y
                it.localPosedCenter[2] = c.z
                it.hasLocalPosedCenter = true
            }
            it.appliedPoseRevision = poseRev
            it.appliedVertexMorphRevision = morphRev
            it.appliedVertexMorphs = vertexMorphs
        }
    }

    val s = o.sculpt
    if (s != null && s.kind == SculptKind.MESH) {
        val chosenLod = lod ?: "high_lod"
        val mask = Geometry.mirrorMask(o.scale.x, o.scale.y, o.scale.z)
        val animeshRoot = session.scene.animeshRoot(o)
        val isAnimesh = animeshRoot != null
        val animeshRootId = animeshRoot?.localId
        // Pure static world meshes (non-attachment, non-Animesh) can upload straight from
        // local/shared pool without touching MeshFetcher or disk cache.
        if (ownerAv == null && !isAnimesh) {
            val planarKey = PlanarUvProjector.cacheKey(o.textures, o.scale)
            val bufs =
                uploadCachedMesh(s.assetId, chosenLod, mask, planarKey, isEs3) {
                    meshes.request(s.assetId, preferredLod = chosenLod, highPriority = false)
                    meshes.peekNonBlocking(s.assetId, chosenLod)?.faces?.let { raw ->
                        val mirrored = if (mask != 0) raw.map { Geometry.mirrorFace(it, mask) } else raw
                        PlanarUvProjector.applyIfNeeded(mirrored, o.scale, o.textures)
                    }
                } ?: return null
            if (bufs.isEmpty()) return null
            return GlesDrawnObject(
                localId = o.localId,
                signature = sig,
                faces = bufs,
                apps = bufs.map { o.textures?.face(it.faceIndex) },
                ownsFaces = false,
                ownerAvatarLocalId = null,
                isBodyAttachment = attachRoot != null,
                isSelfAttachment = isSelfAtt,
                attachmentPointName = attName,
                meshAssetId = s.assetId.toString(),
                meshLod = chosenLod,
                geometryKind = "LLMesh",
            )
        }
        val highPrio = auroraSettings.progressiveAvatarStreaming && ownerAv != null
        meshes.request(s.assetId, preferredLod = chosenLod, highPriority = highPrio)
        val decoded = meshes.peekNonBlocking(s.assetId, chosenLod) ?: return null
        val skin = decoded.skin
        if (skin != null && decoded.faces.any { it.isRigged }) {
            val boneCount = skin.jointNames.size
            val skinningPlan =
                planGlesRiggedMeshSkinning(
                    faces = decoded.faces,
                    skinJointCount = boneCount,
                    canGpuSkin = canGpuSkin,
                    maxBonesSupported = maxBonesSupported,
                )
            val initialPose =
                if (isAnimesh) {
                    avatarTracker.animeshPoseFor(animeshRootId!!)
                        ?: AvatarRig.computeAnimeshPose()
                } else {
                    avatarTracker.poseFor(ownerAv!!.localId) ?: AvatarRig.computePose(ownerAv.scale.z)
                }
            val initialPoseRev =
                if (isAnimesh) {
                    avatarTracker.animeshPoseRevision(animeshRootId!!)
                } else {
                    avatarTracker.stateFor(ownerAv!!.localId)?.poseRevision ?: -1L
                }

            val bufs: List<GlesMeshBuffer>
            var meshActiveJoints: IntArray? = null
            var faceActiveJoints: List<IntArray?>? = null
            var faceBoneCounts: IntArray? = null
            var cpuSkinningFaces: List<MeshFace?>? = null
            var effectiveBoneCount = 0
            var ownsFaces = true

            when (skinningPlan) {
                is GlesRiggedSkinningPlan.DirectGpu -> {
                    val cacheKey = GlesRiggedMeshCacheKey(
                        assetId = s.assetId,
                        lod = chosenLod,
                        maxBoneIndex = skinningPlan.boneCount - 1,
                        maxBonesLimit = maxBonesSupported,
                        isEs3 = isEs3,
                    )
                    bufs = riggedMeshCache.getOrPut(cacheKey) {
                        uploadRiggedShared(
                            s.assetId,
                            chosenLod,
                            skinningPlan.faces,
                            skinningPlan.boneCount - 1,
                            maxBonesSupported,
                            isEs3,
                        )
                    } ?: emptyList()
                    effectiveBoneCount = skinningPlan.boneCount
                    ownsFaces = false
                }

                is GlesRiggedSkinningPlan.MeshCompacted -> {
                    val compactedMesh = skinningPlan.compacted
                    val maxCompactedIdx = (compactedMesh.boneCount - 1).coerceAtLeast(0)
                    val cacheKey = GlesRiggedMeshCacheKey(
                        assetId = s.assetId,
                        lod = chosenLod,
                        maxBoneIndex = maxCompactedIdx,
                        maxBonesLimit = maxBonesSupported,
                        isEs3 = isEs3,
                        meshLevelCompacted = true,
                    )
                    val cachedBufs = riggedMeshCache[cacheKey]
                    val cachedMeshJoints = riggedMeshCompactedActiveJoints[cacheKey]
                    val activeJoints: IntArray
                    if (cachedBufs != null && cachedMeshJoints != null) {
                        bufs = cachedBufs
                        activeJoints = cachedMeshJoints
                    } else {
                        bufs =
                            uploadRiggedShared(
                                assetId = s.assetId,
                                lod = chosenLod,
                                faces = compactedMesh.faces,
                                maxBoneIndex = maxCompactedIdx,
                                maxBonesLimit = maxBonesSupported,
                                isEs3 = isEs3,
                            )
                        activeJoints = compactedMesh.activeJointIndices
                        if (bufs.isNotEmpty()) {
                            riggedMeshCache[cacheKey] = bufs
                            riggedMeshCompactedActiveJoints[cacheKey] = activeJoints
                        }
                    }
                    meshActiveJoints = activeJoints
                    effectiveBoneCount = activeJoints.size
                    ownsFaces = false
                }

                is GlesRiggedSkinningPlan.PerFaceCompacted -> {
                    val compacted = skinningPlan.compactedFaces
                    if (skinningPlan.allFacesCompacted) {
                        val compactedFaces = compacted.map { it!! }
                        val maxCompactedIdx =
                            ((compactedFaces.maxOfOrNull { it.activeJointIndices.size } ?: 1) - 1)
                                .coerceAtLeast(
                                    0,
                                )
                        val cacheKey = GlesRiggedMeshCacheKey(
                            assetId = s.assetId,
                            lod = chosenLod,
                            maxBoneIndex = maxCompactedIdx,
                            maxBonesLimit = maxBonesSupported,
                            isEs3 = isEs3,
                        )
                        val cachedBufs = riggedMeshCache[cacheKey]
                        val cachedActiveJoints = riggedCompactedActiveJoints[cacheKey]
                        val activeList: List<IntArray?>
                        if (cachedBufs != null && cachedActiveJoints != null && cachedActiveJoints.size == cachedBufs.size) {
                            bufs = cachedBufs
                            activeList = cachedActiveJoints
                        } else {
                            bufs =
                                uploadRiggedShared(
                                    assetId = s.assetId,
                                    lod = chosenLod,
                                    faces = compactedFaces.map { it.face },
                                    maxBoneIndex = maxCompactedIdx,
                                    maxBonesLimit = maxBonesSupported,
                                    isEs3 = isEs3,
                                )
                            activeList =
                                bufs.map { b ->
                                    compactedFaces
                                        .firstOrNull { it.face.faceIndex == b.faceIndex }
                                        ?.activeJointIndices
                                }
                            if (bufs.isNotEmpty()) {
                                riggedMeshCache[cacheKey] = bufs
                                riggedCompactedActiveJoints[cacheKey] = activeList
                            }
                        }
                        faceActiveJoints = activeList
                        faceBoneCounts = IntArray(bufs.size) { idx -> activeList[idx]?.size ?: 0 }
                        effectiveBoneCount = faceBoneCounts.maxOrNull() ?: 0
                        ownsFaces = false
                    } else {
                        val pal = MeshSkinner.palette(skin, initialPose)
                        val builtBufs = ArrayList<GlesMeshBuffer>(decoded.faces.size)
                        val activeList = ArrayList<IntArray?>(decoded.faces.size)
                        val cpuFaces = ArrayList<MeshFace?>(decoded.faces.size)
                        for (idx in decoded.faces.indices) {
                            val comp = compacted[idx]
                            if (comp != null) {
                                val uploaded =
                                    GlesGeometryBuilder.uploadRiggedFaces(
                                        comp.face,
                                        (comp.activeJointIndices.size - 1).coerceAtLeast(0),
                                        isEs3 = isEs3,
                                        supportsUintIndices = supportsUintIndices,
                                        retainWireframeIndices = retainWireframe,
                                    )
                                for (buf in uploaded) {
                                    builtBufs += buf
                                    activeList += comp.activeJointIndices
                                    cpuFaces += null
                                }
                            } else {
                                for (subFace in GlesGeometryBuilder.prepareFacesForUpload(decoded.faces[idx], supportsUintIndices)) {
                                    val uploaded =
                                        GlesGeometryBuilder.uploadStatic(
                                            MeshSkinner.skinFace(subFace, skin, initialPose, pal),
                                            dynamicUsage = true,
                                            isEs3 = isEs3,
                                            supportsUintIndices = supportsUintIndices,
                                            retainWireframeIndices = retainWireframe,
                                        )
                                    if (uploaded != null) {
                                        builtBufs += uploaded
                                        activeList += null
                                        cpuFaces += subFace
                                    }
                                }
                            }
                        }
                        bufs = builtBufs
                        faceActiveJoints = activeList
                        faceBoneCounts = IntArray(builtBufs.size) { idx -> activeList[idx]?.size ?: 0 }
                        cpuSkinningFaces = selectGlesCpuSkinningFaces(cpuFaces)
                        effectiveBoneCount = faceBoneCounts.maxOrNull() ?: 0
                    }
                }

                GlesRiggedSkinningPlan.CpuOnly -> {
                    val pal = MeshSkinner.palette(skin, initialPose)
                    val builtBufs = ArrayList<GlesMeshBuffer>(decoded.faces.size)
                    val cpuFaces = ArrayList<MeshFace?>(decoded.faces.size)
                    for (rawFace in decoded.faces) {
                        for (face in GlesGeometryBuilder.prepareFacesForUpload(rawFace, supportsUintIndices)) {
                            val uploaded =
                                GlesGeometryBuilder.uploadStatic(
                                    MeshSkinner.skinFace(face, skin, initialPose, pal),
                                    dynamicUsage = true,
                                    isEs3 = isEs3,
                                    supportsUintIndices = supportsUintIndices,
                                    retainWireframeIndices = retainWireframe,
                                )
                            if (uploaded != null) {
                                builtBufs += uploaded
                                cpuFaces += face
                            }
                        }
                    }
                    bufs = builtBufs
                    cpuSkinningFaces = selectGlesCpuSkinningFaces(cpuFaces)
                }
            }
            if (bufs.isEmpty()) return null
            val hasGpuSkinnedFace = bufs.any { it.isRigged }
            val jointBounds = decoded.jointBounds
            var initialPosedCullRadius = 0f
            var initialPosedCenter: Vec3? = null
            val initialHalfExtents = computeGlesInitialPosedHalfExtents(
                jointBounds = jointBounds,
                skin = skin,
                pose = initialPose,
                flattenBonePalette = { sk, p ->
                    avatarTracker.flattenBonePalette(sk, p, initialPaletteScratch).also { initialPaletteScratch = it }
                },
                boundsScratch = posedBoundsScratch,
                onPosedBoundsEvaluated = { cx, cy, cz, hx, hy, hz ->
                    if (cx.isFinite() && cy.isFinite() && cz.isFinite()) {
                        initialPosedCenter = Vec3(cx, cy, cz)
                    }
                    if (isAnimesh) {
                        initialPosedCullRadius = SharedAvatarPoseCoordinator.conservativeBoundingSphereRadius(
                            cx,
                            cy,
                            cz,
                            hx,
                            hy,
                            hz,
                        )
                    }
                },
            )
            return GlesDrawnObject(
                localId = o.localId,
                signature = sig,
                faces = bufs,
                apps = bufs.map { o.textures?.face(it.faceIndex) },
                ownsFaces = ownsFaces,
                isRiggedAttachment = ownerAv != null && !isAnimesh,
                isAnimesh = isAnimesh,
                animeshRootLocalId = animeshRootId,
                ownerAvatarLocalId = ownerAv?.localId,
                riggedSkin = skin,
                jointBounds = jointBounds,
                cpuSkinningFaces = cpuSkinningFaces,
                isGpuSkinned = hasGpuSkinnedFace,
                boneCount = if (hasGpuSkinnedFace) effectiveBoneCount else 0,
                meshActiveJoints = meshActiveJoints,
                faceActiveJoints = faceActiveJoints,
                faceBoneCounts = faceBoneCounts,
                isBodyAttachment = attachRoot != null,
                isSelfAttachment = isSelfAtt,
                attachmentPointName = attName,
                meshAssetId = s.assetId.toString(),
                meshLod = chosenLod,
                geometryKind = "LLMesh",
                localHalfExtents = initialHalfExtents,
            ).also { drawnObj ->
                drawnObj.posedCullRadius = initialPosedCullRadius
                initialPosedCenter?.let { c ->
                    drawnObj.localPosedCenter[0] = c.x
                    drawnObj.localPosedCenter[1] = c.y
                    drawnObj.localPosedCenter[2] = c.z
                    drawnObj.hasLocalPosedCenter = true
                }
                if (hasGpuSkinnedFace) {
                    val _ = updateRiggedPose(drawnObj, skin, initialPose, null)
                }
                drawnObj.appliedPoseRevision = initialPoseRev
            }
        }
        val planarKey = PlanarUvProjector.cacheKey(o.textures, o.scale)
        val bufs =
            uploadCachedMesh(s.assetId, chosenLod, mask, planarKey, isEs3) {
                val mirrored = if (mask != 0) decoded.faces.map { Geometry.mirrorFace(it, mask) } else decoded.faces
                PlanarUvProjector.applyIfNeeded(mirrored, o.scale, o.textures)
            } ?: return null
        if (bufs.isEmpty()) return null
        return GlesDrawnObject(
            localId = o.localId,
            signature = sig,
            faces = bufs,
            apps = bufs.map { o.textures?.face(it.faceIndex) },
            ownsFaces = false,
            ownerAvatarLocalId = ownerAv?.localId,
            isBodyAttachment = attachRoot != null,
            isSelfAttachment = isSelfAtt,
            attachmentPointName = attName,
            meshAssetId = s.assetId.toString(),
            meshLod = chosenLod,
            geometryKind = "LLMesh",
        )
    }

    if (s != null && s.kind == SculptKind.SCULPT) {
        val mask = Geometry.mirrorMask(o.scale.x, o.scale.y, o.scale.z)
        val gridSize = MeshLod.sculptGridForLodName(lod)
        val planarKey = PlanarUvProjector.cacheKey(o.textures, o.scale)
        val key = SharedGeometryKey.Sculpt(s.assetId, s.type, mask, gridSize, planarKey)
        val bufs =
            sculptCache[key] ?: uploadFromSharedOrBuild(key, isEs3) {
                if (!sculpts.request(s.assetId)) return@uploadFromSharedOrBuild null
                val img = sculpts.peek(s.assetId) ?: return@uploadFromSharedOrBuild null
                val built = Sculpt.build(img, s.type, maxGrid = gridSize)
                val mirrored = listOf(if (mask != 0) Geometry.mirrorFace(built, mask) else built)
                PlanarUvProjector.applyIfNeeded(mirrored, o.scale, o.textures)
            }?.also { sculptCache[key] = it } ?: return null
        if (bufs.isEmpty()) return null
        return GlesDrawnObject(
            localId = o.localId,
            signature = sig,
            faces = bufs,
            apps = bufs.map { o.textures?.face(it.faceIndex) },
            ownsFaces = false,
            ownerAvatarLocalId = ownerAv?.localId,
            isBodyAttachment = attachRoot != null,
            isSelfAttachment = isSelfAtt,
            attachmentPointName = attName,
            meshAssetId = s.assetId.toString(),
            meshLod = lod,
            geometryKind = "Sculpt",
        )
    }

    if (PCode.isFoliage(o.pcode)) {
        val mask = Geometry.mirrorMask(o.scale.x, o.scale.y, o.scale.z)
        val detailTier = MeshLod.detailFromName(lod) ?: 3
        val species = FoliageMeshGenerator.normalizedSpeciesId(o.pcode, o.treeSpecies)
        val terrainKey = FoliageMeshGenerator.terrainConformanceKey(o, session.heightmap)
        val sharedKey = SharedGeometryKey.Foliage(o.pcode, species, detailTier, mask, terrainKey)
        val bufs =
            foliageCache[sharedKey] ?: uploadFromSharedOrBuild(sharedKey, isEs3) {
                val raw = FoliageMeshGenerator.build(o, detailTier = detailTier, heightmap = session.heightmap)
                if (raw.isEmpty()) {
                    null
                } else if (mask != 0) {
                    raw.map { Geometry.mirrorFace(it, mask) }
                } else {
                    raw
                }
            }?.also { foliageCache[sharedKey] = it } ?: return null
        if (bufs.isEmpty()) return null
        return GlesDrawnObject(
            localId = o.localId,
            signature = sig,
            faces = bufs,
            apps = bufs.map { FoliageMeshGenerator.defaultFaceAppearance(o, it.faceIndex) },
            ownsFaces = false,
            ownerAvatarLocalId = ownerAv?.localId,
            isBodyAttachment = attachRoot != null,
            isSelfAttachment = isSelfAtt,
            attachmentPointName = attName,
            meshLod = lod,
            geometryKind = if (o.isTree) "Tree" else "Grass",
        )
    }

    if (o.pcode != PCode.PRIM) return null
    val mask = Geometry.mirrorMask(o.scale.x, o.scale.y, o.scale.z)
    val detail = MeshLod.primDetailForLodName(lod)
    val planarKey = PlanarUvProjector.cacheKey(o.textures, o.scale)
    if (o.flexible != null) {
        val flexKey = SharedGeometryKey.Prim(o.params, mask, detail, planarKey)
        val baseFaces =
            sharedPool.getOrPutFaces(flexKey) {
                PlanarUvProjector.applyIfNeeded(
                    PrimVolume.build(o.params, detail = detail).faces.map { if (mask != 0) Geometry.mirrorFace(it, mask) else it },
                    o.scale,
                    o.textures,
                )
            } ?: return null
        val preparedFlexFaces = baseFaces.flatMap { GlesGeometryBuilder.prepareFacesForUpload(it, supportsUintIndices) }
        val bufs =
            preparedFlexFaces.mapNotNull {
                GlesGeometryBuilder.uploadStatic(
                    it,
                    dynamicUsage = true,
                    isEs3 = isEs3,
                    scratchPool = sharedPool.geometryScratchPool,
                    supportsUintIndices = supportsUintIndices,
                    retainWireframeIndices = retainWireframe,
                )
            }
        sharedPool.consumeGeometryAfterGpuUpload(flexKey, keepCpuFacesForSkinning = false)
        if (bufs.isEmpty()) return null
        return GlesDrawnObject(
            localId = o.localId,
            signature = sig,
            faces = bufs,
            apps = bufs.map { o.textures?.face(it.faceIndex) },
            ownsFaces = true,
            baseFlexMesh = preparedFlexFaces,
            ownerAvatarLocalId = ownerAv?.localId,
            isBodyAttachment = attachRoot != null,
            isSelfAttachment = isSelfAtt,
            attachmentPointName = attName,
            meshLod = lod,
            geometryKind = "Prim",
        )
    }

    val cacheKey = PrimCacheKey(o.params, mask, detail, planarKey)
    val bufs =
        primCache[cacheKey] ?: uploadFromSharedOrBuild(SharedGeometryKey.Prim(o.params, mask, detail, planarKey), isEs3) {
            PlanarUvProjector.applyIfNeeded(
                PrimVolume.build(o.params, detail = detail).faces.map { if (mask != 0) Geometry.mirrorFace(it, mask) else it },
                o.scale,
                o.textures,
            )
        }?.also { primCache[cacheKey] = it } ?: return null
    if (bufs.isEmpty()) return null
    return GlesDrawnObject(
        localId = o.localId,
        signature = sig,
        faces = bufs,
        apps = bufs.map { o.textures?.face(it.faceIndex) },
        ownsFaces = false,
        ownerAvatarLocalId = ownerAv?.localId,
        isBodyAttachment = attachRoot != null,
        isSelfAttachment = isSelfAtt,
        attachmentPointName = attName,
        meshLod = lod,
        geometryKind = "Prim",
    )
}

internal fun GlesWorldRenderer.uploadFromSharedOrBuild(
    sharedKey: SharedGeometryKey,
    isEs3: Boolean,
    supportsUintIndices: Boolean = glContext.supportsUintIndices,
    cpuFacesProvider: () -> List<MeshFace>?,
): List<GlesMeshBuffer>? {
    val retainWireframe = renderDebugFilter.showWireframe
    val entry = sharedPool.getGeometry(sharedKey)
    if (entry != null) {
        val existingPacked = entry.currentGlesPacked()
        if (existingPacked != null &&
            existingPacked.all {
                (it.vertexCount <= GlesGeometryBuilder.MAX_USHORT_VERTICES && !it.useUintIndices) ||
                    (it.useUintIndices && supportsUintIndices)
            }
        ) {
            sharedPool.recordPackedHit()
            val uploaded =
                existingPacked.mapNotNull {
                    GlesGeometryBuilder.uploadPacked(
                        it,
                        dynamicUsage = false,
                        isEs3 = isEs3,
                        retainWireframeIndices = retainWireframe,
                    )
                }
            sharedPool.consumeGeometryAfterGpuUpload(sharedKey, keepCpuFacesForSkinning = false)
            return uploaded
        }
        if (sharedPool.isBackendSwapPinned) {
            val packed =
                entry.faces.flatMap {
                    GlesGeometryBuilder.packStaticFaces(it, isEs3 = isEs3, supportsUintIndices = supportsUintIndices)
                }
            sharedPool.attachGlesPacked(sharedKey, entry.faces, packed)
            return packed.mapNotNull {
                GlesGeometryBuilder.uploadPacked(
                    it,
                    dynamicUsage = false,
                    isEs3 = isEs3,
                    retainWireframeIndices = retainWireframe,
                )
            }
        }
        val uploaded =
            entry.faces.flatMap {
                GlesGeometryBuilder.uploadStaticFaces(
                    it,
                    dynamicUsage = false,
                    isEs3 = isEs3,
                    scratchPool = sharedPool.geometryScratchPool,
                    supportsUintIndices = supportsUintIndices,
                    retainWireframeIndices = retainWireframe,
                )
            }
        sharedPool.consumeGeometryAfterGpuUpload(sharedKey, keepCpuFacesForSkinning = false)
        return uploaded
    }
    val faces = cpuFacesProvider() ?: return null
    if (sharedPool.isBackendSwapPinned) {
        val packed =
            faces.flatMap {
                GlesGeometryBuilder.packStaticFaces(it, isEs3 = isEs3, supportsUintIndices = supportsUintIndices)
            }
        sharedPool.putGeometry(sharedKey, faces, glesPacked = packed)
        return packed.mapNotNull {
            GlesGeometryBuilder.uploadPacked(
                it,
                dynamicUsage = false,
                isEs3 = isEs3,
                retainWireframeIndices = retainWireframe,
            )
        }
    }
    return faces.flatMap {
        GlesGeometryBuilder.uploadStaticFaces(
            it,
            dynamicUsage = false,
            isEs3 = isEs3,
            scratchPool = sharedPool.geometryScratchPool,
            supportsUintIndices = supportsUintIndices,
            retainWireframeIndices = retainWireframe,
        )
    }
}

internal fun GlesWorldRenderer.uploadCachedMesh(
    assetId: UUID,
    lod: String,
    mask: Int,
    planarKey: PlanarUvCacheKey?,
    isEs3: Boolean,
    cpuFacesProvider: () -> List<MeshFace>?,
): List<GlesMeshBuffer>? {
    val key = MeshCacheKey(assetId, lod, mask, planarKey)
    meshCache[key]?.let { return it }
    val uploaded =
        uploadFromSharedOrBuild(
            SharedGeometryKey.Mesh(assetId, lod, mask, planarKey),
            isEs3,
            glContext.supportsUintIndices,
            cpuFacesProvider,
        )
            ?: return null
    meshCache[key] = uploaded
    return uploaded
}

internal fun GlesWorldRenderer.uploadRiggedShared(
    assetId: UUID,
    lod: String,
    faces: List<MeshFace>,
    maxBoneIndex: Int,
    maxBonesLimit: Int,
    isEs3: Boolean,
    supportsUintIndices: Boolean = glContext.supportsUintIndices,
): List<GlesMeshBuffer> {
    val retainWireframe = renderDebugFilter.showWireframe
    val key = SharedGeometryKey.RiggedMesh(assetId, lod, maxBoneIndex, maxBonesLimit)
    val entry = sharedPool.getGeometry(key)
    val existingPacked = entry?.currentGlesPacked()
    if (existingPacked != null &&
        existingPacked.all {
            (it.vertexCount <= GlesGeometryBuilder.MAX_USHORT_VERTICES && !it.useUintIndices) ||
                (it.useUintIndices && supportsUintIndices)
        }
    ) {
        sharedPool.recordPackedHit()
        val uploaded =
            existingPacked.mapNotNull {
                GlesGeometryBuilder.uploadPacked(
                    it,
                    dynamicUsage = false,
                    isEs3 = isEs3,
                    retainWireframeIndices = retainWireframe,
                )
            }
        sharedPool.consumeGeometryAfterGpuUpload(key, keepCpuFacesForSkinning = false)
        return uploaded
    }
    if (sharedPool.isBackendSwapPinned) {
        val packed =
            faces.flatMap {
                GlesGeometryBuilder.packRiggedFaces(
                    it,
                    maxBoneIndex,
                    isEs3 = isEs3,
                    supportsUintIndices = supportsUintIndices,
                )
            }
        sharedPool.attachGlesPacked(key, faces, packed)
        return packed.mapNotNull {
            GlesGeometryBuilder.uploadPacked(
                it,
                dynamicUsage = false,
                isEs3 = isEs3,
                retainWireframeIndices = retainWireframe,
            )
        }
    }
    val uploaded =
        faces.flatMap {
            GlesGeometryBuilder.uploadRiggedFaces(
                it,
                maxBoneIndex,
                isEs3 = isEs3,
                scratchPool = sharedPool.geometryScratchPool,
                supportsUintIndices = supportsUintIndices,
                retainWireframeIndices = retainWireframe,
            )
        }
    sharedPool.consumeGeometryAfterGpuUpload(key, keepCpuFacesForSkinning = false)
    return uploaded
}

internal fun GlesWorldRenderer.updateRiggedPose(
    d: GlesDrawnObject,
    skin: LlMesh.MeshSkin,
    pose: AvatarPose,
    rawFaces: List<MeshFace?>?,
): Boolean = updateGlesRiggedPoseInPlace(
    d = d,
    skin = skin,
    pose = pose,
    rawFaces = rawFaces,
    flattenBonePalette = avatarTracker::flattenBonePalette,
    boundsScratch = posedBoundsScratch,
    updateStaticVertices = { buf, face ->
        val _ = GlesGeometryBuilder.updateStaticVertices(
            buf,
            face,
            scratchPool = sharedPool.geometryScratchPool,
        )
    },
    cpuSkinScratch = cpuSkinScratch,
    updateStaticVerticesRaw = glesFlexiVertexUploader,
)

internal fun GlesWorldRenderer.updateObjectTransform(
    d: GlesDrawnObject,
    o: SimObject,
    pos: Vec3,
    rot: Quat,
    ownerAv: SimObject?,
    attachRoot: SimObject?,
    nowNanos: Long? = null,
) {
    updateGlesObjectTransform(
        d = d,
        o = o,
        pos = pos,
        rot = rot,
        ownerAv = ownerAv,
        attachRoot = attachRoot,
        avatarTracker = avatarTracker,
        scene = session.scene,
        attachmentScratch = attachmentTransformScratch,
        txScratch = scratchTx,
        nowNanos = nowNanos,
    )
}

internal fun GlesWorldRenderer.stepDynamicGeometry(
    dt: Float,
    nowNanos: Long,
    skinDistances: WorldRenderOptimization.AvatarSkinDistances = resolveAvatarSkinDistances(),
    maxAvatarDistanceMeters: Float? = null,
    isolatedLocalId: Long? = null,
) {
    val effectsBudget = resolveEffectsBudget()
    val drawCacheInvalidated =
        GlesDynamicGeometryStepper.step(
            drawn = drawn,
            animatedDrawnIds = animatedDrawnIds,
            flexDrawnIds = flexDrawnIds,
            scene = session.scene,
            avatarTracker = avatarTracker,
            dt = dt,
            nowNanos = nowNanos,
            elapsedSeconds = elapsedSeconds,
            updateObjectTransform = { d, o, pos, rot, ownerAv, attachRoot ->
                updateObjectTransform(d, o, pos, rot, ownerAv, attachRoot, nowNanos = nowNanos)
            },
            updateRiggedPose = ::updateRiggedPose,
            updateStaticVertices = { buf, face ->
                val _ = GlesGeometryBuilder.updateStaticVertices(
                    buf,
                    face,
                    scratchPool = sharedPool.geometryScratchPool,
                )
            },
            camPos = camPos,
            maxSkinDistance = skinDistances.cpuDistanceMeters,
            maxGpuSkinDistance = skinDistances.gpuDistanceMeters,
            frustumCuller = frustumCuller,
            frameIndex = flexiFrameCounter++,
            flexiStepDivisor = effectsBudget.flexiStepDivisor,
            maxFlexiDistance = effectsBudget.maxFlexiDistanceMeters,
            maxFlexiUpdatesPerFrame = effectsBudget.maxFlexiUpdatesPerFrame,
            flexiScratch = flexiScratch,
            updateStaticVerticesRaw = glesFlexiVertexUploader,
            ownerTransformCache = ownerTransformCache,
            onDynamicShadowMotion = markSunShadowSceneMotionDirty,
            onTransparentSortDirty = retainedDrawCache::invalidateTransparentSort,
            windDir = SharedFlexiblePrimPolicy.resolveWorldWindDir(latestWeatherFrame),
            cpuSkinScratch = cpuSkinScratch,
            posedBoundsScratch = posedBoundsScratch,
            updateRiggedVertices = { buf, face, maxBoneIndex ->
                val _ = GlesGeometryBuilder.updateRiggedVertices(
                    buffer = buf,
                    face = face,
                    maxBoneIndex = maxBoneIndex,
                    scratchPool = sharedPool.geometryScratchPool,
                )
            },
            maxAvatarDistanceMeters = maxAvatarDistanceMeters,
            isolatedLocalId = isolatedLocalId,
        )
    if (drawCacheInvalidated) retainedDrawCache.invalidate()
}

/**
 * Advances [avatarRevealCoordinator] for tracked avatars currently in [AvatarLoadPhase.LOADING]
 * or [AvatarLoadPhase.REVEALING] without scanning non-avatar objects.
 *
 * Live pulse and vertical reveal-height uniforms are read directly from
 * [SharedAvatarRevealCoordinator.snapshotFor] during drawing; only an actual
 * [AvatarLoadPhase] transition queues the avatar and its owned rigged attachments for a
 * targeted draw-cache patch.
 */
internal fun GlesWorldRenderer.stepAvatarReveals(
    tex: GlesTextureCache,
    outAffectedKeys: MutableSet<RegionObjectKey>,
) {
    avatarRevealCoordinator.copyLoadingOrRevealingAvatarIds(scratchRevealAvatarIds)
    if (scratchRevealAvatarIds.isEmpty()) return

    val nowMs = SharedAvatarRevealCoordinator.monotonicTimeMs()
    val mode = auroraSettings.avatarLoadingSilhouetteMode
    val batterySaver = effectiveBatterySaver
    val governorTier = currentBudget.tier

    for (idx in scratchRevealAvatarIds.indices) {
        val avatarId = scratchRevealAvatarIds[idx]
        val d = drawn[avatarId]
        val o = session.scene.get(avatarId)
        if (d == null || o == null || !o.isAvatar) {
            avatarRevealCoordinator.remove(avatarId)
            continue
        }
        val prevPhase = avatarRevealCoordinator.snapshotFor(avatarId).phase
        val isJelly = d.appliedJellyDoll
        var anyPendingBodyTex = false
        if (prevPhase == AvatarLoadPhase.LOADING && !isJelly) {
            for (i in d.faces.indices) {
                if (d.appliedHidden[i]) continue
                val texId = d.appliedTextureIds[i] ?: continue
                if (tex.peekResident(texId, colorSpace = TextureColorSpace.SRGB) == null) {
                    anyPendingBodyTex = true
                    break
                }
            }
        }
        val nextSnap = avatarRevealCoordinator.updateAvatar(
            avatarLocalId = avatarId,
            nowMs = nowMs,
            worldPosZ = d.worldCenterPos.z,
            avatarScaleZ = o.scale.z,
            hasPendingBodyTextures = anyPendingBodyTex,
            hasPendingRiggedAttachments = avatarId in pendingRiggedAttachmentOwners,
            isJellyDolled = isJelly,
            mode = mode,
            batterySaverEnabled = batterySaver,
            governorTier = governorTier,
        )
        if (nextSnap.phase != prevPhase) {
            val _ = outAffectedKeys.add(RegionObjectKey(0L, avatarId))
            if (prevPhase == AvatarLoadPhase.LOADING || nextSnap.phase == AvatarLoadPhase.LOADING) {
                collectOwnedRiggedAttachments(avatarId, outAffectedKeys)
            }
        }
    }
}

internal inline fun GlesWorldRenderer.rebuildAffectedObjects(
    tex: GlesTextureCache,
    affectedKeys: Set<RegionObjectKey>,
    abortWhenCacheDirty: Boolean,
    commitBatch: (Set<RegionObjectKey>, List<GlesDrawItem<GlesMeshBuffer>>) -> Unit,
) {
    val fogEye = lastCameraPose.eye
    val budget = currentBudget
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    val discardBoost = budget.distantDiscardBoost
    val maxDim = textureFetcher.maxDimension
    val highlightTransparent = renderDebugFilter.highlightTransparent

    scratchBatchReplacedKeys.clear()
    scratchBatchDrawItems.clear()
    scratchExtraAttachmentKeys.clear()
    isRebuildingObjectDrawItems = true
    try {
        for (key in affectedKeys) {
            val isRootRegion = key.regionHandle == 0L
            val d: GlesDrawnObject?
            val sourceScene: app.linkpoint.core.scene.SceneStore?
            if (isRootRegion) {
                d = drawn[key.localId]
                sourceScene = session.scene
            } else {
                d = neighborDrawn[key]
                sourceScene = session.worldRegions.get(key.regionHandle)?.sceneOrNull
            }
            val o = sourceScene?.get(key.localId)
            val isShadowOnly = isRootRegion && reflectionCulling.isShadowOnly(key.localId)
            if (d == null || o == null || (d.hiddenByOcclusion && !isShadowOnly)) {
                pendingTextureIndex.clearObject(key)
                val _ = scratchBatchReplacedKeys.add(key)
                continue
            }
            val prevAvatarPhase = if (isRootRegion && o.isAvatar) avatarRevealCoordinator.snapshotFor(key.localId).phase else null
            scratchObjectDrawItems.clear()
            val _ = buildDrawItemsForObject(
                tex = tex,
                localId = key.localId,
                d = d,
                o = o,
                fogEye = fogEye,
                budget = budget,
                tierPolicy = tierPolicy,
                discardBoost = discardBoost,
                maxDim = maxDim,
                highlightTransparent = highlightTransparent,
                outItems = scratchObjectDrawItems,
                regionHandle = key.regionHandle,
                sourceScene = sourceScene,
                shadowOnly = isShadowOnly,
            )
            if (!isRootRegion) {
                for (i in scratchObjectDrawItems.indices) {
                    if (scratchObjectDrawItems[i].castShadows) {
                        scratchObjectDrawItems[i] = scratchObjectDrawItems[i].copy(castShadows = false)
                    }
                }
            }
            if (abortWhenCacheDirty && retainedDrawCache.isDirty) return
            val _ = scratchBatchReplacedKeys.add(key)
            val _ = scratchBatchDrawItems.addAll(scratchObjectDrawItems)
            if (isRootRegion &&
                prevAvatarPhase == AvatarLoadPhase.LOADING &&
                avatarRevealCoordinator.snapshotFor(key.localId).phase != AvatarLoadPhase.LOADING
            ) {
                collectOwnedRiggedAttachments(key.localId, scratchExtraAttachmentKeys)
            }
        }
        for (i in scratchExtraAttachmentKeys.indices) {
            val attKey = scratchExtraAttachmentKeys[i]
            if (attKey in affectedKeys || attKey in scratchBatchReplacedKeys) continue
            val d = drawn[attKey.localId] ?: continue
            val o = session.scene.get(attKey.localId) ?: continue
            val isShadowOnly = reflectionCulling.isShadowOnly(attKey.localId)
            if (d.hiddenByOcclusion && !isShadowOnly) {
                pendingTextureIndex.clearObject(attKey)
                val _ = scratchBatchReplacedKeys.add(attKey)
                continue
            }
            scratchObjectDrawItems.clear()
            val _ = buildDrawItemsForObject(
                tex = tex,
                localId = attKey.localId,
                d = d,
                o = o,
                fogEye = fogEye,
                budget = budget,
                tierPolicy = tierPolicy,
                discardBoost = discardBoost,
                maxDim = maxDim,
                highlightTransparent = highlightTransparent,
                outItems = scratchObjectDrawItems,
                shadowOnly = isShadowOnly,
            )
            if (abortWhenCacheDirty && retainedDrawCache.isDirty) return
            val _ = scratchBatchReplacedKeys.add(attKey)
            val _ = scratchBatchDrawItems.addAll(scratchObjectDrawItems)
        }
        if (abortWhenCacheDirty && retainedDrawCache.isDirty) return
        if (scratchBatchReplacedKeys.isNotEmpty()) {
            commitBatch(scratchBatchReplacedKeys, scratchBatchDrawItems)
        }
    } finally {
        isRebuildingObjectDrawItems = false
        scratchObjectDrawItems.clear()
        scratchBatchReplacedKeys.clear()
        scratchBatchDrawItems.clear()
        scratchExtraAttachmentKeys.clear()
    }
}
