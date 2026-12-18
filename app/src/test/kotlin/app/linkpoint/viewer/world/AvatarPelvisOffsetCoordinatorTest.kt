package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Behavioral verification for unscaled `pelvis_offset` aggregation, pelvis-only skin forwarding,
 * Animesh isolation, eye-height alignment, and skeleton reset in [SharedAvatarPoseCoordinator].
 */
class AvatarPelvisOffsetCoordinatorTest {

    private fun identity4(): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )

    private fun pelvisOnlySkin(pelvisOffset: Float?): LlMesh.MeshSkin = LlMesh.MeshSkin(
        jointNames = listOf("mPelvis", "mChest", "mHead"),
        bindShape = identity4(),
        inverseBind = listOf(identity4(), identity4(), identity4()),
        altInverseBind = null,
        pelvisOffset = pelvisOffset,
    )

    @Test
    fun updateJointOverridesAppliesPelvisOnlySkinToAvatarPoseEyeOffsetAndResetClearsIt() {
        val scene = SceneStore()
        val coordinator = SharedAvatarPoseCoordinator()
        val selfId = UUID.randomUUID()
        val tallScaleZ = 2.4f
        val avatar = SimObject(
            localId = 10L,
            fullId = selfId,
            parentId = 0L,
            pcode = PCode.AVATAR,
            position = Vec3(128f, 128f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.45f, 0.6f, tallScaleZ),
        )
        scene.putForTest(avatar)

        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
        )
        val st = coordinator.stateFor(avatar.localId)!!
        val baselinePelvisZ = st.pose.pelvisZ
        val baselineEyeZ = coordinator.eyeOffsetZ(avatar, scene)
        val baselineAttachZ = st.pose.attachmentTransform(2).first.z
        assertFalse(st.overridesDirty)

        // Pelvis-only skin (altInverseBind == null, pelvisOffset = 0.10f) passes the shared predicate.
        val heelsSkin = pelvisOnlySkin(0.10f)
        val plainSkin = pelvisOnlySkin(null)
        assertTrue("Pelvis-only skin must pass hasSkeletonOverrides", heelsSkin.hasSkeletonOverrides)
        assertFalse("Skin with neither altInverseBind nor pelvisOffset must be skipped", plainSkin.hasSkeletonOverrides)

        val forwardedSkins = listOf(heelsSkin, plainSkin).filter { it.hasSkeletonOverrides }
        coordinator.updateJointOverrides(
            avatarSkins = mapOf(avatar.localId to forwardedSkins),
            animeshSkins = emptyMap(),
        )
        assertTrue("Changing pelvisOffsetZ must mark overridesDirty", st.overridesDirty)
        assertEquals(0.10f, st.pelvisOffsetZ, 1e-6f)

        // Next pose pass consumes overridesDirty immediately even within idle cadence.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_016_000_000L,
            ownAvatarId = selfId,
        )
        assertFalse(st.overridesDirty)
        assertEquals(
            "Tall avatar pelvisZ must shift by exact unscaled 0.10m",
            baselinePelvisZ + 0.10f,
            st.pose.pelvisZ,
            1e-5f,
        )
        assertEquals(
            "Tall avatar eyeOffsetZ must shift by exact unscaled 0.10m",
            baselineEyeZ + 0.10f,
            coordinator.eyeOffsetZ(avatar, scene),
            1e-5f,
        )
        assertEquals(
            "Rigid attachment must share exact unscaled 0.10m shift",
            baselineAttachZ + 0.10f,
            st.pose.attachmentTransform(2).first.z,
            1e-5f,
        )

        // Tiny delta within 1e-4f does not spuriously dirty the state.
        coordinator.updateJointOverrides(
            avatarSkins = mapOf(avatar.localId to listOf(pelvisOnlySkin(0.10005f))),
            animeshSkins = emptyMap(),
        )
        assertFalse("Sub-epsilon pelvisOffset delta must not dirty state", st.overridesDirty)

        // Reset skeleton & undeform clears pelvisOffsetZ and restores baseline pose & eye height.
        coordinator.resetSkeletonAndUndeform(selfId)
        assertEquals(0f, st.pelvisOffsetZ, 1e-6f)
        assertEquals(baselinePelvisZ, st.pose.pelvisZ, 1e-5f)
        assertEquals(baselineEyeZ, coordinator.eyeOffsetZ(avatar, scene), 1e-5f)
    }

    @Test
    fun detachingPelvisOnlySkinRestoresBaselineAndAnimeshPelvisOffsetStaysIsolated() {
        val scene = SceneStore()
        val coordinator = SharedAvatarPoseCoordinator()
        val avatarId = UUID.randomUUID()
        val avatar = SimObject(
            localId = 20L,
            fullId = avatarId,
            pcode = PCode.AVATAR,
            position = Vec3(128f, 128f, 25f),
            scale = Vec3(0.45f, 0.6f, 1.2f),
        )
        val animeshRoot = SimObject(
            localId = 21L,
            fullId = UUID.randomUUID(),
            parentId = 20L,
            attachmentPoint = 4,
            pcode = PCode.PRIM,
            isAnimesh = true,
            sculpt = SculptInfo(UUID.randomUUID(), type = 5),
        )
        scene.putForTest(avatar)
        scene.putForTest(animeshRoot)

        coordinator.updatePoses(scene = scene, dt = 0.016f, nowNanos = 1_000_000_000L, ownAvatarId = avatarId)
        val avState = coordinator.stateFor(avatar.localId)!!
        val petState = coordinator.animeshStateFor(animeshRoot.localId)!!
        val avBaselineZ = avState.pose.pelvisZ

        // Apply pelvis-only skin to Animesh only; avatar remains unshifted.
        val petSkin = pelvisOnlySkin(0.18f)
        assertTrue(petSkin.hasSkeletonOverrides)
        coordinator.updateJointOverrides(
            avatarSkins = emptyMap(),
            animeshSkins = mapOf(animeshRoot.localId to listOf(petSkin)),
        )
        assertTrue(petState.overridesDirty)
        assertFalse(avState.overridesDirty)

        coordinator.updatePoses(scene = scene, dt = 0.016f, nowNanos = 1_016_000_000L, ownAvatarId = avatarId)
        assertEquals(0.18f, petState.pose.pelvisZ, 1e-5f)
        assertEquals(avBaselineZ, avState.pose.pelvisZ, 1e-5f)

        // Detach Animesh skin -> overridesDirty set and pelvisZ returns to 0f.
        coordinator.updateJointOverrides(avatarSkins = emptyMap(), animeshSkins = emptyMap())
        assertTrue(petState.overridesDirty)
        coordinator.updatePoses(scene = scene, dt = 0.016f, nowNanos = 1_032_000_000L, ownAvatarId = avatarId)
        assertEquals(0f, petState.pose.pelvisZ, 1e-6f)
        assertEquals(AvatarRig.eyeOffsetZ(1.2f), coordinator.eyeOffsetZ(avatar, scene), 1e-5f)
    }
}
