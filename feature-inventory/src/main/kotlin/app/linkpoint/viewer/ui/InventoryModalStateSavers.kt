package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.ViewerHost
import java.util.UUID

/**
 * Compact Bundle-safe [Saver] for a nullable [InventoryTarget] that persists only
 * the target kind (`"folder"` or `"item"`) and its UUID string, resolving live
 * inventory objects via [findFolder] / [findItem] on restore and returning `null`
 * cleanly if the target no longer exists.
 */
fun inventoryTargetSaver(
    findFolder: (UUID) -> InventoryFolder?,
    findItem: (UUID) -> InventoryItem?,
): Saver<InventoryTarget?, Any> = Saver(
    save = { target ->
        when (target) {
            null -> emptyList<String>()
            is InventoryTarget.Folder -> listOf("folder", target.folder.id.toString())
            is InventoryTarget.Item -> listOf("item", target.item.id.toString())
        }
    },
    restore = { saved ->
        val list = saved as? List<*> ?: return@Saver null
        val kind = list.firstOrNull() as? String ?: return@Saver null
        val idStr = list.getOrNull(1) as? String ?: return@Saver null
        val id = runCatching { UUID.fromString(idStr) }.getOrNull() ?: return@Saver null
        when (kind) {
            "folder" -> findFolder(id)?.let { InventoryTarget.Folder(it) }
            "item" -> findItem(id)?.let { InventoryTarget.Item(it) }
            else -> null
        }
    },
)

/** Compact Bundle-safe [Saver] for a nullable [UUID]. */
val NullableUuidSaver: Saver<UUID?, Any> = Saver(
    save = { it?.toString() ?: "" },
    restore = { saved ->
        val raw = (saved as? String)?.takeIf { it.isNotEmpty() } ?: return@Saver null
        runCatching { UUID.fromString(raw) }.getOrNull()
    },
)

/**
 * Compact Bundle-safe [Saver] for a nullable [InventoryItem] that persists only
 * its UUID string, resolving the live item via [findItem] on restore and
 * returning `null` cleanly if the item no longer exists.
 */
fun inventoryItemSaver(
    findItem: (UUID) -> InventoryItem?,
): Saver<InventoryItem?, Any> = Saver(
    save = { it?.id?.toString() ?: "" },
    restore = { saved ->
        val raw = (saved as? String)?.takeIf { it.isNotEmpty() } ?: return@Saver null
        val id = runCatching { UUID.fromString(raw) }.getOrNull() ?: return@Saver null
        findItem(id)
    },
)

/**
 * Holder for [InventoryUiState] modal/picker state backed by [rememberSaveable] so
 * Photo Picker and SAF launchers inside [ChangeThumbnailSheet], [AssetUploadScreen],
 * [InventoryTexturePreviewDialog], [LslScriptEditorDialog], and [InventoryItemTagEditorDialog]
 * stay mounted across Activity recreation.
 */
class InventoryModalSaveableStates(
    val changeThumbnailTargetState: MutableState<InventoryTarget?> = mutableStateOf(null),
    val showAssetUploadState: MutableState<Boolean> = mutableStateOf(false),
    val launchBulkPickerOnOpenState: MutableState<Boolean> = mutableStateOf(false),
    val uploadTargetFolderIdState: MutableState<UUID?> = mutableStateOf(null),
    val previewingTextureState: MutableState<InventoryItem?> = mutableStateOf(null),
    val editingScriptState: MutableState<InventoryItem?> = mutableStateOf(null),
    val editingScriptIsNewState: MutableState<Boolean> = mutableStateOf(false),
    val taggingTargetState: MutableState<InventoryTarget?> = mutableStateOf(null),
)

@Composable
fun rememberInventoryModalSaveableStates(host: ViewerHost): InventoryModalSaveableStates {
    val targetSaver = remember(host) {
        inventoryTargetSaver(
            findFolder = { folderId -> host.session.inventory.value.folders[folderId] },
            findItem = { itemId -> host.session.inventory.value.findItem(itemId) },
        )
    }
    val changeThumbnailTargetState = rememberSaveable(stateSaver = targetSaver) {
        mutableStateOf<InventoryTarget?>(null)
    }
    val showAssetUploadState = rememberSaveable { mutableStateOf(false) }
    val launchBulkPickerOnOpenState = rememberSaveable { mutableStateOf(false) }
    val uploadTargetFolderIdState = rememberSaveable(stateSaver = NullableUuidSaver) {
        mutableStateOf<UUID?>(null)
    }
    val itemSaver = remember(host) {
        inventoryItemSaver { itemId -> host.session.inventory.value.findItem(itemId) }
    }
    val previewingTextureState = rememberSaveable(stateSaver = itemSaver) {
        mutableStateOf<InventoryItem?>(null)
    }
    val editingScriptState = rememberSaveable(stateSaver = itemSaver) {
        mutableStateOf<InventoryItem?>(null)
    }
    val editingScriptIsNewState = rememberSaveable { mutableStateOf(false) }
    val taggingTargetState = rememberSaveable(stateSaver = targetSaver) {
        mutableStateOf<InventoryTarget?>(null)
    }
    return remember(
        changeThumbnailTargetState,
        showAssetUploadState,
        launchBulkPickerOnOpenState,
        uploadTargetFolderIdState,
        previewingTextureState,
        editingScriptState,
        editingScriptIsNewState,
        taggingTargetState,
    ) {
        InventoryModalSaveableStates(
            changeThumbnailTargetState = changeThumbnailTargetState,
            showAssetUploadState = showAssetUploadState,
            launchBulkPickerOnOpenState = launchBulkPickerOnOpenState,
            uploadTargetFolderIdState = uploadTargetFolderIdState,
            previewingTextureState = previewingTextureState,
            editingScriptState = editingScriptState,
            editingScriptIsNewState = editingScriptIsNewState,
            taggingTargetState = taggingTargetState,
        )
    }
}
