package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireWriter
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class RegionTrackerLookupTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

    private fun sentinelBlock() = MapBlockInfo(
        x = 0,
        y = 0,
        name = "",
        access = 255,
        regionFlags = 0L,
        waterHeight = 0,
        agents = 0,
        mapImageId = Messages.NULL_UUID,
    )

    private fun fakeHttp() = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }

    private fun makeLogin(sim: FakeSim): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = UUID.randomUUID().toString(),
        circuitCode = 101,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "",
        firstName = "Tracker",
        lastName = "Tester",
        regionX = 256_000,
        regionY = 256_256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        mfaHash = null,
        raw = emptyMap(),
        inventorySkeleton = emptyList(),
    )

    @Test
    fun queryTrackedRegionByNameIfIdleReturnsOnlineAndOfflineBlocks() = runBlocking {
        val scope = liveIoTestScope()
        FakeSim().use { sim ->
            val session = ViewerSession(fakeHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            session.connect(makeLogin(sim))

            // 1. Online region with agents & Moderate rating (access=21)
            val onlineDeferred = async { session.queryTrackedRegionByNameIfIdle("Bellisseria Fairgrounds", timeoutMs = 4_000L) }
            val _ = sim.awaitPacket(Msg.MapNameRequest)
            sim.inject(
                mapBlockReplyPacket(
                    sim.agent,
                    listOf(
                        MapBlockInfo(1010, 1020, "Bellisseria Fairgrounds", access = 21, regionFlags = 0L, waterHeight = 20, agents = 24, mapImageId = Messages.NULL_UUID),
                        sentinelBlock(),
                    ),
                ),
            )
            val onlineResult = onlineDeferred.await()
            assertTrue("Expected Found for online region, got $onlineResult", onlineResult is RegionTrackerLookupResult.Found)
            val onlineBlock = (onlineResult as RegionTrackerLookupResult.Found).block
            assertEquals("Bellisseria Fairgrounds", onlineBlock.name)
            assertEquals(21, onlineBlock.access)
            assertEquals(24, onlineBlock.agents)

            // 2. Offline region (access=254)
            val offlineDeferred = async { session.queryTrackedRegionByNameIfIdle("Ahern", timeoutMs = 4_000L) }
            delay(30)
            sim.inject(
                mapBlockReplyPacket(
                    sim.agent,
                    listOf(
                        MapBlockInfo(1000, 1000, "Ahern", access = 254, regionFlags = 0L, waterHeight = 20, agents = 0, mapImageId = Messages.NULL_UUID),
                        sentinelBlock(),
                    ),
                ),
            )
            val offlineResult = offlineDeferred.await()
            assertTrue("Expected Found(access=254) for offline region, got $offlineResult", offlineResult is RegionTrackerLookupResult.Found)
            assertEquals(254, (offlineResult as RegionTrackerLookupResult.Found).block.access)

            // 3. No matching reply before sentinel -> NotFound
            val missingDeferred = async { session.queryTrackedRegionByNameIfIdle("GhostRegion", timeoutMs = 4_000L) }
            delay(30)
            sim.inject(mapBlockReplyPacket(sim.agent, listOf(sentinelBlock())))
            assertEquals(RegionTrackerLookupResult.NotFound, missingDeferred.await())

            session.logout()
        }
        scope.cancel()
    }

    @Test
    fun queryTrackedRegionByNameIfIdleYieldsWhenWorldMapSearchOrTeleportIsBusy() = runBlocking {
        val scope = liveIoTestScope()
        FakeSim().use { sim ->
            val session = ViewerSession(fakeHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            session.connect(makeLogin(sim))

            // Start a World Map search and keep it in flight.
            val userSearch = async { session.searchRegionsByName("Caledon", timeoutMs = 4_000L) }
            val _ = sim.awaitPacket(Msg.MapNameRequest)

            // Tracker lookup must immediately yield without cancelling the user search.
            val yieldedDuringSearch = session.queryTrackedRegionByNameIfIdle("Ahern", timeoutMs = 1_000L)
            assertEquals(RegionTrackerLookupResult.Yielded, yieldedDuringSearch)

            // Complete the user search and confirm its results are intact.
            sim.inject(
                mapBlockReplyPacket(
                    sim.agent,
                    listOf(
                        MapBlockInfo(1005, 1005, "Caledon Oxbridge", access = 13, regionFlags = 0L, waterHeight = 20, agents = 38, mapImageId = Messages.NULL_UUID),
                        sentinelBlock(),
                    ),
                ),
            )
            val userResults = userSearch.await()
            assertEquals(listOf("Caledon Oxbridge"), userResults.map { it.name })

            // Simulate an in-flight teleport MapNameRequest target.
            session.pendingMapNameTarget = "Ahern"
            val yieldedDuringTp = session.queryTrackedRegionByNameIfIdle("London City", timeoutMs = 1_000L)
            assertEquals(RegionTrackerLookupResult.Yielded, yieldedDuringTp)
            session.pendingMapNameTarget = null

            // Start a tracker lookup, then preempt it with a World Map search:
            // tracker must return Yielded (not NotFound), and World Map search must succeed.
            val trackerDeferred = async { session.queryTrackedRegionByNameIfIdle("London City", timeoutMs = 4_000L) }
            delay(40)
            val preemptingSearch = async { session.searchRegionsByName("Morris", timeoutMs = 4_000L) }
            delay(40)
            sim.inject(
                mapBlockReplyPacket(
                    sim.agent,
                    listOf(
                        MapBlockInfo(999, 999, "Morris", access = 13, regionFlags = 0L, waterHeight = 20, agents = 7, mapImageId = Messages.NULL_UUID),
                        sentinelBlock(),
                    ),
                ),
            )
            assertEquals(RegionTrackerLookupResult.Yielded, trackerDeferred.await())
            assertEquals(listOf("Morris"), preemptingSearch.await().map { it.name })

            session.logout()
        }
        scope.cancel()
    }
}
