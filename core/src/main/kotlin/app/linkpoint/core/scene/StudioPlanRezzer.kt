package app.linkpoint.core.scene

import app.linkpoint.core.image.LocalTexturePngCodec
import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.util.DEFAULT_ASSET_BATCH_CONCURRENCY
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.UUID

/** Live progress snapshot displayed in the foreground Rez Studio Plan modal. */
data class StudioPlanRezProgress(
    val phase: StudioPlanRezPhase,
    val currentStep: Int,
    val totalSteps: Int,
    val rezzedPrimsCount: Int,
    val totalPrimsCount: Int,
    val uploadedTexturesCount: Int = 0,
    val totalTexturesCount: Int = 0,
    val activeLabel: String = "",
    val updatedPrimsCount: Int = 0,
    val uploadedMaterialsCount: Int = 0,
    val totalMaterialsCount: Int = 0,
)

/**
 * Connected streaming and reconciliation coordinator for `.pfs` [PrimforgeProject] packages.
 *
 * Streams prims sequentially through [StudioPlanRezSession], uploads and promotes bundled/local
 * textures and glTF PBR materials, applies full wire-supported properties (shape, transform,
 * flags, lighting, flexible, legacy textures, PBR materials, physics, reflection probes, animesh,
 * click action), persists per-prim sync manifests for idempotent resume and in-place reconciliation,
 * detects remote live drift before overwriting live edits, and links multi-prim builds root-first.
 */
class StudioPlanRezCoordinator(
    private val session: StudioPlanRezSession,
    private val rezObjectTimeoutMs: Long = DEFAULT_REZ_OBJECT_TIMEOUT_MS,
    private val manifestStore: StudioBuildSyncManifestStore? = null,
    private val accountScope: String = "",
    private val manifestIoDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val assetBatchConcurrency: Int = DEFAULT_ASSET_BATCH_CONCURRENCY,
    private val pngCodec: LocalTexturePngCodec = MinimalRgbaPngCodec,
    private val transcodeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val localMeshRegistry: LocalMeshRegistry? = session.localMeshes,
) {
    private val primCorrelator = RezzedPrimCorrelator(
        session = session,
        rezObjectTimeoutMs = rezObjectTimeoutMs,
    )
    private val assetUploader = StudioPlanAssetUploader(
        session = session,
        assetBatchConcurrency = assetBatchConcurrency,
        pngCodec = pngCodec,
        transcodeDispatcher = transcodeDispatcher,
    )
    private val propertyApplier = StudioPlanPrimPropertyApplier(session = session)
    private val linksetReconciler = StudioPlanLinksetReconciler(
        session = session,
        rezObjectTimeoutMs = rezObjectTimeoutMs,
    )

    init {
        require(assetBatchConcurrency >= 1) {
            "assetBatchConcurrency must be >= 1 (was $assetBatchConcurrency)"
        }
    }

    /** Evict all cached transcoded `.j2c` texture payloads held by this coordinator. */
    fun clearTranscodedCache() {
        assetUploader.clearTranscodedCache()
    }

    /** Inspect whether a local sync manifest exists for [project] on the current region without binding. */
    fun findMatchingManifest(project: PrimforgeProject): StudioBuildSyncManifest? {
        val store = manifestStore ?: return null
        if (accountScope.isBlank()) return null
        return store.load(accountScope, project.manifest.projectId, canonicalRegionIdentity(session.region.value))
    }

    /** Load the existing persisted sync manifest for [project] only when [provenance] is verified. */
    fun loadManifest(
        project: PrimforgeProject,
        provenance: StudioBuildManifestProvenance = StudioBuildManifestProvenance.UntrustedExternal,
    ): StudioBuildSyncManifest? = findMatchingManifest(project)?.takeIf { it.matchesProvenance(provenance) }

    /**
     * Resolve the rez anchor: explicit [anchorOverride] first, then the persisted
     * manifest anchor, then the live agent position. Returns null when none is
     * known; callers must fail closed rather than fabricate a region centre.
     */
    private fun resolveAnchor(
        anchorOverride: Vec3?,
        manifest: StudioBuildSyncManifest?,
    ): Vec3? = anchorOverride ?: manifest?.anchorVec3OrNull() ?: session.agentPosition.value

    /** Evaluate current parcel eligibility, remaining prim capacity, and wire compatibility for [project]. */
    fun evaluatePreflight(
        project: PrimforgeProject,
        manifest: StudioBuildSyncManifest? = null,
        provenance: StudioBuildManifestProvenance = StudioBuildManifestProvenance.UntrustedExternal,
        anchorOverride: Vec3? = null,
        targetParcelBudget: Int? = null,
        rlvaAllowsRez: Boolean = session.rlvaAllowsRez,
        rlvaAllowsEdit: Boolean = session.rlvaAllowsEdit,
        deletionPolicy: StudioBuildDeletionPolicy = StudioBuildDeletionPolicy.UNTRACK_ONLY,
    ): StudioPlanPreflightResult {
        val verifiedManifest = (manifest ?: loadManifest(project, provenance))?.takeIf { it.matchesProvenance(provenance) }
        val reconcilePlan = if (verifiedManifest != null) {
            planReconciliation(project, verifiedManifest, provenance = provenance, anchorOverride = anchorOverride)
        } else {
            null
        }
        val requiredNewPrims = reconcilePlan?.primsToRezCount ?: project.prims.size
        val existingLiveLandImpact = reconcilePlan?.let { estimateExistingLiveLandImpact(it, deletionPolicy = deletionPolicy) }
        return evaluateStudioProjectPreflight(
            connectionState = session.state.value,
            parcel = session.parcel.value,
            selfId = session.selfId,
            activeGroupId = session.activeGroupId.value,
            groups = session.groups.value,
            rlvaAllowsRez = rlvaAllowsRez,
            rlvaAllowsEdit = rlvaAllowsEdit,
            project = project,
            requiredNewPrims = requiredNewPrims,
            targetParcelBudget = targetParcelBudget,
            anchorAvailable = resolveAnchor(anchorOverride, verifiedManifest) != null,
            hasModifyMaterialParamsCapability = session.hasModifyMaterialParamsCapability,
            hasRenderMaterialsCapability = session.hasRenderMaterialsCapability,
            hasObjectMediaCapability = session.hasObjectMediaCapability,
            promotedTextureIds = verifiedManifest?.promotedTextureUuids()?.keys.orEmpty(),
            existingLiveLandImpact = existingLiveLandImpact,
            localMeshRegistry = localMeshRegistry,
        )
    }

    private fun estimateExistingLiveLandImpact(
        reconcilePlan: StudioBuildReconcilePlan,
        deletionPolicy: StudioBuildDeletionPolicy = StudioBuildDeletionPolicy.UNTRACK_ONLY,
    ): Int? {
        val liveObjects = ArrayList<SimObject>()
        val seenLocalIds = HashSet<Long>()
        val scriptCountsByLocalId = HashMap<Long, Int>()
        val cachedTaskInventories = session.taskInventories.value

        fun addLiveObject(liveObj: SimObject) {
            if (!seenLocalIds.add(liveObj.localId)) return
            val _ = liveObjects.add(liveObj)
            val scriptCount = liveObj.fullId
                ?.let { cachedTaskInventories[it] }
                ?.count { it.isScript }
                ?: 0
            if (scriptCount > 0) {
                scriptCountsByLocalId[liveObj.localId] = scriptCount
            }
        }

        for (item in reconcilePlan.items) {
            if (item.kind == StudioBuildReconcileActionKind.REZ_NEW) continue
            val liveObj = item.existingFullId?.let { session.scene.findByFullId(it) }
                ?: item.existingLocalId?.let { session.scene.get(it) }
                ?: continue
            addLiveObject(liveObj)
        }
        if (deletionPolicy == StudioBuildDeletionPolicy.DELETE_REMOTE) {
            for (removed in reconcilePlan.removedItems) {
                if (!removed.isLiveInScene) continue
                val liveObj = removed.existingFullId?.let { session.scene.findByFullId(it) }
                    ?: removed.existingLocalId?.let { session.scene.get(it) }
                    ?: continue
                addLiveObject(liveObj)
            }
        }
        if (liveObjects.isEmpty()) return null
        return OfflineLandImpactEstimator.estimateScene(
            objects = liveObjects,
            scriptCountsByLocalId = scriptCountsByLocalId,
            hasPbrOverride = { obj -> session.scene.overridesFor(obj.localId)?.isNotEmpty() == true },
            hasLegacyMaterialOverride = { obj -> session.scene.localLegacyMaterialsFor(obj.localId)?.isNotEmpty() == true },
            meshGeometryProvider = OfflineLandImpactEstimator.meshGeometryProvider(localMeshRegistry),
        ).landImpact
    }

    /** Legacy [StudioPlan] preflight delegate. */
    fun evaluatePreflight(plan: StudioPlan): StudioPlanPreflightResult = evaluatePreflight(plan.toPrimforgeProject(), manifest = null)

    /**
     * Compute a deterministic reconciliation plan comparing [project] against [manifest] and
     * live [SceneStore] state. Returns null when no anchor can be resolved (see
     * [resolveAnchor]); there is no fabricated region-centre fallback.
     */
    fun planReconciliation(
        project: PrimforgeProject,
        manifest: StudioBuildSyncManifest? = null,
        provenance: StudioBuildManifestProvenance = StudioBuildManifestProvenance.UntrustedExternal,
        anchorOverride: Vec3? = null,
        promotedTextures: Map<UUID, UUID>? = null,
        promotedMaterials: Map<UUID, UUID>? = null,
        relativeToRoot: Boolean = true,
    ): StudioBuildReconcilePlan? {
        val regionId = canonicalRegionIdentity(session.region.value)
        val verifiedManifest = (manifest ?: loadManifest(project, provenance))?.takeIf { it.matchesProvenance(provenance) }
        val effectivePromotedTextures = promotedTextures ?: verifiedManifest?.promotedTextureUuids().orEmpty()
        val effectivePromotedMaterials = promotedMaterials ?: verifiedManifest?.promotedMaterialUuids().orEmpty()
        val anchor = resolveAnchor(anchorOverride, verifiedManifest) ?: return null

        val primsByLocalId = HashMap<Long, LocalScenePrim>(project.prims.size)
        for (prim in project.prims) {
            primsByLocalId[prim.localId] = prim
        }
        val targetTopologyByProjectPrim = resolveProjectLinksetTopologies(project.prims)
        val rootIdx = project.rootPrimIndex()
        val rootOrigin = if (relativeToRoot && project.prims.isNotEmpty()) {
            resolveLocalScenePrimWorldTransform(project.prims[rootIdx], primsByLocalId).position
        } else {
            Vec3.ZERO
        }

        val items = ArrayList<StudioBuildReconcileItem>(project.prims.size)
        for (prim in project.prims) {
            val worldTransform = resolveLocalScenePrimWorldTransform(prim, primsByLocalId)
            val targetPos = computeTargetPosition(anchor, rootOrigin, worldTransform.position)
            val targetRot = worldTransform.rotation
            val primTopology = targetTopologyByProjectPrim.getValue(prim.localId)
            val projectHash = computeProjectPrimHash(
                prim = prim,
                targetPosition = targetPos,
                targetRotation = targetRot,
                promotedTextures = effectivePromotedTextures,
                promotedMaterials = effectivePromotedMaterials,
                linksetRootProjectId = primTopology.rootProjectId,
                linkOrderIndex = primTopology.childOrderIndex,
            )
            val record = verifiedManifest?.prims?.get(prim.localId)
            val fullUuid = record?.gridFullUuidOrNull()
            val liveObj = fullUuid?.let { session.scene.findByFullId(it) }
                ?: record?.lastGridLocalId?.let { session.scene.get(it) }?.takeIf {
                    fullUuid == null || it.fullId == fullUuid
                }

            if (record == null || liveObj == null) {
                items += StudioBuildReconcileItem(
                    prim = prim,
                    kind = StudioBuildReconcileActionKind.REZ_NEW,
                    targetPosition = targetPos,
                    targetRotation = targetRot,
                    projectPropertyHash = projectHash,
                )
            } else {
                val liveProps = liveObj.fullId?.let { session.objectProperties.value[it] }
                val currentLiveHash = computeLiveObjectHash(liveObj, session.scene, liveProps)
                val matchesLiveCurrent = currentLiveHash == record.lastLivePropertyHash
                val matchesLiveV4 = !matchesLiveCurrent &&
                    record.lastLivePropertyHash != null &&
                    computeLiveObjectHashV4(liveObj, session.scene, liveProps) == record.lastLivePropertyHash
                val matchesLiveV3 = !matchesLiveCurrent && !matchesLiveV4 &&
                    record.lastLivePropertyHash != null &&
                    computeLiveObjectHashV3(liveObj, session.scene, liveProps) == record.lastLivePropertyHash
                val matchesLiveV2 = !matchesLiveCurrent && !matchesLiveV4 && !matchesLiveV3 &&
                    record.lastLivePropertyHash != null &&
                    computeLiveObjectHashV2(liveObj, session.scene, liveProps) == record.lastLivePropertyHash
                val matchesLiveV1 = !matchesLiveCurrent && !matchesLiveV4 && !matchesLiveV3 && !matchesLiveV2 &&
                    record.lastLivePropertyHash != null &&
                    computeLiveObjectHashV1(liveObj, session.scene) == record.lastLivePropertyHash
                val remoteChanged = record.lastLivePropertyHash != null &&
                    !matchesLiveCurrent && !matchesLiveV4 && !matchesLiveV3 && !matchesLiveV2 && !matchesLiveV1
                val localChanged = projectHash != record.lastSyncedPropertyHash
                val kind = when {
                    remoteChanged -> StudioBuildReconcileActionKind.CONFLICT_REMOTE_DRIFT
                    localChanged -> StudioBuildReconcileActionKind.UPDATE_IN_PLACE
                    else -> StudioBuildReconcileActionKind.SKIP_UNCHANGED
                }
                items += StudioBuildReconcileItem(
                    prim = prim,
                    kind = kind,
                    existingFullId = liveObj.fullId ?: fullUuid,
                    existingLocalId = liveObj.localId,
                    targetPosition = targetPos,
                    targetRotation = targetRot,
                    projectPropertyHash = projectHash,
                    livePropertyHash = currentLiveHash,
                )
            }
        }
        val projectLocalIds = HashSet<Long>(project.prims.size)
        for (prim in project.prims) {
            val _ = projectLocalIds.add(prim.localId)
        }
        val removedItems = ArrayList<StudioBuildRemovedPrimItem>()
        if (verifiedManifest != null) {
            for ((localPrimId, record) in verifiedManifest.prims) {
                if (localPrimId in projectLocalIds) continue
                val fullUuid = record.gridFullUuidOrNull()
                val liveObj = fullUuid?.let { session.scene.findByFullId(it) }
                    ?: record.lastGridLocalId?.let { session.scene.get(it) }?.takeIf {
                        fullUuid == null || it.fullId == fullUuid
                    }
                removedItems += StudioBuildRemovedPrimItem(
                    localPrimId = localPrimId,
                    manifestRecord = record,
                    existingFullId = liveObj?.fullId ?: fullUuid,
                    existingLocalId = liveObj?.localId,
                    liveParentId = liveObj?.parentId ?: 0L,
                    isLiveInScene = liveObj != null,
                )
            }
        }
        return StudioBuildReconcilePlan(
            projectId = project.manifest.projectId,
            regionId = regionId,
            anchorPosition = anchor,
            items = items,
            removedItems = removedItems,
        )
    }

    /**
     * Compute a deterministic reconciliation plan for [project], optionally predicting the
     * effect of promoting queued local/bundled textures and glTF PBR materials via
     * [syntheticPredictedAssetUuid] when [uploadBundledAssets] is enabled.
     *
     * Pure and deterministic: performs no network calls, no texture transcoding, and no
     * manifest writes.
     */
    fun planPredictedReconciliation(
        project: PrimforgeProject,
        manifest: StudioBuildSyncManifest? = null,
        provenance: StudioBuildManifestProvenance = StudioBuildManifestProvenance.UntrustedExternal,
        anchorOverride: Vec3? = null,
        uploadBundledAssets: Boolean = true,
        relativeToRoot: Boolean = true,
    ): StudioBuildReconcilePlan? {
        val verifiedManifest = (manifest ?: loadManifest(project, provenance))?.takeIf { it.matchesProvenance(provenance) }
        val initialPromotedTextures = verifiedManifest?.promotedTextureUuids().orEmpty()
        val initialPromotedMaterials = verifiedManifest?.promotedMaterialUuids().orEmpty()
        if (!uploadBundledAssets || verifiedManifest == null) {
            return planReconciliation(
                project = project,
                manifest = verifiedManifest,
                provenance = provenance,
                anchorOverride = anchorOverride,
                promotedTextures = initialPromotedTextures,
                promotedMaterials = initialPromotedMaterials,
                relativeToRoot = relativeToRoot,
            )
        }
        val uploadPlan = project.planAssetUploads(
            includePbrMaterials = session.hasModifyMaterialParamsCapability,
            includeLegacyMaterials = session.hasRenderMaterialsCapability,
        )
        val queuedTextureIds = uploadPlan.textureIds.filter { texId ->
            texId !in initialPromotedTextures && assetUploader.hasTexturePayloadCandidate(texId, project)
        }
        val queuedMaterialIds = uploadPlan.materialIds.filter { matId ->
            matId !in initialPromotedMaterials && assetUploader.hasValidMaterialPayload(matId, project)
        }
        if (queuedTextureIds.isEmpty() && queuedMaterialIds.isEmpty()) {
            return planReconciliation(
                project = project,
                manifest = verifiedManifest,
                provenance = provenance,
                anchorOverride = anchorOverride,
                promotedTextures = initialPromotedTextures,
                promotedMaterials = initialPromotedMaterials,
                relativeToRoot = relativeToRoot,
            )
        }
        return planReconciliationWithPredictedPromotions(
            project = project,
            manifest = verifiedManifest,
            provenance = provenance,
            anchorOverride = anchorOverride,
            initialPromotedTextures = initialPromotedTextures,
            initialPromotedMaterials = initialPromotedMaterials,
            queuedTextureIds = queuedTextureIds,
            queuedMaterialIds = queuedMaterialIds,
            relativeToRoot = relativeToRoot,
        )
    }

    private fun planReconciliationWithPredictedPromotions(
        project: PrimforgeProject,
        manifest: StudioBuildSyncManifest,
        provenance: StudioBuildManifestProvenance,
        anchorOverride: Vec3?,
        initialPromotedTextures: Map<UUID, UUID>,
        initialPromotedMaterials: Map<UUID, UUID>,
        queuedTextureIds: Iterable<UUID>,
        queuedMaterialIds: Iterable<UUID>,
        relativeToRoot: Boolean,
    ): StudioBuildReconcilePlan? {
        val predictedPromotedTextures = LinkedHashMap<UUID, UUID>(initialPromotedTextures)
        for (textureId in queuedTextureIds) {
            predictedPromotedTextures[textureId] = syntheticPredictedAssetUuid(textureId)
        }
        val predictedPromotedMaterials = LinkedHashMap<UUID, UUID>(initialPromotedMaterials)
        for (materialId in queuedMaterialIds) {
            predictedPromotedMaterials[materialId] = syntheticPredictedAssetUuid(materialId)
        }
        return planReconciliation(
            project = project,
            manifest = manifest,
            provenance = provenance,
            anchorOverride = anchorOverride,
            promotedTextures = predictedPromotedTextures,
            promotedMaterials = predictedPromotedMaterials,
            relativeToRoot = relativeToRoot,
        )
    }

    /**
     * Request server upload fee quotes for all un-promoted bundled/local textures and glTF PBR
     * materials referenced by [project]. No asset bytes are uploaded and no L$ is charged.
     */
    suspend fun quoteAssetUploads(
        project: PrimforgeProject,
        manifest: StudioBuildSyncManifest? = null,
        provenance: StudioBuildManifestProvenance = StudioBuildManifestProvenance.UntrustedExternal,
    ): StudioPlanTextureQuoteSummary {
        val verifiedManifest = (manifest ?: loadManifest(project, provenance))?.takeIf { it.matchesProvenance(provenance) }
        return assetUploader.quoteAssetUploads(
            project = project,
            alreadyPromotedTextures = verifiedManifest?.promotedTextureUuids().orEmpty(),
            alreadyPromotedMaterials = verifiedManifest?.promotedMaterialUuids().orEmpty(),
        )
    }

    /** Legacy [StudioPlan] texture quoting delegate. */
    suspend fun quoteLocalTextureUploads(plan: StudioPlan): StudioPlanTextureQuoteSummary = quoteAssetUploads(plan.toPrimforgeProject(), manifest = null)

    /**
     * Stream or reconcile [project] against the currently connected parcel.
     *
     * - Enforces parcel preflight, RLVa rez restrictions, and remaining prim capacity.
     * - Detects remote live drift via the persisted [StudioBuildSyncManifest] before overwriting.
     * - Uploads and promotes un-promoted textures and glTF PBR materials without ever transmitting
     *   synthetic local UUIDs over the wire.
     * - Persists each confirmed prim UUID and property hash to [manifestStore] immediately so
     *   interrupted runs resume without creating duplicate prims.
     */
    suspend fun rezOrReconcileProject(
        project: PrimforgeProject,
        uploadBundledAssets: Boolean = true,
        prequotedTextureUploads: Map<UUID, AssetUploadQuote> = emptyMap(),
        prequotedMaterialUploads: Map<UUID, AssetUploadQuote> = emptyMap(),
        approvedUploadFeeLinden: Int? = null,
        anchorOverride: Vec3? = null,
        conflictResolution: StudioBuildConflictResolution = StudioBuildConflictResolution.PAUSE_ON_CONFLICT,
        deletionPolicy: StudioBuildDeletionPolicy = StudioBuildDeletionPolicy.UNTRACK_ONLY,
        relativeToRoot: Boolean = true,
        manifestProvenance: StudioBuildManifestProvenance = StudioBuildManifestProvenance.UntrustedExternal,
        approveInPlaceUpdates: Boolean = false,
        onProgress: (StudioPlanRezProgress) -> Unit = {},
    ): StudioPlanRezOutcome {
        val regionInfo = session.region.value
        val regionId = canonicalRegionIdentity(regionInfo)
        val existingManifestOnDisk = findMatchingManifest(project)
        val initialManifest = existingManifestOnDisk?.takeIf { it.matchesProvenance(manifestProvenance) }
        val persistProjectId = if (initialManifest == null && existingManifestOnDisk != null) {
            UUID.randomUUID().toString()
        } else {
            project.manifest.projectId
        }
        val activeProvenanceToken = initialManifest?.provenanceToken?.takeIf { it.isNotBlank() }
            ?: StudioBuildSyncManifest.generateProvenanceToken()
        val initialPromotedTextures = LinkedHashMap<UUID, UUID>(initialManifest?.promotedTextureUuids().orEmpty())
        val initialPromotedMaterials = LinkedHashMap<UUID, UUID>(initialManifest?.promotedMaterialUuids().orEmpty())

        val initialPlan = planReconciliation(
            project = project,
            manifest = initialManifest,
            provenance = manifestProvenance,
            anchorOverride = anchorOverride,
            promotedTextures = initialPromotedTextures,
            promotedMaterials = initialPromotedMaterials,
            relativeToRoot = relativeToRoot,
        ) ?: return StudioPlanRezOutcome.Blocked(
            evaluateStudioProjectPreflight(
                connectionState = session.state.value,
                parcel = session.parcel.value,
                selfId = session.selfId,
                activeGroupId = session.activeGroupId.value,
                groups = session.groups.value,
                rlvaAllowsRez = session.rlvaAllowsRez,
                rlvaAllowsEdit = session.rlvaAllowsEdit,
                project = project,
                requiredNewPrims = project.prims.size,
                anchorAvailable = false,
                hasModifyMaterialParamsCapability = session.hasModifyMaterialParamsCapability,
                hasRenderMaterialsCapability = session.hasRenderMaterialsCapability,
                hasObjectMediaCapability = session.hasObjectMediaCapability,
                promotedTextureIds = initialPromotedTextures.keys,
                localMeshRegistry = localMeshRegistry,
            ),
        )

        val preflight = evaluateStudioProjectPreflight(
            connectionState = session.state.value,
            parcel = session.parcel.value,
            selfId = session.selfId,
            activeGroupId = session.activeGroupId.value,
            groups = session.groups.value,
            rlvaAllowsRez = session.rlvaAllowsRez,
            rlvaAllowsEdit = session.rlvaAllowsEdit,
            project = project,
            requiredNewPrims = initialPlan.primsToRezCount,
            anchorAvailable = true,
            hasModifyMaterialParamsCapability = session.hasModifyMaterialParamsCapability,
            hasRenderMaterialsCapability = session.hasRenderMaterialsCapability,
            hasObjectMediaCapability = session.hasObjectMediaCapability,
            promotedTextureIds = initialPromotedTextures.keys,
            existingLiveLandImpact = estimateExistingLiveLandImpact(initialPlan, deletionPolicy = deletionPolicy),
            localMeshRegistry = localMeshRegistry,
        )
        if (!preflight.canRez) {
            return StudioPlanRezOutcome.Blocked(preflight)
        }
        if (initialPlan.updateCount > 0 && !approveInPlaceUpdates) {
            return StudioPlanRezOutcome.Blocked(
                preflight.copy(blockers = preflight.blockers + StudioPlanPreflightBlocker.InPlaceUpdateApprovalRequired(initialPlan.updateCount)),
            )
        }

        if (initialPlan.hasConflicts && conflictResolution == StudioBuildConflictResolution.PAUSE_ON_CONFLICT) {
            return StudioPlanRezOutcome.ConflictDetected(
                conflicts = initialPlan.conflictedItems,
                pendingNewCount = initialPlan.newCount,
                pendingUpdateCount = initialPlan.updateCount,
                unchangedCount = initialPlan.unchangedCount,
            )
        }

        val preparedUploads = assetUploader.prepareUploads(
            project = project,
            uploadBundledAssets = uploadBundledAssets,
            initialPromotedTextures = initialPromotedTextures,
            initialPromotedMaterials = initialPromotedMaterials,
        )
        val uploadPlan = preparedUploads.uploadPlan
        val bundledTextureIds = preparedUploads.bundledTextureIds
        val bundledSculptIds = preparedUploads.bundledSculptIds
        val bundledMaterialIds = preparedUploads.bundledMaterialIds
        val textureUploadQueue = preparedUploads.textureUploadQueue
        val materialUploadQueue = preparedUploads.materialUploadQueue

        // Fail closed before Phase 1: a missing payload must not become a silently
        // sanitized face/material on a completed rez, and no upload fee is spent first.
        if (preparedUploads.missingTextureIds.isNotEmpty() || preparedUploads.missingMaterialIds.isNotEmpty()) {
            return StudioPlanRezOutcome.Failed(
                rezzedCount = 0,
                localIds = emptyList(),
                failureReason = StudioPlanRezFailureReason.MissingBundledAssetPayload(
                    missingTextureIds = preparedUploads.missingTextureIds,
                    missingMaterialIds = preparedUploads.missingMaterialIds,
                ),
            )
        }

        // Fail closed before Phase 1: every queued local asset must have a prequoted
        // AssetUploadQuote, and any non-zero L$ total must be within an explicit approved cap.
        val uploadFeeBlocker = assetUploader.validateUploadQuotesAndFeeApproval(
            textureUploadQueue = textureUploadQueue,
            materialUploadQueue = materialUploadQueue,
            prequotedTextureUploads = prequotedTextureUploads,
            prequotedMaterialUploads = prequotedMaterialUploads,
            approvedUploadFeeLinden = approvedUploadFeeLinden,
        )
        if (uploadFeeBlocker != null) {
            return StudioPlanRezOutcome.Blocked(
                preflight.copy(blockers = preflight.blockers + uploadFeeBlocker),
            )
        }

        // Fail closed before Phase 1: if promoting queued bundled/local assets will cause any
        // previously synced prim to require an in-place update, require explicit approval before
        // spending L$ upload fees.
        if (initialManifest != null &&
            !approveInPlaceUpdates &&
            (textureUploadQueue.isNotEmpty() || materialUploadQueue.isNotEmpty())
        ) {
            val predictedPlan = planReconciliationWithPredictedPromotions(
                project = project,
                manifest = initialManifest,
                provenance = manifestProvenance,
                anchorOverride = initialPlan.anchorPosition,
                initialPromotedTextures = initialPromotedTextures,
                initialPromotedMaterials = initialPromotedMaterials,
                queuedTextureIds = textureUploadQueue.map { it.localTextureId },
                queuedMaterialIds = materialUploadQueue,
                relativeToRoot = relativeToRoot,
            )
            if (predictedPlan != null && predictedPlan.updateCount > 0) {
                return StudioPlanRezOutcome.Blocked(
                    preflight.copy(
                        blockers = preflight.blockers +
                            StudioPlanPreflightBlocker.InPlaceUpdateApprovalRequired(predictedPlan.updateCount),
                    ),
                )
            }
        }

        val primActionsCount = initialPlan.items.count { item ->
            item.kind == StudioBuildReconcileActionKind.REZ_NEW ||
                item.kind == StudioBuildReconcileActionKind.UPDATE_IN_PLACE ||
                (
                    item.kind == StudioBuildReconcileActionKind.CONFLICT_REMOTE_DRIFT &&
                        conflictResolution == StudioBuildConflictResolution.OVERWRITE_REMOTE
                    )
        }
        val willNeedLink = linksetReconciler.hasPlannedPhase4LinkWork(
            prims = project.prims,
            initialPlan = initialPlan,
            syncedRecordsByProjectPrim = initialManifest?.prims.orEmpty(),
        )
        val totalSteps = (textureUploadQueue.size + materialUploadQueue.size + primActionsCount + if (willNeedLink) 1 else 0)
            .coerceAtLeast(1)

        val stateLock = Any()
        var completedSteps = 0
        var lastReportedStep = 0
        var uploadedTexturesCount = 0
        var uploadedMaterialsCount = 0
        var rezzedCount = 0
        var updatedCount = 0
        var skippedCount = 0
        var deletedCount = 0
        var untrackedCount = 0
        var manifestDirty = false
        var manifestPersisted = initialManifest != null
        val promotedTextureMap = LinkedHashMap<UUID, UUID>(initialPromotedTextures)
        val promotedMaterialMap = LinkedHashMap<UUID, UUID>(initialPromotedMaterials)
        val trackedLocalIds = ArrayList<Long>(project.prims.size)
        val liveLocalIdsByProjectPrim = LinkedHashMap<Long, Long>(project.prims.size)
        val newlyRezzedLocalIds = HashSet<Long>()
        val deferredFlagFinalizations = ArrayList<Pair<Long, StudioPlanFlags>>()
        val pendingDeselectLocalIds = ArrayList<Long>()
        val syncedProjectPrimIds = HashSet<Long>()
        val manifestPrims = LinkedHashMap<Long, StudioBuildSyncPrimRecord>(initialManifest?.prims.orEmpty())

        fun emitProgressLocked(
            phase: StudioPlanRezPhase,
            activeLabel: String,
            forCompletion: Boolean = false,
        ) {
            val rawStep = if (forCompletion) completedSteps else completedSteps + 1
            val step = rawStep.coerceAtLeast(lastReportedStep).coerceIn(1, totalSteps)
            lastReportedStep = step
            onProgress(
                StudioPlanRezProgress(
                    phase = phase,
                    currentStep = step,
                    totalSteps = totalSteps,
                    rezzedPrimsCount = rezzedCount,
                    totalPrimsCount = project.prims.size,
                    uploadedTexturesCount = uploadedTexturesCount,
                    totalTexturesCount = textureUploadQueue.size,
                    activeLabel = activeLabel,
                    updatedPrimsCount = updatedCount,
                    uploadedMaterialsCount = uploadedMaterialsCount,
                    totalMaterialsCount = materialUploadQueue.size,
                ),
            )
        }

        suspend fun persistManifestSnapshot(force: Boolean = false) {
            val store = manifestStore ?: return
            if (accountScope.isBlank()) return
            val snapshot = synchronized(stateLock) {
                if (!force && !manifestDirty) return
                manifestDirty = false
                StudioBuildSyncManifest(
                    accountScope = accountScope,
                    projectId = persistProjectId,
                    projectName = project.manifest.projectName,
                    regionId = regionId,
                    regionName = regionInfo?.name.orEmpty(),
                    anchorPosition = listOf(initialPlan.anchorPosition.x, initialPlan.anchorPosition.y, initialPlan.anchorPosition.z),
                    promotedTextures = promotedTextureMap.entries.associate { it.key.toString() to it.value.toString() },
                    promotedMaterials = promotedMaterialMap.entries.associate { it.key.toString() to it.value.toString() },
                    prims = manifestPrims.toMap(),
                    updatedAtUtc = Instant.now().toString(),
                    provenanceToken = activeProvenanceToken,
                )
            }
            withContext(NonCancellable) {
                withContext(manifestIoDispatcher) {
                    store.save(snapshot)
                }
            }
            synchronized(stateLock) {
                manifestPersisted = true
            }
        }

        suspend fun executeRezPhases(): StudioPlanRezOutcome {
            // Phase 1: Upload and promote un-promoted bundled/local textures with bounded concurrency.
            if (textureUploadQueue.isNotEmpty()) {
                assetUploader.uploadTextures(
                    project = project,
                    textureUploadQueue = textureUploadQueue,
                    prequotedTextureUploads = prequotedTextureUploads,
                    approvedUploadFeeLinden = approvedUploadFeeLinden,
                    onBeforeUpload = { label ->
                        synchronized(stateLock) {
                            emitProgressLocked(StudioPlanRezPhase.UPLOADING_TEXTURES, label)
                        }
                    },
                    onUploaded = { localTextureId, serverAssetId, label ->
                        synchronized(stateLock) {
                            promotedTextureMap[localTextureId] = serverAssetId
                            uploadedTexturesCount += 1
                            completedSteps += 1
                            manifestDirty = true
                            emitProgressLocked(
                                phase = StudioPlanRezPhase.UPLOADING_TEXTURES,
                                activeLabel = label,
                                forCompletion = true,
                            )
                        }
                    },
                )
                persistManifestSnapshot()
            }

            // Phase 2: Upload and promote bundled glTF 2.0 PBR materials after all Phase 1 textures complete.
            if (materialUploadQueue.isNotEmpty()) {
                val promotedTexturesSnapshot = synchronized(stateLock) { promotedTextureMap.toMap() }
                assetUploader.uploadMaterials(
                    project = project,
                    materialUploadQueue = materialUploadQueue,
                    resolvedPbrMaterials = uploadPlan.resolvedPbrMaterials,
                    promotedTexturesSnapshot = promotedTexturesSnapshot,
                    bundledTextureIds = bundledTextureIds,
                    prequotedMaterialUploads = prequotedMaterialUploads,
                    approvedUploadFeeLinden = approvedUploadFeeLinden,
                    onBeforeUpload = { label ->
                        synchronized(stateLock) {
                            emitProgressLocked(StudioPlanRezPhase.UPLOADING_MATERIALS, label)
                        }
                    },
                    onUploaded = { localMaterialId, serverAssetId, label ->
                        synchronized(stateLock) {
                            promotedMaterialMap[localMaterialId] = serverAssetId
                            uploadedMaterialsCount += 1
                            completedSteps += 1
                            manifestDirty = true
                            emitProgressLocked(
                                phase = StudioPlanRezPhase.UPLOADING_MATERIALS,
                                activeLabel = label,
                                forCompletion = true,
                            )
                        }
                    },
                )
                persistManifestSnapshot()
            }

            // Recompute hashes with newly promoted texture/material UUIDs so manifest records match.
            val reconcilePlan = if (uploadedTexturesCount > 0 || uploadedMaterialsCount > 0) {
                planReconciliation(
                    project = project,
                    manifest = initialManifest,
                    provenance = manifestProvenance,
                    anchorOverride = initialPlan.anchorPosition,
                    promotedTextures = promotedTextureMap,
                    promotedMaterials = promotedMaterialMap,
                    relativeToRoot = relativeToRoot,
                ) ?: initialPlan
            } else {
                initialPlan
            }

            if (reconcilePlan.updateCount > 0 && !approveInPlaceUpdates) {
                return StudioPlanRezOutcome.Blocked(
                    preflight.copy(
                        blockers = preflight.blockers +
                            StudioPlanPreflightBlocker.InPlaceUpdateApprovalRequired(reconcilePlan.updateCount),
                    ),
                )
            }

            if (reconcilePlan.hasConflicts && conflictResolution == StudioBuildConflictResolution.PAUSE_ON_CONFLICT) {
                return StudioPlanRezOutcome.ConflictDetected(
                    conflicts = reconcilePlan.conflictedItems,
                    pendingNewCount = reconcilePlan.newCount,
                    pendingUpdateCount = reconcilePlan.updateCount,
                    unchangedCount = reconcilePlan.unchangedCount,
                )
            }

            val projectPrimsById = project.prims.associateBy { it.localId }
            val targetTopologyByProjectPrim = resolveProjectLinksetTopologies(project.prims)

            val knownLocalIds = HashSet<Long>()
            session.scene.forEachObject { obj -> val _ = knownLocalIds.add(obj.localId) }

            // Phase 3: Sequential prim rez / in-place reconciliation.
            val pendingMaterials = PendingMaterialBatches()
            val deferredSyncHashTargets = LinkedHashMap<Long, String>()
            val pendingPhase4SyncHashTargets = LinkedHashMap<Long, String>()
            val phase4DeferredTopologyPrimIds = HashSet<Long>()
            val updatedLiveWorldTransforms = HashMap<Long, Pair<Vec3, Quat>>()
            val movedOrRotatedLiveParentIds = HashSet<Long>()
            val compensatedUnchangedLocalIds = HashSet<Long>()

            fun hasMovedLiveAncestor(localId: Long): Boolean {
                var depth = 0
                val visited = HashSet<Long>()
                val _ = visited.add(localId)
                var parentId = session.scene.get(localId)?.parentId ?: 0L
                while (parentId != 0L && visited.add(parentId) && depth < 8) {
                    if (parentId in movedOrRotatedLiveParentIds) return true
                    parentId = session.scene.get(parentId)?.parentId ?: 0L
                    depth += 1
                }
                return false
            }

            fun hasWorldTransformChanged(
                previousPosition: Vec3,
                previousRotation: Quat,
                targetPosition: Vec3,
                targetRotation: Quat,
            ): Boolean {
                val dx = targetPosition.x - previousPosition.x
                val dy = targetPosition.y - previousPosition.y
                val dz = targetPosition.z - previousPosition.z
                if (dx * dx + dy * dy + dz * dz > 1e-10f) return true
                val prevRot = previousRotation.normalized()
                val nextRot = targetRotation.normalized()
                val dot = prevRot.x * nextRot.x +
                    prevRot.y * nextRot.y +
                    prevRot.z * nextRot.z +
                    prevRot.w * nextRot.w
                val sign = if (dot < 0f) -1f else 1f
                return kotlin.math.abs(prevRot.x - nextRot.x * sign) > 1e-5f ||
                    kotlin.math.abs(prevRot.y - nextRot.y * sign) > 1e-5f ||
                    kotlin.math.abs(prevRot.z - nextRot.z * sign) > 1e-5f ||
                    kotlin.math.abs(prevRot.w - nextRot.w * sign) > 1e-5f
            }

            val failedMaterialPrimIds = LinkedHashSet<Long>()
            val failedMediaPrimIds = LinkedHashSet<Long>()
            val phase3Items = linksetReconciler.orderPhase3Items(
                items = reconcilePlan.items,
                conflictResolution = conflictResolution,
            )
            for (item in phase3Items) {
                val prim = item.prim
                val isRoot = prim.parentId == 0L

                when (item.kind) {
                    StudioBuildReconcileActionKind.SKIP_UNCHANGED -> {
                        item.existingLocalId?.let { existingId ->
                            if (hasMovedLiveAncestor(existingId)) {
                                currentCoroutineContext().ensureActive()
                                if (session.state.value != ConnectionState.CONNECTED) {
                                    return StudioPlanRezOutcome.Interrupted(
                                        rezzedCount = rezzedCount,
                                        localIds = trackedLocalIds.toList(),
                                        interruptionReason = StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrims(
                                            rezzedCount = rezzedCount,
                                            totalPrims = project.prims.size,
                                        ),
                                    )
                                }
                                val (wirePosition, wireRotation) = propertyApplier.resolveWireTransform(
                                    localId = existingId,
                                    targetWorldPosition = item.targetPosition,
                                    targetWorldRotation = item.targetRotation,
                                    parentWorldTransformOverrides = updatedLiveWorldTransforms,
                                )
                                session.editObjectTransform(
                                    localId = existingId,
                                    position = wirePosition,
                                    rotationXyz = wireRotation.toPackedXyz(),
                                    scale = null,
                                )
                                updatedLiveWorldTransforms[existingId] =
                                    item.targetPosition to item.targetRotation.normalized()
                                val _ = compensatedUnchangedLocalIds.add(existingId)
                            }
                            trackedLocalIds += existingId
                            liveLocalIdsByProjectPrim[prim.localId] = existingId
                        }
                        skippedCount += 1
                        continue
                    }

                    StudioBuildReconcileActionKind.CONFLICT_REMOTE_DRIFT -> {
                        if (conflictResolution != StudioBuildConflictResolution.OVERWRITE_REMOTE) {
                            item.existingLocalId?.let { existingId ->
                                trackedLocalIds += existingId
                                liveLocalIdsByProjectPrim[prim.localId] = existingId
                            }
                            skippedCount += 1
                            continue
                        }
                    }

                    StudioBuildReconcileActionKind.UPDATE_IN_PLACE,
                    StudioBuildReconcileActionKind.REZ_NEW,
                    -> Unit
                }

                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED) {
                    return StudioPlanRezOutcome.Interrupted(
                        rezzedCount = rezzedCount,
                        localIds = trackedLocalIds.toList(),
                        interruptionReason = StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrims(
                            rezzedCount = rezzedCount,
                            totalPrims = project.prims.size,
                        ),
                    )
                }

                val isInPlaceUpdate = item.kind == StudioBuildReconcileActionKind.UPDATE_IN_PLACE ||
                    item.kind == StudioBuildReconcileActionKind.CONFLICT_REMOTE_DRIFT

                if (isInPlaceUpdate && item.existingLocalId != null) {
                    val existingLocalId = item.existingLocalId
                    val previousWorldTransform = session.scene.get(existingLocalId)?.let { liveObj ->
                        session.scene.worldTransform(liveObj) ?: (liveObj.position to liveObj.rotation.normalized())
                    }
                    onProgress(
                        StudioPlanRezProgress(
                            phase = StudioPlanRezPhase.UPDATING_PRIMS,
                            currentStep = completedSteps + 1,
                            totalSteps = totalSteps,
                            rezzedPrimsCount = rezzedCount,
                            totalPrimsCount = project.prims.size,
                            uploadedTexturesCount = uploadedTexturesCount,
                            totalTexturesCount = textureUploadQueue.size,
                            activeLabel = prim.name,
                            updatedPrimsCount = updatedCount,
                            uploadedMaterialsCount = uploadedMaterialsCount,
                            totalMaterialsCount = materialUploadQueue.size,
                        ),
                    )
                    val applyResult = propertyApplier.applyPrimProperties(
                        localId = existingLocalId,
                        fullId = item.existingFullId,
                        prim = prim,
                        targetPosition = item.targetPosition,
                        targetRotation = item.targetRotation,
                        promotedTextureMap = promotedTextureMap,
                        promotedMaterialMap = promotedMaterialMap,
                        bundledTextureIds = bundledTextureIds,
                        bundledMaterialIds = bundledMaterialIds,
                        projectPbrMaterials = uploadPlan.resolvedPbrMaterials,
                        isInPlaceUpdate = true,
                        pendingMaterials = pendingMaterials,
                        parentWorldTransformOverrides = updatedLiveWorldTransforms,
                        bundledSculptIds = bundledSculptIds,
                    )
                    updatedLiveWorldTransforms[existingLocalId] =
                        item.targetPosition to item.targetRotation.normalized()
                    if (previousWorldTransform != null &&
                        hasWorldTransformChanged(
                            previousPosition = previousWorldTransform.first,
                            previousRotation = previousWorldTransform.second,
                            targetPosition = item.targetPosition,
                            targetRotation = item.targetRotation,
                        )
                    ) {
                        val _ = movedOrRotatedLiveParentIds.add(existingLocalId)
                    }
                    if (applyResult.pbrBaseFetchFailed) {
                        val _ = failedMaterialPrimIds.add(prim.localId)
                    }
                    if (applyResult.mediaUpdateFailed) {
                        val _ = failedMediaPrimIds.add(prim.localId)
                    }
                    val flags = StudioPlanFlags.fromUpdateFlags(prim.updateFlags)
                    if (flags.usePhysics || flags.isTemporary) {
                        deferredFlagFinalizations += existingLocalId to flags
                    }
                    trackedLocalIds += existingLocalId
                    liveLocalIdsByProjectPrim[prim.localId] = existingLocalId
                    val _ = syncedProjectPrimIds.add(prim.localId)
                    updatedCount += 1
                    completedSteps += 1

                    val updatedLiveObj = session.scene.get(existingLocalId)
                    val resolvedFullId = updatedLiveObj?.fullId ?: item.existingFullId
                    if (resolvedFullId != null) {
                        val updatedProps = resolveAppliedObjectProperties(
                            fullId = resolvedFullId,
                            prim = prim,
                            cachedProps = session.objectProperties.value[resolvedFullId],
                        )
                        val priorRecord = manifestPrims[prim.localId]
                        val targetTopo = targetTopologyByProjectPrim.getValue(prim.localId)
                        val topologyChanged = priorRecord == null ||
                            priorRecord.lastSyncedLinksetRootProjectId != targetTopo.rootProjectId ||
                            priorRecord.lastSyncedLinkOrderIndex != targetTopo.childOrderIndex
                        val targetRootLiveId = if (targetTopo.isRoot) {
                            existingLocalId
                        } else {
                            liveLocalIdsByProjectPrim[targetTopo.rootProjectId]
                                ?: reconcilePlan.items.firstOrNull { it.prim.localId == targetTopo.rootProjectId }?.existingLocalId
                        }
                        val liveLinkMismatch = updatedLiveObj != null && (
                            (targetTopo.isRoot && updatedLiveObj.parentId != 0L) ||
                                (!targetTopo.isRoot && (targetRootLiveId == null || updatedLiveObj.parentId != targetRootLiveId))
                            )
                        val deferTopologyCommit = topologyChanged || liveLinkMismatch
                        val syncedHash = if (deferTopologyCommit) {
                            priorRecord?.lastSyncedPropertyHash.orEmpty()
                        } else if (applyResult.immediatePropertiesApplied && !applyResult.hasDeferredMaterials) {
                            item.projectPropertyHash
                        } else {
                            ""
                        }
                        if (applyResult.immediatePropertiesApplied) {
                            if (applyResult.hasDeferredMaterials) {
                                deferredSyncHashTargets[prim.localId] = item.projectPropertyHash
                                if (deferTopologyCommit) {
                                    val _ = phase4DeferredTopologyPrimIds.add(prim.localId)
                                }
                            } else if (deferTopologyCommit) {
                                pendingPhase4SyncHashTargets[prim.localId] = item.projectPropertyHash
                            }
                        }
                        manifestPrims[prim.localId] = StudioBuildSyncPrimRecord(
                            localPrimId = prim.localId,
                            gridFullId = resolvedFullId.toString(),
                            lastGridLocalId = existingLocalId,
                            lastSyncedPropertyHash = syncedHash,
                            lastLivePropertyHash = updatedLiveObj?.let {
                                computeLiveObjectHash(it, session.scene, updatedProps)
                            },
                            isLinksetRoot = if (deferTopologyCommit && priorRecord != null) {
                                priorRecord.isLinksetRoot
                            } else {
                                targetTopo.isRoot
                            },
                            updatedAtUtc = Instant.now().toString(),
                            lastSyncedLinksetRootProjectId = if (deferTopologyCommit) {
                                priorRecord?.lastSyncedLinksetRootProjectId
                            } else {
                                targetTopo.rootProjectId
                            },
                            lastSyncedLinkOrderIndex = if (deferTopologyCommit) {
                                priorRecord?.lastSyncedLinkOrderIndex
                            } else {
                                targetTopo.childOrderIndex
                            },
                        )
                        manifestDirty = true
                        persistManifestSnapshot()
                    }
                } else {
                    onProgress(
                        StudioPlanRezProgress(
                            phase = StudioPlanRezPhase.REZZING_PRIMS,
                            currentStep = completedSteps + 1,
                            totalSteps = totalSteps,
                            rezzedPrimsCount = rezzedCount,
                            totalPrimsCount = project.prims.size,
                            uploadedTexturesCount = uploadedTexturesCount,
                            totalTexturesCount = textureUploadQueue.size,
                            activeLabel = prim.name,
                            updatedPrimsCount = updatedCount,
                            uploadedMaterialsCount = uploadedMaterialsCount,
                            totalMaterialsCount = materialUploadQueue.size,
                        ),
                    )
                    val preset = inferPrimPreset(prim.params)
                    val rezTarget = primCorrelator.rezPrim(
                        preset = preset,
                        addFlags = SimObject.FLAGS_CREATE_SELECTED,
                    ) ?: return StudioPlanRezOutcome.Failed(
                        rezzedCount = rezzedCount,
                        localIds = trackedLocalIds.toList(),
                        failureReason = StudioPlanRezFailureReason.RezBlockedBySession(primName = prim.name),
                    )

                    val matched = primCorrelator.awaitNextRezzedPrim(
                        knownLocalIds = knownLocalIds,
                        rezTarget = rezTarget,
                        preset = preset,
                    ) ?: return if (session.state.value != ConnectionState.CONNECTED) {
                        StudioPlanRezOutcome.Interrupted(
                            rezzedCount = rezzedCount,
                            localIds = trackedLocalIds.toList(),
                            interruptionReason = StudioPlanRezInterruptionReason.DisconnectedAwaitingObjectUpdate(
                                primName = prim.name,
                            ),
                        )
                    } else {
                        StudioPlanRezOutcome.Failed(
                            rezzedCount = rezzedCount,
                            localIds = trackedLocalIds.toList(),
                            failureReason = StudioPlanRezFailureReason.ObjectUpdateTimedOut(primName = prim.name),
                        )
                    }

                    val assignedLocalId = matched.localId
                    val _ = knownLocalIds.add(assignedLocalId)
                    trackedLocalIds += assignedLocalId
                    liveLocalIdsByProjectPrim[prim.localId] = assignedLocalId
                    val _ = newlyRezzedLocalIds.add(assignedLocalId)
                    rezzedCount += 1

                    currentCoroutineContext().ensureActive()
                    if (session.state.value != ConnectionState.CONNECTED) {
                        val liveObj = session.scene.get(assignedLocalId)
                        liveObj?.fullId?.let { fullId ->
                            manifestPrims[prim.localId] = StudioBuildSyncPrimRecord(
                                localPrimId = prim.localId,
                                gridFullId = fullId.toString(),
                                lastGridLocalId = assignedLocalId,
                                lastSyncedPropertyHash = "",
                                lastLivePropertyHash = computeLiveObjectHash(
                                    liveObj,
                                    session.scene,
                                    session.objectProperties.value[fullId],
                                ),
                                isLinksetRoot = isRoot,
                                updatedAtUtc = Instant.now().toString(),
                            )
                            manifestDirty = true
                            persistManifestSnapshot()
                        }
                        return StudioPlanRezOutcome.Interrupted(
                            rezzedCount = rezzedCount,
                            localIds = trackedLocalIds.toList(),
                            interruptionReason = StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrim(
                                primName = prim.name,
                            ),
                        )
                    }

                    val liveBeforeApply = session.scene.get(assignedLocalId)
                    val preApplyFullId = liveBeforeApply?.fullId
                    if (preApplyFullId != null &&
                        session.hasObjectMediaCapability &&
                        prim.mediaEntries.any { it != null }
                    ) {
                        manifestPrims[prim.localId] = StudioBuildSyncPrimRecord(
                            localPrimId = prim.localId,
                            gridFullId = preApplyFullId.toString(),
                            lastGridLocalId = assignedLocalId,
                            lastSyncedPropertyHash = "",
                            lastLivePropertyHash = null,
                            isLinksetRoot = isRoot,
                            updatedAtUtc = Instant.now().toString(),
                        )
                        manifestDirty = true
                        persistManifestSnapshot()
                    }
                    val applyResult = propertyApplier.applyPrimProperties(
                        localId = assignedLocalId,
                        fullId = liveBeforeApply?.fullId,
                        prim = prim,
                        targetPosition = item.targetPosition,
                        targetRotation = item.targetRotation,
                        promotedTextureMap = promotedTextureMap,
                        promotedMaterialMap = promotedMaterialMap,
                        bundledTextureIds = bundledTextureIds,
                        bundledMaterialIds = bundledMaterialIds,
                        projectPbrMaterials = uploadPlan.resolvedPbrMaterials,
                        isInPlaceUpdate = false,
                        pendingMaterials = pendingMaterials,
                        bundledSculptIds = bundledSculptIds,
                    )
                    if (applyResult.pbrBaseFetchFailed) {
                        val _ = failedMaterialPrimIds.add(prim.localId)
                    }
                    if (applyResult.mediaUpdateFailed) {
                        val _ = failedMediaPrimIds.add(prim.localId)
                    }
                    val flags = StudioPlanFlags.fromUpdateFlags(prim.updateFlags)
                    if (flags.usePhysics || flags.isTemporary) {
                        deferredFlagFinalizations += assignedLocalId to flags
                    }
                    if (matched.needsDeselect) {
                        pendingDeselectLocalIds += assignedLocalId
                    }

                    val _ = syncedProjectPrimIds.add(prim.localId)
                    val liveAfterApply = session.scene.get(assignedLocalId)
                    val confirmedFullId = liveAfterApply?.fullId ?: liveBeforeApply?.fullId
                    if (confirmedFullId != null) {
                        val confirmedProps = resolveAppliedObjectProperties(
                            fullId = confirmedFullId,
                            prim = prim,
                            cachedProps = session.objectProperties.value[confirmedFullId],
                        )
                        val targetTopo = targetTopologyByProjectPrim.getValue(prim.localId)
                        val deferTopologyCommit = !targetTopo.isRoot
                        val syncedHash = if (deferTopologyCommit) {
                            ""
                        } else if (applyResult.immediatePropertiesApplied && !applyResult.hasDeferredMaterials) {
                            item.projectPropertyHash
                        } else {
                            ""
                        }
                        if (applyResult.immediatePropertiesApplied) {
                            if (applyResult.hasDeferredMaterials) {
                                deferredSyncHashTargets[prim.localId] = item.projectPropertyHash
                                if (deferTopologyCommit) {
                                    val _ = phase4DeferredTopologyPrimIds.add(prim.localId)
                                }
                            } else if (deferTopologyCommit) {
                                pendingPhase4SyncHashTargets[prim.localId] = item.projectPropertyHash
                            }
                        }
                        manifestPrims[prim.localId] = StudioBuildSyncPrimRecord(
                            localPrimId = prim.localId,
                            gridFullId = confirmedFullId.toString(),
                            lastGridLocalId = assignedLocalId,
                            lastSyncedPropertyHash = syncedHash,
                            lastLivePropertyHash = liveAfterApply?.let {
                                computeLiveObjectHash(it, session.scene, confirmedProps)
                            },
                            isLinksetRoot = targetTopo.isRoot,
                            updatedAtUtc = Instant.now().toString(),
                            lastSyncedLinksetRootProjectId = if (deferTopologyCommit) null else targetTopo.rootProjectId,
                            lastSyncedLinkOrderIndex = if (deferTopologyCommit) null else targetTopo.childOrderIndex,
                        )
                        manifestDirty = true
                        persistManifestSnapshot()
                    }
                    completedSteps += 1
                }
            }

            // Phase 3.25: Flush cross-prim material batches before Phase 4 delinking, linking, and
            // deferred physics/temporary flag finalization.
            if (pendingMaterials.isNotEmpty()) {
                fun refreshLiveHashesForPrims(projectPrimIds: Iterable<Long>) {
                    for (projectPrimId in projectPrimIds) {
                        val existingRecord = manifestPrims[projectPrimId] ?: continue
                        val liveObj = liveLocalIdsByProjectPrim[projectPrimId]?.let { session.scene.get(it) } ?: continue
                        val cachedProps = liveObj.fullId?.let { session.objectProperties.value[it] }
                        val refreshedProps = resolveAppliedObjectPropertiesOrCached(
                            fullId = liveObj.fullId,
                            prim = projectPrimsById[projectPrimId],
                            cachedProps = cachedProps,
                        )
                        val refreshedLiveHash = computeLiveObjectHash(liveObj, session.scene, refreshedProps)
                        if (existingRecord.lastLivePropertyHash != refreshedLiveHash) {
                            manifestPrims[projectPrimId] = existingRecord.copy(
                                lastLivePropertyHash = refreshedLiveHash,
                                updatedAtUtc = Instant.now().toString(),
                            )
                            manifestDirty = true
                        }
                    }
                }

                val flushResult = propertyApplier.flushPendingMaterials(
                    pendingMaterials = pendingMaterials,
                    expectedRegionId = regionId,
                    onChunkFlushed = { touchedPrimIds ->
                        refreshLiveHashesForPrims(touchedPrimIds)
                        if (manifestDirty) {
                            persistManifestSnapshot()
                        }
                    },
                )
                when (flushResult) {
                    MaterialBatchFlushResult.Disconnected -> {
                        refreshLiveHashesForPrims(deferredSyncHashTargets.keys)
                        return StudioPlanRezOutcome.Interrupted(
                            rezzedCount = rezzedCount,
                            localIds = trackedLocalIds.toList(),
                            interruptionReason = StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrims(
                                rezzedCount = rezzedCount,
                                totalPrims = project.prims.size,
                            ),
                        )
                    }

                    is MaterialBatchFlushResult.Flushed -> {
                        val _ = failedMaterialPrimIds.addAll(flushResult.failedMaterialPrimIds)
                        for ((projectPrimId, targetHash) in deferredSyncHashTargets) {
                            if (projectPrimId in flushResult.failedMaterialPrimIds) continue
                            val existingRecord = manifestPrims[projectPrimId] ?: continue
                            val liveObj = liveLocalIdsByProjectPrim[projectPrimId]?.let { session.scene.get(it) }
                            val cachedProps = liveObj?.fullId?.let { session.objectProperties.value[it] }
                            val refreshedProps = resolveAppliedObjectPropertiesOrCached(
                                fullId = liveObj?.fullId,
                                prim = projectPrimsById[projectPrimId],
                                cachedProps = cachedProps,
                            )
                            if (projectPrimId in phase4DeferredTopologyPrimIds) {
                                pendingPhase4SyncHashTargets[projectPrimId] = targetHash
                                manifestPrims[projectPrimId] = existingRecord.copy(
                                    lastLivePropertyHash = liveObj?.let {
                                        computeLiveObjectHash(it, session.scene, refreshedProps)
                                    } ?: existingRecord.lastLivePropertyHash,
                                    updatedAtUtc = Instant.now().toString(),
                                )
                            } else {
                                manifestPrims[projectPrimId] = existingRecord.copy(
                                    lastSyncedPropertyHash = targetHash,
                                    lastLivePropertyHash = liveObj?.let {
                                        computeLiveObjectHash(it, session.scene, refreshedProps)
                                    } ?: existingRecord.lastLivePropertyHash,
                                    updatedAtUtc = Instant.now().toString(),
                                )
                            }
                            manifestDirty = true
                        }
                        if (manifestDirty) {
                            persistManifestSnapshot()
                        }
                    }
                }
            }

            // Phase 3.5: Process manifest prims removed from project.prims according to deletionPolicy.
            if (reconcilePlan.removedItems.isNotEmpty()) {
                val survivingLiveIds = liveLocalIdsByProjectPrim.values.toSet()
                when (deletionPolicy) {
                    StudioBuildDeletionPolicy.UNTRACK_ONLY -> {
                        for (removed in reconcilePlan.removedItems) {
                            if (manifestPrims.remove(removed.localPrimId) != null) {
                                untrackedCount += 1
                                manifestDirty = true
                            }
                        }
                        if (manifestDirty) {
                            persistManifestSnapshot()
                        }
                    }

                    StudioBuildDeletionPolicy.DELETE_REMOTE -> {
                        for (removed in reconcilePlan.removedItems) {
                            currentCoroutineContext().ensureActive()
                            if (session.state.value != ConnectionState.CONNECTED || canonicalRegionIdentity(session.region.value) != regionId) {
                                return StudioPlanRezOutcome.Interrupted(
                                    rezzedCount = rezzedCount,
                                    localIds = trackedLocalIds.toList(),
                                    interruptionReason = StudioPlanRezInterruptionReason.ConnectionLost,
                                )
                            }
                            val expectedFullId = removed.manifestRecord.gridFullUuidOrNull()
                                ?.takeUnless { it == UUID(0L, 0L) } ?: continue
                            val liveObj = session.scene.findByFullId(expectedFullId)
                                ?.takeIf { it.fullId == expectedFullId && session.scene.get(it.localId)?.fullId == expectedFullId }
                            if (liveObj == null) {
                                if (removed.isLiveInScene ||
                                    removed.manifestRecord.lastGridLocalId?.let { session.scene.get(it) } != null
                                ) {
                                    continue
                                }
                                if (manifestPrims.remove(removed.localPrimId) != null) {
                                    untrackedCount += 1
                                    manifestDirty = true
                                }
                                persistManifestSnapshot()
                                continue
                            }
                            val liveId = liveObj.localId
                            val liveChildren = linksetReconciler.findLiveChildren(liveId)
                            val isChild = liveObj.parentId != 0L
                            if (isChild || liveChildren.isNotEmpty()) {
                                val idsToDelink = when {
                                    isChild && liveChildren.isNotEmpty() -> listOf(liveId) + liveChildren
                                    isChild -> listOf(liveId)
                                    else -> liveChildren
                                }
                                if (session.scene.get(liveId)?.fullId != expectedFullId) continue
                                session.delinkObjects(idsToDelink)
                                val _ = linksetReconciler.awaitPrimSafeToDelete(liveId, survivingLiveIds)
                            }
                            if (session.state.value != ConnectionState.CONNECTED || canonicalRegionIdentity(session.region.value) != regionId) {
                                return StudioPlanRezOutcome.Interrupted(
                                    rezzedCount = rezzedCount,
                                    localIds = trackedLocalIds.toList(),
                                    interruptionReason = StudioPlanRezInterruptionReason.ConnectionLost,
                                )
                            }
                            if (session.scene.get(liveId)?.fullId != expectedFullId) continue
                            if (!linksetReconciler.isPrimSafeToDelete(liveId, survivingLiveIds)) {
                                continue
                            }
                            if (session.scene.get(liveId)?.fullId != expectedFullId) continue
                            session.deleteObject(liveId)
                            val _ = manifestPrims.remove(removed.localPrimId)
                            deletedCount += 1
                            manifestDirty = true
                            persistManifestSnapshot()
                        }
                    }
                }
            }

            // Phase 4: Delink detached or re-parented prims, then partition project.prims into
            // independent linksets by parentId and link every unlinked linkset.
            // Region-local IDs may be recycled while waiting for simulator confirmation.
            // Reuse the global UUIDs already recorded during this sync; missing identity is not confirmation.
            val expectedPhase4Ids = liveLocalIdsByProjectPrim.mapNotNull { (projectId, liveId) ->
                manifestPrims[projectId]?.gridFullUuidOrNull()
                    ?.takeUnless { it == UUID(0L, 0L) }
                    ?.let { liveId to it }
            }.toMap()
            val orderDivergentRoots = linksetReconciler.findOrderDivergentLinksetRoots(
                prims = project.prims,
                liveLocalIdsByProjectPrim = liveLocalIdsByProjectPrim,
                expectedIds = expectedPhase4Ids,
                syncedRecordsByProjectPrim = manifestPrims,
            )
            val orderDivergentRootLiveIds = orderDivergentRoots.mapNotNull { liveLocalIdsByProjectPrim[it] }.toSet()
            val delinkIds = linksetReconciler.collectDelinkIds(
                prims = project.prims,
                liveLocalIdsByProjectPrim = liveLocalIdsByProjectPrim,
                expectedIds = expectedPhase4Ids,
                syncedRecordsByProjectPrim = manifestPrims,
            )
            val delinkedLocalIds = HashSet<Long>(delinkIds.size)
            val unconfirmedDelinkLocalIds = HashSet<Long>()
            var emittedLinkingProgress = false
            if (delinkIds.isNotEmpty()) {
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED ||
                    canonicalRegionIdentity(session.region.value) != regionId
                ) {
                    return StudioPlanRezOutcome.Interrupted(
                        rezzedCount = rezzedCount,
                        localIds = trackedLocalIds.toList(),
                        interruptionReason = StudioPlanRezInterruptionReason.DisconnectedBeforeLinking(
                            rezzedCount = rezzedCount,
                        ),
                    )
                }
                onProgress(
                    StudioPlanRezProgress(
                        phase = StudioPlanRezPhase.LINKING,
                        currentStep = completedSteps + 1,
                        totalSteps = totalSteps,
                        rezzedPrimsCount = rezzedCount,
                        totalPrimsCount = project.prims.size,
                        uploadedTexturesCount = uploadedTexturesCount,
                        totalTexturesCount = textureUploadQueue.size,
                        activeLabel = project.manifest.projectName,
                        updatedPrimsCount = updatedCount,
                        uploadedMaterialsCount = uploadedMaterialsCount,
                        totalMaterialsCount = materialUploadQueue.size,
                    ),
                )
                emittedLinkingProgress = true
                val eligibleDelinkIds = delinkIds.filter { id ->
                    val expected = expectedPhase4Ids[id]
                    expected != null && session.scene.get(id)?.fullId == expected
                }
                if (eligibleDelinkIds.isNotEmpty()) {
                    session.delinkObjects(eligibleDelinkIds)
                }
                val confirmedDelinkIds = linksetReconciler.awaitPrimsDelinked(eligibleDelinkIds, regionId, expectedPhase4Ids)
                if (session.state.value != ConnectionState.CONNECTED ||
                    canonicalRegionIdentity(session.region.value) != regionId
                ) {
                    return StudioPlanRezOutcome.Interrupted(
                        rezzedCount = rezzedCount,
                        localIds = trackedLocalIds.toList(),
                        interruptionReason = StudioPlanRezInterruptionReason.DisconnectedBeforeLinking(
                            rezzedCount = rezzedCount,
                        ),
                    )
                }
                val _ = delinkedLocalIds.addAll(confirmedDelinkIds)
                for (id in delinkIds) {
                    if (id !in confirmedDelinkIds) {
                        val _ = unconfirmedDelinkLocalIds.add(id)
                    }
                }
            }

            val linksetGroups = linksetReconciler.buildLinksetGroups(project.prims, liveLocalIdsByProjectPrim)
            val linksetsNeedingLink = linksetGroups.filter { group ->
                val rootLiveId = group.first()
                rootLiveId in orderDivergentRootLiveIds ||
                    group.any { it in newlyRezzedLocalIds || it in delinkedLocalIds } ||
                    group.drop(1).any { childLiveId ->
                        val liveChild = session.scene.get(childLiveId)
                        liveChild == null || liveChild.parentId != rootLiveId
                    }
            }
            val eligibleLinksetsNeedingLink = linksetsNeedingLink.filterNot { group ->
                group.any { it in unconfirmedDelinkLocalIds } ||
                    linksetReconciler.hasUnavailableLinksetMember(group, expectedPhase4Ids)
            }
            val skippedLinksetCount = linksetsNeedingLink.size - eligibleLinksetsNeedingLink.size
            val confirmedLinkedLocalIds = HashSet<Long>()
            val unconfirmedLinkLocalIds = HashSet<Long>()
            for (group in linksetsNeedingLink) {
                if (group !in eligibleLinksetsNeedingLink) {
                    val _ = unconfirmedLinkLocalIds.addAll(group)
                }
            }
            var confirmedLinksetCount = 0
            var unconfirmedLinksetCount = 0
            if (eligibleLinksetsNeedingLink.isNotEmpty()) {
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED ||
                    canonicalRegionIdentity(session.region.value) != regionId
                ) {
                    return StudioPlanRezOutcome.Interrupted(
                        rezzedCount = rezzedCount,
                        localIds = trackedLocalIds.toList(),
                        interruptionReason = StudioPlanRezInterruptionReason.DisconnectedBeforeLinking(
                            rezzedCount = rezzedCount,
                        ),
                    )
                }
                if (!emittedLinkingProgress) {
                    onProgress(
                        StudioPlanRezProgress(
                            phase = StudioPlanRezPhase.LINKING,
                            currentStep = completedSteps + 1,
                            totalSteps = totalSteps,
                            rezzedPrimsCount = rezzedCount,
                            totalPrimsCount = project.prims.size,
                            uploadedTexturesCount = uploadedTexturesCount,
                            totalTexturesCount = textureUploadQueue.size,
                            activeLabel = project.manifest.projectName,
                            updatedPrimsCount = updatedCount,
                            uploadedMaterialsCount = uploadedMaterialsCount,
                            totalMaterialsCount = materialUploadQueue.size,
                        ),
                    )
                }
                for (rootFirstIds in eligibleLinksetsNeedingLink) {
                    currentCoroutineContext().ensureActive()
                    if (session.state.value != ConnectionState.CONNECTED ||
                        canonicalRegionIdentity(session.region.value) != regionId
                    ) {
                        return StudioPlanRezOutcome.Interrupted(
                            rezzedCount = rezzedCount,
                            localIds = trackedLocalIds.toList(),
                            interruptionReason = StudioPlanRezInterruptionReason.DisconnectedBeforeLinking(
                                rezzedCount = rezzedCount,
                            ),
                        )
                    }
                    if (linksetReconciler.hasUnavailableLinksetMember(rootFirstIds, expectedPhase4Ids)) {
                        val _ = unconfirmedLinkLocalIds.addAll(rootFirstIds)
                        continue
                    }
                    session.linkObjects(rootFirstIds)
                    val linkConfirmed = linksetReconciler.awaitLinksetConfirmed(rootFirstIds, regionId, expectedPhase4Ids)
                    if (session.state.value != ConnectionState.CONNECTED ||
                        canonicalRegionIdentity(session.region.value) != regionId
                    ) {
                        return StudioPlanRezOutcome.Interrupted(
                            rezzedCount = rezzedCount,
                            localIds = trackedLocalIds.toList(),
                            interruptionReason = StudioPlanRezInterruptionReason.ConnectionLost,
                        )
                    }
                    if (linkConfirmed) {
                        confirmedLinksetCount += 1
                        val _ = confirmedLinkedLocalIds.addAll(rootFirstIds)
                    } else {
                        unconfirmedLinksetCount += 1
                        val _ = unconfirmedLinkLocalIds.addAll(rootFirstIds)
                    }
                }
            }
            val linked = confirmedLinksetCount > 0 && unconfirmedLinksetCount == 0 &&
                skippedLinksetCount == 0 && confirmedLinkedLocalIds.isNotEmpty() &&
                unconfirmedLinkLocalIds.isEmpty()

            // Phase 5: Apply deferred physics/temporary flags after linking (or immediately for single-prim builds).
            val appliedFlagFinalizedLocalIds = HashSet<Long>()
            val skippedFlagFinalizationLocalIds = HashSet<Long>()
            for ((localId, flags) in deferredFlagFinalizations) {
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED ||
                    canonicalRegionIdentity(session.region.value) != regionId
                ) {
                    return StudioPlanRezOutcome.Interrupted(
                        rezzedCount = rezzedCount,
                        localIds = trackedLocalIds.toList(),
                        interruptionReason = StudioPlanRezInterruptionReason.ConnectionLost,
                    )
                }
                if (localId in unconfirmedLinkLocalIds || localId in unconfirmedDelinkLocalIds) {
                    val _ = skippedFlagFinalizationLocalIds.add(localId)
                    continue
                }
                val expectedFullId = expectedPhase4Ids[localId]
                val liveFullId = session.scene.get(localId)?.fullId
                if (expectedFullId == null || liveFullId != expectedFullId) {
                    val _ = skippedFlagFinalizationLocalIds.add(localId)
                    continue
                }
                session.updateObjectFlags(
                    localId = localId,
                    usePhysics = flags.usePhysics,
                    isTemporary = flags.isTemporary,
                    isPhantom = flags.isPhantom,
                    castShadows = flags.castShadows,
                )
                val _ = appliedFlagFinalizedLocalIds.add(localId)
            }

            // Capture final canonical world-space live hashes and commit confirmed Phase 4
            // linkset topology after Phase 4 delinking/linking and Phase 5 deferred flag
            // finalization complete, persisting only if any record changed.
            if (syncedProjectPrimIds.isNotEmpty() ||
                compensatedUnchangedLocalIds.isNotEmpty() ||
                confirmedLinkedLocalIds.isNotEmpty() ||
                delinkedLocalIds.isNotEmpty() ||
                appliedFlagFinalizedLocalIds.isNotEmpty() ||
                skippedFlagFinalizationLocalIds.isNotEmpty() ||
                pendingPhase4SyncHashTargets.isNotEmpty()
            ) {
                val flagFinalizedLocalIds = appliedFlagFinalizedLocalIds
                for ((projectPrimId, liveLocalId) in liveLocalIdsByProjectPrim) {
                    if (liveLocalId in skippedFlagFinalizationLocalIds) {
                        val existingRecord = manifestPrims[projectPrimId]
                        if (existingRecord != null && existingRecord.lastSyncedPropertyHash.isNotEmpty()) {
                            manifestPrims[projectPrimId] = existingRecord.copy(
                                lastSyncedPropertyHash = "",
                                updatedAtUtc = Instant.now().toString(),
                            )
                            manifestDirty = true
                        }
                        continue
                    }
                    if (liveLocalId in unconfirmedDelinkLocalIds || liveLocalId in unconfirmedLinkLocalIds) {
                        continue
                    }
                    val shouldRefresh = projectPrimId in syncedProjectPrimIds ||
                        projectPrimId in pendingPhase4SyncHashTargets ||
                        liveLocalId in compensatedUnchangedLocalIds ||
                        liveLocalId in confirmedLinkedLocalIds ||
                        liveLocalId in delinkedLocalIds ||
                        liveLocalId in flagFinalizedLocalIds
                    if (!shouldRefresh) continue
                    val existingRecord = manifestPrims[projectPrimId] ?: continue
                    val liveObj = session.scene.get(liveLocalId) ?: continue
                    val liveFullId = liveObj.fullId ?: continue
                    if (expectedPhase4Ids[liveLocalId] != liveFullId) continue
                    val cachedProps = session.objectProperties.value[liveFullId]
                    val finalProps = if (projectPrimId in syncedProjectPrimIds) {
                        resolveAppliedObjectPropertiesOrCached(
                            fullId = liveFullId,
                            prim = projectPrimsById[projectPrimId],
                            cachedProps = cachedProps,
                        )
                    } else {
                        cachedProps
                    }
                    val finalLiveHash = computeLiveObjectHash(liveObj, session.scene, finalProps)
                    val targetTopo = targetTopologyByProjectPrim[projectPrimId]
                    val liveTopologyConfirmed = targetTopo != null && if (targetTopo.isRoot) {
                        liveObj.parentId == 0L
                    } else {
                        val targetRootLiveId = liveLocalIdsByProjectPrim[targetTopo.rootProjectId]
                        targetRootLiveId != null && liveObj.parentId == targetRootLiveId
                    }
                    val nextSyncedHash = if (liveTopologyConfirmed &&
                        projectPrimId in pendingPhase4SyncHashTargets &&
                        projectPrimId !in failedMaterialPrimIds &&
                        projectPrimId !in failedMediaPrimIds
                    ) {
                        pendingPhase4SyncHashTargets.getValue(projectPrimId)
                    } else {
                        existingRecord.lastSyncedPropertyHash
                    }
                    val nextRootProjectId = if (liveTopologyConfirmed) {
                        targetTopo.rootProjectId
                    } else {
                        existingRecord.lastSyncedLinksetRootProjectId
                    }
                    val nextOrderIndex = if (liveTopologyConfirmed) {
                        targetTopo.childOrderIndex
                    } else {
                        existingRecord.lastSyncedLinkOrderIndex
                    }
                    val nextIsRoot = if (liveTopologyConfirmed) {
                        targetTopo.isRoot
                    } else {
                        existingRecord.isLinksetRoot
                    }
                    if (existingRecord.lastLivePropertyHash != finalLiveHash ||
                        existingRecord.lastSyncedPropertyHash != nextSyncedHash ||
                        existingRecord.lastSyncedLinksetRootProjectId != nextRootProjectId ||
                        existingRecord.lastSyncedLinkOrderIndex != nextOrderIndex ||
                        existingRecord.isLinksetRoot != nextIsRoot
                    ) {
                        manifestPrims[projectPrimId] = existingRecord.copy(
                            lastSyncedPropertyHash = nextSyncedHash,
                            lastLivePropertyHash = finalLiveHash,
                            isLinksetRoot = nextIsRoot,
                            lastSyncedLinksetRootProjectId = nextRootProjectId,
                            lastSyncedLinkOrderIndex = nextOrderIndex,
                            updatedAtUtc = Instant.now().toString(),
                        )
                        manifestDirty = true
                    }
                }
                if (manifestDirty) {
                    persistManifestSnapshot()
                }
            }

            // Deselect create-selected/inspected prims only after linking and flag finalization complete.
            for (localId in pendingDeselectLocalIds) {
                currentCoroutineContext().ensureActive()
                if (session.state.value != ConnectionState.CONNECTED) {
                    break
                }
                session.deselectObject(localId)
            }

            return StudioPlanRezOutcome.Completed(
                rezzedCount = rezzedCount,
                linked = linked,
                uploadedTexturesCount = uploadedTexturesCount,
                localIds = trackedLocalIds.toList(),
                updatedCount = updatedCount,
                skippedCount = skippedCount,
                uploadedMaterialsCount = uploadedMaterialsCount,
                deletedCount = deletedCount,
                untrackedCount = untrackedCount,
                unconfirmedDelinkCount = unconfirmedDelinkLocalIds.size,
                unconfirmedLinksetCount = unconfirmedLinksetCount,
                skippedLinksetCount = skippedLinksetCount,
                failedMaterialPrimCount = failedMaterialPrimIds.size,
                failedMediaPrimCount = failedMediaPrimIds.size,
                skippedFlagFinalizationCount = skippedFlagFinalizationLocalIds.size,
            )
        }

        val rawOutcome = try {
            executeRezPhases()
        } catch (e: PhaseDisconnectedException) {
            StudioPlanRezOutcome.Interrupted(
                rezzedCount = rezzedCount,
                localIds = trackedLocalIds.toList(),
                interruptionReason = e.interruptionReason,
            )
        } catch (_: CancellationException) {
            StudioPlanRezOutcome.Cancelled(
                rezzedCount = rezzedCount,
                localIds = trackedLocalIds.toList(),
            )
        } catch (e: UploadFeeApprovalBlockedException) {
            StudioPlanRezOutcome.Blocked(
                preflight.copy(blockers = preflight.blockers + e.blocker),
            )
        } catch (e: Exception) {
            if (session.state.value != ConnectionState.CONNECTED) {
                StudioPlanRezOutcome.Interrupted(
                    rezzedCount = rezzedCount,
                    localIds = trackedLocalIds.toList(),
                    interruptionReason = StudioPlanRezInterruptionReason.ConnectionLost,
                    cause = e,
                )
            } else {
                StudioPlanRezOutcome.Failed(
                    rezzedCount = rezzedCount,
                    localIds = trackedLocalIds.toList(),
                    failureReason = StudioPlanRezFailureReason.UnexpectedError,
                    cause = e,
                )
            }
        } finally {
            persistManifestSnapshot()
        }

        val persistedRef = synchronized(stateLock) {
            if (manifestPersisted && manifestStore != null && accountScope.isNotBlank()) {
                StudioPlanPersistedManifestRef(
                    projectId = persistProjectId,
                    provenanceToken = activeProvenanceToken,
                )
            } else {
                null
            }
        }

        return when (rawOutcome) {
            is StudioPlanRezOutcome.Completed -> rawOutcome.copy(persistedManifest = persistedRef)

            is StudioPlanRezOutcome.Cancelled -> rawOutcome.copy(persistedManifest = persistedRef)

            is StudioPlanRezOutcome.Interrupted -> rawOutcome.copy(persistedManifest = persistedRef)

            is StudioPlanRezOutcome.Failed -> rawOutcome.copy(persistedManifest = persistedRef)

            is StudioPlanRezOutcome.Blocked,
            is StudioPlanRezOutcome.ConflictDetected,
            -> rawOutcome
        }
    }

    /** Legacy [StudioPlan] streaming delegate. */
    suspend fun rezPlan(
        plan: StudioPlan,
        uploadLocalTextures: Boolean = true,
        prequotedUploads: Map<UUID, AssetUploadQuote> = emptyMap(),
        approvedUploadFeeLinden: Int? = null,
        anchorOverride: Vec3? = null,
        onProgress: (StudioPlanRezProgress) -> Unit = {},
    ): StudioPlanRezOutcome = rezOrReconcileProject(
        project = plan.toPrimforgeProject(),
        uploadBundledAssets = uploadLocalTextures,
        prequotedTextureUploads = prequotedUploads,
        approvedUploadFeeLinden = approvedUploadFeeLinden,
        anchorOverride = anchorOverride,
        relativeToRoot = false,
        onProgress = onProgress,
    )

    private fun resolveAppliedObjectProperties(
        fullId: UUID,
        prim: LocalScenePrim,
        cachedProps: ObjectPropertiesInfo?,
    ): ObjectPropertiesInfo {
        val appliedName = prim.name.trim().take(63)
        val appliedDesc = prim.inspectInfo?.description?.trim()?.take(127).orEmpty()
        return if (cachedProps == null) {
            ObjectPropertiesInfo(
                objectId = fullId,
                name = appliedName,
                description = appliedDesc,
            )
        } else {
            cachedProps.copy(
                name = cachedProps.name.ifBlank { appliedName },
                description = cachedProps.description.ifBlank { appliedDesc },
            )
        }
    }

    private fun resolveAppliedObjectPropertiesOrCached(
        fullId: UUID?,
        prim: LocalScenePrim?,
        cachedProps: ObjectPropertiesInfo?,
    ): ObjectPropertiesInfo? = if (fullId != null && prim != null) {
        resolveAppliedObjectProperties(fullId = fullId, prim = prim, cachedProps = cachedProps)
    } else {
        cachedProps
    }

    private fun computeTargetPosition(anchor: Vec3, rootOrigin: Vec3, worldPosition: Vec3): Vec3 {
        val maxX = session.regionSizeX.takeIf { it.isFinite() && it > 0f } ?: RegionInfo.DEFAULT_REGION_SIZE_METERS
        val maxY = session.regionSizeY.takeIf { it.isFinite() && it > 0f } ?: RegionInfo.DEFAULT_REGION_SIZE_METERS
        return Vec3(
            x = (anchor.x + (worldPosition.x - rootOrigin.x)).coerceIn(0f, maxX),
            y = (anchor.y + (worldPosition.y - rootOrigin.y)).coerceIn(0f, maxY),
            z = (anchor.z + (worldPosition.z - rootOrigin.z)).coerceIn(0f, MAX_REGION_Z),
        )
    }

    private fun syntheticPredictedAssetUuid(localId: UUID): UUID = UUID(
        localId.mostSignificantBits xor -1L,
        localId.leastSignificantBits xor -1L,
    )

    companion object {
        const val DEFAULT_REZ_OBJECT_TIMEOUT_MS: Long = RezzedPrimCorrelator.DEFAULT_REZ_OBJECT_TIMEOUT_MS
        const val REZ_MATCH_RADIUS_METERS: Float = RezzedPrimCorrelator.DEFAULT_REZ_MATCH_RADIUS_METERS
        const val MAX_REGION_Z: Float = 4096f
        const val MAX_LINKSET_PRIMS: Int = LinksetRules.MAX_LINKSET_PRIMS

        /** Reorder [localIds] so the prim at [rootIndex] is placed first for `ObjectLink`. */
        fun buildRootFirstLinkOrder(localIds: List<Long>, rootIndex: Int): List<Long> {
            if (localIds.size < 2) return localIds
            val clampedRoot = rootIndex.coerceIn(0, localIds.lastIndex)
            val ordered = ArrayList<Long>(localIds.size)
            ordered += localIds[clampedRoot]
            for (i in localIds.indices) {
                if (i != clampedRoot) {
                    ordered += localIds[i]
                }
            }
            return ordered
        }
    }
}
