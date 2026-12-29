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
internal fun inventoryTargetSaver(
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
internal val NullableUuidSaver: Saver<UUID?, Any> = Saver(
    save = { it?.toString() ?: "" },
    restore = { saved ->
        val raw = (saved as? String)?.takeIf { it.isNotEmpty() } ?: return@Saver null
        runCatching { UUID.fromString(raw) }.getOrNull()
    },
)

/**
 * Holder for [InventoryUiState] modal/picker state backed by [rememberSaveable] so
 * Photo Picker launchers inside [ChangeThumbnailSheet] and [AssetUploadScreen] stay
 * mounted across Activity recreation.
 */
internal class InventoryModalSaveableStates(
    val changeThumbnailTargetState: MutableState<InventoryTarget?> = mutableStateOf(null),
    val showAssetUploadState: MutableState<Boolean> = mutableStateOf(false),
    val launchBulkPickerOnOpenState: MutableState<Boolean> = mutableStateOf(false),
    val uploadTargetFolderIdState: MutableState<UUID?> = mutableStateOf(null),
)

@Composable
internal fun rememberInventoryModalSaveableStates(host: ViewerHost): InventoryModalSaveableStates {
    val changeThumbnailTargetSaver = remember(host) {
        inventoryTargetSaver(
            findFolder = { folderId -> host.session.inventory.value.folders[folderId] },
            findItem = { itemId -> host.session.inventory.value.findItem(itemId) },
        )
    }
    val changeThumbnailTargetState = rememberSaveable(stateSaver = changeThumbnailTargetSaver) {
        mutableStateOf<InventoryTarget?>(null)
    }
    val showAssetUploadState = rememberSaveable { mutableStateOf(false) }
    val launchBulkPickerOnOpenState = rememberSaveable { mutableStateOf(false) }
    val uploadTargetFolderIdState = rememberSaveable(stateSaver = NullableUuidSaver) {
        mutableStateOf<UUID?>(null)
    }
    return remember(
        changeThumbnailTargetState,
        showAssetUploadState,
        launchBulkPickerOnOpenState,
        uploadTargetFolderIdState,
    ) {
        InventoryModalSaveableStates(
            changeThumbnailTargetState = changeThumbnailTargetState,
            showAssetUploadState = showAssetUploadState,
            launchBulkPickerOnOpenState = launchBulkPickerOnOpenState,
            uploadTargetFolderIdState = uploadTargetFolderIdState,
        )
    }
}
