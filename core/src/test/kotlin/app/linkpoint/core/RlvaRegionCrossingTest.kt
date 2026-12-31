package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.LookAtTargetType
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

class RlvaRegionCrossingTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }

    private fun scope() = liveIoTestScope()

    private fun login(sim: FakeSim) = LoginResult(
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
        buddies = emptyList(),
        inventoryRootId = null,
        mfaHash = null,
        raw = emptyMap(),
    )

    @Test fun regionCrossingPreservesSeatedLinksetAndWornAttachmentRlvaLocksWhileReleasingWorldLocks() = runBlocking {
        FakeSim("West", 1000, 1001).use { west ->
            FakeSim("East", 1001, 1001).use { east ->
                val sc = scope()
                val s = createTestViewerSession(http = noHttp, scope = sc)
                try {
                    s.connect(login(west))
                    val _ = s.region.awaitStateValue(what = "West region") { it?.takeIf { r -> r.name == "West" } }

                    val vehicleRootId = UUID.fromString("10000000-0000-4000-8000-000000000401")
                    val vehicleChildId = UUID.fromString("10000000-0000-4000-8000-000000000402")
                    val bodyAttachId = UUID.fromString("10000000-0000-4000-8000-000000000403")
                    val worldObjId = UUID.fromString("10000000-0000-4000-8000-000000000404")
                    val otherAvatarId = UUID.fromString("10000000-0000-4000-8000-000000000405")
                    val otherAttachId = UUID.fromString("10000000-0000-4000-8000-000000000406")

                    s.scene.putForTest(
                        SimObject(
                            localId = 800L,
                            fullId = vehicleRootId,
                            parentId = 0L,
                            pcode = PCode.PRIM,
                            attachmentPoint = 0,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 801L,
                            fullId = vehicleChildId,
                            parentId = 800L,
                            pcode = PCode.PRIM,
                            attachmentPoint = 0,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 1L,
                            fullId = west.agent,
                            parentId = 800L,
                            pcode = PCode.AVATAR,
                            attachmentPoint = 0,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 802L,
                            fullId = bodyAttachId,
                            parentId = 1L,
                            pcode = PCode.PRIM,
                            attachmentPoint = 1, // Chest
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 803L,
                            fullId = worldObjId,
                            parentId = 0L,
                            pcode = PCode.PRIM,
                            attachmentPoint = 0,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 804L,
                            fullId = otherAvatarId,
                            parentId = 0L,
                            pcode = PCode.AVATAR,
                            attachmentPoint = 0,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 805L,
                            fullId = otherAttachId,
                            parentId = 804L,
                            pcode = PCode.PRIM,
                            attachmentPoint = 1, // Chest on another avatar
                        ),
                    )

                    assertTrue(s.sitOn(vehicleRootId))
                    val sitResp = WireWriter()
                        .uuid(vehicleRootId)
                        .bool(false)
                        .vec3(0f, 0f, 0.5f)
                        .quat(0f, 0f, 0f)
                        .vec3(0f, -3f, 1.5f)
                        .vec3(0f, 1f, 0.5f)
                        .bool(false)
                        .toByteArray()
                    west.inject(Outgoing(Msg.AvatarSitResponse, sitResp, true))
                    val _ = s.isSeated.awaitState(what = "avatar seated on vehicle") { it }

                    s.setRlvaEnabled(true)
                    val _ = s.rlva.processCommand(vehicleRootId, "Speedboat", "@unsit=n")
                    val _ = s.rlva.processCommand(vehicleChildId, "Dashboard", "@camunlock=n,setsphere:2/8=n")
                    val _ = s.rlva.processCommand(bodyAttachId, "Collar", "@detach=n")
                    val _ = s.rlva.processCommand(worldObjId, "Pier Sign", "@fly=n")
                    val _ = s.rlva.processCommand(otherAttachId, "Other HUD", "@shownames=n")

                    assertFalse(s.rlva.canUnsit())
                    assertFalse(s.rlva.canUnlockCamera())
                    assertTrue(s.rlva.visionSphereState().active)
                    assertTrue(s.rlva.isObjectDetachLocked(bodyAttachId))
                    assertFalse(s.rlva.canFly())
                    assertFalse(s.rlva.canShowNames())

                    s.enterSimulator(
                        ip = "127.0.0.1",
                        port = east.socket.localPort,
                        seedCapability = "",
                        clearFlight = false,
                        isRegionCrossing = true,
                        startCapabilities = false,
                    )

                    assertTrue("Avatar should remain seated across region crossing", s.isSeated.value)
                    assertFalse("Seated vehicle root @unsit=n must survive region crossing", s.rlva.canUnsit())
                    assertFalse("Seated vehicle child @camunlock=n must survive region crossing", s.rlva.canUnlockCamera())
                    assertTrue("Seated vehicle child vision sphere must survive region crossing", s.rlva.visionSphereState().active)
                    assertEquals(2f, s.rlva.visionSphereState().distMinMeters, 0.001f)
                    assertEquals(8f, s.rlva.visionSphereState().distMaxMeters, 0.001f)
                    assertTrue("Worn attachment @detach=n must survive region crossing", s.rlva.isObjectDetachLocked(bodyAttachId))

                    assertTrue("Departed world object @fly=n must be released on region crossing", s.rlva.canFly())
                    assertTrue("Other avatar's attachment @shownames=n must be released on region crossing", s.rlva.canShowNames())

                    assertEquals(
                        setOf(vehicleRootId, vehicleChildId, bodyAttachId),
                        s.rlvaRestrictions.value.map { it.objectId }.toSet(),
                    )
                    assertTrue(s.rlvaVisionSphere.value.active)
                } finally {
                    s.logout()
                    sc.cancel()
                }
            }
        }
    }

    @Test fun teleportReleasesSeatedLinksetAndWorldRlvaLocksWhilePreservingWornAttachmentLocks() = runBlocking {
        FakeSim("West", 1000, 1001).use { west ->
            FakeSim("East", 1001, 1001).use { east ->
                val sc = scope()
                val s = createTestViewerSession(http = noHttp, scope = sc)
                try {
                    s.connect(login(west))
                    val _ = s.region.awaitStateValue(what = "West region") { it?.takeIf { r -> r.name == "West" } }

                    val vehicleRootId = UUID.fromString("10000000-0000-4000-8000-000000000501")
                    val vehicleChildId = UUID.fromString("10000000-0000-4000-8000-000000000502")
                    val bodyAttachId = UUID.fromString("10000000-0000-4000-8000-000000000503")
                    val worldObjId = UUID.fromString("10000000-0000-4000-8000-000000000504")

                    s.scene.putForTest(
                        SimObject(
                            localId = 900L,
                            fullId = vehicleRootId,
                            parentId = 0L,
                            pcode = PCode.PRIM,
                            attachmentPoint = 0,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 901L,
                            fullId = vehicleChildId,
                            parentId = 900L,
                            pcode = PCode.PRIM,
                            attachmentPoint = 0,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 1L,
                            fullId = west.agent,
                            parentId = 900L,
                            pcode = PCode.AVATAR,
                            attachmentPoint = 0,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 902L,
                            fullId = bodyAttachId,
                            parentId = 1L,
                            pcode = PCode.PRIM,
                            attachmentPoint = 1, // Chest
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 903L,
                            fullId = worldObjId,
                            parentId = 0L,
                            pcode = PCode.PRIM,
                            attachmentPoint = 0,
                        ),
                    )

                    assertTrue(s.sitOn(vehicleRootId))
                    val sitResp = WireWriter()
                        .uuid(vehicleRootId)
                        .bool(false)
                        .vec3(0f, 0f, 0.5f)
                        .quat(0f, 0f, 0f)
                        .vec3(0f, -3f, 1.5f)
                        .vec3(0f, 1f, 0.5f)
                        .bool(false)
                        .toByteArray()
                    west.inject(Outgoing(Msg.AvatarSitResponse, sitResp, true))
                    val _ = s.isSeated.awaitState(what = "avatar seated on vehicle") { it }

                    s.setRlvaEnabled(true)
                    val _ = s.rlva.processCommand(vehicleRootId, "Speedboat", "@unsit=n")
                    val _ = s.rlva.processCommand(vehicleChildId, "Dashboard", "@camunlock=n,setsphere:2/8=n")
                    val _ = s.rlva.processCommand(bodyAttachId, "Collar", "@detach=n")
                    val _ = s.rlva.processCommand(worldObjId, "Pier Sign", "@fly=n")

                    s.enterSimulator(
                        ip = "127.0.0.1",
                        port = east.socket.localPort,
                        seedCapability = "",
                        clearFlight = true,
                        isRegionCrossing = false,
                        startCapabilities = false,
                    )

                    assertFalse("Avatar should be unseated on teleport", s.isSeated.value)
                    assertTrue("Seated vehicle root @unsit=n must be released on teleport", s.rlva.canUnsit())
                    assertTrue("Seated vehicle child @camunlock=n must be released on teleport", s.rlva.canUnlockCamera())
                    assertFalse("Seated vehicle child vision sphere must be released on teleport", s.rlva.visionSphereState().active)
                    assertTrue("Departed world object @fly=n must be released on teleport", s.rlva.canFly())
                    assertTrue("Worn attachment @detach=n must survive teleport", s.rlva.isObjectDetachLocked(bodyAttachId))

                    assertEquals(
                        setOf(bodyAttachId),
                        s.rlvaRestrictions.value.map { it.objectId }.toSet(),
                    )
                    assertFalse(s.rlvaVisionSphere.value.active)
                } finally {
                    s.logout()
                    sc.cancel()
                }
            }
        }
    }

    @Test fun retainObjectsPrunesNonWhitelistedEntriesAndPreservesStandOrigin() {
        val engine = RlvaEngine(enabled = true)
        val keptId = UUID.fromString("10000000-0000-4000-8000-000000000601")
        val prunedId = UUID.fromString("10000000-0000-4000-8000-000000000602")
        val sphereOnlyId = UUID.fromString("10000000-0000-4000-8000-000000000603")

        assertFalse("Empty engine should report nothing removed", engine.retainObjects(emptySet()))

        val _ = engine.processCommand(keptId, "Collar", "@detach=n,standtp=n")
        val _ = engine.processCommand(prunedId, "World Trap", "@fly=n,setsphere:1/4=n")
        val _ = engine.processCommand(sphereOnlyId, "Fog Emitter", "@setsphere_distmin:2=force")
        engine.recordStandOrigin(regionHandle = 0x1234L, localX = 10f, localY = 20f, localZ = 30f)

        assertFalse(
            "Retaining all tracked objects should remove nothing",
            engine.retainObjects(setOf(keptId, prunedId, sphereOnlyId)),
        )
        assertFalse(engine.canFly())
        assertTrue(engine.visionSphereState().active)

        assertTrue(
            "Pruning non-whitelisted objects should return true",
            engine.retainObjects(setOf(keptId)),
        )
        assertTrue("Pruned object restriction must be released", engine.canFly())
        assertFalse("Pruned object vision sphere must be released", engine.visionSphereState().active)
        assertTrue("Kept object restriction must survive", engine.isObjectDetachLocked(keptId))
        assertEquals(setOf(keptId), engine.activeRestrictions().map { it.objectId }.toSet())
        assertEquals(0x1234L, engine.currentStandOrigin()?.regionHandle)

        assertFalse("Second retain with same whitelist should remove nothing", engine.retainObjects(setOf(keptId)))

        assertTrue("Retaining empty set should remove remaining objects", engine.retainObjects(emptySet()))
        assertTrue(engine.activeRestrictions().isEmpty())
        assertEquals(
            "standOrigin must remain untouched by retainObjects",
            0x1234L,
            engine.currentStandOrigin()?.regionHandle,
        )
    }

    @Test fun regionCrossingReleasesUnstreamedWorldRlvaLocksAndVisionSpheres() = runBlocking {
        FakeSim("West", 1000, 1001).use { west ->
            FakeSim("East", 1001, 1001).use { east ->
                val sc = scope()
                val s = createTestViewerSession(http = noHttp, scope = sc)
                try {
                    s.connect(login(west))
                    val _ = s.region.awaitStateValue(what = "West region") { it?.takeIf { r -> r.name == "West" } }

                    val vehicleRootId = UUID.fromString("10000000-0000-4000-8000-000000000701")
                    val bodyAttachId = UUID.fromString("10000000-0000-4000-8000-000000000702")
                    val unstreamedWorldId = UUID.fromString("10000000-0000-4000-8000-000000000703")

                    s.scene.putForTest(
                        SimObject(
                            localId = 1000L,
                            fullId = vehicleRootId,
                            parentId = 0L,
                            pcode = PCode.PRIM,
                            attachmentPoint = 0,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 1L,
                            fullId = west.agent,
                            parentId = 1000L,
                            pcode = PCode.AVATAR,
                            attachmentPoint = 0,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 1001L,
                            fullId = bodyAttachId,
                            parentId = 1L,
                            pcode = PCode.PRIM,
                            attachmentPoint = 1, // Chest
                        ),
                    )
                    // Intentionally do NOT add unstreamedWorldId to s.scene to simulate a culled or
                    // never-streamed world object that issued RLVa commands before region crossing.

                    assertTrue(s.sitOn(vehicleRootId))
                    val sitResp = WireWriter()
                        .uuid(vehicleRootId)
                        .bool(false)
                        .vec3(0f, 0f, 0.5f)
                        .quat(0f, 0f, 0f)
                        .vec3(0f, -3f, 1.5f)
                        .vec3(0f, 1f, 0.5f)
                        .bool(false)
                        .toByteArray()
                    west.inject(Outgoing(Msg.AvatarSitResponse, sitResp, true))
                    val _ = s.isSeated.awaitState(what = "avatar seated on vehicle") { it }

                    s.setRlvaEnabled(true)
                    val _ = s.rlva.processCommand(vehicleRootId, "Speedboat", "@unsit=n")
                    val _ = s.rlva.processCommand(bodyAttachId, "Collar", "@detach=n")
                    val _ = s.rlva.processCommand(unstreamedWorldId, "Culled Relay", "@fly=n,setsphere:1/5=n")

                    assertFalse(s.rlva.canFly())
                    assertTrue(s.rlva.visionSphereState().active)

                    s.enterSimulator(
                        ip = "127.0.0.1",
                        port = east.socket.localPort,
                        seedCapability = "",
                        clearFlight = false,
                        isRegionCrossing = true,
                        startCapabilities = false,
                    )

                    assertTrue("Avatar should remain seated across region crossing", s.isSeated.value)
                    assertFalse("Seated vehicle @unsit=n must survive region crossing", s.rlva.canUnsit())
                    assertTrue("Worn attachment @detach=n must survive region crossing", s.rlva.isObjectDetachLocked(bodyAttachId))
                    assertTrue("Unstreamed world object @fly=n must be released on region crossing", s.rlva.canFly())
                    assertFalse(
                        "Unstreamed world object vision sphere must be released on region crossing",
                        s.rlva.visionSphereState().active,
                    )
                    assertEquals(
                        setOf(vehicleRootId, bodyAttachId),
                        s.rlvaRestrictions.value.map { it.objectId }.toSet(),
                    )
                    assertFalse(s.rlvaVisionSphere.value.active)
                } finally {
                    s.logout()
                    sc.cancel()
                }
            }
        }
    }

    @Test fun teleportReleasesUnstreamedWorldRlvaLocksAndVisionSpheresWhilePreservingWornAttachments() = runBlocking {
        FakeSim("West", 1000, 1001).use { west ->
            FakeSim("East", 1001, 1001).use { east ->
                val sc = scope()
                val s = createTestViewerSession(http = noHttp, scope = sc)
                try {
                    s.connect(login(west))
                    val _ = s.region.awaitStateValue(what = "West region") { it?.takeIf { r -> r.name == "West" } }

                    val bodyAttachId = UUID.fromString("10000000-0000-4000-8000-000000000801")
                    val unstreamedWorldId = UUID.fromString("10000000-0000-4000-8000-000000000802")

                    s.scene.putForTest(
                        SimObject(
                            localId = 1L,
                            fullId = west.agent,
                            parentId = 0L,
                            pcode = PCode.AVATAR,
                            attachmentPoint = 0,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 1101L,
                            fullId = bodyAttachId,
                            parentId = 1L,
                            pcode = PCode.PRIM,
                            attachmentPoint = 1, // Chest
                        ),
                    )
                    // Intentionally do NOT add unstreamedWorldId to s.scene to simulate a culled or
                    // never-streamed world object before teleport.

                    s.setRlvaEnabled(true)
                    val _ = s.rlva.processCommand(bodyAttachId, "Collar", "@detach=n")
                    val _ = s.rlva.processCommand(unstreamedWorldId, "Culled Trap", "@tplm=n,setsphere:2/6=n")

                    assertFalse(s.rlva.canTeleportLandmark())
                    assertTrue(s.rlva.visionSphereState().active)

                    s.enterSimulator(
                        ip = "127.0.0.1",
                        port = east.socket.localPort,
                        seedCapability = "",
                        clearFlight = true,
                        isRegionCrossing = false,
                        startCapabilities = false,
                    )

                    assertTrue("Unstreamed world object @tplm=n must be released on teleport", s.rlva.canTeleportLandmark())
                    assertFalse(
                        "Unstreamed world object vision sphere must be released on teleport",
                        s.rlva.visionSphereState().active,
                    )
                    assertTrue("Worn attachment @detach=n must survive teleport", s.rlva.isObjectDetachLocked(bodyAttachId))
                    assertEquals(
                        setOf(bodyAttachId),
                        s.rlvaRestrictions.value.map { it.objectId }.toSet(),
                    )
                    assertFalse(s.rlvaVisionSphere.value.active)
                } finally {
                    s.logout()
                    sc.cancel()
                }
            }
        }
    }

    @Test
    fun regionCrossingPreservesMouselookAndLookAtWhileFullTeleportClearsStaleFlags() = runBlocking {
        FakeSim("West", 1000, 1001).use { west ->
            FakeSim("East", 1001, 1001).use { east ->
                val sc = scope()
                val s = createTestViewerSession(http = noHttp, scope = sc)
                try {
                    val loginResult = login(west)
                    val sessionId = UUID.fromString(loginResult.sessionId)
                    s.connect(loginResult)
                    val _ = s.region.awaitStateValue(what = "West region") { it?.takeIf { r -> r.name == "West" } }
                    s.updateCameraPose(eye = Vec3(128f, 128f, 30f), center = Vec3(135f, 128f, 30f))

                    s.setMouselook(true)
                    assertTrue(s.isMouselookActive)
                    val beforeCrossing = s.buildOutgoingLookAtPacket(west.agent, sessionId)!!
                    val decodedBefore = Messages.parse(beforeCrossing.id, beforeCrossing.body) as Incoming.ViewerEffect
                    assertEquals(LookAtTargetType.MOUSELOOK, decodedBefore.effects.single().lookAt!!.lookAtType)

                    east.agentUpdates.clear()
                    s.enterSimulator(
                        ip = "127.0.0.1",
                        port = east.socket.localPort,
                        seedCapability = "",
                        clearFlight = false,
                        isRegionCrossing = true,
                        startCapabilities = false,
                    )

                    assertTrue("Region crossing must preserve session mouselook state", s.isMouselookActive)
                    val eastFlags = east.awaitState(what = "destination AgentUpdate with MOUSELOOK preserved") { sim ->
                        sim.agentUpdates.map { body ->
                            ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN).getInt(109).toLong() and 0xFFFFFFFFL
                        }.firstOrNull { flags -> (flags and AgentControl.MOUSELOOK) != 0L }
                    }
                    assertTrue((eastFlags and AgentControl.MOUSELOOK) != 0L)
                    val afterCrossing = s.buildOutgoingLookAtPacket(west.agent, sessionId)!!
                    val decodedAfter = Messages.parse(afterCrossing.id, afterCrossing.body) as Incoming.ViewerEffect
                    assertEquals(LookAtTargetType.MOUSELOOK, decodedAfter.effects.single().lookAt!!.lookAtType)

                    // Full teleport (clearFlight = true) clears stale control flags unless re-asserted.
                    s.enterSimulator(
                        ip = "127.0.0.1",
                        port = west.socket.localPort,
                        seedCapability = "",
                        clearFlight = true,
                        isRegionCrossing = false,
                        startCapabilities = false,
                    )
                    assertFalse("Full teleport must clear stale mouselook flag", s.isMouselookActive)
                    val afterTeleport = s.buildOutgoingLookAtPacket(west.agent, sessionId)!!
                    val decodedAfterTeleport = Messages.parse(afterTeleport.id, afterTeleport.body) as Incoming.ViewerEffect
                    assertEquals(LookAtTargetType.FREELOOK, decodedAfterTeleport.effects.single().lookAt!!.lookAtType)
                } finally {
                    s.logout()
                    sc.cancel()
                }
            }
        }
    }

    @Test fun teleportTimeoutRollbackPreservesWorldRlvaLocksAndVisionSphere() = runBlocking {
        FakeSim("West", 1000, 1001).use { west ->
            FakeSim("East", 1001, 1001, agent = west.agent).use { east ->
                east.silent = true
                val sc = scope()
                val s = createTestViewerSession(http = noHttp, scope = sc)
                try {
                    s.connect(login(west))
                    val _ = s.region.awaitStateValue(what = "West region") { it?.takeIf { r -> r.name == "West" } }

                    val bodyAttachId = UUID.fromString("10000000-0000-4000-8000-000000000901")
                    val worldObjId = UUID.fromString("10000000-0000-4000-8000-000000000902")

                    s.scene.putForTest(
                        SimObject(
                            localId = 1L,
                            fullId = west.agent,
                            parentId = 0L,
                            pcode = PCode.AVATAR,
                            attachmentPoint = 0,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 1201L,
                            fullId = bodyAttachId,
                            parentId = 1L,
                            pcode = PCode.PRIM,
                            attachmentPoint = 1,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 1202L,
                            fullId = worldObjId,
                            parentId = 0L,
                            pcode = PCode.PRIM,
                            attachmentPoint = 0,
                        ),
                    )

                    s.setRlvaEnabled(true)
                    s.onMessage(
                        Received(
                            Msg.ChatFromSimulator,
                            WireWriter()
                                .str1("Collar")
                                .uuid(bodyAttachId)
                                .uuid(west.agent)
                                .u8(2) // CHAT_SOURCE_OBJECT
                                .u8(8) // CHAT_TYPE_OWNER
                                .u8(1)
                                .vec3(0f, 0f, 0f)
                                .str2("@detach=n")
                                .toByteArray(),
                        ),
                    )
                    s.onMessage(
                        Received(
                            Msg.ChatFromSimulator,
                            WireWriter()
                                .str1("Origin Trap")
                                .uuid(worldObjId)
                                .uuid(west.agent)
                                .u8(2) // CHAT_SOURCE_OBJECT
                                .u8(8) // CHAT_TYPE_OWNER
                                .u8(1)
                                .vec3(0f, 0f, 0f)
                                .str2("@fly=n,setsphere:2/8=n")
                                .toByteArray(),
                        ),
                    )

                    try {
                        s.enterSimulator(
                            ip = "127.0.0.1",
                            port = east.socket.localPort,
                            seedCapability = "",
                            timeoutMs = 200L,
                            clearFlight = true,
                            isRegionCrossing = false,
                            startCapabilities = false,
                        )
                        fail("Expected enterSimulator to time out against silent destination simulator")
                    } catch (_: IOException) {
                        // Expected timeout rollback to previous simulator.
                    }

                    assertFalse("World object @fly=n must survive timeout rollback", s.rlva.canFly())
                    assertTrue("World object vision sphere must survive timeout rollback", s.rlva.visionSphereState().active)
                    assertEquals(2f, s.rlva.visionSphereState().distMinMeters, 0.001f)
                    assertEquals(8f, s.rlva.visionSphereState().distMaxMeters, 0.001f)
                    assertTrue("Worn attachment @detach=n must survive timeout rollback", s.rlva.isObjectDetachLocked(bodyAttachId))
                    assertEquals(
                        setOf(bodyAttachId, worldObjId),
                        s.rlvaRestrictions.value.map { it.objectId }.toSet(),
                    )
                    assertTrue(s.rlvaVisionSphere.value.active)
                } finally {
                    s.logout()
                    sc.cancel()
                }
            }
        }
    }

    @Test fun cancelledTeleportWithRestorePreviousPreservesWorldRlvaLocksAndVisionSphere() = runBlocking {
        FakeSim("West", 1000, 1001).use { west ->
            FakeSim("East", 1001, 1001, agent = west.agent).use { east ->
                east.silent = true
                val sc = scope()
                val s = createTestViewerSession(http = noHttp, scope = sc)
                try {
                    s.connect(login(west))
                    val _ = s.region.awaitStateValue(what = "West region") { it?.takeIf { r -> r.name == "West" } }

                    val bodyAttachId = UUID.fromString("10000000-0000-4000-8000-000000000911")
                    val worldObjId = UUID.fromString("10000000-0000-4000-8000-000000000912")

                    s.scene.putForTest(
                        SimObject(
                            localId = 1L,
                            fullId = west.agent,
                            parentId = 0L,
                            pcode = PCode.AVATAR,
                            attachmentPoint = 0,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 1211L,
                            fullId = bodyAttachId,
                            parentId = 1L,
                            pcode = PCode.PRIM,
                            attachmentPoint = 1,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 1212L,
                            fullId = worldObjId,
                            parentId = 0L,
                            pcode = PCode.PRIM,
                            attachmentPoint = 0,
                        ),
                    )

                    s.setRlvaEnabled(true)
                    s.onMessage(
                        Received(
                            Msg.ChatFromSimulator,
                            WireWriter()
                                .str1("Collar")
                                .uuid(bodyAttachId)
                                .uuid(west.agent)
                                .u8(2) // CHAT_SOURCE_OBJECT
                                .u8(8) // CHAT_TYPE_OWNER
                                .u8(1)
                                .vec3(0f, 0f, 0f)
                                .str2("@detach=n")
                                .toByteArray(),
                        ),
                    )
                    s.onMessage(
                        Received(
                            Msg.ChatFromSimulator,
                            WireWriter()
                                .str1("Origin Trap")
                                .uuid(worldObjId)
                                .uuid(west.agent)
                                .u8(2) // CHAT_SOURCE_OBJECT
                                .u8(8) // CHAT_TYPE_OWNER
                                .u8(1)
                                .vec3(0f, 0f, 0f)
                                .str2("@fly=n,setsphere:1/5=n")
                                .toByteArray(),
                        ),
                    )

                    val handoffJob = launch {
                        s.enterSimulator(
                            ip = "127.0.0.1",
                            port = east.socket.localPort,
                            seedCapability = "",
                            timeoutMs = 10_000L,
                            clearFlight = true,
                            isRegionCrossing = false,
                            startCapabilities = false,
                            restorePreviousOnCancel = true,
                        )
                    }

                    val _ = east.activityVersion.awaitState(what = "CompleteAgentMovement on destination") {
                        Msg.CompleteAgentMovement in east.received
                    }
                    handoffJob.cancelAndJoin()

                    assertFalse("World object @fly=n must survive cancel rollback", s.rlva.canFly())
                    assertTrue("World object vision sphere must survive cancel rollback", s.rlva.visionSphereState().active)
                    assertTrue("Worn attachment @detach=n must survive cancel rollback", s.rlva.isObjectDetachLocked(bodyAttachId))
                    assertEquals(
                        setOf(bodyAttachId, worldObjId),
                        s.rlvaRestrictions.value.map { it.objectId }.toSet(),
                    )
                    assertTrue(s.rlvaVisionSphere.value.active)
                } finally {
                    s.logout()
                    sc.cancel()
                }
            }
        }
    }

    @Test fun committedTeleportReleasesDepartedLocksAfterHandshakeAndPreservesDestinationHandshakeLocks() = runBlocking {
        FakeSim("West", 1000, 1001).use { west ->
            FakeSim("East", 1001, 1001, agent = west.agent).use { east ->
                east.silent = true
                val sc = scope()
                val s = createTestViewerSession(http = noHttp, scope = sc)
                try {
                    s.connect(login(west))
                    val _ = s.region.awaitStateValue(what = "West region") { it?.takeIf { r -> r.name == "West" } }

                    val bodyAttachId = UUID.fromString("10000000-0000-4000-8000-000000000921")
                    val oldWorldObjId = UUID.fromString("10000000-0000-4000-8000-000000000922")
                    val destWorldObjId = UUID.fromString("10000000-0000-4000-8000-000000000923")

                    s.scene.putForTest(
                        SimObject(
                            localId = 1L,
                            fullId = west.agent,
                            parentId = 0L,
                            pcode = PCode.AVATAR,
                            attachmentPoint = 0,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 1221L,
                            fullId = bodyAttachId,
                            parentId = 1L,
                            pcode = PCode.PRIM,
                            attachmentPoint = 1,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 1222L,
                            fullId = oldWorldObjId,
                            parentId = 0L,
                            pcode = PCode.PRIM,
                            attachmentPoint = 0,
                        ),
                    )

                    s.setRlvaEnabled(true)
                    val _ = s.rlva.processCommand(bodyAttachId, "Collar", "@detach=n")
                    val _ = s.rlva.processCommand(oldWorldObjId, "Old World Trap", "@fly=n,setsphere:1/4=n")

                    val handoffJob = launch {
                        s.enterSimulator(
                            ip = "127.0.0.1",
                            port = east.socket.localPort,
                            seedCapability = "",
                            timeoutMs = 10_000L,
                            clearFlight = true,
                            isRegionCrossing = false,
                            startCapabilities = false,
                        )
                    }

                    val _ = east.activityVersion.awaitState(what = "CompleteAgentMovement on destination") {
                        Msg.CompleteAgentMovement in east.received
                    }

                    // Before handshake commits, old world locks must not be wiped prematurely.
                    assertFalse("Pre-transition @fly=n must remain until handshake commits", s.rlva.canFly())
                    assertTrue("Pre-transition vision sphere must remain until handshake commits", s.rlva.visionSphereState().active)

                    // Destination region issues a new RLVa restriction during the handshake window.
                    val _ = s.rlva.processCommand(destWorldObjId, "Dest Relay", "@tplm=n")
                    assertFalse(s.rlva.canTeleportLandmark())

                    // Now complete the destination handshake.
                    east.silent = false
                    east.inject(
                        Outgoing(
                            Msg.AgentMovementComplete,
                            WireWriter()
                                .uuid(west.agent)
                                .uuid(UUID.randomUUID())
                                .vec3(10f, 20f, 30f)
                                .vec3(1f, 0f, 0f)
                                .u64((1001L * 256L shl 32) or (1001L * 256L))
                                .u32(0)
                                .u16(0)
                                .toByteArray(),
                            true,
                        ),
                    )
                    handoffJob.join()

                    assertTrue("Departed world object @fly=n must be released on commit", s.rlva.canFly())
                    assertFalse("Departed world object vision sphere must be released on commit", s.rlva.visionSphereState().active)
                    assertTrue("Worn attachment @detach=n must survive commit", s.rlva.isObjectDetachLocked(bodyAttachId))
                    assertFalse("Destination handshake @tplm=n must survive commit", s.rlva.canTeleportLandmark())
                    assertEquals(
                        setOf(bodyAttachId, destWorldObjId),
                        s.rlvaRestrictions.value.map { it.objectId }.toSet(),
                    )
                    assertFalse(s.rlvaVisionSphere.value.active)
                } finally {
                    s.logout()
                    sc.cancel()
                }
            }
        }
    }

    @Test fun collectSurvivingRegionObjectIdsExcludesForeignAttachmentsWhenSelfAvatarIsNull() = runBlocking {
        FakeSim("West", 1000, 1001).use { west ->
            val sc = scope()
            val s = createTestViewerSession(http = noHttp, scope = sc)
            try {
                s.connect(login(west))
                val _ = s.region.awaitStateValue(what = "West region") { it?.takeIf { r -> r.name == "West" } }

                // Clear scene so selfAvatar is absent (simulating rapid region transition).
                s.scene.clear()

                val otherAvatarId = UUID.fromString("10000000-0000-4000-8000-000000000931")
                val otherAttachId = UUID.fromString("10000000-0000-4000-8000-000000000932")
                val otherAttachChildId = UUID.fromString("10000000-0000-4000-8000-000000000933")
                val foreignUnparentedId = UUID.fromString("10000000-0000-4000-8000-000000000934")
                val unknownOwnerUnparentedId = UUID.fromString("10000000-0000-4000-8000-000000000935")
                val ownUnparentedId = UUID.fromString("10000000-0000-4000-8000-000000000936")
                val ownTrackedItemId = UUID.fromString("10000000-0000-4000-8000-000000000937")
                val ownTrackedFullId = UUID.fromString("10000000-0000-4000-8000-000000000938")
                val ownTrackedChildId = UUID.fromString("10000000-0000-4000-8000-000000000939")
                val ownOffSceneItemId = UUID.fromString("10000000-0000-4000-8000-00000000093a")
                val ownOffSceneFullId = UUID.fromString("10000000-0000-4000-8000-00000000093b")

                s.scene.putForTest(
                    SimObject(
                        localId = 200L,
                        fullId = otherAvatarId,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        attachmentPoint = 0,
                    ),
                )
                s.scene.putForTest(
                    SimObject(
                        localId = 201L,
                        fullId = otherAttachId,
                        parentId = 200L,
                        pcode = PCode.PRIM,
                        attachmentPoint = 1,
                    ),
                )
                s.scene.putForTest(
                    SimObject(
                        localId = 202L,
                        fullId = otherAttachChildId,
                        parentId = 201L,
                        pcode = PCode.PRIM,
                        attachmentPoint = 0,
                    ),
                )
                s.scene.putForTest(
                    SimObject(
                        localId = 203L,
                        fullId = foreignUnparentedId,
                        parentId = 0L,
                        pcode = PCode.PRIM,
                        attachmentPoint = 2,
                        ownerId = otherAvatarId,
                    ),
                )
                s.scene.putForTest(
                    SimObject(
                        localId = 204L,
                        fullId = unknownOwnerUnparentedId,
                        parentId = 0L,
                        pcode = PCode.PRIM,
                        attachmentPoint = 2,
                        ownerId = null,
                    ),
                )
                s.scene.putForTest(
                    SimObject(
                        localId = 205L,
                        fullId = ownUnparentedId,
                        parentId = 0L,
                        pcode = PCode.PRIM,
                        attachmentPoint = 3,
                        ownerId = west.agent,
                    ),
                )
                s.scene.putForTest(
                    SimObject(
                        localId = 206L,
                        fullId = ownTrackedFullId,
                        parentId = 999L, // Missing self avatar localId
                        pcode = PCode.PRIM,
                        attachmentPoint = 1,
                        attachItemId = ownTrackedItemId,
                    ),
                )
                s.scene.putForTest(
                    SimObject(
                        localId = 207L,
                        fullId = ownTrackedChildId,
                        parentId = 206L,
                        pcode = PCode.PRIM,
                        attachmentPoint = 0,
                    ),
                )

                s.attachmentStateReconciler.onSimulatorAttached(
                    attachItemId = ownTrackedItemId,
                    fullId = ownTrackedFullId,
                    attachmentPoint = 1,
                    expandIds = s::expandAttachmentItemIds,
                )
                s.attachmentStateReconciler.onSimulatorAttached(
                    attachItemId = ownOffSceneItemId,
                    fullId = ownOffSceneFullId,
                    attachmentPoint = 5,
                    expandIds = s::expandAttachmentItemIds,
                )

                val surviving = s.collectSurvivingRegionObjectIds(includeSeatedLinkset = false)

                assertFalse("Foreign avatar attachment must be excluded when selfAvatar is null", otherAttachId in surviving)
                assertFalse("Foreign avatar attachment child must be excluded when selfAvatar is null", otherAttachChildId in surviving)
                assertFalse("Foreign-owned unparented attachment must be excluded", foreignUnparentedId in surviving)
                assertFalse("Unknown-owner unparented attachment must be excluded", unknownOwnerUnparentedId in surviving)

                assertTrue("Local-owned unparented attachment must survive", ownUnparentedId in surviving)
                assertTrue("Tracked local attachment object must survive", ownTrackedFullId in surviving)
                assertTrue("Tracked local attachment child prim must survive", ownTrackedChildId in surviving)
                assertTrue("Tracked local attachment item ID must survive", ownTrackedItemId in surviving)
                assertTrue("Off-scene tracked local attachment item ID must survive", ownOffSceneItemId in surviving)
                assertTrue("Off-scene tracked local attachment object ID must survive", ownOffSceneFullId in surviving)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test fun pausedNonTemporaryDetachesAreBufferedDuringTeleportAndTransportRecoveryAndFlushedOnResume() = runBlocking {
        FakeSim("West", 1000, 1001).use { west ->
            val sc = scope()
            val s = createTestViewerSession(http = noHttp, scope = sc)
            try {
                s.connect(login(west))
                val _ = s.region.awaitStateValue(what = "West region") { it?.takeIf { r -> r.name == "West" } }
                // Finish initial login region-transition grace window so normal connected lifecycle processing applies.
                val _ = s.attachmentStateReconciler.abortRegionTransition(s.attachmentStateReconciler.currentTransitionEpoch())

                val selfLocalId = 1L
                val nonTempLocalId = 1301L
                val nonTempFullId = UUID.fromString("10000000-0000-4000-8000-000000000941")
                val nonTempItemId = UUID.fromString("10000000-0000-4000-8000-000000000942")
                val tempLocalId = 1302L
                val tempFullId = UUID.fromString("10000000-0000-4000-8000-000000000943")
                val tempItemId = UUID.fromString("10000000-0000-4000-8000-000000000944")

                s.scene.putForTest(
                    SimObject(
                        localId = selfLocalId,
                        fullId = west.agent,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        attachmentPoint = 0,
                    ),
                )
                s.scene.putForTest(
                    SimObject(
                        localId = nonTempLocalId,
                        fullId = nonTempFullId,
                        parentId = selfLocalId,
                        pcode = PCode.PRIM,
                        attachmentPoint = 1,
                        attachItemId = nonTempItemId,
                    ),
                )
                s.scene.putForTest(
                    SimObject(
                        localId = tempLocalId,
                        fullId = tempFullId,
                        parentId = selfLocalId,
                        pcode = PCode.PRIM,
                        attachmentPoint = 2,
                        attachItemId = tempItemId,
                        updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
                    ),
                )
                s.attachmentStateReconciler.onSimulatorAttached(
                    attachItemId = nonTempItemId,
                    fullId = nonTempFullId,
                    attachmentPoint = 1,
                    expandIds = s::expandAttachmentItemIds,
                )

                s.setRlvaEnabled(true)
                val _ = s.rlva.processCommand(nonTempFullId, "Collar", "@detach=n,fly=n")
                val _ = s.rlva.processCommand(tempFullId, "Temp Cuff", "@tplm=n")

                // Pause lifecycle processing via teleportInFlight.
                s.teleportAskedAt = s.monotonicClock()
                assertTrue(s.teleportInFlight)

                // Kill both temporary and non-temporary attachments while paused.
                s.onMessage(Received(Msg.KillObject, WireWriter().u8(2).u32(tempLocalId).u32(nonTempLocalId).toByteArray()))

                // Temporary detach must process immediately; non-temporary detach must be buffered.
                assertTrue("Temporary attachment detach must release RLVa immediately while paused", s.rlva.canTeleportLandmark())
                assertFalse("Non-temporary attachment detach must remain buffered while paused", s.rlva.canFly())
                assertTrue("Non-temporary attachment must remain tracked until resume", nonTempItemId in s.wornAttachmentIds.value)
                assertTrue("Buffered paused detach must be queued", s.attachmentStateReconciler.hasPausedSimulatorDetached())

                // Resume lifecycle processing via cancelTeleportSessionImpl.
                s.cancelTeleportSessionImpl()

                assertFalse("Buffered paused detach queue must drain on resume", s.attachmentStateReconciler.hasPausedSimulatorDetached())
                assertTrue("Buffered non-temporary detach must release @fly=n on resume", s.rlva.canFly())
                assertFalse("Buffered non-temporary detach must release @detach=n on resume", s.rlva.isObjectDetachLocked(nonTempFullId))
                assertFalse("Detached item must be removed from wornAttachmentIds on resume", nonTempItemId in s.wornAttachmentIds.value)
                assertFalse(nonTempFullId in s.rlvaRestrictions.value.map { it.objectId })

                // Subcase 2: pause lifecycle processing via transportRecoveryCoordinator.isActive.
                val recoveryLocalId = 1303L
                val recoveryFullId = UUID.fromString("10000000-0000-4000-8000-000000000945")
                val recoveryItemId = UUID.fromString("10000000-0000-4000-8000-000000000946")
                s.scene.putForTest(
                    SimObject(
                        localId = recoveryLocalId,
                        fullId = recoveryFullId,
                        parentId = selfLocalId,
                        pcode = PCode.PRIM,
                        attachmentPoint = 5,
                        attachItemId = recoveryItemId,
                    ),
                )
                s.attachmentStateReconciler.onSimulatorAttached(
                    attachItemId = recoveryItemId,
                    fullId = recoveryFullId,
                    attachmentPoint = 5,
                    expandIds = s::expandAttachmentItemIds,
                )
                val _ = s.rlva.processCommand(recoveryFullId, "Bracelet", "@shownames=n")
                assertFalse(s.rlva.canShowNames())

                val enteredRecovery = CompletableDeferred<Unit>()
                val releaseRecovery = CompletableDeferred<Unit>()
                s.transportRecoveryCoordinator.enqueue(
                    trigger = TransportRecoveryTrigger.MANUAL,
                    targetCircuit = null,
                    allowInterrupt = false,
                )
                val recoveryJob = launch {
                    s.transportRecoveryCoordinator.drainPending { _, _ ->
                        val _ = enteredRecovery.complete(Unit)
                        releaseRecovery.await()
                        TransportRecoveryCycleResult.RECOVERED
                    }
                    s.reconcileAttachmentLifecycle()
                }
                enteredRecovery.await()
                assertTrue(s.transportRecoveryCoordinator.isActive)

                s.onMessage(Received(Msg.KillObject, WireWriter().u8(1).u32(recoveryLocalId).toByteArray()))
                assertFalse("Non-temporary detach during transport recovery must remain buffered", s.rlva.canShowNames())
                assertTrue(s.attachmentStateReconciler.hasPausedSimulatorDetached())

                val _ = releaseRecovery.complete(Unit)
                recoveryJob.join()

                assertFalse(s.transportRecoveryCoordinator.isActive)
                assertFalse(s.attachmentStateReconciler.hasPausedSimulatorDetached())
                assertTrue("Buffered detach must release @shownames=n once transport recovery finishes", s.rlva.canShowNames())
                assertFalse(recoveryItemId in s.wornAttachmentIds.value)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test fun rapidCrossingPreservesUnstreamedReconcilerAttachmentLocksWhileReleasingWorldAndDetachedObjects() = runBlocking {
        FakeSim("West", 1000, 1001).use { west ->
            FakeSim("East", 1001, 1001).use { east ->
                val sc = scope()
                val s = createTestViewerSession(http = noHttp, scope = sc)
                try {
                    s.connect(login(west))
                    val _ = s.region.awaitStateValue(what = "West region") { it?.takeIf { r -> r.name == "West" } }

                    val unstreamedAttachItemId = UUID.fromString("10000000-0000-4000-8000-000000000961")
                    val unstreamedAttachObjId = UUID.fromString("10000000-0000-4000-8000-000000000962")
                    val detachedAttachItemId = UUID.fromString("10000000-0000-4000-8000-000000000963")
                    val detachedAttachObjId = UUID.fromString("10000000-0000-4000-8000-000000000964")
                    val worldObjId = UUID.fromString("10000000-0000-4000-8000-000000000965")
                    val otherAvatarId = UUID.fromString("10000000-0000-4000-8000-000000000966")
                    val otherAttachId = UUID.fromString("10000000-0000-4000-8000-000000000967")

                    // selfAvatar IS already present in scene, while unstreamedAttachObjId has NOT streamed into scene yet.
                    s.scene.putForTest(
                        SimObject(
                            localId = 1L,
                            fullId = west.agent,
                            parentId = 0L,
                            pcode = PCode.AVATAR,
                            attachmentPoint = 0,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 901L,
                            fullId = worldObjId,
                            parentId = 0L,
                            pcode = PCode.PRIM,
                            attachmentPoint = 0,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 902L,
                            fullId = otherAvatarId,
                            parentId = 0L,
                            pcode = PCode.AVATAR,
                            attachmentPoint = 0,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 903L,
                            fullId = otherAttachId,
                            parentId = 902L,
                            pcode = PCode.PRIM,
                            attachmentPoint = 1,
                        ),
                    )

                    // Track worn attachment in attachmentStateReconciler without adding it to SceneStore.
                    s.attachmentStateReconciler.onSimulatorAttached(
                        attachItemId = unstreamedAttachItemId,
                        fullId = unstreamedAttachObjId,
                        attachmentPoint = 2,
                        expandIds = s::expandAttachmentItemIds,
                    )
                    // Track and then detach another attachment to verify detached IDs are pruned before crossing.
                    s.attachmentStateReconciler.onSimulatorAttached(
                        attachItemId = detachedAttachItemId,
                        fullId = detachedAttachObjId,
                        attachmentPoint = 3,
                        expandIds = s::expandAttachmentItemIds,
                    )
                    s.attachmentStateReconciler.onSimulatorDetached(
                        idsToClear = setOf(detachedAttachItemId, detachedAttachObjId),
                    )

                    s.setRlvaEnabled(true)
                    val _ = s.rlva.processCommand(unstreamedAttachObjId, "Unstreamed Collar", "@detach=n,fly=n")
                    val _ = s.rlva.processCommand(detachedAttachObjId, "Detached Cuff", "@shownames=n")
                    val _ = s.rlva.processCommand(worldObjId, "World Post", "@tploc=n")
                    val _ = s.rlva.processCommand(otherAttachId, "Other HUD", "@sendim=n")

                    assertTrue(s.rlva.isObjectDetachLocked(unstreamedAttachObjId))
                    assertFalse(s.rlva.canFly())
                    assertFalse(s.rlva.canShowNames())
                    assertFalse(s.rlva.canTeleportLocation())
                    assertFalse(s.rlva.canSendIm())

                    s.enterSimulator(
                        ip = "127.0.0.1",
                        port = east.socket.localPort,
                        seedCapability = "",
                        clearFlight = false,
                        isRegionCrossing = true,
                        startCapabilities = false,
                    )

                    assertTrue(
                        "Unstreamed reconciler attachment @detach=n must survive rapid crossing when selfAvatar is present",
                        s.rlva.isObjectDetachLocked(unstreamedAttachObjId),
                    )
                    assertFalse(
                        "Unstreamed reconciler attachment @fly=n must survive rapid crossing when selfAvatar is present",
                        s.rlva.canFly(),
                    )
                    assertTrue(
                        "Detached attachment pruned from reconciler must not keep stale @shownames=n across crossing",
                        s.rlva.canShowNames(),
                    )
                    assertTrue(
                        "World object @tploc=n must still be released on region crossing",
                        s.rlva.canTeleportLocation(),
                    )
                    assertTrue(
                        "Other avatar's attachment @sendim=n must still be released on region crossing",
                        s.rlva.canSendIm(),
                    )
                } finally {
                    s.logout()
                    sc.cancel()
                }
            }
        }
    }

    @Test fun regionCrossingAfterPausedDepartingHudDetachClearsBufferAndPreservesHudGraceAndRlvaLocks() = runBlocking {
        FakeSim("West", 1000, 1001).use { west ->
            FakeSim("East", 1001, 1001).use { east ->
                val sc = scope()
                val s = createTestViewerSession(http = noHttp, scope = sc)
                try {
                    s.connect(login(west))
                    val _ = s.region.awaitStateValue(what = "West region") { it?.takeIf { r -> r.name == "West" } }

                    val selfLocalId = 1L
                    val hudLocalId = 950L
                    val hudFullId = UUID.fromString("10000000-0000-4000-8000-000000000971")
                    val hudItemId = UUID.fromString("10000000-0000-4000-8000-000000000972")

                    s.scene.putForTest(
                        SimObject(
                            localId = selfLocalId,
                            fullId = west.agent,
                            parentId = 0L,
                            pcode = PCode.AVATAR,
                            attachmentPoint = 0,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = hudLocalId,
                            fullId = hudFullId,
                            parentId = selfLocalId,
                            pcode = PCode.PRIM,
                            attachmentPoint = AttachmentPoint.HUD_CENTER,
                            attachItemId = hudItemId,
                        ),
                    )
                    s.attachmentStateReconciler.onSimulatorAttached(
                        attachItemId = hudItemId,
                        fullId = hudFullId,
                        attachmentPoint = AttachmentPoint.HUD_CENTER,
                        expandIds = s::expandAttachmentItemIds,
                    )

                    s.setRlvaEnabled(true)
                    val _ = s.rlva.processCommand(hudFullId, "RLVa HUD", "@detach=n,fly=n")
                    assertTrue(s.rlva.isObjectDetachLocked(hudFullId))
                    assertFalse(s.rlva.canFly())

                    // Buffer a non-temporary departing-region HUD detach while lifecycle processing is paused.
                    s.teleportAskedAt = s.monotonicClock()
                    assertTrue(s.teleportInFlight)
                    s.onMessage(Received(Msg.KillObject, WireWriter().u8(1).u32(hudLocalId).toByteArray()))
                    assertTrue(
                        "Departing-region HUD detach must buffer while lifecycle is paused",
                        s.attachmentStateReconciler.hasPausedSimulatorDetached(),
                    )

                    // Cross into East; beginRegionTransition must clear the stale paused detach buffer.
                    s.enterSimulator(
                        ip = "127.0.0.1",
                        port = east.socket.localPort,
                        seedCapability = "",
                        clearFlight = false,
                        isRegionCrossing = true,
                        startCapabilities = false,
                    )
                    // Resume lifecycle processing in destination region (simulate teleportInFlight cleared).
                    s.teleportAskedAt = 0L

                    assertFalse(
                        "Paused departing-region detach buffer must be cleared on region transition",
                        s.attachmentStateReconciler.hasPausedSimulatorDetached(),
                    )

                    // Reconcile destination scene with self avatar present and HUD not yet rezzed.
                    s.scene.putForTest(
                        SimObject(
                            localId = selfLocalId,
                            fullId = east.agent,
                            parentId = 0L,
                            pcode = PCode.AVATAR,
                            attachmentPoint = 0,
                        ),
                    )
                    s.reconcileAttachmentLifecycle()

                    assertTrue(
                        "Unrezzed HUD must remain protected by the region-transition grace window",
                        s.attachmentStateReconciler.hasActiveRegionTransition(),
                    )
                    assertTrue(
                        "HUD must remain tracked as worn in the destination region",
                        hudItemId in s.wornAttachmentIds.value,
                    )
                    assertTrue(
                        "HUD @detach=n lock must survive crossing without stale detach replay",
                        s.rlva.isObjectDetachLocked(hudFullId),
                    )
                    assertFalse(
                        "HUD @fly=n lock must survive crossing without stale detach replay",
                        s.rlva.canFly(),
                    )
                } finally {
                    s.logout()
                    sc.cancel()
                }
            }
        }
    }

    @Test
    fun regionCrossingDispatchesSingleNotifyClearForDepartedLockedWorldObjects() = runBlocking {
        FakeSim("West", 1000, 1001).use { west ->
            FakeSim("East", 1001, 1001).use { east ->
                val sc = scope()
                val s = createTestViewerSession(http = noHttp, scope = sc)
                try {
                    s.connect(login(west))
                    val _ = s.region.awaitStateValue(what = "West region") { it?.takeIf { r -> r.name == "West" } }

                    val selfLocalId = 1L
                    val hudFullId = UUID.fromString("10000000-0000-4000-8000-000000000901")
                    val hudItemId = UUID.fromString("10000000-0000-4000-8000-000000000902")
                    val worldTrap1 = UUID.fromString("10000000-0000-4000-8000-000000000903")
                    val worldTrap2 = UUID.fromString("10000000-0000-4000-8000-000000000904")
                    val idleWorldObj = UUID.fromString("10000000-0000-4000-8000-000000000905")

                    s.scene.putForTest(
                        SimObject(
                            localId = selfLocalId,
                            fullId = west.agent,
                            parentId = 0L,
                            pcode = PCode.AVATAR,
                            attachmentPoint = 0,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 901L,
                            fullId = hudFullId,
                            parentId = selfLocalId,
                            pcode = PCode.PRIM,
                            attachmentPoint = AttachmentPoint.HUD_CENTER,
                            attachItemId = hudItemId,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(localId = 902L, fullId = worldTrap1, parentId = 0L, pcode = PCode.PRIM, attachmentPoint = 0),
                    )
                    s.scene.putForTest(
                        SimObject(localId = 903L, fullId = worldTrap2, parentId = 0L, pcode = PCode.PRIM, attachmentPoint = 0),
                    )
                    s.scene.putForTest(
                        SimObject(localId = 904L, fullId = idleWorldObj, parentId = 0L, pcode = PCode.PRIM, attachmentPoint = 0),
                    )

                    s.setRlvaEnabled(true)
                    val _ = s.rlva.processCommand(hudFullId, "Worn HUD", "@notify:6100=add")
                    val _ = s.rlva.processCommand(worldTrap1, "World Trap 1", "@fly=n")
                    val _ = s.rlva.processCommand(worldTrap2, "World Trap 2", "@tplm=n")

                    s.enterSimulator(
                        ip = "127.0.0.1",
                        port = east.socket.localPort,
                        seedCapability = "",
                        clearFlight = false,
                        isRegionCrossing = true,
                        startCapabilities = false,
                    )

                    val decodeChat: (FakeSim) -> List<Pair<Int, String>> = { sim ->
                        sim.packets
                            .filter { (msgId, _) -> msgId == Msg.ChatFromViewer }
                            .map { (_, body) ->
                                val r = app.linkpoint.core.net.WireReader(body)
                                val _ = r.uuid()
                                val _ = r.uuid()
                                val msg = r.str2()
                                val _ = r.u8()
                                val ch = r.s32()
                                ch to msg
                            }
                    }

                    val _ = east.awaitState(what = "single /clear notify on East after region crossing") {
                        decodeChat(east).firstOrNull { it == (6100 to "/clear") }
                    }
                    val eastChats = decodeChat(east)
                    assertEquals(
                        "Region crossing releasing multiple departed world traps must emit exactly one /clear",
                        1,
                        eastChats.count { it == (6100 to "/clear") },
                    )
                    assertTrue("Departed world trap 1 lock must be cleared", s.rlva.canFly())
                    assertTrue("Departed world trap 2 lock must be cleared", s.rlva.canTeleportLandmark())
                } finally {
                    s.logout()
                    sc.cancel()
                }
            }
        }
    }
}
