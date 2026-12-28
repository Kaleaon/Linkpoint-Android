package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class SaveSettingsAssetTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val agentId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val defaultSettingsFolderId = UUID.fromString("00000000-0000-4000-8000-000000000056")
    private val customFolderId = UUID.fromString("00000000-0000-4000-8000-000000000099")
    private val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000000100")
    private val librarySettingsFolderId = UUID.fromString("00000000-0000-4000-8000-000000000156")
    private val libraryOwnerId = UUID.fromString("11111111-1111-0000-0000-000100bba000")

    private fun sampleInventory(): InventoryState = InventoryState(
        rootId = rootId,
        libraryRootId = libraryRootId,
        libraryOwnerId = libraryOwnerId,
        folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            defaultSettingsFolderId to InventoryFolder(defaultSettingsFolderId, rootId, "Settings", 56, 1),
            customFolderId to InventoryFolder(customFolderId, rootId, "Custom Environments", -1, 1),
            libraryRootId to InventoryFolder(libraryRootId, null, "Library", 8, 1),
            librarySettingsFolderId to InventoryFolder(librarySettingsFolderId, libraryRootId, "Library Settings", 56, 1),
        ),
        loaded = setOf(rootId, defaultSettingsFolderId, customFolderId, libraryRootId, librarySettingsFolderId),
    )

    @Suppress("UNCHECKED_CAST")
    private fun configureSession(
        session: ViewerSession,
        caps: Map<String, String>,
        scope: CoroutineScope,
    ) {
        session.seedActiveUploadCircuitForTest(scope)
        session.agentIdBacking = agentId
        val sessionIdField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionIdField.isAccessible = true
        sessionIdField.set(session, UUID.randomUUID())

        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

        val capsField = ViewerSession::class.java.getDeclaredField("_capabilities")
        capsField.isAccessible = true
        (capsField.get(session) as MutableStateFlow<Map<String, String>>).value = caps

        val invField = ViewerSession::class.java.getDeclaredField("_inventory")
        invField.isAccessible = true
        (invField.get(session) as MutableStateFlow<InventoryState>).value = sampleInventory()

        session.circuit = app.linkpoint.core.net.Circuit(
            scope = session.scope,
            remote = java.net.InetSocketAddress("127.0.0.1", 9),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
    }

    @Test
    fun saveSettingsAssetDefaultsToSettingsSystemFolderWhenTargetFolderIsNull() = runBlocking {
        val capUrl = "https://sim.example.org/cap/new-file-agent-inventory"
        val uploaderUrl = "https://sim.example.org/cap/upload-settings"
        val createdAssetId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
        val createdItemId = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")
        val postedRequests = CopyOnWriteArrayList<Pair<String, String>>()
        val fakeHttp = FakeHttp { url, body ->
            postedRequests += url to body
            when (url) {
                capUrl -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "state" to "upload",
                            "uploader" to uploaderUrl,
                            "upload_price" to 0,
                        ),
                    ).toByteArray(Charsets.UTF_8),
                )

                uploaderUrl -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "state" to "complete",
                            "new_asset" to createdAssetId,
                            "new_inventory_item" to createdItemId,
                        ),
                    ).toByteArray(Charsets.UTF_8),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createTestViewerSession(http = fakeHttp, scope = scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            configureSession(session, mapOf("NewFileAgentInventory" to capUrl), scope)

            val settingsXml = "<llsd><map><key>type</key><string>sky</string></map></llsd>"
            val result = session.saveSettingsAsset(name = "New Sky", settingsXml = settingsXml)

            assertEquals(createdAssetId, result.assetId)
            assertEquals(createdItemId, result.inventoryItemId)
            assertEquals(defaultSettingsFolderId, result.folderId)
            assertEquals(2, postedRequests.size)
            val step1Map = Llsd.parseXml(postedRequests[0].second.toByteArray(Charsets.UTF_8)).asLlsdMap()
            assertEquals("settings", step1Map?.get("asset_type"))
            assertEquals("settings", step1Map?.get("inventory_type"))
            assertEquals(defaultSettingsFolderId, step1Map?.get("folder_id"))
            assertEquals(settingsXml, postedRequests[1].second)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun saveSettingsAssetUsesExplicitTargetFolderIdWhenProvided() = runBlocking {
        val capUrl = "https://sim.example.org/cap/new-file-agent-inventory"
        val uploaderUrl = "https://sim.example.org/cap/upload-settings"
        val createdAssetId = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc")
        val createdItemId = UUID.fromString("dddddddd-dddd-4ddd-8ddd-dddddddddddd")
        val postedRequests = CopyOnWriteArrayList<Pair<String, String>>()
        val fakeHttp = FakeHttp { url, body ->
            postedRequests += url to body
            when (url) {
                capUrl -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "state" to "upload",
                            "uploader" to uploaderUrl,
                            "upload_price" to 0,
                        ),
                    ).toByteArray(Charsets.UTF_8),
                )

                uploaderUrl -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "state" to "complete",
                            "new_asset" to createdAssetId,
                            "new_inventory_item" to createdItemId,
                        ),
                    ).toByteArray(Charsets.UTF_8),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createTestViewerSession(http = fakeHttp, scope = scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            configureSession(session, mapOf("NewFileAgentInventory" to capUrl), scope)

            val settingsXml = "<llsd><map><key>type</key><string>water</string></map></llsd>"
            val result = session.saveSettingsAsset(
                name = "New Water",
                settingsXml = settingsXml,
                targetFolderId = customFolderId,
            )

            assertEquals(createdAssetId, result.assetId)
            assertEquals(createdItemId, result.inventoryItemId)
            assertEquals(customFolderId, result.folderId)
            assertEquals(2, postedRequests.size)
            val step1Map = Llsd.parseXml(postedRequests[0].second.toByteArray(Charsets.UTF_8)).asLlsdMap()
            assertEquals(customFolderId, step1Map?.get("folder_id"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun saveSettingsAssetRejectsLibraryFolderWithoutNetworkCall() = runBlocking {
        val postedRequests = CopyOnWriteArrayList<String>()
        val fakeHttp = FakeHttp { url, _ ->
            postedRequests += url
            HttpResponse(200, ByteArray(0))
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createTestViewerSession(http = fakeHttp, scope = scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            configureSession(session, mapOf("NewFileAgentInventory" to "https://sim.example.org/cap/new-file-agent-inventory"), scope)

            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    val _ = session.saveSettingsAsset(
                        name = "New Sky",
                        settingsXml = "<llsd/>",
                        targetFolderId = librarySettingsFolderId,
                    )
                }
            }
            assertTrue("Library folder rejection must not issue HTTP requests", postedRequests.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun saveSettingsAssetThrowsWhenNewFileAgentInventoryCapMissing() = runBlocking {
        val fakeHttp = FakeHttp { _, _ -> HttpResponse(200, ByteArray(0)) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createTestViewerSession(http = fakeHttp, scope = scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            configureSession(session, emptyMap(), scope)

            val ex = assertThrows(IOException::class.java) {
                runBlocking {
                    val _ = session.saveSettingsAsset(
                        name = "New Day Cycle",
                        settingsXml = "<llsd/>",
                        targetFolderId = customFolderId,
                    )
                }
            }
            assertTrue(ex.message.orEmpty().contains("NewFileAgentInventory"))
        } finally {
            scope.cancel()
        }
    }
}
