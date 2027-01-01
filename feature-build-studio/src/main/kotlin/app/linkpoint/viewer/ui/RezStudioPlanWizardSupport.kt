package app.linkpoint.viewer.ui

import android.content.Context
import android.content.res.Resources
import android.net.Uri
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.scene.OxpArchiveCodec
import app.linkpoint.core.scene.StudioBuildConflictResolution
import app.linkpoint.core.scene.StudioBuildDeletionPolicy
import app.linkpoint.core.scene.StudioBuildManifestProvenance
import app.linkpoint.core.scene.StudioBuildSyncManifest
import app.linkpoint.core.scene.StudioPlanCodec
import app.linkpoint.core.scene.StudioPlanRezCoordinator
import app.linkpoint.core.scene.StudioPlanRezOutcome
import app.linkpoint.core.scene.StudioPlanRezProgress
import app.linkpoint.core.scene.StudioPlanTextureQuoteSummary
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.viewer.data.OfflineOutboxItem
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.host.ViewerResourceBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.FileOutputStream
import java.io.InputStream
import app.linkpoint.feature.buildstudio.R as BuildStudioR

internal suspend fun readPickedStudioPlanOrOxp(
    context: Context,
    uri: Uri,
    fileReadMutex: Mutex,
    resolvedTierDefaults: DeviceTierDefaults,
    displayName: String,
    isExplicitOxp: Boolean,
    isExplicitPfs: Boolean,
    maxReadBytes: Long,
    allowOxpRouting: Boolean,
): StudioPlanOrOxpRead? {
    val pfsReadLimits = resolvedTierDefaults.pfsReadLimits
    val oxpReadLimits = resolvedTierDefaults.oxpReadLimits
    val oxpMaxBytes = oxpReadLimits.maxTotalUncompressedBytes
    return withContext(Dispatchers.IO) {
        // A canceled ContentProvider read may still be blocking. Serialize actual
        // decodes so a new pick does not allocate another archive until it returns.
        fileReadMutex.withLock {
            currentCoroutineContext().ensureActive()
            val raw = context.contentResolver.openInputStream(uri)
                ?: return@withLock null
            raw.use { input ->
                currentCoroutineContext().ensureActive()
                val buffered = BufferedInputStream(
                    BoundedOxpInputStream(input, maxReadBytes),
                    16 * 1024,
                )
                val header = peekZipMagicHeader(buffered)
                val isZip = OxpArchiveCodec.looksLikeZipArchive(header)
                val routeToOxp = isZip && allowOxpRouting && when {
                    isExplicitOxp -> true
                    isExplicitPfs -> false
                    else -> !looksLikePfsZipStream(buffered)
                }
                if (isZip && allowOxpRouting && !isExplicitOxp && !isExplicitPfs) {
                    // Entry-name probe consumed the stream; reopen to stream cleanly into the selected codec.
                    val reopen = context.contentResolver.openInputStream(uri)
                        ?: return@withLock null
                    reopen.use { secondRaw ->
                        currentCoroutineContext().ensureActive()
                        if (routeToOxp) {
                            val oxpStream = BufferedInputStream(
                                BoundedOxpInputStream(secondRaw, oxpMaxBytes),
                                16 * 1024,
                            )
                            StudioPlanOrOxpRead.Oxp(
                                archive = OxpArchiveCodec.read(oxpStream, limits = oxpReadLimits),
                                displayName = displayName,
                            )
                        } else {
                            val planStream = BufferedInputStream(
                                BoundedOxpInputStream(secondRaw, StudioPlanCodec.MAX_PLAN_BYTES),
                                16 * 1024,
                            )
                            StudioPlanOrOxpRead.Pfs(
                                StudioPlanCodec.readProject(planStream, limits = pfsReadLimits),
                            )
                        }
                    }
                } else if (routeToOxp) {
                    StudioPlanOrOxpRead.Oxp(
                        archive = OxpArchiveCodec.read(buffered, limits = oxpReadLimits),
                        displayName = displayName,
                    )
                } else {
                    val planStream: InputStream = if (maxReadBytes > StudioPlanCodec.MAX_PLAN_BYTES) {
                        BoundedOxpInputStream(buffered, StudioPlanCodec.MAX_PLAN_BYTES)
                    } else {
                        buffered
                    }
                    StudioPlanOrOxpRead.Pfs(
                        StudioPlanCodec.readProject(planStream, limits = pfsReadLimits),
                    )
                }
            }
        }
    }
}

internal suspend fun executeStudioPlanRez(
    coordinator: StudioPlanRezCoordinator,
    project: PrimforgeProject,
    uploadLocalTextures: Boolean,
    unpromotedUploadableAssetCount: Int,
    activeQuoteSummary: StudioPlanTextureQuoteSummary?,
    confirmUploadFee: Boolean,
    deleteRemovedPrims: Boolean,
    effectiveManifestProvenance: StudioBuildManifestProvenance,
    confirmInPlaceUpdates: Boolean,
    conflictResolution: StudioBuildConflictResolution,
    onProgress: (StudioPlanRezProgress) -> Unit,
): StudioPlanRezOutcome {
    val deletionPolicy = if (deleteRemovedPrims) {
        StudioBuildDeletionPolicy.DELETE_REMOTE
    } else {
        StudioBuildDeletionPolicy.UNTRACK_ONLY
    }
    val approvedFeeCap = if (uploadLocalTextures && unpromotedUploadableAssetCount > 0) {
        activeQuoteSummary
            ?.takeIf { it.totalUploadPrice <= 0 || confirmUploadFee }
            ?.totalUploadPrice
    } else {
        null
    }
    return coordinator.rezOrReconcileProject(
        project = project,
        uploadBundledAssets = uploadLocalTextures,
        prequotedTextureUploads = activeQuoteSummary?.quotesByLocalId.orEmpty(),
        prequotedMaterialUploads = activeQuoteSummary?.materialQuotesByLocalId.orEmpty(),
        approvedUploadFeeLinden = approvedFeeCap,
        conflictResolution = conflictResolution,
        deletionPolicy = deletionPolicy,
        manifestProvenance = effectiveManifestProvenance,
        approveInPlaceUpdates = confirmInPlaceUpdates || conflictResolution == StudioBuildConflictResolution.OVERWRITE_REMOTE,
        onProgress = onProgress,
    )
}

internal fun formatRezCompletedStatusMessage(
    context: Context,
    resources: Resources,
    result: StudioPlanRezOutcome.Completed,
): String {
    val summaryMsg = if (result.updatedCount > 0 || result.skippedCount > 0) {
        val totalSynced = result.rezzedCount + result.updatedCount + result.skippedCount
        ViewerResourceBridge.getQuantityStringByName(
            context = context,
            name = "world_build_rez_studio_plan_reconciled_summary",
            fallbackOne = "Synced %1\$d prim (%2\$d updated, %3\$d skipped).",
            fallbackOther = "Synced %1\$d prims (%2\$d updated, %3\$d skipped).",
            quantity = totalSynced,
            totalSynced,
            result.updatedCount,
            result.skippedCount,
        )
    } else if (result.linked) {
        ViewerResourceBridge.getQuantityStringByName(
            context = context,
            name = "world_build_rez_studio_plan_completed_linked",
            fallbackOne = "Rezzed and linked %1\$d prim.",
            fallbackOther = "Rezzed and linked %1\$d prims.",
            quantity = result.rezzedCount,
            result.rezzedCount,
        )
    } else {
        ViewerResourceBridge.getQuantityStringByName(
            context = context,
            name = "world_build_rez_studio_plan_completed_unlinked",
            fallbackOne = "Rezzed %1\$d prim.",
            fallbackOther = "Rezzed %1\$d prims.",
            quantity = result.rezzedCount,
            result.rezzedCount,
        )
    }
    val removalSuffix = buildString {
        if (result.deletedCount > 0) {
            append(' ')
            append(
                ViewerResourceBridge.getQuantityStringByName(
                    context = context,
                    name = "world_build_rez_studio_plan_completed_deleted",
                    fallbackOne = "Deleted %1\$d removed prim in-world.",
                    fallbackOther = "Deleted %1\$d removed prims in-world.",
                    quantity = result.deletedCount,
                    result.deletedCount,
                ),
            )
        }
        if (result.untrackedCount > 0) {
            append(' ')
            append(
                ViewerResourceBridge.getQuantityStringByName(
                    context = context,
                    name = "world_build_rez_studio_plan_completed_untracked",
                    fallbackOne = "Untracked %1\$d removed prim from the sync manifest.",
                    fallbackOther = "Untracked %1\$d removed prims from the sync manifest.",
                    quantity = result.untrackedCount,
                    result.untrackedCount,
                ),
            )
        }
    }
    val warningSuffix = if (result.hasMaterialOrMediaWarnings || result.hasFlagFinalizationWarnings) {
        buildString {
            if (result.failedMaterialPrimCount > 0) {
                append(' ')
                append(
                    ViewerResourceBridge.getQuantityStringByName(
                        context = context,
                        name = "world_build_rez_studio_plan_warning_failed_materials",
                        fallbackOne = "Material updates failed on %1\$d prim.",
                        fallbackOther = "Material updates failed on %1\$d prims.",
                        quantity = result.failedMaterialPrimCount,
                        result.failedMaterialPrimCount,
                    ),
                )
            }
            if (result.failedMediaPrimCount > 0) {
                append(' ')
                append(
                    ViewerResourceBridge.getQuantityStringByName(
                        context = context,
                        name = "world_build_rez_studio_plan_warning_failed_media",
                        fallbackOne = "Media updates failed on %1\$d prim.",
                        fallbackOther = "Media updates failed on %1\$d prims.",
                        quantity = result.failedMediaPrimCount,
                        result.failedMediaPrimCount,
                    ),
                )
            }
            if (result.skippedFlagFinalizationCount > 0) {
                append(' ')
                append(
                    ViewerResourceBridge.getQuantityStringByName(
                        context = context,
                        name = "world_build_rez_studio_plan_warning_skipped_flag_finalizations",
                        fallbackOne = "Physics/temporary flags were skipped on %1\$d prim.",
                        fallbackOther = "Physics/temporary flags were skipped on %1\$d prims.",
                        quantity = result.skippedFlagFinalizationCount,
                        result.skippedFlagFinalizationCount,
                    ),
                )
            }
            append(' ')
            append(
                resources.getString(
                    BuildStudioR.string.world_build_rez_studio_plan_warning_retry_reconcile,
                ),
            )
        }
    } else {
        ""
    }
    return summaryMsg + removalSuffix + warningSuffix
}

typealias QueueOfflineStudioBuildCallback = (
    project: PrimforgeProject,
    writeArchive: (FileOutputStream) -> Unit,
    uploadBundledAssets: Boolean,
    approvedUploadFeeLinden: Int?,
    conflictResolution: StudioBuildConflictResolution,
    manifestProvenanceToken: String?,
    allowInPlaceUpdates: Boolean,
) -> OfflineOutboxResult<OfflineOutboxItem>

internal fun resolveQueuedManifestProvenanceToken(
    effectiveManifestProvenance: StudioBuildManifestProvenance,
    verifiedManifest: StudioBuildSyncManifest?,
    outcome: StudioPlanRezOutcome?,
    projectId: String,
): String? = when (effectiveManifestProvenance) {
    is StudioBuildManifestProvenance.VerifiedToken -> effectiveManifestProvenance.token.takeIf { it.isNotBlank() }
    StudioBuildManifestProvenance.UserConfirmedBinding -> verifiedManifest?.provenanceToken?.takeIf { it.isNotBlank() }
    StudioBuildManifestProvenance.UntrustedExternal -> null
} ?: outcome?.persistedManifest
    ?.takeIf { it.projectId == projectId }
    ?.provenanceToken
    ?.takeIf { it.isNotBlank() }

internal suspend fun stageAndQueueOfflineBuild(
    context: Context,
    resources: Resources,
    project: PrimforgeProject,
    outboxStore: OfflineOutboxStore?,
    resolvedTierDefaults: DeviceTierDefaults,
    queuedUploadLocalTextures: Boolean,
    queuedQuoteTotal: Int?,
    queuedConflictResolution: StudioBuildConflictResolution = StudioBuildConflictResolution.PAUSE_ON_CONFLICT,
    queuedManifestProvenanceToken: String? = null,
    queuedAllowInPlaceUpdates: Boolean = false,
    callback: QueueOfflineStudioBuildCallback,
    onQueueError: (String) -> Unit,
    onQueued: (label: String) -> Unit,
) {
    val enqueueResult = try {
        withContext(Dispatchers.IO) {
            val writeArchive = prepareBoundedOfflineOutboxArchiveWriter(
                filesDir = context.filesDir,
                project = project,
                outboxStore = outboxStore,
                maxTotalBytes = resolvedTierDefaults.offlineOutboxStagedBuildsMaxBytes,
                minFreeSpaceBytes = resolvedTierDefaults.offlineOutboxBuildsMinFreeDiskBytes,
                freeSpaceProvider = { dir -> allocatableSpaceBytesForStaging(context, dir) },
            )
            callback(
                project,
                writeArchive,
                queuedUploadLocalTextures,
                queuedQuoteTotal,
                queuedConflictResolution,
                queuedManifestProvenanceToken,
                queuedAllowInPlaceUpdates,
            )
        }
    } catch (e: CancellationException) {
        throw e
    } catch (stagingFailure: OfflineOutboxBuildStagingException) {
        val errMsg = when (stagingFailure.reason) {
            OfflineOutboxBuildStagingFailureReason.INSUFFICIENT_FREE_SPACE ->
                resources.getString(ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_queue_insufficient_space", "Not enough free device storage to queue this studio build offline."))

            OfflineOutboxBuildStagingFailureReason.QUOTA_EXCEEDED ->
                resources.getString(ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_queue_quota_exceeded", "Queued studio build storage limit reached. Sync or discard queued builds to free space."))

            OfflineOutboxBuildStagingFailureReason.IO_ERROR ->
                resources.getString(BuildStudioR.string.world_build_rez_studio_plan_queue_stage_failed)
        }
        onQueueError(errMsg)
        return
    } catch (_: Exception) {
        onQueueError(resources.getString(BuildStudioR.string.world_build_rez_studio_plan_queue_stage_failed))
        return
    }
    when (enqueueResult) {
        is OfflineOutboxResult.Ok -> {
            val label = project.manifest.projectName.ifBlank { project.regionName }
            onQueued(label)
        }

        is OfflineOutboxResult.Error -> {
            onQueueError(
                formatOfflineOutboxError(
                    context = context,
                    code = enqueueResult.code,
                    detail = enqueueResult.detail,
                ),
            )
        }
    }
}
