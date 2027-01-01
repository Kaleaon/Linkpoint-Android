package app.linkpoint.core.sim

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.net.Messages
import java.util.UUID

internal data class FolderDescendentsSnapshot(
    val folder: InventoryFolder,
    val folders: List<InventoryFolder>,
    val items: List<InventoryItem>,
)

internal data class MergedIarDelta(
    val importRootId: UUID,
    val folders: List<InventoryFolder>,
    val items: List<InventoryItem>,
)

/**
 * Thread-safe, encapsulated inventory tree for a single [LocalGridServer] account or shared library.
 *
 * All folder and item mutations pass through synchronized domain methods here so parent, source,
 * and destination folder versions always increment consistently and tree invariants (non-movable
 * root, acyclic folder hierarchy, non-purgeable root) cannot be bypassed by individual handlers.
 */
internal class AccountInventory(
    private val ownerId: UUID,
    val rootId: UUID,
    isLibrary: Boolean = false,
) {
    private val lock = Any()
    private val folders = LinkedHashMap<UUID, InventoryFolder>()
    private val items = LinkedHashMap<UUID, InventoryItem>()

    init {
        if (isLibrary) {
            folders[rootId] = InventoryFolder(rootId, UUID(0, 0), "Library", 8, 1)
            val texturesId = childId(rootId, "Textures")
            val notecardsId = childId(rootId, "Notecards")
            val scriptsId = childId(rootId, "Scripts")
            val clothingId = childId(rootId, "Clothing")
            folders[texturesId] = InventoryFolder(texturesId, rootId, "Textures", 0, 1)
            folders[notecardsId] = InventoryFolder(notecardsId, rootId, "Notecards", 7, 1)
            folders[scriptsId] = InventoryFolder(scriptsId, rootId, "Scripts", 10, 1)
            folders[clothingId] = InventoryFolder(clothingId, rootId, "Clothing", 5, 1)
            addStarterItem(ownerId, texturesId, "Library Grid Texture", 0, "Grid Library starter texture")
            addStarterItem(ownerId, notecardsId, "Library Welcome Note", 7, "Grid Library welcome notecard")
            addStarterItem(ownerId, scriptsId, "Library Hello Script", 10, "Grid Library sample LSL script")
            addStarterItem(ownerId, clothingId, "Library Starter Shirt", 5, "Grid Library starter clothing", invType = 18)
        } else {
            folders[rootId] = InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1)
            val objectsId = childId(rootId, "Objects")
            val notecardsId = childId(rootId, "Notecards")
            val texturesId = childId(rootId, "Textures")
            val clothingId = childId(rootId, "Clothing")
            val bodyPartsId = childId(rootId, "Body Parts")
            val trashId = childId(rootId, "Trash")
            val lostAndFoundId = childId(rootId, "Lost and Found")
            val currentOutfitId = childId(rootId, "Current Outfit")
            val myOutfitsId = childId(rootId, "My Outfits")
            val receivedItemsId = childId(rootId, "Received Items")
            folders[objectsId] = InventoryFolder(objectsId, rootId, "Objects", 6, 1)
            folders[notecardsId] = InventoryFolder(notecardsId, rootId, "Notecards", 7, 1)
            folders[texturesId] = InventoryFolder(texturesId, rootId, "Textures", 0, 1)
            folders[clothingId] = InventoryFolder(clothingId, rootId, "Clothing", 5, 1)
            folders[bodyPartsId] = InventoryFolder(bodyPartsId, rootId, "Body Parts", 13, 1)
            folders[trashId] = InventoryFolder(trashId, rootId, "Trash", 14, 1)
            folders[lostAndFoundId] = InventoryFolder(lostAndFoundId, rootId, "Lost and Found", 16, 1)
            folders[currentOutfitId] = InventoryFolder(currentOutfitId, rootId, "Current Outfit", 46, 1)
            folders[myOutfitsId] = InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1)
            folders[receivedItemsId] = InventoryFolder(receivedItemsId, rootId, "Received Items", 50, 1)
            addStarterItem(ownerId, objectsId, "Starter cube", 6)
            addStarterItem(ownerId, notecardsId, "Welcome", 7)
            addStarterItem(ownerId, texturesId, "Local texture", 0)
        }
    }

    fun findSystemFolderId(typeDefault: Int): UUID? = synchronized(lock) {
        folders.values.firstOrNull { it.parentId == rootId && it.typeDefault == typeDefault }?.id
            ?: folders.values.firstOrNull { it.typeDefault == typeDefault }?.id
    }

    fun addItem(item: InventoryItem): InventoryItem? = synchronized(lock) {
        if (item.parentId !in folders) return@synchronized null
        val stored = item.withRecomputedCrc32()
        items[stored.id] = stored
        incrementFolderVersionLocked(stored.parentId)
        stored
    }

    fun foldersSnapshot(): List<InventoryFolder> = synchronized(lock) {
        folders.values.toList()
    }

    fun itemsSnapshot(): List<InventoryItem> = synchronized(lock) {
        items.values.toList()
    }

    fun fetchDescendents(
        folderId: UUID,
        fetchFolders: Boolean = true,
        fetchItems: Boolean = true,
    ): FolderDescendentsSnapshot? = synchronized(lock) {
        val folder = folders[folderId] ?: return@synchronized null
        val childFolders = if (fetchFolders) {
            folders.values.filter { it.parentId == folderId }
        } else {
            emptyList()
        }
        val childItems = if (fetchItems) {
            items.values.filter { it.parentId == folderId }
        } else {
            emptyList()
        }
        FolderDescendentsSnapshot(
            folder = folder,
            folders = childFolders,
            items = childItems,
        )
    }

    fun findItem(itemId: UUID): InventoryItem? = synchronized(lock) {
        items[itemId]
    }

    fun hasFolder(folderId: UUID): Boolean = synchronized(lock) {
        folderId in folders
    }

    fun hasItem(itemId: UUID): Boolean = synchronized(lock) {
        itemId in items
    }

    fun createFolder(
        folderId: UUID,
        parentId: UUID,
        typeDefault: Int,
        name: String,
    ): InventoryFolder? = synchronized(lock) {
        if (folderId == rootId || parentId !in folders) return@synchronized null
        val prior = folders[folderId]
        if (prior != null && parentId in subtreeIdsLocked(folderId)) return@synchronized null
        val created = InventoryFolder(
            id = folderId,
            parentId = parentId,
            name = name,
            typeDefault = typeDefault,
            version = (prior?.version ?: 0) + 1,
        )
        folders[folderId] = created
        prior?.parentId?.let { priorParent ->
            if (priorParent != parentId) {
                incrementFolderVersionLocked(priorParent)
            }
        }
        incrementFolderVersionLocked(parentId)
        created
    }

    fun updateFolder(
        folderId: UUID,
        parentId: UUID,
        typeDefault: Int,
        name: String,
    ): InventoryFolder? = synchronized(lock) {
        val prior = folders[folderId]
        if (prior == null) {
            if (folderId == rootId || parentId !in folders) return@synchronized null
            val created = InventoryFolder(
                id = folderId,
                parentId = parentId,
                name = name,
                typeDefault = typeDefault,
                version = 1,
            )
            folders[folderId] = created
            incrementFolderVersionLocked(parentId)
            return@synchronized created
        }
        val effectiveParentId = when {
            folderId == rootId -> prior.parentId
            parentId == prior.parentId -> prior.parentId
            parentId in folders && parentId !in subtreeIdsLocked(folderId) -> parentId
            else -> return@synchronized null
        }
        val updated = InventoryFolder(
            id = folderId,
            parentId = effectiveParentId,
            name = name,
            typeDefault = typeDefault,
            version = prior.version + 1,
        )
        folders[folderId] = updated
        prior.parentId?.let(::incrementFolderVersionLocked)
        if (effectiveParentId != null && effectiveParentId != prior.parentId) {
            incrementFolderVersionLocked(effectiveParentId)
        }
        updated
    }

    fun moveFolder(folderId: UUID, newParentId: UUID): Boolean = synchronized(lock) {
        if (folderId == rootId) return@synchronized false
        val prior = folders[folderId] ?: return@synchronized false
        if (newParentId !in folders) return@synchronized false
        if (newParentId == folderId || newParentId in subtreeIdsLocked(folderId)) return@synchronized false
        folders[folderId] = prior.copy(parentId = newParentId, version = prior.version + 1)
        prior.parentId?.let(::incrementFolderVersionLocked)
        if (newParentId != prior.parentId) {
            incrementFolderVersionLocked(newParentId)
        }
        true
    }

    fun removeFolder(folderId: UUID): Boolean = synchronized(lock) {
        if (folderId == rootId) return@synchronized false
        val prior = folders[folderId] ?: return@synchronized false
        val removed = subtreeIdsLocked(folderId)
        removed.forEach { folders.remove(it) }
        items.entries.removeIf { it.value.parentId in removed }
        prior.parentId?.let(::incrementFolderVersionLocked)
        true
    }

    fun purgeDescendents(folderId: UUID): Boolean = synchronized(lock) {
        if (folderId == rootId) return@synchronized false
        if (folderId !in folders) return@synchronized false
        val subtree = subtreeIdsLocked(folderId)
        val descendants = subtree - folderId
        descendants.forEach { folders.remove(it) }
        items.entries.removeIf { it.value.parentId in subtree }
        incrementFolderVersionLocked(folderId)
        true
    }

    fun createItem(
        folderId: UUID,
        assetType: Int,
        invType: Int,
        wearableType: Int,
        nextOwnerMask: Long,
        name: String,
        description: String,
        creationDate: Int,
    ): InventoryItem? = synchronized(lock) {
        if (folderId !in folders) return@synchronized null
        val itemId = UUID.randomUUID()
        val assetId = UUID.randomUUID()
        val flags = if (assetType == ASSET_TYPE_CLOTHING ||
            assetType == ASSET_TYPE_BODYPART ||
            invType == INV_TYPE_WEARABLE
        ) {
            wearableType and 0xFF
        } else {
            0
        }
        val created = InventoryItem(
            id = itemId,
            parentId = folderId,
            name = name,
            assetType = assetType,
            invType = invType,
            description = description,
            assetId = assetId,
            flags = flags,
            creatorId = ownerId,
            ownerId = ownerId,
            nextOwnerMask = nextOwnerMask and 0xFFFFFFFFL,
            creationDate = creationDate,
        ).withRecomputedCrc32()
        items[itemId] = created
        incrementFolderVersionLocked(folderId)
        created
    }

    fun moveItem(itemId: UUID, newFolderId: UUID, newName: String): InventoryItem? = synchronized(lock) {
        val existing = items[itemId] ?: return@synchronized null
        if (newFolderId !in folders) return@synchronized null
        val moved = existing.copy(
            parentId = newFolderId,
            name = newName.ifBlank { existing.name },
        ).withRecomputedCrc32()
        items[itemId] = moved
        incrementFolderVersionLocked(existing.parentId)
        if (newFolderId != existing.parentId) {
            incrementFolderVersionLocked(newFolderId)
        }
        moved
    }

    fun updateItem(
        itemId: UUID,
        ownerId: UUID,
        parentId: UUID,
        name: String,
        description: String,
        groupId: UUID,
        groupOwned: Boolean,
        baseMask: Long,
        ownerMask: Long,
        groupMask: Long,
        everyoneMask: Long,
        nextOwnerMask: Long,
        flags: Int,
        saleType: Int,
        salePrice: Int,
        creationDate: Int,
    ): InventoryItem? = synchronized(lock) {
        val existing = items[itemId]
        if (existing == null || existing.ownerId != ownerId) {
            return@synchronized null
        }
        val nextParentId = if (parentId != Messages.NULL_UUID && parentId in folders) {
            parentId
        } else {
            existing.parentId
        }
        val updated = existing.copy(
            parentId = nextParentId,
            name = name,
            description = description,
            groupId = groupId,
            groupOwned = groupOwned,
            baseMask = baseMask,
            ownerMask = ownerMask,
            groupMask = groupMask,
            everyoneMask = everyoneMask,
            nextOwnerMask = nextOwnerMask,
            flags = flags,
            saleType = saleType,
            salePrice = salePrice,
            creationDate = if (creationDate != 0) creationDate else existing.creationDate,
        ).withRecomputedCrc32()
        items[itemId] = updated
        incrementFolderVersionLocked(existing.parentId)
        if (nextParentId != existing.parentId) {
            incrementFolderVersionLocked(nextParentId)
        }
        updated
    }

    fun copyItem(
        sourceItem: InventoryItem,
        newFolderId: UUID,
        newName: String,
        ownerId: UUID,
    ): InventoryItem? = synchronized(lock) {
        if (newFolderId !in folders) return@synchronized null
        val copiedId = UUID.randomUUID()
        val copied = sourceItem.copy(
            id = copiedId,
            parentId = newFolderId,
            name = newName.ifBlank { sourceItem.name },
            ownerId = ownerId,
            lastOwnerId = sourceItem.ownerId,
        ).withRecomputedCrc32()
        items[copiedId] = copied
        incrementFolderVersionLocked(newFolderId)
        copied
    }

    fun removeItem(itemId: UUID): InventoryItem? = synchronized(lock) {
        val removed = items.remove(itemId) ?: return@synchronized null
        incrementFolderVersionLocked(removed.parentId)
        removed
    }

    fun linkItem(
        folderId: UUID,
        targetId: UUID,
        assetType: Int,
        invType: Int,
        name: String,
        description: String,
        ownerId: UUID,
        targetExistsExternally: Boolean,
    ): InventoryItem? = synchronized(lock) {
        if (folderId !in folders) return@synchronized null
        val isFolderLink = assetType == ASSET_TYPE_LINK_FOLDER
        val targetExists = targetExistsExternally ||
            if (isFolderLink) targetId in folders else targetId in items
        if (!targetExists) return@synchronized null
        val linkId = UUID.randomUUID()
        val link = InventoryItem(
            id = linkId,
            parentId = folderId,
            name = name,
            assetType = assetType,
            invType = invType,
            description = description,
            assetId = targetId,
            ownerId = ownerId,
            creatorId = ownerId,
        ).withRecomputedCrc32()
        items[linkId] = link
        incrementFolderVersionLocked(folderId)
        link
    }

    fun mergeImportedIar(
        ownerId: UUID,
        parsed: IarInspectResult,
        foldersToMerge: List<IarArchiveFolder>,
        itemsToMerge: List<IarArchiveItem>,
        includedFolderIds: Set<UUID>,
    ): MergedIarDelta {
        val importRootId = UUID.nameUUIDFromBytes("$rootId:Imported IAR".toByteArray(Charsets.UTF_8))
        return synchronized(lock) {
            val existingImportSubtreeIds = if (importRootId in folders) {
                subtreeIdsLocked(importRootId) - importRootId
            } else {
                emptySet()
            }
            val protectedFolderIds = HashSet<UUID>(folders.size + 4)
            protectedFolderIds += rootId
            protectedFolderIds += importRootId
            protectedFolderIds += Messages.NULL_UUID
            protectedFolderIds += parsed.rootFolderId
            for (existingId in folders.keys) {
                if (existingId !in existingImportSubtreeIds) {
                    protectedFolderIds += existingId
                }
            }

            val staged = stageAndValidateImportedFolders(
                importRootId = importRootId,
                archiveRootId = parsed.rootFolderId,
                foldersToMerge = foldersToMerge,
                includedFolderIds = includedFolderIds,
                protectedFolderIds = protectedFolderIds,
                existingVersionLookup = { id -> folders[id]?.version ?: 0 },
            )

            val updatedParentIds = LinkedHashSet<UUID>()
            var createdImportRoot = false
            if (importRootId !in folders) {
                folders[importRootId] = InventoryFolder(
                    id = importRootId,
                    parentId = rootId,
                    name = "Imported IAR",
                    typeDefault = -1,
                    version = 1,
                )
                createdImportRoot = true
            }
            if (createdImportRoot || staged.orderedFolders.isNotEmpty() || itemsToMerge.isNotEmpty()) {
                updatedParentIds += rootId
                updatedParentIds += importRootId
            }

            for (folder in staged.orderedFolders) {
                folders[folder.id] = folder
                folder.parentId?.let { updatedParentIds += it }
            }

            val mergedItems = ArrayList<InventoryItem>(itemsToMerge.size)
            for (item in itemsToMerge) {
                val mappedParent = staged.sourceToTargetId[item.parentFolderId]
                val targetFolderId = when {
                    mappedParent != null && mappedParent in folders -> mappedParent
                    item.parentFolderId in existingImportSubtreeIds && item.parentFolderId in folders -> item.parentFolderId
                    else -> importRootId
                }
                val invItem = LocalGridIarCodec.toInventoryItem(item, ownerId = ownerId).copy(
                    parentId = targetFolderId,
                ).withRecomputedCrc32()
                items[item.id] = invItem
                mergedItems += invItem
                updatedParentIds += targetFolderId
            }
            for (folderId in updatedParentIds) {
                incrementFolderVersionLocked(folderId)
            }

            val mergedFolders = ArrayList<InventoryFolder>(staged.orderedFolders.size + 1)
            if (createdImportRoot || staged.orderedFolders.isNotEmpty() || itemsToMerge.isNotEmpty()) {
                folders[importRootId]?.let { mergedFolders += it }
            }
            for (stagedFolder in staged.orderedFolders) {
                folders[stagedFolder.id]?.let { mergedFolders += it }
            }
            MergedIarDelta(
                importRootId = importRootId,
                folders = mergedFolders,
                items = mergedItems,
            )
        }
    }

    private fun childId(root: UUID, name: String) = UUID.nameUUIDFromBytes("$root:$name".toByteArray(Charsets.UTF_8))

    private fun addStarterItem(
        ownerId: UUID,
        folderId: UUID,
        name: String,
        type: Int,
        description: String = "Local region starter item",
        invType: Int = type,
    ) {
        val itemId = UUID.nameUUIDFromBytes("$folderId:$name".toByteArray(Charsets.UTF_8))
        val assetId = UUID.nameUUIDFromBytes("$itemId:asset".toByteArray(Charsets.UTF_8))
        items[itemId] = InventoryItem(
            id = itemId,
            parentId = folderId,
            name = name,
            assetType = type,
            invType = invType,
            description = description,
            assetId = assetId,
            ownerId = ownerId,
            creatorId = ownerId,
        )
    }

    private fun incrementFolderVersionLocked(folderId: UUID) {
        folders[folderId]?.let { folder ->
            folders[folderId] = folder.copy(version = folder.version + 1)
        }
    }

    private fun subtreeIdsLocked(rootFolderId: UUID): Set<UUID> {
        val result = LinkedHashSet<UUID>()
        val queue = ArrayDeque<UUID>()
        queue.add(rootFolderId)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (result.add(current)) {
                folders.values.filter { it.parentId == current }.forEach { queue.add(it.id) }
            }
        }
        return result
    }

    private data class StagedIarFolders(
        val orderedFolders: List<InventoryFolder>,
        val sourceToTargetId: Map<UUID, UUID>,
    )

    companion object {
        private const val ASSET_TYPE_CLOTHING = 5
        private const val ASSET_TYPE_BODYPART = 13
        private const val ASSET_TYPE_LINK_FOLDER = 25
        private const val INV_TYPE_WEARABLE = 18

        /**
         * Validates that [foldersToMerge] forms an acyclic hierarchy reachable from the import root
         * before committing any assets or inventory mutations.
         */
        fun validateImportedIarFolders(
            archiveRootId: UUID,
            foldersToMerge: List<IarArchiveFolder>,
            includedFolderIds: Set<UUID>,
        ) {
            val validationRootId = UUID.nameUUIDFromBytes("linkpoint-iar-validation-root".toByteArray(Charsets.UTF_8))
            val protectedIds = hashSetOf(validationRootId, Messages.NULL_UUID, archiveRootId)
            val _ = stageAndValidateImportedFolders(
                importRootId = validationRootId,
                archiveRootId = archiveRootId,
                foldersToMerge = foldersToMerge,
                includedFolderIds = includedFolderIds,
                protectedFolderIds = protectedIds,
                existingVersionLookup = { 0 },
            )
        }

        private fun stageAndValidateImportedFolders(
            importRootId: UUID,
            archiveRootId: UUID,
            foldersToMerge: List<IarArchiveFolder>,
            includedFolderIds: Set<UUID>,
            protectedFolderIds: Set<UUID>,
            existingVersionLookup: (UUID) -> Int,
        ): StagedIarFolders {
            val assignedTargetIds = HashSet<UUID>(foldersToMerge.size)
            val sourceToTargetId = HashMap<UUID, UUID>(foldersToMerge.size)
            val resolvedEntries = ArrayList<Pair<IarArchiveFolder, UUID>>(foldersToMerge.size)

            for (folder in foldersToMerge) {
                val targetId = if (folder.id !in protectedFolderIds && folder.id !in assignedTargetIds) {
                    folder.id
                } else {
                    remapImportedFolderId(
                        importRootId = importRootId,
                        folder = folder,
                        protectedFolderIds = protectedFolderIds,
                        assignedTargetIds = assignedTargetIds,
                    )
                }
                assignedTargetIds += targetId
                if (folder.id !in sourceToTargetId) {
                    sourceToTargetId[folder.id] = targetId
                }
                resolvedEntries += folder to targetId
            }

            val remaining = ArrayList<InventoryFolder>(resolvedEntries.size)
            for ((folder, targetId) in resolvedEntries) {
                val parentId = when {
                    folder.parentId == null || folder.parentId == archiveRootId -> importRootId
                    folder.parentId in includedFolderIds -> sourceToTargetId[folder.parentId] ?: importRootId
                    else -> importRootId
                }
                val priorVersion = existingVersionLookup(targetId)
                remaining += LocalGridIarCodec.toInventoryFolder(folder, parentOverride = parentId)
                    .copy(id = targetId, version = priorVersion + 1)
            }

            val orderedFolders = ArrayList<InventoryFolder>(remaining.size)
            val emittedIds = hashSetOf(importRootId)
            while (remaining.isNotEmpty()) {
                var progressed = false
                val iter = remaining.iterator()
                while (iter.hasNext()) {
                    val candidate = iter.next()
                    if (candidate.id != candidate.parentId && candidate.parentId in emittedIds) {
                        orderedFolders += candidate
                        emittedIds += candidate.id
                        iter.remove()
                        progressed = true
                    }
                }
                if (!progressed) {
                    throw IllegalArgumentException(
                        "Imported IAR contains cyclic or unreachable folders: ${remaining.joinToString { "${it.name} (${it.id})" }}",
                    )
                }
            }

            return StagedIarFolders(
                orderedFolders = orderedFolders,
                sourceToTargetId = sourceToTargetId,
            )
        }

        private fun remapImportedFolderId(
            importRootId: UUID,
            folder: IarArchiveFolder,
            protectedFolderIds: Set<UUID>,
            assignedTargetIds: Set<UUID>,
        ): UUID {
            val pathKey = folder.path.trim().ifEmpty { "${folder.name}:${folder.id}" }
            var attempt = 0
            while (true) {
                val seed = if (attempt == 0) {
                    "$importRootId:iar-folder:$pathKey"
                } else {
                    "$importRootId:iar-folder:$pathKey#$attempt"
                }
                val candidate = UUID.nameUUIDFromBytes(seed.toByteArray(Charsets.UTF_8))
                if (candidate !in protectedFolderIds && candidate !in assignedTargetIds) {
                    return candidate
                }
                attempt++
            }
        }
    }
}
