package app.linkpoint.viewer.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.audio.AudioUploadTranscoder
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.MeshLodTier
import app.linkpoint.core.scene.MeshUploadOptions
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.AndroidVorbisAudioTranscoder
import app.linkpoint.viewer.security.findActivity
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.PredictiveBackSheetContainer
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.effectiveResponsiveMaxWidth
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.world.ArSpatialSubjectAdapter
import kotlinx.coroutines.flow.drop
import java.util.UUID

/**
 * Full Local Asset Upload Studio supporting on-device encoding and two-step server fee quotes:
 * - **3D Meshes**: Collada (`.dae`) → glTF 2.0 (`.glb`) → Multi-LOD `LLMesh` (`high`, `medium`,
 *   `low`, `lowest`, `physics_convex`) + `asset_resources`.
 * - **Images / Textures**: Photo Picker / Document Picker → pure-Kotlin JPEG2000 `.j2c` (`<= 1024 px`
 *   power-of-two, lossless alpha).
 * - **Animations**: `.bvh` → SL binary `.anim` v1.0 with priority and loop settings (60s max).
 * - **Sounds**: `.wav` → 44.1 kHz mono Ogg Vorbis via bundled native `libvorbisenc` (30s max).
 * - **PBR Materials**: glTF 2.0 PBR material JSON (`AT_MATERIAL = 57`).
 * - **Notecards & LSL Scripts**: `.txt` and `.lsl` UTF-8 assets.
 */
private const val UPLOAD_CAMERA_ACTION_CAPTURE = "capture_camera"
private const val UPLOAD_CAMERA_ACTION_SCAN_PBR = "scan_pbr_material"

/**
 * Returns `true` when [AssetUploadScreen] is leaving composition due to a true exit
 * (explicit close/navigation, finishing Activity, or non-Activity host) rather than
 * Activity recreation from a configuration change or background destruction.
 */
internal fun shouldDisposeBulkUploadControllerOnDispose(
    activity: Activity?,
    lifecycleState: Lifecycle.State,
): Boolean = activity == null ||
    activity.isFinishing ||
    (!activity.isChangingConfigurations && lifecycleState.isAtLeast(Lifecycle.State.STARTED))

@Composable
fun AssetUploadScreen(
    host: ViewerHost,
    initialFolderId: UUID? = null,
    launchBulkPickerOnOpen: Boolean = false,
    onClose: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val audioTranscoder: AudioUploadTranscoder = remember { AndroidVorbisAudioTranscoder() }

    val connState by host.session.state.collectAsStateWithLifecycle()
    val caps by host.session.capabilities.collectAsStateWithLifecycle()
    val inventory by host.session.inventory.collectAsStateWithLifecycle()
    val balanceLinden by host.session.balance.collectAsStateWithLifecycle()
    val pendingInboundUpload by host.pendingInboundUpload.collectAsStateWithLifecycle()
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val filamentApiPreference by host.filamentGraphicsApi.collectAsStateWithLifecycle()
    val ledgerNotices by host.lindenLedger.ledgerEntries.collectAsStateWithLifecycle()
    val spendGuardrails by host.lindenLedger.spendGuardrails.collectAsStateWithLifecycle()

    val hasUploadCap = connState == ConnectionState.CONNECTED && !caps["NewFileAgentInventory"].isNullOrBlank()

    // Auto-refresh live L$ balance when opening the upload studio if unknown (matching LindenPaymentModal).
    LaunchedEffect(connState, balanceLinden) {
        if (connState == ConnectionState.CONNECTED && balanceLinden == null) {
            host.session.refreshBalance()
        }
    }

    // Multi-asset bulk upload controller (retained per ViewerHost across Activity recreation)
    val bulkMaxQueueItems = host.prefs.deviceTierDefaults.bulkUploadMaxQueueItems
    val bulkController = remember(host) {
        BulkUploadControllerStore.getOrCreate(
            host = host,
            context = ctx,
            audioTranscoder = audioTranscoder,
        )
    }
    var bulkPickerAutoLaunched by rememberSaveable { mutableStateOf(false) }
    var useCurrentFolder by remember(initialFolderId) { mutableStateOf(initialFolderId != null) }

    val state = rememberAssetUploadScreenState(
        host = host,
        ctx = ctx,
        scope = scope,
        audioTranscoder = audioTranscoder,
        bulkController = bulkController,
    )

    LaunchedEffect(host.lindenLedger) {
        host.lindenLedger.ensureHydrated()
    }

    SideEffect {
        bulkController.bindUiCallbacks(state.bulkUiCallbacks)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(host, bulkController, lifecycleOwner) {
        onDispose {
            val activity = ctx.findActivity()
            if (shouldDisposeBulkUploadControllerOnDispose(activity, lifecycleOwner.lifecycle.currentState)) {
                BulkUploadControllerStore.dispose(host, bulkController)
            } else {
                bulkController.unbindUiCallbacks(state.bulkUiCallbacks)
            }
        }
    }

    // Single-asset state may contain a partially paid pack or an in-flight quote/conversion.
    // Only the bulk queue has a recoverable spool, so trim must not discard single-asset state.
    LaunchedEffect(host, bulkController) {
        host.bulkUploadTrimEvent.drop(1).collect { event ->
            bulkController.trimMemory(event.tier)
        }
    }

    DisposableEffect(state.imagePreviewBitmap) {
        val currentPreview = state.imagePreviewBitmap
        onDispose {
            if (currentPreview != null && !currentPreview.isRecycled) {
                currentPreview.recycle()
            }
        }
    }

    // Zero-permission Android Multi-Document Picker (SAF)
    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        state.sharedBannerKind = null
        state.sharedSourceLabel = null
        state.promotingLocalTextureId = null
        state.promotingLocalTextureName = null
        if (uris.size == 1 && bulkController.queue.isEmpty() && !launchBulkPickerOnOpen) {
            state.clearBulkQueue()
            state.ingestPickedUri(uris.first(), preferredKind = null)
        } else {
            state.enqueueBulkUris(uris = uris, preferredKind = null)
        }
    }

    // Zero-permission Android Multi-Photo Picker (strictly Google Play policy compliant for images)
    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = bulkMaxQueueItems.coerceAtLeast(2)),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        state.sharedBannerKind = null
        state.sharedSourceLabel = null
        state.promotingLocalTextureId = null
        state.promotingLocalTextureName = null
        if (uris.size == 1 && bulkController.queue.isEmpty() && !launchBulkPickerOnOpen) {
            state.clearBulkQueue()
            state.ingestPickedUri(uris.first(), preferredKind = UploadAssetKind.IMAGE)
        } else {
            state.enqueueBulkUris(uris = uris, preferredKind = UploadAssetKind.IMAGE)
        }
    }

    LaunchedEffect(launchBulkPickerOnOpen) {
        if (launchBulkPickerOnOpen && !bulkPickerAutoLaunched) {
            bulkPickerAutoLaunched = true
            val _ = documentPicker.safeLaunch(arrayOf("*/*")) {
                state.parseError = ctx.getString(R.string.picker_file_unavailable)
            }
        }
    }

    // On-demand CAMERA permission (never requested unless the user taps Capture Camera)
    val cameraPermissionRequester = rememberCameraPermissionRequester(
        host = host,
        reason = CameraPermissionReason.TEXTURE_CAPTURE,
        onGranted = { actionKey ->
            when (actionKey) {
                UPLOAD_CAMERA_ACTION_SCAN_PBR -> state.showPbrScannerDialog = true
                else -> state.showCameraCaptureDialog = true
            }
        },
        onDenied = { state.parseError = ctx.getString(R.string.upload_camera_permission_denied) },
    )

    // On-demand RECORD_AUDIO permission (never requested unless the user taps Record Mic)
    val micPermissionRequester = rememberMicrophonePermissionRequester(
        host = host,
        reason = MicrophonePermissionReason.SOUND_UPLOAD,
        onGranted = { state.showMicRecordDialog = true },
        onDenied = { state.parseError = ctx.getString(R.string.upload_mic_permission_denied) },
    )

    fun requestCameraCapture(actionKey: String = UPLOAD_CAMERA_ACTION_CAPTURE) {
        state.parseError = null
        if (!hasCameraHardware(ctx)) {
            state.parseError = ctx.getString(R.string.upload_camera_unavailable)
            return
        }
        cameraPermissionRequester.request(actionKey)
    }

    LaunchedEffect(pendingInboundUpload) {
        if (pendingInboundUpload == null) return@LaunchedEffect
        val pending = host.consumePendingInboundUpload() ?: return@LaunchedEffect
        state.handlePendingInboundUpload(pending)
    }

    // Zero-permission SAF picker for custom per-LOD or custom physics mesh files (.dae/.glb/.gltf)
    val customMeshSlotPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        state.handleCustomMeshSlotPicked(uri)
    }

    // Zero-permission SAF export for saving converted glTF 2.0 (.glb) locally
    val glbSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("model/gltf-binary")) { uri ->
        state.handleGlbSaveUri(uri)
    }

    val targetFolderId: UUID? = if (useCurrentFolder) initialFolderId else null
    val isDetectedScript = (state.inspection as? AssetInspection.Text)?.isScript == true
    val targetFolderName = remember(targetFolderId, inventory, state.kind, isDetectedScript, ctx) {
        if (targetFolderId != null) {
            inventory.folders[targetFolderId]?.name ?: ctx.getString(R.string.upload_folder_current)
        } else if (state.kind == UploadAssetKind.TEXT && isDetectedScript) {
            inventory.personalSystemFolder(10)?.name ?: ctx.getString(R.string.commerce_upload_folder_scripts)
        } else {
            inventory.personalSystemFolder(state.kind.defaultFolderType)?.name
                ?: state.kind.defaultFolderLabelLocalized(ctx)
        }
    }

    val activePbrPack = if (state.kind == UploadAssetKind.MATERIAL) state.pbrPackSession else null
    val payloadReadyForQuote = !state.transcodingBusy && (
        activePbrPack?.hasAllRemainingPayloads == true ||
            AssetUploadLogic.isPayloadReadyForQuote(
                state.kind,
                state.meshStage,
                state.inspection,
                state.rawBytes,
                state.parseError,
            )
        )

    val canConfirmUpload = !state.transcodingBusy && if (activePbrPack != null) {
        activePbrPack.isFullyQuoted &&
            state.quoteState is UploadQuoteState.Quoted &&
            (balanceLinden == null || balanceLinden!! >= activePbrPack.totalRemainingFeeLinden)
    } else {
        AssetUploadLogic.isReadyForGridUpload(
            state.kind,
            state.meshStage,
            state.inspection,
            state.rawBytes,
            state.parseError,
            state.quoteState,
            balanceLinden,
        )
    }

    val copyReceiptUuid: (UUID) -> Unit = { uuid ->
        val cm = ctx.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(
            ClipData.newPlainText(
                ctx.getString(R.string.inventory_properties_asset_uuid),
                uuid.toString(),
            ),
        )
        state.statusNotice = ctx.getString(R.string.commerce_upload_notice_copied_uuid, uuid.toString())
    }

    PredictiveBackSheetContainer(
        enabled = onClose != null,
        onDismiss = { onClose?.invoke() },
        modifier = Modifier.fillMaxSize(),
    ) {
        val windowLayoutClass = LocalWindowLayoutClass.current
        val splitSelection = LocalNonWorldSplitSelection.current
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(LocalLinkpointDensity.current.cardPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            val isWide = windowLayoutClass.canUseWideMeshUploadSplitInPane(maxWidth, splitSelection)
            val isBulkMode = bulkController.queue.isNotEmpty()
            val currentFolderDisplayName = remember(initialFolderId, inventory) {
                initialFolderId?.let { inventory.folders[it]?.name }
            }
            ThemedToolPanel(
                title = stringResource(R.string.upload_panel_title),
                subtitle = if (isBulkMode) {
                    stringResource(R.string.upload_bulk_queue_subtitle)
                } else {
                    stringResource(R.string.upload_panel_subtitle)
                },
                onClose = onClose,
                applyReadingMeasure = !isWide,
                compactHeightScrollAdaptive = true,
                headerActions = {
                    UploadStudioHeaderBalancePill(
                        connected = connState == ConnectionState.CONNECTED,
                        balanceLinden = balanceLinden,
                        onRefresh = { host.session.refreshBalance() },
                    )
                },
                footer = {
                    if (isBulkMode) {
                        BulkUploadBottomTray(
                            items = bulkController.queue,
                            batchQuoteState = bulkController.quoteState,
                            balanceLinden = balanceLinden,
                            hasUploadCap = hasUploadCap,
                            preparing = bulkController.preparing,
                            onQuoteOrConfirmUpload = {
                                state.quoteAndConfirmBulkUpload(
                                    onlyFailed = false,
                                    hasUploadCap = hasUploadCap,
                                    inventory = inventory,
                                    targetFolderId = targetFolderId,
                                    balanceLinden = balanceLinden,
                                )
                            },
                            onRetryFailed = {
                                state.quoteAndConfirmBulkUpload(
                                    onlyFailed = true,
                                    hasUploadCap = hasUploadCap,
                                    inventory = inventory,
                                    targetFolderId = targetFolderId,
                                    balanceLinden = balanceLinden,
                                )
                            },
                            onRefreshBalance = { host.session.refreshBalance() },
                        )
                    } else {
                        ServerFeeQuoteTray(
                            quoteState = state.quoteState,
                            balanceLinden = balanceLinden,
                            payloadReadyForQuote = payloadReadyForQuote,
                            canConfirmUpload = canConfirmUpload,
                            hasUploadCap = hasUploadCap,
                            uploading = state.uploading,
                            onRequestQuote = {
                                state.requestFeeQuote(
                                    activePbrPack = activePbrPack,
                                    payloadReadyForQuote = payloadReadyForQuote,
                                    hasUploadCap = hasUploadCap,
                                    balanceLinden = balanceLinden,
                                    targetFolderId = targetFolderId,
                                )
                            },
                            onConfirmUpload = {
                                state.confirmAndUpload(
                                    activePbrPack = activePbrPack,
                                    canConfirmUpload = canConfirmUpload,
                                    inventory = inventory,
                                    ledgerNotices = ledgerNotices,
                                    spendGuardrails = spendGuardrails,
                                    targetFolderId = targetFolderId,
                                    targetFolderName = targetFolderName,
                                )
                            },
                            onRefreshBalance = { host.session.refreshBalance() },
                        )
                    }
                },
                modifier = Modifier
                    .widthIn(
                        max = effectiveResponsiveMaxWidth(
                            maxWidth = if (isWide) 1160.dp else 720.dp,
                            lookMeasure = LocalLinkpointLook.current.measure,
                            respectLookMeasure = !isWide,
                        ),
                    )
                    .fillMaxSize()
                    .testTag("asset_upload_screen"),
            ) {
                val unifiedScroll = LocalCompactChromeUnifiedScroll.current
                Column(
                    modifier = if (unifiedScroll) Modifier.fillMaxWidth() else Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    state.promotingLocalTextureName?.let { localName ->
                        LocalTexturePromotionBanner(localName = localName)
                    }
                    state.sharedBannerKind?.let { bannerKind ->
                        UploadStudioSharedSourceBanner(
                            bannerKind = bannerKind,
                            sharedSourceLabel = state.sharedSourceLabel,
                        )
                    }
                    if (isBulkMode) {
                        val bulkBusy = state.uploading ||
                            bulkController.preparing ||
                            bulkController.quoteState is BatchUploadQuoteState.Quoting ||
                            bulkController.quoteState is BatchUploadQuoteState.Uploading
                        BulkUploadStudioPane(
                            items = bulkController.queue,
                            thumbnails = bulkController.thumbnails,
                            bulkBusy = bulkBusy,
                            initialFolderId = initialFolderId,
                            currentFolderDisplayName = currentFolderDisplayName,
                            useCurrentFolder = useCurrentFolder,
                            permModify = state.permModify,
                            permCopy = state.permCopy,
                            permTransfer = state.permTransfer,
                            statusNotice = state.statusNotice,
                            receipts = state.receipts,
                            onAddPhotos = {
                                val _ = photoPicker.safeLaunch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) {
                                    state.parseError = ctx.getString(R.string.picker_photo_unavailable)
                                }
                            },
                            onAddFiles = {
                                val _ = documentPicker.safeLaunch(arrayOf("*/*")) {
                                    state.parseError = ctx.getString(R.string.picker_file_unavailable)
                                }
                            },
                            onRenameItem = bulkController::renameItem,
                            onToggleSkipItem = bulkController::toggleSkipItem,
                            onRemoveItem = bulkController::removeItem,
                            onClearQueue = state::clearBulkQueue,
                            onUseCurrentFolderChange = {
                                useCurrentFolder = it
                                bulkController.invalidateQuotes()
                            },
                            onToggleModify = {
                                state.permModify = !state.permModify
                                state.permManuallyEdited = true
                                bulkController.invalidateQuotes()
                            },
                            onToggleCopy = {
                                state.permCopy = !state.permCopy
                                if (!state.permCopy && !state.permTransfer) state.permTransfer = true
                                state.permManuallyEdited = true
                                bulkController.invalidateQuotes()
                            },
                            onToggleTransfer = {
                                state.permTransfer = !state.permTransfer
                                if (!state.permCopy && !state.permTransfer) state.permCopy = true
                                state.permManuallyEdited = true
                                bulkController.invalidateQuotes()
                            },
                            onCopyReceiptUuid = copyReceiptUuid,
                            modifier = if (unifiedScroll) Modifier.fillMaxWidth() else Modifier.weight(1f).fillMaxWidth(),
                        )
                    } else {
                        UploadStudioResponsivePanes(
                            isWide = isWide,
                            sourcePane = {
                                AssetUploadSourceAndConversionPane(
                                    host = host,
                                    state = state,
                                    activePbrPack = activePbrPack,
                                    deviceTier = deviceTier,
                                    filamentApiPreference = filamentApiPreference,
                                    onPickPhoto = {
                                        val _ = photoPicker.safeLaunch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                        ) {
                                            state.parseError = ctx.getString(R.string.picker_photo_unavailable)
                                        }
                                    },
                                    onCaptureCamera = { requestCameraCapture(UPLOAD_CAMERA_ACTION_CAPTURE) },
                                    onScanPbrMaterial = { requestCameraCapture(UPLOAD_CAMERA_ACTION_SCAN_PBR) },
                                    onRecordMic = {
                                        state.parseError = null
                                        micPermissionRequester.request()
                                    },
                                    onPickDocument = {
                                        val filter = if (state.kind == UploadAssetKind.IMAGE) {
                                            arrayOf("image/*", "*/*")
                                        } else {
                                            mimeFilterForKind(state.kind)
                                        }
                                        val _ = documentPicker.safeLaunch(filter) {
                                            state.parseError = ctx.getString(R.string.picker_file_unavailable)
                                        }
                                    },
                                    onPickCustomLodFile = { tier ->
                                        state.pendingCustomPhysicsPick = false
                                        state.pendingCustomLodTier = tier
                                        val _ = customMeshSlotPicker.safeLaunch(mimeFilterForKind(UploadAssetKind.MESH)) {
                                            state.pendingCustomLodTier = null
                                            state.parseError = ctx.getString(R.string.picker_file_unavailable)
                                        }
                                    },
                                    onPickCustomPhysicsFile = {
                                        state.pendingCustomLodTier = null
                                        state.pendingCustomPhysicsPick = true
                                        val _ = customMeshSlotPicker.safeLaunch(mimeFilterForKind(UploadAssetKind.MESH)) {
                                            state.pendingCustomPhysicsPick = false
                                            state.parseError = ctx.getString(R.string.picker_file_unavailable)
                                        }
                                    },
                                    onExportGlb = {
                                        val suggested = (state.assetName.ifBlank { "converted_mesh" }) + ".glb"
                                        val _ = glbSaver.safeLaunch(suggested) {
                                            state.uploadError = ctx.getString(R.string.picker_file_unavailable)
                                        }
                                    },
                                )
                            },
                            metadataPane = {
                                AssetUploadMetadataAndUploadPane(
                                    host = host,
                                    state = state,
                                    initialFolderId = initialFolderId,
                                    useCurrentFolder = useCurrentFolder,
                                    onUseCurrentFolderChange = { useCurrentFolder = it },
                                    hasUploadCap = hasUploadCap,
                                    connected = connState == ConnectionState.CONNECTED,
                                    targetFolderName = targetFolderName,
                                    onCopyUuid = copyReceiptUuid,
                                )
                            },
                            modifier = if (unifiedScroll) Modifier.fillMaxWidth() else Modifier.weight(1f).fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }

    AssetUploadCaptureDialogs(
        host = host,
        showCameraCaptureDialog = state.showCameraCaptureDialog,
        showMicRecordDialog = state.showMicRecordDialog,
        audioFocusCoordinator = host.audioFocusCoordinator,
        onCameraCaptured = { pngBytes, capturedName ->
            state.showCameraCaptureDialog = false
            state.ingestCapturedImageBytes(pngBytes = pngBytes, displayName = capturedName)
        },
        onDismissCamera = { state.showCameraCaptureDialog = false },
        onMicRecorded = { wavBytes, recordedName ->
            state.showMicRecordDialog = false
            state.ingestRecordedSoundWav(wavBytes = wavBytes, displayName = recordedName)
        },
        onDismissMic = { state.showMicRecordDialog = false },
    )

    PbrScannerDialogHost(
        visible = state.showPbrScannerDialog,
        maxDimension = host.session.localTextures.maxDimension,
        memoryTrimEvents = host.creativeToolTrimEvent,
        onDismiss = { state.showPbrScannerDialog = false },
        onPbrCaptured = { maps, label -> state.ingestSynthesizedPbrMaps(maps = maps, displayName = label) },
    )
}

@Composable
private fun AssetUploadSourceAndConversionPane(
    host: ViewerHost,
    state: AssetUploadScreenState,
    activePbrPack: PbrPackUploadSession?,
    deviceTier: app.linkpoint.viewer.DeviceTier,
    filamentApiPreference: app.linkpoint.viewer.FilamentGraphicsApiPreference,
    onPickPhoto: () -> Unit,
    onCaptureCamera: () -> Unit,
    onScanPbrMaterial: () -> Unit,
    onRecordMic: () -> Unit,
    onPickDocument: () -> Unit,
    onPickCustomLodFile: (MeshLodTier) -> Unit,
    onPickCustomPhysicsFile: () -> Unit,
    onExportGlb: () -> Unit,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
        UploadCategorySelectorSection(
            selectedKind = state.kind,
            onSelectKind = { assetKind ->
                if (state.kind != assetKind) {
                    state.resetBeforePbrStaging()
                    state.kind = assetKind
                    state.fileName = ""
                    state.rawBytes = null
                    state.inspection = null
                    state.imagePreviewBitmap = null
                    state.pbrPackSession = null
                    state.meshUploadOptions = MeshUploadOptions()
                    state.meshStage = MeshConversionStage.NO_FILE
                }
            },
        )

        ThemedSectionTitle(stringResource(R.string.world_upload_step_choose_file))
        AssetUploadFilePickerControls(
            kind = state.kind,
            fileName = state.fileName,
            onPickPhoto = onPickPhoto,
            onCaptureCamera = onCaptureCamera,
            onScanPbrMaterial = onScanPbrMaterial,
            onRecordMic = onRecordMic,
            onPickDocument = onPickDocument,
        )

        if (state.transcodingBusy) {
            LinkpointLoadingState(
                modifier = Modifier.fillMaxWidth(),
                layout = LinkpointLoadingLayout.Block,
                label = stringResource(R.string.upload_encoding_on_device, state.kind.shortLabelLocalized()),
            )
        }

        state.parseError?.let { err ->
            Text(
                text = err,
                color = cs.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.linkpointPoliteStatus().testTag("upload_parse_error"),
            )
        }

        state.arPreviewSubject?.let { activeSubject ->
            ArSpatialInspectorSheet(
                subject = activeSubject,
                onDismiss = { state.arPreviewSubject = null },
                host = host,
                deviceTier = deviceTier,
                memoryBudgetProfile = host.memoryBudgetProfile,
                filamentApiPreference = filamentApiPreference,
            )
        }

        if (state.kind == UploadAssetKind.MESH) {
            ColladaToGltfPipelineCard(
                fileName = state.fileName,
                rawByteSize = state.rawBytes?.size ?: (state.inspection as? AssetInspection.Mesh)?.glbBytes?.size ?: 0,
                stage = state.meshStage,
                options = state.colladaOptions,
                meshInspection = state.inspection as? AssetInspection.Mesh,
                meshUploadOptions = state.meshUploadOptions,
                onOptionsChanged = { nextOpts ->
                    state.colladaOptions = nextOpts
                    state.invalidateQuote()
                    val currentRaw = state.rawBytes
                    if (currentRaw != null && AssetUploadLogic.isColladaSource(state.fileName, currentRaw)) {
                        state.meshStage = MeshConversionStage.COLLADA_LOADED_PENDING_CONVERSION
                        state.statusNotice = ctx.getString(R.string.commerce_upload_notice_conversion_options_updated)
                    }
                },
                onMeshUploadOptionsChanged = { nextMeshOpts ->
                    state.applyMeshUploadOptions(nextMeshOpts)
                },
                onPickCustomLodFile = onPickCustomLodFile,
                onPickCustomPhysicsFile = onPickCustomPhysicsFile,
                onRunConversion = {
                    val bytes = state.rawBytes
                    if (bytes != null) {
                        state.runColladaConversion(
                            bytes,
                            state.fileName.ifBlank { "mesh.dae" },
                            state.colladaOptions,
                            state.meshUploadOptions,
                        )
                    }
                },
                onExportGlb = onExportGlb,
                onPreviewInAr = {
                    val mesh = state.inspection as? AssetInspection.Mesh
                    if (mesh != null && mesh.llMeshBytes.isNotEmpty()) {
                        val title = state.assetName.ifBlank {
                            state.fileName.ifBlank { "Mesh Upload" }
                        }
                        state.arPreviewSubject = ArSpatialSubjectAdapter.fromMeshUpload(
                            title = title,
                            llMeshBytes = mesh.llMeshBytes,
                            boundsSizeMeters = mesh.lodPackage.boundsSize,
                            highTriangles = mesh.lodPackage.highTriangles,
                            mediumTriangles = mesh.lodPackage.mediumTriangles,
                            lowTriangles = mesh.lodPackage.lowTriangles,
                            lowestTriangles = mesh.lodPackage.lowestTriangles,
                        )
                    }
                },
            )
        } else if (activePbrPack != null) {
            PbrPackUploadSummaryCard(
                pack = activePbrPack,
                onToggleApplyAfterUpload = { enabled ->
                    state.pbrPackSession = activePbrPack.copy(applyToPreviewedFacesAfterUpload = enabled)
                },
            )
        } else {
            state.inspection?.let { info ->
                NonMeshAssetInspectionCard(
                    inspection = info,
                    imagePreviewBitmap = state.imagePreviewBitmap,
                    bvhOptions = state.bvhOptions,
                    onBvhOptionsChanged = { nextOpts ->
                        state.bvhOptions = nextOpts
                        val bytes = state.rawBytes
                        if (bytes != null && state.kind == UploadAssetKind.ANIMATION) {
                            state.runBvhEncode(bytes, state.fileName.ifBlank { "animation.bvh" }, nextOpts)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun AssetUploadMetadataAndUploadPane(
    host: ViewerHost,
    state: AssetUploadScreenState,
    initialFolderId: UUID?,
    useCurrentFolder: Boolean,
    onUseCurrentFolderChange: (Boolean) -> Unit,
    hasUploadCap: Boolean,
    connected: Boolean,
    targetFolderName: String,
    onCopyUuid: (UUID) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
        ThemedSectionTitle(stringResource(R.string.upload_section_details))

        UploadGridCapabilityPill(
            hasUploadCap = hasUploadCap,
            connected = connected,
            targetFolderName = targetFolderName,
        )

        UploadStudioFolderAndMetadataFields(
            host = host,
            initialFolderId = initialFolderId,
            useCurrentFolder = useCurrentFolder,
            onUseCurrentFolderChange = onUseCurrentFolderChange,
            kind = state.kind,
            assetName = state.assetName,
            onAssetNameChange = { state.assetName = it },
            assetDesc = state.assetDesc,
            onAssetDescChange = { state.assetDesc = it },
            invalidateQuote = { state.invalidateQuote() },
        )

        UploadStudioNextOwnerPermissionsRow(
            permModify = state.permModify,
            permCopy = state.permCopy,
            permTransfer = state.permTransfer,
            onToggleModify = {
                state.permModify = !state.permModify
                state.permManuallyEdited = true
                state.invalidateQuote()
            },
            onToggleCopy = {
                state.permCopy = !state.permCopy
                if (!state.permCopy && !state.permTransfer) state.permTransfer = true
                state.permManuallyEdited = true
                state.invalidateQuote()
            },
            onToggleTransfer = {
                state.permTransfer = !state.permTransfer
                if (!state.permCopy && !state.permTransfer) state.permCopy = true
                state.permManuallyEdited = true
                state.invalidateQuote()
            },
        )

        UploadStudioStatusAndReceiptsSection(
            kind = state.kind,
            quoteState = state.quoteState,
            uploading = state.uploading,
            statusNotice = state.statusNotice,
            uploadError = state.uploadError,
            receipts = state.receipts,
            onCopyUuid = onCopyUuid,
        )
    }
}
