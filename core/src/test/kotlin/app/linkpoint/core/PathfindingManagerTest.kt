package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.NavMeshStatusState
import app.linkpoint.core.model.PathfindingError
import app.linkpoint.core.model.PathfindingException
import app.linkpoint.core.model.PathfindingLinksetUseType
import app.linkpoint.core.model.PathfindingWalkability
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.SimEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class PathfindingManagerTest {

    private val pathfindingCaps = listOf(
        Caps.CAP_RETRIEVE_NAV_MESH_SRC,
        Caps.CAP_NAV_MESH_GENERATION_STATUS,
        Caps.CAP_REGION_OBJECTS,
        Caps.CAP_OBJECT_NAV_MESH_PROPERTIES,
        Caps.CAP_TERRAIN_NAV_MESH_PROPERTIES,
        Caps.CAP_CHARACTER_PROPERTIES,
        Caps.CAP_AGENT_STATE,
    )

    private data class RecordedHttpCall(
        val method: String,
        val url: String,
        val body: ByteArray?,
        val maxResponseBytes: Int,
    )

    private class RecordingPathfindingHttp(
        private val responder: (RecordedHttpCall) -> HttpResponse,
    ) : Http {
        val calls = mutableListOf<RecordedHttpCall>()

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            val call = RecordedHttpCall("GET", url, null, maxResponseBytes)
            calls.add(call)
            return responder(call)
        }

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            val call = RecordedHttpCall("POST", url, body, maxResponseBytes)
            calls.add(call)
            return responder(call)
        }

        override suspend fun put(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            val call = RecordedHttpCall("PUT", url, body, maxResponseBytes)
            calls.add(call)
            return responder(call)
        }
    }

    @Test
    fun capsWantedForIncludesPathfindingOnSecondLifeAndExcludesOnOpenSimAndLocal() {
        val slCaps = Caps.wantedFor(GridPlatform.SECOND_LIFE)
        val openSimCaps = Caps.wantedFor(GridPlatform.OPENSIM)
        val localCaps = Caps.wantedFor(GridPlatform.LOCAL)

        for (cap in pathfindingCaps) {
            assertTrue("Expected Second Life caps to include $cap", cap in slCaps)
            assertFalse("Expected OpenSim caps to exclude $cap", cap in openSimCaps)
            assertFalse("Expected LocalGrid caps to exclude $cap", cap in localCaps)
        }
    }

    @Test
    fun llsdCodecMergesRegionObjectsAndObjectNavMeshPropertiesAndSortsCharactersByCpu() {
        val floorId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
        val wallId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")
        val ownerId = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc")

        val regionObjects = mapOf(
            floorId.toString() to mapOf(
                "name" to "Courtyard Stone Floor",
                "description" to "Main plaza",
                "owner" to ownerId,
                "is_group_owned" to false,
                "is_modifiable" to true,
                "landimpact" to 4,
                "location" to listOf(128.0, 128.0, 22.5),
            ),
            wallId.toString() to mapOf(
                "name" to "Tavern Timber Wall",
                "owner" to ownerId,
                "is_modifiable" to true,
                "landimpact" to 12,
            ),
        )
        val navProps = mapOf(
            floorId.toString() to mapOf(
                "use_type" to 0,
                "a" to 100,
                "b" to 85,
                "c" to 50,
                "d" to 0,
            ),
            wallId.toString() to mapOf(
                "use_type" to 1,
            ),
        )

        val linksets = PathfindingLlsdCodec.parseRegionObjectsAndNavMeshProperties(regionObjects, navProps)
        assertEquals(2, linksets.size)
        val floor = linksets.first { it.objectId == floorId }
        assertEquals("Courtyard Stone Floor", floor.name)
        assertEquals(4, floor.landImpact)
        assertEquals(PathfindingLinksetUseType.WALKABLE, floor.useType)
        assertEquals(PathfindingWalkability(100, 85, 50, 0), floor.walkability)
        assertTrue(floor.isModifiable)
        assertNotNull(floor.location)

        val wall = linksets.first { it.objectId == wallId }
        assertEquals("Tavern Timber Wall", wall.name)
        assertEquals(PathfindingLinksetUseType.STATIC_OBSTACLE, wall.useType)

        val slowCharId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val fastCharId = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val chars = PathfindingLlsdCodec.parseCharacterProperties(
            mapOf(
                fastCharId.toString() to mapOf(
                    "name" to "Ambient Butterfly",
                    "owner" to ownerId,
                    "cpu_time" to 120.0,
                    "horizontal" to true,
                    "length" to 0.5,
                    "radius" to 0.2,
                ),
                slowCharId.toString() to mapOf(
                    "name" to "Guard NPC",
                    "owner" to ownerId,
                    "cpu_time" to 1850.0,
                    "horizontal" to false,
                    "length" to 1.8,
                    "radius" to 0.4,
                    "location" to listOf(64.0, 92.0, 25.0),
                ),
            ),
        )
        assertEquals(2, chars.size)
        assertEquals(slowCharId, chars[0].objectId)
        assertEquals(1.85, chars[0].cpuTimeMs, 0.001)
        assertFalse(chars[0].isHorizontal)
        assertEquals(fastCharId, chars[1].objectId)
        assertTrue(chars[1].isHorizontal)
    }

    @Test
    fun refreshRebakeAndMutationsPreserveVerbatimUrlsAndRespectResponseCaps() = runTest {
        val objectId = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd")
        val charId = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee")
        val regionId = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff")

        // Mixed http/https + non-standard ports and paths must be used verbatim.
        val caps = mapOf(
            Caps.CAP_RETRIEVE_NAV_MESH_SRC to "http://sim1042.agni.lindenlab.com:12046/cap/retrieve-src-opaque",
            Caps.CAP_AGENT_STATE to "https://sim1042.agni.lindenlab.com:12043/cap/agent-state-1",
            Caps.CAP_NAV_MESH_GENERATION_STATUS to "https://sim1042.agni.lindenlab.com:12043/cap/nav-status-2",
            Caps.CAP_REGION_OBJECTS to "https://sim1042.agni.lindenlab.com:12043/cap/region-objects-3",
            Caps.CAP_OBJECT_NAV_MESH_PROPERTIES to "https://sim1042.agni.lindenlab.com:12043/cap/obj-nav-4",
            Caps.CAP_TERRAIN_NAV_MESH_PROPERTIES to "https://sim1042.agni.lindenlab.com:12043/cap/terrain-nav-5",
            Caps.CAP_CHARACTER_PROPERTIES to "https://sim1042.agni.lindenlab.com:12043/cap/char-props-6",
        )

        val http = RecordingPathfindingHttp { call ->
            when {
                call.method == "GET" && call.url == caps[Caps.CAP_AGENT_STATE] -> {
                    HttpResponse(200, Llsd.toXml(mapOf("can_modify_navmesh" to true)).toByteArray())
                }

                call.method == "GET" && call.url == caps[Caps.CAP_NAV_MESH_GENERATION_STATUS] -> {
                    HttpResponse(
                        200,
                        Llsd.toXml(mapOf("status" to "pending", "version" to 7, "region_id" to regionId)).toByteArray(),
                    )
                }

                call.method == "POST" && call.url == caps[Caps.CAP_NAV_MESH_GENERATION_STATUS] -> {
                    val bodyMap = Llsd.parseXml(call.body!!).asLlsdMap()
                    assertEquals("rebuild", bodyMap?.get("command"))
                    HttpResponse(
                        200,
                        Llsd.toXml(mapOf("status" to "building", "version" to 8, "region_id" to regionId)).toByteArray(),
                    )
                }

                call.method == "GET" && call.url == caps[Caps.CAP_REGION_OBJECTS] -> {
                    HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                objectId.toString() to mapOf(
                                    "name" to "Stone Bridge",
                                    "is_modifiable" to true,
                                    "landimpact" to 6,
                                ),
                            ),
                        ).toByteArray(),
                    )
                }

                call.method == "GET" && call.url == caps[Caps.CAP_OBJECT_NAV_MESH_PROPERTIES] -> {
                    HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                objectId.toString() to mapOf(
                                    "use_type" to 1,
                                    "a" to 100,
                                    "b" to 100,
                                    "c" to 100,
                                    "d" to 100,
                                ),
                            ),
                        ).toByteArray(),
                    )
                }

                call.method == "PUT" && call.url == caps[Caps.CAP_OBJECT_NAV_MESH_PROPERTIES] -> {
                    val bodyMap = Llsd.parseXml(call.body!!).asLlsdMap()
                    val entry = bodyMap?.get(objectId.toString()).asLlsdMap()
                    assertEquals(0, (entry?.get("use_type") as? Number)?.toInt())
                    assertEquals(90, (entry?.get("a") as? Number)?.toInt())
                    HttpResponse(200, ByteArray(0))
                }

                call.method == "GET" && call.url == caps[Caps.CAP_TERRAIN_NAV_MESH_PROPERTIES] -> {
                    HttpResponse(200, Llsd.toXml(mapOf("a" to 100, "b" to 90, "c" to 80, "d" to 70)).toByteArray())
                }

                call.method == "PUT" && call.url == caps[Caps.CAP_TERRAIN_NAV_MESH_PROPERTIES] -> {
                    val bodyMap = Llsd.parseXml(call.body!!).asLlsdMap()
                    assertEquals(75, (bodyMap?.get("a") as? Number)?.toInt())
                    assertEquals(50, (bodyMap?.get("d") as? Number)?.toInt())
                    HttpResponse(200, ByteArray(0))
                }

                call.method == "GET" && call.url == caps[Caps.CAP_CHARACTER_PROPERTIES] -> {
                    HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                charId.toString() to mapOf(
                                    "name" to "Town Cat",
                                    "cpu_time" to 450.0,
                                    "horizontal" to true,
                                    "length" to 0.7,
                                    "radius" to 0.25,
                                ),
                            ),
                        ).toByteArray(),
                    )
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        val session = createTestViewerSession(http = http, scope = backgroundScope)
        session.setCapabilitiesForTest(caps)
        assertTrue(session.pathfindingState.value.isAvailable)

        val refreshed = session.refreshPathfinding().getOrThrow()
        assertTrue(refreshed.isAvailable)
        assertTrue(refreshed.canModifyNavMesh)
        assertEquals(NavMeshStatusState.PENDING, refreshed.navMeshStatus.state)
        assertEquals(1, refreshed.linksets.size)
        assertEquals(PathfindingLinksetUseType.STATIC_OBSTACLE, refreshed.linksets.first().useType)
        assertEquals(PathfindingWalkability(100, 90, 80, 70), refreshed.terrainWalkability)
        assertEquals(1, refreshed.characters.size)
        assertEquals("Town Cat", refreshed.characters.first().name)

        // Verify bounded response limits were passed for both small and large endpoints.
        val regionObjCall = http.calls.first { it.url == caps[Caps.CAP_REGION_OBJECTS] }
        assertEquals(Caps.MAX_PATHFINDING_OBJECTS_RESPONSE_BYTES, regionObjCall.maxResponseBytes)
        val agentStateCall = http.calls.first { it.url == caps[Caps.CAP_AGENT_STATE] }
        assertEquals(Caps.MAX_CAPABILITY_RESPONSE_BYTES, agentStateCall.maxResponseBytes)

        // Rebake transitions to BUILDING.
        val rebakeStatus = session.requestRebakeNavMesh().getOrThrow()
        assertEquals(NavMeshStatusState.BUILDING, rebakeStatus.state)
        assertTrue(session.pathfindingState.value.rebaking)

        // EventQueue NavMeshStatusUpdate transitions to COMPLETE immediately.
        session.onEvent(
            SimEvent("NavMeshStatusUpdate", mapOf("status" to "complete", "version" to 8)),
        )
        assertEquals(NavMeshStatusState.COMPLETE, session.pathfindingState.value.navMeshStatus.state)
        assertFalse(session.pathfindingState.value.rebaking)

        // Update linkset properties via PUT ObjectNavMeshProperties.
        val linksetResult = session.updatePathfindingLinkset(
            objectId = objectId,
            useType = PathfindingLinksetUseType.WALKABLE,
            walkability = PathfindingWalkability(90, 90, 90, 90),
        )
        assertTrue(linksetResult.isSuccess)
        assertEquals(PathfindingLinksetUseType.WALKABLE, session.pathfindingState.value.linksets.first().useType)
        assertEquals(NavMeshStatusState.PENDING, session.pathfindingState.value.navMeshStatus.state)

        // Update terrain walkability via PUT TerrainNavMeshProperties.
        val terrainResult = session.updateTerrainWalkability(PathfindingWalkability(75, 70, 60, 50))
        assertTrue(terrainResult.isSuccess)
        assertEquals(PathfindingWalkability(75, 70, 60, 50), session.pathfindingState.value.terrainWalkability)

        // EventQueue AgentStateUpdate revokes modify permission immediately.
        session.onEvent(
            SimEvent("AgentStateUpdate", mapOf("can_modify_navmesh" to false)),
        )
        assertFalse(session.pathfindingState.value.canModifyNavMesh)

        // Rebake and writes are rejected when can_modify_navmesh is false.
        assertTrue(session.requestRebakeNavMesh().isFailure)
        assertTrue(session.updateTerrainWalkability(PathfindingWalkability(100, 100, 100, 100)).isFailure)

        // Reset clears Pathfinding state cleanly (region change / disconnect).
        session.resetPathfindingState()
        assertFalse(session.pathfindingState.value.isAvailable)
        assertFalse(session.pathfindingState.value.canModifyNavMesh)
        assertTrue(session.pathfindingState.value.linksets.isEmpty())
        assertTrue(session.pathfindingState.value.characters.isEmpty())
    }

    @Test
    fun missingRetrieveNavMeshSrcSkipsAllHttpRequests() = runTest {
        val http = RecordingPathfindingHttp { HttpResponse(500, ByteArray(0)) }
        val session = createTestViewerSession(http = http, scope = backgroundScope)
        session.setCapabilitiesForTest(
            mapOf(
                Caps.CAP_AGENT_STATE to "https://sim.example.org/cap/agent-state",
                Caps.CAP_NAV_MESH_GENERATION_STATUS to "https://sim.example.org/cap/nav-status",
            ),
        )

        assertFalse(session.pathfindingState.value.isAvailable)
        val result = session.refreshPathfinding().getOrThrow()
        assertFalse(result.isAvailable)
        val rebakeFailure = session.requestRebakeNavMesh().exceptionOrNull() as? PathfindingException
        assertNotNull(rebakeFailure)
        assertEquals(PathfindingError.UnavailableInRegion, rebakeFailure?.error)
        assertEquals(PathfindingError.UnavailableInRegion, session.pathfindingState.value.lastErrorReason)
        assertTrue(http.calls.isEmpty())
    }

    @Test
    fun pathfindingFailuresEmitTypedExceptionsAndPopulateLastErrorReason() = runTest {
        val objectId = UUID.fromString("12345678-1234-4234-8234-123456789abc")
        var responder: (RecordedHttpCall) -> HttpResponse = { HttpResponse(503, ByteArray(0)) }
        val http = RecordingPathfindingHttp { call -> responder(call) }
        val session = createTestViewerSession(http = http, scope = backgroundScope)

        // 1. Missing capability for rebake
        session.setCapabilitiesForTest(
            mapOf(
                Caps.CAP_RETRIEVE_NAV_MESH_SRC to "https://sim.example.org/cap/src",
                Caps.CAP_AGENT_STATE to "https://sim.example.org/cap/agent",
            ),
        )
        responder = { call ->
            if (call.url.endsWith("/agent")) {
                HttpResponse(200, Llsd.toXml(mapOf("can_modify_navmesh" to true)).toByteArray())
            } else {
                HttpResponse(503, ByteArray(0))
            }
        }
        val missingCap = session.requestRebakeNavMesh().exceptionOrNull() as? PathfindingException
        assertEquals(PathfindingError.CapabilityUnavailable(Caps.CAP_NAV_MESH_GENERATION_STATUS), missingCap?.error)
        assertEquals(missingCap?.error, session.pathfindingState.value.lastErrorReason)

        // 2. Permission denied for terrain walkability
        session.setCapabilitiesForTest(
            mapOf(
                Caps.CAP_RETRIEVE_NAV_MESH_SRC to "https://sim.example.org/cap/src",
                Caps.CAP_AGENT_STATE to "https://sim.example.org/cap/agent",
                Caps.CAP_OBJECT_NAV_MESH_PROPERTIES to "https://sim.example.org/cap/obj",
                Caps.CAP_TERRAIN_NAV_MESH_PROPERTIES to "https://sim.example.org/cap/terrain",
                Caps.CAP_NAV_MESH_GENERATION_STATUS to "https://sim.example.org/cap/nav",
            ),
        )
        responder = { call ->
            if (call.url.endsWith("/agent")) {
                HttpResponse(200, Llsd.toXml(mapOf("can_modify_navmesh" to false)).toByteArray())
            } else {
                HttpResponse(503, ByteArray(0))
            }
        }
        session.fetchPathfindingAgentState()
        val permDenied = session.updateTerrainWalkability(PathfindingWalkability(100, 100, 100, 100))
            .exceptionOrNull() as? PathfindingException
        assertEquals(PathfindingError.PermissionDeniedTerrain, permDenied?.error)
        assertEquals(PathfindingError.PermissionDeniedTerrain, session.pathfindingState.value.lastErrorReason)

        // 3. Invalid UNKNOWN linkset useType
        responder = { call ->
            if (call.url.endsWith("/agent")) {
                HttpResponse(200, Llsd.toXml(mapOf("can_modify_navmesh" to true)).toByteArray())
            } else {
                HttpResponse(503, ByteArray(0))
            }
        }
        session.fetchPathfindingAgentState()
        val invalidType = session.updatePathfindingLinkset(objectId, PathfindingLinksetUseType.UNKNOWN)
            .exceptionOrNull() as? PathfindingException
        assertEquals(PathfindingError.InvalidLinksetUseType, invalidType?.error)
        assertEquals(PathfindingError.InvalidLinksetUseType, session.pathfindingState.value.lastErrorReason)

        // 4. HTTP status error on linkset update
        responder = { HttpResponse(502, ByteArray(0)) }
        val httpError = session.updatePathfindingLinkset(objectId, PathfindingLinksetUseType.WALKABLE)
            .exceptionOrNull() as? PathfindingException
        assertEquals(
            PathfindingError.HttpError(Caps.CAP_OBJECT_NAV_MESH_PROPERTIES, 502),
            httpError?.error,
        )
        assertEquals(httpError?.error, session.pathfindingState.value.lastErrorReason)

        // 5. Transport exception on refresh wraps into RefreshFailed
        responder = { throw RuntimeException("socket reset") }
        val transportError = session.refreshPathfinding().exceptionOrNull() as? PathfindingException
        assertEquals(PathfindingError.RefreshFailed, transportError?.error)
        assertEquals(PathfindingError.RefreshFailed, session.pathfindingState.value.lastErrorReason)
    }

    @Test
    fun cancellingRequestRebakeNavMeshResetsRebakingToFalse() = runTest {
        val postStarted = CompletableDeferred<Unit>()
        val holdPostForever = CompletableDeferred<HttpResponse>()
        val caps = mapOf(
            Caps.CAP_RETRIEVE_NAV_MESH_SRC to "https://sim.example.org/cap/src",
            Caps.CAP_AGENT_STATE to "https://sim.example.org/cap/agent",
            Caps.CAP_NAV_MESH_GENERATION_STATUS to "https://sim.example.org/cap/nav-status",
        )
        val suspendingHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = if (url == caps[Caps.CAP_AGENT_STATE]) {
                HttpResponse(200, Llsd.toXml(mapOf("can_modify_navmesh" to true)).toByteArray())
            } else {
                HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = postStarted.complete(Unit)
                return holdPostForever.await()
            }

            override suspend fun put(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }

        val session = createTestViewerSession(http = suspendingHttp, scope = backgroundScope)
        session.setCapabilitiesForTest(caps)
        val canModify = session.fetchPathfindingAgentState()
        assertTrue(canModify)

        val rebakeJob = launch {
            val _ = session.requestRebakeNavMesh()
        }
        postStarted.await()
        assertTrue(session.pathfindingState.value.rebaking)

        rebakeJob.cancelAndJoin()
        assertTrue(rebakeJob.isCancelled)
        assertFalse(session.pathfindingState.value.rebaking)
        assertEquals(NavMeshStatusState.UNKNOWN, session.pathfindingState.value.navMeshStatus.state)
    }

    @Test
    fun mutationsEnforcePermissionDeniedNavMeshAndMissingCapabilities() = runTest {
        val objectId = UUID.fromString("22345678-1234-4234-8234-123456789abc")
        var canModifyResponse = false
        val http = RecordingPathfindingHttp { call ->
            if (call.url.endsWith("/agent")) {
                HttpResponse(200, Llsd.toXml(mapOf("can_modify_navmesh" to canModifyResponse)).toByteArray())
            } else {
                HttpResponse(500, ByteArray(0))
            }
        }
        val session = createTestViewerSession(http = http, scope = backgroundScope)

        // 1. PermissionDeniedNavMesh for both requestRebakeNavMesh and updatePathfindingLinkset.
        session.setCapabilitiesForTest(
            mapOf(
                Caps.CAP_RETRIEVE_NAV_MESH_SRC to "https://sim.example.org/cap/src",
                Caps.CAP_AGENT_STATE to "https://sim.example.org/cap/agent",
                Caps.CAP_NAV_MESH_GENERATION_STATUS to "https://sim.example.org/cap/nav",
                Caps.CAP_OBJECT_NAV_MESH_PROPERTIES to "https://sim.example.org/cap/obj",
                Caps.CAP_TERRAIN_NAV_MESH_PROPERTIES to "https://sim.example.org/cap/terrain",
            ),
        )
        val rebakeDenied = session.requestRebakeNavMesh().exceptionOrNull() as? PathfindingException
        assertEquals(PathfindingError.PermissionDeniedNavMesh, rebakeDenied?.error)
        assertEquals(PathfindingError.PermissionDeniedNavMesh, session.pathfindingState.value.lastErrorReason)

        val linksetDenied = session.updatePathfindingLinkset(objectId, PathfindingLinksetUseType.WALKABLE)
            .exceptionOrNull() as? PathfindingException
        assertEquals(PathfindingError.PermissionDeniedNavMesh, linksetDenied?.error)
        assertEquals(PathfindingError.PermissionDeniedNavMesh, session.pathfindingState.value.lastErrorReason)

        // 2. Missing ObjectNavMeshProperties capability takes precedence over InvalidLinksetUseType.
        canModifyResponse = true
        session.setCapabilitiesForTest(
            mapOf(
                Caps.CAP_RETRIEVE_NAV_MESH_SRC to "https://sim.example.org/cap/src",
                Caps.CAP_AGENT_STATE to "https://sim.example.org/cap/agent",
            ),
        )
        val canModify = session.fetchPathfindingAgentState()
        assertTrue(canModify)

        val missingObjCap = session.updatePathfindingLinkset(objectId, PathfindingLinksetUseType.UNKNOWN)
            .exceptionOrNull() as? PathfindingException
        assertEquals(
            PathfindingError.CapabilityUnavailable(Caps.CAP_OBJECT_NAV_MESH_PROPERTIES),
            missingObjCap?.error,
        )
        assertEquals(missingObjCap?.error, session.pathfindingState.value.lastErrorReason)

        // 3. Missing TerrainNavMeshProperties capability.
        val missingTerrainCap = session.updateTerrainWalkability(PathfindingWalkability(80, 80, 80, 80))
            .exceptionOrNull() as? PathfindingException
        assertEquals(
            PathfindingError.CapabilityUnavailable(Caps.CAP_TERRAIN_NAV_MESH_PROPERTIES),
            missingTerrainCap?.error,
        )
        assertEquals(missingTerrainCap?.error, session.pathfindingState.value.lastErrorReason)
    }

    @Test
    fun propertyMutationsTransitionCleanNavMeshToPendingAndPreserveDirtyOrBuildingStates() = runTest {
        val objectId = UUID.fromString("32345678-1234-4234-8234-123456789abc")
        val caps = mapOf(
            Caps.CAP_RETRIEVE_NAV_MESH_SRC to "https://sim.example.org/cap/src",
            Caps.CAP_AGENT_STATE to "https://sim.example.org/cap/agent",
            Caps.CAP_NAV_MESH_GENERATION_STATUS to "https://sim.example.org/cap/nav",
            Caps.CAP_OBJECT_NAV_MESH_PROPERTIES to "https://sim.example.org/cap/obj",
            Caps.CAP_TERRAIN_NAV_MESH_PROPERTIES to "https://sim.example.org/cap/terrain",
        )
        var failRebakeWithStatus: Int? = null
        val http = RecordingPathfindingHttp { call ->
            when {
                call.method == "GET" && call.url == caps[Caps.CAP_AGENT_STATE] -> {
                    HttpResponse(200, Llsd.toXml(mapOf("can_modify_navmesh" to true)).toByteArray())
                }

                call.method == "PUT" && call.url == caps[Caps.CAP_OBJECT_NAV_MESH_PROPERTIES] -> {
                    HttpResponse(200, ByteArray(0))
                }

                call.method == "PUT" && call.url == caps[Caps.CAP_TERRAIN_NAV_MESH_PROPERTIES] -> {
                    HttpResponse(200, ByteArray(0))
                }

                call.method == "POST" && call.url == caps[Caps.CAP_NAV_MESH_GENERATION_STATUS] -> {
                    val status = failRebakeWithStatus
                    if (status != null) {
                        HttpResponse(status, ByteArray(0))
                    } else {
                        HttpResponse(200, ByteArray(0))
                    }
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val session = createTestViewerSession(http = http, scope = backgroundScope)
        session.setCapabilitiesForTest(caps)

        // UNKNOWN -> PENDING via updateTerrainWalkability.
        assertEquals(NavMeshStatusState.UNKNOWN, session.pathfindingState.value.navMeshStatus.state)
        assertTrue(session.updateTerrainWalkability(PathfindingWalkability(85, 80, 75, 70)).isSuccess)
        assertEquals(NavMeshStatusState.PENDING, session.pathfindingState.value.navMeshStatus.state)

        // COMPLETE -> PENDING via updateTerrainWalkability.
        session.onEvent(SimEvent("NavMeshStatusUpdate", mapOf("status" to "complete", "version" to 2)))
        assertEquals(NavMeshStatusState.COMPLETE, session.pathfindingState.value.navMeshStatus.state)
        assertTrue(session.updateTerrainWalkability(PathfindingWalkability(65, 60, 55, 50)).isSuccess)
        assertEquals(NavMeshStatusState.PENDING, session.pathfindingState.value.navMeshStatus.state)

        // UNKNOWN -> PENDING via updatePathfindingLinkset.
        session.onEvent(SimEvent("NavMeshStatusUpdate", mapOf("status" to "unknown", "version" to 3)))
        assertEquals(NavMeshStatusState.UNKNOWN, session.pathfindingState.value.navMeshStatus.state)
        assertTrue(session.updatePathfindingLinkset(objectId, PathfindingLinksetUseType.WALKABLE).isSuccess)
        assertEquals(NavMeshStatusState.PENDING, session.pathfindingState.value.navMeshStatus.state)

        // BUILDING is preserved when property mutations run.
        session.onEvent(SimEvent("NavMeshStatusUpdate", mapOf("status" to "building", "version" to 4)))
        assertEquals(NavMeshStatusState.BUILDING, session.pathfindingState.value.navMeshStatus.state)
        assertTrue(session.updatePathfindingLinkset(objectId, PathfindingLinksetUseType.STATIC_OBSTACLE).isSuccess)
        assertEquals(NavMeshStatusState.BUILDING, session.pathfindingState.value.navMeshStatus.state)
        assertTrue(session.updateTerrainWalkability(PathfindingWalkability(50, 50, 50, 50)).isSuccess)
        assertEquals(NavMeshStatusState.BUILDING, session.pathfindingState.value.navMeshStatus.state)

        // Rebake HTTP error resets rebaking to false and records typed HttpError.
        failRebakeWithStatus = 503
        val rebakeError = session.requestRebakeNavMesh().exceptionOrNull() as? PathfindingException
        assertEquals(
            PathfindingError.HttpError(Caps.CAP_NAV_MESH_GENERATION_STATUS, 503),
            rebakeError?.error,
        )
        assertFalse(session.pathfindingState.value.rebaking)
        assertEquals(rebakeError?.error, session.pathfindingState.value.lastErrorReason)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun refreshPathfindingFetchesAllSixCapabilitiesConcurrently() = runTest {
        val objectId = UUID.fromString("42345678-1234-4234-8234-123456789abc")
        val charId = UUID.fromString("52345678-1234-4234-8234-123456789abc")
        val regionId = UUID.fromString("62345678-1234-4234-8234-123456789abc")
        val requestDelayMs = 200L

        val caps = mapOf(
            Caps.CAP_RETRIEVE_NAV_MESH_SRC to "http://sim1042.agni.lindenlab.com:12046/cap/retrieve-src-opaque",
            Caps.CAP_AGENT_STATE to "http://sim1042.agni.lindenlab.com:12046/cap/agent-state-1",
            Caps.CAP_NAV_MESH_GENERATION_STATUS to "https://sim1042.agni.lindenlab.com:12043/cap/nav-status-2",
            Caps.CAP_REGION_OBJECTS to "https://sim1042.agni.lindenlab.com:12043/cap/region-objects-3",
            Caps.CAP_OBJECT_NAV_MESH_PROPERTIES to "https://sim1042.agni.lindenlab.com:12043/cap/obj-nav-4",
            Caps.CAP_TERRAIN_NAV_MESH_PROPERTIES to "https://sim1042.agni.lindenlab.com:12043/cap/terrain-nav-5",
            Caps.CAP_CHARACTER_PROPERTIES to "https://sim1042.agni.lindenlab.com:12043/cap/char-props-6",
        )

        val inFlight = AtomicInteger(0)
        val peakInFlight = AtomicInteger(0)
        val requestedUrls = mutableListOf<String>()
        val requestedCapsByUrl = mutableMapOf<String, Int>()

        val delayedHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val active = inFlight.incrementAndGet()
                val _ = peakInFlight.accumulateAndGet(active, ::maxOf)
                synchronized(requestedUrls) {
                    val _ = requestedUrls.add(url)
                    val _ = requestedCapsByUrl.put(url, maxResponseBytes)
                }
                try {
                    delay(requestDelayMs)
                    return when (url) {
                        caps[Caps.CAP_AGENT_STATE] -> {
                            HttpResponse(200, Llsd.toXml(mapOf("can_modify_navmesh" to true)).toByteArray())
                        }

                        caps[Caps.CAP_NAV_MESH_GENERATION_STATUS] -> {
                            HttpResponse(
                                200,
                                Llsd.toXml(mapOf("status" to "complete", "version" to 12, "region_id" to regionId)).toByteArray(),
                            )
                        }

                        caps[Caps.CAP_REGION_OBJECTS] -> {
                            HttpResponse(
                                200,
                                Llsd.toXml(
                                    mapOf(
                                        objectId.toString() to mapOf(
                                            "name" to "Harbor Pier",
                                            "is_modifiable" to true,
                                            "landimpact" to 9,
                                        ),
                                    ),
                                ).toByteArray(),
                            )
                        }

                        caps[Caps.CAP_OBJECT_NAV_MESH_PROPERTIES] -> {
                            HttpResponse(
                                200,
                                Llsd.toXml(
                                    mapOf(
                                        objectId.toString() to mapOf(
                                            "use_type" to 0,
                                            "a" to 95,
                                            "b" to 85,
                                            "c" to 75,
                                            "d" to 65,
                                        ),
                                    ),
                                ).toByteArray(),
                            )
                        }

                        caps[Caps.CAP_TERRAIN_NAV_MESH_PROPERTIES] -> {
                            HttpResponse(200, Llsd.toXml(mapOf("a" to 90, "b" to 80, "c" to 70, "d" to 60)).toByteArray())
                        }

                        caps[Caps.CAP_CHARACTER_PROPERTIES] -> {
                            HttpResponse(
                                200,
                                Llsd.toXml(
                                    mapOf(
                                        charId.toString() to mapOf(
                                            "name" to "Harbor Gull",
                                            "cpu_time" to 320.0,
                                            "horizontal" to true,
                                            "length" to 0.6,
                                            "radius" to 0.2,
                                        ),
                                    ),
                                ).toByteArray(),
                            )
                        }

                        else -> HttpResponse(404, ByteArray(0))
                    }
                } finally {
                    val _ = inFlight.decrementAndGet()
                }
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun put(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }

        val session = createTestViewerSession(http = delayedHttp, scope = backgroundScope)
        session.setCapabilitiesForTest(caps)

        val startTime = testScheduler.currentTime
        val refreshed = session.refreshPathfinding().getOrThrow()
        val elapsedMs = testScheduler.currentTime - startTime

        assertEquals(requestDelayMs, elapsedMs)
        assertEquals(6, peakInFlight.get())
        assertEquals(6, requestedUrls.size)
        assertEquals(Caps.MAX_CAPABILITY_RESPONSE_BYTES, requestedCapsByUrl[caps[Caps.CAP_AGENT_STATE]])
        assertEquals(Caps.MAX_CAPABILITY_RESPONSE_BYTES, requestedCapsByUrl[caps[Caps.CAP_NAV_MESH_GENERATION_STATUS]])
        assertEquals(Caps.MAX_PATHFINDING_OBJECTS_RESPONSE_BYTES, requestedCapsByUrl[caps[Caps.CAP_REGION_OBJECTS]])
        assertEquals(Caps.MAX_PATHFINDING_OBJECTS_RESPONSE_BYTES, requestedCapsByUrl[caps[Caps.CAP_OBJECT_NAV_MESH_PROPERTIES]])
        assertEquals(Caps.MAX_CAPABILITY_RESPONSE_BYTES, requestedCapsByUrl[caps[Caps.CAP_TERRAIN_NAV_MESH_PROPERTIES]])
        assertEquals(Caps.MAX_PATHFINDING_OBJECTS_RESPONSE_BYTES, requestedCapsByUrl[caps[Caps.CAP_CHARACTER_PROPERTIES]])

        assertTrue(refreshed.isAvailable)
        assertTrue(refreshed.loaded)
        assertFalse(refreshed.loading)
        assertTrue(refreshed.canModifyNavMesh)
        assertEquals(NavMeshStatusState.COMPLETE, refreshed.navMeshStatus.state)
        assertEquals(12, refreshed.navMeshStatus.version)
        assertEquals(regionId, refreshed.navMeshStatus.regionId)
        assertEquals(1, refreshed.linksets.size)
        assertEquals("Harbor Pier", refreshed.linksets.first().name)
        assertEquals(PathfindingLinksetUseType.WALKABLE, refreshed.linksets.first().useType)
        assertEquals(PathfindingWalkability(95, 85, 75, 65), refreshed.linksets.first().walkability)
        assertEquals(PathfindingWalkability(90, 80, 70, 60), refreshed.terrainWalkability)
        assertEquals(1, refreshed.characters.size)
        assertEquals("Harbor Gull", refreshed.characters.first().name)
    }

    @Test
    fun refreshPathfindingFailureCancelsSiblingRequestsAndClearsLoading() = runTest {
        val caps = mapOf(
            Caps.CAP_RETRIEVE_NAV_MESH_SRC to "https://sim.example.org/cap/src",
            Caps.CAP_AGENT_STATE to "https://sim.example.org/cap/agent",
            Caps.CAP_NAV_MESH_GENERATION_STATUS to "https://sim.example.org/cap/nav-status",
            Caps.CAP_REGION_OBJECTS to "https://sim.example.org/cap/region-objects",
            Caps.CAP_OBJECT_NAV_MESH_PROPERTIES to "https://sim.example.org/cap/obj-nav",
            Caps.CAP_TERRAIN_NAV_MESH_PROPERTIES to "https://sim.example.org/cap/terrain",
            Caps.CAP_CHARACTER_PROPERTIES to "https://sim.example.org/cap/chars",
        )

        val startedCount = AtomicInteger(0)
        val cancelledSiblings = AtomicInteger(0)
        val allSixStarted = CompletableDeferred<Unit>()
        val holdForever = CompletableDeferred<HttpResponse>()

        val failingHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                if (url == caps[Caps.CAP_REGION_OBJECTS]) {
                    if (startedCount.incrementAndGet() == 6) {
                        val _ = allSixStarted.complete(Unit)
                    }
                    allSixStarted.await()
                    return HttpResponse(503, ByteArray(0))
                }
                return try {
                    if (startedCount.incrementAndGet() == 6) {
                        val _ = allSixStarted.complete(Unit)
                    }
                    holdForever.await()
                } catch (e: CancellationException) {
                    val _ = cancelledSiblings.incrementAndGet()
                    throw e
                }
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun put(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }

        val session = createTestViewerSession(http = failingHttp, scope = backgroundScope)
        session.setCapabilitiesForTest(caps)

        val result = session.refreshPathfinding()
        assertTrue(result.isFailure)
        val error = result.exceptionOrNull() as? PathfindingException
        assertEquals(
            PathfindingError.HttpError(Caps.CAP_REGION_OBJECTS, 503),
            error?.error,
        )
        assertEquals(5, cancelledSiblings.get())
        assertFalse(session.pathfindingState.value.loading)
        assertEquals(
            PathfindingError.HttpError(Caps.CAP_REGION_OBJECTS, 503),
            session.pathfindingState.value.lastErrorReason,
        )
    }

    @Test
    fun cancellingRefreshPathfindingCancelsChildRequestsAndResetsLoading() = runTest {
        val caps = mapOf(
            Caps.CAP_RETRIEVE_NAV_MESH_SRC to "https://sim.example.org/cap/src",
            Caps.CAP_AGENT_STATE to "https://sim.example.org/cap/agent",
            Caps.CAP_NAV_MESH_GENERATION_STATUS to "https://sim.example.org/cap/nav-status",
            Caps.CAP_REGION_OBJECTS to "https://sim.example.org/cap/region-objects",
            Caps.CAP_OBJECT_NAV_MESH_PROPERTIES to "https://sim.example.org/cap/obj-nav",
            Caps.CAP_TERRAIN_NAV_MESH_PROPERTIES to "https://sim.example.org/cap/terrain",
            Caps.CAP_CHARACTER_PROPERTIES to "https://sim.example.org/cap/chars",
        )

        val startedCount = AtomicInteger(0)
        val cancelledChildren = AtomicInteger(0)
        val allSixStarted = CompletableDeferred<Unit>()
        val holdForever = CompletableDeferred<HttpResponse>()

        val suspendingHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                if (startedCount.incrementAndGet() == 6) {
                    val _ = allSixStarted.complete(Unit)
                }
                return try {
                    holdForever.await()
                } catch (e: CancellationException) {
                    val _ = cancelledChildren.incrementAndGet()
                    throw e
                }
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun put(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }

        val session = createTestViewerSession(http = suspendingHttp, scope = backgroundScope)
        session.setCapabilitiesForTest(caps)

        val refreshJob = launch {
            val _ = session.refreshPathfinding()
        }
        allSixStarted.await()
        assertTrue(session.pathfindingState.value.loading)

        refreshJob.cancelAndJoin()
        assertTrue(refreshJob.isCancelled)
        assertEquals(6, cancelledChildren.get())
        assertFalse(session.pathfindingState.value.loading)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun rlvaInteractAndEditLocksBlockAllPathfindingMutationsWithZeroHttpRequests() = runTest {
        val objectId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val lockSourceId = UUID.fromString("99999999-8888-7777-6666-555555555555")
        val caps = mapOf(
            Caps.CAP_RETRIEVE_NAV_MESH_SRC to "http://sim1042.agni.lindenlab.com:12046/cap/retrieve-src",
            Caps.CAP_AGENT_STATE to "https://sim1042.agni.lindenlab.com:12043/cap/agent-state",
            Caps.CAP_NAV_MESH_GENERATION_STATUS to "https://sim1042.agni.lindenlab.com:12043/cap/nav-status",
            Caps.CAP_OBJECT_NAV_MESH_PROPERTIES to "https://sim1042.agni.lindenlab.com:12043/cap/obj-nav",
            Caps.CAP_TERRAIN_NAV_MESH_PROPERTIES to "https://sim1042.agni.lindenlab.com:12043/cap/terrain-nav",
        )
        val http = RecordingPathfindingHttp { HttpResponse(200, Llsd.toXml(mapOf("can_modify_navmesh" to true)).toByteArray()) }
        val session = createTestViewerSession(http = http, scope = backgroundScope)
        session.setCapabilitiesForTest(caps)
        session.setRlvaEnabled(true)

        val notices = mutableListOf<ViewerNotice>()
        val noticeJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            session.notices.collect { notices += it }
        }

        val cases = listOf(
            Triple("@interact=n", PathfindingError.RlvaInteractRestricted, SessionNoticeReason.RlvaInteractRestricted),
            Triple("@edit=n", PathfindingError.RlvaEditRestricted, SessionNoticeReason.RlvaEditRestricted),
            Triple("@editworld=n", PathfindingError.RlvaEditRestricted, SessionNoticeReason.RlvaEditRestricted),
        )

        for ((command, expectedError, expectedNotice) in cases) {
            session.rlva.clearAll()
            notices.clear()
            val _ = session.rlva.processCommand(lockSourceId, "Collar", command)

            // Side-effect-free query returns the typed block reason without emitting a notice.
            assertEquals(expectedNotice, session.rlvaLandEditBlockReason())
            assertTrue("Query must be side-effect-free for $command", notices.isEmpty())

            val rebake = session.requestRebakeNavMesh()
            assertTrue("Expected rebake blocked under $command", rebake.isFailure)
            assertEquals(expectedError, (rebake.exceptionOrNull() as? PathfindingException)?.error)
            assertEquals(expectedError, session.pathfindingState.value.lastErrorReason)

            val linkset = session.updatePathfindingLinkset(
                objectId = objectId,
                useType = PathfindingLinksetUseType.WALKABLE,
                walkability = PathfindingWalkability(100, 90, 80, 70),
            )
            assertTrue("Expected linkset update blocked under $command", linkset.isFailure)
            assertEquals(expectedError, (linkset.exceptionOrNull() as? PathfindingException)?.error)
            assertEquals(expectedError, session.pathfindingState.value.lastErrorReason)

            val terrain = session.updateTerrainWalkability(PathfindingWalkability(80, 80, 80, 80))
            assertTrue("Expected terrain update blocked under $command", terrain.isFailure)
            assertEquals(expectedError, (terrain.exceptionOrNull() as? PathfindingException)?.error)
            assertEquals(expectedError, session.pathfindingState.value.lastErrorReason)

            // Zero HTTP requests (not even AgentState fetch) may leave the client.
            assertTrue("Expected zero HTTP calls under $command, got ${http.calls}", http.calls.isEmpty())
            val emittedReasons = notices.filterIsInstance<ViewerNotice.Error>().map { it.typedReason }
            assertEquals(listOf(expectedNotice, expectedNotice, expectedNotice), emittedReasons)
        }

        // Disabling RLVa restores the fast path.
        session.setRlvaEnabled(false)
        assertNull(session.rlvaLandEditBlockReason())
        noticeJob.cancel()
    }

    @Test
    fun rlvaObjectSpecificEditRulesControlUpdatePathfindingLinksetPerTarget() = runTest {
        val blockedId = UUID.fromString("aaaaaaaa-1111-2222-3333-444444444444")
        val allowedId = UUID.fromString("bbbbbbbb-1111-2222-3333-444444444444")
        val lockSourceId = UUID.fromString("cccccccc-1111-2222-3333-444444444444")
        val caps = mapOf(
            Caps.CAP_RETRIEVE_NAV_MESH_SRC to "http://sim1042.agni.lindenlab.com:12046/cap/retrieve-src",
            Caps.CAP_AGENT_STATE to "https://sim1042.agni.lindenlab.com:12043/cap/agent-state",
            Caps.CAP_OBJECT_NAV_MESH_PROPERTIES to "https://sim1042.agni.lindenlab.com:12043/cap/obj-nav",
        )
        val http = RecordingPathfindingHttp { call ->
            when {
                call.method == "GET" && call.url == caps[Caps.CAP_AGENT_STATE] ->
                    HttpResponse(200, Llsd.toXml(mapOf("can_modify_navmesh" to true)).toByteArray())

                call.method == "PUT" && call.url == caps[Caps.CAP_OBJECT_NAV_MESH_PROPERTIES] ->
                    HttpResponse(200, ByteArray(0))

                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val session = createTestViewerSession(http = http, scope = backgroundScope)
        session.setCapabilitiesForTest(caps)
        session.setRlvaEnabled(true)

        // 1. @editobj:<blockedId>=n blocks blockedId with zero HTTP calls, while allowedId succeeds.
        val _ = session.rlva.processCommand(lockSourceId, "Lock", "@editobj:$blockedId=n")
        assertEquals(SessionNoticeReason.RlvaEditRestricted, session.rlvaLandEditBlockReason(objectId = blockedId))
        assertNull(session.rlvaLandEditBlockReason(objectId = allowedId))

        val blockedResult = session.updatePathfindingLinkset(blockedId, PathfindingLinksetUseType.STATIC_OBSTACLE)
        assertTrue(blockedResult.isFailure)
        assertEquals(PathfindingError.RlvaEditRestricted, (blockedResult.exceptionOrNull() as? PathfindingException)?.error)
        assertTrue(http.calls.isEmpty())

        val allowedResult = session.updatePathfindingLinkset(allowedId, PathfindingLinksetUseType.STATIC_OBSTACLE)
        assertTrue("Expected non-blocked linkset update to succeed", allowedResult.isSuccess)
        assertEquals(1, http.calls.count { it.method == "PUT" && it.url == caps[Caps.CAP_OBJECT_NAV_MESH_PROPERTIES] })

        // 2. @editworld=n with @editworld:<allowedId>=add blocks blockedId and allows allowedId.
        http.calls.clear()
        session.rlva.clearAll()
        val _ = session.rlva.processCommand(lockSourceId, "Lock", "@editworld=n,editworld:$allowedId=add")
        assertEquals(SessionNoticeReason.RlvaEditRestricted, session.rlvaLandEditBlockReason())
        assertEquals(SessionNoticeReason.RlvaEditRestricted, session.rlvaLandEditBlockReason(objectId = blockedId))
        assertNull(session.rlvaLandEditBlockReason(objectId = allowedId))

        val blockedByWorld = session.updatePathfindingLinkset(blockedId, PathfindingLinksetUseType.WALKABLE)
        assertTrue(blockedByWorld.isFailure)
        assertEquals(PathfindingError.RlvaEditRestricted, (blockedByWorld.exceptionOrNull() as? PathfindingException)?.error)
        assertTrue(http.calls.isEmpty())

        val allowedByException = session.updatePathfindingLinkset(allowedId, PathfindingLinksetUseType.WALKABLE)
        assertTrue("Expected @editworld:<uuid>=add exception to succeed", allowedByException.isSuccess)
        assertEquals(1, http.calls.count { it.method == "PUT" && it.url == caps[Caps.CAP_OBJECT_NAV_MESH_PROPERTIES] })
    }
}
