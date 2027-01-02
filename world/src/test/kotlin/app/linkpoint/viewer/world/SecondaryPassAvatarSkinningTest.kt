package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ResolvedPlanarMirror
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SecondaryPassVisibilityVolumes
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class SecondaryPassAvatarSkinningTest {

    private fun lookingNorthPose(eye: Vec3 = Vec3(128f, 128f, 25f)): CameraPose = CameraPose(
        eye = eye,
        center = Vec3(eye.x, eye.y + 10f, eye.z),
        up = Vec3(0f, 0f, 1f),
        fovYDegrees = 60f,
    )

    private fun lookingNorthCuller(eye: Vec3 = Vec3(128f, 128f, 25f)): FrustumCuller = FrustumCuller.fromCamera(
        pose = lookingNorthPose(eye),
        aspect = 16f / 9f,
        near = 0.25f,
        far = 128f,
    )

    private fun nonNeutralMorphParams(): ByteArray {
        val bytes = ByteArray(218) { 128.toByte() }
        // Push torso/body shape params away from neutral so VisualParams produces non-neutral vertex morphs
        // and active physics weights when physics detail is enabled.
        for (i in 0 until 60) {
            bytes[i] = 250.toByte()
        }
        return bytes
    }

    @Test
    fun secondaryPassVisibilityVolumesEvaluateAllFivePassTypesAndCullWhenInactive() {
        val volumes = SecondaryPassVisibilityVolumes()
        assertFalse(volumes.hasAnyActiveVolume)
        assertFalse(volumes.intersectsAny(128f, 118f, 25f, 2.0f))

        // 1. Sun shadow range
        volumes.setSunShadow(originX = 128f, originY = 128f, originZ = 25f, rangeMeters = 32f)
        assertTrue(volumes.hasAnyActiveVolume)
        assertTrue(volumes.intersectsAny(128f, 100f, 25f, 2.0f)) // 28m away <= 32 + 2
        assertFalse(volumes.intersectsAny(128f, 80f, 25f, 2.0f)) // 48m away > 32 + 2

        // 2. Projector shadow frustum pointing south (-Y) behind the north-facing main camera
        volumes.clear()
        val projector = testSpotProjector(origin = Vec3(128f, 126f, 27f), tanHalfFov = 0.5f)
        volumes.setProjectorFrustums(listOf(FrustumCuller.fromSpotProjector(projector)))
        assertTrue(volumes.intersectsAny(128f, 115f, 27f, 2.0f))
        assertFalse(volumes.intersectsAny(155f, 115f, 27f, 2.0f))

        // 3. Planar mirror in front of the north-facing camera reflecting the area behind the camera (-Y)
        volumes.clear()
        val pose = lookingNorthPose(eye = Vec3(128f, 128f, 25f))
        val mirror = ResolvedPlanarMirror(
            localId = 500L,
            planePoint = Vec3(128f, 134f, 25f),
            planeNormal = Vec3(0f, -1f, 0f), // faces camera
            scale = Vec3(6f, 0.1f, 4f),
            clipDistance = 0.1f,
            ambiance = 0f,
            isDynamic = true,
            distSq = 36f,
        )
        volumes.planarMirrorFrustum = SecondaryPassVisibilityVolumes.buildPlanarMirrorFrustum(
            cameraPose = pose,
            mirror = mirror,
            cullFovDegrees = 68f,
            aspect = 16f / 9f,
            cameraNear = 0.25f,
            far = 128f,
        )
        // Avatar at y = 120 is behind the camera (y = 128), so reflected camera at y = 140 looking -Y sees it.
        assertTrue(volumes.intersectsAny(128f, 120f, 25f, 2.0f))
        // Avatar far to the side is outside the mirrored frustum.
        assertFalse(volumes.intersectsAny(180f, 120f, 25f, 2.0f))

        // 4. Water planar reflection via FrustumCuller.fromMirroredCamera
        volumes.clear()
        val tiltedUpPose = CameraPose(
            eye = Vec3(128f, 128f, 22f),
            center = Vec3(128f, 138f, 19f), // looking slightly down at water (z=20)
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 50f,
        )
        val mainTiltedCuller = FrustumCuller.fromCamera(tiltedUpPose, aspect = 16f / 9f, near = 0.25f, far = 128f)
        volumes.waterReflectionFrustum = SecondaryPassVisibilityVolumes.buildWaterReflectionFrustum(
            cameraPose = tiltedUpPose,
            waterHeight = 20f,
            cullFovDegrees = 58f,
            aspect = 16f / 9f,
            cameraNear = 0.25f,
            far = 128f,
        )
        // Tall avatar/animesh above the main frustum's upper plane (z = 27 at y = 138) is reflected in water below.
        assertFalse(mainTiltedCuller.intersectsSphere(128f, 138f, 29f, 1.5f))
        assertTrue(volumes.intersectsAny(128f, 138f, 29f, 1.5f))
        assertFalse(volumes.intersectsAny(128f, 100f, 29f, 1.5f))

        // 5. Local reflection probe capture radius
        volumes.clear()
        val captureRadius = SecondaryPassVisibilityVolumes.resolveLocalProbeCaptureRadius(
            scaleX = 20f,
            scaleY = 20f,
            scaleZ = 10f,
            drawDistanceMeters = 128f,
        )
        assertTrue(captureRadius >= SecondaryPassVisibilityVolumes.MIN_LOCAL_PROBE_CAPTURE_RADIUS_METERS)
        volumes.setLocalProbe(centerX = 128f, centerY = 125f, centerZ = 25f, captureRadiusMeters = captureRadius)
        assertTrue(volumes.intersectsAny(128f, 115f, 25f, 2.0f))
        assertFalse(volumes.intersectsAny(128f, 80f, 25f, 2.0f))
    }

    @Test
    fun selfAvatarExemptFromMainFrustumCullingAndUploadsDirtyAtlasSlicesOffScreen() {
        val mainCuller = lookingNorthCuller(eye = Vec3(128f, 128f, 25f))
        val behindPos = Vec3(128f, 120f, 25f)
        val radius = conservativeAvatarCullRadius(1.9f)
        assertFalse(mainCuller.intersectsSphere(behindPos.x, behindPos.y, behindPos.z, radius))

        // Self avatar is exempt even with no secondary volumes.
        assertTrue(
            shouldReskinRiggedInFrustum(
                frustumCuller = mainCuller,
                cx = behindPos.x,
                cy = behindPos.y,
                cz = behindPos.z,
                radius = radius,
                isSelf = true,
                secondaryVisibility = null,
            ),
        )
        // Remote avatar without secondary volume stays culled.
        assertFalse(
            shouldReskinRiggedInFrustum(
                frustumCuller = mainCuller,
                cx = behindPos.x,
                cy = behindPos.y,
                cz = behindPos.z,
                radius = radius,
                isSelf = false,
                secondaryVisibility = SecondaryPassVisibilityVolumes(),
            ),
        )

        // Verify AvatarSkinningAtlas marks dirty and flushes slices for an off-screen self avatar.
        val uploaded = ArrayList<Pair<Int, Int>>()
        val atlas = AvatarSkinningAtlas<String>(
            createBuffer = { bones -> "slab-$bones" },
            destroyBuffer = {},
            uploadMatrices = { _, _, boneCount, offset -> uploaded += offset to boneCount },
        )
        val identity16 = FloatArray(16).apply {
            this[0] = 1f
            this[5] = 1f
            this[10] = 1f
            this[15] = 1f
        }
        val skin = LlMesh.MeshSkin(
            jointNames = listOf("mPelvis", "mTorso"),
            bindShape = identity16,
            inverseBind = listOf(identity16.copyOf(), identity16.copyOf()),
            altInverseBind = null,
            pelvisOffset = null,
        )
        val handle = atlas.acquire(avatarLocalId = 10L, skin = skin, activeJointIndices = null, boneCount = 2)
        val pose = AvatarRig.computePose(avatarScaleZ = 1.9f)

        if (shouldReskinRiggedInFrustum(mainCuller, behindPos.x, behindPos.y, behindPos.z, radius, isSelf = true)) {
            atlas.markSliceDirty(handle, pose, poseRevision = 2L)
        }
        val flushCount = atlas.flushDirtySlabs(
            flatten = { _, _, _, scratch -> scratch ?: FloatArray(2 * 16) },
        )
        assertEquals(1, flushCount)
        assertEquals(1, uploaded.size)
        assertEquals(2, uploaded[0].second)
    }

    @Test
    fun offscreenRemoteAvatarInSecondaryPassStepsAtThrottledCadenceAndRespectsGovernorTiers() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val remoteId = UUID.randomUUID()
        val animId = UUID.randomUUID()
        val eye = Vec3(128f, 128f, 25f)
        val behindPos = Vec3(128f, 120f, 25f) // 8m behind camera

        scene.putForTest(SimObject(localId = 10L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 134f, 25f)))
        scene.putForTest(SimObject(localId = 20L, fullId = remoteId, pcode = PCode.AVATAR, position = behindPos))
        scene.applyAvatarAnimation(remoteId, listOf(animId))

        val mainCuller = lookingNorthCuller(eye)
        val secondary = SecondaryPassVisibilityVolumes().apply {
            setSunShadow(originX = eye.x, originY = eye.y, originZ = eye.z, rangeMeters = 48f)
        }
        val coordinator = SharedAvatarPoseCoordinator()

        // Frame 1: initial spawn behind camera inside sun shadow range.
        var now = 1_000_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = now,
            ownAvatarId = selfId,
            cameraPos = eye,
            frustumCuller = mainCuller,
            secondaryVisibility = secondary,
        )
        val rev1 = coordinator.stateFor(20L)!!.poseRevision
        assertEquals(1L, rev1)

        // +40ms (> 33ms main active cadence, < 66ms secondary active cadence): must NOT step yet.
        now += 40_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.040f,
            nowNanos = now,
            ownAvatarId = selfId,
            cameraPos = eye,
            frustumCuller = mainCuller,
            secondaryVisibility = secondary,
        )
        assertEquals("Secondary-pass remote avatar must throttle beyond 33ms main cadence", rev1, coordinator.stateFor(20L)!!.poseRevision)

        // +30ms (total 70ms >= 66ms secondary cadence in FULL tier): must step now.
        now += 30_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.030f,
            nowNanos = now,
            ownAvatarId = selfId,
            cameraPos = eye,
            frustumCuller = mainCuller,
            secondaryVisibility = secondary,
        )
        val rev2 = coordinator.stateFor(20L)!!.poseRevision
        assertEquals("Secondary-pass remote avatar must step at 66ms cadence in FULL tier", rev1 + 1L, rev2)

        // BALANCED tier (2x governor multiplier -> 132ms secondary cadence): +80ms must NOT step, +60ms (140ms) MUST step.
        now += 80_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.080f,
            nowNanos = now,
            ownAvatarId = selfId,
            cameraPos = eye,
            frustumCuller = mainCuller,
            governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            secondaryVisibility = secondary,
        )
        assertEquals("BALANCED tier must throttle secondary-pass cadence to 132ms", rev2, coordinator.stateFor(20L)!!.poseRevision)

        now += 60_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.060f,
            nowNanos = now,
            ownAvatarId = selfId,
            cameraPos = eye,
            frustumCuller = mainCuller,
            governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            secondaryVisibility = secondary,
        )
        val rev3 = coordinator.stateFor(20L)!!.poseRevision
        assertEquals("BALANCED tier must advance secondary-pass avatar after 140ms", rev2 + 1L, rev3)

        // Battery saver (3x multiplier -> 198ms secondary cadence): +150ms must NOT step, +60ms (210ms) MUST step.
        now += 150_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.150f,
            nowNanos = now,
            ownAvatarId = selfId,
            cameraPos = eye,
            frustumCuller = mainCuller,
            batterySaverEnabled = true,
            secondaryVisibility = secondary,
        )
        assertEquals("Battery saver must throttle secondary-pass cadence to 198ms", rev3, coordinator.stateFor(20L)!!.poseRevision)

        now += 60_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.060f,
            nowNanos = now,
            ownAvatarId = selfId,
            cameraPos = eye,
            frustumCuller = mainCuller,
            batterySaverEnabled = true,
            secondaryVisibility = secondary,
        )
        val rev4 = coordinator.stateFor(20L)!!.poseRevision
        assertEquals("Battery saver must advance secondary-pass avatar after 210ms", rev3 + 1L, rev4)

        // Re-entering main frustum must refresh immediately on the very first frame (even 8ms later).
        scene.putForTest(SimObject(localId = 20L, fullId = remoteId, pcode = PCode.AVATAR, position = Vec3(128f, 136f, 25f)))
        now += 8_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.008f,
            nowNanos = now,
            ownAvatarId = selfId,
            cameraPos = eye,
            frustumCuller = mainCuller,
            secondaryVisibility = secondary,
        )
        assertEquals("Re-entering main frustum after secondary-pass-only must refresh immediately", rev4 + 1L, coordinator.stateFor(20L)!!.poseRevision)
    }

    @Test
    fun offscreenAnimeshStepsInSecondaryPassAndSkipsWhenAllSecondaryPassesInactive() {
        val scene = SceneStore()
        val animeshUuid = UUID.randomUUID()
        val eye = Vec3(128f, 128f, 25f)
        val behindPos = Vec3(128f, 118f, 25f)

        scene.putForTest(
            SimObject(
                localId = 90L,
                fullId = animeshUuid,
                pcode = PCode.PRIM,
                position = behindPos,
                scale = Vec3(1.5f, 1.5f, 2.0f),
                isAnimesh = true,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            ),
        )
        scene.applyObjectAnimation(animeshUuid, listOf(UUID.randomUUID()))

        val mainCuller = lookingNorthCuller(eye)
        val secondary = SecondaryPassVisibilityVolumes().apply {
            setLocalProbe(centerX = 128f, centerY = 120f, centerZ = 25f, captureRadiusMeters = 16f)
        }
        val coordinator = SharedAvatarPoseCoordinator()

        var now = 1_000_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = now,
            cameraPos = eye,
            frustumCuller = mainCuller,
            secondaryVisibility = secondary,
        )
        val rev1 = coordinator.animeshStateFor(90L)!!.poseRevision
        assertEquals(1L, rev1)

        // +40ms (< 66ms secondary cadence): skipped.
        now += 40_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.040f,
            nowNanos = now,
            cameraPos = eye,
            frustumCuller = mainCuller,
            secondaryVisibility = secondary,
        )
        assertEquals(rev1, coordinator.animeshStateFor(90L)!!.poseRevision)

        // +30ms (70ms >= 66ms): steps in secondary pass.
        now += 30_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.030f,
            nowNanos = now,
            cameraPos = eye,
            frustumCuller = mainCuller,
            secondaryVisibility = secondary,
        )
        val rev2 = coordinator.animeshStateFor(90L)!!.poseRevision
        assertEquals(rev1 + 1L, rev2)

        // Disable all secondary passes: off-screen Animesh must freeze completely.
        secondary.clear()
        repeat(5) {
            now += 100_000_000L
            coordinator.updatePoses(
                scene = scene,
                dt = 0.100f,
                nowNanos = now,
                cameraPos = eye,
                frustumCuller = mainCuller,
                secondaryVisibility = secondary,
            )
        }
        assertEquals("Off-screen Animesh outside all secondary passes must remain culled", rev2, coordinator.animeshStateFor(90L)!!.poseRevision)
    }

    @Test
    fun secondaryPassOnlyRemoteAvatarSkipsVertexMorphRebuildsAndSpringMassBodyPhysics() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val remoteId = UUID.randomUUID()
        val eye = Vec3(128f, 128f, 25f)
        val behindPos = Vec3(128f, 120f, 25f)

        scene.putForTest(SimObject(localId = 10L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 134f, 25f)))
        scene.putForTest(SimObject(localId = 20L, fullId = remoteId, pcode = PCode.AVATAR, position = behindPos))
        scene.applyAvatarAppearance(
            avatarId = remoteId,
            textureEntryBytes = ByteArray(0),
            visualParams = nonNeutralMorphParams(),
            appearanceVersion = 1,
            cofVersion = 1,
        )
        scene.applyAvatarAnimation(remoteId, listOf(UUID.randomUUID()))

        val mainCuller = lookingNorthCuller(eye)
        val secondary = SecondaryPassVisibilityVolumes().apply {
            setSunShadow(originX = eye.x, originY = eye.y, originZ = eye.z, rangeMeters = 48f)
        }
        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.avatarPhysicsDetail = 1.0f

        var now = 1_000_000_000L
        repeat(4) {
            now += 80_000_000L
            coordinator.updatePoses(
                scene = scene,
                dt = 0.080f,
                nowNanos = now,
                ownAvatarId = selfId,
                cameraPos = eye,
                frustumCuller = mainCuller,
                gpuMorphTargetsSupported = false,
                secondaryVisibility = secondary,
            )
        }

        val state = coordinator.stateFor(20L)!!
        assertTrue("Pose must advance in secondary pass", state.poseRevision > 1L)
        assertFalse("Secondary-pass-only remote avatar must not be vertex-morph eligible", state.vertexMorphEligible)
        assertEquals("Secondary-pass-only remote avatar must not rebuild compacted morph meshes", 0L, coordinator.bodyMorphRebuildCount)
        assertFalse("Secondary-pass-only remote avatar must not run spring-mass body physics", state.wasPhysicsActive)
    }

    @Test
    fun offscreenAvatarInProjectorFrustumAdmitsReskinAndMarksProjectorShadowDirty() {
        val eye = Vec3(128f, 128f, 25f)
        val behindPos = Vec3(128f, 118f, 25f)
        val mainCuller = lookingNorthCuller(eye)
        val projector = testSpotProjector(origin = Vec3(128f, 126f, 26f), tanHalfFov = 0.6f)
        val projectorFrustum = FrustumCuller.fromSpotProjector(projector)
        val secondary = SecondaryPassVisibilityVolumes().apply {
            setProjectorFrustums(listOf(projectorFrustum))
        }
        val radius = conservativeAvatarCullRadius(1.9f)

        // Main frustum culls the avatar behind the camera, but the active projector frustum admits it.
        assertFalse(mainCuller.intersectsSphere(behindPos.x, behindPos.y, behindPos.z, radius))
        assertTrue(
            shouldReskinRiggedInFrustum(
                frustumCuller = mainCuller,
                cx = behindPos.x,
                cy = behindPos.y,
                cz = behindPos.z,
                radius = radius,
                isSelf = false,
                secondaryVisibility = secondary,
            ),
        )

        // Simulate pose advancement and projector shadow dirty check (matching WorldRendererAvatarEffectsDelegate).
        var appliedPoseRevision = 1L
        val nextPoseRevision = 2L
        var projectorShadowAvatarMoved = false
        val prevPoseRev = appliedPoseRevision
        if (shouldReskinRiggedInFrustum(mainCuller, behindPos.x, behindPos.y, behindPos.z, radius, isSelf = false, secondaryVisibility = secondary)) {
            appliedPoseRevision = nextPoseRevision
        }
        if (appliedPoseRevision != prevPoseRev &&
            secondary.projectorFrustums.any { it.intersectsSphere(behindPos.x, behindPos.y, behindPos.z, maxOf(2.5f, radius)) }
        ) {
            projectorShadowAvatarMoved = true
        }
        assertTrue("Advancing off-screen rigged pose inside active projector frustum must dirty projector shadow", projectorShadowAvatarMoved)
    }

    @Test
    fun sunShadowSecondaryPassRangeExcludesOffFrustumAvatarAt60mOnConstrainedAndIncludesOnFull() {
        val eye = Vec3(128f, 128f, 25f)
        val mainCuller = lookingNorthCuller(eye)
        val offFrustumAt60m = Vec3(128f, 68f, 25f) // 60m behind north-facing camera
        val avatarRadius = conservativeAvatarCullRadius(1.9f)
        assertFalse(mainCuller.intersectsSphere(offFrustumAt60m.x, offFrustumAt60m.y, offFrustumAt60m.z, avatarRadius))

        // CONSTRAINED at 96m draw distance -> 48m Filament sun shadow range excludes 60m avatar.
        val constrainedRange = WorldRenderOptimization.resolveFilamentSunShadowFar(
            drawDistanceMeters = 96f,
            deviceTier = DeviceTier.CONSTRAINED,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            batterySaverEnabled = false,
            cameraFar = WorldRenderer.CAMERA_FAR,
        )
        assertEquals(48f, constrainedRange, 1e-4f)
        val constrainedVolumes = SecondaryPassVisibilityVolumes().apply {
            setSunShadow(originX = eye.x, originY = eye.y, originZ = eye.z, rangeMeters = constrainedRange)
        }
        assertEquals(48f, constrainedVolumes.sunShadowRangeMeters, 1e-4f)
        assertFalse(
            "Off-frustum avatar at 60m must be excluded under CONSTRAINED 48m sun shadow range",
            constrainedVolumes.intersectsAny(offFrustumAt60m.x, offFrustumAt60m.y, offFrustumAt60m.z, avatarRadius),
        )
        assertFalse(
            shouldReskinRiggedInFrustum(
                frustumCuller = mainCuller,
                cx = offFrustumAt60m.x,
                cy = offFrustumAt60m.y,
                cz = offFrustumAt60m.z,
                radius = avatarRadius,
                isSelf = false,
                secondaryVisibility = constrainedVolumes,
            ),
        )

        // FULL on STANDARD at 96m draw distance -> 96m Filament sun shadow range includes 60m avatar.
        val fullRange = WorldRenderOptimization.resolveFilamentSunShadowFar(
            drawDistanceMeters = 96f,
            deviceTier = DeviceTier.STANDARD,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            batterySaverEnabled = false,
            cameraFar = WorldRenderer.CAMERA_FAR,
        )
        assertEquals(96f, fullRange, 1e-4f)
        val fullVolumes = SecondaryPassVisibilityVolumes().apply {
            setSunShadow(originX = eye.x, originY = eye.y, originZ = eye.z, rangeMeters = fullRange)
        }
        assertEquals(96f, fullVolumes.sunShadowRangeMeters, 1e-4f)
        assertTrue(
            "Off-frustum avatar at 60m must be included under FULL 96m sun shadow range",
            fullVolumes.intersectsAny(offFrustumAt60m.x, offFrustumAt60m.y, offFrustumAt60m.z, avatarRadius),
        )
        assertTrue(
            shouldReskinRiggedInFrustum(
                frustumCuller = mainCuller,
                cx = offFrustumAt60m.x,
                cy = offFrustumAt60m.y,
                cz = offFrustumAt60m.z,
                radius = avatarRadius,
                isSelf = false,
                secondaryVisibility = fullVolumes,
            ),
        )

        // Verify SharedAvatarPoseCoordinator skips off-frustum pose stepping at 60m on CONSTRAINED
        // and steps on FULL.
        val selfId = UUID.randomUUID()
        val remoteId = UUID.randomUUID()
        val animId = UUID.randomUUID()
        val scene = SceneStore().apply {
            putForTest(SimObject(localId = 10L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 134f, 25f)))
            putForTest(SimObject(localId = 20L, fullId = remoteId, pcode = PCode.AVATAR, position = offFrustumAt60m))
            applyAvatarAnimation(remoteId, listOf(animId))
        }
        val coordinator = SharedAvatarPoseCoordinator()
        var now = 1_000_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = now,
            ownAvatarId = selfId,
            cameraPos = eye,
            frustumCuller = mainCuller,
            secondaryVisibility = constrainedVolumes,
        )
        val initialRev = coordinator.stateFor(20L)!!.poseRevision

        now += 100_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.100f,
            nowNanos = now,
            ownAvatarId = selfId,
            cameraPos = eye,
            frustumCuller = mainCuller,
            secondaryVisibility = constrainedVolumes,
        )
        assertEquals(
            "Off-frustum avatar at 60m must not step pose under CONSTRAINED 48m sun shadow range",
            initialRev,
            coordinator.stateFor(20L)!!.poseRevision,
        )

        now += 100_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.100f,
            nowNanos = now,
            ownAvatarId = selfId,
            cameraPos = eye,
            frustumCuller = mainCuller,
            secondaryVisibility = fullVolumes,
        )
        assertEquals(
            "Off-frustum avatar at 60m must step pose under FULL 96m sun shadow range",
            initialRev + 1L,
            coordinator.stateFor(20L)!!.poseRevision,
        )
    }

    private fun testSpotProjector(origin: Vec3, tanHalfFov: Float): SpotProjector = SpotProjector(
        localId = 700L,
        texture = UUID.randomUUID(),
        origin = origin,
        axis = Vec3(0f, -1f, 0f),
        right = Vec3(-1f, 0f, 0f),
        up = Vec3(0f, 0f, 1f),
        tanHalfFov = tanHalfFov,
        aspect = 1f,
        near = 0.2f,
        far = 30f,
        range = 29.8f,
        focus = 0f,
        ambiance = 0f,
        projLod = 0f,
        colorR = 1f,
        colorG = 1f,
        colorB = 1f,
        falloff = 1f,
        size = 30f,
        center = origin,
    )
}
