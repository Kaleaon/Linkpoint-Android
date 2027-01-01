package app.linkpoint.viewer.world

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.scene.AnimDecoder
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.AvatarMotionPose
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.KeyframeAnim
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.Vec4
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

class AvatarKinematicsAndGroundingTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

    @Test
    fun seatedParentedAvatarWithCustomAnimKeepsSitMotionAndSuppressesFloorGrounding() {
        val store = SceneStore()
        val avatarId = UUID.randomUUID()
        val customAnimId = UUID.randomUUID()

        val seatPos = Vec3(128f, 128f, 25f)
        val seat = SimObject(
            localId = 100L,
            fullId = UUID.randomUUID(),
            parentId = 0L,
            pcode = PCode.PRIM,
            position = seatPos,
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 0.5f),
        )
        // Valid floor collisionPlane 0.30m below default sole that would shift pelvisZ if grounded.
        val nx = 0.25f
        val nz = sqrt(1f - nx * nx)
        val avatarWorldZ = seatPos.z + 0.5f
        val floorZ = avatarWorldZ - 0.5f * AvatarRig.REST_HEIGHT - 0.30f
        val slopedFloorPlane = Vec4(nx, 0f, nz, -(nx * seatPos.x + nz * floorZ))

        val avatar = SimObject(
            localId = 101L,
            fullId = avatarId,
            parentId = seat.localId,
            pcode = PCode.AVATAR,
            position = Vec3(0f, 0f, 0.5f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.45f, 0.6f, AvatarRig.REST_HEIGHT),
            collisionPlane = slopedFloorPlane,
        )
        store.putForTest(seat)
        store.putForTest(avatar)
        store.applyAvatarAnimation(avatarId, listOf(customAnimId))

        val coordinator = SharedAvatarPoseCoordinator()
        val expectedSitPose = AvatarRig.computePose(
            avatarScaleZ = AvatarRig.REST_HEIGHT,
            motion = AvatarMotionPose.SIT,
        )

        // Spawn pass: parented avatar with custom animation stays SIT and suppresses floor grounding.
        val t0 = 1_000_000_000L
        coordinator.updatePoses(
            scene = store,
            dt = 0.016f,
            nowNanos = t0,
            ownAvatarId = avatarId,
        )
        val state = coordinator.stateFor(avatar.localId)!!
        assertEquals(AvatarMotionPose.SIT, state.motion)
        assertNull(state.lastCollisionPlane)
        assertEquals(expectedSitPose.pelvisZ, state.pose.pelvisZ, 1e-4f)

        // Frame update within active cadence with rotated parent seat on sloped floor plane:
        // stays SIT, does not shift pelvis toward floor, and avoids unnecessary slope recompute.
        val revAtSpawn = state.poseRevision
        store.putForTest(seat.copy(rotation = Quat.aroundZ((PI / 2.0).toFloat())))
        val t1 = t0 + 4_000_000L
        coordinator.updatePoses(
            scene = store,
            dt = 0.004f,
            nowNanos = t1,
            ownAvatarId = avatarId,
        )
        assertEquals(AvatarMotionPose.SIT, state.motion)
        assertNull(state.lastCollisionPlane)
        assertEquals(revAtSpawn, state.poseRevision)
        assertEquals(expectedSitPose.pelvisZ, state.pose.pelvisZ, 1e-4f)

        // Cadence-triggered frame update still preserves SIT motion and ungrounded pelvis height.
        val t2 = t0 + 100_000_000L
        coordinator.updatePoses(
            scene = store,
            dt = 0.096f,
            nowNanos = t2,
            ownAvatarId = avatarId,
        )
        assertEquals(AvatarMotionPose.SIT, state.motion)
        assertNull(state.lastCollisionPlane)
        assertEquals(revAtSpawn + 1L, state.poseRevision)
        assertEquals(expectedSitPose.pelvisZ, state.pose.pelvisZ, 1e-4f)
    }

    @Test
    fun seatedParentedAvatarFullPelvisKeyframeCancelsProceduralSitOffsetWithoutFloorGrounding() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val animId = UUID.randomUUID()
            val fullPelvisAnim = KeyframeAnim(
                version = 1,
                subVersion = 0,
                basePriority = 4,
                duration = 10f,
                emoteName = "",
                loopInPoint = 0f,
                loopOutPoint = 10f,
                loop = true,
                easeInDuration = 0f,
                easeOutDuration = 0f,
                handPose = 0,
                joints = listOf(
                    KeyframeAnim.JointTrack(
                        name = "mPelvis",
                        priority = 4,
                        rotations = listOf(KeyframeAnim.RotKey(0f, Quat.IDENTITY)),
                        positions = emptyList(),
                    ),
                ),
            )
            val animBytes = AnimDecoder.encode(fullPelvisAnim)
            val stubHttp = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(200, animBytes)

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(501, ByteArray(0))
            }
            val animFetcher = AnimFetcher(stubHttp, scope, capability = { "https://sim.example/ViewerAsset" })
            runBlocking {
                val decoded = animFetcher.request(animId)?.await()?.getOrThrow()
                assertNotNull("Test animation must decode cleanly", decoded)
            }

            val store = SceneStore()
            val avatarId = UUID.randomUUID()
            val seatPos = Vec3(128f, 128f, 25f)
            val seat = SimObject(
                localId = 200L,
                fullId = UUID.randomUUID(),
                parentId = 0L,
                pcode = PCode.PRIM,
                position = seatPos,
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 0.5f),
            )
            val avatarWorldZ = seatPos.z + 0.5f
            val floorZ = avatarWorldZ - 0.5f * AvatarRig.REST_HEIGHT - 0.30f
            val floorPlane = Vec4(0f, 0f, 1f, -floorZ)
            val avatar = SimObject(
                localId = 201L,
                fullId = avatarId,
                parentId = seat.localId,
                pcode = PCode.AVATAR,
                position = Vec3(0f, 0f, 0.5f),
                rotation = Quat.IDENTITY,
                scale = Vec3(0.45f, 0.6f, AvatarRig.REST_HEIGHT),
                collisionPlane = floorPlane,
            )
            store.putForTest(seat)
            store.putForTest(avatar)
            store.applyAvatarAnimation(avatarId, listOf(animId))

            val coordinator = SharedAvatarPoseCoordinator(animFetcher = animFetcher)
            val expectedUnshiftedPelvisZ = AvatarRig.computePose(
                avatarScaleZ = AvatarRig.REST_HEIGHT,
                motion = AvatarMotionPose.STAND,
            ).pelvisZ
            val proceduralSitPelvisZ = AvatarRig.computePose(
                avatarScaleZ = AvatarRig.REST_HEIGHT,
                motion = AvatarMotionPose.SIT,
            ).pelvisZ

            // Spawn pass: motion stays SIT, floor grounding is suppressed, and full mPelvis keyframe
            // cancels procedural sit offset via (1f - animPelvisWeight).
            val t0 = 2_000_000_000L
            coordinator.updatePoses(
                scene = store,
                dt = 0.016f,
                nowNanos = t0,
                ownAvatarId = avatarId,
            )
            val state = coordinator.stateFor(avatar.localId)!!
            assertEquals(AvatarMotionPose.SIT, state.motion)
            assertNull(state.lastCollisionPlane)
            assertEquals(expectedUnshiftedPelvisZ, state.pose.pelvisZ, 1e-4f)
            assertTrue(
                "Full mPelvis keyframe should cancel procedural sit drop",
                state.pose.pelvisZ > proceduralSitPelvisZ + 0.10f,
            )

            // Frame update pass: same invariants hold after cadence recompute.
            coordinator.updatePoses(
                scene = store,
                dt = 0.100f,
                nowNanos = t0 + 100_000_000L,
                ownAvatarId = avatarId,
            )
            assertEquals(AvatarMotionPose.SIT, state.motion)
            assertNull(state.lastCollisionPlane)
            assertEquals(expectedUnshiftedPelvisZ, state.pose.pelvisZ, 1e-4f)
        } finally {
            scope.cancel()
        }
    }
}
