package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.RenderSettingBounds
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/**
 * Shared, backend-agnostic avatar and Animesh skeletal pose coordinator used identically by both
 * Linkpoint's Filament renderer (`AvatarRenderer`) and OpenGL ES renderer (`GlesWorldRenderer`).
 *
 * Owns `.anim` keyframe blending, `VisualParams` shape morphing, `alt_inverse_bind_matrix` joint
 * position overrides, BoM classic-slot visibility, Avatar Complexity (ARC) JellyDoll evaluation,
 * Animesh stepping, bone palette flattening, and rigid/rigged attachment world transforms.
 */
class SharedAvatarPoseCoordinator(
    internal val animFetcher: AnimFetcher? = null,
) {
    class AvatarState(
        val localId: Long,
        var fullId: UUID?,
        var lastPos: Vec3,
        var speedMps: Float = 0f,
        var phaseSeconds: Float = 0f,
        var motion: AvatarMotionPose = AvatarMotionPose.STAND,
        var pose: AvatarPose,
        var hiddenClassicSlots: Set<Int> = emptySet(),
        var poseRevision: Long = 0L,
        var lastSkinNanos: Long = 0L,
        val animPlayer: AnimationPlayer = AnimationPlayer(),
        var cachedVisualParams: ByteArray? = null,
        var cachedParamsHash: Int = 0,
        var cachedHoverZ: Float = 0f,
        var cachedScaleZ: Float = 0f,
        var shapeMorph: AvatarShapeMorph = AvatarShapeMorph.IDENTITY,
        var cachedBodyMorphWeights: ClassicVertexMorphWeights = ClassicVertexMorphWeights.NEUTRAL,
        var cachedBodyCompactedMesh: MeshSkinner.CompactedRiggedMesh = AvatarBodyMesh.COMPACTED_MESH,
        var vertexMorphRevision: Long = 0L,
        var vertexMorphEligible: Boolean = false,
        var complexity: AvatarComplexityReport? = null,
        var jellyDolled: Boolean = false,
        var baseJellyDolled: Boolean = false,
        var crowdCapJellyDolled: Boolean = false,
        var jointPosOverrides: Map<String, Vec3> = emptyMap(),
        var indexedJointPosOverrides: IndexedJointPosOverrides = IndexedJointPosOverrides.fromMap(jointPosOverrides),
        var pelvisOffsetZ: Float = 0f,
        val poseWorkspace: AvatarPoseWorkspace = AvatarPoseWorkspace(),
        var overridesDirty: Boolean = false,
        var cachedBomStructuralVersion: Long = Long.MIN_VALUE,
        var cachedArcStructuralVersion: Long = Long.MIN_VALUE,
        var cachedComplexitySettingsVersion: Long = Long.MIN_VALUE,
        var cachedEffectiveMaxAvatarComplexity: Int = Int.MIN_VALUE,
        var cachedExemptMaxAvatarComplexity: Int = Int.MIN_VALUE,
        var cachedPoserOverridesVersion: Long = Long.MIN_VALUE,
        var cachedAvatarPoserOverridesVersion: Long = Long.MIN_VALUE,
        var hadAvatarPoserOverride: Boolean = false,
        var cachedSelfLiveFaceVersion: Long = Long.MIN_VALUE,
        var cachedVoiceLipSyncVersion: Long = Long.MIN_VALUE,
        var hadVoiceLipSyncOverride: Boolean = false,
        var cachedMaterialVersion: Long = Long.MIN_VALUE,
        var cachedReadyAttachmentsVersion: Long = Long.MIN_VALUE,
        var cachedMeshDecodeVersion: Long = Long.MIN_VALUE,
        var cachedBomMeshDecodeVersion: Long = Long.MIN_VALUE,
        var hasMeshAttachments: Boolean = false,
        var wasInFrustum: Boolean = true,
        var wasBeyondSkinDistance: Boolean = false,
        var wasHiddenByVisibilityFilter: Boolean = false,
        var cachedIsSelf: Boolean = false,
        var lastCollisionPlane: Vec4? = null,
        var lastAvatarRot: Quat = Quat.IDENTITY,
        val motionHysteresis: PhysicsLocomotionResolver.RemoteMotionHysteresis = PhysicsLocomotionResolver.RemoteMotionHysteresis(),
        val physicsSolver: AvatarPhysicsSolver = AvatarPhysicsSolver(),
        var cachedPhysicsSettingsVersion: Long = Long.MIN_VALUE,
        var wasPhysicsActive: Boolean = false,
        var lastPhysicsStepNanos: Long = Long.MIN_VALUE,
        var cachedAnimationEpoch: Long = Long.MIN_VALUE,
        var cachedLocalPreviewRevision: Long = Long.MIN_VALUE,
    ) {
        /** Active vertex morph weights applied to [cachedBodyCompactedMesh] after tier and visibility gating. */
        val effectiveVertexMorphs: ClassicVertexMorphWeights
            get() = if (vertexMorphEligible) cachedBodyMorphWeights else ClassicVertexMorphWeights.NEUTRAL
    }

    /**
     * Rigged skin candidate paired with its deterministic sort key `(attachmentPoint, fullId ?: localId)`
     * so [AvatarRig.extractJointPositionOverrides] (which keeps the first override per joint) produces
     * identical results regardless of hash-collection iteration order.
     */
    data class RiggedSkinCandidate(
        val localId: Long,
        val attachmentPoint: Int,
        val fullId: UUID?,
        val skin: LlMesh.MeshSkin,
    ) : Comparable<RiggedSkinCandidate> {
        override fun compareTo(other: RiggedSkinCandidate): Int {
            val attCmp = attachmentPoint.compareTo(other.attachmentPoint)
            if (attCmp != 0) return attCmp
            val aFull = fullId
            val bFull = other.fullId
            if (aFull != null && bFull != null) {
                val idCmp = aFull.compareTo(bFull)
                if (idCmp != 0) return idCmp
            } else if (aFull != null) {
                return -1
            } else if (bFull != null) {
                return 1
            }
            return localId.compareTo(other.localId)
        }
    }

    class AnimeshState(
        val localId: Long,
        var phaseSeconds: Float = 0f,
        var pose: AvatarPose,
        var poseRevision: Long = 0L,
        var lastSkinNanos: Long = 0L,
        val animPlayer: AnimationPlayer = AnimationPlayer(),
        var cachedAnimRevision: Long = -1L,
        var jointPosOverrides: Map<String, Vec3> = emptyMap(),
        var indexedJointPosOverrides: IndexedJointPosOverrides = IndexedJointPosOverrides.fromMap(jointPosOverrides),
        var pelvisOffsetZ: Float = 0f,
        val poseWorkspace: AvatarPoseWorkspace = AvatarPoseWorkspace(),
        var overridesDirty: Boolean = false,
        var wasInFrustum: Boolean = true,
        var wasBeyondSkinDistance: Boolean = false,
        var wasHiddenByVisibilityFilter: Boolean = false,
        var wasOwnerJellyDolled: Boolean = false,
        var isWorldAnimesh: Boolean = false,
        var wasCrowdFrozen: Boolean = false,
        var cachedAnimationEpoch: Long = Long.MIN_VALUE,
    )

    internal val states = HashMap<Long, AvatarState>()
    internal val animeshStates = HashMap<Long, AnimeshState>()
    internal val avatarJointOverrides = HashMap<Long, Map<String, Vec3>>()
    internal val animeshJointOverrides = HashMap<Long, Map<String, Vec3>>()
    internal val avatarPelvisOffsets = HashMap<Long, Float>()
    internal val animeshPelvisOffsets = HashMap<Long, Float>()
    private val seen = HashSet<Long>()
    private val seenAvatarFullIds = HashSet<UUID>()
    private val seenAnimesh = HashSet<Long>()
    internal val crowdDemotedAvatarIds = HashSet<Long>()
    internal val morphCapDemotedAvatarIds = HashSet<Long>()
    internal val crowdFrozenAnimeshIds = HashSet<Long>()
    internal val avatarRankScratch = ArrayList<CrowdRankEntry>()
    internal val morphRankScratch = ArrayList<CrowdRankEntry>()
    internal val animeshRankScratch = ArrayList<CrowdRankEntry>()

    /** Number of non-neutral [AvatarBodyMesh.compactedMeshFor] rebuilds performed by this coordinator. */
    internal var bodyMorphRebuildCount: Long = 0L

    /**
     * Downgrade a non-self remote avatar's cached compacted body mesh back to [AvatarBodyMesh.COMPACTED_MESH]
     * during memory trim so dedicated morph buffers can be reclaimed without losing its decoded
     * [AvatarState.shapeMorph] for smooth restoration once memory pressure clears.
     */
    fun resetRemoteVertexMorphToNeutral(localId: Long): Boolean {
        val st = states[localId] ?: return false
        if (st.cachedIsSelf) return false
        val hadMorphedMesh = st.cachedBodyCompactedMesh !== AvatarBodyMesh.COMPACTED_MESH ||
            !st.cachedBodyMorphWeights.isNeutral ||
            st.vertexMorphEligible
        st.cachedBodyMorphWeights = ClassicVertexMorphWeights.NEUTRAL
        st.cachedBodyCompactedMesh = AvatarBodyMesh.COMPACTED_MESH
        st.vertexMorphEligible = false
        if (hadMorphedMesh) {
            st.vertexMorphRevision++
        }
        return hadMorphedMesh
    }
    internal val resolveAnim: (UUID) -> KeyframeAnim? = { id ->
        val fetcher = animFetcher
        if (fetcher != null) {
            val cached = fetcher.peek(id)
            if (cached != null) {
                cached
            } else {
                val _ = fetcher.request(id)
                null
            }
        } else {
            null
        }
    }

    internal val complexitySettingsCounter = AtomicLong(0L)
    val complexitySettingsVersion: Long get() = complexitySettingsCounter.get()

    internal val jellyDollStateCounter = AtomicLong(0L)
    val jellyDollStateVersion: Long get() = jellyDollStateCounter.get()

    internal val avatarOverridesCounter = AtomicLong(0L)
    val avatarOverridesVersion: Long get() = avatarOverridesCounter.get()

    internal val selfPoserOverridesCounter = AtomicLong(0L)
    val selfPoserOverridesVersion: Long get() = selfPoserOverridesCounter.get()

    internal val avatarPoserOverridesCounter = AtomicLong(0L)
    val avatarPoserOverridesVersion: Long get() = avatarPoserOverridesCounter.get()

    private val avatarSpatialOffsetsCounter = AtomicLong(0L)
    val avatarSpatialOffsetsVersion: Long get() = avatarSpatialOffsetsCounter.get()

    internal val selfLiveFaceOverridesCounter = AtomicLong(0L)
    val selfLiveFaceOverridesVersion: Long get() = selfLiveFaceOverridesCounter.get()

    internal val voiceLipSyncOverridesCounter = AtomicLong(0L)
    val voiceLipSyncOverridesVersion: Long get() = voiceLipSyncOverridesCounter.get()

    internal val physicsSettingsCounter = AtomicLong(0L)
    val physicsSettingsVersion: Long get() = physicsSettingsCounter.get()

    /**
     * Client-side avatar body physics detail factor (`RenderAvatarPhysicsLODFactor`, `0f..1f`).
     * `0f` immediately disables the 6-channel spring-mass solver and restores static collision volumes.
     */
    @Volatile var avatarPhysicsDetail: Float = RenderSettingBounds.DEFAULT_AVATAR_PHYSICS_DETAIL
        set(value) {
            val clamped = RenderSettingBounds.clampAvatarPhysicsDetail(value)
            if (abs(field - clamped) > 1e-4f) {
                field = clamped
                val _ = physicsSettingsCounter.incrementAndGet()
            }
        }

    private val pendingSkeletonReset = AtomicBoolean(false)

    @Volatile private var pendingResetAvatarId: UUID? = null

    @Volatile var maxAvatarComplexity: Int = AvatarComplexity.DEFAULT_MAX_COMPLEXITY
        set(value) {
            if (field != value) {
                field = value
                complexitySettingsCounter.incrementAndGet()
            }
        }

    @Volatile var avatarOverrides: Map<UUID, AvatarRenderOverride> = emptyMap()
        set(value) {
            if (field != value) {
                field = value
                val _ = avatarOverridesCounter.incrementAndGet()
                val _ = complexitySettingsCounter.incrementAndGet()
            }
        }

    @Volatile var alwaysShowFriends: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                val _ = complexitySettingsCounter.incrementAndGet()
            }
        }

    @Volatile var friendAvatarIds: Set<UUID> = emptySet()
        set(value) {
            if (field != value) {
                field = value
                val _ = complexitySettingsCounter.incrementAndGet()
            }
        }

    /** Optional unified GriefGuard anomaly detector for crasher ARC & attachment-burst quarantine. */
    @Volatile var griefGuard: GriefGuardCoordinator? = null
        set(value) {
            if (field !== value) {
                field = value
                val _ = complexitySettingsCounter.incrementAndGet()
            }
        }

    /** Strictly in-memory Grief Panic Shield override forcing non-self avatars to JellyDoll impostors. */
    @Volatile var forceJellyDollNonSelf: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                val _ = complexitySettingsCounter.incrementAndGet()
            }
        }

    /**
     * Optional listener invoked whenever the local resident's evaluated [AvatarComplexityReport]
     * changes (initial creation, structural/mesh-decode/settings updates, or removal/clear).
     */
    @Volatile var onSelfComplexityUpdated: ((AvatarComplexityReport?) -> Unit)? = null

    /**
     * Optional listener invoked (throttled to [NEARBY_COMPLEXITY_PUBLISH_INTERVAL_NANOS]) whenever
     * the read-only snapshot of evaluated nearby [AvatarComplexityReport] records changes.
     */
    @Volatile var onNearbyComplexityUpdated: ((Map<UUID, AvatarComplexityReport>) -> Unit)? = null

    private var lastPublishedSelfComplexity: AvatarComplexityReport? = null
    private var lastPublishedNearbyComplexity: Map<UUID, AvatarComplexityReport> = emptyMap()
    private var lastPublishedNearbyComplexityNanos: Long = 0L
    internal var nearbyComplexityDirty: Boolean = false

    internal fun publishSelfComplexity(report: AvatarComplexityReport?) {
        if (lastPublishedSelfComplexity != report) {
            lastPublishedSelfComplexity = report
            onSelfComplexityUpdated?.invoke(report)
        }
    }

    private fun publishNearbyComplexityIfDue(nowNanos: Long, force: Boolean = false) {
        if (!nearbyComplexityDirty && !force) return
        if (!force &&
            lastPublishedNearbyComplexityNanos != 0L &&
            nowNanos - lastPublishedNearbyComplexityNanos < NEARBY_COMPLEXITY_PUBLISH_INTERVAL_NANOS
        ) {
            return
        }
        nearbyComplexityDirty = false
        lastPublishedNearbyComplexityNanos = nowNanos
        val listener = onNearbyComplexityUpdated ?: return
        val snapshot = nearbyComplexityReports()
        if (snapshot != lastPublishedNearbyComplexity) {
            lastPublishedNearbyComplexity = snapshot
            listener.invoke(snapshot)
        }
    }

    private fun clearSelfComplexityIfAbsent() {
        if (lastPublishedSelfComplexity == null) return
        if (states.values.none { it.cachedIsSelf }) {
            publishSelfComplexity(null)
        }
    }

    /** Live local-avatar bone rotation overrides from the Avatar Poser Studio. */
    @Volatile var selfPoserOverrides: Map<String, Quat> = emptyMap()
        set(value) {
            if (field != value) {
                field = value
                val _ = selfPoserOverridesCounter.incrementAndGet()
            }
        }

    /** Live local-avatar bone position offsets (meters) from the Avatar Poser Studio. */
    @Volatile var selfPoserPositionOverrides: Map<String, Vec3> = emptyMap()
        set(value) {
            if (field != value) {
                field = value
                val _ = selfPoserOverridesCounter.incrementAndGet()
            }
        }

    /** Per-avatar bone rotation overrides keyed by resident UUID from Multi-Avatar Poser Studio. */
    @Volatile var avatarPoserOverrides: Map<UUID, Map<String, Quat>> = emptyMap()
        set(value) {
            if (field != value) {
                field = value
                val _ = avatarPoserOverridesCounter.incrementAndGet()
            }
        }

    /** Per-avatar bone position offsets (meters) keyed by resident UUID from Multi-Avatar Poser Studio. */
    @Volatile var avatarPoserPositionOverrides: Map<UUID, Map<String, Vec3>> = emptyMap()
        set(value) {
            if (field != value) {
                field = value
                val _ = avatarPoserOverridesCounter.incrementAndGet()
            }
        }

    /** Local-only per-avatar root spatial alignment offsets keyed by resident UUID. */
    @Volatile var avatarSpatialOffsets: Map<UUID, AvatarSpatialOffset> = emptyMap()
        set(value) {
            if (field != value) {
                field = value
                val _ = avatarSpatialOffsetsCounter.incrementAndGet()
            }
        }

    /**
     * Apply local-only root spatial alignment offset for [avatarFullId] to [worldPos] and [worldRot].
     * Strictly local to the renderer; never mutates [SceneStore] or transmits simulator packets.
     */
    fun applySpatialOffset(
        avatarFullId: UUID?,
        worldPos: Vec3,
        worldRot: Quat,
        isSelf: Boolean = false,
    ): Pair<Vec3, Quat> {
        val rawOffset = (avatarFullId?.let { avatarSpatialOffsets[it] })
            ?: if (isSelf) avatarSpatialOffsets[AvatarPoser.LOCAL_SELF_PLACEHOLDER_ID] else null
        if (rawOffset == null || rawOffset.isZero) return worldPos to worldRot
        val clamped = rawOffset.clamped()
        if (clamped.isZero) return worldPos to worldRot
        val offsetPos = Vec3(
            worldPos.x + clamped.deltaX,
            worldPos.y + clamped.deltaY,
            worldPos.z + clamped.deltaZ,
        )
        val yawQ = clamped.yawQuat()
        val offsetRot = if (yawQ == Quat.IDENTITY) worldRot else yawQ * worldRot
        return offsetPos to offsetRot
    }

    /**
     * Ephemeral live camera facial overrides for the local avatar (mHead + 31 Bento mFace* joints).
     * Kept strictly separate from [selfPoserOverrides] so Poser Studio state and undo history are
     * never mutated by live camera puppeteering.
     */
    @Volatile var selfLiveFaceOverrides: LiveFacialOverride = LiveFacialOverride.EMPTY
        set(value) {
            if (field != value) {
                field = value
                selfLiveFaceOverridesCounter.incrementAndGet()
            }
        }

    /**
     * Ephemeral per-avatar voice lip-sync overrides keyed by resident UUID. Applied to visible,
     * in-range, non-JellyDolled avatars; overridden on the self avatar by [selfLiveFaceOverrides]
     * and per-bone Poser Studio edits.
     */
    @Volatile var voiceLipSyncOverrides: Map<UUID, LiveFacialOverride> = emptyMap()
        set(value) {
            if (field != value) {
                field = value
                voiceLipSyncOverridesCounter.incrementAndGet()
            }
        }

    /**
     * Synchronize `alt_inverse_bind_matrix` joint position overrides and `pelvis_offset` shifts
     * aggregated from currently loaded rigged attachments and Animesh objects. Marks affected
     * states dirty so the next pose step updates affected skeletons immediately.
     */
    fun updateJointOverrides(
        avatarSkins: Map<Long, List<LlMesh.MeshSkin>>,
        animeshSkins: Map<Long, List<LlMesh.MeshSkin>>,
    ) {
        val nextAvatar = HashMap<Long, Map<String, Vec3>>(avatarSkins.size)
        val nextAvatarPelvis = HashMap<Long, Float>(avatarSkins.size)
        for ((avatarId, skins) in avatarSkins) {
            val overrides = AvatarRig.extractJointPositionOverrides(skins)
            if (overrides.isNotEmpty()) nextAvatar[avatarId] = overrides
            val pelvisOffset = AvatarRig.extractPelvisOffset(skins)
            if (pelvisOffset != 0f) nextAvatarPelvis[avatarId] = pelvisOffset
        }
        avatarJointOverrides.clear()
        avatarJointOverrides.putAll(nextAvatar)
        avatarPelvisOffsets.clear()
        avatarPelvisOffsets.putAll(nextAvatarPelvis)
        for ((avatarId, st) in states) {
            val overrides = avatarJointOverrides[avatarId].orEmpty()
            if (st.jointPosOverrides != overrides) {
                st.jointPosOverrides = overrides
                st.indexedJointPosOverrides = IndexedJointPosOverrides.fromMap(overrides)
                st.overridesDirty = true
            }
            val pelvisOffset = avatarPelvisOffsets[avatarId] ?: 0f
            if (abs(st.pelvisOffsetZ - pelvisOffset) > 1e-4f) {
                st.pelvisOffsetZ = pelvisOffset
                st.overridesDirty = true
            }
        }

        val nextAnimesh = HashMap<Long, Map<String, Vec3>>(animeshSkins.size)
        val nextAnimeshPelvis = HashMap<Long, Float>(animeshSkins.size)
        for ((animeshRootId, skins) in animeshSkins) {
            val overrides = AvatarRig.extractJointPositionOverrides(skins)
            if (overrides.isNotEmpty()) nextAnimesh[animeshRootId] = overrides
            val pelvisOffset = AvatarRig.extractPelvisOffset(skins)
            if (pelvisOffset != 0f) nextAnimeshPelvis[animeshRootId] = pelvisOffset
        }
        animeshJointOverrides.clear()
        animeshJointOverrides.putAll(nextAnimesh)
        animeshPelvisOffsets.clear()
        animeshPelvisOffsets.putAll(nextAnimeshPelvis)
        for ((animeshRootId, st) in animeshStates) {
            val overrides = animeshJointOverrides[animeshRootId].orEmpty()
            if (st.jointPosOverrides != overrides) {
                st.jointPosOverrides = overrides
                st.indexedJointPosOverrides = IndexedJointPosOverrides.fromMap(overrides)
                st.overridesDirty = true
            }
            val pelvisOffset = animeshPelvisOffsets[animeshRootId] ?: 0f
            if (abs(st.pelvisOffsetZ - pelvisOffset) > 1e-4f) {
                st.pelvisOffsetZ = pelvisOffset
                st.overridesDirty = true
            }
        }
    }

    /**
     * Request a thread-safe skeleton reset and undeform for [ownAvatarId] (or the local self avatar
     * if null). Immediately clears [selfPoserOverrides] and schedules the render-thread reset on
     * the next [updatePoses] pass with zero per-frame matrix allocations.
     */
    fun requestSelfSkeletonReset(ownAvatarId: UUID? = null) {
        selfPoserOverrides = emptyMap()
        selfPoserPositionOverrides = emptyMap()
        clearMultiPoserForAvatar(ownAvatarId)
        selfLiveFaceOverrides = LiveFacialOverride.EMPTY
        pendingResetAvatarId = ownAvatarId
        pendingSkeletonReset.set(true)
    }

    private fun clearMultiPoserForAvatar(avatarId: UUID?) {
        if (avatarId == null) {
            avatarPoserOverrides = emptyMap()
            avatarPoserPositionOverrides = emptyMap()
            avatarSpatialOffsets = emptyMap()
            return
        }
        if (avatarId in avatarPoserOverrides || AvatarPoser.LOCAL_SELF_PLACEHOLDER_ID in avatarPoserOverrides) {
            avatarPoserOverrides = avatarPoserOverrides - avatarId - AvatarPoser.LOCAL_SELF_PLACEHOLDER_ID
        }
        if (avatarId in avatarPoserPositionOverrides || AvatarPoser.LOCAL_SELF_PLACEHOLDER_ID in avatarPoserPositionOverrides) {
            avatarPoserPositionOverrides = avatarPoserPositionOverrides - avatarId - AvatarPoser.LOCAL_SELF_PLACEHOLDER_ID
        }
        if (avatarId in avatarSpatialOffsets || AvatarPoser.LOCAL_SELF_PLACEHOLDER_ID in avatarSpatialOffsets) {
            avatarSpatialOffsets = avatarSpatialOffsets - avatarId - AvatarPoser.LOCAL_SELF_PLACEHOLDER_ID
        }
    }

    /**
     * Immediately clear local animation tracks, poser overrides, and deformed joint position
     * overrides for [ownAvatarId] (or self/all avatars when null), restoring rest bind transforms
     * in-place inside each entity's [AvatarPoseWorkspace].
     */
    fun resetSkeletonAndUndeform(ownAvatarId: UUID? = null) {
        selfPoserOverrides = emptyMap()
        selfPoserPositionOverrides = emptyMap()
        clearMultiPoserForAvatar(ownAvatarId)
        selfLiveFaceOverrides = LiveFacialOverride.EMPTY
        for ((localId, st) in states) {
            val isTarget = when {
                ownAvatarId != null -> st.fullId == ownAvatarId || st.cachedIsSelf
                else -> st.cachedIsSelf || states.size == 1
            }
            if (!isTarget) continue
            st.animPlayer.clear()
            avatarJointOverrides.remove(localId)
            avatarPelvisOffsets.remove(localId)
            st.jointPosOverrides = emptyMap()
            st.indexedJointPosOverrides = IndexedJointPosOverrides.EMPTY
            st.pelvisOffsetZ = 0f
            st.motion = AvatarMotionPose.STAND
            st.phaseSeconds = 0f
            st.overridesDirty = true
            st.physicsSolver.reset()
            st.poseWorkspace.clearPhysicsOffsets()
            st.wasPhysicsActive = false
            st.lastPhysicsStepNanos = Long.MIN_VALUE
            val scaleZ = st.cachedScaleZ.takeIf { it.isFinite() && it > 0.2f } ?: AvatarRig.REST_HEIGHT
            st.pose = AvatarRig.resetWorkspaceToBindPose(
                workspace = st.poseWorkspace,
                avatarScaleZ = scaleZ,
                hoverZ = st.cachedHoverZ,
                shapeMorph = st.shapeMorph,
            )
            st.poseRevision++
            st.lastSkinNanos = 0L
        }
    }

    private fun consumePendingSkeletonReset(ownAvatarId: UUID?) {
        if (pendingSkeletonReset.compareAndSet(true, false)) {
            val targetId = pendingResetAvatarId ?: ownAvatarId
            pendingResetAvatarId = null
            resetSkeletonAndUndeform(targetId)
        }
    }

    /** Update skeletal poses, `.anim` clips, shape morphs, ARC JellyDoll state, and BoM visibility from a flat object list. */
    fun updatePoses(
        all: List<SimObject>,
        scene: SceneStore,
        dt: Float,
        nowNanos: Long,
        ownAvatarId: UUID? = null,
        cameraPos: Vec3? = null,
        readyAttachmentIds: Set<Long>? = null,
        pbrResolver: ((SimObject, Int) -> ResolvedPbr?)? = null,
        readyAttachmentsVersion: Long = UNVERSIONED,
        materialVersion: Long = UNVERSIONED,
        baseColorResolver: ((SimObject, Int) -> UUID?)? = null,
        pbrFaceVisibleResolver: ((SimObject, Int) -> Boolean)? = null,
        triangleLookup: ((SimObject) -> Int)? = null,
        meshDecodeVersion: Long = UNVERSIONED,
        frustumCuller: FrustumCuller? = null,
        batterySaverEnabled: Boolean = false,
        governorTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        degradationPriority: GovernorDegradationPriority = GovernorDegradationPriority.BALANCED,
        maxSkinDistanceMeters: Float = DEFAULT_MAX_SKIN_DISTANCE_METERS,
        nameLookup: ((SimObject) -> String?)? = null,
        effectiveMaxAvatarComplexity: Int = maxAvatarComplexity,
        faceCountLookup: ((SimObject) -> Int?)? = null,
        isRiggedLookup: ((SimObject) -> Boolean)? = null,
        maxNonImpostorAvatars: Int = RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS,
        maxActiveWorldAnimesh: Int = RenderTierPolicy.UNRESTRICTED_MAX_ACTIVE_WORLD_ANIMESH,
        exemptMaxAvatarComplexity: Int = RenderTierPolicy.UNRESTRICTED_EXEMPT_MAX_AVATAR_COMPLEXITY,
        maxMorphedRemoteAvatars: Int = RenderTierPolicy.UNRESTRICTED_MAX_MORPHED_REMOTE_AVATARS,
        avatarMorphMaxDistanceMeters: Float = RenderTierPolicy.UNRESTRICTED_AVATAR_MORPH_DISTANCE_METERS,
        gpuMorphTargetsSupported: Boolean = false,
        animeshCullRadiusLookup: ((Long) -> Float?)? = null,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        secondaryVisibility: SecondaryPassVisibilityVolumes? = null,
        maxAvatarDistanceMeters: Float? = null,
        isolatedLocalId: Long? = null,
        avatarVisibilityFilter: AvatarVisibilityFilter? = null,
        worldDrawDistanceMeters: Float? = null,
    ) {
        consumePendingSkeletonReset(ownAvatarId)
        seen.clear()
        seenAvatarFullIds.clear()
        seenAnimesh.clear()
        val effectiveVisibilityFilter = avatarVisibilityFilter ?: AvatarVisibilityFilter(
            renderFriendsOnly = false,
            friendAvatarIds = friendAvatarIds,
            maxAvatarDistanceMeters = maxAvatarDistanceMeters,
            isolatedLocalId = isolatedLocalId,
            ownAvatarId = ownAvatarId,
            avatarOverrides = avatarOverrides,
        )
        val bodyAttachments = HashMap<Long, ArrayList<SimObject>>()
        val animeshRoots = ArrayList<SimObject>()
        val avatarObjects = ArrayList<SimObject>()

        for (o in all) {
            if (o.isAvatar) {
                avatarObjects += o
                continue
            }
            val attachRoot = scene.attachmentRoot(o)
            if (attachRoot != null) {
                if (AttachmentPoint.isHud(attachRoot.attachmentPoint)) continue
                val avatar = scene.get(attachRoot.parentId) ?: continue
                if (!avatar.isAvatar) continue
                bodyAttachments.getOrPut(avatar.localId) { ArrayList() }.add(o)
            }
            if (scene.isIndexedAnimeshRoot(o.localId)) {
                animeshRoots.add(o)
            }
        }

        resolveCrowdDemotedAvatars(
            avatars = avatarObjects,
            scene = scene,
            nowNanos = nowNanos,
            ownAvatarId = ownAvatarId,
            cameraPos = cameraPos,
            maxNonImpostorAvatars = maxNonImpostorAvatars,
            maxAvatarDistanceMeters = effectiveVisibilityFilter.normalizedMaxAvatarDistanceMeters,
            isolatedLocalId = effectiveVisibilityFilter.isolatedLocalId,
            visibilityFilter = effectiveVisibilityFilter,
            frustumCuller = frustumCuller,
            secondaryVisibility = secondaryVisibility,
            worldDrawDistanceMeters = worldDrawDistanceMeters,
        )
        resolveMorphCapDemotedAvatars(
            avatars = avatarObjects,
            scene = scene,
            nowNanos = nowNanos,
            ownAvatarId = ownAvatarId,
            cameraPos = cameraPos,
            frustumCuller = frustumCuller,
            maxSkinDistanceMeters = maxSkinDistanceMeters,
            maxMorphedRemoteAvatars = maxMorphedRemoteAvatars,
            avatarMorphMaxDistanceMeters = avatarMorphMaxDistanceMeters,
            gpuMorphTargetsSupported = gpuMorphTargetsSupported,
            maxAvatarDistanceMeters = effectiveVisibilityFilter.normalizedMaxAvatarDistanceMeters,
            isolatedLocalId = effectiveVisibilityFilter.isolatedLocalId,
            visibilityFilter = effectiveVisibilityFilter,
        )
        for (o in avatarObjects) {
            val _ = seen.add(o.localId)
            o.fullId?.let { val _ = seenAvatarFullIds.add(it) }
            processAvatar(
                o = o,
                precomputedAttachments = bodyAttachments[o.localId].orEmpty(),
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
                degradationPriority = degradationPriority,
                maxSkinDistanceMeters = maxSkinDistanceMeters,
                nameLookup = nameLookup,
                effectiveMaxAvatarComplexity = effectiveMaxAvatarComplexity,
                exemptMaxAvatarComplexity = exemptMaxAvatarComplexity,
                faceCountLookup = faceCountLookup,
                isRiggedLookup = isRiggedLookup,
                crowdCapDemoted = o.localId in crowdDemotedAvatarIds,
                morphCapDemoted = o.localId in morphCapDemotedAvatarIds,
                avatarMorphMaxDistanceMeters = avatarMorphMaxDistanceMeters,
                gpuMorphTargetsSupported = gpuMorphTargetsSupported,
                deviceTier = deviceTier,
                secondaryVisibility = secondaryVisibility,
                maxAvatarDistanceMeters = effectiveVisibilityFilter.normalizedMaxAvatarDistanceMeters,
                isolatedLocalId = effectiveVisibilityFilter.isolatedLocalId,
                visibilityFilter = effectiveVisibilityFilter,
            )
        }

        resolveCrowdFrozenWorldAnimesh(
            animeshRoots = animeshRoots,
            scene = scene,
            nowNanos = nowNanos,
            cameraPos = cameraPos,
            maxActiveWorldAnimesh = maxActiveWorldAnimesh,
            frustumCuller = frustumCuller,
            secondaryVisibility = secondaryVisibility,
            worldDrawDistanceMeters = worldDrawDistanceMeters,
            animeshCullRadiusLookup = animeshCullRadiusLookup,
        )
        for (o in animeshRoots) {
            seenAnimesh += o.localId
            processAnimesh(
                o = o,
                scene = scene,
                dt = dt,
                nowNanos = nowNanos,
                cameraPos = cameraPos,
                frustumCuller = frustumCuller,
                batterySaverEnabled = batterySaverEnabled,
                governorTier = governorTier,
                degradationPriority = degradationPriority,
                maxSkinDistanceMeters = maxSkinDistanceMeters,
                crowdFrozen = o.localId in crowdFrozenAnimeshIds,
                animeshCullRadiusLookup = animeshCullRadiusLookup,
                secondaryVisibility = secondaryVisibility,
                ownAvatarId = ownAvatarId,
                maxAvatarDistanceMeters = effectiveVisibilityFilter.normalizedMaxAvatarDistanceMeters,
                isolatedLocalId = effectiveVisibilityFilter.isolatedLocalId,
                visibilityFilter = effectiveVisibilityFilter,
            )
        }

        pruneAbsentStates()
        clearSelfComplexityIfAbsent()
        publishNearbyComplexityIfDue(nowNanos)
    }

    /**
     * Indexed O(avatars + attachments + animesh) pose update using [SceneStore] typed buckets.
     */
    fun updatePoses(
        scene: SceneStore,
        dt: Float,
        nowNanos: Long,
        ownAvatarId: UUID? = null,
        cameraPos: Vec3? = null,
        readyAttachmentIds: Set<Long>? = null,
        pbrResolver: ((SimObject, Int) -> ResolvedPbr?)? = null,
        readyAttachmentsVersion: Long = UNVERSIONED,
        materialVersion: Long = UNVERSIONED,
        baseColorResolver: ((SimObject, Int) -> UUID?)? = null,
        pbrFaceVisibleResolver: ((SimObject, Int) -> Boolean)? = null,
        triangleLookup: ((SimObject) -> Int)? = null,
        meshDecodeVersion: Long = UNVERSIONED,
        frustumCuller: FrustumCuller? = null,
        batterySaverEnabled: Boolean = false,
        governorTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        degradationPriority: GovernorDegradationPriority = GovernorDegradationPriority.BALANCED,
        maxSkinDistanceMeters: Float = DEFAULT_MAX_SKIN_DISTANCE_METERS,
        nameLookup: ((SimObject) -> String?)? = null,
        effectiveMaxAvatarComplexity: Int = maxAvatarComplexity,
        faceCountLookup: ((SimObject) -> Int?)? = null,
        isRiggedLookup: ((SimObject) -> Boolean)? = null,
        maxNonImpostorAvatars: Int = RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS,
        maxActiveWorldAnimesh: Int = RenderTierPolicy.UNRESTRICTED_MAX_ACTIVE_WORLD_ANIMESH,
        exemptMaxAvatarComplexity: Int = RenderTierPolicy.UNRESTRICTED_EXEMPT_MAX_AVATAR_COMPLEXITY,
        maxMorphedRemoteAvatars: Int = RenderTierPolicy.UNRESTRICTED_MAX_MORPHED_REMOTE_AVATARS,
        avatarMorphMaxDistanceMeters: Float = RenderTierPolicy.UNRESTRICTED_AVATAR_MORPH_DISTANCE_METERS,
        gpuMorphTargetsSupported: Boolean = false,
        animeshCullRadiusLookup: ((Long) -> Float?)? = null,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        secondaryVisibility: SecondaryPassVisibilityVolumes? = null,
        maxAvatarDistanceMeters: Float? = null,
        isolatedLocalId: Long? = null,
        avatarVisibilityFilter: AvatarVisibilityFilter? = null,
        worldDrawDistanceMeters: Float? = null,
    ) {
        consumePendingSkeletonReset(ownAvatarId)
        seen.clear()
        seenAvatarFullIds.clear()
        seenAnimesh.clear()

        val effectiveVisibilityFilter = avatarVisibilityFilter ?: AvatarVisibilityFilter(
            renderFriendsOnly = false,
            friendAvatarIds = friendAvatarIds,
            maxAvatarDistanceMeters = maxAvatarDistanceMeters,
            isolatedLocalId = isolatedLocalId,
            ownAvatarId = ownAvatarId,
            avatarOverrides = avatarOverrides,
        )
        val avatarObjects = scene.avatars()
        resolveCrowdDemotedAvatars(
            avatars = avatarObjects,
            scene = scene,
            nowNanos = nowNanos,
            ownAvatarId = ownAvatarId,
            cameraPos = cameraPos,
            maxNonImpostorAvatars = maxNonImpostorAvatars,
            maxAvatarDistanceMeters = effectiveVisibilityFilter.normalizedMaxAvatarDistanceMeters,
            isolatedLocalId = effectiveVisibilityFilter.isolatedLocalId,
            visibilityFilter = effectiveVisibilityFilter,
            frustumCuller = frustumCuller,
            secondaryVisibility = secondaryVisibility,
            worldDrawDistanceMeters = worldDrawDistanceMeters,
        )
        resolveMorphCapDemotedAvatars(
            avatars = avatarObjects,
            scene = scene,
            nowNanos = nowNanos,
            ownAvatarId = ownAvatarId,
            cameraPos = cameraPos,
            frustumCuller = frustumCuller,
            maxSkinDistanceMeters = maxSkinDistanceMeters,
            maxMorphedRemoteAvatars = maxMorphedRemoteAvatars,
            avatarMorphMaxDistanceMeters = avatarMorphMaxDistanceMeters,
            gpuMorphTargetsSupported = gpuMorphTargetsSupported,
            maxAvatarDistanceMeters = effectiveVisibilityFilter.normalizedMaxAvatarDistanceMeters,
            isolatedLocalId = effectiveVisibilityFilter.isolatedLocalId,
            visibilityFilter = effectiveVisibilityFilter,
        )
        for (av in avatarObjects) {
            val _ = seen.add(av.localId)
            av.fullId?.let { val _ = seenAvatarFullIds.add(it) }
            processAvatar(
                o = av,
                precomputedAttachments = null,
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
                degradationPriority = degradationPriority,
                maxSkinDistanceMeters = maxSkinDistanceMeters,
                nameLookup = nameLookup,
                effectiveMaxAvatarComplexity = effectiveMaxAvatarComplexity,
                exemptMaxAvatarComplexity = exemptMaxAvatarComplexity,
                faceCountLookup = faceCountLookup,
                isRiggedLookup = isRiggedLookup,
                crowdCapDemoted = av.localId in crowdDemotedAvatarIds,
                morphCapDemoted = av.localId in morphCapDemotedAvatarIds,
                avatarMorphMaxDistanceMeters = avatarMorphMaxDistanceMeters,
                gpuMorphTargetsSupported = gpuMorphTargetsSupported,
                deviceTier = deviceTier,
                secondaryVisibility = secondaryVisibility,
                maxAvatarDistanceMeters = effectiveVisibilityFilter.normalizedMaxAvatarDistanceMeters,
                isolatedLocalId = effectiveVisibilityFilter.isolatedLocalId,
                visibilityFilter = effectiveVisibilityFilter,
            )
        }

        val animeshRoots = ArrayList<SimObject>()
        for (o in scene.animeshObjects()) {
            if (scene.animeshRoot(o)?.localId == o.localId) {
                animeshRoots += o
            }
        }
        resolveCrowdFrozenWorldAnimesh(
            animeshRoots = animeshRoots,
            scene = scene,
            nowNanos = nowNanos,
            cameraPos = cameraPos,
            maxActiveWorldAnimesh = maxActiveWorldAnimesh,
            frustumCuller = frustumCuller,
            secondaryVisibility = secondaryVisibility,
            worldDrawDistanceMeters = worldDrawDistanceMeters,
            animeshCullRadiusLookup = animeshCullRadiusLookup,
        )
        for (o in animeshRoots) {
            seenAnimesh += o.localId
            processAnimesh(
                o = o,
                scene = scene,
                dt = dt,
                nowNanos = nowNanos,
                cameraPos = cameraPos,
                frustumCuller = frustumCuller,
                batterySaverEnabled = batterySaverEnabled,
                governorTier = governorTier,
                degradationPriority = degradationPriority,
                maxSkinDistanceMeters = maxSkinDistanceMeters,
                crowdFrozen = o.localId in crowdFrozenAnimeshIds,
                animeshCullRadiusLookup = animeshCullRadiusLookup,
                secondaryVisibility = secondaryVisibility,
                ownAvatarId = ownAvatarId,
                maxAvatarDistanceMeters = effectiveVisibilityFilter.normalizedMaxAvatarDistanceMeters,
                isolatedLocalId = effectiveVisibilityFilter.isolatedLocalId,
                visibilityFilter = effectiveVisibilityFilter,
            )
        }

        pruneAbsentStates()
        clearSelfComplexityIfAbsent()
        publishNearbyComplexityIfDue(nowNanos)
    }

    private fun pruneAbsentStates() {
        if (states.isNotEmpty()) {
            var removedJelly = false
            var removedAny = false
            val it = states.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                if (entry.key !in seen) {
                    removedAny = true
                    if (entry.value.jellyDolled) removedJelly = true
                    val departedFullId = entry.value.fullId
                    it.remove()
                    if (departedFullId != null && departedFullId !in seenAvatarFullIds) {
                        pruneDepartedAvatarPoserOverrides(departedFullId)
                    }
                }
            }
            if (removedAny) {
                nearbyComplexityDirty = true
            }
            if (removedJelly) {
                val _ = jellyDollStateCounter.incrementAndGet()
            }
        }
        if (animeshStates.isNotEmpty()) {
            val _ = animeshStates.keys.retainAll(seenAnimesh)
        }
        if (avatarJointOverrides.isNotEmpty()) {
            val _ = avatarJointOverrides.keys.retainAll(seen)
        }
        if (animeshJointOverrides.isNotEmpty()) {
            val _ = animeshJointOverrides.keys.retainAll(seenAnimesh)
        }
        if (avatarPelvisOffsets.isNotEmpty()) {
            val _ = avatarPelvisOffsets.keys.retainAll(seen)
        }
        if (animeshPelvisOffsets.isNotEmpty()) {
            val _ = animeshPelvisOffsets.keys.retainAll(seenAnimesh)
        }
    }

    private fun pruneDepartedAvatarPoserOverrides(departedFullId: UUID) {
        if (departedFullId in avatarPoserOverrides) {
            avatarPoserOverrides = avatarPoserOverrides - departedFullId
        }
        if (departedFullId in avatarPoserPositionOverrides) {
            avatarPoserPositionOverrides = avatarPoserPositionOverrides - departedFullId
        }
        if (departedFullId in avatarSpatialOffsets) {
            avatarSpatialOffsets = avatarSpatialOffsets - departedFullId
        }
    }

    fun stateFor(avatarLocalId: Long): AvatarState? = states[avatarLocalId]
    fun poseFor(avatarLocalId: Long): AvatarPose? = states[avatarLocalId]?.pose

    /**
     * Resolve the parametric vertical eye offset (meters from avatar bounding-box center)
     * identically for both Filament and OpenGL ES renderers.
     */
    fun eyeOffsetZ(avatar: SimObject?, scene: SceneStore, isSeated: Boolean = false): Float {
        val scaleZ = avatar?.scale?.z ?: AvatarRig.REST_HEIGHT
        val state = avatar?.let { states[it.localId] }
        val appearance = avatar?.let { scene.avatarAppearance(it.fullId) }
        val vpBytes = appearance?.visualParams ?: EMPTY_BYTES
        val shapeMorph = if (avatar == null) {
            null
        } else if (
            state != null &&
            (
                vpBytes === state.cachedVisualParams ||
                    (vpBytes.contentHashCode() == state.cachedParamsHash && vpBytes.contentEquals(state.cachedVisualParams))
                )
        ) {
            state.shapeMorph
        } else if (vpBytes.isNotEmpty()) {
            VisualParams.decode(vpBytes)
        } else {
            null
        }
        val indexedJointPosOverrides = if (state != null) {
            state.indexedJointPosOverrides
        } else {
            avatar?.let { avatarJointOverrides[it.localId] }
                ?.takeIf { it.isNotEmpty() }
                ?.let { IndexedJointPosOverrides.fromMap(it) }
        }
        val hoverZ = VisualParams.effectiveHoverHeightZ(
            appearance?.hoverHeight?.z ?: 0f,
            shapeMorph?.shapeHoverZ ?: 0f,
        )
        val motion = state?.motion
            ?: if (isSeated) AvatarMotionPose.SIT else AvatarMotionPose.STAND
        val pelvisOffsetZ = state?.pelvisOffsetZ
            ?: avatar?.let { avatarPelvisOffsets[it.localId] }
            ?: 0f
        return AvatarRig.eyeOffsetZ(
            avatarScaleZ = scaleZ,
            hoverZ = hoverZ,
            motion = motion,
            pelvisOffsetZ = pelvisOffsetZ,
            shapeMorph = shapeMorph,
            indexedJointPosOverrides = indexedJointPosOverrides,
        )
    }
    fun animeshStateFor(objectLocalId: Long): AnimeshState? = animeshStates[objectLocalId]
    fun animeshPoseFor(objectLocalId: Long): AvatarPose? = animeshStates[objectLocalId]?.pose
    fun animeshPoseRevision(objectLocalId: Long): Long = animeshStates[objectLocalId]?.poseRevision ?: -1L
    fun isJellyDolled(avatarLocalId: Long): Boolean = states[avatarLocalId]?.jellyDolled == true
    fun jellyDollCount(): Int = states.values.count { it.jellyDolled }
    fun isWorldAnimeshFrozen(objectLocalId: Long): Boolean = animeshStates[objectLocalId]?.wasCrowdFrozen == true
    fun activeWorldAnimeshCount(): Int = animeshStates.values.count { it.isWorldAnimesh && !it.wasCrowdFrozen }
    fun complexityReportFor(avatarFullId: UUID): AvatarComplexityReport? = states.values.firstOrNull { it.fullId == avatarFullId }?.complexity
    fun complexityReportForLocalId(avatarLocalId: Long): AvatarComplexityReport? = states[avatarLocalId]?.complexity
    fun selfComplexityReport(): AvatarComplexityReport? = states.values.firstOrNull { it.cachedIsSelf }?.complexity

    /** Read-only immutable snapshot of all evaluated avatar complexity reports keyed by avatar UUID. */
    fun nearbyComplexityReports(): Map<UUID, AvatarComplexityReport> {
        if (states.isEmpty()) return emptyMap()
        val result = LinkedHashMap<UUID, AvatarComplexityReport>(states.size)
        for (st in states.values) {
            val id = st.fullId ?: continue
            val report = st.complexity ?: continue
            result[id] = report
        }
        return if (result.isEmpty()) emptyMap() else result
    }

    fun isClassicSlotHidden(avatarLocalId: Long, bakedSlot: Int): Boolean = isClassicSlotHiddenImpl(avatarLocalId, bakedSlot)

    fun refreshHiddenClassicSlots(
        scene: SceneStore,
        readyAttachmentIds: Set<Long>,
        pbrResolver: ((SimObject, Int) -> ResolvedPbr?)? = null,
        readyAttachmentsVersion: Long = UNVERSIONED,
        materialVersion: Long = UNVERSIONED,
        baseColorResolver: ((SimObject, Int) -> UUID?)? = null,
        faceCountLookup: ((SimObject) -> Int?)? = null,
        pbrFaceVisibleResolver: ((SimObject, Int) -> Boolean)? = null,
        isRiggedLookup: ((SimObject) -> Boolean)? = null,
    ): Set<Long> = refreshHiddenClassicSlotsImpl(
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
        readyAttachmentsVersion: Long = UNVERSIONED,
        materialVersion: Long = UNVERSIONED,
        baseColorResolver: ((SimObject, Int) -> UUID?)? = null,
        faceCountLookup: ((SimObject) -> Int?)? = null,
        pbrFaceVisibleResolver: ((SimObject, Int) -> Boolean)? = null,
        isRiggedLookup: ((SimObject) -> Boolean)? = null,
    ): Set<Long> = refreshHiddenClassicSlotsImpl(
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

    /** Flatten the active bone palette into a reusable `FloatArray` (16 floats per joint). */
    fun flattenBonePalette(
        skin: LlMesh.MeshSkin,
        pose: AvatarPose,
        out: FloatArray? = null,
    ): FloatArray = MeshSkinner.paletteInto(skin, pose, out)

    /** Flatten only the compacted [activeJointIndices] bone matrices into a reusable `FloatArray`. */
    fun flattenCompactedBonePalette(
        skin: LlMesh.MeshSkin,
        pose: AvatarPose,
        activeJointIndices: IntArray,
        out: FloatArray? = null,
    ): FloatArray = MeshSkinner.paletteCompactedInto(skin, pose, activeJointIndices, out)

    /**
     * Flatten either only [activeJointIndices] (when non-null) or the full skin palette into a
     * reusable `FloatArray` (16 floats per joint).
     */
    fun flattenBonePalette(
        skin: LlMesh.MeshSkin,
        pose: AvatarPose,
        activeJointIndices: IntArray?,
        out: FloatArray? = null,
    ): FloatArray = if (activeJointIndices != null) {
        MeshSkinner.paletteInto(skin, pose, activeJointIndices, out)
    } else {
        MeshSkinner.paletteInto(skin, pose, out)
    }

    /**
     * Evaluate posed local-space union bounds `[cx, cy, cz, hx, hy, hz]` into [outCenterHalfExtents]
     * (length >= [MeshSkinner.POSED_BOUNDS_SCRATCH_SIZE]) from precomputed [jointBounds] and a
     * flattened bone palette [flatPalette], in O(activeJoints) time with zero heap allocations.
     */
    fun evaluatePosedBounds(
        jointBounds: MeshSkinner.JointBounds,
        flatPalette: FloatArray,
        outCenterHalfExtents: FloatArray,
        margin: Float = MeshSkinner.DEFAULT_POSED_BOUNDS_MARGIN,
    ): Boolean = MeshSkinner.evaluatePosedBounds(
        jointBounds = jointBounds,
        flatPalette = flatPalette,
        outCenterHalfExtents = outCenterHalfExtents,
        margin = margin,
    )

    /** Reusable scratch output for [attachmentWorldTransformInto] to avoid per-call allocations. */
    class AttachmentWorldTransformScratch {
        var px: Float = 0f
        var py: Float = 0f
        var pz: Float = 0f
        var qx: Float = 0f
        var qy: Float = 0f
        var qz: Float = 0f
        var qw: Float = 1f
        var sx: Float = 1f
        var sy: Float = 1f
        var sz: Float = 1f
        internal val boneScratch = FloatArray(7)
        internal val relScratch = FloatArray(7)
    }

    /**
     * Reusable per-frame cache storing each owner avatar's [SimObject], interpolated world
     * transform, and active [AvatarState.poseRevision] so avatars with many worn attachments
     * only interpolate their owner transform once per frame.
     */
    class OwnerTransformCache {
        class Entry {
            var frameStamp: Long = -1L
            var valid: Boolean = false
            var avatar: SimObject? = null
            var worldPos: Vec3 = Vec3.ZERO
            var worldRot: Quat = Quat.IDENTITY
            var poseRevision: Long = -1L
        }

        private val entries = HashMap<Long, Entry>()
        private var frameStamp: Long = 0L

        fun beginFrame() {
            frameStamp++
            if (entries.size > MAX_CACHED_OWNERS) {
                entries.clear()
            }
        }

        fun clear() {
            entries.clear()
            frameStamp = 0L
        }

        fun resolve(
            ownerLocalId: Long,
            scene: SceneStore,
            coordinator: SharedAvatarPoseCoordinator,
            nowNanos: Long,
        ): Entry? {
            val existing = entries[ownerLocalId]
            if (existing != null && existing.frameStamp == frameStamp) {
                return if (existing.valid) existing else null
            }
            val entry = existing ?: Entry().also { entries[ownerLocalId] = it }
            entry.frameStamp = frameStamp
            val owner = scene.get(ownerLocalId)?.takeIf { it.isAvatar }
            if (owner == null) {
                entry.valid = false
                entry.avatar = null
                return null
            }
            val rawWt = scene.interpolatedWorldTransform(owner, nowNanos)
            if (rawWt == null) {
                entry.valid = false
                entry.avatar = null
                return null
            }
            val ownerState = coordinator.stateFor(ownerLocalId)
            val (worldPos, worldRot) = coordinator.applySpatialOffset(
                avatarFullId = owner.fullId,
                worldPos = rawWt.first,
                worldRot = rawWt.second,
                isSelf = ownerState?.cachedIsSelf == true,
            )
            entry.valid = true
            entry.avatar = owner
            entry.worldPos = worldPos
            entry.worldRot = worldRot
            entry.poseRevision = ownerState?.poseRevision ?: -1L
            return entry
        }

        private companion object {
            const val MAX_CACHED_OWNERS = 256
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
    ): Triple<Vec3, Quat, Vec3>? = attachmentWorldTransformImpl(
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
        out: AttachmentWorldTransformScratch,
        isAnimesh: Boolean = false,
        nowNanos: Long = scene.currentTimeNanos(),
    ): Boolean = attachmentWorldTransformIntoImpl(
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

    fun clear() {
        val hadJelly = states.values.any { it.jellyDolled }
        states.clear()
        animeshStates.clear()
        avatarJointOverrides.clear()
        animeshJointOverrides.clear()
        avatarPelvisOffsets.clear()
        animeshPelvisOffsets.clear()
        seen.clear()
        seenAvatarFullIds.clear()
        seenAnimesh.clear()
        crowdDemotedAvatarIds.clear()
        crowdFrozenAnimeshIds.clear()
        avatarRankScratch.clear()
        animeshRankScratch.clear()
        if (hadJelly) {
            val _ = jellyDollStateCounter.incrementAndGet()
        }
        selfLiveFaceOverrides = LiveFacialOverride.EMPTY
        voiceLipSyncOverrides = emptyMap()
        avatarPoserOverrides = emptyMap()
        avatarPoserPositionOverrides = emptyMap()
        avatarSpatialOffsets = emptyMap()
        publishSelfComplexity(null)
        nearbyComplexityDirty = false
        lastPublishedNearbyComplexityNanos = 0L
        if (lastPublishedNearbyComplexity.isNotEmpty()) {
            lastPublishedNearbyComplexity = emptyMap()
            onNearbyComplexityUpdated?.invoke(emptyMap())
        }
    }

    internal fun hasAnyMeshAttachment(attachments: List<SimObject>): Boolean {
        for (i in attachments.indices) {
            if (attachments[i].sculpt?.kind == SculptKind.MESH) return true
        }
        return false
    }

    companion object {
        internal val EMPTY_ROT_OVERRIDES: Map<String, Quat> = emptyMap()
        internal val EMPTY_POS_OVERRIDES: Map<String, Vec3> = emptyMap()

        /** Invalid sentinel for cached attachment transform signatures on drawn objects. */
        const val INVALID_ATTACHMENT_TRANSFORM_SIGNATURE: Long = Long.MIN_VALUE

        fun attachmentTransformSignature(
            avatar: SimObject,
            avatarWorldPos: Vec3,
            avatarWorldRot: Quat,
            ownerPoseRevision: Long,
            attachRoot: SimObject,
            member: SimObject,
            scene: SceneStore,
            isRigged: Boolean,
            isAnimesh: Boolean = false,
            nowNanos: Long = scene.currentTimeNanos(),
        ): Long = attachmentTransformSignatureImpl(
            avatar = avatar,
            avatarWorldPos = avatarWorldPos,
            avatarWorldRot = avatarWorldRot,
            ownerPoseRevision = ownerPoseRevision,
            attachRoot = attachRoot,
            member = member,
            scene = scene,
            isRigged = isRigged,
            isAnimesh = isAnimesh,
            nowNanos = nowNanos,
        )

        fun createRiggedSkinCandidate(
            scene: SceneStore,
            localId: Long,
            skin: LlMesh.MeshSkin,
        ): RiggedSkinCandidate = createRiggedSkinCandidateImpl(scene, localId, skin)

        fun sortRiggedSkins(
            grouped: Map<Long, List<RiggedSkinCandidate>>,
        ): Map<Long, List<LlMesh.MeshSkin>> = sortRiggedSkinsImpl(grouped)

        internal val UNIT_SCALE = Vec3(1f, 1f, 1f)
        internal val EMPTY_BYTES = ByteArray(0)
        internal val DEFAULT_TRIANGLE_LOOKUP: (SimObject) -> Int = AvatarComplexity::defaultTriangleEstimate
        internal const val UNVERSIONED = -1L
        internal const val NO_READY_FILTER_VERSION = -2L
        internal const val NO_PBR_VERSION = -3L
        internal const val NO_MESH_TRIANGLE_VERSION = -4L
        internal const val NO_MESH_FACE_COUNT_VERSION = -5L
        internal const val SELF_ACTIVE_SKIN_INTERVAL_NS = 16_000_000L
        internal const val SELF_BATTERY_SAVER_SKIN_INTERVAL_NS = 33_000_000L
        internal const val ACTIVE_SKIN_INTERVAL_NS = 33_000_000L
        internal const val IDLE_SKIN_INTERVAL_NS = 100_000_000L
        internal const val JELLYDOLL_SKIN_INTERVAL_NS = 250_000_000L
        internal const val SECONDARY_PASS_CADENCE_MULTIPLIER = 2L
        const val NEARBY_COMPLEXITY_PUBLISH_INTERVAL_NANOS = 250_000_000L
        internal const val MID_CADENCE_DISTANCE_SQ = 16f * 16f
        internal const val FAR_CADENCE_DISTANCE_SQ = 32f * 32f
        internal const val DEFAULT_MAX_SKIN_DISTANCE_METERS = 96f
        const val DEFAULT_MAX_PHYSICS_DISTANCE_METERS = 24f

        fun resolveEffectiveAvatarPhysicsDetail(
            baseDetail: Float,
            isSelf: Boolean,
            batterySaverEnabled: Boolean,
            governorTier: AdaptiveFrameGovernor.BudgetTier,
            camDistSq: Float,
            hasCamera: Boolean,
            deviceTier: DeviceTier = DeviceTier.STANDARD,
            degradationPriority: GovernorDegradationPriority = GovernorDegradationPriority.BALANCED,
        ): Float = resolveEffectiveAvatarPhysicsDetailImpl(
            baseDetail = baseDetail,
            isSelf = isSelf,
            batterySaverEnabled = batterySaverEnabled,
            governorTier = governorTier,
            camDistSq = camDistSq,
            hasCamera = hasCamera,
            deviceTier = deviceTier,
            degradationPriority = degradationPriority,
        )

        /** Distance hysteresis (meters) preventing boundary oscillation for crowd-capped avatars & world Animesh. */
        const val CROWD_HYSTERESIS_METERS: Float = 2.0f

        fun conservativeBoundingSphereRadius(
            cx: Float,
            cy: Float,
            cz: Float,
            hx: Float,
            hy: Float,
            hz: Float,
        ): Float = conservativeBoundingSphereRadiusImpl(cx, cy, cz, hx, hy, hz)

        /**
         * Rebuilds [outRadii] with the maximum finite positive posed cull radius per Animesh root
         * across [animatedIds], clearing any stale entries from removed parts.
         */
        inline fun <T> populateAnimeshCullRadii(
            animatedIds: Iterable<Long>,
            outRadii: MutableMap<Long, Float>,
            lookupDrawn: (Long) -> T?,
            isRiggedAnimesh: (T) -> Boolean,
            animeshRootIdOf: (T, Long) -> Long,
            posedCullRadiusOf: (T) -> Float,
        ) {
            outRadii.clear()
            for (localId in animatedIds) {
                val drawn = lookupDrawn(localId) ?: continue
                if (!isRiggedAnimesh(drawn)) continue
                val radius = posedCullRadiusOf(drawn)
                if (!radius.isFinite() || radius <= 0f) continue
                val rootId = animeshRootIdOf(drawn, localId)
                val prev = outRadii[rootId]
                if (prev == null || radius > prev) {
                    outRadii[rootId] = radius
                }
            }
        }
    }
}
