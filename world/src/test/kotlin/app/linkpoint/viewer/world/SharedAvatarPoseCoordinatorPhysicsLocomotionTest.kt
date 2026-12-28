package app.linkpoint.viewer.world

import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AvatarMotionPose
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.Vec4
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

class SharedAvatarPoseCoordinatorPhysicsLocomotionTest {

    private val customAoUuid = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")

    private fun avatarAnimationBody(avatarId: UUID, vararg animIds: UUID): ByteArray {
        val w = WireWriter()
        w.uuid(avatarId)
        w.u8(animIds.size)
        animIds.forEachIndexed { idx, id ->
            w.uuid(id)
            w.s32(idx + 1)
        }
        w.u8(0)
        w.u8(0)
        return w.toByteArray()
    }

    private fun spawnRemoteAvatar(
        store: SceneStore,
        localId: Long,
        fullId: UUID,
        pos: Vec3,
        velocity: Vec3,
        acceleration: Vec3 = Vec3.ZERO,
        collisionPlane: Vec4,
        animIds: List<UUID> = emptyList(),
    ) {
        val _ = store.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = localId,
                        fullId = fullId,
                        pcode = PCode.AVATAR,
                        scale = Vec3(0.45f, 0.6f, AvatarRig.REST_HEIGHT),
                        position = pos,
                    ),
                ),
            ),
        )
        val _ = store.process(
            Received(
                Msg.ImprovedTerseObjectUpdate,
                ObjectPackets.terse(
                    localId = localId,
                    pos = pos,
                    avatar = true,
                    velocity = velocity,
                    acceleration = acceleration,
                    collisionPlane = collisionPlane,
                ),
            ),
        )
        if (animIds.isNotEmpty()) {
            val _ = store.process(
                Received(
                    Msg.AvatarAnimation,
                    avatarAnimationBody(fullId, *animIds.toTypedArray()),
                ),
            )
        }
    }

    @Test
    fun remoteAvatarsWithCustomAoClassifyAsFlyHoverFallAndGrounded() {
        var nowNs = 1_000_000_000L
        val store = SceneStore(clockNanos = { nowNs })
        val ownId = UUID.randomUUID()

        val flyerId = UUID.randomUUID()
        val hovererId = UUID.randomUUID()
        val fallerId = UUID.randomUUID()
        val standerId = UUID.randomUUID()
        val walkerId = UUID.randomUUID()
        val runnerId = UUID.randomUUID()

        spawnRemoteAvatar(
            store = store,
            localId = 10L,
            fullId = flyerId,
            pos = Vec3(128f, 128f, 50f),
            velocity = Vec3(6.0f, 0f, 0.2f),
            collisionPlane = Vec4.ZERO,
            animIds = listOf(customAoUuid),
        )
        spawnRemoteAvatar(
            store = store,
            localId = 11L,
            fullId = hovererId,
            pos = Vec3(130f, 128f, 50f),
            velocity = Vec3.ZERO,
            collisionPlane = Vec4.ZERO,
            animIds = listOf(customAoUuid),
        )
        spawnRemoteAvatar(
            store = store,
            localId = 12L,
            fullId = fallerId,
            pos = Vec3(132f, 128f, 60f),
            velocity = Vec3(0.1f, 0f, -5.5f),
            acceleration = Vec3(0f, 0f, -9.8f),
            collisionPlane = Vec4.ZERO,
            animIds = listOf(customAoUuid),
        )
        spawnRemoteAvatar(
            store = store,
            localId = 13L,
            fullId = standerId,
            pos = Vec3(134f, 128f, 21f),
            velocity = Vec3.ZERO,
            collisionPlane = Vec4(0f, 0f, 1f, -20.0f),
            animIds = listOf(customAoUuid),
        )
        spawnRemoteAvatar(
            store = store,
            localId = 14L,
            fullId = walkerId,
            pos = Vec3(136f, 128f, 21f),
            velocity = Vec3(2.0f, 0f, 0f),
            collisionPlane = Vec4(0f, 0f, 1f, -20.0f),
            animIds = listOf(customAoUuid),
        )
        spawnRemoteAvatar(
            store = store,
            localId = 15L,
            fullId = runnerId,
            pos = Vec3(138f, 128f, 21f),
            velocity = Vec3(5.2f, 0f, 0f),
            collisionPlane = Vec4(0f, 0f, 1f, -20.0f),
            animIds = listOf(customAoUuid),
        )

        val coordinator = SharedAvatarPoseCoordinator()
        nowNs += 16_666_667L
        coordinator.updatePoses(
            scene = store,
            dt = 1f / 60f,
            nowNanos = nowNs,
            ownAvatarId = ownId,
        )

        assertEquals(AvatarMotionPose.FLY, coordinator.stateFor(10L)!!.motion)
        assertEquals(AvatarMotionPose.HOVER, coordinator.stateFor(11L)!!.motion)
        assertEquals(AvatarMotionPose.FALL, coordinator.stateFor(12L)!!.motion)
        assertEquals(AvatarMotionPose.STAND, coordinator.stateFor(13L)!!.motion)
        assertEquals(AvatarMotionPose.WALK, coordinator.stateFor(14L)!!.motion)
        assertEquals(AvatarMotionPose.RUN, coordinator.stateFor(15L)!!.motion)
    }

    @Test
    fun remoteAvatarTransitionDebouncesBriefTerrainBumpAndSettlesOnSustainedLanding() {
        var nowNs = 1_000_000_000L
        val store = SceneStore(clockNanos = { nowNs })
        val ownId = UUID.randomUUID()
        val remoteId = UUID.randomUUID()

        spawnRemoteAvatar(
            store = store,
            localId = 20L,
            fullId = remoteId,
            pos = Vec3(128f, 128f, 30f),
            velocity = Vec3.ZERO,
            collisionPlane = Vec4.ZERO,
            animIds = listOf(customAoUuid),
        )

        val coordinator = SharedAvatarPoseCoordinator()
        nowNs += 16_666_667L
        coordinator.updatePoses(scene = store, dt = 1f / 60f, nowNanos = nowNs, ownAvatarId = ownId)
        assertEquals(AvatarMotionPose.HOVER, coordinator.stateFor(20L)!!.motion)

        // Single-frame ground touch (16ms < 150ms debounce) must NOT flap to STAND.
        val _ = store.process(
            Received(
                Msg.ImprovedTerseObjectUpdate,
                ObjectPackets.terse(
                    localId = 20L,
                    pos = Vec3(128f, 128f, 21f),
                    avatar = true,
                    velocity = Vec3.ZERO,
                    collisionPlane = Vec4(0f, 0f, 1f, -20.0f),
                ),
            ),
        )
        nowNs += 16_666_667L
        coordinator.updatePoses(scene = store, dt = 1f / 60f, nowNanos = nowNs, ownAvatarId = ownId)
        assertEquals(AvatarMotionPose.HOVER, coordinator.stateFor(20L)!!.motion)

        // Sustained ground contact past REMOTE_STATE_DEBOUNCE_SEC transitions cleanly to STAND.
        repeat(12) {
            nowNs += 16_666_667L
            coordinator.updatePoses(scene = store, dt = 1f / 60f, nowNanos = nowNs, ownAvatarId = ownId)
        }
        assertEquals(AvatarMotionPose.STAND, coordinator.stateFor(20L)!!.motion)
    }
}
