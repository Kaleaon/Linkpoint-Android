package app.linkpoint.viewer.world.shared

import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.*
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.HeightmapSnapshot
import app.linkpoint.viewer.world.WorldRenderOptimization
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Unified 2-pass visibility culler and streaming-priority sorter shared by Filament and OpenGL ES.
 *
 * - Pass 1 evaluates avatars against draw distance, frustum bounds (beyond an 8 m near-camera guard),
 *   and [RenderDebugFilter], recording culled avatar IDs so their attachments are skipped cheaply.
 * - Pass 2 evaluates non-HUD body attachments (skipping JellyDolled or culled owners) and world
 *   prims/meshes/sculpts (excluding water-hidden prims), then sorts by [WorldRenderOptimization.avatarStreamingPriorityTier]
 *   followed by ascending distance squared.
 */
object SharedSceneCuller {
    const val NEAR_GUARD_DIST_SQ = 64f // 8 m near-camera frustum guard
    const val AVATAR_FRUSTUM_RADIUS = 2.5f

    /** Re-entry hysteresis multiplier (15%): cull below `minPx`, re-enter only above `minPx * 1.15f`. */
    const val SIZE_CULL_HYSTERESIS_FACTOR = 1.15f

    const val DEFAULT_FOV_Y_DEGREES = 60f

    /**
     * Default per-frame cap on off-frustum secondary reflection candidates (water, planar mirror,
     * and local probe) so reflection-only geometry stays bounded without displacing main-camera
     * objects from `maxDrawnObjects`.
     */
    const val DEFAULT_MAX_SECONDARY_REFLECTION_OBJECTS: Int = 128

    internal fun worldObjectRadius(o: SimObject): Float = (0.5f * o.scale.length()).coerceAtLeast(1f)

    internal fun rawBoundingRadius(o: SimObject): Float = 0.5f * o.scale.length()

    internal fun attachmentSizeCullRadius(o: SimObject, attachRoot: SimObject): Float = maxOf(rawBoundingRadius(o), rawBoundingRadius(attachRoot))

    internal fun isSizeCullExemptAttachment(o: SimObject, attachRoot: SimObject, scene: SceneStore): Boolean = o.sculpt?.kind == SculptKind.MESH ||
        attachRoot.sculpt?.kind == SculptKind.MESH ||
        o.isAnimesh ||
        attachRoot.isAnimesh ||
        scene.animeshRoot(o) != null

    internal fun isSizeCullExemptFunctional(o: SimObject): Boolean = o.isLight ||
        o.isReflectionProbe ||
        o.particles != null ||
        (o.sound != null && !o.sound!!.stopped) ||
        o.hasVisibleHoverText ||
        (o.clickAction != ClickAction.TOUCH && o.clickAction != ClickAction.DISABLED && o.clickAction != ClickAction.IGNORE)

    private fun resolveMouselookSelfReflectionMask(
        px: Float,
        py: Float,
        pz: Float,
        reflectionCuller: FrustumCuller?,
        localProbeVolume: LocalProbeCullingVolume?,
        planarMirrorCuller: FrustumCuller?,
        retainMouselookSelfForReflections: Boolean,
    ): Int {
        var mask = 0
        if (reflectionCuller != null && reflectionCuller.intersectsSphere(px, py, pz, AVATAR_FRUSTUM_RADIUS)) {
            mask = mask or SceneDrawCandidate.PASS_WATER_REFLECTION
        }
        if (localProbeVolume != null && localProbeVolume.intersectsSphere(px, py, pz, AVATAR_FRUSTUM_RADIUS)) {
            mask = mask or SceneDrawCandidate.PASS_LOCAL_PROBE
        }
        if (planarMirrorCuller != null && planarMirrorCuller.intersectsSphere(px, py, pz, AVATAR_FRUSTUM_RADIUS)) {
            mask = mask or SceneDrawCandidate.PASS_PLANAR_MIRROR
        }
        if (mask == 0 && retainMouselookSelfForReflections) mask = SceneDrawCandidate.PASS_SECONDARY_MASK
        return mask
    }

    private fun canRetainMouselookSelfAvatarForReflection(filter: RenderDebugFilter, localId: Long): Boolean = filter.shouldDrawObjectForReflection(
        localId = localId,
        isAvatar = true,
        isSelfAvatar = true,
        isAttachment = false,
        isSelfAttachment = false,
        isMesh = false,
        isSculpt = false,
        isPrim = false,
    )

    private fun canRetainMouselookSelfAttachmentForReflection(
        filter: RenderDebugFilter,
        localId: Long,
        isMesh: Boolean,
        isSculpt: Boolean,
        isPrim: Boolean,
        isNonMirrorProbe: Boolean,
        attachmentPoint: Int,
    ): Boolean = filter.shouldDrawObjectForReflection(
        localId = localId,
        isAvatar = false,
        isSelfAvatar = false,
        isAttachment = true,
        isSelfAttachment = true,
        isMesh = isMesh,
        isSculpt = isSculpt,
        isPrim = isPrim,
        isReflectionProbe = isNonMirrorProbe,
        attachmentPoint = attachmentPoint,
    )

    /**
     * Collects the [SimObject.localId] of every attachment linkset root in [bodyAttachments]
     * containing at least one head-rigged mesh prim so head-only mouselook hides the entire
     * linkset (including unrigged sibling prims and unrigged roots).
     *
     * Returns [emptySet] without allocating when [isMouselook] is false or no prim matches.
     */
    internal fun headRiggedAttachmentRootIds(
        bodyAttachments: List<SimObject>,
        scene: SceneStore,
        isMouselook: Boolean,
        isHeadRiggedMesh: (UUID) -> Boolean,
    ): Set<Long> = MouselookSelfVisibilitySnapshot.headRiggedAttachmentRootIds(
        bodyAttachments = bodyAttachments,
        scene = scene,
        isMouselook = isMouselook,
        isHeadRiggedMesh = isHeadRiggedMesh,
    )

    private val CANDIDATE_COMPARATOR: Comparator<SceneDrawCandidate> = Comparator { a, b ->
        val tierCmp = a.priorityTier.compareTo(b.priorityTier)
        if (tierCmp != 0) tierCmp else java.lang.Float.compare(a.distSq, b.distSq)
    }

    /**
     * Caller-owned reusable scratch buffers for [collectCandidates] to avoid per-pass
     * intermediate collection, position-buffer, and size-cull parameter allocations.
     *
     * Each [Scratch] instance must be owned by a single thread (e.g. one on the render thread
     * and a separate one on [BackgroundFramePrepWorker]'s single-threaded executor) and never
     * shared concurrently across threads.
     */
    class Scratch {
        internal val pos = FloatArray(3)
        internal val cullPos = FloatArray(3)
        internal val visibleWorld = ArrayList<SimObject>(512)
        internal val visibleReflectionWorld = ArrayList<SimObject>(128)
        internal val mainWorldIds = HashSet<Long>(512)
        internal val reflectionOnlyAvatarMasks = HashMap<Long, Int>(8)
        internal val reflectionOnlyAvatarIds: Set<Long>
            get() = reflectionOnlyAvatarMasks.keys
        internal val secondaryCandidateIndex = HashMap<Long, Int>(128)

        // Reusable zero-per-frame-allocation software Hi-Z occlusion buffers (lazily sized on first use).
        internal var hizPyramid: FloatArray = FloatArray(0)
        internal var occluderBoxes: FloatArray = FloatArray(0)
        internal var occluderScores: FloatArray = FloatArray(0)
        internal var occluderCandidateIndices: IntArray = IntArray(0)
        internal var occluderMeshProxies: Array<MeshOccluderProxyBox?> = emptyArray()
        internal var testBoxes: FloatArray = FloatArray(0)
        internal var testResults: ByteArray = ByteArray(0)
        internal var testCandidateIndices: IntArray = IntArray(0)
        internal var occludedCandidateFlags: BooleanArray = BooleanArray(0)
        internal val occlusionHysteresis: OcclusionHysteresisTracker = OcclusionHysteresisTracker()

        // Reusable zero-per-frame-allocation buffers for per-avatar attachment ranking & capping.
        internal var attCandidateIndices: IntArray = IntArray(0)
        internal var attOwnerIds: LongArray = LongArray(0)
        internal var attRootIds: LongArray = LongArray(0)
        internal var attRiggedFlags: BooleanArray = BooleanArray(0)
        internal var attRadii: FloatArray = FloatArray(0)
        internal var attGroupIds: IntArray = IntArray(0)
        internal var attGroupOwnerIds: LongArray = LongArray(0)
        internal var attGroupRootIds: LongArray = LongArray(0)
        internal var attGroupRiggedFlags: BooleanArray = BooleanArray(0)
        internal var attGroupRadii: FloatArray = FloatArray(0)
        internal var attGroupPrimStarts: IntArray = IntArray(0)
        internal var attGroupPrimEnds: IntArray = IntArray(0)
        internal var attGroupOrder: IntArray = IntArray(0)
        internal var attGroupKeepFlags: BooleanArray = BooleanArray(0)
        internal var attKeepFlags: BooleanArray = BooleanArray(0)

        internal fun ensureAttachmentRankBuffers(
            attachmentCount: Int,
            candidateCount: Int = 0,
        ) {
            if (attCandidateIndices.size < attachmentCount) {
                val nextSize = maxOf(attachmentCount, 64)
                attCandidateIndices = IntArray(nextSize)
                attOwnerIds = LongArray(nextSize)
                attRootIds = LongArray(nextSize)
                attRiggedFlags = BooleanArray(nextSize)
                attRadii = FloatArray(nextSize)
                attGroupIds = IntArray(nextSize)
                attGroupOwnerIds = LongArray(nextSize)
                attGroupRootIds = LongArray(nextSize)
                attGroupRiggedFlags = BooleanArray(nextSize)
                attGroupRadii = FloatArray(nextSize)
                attGroupPrimStarts = IntArray(nextSize)
                attGroupPrimEnds = IntArray(nextSize)
                attGroupOrder = IntArray(nextSize)
                attGroupKeepFlags = BooleanArray(nextSize)
            }
            if (candidateCount > 0 && attKeepFlags.size < candidateCount) {
                attKeepFlags = BooleanArray(maxOf(candidateCount, 256))
            }
        }

        internal fun ensureOcclusionBuffers(
            hizFloats: Int,
            maxOccluders: Int,
            candidateCount: Int,
        ) {
            if (hizPyramid.size < hizFloats) {
                hizPyramid = FloatArray(hizFloats)
            }
            val occBoxFloats = maxOccluders * KotlinSoftwareOcclusionRasterizer.BOX_STRIDE_FLOATS
            if (occluderBoxes.size < occBoxFloats) {
                occluderBoxes = FloatArray(occBoxFloats)
            }
            if (occluderScores.size < maxOccluders) {
                occluderScores = FloatArray(maxOccluders)
            }
            if (occluderCandidateIndices.size < maxOccluders) {
                occluderCandidateIndices = IntArray(maxOccluders)
            }
            if (occluderMeshProxies.size < maxOccluders) {
                occluderMeshProxies = arrayOfNulls(maxOccluders)
            }
            val testBoxFloats = candidateCount * KotlinSoftwareOcclusionRasterizer.BOX_STRIDE_FLOATS
            if (testBoxes.size < testBoxFloats) {
                testBoxes = FloatArray(maxOf(testBoxFloats, 256 * KotlinSoftwareOcclusionRasterizer.BOX_STRIDE_FLOATS))
            }
            if (testResults.size < candidateCount) {
                testResults = ByteArray(maxOf(candidateCount, 256))
            }
            if (testCandidateIndices.size < candidateCount) {
                testCandidateIndices = IntArray(maxOf(candidateCount, 256))
            }
            if (occludedCandidateFlags.size < candidateCount) {
                occludedCandidateFlags = BooleanArray(maxOf(candidateCount, 256))
            }
        }

        internal var sizeCullEnabled: Boolean = false
        internal var sizeCullTwoFocalPx: Float = 0f
        internal var sizeCullMinPxSq: Float = 0f
        internal var sizeCullReenterPxSq: Float = 0f

        internal fun configureSizeCull(
            minScreenSizePx: Float,
            viewportHeightPx: Int,
            fovYDegrees: Float,
        ) {
            if (!minScreenSizePx.isFinite() || minScreenSizePx <= 0f ||
                viewportHeightPx <= 0 ||
                !fovYDegrees.isFinite() || fovYDegrees <= 0f || fovYDegrees >= 180f
            ) {
                sizeCullEnabled = false
                sizeCullTwoFocalPx = 0f
                sizeCullMinPxSq = 0f
                sizeCullReenterPxSq = 0f
                return
            }
            val halfFovRad = Math.toRadians(fovYDegrees.toDouble()) * 0.5
            val tanHalf = tan(halfFovRad).toFloat()
            if (!tanHalf.isFinite() || tanHalf <= 1e-6f) {
                sizeCullEnabled = false
                sizeCullTwoFocalPx = 0f
                sizeCullMinPxSq = 0f
                sizeCullReenterPxSq = 0f
                return
            }
            // focalPx = H / (2 * tan(fovY / 2)), so 2 * focalPx = H / tan(fovY / 2).
            sizeCullTwoFocalPx = viewportHeightPx.toFloat() / tanHalf
            sizeCullMinPxSq = minScreenSizePx * minScreenSizePx
            val reenterPx = minScreenSizePx * SIZE_CULL_HYSTERESIS_FACTOR
            sizeCullReenterPxSq = reenterPx * reenterPx
            sizeCullEnabled = true
        }

        internal fun shouldSizeCull(
            obj: SimObject,
            radius: Float,
            d2: Float,
            isIsolated: Boolean,
            isSelfAttachment: Boolean,
            exemptLocalIds: Set<Long>,
            priorVisibleLocalIds: Set<Long>,
        ): Boolean {
            if (!sizeCullEnabled) return false
            if (isIsolated || isSelfAttachment) return false
            if (d2 <= NEAR_GUARD_DIST_SQ) return false
            if (exemptLocalIds.isNotEmpty() && obj.localId in exemptLocalIds) return false
            if (isSizeCullExemptFunctional(obj)) return false
            val projDiam = radius * sizeCullTwoFocalPx
            val projDiamSq = projDiam * projDiam
            return if (priorVisibleLocalIds.isNotEmpty() && obj.localId in priorVisibleLocalIds) {
                projDiamSq < sizeCullMinPxSq * d2
            } else {
                projDiamSq <= sizeCullReenterPxSq * d2
            }
        }
    }

    fun collectCandidates(
        all: List<SimObject>,
        scene: SceneStore,
        camX: Float,
        camY: Float,
        camZ: Float,
        drawDistanceMeters: Float,
        culler: FrustumCuller?,
        filter: RenderDebugFilter,
        selfLocalId: Long?,
        isMouselook: Boolean,
        waterHiddenLocalIds: Set<Long>,
        isJellyDolled: (Long) -> Boolean,
        derenderedIds: Set<UUID> = emptySet(),
        selfAvatarId: UUID? = null,
        minScreenSizePx: Float = 0f,
        viewportHeightPx: Int = 0,
        fovYDegrees: Float = DEFAULT_FOV_Y_DEGREES,
        exemptLocalIds: Set<Long> = emptySet(),
        priorVisibleLocalIds: Set<Long> = emptySet(),
        isHeadRiggedMesh: (UUID) -> Boolean = { false },
        cullWorldAnimeshByScreenSize: Boolean = false,
        reflectionCuller: FrustumCuller? = null,
        mouselookSelfVisibility: MouselookSelfVisibilitySnapshot? = null,
        localProbeVolume: LocalProbeCullingVolume? = null,
        planarMirrorCuller: FrustumCuller? = null,
        scratch: Scratch? = null,
        occlusionConfig: OcclusionCullingConfig? = null,
        friendAvatarIds: Set<UUID> = emptySet(),
        maxAvatarDistanceMeters: Float? = null,
        maxAttachmentsPerAvatar: Int = RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR,
        isRiggedMesh: (UUID) -> Boolean = { false },
        alwaysShowFriends: Boolean = false,
        retainMouselookSelfForReflections: Boolean = false,
        avatarOverrides: Map<UUID, AvatarRenderOverride> = emptyMap(),
    ): SceneCullingResult {
        val maxDistSq = drawDistanceMeters * drawDistanceMeters
        val avatarVisibility = AvatarVisibilityFilter(
            renderFriendsOnly = filter.renderFriendsOnly,
            friendAvatarIds = friendAvatarIds,
            maxAvatarDistanceMeters = maxAvatarDistanceMeters,
            isolatedLocalId = filter.isolatedLocalId,
            selfLocalId = selfLocalId,
            ownAvatarId = selfAvatarId,
        )
        val maxAvatarDistSq = if (avatarVisibility.hasMaxAvatarDistance) avatarVisibility.maxAvatarDistanceSq else null
        val s = scratch ?: Scratch()
        s.configureSizeCull(minScreenSizePx, viewportHeightPx, fovYDegrees)
        val posBuf = s.pos
        val cullPosBuf = s.cullPos
        val reflectionOnlyAvatarMasks = s.reflectionOnlyAvatarMasks
        reflectionOnlyAvatarMasks.clear()
        val candidates = ArrayList<SceneDrawCandidate>(all.size.coerceAtMost(2048))
        var culledAvatarIds: HashSet<Long>? = null
        var avatars = 0
        var attachments = 0
        var culled = 0

        // Pass 1: avatars
        for (o in all) {
            if (!o.isAvatar) continue
            if (derenderedIds.isNotEmpty() && AssetBlacklistStore.isObjectDerendered(o, scene, derenderedIds, selfAvatarId)) {
                val culledIds = culledAvatarIds ?: HashSet<Long>().also { culledAvatarIds = it }
                culledIds += o.localId
                continue
            }
            if (!scene.worldPosition(o, posBuf, 0)) continue
            avatars++
            val px = posBuf[0]
            val py = posBuf[1]
            val pz = posBuf[2]
            val dx = px - camX
            val dy = py - camY
            val dz = pz - camZ
            val d2 = dx * dx + dy * dy + dz * dz
            val isIsolated = filter.isolatedLocalId == o.localId
            val exceedsAvatarLimit = maxAvatarDistSq != null && o.localId != selfLocalId && d2 > maxAvatarDistSq
            if (!isIsolated && (d2 > maxDistSq || exceedsAvatarLimit)) {
                val culledIds = culledAvatarIds ?: HashSet<Long>().also { culledAvatarIds = it }
                culledIds += o.localId
                continue
            }
            val inMainFrustum =
                isIsolated ||
                    o.localId == selfLocalId ||
                    culler == null ||
                    d2 <= NEAR_GUARD_DIST_SQ ||
                    culler.intersectsSphere(px, py, pz, AVATAR_FRUSTUM_RADIUS)
            val visMask = if (inMainFrustum) {
                SceneDrawCandidate.PASS_MAIN
            } else {
                var mask = 0
                if (reflectionCuller != null && reflectionCuller.intersectsSphere(px, py, pz, AVATAR_FRUSTUM_RADIUS)) {
                    mask = mask or SceneDrawCandidate.PASS_WATER_REFLECTION
                }
                if (localProbeVolume != null && localProbeVolume.intersectsSphere(px, py, pz, AVATAR_FRUSTUM_RADIUS)) {
                    mask = mask or SceneDrawCandidate.PASS_LOCAL_PROBE
                }
                if (planarMirrorCuller != null && planarMirrorCuller.intersectsSphere(px, py, pz, AVATAR_FRUSTUM_RADIUS)) {
                    mask = mask or SceneDrawCandidate.PASS_PLANAR_MIRROR
                }
                mask
            }
            val inReflectionOnly = !inMainFrustum && visMask != 0
            if (!inMainFrustum && !inReflectionOnly) {
                val culledIds = culledAvatarIds ?: HashSet<Long>().also { culledAvatarIds = it }
                culledIds += o.localId
                culled++
                continue
            }
            if (inReflectionOnly) {
                reflectionOnlyAvatarMasks[o.localId] = visMask
            }
            val isSelfAv = o.localId == selfLocalId
            val isFriendAv = !isSelfAv && o.fullId != null && o.fullId in friendAvatarIds
            val drawAvatarInMain = filter.shouldDrawObject(
                localId = o.localId,
                isAvatar = true,
                isSelfAvatar = isSelfAv,
                isAttachment = false,
                isSelfAttachment = false,
                isMesh = false,
                isSculpt = false,
                isPrim = false,
                isMouselook = isMouselook,
                isFriendAvatar = isFriendAv,
            )
            var candidateReflOnly = inReflectionOnly
            var candidateVisMask = visMask
            var candidateMouselookSelfHidden = false
            if (!drawAvatarInMain) {
                val mouselookReflMask = if (isSelfAv && isMouselook && canRetainMouselookSelfAvatarForReflection(filter, o.localId)) {
                    if (inReflectionOnly) {
                        visMask
                    } else {
                        resolveMouselookSelfReflectionMask(
                            px,
                            py,
                            pz,
                            reflectionCuller,
                            localProbeVolume,
                            planarMirrorCuller,
                            retainMouselookSelfForReflections,
                        )
                    }
                } else {
                    0
                }
                if (mouselookReflMask != 0) {
                    candidateReflOnly = true
                    candidateVisMask = mouselookReflMask
                    candidateMouselookSelfHidden = true
                    reflectionOnlyAvatarMasks[o.localId] = mouselookReflMask
                } else {
                    if (filter.isolatedLocalId == null && avatarVisibility.isHiddenByFriendsOnly(o)) {
                        val culledIds = culledAvatarIds ?: HashSet<Long>().also { culledAvatarIds = it }
                        culledIds += o.localId
                        culled++
                    }
                    continue
                }
            }
            val wt = scene.worldTransform(o) ?: continue
            val tier = WorldRenderOptimization.avatarStreamingPriorityTier(
                isAvatar = true,
                isSelfAvatar = isSelfAv,
                isBodyAttachment = false,
                isSelfAttachment = false,
                distSq = d2,
            )
            candidates += SceneDrawCandidate(
                obj = o,
                pos = wt.first,
                rot = wt.second,
                distSq = d2,
                priorityTier = tier,
                reflectionOnly = candidateReflOnly,
                visibilityMask = candidateVisMask,
                mouselookSelfHidden = candidateMouselookSelfHidden,
            )
        }

        // Pass 2: body attachments and world prims/meshes/sculpts
        val selfHeadRiggedRootIds = if (mouselookSelfVisibility != null &&
            mouselookSelfVisibility.isMouselook == isMouselook &&
            mouselookSelfVisibility.visibility == filter.mouselookSelfVisibility &&
            mouselookSelfVisibility.selfLocalId == selfLocalId
        ) {
            mouselookSelfVisibility.headRiggedAttachmentRootIds
        } else if (isMouselook &&
            filter.mouselookSelfVisibility == MouselookSelfVisibility.HIDE_HEAD_ONLY &&
            selfLocalId != null
        ) {
            headRiggedAttachmentRootIds(
                bodyAttachments = scene.bodyAttachmentsOf(selfLocalId),
                scene = scene,
                isMouselook = true,
                isHeadRiggedMesh = isHeadRiggedMesh,
            )
        } else {
            emptySet()
        }
        for (o in all) {
            if (o.isAvatar) continue
            if (derenderedIds.isNotEmpty() && AssetBlacklistStore.isObjectDerendered(o, scene, derenderedIds, selfAvatarId)) continue
            if (o.localId in waterHiddenLocalIds && filter.isolatedLocalId != o.localId) continue
            val attachRoot = scene.attachmentRoot(o)
            val isMeshObj = o.sculpt?.kind == SculptKind.MESH
            val isSculptObj = o.sculpt?.kind == SculptKind.SCULPT
            val isPrimObj = !isMeshObj && !isSculptObj
            val isIsolated = filter.isolatedLocalId == o.localId

            if (attachRoot != null) {
                if (AttachmentPoint.isHud(attachRoot.attachmentPoint)) continue
                val ownerAvatar = scene.get(attachRoot.parentId)?.takeIf { it.isAvatar } ?: continue
                if (!isIsolated && isJellyDolled(ownerAvatar.localId)) continue
                if (!isIsolated && culledAvatarIds?.contains(ownerAvatar.localId) == true) {
                    culled++
                    continue
                }
                if (!scene.worldPosition(ownerAvatar, posBuf, 0)) continue
                attachments++
                val dx = posBuf[0] - camX
                val dy = posBuf[1] - camY
                val dz = posBuf[2] - camZ
                val d2 = dx * dx + dy * dy + dz * dz
                val isSelfAtt = ownerAvatar.localId == selfLocalId
                val exceedsAvatarLimit = maxAvatarDistSq != null && !isSelfAtt && d2 > maxAvatarDistSq
                if (!isIsolated && (d2 > maxDistSq || exceedsAvatarLimit)) continue
                val isFriendAtt = !isSelfAtt && ownerAvatar.fullId != null && ownerAvatar.fullId in friendAvatarIds
                val isRiggedHeadAtt = isSelfAtt && attachRoot.localId in selfHeadRiggedRootIds
                val isNonMirrorProbeAtt = o.isReflectionProbe && o.reflectionProbe?.isMirror != true
                val drawAttInMain = filter.shouldDrawObject(
                    localId = o.localId,
                    isAvatar = false,
                    isSelfAvatar = false,
                    isAttachment = true,
                    isSelfAttachment = isSelfAtt,
                    isMesh = isMeshObj,
                    isSculpt = isSculptObj,
                    isPrim = isPrimObj,
                    isMouselook = isMouselook,
                    isReflectionProbe = isNonMirrorProbeAtt,
                    attachmentPoint = attachRoot.attachmentPoint,
                    isRiggedHeadAttachment = isRiggedHeadAtt,
                    isFriendAvatar = isFriendAtt,
                )
                var attMouselookSelfHidden = false
                var attMouselookReflMask = 0
                if (!drawAttInMain) {
                    attMouselookReflMask = if (isSelfAtt &&
                        isMouselook &&
                        canRetainMouselookSelfAttachmentForReflection(
                            filter,
                            o.localId,
                            isMeshObj,
                            isSculptObj,
                            isPrimObj,
                            isNonMirrorProbeAtt,
                            attachRoot.attachmentPoint,
                        )
                    ) {
                        reflectionOnlyAvatarMasks[ownerAvatar.localId] ?: resolveMouselookSelfReflectionMask(
                            posBuf[0],
                            posBuf[1],
                            posBuf[2],
                            reflectionCuller,
                            localProbeVolume,
                            planarMirrorCuller,
                            retainMouselookSelfForReflections,
                        )
                    } else {
                        0
                    }
                    if (attMouselookReflMask == 0) continue
                    attMouselookSelfHidden = true
                }
                if (s.sizeCullEnabled &&
                    !isSizeCullExemptAttachment(o, attachRoot, scene) &&
                    s.shouldSizeCull(
                        obj = o,
                        radius = attachmentSizeCullRadius(o, attachRoot),
                        d2 = d2,
                        isIsolated = isIsolated,
                        isSelfAttachment = isSelfAtt,
                        exemptLocalIds = exemptLocalIds,
                        priorVisibleLocalIds = priorVisibleLocalIds,
                    )
                ) {
                    culled++
                    continue
                }
                val avatarWt = scene.worldTransform(ownerAvatar) ?: continue
                val tier = WorldRenderOptimization.avatarStreamingPriorityTier(
                    isAvatar = false,
                    isSelfAvatar = false,
                    isBodyAttachment = true,
                    isSelfAttachment = isSelfAtt,
                    distSq = d2,
                )
                val ownerReflMask = if (reflectionOnlyAvatarMasks.isEmpty()) null else reflectionOnlyAvatarMasks[ownerAvatar.localId]
                val effectiveAttMask = if (attMouselookSelfHidden) {
                    attMouselookReflMask
                } else {
                    ownerReflMask ?: SceneDrawCandidate.PASS_MAIN
                }
                val effectiveAttReflOnly = attMouselookSelfHidden || ownerReflMask != null
                candidates += SceneDrawCandidate(
                    obj = o,
                    pos = avatarWt.first,
                    rot = avatarWt.second,
                    distSq = d2,
                    priorityTier = tier,
                    ownerAvatar = ownerAvatar,
                    attachRoot = attachRoot,
                    reflectionOnly = effectiveAttReflOnly,
                    visibilityMask = effectiveAttMask,
                    mouselookSelfHidden = attMouselookSelfHidden,
                )
                continue
            }

            if (!scene.worldPosition(o, posBuf, 0)) continue
            val animeshRoot = scene.animeshRoot(o)
            val useAnimeshRootBounds = animeshRoot != null && (animeshRoot.localId == o.localId || isMeshObj)
            val cullBuf = if (useAnimeshRootBounds && animeshRoot.localId != o.localId && scene.worldPosition(animeshRoot, cullPosBuf, 0)) {
                cullPosBuf
            } else {
                posBuf
            }
            val cx = cullBuf[0]
            val cy = cullBuf[1]
            val cz = cullBuf[2]
            val dx = cx - camX
            val dy = cy - camY
            val dz = cz - camZ
            val d2 = dx * dx + dy * dy + dz * dz
            val radius = if (useAnimeshRootBounds) {
                scene.spatialBoundingRadius(o, animeshRoot)
            } else {
                worldObjectRadius(o)
            }
            val reach = drawDistanceMeters + radius
            if (!isIsolated && d2 > reach * reach) continue
            val inMainFrustum =
                isIsolated ||
                    culler == null ||
                    d2 <= NEAR_GUARD_DIST_SQ ||
                    culler.intersectsSphere(cx, cy, cz, radius)
            val visMask = if (inMainFrustum) {
                SceneDrawCandidate.PASS_MAIN
            } else {
                var mask = 0
                if (reflectionCuller != null && reflectionCuller.intersectsSphere(cx, cy, cz, radius)) {
                    mask = mask or SceneDrawCandidate.PASS_WATER_REFLECTION
                }
                if (localProbeVolume != null && localProbeVolume.intersectsSphere(cx, cy, cz, radius)) {
                    mask = mask or SceneDrawCandidate.PASS_LOCAL_PROBE
                }
                if (planarMirrorCuller != null && planarMirrorCuller.intersectsSphere(cx, cy, cz, radius)) {
                    mask = mask or SceneDrawCandidate.PASS_PLANAR_MIRROR
                }
                mask
            }
            val inReflectionOnly = !inMainFrustum && visMask != 0
            if (!inMainFrustum && !inReflectionOnly) {
                culled++
                continue
            }
            if (!filter.shouldDrawObject(
                    localId = o.localId,
                    isAvatar = false,
                    isSelfAvatar = false,
                    isAttachment = false,
                    isSelfAttachment = false,
                    isMesh = isMeshObj,
                    isSculpt = isSculptObj,
                    isPrim = isPrimObj,
                    isMouselook = isMouselook,
                    isReflectionProbe = o.isReflectionProbe && o.reflectionProbe?.isMirror != true,
                )
            ) {
                continue
            }
            if (s.sizeCullEnabled &&
                (cullWorldAnimeshByScreenSize || (!o.isAnimesh && animeshRoot == null)) &&
                s.shouldSizeCull(
                    obj = o,
                    radius = if (animeshRoot != null) maxOf(rawBoundingRadius(o), rawBoundingRadius(animeshRoot)) else rawBoundingRadius(o),
                    d2 = d2,
                    isIsolated = isIsolated,
                    isSelfAttachment = false,
                    exemptLocalIds = exemptLocalIds,
                    priorVisibleLocalIds = priorVisibleLocalIds,
                )
            ) {
                culled++
                continue
            }
            val wt = scene.worldTransform(o) ?: continue
            candidates += SceneDrawCandidate(
                obj = o,
                pos = wt.first,
                rot = wt.second,
                distSq = d2,
                priorityTier = 2,
                reflectionOnly = inReflectionOnly,
                visibilityMask = visMask,
            )
        }
        reflectionOnlyAvatarMasks.clear()

        if (maxAttachmentsPerAvatar in 1 until RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR) {
            culled += enforcePerAvatarAttachmentCapUnindexed(
                candidates = candidates,
                selfLocalId = selfLocalId,
                isolatedLocalId = filter.isolatedLocalId,
                friendAvatarIds = friendAvatarIds,
                alwaysShowFriends = alwaysShowFriends,
                maxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
                isRiggedMesh = isRiggedMesh,
                scratch = s,
                avatarOverrides = avatarOverrides,
            )
        }

        var occludedCount = 0
        var occludedLocalIds: Set<Long> = emptySet()
        var pendingOcclusionCount = 0
        if (occlusionConfig != null) {
            val occ = applySoftwareOcclusionCulling(
                candidates = candidates,
                scene = scene,
                camX = camX,
                camY = camY,
                camZ = camZ,
                filter = filter,
                selfLocalId = selfLocalId,
                exemptLocalIds = exemptLocalIds,
                config = occlusionConfig,
                scratch = s,
            )
            occludedCount = occ.occludedCount
            occludedLocalIds = occ.occludedLocalIds
            pendingOcclusionCount = occ.pendingOcclusionCount
            culled += occludedCount
        } else {
            s.occlusionHysteresis.clear()
        }

        candidates.sortWith(CANDIDATE_COMPARATOR)
        return SceneCullingResult(
            candidates = candidates,
            avatarsCount = avatars,
            attachmentsCount = attachments,
            culledCount = culled,
            culledAvatarIds = culledAvatarIds ?: emptySet(),
            occludedCount = occludedCount,
            occludedLocalIds = occludedLocalIds,
            pendingOcclusionCount = pendingOcclusionCount,
        )
    }

    /**
     * Indexed $O(\log N + \text{visible})$ scene-culling entry point powered by [SceneStore]'s
     * incremental [SpatialOctree] and maintained avatar/attachment buckets.
     */
    fun collectCandidates(
        scene: SceneStore,
        camX: Float,
        camY: Float,
        camZ: Float,
        drawDistanceMeters: Float,
        culler: FrustumCuller?,
        filter: RenderDebugFilter,
        selfLocalId: Long?,
        isMouselook: Boolean,
        waterHiddenLocalIds: Set<Long>,
        isJellyDolled: (Long) -> Boolean,
        derenderedIds: Set<UUID> = emptySet(),
        selfAvatarId: UUID? = null,
        minScreenSizePx: Float = 0f,
        viewportHeightPx: Int = 0,
        fovYDegrees: Float = DEFAULT_FOV_Y_DEGREES,
        exemptLocalIds: Set<Long> = emptySet(),
        priorVisibleLocalIds: Set<Long> = emptySet(),
        isHeadRiggedMesh: (UUID) -> Boolean = { false },
        cullWorldAnimeshByScreenSize: Boolean = false,
        reflectionCuller: FrustumCuller? = null,
        mouselookSelfVisibility: MouselookSelfVisibilitySnapshot? = null,
        localProbeVolume: LocalProbeCullingVolume? = null,
        planarMirrorCuller: FrustumCuller? = null,
        scratch: Scratch? = null,
        occlusionConfig: OcclusionCullingConfig? = null,
        friendAvatarIds: Set<UUID> = emptySet(),
        maxAvatarDistanceMeters: Float? = null,
        maxAttachmentsPerAvatar: Int = RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR,
        isRiggedMesh: (UUID) -> Boolean = { false },
        alwaysShowFriends: Boolean = false,
        retainMouselookSelfForReflections: Boolean = false,
        avatarOverrides: Map<UUID, AvatarRenderOverride> = emptyMap(),
    ): SceneCullingResult {
        val maxDistSq = drawDistanceMeters * drawDistanceMeters
        val avatarVisibility = AvatarVisibilityFilter(
            renderFriendsOnly = filter.renderFriendsOnly,
            friendAvatarIds = friendAvatarIds,
            maxAvatarDistanceMeters = maxAvatarDistanceMeters,
            isolatedLocalId = filter.isolatedLocalId,
            selfLocalId = selfLocalId,
            ownAvatarId = selfAvatarId,
        )
        val maxAvatarDistSq = if (avatarVisibility.hasMaxAvatarDistance) avatarVisibility.maxAvatarDistanceSq else null
        val isolatedId = filter.isolatedLocalId
        if (isolatedId != null) {
            val single = scene.get(isolatedId) ?: return SceneCullingResult(emptyList(), 0, 0, 0, emptySet())
            if (derenderedIds.isNotEmpty() && AssetBlacklistStore.isObjectDerendered(single, scene, derenderedIds, selfAvatarId)) {
                return SceneCullingResult(emptyList(), 0, 0, 0, emptySet())
            }
            val attachRoot = scene.attachmentRoot(single)
            val ownerAv = attachRoot?.let { scene.get(it.parentId)?.takeIf { av -> av.isAvatar } }
            val wt = if (ownerAv != null) scene.worldTransform(ownerAv) else scene.worldTransform(single)
            if (wt == null) return SceneCullingResult(emptyList(), 0, 0, 0, emptySet())
            val dx = wt.first.x - camX
            val dy = wt.first.y - camY
            val dz = wt.first.z - camZ
            val d2 = dx * dx + dy * dy + dz * dz
            val tier = WorldRenderOptimization.avatarStreamingPriorityTier(
                isAvatar = single.isAvatar,
                isSelfAvatar = single.isAvatar && single.localId == selfLocalId,
                isBodyAttachment = attachRoot != null && !AttachmentPoint.isHud(attachRoot.attachmentPoint),
                isSelfAttachment = ownerAv?.localId == selfLocalId,
                distSq = d2,
            )
            return SceneCullingResult(
                candidates = listOf(SceneDrawCandidate(single, wt.first, wt.second, d2, tier, ownerAv, attachRoot)),
                avatarsCount = if (single.isAvatar) 1 else 0,
                attachmentsCount = if (ownerAv != null) 1 else 0,
                culledCount = 0,
                culledAvatarIds = emptySet(),
            )
        }

        val s = scratch ?: Scratch()
        s.configureSizeCull(minScreenSizePx, viewportHeightPx, fovYDegrees)
        val posBuf = s.pos
        val cullPosBuf = s.cullPos
        val candidates = ArrayList<SceneDrawCandidate>(512)
        var culledAvatarIds: HashSet<Long>? = null
        var avatars = 0
        var attachments = 0
        var culled = 0

        // Pass 1: avatars + their non-HUD body attachments (O(avatars + visible attachments)).
        val avatarList = scene.avatars()
        for (av in avatarList) {
            if (derenderedIds.isNotEmpty() && AssetBlacklistStore.isObjectDerendered(av, scene, derenderedIds, selfAvatarId)) {
                val culledIds = culledAvatarIds ?: HashSet<Long>().also { culledAvatarIds = it }
                culledIds += av.localId
                continue
            }
            if (!scene.worldPosition(av, posBuf, 0)) continue
            avatars++
            val px = posBuf[0]
            val py = posBuf[1]
            val pz = posBuf[2]
            val dx = px - camX
            val dy = py - camY
            val dz = pz - camZ
            val d2 = dx * dx + dy * dy + dz * dz
            val exceedsAvatarLimit = maxAvatarDistSq != null && av.localId != selfLocalId && d2 > maxAvatarDistSq
            if (d2 > maxDistSq || exceedsAvatarLimit) {
                val culledIds = culledAvatarIds ?: HashSet<Long>().also { culledAvatarIds = it }
                culledIds += av.localId
                continue
            }
            val inMainFrustum =
                av.localId == selfLocalId ||
                    culler == null ||
                    d2 <= NEAR_GUARD_DIST_SQ ||
                    culler.intersectsSphere(px, py, pz, AVATAR_FRUSTUM_RADIUS)
            val visMask = if (inMainFrustum) {
                SceneDrawCandidate.PASS_MAIN
            } else {
                var mask = 0
                if (reflectionCuller != null && reflectionCuller.intersectsSphere(px, py, pz, AVATAR_FRUSTUM_RADIUS)) {
                    mask = mask or SceneDrawCandidate.PASS_WATER_REFLECTION
                }
                if (localProbeVolume != null && localProbeVolume.intersectsSphere(px, py, pz, AVATAR_FRUSTUM_RADIUS)) {
                    mask = mask or SceneDrawCandidate.PASS_LOCAL_PROBE
                }
                if (planarMirrorCuller != null && planarMirrorCuller.intersectsSphere(px, py, pz, AVATAR_FRUSTUM_RADIUS)) {
                    mask = mask or SceneDrawCandidate.PASS_PLANAR_MIRROR
                }
                mask
            }
            val inReflectionOnly = !inMainFrustum && visMask != 0
            if (!inMainFrustum && !inReflectionOnly) {
                val culledIds = culledAvatarIds ?: HashSet<Long>().also { culledAvatarIds = it }
                culledIds += av.localId
                culled++
                culled += scene.bodyAttachmentsOf(av.localId).size
                continue
            }
            var avWt: Pair<Vec3, Quat>? = null
            val isSelfAv = av.localId == selfLocalId
            val isFriendAv = !isSelfAv && av.fullId != null && av.fullId in friendAvatarIds
            if (filter.isolatedLocalId == null && avatarVisibility.isHiddenByFriendsOnly(av)) {
                val culledIds = culledAvatarIds ?: HashSet<Long>().also { culledAvatarIds = it }
                culledIds += av.localId
                culled++
                culled += scene.bodyAttachmentsOf(av.localId).size
                continue
            }
            val drawAvInMain = filter.shouldDrawObject(
                localId = av.localId,
                isAvatar = true,
                isSelfAvatar = isSelfAv,
                isAttachment = false,
                isSelfAttachment = false,
                isMesh = false,
                isSculpt = false,
                isPrim = false,
                isMouselook = isMouselook,
                isFriendAvatar = isFriendAv,
            )
            val selfMouselookReflMask = if (isSelfAv && isMouselook) {
                if (inReflectionOnly) {
                    visMask
                } else {
                    resolveMouselookSelfReflectionMask(
                        px,
                        py,
                        pz,
                        reflectionCuller,
                        localProbeVolume,
                        planarMirrorCuller,
                        retainMouselookSelfForReflections,
                    )
                }
            } else {
                0
            }
            val retainHiddenSelfAv = !drawAvInMain &&
                isSelfAv &&
                isMouselook &&
                selfMouselookReflMask != 0 &&
                canRetainMouselookSelfAvatarForReflection(filter, av.localId)
            if (drawAvInMain || retainHiddenSelfAv) {
                val wt = scene.worldTransform(av) ?: continue
                avWt = wt
                val avTier = WorldRenderOptimization.avatarStreamingPriorityTier(
                    isAvatar = true,
                    isSelfAvatar = isSelfAv,
                    isBodyAttachment = false,
                    isSelfAttachment = false,
                    distSq = d2,
                )
                candidates += SceneDrawCandidate(
                    obj = av,
                    pos = wt.first,
                    rot = wt.second,
                    distSq = d2,
                    priorityTier = avTier,
                    reflectionOnly = inReflectionOnly || retainHiddenSelfAv,
                    visibilityMask = if (retainHiddenSelfAv) selfMouselookReflMask else visMask,
                    mouselookSelfHidden = retainHiddenSelfAv,
                )
            }

            val bodyAtts = scene.bodyAttachmentsOf(av.localId)
            val jelly = isJellyDolled(av.localId)
            val selfHeadRiggedRootIds = if (isSelfAv &&
                mouselookSelfVisibility != null &&
                mouselookSelfVisibility.isMouselook == isMouselook &&
                mouselookSelfVisibility.visibility == filter.mouselookSelfVisibility &&
                mouselookSelfVisibility.selfLocalId == selfLocalId
            ) {
                mouselookSelfVisibility.headRiggedAttachmentRootIds
            } else if (isSelfAv &&
                isMouselook &&
                filter.mouselookSelfVisibility == MouselookSelfVisibility.HIDE_HEAD_ONLY
            ) {
                headRiggedAttachmentRootIds(
                    bodyAttachments = bodyAtts,
                    scene = scene,
                    isMouselook = true,
                    isHeadRiggedMesh = isHeadRiggedMesh,
                )
            } else {
                emptySet()
            }
            val isAlwaysRenderAv = !isSelfAv &&
                av.fullId != null &&
                avatarOverrides[av.fullId] == AvatarRenderOverride.ALWAYS_RENDER
            val capRemoteAttachments = !isSelfAv &&
                !isAlwaysRenderAv &&
                !(alwaysShowFriends && isFriendAv) &&
                maxAttachmentsPerAvatar in 1 until RenderTierPolicy.UNRESTRICTED_MAX_ATTACHMENTS_PER_AVATAR
            val avatarAttachmentsStartIdx = candidates.size
            for (attObj in bodyAtts) {
                if (derenderedIds.isNotEmpty() && AssetBlacklistStore.isObjectDerendered(attObj, scene, derenderedIds, selfAvatarId)) continue
                if (attObj.localId in waterHiddenLocalIds) continue
                attachments++
                if (jelly) continue
                val attachRoot = scene.attachmentRoot(attObj) ?: continue
                val isMeshObj = attObj.sculpt?.kind == SculptKind.MESH
                val isSculptObj = attObj.sculpt?.kind == SculptKind.SCULPT
                val isPrimObj = !isMeshObj && !isSculptObj
                val isRiggedHeadAtt = isSelfAv && attachRoot.localId in selfHeadRiggedRootIds
                val isNonMirrorProbeAtt = attObj.isReflectionProbe && attObj.reflectionProbe?.isMirror != true
                val drawAttInMain = filter.shouldDrawObject(
                    localId = attObj.localId,
                    isAvatar = false,
                    isSelfAvatar = false,
                    isAttachment = true,
                    isSelfAttachment = isSelfAv,
                    isMesh = isMeshObj,
                    isSculpt = isSculptObj,
                    isPrim = isPrimObj,
                    isMouselook = isMouselook,
                    isReflectionProbe = isNonMirrorProbeAtt,
                    attachmentPoint = attachRoot.attachmentPoint,
                    isRiggedHeadAttachment = isRiggedHeadAtt,
                    isFriendAvatar = isFriendAv,
                )
                val retainHiddenSelfAtt = !drawAttInMain &&
                    isSelfAv &&
                    isMouselook &&
                    selfMouselookReflMask != 0 &&
                    canRetainMouselookSelfAttachmentForReflection(
                        filter,
                        attObj.localId,
                        isMeshObj,
                        isSculptObj,
                        isPrimObj,
                        isNonMirrorProbeAtt,
                        attachRoot.attachmentPoint,
                    )
                if (!drawAttInMain && !retainHiddenSelfAtt) continue
                if (s.sizeCullEnabled &&
                    !isSizeCullExemptAttachment(attObj, attachRoot, scene) &&
                    s.shouldSizeCull(
                        obj = attObj,
                        radius = attachmentSizeCullRadius(attObj, attachRoot),
                        d2 = d2,
                        isIsolated = false,
                        isSelfAttachment = isSelfAv,
                        exemptLocalIds = exemptLocalIds,
                        priorVisibleLocalIds = priorVisibleLocalIds,
                    )
                ) {
                    culled++
                    continue
                }
                val wt = avWt ?: (scene.worldTransform(av) ?: break).also { avWt = it }
                val tier = WorldRenderOptimization.avatarStreamingPriorityTier(
                    isAvatar = false,
                    isSelfAvatar = false,
                    isBodyAttachment = true,
                    isSelfAttachment = isSelfAv,
                    distSq = d2,
                )
                candidates += SceneDrawCandidate(
                    obj = attObj,
                    pos = wt.first,
                    rot = wt.second,
                    distSq = d2,
                    priorityTier = tier,
                    ownerAvatar = av,
                    attachRoot = attachRoot,
                    reflectionOnly = inReflectionOnly || retainHiddenSelfAtt,
                    visibilityMask = if (retainHiddenSelfAtt) selfMouselookReflMask else visMask,
                    mouselookSelfHidden = retainHiddenSelfAtt,
                )
            }
            if (capRemoteAttachments) {
                culled += capSingleAvatarAttachmentsInPlace(
                    candidates = candidates,
                    startIndex = avatarAttachmentsStartIdx,
                    maxAttachmentsPerAvatar = maxAttachmentsPerAvatar,
                    isRiggedMesh = isRiggedMesh,
                    scratch = s,
                )
            }
        }

        // Pass 2: spatial octree query over world prims/meshes/sculpts (O(log N + visible)).
        val visibleWorld = s.visibleWorld
        visibleWorld.clear()
        scene.queryVisibleWorldObjects(
            camX = camX,
            camY = camY,
            camZ = camZ,
            maxDistanceMeters = drawDistanceMeters,
            culler = culler,
            outObjects = visibleWorld,
            onCulled = { count -> culled += count },
        )
        val hasExtraReflectionQuery =
            culler != null && (reflectionCuller != null || localProbeVolume != null || planarMirrorCuller != null)
        val mainWorldIds = if (hasExtraReflectionQuery) s.mainWorldIds.apply { clear() } else null
        fun appendWorldObjectCandidate(
            o: SimObject,
            reflectionOnly: Boolean,
            visibilityMask: Int,
        ): Boolean {
            if (derenderedIds.isNotEmpty() && AssetBlacklistStore.isObjectDerendered(o, scene, derenderedIds, selfAvatarId)) return false
            if (o.localId in waterHiddenLocalIds) return false
            if (!scene.worldPosition(o, posBuf, 0)) return false
            val isMeshObj = o.sculpt?.kind == SculptKind.MESH
            val animeshRoot = scene.animeshRoot(o)
            val useAnimeshRootBounds = animeshRoot != null && (animeshRoot.localId == o.localId || isMeshObj)
            val cullBuf = if (useAnimeshRootBounds && animeshRoot.localId != o.localId && scene.worldPosition(animeshRoot, cullPosBuf, 0)) {
                cullPosBuf
            } else {
                posBuf
            }
            val dx = cullBuf[0] - camX
            val dy = cullBuf[1] - camY
            val dz = cullBuf[2] - camZ
            val d2 = dx * dx + dy * dy + dz * dz
            val radius = if (useAnimeshRootBounds) {
                scene.spatialBoundingRadius(o, animeshRoot)
            } else {
                worldObjectRadius(o)
            }
            val reach = drawDistanceMeters + radius
            if (d2 > reach * reach) return false
            val isSculptObj = o.sculpt?.kind == SculptKind.SCULPT
            val isPrimObj = !isMeshObj && !isSculptObj
            if (!filter.shouldDrawObject(
                    localId = o.localId,
                    isAvatar = false,
                    isSelfAvatar = false,
                    isAttachment = false,
                    isSelfAttachment = false,
                    isMesh = isMeshObj,
                    isSculpt = isSculptObj,
                    isPrim = isPrimObj,
                    isMouselook = isMouselook,
                    isReflectionProbe = o.isReflectionProbe && o.reflectionProbe?.isMirror != true,
                )
            ) {
                return false
            }
            if (s.sizeCullEnabled &&
                (cullWorldAnimeshByScreenSize || (!o.isAnimesh && animeshRoot == null)) &&
                s.shouldSizeCull(
                    obj = o,
                    radius = if (animeshRoot != null) maxOf(rawBoundingRadius(o), rawBoundingRadius(animeshRoot)) else rawBoundingRadius(o),
                    d2 = d2,
                    isIsolated = false,
                    isSelfAttachment = false,
                    exemptLocalIds = exemptLocalIds,
                    priorVisibleLocalIds = priorVisibleLocalIds,
                )
            ) {
                if (!reflectionOnly) culled++
                return false
            }
            val wt = scene.worldTransform(o) ?: return false
            candidates += SceneDrawCandidate(
                obj = o,
                pos = wt.first,
                rot = wt.second,
                distSq = d2,
                priorityTier = 2,
                reflectionOnly = reflectionOnly,
                visibilityMask = visibilityMask,
            )
            return true
        }
        for (o in visibleWorld) {
            if (mainWorldIds != null) {
                val _ = mainWorldIds.add(o.localId)
            }
            val _ = appendWorldObjectCandidate(o, reflectionOnly = false, visibilityMask = SceneDrawCandidate.PASS_MAIN)
        }
        visibleWorld.clear()
        if (mainWorldIds != null) {
            val secondaryCandidateIndex = s.secondaryCandidateIndex
            secondaryCandidateIndex.clear()
            val visibleReflectionWorld = s.visibleReflectionWorld
            fun recordSecondaryObjects(passFlag: Int) {
                for (o in visibleReflectionWorld) {
                    val id = o.localId
                    if (id in mainWorldIds) continue
                    val existingIdx = secondaryCandidateIndex[id]
                    if (existingIdx != null) {
                        val existing = candidates[existingIdx]
                        candidates[existingIdx] = existing.copy(visibilityMask = existing.visibilityMask or passFlag)
                    } else {
                        val insertIdx = candidates.size
                        if (appendWorldObjectCandidate(o, reflectionOnly = true, visibilityMask = passFlag)) {
                            secondaryCandidateIndex[id] = insertIdx
                        }
                    }
                }
            }
            if (reflectionCuller != null) {
                visibleReflectionWorld.clear()
                scene.queryVisibleWorldObjects(
                    camX = camX,
                    camY = camY,
                    camZ = camZ,
                    maxDistanceMeters = drawDistanceMeters,
                    culler = reflectionCuller,
                    outObjects = visibleReflectionWorld,
                    excludeCuller = culler,
                )
                recordSecondaryObjects(SceneDrawCandidate.PASS_WATER_REFLECTION)
            }
            if (localProbeVolume != null) {
                visibleReflectionWorld.clear()
                scene.queryVisibleWorldObjects(
                    camX = localProbeVolume.center.x,
                    camY = localProbeVolume.center.y,
                    camZ = localProbeVolume.center.z,
                    maxDistanceMeters = localProbeVolume.radiusMeters,
                    culler = null,
                    outObjects = visibleReflectionWorld,
                    excludeCuller = culler,
                )
                recordSecondaryObjects(SceneDrawCandidate.PASS_LOCAL_PROBE)
            }
            if (planarMirrorCuller != null) {
                visibleReflectionWorld.clear()
                scene.queryVisibleWorldObjects(
                    camX = camX,
                    camY = camY,
                    camZ = camZ,
                    maxDistanceMeters = drawDistanceMeters,
                    culler = planarMirrorCuller,
                    outObjects = visibleReflectionWorld,
                    excludeCuller = culler,
                )
                recordSecondaryObjects(SceneDrawCandidate.PASS_PLANAR_MIRROR)
            }
            secondaryCandidateIndex.clear()
            visibleReflectionWorld.clear()
            mainWorldIds.clear()
        }

        var occludedCount = 0
        var occludedLocalIds: Set<Long> = emptySet()
        var pendingOcclusionCount = 0
        if (occlusionConfig != null) {
            val occ = applySoftwareOcclusionCulling(
                candidates = candidates,
                scene = scene,
                camX = camX,
                camY = camY,
                camZ = camZ,
                filter = filter,
                selfLocalId = selfLocalId,
                exemptLocalIds = exemptLocalIds,
                config = occlusionConfig,
                scratch = s,
            )
            occludedCount = occ.occludedCount
            occludedLocalIds = occ.occludedLocalIds
            pendingOcclusionCount = occ.pendingOcclusionCount
            culled += occludedCount
        } else {
            s.occlusionHysteresis.clear()
        }

        candidates.sortWith(CANDIDATE_COMPARATOR)
        return SceneCullingResult(
            candidates = candidates,
            avatarsCount = avatars,
            attachmentsCount = attachments,
            culledCount = culled,
            culledAvatarIds = culledAvatarIds ?: emptySet(),
            occludedCount = occludedCount,
            occludedLocalIds = occludedLocalIds,
            pendingOcclusionCount = pendingOcclusionCount,
        )
    }

    private data class OcclusionPassOutcome(
        val occludedCount: Int,
        val occludedLocalIds: Set<Long>,
        val pendingOcclusionCount: Int,
    )

    private val EMPTY_OCCLUSION_OUTCOME = OcclusionPassOutcome(0, emptySet(), 0)

    private fun applySoftwareOcclusionCulling(
        candidates: ArrayList<SceneDrawCandidate>,
        scene: SceneStore,
        camX: Float,
        camY: Float,
        camZ: Float,
        filter: RenderDebugFilter,
        selfLocalId: Long?,
        exemptLocalIds: Set<Long>,
        config: OcclusionCullingConfig,
        scratch: Scratch,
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
            if (c.reflectionOnly || (c.visibilityMask and SceneDrawCandidate.PASS_SECONDARY_MASK) != 0) continue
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
            // Preserve reflection-pass, near-guard, self, exempt, and functional exemptions.
            if (c.reflectionOnly || (c.visibilityMask and SceneDrawCandidate.PASS_SECONDARY_MASK) != 0) continue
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
        val occludedIds = HashSet<Long>(confirmedOccluded * 2)
        var writeIdx = 0
        for (readIdx in 0 until candidates.size) {
            val c = candidates[readIdx]
            if (occFlags[readIdx]) {
                val _ = occludedIds.add(c.obj.localId)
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

    /**
     * Select up to [maxDrawnObjects] draw candidates from [candidates] (sorted by ascending
     * [SceneDrawCandidate.priorityTier] then [SceneDrawCandidate.distSq]) while reserving at least
     * [minWorldGeometryShare] of [maxDrawnObjects] for tier-2 world geometry:
     *
     * 1. Tier-0 self avatar and self attachments are guaranteed first.
     * 2. Tier-2 world geometry receives up to `round(maxDrawnObjects * minWorldGeometryShare)`
     *    reserved slots (clamped to remaining budget).
     * 3. Tier-1 nearby avatars and attachments fill remaining slots (including any unused tier-2
     *    slots when the world has fewer than the reserved quota).
     * 4. Any remaining unused tier-1 slots spill back into tier-2 world geometry so total drawn
     *    objects still reach `minOf(candidates.size, maxDrawnObjects)`.
     */
    fun selectDrawBudgetCandidates(
        candidates: List<SceneDrawCandidate>,
        maxDrawnObjects: Int,
        minWorldGeometryShare: Float = 0f,
        maxSecondaryReflectionObjects: Int = DEFAULT_MAX_SECONDARY_REFLECTION_OBJECTS,
    ): List<SceneDrawCandidate> {
        if (maxDrawnObjects <= 0 || candidates.isEmpty()) return emptyList()
        var hasSecondary = false
        for (i in candidates.indices) {
            if (candidates[i].reflectionOnly) {
                hasSecondary = true
                break
            }
        }
        if (!hasSecondary) {
            return selectPrimaryDrawBudgetCandidates(candidates, maxDrawnObjects, minWorldGeometryShare)
        }

        val primaryCandidates = ArrayList<SceneDrawCandidate>(candidates.size)
        val secondaryCandidates = ArrayList<SceneDrawCandidate>()
        for (i in candidates.indices) {
            val c = candidates[i]
            if (c.reflectionOnly) {
                secondaryCandidates += c
            } else {
                primaryCandidates += c
            }
        }
        val selectedPrimary = selectPrimaryDrawBudgetCandidates(primaryCandidates, maxDrawnObjects, minWorldGeometryShare)
        val secondaryLimit = minOf(secondaryCandidates.size, maxSecondaryReflectionObjects.coerceAtLeast(0))
        if (secondaryLimit <= 0) return selectedPrimary

        val combined = ArrayList<SceneDrawCandidate>(selectedPrimary.size + secondaryLimit)
        combined.addAll(selectedPrimary)
        for (i in 0 until secondaryLimit) {
            combined += secondaryCandidates[i]
        }
        return combined
    }

    private fun selectPrimaryDrawBudgetCandidates(
        candidates: List<SceneDrawCandidate>,
        maxDrawnObjects: Int,
        minWorldGeometryShare: Float,
    ): List<SceneDrawCandidate> {
        if (maxDrawnObjects <= 0 || candidates.isEmpty()) return emptyList()
        if (candidates.size <= maxDrawnObjects) return candidates
        val safeShare = if (minWorldGeometryShare.isFinite()) minWorldGeometryShare.coerceIn(0f, 1f) else 0f
        if (safeShare <= 0f) return candidates.subList(0, maxDrawnObjects)

        var t0End = 0
        while (t0End < candidates.size && candidates[t0End].priorityTier <= 0) {
            t0End++
        }
        var t1End = t0End
        while (t1End < candidates.size && candidates[t1End].priorityTier == 1) {
            t1End++
        }

        val tier0Count = t0End
        val tier1Count = t1End - t0End
        val tier2Count = candidates.size - t1End

        val take0 = minOf(tier0Count, maxDrawnObjects)
        val remainingAfter0 = maxDrawnObjects - take0
        if (remainingAfter0 <= 0) {
            return candidates.subList(0, take0)
        }

        val desiredWorldQuota = (maxDrawnObjects * safeShare).roundToInt().coerceAtMost(remainingAfter0)
        val take2Base = minOf(tier2Count, desiredWorldQuota)
        val remainingForTier1 = remainingAfter0 - take2Base
        val take1 = minOf(tier1Count, remainingForTier1)
        val remainingForExtraTier2 = remainingForTier1 - take1
        val take2 = minOf(tier2Count, take2Base + remainingForExtraTier2)

        if (take0 + take1 == t1End) {
            // Contiguous prefix [0, take0 + take1 + take2) — zero copy.
            return candidates.subList(0, take0 + take1 + take2)
        }

        val selected = ArrayList<SceneDrawCandidate>(take0 + take1 + take2)
        for (i in 0 until take0) selected += candidates[i]
        for (i in t0End until t0End + take1) selected += candidates[i]
        for (i in t1End until t1End + take2) selected += candidates[i]
        return selected
    }
}

/**
 * Shared local-light candidate scorer and capper used by both Filament (`WorldRenderer.syncLights`)
 * and OpenGL ES (`GlesWorldRenderer.syncLights`).
 *
 * Scores lights by effective reach relative to camera distance (`distanceSq - radius²` bias plus
 * intensity weighting) so nearby bright lights win deterministically when a dense region exposes
 * dozens of light-bearing prims.
 */
object LocalLightBudgeter {
    const val DEFAULT_FILAMENT_MAX_LOCAL_LIGHTS = 24
    const val DEFAULT_GLES_MAX_LOCAL_LIGHTS = 24
    const val DEFAULT_GLES_ES2_MAX_LOCAL_LIGHTS = 8
    internal const val FORWARD_WEIGHT_MAX_PENALTY = 1.0f
    internal const val HYSTERESIS_SCORE_MULTIPLIER = 0.85f
    private const val INSERTION_SORT_THRESHOLD = 16

    /**
     * Bounded directional score penalty (`[1.0, 1.0 + FORWARD_WEIGHT_MAX_PENALTY]`) applied to
     * lights whose influence spheres do not contain the camera position. Lower score = higher
     * priority, so forward-facing lights (`dot = +1`) receive `1.0` while grazing and
     * rear-overlapping lights are penalized without ever dropping camera-enclosing lights.
     */
    internal fun forwardPenaltyMultiplier(
        dx: Float,
        dy: Float,
        dz: Float,
        distSq: Float,
        radius: Float,
        fwdX: Float,
        fwdY: Float,
        fwdZ: Float,
    ): Float {
        if (distSq <= radius * radius) return 1f
        val dist = sqrt(distSq)
        if (dist <= 1e-6f) return 1f
        val dot = ((dx * fwdX + dy * fwdY + dz * fwdZ) / dist).coerceIn(-1f, 1f)
        return 1f + (1f - dot) * 0.5f * FORWARD_WEIGHT_MAX_PENALTY
    }

    /** Allocation-free membership check over the first [count] entries of [ids]. */
    internal fun containsId(ids: LongArray?, count: Int, target: Long): Boolean {
        if (ids == null || count <= 0) return false
        val limit = minOf(count, ids.size)
        var i = 0
        while (i < limit) {
            if (ids[i] == target) return true
            i++
        }
        return false
    }

    /**
     * Reusable primitive scratch buffers for [selectTopLightsInto] to avoid per-frame `Pair`
     * boxing and intermediate list allocations on the render thread.
     */
    class Scratch(initialCapacity: Int = DEFAULT_FILAMENT_MAX_LOCAL_LIGHTS) {
        private val cap = initialCapacity.coerceAtLeast(8)
        internal var scores = FloatArray(cap)
        internal var ids = LongArray(cap)
        internal var candidateIndices = IntArray(cap)
        internal var order = IntArray(cap)
        internal var mergeTmp = IntArray(cap)

        internal fun ensureCapacity(required: Int) {
            if (required <= scores.size) return
            var next = scores.size.coerceAtLeast(8)
            while (next < required) next = next shl 1
            scores = FloatArray(next)
            ids = LongArray(next)
            candidateIndices = IntArray(next)
            order = IntArray(next)
            mergeTmp = IntArray(next)
        }
    }

    /**
     * Select up to [maxLights] highest-priority lights within [maxRangeMeters] of [cameraPos].
     * Preserves deterministic ordering (best-scored first, tie-broken by [idOf]).
     *
     * When [frustumCuller] is provided, candidates whose influence spheres (`posOf`, `radiusOf`)
     * lie completely outside the frustum are discarded. When [cameraForward] is provided,
     * frustum-intersecting lights whose influence spheres do not contain [cameraPos] receive a
     * bounded directional penalty so lights in front of the camera rank ahead of grazing or
     * rear-overlapping lights at equal distance and intensity. When [previousActiveIds] is
     * provided, previously selected lights receive a small priority hysteresis bonus to avoid
     * slot thrashing at the cap boundary.
     */
    fun <T> selectTopLights(
        candidates: List<T>,
        cameraPos: Vec3,
        maxLights: Int,
        maxRangeMeters: Float,
        idOf: (T) -> Long,
        posOf: (T) -> Vec3,
        radiusOf: (T) -> Float,
        intensityOf: (T) -> Float,
        frustumCuller: FrustumCuller? = null,
        cameraForward: Vec3? = null,
        previousActiveIds: LongArray? = null,
        previousActiveCount: Int = previousActiveIds?.size ?: 0,
    ): List<T> {
        if (candidates.isEmpty() || maxLights <= 0) return emptyList()
        val out = ArrayList<T>(minOf(candidates.size, maxLights))
        selectTopLightsInto(
            candidates = candidates,
            cameraPos = cameraPos,
            maxLights = maxLights,
            maxRangeMeters = maxRangeMeters,
            out = out,
            scratch = Scratch(candidates.size),
            idOf = idOf,
            posOf = posOf,
            radiusOf = radiusOf,
            intensityOf = intensityOf,
            frustumCuller = frustumCuller,
            cameraForward = cameraForward,
            previousActiveIds = previousActiveIds,
            previousActiveCount = previousActiveCount,
        )
        return out
    }

    /**
     * Scratch-buffer variant of [selectTopLights] that clears and populates [out] without
     * allocating `Pair<Float, T>` wrappers or intermediate lists.
     */
    fun <T> selectTopLightsInto(
        candidates: List<T>,
        cameraPos: Vec3,
        maxLights: Int,
        maxRangeMeters: Float,
        out: MutableList<T>,
        scratch: Scratch,
        idOf: (T) -> Long,
        posOf: (T) -> Vec3,
        radiusOf: (T) -> Float,
        intensityOf: (T) -> Float,
        frustumCuller: FrustumCuller? = null,
        cameraForward: Vec3? = null,
        previousActiveIds: LongArray? = null,
        previousActiveCount: Int = previousActiveIds?.size ?: 0,
    ) {
        out.clear()
        if (candidates.isEmpty() || maxLights <= 0) return
        scratch.ensureCapacity(candidates.size)
        val scores = scratch.scores
        val ids = scratch.ids
        val candidateIndices = scratch.candidateIndices
        val order = scratch.order
        var hasForward = false
        var fwdX = 0f
        var fwdY = 0f
        var fwdZ = 0f
        if (cameraForward != null) {
            val lenSq =
                cameraForward.x * cameraForward.x +
                    cameraForward.y * cameraForward.y +
                    cameraForward.z * cameraForward.z
            if (lenSq > 1e-12f) {
                val invLen = 1f / sqrt(lenSq)
                fwdX = cameraForward.x * invLen
                fwdY = cameraForward.y * invLen
                fwdZ = cameraForward.z * invLen
                hasForward = true
            }
        }
        val prevCount = if (previousActiveIds != null) minOf(previousActiveCount, previousActiveIds.size) else 0
        var count = 0
        for (i in 0 until candidates.size) {
            val c = candidates[i]
            val radius = radiusOf(c)
            val intensity = intensityOf(c)
            if (radius <= 0.05f || intensity <= 0.001f) continue
            val p = posOf(c)
            val dx = p.x - cameraPos.x
            val dy = p.y - cameraPos.y
            val dz = p.z - cameraPos.z
            val distSq = dx * dx + dy * dy + dz * dz
            val reach = maxRangeMeters + radius
            if (distSq > reach * reach) continue
            if (frustumCuller != null && !frustumCuller.intersectsSphere(p.x, p.y, p.z, radius)) continue
            // Lower score = higher priority: reward closer lights, larger radius, and higher intensity.
            val effectiveDistSq = (distSq - radius * radius * 0.5f).coerceAtLeast(0f)
            var score = effectiveDistSq / intensity.coerceAtLeast(0.1f)
            if (hasForward) {
                score *= forwardPenaltyMultiplier(dx, dy, dz, distSq, radius, fwdX, fwdY, fwdZ)
            }
            val id = idOf(c)
            if (prevCount > 0 && containsId(previousActiveIds, prevCount, id)) {
                score *= HYSTERESIS_SCORE_MULTIPLIER
            }
            scores[count] = score
            ids[count] = id
            candidateIndices[count] = i
            order[count] = count
            count++
        }
        if (count == 0) return
        if (count > 1) {
            mergeSortOrder(order, scratch.mergeTmp, scores, ids, 0, count)
        }
        val limit = minOf(count, maxLights)
        for (i in 0 until limit) {
            out += candidates[candidateIndices[order[i]]]
        }
    }

    private fun compareEntries(a: Int, b: Int, scores: FloatArray, ids: LongArray): Int {
        val cmp = scores[a].compareTo(scores[b])
        return if (cmp != 0) cmp else ids[a].compareTo(ids[b])
    }

    private fun mergeSortOrder(
        order: IntArray,
        tmp: IntArray,
        scores: FloatArray,
        ids: LongArray,
        fromIndex: Int,
        toIndex: Int,
    ) {
        val len = toIndex - fromIndex
        if (len <= INSERTION_SORT_THRESHOLD) {
            for (i in (fromIndex + 1) until toIndex) {
                val key = order[i]
                var j = i - 1
                while (j >= fromIndex && compareEntries(order[j], key, scores, ids) > 0) {
                    order[j + 1] = order[j]
                    j--
                }
                order[j + 1] = key
            }
            return
        }
        val mid = (fromIndex + toIndex) ushr 1
        mergeSortOrder(order, tmp, scores, ids, fromIndex, mid)
        mergeSortOrder(order, tmp, scores, ids, mid, toIndex)
        if (compareEntries(order[mid - 1], order[mid], scores, ids) <= 0) return
        var i = fromIndex
        var j = mid
        var k = fromIndex
        while (i < mid && j < toIndex) {
            if (compareEntries(order[i], order[j], scores, ids) <= 0) {
                tmp[k++] = order[i++]
            } else {
                tmp[k++] = order[j++]
            }
        }
        while (i < mid) tmp[k++] = order[i++]
        while (j < toIndex) tmp[k++] = order[j++]
        tmp.copyInto(order, destinationOffset = fromIndex, startIndex = fromIndex, endIndex = fromIndex + len)
    }
}
