package app.linkpoint.viewer.ui

import android.net.Uri
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.LocalTexturePngCodec
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.OxpArchive
import app.linkpoint.core.scene.OxpCodecException
import app.linkpoint.core.scene.OxpParseFailure
import app.linkpoint.core.scene.StudioBuildConflictResolution
import app.linkpoint.core.scene.StudioBuildDeletionPolicy
import app.linkpoint.core.scene.StudioBuildManifestProvenance
import app.linkpoint.core.scene.StudioBuildSyncManifestStore
import app.linkpoint.core.scene.StudioPlan
import app.linkpoint.core.scene.StudioPlanCodec
import app.linkpoint.core.scene.StudioPlanParseException
import app.linkpoint.core.scene.StudioPlanPreflightBlocker
import app.linkpoint.core.scene.StudioPlanPreflightResult
import app.linkpoint.core.scene.StudioPlanRezCoordinator
import app.linkpoint.core.scene.StudioPlanRezOutcome
import app.linkpoint.core.scene.StudioPlanRezPhase
import app.linkpoint.core.scene.StudioPlanRezProgress
import app.linkpoint.core.scene.StudioPlanRezSession
import app.linkpoint.core.scene.StudioPlanTextureQuoteSummary
import app.linkpoint.core.scene.ViewerSessionStudioPlanAdapter
import app.linkpoint.core.scene.canonicalRegionIdentity
import app.linkpoint.core.scene.planAssetUploads
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.viewer.LocalGridRuntime
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.OfflineOutboxItem
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.LocalAdaptiveDialogSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/**
 * Interactive foreground modal wizard that streams a local `.pfs` PrimForge Studio plan directly
 * to the currently connected parcel via [ViewerSession].
 */
@Composable
fun RezStudioPlanWizardDialog(
    session: ViewerSession,
    rlvaAllowsRez: Boolean,
    onDismiss: () -> Unit,
    onStatus: (String, Boolean) -> Unit = { _, _ -> },
    initialPlan: StudioPlan? = null,
    initialProject: PrimforgeProject? = null,
    manifestStore: StudioBuildSyncManifestStore? = null,
    accountScope: String = "",
    outboxStore: OfflineOutboxStore? = null,
    onQueueOfflineBuild: (
        (
            project: PrimforgeProject,
            writeArchive: (FileOutputStream) -> Unit,
            uploadBundledAssets: Boolean,
            approvedUploadFeeLinden: Int?,
            conflictResolution: StudioBuildConflictResolution,
            manifestProvenanceToken: String?,
            allowInPlaceUpdates: Boolean,
        ) -> OfflineOutboxResult<OfflineOutboxItem>
    )? = null,
    initialTargetParcelBudget: Int? = null,
    deviceTierDefaults: DeviceTierDefaults? = null,
    oxpBackupTrimEvent: StateFlow<ViewerHost.MemoryTrimEvent>? = null,
    materialFetcher: MaterialFetcher? = null,
) {
    val adapter = remember(session, materialFetcher) {
        ViewerSessionStudioPlanAdapter(session = session, materialFetcher = materialFetcher)
    }
    var routedOxpState by remember { mutableStateOf<Pair<OxpArchive?, String?>?>(null) }
    val activeOxp = routedOxpState
    if (activeOxp != null) {
        OxpImportWizardDialog(
            session = session,
            rlvaAllowsRez = rlvaAllowsRez,
            onDismiss = {
                routedOxpState = null
                onDismiss()
            },
            onStatus = onStatus,
            initialArchive = activeOxp.first,
            initialFileName = activeOxp.second,
            deviceTierDefaults = deviceTierDefaults,
            trimMemoryEvent = oxpBackupTrimEvent,
            onArchiveEvicted = {
                routedOxpState = null to activeOxp.second
            },
        )
    } else {
        RezStudioPlanWizardDialog(
            rezSession = adapter,
            rlvaAllowsRez = rlvaAllowsRez,
            onDismiss = onDismiss,
            onStatus = onStatus,
            initialPlan = initialPlan,
            initialProject = initialProject,
            manifestStore = manifestStore,
            accountScope = accountScope,
            outboxStore = outboxStore,
            onQueueOfflineBuild = onQueueOfflineBuild,
            initialTargetParcelBudget = initialTargetParcelBudget,
            deviceTierDefaults = deviceTierDefaults,
            trimMemoryEvent = oxpBackupTrimEvent,
            onOpenOxpArchive = { archive, fileName ->
                routedOxpState = archive to fileName
            },
        )
    }
}

@Composable
fun RezStudioPlanWizardDialog(
    rezSession: StudioPlanRezSession,
    rlvaAllowsRez: Boolean,
    onDismiss: () -> Unit,
    onStatus: (String, Boolean) -> Unit = { _, _ -> },
    initialPlan: StudioPlan? = null,
    initialProject: PrimforgeProject? = null,
    manifestStore: StudioBuildSyncManifestStore? = null,
    accountScope: String = "",
    outboxStore: OfflineOutboxStore? = null,
    onQueueOfflineBuild: (
        (
            project: PrimforgeProject,
            writeArchive: (FileOutputStream) -> Unit,
            uploadBundledAssets: Boolean,
            approvedUploadFeeLinden: Int?,
            conflictResolution: StudioBuildConflictResolution,
            manifestProvenanceToken: String?,
            allowInPlaceUpdates: Boolean,
        ) -> OfflineOutboxResult<OfflineOutboxItem>
    )? = null,
    initialTargetParcelBudget: Int? = null,
    rezObjectTimeoutMs: Long = StudioPlanRezCoordinator.DEFAULT_REZ_OBJECT_TIMEOUT_MS,
    deviceTierDefaults: DeviceTierDefaults? = null,
    trimMemoryEvent: StateFlow<ViewerHost.MemoryTrimEvent>? = null,
    onOpenOxpArchive: ((OxpArchive, String?) -> Unit)? = null,
    pngCodec: LocalTexturePngCodec = AndroidLocalTexturePngCodec,
    transcodeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    coordinatorOverride: StudioPlanRezCoordinator? = null,
) {
    val context = LocalContext.current
    val resources = context.resources
    val scope = rememberCoroutineScope()
    val density = LocalLinkpointLook.current.densityTokens
    val resolvedTierDefaults = deviceTierDefaults ?: remember(context) {
        LocalGridRuntime.resolveDeviceTierDefaults(context)
    }
    val assetBatchConcurrency = resolvedTierDefaults.assetBatchConcurrency
    val coordinator = coordinatorOverride ?: remember(
        rezSession,
        rezObjectTimeoutMs,
        manifestStore,
        accountScope,
        assetBatchConcurrency,
        pngCodec,
        transcodeDispatcher,
    ) {
        StudioPlanRezCoordinator(
            session = rezSession,
            rezObjectTimeoutMs = rezObjectTimeoutMs,
            manifestStore = manifestStore,
            accountScope = accountScope,
            assetBatchConcurrency = assetBatchConcurrency,
            pngCodec = pngCodec,
            transcodeDispatcher = transcodeDispatcher,
        )
    }

    DisposableEffect(coordinator) {
        onDispose {
            coordinator.clearTranscodedCache()
        }
    }

    val connectionState by rezSession.state.collectAsStateWithLifecycle()
    val parcel by rezSession.parcel.collectAsStateWithLifecycle()
    val region by rezSession.region.collectAsStateWithLifecycle()
    val agentPosition by rezSession.agentPosition.collectAsStateWithLifecycle()
    val sceneRevision by rezSession.scene.structuralRevision.collectAsStateWithLifecycle()
    val activeGroupId by rezSession.activeGroupId.collectAsStateWithLifecycle()
    val groups by rezSession.groups.collectAsStateWithLifecycle()
    val capabilities by rezSession.capabilities.collectAsStateWithLifecycle()
    val taskInventories by rezSession.taskInventories.collectAsStateWithLifecycle()

    val resolvedInitialProject = remember(initialProject, initialPlan) {
        initialProject ?: initialPlan?.toPrimforgeProject()
    }
    val state = remember { RezStudioPlanWizardState(resolvedInitialProject) }
    if (state.lastInitialProject != resolvedInitialProject) {
        state.resetForInitialProject(resolvedInitialProject)
    }
    val targetParcelBudget = remember(initialTargetParcelBudget) { initialTargetParcelBudget?.takeIf { it > 0 } }

    val matchingExternalManifest = remember(
        state.rawPickedProject,
        state.importedFromExternalPicker,
        region,
        manifestStore,
        accountScope,
        state.manifestRefreshRevision,
    ) {
        if (state.importedFromExternalPicker) {
            state.rawPickedProject?.let { coordinator.findMatchingManifest(it) }
        } else {
            null
        }
    }

    val effectiveProject = remember(
        state.selectedProject,
        state.importedFromExternalPicker,
        state.rawPickedProject,
        state.isolatedPickedProjectId,
        state.bindExternalToExistingManifest,
        matchingExternalManifest,
    ) {
        val rawPicked = state.rawPickedProject
        if (state.importedFromExternalPicker && rawPicked != null) {
            if (state.bindExternalToExistingManifest && matchingExternalManifest != null) {
                rawPicked
            } else {
                val isolatedId = state.isolatedPickedProjectId ?: UUID.randomUUID().toString()
                rawPicked.copy(manifest = rawPicked.manifest.copy(projectId = isolatedId))
            }
        } else {
            state.selectedProject
        }
    }

    val effectiveManifestProvenance = remember(
        effectiveProject,
        state.importedFromExternalPicker,
        state.isolatedPickedProjectId,
        state.isolatedSessionProvenanceToken,
        state.bindExternalToExistingManifest,
        matchingExternalManifest,
        region,
        manifestStore,
        accountScope,
        state.manifestRefreshRevision,
    ) {
        if (state.importedFromExternalPicker) {
            if (state.bindExternalToExistingManifest && matchingExternalManifest != null) {
                StudioBuildManifestProvenance.UserConfirmedBinding
            } else {
                val sessionToken = state.isolatedSessionProvenanceToken?.takeIf { it.isNotBlank() }
                if (sessionToken != null && effectiveProject?.manifest?.projectId == state.isolatedPickedProjectId) {
                    StudioBuildManifestProvenance.VerifiedToken(sessionToken)
                } else {
                    StudioBuildManifestProvenance.UntrustedExternal
                }
            }
        } else {
            val localManifest = effectiveProject?.let { coordinator.findMatchingManifest(it) }
            when {
                localManifest == null -> StudioBuildManifestProvenance.UntrustedExternal

                localManifest.provenanceToken.isNotBlank() ->
                    StudioBuildManifestProvenance.VerifiedToken(localManifest.provenanceToken)

                else -> StudioBuildManifestProvenance.UserConfirmedBinding
            }
        }
    }

    val verifiedManifest = remember(
        coordinator,
        effectiveProject,
        effectiveManifestProvenance,
        region,
        manifestStore,
        accountScope,
        state.manifestRefreshRevision,
    ) {
        effectiveProject?.let { project ->
            coordinator.loadManifest(project, provenance = effectiveManifestProvenance)
        }
    }

    val hasModifyMaterialParamsCapability = remember(capabilities) {
        rezSession.hasModifyMaterialParamsCapability
    }
    val hasRenderMaterialsCapability = remember(capabilities) {
        rezSession.hasRenderMaterialsCapability
    }

    val reconcilePreview = remember(
        coordinator,
        effectiveProject,
        verifiedManifest,
        effectiveManifestProvenance,
        region,
        agentPosition,
        manifestStore,
        accountScope,
        sceneRevision,
        state.manifestRefreshRevision,
        state.uploadLocalTextures,
        hasModifyMaterialParamsCapability,
        hasRenderMaterialsCapability,
    ) {
        effectiveProject?.let { project ->
            if (verifiedManifest != null) {
                coordinator.planPredictedReconciliation(
                    project = project,
                    manifest = verifiedManifest,
                    provenance = effectiveManifestProvenance,
                    uploadBundledAssets = state.uploadLocalTextures,
                )
            } else {
                null
            }
        }
    }

    val blockedInPlaceUpdateCount = blockedInPlaceUpdateCount(state.outcome)
    val effectiveUpdateInPlaceCount = maxOf(
        reconcilePreview?.updateCount ?: 0,
        blockedInPlaceUpdateCount,
    )
    var lastObservedUpdateInPlaceCount by remember(effectiveProject, state.bindExternalToExistingManifest) {
        mutableIntStateOf(effectiveUpdateInPlaceCount)
    }
    LaunchedEffect(effectiveUpdateInPlaceCount) {
        if (effectiveUpdateInPlaceCount > lastObservedUpdateInPlaceCount) {
            state.confirmInPlaceUpdates = false
        }
        lastObservedUpdateInPlaceCount = effectiveUpdateInPlaceCount
    }
    val uploadPlan = remember(
        effectiveProject,
        hasModifyMaterialParamsCapability,
        hasRenderMaterialsCapability,
    ) {
        effectiveProject?.planAssetUploads(
            includePbrMaterials = hasModifyMaterialParamsCapability,
            includeLegacyMaterials = hasRenderMaterialsCapability,
        )
    }
    val unpromotedUploadableAssetCount = remember(uploadPlan, verifiedManifest) {
        if (uploadPlan == null) {
            0
        } else {
            val promotedTextures = verifiedManifest?.promotedTextureUuids().orEmpty()
            val promotedMaterials = verifiedManifest?.promotedMaterialUuids().orEmpty()
            uploadPlan.textureIds.count { it !in promotedTextures } +
                uploadPlan.materialIds.count { it !in promotedMaterials }
        }
    }
    val quoteRequestKey = remember(
        effectiveProject,
        effectiveManifestProvenance,
        region,
        state.uploadLocalTextures,
        hasModifyMaterialParamsCapability,
        hasRenderMaterialsCapability,
        connectionState,
        unpromotedUploadableAssetCount,
        state.manifestRefreshRevision,
    ) {
        StudioPlanQuoteRequestKey(
            project = effectiveProject,
            provenance = effectiveManifestProvenance,
            regionIdentity = canonicalRegionIdentity(region),
            uploadLocalTextures = state.uploadLocalTextures,
            hasModifyMaterialParamsCapability = hasModifyMaterialParamsCapability,
            hasRenderMaterialsCapability = hasRenderMaterialsCapability,
            connectionState = connectionState,
            unpromotedAssetCount = unpromotedUploadableAssetCount,
            manifestRefreshRevision = state.manifestRefreshRevision,
        )
    }
    val activeQuoteSummary = state.quoteSummary?.takeIf { state.quoteSummaryKey == quoteRequestKey }

    val preflight = remember(
        coordinator,
        effectiveProject,
        verifiedManifest,
        effectiveManifestProvenance,
        connectionState,
        parcel,
        region,
        agentPosition,
        activeGroupId,
        groups,
        capabilities,
        taskInventories,
        sceneRevision,
        rlvaAllowsRez,
        rezSession.rlvaAllowsRez,
        rezSession.rlvaAllowsEdit,
        targetParcelBudget,
        state.deleteRemovedPrims,
        state.manifestRefreshRevision,
    ) {
        effectiveProject?.let { project ->
            coordinator.evaluatePreflight(
                project = project,
                manifest = verifiedManifest,
                provenance = effectiveManifestProvenance,
                targetParcelBudget = targetParcelBudget,
                rlvaAllowsRez = rlvaAllowsRez && rezSession.rlvaAllowsRez,
                rlvaAllowsEdit = rezSession.rlvaAllowsEdit,
                deletionPolicy = if (state.deleteRemovedPrims) {
                    StudioBuildDeletionPolicy.DELETE_REMOTE
                } else {
                    StudioBuildDeletionPolicy.UNTRACK_ONLY
                },
            )
        }
    }

    val startQuoteRequest: (StudioPlanQuoteRequestKey) -> Unit = { key ->
        launchStudioPlanQuoteRequest(
            key = key,
            currentKeyProvider = { quoteRequestKey },
            state = state,
            coordinator = coordinator,
            scope = scope,
            context = context,
            resources = resources,
        )
    }

    LaunchedEffect(effectiveProject) {
        state.deleteRemovedPrims = false
        state.confirmInPlaceUpdates = false
        state.queueError = null
        if (!state.isRunning) {
            coordinator.clearTranscodedCache()
        }
    }

    LaunchedEffect(quoteRequestKey) {
        state.cancelQuoteJob()
        state.quoteSummary = null
        state.quoteSummaryKey = null
        state.quoteError = null
        state.confirmUploadFee = false
        if (
            quoteRequestKey.project != null &&
            quoteRequestKey.uploadLocalTextures &&
            quoteRequestKey.unpromotedAssetCount > 0 &&
            quoteRequestKey.connectionState == ConnectionState.CONNECTED &&
            !state.isRunning &&
            !state.isLoadingFile &&
            !state.isQueueing
        ) {
            startQuoteRequest(quoteRequestKey)
        }
    }

    LaunchedEffect(trimMemoryEvent) {
        trimMemoryEvent?.drop(1)?.collect { event ->
            if (event.tier.isAggressive && !state.isRunning && !state.isQueueing) {
                val hadPendingFileLoad = state.isLoadingFile
                state.cancelFileLoad()
                state.cancelQuoteJob()
                coordinator.clearTranscodedCache()
                state.quoteSummary = null
                state.quoteSummaryKey = null
                state.quoteError = null
                state.confirmUploadFee = false
                // Only SAF-loaded documents are reloadable. A caller-supplied plan/project
                // may have no backing file and is still retained by its caller/remember key.
                if (state.importedFromExternalPicker || (hadPendingFileLoad && effectiveProject == null)) {
                    state.clearSelectedProjectState(coordinator)
                    state.outcome = null
                    state.trimmedNotice = resources.getString(BuildStudioR.string.world_build_rez_studio_plan_memory_trimmed_notice)
                }
            }
        }
    }

    val filePicker = rememberRezStudioPlanFilePicker(
        state = state,
        coordinator = coordinator,
        resolvedTierDefaults = resolvedTierDefaults,
        onOpenOxpArchive = onOpenOxpArchive,
    )

    val cancelActiveRez: () -> Unit = {
        state.activeJob?.cancel()
    }

    val startRez: (StudioBuildConflictResolution) -> Unit = { conflictResolution ->
        val project = effectiveProject
        if (project != null && !state.isRunning && !state.isLoadingFile && !state.isQueueing) {
            state.isRunning = true
            state.trimmedNotice = null
            state.outcome = null
            val projectTitle = project.manifest.projectName.ifBlank { project.regionName }
            state.progress = StudioPlanRezProgress(
                phase = StudioPlanRezPhase.PREFLIGHT,
                currentStep = 0,
                totalSteps = project.prims.size.coerceAtLeast(1),
                rezzedPrimsCount = 0,
                totalPrimsCount = project.prims.size,
                activeLabel = projectTitle,
            )
            state.activeJob = scope.launch {
                try {
                    val result = executeStudioPlanRez(
                        coordinator = coordinator,
                        project = project,
                        uploadLocalTextures = state.uploadLocalTextures,
                        unpromotedUploadableAssetCount = unpromotedUploadableAssetCount,
                        activeQuoteSummary = activeQuoteSummary,
                        confirmUploadFee = state.confirmUploadFee,
                        deleteRemovedPrims = state.deleteRemovedPrims,
                        effectiveManifestProvenance = effectiveManifestProvenance,
                        confirmInPlaceUpdates = state.confirmInPlaceUpdates,
                        conflictResolution = conflictResolution,
                        onProgress = { snapshot -> state.progress = snapshot },
                    )
                    val persisted = result.persistedManifest
                    if (persisted != null && persisted.provenanceToken.isNotBlank()) {
                        if (state.importedFromExternalPicker && !(state.bindExternalToExistingManifest && matchingExternalManifest != null)) {
                            if (persisted.projectId.isNotBlank()) {
                                state.isolatedPickedProjectId = persisted.projectId
                                state.isolatedSessionProvenanceToken = persisted.provenanceToken
                            }
                        }
                    }
                    state.manifestRefreshRevision++
                    state.outcome = result
                    if (result is StudioPlanRezOutcome.Completed) {
                        onStatus(formatRezCompletedStatusMessage(context, resources, result), false)
                    }
                } finally {
                    state.progress = null
                    state.activeJob = null
                    state.isRunning = false
                }
            }
        }
    }

    val queueOffline: () -> Unit = {
        val project = effectiveProject
        val callback = onQueueOfflineBuild
        if (project != null && callback != null && !state.isRunning && !state.isLoadingFile && !state.isQueueing) {
            val queuedUploadLocalTextures = state.uploadLocalTextures
            val queuedQuoteTotal = if (state.confirmUploadFee) activeQuoteSummary?.totalUploadPrice else null
            val queuedAllowInPlaceUpdates = state.confirmInPlaceUpdates
            val queuedConflictResolution = StudioBuildConflictResolution.PAUSE_ON_CONFLICT
            val queuedManifestProvenanceToken = when (val provenance = effectiveManifestProvenance) {
                is StudioBuildManifestProvenance.VerifiedToken -> provenance.token.takeIf { it.isNotBlank() }
                StudioBuildManifestProvenance.UserConfirmedBinding -> verifiedManifest?.provenanceToken?.takeIf { it.isNotBlank() }
                StudioBuildManifestProvenance.UntrustedExternal -> null
            } ?: state.outcome?.persistedManifest
                ?.takeIf { it.projectId == project.manifest.projectId }
                ?.provenanceToken
                ?.takeIf { it.isNotBlank() }
            state.queueError = null
            state.isQueueing = true
            scope.launch {
                try {
                    stageAndQueueOfflineBuild(
                        context = context,
                        resources = resources,
                        project = project,
                        outboxStore = outboxStore,
                        resolvedTierDefaults = resolvedTierDefaults,
                        queuedUploadLocalTextures = queuedUploadLocalTextures,
                        queuedQuoteTotal = queuedQuoteTotal,
                        queuedConflictResolution = queuedConflictResolution,
                        queuedManifestProvenanceToken = queuedManifestProvenanceToken,
                        queuedAllowInPlaceUpdates = queuedAllowInPlaceUpdates,
                        callback = callback,
                        onQueueError = { state.queueError = it },
                        onQueued = { label ->
                            onStatus(
                                resources.getString(BuildStudioR.string.world_build_rez_studio_plan_queued_offline_status, label),
                                false,
                            )
                            onDismiss()
                        },
                    )
                } finally {
                    state.isQueueing = false
                }
            }
        }
    }

    val isResumableOutcome = state.outcome is StudioPlanRezOutcome.Interrupted ||
        state.outcome is StudioPlanRezOutcome.Cancelled ||
        state.outcome is StudioPlanRezOutcome.Failed
    val hasResumableSession = effectiveProject != null &&
        (verifiedManifest != null || state.outcome?.persistedManifest != null)
    val showResumeAction = isResumableOutcome && hasResumableSession
    val showRetryForInPlaceApproval = blockedInPlaceUpdateCount > 0 && effectiveProject != null

    RezStudioPlanWizardDialogFrame(
        state = state,
        connectionState = connectionState,
        effectiveProject = effectiveProject,
        preflight = preflight,
        activeQuoteSummary = activeQuoteSummary,
        unpromotedUploadableAssetCount = unpromotedUploadableAssetCount,
        showResumeAction = showResumeAction,
        showRetryForInPlaceApproval = showRetryForInPlaceApproval,
        savedPrimCount = verifiedManifest?.prims?.size ?: 0,
        matchingExternalBuildName = matchingExternalManifest?.let { it.projectName.ifBlank { it.projectId } },
        isReconcilingExistingBuild = reconcilePreview != null,
        effectiveUpdateInPlaceCount = effectiveUpdateInPlaceCount,
        removedCount = reconcilePreview?.removedCount ?: 0,
        canQueueOffline = onQueueOfflineBuild != null,
        onDismiss = onDismiss,
        onCancelActiveRez = cancelActiveRez,
        onQueueOffline = queueOffline,
        onStartRez = startRez,
        onPickPlan = {
            val _ = filePicker.safeLaunch(arrayOf("*/*")) {
                state.loadError = resources.getString(ViewerResourceBridge.stringResByName("picker_file_unavailable", "No file picker app is available on this device."))
            }
        },
        onRequestQuote = { startQuoteRequest(quoteRequestKey) },
    )
}

private fun blockedInPlaceUpdateCount(outcome: StudioPlanRezOutcome?): Int = (outcome as? StudioPlanRezOutcome.Blocked)
    ?.preflight
    ?.blockers
    ?.filterIsInstance<StudioPlanPreflightBlocker.InPlaceUpdateApprovalRequired>()
    ?.maxOfOrNull { it.updateCount }
    ?: 0

private fun launchStudioPlanQuoteRequest(
    key: StudioPlanQuoteRequestKey,
    currentKeyProvider: () -> StudioPlanQuoteRequestKey,
    state: RezStudioPlanWizardState,
    coordinator: StudioPlanRezCoordinator,
    scope: kotlinx.coroutines.CoroutineScope,
    context: android.content.Context,
    resources: android.content.res.Resources,
) {
    val project = key.project ?: return
    if (state.isLoadingFile || state.isQueueing || state.isRunning) return
    state.quoteJob?.cancel()
    val requestToken = ++state.activeQuoteRequestToken
    state.isQuoting = true
    state.quoteError = null
    state.confirmUploadFee = false
    state.quoteJob = scope.launch {
        try {
            val fresh = coordinator.quoteAssetUploads(
                project = project,
                provenance = key.provenance,
            )
            if (state.activeQuoteRequestToken != requestToken || currentKeyProvider() != key) {
                return@launch
            }
            state.quoteSummary = fresh
            state.quoteSummaryKey = key
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (state.activeQuoteRequestToken != requestToken || currentKeyProvider() != key) {
                return@launch
            }
            state.quoteSummary = null
            state.quoteSummaryKey = null
            state.quoteError = resources.getString(
                BuildStudioR.string.world_build_rez_studio_plan_quote_error,
                e.toUserFacingError(context = context, logTag = "RezStudioPlanWizard"),
            )
        } finally {
            if (state.activeQuoteRequestToken == requestToken) {
                state.quoteJob = null
                state.isQuoting = false
            }
        }
    }
}

private class RezStudioPlanWizardState(initialProject: PrimforgeProject?) {
    var lastInitialProject by mutableStateOf(initialProject)
        private set
    var selectedProject by mutableStateOf(initialProject)
    var importedFromExternalPicker by mutableStateOf(false)
    var rawPickedProject by mutableStateOf<PrimforgeProject?>(null)
    var isolatedPickedProjectId by mutableStateOf<String?>(null)
    var isolatedSessionProvenanceToken by mutableStateOf<String?>(null)
    var manifestRefreshRevision by mutableLongStateOf(0L)
    var bindExternalToExistingManifest by mutableStateOf(false)
    var confirmInPlaceUpdates by mutableStateOf(false)
    val fileReadMutex = Mutex()
    var fileLoadJob by mutableStateOf<Job?>(null)
    var activeFileLoadToken by mutableLongStateOf(0L)
    var isLoadingFile by mutableStateOf(false)
    var loadError by mutableStateOf<String?>(null)
    var trimmedNotice by mutableStateOf<String?>(null)
    var uploadLocalTextures by mutableStateOf(true)
    var deleteRemovedPrims by mutableStateOf(false)
    var quoteJob by mutableStateOf<Job?>(null)
    var activeQuoteRequestToken by mutableLongStateOf(0L)
    var isQuoting by mutableStateOf(false)
    var quoteSummary by mutableStateOf<StudioPlanTextureQuoteSummary?>(null)
    var quoteSummaryKey by mutableStateOf<StudioPlanQuoteRequestKey?>(null)
    var quoteError by mutableStateOf<String?>(null)
    var confirmUploadFee by mutableStateOf(false)
    var activeJob by mutableStateOf<Job?>(null)
    var isRunning by mutableStateOf(false)
    var isQueueing by mutableStateOf(false)
    var queueError by mutableStateOf<String?>(null)
    var progress by mutableStateOf<StudioPlanRezProgress?>(null)
    var outcome by mutableStateOf<StudioPlanRezOutcome?>(null)

    fun resetForInitialProject(initialProject: PrimforgeProject?) {
        if (lastInitialProject == initialProject) return
        lastInitialProject = initialProject
        selectedProject = initialProject
        importedFromExternalPicker = false
        rawPickedProject = null
        isolatedPickedProjectId = null
        isolatedSessionProvenanceToken = null
        manifestRefreshRevision = 0L
        bindExternalToExistingManifest = false
        confirmInPlaceUpdates = false
        quoteSummaryKey = null
        confirmUploadFee = false
    }

    fun cancelQuoteJob() {
        quoteJob?.cancel()
        quoteJob = null
        activeQuoteRequestToken++
        isQuoting = false
    }

    fun clearSelectedProjectState(coordinator: StudioPlanRezCoordinator) {
        selectedProject = null
        rawPickedProject = null
        isolatedPickedProjectId = null
        isolatedSessionProvenanceToken = null
        importedFromExternalPicker = false
        bindExternalToExistingManifest = false
        confirmInPlaceUpdates = false
        confirmUploadFee = false
        quoteSummary = null
        quoteSummaryKey = null
        if (!isRunning) {
            coordinator.clearTranscodedCache()
        }
    }

    fun cancelFileLoad() {
        activeFileLoadToken++
        fileLoadJob?.cancel()
        fileLoadJob = null
        isLoadingFile = false
    }
}

@Composable
private fun rememberRezStudioPlanFilePicker(
    state: RezStudioPlanWizardState,
    coordinator: StudioPlanRezCoordinator,
    resolvedTierDefaults: DeviceTierDefaults,
    onOpenOxpArchive: ((OxpArchive, String?) -> Unit)?,
): ManagedActivityResultLauncher<Array<String>, Uri?> {
    val context = LocalContext.current
    val resources = context.resources
    val scope = rememberCoroutineScope()
    return rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null || state.isRunning || state.isQueueing) return@rememberLauncherForActivityResult
        state.cancelFileLoad()
        state.cancelQuoteJob()
        coordinator.clearTranscodedCache()
        state.quoteSummary = null
        state.quoteSummaryKey = null
        state.quoteError = null
        state.confirmUploadFee = false
        val requestToken = state.activeFileLoadToken
        state.isLoadingFile = true
        state.loadError = null
        state.trimmedNotice = null
        state.outcome = null
        state.fileLoadJob = scope.launch {
            try {
                val oxpMaxBytes = resolvedTierDefaults.oxpReadLimits.maxTotalUncompressedBytes
                val metadata = withContext(Dispatchers.IO) {
                    querySafDocumentMetadata(context, uri)
                }
                if (state.activeFileLoadToken != requestToken) return@launch
                val displayName = metadata.displayName?.takeIf { it.isNotBlank() } ?: "studio-plan.pfs"
                val isExplicitOxp = displayName.endsWith(".oxp", ignoreCase = true)
                val isExplicitPfs = displayName.endsWith(".pfs", ignoreCase = true)
                val maxReadBytes = when {
                    onOpenOxpArchive == null -> StudioPlanCodec.MAX_PLAN_BYTES
                    isExplicitPfs -> StudioPlanCodec.MAX_PLAN_BYTES
                    isExplicitOxp -> oxpMaxBytes
                    else -> maxOf(StudioPlanCodec.MAX_PLAN_BYTES, oxpMaxBytes)
                }
                val reportedSize = metadata.reportedSize
                if (reportedSize != null && reportedSize > maxReadBytes) {
                    state.clearSelectedProjectState(coordinator)
                    val maxMb = (maxReadBytes / (1024L * 1024L)).coerceAtLeast(1L)
                    state.loadError = resources.getString(
                        BuildStudioR.string.world_build_rez_studio_plan_load_error,
                        resources.getString(BuildStudioR.string.world_build_rez_studio_plan_error_too_large, maxMb),
                    )
                    return@launch
                }

                val streamResult = readPickedStudioPlanOrOxp(
                    context = context,
                    uri = uri,
                    fileReadMutex = state.fileReadMutex,
                    resolvedTierDefaults = resolvedTierDefaults,
                    displayName = displayName,
                    isExplicitOxp = isExplicitOxp,
                    isExplicitPfs = isExplicitPfs,
                    maxReadBytes = maxReadBytes,
                    allowOxpRouting = onOpenOxpArchive != null,
                )
                if (state.activeFileLoadToken != requestToken) return@launch

                when (streamResult) {
                    null -> {
                        state.clearSelectedProjectState(coordinator)
                        state.loadError = resources.getString(
                            BuildStudioR.string.world_build_rez_studio_plan_load_error,
                            resources.getString(ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_error_open_file", "Unable to open the selected file.")),
                        )
                    }

                    is StudioPlanOrOxpRead.Oxp -> {
                        onOpenOxpArchive?.invoke(
                            streamResult.archive,
                            resolveOxpDisplayName(streamResult.displayName, streamResult.archive.name),
                        )
                    }

                    is StudioPlanOrOxpRead.Pfs -> {
                        val isolatedId = UUID.randomUUID().toString()
                        state.rawPickedProject = streamResult.project
                        state.isolatedPickedProjectId = isolatedId
                        state.isolatedSessionProvenanceToken = null
                        state.importedFromExternalPicker = true
                        state.bindExternalToExistingManifest = false
                        state.confirmInPlaceUpdates = false
                        state.selectedProject = streamResult.project.copy(
                            manifest = streamResult.project.manifest.copy(projectId = isolatedId),
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: OxpCodecException) {
                if (state.activeFileLoadToken != requestToken) return@launch
                state.clearSelectedProjectState(coordinator)
                val detail = when (val f = e.failure) {
                    is OxpParseFailure.TotalSizeLimitExceeded -> {
                        val maxMb = (f.maxTotalBytes / (1024L * 1024L)).coerceAtLeast(1L)
                        resources.getString(BuildStudioR.string.world_build_rez_studio_plan_error_too_large, maxMb)
                    }

                    else -> e.formatLocalized(context)
                }
                state.loadError = resources.getString(
                    BuildStudioR.string.world_build_rez_studio_plan_load_error,
                    detail,
                )
            } catch (e: FileNotFoundException) {
                if (state.activeFileLoadToken != requestToken) return@launch
                state.clearSelectedProjectState(coordinator)
                state.loadError = resources.getString(
                    BuildStudioR.string.world_build_rez_studio_plan_load_error,
                    resources.getString(ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_error_open_file", "Unable to open the selected file.")),
                )
            } catch (e: SecurityException) {
                if (state.activeFileLoadToken != requestToken) return@launch
                state.clearSelectedProjectState(coordinator)
                state.loadError = resources.getString(
                    BuildStudioR.string.world_build_rez_studio_plan_load_error,
                    resources.getString(ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_error_open_file", "Unable to open the selected file.")),
                )
            } catch (e: IOException) {
                if (state.activeFileLoadToken != requestToken) return@launch
                state.clearSelectedProjectState(coordinator)
                val detail = e.toUserFacingError(context = context, logTag = "RezStudioPlanWizard")
                state.loadError = resources.getString(
                    BuildStudioR.string.world_build_rez_studio_plan_load_error,
                    detail,
                )
            } catch (e: Exception) {
                if (state.activeFileLoadToken != requestToken) return@launch
                state.clearSelectedProjectState(coordinator)
                val detail = when (e) {
                    is StudioPlanParseException -> e.formatLocalized(context)
                    else -> e.toUserFacingError(context = context, logTag = "RezStudioPlanWizard")
                }
                state.loadError = resources.getString(
                    BuildStudioR.string.world_build_rez_studio_plan_load_error,
                    detail,
                )
            } finally {
                if (state.activeFileLoadToken == requestToken) {
                    state.fileLoadJob = null
                    state.isLoadingFile = false
                }
            }
        }
    }
}

@Composable
private fun RezStudioPlanWizardDialogFrame(
    state: RezStudioPlanWizardState,
    connectionState: ConnectionState,
    effectiveProject: PrimforgeProject?,
    preflight: StudioPlanPreflightResult?,
    activeQuoteSummary: StudioPlanTextureQuoteSummary?,
    unpromotedUploadableAssetCount: Int,
    showResumeAction: Boolean,
    showRetryForInPlaceApproval: Boolean,
    savedPrimCount: Int,
    matchingExternalBuildName: String?,
    isReconcilingExistingBuild: Boolean,
    effectiveUpdateInPlaceCount: Int,
    removedCount: Int,
    canQueueOffline: Boolean,
    onDismiss: () -> Unit,
    onCancelActiveRez: () -> Unit,
    onQueueOffline: () -> Unit,
    onStartRez: (StudioBuildConflictResolution) -> Unit,
    onPickPlan: () -> Unit,
    onRequestQuote: () -> Unit,
) {
    val showConfirmAction = state.outcome == null || showResumeAction || showRetryForInPlaceApproval
    ThemedDialog(
        title = stringResource(BuildStudioR.string.world_build_rez_studio_plan_title),
        subtitle = stringResource(BuildStudioR.string.world_build_rez_studio_plan_subtitle),
        onDismissRequest = {
            if (!state.isRunning && !state.isQueueing) {
                state.cancelFileLoad()
                onDismiss()
            }
        },
        canDismiss = !state.isRunning && !state.isQueueing,
        showCloseButton = !state.isRunning && !state.isQueueing,
        closeTestTag = "rez_studio_plan_close_icon",
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
        scrollableBody = false,
        modifier = Modifier.testTag("rez_studio_plan_wizard_dialog"),
        dismissButton = {
            if (state.isRunning) {
                ThemedButton(
                    onClick = onCancelActiveRez,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("rez_studio_plan_cancel_button"),
                ) {
                    Text(stringResource(BuildStudioR.string.world_build_rez_studio_plan_cancel_button))
                }
            } else {
                ThemedButton(
                    onClick = {
                        state.cancelFileLoad()
                        onDismiss()
                    },
                    enabled = !state.isQueueing,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("rez_studio_plan_dismiss_button"),
                ) {
                    Text(stringResource(BuildStudioR.string.world_build_rez_studio_plan_close_button))
                }
            }
        },
        confirmButton = if (!state.isRunning && showConfirmAction) {
            if (!showResumeAction && !showRetryForInPlaceApproval && connectionState != ConnectionState.CONNECTED && canQueueOffline && effectiveProject != null) {
                {
                    ThemedButton(
                        onClick = onQueueOffline,
                        variant = ThemedButtonVariant.PRIMARY,
                        enabled = effectiveProject.prims.isNotEmpty() && !state.isLoadingFile && !state.isQueueing,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("rez_studio_plan_queue_offline_button"),
                    ) {
                        Text(stringResource(BuildStudioR.string.world_build_rez_studio_plan_queue_offline_button))
                    }
                }
            } else {
                val inPlaceUpdatesApproved = effectiveUpdateInPlaceCount == 0 || state.confirmInPlaceUpdates
                val uploadFeeReady = if (!state.uploadLocalTextures || unpromotedUploadableAssetCount == 0) {
                    true
                } else {
                    activeQuoteSummary != null &&
                        activeQuoteSummary.missingPayloadIds.isEmpty() &&
                        activeQuoteSummary.missingMaterialPayloadIds.isEmpty() &&
                        (activeQuoteSummary.totalUploadPrice <= 0 || state.confirmUploadFee)
                }
                {
                    ThemedButton(
                        onClick = { onStartRez(StudioBuildConflictResolution.PAUSE_ON_CONFLICT) },
                        variant = ThemedButtonVariant.PRIMARY,
                        enabled = connectionState == ConnectionState.CONNECTED &&
                            effectiveProject != null &&
                            preflight?.canRez == true &&
                            inPlaceUpdatesApproved &&
                            uploadFeeReady &&
                            !state.isQuoting &&
                            !state.isLoadingFile &&
                            !state.isQueueing,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("rez_studio_plan_rez_button"),
                    ) {
                        Text(
                            if (showResumeAction) {
                                viewerStringResource("world_build_rez_studio_plan_resume_button", "Resume Rez")
                            } else {
                                stringResource(BuildStudioR.string.world_build_rez_studio_plan_rez_button)
                            },
                        )
                    }
                }
            }
        } else {
            null
        },
    ) {
        val look = LocalLinkpointLook.current
        val density = look.densityTokens
        val cardStackSpacing = look.cardStackSpacing
        val twoColumn = LocalAdaptiveDialogSpec.current.twoColumn
        val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
        val primaryScrollState = rememberScrollState()
        val secondaryScrollState = rememberScrollState()
        val singleColumnScrollState = rememberScrollState()
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(cardStackSpacing),
        ) {
            state.queueError?.let { errorMsg ->
                ThemedInlineStatusBanner(
                    message = errorMsg,
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("rez_studio_plan_queue_error"),
                )
            }

            val activeProgress = state.progress
            val activeOutcome = state.outcome
            if (state.isRunning && activeProgress != null) {
                Column(
                    modifier = if (isUnifiedScroll) {
                        Modifier.fillMaxWidth()
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(singleColumnScrollState)
                    },
                    verticalArrangement = Arrangement.spacedBy(cardStackSpacing),
                ) {
                    RezStudioPlanProgressSection(progress = activeProgress)
                }
            } else {
                val hasLoadedPlanAndPreflight = showConfirmAction && effectiveProject != null && preflight != null
                val hasSecondaryOptions = effectiveUpdateInPlaceCount > 0 ||
                    removedCount > 0 ||
                    unpromotedUploadableAssetCount > 0
                if (hasLoadedPlanAndPreflight) {
                    if (activeOutcome != null) {
                        RezStudioPlanOutcomeSection(
                            outcome = activeOutcome,
                            hasResumableSession = showResumeAction,
                            savedPrimCount = savedPrimCount,
                            onResolveConflict = onStartRez,
                        )
                    }
                    val useTwoPane = twoColumn && hasSecondaryOptions
                    MovableTwoPaneContainer(
                        useTwoPane = useTwoPane,
                        layoutKey = Pair(useTwoPane, isUnifiedScroll),
                        twoPaneModifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false),
                        stackedModifier = if (isUnifiedScroll) {
                            Modifier.fillMaxWidth()
                        } else {
                            Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .verticalScroll(singleColumnScrollState)
                        },
                        primaryTwoPaneModifier = {
                            Modifier
                                .weight(1f)
                                .verticalScroll(primaryScrollState)
                        },
                        secondaryTwoPaneModifier = {
                            Modifier
                                .weight(1f)
                                .verticalScroll(secondaryScrollState)
                        },
                        horizontalArrangement = Arrangement.spacedBy(density.sectionSpacing),
                        verticalArrangement = if (hasSecondaryOptions) {
                            Arrangement.spacedBy(cardStackSpacing)
                        } else {
                            Arrangement.Top
                        },
                        primaryContent = { paneModifier ->
                            Column(
                                modifier = paneModifier.testTag("rez_studio_plan_summary_pane"),
                                verticalArrangement = Arrangement.spacedBy(cardStackSpacing),
                            ) {
                                if (!state.isRunning && !state.isQueueing) {
                                    RezStudioPlanPickerSection(
                                        project = effectiveProject,
                                        loadError = state.loadError,
                                        trimmedNotice = state.trimmedNotice,
                                        onPickPlan = onPickPlan,
                                    )
                                }
                                if (activeOutcome == null && state.importedFromExternalPicker && matchingExternalBuildName != null) {
                                    ThemedHorizontalDivider()
                                    RezStudioPlanExternalImportSection(
                                        existingBuildName = matchingExternalBuildName,
                                        bindToExistingEnabled = state.bindExternalToExistingManifest,
                                        onBindToExistingChange = { enabled ->
                                            state.bindExternalToExistingManifest = enabled
                                            state.confirmInPlaceUpdates = false
                                        },
                                    )
                                }

                                ThemedHorizontalDivider()
                                RezStudioPlanPreflightSection(
                                    preflight = preflight,
                                    isReconcilingExistingBuild = isReconcilingExistingBuild,
                                )
                            }
                        },
                        secondaryContent = { paneModifier ->
                            if (hasSecondaryOptions) {
                                Column(
                                    modifier = paneModifier.testTag("rez_studio_plan_options_pane"),
                                    verticalArrangement = Arrangement.spacedBy(cardStackSpacing),
                                ) {
                                    var emittedSection = false
                                    if (effectiveUpdateInPlaceCount > 0) {
                                        if (!useTwoPane) {
                                            ThemedHorizontalDivider()
                                        }
                                        RezStudioPlanUpdateInPlaceSection(
                                            updateCount = effectiveUpdateInPlaceCount,
                                            confirmed = state.confirmInPlaceUpdates,
                                            onConfirmedChange = { state.confirmInPlaceUpdates = it },
                                        )
                                        emittedSection = true
                                    }

                                    if (removedCount > 0) {
                                        if (!useTwoPane || emittedSection) {
                                            ThemedHorizontalDivider()
                                        }
                                        RezStudioPlanRemovedPrimsSection(
                                            removedCount = removedCount,
                                            deleteRemoteEnabled = state.deleteRemovedPrims,
                                            onDeleteRemoteEnabledChange = { state.deleteRemovedPrims = it },
                                        )
                                        emittedSection = true
                                    }

                                    if (unpromotedUploadableAssetCount > 0) {
                                        if (!useTwoPane || emittedSection) {
                                            ThemedHorizontalDivider()
                                        }
                                        RezStudioPlanTexturesSection(
                                            referencedCount = unpromotedUploadableAssetCount,
                                            uploadEnabled = state.uploadLocalTextures,
                                            onUploadEnabledChange = { state.uploadLocalTextures = it },
                                            isQuoting = state.isQuoting,
                                            quoteSummary = activeQuoteSummary,
                                            quoteError = state.quoteError,
                                            uploadFeeApproved = state.confirmUploadFee,
                                            onUploadFeeApprovedChange = { state.confirmUploadFee = it },
                                            canQuote = connectionState == ConnectionState.CONNECTED && !state.isQuoting && !state.isLoadingFile && !state.isQueueing,
                                            onRequestQuote = onRequestQuote,
                                        )
                                    }
                                }
                            }
                        },
                    )
                } else {
                    Column(
                        modifier = if (isUnifiedScroll) {
                            Modifier.fillMaxWidth()
                        } else {
                            Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                                .verticalScroll(singleColumnScrollState)
                        },
                        verticalArrangement = Arrangement.spacedBy(cardStackSpacing),
                    ) {
                        if (!state.isRunning && !state.isQueueing) {
                            RezStudioPlanPickerSection(
                                project = effectiveProject,
                                loadError = state.loadError,
                                trimmedNotice = state.trimmedNotice,
                                onPickPlan = onPickPlan,
                            )
                        }
                        if (activeOutcome != null) {
                            RezStudioPlanOutcomeSection(
                                outcome = activeOutcome,
                                hasResumableSession = showResumeAction,
                                savedPrimCount = savedPrimCount,
                                onResolveConflict = onStartRez,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RezStudioPlanPickerSection(
    project: PrimforgeProject?,
    loadError: String?,
    trimmedNotice: String?,
    onPickPlan: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_rez_studio_plan_section_plan))
    ThemedCard(modifier = Modifier.fillMaxWidth()) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            if (project == null) {
                Text(
                    text = stringResource(BuildStudioR.string.world_build_rez_studio_plan_empty_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurfaceVariant,
                )
            } else {
                Text(
                    text = project.manifest.projectName.ifBlank { project.regionName },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.onSurface,
                    modifier = Modifier.testTag("rez_studio_plan_name"),
                )
                Text(
                    text = viewerPluralStringResource(
                        "world_build_rez_studio_plan_prim_count",
                        "%1\$d prim",
                        "%1\$d prims",
                        project.prims.size,
                        project.prims.size,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("rez_studio_plan_prim_count"),
                )
                if (project.pbrMaterials.isNotEmpty()) {
                    Text(
                        text = viewerPluralStringResource(
                            "world_build_rez_studio_plan_pbr_material_count",
                            "%1\$d PBR material",
                            "%1\$d PBR materials",
                            project.pbrMaterials.size,
                            project.pbrMaterials.size,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.testTag("rez_studio_plan_pbr_count"),
                    )
                }
            }
            ThemedButton(
                onClick = onPickPlan,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("rez_studio_plan_pick_file_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Inventory.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(
                        if (project == null) {
                            BuildStudioR.string.world_build_rez_studio_plan_pick_file
                        } else {
                            BuildStudioR.string.world_build_rez_studio_plan_change_file
                        },
                    ),
                    modifier = Modifier.padding(start = density.listSpacing),
                )
            }
        }
    }
    if (trimmedNotice != null) {
        ThemedInlineStatusBanner(
            message = trimmedNotice,
            tone = StatusBadgeTone.WARNING,
            modifier = Modifier.testTag("rez_studio_plan_memory_trimmed_banner"),
        )
    }
    if (loadError != null) {
        ThemedInlineStatusBanner(
            message = loadError,
            tone = StatusBadgeTone.ERROR,
            modifier = Modifier.testTag("rez_studio_plan_load_error"),
        )
    }
}

@Composable
private fun RezStudioPlanPreflightSection(
    preflight: StudioPlanPreflightResult,
    isReconcilingExistingBuild: Boolean = false,
) {
    val density = LocalLinkpointLook.current.densityTokens
    ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_rez_studio_plan_section_preflight))
    ThemedCard(modifier = Modifier.fillMaxWidth()) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            val parcelDisplay = preflight.parcelName ?: stringResource(BuildStudioR.string.world_build_rez_studio_plan_unknown_value)
            Text(
                text = stringResource(BuildStudioR.string.world_build_rez_studio_plan_parcel_label, parcelDisplay),
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurface,
                modifier = Modifier.testTag("rez_studio_plan_parcel_name"),
            )
            Text(
                text = stringResource(
                    if (preflight.canCreateObjects) {
                        BuildStudioR.string.world_build_rez_studio_plan_permission_allowed
                    } else {
                        BuildStudioR.string.world_build_rez_studio_plan_permission_denied
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = if (preflight.canCreateObjects) contentCs.primary else contentCs.error,
                modifier = Modifier.testTag("rez_studio_plan_permission_status"),
            )
            Text(
                text = if (preflight.remainingPrims != null) {
                    stringResource(
                        BuildStudioR.string.world_build_rez_studio_plan_capacity_label,
                        preflight.requiredPrims,
                        preflight.remainingPrims!!,
                    )
                } else {
                    stringResource(
                        BuildStudioR.string.world_build_rez_studio_plan_capacity_unknown,
                        preflight.requiredPrims,
                    )
                },
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("rez_studio_plan_capacity_status"),
            )
            Text(
                text = stringResource(
                    BuildStudioR.string.world_build_rez_studio_plan_advisory_li_label,
                    preflight.advisoryLandImpact.landImpact,
                ),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (preflight.hasAdvisoryLandImpactWarning) contentCs.error else contentCs.onSurface,
                modifier = Modifier.testTag("rez_studio_plan_advisory_li"),
            )
            if (isReconcilingExistingBuild) {
                Text(
                    text = viewerStringResource(
                        "world_build_rez_studio_plan_advisory_li_delta_label",
                        "Net advisory Land Impact delta: ~%1\$d LI",
                        preflight.deltaAdvisoryLandImpact,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = if (preflight.exceedsConnectedRemainingCapacity) contentCs.error else contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("rez_studio_plan_advisory_li_delta"),
                )
            }
            Text(
                text = stringResource(
                    BuildStudioR.string.world_build_rez_studio_plan_advisory_weights_label,
                    LocaleFormatters.formatDecimal(preflight.advisoryLandImpact.downloadWeight, decimals = 1),
                    LocaleFormatters.formatDecimal(preflight.advisoryLandImpact.physicsWeight, decimals = 1),
                    LocaleFormatters.formatDecimal(preflight.advisoryLandImpact.serverWeight, decimals = 1),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("rez_studio_plan_advisory_weights"),
            )
            preflight.offlineBudgetEvaluation?.let { budget ->
                Text(
                    text = stringResource(
                        BuildStudioR.string.world_build_rez_studio_plan_budget_label,
                        budget.targetBudget,
                        budget.remainingBudget,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (budget.isOverBudget) contentCs.error else contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("rez_studio_plan_budget_status"),
                )
            }
            Text(
                text = stringResource(BuildStudioR.string.world_build_rez_studio_plan_advisory_li_note),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("rez_studio_plan_advisory_li_note"),
            )
        }
    }
    if (preflight.exceedsConnectedRemainingCapacity) {
        ThemedInlineStatusBanner(
            message = stringResource(
                BuildStudioR.string.world_build_rez_studio_plan_connected_li_warning,
                preflight.deltaAdvisoryLandImpact,
                preflight.remainingPrims!!,
            ),
            tone = StatusBadgeTone.WARNING,
            modifier = Modifier.testTag("rez_studio_plan_advisory_li_warning"),
        )
    } else if (preflight.offlineBudgetEvaluation?.isOverBudget == true) {
        val budget = preflight.offlineBudgetEvaluation!!
        ThemedInlineStatusBanner(
            message = stringResource(
                BuildStudioR.string.world_build_rez_studio_plan_budget_over_warning,
                budget.estimatedLandImpact,
                budget.targetBudget,
                budget.overBudgetBy,
            ),
            tone = StatusBadgeTone.WARNING,
            modifier = Modifier.testTag("rez_studio_plan_advisory_li_warning"),
        )
    }
    for ((idx, blocker) in preflight.blockers.withIndex()) {
        ThemedInlineStatusBanner(
            message = preflightBlockerMessage(blocker),
            tone = StatusBadgeTone.ERROR,
            modifier = Modifier.testTag("rez_studio_plan_blocker_$idx"),
        )
    }
    for ((idx, warning) in preflight.compatibility.warnings.withIndex()) {
        ThemedInlineStatusBanner(
            message = warning.formatLocalized(),
            tone = StatusBadgeTone.WARNING,
            modifier = Modifier.testTag("rez_studio_plan_compat_warning_$idx"),
        )
    }
}

@Composable
internal fun preflightBlockerMessage(blocker: StudioPlanPreflightBlocker): String = when (blocker) {
    StudioPlanPreflightBlocker.NotConnected ->
        stringResource(BuildStudioR.string.world_build_rez_studio_plan_blocker_disconnected)

    StudioPlanPreflightBlocker.RlvaRezRestricted ->
        stringResource(BuildStudioR.string.world_build_rez_studio_plan_blocker_rlva)

    StudioPlanPreflightBlocker.RlvaEditRestricted ->
        viewerStringResource("world_drop_err_rlva_edit", "Editing objects is restricted by RLVa.")

    StudioPlanPreflightBlocker.AnchorUnavailable ->
        stringResource(BuildStudioR.string.world_build_rez_studio_plan_blocker_no_anchor)

    StudioPlanPreflightBlocker.EmptyPlan ->
        stringResource(BuildStudioR.string.world_build_rez_studio_plan_blocker_empty)

    StudioPlanPreflightBlocker.ParcelUnavailable ->
        stringResource(BuildStudioR.string.world_build_rez_studio_plan_blocker_no_parcel)

    StudioPlanPreflightBlocker.ParcelCreateDenied ->
        stringResource(BuildStudioR.string.world_build_rez_studio_plan_blocker_create_denied)

    is StudioPlanPreflightBlocker.InsufficientPrimCapacity ->
        stringResource(
            BuildStudioR.string.world_build_rez_studio_plan_blocker_capacity,
            blocker.required,
            blocker.available,
        )

    is StudioPlanPreflightBlocker.LinksetLimitExceeded ->
        stringResource(
            BuildStudioR.string.world_build_rez_studio_plan_blocker_linkset_limit,
            blocker.primCount,
            blocker.maxPrims,
        )

    is StudioPlanPreflightBlocker.LinksetDistanceExceeded ->
        viewerStringResource(
            "world_build_rez_studio_plan_blocker_linkset_distance",
            "Linkset span (%1\$.1f m) exceeds the maximum allowed (%2\$.0f m).",
            blocker.maxDistanceMeters,
            blocker.maxAllowedMeters,
        )

    is StudioPlanPreflightBlocker.InPlaceUpdateApprovalRequired ->
        viewerPluralStringResource(
            "world_build_rez_studio_plan_blocker_in_place_update_approval",
            "Confirm updating %1\$d live in-world prim before continuing.",
            "Confirm updating %1\$d live in-world prims before continuing.",
            blocker.updateCount,
            blocker.updateCount,
        )

    is StudioPlanPreflightBlocker.UploadFeeQuoteRequired ->
        viewerPluralStringResource(
            "world_build_rez_studio_plan_blocker_upload_fee_quote",
            "Quote upload fees for %1\$d local asset before rezzing.",
            "Quote upload fees for %1\$d local assets before rezzing.",
            blocker.unquotedAssetCount,
            blocker.unquotedAssetCount,
        )

    is StudioPlanPreflightBlocker.UploadFeeApprovalRequired ->
        stringResource(
            BuildStudioR.string.world_build_rez_studio_plan_blocker_upload_fee_approval,
            blocker.quotedUploadFeeLinden,
        )
}

@Composable
private fun RezStudioPlanExternalImportSection(
    existingBuildName: String,
    bindToExistingEnabled: Boolean,
    onBindToExistingChange: (Boolean) -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_rez_studio_plan_section_external_import))
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rez_studio_plan_external_manifest_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(BuildStudioR.string.world_build_rez_studio_plan_external_import_isolated_notice),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("rez_studio_plan_external_manifest_notice"),
            )
            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_build_rez_studio_plan_bind_external_manifest_toggle),
                summary = stringResource(
                    BuildStudioR.string.world_build_rez_studio_plan_bind_external_manifest_toggle_summary,
                    existingBuildName,
                ),
                checked = bindToExistingEnabled,
                onCheckedChange = onBindToExistingChange,
                modifier = Modifier.testTag("rez_studio_plan_bind_external_manifest_toggle"),
            )
        }
    }
}

@Composable
private fun RezStudioPlanUpdateInPlaceSection(
    updateCount: Int,
    confirmed: Boolean,
    onConfirmedChange: (Boolean) -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_rez_studio_plan_section_update_in_place))
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rez_studio_plan_update_in_place_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = viewerPluralStringResource(
                    "world_build_rez_studio_plan_update_in_place_count",
                    "%1\$d live in-world prim will be updated in place.",
                    "%1\$d live in-world prims will be updated in place.",
                    updateCount,
                    updateCount,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurface,
                modifier = Modifier.testTag("rez_studio_plan_update_in_place_count"),
            )
            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_build_rez_studio_plan_confirm_update_in_place_toggle),
                summary = stringResource(BuildStudioR.string.world_build_rez_studio_plan_confirm_update_in_place_toggle_summary),
                checked = confirmed,
                onCheckedChange = onConfirmedChange,
                modifier = Modifier.testTag("rez_studio_plan_confirm_in_place_updates_toggle"),
            )
        }
    }
}

@Composable
private fun RezStudioPlanRemovedPrimsSection(
    removedCount: Int,
    deleteRemoteEnabled: Boolean,
    onDeleteRemoteEnabledChange: (Boolean) -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_rez_studio_plan_section_removed_prims))
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rez_studio_plan_removed_prims_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = viewerPluralStringResource(
                    "world_build_rez_studio_plan_removed_prims_count",
                    "%1\$d prim was removed from this plan since the last sync.",
                    "%1\$d prims were removed from this plan since the last sync.",
                    removedCount,
                    removedCount,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurface,
                modifier = Modifier.testTag("rez_studio_plan_removed_prims_count"),
            )
            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_build_rez_studio_plan_delete_remote_toggle),
                summary = stringResource(BuildStudioR.string.world_build_rez_studio_plan_delete_remote_toggle_summary),
                checked = deleteRemoteEnabled,
                onCheckedChange = onDeleteRemoteEnabledChange,
                modifier = Modifier.testTag("rez_studio_plan_delete_remote_toggle"),
            )
        }
    }
}

@Composable
private fun RezStudioPlanTexturesSection(
    referencedCount: Int,
    uploadEnabled: Boolean,
    onUploadEnabledChange: (Boolean) -> Unit,
    isQuoting: Boolean,
    quoteSummary: StudioPlanTextureQuoteSummary?,
    quoteError: String?,
    uploadFeeApproved: Boolean,
    onUploadFeeApprovedChange: (Boolean) -> Unit,
    canQuote: Boolean,
    onRequestQuote: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_rez_studio_plan_section_textures))
    ThemedCard(modifier = Modifier.fillMaxWidth()) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = viewerPluralStringResource(
                    "world_build_rez_studio_plan_local_texture_count",
                    "%1\$d local texture referenced",
                    "%1\$d local textures referenced",
                    referencedCount,
                    referencedCount,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurface,
            )
            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_build_rez_studio_plan_upload_toggle),
                summary = stringResource(BuildStudioR.string.world_build_rez_studio_plan_upload_toggle_summary),
                checked = uploadEnabled,
                onCheckedChange = onUploadEnabledChange,
                modifier = Modifier.testTag("rez_studio_plan_upload_textures_toggle"),
            )
            if (uploadEnabled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedButton(
                        onClick = onRequestQuote,
                        variant = ThemedButtonVariant.OUTLINED,
                        enabled = canQuote,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("rez_studio_plan_quote_button"),
                    ) {
                        Text(stringResource(BuildStudioR.string.world_build_rez_studio_plan_quote_button))
                    }
                    if (isQuoting) {
                        CrystalLoader(
                            modifier = Modifier.size(18.dp),
                            variant = CrystalLoaderVariant.Inline,
                        )
                        Text(
                            text = stringResource(BuildStudioR.string.world_build_rez_studio_plan_quoting),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                        )
                    } else if (quoteSummary != null) {
                        Text(
                            text = stringResource(
                                BuildStudioR.string.world_build_rez_studio_plan_quote_total,
                                quoteSummary.totalUploadPrice,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = contentCs.primary,
                            modifier = Modifier.testTag("rez_studio_plan_quote_total"),
                        )
                    }
                }
                if (
                    !isQuoting &&
                    quoteSummary != null &&
                    quoteSummary.missingPayloadIds.isEmpty() &&
                    quoteSummary.missingMaterialPayloadIds.isEmpty() &&
                    quoteSummary.totalUploadPrice > 0
                ) {
                    ThemedSwitchRow(
                        title = stringResource(
                            BuildStudioR.string.world_build_rez_studio_plan_approve_upload_fee_toggle,
                            quoteSummary.totalUploadPrice,
                        ),
                        summary = stringResource(
                            BuildStudioR.string.world_build_rez_studio_plan_approve_upload_fee_toggle_summary,
                            quoteSummary.totalUploadPrice,
                        ),
                        checked = uploadFeeApproved,
                        onCheckedChange = onUploadFeeApprovedChange,
                        modifier = Modifier.testTag("rez_studio_plan_approve_upload_fee_toggle"),
                    )
                }
            }
        }
    }
    if (quoteError != null) {
        ThemedInlineStatusBanner(
            message = quoteError,
            tone = StatusBadgeTone.WARNING,
            modifier = Modifier.testTag("rez_studio_plan_quote_error"),
        )
    }
}

@Composable
fun RezStudioPlanProgressSection(
    progress: StudioPlanRezProgress,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val look = LocalLinkpointLook.current
    val fraction = if (progress.totalSteps > 0) {
        (progress.currentStep.toFloat() / progress.totalSteps.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val phaseText = when (progress.phase) {
        StudioPlanRezPhase.PREFLIGHT ->
            stringResource(BuildStudioR.string.world_build_rez_studio_plan_section_preflight)

        StudioPlanRezPhase.UPLOADING_TEXTURES ->
            stringResource(
                BuildStudioR.string.world_build_rez_studio_plan_phase_uploading,
                (progress.uploadedTexturesCount + 1).coerceAtMost(progress.totalTexturesCount.coerceAtLeast(1)),
                progress.totalTexturesCount.coerceAtLeast(1),
                progress.activeLabel,
            )

        StudioPlanRezPhase.UPLOADING_MATERIALS ->
            stringResource(
                BuildStudioR.string.world_build_rez_studio_plan_phase_uploading_materials,
                (progress.uploadedMaterialsCount + 1).coerceAtMost(progress.totalMaterialsCount.coerceAtLeast(1)),
                progress.totalMaterialsCount.coerceAtLeast(1),
                progress.activeLabel,
            )

        StudioPlanRezPhase.REZZING_PRIMS ->
            stringResource(
                BuildStudioR.string.world_build_rez_studio_plan_phase_rezzing,
                (progress.rezzedPrimsCount + 1).coerceAtMost(progress.totalPrimsCount.coerceAtLeast(1)),
                progress.totalPrimsCount.coerceAtLeast(1),
                progress.activeLabel,
            )

        StudioPlanRezPhase.UPDATING_PRIMS ->
            stringResource(
                BuildStudioR.string.world_build_rez_studio_plan_phase_updating,
                (progress.updatedPrimsCount + 1).coerceAtMost(progress.totalPrimsCount.coerceAtLeast(1)),
                progress.totalPrimsCount.coerceAtLeast(1),
                progress.activeLabel,
            )

        StudioPlanRezPhase.LINKING ->
            stringResource(
                BuildStudioR.string.world_build_rez_studio_plan_phase_linking,
                progress.activeLabel,
            )
    }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rez_studio_plan_progress_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                CrystalLoader(
                    modifier = Modifier.size(20.dp),
                    variant = CrystalLoaderVariant.Inline,
                )
                Text(
                    text = phaseText,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = contentCs.onSurface,
                    modifier = Modifier.testTag("rez_studio_plan_phase_text"),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(look.tileShape)
                    .background(contentCs.surfaceVariant)
                    .testTag("rez_studio_plan_progress_bar")
                    .semantics(mergeDescendants = true) {
                        progressBarRangeInfo =
                            ProgressBarRangeInfo(current = fraction, range = 0f..1f)
                    },
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .height(8.dp)
                        .clip(look.tileShape)
                        .background(contentCs.primary),
                )
            }
            Text(
                text = stringResource(
                    BuildStudioR.string.world_build_rez_studio_plan_progress_step,
                    progress.currentStep.coerceAtLeast(1),
                    progress.totalSteps.coerceAtLeast(1),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("rez_studio_plan_progress_step_text"),
            )
        }
    }
}
