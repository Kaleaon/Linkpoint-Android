package app.linkpoint.core.inventory

import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryItemPropertiesUpdate

class InventoryRepository(
    private val aisClient: AisOperations?,
    private val udpDataSource: UdpInventoryDataSource,
) {
    suspend fun copyCategory(
        folderId: String,
        targetFolderId: String,
    ): String =
        withFallback(
            aisCall = { it.copyCategory(folderId, targetFolderId) },
            udpCall = { udpDataSource.copyFolder(folderId, targetFolderId) },
        )

    suspend fun moveCategory(
        folderId: String,
        targetFolderId: String,
    ): String =
        withFallback(
            aisCall = { it.moveCategory(folderId, targetFolderId) },
            udpCall = { udpDataSource.moveFolder(folderId, targetFolderId) },
        )

    suspend fun createFolder(
        parentId: String,
        name: String,
        folderType: Int = -1,
    ): String =
        withFallback(
            aisCall = { it.createFolder(parentId, name, folderType) },
            udpCall = { udpDataSource.createFolder(parentId, name, folderType) },
        )

    suspend fun renameFolder(
        folderId: String,
        parentId: String,
        newName: String,
        folderType: Int = -1,
    ): String =
        withFallback(
            aisCall = { it.renameFolder(folderId, newName) },
            udpCall = { udpDataSource.renameFolder(folderId, parentId, newName, folderType) },
        )

    suspend fun deleteFolder(folderId: String): Boolean =
        withFallback(
            aisCall = { it.deleteFolder(folderId) },
            udpCall = { udpDataSource.deleteFolder(folderId) },
        )

    suspend fun purgeFolder(folderId: String): Boolean =
        withFallback(
            aisCall = { it.purgeFolder(folderId) },
            udpCall = { udpDataSource.purgeFolder(folderId) },
        )

    suspend fun moveItem(
        itemId: String,
        targetFolderId: String,
        newName: String = "",
    ): String =
        withFallback(
            aisCall = { it.moveItem(itemId, targetFolderId, newName) },
            udpCall = { udpDataSource.moveItem(itemId, targetFolderId, newName) },
        )

    suspend fun copyItem(
        itemId: String,
        targetFolderId: String,
        newName: String = "",
    ): String =
        withFallback(
            aisCall = { it.copyItem(itemId, targetFolderId, newName) },
            udpCall = { udpDataSource.copyItem(itemId, targetFolderId, newName) },
        )

    suspend fun renameItem(
        itemId: String,
        currentFolderId: String,
        newName: String,
    ): String =
        withFallback(
            aisCall = { it.renameItem(itemId, newName) },
            udpCall = { udpDataSource.renameItem(itemId, currentFolderId, newName) },
        )

    suspend fun updateItemProperties(
        updatedItem: InventoryItem,
        update: InventoryItemPropertiesUpdate,
    ): String =
        withFallback(
            aisCall = { it.updateItemProperties(updatedItem.id.toString(), update) },
            udpCall = { udpDataSource.updateItemProperties(updatedItem) },
        )

    suspend fun deleteItem(itemId: String): Boolean =
        withFallback(
            aisCall = { it.deleteItem(itemId) },
            udpCall = { udpDataSource.deleteItem(itemId) },
        )

    suspend fun deleteItemWithVersions(itemId: String): AisMutationResult<Boolean> =
        withFallback(
            aisCall = { it.deleteItemWithVersions(itemId) },
            udpCall = { AisMutationResult(udpDataSource.deleteItem(itemId)) },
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
            udpCall = { udpDataSource.linkItem(folderId, targetId, assetType, invType, name, description) },
        )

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
            udpCall = { AisMutationResult(udpDataSource.linkItem(folderId, targetId, assetType, invType, name, description)) },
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
            if (e.statusCode == 405 || e.statusCode == 501) {
                udpCall()
            } else {
                throw e
            }
        }
    }
}
