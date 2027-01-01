package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldPicker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import kotlin.math.PI
import kotlin.math.sqrt

class AvatarSitHandshakeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun avatarSitResponseDecodesAllFields() {
        val targetId = UUID.fromString("11223344-5566-7788-99aa-bbccddeeff00")
        val rot = Quat.aroundZ((PI / 2.0).toFloat())
        val body = WireWriter()
            .uuid(targetId)
            .bool(true)
            .vec3(12.5f, 34.25f, 21.75f)
            .quat(rot.x, rot.y, rot.z)
            .vec3(-2.0f, 0.5f, 1.25f)
            .vec3(0.1f, 0.2f, 0.75f)
            .bool(true)
            .toByteArray()

        // Verify High 21 wire ID and zero-coded packet round-trip.
        val encoded = PacketCodec.encodeZeroCoded(42, PacketFlags.RELIABLE, Msg.AvatarSitResponse, body)
        val packet = PacketCodec.decode(encoded)
        assertEquals(Msg.AvatarSitResponse, packet.messageId)
        assertEquals(21, packet.messageId)

        val decoded = Messages.parse(packet.messageId, packet.body) as Incoming.AvatarSitResponse
        assertEquals(targetId, decoded.targetId)
        assertTrue(decoded.autoPilot)
        assertEquals(Vec3(12.5f, 34.25f, 21.75f), decoded.sitPosition)
        assertEquals(rot.x, decoded.sitRotation.x, 1e-5f)
        assertEquals(rot.y, decoded.sitRotation.y, 1e-5f)
        assertEquals(rot.z, decoded.sitRotation.z, 1e-5f)
        val expectedW = sqrt((1f - rot.x * rot.x - rot.y * rot.y - rot.z * rot.z).coerceAtLeast(0f))
        assertEquals(expectedW, decoded.sitRotation.w, 1e-5f)
        assertEquals(Vec3(-2.0f, 0.5f, 1.25f), decoded.cameraEyeOffset)
        assertEquals(Vec3(0.1f, 0.2f, 0.75f), decoded.cameraAtOffset)
        assertTrue(decoded.forceMouselook)
    }

    @Test
    fun sitOnWaitsForAvatarSitResponseAndRejectsNullUuid() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Sit Reject", "pw", deviceId = "sit-reject"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                val notices = session.notices.recordIn(scope)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                val _ = session.scene.awaitObject(40L)

                val benchId = UUID(0x1234, 1L)
                // First suppress AvatarSitResponse to verify AgentSit is NOT sent prematurely.
                grid.sitResponseProvider = { _, _ -> null }
                assertTrue(session.sitOn(benchId, Vec3(0.2f, -0.1f, 0.3f)))
                val _ = grid.awaitState(what = "AgentRequestSit received") {
                    it.sitRequestsReceived.firstOrNull { req -> req.first == benchId }
                }
                delay(150)
                assertEquals("AgentSit must not be sent before AvatarSitResponse", 0, grid.agentSitCount.get())
                assertFalse("isSeated must not flip optimistically before approval", session.isSeated.value)

                // Now respond with NULL_UUID rejection.
                grid.sitResponseProvider = { _, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = Messages.NULL_UUID,
                        autoPilot = false,
                        sitPosition = Vec3.ZERO,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }
                assertTrue(session.sitOn(benchId))
                val _ = notices.awaitStateValue(what = "sit rejection error notice") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.text.contains("Unable to sit", ignoreCase = true)
                    }
                }
                delay(100)
                assertEquals("AgentSit must not be sent on NULL_UUID rejection", 0, grid.agentSitCount.get())
                assertFalse(session.isSeated.value)
                assertNull(session.sitCamera.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun sitOnApprovedAppliesCameraOffsetsAndCancelsAutoPilotAndBlocksRlvaSeatSwitch() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Sit Approve", "pw", deviceId = "sit-approve"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)

                // Start normal autopilot walking before sitting.
                assertTrue(session.startAutoPilotTo(160f, 160f, 30f, label = "Far Hill"))
                assertTrue(session.autoPilot.value is AutoPilotState.WalkingTo)

                val benchId = UUID(0x1234, 1L)
                val otherId = UUID(0x1234, 2L)
                val eyeOffset = Vec3(-3.0f, 0.0f, 1.5f)
                val atOffset = Vec3(0.0f, 0.0f, 0.8f)
                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = false,
                        sitPosition = Vec3(0f, 0f, 0.55f),
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = eyeOffset,
                        cameraAtOffset = atOffset,
                        forceMouselook = false,
                    )
                }

                val requestedOffset = Vec3(0.25f, -0.3f, 0.4f)
                assertTrue(session.sitOn(benchId, requestedOffset))
                assertEquals("sitOn must cancel active autopilot", AutoPilotState.Idle, session.autoPilot.value)

                grid.awaitCondition(what = "AgentSit sent") { it.agentSitCount.get() == 1 }
                val _ = session.isSeated.awaitState(what = "avatar parented and seated") { it }
                val recordedOffset = grid.sitRequestsReceived.last().second
                assertEquals(requestedOffset.x, recordedOffset.x, 1e-4f)
                assertEquals(requestedOffset.y, recordedOffset.y, 1e-4f)
                assertEquals(requestedOffset.z, recordedOffset.z, 1e-4f)

                val sitCam = session.sitCamera.value
                assertNotNull(sitCam)
                assertEquals(eyeOffset, sitCam!!.cameraEyeOffset)
                assertEquals(atOffset, sitCam.cameraAtOffset)
                assertFalse(sitCam.forceMouselook)

                // Verify CameraRig applies the sit camera offsets and forced mouselook.
                val rig = CameraRig()
                rig.applySitCamera(sitCam.cameraEyeOffset, sitCam.cameraAtOffset, sitCam.forceMouselook)
                val pose = rig.resolveMono(Vec3(100f, 100f, 25f))
                assertEquals(Vec3(97f, 100f, 26.5f), pose.eye)
                assertEquals(Vec3(100f, 100f, 25.8f), pose.center)
                rig.applySitCamera(Vec3.ZERO, Vec3.ZERO, forceMouselook = true)
                assertEquals(CameraMode.MOUSELOOK, rig.mode)

                // Enforce @unsit=n: both standUp() and seat-switching sitOn(otherId) must be rejected.
                session.setRlvaEnabled(true)
                val collarId = UUID.randomUUID()
                session.rlva.processCommand(collarId, "Collar", "@unsit=n")
                assertFalse("standUp must be blocked under @unsit=n", session.standUp())
                assertFalse("sitOn must block seat-switching while seated under @unsit=n", session.sitOn(otherId))
                assertEquals("No extra AgentRequestSit should be sent when seat-switch is blocked", 1, grid.sitRequestsReceived.size)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun sitOnWithAutoPilotWalksBeforeConfirmingSitAndCancelsOnManualMovement() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Sit Walk", "pw", deviceId = "sit-walk"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val benchObj = session.scene.awaitObject(1L)
                val (benchWorldPos, benchWorldRot) = session.scene.worldTransform(benchObj)!!
                val _ = session.agentPosition.awaitStateValue(what = "agent position initialized") { it }
                val localOffset = Vec3(0.25f, -0.5f, 0.55f)
                val expectedWorldTarget = benchWorldPos + benchWorldRot.rotate(localOffset)
                val benchId = UUID(0x1234, 1L)

                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = true,
                        sitPosition = localOffset,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }

                // 1. AutoPilot sit starts walking without immediately sending AgentSit.
                assertTrue(session.sitOn(benchId))
                val walking = session.autoPilot.awaitStateValue(what = "walk-to-sit autopilot active") { state ->
                    (state as? AutoPilotState.WalkingTo)?.takeIf {
                        kotlin.math.abs(it.targetX - expectedWorldTarget.x) < 1e-3f
                    }
                }
                assertEquals(expectedWorldTarget.x, walking.targetX, 1e-3f)
                assertEquals(expectedWorldTarget.y, walking.targetY, 1e-3f)
                assertEquals(expectedWorldTarget.z, walking.targetZ!!, 1e-3f)
                delay(120)
                assertEquals("AgentSit must wait for autopilot arrival", 0, grid.agentSitCount.get())

                // 2. Manual movement cancels walk-to-sit without sending AgentSit.
                session.setMovement(forward = 1, strafe = 0)
                assertEquals(AutoPilotState.Idle, session.autoPilot.value)
                delay(120)
                assertEquals("Cancelled walk-to-sit must not send AgentSit", 0, grid.agentSitCount.get())
                session.setMovement(forward = 0, strafe = 0)

                // 3. Request again with the agent already within stop distance -> arrives and confirms AgentSit.
                val nearAgentPos = Vec3(expectedWorldTarget.x - 0.5f, expectedWorldTarget.y, expectedWorldTarget.z)
                moveOwnAvatarForTest(session, nearAgentPos)
                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = true,
                        sitPosition = localOffset,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }
                assertTrue(session.sitOn(benchId))
                grid.awaitCondition(what = "AgentSit sent on walk-to-sit arrival") { it.agentSitCount.get() == 1 }
                val _ = session.isSeated.awaitState(what = "avatar seated on walk-to-sit arrival") { it }
                assertEquals(AutoPilotState.Idle, session.autoPilot.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun standUpLatchDelays100msAndRetransmitsAcrossPacketLossUntilUnparented() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Stand Retry", "pw", deviceId = "stand-retry"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)

                val benchId = UUID(0x1234, 1L)
                assertTrue(session.sitOn(benchId))
                val _ = session.isSeated.awaitState(what = "avatar seated") { it }

                // Idle seated state should use the 1000ms idle loop delay.
                assertEquals(1_000L, session.agentUpdateDelayMs())

                // Drop the first 2 STAND_UP packets to simulate UDP loss while idle.
                grid.dropInitialStandUpPackets = 2
                assertTrue(session.standUp())
                assertEquals("Stand-up latch must keep agentUpdateLoop at 100ms", 100L, session.agentUpdateDelayMs())

                grid.awaitCondition(what = "retransmitted STAND_UP succeeds after packet loss") {
                    it.standUpCount.get() >= 1 && it.standUpPacketsSeen.get() >= 3
                }
                val _ = session.scene.awaitSceneValue(what = "avatar unparented") {
                    val me = it.get(40L)
                    if (me != null && me.parentId == 0L) true else null
                }
                val _ = session.standUpLatchActive.awaitState(what = "stand-up latch cleared") { !it }
                assertEquals(1_000L, session.agentUpdateDelayMs())
                assertFalse(session.isSeated.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun rlvaForceSitAndForceUnsitUseUnifiedController() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "RLVa Force", "pw", deviceId = "rlva-force"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)

                session.setRlvaEnabled(true)
                assertTrue(session.startAutoPilotTo(160f, 160f, 30f, label = "Far Hill"))
                assertTrue(session.autoPilot.value is AutoPilotState.WalkingTo)

                val benchId = UUID(0x1234, 1L)
                val collarId = UUID.randomUUID()
                // Suppress AvatarSitResponse first to confirm ForceSit sends only AgentRequestSit and waits.
                grid.sitResponseProvider = { _, _ -> null }
                grid.sendOwnerSay(collarId, "Collar", "@sit:$benchId=force")

                val _ = grid.awaitState(what = "ForceSit sends AgentRequestSit") {
                    it.sitRequestsReceived.firstOrNull { req -> req.first == benchId }
                }
                assertEquals("ForceSit must cancel active autopilot", AutoPilotState.Idle, session.autoPilot.value)
                delay(120)
                assertEquals("ForceSit must not send AgentSit before AvatarSitResponse", 0, grid.agentSitCount.get())
                assertFalse(session.isSeated.value)

                // Now allow AvatarSitResponse and lock @unsit=n; ForceSit should succeed and seat avatar.
                grid.sitResponseProvider = null
                grid.sendOwnerSay(collarId, "Collar", "@sit:$benchId=force,unsit=n")
                grid.awaitCondition(what = "ForceSit completes handshake") { it.agentSitCount.get() == 1 }
                val _ = session.isSeated.awaitState(what = "ForceSit seats avatar") { it }
                assertFalse("User standUp must be blocked by @unsit=n", session.standUp())

                // Scripted ForceUnsit bypasses user @unsit=n and uses the 100ms stand-up latch across packet loss.
                grid.dropInitialStandUpPackets = 1
                grid.sendOwnerSay(collarId, "Collar", "@unsit=force")
                grid.awaitCondition(what = "ForceUnsit retransmits STAND_UP") { it.standUpCount.get() >= 1 }
                val _ = session.scene.awaitSceneValue(what = "ForceUnsit unparents avatar") {
                    it.get(40L)?.takeIf { me -> me.parentId == 0L }
                }
                assertFalse(session.isSeated.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun rlvaForceSitWithAutoPilotBypassesUnsitRestrictionWhileSeatedButManualSitStillFails() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "RLVa Force AutoPilot", "pw", deviceId = "rlva-force-ap"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                val notices = session.notices.recordIn(scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.agentPosition.awaitState(what = "agent position initialized") { it != null }

                val benchId = UUID(0x1234, 1L)
                val distantId = UUID(0x1234, 2L)
                val redirectedTargetId = distantId
                val requestedLinksetPrimId = UUID.randomUUID()
                val distantObj = session.scene.awaitObject(2L)
                val (distantWorldPos, distantWorldRot) = session.scene.worldTransform(distantObj)!!
                val localOffset = Vec3(0.25f, -0.25f, 0.55f)
                val expectedWorldTarget = distantWorldPos + distantWorldRot.rotate(localOffset)

                // Sit on initial bench and enforce @unsit=n.
                assertTrue(session.sitOn(benchId))
                grid.awaitCondition(what = "AgentSit sent for initial bench") { grid.agentSitCount.get() == 1 }
                val _ = session.isSeated.awaitState(what = "avatar seated on initial bench") { it }
                val _ = session.scene.awaitSceneValue(what = "own avatar parentId != 0") { scene ->
                    scene.get(40L)?.takeIf { it.parentId != 0L }
                }

                session.setRlvaEnabled(true)
                val collarId = UUID.randomUUID()
                val _ = session.rlva.processCommand(collarId, "Collar", "@unsit=n")
                assertFalse("@unsit=n must be active", session.rlva.canUnsit())

                // 1. Manual sitOn while seated under @unsit=n must still fail.
                assertFalse("Manual sitOn must remain blocked under @unsit=n", session.sitOn(distantId))
                val _ = notices.awaitStateValue(what = "manual sit blocked notice") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.text == "Standing up is restricted by RLVa"
                    }
                }
                assertEquals("Manual sitOn must not stand up under @unsit=n", 0, grid.standUpCount.get())
                assertEquals(AutoPilotState.Idle, session.autoPilot.value)
                assertTrue(session.isSeated.value)

                // 2. RLVa ForceSit with autoPilot = true (even when simulator redirects targetId to another prim
                // in the linkset) must bypass @unsit=n, stand up, walk to target, and confirm AgentSit on arrival.
                grid.sitResponseProvider = { _, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = redirectedTargetId,
                        autoPilot = true,
                        sitPosition = localOffset,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }
                grid.sendOwnerSay(collarId, "Collar", "@sit:$requestedLinksetPrimId=force")

                grid.awaitCondition(what = "ForceSit stands up before walking") { grid.standUpCount.get() >= 1 }
                val _ = session.scene.awaitSceneValue(what = "own avatar unparented for ForceSit walk") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 0L }
                }
                val walking = session.autoPilot.awaitStateValue(what = "ForceSit walk-to-sit autopilot active") {
                    (it as? AutoPilotState.WalkingTo)?.takeIf { state ->
                        kotlin.math.abs(state.targetX - expectedWorldTarget.x) < 1e-3f &&
                            kotlin.math.abs(state.targetY - expectedWorldTarget.y) < 1e-3f
                    }
                }
                assertEquals(expectedWorldTarget.x, walking.targetX, 1e-3f)
                assertEquals(expectedWorldTarget.y, walking.targetY, 1e-3f)
                assertEquals(expectedWorldTarget.z, walking.targetZ!!, 1e-3f)
                assertFalse("Avatar must stand while walking to ForceSit target", session.isSeated.value)

                // Arrive at target and verify a fresh AgentRequestSit is sent and the avatar parents to seat 2.
                val _ = session.standUpLatchActive.awaitState(what = "stand-up latch cleared before arrival") { !it }
                moveOwnAvatarForTest(session, expectedWorldTarget)
                session.stepAutoPilot()
                grid.awaitCondition(what = "fresh AgentRequestSit sent for redirected ForceSit target") {
                    it.sitRequestsReceived.any { req -> req.first == redirectedTargetId }
                }
                grid.awaitCondition(what = "AgentSit sent upon ForceSit autopilot arrival") { grid.agentSitCount.get() == 2 }
                val seatedMe = session.scene.awaitSceneValue(what = "avatar parented to ForceSit destination seat") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 2L }
                }
                assertEquals(2L, seatedMe.parentId)
                val _ = session.isSeated.awaitState(what = "avatar seated at ForceSit target") { it }
                assertEquals(AutoPilotState.Idle, session.autoPilot.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun localSitOffsetTransformsWorldHitIntoObjectLocalSpace() {
        val store = SceneStore()
        val obj = SimObject(
            localId = 10L,
            fullId = UUID(1L, 10L),
            pcode = PCode.PRIM,
            position = Vec3(100f, 50f, 25f),
            rotation = Quat.aroundZ((PI / 2.0).toFloat()), // +90 deg around Z: local +X -> world +Y
            scale = Vec3(2f, 2f, 1f),
        )
        store.putForTest(obj)

        // World hit 1m along +Y from object center -> in local space that is (+1, 0, 0) rotated back by -90 deg.
        val hit = PickHit(
            obj = obj,
            distance = 3f,
            worldPoint = Vec3(100f, 51f, 25.5f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3(0.5f, 0.5f, 0f),
            isAvatar = false,
            fullId = obj.fullId,
        )
        val offset = WorldPicker.localSitOffset(hit, store)
        assertEquals(1.0f, offset.x, 1e-4f)
        assertEquals(0.0f, offset.y, 1e-4f)
        assertEquals(0.5f, offset.z, 1e-4f)

        // Null hit falls back to Vec3.ZERO.
        assertEquals(Vec3.ZERO, WorldPicker.localSitOffset(null, store))
    }

    @Test
    fun cameraRigRotatesSitCameraOffsetsByLiveSeatWorldFrameForMonoAndStereo() {
        val rig = CameraRig()
        val eyeOffset = Vec3(-3.0f, 0.0f, 1.5f)
        val atOffset = Vec3(1.0f, 0.0f, 0.8f)
        rig.applySitCamera(eyeOffset, atOffset, forceMouselook = false)

        // Seat at (180, 90, 25) yawed +90 degrees around Z: local +X -> world +Y, local -X -> world -Y.
        val seatOrigin = Vec3(180f, 90f, 25f)
        val seatRot = Quat.aroundZ((PI / 2.0).toFloat())
        val avatarPos = Vec3(180f, 90f, 25.5f)
        rig.updateSitFrame(seatOrigin, seatRot)

        val mono = rig.resolveMono(avatarPos, avatarEyeHeight = 1.62f)
        // Expected eye = (180, 90, 25) + rotZ(+90)(-3, 0, 1.5) = (180, 87, 26.5)
        assertEquals(180f, mono.eye.x, 1e-4f)
        assertEquals(87f, mono.eye.y, 1e-4f)
        assertEquals(26.5f, mono.eye.z, 1e-4f)
        // Expected center = (180, 90, 25) + rotZ(+90)(1, 0, 0.8) = (180, 91, 25.8)
        assertEquals(180f, mono.center.x, 1e-4f)
        assertEquals(91f, mono.center.y, 1e-4f)
        assertEquals(25.8f, mono.center.z, 1e-4f)

        // Stereo eyes must be centered on the rotated mono sit pose and share its forward direction.
        val (left, right) = rig.resolveStereoEyes(avatarPos, avatarEyeHeight = 1.62f)
        val midEye = (left.eye + right.eye) * 0.5f
        assertEquals(mono.eye.x, midEye.x, 1e-4f)
        assertEquals(mono.eye.y, midEye.y, 1e-4f)
        assertEquals(mono.eye.z, midEye.z, 1e-4f)
        val monoFwd = (mono.center - mono.eye).normalized()
        val leftFwd = (left.center - left.eye).normalized()
        val rightFwd = (right.center - right.eye).normalized()
        assertEquals(monoFwd.x, leftFwd.x, 1e-4f)
        assertEquals(monoFwd.y, leftFwd.y, 1e-4f)
        assertEquals(monoFwd.z, leftFwd.z, 1e-4f)
        assertEquals(monoFwd.x, rightFwd.x, 1e-4f)
        assertEquals(monoFwd.y, rightFwd.y, 1e-4f)
        assertEquals(monoFwd.z, rightFwd.z, 1e-4f)

        // Clearing the sit frame falls back to avatarPos + identity rotation.
        rig.updateSitFrame(null, null)
        val fallback = rig.resolveMono(avatarPos, avatarEyeHeight = 1.62f)
        assertEquals(avatarPos + eyeOffset, fallback.eye)
        assertEquals(avatarPos + atOffset, fallback.center)

        // clearSitCamera clears offsets and frame state.
        rig.updateSitFrame(seatOrigin, seatRot)
        rig.clearSitCamera()
        assertNull(rig.sitEyeOffset)
        assertNull(rig.sitAtOffset)
        assertNull(rig.sitFrameOrigin)
        assertNull(rig.sitFrameRotation)
        assertNull(rig.sitTargetId)
    }

    @Test
    fun cameraRigResolvesChildPrimSitTargetTransformInRotatedLinksetForMonoAndStereo() {
        val nowNanos = 1_000_000_000L
        val scene = SceneStore(clockNanos = { nowNanos })
        val rootId = UUID(10L, 1L)
        val childSeatId = UUID(10L, 2L)

        // Linkset root at (100, 50, 25) rotated +90 deg around Z (local +X -> world +Y, local +Y -> world -X).
        val rootPos = Vec3(100f, 50f, 25f)
        val rootRot = Quat.aroundZ((PI / 2.0).toFloat())
        scene.putForTest(
            SimObject(
                localId = 100L,
                fullId = rootId,
                pcode = PCode.PRIM,
                position = rootPos,
                rotation = rootRot,
                scale = Vec3(4f, 4f, 0.5f),
            ),
        )

        // Child seat offset (2, 0, 1) in root space and rotated another +90 deg around Z
        // -> world pos = (100, 50, 25) + rotZ(+90)(2, 0, 1) = (100, 52, 26)
        // -> world rot = rotZ(+180): local +X -> world -X, local -X -> world +X
        scene.putForTest(
            SimObject(
                localId = 101L,
                fullId = childSeatId,
                parentId = 100L,
                pcode = PCode.PRIM,
                position = Vec3(2f, 0f, 1f),
                rotation = Quat.aroundZ((PI / 2.0).toFloat()),
                scale = Vec3(1f, 1f, 0.5f),
            ),
        )

        val rig = CameraRig()
        val eyeOffset = Vec3(-3f, 0f, 1.5f)
        val atOffset = Vec3(1f, 0f, 0.5f)
        rig.applySitCamera(eyeOffset, atOffset, forceMouselook = false, targetId = childSeatId)
        assertEquals(childSeatId, rig.sitTargetId)

        val resolved = rig.updateSitFrame(scene, fallbackParentLocalId = 100L, nowNanos = nowNanos)
        assertNotNull(resolved)
        assertEquals(100f, resolved!!.first.x, 1e-4f)
        assertEquals(52f, resolved.first.y, 1e-4f)
        assertEquals(26f, resolved.first.z, 1e-4f)
        assertEquals(resolved.first, rig.sitFrameOrigin)
        assertEquals(resolved.second, rig.sitFrameRotation)

        val avatarPos = Vec3(100f, 52f, 26.5f)
        val mono = rig.resolveMono(avatarPos, avatarEyeHeight = 1.62f)
        // World eye = (100, 52, 26) + rotZ(+180)(-3, 0, 1.5) = (103, 52, 27.5)
        assertEquals(103f, mono.eye.x, 1e-4f)
        assertEquals(52f, mono.eye.y, 1e-4f)
        assertEquals(27.5f, mono.eye.z, 1e-4f)
        // World center = (100, 52, 26) + rotZ(+180)(1, 0, 0.5) = (99, 52, 26.5)
        assertEquals(99f, mono.center.x, 1e-4f)
        assertEquals(52f, mono.center.y, 1e-4f)
        assertEquals(26.5f, mono.center.z, 1e-4f)

        // Stereo eyes stay centered on the child-prim mono pose with matching forward vector.
        val (left, right) = rig.resolveStereoEyes(avatarPos, avatarEyeHeight = 1.62f)
        val midEye = (left.eye + right.eye) * 0.5f
        assertEquals(mono.eye.x, midEye.x, 1e-4f)
        assertEquals(mono.eye.y, midEye.y, 1e-4f)
        assertEquals(mono.eye.z, midEye.z, 1e-4f)
        val monoFwd = (mono.center - mono.eye).normalized()
        val leftFwd = (left.center - left.eye).normalized()
        val rightFwd = (right.center - right.eye).normalized()
        assertEquals(monoFwd.x, leftFwd.x, 1e-4f)
        assertEquals(monoFwd.y, leftFwd.y, 1e-4f)
        assertEquals(monoFwd.z, leftFwd.z, 1e-4f)
        assertEquals(monoFwd.x, rightFwd.x, 1e-4f)
        assertEquals(monoFwd.y, rightFwd.y, 1e-4f)
        assertEquals(monoFwd.z, rightFwd.z, 1e-4f)

        // copyFrom preserves sitTargetId across backend swaps.
        val copied = CameraRig()
        copied.copyFrom(rig)
        assertEquals(childSeatId, copied.sitTargetId)

        // clearSitCamera resets sitTargetId to null.
        rig.clearSitCamera()
        assertNull(rig.sitTargetId)
        assertNull(rig.sitFrameOrigin)
        assertNull(rig.sitFrameRotation)
    }

    @Test
    fun cameraRigTracksMovingLinksetChildPrimSitTargetAcrossFrames() {
        var fakeNowNanos = 5_000_000_000L
        val scene = SceneStore(clockNanos = { fakeNowNanos })
        val rootId = UUID(20L, 1L)
        val childSeatId = UUID(20L, 2L)

        // Moving linkset root translating +4 m/s along +X, with child seat offset +2m on +Y.
        scene.putForTest(
            SimObject(
                localId = 200L,
                fullId = rootId,
                pcode = PCode.PRIM,
                position = Vec3(120f, 80f, 30f),
                rotation = Quat.IDENTITY,
                scale = Vec3(3f, 5f, 1f),
                velocity = Vec3(4f, 0f, 0f),
                motionTimestampNanos = fakeNowNanos,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 201L,
                fullId = childSeatId,
                parentId = 200L,
                pcode = PCode.PRIM,
                position = Vec3(0f, 2f, 0.5f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 0.5f),
                motionTimestampNanos = fakeNowNanos,
            ),
        )

        val rig = CameraRig()
        val eyeOffset = Vec3(-2f, 0f, 1f)
        val atOffset = Vec3(2f, 0f, 0.5f)
        rig.applySitCamera(eyeOffset, atOffset, forceMouselook = false, targetId = childSeatId)

        val t0 = rig.updateSitFrame(scene, fallbackParentLocalId = 200L, nowNanos = fakeNowNanos)
        assertNotNull(t0)
        assertEquals(120f, t0!!.first.x, 1e-4f)
        assertEquals(82f, t0.first.y, 1e-4f)
        assertEquals(30.5f, t0.first.z, 1e-4f)

        // Advance 0.5 seconds: root moves +2m along +X, so child seat moves to (122, 82, 30.5).
        fakeNowNanos += 500_000_000L
        val t1 = rig.updateSitFrame(scene, fallbackParentLocalId = 200L, nowNanos = fakeNowNanos)
        assertNotNull(t1)
        assertEquals(122f, t1!!.first.x, 1e-3f)
        assertEquals(82f, t1.first.y, 1e-3f)
        assertEquals(30.5f, t1.first.z, 1e-3f)

        val pose = rig.resolveMono(Vec3(122f, 82f, 31f), avatarEyeHeight = 1.62f)
        assertEquals(120f, pose.eye.x, 1e-3f)
        assertEquals(82f, pose.eye.y, 1e-3f)
        assertEquals(31.5f, pose.eye.z, 1e-3f)
    }

    @Test
    fun cameraRigFallsBackToRootParentWhenSitTargetMissingZeroOrIncompleteParentChain() {
        val nowNanos = 2_000_000_000L
        val scene = SceneStore(clockNanos = { nowNanos })
        val rootId = UUID(30L, 1L)
        val childSeatId = UUID(30L, 2L)
        val orphanChildId = UUID(30L, 3L)

        val rootPos = Vec3(64f, 96f, 22f)
        val rootRot = Quat.aroundZ((PI / 2.0).toFloat())
        scene.putForTest(
            SimObject(
                localId = 300L,
                fullId = rootId,
                pcode = PCode.PRIM,
                position = rootPos,
                rotation = rootRot,
                scale = Vec3(4f, 4f, 1f),
            ),
        )

        val rig = CameraRig()
        rig.applySitCamera(Vec3(-2f, 0f, 1f), Vec3(1f, 0f, 0.5f), forceMouselook = false, targetId = childSeatId)

        // 1. Child prim has not streamed into SceneStore yet -> falls back to root prim (localId 300).
        val missingFallback = rig.updateSitFrame(scene, fallbackParentLocalId = 300L, nowNanos = nowNanos)
        assertNotNull(missingFallback)
        assertEquals(rootPos, missingFallback!!.first)
        assertEquals(rootPos, rig.sitFrameOrigin)

        // 2. Child prim arrives in SceneStore -> next frame locks onto the child prim transform.
        scene.putForTest(
            SimObject(
                localId = 301L,
                fullId = childSeatId,
                parentId = 300L,
                pcode = PCode.PRIM,
                position = Vec3(3f, 0f, 1f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 0.5f),
            ),
        )
        val lockedChild = rig.updateSitFrame(scene, fallbackParentLocalId = 300L, nowNanos = nowNanos)
        assertNotNull(lockedChild)
        // World pos = (64, 96, 22) + rotZ(+90)(3, 0, 1) = (64, 99, 23)
        assertEquals(64f, lockedChild!!.first.x, 1e-4f)
        assertEquals(99f, lockedChild.first.y, 1e-4f)
        assertEquals(23f, lockedChild.first.z, 1e-4f)

        // 3. Zero UUID targetId -> falls back to root prim.
        rig.applySitCamera(Vec3(-2f, 0f, 1f), Vec3(1f, 0f, 0.5f), forceMouselook = false, targetId = UUID(0L, 0L))
        val zeroFallback = rig.updateSitFrame(scene, fallbackParentLocalId = 300L, nowNanos = nowNanos)
        assertNotNull(zeroFallback)
        assertEquals(rootPos, zeroFallback!!.first)

        // 4. Child prim with incomplete parent chain (missing parentId 999) -> falls back to root prim.
        scene.putForTest(
            SimObject(
                localId = 302L,
                fullId = orphanChildId,
                parentId = 999L,
                pcode = PCode.PRIM,
                position = Vec3(5f, 5f, 5f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
            ),
        )
        rig.applySitCamera(Vec3(-2f, 0f, 1f), Vec3(1f, 0f, 0.5f), forceMouselook = false, targetId = orphanChildId)
        val orphanFallback = rig.updateSitFrame(scene, fallbackParentLocalId = 300L, nowNanos = nowNanos)
        assertNotNull(orphanFallback)
        assertEquals(rootPos, orphanFallback!!.first)
    }

    @Test
    fun unconfirmedStandUpLatchUsesMonotonicClockAndReturnsToIdleInForegroundAndBackground() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            val wallClock = java.util.concurrent.atomic.AtomicLong(1_700_000_000_000L)
            val monoClock = java.util.concurrent.atomic.AtomicLong(-5_000L)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Stand Mono", "pw", deviceId = "stand-mono"),
                )
                val session = ViewerSession(
                    http = http,
                    scope = scope,
                    clock = wallClock::get,
                    monotonicClock = monoClock::get,
                    backgroundPauseDelayMs = 100L,
                    foregroundIdleUpdateIntervalMs = 1_000L,
                    backgroundIdleUpdateIntervalMs = 2_000L,
                    endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                )
                session.connect(login)
                val _ = session.scene.awaitObject(40L)

                // Negative monotonic clock with inactive (0L) latch sentinels must stay at foreground idle (1000ms).
                assertEquals(1_000L, session.agentUpdateDelayMs())

                val benchId = UUID(0x1234, 1L)
                assertTrue(session.sitOn(benchId))
                val _ = session.isSeated.awaitState(what = "avatar seated") { it }
                assertEquals(1_000L, session.agentUpdateDelayMs())

                // Drop all STAND_UP packets so stand-up remains unconfirmed.
                grid.dropInitialStandUpPackets = Int.MAX_VALUE
                assertTrue(session.standUp())
                assertEquals("Stand-up latch must keep active 100ms cadence", 100L, session.agentUpdateDelayMs())

                // Wall-clock jumps (backward or within grace window) must not shorten or extend the 600ms monotonic latch.
                wallClock.addAndGet(-60_000L)
                monoClock.addAndGet(599L)
                assertEquals("Latch must remain active before 600ms monotonic elapsed", 100L, session.agentUpdateDelayMs())

                // Advancing monotonic clock to 600ms expires the latch even though avatar is still seated.
                monoClock.addAndGet(1L)
                assertEquals(
                    "Foreground idle 1000ms must resume after 600ms monotonic latch expires",
                    1_000L,
                    session.agentUpdateDelayMs(),
                )

                // Pause in background and confirm unconfirmed standUp returns to backgroundIdleUpdateIntervalMs (2000ms)
                // when the pending sit/stand timeout clears the latch in followOwnAvatar().
                session.setForeground(false)
                monoClock.addAndGet(100L)
                val _ = session.agentPaused.awaitState(what = "session enters background paused state") {
                    it && session.agentUpdateDelayMs() == 2_000L
                }

                assertTrue(session.standUp())
                assertEquals(100L, session.agentUpdateDelayMs())

                // Wall-clock jumps alone must not expire pendingSitUntilMs; advance monotonic clock past SIT_TRANSITION_GRACE_MS.
                wallClock.addAndGet(3_500L)
                monoClock.addAndGet(50L)
                assertEquals(100L, session.agentUpdateDelayMs())

                monoClock.addAndGet(3_000L)
                val _ = session.isSeated.awaitState(what = "background idle 2000ms restored after stand-up timeout") {
                    it && session.agentUpdateDelayMs() == 2_000L
                }
                assertTrue("Avatar remains seated after unconfirmed stand-up timeout", session.isSeated.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun applySitCameraForceMouselookPreservesLookDirectionAndIsIdempotent() {
        val avatarPos = Vec3(100f, 100f, 25f)
        val rig = CameraRig()
        rig.mode = CameraMode.ORBIT
        rig.pitch = 0.32f

        val orbitPose = rig.resolveMono(avatarPos)
        assertTrue("ORBIT pitch 0.32f should look downward", (orbitPose.center - orbitPose.eye).z < 0f)

        rig.applySitCamera(Vec3.ZERO, Vec3.ZERO, forceMouselook = true)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        assertEquals(-0.32f, rig.pitch, 1e-4f)
        val mouselookPose = rig.resolveMono(avatarPos)
        assertTrue(
            "Forced mouselook from ORBIT must preserve downward look direction",
            (mouselookPose.center - mouselookPose.eye).z < 0f,
        )

        // Calling applySitCamera(forceMouselook = true) again when already in MOUSELOOK must not flip pitch again.
        rig.applySitCamera(Vec3.ZERO, Vec3.ZERO, forceMouselook = true)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        assertEquals(-0.32f, rig.pitch, 1e-4f)

        // Standing up via clearSitCamera() must exit sit-forced MOUSELOOK and restore ORBIT look direction and distance.
        rig.distance = 2.0f
        rig.clearSitCamera()
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertEquals(0.32f, rig.pitch, 1e-4f)
        assertTrue("Expected orbit distance >= 4.5f after standing up from forced mouselook", rig.distance >= 4.5f)
        val restoredOrbitPose = rig.resolveMono(avatarPos)
        assertTrue(
            "Standing up from forced mouselook must restore downward ORBIT look direction",
            (restoredOrbitPose.center - restoredOrbitPose.eye).z < 0f,
        )
    }

    @Test
    fun sitOnDistantObjectWhileSeatedStandsUpFirstThenWalksAndConfirmsSit() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Seated Walk", "pw", deviceId = "seated-walk"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.agentPosition.awaitState(what = "agent position initialized") { it != null }

                val benchId = UUID(0x1234, 1L)
                val distantId = UUID(0x1234, 2L)
                assertTrue(session.sitOn(benchId))
                grid.awaitCondition(what = "AgentSit sent for initial bench") { grid.agentSitCount.get() == 1 }
                val _ = session.isSeated.awaitState(what = "avatar seated on initial bench") { it }
                val _ = session.scene.awaitSceneValue(what = "own avatar parentId != 0") { scene ->
                    scene.get(40L)?.takeIf { it.parentId != 0L }
                }

                val distantObj = session.scene.awaitObject(2L)
                val (distantWorldPos, distantWorldRot) = session.scene.worldTransform(distantObj)!!
                val localOffset = Vec3(0.5f, -0.25f, 0.55f)
                val expectedWorldTarget = distantWorldPos + distantWorldRot.rotate(localOffset)
                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = true,
                        sitPosition = localOffset,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }

                assertTrue(session.sitOn(distantId))
                grid.awaitCondition(what = "stand-up sent") { grid.standUpCount.get() >= 1 }
                val _ = session.scene.awaitSceneValue(what = "own avatar parentId == 0") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 0L }
                }
                val walking = session.autoPilot.awaitStateValue(what = "walk-to-sit autopilot active") {
                    (it as? AutoPilotState.WalkingTo)?.takeIf { state ->
                        kotlin.math.abs(state.targetX - expectedWorldTarget.x) < 1e-3f &&
                            kotlin.math.abs(state.targetY - expectedWorldTarget.y) < 1e-3f
                    }
                }
                assertEquals(expectedWorldTarget.x, walking.targetX, 1e-3f)
                assertEquals(expectedWorldTarget.y, walking.targetY, 1e-3f)
                assertEquals(expectedWorldTarget.z, walking.targetZ!!, 1e-3f)
                delay(120)
                assertEquals("AgentSit must wait until walk-to-sit arrival", 1, grid.agentSitCount.get())
                assertFalse("Avatar must remain standing while walking to distant seat", session.isSeated.value)

                // Arrive at target and verify a fresh AgentRequestSit is sent before confirming AgentSit.
                val _ = session.standUpLatchActive.awaitState(what = "stand-up latch cleared before arrival") { !it }
                moveOwnAvatarForTest(session, expectedWorldTarget)
                session.stepAutoPilot()
                grid.awaitCondition(what = "fresh AgentRequestSit sent upon arrival at distant seat") {
                    it.sitRequestsReceived.count { req -> req.first == distantId } == 2
                }
                grid.awaitCondition(what = "AgentSit sent upon arrival at distant seat") { grid.agentSitCount.get() == 2 }
                val seatedMe = session.scene.awaitSceneValue(what = "avatar parented to destination seat") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 2L }
                }
                assertEquals(2L, seatedMe.parentId)
                val _ = session.isSeated.awaitState(what = "seated at distant seat") { it }
                assertEquals(AutoPilotState.Idle, session.autoPilot.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun seatedAutoPilotSitResponseRespectsRlvaUnsitAndStopsOnStandUpTimeout() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            val monoClock = java.util.concurrent.atomic.AtomicLong(30_000L)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Seated RLVa Walk", "pw", deviceId = "seated-rlva-walk"),
                )
                val session = ViewerSession(
                    http = http,
                    scope = scope,
                    monotonicClock = monoClock::get,
                    endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                )
                val notices = session.notices.recordIn(scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.agentPosition.awaitState(what = "agent position initialized") { it != null }

                val benchId = UUID(0x1234, 1L)
                val distantId = UUID(0x1234, 2L)
                assertTrue(session.sitOn(benchId))
                grid.awaitCondition(what = "AgentSit sent for bench") { grid.agentSitCount.get() == 1 }
                val _ = session.isSeated.awaitState(what = "avatar seated on bench") { it }
                val _ = session.scene.awaitSceneValue(what = "own avatar parentId != 0") { scene ->
                    scene.get(40L)?.takeIf { it.parentId != 0L }
                }

                val distantObj = session.scene.awaitObject(2L)
                val (distantWorldPos, distantWorldRot) = session.scene.worldTransform(distantObj)!!
                val localOffset = Vec3(0.2f, 0.3f, 0.55f)
                val expectedWorldTarget = distantWorldPos + distantWorldRot.rotate(localOffset)

                // 1. If RLVa @unsit=n activates before AvatarSitResponse(autoPilot = true) arrives,
                // onAvatarSitResponse must reject without standing up or starting Auto-Pilot.
                session.setRlvaEnabled(true)
                val collarId = UUID.randomUUID()
                grid.sitResponseProvider = { id, _ ->
                    session.rlva.processCommand(collarId, "Collar", "@unsit=n")
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = true,
                        sitPosition = localOffset,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }
                assertTrue(session.sitOn(distantId))
                val _ = notices.awaitStateValue(what = "RLVa unsit error notice on autoPilot sit response") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.text == "Standing up is restricted by RLVa"
                    }
                }
                delay(120)
                assertEquals("Must not stand up under @unsit=n", 0, grid.standUpCount.get())
                assertEquals("Must not start Auto-Pilot under @unsit=n", AutoPilotState.Idle, session.autoPilot.value)
                assertTrue(session.isSeated.value)

                // 2. Lift @unsit=n and drop all STAND_UP packets so stand-up times out past SIT_TRANSITION_GRACE_MS.
                // followOwnAvatar() must restore _isSeated = true and stop walk-to-sit Auto-Pilot cleanly.
                session.rlva.processCommand(collarId, "Collar", "@unsit=y")
                grid.dropInitialStandUpPackets = Int.MAX_VALUE
                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = true,
                        sitPosition = localOffset,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }
                assertTrue(session.sitOn(distantId))
                val walking = session.autoPilot.awaitStateValue(what = "walk-to-sit autopilot starts") {
                    it as? AutoPilotState.WalkingTo
                }
                assertEquals(expectedWorldTarget.x, walking.targetX, 1e-3f)
                assertEquals(expectedWorldTarget.y, walking.targetY, 1e-3f)
                assertEquals(expectedWorldTarget.z, walking.targetZ!!, 1e-3f)

                monoClock.addAndGet(3_500L)
                val _ = session.isSeated.awaitState(what = "stand-up timeout restores seated state") { it }
                val _ = session.autoPilot.awaitState(what = "stand-up timeout stops walk-to-sit autopilot") {
                    it == AutoPilotState.Idle
                }
                assertEquals("Timed-out walk-to-sit must not confirm AgentSit", 1, grid.agentSitCount.get())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun groundSitToObjectSitPreservesCameraOffsetsAndForcedMouselookAcrossDelayedParenting() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Ground Sit Cam", "pw", deviceId = "ground-sit-cam"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                val selfAgentId = UUID.fromString(login.agentId)
                val _ = session.scene.awaitObject(40L)

                // Start in an active ground-sit state.
                assertTrue(session.sitOnGround())
                val _ = session.scene.awaitSceneValue(what = "ground-sit animation in scene") { scene ->
                    val anims = scene.avatarAppearance(selfAgentId)?.animations.orEmpty()
                    if (AvatarAnimations.isGroundSitting(anims)) true else null
                }
                assertTrue(session.isSeated.value)
                assertTrue(session.isGroundSitting.value)

                // Sit on an object with custom camera offsets + forced mouselook while parenting is delayed.
                val benchId = UUID(0x1234, 1L)
                val eyeOffset = Vec3(-3.25f, 0.5f, 1.75f)
                val atOffset = Vec3(0.25f, -0.1f, 0.9f)
                grid.deferAgentSitParenting = true
                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = false,
                        sitPosition = Vec3(0f, 0f, 0.55f),
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = eyeOffset,
                        cameraAtOffset = atOffset,
                        forceMouselook = true,
                    )
                }

                assertTrue(session.sitOn(benchId))
                grid.awaitCondition(what = "AgentSit sent from ground sit") { it.agentSitCount.get() == 1 }
                val _ = session.sitCamera.awaitState(what = "sitCamera applied on confirmSit") { it != null }

                // Re-deliver ground-sit animation while still unparented; followOwnAvatar must preserve sitCamera.
                grid.sendAvatarAnimations(listOf(AvatarAnimations.SIT_GROUND_IDS.first()))
                session.followOwnAvatar()
                val pendingCam = session.sitCamera.value
                assertNotNull("sitCamera must not be cleared by ground-sit animation before parenting", pendingCam)
                assertEquals(eyeOffset, pendingCam!!.cameraEyeOffset)
                assertEquals(atOffset, pendingCam.cameraAtOffset)
                assertTrue(pendingCam.forceMouselook)
                assertFalse(session.isGroundSitting.value)

                // Deliver delayed parenting update and verify CameraRig receives the preserved offsets and mouselook.
                grid.sendAvatarParentUpdate(1L)
                grid.groundSeated = false
                grid.sendAvatarAnimations(emptyList())
                val _ = session.scene.awaitSceneValue(what = "delayed parenting applied") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 1L }
                }
                session.followOwnAvatar()

                val confirmedCam = session.sitCamera.value
                assertNotNull("sitCamera must stay populated after delayed parenting completes", confirmedCam)
                assertEquals(eyeOffset, confirmedCam!!.cameraEyeOffset)
                assertEquals(atOffset, confirmedCam.cameraAtOffset)
                assertTrue(confirmedCam.forceMouselook)
                assertTrue(session.isSeated.value)
                assertFalse(session.isGroundSitting.value)

                val rig = CameraRig()
                rig.applySitCamera(confirmedCam.cameraEyeOffset, confirmedCam.cameraAtOffset, confirmedCam.forceMouselook)
                assertEquals(CameraMode.MOUSELOOK, rig.mode)
                rig.applySitCamera(confirmedCam.cameraEyeOffset, confirmedCam.cameraAtOffset, forceMouselook = false)
                val pose = rig.resolveMono(Vec3(100f, 100f, 25f))
                assertEquals(Vec3(96.75f, 100.5f, 26.75f), pose.eye)
                assertEquals(Vec3(100.25f, 99.9f, 25.9f), pose.center)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun concurrentAutoPilotSitResponseWithinStopDistanceDoesNotDeadlockWithStandAndGroundSit() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Sit Lock Race", "pw", deviceId = "sit-lock-race"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val benchObj = session.scene.awaitObject(1L)
                val (benchWorldPos, benchWorldRot) = session.scene.worldTransform(benchObj)!!
                val _ = session.agentPosition.awaitStateValue(what = "agent position initialized") { it }
                val localOffset = Vec3(0f, 0f, 0.55f)
                val expectedWorldTarget = benchWorldPos + benchWorldRot.rotate(localOffset)
                val nearAgentPos = Vec3(expectedWorldTarget.x - 0.5f, expectedWorldTarget.y, expectedWorldTarget.z)
                moveOwnAvatarForTest(session, nearAgentPos)
                val benchId = UUID(0x1234, 1L)
                val responsesIssued = java.util.concurrent.atomic.AtomicInteger(0)

                grid.sitResponseProvider = { id, _ ->
                    responsesIssued.incrementAndGet()
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = true,
                        sitPosition = localOffset,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }

                val startLatch = java.util.concurrent.CountDownLatch(1)
                val stop = java.util.concurrent.atomic.AtomicBoolean(false)
                val failure = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
                val contenderIterations = java.util.concurrent.atomic.AtomicInteger(0)

                val contender = kotlin.concurrent.thread(name = "sit-lock-contender") {
                    try {
                        assertTrue("Timed out waiting for startLatch", startLatch.await(10, java.util.concurrent.TimeUnit.SECONDS))
                        while (!stop.get()) {
                            val _ = session.standUp()
                            val _ = session.sitOnGround()
                            contenderIterations.incrementAndGet()
                        }
                    } catch (t: Throwable) {
                        val _ = failure.compareAndSet(null, t)
                    }
                }

                val driver = kotlin.concurrent.thread(name = "sit-lock-driver") {
                    try {
                        assertTrue("Timed out waiting for startLatch", startLatch.await(10, java.util.concurrent.TimeUnit.SECONDS))
                        repeat(150) {
                            val _ = session.sitOn(benchId)
                            Thread.yield()
                        }
                    } catch (t: Throwable) {
                        val _ = failure.compareAndSet(null, t)
                    }
                }

                try {
                    startLatch.countDown()
                    driver.join(10_000L)
                    assertFalse("Driver thread timed out (possible autoPilotLock/sitStateLock deadlock)", driver.isAlive)
                    grid.awaitCondition(timeoutMs = 5_000L, what = "autoPilot sit responses processed") {
                        responsesIssued.get() > 0 && contenderIterations.get() > 0
                    }
                } finally {
                    stop.set(true)
                    contender.join(10_000L)
                }

                assertFalse("Contender thread timed out (possible autoPilotLock/sitStateLock deadlock)", contender.isAlive)
                assertNull("Unexpected exception during concurrent sit/stand stress: ${failure.get()}", failure.get())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun autoPilotSitTransformsNonZeroLocalOffsetOnRotatedTargetPrim() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Sit Rotated", "pw", deviceId = "sit-rotated"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.agentPosition.awaitStateValue(what = "agent position initialized") { it }

                // Prim at (150, 140, 25) rotated +90 deg around Z: local +X -> world +Y, local +Y -> world -X.
                val targetId = UUID(0x1234, 9001L)
                val rotatedTarget = SimObject(
                    localId = 9001L,
                    fullId = targetId,
                    pcode = PCode.PRIM,
                    position = Vec3(150f, 140f, 25f),
                    rotation = Quat.aroundZ((PI / 2.0).toFloat()),
                    scale = Vec3(2f, 1f, 1f),
                )
                session.scene.putForTest(rotatedTarget)

                val localOffset = Vec3(1.5f, -0.5f, 0.55f)
                // rotZ(+90)(1.5, -0.5, 0.55) = (0.5, 1.5, 0.55) -> world (150.5, 141.5, 25.55)
                val expectedWorld = Vec3(150.5f, 141.5f, 25.55f)
                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = true,
                        sitPosition = localOffset,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }

                assertTrue(session.sitOn(targetId))
                val walking = session.autoPilot.awaitStateValue(what = "rotated prim walk-to-sit autopilot active") {
                    it as? AutoPilotState.WalkingTo
                }
                assertEquals(expectedWorld.x, walking.targetX, 1e-3f)
                assertEquals(expectedWorld.y, walking.targetY, 1e-3f)
                assertEquals(expectedWorld.z, walking.targetZ!!, 1e-3f)
                delay(100)
                assertEquals("AgentSit must wait for autopilot arrival", 0, grid.agentSitCount.get())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun autoPilotSitTransformsLocalOffsetOnLinkedChildPrim() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Sit Child", "pw", deviceId = "sit-child"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.agentPosition.awaitStateValue(what = "agent position initialized") { it }

                // Root at (160, 150, 24) yawed +90 deg around Z.
                val rootPrim = SimObject(
                    localId = 9010L,
                    fullId = UUID(0x1234, 9010L),
                    pcode = PCode.PRIM,
                    position = Vec3(160f, 150f, 24f),
                    rotation = Quat.aroundZ((PI / 2.0).toFloat()),
                    scale = Vec3(2f, 2f, 1f),
                )
                // Child at local (2, 0, 1) yawed another +90 deg around Z -> world pos (160, 152, 25), world rot +180 deg.
                val childId = UUID(0x1234, 9011L)
                val childPrim = SimObject(
                    localId = 9011L,
                    fullId = childId,
                    parentId = rootPrim.localId,
                    pcode = PCode.PRIM,
                    position = Vec3(2f, 0f, 1f),
                    rotation = Quat.aroundZ((PI / 2.0).toFloat()),
                    scale = Vec3(1f, 1f, 1f),
                )
                session.scene.putForTest(rootPrim)
                session.scene.putForTest(childPrim)

                val localOffset = Vec3(1.0f, -0.5f, 0.55f)
                // rotZ(+180)(1.0, -0.5, 0.55) = (-1.0, 0.5, 0.55) -> world (159.0, 152.5, 25.55)
                val expectedWorld = Vec3(159.0f, 152.5f, 25.55f)
                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = true,
                        sitPosition = localOffset,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }

                assertTrue(session.sitOn(childId))
                val walking = session.autoPilot.awaitStateValue(what = "child prim walk-to-sit autopilot active") {
                    it as? AutoPilotState.WalkingTo
                }
                assertEquals(expectedWorld.x, walking.targetX, 1e-3f)
                assertEquals(expectedWorld.y, walking.targetY, 1e-3f)
                assertEquals(expectedWorld.z, walking.targetZ!!, 1e-3f)
                delay(100)
                assertEquals("AgentSit must wait for autopilot arrival", 0, grid.agentSitCount.get())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun autoPilotSitWithZeroLocalOffsetTargetsObjectWorldOrigin() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Sit Zero", "pw", deviceId = "sit-zero"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.agentPosition.awaitStateValue(what = "agent position initialized") { it }

                val targetId = UUID(0x1234, 9020L)
                val target = SimObject(
                    localId = 9020L,
                    fullId = targetId,
                    pcode = PCode.PRIM,
                    position = Vec3(145f, 138f, 26f),
                    rotation = Quat.aroundZ((PI / 3.0).toFloat()),
                    scale = Vec3(1f, 1f, 1f),
                )
                session.scene.putForTest(target)

                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = true,
                        sitPosition = Vec3.ZERO,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }

                assertTrue(session.sitOn(targetId))
                val walking = session.autoPilot.awaitStateValue(what = "zero-offset walk-to-sit autopilot active") {
                    it as? AutoPilotState.WalkingTo
                }
                assertEquals(145f, walking.targetX, 1e-3f)
                assertEquals(138f, walking.targetY, 1e-3f)
                assertEquals(26f, walking.targetZ!!, 1e-3f)
                delay(100)
                assertEquals("AgentSit must wait for autopilot arrival", 0, grid.agentSitCount.get())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun autoPilotSitWithTargetAbsentFromSceneStoreFallsThroughToConfirmSit() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Sit Missing", "pw", deviceId = "sit-missing"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                val notices = session.notices.recordIn(scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.agentPosition.awaitStateValue(what = "agent position initialized") { it }

                val missingTargetId = UUID.randomUUID()
                assertNull(session.scene.findByFullId(missingTargetId))

                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = true,
                        sitPosition = Vec3(0f, 0f, 0.55f),
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }

                // 1. Standing avatar: fail closed without sending AgentSit.
                assertTrue(session.sitOn(missingTargetId))
                val notice = notices.awaitStateValue(what = "unable to sit error notice for missing target") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.typedReason == SessionNoticeReason.UnableToSitOnObject
                    }
                }
                assertEquals(SessionNoticeReason.UnableToSitOnObject, notice.typedReason)
                assertEquals(0, grid.agentSitCount.get())
                assertEquals(AutoPilotState.Idle, session.autoPilot.value)
                assertFalse(session.hasPendingSitRequestForTest())
                assertFalse(session.isSeated.value)

                // 2. Seated avatar: fail closed while preserving active seated state on seat 1.
                grid.sitResponseProvider = null
                val benchId = UUID(0x1234, 1L)
                assertTrue(session.sitOn(benchId))
                grid.awaitCondition(what = "AgentSit sent for initial bench") { it.agentSitCount.get() == 1 }
                val _ = session.isSeated.awaitState(what = "avatar seated on initial bench") { it }
                val _ = session.scene.awaitSceneValue(what = "own avatar parented to seat 1") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 1L }
                }

                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = true,
                        sitPosition = Vec3(0f, 0f, 0.55f),
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }
                assertTrue(session.sitOn(missingTargetId))
                val _ = notices.awaitStateValue(what = "second unable to sit error notice for missing target") { list ->
                    list.filterIsInstance<ViewerNotice.Error>()
                        .count { it.typedReason == SessionNoticeReason.UnableToSitOnObject }
                        .takeIf { it >= 2 }
                }
                assertEquals("Missing autopilot target must not send AgentSit", 1, grid.agentSitCount.get())
                assertEquals("Missing autopilot target must not stand up", 0, grid.standUpCount.get())
                assertEquals(AutoPilotState.Idle, session.autoPilot.value)
                assertFalse(session.hasPendingSitRequestForTest())
                assertTrue(session.isSeated.value)
                assertEquals(1L, session.scene.get(40L)?.parentId)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun autoPilotSitRefreshesLiveTargetWhenSeatTranslatesMidApproach() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Sit Move", "pw", deviceId = "sit-move"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.agentPosition.awaitStateValue(what = "agent position initialized") { it }

                val seatId = UUID(0x1234, 9030L)
                val seatPrim = SimObject(
                    localId = 9030L,
                    fullId = seatId,
                    pcode = PCode.PRIM,
                    position = Vec3(150f, 140f, 25f),
                    rotation = Quat.IDENTITY,
                    scale = Vec3(1f, 1f, 1f),
                )
                session.scene.putForTest(seatPrim)

                val localOffset = Vec3(0.25f, -0.5f, 0.55f)
                val initialWorldTarget = Vec3(150.25f, 139.5f, 25.55f)
                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = true,
                        sitPosition = localOffset,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }

                assertTrue(session.sitOn(seatId))
                val initialWalking = session.autoPilot.awaitStateValue(what = "initial moving-seat autopilot active") {
                    it as? AutoPilotState.WalkingTo
                }
                assertEquals(initialWorldTarget.x, initialWalking.targetX, 1e-3f)
                assertEquals(initialWorldTarget.y, initialWalking.targetY, 1e-3f)
                assertEquals(initialWorldTarget.z, initialWalking.targetZ!!, 1e-3f)

                // Seat translates mid-approach; reaching the stale coordinates must refresh target instead of confirming sit.
                val movedSeat = seatPrim.copy(position = Vec3(162f, 148f, 27f))
                val updatedWorldTarget = Vec3(162.25f, 147.5f, 27.55f)
                session.scene.putForTest(movedSeat)
                moveOwnAvatarForTest(session, initialWorldTarget)
                session.stepAutoPilot()

                val updatedWalking = session.autoPilot.awaitStateValue(what = "refreshed moving-seat autopilot target") { state ->
                    (state as? AutoPilotState.WalkingTo)?.takeIf {
                        kotlin.math.abs(it.targetX - updatedWorldTarget.x) < 1e-3f
                    }
                }
                assertEquals(updatedWorldTarget.x, updatedWalking.targetX, 1e-3f)
                assertEquals(updatedWorldTarget.y, updatedWalking.targetY, 1e-3f)
                assertEquals(updatedWorldTarget.z, updatedWalking.targetZ!!, 1e-3f)
                val expectedDist = sqrt(
                    (
                        (updatedWorldTarget.x - initialWorldTarget.x) * (updatedWorldTarget.x - initialWorldTarget.x) +
                            (updatedWorldTarget.y - initialWorldTarget.y) * (updatedWorldTarget.y - initialWorldTarget.y) +
                            (updatedWorldTarget.z - initialWorldTarget.z) * (updatedWorldTarget.z - initialWorldTarget.z)
                        ).toDouble(),
                ).toFloat()
                assertEquals(expectedDist, updatedWalking.distanceMeters, 1e-2f)
                assertEquals("Must not confirm sit at stale coordinates after seat translated", 0, grid.agentSitCount.get())

                // Reaching the updated live target confirms AgentSit.
                moveOwnAvatarForTest(session, Vec3(updatedWorldTarget.x - 0.5f, updatedWorldTarget.y, updatedWorldTarget.z))
                session.stepAutoPilot()
                grid.awaitCondition(what = "AgentSit sent on arrival at translated seat") { it.agentSitCount.get() == 1 }
                val _ = session.isSeated.awaitState(what = "avatar seated on translated seat") { it }
                assertEquals(AutoPilotState.Idle, session.autoPilot.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun autoPilotSitRefreshesLiveTargetWhenLinksetRootRotatesChildSeatMidApproach() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Sit Rotate", "pw", deviceId = "sit-rotate"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.agentPosition.awaitStateValue(what = "agent position initialized") { it }

                // Root at (160, 150, 24) yawed +90 deg around Z.
                val rootPrim = SimObject(
                    localId = 9040L,
                    fullId = UUID(0x1234, 9040L),
                    pcode = PCode.PRIM,
                    position = Vec3(160f, 150f, 24f),
                    rotation = Quat.aroundZ((PI / 2.0).toFloat()),
                    scale = Vec3(2f, 2f, 1f),
                )
                // Child at local (2, 0, 1) yawed +90 deg -> initially world pos (160, 152, 25), world rot +180 deg.
                val childId = UUID(0x1234, 9041L)
                val childPrim = SimObject(
                    localId = 9041L,
                    fullId = childId,
                    parentId = rootPrim.localId,
                    pcode = PCode.PRIM,
                    position = Vec3(2f, 0f, 1f),
                    rotation = Quat.aroundZ((PI / 2.0).toFloat()),
                    scale = Vec3(1f, 1f, 1f),
                )
                session.scene.putForTest(rootPrim)
                session.scene.putForTest(childPrim)

                val localOffset = Vec3(1.0f, -0.5f, 0.55f)
                // Initial: rotZ(+180)(1.0, -0.5, 0.55) = (-1.0, 0.5, 0.55) -> world (159.0, 152.5, 25.55)
                val initialWorldTarget = Vec3(159.0f, 152.5f, 25.55f)
                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = true,
                        sitPosition = localOffset,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }

                assertTrue(session.sitOn(childId))
                val initialWalking = session.autoPilot.awaitStateValue(what = "initial rotating-linkset autopilot active") {
                    it as? AutoPilotState.WalkingTo
                }
                assertEquals(initialWorldTarget.x, initialWalking.targetX, 1e-3f)
                assertEquals(initialWorldTarget.y, initialWalking.targetY, 1e-3f)
                assertEquals(initialWorldTarget.z, initialWalking.targetZ!!, 1e-3f)

                // Rotate root back to identity (0 deg):
                // Child world pos becomes (162, 150, 25), world rot becomes +90 deg.
                // rotZ(+90)(1.0, -0.5, 0.55) = (0.5, 1.0, 0.55) -> world (162.5, 151.0, 25.55)
                val updatedWorldTarget = Vec3(162.5f, 151.0f, 25.55f)
                session.scene.putForTest(rootPrim.copy(rotation = Quat.IDENTITY))
                moveOwnAvatarForTest(session, initialWorldTarget)
                session.stepAutoPilot()

                val updatedWalking = session.autoPilot.awaitStateValue(what = "refreshed rotated-child autopilot target") { state ->
                    (state as? AutoPilotState.WalkingTo)?.takeIf {
                        kotlin.math.abs(it.targetX - updatedWorldTarget.x) < 1e-3f
                    }
                }
                assertEquals(updatedWorldTarget.x, updatedWalking.targetX, 1e-3f)
                assertEquals(updatedWorldTarget.y, updatedWalking.targetY, 1e-3f)
                assertEquals(updatedWorldTarget.z, updatedWalking.targetZ!!, 1e-3f)
                assertEquals("Must not confirm sit at stale coordinates after linkset rotated", 0, grid.agentSitCount.get())

                // Reaching the rotated child target confirms AgentSit.
                moveOwnAvatarForTest(session, Vec3(updatedWorldTarget.x - 0.5f, updatedWorldTarget.y, updatedWorldTarget.z))
                session.stepAutoPilot()
                grid.awaitCondition(what = "AgentSit sent on arrival at rotated child seat") { it.agentSitCount.get() == 1 }
                val _ = session.isSeated.awaitState(what = "avatar seated on rotated child seat") { it }
                assertEquals(AutoPilotState.Idle, session.autoPilot.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun autoPilotSitCancelsCleanlyWhenSeatDeletedMidApproach() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Sit Delete", "pw", deviceId = "sit-delete"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.agentPosition.awaitStateValue(what = "agent position initialized") { it }

                val seatId = UUID(0x1234, 9050L)
                val seatPrim = SimObject(
                    localId = 9050L,
                    fullId = seatId,
                    pcode = PCode.PRIM,
                    position = Vec3(150f, 140f, 25f),
                    rotation = Quat.IDENTITY,
                    scale = Vec3(1f, 1f, 1f),
                )
                session.scene.putForTest(seatPrim)

                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = true,
                        sitPosition = Vec3(0f, 0f, 0.55f),
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }

                assertTrue(session.sitOn(seatId))
                val walking = session.autoPilot.awaitStateValue(what = "deleted-seat autopilot active") {
                    it as? AutoPilotState.WalkingTo
                }

                // Delete the seat from SceneStore mid-approach.
                val _ = session.scene.process(
                    Received(Msg.KillObject, WireWriter().u8(1).u32(seatPrim.localId).toByteArray()),
                )
                assertNull(session.scene.findByFullId(seatId))
                session.stepAutoPilot()

                assertEquals(AutoPilotState.Idle, session.autoPilot.value)
                val expectedMsg = "${walking.label} is no longer nearby"
                val _ = session.chat.awaitStateValue(what = "deleted-seat system notice") { entries ->
                    entries.firstOrNull { it.text == expectedMsg }
                }
                assertEquals("Deleted seat must not send AgentSit", 0, grid.agentSitCount.get())

                // Reaching the old coordinates afterwards must still not confirm sit.
                moveOwnAvatarForTest(session, Vec3(150f, 140f, 25.55f))
                session.stepAutoPilot()
                assertEquals("Deleted seat must remain cancelled without sending AgentSit", 0, grid.agentSitCount.get())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun passiveCameraHeadingUpdatesKeepPendingSitIntactWhileExplicitTurnCancelsIt() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Sit Cam Drag", "pw", deviceId = "sit-cam-drag"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val benchObj = session.scene.awaitObject(1L)
                val (benchWorldPos, benchWorldRot) = session.scene.worldTransform(benchObj)!!
                val _ = session.agentPosition.awaitStateValue(what = "agent position initialized") { it }
                val localOffset = Vec3(0.25f, -0.5f, 0.55f)
                val expectedWorldTarget = benchWorldPos + benchWorldRot.rotate(localOffset)
                val benchId = UUID(0x1234, 1L)

                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = true,
                        sitPosition = localOffset,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }

                // 1. Start walk-to-sit Auto-Pilot and dispatch passive camera heading updates (Follow & Mouselook).
                assertTrue(session.sitOn(benchId))
                val _ = session.autoPilot.awaitStateValue(what = "walk-to-sit autopilot active") { state ->
                    state as? AutoPilotState.WalkingTo
                }

                session.setMovement(
                    forward = 0,
                    strafe = 0,
                    yaw = 0.85f,
                    turn = 0,
                    mouselook = false,
                    cameraHeadingOnly = true,
                )
                session.setMovement(
                    forward = 0,
                    strafe = 0,
                    yaw = 1.25f,
                    turn = 0,
                    mouselook = true,
                    cameraHeadingOnly = true,
                )
                assertTrue(
                    "Passive camera heading drags must not cancel walk-to-sit Auto-Pilot",
                    session.autoPilot.value is AutoPilotState.WalkingTo,
                )

                // Arrival still completes the pending object sit cleanly.
                moveOwnAvatarForTest(session, expectedWorldTarget)
                session.stepAutoPilot()
                grid.awaitCondition(what = "AgentSit sent after passive camera drags") { it.agentSitCount.get() == 1 }
                val _ = session.isSeated.awaitState(what = "avatar seated after passive camera drags") { it }

                // 2. Stand up, start a second walk-to-sit, and confirm explicit turn != 0 cancels it.
                assertTrue(session.standUp())
                val _ = session.isSeated.awaitState(what = "avatar standing") { !it }
                val _ = session.scene.awaitSceneValue(what = "avatar unparented") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 0L }
                }
                val farPos = Vec3(expectedWorldTarget.x - 10f, expectedWorldTarget.y, expectedWorldTarget.z)
                moveOwnAvatarForTest(session, farPos)

                assertTrue(session.sitOn(benchId))
                val _ = session.autoPilot.awaitStateValue(what = "second walk-to-sit autopilot active") { state ->
                    state as? AutoPilotState.WalkingTo
                }
                session.setMovement(forward = 0, strafe = 0, yaw = 0.3f, turn = 1, cameraHeadingOnly = false)
                assertEquals("Explicit turn must cancel walk-to-sit Auto-Pilot", AutoPilotState.Idle, session.autoPilot.value)
                session.setMovement(forward = 0, strafe = 0, yaw = 0.3f, turn = 0, cameraHeadingOnly = false)
                delay(120)
                assertEquals("Cancelled sit must not send AgentSit", 1, grid.agentSitCount.get())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun seatedAndMouselookCameraHeadingUpdatesEmitZeroYawControlFlags() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Vehicle Cam", "pw", deviceId = "vehicle-cam"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)

                val benchId = UUID(0x1234, 1L)
                assertTrue(session.sitOn(benchId))
                val _ = session.isSeated.awaitState(what = "avatar seated on vehicle") { it }

                val yawControlMask = AgentControl.YAW_POS or
                    AgentControl.YAW_NEG or
                    AgentControl.TURN_LEFT or
                    AgentControl.TURN_RIGHT
                val seatedYawBeforeDrag = session.bodyYawRadians

                // Clear earlier packets and drag camera in Follow mode while seated: bodyYaw stays locked and zero yaw/turn flags emit.
                grid.controlFlagsReceived.clear()
                session.setMovement(
                    forward = 0,
                    strafe = 0,
                    yaw = seatedYawBeforeDrag + 0.9f,
                    turn = 0,
                    mouselook = false,
                    cameraHeadingOnly = true,
                )
                delay(150)
                assertEquals(seatedYawBeforeDrag, session.bodyYawRadians, 1e-4f)
                assertTrue(
                    "Seated Follow camera drag must emit zero yaw/turn flags",
                    grid.controlFlagsReceived.none { flags -> (flags and yawControlMask) != 0L },
                )

                // Drag camera in Mouselook mode while seated: MOUSELOOK is transmitted, bodyYaw stays locked, yaw/turn bits stay zero.
                grid.controlFlagsReceived.clear()
                session.setMovement(
                    forward = 0,
                    strafe = 0,
                    yaw = seatedYawBeforeDrag - 0.6f,
                    turn = 0,
                    mouselook = true,
                    cameraHeadingOnly = true,
                )
                grid.awaitCondition(what = "Mouselook camera heading AgentUpdate received") {
                    it.controlFlagsReceived.any { flags -> (flags and AgentControl.MOUSELOOK) != 0L }
                }
                assertEquals(seatedYawBeforeDrag, session.bodyYawRadians, 1e-4f)
                assertTrue(
                    "Seated Mouselook camera drag must emit zero yaw/turn flags",
                    grid.controlFlagsReceived.none { flags -> (flags and yawControlMask) != 0L },
                )

                // Seated cameraHeadingOnly = false throttle, fire, and mouselook toggle must keep bodyYaw locked while emitting flags.
                grid.controlFlagsReceived.clear()
                session.setMovement(
                    forward = 1,
                    strafe = 0,
                    yaw = seatedYawBeforeDrag + 0.75f,
                    turn = 0,
                    mouselook = false,
                    cameraHeadingOnly = false,
                )
                grid.awaitCondition(what = "Seated throttle AT_POS received") {
                    it.controlFlagsReceived.any { flags -> (flags and AgentControl.AT_POS) != 0L }
                }
                assertEquals(
                    "Seated throttle must keep bodyYaw anchored",
                    seatedYawBeforeDrag,
                    session.bodyYawRadians,
                    1e-4f,
                )

                grid.controlFlagsReceived.clear()
                session.setMovement(
                    forward = 0,
                    strafe = 0,
                    yaw = seatedYawBeforeDrag - 0.55f,
                    turn = 0,
                    mouselook = false,
                    primaryFire = true,
                    cameraHeadingOnly = false,
                )
                grid.awaitCondition(what = "Seated primary fire LBUTTON_DOWN received") {
                    it.controlFlagsReceived.any { flags -> (flags and AgentControl.LBUTTON_DOWN) != 0L }
                }
                assertEquals(
                    "Seated primary fire must keep bodyYaw anchored",
                    seatedYawBeforeDrag,
                    session.bodyYawRadians,
                    1e-4f,
                )

                grid.controlFlagsReceived.clear()
                session.setMovement(
                    forward = 0,
                    strafe = 0,
                    yaw = seatedYawBeforeDrag + 0.45f,
                    turn = 0,
                    mouselook = true,
                    primaryFire = false,
                    cameraHeadingOnly = false,
                )
                grid.awaitCondition(what = "Seated mouselook toggle MOUSELOOK received") {
                    it.controlFlagsReceived.any { flags -> (flags and AgentControl.MOUSELOOK) != 0L }
                }
                assertEquals(
                    "Seated mouselook toggle must keep bodyYaw anchored",
                    seatedYawBeforeDrag,
                    session.bodyYawRadians,
                    1e-4f,
                )

                // Explicit turn control while seated MUST still emit YAW_POS / YAW_NEG to steer the vehicle while keeping bodyYaw locked.
                grid.controlFlagsReceived.clear()
                session.setMovement(
                    forward = 0,
                    strafe = 0,
                    yaw = seatedYawBeforeDrag + 0.35f,
                    turn = 1,
                    mouselook = false,
                    cameraHeadingOnly = false,
                )
                grid.awaitCondition(what = "Explicit turn YAW_POS received") {
                    it.controlFlagsReceived.any { flags -> (flags and AgentControl.YAW_POS) != 0L }
                }
                assertEquals(
                    "Seated explicit left turn must keep bodyYaw anchored",
                    seatedYawBeforeDrag,
                    session.bodyYawRadians,
                    1e-4f,
                )

                grid.controlFlagsReceived.clear()
                session.setMovement(
                    forward = 0,
                    strafe = 0,
                    yaw = seatedYawBeforeDrag - 0.8f,
                    turn = -1,
                    mouselook = false,
                    cameraHeadingOnly = false,
                )
                grid.awaitCondition(what = "Explicit turn YAW_NEG received") {
                    it.controlFlagsReceived.any { flags -> (flags and AgentControl.YAW_NEG) != 0L }
                }
                assertEquals(
                    "Seated explicit right turn must keep bodyYaw anchored",
                    seatedYawBeforeDrag,
                    session.bodyYawRadians,
                    1e-4f,
                )

                // Stand up and verify ground-sit locks bodyYaw for both passive and active movement inputs while standing updates work.
                assertTrue(session.standUp())
                val _ = session.isSeated.awaitState(what = "avatar standing after seated drag test") { !it }
                session.setMovement(
                    forward = 0,
                    strafe = 0,
                    yaw = 0.2f,
                    turn = 0,
                    mouselook = false,
                    cameraHeadingOnly = true,
                )
                assertEquals(0.2f, session.bodyYawRadians, 1e-4f)

                assertTrue(session.sitOnGround())
                val _ = session.isGroundSitting.awaitState(what = "avatar ground-sitting") { it }
                session.setMovement(
                    forward = 0,
                    strafe = 0,
                    yaw = 1.1f,
                    turn = 0,
                    mouselook = false,
                    cameraHeadingOnly = true,
                )
                assertEquals(0.2f, session.bodyYawRadians, 1e-4f)

                grid.controlFlagsReceived.clear()
                session.setMovement(
                    forward = 1,
                    strafe = 0,
                    yaw = 1.3f,
                    turn = 0,
                    mouselook = false,
                    cameraHeadingOnly = false,
                )
                grid.awaitCondition(what = "Ground-sitting throttle AT_POS received") {
                    it.controlFlagsReceived.any { flags -> (flags and AgentControl.AT_POS) != 0L }
                }
                assertEquals(
                    "Ground-sitting throttle must keep bodyYaw anchored",
                    0.2f,
                    session.bodyYawRadians,
                    1e-4f,
                )

                grid.controlFlagsReceived.clear()
                session.setMovement(
                    forward = 0,
                    strafe = 0,
                    yaw = -0.9f,
                    turn = 0,
                    mouselook = true,
                    primaryFire = true,
                    cameraHeadingOnly = false,
                )
                grid.awaitCondition(what = "Ground-sitting mouselook fire received") {
                    it.controlFlagsReceived.any { flags ->
                        (flags and AgentControl.MOUSELOOK) != 0L &&
                            (flags and AgentControl.ML_LBUTTON_DOWN) != 0L
                    }
                }
                assertEquals(
                    "Ground-sitting fire and mouselook toggle must keep bodyYaw anchored",
                    0.2f,
                    session.bodyYawRadians,
                    1e-4f,
                )

                grid.controlFlagsReceived.clear()
                session.setMovement(
                    forward = 0,
                    strafe = 0,
                    yaw = -1.2f,
                    turn = 1,
                    mouselook = false,
                    primaryFire = false,
                    cameraHeadingOnly = false,
                )
                grid.awaitCondition(what = "Ground-sitting explicit turn YAW_POS received") {
                    it.controlFlagsReceived.any { flags -> (flags and AgentControl.YAW_POS) != 0L }
                }
                assertEquals(
                    "Ground-sitting explicit turn must keep bodyYaw anchored",
                    0.2f,
                    session.bodyYawRadians,
                    1e-4f,
                )

                assertTrue(session.standUp())
                val _ = session.isGroundSitting.awaitState(what = "avatar standing after ground-sit") { !it }
                session.setMovement(
                    forward = 0,
                    strafe = 0,
                    yaw = 0.45f,
                    turn = 0,
                    mouselook = false,
                    cameraHeadingOnly = false,
                )
                assertEquals(
                    "Standing cameraHeadingOnly=false must resume updating bodyYaw",
                    0.45f,
                    session.bodyYawRadians,
                    1e-4f,
                )
                session.setMovement(
                    forward = 0,
                    strafe = 0,
                    yaw = 0.2f,
                    turn = 0,
                    mouselook = false,
                    cameraHeadingOnly = false,
                )
                assertEquals(0.2f, session.bodyYawRadians, 1e-4f)

                // Script-blocked yaw prevents passive bodyYaw changes in the blocked direction only.
                val blockYawPosBody = WireWriter()
                    .u8(1)
                    .bool(true)
                    .u32(AgentControl.YAW_POS)
                    .bool(false)
                    .toByteArray()
                grid.sendPacket(Msg.ScriptControlChange, blockYawPosBody, reliable = true)
                val _ = session.scriptControls.awaitState(what = "YAW_POS blocked") { it.isBlocked(AgentControl.YAW_POS) }

                session.setMovement(
                    forward = 0,
                    strafe = 0,
                    yaw = 0.9f,
                    turn = 0,
                    mouselook = false,
                    cameraHeadingOnly = true,
                )
                assertEquals("Positive passive yaw must be blocked by YAW_POS", 0.2f, session.bodyYawRadians, 1e-4f)

                session.setMovement(
                    forward = 0,
                    strafe = 0,
                    yaw = -0.3f,
                    turn = 0,
                    mouselook = false,
                    cameraHeadingOnly = true,
                )
                assertEquals("Unblocked negative passive yaw must still update bodyYaw", -0.3f, session.bodyYawRadians, 1e-4f)

                val blockYawNegBody = WireWriter()
                    .u8(1)
                    .bool(true)
                    .u32(AgentControl.YAW_NEG)
                    .bool(false)
                    .toByteArray()
                grid.sendPacket(Msg.ScriptControlChange, blockYawNegBody, reliable = true)
                val _ = session.scriptControls.awaitState(what = "YAW_NEG blocked") { it.isBlocked(AgentControl.YAW_NEG) }

                session.setMovement(
                    forward = 0,
                    strafe = 0,
                    yaw = -1.1f,
                    turn = 0,
                    mouselook = false,
                    cameraHeadingOnly = true,
                )
                assertEquals("Negative passive yaw must be blocked by YAW_NEG", -0.3f, session.bodyYawRadians, 1e-4f)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun confirmSitClearsFlightDirectionalMovementAndSprintFlagsAndSendsAgentUpdate() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Sit Move Clear", "pw", deviceId = "sit-move-clear"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)

                val directionalAndSprintMask =
                    AgentControl.AT_POS or
                        AgentControl.AT_NEG or
                        AgentControl.LEFT_POS or
                        AgentControl.LEFT_NEG or
                        AgentControl.UP_POS or
                        AgentControl.UP_NEG or
                        AgentControl.TURN_LEFT or
                        AgentControl.TURN_RIGHT or
                        AgentControl.YAW_POS or
                        AgentControl.YAW_NEG or
                        AgentControl.FAST_AT or
                        AgentControl.FAST_LEFT or
                        AgentControl.FAST_UP

                // Fly forward with strafe, climb, turn, sprint, and mouselook active before sitting on an object.
                session.setMovement(
                    forward = 1,
                    strafe = -1,
                    up = 1,
                    turn = -1,
                    fly = true,
                    fast = true,
                    mouselook = true,
                )
                assertTrue(session.isFlying.value)
                assertEquals(1, session.locomotion.value.forward)
                assertEquals(-1, session.locomotion.value.strafe)
                assertEquals(1, session.locomotion.value.up)
                assertEquals(-1, session.locomotion.value.turn)
                assertTrue(session.locomotion.value.isRunning)

                val benchId = UUID(0x1234, 1L)
                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = false,
                        sitPosition = Vec3(0f, 0f, 0.55f),
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }

                grid.controlFlagsReceived.clear()
                assertTrue("Object sit must remain allowed while flying", session.sitOn(benchId))
                grid.awaitCondition(what = "AgentSit sent and cleared AgentUpdate received") {
                    it.agentSitCount.get() >= 1 &&
                        it.controlFlagsReceived.any { flags ->
                            (flags and AgentControl.MOUSELOOK) != 0L &&
                                (flags and AgentControl.FLY) == 0L &&
                                (flags and directionalAndSprintMask) == 0L
                        }
                }
                val _ = session.isSeated.awaitState(what = "avatar seated on object") { it }

                val loco = session.locomotion.value
                assertFalse("confirmSit must clear flight", session.isFlying.value)
                assertFalse(loco.isFlying)
                assertEquals(0, loco.forward)
                assertEquals(0, loco.strafe)
                assertEquals(0, loco.up)
                assertEquals(0, loco.turn)
                assertFalse("confirmSit must clear locomotion isRunning", loco.isRunning)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun standUpClearsDirectionalMovementAndSprintFlagsWhilePreservingMouselookAndAlwaysRun() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Stand Move Clear", "pw", deviceId = "stand-move-clear"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)

                val directionalAndSprintMask =
                    AgentControl.AT_POS or
                        AgentControl.AT_NEG or
                        AgentControl.LEFT_POS or
                        AgentControl.LEFT_NEG or
                        AgentControl.UP_POS or
                        AgentControl.UP_NEG or
                        AgentControl.TURN_LEFT or
                        AgentControl.TURN_RIGHT or
                        AgentControl.YAW_POS or
                        AgentControl.YAW_NEG or
                        AgentControl.FAST_AT or
                        AgentControl.FAST_LEFT or
                        AgentControl.FAST_UP

                val benchId = UUID(0x1234, 1L)
                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = false,
                        sitPosition = Vec3(0f, 0f, 0.55f),
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }

                assertTrue(session.sitOn(benchId))
                val _ = session.isSeated.awaitState(what = "avatar seated on object") { it }

                // Hold directional, sprint, and mouselook inputs while seated (e.g. vehicle controls or held joystick).
                session.setMovement(
                    forward = 1,
                    strafe = -1,
                    up = 1,
                    turn = -1,
                    fast = true,
                    mouselook = true,
                )
                assertEquals(1, session.locomotion.value.forward)
                assertEquals(-1, session.locomotion.value.strafe)
                assertEquals(1, session.locomotion.value.up)
                assertEquals(-1, session.locomotion.value.turn)
                assertTrue(session.locomotion.value.isRunning)

                grid.controlFlagsReceived.clear()
                assertTrue(session.standUp())
                grid.awaitCondition(what = "STAND_UP AgentUpdate received without directional/sprint flags") {
                    it.controlFlagsReceived.any { flags ->
                        (flags and AgentControl.STAND_UP) != 0L &&
                            (flags and AgentControl.MOUSELOOK) != 0L &&
                            (flags and directionalAndSprintMask) == 0L
                    }
                }
                assertTrue(
                    "No STAND_UP packet may carry stale directional or FAST_* flags",
                    grid.controlFlagsReceived
                        .filter { (it and AgentControl.STAND_UP) != 0L }
                        .all { (it and directionalAndSprintMask) == 0L && (it and AgentControl.MOUSELOOK) != 0L },
                )

                val loco = session.locomotion.value
                assertFalse(session.isSeated.value)
                assertFalse(loco.isSeated)
                assertFalse(loco.isGroundSitting)
                assertEquals(0, loco.forward)
                assertEquals(0, loco.strafe)
                assertEquals(0, loco.up)
                assertEquals(0, loco.turn)
                assertFalse("standUp must clear locomotion isRunning", loco.isRunning)

                // Standing up with persistent alwaysRun enabled must preserve alwaysRun while still clearing axes.
                session.setAlwaysRun(true)
                assertTrue(session.alwaysRun.value)
                assertTrue(session.sitOn(benchId))
                val _ = session.isSeated.awaitState(what = "avatar re-seated on object") { it }
                session.setMovement(
                    forward = 1,
                    strafe = 1,
                    up = -1,
                    turn = 1,
                    fast = false,
                    mouselook = true,
                )
                assertTrue(session.locomotion.value.isRunning)

                grid.controlFlagsReceived.clear()
                assertTrue(session.standUp())
                grid.awaitCondition(what = "second STAND_UP AgentUpdate received cleanly") {
                    it.controlFlagsReceived.any { flags ->
                        (flags and AgentControl.STAND_UP) != 0L &&
                            (flags and AgentControl.MOUSELOOK) != 0L &&
                            (flags and directionalAndSprintMask) == 0L
                    }
                }
                assertTrue("standUp must preserve persistent alwaysRun preference", session.alwaysRun.value)
                assertEquals(0, session.locomotion.value.forward)
                assertEquals(0, session.locomotion.value.strafe)
                assertEquals(0, session.locomotion.value.up)
                assertEquals(0, session.locomotion.value.turn)
                assertFalse(session.locomotion.value.isRunning)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun objectToGroundSitTransitionClearsDirectionalMovementAndSprintFlagsOnStandUp() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Obj Ground Clear", "pw", deviceId = "obj-ground-clear"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)

                val directionalAndSprintMask =
                    AgentControl.AT_POS or
                        AgentControl.AT_NEG or
                        AgentControl.LEFT_POS or
                        AgentControl.LEFT_NEG or
                        AgentControl.UP_POS or
                        AgentControl.UP_NEG or
                        AgentControl.TURN_LEFT or
                        AgentControl.TURN_RIGHT or
                        AgentControl.YAW_POS or
                        AgentControl.YAW_NEG or
                        AgentControl.FAST_AT or
                        AgentControl.FAST_LEFT or
                        AgentControl.FAST_UP

                val benchId = UUID(0x1234, 1L)
                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = false,
                        sitPosition = Vec3(0f, 0f, 0.55f),
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }

                assertTrue(session.sitOn(benchId))
                val _ = session.isSeated.awaitState(what = "avatar seated on object") { it }

                session.setMovement(
                    forward = 1,
                    strafe = -1,
                    up = 1,
                    turn = -1,
                    fast = true,
                    mouselook = true,
                )
                assertEquals(1, session.locomotion.value.forward)
                assertTrue(session.locomotion.value.isRunning)

                grid.controlFlagsReceived.clear()
                assertTrue("Object-to-ground sit transition must succeed", session.sitOnGround())
                grid.awaitCondition(what = "STAND_UP packet emitted during object-to-ground transition") {
                    it.controlFlagsReceived.any { flags ->
                        (flags and AgentControl.STAND_UP) != 0L &&
                            (flags and AgentControl.MOUSELOOK) != 0L &&
                            (flags and directionalAndSprintMask) == 0L
                    }
                }
                assertTrue(
                    "STAND_UP packets during object-to-ground sit must not include directional or FAST_* flags",
                    grid.controlFlagsReceived
                        .filter { (it and AgentControl.STAND_UP) != 0L }
                        .all { (it and directionalAndSprintMask) == 0L && (it and AgentControl.MOUSELOOK) != 0L },
                )

                val loco = session.locomotion.value
                assertEquals(0, loco.forward)
                assertEquals(0, loco.strafe)
                assertEquals(0, loco.up)
                assertEquals(0, loco.turn)
                assertFalse("Object-to-ground sit must clear locomotion isRunning", loco.isRunning)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun rlvaForceUnsitClearsDirectionalMovementAndSprintFlagsWhilePreservingMouselook() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "RLVa Unsit Clear", "pw", deviceId = "rlva-unsit-clear"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                session.setRlvaEnabled(true)

                val directionalAndSprintMask =
                    AgentControl.AT_POS or
                        AgentControl.AT_NEG or
                        AgentControl.LEFT_POS or
                        AgentControl.LEFT_NEG or
                        AgentControl.UP_POS or
                        AgentControl.UP_NEG or
                        AgentControl.TURN_LEFT or
                        AgentControl.TURN_RIGHT or
                        AgentControl.YAW_POS or
                        AgentControl.YAW_NEG or
                        AgentControl.FAST_AT or
                        AgentControl.FAST_LEFT or
                        AgentControl.FAST_UP

                val benchId = UUID(0x1234, 1L)
                val collarId = UUID.randomUUID()
                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = false,
                        sitPosition = Vec3(0f, 0f, 0.55f),
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }

                assertTrue(session.sitOn(benchId))
                val _ = session.isSeated.awaitState(what = "avatar seated on object") { it }

                session.setMovement(
                    forward = 1,
                    strafe = -1,
                    up = 1,
                    turn = -1,
                    fast = true,
                    mouselook = true,
                )
                assertEquals(1, session.locomotion.value.forward)
                assertTrue(session.locomotion.value.isRunning)

                grid.controlFlagsReceived.clear()
                grid.sendOwnerSay(collarId, "Collar", "@unsit=force")
                grid.awaitCondition(what = "RLVa ForceUnsit emits clean STAND_UP AgentUpdate") {
                    it.controlFlagsReceived.any { flags ->
                        (flags and AgentControl.STAND_UP) != 0L &&
                            (flags and AgentControl.MOUSELOOK) != 0L &&
                            (flags and directionalAndSprintMask) == 0L
                    }
                }
                val _ = session.isSeated.awaitState(what = "RLVa ForceUnsit clears seated state") { !it }
                assertTrue(
                    "RLVa ForceUnsit STAND_UP packets must not include directional or FAST_* flags",
                    grid.controlFlagsReceived
                        .filter { (it and AgentControl.STAND_UP) != 0L }
                        .all { (it and directionalAndSprintMask) == 0L && (it and AgentControl.MOUSELOOK) != 0L },
                )

                val loco = session.locomotion.value
                assertFalse(loco.isSeated)
                assertFalse(loco.isGroundSitting)
                assertEquals(0, loco.forward)
                assertEquals(0, loco.strafe)
                assertEquals(0, loco.up)
                assertEquals(0, loco.turn)
                assertFalse("RLVa ForceUnsit must clear locomotion isRunning", loco.isRunning)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun rejectedSitResponseWhileSeatedPreservesActiveSitCameraAndEmitsNotice() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Sit Reject Seated", "pw", deviceId = "sit-reject-seated"),
                )
                val session = createTestViewerSession(http, scope)
                val notices = session.notices.recordIn(scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)

                val firstSeatId = UUID(0x1234, 1L)
                val secondSeatId = UUID(0x1234, 2L)
                val eyeOffset = Vec3(-2.75f, 0.25f, 1.4f)
                val atOffset = Vec3(0.5f, -0.2f, 0.9f)
                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = false,
                        sitPosition = Vec3(0f, 0f, 0.55f),
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = eyeOffset,
                        cameraAtOffset = atOffset,
                        forceMouselook = true,
                    )
                }

                assertTrue(session.sitOn(firstSeatId))
                grid.awaitCondition(what = "AgentSit sent for first seat") { it.agentSitCount.get() == 1 }
                val _ = session.isSeated.awaitState(what = "avatar seated on first object") { it }
                val _ = session.scene.awaitSceneValue(what = "own avatar parented to first object") { scene ->
                    scene.get(40L)?.takeIf { it.parentId != 0L }
                }

                val initialCam = session.sitCamera.value
                assertNotNull(initialCam)
                assertEquals(firstSeatId, initialCam!!.targetId)
                assertEquals(eyeOffset, initialCam.cameraEyeOffset)
                assertEquals(atOffset, initialCam.cameraAtOffset)
                assertTrue(initialCam.forceMouselook)

                // Now reject a sit request on a second object with NULL_UUID while still seated on the first.
                grid.sitResponseProvider = { _, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = Messages.NULL_UUID,
                        autoPilot = false,
                        sitPosition = Vec3.ZERO,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }

                assertTrue(session.sitOn(secondSeatId))
                val notice = notices.awaitStateValue(what = "sit rejection error notice while seated") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.typedReason == SessionNoticeReason.UnableToSitOnObject
                    }
                }
                assertEquals(SessionNoticeReason.UnableToSitOnObject, notice.typedReason)

                assertEquals("AgentSit must not be sent for rejected second sit", 1, grid.agentSitCount.get())
                assertTrue("Avatar must remain seated after rejected sit", session.isSeated.value)
                assertFalse(session.isGroundSitting.value)
                val preservedCam = session.sitCamera.value
                assertNotNull("Active sit camera must be preserved on rejected sit while seated", preservedCam)
                assertEquals(firstSeatId, preservedCam!!.targetId)
                assertEquals(eyeOffset, preservedCam.cameraEyeOffset)
                assertEquals(atOffset, preservedCam.cameraAtOffset)
                assertTrue("forceMouselook must be preserved on rejected sit while seated", preservedCam.forceMouselook)

                // Explicitly standing up afterwards must still clear sitCamera.
                assertTrue(session.standUp())
                assertNull("standUp must still clear sitCamera", session.sitCamera.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun rejectedSitResponseWhileGroundSittingKeepsSitCameraNullAndPreservesGroundSit() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Sit Reject Ground", "pw", deviceId = "sit-reject-ground"),
                )
                val session = createTestViewerSession(http, scope)
                val notices = session.notices.recordIn(scope)
                session.connect(login)
                val selfAgentId = UUID.fromString(login.agentId)
                val _ = session.scene.awaitObject(40L)

                assertTrue(session.sitOnGround())
                val _ = session.scene.awaitSceneValue(what = "ground-sit animation in scene") { scene ->
                    val anims = scene.avatarAppearance(selfAgentId)?.animations.orEmpty()
                    if (AvatarAnimations.isGroundSitting(anims)) true else null
                }
                assertTrue(session.isSeated.value)
                assertTrue(session.isGroundSitting.value)
                assertNull(session.sitCamera.value)

                val benchId = UUID(0x1234, 1L)
                grid.sitResponseProvider = { _, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = Messages.NULL_UUID,
                        autoPilot = false,
                        sitPosition = Vec3.ZERO,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }

                assertTrue(session.sitOn(benchId))
                val notice = notices.awaitStateValue(what = "sit rejection error notice while ground-sitting") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.typedReason == SessionNoticeReason.UnableToSitOnObject
                    }
                }
                assertEquals(SessionNoticeReason.UnableToSitOnObject, notice.typedReason)

                assertEquals("AgentSit must not be sent on NULL_UUID rejection", 0, grid.agentSitCount.get())
                assertNull("sitCamera must remain null when ground-sitting", session.sitCamera.value)
                assertTrue("Avatar must remain ground-sitting after rejected object sit", session.isGroundSitting.value)
                assertTrue(session.isSeated.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun directSeatSwitchAcrossLinksetsStagesCameraUntilReparentingArrives() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val nowMs = java.util.concurrent.atomic.AtomicLong(1_000L)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Seat Switch Delay", "pw", deviceId = "seat-switch-delay"),
                )
                val session = ViewerSession(
                    http,
                    scope,
                    monotonicClock = { nowMs.get() },
                    endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                    sitTransitionGraceMs = 3_000L,
                )
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.scene.awaitObject(1L)
                val _ = session.scene.awaitObject(2L)

                val seatAId = UUID(0x1234, 1L)
                val seatBId = UUID(0x1234, 2L)
                val eyeOffsetA = Vec3(-2.0f, 0.2f, 1.1f)
                val atOffsetA = Vec3(0.1f, 0.0f, 0.6f)
                val eyeOffsetB = Vec3(-4.5f, -0.5f, 2.2f)
                val atOffsetB = Vec3(0.4f, 0.3f, 1.0f)

                grid.sitResponseProvider = { id, _ ->
                    when (id) {
                        seatAId -> Incoming.AvatarSitResponse(
                            targetId = id,
                            autoPilot = false,
                            sitPosition = Vec3(0f, 0f, 0.5f),
                            sitRotation = Quat.IDENTITY,
                            cameraEyeOffset = eyeOffsetA,
                            cameraAtOffset = atOffsetA,
                            forceMouselook = false,
                        )

                        else -> Incoming.AvatarSitResponse(
                            targetId = id,
                            autoPilot = false,
                            sitPosition = Vec3(0f, 0f, 0.7f),
                            sitRotation = Quat.IDENTITY,
                            cameraEyeOffset = eyeOffsetB,
                            cameraAtOffset = atOffsetB,
                            forceMouselook = true,
                        )
                    }
                }

                // Sit on seat A (linkset 1) and confirm parenting.
                assertTrue(session.sitOn(seatAId))
                val _ = session.scene.awaitSceneValue(what = "parented to seat A") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 1L }
                }
                session.followOwnAvatar()
                val camA = session.sitCamera.awaitStateValue(what = "seat A camera active") { it }
                assertEquals(seatAId, camA.targetId)
                assertEquals(eyeOffsetA, camA.cameraEyeOffset)
                assertFalse(camA.forceMouselook)

                // Switch directly to seat B (linkset 2) while simulator reparenting is delayed.
                grid.deferAgentSitParenting = true
                assertTrue(session.sitOn(seatBId))
                grid.awaitCondition(what = "second AgentSit sent for seat B") { it.agentSitCount.get() == 2 }

                // Still parented to seat A during the grace window: seat A camera must remain active.
                val _ = nowMs.addAndGet(1_000L)
                session.followOwnAvatar()
                val duringGrace1 = session.sitCamera.value
                assertNotNull("Seat A camera must remain active while reparenting is delayed", duringGrace1)
                assertEquals(seatAId, duringGrace1!!.targetId)
                assertEquals(eyeOffsetA, duringGrace1.cameraEyeOffset)
                assertFalse(duringGrace1.forceMouselook)

                val _ = nowMs.addAndGet(1_500L)
                session.followOwnAvatar()
                val duringGrace2 = session.sitCamera.value
                assertEquals(seatAId, duringGrace2?.targetId)
                assertFalse(duringGrace2?.forceMouselook == true)

                // Reparenting to seat B arrives before grace expiry: staged camera commits.
                grid.sendAvatarParentUpdate(2L)
                val _ = session.scene.awaitSceneValue(what = "reparented to seat B") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 2L }
                }
                session.followOwnAvatar()

                val camB = session.sitCamera.value
                assertNotNull("Seat B camera must commit once reparented", camB)
                assertEquals(seatBId, camB!!.targetId)
                assertEquals(eyeOffsetB, camB.cameraEyeOffset)
                assertEquals(atOffsetB, camB.cameraAtOffset)
                assertTrue(camB.forceMouselook)
                assertTrue(session.isSeated.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun directSeatSwitchTimeoutDiscardsStagedCameraAndPreservesOriginalSeat() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val nowMs = java.util.concurrent.atomic.AtomicLong(1_000L)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Seat Switch Timeout", "pw", deviceId = "seat-switch-timeout"),
                )
                val session = ViewerSession(
                    http,
                    scope,
                    monotonicClock = { nowMs.get() },
                    endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                    sitTransitionGraceMs = 3_000L,
                )
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.scene.awaitObject(1L)
                val _ = session.scene.awaitObject(2L)

                val seatAId = UUID(0x1234, 1L)
                val seatBId = UUID(0x1234, 2L)
                val eyeOffsetA = Vec3(-2.5f, 0.0f, 1.2f)
                val atOffsetA = Vec3(0.0f, 0.2f, 0.7f)
                val eyeOffsetB = Vec3(-5.0f, 0.0f, 2.5f)
                val atOffsetB = Vec3(0.5f, 0.5f, 1.5f)

                grid.sitResponseProvider = { id, _ ->
                    if (id == seatAId) {
                        Incoming.AvatarSitResponse(
                            targetId = id,
                            autoPilot = false,
                            sitPosition = Vec3(0f, 0f, 0.5f),
                            sitRotation = Quat.IDENTITY,
                            cameraEyeOffset = eyeOffsetA,
                            cameraAtOffset = atOffsetA,
                            forceMouselook = false,
                        )
                    } else {
                        Incoming.AvatarSitResponse(
                            targetId = id,
                            autoPilot = false,
                            sitPosition = Vec3(0f, 0f, 0.8f),
                            sitRotation = Quat.IDENTITY,
                            cameraEyeOffset = eyeOffsetB,
                            cameraAtOffset = atOffsetB,
                            forceMouselook = true,
                        )
                    }
                }

                assertTrue(session.sitOn(seatAId))
                val _ = session.scene.awaitSceneValue(what = "parented to seat A") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 1L }
                }
                session.followOwnAvatar()
                assertEquals(seatAId, session.sitCamera.value?.targetId)

                // Attempt seat switch to seat B, but simulator never reparents.
                grid.deferAgentSitParenting = true
                assertTrue(session.sitOn(seatBId))
                grid.awaitCondition(what = "AgentSit sent for seat B") { it.agentSitCount.get() == 2 }

                // Just before 3000ms grace expiry: still on seat A.
                val _ = nowMs.addAndGet(2_999L)
                session.followOwnAvatar()
                assertEquals(seatAId, session.sitCamera.value?.targetId)
                assertFalse(session.sitCamera.value?.forceMouselook == true)

                // Expire the 3000ms grace window: staged seat B camera is discarded, seat A retained.
                val _ = nowMs.addAndGet(1L)
                session.followOwnAvatar()
                val preserved = session.sitCamera.value
                assertNotNull("Original seat A camera must be retained after switch timeout", preserved)
                assertEquals(seatAId, preserved!!.targetId)
                assertEquals(eyeOffsetA, preserved.cameraEyeOffset)
                assertEquals(atOffsetA, preserved.cameraAtOffset)
                assertFalse("Timed-out seat B must not lock user into forced mouselook", preserved.forceMouselook)
                assertTrue(session.isSeated.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun directSeatSwitchWithinSameLinksetCommitsCameraImmediately() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val nowMs = java.util.concurrent.atomic.AtomicLong(1_000L)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Same Linkset Switch", "pw", deviceId = "same-linkset-switch"),
                )
                val session = ViewerSession(
                    http,
                    scope,
                    monotonicClock = { nowMs.get() },
                    endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                    sitTransitionGraceMs = 3_000L,
                )
                session.connect(login)
                val _ = session.scene.awaitObject(40L)

                val rootId = UUID(0x1234, 9100L)
                val childSeatAId = UUID(0x1234, 9101L)
                val childSeatBId = UUID(0x1234, 9102L)
                session.scene.putForTest(
                    SimObject(
                        localId = 9100L,
                        fullId = rootId,
                        parentId = 0L,
                        pcode = PCode.PRIM,
                        position = Vec3(128f, 128f, 25f),
                        scale = Vec3(2f, 1f, 0.5f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = 9101L,
                        fullId = childSeatAId,
                        parentId = 9100L,
                        pcode = PCode.PRIM,
                        position = Vec3(-0.5f, 0f, 0.25f),
                        scale = Vec3(0.5f, 0.5f, 0.5f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = 9102L,
                        fullId = childSeatBId,
                        parentId = 9100L,
                        pcode = PCode.PRIM,
                        position = Vec3(0.5f, 0f, 0.25f),
                        scale = Vec3(0.5f, 0.5f, 0.5f),
                        rotation = Quat.IDENTITY,
                    ),
                )

                val eyeOffsetA = Vec3(-2.0f, 0f, 1.0f)
                val eyeOffsetB = Vec3(-3.5f, 0.5f, 1.5f)
                grid.deferAgentSitParenting = true
                grid.sitResponseProvider = { id, _ ->
                    if (id == childSeatAId) {
                        Incoming.AvatarSitResponse(
                            targetId = id,
                            autoPilot = false,
                            sitPosition = Vec3(0f, 0f, 0.5f),
                            sitRotation = Quat.IDENTITY,
                            cameraEyeOffset = eyeOffsetA,
                            cameraAtOffset = Vec3.ZERO,
                            forceMouselook = false,
                        )
                    } else {
                        Incoming.AvatarSitResponse(
                            targetId = id,
                            autoPilot = false,
                            sitPosition = Vec3(0f, 0f, 0.5f),
                            sitRotation = Quat.IDENTITY,
                            cameraEyeOffset = eyeOffsetB,
                            cameraAtOffset = Vec3(0.2f, 0f, 0.8f),
                            forceMouselook = true,
                        )
                    }
                }

                // Sit on child seat A and parent avatar to linkset root 9100L.
                assertTrue(session.sitOn(childSeatAId))
                grid.awaitCondition(what = "AgentSit sent for child seat A") { it.agentSitCount.get() == 1 }
                grid.sendAvatarParentUpdate(9100L)
                val _ = session.scene.awaitSceneValue(what = "parented to linkset root 9100") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 9100L }
                }
                session.followOwnAvatar()
                assertEquals(childSeatAId, session.sitCamera.value?.targetId)

                // Switch to child seat B in the same linkset: parentId stays 9100L, camera updates immediately.
                assertTrue(session.sitOn(childSeatBId))
                grid.awaitCondition(what = "AgentSit sent for child seat B") { it.agentSitCount.get() == 2 }
                val immediateCam = session.sitCamera.awaitStateValue(what = "same-linkset camera updated immediately") { cam ->
                    cam?.takeIf { it.targetId == childSeatBId }
                }
                assertEquals(eyeOffsetB, immediateCam.cameraEyeOffset)
                assertTrue(immediateCam.forceMouselook)

                // Advancing past grace window keeps the new camera intact.
                session.followOwnAvatar()
                val _ = nowMs.addAndGet(4_000L)
                session.followOwnAvatar()
                assertEquals(childSeatBId, session.sitCamera.value?.targetId)
                assertTrue(session.sitCamera.value?.forceMouselook == true)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun directSeatSwitchToUnresolvedTargetStagesUntilParentChanges() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val nowMs = java.util.concurrent.atomic.AtomicLong(1_000L)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Unresolved Target", "pw", deviceId = "unresolved-target"),
                )
                val session = ViewerSession(
                    http,
                    scope,
                    monotonicClock = { nowMs.get() },
                    endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                    sitTransitionGraceMs = 3_000L,
                )
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.scene.awaitObject(1L)

                val seatAId = UUID(0x1234, 1L)
                val unresolvedSeatId = UUID(0x1234, 9999L)
                val eyeOffsetA = Vec3(-2.0f, 0f, 1.0f)
                val eyeOffsetB = Vec3(-4.0f, 0f, 2.0f)

                grid.sitResponseProvider = { id, _ ->
                    if (id == seatAId) {
                        Incoming.AvatarSitResponse(
                            targetId = id,
                            autoPilot = false,
                            sitPosition = Vec3(0f, 0f, 0.5f),
                            sitRotation = Quat.IDENTITY,
                            cameraEyeOffset = eyeOffsetA,
                            cameraAtOffset = Vec3.ZERO,
                            forceMouselook = false,
                        )
                    } else {
                        Incoming.AvatarSitResponse(
                            targetId = id,
                            autoPilot = false,
                            sitPosition = Vec3(0f, 0f, 0.5f),
                            sitRotation = Quat.IDENTITY,
                            cameraEyeOffset = eyeOffsetB,
                            cameraAtOffset = Vec3.ZERO,
                            forceMouselook = true,
                        )
                    }
                }

                assertTrue(session.sitOn(seatAId))
                val _ = session.scene.awaitSceneValue(what = "parented to seat A") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 1L }
                }
                session.followOwnAvatar()
                assertEquals(seatAId, session.sitCamera.value?.targetId)

                // Switch to an unresolved target prim not present in SceneStore.
                grid.deferAgentSitParenting = true
                assertTrue(session.sitOn(unresolvedSeatId))
                grid.awaitCondition(what = "AgentSit sent for unresolved target") { it.agentSitCount.get() == 2 }

                val _ = nowMs.addAndGet(1_000L)
                session.followOwnAvatar()
                assertEquals(seatAId, session.sitCamera.value?.targetId)

                // Reparenting to any new non-zero parentId commits the staged camera.
                grid.sendAvatarParentUpdate(2L)
                val _ = session.scene.awaitSceneValue(what = "reparented to new parent 2") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 2L }
                }
                session.followOwnAvatar()
                assertEquals(unresolvedSeatId, session.sitCamera.value?.targetId)
                assertEquals(eyeOffsetB, session.sitCamera.value?.cameraEyeOffset)
                assertTrue(session.sitCamera.value?.forceMouselook == true)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun unparentedUpdateDuringPendingSeatSwitchClearsPendingStateAndSitCamera() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val nowMs = java.util.concurrent.atomic.AtomicLong(1_000L)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Unparent During Switch", "pw", deviceId = "unparent-during-switch"),
                )
                val session = ViewerSession(
                    http,
                    scope,
                    monotonicClock = { nowMs.get() },
                    endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                    sitTransitionGraceMs = 3_000L,
                )
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.scene.awaitObject(1L)
                val _ = session.scene.awaitObject(2L)

                val seatAId = UUID(0x1234, 1L)
                val seatBId = UUID(0x1234, 2L)
                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = false,
                        sitPosition = Vec3(0f, 0f, 0.5f),
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3(-2.0f, 0f, 1.0f),
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = id == seatBId,
                    )
                }

                assertTrue(session.sitOn(seatAId))
                val _ = session.scene.awaitSceneValue(what = "parented to seat A") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 1L }
                }
                session.followOwnAvatar()
                assertEquals(seatAId, session.sitCamera.value?.targetId)

                // Start seat switch to B, then receive an unparented update from the simulator.
                grid.deferAgentSitParenting = true
                assertTrue(session.sitOn(seatBId))
                grid.awaitCondition(what = "AgentSit sent for seat B") { it.agentSitCount.get() == 2 }
                assertEquals(seatAId, session.sitCamera.value?.targetId)

                grid.sendAvatarParentUpdate(0L)
                val _ = session.scene.awaitSceneValue(what = "avatar unparented") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 0L }
                }
                session.followOwnAvatar()
                assertNull("Unparented update during seat switch must clear sitCamera", session.sitCamera.value)
                assertFalse(session.isSeated.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun steadyStateSitCameraLinksetMismatchClearsStaleCamera() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Steady State Mismatch", "pw", deviceId = "steady-state-mismatch"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.scene.awaitObject(1L)
                val _ = session.scene.awaitObject(2L)

                val seatAId = UUID(0x1234, 1L)
                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = false,
                        sitPosition = Vec3(0f, 0f, 0.5f),
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3(-2.0f, 0f, 1.0f),
                        cameraAtOffset = Vec3(0f, 0f, 0.5f),
                        forceMouselook = true,
                    )
                }

                assertTrue(session.sitOn(seatAId))
                val _ = session.scene.awaitSceneValue(what = "parented to seat A") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 1L }
                }
                session.followOwnAvatar()
                assertEquals(seatAId, session.sitCamera.value?.targetId)

                // Simulator silently reparents avatar to linkset 2 while no sit transition is pending.
                grid.sendAvatarParentUpdate(2L)
                val _ = session.scene.awaitSceneValue(what = "parented to linkset 2") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 2L }
                }
                session.followOwnAvatar()

                assertNull("Steady-state linkset mismatch must clear stale sitCamera", session.sitCamera.value)
                assertTrue(session.isSeated.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun concurrentSetMovementCancellationAgainstWalkToSitResponseLeavesConsistentState() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val executor = java.util.concurrent.Executors.newFixedThreadPool(2)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Sit Race Cancel", "pw", deviceId = "sit-race-cancel"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.scene.awaitObject(1L)
                val _ = session.agentPosition.awaitStateValue(what = "agent position initialized") { it }

                val benchId = UUID(0x1234, 1L)
                val localOffset = Vec3(0.25f, -0.5f, 0.55f)
                // Suppress automatic UDP replies so each round deterministically races onAvatarSitResponse against setMovement.
                grid.sitResponseProvider = { _, _ -> null }
                val walkResponse = Incoming.AvatarSitResponse(
                    targetId = benchId,
                    autoPilot = true,
                    sitPosition = localOffset,
                    sitRotation = Quat.IDENTITY,
                    cameraEyeOffset = Vec3.ZERO,
                    cameraAtOffset = Vec3.ZERO,
                    forceMouselook = false,
                )

                repeat(30) {
                    assertTrue(session.sitOn(benchId))
                    val barrier = java.util.concurrent.CyclicBarrier(2)
                    val responseFuture = executor.submit {
                        val _ = barrier.await(5, java.util.concurrent.TimeUnit.SECONDS)
                        session.onAvatarSitResponseForTest(walkResponse)
                    }
                    val moveFuture = executor.submit {
                        val _ = barrier.await(5, java.util.concurrent.TimeUnit.SECONDS)
                        session.setMovement(forward = 1, strafe = 0)
                        session.setMovement(forward = 0, strafe = 0)
                    }
                    val _ = responseFuture.get(10, java.util.concurrent.TimeUnit.SECONDS)
                    val _ = moveFuture.get(10, java.util.concurrent.TimeUnit.SECONDS)

                    // State must be mutually consistent: either both walk-to-sit AutoPilot and pendingSitRequest
                    // are active (if onAvatarSitResponse won) or both are cleared (if setMovement won).
                    val walking = session.autoPilot.value is AutoPilotState.WalkingTo
                    val hasPending = session.hasPendingSitRequestForTest()
                    assertEquals(
                        "AutoPilot walking state and pendingSitRequest must stay synchronized under concurrent cancellation",
                        walking,
                        hasPending,
                    )

                    // Final directional cancel after the concurrent round must clear both AutoPilot and pendingSitRequest.
                    session.setMovement(forward = 1, strafe = 0)
                    session.setMovement(forward = 0, strafe = 0)
                    assertEquals(AutoPilotState.Idle, session.autoPilot.value)
                    assertFalse(session.hasPendingSitRequestForTest())

                    // A late AvatarSitResponse arriving after cancellation must be ignored without restarting AutoPilot.
                    session.onAvatarSitResponseForTest(walkResponse)
                    assertEquals(
                        "Late walk-to-sit response after setMovement cancellation must not restart AutoPilot",
                        AutoPilotState.Idle,
                        session.autoPilot.value,
                    )
                    assertFalse(
                        "Late walk-to-sit response after setMovement cancellation must not recreate pendingSitRequest",
                        session.hasPendingSitRequestForTest(),
                    )
                }

                assertEquals("Cancelled walk-to-sit races must not send AgentSit", 0, grid.agentSitCount.get())
                session.logout()
            } finally {
                val _ = executor.shutdownNow()
                scope.cancel()
            }
        }
    }

    @Test
    fun concurrentFollowOwnAvatarTimeoutDoesNotClearFreshSitOnRequest() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val monoClock = java.util.concurrent.atomic.AtomicLong(10_000L)
            val executor = java.util.concurrent.Executors.newFixedThreadPool(2)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Sit Race Timeout", "pw", deviceId = "sit-race-timeout"),
                )
                val session = createTestViewerSession(
                    http = http,
                    scope = scope,
                    monotonicClock = monoClock::get,
                    silenceTimeoutMs = 3_600_000L,
                    pingIntervalMs = 3_600_000L,
                    pingTimeoutMs = 3_600_000L,
                )
                session.connect(login)
                val _ = session.scene.awaitObject(40L)

                val benchId = UUID(0x1234, 1L)
                // Suppress AvatarSitResponse so sitOn() leaves pendingSitRequest active.
                grid.sitResponseProvider = { _, _ -> null }

                repeat(30) {
                    assertTrue(session.sitOn(benchId))
                    assertTrue(session.hasPendingSitRequestForTest())
                    // Advance monotonic clock past SIT_REQUEST_TIMEOUT_MS so the previous request is expired.
                    val _ = monoClock.addAndGet(15_000L)

                    val barrier = java.util.concurrent.CyclicBarrier(2)
                    val followFuture = executor.submit {
                        val _ = barrier.await(5, java.util.concurrent.TimeUnit.SECONDS)
                        session.followOwnAvatar()
                    }
                    val freshSitFuture = executor.submit {
                        val _ = barrier.await(5, java.util.concurrent.TimeUnit.SECONDS)
                        assertTrue(session.sitOn(benchId))
                    }
                    val _ = followFuture.get(10, java.util.concurrent.TimeUnit.SECONDS)
                    val _ = freshSitFuture.get(10, java.util.concurrent.TimeUnit.SECONDS)

                    // Regardless of which thread acquired sitStateLock first, the fresh sitOn() request
                    // must remain intact and never be wiped by a stale timeout check.
                    assertTrue(
                        "Stale followOwnAvatar timeout must not clear a fresh sitOn request",
                        session.hasPendingSitRequestForTest(),
                    )
                }

                session.logout()
            } finally {
                val _ = executor.shutdownNow()
                scope.cancel()
            }
        }
    }

    @Test
    fun sitOnRejectsAvatarAndWornAttachmentsWithoutSendingPacketOrRlvaNotice() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Sit Guard", "pw", deviceId = "sit-guard"),
                )
                val session = createTestViewerSession(
                    http = http,
                    scope = scope,
                    silenceTimeoutMs = 3_600_000L,
                    pingIntervalMs = 3_600_000L,
                    pingTimeoutMs = 3_600_000L,
                )
                session.connect(login)
                val ownAvatar = session.scene.awaitObject(40L)
                val ownAvatarId = requireNotNull(ownAvatar.fullId)

                val attachRootId = UUID(0x7001, 1L)
                val attachChildId = UUID(0x7001, 2L)
                val orphanAttachId = UUID(0x7001, 3L)
                session.scene.putForTest(
                    SimObject(
                        localId = 7001L,
                        fullId = attachRootId,
                        parentId = ownAvatar.localId,
                        attachmentPoint = 2,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = 7002L,
                        fullId = attachChildId,
                        parentId = 7001L,
                        attachmentPoint = 0,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = 7003L,
                        fullId = orphanAttachId,
                        parentId = 999_999L,
                        attachmentPoint = 6,
                    ),
                )

                // Enable RLVa @sit=n as well to verify we reject invalid targets before emitting RLVa notices.
                session.setRlvaEnabled(true)
                val _ = session.rlva.processCommand(UUID.randomUUID(), "TestRelay", "@sit=n")
                val emittedNotices = java.util.concurrent.CopyOnWriteArrayList<ViewerNotice>()
                val collectJob = scope.launch {
                    session.notices.collect { emittedNotices.add(it) }
                }
                try {
                    assertFalse("sitOn must reject avatar UUID", session.sitOn(ownAvatarId))
                    assertFalse("sitOn must reject worn attachment root UUID", session.sitOn(attachRootId))
                    assertFalse("sitOn must reject worn attachment child UUID", session.sitOn(attachChildId))
                    assertFalse("sitOn must reject avatar-missing worn attachment UUID", session.sitOn(orphanAttachId))
                    assertEquals("No AgentRequestSit packets should be sent", 0, grid.sitRequestsReceived.size)
                    assertTrue(
                        "Rejecting avatars or attachments must not emit misleading RLVa notices",
                        emittedNotices.isEmpty(),
                    )
                } finally {
                    collectJob.cancel()
                }

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun seatedWalkToSitArrivalWaitsForUnparentAndStandUpLatchBeforeReRequesting() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Sit Wait Latch", "pw", deviceId = "sit-wait-latch"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.agentPosition.awaitStateValue(what = "agent position initialized") { it }

                val benchId = UUID(0x1234, 1L)
                val distantId = UUID(0x1234, 2L)
                assertTrue(session.sitOn(benchId))
                grid.awaitCondition(what = "AgentSit sent for seat 1") { it.agentSitCount.get() == 1 }
                val _ = session.scene.awaitSceneValue(what = "avatar parented to seat 1") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 1L }
                }

                val distantObj = session.scene.awaitObject(2L)
                val (distantWorldPos, distantWorldRot) = session.scene.worldTransform(distantObj)!!
                val localOffset = Vec3(0.2f, -0.1f, 0.55f)
                val expectedWorldTarget = distantWorldPos + distantWorldRot.rotate(localOffset)

                // Drop the first 2 STAND_UP packets so standUpLatchActive stays true while we arrive.
                grid.dropInitialStandUpPackets = 2
                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = grid.sitRequestsReceived.count { it.first == distantId } == 1,
                        sitPosition = localOffset,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }

                assertTrue(session.sitOn(distantId))
                val _ = session.autoPilot.awaitStateValue(what = "walk-to-sit autopilot started") {
                    it as? AutoPilotState.WalkingTo
                }

                // Move within arrival distance while STAND_UP is still in flight; stepAutoPilot must wait.
                moveOwnAvatarForTest(session, expectedWorldTarget)
                session.stepAutoPilot()
                if (session.standUpLatchActive.value) {
                    assertEquals(
                        "Must not re-request sit while stand-up latch is still active",
                        1,
                        grid.sitRequestsReceived.count { it.first == distantId },
                    )
                }

                // Once retransmitted STAND_UP unparents the avatar and clears the latch, re-request completes sit on seat 2.
                grid.awaitCondition(what = "retransmitted STAND_UP unparents avatar") { it.standUpCount.get() >= 1 }
                val _ = session.standUpLatchActive.awaitState(what = "stand-up latch cleared") { !it }
                moveOwnAvatarForTest(session, expectedWorldTarget)
                session.stepAutoPilot()
                grid.awaitCondition(what = "second AgentRequestSit sent after stand-up latch clears") {
                    it.sitRequestsReceived.count { req -> req.first == distantId } == 2
                }
                grid.awaitCondition(what = "second AgentSit sent for destination seat") { it.agentSitCount.get() == 2 }
                val seatedMe = session.scene.awaitSceneValue(what = "avatar parented to seat 2") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 2L }
                }
                assertEquals(2L, seatedMe.parentId)
                assertEquals(AutoPilotState.Idle, session.autoPilot.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun standingWalkToSitDoesNotSendSecondAgentRequestSitOnArrival() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Stand Walk Single", "pw", deviceId = "stand-walk-single"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.agentPosition.awaitStateValue(what = "agent position initialized") { it }

                val distantId = UUID(0x1234, 2L)
                val distantObj = session.scene.awaitObject(2L)
                val (distantWorldPos, distantWorldRot) = session.scene.worldTransform(distantObj)!!
                val localOffset = Vec3(0f, 0f, 0.55f)
                val expectedWorldTarget = distantWorldPos + distantWorldRot.rotate(localOffset)

                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = true,
                        sitPosition = localOffset,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }

                assertTrue(session.sitOn(distantId))
                val _ = session.autoPilot.awaitStateValue(what = "walk-to-sit autopilot active") {
                    it as? AutoPilotState.WalkingTo
                }

                moveOwnAvatarForTest(session, expectedWorldTarget)
                session.stepAutoPilot()
                grid.awaitCondition(what = "AgentSit sent on standing walk-to-sit arrival") { it.agentSitCount.get() == 1 }
                val seatedMe = session.scene.awaitSceneValue(what = "avatar parented to seat 2") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 2L }
                }
                assertEquals(2L, seatedMe.parentId)
                assertEquals(
                    "Standing walk-to-sit must not send an extra AgentRequestSit round trip",
                    1,
                    grid.sitRequestsReceived.count { it.first == distantId },
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun walkToSitReRequestLoopIsCappedAndEmitsUnableToSitNotice() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Sit Loop Cap", "pw", deviceId = "sit-loop-cap"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                val notices = session.notices.recordIn(scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.agentPosition.awaitStateValue(what = "agent position initialized") { it }

                val benchId = UUID(0x1234, 1L)
                val distantId = UUID(0x1234, 2L)
                assertTrue(session.sitOn(benchId))
                grid.awaitCondition(what = "AgentSit sent for seat 1") { it.agentSitCount.get() == 1 }
                val _ = session.scene.awaitSceneValue(what = "avatar parented to seat 1") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 1L }
                }

                val distantObj = session.scene.awaitObject(2L)
                val (distantWorldPos, distantWorldRot) = session.scene.worldTransform(distantObj)!!
                val localOffset = Vec3(0f, 0f, 0.55f)
                val expectedWorldTarget = distantWorldPos + distantWorldRot.rotate(localOffset)

                // Always respond with autoPilot = true and re-seat the avatar on seat 1 before each re-request response
                // to simulate an adversarial loop where standing up is repeatedly required.
                grid.sitResponseProvider = { id, _ ->
                    if (grid.sitRequestsReceived.count { it.first == distantId } > 1) {
                        grid.seatedOnLocalId = 1L
                        val me = checkNotNull(session.scene.get(40L))
                        session.scene.putForTest(me.copy(parentId = 1L))
                    }
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = true,
                        sitPosition = localOffset,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }

                assertTrue(session.sitOn(distantId))
                repeat(MAX_SIT_AUTOPILOT_RE_REQUESTS) { attempt ->
                    val expectedCount = attempt + 1
                    grid.awaitCondition(what = "AgentRequestSit #$expectedCount sent") {
                        it.sitRequestsReceived.count { req -> req.first == distantId } == expectedCount
                    }
                    val _ = session.autoPilot.awaitStateValue(what = "walk-to-sit active for attempt $expectedCount") {
                        it as? AutoPilotState.WalkingTo
                    }
                    val _ = session.scene.awaitSceneValue(what = "unparented for attempt $expectedCount") { scene ->
                        scene.get(40L)?.takeIf { it.parentId == 0L }
                    }
                    val _ = session.standUpLatchActive.awaitState(what = "stand-up latch cleared for attempt $expectedCount") { !it }
                    moveOwnAvatarForTest(session, expectedWorldTarget)
                    session.stepAutoPilot()
                }

                val notice = notices.awaitStateValue(what = "re-request cap emits unable-to-sit notice") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.typedReason == SessionNoticeReason.UnableToSitOnObject
                    }
                }
                assertEquals(SessionNoticeReason.UnableToSitOnObject, notice.typedReason)
                assertEquals(
                    "Re-request loop must be capped at MAX_SIT_AUTOPILOT_RE_REQUESTS retries",
                    MAX_SIT_AUTOPILOT_RE_REQUESTS + 1,
                    grid.sitRequestsReceived.count { it.first == distantId },
                )
                assertEquals(AutoPilotState.Idle, session.autoPilot.value)
                assertFalse(session.hasPendingSitRequestForTest())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun mockGridIgnoresAgentSitWhenPendingSitTargetIsNull() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "MockGrid Null Sit", "pw", deviceId = "mockgrid-null-sit"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)

                // Sit on seat 1, then stand up so MockGrid clears pendingSitTargetId to null.
                val benchId = UUID(0x1234, 1L)
                assertTrue(session.sitOn(benchId))
                grid.awaitCondition(what = "initial AgentSit sent") { it.agentSitCount.get() == 1 }
                val _ = session.scene.awaitSceneValue(what = "parented to seat 1") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 1L }
                }
                assertTrue(session.standUp())
                val _ = session.scene.awaitSceneValue(what = "unparented after standUp") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 0L }
                }
                assertNull(grid.pendingSitTargetId)

                // Simulate an unsolicited AgentSit while MockGrid.pendingSitTargetId == null.
                // MockGrid must ignore AgentSit and not reparent the avatar back to localId 1.
                session.confirmSit(
                    Incoming.AvatarSitResponse(
                        targetId = UUID(0x1234, 2L),
                        autoPilot = false,
                        sitPosition = Vec3(0f, 0f, 0.55f),
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    ),
                )
                grid.awaitCondition(what = "stale AgentSit received by MockGrid") { it.agentSitCount.get() == 2 }
                assertEquals("MockGrid must not reparent when pendingSitTargetId is null", 0L, session.scene.get(40L)?.parentId)
                assertFalse(session.isSeated.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun midApproachRlvaSitRestrictionCancelsWalkToSitImmediately() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mid Approach SitN", "pw", deviceId = "mid-sit-n"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                val notices = session.notices.recordIn(scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.agentPosition.awaitState(what = "agent position initialized") { it != null }
                val distantId = UUID(0x1234, 2L)
                val distantObj = session.scene.awaitObject(2L)
                val distantPos = session.scene.worldTransform(distantObj)!!.first
                val farStartPos = Vec3(distantPos.x - 15f, distantPos.y, distantPos.z)
                moveOwnAvatarForTest(session, farStartPos)

                grid.sitResponseProvider = { targetId, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = targetId,
                        autoPilot = true,
                        sitPosition = Vec3.ZERO,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }

                session.setRlvaEnabled(true)
                assertTrue(session.sitOn(distantId))
                val _ = session.autoPilot.awaitStateValue(what = "walk-to-sit autopilot active") {
                    it as? AutoPilotState.WalkingTo
                }
                assertTrue(session.hasPendingSitRequestForTest())

                val collarId = UUID.randomUUID()
                grid.sendOwnerSay(collarId, "Collar", "@sit=n")

                val _ = session.autoPilot.awaitState(what = "autopilot stopped on @sit=n") { it is AutoPilotState.Idle }
                val notice = notices.awaitStateValue(what = "RlvaSittingRestricted notice emitted") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.typedReason == SessionNoticeReason.RlvaSittingRestricted
                    }
                }
                assertEquals(SessionNoticeReason.RlvaSittingRestricted, notice.typedReason)
                assertFalse("pendingSitRequest must be cleared on mid-approach @sit=n", session.hasPendingSitRequestForTest())
                assertEquals("AgentSit must not be sent after mid-approach @sit=n", 0, grid.agentSitCount.get())
                assertFalse(session.isSeated.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun midApproachRlvaSittpRestrictionCancelsWalkToSitImmediately() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mid Approach SitTp", "pw", deviceId = "mid-sittp"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                val notices = session.notices.recordIn(scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.agentPosition.awaitState(what = "agent position initialized") { it != null }
                val distantId = UUID(0x1234, 2L)
                val distantObj = session.scene.awaitObject(2L)
                val distantPos = session.scene.worldTransform(distantObj)!!.first
                val farStartPos = Vec3(distantPos.x - 15f, distantPos.y, distantPos.z)
                moveOwnAvatarForTest(session, farStartPos)

                grid.sitResponseProvider = { targetId, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = targetId,
                        autoPilot = true,
                        sitPosition = Vec3.ZERO,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }

                session.setRlvaEnabled(true)
                assertTrue(session.sitOn(distantId))
                val _ = session.autoPilot.awaitStateValue(what = "walk-to-sit autopilot active") {
                    it as? AutoPilotState.WalkingTo
                }
                assertTrue(session.hasPendingSitRequestForTest())

                val collarId = UUID.randomUUID()
                grid.sendOwnerSay(collarId, "Collar", "@sittp:2.0=n")

                val _ = session.autoPilot.awaitState(what = "autopilot stopped on @sittp") { it is AutoPilotState.Idle }
                val notice = notices.awaitStateValue(what = "RlvaSitDistanceExceeded notice emitted") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.typedReason is SessionNoticeReason.RlvaSitDistanceExceeded
                    }
                }
                assertEquals(SessionNoticeReason.RlvaSitDistanceExceeded(2.0f), notice.typedReason)
                assertFalse("pendingSitRequest must be cleared on mid-approach @sittp", session.hasPendingSitRequestForTest())
                assertEquals("AgentSit must not be sent after mid-approach @sittp", 0, grid.agentSitCount.get())
                assertFalse(session.isSeated.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun sitResponseBlocksNonForcedDirectAndAutoPilotSitWhenRlvaRestrictedBeforeResponse() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Pre Response RLVa", "pw", deviceId = "pre-resp-rlva"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                val notices = session.notices.recordIn(scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.agentPosition.awaitState(what = "agent position initialized") { it != null }
                val distantId = UUID(0x1234, 2L)
                val _ = session.scene.awaitObject(2L)

                // Suppress automatic responses so we can apply @sit=n before delivering AvatarSitResponse.
                grid.sitResponseProvider = { _, _ -> null }
                session.setRlvaEnabled(true)
                assertTrue(session.sitOn(distantId))
                assertTrue(session.hasPendingSitRequestForTest())

                val collarId = UUID.randomUUID()
                val _ = session.rlva.processCommand(collarId, "Collar", "@sit=n")
                assertFalse(session.rlva.canSit())

                // 1. AutoPilot sit response must not start AutoPilot or send AgentSit.
                session.onAvatarSitResponseForTest(
                    Incoming.AvatarSitResponse(
                        targetId = distantId,
                        autoPilot = true,
                        sitPosition = Vec3.ZERO,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    ),
                )
                val apNotice = notices.awaitStateValue(what = "AutoPilot response emits RlvaSittingRestricted") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.typedReason == SessionNoticeReason.RlvaSittingRestricted
                    }
                }
                assertEquals(SessionNoticeReason.RlvaSittingRestricted, apNotice.typedReason)
                assertEquals(AutoPilotState.Idle, session.autoPilot.value)
                assertFalse(session.hasPendingSitRequestForTest())
                assertEquals(0, grid.agentSitCount.get())

                // 2. Direct sit response (autoPilot = false) with an active pending request must not call confirmSit or send AgentSit.
                val _ = session.rlva.processCommand(collarId, "Collar", "@sit=y")
                assertTrue(session.sitOn(distantId))
                assertTrue(session.hasPendingSitRequestForTest())
                val _ = session.rlva.processCommand(collarId, "Collar", "@sit=n")
                assertFalse(session.rlva.canSit())

                session.onAvatarSitResponseForTest(
                    Incoming.AvatarSitResponse(
                        targetId = distantId,
                        autoPilot = false,
                        sitPosition = Vec3.ZERO,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    ),
                )
                val directNotices = notices.awaitStateValue(what = "Direct response emits second RlvaSittingRestricted") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().filter {
                        it.typedReason == SessionNoticeReason.RlvaSittingRestricted
                    }.takeIf { it.size >= 2 }
                }
                assertEquals(2, directNotices.size)
                delay(100)
                assertEquals("Direct sit response must not send AgentSit when @sit=n is active", 0, grid.agentSitCount.get())
                assertFalse(session.isSeated.value)
                assertFalse(session.hasPendingSitRequestForTest())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun autoPilotArrivalReRequestGatesNonForcedSitWhenRlvaRestrictedBeforeArrival() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Arrival ReRequest Gate", "pw", deviceId = "arrival-rereq-gate"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                val notices = session.notices.recordIn(scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.agentPosition.awaitState(what = "agent position initialized") { it != null }

                val benchId = UUID(0x1234, 1L)
                val distantId = UUID(0x1234, 2L)
                val distantObj = session.scene.awaitObject(2L)
                val distantPos = session.scene.worldTransform(distantObj)!!.first

                // Sit on bench 1 first so walking to distant seat 2 sets requiresFreshSitRequest = true.
                assertTrue(session.sitOn(benchId))
                grid.awaitCondition(what = "seated on bench 1") { it.agentSitCount.get() == 1 }
                val _ = session.isSeated.awaitState(what = "avatar seated on bench 1") { it }
                val _ = session.scene.awaitSceneValue(what = "avatar parented to bench 1") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 1L }
                }

                grid.sitResponseProvider = { targetId, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = targetId,
                        autoPilot = true,
                        sitPosition = Vec3.ZERO,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }

                session.setRlvaEnabled(true)
                assertTrue(session.sitOn(distantId))
                val _ = session.autoPilot.awaitStateValue(what = "walk-to-sit active after standing") {
                    it as? AutoPilotState.WalkingTo
                }
                val _ = session.scene.awaitSceneValue(what = "avatar unparented during walk") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 0L }
                }
                val _ = session.standUpLatchActive.awaitState(what = "stand-up latch cleared") { !it }
                val sitRequestsBeforeArrival = grid.sitRequestsReceived.count { it.first == distantId }
                assertEquals(1, sitRequestsBeforeArrival)

                // Activate @sit=n directly in RLVa engine (bypassing OwnerSay) right before arrival step.
                val collarId = UUID.randomUUID()
                val _ = session.rlva.processCommand(collarId, "Collar", "@sit=n")
                moveOwnAvatarForTest(session, distantPos)
                session.stepAutoPilot()

                val notice = notices.awaitStateValue(what = "arrival emits RlvaSittingRestricted") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.typedReason == SessionNoticeReason.RlvaSittingRestricted
                    }
                }
                assertEquals(SessionNoticeReason.RlvaSittingRestricted, notice.typedReason)
                assertEquals(AutoPilotState.Idle, session.autoPilot.value)
                assertFalse(session.hasPendingSitRequestForTest())
                delay(100)
                assertEquals(
                    "Arrival re-request must not send fresh AgentRequestSit when @sit=n is active",
                    sitRequestsBeforeArrival,
                    grid.sitRequestsReceived.count { it.first == distantId },
                )
                assertEquals("Arrival must not send AgentSit when @sit=n is active", 1, grid.agentSitCount.get())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun sitResponseEmitsUnableToSitNoticeWhenStartAutoPilotFails() = runBlocking {
        val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        val scope = liveIoTestScope()
        try {
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val notices = session.notices.recordIn(scope)
            val distantId = UUID(0x1234, 2L)
            session.scene.putForTest(
                SimObject(
                    localId = 2L,
                    fullId = distantId,
                    pcode = PCode.PRIM,
                    position = Vec3(140f, 128f, 25f),
                ),
            )
            // Establish an active pendingSitRequest while session is DISCONNECTED so resolveSitTargetWorldPosition succeeds while startAutoPilotTo returns false.
            session.pendingSitRequest = PendingSitRequest(
                targetId = distantId,
                offset = Vec3.ZERO,
                requestedAtMs = 0L,
                deadlineMs = Long.MAX_VALUE,
            )
            session.onAvatarSitResponseForTest(
                Incoming.AvatarSitResponse(
                    targetId = distantId,
                    autoPilot = true,
                    sitPosition = Vec3.ZERO,
                    sitRotation = Quat.IDENTITY,
                    cameraEyeOffset = Vec3.ZERO,
                    cameraAtOffset = Vec3.ZERO,
                    forceMouselook = false,
                ),
            )
            val notice = notices.awaitStateValue(what = "failed startAutoPilotTo emits UnableToSitOnObject") { list ->
                list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                    it.typedReason == SessionNoticeReason.UnableToSitOnObject
                }
            }
            assertEquals(SessionNoticeReason.UnableToSitOnObject, notice.typedReason)
            assertFalse(session.hasPendingSitRequestForTest())
            assertEquals(AutoPilotState.Idle, session.autoPilot.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun rlvaForcedWalkToSitBypassesSitSittpAndUnsitRestrictions() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Forced Walk Bypass", "pw", deviceId = "forced-walk-bypass"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.agentPosition.awaitState(what = "agent position initialized") { it != null }

                val distantId = UUID(0x1234, 2L)
                val distantObj = session.scene.awaitObject(2L)
                val distantPos = session.scene.worldTransform(distantObj)!!.first
                val farStartPos = Vec3(distantPos.x - 15f, distantPos.y, distantPos.z)
                moveOwnAvatarForTest(session, farStartPos)

                grid.sitResponseProvider = { targetId, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = targetId,
                        autoPilot = true,
                        sitPosition = Vec3.ZERO,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }

                session.setRlvaEnabled(true)
                val collarId = UUID.randomUUID()
                grid.sendOwnerSay(collarId, "Collar", "@sit=n,sittp:1.0=n,unsit=n")
                val _ = session.rlvaRestrictions.awaitState(what = "all sit restrictions active") {
                    !session.rlva.canSit() && session.rlva.maxSitDistanceMeters() == 1.0f && !session.rlva.canUnsit()
                }

                // Issue forced sit; walk-to-sit must start despite @sit=n, @sittp, and @unsit=n.
                grid.sendOwnerSay(collarId, "Collar", "@sit:$distantId=force")
                val _ = session.autoPilot.awaitStateValue(what = "forced walk-to-sit autopilot active") {
                    it as? AutoPilotState.WalkingTo
                }

                // Re-applying restrictions mid-approach via OwnerSay must not cancel the forced sit.
                grid.sendOwnerSay(collarId, "Collar", "@sit=n,sittp:0.5=n")
                val _ = session.rlvaRestrictions.awaitState(what = "tightened sittp active") {
                    session.rlva.maxSitDistanceMeters() == 0.5f
                }
                assertTrue("Forced walk-to-sit must stay active", session.autoPilot.value is AutoPilotState.WalkingTo)
                assertTrue("Forced pendingSitRequest must stay active", session.hasPendingSitRequestForTest())

                // Arrive at target and confirm AgentSit is sent.
                moveOwnAvatarForTest(session, distantPos)
                session.stepAutoPilot()
                grid.awaitCondition(what = "AgentSit sent on forced walk-to-sit arrival") { it.agentSitCount.get() == 1 }
                val _ = session.isSeated.awaitState(what = "avatar seated on forced walk-to-sit target") { it }
                assertEquals(AutoPilotState.Idle, session.autoPilot.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun delayedSitResponsesAfterCancellationPathsAreIgnoredWithoutAgentSitAutoPilotOrError() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val monoClock = java.util.concurrent.atomic.AtomicLong(10_000L)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Sit Cancel Paths", "pw", deviceId = "sit-cancel-paths"),
                )
                val session = createTestViewerSession(
                    http = http,
                    scope = scope,
                    monotonicClock = monoClock::get,
                    silenceTimeoutMs = 3_600_000L,
                )
                val errorNotices = java.util.concurrent.CopyOnWriteArrayList<ViewerNotice.Error>()
                val noticeJob = scope.launch {
                    session.notices.collect { notice ->
                        if (notice is ViewerNotice.Error) {
                            errorNotices += notice
                        }
                    }
                }
                try {
                    session.connect(login)
                    val _ = session.scene.awaitObject(40L)
                    val _ = session.scene.awaitObject(1L)
                    val _ = session.agentPosition.awaitStateValue(what = "agent position initialized") { it }

                    val benchId = UUID(0x1234, 1L)
                    val missingTargetId = UUID(0x9999, 1L)
                    // Suppress automatic UDP replies so we control when delayed AvatarSitResponse packets arrive.
                    grid.sitResponseProvider = { _, _ -> null }

                    val immediateResp = Incoming.AvatarSitResponse(
                        targetId = benchId,
                        autoPilot = false,
                        sitPosition = Vec3(0f, 0f, 0.55f),
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                    val walkResp = immediateResp.copy(autoPilot = true)
                    val missingWalkResp = walkResp.copy(targetId = missingTargetId)
                    val nullResp = immediateResp.copy(targetId = Messages.NULL_UUID)

                    fun assertDelayedResponsesIgnored(label: String, expectedAgentSitCount: Int) {
                        val noticesBefore = errorNotices.size
                        assertFalse("$label: pendingSitRequest must be cleared", session.hasPendingSitRequestForTest())
                        session.onAvatarSitResponseForTest(immediateResp)
                        session.onAvatarSitResponseForTest(walkResp)
                        session.onAvatarSitResponseForTest(missingWalkResp)
                        session.onAvatarSitResponseForTest(nullResp)
                        assertEquals("$label: delayed response must not send AgentSit", expectedAgentSitCount, grid.agentSitCount.get())
                        assertEquals("$label: delayed response must not start AutoPilot", AutoPilotState.Idle, session.autoPilot.value)
                        assertFalse("$label: delayed response must not recreate pendingSitRequest", session.hasPendingSitRequestForTest())
                        assertEquals(
                            "$label: delayed response must not emit error notices (got $errorNotices)",
                            noticesBefore,
                            errorNotices.size,
                        )
                    }

                    // 1. Movement cancellation (setMovement)
                    assertTrue(session.sitOn(benchId))
                    session.setMovement(forward = 1, strafe = 0)
                    session.setMovement(forward = 0, strafe = 0)
                    assertDelayedResponsesIgnored("setMovement", expectedAgentSitCount = 0)

                    // 2. Stand-up cancellation (standUpInternal)
                    assertTrue(session.sitOn(benchId))
                    assertTrue(session.standUp())
                    assertDelayedResponsesIgnored("standUp", expectedAgentSitCount = 0)

                    // 3. Ground-sit cancellation (beginGroundSitLatch)
                    assertTrue(session.sitOn(benchId))
                    assertTrue(session.sitOnGround())
                    assertDelayedResponsesIgnored("sitOnGround", expectedAgentSitCount = 0)
                    assertTrue(session.standUp())

                    // 4. Teleport cancellation (sendTeleportRequest)
                    assertTrue(session.sitOn(benchId))
                    assertTrue(session.teleportLocal(130f, 130f, 25f))
                    assertDelayedResponsesIgnored("teleportLocal", expectedAgentSitCount = 0)

                    // 5. Timeout expiry via followOwnAvatar
                    assertTrue(session.sitOn(benchId))
                    monoClock.addAndGet(SIT_REQUEST_TIMEOUT_MS + 1L)
                    session.followOwnAvatar()
                    assertDelayedResponsesIgnored("followOwnAvatar timeout", expectedAgentSitCount = 0)

                    // 6. Deadline expiry even before followOwnAvatar runs
                    assertTrue(session.sitOn(benchId))
                    monoClock.addAndGet(SIT_REQUEST_TIMEOUT_MS + 1L)
                    assertTrue(session.hasPendingSitRequestForTest())
                    session.onAvatarSitResponseForTest(immediateResp)
                    assertFalse("expired request must be cleared on late response", session.hasPendingSitRequestForTest())
                    assertEquals(0, grid.agentSitCount.get())
                    assertEquals(AutoPilotState.Idle, session.autoPilot.value)
                    assertTrue("expired response must not emit error notices (got $errorNotices)", errorNotices.isEmpty())

                    // 7. Expired request also ignores NULL_UUID without emitting UnableToSitOnObject
                    assertTrue(session.sitOn(benchId))
                    monoClock.addAndGet(SIT_REQUEST_TIMEOUT_MS + 1L)
                    session.onAvatarSitResponseForTest(nullResp)
                    assertFalse(session.hasPendingSitRequestForTest())
                    assertTrue("expired NULL_UUID must not emit UnableToSitOnObject (got $errorNotices)", errorNotices.isEmpty())

                    session.logout()
                } finally {
                    noticeJob.cancel()
                }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun delayedSitResponseForSupersededSeatIsIgnoredAndLeavesNewSeatPending() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Seat Switch", "pw", deviceId = "seat-switch"),
                )
                val session = createTestViewerSession(http, scope)
                val notices = mutableListOf<ViewerNotice>()
                val noticeJob = scope.launch { session.notices.collect { notices += it } }
                try {
                    session.connect(login)
                    val _ = session.scene.awaitObject(40L)
                    val _ = session.scene.awaitObject(1L)
                    val _ = session.agentPosition.awaitStateValue(what = "agent position initialized") { it }

                    val seatAId = UUID(0x1234, 1L)
                    val seatBId = UUID(0x1234, 2L)
                    session.scene.putForTest(
                        SimObject(
                            localId = 202L,
                            fullId = seatBId,
                            parentId = 0L,
                            pcode = PCode.PRIM,
                            position = Vec3(135f, 128f, 25f),
                            scale = Vec3(1f, 1f, 1f),
                            rotation = Quat.IDENTITY,
                        ),
                    )
                    grid.sitResponseProvider = { _, _ -> null }

                    // Request Seat A, then immediately switch to Seat B before Seat A responds.
                    assertTrue(session.sitOn(seatAId))
                    assertTrue(session.sitOn(seatBId))

                    // Late responses for Seat A (both autoPilot = false and autoPilot = true) must be ignored.
                    session.onAvatarSitResponseForTest(
                        Incoming.AvatarSitResponse(
                            targetId = seatAId,
                            autoPilot = false,
                            sitPosition = Vec3(0f, 0f, 0.55f),
                            sitRotation = Quat.IDENTITY,
                            cameraEyeOffset = Vec3.ZERO,
                            cameraAtOffset = Vec3.ZERO,
                            forceMouselook = false,
                        ),
                    )
                    session.onAvatarSitResponseForTest(
                        Incoming.AvatarSitResponse(
                            targetId = seatAId,
                            autoPilot = true,
                            sitPosition = Vec3(0f, 0f, 0.55f),
                            sitRotation = Quat.IDENTITY,
                            cameraEyeOffset = Vec3.ZERO,
                            cameraAtOffset = Vec3.ZERO,
                            forceMouselook = false,
                        ),
                    )
                    assertEquals("Mismatched Seat A response must not send AgentSit", 0, grid.agentSitCount.get())
                    assertEquals("Mismatched Seat A response must not start AutoPilot", AutoPilotState.Idle, session.autoPilot.value)
                    assertTrue("Seat B must remain pending after ignoring Seat A", session.hasPendingSitRequestForTest())
                    assertTrue("Mismatched Seat A response must not emit notices", notices.isEmpty())

                    // Now Seat B responds and must succeed normally.
                    session.onAvatarSitResponseForTest(
                        Incoming.AvatarSitResponse(
                            targetId = seatBId,
                            autoPilot = false,
                            sitPosition = Vec3(0f, 0f, 0.55f),
                            sitRotation = Quat.IDENTITY,
                            cameraEyeOffset = Vec3.ZERO,
                            cameraAtOffset = Vec3.ZERO,
                            forceMouselook = false,
                        ),
                    )
                    grid.awaitCondition(what = "Seat B AgentSit transmitted") { it.agentSitCount.get() == 1 }
                    assertFalse(session.hasPendingSitRequestForTest())

                    session.logout()
                } finally {
                    noticeJob.cancel()
                }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun sitResponseMatchingSameLinksetRootSucceedsAndDuplicateWhileWalkingIsIgnored() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Linkset Sit", "pw", deviceId = "linkset-sit"),
                )
                val session = createTestViewerSession(http, scope)
                val notices = mutableListOf<ViewerNotice>()
                val noticeJob = scope.launch { session.notices.collect { notices += it } }
                try {
                    session.connect(login)
                    val _ = session.scene.awaitObject(40L)
                    val _ = session.agentPosition.awaitStateValue(what = "agent position initialized") { it }

                    val rootId = UUID(0x5555, 1L)
                    val childAId = UUID(0x5555, 2L)
                    val childBId = UUID(0x5555, 3L)
                    session.scene.putForTest(
                        SimObject(
                            localId = 300L,
                            fullId = rootId,
                            parentId = 0L,
                            pcode = PCode.PRIM,
                            position = Vec3(145f, 128f, 25f),
                            scale = Vec3(2f, 1f, 1f),
                            rotation = Quat.IDENTITY,
                        ),
                    )
                    session.scene.putForTest(
                        SimObject(
                            localId = 301L,
                            fullId = childAId,
                            parentId = 300L,
                            pcode = PCode.PRIM,
                            position = Vec3(-0.5f, 0f, 0.5f),
                            scale = Vec3(0.5f, 0.5f, 0.5f),
                            rotation = Quat.IDENTITY,
                        ),
                    )
                    session.scene.putForTest(
                        SimObject(
                            localId = 302L,
                            fullId = childBId,
                            parentId = 300L,
                            pcode = PCode.PRIM,
                            position = Vec3(0.5f, 0f, 0.5f),
                            scale = Vec3(0.5f, 0.5f, 0.5f),
                            rotation = Quat.IDENTITY,
                        ),
                    )
                    grid.sitResponseProvider = { _, _ -> null }

                    // 1. User sits on childAId, simulator answers with childBId in the same linkset (autoPilot = false).
                    assertTrue(session.sitOn(childAId))
                    session.onAvatarSitResponseForTest(
                        Incoming.AvatarSitResponse(
                            targetId = childBId,
                            autoPilot = false,
                            sitPosition = Vec3(0f, 0f, 0.5f),
                            sitRotation = Quat.IDENTITY,
                            cameraEyeOffset = Vec3.ZERO,
                            cameraAtOffset = Vec3.ZERO,
                            forceMouselook = false,
                        ),
                    )
                    grid.awaitCondition(what = "Same-linkset child prim sit sends AgentSit") { it.agentSitCount.get() == 1 }
                    assertFalse(session.hasPendingSitRequestForTest())

                    // 2. User sits on childAId, simulator answers with rootId in the same linkset (autoPilot = true).
                    assertTrue(session.sitOn(childAId))
                    session.onAvatarSitResponseForTest(
                        Incoming.AvatarSitResponse(
                            targetId = rootId,
                            autoPilot = true,
                            sitPosition = Vec3(0f, 0f, 0.5f),
                            sitRotation = Quat.IDENTITY,
                            cameraEyeOffset = Vec3.ZERO,
                            cameraAtOffset = Vec3.ZERO,
                            forceMouselook = false,
                        ),
                    )
                    assertTrue("Same-linkset walk-to-sit must start AutoPilot", session.autoPilot.value is AutoPilotState.WalkingTo)
                    assertTrue(session.hasPendingSitRequestForTest())

                    // 3. While awaitingAutoPilotArrival is true, duplicate or NULL_UUID responses must be ignored.
                    session.onAvatarSitResponseForTest(
                        Incoming.AvatarSitResponse(
                            targetId = rootId,
                            autoPilot = false,
                            sitPosition = Vec3(0f, 0f, 0.5f),
                            sitRotation = Quat.IDENTITY,
                            cameraEyeOffset = Vec3.ZERO,
                            cameraAtOffset = Vec3.ZERO,
                            forceMouselook = false,
                        ),
                    )
                    session.onAvatarSitResponseForTest(
                        Incoming.AvatarSitResponse(
                            targetId = Messages.NULL_UUID,
                            autoPilot = false,
                            sitPosition = Vec3.ZERO,
                            sitRotation = Quat.IDENTITY,
                            cameraEyeOffset = Vec3.ZERO,
                            cameraAtOffset = Vec3.ZERO,
                            forceMouselook = false,
                        ),
                    )
                    assertEquals("Response while awaitingAutoPilotArrival must not send AgentSit", 1, grid.agentSitCount.get())
                    assertTrue("Active walk-to-sit must stay running", session.autoPilot.value is AutoPilotState.WalkingTo)
                    assertTrue("Active walk-to-sit must keep pendingSitRequest", session.hasPendingSitRequestForTest())
                    assertTrue("NULL_UUID while awaitingAutoPilotArrival must not emit error notice", notices.isEmpty())

                    session.logout()
                } finally {
                    noticeJob.cancel()
                }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun interactLockBlocksManualSitAndCancelsPendingWalkToSit() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Interact Sit Gate", "pw", deviceId = "interact-sit-gate"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                val notices = session.notices.recordIn(scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.agentPosition.awaitState(what = "agent position initialized") { it != null }
                val distantId = UUID(0x1234, 2L)
                val _ = session.scene.awaitObject(2L)

                session.setRlvaEnabled(true)
                val collarId = UUID.randomUUID()

                // 1. @interact=n blocks queryRlvaSitReach and manual sitOn() without sending AgentRequestSit or AgentSit.
                grid.sendOwnerSay(collarId, "Collar", "@interact=n")
                val _ = session.rlvaRestrictions.awaitState(what = "@interact=n active") {
                    !session.rlva.canInteract() && !session.rlva.canSit()
                }
                val reach = session.queryRlvaSitReach(distantId)
                assertFalse("queryRlvaSitReach must reject under @interact=n", reach.allowed)
                assertTrue("queryRlvaSitReach must mark blockedBySitRestriction under @interact=n", reach.blockedBySitRestriction)
                assertFalse("Manual sitOn must be blocked under @interact=n", session.sitOn(distantId))
                val blockedNotice = notices.awaitStateValue(what = "manual sitOn emits RlvaSittingRestricted") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.typedReason == SessionNoticeReason.RlvaSittingRestricted
                    }
                }
                assertEquals(SessionNoticeReason.RlvaSittingRestricted, blockedNotice.typedReason)
                assertEquals(0, grid.sitRequestsReceived.size)
                assertEquals(0, grid.agentSitCount.get())

                // 2. Lift @interact=y, start a non-forced walk-to-sit AutoPilot, then apply @interact=n to cancel it.
                grid.sendOwnerSay(collarId, "Collar", "@interact=y")
                val _ = session.rlvaRestrictions.awaitState(what = "@interact=n cleared") {
                    session.rlva.canInteract() && session.rlva.canSit()
                }
                grid.sitResponseProvider = { _, _ -> null }
                assertTrue(session.sitOn(distantId))
                assertTrue(session.hasPendingSitRequestForTest())
                session.onAvatarSitResponseForTest(
                    Incoming.AvatarSitResponse(
                        targetId = distantId,
                        autoPilot = true,
                        sitPosition = Vec3.ZERO,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    ),
                )
                assertTrue("Walk-to-sit must start AutoPilot", session.autoPilot.value is AutoPilotState.WalkingTo)

                grid.sendOwnerSay(collarId, "Collar", "@interact=n")
                val _ = session.rlvaRestrictions.awaitState(what = "@interact=n re-applied") {
                    !session.rlva.canInteract() && !session.rlva.canSit()
                }
                val cancelNotices = notices.awaitStateValue(what = "pending sit cancellation emits RlvaSittingRestricted") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().filter {
                        it.typedReason == SessionNoticeReason.RlvaSittingRestricted
                    }.takeIf { it.size >= 2 }
                }
                assertEquals(2, cancelNotices.size)
                assertEquals(AutoPilotState.Idle, session.autoPilot.value)
                assertFalse(session.hasPendingSitRequestForTest())
                assertEquals(0, grid.agentSitCount.get())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun sittpBlocksUnloadedSitOnAndDirectSitResponseWhileAllowingForcedSit() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "SitTP MissingPos", "pw", deviceId = "sittp-missing-pos"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                val notices = session.notices.recordIn(scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                val _ = session.agentPosition.awaitState(what = "agent position initialized") { it != null }
                val benchObj = session.scene.awaitObject(1L)
                val benchId = UUID(0x1234, 1L)
                val unloadedId = UUID(0x9999, 77L)
                assertNull("Unloaded target must not be present in scene", session.scene.findByFullId(unloadedId))

                session.setRlvaEnabled(true)
                val collarId = UUID.randomUUID()
                grid.sendOwnerSay(collarId, "Collar", "@sittp=n")
                val _ = session.rlvaRestrictions.awaitState(what = "@sittp=n active") {
                    session.rlva.maxSitDistanceMeters() != null
                }

                // 1. Manual sitOn() on an unloaded target under @sittp must fail closed without sending AgentRequestSit.
                assertFalse("Manual sitOn on unloaded target must be blocked under @sittp", session.sitOn(unloadedId))
                val sitOnNotice = notices.awaitStateValue(what = "unloaded sitOn emits RlvaSittingRestricted") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.typedReason == SessionNoticeReason.RlvaSittingRestricted
                    }
                }
                assertEquals(SessionNoticeReason.RlvaSittingRestricted, sitOnNotice.typedReason)
                assertEquals("AgentRequestSit must not be sent for unloaded target under @sittp", 0, grid.sitRequestsReceived.size)
                assertEquals(0, grid.agentSitCount.get())

                // 2. Direct AvatarSitResponse(autoPilot = false) for a pending non-forced sit must also fail closed
                //    if the target disappears from SceneStore before confirmation.
                val (benchPos, _) = session.scene.worldTransform(benchObj)!!
                moveOwnAvatarForTest(session, Vec3(benchPos.x + 0.5f, benchPos.y, benchPos.z))
                grid.sitResponseProvider = { _, _ -> null }
                assertTrue("Nearby loaded bench must allow initial sitOn under @sittp", session.sitOn(benchId))
                val _ = grid.awaitState(what = "initial AgentRequestSit received for loaded bench") {
                    it.sitRequestsReceived.firstOrNull { req -> req.first == benchId }
                }
                assertTrue(session.hasPendingSitRequestForTest())
                assertTrue("Remove bench from SceneStore before direct AvatarSitResponse", session.scene.removeObjectLocal(1L))
                assertNull(session.scene.findByFullId(benchId))

                session.onAvatarSitResponseForTest(
                    Incoming.AvatarSitResponse(
                        targetId = benchId,
                        autoPilot = false,
                        sitPosition = Vec3(0f, 0f, 0.5f),
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    ),
                )
                val directNotices = notices.awaitStateValue(what = "direct AvatarSitResponse on unloaded target emits RlvaSittingRestricted") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().filter {
                        it.typedReason == SessionNoticeReason.RlvaSittingRestricted
                    }.takeIf { it.size >= 2 }
                }
                assertEquals(2, directNotices.size)
                assertFalse("Rejected direct sit response must clear pendingSitRequest", session.hasPendingSitRequestForTest())
                assertEquals("AgentSit must not be sent when direct AvatarSitResponse target is unloaded", 0, grid.agentSitCount.get())

                // 3. Script-forced @sit:<uuid>=force must bypass queryRlvaSitReach and confirm even for an unloaded target.
                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = false,
                        sitPosition = Vec3(0f, 0f, 0.5f),
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    )
                }
                grid.sendOwnerSay(collarId, "Collar", "@sit:$unloadedId=force")
                val _ = grid.awaitState(what = "forced sit sends AgentRequestSit for unloaded target") {
                    it.sitRequestsReceived.firstOrNull { req -> req.first == unloadedId }
                }
                grid.awaitCondition(what = "forced sit confirms AgentSit for unloaded target") {
                    it.agentSitCount.get() == 1
                }

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    /**
     * Moves both the own-avatar `SceneStore` entry (localId 40) and `ViewerSession._agentPosition`.
     * Updating only `_agentPosition` races with `agentUpdateLoop()` -> `followOwnAvatar()`, which
     * overwrites `_agentPosition` from `SceneStore` and can prevent `stepAutoPilot()` from
     * observing arrival under CPU contention.
     */
    private fun moveOwnAvatarForTest(session: ViewerSession, pos: Vec3) {
        val ownAvatar = checkNotNull(session.scene.get(40L)) { "Expected own avatar (localId=40) in scene" }
        session.scene.putForTest(ownAvatar.copy(position = pos))
        session.setAgentPositionForTest(pos)
    }
}
