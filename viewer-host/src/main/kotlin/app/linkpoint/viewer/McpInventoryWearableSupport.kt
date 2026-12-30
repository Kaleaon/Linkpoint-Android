package app.linkpoint.viewer

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.viewer.world.GraphicsPreset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import java.util.Locale
import java.util.UUID

internal fun resolveMcpGraphicsPreset(
    raw: String,
    recommendedPreset: GraphicsPreset,
): GraphicsPreset? {
    val normalized = raw.trim().lowercase(Locale.ROOT)
    if (normalized.isEmpty()) return null
    return when (normalized) {
        "recommended" -> recommendedPreset

        "medium", "balanced" -> GraphicsPreset.MID

        else -> GraphicsPreset.entries.firstOrNull {
            it.key.equals(normalized, ignoreCase = true) ||
                it.name.equals(normalized, ignoreCase = true) ||
                it.label.equals(normalized, ignoreCase = true)
        }
    }
}

internal suspend fun applyMcpMovementInternal(
    session: ViewerSession,
    arguments: JsonObject,
    onSetHoverHeight: (Float) -> Unit = {},
    onStopWalkToWaypoint: (String) -> Unit = {},
): McpExecutionResult {
    if (session.state.value != ConnectionState.CONNECTED) {
        return McpExecutionResult(isError = true, text = "Not connected to a region.")
    }
    arguments.argFloat("hoverHeightMeters")?.let(onSetHoverHeight)
    val action = arguments.argLower("action")
    val flyRequested = arguments.argBoolean("fly") ?: session.isFlying.value
    val durationMs = arguments.argLong("durationMs")?.coerceIn(50L, 3000L)

    var forward = 0
    var strafe = 0
    var up = 0
    var turn = 0
    var fly = flyRequested

    when (action) {
        "forward" -> forward = 1

        "back", "backward" -> forward = -1

        "left", "strafe_left" -> strafe = 1

        "right", "strafe_right" -> strafe = -1

        "up", "ascend" -> {
            up = 1
            fly = true
        }

        "down", "descend" -> up = -1

        "turn_left" -> turn = 1

        "turn_right" -> turn = -1

        "fly_on" -> {
            if (!session.rlva.canFly()) {
                return McpExecutionResult(isError = true, text = "Flying is restricted by active RLVa @fly lock.")
            }
            session.setFlying(true)
            return McpExecutionResult(text = "Applied locomotion 'fly_on' (fly=true).")
        }

        "fly_off" -> {
            session.setFlying(false)
            return McpExecutionResult(text = "Applied locomotion 'fly_off' (fly=false).")
        }

        "stop" -> {
            onStopWalkToWaypoint("Stopped by MCP agent")
            session.setMovement(0, 0, 0, fly = false, fromAutoPilot = false)
            return McpExecutionResult(text = "Movement stopped.")
        }

        else -> return McpExecutionResult(
            isError = true,
            text = "Unsupported action '$action'. Use forward, back, left, right, up, down, turn_left, turn_right, fly_on, fly_off, or stop.",
        )
    }

    if (fly && !session.rlva.canFly()) {
        return McpExecutionResult(isError = true, text = "Flying is restricted by active RLVa @fly lock.")
    }

    session.setMovement(forward = forward, strafe = strafe, up = up, fly = fly, turn = turn, fromAutoPilot = false)
    if (durationMs != null && (forward != 0 || strafe != 0 || up != 0 || turn != 0)) {
        delay(durationMs)
        session.setMovement(0, 0, 0, fly = fly, turn = 0, fromAutoPilot = false)
        return McpExecutionResult(text = "Executed movement '$action' for ${durationMs}ms (fly=$fly).")
    }
    return McpExecutionResult(text = "Applied locomotion '$action' (fly=$fly).")
}

internal fun isMcpTrashFolderOrDescendant(
    inv: InventoryState,
    folderId: UUID,
): Boolean {
    val trashId = inv.trashFolderId()
    return inv.folders[folderId]?.typeDefault == 14 ||
        folderId == trashId ||
        inv.isFolderInTrash(folderId) ||
        (trashId != null && inv.isInSubtree(folderId, trashId))
}

internal fun isMcpCurrentOutfitFolderOrDescendant(
    inv: InventoryState,
    folderId: UUID,
): Boolean {
    val cofId = inv.currentOutfitFolderId()
    return folderId == cofId || inv.isCurrentOutfitFolder(folderId)
}

internal fun resolveMcpOutfitFolderByQuery(
    inv: InventoryState,
    myOutfitsId: UUID?,
    query: String,
): InventoryFolder? {
    val trimmed = query.trim()
    if (myOutfitsId == null || trimmed.isEmpty()) return null
    val candidates = inv.folders.values.filter { folder ->
        folder.id != myOutfitsId &&
            inv.isInSubtree(folder.id, myOutfitsId) &&
            !isMcpTrashFolderOrDescendant(inv, folder.id) &&
            !isMcpCurrentOutfitFolderOrDescendant(inv, folder.id) &&
            !inv.isLibraryFolder(folder.id) &&
            folder.name.contains(trimmed, ignoreCase = true)
    }
    if (candidates.isEmpty()) return null
    return candidates.minWith(
        compareBy<InventoryFolder>(
            { if (it.name.trim().equals(trimmed, ignoreCase = true)) 0 else 1 },
            { it.name.lowercase(Locale.ROOT) },
            { it.name },
            { it.id.toString() },
        ),
    )
}

internal fun resolveMcpPersonalItemByQuery(
    inv: InventoryState,
    query: String,
    preferredWornItemIds: Set<UUID> = emptySet(),
    includeCurrentOutfit: Boolean = false,
): InventoryItem? {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return null
    val candidates = ArrayList<Pair<InventoryItem, Int>>()
    for ((folderId, folderItems) in inv.items) {
        if (inv.isLibraryFolder(folderId)) continue
        if (isMcpTrashFolderOrDescendant(inv, folderId)) continue
        val folderInCurrentOutfit = isMcpCurrentOutfitFolderOrDescendant(inv, folderId)
        if (!includeCurrentOutfit && folderInCurrentOutfit) continue
        for (item in folderItems) {
            if (inv.isLibraryItem(item)) continue
            if (inv.isItemOrTargetInTrash(item)) continue
            val inCurrentOutfit = folderInCurrentOutfit || inv.isItemInCurrentOutfit(item)
            if (!includeCurrentOutfit && inCurrentOutfit) continue
            if (item.assetType == ViewerSession.AT_LINK_FOLDER) continue
            if (!item.name.contains(trimmed, ignoreCase = true)) continue
            val effectiveType = inv.effectiveAssetType(item)
            if (effectiveType != 5 && effectiveType != 6 && effectiveType != 13 && effectiveType != 49 && effectiveType != ViewerSession.AT_LINK) continue
            candidates.add(item to effectiveType)
        }
    }
    if (candidates.isEmpty()) return null
    return candidates.minWith(
        compareBy<Pair<InventoryItem, Int>>(
            { (item, _) -> if (preferredWornItemIds.isEmpty() || isWornInventoryMatch(inv, item, preferredWornItemIds)) 0 else 1 },
            { (item, _) -> if (item.name.trim().equals(trimmed, ignoreCase = true)) 0 else 1 },
            { (_, effectiveType) -> if (effectiveType == ViewerSession.AT_LINK) 1 else 0 },
            { (item, _) -> if (inv.isItemInCurrentOutfit(item)) 1 else 0 },
            { (item, _) -> item.name.lowercase(Locale.ROOT) },
            { (item, _) -> item.name },
            { (item, _) -> item.id.toString() },
        ),
    ).first
}

internal fun resolveMcpDetachItemByQuery(
    inv: InventoryState,
    query: String,
    preferredWornItemIds: Set<UUID> = emptySet(),
): InventoryItem? = resolveMcpPersonalItemByQuery(
    inv = inv,
    query = query,
    preferredWornItemIds = preferredWornItemIds,
    includeCurrentOutfit = true,
)

private fun isWornInventoryMatch(
    inv: InventoryState,
    item: InventoryItem,
    wornItemIds: Set<UUID>,
): Boolean {
    if (wornItemIds.isEmpty()) return false
    val targetId = inv.linkTargetId(item)
    return item.id in wornItemIds || targetId in wornItemIds
}

internal fun attachInventoryItemForMcpWearInternal(
    session: ViewerSession,
    item: InventoryItem,
): OutfitActionResult = session.attachInventoryItemResult(item, attachmentPt = 0, add = true)

internal suspend fun executeMcpWearOrDetachInventory(
    arguments: JsonObject,
    isConnected: () -> Boolean,
    canOpenInventory: () -> Boolean = { true },
    inventory: () -> InventoryState,
    myOutfitsFolderId: () -> UUID?,
    wornItemIds: () -> Set<UUID>,
    fetchFolder: suspend (UUID) -> Unit,
    wearOutfitFolder: suspend (UUID, Boolean) -> OutfitActionResult,
    attachItem: (InventoryItem) -> OutfitActionResult,
    takeOffOrDetachItem: (InventoryItem) -> OutfitActionResult,
    resolveAttachmentPointName: (UUID) -> String?,
    detachItemById: (UUID, String) -> OutfitActionResult,
): McpExecutionResult {
    if (!isConnected()) {
        return McpExecutionResult(isError = true, text = "Not connected to a region.")
    }
    if (!canOpenInventory()) {
        return McpExecutionResult(
            isError = true,
            text = "Inventory access is blocked by active RLVa @showinv restriction.",
        )
    }
    val action = arguments.argLower("action")
    val itemUuid = arguments.argTrimmedOrNull("itemUuid")?.let { runCatching { UUID.fromString(it) }.getOrNull() }
    val folderUuid = arguments.argTrimmedOrNull("folderUuid")?.let { runCatching { UUID.fromString(it) }.getOrNull() }
    val query = arguments.argTrimmed("query")
    val replaceOutfit = arguments.argBoolean("replaceOutfit") ?: true

    return when (action) {
        "wear_item" -> {
            val inv = inventory()
            val item = itemUuid?.let { inv.findItem(it) }
                ?: resolveMcpPersonalItemByQuery(inv, query)
                ?: return McpExecutionResult(isError = true, text = "Matching inventory item not found.")
            val result = attachItem(item)
            if (result.isSuccess) {
                McpExecutionResult(text = "Applied '${item.name}' to avatar.")
            } else {
                McpExecutionResult(isError = true, text = result.toUserMessage())
            }
        }

        "detach_item" -> {
            var inv = inventory()
            var wornIds = wornItemIds()
            var item = itemUuid?.let { inv.findItem(it) }
                ?: resolveMcpDetachItemByQuery(inv, query, preferredWornItemIds = wornIds)
            var fetchErrorMessage: String? = null
            if (itemUuid == null && query.isNotEmpty() && (item == null || !isWornInventoryMatch(inv, item, wornIds))) {
                val cofId = inv.currentOutfitFolderId()
                if (cofId != null && cofId !in inv.loaded) {
                    try {
                        fetchFolder(cofId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        fetchErrorMessage = e.message?.takeIf { it.isNotBlank() } ?: "Could not load Current Outfit folder."
                    }
                    inv = inventory()
                    wornIds = wornItemIds()
                    item = resolveMcpDetachItemByQuery(inv, query, preferredWornItemIds = wornIds)
                }
            }
            val result = if (item != null) {
                takeOffOrDetachItem(item)
            } else if (itemUuid != null) {
                val pointName = resolveAttachmentPointName(itemUuid).orEmpty()
                detachItemById(itemUuid, pointName)
            } else {
                return McpExecutionResult(isError = true, text = fetchErrorMessage ?: "Matching inventory item not found.")
            }
            if (result.isSuccess) {
                McpExecutionResult(text = "Removed/detached '${item?.name ?: itemUuid}'.")
            } else {
                McpExecutionResult(isError = true, text = result.toUserMessage())
            }
        }

        "wear_outfit" -> {
            var inv = inventory()
            if (folderUuid != null) {
                if (isMcpCurrentOutfitFolderOrDescendant(inv, folderUuid)) {
                    return McpExecutionResult(isError = true, text = "Current Outfit cannot be worn as an outfit folder.")
                }
                if (isMcpTrashFolderOrDescendant(inv, folderUuid)) {
                    return McpExecutionResult(isError = true, text = "Restore this folder from Trash before wearing it as an outfit.")
                }
                if (inv.folders[folderUuid] == null) {
                    val myOutfitsId = myOutfitsFolderId()
                    if (myOutfitsId != null && myOutfitsId !in inv.loaded) {
                        try {
                            fetchFolder(myOutfitsId)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Best-effort prefetch of My Outfits; fall back to wearOutfitFolderResult(folderUuid).
                        }
                        inv = inventory()
                        if (isMcpCurrentOutfitFolderOrDescendant(inv, folderUuid)) {
                            return McpExecutionResult(isError = true, text = "Current Outfit cannot be worn as an outfit folder.")
                        }
                        if (isMcpTrashFolderOrDescendant(inv, folderUuid)) {
                            return McpExecutionResult(isError = true, text = "Restore this folder from Trash before wearing it as an outfit.")
                        }
                    }
                }
                val folderLabel = inv.folders[folderUuid]?.name?.takeIf { it.isNotBlank() }
                    ?: query.takeIf { it.isNotBlank() }
                    ?: folderUuid.toString()
                val result = try {
                    wearOutfitFolder(folderUuid, replaceOutfit)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return McpExecutionResult(
                        isError = true,
                        text = e.message?.takeIf { it.isNotBlank() } ?: "Could not wear outfit '$folderLabel'.",
                    )
                }
                return if (result.isSuccess) {
                    McpExecutionResult(text = "Wearing outfit folder '$folderLabel' (replace=$replaceOutfit).")
                } else {
                    McpExecutionResult(isError = true, text = result.toUserMessage())
                }
            }

            if (query.isEmpty()) {
                return McpExecutionResult(isError = true, text = "Matching outfit folder not found.")
            }

            var fetchErrorMessage: String? = null
            val myOutfitsIdBefore = myOutfitsFolderId()
            if (myOutfitsIdBefore != null && myOutfitsIdBefore !in inv.loaded) {
                try {
                    fetchFolder(myOutfitsIdBefore)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    fetchErrorMessage = e.message?.takeIf { it.isNotBlank() } ?: "Could not load My Outfits folder."
                }
                inv = inventory()
            }

            val folder = resolveMcpOutfitFolderByQuery(inv, myOutfitsFolderId(), query)
                ?: return McpExecutionResult(isError = true, text = fetchErrorMessage ?: "Matching outfit folder not found.")
            val result = try {
                wearOutfitFolder(folder.id, replaceOutfit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return McpExecutionResult(
                    isError = true,
                    text = e.message?.takeIf { it.isNotBlank() } ?: "Could not wear outfit '${folder.name}'.",
                )
            }
            if (result.isSuccess) {
                McpExecutionResult(text = "Wearing outfit folder '${folder.name}' (replace=$replaceOutfit).")
            } else {
                McpExecutionResult(isError = true, text = result.toUserMessage())
            }
        }

        else -> McpExecutionResult(isError = true, text = "Unsupported action '$action'. Use wear_item, detach_item, or wear_outfit.")
    }
}
