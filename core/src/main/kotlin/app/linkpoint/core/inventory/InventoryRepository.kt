package app.linkpoint.core.inventory

import java.io.IOException
import java.util.UUID

class InventoryRepository(
    private val aisClient: AisOperations?,
    private val udpDataSource: UdpInventoryDataSource
) {
    @Volatile
    private var aisDisabled: Boolean = false

    val isAisDisabled: Boolean
        get() = aisDisabled

    fun resetAisFallback() {
        aisDisabled = false
    }

    suspend fun copyCategory(folderId: String, targetFolderId: String): String =
        withFallback(
            aisCall = { it.copyCategory(folderId, targetFolderId) },
            udpCall = { udpDataSource.copyFolder(folderId, targetFolderId) },
        )

    suspend fun moveCategory(folderId: String, targetFolderId: String): String =
        withFallback(
            aisCall = { it.moveCategory(folderId, targetFolderId) },
            udpCall = { udpDataSource.moveFolder(folderId, targetFolderId) },
        )

    suspend fun createFolder(
        parentId: String,
        name: String,
        folderType: Int = -1,
        preferredFolderId: UUID? = null,
    ): String =
        withFallback(
            aisCall = { it.createFolder(parentId, name, folderType) },
            udpCall = { udpDataSource.createFolder(parentId, name, folderType, preferredFolderId) },
        )

    suspend fun renameFolder(folderId: String, parentId: String, newName: String, folderType: Int = -1): String =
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

    suspend fun moveItem(itemId: String, targetFolderId: String, newName: String = ""): String =
        withFallback(
            aisCall = { it.moveItem(itemId, targetFolderId, newName) },
            udpCall = { udpDataSource.moveItem(itemId, targetFolderId, newName) },
        )

    suspend fun copyItem(itemId: String, targetFolderId: String, newName: String = ""): String =
        withFallback(
            aisCall = { it.copyItem(itemId, targetFolderId, newName) },
            udpCall = { udpDataSource.copyItem(itemId, targetFolderId, newName) },
        )

    suspend fun renameItem(itemId: String, currentFolderId: String, newName: String): String =
        withFallback(
            aisCall = { it.renameItem(itemId, newName) },
            udpCall = { udpDataSource.renameItem(itemId, currentFolderId, newName) },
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

    private fun shouldFallbackToUdp(statusCode: Int): Boolean =
        statusCode == 400 ||
            statusCode == 404 ||
            statusCode == 405 ||
            statusCode == 415 ||
            statusCode == 501 ||
            statusCode in 500..599

    private suspend inline fun <T> withFallback(
        aisCall: (AisOperations) -> T,
        udpCall: () -> T,
    ): T {
        val ais = aisClient?.takeUnless { aisDisabled } ?: return udpCall()
        return try {
            aisCall(ais)
        } catch (_: AisCapabilityUnavailableException) {
            aisDisabled = true
            udpCall()
        } catch (e: AisHttpException) {
            if (shouldFallbackToUdp(e.statusCode)) {
                aisDisabled = true
                udpCall()
            } else {
                throw e
            }
        } catch (_: IOException) {
            aisDisabled = true
            udpCall()
        }
    }
}
