package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.LocalTexturePngCodec
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.OxpArchive
import app.linkpoint.core.scene.StudioBuildConflictResolution
import app.linkpoint.core.scene.StudioBuildDeletionPolicy
import app.linkpoint.core.scene.StudioBuildSyncManifestStore
import app.linkpoint.core.scene.StudioPlan
import app.linkpoint.core.scene.StudioPlanPreflightResult
import app.linkpoint.core.scene.StudioPlanRezCoordinator
import app.linkpoint.core.scene.StudioPlanRezOutcome
import app.linkpoint.core.scene.StudioPlanRezSession
import app.linkpoint.core.scene.StudioPlanTextureQuoteSummary
import app.linkpoint.core.scene.ViewerSessionStudioPlanAdapter
import app.linkpoint.core.scene.canonicalRegionIdentity
import app.linkpoint.core.scene.planAssetUploads
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.viewer.LocalGridRuntime
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.LocalAdaptiveDialogSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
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
    onQueueOfflineBuild: QueueOfflineStudioBuildCallback? = null,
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
    onQueueOfflineBuild: QueueOfflineStudioBuildCallback? = null,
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
        resolveEffectiveStudioProject(
            state = state,
            matchingExternalManifest = matchingExternalManifest,
        )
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
        resolveEffectiveManifestProvenance(
            state = state,
            effectiveProject = effectiveProject,
            matchingExternalManifest = matchingExternalManifest,
            coordinator = coordinator,
        )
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

    RezStudioPlanWizardEffects(
        coordinator = coordinator,
        state = state,
        effectiveProject = effectiveProject,
        quoteRequestKey = quoteRequestKey,
        trimMemoryEvent = trimMemoryEvent,
        resources = resources,
        onStartQuoteRequest = startQuoteRequest,
    )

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
        launchStudioPlanRez(
            project = effectiveProject,
            state = state,
            coordinator = coordinator,
            scope = scope,
            context = context,
            resources = resources,
            unpromotedUploadableAssetCount = unpromotedUploadableAssetCount,
            activeQuoteSummary = activeQuoteSummary,
            effectiveManifestProvenance = effectiveManifestProvenance,
            matchingExternalManifest = matchingExternalManifest,
            conflictResolution = conflictResolution,
            onStatus = onStatus,
        )
    }

    val queueOffline: () -> Unit = {
        launchStudioPlanQueueOffline(
            project = effectiveProject,
            callback = onQueueOfflineBuild,
            state = state,
            scope = scope,
            context = context,
            resources = resources,
            outboxStore = outboxStore,
            resolvedTierDefaults = resolvedTierDefaults,
            activeQuoteSummary = activeQuoteSummary,
            effectiveManifestProvenance = effectiveManifestProvenance,
            verifiedManifest = verifiedManifest,
            onStatus = onStatus,
            onDismiss = onDismiss,
        )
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
