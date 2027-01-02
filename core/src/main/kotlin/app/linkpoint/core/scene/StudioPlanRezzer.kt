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
    private val assetPhaseRunner = StudioPlanRezAssetPhaseRunner(assetUploader = assetUploader)
    private val primPhaseRunner = StudioPlanRezPrimPhaseRunner(
        session = session,
        primCorrelator = primCorrelator,
        propertyApplier = propertyApplier,
        linksetReconciler = linksetReconciler,
    )
    private val finalizationPhaseRunner = StudioPlanRezFinalizationPhaseRunner(
        session = session,
        propertyApplier = propertyApplier,
        linksetReconciler = linksetReconciler,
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
                val matchesLiveV5 = !matchesLiveCurrent &&
                    record.lastLivePropertyHash != null &&
                    computeLiveObjectHashV5(liveObj, session.scene, liveProps) == record.lastLivePropertyHash
                val matchesLiveV4 = !matchesLiveCurrent && !matchesLiveV5 &&
                    record.lastLivePropertyHash != null &&
                    computeLiveObjectHashV4(liveObj, session.scene, liveProps) == record.lastLivePropertyHash
                val matchesLiveV3 = !matchesLiveCurrent && !matchesLiveV5 && !matchesLiveV4 &&
                    record.lastLivePropertyHash != null &&
                    computeLiveObjectHashV3(liveObj, session.scene, liveProps) == record.lastLivePropertyHash
                val matchesLiveV2 = !matchesLiveCurrent && !matchesLiveV5 && !matchesLiveV4 && !matchesLiveV3 &&
                    record.lastLivePropertyHash != null &&
                    computeLiveObjectHashV2(liveObj, session.scene, liveProps) == record.lastLivePropertyHash
                val matchesLiveV1 = !matchesLiveCurrent && !matchesLiveV5 && !matchesLiveV4 && !matchesLiveV3 && !matchesLiveV2 &&
                    record.lastLivePropertyHash != null &&
                    computeLiveObjectHashV1(liveObj, session.scene) == record.lastLivePropertyHash
                val remoteChanged = record.lastLivePropertyHash != null &&
                    !matchesLiveCurrent && !matchesLiveV5 && !matchesLiveV4 && !matchesLiveV3 && !matchesLiveV2 && !matchesLiveV1
                val desiredPcode = canonicalReconcilePCode(prim.pcode)
                val livePcode = canonicalReconcilePCode(liveObj.pcode)
                val desiredSpecies = FoliageMeshGenerator.normalizedSpeciesId(desiredPcode, prim.treeSpecies)
                val liveSpecies = FoliageMeshGenerator.normalizedSpeciesId(livePcode, liveObj.treeSpecies)
                val requiresReplacement = desiredPcode != livePcode || desiredSpecies != liveSpecies
                val localChanged = projectHash != record.lastSyncedPropertyHash
                val kind = when {
                    remoteChanged -> StudioBuildReconcileActionKind.CONFLICT_REMOTE_DRIFT
                    localChanged || requiresReplacement -> StudioBuildReconcileActionKind.UPDATE_IN_PLACE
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
                    requiresReplacement = requiresReplacement,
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

        val ctx = StudioPlanRezExecutionContext(
            project = project,
            regionInfo = regionInfo,
            regionId = regionId,
            initialManifest = initialManifest,
            persistProjectId = persistProjectId,
            activeProvenanceToken = activeProvenanceToken,
            initialPlan = initialPlan,
            preflight = preflight,
            uploadPlan = uploadPlan,
            bundledTextureIds = bundledTextureIds,
            bundledSculptIds = bundledSculptIds,
            bundledMaterialIds = bundledMaterialIds,
            textureUploadQueue = textureUploadQueue,
            materialUploadQueue = materialUploadQueue,
            totalSteps = totalSteps,
            conflictResolution = conflictResolution,
            deletionPolicy = deletionPolicy,
            relativeToRoot = relativeToRoot,
            manifestProvenance = manifestProvenance,
            approveInPlaceUpdates = approveInPlaceUpdates,
            onProgress = onProgress,
            manifestStore = manifestStore,
            accountScope = accountScope,
            manifestIoDispatcher = manifestIoDispatcher,
            initialPromotedTextures = initialPromotedTextures,
            initialPromotedMaterials = initialPromotedMaterials,
        )

        suspend fun executeRezPhases(): StudioPlanRezOutcome {
            val reconcilePlan = when (
                val assetResult = assetPhaseRunner.run(
                    ctx = ctx,
                    prequotedTextureUploads = prequotedTextureUploads,
                    prequotedMaterialUploads = prequotedMaterialUploads,
                    approvedUploadFeeLinden = approvedUploadFeeLinden,
                    replanReconciliation = { p, m, prov, anchor, pTex, pMat, rel ->
                        planReconciliation(
                            project = p,
                            manifest = m,
                            provenance = prov,
                            anchorOverride = anchor,
                            promotedTextures = pTex,
                            promotedMaterials = pMat,
                            relativeToRoot = rel,
                        )
                    },
                )
            ) {
                is StudioPlanRezAssetPhaseResult.EarlyOutcome -> return assetResult.outcome
                is StudioPlanRezAssetPhaseResult.Ready -> assetResult.reconcilePlan
            }

            val projectPrimsById = project.prims.associateBy { it.localId }
            val targetTopologyByProjectPrim = resolveProjectLinksetTopologies(project.prims)

            val phase3State = when (
                val primResult = primPhaseRunner.run(
                    ctx = ctx,
                    reconcilePlan = reconcilePlan,
                    targetTopologyByProjectPrim = targetTopologyByProjectPrim,
                )
            ) {
                is StudioPlanRezPrimPhaseResult.EarlyOutcome -> return primResult.outcome
                is StudioPlanRezPrimPhaseResult.Completed -> primResult.state
            }

            return finalizationPhaseRunner.run(
                ctx = ctx,
                reconcilePlan = reconcilePlan,
                projectPrimsById = projectPrimsById,
                targetTopologyByProjectPrim = targetTopologyByProjectPrim,
                phase3 = phase3State,
            )
        }

        val rawOutcome = try {
            executeRezPhases()
        } catch (e: PhaseDisconnectedException) {
            StudioPlanRezOutcome.Interrupted(
                rezzedCount = ctx.rezzedCount,
                localIds = ctx.trackedLocalIds.toList(),
                interruptionReason = e.interruptionReason,
            )
        } catch (_: CancellationException) {
            StudioPlanRezOutcome.Cancelled(
                rezzedCount = ctx.rezzedCount,
                localIds = ctx.trackedLocalIds.toList(),
            )
        } catch (e: UploadFeeApprovalBlockedException) {
            StudioPlanRezOutcome.Blocked(
                preflight.copy(blockers = preflight.blockers + e.blocker),
            )
        } catch (e: Exception) {
            if (session.state.value != ConnectionState.CONNECTED) {
                StudioPlanRezOutcome.Interrupted(
                    rezzedCount = ctx.rezzedCount,
                    localIds = ctx.trackedLocalIds.toList(),
                    interruptionReason = StudioPlanRezInterruptionReason.ConnectionLost,
                    cause = e,
                )
            } else {
                StudioPlanRezOutcome.Failed(
                    rezzedCount = ctx.rezzedCount,
                    localIds = ctx.trackedLocalIds.toList(),
                    failureReason = StudioPlanRezFailureReason.UnexpectedError,
                    cause = e,
                )
            }
        } finally {
            ctx.persistManifestSnapshot()
        }

        val persistedRef = ctx.buildPersistedManifestRef()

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

internal fun resolveAppliedObjectProperties(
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

internal fun resolveAppliedObjectPropertiesOrCached(
    fullId: UUID?,
    prim: LocalScenePrim?,
    cachedProps: ObjectPropertiesInfo?,
): ObjectPropertiesInfo? = if (fullId != null && prim != null) {
    resolveAppliedObjectProperties(fullId = fullId, prim = prim, cachedProps = cachedProps)
} else {
    cachedProps
}
