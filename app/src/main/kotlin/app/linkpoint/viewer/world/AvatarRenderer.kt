package app.linkpoint.viewer.world

import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.RenderableManager
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Filament-facing avatar and rigged mesh skinning coordinator.
 *
 * Delegates all backend-agnostic skeletal pose coordination, `.anim` keyframe blending,
 * `VisualParams` shape morphs, `alt_inverse_bind_matrix` joint overrides, Avatar Poser overrides,
 * BoM classic-slot hiding, ARC JellyDoll evaluation, bone palette flattening, and attachment
 * transforms to [SharedAvatarPoseCoordinator].
 */
internal class AvatarRenderer(
    private val engine: Engine,
    animFetcher: AnimFetcher? = null,
    private val sharedPool: SharedRenderResourcePool? = null,
) {
    private val coordinator = SharedAvatarPoseCoordinator(animFetcher)
    private val boneStaging = SharedBoneStagingBuffer()

    var maxAvatarComplexity: Int
        get() = coordinator.maxAvatarComplexity
        set(value) {
            coordinator.maxAvatarComplexity = value
        }

    var avatarOverrides: Map<UUID, AvatarRenderOverride>
        get() = coordinator.avatarOverrides
        set(value) {
            coordinator.avatarOverrides = value
        }

    var selfPoserOverrides: Map<String, Quat>
        get() = coordinator.selfPoserOverrides
        set(value) {
            coordinator.selfPoserOverrides = value
        }

    var onSelfComplexityUpdated: ((AvatarComplexityReport?) -> Unit)?
        get() = coordinator.onSelfComplexityUpdated
        set(value) {
            coordinator.onSelfComplexityUpdated = value
        }

    fun updateJointOverrides(
        avatarSkins: Map<Long, List<LlMesh.MeshSkin>>,
        animeshSkins: Map<Long, List<LlMesh.MeshSkin>>,
    ) = coordinator.updateJointOverrides(avatarSkins, animeshSkins)

    fun resetAvatarSkeleton(ownAvatarId: UUID? = null) = coordinator.requestSelfSkeletonReset(ownAvatarId)

    fun updatePoses(
        scene: SceneStore,
        dt: Float,
        nowNanos: Long,
        ownAvatarId: UUID? = null,
        cameraPos: Vec3? = null,
        readyAttachmentIds: Set<Long>? = null,
        pbrResolver: ((SimObject, Int) -> ResolvedPbr?)? = null,
        readyAttachmentsVersion: Long = -1L,
        materialVersion: Long = -1L,
        baseColorResolver: ((SimObject, Int) -> UUID?)? = null,
        triangleLookup: ((SimObject) -> Int)? = null,
        meshDecodeVersion: Long = -1L,
        frustumCuller: FrustumCuller? = null,
        batterySaverEnabled: Boolean = false,
        governorTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        maxSkinDistanceMeters: Float = 96f,
        nameLookup: ((SimObject) -> String?)? = null,
    ) = coordinator.updatePoses(
        scene = scene,
        dt = dt,
        nowNanos = nowNanos,
        ownAvatarId = ownAvatarId,
        cameraPos = cameraPos,
        readyAttachmentIds = readyAttachmentIds,
        pbrResolver = pbrResolver,
        readyAttachmentsVersion = readyAttachmentsVersion,
        materialVersion = materialVersion,
        baseColorResolver = baseColorResolver,
        triangleLookup = triangleLookup,
        meshDecodeVersion = meshDecodeVersion,
        frustumCuller = frustumCuller,
        batterySaverEnabled = batterySaverEnabled,
        governorTier = governorTier,
        maxSkinDistanceMeters = maxSkinDistanceMeters,
        nameLookup = nameLookup,
    )

    fun updatePoses(
        all: List<SimObject>,
        scene: SceneStore,
        dt: Float,
        nowNanos: Long,
        ownAvatarId: UUID? = null,
        cameraPos: Vec3? = null,
        readyAttachmentIds: Set<Long>? = null,
        pbrResolver: ((SimObject, Int) -> ResolvedPbr?)? = null,
        readyAttachmentsVersion: Long = -1L,
        materialVersion: Long = -1L,
        baseColorResolver: ((SimObject, Int) -> UUID?)? = null,
        triangleLookup: ((SimObject) -> Int)? = null,
        meshDecodeVersion: Long = -1L,
        frustumCuller: FrustumCuller? = null,
        batterySaverEnabled: Boolean = false,
        governorTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        maxSkinDistanceMeters: Float = 96f,
        nameLookup: ((SimObject) -> String?)? = null,
    ) = coordinator.updatePoses(
        all = all,
        scene = scene,
        dt = dt,
        nowNanos = nowNanos,
        ownAvatarId = ownAvatarId,
        cameraPos = cameraPos,
        readyAttachmentIds = readyAttachmentIds,
        pbrResolver = pbrResolver,
        readyAttachmentsVersion = readyAttachmentsVersion,
        materialVersion = materialVersion,
        baseColorResolver = baseColorResolver,
        triangleLookup = triangleLookup,
        meshDecodeVersion = meshDecodeVersion,
        frustumCuller = frustumCuller,
        batterySaverEnabled = batterySaverEnabled,
        governorTier = governorTier,
        maxSkinDistanceMeters = maxSkinDistanceMeters,
        nameLookup = nameLookup,
    )

    fun stateFor(avatarLocalId: Long): SharedAvatarPoseCoordinator.AvatarState? = coordinator.stateFor(avatarLocalId)
    fun poseFor(avatarLocalId: Long): AvatarPose? = coordinator.poseFor(avatarLocalId)
    fun animeshPoseFor(objectLocalId: Long): AvatarPose? = coordinator.animeshPoseFor(objectLocalId)

    fun eyeOffsetZ(avatar: SimObject?, scene: SceneStore, isSeated: Boolean = false): Float = coordinator.eyeOffsetZ(avatar, scene, isSeated)
    fun animeshPoseRevision(objectLocalId: Long): Long = coordinator.animeshPoseRevision(objectLocalId)
    fun isJellyDolled(avatarLocalId: Long): Boolean = coordinator.isJellyDolled(avatarLocalId)
    fun jellyDollCount(): Int = coordinator.jellyDollCount()
    fun complexityReportFor(avatarFullId: UUID): AvatarComplexityReport? = coordinator.complexityReportFor(avatarFullId)
    fun selfComplexityReport(): AvatarComplexityReport? = coordinator.selfComplexityReport()

    fun isClassicSlotHidden(avatarLocalId: Long, bakedSlot: Int): Boolean = coordinator.isClassicSlotHidden(avatarLocalId, bakedSlot)

    fun refreshHiddenClassicSlots(
        scene: SceneStore,
        readyAttachmentIds: Set<Long>,
        pbrResolver: ((SimObject, Int) -> ResolvedPbr?)? = null,
        readyAttachmentsVersion: Long = -1L,
        materialVersion: Long = -1L,
        baseColorResolver: ((SimObject, Int) -> UUID?)? = null,
    ): Set<Long> = coordinator.refreshHiddenClassicSlots(
        scene = scene,
        readyAttachmentIds = readyAttachmentIds,
        pbrResolver = pbrResolver,
        readyAttachmentsVersion = readyAttachmentsVersion,
        materialVersion = materialVersion,
        baseColorResolver = baseColorResolver,
    )

    fun refreshHiddenClassicSlots(
        all: List<SimObject>,
        scene: SceneStore,
        readyAttachmentIds: Set<Long>,
        pbrResolver: ((SimObject, Int) -> ResolvedPbr?)? = null,
        readyAttachmentsVersion: Long = -1L,
        materialVersion: Long = -1L,
        baseColorResolver: ((SimObject, Int) -> UUID?)? = null,
    ): Set<Long> = coordinator.refreshHiddenClassicSlots(
        all = all,
        scene = scene,
        readyAttachmentIds = readyAttachmentIds,
        pbrResolver = pbrResolver,
        readyAttachmentsVersion = readyAttachmentsVersion,
        materialVersion = materialVersion,
        baseColorResolver = baseColorResolver,
    )

    /** Upload a freshly skinned system avatar body for [avatarLocalId]. Caller owns the returned [GpuFace]s. */
    fun buildAvatarBodyFaces(avatarLocalId: Long, fallbackScaleZ: Float): List<GpuFace> {
        val pose = coordinator.poseFor(avatarLocalId) ?: AvatarRig.computePose(fallbackScaleZ)
        return if (sharedPool != null) {
            AvatarBodyMesh.skinFor(pose).map { Geometry.upload(engine, it, sharedPool.geometryScratchPool) }
        } else {
            AvatarBodyMesh.skinFor(pose).map { Geometry.upload(engine, it) }
        }
    }

    /** Upload bind-pose [AvatarBodyMesh.FACES] with GPU bone weights for hardware skinning via [AvatarBodyMesh.SKIN]. */
    fun buildGpuSkinnedAvatarBodyFaces(): List<GpuFace> {
        val maxIdx = (AvatarBodyMesh.SKIN.jointNames.size - 1).coerceIn(0, 255)
        if (sharedPool != null) {
            val key = SharedGeometryKey.RiggedMesh(
                assetId = SharedGeometryKey.RiggedMesh.AVATAR_BODY_MESH_ASSET_ID,
                lod = SharedGeometryKey.RiggedMesh.AVATAR_BODY_LOD,
                maxBoneIndex = maxIdx,
                maxBonesLimit = 255,
            )
            val entry = sharedPool.getGeometry(key)
            val existingPacked = entry?.currentFilamentPacked()
            if (existingPacked != null) {
                sharedPool.recordPackedHit()
                val uploaded = existingPacked.map { Geometry.uploadPacked(engine, it) }
                sharedPool.consumeGeometryAfterGpuUpload(key, keepCpuFacesForSkinning = false)
                return uploaded
            }
            val packed = AvatarBodyMesh.FACES.map { Geometry.packRiggedFace(it, maxIdx, sharedPool.geometryScratchPool) }
            val uploaded = packed.map { Geometry.uploadPacked(engine, it) }
            if (sharedPool.isBackendSwapPinned) {
                sharedPool.attachFilamentPacked(key, AvatarBodyMesh.FACES, packed)
            } else {
                sharedPool.consumeGeometryAfterGpuUpload(key, keepCpuFacesForSkinning = false)
            }
            return uploaded
        }
        return AvatarBodyMesh.FACES.map { Geometry.uploadRigged(engine, it, maxIdx) }
    }

    /** Push initial GPU bone palette onto a freshly built GPU-skinned system avatar body. */
    fun uploadInitialAvatarBodyBones(
        avatarLocalId: Long,
        fallbackScaleZ: Float,
        drawn: WorldRenderer.Drawn,
        rm: RenderableManager,
    ) {
        val pose = coordinator.poseFor(avatarLocalId) ?: AvatarRig.computePose(fallbackScaleZ)
        uploadBonePalette(AvatarBodyMesh.SKIN, pose, drawn, rm)
    }

    /** Upload freshly CPU-skinned faces for a rigged mesh attachment or Animesh object. Caller owns the returned [GpuFace]s. */
    fun buildRiggedFaces(
        ownerLocalId: Long,
        isAnimesh: Boolean,
        decoded: LlMesh.Decoded,
        fallbackScaleZ: Float,
    ): List<GpuFace>? {
        val skin = decoded.skin ?: return null
        val pose = resolveRiggedPose(ownerLocalId, isAnimesh, fallbackScaleZ)
        val pal = MeshSkinner.palette(skin, pose)
        return decoded.faces.map { face ->
            val skinned = MeshSkinner.skinFace(face, skin, pose, pal)
            if (sharedPool != null) {
                Geometry.upload(engine, skinned, sharedPool.geometryScratchPool)
            } else {
                Geometry.upload(engine, skinned)
            }
        }
    }

    /** Upload static bind-pose rigged faces with GPU bone indices + weights for hardware vertex skinning. */
    fun buildGpuSkinnedFaces(
        decoded: LlMesh.Decoded,
        assetId: UUID? = null,
        lod: String? = null,
    ): List<GpuFace>? {
        val skin = decoded.skin ?: return null
        val boneCount = skin.jointNames.size
        if (boneCount !in 1..255) return null
        val maxIdx = boneCount - 1
        if (sharedPool != null && assetId != null && lod != null) {
            val key = SharedGeometryKey.RiggedMesh(assetId, lod, maxIdx, maxBonesLimit = 255)
            val entry = sharedPool.getGeometry(key)
            val existingPacked = entry?.currentFilamentPacked()
            if (existingPacked != null) {
                sharedPool.recordPackedHit()
                val uploaded = existingPacked.map { Geometry.uploadPacked(engine, it) }
                sharedPool.consumeGeometryAfterGpuUpload(key, keepCpuFacesForSkinning = false)
                return uploaded
            }
            val packed = decoded.faces.map { Geometry.packRiggedFace(it, maxIdx, sharedPool.geometryScratchPool) }
            val uploaded = packed.map { Geometry.uploadPacked(engine, it) }
            if (sharedPool.isBackendSwapPinned) {
                sharedPool.attachFilamentPacked(key, decoded.faces, packed)
            } else {
                sharedPool.consumeGeometryAfterGpuUpload(key, keepCpuFacesForSkinning = false)
            }
            return uploaded
        }
        return decoded.faces.map { face -> Geometry.uploadRigged(engine, face, maxIdx) }
    }

    /** Push initial GPU bone palette onto a freshly built GPU-skinned entity so frame 0 renders posed. */
    fun uploadInitialBones(
        ownerAvatarLocalId: Long?,
        objectLocalId: Long,
        isAnimesh: Boolean,
        fallbackScaleZ: Float,
        drawn: WorldRenderer.Drawn,
        rm: RenderableManager,
    ) {
        val skin = drawn.riggedSkin ?: return
        val pose = resolveRiggedPose(if (isAnimesh) objectLocalId else ownerAvatarLocalId, isAnimesh, fallbackScaleZ)
        uploadBonePalette(skin, pose, drawn, rm)
    }

    private fun resolveRiggedPose(ownerLocalId: Long?, isAnimesh: Boolean, fallbackScaleZ: Float): AvatarPose = resolveRiggedPose(coordinator, ownerLocalId, isAnimesh, fallbackScaleZ)

    internal companion object {
        fun resolveRiggedPose(
            coordinator: SharedAvatarPoseCoordinator,
            ownerLocalId: Long?,
            isAnimesh: Boolean,
            fallbackScaleZ: Float,
        ): AvatarPose = when {
            isAnimesh ->
                ownerLocalId?.let { coordinator.animeshPoseFor(it) } ?: AvatarRig.computeAnimeshPose()

            ownerLocalId != null ->
                coordinator.poseFor(ownerLocalId) ?: AvatarRig.computePose(fallbackScaleZ)

            else -> AvatarRig.computePose(fallbackScaleZ)
        }

        fun resolveActiveSkin(
            isSystemAvatar: Boolean,
            riggedSkin: LlMesh.MeshSkin?,
        ): LlMesh.MeshSkin? = when {
            riggedSkin != null -> riggedSkin
            isSystemAvatar -> AvatarBodyMesh.SKIN
            else -> null
        }

        fun resolveActivePose(
            coordinator: SharedAvatarPoseCoordinator,
            isSystemAvatar: Boolean,
            isAnimesh: Boolean,
            objectLocalId: Long,
            animeshRootLocalId: Long?,
            ownerAvatarLocalId: Long?,
            fallbackScaleZ: Float,
        ): AvatarPose = when {
            isSystemAvatar -> {
                val avatarId = ownerAvatarLocalId ?: objectLocalId
                coordinator.poseFor(avatarId) ?: AvatarRig.computePose(fallbackScaleZ)
            }

            isAnimesh ->
                resolveRiggedPose(
                    coordinator = coordinator,
                    ownerLocalId = animeshRootLocalId ?: objectLocalId,
                    isAnimesh = true,
                    fallbackScaleZ = fallbackScaleZ,
                )

            else ->
                resolveRiggedPose(
                    coordinator = coordinator,
                    ownerLocalId = ownerAvatarLocalId,
                    isAnimesh = false,
                    fallbackScaleZ = fallbackScaleZ,
                )
        }

        internal inline fun uploadResolvedBonesToEntity(
            coordinator: SharedAvatarPoseCoordinator,
            staging: SharedBoneStagingBuffer,
            isGpuSkinned: Boolean,
            boneCount: Int,
            isSystemAvatar: Boolean,
            isAnimesh: Boolean,
            riggedSkin: LlMesh.MeshSkin?,
            objectLocalId: Long,
            animeshRootLocalId: Long?,
            ownerAvatarLocalId: Long?,
            fallbackScaleZ: Float,
            upload: (ByteBuffer, Int) -> Unit,
        ): Boolean {
            if (!isGpuSkinned || boneCount !in 1..SharedBoneStagingBuffer.MAX_GPU_BONES) return false
            val skin = resolveActiveSkin(isSystemAvatar = isSystemAvatar, riggedSkin = riggedSkin) ?: return false
            val pose = resolveActivePose(
                coordinator = coordinator,
                isSystemAvatar = isSystemAvatar,
                isAnimesh = isAnimesh,
                objectLocalId = objectLocalId,
                animeshRootLocalId = animeshRootLocalId,
                ownerAvatarLocalId = ownerAvatarLocalId,
                fallbackScaleZ = fallbackScaleZ,
            )
            val buf = staging.stage(boneCount) { scratch ->
                coordinator.flattenBonePalette(skin, pose, scratch)
            } ?: return false
            upload(buf, boneCount)
            return true
        }
    }

    /**
     * Resolves the active skin and pose for a GPU-skinned [drawn] entity (system avatar body,
     * rigged attachment, or Animesh) and uploads bone matrices to a single target Filament [entity].
     *
     * Used by [WorldRenderer.syncDrawnSplitRenderables] when a primary or companion split renderable
     * is created or rebuilt so the entity renders posed on its first frame.
     */
    fun uploadBonesToEntity(
        entity: Int,
        drawn: WorldRenderer.Drawn,
        isSystemAvatar: Boolean,
        objectLocalId: Long,
        fallbackScaleZ: Float,
        rm: RenderableManager,
    ) {
        if (!drawn.isGpuSkinned || drawn.boneCount !in 1..SharedBoneStagingBuffer.MAX_GPU_BONES) return
        val ri = rm.getInstance(entity)
        if (ri == 0) return
        val _ = uploadResolvedBonesToEntity(
            coordinator = coordinator,
            staging = boneStaging,
            isGpuSkinned = drawn.isGpuSkinned,
            boneCount = drawn.boneCount,
            isSystemAvatar = isSystemAvatar,
            isAnimesh = drawn.isAnimesh,
            riggedSkin = drawn.riggedSkin,
            objectLocalId = objectLocalId,
            animeshRootLocalId = drawn.animeshRootLocalId,
            ownerAvatarLocalId = drawn.ownerAvatarLocalId,
            fallbackScaleZ = fallbackScaleZ,
        ) { buf, count ->
            rm.setBonesAsMatrices(ri, buf, count, 0)
        }
    }

    private fun uploadBonePalette(
        skin: LlMesh.MeshSkin,
        pose: AvatarPose,
        drawn: WorldRenderer.Drawn,
        rm: RenderableManager,
    ) {
        val boneCount = drawn.boneCount
        if (boneCount !in 1..SharedBoneStagingBuffer.MAX_GPU_BONES) return
        val ri = rm.getInstance(drawn.entity)
        if (ri == 0) return
        val buf = boneStaging.stage(boneCount) { scratch ->
            coordinator.flattenBonePalette(skin, pose, scratch)
        } ?: return
        rm.setBonesAsMatrices(ri, buf, boneCount, 0)
        if (drawn.blendEntity != 0) {
            val blendRi = rm.getInstance(drawn.blendEntity)
            if (blendRi != 0) {
                buf.rewind()
                rm.setBonesAsMatrices(blendRi, buf, boneCount, 0)
            }
        }
    }

    /** Update an existing system avatar body's GPU bone palette or CPU vertex buffers if its pose moved. */
    fun reskinAvatarBodyIfNeeded(
        avatarLocalId: Long,
        drawn: WorldRenderer.Drawn,
        rm: RenderableManager,
    ) {
        val st = coordinator.stateFor(avatarLocalId) ?: return
        if (st.jellyDolled && drawn.appliedPoseRevision >= 0L) return
        if (drawn.appliedPoseRevision == st.poseRevision) return
        if (drawn.isGpuSkinned) {
            uploadBonePalette(AvatarBodyMesh.SKIN, st.pose, drawn, rm)
            drawn.appliedPoseRevision = st.poseRevision
            return
        }
        val skinned = AvatarBodyMesh.skinFor(st.pose)
        if (skinned.size != drawn.faces.size) return
        updateFacesAndBounds(drawn, skinned, rm)
        drawn.appliedPoseRevision = st.poseRevision
    }

    /**
     * Update an existing rigged attachment or Animesh object's bone palette (GPU) or vertex
     * buffers (CPU) if its owning skeleton's pose moved. Skips JellyDolled avatar attachments.
     */
    fun reskinRiggedIfNeeded(
        ownerLocalId: Long,
        isAnimesh: Boolean,
        skin: LlMesh.MeshSkin,
        cpuFaces: List<MeshFace>?,
        drawn: WorldRenderer.Drawn,
        rm: RenderableManager,
    ) {
        val pose: AvatarPose
        val poseRevision: Long
        if (isAnimesh) {
            val st = coordinator.animeshStateFor(ownerLocalId) ?: return
            pose = st.pose
            poseRevision = st.poseRevision
        } else {
            val st = coordinator.stateFor(ownerLocalId) ?: return
            if (st.jellyDolled) return
            pose = st.pose
            poseRevision = st.poseRevision
        }
        if (drawn.appliedPoseRevision == poseRevision) return
        if (drawn.isGpuSkinned) {
            uploadBonePalette(skin, pose, drawn, rm)
            drawn.appliedPoseRevision = poseRevision
            return
        }
        if (cpuFaces == null || cpuFaces.size != drawn.faces.size) return
        val pal = MeshSkinner.palette(skin, pose)
        val skinned = cpuFaces.map { MeshSkinner.skinFace(it, skin, pose, pal) }
        updateFacesAndBounds(drawn, skinned, rm)
        drawn.appliedPoseRevision = poseRevision
    }

    private fun updateFacesAndBounds(drawn: WorldRenderer.Drawn, skinned: List<MeshFace>, rm: RenderableManager) {
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var maxZ = -Float.MAX_VALUE
        var any = false
        for (i in drawn.faces.indices) {
            val box = if (sharedPool != null) {
                Geometry.updateVertices(engine, drawn.faces[i], skinned[i], sharedPool.geometryScratchPool)
            } else {
                Geometry.updateVertices(engine, drawn.faces[i], skinned[i])
            } ?: continue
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
        if (any) {
            val box = Box(
                (minX + maxX) / 2f,
                (minY + maxY) / 2f,
                (minZ + maxZ) / 2f,
                ((maxX - minX) / 2f).coerceAtLeast(1e-3f),
                ((maxY - minY) / 2f).coerceAtLeast(1e-3f),
                ((maxZ - minZ) / 2f).coerceAtLeast(1e-3f),
            )
            drawn.localBoundingBox = box
            WorldRenderOptimization.SplitRenderableLifecycle.forEachEntity(drawn.entity, drawn.blendEntity) { ent ->
                val ri = rm.getInstance(ent)
                if (ri != 0) {
                    rm.setAxisAlignedBoundingBox(ri, box)
                }
            }
        }
    }

    fun attachmentWorldTransform(
        avatar: SimObject,
        avatarWorldPos: Vec3,
        avatarWorldRot: Quat,
        attachRoot: SimObject,
        member: SimObject,
        scene: SceneStore,
        isRigged: Boolean,
        isAnimesh: Boolean = false,
    ): Triple<Vec3, Quat, Vec3>? = coordinator.attachmentWorldTransform(
        avatar = avatar,
        avatarWorldPos = avatarWorldPos,
        avatarWorldRot = avatarWorldRot,
        attachRoot = attachRoot,
        member = member,
        scene = scene,
        isRigged = isRigged,
        isAnimesh = isAnimesh,
    )

    fun attachmentWorldTransformInto(
        avatar: SimObject,
        avatarWorldPos: Vec3,
        avatarWorldRot: Quat,
        attachRoot: SimObject,
        member: SimObject,
        scene: SceneStore,
        isRigged: Boolean,
        out: SharedAvatarPoseCoordinator.AttachmentWorldTransformScratch,
        isAnimesh: Boolean = false,
    ): Boolean = coordinator.attachmentWorldTransformInto(
        avatar = avatar,
        avatarWorldPos = avatarWorldPos,
        avatarWorldRot = avatarWorldRot,
        attachRoot = attachRoot,
        member = member,
        scene = scene,
        isRigged = isRigged,
        out = out,
        isAnimesh = isAnimesh,
    )

    fun resolveOwnerTransform(
        cache: SharedAvatarPoseCoordinator.OwnerTransformCache,
        ownerLocalId: Long,
        scene: SceneStore,
        nowNanos: Long,
    ): SharedAvatarPoseCoordinator.OwnerTransformCache.Entry? = cache.resolve(ownerLocalId, scene, coordinator, nowNanos)

    /** Release the shared bone upload staging buffers; they are reallocated lazily on the next upload. */
    fun trimBoneStagingBuffers() {
        boneStaging.clear()
    }

    fun clear() {
        boneStaging.clear()
        coordinator.clear()
    }
}

/**
 * Single reusable render-thread staging pair (`FloatArray` + off-heap direct `ByteBuffer`) for
 * synchronous Filament `RenderableManager.setBonesAsMatrices` uploads.
 *
 * Grows lazily up to [MAX_GPU_BONES] (255 joints = 16,320 B heap + 16,320 B direct native =
 * 31.875 KiB total) and releases both references on [clear] (aggressive memory trim / teardown).
 *
 * Render-thread only; intentionally unsynchronized.
 */
internal class SharedBoneStagingBuffer {
    internal var scratch: FloatArray? = null
        private set
    internal var directBuffer: ByteBuffer? = null
        private set

    inline fun stage(
        boneCount: Int,
        flatten: (FloatArray?) -> FloatArray,
    ): ByteBuffer? {
        if (boneCount !in 1..MAX_GPU_BONES) return null
        val flat = flatten(scratch)
        scratch = flat
        val neededFloats = boneCount * FLOATS_PER_BONE
        if (flat.size < neededFloats) return null
        val neededBytes = boneCount * BYTES_PER_BONE
        val buf = directBuffer?.takeIf { it.capacity() >= neededBytes }
            ?: ByteBuffer.allocateDirect(neededBytes).order(ByteOrder.nativeOrder()).also { directBuffer = it }
        buf.clear()
        buf.asFloatBuffer().put(flat, 0, neededFloats)
        buf.limit(neededBytes)
        return buf
    }

    fun clear() {
        scratch = null
        directBuffer = null
    }

    companion object {
        const val MAX_GPU_BONES: Int = 255
        const val FLOATS_PER_BONE: Int = 16
        const val BYTES_PER_BONE: Int = FLOATS_PER_BONE * Float.SIZE_BYTES
    }
}
