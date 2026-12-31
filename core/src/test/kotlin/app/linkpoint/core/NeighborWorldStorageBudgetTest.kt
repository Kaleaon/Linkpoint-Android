package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.terrain.TerrainPatch
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

class NeighborWorldStorageBudgetTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val loopback = byteArrayOf(127, 0, 0, 1)

    private fun handleOf(gridX: Int, gridY: Int): Long = (gridX.toLong() * 256L shl 32) or (gridY.toLong() * 256L)

    private fun handleBytes(handle: Long): ByteArray = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(handle).array()

    private fun loginResult(sim: FakeSim, seed: String) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 99,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = seed,
        firstName = "Test",
        lastName = "Resident",
        regionX = sim.gridX * 256,
        regionY = sim.gridY * 256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun eightNeighborHandles(rootGridX: Int = 1000, rootGridY: Int = 1000): List<Long> = listOf(
        handleOf(rootGridX + 1, rootGridY), // EAST
        handleOf(rootGridX - 1, rootGridY), // WEST
        handleOf(rootGridX, rootGridY + 1), // NORTH
        handleOf(rootGridX, rootGridY - 1), // SOUTH
        handleOf(rootGridX + 1, rootGridY + 1), // NORTH_EAST
        handleOf(rootGridX - 1, rootGridY + 1), // NORTH_WEST
        handleOf(rootGridX + 1, rootGridY - 1), // SOUTH_EAST
        handleOf(rootGridX - 1, rootGridY - 1), // SOUTH_WEST
    )

    private fun populateEntry(entry: RegionWorldEntry, primCount: Int = 3, withCoarse: Boolean = true) {
        val scene = entry.getOrCreateScene()
        for (i in 1..primCount) {
            scene.putObject(
                SimObject(
                    localId = i.toLong(),
                    fullId = UUID.randomUUID(),
                    pcode = PCode.PRIM,
                    position = Vec3(10f + i, 20f, 25f),
                    rotation = Quat.IDENTITY,
                    scale = Vec3(1f, 1f, 1f),
                ),
            )
        }
        entry.getOrCreateHeightmap().put(TerrainPatch(x = 0, y = 0, heights = FloatArray(16 * 16) { 25f }))
        if (withCoarse) {
            entry.coarseLocations = Incoming.CoarseLocations(
                locations = listOf(intArrayOf(40, 60, 10)),
                youIndex = -1,
                ids = listOf(UUID.randomUUID()),
            )
        }
    }

    private fun cachedObjectUpdatePacket(regionHandle: Long, localIds: List<Long>): Outgoing {
        val body = WireWriter().apply {
            u64(regionHandle)
            u16(0)
            u8(localIds.size)
            for (id in localIds) {
                u32(id)
                u32(12345L)
                u32(0L)
            }
        }.toByteArray()
        return Outgoing(Msg.ObjectUpdateCached, body, reliable = false)
    }

    @Test
    fun deviceTierDefaultsResolveNeighborStorageBudgetsAndBatterySaverScaling() {
        val constrained = DeviceTierDefaults.CONSTRAINED.resolveNeighborStorageBudget(batterySaverEnabled = false)
        assertEquals(3, constrained.maxActiveNeighborRegions)
        assertEquals(64, constrained.maxNeighborObjectsPerRegion)

        val constrainedSaver = DeviceTierDefaults.CONSTRAINED.resolveNeighborStorageBudget(batterySaverEnabled = true)
        assertTrue(constrainedSaver.maxActiveNeighborRegions < constrained.maxActiveNeighborRegions)
        assertEquals(2, constrainedSaver.maxActiveNeighborRegions)
        assertEquals(32, constrainedSaver.maxNeighborObjectsPerRegion)

        val standard = DeviceTierDefaults.STANDARD.resolveNeighborStorageBudget(batterySaverEnabled = false)
        assertEquals(8, standard.maxActiveNeighborRegions)
        assertEquals(160, standard.maxNeighborObjectsPerRegion)

        val standardSaver = DeviceTierDefaults.STANDARD.resolveNeighborStorageBudget(batterySaverEnabled = true)
        assertEquals(3, standardSaver.maxActiveNeighborRegions)
        assertEquals(80, standardSaver.maxNeighborObjectsPerRegion)

        val highEnd = DeviceTierDefaults.HIGH_END.resolveNeighborStorageBudget(batterySaverEnabled = false)
        assertEquals(8, highEnd.maxActiveNeighborRegions)
        assertEquals(320, highEnd.maxNeighborObjectsPerRegion)

        val highEndSaver = DeviceTierDefaults.HIGH_END.resolveNeighborStorageBudget(batterySaverEnabled = true)
        assertEquals(3, highEndSaver.maxActiveNeighborRegions)
        assertEquals(160, highEndSaver.maxNeighborObjectsPerRegion)
    }

    @Test
    fun regionWorldEntryLazilyAllocatesAndReleasesPayloadsWhilePreservingMetadata() {
        val store = RegionWorldStore(
            initialBudget = DeviceTierDefaults.CONSTRAINED.resolveNeighborStorageBudget(),
        )
        val eastHandle = handleOf(1001, 1000)
        val entry = store.getOrCreate(
            handle = eastHandle,
            regionSizeX = 256f,
            regionSizeY = 256f,
            simIp = "127.0.0.1",
            simPort = 9001,
        )
        entry.regionName = "EastSim"
        entry.waterHeight = 20f
        val avId = UUID.randomUUID()
        entry.coarseLocations = Incoming.CoarseLocations(
            locations = listOf(intArrayOf(12, 34, 8)),
            youIndex = -1,
            ids = listOf(avId),
        )

        // Freshly created entry must not eagerly allocate SceneStore or 256 KiB Heightmap
        assertFalse(entry.hasScene)
        assertFalse(entry.hasHeightmap)
        assertFalse(entry.hasWorldPayload)
        assertNull(entry.sceneOrNull)
        assertNull(entry.heightmapOrNull)

        // Explicit allocation works and releaseWorldPayload drops both while preserving metadata
        populateEntry(entry, primCount = 2, withCoarse = false)
        assertTrue(entry.hasScene)
        assertTrue(entry.hasHeightmap)
        assertEquals(2, entry.sceneOrNull?.size)
        assertEquals(1, entry.heightmapOrNull?.patchCount)

        assertTrue(entry.releaseWorldPayload())
        assertFalse(entry.hasScene)
        assertFalse(entry.hasHeightmap)
        assertNull(entry.sceneOrNull)
        assertNull(entry.heightmapOrNull)
        assertEquals("EastSim", entry.regionName)
        assertEquals(20f, entry.waterHeight)
        assertEquals(listOf(avId), entry.coarseLocations?.ids)
    }

    @Test
    fun proximityRebalanceSelectsClosestNeighborsAndEnforcesHysteresis() {
        val rootHandle = handleOf(1000, 1000)
        val store = RegionWorldStore(
            initialBudget = DeviceTierDefaults.CONSTRAINED.resolveNeighborStorageBudget(),
        )
        store.activeRootHandle = rootHandle
        val east = handleOf(1001, 1000)
        val west = handleOf(999, 1000)
        val north = handleOf(1000, 1001)
        val south = handleOf(1000, 999)
        val ne = handleOf(1001, 1001)
        val nw = handleOf(999, 1001)
        val se = handleOf(1001, 999)
        val sw = handleOf(999, 999)
        for (h in listOf(east, west, north, south, ne, nw, se, sw)) {
            val _ = store.getOrCreate(h)
        }

        // Near NE corner (240, 240): closest 3 neighbors are EAST (16m), NORTH (16m), NE (~22.6m)
        val initial = store.rebalanceActiveNeighbors(
            rootHandle = rootHandle,
            refX = 240f,
            refY = 240f,
            hysteresisMeters = 12f,
        )
        assertEquals(setOf(east, north, ne), store.activeStorageHandleSnapshot())
        assertEquals(setOf(east, north, ne), initial.promotedHandles)
        assertTrue(initial.demotedHandles.isEmpty())

        // Populate payloads on the 3 active neighbors
        for (h in store.activeStorageHandleSnapshot()) {
            populateEntry(store.get(h)!!)
        }
        assertEquals(3, store.activePayloadCount())

        // Move slightly toward center-east (130, 130): SOUTH (130m) vs NE (178m) is >12m,
        // wait: test small movement where muted neighbor is within hysteresis band first.
        // At (240, 133): EAST=16m, NORTH=123m, SOUTH=133m, NE=124m.
        // Move to (240, 126): EAST=16m, NORTH=130m, SOUTH=126m, NE=131m.
        // SOUTH (126m) is only 5m closer than NE (131m), which is < 12m hysteresis -> no thrash!
        val noThrash = store.rebalanceActiveNeighbors(
            rootHandle = rootHandle,
            refX = 240f,
            refY = 126f,
            hysteresisMeters = 12f,
        )
        assertTrue("Small movement inside hysteresis band must not swap", noThrash.promotedHandles.isEmpty())
        assertTrue("Small movement inside hysteresis band must not demote", noThrash.demotedHandles.isEmpty())
        assertEquals(setOf(east, north, ne), store.activeStorageHandleSnapshot())

        // Move clearly toward SW corner (20, 20): WEST (20m), SOUTH (20m), SW (~28.3m) must promote
        // and EAST, NORTH, NE must demote and release payloads.
        val movedSw = store.rebalanceActiveNeighbors(
            rootHandle = rootHandle,
            refX = 20f,
            refY = 20f,
            hysteresisMeters = 12f,
        )
        assertEquals(setOf(west, south, sw), store.activeStorageHandleSnapshot())
        assertEquals(setOf(west, south, sw), movedSw.promotedHandles)
        assertEquals(setOf(east, north, ne), movedSw.demotedHandles)
        assertFalse("Demoted EAST must release payload", store.get(east)!!.hasWorldPayload)
        assertFalse("Demoted NORTH must release payload", store.get(north)!!.hasWorldPayload)
        assertFalse("Demoted NE must release payload", store.get(ne)!!.hasWorldPayload)
        assertNotNull("Demoted EAST must keep coarseLocations metadata", store.get(east)!!.coarseLocations)
    }

    @Test
    fun sceneStoreProcessEnforcesMaxObjectsCapAndBlocksUnknownRequests() {
        val store = SceneStore()
        // Fill store to cap = 4 objects
        for (i in 1..4) {
            store.putObject(
                SimObject(
                    localId = i.toLong(),
                    fullId = UUID.randomUUID(),
                    pcode = PCode.PRIM,
                    position = Vec3(i.toFloat(), 10f, 25f),
                    rotation = Quat.IDENTITY,
                    scale = Vec3(1f, 1f, 1f),
                ),
            )
        }
        assertEquals(4, store.size)

        // Cached object probe for 5 unknown IDs while at cap must request 0 objects
        val probe = cachedObjectUpdatePacket(handleOf(1001, 1000), listOf(100L, 101L, 102L, 103L, 104L))
        val missingAtCap = store.process(Received(probe.id, probe.body), maxObjects = 4)
        assertTrue("No unknown objects should be requested once at cap", missingAtCap.isEmpty())

        // With cap = 6 (2 free slots), only 2 unknown IDs should be requested
        val missingWithTwoSlots = store.process(Received(probe.id, probe.body), maxObjects = 6)
        assertEquals(2, missingWithTwoSlots.size)

        // Trimming down to 2 objects removes 2 objects cleanly
        val trimmed = store.trimToMaxObjects(2)
        assertEquals(2, trimmed)
        assertEquals(2, store.size)
    }

    @Test
    fun trimNavigationCachesEvictsNeighborPayloadsAcrossTiersWhilePreservingRootAndRadar() = runBlocking {
        val scope = liveIoTestScope()
        val session = ViewerSession(
            http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) },
            scope = scope,
            deviceTier = DeviceTier.HIGH_END,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            logoutTimeoutMs = DEFAULT_TEST_LOGOUT_TIMEOUT_MS,
        )
        try {
            val rootHandle = handleOf(1000, 1000)
            session.worldRegions.activeRootHandle = rootHandle
            // Populate root scene and heightmap (must never be evicted by neighbor trim)
            session.scene.putObject(
                SimObject(
                    localId = 1L,
                    fullId = UUID.randomUUID(),
                    pcode = PCode.PRIM,
                    position = Vec3(128f, 128f, 25f),
                    rotation = Quat.IDENTITY,
                    scale = Vec3(1f, 1f, 1f),
                ),
            )
            session.heightmap.put(TerrainPatch(x = 0, y = 0, heights = FloatArray(16 * 16) { 21f }))

            // Populate all 8 neighbors with SceneStore, Heightmap, and coarseLocations
            val handles = eightNeighborHandles()
            for (h in handles) {
                populateEntry(session.worldRegions.getOrCreate(h), primCount = 4, withCoarse = true)
            }
            val _ = session.worldRegions.rebalanceActiveNeighbors(
                rootHandle = rootHandle,
                refX = 240f,
                refY = 240f,
                hysteresisMeters = 0f,
            )
            assertEquals(8, session.worldRegions.activePayloadCount())

            // MODERATE releases farthest half (8 -> 4)
            session.trimNavigationCaches(MemoryTrimTier.MODERATE)
            assertEquals(4, session.worldRegions.activePayloadCount())
            assertEquals(8, session.worldRegions.size)
            assertTrue(handles.all { session.worldRegions.get(it)?.coarseLocations != null })

            // NORMAL keeps at most the closest single neighbor (4 -> 1)
            session.trimNavigationCaches(MemoryTrimTier.NORMAL)
            assertEquals(1, session.worldRegions.activePayloadCount())
            assertEquals(8, session.worldRegions.size)
            assertTrue(handles.all { session.worldRegions.get(it)?.coarseLocations != null })

            // AGGRESSIVE releases all neighbor payloads (1 -> 0) while preserving metadata and root
            session.trimNavigationCaches(MemoryTrimTier.AGGRESSIVE)
            assertEquals(0, session.worldRegions.activePayloadCount())
            assertEquals(8, session.worldRegions.size)
            assertTrue(handles.all { session.worldRegions.get(it)?.coarseLocations != null })
            assertEquals("Root scene must be untouched", 1, session.scene.size)
            assertEquals("Root heightmap must be untouched", 1, session.heightmap.patchCount)
        } finally {
            session.logout()
            scope.cancel()
        }
    }

    @Test
    fun applyDeviceTierConstrainedAndBatterySaverImmediatelyEvictExcessNeighborsAndTrimObjects() = runBlocking {
        val scope = liveIoTestScope()
        val session = ViewerSession(
            http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) },
            scope = scope,
            deviceTier = DeviceTier.HIGH_END,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            logoutTimeoutMs = DEFAULT_TEST_LOGOUT_TIMEOUT_MS,
        )
        try {
            val rootHandle = handleOf(1000, 1000)
            session.worldRegions.activeRootHandle = rootHandle
            val handles = eightNeighborHandles()
            for (h in handles) {
                populateEntry(session.worldRegions.getOrCreate(h), primCount = 100, withCoarse = true)
            }
            val _ = session.worldRegions.rebalanceActiveNeighbors(
                rootHandle = rootHandle,
                refX = 240f,
                refY = 240f,
                hysteresisMeters = 0f,
            )
            assertEquals(8, session.worldRegions.activePayloadCount())

            // Downgrade to CONSTRAINED -> immediately release down to 3 active neighbors & <= 64 objects each
            session.applyDeviceTier(DeviceTier.CONSTRAINED)
            assertEquals(3, session.worldRegions.activePayloadCount())
            assertEquals(3, session.worldRegions.activeStorageHandleSnapshot().size)
            for (h in session.worldRegions.activeStorageHandleSnapshot()) {
                val scene = session.worldRegions.get(h)?.sceneOrNull
                assertNotNull(scene)
                assertTrue("Active neighbor scene must be trimmed to <= 64 objects", (scene?.size ?: 0) <= 64)
            }
            assertTrue("All 8 neighbors must keep coarseLocations metadata", handles.all { session.worldRegions.get(it)?.coarseLocations != null })

            // Enabling Battery Saver tightens CONSTRAINED further (3 -> 2 active neighbors, <= 32 objects each)
            session.setBatterySaverEnabled(true)
            assertEquals(2, session.worldRegions.activePayloadCount())
            assertEquals(2, session.worldRegions.activeStorageHandleSnapshot().size)
            for (h in session.worldRegions.activeStorageHandleSnapshot()) {
                val scene = session.worldRegions.get(h)?.sceneOrNull
                assertNotNull(scene)
                assertTrue("Battery Saver neighbor scene must be trimmed to <= 32 objects", (scene?.size ?: 0) <= 32)
            }
        } finally {
            session.logout()
            scope.cancel()
        }
    }

    @Test
    fun constrainedSessionCapsEightLiveChildSimulatorsToThreeActiveAndMutesFiveWithoutBreakingRadar(): Unit = runBlocking {
        FakeSim("RootSim", 1000, 1000).use { root ->
            val neighborCoords = listOf(
                Triple("East", 1001, 1000),
                Triple("West", 999, 1000),
                Triple("North", 1000, 1001),
                Triple("South", 1000, 999),
                Triple("NE", 1001, 1001),
                Triple("NW", 999, 1001),
                Triple("SE", 1001, 999),
                Triple("SW", 999, 999),
            )
            val sims = neighborCoords.map { (name, gx, gy) -> FakeSim(name, gx, gy, agent = root.agent) }
            try {
                val queues = ScriptedEventQueues()
                val http = FakeHttp { url, _ ->
                    val sim = url.removePrefix("https://caps.test/").substringBefore('/')
                    when {
                        url.endsWith("/seed") -> HttpResponse(
                            200,
                            Llsd.toXml(mapOf("EventQueueGet" to "https://caps.test/$sim/eq")).toByteArray(),
                        )

                        url.endsWith("/eq") -> queues.queue(sim).pollResponse()

                        else -> HttpResponse(404, ByteArray(0))
                    }
                }
                val scope = liveIoTestScope()
                val session = ViewerSession(
                    http,
                    scope,
                    deviceTier = DeviceTier.CONSTRAINED,
                    eventQueueBaseBackoffMs = 20L,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    eventQueueMinHeldPollMs = 0L,
                    logoutTimeoutMs = DEFAULT_TEST_LOGOUT_TIMEOUT_MS,
                )
                try {
                    session.connect(loginResult(root, "https://caps.test/root/seed"))
                    val _ = session.region.awaitStateValue(what = "RootSim region") { it?.takeIf { r -> r.name == "RootSim" } }

                    // Enable all 8 surrounding child simulators
                    queues.queue("root").add(
                        mapOf(
                            "message" to "EnableSimulator",
                            "body" to mapOf(
                                "SimulatorInfo" to sims.map { sim ->
                                    mapOf(
                                        "Handle" to handleBytes(handleOf(sim.gridX, sim.gridY)),
                                        "IP" to loopback,
                                        "Port" to sim.socket.localPort,
                                    )
                                },
                            ),
                        ),
                    )
                    for (sim in sims) {
                        val _ = sim.awaitPacket(Msg.UseCircuitCode)
                    }
                    val _ = session.worldRegions.revision.awaitState(
                        timeoutMs = 5_000L,
                        what = "all 8 neighbors registered",
                    ) { session.worldRegions.size == 8 }

                    val activeHandles = session.worldRegions.activeStorageHandleSnapshot()
                    assertEquals("CONSTRAINED must cap active neighbor storage to 3", 3, activeHandles.size)

                    // Inject ObjectUpdateCached and CoarseLocationUpdate from ALL 8 child sims
                    val radarAvatarIds = HashMap<Long, UUID>()
                    for ((idx, sim) in sims.withIndex()) {
                        val handle = handleOf(sim.gridX, sim.gridY)
                        sim.inject(cachedObjectUpdatePacket(handle, listOf(500L + idx)))
                        val avId = UUID.randomUUID()
                        radarAvatarIds[handle] = avId
                        val coarsePayload = WireWriter().apply {
                            u8(1)
                            u8(32)
                            u8(32)
                            u8(10)
                            u16(-1)
                            u16(-1)
                            u8(1)
                            uuid(avId)
                        }.toByteArray()
                        sim.inject(Outgoing(Msg.CoarseLocationUpdate, coarsePayload, reliable = false))
                    }

                    // All 8 neighbors must report into coarse radar (_nearby)
                    val _ = session.nearby.awaitState(
                        timeoutMs = 5_000L,
                        what = "all 8 neighbor avatars in radar",
                    ) { nearby -> radarAvatarIds.values.all { id -> nearby.any { it.id == id } } }

                    // Active 3 simulators must receive RequestMultipleObjects
                    for (sim in sims) {
                        val handle = handleOf(sim.gridX, sim.gridY)
                        if (handle in activeHandles) {
                            val _ = sim.awaitPacket(Msg.RequestMultipleObjects)
                        }
                    }
                    // Give muted circuits a brief window to prove they never send RequestMultipleObjects
                    delay(150L)

                    for (sim in sims) {
                        val handle = handleOf(sim.gridX, sim.gridY)
                        val entry = session.worldRegions.get(handle)!!
                        if (handle in activeHandles) {
                            assertTrue("Active sim ${sim.regionName} should request cached objects", sim.received.contains(Msg.RequestMultipleObjects))
                        } else {
                            assertFalse("Muted sim ${sim.regionName} must NOT send RequestMultipleObjects", sim.received.contains(Msg.RequestMultipleObjects))
                            assertFalse("Muted sim ${sim.regionName} must NOT allocate SceneStore", entry.hasScene)
                            assertFalse("Muted sim ${sim.regionName} must NOT allocate Heightmap", entry.hasHeightmap)
                        }
                    }
                    assertTrue("At most 3 neighbor entries may hold payloads", session.worldRegions.activePayloadCount() <= 3)

                    // Move camera near SW corner (20, 20): a previously muted SW neighbor must promote
                    // and receive a fresh non-zero-farMeters AgentUpdate so it starts streaming.
                    val swSim = sims.first { it.regionName == "SW" }
                    val swHandle = handleOf(swSim.gridX, swSim.gridY)
                    if (swHandle !in activeHandles) {
                        val beforePackets = swSim.receivedPackets.size
                        session.updateCameraPose(eye = Vec3(20f, 20f, 25f), center = Vec3(19f, 19f, 25f))
                        session.sendAgentUpdate()
                        val _ = session.worldRegions.revision.awaitState(
                            timeoutMs = 5_000L,
                            what = "SW promoted into active budget",
                        ) { session.worldRegions.isStorageActive(swHandle) }
                        val deadline = System.currentTimeMillis() + 3_000L
                        var sawActiveFar = false
                        while (System.currentTimeMillis() < deadline && !sawActiveFar) {
                            sawActiveFar = swSim.receivedPackets.drop(beforePackets).any { (msgId, body) ->
                                msgId == Msg.AgentUpdate &&
                                    body.size >= 109 &&
                                    ByteBuffer.wrap(body, 105, 4).order(ByteOrder.LITTLE_ENDIAN).float > 0f
                            }
                            if (!sawActiveFar) delay(25L)
                        }
                        assertTrue("Promoted SW neighbor must receive a non-zero farMeters AgentUpdate", sawActiveFar)
                        assertEquals("Active storage count must remain capped at 3", 3, session.worldRegions.activeStorageHandleSnapshot().size)
                    }
                } finally {
                    session.logout()
                    scope.cancel()
                }
            } finally {
                sims.forEach { it.close() }
            }
        }
    }

    @Test
    fun borderCrossingIntoMutedOrTrimmedNeighborFallsBackCleanlyWithoutError(): Unit = runBlocking {
        FakeSim("WestCrossMuted", 1000, 1000).use { west ->
            FakeSim("EastCrossMuted", 1001, 1000, agent = west.agent).use { east ->
                val westHandle = handleOf(west.gridX, west.gridY)
                val eastHandle = handleOf(east.gridX, east.gridY)
                val queues = ScriptedEventQueues()
                val http = FakeHttp { url, _ ->
                    val sim = url.removePrefix("https://caps.test/").substringBefore('/')
                    when {
                        url.endsWith("/seed") -> HttpResponse(
                            200,
                            Llsd.toXml(mapOf("EventQueueGet" to "https://caps.test/$sim/eq")).toByteArray(),
                        )

                        url.endsWith("/eq") -> queues.queue(sim).pollResponse()

                        else -> HttpResponse(404, ByteArray(0))
                    }
                }
                val scope = liveIoTestScope()
                val session = ViewerSession(
                    http,
                    scope,
                    deviceTier = DeviceTier.CONSTRAINED,
                    eventQueueBaseBackoffMs = 20L,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    eventQueueMinHeldPollMs = 0L,
                    logoutTimeoutMs = DEFAULT_TEST_LOGOUT_TIMEOUT_MS,
                )
                try {
                    session.connect(loginResult(west, "https://caps.test/west/seed"))
                    val _ = session.region.awaitStateValue(what = "WestCrossMuted region") { it?.takeIf { r -> r.name == "WestCrossMuted" } }

                    // Register east as a muted/trimmed neighbor (metadata only, NO SceneStore/Heightmap allocated)
                    val eastEntry = session.worldRegions.getOrCreate(
                        handle = eastHandle,
                        regionSizeX = 256f,
                        regionSizeY = 256f,
                        simIp = "127.0.0.1",
                        simPort = east.socket.localPort,
                    )
                    eastEntry.regionName = "EastCrossMuted"
                    assertFalse(eastEntry.hasScene)
                    assertFalse(eastEntry.hasHeightmap)

                    // Trigger CrossedRegion into the muted neighbor
                    queues.queue("west").add(
                        mapOf(
                            "message" to "CrossedRegion",
                            "body" to mapOf(
                                "AgentData" to listOf(mapOf("AgentID" to west.agent, "SessionID" to UUID.randomUUID())),
                                "RegionData" to listOf(
                                    mapOf(
                                        "RegionHandle" to handleBytes(eastHandle),
                                        "SimIP" to loopback,
                                        "SimPort" to east.socket.localPort,
                                        "SeedCapability" to "https://caps.test/east/seed",
                                    ),
                                ),
                                "Info" to listOf(
                                    mapOf(
                                        "Position" to listOf(2.0, 128.0, 36.0),
                                        "LookAt" to listOf(1.0, 0.0, 0.0),
                                    ),
                                ),
                            ),
                        ),
                    )

                    val _ = session.region.awaitStateValue(what = "EastCrossMuted region") {
                        it?.takeIf { r -> r.name == "EastCrossMuted" && r.handle == eastHandle }
                    }

                    // Crossing must succeed cleanly and fall back to fresh root scene/heightmap
                    assertEquals(0, session.heightmap.patchCount)
                    assertNull(session.worldRegions.get(eastHandle))
                    assertNotNull("Departed west region should be demoted into worldRegions", session.worldRegions.get(westHandle))
                } finally {
                    session.logout()
                    scope.cancel()
                }
            }
        }
    }
}
