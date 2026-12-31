package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.DocumentAudioReaderController
import app.linkpoint.viewer.chat.ChatTranslationController
import app.linkpoint.viewer.world.ArSpatialInspectorSubject
import app.linkpoint.viewer.world.FilamentGraphicsApi
import java.util.UUID

/**
 * Host bridge supplying `:app`-owned modal sheets and pickers to `:feature-build-studio`
 * (such as the LSL script editor, notecard reader, inventory asset/texture pickers, PBR scanner,
 * and AR spatial inspector).
 *
 * Installed automatically by `:app`'s `AppViewerHostBridge.installIfNeeded()`. Defaults to no-op
 * composables in standalone `:feature-build-studio` unit tests.
 */
object FeatureBuildStudioHostBridge {
    interface Modals {
        @Composable
        fun PbrScannerCard(
            host: ViewerHost,
            liveObject: SimObject?,
            faceIdx: Int,
            inspectionFaceIdx: Int,
            onStatus: (String, Boolean) -> Unit,
            onSceneVersionRefresh: () -> Unit,
            onClose: () -> Unit,
        ) {
        }

        @Composable
        fun InventoryAssetPicker(
            host: ViewerHost,
            assetType: Int,
            title: String,
            onSelect: (UUID, String) -> Unit,
            onDismiss: () -> Unit,
        ) {
        }

        @Composable
        fun LslScriptEditor(
            host: ViewerHost,
            objectId: UUID,
            scriptItem: TaskInventoryItem,
            canModify: Boolean,
            canControlScript: Boolean,
            onDismiss: () -> Unit,
        ) {
        }

        @Composable
        fun NotecardReader(
            notecardKey: Any,
            title: String,
            loading: Boolean,
            error: String?,
            body: String?,
            embeddedItems: List<NotecardEmbeddedItem>,
            canEdit: Boolean,
            onDismiss: () -> Unit,
            onRetryLoad: () -> Unit,
            onEdit: () -> Unit,
            onTeleportSlurl: (SlurlDestination) -> Unit,
            onCopyItem: suspend (NotecardEmbeddedItem) -> Unit,
            translationController: ChatTranslationController? = null,
            documentAudioReader: DocumentAudioReaderController? = null,
        ) {
        }

        @Composable
        fun NotecardEditor(
            host: ViewerHost,
            taskId: UUID,
            notecardItem: TaskInventoryItem,
            initialText: String,
            embeddedItemsBlock: ByteArray?,
            embeddedItemCount: Int,
            embeddedItems: List<NotecardEmbeddedItem>,
            onSaved: (String) -> Unit,
            onDismiss: () -> Unit,
        ) {
        }

        @Composable
        fun TerrainTexturePicker(
            host: ViewerHost,
            titleOverride: String,
            onSelectTexture: (UUID?) -> Unit,
            onDismiss: () -> Unit,
        ) {
        }

        @Composable
        fun TexturePreview(
            host: ViewerHost,
            textureId: UUID?,
            contentDescription: String,
            previewSize: Dp,
            modifier: Modifier,
        ) {
        }

        @Composable
        fun ArSpatialInspector(
            subject: ArSpatialInspectorSubject,
            onDismiss: () -> Unit,
            host: ViewerHost?,
            deviceTier: DeviceTier,
            memoryBudgetProfile: MemoryBudgetProfile,
            gridKey: String?,
            filamentApiPreference: FilamentGraphicsApi,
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
