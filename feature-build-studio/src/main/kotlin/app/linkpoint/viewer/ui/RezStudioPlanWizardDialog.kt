package app.linkpoint.viewer.ui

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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import app.linkpoint.core.scene.OxpArchiveCodec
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
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.LocaleFormatters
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID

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
    onQueueOfflineBuild: ((project: PrimforgeProject, writeArchive: (FileOutputStream) -> Unit, uploadBundledAssets: Boolean, approvedUploadFeeLinden: Int?) -> OfflineOutboxResult<OfflineOutboxItem>)? = null,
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
    onQueueOfflineBuild: ((project: PrimforgeProject, writeArchive: (FileOutputStream) -> Unit, uploadBundledAssets: Boolean, approvedUploadFeeLinden: Int?) -> OfflineOutboxResult<OfflineOutboxItem>)? = null,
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
    val pfsReadLimits = resolvedTierDefaults.pfsReadLimits
    val oxpReadLimits = resolvedTierDefaults.oxpReadLimits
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

    val resolvedInitialProject = remember(initialProject, initialPlan) {
        initialProject ?: initialPlan?.toPrimforgeProject()
    }
    var selectedProject by remember(resolvedInitialProject) { mutableStateOf(resolvedInitialProject) }
    var importedFromExternalPicker by remember(resolvedInitialProject) { mutableStateOf(false) }
    var rawPickedProject by remember(resolvedInitialProject) { mutableStateOf<PrimforgeProject?>(null) }
    var isolatedPickedProjectId by remember(resolvedInitialProject) { mutableStateOf<String?>(null) }
    var bindExternalToExistingManifest by remember(resolvedInitialProject) { mutableStateOf(false) }
    var confirmInPlaceUpdates by remember(resolvedInitialProject) { mutableStateOf(false) }
    val fileReadMutex = remember { Mutex() }
    var fileLoadJob by remember { mutableStateOf<Job?>(null) }
    var activeFileLoadToken by remember { mutableLongStateOf(0L) }
    var isLoadingFile by remember { mutableStateOf(false) }
    val targetParcelBudget = remember(initialTargetParcelBudget) { initialTargetParcelBudget?.takeIf { it > 0 } }
    var loadError by remember { mutableStateOf<String?>(null) }
    var trimmedNotice by remember { mutableStateOf<String?>(null) }
    var uploadLocalTextures by remember { mutableStateOf(true) }
    var deleteRemovedPrims by remember { mutableStateOf(false) }
    var quoteJob by remember { mutableStateOf<Job?>(null) }
    var activeQuoteRequestToken by remember { mutableLongStateOf(0L) }
    var isQuoting by remember { mutableStateOf(false) }
    var quoteSummary by remember { mutableStateOf<StudioPlanTextureQuoteSummary?>(null) }
    var quoteSummaryKey by remember(resolvedInitialProject) { mutableStateOf<StudioPlanQuoteRequestKey?>(null) }
    var quoteError by remember { mutableStateOf<String?>(null) }
    var confirmUploadFee by remember(resolvedInitialProject) { mutableStateOf(false) }

    var activeJob by remember { mutableStateOf<Job?>(null) }
    var isRunning by remember { mutableStateOf(false) }
    var isQueueing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<StudioPlanRezProgress?>(null) }
    var outcome by remember { mutableStateOf<StudioPlanRezOutcome?>(null) }

    val matchingExternalManifest = remember(
        rawPickedProject,
        importedFromExternalPicker,
        region,
        manifestStore,
        accountScope,
    ) {
        if (importedFromExternalPicker) {
            rawPickedProject?.let { coordinator.findMatchingManifest(it) }
        } else {
            null
        }
    }

    val effectiveProject = remember(
        selectedProject,
        importedFromExternalPicker,
        rawPickedProject,
        isolatedPickedProjectId,
        bindExternalToExistingManifest,
        matchingExternalManifest,
    ) {
        if (importedFromExternalPicker && rawPickedProject != null) {
            if (bindExternalToExistingManifest && matchingExternalManifest != null) {
                rawPickedProject
            } else {
                val isolatedId = isolatedPickedProjectId ?: UUID.randomUUID().toString()
                rawPickedProject!!.copy(manifest = rawPickedProject!!.manifest.copy(projectId = isolatedId))
            }
        } else {
            selectedProject
        }
    }

    val effectiveManifestProvenance = remember(
        effectiveProject,
        importedFromExternalPicker,
        bindExternalToExistingManifest,
        matchingExternalManifest,
        region,
        manifestStore,
        accountScope,
    ) {
        if (importedFromExternalPicker) {
            if (bindExternalToExistingManifest && matchingExternalManifest != null) {
                StudioBuildManifestProvenance.UserConfirmedBinding
            } else {
                StudioBuildManifestProvenance.UntrustedExternal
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
    ) {
        effectiveProject?.let { project ->
            coordinator.loadManifest(project, provenance = effectiveManifestProvenance)
        }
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
    ) {
        effectiveProject?.let { project ->
            if (verifiedManifest != null) {
                coordinator.planReconciliation(
                    project = project,
                    manifest = verifiedManifest,
                    provenance = effectiveManifestProvenance,
                )
            } else {
                null
            }
        }
    }

    val hasModifyMaterialParamsCapability = remember(capabilities) {
        rezSession.hasModifyMaterialParamsCapability
    }
    val hasRenderMaterialsCapability = remember(capabilities) {
        rezSession.hasRenderMaterialsCapability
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
        uploadLocalTextures,
        hasModifyMaterialParamsCapability,
        hasRenderMaterialsCapability,
        connectionState,
        unpromotedUploadableAssetCount,
    ) {
        StudioPlanQuoteRequestKey(
            project = effectiveProject,
            provenance = effectiveManifestProvenance,
            regionIdentity = canonicalRegionIdentity(region),
            uploadLocalTextures = uploadLocalTextures,
            hasModifyMaterialParamsCapability = hasModifyMaterialParamsCapability,
            hasRenderMaterialsCapability = hasRenderMaterialsCapability,
            connectionState = connectionState,
            unpromotedAssetCount = unpromotedUploadableAssetCount,
        )
    }
    val activeQuoteSummary = quoteSummary?.takeIf { quoteSummaryKey == quoteRequestKey }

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
        sceneRevision,
        rlvaAllowsRez,
        rezSession.rlvaAllowsRez,
        rezSession.rlvaAllowsEdit,
        targetParcelBudget,
    ) {
        effectiveProject?.let { project ->
            coordinator.evaluatePreflight(
                project = project,
                manifest = verifiedManifest,
                provenance = effectiveManifestProvenance,
                targetParcelBudget = targetParcelBudget,
                rlvaAllowsRez = rlvaAllowsRez && rezSession.rlvaAllowsRez,
                rlvaAllowsEdit = rezSession.rlvaAllowsEdit,
            )
        }
    }

    fun cancelQuoteJob() {
        quoteJob?.cancel()
        quoteJob = null
        activeQuoteRequestToken++
        isQuoting = false
    }

    fun startQuoteRequest(key: StudioPlanQuoteRequestKey) {
        val project = key.project ?: return
        if (isLoadingFile || isQueueing || isRunning) return
        quoteJob?.cancel()
        val requestToken = ++activeQuoteRequestToken
        isQuoting = true
        quoteError = null
        confirmUploadFee = false
        quoteJob = scope.launch {
            try {
                val fresh = coordinator.quoteAssetUploads(
                    project = project,
                    provenance = key.provenance,
                )
                if (activeQuoteRequestToken != requestToken || quoteRequestKey != key) {
                    return@launch
                }
                quoteSummary = fresh
                quoteSummaryKey = key
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (activeQuoteRequestToken != requestToken || quoteRequestKey != key) {
                    return@launch
                }
                quoteSummary = null
                quoteSummaryKey = null
                quoteError = resources.getString(
                    ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_quote_error", "Could not quote upload fees: %1\$s"),
                    e.toUserFacingError(context = context, logTag = "RezStudioPlanWizard"),
                )
            } finally {
                if (activeQuoteRequestToken == requestToken) {
                    quoteJob = null
                    isQuoting = false
                }
            }
        }
    }

    LaunchedEffect(effectiveProject) {
        deleteRemovedPrims = false
        confirmInPlaceUpdates = false
        if (!isRunning) {
            coordinator.clearTranscodedCache()
        }
    }

    LaunchedEffect(quoteRequestKey) {
        cancelQuoteJob()
        quoteSummary = null
        quoteSummaryKey = null
        quoteError = null
        confirmUploadFee = false
        if (
            quoteRequestKey.project != null &&
            quoteRequestKey.uploadLocalTextures &&
            quoteRequestKey.unpromotedAssetCount > 0 &&
            quoteRequestKey.connectionState == ConnectionState.CONNECTED &&
            !isRunning &&
            !isLoadingFile &&
            !isQueueing
        ) {
            startQuoteRequest(quoteRequestKey)
        }
    }

    fun clearSelectedProjectState() {
        selectedProject = null
        rawPickedProject = null
        isolatedPickedProjectId = null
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

    LaunchedEffect(trimMemoryEvent) {
        trimMemoryEvent?.drop(1)?.collect { event ->
            if (event.tier.isAggressive && !isRunning && !isQueueing) {
                val hadPendingFileLoad = isLoadingFile
                cancelFileLoad()
                cancelQuoteJob()
                coordinator.clearTranscodedCache()
                quoteSummary = null
                quoteSummaryKey = null
                quoteError = null
                confirmUploadFee = false
                // Only SAF-loaded documents are reloadable. A caller-supplied plan/project
                // may have no backing file and is still retained by its caller/remember key.
                if (importedFromExternalPicker || (hadPendingFileLoad && effectiveProject == null)) {
                    clearSelectedProjectState()
                    outcome = null
                    trimmedNotice = resources.getString(ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_memory_trimmed_notice", "Loaded studio plan was cleared to free memory. Select the .pfs file again to continue."))
                }
            }
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null || isRunning || isQueueing) return@rememberLauncherForActivityResult
        cancelFileLoad()
        cancelQuoteJob()
        coordinator.clearTranscodedCache()
        quoteSummary = null
        quoteSummaryKey = null
        quoteError = null
        confirmUploadFee = false
        val requestToken = activeFileLoadToken
        isLoadingFile = true
        loadError = null
        trimmedNotice = null
        outcome = null
        fileLoadJob = scope.launch {
            try {
                val oxpMaxBytes = oxpReadLimits.maxTotalUncompressedBytes
                val metadata = withContext(Dispatchers.IO) {
                    querySafDocumentMetadata(context, uri)
                }
                if (activeFileLoadToken != requestToken) return@launch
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
                    clearSelectedProjectState()
                    val maxMb = (maxReadBytes / (1024L * 1024L)).coerceAtLeast(1L)
                    loadError = resources.getString(
                        ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_load_error", "Could not read .pfs plan: %1\$s"),
                        resources.getString(ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_error_too_large", "Studio plan file exceeds the %1\$d MB limit."), maxMb),
                    )
                    return@launch
                }

                val streamResult = withContext(Dispatchers.IO) {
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
                            val routeToOxp = isZip && onOpenOxpArchive != null && when {
                                isExplicitOxp -> true
                                isExplicitPfs -> false
                                else -> !looksLikePfsZipStream(buffered)
                            }
                            if (isZip && onOpenOxpArchive != null && !isExplicitOxp && !isExplicitPfs) {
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
                if (activeFileLoadToken != requestToken) return@launch

                when (streamResult) {
                    null -> {
                        clearSelectedProjectState()
                        loadError = resources.getString(
                            ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_load_error", "Could not read .pfs plan: %1\$s"),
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
                        rawPickedProject = streamResult.project
                        isolatedPickedProjectId = isolatedId
                        importedFromExternalPicker = true
                        bindExternalToExistingManifest = false
                        confirmInPlaceUpdates = false
                        selectedProject = streamResult.project.copy(
                            manifest = streamResult.project.manifest.copy(projectId = isolatedId),
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: OxpCodecException) {
                if (activeFileLoadToken != requestToken) return@launch
                clearSelectedProjectState()
                val detail = when (val f = e.failure) {
                    is OxpParseFailure.TotalSizeLimitExceeded -> {
                        val maxMb = (f.maxTotalBytes / (1024L * 1024L)).coerceAtLeast(1L)
                        resources.getString(ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_error_too_large", "Studio plan file exceeds the %1\$d MB limit."), maxMb)
                    }

                    else -> e.formatLocalized(context)
                }
                loadError = resources.getString(
                    ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_load_error", "Could not read .pfs plan: %1\$s"),
                    detail,
                )
            } catch (e: FileNotFoundException) {
                if (activeFileLoadToken != requestToken) return@launch
                clearSelectedProjectState()
                loadError = resources.getString(
                    ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_load_error", "Could not read .pfs plan: %1\$s"),
                    resources.getString(ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_error_open_file", "Unable to open the selected file.")),
                )
            } catch (e: SecurityException) {
                if (activeFileLoadToken != requestToken) return@launch
                clearSelectedProjectState()
                loadError = resources.getString(
                    ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_load_error", "Could not read .pfs plan: %1\$s"),
                    resources.getString(ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_error_open_file", "Unable to open the selected file.")),
                )
            } catch (e: IOException) {
                if (activeFileLoadToken != requestToken) return@launch
                clearSelectedProjectState()
                val detail = e.toUserFacingError(context = context, logTag = "RezStudioPlanWizard")
                loadError = resources.getString(
                    ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_load_error", "Could not read .pfs plan: %1\$s"),
                    detail,
                )
            } catch (e: Exception) {
                if (activeFileLoadToken != requestToken) return@launch
                clearSelectedProjectState()
                val detail = when (e) {
                    is StudioPlanParseException -> e.formatLocalized(context)
                    else -> e.toUserFacingError(context = context, logTag = "RezStudioPlanWizard")
                }
                loadError = resources.getString(
                    ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_load_error", "Could not read .pfs plan: %1\$s"),
                    detail,
                )
            } finally {
                if (activeFileLoadToken == requestToken) {
                    fileLoadJob = null
                    isLoadingFile = false
                }
            }
        }
    }

    val cancelActiveRez: () -> Unit = {
        activeJob?.cancel()
    }

    val startRez: (StudioBuildConflictResolution) -> Unit = { conflictResolution ->
        val project = effectiveProject
        if (project != null && !isRunning && !isLoadingFile && !isQueueing) {
            isRunning = true
            trimmedNotice = null
            outcome = null
            val projectTitle = project.manifest.projectName.ifBlank { project.regionName }
            progress = StudioPlanRezProgress(
                phase = StudioPlanRezPhase.PREFLIGHT,
                currentStep = 0,
                totalSteps = project.prims.size.coerceAtLeast(1),
                rezzedPrimsCount = 0,
                totalPrimsCount = project.prims.size,
                activeLabel = projectTitle,
            )
            activeJob = scope.launch {
                try {
                    val deletionPolicy = if (deleteRemovedPrims) {
                        StudioBuildDeletionPolicy.DELETE_REMOTE
                    } else {
                        StudioBuildDeletionPolicy.UNTRACK_ONLY
                    }
                    val approvedQuote = activeQuoteSummary
                    val approvedFeeCap = if (uploadLocalTextures && unpromotedUploadableAssetCount > 0) {
                        approvedQuote
                            ?.takeIf { it.totalUploadPrice <= 0 || confirmUploadFee }
                            ?.totalUploadPrice
                    } else {
                        null
                    }
                    val result = coordinator.rezOrReconcileProject(
                        project = project,
                        uploadBundledAssets = uploadLocalTextures,
                        prequotedTextureUploads = approvedQuote?.quotesByLocalId.orEmpty(),
                        prequotedMaterialUploads = approvedQuote?.materialQuotesByLocalId.orEmpty(),
                        approvedUploadFeeLinden = approvedFeeCap,
                        conflictResolution = conflictResolution,
                        deletionPolicy = deletionPolicy,
                        manifestProvenance = effectiveManifestProvenance,
                        approveInPlaceUpdates = confirmInPlaceUpdates || conflictResolution == StudioBuildConflictResolution.OVERWRITE_REMOTE,
                        onProgress = { snapshot -> progress = snapshot },
                    )
                    outcome = result
                    if (result is StudioPlanRezOutcome.Completed) {
                        val summaryMsg = if (result.updatedCount > 0 || result.skippedCount > 0) {
                            val totalSynced = result.rezzedCount + result.updatedCount + result.skippedCount
                            resources.getQuantityString(
                                ViewerResourceBridge.pluralResByName("world_build_rez_studio_plan_reconciled_summary", "Synced %1\$d prim (%2\$d updated, %3\$d skipped).", "Synced %1\$d prims (%2\$d updated, %3\$d skipped)."),
                                totalSynced,
                                totalSynced,
                                result.updatedCount,
                                result.skippedCount,
                            )
                        } else if (result.linked) {
                            resources.getQuantityString(
                                ViewerResourceBridge.pluralResByName("world_build_rez_studio_plan_completed_linked", "Rezzed and linked %1\$d prim.", "Rezzed and linked %1\$d prims."),
                                result.rezzedCount,
                                result.rezzedCount,
                            )
                        } else {
                            resources.getQuantityString(
                                ViewerResourceBridge.pluralResByName("world_build_rez_studio_plan_completed_unlinked", "Rezzed %1\$d prim.", "Rezzed %1\$d prims."),
                                result.rezzedCount,
                                result.rezzedCount,
                            )
                        }
                        val removalSuffix = buildString {
                            if (result.deletedCount > 0) {
                                append(' ')
                                append(
                                    resources.getQuantityString(
                                        ViewerResourceBridge.pluralResByName("world_build_rez_studio_plan_completed_deleted", "Deleted %1\$d removed prim in-world.", "Deleted %1\$d removed prims in-world."),
                                        result.deletedCount,
                                        result.deletedCount,
                                    ),
                                )
                            }
                            if (result.untrackedCount > 0) {
                                append(' ')
                                append(
                                    resources.getQuantityString(
                                        ViewerResourceBridge.pluralResByName("world_build_rez_studio_plan_completed_untracked", "Untracked %1\$d removed prim from the sync manifest.", "Untracked %1\$d removed prims from the sync manifest."),
                                        result.untrackedCount,
                                        result.untrackedCount,
                                    ),
                                )
                            }
                        }
                        val warningSuffix = if (result.hasMaterialOrMediaWarnings) {
                            buildString {
                                if (result.failedMaterialPrimCount > 0) {
                                    append(' ')
                                    append(
                                        resources.getQuantityString(
                                            ViewerResourceBridge.pluralResByName("world_build_rez_studio_plan_warning_failed_materials", "Material updates failed on %1\$d prim.", "Material updates failed on %1\$d prims."),
                                            result.failedMaterialPrimCount,
                                            result.failedMaterialPrimCount,
                                        ),
                                    )
                                }
                                if (result.failedMediaPrimCount > 0) {
                                    append(' ')
                                    append(
                                        resources.getQuantityString(
                                            ViewerResourceBridge.pluralResByName("world_build_rez_studio_plan_warning_failed_media", "Media updates failed on %1\$d prim.", "Media updates failed on %1\$d prims."),
                                            result.failedMediaPrimCount,
                                            result.failedMediaPrimCount,
                                        ),
                                    )
                                }
                                append(' ')
                                append(
                                    resources.getString(
                                        ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_warning_retry_reconcile", "Run reconcile again to retry unfinished updates."),
                                    ),
                                )
                            }
                        } else {
                            ""
                        }
                        onStatus(summaryMsg + removalSuffix + warningSuffix, false)
                    }
                } finally {
                    progress = null
                    activeJob = null
                    isRunning = false
                }
            }
        }
    }

    val queueOffline: () -> Unit = {
        val project = effectiveProject
        val callback = onQueueOfflineBuild
        if (project != null && callback != null && !isRunning && !isLoadingFile && !isQueueing) {
            val queuedUploadLocalTextures = uploadLocalTextures
            val queuedQuoteTotal = if (confirmUploadFee) activeQuoteSummary?.totalUploadPrice else null
            isQueueing = true
            scope.launch {
                try {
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
                                resources.getString(ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_queue_stage_failed", "Could not stage this studio build for offline sync."))
                        }
                        onStatus(errMsg, true)
                        return@launch
                    } catch (_: Exception) {
                        onStatus(
                            resources.getString(ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_queue_stage_failed", "Could not stage this studio build for offline sync.")),
                            true,
                        )
                        return@launch
                    }
                    when (enqueueResult) {
                        is OfflineOutboxResult.Ok -> {
                            val label = project.manifest.projectName.ifBlank { project.regionName }
                            onStatus(
                                resources.getString(ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_queued_offline_status", "Queued \"%1\$s\" in Offline Outbox for sync on reconnect."), label),
                                false,
                            )
                            onDismiss()
                        }

                        is OfflineOutboxResult.Error -> {
                            onStatus(
                                formatOfflineOutboxError(
                                    context = context,
                                    code = enqueueResult.code,
                                    detail = enqueueResult.detail,
                                ),
                                true,
                            )
                        }
                    }
                } finally {
                    isQueueing = false
                }
            }
        }
    }

    ThemedDialog(
        title = viewerStringResource("world_build_rez_studio_plan_title", "Rez Studio Plan Here"),
        subtitle = viewerStringResource("world_build_rez_studio_plan_subtitle", "Stream a local .pfs plan directly to this parcel"),
        onDismissRequest = {
            if (!isRunning && !isQueueing) {
                cancelFileLoad()
                onDismiss()
            }
        },
        canDismiss = !isRunning && !isQueueing,
        showCloseButton = !isRunning && !isQueueing,
        closeTestTag = "rez_studio_plan_close_icon",
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
        modifier = Modifier.testTag("rez_studio_plan_wizard_dialog"),
        dismissButton = {
            if (isRunning) {
                ThemedButton(
                    onClick = cancelActiveRez,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("rez_studio_plan_cancel_button"),
                ) {
                    Text(viewerStringResource("world_build_rez_studio_plan_cancel_button", "Cancel"))
                }
            } else {
                ThemedButton(
                    onClick = {
                        cancelFileLoad()
                        onDismiss()
                    },
                    enabled = !isQueueing,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("rez_studio_plan_dismiss_button"),
                ) {
                    Text(viewerStringResource("world_build_rez_studio_plan_close_button", "Close"))
                }
            }
        },
        confirmButton = if (!isRunning && outcome == null) {
            if (connectionState != ConnectionState.CONNECTED && onQueueOfflineBuild != null && effectiveProject != null) {
                {
                    ThemedButton(
                        onClick = queueOffline,
                        variant = ThemedButtonVariant.PRIMARY,
                        enabled = effectiveProject.prims.isNotEmpty() && !isLoadingFile && !isQueueing,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("rez_studio_plan_queue_offline_button"),
                    ) {
                        Text(viewerStringResource("world_build_rez_studio_plan_queue_offline_button", "Queue for Sync"))
                    }
                }
            } else {
                val updateInPlaceCount = reconcilePreview?.updateCount ?: 0
                val inPlaceUpdatesApproved = updateInPlaceCount == 0 || confirmInPlaceUpdates
                val uploadFeeReady = if (!uploadLocalTextures || unpromotedUploadableAssetCount == 0) {
                    true
                } else {
                    activeQuoteSummary != null &&
                        activeQuoteSummary.missingPayloadIds.isEmpty() &&
                        activeQuoteSummary.missingMaterialPayloadIds.isEmpty() &&
                        (activeQuoteSummary.totalUploadPrice <= 0 || confirmUploadFee)
                }
                {
                    ThemedButton(
                        onClick = { startRez(StudioBuildConflictResolution.PAUSE_ON_CONFLICT) },
                        variant = ThemedButtonVariant.PRIMARY,
                        enabled = effectiveProject != null &&
                            preflight?.canRez == true &&
                            inPlaceUpdatesApproved &&
                            uploadFeeReady &&
                            !isQuoting &&
                            !isLoadingFile &&
                            !isQueueing,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("rez_studio_plan_rez_button"),
                    ) {
                        Text(viewerStringResource("world_build_rez_studio_plan_rez_button", "Rez Plan"))
                    }
                }
            }
        } else {
            null
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
        ) {
            if (!isRunning && !isQueueing) {
                RezStudioPlanPickerSection(
                    project = effectiveProject,
                    loadError = loadError,
                    trimmedNotice = trimmedNotice,
                    onPickPlan = {
                        val _ = filePicker.safeLaunch(arrayOf("*/*")) {
                            loadError = resources.getString(ViewerResourceBridge.stringResByName("picker_file_unavailable", "No file picker app is available on this device."))
                        }
                    },
                )
            }

            if (isRunning && progress != null) {
                RezStudioPlanProgressSection(progress = progress!!)
            } else if (outcome != null) {
                RezStudioPlanOutcomeSection(
                    outcome = outcome!!,
                    onResolveConflict = { resolution -> startRez(resolution) },
                )
            } else if (effectiveProject != null && preflight != null) {
                if (importedFromExternalPicker && matchingExternalManifest != null) {
                    ThemedHorizontalDivider()
                    RezStudioPlanExternalImportSection(
                        existingBuildName = matchingExternalManifest.projectName.ifBlank { matchingExternalManifest.projectId },
                        bindToExistingEnabled = bindExternalToExistingManifest,
                        onBindToExistingChange = { enabled ->
                            bindExternalToExistingManifest = enabled
                            confirmInPlaceUpdates = false
                        },
                    )
                }

                ThemedHorizontalDivider()
                RezStudioPlanPreflightSection(preflight = preflight)

                val updateInPlaceCount = reconcilePreview?.updateCount ?: 0
                if (updateInPlaceCount > 0) {
                    ThemedHorizontalDivider()
                    RezStudioPlanUpdateInPlaceSection(
                        updateCount = updateInPlaceCount,
                        confirmed = confirmInPlaceUpdates,
                        onConfirmedChange = { confirmInPlaceUpdates = it },
                    )
                }

                val removedCount = reconcilePreview?.removedCount ?: 0
                if (removedCount > 0) {
                    ThemedHorizontalDivider()
                    RezStudioPlanRemovedPrimsSection(
                        removedCount = removedCount,
                        deleteRemoteEnabled = deleteRemovedPrims,
                        onDeleteRemoteEnabledChange = { deleteRemovedPrims = it },
                    )
                }

                if (unpromotedUploadableAssetCount > 0) {
                    ThemedHorizontalDivider()
                    RezStudioPlanTexturesSection(
                        referencedCount = unpromotedUploadableAssetCount,
                        uploadEnabled = uploadLocalTextures,
                        onUploadEnabledChange = { uploadLocalTextures = it },
                        isQuoting = isQuoting,
                        quoteSummary = activeQuoteSummary,
                        quoteError = quoteError,
                        uploadFeeApproved = confirmUploadFee,
                        onUploadFeeApprovedChange = { confirmUploadFee = it },
                        canQuote = connectionState == ConnectionState.CONNECTED && !isQuoting && !isLoadingFile && !isQueueing,
                        onRequestQuote = { startQuoteRequest(quoteRequestKey) },
                    )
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
    val cs = MaterialTheme.colorScheme
    ThemedSectionTitle(viewerStringResource("world_build_rez_studio_plan_section_plan", "Selected Plan"))
    ThemedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            if (project == null) {
                Text(
                    text = viewerStringResource("world_build_rez_studio_plan_empty_hint", "Select a saved PrimForge Studio (.pfs) file to inspect parcel eligibility and upload fees before rezzing."),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                )
            } else {
                Text(
                    text = project.manifest.projectName.ifBlank { project.regionName },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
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
                    color = cs.onSurfaceVariant,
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
                        color = cs.onSurfaceVariant,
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
                            ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_pick_file", "Choose .pfs Plan")
                        } else {
                            ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_change_file", "Change Plan")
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
) {
    val density = LocalLinkpointLook.current.densityTokens
    val cs = MaterialTheme.colorScheme
    ThemedSectionTitle(viewerStringResource("world_build_rez_studio_plan_section_preflight", "Parcel Preflight"))
    ThemedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            val parcelDisplay = preflight.parcelName ?: viewerStringResource("world_build_rez_studio_plan_unknown_value", "—")
            Text(
                text = viewerStringResource("world_build_rez_studio_plan_parcel_label", "Parcel: %1\$s", parcelDisplay),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                modifier = Modifier.testTag("rez_studio_plan_parcel_name"),
            )
            Text(
                text = stringResource(
                    if (preflight.canCreateObjects) {
                        ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_permission_allowed", "Object creation: Allowed")
                    } else {
                        ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_permission_denied", "Object creation: Denied")
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = if (preflight.canCreateObjects) cs.primary else cs.error,
                modifier = Modifier.testTag("rez_studio_plan_permission_status"),
            )
            Text(
                text = if (preflight.remainingPrims != null) {
                    viewerStringResource(
                        "world_build_rez_studio_plan_capacity_label",
                        "Prim capacity: %1\$d required / %2\$d remaining",
                        preflight.requiredPrims,
                        preflight.remainingPrims!!,
                    )
                } else {
                    viewerStringResource(
                        "world_build_rez_studio_plan_capacity_unknown",
                        "Prim capacity: %1\$d required / — remaining",
                        preflight.requiredPrims,
                    )
                },
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("rez_studio_plan_capacity_status"),
            )
            Text(
                text = viewerStringResource(
                    "world_build_rez_studio_plan_advisory_li_label",
                    "Advisory est. Land Impact: ~%1\$d LI",
                    preflight.advisoryLandImpact.landImpact,
                ),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (preflight.hasAdvisoryLandImpactWarning) cs.error else cs.onSurface,
                modifier = Modifier.testTag("rez_studio_plan_advisory_li"),
            )
            Text(
                text = viewerStringResource(
                    "world_build_rez_studio_plan_advisory_weights_label",
                    "Advisory weights — Download: %1\$s · Physics: %2\$s · Server: %3\$s",
                    LocaleFormatters.formatDecimal(preflight.advisoryLandImpact.downloadWeight, decimals = 1),
                    LocaleFormatters.formatDecimal(preflight.advisoryLandImpact.physicsWeight, decimals = 1),
                    LocaleFormatters.formatDecimal(preflight.advisoryLandImpact.serverWeight, decimals = 1),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("rez_studio_plan_advisory_weights"),
            )
            preflight.offlineBudgetEvaluation?.let { budget ->
                Text(
                    text = viewerStringResource(
                        "world_build_rez_studio_plan_budget_label",
                        "Target budget: %1\$d LI (remaining: %2\$d LI)",
                        budget.targetBudget,
                        budget.remainingBudget,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (budget.isOverBudget) cs.error else cs.onSurfaceVariant,
                    modifier = Modifier.testTag("rez_studio_plan_budget_status"),
                )
            }
            Text(
                text = viewerStringResource("world_build_rez_studio_plan_advisory_li_note", "Advisory estimate only; simulator GetObjectCost is authoritative when connected."),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("rez_studio_plan_advisory_li_note"),
            )
        }
    }
    if (preflight.exceedsConnectedRemainingCapacity) {
        ThemedInlineStatusBanner(
            message = viewerStringResource(
                "world_build_rez_studio_plan_connected_li_warning",
                "Advisory estimate (~%1\$d LI) exceeds remaining parcel capacity (%2\$d). Verify authoritative GetObjectCost after rezzing.",
                preflight.advisoryLandImpact.landImpact,
                preflight.remainingPrims!!,
            ),
            tone = StatusBadgeTone.WARNING,
            modifier = Modifier.testTag("rez_studio_plan_advisory_li_warning"),
        )
    } else if (preflight.offlineBudgetEvaluation?.isOverBudget == true) {
        val budget = preflight.offlineBudgetEvaluation!!
        ThemedInlineStatusBanner(
            message = viewerStringResource(
                "world_build_rez_studio_plan_budget_over_warning",
                "Advisory estimate (~%1\$d LI) exceeds target budget (%2\$d LI) by %3\$d LI.",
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
private fun preflightBlockerMessage(blocker: StudioPlanPreflightBlocker): String = when (blocker) {
    StudioPlanPreflightBlocker.NotConnected ->
        viewerStringResource("world_build_rez_studio_plan_blocker_disconnected", "Reconnect to a region before rezzing a studio plan.")

    StudioPlanPreflightBlocker.RlvaRezRestricted ->
        viewerStringResource("world_build_rez_studio_plan_blocker_rlva", "Rezzing objects is currently restricted by RLVa.")

    StudioPlanPreflightBlocker.RlvaEditRestricted ->
        viewerStringResource("world_drop_err_rlva_edit", "Editing objects is restricted by RLVa.")

    StudioPlanPreflightBlocker.AnchorUnavailable ->
        viewerStringResource("world_build_rez_studio_plan_blocker_no_anchor", "Waiting for your position in the region before rezzing.")

    StudioPlanPreflightBlocker.EmptyPlan ->
        viewerStringResource("world_build_rez_studio_plan_blocker_empty", "This studio plan contains no prims to rez.")

    StudioPlanPreflightBlocker.ParcelUnavailable ->
        viewerStringResource("world_build_rez_studio_plan_blocker_no_parcel", "Waiting for active parcel details from the simulator.")

    StudioPlanPreflightBlocker.ParcelCreateDenied ->
        viewerStringResource("world_build_rez_studio_plan_blocker_create_denied", "This parcel does not allow you to create objects here.")

    is StudioPlanPreflightBlocker.InsufficientPrimCapacity ->
        viewerStringResource(
            "world_build_rez_studio_plan_blocker_capacity",
            "Not enough prim capacity: plan needs %1\$d, parcel has %2\$d remaining.",
            blocker.required,
            blocker.available,
        )

    is StudioPlanPreflightBlocker.LinksetLimitExceeded ->
        viewerStringResource(
            "world_build_rez_studio_plan_blocker_linkset_limit",
            "Linkset prim count (%1\$d) exceeds the maximum allowed (%2\$d).",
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
        viewerStringResource(
            "world_build_rez_studio_plan_blocker_upload_fee_approval",
            "Approve the L\$%1\$d upload fee before rezzing.",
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
    val cs = MaterialTheme.colorScheme
    ThemedSectionTitle(viewerStringResource("world_build_rez_studio_plan_section_external_import", "Imported Project Identity"))
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rez_studio_plan_external_manifest_card"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = viewerStringResource("world_build_rez_studio_plan_external_import_isolated_notice", "Imported .pfs files default to rezzing a fresh copy so existing live builds are not overwritten."),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("rez_studio_plan_external_manifest_notice"),
            )
            ThemedSwitchRow(
                title = viewerStringResource("world_build_rez_studio_plan_bind_external_manifest_toggle", "Reconcile against matching local build"),
                summary = viewerStringResource(
                    "world_build_rez_studio_plan_bind_external_manifest_toggle_summary",
                    "Bind this imported file to existing build \"%1\$s\" on this region instead of rezzing a new copy.",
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
    val cs = MaterialTheme.colorScheme
    ThemedSectionTitle(viewerStringResource("world_build_rez_studio_plan_section_update_in_place", "Live Object Updates"))
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rez_studio_plan_update_in_place_card"),
    ) {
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
                color = cs.onSurface,
                modifier = Modifier.testTag("rez_studio_plan_update_in_place_count"),
            )
            ThemedSwitchRow(
                title = viewerStringResource("world_build_rez_studio_plan_confirm_update_in_place_toggle", "Approve live in-place updates"),
                summary = viewerStringResource("world_build_rez_studio_plan_confirm_update_in_place_toggle_summary", "Confirm modifying the existing live prims on this parcel before starting."),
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
    val cs = MaterialTheme.colorScheme
    ThemedSectionTitle(viewerStringResource("world_build_rez_studio_plan_section_removed_prims", "Removed Prims"))
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rez_studio_plan_removed_prims_card"),
    ) {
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
                color = cs.onSurface,
                modifier = Modifier.testTag("rez_studio_plan_removed_prims_count"),
            )
            ThemedSwitchRow(
                title = viewerStringResource("world_build_rez_studio_plan_delete_remote_toggle", "Delete removed prims in-world"),
                summary = viewerStringResource("world_build_rez_studio_plan_delete_remote_toggle_summary", "Delink and delete removed prims from the region; when off, removed prims are only untracked from the sync manifest."),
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
    val cs = MaterialTheme.colorScheme
    ThemedSectionTitle(viewerStringResource("world_build_rez_studio_plan_section_textures", "Local Textures"))
    ThemedCard(modifier = Modifier.fillMaxWidth()) {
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
                color = cs.onSurface,
            )
            ThemedSwitchRow(
                title = viewerStringResource("world_build_rez_studio_plan_upload_toggle", "Upload referenced local textures"),
                summary = viewerStringResource("world_build_rez_studio_plan_upload_toggle_summary", "Promote local textures to grid assets before rezzing; otherwise synthetic local UUIDs are stripped."),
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
                        Text(viewerStringResource("world_build_rez_studio_plan_quote_button", "Quote Upload Fees"))
                    }
                    if (isQuoting) {
                        CrystalLoader(
                            modifier = Modifier.size(18.dp),
                            variant = CrystalLoaderVariant.Inline,
                        )
                        Text(
                            text = viewerStringResource("world_build_rez_studio_plan_quoting", "Quoting texture upload fees…"),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    } else if (quoteSummary != null) {
                        Text(
                            text = viewerStringResource(
                                "world_build_rez_studio_plan_quote_total",
                                "Estimated upload fee: L\$%1\$d",
                                quoteSummary.totalUploadPrice,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = cs.primary,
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
                        title = viewerStringResource(
                            "world_build_rez_studio_plan_approve_upload_fee_toggle",
                            "Approve L\$%1\$d upload fee",
                            quoteSummary.totalUploadPrice,
                        ),
                        summary = viewerStringResource(
                            "world_build_rez_studio_plan_approve_upload_fee_toggle_summary",
                            "Confirm spending L\$%1\$d to upload local textures and PBR materials before rezzing.",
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
    val cs = MaterialTheme.colorScheme
    val fraction = if (progress.totalSteps > 0) {
        (progress.currentStep.toFloat() / progress.totalSteps.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val phaseText = when (progress.phase) {
        StudioPlanRezPhase.PREFLIGHT ->
            viewerStringResource("world_build_rez_studio_plan_section_preflight", "Parcel Preflight")

        StudioPlanRezPhase.UPLOADING_TEXTURES ->
            viewerStringResource(
                "world_build_rez_studio_plan_phase_uploading",
                "Uploading texture %1\$d of %2\$d: %3\$s",
                (progress.uploadedTexturesCount + 1).coerceAtMost(progress.totalTexturesCount.coerceAtLeast(1)),
                progress.totalTexturesCount.coerceAtLeast(1),
                progress.activeLabel,
            )

        StudioPlanRezPhase.UPLOADING_MATERIALS ->
            viewerStringResource(
                "world_build_rez_studio_plan_phase_uploading_materials",
                "Uploading PBR material %1\$d of %2\$d: %3\$s",
                (progress.uploadedMaterialsCount + 1).coerceAtMost(progress.totalMaterialsCount.coerceAtLeast(1)),
                progress.totalMaterialsCount.coerceAtLeast(1),
                progress.activeLabel,
            )

        StudioPlanRezPhase.REZZING_PRIMS ->
            viewerStringResource(
                "world_build_rez_studio_plan_phase_rezzing",
                "Rezzing prim %1\$d of %2\$d: %3\$s",
                (progress.rezzedPrimsCount + 1).coerceAtMost(progress.totalPrimsCount.coerceAtLeast(1)),
                progress.totalPrimsCount.coerceAtLeast(1),
                progress.activeLabel,
            )

        StudioPlanRezPhase.UPDATING_PRIMS ->
            viewerStringResource(
                "world_build_rez_studio_plan_phase_updating",
                "Updating prim %1\$d of %2\$d: %3\$s",
                (progress.updatedPrimsCount + 1).coerceAtMost(progress.totalPrimsCount.coerceAtLeast(1)),
                progress.totalPrimsCount.coerceAtLeast(1),
                progress.activeLabel,
            )

        StudioPlanRezPhase.LINKING ->
            viewerStringResource(
                "world_build_rez_studio_plan_phase_linking",
                "Linking linkset: %1\$s",
                progress.activeLabel,
            )
    }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rez_studio_plan_progress_card"),
    ) {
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
                    color = cs.onSurface,
                    modifier = Modifier.testTag("rez_studio_plan_phase_text"),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(look.tileShape)
                    .background(cs.surfaceVariant)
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
                        .background(cs.primary),
                )
            }
            Text(
                text = viewerStringResource(
                    "world_build_rez_studio_plan_progress_step",
                    "Step %1\$d of %2\$d",
                    progress.currentStep.coerceAtLeast(1),
                    progress.totalSteps.coerceAtLeast(1),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("rez_studio_plan_progress_step_text"),
            )
        }
    }
}

@Composable
private fun RezStudioPlanOutcomeSection(
    outcome: StudioPlanRezOutcome,
    onResolveConflict: (StudioBuildConflictResolution) -> Unit = {},
) {
    val density = LocalLinkpointLook.current.densityTokens
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rez_studio_plan_outcome_section"),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        when (outcome) {
            is StudioPlanRezOutcome.Completed -> {
                val primaryMsg = if (outcome.updatedCount > 0 || outcome.skippedCount > 0) {
                    val totalSynced = outcome.rezzedCount + outcome.updatedCount + outcome.skippedCount
                    viewerPluralStringResource(
                        "world_build_rez_studio_plan_reconciled_summary",
                        "Synced %1\$d prim (%2\$d updated, %3\$d skipped).",
                        "Synced %1\$d prims (%2\$d updated, %3\$d skipped).",
                        totalSynced,
                        totalSynced,
                        outcome.updatedCount,
                        outcome.skippedCount,
                    )
                } else if (outcome.linked) {
                    viewerPluralStringResource(
                        "world_build_rez_studio_plan_completed_linked",
                        "Rezzed and linked %1\$d prim.",
                        "Rezzed and linked %1\$d prims.",
                        outcome.rezzedCount,
                        outcome.rezzedCount,
                    )
                } else {
                    viewerPluralStringResource(
                        "world_build_rez_studio_plan_completed_unlinked",
                        "Rezzed %1\$d prim.",
                        "Rezzed %1\$d prims.",
                        outcome.rezzedCount,
                        outcome.rezzedCount,
                    )
                }
                ThemedInlineStatusBanner(
                    message = primaryMsg,
                    tone = if (outcome.hasWarnings) StatusBadgeTone.WARNING else StatusBadgeTone.POSITIVE,
                    modifier = Modifier.testTag("rez_studio_plan_outcome_banner"),
                )
                if (outcome.hasLinksetWarnings) {
                    val warningParts = ArrayList<String>(3)
                    if (outcome.unconfirmedLinksetCount > 0) {
                        warningParts += viewerPluralStringResource(
                            "world_build_rez_studio_plan_warning_unconfirmed_linksets",
                            "%1\$d linkset was not confirmed linked by the simulator.",
                            "%1\$d linksets were not confirmed linked by the simulator.",
                            outcome.unconfirmedLinksetCount,
                            outcome.unconfirmedLinksetCount,
                        )
                    }
                    if (outcome.skippedLinksetCount > 0) {
                        warningParts += viewerPluralStringResource(
                            "world_build_rez_studio_plan_warning_skipped_linksets",
                            "%1\$d linkset was skipped because a prim is still linked to another root.",
                            "%1\$d linksets were skipped because a prim is still linked to another root.",
                            outcome.skippedLinksetCount,
                            outcome.skippedLinksetCount,
                        )
                    }
                    if (outcome.unconfirmedDelinkCount > 0) {
                        warningParts += viewerPluralStringResource(
                            "world_build_rez_studio_plan_warning_unconfirmed_delinks",
                            "%1\$d prim could not be confirmed delinked.",
                            "%1\$d prims could not be confirmed delinked.",
                            outcome.unconfirmedDelinkCount,
                            outcome.unconfirmedDelinkCount,
                        )
                    }
                    ThemedInlineStatusBanner(
                        message = warningParts.joinToString(" "),
                        tone = StatusBadgeTone.WARNING,
                        modifier = Modifier.testTag("rez_studio_plan_outcome_linkset_warning_banner"),
                    )
                }
                if (outcome.hasMaterialOrMediaWarnings) {
                    val warningParts = ArrayList<String>(3)
                    if (outcome.failedMaterialPrimCount > 0) {
                        warningParts += viewerPluralStringResource(
                            "world_build_rez_studio_plan_warning_failed_materials",
                            "Material updates failed on %1\$d prim.",
                            "Material updates failed on %1\$d prims.",
                            outcome.failedMaterialPrimCount,
                            outcome.failedMaterialPrimCount,
                        )
                    }
                    if (outcome.failedMediaPrimCount > 0) {
                        warningParts += viewerPluralStringResource(
                            "world_build_rez_studio_plan_warning_failed_media",
                            "Media updates failed on %1\$d prim.",
                            "Media updates failed on %1\$d prims.",
                            outcome.failedMediaPrimCount,
                            outcome.failedMediaPrimCount,
                        )
                    }
                    warningParts += viewerStringResource("world_build_rez_studio_plan_warning_retry_reconcile", "Run reconcile again to retry unfinished updates.")
                    ThemedInlineStatusBanner(
                        message = warningParts.joinToString(" "),
                        tone = StatusBadgeTone.WARNING,
                        modifier = Modifier.testTag("rez_studio_plan_outcome_material_media_warning_banner"),
                    )
                }
                if (outcome.deletedCount > 0) {
                    ThemedInlineStatusBanner(
                        message = viewerPluralStringResource(
                            "world_build_rez_studio_plan_completed_deleted",
                            "Deleted %1\$d removed prim in-world.",
                            "Deleted %1\$d removed prims in-world.",
                            outcome.deletedCount,
                            outcome.deletedCount,
                        ),
                        tone = StatusBadgeTone.PRIMARY,
                        modifier = Modifier.testTag("rez_studio_plan_outcome_deleted_banner"),
                    )
                }
                if (outcome.untrackedCount > 0) {
                    ThemedInlineStatusBanner(
                        message = viewerPluralStringResource(
                            "world_build_rez_studio_plan_completed_untracked",
                            "Untracked %1\$d removed prim from the sync manifest.",
                            "Untracked %1\$d removed prims from the sync manifest.",
                            outcome.untrackedCount,
                            outcome.untrackedCount,
                        ),
                        tone = StatusBadgeTone.PRIMARY,
                        modifier = Modifier.testTag("rez_studio_plan_outcome_untracked_banner"),
                    )
                }
                if (outcome.uploadedTexturesCount > 0) {
                    ThemedInlineStatusBanner(
                        message = viewerPluralStringResource(
                            "world_build_rez_studio_plan_completed_textures",
                            "Uploaded %1\$d local texture.",
                            "Uploaded %1\$d local textures.",
                            outcome.uploadedTexturesCount,
                            outcome.uploadedTexturesCount,
                        ),
                        tone = StatusBadgeTone.PRIMARY,
                    )
                }
            }

            is StudioPlanRezOutcome.ConflictDetected -> {
                val conflictCount = outcome.conflicts.size
                ThemedInlineStatusBanner(
                    message = viewerPluralStringResource(
                        "world_build_rez_studio_plan_conflict_summary",
                        "%1\$d prim was edited in-world since the last sync. Choose how to proceed.",
                        "%1\$d prims were edited in-world since the last sync. Choose how to proceed.",
                        conflictCount,
                        conflictCount,
                    ),
                    tone = StatusBadgeTone.WARNING,
                    modifier = Modifier.testTag("rez_studio_plan_outcome_banner"),
                )
                AdaptiveActionButtonGroup(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = density.listSpacing,
                ) { itemModifier ->
                    ThemedButton(
                        onClick = { onResolveConflict(StudioBuildConflictResolution.SKIP_CONFLICTS) },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = itemModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("rez_studio_plan_conflict_skip_button"),
                    ) {
                        Text(viewerStringResource("world_build_rez_studio_plan_conflict_skip_button", "Skip Conflicts"))
                    }
                    ThemedButton(
                        onClick = { onResolveConflict(StudioBuildConflictResolution.OVERWRITE_REMOTE) },
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = itemModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("rez_studio_plan_conflict_overwrite_button"),
                    ) {
                        Text(viewerStringResource("world_build_rez_studio_plan_conflict_overwrite_button", "Overwrite Remote"))
                    }
                }
            }

            is StudioPlanRezOutcome.Cancelled -> {
                ThemedInlineStatusBanner(
                    message = viewerPluralStringResource(
                        "world_build_rez_studio_plan_cancelled_summary",
                        "Rezzing canceled. %1\$d prim was already rezzed in-world. Delete any partial prims in-world before retrying.",
                        "Rezzing canceled. %1\$d prims were already rezzed in-world. Delete any partial prims in-world before retrying.",
                        outcome.rezzedCount,
                        outcome.rezzedCount,
                    ),
                    tone = StatusBadgeTone.WARNING,
                    modifier = Modifier.testTag("rez_studio_plan_outcome_banner"),
                )
            }

            is StudioPlanRezOutcome.Interrupted -> {
                ThemedInlineStatusBanner(
                    message = viewerPluralStringResource(
                        "world_build_rez_studio_plan_interrupted_summary",
                        "Connection lost (%2\$s). %1\$d prim was already rezzed in-world. Delete any partial prims in-world before retrying.",
                        "Connection lost (%2\$s). %1\$d prims were already rezzed in-world. Delete any partial prims in-world before retrying.",
                        outcome.rezzedCount,
                        outcome.rezzedCount,
                        outcome.formatLocalized(),
                    ),
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("rez_studio_plan_outcome_banner"),
                )
            }

            is StudioPlanRezOutcome.Blocked -> {
                val firstBlocker = outcome.preflight.blockers.firstOrNull()
                val msg = if (firstBlocker != null) {
                    preflightBlockerMessage(firstBlocker)
                } else {
                    viewerStringResource("world_build_rez_studio_plan_blocker_create_denied", "This parcel does not allow you to create objects here.")
                }
                ThemedInlineStatusBanner(
                    message = msg,
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("rez_studio_plan_outcome_banner"),
                )
            }

            is StudioPlanRezOutcome.Failed -> {
                ThemedInlineStatusBanner(
                    message = viewerPluralStringResource(
                        "world_build_rez_studio_plan_failed_summary",
                        "Rez failed (%2\$s). %1\$d prim was already rezzed in-world.",
                        "Rez failed (%2\$s). %1\$d prims were already rezzed in-world.",
                        outcome.rezzedCount,
                        outcome.rezzedCount,
                        outcome.formatLocalized(),
                    ),
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("rez_studio_plan_outcome_banner"),
                )
            }
        }
    }
}
