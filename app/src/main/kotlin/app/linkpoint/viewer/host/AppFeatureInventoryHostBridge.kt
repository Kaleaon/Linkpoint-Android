package app.linkpoint.viewer.host

import android.content.Context
import androidx.compose.runtime.Composable
import app.linkpoint.core.image.LocalTextureEntry
import app.linkpoint.core.model.AttachConflictPreview
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.AttachmentConflictHostBridge
import app.linkpoint.viewer.ui.AttachmentConflictHostRenderer
import app.linkpoint.viewer.ui.AttachmentPointFilter
import app.linkpoint.viewer.ui.CameraColorSessionBinder
import app.linkpoint.viewer.ui.FeatureInventoryHostBridge
import app.linkpoint.viewer.ui.LocalMeshTargetMode
import app.linkpoint.viewer.ui.OutfitStatusMessage
import app.linkpoint.viewer.ui.SecondLifeUvOverlay
import java.util.UUID
import app.linkpoint.viewer.ui.CameraColorEyedropperDialog as FeatureCameraColorEyedropperDialog
import app.linkpoint.viewer.ui.LocalMeshManagerSheet as FeatureLocalMeshManagerSheet
import app.linkpoint.viewer.ui.LocalTextureSketchpadDialog as FeatureLocalTextureSketchpadDialog
import app.linkpoint.viewer.ui.OutfitsWornAttachPickerAndConflictHost as FeatureOutfitsWornAttachPickerAndConflictHost

internal object AppFeatureInventoryHostBridge {
    fun install() {
        AttachmentConflictHostBridge.install(
            object : AttachmentConflictHostRenderer {
                @Composable
                override fun OutfitsWornAttachPickerAndConflictHost(
                    host: ViewerHost,
                    ctx: Context,
                    isConnected: Boolean,
                    isOutfitMutationBusy: Boolean,
                    rlvaEnabled: Boolean,
                    rlvaRestrictions: Any?,
                    wornAttachmentIds: Set<UUID>,
                    selfAttachmentRevision: Long,
                    activeLocaleTags: String,
                    occupancySnapshot: AttachmentOccupancySnapshot,
                    attachPickerItem: InventoryItem?,
                    attachPickerInitialFilter: AttachmentPointFilter,
                    pendingAttachConflict: AttachConflictPreview?,
                    onDismissAttachPicker: () -> Unit,
                    onShowAttachPickerForFreeSlot: (InventoryItem) -> Unit,
                    onSetPendingAttachConflict: (AttachConflictPreview?) -> Unit,
                    onStatus: (OutfitStatusMessage) -> Unit,
                    onAttachResult: (InventoryItem, OutfitActionResult) -> Unit,
                ) {
                    FeatureOutfitsWornAttachPickerAndConflictHost(
                        host = host,
                        ctx = ctx,
                        isConnected = isConnected,
                        isOutfitMutationBusy = isOutfitMutationBusy,
                        rlvaEnabled = rlvaEnabled,
                        rlvaRestrictions = rlvaRestrictions,
                        wornAttachmentIds = wornAttachmentIds,
                        selfAttachmentRevision = selfAttachmentRevision,
                        activeLocaleTags = activeLocaleTags,
                        occupancySnapshot = occupancySnapshot,
                        attachPickerItem = attachPickerItem,
                        attachPickerInitialFilter = attachPickerInitialFilter,
                        pendingAttachConflict = pendingAttachConflict,
                        onDismissAttachPicker = onDismissAttachPicker,
                        onShowAttachPickerForFreeSlot = onShowAttachPickerForFreeSlot,
                        onSetPendingAttachConflict = onSetPendingAttachConflict,
                        onStatus = onStatus,
                        onAttachResult = onAttachResult,
                    )
                }
            },
        )
        FeatureInventoryHostBridge.install(
            object : FeatureInventoryHostBridge.Modals {
                @Composable
                override fun CameraColorEyedropperDialog(
                    hasCameraHardware: Boolean,
                    cameraPermissionGranted: Boolean,
                    cameraPermissionDenied: Boolean,
                    onRequestCameraPermission: () -> Unit,
                    onColorSelected: (Int) -> Unit,
                    onDismiss: () -> Unit,
                    onFallbackToManualPicker: () -> Unit,
                    cameraSessionBinder: Any?,
                    isCameraPermissionPermanentlyDenied: Boolean,
                    onOpenAppSettings: () -> Unit,
                ) {
                    @Suppress("UNCHECKED_CAST")
                    val typedBinder = cameraSessionBinder as? CameraColorSessionBinder
                    FeatureCameraColorEyedropperDialog(
                        hasCameraHardware = hasCameraHardware,
                        cameraPermissionGranted = cameraPermissionGranted,
                        cameraPermissionDenied = cameraPermissionDenied,
                        onRequestCameraPermission = onRequestCameraPermission,
                        onColorSelected = { sampled -> onColorSelected(sampled.toArgbInt()) },
                        onDismiss = onDismiss,
                        onFallbackToManualPicker = onFallbackToManualPicker,
                        cameraSessionBinder = typedBinder,
                        isCameraPermissionPermanentlyDenied = isCameraPermissionPermanentlyDenied,
                        onOpenAppSettings = onOpenAppSettings,
                    )
                }

                @Composable
                override fun LocalMeshManagerSheet(
                    host: ViewerHost,
                    onDismiss: () -> Unit,
                    initialTargetMode: LocalMeshTargetMode,
                    initialTargetLocalId: Long?,
                ) {
                    FeatureLocalMeshManagerSheet(
                        host = host,
                        onDismiss = onDismiss,
                        initialTargetMode = initialTargetMode,
                        initialTargetLocalId = initialTargetLocalId,
                    )
                }

                @Composable
                override fun LocalTextureSketchpadDialog(
                    host: ViewerHost,
                    displayName: String,
                    initialUvOverlay: SecondLifeUvOverlay,
                    initialLocalTextureId: UUID?,
                    targetSubtitle: String?,
                    onBoundLocalTexture: (LocalTextureEntry) -> Unit,
                    onPromoteToUpload: (UUID) -> Unit,
                    onDismiss: () -> Unit,
                ) {
                    FeatureLocalTextureSketchpadDialog(
                        host = host,
                        displayName = displayName,
                        initialUvOverlay = initialUvOverlay,
                        initialLocalTextureId = initialLocalTextureId,
                        targetSubtitle = targetSubtitle,
                        onBoundLocalTexture = onBoundLocalTexture,
                        onPromoteToUpload = onPromoteToUpload,
                        onDismiss = onDismiss,
                    )
                }
            },
        )
    }
}
