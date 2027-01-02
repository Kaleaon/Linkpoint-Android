package app.linkpoint.viewer.world.gles

import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.AvatarPose
import app.linkpoint.core.scene.ClassicVertexMorphWeights
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshSkinner
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.FlexiScratchBuffers
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedFlexiblePrimPolicy
import java.util.UUID

/**
 * Focused coordinator for OpenGL ES avatar skeleton joint overrides, progressive BoM classic-slot
 * hiding, and per-frame dynamic avatar/attachment/flexi pose stepping.
 *
 * Keeps avatar pose and BoM sync isolated from [GlesWorldRenderer] while preserving exact
 * render-thread ownership.
 */
internal object GlesAvatarSyncCoordinator {
    /** Minimum local posed-center displacement (meters) that marks transparent sort order dirty. */
    internal const val TRANSPARENT_SORT_CENTER_MOVE_THRESHOLD_METERS = 0.05f
    private const val TRANSPARENT_SORT_CENTER_MOVE_THRESHOLD_SQ =
        TRANSPARENT_SORT_CENTER_MOVE_THRESHOLD_METERS * TRANSPARENT_SORT_CENTER_MOVE_THRESHOLD_METERS

    /**
     * Keeps `alt_inverse_bind_matrix` joint overrides, `pelvis_offset` shifts, and progressive
     * BoM classic-slot hiding in sync across all drawn rigged avatars, attachments, and animesh.
     *
     * Returns `true` if hidden classic avatar slots changed and the retained draw cache must be
     * invalidated.
     */
    fun syncJointOverridesAndBom(
        drawn: Map<Long, GlesDrawnObject>,
        avatarTracker: SharedAvatarPoseCoordinator,
        scene: SceneStore,
        drawSetMutated: Boolean,
        readyAttachmentsVersion: Long,
        materialVersion: Long,
        baseColorResolver: (SimObject, Int) -> UUID?,
        faceCountLookup: (SimObject) -> Int?,
        materialVersionChanged: Boolean = false,
        pbrFaceVisibleResolver: ((SimObject, Int) -> Boolean)? = null,
        isRiggedLookup: ((SimObject) -> Boolean)? = null,
    ): Boolean {
        val avatarSkins = HashMap<Long, ArrayList<SharedAvatarPoseCoordinator.RiggedSkinCandidate>>()
        val animeshSkins = HashMap<Long, ArrayList<SharedAvatarPoseCoordinator.RiggedSkinCandidate>>()
        for ((localId, d) in drawn.entries) {
            val skin = d.riggedSkin ?: continue
            if (!skin.hasSkeletonOverrides) continue
            when {
                d.isAnimesh -> {
                    val animeshRootId = d.animeshRootLocalId ?: localId
                    animeshSkins.getOrPut(animeshRootId) { ArrayList() }
                        .add(SharedAvatarPoseCoordinator.createRiggedSkinCandidate(scene, localId, skin))
                }

                d.isRiggedAttachment && d.ownerAvatarLocalId != null -> {
                    avatarSkins.getOrPut(d.ownerAvatarLocalId) { ArrayList() }
                        .add(SharedAvatarPoseCoordinator.createRiggedSkinCandidate(scene, localId, skin))
                }
            }
        }
        avatarTracker.updateJointOverrides(
            SharedAvatarPoseCoordinator.sortRiggedSkins(avatarSkins),
            SharedAvatarPoseCoordinator.sortRiggedSkins(animeshSkins),
        )
        if (!drawSetMutated && !materialVersionChanged) return false
        return avatarTracker.refreshHiddenClassicSlots(
            scene,
            drawn.keys,
            readyAttachmentsVersion = readyAttachmentsVersion,
            materialVersion = materialVersion,
            baseColorResolver = baseColorResolver,
            faceCountLookup = faceCountLookup,
            pbrFaceVisibleResolver = pbrFaceVisibleResolver,
            isRiggedLookup = isRiggedLookup,
        ).isNotEmpty()
    }

    /**
     * Pure-Kotlin dynamic-geometry stepper backing [GlesWorldRenderer.GlesDynamicGeometryStepper.step]:
     * iterates only tracked [animatedDrawnIds] and [flexDrawnIds] instead of scanning every entry
     * in [drawn], and returns `true` only when `RetainedGlesDrawCache` must be invalidated
     * (newly allocated/resized bone scratch arrays).
     */
    fun stepDynamicGeometry(
        drawn: Map<Long, GlesDrawnObject>,
        animatedDrawnIds: Set<Long>,
        flexDrawnIds: Set<Long>,
        scene: SceneStore,
        avatarTracker: SharedAvatarPoseCoordinator,
        dt: Float,
        nowNanos: Long,
        elapsedSeconds: Float,
        updateObjectTransform: (GlesDrawnObject, SimObject, Vec3, Quat, SimObject?, SimObject?) -> Unit,
        updateRiggedPose: (GlesDrawnObject, LlMesh.MeshSkin, AvatarPose, List<MeshFace?>?) -> Boolean,
        updateStaticVertices: (GlesMeshBuffer, MeshFace) -> Unit,
        camPos: FloatArray? = null,
        maxSkinDistance: Float = GlesWorldRenderer.GlesDynamicGeometryStepper.AVATAR_SKIN_DISTANCE,
        maxGpuSkinDistance: Float = GlesWorldRenderer.GlesDynamicGeometryStepper.AVATAR_GPU_SKIN_DISTANCE,
        frustumCuller: FrustumCuller? = null,
        frameIndex: Long = 0L,
        flexiStepDivisor: Int = SharedFlexiblePrimPolicy.FULL_STEP_DIVISOR,
        maxFlexiDistance: Float = SharedFlexiblePrimPolicy.MAX_FLEXI_DISTANCE_METERS,
        maxFlexiUpdatesPerFrame: Int = SharedFlexiblePrimPolicy.UNRESTRICTED_MAX_UPDATES_PER_FRAME,
        flexiScratch: FlexiScratchBuffers? = null,
        updateStaticVerticesRaw: GlesWorldRenderer.GlesDynamicGeometryStepper.FlexiVertexUploader? = null,
        ownerTransformCache: SharedAvatarPoseCoordinator.OwnerTransformCache? = null,
        onDynamicShadowMotion: (() -> Unit)? = null,
        onTransparentSortDirty: (() -> Unit)? = null,
        windDir: Vec3 = FlexibleParams.DEFAULT_WIND_DIR,
        cpuSkinScratch: MeshSkinner.CpuSkinScratch? = null,
        posedBoundsScratch: FloatArray? = null,
        updateRiggedVertices: ((GlesMeshBuffer, MeshFace, Int) -> Unit)? = null,
        maxAvatarDistanceMeters: Float? = null,
        isolatedLocalId: Long? = null,
    ): Boolean {
        var drawCacheInvalidated = false
        val maxSkinD2 = maxSkinDistance * maxSkinDistance
        val maxGpuSkinD2 = maxGpuSkinDistance * maxGpuSkinDistance
        val clampedAvatarLimit = maxAvatarDistanceMeters?.takeIf { it.isFinite() && it >= 0f }
        val avatarMaxSkinDist = if (clampedAvatarLimit != null) minOf(maxSkinDistance, clampedAvatarLimit) else maxSkinDistance
        val avatarMaxGpuSkinDist = if (clampedAvatarLimit != null) minOf(maxGpuSkinDistance, clampedAvatarLimit) else maxGpuSkinDistance
        val avatarMaxSkinD2 = avatarMaxSkinDist * avatarMaxSkinDist
        val avatarMaxGpuSkinD2 = avatarMaxGpuSkinDist * avatarMaxGpuSkinDist
        val ownerCache = ownerTransformCache ?: SharedAvatarPoseCoordinator.OwnerTransformCache()
        ownerCache.beginFrame()

        fun isWithinReskinDistance(
            worldPos: Vec3,
            isGpuSkinned: Boolean,
            useAvatarLimit: Boolean = false,
        ): Boolean {
            if (camPos == null || camPos.size < 3) return true
            val dx = worldPos.x - camPos[0]
            val dy = worldPos.y - camPos[1]
            val dz = worldPos.z - camPos[2]
            val limitD2 = if (useAvatarLimit) {
                if (isGpuSkinned) avatarMaxGpuSkinD2 else avatarMaxSkinD2
            } else {
                if (isGpuSkinned) maxGpuSkinD2 else maxSkinD2
            }
            return dx * dx + dy * dy + dz * dz <= limitD2
        }

        fun notifyTransparentSortIfPosedCenterMoved(
            d: GlesDrawnObject,
            hadPosedCenter: Boolean,
            prevCx: Float,
            prevCy: Float,
            prevCz: Float,
        ) {
            if (!d.hasTransparentFace || !d.hasLocalPosedCenter) return
            val dcx = d.localPosedCenter[0] - prevCx
            val dcy = d.localPosedCenter[1] - prevCy
            val dcz = d.localPosedCenter[2] - prevCz
            if (!hadPosedCenter || dcx * dcx + dcy * dcy + dcz * dcz > TRANSPARENT_SORT_CENTER_MOVE_THRESHOLD_SQ) {
                onTransparentSortDirty?.invoke()
            }
        }

        fun reskinRiggedIfNeeded(
            d: GlesDrawnObject,
            ownerLocalId: Long,
            isAnimesh: Boolean,
            worldPos: Vec3,
            useAvatarLimit: Boolean = false,
            isSelf: Boolean = false,
        ) {
            if (!isSelf && !isWithinReskinDistance(worldPos, d.isGpuSkinned, useAvatarLimit = useAvatarLimit)) return
            val skin = d.riggedSkin ?: return
            val pose: AvatarPose
            val poseRevision: Long
            if (isAnimesh) {
                val st = avatarTracker.animeshStateFor(ownerLocalId) ?: return
                pose = st.pose
                poseRevision = st.poseRevision
            } else {
                val st = avatarTracker.stateFor(ownerLocalId) ?: return
                if (st.jellyDolled) return
                pose = st.pose
                poseRevision = st.poseRevision
            }
            if (d.appliedPoseRevision != poseRevision) {
                val hadPosedCenter = d.hasLocalPosedCenter
                val prevCx = d.localPosedCenter[0]
                val prevCy = d.localPosedCenter[1]
                val prevCz = d.localPosedCenter[2]
                if (updateRiggedPose(d, skin, pose, d.cpuSkinningFaces)) {
                    drawCacheInvalidated = true
                }
                notifyTransparentSortIfPosedCenterMoved(d, hadPosedCenter, prevCx, prevCy, prevCz)
                d.appliedPoseRevision = poseRevision
                onDynamicShadowMotion?.invoke()
            }
        }

        for (localId in animatedDrawnIds) {
            val d = drawn[localId] ?: continue
            if (d.hiddenByOcclusion) continue
            val o = scene.get(localId) ?: continue
            if (o.isAvatar) {
                val ownerEntry = ownerCache.resolve(localId, scene, avatarTracker, nowNanos)
                if (ownerEntry != null) {
                    updateObjectTransform(d, o, ownerEntry.worldPos, ownerEntry.worldRot, null, null)
                }
                val st = avatarTracker.stateFor(localId) ?: continue
                val worldPos = ownerEntry?.worldPos ?: d.worldCenterPos
                val isAvatarDistanceExempt = d.isSelfAvatar || (isolatedLocalId != null && localId == isolatedLocalId)
                if (d.appliedJellyDoll ||
                    d.geometryKind == "AvatarJellyDoll" ||
                    (
                        d.appliedPoseRevision >= 0L &&
                            (
                                st.jellyDolled ||
                                    (!d.isSelfAvatar && !isWithinReskinDistance(worldPos, d.isGpuSkinned, useAvatarLimit = !isAvatarDistanceExempt))
                                )
                        )
                ) {
                    continue
                }
                val morphChanged = d.appliedVertexMorphRevision != st.vertexMorphRevision
                val poseChanged = d.appliedPoseRevision != st.poseRevision
                if (poseChanged || morphChanged) {
                    val hadPosedCenter = d.hasLocalPosedCenter
                    val prevCx = d.localPosedCenter[0]
                    val prevCy = d.localPosedCenter[1]
                    val prevCz = d.localPosedCenter[2]
                    var geometryUpdated = false
                    if (d.isGpuSkinned) {
                        if (morphChanged && d.hasOwnedFaces && updateRiggedVertices != null) {
                            val activeMorphs = st.effectiveVertexMorphs
                            val bindFaces = AvatarBodyMesh.bindFacesFor(activeMorphs)
                            val skinJointCount = AvatarBodyMesh.SKIN.jointNames.size
                            for (i in d.faces.indices) {
                                if (!d.ownsFace(i)) continue
                                val buf = d.faces[i]
                                if (!buf.isRigged) continue
                                val rawFace = bindFaces.firstOrNull { it.faceIndex == buf.faceIndex }
                                    ?: bindFaces.getOrNull(i)
                                    ?: continue
                                val faceJoints = d.faceActiveJoints?.getOrNull(i)
                                if (faceJoints != null) {
                                    val limit = faceJoints.size.coerceAtLeast(1)
                                    val compactedFace = MeshSkinner.compactFaceJoints(rawFace, skinJointCount, limit)?.face
                                        ?: continue
                                    updateRiggedVertices(buf, compactedFace, (limit - 1).coerceAtLeast(0))
                                } else {
                                    val maxIdx = (d.boneCount - 1).coerceAtLeast(0)
                                    updateRiggedVertices(buf, rawFace, maxIdx)
                                }
                            }
                            d.appliedVertexMorphRevision = st.vertexMorphRevision
                            d.appliedVertexMorphs = activeMorphs
                            geometryUpdated = true
                        } else if (morphChanged && !d.hasOwnedFaces && st.effectiveVertexMorphs.isNeutral) {
                            d.appliedVertexMorphRevision = st.vertexMorphRevision
                            d.appliedVertexMorphs = ClassicVertexMorphWeights.NEUTRAL
                        }
                        if (poseChanged) {
                            if (updateRiggedPose(d, AvatarBodyMesh.SKIN, st.pose, null)) {
                                drawCacheInvalidated = true
                            }
                            geometryUpdated = true
                        }
                    } else if (cpuSkinScratch != null && updateStaticVerticesRaw != null) {
                        val compacted = st.cachedBodyCompactedMesh
                        val flatPal = avatarTracker.flattenCompactedBonePalette(
                            AvatarBodyMesh.SKIN,
                            st.pose,
                            compacted.activeJointIndices,
                            d.boneScratch,
                        )
                        d.boneScratch = flatPal
                        val _ = updateGlesPosedBoundsFromPalette(
                            d = d,
                            flatPalette = flatPal,
                            boundsScratch = posedBoundsScratch ?: cpuSkinScratch.boundsMinMax,
                            jointBounds = AvatarBodyMesh.COMPACTED_JOINT_BOUNDS,
                        )
                        val jointCount = compacted.boneCount
                        val _ = MeshSkinner.prepareNormalMatrices(flatPal, cpuSkinScratch, jointCount)
                        val compactedFaces = compacted.faces
                        for (i in d.faces.indices) {
                            if (i < compactedFaces.size) {
                                val face = compactedFaces[i]
                                val written = MeshSkinner.skinFaceInto(
                                    face = face,
                                    skin = AvatarBodyMesh.SKIN,
                                    pose = st.pose,
                                    flatPalette = flatPal,
                                    scratch = cpuSkinScratch,
                                    paletteJointCount = jointCount,
                                    normalMatricesPrepared = true,
                                )
                                if (written > 0) {
                                    updateStaticVerticesRaw.upload(
                                        d.faces[i],
                                        written,
                                        cpuSkinScratch.positions,
                                        cpuSkinScratch.normals,
                                        face.uvs,
                                        cpuSkinScratch.boundsMinMax,
                                        face.indices,
                                        cpuSkinScratch.tangents,
                                        cpuSkinScratch.bitangents,
                                    )
                                }
                            }
                        }
                        d.appliedVertexMorphRevision = st.vertexMorphRevision
                        d.appliedVertexMorphs = st.shapeMorph.vertexMorphs
                        geometryUpdated = true
                    } else {
                        val skinned = AvatarBodyMesh.skinFor(st.pose, st.shapeMorph.vertexMorphs)
                        for (i in d.faces.indices) {
                            if (i < skinned.size) {
                                updateStaticVertices(d.faces[i], skinned[i])
                            }
                        }
                        d.appliedVertexMorphRevision = st.vertexMorphRevision
                        d.appliedVertexMorphs = st.shapeMorph.vertexMorphs
                        geometryUpdated = true
                    }
                    notifyTransparentSortIfPosedCenterMoved(d, hadPosedCenter, prevCx, prevCy, prevCz)
                    d.appliedPoseRevision = st.poseRevision
                    if (geometryUpdated) {
                        onDynamicShadowMotion?.invoke()
                    }
                }
            } else if (d.isAnimesh && d.riggedSkin != null) {
                val animeshRootId = d.animeshRootLocalId ?: localId
                if (d.isBodyAttachment && d.ownerAvatarLocalId != null) {
                    val ownerEntry = ownerCache.resolve(d.ownerAvatarLocalId, scene, avatarTracker, nowNanos)
                    val attachRoot = scene.attachmentRoot(o)
                    val ownerAv = ownerEntry?.avatar
                    if (ownerEntry != null && ownerAv != null && attachRoot != null) {
                        val attachSig = SharedAvatarPoseCoordinator.attachmentTransformSignature(
                            avatar = ownerAv,
                            avatarWorldPos = ownerEntry.worldPos,
                            avatarWorldRot = ownerEntry.worldRot,
                            ownerPoseRevision = ownerEntry.poseRevision,
                            attachRoot = attachRoot,
                            member = o,
                            scene = scene,
                            isRigged = false,
                            isAnimesh = true,
                            nowNanos = nowNanos,
                        )
                        if (attachSig == SharedAvatarPoseCoordinator.INVALID_ATTACHMENT_TRANSFORM_SIGNATURE ||
                            d.appliedAttachmentTransformSignature != attachSig
                        ) {
                            updateObjectTransform(d, o, ownerEntry.worldPos, ownerEntry.worldRot, ownerAv, attachRoot)
                            if (attachSig != SharedAvatarPoseCoordinator.INVALID_ATTACHMENT_TRANSFORM_SIGNATURE) {
                                d.appliedAttachmentTransformSignature = attachSig
                            }
                        }
                        val isSelfOwner = d.isSelfAvatar || d.isSelfAttachment
                        val isDistanceExempt = isSelfOwner ||
                            (isolatedLocalId != null && (d.ownerAvatarLocalId == isolatedLocalId || localId == isolatedLocalId))
                        reskinRiggedIfNeeded(
                            d = d,
                            ownerLocalId = animeshRootId,
                            isAnimesh = true,
                            worldPos = d.worldCenterPos,
                            useAvatarLimit = !isDistanceExempt,
                            isSelf = isSelfOwner,
                        )
                    }
                } else {
                    val poseRoot = scene.get(animeshRootId) ?: o
                    val wt = scene.interpolatedWorldTransform(poseRoot, nowNanos)
                    if (wt != null) {
                        if (animeshRootId != localId) {
                            updateObjectTransform(d, o, wt.first, wt.second, null, null)
                        }
                        reskinRiggedIfNeeded(
                            d = d,
                            ownerLocalId = animeshRootId,
                            isAnimesh = true,
                            worldPos = wt.first,
                            useAvatarLimit = false,
                        )
                    }
                }
            } else if (d.isBodyAttachment && d.ownerAvatarLocalId != null) {
                val ownerEntry = ownerCache.resolve(d.ownerAvatarLocalId, scene, avatarTracker, nowNanos)
                val attachRoot = scene.attachmentRoot(o)
                val ownerAv = ownerEntry?.avatar
                if (ownerEntry != null && ownerAv != null && attachRoot != null) {
                    val attachSig = SharedAvatarPoseCoordinator.attachmentTransformSignature(
                        avatar = ownerAv,
                        avatarWorldPos = ownerEntry.worldPos,
                        avatarWorldRot = ownerEntry.worldRot,
                        ownerPoseRevision = ownerEntry.poseRevision,
                        attachRoot = attachRoot,
                        member = o,
                        scene = scene,
                        isRigged = d.isRiggedAttachment,
                        nowNanos = nowNanos,
                    )
                    if (attachSig == SharedAvatarPoseCoordinator.INVALID_ATTACHMENT_TRANSFORM_SIGNATURE ||
                        d.appliedAttachmentTransformSignature != attachSig
                    ) {
                        updateObjectTransform(d, o, ownerEntry.worldPos, ownerEntry.worldRot, ownerAv, attachRoot)
                        if (attachSig != SharedAvatarPoseCoordinator.INVALID_ATTACHMENT_TRANSFORM_SIGNATURE) {
                            d.appliedAttachmentTransformSignature = attachSig
                        }
                    }
                }
                if (d.isRiggedAttachment && d.riggedSkin != null && ownerEntry != null) {
                    val isSelfOwner = d.isSelfAvatar || d.isSelfAttachment
                    val isDistanceExempt = isSelfOwner ||
                        (isolatedLocalId != null && (d.ownerAvatarLocalId == isolatedLocalId || localId == isolatedLocalId))
                    reskinRiggedIfNeeded(
                        d = d,
                        ownerLocalId = d.ownerAvatarLocalId,
                        isAnimesh = false,
                        worldPos = ownerEntry.worldPos,
                        useAvatarLimit = !isDistanceExempt,
                        isSelf = isSelfOwner,
                    )
                }
            }
        }

        if (dt > 0f && flexDrawnIds.isNotEmpty() && maxFlexiUpdatesPerFrame > 0) {
            val hasCam = camPos != null && camPos.size >= 3
            val camX = if (hasCam) camPos[0] else 0f
            val camY = if (hasCam) camPos[1] else 0f
            val camZ = if (hasCam) camPos[2] else 0f

            fun deformAndUploadFlexi(
                d: GlesDrawnObject,
                baseFlex: List<MeshFace>,
                flex: FlexibleParams,
            ) {
                onDynamicShadowMotion?.invoke()
                for (i in d.faces.indices) {
                    if (i < baseFlex.size) {
                        val baseFace = baseFlex[i]
                        if (flexiScratch != null && updateStaticVerticesRaw != null) {
                            val n = baseFace.vertexCount
                            if (n > 0) {
                                flexiScratch.ensureCapacity(n)
                                val written = flex.deformFaceInto(
                                    baseFace,
                                    elapsedSeconds,
                                    flexiScratch.positions,
                                    flexiScratch.normals,
                                    windDir = windDir,
                                    worldRot = d.worldCenterRot,
                                )
                                updateStaticVerticesRaw.upload(
                                    d.faces[i],
                                    written,
                                    flexiScratch.positions,
                                    flexiScratch.normals,
                                    baseFace.uvs,
                                    flexiScratch.boundsMinMax,
                                    baseFace.indices,
                                    flexiScratch.tangents,
                                    flexiScratch.bitangents,
                                )
                            }
                        } else {
                            val deformed = flex.deformFace(
                                baseFlex[i],
                                elapsedSeconds,
                                windDir = windDir,
                                worldRot = d.worldCenterRot,
                            )
                            updateStaticVertices(d.faces[i], deformed)
                        }
                    }
                }
            }

            if (maxFlexiUpdatesPerFrame == SharedFlexiblePrimPolicy.UNRESTRICTED_MAX_UPDATES_PER_FRAME) {
                for (localId in flexDrawnIds) {
                    val d = drawn[localId] ?: continue
                    if (d.hiddenByOcclusion) continue
                    val baseFlex = d.baseFlexMesh ?: continue
                    val o = scene.get(localId) ?: continue
                    val flex = o.flexible ?: continue
                    val effectiveStepDivisor =
                        if (d.needsFlexiResync) {
                            SharedFlexiblePrimPolicy.FULL_STEP_DIVISOR
                        } else {
                            flexiStepDivisor
                        }
                    val shouldUpdate = if (hasCam) {
                        SharedFlexiblePrimPolicy.shouldUpdateFlexiPrim(
                            localId = localId,
                            worldCenterPos = d.worldCenterPos,
                            worldHalfExtents = d.worldHalfExtents,
                            scale = d.appliedScale,
                            flex = flex,
                            camX = camX,
                            camY = camY,
                            camZ = camZ,
                            frustumCuller = frustumCuller,
                            frameIndex = frameIndex,
                            stepDivisor = effectiveStepDivisor,
                            maxDistanceMeters = maxFlexiDistance,
                        )
                    } else {
                        SharedFlexiblePrimPolicy.shouldStepOnFrame(localId, frameIndex, effectiveStepDivisor)
                    }
                    d.needsFlexiResync = false
                    if (!shouldUpdate) continue
                    deformAndUploadFlexi(d, baseFlex, flex)
                }
            } else {
                val selectorScratch = flexiScratch ?: FlexiScratchBuffers()
                SharedFlexiblePrimPolicy.beginNearestSelection(selectorScratch, maxFlexiUpdatesPerFrame)
                for (localId in flexDrawnIds) {
                    val d = drawn[localId] ?: continue
                    if (d.hiddenByOcclusion) continue
                    val baseFlex = d.baseFlexMesh ?: continue
                    val o = scene.get(localId) ?: continue
                    val flex = o.flexible ?: continue
                    val needsResync = d.needsFlexiResync
                    val effectiveStepDivisor =
                        if (needsResync) {
                            SharedFlexiblePrimPolicy.FULL_STEP_DIVISOR
                        } else {
                            flexiStepDivisor
                        }
                    val distSq = if (hasCam) {
                        SharedFlexiblePrimPolicy.evaluateUpdateDistanceSq(
                            localId = localId,
                            worldCenterPos = d.worldCenterPos,
                            worldHalfExtents = d.worldHalfExtents,
                            scale = d.appliedScale,
                            flex = flex,
                            camX = camX,
                            camY = camY,
                            camZ = camZ,
                            frustumCuller = frustumCuller,
                            frameIndex = frameIndex,
                            stepDivisor = effectiveStepDivisor,
                            maxDistanceMeters = maxFlexiDistance,
                        )
                    } else if (SharedFlexiblePrimPolicy.shouldStepOnFrame(localId, frameIndex, effectiveStepDivisor)) {
                        0f
                    } else {
                        SharedFlexiblePrimPolicy.INELIGIBLE_DISTANCE_SQ
                    }
                    if (distSq < 0f) {
                        d.needsFlexiResync = false
                        continue
                    }
                    SharedFlexiblePrimPolicy.offerNearestCandidate(
                        scratch = selectorScratch,
                        maxUpdates = maxFlexiUpdatesPerFrame,
                        localId = localId,
                        distSq = distSq,
                        priority = needsResync,
                    )
                }
                val selectedCount = SharedFlexiblePrimPolicy.finishNearestSelection(selectorScratch)
                val selectedIds = selectorScratch.candidateIds
                for (idx in 0 until selectedCount) {
                    val localId = selectedIds[idx]
                    val d = drawn[localId] ?: continue
                    val baseFlex = d.baseFlexMesh ?: continue
                    val flex = scene.get(localId)?.flexible ?: continue
                    d.needsFlexiResync = false
                    deformAndUploadFlexi(d, baseFlex, flex)
                }
            }
        }

        return drawCacheInvalidated
    }
}
