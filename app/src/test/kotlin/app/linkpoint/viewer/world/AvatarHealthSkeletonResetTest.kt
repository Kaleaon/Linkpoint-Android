package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AvatarMotionPose
import app.linkpoint.core.scene.AvatarPoseWorkspace
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Verifies backend-agnostic skeleton reset & undeform in [SharedAvatarPoseCoordinator]
 * shared identically by Filament (`AvatarRenderer`) and OpenGL ES (`GlesWorldRenderer`).
 */
class AvatarHealthSkeletonResetTest {

    @Test
    fun resetSkeletonAndUndeformClearsPoserJointOverridesAndAnimTracks() {
        val coordinator = SharedAvatarPoseCoordinator()
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val selfAvatar = SimObject(
            localId = 42L,
            fullId = selfId,
            parentId = 0L,
            pcode = PCode.AVATAR,
            position = Vec3(128f, 128f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.45f, 0.6f, 1.8f),
        )
        scene.putForTest(selfAvatar)

        // Apply poser overrides and seed initial pose
        coordinator.selfPoserOverrides = mapOf("mHead" to Quat.fromAxisAngle(Vec3(0f, 0f, 1f), 0.8f))
        coordinator.updatePoses(
            all = listOf(selfAvatar),
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
        )

        val st = coordinator.stateFor(42L)
        assertNotNull(st)
        st!!.animPlayer.syncActive(listOf(UUID.randomUUID()), nowSec = 1f)
        st.jointPosOverrides = mapOf("mHead" to Vec3(0f, 0f, 0.75f))
        st.motion = AvatarMotionPose.SIT
        val revBefore = st.poseRevision

        // Synchronous reset clears all overrides and restores rest bind pose
        coordinator.resetSkeletonAndUndeform(selfId)

        assertTrue(coordinator.selfPoserOverrides.isEmpty())
        assertTrue(st.animPlayer.trackIds().isEmpty())
        assertTrue(st.jointPosOverrides.isEmpty())
        assertEquals(AvatarMotionPose.STAND, st.motion)
        assertTrue(st.poseRevision > revBefore)

        val expected = AvatarRig.computePoseInto(AvatarPoseWorkspace(), avatarScaleZ = 1.8f)
        val expectedHead = expected.jointPosition("mHead")
        val actualHead = st.pose.jointPosition("mHead")
        assertEquals(expectedHead.x, actualHead.x, 1e-4f)
        assertEquals(expectedHead.y, actualHead.y, 1e-4f)
        assertEquals(expectedHead.z, actualHead.z, 1e-4f)
    }

    @Test
    fun requestSelfSkeletonResetExecutesOnNextUpdatePosesPass() {
        val coordinator = SharedAvatarPoseCoordinator()
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val selfAvatar = SimObject(
            localId = 77L,
            fullId = selfId,
            parentId = 0L,
            pcode = PCode.AVATAR,
            position = Vec3(64f, 64f, 22f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.45f, 0.6f, 1.75f),
        )
        scene.putForTest(selfAvatar)

        coordinator.selfPoserOverrides = mapOf("mChest" to Quat.fromAxisAngle(Vec3(1f, 0f, 0f), 0.6f))
        coordinator.updatePoses(
            all = listOf(selfAvatar),
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
        )
        val st = coordinator.stateFor(77L)!!
        st.animPlayer.syncActive(listOf(UUID.randomUUID()), nowSec = 1f)

        coordinator.requestSelfSkeletonReset(selfId)
        assertTrue("selfPoserOverrides cleared immediately", coordinator.selfPoserOverrides.isEmpty())

        coordinator.updatePoses(
            all = listOf(selfAvatar),
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_016_000_000L,
            ownAvatarId = selfId,
        )
        assertTrue("animPlayer tracks cleared on render-thread pass", st.animPlayer.trackIds().isEmpty())
        assertTrue("jointPosOverrides cleared on render-thread pass", st.jointPosOverrides.isEmpty())
    }
}
