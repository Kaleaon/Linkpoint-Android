package app.linkpoint.viewer.host

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.linkpoint.core.image.SynthesizedPbrMaps
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.AppAudioFocusCoordinator
import app.linkpoint.viewer.data.GridWebViewStorageManager
import app.linkpoint.viewer.ui.CameraCaptureMode
import app.linkpoint.viewer.ui.CameraSessionBinder
import app.linkpoint.viewer.ui.FeatureWorldToolsHostBridge
import app.linkpoint.viewer.ui.SlurlWebViewController
import kotlinx.coroutines.flow.StateFlow
import app.linkpoint.viewer.ui.CameraTextureCaptureDialog as FeatureCameraTextureCaptureDialog
import app.linkpoint.viewer.ui.EstateTerrainTabContent as FeatureEstateTerrainTabContent
import app.linkpoint.viewer.ui.SlurlWebView as FeatureSlurlWebView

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
            },
        )
    }
}
