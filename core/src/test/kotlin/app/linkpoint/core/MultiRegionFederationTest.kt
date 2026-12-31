package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.METHOD_GLTF_MATERIAL_OVERRIDE
import app.linkpoint.core.scene.MiniMapNavigation
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.parseOverridePayload
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainPatch
import kotlinx.coroutines.cancel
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

class MultiRegionFederationTest {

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

    @Test
    fun regionWorldStoreComputesStandardAndVarRegionOffsetsAndSlots() {
        val store = RegionWorldStore()
        val rootHandle = handleOf(1000, 1000)

        val eastHandle = handleOf(1001, 1000)
        val east = store.getOrCreate(eastHandle, 256f, 256f)
        val eastOffset = RegionWorldStore.computeOffsetMeters(rootHandle, east.handle)
        assertEquals(256f, eastOffset.dx, 0.001f)
        assertEquals(0f, eastOffset.dy, 0.001f)
        assertEquals(
            NeighborSlot.EAST,
            RegionWorldStore.classifyNeighborSlot(
                originHandle = rootHandle,
                originSizeX = 256f,
                originSizeY = 256f,
                neighborHandle = east.handle,
                neighborSizeX = east.regionSizeX,
                neighborSizeY = east.regionSizeY,
            ),
        )

        val neHandle = handleOf(1001, 1001)
        val ne = store.getOrCreate(neHandle, 256f, 256f)
        assertEquals(
            NeighborSlot.NORTH_EAST,
            RegionWorldStore.classifyNeighborSlot(
                originHandle = rootHandle,
                originSizeX = 256f,
                originSizeY = 256f,
                neighborHandle = ne.handle,
                neighborSizeX = ne.regionSizeX,
                neighborSizeY = ne.regionSizeY,
            ),
        )

        val swHandle = handleOf(999, 999)
        val sw = store.getOrCreate(swHandle, 256f, 256f)
        assertEquals(
            NeighborSlot.SOUTH_WEST,
            RegionWorldStore.classifyNeighborSlot(
                originHandle = rootHandle,
                originSizeX = 256f,
                originSizeY = 256f,
                neighborHandle = sw.handle,
                neighborSizeX = sw.regionSizeX,
                neighborSizeY = sw.regionSizeY,
            ),
        )

        // OpenSim 512x512 VarRegion east of a 512x512 root
        val varEastHandle = handleOf(1002, 1000)
        val varEast = store.getOrCreate(varEastHandle, 512f, 512f)
        val varOffset = RegionWorldStore.computeOffsetMeters(rootHandle, varEast.handle)
        assertEquals(512f, varOffset.dx, 0.001f)
        assertEquals(0f, varOffset.dy, 0.001f)
        assertEquals(
            NeighborSlot.EAST,
            RegionWorldStore.classifyNeighborSlot(
                originHandle = rootHandle,
                originSizeX = 512f,
                originSizeY = 512f,
                neighborHandle = varEast.handle,
                neighborSizeX = varEast.regionSizeX,
                neighborSizeY = varEast.regionSizeY,
            ),
        )

        // Non-adjacent distant region
        val farHandle = handleOf(1005, 1000)
        val far = store.getOrCreate(farHandle, 256f, 256f)
        assertNull(
            RegionWorldStore.classifyNeighborSlot(
                originHandle = rootHandle,
                originSizeX = 256f,
                originSizeY = 256f,
                neighborHandle = far.handle,
                neighborSizeX = far.regionSizeX,
                neighborSizeY = far.regionSizeY,
            ),
        )
    }

    @Test
    fun heightmapCopyFromAndSceneStoreReplacePreserveSelfAvatarAndAttachments() {
        val srcHeight = Heightmap()
        srcHeight.put(TerrainPatch(x = 2, y = 3, heights = FloatArray(16 * 16) { 42.5f }))
        val dstHeight = Heightmap()
        dstHeight.copyFrom(srcHeight)
        assertEquals(1, dstHeight.patchCount)
        assertEquals(42.5f, dstHeight.at((2 * 16 + 4).toFloat(), (3 * 16 + 4).toFloat()) ?: 0f, 0.01f)

        val selfId = UUID.randomUUID()
        val rootScene = SceneStore(selfIdProvider = { selfId })
        val selfAv = SimObject(
            localId = 10L,
            fullId = selfId,
            pcode = PCode.AVATAR,
            position = Vec3(128f, 128f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        val selfAttachment = SimObject(
            localId = 11L,
            fullId = UUID.randomUUID(),
            parentId = 10L,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.2f, 0.2f, 0.2f),
        )
        val oldRootPrim = SimObject(
            localId = 100L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(50f, 50f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
        )
        rootScene.putObject(selfAv)
        rootScene.putObject(selfAttachment)
        rootScene.putObject(oldRootPrim)

        // Demotion into a neighbor slot must exclude self avatar and self attachments
        val demotedScene = SceneStore()
        rootScene.copyNonSelfWorldObjectsTo(demotedScene, excludeSelfId = selfId)
        assertNull("Self avatar must be excluded when demoting departed region", demotedScene.get(10L))
        assertNull("Self attachment must be excluded when demoting departed region", demotedScene.get(11L))
        assertNotNull("World prim must be copied when demoting departed region", demotedScene.get(100L))

        val neighborScene = SceneStore()
        val neighborPrim = SimObject(
            localId = 200L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(12f, 24f, 30f),
            rotation = Quat.IDENTITY,
            scale = Vec3(2f, 2f, 2f),
        )
        neighborScene.putObject(neighborPrim)

        rootScene.replaceWorldObjectsFrom(neighborScene)
        assertNull("Old region self localId must not carry over across crossing", rootScene.get(10L))
        assertNull("Old root prim must be replaced", rootScene.get(100L))
        assertNotNull("Neighbor prim must be promoted into root scene", rootScene.get(200L))
    }

    @Test
    fun miniMapExtractSceneObjectDotsAppliesRegionOffset() {
        val neighborScene = SceneStore()
        neighborScene.putObject(
            SimObject(
                localId = 55L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(10f, 20f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
            ),
        )
        val dots = MiniMapNavigation.extractSceneObjectDots(
            objects = neighborScene.snapshot(),
            offsetX = 256f,
            offsetY = 0f,
            regionSizeX = 256f,
            regionSizeY = 256f,
        )
        assertEquals(1, dots.size)
        assertEquals(266f, dots[0].x, 0.001f)
        assertEquals(20f, dots[0].y, 0.001f)
    }

    @Test
    fun childSimulatorRoutesObjectsCoarseAndCleanupOnDisableSimulator(): Unit = runBlocking {
        FakeSim("WestSim", 1000, 1000).use { west ->
            FakeSim("EastSim", 1001, 1000, agent = west.agent).use { east ->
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
                    eventQueueBaseBackoffMs = 20L,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    eventQueueMinHeldPollMs = 0L,
                    logoutTimeoutMs = DEFAULT_TEST_LOGOUT_TIMEOUT_MS,
                )
                try {
                    session.connect(loginResult(west, "https://caps.test/west/seed"))
                    val _ = session.region.awaitStateValue(what = "WestSim region") { it?.takeIf { r -> r.name == "WestSim" } }

                    // Enable east child simulator via EventQueue
                    queues.queue("west").add(
                        mapOf(
                            "message" to "EnableSimulator",
                            "body" to mapOf(
                                "SimulatorInfo" to listOf(
                                    mapOf(
                                        "Handle" to handleBytes(eastHandle),
                                        "IP" to loopback,
                                        "Port" to east.socket.localPort,
                                    ),
                                ),
                            ),
                        ),
                    )
                    val _ = east.awaitPacket(Msg.UseCircuitCode)
                    val _ = session.worldRegions.revision.awaitState(
                        timeoutMs = 5_000L,
                        what = "east child region registered",
                    ) { session.worldRegions.get(eastHandle) != null }

                    // Inject an ObjectUpdateCached from east child simulator -> verify RequestMultipleObjects is sent on east!
                    val cachedPayload = WireWriter().apply {
                        u64(eastHandle)
                        u16(0)
                        u8(1)
                        u32(777L)
                        u32(12345L)
                        u32(0L)
                    }.toByteArray()
                    east.inject(Outgoing(Msg.ObjectUpdateCached, cachedPayload, reliable = false))

                    val _ = east.awaitPacket(Msg.RequestMultipleObjects)
                    assertTrue(
                        "Owning child simulator must receive RequestMultipleObjects for cached objects",
                        east.received.contains(Msg.RequestMultipleObjects),
                    )

                    // Inject a CoarseLocationUpdate from east child simulator -> verify aggregated into _nearby with +256m X offset
                    val neighborAvId = UUID.randomUUID()
                    val coarsePayload = WireWriter().apply {
                        u8(1) // Location count
                        u8(40) // x = 40 -> offset 256 + 40 = 296
                        u8(60) // y = 60
                        u8(10) // z = 40m
                        u16(-1) // You
                        u16(-1) // Prey
                        u8(1) // AgentData count
                        uuid(neighborAvId)
                    }.toByteArray()
                    east.inject(Outgoing(Msg.CoarseLocationUpdate, coarsePayload, reliable = false))

                    val _ = session.nearby.awaitState(
                        timeoutMs = 5_000L,
                        what = "east neighbor aggregated into nearby",
                    ) { nearby -> nearby.any { it.id == neighborAvId } }
                    val aggregated = session.nearby.value.first { it.id == neighborAvId }
                    assertEquals(eastHandle, aggregated.regionHandle)
                    assertEquals(296, aggregated.x)
                    assertEquals(60, aggregated.y)

                    // DisableSimulator via EventQueue -> cleans up worldRegions entry and removes neighbor avatar from _nearby
                    queues.queue("west").add(
                        mapOf(
                            "message" to "DisableSimulator",
                            "body" to mapOf(
                                "SimulatorInfo" to listOf(
                                    mapOf(
                                        "Handle" to handleBytes(eastHandle),
                                        "IP" to loopback,
                                        "Port" to east.socket.localPort,
                                    ),
                                ),
                            ),
                        ),
                    )
                    val _ = session.worldRegions.revision.awaitState(
                        timeoutMs = 5_000L,
                        what = "east child region removed",
                    ) { session.worldRegions.get(eastHandle) == null }
                    val _ = session.nearby.awaitState(
                        timeoutMs = 5_000L,
                        what = "east neighbor removed from nearby",
                    ) { nearby -> nearby.none { it.id == neighborAvId } }
                    assertNull(session.worldRegions.get(eastHandle))
                    assertFalse(session.nearby.value.any { it.id == neighborAvId })
                } finally {
                    session.logout()
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun regionCrossingPromotesPreloadedNeighborWithoutBlankFlashAndDemotesDeparted(): Unit = runBlocking {
        FakeSim("WestCross", 1000, 1000).use { west ->
            FakeSim("EastCross", 1001, 1000, agent = west.agent).use { east ->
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
                    eventQueueBaseBackoffMs = 20L,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    eventQueueMinHeldPollMs = 0L,
                    logoutTimeoutMs = DEFAULT_TEST_LOGOUT_TIMEOUT_MS,
                )
                try {
                    session.connect(loginResult(west, "https://caps.test/west/seed"))
                    val _ = session.region.awaitStateValue(what = "WestCross region") { it?.takeIf { r -> r.name == "WestCross" } }

                    // Populate root (west) with a prim and terrain patch
                    session.heightmap.put(TerrainPatch(x = 0, y = 0, heights = FloatArray(16 * 16) { 21f }))
                    session.scene.putObject(
                        SimObject(
                            localId = 101L,
                            fullId = UUID.randomUUID(),
                            pcode = PCode.PRIM,
                            position = Vec3(240f, 128f, 25f),
                            rotation = Quat.IDENTITY,
                            scale = Vec3(1f, 1f, 1f),
                        ),
                    )

                    // Pre-populate east neighbor entry in worldRegions (simulating streamed child data)
                    val eastEntry = session.worldRegions.getOrCreate(
                        handle = eastHandle,
                        regionSizeX = 256f,
                        regionSizeY = 256f,
                        simIp = "127.0.0.1",
                        simPort = east.socket.localPort,
                    )
                    eastEntry.getOrCreateHeightmap().put(TerrainPatch(x = 1, y = 1, heights = FloatArray(16 * 16) { 35f }))
                    val preloadedEastPrimId = UUID.randomUUID()
                    eastEntry.getOrCreateScene().putObject(
                        SimObject(
                            localId = 202L,
                            fullId = preloadedEastPrimId,
                            pcode = PCode.PRIM,
                            position = Vec3(16f, 128f, 36f),
                            rotation = Quat.IDENTITY,
                            scale = Vec3(2f, 2f, 2f),
                        ),
                    )

                    // Trigger CrossedRegion from west -> east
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

                    val _ = session.region.awaitStateValue(what = "EastCross region") {
                        it?.takeIf { r -> r.name == "EastCross" && r.handle == eastHandle }
                    }

                    // Pre-loaded east terrain and prim must be immediately present in root without waiting for new UDP packets!
                    assertTrue("Promoted east heightmap must have preloaded patch", session.heightmap.patchCount >= 1)
                    assertEquals(35f, session.heightmap.at(20f, 20f) ?: 0f, 0.1f)
                    assertNotNull("Promoted east prim must be immediately in root scene", session.scene.get(202L))
                    assertEquals(preloadedEastPrimId, session.scene.get(202L)?.fullId)

                    // Departed west region must be demoted into worldRegions as a neighbor entry
                    val demotedWest = session.worldRegions.get(westHandle)
                    assertNotNull("Departed west region should be demoted into worldRegions", demotedWest)
                    assertEquals(1, demotedWest?.heightmapOrNull?.patchCount)
                    assertNotNull(demotedWest?.sceneOrNull?.get(101L))
                } finally {
                    session.logout()
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun childSimulatorRoutesGltfMaterialOverridesIntoNeighborSceneWithoutCollidingWithRoot(): Unit = runBlocking {
        FakeSim("WestOvr", 1000, 1000).use { west ->
            FakeSim("EastOvr", 1001, 1000, agent = west.agent).use { east ->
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
                    eventQueueBaseBackoffMs = 20L,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    eventQueueMinHeldPollMs = 0L,
                    logoutTimeoutMs = DEFAULT_TEST_LOGOUT_TIMEOUT_MS,
                )
                try {
                    session.connect(loginResult(west, "https://caps.test/west/seed"))
                    val _ = session.region.awaitStateValue(what = "WestOvr region") { it?.takeIf { r -> r.name == "WestOvr" } }

                    // Enable east child simulator via EventQueue
                    queues.queue("west").add(
                        mapOf(
                            "message" to "EnableSimulator",
                            "body" to mapOf(
                                "SimulatorInfo" to listOf(
                                    mapOf(
                                        "Handle" to handleBytes(eastHandle),
                                        "IP" to loopback,
                                        "Port" to east.socket.localPort,
                                    ),
                                ),
                            ),
                        ),
                    )
                    val _ = east.awaitPacket(Msg.UseCircuitCode)
                    val _ = session.worldRegions.revision.awaitState(
                        timeoutMs = 5_000L,
                        what = "east child region registered",
                    ) { session.worldRegions.get(eastHandle) != null }

                    fun streamingBody(method: Int, payload: ByteArray): ByteArray = WireWriter().u16(method).bin2(payload).toByteArray()

                    // Seed a root 0x4175 override on colliding localId = 42
                    val rootPayload = "{'id':i42,'te':[i0],'od':[{'rf':r0.2}]}".toByteArray(Charsets.UTF_8)
                    session.scene.applyOverride(parseOverridePayload(rootPayload))
                    assertEquals(0.2f, session.scene.overridesFor(42L)?.get(0)?.roughnessFactor ?: -1f, 0.001f)

                    // Inject a child 0x4175 override on colliding localId = 42 BEFORE the neighbor SimObject arrives
                    val revBeforeChildOverride = session.worldRegions.revision.value
                    val neighborPayload = "{'id':i42,'te':[i0],'od':[{'rf':r0.85}]}".toByteArray(Charsets.UTF_8)
                    east.inject(
                        Outgoing(
                            Msg.GenericStreamingMessage,
                            streamingBody(METHOD_GLTF_MATERIAL_OVERRIDE, neighborPayload),
                            reliable = false,
                        ),
                    )
                    val _ = session.worldRegions.revision.awaitState(
                        timeoutMs = 5_000L,
                        what = "east child 0x4175 override applied",
                    ) { rev ->
                        rev > revBeforeChildOverride &&
                            session.worldRegions.get(eastHandle)?.sceneOrNull?.overridesFor(42L) != null
                    }

                    val eastEntry = session.worldRegions.get(eastHandle)!!
                    val eastScene = eastEntry.sceneOrNull!!
                    assertEquals(0.85f, eastScene.overridesFor(42L)?.get(0)?.roughnessFactor ?: -1f, 0.001f)
                    assertEquals(
                        "Child 0x4175 override must not overwrite colliding root localId override",
                        0.2f,
                        session.scene.overridesFor(42L)?.get(0)?.roughnessFactor ?: -1f,
                        0.001f,
                    )

                    // Malformed 0x4175 payload and unknown streaming method on child simulator must not
                    // clobber existing neighbor overrides; follow with a valid sentinel override to
                    // synchronize in-order delivery without wall-clock polling.
                    val structuralBeforeMalformed = eastScene.structuralVersion
                    val revBeforeSentinel = session.worldRegions.revision.value
                    east.inject(
                        Outgoing(
                            Msg.GenericStreamingMessage,
                            streamingBody(METHOD_GLTF_MATERIAL_OVERRIDE, "{'id':i42,'od':[]}".toByteArray(Charsets.UTF_8)),
                            reliable = false,
                        ),
                    )
                    east.inject(
                        Outgoing(
                            Msg.GenericStreamingMessage,
                            streamingBody(0x9999, byteArrayOf(1, 2, 3)),
                            reliable = false,
                        ),
                    )
                    east.inject(
                        Outgoing(
                            Msg.GenericStreamingMessage,
                            streamingBody(
                                METHOD_GLTF_MATERIAL_OVERRIDE,
                                "{'id':i999,'te':[i0],'od':[{'rf':r0.4}]}".toByteArray(Charsets.UTF_8),
                            ),
                            reliable = false,
                        ),
                    )
                    val _ = session.worldRegions.revision.awaitState(
                        timeoutMs = 5_000L,
                        what = "east child sentinel 0x4175 override applied",
                    ) { rev ->
                        rev > revBeforeSentinel &&
                            eastScene.overridesFor(999L) != null
                    }
                    assertTrue(
                        "Unknown streaming method on child simulator should be recorded",
                        0x9999 in session.unknownStreamingMethods,
                    )
                    assertEquals(
                        "Only the valid sentinel override should bump neighbor structuralVersion",
                        structuralBeforeMalformed + 1L,
                        eastScene.structuralVersion,
                    )
                    assertEquals(
                        "Malformed 0x4175 payload must preserve prior neighbor override",
                        0.85f,
                        eastScene.overridesFor(42L)?.get(0)?.roughnessFactor ?: -1f,
                        0.001f,
                    )
                } finally {
                    session.logout()
                    scope.cancel()
                }
            }
        }
    }
}
