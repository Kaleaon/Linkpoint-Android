package app.linkpoint.core

import app.linkpoint.core.appearance.AppearanceBakeCoordinator
import app.linkpoint.core.inventory.AisClient
import app.linkpoint.core.inventory.AisHttpResponse
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.OkHttpAisTransport
import app.linkpoint.core.inventory.UdpInventoryDataSource
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceBakeCoordinatorTest {

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
    private val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000048")
    private val clothingFolderId = UUID.fromString("00000000-0000-4000-8000-000000000005")
    private val outfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000000099")
    private val receivedFolderId = UUID.fromString("00000000-0000-4000-8000-000000000050")

    private val shapeItemId = UUID.fromString("11111111-0000-4000-8000-000000000001")
    private val shapeAssetId = UUID.fromString("22222222-0000-4000-8000-000000000001")
    private val shirtItemId = UUID.fromString("11111111-0000-4000-8000-000000000005")
    private val shirtAssetId = UUID.fromString("22222222-0000-4000-8000-000000000005")
    private val pantsItemId = UUID.fromString("11111111-0000-4000-8000-000000000006")
    private val pantsAssetId = UUID.fromString("22222222-0000-4000-8000-000000000006")
    private val jacketItemId = UUID.fromString("11111111-0000-4000-8000-000000000007")
    private val jacketAssetId = UUID.fromString("22222222-0000-4000-8000-000000000007")
    private val socksItemId = UUID.fromString("11111111-0000-4000-8000-000000000008")
    private val socksAssetId = UUID.fromString("22222222-0000-4000-8000-000000000008")
    private val cofSocksLinkId = UUID.fromString("33333333-0000-4000-8000-000000000008")

    private fun skeleton(initialCofVersion: Int = 1) = listOf(
        InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
        InventoryFolder(clothingFolderId, rootId, "Clothing", 5, 1),
        InventoryFolder(cofId, rootId, "Current Outfit", 46, initialCofVersion),
        InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
        InventoryFolder(outfitFolderId, myOutfitsId, "SSA Outfit", -1, 1),
        InventoryFolder(receivedFolderId, rootId, "Received Items", 50, 1),
    )

    private fun buildLogin(sim: FakeSim, initialCofVersion: Int = 1) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 101,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "http://sim.test/seed",
        firstName = "Bake",
        lastName = "Tester",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        inventorySkeleton = skeleton(initialCofVersion),
        mfaHash = null,
        raw = emptyMap(),
    )

    private suspend fun <T> eventually(timeoutMs: Long = 4_000, check: () -> T?): T {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            check()?.let { return it }
            delay(15)
        }
        throw AssertionError("Timed out waiting for condition")
    }

    /** Minimal valid TextureEntry binary payload setting the default texture to [textureId]. */
    private fun minimalTextureEntry(textureId: UUID): ByteArray {
        val out = ByteArrayOutputStream()
        val bb = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN)
        bb.putLong(textureId.mostSignificantBits)
        bb.putLong(textureId.leastSignificantBits)
        out.write(bb.array())
        // Zero-terminated face overrides for texture, color (4), repeatU (4), repeatV (4), offsetU (2), offsetV (2), rot (2), material (1), media (1), glow (1)
        out.write(0)
        out.write(ByteArray(4))
        out.write(0)
        out.write(ByteArray(4))
        out.write(0)
        out.write(ByteArray(4))
        out.write(0)
        out.write(ByteArray(2))
        out.write(0)
        out.write(ByteArray(2))
        out.write(0)
        out.write(ByteArray(2))
        out.write(0)
        out.write(0)
        out.write(0)
        out.write(0)
        out.write(0)
        out.write(0)
        out.write(0)
        return out.toByteArray()
    }

    /** Build an inbound `AvatarAppearance` (Low 158) UDP message for [avatarId]. */
    private fun buildAvatarAppearancePacket(
        avatarId: UUID,
        textureId: UUID,
        cofVersion: Int,
        appearanceVersion: Int = 1,
    ): Outgoing {
        val out = ByteArrayOutputStream()
        // Sender block: ID (16), IsTrial (1)
        val sender = ByteBuffer.allocate(17).order(ByteOrder.BIG_ENDIAN)
        sender.putLong(avatarId.mostSignificantBits)
        sender.putLong(avatarId.leastSignificantBits)
        sender.put(0)
        out.write(sender.array())
        // ObjectData block: TextureEntry (u16 LE len + bytes)
        val te = minimalTextureEntry(textureId)
        out.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(te.size.toShort()).array())
        out.write(te)
        // VisualParam block: count=0
        out.write(0)
        // AppearanceData block: count=1, AppearanceVersion (u8), CofVersion (s32 LE), Flags (u32 LE)
        out.write(1)
        val appData = ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN)
        appData.put(appearanceVersion.toByte())
        appData.putInt(cofVersion)
        appData.putInt(0)
        out.write(appData.array())
        // AppearanceHover block: count=1, HoverHeight (3x f32 LE)
        out.write(1)
        val hover = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        hover.putFloat(0f); hover.putFloat(0f); hover.putFloat(0f)
        out.write(hover.array())
        return Outgoing(Msg.AvatarAppearance, out.toByteArray(), reliable = false)
    }

    private fun buildAgentWearablesUpdatePacket(
        agentId: UUID,
        sessionId: UUID,
        serialNum: Long,
        wearables: List<Triple<UUID, UUID, Int>>,
    ): Outgoing {
        val w = WireWriter()
        w.uuid(agentId).uuid(sessionId).u32(serialNum)
        w.u8(wearables.size)
        for ((itemId, assetId, wearableType) in wearables) {
            w.uuid(itemId).uuid(assetId).u8(wearableType)
        }
        return Outgoing(Msg.AgentWearablesUpdate, w.toByteArray(), reliable = true)
    }

    @Test
    fun capsWantedIncludesSsaCapabilitiesAndStartCapsConfiguresCoordinator() = runBlocking {
        assertTrue("Caps.WANTED must include UpdateAvatarAppearance", "UpdateAvatarAppearance" in Caps.WANTED)
        assertTrue("Caps.WANTED must include UploadBakedTexture", "UploadBakedTexture" in Caps.WANTED)

        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse =
                    request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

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
                ): HttpResponse = when (url) {
                    "http://sim.test/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "UpdateAvatarAppearance" to "http://sim.test/caps/update-appearance",
                                "UploadBakedTexture" to "http://sim.test/caps/upload-baked",
                                "SimulatorFeatures" to "http://sim.test/caps/sim-features",
                                "FetchInventoryDescendents2" to "http://sim.test/inv",
                            ),
                        ).toByteArray(),
                    )
                    "http://sim.test/caps/sim-features" -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "CentralBakeVersion" to 1,
                                "AppearanceServiceURL" to "https://appearance.agni.lindenlab.com/",
                            ),
                        ).toByteArray(),
                    )
                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL, appearanceBakeDebounceMs = 20L, appearanceBakeRetryBaseDelayMs = 10L)
            try {
                session.connect(buildLogin(sim))
                val config = eventually {
                    session.appearanceBakeCoordinator.regionConfig.value.takeIf {
                        it.updateAvatarAppearanceUrl != null && it.centralBakeVersion != null
                    }
                }
                assertEquals("http://sim.test/caps/update-appearance", config.updateAvatarAppearanceUrl)
                assertEquals(1, config.centralBakeVersion)
                assertEquals("https://appearance.agni.lindenlab.com/", config.appearanceServiceUrl)
                assertTrue(config.isSsaEnabled)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun fetchInventoryFolderPersistsRequestedFolderVersionForCof() = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse =
                    HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when (url) {
                    "http://sim.test/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("FetchInventoryDescendents2" to "http://sim.test/inv")).toByteArray(),
                    )
                    "http://sim.test/inv" -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "folders" to listOf(
                                    mapOf(
                                        "folder_id" to cofId,
                                        "version" to 42,
                                        "categories" to emptyList<Any>(),
                                        "items" to emptyList<Any>(),
                                    ),
                                ),
                            ),
                        ).toByteArray(),
                    )
                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(buildLogin(sim, initialCofVersion = 1))
                eventually { session.capabilities.value["FetchInventoryDescendents2"] }
                assertEquals(1, session.inventory.value.folders[cofId]?.version)

                session.fetchInventoryFolder(cofId)
                assertEquals(42, session.inventory.value.folders[cofId]?.version)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun aisClientParsesCategoryVersionsAndRepositoryMarksUdpFallback() = runBlocking {
        val cofStr = cofId.toString()
        val jsonTransport = OkHttpAisTransport { method, _, _, _ ->
            when (method) {
                "POST" -> AisHttpResponse(
                    200,
                    """{"_embedded":{"links":[{"item_id":"aaaa1111-0000-4000-8000-000000000001"}]},"_categories_versions":{"$cofStr":17}}""",
                )
                "DELETE" -> AisHttpResponse(
                    200,
                    """{"_categories_versions":{"$cofStr":18}}""",
                )
                else -> AisHttpResponse(404, "")
            }
        }
        val aisClient = AisClient(jsonTransport, "http://sim.test/ais")
        val linkRes = aisClient.createLinkWithVersions(cofStr, shirtItemId.toString(), name = "Shirt")
        assertTrue(linkRes.usedAis)
        assertEquals("aaaa1111-0000-4000-8000-000000000001", linkRes.value)
        assertEquals(17, linkRes.categoryVersions[cofStr])

        val delRes = aisClient.deleteItemWithVersions("aaaa1111-0000-4000-8000-000000000001")
        assertTrue(delRes.usedAis)
        assertTrue(delRes.value)
        assertEquals(18, delRes.categoryVersions[cofStr])

        // LLSD XML category version parsing
        val llsdVersions = aisClient.extractCategoryVersions(
            Llsd.toXml(mapOf("_categories_versions" to mapOf(cofStr to 23))),
        )
        assertEquals(23, llsdVersions[cofStr])

        // UDP fallback marks usedAis = false
        val udpRepo = InventoryRepository(null, UdpInventoryDataSource())
        val udpLink = udpRepo.createLinkWithVersions(cofStr, shirtItemId.toString(), name = "Shirt")
        assertFalse(udpLink.usedAis)
        assertTrue(udpLink.categoryVersions.isEmpty())
        val udpDel = udpRepo.deleteItemWithVersions(shirtItemId.toString())
        assertFalse(udpDel.usedAis)
        assertTrue(udpDel.categoryVersions.isEmpty())
    }

    @Test
    fun allWearAndTakeOffPathsCompleteCofMutationsBeforePostingUpdateAvatarAppearance() = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val cofVersionCounter = AtomicInteger(10)
            val events = CopyOnWriteArrayList<String>()
            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse =
                    request("GET", url, null, null, headers, timeoutMs, maxResponseBytes)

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
                    url == "http://sim.test/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "FetchInventoryDescendents2" to "http://sim.test/inv",
                                "InventoryAPIv3" to "http://sim.test/ais",
                                "UpdateAvatarAppearance" to "http://sim.test/caps/update-appearance",
                                "SimulatorFeatures" to mapOf("CentralBakeVersion" to 1),
                            ),
                        ).toByteArray(),
                    )
                    url == "http://sim.test/inv" -> {
                        val req = Llsd.parseXml(body ?: ByteArray(0)).asLlsdMap()!!
                        val folderId = ((req["folders"] as List<*>).first() as Map<*, *>)["folder_id"] as UUID
                        val items = when (folderId) {
                            cofId -> listOf(
                                mapOf(
                                    "item_id" to cofSocksLinkId,
                                    "parent_id" to cofId,
                                    "name" to "Warm Socks",
                                    "type" to 24,
                                    "inv_type" to 18,
                                    "flags" to WearableType.SOCKS.code,
                                    "desc" to "",
                                    "linked_id" to socksItemId,
                                ),
                            )
                            outfitFolderId -> listOf(
                                mapOf(
                                    "item_id" to jacketItemId,
                                    "parent_id" to outfitFolderId,
                                    "name" to "SSA Jacket",
                                    "type" to 5,
                                    "inv_type" to 18,
                                    "flags" to WearableType.JACKET.code,
                                    "desc" to "",
                                    "asset_id" to jacketAssetId,
                                ),
                            )
                            receivedFolderId -> listOf(
                                mapOf(
                                    "item_id" to pantsItemId,
                                    "parent_id" to receivedFolderId,
                                    "name" to "SSA Pants",
                                    "type" to 5,
                                    "inv_type" to 18,
                                    "flags" to WearableType.PANTS.code,
                                    "desc" to "",
                                    "asset_id" to pantsAssetId,
                                ),
                            )
                            else -> emptyList()
                        }
                        HttpResponse(
                            200,
                            Llsd.toXml(
                                mapOf(
                                    "folders" to listOf(
                                        mapOf(
                                            "folder_id" to folderId,
                                            "version" to if (folderId == cofId) cofVersionCounter.get() else 1,
                                            "categories" to emptyList<Any>(),
                                            "items" to items,
                                        ),
                                    ),
                                ),
                            ).toByteArray(),
                        )
                    }
                    url.startsWith("http://sim.test/ais/category/") && method == "POST" -> {
                        delay(40) // Deliberate latency so any race would fire UpdateAvatarAppearance prematurely
                        val nextVer = cofVersionCounter.incrementAndGet()
                        val newLinkId = UUID.randomUUID().toString()
                        events += "AIS_POST:$nextVer"
                        HttpResponse(
                            200,
                            """{"_embedded":{"links":[{"item_id":"$newLinkId"}]},"_categories_versions":{"$cofId":$nextVer}}""".toByteArray(),
                        )
                    }
                    url.startsWith("http://sim.test/ais/item/") && method == "DELETE" -> {
                        delay(40)
                        val nextVer = cofVersionCounter.incrementAndGet()
                        events += "AIS_DELETE:$nextVer"
                        HttpResponse(200, """{"_categories_versions":{"$cofId":$nextVer}}""".toByteArray())
                    }
                    url == "http://sim.test/caps/update-appearance" && method == "POST" -> {
                        val parsed = Llsd.parseXml(body ?: ByteArray(0)).asLlsdMap()!!
                        val ver = (parsed["cof_version"] as Number).toInt()
                        events += "BAKE:$ver"
                        HttpResponse(200, Llsd.toXml(mapOf("success" to true, "cof_version" to ver)).toByteArray())
                    }
                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL, appearanceBakeDebounceMs = 30L, appearanceBakeRetryBaseDelayMs = 10L)
            try {
                session.connect(buildLogin(sim, initialCofVersion = 10))
                eventually { session.appearanceBakeCoordinator.regionConfig.value.takeIf { it.isSsaEnabled } }
                session.fetchInventoryFolder(cofId)
                session.fetchInventoryFolder(receivedFolderId)

                sim.inject(
                    buildAgentWearablesUpdatePacket(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 1L,
                        wearables = listOf(Triple(shapeItemId, shapeAssetId, WearableType.SHAPE.code)),
                    ),
                )
                eventually { session.wornWearables.value[WearableType.SHAPE] }

                // 1. wearItem
                val shirt = InventoryItem(shirtItemId, clothingFolderId, "SSA Shirt", 5, 18, "", shirtAssetId, flags = WearableType.SHIRT.code)
                assertTrue(session.wearItem(shirt))
                eventually { events.firstOrNull { it == "BAKE:11" } }
                assertEquals(listOf("AIS_POST:11", "BAKE:11"), events.toList())
                events.clear()

                // 2. takeOffWearable
                assertTrue(session.takeOffWearable(WearableType.SHIRT))
                eventually { events.firstOrNull { it == "BAKE:12" } }
                assertEquals(listOf("AIS_DELETE:12", "BAKE:12"), events.toList())
                events.clear()

                // 3. takeOffWearableItem (COF-only link path for socks)
                assertTrue(session.takeOffWearableItem(cofSocksLinkId))
                eventually { events.firstOrNull { it == "BAKE:13" } }
                assertEquals(listOf("AIS_DELETE:13", "BAKE:13"), events.toList())
                events.clear()

                // 4. wearOutfitFolder
                assertTrue(session.wearOutfitFolder(outfitFolderId, replace = true))
                eventually { events.firstOrNull { it.startsWith("BAKE:") } }
                val outfitBakeIdx = events.indexOfLast { it.startsWith("BAKE:") }
                val lastAisIdx = events.indexOfLast { it.startsWith("AIS_") }
                assertTrue("All AIS COF mutations must complete before BAKE: $events", lastAisIdx in 0 until outfitBakeIdx)
                assertEquals("BAKE:${cofVersionCounter.get()}", events[outfitBakeIdx])
                events.clear()

                // 5. wearFolderOutfitItems
                assertEquals(1, session.wearFolderOutfitItems(receivedFolderId))
                eventually { events.firstOrNull { it.startsWith("BAKE:") } }
                val expectedVer = cofVersionCounter.get()
                assertEquals(listOf("AIS_POST:$expectedVer", "BAKE:$expectedVer"), events.toList())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun rapidConsecutiveMutationsCoalesceIntoSingleBakeRequest() = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val cofVersionCounter = AtomicInteger(20)
            val bakeVersions = CopyOnWriteArrayList<Int>()
            val aisCalls = AtomicInteger(0)
            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse =
                    HttpResponse(404, ByteArray(0))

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
                    url == "http://sim.test/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "InventoryAPIv3" to "http://sim.test/ais",
                                "UpdateAvatarAppearance" to "http://sim.test/caps/update-appearance",
                                "SimulatorFeatures" to mapOf("CentralBakeVersion" to 1),
                            ),
                        ).toByteArray(),
                    )
                    url.startsWith("http://sim.test/ais/category/") && method == "POST" -> {
                        delay(20)
                        aisCalls.incrementAndGet()
                        val nextVer = cofVersionCounter.incrementAndGet()
                        HttpResponse(
                            200,
                            """{"_embedded":{"links":[{"item_id":"${UUID.randomUUID()}"}]},"_categories_versions":{"$cofId":$nextVer}}""".toByteArray(),
                        )
                    }
                    url == "http://sim.test/caps/update-appearance" && method == "POST" -> {
                        val parsed = Llsd.parseXml(body ?: ByteArray(0)).asLlsdMap()!!
                        val ver = (parsed["cof_version"] as Number).toInt()
                        bakeVersions += ver
                        HttpResponse(200, Llsd.toXml(mapOf("success" to true)).toByteArray())
                    }
                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL, appearanceBakeDebounceMs = 120L, appearanceBakeRetryBaseDelayMs = 10L)
            try {
                session.connect(buildLogin(sim, initialCofVersion = 20))
                eventually { session.appearanceBakeCoordinator.regionConfig.value.takeIf { it.isSsaEnabled } }
                sim.inject(
                    buildAgentWearablesUpdatePacket(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 1L,
                        wearables = listOf(Triple(shapeItemId, shapeAssetId, WearableType.SHAPE.code)),
                    ),
                )
                eventually { session.wornWearables.value[WearableType.SHAPE] }

                val shirt = InventoryItem(shirtItemId, clothingFolderId, "Shirt", 5, 18, "", shirtAssetId, flags = WearableType.SHIRT.code)
                val pants = InventoryItem(pantsItemId, clothingFolderId, "Pants", 5, 18, "", pantsAssetId, flags = WearableType.PANTS.code)
                val jacket = InventoryItem(jacketItemId, clothingFolderId, "Jacket", 5, 18, "", jacketAssetId, flags = WearableType.JACKET.code)

                session.wearItem(shirt)
                session.wearItem(pants)
                session.wearItem(jacket)

                eventually { bakeVersions.firstOrNull() }
                delay(200)
                assertEquals(3, aisCalls.get())
                assertEquals(listOf(23), bakeVersions.toList())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun versionMismatchAnd5xxTriggerCofRefreshAndBoundedRetry() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val currentVersion = AtomicInteger(5)
        val refreshCount = AtomicInteger(0)
        val postedVersions = CopyOnWriteArrayList<Int>()
        val attemptCounter = AtomicInteger(0)

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse =
                HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val parsed = Llsd.parseXml(body).asLlsdMap()!!
                val ver = (parsed["cof_version"] as Number).toInt()
                postedVersions += ver
                return when (attemptCounter.incrementAndGet()) {
                    1 -> HttpResponse(503, ByteArray(0))
                    2 -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("success" to false, "expected" to 8, "error" to "cof_version mismatch")).toByteArray(),
                    )
                    else -> HttpResponse(200, Llsd.toXml(mapOf("success" to true, "cof_version" to ver)).toByteArray())
                }
            }
        }

        val coordinator = AppearanceBakeCoordinator(
            http = http,
            scope = scope,
            cofVersionProvider = { currentVersion.get() },
            refreshCof = {
                val n = refreshCount.incrementAndGet()
                val updated = if (n == 1) 6 else 8
                currentVersion.set(updated)
                updated
            },
            sendLegacyAppearance = {},
            isConnected = { true },
            debounceMs = 10L,
            retryBaseDelayMs = 10L,
            maxRetries = 3,
        )
        try {
            coordinator.configureRegion("http://sim.test/caps/update-appearance", centralBakeVersion = 1)
            coordinator.requestSync(isRebake = false, immediate = true)
            eventually { postedVersions.takeIf { it.size == 3 } }
            assertEquals(listOf(5, 6, 8), postedVersions.toList())
            assertEquals(2, refreshCount.get())
        } finally {
            coordinator.onDisconnected()
            scope.cancel()
        }
    }

    @Test
    fun persistent5xxStopsAtBoundedMaxRetriesAndRegionSwitchCancelsInFlightRetry() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val region1Posts = AtomicInteger(0)
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse =
                HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                if (url == "http://region1.test/caps/update-appearance") {
                    region1Posts.incrementAndGet()
                }
                return HttpResponse(503, ByteArray(0))
            }
        }

        val bounded = AppearanceBakeCoordinator(
            http = http,
            scope = scope,
            cofVersionProvider = { 3 },
            refreshCof = { 3 },
            sendLegacyAppearance = {},
            isConnected = { true },
            debounceMs = 0L,
            retryBaseDelayMs = 10L,
            maxRetries = 2,
        )
        bounded.configureRegion("http://region1.test/caps/update-appearance", centralBakeVersion = 1)
        bounded.requestSync(isRebake = false, immediate = true)
        eventually { region1Posts.get().takeIf { it == 3 } }
        delay(80)
        assertEquals("Should stop after 1 initial + 2 retries", 3, region1Posts.get())

        // Now verify region switch cancels in-flight retry backoff before stale cap URL is hit again
        region1Posts.set(0)
        val slowRetry = AppearanceBakeCoordinator(
            http = http,
            scope = scope,
            cofVersionProvider = { 3 },
            refreshCof = { 3 },
            sendLegacyAppearance = {},
            isConnected = { true },
            debounceMs = 0L,
            retryBaseDelayMs = 300L,
            maxRetries = 3,
        )
        try {
            slowRetry.configureRegion("http://region1.test/caps/update-appearance", centralBakeVersion = 1)
            slowRetry.requestSync(isRebake = false, immediate = true)
            eventually { region1Posts.get().takeIf { it == 1 } }

            // Switch regions while retry backoff is sleeping
            slowRetry.onRegionChanging()
            slowRetry.configureRegion("http://region2.test/caps/update-appearance", centralBakeVersion = 1)
            delay(450)
            assertEquals("Stale region1 cap URL must never be retried after region switch", 1, region1Posts.get())
        } finally {
            bounded.onDisconnected()
            slowRetry.onDisconnected()
            scope.cancel()
        }
    }

    @Test
    fun nonSsaAndCentralBakeVersionZeroFallBackToLegacyUdpAndRebakePaths() = runBlocking {
        // 1. Region without UpdateAvatarAppearance cap -> legacy UDP AgentSetAppearance & rebake
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse =
                    HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when (url) {
                    "http://sim.test/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("FetchInventoryDescendents2" to "http://sim.test/inv")).toByteArray(),
                    )
                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL, appearanceBakeDebounceMs = 20L, appearanceBakeRetryBaseDelayMs = 10L)
            try {
                session.connect(buildLogin(sim))
                eventually { session.capabilities.value["FetchInventoryDescendents2"] }
                assertFalse(session.appearanceBakeCoordinator.isSsaEnabled)

                sim.received.clear()
                session.rebakeAvatarTextures()
                eventually { sim.received.firstOrNull { it == Msg.AgentSetAppearance } }
                assertTrue(sim.received.contains(Msg.AgentWearablesRequest))
                assertTrue(sim.received.contains(Msg.AgentSetAppearance))
            } finally {
                session.logout()
                scope.cancel()
            }
        }

        // 2. Region WITH UpdateAvatarAppearance cap, but CentralBakeVersion == 0 -> legacy UDP fallback
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val ssaPosts = AtomicInteger(0)
            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse =
                    HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when (url) {
                    "http://sim.test/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "UpdateAvatarAppearance" to "http://sim.test/caps/update-appearance",
                                "SimulatorFeatures" to mapOf("CentralBakeVersion" to 0),
                            ),
                        ).toByteArray(),
                    )
                    "http://sim.test/caps/update-appearance" -> {
                        ssaPosts.incrementAndGet()
                        HttpResponse(200, Llsd.toXml(mapOf("success" to true)).toByteArray())
                    }
                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL, appearanceBakeDebounceMs = 20L, appearanceBakeRetryBaseDelayMs = 10L)
            try {
                session.connect(buildLogin(sim))
                eventually { session.capabilities.value["UpdateAvatarAppearance"] }
                assertFalse(session.appearanceBakeCoordinator.isSsaEnabled)

                sim.received.clear()
                session.syncAppearanceToGrid()
                eventually { sim.received.firstOrNull { it == Msg.AgentSetAppearance } }
                assertEquals(0, ssaPosts.get())
            } finally {
                session.logout()
                scope.cancel()
            }
        }

        // 3. SSA-enabled region: rebakeAvatarTextures POSTs UpdateAvatarAppearance instead of legacy UDP
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val ssaVersions = CopyOnWriteArrayList<Int>()
            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse =
                    HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when (url) {
                    "http://sim.test/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "UpdateAvatarAppearance" to "http://sim.test/caps/update-appearance",
                                "SimulatorFeatures" to mapOf("CentralBakeVersion" to 1),
                            ),
                        ).toByteArray(),
                    )
                    "http://sim.test/caps/update-appearance" -> {
                        val parsed = Llsd.parseXml(body).asLlsdMap()!!
                        ssaVersions += (parsed["cof_version"] as Number).toInt()
                        HttpResponse(200, Llsd.toXml(mapOf("success" to true)).toByteArray())
                    }
                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL, appearanceBakeDebounceMs = 20L, appearanceBakeRetryBaseDelayMs = 10L)
            try {
                session.connect(buildLogin(sim, initialCofVersion = 9))
                eventually { session.appearanceBakeCoordinator.regionConfig.value.takeIf { it.isSsaEnabled } }

                sim.received.clear()
                session.rebakeAvatarTextures()
                eventually { ssaVersions.firstOrNull() }
                assertEquals(listOf(9), ssaVersions.toList())
                assertFalse(sim.received.contains(Msg.AgentSetAppearance))
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun udpCofFallbackRefreshesCofVersionBeforeUpdateAvatarAppearance() = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val invFetches = AtomicInteger(0)
            val ssaVersions = CopyOnWriteArrayList<Int>()
            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse =
                    HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when (url) {
                    "http://sim.test/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                // No InventoryAPIv3 -> UDP link fallback!
                                "FetchInventoryDescendents2" to "http://sim.test/inv",
                                "UpdateAvatarAppearance" to "http://sim.test/caps/update-appearance",
                                "SimulatorFeatures" to mapOf("CentralBakeVersion" to 1),
                            ),
                        ).toByteArray(),
                    )
                    "http://sim.test/inv" -> {
                        invFetches.incrementAndGet()
                        HttpResponse(
                            200,
                            Llsd.toXml(
                                mapOf(
                                    "folders" to listOf(
                                        mapOf(
                                            "folder_id" to cofId,
                                            "version" to 15,
                                            "categories" to emptyList<Any>(),
                                            "items" to emptyList<Any>(),
                                        ),
                                    ),
                                ),
                            ).toByteArray(),
                        )
                    }
                    "http://sim.test/caps/update-appearance" -> {
                        val parsed = Llsd.parseXml(body).asLlsdMap()!!
                        ssaVersions += (parsed["cof_version"] as Number).toInt()
                        HttpResponse(200, Llsd.toXml(mapOf("success" to true)).toByteArray())
                    }
                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL, appearanceBakeDebounceMs = 20L, appearanceBakeRetryBaseDelayMs = 10L)
            try {
                session.connect(buildLogin(sim, initialCofVersion = 14))
                eventually { session.appearanceBakeCoordinator.regionConfig.value.takeIf { it.isSsaEnabled } }
                sim.inject(
                    buildAgentWearablesUpdatePacket(
                        agentId = sim.agent,
                        sessionId = UUID.randomUUID(),
                        serialNum = 1L,
                        wearables = listOf(Triple(shapeItemId, shapeAssetId, WearableType.SHAPE.code)),
                    ),
                )
                eventually { session.wornWearables.value[WearableType.SHAPE] }

                val shirt = InventoryItem(shirtItemId, clothingFolderId, "UDP Shirt", 5, 18, "", shirtAssetId, flags = WearableType.SHIRT.code)
                assertTrue(session.wearItem(shirt))
                eventually { ssaVersions.firstOrNull() }
                assertTrue("COF should be refreshed via FetchInventoryDescendents2 after UDP link fallback", invFetches.get() >= 1)
                assertEquals(listOf(15), ssaVersions.toList())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun incomingAvatarAppearanceDropsStaleLowerCofVersionForSelfIdAndResetsOnTeardown() = runBlocking {
        val texNew = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000005")
        val texOld = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000003")
        val texEqual = UUID.fromString("cccccccc-0000-4000-8000-000000000005")
        val otherAvatar = UUID.fromString("dddddddd-0000-4000-8000-000000000001")

        // Direct SceneStore unit check
        val store = SceneStore()
        val selfUuid = UUID.randomUUID()
        assertTrue(store.applyAvatarAppearance(selfUuid, minimalTextureEntry(texNew), ByteArray(0), 1, 5, Vec3.ZERO, enforceMonotonicCofVersion = true))
        val revAfter5 = store.avatarAppearance(selfUuid)!!.revision
        assertFalse(store.applyAvatarAppearance(selfUuid, minimalTextureEntry(texOld), ByteArray(0), 1, 3, Vec3.ZERO, enforceMonotonicCofVersion = true))
        assertEquals(5, store.avatarAppearance(selfUuid)!!.cofVersion)
        assertEquals(texNew, store.avatarAppearance(selfUuid)!!.textures?.default?.textureId)
        assertEquals(revAfter5, store.avatarAppearance(selfUuid)!!.revision)

        // End-to-end ViewerSession Incoming.AvatarAppearance + disconnect watermark reset
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse =
                    HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))
            }
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(buildLogin(sim))
                val myId = session.selfId!!

                // 1. Apply cofVersion = 5
                sim.inject(buildAvatarAppearancePacket(myId, texNew, cofVersion = 5))
                eventually { session.scene.avatarAppearance(myId)?.takeIf { it.cofVersion == 5 } }
                val rev5 = session.scene.avatarAppearance(myId)!!.revision
                assertEquals(texNew, session.scene.avatarAppearance(myId)!!.textures?.default?.textureId)

                // 2. Out-of-order cofVersion = 3 must be dropped without rolling back textures
                sim.inject(buildAvatarAppearancePacket(myId, texOld, cofVersion = 3))
                delay(100)
                assertEquals(5, session.scene.avatarAppearance(myId)!!.cofVersion)
                assertEquals(texNew, session.scene.avatarAppearance(myId)!!.textures?.default?.textureId)
                assertEquals(rev5, session.scene.avatarAppearance(myId)!!.revision)

                // 3. Equal cofVersion = 5 must still be accepted
                sim.inject(buildAvatarAppearancePacket(myId, texEqual, cofVersion = 5))
                eventually { session.scene.avatarAppearance(myId)?.takeIf { it.textures?.default?.textureId == texEqual } }

                // 4. Non-self avatar with lower cofVersion is not blocked by self watermark
                sim.inject(buildAvatarAppearancePacket(otherAvatar, texNew, cofVersion = 4))
                eventually { session.scene.avatarAppearance(otherAvatar)?.takeIf { it.cofVersion == 4 } }
                sim.inject(buildAvatarAppearancePacket(otherAvatar, texOld, cofVersion = 2))
                eventually { session.scene.avatarAppearance(otherAvatar)?.takeIf { it.cofVersion == 2 } }

                // 5. Disconnect resets selfId cofVersion watermark so a new session accepts cofVersion = 1
                session.logout()
                eventually { session.state.value.takeIf { it == app.linkpoint.core.model.ConnectionState.DISCONNECTED } }
                session.connect(buildLogin(sim))
                sim.inject(buildAvatarAppearancePacket(myId, texOld, cofVersion = 1))
                val freshState = eventually { session.scene.avatarAppearance(myId)?.takeIf { it.cofVersion == 1 } }
                assertNotNull(freshState)
                assertEquals(texOld, freshState.textures?.default?.textureId)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
