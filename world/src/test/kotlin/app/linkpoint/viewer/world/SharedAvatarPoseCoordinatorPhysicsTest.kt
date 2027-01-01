package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.scene.AvatarPhysicsSolver
import app.linkpoint.core.scene.AvatarPoseWorkspace
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun constrainedDeviceTierEnforcesZeroPhysicsDetailAndClearsOffsetsWithoutMutatingSetting() {
        // CONSTRAINED returns 0f for both self and remote regardless of baseDetail or BALANCED/FULL budget tier.
        for (isSelf in listOf(true, false)) {
            for (tier in listOf(AdaptiveFrameGovernor.BudgetTier.FULL, AdaptiveFrameGovernor.BudgetTier.BALANCED)) {
                assertEquals(
                    0f,
                    SharedAvatarPoseCoordinator.resolveEffectiveAvatarPhysicsDetail(
                        baseDetail = 1.0f,
                        isSelf = isSelf,
                        batterySaverEnabled = false,
                        governorTier = tier,
                        camDistSq = 4f,
                        hasCamera = true,
                        deviceTier = DeviceTier.CONSTRAINED,
                    ),
                    1e-6f,
                )
            }
        }

        // Runtime downgrade into DeviceTier.CONSTRAINED clears offsets and restores static pose without mutating avatarPhysicsDetail.
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val av = SimObject(localId = 30L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 128f, 25f))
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
        coordinator.updatePoses(listOf(av), scene, 1f / 60f, nowNs, ownAvatarId = selfId, cameraPos = cam, deviceTier = DeviceTier.STANDARD)
        staticRef.updatePoses(listOf(av), scene, 1f / 60f, nowNs, ownAvatarId = selfId, cameraPos = cam, deviceTier = DeviceTier.STANDARD)

        // Move avatar so physics offsets become active on STANDARD tier.
        for (frame in 1..4) {
            nowNs += 20_000_000L
            val moved = av.copy(position = Vec3(128f, 128f, 25f + frame * 0.08f), velocity = Vec3(0f, 0f, 3.0f))
            scene.putForTest(moved)
            coordinator.updatePoses(listOf(moved), scene, 1f / 60f, nowNs, ownAvatarId = selfId, cameraPos = cam, deviceTier = DeviceTier.STANDARD)
            staticRef.updatePoses(listOf(moved), scene, 1f / 60f, nowNs, ownAvatarId = selfId, cameraPos = cam, deviceTier = DeviceTier.STANDARD)
        }
        assertTrue("Expected active physics offsets before CONSTRAINED downgrade", coordinator.stateFor(30L)!!.poseWorkspace.hasPhysicsOffsets)

        // Downgrade to CONSTRAINED under BALANCED budget (within 5ms, i.e. before next skin cadence).
        val revBefore = coordinator.stateFor(30L)!!.poseRevision
        nowNs += 5_000_000L
        val stationary = av.copy(position = Vec3(128f, 128f, 25.32f), velocity = Vec3.ZERO)
        scene.putForTest(stationary)
        coordinator.updatePoses(
            all = listOf(stationary),
            scene = scene,
            dt = 0.005f,
            nowNanos = nowNs,
            ownAvatarId = selfId,
            cameraPos = cam,
            governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        staticRef.updatePoses(
            all = listOf(stationary),
            scene = scene,
            dt = 0.005f,
            nowNanos = nowNs,
            ownAvatarId = selfId,
            cameraPos = cam,
            governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertEquals("Transitioning into CONSTRAINED must not mutate persisted avatarPhysicsDetail", 1.0f, coordinator.avatarPhysicsDetail, 1e-6f)
        assertFalse("CONSTRAINED must clear workspace physics offsets", coordinator.stateFor(30L)!!.poseWorkspace.hasPhysicsOffsets)
        assertEquals("Transitioning into CONSTRAINED must refresh pose immediately", revBefore + 1L, coordinator.stateFor(30L)!!.poseRevision)

        // Advance past idle cadence so staticRef also recomputes at the identical phaseSeconds.
        nowNs += 120_000_000L
        coordinator.updatePoses(
            all = listOf(stationary),
            scene = scene,
            dt = 0.120f,
            nowNanos = nowNs,
            ownAvatarId = selfId,
            cameraPos = cam,
            governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        staticRef.updatePoses(
            all = listOf(stationary),
            scene = scene,
            dt = 0.120f,
            nowNanos = nowNs,
            ownAvatarId = selfId,
            cameraPos = cam,
            governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertEquals(
            staticRef.poseFor(30L)!!.jointPosition("LEFT_PEC").z,
            coordinator.poseFor(30L)!!.jointPosition("LEFT_PEC").z,
            1e-5f,
        )
    }

    @Test
    fun activePhysicsObeysSkinningCadenceUnderBalancedConserveBatterySaverAndDistanceLod() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val nearRemoteId = UUID.randomUUID()
        val midRemoteId = UUID.randomUUID()
        val selfAv = SimObject(
            localId = 40L,
            fullId = selfId,
            pcode = PCode.AVATAR,
            position = Vec3(128f, 128f, 25f),
            velocity = Vec3(0f, 1.5f, 0f),
            motionTimestampNanos = 1L,
        )
        val nearRemote = SimObject(
            localId = 41L,
            fullId = nearRemoteId,
            pcode = PCode.AVATAR,
            position = Vec3(128f, 136f, 25f), // 8m from camera
            velocity = Vec3(0f, 1.5f, 0f),
            motionTimestampNanos = 1L,
        )
        val midRemote = SimObject(
            localId = 42L,
            fullId = midRemoteId,
            pcode = PCode.AVATAR,
            position = Vec3(128f, 146f, 25f), // 18m from camera (> 16m mid cadence)
            velocity = Vec3(0f, 1.5f, 0f),
            motionTimestampNanos = 1L,
        )
        scene.putForTest(selfAv)
        scene.putForTest(nearRemote)
        scene.putForTest(midRemote)
        val physicsParams = activeFemalePhysicsParams()
        for (id in listOf(selfId, nearRemoteId, midRemoteId)) {
            val _ = scene.applyAvatarAppearance(
                avatarId = id,
                textureEntryBytes = ByteArray(0),
                visualParams = physicsParams,
                appearanceVersion = 1,
                cofVersion = 1,
            )
        }

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.avatarPhysicsDetail = 1.0f
        val cam = Vec3(128f, 128f, 25f)
        var nowNs = 1_000_000_000L

        // Initial frame: all avatars initialize at poseRevision == 1L.
        coordinator.updatePoses(
            scene = scene,
            dt = 1f / 60f,
            nowNanos = nowNs,
            ownAvatarId = selfId,
            cameraPos = cam,
            governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
        )
        assertEquals(1L, coordinator.stateFor(40L)!!.poseRevision)
        assertEquals(1L, coordinator.stateFor(41L)!!.poseRevision)
        assertEquals(1L, coordinator.stateFor(42L)!!.poseRevision)

        // Under BALANCED (2x): near remote cadence is 66ms, mid remote (>16m) cadence is 132ms.
        // At +40ms, neither remote avatar should recompute even though physics is active.
        nowNs += 40_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.040f,
            nowNanos = nowNs,
            ownAvatarId = selfId,
            cameraPos = cam,
            governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
        )
        assertEquals("Near remote with active physics must stay throttled at 40ms under BALANCED (66ms)", 1L, coordinator.stateFor(41L)!!.poseRevision)
        assertEquals("Mid remote with active physics must stay throttled at 40ms under BALANCED (132ms)", 1L, coordinator.stateFor(42L)!!.poseRevision)

        // At +70ms total: near remote crosses 66ms cadence and updates once; mid remote stays throttled (< 132ms).
        nowNs += 30_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.030f,
            nowNanos = nowNs,
            ownAvatarId = selfId,
            cameraPos = cam,
            governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
        )
        assertEquals("Near remote should update once at 70ms under BALANCED", 2L, coordinator.stateFor(41L)!!.poseRevision)
        assertTrue("Near remote should have active physics offsets after cadence step", coordinator.stateFor(41L)!!.poseWorkspace.hasPhysicsOffsets)
        assertEquals("Mid remote must remain throttled at 70ms under BALANCED (132ms)", 1L, coordinator.stateFor(42L)!!.poseRevision)

        // Under Battery Saver: self avatar active physics obeys 33ms self battery-saver cadence (not 16ms).
        val selfRevBeforeSaver = coordinator.stateFor(40L)!!.poseRevision
        nowNs += 20_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.020f,
            nowNanos = nowNs,
            ownAvatarId = selfId,
            cameraPos = cam,
            batterySaverEnabled = true,
            governorTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        )
        assertEquals("Self avatar with active physics must obey 33ms cadence under Battery Saver", selfRevBeforeSaver, coordinator.stateFor(40L)!!.poseRevision)

        nowNs += 15_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.015f,
            nowNanos = nowNs,
            ownAvatarId = selfId,
            cameraPos = cam,
            batterySaverEnabled = true,
            governorTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        )
        assertEquals("Self avatar should update once after crossing 33ms Battery Saver cadence", selfRevBeforeSaver + 1L, coordinator.stateFor(40L)!!.poseRevision)
        assertTrue("Self avatar should retain active physics under Battery Saver", coordinator.stateFor(40L)!!.poseWorkspace.hasPhysicsOffsets)

        // Exiting physics range (> 24m) clears remote physics offsets cleanly.
        nowNs += 200_000_000L
        val farRemote = nearRemote.copy(position = Vec3(128f, 160f, 25f)) // 32m > 24m
        scene.putForTest(farRemote)
        coordinator.updatePoses(
            scene = scene,
            dt = 0.200f,
            nowNanos = nowNs,
            ownAvatarId = selfId,
            cameraPos = cam,
            batterySaverEnabled = false,
            governorTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        )
        assertFalse("Remote avatar exiting physics range must clear physics offsets", coordinator.stateFor(41L)!!.poseWorkspace.hasPhysicsOffsets)
    }

    @Test
    fun stationaryAvatarWithGravityRetainsStaticOffsetWithoutForcingOutOfCadenceRevisions() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val remoteId = UUID.randomUUID()
        val remote = SimObject(localId = 50L, fullId = remoteId, pcode = PCode.AVATAR, position = Vec3(128f, 134f, 25f))
        scene.putForTest(remote)
        val params = VisualParams.defaultParams()
        params[VisualParams.IDX_MALE] = 0
        for (spec in VisualParams.slidersFor(WearableType.PHYSICS)) {
            val v = when {
                spec.label.contains("Gravity") -> 0.80f
                spec.label.contains("Damping") -> 0.75f
                spec.label.contains("Spring") -> 0.50f
                spec.label.contains("Mass") -> 0.35f
                spec.label.contains("Max Effect") -> 0.90f
                else -> 0.50f
            }
            val _ = VisualParams.writeSlider(params, spec, v).copyInto(params)
        }
        val _ = scene.applyAvatarAppearance(
            avatarId = remoteId,
            textureEntryBytes = ByteArray(0),
            visualParams = params,
            appearanceVersion = 1,
            cofVersion = 1,
        )

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.avatarPhysicsDetail = 1.0f
        val staticRef = SharedAvatarPoseCoordinator()
        staticRef.avatarPhysicsDetail = 0.0f

        val cam = Vec3(128f, 128f, 25f)
        var nowNs = 1_000_000_000L

        // Step across several idle BALANCED cadence ticks (200ms each) so gravity settles.
        repeat(20) { step ->
            if (step > 0) {
                nowNs += 200_000_000L
            }
            coordinator.updatePoses(
                scene = scene,
                dt = 0.200f,
                nowNanos = nowNs,
                ownAvatarId = selfId,
                cameraPos = cam,
                governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            )
            staticRef.updatePoses(
                scene = scene,
                dt = 0.200f,
                nowNanos = nowNs,
                ownAvatarId = selfId,
                cameraPos = cam,
                governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            )
        }

        val state = coordinator.stateFor(50L)!!
        assertTrue("Settled gravity-loaded avatar must retain static workspace offsets", state.poseWorkspace.hasPhysicsOffsets)
        val settledPecZ = coordinator.poseFor(50L)!!.jointPosition("LEFT_PEC").z
        val staticPecZ = staticRef.poseFor(50L)!!.jointPosition("LEFT_PEC").z
        assertTrue("Settled gravity-loaded LEFT_PEC should sit below static neutral ($settledPecZ vs $staticPecZ)", settledPecZ < staticPecZ - 1e-4f)

        // Advance multiple 16ms render frames inside the 200ms idle cadence window: poseRevision must not increment.
        val settledRev = state.poseRevision
        repeat(10) {
            nowNs += 16_000_000L
            coordinator.updatePoses(
                scene = scene,
                dt = 0.016f,
                nowNanos = nowNs,
                ownAvatarId = selfId,
                cameraPos = cam,
                governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            )
            assertEquals("Stationary gravity-loaded avatar must not force out-of-cadence poseRevision increments", settledRev, state.poseRevision)
            assertEquals("Static gravity silhouette must be preserved while resting", settledPecZ, coordinator.poseFor(50L)!!.jointPosition("LEFT_PEC").z, 1e-6f)
        }
    }

    @Test
    fun solverDetectsStaticGravityRestEquilibriumAndReportsOutputChanges() {
        val params = VisualParams.defaultParams()
        params[VisualParams.IDX_MALE] = 0
        for (spec in VisualParams.slidersFor(WearableType.PHYSICS)) {
            val v = when {
                spec.label.contains("Gravity") -> 0.70f
                spec.label.contains("Damping") -> 0.70f
                spec.label.contains("Spring") -> 0.50f
                spec.label.contains("Mass") -> 0.35f
                spec.label.contains("Max Effect") -> 0.90f
                else -> 0.50f
            }
            val _ = VisualParams.writeSlider(params, spec, v).copyInto(params)
        }
        val profile = VisualParams.decode(params).physicsProfile
        val solver = AvatarPhysicsSolver()
        val ws = AvatarPoseWorkspace()

        repeat(240) {
            val _ = solver.stepInto(
                profile = profile,
                dtSeconds = 1f / 60f,
                effectiveDetail = 1f,
                chestPosX = 10f,
                chestPosY = 10f,
                chestPosZ = 20.4f,
                chestRotX = 0f,
                chestRotY = 0f,
                chestRotZ = 0f,
                chestRotW = 1f,
                pelvisPosX = 10f,
                pelvisPosY = 10f,
                pelvisPosZ = 20f,
                pelvisRotX = 0f,
                pelvisRotY = 0f,
                pelvisRotZ = 0f,
                pelvisRotW = 1f,
                workspace = ws,
            )
        }
        assertFalse("Stationary gravity-loaded solver must settle to rest equilibrium", solver.hasActiveMotion())
        assertTrue("Workspace must retain static gravity offsets", ws.hasPhysicsOffsets)
        val settledBounce = solver.channelOutput(AvatarPhysicsSolver.CHANNEL_BREAST_BOUNCE)
        assertTrue("Expected non-zero static gravity sag (got $settledBounce)", settledBounce < -1e-4f)

        val _ = solver.stepInto(
            profile = profile,
            dtSeconds = 1f / 60f,
            effectiveDetail = 1f,
            chestPosX = 10f,
            chestPosY = 10f,
            chestPosZ = 20.4f,
            chestRotX = 0f,
            chestRotY = 0f,
            chestRotZ = 0f,
            chestRotW = 1f,
            pelvisPosX = 10f,
            pelvisPosY = 10f,
            pelvisPosZ = 20f,
            pelvisRotX = 0f,
            pelvisRotY = 0f,
            pelvisRotZ = 0f,
            pelvisRotW = 1f,
            workspace = ws,
        )
        assertFalse("Resting equilibrium step must report no output change", solver.lastStepChangedOutputs)
        assertEquals(settledBounce, solver.channelOutput(AvatarPhysicsSolver.CHANNEL_BREAST_BOUNCE), 1e-6f)

        val _ = solver.stepInto(
            profile = profile,
            dtSeconds = 1f / 60f,
            effectiveDetail = 1f,
            chestPosX = 10f,
            chestPosY = 10f,
            chestPosZ = 20.52f,
            chestRotX = 0f,
            chestRotY = 0f,
            chestRotZ = 0f,
            chestRotW = 1f,
            pelvisPosX = 10f,
            pelvisPosY = 10f,
            pelvisPosZ = 20.12f,
            pelvisRotX = 0f,
            pelvisRotY = 0f,
            pelvisRotZ = 0f,
            pelvisRotW = 1f,
            workspace = ws,
        )
        assertTrue("Moving avatar must wake solver from rest equilibrium", solver.hasActiveMotion())
        assertTrue("Moving avatar must report changed outputs", solver.lastStepChangedOutputs)
    }

    @Test
    fun effectivePhysicsDetailRespectsGovernorDegradationPriorityAcrossTiers() {
        // Under BALANCED + PROTECT_AVATARS: full detail for both self and near remote avatars.
        assertEquals(
            1.0f,
            SharedAvatarPoseCoordinator.resolveEffectiveAvatarPhysicsDetail(
                baseDetail = 1.0f,
                isSelf = true,
                batterySaverEnabled = false,
                governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                camDistSq = 4f,
                hasCamera = true,
                degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
            ),
            1e-6f,
        )
        assertEquals(
            1.0f,
            SharedAvatarPoseCoordinator.resolveEffectiveAvatarPhysicsDetail(
                baseDetail = 1.0f,
                isSelf = false,
                batterySaverEnabled = false,
                governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                camDistSq = 4f,
                hasCamera = true,
                degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
            ),
            1e-6f,
        )

        // Under BALANCED: PROTECT_WORLD scales more tightly than BALANCED for self and near remote.
        val balancedSelf = SharedAvatarPoseCoordinator.resolveEffectiveAvatarPhysicsDetail(
            baseDetail = 1.0f,
            isSelf = true,
            batterySaverEnabled = false,
            governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            camDistSq = 4f,
            hasCamera = true,
            degradationPriority = GovernorDegradationPriority.BALANCED,
        )
        val protectWorldSelf = SharedAvatarPoseCoordinator.resolveEffectiveAvatarPhysicsDetail(
            baseDetail = 1.0f,
            isSelf = true,
            batterySaverEnabled = false,
            governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            camDistSq = 4f,
            hasCamera = true,
            degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
        )
        val balancedRemote = SharedAvatarPoseCoordinator.resolveEffectiveAvatarPhysicsDetail(
            baseDetail = 1.0f,
            isSelf = false,
            batterySaverEnabled = false,
            governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            camDistSq = 4f,
            hasCamera = true,
            degradationPriority = GovernorDegradationPriority.BALANCED,
        )
        val protectWorldRemote = SharedAvatarPoseCoordinator.resolveEffectiveAvatarPhysicsDetail(
            baseDetail = 1.0f,
            isSelf = false,
            batterySaverEnabled = false,
            governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            camDistSq = 4f,
            hasCamera = true,
            degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
        )
        assertEquals(0.85f, balancedSelf, 1e-6f)
        assertTrue("PROTECT_WORLD self ($protectWorldSelf) must be < BALANCED self ($balancedSelf)", protectWorldSelf < balancedSelf)
        assertEquals(0.75f, balancedRemote, 1e-6f)
        assertTrue("PROTECT_WORLD remote ($protectWorldRemote) must be < BALANCED remote ($balancedRemote)", protectWorldRemote < balancedRemote)

        // Under CONSERVE: PROTECT_AVATARS > BALANCED > PROTECT_WORLD for self; remote stays 0f.
        val conserveProtectAvatars = SharedAvatarPoseCoordinator.resolveEffectiveAvatarPhysicsDetail(
            baseDetail = 1.0f,
            isSelf = true,
            batterySaverEnabled = false,
            governorTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            camDistSq = 4f,
            hasCamera = true,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )
        val conserveBalanced = SharedAvatarPoseCoordinator.resolveEffectiveAvatarPhysicsDetail(
            baseDetail = 1.0f,
            isSelf = true,
            batterySaverEnabled = false,
            governorTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            camDistSq = 4f,
            hasCamera = true,
            degradationPriority = GovernorDegradationPriority.BALANCED,
        )
        val conserveProtectWorld = SharedAvatarPoseCoordinator.resolveEffectiveAvatarPhysicsDetail(
            baseDetail = 1.0f,
            isSelf = true,
            batterySaverEnabled = false,
            governorTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            camDistSq = 4f,
            hasCamera = true,
            degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
        )
        assertTrue(conserveProtectAvatars > conserveBalanced)
        assertTrue(conserveBalanced > conserveProtectWorld)
        assertEquals(
            0f,
            SharedAvatarPoseCoordinator.resolveEffectiveAvatarPhysicsDetail(
                baseDetail = 1.0f,
                isSelf = false,
                batterySaverEnabled = false,
                governorTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                camDistSq = 4f,
                hasCamera = true,
                degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
            ),
            1e-6f,
        )

        // DeviceTier.CONSTRAINED stays hard-capped at 0f even under PROTECT_AVATARS.
        assertEquals(
            0f,
            SharedAvatarPoseCoordinator.resolveEffectiveAvatarPhysicsDetail(
                baseDetail = 1.0f,
                isSelf = true,
                batterySaverEnabled = false,
                governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                camDistSq = 4f,
                hasCamera = true,
                deviceTier = DeviceTier.CONSTRAINED,
                degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
            ),
            1e-6f,
        )
    }

    @Test
    fun updatePosesThreadsDegradationPriorityIntoAvatarPhysicsSimulation() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val av = SimObject(localId = 40L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 128f, 25f))
        scene.putForTest(av)
        val _ = scene.applyAvatarAppearance(
            avatarId = selfId,
            textureEntryBytes = ByteArray(0),
            visualParams = activeFemalePhysicsParams(),
            appearanceVersion = 1,
            cofVersion = 1,
        )

        val fullCoordinator = SharedAvatarPoseCoordinator().apply { avatarPhysicsDetail = 1.0f }
        val protectAvatarsCoordinator = SharedAvatarPoseCoordinator().apply { avatarPhysicsDetail = 1.0f }
        val protectWorldCoordinator = SharedAvatarPoseCoordinator().apply { avatarPhysicsDetail = 1.0f }
        val staticRef = SharedAvatarPoseCoordinator().apply { avatarPhysicsDetail = 0.0f }

        val cam = Vec3(128f, 124f, 25.5f)
        var nowNs = 1_000_000_000L

        fun stepAll(obj: SimObject) {
            fullCoordinator.updatePoses(
                scene = scene,
                dt = 1f / 60f,
                nowNanos = nowNs,
                ownAvatarId = selfId,
                cameraPos = cam,
                governorTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                degradationPriority = GovernorDegradationPriority.BALANCED,
            )
            protectAvatarsCoordinator.updatePoses(
                scene = scene,
                dt = 1f / 60f,
                nowNanos = nowNs,
                ownAvatarId = selfId,
                cameraPos = cam,
                governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
            )
            protectWorldCoordinator.updatePoses(
                scene = scene,
                dt = 1f / 60f,
                nowNanos = nowNs,
                ownAvatarId = selfId,
                cameraPos = cam,
                governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
            )
            staticRef.updatePoses(
                scene = scene,
                dt = 1f / 60f,
                nowNanos = nowNs,
                ownAvatarId = selfId,
                cameraPos = cam,
            )
            val _ = obj
        }

        stepAll(av)
        for (frame in 1..6) {
            nowNs += 20_000_000L
            val moved = av.copy(
                position = Vec3(128f, 128f, 25f + frame * 0.12f),
                velocity = Vec3(0f, 0f, 4.0f),
            )
            scene.putForTest(moved)
            stepAll(moved)
        }

        val refZ = staticRef.poseFor(40L)!!.jointPosition("LEFT_PEC").z
        val fullOffset = kotlin.math.abs(fullCoordinator.poseFor(40L)!!.jointPosition("LEFT_PEC").z - refZ)
        val protectAvatarsOffset = kotlin.math.abs(protectAvatarsCoordinator.poseFor(40L)!!.jointPosition("LEFT_PEC").z - refZ)
        val protectWorldOffset = kotlin.math.abs(protectWorldCoordinator.poseFor(40L)!!.jointPosition("LEFT_PEC").z - refZ)

        assertTrue("Expected non-zero physics displacement (got $fullOffset)", fullOffset > 1e-4f)
        assertEquals(
            "BALANCED + PROTECT_AVATARS must preserve full physics displacement",
            fullOffset,
            protectAvatarsOffset,
            1e-5f,
        )
        assertTrue(
            "BALANCED + PROTECT_WORLD ($protectWorldOffset) must scale down displacement below PROTECT_AVATARS ($protectAvatarsOffset)",
            protectWorldOffset < protectAvatarsOffset,
        )
    }
}
