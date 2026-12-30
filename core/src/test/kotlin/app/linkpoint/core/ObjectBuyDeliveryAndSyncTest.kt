package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.BuyObjectResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class ObjectBuyDeliveryAndSyncTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-00000000a001")
    private val objectsId = UUID.fromString("00000000-0000-4000-8000-00000000a002")
    private val receivedId = UUID.fromString("00000000-0000-4000-8000-00000000a003")
    private val createdFolderId = UUID.fromString("00000000-0000-4000-8000-00000000a004")

    private fun buildLogin(sim: FakeSim, seedCap: String) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 1,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = seedCap,
        firstName = "Test",
        lastName = "Buyer",
        regionX = 1000,
        regionY = 1000,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = listOf(
            InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
            InventoryFolder(objectsId, rootId, "Objects", 6, 1),
            InventoryFolder(receivedId, rootId, "Received Items", 50, 1),
        ),
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun buildBulkUpdateInventory(
        agentId: UUID,
        folderId: UUID,
        itemId: UUID,
        itemName: String,
    ): ByteArray = WireWriter()
        .uuid(agentId)
        .uuid(UUID.randomUUID())
        .u8(0) // FolderData count
        .u8(1) // ItemData count
        .uuid(itemId)
        .u32(1L) // CallbackID
        .uuid(folderId)
        .uuid(agentId)
        .uuid(agentId)
        .uuid(Messages.NULL_UUID)
        .u32(0x7FFFFFFFL)
        .u32(0x7FFFFFFFL)
        .u32(0L)
        .u32(0L)
        .u32(0x7FFFFFFFL)
        .bool(false)
        .uuid(UUID.randomUUID())
        .u8(6)
        .u8(6)
        .u32(0L)
        .u8(0)
        .s32(0)
        .str1(itemName)
        .str1("")
        .s32(1712345678)
        .u32(0x11223344L)
        .toByteArray()

    @Test
    fun copyAndContentsPurchasesPreserveLiveBulkUpdateInventoryWithoutFallbackFetch() = runBlocking {
        val sim = FakeSim()
        val fetchedFolders = CopyOnWriteArrayList<UUID>()
        val onCreateFolder = AtomicReference<(() -> Unit)?>(null)
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url == "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch",
                            "InventoryAPIv3" to "https://sim.test/ais",
                        ),
                    ).toByteArray(),
                )

                url == "https://sim.test/fetch" -> {
                    val xml = body?.toString(Charsets.UTF_8).orEmpty()
                    val parsed = Llsd.parseXml(xml) as? Map<*, *>
                    val reqFolders = (parsed?.get("folders") as? List<*>)
                        ?.mapNotNull { (it as? Map<*, *>)?.get("folder_id") as? UUID }
                        .orEmpty()
                    fetchedFolders.addAll(reqFolders)
                    HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "folders" to reqFolders.map { fid ->
                                    mapOf(
                                        "folder_id" to fid,
                                        "categories" to emptyList<Any>(),
                                        "items" to emptyList<Any>(),
                                    )
                                },
                            ),
                        ).toByteArray(),
                    )
                }

                url.startsWith("https://sim.test/ais/") && method == "POST" -> {
                    onCreateFolder.getAndSet(null)?.invoke()
                    HttpResponse(
                        201,
                        """{"_embedded":{"categories":[{"category_id":"$createdFolderId","name":"Vendor Pack"}]}}"""
                            .toByteArray(Charsets.UTF_8),
                    )
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        session.inventoryOfferDeliveryTimeoutMs = 150L
        try {
            session.connect(buildLogin(sim, "https://sim.test/seed"))
            val _ = session.capabilities.awaitState(what = "FetchInventoryDescendents2") {
                "FetchInventoryDescendents2" in it
            }
            session.fetchInventoryFolder(receivedId)
            val fetchesAfterPrime = fetchedFolders.size

            // A stale preview must never buy a different object that reused the local ID.
            val staleObjectId = UUID.randomUUID()
            session.scene.putForTest(SimObject(localId = 2099L, fullId = UUID.randomUUID()))
            sim.packets.clear()
            val stale = session.buyObjectAsync(
                localId = 2099L,
                saleType = 2,
                salePrice = 0,
                objectId = staleObjectId,
            )
            assertTrue(stale is BuyObjectResult.InvalidSale)
            assertFalse(sim.packets.any { it.first == Msg.ObjectBuy })

            // 1. Copy (saleType == 2) purchase receives live BulkUpdateInventory -> no fallback fetch
            val copyItemId = UUID.randomUUID()
            sim.packets.clear()
            sim.received.clear()
            val copyResult = session.buyObjectAsync(localId = 2001L, saleType = 2, salePrice = 0, objectName = "Live Copy Chair")
            assertTrue(copyResult is BuyObjectResult.Sent)
            val _ = sim.awaitPacket(Msg.ObjectBuy)
            sim.inject(
                Outgoing(
                    Msg.BulkUpdateInventory,
                    buildBulkUpdateInventory(sim.agent, receivedId, copyItemId, "Live Copy Chair"),
                    true,
                ),
            )
            val _ = session.inventory.awaitState(what = "live Copy item merged into Received Items") { inv ->
                inv.items[receivedId].orEmpty().any { it.id == copyItemId && it.name == "Live Copy Chair" }
            }
            assertTrue("Received Items must remain loaded after live Copy delivery", receivedId in session.inventory.value.loaded)

            // 2. Contents (saleType == 3) purchase receives live BulkUpdateInventory in created subfolder -> no fallback fetch
            val contentsItemId = UUID.randomUUID()
            sim.packets.clear()
            sim.received.clear()
            val contentsResult = session.buyObjectAsync(localId = 2002L, saleType = 3, salePrice = 0, objectName = "Vendor Pack")
            assertEquals(createdFolderId, (contentsResult as BuyObjectResult.Sent).destinationFolderId)
            val _ = sim.awaitPacket(Msg.ObjectBuy)
            sim.inject(
                Outgoing(
                    Msg.BulkUpdateInventory,
                    buildBulkUpdateInventory(sim.agent, createdFolderId, contentsItemId, "Delivered Outfit"),
                    true,
                ),
            )
            val _ = session.inventory.awaitState(what = "live Contents item merged into created subfolder") { inv ->
                inv.items[createdFolderId].orEmpty().any { it.id == contentsItemId && it.name == "Delivered Outfit" }
            }
            assertTrue("Created subfolder must remain loaded after live Contents delivery", createdFolderId in session.inventory.value.loaded)
            assertTrue("Base folder must remain loaded after live Contents delivery", receivedId in session.inventory.value.loaded)

            // Wait for any delivery wait job to finish (both already matched immediately, so zero extra fetches)
            assertEquals(
                "Live BulkUpdateInventory deliveries must not issue redundant fallback fetches",
                fetchesAfterPrime,
                fetchedFolders.size,
            )
            // The target still matched at preparation, then its local ID was recycled
            // while creating the Contents delivery folder through AIS.
            val originalId = UUID.randomUUID()
            session.scene.putForTest(SimObject(localId = 2098L, fullId = originalId))
            onCreateFolder.set {
                session.scene.putForTest(SimObject(localId = 2098L, fullId = UUID.randomUUID()))
            }
            sim.packets.clear()
            val recycled = session.buyObjectAsync(
                localId = 2098L,
                saleType = 3,
                salePrice = 0,
                objectId = originalId,
            )
            assertTrue(recycled is BuyObjectResult.InvalidSale)
            assertFalse(sim.packets.any { it.first == Msg.ObjectBuy })
        } finally {
            val _ = runCatching { session.logout() }
            sim.close()
            scope.cancel()
        }
    }

    @Test
    fun contentsPurchaseTimeoutForceFetchesBothSubfolderAndBaseFolder() = runBlocking {
        val sim = FakeSim()
        val fetchedFolders = CopyOnWriteArrayList<UUID>()
        val fetchSignal = TestSignal()
        val fetchGate = AtomicReference<CompletableDeferred<Unit>?>(null)
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url == "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch",
                            "InventoryAPIv3" to "https://sim.test/ais",
                        ),
                    ).toByteArray(),
                )

                url == "https://sim.test/fetch" -> {
                    fetchGate.get()?.await()
                    val xml = body?.toString(Charsets.UTF_8).orEmpty()
                    val parsed = Llsd.parseXml(xml) as? Map<*, *>
                    val reqFolders = (parsed?.get("folders") as? List<*>)
                        ?.mapNotNull { (it as? Map<*, *>)?.get("folder_id") as? UUID }
                        .orEmpty()
                    fetchedFolders.addAll(reqFolders)
                    fetchSignal.signal()
                    HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "folders" to reqFolders.map { fid ->
                                    val categories = if (fid == receivedId) {
                                        listOf(
                                            mapOf(
                                                "category_id" to createdFolderId,
                                                "parent_id" to receivedId,
                                                "name" to "Timeout Pack",
                                                "type_default" to -1,
                                                "version" to 1,
                                            ),
                                        )
                                    } else {
                                        emptyList<Any>()
                                    }
                                    mapOf(
                                        "folder_id" to fid,
                                        "categories" to categories,
                                        "items" to emptyList<Any>(),
                                    )
                                },
                            ),
                        ).toByteArray(),
                    )
                }

                url.startsWith("https://sim.test/ais/") && method == "POST" -> HttpResponse(
                    201,
                    """{"_embedded":{"categories":[{"category_id":"$createdFolderId","name":"Timeout Pack"}]}}"""
                        .toByteArray(Charsets.UTF_8),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        session.inventoryOfferDeliveryTimeoutMs = 80L
        try {
            session.connect(buildLogin(sim, "https://sim.test/seed"))
            val _ = session.capabilities.awaitState(what = "FetchInventoryDescendents2") {
                "FetchInventoryDescendents2" in it
            }
            session.fetchInventoryFolder(receivedId)
            val baseFetchesBefore = fetchedFolders.count { it == receivedId }
            val subFetchesBefore = fetchedFolders.count { it == createdFolderId }

            val gate = CompletableDeferred<Unit>()
            fetchGate.set(gate)
            val result = session.buyObjectAsync(localId = 2003L, saleType = 3, salePrice = 0, objectName = "Timeout Pack")
            assertEquals(createdFolderId, (result as BuyObjectResult.Sent).destinationFolderId)
            val _ = sim.awaitPacket(Msg.ObjectBuy)

            // Wait until timeout marks both folders stale before releasing the fetch gate
            val _ = session.inventory.awaitState(what = "both subfolder and base folder invalidated on timeout") { inv ->
                createdFolderId !in inv.loaded && receivedId !in inv.loaded
            }
            fetchGate.set(null)
            gate.complete(Unit)

            fetchSignal.awaitCondition(what = "forced fetch for both subfolder and base folder") {
                fetchedFolders.count { it == createdFolderId } > subFetchesBefore &&
                    fetchedFolders.count { it == receivedId } > baseFetchesBefore
            }
            val _ = session.inventory.awaitState(what = "both folders reloaded after fallback fetch") { inv ->
                createdFolderId in inv.loaded && receivedId in inv.loaded
            }
        } finally {
            val _ = runCatching { session.logout() }
            sim.close()
            scope.cancel()
        }
    }

    @Test
    fun buyObjectAsyncContentsReturnsCreatedSubfolderAndReportsSubfolderFailure() = runBlocking {
        val sim = FakeSim()
        val failFolderCreation = AtomicBoolean(false)
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

            override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url == "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(
                        mapOf(
                            "FetchInventoryDescendents2" to "https://sim.test/fetch",
                            "InventoryAPIv3" to "https://sim.test/ais",
                        ),
                    ).toByteArray(),
                )

                url.startsWith("https://sim.test/ais/") && method == "POST" -> {
                    val returnedId = if (failFolderCreation.get()) receivedId else createdFolderId
                    HttpResponse(
                        201,
                        """{"_embedded":{"categories":[{"category_id":"$returnedId","name":"Sync Vendor"}]}}"""
                            .toByteArray(Charsets.UTF_8),
                    )
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        try {
            session.connect(buildLogin(sim, "https://sim.test/seed"))
            val _ = session.capabilities.awaitState(what = "InventoryAPIv3") {
                "InventoryAPIv3" in it
            }

            // 1. buyObjectAsync for Contents waits for real subfolder creation and returns real notice + createdFolderId
            val okResult = session.buyObjectAsync(localId = 3001L, saleType = 3, salePrice = 50, objectName = "Sync Vendor")
            val sent = okResult as BuyObjectResult.Sent
            assertEquals(createdFolderId, sent.destinationFolderId)
            assertNotNull("Contents buyObjectAsync must return real PaymentNotice", sent.notice)
            assertEquals(PaymentDirection.OUTGOING, sent.notice?.direction)
            assertEquals(50, sent.notice?.amount)
            val packet = sim.awaitPacket(Msg.ObjectBuy)
            val reader = WireReader(packet)
            reader.uuid()
            reader.uuid()
            reader.uuid()
            assertEquals(createdFolderId, reader.uuid())

            // 2. When subfolder creation fails, ViewerNotice.Error is emitted (never silently swallowed)
            val recordedNotices = session.notices.recordIn(scope)
            failFolderCreation.set(true)
            sim.packets.clear()
            sim.received.clear()
            val fallbackResult = session.buyObjectAsync(localId = 3002L, saleType = 3, salePrice = 25, objectName = "Broken Folder Vendor")
            val fallbackSent = fallbackResult as BuyObjectResult.Sent
            assertEquals(receivedId, fallbackSent.destinationFolderId)
            assertNotNull(fallbackSent.notice)
            val errorNotice = recordedNotices.awaitStateValue(what = "ViewerNotice.Error on subfolder creation failure") { list ->
                list.filterIsInstance<ViewerNotice.Error>().firstOrNull { it.text.contains("Broken Folder Vendor") }
            }
            assertTrue(errorNotice.text.contains("purchase folder", ignoreCase = true))
            assertFalse("Fallback notice should not be blank", errorNotice.text.isBlank())
        } finally {
            val _ = runCatching { session.logout() }
            sim.close()
            scope.cancel()
        }
    }
}
