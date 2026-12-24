package app.linkpoint.core

import app.linkpoint.core.login.Buddy
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.FriendRights
import app.linkpoint.core.model.TrackedFriendLocation
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.tools.MapTiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class FindAgentFriendMapTrackingTest {
    private val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }

    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun login(sim: FakeSim, buddies: List<Buddy> = emptyList()) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 99,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "",
        firstName = "Test",
        lastName = "Resident",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = buddies,
        inventoryRootId = null,
        mfaHash = null,
        raw = emptyMap(),
    )

    @Test
    fun findAgentRequestWireEncodingMatchesMessageTemplate() {
        val hunter = UUID.randomUUID()
        val prey = UUID.randomUUID()

        val outgoing = Messages.findAgent(hunter, prey)
        assertEquals((0xFFFF0000L or 256L).toInt(), Msg.FindAgent)
        assertEquals(Msg.FindAgent, outgoing.id)
        assertTrue(outgoing.reliable)
        assertFalse(outgoing.zeroCoded)

        val reader = WireReader(outgoing.body)
        assertEquals(hunter, reader.uuid())
        assertEquals(prey, reader.uuid())
        assertEquals(0L, reader.u32()) // SpaceIP
        assertEquals(1, reader.u8()) // LocationBlock count
        assertEquals(0.0, reader.f64(), 0.0)
        assertEquals(0.0, reader.f64(), 0.0)
        assertEquals(0, reader.remaining)

        val encoded = PacketCodec.encode(1, PacketFlags.RELIABLE, outgoing.id, outgoing.body)
        val decoded = PacketCodec.decode(encoded)
        assertEquals(Msg.FindAgent, decoded.messageId)
        val parsed = Messages.parse(decoded.messageId, decoded.body) as Incoming.FindAgent
        assertEquals(hunter, parsed.hunterId)
        assertEquals(prey, parsed.preyId)
        assertEquals(0.0, parsed.globalX, 0.0)
        assertEquals(0.0, parsed.globalY, 0.0)
    }

    @Test
    fun findAgentReplyDecodesCoordinatesAndHandlesZeroOrEmptyBlocks() {
        val hunter = UUID.randomUUID()
        val prey = UUID.randomUUID()

        val locatedBody = WireWriter()
            .uuid(hunter)
            .uuid(prey)
            .u32(0x7F000001L)
            .u8(1)
            .f64(256_128.5)
            .f64(512_064.25)
            .toByteArray()
        val located = Messages.parse(Msg.FindAgent, locatedBody) as Incoming.FindAgent
        assertEquals(hunter, located.hunterId)
        assertEquals(prey, located.preyId)
        assertEquals(256_128.5, located.globalX, 0.0001)
        assertEquals(512_064.25, located.globalY, 0.0001)

        val emptyBlockBody = WireWriter()
            .uuid(hunter)
            .uuid(prey)
            .u32(0L)
            .u8(0)
            .toByteArray()
        val emptyParsed = Messages.parse(Msg.FindAgent, emptyBlockBody) as Incoming.FindAgent
        assertEquals(0.0, emptyParsed.globalX, 0.0)
        assertEquals(0.0, emptyParsed.globalY, 0.0)
    }

    @Test
    fun globalToRegionConversionAndZeroCoordinateOfflineHandling() {
        val friendId = UUID.randomUUID()

        val located = TrackedFriendLocation.fromFindAgentReply(
            friendId = friendId,
            friendName = "Ada Resident",
            globalX = 256_128.0,
            globalY = 512_064.5,
            updatedAtMs = 1234L,
        )
        assertEquals(TrackedFriendLocation.Status.LOCATED, located.status)
        assertEquals(1000, located.gridX)
        assertEquals(2000, located.gridY)
        assertEquals(128f, located.localX, 0.01f)
        assertEquals(64.5f, located.localY, 0.01f)
        assertEquals(MapTiles.regionHandle(1000, 2000), located.regionHandle)

        val edgeClamped = TrackedFriendLocation.fromFindAgentReply(
            friendId = friendId,
            friendName = "Ada Resident",
            globalX = 256_000.0,
            globalY = 256_255.9,
        )
        assertEquals(TrackedFriendLocation.Status.LOCATED, edgeClamped.status)
        assertEquals(1000, edgeClamped.gridX)
        assertEquals(1000, edgeClamped.gridY)
        assertEquals(1f, edgeClamped.localX, 0.01f)
        assertEquals(254f, edgeClamped.localY, 0.01f)

        val offlineZero = TrackedFriendLocation.fromFindAgentReply(
            friendId = friendId,
            friendName = "Ada Resident",
            globalX = 0.0,
            globalY = 0.0,
        )
        assertEquals(TrackedFriendLocation.Status.UNAVAILABLE, offlineZero.status)
        assertEquals(0, offlineZero.gridX)
        assertEquals(0, offlineZero.gridY)
        assertEquals(0L, offlineZero.regionHandle)

        val invalidNan = TrackedFriendLocation.fromFindAgentReply(
            friendId = friendId,
            friendName = "Ada Resident",
            globalX = Double.NaN,
            globalY = 256_128.0,
        )
        assertEquals(TrackedFriendLocation.Status.UNAVAILABLE, invalidNan.status)

        val negative = TrackedFriendLocation.fromFindAgentReply(
            friendId = friendId,
            friendName = "Ada Resident",
            globalX = -10.0,
            globalY = 256_128.0,
        )
        assertEquals(TrackedFriendLocation.Status.UNAVAILABLE, negative.status)
    }

    @Test
    fun sessionFindFriendOnMapSendsPacketAndHandlesLocatedAndZeroReplies() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val friendId = sim.friend
            val session = ViewerSession(noHttp, sc, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            session.connect(
                login(
                    sim,
                    buddies = listOf(Buddy(friendId.toString(), FriendRights.ONLINE, FriendRights.ONLINE or FriendRights.MAP)),
                ),
            )

            // Wait for friend name resolution from FakeSim
            val _ = session.friends.awaitStateValue(what = "friend entry") { friends ->
                friends.firstOrNull { it.id == friendId }
            }

            session.findFriendOnMap(friendId)
            val searching = session.trackedFriendLocation.value
            assertNotNull(searching)
            assertEquals(friendId, searching!!.friendId)
            assertEquals(TrackedFriendLocation.Status.SEARCHING, searching.status)

            val sentBody = sim.awaitPacket(Msg.FindAgent)
            val sentParsed = Messages.parse(Msg.FindAgent, sentBody) as Incoming.FindAgent
            assertEquals(sim.agent, sentParsed.hunterId)
            assertEquals(friendId, sentParsed.preyId)

            // Simulator replies with friend's global coordinates in region (1002, 1003) at (90, 140)
            sim.inject(
                Outgoing(
                    Msg.FindAgent,
                    WireWriter()
                        .uuid(sim.agent)
                        .uuid(friendId)
                        .u32(0L)
                        .u8(1)
                        .f64(1002.0 * 256.0 + 90.0)
                        .f64(1003.0 * 256.0 + 140.0)
                        .toByteArray(),
                    reliable = true,
                ),
            )

            val located = session.trackedFriendLocation.awaitStateValue(what = "located friend") {
                it?.takeIf { loc -> loc.status == TrackedFriendLocation.Status.LOCATED }
            }
            assertEquals(friendId, located.friendId)
            assertEquals(1002, located.gridX)
            assertEquals(1003, located.gridY)
            assertEquals(90f, located.localX, 0.01f)
            assertEquals(140f, located.localY, 0.01f)
            assertEquals(MapTiles.regionHandle(1002, 1003), located.regionHandle)

            // Simulator replies with (0.0, 0.0) after friend goes offline or revokes map rights
            sim.inject(
                Outgoing(
                    Msg.FindAgent,
                    WireWriter()
                        .uuid(sim.agent)
                        .uuid(friendId)
                        .u32(0L)
                        .u8(1)
                        .f64(0.0)
                        .f64(0.0)
                        .toByteArray(),
                    reliable = true,
                ),
            )

            val unavailable = session.trackedFriendLocation.awaitStateValue(what = "unavailable friend") {
                it?.takeIf { loc -> loc.status == TrackedFriendLocation.Status.UNAVAILABLE }
            }
            assertEquals(friendId, unavailable.friendId)
            assertEquals(0L, unavailable.regionHandle)

            session.clearTrackedFriendLocation()
            assertNull(session.trackedFriendLocation.value)

            session.logout()
            sc.cancel()
        }
    }

    @Test
    fun friendLocationsCacheUpdatesPrunesOnOfflineRevocationDisconnectAndEnforcesCap() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val friendA = sim.friend
            val friendB = UUID.randomUUID()
            val friendC = UUID.randomUUID()
            val session = ViewerSession(noHttp, sc, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            session.maxFriendLocationCacheEntries = 2
            session.connect(
                login(
                    sim,
                    buddies = listOf(
                        Buddy(friendA.toString(), FriendRights.ONLINE, FriendRights.ONLINE or FriendRights.MAP),
                        Buddy(friendB.toString(), FriendRights.ONLINE, FriendRights.ONLINE or FriendRights.MAP),
                        Buddy(friendC.toString(), FriendRights.ONLINE, FriendRights.ONLINE or FriendRights.MAP),
                    ),
                ),
            )

            // Mark all three friends online
            sim.inject(
                Outgoing(
                    Msg.OnlineNotification,
                    WireWriter().u8(3).uuid(friendA).uuid(friendB).uuid(friendC).toByteArray(),
                    reliable = true,
                ),
            )
            val _ = session.friends.awaitStateValue(what = "three online friends") { list ->
                list.takeIf { friends -> friends.count { it.online == true } == 3 }
            }

            // Inject FindAgent replies for friendA and friendB without setting trackedFriendLocation
            fun injectFindAgent(preyId: UUID, gridX: Int, gridY: Int, localX: Double, localY: Double) {
                sim.inject(
                    Outgoing(
                        Msg.FindAgent,
                        WireWriter()
                            .uuid(sim.agent)
                            .uuid(preyId)
                            .u32(0L)
                            .u8(1)
                            .f64(gridX * 256.0 + localX)
                            .f64(gridY * 256.0 + localY)
                            .toByteArray(),
                        reliable = true,
                    ),
                )
            }

            injectFindAgent(friendA, 1001, 1002, 50.0, 60.0)
            val afterA = session.friendLocations.awaitStateValue(what = "friendA cached") { map ->
                map[friendA]
            }
            assertEquals(1001, afterA.gridX)
            assertEquals(1002, afterA.gridY)
            assertNull("Background FindAgent reply must not hijack trackedFriendLocation", session.trackedFriendLocation.value)

            injectFindAgent(friendB, 1003, 1004, 70.0, 80.0)
            val _ = session.friendLocations.awaitStateValue(what = "friendB cached") { map ->
                map[friendB]
            }
            assertEquals(2, session.friendLocations.value.size)

            // Adding friendC evicts eldest (friendA) due to maxFriendLocationCacheEntries = 2
            injectFindAgent(friendC, 1005, 1006, 90.0, 100.0)
            val afterC = session.friendLocations.awaitStateValue(what = "friendC cached") { map ->
                map.takeIf { it.containsKey(friendC) }
            }
            assertEquals(2, afterC.size)
            assertFalse("LRU cap must evict friendA", afterC.containsKey(friendA))
            assertTrue(afterC.containsKey(friendB))
            assertTrue(afterC.containsKey(friendC))

            // Offline notification prunes friendB
            sim.inject(
                Outgoing(
                    Msg.OfflineNotification,
                    WireWriter().u8(1).uuid(friendB).toByteArray(),
                    reliable = true,
                ),
            )
            val afterOffline = session.friendLocations.awaitStateValue(what = "friendB pruned on offline") { map ->
                map.takeIf { !it.containsKey(friendB) }
            }
            assertFalse(afterOffline.containsKey(friendB))
            assertTrue(afterOffline.containsKey(friendC))

            // Revoking FriendRights.MAP prunes friendC
            sim.inject(
                Outgoing(
                    Msg.ChangeUserRights,
                    WireWriter()
                        .uuid(friendC)
                        .u8(1)
                        .uuid(sim.agent)
                        .s32(FriendRights.ONLINE)
                        .toByteArray(),
                    reliable = true,
                ),
            )
            val afterRevoke = session.friendLocations.awaitStateValue(what = "friendC pruned on MAP revoke") { map ->
                map.takeIf { !it.containsKey(friendC) }
            }
            assertTrue(afterRevoke.isEmpty())

            // Re-cache friendA and verify logout clears cache
            injectFindAgent(friendA, 1010, 1020, 12.0, 34.0)
            val _ = session.friendLocations.awaitStateValue(what = "friendA re-cached") { map ->
                map[friendA]
            }

            session.logout()
            assertTrue("Logout must clear friendLocations cache", session.friendLocations.value.isEmpty())
            sc.cancel()
        }
    }

    @Test
    fun requestFriendLocationsEnforcesEligibilityBatchCapIntervalAndTtl() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            var nowMs = 10_000L
            val f1 = UUID.randomUUID()
            val f2 = UUID.randomUUID()
            val f3 = UUID.randomUUID()
            val f4 = UUID.randomUUID()
            val f5 = UUID.randomUUID()
            val noMapFriend = UUID.randomUUID()
            val offlineFriend = UUID.randomUUID()

            val session = ViewerSession(
                noHttp,
                sc,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                monotonicClock = { nowMs },
            )
            // Disconnected call must send 0 packets
            assertEquals(0, session.requestFriendLocations(listOf(f1, f2)))

            session.connect(
                login(
                    sim,
                    buddies = listOf(
                        Buddy(f1.toString(), FriendRights.ONLINE, FriendRights.ONLINE or FriendRights.MAP),
                        Buddy(f2.toString(), FriendRights.ONLINE, FriendRights.ONLINE or FriendRights.MAP),
                        Buddy(f3.toString(), FriendRights.ONLINE, FriendRights.ONLINE or FriendRights.MAP),
                        Buddy(f4.toString(), FriendRights.ONLINE, FriendRights.ONLINE or FriendRights.MAP),
                        Buddy(f5.toString(), FriendRights.ONLINE, FriendRights.ONLINE or FriendRights.MAP),
                        Buddy(noMapFriend.toString(), FriendRights.ONLINE, FriendRights.ONLINE),
                        Buddy(offlineFriend.toString(), FriendRights.ONLINE, FriendRights.ONLINE or FriendRights.MAP),
                    ),
                ),
            )

            sim.inject(
                Outgoing(
                    Msg.OnlineNotification,
                    WireWriter()
                        .u8(6)
                        .uuid(f1)
                        .uuid(f2)
                        .uuid(f3)
                        .uuid(f4)
                        .uuid(f5)
                        .uuid(noMapFriend)
                        .toByteArray(),
                    reliable = true,
                ),
            )
            val _ = session.friends.awaitStateValue(what = "six online friends") { list ->
                list.takeIf { friends -> friends.count { it.online == true } == 6 }
            }

            val allCandidates = listOf(sim.agent, offlineFriend, noMapFriend, f1, f2, f3, f4, f5, f1)

            // First batch caps at AUTO_FIND_AGENT_MAX_BATCH_SIZE (4), skipping self, offline, and non-MAP
            assertEquals(ViewerSession.AUTO_FIND_AGENT_MAX_BATCH_SIZE, session.requestFriendLocations(allCandidates))
            for (expectedPrey in listOf(f1, f2, f3, f4)) {
                val _ = sim.awaitPacketMatching(what = "FindAgent for $expectedPrey") { (msgId, body) ->
                    msgId == Msg.FindAgent && (Messages.parse(Msg.FindAgent, body) as Incoming.FindAgent).preyId == expectedPrey
                }
            }

            // Immediate retry within batch interval is throttled to 0
            assertEquals(0, session.requestFriendLocations(allCandidates))

            // Advance past batch interval (but within per-friend TTL): only f5 is sent
            nowMs += ViewerSession.AUTO_FIND_AGENT_MIN_BATCH_INTERVAL_MS
            assertEquals(1, session.requestFriendLocations(allCandidates))
            val _ = sim.awaitPacketMatching(what = "FindAgent for $f5") { (msgId, body) ->
                msgId == Msg.FindAgent && (Messages.parse(Msg.FindAgent, body) as Incoming.FindAgent).preyId == f5
            }

            // Advance past batch interval again (still within 30s TTL): 0 sent because all 5 are fresh
            nowMs += ViewerSession.AUTO_FIND_AGENT_MIN_BATCH_INTERVAL_MS
            assertEquals(0, session.requestFriendLocations(allCandidates))

            // Advance past per-friend staleness TTL: first 4 friends become eligible again
            nowMs += ViewerSession.FRIEND_LOCATION_STALE_TTL_MS
            assertEquals(ViewerSession.AUTO_FIND_AGENT_MAX_BATCH_SIZE, session.requestFriendLocations(allCandidates))

            session.logout()
            sc.cancel()
        }
    }
}
