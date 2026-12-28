package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.themedBorder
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
    val sheetSubtitle = stringResource(R.string.contact_sheet_subtitle, preset.label, studioBackdrop.label)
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
        compactHeightScrollAdaptive = false,
        headerFocusRequester = headerFocusRequester,
        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
        scrimTestTag = "contact_sheet_backdrop",
    ) {
        val sheetSpec = LocalAdaptiveSheetSpec.current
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
                        modifier = Modifier.focusRequester(headerFocusRequester),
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
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                if (sheetSpec.twoColumn) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.sectionSpacing),
                        verticalAlignment = Alignment.Top,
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
                            onTileTap = { idx ->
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
                            },
                            onRetakeTile = { idx ->
                                swapSourceIndex = null
                                onRetakeTile(idx)
                            },
                            onToggleSwapTile = { idx ->
                                swapSourceIndex = if (swapSourceIndex == idx) null else idx
                                performHaptic(HapticEffect.CONFIRM)
                            },
                            modifier = Modifier.weight(1.1f),
                        )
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
                        onTileTap = { idx ->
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
                        },
                        onRetakeTile = { idx ->
                            swapSourceIndex = null
                            onRetakeTile(idx)
                        },
                        onToggleSwapTile = { idx ->
                            swapSourceIndex = if (swapSourceIndex == idx) null else idx
                            performHaptic(HapticEffect.CONFIRM)
                        },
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
                                        val sheetDesc = "${preset.label} · ${studioBackdrop.label}"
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

@Composable
private fun ContactSheetControlsPanel(
    preset: TurnaroundPreset,
    tiles: List<ContactSheetTile>,
    showAngleLabels: Boolean,
    transparentCutout: Boolean,
    chromaKeyAvailable: Boolean,
    includePostcardFooter: Boolean,
    swapSourceIndex: Int?,
    inlineStatus: String?,
    inlineStatusIsError: Boolean,
    controlsEnabled: Boolean,
    onSelectPreset: (TurnaroundPreset) -> Unit,
    onShowAngleLabelsChange: (Boolean) -> Unit,
    onTransparentCutoutChange: (Boolean) -> Unit,
    onIncludePostcardFooterChange: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    if (swapSourceIndex != null) {
        val swapLabel = tiles.getOrNull(swapSourceIndex)?.label.orEmpty()
        Text(
            text = stringResource(R.string.contact_sheet_swap_pick_prompt, swapLabel),
            style = MaterialTheme.typography.bodySmall,
            color = cs.primary,
            modifier = Modifier.testTag("contact_sheet_swap_prompt"),
        )
    }

    // Segmented grid layout chips: 2x2 Grid | 3x2 Vendor | 4x2 360°
    ContactSheetGridSelectorRow(
        selectedPreset = preset,
        enabled = controlsEnabled,
        onSelectPreset = onSelectPreset,
    )

    // Rounded surface card with styling switches
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = MaterialTheme.shapes.medium,
        containerColor = cs.surfaceContainerLow,
        borderColor = cs.outlineVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            ThemedSwitchRow(
                title = stringResource(R.string.contact_sheet_switch_angle_labels),
                checked = showAngleLabels,
                enabled = controlsEnabled,
                onCheckedChange = onShowAngleLabelsChange,
                modifier = Modifier.testTag("contact_sheet_switch_angle_labels"),
            )
            ThemedHorizontalDivider()
            ThemedSwitchRow(
                title = stringResource(R.string.contact_sheet_switch_transparent_cutout),
                summary = if (chromaKeyAvailable) {
                    null
                } else {
                    stringResource(R.string.contact_sheet_switch_transparent_cutout_hint)
                },
                checked = chromaKeyAvailable && transparentCutout,
                enabled = controlsEnabled && chromaKeyAvailable,
                onCheckedChange = onTransparentCutoutChange,
                modifier = Modifier.testTag("contact_sheet_switch_transparent_cutout"),
            )
            ThemedHorizontalDivider()
            ThemedSwitchRow(
                title = stringResource(R.string.contact_sheet_switch_postcard_footer),
                checked = includePostcardFooter,
                enabled = controlsEnabled,
                onCheckedChange = onIncludePostcardFooterChange,
                modifier = Modifier.testTag("contact_sheet_switch_postcard_footer"),
            )
        }
    }

    if (!inlineStatus.isNullOrBlank()) {
        Text(
            text = inlineStatus,
            style = MaterialTheme.typography.bodySmall,
            color = if (inlineStatusIsError) cs.error else cs.primary,
            modifier = Modifier
                .fillMaxWidth()
                .linkpointPoliteStatus()
                .testTag("contact_sheet_inline_status"),
        )
    }
}

@Composable
private fun ContactSheetGridPreview(
    tiles: List<ContactSheetTile>,
    preset: TurnaroundPreset,
    studioBackdrop: StudioBackdropMode,
    showAngleLabels: Boolean,
    selectedTileIndex: Int,
    swapSourceIndex: Int?,
    retakingTileIndex: Int?,
    controlsEnabled: Boolean,
    onTileTap: (Int) -> Unit,
    onRetakeTile: (Int) -> Unit,
    onToggleSwapTile: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = LocalLinkpointDensity.current
    val cols = preset.columns.coerceAtLeast(1)
    val rows = preset.rows.coerceAtLeast(1)
    val backdropColor = if (studioBackdrop.overridesWorldSky) {
        Color(studioBackdrop.clearR, studioBackdrop.clearG, studioBackdrop.clearB)
    } else {
        cs.surfaceContainerHighest
    }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = MaterialTheme.shapes.medium,
        containerColor = backdropColor,
        borderColor = cs.outlineVariant,
        modifier = modifier
            .fillMaxWidth()
            .testTag("contact_sheet_grid"),
    ) {
        val gridGap = densityTokens.microSpacing / 2
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(gridGap),
        ) {
            for (r in 0 until rows) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gridGap),
                ) {
                    for (c in 0 until cols) {
                        val slotIndex = r * cols + c
                        val tile = tiles.getOrNull(slotIndex)
                        val isSelected = tile != null && slotIndex == selectedTileIndex
                        val isSwapSource = tile != null && slotIndex == swapSourceIndex
                        val isRetakingThis = retakingTileIndex == slotIndex
                        val cellModifier = Modifier
                            .weight(1f)
                            .aspectRatio(0.82f)
                            .background(backdropColor)
                            .then(
                                if (isSelected || isSwapSource) {
                                    Modifier.themedBorder(
                                        width = 2.dp,
                                        color = if (isSwapSource) cs.tertiary else cs.primaryContainer,
                                        shape = MaterialTheme.shapes.extraSmall,
                                    )
                                } else {
                                    Modifier
                                },
                            )
                            .clickable(enabled = tile != null && controlsEnabled) {
                                onTileTap(slotIndex)
                            }
                            .testTag("contact_sheet_tile_$slotIndex")

                        Box(modifier = cellModifier) {
                            if (tile != null && !tile.bitmap.isRecycled) {
                                val imageBitmap = remember(tile.bitmap) { tile.bitmap.asImageBitmap() }
                                Image(
                                    bitmap = imageBitmap,
                                    contentDescription = tile.label,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = stringResource(R.string.contact_sheet_empty_slot),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                            }

                            if (showAngleLabels && tile != null) {
                                val badgeAlignment = if (c == cols - 1 && cols > 1) {
                                    Alignment.TopEnd
                                } else {
                                    Alignment.TopStart
                                }
                                ThemedSurface(
                                    role = ThemedSurfaceRole.BADGE,
                                    shape = MaterialTheme.shapes.extraSmall,
                                    containerColor = if (isSelected) {
                                        cs.primaryContainer
                                    } else {
                                        cs.hudOverlaySurface(look)
                                    },
                                    useDefaultBorder = false,
                                    modifier = Modifier
                                        .align(badgeAlignment)
                                        .padding(densityTokens.microSpacing)
                                        .testTag("contact_sheet_tile_label_$slotIndex"),
                                ) {
                                    Text(
                                        text = tile.label,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = if (isSelected) cs.onPrimaryContainer else cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(
                                            horizontal = densityTokens.hudChipHorizontalPadding,
                                            vertical = 2.dp,
                                        ),
                                    )
                                }
                            }

                            if (isRetakingThis) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(cs.hudOverlaySurface(look)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    LinkpointLoadingState(
                                        layout = LinkpointLoadingLayout.Inline,
                                        size = 24.dp,
                                    )
                                }
                            } else if (isSelected) {
                                Row(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(
                                            horizontal = densityTokens.microSpacing,
                                            vertical = densityTokens.compactSpacing,
                                        ),
                                    horizontalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    ThemedSurface(
                                        onClick = { if (controlsEnabled) onRetakeTile(slotIndex) },
                                        enabled = controlsEnabled,
                                        role = ThemedSurfaceRole.BADGE,
                                        shape = CircleShape,
                                        containerColor = cs.hudOverlaySurface(look),
                                        borderColor = cs.primaryContainer,
                                        modifier = Modifier.testTag("contact_sheet_retake_tile_$slotIndex"),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(
                                                horizontal = densityTokens.compactSpacing,
                                                vertical = densityTokens.microSpacing,
                                            ),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(densityTokens.hudChipIconGap),
                                        ) {
                                            Icon(
                                                imageVector = LinkpointIcons.Action.Refresh,
                                                contentDescription = null,
                                                tint = cs.primaryContainer,
                                                modifier = Modifier.size(14.dp),
                                            )
                                            Text(
                                                text = stringResource(R.string.contact_sheet_retake_angle),
                                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                color = cs.onSurface,
                                                maxLines = 1,
                                            )
                                        }
                                    }

                                    if (tiles.size > 1) {
                                        ThemedSurface(
                                            onClick = { if (controlsEnabled) onToggleSwapTile(slotIndex) },
                                            enabled = controlsEnabled,
                                            role = ThemedSurfaceRole.BADGE,
                                            shape = CircleShape,
                                            containerColor = if (isSwapSource) {
                                                cs.tertiaryContainer
                                            } else {
                                                cs.hudOverlaySurface(look)
                                            },
                                            borderColor = cs.outlineVariant,
                                            modifier = Modifier.testTag("contact_sheet_swap_tile_$slotIndex"),
                                        ) {
                                            Icon(
                                                imageVector = LinkpointIcons.Action.MoveObject,
                                                contentDescription = stringResource(R.string.contact_sheet_swap_angle),
                                                tint = if (isSwapSource) cs.onTertiaryContainer else cs.onSurface,
                                                modifier = Modifier
                                                    .padding(densityTokens.microSpacing)
                                                    .size(14.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContactSheetGridSelectorRow(
    selectedPreset: TurnaroundPreset,
    enabled: Boolean,
    onSelectPreset: (TurnaroundPreset) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointDensity.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
    ) {
        for (preset in TurnaroundPreset.entries) {
            val isSelected = preset == selectedPreset
            val labelRes = when (preset) {
                TurnaroundPreset.LOOKBOOK_4 -> R.string.contact_sheet_grid_2x2
                TurnaroundPreset.VENDOR_6 -> R.string.contact_sheet_grid_3x2
                TurnaroundPreset.ORBIT_360_8 -> R.string.contact_sheet_grid_4x2
            }
            ThemedSurface(
                onClick = { if (enabled) onSelectPreset(preset) },
                enabled = enabled,
                role = ThemedSurfaceRole.TILE,
                shape = CircleShape,
                containerColor = if (isSelected) {
                    cs.subtleContainerTint(ContainerTone.PRIMARY)
                } else {
                    cs.surfaceContainerHigh
                },
                borderColor = if (isSelected) cs.primaryContainer else cs.outlineVariant,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics { selected = isSelected }
                    .testTag("contact_sheet_grid_${preset.name.lowercase()}"),
            ) {
                Box(
                    modifier = Modifier.padding(
                        horizontal = densityTokens.compactSpacing,
                        vertical = densityTokens.rowVerticalPadding,
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(labelRes),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        ),
                        color = if (isSelected) cs.primary else cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
