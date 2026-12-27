package app.linkpoint.viewer

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.ui.InventoryUndoCommand
import app.linkpoint.viewer.ui.UiText
import java.util.UUID

// ---- Shopping Tools: Guided Boxed-Object Quick Unpacker ----

internal fun ViewerHost.dismissUnpackProgressImpl() {
    boxUnpackCoordinator.dismiss()
}

internal fun ViewerHost.takeUnpackedBoxImpl(localId: Long) {
    if (session.state.value == ConnectionState.CONNECTED) {
        val _ = runCatching { session.takeObject(localId) }
    }
    boxUnpackCoordinator.dismiss()
}

internal fun ViewerHost.deleteUnpackedBoxImpl(localId: Long) {
    if (session.state.value == ConnectionState.CONNECTED) {
        val _ = runCatching { session.deleteObject(localId) }
    }
    boxUnpackCoordinator.dismiss()
}

internal fun ViewerHost.unpackBoxItemImpl(
    item: InventoryItem,
    alsoTryOn: Boolean = false,
) {
    boxUnpackCoordinator.unpackBoxItem(item, alsoTryOn = alsoTryOn)
}

internal fun ViewerHost.unpackRezzedObjectImpl(
    obj: SimObject,
    displayName: String? = null,
    alsoWear: Boolean = false,
    tryOn: Boolean = false,
) {
    boxUnpackCoordinator.unpackRezzedObject(obj, displayName, alsoWear = alsoWear, tryOn = tryOn)
}

internal suspend fun ViewerHost.tryOnOutfitFolderResultImpl(
    folderId: UUID,
    demoName: String,
    replace: Boolean = false,
): OutfitActionResult = tryOnSandboxController.tryOnFolder(folderId, demoName) {
    session.wearOutfitFolderResult(folderId, replace = replace, includeGestures = false)
}

internal fun ViewerHost.refreshTryOnDiffImpl() {
    tryOnSandboxController.refreshDiff()
}

internal fun ViewerHost.keepTryOnSessionImpl() {
    tryOnSandboxController.keep()
}

internal fun ViewerHost.keepAndFileTryOnSessionImpl() {
    tryOnSandboxController.keepAndFile()
}

internal fun ViewerHost.reportTryOnHandoffResultImpl(
    demoName: String,
    folderIds: List<UUID>,
    summary: UiText,
    undoCommand: InventoryUndoCommand?,
    errorMessage: UiText? = null,
) {
    tryOnSandboxController.showHandoffResult(
        demoName = demoName,
        folderIds = folderIds,
        summary = summary,
        undoCommand = undoCommand,
        errorMessage = errorMessage,
    )
}

internal fun ViewerHost.reportTryOnHandoffErrorImpl(errorMessage: UiText) {
    tryOnSandboxController.showHandoffError(errorMessage)
}

internal fun ViewerHost.dismissTryOnHandoffImpl() {
    tryOnSandboxController.dismissHandoff()
}

internal fun ViewerHost.dismissTryOnNoticeImpl() {
    tryOnSandboxController.clearNotice()
}

internal suspend fun ViewerHost.copyTaskItemToInventoryImpl(
    obj: SimObject,
    item: TaskInventoryItem,
): TaskItemCopyResult {
    check(session.state.value == ConnectionState.CONNECTED) {
        "Not connected to simulator"
    }
    val destFolderId = session.defaultFolderForAssetType(item.assetType)
    return boxUnpackCoordinator.copySingleTaskItem(
        obj = obj,
        item = item,
        destFolderId = destFolderId,
    )
}

internal fun ViewerHost.recordInventoryDeliveryImpl(
    itemName: String,
    source: String,
    itemCount: Int = 1,
    confirmed: Boolean = true,
) {
    val name = itemName.ifBlank { "Inventory item" }
    val from = source.ifBlank { "unknown sender" }
    boxUnpackCoordinator.recordDelivery(
        itemName = name,
        summary = if (confirmed) {
            UiText.PluralResource(ViewerHostBridge.pluralRes(ViewerHostPluralKey.UNPACK_DELIVERED_FROM), itemCount, from, itemCount)
        } else {
            UiText.PluralResource(ViewerHostBridge.pluralRes(ViewerHostPluralKey.UNPACK_ACCEPTED_UNCONFIRMED_FROM), itemCount, from, itemCount)
        },
    )
    playUiSound(UiSoundEffect.INVENTORY_UNPACKED, respectDoNotDisturb = false)
    val status = if (confirmed) "confirmed" else "pending"
    bugReporter.recordBreadcrumb(
        "inventory",
        "Delivery ($status): $itemCount x $name from $from",
    )
}
