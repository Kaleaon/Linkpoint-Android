package app.linkpoint.viewer

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.audio.UiSoundEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/**
 * Cohesive feature controller for the Shopping Tools guided boxed-object quick unpacker
 * and non-destructive in-world object unpacker, delegated from [ViewerHost].
 */
internal class ViewerHostShoppingUnpackerController(
    private val host: ViewerHost,
) {
    fun dismissUnpackProgress() {
        host.unpackProgress.value = UnpackProgressState.Idle
    }

    fun takeUnpackedBox(localId: Long) {
        if (host.session.state.value == ConnectionState.CONNECTED) {
            val _ = runCatching { host.session.takeObject(localId) }
        }
        host.unpackProgress.value = UnpackProgressState.Idle
    }

    fun deleteUnpackedBox(localId: Long) {
        if (host.session.state.value == ConnectionState.CONNECTED) {
            val _ = runCatching { host.session.deleteObject(localId) }
        }
        host.unpackProgress.value = UnpackProgressState.Idle
    }

    fun unpackBoxItem(item: InventoryItem) {
        if (host.session.state.value != ConnectionState.CONNECTED) {
            host.unpackProgress.value = UnpackProgressState.Error(item.name, "Not connected to a region.")
            return
        }
        host.scope.launch {
            val boxName = item.name.ifBlank { "Unpacked Item" }
            try {
                host.unpackProgress.value = UnpackProgressState.Working(boxName, "Rezzing box in front of avatar…")
                val beforeLocalIds = host.session.scene.snapshot().map { it.localId }.toSet()
                val selfId = host.session.selfId
                val rezTarget = host.session.rezInventoryItem(item)

                var rezzedObj: SimObject? = null
                val inspectedLocalIds = HashSet<Long>()
                for (attempt in 0 until 16) {
                    delay(300L)
                    val candidates = host.session.scene.snapshot().filter { obj ->
                        obj.localId !in beforeLocalIds && !obj.isAvatar && obj.parentId == 0L
                    }
                    if (selfId != null) {
                        for (obj in candidates) {
                            val ownerMatchesOrUnknown = obj.ownerId == null || obj.ownerId == selfId
                            val needsProps = obj.fullId == null ||
                                !host.session.objectProperties.value.containsKey(obj.fullId)
                            if (ownerMatchesOrUnknown && needsProps && inspectedLocalIds.add(obj.localId)) {
                                val _ = runCatching { host.session.inspectObject(obj.localId) }
                            }
                        }
                    }
                    val matched = selectRezzedBoxCandidate(
                        candidates = candidates,
                        selfId = selfId,
                        boxName = boxName,
                        objectProperties = host.session.objectProperties.value,
                        rezTarget = rezTarget,
                    )
                    if (matched != null) {
                        rezzedObj = matched
                        break
                    }
                }

                val targetObj = rezzedObj
                if (targetObj == null) {
                    host.unpackProgress.value = UnpackProgressState.Error(
                        boxName,
                        "Box did not rez here. Check that this parcel allows building/rezzing, or move to a sandbox.",
                    )
                    return@launch
                }

                host.unpackProgress.value = UnpackProgressState.Working(boxName, "Reading contents inside box…")
                host.session.inspectObject(targetObj.localId)
                host.session.requestTaskInventory(targetObj.localId)

                val objId = targetObj.fullId
                var contents: List<TaskInventoryItem>? = null
                var loadFailure: String? = null
                for (attempt in 0 until 20) {
                    delay(350L)
                    if (objId != null) {
                        when (val st = host.session.taskInventoryStates.value[objId]) {
                            is TaskInventoryLoadState.Loaded -> {
                                contents = st.items
                                break
                            }

                            is TaskInventoryLoadState.Failed -> {
                                loadFailure = st.reason
                                break
                            }

                            TaskInventoryLoadState.Loading, null -> {
                                val fetched = host.session.taskInventories.value[objId]
                                if (!fetched.isNullOrEmpty()) {
                                    contents = fetched
                                    break
                                }
                            }
                        }
                    }
                }

                if (loadFailure != null) {
                    val _ = runCatching { host.session.takeObject(targetObj.localId) }
                    host.unpackProgress.value = UnpackProgressState.Error(
                        boxName,
                        "$loadFailure Box returned to Inventory.",
                    )
                    return@launch
                }

                val resolvedContents = contents
                if (resolvedContents == null) {
                    val _ = runCatching { host.session.takeObject(targetObj.localId) }
                    host.unpackProgress.value = UnpackProgressState.Error(
                        boxName,
                        "Timed out reading contents of \"$boxName\". Box returned to Inventory.",
                    )
                    return@launch
                }

                if (resolvedContents.isEmpty()) {
                    val _ = runCatching { host.session.takeObject(targetObj.localId) }
                    host.unpackProgress.value = UnpackProgressState.Error(
                        boxName,
                        "No copyable items were found inside \"$boxName\" (it may use a touch-to-unpack script — try wearing or touching it in-world). Box returned to Inventory.",
                    )
                    return@launch
                }

                host.unpackProgress.value = UnpackProgressState.Working(
                    boxName,
                    "Creating folder & copying ${resolvedContents.size} items…",
                )
                val parentId = item.parentId
                val destFolderId = runCatching {
                    host.session.createInventoryFolderAsync(parentId, boxName)
                }.getOrElse { err ->
                    if (err is CancellationException) throw err
                    parentId
                }
                val existingItemIds = host.session.inventory.value.items[destFolderId].orEmpty().map { it.id }.toSet()
                val deliveredCounter = AtomicInteger(0)
                val deliveryWatcher = launch {
                    host.session.inventoryDeliveries.collect { event ->
                        if (destFolderId in event.folderIds || parentId in event.folderIds) {
                            deliveredCounter.incrementAndGet()
                        }
                    }
                }
                try {
                    var copied = 0
                    for (entry in resolvedContents) {
                        host.session.copyTaskInventoryToFolder(targetObj.localId, destFolderId, entry.itemId)
                        copied++
                        delay(60L)
                    }

                    host.unpackProgress.value = UnpackProgressState.Working(
                        boxName,
                        "Verifying copied items in Inventory…",
                    )
                    var verified = false
                    for (attempt in 0 until 6) {
                        delay(500L)
                        runCatching { host.session.fetchInventoryFolder(destFolderId) }.onFailure { err ->
                            if (err is CancellationException) throw err
                        }
                        val newItems = host.session.inventory.value.items[destFolderId].orEmpty()
                            .count { it.id !in existingItemIds }
                        if (newItems > 0 || deliveredCounter.get() > 0) {
                            verified = true
                            break
                        }
                    }
                    if (verified) {
                        host.unpackProgress.value = UnpackProgressState.Working(
                            boxName,
                            "Returning box to Inventory…",
                        )
                        val _ = runCatching { host.session.takeObject(targetObj.localId) }
                        host.unpackProgress.value = UnpackProgressState.Done(
                            boxName,
                            "Copied $copied item${if (copied == 1) "" else "s"} into \"$boxName\" and returned the box to Inventory.",
                        )
                        host.playUiSound(UiSoundEffect.INVENTORY_UNPACKED, respectDoNotDisturb = false)
                    } else {
                        val hasNoCopyContents = resolvedContents.any { (it.ownerMask and InventoryItem.PERM_COPY) == 0L }
                        host.unpackProgress.value = UnpackProgressState.Unconfirmed(
                            itemName = boxName,
                            reason = "Copied items have not appeared in \"$boxName\" yet, so the box stayed in-world.",
                            boxLocalId = targetObj.localId,
                            hasNoCopyContents = hasNoCopyContents,
                        )
                    }
                } finally {
                    deliveryWatcher.cancel()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                host.unpackProgress.value = UnpackProgressState.Error(
                    boxName,
                    e.message ?: "Unpacking failed.",
                )
            }
        }
    }

    fun unpackRezzedObject(
        obj: SimObject,
        displayName: String? = null,
        alsoWear: Boolean = false,
    ) {
        if (host.session.state.value != ConnectionState.CONNECTED) {
            host.unpackProgress.value = UnpackProgressState.Error(
                displayName ?: "Object",
                "Not connected to a region.",
            )
            return
        }
        host.scope.launch {
            val objId = obj.fullId
            val boxName = displayName?.takeIf { it.isNotBlank() }
                ?: objId?.let { host.session.objectProperties.value[it]?.name }?.takeIf { it.isNotBlank() }
                ?: "Unpacked Object"
            try {
                host.unpackProgress.value = UnpackProgressState.Working(
                    boxName,
                    "Reading contents inside \"$boxName\"…",
                )
                var resolvedContents: List<TaskInventoryItem>? = objId?.let { id ->
                    (host.session.taskInventoryStates.value[id] as? TaskInventoryLoadState.Loaded)?.items
                        ?: host.session.taskInventories.value[id]?.takeIf { it.isNotEmpty() }
                }
                if (resolvedContents == null) {
                    host.session.requestTaskInventory(obj.localId)
                    var loadFailure: String? = null
                    for (attempt in 0 until 20) {
                        delay(350L)
                        if (objId != null) {
                            when (val st = host.session.taskInventoryStates.value[objId]) {
                                is TaskInventoryLoadState.Loaded -> {
                                    resolvedContents = st.items
                                    break
                                }

                                is TaskInventoryLoadState.Failed -> {
                                    loadFailure = st.reason
                                    break
                                }

                                TaskInventoryLoadState.Loading, null -> {
                                    val fetched = host.session.taskInventories.value[objId]
                                    if (!fetched.isNullOrEmpty()) {
                                        resolvedContents = fetched
                                        break
                                    }
                                }
                            }
                        }
                    }
                    if (loadFailure != null) {
                        host.unpackProgress.value = UnpackProgressState.Error(boxName, loadFailure)
                        return@launch
                    }
                }
                val contents = resolvedContents
                if (contents == null) {
                    host.unpackProgress.value = UnpackProgressState.Error(
                        boxName,
                        "Timed out reading contents of \"$boxName\".",
                    )
                    return@launch
                }
                if (contents.isEmpty()) {
                    host.unpackProgress.value = UnpackProgressState.Error(
                        boxName,
                        "No copyable items were found inside \"$boxName\" (it may use a touch-to-unpack script — try touching it in-world).",
                    )
                    return@launch
                }

                host.unpackProgress.value = UnpackProgressState.Working(
                    boxName,
                    "Copying ${contents.size} item${if (contents.size == 1) "" else "s"} to Inventory…",
                )
                val parentId = host.session.receivedItemsOrObjectsFolderId()
                val destFolderId = try {
                    host.session.createInventoryFolderAsync(parentId, boxName)
                } catch (err: CancellationException) {
                    throw err
                } catch (_: Exception) {
                    host.unpackProgress.value = UnpackProgressState.Error(
                        boxName,
                        host.app.getString(R.string.world_build_studio_copy_folder_create_failed, boxName),
                    )
                    return@launch
                }
                for (entry in contents) {
                    host.session.copyTaskInventoryToFolder(obj.localId, destFolderId, entry.itemId)
                    delay(60L)
                }
                var folderFetchFailed = false
                for (attempt in 0 until 4) {
                    delay(400L)
                    try {
                        host.session.fetchInventoryFolder(destFolderId)
                        folderFetchFailed = false
                    } catch (err: CancellationException) {
                        throw err
                    } catch (_: Exception) {
                        folderFetchFailed = true
                    }
                    if (host.session.inventory.value.items[destFolderId].orEmpty().isNotEmpty()) break
                }
                if (folderFetchFailed && host.session.inventory.value.items[destFolderId].orEmpty().isEmpty()) {
                    host.unpackProgress.value = UnpackProgressState.Error(
                        boxName,
                        host.app.getString(R.string.world_build_studio_copy_folder_refresh_failed, boxName),
                    )
                    return@launch
                }
                if (alsoWear) {
                    val worn = try {
                        host.session.wearFolderOutfitItems(destFolderId)
                    } catch (err: CancellationException) {
                        throw err
                    } catch (_: Exception) {
                        host.unpackProgress.value = UnpackProgressState.Error(
                            boxName,
                            host.app.getString(R.string.world_build_studio_copy_wear_failed, boxName),
                        )
                        return@launch
                    }
                    host.unpackProgress.value = UnpackProgressState.Done(
                        boxName,
                        if (worn > 0) {
                            "Copied to \"$boxName\" and wearing $worn item${if (worn == 1) "" else "s"}."
                        } else {
                            "Copied ${contents.size} item${if (contents.size == 1) "" else "s"} into \"$boxName\"."
                        },
                    )
                } else {
                    host.unpackProgress.value = UnpackProgressState.Done(
                        boxName,
                        "Copied ${contents.size} item${if (contents.size == 1) "" else "s"} into \"$boxName\".",
                    )
                }
                host.playUiSound(UiSoundEffect.INVENTORY_UNPACKED, respectDoNotDisturb = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                host.unpackProgress.value = UnpackProgressState.Error(
                    boxName,
                    e.message ?: "Could not copy object contents.",
                )
            }
        }
    }
}
