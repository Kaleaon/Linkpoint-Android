package app.linkpoint.core.inventory

import app.linkpoint.core.FakeSim
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.awaitState
import app.linkpoint.core.createTestViewerSession
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.updateInventoryState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class SessionPinnedFoldersTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000101")
    private val texturesId = UUID.fromString("00000000-0000-4000-8000-000000000102")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-00000000010e")
    private val customSourceId = UUID.fromString("00000000-0000-4000-8000-000000000110")
    private val customDestId = UUID.fromString("00000000-0000-4000-8000-000000000111")
    private val asyncCreatedId = UUID.fromString("00000000-0000-4000-8000-000000000120")
    private val fireAndForgetCreatedId = UUID.fromString("00000000-0000-4000-8000-000000000121")
    private val customItemId = UUID.fromString("10000000-0000-4000-8000-000000000110")
    private val systemItemId = UUID.fromString("10000000-0000-4000-8000-000000000111")

    private fun sampleFolders(): List<InventoryFolder> = listOf(
        InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
        InventoryFolder(texturesId, rootId, "Textures", 0, 1),
        InventoryFolder(trashId, rootId, "Trash", 14, 1),
        InventoryFolder(customSourceId, rootId, "Custom Source", -1, 1),
        InventoryFolder(customDestId, rootId, "Custom Dest", -1, 1),
    )

    @Test
    fun viewerSession_pinsCreatedAndEmptiedCustomFolders_preservesAcrossRefresh_andClearsOnLogout(): Unit = runBlocking {
        FakeSim().use { sim ->
            val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val createCounter = AtomicInteger(0)
            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

                override suspend fun request(
                    method: String,
                    url: String,
                    body: ByteArray?,
                    contentType: String?,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when {
                    url == "https://sim.test/seed" -> {
                        val caps = mapOf("InventoryAPIv3" to "https://sim.test/ais")
                        HttpResponse(200, Llsd.toXml(caps).toByteArray(Charsets.UTF_8))
                    }

                    url.startsWith("https://sim.test/ais") && method == "POST" -> {
                        val createdId = if (createCounter.getAndIncrement() == 0) asyncCreatedId else fireAndForgetCreatedId
                        val respXml = Llsd.toXml(
                            mapOf(
                                "category_id" to rootId,
                                "_embedded" to mapOf(
                                    "categories" to mapOf(
                                        createdId.toString() to mapOf(
                                            "category_id" to createdId,
                                            "name" to "Created Folder",
                                        ),
                                    ),
                                ),
                            ),
                        )
                        HttpResponse(201, respXml.toByteArray(Charsets.UTF_8))
                    }

                    else -> HttpResponse(200, Llsd.toXml(mapOf("status" to "ok")).toByteArray(Charsets.UTF_8))
                }
            }

            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                val login = LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = UUID.randomUUID().toString(),
                    secureSessionId = "",
                    circuitCode = 101,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = "https://sim.test/seed",
                    firstName = "Test",
                    lastName = "Resident",
                    regionX = 256000,
                    regionY = 256256,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = rootId.toString(),
                    inventorySkeleton = sampleFolders(),
                    mfaHash = null,
                    raw = emptyMap(),
                )
                session.connect(login)
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it.containsKey("InventoryAPIv3") }

                val customItem = InventoryItem(
                    id = customItemId,
                    parentId = customSourceId,
                    name = "Solo Note",
                    assetType = 7,
                    invType = 7,
                    description = "",
                    assetId = UUID.randomUUID(),
                    creatorId = sim.agent,
                    ownerId = sim.agent,
                    creationDate = 1_000,
                )
                val systemItem = customItem.copy(
                    id = systemItemId,
                    parentId = texturesId,
                    name = "Solo Texture",
                    assetType = 0,
                    invType = 0,
                )
                session.updateInventoryState { st, index ->
                    index[customItemId] = customSourceId
                    index[systemItemId] = texturesId
                    st.copy(
                        items = mapOf(
                            customSourceId to listOf(customItem),
                            texturesId to listOf(systemItem),
                        ),
                        loaded = setOf(rootId, texturesId, customSourceId, customDestId),
                    )
                }
                assertTrue(session.inventory.value.sessionPinnedFolderIds.isEmpty())

                // 1. createInventoryFolderAsync pins the newly created folder.
                val createdAsync = session.createInventoryFolderAsync(rootId, "New Outfits")
                assertEquals(asyncCreatedId, createdAsync)
                assertTrue(asyncCreatedId in session.inventory.value.sessionPinnedFolderIds)

                // 2. createInventoryFolder (fire-and-forget) pins the newly created folder.
                val _ = session.createInventoryFolder(rootId, "Quick Folder")
                val afterFireAndForget = session.inventory.awaitState(what = "fire-and-forget folder pinned") {
                    fireAndForgetCreatedId in it.sessionPinnedFolderIds
                }
                assertTrue(fireAndForgetCreatedId in afterFireAndForget.sessionPinnedFolderIds)

                // 3. Moving the last item out of a custom folder pins that custom folder.
                session.moveInventoryItemAsync(customItemId, customDestId)
                assertTrue(customSourceId in session.inventory.value.sessionPinnedFolderIds)

                // 4. Moving the last item out of a protected system folder does NOT pin the system folder.
                session.moveInventoryItemAsync(systemItemId, customDestId)
                assertFalse(texturesId in session.inventory.value.sessionPinnedFolderIds)

                // 5. Routine folder refresh (copyWithSingleFolderItems) preserves sessionPinnedFolderIds.
                val refreshed = session.inventory.value.copyWithSingleFolderItems(
                    folderId = customSourceId,
                    folderItems = emptyList(),
                )
                assertEquals(session.inventory.value.sessionPinnedFolderIds, refreshed.sessionPinnedFolderIds)

                // 6. Disconnect/logout clears sessionPinnedFolderIds.
                session.logout()
                assertTrue(session.inventory.value.sessionPinnedFolderIds.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
                dispatcher.close()
            }
        }
    }
}
