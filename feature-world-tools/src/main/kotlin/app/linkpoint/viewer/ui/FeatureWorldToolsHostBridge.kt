package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.linkpoint.core.image.SynthesizedPbrMaps
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.AppAudioFocusCoordinator
import app.linkpoint.viewer.data.GridWebViewStorageManager
import kotlinx.coroutines.flow.StateFlow

/**
 * Host bridge supplying cross-feature dialogs, tabs, and views to `:feature-world-tools`
 * (such as `CameraTextureCaptureDialog`, `EstateTerrainTabContent`, and `SlurlWebView`).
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
    }

    private object NoOpModals : Modals

    @Volatile
    var modals: Modals = NoOpModals
        private set

    fun install(modals: Modals) {
        this.modals = modals
    }
}
