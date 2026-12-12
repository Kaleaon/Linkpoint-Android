package app.linkpoint.core

import app.linkpoint.core.inventory.AisHttpException
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.logging.Logger

/**
 * Serialized Current Outfit Folder (COF) sync coordinator owned by [ViewerSession].
 *
 * All COF reads and link mutations acquire [mutex], fetch an unloaded COF before
 * reading or mutating entries, propagate server errors from [InventoryRepository.createLink]
 * and [InventoryRepository.deleteItem], never fabricate random link UUIDs on failure,
 * and mark COF stale for re-fetch when any server write fails.
 */
internal class CofSyncCoordinator(
    private val mutex: Mutex,
    private val currentCofId: () -> UUID?,
    private val inventoryFlow: MutableStateFlow<InventoryState>,
    private val fetchFolder: suspend (UUID) -> Unit,
    private val repositoryProvider: () -> InventoryRepository,
    private val onSyncFailure: (message: String, cause: Throwable?) -> Unit,
    private val onUpdatedCategoryVersions: (Map<String, Int>) -> Unit = {},
    private val onRequestServerSideBakeLocked: suspend () -> Boolean = { false },
    private val canFetchCof: () -> Boolean = { false },
    private val onLocalInventoryIdsCreated: (Collection<UUID>) -> Unit = {},
    private val updateInventory: (((InventoryState) -> InventoryState) -> Unit) = { transform ->
        inventoryFlow.update(transform)
    },
    private val onItemsAddedToFolder: (folderId: UUID, itemIds: Collection<UUID>) -> Unit = { _, _ -> },
    private val onItemsRemovedFromFolder: (folderId: UUID, itemIds: Collection<UUID>) -> Unit = { _, _ -> },
) {
    /** Ensure [cofId] is loaded in [inventoryFlow] while holding [mutex]. */
    suspend fun ensureCofLoaded(cofId: UUID): Boolean =
        mutex.withLock {
            ensureCofLoadedLocked(cofId)
        }

    /**
     * Remove specific COF link item IDs in a serialized transaction.
     * Fetches COF first if unloaded. Leaves local entries untouched if server deletion
     * returns `false` or throws, marking COF stale and notifying [onSyncFailure].
     */
    suspend fun removeLinksByIds(
        cofId: UUID,
        linkItemIds: List<UUID>,
        requestBake: Boolean = true,
    ): Boolean =
        mutex.withLock {
            if (linkItemIds.isEmpty()) return@withLock true
            ensureCofLoadedLocked(cofId)
            val result = removeLinksByIdsLocked(cofId, linkItemIds)
            if (requestBake) {
                onRequestServerSideBakeLocked()
            }
            result
        }

    /**
     * Remove COF entries matching any ID in [targetOrLinkIds] (by entry `id` or `AT_LINK.assetId`).
     * Fetches COF first if unloaded before scanning COF entries.
     */
    suspend fun removeLinksMatching(
        cofId: UUID,
        targetOrLinkIds: Set<UUID>,
        requestBake: Boolean = true,
    ): Boolean =
        mutex.withLock {
            if (targetOrLinkIds.isEmpty()) return@withLock true
            ensureCofLoadedLocked(cofId)
            val matchingIds =
                inventoryFlow.value.items[cofId]
                    .orEmpty()
                    .filter { entry ->
                        entry.id in targetOrLinkIds ||
                            (entry.assetType == ViewerSession.AT_LINK && entry.assetId in targetOrLinkIds)
                    }.map { it.id }
            val result = removeLinksByIdsLocked(cofId, matchingIds)
            if (requestBake) {
                onRequestServerSideBakeLocked()
            }
            result
        }

    /**
     * Atomically (under [mutex]) load an unloaded COF, delete links for [replacedItemIds],
     * create new `AT_LINK` entries for [itemsToLink], and optionally replace the
     * `AT_LINK_FOLDER` base-outfit marker.
     *
     * Never fabricates a random UUID on `createLink` failure and never removes local entries
     * when `deleteItem` fails. Marks COF stale and reports errors via [onSyncFailure].
     */
    suspend fun syncAddItems(
        itemsToLink: List<InventoryItem>,
        replacedItemIds: Set<UUID> = emptySet(),
        baseOutfitFolder: InventoryFolder? = null,
        requestBake: Boolean = true,
    ): Boolean =
        mutex.withLock {
            val cofId = currentCofId() ?: return@withLock false
            ensureCofLoadedLocked(cofId)

            var allSucceeded = true
            val inv = inventoryFlow.value
            val existingCof = inv.items[cofId].orEmpty()
            if (replacedItemIds.isNotEmpty()) {
                val staleLinks =
                    existingCof
                        .filter { cofEntry ->
                            cofEntry.id in replacedItemIds ||
                                (cofEntry.assetType == ViewerSession.AT_LINK && cofEntry.assetId in replacedItemIds)
                        }.map { it.id }
                if (!removeLinksByIdsLocked(cofId, staleLinks)) {
                    allSucceeded = false
                }
            }

            val currentCof = inventoryFlow.value.items[cofId].orEmpty()
            val repo = repositoryProvider()
            val addedEntries = mutableListOf<InventoryItem>()
            var firstCreateError: Throwable? = null
            var anyCreateFailed = false
            var needsCofRefresh = false

            for (rawItem in itemsToLink) {
                val resolved = inv.resolveItem(rawItem)
                val targetId = inv.linkTargetId(rawItem)
                val alreadyLinked =
                    currentCof.any {
                        it.id == targetId || (it.assetType == ViewerSession.AT_LINK && it.assetId == targetId)
                    } ||
                        addedEntries.any { it.assetType == ViewerSession.AT_LINK && it.assetId == targetId }
                if (alreadyLinked) continue
                val effType = inv.effectiveAssetType(rawItem)
                val linkInvType = if (effType == 5 || effType == 13) 18 else resolved.invType
                val linkId =
                    try {
                        createLinkStrict(
                            repo = repo,
                            folderId = cofId,
                            targetId = targetId,
                            assetType = ViewerSession.AT_LINK,
                            invType = linkInvType,
                            name = resolved.name,
                            description = resolved.description,
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (firstCreateError == null) firstCreateError = e
                        anyCreateFailed = true
                        null
                    }
                if (linkId == null) {
                    if (!anyCreateFailed) {
                        needsCofRefresh = true
                    }
                    continue
                }

                addedEntries +=
                    InventoryItem(
                        id = linkId,
                        parentId = cofId,
                        name = resolved.name,
                        assetType = ViewerSession.AT_LINK,
                        invType = linkInvType,
                        description = resolved.description,
                        assetId = targetId,
                        flags = resolved.flags,
                    )
            }

            if (baseOutfitFolder != null) {
                val oldFolderLinks =
                    inventoryFlow.value.items[cofId]
                        .orEmpty()
                        .filter { it.assetType == ViewerSession.AT_LINK_FOLDER }
                        .map { it.id }
                if (!removeLinksByIdsLocked(cofId, oldFolderLinks)) {
                    allSucceeded = false
                }
                var folderCreateFailed = false
                val folderLinkId =
                    try {
                        createLinkStrict(
                            repo = repo,
                            folderId = cofId,
                            targetId = baseOutfitFolder.id,
                            assetType = ViewerSession.AT_LINK_FOLDER,
                            invType = 8,
                            name = baseOutfitFolder.name,
                            description = "",
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (firstCreateError == null) firstCreateError = e
                        anyCreateFailed = true
                        folderCreateFailed = true
                        null
                    }
                if (folderLinkId != null) {
                    addedEntries +=
                        InventoryItem(
                            id = folderLinkId,
                            parentId = cofId,
                            name = baseOutfitFolder.name,
                            assetType = ViewerSession.AT_LINK_FOLDER,
                            invType = 8,
                            description = "",
                            assetId = baseOutfitFolder.id,
                            flags = 0,
                        )
                } else if (!folderCreateFailed) {
                    needsCofRefresh = true
                }
            }

            if (addedEntries.isNotEmpty()) {
                onLocalInventoryIdsCreated(addedEntries.map { it.id })
                updateInventory { st ->
                    val cur = st.items[cofId].orEmpty()
                    val existingIds = cur.map { it.id }.toSet()
                    val missing = addedEntries.filterNot { it.id in existingIds }
                    if (missing.isEmpty()) {
                        st
                    } else {
                        onItemsAddedToFolder(cofId, missing.map { it.id })
                        st.copy(items = st.items + (cofId to (cur + missing)))
                    }
                }
            }

            if (needsCofRefresh && canFetchCof()) {
                try {
                    fetchFolder(cofId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Best-effort COF refresh when link creation did not return a server-assigned ID.
                }
            }

            if (anyCreateFailed) {
                markCofStale(cofId)
                val msg = "Failed to save Current Outfit Folder link on server"
                logger.warning("$msg: ${firstCreateError?.message ?: "unknown error"}")
                onSyncFailure(msg, firstCreateError)
                allSucceeded = false
            }

            if (requestBake) {
                onRequestServerSideBakeLocked()
            }

            allSucceeded
        }

    private suspend fun ensureCofLoadedLocked(cofId: UUID): Boolean {
        if (cofId in inventoryFlow.value.loaded) return true
        return try {
            fetchFolder(cofId)
            cofId in inventoryFlow.value.loaded
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.warning("Failed to fetch unloaded Current Outfit Folder ($cofId): ${e.message}")
            false
        }
    }

    private suspend fun createLinkStrict(
        repo: InventoryRepository,
        folderId: UUID,
        targetId: UUID,
        assetType: Int,
        invType: Int,
        name: String,
        description: String,
    ): UUID? {
        val result =
            try {
                repo.createLinkWithVersions(
                    folderId = folderId.toString(),
                    targetId = targetId.toString(),
                    assetType = assetType,
                    invType = invType,
                    name = name,
                    description = description,
                )
            } catch (e: AisHttpException) {
                if (e.statusCode in 200..299) return null
                throw e
            }
        onUpdatedCategoryVersions(result.updatedCategoryVersions)
        val trimmed = result.value?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val parsed =
            try {
                UUID.fromString(trimmed)
            } catch (e: IllegalArgumentException) {
                throw IllegalStateException("Inventory service returned invalid COF link UUID: '$trimmed'", e)
            }
        if (parsed == Messages.NULL_UUID || parsed == targetId) return null
        return parsed
    }

    private suspend fun removeLinksByIdsLocked(
        cofId: UUID,
        linkItemIds: List<UUID>,
    ): Boolean {
        if (linkItemIds.isEmpty()) return true
        val uniqueIds = LinkedHashSet(linkItemIds)
        val cofById = inventoryFlow.value.items[cofId].orEmpty().associateBy { it.id }
        val deletableIds =
            uniqueIds.filter { linkId ->
                val entry = cofById[linkId] ?: return@filter false
                (entry.assetType == ViewerSession.AT_LINK || entry.assetType == ViewerSession.AT_LINK_FOLDER) &&
                    entry.id != entry.assetId
            }
        val nonLinkLocalRemoveIds = uniqueIds - deletableIds.toSet()
        val deletedIds = HashSet<UUID>(deletableIds.size)
        var firstError: Throwable? = null
        var anyFailed = false

        if (deletableIds.isNotEmpty()) {
            val repo = repositoryProvider()
            for (linkId in deletableIds) {
                val deleted =
                    try {
                        val result = repo.deleteItemWithVersions(linkId.toString(), parentFolderId = cofId.toString())
                        onUpdatedCategoryVersions(result.updatedCategoryVersions)
                        result.value
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (firstError == null) firstError = e
                        anyFailed = true
                        false
                    }
                if (deleted) {
                    deletedIds += linkId
                } else {
                    anyFailed = true
                }
            }
        }

        val removeFromLocal = deletedIds + nonLinkLocalRemoveIds
        if (removeFromLocal.isNotEmpty()) {
            updateInventory { st ->
                val current = st.items[cofId].orEmpty()
                onItemsRemovedFromFolder(cofId, removeFromLocal)
                st.copy(items = st.items + (cofId to current.filterNot { it.id in removeFromLocal }))
            }
        }

        if (anyFailed) {
            markCofStale(cofId)
            val msg = "Failed to delete Current Outfit Folder link on server"
            logger.warning("$msg: ${firstError?.message ?: "server returned false"}")
            onSyncFailure(msg, firstError)
        }

        return !anyFailed
    }

    private fun markCofStale(cofId: UUID) {
        updateInventory { st ->
            if (cofId in st.loaded) st.copy(loaded = st.loaded - cofId) else st
        }
    }

    companion object {
        private val logger: Logger = Logger.getLogger("CofSyncCoordinator")
    }
}
