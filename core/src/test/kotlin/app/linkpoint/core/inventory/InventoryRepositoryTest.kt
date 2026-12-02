package app.linkpoint.core.inventory

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class InventoryRepositoryTest {

    private lateinit var udpDataSource: UdpInventoryDataSource

    @Before
    fun setUp() {
        udpDataSource = UdpInventoryDataSource()
    }

    @Test
    fun testPrimaryAisPathUsedWhenAvailable() = runBlocking {
        val mockAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = "ais-copied-$folderId"
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = "ais-moved-$folderId"
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = "ais-created-$name"
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = "ais-posted"
        }

        val repository = InventoryRepository(mockAis, udpDataSource)

        val copyResult = repository.copyCategory("folder-1", "folder-2")
        assertEquals("ais-copied-folder-1", copyResult)

        val moveResult = repository.moveCategory("folder-1", "folder-2")
        assertEquals("ais-moved-folder-1", moveResult)

        val createResult = repository.createFolder("folder-1", "Subfolder", 0)
        assertEquals("ais-created-Subfolder", createResult)

        assertTrue(repository.deleteFolder("folder-1"))
        assertTrue(repository.deleteItem("item-1"))

        assertTrue(udpDataSource.operationLog.isEmpty())
    }

    @Test
    fun testFallbackToUdpWhenAisClientIsNull() = runBlocking {
        val repository = InventoryRepository(null, udpDataSource)

        val copyResult = repository.copyCategory("folder-1", "folder-2")
        assertEquals("udp-copy-folder-1", copyResult)

        val moveResult = repository.moveCategory("folder-1", "folder-2")
        assertEquals("folder-1", moveResult)

        val createResult = repository.createFolder("folder-1", "NewDir", -1)
        assertEquals("udp-folder-NewDir-folder-1", createResult)

        assertTrue(repository.deleteFolder("folder-1"))
        assertTrue(repository.deleteItem("item-1"))

        assertEquals(5, udpDataSource.operationLog.size)
        assertTrue(udpDataSource.operationLog[0].contains("MoveInventoryFolder"))
    }

    @Test
    fun testFallbackToUdpWhenAisCapabilityUnavailableExceptionOccurs() = runBlocking {
        val mockAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String {
                throw AisCapabilityUnavailableException(405, "Method Not Allowed")
            }
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String {
                throw AisCapabilityUnavailableException(501, "Not Implemented")
            }
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String {
                throw AisCapabilityUnavailableException(405, "Method Not Allowed")
            }
            override suspend fun deleteFolder(folderId: String): Boolean {
                throw AisCapabilityUnavailableException(405, "Method Not Allowed")
            }
            override suspend fun deleteItem(itemId: String): Boolean {
                throw AisCapabilityUnavailableException(405, "Method Not Allowed")
            }
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = "ais-posted"
        }

        val repository = InventoryRepository(mockAis, udpDataSource)

        val copyResult = repository.copyCategory("folder-1", "folder-2")
        assertEquals("udp-copy-folder-1", copyResult)

        val moveResult = repository.moveCategory("folder-1", "folder-2")
        assertEquals("folder-1", moveResult)

        val createResult = repository.createFolder("folder-1", "NewDir", -1)
        assertEquals("udp-folder-NewDir-folder-1", createResult)

        assertTrue(repository.deleteFolder("folder-1"))
        assertTrue(repository.deleteItem("item-1"))

        assertEquals(5, udpDataSource.operationLog.size)
        assertTrue(udpDataSource.operationLog[0].contains("MoveInventoryFolder"))
        assertTrue(udpDataSource.operationLog[1].contains("MoveInventoryFolder"))
        assertTrue(udpDataSource.operationLog[2].contains("CreateInventoryFolder"))
        assertTrue(udpDataSource.operationLog[3].contains("RemoveInventoryFolder"))
        assertTrue(udpDataSource.operationLog[4].contains("RemoveInventoryItem"))
    }

    @Test
    fun testRenameMoveItemAndPurgeFallbackAndPacketSender() = runBlocking {
        val sentPackets = mutableListOf<String>()
        val sender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: java.util.UUID, parentId: java.util.UUID, name: String, folderType: Int) {
                sentPackets += "createFolder:$folderId:$parentId:$name:$folderType"
            }
            override fun updateFolder(folderId: java.util.UUID, parentId: java.util.UUID, name: String, folderType: Int) {
                sentPackets += "updateFolder:$folderId:$parentId:$name:$folderType"
            }
            override fun moveFolder(folderId: java.util.UUID, targetFolderId: java.util.UUID) {
                sentPackets += "moveFolder:$folderId:$targetFolderId"
            }
            override fun removeFolder(folderId: java.util.UUID) {
                sentPackets += "removeFolder:$folderId"
            }
            override fun purgeFolder(folderId: java.util.UUID) {
                sentPackets += "purgeFolder:$folderId"
            }
            override fun moveItem(itemId: java.util.UUID, targetFolderId: java.util.UUID, newName: String) {
                sentPackets += "moveItem:$itemId:$targetFolderId:$newName"
            }
            override fun removeItem(itemId: java.util.UUID) {
                sentPackets += "removeItem:$itemId"
            }
        }
        val fixedNewId = java.util.UUID.fromString("00000000-0000-4000-8000-000000000099")
        val parentUuid = "00000000-0000-4000-8000-000000000001"
        val folderUuid = "00000000-0000-4000-8000-000000000002"
        val trashUuid = "00000000-0000-4000-8000-00000000000e"
        val itemUuid = "10000000-0000-4000-8000-000000000001"

        val liveUdp = UdpInventoryDataSource(packetSender = sender, folderIdGenerator = { fixedNewId })
        // Default AisOperations throws 501 for renameFolder/renameItem/moveItem/purgeFolder, testing automatic fallback!
        val partialAis = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String {
                throw AisHttpException(405, "Method Not Allowed")
            }
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
        }

        val repository = InventoryRepository(partialAis, liveUdp)
        assertEquals(fixedNewId.toString(), repository.createFolder(parentUuid, "Landmarks 2", -1))
        assertEquals(folderUuid, repository.renameFolder(folderUuid, parentUuid, "Renamed Dir", -1))
        assertEquals(itemUuid, repository.renameItem(itemUuid, folderUuid, "Renamed Note"))
        assertEquals(itemUuid, repository.moveItem(itemUuid, trashUuid))
        assertTrue(repository.purgeFolder(trashUuid))

        assertEquals(
            listOf(
                "createFolder:$fixedNewId:$parentUuid:Landmarks 2:-1",
                "updateFolder:$folderUuid:$parentUuid:Renamed Dir:-1",
                "moveItem:$itemUuid:$folderUuid:Renamed Note",
                "moveItem:$itemUuid:$trashUuid:",
                "purgeFolder:$trashUuid",
            ),
            sentPackets,
        )
    }
}
