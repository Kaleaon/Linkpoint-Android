package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.RenderSettingBounds
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Shared, backend-agnostic avatar and Animesh skeletal pose coordinator used identically by both
 * Linkpoint's Filament renderer (`AvatarRenderer`) and OpenGL ES renderer (`GlesWorldRenderer`).
 *
 * Owns `.anim` keyframe blending, `VisualParams` shape morphing, `alt_inverse_bind_matrix` joint
 * position overrides, BoM classic-slot visibility, Avatar Complexity (ARC) JellyDoll evaluation,
 * Animesh stepping, bone palette flattening, and rigid/rigged attachment world transforms.
 */
class SharedAvatarPoseCoordinator(
    private val animFetcher: AnimFetcher? = null,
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
        var cachedIsSelf: Boolean = false,
        var lastCollisionPlane: Vec4? = null,
        var lastAvatarRot: Quat = Quat.IDENTITY,
        val motionHysteresis: PhysicsLocomotionResolver.RemoteMotionHysteresis = PhysicsLocomotionResolver.RemoteMotionHysteresis(),
        val physicsSolver: AvatarPhysicsSolver = AvatarPhysicsSolver(),
        var cachedPhysicsSettingsVersion: Long = Long.MIN_VALUE,
        var wasPhysicsActive: Boolean = false,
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
        var wasOwnerJellyDolled: Boolean = false,
        var isWorldAnimesh: Boolean = false,
        var wasCrowdFrozen: Boolean = false,
    )

    private data class CrowdRankEntry(
        val localId: Long,
        val effectiveDistanceMeters: Float,
        val priorityTier: Int = CROWD_PRIORITY_STANDARD,
    )

    private val states = HashMap<Long, AvatarState>()
    private val animeshStates = HashMap<Long, AnimeshState>()
    private val avatarJointOverrides = HashMap<Long, Map<String, Vec3>>()
    private val animeshJointOverrides = HashMap<Long, Map<String, Vec3>>()
    private val avatarPelvisOffsets = HashMap<Long, Float>()
    private val animeshPelvisOffsets = HashMap<Long, Float>()
    private val seen = HashSet<Long>()
    private val seenAvatarFullIds = HashSet<UUID>()
    private val seenAnimesh = HashSet<Long>()
    private val crowdDemotedAvatarIds = HashSet<Long>()
    private val morphCapDemotedAvatarIds = HashSet<Long>()
    private val crowdFrozenAnimeshIds = HashSet<Long>()
    private val avatarRankScratch = ArrayList<CrowdRankEntry>()
    private val morphRankScratch = ArrayList<CrowdRankEntry>()
    private val animeshRankScratch = ArrayList<CrowdRankEntry>()

    /** Number of non-neutral [AvatarBodyMesh.compactedMeshFor] rebuilds performed by this coordinator. */
    internal var bodyMorphRebuildCount: Long = 0L
        private set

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
    private val resolveAnim: (UUID) -> KeyframeAnim? = { id ->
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

    private val complexitySettingsCounter = AtomicLong(0L)
    val complexitySettingsVersion: Long get() = complexitySettingsCounter.get()

    private val jellyDollStateCounter = AtomicLong(0L)
    val jellyDollStateVersion: Long get() = jellyDollStateCounter.get()

    private val selfPoserOverridesCounter = AtomicLong(0L)
    val selfPoserOverridesVersion: Long get() = selfPoserOverridesCounter.get()

    private val avatarPoserOverridesCounter = AtomicLong(0L)
    val avatarPoserOverridesVersion: Long get() = avatarPoserOverridesCounter.get()

    private val avatarSpatialOffsetsCounter = AtomicLong(0L)
    val avatarSpatialOffsetsVersion: Long get() = avatarSpatialOffsetsCounter.get()

    private val selfLiveFaceOverridesCounter = AtomicLong(0L)
    val selfLiveFaceOverridesVersion: Long get() = selfLiveFaceOverridesCounter.get()

    private val voiceLipSyncOverridesCounter = AtomicLong(0L)
    val voiceLipSyncOverridesVersion: Long get() = voiceLipSyncOverridesCounter.get()

    private val physicsSettingsCounter = AtomicLong(0L)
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
    private var nearbyComplexityDirty: Boolean = false

    private fun publishSelfComplexity(report: AvatarComplexityReport?) {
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
    ) {
        consumePendingSkeletonReset(ownAvatarId)
        seen.clear()
        seenAvatarFullIds.clear()
        seenAnimesh.clear()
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
            )
        }

        resolveCrowdFrozenWorldAnimesh(
            animeshRoots = animeshRoots,
            scene = scene,
            nowNanos = nowNanos,
            cameraPos = cameraPos,
            maxActiveWorldAnimesh = maxActiveWorldAnimesh,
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
                maxSkinDistanceMeters = maxSkinDistanceMeters,
                crowdFrozen = o.localId in crowdFrozenAnimeshIds,
                animeshCullRadiusLookup = animeshCullRadiusLookup,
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
    ) {
        consumePendingSkeletonReset(ownAvatarId)
        seen.clear()
        seenAvatarFullIds.clear()
        seenAnimesh.clear()

        val avatarObjects = scene.avatars()
        resolveCrowdDemotedAvatars(
            avatars = avatarObjects,
            scene = scene,
            nowNanos = nowNanos,
            ownAvatarId = ownAvatarId,
            cameraPos = cameraPos,
            maxNonImpostorAvatars = maxNonImpostorAvatars,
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
                maxSkinDistanceMeters = maxSkinDistanceMeters,
                crowdFrozen = o.localId in crowdFrozenAnimeshIds,
                animeshCullRadiusLookup = animeshCullRadiusLookup,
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

    private fun resolveCrowdDemotedAvatars(
        avatars: List<SimObject>,
        scene: SceneStore,
        nowNanos: Long,
        ownAvatarId: UUID?,
        cameraPos: Vec3?,
        maxNonImpostorAvatars: Int,
    ) {
        crowdDemotedAvatarIds.clear()
        if (maxNonImpostorAvatars <= 0 || maxNonImpostorAvatars == RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS) {
            return
        }
        if (forceJellyDollNonSelf) return

        avatarRankScratch.clear()
        val guard = griefGuard
        for (av in avatars) {
            val isSelf = ownAvatarId != null && av.fullId == ownAvatarId
            if (isSelf) continue
            val override = av.fullId?.let { avatarOverrides[it] } ?: AvatarRenderOverride.AUTO
            val alreadyQuarantined = av.fullId != null && guard?.isAvatarQuarantined(av.fullId) == true
            if (alreadyQuarantined || override == AvatarRenderOverride.ALWAYS_JELLYDOLL) continue
            val existing = states[av.localId]
            if (existing?.baseJellyDolled == true) continue
            val isFriendExempt = alwaysShowFriends && av.fullId != null && av.fullId in friendAvatarIds
            val priorityTier = when {
                override == AvatarRenderOverride.ALWAYS_RENDER -> CROWD_PRIORITY_ALWAYS_RENDER
                isFriendExempt -> CROWD_PRIORITY_FRIEND
                else -> CROWD_PRIORITY_STANDARD
            }
            val pos = scene.interpolatedWorldTransform(av, nowNanos)?.first ?: av.position
            val dist = sqrt(distanceSquared(pos, cameraPos))
            val hysteresis = if (existing?.crowdCapJellyDolled == true) CROWD_HYSTERESIS_METERS else 0f
            avatarRankScratch += CrowdRankEntry(
                localId = av.localId,
                effectiveDistanceMeters = dist + hysteresis,
                priorityTier = priorityTier,
            )
        }
        if (avatarRankScratch.size <= maxNonImpostorAvatars) return
        avatarRankScratch.sortWith(CROWD_RANK_COMPARATOR)
        for (i in maxNonImpostorAvatars until avatarRankScratch.size) {
            crowdDemotedAvatarIds += avatarRankScratch[i].localId
        }
    }

    private fun resolveMorphCapDemotedAvatars(
        avatars: List<SimObject>,
        scene: SceneStore,
        nowNanos: Long,
        ownAvatarId: UUID?,
        cameraPos: Vec3?,
        frustumCuller: FrustumCuller?,
        maxSkinDistanceMeters: Float,
        maxMorphedRemoteAvatars: Int,
        avatarMorphMaxDistanceMeters: Float,
        gpuMorphTargetsSupported: Boolean = false,
    ) {
        morphCapDemotedAvatarIds.clear()
        if (gpuMorphTargetsSupported ||
            maxMorphedRemoteAvatars < 0 ||
            maxMorphedRemoteAvatars == RenderTierPolicy.UNRESTRICTED_MAX_MORPHED_REMOTE_AVATARS
        ) {
            return
        }
        if (maxMorphedRemoteAvatars == 0) {
            for (av in avatars) {
                val isSelf = ownAvatarId != null && av.fullId == ownAvatarId
                if (!isSelf) {
                    morphCapDemotedAvatarIds += av.localId
                }
            }
            return
        }

        morphRankScratch.clear()
        val guard = griefGuard
        val maxSkinDistSq = maxSkinDistanceMeters * maxSkinDistanceMeters
        for (av in avatars) {
            val isSelf = ownAvatarId != null && av.fullId == ownAvatarId
            if (isSelf) continue
            if (forceJellyDollNonSelf) continue
            if (av.localId in crowdDemotedAvatarIds) continue
            val override = av.fullId?.let { avatarOverrides[it] } ?: AvatarRenderOverride.AUTO
            val alreadyQuarantined = av.fullId != null && guard?.isAvatarQuarantined(av.fullId) == true
            if (alreadyQuarantined || override == AvatarRenderOverride.ALWAYS_JELLYDOLL) continue
            val existing = states[av.localId]
            if (existing?.jellyDolled == true || existing?.baseJellyDolled == true) continue

            val pos = scene.interpolatedWorldTransform(av, nowNanos)?.first ?: av.position
            if (frustumCuller != null) {
                val avatarRadius = (av.scale.z.coerceIn(0.8f, 4.0f) * 1.25f).coerceAtLeast(1.8f)
                if (!frustumCuller.intersectsSphere(pos.x, pos.y, pos.z, avatarRadius)) continue
            }
            val camDistSq = distanceSquared(pos, cameraPos)
            if (cameraPos != null && camDistSq > maxSkinDistSq) continue
            val dist = if (cameraPos != null) sqrt(camDistSq) else 0f
            val currentlyMorphed = existing != null && existing.vertexMorphEligible && !existing.cachedBodyMorphWeights.isNeutral
            if (cameraPos != null && !RenderTierPolicy.allowsAvatarVertexMorphAtDistance(
                    distanceMeters = dist,
                    isSelf = false,
                    currentlyMorphed = currentlyMorphed,
                    maxDistanceMeters = avatarMorphMaxDistanceMeters,
                )
            ) {
                continue
            }

            // Only avatars with non-neutral vertex morphs compete for dedicated morph slots.
            val hasNonNeutralMorph = if (existing != null) {
                val vpBytes = scene.avatarAppearance(av.fullId)?.visualParams ?: EMPTY_BYTES
                if (vpBytes !== existing.cachedVisualParams &&
                    (vpBytes.contentHashCode() != existing.cachedParamsHash || !vpBytes.contentEquals(existing.cachedVisualParams))
                ) {
                    !VisualParams.decode(vpBytes).vertexMorphs.isNeutral
                } else {
                    !existing.shapeMorph.vertexMorphs.isNeutral
                }
            } else {
                val vpBytes = scene.avatarAppearance(av.fullId)?.visualParams ?: EMPTY_BYTES
                vpBytes.isNotEmpty() && !VisualParams.decode(vpBytes).vertexMorphs.isNeutral
            }
            if (!hasNonNeutralMorph) continue

            val isFriendExempt = alwaysShowFriends && av.fullId != null && av.fullId in friendAvatarIds
            val priorityTier = when {
                override == AvatarRenderOverride.ALWAYS_RENDER -> CROWD_PRIORITY_ALWAYS_RENDER
                isFriendExempt -> CROWD_PRIORITY_FRIEND
                else -> CROWD_PRIORITY_STANDARD
            }
            val hysteresis = if (!currentlyMorphed) CROWD_HYSTERESIS_METERS else 0f
            morphRankScratch += CrowdRankEntry(
                localId = av.localId,
                effectiveDistanceMeters = dist + hysteresis,
                priorityTier = priorityTier,
            )
        }
        if (morphRankScratch.size <= maxMorphedRemoteAvatars) return
        morphRankScratch.sortWith(CROWD_RANK_COMPARATOR)
        for (i in maxMorphedRemoteAvatars until morphRankScratch.size) {
            morphCapDemotedAvatarIds += morphRankScratch[i].localId
        }
    }

    private fun resolveCrowdFrozenWorldAnimesh(
        animeshRoots: List<SimObject>,
        scene: SceneStore,
        nowNanos: Long,
        cameraPos: Vec3?,
        maxActiveWorldAnimesh: Int,
    ) {
        crowdFrozenAnimeshIds.clear()
        val freezeAll = forceJellyDollNonSelf
        val capActive = !freezeAll &&
            maxActiveWorldAnimesh in 1 until RenderTierPolicy.UNRESTRICTED_MAX_ACTIVE_WORLD_ANIMESH
        if (!freezeAll && !capActive) return

        animeshRankScratch.clear()
        for (o in animeshRoots) {
            val attachRoot = scene.attachmentRoot(o)
            val ownerAvatar = attachRoot?.let { scene.get(it.parentId) }?.takeIf { it.isAvatar }
            if (ownerAvatar != null) continue
            if (freezeAll) {
                crowdFrozenAnimeshIds += o.localId
                continue
            }
            val pos = scene.interpolatedWorldTransform(o, nowNanos)?.first ?: o.position
            val dist = sqrt(distanceSquared(pos, cameraPos))
            val existing = animeshStates[o.localId]
            val hysteresis = if (existing?.wasCrowdFrozen == true) CROWD_HYSTERESIS_METERS else 0f
            animeshRankScratch += CrowdRankEntry(o.localId, dist + hysteresis)
        }
        if (freezeAll || animeshRankScratch.size <= maxActiveWorldAnimesh) return
        animeshRankScratch.sortWith(CROWD_RANK_COMPARATOR)
        for (i in maxActiveWorldAnimesh until animeshRankScratch.size) {
            crowdFrozenAnimeshIds += animeshRankScratch[i].localId
        }
    }

    private fun processAnimesh(
        o: SimObject,
        scene: SceneStore,
        dt: Float,
        nowNanos: Long,
        cameraPos: Vec3?,
        frustumCuller: FrustumCuller?,
        batterySaverEnabled: Boolean,
        governorTier: AdaptiveFrameGovernor.BudgetTier,
        maxSkinDistanceMeters: Float = DEFAULT_MAX_SKIN_DISTANCE_METERS,
        crowdFrozen: Boolean = false,
        animeshCullRadiusLookup: ((Long) -> Float?)? = null,
    ) {
        val attachRoot = scene.attachmentRoot(o)
        val ownerAvatar = attachRoot?.let { scene.get(it.parentId) }?.takeIf { it.isAvatar }
        val isWorldAnimesh = ownerAvatar == null
        val effectiveCrowdFrozen = isWorldAnimesh && crowdFrozen
        val pos = ownerAvatar?.let { scene.interpolatedWorldTransform(it, nowNanos)?.first }
            ?: scene.interpolatedWorldTransform(o, nowNanos)?.first
            ?: o.position
        val maxSkinDistSq = maxSkinDistanceMeters * maxSkinDistanceMeters
        val camDistSq = distanceSquared(pos, cameraPos)
        val beyondSkinDistance = cameraPos != null && camDistSq > maxSkinDistSq
        val inFrustum = if (frustumCuller != null) {
            val primRadius = (maxOf(o.scale.x, o.scale.y, o.scale.z) * 0.87f).coerceAtLeast(1.5f)
            val posedRadius = animeshCullRadiusLookup?.invoke(o.localId)
            val radius = if (posedRadius != null && posedRadius.isFinite() && posedRadius > 0f) {
                maxOf(primRadius, posedRadius)
            } else {
                primRadius
            }
            frustumCuller.intersectsSphere(pos.x, pos.y, pos.z, radius)
        } else {
            true
        }
        val ownerJellyDolled = ownerAvatar != null && states[ownerAvatar.localId]?.jellyDolled == true
        val objAnim = scene.objectAnimation(o.fullId)
        val activeAnimSequences = objAnim?.animationSequences.orEmpty()
        val animRevision = objAnim?.revision ?: -1L
        val st = animeshStates[o.localId]
        val overrides = animeshJointOverrides[o.localId].orEmpty()
        val pelvisOffsetZ = animeshPelvisOffsets[o.localId] ?: 0f
        if (st == null) {
            val player = AnimationPlayer()
            val workspace = AvatarPoseWorkspace()
            val indexedOverrides = IndexedJointPosOverrides.fromMap(overrides)
            val useWorkspaceAnim = !ownerJellyDolled && !effectiveCrowdFrozen && inFrustum && !beyondSkinDistance &&
                animFetcher != null && activeAnimSequences.isNotEmpty()
            if (useWorkspaceAnim) {
                AvatarRig.resetWorkspaceLocalRotationsToIdentity(workspace)
                stepAnimationsInto(player, activeAnimSequences, 0f, workspace)
            }
            val pose = AvatarRig.computeAnimeshPoseInto(
                workspace = workspace,
                indexedJointPosOverrides = indexedOverrides,
                useWorkspaceAnim = useWorkspaceAnim,
                pelvisOffsetZ = pelvisOffsetZ,
            )
            animeshStates[o.localId] = AnimeshState(
                localId = o.localId,
                pose = pose,
                poseRevision = 1L,
                lastSkinNanos = nowNanos,
                animPlayer = player,
                cachedAnimRevision = animRevision,
                jointPosOverrides = overrides,
                indexedJointPosOverrides = indexedOverrides,
                pelvisOffsetZ = pelvisOffsetZ,
                poseWorkspace = workspace,
                wasInFrustum = inFrustum,
                wasBeyondSkinDistance = beyondSkinDistance,
                wasOwnerJellyDolled = ownerJellyDolled,
                isWorldAnimesh = isWorldAnimesh,
                wasCrowdFrozen = effectiveCrowdFrozen,
            )
        } else {
            st.isWorldAnimesh = isWorldAnimesh
            val unfrozen = st.wasCrowdFrozen && !effectiveCrowdFrozen
            st.wasCrowdFrozen = effectiveCrowdFrozen
            if (effectiveCrowdFrozen) {
                st.wasOwnerJellyDolled = ownerJellyDolled
                return
            }
            st.phaseSeconds += dt
            val unJellyDolled = st.wasOwnerJellyDolled && !ownerJellyDolled
            st.wasOwnerJellyDolled = ownerJellyDolled
            if (!inFrustum) {
                st.wasInFrustum = false
                return
            }
            val reenteredFrustum = !st.wasInFrustum
            st.wasInFrustum = true
            if (beyondSkinDistance) {
                st.wasBeyondSkinDistance = true
                return
            }
            val reenteredSkinRange = st.wasBeyondSkinDistance
            st.wasBeyondSkinDistance = false
            val animChanged = animRevision != st.cachedAnimRevision
            val hasAnims = st.animPlayer.hasTracks() || activeAnimSequences.isNotEmpty()
            val baseCadence = if (hasAnims) ACTIVE_SKIN_INTERVAL_NS else IDLE_SKIN_INTERVAL_NS
            val cadence = resolveSkinCadenceNs(
                baseCadenceNs = baseCadence,
                isSelf = false,
                isJellyDolled = ownerJellyDolled,
                camDistSq = camDistSq,
                batterySaverEnabled = batterySaverEnabled,
                governorTier = governorTier,
            )
            val shouldRecompute = if (ownerJellyDolled) {
                reenteredFrustum || reenteredSkinRange || nowNanos - st.lastSkinNanos >= cadence
            } else {
                reenteredFrustum || reenteredSkinRange || unJellyDolled || unfrozen ||
                    st.overridesDirty || animChanged || nowNanos - st.lastSkinNanos >= cadence
            }
            if (shouldRecompute) {
                st.overridesDirty = false
                st.cachedAnimRevision = animRevision
                val useWorkspaceAnim = !ownerJellyDolled && animFetcher != null && hasAnims
                if (useWorkspaceAnim) {
                    AvatarRig.resetWorkspaceLocalRotationsToIdentity(st.poseWorkspace)
                    stepAnimationsInto(
                        st.animPlayer,
                        activeAnimSequences,
                        st.phaseSeconds,
                        st.poseWorkspace,
                    )
                }
                st.pose = AvatarRig.computeAnimeshPoseInto(
                    workspace = st.poseWorkspace,
                    indexedJointPosOverrides = st.indexedJointPosOverrides,
                    useWorkspaceAnim = useWorkspaceAnim,
                    pelvisOffsetZ = st.pelvisOffsetZ,
                )
                st.poseRevision++
                st.lastSkinNanos = nowNanos
            }
        }
    }

    private fun processAvatar(
        o: SimObject,
        precomputedAttachments: List<SimObject>?,
        scene: SceneStore,
        dt: Float,
        nowNanos: Long,
        ownAvatarId: UUID?,
        cameraPos: Vec3?,
        readyAttachmentIds: Set<Long>?,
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
        maxSkinDistanceMeters: Float = DEFAULT_MAX_SKIN_DISTANCE_METERS,
        nameLookup: ((SimObject) -> String?)? = null,
        effectiveMaxAvatarComplexity: Int = maxAvatarComplexity,
        exemptMaxAvatarComplexity: Int = RenderTierPolicy.UNRESTRICTED_EXEMPT_MAX_AVATAR_COMPLEXITY,
        faceCountLookup: ((SimObject) -> Int?)? = null,
        isRiggedLookup: ((SimObject) -> Boolean)? = null,
        crowdCapDemoted: Boolean = false,
        morphCapDemoted: Boolean = false,
        avatarMorphMaxDistanceMeters: Float = RenderTierPolicy.UNRESTRICTED_AVATAR_MORPH_DISTANCE_METERS,
        gpuMorphTargetsSupported: Boolean = false,
    ) {
        val rawWt = scene.interpolatedWorldTransform(o, nowNanos) ?: return
        val appState = scene.avatarAppearance(o.fullId)
        val isSelf = ownAvatarId != null && o.fullId == ownAvatarId
        val (pos, rot) = applySpatialOffset(o.fullId, rawWt.first, rawWt.second, isSelf = isSelf)
        val maxSkinDistSq = maxSkinDistanceMeters * maxSkinDistanceMeters
        val structuralVer = scene.structuralVersion
        val settingsVer = complexitySettingsCounter.get()
        val poserOverridesVer = if (isSelf) selfPoserOverridesCounter.get() else Long.MIN_VALUE
        val avatarPoserVer = avatarPoserOverridesCounter.get()
        val hasAvatarPoserForAvatar = o.fullId != null && (
            !avatarPoserOverrides[o.fullId].isNullOrEmpty() ||
                !avatarPoserPositionOverrides[o.fullId].isNullOrEmpty()
            )
        val selfLiveFaceVer = if (isSelf) selfLiveFaceOverridesCounter.get() else Long.MIN_VALUE
        val voiceLipSyncVer = voiceLipSyncOverridesCounter.get()
        val voiceOverrideForAvatar = o.fullId?.let { voiceLipSyncOverrides[it] }?.takeUnless { it.isEmpty }
        val hasPbr = baseColorResolver != null || pbrResolver != null
        val effectiveReadyVer = if (readyAttachmentIds == null) NO_READY_FILTER_VERSION else readyAttachmentsVersion
        val effectiveMatVer = if (!hasPbr) NO_PBR_VERSION else materialVersion
        val effectiveMeshDecodeVer = if (triangleLookup == null) NO_MESH_TRIANGLE_VERSION else meshDecodeVersion
        val effectiveBomMeshDecodeVer = if (faceCountLookup == null && isRiggedLookup == null) NO_MESH_FACE_COUNT_VERSION else meshDecodeVersion
        val effectiveTriangleLookup = triangleLookup ?: DEFAULT_TRIANGLE_LOOKUP
        val inFrustum = if (isSelf || frustumCuller == null) {
            true
        } else {
            val avatarRadius = (o.scale.z.coerceIn(0.8f, 4.0f) * 1.25f).coerceAtLeast(1.8f)
            frustumCuller.intersectsSphere(pos.x, pos.y, pos.z, avatarRadius)
        }

        val existing = states[o.localId]
        if (existing == null) {
            val attachments = precomputedAttachments ?: scene.bodyAttachmentsOf(o.localId)
            val hasMeshAttachments = hasAnyMeshAttachment(attachments)
            val hidden = AvatarAppearanceResolver.hiddenClassicSlots(
                attachments = attachments,
                readyAttachmentIds = readyAttachmentIds,
                pbrResolver = pbrResolver,
                baseColorResolver = baseColorResolver,
                hasPbrOverrides = if (baseColorResolver != null) { obj -> !scene.overridesFor(obj.localId).isNullOrEmpty() } else null,
                faceCountLookup = faceCountLookup,
                pbrFaceVisibleResolver = pbrFaceVisibleResolver,
                isRiggedLookup = isRiggedLookup,
            )
            val override = o.fullId?.let { avatarOverrides[it] } ?: AvatarRenderOverride.AUTO
            val isFriend = o.fullId != null && o.fullId in friendAvatarIds
            val guard = griefGuard
            val alreadyQuarantined = !isSelf && o.fullId != null && guard?.isAvatarQuarantined(o.fullId) == true
            val evaluatedReport = AvatarComplexity.evaluate(
                avatar = o,
                bodyAttachments = attachments,
                triangleLookup = effectiveTriangleLookup,
                maxComplexity = effectiveMaxAvatarComplexity,
                isSelf = isSelf,
                override = override,
                nameLookup = nameLookup,
                forceJellyDoll = !isSelf && (forceJellyDollNonSelf || alreadyQuarantined),
                wasJellyDolled = false,
                isFriend = isFriend,
                alwaysShowFriends = alwaysShowFriends,
                exemptMaxComplexity = exemptMaxAvatarComplexity,
            )
            val quarantineIncident = if (!isSelf && o.fullId != null && guard != null) {
                guard.recordAvatarComplexity(
                    avatarId = o.fullId!!,
                    report = evaluatedReport,
                    avatarName = nameLookup?.invoke(o),
                    position = pos,
                    isSelf = false,
                )
            } else {
                null
            }
            val baseReport = if (quarantineIncident != null && !evaluatedReport.isJellyDoll) {
                evaluatedReport.copy(isJellyDoll = true)
            } else {
                evaluatedReport
            }
            val baseJelly = baseReport.isJellyDoll
            val crowdDemoted = !isSelf && !baseJelly && crowdCapDemoted
            val effectiveJelly = !isSelf && (baseJelly || crowdDemoted)
            val report = if (baseReport.isJellyDoll == effectiveJelly) {
                baseReport
            } else {
                baseReport.copy(isJellyDoll = effectiveJelly)
            }
            if (effectiveJelly) {
                val _ = jellyDollStateCounter.incrementAndGet()
            }
            if (isSelf) {
                publishSelfComplexity(report)
            }
            nearbyComplexityDirty = true
            val activeAnimIds = appState?.animations.orEmpty()
            val activeAnimSequences = appState?.animationSequences.orEmpty()
            val initialSpeed = if (o.parentId == 0L && o.motionTimestampNanos > 0L) {
                sqrt(o.velocity.x * o.velocity.x + o.velocity.y * o.velocity.y).coerceAtMost(12f)
            } else {
                0f
            }
            val motionHysteresis = PhysicsLocomotionResolver.RemoteMotionHysteresis()
            val rawMotion = PhysicsLocomotionResolver.classifyRemoteMotion(
                activeAnimations = activeAnimIds,
                horizontalSpeedMps = initialSpeed,
                collisionPlane = o.collisionPlane,
                avatarWorldPos = pos,
                velocity = o.velocity,
                acceleration = o.acceleration,
                parentId = o.parentId,
                dt = 0f,
                hysteresis = motionHysteresis,
                isInitial = true,
            )
            val motion = resolveSeatedMotion(o, rawMotion, activeAnimIds)
            val vpBytes = appState?.visualParams ?: EMPTY_BYTES
            val morph = VisualParams.decode(vpBytes)
            val player = AnimationPlayer()
            val allowCustomAnims = !report.isJellyDoll && inFrustum
            val overrides = avatarJointOverrides[o.localId].orEmpty()
            val indexedOverrides = IndexedJointPosOverrides.fromMap(overrides)
            val pelvisOffsetZ = avatarPelvisOffsets[o.localId] ?: 0f
            val (poser, poserPos) = resolveEffectiveBoneOverrides(o.fullId, isSelf, voiceOverrideForAvatar)
            val hoverZ = VisualParams.effectiveHoverHeightZ(appState?.hoverHeight?.z ?: 0f, morph.shapeHoverZ)
            val scaleZ = o.scale.z
            val workspace = AvatarPoseWorkspace()
            val useWorkspaceAnim = allowCustomAnims && animFetcher != null &&
                (activeAnimIds.isNotEmpty() || activeAnimSequences.isNotEmpty())
            if (useWorkspaceAnim) {
                AvatarRig.writeProceduralLocalRotationsInto(workspace, motion, 0f)
                stepAnimationsInto(player, activeAnimSequences, 0f, workspace)
            }
            val pose = AvatarRig.computePoseInto(
                workspace = workspace,
                avatarScaleZ = scaleZ,
                hoverZ = hoverZ,
                motion = motion,
                phaseSeconds = 0f,
                shapeMorph = morph,
                poserOverrides = poser,
                poserPositionOverrides = poserPos,
                collisionPlane = o.collisionPlane,
                avatarWorldPos = pos,
                avatarWorldRot = rot,
                indexedJointPosOverrides = indexedOverrides,
                useWorkspaceAnim = useWorkspaceAnim,
                pelvisOffsetZ = pelvisOffsetZ,
            )
            val initialCamDistSq = distanceSquared(pos, cameraPos)
            val initialBeyondSkinDistance = !isSelf && cameraPos != null && initialCamDistSq > maxSkinDistSq
            val initialWithinMorphDistance = isSelf || cameraPos == null ||
                RenderTierPolicy.allowsAvatarVertexMorphAtDistance(
                    distanceMeters = sqrt(initialCamDistSq),
                    isSelf = false,
                    currentlyMorphed = false,
                    maxDistanceMeters = avatarMorphMaxDistanceMeters,
                )
            val initialMorphEligible = isSelf ||
                (
                    inFrustum &&
                        !effectiveJelly &&
                        !initialBeyondSkinDistance &&
                        (gpuMorphTargetsSupported || (initialWithinMorphDistance && !morphCapDemoted))
                    )
            val initialVertexMorphs = if (initialMorphEligible) {
                morph.vertexMorphs
            } else {
                ClassicVertexMorphWeights.NEUTRAL
            }
            val initialBodyMesh = if (gpuMorphTargetsSupported || initialVertexMorphs.isNeutral) {
                AvatarBodyMesh.COMPACTED_MESH
            } else {
                bodyMorphRebuildCount++
                AvatarBodyMesh.compactedMeshFor(initialVertexMorphs)
            }
            val initialVertexMorphRev = if (initialVertexMorphs.isNeutral) 0L else 1L
            states[o.localId] = AvatarState(
                localId = o.localId,
                fullId = o.fullId,
                lastPos = pos,
                speedMps = initialSpeed,
                motion = motion,
                pose = pose,
                hiddenClassicSlots = hidden,
                poseRevision = 1L,
                lastSkinNanos = nowNanos,
                animPlayer = player,
                cachedVisualParams = vpBytes,
                cachedParamsHash = vpBytes.contentHashCode(),
                cachedHoverZ = hoverZ,
                cachedScaleZ = scaleZ,
                shapeMorph = morph,
                cachedBodyMorphWeights = initialVertexMorphs,
                cachedBodyCompactedMesh = initialBodyMesh,
                vertexMorphRevision = initialVertexMorphRev,
                vertexMorphEligible = initialMorphEligible,
                complexity = report,
                jellyDolled = report.isJellyDoll,
                baseJellyDolled = baseJelly,
                crowdCapJellyDolled = crowdDemoted,
                jointPosOverrides = overrides,
                indexedJointPosOverrides = indexedOverrides,
                pelvisOffsetZ = pelvisOffsetZ,
                poseWorkspace = workspace,
                cachedBomStructuralVersion = structuralVer,
                cachedArcStructuralVersion = structuralVer,
                cachedComplexitySettingsVersion = settingsVer,
                cachedEffectiveMaxAvatarComplexity = effectiveMaxAvatarComplexity,
                cachedExemptMaxAvatarComplexity = exemptMaxAvatarComplexity,
                cachedPoserOverridesVersion = poserOverridesVer,
                cachedAvatarPoserOverridesVersion = avatarPoserVer,
                hadAvatarPoserOverride = hasAvatarPoserForAvatar,
                cachedSelfLiveFaceVersion = selfLiveFaceVer,
                cachedVoiceLipSyncVersion = voiceLipSyncVer,
                hadVoiceLipSyncOverride = voiceOverrideForAvatar != null,
                cachedMaterialVersion = effectiveMatVer,
                cachedReadyAttachmentsVersion = effectiveReadyVer,
                cachedMeshDecodeVersion = effectiveMeshDecodeVer,
                cachedBomMeshDecodeVersion = effectiveBomMeshDecodeVer,
                hasMeshAttachments = hasMeshAttachments,
                wasInFrustum = inFrustum,
                wasBeyondSkinDistance = initialBeyondSkinDistance,
                cachedIsSelf = isSelf,
                lastCollisionPlane = o.collisionPlane,
                lastAvatarRot = rot,
                motionHysteresis = motionHysteresis,
                cachedPhysicsSettingsVersion = physicsSettingsCounter.get(),
            )
        } else {
            val wasJellyDolled = existing.jellyDolled
            val readyDirty = (readyAttachmentIds != null && readyAttachmentsVersion < 0L) ||
                effectiveReadyVer != existing.cachedReadyAttachmentsVersion
            val matDirty = (hasPbr && materialVersion < 0L) ||
                effectiveMatVer != existing.cachedMaterialVersion
            val meshDecodeDirty = existing.hasMeshAttachments && (
                (triangleLookup != null && meshDecodeVersion < 0L) ||
                    effectiveMeshDecodeVer != existing.cachedMeshDecodeVersion
                )
            val bomMeshDecodeDirty = existing.hasMeshAttachments && (
                ((faceCountLookup != null || isRiggedLookup != null) && meshDecodeVersion < 0L) ||
                    effectiveBomMeshDecodeVer != existing.cachedBomMeshDecodeVersion
                )
            val bomDirty = structuralVer != existing.cachedBomStructuralVersion ||
                readyDirty || matDirty || bomMeshDecodeDirty
            val effectiveMaxArcChanged = effectiveMaxAvatarComplexity != existing.cachedEffectiveMaxAvatarComplexity
            val exemptMaxArcChanged = exemptMaxAvatarComplexity != existing.cachedExemptMaxAvatarComplexity
            val arcDirty = structuralVer != existing.cachedArcStructuralVersion ||
                settingsVer != existing.cachedComplexitySettingsVersion ||
                effectiveMaxArcChanged ||
                exemptMaxArcChanged ||
                isSelf != existing.cachedIsSelf ||
                o.fullId != existing.fullId ||
                meshDecodeDirty

            if (bomDirty || arcDirty) {
                val attachments = precomputedAttachments ?: scene.bodyAttachmentsOf(o.localId)
                if (bomDirty) {
                    existing.hiddenClassicSlots = AvatarAppearanceResolver.hiddenClassicSlots(
                        attachments = attachments,
                        readyAttachmentIds = readyAttachmentIds,
                        pbrResolver = pbrResolver,
                        baseColorResolver = baseColorResolver,
                        hasPbrOverrides = if (baseColorResolver != null) { obj -> !scene.overridesFor(obj.localId).isNullOrEmpty() } else null,
                        faceCountLookup = faceCountLookup,
                        pbrFaceVisibleResolver = pbrFaceVisibleResolver,
                        isRiggedLookup = isRiggedLookup,
                    )
                    existing.cachedBomStructuralVersion = structuralVer
                    existing.cachedReadyAttachmentsVersion = effectiveReadyVer
                    existing.cachedMaterialVersion = effectiveMatVer
                    existing.cachedBomMeshDecodeVersion = effectiveBomMeshDecodeVer
                }
                if (arcDirty) {
                    val override = o.fullId?.let { avatarOverrides[it] } ?: AvatarRenderOverride.AUTO
                    val isFriend = o.fullId != null && o.fullId in friendAvatarIds
                    val guard = griefGuard
                    val alreadyQuarantined = !isSelf && o.fullId != null && guard?.isAvatarQuarantined(o.fullId) == true
                    val evaluatedReport = AvatarComplexity.evaluate(
                        avatar = o,
                        bodyAttachments = attachments,
                        triangleLookup = effectiveTriangleLookup,
                        maxComplexity = effectiveMaxAvatarComplexity,
                        isSelf = isSelf,
                        override = override,
                        nameLookup = nameLookup,
                        forceJellyDoll = !isSelf && (forceJellyDollNonSelf || alreadyQuarantined),
                        wasJellyDolled = existing.baseJellyDolled,
                        isFriend = isFriend,
                        alwaysShowFriends = alwaysShowFriends,
                        exemptMaxComplexity = exemptMaxAvatarComplexity,
                    )
                    val quarantineIncident = if (!isSelf && o.fullId != null && guard != null) {
                        guard.recordAvatarComplexity(
                            avatarId = o.fullId!!,
                            report = evaluatedReport,
                            avatarName = nameLookup?.invoke(o),
                            position = pos,
                            isSelf = false,
                        )
                    } else {
                        null
                    }
                    val report = if (quarantineIncident != null && !evaluatedReport.isJellyDoll) {
                        evaluatedReport.copy(isJellyDoll = true)
                    } else {
                        evaluatedReport
                    }
                    if (existing.complexity != report) {
                        existing.complexity = report
                        nearbyComplexityDirty = true
                    }
                    existing.baseJellyDolled = report.isJellyDoll
                    existing.hasMeshAttachments = hasAnyMeshAttachment(attachments)
                    existing.cachedArcStructuralVersion = structuralVer
                    existing.cachedComplexitySettingsVersion = settingsVer
                    existing.cachedEffectiveMaxAvatarComplexity = effectiveMaxAvatarComplexity
                    existing.cachedExemptMaxAvatarComplexity = exemptMaxAvatarComplexity
                    existing.cachedMeshDecodeVersion = effectiveMeshDecodeVer
                    existing.cachedIsSelf = isSelf
                    if (isSelf) {
                        publishSelfComplexity(report)
                    }
                }
            }
            val crowdDemoted = !isSelf && !existing.baseJellyDolled && crowdCapDemoted
            val effectiveJelly = !isSelf && (existing.baseJellyDolled || crowdDemoted)
            existing.crowdCapJellyDolled = crowdDemoted
            existing.jellyDolled = effectiveJelly
            existing.complexity?.let { rep ->
                if (rep.isJellyDoll != effectiveJelly) {
                    existing.complexity = rep.copy(isJellyDoll = effectiveJelly)
                    nearbyComplexityDirty = true
                }
            }
            if (effectiveJelly != wasJellyDolled) {
                val _ = jellyDollStateCounter.incrementAndGet()
            }
            val unJellyDolled = wasJellyDolled && !existing.jellyDolled

            existing.fullId = o.fullId
            val instantSpeed = if (o.parentId == 0L && o.motionTimestampNanos > 0L) {
                sqrt(o.velocity.x * o.velocity.x + o.velocity.y * o.velocity.y)
            } else {
                val dx = pos.x - existing.lastPos.x
                val dy = pos.y - existing.lastPos.y
                if (dt > 1e-4f) sqrt(dx * dx + dy * dy) / dt else 0f
            }
            existing.speedMps = existing.speedMps * 0.78f + instantSpeed.coerceAtMost(12f) * 0.22f
            existing.lastPos = pos

            val vpBytes = appState?.visualParams ?: EMPTY_BYTES
            var morphChanged = false
            if (vpBytes !== existing.cachedVisualParams) {
                val previousVp = existing.cachedVisualParams
                existing.cachedVisualParams = vpBytes
                val vpHash = vpBytes.contentHashCode()
                if (vpHash != existing.cachedParamsHash || !vpBytes.contentEquals(previousVp)) {
                    existing.cachedParamsHash = vpHash
                    existing.shapeMorph = VisualParams.decode(vpBytes)
                    existing.physicsSolver.reset()
                    existing.poseWorkspace.clearPhysicsOffsets()
                    morphChanged = true
                }
            }

            val hoverZ = VisualParams.effectiveHoverHeightZ(
                appState?.hoverHeight?.z ?: 0f,
                existing.shapeMorph.shapeHoverZ,
            )
            val hoverChanged = abs(hoverZ - existing.cachedHoverZ) > 1e-4f
            if (hoverChanged) {
                existing.cachedHoverZ = hoverZ
            }

            val scaleZ = o.scale.z
            val scaleChanged = abs(scaleZ - existing.cachedScaleZ) > 1e-4f
            if (scaleChanged) {
                existing.cachedScaleZ = scaleZ
            }

            val activeAnimIds = appState?.animations.orEmpty()
            val activeAnimSequences = appState?.animationSequences.orEmpty()
            val plane = o.collisionPlane
            val rawMotion = PhysicsLocomotionResolver.classifyRemoteMotion(
                activeAnimations = activeAnimIds,
                horizontalSpeedMps = existing.speedMps,
                collisionPlane = plane,
                avatarWorldPos = pos,
                velocity = o.velocity,
                acceleration = o.acceleration,
                parentId = o.parentId,
                dt = dt,
                hysteresis = existing.motionHysteresis,
                isInitial = false,
            )
            val motion = resolveSeatedMotion(o, rawMotion, activeAnimIds)
            val motionChanged = motion != existing.motion
            val planeChanged = plane != existing.lastCollisionPlane
            val isSlopedPlane = plane != null && (abs(plane.x) > 1e-4f || abs(plane.y) > 1e-4f)
            val rotChangedOnSlope = isSlopedPlane && rot != existing.lastAvatarRot
            existing.motion = motion
            existing.lastCollisionPlane = plane
            existing.lastAvatarRot = rot
            existing.phaseSeconds += dt

            if (!isSelf && !inFrustum) {
                existing.wasInFrustum = false
                existing.vertexMorphEligible = false
                if (existing.wasPhysicsActive) {
                    existing.physicsSolver.reset()
                    existing.poseWorkspace.clearPhysicsOffsets()
                    existing.wasPhysicsActive = false
                }
                return
            }
            val reenteredFrustum = !existing.wasInFrustum
            existing.wasInFrustum = true

            val isJelly = existing.jellyDolled && !isSelf
            if (isJelly) {
                existing.vertexMorphEligible = false
                if (existing.wasPhysicsActive) {
                    existing.physicsSolver.reset()
                    existing.poseWorkspace.clearPhysicsOffsets()
                    existing.wasPhysicsActive = false
                }
                return
            }

            val camDistSq = distanceSquared(pos, cameraPos)
            if (!isSelf && cameraPos != null && camDistSq > maxSkinDistSq) {
                existing.wasBeyondSkinDistance = true
                existing.vertexMorphEligible = false
                if (existing.wasPhysicsActive) {
                    existing.physicsSolver.reset()
                    existing.poseWorkspace.clearPhysicsOffsets()
                    existing.wasPhysicsActive = false
                }
                return
            }
            val reenteredSkinRange = existing.wasBeyondSkinDistance
            existing.wasBeyondSkinDistance = false

            val currentlyMorphed = existing.vertexMorphEligible && !existing.cachedBodyMorphWeights.isNeutral
            val withinMorphDistance = isSelf || cameraPos == null ||
                RenderTierPolicy.allowsAvatarVertexMorphAtDistance(
                    distanceMeters = sqrt(camDistSq),
                    isSelf = false,
                    currentlyMorphed = currentlyMorphed,
                    maxDistanceMeters = avatarMorphMaxDistanceMeters,
                )
            val morphAllowed = isSelf || gpuMorphTargetsSupported || (withinMorphDistance && !morphCapDemoted)
            existing.vertexMorphEligible = morphAllowed
            val targetMorphWeights = if (morphAllowed) {
                existing.shapeMorph.vertexMorphs
            } else {
                ClassicVertexMorphWeights.NEUTRAL
            }
            if (targetMorphWeights != existing.cachedBodyMorphWeights) {
                existing.cachedBodyMorphWeights = targetMorphWeights
                existing.cachedBodyCompactedMesh = if (gpuMorphTargetsSupported || targetMorphWeights.isNeutral) {
                    AvatarBodyMesh.COMPACTED_MESH
                } else {
                    bodyMorphRebuildCount++
                    AvatarBodyMesh.compactedMeshFor(targetMorphWeights)
                }
                existing.vertexMorphRevision++
            } else if (!gpuMorphTargetsSupported &&
                !targetMorphWeights.isNeutral &&
                existing.cachedBodyCompactedMesh === AvatarBodyMesh.COMPACTED_MESH
            ) {
                bodyMorphRebuildCount++
                existing.cachedBodyCompactedMesh = AvatarBodyMesh.compactedMeshFor(targetMorphWeights)
                existing.vertexMorphRevision++
            } else if (gpuMorphTargetsSupported && existing.cachedBodyCompactedMesh !== AvatarBodyMesh.COMPACTED_MESH) {
                existing.cachedBodyCompactedMesh = AvatarBodyMesh.COMPACTED_MESH
            }

            val hasCustomAnims = existing.animPlayer.hasTracks() ||
                activeAnimIds.isNotEmpty() ||
                activeAnimSequences.isNotEmpty()
            val isActive = motion != AvatarMotionPose.STAND || hasCustomAnims
            val baseCadence = when {
                isSelf && isActive && batterySaverEnabled -> SELF_BATTERY_SAVER_SKIN_INTERVAL_NS
                isSelf && isActive -> SELF_ACTIVE_SKIN_INTERVAL_NS
                isActive -> ACTIVE_SKIN_INTERVAL_NS
                else -> IDLE_SKIN_INTERVAL_NS
            }
            val cadence = resolveSkinCadenceNs(
                baseCadenceNs = baseCadence,
                isSelf = isSelf,
                isJellyDolled = false,
                camDistSq = camDistSq,
                batterySaverEnabled = batterySaverEnabled,
                governorTier = governorTier,
            )

            val physicsVer = physicsSettingsCounter.get()
            val physicsSettingsDirty = physicsVer != existing.cachedPhysicsSettingsVersion
            val effectivePhysicsDetail = resolveEffectiveAvatarPhysicsDetail(
                baseDetail = avatarPhysicsDetail,
                isSelf = isSelf,
                batterySaverEnabled = batterySaverEnabled,
                governorTier = governorTier,
                camDistSq = camDistSq,
                hasCamera = cameraPos != null,
            )
            val physicsProfile = existing.shapeMorph.physicsProfile
            val physicsActive = effectivePhysicsDetail > 1e-4f && physicsProfile.isActive
            val physicsTransitionedOff = !physicsActive && existing.wasPhysicsActive
            if (physicsActive) {
                if (reenteredFrustum || reenteredSkinRange || unJellyDolled) {
                    existing.physicsSolver.reset()
                }
                stepAvatarPhysicsInto(
                    solver = existing.physicsSolver,
                    profile = physicsProfile,
                    dt = dt,
                    effectiveDetail = effectivePhysicsDetail,
                    avatarWorldPos = pos,
                    avatarWorldRot = rot,
                    pose = existing.pose,
                    workspace = existing.poseWorkspace,
                )
            } else {
                existing.physicsSolver.reset()
                existing.poseWorkspace.clearPhysicsOffsets()
            }
            val physicsNeedsRecompute = physicsTransitionedOff ||
                (physicsActive && (physicsSettingsDirty || existing.physicsSolver.hasActiveMotion() || existing.poseWorkspace.hasPhysicsOffsets))

            val poserOverridesDirty = isSelf && poserOverridesVer != existing.cachedPoserOverridesVersion
            val avatarPoserDirty = avatarPoserVer != existing.cachedAvatarPoserOverridesVersion &&
                (hasAvatarPoserForAvatar || existing.hadAvatarPoserOverride)
            val selfLiveFaceDirty = isSelf && selfLiveFaceVer != existing.cachedSelfLiveFaceVersion
            val voiceLipSyncDirty = voiceLipSyncVer != existing.cachedVoiceLipSyncVersion &&
                (voiceOverrideForAvatar != null || existing.hadVoiceLipSyncOverride)
            val shouldRecompute = reenteredFrustum || reenteredSkinRange || unJellyDolled ||
                motionChanged || morphChanged || hoverChanged || scaleChanged || planeChanged ||
                rotChangedOnSlope || existing.overridesDirty || poserOverridesDirty ||
                avatarPoserDirty || selfLiveFaceDirty || voiceLipSyncDirty ||
                physicsNeedsRecompute ||
                nowNanos - existing.lastSkinNanos >= cadence

            if (shouldRecompute) {
                existing.overridesDirty = false
                existing.cachedPhysicsSettingsVersion = physicsVer
                existing.wasPhysicsActive = physicsActive
                if (isSelf) {
                    existing.cachedPoserOverridesVersion = poserOverridesVer
                    existing.cachedSelfLiveFaceVersion = selfLiveFaceVer
                }
                existing.cachedAvatarPoserOverridesVersion = avatarPoserVer
                existing.hadAvatarPoserOverride = hasAvatarPoserForAvatar
                existing.cachedVoiceLipSyncVersion = voiceLipSyncVer
                existing.hadVoiceLipSyncOverride = voiceOverrideForAvatar != null
                val useWorkspaceAnim = animFetcher != null && hasCustomAnims
                if (useWorkspaceAnim) {
                    AvatarRig.writeProceduralLocalRotationsInto(
                        existing.poseWorkspace,
                        motion,
                        existing.phaseSeconds,
                    )
                    stepAnimationsInto(
                        existing.animPlayer,
                        activeAnimSequences,
                        existing.phaseSeconds,
                        existing.poseWorkspace,
                    )
                }
                val (poser, poserPos) = resolveEffectiveBoneOverrides(o.fullId, isSelf, voiceOverrideForAvatar)
                existing.pose = AvatarRig.computePoseInto(
                    workspace = existing.poseWorkspace,
                    avatarScaleZ = scaleZ,
                    hoverZ = hoverZ,
                    motion = motion,
                    phaseSeconds = existing.phaseSeconds,
                    shapeMorph = existing.shapeMorph,
                    poserOverrides = poser,
                    poserPositionOverrides = poserPos,
                    collisionPlane = o.collisionPlane,
                    avatarWorldPos = pos,
                    avatarWorldRot = rot,
                    indexedJointPosOverrides = existing.indexedJointPosOverrides,
                    useWorkspaceAnim = useWorkspaceAnim,
                    pelvisOffsetZ = existing.pelvisOffsetZ,
                )
                existing.poseRevision++
                existing.lastSkinNanos = nowNanos
            }
        }
    }

    private fun stepAnimationsInto(
        player: AnimationPlayer,
        animSequences: List<Pair<UUID, Int>>,
        nowSec: Float,
        workspace: AvatarPoseWorkspace,
    ) {
        if (animFetcher == null) return
        player.syncActiveSequenced(animSequences, nowSec)
        if (!player.hasTracks()) return
        val _ = player.evaluateInto(nowSec, workspace, resolveAnim)
    }

    /**
     * Step [solver] for `mChest` and `mPelvis` world transforms derived from [avatarWorldPos],
     * [avatarWorldRot], and [pose] using inline primitive math (zero per-frame heap allocations).
     */
    private fun stepAvatarPhysicsInto(
        solver: AvatarPhysicsSolver,
        profile: AvatarPhysicsProfile,
        dt: Float,
        effectiveDetail: Float,
        avatarWorldPos: Vec3,
        avatarWorldRot: Quat,
        pose: AvatarPose,
        workspace: AvatarPoseWorkspace,
    ) {
        val rx = avatarWorldRot.x
        val ry = avatarWorldRot.y
        val rz = avatarWorldRot.z
        val rw = avatarWorldRot.w

        // Transform mChest local position & rotation to world space: p_world = avatarPos + rot * p_local.
        val clx = pose.jointPosX(AvatarRig.IDX_CHEST)
        val cly = pose.jointPosY(AvatarRig.IDX_CHEST)
        val clz = pose.jointPosZ(AvatarRig.IDX_CHEST)
        val ctx = 2f * (ry * clz - rz * cly)
        val cty = 2f * (rz * clx - rx * clz)
        val ctz = 2f * (rx * cly - ry * clx)
        val chestPosX = avatarWorldPos.x + clx + rw * ctx + (ry * ctz - rz * cty)
        val chestPosY = avatarWorldPos.y + cly + rw * cty + (rz * ctx - rx * ctz)
        val chestPosZ = avatarWorldPos.z + clz + rw * ctz + (rx * cty - ry * ctx)

        val qcx = pose.jointRotX(AvatarRig.IDX_CHEST)
        val qcy = pose.jointRotY(AvatarRig.IDX_CHEST)
        val qcz = pose.jointRotZ(AvatarRig.IDX_CHEST)
        val qcw = pose.jointRotW(AvatarRig.IDX_CHEST)
        val chestRotX = rw * qcx + rx * qcw + ry * qcz - rz * qcy
        val chestRotY = rw * qcy - rx * qcz + ry * qcw + rz * qcx
        val chestRotZ = rw * qcz + rx * qcy - ry * qcx + rz * qcw
        val chestRotW = rw * qcw - rx * qcx - ry * qcy - rz * qcz

        // Transform mPelvis local position & rotation to world space.
        val plx = pose.jointPosX(AvatarRig.IDX_PELVIS)
        val ply = pose.jointPosY(AvatarRig.IDX_PELVIS)
        val plz = pose.jointPosZ(AvatarRig.IDX_PELVIS)
        val ptx = 2f * (ry * plz - rz * ply)
        val pty = 2f * (rz * plx - rx * plz)
        val ptz = 2f * (rx * ply - ry * plx)
        val pelvisPosX = avatarWorldPos.x + plx + rw * ptx + (ry * ptz - rz * pty)
        val pelvisPosY = avatarWorldPos.y + ply + rw * pty + (rz * ptx - rx * ptz)
        val pelvisPosZ = avatarWorldPos.z + plz + rw * ptz + (rx * pty - ry * ptx)

        val qpx = pose.jointRotX(AvatarRig.IDX_PELVIS)
        val qpy = pose.jointRotY(AvatarRig.IDX_PELVIS)
        val qpz = pose.jointRotZ(AvatarRig.IDX_PELVIS)
        val qpw = pose.jointRotW(AvatarRig.IDX_PELVIS)
        val pelvisRotX = rw * qpx + rx * qpw + ry * qpz - rz * qpy
        val pelvisRotY = rw * qpy - rx * qpz + ry * qpw + rz * qpx
        val pelvisRotZ = rw * qpz + rx * qpy - ry * qpx + rz * qpw
        val pelvisRotW = rw * qpw - rx * qpx - ry * qpy - rz * qpz

        val _ = solver.stepInto(
            profile = profile,
            dtSeconds = dt,
            effectiveDetail = effectiveDetail,
            chestPosX = chestPosX,
            chestPosY = chestPosY,
            chestPosZ = chestPosZ,
            chestRotX = chestRotX,
            chestRotY = chestRotY,
            chestRotZ = chestRotZ,
            chestRotW = chestRotW,
            pelvisPosX = pelvisPosX,
            pelvisPosY = pelvisPosY,
            pelvisPosZ = pelvisPosZ,
            pelvisRotX = pelvisRotX,
            pelvisRotY = pelvisRotY,
            pelvisRotZ = pelvisRotZ,
            pelvisRotW = pelvisRotW,
            workspace = workspace,
        )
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

    fun isClassicSlotHidden(avatarLocalId: Long, bakedSlot: Int): Boolean {
        val st = states[avatarLocalId] ?: return false
        if (st.jellyDolled) return false
        return st.hiddenClassicSlots.contains(bakedSlot)
    }

    /**
     * Recompute BoM hidden classic body slots against the currently drawn attachments using
     * [SceneStore]'s indexed per-avatar attachment buckets ($O(\text{avatars} + \text{attachments})$).
     */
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
    ): Set<Long> {
        val changed = HashSet<Long>()
        val structuralVer = scene.structuralVersion
        val hasPbr = baseColorResolver != null || pbrResolver != null
        val effectiveMatVer = if (!hasPbr) NO_PBR_VERSION else materialVersion
        val hasOverrides: ((SimObject) -> Boolean)? = if (baseColorResolver != null) {
            { obj -> !scene.overridesFor(obj.localId).isNullOrEmpty() }
        } else {
            null
        }
        for ((avatarLocalId, st) in states) {
            val next = AvatarAppearanceResolver.hiddenClassicSlots(
                attachments = scene.bodyAttachmentsOf(avatarLocalId),
                readyAttachmentIds = readyAttachmentIds,
                pbrResolver = pbrResolver,
                baseColorResolver = baseColorResolver,
                hasPbrOverrides = hasOverrides,
                faceCountLookup = faceCountLookup,
                pbrFaceVisibleResolver = pbrFaceVisibleResolver,
                isRiggedLookup = isRiggedLookup,
            )
            st.cachedBomStructuralVersion = structuralVer
            st.cachedReadyAttachmentsVersion = readyAttachmentsVersion
            st.cachedMaterialVersion = effectiveMatVer
            if (next != st.hiddenClassicSlots) {
                st.hiddenClassicSlots = next
                changed += avatarLocalId
            }
        }
        return changed
    }

    /**
     * Recompute BoM hidden classic body slots against the currently drawn attachments and
     * return the localIds of avatars whose hidden-slot mask changed.
     */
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
    ): Set<Long> {
        val bodyAttachments = HashMap<Long, ArrayList<SimObject>>()
        for (o in all) {
            if (o.isAvatar) continue
            val attachRoot = scene.attachmentRoot(o) ?: continue
            if (AttachmentPoint.isHud(attachRoot.attachmentPoint)) continue
            val avatar = scene.get(attachRoot.parentId) ?: continue
            if (!avatar.isAvatar) continue
            bodyAttachments.getOrPut(avatar.localId) { ArrayList() }.add(o)
        }
        val changed = HashSet<Long>()
        val structuralVer = scene.structuralVersion
        val hasPbr = baseColorResolver != null || pbrResolver != null
        val effectiveMatVer = if (!hasPbr) NO_PBR_VERSION else materialVersion
        val hasOverrides: ((SimObject) -> Boolean)? = if (baseColorResolver != null) {
            { obj -> !scene.overridesFor(obj.localId).isNullOrEmpty() }
        } else {
            null
        }
        for ((avatarLocalId, st) in states) {
            val next = AvatarAppearanceResolver.hiddenClassicSlots(
                attachments = bodyAttachments[avatarLocalId].orEmpty(),
                readyAttachmentIds = readyAttachmentIds,
                pbrResolver = pbrResolver,
                baseColorResolver = baseColorResolver,
                hasPbrOverrides = hasOverrides,
                faceCountLookup = faceCountLookup,
                pbrFaceVisibleResolver = pbrFaceVisibleResolver,
                isRiggedLookup = isRiggedLookup,
            )
            st.cachedBomStructuralVersion = structuralVer
            st.cachedReadyAttachmentsVersion = readyAttachmentsVersion
            st.cachedMaterialVersion = effectiveMatVer
            if (next != st.hiddenClassicSlots) {
                st.hiddenClassicSlots = next
                changed += avatarLocalId
            }
        }
        return changed
    }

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
    ): Triple<Vec3, Quat, Vec3>? {
        if (isRigged && !isAnimesh) return Triple(avatarWorldPos, avatarWorldRot, UNIT_SCALE)
        val pose = states[avatar.localId]?.pose ?: AvatarRig.computePose(avatar.scale.z)
        val (bonePos, boneRot) = pose.attachmentTransform(attachRoot.attachmentPoint)
        val (relPos, relRot) = if (isAnimesh || member.localId == attachRoot.localId) {
            scene.interpolatedRelativeTransform(attachRoot, attachRoot, nowNanos)
                ?: (attachRoot.position to attachRoot.rotation)
        } else {
            scene.interpolatedRelativeTransform(member, attachRoot, nowNanos) ?: return null
        }
        val finalLocalPos = bonePos + boneRot.rotate(relPos)
        val finalLocalRot = boneRot * relRot
        val worldPos = avatarWorldPos + avatarWorldRot.rotate(finalLocalPos)
        val worldRot = avatarWorldRot * finalLocalRot
        val scale = if (isAnimesh) {
            UNIT_SCALE
        } else {
            Vec3(abs(member.scale.x), abs(member.scale.y), abs(member.scale.z))
        }
        return Triple(worldPos, worldRot, scale)
    }

    /**
     * Allocation-free variant of [attachmentWorldTransform] writing the result into [out].
     * Returns `false` without mutating [out]'s output fields if [member]'s linkset parent chain
     * does not reach [attachRoot] within 8 hops.
     */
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
    ): Boolean {
        if (isRigged && !isAnimesh) {
            out.px = avatarWorldPos.x
            out.py = avatarWorldPos.y
            out.pz = avatarWorldPos.z
            out.qx = avatarWorldRot.x
            out.qy = avatarWorldRot.y
            out.qz = avatarWorldRot.z
            out.qw = avatarWorldRot.w
            out.sx = 1f
            out.sy = 1f
            out.sz = 1f
            return true
        }
        val pose = states[avatar.localId]?.pose ?: AvatarRig.computePose(avatar.scale.z)
        val bone = out.boneScratch
        pose.attachmentTransformInto(attachRoot.attachmentPoint, bone)
        val bonePx = bone[0]
        val bonePy = bone[1]
        val bonePz = bone[2]
        val boneQx = bone[3]
        val boneQy = bone[4]
        val boneQz = bone[5]
        val boneQw = bone[6]

        val rel = out.relScratch
        val ok = if (isAnimesh || member.localId == attachRoot.localId) {
            scene.interpolatedRelativeTransformInto(attachRoot, attachRoot, rel, 0, nowNanos)
        } else {
            scene.interpolatedRelativeTransformInto(member, attachRoot, rel, 0, nowNanos)
        }
        if (!ok) return false
        val relPx = rel[0]
        val relPy = rel[1]
        val relPz = rel[2]
        val relQx = rel[3]
        val relQy = rel[4]
        val relQz = rel[5]
        val relQw = rel[6]

        val btx = 2f * (boneQy * relPz - boneQz * relPy)
        val bty = 2f * (boneQz * relPx - boneQx * relPz)
        val btz = 2f * (boneQx * relPy - boneQy * relPx)
        val localPx = bonePx + relPx + boneQw * btx + (boneQy * btz - boneQz * bty)
        val localPy = bonePy + relPy + boneQw * bty + (boneQz * btx - boneQx * btz)
        val localPz = bonePz + relPz + boneQw * btz + (boneQx * bty - boneQy * btx)

        val localQx = boneQw * relQx + boneQx * relQw + boneQy * relQz - boneQz * relQy
        val localQy = boneQw * relQy - boneQx * relQz + boneQy * relQw + boneQz * relQx
        val localQz = boneQw * relQz + boneQx * relQy - boneQy * relQx + boneQz * relQw
        val localQw = boneQw * relQw - boneQx * relQx - boneQy * relQy - boneQz * relQz

        val aqx = avatarWorldRot.x
        val aqy = avatarWorldRot.y
        val aqz = avatarWorldRot.z
        val aqw = avatarWorldRot.w
        val atx = 2f * (aqy * localPz - aqz * localPy)
        val aty = 2f * (aqz * localPx - aqx * localPz)
        val atz = 2f * (aqx * localPy - aqy * localPx)
        out.px = avatarWorldPos.x + localPx + aqw * atx + (aqy * atz - aqz * aty)
        out.py = avatarWorldPos.y + localPy + aqw * aty + (aqz * atx - aqx * atz)
        out.pz = avatarWorldPos.z + localPz + aqw * atz + (aqx * aty - aqy * atx)

        out.qx = aqw * localQx + aqx * localQw + aqy * localQz - aqz * localQy
        out.qy = aqw * localQy - aqx * localQz + aqy * localQw + aqz * localQx
        out.qz = aqw * localQz + aqx * localQy - aqy * localQx + aqz * localQw
        out.qw = aqw * localQw - aqx * localQx - aqy * localQy - aqz * localQz

        if (isAnimesh) {
            out.sx = 1f
            out.sy = 1f
            out.sz = 1f
        } else {
            out.sx = abs(member.scale.x)
            out.sy = abs(member.scale.y)
            out.sz = abs(member.scale.z)
        }
        return true
    }

    private fun resolveSeatedMotion(
        avatar: SimObject,
        raw: AvatarMotionPose,
        activeAnimIds: List<UUID>,
    ): AvatarMotionPose {
        if (avatar.parentId == 0L) return raw
        return when (raw) {
            AvatarMotionPose.SIT -> {
                if (AvatarAnimations.classifyBuiltInOrNull(activeAnimIds, 0f) == AvatarMotionPose.SIT) {
                    AvatarMotionPose.SIT
                } else {
                    val hasCustomAnim = activeAnimIds.any {
                        (it.mostSignificantBits != 0L || it.leastSignificantBits != 0L) && !BundledAnims.contains(it)
                    }
                    if (hasCustomAnim) AvatarMotionPose.STAND else AvatarMotionPose.SIT
                }
            }

            AvatarMotionPose.STAND, AvatarMotionPose.WALK, AvatarMotionPose.RUN -> {
                val hasCustomAnim = activeAnimIds.any {
                    (it.mostSignificantBits != 0L || it.leastSignificantBits != 0L) && !BundledAnims.contains(it)
                }
                if (hasCustomAnim) AvatarMotionPose.STAND else AvatarMotionPose.SIT
            }

            else -> raw
        }
    }

    /**
     * Resolve effective bone rotation and position overrides with strict precedence:
     * 1. Active Poser Studio edits ([avatarPoserOverrides] / [avatarPoserPositionOverrides], plus
     *    legacy [selfPoserOverrides] / [selfPoserPositionOverrides] on self) win per bone.
     * 2. Live camera facial tracking ([selfLiveFaceOverrides]) takes priority over voice lip-sync on self.
     * 3. Voice lip-sync ([voiceOverride]) drives self when camera tracking is idle/paused, and drives
     *    nearby visible in-range speakers directly on any bone not overridden by Poser Studio.
     */
    private fun resolveEffectiveBoneOverrides(
        avatarId: UUID?,
        isSelf: Boolean,
        voiceOverride: LiveFacialOverride?,
    ): Pair<Map<String, Quat>, Map<String, Vec3>> {
        // Self's legacy pose stream is authoritative (timeline, mocap and capture).
        // A mirrored per-avatar entry must never resurrect an old self bone.
        val poserRot = if (isSelf) selfPoserOverrides else avatarId?.let { avatarPoserOverrides[it] }.orEmpty()
        val poserPos = if (isSelf) selfPoserPositionOverrides else avatarId?.let { avatarPoserPositionOverrides[it] }.orEmpty()
        val activeLiveLayer = if (isSelf) {
            val liveFace = selfLiveFaceOverrides
            if (!liveFace.isEmpty) liveFace else (voiceOverride ?: LiveFacialOverride.EMPTY)
        } else {
            voiceOverride ?: LiveFacialOverride.EMPTY
        }
        if (activeLiveLayer.isEmpty) {
            return if (poserRot.isEmpty() && poserPos.isEmpty()) {
                EMPTY_ROT_OVERRIDES to EMPTY_POS_OVERRIDES
            } else {
                poserRot to poserPos
            }
        }
        if (poserRot.isEmpty() && poserPos.isEmpty()) {
            return activeLiveLayer.rotations to activeLiveLayer.positions
        }
        val mergedRot = if (activeLiveLayer.rotations.isEmpty()) {
            poserRot
        } else if (poserRot.isEmpty()) {
            activeLiveLayer.rotations
        } else {
            HashMap<String, Quat>(activeLiveLayer.rotations.size + poserRot.size).apply {
                putAll(activeLiveLayer.rotations)
                putAll(poserRot)
            }
        }
        val mergedPos = if (activeLiveLayer.positions.isEmpty()) {
            poserPos
        } else if (poserPos.isEmpty()) {
            activeLiveLayer.positions
        } else {
            HashMap<String, Vec3>(activeLiveLayer.positions.size + poserPos.size).apply {
                putAll(activeLiveLayer.positions)
                putAll(poserPos)
            }
        }
        return mergedRot to mergedPos
    }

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

    private fun hasAnyMeshAttachment(attachments: List<SimObject>): Boolean {
        for (i in attachments.indices) {
            if (attachments[i].sculpt?.kind == SculptKind.MESH) return true
        }
        return false
    }

    private fun distanceSquared(pos: Vec3, cameraPos: Vec3?): Float {
        if (cameraPos == null) return 0f
        val cx = pos.x - cameraPos.x
        val cy = pos.y - cameraPos.y
        val cz = pos.z - cameraPos.z
        return cx * cx + cy * cy + cz * cz
    }

    private fun resolveSkinCadenceNs(
        baseCadenceNs: Long,
        isSelf: Boolean,
        isJellyDolled: Boolean,
        camDistSq: Float,
        batterySaverEnabled: Boolean,
        governorTier: AdaptiveFrameGovernor.BudgetTier,
    ): Long {
        if (isSelf) return baseCadenceNs
        val tierMultiplier = nonSelfCadenceMultiplier(batterySaverEnabled, governorTier)
        return when {
            isJellyDolled -> JELLYDOLL_SKIN_INTERVAL_NS * tierMultiplier
            camDistSq > FAR_CADENCE_DISTANCE_SQ -> baseCadenceNs * 3L * tierMultiplier
            camDistSq > MID_CADENCE_DISTANCE_SQ -> baseCadenceNs * 2L * tierMultiplier
            else -> baseCadenceNs * tierMultiplier
        }
    }

    private fun nonSelfCadenceMultiplier(
        batterySaverEnabled: Boolean,
        governorTier: AdaptiveFrameGovernor.BudgetTier,
    ): Long = when {
        batterySaverEnabled || governorTier == AdaptiveFrameGovernor.BudgetTier.CONSERVE -> 3L
        governorTier == AdaptiveFrameGovernor.BudgetTier.BALANCED -> 2L
        else -> 1L
    }

    companion object {
        private val EMPTY_ROT_OVERRIDES: Map<String, Quat> = emptyMap()
        private val EMPTY_POS_OVERRIDES: Map<String, Vec3> = emptyMap()

        /** Invalid sentinel for cached attachment transform signatures on drawn objects. */
        const val INVALID_ATTACHMENT_TRANSFORM_SIGNATURE: Long = Long.MIN_VALUE

        private const val FNV_OFFSET_BASIS = -3750763034362895579L
        private const val FNV_PRIME = 1099511628211L

        private fun mixInt(h: Long, v: Int): Long = (h xor (v.toLong() and 0xffffffffL)) * FNV_PRIME

        private fun mixLong(h: Long, v: Long): Long = (h xor v) * FNV_PRIME

        private fun mixFloat(h: Long, v: Float): Long = mixInt(h, if (v == 0f) 0 else v.toBits())

        private fun mixVec3(h: Long, v: Vec3): Long = mixFloat(mixFloat(mixFloat(h, v.x), v.y), v.z)

        private fun mixQuat(h: Long, q: Quat): Long = mixFloat(mixFloat(mixFloat(mixFloat(h, q.x), q.y), q.z), q.w)

        /**
         * Compute a 64-bit input signature for [attachmentWorldTransformInto] covering the owner
         * avatar's interpolated world transform, [ownerPoseRevision], [attachRoot.attachmentPoint],
         * attachment local transform, and (for linkset child prims) all ancestor transforms up to
         * [attachRoot]. Returns [INVALID_ATTACHMENT_TRANSFORM_SIGNATURE] when a child prim's parent
         * chain is broken or exceeds 8 hops.
         */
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
        ): Long {
            var h = FNV_OFFSET_BASIS
            h = mixInt(h, (if (isRigged) 1 else 0) or (if (isAnimesh) 2 else 0))
            h = mixVec3(h, avatarWorldPos)
            h = mixQuat(h, avatarWorldRot)
            if (isRigged && !isAnimesh) {
                h = h xor (h ushr 33)
                return if (h == INVALID_ATTACHMENT_TRANSFORM_SIGNATURE) {
                    INVALID_ATTACHMENT_TRANSFORM_SIGNATURE + 1L
                } else {
                    h
                }
            }
            h = mixLong(h, ownerPoseRevision)
            if (ownerPoseRevision < 0L) {
                h = mixFloat(h, avatar.scale.z)
            }
            h = mixLong(h, attachRoot.localId)
            h = mixInt(h, attachRoot.attachmentPoint)
            var hasActiveKinematics = false
            if (isAnimesh || member.localId == attachRoot.localId) {
                h = mixVec3(h, attachRoot.position)
                h = mixQuat(h, attachRoot.rotation)
                h = mixVec3(h, attachRoot.angularVelocity)
                if (scene.hasActiveRelativeKinematics(attachRoot, attachRoot)) {
                    h = mixLong(h, attachRoot.motionTimestampNanos)
                    hasActiveKinematics = true
                }
            } else {
                var cur = member
                var depth = 0
                while (true) {
                    h = mixLong(h, cur.localId)
                    h = mixVec3(h, cur.position)
                    h = mixQuat(h, cur.rotation)
                    h = mixVec3(h, cur.angularVelocity)
                    if (scene.hasActiveRelativeKinematics(cur, cur)) {
                        h = mixLong(h, cur.motionTimestampNanos)
                        hasActiveKinematics = true
                    }
                    if (cur.localId == attachRoot.localId) break
                    val p = scene.get(cur.parentId) ?: return INVALID_ATTACHMENT_TRANSFORM_SIGNATURE
                    cur = p
                    if (++depth > 8) return INVALID_ATTACHMENT_TRANSFORM_SIGNATURE
                }
            }
            if (hasActiveKinematics) {
                h = mixLong(h, nowNanos)
            }
            if (!isAnimesh) {
                h = mixVec3(h, member.scale)
            }
            h = h xor (h ushr 33)
            return if (h == INVALID_ATTACHMENT_TRANSFORM_SIGNATURE) {
                INVALID_ATTACHMENT_TRANSFORM_SIGNATURE + 1L
            } else {
                h
            }
        }

        /**
         * Build a [RiggedSkinCandidate] for [localId] using [scene.get] to resolve its attachment point
         * and `fullId`, falling back to `Int.MAX_VALUE` / `localId` when either is unavailable.
         */
        fun createRiggedSkinCandidate(
            scene: SceneStore,
            localId: Long,
            skin: LlMesh.MeshSkin,
        ): RiggedSkinCandidate {
            val obj = scene.get(localId)
            val resolvedAttachmentPoint = obj?.let {
                it.attachmentPoint.takeIf { pt -> pt > 0 }
                    ?: scene.attachmentRoot(it)?.attachmentPoint?.takeIf { pt -> pt > 0 }
            } ?: Int.MAX_VALUE
            return RiggedSkinCandidate(
                localId = localId,
                attachmentPoint = resolvedAttachmentPoint,
                fullId = obj?.fullId,
                skin = skin,
            )
        }

        /**
         * Deterministically sort each owner's [RiggedSkinCandidate] list by `(attachmentPoint, fullId ?: localId)`
         * and project to `List<LlMesh.MeshSkin>` for [updateJointOverrides].
         */
        fun sortRiggedSkins(
            grouped: Map<Long, List<RiggedSkinCandidate>>,
        ): Map<Long, List<LlMesh.MeshSkin>> {
            if (grouped.isEmpty()) return emptyMap()
            val out = HashMap<Long, List<LlMesh.MeshSkin>>(grouped.size)
            for ((ownerId, candidates) in grouped) {
                out[ownerId] = if (candidates.size <= 1) {
                    candidates.map { it.skin }
                } else {
                    candidates.sorted().map { it.skin }
                }
            }
            return out
        }

        private val UNIT_SCALE = Vec3(1f, 1f, 1f)
        private val EMPTY_BYTES = ByteArray(0)
        private val DEFAULT_TRIANGLE_LOOKUP: (SimObject) -> Int = AvatarComplexity::defaultTriangleEstimate
        private const val UNVERSIONED = -1L
        private const val NO_READY_FILTER_VERSION = -2L
        private const val NO_PBR_VERSION = -3L
        private const val NO_MESH_TRIANGLE_VERSION = -4L
        private const val NO_MESH_FACE_COUNT_VERSION = -5L
        private const val SELF_ACTIVE_SKIN_INTERVAL_NS = 16_000_000L
        private const val SELF_BATTERY_SAVER_SKIN_INTERVAL_NS = 33_000_000L
        private const val ACTIVE_SKIN_INTERVAL_NS = 33_000_000L
        private const val IDLE_SKIN_INTERVAL_NS = 100_000_000L
        private const val JELLYDOLL_SKIN_INTERVAL_NS = 250_000_000L
        const val NEARBY_COMPLEXITY_PUBLISH_INTERVAL_NANOS = 250_000_000L
        private const val MID_CADENCE_DISTANCE_SQ = 16f * 16f
        private const val FAR_CADENCE_DISTANCE_SQ = 32f * 32f
        private const val DEFAULT_MAX_SKIN_DISTANCE_METERS = 96f
        const val DEFAULT_MAX_PHYSICS_DISTANCE_METERS = 24f

        /**
         * Resolve effective avatar physics detail (`0..1`) accounting for user setting,
         * battery saver / thermal governor tier, and remote avatar distance LOD.
         */
        fun resolveEffectiveAvatarPhysicsDetail(
            baseDetail: Float,
            isSelf: Boolean,
            batterySaverEnabled: Boolean,
            governorTier: AdaptiveFrameGovernor.BudgetTier,
            camDistSq: Float,
            hasCamera: Boolean,
        ): Float {
            val clampedBase = RenderSettingBounds.clampAvatarPhysicsDetail(baseDetail)
            if (clampedBase <= 0f) return 0f

            val thermalScale = when {
                batterySaverEnabled || governorTier == AdaptiveFrameGovernor.BudgetTier.CONSERVE -> {
                    if (isSelf) 0.5f else 0f
                }

                governorTier == AdaptiveFrameGovernor.BudgetTier.BALANCED -> {
                    if (isSelf) 0.85f else 0.75f
                }

                else -> 1f
            }
            if (thermalScale <= 0f) return 0f

            var detail = clampedBase * thermalScale
            if (!isSelf && hasCamera) {
                val maxDist = DEFAULT_MAX_PHYSICS_DISTANCE_METERS * (0.5f + 0.5f * clampedBase)
                val maxDistSq = maxDist * maxDist
                if (camDistSq >= maxDistSq) return 0f
                val fadeStart = maxDist * 0.5f
                if (camDistSq > fadeStart * fadeStart) {
                    val dist = sqrt(camDistSq)
                    val falloff = ((maxDist - dist) / (maxDist - fadeStart)).coerceIn(0f, 1f)
                    detail *= falloff
                }
            }
            return detail.coerceIn(0f, 1f)
        }

        /** Distance hysteresis (meters) preventing boundary oscillation for crowd-capped avatars & world Animesh. */
        const val CROWD_HYSTERESIS_METERS: Float = 2.0f

        private const val CROWD_PRIORITY_ALWAYS_RENDER: Int = 0
        private const val CROWD_PRIORITY_FRIEND: Int = 1
        private const val CROWD_PRIORITY_STANDARD: Int = 2

        private val CROWD_RANK_COMPARATOR: Comparator<CrowdRankEntry> =
            compareBy<CrowdRankEntry> { it.priorityTier }
                .thenBy { it.effectiveDistanceMeters }
                .thenBy { it.localId }

        /**
         * Computes a conservative local bounding sphere radius around the origin from a posed AABB
         * `[cx, cy, cz, hx, hy, hz]` as `sqrt(cx*cx + cy*cy + cz*cz) + sqrt(hx*hx + hy*hy + hz*hz)`.
         * Returns `0f` when any input or computed radius is non-finite or non-positive.
         */
        fun conservativeBoundingSphereRadius(
            cx: Float,
            cy: Float,
            cz: Float,
            hx: Float,
            hy: Float,
            hz: Float,
        ): Float {
            if (!cx.isFinite() || !cy.isFinite() || !cz.isFinite() ||
                !hx.isFinite() || !hy.isFinite() || !hz.isFinite()
            ) {
                return 0f
            }
            val centerDist = sqrt(cx * cx + cy * cy + cz * cz)
            val halfDiag = sqrt(hx * hx + hy * hy + hz * hz)
            val radius = centerDist + halfDiag
            return if (radius.isFinite() && radius > 0f) radius else 0f
        }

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
