package app.linkpoint.core.inventory

import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryItemPropertiesUpdate
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.IOException
import java.util.UUID

class InventoryRepository(
    private val aisClient: AisOperations?,
    private val udpDataSource: UdpInventoryDataSource,
    private val onUdpFolderMutated: ((folderId: String) -> Unit)? = null,
) {
    val isAisDisabled: Boolean
        get() = aisClient == null

    fun resetAisFallback() {
        // Fallback is scoped per request; retained as a no-op for binary compatibility.
    }

    suspend fun copyCategory(
        folderId: String,
        targetFolderId: String,
    ): String = withFallback(
        aisCall = { it.copyCategory(folderId, targetFolderId) },
        udpCall = { udpDataSource.copyFolder(folderId, targetFolderId).also { onUdpFolderMutated?.invoke(targetFolderId) } },
    )

    suspend fun moveCategory(
        folderId: String,
        targetFolderId: String,
    ): String = withFallback(
        aisCall = { it.moveCategory(folderId, targetFolderId) },
        udpCall = { udpDataSource.moveFolder(folderId, targetFolderId).also { onUdpFolderMutated?.invoke(targetFolderId) } },
    )

    suspend fun createFolder(
        parentId: String,
        name: String,
        folderType: Int = -1,
        preferredFolderId: UUID? = null,
    ): String = withFallback(
        aisCall = { it.createFolder(parentId, name, folderType) },
        udpCall = { udpDataSource.createFolder(parentId, name, folderType, preferredFolderId).also { onUdpFolderMutated?.invoke(parentId) } },
    )

    suspend fun renameFolder(
        folderId: String,
        parentId: String,
        newName: String,
        folderType: Int = -1,
    ): String = withFallback(
        aisCall = { it.renameFolder(folderId, newName) },
        udpCall = { udpDataSource.renameFolder(folderId, parentId, newName, folderType).also { onUdpFolderMutated?.invoke(folderId) } },
    )

    suspend fun deleteFolder(folderId: String): Boolean = withFallback(
        aisCall = { it.deleteFolder(folderId) },
        udpCall = { udpDataSource.deleteFolder(folderId) },
    )

    suspend fun purgeFolder(folderId: String): Boolean = withFallback(
        aisCall = { it.purgeFolder(folderId) },
        udpCall = { udpDataSource.purgeFolder(folderId).also { if (it) onUdpFolderMutated?.invoke(folderId) } },
    )

    suspend fun moveItem(
        itemId: String,
        targetFolderId: String,
        newName: String = "",
    ): String = withFallback(
        aisCall = { it.moveItem(itemId, targetFolderId, newName) },
        udpCall = { udpDataSource.moveItem(itemId, targetFolderId, newName).also { onUdpFolderMutated?.invoke(targetFolderId) } },
    )

    suspend fun copyItem(
        itemId: String,
        targetFolderId: String,
        newName: String = "",
    ): String? = udpDataSource.copyItem(itemId, targetFolderId, newName).also {
        onUdpFolderMutated?.invoke(targetFolderId)
    }

    suspend fun renameItem(
        itemId: String,
        currentFolderId: String,
        newName: String,
    ): String = withFallback(
        aisCall = { it.renameItem(itemId, newName) },
        udpCall = { udpDataSource.renameItem(itemId, currentFolderId, newName).also { onUdpFolderMutated?.invoke(currentFolderId) } },
    )

    suspend fun updateItemProperties(
        updatedItem: InventoryItem,
        update: InventoryItemPropertiesUpdate,
    ): String = withFallback(
        aisCall = { it.updateItemProperties(updatedItem.id.toString(), update) },
        udpCall = {
            udpDataSource.updateItemProperties(updatedItem).also {
                onUdpFolderMutated?.invoke(updatedItem.parentId.toString())
            }
        },
    )

    suspend fun deleteItem(itemId: String, parentFolderId: String? = null): Boolean = deleteItemWithVersions(itemId, parentFolderId).value

    suspend fun deleteItems(
        itemIds: List<String>,
        maxConcurrency: Int = 6,
        parentFolderId: String? = null,
    ): List<Boolean> = deleteItemsBatch(
        itemIds = itemIds,
        maxConcurrency = maxConcurrency,
        parentFolderId = parentFolderId,
    ) { ais, itemId ->
        AisMutationResult(value = ais.deleteItem(itemId), categoryVersions = emptyMap(), usedAis = true)
    }.value

    suspend fun deleteItemsWithVersions(
        itemIds: List<String>,
        maxConcurrency: Int = 6,
        parentFolderId: String? = null,
    ): AisMutationResult<List<Boolean>> = deleteItemsBatch(
        itemIds = itemIds,
        maxConcurrency = maxConcurrency,
        parentFolderId = parentFolderId,
    ) { ais, itemId ->
        ais.deleteItemWithVersions(itemId)
    }

    private suspend fun deleteItemsBatch(
        itemIds: List<String>,
        maxConcurrency: Int,
        parentFolderId: String?,
        aisDelete: suspend (AisOperations, String) -> AisMutationResult<Boolean>,
    ): AisMutationResult<List<Boolean>> {
        if (itemIds.isEmpty()) return AisMutationResult(emptyList())
        val ais = aisClient
        if (ais == null) {
            return AisMutationResult(
                value = itemIds.map { itemId ->
                    udpDataSource.deleteItem(itemId).also { deleted ->
                        if (deleted && parentFolderId != null) onUdpFolderMutated?.invoke(parentFolderId)
                    }
                },
                categoryVersions = emptyMap(),
                usedAis = false,
            )
        }
        val concurrency = maxConcurrency.coerceAtLeast(1)
        val outcomes = coroutineScope {
            val semaphore = Semaphore(concurrency)
            itemIds.map { itemId ->
                async {
                    semaphore.withPermit {
                        try {
                            BatchDeleteOutcome.Succeeded(aisDelete(ais, itemId))
                        } catch (_: AisCapabilityUnavailableException) {
                            BatchDeleteOutcome.FallbackToUdp
                        } catch (e: AisHttpException) {
                            if (shouldFallbackToUdp(e.statusCode)) {
                                BatchDeleteOutcome.FallbackToUdp
                            } else {
                                throw e
                            }
                        } catch (_: IOException) {
                            BatchDeleteOutcome.FallbackToUdp
                        }
                    }
                }
            }.awaitAll()
        }
        val mergedVersions = LinkedHashMap<String, Int>()
        val results = ArrayList<Boolean>(itemIds.size)
        var anySucceededOverAis = false
        for (i in itemIds.indices) {
            when (val outcome = outcomes[i]) {
                is BatchDeleteOutcome.Succeeded -> {
                    if (outcome.result.usedAis) {
                        anySucceededOverAis = true
                    }
                    results += outcome.result.value
                    for ((catId, ver) in outcome.result.updatedCategoryVersions) {
                        val existing = mergedVersions[catId]
                        if (existing == null || ver > existing) {
                            mergedVersions[catId] = ver
                        }
                    }
                }

                BatchDeleteOutcome.FallbackToUdp -> {
                    val deleted = udpDataSource.deleteItem(itemIds[i])
                    if (deleted && parentFolderId != null) {
                        onUdpFolderMutated?.invoke(parentFolderId)
                    }
                    results += deleted
                }
            }
        }
        return AisMutationResult(
            value = results,
            categoryVersions = mergedVersions,
            usedAis = anySucceededOverAis,
        )
    }

    suspend fun deleteItemWithVersions(itemId: String, parentFolderId: String? = null): AisMutationResult<Boolean> = withFallback(
        aisCall = { it.deleteItemWithVersions(itemId) },
        udpCall = {
            val deleted = udpDataSource.deleteItem(itemId)
            if (deleted && parentFolderId != null) onUdpFolderMutated?.invoke(parentFolderId)
            AisMutationResult(value = deleted, categoryVersions = emptyMap(), usedAis = false)
        },
    )

    suspend fun createLink(
        folderId: String,
        targetId: String,
        assetType: Int = 24,
        invType: Int = 18,
        name: String,
        description: String = "",
    ): String? = createLinkWithVersions(folderId, targetId, assetType, invType, name, description).value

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
                    value = links.map { req ->
                        udpDataSource.linkItem(
                            folderId = folderId,
                            targetId = req.targetId,
                            assetType = req.assetType,
                            invType = req.invType,
                            name = req.name,
                            description = req.description,
                        ).also { onUdpFolderMutated?.invoke(folderId) }
                    },
                    categoryVersions = emptyMap(),
                    usedAis = false,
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
    ): AisMutationResult<String?> = withFallback(
        aisCall = {
            val res = it.createLinkWithVersions(folderId, targetId, assetType, invType, name, description)
            AisMutationResult(value = res.value, categoryVersions = res.categoryVersions, usedAis = res.usedAis)
        },
        udpCall = {
            val created = udpDataSource.linkItem(folderId, targetId, assetType, invType, name, description)
            onUdpFolderMutated?.invoke(folderId)
            AisMutationResult(
                value = created,
                categoryVersions = emptyMap(),
                usedAis = false,
            )
        },
    )

    private sealed interface BatchDeleteOutcome {
        data class Succeeded(val result: AisMutationResult<Boolean>) : BatchDeleteOutcome
        data object FallbackToUdp : BatchDeleteOutcome
    }

    private fun shouldFallbackToUdp(statusCode: Int): Boolean = statusCode == 400 ||
        statusCode == 404 ||
        statusCode == 405 ||
        statusCode == 410 ||
        statusCode == 415 ||
        statusCode == 501 ||
        statusCode in 500..599

    private suspend inline fun <T> withFallback(
        aisCall: (AisOperations) -> T,
        udpCall: () -> T,
    ): T {
        val ais = aisClient ?: return udpCall()
        return try {
            aisCall(ais)
        } catch (_: AisCapabilityUnavailableException) {
            udpCall()
        } catch (e: AisHttpException) {
            if (shouldFallbackToUdp(e.statusCode)) {
                udpCall()
            } else {
                throw e
            }
        } catch (_: IOException) {
            udpCall()
        }
    }
}
