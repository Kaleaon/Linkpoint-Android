package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ScriptPermissionPrompt
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.FollowCamController
import app.linkpoint.core.scene.FollowCamParam
import app.linkpoint.core.scene.FollowCamParams
import app.linkpoint.core.scene.FollowCamSourceStack
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Unit and session-integration tests for scripted follow-camera packets
 * (`SetFollowCamProperties` Low 159, `ClearFollowCamProperties` Low 160),
 * [FollowCamSourceStack], [FollowCamController], [CameraRig] integration,
 * RLVa distance bounds, mouselook/reset precedence, and lifecycle resets.
 */
class FollowCamTest {

    private fun setFollowCamBody(objectId: UUID, vararg props: Pair<Int, Float>): ByteArray {
        val w = WireWriter().uuid(objectId).u8(props.size)
        for ((type, value) in props) {
            w.s32(type).f32(value)
        }
        return w.toByteArray()
    }

    private fun clearFollowCamBody(objectId: UUID): ByteArray = WireWriter().uuid(objectId).toByteArray()

    // ---- Wire protocol & sanitization -----------------------------------------------------------

    @Test
    fun followCamWireIdsAndPacketFramingMatchMessageTemplate() {
        // message_template.msg:
        //   SetFollowCamProperties   Low 159 Trusted Unencoded (0xFFFF009F)
        //   ClearFollowCamProperties Low 160 Trusted Unencoded (0xFFFF00A0)
        val wire159 = 0xFFFF009FL.toInt()
        val wire160 = 0xFFFF00A0L.toInt()
        assertEquals(wire159, Msg.SetFollowCamProperties)
        assertEquals(wire160, Msg.ClearFollowCamProperties)

        val objectId = UUID.randomUUID()
        val setBody = setFollowCamBody(
            objectId,
            FollowCamParam.ACTIVE to 1f,
            FollowCamParam.DISTANCE to 8.5f,
            FollowCamParam.PITCH to 15f,
        )
        val setPacket = PacketCodec.encode(1, 0, wire159, setBody)
        assertArrayEquals(
            byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0x00, 0x9F.toByte()),
            setPacket.copyOfRange(6, 10),
        )
        val decodedSet = PacketCodec.decode(setPacket)
        val parsedSet = Messages.parse(decodedSet.messageId, decodedSet.body) as Incoming.SetFollowCamProperties
        assertEquals(objectId, parsedSet.objectId)
        assertEquals(3, parsedSet.properties.size)
        assertEquals(Incoming.FollowCamProperty(FollowCamParam.ACTIVE, 1f), parsedSet.properties[0])
        assertEquals(Incoming.FollowCamProperty(FollowCamParam.DISTANCE, 8.5f), parsedSet.properties[1])
        assertEquals(Incoming.FollowCamProperty(FollowCamParam.PITCH, 15f), parsedSet.properties[2])

        val clearPacket = PacketCodec.encode(2, 0, wire160, clearFollowCamBody(objectId))
        assertArrayEquals(
            byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0x00, 0xA0.toByte()),
            clearPacket.copyOfRange(6, 10),
        )
        val decodedClear = PacketCodec.decode(clearPacket)
        val parsedClear = Messages.parse(decodedClear.messageId, decodedClear.body) as Incoming.ClearFollowCamProperties
        assertEquals(objectId, parsedClear.objectId)
    }

    @Test
    fun followCamDecodersGuardTruncatedPayloadsAndSanitizeNonFiniteFloats() {
        val objectId = UUID.randomUUID()

        // Truncated SetFollowCamProperties header (< 17 bytes) -> Unhandled
        assertTrue(Messages.parse(Msg.SetFollowCamProperties, ByteArray(16)) is Incoming.Unhandled)
        // Truncated CameraProperty entries (claims 2 entries = 16 bytes, only 8 bytes present) -> Unhandled
        val truncatedEntries = WireWriter()
            .uuid(objectId)
            .u8(2)
            .s32(FollowCamParam.DISTANCE)
            .f32(5f)
            .toByteArray()
        assertTrue(Messages.parse(Msg.SetFollowCamProperties, truncatedEntries) is Incoming.Unhandled)

        // Truncated ClearFollowCamProperties (< 16 bytes) -> Unhandled
        assertTrue(Messages.parse(Msg.ClearFollowCamProperties, ByteArray(15)) is Incoming.Unhandled)

        // Non-finite floats (NaN, +Inf, -Inf) are filtered out before creating Incoming.SetFollowCamProperties
        val mixedBody = setFollowCamBody(
            objectId,
            FollowCamParam.ACTIVE to 1f,
            FollowCamParam.DISTANCE to Float.NaN,
            FollowCamParam.PITCH to Float.POSITIVE_INFINITY,
            FollowCamParam.POSITION_LAG to Float.NEGATIVE_INFINITY,
            FollowCamParam.BEHINDNESS_ANGLE to 25f,
        )
        val parsed = Messages.parse(Msg.SetFollowCamProperties, mixedBody) as Incoming.SetFollowCamProperties
        assertEquals(2, parsed.properties.size)
        assertTrue(parsed.properties.all { it.value.isFinite() })
        assertEquals(FollowCamParam.ACTIVE, parsed.properties[0].type)
        assertEquals(FollowCamParam.BEHINDNESS_ANGLE, parsed.properties[1].type)
        assertEquals(25f, parsed.properties[1].value, 1e-6f)
    }

    // ---- Source stack ---------------------------------------------------------------------------

    @Test
    fun sourceStackMergesIncrementalUpdatesAndFallsBackOnClearOrDeactivate() {
        val stack = FollowCamSourceStack()
        val hudId = UUID.randomUUID()
        val seatId = UUID.randomUUID()

        // HUD configures distance first (inactive), then activates
        assertNull(stack.applyProperties(hudId, listOf(Incoming.FollowCamProperty(FollowCamParam.DISTANCE, 6f))))
        val hudActive = stack.applyProperties(
            hudId,
            listOf(
                Incoming.FollowCamProperty(FollowCamParam.ACTIVE, 1f),
                Incoming.FollowCamProperty(FollowCamParam.PITCH, 12f),
            ),
        )
        assertNotNull(hudActive)
        assertEquals(hudId, hudActive!!.sourceObjectId)
        assertEquals(6f, hudActive.distance, 1e-5f)
        assertEquals(12f, hudActive.pitchDegrees, 1e-5f)

        // Seat overrides camera on top of HUD
        val seatActive = stack.applyProperties(
            seatId,
            listOf(
                Incoming.FollowCamProperty(FollowCamParam.ACTIVE, 1f),
                Incoming.FollowCamProperty(FollowCamParam.DISTANCE, 14f),
            ),
        )
        assertEquals(seatId, seatActive!!.sourceObjectId)
        assertEquals(14f, seatActive.distance, 1e-5f)

        // Clearing seat restores HUD override intact
        val restored = stack.clearObject(seatId)
        assertNotNull(restored)
        assertEquals(hudId, restored!!.sourceObjectId)
        assertEquals(6f, restored.distance, 1e-5f)
        assertEquals(12f, restored.pitchDegrees, 1e-5f)

        // Deactivating HUD (ACTIVE = 0) yields null active snapshot
        assertNull(stack.applyProperties(hudId, listOf(Incoming.FollowCamProperty(FollowCamParam.ACTIVE, 0f))))
    }

    // ---- FollowCamController math & CameraRig integration ---------------------------------------

    @Test
    fun followCamControllerResolvesDistancePitchAndFocusOffset() {
        val rig = CameraRig()
        val objId = UUID.randomUUID()
        val params = FollowCamParams(
            sourceObjectId = objId,
            active = true,
            distance = 10f,
            pitchDegrees = 30f,
            focusOffset = Vec3(2f, 0f, 1f),
            positionLag = 0f,
            focusLag = 0f,
            positionThreshold = 0f,
            focusThreshold = 0f,
            behindnessAngleDegrees = 0f,
            behindnessLag = 0f,
        )
        rig.applyFollowCam(params)
        val avatarPos = Vec3(100f, 50f, 20f)
        val eyeHeight = 1.6f
        rig.stepFollowCam(dtSeconds = 0.016f, avatarPos = avatarPos, avatarEyeHeight = eyeHeight, avatarHeadingRad = 0f)
        val pose = rig.resolveMono(avatarPos, avatarEyeHeight = eyeHeight)

        // Focus = head (100, 50, 21.6) + rotated offset (2, 0, 1) = (102, 50, 22.6)
        assertEquals(102f, pose.center.x, 1e-3f)
        assertEquals(50f, pose.center.y, 1e-3f)
        assertEquals(22.6f, pose.center.z, 1e-3f)

        // Eye is 10m behind focus at +30 deg pitch
        val pitchRad = (30.0 * PI / 180.0).toFloat()
        assertEquals(102f - 10f * cos(pitchRad), pose.eye.x, 1e-3f)
        assertEquals(50f, pose.eye.y, 1e-3f)
        assertEquals(22.6f + 10f * sin(pitchRad), pose.eye.z, 1e-3f)
    }

    @Test
    fun followCamControllerRespectsPositionLockAndFocusLock() {
        val controller = FollowCamController()
        val objId = UUID.randomUUID()
        val lockedPos = Vec3(10f, 20f, 30f)
        val lockedFocus = Vec3(40f, 50f, 25f)
        controller.applyParams(
            FollowCamParams(
                sourceObjectId = objId,
                active = true,
                explicitPosition = lockedPos,
                explicitPositionSeq = 1L,
                explicitFocus = lockedFocus,
                explicitFocusSeq = 1L,
                positionLocked = true,
                focusLocked = true,
                positionLag = 0f,
                focusLag = 0f,
                positionThreshold = 0f,
                focusThreshold = 0f,
            ),
        )

        // Avatar moves far away across multiple frames, locked position & focus must not budge
        controller.step(0.016f, Vec3(100f, 100f, 20f), 1.62f, 0f)
        controller.step(0.05f, Vec3(200f, 150f, 40f), 1.62f, 1.2f)
        val pose = controller.resolvePose(Vec3(200f, 150f, 40f), 1.62f, 1.2f, 60f)!!
        assertEquals(lockedPos.x, pose.eye.x, 1e-4f)
        assertEquals(lockedPos.y, pose.eye.y, 1e-4f)
        assertEquals(lockedPos.z, pose.eye.z, 1e-4f)
        assertEquals(lockedFocus.x, pose.center.x, 1e-4f)
        assertEquals(lockedFocus.y, pose.center.y, 1e-4f)
        assertEquals(lockedFocus.z, pose.center.z, 1e-4f)
    }

    @Test
    fun followCamControllerRespectsThresholdsLagAndBehindnessRotation() {
        val controller = FollowCamController()
        val objId = UUID.randomUUID()
        controller.applyParams(
            FollowCamParams(
                sourceObjectId = objId,
                active = true,
                distance = 6f,
                pitchDegrees = 0f,
                positionLag = 0.25f,
                focusLag = 0.25f,
                positionThreshold = 2f,
                focusThreshold = 2f,
                behindnessAngleDegrees = 15f,
                behindnessLag = 0.2f,
            ),
        )

        // Initialize at origin facing +X
        controller.step(0.016f, Vec3(0f, 0f, 0f), 1.5f, 0f)
        val initial = controller.resolvePose(Vec3(0f, 0f, 0f), 1.5f, 0f, 60f)!!

        // Move avatar by 1.0m (< 2.0m threshold): focus should remain anchored inside deadzone
        controller.step(0.05f, Vec3(1f, 0f, 0f), 1.5f, 0f)
        val insideThreshold = controller.resolvePose(Vec3(1f, 0f, 0f), 1.5f, 0f, 60f)!!
        assertEquals(initial.center.x, insideThreshold.center.x, 1e-4f)

        // Move avatar by 10m (> threshold) and turn 90 deg left (+PI/2): camera smoothly catches up
        val turnHeading = (PI / 2.0).toFloat()
        controller.step(0.05f, Vec3(10f, 0f, 0f), 1.5f, turnHeading)
        val midPose = controller.resolvePose(Vec3(10f, 0f, 0f), 1.5f, turnHeading, 60f)!!
        assertTrue("Focus should move smoothly toward avatar", midPose.center.x > initial.center.x && midPose.center.x < 10f)

        // Step 3 seconds in 0.05s increments: behindness rotation brings camera yaw within 15 deg of +PI/2
        for (i in 0 until 60) {
            controller.step(0.05f, Vec3(10f, 0f, 0f), 1.5f, turnHeading)
        }
        val settled = controller.resolvePose(Vec3(10f, 0f, 0f), 1.5f, turnHeading, 60f)!!
        val camYaw = atan2(settled.center.y - settled.eye.y, settled.center.x - settled.eye.x)
        val yawErrDeg = abs(CameraRig.wrapAngle(turnHeading - camYaw)) * (180.0 / PI).toFloat()
        assertTrue("Camera yaw should converge inside behindness cone (err=$yawErrDeg deg)", yawErrDeg <= 16.5f)
    }

    @Test
    fun followCamControllerClampsHugeAndNonFiniteDtAndRespectsRlvaDistanceBounds() {
        val rig = CameraRig()
        val objId = UUID.randomUUID()
        rig.applyFollowCam(
            FollowCamParams(
                sourceObjectId = objId,
                active = true,
                distance = 25f,
                pitchDegrees = 10f,
                positionLag = 0.2f,
                focusLag = 0.2f,
                positionThreshold = 0f,
                focusThreshold = 0f,
            ),
        )
        // RLVa restricts camera distance to [2m, 5m]
        rig.applyDistanceLimits(minMeters = 2f, maxMeters = 5f)

        val avatarPos = Vec3(50f, 50f, 20f)
        rig.stepFollowCam(dtSeconds = 120f, avatarPos = avatarPos, avatarEyeHeight = 1.62f, avatarHeadingRad = 0f)
        rig.stepFollowCam(dtSeconds = Float.NaN, avatarPos = avatarPos, avatarEyeHeight = 1.62f, avatarHeadingRad = 0f)
        val pose = rig.resolveMono(avatarPos, avatarEyeHeight = 1.62f)
        assertTrue(pose.eye.x.isFinite() && pose.eye.y.isFinite() && pose.eye.z.isFinite())
        assertTrue(pose.center.x.isFinite() && pose.center.y.isFinite() && pose.center.z.isFinite())
        val dist = (pose.eye - pose.center).length()
        assertTrue("Resolved follow-cam distance ($dist) must respect RLVa [2, 5]", dist in 1.99f..5.01f)
    }

    @Test
    fun mouselookTakesPriorityUserResetEscapesAndCopyFromPreservesFollowCam() {
        val rig = CameraRig()
        val objId = UUID.randomUUID()
        val lockedPos = Vec3(12f, 34f, 56f)
        val lockedFocus = Vec3(22f, 34f, 56f)
        rig.applyFollowCam(
            FollowCamParams(
                sourceObjectId = objId,
                active = true,
                explicitPosition = lockedPos,
                explicitPositionSeq = 1L,
                explicitFocus = lockedFocus,
                explicitFocusSeq = 1L,
                positionLocked = true,
                focusLocked = true,
            ),
        )
        val avatarPos = Vec3(100f, 100f, 20f)
        rig.stepFollowCam(0.016f, avatarPos, 1.62f, 0f)

        // Active follow-cam in ORBIT mode
        val followPose = rig.resolveMono(avatarPos, 1.62f)
        assertEquals(lockedPos.x, followPose.eye.x, 1e-4f)

        // Mouselook takes priority over follow-camera
        rig.toggleMouselook(avatarYaw = 0f)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        val mlPose = rig.resolveMono(avatarPos, 1.62f)
        assertEquals(avatarPos.x, mlPose.eye.x, 1e-4f)
        assertEquals(avatarPos.z + 1.62f, mlPose.eye.z, 1e-4f)

        // Leaving mouselook resumes follow-cam
        rig.toggleMouselook(avatarYaw = 0f)
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertEquals(lockedPos.x, rig.resolveMono(avatarPos, 1.62f).eye.x, 1e-4f)

        // copyFrom preserves active follow-camera params and damped pose across backend swap
        val copied = CameraRig()
        copied.copyFrom(rig)
        assertTrue(copied.isFollowCamActive)
        assertEquals(objId, copied.followCamParams?.sourceObjectId)
        assertEquals(lockedPos.x, copied.resolveMono(avatarPos, 1.62f).eye.x, 1e-4f)

        // resetToDefault escapes scripted follow-camera
        copied.resetToDefault(avatarYaw = 0f)
        assertFalse(copied.isFollowCamActive)
        val resetPose = copied.resolveMono(avatarPos, 1.62f)
        assertEquals(avatarPos.z + 1.62f, resetPose.center.z, 1e-4f)

        // yawFromRotation helper matches Quat.aroundZ
        val yaw90 = CameraRig.yawFromRotation(Quat.aroundZ((PI / 2.0).toFloat()), 0f)
        assertEquals((PI / 2.0).toFloat(), yaw90, 1e-4f)
    }

    // ---- ViewerSession integration --------------------------------------------------------------

    private val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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

    @Test
    fun sessionStacksFollowCamSourcesFallsBackOnClearAndResetsOnRevokeAndDisconnect() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val session = ViewerSession(noHttp, sc, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            session.connect(login(sim))
            assertNull(session.followCam.value)

            val hudId = UUID.randomUUID()
            val seatId = UUID.randomUUID()

            // 1. HUD activates follow-cam
            sim.inject(
                Outgoing(
                    Msg.SetFollowCamProperties,
                    setFollowCamBody(
                        hudId,
                        FollowCamParam.ACTIVE to 1f,
                        FollowCamParam.DISTANCE to 7f,
                    ),
                    true,
                ),
            )
            val hudState = session.followCam.awaitStateValue(what = "HUD followCam active") {
                it?.takeIf { p -> p.sourceObjectId == hudId }
            }
            assertEquals(7f, hudState.distance, 1e-5f)

            // 2. Seat overrides follow-cam
            sim.inject(
                Outgoing(
                    Msg.SetFollowCamProperties,
                    setFollowCamBody(
                        seatId,
                        FollowCamParam.ACTIVE to 1f,
                        FollowCamParam.DISTANCE to 12f,
                        FollowCamParam.PITCH to 20f,
                    ),
                    true,
                ),
            )
            val seatState = session.followCam.awaitStateValue(what = "Seat followCam active") {
                it?.takeIf { p -> p.sourceObjectId == seatId }
            }
            assertEquals(12f, seatState.distance, 1e-5f)
            assertEquals(20f, seatState.pitchDegrees, 1e-5f)

            // 3. Seat clears -> falls back to HUD
            sim.inject(Outgoing(Msg.ClearFollowCamProperties, clearFollowCamBody(seatId), true))
            val restored = session.followCam.awaitStateValue(what = "HUD followCam restored") {
                it?.takeIf { p -> p.sourceObjectId == hudId }
            }
            assertEquals(7f, restored.distance, 1e-5f)

            // 4. stopAnimationsAndRevokePermissions clears follow-cam and revokes HUD object
            val revokeResult = session.stopAnimationsAndRevokePermissions(ScriptPermissionPrompt.ALL_REVOCABLE_PERMISSIONS)
            assertTrue(revokeResult.success)
            assertTrue("Expected at least 1 revoked object", revokeResult.revokedObjects >= 1)
            assertNull(session.followCam.value)

            // 5. Re-activate and verify logout/disconnect clears follow-cam
            sim.inject(
                Outgoing(
                    Msg.SetFollowCamProperties,
                    setFollowCamBody(hudId, FollowCamParam.ACTIVE to 1f, FollowCamParam.DISTANCE to 5f),
                    true,
                ),
            )
            val _ = session.followCam.awaitStateValue(what = "HUD followCam re-activated") {
                it?.takeIf { p -> p.sourceObjectId == hudId }
            }
            session.logout()
            assertNull(session.followCam.value)
            sc.cancel()
        }
    }
}
