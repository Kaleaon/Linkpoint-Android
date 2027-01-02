package app.linkpoint.viewer.host

import android.graphics.Bitmap
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.SynthesizedPbrMaps
import app.linkpoint.core.model.LandmarkFolderTree
import app.linkpoint.core.scene.LegacyMaterialFetcher
import app.linkpoint.core.scene.LiveSplitWipeAvailability
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.AppAudioFocusCoordinator
import app.linkpoint.viewer.data.GridWebViewStorageManager
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.SpendGuardrailEvaluation
import app.linkpoint.viewer.ui.BuildStudioTab
import app.linkpoint.viewer.ui.CameraCaptureMode
import app.linkpoint.viewer.ui.CameraSessionBinder
import app.linkpoint.viewer.ui.FeatureWorldToolsHostBridge
import app.linkpoint.viewer.ui.PhototoolsBackendCapability
import app.linkpoint.viewer.ui.SlurlWebViewController
import app.linkpoint.viewer.ui.qr.QrSummaryRow
import app.linkpoint.viewer.world.DisplayPowerTelemetry
import app.linkpoint.viewer.world.RenderBackendStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID
import app.linkpoint.viewer.ui.BuildStudioSheet as FeatureBuildStudioSheet
import app.linkpoint.viewer.ui.CameraTextureCaptureDialog as FeatureCameraTextureCaptureDialog
import app.linkpoint.viewer.ui.ChatScreen as FeatureChatScreen
import app.linkpoint.viewer.ui.EditLandmarkDialog as FeatureEditLandmarkDialog
import app.linkpoint.viewer.ui.EstateTerrainTabContent as FeatureEstateTerrainTabContent
import app.linkpoint.viewer.ui.InventoryScreen as FeatureInventoryScreen
import app.linkpoint.viewer.ui.ObjectBackupExportDialog as FeatureObjectBackupExportDialog
import app.linkpoint.viewer.ui.PeopleHubScreen as AppPeopleHubScreen
import app.linkpoint.viewer.ui.PhototoolsLookCompareBarHost as AppPhototoolsLookCompareBarHost
import app.linkpoint.viewer.ui.PlacesCreateLandmarkDialog as FeaturePlacesCreateLandmarkDialog
import app.linkpoint.viewer.ui.SlurlWebView as FeatureSlurlWebView
import app.linkpoint.viewer.ui.SpendGuardrailBanner as AppSpendGuardrailBanner
import app.linkpoint.viewer.ui.SpendGuardrailsConfigDialog as AppSpendGuardrailsConfigDialog
import app.linkpoint.viewer.ui.WorldActionPinWishlistChip as FeatureWorldActionPinWishlistChip
import app.linkpoint.viewer.ui.WorldActionPinWishlistDialogButton as FeatureWorldActionPinWishlistDialogButton
import app.linkpoint.viewer.ui.qr.QrPairingSheet as AppQrPairingSheet
import app.linkpoint.viewer.ui.qr.rememberQrScannerLauncher as appRememberQrScannerLauncher
import app.linkpoint.viewer.ui.rememberPhototoolsLiveSplitAvailability as appRememberPhototoolsLiveSplitAvailability

internal object AppFeatureWorldToolsHostBridge {
    fun install() {
        FeatureWorldToolsHostBridge.install(
            object : FeatureWorldToolsHostBridge.Modals {
                @Composable
                override fun CameraTextureCaptureDialog(
                    mode: CameraCaptureMode,
                    isConfirmBusy: Boolean,
                    maxDimension: Int,
                    memoryTrimEvents: StateFlow<ViewerHost.MemoryTrimEvent>?,
                    cameraSessionBinder: CameraSessionBinder?,
                    initialCapturedBitmap: Bitmap?,
                    onCaptured: (Bitmap, String) -> Unit,
                    onPbrCaptured: ((SynthesizedPbrMaps, String) -> Unit)?,
                    onDismiss: () -> Unit,
                ) {
                    FeatureCameraTextureCaptureDialog(
                        mode = mode,
                        isConfirmBusy = isConfirmBusy,
                        maxDimension = maxDimension,
                        memoryTrimEvents = memoryTrimEvents,
                        cameraSessionBinder = cameraSessionBinder,
                        initialCapturedBitmap = initialCapturedBitmap,
                        onCaptured = onCaptured,
                        onPbrCaptured = onPbrCaptured,
                        onDismiss = onDismiss,
                    )
                }

                @Composable
                override fun EstateTerrainTabContent(
                    host: ViewerHost,
                    isConnected: Boolean,
                    canEdit: Boolean,
                    disconnectedMsg: String,
                    onStatus: (String) -> Unit,
                ) {
                    FeatureEstateTerrainTabContent(
                        host = host,
                        isConnected = isConnected,
                        canEdit = canEdit,
                        disconnectedMsg = disconnectedMsg,
                        onStatus = onStatus,
                    )
                }

                @Composable
                override fun SlurlWebView(
                    url: String,
                    reloadKey: String,
                    onSlurlSelected: (SlurlDestination) -> Unit,
                    modifier: Modifier,
                    gridCacheKey: String,
                    webViewStorage: GridWebViewStorageManager?,
                    audioFocusCoordinator: AppAudioFocusCoordinator?,
                    controller: SlurlWebViewController,
                    contentDescription: String?,
                    appLanguageTag: String,
                ) {
                    FeatureSlurlWebView(
                        url = url,
                        reloadKey = reloadKey,
                        onSlurlSelected = onSlurlSelected,
                        modifier = modifier,
                        gridCacheKey = gridCacheKey,
                        webViewStorage = webViewStorage,
                        audioFocusCoordinator = audioFocusCoordinator,
                        controller = controller,
                        contentDescription = contentDescription,
                        appLanguageTag = appLanguageTag,
                    )
                }

                @Composable
                override fun BuildStudioSheet(
                    host: ViewerHost,
                    selectedObject: SimObject?,
                    initialTab: BuildStudioTab,
                    multiSelectEnabled: Boolean,
                    selectedLocalIds: List<Long>,
                    onLinkSelected: () -> Unit,
                    onClearMultiSelect: () -> Unit,
                    onClose: () -> Unit,
                    embeddedInSheet: Boolean,
                    includePanelChrome: Boolean,
                    modifier: Modifier,
                ) {
                    FeatureBuildStudioSheet(
                        host = host,
                        selectedObject = selectedObject,
                        initialTab = initialTab,
                        multiSelectEnabled = multiSelectEnabled,
                        selectedLocalIds = selectedLocalIds,
                        onLinkSelected = onLinkSelected,
                        onClearMultiSelect = onClearMultiSelect,
                        onClose = onClose,
                        embeddedInSheet = embeddedInSheet,
                        includePanelChrome = includePanelChrome,
                        modifier = modifier,
                    )
                }

                @Composable
                override fun ObjectBackupExportDialog(
                    session: ViewerSession,
                    targetLocalId: Long,
                    fallbackName: String,
                    onDismiss: () -> Unit,
                    onStatus: (String, Boolean) -> Unit,
                    deviceTierDefaults: DeviceTierDefaults,
                    legacyMaterialFetcher: LegacyMaterialFetcher,
                ) {
                    FeatureObjectBackupExportDialog(
                        session = session,
                        targetLocalId = targetLocalId,
                        fallbackName = fallbackName,
                        onDismiss = onDismiss,
                        onStatus = onStatus,
                        deviceTierDefaults = deviceTierDefaults,
                        legacyMaterialFetcher = legacyMaterialFetcher,
                    )
                }

                @Composable
                override fun WorldActionPinWishlistChip(
                    host: ViewerHost,
                    itemName: String,
                    creatorName: String,
                    priceLinden: Int,
                    x: Float,
                    y: Float,
                    z: Float,
                    objectId: String?,
                    onStatus: (String) -> Unit,
                ) {
                    FeatureWorldActionPinWishlistChip(
                        host = host,
                        displayName = itemName,
                        creatorName = creatorName,
                        salePrice = priceLinden,
                        worldX = x,
                        worldY = y,
                        worldZ = z,
                        vendorObjectId = objectId,
                        onPinnedFeedback = onStatus,
                    )
                }

                @Composable
                override fun WorldActionPinWishlistDialogButton(
                    host: ViewerHost,
                    itemName: String,
                    creatorName: String,
                    priceLinden: Int,
                    x: Float,
                    y: Float,
                    z: Float,
                    objectId: String?,
                    onStatus: (String) -> Unit,
                ) {
                    FeatureWorldActionPinWishlistDialogButton(
                        host = host,
                        displayName = itemName,
                        creatorName = creatorName,
                        salePrice = priceLinden,
                        worldX = x,
                        worldY = y,
                        worldZ = z,
                        vendorObjectId = objectId,
                        onPinnedFeedback = onStatus,
                    )
                }

                @Composable
                override fun ChatScreen(host: ViewerHost) {
                    FeatureChatScreen(host)
                }

                @Composable
                override fun PeopleHubScreen(host: ViewerHost) {
                    AppPeopleHubScreen(host)
                }

                @Composable
                override fun InventoryScreen(host: ViewerHost) {
                    FeatureInventoryScreen(host)
                }

                @Composable
                override fun rememberPhototoolsLiveSplitAvailability(
                    host: ViewerHost,
                    batterySaverEnabled: Boolean,
                    displayTelemetry: DisplayPowerTelemetry,
                    renderBackendStatus: RenderBackendStatus,
                    stereoPreviewEnabled: Boolean?,
                    capturingPanorama: Boolean,
                ): LiveSplitWipeAvailability = appRememberPhototoolsLiveSplitAvailability(
                    host = host,
                    batterySaverEnabled = batterySaverEnabled,
                    displayTelemetry = displayTelemetry,
                    renderBackendStatus = renderBackendStatus,
                    stereoPreviewEnabled = stereoPreviewEnabled,
                    capturingPanorama = capturingPanorama,
                )

                @Composable
                override fun PhototoolsLookCompareBarHost(
                    host: ViewerHost,
                    backendCapability: PhototoolsBackendCapability,
                    liveSplitAvailability: LiveSplitWipeAvailability,
                    currentFilterLabel: String,
                    snackbarHostState: SnackbarHostState?,
                    snackbarScope: CoroutineScope,
                ) {
                    AppPhototoolsLookCompareBarHost(
                        host = host,
                        backendCapability = backendCapability,
                        liveSplitAvailability = liveSplitAvailability,
                        currentFilterLabel = currentFilterLabel,
                        snackbarHostState = snackbarHostState,
                        snackbarScope = snackbarScope,
                    )
                }

                @Composable
                override fun QrPairingSheet(
                    title: String,
                    qrPayload: String?,
                    summaryRows: List<Pair<String, String>>,
                    isSensitive: Boolean,
                    copyActionLabel: String,
                    onCopyClick: () -> Unit,
                    onDismiss: () -> Unit,
                    onScanQrClick: (() -> Unit)?,
                ) {
                    AppQrPairingSheet(
                        title = title,
                        qrPayload = qrPayload,
                        summaryRows = summaryRows.map { (label, value) -> QrSummaryRow(label, value) },
                        isSensitive = isSensitive,
                        copyActionLabel = copyActionLabel,
                        onCopyClick = onCopyClick,
                        onDismiss = onDismiss,
                        onScanQrClick = onScanQrClick,
                    )
                }

                @Composable
                override fun rememberQrScannerLauncher(
                    onPayloadScanned: (PairingPayload) -> Unit,
                    onScanError: (String) -> Unit,
                ): () -> Unit = appRememberQrScannerLauncher(
                    onPayloadScanned = onPayloadScanned,
                    onScanError = onScanError,
                )

                @Composable
                override fun PlacesCreateLandmarkDialog(
                    host: ViewerHost,
                    landmarkTree: LandmarkFolderTree,
                    isConnected: Boolean,
                    createNameInput: String,
                    onCreateNameChange: (String) -> Unit,
                    createDescInput: String,
                    onCreateDescChange: (String) -> Unit,
                    createPinToFavorites: Boolean,
                    onCreatePinChange: (Boolean) -> Unit,
                    createTargetFolderId: UUID?,
                    onCreateTargetFolderChange: (UUID) -> Unit,
                    disconnectedMsg: String,
                    createdMsg: String,
                    createdPinnedMsg: String,
                    createFailedMsg: String,
                    onDismiss: () -> Unit,
                    onFolderExpanded: (UUID) -> Unit,
                    onStatus: (isError: Boolean, message: String) -> Unit,
                    dialogTag: String,
                    nameInputTag: String,
                    descriptionInputTag: String,
                    folderSelectorTag: String,
                    folderOptionTagPrefix: String,
                    pinSwitchTag: String,
                    saveButtonTag: String,
                    cancelButtonTag: String,
                ) {
                    FeaturePlacesCreateLandmarkDialog(
                        host = host,
                        landmarkTree = landmarkTree,
                        isConnected = isConnected,
                        createNameInput = createNameInput,
                        onCreateNameChange = onCreateNameChange,
                        createDescInput = createDescInput,
                        onCreateDescChange = onCreateDescChange,
                        createPinToFavorites = createPinToFavorites,
                        onCreatePinChange = onCreatePinChange,
                        createTargetFolderId = createTargetFolderId,
                        onCreateTargetFolderChange = onCreateTargetFolderChange,
                        disconnectedMsg = disconnectedMsg,
                        createdMsg = createdMsg,
                        createdPinnedMsg = createdPinnedMsg,
                        createFailedMsg = createFailedMsg,
                        onDismiss = onDismiss,
                        onFolderExpanded = onFolderExpanded,
                        onStatus = onStatus,
                        dialogTag = dialogTag,
                        nameInputTag = nameInputTag,
                        descriptionInputTag = descriptionInputTag,
                        folderSelectorTag = folderSelectorTag,
                        folderOptionTagPrefix = folderOptionTagPrefix,
                        pinSwitchTag = pinSwitchTag,
                        saveButtonTag = saveButtonTag,
                        cancelButtonTag = cancelButtonTag,
                    )
                }

                @Composable
                override fun EditLandmarkDialog(
                    initialName: String,
                    initialDescription: String,
                    enabled: Boolean,
                    onDismiss: () -> Unit,
                    onSave: (name: String, description: String) -> Unit,
                    modifier: Modifier,
                    nameInputModifier: Modifier,
                    descriptionInputModifier: Modifier,
                ) {
                    FeatureEditLandmarkDialog(
                        initialName = initialName,
                        initialDescription = initialDescription,
                        enabled = enabled,
                        onDismiss = onDismiss,
                        onSave = onSave,
                        modifier = modifier,
                        nameInputModifier = nameInputModifier,
                        descriptionInputModifier = descriptionInputModifier,
                    )
                }

                @Composable
                override fun SpendGuardrailBanner(
                    evaluation: SpendGuardrailEvaluation,
                    paymentAmount: Int,
                    acknowledged: Boolean,
                    onAcknowledgedChange: (Boolean) -> Unit,
                    bannerTestTag: String,
                    ackToggleTestTag: String,
                    modifier: Modifier,
                    onAdjustGuardrails: (() -> Unit)?,
                    adjustGuardrailsTestTag: String,
                ) {
                    AppSpendGuardrailBanner(
                        evaluation = evaluation,
                        paymentAmount = paymentAmount,
                        acknowledged = acknowledged,
                        onAcknowledgedChange = onAcknowledgedChange,
                        bannerTestTag = bannerTestTag,
                        ackToggleTestTag = ackToggleTestTag,
                        modifier = modifier,
                        onAdjustGuardrails = onAdjustGuardrails,
                        adjustGuardrailsTestTag = adjustGuardrailsTestTag,
                    )
                }

                @Composable
                override fun SpendGuardrailsConfigDialog(
                    host: ViewerHost,
                    initialConfig: LindenSpendGuardrailConfig,
                    onDismiss: () -> Unit,
                    onSave: (LindenSpendGuardrailConfig) -> Unit,
                ) {
                    AppSpendGuardrailsConfigDialog(
                        host = host,
                        initialConfig = initialConfig,
                        onDismiss = onDismiss,
                        onSave = onSave,
                    )
                }
            },
        )
    }
}
