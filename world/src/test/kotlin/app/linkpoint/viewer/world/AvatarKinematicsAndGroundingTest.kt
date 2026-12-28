package app.linkpoint.viewer.world

import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.scene.AvatarMotionPose
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.Vec4
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

class AvatarKinematicsAndGroundingTest {

    @Test
    fun locomotionSpeedStaysSteadyFromDecodedVelocityAndCollisionPlaneGroundsPelvis() {
        var nowNs = 1_000_000_000L
        val store = SceneStore(clockNanos = { nowNs })
        val avFullId = UUID(0x1234L, 0x5678L)
        store.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = 1L,
                        fullId = avFullId,
                        pcode = PCode.AVATAR,
                        scale = Vec3(0.45f, 0.6f, AvatarRig.REST_HEIGHT),
                        position = Vec3(128f, 128f, 21.15f),
                    ),
                ),
            ),
        )

        // Terse avatar update: walking at 3.2 m/s horizontally on a sloped plane 0.20m below default sole.
        val nx = 0.2f
        val nz = sqrt(1f - nx * nx)
        val groundZ = 20.0f
        val d = -(nx * 128f + nz * groundZ)
        val slopePlane = Vec4(nx, 0f, nz, d)
        store.process(
            Received(
                Msg.ImprovedTerseObjectUpdate,
                ObjectPackets.terse(
                    localId = 1L,
                    pos = Vec3(128f, 128f, 21.15f),
                    avatar = true,
                    velocity = Vec3(3.2f, 0f, 0f),
                    collisionPlane = slopePlane,
                ),
            ),
        )

        val coordinator = SharedAvatarPoseCoordinator()
        val speeds = ArrayList<Float>()
        repeat(10) {
            nowNs += 16_666_667L // 60 Hz frames with no new packet
            coordinator.updatePoses(
                scene = store,
                dt = 1f / 60f,
                nowNanos = nowNs,
                ownAvatarId = avFullId,
            )
            speeds += coordinator.stateFor(1L)!!.speedMps
        }

        // Speed must remain steady near 3.2 m/s with zero-to-spike oscillations eliminated.
        for (s in speeds) {
            assertEquals(3.2f, s, 0.05f)
        }
        val state = coordinator.stateFor(1L)!!
        assertTrue(
            "Expected WALK or RUN classification, got ${state.motion}",
            state.motion == AvatarMotionPose.WALK || state.motion == AvatarMotionPose.RUN,
        )

        // Pelvis height must reflect the sloped collision plane rather than floating at default sole height.
        val ungrounded = AvatarRig.computePose(
            avatarScaleZ = AvatarRig.REST_HEIGHT,
            motion = state.motion,
            phaseSeconds = state.phaseSeconds,
        )
        assertTrue(
            "Expected grounded pelvisZ (${state.pose.pelvisZ}) < ungrounded (${ungrounded.pelvisZ})",
            state.pose.pelvisZ < ungrounded.pelvisZ - 0.10f,
        )
    }

    @Test
    fun wornAttachmentTransformsAndSignatureAdvanceOverTimeForSpinningRootAndChild() {
        val baseNs = 2_000_000_000L
        val store = SceneStore(clockNanos = { baseNs })
        val avatar = SimObject(
            localId = 10L,
            fullId = UUID(0x10L, 0x10L),
            pcode = PCode.AVATAR,
            scale = Vec3(0.45f, 0.6f, AvatarRig.REST_HEIGHT),
            position = Vec3(128f, 128f, 21f),
            rotation = Quat.IDENTITY,
        )
        val staticAttach = SimObject(
            localId = 11L,
            fullId = UUID(0x10L, 0x11L),
            parentId = 10L,
            attachmentPoint = 6, // Right Hand
            position = Vec3(0.1f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.2f, 0.2f, 0.2f),
        )
        val spinningRoot = SimObject(
            localId = 12L,
            fullId = UUID(0x10L, 0x12L),
            parentId = 10L,
            attachmentPoint = 6, // Right Hand
            position = Vec3(0f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.2f, 0.2f, 0.2f),
            angularVelocity = Vec3(0f, 0f, (PI / 2.0).toFloat()),
            motionTimestampNanos = baseNs,
        )
        val spinningChild = SimObject(
            localId = 13L,
            fullId = UUID(0x10L, 0x13L),
            parentId = 12L,
            position = Vec3(0.5f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.1f, 0.1f, 0.1f),
        )
        store.putForTest(avatar)
        store.putForTest(staticAttach)
        store.putForTest(spinningRoot)
        store.putForTest(spinningChild)

        val coordinator = SharedAvatarPoseCoordinator()
        val t0 = baseNs
        val t1 = baseNs + 1_000_000_000L // +1.0s => 90 deg rotation (past 0.5s clamp)

        // Static attachment signature must remain stable across timestamps (preserves cache hits).
        val staticSig0 = SharedAvatarPoseCoordinator.attachmentTransformSignature(
            avatar = avatar,
            avatarWorldPos = avatar.position,
            avatarWorldRot = avatar.rotation,
            ownerPoseRevision = 1L,
            attachRoot = staticAttach,
            member = staticAttach,
            scene = store,
            isRigged = false,
            nowNanos = t0,
        )
        val staticSig1 = SharedAvatarPoseCoordinator.attachmentTransformSignature(
            avatar = avatar,
            avatarWorldPos = avatar.position,
            avatarWorldRot = avatar.rotation,
            ownerPoseRevision = 1L,
            attachRoot = staticAttach,
            member = staticAttach,
            scene = store,
            isRigged = false,
            nowNanos = t1,
        )
        assertEquals(staticSig0, staticSig1)

        // Spinning attachment root and child signatures must advance with nowNanos to bypass static caches.
        val spinRootSig0 = SharedAvatarPoseCoordinator.attachmentTransformSignature(
            avatar = avatar,
            avatarWorldPos = avatar.position,
            avatarWorldRot = avatar.rotation,
            ownerPoseRevision = 1L,
            attachRoot = spinningRoot,
            member = spinningRoot,
            scene = store,
            isRigged = false,
            nowNanos = t0,
        )
        val spinRootSig1 = SharedAvatarPoseCoordinator.attachmentTransformSignature(
            avatar = avatar,
            avatarWorldPos = avatar.position,
            avatarWorldRot = avatar.rotation,
            ownerPoseRevision = 1L,
            attachRoot = spinningRoot,
            member = spinningRoot,
            scene = store,
            isRigged = false,
            nowNanos = t1,
        )
        assertNotEquals(spinRootSig0, spinRootSig1)

        val spinChildSig0 = SharedAvatarPoseCoordinator.attachmentTransformSignature(
            avatar = avatar,
            avatarWorldPos = avatar.position,
            avatarWorldRot = avatar.rotation,
            ownerPoseRevision = 1L,
            attachRoot = spinningRoot,
            member = spinningChild,
            scene = store,
            isRigged = false,
            nowNanos = t0,
        )
        val spinChildSig1 = SharedAvatarPoseCoordinator.attachmentTransformSignature(
            avatar = avatar,
            avatarWorldPos = avatar.position,
            avatarWorldRot = avatar.rotation,
            ownerPoseRevision = 1L,
            attachRoot = spinningRoot,
            member = spinningChild,
            scene = store,
            isRigged = false,
            nowNanos = t1,
        )
        assertNotEquals(spinChildSig0, spinChildSig1)

        // attachmentWorldTransform and attachmentWorldTransformInto must advance orientation and match each other.
        val tr0 = coordinator.attachmentWorldTransform(
            avatar = avatar,
            avatarWorldPos = avatar.position,
            avatarWorldRot = avatar.rotation,
            attachRoot = spinningRoot,
            member = spinningChild,
            scene = store,
            isRigged = false,
            nowNanos = t0,
        )!!
        val tr1 = coordinator.attachmentWorldTransform(
            avatar = avatar,
            avatarWorldPos = avatar.position,
            avatarWorldRot = avatar.rotation,
            attachRoot = spinningRoot,
            member = spinningChild,
            scene = store,
            isRigged = false,
            nowNanos = t1,
        )!!
        // 90 deg rotation means dot product of quaternions is cos(45 deg) ~= 0.7071
        assertEquals(0.7071f, abs(tr0.second.dot(tr1.second)), 1e-3f)
        // Child at 0.5m radius swings by sqrt(0.5^2 + 0.5^2) ~= 0.7071m
        val deltaPos = tr1.first - tr0.first
        assertEquals(sqrt(0.5f), deltaPos.length(), 1e-3f)

        val scratch = SharedAvatarPoseCoordinator.AttachmentWorldTransformScratch()
        assertTrue(
            coordinator.attachmentWorldTransformInto(
                avatar = avatar,
                avatarWorldPos = avatar.position,
                avatarWorldRot = avatar.rotation,
                attachRoot = spinningRoot,
                member = spinningChild,
                scene = store,
                isRigged = false,
                out = scratch,
                nowNanos = t1,
            ),
        )
        assertEquals(tr1.first.x, scratch.px, 1e-5f)
        assertEquals(tr1.first.y, scratch.py, 1e-5f)
        assertEquals(tr1.first.z, scratch.pz, 1e-5f)
        assertEquals(1f, abs(tr1.second.dot(Quat(scratch.qx, scratch.qy, scratch.qz, scratch.qw))), 1e-5f)
        assertEquals(tr1.third.x, scratch.sx, 1e-5f)
        assertEquals(tr1.third.y, scratch.sy, 1e-5f)
        assertEquals(tr1.third.z, scratch.sz, 1e-5f)
    }
}
