package app.linkpoint.core

import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.tools.LandmarkParser
import app.linkpoint.core.tools.MapTiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class LandmarkResolutionTest {

    private fun mapBlockReplyPacket(agentId: UUID, blocks: List<MapBlockInfo>): Outgoing {
        val w = WireWriter().uuid(agentId).u32(0).u8(blocks.size)
        for (b in blocks) {
            w.u16(b.x)
                .u16(b.y)
                .str1(b.name)
                .u8(b.access)
                .u32(b.regionFlags)
                .u8(b.waterHeight)
                .u8(b.agents)
                .uuid(b.mapImageId)
        }
        return Outgoing(Msg.MapBlockReply, w.toByteArray(), true)
    }

    private fun makeLogin(sim: FakeSim, folders: List<InventoryFolder> = emptyList(), rootId: UUID? = null): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = UUID.randomUUID().toString(),
        circuitCode = 101,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "",
        firstName = "Landmark",
        lastName = "Tester",
        regionX = 256_000,
        regionY = 256_256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId?.toString(),
        mfaHash = null,
        raw = emptyMap(),
        inventorySkeleton = folders,
    )

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionCapabilities(session: ViewerSession, caps: Map<String, String>) {
        val field = ViewerSession::class.java.getDeclaredField("_capabilities")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<Map<String, String>>).value = caps
    }

    @Test
    fun landmarkParserDecodesValidPayloadAndClampsCoordinates() {
        val regionId = UUID.randomUUID()
        val handle = MapTiles.regionHandle(1000, 1001)
        val raw = """
            Landmark version 2
            region_id $regionId
            local_pos 128.6 95.2 24.4
            region_handle $handle
        """.trimIndent()

        val parsed = LandmarkParser.parse(raw)
        assertNotNull(parsed)
        assertEquals(regionId, parsed!!.regionId)
        assertEquals(1000, parsed.gridX)
        assertEquals(1001, parsed.gridY)
        assertEquals(129, parsed.localX)
        assertEquals(95, parsed.localY)
        assertEquals(24, parsed.localZ)
        assertEquals(handle, parsed.regionHandle)

        val clamped = LandmarkParser.parse(
            """
            Landmark version 2
            local_pos -10.0 999.0 9000.0
            region_handle $handle
            """.trimIndent(),
        )
        assertNotNull(clamped)
        assertEquals(0, clamped!!.localX)
        assertEquals(255, clamped.localY)
        assertEquals(4095, clamped.localZ)
    }

    @Test
    fun landmarkParserRejectsMissingOrZeroRegionHandle() {
        assertNull(LandmarkParser.parse(""))
        assertNull(LandmarkParser.parse("Landmark version 2\nlocal_pos 128 128 30"))
        assertNull(LandmarkParser.parse("Landmark version 2\nregion_handle 0\nlocal_pos 128 128 30"))
        assertNull(LandmarkParser.parse("not a landmark"))
    }

    @Test
    fun sessionResolvesFavoritesAndUpdatesOnAddRenameAndRemove() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val rootId = UUID.randomUUID()
        val favId = UUID.randomUUID()
        val item1Id = UUID.randomUUID()
        val asset1Id = UUID.randomUUID()
        val item2Id = UUID.randomUUID()
        val asset2Id = UUID.randomUUID()
        val ahernHandle = MapTiles.regionHandle(1000, 1000)
        val cordovaHandle = MapTiles.regionHandle(1001, 1002)

        val requestedUrls = java.util.concurrent.CopyOnWriteArrayList<String>()
        val http = FakeHttp { url, _ ->
            requestedUrls += url
            when {
                url.contains("landmark_id=$asset1Id") -> HttpResponse(
                    200,
                    "Landmark version 2\nlocal_pos 128.0 128.0 30.0\nregion_handle $ahernHandle".toByteArray(),
                )

                url.contains("landmark_id=$asset2Id") -> HttpResponse(
                    200,
                    "Landmark version 2\nlocal_pos 110.2 120.4 26.0\nregion_handle $cordovaHandle".toByteArray(),
                )

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val folders = listOf(
                InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", 8, 1),
                InventoryFolder(favId, rootId, "Favorites", ViewerSession.FT_FAVORITES, 1),
            )
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            session.connect(makeLogin(sim, folders = folders, rootId = rootId))
            setSessionCapabilities(session, mapOf("ViewerAsset" to "https://sim.example/cap/viewer_asset"))

            // Seed MapBlocks so Ahern and Cordova resolve cleanly.
            sim.inject(
                mapBlockReplyPacket(
                    sim.agent,
                    listOf(
                        MapBlockInfo(1000, 1000, "Ahern", 13, 0L, 20, 5, Messages.NULL_UUID),
                        MapBlockInfo(1001, 1002, "Cordova", 13, 0L, 20, 3, Messages.NULL_UUID),
                    ),
                ),
            )
            delay(50)

            // 1. Initial load with 1 favorite.
            val lm1 = InventoryItem(item1Id, favId, "Ahern Welcome Hub", description = "", assetType = 3, invType = 3, assetId = asset1Id)
            setSessionInventory(
                session,
                InventoryState(
                    rootId = rootId,
                    folders = folders.associateBy { it.id },
                    items = mapOf(favId to listOf(lm1)),
                    loaded = setOf(rootId, favId),
                ),
            )

            val deadline1 = System.currentTimeMillis() + 3_000L
            while (System.currentTimeMillis() < deadline1 && session.resolvedFavoriteLandmarks.value.items.size != 1) {
                delay(20)
            }
            val snap1 = session.resolvedFavoriteLandmarks.value
            assertTrue(snap1.loaded)
            assertEquals(1, snap1.items.size)
            assertEquals("Ahern Welcome Hub", snap1.items[0].name)
            assertEquals("uri:Ahern&128&128&30", LoginClient.normalizeStart(snap1.items[0].toStartLocationUri()))
            assertTrue(
                "Expected ViewerAsset landmark_id query param",
                requestedUrls.any { it.contains("landmark_id=$asset1Id") },
            )

            // 2. Rename lm1 and add lm2.
            val lm1Renamed = lm1.copy(name = "Ahern Plaza")
            val lm2 = InventoryItem(item2Id, favId, "Sandbox Cordova", description = "", assetType = 3, invType = 3, assetId = asset2Id)
            setSessionInventory(
                session,
                InventoryState(
                    rootId = rootId,
                    folders = folders.associateBy { it.id },
                    items = mapOf(favId to listOf(lm1Renamed, lm2)),
                    loaded = setOf(rootId, favId),
                ),
            )
            val deadline2 = System.currentTimeMillis() + 3_000L
            while (System.currentTimeMillis() < deadline2 && session.resolvedFavoriteLandmarks.value.items.size != 2) {
                delay(20)
            }
            val snap2 = session.resolvedFavoriteLandmarks.value
            assertTrue(snap2.loaded)
            assertEquals(listOf("Ahern Plaza", "Sandbox Cordova"), snap2.items.map { it.name })
            assertEquals("uri:Cordova&110&120&26", snap2.items[1].toStartLocationUri())

            // 3. Remove all favorites -> cache updates to empty list with loaded = true.
            setSessionInventory(
                session,
                InventoryState(
                    rootId = rootId,
                    folders = folders.associateBy { it.id },
                    items = mapOf(favId to emptyList()),
                    loaded = setOf(rootId, favId),
                ),
            )
            val deadline3 = System.currentTimeMillis() + 3_000L
            while (System.currentTimeMillis() < deadline3 && session.resolvedFavoriteLandmarks.value.items.isNotEmpty()) {
                delay(20)
            }
            val snap3 = session.resolvedFavoriteLandmarks.value
            assertTrue(snap3.loaded)
            assertTrue(snap3.items.isEmpty())

            session.logout()
        }
        scope.cancel()
    }

    @Test
    fun sessionSkipsUnresolvedLandmarksGracefullyWhenViewerAssetMissingOrFails() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val rootId = UUID.randomUUID()
        val favId = UUID.randomUUID()
        val goodAssetId = UUID.randomUUID()
        val missingAssetId = UUID.randomUUID()
        val ahernHandle = MapTiles.regionHandle(1000, 1000)

        val http = FakeHttp { url, _ ->
            if (url.contains("landmark_id=$goodAssetId")) {
                HttpResponse(200, "Landmark version 2\nlocal_pos 100 200 25\nregion_handle $ahernHandle".toByteArray())
            } else {
                HttpResponse(404, ByteArray(0))
            }
        }

        FakeSim().use { sim ->
            val folders = listOf(
                InventoryFolder(rootId, Messages.NULL_UUID, "My Inventory", 8, 1),
                InventoryFolder(favId, rootId, "Favorites", ViewerSession.FT_FAVORITES, 1),
            )
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            session.connect(makeLogin(sim, folders = folders, rootId = rootId))
            sim.inject(
                mapBlockReplyPacket(
                    sim.agent,
                    listOf(MapBlockInfo(1000, 1000, "Ahern", 13, 0L, 20, 5, Messages.NULL_UUID)),
                ),
            )
            delay(40)

            val goodLm = InventoryItem(UUID.randomUUID(), favId, "Good Spot", description = "", assetType = 3, invType = 3, assetId = goodAssetId)
            val brokenLm = InventoryItem(UUID.randomUUID(), favId, "Broken Spot", description = "", assetType = 3, invType = 3, assetId = missingAssetId)

            // Without ViewerAsset capability, nothing crashes and loaded stays false so prior cache isn't wiped.
            setSessionInventory(
                session,
                InventoryState(
                    rootId = rootId,
                    folders = folders.associateBy { it.id },
                    items = mapOf(favId to listOf(goodLm, brokenLm)),
                    loaded = setOf(rootId, favId),
                ),
            )
            delay(150)
            assertFalse(session.resolvedFavoriteLandmarks.value.loaded)
            assertTrue(session.resolvedFavoriteLandmarks.value.items.isEmpty())

            // Once ViewerAsset arrives, the good landmark resolves while the 404 landmark is skipped cleanly.
            setSessionCapabilities(session, mapOf("ViewerAsset" to "https://sim.example/cap/viewer_asset"))
            val deadline = System.currentTimeMillis() + 3_000L
            while (System.currentTimeMillis() < deadline && session.resolvedFavoriteLandmarks.value.items.isEmpty()) {
                delay(20)
            }
            val snap = session.resolvedFavoriteLandmarks.value
            assertTrue(snap.loaded)
            assertEquals(1, snap.items.size)
            assertEquals("Good Spot", snap.items[0].name)
            assertEquals("uri:Ahern&100&200&25", snap.items[0].toStartLocationUri())

            session.logout()
        }
        scope.cancel()
    }
}
