package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.RenderableManager
import com.google.android.filament.SkinningBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.UUID
import kotlin.math.abs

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
    internal val poseCoordinator: SharedAvatarPoseCoordinator get() = coordinator
    private val boneStaging = SharedBoneStagingBuffer()
    private val posedBoundsScratch = FloatArray(MeshSkinner.POSED_BOUNDS_SCRATCH_SIZE)
    private val cpuSkinScratch = MeshSkinner.CpuSkinScratch()
    private var cpuPaletteScratch: FloatArray? = null
    internal val skinningAtlas = AvatarSkinningAtlas<SkinningBuffer>(
        createBuffer = { boneCount ->
            SkinningBuffer.Builder()
                .boneCount(boneCount)
                .initialize(true)
                .build(engine)
        },
        destroyBuffer = { buffer ->
            engine.destroySkinningBuffer(buffer)
        },
        uploadMatrices = { buffer, data, boneCount, offset ->
            buffer.setBonesAsMatrices(engine, data, boneCount, offset)
        },
    )
    private var inBatchedSkinningFrame: Boolean = false
    private var skinningFrameIndex: Long = 0L
    private val pendingBoundsBySlice = HashMap<AvatarSkinningAtlas.Slice<SkinningBuffer>, MutableList<Drawn>>()

    fun acquireSkinningSlice(
        ownerKind: AvatarSkinningAtlas.PoolOwnerKind,
        ownerLocalId: Long,
        skin: LlMesh.MeshSkin,
        activeJointIndices: IntArray?,
        boneCount: Int,
    ): AvatarSkinningAtlas.SliceHandle<SkinningBuffer> = skinningAtlas.acquire(
        ownerKind = ownerKind,
        ownerLocalId = ownerLocalId,
        skin = skin,
        activeJointIndices = activeJointIndices,
        boneCount = boneCount,
    )

    fun acquireAttachmentSkinningSlice(
        avatarLocalId: Long,
        skin: LlMesh.MeshSkin,
        activeJointIndices: IntArray?,
        boneCount: Int,
    ): AvatarSkinningAtlas.SliceHandle<SkinningBuffer> = acquireSkinningSlice(
        ownerKind = AvatarSkinningAtlas.PoolOwnerKind.AVATAR,
        ownerLocalId = avatarLocalId,
        skin = skin,
        activeJointIndices = activeJointIndices,
        boneCount = boneCount,
    )

    fun bindAttachmentSkinningSlice(
        handle: AvatarSkinningAtlas.SliceHandle<SkinningBuffer>,
        onRebind: (buffer: SkinningBuffer, offset: Int) -> Unit,
    ) {
        skinningAtlas.bind(handle, onRebind)
    }

    fun releaseAttachmentSkinningSlice(handle: AvatarSkinningAtlas.SliceHandle<SkinningBuffer>) {
        val _ = pendingBoundsBySlice.remove(handle.slice)
        skinningAtlas.release(handle)
    }

    /** Begin a per-frame batched GPU skinning pass across rigged attachments. */
    fun beginSkinningFrame() {
        inBatchedSkinningFrame = true
        skinningFrameIndex++
        pendingBoundsBySlice.clear()
    }

    /**
     * Flush all dirty per-avatar skinning slabs queued since [beginSkinningFrame], issuing at most
     * one `setBonesAsMatrices` JNI call per active slab and running throttled posed bounds checks.
     */
    fun flushPendingSkinningUploads(rm: RenderableManager) {
        try {
            val _ = skinningAtlas.flushDirtySlabs(
                flatten = { skin, pose, activeJointIndices, scratch ->
                    coordinator.flattenBonePalette(skin, pose, activeJointIndices, scratch)
                },
                onSliceFlattened = { slice, flatPalette, poseRev ->
                    val pendingDrawns = pendingBoundsBySlice.remove(slice) ?: return@flushDirtySlabs
                    for (i in pendingDrawns.indices) {
                        val d = pendingDrawns[i]
                        if (d.jointBounds != null && shouldEvaluateGpuSkinnedBounds(
                                isRiggedAttachment = d.isRiggedAttachment,
                                lastBoundsPoseRevision = d.lastBoundsPoseRevision,
                                currentPoseRevision = poseRev,
                                entityId = d.entity,
                                frameIndex = skinningFrameIndex,
                            )
                        ) {
                            applyGpuSkinnedBounds(d, flatPalette, poseRev, rm)
                        }
                    }
                },
            )
        } finally {
            pendingBoundsBySlice.clear()
            inBatchedSkinningFrame = false
        }
    }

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

    var alwaysShowFriends: Boolean
        get() = coordinator.alwaysShowFriends
        set(value) {
            coordinator.alwaysShowFriends = value
        }

    var friendAvatarIds: Set<UUID>
        get() = coordinator.friendAvatarIds
        set(value) {
            coordinator.friendAvatarIds = value
        }

    var griefGuard: GriefGuardCoordinator?
        get() = coordinator.griefGuard
        set(value) {
            coordinator.griefGuard = value
        }

    var forceJellyDollNonSelf: Boolean
        get() = coordinator.forceJellyDollNonSelf
        set(value) {
            coordinator.forceJellyDollNonSelf = value
        }

    var avatarPhysicsDetail: Float
        get() = coordinator.avatarPhysicsDetail
        set(value) {
            coordinator.avatarPhysicsDetail = value
        }

    var selfPoserOverrides: Map<String, Quat>
        get() = coordinator.selfPoserOverrides
        set(value) {
            coordinator.selfPoserOverrides = value
        }

    var selfPoserPositionOverrides: Map<String, Vec3>
        get() = coordinator.selfPoserPositionOverrides
        set(value) {
            coordinator.selfPoserPositionOverrides = value
        }

    var avatarPoserOverrides: Map<UUID, Map<String, Quat>>
        get() = coordinator.avatarPoserOverrides
        set(value) {
            coordinator.avatarPoserOverrides = value
        }

    var avatarPoserPositionOverrides: Map<UUID, Map<String, Vec3>>
        get() = coordinator.avatarPoserPositionOverrides
        set(value) {
            coordinator.avatarPoserPositionOverrides = value
        }

    var avatarSpatialOffsets: Map<UUID, AvatarSpatialOffset>
        get() = coordinator.avatarSpatialOffsets
        set(value) {
            coordinator.avatarSpatialOffsets = value
        }

    fun applySpatialOffset(
        avatarFullId: UUID?,
        worldPos: Vec3,
        worldRot: Quat,
        isSelf: Boolean = false,
    ): Pair<Vec3, Quat> = coordinator.applySpatialOffset(avatarFullId, worldPos, worldRot, isSelf)

    var selfLiveFaceOverrides: LiveFacialOverride
        get() = coordinator.selfLiveFaceOverrides
        set(value) {
            coordinator.selfLiveFaceOverrides = value
        }

    var voiceLipSyncOverrides: Map<UUID, LiveFacialOverride>
        get() = coordinator.voiceLipSyncOverrides
        set(value) {
            coordinator.voiceLipSyncOverrides = value
        }

    var onSelfComplexityUpdated: ((AvatarComplexityReport?) -> Unit)?
        get() = coordinator.onSelfComplexityUpdated
        set(value) {
            coordinator.onSelfComplexityUpdated = value
        }

    var onNearbyComplexityUpdated: ((Map<UUID, AvatarComplexityReport>) -> Unit)?
        get() = coordinator.onNearbyComplexityUpdated
        set(value) {
            coordinator.onNearbyComplexityUpdated = value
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
        pbrFaceVisibleResolver: ((SimObject, Int) -> Boolean)? = null,
        triangleLookup: ((SimObject) -> Int)? = null,
        meshDecodeVersion: Long = -1L,
        frustumCuller: FrustumCuller? = null,
        batterySaverEnabled: Boolean = false,
        governorTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        maxSkinDistanceMeters: Float = 96f,
        nameLookup: ((SimObject) -> String?)? = null,
        effectiveMaxAvatarComplexity: Int = maxAvatarComplexity,
        faceCountLookup: ((SimObject) -> Int?)? = null,
        isRiggedLookup: ((SimObject) -> Boolean)? = null,
        maxNonImpostorAvatars: Int = RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS,
        maxActiveWorldAnimesh: Int = RenderTierPolicy.UNRESTRICTED_MAX_ACTIVE_WORLD_ANIMESH,
        exemptMaxAvatarComplexity: Int = RenderTierPolicy.UNRESTRICTED_EXEMPT_MAX_AVATAR_COMPLEXITY,
        maxMorphedRemoteAvatars: Int = RenderTierPolicy.UNRESTRICTED_MAX_MORPHED_REMOTE_AVATARS,
        avatarMorphMaxDistanceMeters: Float = RenderTierPolicy.UNRESTRICTED_AVATAR_MORPH_DISTANCE_METERS,
        gpuMorphTargetsSupported: Boolean,
        animeshCullRadiusLookup: ((Long) -> Float?)? = null,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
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
        pbrFaceVisibleResolver = pbrFaceVisibleResolver,
        triangleLookup = triangleLookup,
        meshDecodeVersion = meshDecodeVersion,
        frustumCuller = frustumCuller,
        batterySaverEnabled = batterySaverEnabled,
        governorTier = governorTier,
        maxSkinDistanceMeters = maxSkinDistanceMeters,
        nameLookup = nameLookup,
        effectiveMaxAvatarComplexity = effectiveMaxAvatarComplexity,
        faceCountLookup = faceCountLookup,
        isRiggedLookup = isRiggedLookup,
        maxNonImpostorAvatars = maxNonImpostorAvatars,
        maxActiveWorldAnimesh = maxActiveWorldAnimesh,
        exemptMaxAvatarComplexity = exemptMaxAvatarComplexity,
        maxMorphedRemoteAvatars = maxMorphedRemoteAvatars,
        avatarMorphMaxDistanceMeters = avatarMorphMaxDistanceMeters,
        gpuMorphTargetsSupported = gpuMorphTargetsSupported,
        animeshCullRadiusLookup = animeshCullRadiusLookup,
        deviceTier = deviceTier,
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
        pbrFaceVisibleResolver: ((SimObject, Int) -> Boolean)? = null,
        triangleLookup: ((SimObject) -> Int)? = null,
        meshDecodeVersion: Long = -1L,
        frustumCuller: FrustumCuller? = null,
        batterySaverEnabled: Boolean = false,
        governorTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        maxSkinDistanceMeters: Float = 96f,
        nameLookup: ((SimObject) -> String?)? = null,
        effectiveMaxAvatarComplexity: Int = maxAvatarComplexity,
        faceCountLookup: ((SimObject) -> Int?)? = null,
        isRiggedLookup: ((SimObject) -> Boolean)? = null,
        maxNonImpostorAvatars: Int = RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS,
        maxActiveWorldAnimesh: Int = RenderTierPolicy.UNRESTRICTED_MAX_ACTIVE_WORLD_ANIMESH,
        exemptMaxAvatarComplexity: Int = RenderTierPolicy.UNRESTRICTED_EXEMPT_MAX_AVATAR_COMPLEXITY,
        maxMorphedRemoteAvatars: Int = RenderTierPolicy.UNRESTRICTED_MAX_MORPHED_REMOTE_AVATARS,
        avatarMorphMaxDistanceMeters: Float = RenderTierPolicy.UNRESTRICTED_AVATAR_MORPH_DISTANCE_METERS,
        gpuMorphTargetsSupported: Boolean,
        animeshCullRadiusLookup: ((Long) -> Float?)? = null,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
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
        pbrFaceVisibleResolver = pbrFaceVisibleResolver,
        triangleLookup = triangleLookup,
        meshDecodeVersion = meshDecodeVersion,
        frustumCuller = frustumCuller,
        batterySaverEnabled = batterySaverEnabled,
        governorTier = governorTier,
        maxSkinDistanceMeters = maxSkinDistanceMeters,
        nameLookup = nameLookup,
        effectiveMaxAvatarComplexity = effectiveMaxAvatarComplexity,
        faceCountLookup = faceCountLookup,
        isRiggedLookup = isRiggedLookup,
        maxNonImpostorAvatars = maxNonImpostorAvatars,
        maxActiveWorldAnimesh = maxActiveWorldAnimesh,
        exemptMaxAvatarComplexity = exemptMaxAvatarComplexity,
        maxMorphedRemoteAvatars = maxMorphedRemoteAvatars,
        avatarMorphMaxDistanceMeters = avatarMorphMaxDistanceMeters,
        gpuMorphTargetsSupported = gpuMorphTargetsSupported,
        animeshCullRadiusLookup = animeshCullRadiusLookup,
        deviceTier = deviceTier,
    )

    fun resetRemoteVertexMorphToNeutral(avatarLocalId: Long): Boolean = coordinator.resetRemoteVertexMorphToNeutral(avatarLocalId)

    fun stateFor(avatarLocalId: Long): SharedAvatarPoseCoordinator.AvatarState? = coordinator.stateFor(avatarLocalId)
    fun poseFor(avatarLocalId: Long): AvatarPose? = coordinator.poseFor(avatarLocalId)
    fun animeshPoseFor(objectLocalId: Long): AvatarPose? = coordinator.animeshPoseFor(objectLocalId)

    fun eyeOffsetZ(avatar: SimObject?, scene: SceneStore, isSeated: Boolean = false): Float = coordinator.eyeOffsetZ(avatar, scene, isSeated)
    fun animeshPoseRevision(objectLocalId: Long): Long = coordinator.animeshPoseRevision(objectLocalId)
    fun isJellyDolled(avatarLocalId: Long): Boolean = coordinator.isJellyDolled(avatarLocalId)
    fun jellyDollCount(): Int = coordinator.jellyDollCount()
    val jellyDollStateVersion: Long get() = coordinator.jellyDollStateVersion
    fun complexityReportFor(avatarFullId: UUID): AvatarComplexityReport? = coordinator.complexityReportFor(avatarFullId)
    fun complexityReportForLocalId(avatarLocalId: Long): AvatarComplexityReport? = coordinator.complexityReportForLocalId(avatarLocalId)
    fun nearbyComplexityReports(): Map<UUID, AvatarComplexityReport> = coordinator.nearbyComplexityReports()
    fun selfComplexityReport(): AvatarComplexityReport? = coordinator.selfComplexityReport()

    fun isClassicSlotHidden(avatarLocalId: Long, bakedSlot: Int): Boolean = coordinator.isClassicSlotHidden(avatarLocalId, bakedSlot)

    fun refreshHiddenClassicSlots(
        scene: SceneStore,
        readyAttachmentIds: Set<Long>,
        pbrResolver: ((SimObject, Int) -> ResolvedPbr?)? = null,
        readyAttachmentsVersion: Long = -1L,
        materialVersion: Long = -1L,
        baseColorResolver: ((SimObject, Int) -> UUID?)? = null,
        faceCountLookup: ((SimObject) -> Int?)? = null,
        pbrFaceVisibleResolver: ((SimObject, Int) -> Boolean)? = null,
        isRiggedLookup: ((SimObject) -> Boolean)? = null,
    ): Set<Long> = coordinator.refreshHiddenClassicSlots(
        scene = scene,
        readyAttachmentIds = readyAttachmentIds,
        pbrResolver = pbrResolver,
        readyAttachmentsVersion = readyAttachmentsVersion,
        materialVersion = materialVersion,
        baseColorResolver = baseColorResolver,
        faceCountLookup = faceCountLookup,
        pbrFaceVisibleResolver = pbrFaceVisibleResolver,
        isRiggedLookup = isRiggedLookup,
    )

    fun refreshHiddenClassicSlots(
        all: List<SimObject>,
        scene: SceneStore,
        readyAttachmentIds: Set<Long>,
        pbrResolver: ((SimObject, Int) -> ResolvedPbr?)? = null,
        readyAttachmentsVersion: Long = -1L,
        materialVersion: Long = -1L,
        baseColorResolver: ((SimObject, Int) -> UUID?)? = null,
        faceCountLookup: ((SimObject) -> Int?)? = null,
        pbrFaceVisibleResolver: ((SimObject, Int) -> Boolean)? = null,
        isRiggedLookup: ((SimObject) -> Boolean)? = null,
    ): Set<Long> = coordinator.refreshHiddenClassicSlots(
        all = all,
        scene = scene,
        readyAttachmentIds = readyAttachmentIds,
        pbrResolver = pbrResolver,
        readyAttachmentsVersion = readyAttachmentsVersion,
        materialVersion = materialVersion,
        baseColorResolver = baseColorResolver,
        faceCountLookup = faceCountLookup,
        pbrFaceVisibleResolver = pbrFaceVisibleResolver,
        isRiggedLookup = isRiggedLookup,
    )

    /** Upload a freshly skinned system avatar body for [avatarLocalId]. Caller owns the returned [GpuFace]s. */
    fun buildAvatarBodyFaces(
        avatarLocalId: Long,
        fallbackScaleZ: Float,
        retainWireframeIndices: Boolean = false,
    ): List<GpuFace> {
        val st = coordinator.stateFor(avatarLocalId)
        val pose = st?.pose ?: AvatarRig.computePose(fallbackScaleZ)
        val vertexMorphs = st?.effectiveVertexMorphs ?: ClassicVertexMorphWeights.NEUTRAL
        return if (sharedPool != null) {
            AvatarBodyMesh.skinFor(pose, vertexMorphs).map {
                Geometry.upload(engine, it, sharedPool.geometryScratchPool, retainWireframeIndices = retainWireframeIndices)
            }
        } else {
            AvatarBodyMesh.skinFor(pose, vertexMorphs).map {
                Geometry.upload(engine, it, retainWireframeIndices = retainWireframeIndices)
            }
        }
    }

    private val morphWeightsScratch = FloatArray(ClassicVertexMorphWeights.TARGET_COUNT)

    /** Apply classic facial [weights] to a single Filament renderable [entity] via `setMorphWeights`. */
    fun applyMorphWeightsToEntity(
        entity: Int,
        weights: ClassicVertexMorphWeights,
        rm: RenderableManager,
    ) {
        if (entity == 0) return
        val inst = rm.getInstance(entity)
        if (inst == 0) return
        weights.writeToFloatArray(morphWeightsScratch)
        rm.setMorphWeights(inst, morphWeightsScratch, 0)
    }

    /**
     * Apply classic facial [weights] to both the primary opaque renderable and any companion blend
     * renderable of [drawn] via `RenderableManager.setMorphWeights`.
     */
    fun uploadAvatarBodyMorphWeights(
        weights: ClassicVertexMorphWeights,
        drawn: Drawn,
        rm: RenderableManager,
    ) {
        weights.writeToFloatArray(morphWeightsScratch)
        WorldRenderOptimization.SplitRenderableLifecycle.forEachEntity(drawn.entity, drawn.blendEntity) { ent ->
            val inst = rm.getInstance(ent)
            if (inst != 0) {
                rm.setMorphWeights(inst, morphWeightsScratch, 0)
            }
        }
    }

    /**
     * Upload bind-pose compacted [compacted] with GPU bone weights for hardware skinning.
     */
    fun buildGpuSkinnedAvatarBodyFaces(
        compacted: MeshSkinner.CompactedRiggedMesh = AvatarBodyMesh.COMPACTED_MESH,
        retainWireframeIndices: Boolean = false,
    ): List<GpuFace> {
        val maxIdx = (compacted.boneCount - 1).coerceIn(0, SharedBoneStagingBuffer.MAX_GPU_BONES)
        if (compacted !== AvatarBodyMesh.COMPACTED_MESH) {
            return if (sharedPool != null) {
                Geometry.uploadConsolidatedRigged(
                    engine,
                    compacted.faces,
                    maxIdx,
                    sharedPool.geometryScratchPool,
                    remapVertexFetch = false,
                    retainWireframeIndices = retainWireframeIndices,
                )
            } else {
                Geometry.uploadConsolidatedRigged(
                    engine,
                    compacted.faces,
                    maxIdx,
                    remapVertexFetch = false,
                    retainWireframeIndices = retainWireframeIndices,
                )
            }
        }
        if (sharedPool != null) {
            val key = SharedGeometryKey.RiggedMesh(
                assetId = SharedGeometryKey.RiggedMesh.AVATAR_BODY_MESH_ASSET_ID,
                lod = SharedGeometryKey.RiggedMesh.AVATAR_BODY_LOD,
                maxBoneIndex = maxIdx,
                maxBonesLimit = SharedBoneStagingBuffer.MAX_GPU_BONES,
                meshLevelCompacted = true,
            )
            val entry = sharedPool.getGeometry(key)
            val existingPacked = entry?.currentFilamentPacked()
            if (existingPacked != null) {
                sharedPool.recordPackedHit()
                val stagingPool = if (sharedPool.isBackendSwapPinned) null else sharedPool.geometryScratchPool
                val uploaded = Geometry.uploadPacked(
                    engine,
                    existingPacked,
                    stagingPool,
                    retainWireframeIndices = retainWireframeIndices,
                )
                sharedPool.consumeGeometryAfterGpuUpload(key, keepCpuFacesForSkinning = false)
                return uploaded
            }
            if (sharedPool.isBackendSwapPinned) {
                val layout = Geometry.selectConsolidatedVertexLayout(compacted.faces)
                val packed = compacted.faces.map {
                    Geometry.packRiggedFace(
                        it,
                        maxIdx,
                        sharedPool.geometryScratchPool,
                        vertexLayout = layout,
                        remapVertexFetch = false,
                    )
                }
                val uploaded = Geometry.uploadPacked(
                    engine,
                    packed,
                    stagingPool = null,
                    retainWireframeIndices = retainWireframeIndices,
                )
                sharedPool.attachFilamentPacked(key, compacted.faces, packed)
                return uploaded
            }
            val uploaded = Geometry.uploadConsolidatedRigged(
                engine,
                compacted.faces,
                maxIdx,
                sharedPool.geometryScratchPool,
                remapVertexFetch = false,
                retainWireframeIndices = retainWireframeIndices,
            )
            sharedPool.consumeGeometryAfterGpuUpload(key, keepCpuFacesForSkinning = false)
            return uploaded
        }
        return Geometry.uploadConsolidatedRigged(
            engine,
            compacted.faces,
            maxIdx,
            remapVertexFetch = false,
            retainWireframeIndices = retainWireframeIndices,
        )
    }

    /** Push initial GPU bone palette onto a freshly built GPU-skinned system avatar body. */
    fun uploadInitialAvatarBodyBones(
        avatarLocalId: Long,
        fallbackScaleZ: Float,
        drawn: Drawn,
        rm: RenderableManager,
    ) {
        val state = coordinator.stateFor(avatarLocalId)
        val pose = state?.pose ?: AvatarRig.computePose(fallbackScaleZ)
        val poseRevision = state?.poseRevision ?: -1L
        uploadBonePalette(AvatarBodyMesh.SKIN, pose, drawn, rm, poseRevision = poseRevision)
    }

    /** Upload freshly CPU-skinned faces for a rigged mesh attachment or Animesh object. Caller owns the returned [GpuFace]s. */
    fun buildRiggedFaces(
        ownerLocalId: Long,
        isAnimesh: Boolean,
        decoded: LlMesh.Decoded,
        fallbackScaleZ: Float,
        retainWireframeIndices: Boolean = false,
    ): List<GpuFace>? {
        val skin = decoded.skin ?: return null
        val pose = resolveRiggedPose(ownerLocalId, isAnimesh, fallbackScaleZ)
        val pal = MeshSkinner.palette(skin, pose)
        return decoded.faces.map { face ->
            val skinned = MeshSkinner.skinFace(face, skin, pose, pal)
            if (sharedPool != null) {
                Geometry.upload(engine, skinned, sharedPool.geometryScratchPool, retainWireframeIndices = retainWireframeIndices)
            } else {
                Geometry.upload(engine, skinned, retainWireframeIndices = retainWireframeIndices)
            }
        }
    }

    /** Upload static bind-pose rigged faces with GPU bone indices + weights for hardware vertex skinning. */
    fun buildGpuSkinnedFaces(
        faces: List<MeshFace>,
        boneCount: Int,
        assetId: UUID? = null,
        lod: String? = null,
        meshLevelCompacted: Boolean = false,
        retainWireframeIndices: Boolean = false,
    ): List<GpuFace>? {
        if (boneCount !in 1..SharedBoneStagingBuffer.MAX_GPU_BONES || faces.isEmpty()) return null
        val maxIdx = boneCount - 1
        if (sharedPool != null && assetId != null && lod != null) {
            val key = SharedGeometryKey.RiggedMesh(
                assetId = assetId,
                lod = lod,
                maxBoneIndex = maxIdx,
                maxBonesLimit = SharedBoneStagingBuffer.MAX_GPU_BONES,
                meshLevelCompacted = meshLevelCompacted,
            )
            val entry = sharedPool.getGeometry(key)
            val existingPacked = entry?.currentFilamentPacked()
            if (existingPacked != null) {
                sharedPool.recordPackedHit()
                val stagingPool = if (sharedPool.isBackendSwapPinned) null else sharedPool.geometryScratchPool
                val uploaded = Geometry.uploadPacked(
                    engine,
                    existingPacked,
                    stagingPool,
                    retainWireframeIndices = retainWireframeIndices,
                )
                sharedPool.consumeGeometryAfterGpuUpload(key, keepCpuFacesForSkinning = false)
                return uploaded
            }
            if (sharedPool.isBackendSwapPinned) {
                val layout = Geometry.selectConsolidatedVertexLayout(faces)
                val packed = faces.map {
                    Geometry.packRiggedFace(it, maxIdx, sharedPool.geometryScratchPool, vertexLayout = layout)
                }
                val uploaded = Geometry.uploadPacked(
                    engine,
                    packed,
                    stagingPool = null,
                    retainWireframeIndices = retainWireframeIndices,
                )
                sharedPool.attachFilamentPacked(key, faces, packed)
                return uploaded
            }
            val uploaded = Geometry.uploadConsolidatedRigged(
                engine,
                faces,
                maxIdx,
                sharedPool.geometryScratchPool,
                retainWireframeIndices = retainWireframeIndices,
            )
            sharedPool.consumeGeometryAfterGpuUpload(key, keepCpuFacesForSkinning = false)
            return uploaded
        }
        return Geometry.uploadConsolidatedRigged(
            engine,
            faces,
            maxIdx,
            retainWireframeIndices = retainWireframeIndices,
        )
    }

    /** Evaluate initial posed bounds `[cx, cy, cz, hx, hy, hz]` for a system avatar body into [outBounds]. */
    fun evaluateInitialAvatarBodyBounds(
        avatarLocalId: Long,
        fallbackScaleZ: Float,
        outBounds: FloatArray,
        activeJointIndices: IntArray? = AvatarBodyMesh.COMPACTED_MESH.activeJointIndices,
        jointBounds: MeshSkinner.JointBounds = AvatarBodyMesh.COMPACTED_JOINT_BOUNDS,
    ): Boolean {
        val pose = coordinator.poseFor(avatarLocalId) ?: AvatarRig.computePose(fallbackScaleZ)
        val flat = coordinator.flattenBonePalette(AvatarBodyMesh.SKIN, pose, activeJointIndices, boneStaging.scratch)
        return coordinator.evaluatePosedBounds(jointBounds, flat, outBounds)
    }

    /** Evaluate initial posed bounds `[cx, cy, cz, hx, hy, hz]` for a rigged attachment or Animesh into [outBounds]. */
    fun evaluateInitialRiggedBounds(
        ownerAvatarLocalId: Long?,
        objectLocalId: Long,
        isAnimesh: Boolean,
        fallbackScaleZ: Float,
        skin: LlMesh.MeshSkin,
        jointBounds: MeshSkinner.JointBounds?,
        outBounds: FloatArray,
        activeJointIndices: IntArray? = null,
    ): Boolean {
        if (jointBounds == null) return false
        val pose = resolveRiggedPose(if (isAnimesh) objectLocalId else ownerAvatarLocalId, isAnimesh, fallbackScaleZ)
        val flat = coordinator.flattenBonePalette(skin, pose, activeJointIndices, boneStaging.scratch)
        return coordinator.evaluatePosedBounds(jointBounds, flat, outBounds)
    }

    /** Push initial GPU bone palette onto a freshly built GPU-skinned entity so frame 0 renders posed. */
    fun uploadInitialBones(
        ownerAvatarLocalId: Long?,
        objectLocalId: Long,
        isAnimesh: Boolean,
        fallbackScaleZ: Float,
        drawn: Drawn,
        rm: RenderableManager,
    ) {
        val skin = drawn.riggedSkin ?: return
        val pose = resolveRiggedPose(if (isAnimesh) objectLocalId else ownerAvatarLocalId, isAnimesh, fallbackScaleZ)
        val poseRevision = if (isAnimesh) {
            coordinator.animeshPoseRevision(objectLocalId)
        } else {
            ownerAvatarLocalId?.let { coordinator.stateFor(it)?.poseRevision } ?: -1L
        }
        uploadBonePalette(skin, pose, drawn, rm, poseRevision = poseRevision)
    }

    private fun resolveRiggedPose(ownerLocalId: Long?, isAnimesh: Boolean, fallbackScaleZ: Float): AvatarPose = resolveRiggedPose(coordinator, ownerLocalId, isAnimesh, fallbackScaleZ)

    /**
     * Filament bone upload encoding used for Second Life skeletons.
     * Always [MATRICES] (`setBonesAsMatrices`), never quaternions, because Fitted Mesh and
     * Bento collision volumes rely on non-uniform bone scaling.
     */
    internal enum class BoneUploadMode {
        MATRICES,
    }

    internal companion object {
        /**
         * Hysteresis threshold (meters) guarding Filament `RenderableManager.setAxisAlignedBoundingBox`
         * against redundant native calls during idle skeletal micro-motion. Kept strictly below
         * [MeshSkinner.DEFAULT_POSED_BOUNDS_MARGIN] (`0.15f`) so posed vertices remain enclosed.
         */
        const val POSED_AABB_HYSTERESIS_METERS: Float = 0.05f

        /**
         * Frame stagger cadence for GPU-skinned rigged attachment posed-AABB re-evaluation during
         * steady-state animation so at most ~1/8th of attachments evaluate bounds on any frame.
         */
        internal const val RIGGED_ATTACHMENT_BOUNDS_STAGGER_FRAMES: Int = 8

        /**
         * Pose revision jump that forces immediate posed-AABB re-evaluation for a rigged
         * attachment (e.g. after returning from frustum culling or a teleport/animation jump).
         */
        internal const val RIGGED_ATTACHMENT_BOUNDS_MIN_POSE_DELTA: Long = 8L

        /**
         * Decide whether [evaluateAndApplyGpuSkinnedBounds] should run for an entity on the
         * current pose tick. Always evaluates on first pose, for non-attachment entities (avatar
         * body / Animesh), on large pose-revision jumps, or on the entity's staggered frame slot.
         */
        internal fun shouldEvaluateGpuSkinnedBounds(
            isRiggedAttachment: Boolean,
            lastBoundsPoseRevision: Long,
            currentPoseRevision: Long,
            entityId: Int,
            frameIndex: Long,
            staggerInterval: Int = RIGGED_ATTACHMENT_BOUNDS_STAGGER_FRAMES,
            minPoseDelta: Long = RIGGED_ATTACHMENT_BOUNDS_MIN_POSE_DELTA,
        ): Boolean {
            if (!isRiggedAttachment || lastBoundsPoseRevision < 0L || staggerInterval <= 1) return true
            if (currentPoseRevision >= 0L && abs(currentPoseRevision - lastBoundsPoseRevision) >= minPoseDelta) {
                return true
            }
            val bucket = ((entityId.toLong() and 0x7FFF_FFFFL) + frameIndex) % staggerInterval.toLong()
            return bucket == 0L
        }

        fun shouldUpdateFilamentBoundingBox(
            current: Box,
            cx: Float,
            cy: Float,
            cz: Float,
            hx: Float,
            hy: Float,
            hz: Float,
            threshold: Float = POSED_AABB_HYSTERESIS_METERS,
        ): Boolean {
            val curCtr = current.center
            val curHe = current.halfExtent
            return abs(curCtr[0] - cx) > threshold ||
                abs(curCtr[1] - cy) > threshold ||
                abs(curCtr[2] - cz) > threshold ||
                abs(curHe[0] - hx) > threshold ||
                abs(curHe[1] - hy) > threshold ||
                abs(curHe[2] - hz) > threshold
        }

        internal inline fun evaluateAndApplyGpuSkinnedBounds(
            coordinator: SharedAvatarPoseCoordinator,
            jointBounds: MeshSkinner.JointBounds,
            flatPalette: FloatArray,
            boundsScratch: FloatArray,
            currentBox: Box,
            appliedScale: Vec3,
            margin: Float = MeshSkinner.DEFAULT_POSED_BOUNDS_MARGIN,
            hysteresis: Float = POSED_AABB_HYSTERESIS_METERS,
            onBoundsUpdated: (
                box: Box,
                localHalfExtents: Vec3,
                cullingLocalHalfExtents: Vec3,
                worldHalfExtents: Vec3,
                cullingWorldHalfExtents: Vec3,
            ) -> Unit,
        ): Boolean {
            if (!coordinator.evaluatePosedBounds(jointBounds, flatPalette, boundsScratch, margin = margin)) {
                return false
            }
            val cx = boundsScratch[0]
            val cy = boundsScratch[1]
            val cz = boundsScratch[2]
            val hx = boundsScratch[3]
            val hy = boundsScratch[4]
            val hz = boundsScratch[5]
            if (!shouldUpdateFilamentBoundingBox(currentBox, cx, cy, cz, hx, hy, hz, threshold = hysteresis)) {
                return false
            }
            val box = Box(cx, cy, cz, hx, hy, hz)
            val localHalf = Vec3(hx, hy, hz)
            val cullingLocalHalf = cullingLocalHalfExtentsFromBox(localHalf, box)
            val sx = abs(appliedScale.x)
            val sy = abs(appliedScale.y)
            val sz = abs(appliedScale.z)
            val worldHalf = Vec3(
                maxOf(0.04f, sx * localHalf.x),
                maxOf(0.04f, sy * localHalf.y),
                maxOf(0.04f, sz * localHalf.z),
            )
            val cullingWorldHalf = Vec3(
                maxOf(0.04f, sx * cullingLocalHalf.x),
                maxOf(0.04f, sy * cullingLocalHalf.y),
                maxOf(0.04f, sz * cullingLocalHalf.z),
            )
            onBoundsUpdated(box, localHalf, cullingLocalHalf, worldHalf, cullingWorldHalf)
            return true
        }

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

        internal inline fun uploadStagedBonePalette(
            coordinator: SharedAvatarPoseCoordinator,
            staging: SharedBoneStagingBuffer,
            skin: LlMesh.MeshSkin,
            pose: AvatarPose,
            boneCount: Int,
            activeJointIndices: IntArray?,
            hasSkinningBuffer: Boolean,
            hasPrimaryRenderable: Boolean,
            hasBlendRenderable: Boolean,
            uploadToSkinningBuffer: (ByteBuffer, Int, BoneUploadMode) -> Unit,
            uploadToPrimaryRenderable: (ByteBuffer, Int, BoneUploadMode) -> Unit,
            uploadToBlendRenderable: (ByteBuffer, Int, BoneUploadMode) -> Unit,
        ): Boolean {
            if (boneCount !in 1..SharedBoneStagingBuffer.MAX_GPU_BONES) return false
            if (!hasPrimaryRenderable) return false
            val buf = staging.stage(boneCount) { scratch ->
                coordinator.flattenBonePalette(skin, pose, activeJointIndices, scratch)
            } ?: return false
            if (hasSkinningBuffer) {
                uploadToSkinningBuffer(buf, boneCount, BoneUploadMode.MATRICES)
            } else {
                uploadToPrimaryRenderable(buf, boneCount, BoneUploadMode.MATRICES)
                if (hasBlendRenderable) {
                    buf.rewind()
                    uploadToBlendRenderable(buf, boneCount, BoneUploadMode.MATRICES)
                }
            }
            return true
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
            activeJointIndices: IntArray? = null,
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
                coordinator.flattenBonePalette(skin, pose, activeJointIndices, scratch)
            } ?: return false
            upload(buf, boneCount)
            return true
        }

        /**
         * Allocation-free CPU skinning loop reusing [paletteScratch] and [skinScratch] across
         * faces and pose updates, invoking [updateFace] with raw vertex arrays (backed by
         * `Geometry.updateVertices`) and reporting the union bounds `(minX, minY, minZ, maxX, maxY, maxZ)`
         * via [onUnionBounds].
         */
        internal inline fun skinFacesCpuInto(
            skin: LlMesh.MeshSkin,
            pose: AvatarPose,
            cpuFaces: List<MeshFace>,
            paletteScratch: FloatArray?,
            skinScratch: MeshSkinner.CpuSkinScratch,
            activeJointIndices: IntArray? = null,
            onPaletteScratch: (FloatArray) -> Unit,
            updateFace: (
                faceIndex: Int,
                vertexCount: Int,
                positions: FloatArray,
                normals: FloatArray,
                uvs: FloatArray,
                indices: IntArray,
                outBoundsMinMax: FloatArray,
            ) -> Boolean,
            onUnionBounds: (minX: Float, minY: Float, minZ: Float, maxX: Float, maxY: Float, maxZ: Float) -> Unit,
        ): Boolean {
            val flatPalette = if (activeJointIndices != null) {
                MeshSkinner.paletteCompactedInto(skin, pose, activeJointIndices, paletteScratch)
            } else {
                MeshSkinner.paletteInto(skin, pose, paletteScratch)
            }
            onPaletteScratch(flatPalette)
            val paletteJointCount = activeJointIndices?.size ?: skin.jointNames.size
            val _ = MeshSkinner.prepareNormalMatrices(flatPalette, skinScratch, paletteJointCount)
            var minX = Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var minZ = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            var maxZ = -Float.MAX_VALUE
            var any = false
            val faceBounds = skinScratch.boundsMinMax
            for (i in cpuFaces.indices) {
                val face = cpuFaces[i]
                val vertexCount = MeshSkinner.skinFaceInto(
                    face = face,
                    skin = skin,
                    pose = pose,
                    flatPalette = flatPalette,
                    scratch = skinScratch,
                    paletteJointCount = paletteJointCount,
                    normalMatricesPrepared = true,
                )
                if (vertexCount <= 0) continue
                if (!updateFace(i, vertexCount, skinScratch.positions, skinScratch.normals, face.uvs, face.indices, faceBounds)) {
                    continue
                }
                minX = minOf(minX, faceBounds[0])
                minY = minOf(minY, faceBounds[1])
                minZ = minOf(minZ, faceBounds[2])
                maxX = maxOf(maxX, faceBounds[3])
                maxY = maxOf(maxY, faceBounds[4])
                maxZ = maxOf(maxZ, faceBounds[5])
                any = true
            }
            if (any) {
                onUnionBounds(minX, minY, minZ, maxX, maxY, maxZ)
            }
            return any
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
        drawn: Drawn,
        isSystemAvatar: Boolean,
        objectLocalId: Long,
        fallbackScaleZ: Float,
        rm: RenderableManager,
    ) {
        if (!drawn.isGpuSkinned || drawn.boneCount !in 1..SharedBoneStagingBuffer.MAX_GPU_BONES) return
        val skinningBuffer = drawn.skinningBuffer
        val targetUsesSharedBuffer = skinningBuffer != null && (entity == drawn.entity || entity == drawn.blendEntity)
        val ri = if (targetUsesSharedBuffer) 0 else rm.getInstance(entity)
        if (!targetUsesSharedBuffer && ri == 0) return
        val slice = drawn.skinningSlice
        if (targetUsesSharedBuffer && slice != null) {
            val pose = resolveActivePose(
                coordinator = coordinator,
                isSystemAvatar = isSystemAvatar,
                isAnimesh = drawn.isAnimesh,
                objectLocalId = objectLocalId,
                animeshRootLocalId = drawn.animeshRootLocalId,
                ownerAvatarLocalId = drawn.ownerAvatarLocalId,
                fallbackScaleZ = fallbackScaleZ,
            )
            val _ = skinningAtlas.uploadSliceImmediate(
                handle = slice,
                pose = pose,
                poseRevision = -1L,
                forceUpload = true,
            ) { s, p, active, scratch ->
                coordinator.flattenBonePalette(s, p, active, scratch)
            }
            return
        }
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
            activeJointIndices = drawn.activeJointIndices,
        ) { buf, count ->
            if (targetUsesSharedBuffer) {
                skinningBuffer.setBonesAsMatrices(engine, buf, count, drawn.skinningBufferOffset)
            } else {
                rm.setBonesAsMatrices(ri, buf, count, 0)
            }
        }
    }

    private fun uploadBonePalette(
        skin: LlMesh.MeshSkin,
        pose: AvatarPose,
        drawn: Drawn,
        rm: RenderableManager,
        poseRevision: Long = -1L,
    ) {
        val boneCount = drawn.boneCount
        if (boneCount !in 1..SharedBoneStagingBuffer.MAX_GPU_BONES) return
        val ri = rm.getInstance(drawn.entity)
        if (ri == 0) return
        val slice = drawn.skinningSlice
        if (slice != null) {
            val flatPalette = skinningAtlas.uploadSliceImmediate(
                handle = slice,
                pose = pose,
                poseRevision = poseRevision,
            ) { s, p, active, scratch ->
                coordinator.flattenBonePalette(s, p, active, scratch)
            }
            if (flatPalette != null && drawn.jointBounds != null && shouldEvaluateGpuSkinnedBounds(
                    isRiggedAttachment = drawn.isRiggedAttachment,
                    lastBoundsPoseRevision = drawn.lastBoundsPoseRevision,
                    currentPoseRevision = poseRevision,
                    entityId = drawn.entity,
                    frameIndex = skinningFrameIndex,
                )
            ) {
                applyGpuSkinnedBounds(drawn, flatPalette, poseRevision, rm)
            }
            return
        }
        val skinningBuffer = drawn.skinningBuffer
        val blendRi = if (skinningBuffer == null && drawn.blendEntity != 0) rm.getInstance(drawn.blendEntity) else 0
        val uploaded = uploadStagedBonePalette(
            coordinator = coordinator,
            staging = boneStaging,
            skin = skin,
            pose = pose,
            boneCount = boneCount,
            activeJointIndices = drawn.activeJointIndices,
            hasSkinningBuffer = skinningBuffer != null,
            hasPrimaryRenderable = true,
            hasBlendRenderable = blendRi != 0,
            uploadToSkinningBuffer = { buf, count, _ ->
                skinningBuffer!!.setBonesAsMatrices(engine, buf, count, drawn.skinningBufferOffset)
            },
            uploadToPrimaryRenderable = { buf, count, _ ->
                rm.setBonesAsMatrices(ri, buf, count, 0)
            },
            uploadToBlendRenderable = { buf, count, _ ->
                rm.setBonesAsMatrices(blendRi, buf, count, 0)
            },
        )
        if (!uploaded) return
        val flatPalette = boneStaging.scratch
        if (flatPalette != null && drawn.jointBounds != null && shouldEvaluateGpuSkinnedBounds(
                isRiggedAttachment = drawn.isRiggedAttachment,
                lastBoundsPoseRevision = drawn.lastBoundsPoseRevision,
                currentPoseRevision = poseRevision,
                entityId = drawn.entity,
                frameIndex = skinningFrameIndex,
            )
        ) {
            applyGpuSkinnedBounds(drawn, flatPalette, poseRevision, rm)
        }
    }

    private fun applyGpuSkinnedBounds(
        drawn: Drawn,
        flatPalette: FloatArray,
        poseRevision: Long,
        rm: RenderableManager,
    ) {
        val jb = drawn.jointBounds ?: return
        if (poseRevision >= 0L) {
            drawn.lastBoundsPoseRevision = poseRevision
        }
        val _ = evaluateAndApplyGpuSkinnedBounds(
            coordinator = coordinator,
            jointBounds = jb,
            flatPalette = flatPalette,
            boundsScratch = posedBoundsScratch,
            currentBox = drawn.localBoundingBox,
            appliedScale = drawn.appliedScale,
        ) { box, localHalf, cullingLocalHalf, worldHalf, cullingWorldHalf ->
            drawn.localBoundingBox = box
            drawn.localHalfExtents = localHalf
            drawn.cullingLocalHalfExtents = cullingLocalHalf
            drawn.worldHalfExtents = worldHalf
            drawn.cullingWorldHalfExtents = cullingWorldHalf
            if (drawn.isAnimesh) {
                drawn.posedCullRadius = SharedAvatarPoseCoordinator.conservativeBoundingSphereRadius(
                    posedBoundsScratch[0],
                    posedBoundsScratch[1],
                    posedBoundsScratch[2],
                    posedBoundsScratch[3],
                    posedBoundsScratch[4],
                    posedBoundsScratch[5],
                )
            }
            WorldRenderOptimization.SplitRenderableLifecycle.forEachEntity(drawn.entity, drawn.blendEntity) { ent ->
                val inst = rm.getInstance(ent)
                if (inst != 0) {
                    rm.setAxisAlignedBoundingBox(inst, box)
                }
            }
        }
    }

    /**
     * Update an existing system avatar body's GPU bone palette and shared `MorphTargetBuffer`
     * weights (or CPU-skinned vertex buffers when GPU skinning is disabled) if its pose or classic
     * vertex morphs changed.
     */
    fun reskinAvatarBodyIfNeeded(
        avatarLocalId: Long,
        drawn: Drawn,
        rm: RenderableManager,
    ) {
        val st = coordinator.stateFor(avatarLocalId) ?: return
        syncFilamentAvatarBodyState(
            state = st,
            isGpuSkinned = drawn.isGpuSkinned,
            faceCount = drawn.faces.size,
            appliedPoseRevision = drawn.appliedPoseRevision,
            appliedVertexMorphRevision = drawn.appliedVertexMorphRevision,
            updateGpuMorphWeights = { weights ->
                if (drawn.morphTargetBuffer != null) {
                    uploadAvatarBodyMorphWeights(weights, drawn, rm)
                }
            },
            uploadGpuBonePalette = { pose ->
                val slice = drawn.skinningSlice
                if (slice != null && inBatchedSkinningFrame) {
                    skinningAtlas.markSliceDirty(slice, pose, st.poseRevision)
                    if (drawn.jointBounds != null) {
                        pendingBoundsBySlice.getOrPut(slice.slice) { ArrayList(2) }.add(drawn)
                    }
                } else {
                    uploadBonePalette(AvatarBodyMesh.SKIN, pose, drawn, rm, poseRevision = st.poseRevision)
                }
            },
            skinCpuBody = { compacted, pose ->
                val _ = skinFacesCpuInto(
                    skin = AvatarBodyMesh.SKIN,
                    pose = pose,
                    cpuFaces = compacted.faces,
                    paletteScratch = cpuPaletteScratch,
                    skinScratch = cpuSkinScratch,
                    activeJointIndices = compacted.activeJointIndices,
                    onPaletteScratch = { cpuPaletteScratch = it },
                    updateFace = { faceIdx, vertexCount, positions, normals, uvs, indices, outBoundsMinMax ->
                        Geometry.updateVertices(engine, drawn.faces[faceIdx], vertexCount, positions, normals, uvs, indices, outBoundsMinMax)
                    },
                    onUnionBounds = { minX, minY, minZ, maxX, maxY, maxZ ->
                        applyCpuSkinnedBounds(drawn, minX, minY, minZ, maxX, maxY, maxZ, rm)
                    },
                )
            },
            onApplied = { poseRev, morphRev, vertexMorphs ->
                drawn.appliedPoseRevision = poseRev
                drawn.appliedVertexMorphRevision = morphRev
                drawn.appliedVertexMorphs = vertexMorphs
            },
        )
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
        drawn: Drawn,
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
            val slice = drawn.skinningSlice
            if (slice != null && inBatchedSkinningFrame) {
                skinningAtlas.markSliceDirty(slice, pose, poseRevision)
                if (drawn.jointBounds != null) {
                    pendingBoundsBySlice.getOrPut(slice.slice) { ArrayList(2) }.add(drawn)
                }
                drawn.appliedPoseRevision = poseRevision
                return
            }
            uploadBonePalette(skin, pose, drawn, rm, poseRevision = poseRevision)
            drawn.appliedPoseRevision = poseRevision
            return
        }
        if (cpuFaces == null || cpuFaces.size != drawn.faces.size) return
        val _ = skinFacesCpuInto(
            skin = skin,
            pose = pose,
            cpuFaces = cpuFaces,
            paletteScratch = cpuPaletteScratch,
            skinScratch = cpuSkinScratch,
            activeJointIndices = drawn.activeJointIndices,
            onPaletteScratch = { cpuPaletteScratch = it },
            updateFace = { faceIdx, vertexCount, positions, normals, uvs, indices, outBoundsMinMax ->
                Geometry.updateVertices(engine, drawn.faces[faceIdx], vertexCount, positions, normals, uvs, indices, outBoundsMinMax)
            },
            onUnionBounds = { minX, minY, minZ, maxX, maxY, maxZ ->
                applyCpuSkinnedBounds(drawn, minX, minY, minZ, maxX, maxY, maxZ, rm)
            },
        )
        drawn.appliedPoseRevision = poseRevision
    }

    private fun applyCpuSkinnedBounds(
        drawn: Drawn,
        minX: Float,
        minY: Float,
        minZ: Float,
        maxX: Float,
        maxY: Float,
        maxZ: Float,
        rm: RenderableManager,
    ) {
        val cx = (minX + maxX) / 2f
        val cy = (minY + maxY) / 2f
        val cz = (minZ + maxZ) / 2f
        val hx = ((maxX - minX) / 2f).coerceAtLeast(1e-3f)
        val hy = ((maxY - minY) / 2f).coerceAtLeast(1e-3f)
        val hz = ((maxZ - minZ) / 2f).coerceAtLeast(1e-3f)
        val box = Box(cx, cy, cz, hx, hy, hz)
        val localHalf = Vec3(hx.coerceAtLeast(0.02f), hy.coerceAtLeast(0.02f), hz.coerceAtLeast(0.02f))
        val cullingLocalHalf = cullingLocalHalfExtentsFromBox(localHalf, box)
        val sx = abs(drawn.appliedScale.x)
        val sy = abs(drawn.appliedScale.y)
        val sz = abs(drawn.appliedScale.z)
        drawn.localBoundingBox = box
        drawn.localHalfExtents = localHalf
        drawn.cullingLocalHalfExtents = cullingLocalHalf
        drawn.worldHalfExtents = Vec3(
            maxOf(0.04f, sx * localHalf.x),
            maxOf(0.04f, sy * localHalf.y),
            maxOf(0.04f, sz * localHalf.z),
        )
        drawn.cullingWorldHalfExtents = Vec3(
            maxOf(0.04f, sx * cullingLocalHalf.x),
            maxOf(0.04f, sy * cullingLocalHalf.y),
            maxOf(0.04f, sz * cullingLocalHalf.z),
        )
        if (drawn.isAnimesh) {
            drawn.posedCullRadius = SharedAvatarPoseCoordinator.conservativeBoundingSphereRadius(cx, cy, cz, hx, hy, hz)
        }
        WorldRenderOptimization.SplitRenderableLifecycle.forEachEntity(drawn.entity, drawn.blendEntity) { ent ->
            val ri = rm.getInstance(ent)
            if (ri != 0) {
                rm.setAxisAlignedBoundingBox(ri, box)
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
        nowNanos: Long = scene.currentTimeNanos(),
    ): Triple<Vec3, Quat, Vec3>? = coordinator.attachmentWorldTransform(
        avatar = avatar,
        avatarWorldPos = avatarWorldPos,
        avatarWorldRot = avatarWorldRot,
        attachRoot = attachRoot,
        member = member,
        scene = scene,
        isRigged = isRigged,
        isAnimesh = isAnimesh,
        nowNanos = nowNanos,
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
        nowNanos: Long = scene.currentTimeNanos(),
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
        nowNanos = nowNanos,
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
        skinningAtlas.trimStagingBuffers()
        cpuPaletteScratch = null
    }

    fun clear() {
        pendingBoundsBySlice.clear()
        inBatchedSkinningFrame = false
        boneStaging.clear()
        skinningAtlas.clear()
        cpuPaletteScratch = null
        coordinator.clear()
    }
}

/**
 * Single reusable render-thread staging tuple (`FloatArray` + off-heap direct `ByteBuffer` +
 * cached `FloatBuffer` view) for synchronous Filament `RenderableManager.setBonesAsMatrices`
 * uploads.
 *
 * Grows lazily up to [MAX_GPU_BONES] (255 joints = 16,320 B heap + 16,320 B direct native =
 * 31.875 KiB total) and releases all references on [clear] (aggressive memory trim / teardown).
 *
 * Render-thread only; intentionally unsynchronized.
 */
internal class SharedBoneStagingBuffer {
    internal var scratch: FloatArray? = null
        private set
    internal var directBuffer: ByteBuffer? = null
        private set
    internal var floatView: FloatBuffer? = null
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
        var buf = directBuffer
        var floats = floatView
        if (buf == null || buf.capacity() < neededBytes || floats == null) {
            buf = ByteBuffer.allocateDirect(neededBytes).order(ByteOrder.nativeOrder())
            directBuffer = buf
            floats = buf.asFloatBuffer()
            floatView = floats
        }
        floats.clear()
        floats.put(flat, 0, neededFloats)
        buf.clear()
        buf.limit(neededBytes)
        return buf
    }

    fun clear() {
        scratch = null
        directBuffer = null
        floatView = null
    }

    companion object {
        const val MAX_GPU_BONES: Int = 255
        const val FLOATS_PER_BONE: Int = 16
        const val BYTES_PER_BONE: Int = FLOATS_PER_BONE * Float.SIZE_BYTES
    }
}

/**
 * Pure-Kotlin Filament system-avatar body sync helper invoked by
 * [AvatarRenderer.reskinAvatarBodyIfNeeded].
 *
 * Updates per-instance GPU `MorphTargetBuffer` weights via [updateGpuMorphWeights] ONLY when
 * [state.vertexMorphRevision] changes (zero CPU mesh rebuilds or vertex buffer uploads), and skins
 * CPU-skinned avatars from [SharedAvatarPoseCoordinator.AvatarState.cachedBodyCompactedMesh].
 */
internal inline fun syncFilamentAvatarBodyState(
    state: SharedAvatarPoseCoordinator.AvatarState,
    isGpuSkinned: Boolean,
    faceCount: Int,
    appliedPoseRevision: Long,
    appliedVertexMorphRevision: Long,
    updateGpuMorphWeights: (ClassicVertexMorphWeights) -> Unit,
    uploadGpuBonePalette: (AvatarPose) -> Unit,
    skinCpuBody: (MeshSkinner.CompactedRiggedMesh, AvatarPose) -> Unit,
    onApplied: (poseRevision: Long, vertexMorphRevision: Long, vertexMorphs: ClassicVertexMorphWeights) -> Unit,
) {
    if (state.jellyDolled && appliedPoseRevision >= 0L) return
    val poseChanged = appliedPoseRevision != state.poseRevision
    val morphChanged = appliedVertexMorphRevision != state.vertexMorphRevision
    if (!poseChanged && !morphChanged) return

    if (isGpuSkinned) {
        if (morphChanged) {
            updateGpuMorphWeights(state.effectiveVertexMorphs)
        }
        if (poseChanged) {
            uploadGpuBonePalette(state.pose)
        }
        onApplied(state.poseRevision, state.vertexMorphRevision, state.effectiveVertexMorphs)
        return
    }

    val compacted = state.cachedBodyCompactedMesh
    if (compacted.faces.size != faceCount) return
    skinCpuBody(compacted, state.pose)
    onApplied(state.poseRevision, state.vertexMorphRevision, state.effectiveVertexMorphs)
}
