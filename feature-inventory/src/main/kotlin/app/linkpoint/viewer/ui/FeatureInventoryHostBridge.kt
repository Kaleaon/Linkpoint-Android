package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import app.linkpoint.core.image.LocalTextureEntry
import app.linkpoint.viewer.ViewerHost
import java.util.UUID

/**
 * Host bridge supplying cross-feature modal sheets and dialogs to `:feature-inventory`
 * (such as the camera color eyedropper, local mesh manager, and local texture sketchpad).
 *
 * Installed automatically by `:app`'s `AppViewerHostBridge.installIfNeeded()`. Defaults to no-op
 * composables in standalone `:feature-inventory` unit tests.
 */
object FeatureInventoryHostBridge {
    interface Modals {
        @Composable
        fun CameraColorEyedropperDialog(
            hasCameraHardware: Boolean,
            cameraPermissionGranted: Boolean,
            cameraPermissionDenied: Boolean,
            onRequestCameraPermission: () -> Unit,
            onColorSelected: (Int) -> Unit,
            onDismiss: () -> Unit,
            onFallbackToManualPicker: () -> Unit,
            cameraSessionBinder: Any? = null,
            isCameraPermissionPermanentlyDenied: Boolean = false,
            onOpenAppSettings: () -> Unit = {},
        ) {
        }

        @Composable
        fun LocalMeshManagerSheet(
            host: ViewerHost,
            onDismiss: () -> Unit,
            initialTargetMode: LocalMeshTargetMode = LocalMeshTargetMode.SELECTED_PRIM,
            initialTargetLocalId: Long? = null,
        ) {
        }

        @Composable
        fun LocalTextureSketchpadDialog(
            host: ViewerHost,
            displayName: String,
            initialUvOverlay: SecondLifeUvOverlay = SecondLifeUvOverlay.NONE,
            initialLocalTextureId: UUID? = null,
            targetSubtitle: String? = null,
            onBoundLocalTexture: (LocalTextureEntry) -> Unit,
            onPromoteToUpload: (UUID) -> Unit,
            onDismiss: () -> Unit,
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
