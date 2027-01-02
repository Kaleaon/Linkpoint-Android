package app.linkpoint.core.inventory

import app.linkpoint.core.FakeSim
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.awaitState
import app.linkpoint.core.createTestViewerSession
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class InventoryRenameFolderSessionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-00000000000e")
    private val currentOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000046")
    private val userFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000aa")
    private val childFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000bb")

    private fun skeletonFolders() = listOf(
        InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
        InventoryFolder(trashId, rootId, "Trash", 14, 1),
        InventoryFolder(currentOutfitId, rootId, "Current Outfit", 46, 1),
        InventoryFolder(userFolderId, rootId, "Projects", -1, 1),
        InventoryFolder(childFolderId, userFolderId, "Drafts", -1, 1),
    )

    private fun buildLogin(sim: FakeSim, seedUrl: String) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 99,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = seedUrl,
        firstName = "Test",
        lastName = "Resident",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = skeletonFolders(),
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun buildUdpOnlyHttp(): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = request("GET", url, null, null, headers, timeoutMs)

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs)

        override suspend fun request(
            method: String,
            url: String,
            body: ByteArray?,
            contentType: String?,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = when (url) {
            "https://sim.test/seed" -> {
                val caps = mapOf(
                    "FetchInventoryDescendents2" to "https://sim.test/inv",
                    "ViewerAsset" to "https://sim.test/asset",
                )
                HttpResponse(200, Llsd.toXml(caps).toByteArray())
            }

            else -> HttpResponse(404, ByteArray(0))
        }
    }

    @Test
    fun udpFolderRenameIncrementsParentVersionLeavesRenamedVersionUnchangedAndKeepsCofFresh(): Unit = runBlocking {
        FakeSim().use { sim ->
            val scope = liveIoTestScope()
            try {
                val session = createTestViewerSession(buildUdpOnlyHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                try {
                    session.connect(buildLogin(sim, "https://sim.test/seed"))
                    val _ = session.capabilities.awaitState(what = "FetchInventoryDescendents2 cap") {
                        it.containsKey("FetchInventoryDescendents2")
                    }
                    assertNull(session.capabilities.value["InventoryAPIv3"])

                    val parentVersionBefore = session.inventory.value.folders.getValue(userFolderId).version
                    val childVersionBefore = session.inventory.value.folders.getValue(childFolderId).version
                    assertFalse("COF must start fresh", session.appearanceBakeCoordinator.isCofVersionStale)

                    session.renameInventoryFolderAsync(childFolderId, "Published Drafts")

                    val _ = sim.awaitPacket(Msg.UpdateInventoryFolder)
                    assertEquals("Published Drafts", session.inventory.value.folders[childFolderId]?.name)
                    assertEquals(
                        "Parent folder version must increment by 1 on UDP folder rename",
                        parentVersionBefore + 1,
                        session.inventory.value.folders[userFolderId]?.version,
                    )
                    assertEquals(
                        "Renamed folder version must remain unchanged on UDP folder rename",
                        childVersionBefore,
                        session.inventory.value.folders[childFolderId]?.version,
                    )
                    assertFalse(
                        "UDP folder rename must not mark COF stale",
                        session.appearanceBakeCoordinator.isCofVersionStale,
                    )
                } finally {
                    session.logout()
                }
            } finally {
                scope.cancel()
            }
        }
    }
}
