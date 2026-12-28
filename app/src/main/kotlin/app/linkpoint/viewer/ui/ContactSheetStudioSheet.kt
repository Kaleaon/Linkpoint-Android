package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.linkpointFocusableHeader
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.world.ContactSheetComposer
import app.linkpoint.viewer.world.ContactSheetOptions
import app.linkpoint.viewer.world.ContactSheetTile
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotFramingMode
import app.linkpoint.viewer.world.SnapshotMetadata
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Interactive dark-mode Contact Sheet Studio bottom sheet for reviewing, retaking, reordering,
 * styling, and exporting multi-angle turnaround captures.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactSheetStudioSheet(
    host: ViewerHost,
    tiles: List<ContactSheetTile>,
    preset: TurnaroundPreset,
    studioBackdrop: StudioBackdropMode,
    snapshotMetadata: SnapshotMetadata? = null,
    selectedFormat: SnapshotFormat = SnapshotFormat.PNG,
    retakingTileIndex: Int? = null,
    onSelectGridPreset: (TurnaroundPreset) -> Unit = {},
    onRetakeTile: (Int) -> Unit = {},
    onSwapTiles: (Int, Int) -> Unit = { _, _ -> },
    onDismiss: () -> Unit,
    onStatusMessage: (String) -> Unit = {},
    onCanDismissChange: (Boolean) -> Unit = {},
    quoteProviderOverride: (suspend (String, String) -> AssetUploadQuote)? = null,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = LocalLinkpointDensity.current
    val scope = rememberCoroutineScope()
    val performHaptic = rememberHapticPerformer()

    val connState by host.session.state.collectAsStateWithLifecycle()
    val caps by host.session.capabilities.collectAsStateWithLifecycle()
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val batterySaverEnabled by host.batterySaverEnabled.collectAsStateWithLifecycle()
    val powerTelemetry by host.displayPowerMonitor.telemetry.collectAsStateWithLifecycle()
    val effectiveBatterySaver = SharedFramePacingCoordinator.resolveEffectiveBatterySaver(
        batterySaverEnabled = batterySaverEnabled,
        telemetry = powerTelemetry,
    )
    val thermalProtectionActive =
        powerTelemetry.powerState.isSevereThermal || powerTelemetry.powerState.isThermalProtectionActive

    var selectedTileIndex by remember(tiles.size) {
        mutableIntStateOf(if (tiles.size > 2) 2 else 0)
    }
    var swapSourceIndex by remember { mutableStateOf<Int?>(null) }
    var showAngleLabels by remember { mutableStateOf(true) }
    var transparentCutout by remember(studioBackdrop) {
        mutableStateOf(studioBackdrop == StudioBackdropMode.CHROMA_GREEN)
    }
    var includePostcardFooter by remember { mutableStateOf(true) }
    var savingSheet by remember { mutableStateOf(false) }
    var savingFrames by remember { mutableStateOf(false) }
    var uploadState by remember { mutableStateOf<SnapshotUploadState>(SnapshotUploadState.Idle) }
    var inlineStatus by remember { mutableStateOf<String?>(null) }
    var inlineStatusIsError by remember { mutableStateOf(false) }
    var activeUploadJob by remember { mutableStateOf<Job?>(null) }

    val chromaKeyAvailable = studioBackdrop == StudioBackdropMode.CHROMA_GREEN
    val effectiveCutout = chromaKeyAvailable && transparentCutout
    val effectiveFormat = remember(
        selectedFormat,
        effectiveCutout,
        deviceTier,
        effectiveBatterySaver,
        thermalProtectionActive,
    ) {
        if (effectiveCutout) {
            SnapshotFormat.PNG
        } else {
            SnapshotCapture.clampFormatForDevice(
                format = selectedFormat,
                deviceTier = deviceTier,
                batterySaverEnabled = effectiveBatterySaver,
                thermalProtectionActive = thermalProtectionActive,
            )
        }
    }

    val isUploading = uploadState is SnapshotUploadState.EncodingAndQuoting ||
        uploadState is SnapshotUploadState.Uploading
    val isRetaking = retakingTileIndex != null
    val isBusy = savingSheet || savingFrames || isUploading || isRetaking
    val canDismiss = uploadState !is SnapshotUploadState.Uploading && !savingSheet && !savingFrames

    LaunchedEffect(canDismiss) {
        onCanDismissChange(canDismiss)
    }

    LaunchedEffect(tiles.size) {
        if (selectedTileIndex >= tiles.size && tiles.isNotEmpty()) {
            selectedTileIndex = tiles.lastIndex
        }
        val currentSwap = swapSourceIndex
        if (currentSwap != null && currentSwap >= tiles.size) {
            swapSourceIndex = null
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            activeUploadJob?.cancel()
            activeUploadJob = null
        }
    }

    val captureAnchor = remember(tiles.firstOrNull()?.bitmap) {
        captureSnapshotAnchor(host.session)
    }
    val resolvedMetadata = remember(snapshotMetadata, captureAnchor, host.session.selfName) {
        snapshotMetadata ?: SnapshotMetadata(
            regionName = captureAnchor.regionName,
            parcelName = captureAnchor.parcelName,
            x = captureAnchor.x,
            y = captureAnchor.y,
            z = captureAnchor.z,
            gridX = captureAnchor.gridX,
            gridY = captureAnchor.gridY,
            photographerName = host.session.selfName,
            includeLocation = true,
            includePhotographer = false,
            capturedAt = captureAnchor.capturedAt,
        )
    }

    val options = remember(
        preset,
        showAngleLabels,
        effectiveCutout,
        includePostcardFooter,
        studioBackdrop,
    ) {
        ContactSheetOptions(
            preset = preset,
            showAngleLabels = showAngleLabels,
            transparentCutout = effectiveCutout,
            includePostcardFooter = includePostcardFooter,
            studioBackdrop = studioBackdrop,
        )
    }

    val isConnected = connState == ConnectionState.CONNECTED
    val hasUploadCap = quoteProviderOverride != null || (isConnected && !caps["NewFileAgentInventory"].isNullOrBlank())
    val sheetTitle = stringResource(R.string.contact_sheet_title)
    val sheetSubtitle = stringResource(
        R.string.contact_sheet_subtitle,
        stringResource(preset.labelRes()),
        stringResource(studioBackdrop.labelRes()),
    )
    val headerFocusRequester = remember { FocusRequester() }

    val dismissSheet = {
        activeUploadJob?.cancel()
        activeUploadJob = null
        onDismiss()
    }

    ThemedBottomSheet(
        onDismissRequest = dismissSheet,
        paneTitleText = sheetTitle,
        modifier = modifier.testTag("contact_sheet_studio"),
        canDismiss = canDismiss,
        delegateHeaderFocus = true,
        compactHeightScrollAdaptive = true,
        headerFocusRequester = headerFocusRequester,
        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
        scrimTestTag = "contact_sheet_backdrop",
    ) {
        val sheetSpec = LocalAdaptiveSheetSpec.current
        val useCompactUnifiedScroll = LocalCompactChromeUnifiedScroll.current
        val bodyScrollState = rememberScrollState()
        Column(
            modifier = Modifier.fillMaxWidth(),
        ) {
            // Header row: Title + Subtitle + Close icon button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = densityTokens.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = sheetTitle,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.linkpointFocusableHeader(headerFocusRequester),
                    )
                    Text(
                        text = sheetSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("contact_sheet_subtitle"),
                    )
                }
                ThemedIconButton(
                    onClick = dismissSheet,
                    enabled = canDismiss,
                    modifier = Modifier.testTag("contact_sheet_close"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = cs.onSurfaceVariant,
                    )
                }
            }

            // Scrollable studio canvas, grid layout chips, and toggles
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (!useCompactUnifiedScroll) {
                            Modifier
                                .weight(1f, fill = false)
                                .verticalScroll(bodyScrollState)
                        } else {
                            Modifier
                        },
                    ),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                val handleTileTap: (Int) -> Unit = { idx ->
                    val pendingSwap = swapSourceIndex
                    if (pendingSwap != null) {
                        if (pendingSwap != idx) {
                            onSwapTiles(pendingSwap, idx)
                            selectedTileIndex = idx
                            performHaptic(HapticEffect.CONFIRM)
                        }
                        swapSourceIndex = null
                    } else {
                        selectedTileIndex = idx
                        performHaptic(HapticEffect.CONFIRM)
                    }
                }
                val handleRetakeTile: (Int) -> Unit = { idx ->
                    swapSourceIndex = null
                    onRetakeTile(idx)
                }
                val handleToggleSwapTile: (Int) -> Unit = { idx ->
                    swapSourceIndex = if (swapSourceIndex == idx) null else idx
                    performHaptic(HapticEffect.CONFIRM)
                }
                if (sheetSpec.twoColumn) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.sectionSpacing),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(
                            modifier = Modifier.weight(1.1f),
                            verticalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
                        ) {
                            ContactSheetGridPreview(
                                tiles = tiles,
                                preset = preset,
                                studioBackdrop = studioBackdrop,
                                showAngleLabels = showAngleLabels,
                                selectedTileIndex = selectedTileIndex,
                                swapSourceIndex = swapSourceIndex,
                                retakingTileIndex = retakingTileIndex,
                                controlsEnabled = !isBusy,
                                onTileTap = handleTileTap,
                            )
                            ContactSheetSelectedTileActionBar(
                                tiles = tiles,
                                selectedTileIndex = selectedTileIndex,
                                swapSourceIndex = swapSourceIndex,
                                retakingTileIndex = retakingTileIndex,
                                controlsEnabled = !isBusy,
                                onRetakeTile = handleRetakeTile,
                                onToggleSwapTile = handleToggleSwapTile,
                            )
                        }
                        Column(
                            modifier = Modifier.weight(0.9f),
                            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        ) {
                            ContactSheetControlsPanel(
                                preset = preset,
                                tiles = tiles,
                                showAngleLabels = showAngleLabels,
                                transparentCutout = transparentCutout,
                                chromaKeyAvailable = chromaKeyAvailable,
                                includePostcardFooter = includePostcardFooter,
                                swapSourceIndex = swapSourceIndex,
                                inlineStatus = inlineStatus,
                                inlineStatusIsError = inlineStatusIsError,
                                controlsEnabled = !isBusy,
                                onSelectPreset = { next ->
                                    swapSourceIndex = null
                                    onSelectGridPreset(next)
                                },
                                onShowAngleLabelsChange = { showAngleLabels = it },
                                onTransparentCutoutChange = { transparentCutout = it },
                                onIncludePostcardFooterChange = { includePostcardFooter = it },
                            )
                        }
                    }
                } else {
                    ContactSheetGridPreview(
                        tiles = tiles,
                        preset = preset,
                        studioBackdrop = studioBackdrop,
                        showAngleLabels = showAngleLabels,
                        selectedTileIndex = selectedTileIndex,
                        swapSourceIndex = swapSourceIndex,
                        retakingTileIndex = retakingTileIndex,
                        controlsEnabled = !isBusy,
                        onTileTap = handleTileTap,
                    )
                    ContactSheetSelectedTileActionBar(
                        tiles = tiles,
                        selectedTileIndex = selectedTileIndex,
                        swapSourceIndex = swapSourceIndex,
                        retakingTileIndex = retakingTileIndex,
                        controlsEnabled = !isBusy,
                        onRetakeTile = handleRetakeTile,
                        onToggleSwapTile = handleToggleSwapTile,
                    )
                    ContactSheetControlsPanel(
                        preset = preset,
                        tiles = tiles,
                        showAngleLabels = showAngleLabels,
                        transparentCutout = transparentCutout,
                        chromaKeyAvailable = chromaKeyAvailable,
                        includePostcardFooter = includePostcardFooter,
                        swapSourceIndex = swapSourceIndex,
                        inlineStatus = inlineStatus,
                        inlineStatusIsError = inlineStatusIsError,
                        controlsEnabled = !isBusy,
                        onSelectPreset = { next ->
                            swapSourceIndex = null
                            onSelectGridPreset(next)
                        },
                        onShowAngleLabelsChange = { showAngleLabels = it },
                        onTransparentCutoutChange = { transparentCutout = it },
                        onIncludePostcardFooterChange = { includePostcardFooter = it },
                    )
                }
            }

            // Pinned bottom export action bar
            ThemedHorizontalDivider(
                modifier = Modifier.padding(vertical = densityTokens.listSpacing),
            )

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
            ) {
                ThemedFlowActionRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = densityTokens.listSpacing,
                    verticalSpacing = densityTokens.compactSpacing,
                ) {
                    ThemedButton(
                        onClick = {
                            if (isBusy || tiles.isEmpty()) return@ThemedButton
                            savingSheet = true
                            inlineStatus = null
                            inlineStatusIsError = false
                            scope.launch {
                                try {
                                    val saved = ContactSheetComposer.saveContactSheetToDevice(
                                        context = ctx,
                                        tiles = tiles,
                                        options = options,
                                        format = effectiveFormat,
                                        fileNamePrefix = "Linkpoint_Turnaround_Sheet",
                                        metadata = resolvedMetadata,
                                        deviceTier = deviceTier,
                                        batterySaverEnabled = effectiveBatterySaver,
                                        thermalProtectionActive = thermalProtectionActive,
                                    )
                                    if (saved != null) {
                                        val msg = ctx.getString(R.string.contact_sheet_status_saved_sheet, saved)
                                        performHaptic(HapticEffect.CONFIRM)
                                        inlineStatus = msg
                                        inlineStatusIsError = false
                                        onStatusMessage(msg)
                                    } else {
                                        val msg = ctx.getString(R.string.contact_sheet_status_save_failed)
                                        performHaptic(HapticEffect.REJECT)
                                        inlineStatus = msg
                                        inlineStatusIsError = true
                                        onStatusMessage(msg)
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    val msg = e.toUserFacingError(
                                        context = ctx,
                                        fallbackResId = R.string.contact_sheet_status_save_failed,
                                        logTag = "ContactSheetSave",
                                    )
                                    performHaptic(HapticEffect.REJECT)
                                    inlineStatus = msg
                                    inlineStatusIsError = true
                                    onStatusMessage(msg)
                                } finally {
                                    savingSheet = false
                                }
                            }
                        },
                        variant = ThemedButtonVariant.PRIMARY,
                        enabled = !isBusy && tiles.isNotEmpty(),
                        shape = MaterialTheme.shapes.large,
                        contentPadding = PaddingValues(
                            horizontal = densityTokens.cardPadding,
                            vertical = densityTokens.listSpacing,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("contact_sheet_save_sheet"),
                    ) {
                        Text(
                            text = if (savingSheet) {
                                stringResource(R.string.contact_sheet_action_saving_sheet)
                            } else {
                                stringResource(R.string.contact_sheet_action_save_sheet)
                            },
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    ThemedButton(
                        onClick = {
                            if (isBusy || tiles.isEmpty()) return@ThemedButton
                            savingFrames = true
                            inlineStatus = null
                            inlineStatusIsError = false
                            scope.launch {
                                try {
                                    val savedFrames = ContactSheetComposer.saveAllFramesToDevice(
                                        context = ctx,
                                        tiles = tiles,
                                        options = options,
                                        format = effectiveFormat,
                                        fileNamePrefix = "Linkpoint_Turnaround",
                                        metadata = resolvedMetadata,
                                        deviceTier = deviceTier,
                                        batterySaverEnabled = effectiveBatterySaver,
                                        thermalProtectionActive = thermalProtectionActive,
                                    )
                                    if (savedFrames.isNotEmpty()) {
                                        val msg = ctx.getString(
                                            R.string.contact_sheet_status_saved_frames,
                                            savedFrames.size,
                                        )
                                        performHaptic(HapticEffect.CONFIRM)
                                        inlineStatus = msg
                                        inlineStatusIsError = false
                                        onStatusMessage(msg)
                                    } else {
                                        val msg = ctx.getString(R.string.contact_sheet_status_save_failed)
                                        performHaptic(HapticEffect.REJECT)
                                        inlineStatus = msg
                                        inlineStatusIsError = true
                                        onStatusMessage(msg)
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    val msg = e.toUserFacingError(
                                        context = ctx,
                                        fallbackResId = R.string.contact_sheet_status_save_failed,
                                        logTag = "ContactSheetSaveAll",
                                    )
                                    performHaptic(HapticEffect.REJECT)
                                    inlineStatus = msg
                                    inlineStatusIsError = true
                                    onStatusMessage(msg)
                                } finally {
                                    savingFrames = false
                                }
                            }
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        enabled = !isBusy && tiles.isNotEmpty(),
                        shape = MaterialTheme.shapes.large,
                        contentPadding = PaddingValues(
                            horizontal = densityTokens.cardPadding,
                            vertical = densityTokens.listSpacing,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("contact_sheet_save_all_frames"),
                    ) {
                        Text(
                            text = if (savingFrames) {
                                stringResource(R.string.contact_sheet_action_saving_frames)
                            } else {
                                stringResource(R.string.contact_sheet_action_save_all_frames, tiles.size)
                            },
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    val quoted = uploadState as? SnapshotUploadState.Quoted
                    ThemedButton(
                        onClick = {
                            if (isBusy || tiles.isEmpty()) return@ThemedButton
                            if (!hasUploadCap) {
                                val msg = ctx.getString(R.string.contact_sheet_status_upload_unavailable)
                                performHaptic(HapticEffect.REJECT)
                                inlineStatus = msg
                                inlineStatusIsError = true
                                onStatusMessage(msg)
                                return@ThemedButton
                            }
                            if (quoted != null) {
                                uploadState = SnapshotUploadState.Uploading
                                inlineStatus = null
                                inlineStatusIsError = false
                                activeUploadJob = scope.launch {
                                    val result = confirmSnapshotUpload(
                                        quoted = quoted,
                                        confirmUpload = { quote, bytes ->
                                            host.session.confirmAssetUpload(quote, bytes)
                                        },
                                        unknownError = ctx.getString(R.string.phototools_error_unknown),
                                        mapError = { err ->
                                            err.toUserFacingError(
                                                context = ctx,
                                                fallbackResId = R.string.phototools_error_unknown,
                                                logTag = "ContactSheetUpload",
                                            )
                                        },
                                    )
                                    uploadState = result
                                    when (result) {
                                        is SnapshotUploadState.Uploaded -> {
                                            val msg = ctx.getString(R.string.contact_sheet_status_uploaded_sl)
                                            performHaptic(HapticEffect.CONFIRM)
                                            inlineStatus = msg
                                            inlineStatusIsError = false
                                            onStatusMessage(msg)
                                        }

                                        is SnapshotUploadState.Failed -> {
                                            performHaptic(HapticEffect.REJECT)
                                            inlineStatus = result.message
                                            inlineStatusIsError = true
                                            onStatusMessage(result.message)
                                        }

                                        else -> Unit
                                    }
                                }
                            } else {
                                uploadState = SnapshotUploadState.EncodingAndQuoting
                                inlineStatus = null
                                inlineStatusIsError = false
                                activeUploadJob = scope.launch {
                                    val maxEdge = ContactSheetComposer.resolveMaxSheetLongEdgePx(
                                        deviceTier = deviceTier,
                                        batterySaverEnabled = effectiveBatterySaver,
                                        thermalProtectionActive = thermalProtectionActive,
                                    )
                                    val composed = withContext(Dispatchers.Default) {
                                        ContactSheetComposer.composeContactSheet(
                                            tiles = tiles,
                                            options = options,
                                            metadata = resolvedMetadata,
                                            maxOutputLongEdgePx = maxEdge,
                                        )
                                    }
                                    if (composed == null) {
                                        val msg = ctx.getString(R.string.contact_sheet_status_save_failed)
                                        uploadState = SnapshotUploadState.Failed(msg)
                                        inlineStatus = msg
                                        inlineStatusIsError = true
                                        return@launch
                                    }
                                    try {
                                        val sheetName = "${SnapshotCapture.defaultSnapshotName()} Contact Sheet"
                                        val sheetDesc = ctx.getString(
                                            R.string.contact_sheet_subtitle,
                                            ctx.getString(preset.labelRes()),
                                            ctx.getString(studioBackdrop.labelRes()),
                                        )
                                        val result = requestSnapshotQuoteAndEncode(
                                            name = sheetName,
                                            description = sheetDesc,
                                            encodeJ2k = {
                                                SnapshotCapture.encodeBitmapToJ2c(
                                                    bitmap = composed,
                                                    resolution = SnapshotResolution.NATIVE,
                                                    framingMode = SnapshotFramingMode.FIT,
                                                    deviceTier = deviceTier,
                                                    customSize = null,
                                                )
                                            },
                                            requestQuote = { name, desc ->
                                                if (quoteProviderOverride != null) {
                                                    quoteProviderOverride(name, desc)
                                                } else {
                                                    host.session.requestSnapshotUploadQuote(
                                                        name = name,
                                                        description = desc,
                                                    )
                                                }
                                            },
                                            unknownError = ctx.getString(R.string.phototools_error_unknown),
                                            mapError = { err ->
                                                err.toUserFacingError(
                                                    context = ctx,
                                                    fallbackResId = R.string.phototools_error_unknown,
                                                    logTag = "ContactSheetUpload",
                                                )
                                            },
                                        )
                                        uploadState = result
                                        if (result is SnapshotUploadState.Failed) {
                                            performHaptic(HapticEffect.REJECT)
                                            inlineStatus = result.message
                                            inlineStatusIsError = true
                                        }
                                    } finally {
                                        if (!composed.isRecycled) {
                                            composed.recycle()
                                        }
                                    }
                                }
                            }
                        },
                        variant = ThemedButtonVariant.TEXT,
                        enabled = !isBusy && tiles.isNotEmpty(),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("contact_sheet_upload_sl"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.System.CloudUpload,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(densityTokens.compactSpacing))
                        Text(
                            text = when (val st = uploadState) {
                                is SnapshotUploadState.EncodingAndQuoting ->
                                    stringResource(R.string.snapshot_preview_quoting)

                                is SnapshotUploadState.Uploading ->
                                    stringResource(R.string.phototools_action_uploading)

                                is SnapshotUploadState.Quoted ->
                                    stringResource(R.string.contact_sheet_action_confirm_upload_sl, st.quote.uploadPrice)

                                else -> stringResource(R.string.contact_sheet_action_upload_sl)
                            },
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}
