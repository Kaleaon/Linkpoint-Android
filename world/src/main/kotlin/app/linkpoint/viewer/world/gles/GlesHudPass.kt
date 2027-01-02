package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.Matrix
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AlphaResolver
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.HudExtents
import app.linkpoint.core.scene.HudLayout
import app.linkpoint.core.scene.HudPrimPlacement
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LegacyMaterialFetcher
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.PlanarUvProjector
import app.linkpoint.core.scene.ResolvedAlphaKind
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureAnimParams
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.effectiveBaseColorTexture
import app.linkpoint.viewer.world.Geometry
import app.linkpoint.viewer.world.HudSlotLayoutState
import app.linkpoint.viewer.world.HudSyncGate
import app.linkpoint.viewer.world.LitMaterial
import app.linkpoint.viewer.world.NativeBufferPool
import app.linkpoint.viewer.world.VirtualWorldNode
import app.linkpoint.viewer.world.shared.PackedGlesMeshFace
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.SharedHudPassCoordinator
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedTextureAnimPolicy
import java.util.UUID
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Orthographic worn-HUD pass for the OpenGL ES engine: clears only the depth buffer over the
 * rendered 3D world, applies [HudLayout.fitMatrix], handles HUD taps via [HudLayout.pick], and
 * projects TalkBack [VirtualWorldNode] rectangles.
 */
internal class GlesHudPass(
    private val session: ViewerSession,
    meshes: MeshFetcher,
    sculpts: SculptFetcher,
    private val textures: GlesTextureCache,
    private val isEs3: Boolean,
    private val supportsUintIndices: Boolean = isEs3,
    private val sharedPool: SharedRenderResourcePool? = null,
    lodFactorProvider: () -> Float = { 2f },
    geometrySignature: (SimObject) -> Int = { it.params.hashCode() },
    private val uploadFacesOverride: ((SimObject, Int) -> List<GlesMeshBuffer>?)? = null,
    onHudMediaPickProvider: () -> ((PickHit) -> Unit)? = { null },
    onHudClickActionProvider: () -> ((PickHit, Int) -> Unit)? = { null },
    mediaEnabledProvider: () -> Boolean = { true },
    cameraModeProvider: () -> CameraMode = { CameraMode.ORBIT },
    showHudsInMouselookProvider: () -> Boolean = { false },
    private val materialFetcher: MaterialFetcher? = null,
    private val legacyMaterialFetcher: LegacyMaterialFetcher? = null,
    private val drawOps: GlesHudDrawOps = RealGlesHudDrawOps(),
    private val uniformUploader: GlesHudUniformUploader = RealGlesHudUniformUploader,
    private val drawMeshOverride: ((GlesProgram, GlesMeshBuffer) -> Unit)? = null,
    private val uploadPackedFace: (PackedGlesMeshFace, Boolean, Boolean) -> GlesMeshBuffer? = { packed, dynamicUsage, es3 ->
        GlesGeometryBuilder.uploadPacked(packed, dynamicUsage = dynamicUsage, isEs3 = es3)
    },
    private val uploadStaticFace: (MeshFace, Boolean, NativeBufferPool?) -> GlesMeshBuffer? = { face, es3, scratchPool ->
        GlesGeometryBuilder.uploadStatic(
            face,
            dynamicUsage = false,
            isEs3 = es3,
            scratchPool = scratchPool,
            supportsUintIndices = supportsUintIndices,
        )
    },
    passCoordinatorOverride: SharedHudPassCoordinator? = null,
) {
    private class HudMember(
        val obj: SimObject,
        val placement: HudPrimPlacement,
        val faces: List<GlesMeshBuffer>,
        val apps: List<FaceAppearance?>,
        val localMatrix: FloatArray,
        val modelMatrix: FloatArray = FloatArray(16),
    )

    private class GlesHudSlot(
        val hudId: Long,
        val members: ArrayList<HudMember> = ArrayList(),
        val spinningMembers: ArrayList<HudMember> = ArrayList(),
        val layoutState: HudSlotLayoutState = HudSlotLayoutState(),
        var placements: List<HudPrimPlacement> = emptyList(),
        var extents: HudExtents? = null,
        var fingerprint: Int = 0,
        var incomplete: Boolean = false,
        var motionDirty: Boolean = false,
        var hasPendingAssets: Boolean = false,
    )

    private val passCoordinator = passCoordinatorOverride ?: SharedHudPassCoordinator(
        session = session,
        meshes = meshes,
        sculpts = sculpts,
        lodFactorProvider = lodFactorProvider,
        geometrySignature = geometrySignature,
        onHudMediaPickProvider = onHudMediaPickProvider,
        onHudClickActionProvider = onHudClickActionProvider,
        mediaEnabledProvider = mediaEnabledProvider,
        cameraModeProvider = cameraModeProvider,
        showHudsInMouselookProvider = showHudsInMouselookProvider,
    )
    private val slots = LinkedHashMap<Long, GlesHudSlot>()
    private val orthoProj = FloatArray(16)
    private var aspect: Float = 1f
    private val syncGate = HudSyncGate()
    private val drawStateTracker = GlesHudDrawStateTracker()
    private var cachedPlan: GlesHudDrawPlan<GlesMeshBuffer>? = null
    private var lastMaterialCompletionVersion: Long = Long.MIN_VALUE
    private var lastLegacyMaterialCompletionVersion: Long = Long.MIN_VALUE
    private var pendingMotionOverflow: Boolean = false
    private var anyPendingMotionHit: Boolean = false

    private val scratchVisibleSet = HashSet<Long>()
    private val scratchDrawSlots = ArrayList<GlesHudSlot>()
    private val scratchDrawRoots = ArrayList<SimObject>()
    private val scratchDrawSlotRebuilt = ArrayList<Boolean>()
    private val scratchCandidates = ArrayList<GlesHudFaceCandidate<GlesMeshBuffer>>()
    private val scratchSyntheticMediaIds = HashSet<UUID>()
    private val angularTransformScratch = FloatArray(7)
    private val texAnimUvScratch = FloatArray(TextureAnimParams.UV_SCRATCH_SIZE)
    private var texAnimFrameCounter = 0L

    internal var planBuildCount: Int = 0
        private set
    internal var planReuseCount: Int = 0
        private set
    internal var textureAnimRefreshCount: Int = 0
        private set
    internal var angularStepCount: Int = 0
        private set
    internal var slotRebuildCount: Int = 0
        private set
    internal var resolvePbrCallCount: Int = 0
        private set

    /** Total GPU VBO/IBO bytes resident for active worn HUD face buffers. */
    @Volatile
    var estimatedGeometryBytes: Long = 0L
        private set

    val hasPendingHudAssets: Boolean
        get() = syncGate.hasPendingHudAssets

    fun markTexturesDirty() {
        cachedPlan = null
        syncGate.markTexturesDirty()
    }

    fun recordMotionDirty(motionBatch: SceneStore.MotionDirtyBatch) {
        if (motionBatch.overflowed) {
            pendingMotionOverflow = true
            return
        }
        val dirtyIds = motionBatch.localIds
        if (dirtyIds.isEmpty() || slots.isEmpty()) return
        for (i in dirtyIds.indices) {
            val dirtyId = dirtyIds[i]
            for (slot in slots.values) {
                if (slot.motionDirty) continue
                if (slot.hudId == dirtyId) {
                    slot.motionDirty = true
                    anyPendingMotionHit = true
                    continue
                }
                for (j in slot.members.indices) {
                    if (slot.members[j].obj.localId == dirtyId) {
                        slot.motionDirty = true
                        anyPendingMotionHit = true
                        break
                    }
                }
            }
        }
    }

    fun setViewport(
        width: Int,
        height: Int,
    ) {
        val nextAspect = (width.toFloat() / height.coerceAtLeast(1)).coerceAtLeast(0.1f)
        if (nextAspect != aspect) {
            aspect = nextAspect
            cachedPlan = null
        }
        Matrix.orthoM(orthoProj, 0, -aspect, aspect, -1f, 1f, -10f, 10f)
    }

    @Volatile
    var pbrMaterialsEnabled: Boolean = true

    private fun resolvePbr(
        obj: SimObject,
        faceIndex: Int,
        requestFetch: Boolean,
    ): ResolvedPbr? {
        if (!pbrMaterialsEnabled) return null
        resolvePbrCallCount++
        val matId = obj.materialIds.getOrNull(faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
        val matOverride = session.scene.overridesFor(obj.localId)?.get(faceIndex)
        if (matId == null && matOverride == null) return null
        val fetched = if (matId != null) {
            if (requestFetch) materialFetcher?.request(matId)
            materialFetcher?.peek(matId)
        } else {
            null
        }
        return ResolvedPbr.resolve(fetched, matOverride)
    }

    /** Record all texture UUIDs currently bound to displayed HUD prim faces. */
    fun collectActiveTextures(out: MutableSet<UUID>) {
        for (slot in slots.values) {
            for (m in slot.members) {
                val liveObj = session.scene.get(m.obj.localId) ?: m.obj
                for (i in m.faces.indices) {
                    val buf = m.faces[i]
                    val app = liveObj.textures?.face(buf.faceIndex) ?: m.apps.getOrNull(i)
                    val mediaId = liveObj.mediaTextureIds.getOrNull(buf.faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
                    val pbr = resolvePbr(liveObj, buf.faceIndex, requestFetch = false)
                    GlesHudDrawPlanner.preloadTextureId(app, mediaId, pbr)?.let { out += it }
                    GlesHudDrawPlanner.preloadEmissiveTextureId(pbr)?.let { out += it }
                }
            }
        }
    }

    fun syncAndDraw(
        program: GlesProgram?,
        visibleHudIds: List<Long>,
        transformFor: (Long) -> app.linkpoint.viewer.world.HudLayoutTransform,
        elapsedSeconds: Float = 0f,
        nowNanos: Long = 0L,
        structuralVersion: Long = session.scene.structuralVersion,
        hudStateRevision: Long = 0L,
        materialCompletionVersion: Long = materialFetcher?.completionVersion ?: 0L,
        legacyMaterialCompletionVersion: Long = legacyMaterialFetcher?.completionVersion ?: 0L,
        motionBatch: SceneStore.MotionDirtyBatch = SceneStore.MotionDirtyBatch.EMPTY,
        mediaFrameCreated: Boolean = false,
        allowStreamPoll: Boolean = false,
        counters: GlesFrameCounters? = null,
        hudTextureAnimStepDivisor: Int = SharedTextureAnimPolicy.HUD_FULL_STEP_DIVISOR,
    ): Boolean {
        if (visibleHudIds.isEmpty()) {
            val hadSlots = slots.isNotEmpty()
            if (hadSlots) {
                clearMembers()
            } else {
                cachedPlan = null
            }
            pendingMotionOverflow = false
            anyPendingMotionHit = false
            lastMaterialCompletionVersion = materialCompletionVersion
            lastLegacyMaterialCompletionVersion = legacyMaterialCompletionVersion
            syncGate.recordIdleEmpty(structuralVersion, hudStateRevision, aspect)
            return hadSlots
        }

        recordMotionDirty(motionBatch)
        if (materialCompletionVersion != lastMaterialCompletionVersion ||
            legacyMaterialCompletionVersion != lastLegacyMaterialCompletionVersion
        ) {
            lastMaterialCompletionVersion = materialCompletionVersion
            lastLegacyMaterialCompletionVersion = legacyMaterialCompletionVersion
            cachedPlan = null
            syncGate.markTexturesDirty()
        }

        val motionOverflow = pendingMotionOverflow
        val anyMotionHit = anyPendingMotionHit
        pendingMotionOverflow = false
        anyPendingMotionHit = false

        val shouldRun = syncGate.shouldRunSync(
            structuralVersion = structuralVersion,
            hudStateRevision = hudStateRevision,
            aspect = aspect,
            mediaFrameCreated = mediaFrameCreated,
            allowStreamPoll = allowStreamPoll,
            motionOverflow = motionOverflow,
            anyMotionHit = anyMotionHit,
        )
        val existingPlan = cachedPlan
        val effectiveNowNanos = if (nowNanos > 0L) nowNanos else session.scene.currentTimeNanos()
        if (!shouldRun && existingPlan != null) {
            if (program != null) {
                if (existingPlan.hasTextureAnim) {
                    val frameIdx = texAnimFrameCounter++
                    val updated = GlesHudDrawPlanner.refreshAnimatedUvsCounting(
                        plan = existingPlan,
                        elapsedSeconds = elapsedSeconds,
                        nowNanos = nowNanos,
                        uvScratch = texAnimUvScratch,
                        frameIndex = frameIdx,
                        stepDivisor = hudTextureAnimStepDivisor,
                    )
                    if (updated > 0) {
                        textureAnimRefreshCount++
                    }
                }
                stepSpinningSlots(effectiveNowNanos)
                planReuseCount++
                if (existingPlan.opaque.isNotEmpty() || existingPlan.blended.isNotEmpty()) {
                    executeDrawPlan(program, existingPlan, drawOps, counters)
                }
            }
            return false
        }

        var snapshotsDirty = syncGate.hudStateChanged && visibleHudIds != syncGate.lastVisibleIds
        if (syncGate.hudStateChanged || syncGate.structuralChanged || existingPlan == null) {
            scratchVisibleSet.clear()
            for (i in visibleHudIds.indices) {
                val _ = scratchVisibleSet.add(visibleHudIds[i])
            }
            val iter = slots.entries.iterator()
            while (iter.hasNext()) {
                val (id, slot) = iter.next()
                if (id !in scratchVisibleSet || session.scene.get(id) == null) {
                    destroySlotMembers(slot)
                    iter.remove()
                    snapshotsDirty = true
                }
            }
            scratchVisibleSet.clear()
        }

        clearScratchLists()
        for (i in visibleHudIds.indices) {
            val id = visibleHudIds[i]
            val rootObj = session.scene.get(id) ?: continue
            val existing = slots[id]
            val slotExisted = existing != null
            val slot = existing ?: run {
                snapshotsDirty = true
                GlesHudSlot(id).also { slots[id] = it }
            }
            val slotMotionDirty = slot.motionDirty
            slot.motionDirty = false

            var slotRebuilt = false
            if (syncGate.shouldInspectSlotStructure(
                    slotExisted = slotExisted,
                    slotIncomplete = slot.incomplete,
                    slotHasExtents = slot.extents != null,
                    slotMotionDirty = slotMotionDirty,
                )
            ) {
                val ms = session.scene.members(rootObj)
                val fp = passCoordinator.fingerprint(rootObj, ms)
                if (fp != slot.fingerprint || slot.incomplete || slot.extents == null) {
                    rebuildSlot(slot, rootObj, ms, fp)
                    slotRebuilt = true
                    snapshotsDirty = true
                }
            }
            if (slot.extents != null && slot.members.isNotEmpty()) {
                val _ = scratchDrawSlots.add(slot)
                val _ = scratchDrawRoots.add(rootObj)
                val _ = scratchDrawSlotRebuilt.add(slotRebuilt)
            }
        }

        if (snapshotsDirty) {
            passCoordinator.publishSnapshots(visibleHudIds) { id ->
                slots[id]?.let { it.placements to it.extents }
            }
        }
        if (program == null) {
            cachedPlan = null
            clearScratchLists()
            return snapshotsDirty
        }
        if (scratchDrawSlots.isEmpty()) {
            var anyPending = false
            for (slot in slots.values) {
                if (slot.incomplete) {
                    anyPending = true
                    break
                }
            }
            cachedPlan = EMPTY_DRAW_PLAN
            val visibleSnapshot = if (visibleHudIds == syncGate.lastVisibleIds) {
                syncGate.lastVisibleIds
            } else {
                ArrayList(visibleHudIds)
            }
            syncGate.finishSync(
                structuralVersion = structuralVersion,
                hudStateRevision = hudStateRevision,
                aspect = aspect,
                visibleIds = visibleSnapshot,
                anyPendingHudAssets = anyPending,
            )
            clearScratchLists()
            return snapshotsDirty
        }

        // Pre-upload HUD textures into GL before clearing depth or drawing any HUD face:
        // single merged pass updates slot layout/member matrices, resolves PBR once per face,
        // enqueues missing HUD textures, and collects draw candidates.
        var queuedHudTextures = false
        var anyPendingHudAssets = false
        for (orderIndex in scratchDrawSlots.indices) {
            val slot = scratchDrawSlots[orderIndex]
            val rootObj = scratchDrawRoots[orderIndex]
            val slotRebuilt = scratchDrawSlotRebuilt[orderIndex]
            val ext = slot.extents ?: continue
            val transform = transformFor(slot.hudId)
            val updatedFit = slot.layoutState.updateIfNeeded(
                extents = ext,
                transform = transform,
                attachmentPoint = rootObj.attachmentPoint,
                aspect = aspect,
                orderIndex = orderIndex,
                maxDepth = SharedHudPassCoordinator.HUD_LAYER_MAX_DEPTH,
            )
            val fit = slot.layoutState.fitMatrixScratch
            val needMatrixUpdate = updatedFit != null || slotRebuilt
            var slotHasPending = slot.incomplete
            if (slot.spinningMembers.isNotEmpty()) {
                stepSpinningSlotMembers(slot, rootObj, effectiveNowNanos)
            }

            for (mIdx in slot.members.indices) {
                val m = slot.members[mIdx]
                val liveObj = session.scene.get(m.obj.localId) ?: m.obj
                if (needMatrixUpdate) {
                    multiplyMat4Into(m.modelMatrix, fit, m.localMatrix)
                }
                val viewZ = m.modelMatrix[14]
                for (fIdx in m.faces.indices) {
                    val buf = m.faces[fIdx]
                    val app = liveObj.textures?.face(buf.faceIndex) ?: m.apps.getOrNull(fIdx)
                    val mediaId = liveObj.mediaTextureIds.getOrNull(buf.faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
                    val matId = liveObj.materialIds.getOrNull(buf.faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
                    val pbr = resolvePbr(liveObj, buf.faceIndex, requestFetch = true)
                    if (matId != null && materialFetcher?.peek(matId) == null) {
                        slotHasPending = true
                    }
                    val legacyMatId = app?.materialId?.takeUnless { it == FaceAppearance.NULL_ID }
                    val localLegacyMat = session.scene.localLegacyMaterialsFor(liveObj.localId)?.get(buf.faceIndex)
                    val legacyMat = if (localLegacyMat != null) {
                        localLegacyMat
                    } else if (legacyMatId != null) {
                        legacyMaterialFetcher?.request(legacyMatId)
                        val peeked = legacyMaterialFetcher?.peek(legacyMatId)
                        if (peeked == null && legacyMaterialFetcher != null &&
                            legacyMaterialFetcher.isPending(legacyMatId)
                        ) {
                            slotHasPending = true
                        }
                        peeked
                    } else {
                        null
                    }
                    var activeMediaId: UUID? = null
                    if (mediaId != null) {
                        val _ = scratchSyntheticMediaIds.add(mediaId)
                        if (textures.getResidentMedia(mediaId) != null) {
                            activeMediaId = mediaId
                        } else {
                            slotHasPending = true
                        }
                    }
                    val texId = GlesHudDrawPlanner.preloadTextureId(app, activeMediaId, pbr)
                    if (texId != null &&
                        GlesHudDrawPlanner.shouldEnqueuePreload(texId, activeMediaId) &&
                        !textures.isResidentFull(texId)
                    ) {
                        textures.enqueuePriority(
                            id = texId,
                            priorityTier = PriorityTextureLoadQueue.TIER_OTHER_AVATAR_OR_HUD,
                            distanceSq = 0f,
                            highPriority = true,
                        )
                        queuedHudTextures = true
                        slotHasPending = true
                    }
                    val emissiveTexId = GlesHudDrawPlanner.preloadEmissiveTextureId(pbr)
                    if (emissiveTexId != null &&
                        GlesHudDrawPlanner.shouldEnqueuePreload(emissiveTexId, activeMediaId) &&
                        !textures.isResidentFull(emissiveTexId)
                    ) {
                        textures.enqueuePriority(
                            id = emissiveTexId,
                            priorityTier = PriorityTextureLoadQueue.TIER_OTHER_AVATAR_OR_HUD,
                            distanceSq = 0f,
                            highPriority = true,
                        )
                        queuedHudTextures = true
                        slotHasPending = true
                    }
                    val mediaImpl = if (activeMediaId != null) {
                        liveObj.fullId?.let { session.mediaImplFor(it, buf.faceIndex) }
                    } else {
                        null
                    }
                    val mediaEntry = if (activeMediaId != null) liveObj.mediaEntries.getOrNull(buf.faceIndex) else null
                    val _ = scratchCandidates.add(
                        GlesHudFaceCandidate(
                            orderIndex = orderIndex,
                            viewZ = viewZ,
                            modelMatrix = m.modelMatrix,
                            mesh = buf,
                            appearance = app,
                            faceIndex = buf.faceIndex,
                            textureAnim = liveObj.textureAnim,
                            textureAnimStartNanos = liveObj.textureAnimStartNanos,
                            mediaTextureId = activeMediaId,
                            mediaAutoScale = mediaImpl?.autoScale ?: mediaEntry?.autoScale ?: false,
                            mediaWidthPx = mediaImpl?.widthPx ?: mediaEntry?.widthPx ?: 0,
                            mediaHeightPx = mediaImpl?.heightPx ?: mediaEntry?.heightPx ?: 0,
                            pbr = pbr,
                            legacyMaterial = legacyMat,
                            localId = liveObj.localId,
                        ),
                    )
                }
            }
            slot.hasPendingAssets = slotHasPending
            if (slotHasPending) {
                anyPendingHudAssets = true
            }
        }
        if (!anyPendingHudAssets) {
            for (slot in slots.values) {
                if (slot.incomplete) {
                    anyPendingHudAssets = true
                    break
                }
            }
        }
        if (queuedHudTextures && textures.canAcceptForegroundUpload()) {
            val _ = textures.drainPriorityQueueAndCollectUploaded(maxItems = 6)
        }

        val planTextureDirtyGen = syncGate.textureDirtyGeneration
        var plan = GlesHudDrawPlanner.plan(
            candidates = scratchCandidates,
            whiteTextureId = textures.whiteTextureId,
            resolveTexture = { texId ->
                if (texId in scratchSyntheticMediaIds) {
                    textures.getResidentMedia(texId)
                } else {
                    textures.get(texId, highPriority = true)
                }
            },
            elapsedSeconds = elapsedSeconds,
            nowNanos = nowNanos,
            uvScratch = texAnimUvScratch,
        )
        if (syncGate.textureDirtyGeneration != planTextureDirtyGen) {
            plan = GlesHudDrawPlanner.plan(
                candidates = scratchCandidates,
                whiteTextureId = textures.whiteTextureId,
                resolveTexture = { texId ->
                    if (texId in scratchSyntheticMediaIds) {
                        textures.getResidentMedia(texId)
                    } else {
                        textures.peekResident(texId)
                    }
                },
                elapsedSeconds = elapsedSeconds,
                nowNanos = nowNanos,
                uvScratch = texAnimUvScratch,
            )
            cachedPlan = null
        } else {
            cachedPlan = plan
        }
        planBuildCount++
        clearScratchLists()

        val visibleSnapshot = if (visibleHudIds == syncGate.lastVisibleIds) {
            syncGate.lastVisibleIds
        } else {
            ArrayList(visibleHudIds)
        }
        syncGate.finishSync(
            structuralVersion = structuralVersion,
            hudStateRevision = hudStateRevision,
            aspect = aspect,
            visibleIds = visibleSnapshot,
            anyPendingHudAssets = anyPendingHudAssets,
            observedTextureDirtyGeneration = planTextureDirtyGen,
        )
        if (plan.opaque.isNotEmpty() || plan.blended.isNotEmpty()) {
            executeDrawPlan(program, plan, drawOps, counters)
        }
        return snapshotsDirty
    }

    private fun clearScratchLists() {
        scratchDrawSlots.clear()
        scratchDrawRoots.clear()
        scratchDrawSlotRebuilt.clear()
        scratchCandidates.clear()
        scratchSyntheticMediaIds.clear()
    }

    private fun executeDrawPlan(
        program: GlesProgram,
        plan: GlesHudDrawPlan<GlesMeshBuffer>,
        ops: GlesHudDrawOps,
        counters: GlesFrameCounters? = null,
    ) {
        GlesHudDrawPlanner.execute(
            plan = plan,
            ops = ops,
            onPrepareProgram = {
                drawStateTracker.reset()
                program.use()
                if (program.uOrthoProjLoc >= 0) {
                    GLES20.glUniformMatrix4fv(program.uOrthoProjLoc, 1, false, orthoProj, 0)
                }
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                if (program.uTexLoc >= 0) {
                    GLES20.glUniform1i(program.uTexLoc, 0)
                }
                val emissiveMapLoc = program.uniform("uEmissiveMap")
                if (emissiveMapLoc >= 0) {
                    GLES20.glUniform1i(emissiveMapLoc, 1)
                }
            },
            onDrawCommand = { cmd ->
                drawStateTracker.applyCommand(program, cmd, uniformUploader)
                val meshDrawer = drawMeshOverride
                if (meshDrawer != null) {
                    meshDrawer(program, cmd.mesh)
                } else {
                    GlesGeometryBuilder.drawMesh(program, cmd.mesh)
                }
                counters?.recordIndexedTriangles(cmd.mesh.indexCount)
            },
        )
    }

    fun pickAt(
        visibleHudIds: List<Long>,
        transformFor: (Long) -> app.linkpoint.viewer.world.HudLayoutTransform,
        x: Float,
        y: Float,
        viewWidth: Int,
        viewHeight: Int,
    ): app.linkpoint.viewer.world.HudPickHit? = passCoordinator.pickAt(visibleHudIds, transformFor, x, y, viewWidth, viewHeight)

    fun pickHud(
        hudRootId: Long,
        transform: app.linkpoint.viewer.world.HudLayoutTransform,
        x: Float,
        y: Float,
        viewWidth: Int,
        viewHeight: Int,
        targetLocalId: Long? = null,
    ): app.linkpoint.viewer.world.HudPickHit? = passCoordinator.pickHud(hudRootId, transform, x, y, viewWidth, viewHeight, targetLocalId)

    fun onTap(
        visibleHudIds: List<Long>,
        transformFor: (Long) -> app.linkpoint.viewer.world.HudLayoutTransform,
        x: Float,
        y: Float,
        viewWidth: Int,
        viewHeight: Int,
    ): app.linkpoint.viewer.world.shared.HudTapOutcome = passCoordinator.onTap(visibleHudIds, transformFor, x, y, viewWidth, viewHeight)

    fun virtualNodes(
        visibleHudIds: List<Long>,
        transformFor: (Long) -> app.linkpoint.viewer.world.HudLayoutTransform,
        viewWidth: Int,
        viewHeight: Int,
    ): List<VirtualWorldNode> = passCoordinator.virtualNodes(visibleHudIds, transformFor, viewWidth, viewHeight)

    fun projectedHoverLabels(
        visibleHudIds: List<Long>,
        transformFor: (Long) -> app.linkpoint.viewer.world.HudLayoutTransform,
        viewWidth: Int,
        viewHeight: Int,
    ): List<ProjectedWorldLabel> = passCoordinator.projectedHoverLabels(visibleHudIds, transformFor, viewWidth, viewHeight)

    /**
     * Trigger a HUD touch on [localId] from an accessibility `ACTION_CLICK` or focused HUD activation,
     * preferring exact ray-picked face/UV/ST coordinates at `(centerX, centerY)` and falling back to
     * center UV when mesh geometry is still streaming or hollow at center (parity with `HudRenderer`).
     */
    fun activateVirtualPrim(
        visibleHudIds: List<Long>,
        transformFor: (Long) -> app.linkpoint.viewer.world.HudLayoutTransform,
        localId: Long,
        centerX: Float,
        centerY: Float,
        viewWidth: Int,
        viewHeight: Int,
    ): Boolean = passCoordinator.activateVirtualPrim(
        visibleIds = visibleHudIds,
        transformFor = transformFor,
        localId = localId,
        centerX = centerX,
        centerY = centerY,
        viewWidth = viewWidth,
        viewHeight = viewHeight,
    )

    private fun stepSpinningSlots(nowNanos: Long) {
        for (slot in slots.values) {
            if (slot.spinningMembers.isEmpty() || slot.extents == null) continue
            val rootObj = session.scene.get(slot.hudId) ?: continue
            stepSpinningSlotMembers(slot, rootObj, nowNanos)
        }
    }

    private fun stepSpinningSlotMembers(slot: GlesHudSlot, rootObj: SimObject, nowNanos: Long) {
        val fit = slot.layoutState.fitMatrixScratch
        val spinning = slot.spinningMembers
        var updatedAny = false
        for (i in spinning.indices) {
            val m = spinning[i]
            val liveObj = session.scene.get(m.obj.localId) ?: m.obj
            if (!session.scene.interpolatedRelativeTransformInto(
                    o = liveObj,
                    root = rootObj,
                    out = angularTransformScratch,
                    offset = 0,
                    nowNanos = nowNanos,
                )
            ) {
                continue
            }
            val _ = Geometry.transform(
                angularTransformScratch[0],
                angularTransformScratch[1],
                angularTransformScratch[2],
                angularTransformScratch[3],
                angularTransformScratch[4],
                angularTransformScratch[5],
                angularTransformScratch[6],
                kotlin.math.abs(liveObj.scale.x),
                kotlin.math.abs(liveObj.scale.y),
                kotlin.math.abs(liveObj.scale.z),
                out = m.localMatrix,
            )
            multiplyMat4Into(m.modelMatrix, fit, m.localMatrix)
            updatedAny = true
        }
        if (updatedAny) {
            angularStepCount++
        }
    }

    private fun multiplyMat4Into(out: FloatArray, lhs: FloatArray, rhs: FloatArray) {
        for (col in 0 until 4) {
            val c4 = col * 4
            val r0 = rhs[c4]
            val r1 = rhs[c4 + 1]
            val r2 = rhs[c4 + 2]
            val r3 = rhs[c4 + 3]
            out[c4] = lhs[0] * r0 + lhs[4] * r1 + lhs[8] * r2 + lhs[12] * r3
            out[c4 + 1] = lhs[1] * r0 + lhs[5] * r1 + lhs[9] * r2 + lhs[13] * r3
            out[c4 + 2] = lhs[2] * r0 + lhs[6] * r1 + lhs[10] * r2 + lhs[14] * r3
            out[c4 + 3] = lhs[3] * r0 + lhs[7] * r1 + lhs[11] * r2 + lhs[15] * r3
        }
    }

    private fun rebuildSlot(slot: GlesHudSlot, rootObj: SimObject, ms: List<SimObject>, fp: Int) {
        destroySlotMembers(slot)
        slotRebuildCount++
        slot.fingerprint = fp
        slot.incomplete = false
        val pls = ms.mapNotNull { o ->
            session.scene.relativeTransform(o, rootObj)?.let { (p, r) -> HudPrimPlacement(o, p, r) }
        }
        slot.placements = pls
        slot.extents = HudLayout.extents(pls)
        for (p in pls) {
            val mask = Geometry.mirrorMask(p.obj.scale.x, p.obj.scale.y, p.obj.scale.z)
            val uploaded = uploadHudFaces(p.obj, mask)
            if (uploaded == null) {
                if (!passCoordinator.isPermanentAssetFailure(p.obj)) slot.incomplete = true
                continue
            }
            if (uploaded.isEmpty()) continue
            val m = Geometry.transform(
                p.position.x, p.position.y, p.position.z,
                p.rotation.x, p.rotation.y, p.rotation.z, p.rotation.w,
                kotlin.math.abs(p.obj.scale.x), kotlin.math.abs(p.obj.scale.y), kotlin.math.abs(p.obj.scale.z),
            )
            val member = HudMember(
                obj = p.obj,
                placement = p,
                faces = uploaded,
                apps = uploaded.map { p.obj.textures?.face(it.faceIndex) },
                localMatrix = m,
            )
            val _ = slot.members.add(member)
            if (session.scene.hasActiveRelativeKinematics(p.obj, rootObj)) {
                val _ = slot.spinningMembers.add(member)
            }
            for (f in uploaded) {
                estimatedGeometryBytes += f.estimatedGpuBytes()
            }
        }
    }

    private fun destroySlotMembers(slot: GlesHudSlot) {
        for (m in slot.members) {
            val liveObj = session.scene.get(m.obj.localId) ?: m.obj
            for (i in m.faces.indices) {
                val buf = m.faces[i]
                val app = liveObj.textures?.face(buf.faceIndex) ?: m.apps.getOrNull(i)
                val mediaId = liveObj.mediaTextureIds.getOrNull(buf.faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
                GlesHudDrawPlanner.preloadTextureId(app, mediaId)?.let { textures.touch(it) }
            }
            for (f in m.faces) {
                estimatedGeometryBytes = (estimatedGeometryBytes - f.estimatedGpuBytes()).coerceAtLeast(0L)
                f.destroy()
            }
        }
        slot.members.clear()
        slot.spinningMembers.clear()
        slot.placements = emptyList()
        slot.extents = null
        slot.incomplete = false
        slot.motionDirty = false
        slot.hasPendingAssets = false
        slot.layoutState.invalidate()
    }

    private fun uploadHudFaces(o: SimObject, mask: Int): List<GlesMeshBuffer>? {
        uploadFacesOverride?.let { return it(o, mask) }
        val s = o.sculpt
        val planarKey = if (!o.isAvatar && o.pcode == PCode.PRIM) {
            PlanarUvProjector.cacheKey(o.textures, o.scale)
        } else {
            null
        }
        val sharedKey: SharedGeometryKey? =
            when {
                s != null && s.kind == SculptKind.MESH -> {
                    SharedGeometryKey.Mesh(s.assetId, passCoordinator.selectMeshLodName(o), mask, planarKey)
                }

                s != null -> {
                    SharedGeometryKey.Sculpt(s.assetId, s.type, mask, planarKey = planarKey)
                }

                o.pcode == PCode.PRIM -> {
                    SharedGeometryKey.Prim(o.params, mask, planarKey = planarKey)
                }

                PCode.isFoliage(o.pcode) -> {
                    val species = FoliageMeshGenerator.normalizedSpeciesId(o.pcode, o.treeSpecies)
                    SharedGeometryKey.Foliage(o.pcode, species, detailTier = 2, mirrorMask = mask)
                }

                else -> {
                    null
                }
            }
        val pool = sharedPool
        if (pool != null && sharedKey != null) {
            val entry = pool.getGeometry(sharedKey)
            if (entry != null) {
                val packed = entry.currentGlesPacked()
                if (packed != null &&
                    packed.all {
                        (it.vertexCount <= GlesGeometryBuilder.MAX_USHORT_VERTICES && !it.useUintIndices) ||
                            (it.useUintIndices && supportsUintIndices)
                    }
                ) {
                    pool.recordPackedHit()
                    val uploaded = packed.mapNotNull { uploadPackedFace(it, false, isEs3) }
                    pool.consumeGeometryAfterGpuUpload(sharedKey, keepCpuFacesForSkinning = false)
                    return uploaded
                }
                if (pool.isBackendSwapPinned) {
                    val rebuiltPacked =
                        entry.faces.flatMap {
                            GlesGeometryBuilder.packStaticFaces(it, isEs3 = isEs3, supportsUintIndices = supportsUintIndices)
                        }
                    pool.attachGlesPacked(sharedKey, entry.faces, rebuiltPacked)
                    return rebuiltPacked.mapNotNull { uploadPackedFace(it, false, isEs3) }
                }
                val uploaded =
                    entry.faces
                        .flatMap { GlesGeometryBuilder.prepareFacesForUpload(it, supportsUintIndices) }
                        .mapNotNull { uploadStaticFace(it, isEs3, pool.geometryScratchPool) }
                pool.consumeGeometryAfterGpuUpload(sharedKey, keepCpuFacesForSkinning = false)
                return uploaded
            }
        }
        val faces =
            if (!o.isAvatar && o.pcode == PCode.PRIM && mask != 0) {
                val rawFaces = passCoordinator.rawCpuFacesFor(o) ?: return null
                val mirrored = rawFaces.map { Geometry.mirrorFace(it, mask) }
                PlanarUvProjector.applyIfNeeded(mirrored, o.scale, o.textures)
            } else {
                val rawFaces = passCoordinator.cpuFacesFor(o) ?: return null
                if (mask != 0) rawFaces.map { Geometry.mirrorFace(it, mask) } else rawFaces
            }
        if (pool != null && sharedKey != null && pool.isBackendSwapPinned) {
            val packed =
                faces.flatMap {
                    GlesGeometryBuilder.packStaticFaces(it, isEs3 = isEs3, supportsUintIndices = supportsUintIndices)
                }
            pool.putGeometry(sharedKey, faces, glesPacked = packed)
            return packed.mapNotNull { uploadPackedFace(it, false, isEs3) }
        }
        return faces
            .flatMap { GlesGeometryBuilder.prepareFacesForUpload(it, supportsUintIndices) }
            .mapNotNull { uploadStaticFace(it, isEs3, pool?.geometryScratchPool) }
    }

    fun clearMembers() {
        for (slot in slots.values) destroySlotMembers(slot)
        slots.clear()
        estimatedGeometryBytes = 0L
        cachedPlan = null
        pendingMotionOverflow = false
        anyPendingMotionHit = false
        clearScratchLists()
        passCoordinator.clearSnapshots()
        syncGate.markTexturesDirty()
    }

    /**
     * Drop all cached GL handles and draw plans without issuing `glDelete*` calls after
     * `EGL_CONTEXT_LOST`.
     */
    fun handleContextLost() {
        for (slot in slots.values) {
            slot.members.clear()
            slot.placements = emptyList()
            slot.extents = null
            slot.incomplete = false
            slot.motionDirty = false
            slot.hasPendingAssets = false
            slot.layoutState.invalidate()
        }
        slots.clear()
        estimatedGeometryBytes = 0L
        cachedPlan = null
        pendingMotionOverflow = false
        anyPendingMotionHit = false
        clearScratchLists()
        passCoordinator.clearSnapshots()
        syncGate.markTexturesDirty()
    }

    fun destroy() = clearMembers()

    companion object {
        private val EMPTY_DRAW_PLAN = GlesHudDrawPlan<GlesMeshBuffer>(
            opaque = emptyList(),
            blended = emptyList(),
        )
    }
}

internal data class GlesHudFaceCandidate<T>(
    val orderIndex: Int,
    val viewZ: Float,
    val modelMatrix: FloatArray,
    val mesh: T,
    val appearance: FaceAppearance?,
    val faceIndex: Int = 0,
    val textureAnim: TextureAnimParams? = null,
    val textureAnimStartNanos: Long = 0L,
    val mediaTextureId: UUID? = null,
    val mediaAutoScale: Boolean = false,
    val mediaWidthPx: Int = 0,
    val mediaHeightPx: Int = 0,
    val pbr: ResolvedPbr? = null,
    val legacyMaterial: LegacyMaterial? = null,
    val localId: Long = 0L,
)

internal data class GlesHudDrawCommand<T>(
    val orderIndex: Int,
    val viewZ: Float,
    val modelMatrix: FloatArray,
    val mesh: T,
    val glTextureId: Int,
    val r: Float,
    val g: Float,
    val b: Float,
    val a: Float,
    var repeatU: Float,
    var repeatV: Float,
    var offsetU: Float,
    var offsetV: Float,
    var rotation: Float,
    val alphaCutoff: Float,
    val textureFlipY: Boolean = false,
    val khrBase: TextureTransform? = null,
    var uvCos: Float = if (rotation != 0f) cos(rotation) else 1f,
    var uvSin: Float = if (rotation != 0f) sin(rotation) else 0f,
    val khrCos: Float = khrBase?.rotation?.takeIf { it != 0f }?.let { cos(it) } ?: 1f,
    val khrSin: Float = khrBase?.rotation?.takeIf { it != 0f }?.let { sin(it) } ?: 0f,
    val baseAppearance: FaceAppearance? = null,
    val faceIndex: Int = 0,
    val textureAnim: TextureAnimParams? = null,
    val textureAnimStartNanos: Long = 0L,
    val emissiveGlTextureId: Int = 0,
    val emissiveFlipY: Boolean = false,
    val emissiveR: Float = 0f,
    val emissiveG: Float = 0f,
    val emissiveB: Float = 0f,
    val khrEmissive: TextureTransform? = null,
    val khrEmissiveCos: Float = khrEmissive?.rotation?.takeIf { it != 0f }?.let { cos(it) } ?: 1f,
    val khrEmissiveSin: Float = khrEmissive?.rotation?.takeIf { it != 0f }?.let { sin(it) } ?: 0f,
    val glow: Float = 0f,
    val blendAlpha: Boolean = false,
    val localId: Long = 0L,
)

internal data class GlesHudDrawPlan<T>(
    val opaque: List<GlesHudDrawCommand<T>>,
    val blended: List<GlesHudDrawCommand<T>>,
    val animatedCommands: List<GlesHudDrawCommand<T>> = emptyList(),
) {
    val hasTextureAnim: Boolean
        get() = animatedCommands.isNotEmpty()
}

internal interface GlesHudDrawOps {
    fun clearDepthBuffer()
    fun enableDepthTest()
    fun disableCullFace()
    fun depthMask(flag: Boolean)
    fun enableBlend()
    fun disableBlend()
    fun blendFuncSrcAlphaOneMinusSrcAlpha()
    fun bindTexture2d(glTextureId: Int)
}

internal interface GlesHudUniformUploader {
    fun bindTexture2d(glTextureId: Int)
    fun bindEmissiveTexture2d(glTextureId: Int)
    fun uniformModelMatrix(loc: Int, matrix: FloatArray)
    fun uniformTexFlipY(loc: Int, value: Float)
    fun uniformEmissiveFlipY(loc: Int, value: Float)
    fun uniformColor(loc: Int, r: Float, g: Float, b: Float, a: Float)
    fun uniformUvTransform(loc: Int, repeatU: Float, repeatV: Float, offsetU: Float, offsetV: Float)
    fun uniformUvRot(loc: Int, cosVal: Float, sinVal: Float)
    fun uniformAlphaCutoff(loc: Int, value: Float)
    fun uniformBlendAlpha(loc: Int, value: Float)
    fun uniformKhrBaseXform(loc: Int, offsetU: Float, offsetV: Float, scaleU: Float, scaleV: Float)
    fun uniformKhrBaseRot(loc: Int, cosVal: Float, sinVal: Float)
    fun uniformEmissiveFactor(loc: Int, r: Float, g: Float, b: Float)
    fun uniformKhrEmissiveXform(loc: Int, offsetU: Float, offsetV: Float, scaleU: Float, scaleV: Float)
    fun uniformKhrEmissiveRot(loc: Int, cosVal: Float, sinVal: Float)
    fun uniformGlow(loc: Int, value: Float)
}

private object RealGlesHudUniformUploader : GlesHudUniformUploader {
    override fun bindTexture2d(glTextureId: Int) = GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glTextureId)
    override fun bindEmissiveTexture2d(glTextureId: Int) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glTextureId)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    }
    override fun uniformModelMatrix(loc: Int, matrix: FloatArray) = GLES20.glUniformMatrix4fv(loc, 1, false, matrix, 0)
    override fun uniformTexFlipY(loc: Int, value: Float) = GLES20.glUniform1f(loc, value)
    override fun uniformEmissiveFlipY(loc: Int, value: Float) = GLES20.glUniform4f(loc, 0f, 0f, value, 0f)
    override fun uniformColor(loc: Int, r: Float, g: Float, b: Float, a: Float) = GLES20.glUniform4f(loc, r, g, b, a)
    override fun uniformUvTransform(loc: Int, repeatU: Float, repeatV: Float, offsetU: Float, offsetV: Float) = GLES20.glUniform4f(loc, repeatU, repeatV, offsetU, offsetV)
    override fun uniformUvRot(loc: Int, cosVal: Float, sinVal: Float) = GLES20.glUniform2f(loc, cosVal, sinVal)
    override fun uniformAlphaCutoff(loc: Int, value: Float) = GLES20.glUniform1f(loc, value)
    override fun uniformBlendAlpha(loc: Int, value: Float) = GLES20.glUniform1f(loc, value)
    override fun uniformKhrBaseXform(loc: Int, offsetU: Float, offsetV: Float, scaleU: Float, scaleV: Float) = GLES20.glUniform4f(loc, offsetU, offsetV, scaleU, scaleV)
    override fun uniformKhrBaseRot(loc: Int, cosVal: Float, sinVal: Float) = GLES20.glUniform2f(loc, cosVal, sinVal)
    override fun uniformEmissiveFactor(loc: Int, r: Float, g: Float, b: Float) = GLES20.glUniform3f(loc, r, g, b)
    override fun uniformKhrEmissiveXform(loc: Int, offsetU: Float, offsetV: Float, scaleU: Float, scaleV: Float) = GLES20.glUniform4f(loc, offsetU, offsetV, scaleU, scaleV)
    override fun uniformKhrEmissiveRot(loc: Int, cosVal: Float, sinVal: Float) = GLES20.glUniform2f(loc, cosVal, sinVal)
    override fun uniformGlow(loc: Int, value: Float) = GLES20.glUniform1f(loc, value)
}

/**
 * Per-pass GL texture and uniform deduplicator for [GlesHudPass.executeDrawPlan].
 * Reset in `onPrepareProgram` so every HUD pass starts from a clean state.
 */
internal class GlesHudDrawStateTracker {
    private var lastModelMatrix: FloatArray? = null
    private var lastGlTextureId: Int = Int.MIN_VALUE
    private var lastEmissiveGlTextureId: Int = Int.MIN_VALUE
    private var lastTexFlipY: Float = Float.NaN
    private var lastEmissiveFlipY: Float = Float.NaN
    private var lastColorR: Float = Float.NaN
    private var lastColorG: Float = Float.NaN
    private var lastColorB: Float = Float.NaN
    private var lastColorA: Float = Float.NaN
    private var lastRepeatU: Float = Float.NaN
    private var lastRepeatV: Float = Float.NaN
    private var lastOffsetU: Float = Float.NaN
    private var lastOffsetV: Float = Float.NaN
    private var lastUvCos: Float = Float.NaN
    private var lastUvSin: Float = Float.NaN
    private var lastAlphaCutoff: Float = Float.NaN
    private var lastBlendAlpha: Float = Float.NaN
    private var lastKhrOffsetU: Float = Float.NaN
    private var lastKhrOffsetV: Float = Float.NaN
    private var lastKhrScaleU: Float = Float.NaN
    private var lastKhrScaleV: Float = Float.NaN
    private var lastKhrCos: Float = Float.NaN
    private var lastKhrSin: Float = Float.NaN
    private var lastEmissiveR: Float = Float.NaN
    private var lastEmissiveG: Float = Float.NaN
    private var lastEmissiveB: Float = Float.NaN
    private var lastKhrEmissiveOffsetU: Float = Float.NaN
    private var lastKhrEmissiveOffsetV: Float = Float.NaN
    private var lastKhrEmissiveScaleU: Float = Float.NaN
    private var lastKhrEmissiveScaleV: Float = Float.NaN
    private var lastKhrEmissiveCos: Float = Float.NaN
    private var lastKhrEmissiveSin: Float = Float.NaN
    private var lastGlow: Float = Float.NaN

    fun reset() {
        lastModelMatrix = null
        lastGlTextureId = Int.MIN_VALUE
        lastEmissiveGlTextureId = Int.MIN_VALUE
        lastTexFlipY = Float.NaN
        lastEmissiveFlipY = Float.NaN
        lastColorR = Float.NaN
        lastColorG = Float.NaN
        lastColorB = Float.NaN
        lastColorA = Float.NaN
        lastRepeatU = Float.NaN
        lastRepeatV = Float.NaN
        lastOffsetU = Float.NaN
        lastOffsetV = Float.NaN
        lastUvCos = Float.NaN
        lastUvSin = Float.NaN
        lastAlphaCutoff = Float.NaN
        lastBlendAlpha = Float.NaN
        lastKhrOffsetU = Float.NaN
        lastKhrOffsetV = Float.NaN
        lastKhrScaleU = Float.NaN
        lastKhrScaleV = Float.NaN
        lastKhrCos = Float.NaN
        lastKhrSin = Float.NaN
        lastEmissiveR = Float.NaN
        lastEmissiveG = Float.NaN
        lastEmissiveB = Float.NaN
        lastKhrEmissiveOffsetU = Float.NaN
        lastKhrEmissiveOffsetV = Float.NaN
        lastKhrEmissiveScaleU = Float.NaN
        lastKhrEmissiveScaleV = Float.NaN
        lastKhrEmissiveCos = Float.NaN
        lastKhrEmissiveSin = Float.NaN
        lastGlow = Float.NaN
    }

    fun applyCommand(
        program: GlesProgram,
        cmd: GlesHudDrawCommand<*>,
        uploader: GlesHudUniformUploader,
    ) {
        if (cmd.modelMatrix !== lastModelMatrix) {
            lastModelMatrix = cmd.modelMatrix
            if (program.uModelLoc >= 0) {
                uploader.uniformModelMatrix(program.uModelLoc, cmd.modelMatrix)
            }
        }
        if (cmd.glTextureId != lastGlTextureId) {
            lastGlTextureId = cmd.glTextureId
            uploader.bindTexture2d(cmd.glTextureId)
        }
        if (cmd.emissiveGlTextureId != lastEmissiveGlTextureId) {
            lastEmissiveGlTextureId = cmd.emissiveGlTextureId
            if (cmd.emissiveGlTextureId > 0) {
                uploader.bindEmissiveTexture2d(cmd.emissiveGlTextureId)
            }
        }
        val flipY = if (cmd.textureFlipY) 1f else 0f
        if (flipY != lastTexFlipY) {
            lastTexFlipY = flipY
            if (program.uTexFlipYLoc >= 0) {
                uploader.uniformTexFlipY(program.uTexFlipYLoc, flipY)
            }
        }
        val emissiveFlipY = if (cmd.emissiveFlipY) 1f else 0f
        if (emissiveFlipY != lastEmissiveFlipY) {
            lastEmissiveFlipY = emissiveFlipY
            if (program.uPbrMapFlipYLoc >= 0) {
                uploader.uniformEmissiveFlipY(program.uPbrMapFlipYLoc, emissiveFlipY)
            }
        }
        if (cmd.r != lastColorR || cmd.g != lastColorG || cmd.b != lastColorB || cmd.a != lastColorA) {
            lastColorR = cmd.r
            lastColorG = cmd.g
            lastColorB = cmd.b
            lastColorA = cmd.a
            if (program.uColorLoc >= 0) {
                uploader.uniformColor(program.uColorLoc, cmd.r, cmd.g, cmd.b, cmd.a)
            }
        }
        if (cmd.repeatU != lastRepeatU ||
            cmd.repeatV != lastRepeatV ||
            cmd.offsetU != lastOffsetU ||
            cmd.offsetV != lastOffsetV
        ) {
            lastRepeatU = cmd.repeatU
            lastRepeatV = cmd.repeatV
            lastOffsetU = cmd.offsetU
            lastOffsetV = cmd.offsetV
            if (program.uUvTransformLoc >= 0) {
                uploader.uniformUvTransform(
                    program.uUvTransformLoc,
                    cmd.repeatU,
                    cmd.repeatV,
                    cmd.offsetU,
                    cmd.offsetV,
                )
            }
        }
        if (cmd.uvCos != lastUvCos || cmd.uvSin != lastUvSin) {
            lastUvCos = cmd.uvCos
            lastUvSin = cmd.uvSin
            if (program.uUvRotLoc >= 0) {
                uploader.uniformUvRot(program.uUvRotLoc, cmd.uvCos, cmd.uvSin)
            }
        }
        if (cmd.alphaCutoff != lastAlphaCutoff) {
            lastAlphaCutoff = cmd.alphaCutoff
            if (program.uAlphaCutoffLoc >= 0) {
                uploader.uniformAlphaCutoff(program.uAlphaCutoffLoc, cmd.alphaCutoff)
            }
        }
        val blendAlpha = if (cmd.blendAlpha) 1f else 0f
        if (blendAlpha != lastBlendAlpha) {
            lastBlendAlpha = blendAlpha
            if (program.uBlendAlphaLoc >= 0) {
                uploader.uniformBlendAlpha(program.uBlendAlphaLoc, blendAlpha)
            }
        }
        val khr = cmd.khrBase
        val khrOffsetU = khr?.offsetU ?: 0f
        val khrOffsetV = khr?.offsetV ?: 0f
        val khrScaleU = khr?.scaleU ?: 1f
        val khrScaleV = khr?.scaleV ?: 1f
        if (khrOffsetU != lastKhrOffsetU ||
            khrOffsetV != lastKhrOffsetV ||
            khrScaleU != lastKhrScaleU ||
            khrScaleV != lastKhrScaleV
        ) {
            lastKhrOffsetU = khrOffsetU
            lastKhrOffsetV = khrOffsetV
            lastKhrScaleU = khrScaleU
            lastKhrScaleV = khrScaleV
            if (program.uKhrBaseXformLoc >= 0) {
                uploader.uniformKhrBaseXform(
                    program.uKhrBaseXformLoc,
                    khrOffsetU,
                    khrOffsetV,
                    khrScaleU,
                    khrScaleV,
                )
            }
        }
        if (cmd.khrCos != lastKhrCos || cmd.khrSin != lastKhrSin) {
            lastKhrCos = cmd.khrCos
            lastKhrSin = cmd.khrSin
            if (program.uKhrBaseRotLoc >= 0) {
                uploader.uniformKhrBaseRot(program.uKhrBaseRotLoc, cmd.khrCos, cmd.khrSin)
            }
        }
        if (cmd.emissiveR != lastEmissiveR || cmd.emissiveG != lastEmissiveG || cmd.emissiveB != lastEmissiveB) {
            lastEmissiveR = cmd.emissiveR
            lastEmissiveG = cmd.emissiveG
            lastEmissiveB = cmd.emissiveB
            if (program.uEmissiveFactorLoc >= 0) {
                uploader.uniformEmissiveFactor(program.uEmissiveFactorLoc, cmd.emissiveR, cmd.emissiveG, cmd.emissiveB)
            }
        }
        val khrEm = cmd.khrEmissive
        val khrEmOffsetU = khrEm?.offsetU ?: 0f
        val khrEmOffsetV = khrEm?.offsetV ?: 0f
        val khrEmScaleU = khrEm?.scaleU ?: 1f
        val khrEmScaleV = khrEm?.scaleV ?: 1f
        if (khrEmOffsetU != lastKhrEmissiveOffsetU ||
            khrEmOffsetV != lastKhrEmissiveOffsetV ||
            khrEmScaleU != lastKhrEmissiveScaleU ||
            khrEmScaleV != lastKhrEmissiveScaleV
        ) {
            lastKhrEmissiveOffsetU = khrEmOffsetU
            lastKhrEmissiveOffsetV = khrEmOffsetV
            lastKhrEmissiveScaleU = khrEmScaleU
            lastKhrEmissiveScaleV = khrEmScaleV
            if (program.uKhrEmissiveXformLoc >= 0) {
                uploader.uniformKhrEmissiveXform(
                    program.uKhrEmissiveXformLoc,
                    khrEmOffsetU,
                    khrEmOffsetV,
                    khrEmScaleU,
                    khrEmScaleV,
                )
            }
        }
        if (cmd.khrEmissiveCos != lastKhrEmissiveCos || cmd.khrEmissiveSin != lastKhrEmissiveSin) {
            lastKhrEmissiveCos = cmd.khrEmissiveCos
            lastKhrEmissiveSin = cmd.khrEmissiveSin
            if (program.uKhrEmissiveRotLoc >= 0) {
                uploader.uniformKhrEmissiveRot(program.uKhrEmissiveRotLoc, cmd.khrEmissiveCos, cmd.khrEmissiveSin)
            }
        }
        if (cmd.glow != lastGlow) {
            lastGlow = cmd.glow
            if (program.uGlowLoc >= 0) {
                uploader.uniformGlow(program.uGlowLoc, cmd.glow)
            }
        }
    }
}

internal class RealGlesHudDrawOps(
    private val blendFuncSeparate: (Int, Int, Int, Int) -> Unit = GLES20::glBlendFuncSeparate,
) : GlesHudDrawOps {
    override fun clearDepthBuffer() = GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT)
    override fun enableDepthTest() = GLES20.glEnable(GLES20.GL_DEPTH_TEST)
    override fun disableCullFace() = GLES20.glDisable(GLES20.GL_CULL_FACE)
    override fun depthMask(flag: Boolean) = GLES20.glDepthMask(flag)
    override fun enableBlend() = GLES20.glEnable(GLES20.GL_BLEND)
    override fun disableBlend() = GLES20.glDisable(GLES20.GL_BLEND)
    override fun blendFuncSrcAlphaOneMinusSrcAlpha() = blendFuncSeparate(
        GLES20.GL_SRC_ALPHA,
        GLES20.GL_ONE_MINUS_SRC_ALPHA,
        GLES20.GL_ZERO,
        GLES20.GL_ONE,
    )
    override fun bindTexture2d(glTextureId: Int) = GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glTextureId)
}

internal object GlesHudDrawPlanner {
    private val DEFAULT_WHITE = floatArrayOf(1f, 1f, 1f, 1f)
    private val DEFAULT_APPEARANCE = FaceAppearance(FaceAppearance.NULL_ID, DEFAULT_WHITE, 1f, 1f, 0f)
    private val BLENDED_COMMAND_COMPARATOR = Comparator<GlesHudDrawCommand<*>> { a, b ->
        val orderCmp = a.orderIndex.compareTo(b.orderIndex)
        if (orderCmp != 0) orderCmp else a.viewZ.compareTo(b.viewZ)
    }

    /** Returns the texture UUID to pre-upload for [app] / [mediaTextureId] / [pbr], skipping unset, invisible, and BoM sentinel textures. */
    fun preloadTextureId(
        app: FaceAppearance?,
        mediaTextureId: UUID? = null,
        pbr: ResolvedPbr? = null,
    ): UUID? {
        val rawTexId = if (app?.hasTexture == true) app.textureId else null
        val sanitizedMediaId = mediaTextureId?.takeUnless { it == FaceAppearance.NULL_ID }
        val texId = effectiveBaseColorTexture(pbr, rawTexId, sanitizedMediaId) ?: return null
        return AvatarAppearanceResolver.resolveFaceTexture(texId, hasOwnerAvatar = false).textureId
    }

    /** Returns the PBR emissive texture UUID to pre-upload for [pbr], skipping unset, invisible, and BoM sentinel textures. */
    fun preloadEmissiveTextureId(pbr: ResolvedPbr?): UUID? {
        val rawEmissiveId = pbr?.textures?.get(TextureSlot.EMISSIVE)?.takeUnless { it == FaceAppearance.NULL_ID }
            ?: return null
        return AvatarAppearanceResolver.resolveFaceTexture(rawEmissiveId, hasOwnerAvatar = false).textureId
    }

    /**
     * Returns true when [texId] should be enqueued for asset fetching/preloading.
     * Unowned BoM sentinels, invisible/blank/null UUIDs, and synthetic media UUIDs resolved from
     * [mediaTextureId] must never enqueue network texture fetches.
     */
    fun shouldEnqueuePreload(texId: UUID?, mediaTextureId: UUID? = null): Boolean {
        val resolvedTexId = AvatarAppearanceResolver.resolveFaceTexture(texId, hasOwnerAvatar = false).textureId
            ?: return false
        val sanitizedMediaId = mediaTextureId?.takeUnless { it == FaceAppearance.NULL_ID }
        return sanitizedMediaId == null || resolvedTexId != sanitizedMediaId
    }

    /**
     * Filter invisible/fully-transparent HUD faces, evaluate active `TEXTURE_ANIM` UV parameters
     * at [elapsedSeconds], classify remaining faces via [AlphaResolver.resolve], and partition
     * into opaque and back-to-front blended draw lists.
     */
    fun <T> plan(
        candidates: List<GlesHudFaceCandidate<T>>,
        whiteTextureId: Int,
        resolveTexture: (UUID) -> GlesTexture?,
        elapsedSeconds: Float = 0f,
        nowNanos: Long = 0L,
        uvScratch: FloatArray = FloatArray(TextureAnimParams.UV_SCRATCH_SIZE),
    ): GlesHudDrawPlan<T> {
        require(uvScratch.size >= TextureAnimParams.UV_SCRATCH_SIZE) {
            "uvScratch must have length >= ${TextureAnimParams.UV_SCRATCH_SIZE}, got ${uvScratch.size}"
        }
        val opaque = ArrayList<GlesHudDrawCommand<T>>(candidates.size)
        val blended = ArrayList<GlesHudDrawCommand<T>>()
        var animated: ArrayList<GlesHudDrawCommand<T>>? = null
        for (i in candidates.indices) {
            val candidate = candidates[i]
            val baseApp = candidate.appearance
            val anim = candidate.textureAnim
            val isAnimated = anim != null && anim.appliesToFace(candidate.faceIndex)
            val repeatU: Float
            val repeatV: Float
            val offsetU: Float
            val offsetV: Float
            val rot: Float
            if (isAnimated) {
                val base = baseApp ?: DEFAULT_APPEARANCE
                val animTimeSeconds = TextureAnimParams.elapsedSecondsSince(
                    startNanos = candidate.textureAnimStartNanos,
                    nowNanos = nowNanos,
                    fallbackElapsedSeconds = elapsedSeconds,
                )
                anim.evaluateUv(
                    baseRepeatU = base.repeatU,
                    baseRepeatV = base.repeatV,
                    baseOffsetU = base.offsetU,
                    baseOffsetV = base.offsetV,
                    baseRotation = base.rotation,
                    faceIndex = candidate.faceIndex,
                    timeSeconds = animTimeSeconds,
                    out = uvScratch,
                )
                repeatU = uvScratch[TextureAnimParams.UV_REPEAT_U]
                repeatV = uvScratch[TextureAnimParams.UV_REPEAT_V]
                offsetU = uvScratch[TextureAnimParams.UV_OFFSET_U]
                offsetV = uvScratch[TextureAnimParams.UV_OFFSET_V]
                rot = uvScratch[TextureAnimParams.UV_ROTATION]
            } else {
                repeatU = baseApp?.repeatU ?: 1f
                repeatV = baseApp?.repeatV ?: 1f
                offsetU = baseApp?.offsetU ?: 0f
                offsetV = baseApp?.offsetV ?: 0f
                rot = baseApp?.rotation ?: 0f
            }
            val app = baseApp
            val pbr = candidate.pbr
            val c = app?.color ?: DEFAULT_WHITE
            val baseFactor = pbr?.baseColor
            val r = tintSrgbWithLinearFactor(c[0], baseFactor?.getOrElse(0) { 1f } ?: 1f)
            val g = tintSrgbWithLinearFactor(c[1], baseFactor?.getOrElse(1) { 1f } ?: 1f)
            val b = tintSrgbWithLinearFactor(c[2], baseFactor?.getOrElse(2) { 1f } ?: 1f)
            val effectiveAlpha = (c[3] * (baseFactor?.getOrElse(3) { 1f } ?: 1f)).coerceIn(0f, 1f)
            val alphaMode = pbr?.alphaMode
            val legacyMat = candidate.legacyMaterial
            val legacyAlphaMode = if (alphaMode == null) legacyMat?.diffuseAlphaMode else null
            val maskCutoff = when {
                alphaMode == AlphaMode.MASK -> pbr.alphaCutoff.coerceIn(0f, 1f)
                legacyAlphaMode == LegacyAlphaMode.MASK -> legacyMat?.normalizedAlphaCutoff?.coerceIn(0f, 1f) ?: 0f
                else -> 0f
            }
            val cullByAlpha = when {
                alphaMode == AlphaMode.OPAQUE -> false
                alphaMode == AlphaMode.MASK -> maskCutoff > 0f && effectiveAlpha < maskCutoff
                alphaMode == AlphaMode.BLEND -> effectiveAlpha < 0.01f
                legacyAlphaMode == LegacyAlphaMode.NONE || legacyAlphaMode == LegacyAlphaMode.EMISSIVE -> false
                legacyAlphaMode == LegacyAlphaMode.MASK -> maskCutoff > 0f && effectiveAlpha < maskCutoff
                else -> effectiveAlpha < 0.01f
            }
            if (cullByAlpha) continue
            val rawTexId = if (app?.hasTexture == true) app.textureId else null
            val sanitizedMediaId = candidate.mediaTextureId?.takeUnless { it == FaceAppearance.NULL_ID }
            val rawEffectiveTexId = effectiveBaseColorTexture(pbr, rawTexId, sanitizedMediaId)
            val resolvedBase = AvatarAppearanceResolver.resolveFaceTexture(rawEffectiveTexId, hasOwnerAvatar = false)
            val isInvisibleTex = resolvedBase.isInvisible
            if (alphaMode != AlphaMode.OPAQUE && isInvisibleTex) continue
            val tex = resolvedBase.textureId?.let(resolveTexture)
            val cullByTransparentTexture = when {
                alphaMode == AlphaMode.OPAQUE -> false
                alphaMode == AlphaMode.MASK -> maskCutoff > 0f && tex?.isFullyTransparent == true
                alphaMode == AlphaMode.BLEND -> tex?.isFullyTransparent == true
                legacyAlphaMode == LegacyAlphaMode.NONE || legacyAlphaMode == LegacyAlphaMode.EMISSIVE -> false
                legacyAlphaMode == LegacyAlphaMode.MASK -> maskCutoff > 0f && tex?.isFullyTransparent == true
                else -> tex?.isFullyTransparent == true
            }
            if (cullByTransparentTexture) continue
            val resolvedAlpha = AlphaResolver.resolve(
                hud = true,
                isInvisibleTexture = isInvisibleTex,
                faceAlpha = effectiveAlpha,
                textureHasAlpha = tex?.hasAlpha == true,
                textureFullyTransparent = tex?.isFullyTransparent == true,
                pbrAlphaMode = pbr?.alphaMode,
                pbrAlphaCutoff = pbr?.alphaCutoff ?: 0.5f,
                legacyAlphaMode = legacyMat?.diffuseAlphaMode,
                legacyAlphaCutoff = legacyMat?.normalizedAlphaCutoff ?: 0f,
            )
            val pbrKhrBase = pbr?.textures?.get(TextureSlot.BASE_COLOR)
                ?.let { pbr.transforms[TextureSlot.BASE_COLOR] }
            val khrBase = if (sanitizedMediaId != null && resolvedBase.textureId == sanitizedMediaId && tex != null) {
                val (scaleU, scaleV) = ObjectMediaPlayback.resolveAutoScaleUvRatios(
                    autoScale = candidate.mediaAutoScale,
                    widthPx = candidate.mediaWidthPx,
                    heightPx = candidate.mediaHeightPx,
                    textureWidth = tex.width,
                    textureHeight = tex.height,
                )
                ObjectMediaPlayback.composeMediaAutoScaleTransform(
                    baseTransform = pbrKhrBase,
                    scaleU = scaleU,
                    scaleV = scaleV,
                    flipV = tex.isTopDown,
                )
            } else {
                pbrKhrBase
            }
            val emissiveTexId = preloadEmissiveTextureId(pbr)
            val emissiveTex = emissiveTexId?.let(resolveTexture)
            val khrEmissive = if (emissiveTex != null) pbr?.transforms?.get(TextureSlot.EMISSIVE) else null
            val alphaCutoff = when (resolvedAlpha.kind) {
                ResolvedAlphaKind.BLEND -> 0.01f
                ResolvedAlphaKind.MASK -> resolvedAlpha.alphaCutoff
                ResolvedAlphaKind.OPAQUE, ResolvedAlphaKind.HIDDEN -> 0f
            }
            val uvCos = if (rot != 0f) cos(rot) else 1f
            val uvSin = if (rot != 0f) sin(rot) else 0f
            val khrRot = khrBase?.rotation ?: 0f
            val khrCos = if (khrRot != 0f) cos(khrRot) else 1f
            val khrSin = if (khrRot != 0f) sin(khrRot) else 0f
            val khrEmissiveRot = khrEmissive?.rotation ?: 0f
            val khrEmissiveCos = if (khrEmissiveRot != 0f) cos(khrEmissiveRot) else 1f
            val khrEmissiveSin = if (khrEmissiveRot != 0f) sin(khrEmissiveRot) else 0f
            val emissiveFactor = pbr?.let { LitMaterial.resolveLitEmissive(it) }
            val cmd = GlesHudDrawCommand(
                orderIndex = candidate.orderIndex,
                viewZ = candidate.viewZ,
                modelMatrix = candidate.modelMatrix,
                mesh = candidate.mesh,
                glTextureId = tex?.glId ?: whiteTextureId,
                r = r,
                g = g,
                b = b,
                a = if (resolvedAlpha.isOpaque) 1f else effectiveAlpha,
                repeatU = repeatU,
                repeatV = repeatV,
                offsetU = offsetU,
                offsetV = offsetV,
                rotation = rot,
                alphaCutoff = alphaCutoff,
                textureFlipY = tex?.isTopDown == true,
                khrBase = khrBase,
                uvCos = uvCos,
                uvSin = uvSin,
                khrCos = khrCos,
                khrSin = khrSin,
                baseAppearance = if (isAnimated) baseApp else null,
                faceIndex = candidate.faceIndex,
                textureAnim = if (isAnimated) anim else null,
                textureAnimStartNanos = if (isAnimated) candidate.textureAnimStartNanos else 0L,
                emissiveGlTextureId = emissiveTex?.glId ?: whiteTextureId,
                emissiveFlipY = emissiveTex?.isTopDown == true,
                emissiveR = emissiveFactor?.getOrElse(0) { 0f } ?: 0f,
                emissiveG = emissiveFactor?.getOrElse(1) { 0f } ?: 0f,
                emissiveB = emissiveFactor?.getOrElse(2) { 0f } ?: 0f,
                khrEmissive = khrEmissive,
                khrEmissiveCos = khrEmissiveCos,
                khrEmissiveSin = khrEmissiveSin,
                glow = (app?.glow ?: 0f).coerceAtLeast(0f),
                blendAlpha = resolvedAlpha.isBlended,
                localId = candidate.localId,
            )
            if (isAnimated) {
                val list = animated ?: ArrayList<GlesHudDrawCommand<T>>().also { animated = it }
                val _ = list.add(cmd)
            }
            if (resolvedAlpha.isBlended) {
                val _ = blended.add(cmd)
            } else {
                val _ = opaque.add(cmd)
            }
        }
        if (blended.size > 1) {
            blended.sortWith(BLENDED_COMMAND_COMPARATOR)
        }
        return GlesHudDrawPlan(
            opaque = opaque,
            blended = blended,
            animatedCommands = animated ?: emptyList(),
        )
    }

    /**
     * Refresh UV repeat/offset/rotation (and precomputed cos/sin) in place for all faces with
     * active `TEXTURE_ANIM` in [plan] using [uvScratch] without allocating, allowing static HUD
     * frames to skip full plan rebuilds.
     */
    fun <T> refreshAnimatedUvs(
        plan: GlesHudDrawPlan<T>,
        elapsedSeconds: Float,
        nowNanos: Long = 0L,
        uvScratch: FloatArray = FloatArray(TextureAnimParams.UV_SCRATCH_SIZE),
        frameIndex: Long = 0L,
        stepDivisor: Int = SharedTextureAnimPolicy.HUD_FULL_STEP_DIVISOR,
    ) {
        val _ = refreshAnimatedUvsCounting(
            plan = plan,
            elapsedSeconds = elapsedSeconds,
            nowNanos = nowNanos,
            uvScratch = uvScratch,
            frameIndex = frameIndex,
            stepDivisor = stepDivisor,
        )
    }

    internal fun <T> refreshAnimatedUvsCounting(
        plan: GlesHudDrawPlan<T>,
        elapsedSeconds: Float,
        nowNanos: Long = 0L,
        uvScratch: FloatArray = FloatArray(TextureAnimParams.UV_SCRATCH_SIZE),
        frameIndex: Long = 0L,
        stepDivisor: Int = SharedTextureAnimPolicy.HUD_FULL_STEP_DIVISOR,
    ): Int {
        require(uvScratch.size >= TextureAnimParams.UV_SCRATCH_SIZE) {
            "uvScratch must have length >= ${TextureAnimParams.UV_SCRATCH_SIZE}, got ${uvScratch.size}"
        }
        val animated = plan.animatedCommands
        var updatedCount = 0
        for (i in animated.indices) {
            val cmd = animated[i]
            val anim = cmd.textureAnim ?: continue
            if (stepDivisor > 1 && !SharedTextureAnimPolicy.shouldStepOnFrame(cmd.localId, frameIndex, stepDivisor)) {
                continue
            }
            val base = cmd.baseAppearance ?: DEFAULT_APPEARANCE
            val animTimeSeconds = TextureAnimParams.elapsedSecondsSince(
                startNanos = cmd.textureAnimStartNanos,
                nowNanos = nowNanos,
                fallbackElapsedSeconds = elapsedSeconds,
            )
            anim.evaluateUv(
                baseRepeatU = base.repeatU,
                baseRepeatV = base.repeatV,
                baseOffsetU = base.offsetU,
                baseOffsetV = base.offsetV,
                baseRotation = base.rotation,
                faceIndex = cmd.faceIndex,
                timeSeconds = animTimeSeconds,
                out = uvScratch,
            )
            val nextRepeatU = uvScratch[TextureAnimParams.UV_REPEAT_U]
            val nextRepeatV = uvScratch[TextureAnimParams.UV_REPEAT_V]
            val nextOffsetU = uvScratch[TextureAnimParams.UV_OFFSET_U]
            val nextOffsetV = uvScratch[TextureAnimParams.UV_OFFSET_V]
            val nextRot = uvScratch[TextureAnimParams.UV_ROTATION]
            cmd.repeatU = nextRepeatU
            cmd.repeatV = nextRepeatV
            cmd.offsetU = nextOffsetU
            cmd.offsetV = nextOffsetV
            if (nextRot != cmd.rotation) {
                cmd.rotation = nextRot
                cmd.uvCos = if (nextRot != 0f) cos(nextRot) else 1f
                cmd.uvSin = if (nextRot != 0f) sin(nextRot) else 0f
            }
            updatedCount++
        }
        return updatedCount
    }

    /**
     * Multiply an sRGB [FaceAppearance.color] channel by a linear glTF `baseColorFactor` channel
     * in linear space and convert back to sRGB, matching Filament's `prim`/`prim_mask`/`prim_blend`
     * HUD shaders. Skips the round-trip when [linearFactor] is `1f` to avoid floating-point drift
     * on legacy or untinted HUD colors.
     */
    private fun tintSrgbWithLinearFactor(srgbChannel: Float, linearFactor: Float): Float {
        if (linearFactor == 1f) return srgbChannel
        val linear = DynamicSH.srgbToLinear(srgbChannel.toDouble().coerceAtLeast(0.0)) *
            linearFactor.toDouble().coerceAtLeast(0.0)
        return DynamicSH.linearToSrgb(linear).toFloat()
    }

    /**
     * Execute the two-phase HUD pass (opaque with depth writes enabled, then blended with
     * depth writes disabled) and always restore `glDepthMask(true)` and `GL_BLEND` disabled.
     */
    fun <T> execute(
        plan: GlesHudDrawPlan<T>,
        ops: GlesHudDrawOps,
        onPrepareProgram: () -> Unit,
        onDrawCommand: (GlesHudDrawCommand<T>) -> Unit,
    ) {
        // Lumiya's classic HUD pass: clear depth only so all HUDs draw cleanly over the 3D scene.
        ops.clearDepthBuffer()
        ops.enableDepthTest()
        ops.disableCullFace()
        try {
            onPrepareProgram()
            if (plan.opaque.isNotEmpty()) {
                ops.disableBlend()
                ops.depthMask(true)
                for (i in plan.opaque.indices) {
                    onDrawCommand(plan.opaque[i])
                }
            }
            if (plan.blended.isNotEmpty()) {
                ops.enableBlend()
                ops.blendFuncSrcAlphaOneMinusSrcAlpha()
                ops.depthMask(false)
                for (i in plan.blended.indices) {
                    onDrawCommand(plan.blended[i])
                }
            }
        } finally {
            ops.depthMask(true)
            ops.disableBlend()
        }
    }
}
