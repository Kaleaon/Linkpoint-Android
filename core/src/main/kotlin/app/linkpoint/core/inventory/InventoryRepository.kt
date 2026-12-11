package app.linkpoint.core.inventory

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

class InventoryRepository(
    private val aisClient: AisOperations?,
    private val udpDataSource: UdpInventoryDataSource,
    private val onUdpFolderMutated: ((folderId: String) -> Unit)? = null,
) {
    suspend fun copyCategory(folderId: String, targetFolderId: String): String =
        withFallback(
            aisCall = { it.copyCategory(folderId, targetFolderId) },
            udpCall = { udpDataSource.copyFolder(folderId, targetFolderId).also { onUdpFolderMutated?.invoke(targetFolderId) } },
        )

    suspend fun moveCategory(folderId: String, targetFolderId: String): String =
        withFallback(
            aisCall = { it.moveCategory(folderId, targetFolderId) },
            udpCall = { udpDataSource.moveFolder(folderId, targetFolderId).also { onUdpFolderMutated?.invoke(targetFolderId) } },
        )

    suspend fun createFolder(parentId: String, name: String, folderType: Int = -1): String =
        withFallback(
            aisCall = { it.createFolder(parentId, name, folderType) },
            udpCall = { udpDataSource.createFolder(parentId, name, folderType).also { onUdpFolderMutated?.invoke(parentId) } },
        )

    suspend fun renameFolder(folderId: String, parentId: String, newName: String, folderType: Int = -1): String =
        withFallback(
            aisCall = { it.renameFolder(folderId, newName) },
            udpCall = { udpDataSource.renameFolder(folderId, parentId, newName, folderType).also { onUdpFolderMutated?.invoke(folderId) } },
        )

    suspend fun deleteFolder(folderId: String): Boolean =
        withFallback(
            aisCall = { it.deleteFolder(folderId) },
            udpCall = { udpDataSource.deleteFolder(folderId) },
        )

    suspend fun purgeFolder(folderId: String): Boolean =
        withFallback(
            aisCall = { it.purgeFolder(folderId) },
            udpCall = { udpDataSource.purgeFolder(folderId).also { if (it) onUdpFolderMutated?.invoke(folderId) } },
        )

    suspend fun moveItem(itemId: String, targetFolderId: String, newName: String = ""): String =
        withFallback(
            aisCall = { it.moveItem(itemId, targetFolderId, newName) },
            udpCall = { udpDataSource.moveItem(itemId, targetFolderId, newName).also { onUdpFolderMutated?.invoke(targetFolderId) } },
        )

    suspend fun copyItem(itemId: String, targetFolderId: String, newName: String = ""): String =
        withFallback(
            aisCall = { it.copyItem(itemId, targetFolderId, newName) },
            udpCall = { udpDataSource.copyItem(itemId, targetFolderId, newName).also { onUdpFolderMutated?.invoke(targetFolderId) } },
        )

    suspend fun renameItem(itemId: String, currentFolderId: String, newName: String): String =
        withFallback(
            aisCall = { it.renameItem(itemId, newName) },
            udpCall = { udpDataSource.renameItem(itemId, currentFolderId, newName).also { onUdpFolderMutated?.invoke(currentFolderId) } },
        )

    suspend fun deleteItem(itemId: String, parentFolderId: String? = null): Boolean =
        withFallback(
            aisCall = { it.deleteItem(itemId) },
            udpCall = {
                udpDataSource.deleteItem(itemId).also { deleted ->
                    if (deleted && parentFolderId != null) onUdpFolderMutated?.invoke(parentFolderId)
                }
            },
        )

    suspend fun deleteItems(
        itemIds: List<String>,
        maxConcurrency: Int = 6,
        parentFolderId: String? = null,
    ): List<Boolean> {
        if (itemIds.isEmpty()) return emptyList()
        val concurrency = maxConcurrency.coerceAtLeast(1)
        return withFallback(
            aisCall = { ais ->
                coroutineScope {
                    val semaphore = Semaphore(concurrency)
                    itemIds.map { itemId ->
                        async {
                            semaphore.withPermit {
                                ais.deleteItem(itemId)
                            }
                        }
                    }.awaitAll()
                }
            },
            udpCall = {
                itemIds.map { itemId ->
                    udpDataSource.deleteItem(itemId).also { deleted ->
                        if (deleted && parentFolderId != null) onUdpFolderMutated?.invoke(parentFolderId)
                    }
                }
            },
        )
    }

    suspend fun deleteItemsWithVersions(
        itemIds: List<String>,
        maxConcurrency: Int = 6,
        parentFolderId: String? = null,
    ): AisMutationResult<List<Boolean>> {
        if (itemIds.isEmpty()) return AisMutationResult(emptyList())
        val concurrency = maxConcurrency.coerceAtLeast(1)
        return withFallback(
            aisCall = { ais ->
                val results = coroutineScope {
                    val semaphore = Semaphore(concurrency)
                    itemIds.map { itemId ->
                        async {
                            semaphore.withPermit {
                                ais.deleteItemWithVersions(itemId)
                            }
                        }
                    }.awaitAll()
                }
                val mergedVersions = LinkedHashMap<String, Int>()
                for (res in results) {
                    for ((catId, ver) in res.updatedCategoryVersions) {
                        val existing = mergedVersions[catId]
                        if (existing == null || ver > existing) {
                            mergedVersions[catId] = ver
                        }
                    }
                }
                AisMutationResult(results.map { it.value }, mergedVersions)
            },
            udpCall = {
                AisMutationResult(
                    itemIds.map { itemId ->
                        udpDataSource.deleteItem(itemId).also { deleted ->
                            if (deleted && parentFolderId != null) onUdpFolderMutated?.invoke(parentFolderId)
                        }
                    },
                )
            },
        )
    }

    suspend fun deleteItemWithVersions(itemId: String, parentFolderId: String? = null): AisMutationResult<Boolean> =
        withFallback(
            aisCall = { it.deleteItemWithVersions(itemId) },
            udpCall = {
                val deleted = udpDataSource.deleteItem(itemId)
                if (deleted && parentFolderId != null) onUdpFolderMutated?.invoke(parentFolderId)
                AisMutationResult(deleted)
            },
        )

    suspend fun createLink(
        folderId: String,
        targetId: String,
        assetType: Int = 24,
        invType: Int = 18,
        name: String,
        description: String = "",
    ): String? =
        withFallback(
            aisCall = { it.createLink(folderId, targetId, assetType, invType, name, description) },
            udpCall = {
                udpDataSource.linkItem(folderId, targetId, assetType, invType, name, description)
                    .also { onUdpFolderMutated?.invoke(folderId) }
            },
        )

    suspend fun createLinks(folderId: String, links: List<AisLinkRequest>): List<String?> {
        if (links.isEmpty()) return emptyList()
        return withFallback(
            aisCall = { it.createLinks(folderId, links) },
            udpCall = {
                links.map { req ->
                    udpDataSource.linkItem(
                        folderId = folderId,
                        targetId = req.targetId,
                        assetType = req.assetType,
                        invType = req.invType,
                        name = req.name,
                        description = req.description,
                    ).also { onUdpFolderMutated?.invoke(folderId) }
                }
            },
        )
    }

    suspend fun createLinksWithVersions(
        folderId: String,
        links: List<AisLinkRequest>,
    ): AisMutationResult<List<String?>> {
        if (links.isEmpty()) return AisMutationResult(emptyList())
        return withFallback(
            aisCall = { it.createLinksWithVersions(folderId, links) },
            udpCall = {
                AisMutationResult(
                    links.map { req ->
                        udpDataSource.linkItem(
                            folderId = folderId,
                            targetId = req.targetId,
                            assetType = req.assetType,
                            invType = req.invType,
                            name = req.name,
                            description = req.description,
                        ).also { onUdpFolderMutated?.invoke(folderId) }
                    },
                )
            },
        )
    }

    suspend fun createLinkWithVersions(
        folderId: String,
        targetId: String,
        assetType: Int = 24,
        invType: Int = 18,
        name: String,
        description: String = "",
    ): AisMutationResult<String?> =
        withFallback(
            aisCall = {
                val res = it.createLinkWithVersions(folderId, targetId, assetType, invType, name, description)
                AisMutationResult(res.value, res.updatedCategoryVersions)
            },
            udpCall = {
                val created = udpDataSource.linkItem(folderId, targetId, assetType, invType, name, description)
                onUdpFolderMutated?.invoke(folderId)
                AisMutationResult(created)
            },
        )

    private suspend inline fun <T> withFallback(
        aisCall: (AisOperations) -> T,
        udpCall: () -> T,
    ): T {
        val ais = aisClient ?: return udpCall()
        return try {
            aisCall(ais)
        } catch (e: AisCapabilityUnavailableException) {
            udpCall()
        } catch (e: AisHttpException) {
            if (e.statusCode in UDP_FALLBACK_STATUS_CODES) {
                udpCall()
            } else {
                throw e
            }
        }
    }

    companion object {
        private val UDP_FALLBACK_STATUS_CODES = setOf(400, 405, 415, 501)
    }
}
