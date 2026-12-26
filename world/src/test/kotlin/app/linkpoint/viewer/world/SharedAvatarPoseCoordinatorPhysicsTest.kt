package app.linkpoint.viewer.world

import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.abs

class SharedAvatarPoseCoordinatorPhysicsTest {

    private fun activeFemalePhysicsParams(): ByteArray {
        val params = VisualParams.defaultParams()
        params[VisualParams.IDX_MALE] = 0
        for (spec in VisualParams.slidersFor(WearableType.PHYSICS)) {
            val _ = VisualParams.writeSlider(params, spec, 0.85f).copyInto(params)
        }
        return params
    }

    @Test
    fun coordinatorDrivesCollisionVolumesAndRestoresStaticPoseWhenDisabled() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val av = SimObject(localId = 10L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 128f, 25f))
        scene.putForTest(av)
        val _ = scene.applyAvatarAppearance(
            avatarId = selfId,
            textureEntryBytes = ByteArray(0),
            visualParams = activeFemalePhysicsParams(),
            appearanceVersion = 1,
            cofVersion = 1,
        )

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.avatarPhysicsDetail = 1.0f
        val staticRef = SharedAvatarPoseCoordinator()
        staticRef.avatarPhysicsDetail = 0.0f

        val cam = Vec3(128f, 124f, 25.5f)
        var nowNs = 1_000_000_000L
        coordinator.updatePoses(listOf(av), scene, 1f / 60f, nowNs, ownAvatarId = selfId, cameraPos = cam)
        staticRef.updatePoses(listOf(av), scene, 1f / 60f, nowNs, ownAvatarId = selfId, cameraPos = cam)

        // Move avatar vertically over several frames to generate chest acceleration
        var maxDelta = 0f
        for (frame in 1..6) {
            nowNs += 20_000_000L
            val moved = av.copy(
                position = Vec3(128f, 128f, 25f + frame * 0.08f),
                velocity = Vec3(0f, 0f, 3.0f),
            )
            scene.putForTest(moved)
            coordinator.updatePoses(listOf(moved), scene, 1f / 60f, nowNs, ownAvatarId = selfId, cameraPos = cam)
            staticRef.updatePoses(listOf(moved), scene, 1f / 60f, nowNs, ownAvatarId = selfId, cameraPos = cam)
            val curPecZ = coordinator.poseFor(10L)!!.jointPosition("LEFT_PEC").z
            val refPecZ = staticRef.poseFor(10L)!!.jointPosition("LEFT_PEC").z
            maxDelta = maxOf(maxDelta, abs(curPecZ - refPecZ))
        }
        assertTrue("Moving avatar with active physics should displace LEFT_PEC vs static ref (delta=$maxDelta)", maxDelta > 1e-4f)

        // Setting detail to 0% disables solver and restores exact static collision-volume position
        coordinator.avatarPhysicsDetail = 0f
        nowNs += 120_000_000L
        val stationary = av.copy(position = Vec3(128f, 128f, 25.48f), velocity = Vec3.ZERO)
        scene.putForTest(stationary)
        coordinator.updatePoses(listOf(stationary), scene, 1f / 60f, nowNs, ownAvatarId = selfId, cameraPos = cam)
        staticRef.updatePoses(listOf(stationary), scene, 1f / 60f, nowNs, ownAvatarId = selfId, cameraPos = cam)
        val disabledPecZ = coordinator.poseFor(10L)!!.jointPosition("LEFT_PEC").z
        val refDisabledPecZ = staticRef.poseFor(10L)!!.jointPosition("LEFT_PEC").z
        assertEquals(refDisabledPecZ, disabledPecZ, 1e-5f)
    }

    @Test
    fun effectivePhysicsDetailScalesForThermalBatterySaverAndRemoteDistanceLod() {
        // 0% always disables
        assertEquals(
            0f,
            SharedAvatarPoseCoordinator.resolveEffectiveAvatarPhysicsDetail(
                baseDetail = 0f,
                isSelf = true,
                batterySaverEnabled = false,
                governorTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                camDistSq = 4f,
                hasCamera = true,
            ),
            1e-6f,
        )

        // Self full detail
        assertEquals(
            1f,
            SharedAvatarPoseCoordinator.resolveEffectiveAvatarPhysicsDetail(
                baseDetail = 1f,
                isSelf = true,
                batterySaverEnabled = false,
                governorTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                camDistSq = 100f,
                hasCamera = true,
            ),
            1e-6f,
        )

        // Battery saver / thermal CONSERVE scales down self to 50% and disables remote
        assertEquals(
            0.5f,
            SharedAvatarPoseCoordinator.resolveEffectiveAvatarPhysicsDetail(
                baseDetail = 1f,
                isSelf = true,
                batterySaverEnabled = true,
                governorTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                camDistSq = 4f,
                hasCamera = true,
            ),
            1e-6f,
        )
        assertEquals(
            0f,
            SharedAvatarPoseCoordinator.resolveEffectiveAvatarPhysicsDetail(
                baseDetail = 1f,
                isSelf = false,
                batterySaverEnabled = false,
                governorTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                camDistSq = 4f,
                hasCamera = true,
            ),
            1e-6f,
        )

        // Remote distance LOD: near (< 12m) stays full, mid (18m) fades, far (>= 24m) is 0
        val nearRemote = SharedAvatarPoseCoordinator.resolveEffectiveAvatarPhysicsDetail(
            baseDetail = 1f,
            isSelf = false,
            batterySaverEnabled = false,
            governorTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            camDistSq = 8f * 8f,
            hasCamera = true,
        )
        val midRemote = SharedAvatarPoseCoordinator.resolveEffectiveAvatarPhysicsDetail(
            baseDetail = 1f,
            isSelf = false,
            batterySaverEnabled = false,
            governorTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            camDistSq = 18f * 18f,
            hasCamera = true,
        )
        val farRemote = SharedAvatarPoseCoordinator.resolveEffectiveAvatarPhysicsDetail(
            baseDetail = 1f,
            isSelf = false,
            batterySaverEnabled = false,
            governorTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            camDistSq = 25f * 25f,
            hasCamera = true,
        )
        assertEquals(1f, nearRemote, 1e-6f)
        assertTrue("Mid-range remote physics should fade ($midRemote)", midRemote in 0.1f..0.9f)
        assertEquals(0f, farRemote, 1e-6f)
    }

    @Test
    fun jellyDolledRemoteAvatarSkipsPhysicsUpdates() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val remoteId = UUID.randomUUID()
        val remote = SimObject(localId = 20L, fullId = remoteId, pcode = PCode.AVATAR, position = Vec3(128f, 130f, 25f))
        scene.putForTest(remote)
        val _ = scene.applyAvatarAppearance(
            avatarId = remoteId,
            textureEntryBytes = ByteArray(0),
            visualParams = activeFemalePhysicsParams(),
            appearanceVersion = 1,
            cofVersion = 1,
        )

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.avatarPhysicsDetail = 1.0f
        coordinator.avatarOverrides = mapOf(remoteId to AvatarRenderOverride.ALWAYS_JELLYDOLL)

        val cam = Vec3(128f, 126f, 25.5f)
        var nowNs = 1_000_000_000L
        coordinator.updatePoses(listOf(remote), scene, 1f / 60f, nowNs, ownAvatarId = selfId, cameraPos = cam)
        val initialPecZ = coordinator.poseFor(20L)!!.jointPosition("LEFT_PEC").z

        nowNs += 300_000_000L
        val moved = remote.copy(position = Vec3(128f, 130f, 25.3f), velocity = Vec3(0f, 0f, 3.0f))
        scene.putForTest(moved)
        coordinator.updatePoses(listOf(moved), scene, 1f / 60f, nowNs, ownAvatarId = selfId, cameraPos = cam)
        assertTrue(coordinator.isJellyDolled(20L))
        val afterPecZ = coordinator.poseFor(20L)!!.jointPosition("LEFT_PEC").z
        assertEquals(initialPecZ, afterPecZ, 1e-5f)
    }
}
