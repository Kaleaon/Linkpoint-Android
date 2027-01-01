package app.linkpoint.core.scene

import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.sim.PrimforgeProject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.UUID

/**
 * Shared mutable execution state for a single [StudioPlanRezCoordinator.rezOrReconcileProject] run.
 */
internal class StudioPlanRezExecutionContext(
    val project: PrimforgeProject,
    val regionInfo: RegionInfo?,
    val regionId: String,
    val initialManifest: StudioBuildSyncManifest?,
    val persistProjectId: String,
    val activeProvenanceToken: String,
    val initialPlan: StudioBuildReconcilePlan,
    val preflight: StudioPlanPreflightResult,
    val uploadPlan: StudioAssetUploadPlan,
    val bundledTextureIds: Set<UUID>,
    val bundledSculptIds: Set<UUID>,
    val bundledMaterialIds: Set<UUID>,
    val textureUploadQueue: List<StudioPlanLocalTexture>,
    val materialUploadQueue: List<UUID>,
    val totalSteps: Int,
    val conflictResolution: StudioBuildConflictResolution,
    val deletionPolicy: StudioBuildDeletionPolicy,
    val relativeToRoot: Boolean,
    val manifestProvenance: StudioBuildManifestProvenance,
    val approveInPlaceUpdates: Boolean,
    val onProgress: (StudioPlanRezProgress) -> Unit,
    val manifestStore: StudioBuildSyncManifestStore?,
    val accountScope: String,
    val manifestIoDispatcher: CoroutineDispatcher,
    initialPromotedTextures: Map<UUID, UUID>,
    initialPromotedMaterials: Map<UUID, UUID>,
) {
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

    fun buildPersistedManifestRef(): StudioPlanPersistedManifestRef? = synchronized(stateLock) {
        if (manifestPersisted && manifestStore != null && accountScope.isNotBlank()) {
            StudioPlanPersistedManifestRef(
                projectId = persistProjectId,
                provenanceToken = activeProvenanceToken,
            )
        } else {
            null
        }
    }
}

internal sealed interface StudioPlanRezAssetPhaseResult {
    data class EarlyOutcome(val outcome: StudioPlanRezOutcome) : StudioPlanRezAssetPhaseResult
    data class Ready(val reconcilePlan: StudioBuildReconcilePlan) : StudioPlanRezAssetPhaseResult
}

/**
 * Executes Studio Plan Rez Phase 1 (textures) and Phase 2 (glTF 2.0 PBR materials) and recomputes
 * reconciliation after asset promotion.
 */
internal class StudioPlanRezAssetPhaseRunner(
    private val assetUploader: StudioPlanAssetUploader,
) {
    suspend fun run(
        ctx: StudioPlanRezExecutionContext,
        prequotedTextureUploads: Map<UUID, AssetUploadQuote>,
        prequotedMaterialUploads: Map<UUID, AssetUploadQuote>,
        approvedUploadFeeLinden: Int?,
        replanReconciliation: (
            project: PrimforgeProject,
            manifest: StudioBuildSyncManifest?,
            provenance: StudioBuildManifestProvenance,
            anchorOverride: Vec3?,
            promotedTextures: Map<UUID, UUID>,
            promotedMaterials: Map<UUID, UUID>,
            relativeToRoot: Boolean,
        ) -> StudioBuildReconcilePlan?,
    ): StudioPlanRezAssetPhaseResult = with(ctx) {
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
            replanReconciliation(
                project,
                initialManifest,
                manifestProvenance,
                initialPlan.anchorPosition,
                promotedTextureMap,
                promotedMaterialMap,
                relativeToRoot,
            ) ?: initialPlan
        } else {
            initialPlan
        }

        if (reconcilePlan.updateCount > 0 && !approveInPlaceUpdates) {
            return StudioPlanRezAssetPhaseResult.EarlyOutcome(
                StudioPlanRezOutcome.Blocked(
                    preflight.copy(
                        blockers = preflight.blockers +
                            StudioPlanPreflightBlocker.InPlaceUpdateApprovalRequired(reconcilePlan.updateCount),
                    ),
                ),
            )
        }

        if (reconcilePlan.hasConflicts && conflictResolution == StudioBuildConflictResolution.PAUSE_ON_CONFLICT) {
            return StudioPlanRezAssetPhaseResult.EarlyOutcome(
                StudioPlanRezOutcome.ConflictDetected(
                    conflicts = reconcilePlan.conflictedItems,
                    pendingNewCount = reconcilePlan.newCount,
                    pendingUpdateCount = reconcilePlan.updateCount,
                    unchangedCount = reconcilePlan.unchangedCount,
                ),
            )
        }

        return StudioPlanRezAssetPhaseResult.Ready(reconcilePlan)
    }
}
