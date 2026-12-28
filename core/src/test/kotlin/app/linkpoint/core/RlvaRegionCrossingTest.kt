package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.LookAtTargetType
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaEngine
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

class RlvaRegionCrossingTest {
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
}
