package app.linkpoint.core.inventory

import app.linkpoint.core.TestTimeoutRule
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class InventoryRepositoryRenameFolderTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var udpDataSource: UdpInventoryDataSource

    @Before
    fun setUp() {
        udpDataSource = UdpInventoryDataSource()
    }

    @Test
    fun renameFolderOverDirectUdpNotifiesParentIdOnly() = runBlocking {
        val folderId = UUID.randomUUID().toString()
        val parentId = UUID.randomUUID().toString()
        val mutatedFolders = mutableListOf<String>()
        val repo = InventoryRepository(
            aisClient = null,
            udpDataSource = udpDataSource,
            onUdpFolderMutated = { mutatedFolders += it },
        )

        val result = repo.renameFolder(folderId, parentId, "Renamed Direct", -1)

        assertEquals(folderId, result)
        assertEquals(listOf(parentId), mutatedFolders)
    }

    @Test
    fun renameFolderAisFallbackToUdpNotifiesParentIdOnly() = runBlocking {
        val folderId = UUID.randomUUID().toString()
        val parentId = UUID.randomUUID().toString()
        val mutatedFolders = mutableListOf<String>()
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
            override suspend fun renameFolder(folderId: String, newName: String): String = throw AisCapabilityUnavailableException(501, "Not Implemented")
        }
        val repo = InventoryRepository(
            aisClient = ais,
            udpDataSource = udpDataSource,
            onUdpFolderMutated = { mutatedFolders += it },
        )

        val result = repo.renameFolder(folderId, parentId, "Renamed Fallback", -1)

        assertEquals(folderId, result)
        assertEquals(listOf(parentId), mutatedFolders)
    }

    @Test
    fun renameFolderAisSuccessDoesNotNotifyUdpFolderMutated() = runBlocking {
        val folderId = UUID.randomUUID().toString()
        val parentId = UUID.randomUUID().toString()
        val mutatedFolders = mutableListOf<String>()
        val ais = object : AisOperations {
            override suspend fun copyCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun moveCategory(folderId: String, targetFolderId: String): String = folderId
            override suspend fun createFolder(parentId: String, name: String, folderType: Int): String = parentId
            override suspend fun deleteFolder(folderId: String): Boolean = true
            override suspend fun deleteItem(itemId: String): Boolean = true
            override suspend fun postInventory(folderId: String, jsonPayload: String): String = folderId
            override suspend fun renameFolder(folderId: String, newName: String): String = folderId
        }
        val repo = InventoryRepository(
            aisClient = ais,
            udpDataSource = udpDataSource,
            onUdpFolderMutated = { mutatedFolders += it },
        )

        val result = repo.renameFolder(folderId, parentId, "Renamed AIS", -1)

        assertEquals(folderId, result)
        assertTrue("AIS renameFolder must not invoke onUdpFolderMutated", mutatedFolders.isEmpty())
        assertTrue("AIS renameFolder must not fall back to UDP", udpDataSource.operationLog.isEmpty())
    }

    @Test
    fun renameFolderUdpFailureDoesNotNotifyUdpFolderMutated() = runBlocking {
        val folderId = UUID.randomUUID().toString()
        val parentId = UUID.randomUUID().toString()
        val mutatedFolders = mutableListOf<String>()
        val failingSender = object : UdpInventoryPacketSender {
            override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) = Unit
            override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int): Unit = throw IllegalStateException("UDP send failed")
            override fun moveFolder(folderId: UUID, targetFolderId: UUID) = Unit
            override fun removeFolder(folderId: UUID) = Unit
            override fun purgeFolder(folderId: UUID) = Unit
            override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) = Unit
            override fun removeItem(itemId: UUID) = Unit
        }
        val repo = InventoryRepository(
            aisClient = null,
            udpDataSource = UdpInventoryDataSource(packetSender = failingSender),
            onUdpFolderMutated = { mutatedFolders += it },
        )

        try {
            val _ = repo.renameFolder(folderId, parentId, "Will Fail", -1)
            fail("Expected UDP renameFolder failure to propagate")
        } catch (e: IllegalStateException) {
            assertEquals("UDP send failed", e.message)
        }
        assertTrue("Failed UDP renameFolder must not invoke onUdpFolderMutated", mutatedFolders.isEmpty())
    }

    @Test
    fun renameFolderSkipsUdpFolderMutatedForBlankOrZeroUuidParent() = runBlocking {
        val folderId = UUID.randomUUID().toString()
        val mutatedFolders = mutableListOf<String>()
        val repo = InventoryRepository(
            aisClient = null,
            udpDataSource = udpDataSource,
            onUdpFolderMutated = { mutatedFolders += it },
        )

        for (invalidParentId in listOf("", "   ", UUID(0L, 0L).toString(), " ${UUID(0L, 0L)} ")) {
            val result = repo.renameFolder(folderId, invalidParentId, "Renamed", -1)
            assertEquals(folderId, result)
        }

        assertTrue("Blank or zero-UUID parentId must not invoke onUdpFolderMutated", mutatedFolders.isEmpty())
    }
}
