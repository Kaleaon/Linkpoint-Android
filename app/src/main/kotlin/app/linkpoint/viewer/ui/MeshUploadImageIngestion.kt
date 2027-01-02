package app.linkpoint.viewer.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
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
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.effectiveResponsiveMaxWidth
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.world.ArSpatialSubjectAdapter
import app.linkpoint.viewer.world.FilamentGraphicsApi
import kotlinx.coroutines.flow.drop
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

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
private const val CUSTOM_MESH_TARGET_PHYSICS = "PHYSICS"
private const val CUSTOM_MESH_TARGET_LOD_PREFIX = "LOD:"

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

    LaunchedEffect(connState, balanceLinden) {
        if (connState == ConnectionState.CONNECTED && balanceLinden == null) {
            host.session.refreshBalance()
        }
    }
    LaunchedEffect(host.lindenLedger) {
        host.lindenLedger.ensureHydrated()
    }

    val bulkMaxQueueItems = host.prefs.deviceTierDefaults.bulkUploadMaxQueueItems
    val uiState = rememberAssetUploadUiState(
        host = host,
        initialFolderId = initialFolderId,
        audioTranscoder = audioTranscoder,
    )
    val bulkController = uiState.bulkController

    val bulkUiCallbacks = remember(bulkController, uiState) {
        BulkUploadUiCallbacks(
            onStartUploading = { uiState.uploading = true },
            onFinishUploading = { uiState.uploading = false },
            onStatusNotice = { uiState.statusNotice = it },
            onClearUploadError = { uiState.uploadError = null },
            onReceiptAdded = uiState::recordUploadedReceipt,
        )
    }
    SideEffect {
        bulkController.bindUiCallbacks(bulkUiCallbacks)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(host, bulkController, lifecycleOwner) {
        onDispose {
            val activity = ctx.findActivity()
            if (shouldDisposeBulkUploadControllerOnDispose(activity, lifecycleOwner.lifecycle.currentState)) {
                BulkUploadControllerStore.dispose(host, bulkController)
            } else {
                bulkController.unbindUiCallbacks(bulkUiCallbacks)
            }
        }
    }

    LaunchedEffect(host, bulkController) {
        host.bulkUploadTrimEvent.drop(1).collect { event ->
            bulkController.trimMemory(event.tier)
        }
    }

    val currentPreviewBitmap = uiState.imagePreviewBitmap
    DisposableEffect(currentPreviewBitmap) {
        onDispose {
            if (currentPreviewBitmap != null && !currentPreviewBitmap.isRecycled) {
                currentPreviewBitmap.recycle()
            }
        }
    }

    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        uiState.sharedBannerKind = null
        uiState.sharedSourceLabel = null
        uiState.promotingLocalTextureId = null
        uiState.promotingLocalTextureName = null
        if (uris.size == 1 && bulkController.queue.isEmpty() && !launchBulkPickerOnOpen) {
            uiState.clearBulkQueue()
            uiState.ingestPickedUri(uris.first(), preferredKind = null)
        } else {
            uiState.enqueueBulkUris(uris = uris, preferredKind = null)
        }
    }

    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = bulkMaxQueueItems.coerceAtLeast(2)),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        uiState.sharedBannerKind = null
        uiState.sharedSourceLabel = null
        uiState.promotingLocalTextureId = null
        uiState.promotingLocalTextureName = null
        if (uris.size == 1 && bulkController.queue.isEmpty() && !launchBulkPickerOnOpen) {
            uiState.clearBulkQueue()
            uiState.ingestPickedUri(uris.first(), preferredKind = UploadAssetKind.IMAGE)
        } else {
            uiState.enqueueBulkUris(uris = uris, preferredKind = UploadAssetKind.IMAGE)
        }
    }

    LaunchedEffect(launchBulkPickerOnOpen) {
        if (launchBulkPickerOnOpen && !uiState.bulkPickerAutoLaunched) {
            uiState.bulkPickerAutoLaunched = true
            val _ = documentPicker.safeLaunch(arrayOf("*/*")) {
                uiState.parseError = ctx.getString(FeatureWorldToolsR.string.picker_file_unavailable)
            }
        }
    }

    val cameraPermissionRequester = rememberCameraPermissionRequester(
        host = host,
        reason = CameraPermissionReason.TEXTURE_CAPTURE,
        onGranted = { actionKey ->
            when (actionKey) {
                UPLOAD_CAMERA_ACTION_SCAN_PBR -> uiState.showPbrScannerDialog = true
                else -> uiState.showCameraCaptureDialog = true
            }
        },
        onDenied = { uiState.parseError = ctx.getString(R.string.upload_camera_permission_denied) },
    )

    val micPermissionRequester = rememberMicrophonePermissionRequester(
        host = host,
        reason = MicrophonePermissionReason.SOUND_UPLOAD,
        onGranted = { uiState.showMicRecordDialog = true },
        onDenied = { uiState.parseError = ctx.getString(R.string.upload_mic_permission_denied) },
    )

    fun requestCameraCapture(actionKey: String = UPLOAD_CAMERA_ACTION_CAPTURE) {
        uiState.parseError = null
        if (!hasCameraHardware(ctx)) {
            uiState.parseError = ctx.getString(R.string.upload_camera_unavailable)
            return
        }
        cameraPermissionRequester.request(actionKey)
    }

    LaunchedEffect(pendingInboundUpload) {
        if (pendingInboundUpload == null) return@LaunchedEffect
        val pending = host.consumePendingInboundUpload() ?: return@LaunchedEffect
        uiState.handlePendingInboundUpload(pending)
    }

    val customMeshSlotPicker = rememberSafPendingOpenDocumentLauncher { uri, target ->
        val targetPhysics = target == CUSTOM_MESH_TARGET_PHYSICS
        val targetTier = if (!targetPhysics && target != null && target.startsWith(CUSTOM_MESH_TARGET_LOD_PREFIX)) {
            val tierName = target.removePrefix(CUSTOM_MESH_TARGET_LOD_PREFIX)
            MeshLodTier.entries.firstOrNull { it.name == tierName }
        } else {
            null
        }
        uiState.handleCustomMeshSlotPicked(
            uri = uri,
            targetTier = targetTier,
            targetPhysics = targetPhysics,
        )
    }

    val glbSaver = rememberSafPendingCreateDocumentLauncher(
        mimeType = "model/gltf-binary",
    ) { uri, token, _ ->
        uiState.handleGlbExportUri(uri = uri, token = token)
    }

    val targetFolderId: UUID? = if (uiState.useCurrentFolder) initialFolderId else null
    val isDetectedScript = (uiState.inspection as? AssetInspection.Text)?.isScript == true
    val targetFolderName = remember(targetFolderId, inventory, uiState.kind, isDetectedScript, ctx) {
        if (targetFolderId != null) {
            inventory.folders[targetFolderId]?.name ?: ctx.getString(R.string.upload_folder_current)
        } else if (uiState.kind == UploadAssetKind.TEXT && isDetectedScript) {
            inventory.personalSystemFolder(10)?.name ?: ctx.getString(R.string.commerce_upload_folder_scripts)
        } else {
            inventory.personalSystemFolder(uiState.kind.defaultFolderType)?.name
                ?: uiState.kind.defaultFolderLabelLocalized(ctx)
        }
    }

    val activePbrPack = if (uiState.kind == UploadAssetKind.MATERIAL) uiState.pbrPackSession else null
    val payloadReadyForQuote = !uiState.transcodingBusy && (
        activePbrPack?.hasAllRemainingPayloads == true ||
            AssetUploadLogic.isPayloadReadyForQuote(
                uiState.kind,
                uiState.meshStage,
                uiState.inspection,
                uiState.rawBytes,
                uiState.parseError,
            )
        )

    val canConfirmUpload = !uiState.transcodingBusy && if (activePbrPack != null) {
        activePbrPack.isFullyQuoted &&
            uiState.quoteState is UploadQuoteState.Quoted &&
            (balanceLinden == null || balanceLinden!! >= activePbrPack.totalRemainingFeeLinden)
    } else {
        AssetUploadLogic.isReadyForGridUpload(
            uiState.kind,
            uiState.meshStage,
            uiState.inspection,
            uiState.rawBytes,
            uiState.parseError,
            uiState.quoteState,
            balanceLinden,
        )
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
            val useWideSplit = isWide && !isBulkMode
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
                applyReadingMeasure = !useWideSplit,
                compactHeightScrollAdaptive = true,
                fillHeight = true,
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
                                uiState.quoteAndConfirmBulkUpload(
                                    onlyFailed = false,
                                    hasUploadCap = hasUploadCap,
                                    inventory = inventory,
                                    targetFolderId = targetFolderId,
                                    balanceLinden = balanceLinden,
                                )
                            },
                            onRetryFailed = {
                                uiState.quoteAndConfirmBulkUpload(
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
                            quoteState = uiState.quoteState,
                            balanceLinden = balanceLinden,
                            payloadReadyForQuote = payloadReadyForQuote,
                            canConfirmUpload = canConfirmUpload,
                            hasUploadCap = hasUploadCap,
                            uploading = uiState.uploading,
                            onRequestQuote = {
                                uiState.requestFeeQuote(
                                    activePbrPack = activePbrPack,
                                    payloadReadyForQuote = payloadReadyForQuote,
                                    hasUploadCap = hasUploadCap,
                                    balanceLinden = balanceLinden,
                                    targetFolderId = targetFolderId,
                                )
                            },
                            onConfirmUpload = {
                                uiState.confirmAndUpload(
                                    activePbrPack = activePbrPack,
                                    canConfirmUpload = canConfirmUpload,
                                    inventory = inventory,
                                    targetFolderId = targetFolderId,
                                    targetFolderName = targetFolderName,
                                    ledgerNotices = ledgerNotices,
                                    spendGuardrails = spendGuardrails,
                                )
                            },
                            onRefreshBalance = { host.session.refreshBalance() },
                        )
                    }
                },
                modifier = Modifier
                    .widthIn(
                        max = effectiveResponsiveMaxWidth(
                            maxWidth = if (useWideSplit) 1160.dp else 720.dp,
                            lookMeasure = LocalLinkpointLook.current.measure,
                            respectLookMeasure = !useWideSplit,
                        ),
                    )
                    .fillMaxSize()
                    .testTag("asset_upload_screen"),
            ) {
                val unifiedScroll = LocalCompactChromeUnifiedScroll.current
                val currentPaneContent by rememberUpdatedState<@Composable () -> Unit> {
                    val paneModifier = if (unifiedScroll) Modifier.fillMaxWidth() else Modifier.fillMaxSize()
                    if (isBulkMode) {
                        val bulkBusy = uiState.uploading ||
                            bulkController.preparing ||
                            bulkController.quoteState is BatchUploadQuoteState.Quoting ||
                            bulkController.quoteState is BatchUploadQuoteState.Uploading
                        BulkUploadStudioPane(
                            items = bulkController.queue,
                            thumbnails = bulkController.thumbnails,
                            bulkBusy = bulkBusy,
                            initialFolderId = initialFolderId,
                            currentFolderDisplayName = currentFolderDisplayName,
                            useCurrentFolder = uiState.useCurrentFolder,
                            permModify = uiState.permModify,
                            permCopy = uiState.permCopy,
                            permTransfer = uiState.permTransfer,
                            statusNotice = uiState.statusNotice,
                            receipts = uiState.receipts,
                            onAddPhotos = {
                                val _ = photoPicker.safeLaunch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) {
                                    uiState.parseError = ctx.getString(R.string.picker_photo_unavailable)
                                }
                            },
                            onAddFiles = {
                                val _ = documentPicker.safeLaunch(arrayOf("*/*")) {
                                    uiState.parseError = ctx.getString(FeatureWorldToolsR.string.picker_file_unavailable)
                                }
                            },
                            onRenameItem = bulkController::renameItem,
                            onToggleSkipItem = bulkController::toggleSkipItem,
                            onRemoveItem = bulkController::removeItem,
                            onClearQueue = uiState::clearBulkQueue,
                            onUseCurrentFolderChange = {
                                uiState.useCurrentFolder = it
                                bulkController.invalidateQuotes()
                            },
                            onToggleModify = {
                                uiState.permModify = !uiState.permModify
                                uiState.permManuallyEdited = true
                                bulkController.invalidateQuotes()
                            },
                            onToggleCopy = {
                                uiState.permCopy = !uiState.permCopy
                                if (!uiState.permCopy && !uiState.permTransfer) uiState.permTransfer = true
                                uiState.permManuallyEdited = true
                                bulkController.invalidateQuotes()
                            },
                            onToggleTransfer = {
                                uiState.permTransfer = !uiState.permTransfer
                                if (!uiState.permCopy && !uiState.permTransfer) uiState.permCopy = true
                                uiState.permManuallyEdited = true
                                bulkController.invalidateQuotes()
                            },
                            onCopyReceiptUuid = { uuid ->
                                val cm = ctx.getSystemService(ClipboardManager::class.java)
                                cm?.setPrimaryClip(
                                    ClipData.newPlainText(
                                        ctx.getString(FeatureInventoryR.string.inventory_properties_asset_uuid),
                                        uuid.toString(),
                                    ),
                                )
                                uiState.statusNotice = ctx.getString(FeatureSocialR.string.commerce_upload_notice_copied_uuid, uuid.toString())
                            },
                            companionLslBanner = uiState.pendingSoundLslScript?.let { lslState ->
                                {
                                    CompanionSoundLslBanner(
                                        state = lslState,
                                        connected = connState == ConnectionState.CONNECTED,
                                        onCopyScript = { source ->
                                            val cm = ctx.getSystemService(ClipboardManager::class.java)
                                            cm?.setPrimaryClip(
                                                ClipData.newPlainText(lslState.scriptName, source),
                                            )
                                            uiState.statusNotice = ctx.getString(
                                                R.string.upload_sound_studio_lsl_copied_notice,
                                                lslState.scriptName,
                                            )
                                        },
                                        onSaveToInventory = {
                                            uiState.saveCompanionLslScriptToInventory(
                                                inventory = inventory,
                                                targetFolderId = targetFolderId,
                                            )
                                        },
                                    )
                                }
                            },
                            modifier = paneModifier,
                        )
                    } else {
                        UploadStudioResponsivePanes(
                            isWide = isWide,
                            sourcePane = {
                                AssetUploadSourcePane(
                                    host = host,
                                    uiState = uiState,
                                    activePbrPack = activePbrPack,
                                    deviceTier = deviceTier,
                                    filamentApiPreference = filamentApiPreference,
                                    onPickPhoto = {
                                        val _ = photoPicker.safeLaunch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) {
                                            uiState.parseError = ctx.getString(R.string.picker_photo_unavailable)
                                        }
                                    },
                                    onCaptureCamera = { requestCameraCapture(UPLOAD_CAMERA_ACTION_CAPTURE) },
                                    onScanPbrMaterial = { requestCameraCapture(UPLOAD_CAMERA_ACTION_SCAN_PBR) },
                                    onRecordMic = {
                                        uiState.parseError = null
                                        micPermissionRequester.request()
                                    },
                                    onPickDocument = {
                                        val filter = if (uiState.kind == UploadAssetKind.IMAGE) arrayOf("image/*", "*/*") else mimeFilterForKind(uiState.kind)
                                        val _ = documentPicker.safeLaunch(filter) {
                                            uiState.parseError = ctx.getString(FeatureWorldToolsR.string.picker_file_unavailable)
                                        }
                                    },
                                    onPickCustomLodFile = { tier: MeshLodTier ->
                                        val _ = customMeshSlotPicker.launch(
                                            mimeTypes = mimeFilterForKind(UploadAssetKind.MESH),
                                            target = "$CUSTOM_MESH_TARGET_LOD_PREFIX${tier.name}",
                                        ) {
                                            uiState.parseError = ctx.getString(FeatureWorldToolsR.string.picker_file_unavailable)
                                        }
                                    },
                                    onPickCustomPhysicsFile = {
                                        val _ = customMeshSlotPicker.launch(
                                            mimeTypes = mimeFilterForKind(UploadAssetKind.MESH),
                                            target = CUSTOM_MESH_TARGET_PHYSICS,
                                        ) {
                                            uiState.parseError = ctx.getString(FeatureWorldToolsR.string.picker_file_unavailable)
                                        }
                                    },
                                    onExportGlb = {
                                        exportAssetUploadGlb(
                                            ctx = ctx,
                                            uiState = uiState,
                                            glbSaver = glbSaver,
                                        )
                                    },
                                )
                            },
                            metadataPane = {
                                AssetUploadMetadataPane(
                                    host = host,
                                    uiState = uiState,
                                    initialFolderId = initialFolderId,
                                    hasUploadCap = hasUploadCap,
                                    connected = connState == ConnectionState.CONNECTED,
                                    targetFolderName = targetFolderName,
                                )
                            },
                            modifier = paneModifier,
                        )
                    }
                }
                AssetUploadBodyColumn(
                    uiState = uiState,
                    unifiedScroll = unifiedScroll,
                    paneContent = currentPaneContent,
                )
            }
        }
    }

    AssetUploadAuxiliaryDialogs(
        host = host,
        uiState = uiState,
    )
}

@Composable
private fun AssetUploadBodyColumn(
    uiState: AssetUploadUiState,
    unifiedScroll: Boolean,
    paneContent: @Composable () -> Unit,
) {
    val currentPane by rememberUpdatedState(paneContent)
    val movablePaneContent = remember { movableContentOf { currentPane() } }
    Column(
        modifier = if (unifiedScroll) Modifier.fillMaxWidth() else Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        uiState.promotingLocalTextureName?.let { localName ->
            LocalTexturePromotionBanner(localName = localName)
        }
        uiState.sharedBannerKind?.let { bannerKind ->
            UploadStudioSharedSourceBanner(
                bannerKind = bannerKind,
                sharedSourceLabel = uiState.sharedSourceLabel,
            )
        }
        if (unifiedScroll) {
            Box(modifier = Modifier.fillMaxWidth()) {
                movablePaneContent()
            }
        } else {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                movablePaneContent()
            }
        }
    }
}

private fun exportAssetUploadGlb(
    ctx: android.content.Context,
    uiState: AssetUploadUiState,
    glbSaver: SafPendingCreateDocumentLauncher,
) {
    val glb = (uiState.inspection as? AssetInspection.Mesh)?.glbBytes ?: return
    val suggested = (uiState.assetName.ifBlank { "converted_mesh" }) + ".glb"
    glbSaver.launchWithStagedBytes(
        suggestedFileName = suggested,
        bytes = glb,
        onStageFailed = { err ->
            uiState.uploadError = ctx.getString(
                R.string.commerce_upload_error_save_glb,
                err.toUserFacingError(
                    context = ctx,
                    fallbackResId = R.string.commerce_upload_error_write_failed,
                    logTag = "MeshUploadDialog",
                ),
            )
        },
        onUnavailable = {
            uiState.uploadError = ctx.getString(FeatureWorldToolsR.string.picker_file_unavailable)
        },
    )
}

@Composable
private fun AssetUploadAuxiliaryDialogs(
    host: ViewerHost,
    uiState: AssetUploadUiState,
) {
    AssetUploadCaptureDialogs(
        host = host,
        showCameraCaptureDialog = uiState.showCameraCaptureDialog,
        showMicRecordDialog = uiState.showMicRecordDialog,
        audioFocusCoordinator = host.audioFocusCoordinator,
        initialMicPcm = uiState.studioInitialPcm,
        initialMicClipName = uiState.studioInitialClipName,
        onCameraCaptured = { pngBytes, capturedName ->
            uiState.showCameraCaptureDialog = false
            uiState.ingestCapturedImageBytes(pngBytes = pngBytes, displayName = capturedName)
        },
        onDismissCamera = { uiState.showCameraCaptureDialog = false },
        onMicRecorded = { wavBytes, recordedName ->
            uiState.showMicRecordDialog = false
            uiState.studioInitialPcm = null
            uiState.studioInitialClipName = null
            uiState.ingestRecordedSoundWav(wavBytes = wavBytes, displayName = recordedName)
        },
        onMicMultiChunkExport = { export ->
            uiState.showMicRecordDialog = false
            uiState.studioInitialPcm = null
            uiState.studioInitialClipName = null
            uiState.stageMultiChunkSoundExport(export)
        },
        onDismissMic = {
            uiState.showMicRecordDialog = false
            uiState.studioInitialPcm = null
            uiState.studioInitialClipName = null
        },
    )

    PbrScannerDialogHost(
        visible = uiState.showPbrScannerDialog,
        maxDimension = host.session.localTextures.maxDimension,
        memoryTrimEvents = host.creativeToolTrimEvent,
        onDismiss = { uiState.showPbrScannerDialog = false },
        onPbrCaptured = { maps, label -> uiState.ingestSynthesizedPbrMaps(maps = maps, displayName = label) },
    )
}

@Composable
private fun AssetUploadSourcePane(
    host: ViewerHost,
    uiState: AssetUploadUiState,
    activePbrPack: PbrPackUploadSession?,
    deviceTier: DeviceTier,
    filamentApiPreference: FilamentGraphicsApi,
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
            selectedKind = uiState.kind,
            onSelectKind = { assetKind ->
                if (uiState.kind != assetKind) {
                    uiState.resetBeforePbrStaging()
                    uiState.kind = assetKind
                    uiState.fileName = ""
                    uiState.rawBytes = null
                    uiState.inspection = null
                    uiState.imagePreviewBitmap = null
                    uiState.pbrPackSession = null
                    uiState.meshUploadOptions = MeshUploadOptions()
                    uiState.meshStage = MeshConversionStage.NO_FILE
                }
            },
        )

        ThemedSectionTitle(stringResource(R.string.world_upload_step_choose_file))
        AssetUploadFilePickerControls(
            kind = uiState.kind,
            fileName = uiState.fileName,
            onPickPhoto = onPickPhoto,
            onCaptureCamera = onCaptureCamera,
            onScanPbrMaterial = onScanPbrMaterial,
            onRecordMic = onRecordMic,
            onPickDocument = onPickDocument,
        )

        if (uiState.transcodingBusy) {
            LinkpointLoadingState(
                modifier = Modifier.fillMaxWidth(),
                layout = LinkpointLoadingLayout.Block,
                label = stringResource(R.string.upload_encoding_on_device, uiState.kind.shortLabelLocalized()),
            )
        }

        uiState.parseError?.let { err ->
            Text(
                text = err,
                color = cs.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.linkpointPoliteStatus().testTag("upload_parse_error"),
            )
        }

        val activeSubject = uiState.arPreviewSubject
        if (activeSubject != null) {
            ArSpatialInspectorSheet(
                subject = activeSubject,
                onDismiss = { uiState.arPreviewSubject = null },
                host = host,
                deviceTier = deviceTier,
                memoryBudgetProfile = host.memoryBudgetProfile,
                filamentApiPreference = filamentApiPreference,
            )
        }

        if (uiState.kind == UploadAssetKind.MESH) {
            ColladaToGltfPipelineCard(
                fileName = uiState.fileName,
                rawByteSize = uiState.rawBytes?.size ?: (uiState.inspection as? AssetInspection.Mesh)?.glbBytes?.size ?: 0,
                stage = uiState.meshStage,
                options = uiState.colladaOptions,
                meshInspection = uiState.inspection as? AssetInspection.Mesh,
                meshUploadOptions = uiState.meshUploadOptions,
                onOptionsChanged = { nextOpts ->
                    uiState.colladaOptions = nextOpts
                    uiState.invalidateQuote()
                    val currentRaw = uiState.rawBytes
                    if (currentRaw != null && AssetUploadLogic.isColladaSource(uiState.fileName, currentRaw)) {
                        uiState.meshStage = MeshConversionStage.COLLADA_LOADED_PENDING_CONVERSION
                        uiState.statusNotice = ctx.getString(R.string.commerce_upload_notice_conversion_options_updated)
                    }
                },
                onMeshUploadOptionsChanged = { nextMeshOpts ->
                    uiState.applyMeshUploadOptions(nextMeshOpts)
                },
                onPickCustomLodFile = onPickCustomLodFile,
                onPickCustomPhysicsFile = onPickCustomPhysicsFile,
                onRunConversion = {
                    val bytes = uiState.rawBytes
                    if (bytes != null) {
                        uiState.runColladaConversion(
                            bytes,
                            uiState.fileName.ifBlank { "mesh.dae" },
                            uiState.colladaOptions,
                            uiState.meshUploadOptions,
                        )
                    }
                },
                onExportGlb = onExportGlb,
                onPreviewInAr = {
                    val mesh = uiState.inspection as? AssetInspection.Mesh
                    if (mesh != null && mesh.llMeshBytes.isNotEmpty()) {
                        val title = uiState.assetName.ifBlank {
                            uiState.fileName.ifBlank { "Mesh Upload" }
                        }
                        uiState.arPreviewSubject = ArSpatialSubjectAdapter.fromMeshUpload(
                            title = title,
                            llMeshBytes = mesh.llMeshBytes,
                            boundsSizeMeters = mesh.lodPackage.boundsSize,
                            highTriangles = mesh.lodPackage.highTriangles,
                            mediumTriangles = mesh.lodPackage.mediumTriangles,
                            lowTriangles = mesh.lodPackage.lowTriangles,
                            lowestTriangles = mesh.lodPackage.lowestTriangles,
                            resolvedFaces = mesh.lodPackage.resolvedFaces,
                            embeddedTextures = mesh.transcodedEmbeddedTextures ?: mesh.embeddedTextures,
                        )
                    }
                },
            )
        } else if (activePbrPack != null) {
            PbrPackUploadSummaryCard(
                pack = activePbrPack,
                onToggleApplyAfterUpload = { enabled ->
                    uiState.pbrPackSession = activePbrPack.copy(applyToPreviewedFacesAfterUpload = enabled)
                },
            )
        } else {
            uiState.inspection?.let { info ->
                NonMeshAssetInspectionCard(
                    inspection = info,
                    imagePreviewBitmap = uiState.imagePreviewBitmap,
                    bvhOptions = uiState.bvhOptions,
                    onBvhOptionsChanged = { nextOpts ->
                        uiState.bvhOptions = nextOpts
                        val bytes = uiState.rawBytes
                        if (bytes != null && uiState.kind == UploadAssetKind.ANIMATION) {
                            uiState.runBvhEncode(bytes, uiState.fileName.ifBlank { "animation.bvh" }, nextOpts)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun AssetUploadMetadataPane(
    host: ViewerHost,
    uiState: AssetUploadUiState,
    initialFolderId: UUID?,
    hasUploadCap: Boolean,
    connected: Boolean,
    targetFolderName: String,
) {
    val ctx = LocalContext.current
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
            useCurrentFolder = uiState.useCurrentFolder,
            onUseCurrentFolderChange = { uiState.useCurrentFolder = it },
            kind = uiState.kind,
            assetName = uiState.assetName,
            onAssetNameChange = { uiState.assetName = it },
            assetDesc = uiState.assetDesc,
            onAssetDescChange = { uiState.assetDesc = it },
            invalidateQuote = uiState::invalidateQuote,
        )

        UploadStudioNextOwnerPermissionsRow(
            permModify = uiState.permModify,
            permCopy = uiState.permCopy,
            permTransfer = uiState.permTransfer,
            onToggleModify = {
                uiState.permModify = !uiState.permModify
                uiState.permManuallyEdited = true
                uiState.invalidateQuote()
            },
            onToggleCopy = {
                uiState.permCopy = !uiState.permCopy
                if (!uiState.permCopy && !uiState.permTransfer) uiState.permTransfer = true
                uiState.permManuallyEdited = true
                uiState.invalidateQuote()
            },
            onToggleTransfer = {
                uiState.permTransfer = !uiState.permTransfer
                if (!uiState.permCopy && !uiState.permTransfer) uiState.permCopy = true
                uiState.permManuallyEdited = true
                uiState.invalidateQuote()
            },
        )

        UploadStudioStatusAndReceiptsSection(
            kind = uiState.kind,
            quoteState = uiState.quoteState,
            uploading = uiState.uploading,
            statusNotice = uiState.statusNotice,
            uploadError = uiState.uploadError,
            receipts = uiState.receipts,
            onCopyUuid = { uuid ->
                val cm = ctx.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(
                    ClipData.newPlainText(
                        ctx.getString(FeatureInventoryR.string.inventory_properties_asset_uuid),
                        uuid.toString(),
                    ),
                )
                uiState.statusNotice = ctx.getString(FeatureSocialR.string.commerce_upload_notice_copied_uuid, uuid.toString())
            },
        )
    }
}

@Composable
private fun CompanionSoundLslBanner(
    state: CompanionSoundLslState,
    connected: Boolean,
    onCopyScript: (String) -> Unit,
    onSaveToInventory: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    var showPreview by remember { mutableStateOf(false) }
    val resolvedSource = remember(state.chunkNames, state.chunkDurationsSec, state.uploadedUuidByChunkName, state.loopPlayback) {
        state.resolvedScriptSource()
    }
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("bulk_companion_lsl_banner"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            Text(
                text = stringResource(R.string.upload_sound_studio_lsl_banner_title, state.scriptName),
                style = MaterialTheme.typography.titleSmall,
                color = cs.onSurface,
            )
            Text(
                text = pluralStringResource(
                    R.plurals.upload_sound_studio_lsl_banner_summary,
                    state.chunkNames.size,
                    state.linkedUuidCount,
                    state.chunkNames.size,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            state.savedItemName?.let { savedName ->
                Text(
                    text = stringResource(R.string.upload_sound_studio_lsl_saved_notice, savedName),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.primary,
                    modifier = Modifier.testTag("bulk_companion_lsl_saved"),
                )
            }
            state.saveError?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.error,
                    modifier = Modifier.testTag("bulk_companion_lsl_error"),
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(density.microSpacing),
            ) {
                ThemedButton(
                    onClick = { showPreview = true },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier.testTag("bulk_companion_lsl_preview_btn"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.upload_mic_studio_preview_lsl))
                }
                ThemedButton(
                    onClick = { onCopyScript(resolvedSource) },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier.testTag("bulk_companion_lsl_copy_btn"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.upload_mic_studio_copy_lsl))
                }
                ThemedButton(
                    onClick = onSaveToInventory,
                    variant = ThemedButtonVariant.PRIMARY,
                    enabled = connected && !state.savingToInventory,
                    modifier = Modifier.testTag("bulk_companion_lsl_save_btn"),
                ) {
                    Text(
                        stringResource(
                            if (state.savingToInventory) {
                                R.string.upload_sound_studio_lsl_saving
                            } else {
                                R.string.upload_sound_studio_lsl_save_to_inventory
                            },
                        ),
                    )
                }
            }
        }
    }
    if (showPreview) {
        SoundStudioLslPreviewDialog(
            scriptSource = resolvedSource,
            onCopy = { onCopyScript(resolvedSource) },
            onDismiss = { showPreview = false },
        )
    }
}
