package app.linkpoint.viewer.host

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
import app.linkpoint.viewer.ui.ArSpatialInspectorSheet
import app.linkpoint.viewer.ui.BuildStudioPbrScannerCard
import app.linkpoint.viewer.ui.FeatureBuildStudioHostBridge
import app.linkpoint.viewer.ui.InventoryAssetPickerSheet
import app.linkpoint.viewer.ui.InventoryTexturePickerDialog
import app.linkpoint.viewer.ui.LslScriptEditorDialog
import app.linkpoint.viewer.ui.NotecardEditMode
import app.linkpoint.viewer.ui.NotecardEditorDialog
import app.linkpoint.viewer.ui.NotecardReaderBottomSheet
import app.linkpoint.viewer.ui.ProfilePortraitSlot
import app.linkpoint.viewer.ui.ProfileTexturePreview
import app.linkpoint.viewer.world.ArSpatialInspectorSubject
import app.linkpoint.viewer.world.FilamentGraphicsApi
import java.util.UUID

internal object AppFeatureBuildStudioHostBridge {
    fun install() {
        FeatureBuildStudioHostBridge.install(
            object : FeatureBuildStudioHostBridge.Modals {
                @Composable
                override fun PbrScannerCard(
                    host: ViewerHost,
                    liveObject: SimObject?,
                    faceIdx: Int,
                    inspectionFaceIdx: Int,
                    onStatus: (String, Boolean) -> Unit,
                    onSceneVersionRefresh: () -> Unit,
                    onClose: () -> Unit,
                ) {
                    if (liveObject != null) {
                        BuildStudioPbrScannerCard(
                            host = host,
                            liveObject = liveObject,
                            faceIdx = faceIdx,
                            inspectionFaceIdx = inspectionFaceIdx,
                            onStatus = onStatus,
                            onSceneVersionRefresh = onSceneVersionRefresh,
                            onClose = onClose,
                        )
                    }
                }

                @Composable
                override fun InventoryAssetPicker(
                    host: ViewerHost,
                    assetType: Int,
                    title: String,
                    onSelect: (UUID, String) -> Unit,
                    onDismiss: () -> Unit,
                ) {
                    InventoryAssetPickerSheet(
                        host = host,
                        assetType = assetType,
                        title = title,
                        onSelect = onSelect,
                        onDismiss = onDismiss,
                    )
                }

                @Composable
                override fun LslScriptEditor(
                    host: ViewerHost,
                    objectId: UUID,
                    scriptItem: TaskInventoryItem,
                    canModify: Boolean,
                    canControlScript: Boolean,
                    onDismiss: () -> Unit,
                ) {
                    LslScriptEditorDialog(
                        host = host,
                        objectId = objectId,
                        scriptItem = scriptItem,
                        canModify = canModify,
                        canControlScript = canControlScript,
                        onDismiss = onDismiss,
                    )
                }

                @Composable
                override fun NotecardReader(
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
                    translationController: ChatTranslationController?,
                    documentAudioReader: DocumentAudioReaderController?,
                ) {
                    NotecardReaderBottomSheet(
                        notecardKey = notecardKey,
                        title = title,
                        loading = loading,
                        error = error,
                        body = body,
                        embeddedItems = embeddedItems,
                        canEdit = canEdit,
                        onDismiss = onDismiss,
                        onRetryLoad = onRetryLoad,
                        onEdit = onEdit,
                        onTeleportSlurl = onTeleportSlurl,
                        onCopyItem = onCopyItem,
                        translationController = translationController,
                        documentAudioReader = documentAudioReader,
                    )
                }

                @Composable
                override fun NotecardEditor(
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
                    NotecardEditorDialog(
                        host = host,
                        mode = NotecardEditMode.EditTask(
                            taskId = taskId,
                            item = notecardItem,
                            initialText = initialText,
                            embeddedItemsBlock = embeddedItemsBlock,
                            embeddedItemCount = embeddedItemCount,
                            embeddedItems = embeddedItems,
                        ),
                        onSaved = onSaved,
                        onDismiss = onDismiss,
                    )
                }

                @Composable
                override fun TerrainTexturePicker(
                    host: ViewerHost,
                    titleOverride: String,
                    onSelectTexture: (UUID?) -> Unit,
                    onDismiss: () -> Unit,
                ) {
                    InventoryTexturePickerDialog(
                        host = host,
                        slot = ProfilePortraitSlot.SECOND_LIFE,
                        titleOverride = titleOverride,
                        onSelectTexture = onSelectTexture,
                        onDismiss = onDismiss,
                    )
                }

                @Composable
                override fun TexturePreview(
                    host: ViewerHost,
                    textureId: UUID?,
                    contentDescription: String,
                    previewSize: Dp,
                    modifier: Modifier,
                ) {
                    ProfileTexturePreview(
                        host = host,
                        textureId = textureId,
                        contentDescription = contentDescription,
                        previewSize = previewSize,
                        modifier = modifier,
                    )
                }

                @Composable
                override fun ArSpatialInspector(
                    subject: ArSpatialInspectorSubject,
                    onDismiss: () -> Unit,
                    host: ViewerHost?,
                    deviceTier: DeviceTier,
                    memoryBudgetProfile: MemoryBudgetProfile,
                    gridKey: String?,
                    filamentApiPreference: FilamentGraphicsApi,
                ) {
                    ArSpatialInspectorSheet(
                        subject = subject,
                        onDismiss = onDismiss,
                        host = host,
                        deviceTier = deviceTier,
                        memoryBudgetProfile = memoryBudgetProfile,
                        gridKey = gridKey.orEmpty(),
                        filamentApiPreference = filamentApiPreference,
                    )
                }
            },
        )
    }
}
