package app.linkpoint.viewer.ui

import android.net.Uri
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.OxpArchive
import app.linkpoint.core.scene.OxpCodecException
import app.linkpoint.core.scene.OxpParseFailure
import app.linkpoint.core.scene.StudioBuildConflictResolution
import app.linkpoint.core.scene.StudioBuildManifestProvenance
import app.linkpoint.core.scene.StudioPlanCodec
import app.linkpoint.core.scene.StudioPlanParseException
import app.linkpoint.core.scene.StudioPlanPreflightBlocker
import app.linkpoint.core.scene.StudioPlanRezCoordinator
import app.linkpoint.core.scene.StudioPlanRezOutcome
import app.linkpoint.core.scene.StudioPlanRezPhase
import app.linkpoint.core.scene.StudioPlanRezProgress
import app.linkpoint.core.scene.StudioPlanTextureQuoteSummary
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.host.ViewerResourceBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

internal fun blockedInPlaceUpdateCount(outcome: StudioPlanRezOutcome?): Int = (outcome as? StudioPlanRezOutcome.Blocked)
    ?.preflight
    ?.blockers
    ?.filterIsInstance<StudioPlanPreflightBlocker.InPlaceUpdateApprovalRequired>()
    ?.maxOfOrNull { it.updateCount }
    ?: 0

internal fun launchStudioPlanQuoteRequest(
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

internal class RezStudioPlanWizardState(initialProject: PrimforgeProject?) {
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
internal fun rememberRezStudioPlanFilePicker(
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
internal fun RezStudioPlanWizardEffects(
    coordinator: StudioPlanRezCoordinator,
    state: RezStudioPlanWizardState,
    effectiveProject: PrimforgeProject?,
    quoteRequestKey: StudioPlanQuoteRequestKey,
    trimMemoryEvent: StateFlow<ViewerHost.MemoryTrimEvent>?,
    resources: android.content.res.Resources,
    onStartQuoteRequest: (StudioPlanQuoteRequestKey) -> Unit,
) {
    DisposableEffect(coordinator) {
        onDispose {
            coordinator.clearTranscodedCache()
        }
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
            onStartQuoteRequest(quoteRequestKey)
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
}

internal fun launchStudioPlanRez(
    project: PrimforgeProject?,
    state: RezStudioPlanWizardState,
    coordinator: StudioPlanRezCoordinator,
    scope: kotlinx.coroutines.CoroutineScope,
    context: android.content.Context,
    resources: android.content.res.Resources,
    unpromotedUploadableAssetCount: Int,
    activeQuoteSummary: StudioPlanTextureQuoteSummary?,
    effectiveManifestProvenance: StudioBuildManifestProvenance,
    matchingExternalManifest: app.linkpoint.core.scene.StudioBuildSyncManifest?,
    conflictResolution: StudioBuildConflictResolution,
    onStatus: (String, Boolean) -> Unit,
) {
    if (project == null || state.isRunning || state.isLoadingFile || state.isQueueing) return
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

internal fun launchStudioPlanQueueOffline(
    project: PrimforgeProject?,
    callback: QueueOfflineStudioBuildCallback?,
    state: RezStudioPlanWizardState,
    scope: kotlinx.coroutines.CoroutineScope,
    context: android.content.Context,
    resources: android.content.res.Resources,
    outboxStore: OfflineOutboxStore?,
    resolvedTierDefaults: DeviceTierDefaults,
    activeQuoteSummary: StudioPlanTextureQuoteSummary?,
    effectiveManifestProvenance: StudioBuildManifestProvenance,
    verifiedManifest: app.linkpoint.core.scene.StudioBuildSyncManifest?,
    onStatus: (String, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    if (project == null || callback == null || state.isRunning || state.isLoadingFile || state.isQueueing) return
    val queuedUploadLocalTextures = state.uploadLocalTextures
    val queuedQuoteTotal = if (state.confirmUploadFee) activeQuoteSummary?.totalUploadPrice else null
    val queuedAllowInPlaceUpdates = state.confirmInPlaceUpdates
    val queuedConflictResolution = StudioBuildConflictResolution.PAUSE_ON_CONFLICT
    val queuedManifestProvenanceToken = resolveQueuedManifestProvenanceToken(
        effectiveManifestProvenance = effectiveManifestProvenance,
        verifiedManifest = verifiedManifest,
        outcome = state.outcome,
        projectId = project.manifest.projectId,
    )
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

internal fun resolveEffectiveStudioProject(
    state: RezStudioPlanWizardState,
    matchingExternalManifest: app.linkpoint.core.scene.StudioBuildSyncManifest?,
): PrimforgeProject? {
    val rawPicked = state.rawPickedProject
    return if (state.importedFromExternalPicker && rawPicked != null) {
        if (state.bindExternalToExistingManifest && matchingExternalManifest != null) {
            rawPicked
        } else {
            val isolatedId = state.isolatedPickedProjectId ?: java.util.UUID.randomUUID().toString()
            rawPicked.copy(manifest = rawPicked.manifest.copy(projectId = isolatedId))
        }
    } else {
        state.selectedProject
    }
}

internal fun resolveEffectiveManifestProvenance(
    state: RezStudioPlanWizardState,
    effectiveProject: PrimforgeProject?,
    matchingExternalManifest: app.linkpoint.core.scene.StudioBuildSyncManifest?,
    coordinator: StudioPlanRezCoordinator,
): StudioBuildManifestProvenance = if (state.importedFromExternalPicker) {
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
