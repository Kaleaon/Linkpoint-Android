package app.linkpoint.viewer.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.OxpArchive
import app.linkpoint.core.scene.OxpArchiveCodec
import app.linkpoint.core.scene.OxpCodecException
import app.linkpoint.core.scene.OxpImportCoordinator
import app.linkpoint.core.scene.OxpImportOutcome
import app.linkpoint.core.scene.OxpImportPhase
import app.linkpoint.core.scene.OxpImportProgress
import app.linkpoint.core.scene.OxpImportSession
import app.linkpoint.core.scene.OxpParseFailure
import app.linkpoint.core.scene.OxpReadLimits
import app.linkpoint.core.scene.OxpUploadQuoteSummary
import app.linkpoint.core.scene.StudioPlanPreflightBlocker
import app.linkpoint.core.scene.StudioPlanPreflightResult
import app.linkpoint.core.scene.StudioPlanRezCoordinator
import app.linkpoint.core.scene.ViewerSessionOxpImportAdapter
import app.linkpoint.core.scene.detectLegacyParentLocalOxpArchive
import app.linkpoint.core.scene.evaluateOxpImportPreflight
import app.linkpoint.viewer.LocalGridRuntime
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.LocalAdaptiveDialogSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.FilterInputStream
import java.io.InputStream
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/**
 * Interactive mobile modal wizard for importing Firestorm `.oxp` v2 linkset archives onto the
 * currently connected parcel with parcel preflight, asset upload fee quoting, explicit L$
 * confirmation, and cross-grid asset/content restoration.
 */
@Composable
fun OxpImportWizardDialog(
    session: ViewerSession,
    rlvaAllowsRez: Boolean,
    onDismiss: () -> Unit,
    onStatus: (String, Boolean) -> Unit = { _, _ -> },
    initialArchive: OxpArchive? = null,
    initialFileName: String? = null,
    deviceTierDefaults: DeviceTierDefaults? = null,
    trimMemoryEvent: StateFlow<ViewerHost.MemoryTrimEvent>? = null,
    onArchiveEvicted: (() -> Unit)? = null,
) {
    val adapter = remember(session) { ViewerSessionOxpImportAdapter(session) }
    OxpImportWizardDialog(
        importSession = adapter,
        rlvaAllowsRez = rlvaAllowsRez,
        onDismiss = onDismiss,
        onStatus = onStatus,
        initialArchive = initialArchive,
        initialFileName = initialFileName,
        deviceTierDefaults = deviceTierDefaults,
        trimMemoryEvent = trimMemoryEvent,
        onArchiveEvicted = onArchiveEvicted,
    )
}

@Composable
fun OxpImportWizardDialog(
    importSession: OxpImportSession,
    rlvaAllowsRez: Boolean,
    onDismiss: () -> Unit,
    onStatus: (String, Boolean) -> Unit = { _, _ -> },
    initialArchive: OxpArchive? = null,
    initialFileName: String? = null,
    rezObjectTimeoutMs: Long = StudioPlanRezCoordinator.DEFAULT_REZ_OBJECT_TIMEOUT_MS,
    deviceTierDefaults: DeviceTierDefaults? = null,
    trimMemoryEvent: StateFlow<ViewerHost.MemoryTrimEvent>? = null,
    onArchiveEvicted: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val resources = context.resources
    val scope = rememberCoroutineScope()
    val density = LocalLinkpointLook.current.densityTokens
    val resolvedTierDefaults = deviceTierDefaults ?: remember(context) {
        LocalGridRuntime.resolveDeviceTierDefaults(context)
    }
    val assetBatchConcurrency = resolvedTierDefaults.assetBatchConcurrency
    val coordinator = remember(importSession, rezObjectTimeoutMs, assetBatchConcurrency) {
        OxpImportCoordinator(
            session = importSession,
            rezObjectTimeoutMs = rezObjectTimeoutMs,
            assetBatchConcurrency = assetBatchConcurrency,
        )
    }

    val connectionState by importSession.state.collectAsStateWithLifecycle()
    val agentPosition by importSession.agentPosition.collectAsStateWithLifecycle()
    val parcel by importSession.parcel.collectAsStateWithLifecycle()
    val activeGroupId by importSession.activeGroupId.collectAsStateWithLifecycle()
    val groups by importSession.groups.collectAsStateWithLifecycle()

    var selectedArchive by remember(initialArchive) { mutableStateOf(initialArchive) }
    var selectedFileName by remember(initialFileName, initialArchive) {
        mutableStateOf(initialFileName ?: initialArchive?.name?.let { "$it.oxp" })
    }
    var loadError by remember { mutableStateOf<String?>(null) }
    var trimmedNotice by remember { mutableStateOf<String?>(null) }

    var uploadBundledAssets by remember { mutableStateOf(true) }
    var restoreScriptsAndNotecards by remember { mutableStateOf(true) }
    val legacyParentLocalDetected = remember(selectedArchive) {
        selectedArchive?.let(::detectLegacyParentLocalOxpArchive) == true
    }
    var recoverLegacyParentLocal by remember(selectedArchive) {
        mutableStateOf(legacyParentLocalDetected)
    }
    var quoteJob by remember { mutableStateOf<Job?>(null) }
    var activeQuoteRequestToken by remember { mutableLongStateOf(0L) }
    var isQuoting by remember { mutableStateOf(false) }
    var quoteSummary by remember { mutableStateOf<OxpUploadQuoteSummary?>(null) }
    var quoteSummaryKey by remember { mutableStateOf<OxpQuoteRequestKey?>(null) }
    var quoteError by remember { mutableStateOf<String?>(null) }
    var pendingFeeConfirmation by remember { mutableStateOf<OxpUploadQuoteSummary?>(null) }

    var activeJob by remember { mutableStateOf<Job?>(null) }
    var isRunning by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<OxpImportProgress?>(null) }
    var outcome by remember { mutableStateOf<OxpImportOutcome?>(null) }

    val preflight = remember(
        selectedArchive,
        connectionState,
        parcel,
        activeGroupId,
        groups,
        rlvaAllowsRez,
        agentPosition,
    ) {
        selectedArchive?.let { archive ->
            evaluateOxpImportPreflight(
                connectionState = connectionState,
                parcel = parcel,
                selfId = importSession.selfId,
                activeGroupId = activeGroupId,
                groups = groups,
                rlvaAllowsRez = rlvaAllowsRez && importSession.rlvaAllowsRez,
                archive = archive,
                anchorAvailable = agentPosition != null,
            )
        }
    }

    fun buildCurrentQuoteKey(): OxpQuoteRequestKey = OxpQuoteRequestKey(
        archive = selectedArchive,
        uploadBundledAssets = uploadBundledAssets,
        restoreScriptsAndNotecards = restoreScriptsAndNotecards,
        connectionState = connectionState,
    )

    fun cancelQuoteJob() {
        quoteJob?.cancel()
        quoteJob = null
        activeQuoteRequestToken++
        isQuoting = false
    }

    fun startQuoteRefresh(
        key: OxpQuoteRequestKey,
        onQuoted: ((OxpUploadQuoteSummary) -> Unit)? = null,
    ) {
        val archive = key.archive ?: return
        quoteJob?.cancel()
        val requestToken = ++activeQuoteRequestToken
        isQuoting = true
        quoteError = null
        if (onQuoted == null) {
            pendingFeeConfirmation = null
        }
        quoteJob = scope.launch {
            try {
                val fresh = coordinator.quoteAssetUploads(
                    archive = archive,
                    uploadBundledAssets = key.uploadBundledAssets,
                    restoreScriptsAndNotecards = key.restoreScriptsAndNotecards,
                )
                if (activeQuoteRequestToken != requestToken || buildCurrentQuoteKey() != key) {
                    return@launch
                }
                quoteSummary = fresh
                quoteSummaryKey = key
                onQuoted?.invoke(fresh)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (activeQuoteRequestToken != requestToken || buildCurrentQuoteKey() != key) {
                    return@launch
                }
                quoteSummary = null
                quoteSummaryKey = null
                quoteError = resources.getString(
                    BuildStudioR.string.world_oxp_import_quote_error,
                    e.toUserFacingError(context = context, logTag = "OxpImportWizard"),
                )
            } finally {
                if (activeQuoteRequestToken == requestToken) {
                    quoteJob = null
                    isQuoting = false
                }
            }
        }
    }

    val refreshQuote: () -> Unit = {
        val key = buildCurrentQuoteKey()
        val archive = key.archive
        if (
            archive != null &&
            key.uploadBundledAssets &&
            archive.assets.isNotEmpty() &&
            key.connectionState == ConnectionState.CONNECTED
        ) {
            startQuoteRefresh(key)
        }
    }

    LaunchedEffect(selectedArchive, uploadBundledAssets, restoreScriptsAndNotecards, connectionState) {
        cancelQuoteJob()
        quoteSummary = null
        quoteSummaryKey = null
        quoteError = null
        pendingFeeConfirmation = null
        val key = buildCurrentQuoteKey()
        val archive = key.archive
        if (
            archive != null &&
            key.uploadBundledAssets &&
            archive.assets.isNotEmpty() &&
            key.connectionState == ConnectionState.CONNECTED
        ) {
            startQuoteRefresh(key)
        }
    }

    LaunchedEffect(trimMemoryEvent) {
        trimMemoryEvent?.drop(1)?.collect { event ->
            if (event.tier.isAggressive && !isRunning && selectedArchive != null) {
                cancelQuoteJob()
                selectedArchive = null
                selectedFileName = null
                quoteSummary = null
                quoteSummaryKey = null
                quoteError = null
                pendingFeeConfirmation = null
                trimmedNotice = resources.getString(ViewerResourceBridge.stringResByName("world_oxp_import_memory_trimmed_notice", "Loaded archive was cleared to free memory. Select the .oxp file again to continue."))
                onArchiveEvicted?.invoke()
            }
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        loadError = null
        trimmedNotice = null
        outcome = null
        pendingFeeConfirmation = null
        scope.launch {
            when (
                val result = loadOxpArchiveFromUri(
                    context = context,
                    uri = uri,
                    limits = resolvedTierDefaults.oxpReadLimits,
                )
            ) {
                is OxpUriLoadResult.Success -> {
                    selectedArchive = result.archive
                    selectedFileName = result.displayName
                }

                is OxpUriLoadResult.Error -> {
                    selectedArchive = null
                    loadError = result.message
                }
            }
        }
    }

    val executeImport: (OxpArchive, OxpUploadQuoteSummary?) -> Unit = { archive, confirmedQuote ->
        if (!isRunning) {
            isRunning = true
            outcome = null
            pendingFeeConfirmation = null
            progress = OxpImportProgress(
                phase = OxpImportPhase.PREFLIGHT,
                currentStep = 0,
                totalSteps = archive.linkset.size.coerceAtLeast(1),
                uploadedAssetsCount = 0,
                totalAssetsCount = if (uploadBundledAssets) archive.assets.size else 0,
                rezzedPrimsCount = 0,
                totalPrimsCount = archive.linkset.size,
                restoredItemsCount = 0,
                totalItemsCount = archive.linkset.sumOf { it.contents.size },
                activeLabel = archive.name,
            )
            activeJob = scope.launch {
                try {
                    val result = coordinator.importArchive(
                        archive = archive,
                        uploadBundledAssets = uploadBundledAssets,
                        restoreScriptsAndNotecards = restoreScriptsAndNotecards,
                        prequotedUploads = confirmedQuote?.quotesByAssetId.orEmpty(),
                        useLegacyParentLocalRecovery = recoverLegacyParentLocal,
                        onProgress = { snapshot -> progress = snapshot },
                    )
                    outcome = result
                    if (result is OxpImportOutcome.Completed) {
                        val primsSegment = if (result.linked) {
                            ViewerResourceBridge.getQuantityStringByName(
                                context,
                                "world_oxp_fragment_linked_prims",
                                "%1\$d linked prim",
                                "%1\$d linked prims",
                                result.rezzedPrimsCount,
                                result.rezzedPrimsCount,
                            )
                        } else {
                            ViewerResourceBridge.getQuantityStringByName(
                                context,
                                "world_oxp_fragment_prims",
                                "%1\$d prim",
                                "%1\$d prims",
                                result.rezzedPrimsCount,
                                result.rezzedPrimsCount,
                            )
                        }
                        val assetsSegment = ViewerResourceBridge.getQuantityStringByName(
                            context,
                            "world_oxp_fragment_assets",
                            "%1\$d asset",
                            "%1\$d assets",
                            result.uploadedAssetsCount,
                            result.uploadedAssetsCount,
                        )
                        val itemsSegment = ViewerResourceBridge.getQuantityStringByName(
                            context,
                            "world_oxp_fragment_items",
                            "%1\$d item",
                            "%1\$d items",
                            result.restoredItemsCount,
                            result.restoredItemsCount,
                        )
                        val msg = ViewerResourceBridge.getStringByName(
                            context,
                            if (result.linked) {
                                "world_oxp_import_completed_linked"
                            } else {
                                "world_oxp_import_completed_unlinked"
                            },
                            "Imported %1\$s (%2\$s uploaded, %3\$s restored).",
                            primsSegment,
                            assetsSegment,
                            itemsSegment,
                        )
                        onStatus(msg, false)
                    }
                } finally {
                    progress = null
                    activeJob = null
                    isRunning = false
                }
            }
        }
    }

    val onRequestImport: () -> Unit = {
        val key = buildCurrentQuoteKey()
        val archive = key.archive
        if (archive != null && !isRunning) {
            if (key.uploadBundledAssets && archive.assets.isNotEmpty()) {
                val existingQuote = quoteSummary?.takeIf { quoteSummaryKey == key }
                if (existingQuote != null) {
                    if (existingQuote.totalUploadPrice > 0) {
                        pendingFeeConfirmation = existingQuote
                    } else {
                        executeImport(archive, existingQuote)
                    }
                } else {
                    startQuoteRefresh(key) { fresh ->
                        if (!isRunning) {
                            if (fresh.totalUploadPrice > 0) {
                                pendingFeeConfirmation = fresh
                            } else {
                                executeImport(archive, fresh)
                            }
                        }
                    }
                }
            } else {
                executeImport(archive, null)
            }
        }
    }

    ThemedDialog(
        title = stringResource(BuildStudioR.string.world_oxp_import_title),
        subtitle = stringResource(BuildStudioR.string.world_oxp_import_subtitle),
        onDismissRequest = {
            if (!isRunning) onDismiss()
        },
        canDismiss = !isRunning,
        showCloseButton = !isRunning,
        closeTestTag = "oxp_import_close_icon",
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
        scrollableBody = false,
        modifier = Modifier.testTag("oxp_import_wizard_dialog"),
        dismissButton = {
            if (isRunning) {
                ThemedButton(
                    onClick = { activeJob?.cancel() },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("oxp_import_cancel_button"),
                ) {
                    Text(stringResource(BuildStudioR.string.world_oxp_import_cancel_button))
                }
            } else {
                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("oxp_import_close_button"),
                ) {
                    Text(stringResource(BuildStudioR.string.world_oxp_import_close_button))
                }
            }
        },
        confirmButton = if (!isRunning && outcome == null) {
            {
                ThemedButton(
                    onClick = onRequestImport,
                    variant = ThemedButtonVariant.PRIMARY,
                    enabled = selectedArchive != null && preflight?.canRez == true && !isQuoting,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("oxp_import_rez_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Inventory.Object,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(BuildStudioR.string.world_oxp_import_rez_button),
                        modifier = Modifier.padding(start = LocalLinkpointLook.current.densityTokens.compactSpacing),
                    )
                }
            }
        } else {
            null
        },
    ) {
        OxpImportWizardDialogBody(
            isRunning = isRunning,
            progress = progress,
            outcome = outcome,
            selectedArchive = selectedArchive,
            selectedFileName = selectedFileName,
            loadError = loadError,
            trimmedNotice = trimmedNotice,
            preflight = preflight,
            legacyParentLocalDetected = legacyParentLocalDetected,
            recoverLegacyParentLocal = recoverLegacyParentLocal,
            onRecoverLegacyParentLocalChange = { recoverLegacyParentLocal = it },
            uploadBundledAssets = uploadBundledAssets,
            onUploadBundledAssetsChange = { uploadBundledAssets = it },
            restoreScriptsAndNotecards = restoreScriptsAndNotecards,
            onRestoreScriptsAndNotecardsChange = { restoreScriptsAndNotecards = it },
            isQuoting = isQuoting,
            quoteSummary = quoteSummary,
            quoteError = quoteError,
            canQuote = connectionState == ConnectionState.CONNECTED && !isQuoting && uploadBundledAssets,
            onPickFile = {
                val _ = filePicker.safeLaunch(arrayOf("*/*")) {
                    loadError = resources.getString(
                        ViewerResourceBridge.stringResByName(
                            "picker_file_unavailable",
                            "No file picker app is available on this device.",
                        ),
                    )
                }
            },
            onRefreshQuote = refreshQuote,
        )
    }

    val pendingQuote = pendingFeeConfirmation
    val archiveForConfirm = selectedArchive
    if (pendingQuote != null && archiveForConfirm != null) {
        ThemedDialog(
            title = stringResource(BuildStudioR.string.world_oxp_import_confirm_fee_title),
            onDismissRequest = { pendingFeeConfirmation = null },
            closeTestTag = "oxp_import_confirm_fee_close",
            modifier = Modifier.testTag("oxp_import_confirm_fee_dialog"),
            dismissButton = {
                ThemedButton(
                    onClick = { pendingFeeConfirmation = null },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("oxp_import_confirm_fee_cancel"),
                ) {
                    Text(stringResource(BuildStudioR.string.world_oxp_import_confirm_fee_cancel))
                }
            },
            confirmButton = {
                ThemedButton(
                    onClick = { executeImport(archiveForConfirm, pendingQuote) },
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("oxp_import_confirm_fee_accept"),
                ) {
                    Text(
                        stringResource(
                            BuildStudioR.string.world_oxp_import_confirm_fee_accept,
                            pendingQuote.totalUploadPrice,
                        ),
                    )
                }
            },
        ) {
            Text(
                text = viewerStringResource(
                    "world_oxp_import_confirm_fee_message",
                    "Uploading %1\$s to this grid is quoted at L\$ %2\$d. Confirm to begin uploading assets and rezzing %3\$s.",
                    viewerPluralStringResource(
                        "world_oxp_fragment_bundled_assets",
                        "%1\$d bundled asset",
                        "%1\$d bundled assets",
                        pendingQuote.quotedAssetsCount,
                        pendingQuote.quotedAssetsCount,
                    ),
                    pendingQuote.totalUploadPrice,
                    viewerPluralStringResource(
                        "world_oxp_fragment_prims",
                        "%1\$d prim",
                        "%1\$d prims",
                        archiveForConfirm.linkset.size,
                        archiveForConfirm.linkset.size,
                    ),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun OxpImportWizardDialogBody(
    isRunning: Boolean,
    progress: OxpImportProgress?,
    outcome: OxpImportOutcome?,
    selectedArchive: OxpArchive?,
    selectedFileName: String?,
    loadError: String?,
    trimmedNotice: String?,
    preflight: StudioPlanPreflightResult?,
    legacyParentLocalDetected: Boolean,
    recoverLegacyParentLocal: Boolean,
    onRecoverLegacyParentLocalChange: (Boolean) -> Unit,
    uploadBundledAssets: Boolean,
    onUploadBundledAssetsChange: (Boolean) -> Unit,
    restoreScriptsAndNotecards: Boolean,
    onRestoreScriptsAndNotecardsChange: (Boolean) -> Unit,
    isQuoting: Boolean,
    quoteSummary: OxpUploadQuoteSummary?,
    quoteError: String?,
    canQuote: Boolean,
    onPickFile: () -> Unit,
    onRefreshQuote: () -> Unit,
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
        if (isRunning && progress != null) {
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
                OxpImportProgressCard(progress = progress)
            }
        } else if (outcome != null) {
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
                OxpImportOutcomeSection(outcome = outcome)
            }
        } else {
            val hasLoadedArchiveAndPreflight = selectedArchive != null && preflight != null
            val useTwoPane = twoColumn && hasLoadedArchiveAndPreflight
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
                verticalArrangement = if (hasLoadedArchiveAndPreflight) {
                    Arrangement.spacedBy(cardStackSpacing)
                } else {
                    Arrangement.Top
                },
                primaryContent = { paneModifier ->
                    Column(
                        modifier = paneModifier.testTag("oxp_import_summary_pane"),
                        verticalArrangement = Arrangement.spacedBy(cardStackSpacing),
                    ) {
                        OxpImportArchiveSummarySection(
                            archive = selectedArchive,
                            fileName = selectedFileName,
                            loadError = loadError,
                            trimmedNotice = trimmedNotice,
                            onPickFile = onPickFile,
                        )

                        if (selectedArchive != null && preflight != null) {
                            OxpImportPreflightSection(preflight = preflight)
                        }
                    }
                },
                secondaryContent = { paneModifier ->
                    if (hasLoadedArchiveAndPreflight) {
                        Column(
                            modifier = paneModifier.testTag("oxp_import_options_pane"),
                            verticalArrangement = Arrangement.spacedBy(cardStackSpacing),
                        ) {
                            if (legacyParentLocalDetected) {
                                OxpImportLegacyCoordinatesSection(
                                    recoverLegacyParentLocal = recoverLegacyParentLocal,
                                    onRecoverLegacyParentLocalChange = onRecoverLegacyParentLocalChange,
                                )
                            }

                            OxpImportCrossGridAssetsSection(
                                uploadBundledAssets = uploadBundledAssets,
                                onUploadBundledAssetsChange = onUploadBundledAssetsChange,
                                restoreScriptsAndNotecards = restoreScriptsAndNotecards,
                                onRestoreScriptsAndNotecardsChange = onRestoreScriptsAndNotecardsChange,
                                isQuoting = isQuoting,
                                quoteSummary = quoteSummary,
                                quoteError = quoteError,
                                canQuote = canQuote,
                                onRefreshQuote = onRefreshQuote,
                            )
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun OxpImportArchiveSummarySection(
    archive: OxpArchive?,
    fileName: String?,
    loadError: String?,
    trimmedNotice: String?,
    onPickFile: () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val density = look.densityTokens

    ThemedSectionTitle(stringResource(BuildStudioR.string.world_oxp_import_archive_section))
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("oxp_import_archive_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            if (archive == null) {
                Text(
                    text = viewerStringResource("world_oxp_import_empty_hint", "Select a Firestorm .oxp v2 linkset archive to preview prims, assets, and upload fees."),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                )
            } else {
                val summary = remember(archive) { archive.summarize() }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f).padding(end = LocalLinkpointLook.current.densityTokens.textButtonHorizontalPadding),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Inventory.Object,
                            contentDescription = null,
                            tint = contentCs.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = fileName?.takeIf { it.isNotBlank() } ?: archive.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("oxp_import_archive_name"),
                        )
                    }
                    ThemedStatusBadge(
                        label = viewerStringResource("world_oxp_import_badge_full_permitted", "Full Export Permitted"),
                        icon = LinkpointIcons.System.PermissionsShield,
                        tone = StatusBadgeTone.POSITIVE,
                        modifier = Modifier.testTag("oxp_import_archive_badge"),
                    )
                }

                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    containerColor = contentCs.surfaceContainerLowest,
                    useDefaultBorder = false,
                    allowBorderlessInBrutalist = false,
                    applySurfaceTreatment = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("oxp_import_counts_grid"),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = density.cardPadding,
                                vertical = density.rowVerticalPadding,
                            ),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        ) {
                            OxpCountCell(
                                dotColor = contentCs.primary,
                                label = viewerPluralStringResource("world_oxp_count_prims", "%1\$d Prim", "%1\$d Prims", summary.primCount, summary.primCount),
                                modifier = Modifier.weight(1f),
                            )
                            OxpCountCell(
                                dotColor = contentCs.primary,
                                label = viewerPluralStringResource("world_oxp_count_textures", "%1\$d Texture", "%1\$d Textures", summary.textureCount, summary.textureCount),
                                modifier = Modifier.weight(1f),
                            )
                            OxpCountCell(
                                dotColor = contentCs.primary,
                                label = viewerPluralStringResource("world_oxp_count_materials", "%1\$d PBR Material", "%1\$d PBR Materials", summary.pbrMaterialCount, summary.pbrMaterialCount),
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        ) {
                            OxpCountCell(
                                dotColor = contentCs.onSurfaceVariant,
                                label = viewerPluralStringResource("world_oxp_count_scripts", "%1\$d Script", "%1\$d Scripts", summary.scriptCount, summary.scriptCount),
                                modifier = Modifier.weight(1f),
                            )
                            OxpCountCell(
                                dotColor = contentCs.onSurfaceVariant,
                                label = viewerPluralStringResource("world_oxp_count_notecards", "%1\$d Notecard", "%1\$d Notecards", summary.notecardCount, summary.notecardCount),
                                modifier = Modifier.weight(1f),
                            )
                            OxpCountCell(
                                dotColor = contentCs.onSurfaceVariant,
                                label = viewerPluralStringResource("world_oxp_count_sounds", "%1\$d Sound", "%1\$d Sounds", summary.soundCount, summary.soundCount),
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            ThemedButton(
                onClick = onPickFile,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("oxp_import_pick_file_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Inventory.FolderOpen,
                    contentDescription = null,
                    tint = contentCs.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(
                        if (archive == null) {
                            BuildStudioR.string.world_oxp_import_pick_file
                        } else {
                            BuildStudioR.string.world_oxp_import_change_file
                        },
                    ),
                    modifier = Modifier.padding(start = LocalLinkpointLook.current.densityTokens.textButtonHorizontalPadding),
                )
            }
        }
    }

    if (trimmedNotice != null) {
        ThemedInlineStatusBanner(
            message = trimmedNotice,
            tone = StatusBadgeTone.WARNING,
            modifier = Modifier.testTag("oxp_import_memory_trimmed_banner"),
        )
    }

    if (loadError != null) {
        ThemedInlineStatusBanner(
            message = loadError,
            tone = StatusBadgeTone.ERROR,
            modifier = Modifier.testTag("oxp_import_load_error"),
        )
    }
}

@Composable
private fun OxpCountCell(
    dotColor: Color,
    label: String,
    modifier: Modifier = Modifier,
) {
    val look = LocalLinkpointLook.current
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(look.hudStatusIndicatorShape)
                .background(dotColor),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun OxpImportPreflightSection(preflight: StudioPlanPreflightResult) {
    val lp = LocalLinkpoint.current
    val density = LocalLinkpointLook.current.densityTokens
    val parcelName = preflight.parcelName?.takeIf { it.isNotBlank() }
        ?: stringResource(BuildStudioR.string.world_build_rez_studio_plan_unknown_value)
    val creationAllowed = StudioPlanPreflightBlocker.ParcelCreateDenied !in preflight.blockers &&
        StudioPlanPreflightBlocker.ParcelUnavailable !in preflight.blockers &&
        StudioPlanPreflightBlocker.NotConnected !in preflight.blockers

    ThemedSectionTitle(stringResource(BuildStudioR.string.world_oxp_import_preflight_section))
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("oxp_import_preflight_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(BuildStudioR.string.world_oxp_import_parcel_label, parcelName),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = LinkpointIcons.World.LandmarkPin,
                    contentDescription = null,
                    tint = contentCs.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = if (creationAllowed) LinkpointIcons.Status.Confirm else LinkpointIcons.Action.Close,
                    contentDescription = null,
                    tint = if (creationAllowed) lp.ok else contentCs.error,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(
                        if (creationAllowed) {
                            ViewerResourceBridge.stringResByName("world_oxp_import_permission_allowed", "Object creation: Allowed")
                        } else {
                            BuildStudioR.string.world_oxp_import_permission_denied
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (creationAllowed) lp.ok else contentCs.error,
                    modifier = Modifier.testTag("oxp_import_permission_status"),
                )
            }
            ThemedHorizontalDivider()
            AdaptiveCompactEntityHeader(
                title = {
                    Text(
                        text = stringResource(BuildStudioR.string.world_oxp_import_capacity_label),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                    )
                },
                trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(BuildStudioR.string.world_oxp_import_capacity_needed, preflight.requiredPrims),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = lp.warn,
                        )
                        Text(
                            text = if (preflight.remainingPrims != null) {
                                stringResource(BuildStudioR.string.world_oxp_import_capacity_remaining, preflight.remainingPrims!!)
                            } else {
                                stringResource(BuildStudioR.string.world_oxp_import_capacity_remaining_unknown)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                        )
                    }
                },
            )
        }
    }

    for ((idx, blocker) in preflight.blockers.withIndex()) {
        ThemedInlineStatusBanner(
            message = oxpPreflightBlockerMessage(blocker),
            tone = StatusBadgeTone.ERROR,
            modifier = Modifier.testTag("oxp_import_blocker_$idx"),
        )
    }
}

@Composable
private fun OxpImportLegacyCoordinatesSection(
    recoverLegacyParentLocal: Boolean,
    onRecoverLegacyParentLocalChange: (Boolean) -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    ThemedInlineStatusBanner(
        message = stringResource(BuildStudioR.string.world_oxp_import_legacy_coords_banner),
        tone = StatusBadgeTone.WARNING,
        modifier = Modifier.testTag("oxp_import_legacy_coords_banner"),
    )
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("oxp_import_legacy_coords_card"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_oxp_import_legacy_coords_toggle),
                summary = stringResource(BuildStudioR.string.world_oxp_import_legacy_coords_summary),
                checked = recoverLegacyParentLocal,
                onCheckedChange = onRecoverLegacyParentLocalChange,
                modifier = Modifier.testTag("oxp_import_legacy_coords_toggle"),
            )
        }
    }
}

@Composable
private fun OxpImportCrossGridAssetsSection(
    uploadBundledAssets: Boolean,
    onUploadBundledAssetsChange: (Boolean) -> Unit,
    restoreScriptsAndNotecards: Boolean,
    onRestoreScriptsAndNotecardsChange: (Boolean) -> Unit,
    isQuoting: Boolean,
    quoteSummary: OxpUploadQuoteSummary?,
    quoteError: String?,
    canQuote: Boolean,
    onRefreshQuote: () -> Unit,
) {
    val lp = LocalLinkpoint.current
    val density = LocalLinkpointLook.current.densityTokens

    ThemedSectionTitle(stringResource(BuildStudioR.string.world_oxp_import_cross_grid_section))
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("oxp_import_cross_grid_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_oxp_import_upload_assets_toggle),
                checked = uploadBundledAssets,
                onCheckedChange = onUploadBundledAssetsChange,
                modifier = Modifier.testTag("oxp_import_upload_assets_toggle"),
            )
            ThemedHorizontalDivider()
            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_oxp_import_restore_scripts_toggle),
                checked = restoreScriptsAndNotecards,
                onCheckedChange = onRestoreScriptsAndNotecardsChange,
                enabled = uploadBundledAssets,
                modifier = Modifier.testTag("oxp_import_restore_scripts_toggle"),
            )
            ThemedHorizontalDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f).padding(end = density.textButtonHorizontalPadding),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(BuildStudioR.string.world_oxp_import_estimated_fee_label),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                    )
                    if (isQuoting) {
                        CrystalLoader(
                            modifier = Modifier.size(16.dp),
                            variant = CrystalLoaderVariant.Inline,
                        )
                        Text(
                            text = stringResource(BuildStudioR.string.world_oxp_import_quoting),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                        )
                    } else if (!uploadBundledAssets) {
                        Text(
                            text = viewerStringResource("world_oxp_import_estimated_fee_value", "L\$ %1\$d", 0),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = lp.warn,
                            modifier = Modifier.testTag("oxp_import_estimated_fee_value"),
                        )
                    } else if (quoteSummary != null) {
                        Text(
                            text = viewerStringResource(
                                "world_oxp_import_estimated_fee_value",
                                "L\$ %1\$d",
                                quoteSummary.totalUploadPrice,
                            ),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = lp.warn,
                            modifier = Modifier.testTag("oxp_import_estimated_fee_value"),
                        )
                    } else {
                        Text(
                            text = stringResource(BuildStudioR.string.world_oxp_import_estimated_fee_unquoted),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier.testTag("oxp_import_estimated_fee_value"),
                        )
                    }
                }
                ThemedButton(
                    onClick = onRefreshQuote,
                    variant = ThemedButtonVariant.OUTLINED,
                    enabled = canQuote,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("oxp_import_refresh_quote_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Refresh,
                        contentDescription = null,
                        tint = contentCs.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(BuildStudioR.string.world_oxp_import_refresh_quote),
                        modifier = Modifier.padding(start = LocalLinkpointLook.current.densityTokens.compactSpacing),
                    )
                }
            }
            if (quoteError != null) {
                ThemedInlineStatusBanner(
                    message = quoteError,
                    tone = StatusBadgeTone.WARNING,
                    modifier = Modifier.testTag("oxp_import_quote_error"),
                )
            }
        }
    }
}

@Composable
private fun OxpImportProgressCard(progress: OxpImportProgress) {
    val density = LocalLinkpointLook.current.densityTokens
    val phaseText = when (progress.phase) {
        OxpImportPhase.PREFLIGHT ->
            stringResource(BuildStudioR.string.world_oxp_import_phase_rezzing, 1, progress.totalPrimsCount.coerceAtLeast(1), progress.activeLabel)

        OxpImportPhase.UPLOADING_ASSETS ->
            stringResource(
                BuildStudioR.string.world_oxp_import_phase_uploading,
                progress.uploadedAssetsCount.coerceAtLeast(1),
                progress.totalAssetsCount.coerceAtLeast(1),
                progress.activeLabel,
            )

        OxpImportPhase.REZZING_PRIMS ->
            stringResource(
                BuildStudioR.string.world_oxp_import_phase_rezzing,
                progress.rezzedPrimsCount.coerceAtLeast(1),
                progress.totalPrimsCount.coerceAtLeast(1),
                progress.activeLabel,
            )

        OxpImportPhase.RESTORING_CONTENTS ->
            stringResource(
                BuildStudioR.string.world_oxp_import_phase_restoring,
                progress.restoredItemsCount.coerceAtLeast(1),
                progress.totalItemsCount.coerceAtLeast(1),
                progress.activeLabel,
            )

        OxpImportPhase.LINKING ->
            stringResource(BuildStudioR.string.world_oxp_import_phase_linking, progress.activeLabel)
    }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("oxp_import_progress_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CrystalLoader(
                modifier = Modifier.size(22.dp),
                variant = CrystalLoaderVariant.Inline,
            )
            Text(
                text = phaseText,
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurface,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun OxpImportOutcomeSection(outcome: OxpImportOutcome) {
    val context = LocalContext.current
    val density = LocalLinkpointLook.current.densityTokens
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("oxp_import_outcome_section"),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        when (outcome) {
            is OxpImportOutcome.Completed -> {
                val primsSegment = if (outcome.linked) {
                    viewerPluralStringResource(
                        "world_oxp_fragment_linked_prims",
                        "%1\$d linked prim",
                        "%1\$d linked prims",
                        outcome.rezzedPrimsCount,
                        outcome.rezzedPrimsCount,
                    )
                } else {
                    viewerPluralStringResource(
                        "world_oxp_fragment_prims",
                        "%1\$d prim",
                        "%1\$d prims",
                        outcome.rezzedPrimsCount,
                        outcome.rezzedPrimsCount,
                    )
                }
                val assetsSegment = viewerPluralStringResource(
                    "world_oxp_fragment_assets",
                    "%1\$d asset",
                    "%1\$d assets",
                    outcome.uploadedAssetsCount,
                    outcome.uploadedAssetsCount,
                )
                val itemsSegment = viewerPluralStringResource(
                    "world_oxp_fragment_items",
                    "%1\$d item",
                    "%1\$d items",
                    outcome.restoredItemsCount,
                    outcome.restoredItemsCount,
                )
                ThemedInlineStatusBanner(
                    message = viewerStringResource(
                        if (outcome.linked) {
                            "world_oxp_import_completed_linked"
                        } else {
                            "world_oxp_import_completed_unlinked"
                        },
                        "Imported %1\$s (%2\$s uploaded, %3\$s restored).",
                        primsSegment,
                        assetsSegment,
                        itemsSegment,
                    ),
                    tone = StatusBadgeTone.POSITIVE,
                    modifier = Modifier.testTag("oxp_import_outcome_banner"),
                )
                if (outcome.warnings.isNotEmpty()) {
                    ThemedInlineStatusBanner(
                        message = outcome.warnings.joinToString(separator = "\n"),
                        tone = StatusBadgeTone.WARNING,
                        modifier = Modifier.testTag("oxp_import_outcome_warnings"),
                    )
                }
            }

            is OxpImportOutcome.Blocked -> {
                val firstBlocker = outcome.preflight.blockers.firstOrNull()
                val msg = if (firstBlocker != null) {
                    oxpPreflightBlockerMessage(firstBlocker)
                } else {
                    stringResource(BuildStudioR.string.world_build_rez_studio_plan_blocker_create_denied)
                }
                ThemedInlineStatusBanner(
                    message = msg,
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("oxp_import_outcome_banner"),
                )
            }

            is OxpImportOutcome.Cancelled -> {
                ThemedInlineStatusBanner(
                    message = viewerStringResource(
                        "world_oxp_import_cancelled_summary",
                        "Import cancelled after %1\$s, %2\$s, and %3\$s.",
                        viewerPluralStringResource(
                            "world_oxp_fragment_prims",
                            "%1\$d prim",
                            "%1\$d prims",
                            outcome.rezzedPrimsCount,
                            outcome.rezzedPrimsCount,
                        ),
                        viewerPluralStringResource(
                            "world_oxp_fragment_uploads",
                            "%1\$d upload",
                            "%1\$d uploads",
                            outcome.uploadedAssetsCount,
                            outcome.uploadedAssetsCount,
                        ),
                        viewerPluralStringResource(
                            "world_oxp_fragment_items",
                            "%1\$d item",
                            "%1\$d items",
                            outcome.restoredItemsCount,
                            outcome.restoredItemsCount,
                        ),
                    ),
                    tone = StatusBadgeTone.WARNING,
                    modifier = Modifier.testTag("oxp_import_outcome_banner"),
                )
            }

            is OxpImportOutcome.Interrupted -> {
                ThemedInlineStatusBanner(
                    message = viewerStringResource(
                        "world_oxp_import_interrupted_summary",
                        "Disconnected after %1\$s, %2\$s, and %3\$s.",
                        viewerPluralStringResource(
                            "world_oxp_fragment_prims",
                            "%1\$d prim",
                            "%1\$d prims",
                            outcome.rezzedPrimsCount,
                            outcome.rezzedPrimsCount,
                        ),
                        viewerPluralStringResource(
                            "world_oxp_fragment_uploads",
                            "%1\$d upload",
                            "%1\$d uploads",
                            outcome.uploadedAssetsCount,
                            outcome.uploadedAssetsCount,
                        ),
                        viewerPluralStringResource(
                            "world_oxp_fragment_items",
                            "%1\$d item",
                            "%1\$d items",
                            outcome.restoredItemsCount,
                            outcome.restoredItemsCount,
                        ),
                    ),
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("oxp_import_outcome_banner"),
                )
            }

            is OxpImportOutcome.Failed -> {
                val detail = outcome.cause.toUserFacingError(context = context, logTag = "OxpImportWizard")
                ThemedInlineStatusBanner(
                    message = viewerPluralStringResource(
                        "world_oxp_import_failed_summary",
                        "Import failed after %1\$d prim: %2\$s",
                        "Import failed after %1\$d prims: %2\$s",
                        outcome.rezzedPrimsCount,
                        outcome.rezzedPrimsCount,
                        detail,
                    ),
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("oxp_import_outcome_banner"),
                )
            }
        }
    }
}

@Composable
fun oxpPreflightBlockerMessage(blocker: StudioPlanPreflightBlocker): String = when (blocker) {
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

fun OxpCodecException.formatLocalized(context: Context): String = when (val f = failure) {
    OxpParseFailure.EmptyArchive -> context.getString(BuildStudioR.string.world_oxp_import_error_empty)

    OxpParseFailure.InvalidZip -> context.getString(BuildStudioR.string.world_oxp_import_error_invalid_zip)

    OxpParseFailure.MissingManifest -> context.getString(BuildStudioR.string.world_oxp_import_error_missing_manifest)

    OxpParseFailure.InvalidManifest -> context.getString(BuildStudioR.string.world_oxp_import_error_invalid_manifest)

    is OxpParseFailure.UnsupportedFormatVersion ->
        context.getString(BuildStudioR.string.world_oxp_import_error_unsupported_version, f.version, f.maxSupportedVersion)

    is OxpParseFailure.TotalSizeLimitExceeded -> {
        val maxMb = (f.maxTotalBytes / (1024L * 1024L)).coerceAtLeast(1L)
        context.getString(ViewerResourceBridge.stringResByName("world_oxp_import_error_too_large", "Archive exceeds this device's %1\$d MB limit."), maxMb)
    }

    is OxpParseFailure.EntrySizeLimitExceeded -> {
        val maxMb = (f.maxEntryBytes / (1024L * 1024L)).coerceAtLeast(1L)
        context.getString(ViewerResourceBridge.stringResByName("world_oxp_import_error_too_large", "Archive exceeds this device's %1\$d MB limit."), maxMb)
    }

    is OxpParseFailure.UnsafeEntryPath,
    is OxpParseFailure.ZipEntryLimitExceeded,
    is OxpParseFailure.PrimLimitExceeded,
    -> context.getString(BuildStudioR.string.world_oxp_import_error_safety_limit)
}

sealed interface OxpUriLoadResult {
    data class Success(
        val archive: OxpArchive,
        val displayName: String,
    ) : OxpUriLoadResult

    data class Error(
        val message: String,
    ) : OxpUriLoadResult
}

suspend fun loadOxpArchiveFromUri(
    context: Context,
    uri: Uri,
    limits: OxpReadLimits = OxpReadLimits(),
    maxBytes: Long = limits.maxTotalUncompressedBytes,
): OxpUriLoadResult {
    val resources = context.resources
    val effectiveLimits = if (maxBytes == limits.maxTotalUncompressedBytes) {
        limits
    } else {
        limits.copy(maxTotalUncompressedBytes = maxBytes)
    }
    return try {
        val (parsed, displayName) = withContext(Dispatchers.IO) {
            val metadata = querySafDocumentMetadata(context, uri)
            val reportedSize = metadata.reportedSize
            if (reportedSize != null && reportedSize > effectiveLimits.maxTotalUncompressedBytes) {
                throw OxpCodecException(
                    OxpParseFailure.TotalSizeLimitExceeded(effectiveLimits.maxTotalUncompressedBytes),
                )
            }
            val archive = context.contentResolver.openInputStream(uri)?.use { raw ->
                BufferedInputStream(
                    BoundedOxpInputStream(raw, effectiveLimits.maxTotalUncompressedBytes),
                    16 * 1024,
                ).use { bounded ->
                    OxpArchiveCodec.read(bounded, limits = effectiveLimits)
                }
            }
            archive to metadata.displayName
        }
        if (parsed == null) {
            OxpUriLoadResult.Error(
                resources.getString(
                    ViewerResourceBridge.stringResByName("world_oxp_import_load_error", "Could not load .oxp archive: %1\$s"),
                    resources.getString(BuildStudioR.string.world_oxp_import_error_open_file),
                ),
            )
        } else {
            OxpUriLoadResult.Success(
                archive = parsed,
                displayName = resolveOxpDisplayName(displayName, parsed.name),
            )
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val detail = if (e is OxpCodecException) {
            e.formatLocalized(context)
        } else {
            e.toUserFacingError(context = context, logTag = "OxpImportWizard")
        }
        OxpUriLoadResult.Error(
            resources.getString(ViewerResourceBridge.stringResByName("world_oxp_import_load_error", "Could not load .oxp archive: %1\$s"), detail),
        )
    }
}

fun resolveOxpDisplayName(displayName: String?, archiveName: String): String {
    if (!displayName.isNullOrBlank()) return displayName
    return if (archiveName.endsWith(".oxp", ignoreCase = true)) archiveName else "$archiveName.oxp"
}

data class SafDocumentMetadata(
    val displayName: String?,
    val reportedSize: Long?,
)

fun querySafDocumentMetadata(context: Context, uri: Uri): SafDocumentMetadata {
    var queriedName: String? = null
    var queriedSize: Long? = null
    val queryResult = runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                    queriedName = cursor.getString(nameIdx)?.trim()
                }
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    val size = cursor.getLong(sizeIdx)
                    if (size >= 0L) {
                        queriedSize = size
                    }
                }
            }
        }
    }
    val err = queryResult.exceptionOrNull()
    if (err is CancellationException) {
        throw err
    }
    val fallbackName = queriedName?.takeIf { it.isNotEmpty() }
        ?: uri.lastPathSegment?.substringAfterLast('/')?.trim()?.takeIf { it.isNotEmpty() }
    return SafDocumentMetadata(
        displayName = fallbackName,
        reportedSize = queriedSize,
    )
}

/**
 * [FilterInputStream] enforcing a strict byte ceiling on compressed SAF archive reads so
 * unbounded or virtual provider streams cannot exhaust JVM heap before ZIP parsing finishes.
 */
class BoundedOxpInputStream(
    input: InputStream,
    private val maxBytes: Long,
) : FilterInputStream(input) {
    private var bytesRead: Long = 0L

    override fun read(): Int {
        val b = super.read()
        if (b >= 0) {
            advance(1L)
        }
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val count = super.read(b, off, len)
        if (count > 0) {
            advance(count.toLong())
        }
        return count
    }

    override fun skip(n: Long): Long {
        val skipped = super.skip(n)
        if (skipped > 0L) {
            advance(skipped)
        }
        return skipped
    }

    private fun advance(delta: Long) {
        bytesRead += delta
        if (bytesRead > maxBytes) {
            throw OxpCodecException(OxpParseFailure.TotalSizeLimitExceeded(maxBytes))
        }
    }
}

private class OxpQuoteRequestKey(
    val archive: OxpArchive?,
    val uploadBundledAssets: Boolean,
    val restoreScriptsAndNotecards: Boolean,
    val connectionState: ConnectionState,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OxpQuoteRequestKey) return false
        return archive === other.archive &&
            uploadBundledAssets == other.uploadBundledAssets &&
            restoreScriptsAndNotecards == other.restoreScriptsAndNotecards &&
            connectionState == other.connectionState
    }

    override fun hashCode(): Int {
        var result = System.identityHashCode(archive)
        result = 31 * result + uploadBundledAssets.hashCode()
        result = 31 * result + restoreScriptsAndNotecards.hashCode()
        result = 31 * result + connectionState.hashCode()
        return result
    }
}
