package app.linkpoint.viewer.world.shared

import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.WorldRenderOptimization
import java.util.UUID
import kotlin.math.roundToInt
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

    /**
     * Default per-frame cap on off-frustum and HZB-occluded shadow-only candidates so shadow
     * casters stay bounded without displacing `maxDrawnObjects` or `maxSecondaryReflectionObjects`.
     */
    const val DEFAULT_MAX_SHADOW_ONLY_OBJECTS: Int = 128

    private fun intersectsAnyProjector(
        projectorFrustums: List<FrustumCuller>,
        cx: Float,
        cy: Float,
        cz: Float,
        radius: Float,
    ): Boolean {
        for (i in projectorFrustums.indices) {
            if (projectorFrustums[i].intersectsSphere(cx, cy, cz, radius)) return true
        }
        return false
    }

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
        sunShadowVolume: SunShadowCullingVolume? = null,
        projectorShadowFrustums: List<FrustumCuller> = emptyList(),
    ): SceneCullingResult {
        val maxDistSq = drawDistanceMeters * drawDistanceMeters
        val avatarVisibility = buildAvatarVisibilityFilter(
            filter,
            friendAvatarIds,
            maxAvatarDistanceMeters,
            selfLocalId,
            selfAvatarId,
            avatarOverrides,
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
            val isSelfAv = o.localId == selfLocalId
            val isAlwaysRenderAv = !isSelfAv && avatarVisibility.isAlwaysRenderAvatar(o.fullId)
            val limitDistSq = if (isSelfAv || isAlwaysRenderAv) maxDistSq else (maxAvatarDistSq ?: maxDistSq)
            if (!isIsolated && d2 > limitDistSq) {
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
                if (sunShadowVolume != null && sunShadowVolume.intersectsSphere(px, py, pz, AVATAR_FRUSTUM_RADIUS)) {
                    mask = mask or SceneDrawCandidate.PASS_SUN_SHADOW
                }
                if (intersectsAnyProjector(projectorShadowFrustums, px, py, pz, AVATAR_FRUSTUM_RADIUS)) {
                    mask = mask or SceneDrawCandidate.PASS_PROJECTOR_SHADOW
                }
                mask
            }
            val inSecondaryOnly = !inMainFrustum && visMask != 0
            val inReflectionOnly = !inMainFrustum && (visMask and SceneDrawCandidate.PASS_SECONDARY_MASK) != 0
            if (!inMainFrustum && !inSecondaryOnly) {
                val culledIds = culledAvatarIds ?: HashSet<Long>().also { culledAvatarIds = it }
                culledIds += o.localId
                culled++
                continue
            }
            if (inSecondaryOnly) {
                reflectionOnlyAvatarMasks[o.localId] = visMask
            }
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
                isAlwaysRenderAvatar = isAlwaysRenderAv,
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
                val isAlwaysRenderAtt = !isSelfAtt && avatarVisibility.isAlwaysRenderAvatar(ownerAvatar.fullId)
                val limitDistSq = if (isSelfAtt || isAlwaysRenderAtt) maxDistSq else (maxAvatarDistSq ?: maxDistSq)
                if (!isIsolated && d2 > limitDistSq) continue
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
                    isAlwaysRenderAvatar = isAlwaysRenderAtt,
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
                val effectiveAttReflOnly = attMouselookSelfHidden ||
                    (ownerReflMask != null && (ownerReflMask and SceneDrawCandidate.PASS_SECONDARY_MASK) != 0)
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
            val rawRadius = if (animeshRoot != null) {
                maxOf(rawBoundingRadius(o), rawBoundingRadius(animeshRoot))
            } else {
                rawBoundingRadius(o)
            }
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
                if (sunShadowVolume != null &&
                    (o.isAnimesh || animeshRoot != null || !sunShadowVolume.isTinyObjectRejected(rawRadius, d2)) &&
                    sunShadowVolume.intersectsSphere(cx, cy, cz, radius)
                ) {
                    mask = mask or SceneDrawCandidate.PASS_SUN_SHADOW
                }
                if (intersectsAnyProjector(projectorShadowFrustums, cx, cy, cz, radius)) {
                    mask = mask or SceneDrawCandidate.PASS_PROJECTOR_SHADOW
                }
                mask
            }
            val inSecondaryOnly = !inMainFrustum && visMask != 0
            val inReflectionOnly = !inMainFrustum && (visMask and SceneDrawCandidate.PASS_SECONDARY_MASK) != 0
            if (!inMainFrustum && !inSecondaryOnly) {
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
            val isShadowOnlyCandidate = !inMainFrustum && !inReflectionOnly
            if (!isShadowOnlyCandidate &&
                s.sizeCullEnabled &&
                (cullWorldAnimeshByScreenSize || (!o.isAnimesh && animeshRoot == null)) &&
                s.shouldSizeCull(
                    obj = o,
                    radius = rawRadius,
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
                sunShadowVolume = sunShadowVolume,
                projectorShadowFrustums = projectorShadowFrustums,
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

    private fun buildAvatarVisibilityFilter(
        filter: RenderDebugFilter,
        friendAvatarIds: Set<UUID>,
        maxAvatarDistanceMeters: Float?,
        selfLocalId: Long?,
        selfAvatarId: UUID?,
        avatarOverrides: Map<UUID, AvatarRenderOverride>,
    ): AvatarVisibilityFilter = AvatarVisibilityFilter(
        renderFriendsOnly = filter.renderFriendsOnly,
        friendAvatarIds = friendAvatarIds,
        maxAvatarDistanceMeters = maxAvatarDistanceMeters,
        isolatedLocalId = filter.isolatedLocalId,
        selfLocalId = selfLocalId,
        ownAvatarId = selfAvatarId,
        avatarOverrides = avatarOverrides,
    )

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
        sunShadowVolume: SunShadowCullingVolume? = null,
        projectorShadowFrustums: List<FrustumCuller> = emptyList(),
    ): SceneCullingResult {
        val maxDistSq = drawDistanceMeters * drawDistanceMeters
        val avatarVisibility = buildAvatarVisibilityFilter(
            filter,
            friendAvatarIds,
            maxAvatarDistanceMeters,
            selfLocalId,
            selfAvatarId,
            avatarOverrides,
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
            val isSelfAv = av.localId == selfLocalId
            val isAlwaysRenderAv = !isSelfAv && avatarVisibility.isAlwaysRenderAvatar(av.fullId)
            val limitDistSq = if (isSelfAv || isAlwaysRenderAv) maxDistSq else (maxAvatarDistSq ?: maxDistSq)
            if (d2 > limitDistSq) {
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
                if (sunShadowVolume != null && sunShadowVolume.intersectsSphere(px, py, pz, AVATAR_FRUSTUM_RADIUS)) {
                    mask = mask or SceneDrawCandidate.PASS_SUN_SHADOW
                }
                if (intersectsAnyProjector(projectorShadowFrustums, px, py, pz, AVATAR_FRUSTUM_RADIUS)) {
                    mask = mask or SceneDrawCandidate.PASS_PROJECTOR_SHADOW
                }
                mask
            }
            val inSecondaryOnly = !inMainFrustum && visMask != 0
            val inReflectionOnly = !inMainFrustum && (visMask and SceneDrawCandidate.PASS_SECONDARY_MASK) != 0
            if (!inMainFrustum && !inSecondaryOnly) {
                val culledIds = culledAvatarIds ?: HashSet<Long>().also { culledAvatarIds = it }
                culledIds += av.localId
                culled++
                culled += scene.bodyAttachmentsOf(av.localId).size
                continue
            }
            var avWt: Pair<Vec3, Quat>? = null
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
                isAlwaysRenderAvatar = isAlwaysRenderAv,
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
                    isAlwaysRenderAvatar = isAlwaysRenderAv,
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
            culler != null && (
                reflectionCuller != null ||
                    localProbeVolume != null ||
                    planarMirrorCuller != null ||
                    sunShadowVolume != null ||
                    projectorShadowFrustums.isNotEmpty()
                )
        val mainWorldIds = if (hasExtraReflectionQuery) s.mainWorldIds.apply { clear() } else null
        fun appendWorldObjectCandidate(
            o: SimObject,
            reflectionOnly: Boolean,
            visibilityMask: Int,
            sunShadowTinyFilter: SunShadowCullingVolume? = null,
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
            val rawRadius = if (animeshRoot != null) {
                maxOf(rawBoundingRadius(o), rawBoundingRadius(animeshRoot))
            } else {
                rawBoundingRadius(o)
            }
            if (sunShadowTinyFilter != null &&
                !o.isAnimesh &&
                animeshRoot == null &&
                sunShadowTinyFilter.isTinyObjectRejected(rawRadius, d2)
            ) {
                return false
            }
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
            val isShadowOnlyPass =
                (visibilityMask and SceneDrawCandidate.PASS_MAIN) == 0 &&
                    !reflectionOnly &&
                    (visibilityMask and SceneDrawCandidate.PASS_SHADOW_MASK) != 0
            if (!isShadowOnlyPass &&
                s.sizeCullEnabled &&
                (cullWorldAnimeshByScreenSize || (!o.isAnimesh && animeshRoot == null)) &&
                s.shouldSizeCull(
                    obj = o,
                    radius = rawRadius,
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
            fun recordSecondaryObjects(
                passFlag: Int,
                isReflectionPass: Boolean = true,
                sunShadowTinyFilter: SunShadowCullingVolume? = null,
            ) {
                for (o in visibleReflectionWorld) {
                    val id = o.localId
                    if (id in mainWorldIds) continue
                    val existingIdx = secondaryCandidateIndex[id]
                    if (existingIdx != null) {
                        val existing = candidates[existingIdx]
                        candidates[existingIdx] = existing.copy(
                            reflectionOnly = existing.reflectionOnly || isReflectionPass,
                            visibilityMask = existing.visibilityMask or passFlag,
                        )
                    } else {
                        val insertIdx = candidates.size
                        if (appendWorldObjectCandidate(
                                o = o,
                                reflectionOnly = isReflectionPass,
                                visibilityMask = passFlag,
                                sunShadowTinyFilter = sunShadowTinyFilter,
                            )
                        ) {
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
            if (sunShadowVolume != null && sunShadowVolume.radiusMeters > 0f) {
                visibleReflectionWorld.clear()
                scene.queryVisibleWorldObjects(
                    camX = sunShadowVolume.center.x,
                    camY = sunShadowVolume.center.y,
                    camZ = sunShadowVolume.center.z,
                    maxDistanceMeters = sunShadowVolume.radiusMeters,
                    culler = null,
                    outObjects = visibleReflectionWorld,
                    excludeCuller = culler,
                )
                recordSecondaryObjects(
                    passFlag = SceneDrawCandidate.PASS_SUN_SHADOW,
                    isReflectionPass = false,
                    sunShadowTinyFilter = sunShadowVolume,
                )
            }
            for (projIdx in projectorShadowFrustums.indices) {
                visibleReflectionWorld.clear()
                scene.queryVisibleWorldObjects(
                    camX = camX,
                    camY = camY,
                    camZ = camZ,
                    maxDistanceMeters = drawDistanceMeters,
                    culler = projectorShadowFrustums[projIdx],
                    outObjects = visibleReflectionWorld,
                    excludeCuller = culler,
                )
                recordSecondaryObjects(
                    passFlag = SceneDrawCandidate.PASS_PROJECTOR_SHADOW,
                    isReflectionPass = false,
                )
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
                sunShadowVolume = sunShadowVolume,
                projectorShadowFrustums = projectorShadowFrustums,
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
        maxShadowOnlyObjects: Int = DEFAULT_MAX_SHADOW_ONLY_OBJECTS,
    ): List<SceneDrawCandidate> {
        if (maxDrawnObjects <= 0 || candidates.isEmpty()) return emptyList()
        var hasSecondary = false
        var hasShadowOnly = false
        for (i in candidates.indices) {
            val c = candidates[i]
            if (c.reflectionOnly || (!c.isMainPass && c.hasReflectionPass)) {
                hasSecondary = true
            } else if (c.isShadowOnly) {
                hasShadowOnly = true
            }
            if (hasSecondary && hasShadowOnly) break
        }
        if (!hasSecondary && !hasShadowOnly) {
            return selectPrimaryDrawBudgetCandidates(candidates, maxDrawnObjects, minWorldGeometryShare)
        }

        val primaryCandidates = ArrayList<SceneDrawCandidate>(candidates.size)
        val secondaryCandidates = if (hasSecondary) ArrayList<SceneDrawCandidate>() else null
        val shadowOnlyCandidates = if (hasShadowOnly) ArrayList<SceneDrawCandidate>() else null
        for (i in candidates.indices) {
            val c = candidates[i]
            when {
                c.reflectionOnly || (!c.isMainPass && c.hasReflectionPass) -> secondaryCandidates?.add(c)
                c.isShadowOnly -> shadowOnlyCandidates?.add(c)
                else -> primaryCandidates += c
            }
        }
        val selectedPrimary = selectPrimaryDrawBudgetCandidates(primaryCandidates, maxDrawnObjects, minWorldGeometryShare)
        val secondaryLimit = if (secondaryCandidates != null) {
            minOf(secondaryCandidates.size, maxSecondaryReflectionObjects.coerceAtLeast(0))
        } else {
            0
        }
        val shadowOnlyLimit = if (shadowOnlyCandidates != null) {
            minOf(shadowOnlyCandidates.size, maxShadowOnlyObjects.coerceAtLeast(0))
        } else {
            0
        }
        if (secondaryLimit <= 0 && shadowOnlyLimit <= 0) return selectedPrimary

        val combined = ArrayList<SceneDrawCandidate>(selectedPrimary.size + secondaryLimit + shadowOnlyLimit)
        combined.addAll(selectedPrimary)
        if (secondaryCandidates != null) {
            for (i in 0 until secondaryLimit) {
                combined += secondaryCandidates[i]
            }
        }
        if (shadowOnlyCandidates != null) {
            for (i in 0 until shadowOnlyLimit) {
                combined += shadowOnlyCandidates[i]
            }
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
