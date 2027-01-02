package app.linkpoint.viewer.ui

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
import app.linkpoint.viewer.world.DisplayPowerTelemetry
import app.linkpoint.viewer.world.RenderBackendStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/**
 * Host bridge supplying cross-feature dialogs, tabs, and views to `:feature-world-tools`
 * (such as `CameraTextureCaptureDialog`, `EstateTerrainTabContent`, `SlurlWebView`,
 * `BuildStudioSheet`, `ObjectBackupExportDialog`, wishlist pin actions, QR pairing/scanning,
 * Phototools look compare, landmark dialogs, spend guardrails, and cockpit cross-feature tabs).
 *
 * Installed automatically by `:app`'s `AppViewerHostBridge.installIfNeeded()`. Defaults to no-op
 * composables in standalone `:feature-world-tools` unit tests.
 */
object FeatureWorldToolsHostBridge {
    interface Modals {
        @Composable
        fun CameraTextureCaptureDialog(
            mode: CameraCaptureMode = CameraCaptureMode.DIFFUSE_TEXTURE,
            isConfirmBusy: Boolean = false,
            maxDimension: Int,
            memoryTrimEvents: StateFlow<ViewerHost.MemoryTrimEvent>? = null,
            cameraSessionBinder: CameraSessionBinder? = null,
            initialCapturedBitmap: Bitmap? = null,
            onCaptured: (Bitmap, String) -> Unit,
            onPbrCaptured: ((SynthesizedPbrMaps, String) -> Unit)? = null,
            onDismiss: () -> Unit,
        ) {
        }

        @Composable
        fun EstateTerrainTabContent(
            host: ViewerHost,
            isConnected: Boolean,
            canEdit: Boolean,
            disconnectedMsg: String,
            onStatus: (String) -> Unit,
        ) {
        }

        @Composable
        fun SlurlWebView(
            url: String,
            reloadKey: String,
            onSlurlSelected: (SlurlDestination) -> Unit,
            modifier: Modifier = Modifier,
            gridCacheKey: String = "",
            webViewStorage: GridWebViewStorageManager? = null,
            audioFocusCoordinator: AppAudioFocusCoordinator? = null,
            controller: SlurlWebViewController = rememberSlurlWebViewController(),
            contentDescription: String? = null,
            appLanguageTag: String = "",
        ) {
        }

        @Composable
        fun BuildStudioSheet(
            host: ViewerHost,
            selectedObject: SimObject?,
            initialTab: BuildStudioTab = BuildStudioTab.OBJECT,
            multiSelectEnabled: Boolean = false,
            selectedLocalIds: List<Long> = emptyList(),
            onLinkSelected: () -> Unit = {},
            onClearMultiSelect: () -> Unit = {},
            onClose: () -> Unit,
            embeddedInSheet: Boolean = false,
            includePanelChrome: Boolean = true,
            modifier: Modifier = Modifier,
        ) {
        }

        @Composable
        fun ObjectBackupExportDialog(
            session: ViewerSession,
            targetLocalId: Long,
            fallbackName: String,
            onDismiss: () -> Unit,
            onStatus: (String, Boolean) -> Unit,
            deviceTierDefaults: DeviceTierDefaults,
            legacyMaterialFetcher: LegacyMaterialFetcher,
        ) {
        }

        @Composable
        fun WorldActionPinWishlistChip(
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
        }

        @Composable
        fun WorldActionPinWishlistDialogButton(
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
        }

        @Composable
        fun ChatScreen(host: ViewerHost) {
        }

        @Composable
        fun PeopleHubScreen(host: ViewerHost) {
        }

        @Composable
        fun InventoryScreen(host: ViewerHost) {
        }

        @Composable
        fun rememberPhototoolsLiveSplitAvailability(
            host: ViewerHost,
            batterySaverEnabled: Boolean,
            displayTelemetry: DisplayPowerTelemetry,
            renderBackendStatus: RenderBackendStatus,
            stereoPreviewEnabled: Boolean? = null,
            capturingPanorama: Boolean = false,
        ): LiveSplitWipeAvailability = LiveSplitWipeAvailability(available = false)

        @Composable
        fun PhototoolsLookCompareBarHost(
            host: ViewerHost,
            backendCapability: PhototoolsBackendCapability,
            liveSplitAvailability: LiveSplitWipeAvailability,
            currentFilterLabel: String,
            snackbarHostState: SnackbarHostState?,
            snackbarScope: CoroutineScope,
        ) {
        }

        @Composable
        fun QrPairingSheet(
            title: String,
            qrPayload: String?,
            summaryRows: List<Pair<String, String>>,
            isSensitive: Boolean,
            copyActionLabel: String,
            onCopyClick: () -> Unit,
            onDismiss: () -> Unit,
            onScanQrClick: (() -> Unit)? = null,
        ) {
        }

        @Composable
        fun rememberQrScannerLauncher(
            onPayloadScanned: (PairingPayload) -> Unit,
            onScanError: (String) -> Unit,
        ): () -> Unit = {}

        @Composable
        fun PlacesCreateLandmarkDialog(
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
            dialogTag: String = "places_create_landmark_dialog",
            nameInputTag: String = "places_create_landmark_name_input",
            descriptionInputTag: String = "places_create_landmark_description_input",
            folderSelectorTag: String = "places_create_landmark_folder_selector",
            folderOptionTagPrefix: String = "places_create_landmark_folder_option_",
            pinSwitchTag: String = "places_create_landmark_pin_switch",
            saveButtonTag: String = "places_create_landmark_save_button",
            cancelButtonTag: String = "places_create_landmark_cancel_button",
        ) {
        }

        @Composable
        fun EditLandmarkDialog(
            initialName: String,
            initialDescription: String,
            enabled: Boolean,
            onDismiss: () -> Unit,
            onSave: (name: String, description: String) -> Unit,
            modifier: Modifier = Modifier,
            nameInputModifier: Modifier = Modifier,
            descriptionInputModifier: Modifier = Modifier,
        ) {
        }

        @Composable
        fun SpendGuardrailBanner(
            evaluation: SpendGuardrailEvaluation,
            paymentAmount: Int,
            acknowledged: Boolean,
            onAcknowledgedChange: (Boolean) -> Unit,
            bannerTestTag: String,
            ackToggleTestTag: String,
            modifier: Modifier = Modifier,
            onAdjustGuardrails: (() -> Unit)? = null,
            adjustGuardrailsTestTag: String = "guardrail_adjust_button",
        ) {
        }

        @Composable
        fun SpendGuardrailsConfigDialog(
            host: ViewerHost,
            initialConfig: LindenSpendGuardrailConfig,
            onDismiss: () -> Unit,
            onSave: (LindenSpendGuardrailConfig) -> Unit,
        ) {
        }
    }

    private object NoOpModals : Modals

    @Volatile
    var modals: Modals = NoOpModals
        private set

    fun install(modals: Modals) {
        this.modals = modals
    }
}
