package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AvatarSpatialOffset
import app.linkpoint.core.scene.BoneRotationDeg
import app.linkpoint.core.scene.LiveFacialOverride
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Behavioral tests for multi-avatar local posing and spatial alignment in
 * [SharedAvatarPoseCoordinator], verifying per-UUID overrides, voice lip-sync precedence,
 * [SharedAvatarPoseCoordinator.OwnerTransformCache] propagation to classic bodies and attachments,
 * and auto-pruning.
 */
class MultiAvatarPoseCoordinatorTest {

    private fun avatarObject(
        localId: Long,
        fullId: UUID,
        pos: Vec3 = Vec3(128f, 128f, 25f),
        rot: Quat = Quat.IDENTITY,
    ): SimObject = SimObject(
        localId = localId,
        fullId = fullId,
        parentId = 0L,
        pcode = PCode.AVATAR,
        position = pos,
        rotation = rot,
        scale = Vec3(0.45f, 0.6f, 1.8f),
    )

    @Test
    fun appliesBoneOverridesAndSpatialOffsetToNonSelfAvatarAndAttachmentsTogether() {
        val coordinator = SharedAvatarPoseCoordinator()
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val partnerId = UUID.randomUUID()
        val selfObj = avatarObject(localId = 10L, fullId = selfId, pos = Vec3(100f, 100f, 25f))
        val partnerObj = avatarObject(localId = 20L, fullId = partnerId, pos = Vec3(102f, 100f, 25f))
        val unriggedHat = SimObject(
            localId = 21L,
            fullId = UUID.randomUUID(),
            parentId = partnerObj.localId,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.2f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.3f, 0.3f, 0.2f),
        )
        scene.putForTest(selfObj)
        scene.putForTest(partnerObj)
        scene.putForTest(unriggedHat)

        // Baseline pass without offsets
        coordinator.updatePoses(scene = scene, dt = 0.016f, nowNanos = 1_000_000_000L, ownAvatarId = selfId)
        val partnerStateBefore = coordinator.stateFor(partnerObj.localId)
        assertNotNull(partnerStateBefore)
        val baselineHeadRot = partnerStateBefore!!.pose.jointRotation("mHead")
        val baselineRev = partnerStateBefore.poseRevision

        // Apply multi-avatar bone rotation + spatial offset to non-self partner
        val partnerHeadRot = BoneRotationDeg(pitchDeg = 35f, yawDeg = -20f, rollDeg = 10f).toQuat()
        coordinator.avatarPoserOverrides = mapOf(partnerId to mapOf("mHead" to partnerHeadRot))
        coordinator.avatarSpatialOffsets = mapOf(
            partnerId to AvatarSpatialOffset(deltaX = 1.25f, deltaY = -0.5f, deltaZ = 0.4f, yawDeg = 90f),
        )

        coordinator.updatePoses(scene = scene, dt = 0.016f, nowNanos = 1_016_000_000L, ownAvatarId = selfId)
        val partnerStateAfter = coordinator.stateFor(partnerObj.localId)!!
        assertTrue("Pose revision should advance when non-self poser override is applied", partnerStateAfter.poseRevision > baselineRev)

        val adjustedHeadRot = partnerStateAfter.pose.jointRotation("mHead")
        val headRotated = kotlin.math.abs(adjustedHeadRot.x - baselineHeadRot.x) > 1e-3f ||
            kotlin.math.abs(adjustedHeadRot.y - baselineHeadRot.y) > 1e-3f ||
            kotlin.math.abs(adjustedHeadRot.z - baselineHeadRot.z) > 1e-3f
        assertTrue("Partner mHead joint rotation should reflect poser override", headRotated)

        // Verify OwnerTransformCache applies the exact same spatial offset for classic body + attachments
        val cache = SharedAvatarPoseCoordinator.OwnerTransformCache()
        cache.beginFrame()
        val resolved = cache.resolve(
            ownerLocalId = partnerObj.localId,
            scene = scene,
            coordinator = coordinator,
            nowNanos = 1_016_000_000L,
        )
        assertNotNull(resolved)
        assertEquals(103.25f, resolved!!.worldPos.x, 1e-3f)
        assertEquals(99.5f, resolved.worldPos.y, 1e-3f)
        assertEquals(25.4f, resolved.worldPos.z, 1e-3f)

        // Self avatar remains unaffected by partner's spatial offset
        val selfResolved = cache.resolve(
            ownerLocalId = selfObj.localId,
            scene = scene,
            coordinator = coordinator,
            nowNanos = 1_016_000_000L,
        )!!
        assertEquals(100f, selfResolved.worldPos.x, 1e-3f)
        assertEquals(100f, selfResolved.worldPos.y, 1e-3f)
        assertEquals(25f, selfResolved.worldPos.z, 1e-3f)
    }

    @Test
    fun poserOverrideWinsOverVoiceLipSyncWhileKeepingLipSyncOnUnposedBones() {
        val coordinator = SharedAvatarPoseCoordinator()
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val partnerId = UUID.randomUUID()
        val partnerObj = avatarObject(localId = 30L, fullId = partnerId)
        scene.putForTest(partnerObj)

        val lipSyncJaw = Quat.fromAxisAngle(Vec3(0f, 1f, 0f), 0.35f)
        val lipSyncHead = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), 0.15f)
        val poserHead = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), -0.75f)

        // Pass 1: Lip-sync only on mFaceJaw and mHead
        coordinator.voiceLipSyncOverrides = mapOf(
            partnerId to LiveFacialOverride(rotations = mapOf("mFaceJaw" to lipSyncJaw, "mHead" to lipSyncHead)),
        )
        coordinator.updatePoses(scene = scene, dt = 0.016f, nowNanos = 1_000_000_000L, ownAvatarId = selfId)
        val st = coordinator.stateFor(partnerObj.localId)!!
        val headRotWithLipSyncOnly = st.pose.jointRotation("mHead")

        // Pass 2: Add poser override on mHead only — mHead should change to poserHead while mFaceJaw keeps lip-sync
        coordinator.avatarPoserOverrides = mapOf(
            partnerId to mapOf("mHead" to poserHead),
        )
        coordinator.updatePoses(scene = scene, dt = 0.016f, nowNanos = 1_016_000_000L, ownAvatarId = selfId)
        val headRotWithPoser = st.pose.jointRotation("mHead")
        val jawRotWithPoserAndLipSync = st.pose.jointRotation("mFaceJaw")

        val headChanged = kotlin.math.abs(headRotWithPoser.x - headRotWithLipSyncOnly.x) > 1e-3f ||
            kotlin.math.abs(headRotWithPoser.y - headRotWithLipSyncOnly.y) > 1e-3f ||
            kotlin.math.abs(headRotWithPoser.z - headRotWithLipSyncOnly.z) > 1e-3f
        assertTrue("Poser override must take precedence over voice lip-sync on mHead", headChanged)

        // Unposed mFaceJaw stays driven by lip-sync (compare against jaw rotation without lip-sync)
        coordinator.voiceLipSyncOverrides = emptyMap()
        coordinator.updatePoses(scene = scene, dt = 0.016f, nowNanos = 1_032_000_000L, ownAvatarId = selfId)
        val jawRotWithoutLipSync = st.pose.jointRotation("mFaceJaw")
        val lipSyncWasActive = kotlin.math.abs(jawRotWithPoserAndLipSync.x - jawRotWithoutLipSync.x) > 1e-3f ||
            kotlin.math.abs(jawRotWithPoserAndLipSync.y - jawRotWithoutLipSync.y) > 1e-3f ||
            kotlin.math.abs(jawRotWithPoserAndLipSync.z - jawRotWithoutLipSync.z) > 1e-3f
        assertTrue("Voice lip-sync must remain active on unposed mFaceJaw", lipSyncWasActive)
    }

    @Test
    fun selfTimelinePoseRemainsAuthoritativeOverStalePerAvatarEntry() {
        val coordinator = SharedAvatarPoseCoordinator()
        val reference = SharedAvatarPoseCoordinator()
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val obj = avatarObject(42L, selfId)
        scene.putForTest(obj)
        val current = BoneRotationDeg(pitchDeg = 15f, yawDeg = 5f, rollDeg = 0f).toQuat()
        val stale = BoneRotationDeg(pitchDeg = -35f, yawDeg = -10f, rollDeg = 8f).toQuat()
        coordinator.avatarPoserOverrides = mapOf(selfId to mapOf("mHead" to stale, "mChest" to stale))
        coordinator.selfPoserOverrides = mapOf("mHead" to current)
        reference.selfPoserOverrides = mapOf("mHead" to current)
        coordinator.updatePoses(scene = scene, dt = 0.016f, nowNanos = 1_000_000_000L, ownAvatarId = selfId)
        reference.updatePoses(scene = scene, dt = 0.016f, nowNanos = 1_000_000_000L, ownAvatarId = selfId)
        for (bone in listOf("mHead", "mChest")) {
            assertEquals(reference.stateFor(obj.localId)!!.pose.jointRotation(bone), coordinator.stateFor(obj.localId)!!.pose.jointRotation(bone))
        }
        coordinator.selfPoserOverrides = emptyMap()
        reference.selfPoserOverrides = emptyMap()
        coordinator.updatePoses(scene = scene, dt = 0.016f, nowNanos = 1_016_000_000L, ownAvatarId = selfId)
        reference.updatePoses(scene = scene, dt = 0.016f, nowNanos = 1_016_000_000L, ownAvatarId = selfId)
        assertEquals(reference.stateFor(obj.localId)!!.pose.jointRotation("mHead"), coordinator.stateFor(obj.localId)!!.pose.jointRotation("mHead"))
    }

    @Test
    fun prunesDepartedAvatarOverridesWhenAvatarLeavesScene() {
        val coordinator = SharedAvatarPoseCoordinator()
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val guestId = UUID.randomUUID()
        val selfObj = avatarObject(localId = 100L, fullId = selfId)
        val guestObj = avatarObject(localId = 200L, fullId = guestId)
        scene.putForTest(selfObj)
        scene.putForTest(guestObj)

        coordinator.avatarPoserOverrides = mapOf(
            selfId to mapOf("mHead" to Quat.fromAxisAngle(Vec3(0f, 0f, 1f), 0.4f)),
            guestId to mapOf("mHead" to Quat.fromAxisAngle(Vec3(0f, 0f, 1f), -0.4f)),
        )
        coordinator.avatarSpatialOffsets = mapOf(
            selfId to AvatarSpatialOffset(deltaX = 0.5f),
            guestId to AvatarSpatialOffset(deltaX = -0.5f),
        )

        coordinator.updatePoses(scene = scene, dt = 0.016f, nowNanos = 1_000_000_000L, ownAvatarId = selfId)
        assertTrue(coordinator.avatarPoserOverrides.containsKey(guestId))
        assertTrue(coordinator.avatarSpatialOffsets.containsKey(guestId))

        // Guest departs scene
        val _ = scene.removeObjectLocal(guestObj.localId)
        coordinator.updatePoses(scene = scene, dt = 0.016f, nowNanos = 1_016_000_000L, ownAvatarId = selfId)

        assertFalse("Departed guest poser overrides must be auto-pruned", coordinator.avatarPoserOverrides.containsKey(guestId))
        assertFalse("Departed guest spatial offsets must be auto-pruned", coordinator.avatarSpatialOffsets.containsKey(guestId))
        assertTrue("Present self avatar overrides must remain intact", coordinator.avatarPoserOverrides.containsKey(selfId))
        assertTrue("Present self avatar spatial offsets must remain intact", coordinator.avatarSpatialOffsets.containsKey(selfId))
    }
}
