package app.linkpoint.viewer.world

import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AnimConstraints
import app.linkpoint.core.scene.AnimDecoder
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarMotionPose
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.core.scene.KeyframeAnim
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.Vec4
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import app.linkpoint.viewer.world.shared.nonSelfCadenceMultiplier
import app.linkpoint.viewer.world.shared.resolveSkinCadenceNs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

class SharedAvatarPoseCoordinatorThrottlingTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun lookingNorthCuller(eye: Vec3 = Vec3(128f, 128f, 25f)): FrustumCuller = FrustumCuller.fromCamera(
        pose = CameraPose(
            eye = eye,
            center = Vec3(eye.x, eye.y + 10f, eye.z),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        ),
        aspect = 16f / 9f,
        near = 0.25f,
        far = 128f,
    )

    @Test
    fun meshDecodeVersionReEvaluatesArcAndTriggersJellyDollOnLowPreset() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val heavyAvId = UUID.randomUUID()
        val primOnlyAvId = UUID.randomUUID()
        val meshAssetId = UUID.randomUUID()

        scene.putForTest(SimObject(localId = 10L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 134f, 25f)))
        scene.putForTest(SimObject(localId = 20L, fullId = heavyAvId, pcode = PCode.AVATAR, position = Vec3(128f, 136f, 25f)))
        scene.putForTest(SimObject(localId = 30L, fullId = primOnlyAvId, pcode = PCode.AVATAR, position = Vec3(128f, 138f, 25f)))
        scene.putForTest(
            SimObject(
                localId = 201L,
                fullId = UUID.randomUUID(),
                parentId = 20L,
                attachmentPoint = 1,
                pcode = PCode.PRIM,
                sculpt = SculptInfo(meshAssetId, type = 5), // MESH
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 301L,
                fullId = UUID.randomUUID(),
                parentId = 30L,
                attachmentPoint = 1,
                pcode = PCode.PRIM,
            ),
        )

        val decodedTriangles = HashMap<UUID, Int>()
        val triangleLookup: (SimObject) -> Int = { obj ->
            val sculpt = obj.sculpt
            if (sculpt != null && sculpt.kind == SculptKind.MESH) {
                decodedTriangles[sculpt.assetId] ?: AvatarComplexity.defaultTriangleEstimate(obj)
            } else {
                AvatarComplexity.defaultTriangleEstimate(obj)
            }
        }

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.maxAvatarComplexity = GraphicsPreset.LOW.toSnapshot().maxAvatarComplexity
        assertEquals(35_000, coordinator.maxAvatarComplexity)

        // Before mesh finishes decoding: fallback 1,800 triangles stays under 35,000.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            triangleLookup = triangleLookup,
            meshDecodeVersion = 0L,
        )
        val initialHeavyReport = coordinator.complexityReportFor(heavyAvId)
        val initialPrimReport = coordinator.complexityReportFor(primOnlyAvId)
        assertNotNull(initialHeavyReport)
        assertNotNull(initialPrimReport)
        assertFalse("Fallback triangle estimate should not JellyDoll yet", coordinator.isJellyDolled(20L))

        // Background mesh decode finishes with 24,000 triangles and increments meshDecodeVersion.
        decodedTriangles[meshAssetId] = 24_000
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_016_000_000L,
            ownAvatarId = selfId,
            triangleLookup = triangleLookup,
            meshDecodeVersion = 1L,
        )
        val updatedHeavyReport = coordinator.complexityReportFor(heavyAvId)!!
        assertTrue("ARC score must reflect decoded 24,000 triangles", updatedHeavyReport.score > 35_000)
        assertTrue("Avatar exceeding Low preset cap after decode must switch to JellyDoll", coordinator.isJellyDolled(20L))
        assertSame(
            "Avatars without mesh attachments must not re-evaluate ARC on meshDecodeVersion bump",
            initialPrimReport,
            coordinator.complexityReportFor(primOnlyAvId),
        )
    }

    @Test
    fun offscreenNonSelfAvatarSkipsPoseAndRefreshesImmediatelyOnFrustumReentry() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val otherId = UUID.randomUUID()
        val animId = UUID.randomUUID()

        scene.putForTest(SimObject(localId = 10L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 134f, 25f)))
        scene.putForTest(SimObject(localId = 20L, fullId = otherId, pcode = PCode.AVATAR, position = Vec3(128f, 136f, 25f)))
        scene.applyAvatarAnimation(otherId, listOf(animId))

        val culler = lookingNorthCuller(eye = Vec3(128f, 128f, 25f))
        val coordinator = SharedAvatarPoseCoordinator()

        // Frame 1: visible in front of camera (+Y).
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = Vec3(128f, 128f, 25f),
            frustumCuller = culler,
        )
        val initialRev = coordinator.stateFor(20L)!!.poseRevision
        assertEquals(1L, initialRev)

        // Move avatar behind camera (-Y) so FrustumCuller.intersectsSphere returns false.
        scene.putForTest(SimObject(localId = 20L, fullId = otherId, pcode = PCode.AVATAR, position = Vec3(128f, 100f, 25f)))
        var now = 1_000_000_000L
        repeat(10) {
            now += 50_000_000L // 50ms steps (> 33ms ACTIVE_SKIN_INTERVAL_NS)
            coordinator.updatePoses(
                scene = scene,
                dt = 0.050f,
                nowNanos = now,
                ownAvatarId = selfId,
                cameraPos = Vec3(128f, 128f, 25f),
                frustumCuller = culler,
            )
        }
        assertEquals("Offscreen non-self avatar must skip pose computation", initialRev, coordinator.stateFor(20L)!!.poseRevision)

        // Return avatar inside frustum: must refresh immediately on the very first visible frame (even 8ms later).
        scene.putForTest(SimObject(localId = 20L, fullId = otherId, pcode = PCode.AVATAR, position = Vec3(128f, 136f, 25f)))
        now += 8_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.008f,
            nowNanos = now,
            ownAvatarId = selfId,
            cameraPos = Vec3(128f, 128f, 25f),
            frustumCuller = culler,
        )
        assertEquals(
            "Avatar re-entering camera frustum must immediately refresh pose on the first frame",
            initialRev + 1L,
            coordinator.stateFor(20L)!!.poseRevision,
        )
    }

    @Test
    fun jellyDolledAvatarThrottlesPoseAndRefreshesImmediatelyWhenRestored() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val otherId = UUID.randomUUID()
        val animId = UUID.randomUUID()

        scene.putForTest(SimObject(localId = 10L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 134f, 25f)))
        scene.putForTest(SimObject(localId = 20L, fullId = otherId, pcode = PCode.AVATAR, position = Vec3(128f, 136f, 25f)))
        scene.applyAvatarAnimation(otherId, listOf(animId))

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.avatarOverrides = mapOf(otherId to AvatarRenderOverride.ALWAYS_JELLYDOLL)

        // Frame 1: created as JellyDoll.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = Vec3(128f, 128f, 25f),
        )
        assertTrue(coordinator.isJellyDolled(20L))
        val rev1 = coordinator.stateFor(20L)!!.poseRevision

        // After 100ms (3x ACTIVE_SKIN_INTERVAL_NS), JellyDoll must still be throttled (< 250ms).
        coordinator.updatePoses(
            scene = scene,
            dt = 0.100f,
            nowNanos = 1_100_000_000L,
            ownAvatarId = selfId,
            cameraPos = Vec3(128f, 128f, 25f),
        )
        assertEquals("JellyDolled avatar must not update at active 33ms cadence", rev1, coordinator.stateFor(20L)!!.poseRevision)

        // Switching from JellyDoll back to full rendering must refresh pose immediately even 10ms later.
        coordinator.avatarOverrides = mapOf(otherId to AvatarRenderOverride.ALWAYS_RENDER)
        coordinator.updatePoses(
            scene = scene,
            dt = 0.010f,
            nowNanos = 1_110_000_000L,
            ownAvatarId = selfId,
            cameraPos = Vec3(128f, 128f, 25f),
        )
        assertFalse(coordinator.isJellyDolled(20L))
        assertEquals(
            "Avatar switching from JellyDoll back to full rendering must refresh pose immediately",
            rev1 + 1L,
            coordinator.stateFor(20L)!!.poseRevision,
        )
    }

    @Test
    fun jellyDolledNonSelfAvatarKeepsPoseRevisionFrozenPast250msAndRefreshesOnRestore() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val otherId = UUID.randomUUID()
        val animId = UUID.randomUUID()

        scene.putForTest(SimObject(localId = 10L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 134f, 25f)))
        scene.putForTest(SimObject(localId = 20L, fullId = otherId, pcode = PCode.AVATAR, position = Vec3(128f, 136f, 25f)))
        scene.applyAvatarAnimation(otherId, listOf(animId))

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.avatarOverrides = mapOf(otherId to AvatarRenderOverride.ALWAYS_JELLYDOLL)

        // Frame 1: initial bind pose.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = Vec3(128f, 128f, 25f),
        )
        assertTrue(coordinator.isJellyDolled(20L))
        val rev1 = coordinator.stateFor(20L)!!.poseRevision
        assertEquals(1L, rev1)

        // Advance well past 250ms across multiple frames: JellyDolled avatar poseRevision must remain frozen.
        var now = 1_000_000_000L
        repeat(5) {
            now += 300_000_000L
            coordinator.updatePoses(
                scene = scene,
                dt = 0.300f,
                nowNanos = now,
                ownAvatarId = selfId,
                cameraPos = Vec3(128f, 128f, 25f),
            )
        }
        assertEquals("JellyDolled avatar must keep poseRevision frozen past 250ms", rev1, coordinator.stateFor(20L)!!.poseRevision)

        // Restoring from JellyDoll must increment poseRevision immediately on the very next frame.
        coordinator.avatarOverrides = mapOf(otherId to AvatarRenderOverride.ALWAYS_RENDER)
        now += 8_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.008f,
            nowNanos = now,
            ownAvatarId = selfId,
            cameraPos = Vec3(128f, 128f, 25f),
        )
        assertFalse(coordinator.isJellyDolled(20L))
        assertEquals("Restored avatar must refresh pose immediately", rev1 + 1L, coordinator.stateFor(20L)!!.poseRevision)
    }

    @Test
    fun distantNonSelfAvatarFreezesPoseRevisionBeyondSkinCutoffAndRefreshesOnRangeReentry() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val midId = UUID.randomUUID()
        val farId = UUID.randomUUID()
        val animId = UUID.randomUUID()
        val camPos = Vec3(0f, 0f, 25f)

        scene.putForTest(SimObject(localId = 10L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(120f, 0f, 25f)))
        scene.putForTest(SimObject(localId = 20L, fullId = midId, pcode = PCode.AVATAR, position = Vec3(70f, 0f, 25f)))
        scene.putForTest(SimObject(localId = 30L, fullId = farId, pcode = PCode.AVATAR, position = Vec3(120f, 0f, 25f)))
        scene.applyAvatarAnimation(selfId, listOf(animId))
        scene.applyAvatarAnimation(midId, listOf(animId))
        scene.applyAvatarAnimation(farId, listOf(animId))

        val coordinator = SharedAvatarPoseCoordinator()

        // Frame 1 with CPU cutoff (48m): all three receive initial poseRevision == 1L.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxSkinDistanceMeters = 48f,
        )
        assertEquals(1L, coordinator.stateFor(10L)!!.poseRevision)
        assertEquals(1L, coordinator.stateFor(20L)!!.poseRevision)
        assertEquals(1L, coordinator.stateFor(30L)!!.poseRevision)

        // Advance past cadence: self avatar at 120m still animates, while 70m and 120m non-self avatars stay frozen.
        var now = 1_000_000_000L
        repeat(4) {
            now += 150_000_000L
            coordinator.updatePoses(
                scene = scene,
                dt = 0.150f,
                nowNanos = now,
                ownAvatarId = selfId,
                cameraPos = camPos,
                maxSkinDistanceMeters = 48f,
            )
        }
        assertTrue("Self avatar beyond skin distance must keep animating", coordinator.stateFor(10L)!!.poseRevision > 1L)
        assertEquals("Non-self avatar at 70m must stay frozen under 48m cutoff", 1L, coordinator.stateFor(20L)!!.poseRevision)
        assertEquals("Non-self avatar at 120m must stay frozen under 48m cutoff", 1L, coordinator.stateFor(30L)!!.poseRevision)

        // Move mid avatar inside 48m range: must refresh immediately on first frame even 8ms later.
        scene.putForTest(SimObject(localId = 20L, fullId = midId, pcode = PCode.AVATAR, position = Vec3(30f, 0f, 25f)))
        now += 8_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.008f,
            nowNanos = now,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxSkinDistanceMeters = 48f,
        )
        assertEquals("Avatar re-entering 48m skin range must refresh immediately", 2L, coordinator.stateFor(20L)!!.poseRevision)

        // With GPU cutoff (96m), far avatar at 120m stays frozen, then refreshes immediately when moved to 80m.
        now += 300_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.300f,
            nowNanos = now,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxSkinDistanceMeters = 96f,
        )
        assertEquals("Non-self avatar at 120m must stay frozen under 96m cutoff", 1L, coordinator.stateFor(30L)!!.poseRevision)

        scene.putForTest(SimObject(localId = 30L, fullId = farId, pcode = PCode.AVATAR, position = Vec3(80f, 0f, 25f)))
        now += 8_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.008f,
            nowNanos = now,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxSkinDistanceMeters = 96f,
        )
        assertEquals("Avatar re-entering 96m skin range must refresh immediately", 2L, coordinator.stateFor(30L)!!.poseRevision)
    }

    @Test
    fun batterySaverAndGovernorTiersThrottleNonSelfAndAnimeshWhileKeepingSelfResponsive() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val otherId = UUID.randomUUID()
        val animId = UUID.randomUUID()

        scene.putForTest(SimObject(localId = 10L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 134f, 25f)))
        scene.putForTest(SimObject(localId = 20L, fullId = otherId, pcode = PCode.AVATAR, position = Vec3(128f, 136f, 25f)))
        scene.applyAvatarAnimation(selfId, listOf(animId))
        scene.applyAvatarAnimation(otherId, listOf(animId))
        scene.putForTest(
            SimObject(
                localId = 30L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(128f, 136f, 25f),
                isAnimesh = true,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            ),
        )

        val culler = lookingNorthCuller(eye = Vec3(128f, 128f, 25f))
        val coordinator = SharedAvatarPoseCoordinator()

        // Initial frame.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = Vec3(128f, 128f, 25f),
            frustumCuller = culler,
            batterySaverEnabled = false,
            governorTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        )
        assertEquals(1L, coordinator.stateFor(10L)!!.poseRevision)
        assertEquals(1L, coordinator.stateFor(20L)!!.poseRevision)
        assertEquals(1L, coordinator.animeshPoseRevision(30L))

        // Under CONSERVE (without Battery Saver): self still updates at 16ms, non-self & animesh are throttled (3x).
        coordinator.updatePoses(
            scene = scene,
            dt = 0.020f,
            nowNanos = 1_020_000_000L,
            ownAvatarId = selfId,
            cameraPos = Vec3(128f, 128f, 25f),
            frustumCuller = culler,
            batterySaverEnabled = false,
            governorTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
        )
        assertEquals("Self must stay at 16ms cadence under CONSERVE without Battery Saver", 2L, coordinator.stateFor(10L)!!.poseRevision)
        assertEquals("Non-self must be throttled under CONSERVE at 20ms", 1L, coordinator.stateFor(20L)!!.poseRevision)

        // At +40ms total: under BALANCED (2x = 66ms), non-self is still throttled; under FULL (33ms), it would update.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.020f,
            nowNanos = 1_040_000_000L,
            ownAvatarId = selfId,
            cameraPos = Vec3(128f, 128f, 25f),
            frustumCuller = culler,
            batterySaverEnabled = false,
            governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
        )
        assertEquals("Non-self must be throttled at 40ms under BALANCED (66ms)", 1L, coordinator.stateFor(20L)!!.poseRevision)

        // Switching to FULL at 40ms allows non-self to update immediately at its normal 33ms cadence.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.001f,
            nowNanos = 1_041_000_000L,
            ownAvatarId = selfId,
            cameraPos = Vec3(128f, 128f, 25f),
            frustumCuller = culler,
            batterySaverEnabled = false,
            governorTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        )
        assertEquals("BudgetTier.FULL must preserve 33ms cadence for visible non-self avatars", 2L, coordinator.stateFor(20L)!!.poseRevision)

        // Under Battery Saver at +120ms total (120ms since animesh init): animesh is throttled (300ms vs 100ms).
        coordinator.updatePoses(
            scene = scene,
            dt = 0.079f,
            nowNanos = 1_120_000_000L,
            ownAvatarId = selfId,
            cameraPos = Vec3(128f, 128f, 25f),
            frustumCuller = culler,
            batterySaverEnabled = true,
            governorTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        )
        assertEquals("Animesh must be throttled under Battery Saver at 120ms", 1L, coordinator.animeshPoseRevision(30L))

        // Under Battery Saver, self avatar is throttled from 16ms to 33ms (at +20ms since last self skin it skips).
        val selfRevBefore = coordinator.stateFor(10L)!!.poseRevision
        coordinator.updatePoses(
            scene = scene,
            dt = 0.020f,
            nowNanos = 1_140_000_000L,
            ownAvatarId = selfId,
            cameraPos = Vec3(128f, 128f, 25f),
            frustumCuller = culler,
            batterySaverEnabled = true,
            governorTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
        )
        assertEquals("Battery Saver may throttle self active cadence to 33ms", selfRevBefore, coordinator.stateFor(10L)!!.poseRevision)
    }

    @Test
    fun offscreenAnimeshSkipsPoseAndRefreshesOnFrustumReentry() {
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = 40L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(128f, 136f, 25f),
                isAnimesh = true,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            ),
        )
        val culler = lookingNorthCuller(eye = Vec3(128f, 128f, 25f))
        val coordinator = SharedAvatarPoseCoordinator()

        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            frustumCuller = culler,
        )
        assertEquals(1L, coordinator.animeshPoseRevision(40L))

        // Move animesh behind camera.
        scene.putForTest(
            SimObject(
                localId = 40L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(128f, 100f, 25f),
                isAnimesh = true,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            ),
        )
        coordinator.updatePoses(
            scene = scene,
            dt = 0.250f,
            nowNanos = 1_250_000_000L,
            frustumCuller = culler,
        )
        assertEquals("Offscreen animesh must skip pose computation", 1L, coordinator.animeshPoseRevision(40L))

        // Re-enter frustum: must immediately update pose on first frame.
        scene.putForTest(
            SimObject(
                localId = 40L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(128f, 136f, 25f),
                isAnimesh = true,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            ),
        )
        coordinator.updatePoses(
            scene = scene,
            dt = 0.008f,
            nowNanos = 1_258_000_000L,
            frustumCuller = culler,
        )
        assertEquals("Animesh re-entering frustum must immediately refresh pose", 2L, coordinator.animeshPoseRevision(40L))
    }

    @Test
    fun animeshAttachedToJellyDolledOwnerThrottlesTo250msOnFirstFrameAndRefreshesWhenRestored() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()
        val animeshId = UUID.randomUUID()
        val animId = UUID.randomUUID()

        scene.putForTest(SimObject(localId = 10L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 130f, 25f)))
        scene.putForTest(SimObject(localId = 20L, fullId = ownerId, pcode = PCode.AVATAR, position = Vec3(128f, 134f, 25f)))
        scene.putForTest(
            SimObject(
                localId = 200L,
                fullId = animeshId,
                parentId = 20L,
                attachmentPoint = 1,
                pcode = PCode.PRIM,
                position = Vec3(0f, 0f, 0f),
                isAnimesh = true,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            ),
        )
        scene.applyObjectAnimation(animeshId, listOf(animId))

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.avatarOverrides = mapOf(ownerId to AvatarRenderOverride.ALWAYS_JELLYDOLL)

        // Frame 1: processAvatar runs before processAnimesh so owner JellyDoll state is visible on frame 1.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = Vec3(128f, 128f, 25f),
        )
        assertTrue(coordinator.isJellyDolled(20L))
        assertEquals(1L, coordinator.animeshPoseRevision(200L))

        // At +100ms (well past 33ms active cadence, below 250ms JellyDoll cadence): must stay throttled even if anim revision bumps.
        scene.applyObjectAnimation(animeshId, listOf(animId, UUID.randomUUID()))
        coordinator.updatePoses(
            scene = scene,
            dt = 0.100f,
            nowNanos = 1_100_000_000L,
            ownAvatarId = selfId,
            cameraPos = Vec3(128f, 128f, 25f),
        )
        assertEquals(
            "Animesh on JellyDolled owner must throttle to 250ms cadence",
            1L,
            coordinator.animeshPoseRevision(200L),
        )

        // At +260ms (>= 250ms JellyDoll cadence): updates once.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.160f,
            nowNanos = 1_260_000_000L,
            ownAvatarId = selfId,
            cameraPos = Vec3(128f, 128f, 25f),
        )
        assertEquals(2L, coordinator.animeshPoseRevision(200L))

        // Restoring owner from JellyDoll immediately refreshes attached Animesh on the same frame.
        coordinator.avatarOverrides = mapOf(ownerId to AvatarRenderOverride.ALWAYS_RENDER)
        coordinator.updatePoses(
            scene = scene,
            dt = 0.010f,
            nowNanos = 1_270_000_000L,
            ownAvatarId = selfId,
            cameraPos = Vec3(128f, 128f, 25f),
        )
        assertFalse(coordinator.isJellyDolled(20L))
        assertEquals(
            "Animesh must refresh immediately when owner leaves JellyDoll mode",
            3L,
            coordinator.animeshPoseRevision(200L),
        )
    }

    @Test
    fun distantAnimeshScalesCadence2xBeyond16mAnd3xBeyond32m() {
        val scene = SceneStore()
        val nearId = UUID.randomUUID()
        val midId = UUID.randomUUID()
        val farId = UUID.randomUUID()
        val animId = UUID.randomUUID()
        val camPos = Vec3(128f, 128f, 25f)

        // Near (8m), mid (20m > 16m => 2x = 66ms), far (40m > 32m => 3x = 99ms).
        scene.putForTest(
            SimObject(
                localId = 301L,
                fullId = nearId,
                pcode = PCode.PRIM,
                position = Vec3(128f, 136f, 25f),
                isAnimesh = true,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 302L,
                fullId = midId,
                pcode = PCode.PRIM,
                position = Vec3(128f, 148f, 25f),
                isAnimesh = true,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 303L,
                fullId = farId,
                pcode = PCode.PRIM,
                position = Vec3(128f, 168f, 25f),
                isAnimesh = true,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            ),
        )
        scene.applyObjectAnimation(nearId, listOf(animId))
        scene.applyObjectAnimation(midId, listOf(animId))
        scene.applyObjectAnimation(farId, listOf(animId))

        val coordinator = SharedAvatarPoseCoordinator()

        // Frame 1: initial pose for all three.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            cameraPos = camPos,
        )
        assertEquals(1L, coordinator.animeshPoseRevision(301L))
        assertEquals(1L, coordinator.animeshPoseRevision(302L))
        assertEquals(1L, coordinator.animeshPoseRevision(303L))

        // At +40ms: near (>= 33ms) updates; mid (< 66ms) and far (< 99ms) stay throttled.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.040f,
            nowNanos = 1_040_000_000L,
            cameraPos = camPos,
        )
        assertEquals(2L, coordinator.animeshPoseRevision(301L))
        assertEquals("Mid-distance Animesh (>16m) must use 2x cadence (66ms)", 1L, coordinator.animeshPoseRevision(302L))
        assertEquals("Far-distance Animesh (>32m) must use 3x cadence (99ms)", 1L, coordinator.animeshPoseRevision(303L))

        // At +70ms: mid (>= 66ms) updates; far (< 99ms) stays throttled.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.030f,
            nowNanos = 1_070_000_000L,
            cameraPos = camPos,
        )
        assertEquals(2L, coordinator.animeshPoseRevision(302L))
        assertEquals("Far-distance Animesh (>32m) must remain throttled at 70ms", 1L, coordinator.animeshPoseRevision(303L))

        // At +105ms: far (>= 99ms) updates.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.035f,
            nowNanos = 1_105_000_000L,
            cameraPos = camPos,
        )
        assertEquals(2L, coordinator.animeshPoseRevision(303L))
    }

    @Test
    fun distantAnimeshFreezesPoseRevisionBeyondSkinCutoffAndRefreshesOnRangeReentry() {
        val scene = SceneStore()
        val nearId = UUID.randomUUID()
        val midId = UUID.randomUUID()
        val farId = UUID.randomUUID()
        val animId = UUID.randomUUID()
        val camPos = Vec3(0f, 0f, 25f)

        scene.putForTest(
            SimObject(
                localId = 401L,
                fullId = nearId,
                pcode = PCode.PRIM,
                position = Vec3(20f, 0f, 25f),
                isAnimesh = true,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 402L,
                fullId = midId,
                pcode = PCode.PRIM,
                position = Vec3(70f, 0f, 25f),
                isAnimesh = true,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 403L,
                fullId = farId,
                pcode = PCode.PRIM,
                position = Vec3(120f, 0f, 25f),
                isAnimesh = true,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            ),
        )
        scene.applyObjectAnimation(nearId, listOf(animId))
        scene.applyObjectAnimation(midId, listOf(animId))
        scene.applyObjectAnimation(farId, listOf(animId))

        val coordinator = SharedAvatarPoseCoordinator()

        // Frame 1 with CPU cutoff (48m): all three initialize with bind poseRevision == 1L.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            cameraPos = camPos,
            maxSkinDistanceMeters = 48f,
        )
        assertEquals(1L, coordinator.animeshPoseRevision(401L))
        assertEquals(1L, coordinator.animeshPoseRevision(402L))
        assertEquals(1L, coordinator.animeshPoseRevision(403L))
        assertFalse(coordinator.animeshStateFor(401L)!!.wasBeyondSkinDistance)
        assertTrue(coordinator.animeshStateFor(402L)!!.wasBeyondSkinDistance)
        assertTrue(coordinator.animeshStateFor(403L)!!.wasBeyondSkinDistance)

        // Advance past cadence: near (20m) keeps animating, while 70m and 120m Animesh stay frozen.
        var now = 1_000_000_000L
        repeat(4) {
            now += 150_000_000L
            coordinator.updatePoses(
                scene = scene,
                dt = 0.150f,
                nowNanos = now,
                cameraPos = camPos,
                maxSkinDistanceMeters = 48f,
            )
        }
        assertTrue("In-range Animesh at 20m must keep animating", coordinator.animeshPoseRevision(401L) > 1L)
        assertEquals("Animesh at 70m must stay frozen under 48m cutoff", 1L, coordinator.animeshPoseRevision(402L))
        assertEquals("Animesh at 120m must stay frozen under 48m cutoff", 1L, coordinator.animeshPoseRevision(403L))

        // Move mid Animesh inside 48m range: must refresh immediately on first frame even 8ms later.
        scene.putForTest(
            SimObject(
                localId = 402L,
                fullId = midId,
                pcode = PCode.PRIM,
                position = Vec3(30f, 0f, 25f),
                isAnimesh = true,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            ),
        )
        now += 8_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.008f,
            nowNanos = now,
            cameraPos = camPos,
            maxSkinDistanceMeters = 48f,
        )
        assertEquals("Animesh re-entering 48m skin range must refresh immediately", 2L, coordinator.animeshPoseRevision(402L))
        assertFalse(coordinator.animeshStateFor(402L)!!.wasBeyondSkinDistance)

        // With GPU cutoff (96m), far Animesh at 120m stays frozen, then refreshes immediately when moved to 80m.
        now += 300_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.300f,
            nowNanos = now,
            cameraPos = camPos,
            maxSkinDistanceMeters = 96f,
        )
        assertEquals("Animesh at 120m must stay frozen under 96m cutoff", 1L, coordinator.animeshPoseRevision(403L))

        scene.putForTest(
            SimObject(
                localId = 403L,
                fullId = farId,
                pcode = PCode.PRIM,
                position = Vec3(80f, 0f, 25f),
                isAnimesh = true,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            ),
        )
        now += 8_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.008f,
            nowNanos = now,
            cameraPos = camPos,
            maxSkinDistanceMeters = 96f,
        )
        assertEquals("Animesh re-entering 96m skin range must refresh immediately", 2L, coordinator.animeshPoseRevision(403L))
    }

    @Test
    fun flatListUpdatePosesEnforcesAnimeshSkinDistanceCutoffAndNullCameraSkipsCutoff() {
        val scene = SceneStore()
        val farId = UUID.randomUUID()
        val animId = UUID.randomUUID()
        val camPos = Vec3(0f, 0f, 25f)

        val farObj = SimObject(
            localId = 501L,
            fullId = farId,
            pcode = PCode.PRIM,
            position = Vec3(70f, 0f, 25f),
            isAnimesh = true,
            sculpt = SculptInfo(UUID.randomUUID(), type = 5),
        )
        scene.putForTest(farObj)
        scene.applyObjectAnimation(farId, listOf(animId))

        val coordinator = SharedAvatarPoseCoordinator()

        // Frame 1 via flat-list overload under 48m cutoff.
        coordinator.updatePoses(
            all = listOf(farObj),
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            cameraPos = camPos,
            maxSkinDistanceMeters = 48f,
        )
        assertEquals(1L, coordinator.animeshPoseRevision(501L))
        assertTrue(coordinator.animeshStateFor(501L)!!.wasBeyondSkinDistance)

        // Advance well past cadence via flat-list overload: must remain frozen beyond 48m.
        var now = 1_000_000_000L
        repeat(3) {
            now += 150_000_000L
            coordinator.updatePoses(
                all = listOf(farObj),
                scene = scene,
                dt = 0.150f,
                nowNanos = now,
                cameraPos = camPos,
                maxSkinDistanceMeters = 48f,
            )
        }
        assertEquals("Flat-list updatePoses must freeze Animesh beyond 48m cutoff", 1L, coordinator.animeshPoseRevision(501L))

        // Move inside 48m range via flat-list overload: must refresh immediately even 8ms later.
        val nearObj = farObj.copy(position = Vec3(30f, 0f, 25f))
        scene.putForTest(nearObj)
        now += 8_000_000L
        coordinator.updatePoses(
            all = listOf(nearObj),
            scene = scene,
            dt = 0.008f,
            nowNanos = now,
            cameraPos = camPos,
            maxSkinDistanceMeters = 48f,
        )
        assertEquals("Flat-list updatePoses must refresh Animesh immediately on reentry", 2L, coordinator.animeshPoseRevision(501L))

        // Move back beyond 48m, but call with cameraPos == null: distance cutoff must be skipped.
        scene.putForTest(farObj)
        now += 150_000_000L
        coordinator.updatePoses(
            all = listOf(farObj),
            scene = scene,
            dt = 0.150f,
            nowNanos = now,
            cameraPos = null,
            maxSkinDistanceMeters = 48f,
        )
        assertEquals("Null cameraPos must skip distance cutoff for Animesh", 3L, coordinator.animeshPoseRevision(501L))
    }

    @Test
    fun effectiveMaxAvatarComplexityChangeMarksArcDirtyAndFlipsAutoBystandersWithoutMutatingUserLimit() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val autoBystanderId = UUID.randomUUID()
        val friendBystanderId = UUID.randomUUID()
        val meshAssetId = UUID.randomUUID()

        scene.putForTest(SimObject(localId = 10L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 134f, 25f)))
        scene.putForTest(SimObject(localId = 20L, fullId = autoBystanderId, pcode = PCode.AVATAR, position = Vec3(128f, 136f, 25f)))
        scene.putForTest(SimObject(localId = 30L, fullId = friendBystanderId, pcode = PCode.AVATAR, position = Vec3(128f, 138f, 25f)))

        // Each avatar wears a 32,000-tri mesh -> score = 1,500 + (32,000 * 2.5) + 150 = 81,650.
        for ((attId, ownerId) in listOf(101L to 10L, 201L to 20L, 301L to 30L)) {
            scene.putForTest(
                SimObject(
                    localId = attId,
                    fullId = UUID.randomUUID(),
                    parentId = ownerId,
                    attachmentPoint = 2,
                    pcode = PCode.PRIM,
                    sculpt = SculptInfo(meshAssetId, type = 5),
                ),
            )
        }

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.maxAvatarComplexity = 120_000
        coordinator.avatarOverrides = mapOf(friendBystanderId to AvatarRenderOverride.ALWAYS_RENDER)

        val triLookup: (SimObject) -> Int = { 32_000 }

        // FULL tier: effective ceiling = 120,000 -> score 81,650 stays un-JellyDolled.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            triangleLookup = triLookup,
            meshDecodeVersion = 1L,
            effectiveMaxAvatarComplexity = 120_000,
        )
        assertFalse(coordinator.isJellyDolled(10L))
        assertFalse(coordinator.isJellyDolled(20L))
        assertFalse(coordinator.isJellyDolled(30L))
        assertEquals(120_000, coordinator.maxAvatarComplexity)

        // CONSERVE tier: effective ceiling = 60,000 -> AUTO bystander flips to JellyDoll, self and ALWAYS_RENDER stay rendered.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_016_000_000L,
            ownAvatarId = selfId,
            triangleLookup = triLookup,
            meshDecodeVersion = 1L,
            governorTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            effectiveMaxAvatarComplexity = 60_000,
        )
        assertFalse("Local avatar must never JellyDoll", coordinator.isJellyDolled(10L))
        assertTrue("AUTO bystander above CONSERVE ceiling must JellyDoll", coordinator.isJellyDolled(20L))
        assertFalse("ALWAYS_RENDER friend must stay rendered", coordinator.isJellyDolled(30L))
        assertEquals("User maxAvatarComplexity must not be mutated", 120_000, coordinator.maxAvatarComplexity)

        // BALANCED tier: effective ceiling = 90,000 (release margin = 76,500). Score 81,650 is inside deadband -> stays JellyDolled.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_032_000_000L,
            ownAvatarId = selfId,
            triangleLookup = triLookup,
            meshDecodeVersion = 1L,
            governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            effectiveMaxAvatarComplexity = 90_000,
        )
        assertTrue("Hysteresis must keep bystander JellyDolled inside BALANCED deadband", coordinator.isJellyDolled(20L))
        assertEquals(120_000, coordinator.maxAvatarComplexity)

        // FULL tier recovery: effective ceiling = 120,000 (release margin = 102,000). Score 81,650 < 102,000 -> releases JellyDoll.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_048_000_000L,
            ownAvatarId = selfId,
            triangleLookup = triLookup,
            meshDecodeVersion = 1L,
            governorTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            effectiveMaxAvatarComplexity = 120_000,
        )
        assertFalse("AUTO bystander must exit JellyDoll once score drops below release margin", coordinator.isJellyDolled(20L))
        assertEquals(120_000, coordinator.maxAvatarComplexity)
    }

    @Test
    fun bothWorldRendererAndGlesWorldRendererWireDecodedTrianglesAndThrottlingInputs() {
        val worldRenderer = KotlinPackageSourceLookup.readPackageSource("world", "app.linkpoint.viewer.world")
        val glesRenderer = KotlinPackageSourceLookup.readPackageSources(
            "world" to "app.linkpoint.viewer.world.gles",
            "world" to "app.linkpoint.viewer.world",
        )

        for ((name, src) in listOf("WorldRenderer" to worldRenderer, "GlesWorldRenderer" to glesRenderer)) {
            assertTrue("$name must pass triangleLookup = attachmentTriangleLookup", src.contains("triangleLookup = attachmentTriangleLookup"))
            assertTrue("$name must pass meshDecodeVersion = meshes.decodeCompletionVersion", src.contains("meshDecodeVersion = meshes.decodeCompletionVersion"))
            assertTrue("$name must pass frustumCuller = frustumCuller", src.contains("frustumCuller = frustumCuller"))
            assertTrue("$name must pass batterySaverEnabled = batterySaverEnabled", src.contains("batterySaverEnabled = batterySaverEnabled"))
            assertTrue("$name must peek decoded triangle counts from meshes", src.contains("meshes.peekTriangleCount("))
        }
        assertTrue("WorldRenderer must pass governorTier", worldRenderer.contains("governorTier = budget.tier") && worldRenderer.contains("governorTier = currentBudget.tier"))
        assertTrue("GlesWorldRenderer must pass governorTier = currentBudget.tier", glesRenderer.contains("governorTier = currentBudget.tier"))
    }

    @Test
    fun avatarRotationChangeTriggersRecomputeOnSlopedPlaneButNotFlatPlane() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val pos = Vec3(128f, 128f, 25f)
        val flatPlane = Vec4(0f, 0f, 1f, -24.1f)
        val slopedNormal = Vec3(-0.5f, 0f, 0.8660254f)
        val groundOrigin = Vec3(pos.x, pos.y, pos.z - 0.9f)
        val slopedPlane = Vec4(
            slopedNormal.x,
            slopedNormal.y,
            slopedNormal.z,
            -slopedNormal.dot(groundOrigin),
        )

        scene.putForTest(
            SimObject(
                localId = 10L,
                fullId = selfId,
                pcode = PCode.AVATAR,
                position = pos,
                rotation = Quat.IDENTITY,
                collisionPlane = flatPlane,
            ),
        )

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
        )
        val rev1 = coordinator.stateFor(10L)!!.poseRevision
        assertEquals(1L, rev1)

        // Rotating on a flat horizontal plane within idle cadence must NOT force a recompute.
        scene.putForTest(
            SimObject(
                localId = 10L,
                fullId = selfId,
                pcode = PCode.AVATAR,
                position = pos,
                rotation = Quat.aroundZ((Math.PI / 2.0).toFloat()),
                collisionPlane = flatPlane,
            ),
        )
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_016_000_000L,
            ownAvatarId = selfId,
        )
        assertEquals(
            "Yaw rotation on a flat horizontal plane should not force an idle pose recompute",
            rev1,
            coordinator.stateFor(10L)!!.poseRevision,
        )

        // Switching to a sloped plane triggers recompute immediately via planeChanged.
        scene.putForTest(
            SimObject(
                localId = 10L,
                fullId = selfId,
                pcode = PCode.AVATAR,
                position = pos,
                rotation = Quat.aroundZ((Math.PI / 2.0).toFloat()),
                collisionPlane = slopedPlane,
            ),
        )
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_032_000_000L,
            ownAvatarId = selfId,
        )
        val revOnSlope = coordinator.stateFor(10L)!!.poseRevision
        assertEquals(rev1 + 1L, revOnSlope)

        // Rotating on the same sloped plane within idle cadence MUST trigger immediate recompute.
        scene.putForTest(
            SimObject(
                localId = 10L,
                fullId = selfId,
                pcode = PCode.AVATAR,
                position = pos,
                rotation = Quat.aroundZ(Math.PI.toFloat()),
                collisionPlane = slopedPlane,
            ),
        )
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_048_000_000L,
            ownAvatarId = selfId,
        )
        assertEquals(
            "Yaw rotation on a sloped ground plane must trigger immediate pose recompute",
            revOnSlope + 1L,
            coordinator.stateFor(10L)!!.poseRevision,
        )
    }

    private fun encodeRaisedLegGroundConstrainedAnim(): ByteArray {
        val anim = KeyframeAnim(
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
                    name = "mHipLeft",
                    priority = 4,
                    rotations = listOf(
                        KeyframeAnim.RotKey(0f, Quat.fromAxisAngle(Vec3(0f, 1f, 0f), -0.6f)),
                    ),
                    positions = emptyList(),
                ),
                KeyframeAnim.JointTrack(
                    name = "mKneeLeft",
                    priority = 4,
                    rotations = listOf(
                        KeyframeAnim.RotKey(0f, Quat.IDENTITY),
                    ),
                    positions = emptyList(),
                ),
            ),
        )
        val baseBytes = AnimDecoder.encode(anim)
        // Replace trailing 4-byte constraint count (0) with 1 GROUND_TARGET_VOLUME constraint on L_FOOT.
        val constraintBlockSize = 4 + 2 + 16 + 12 + 16 + 12 + 12 + 16
        val buf = ByteBuffer.allocate(baseBytes.size - 4 + constraintBlockSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(baseBytes, 0, baseBytes.size - 4)
        buf.putInt(1)
        buf.put(2.toByte()) // chainLength
        buf.put(AnimConstraints.CONSTRAINT_TYPE_POINT.toByte())
        fun putFixed16(s: String) {
            val bytes = s.toByteArray(Charsets.UTF_8)
            val padded = ByteArray(16)
            bytes.copyInto(padded, 0, 0, minOf(bytes.size, 16))
            buf.put(padded)
        }
        putFixed16("L_FOOT")
        buf.putFloat(0f)
        buf.putFloat(0f)
        buf.putFloat(0f)
        putFixed16(AnimConstraints.GROUND_TARGET_VOLUME)
        buf.putFloat(0f)
        buf.putFloat(0f)
        buf.putFloat(0f)
        buf.putFloat(0f)
        buf.putFloat(0f)
        buf.putFloat(0f)
        buf.putFloat(0f) // easeInStart
        buf.putFloat(0f) // easeInStop
        buf.putFloat(9f) // easeOutStart
        buf.putFloat(10f) // easeOutStop
        return buf.array()
    }

    private fun buildPreloadedAnimFetcher(scope: CoroutineScope, animId: UUID, animBytes: ByteArray): AnimFetcher {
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
        val fetcher = AnimFetcher(stubHttp, scope, capability = { "https://sim.example/ViewerAsset" })
        runBlocking {
            val decoded = fetcher.request(animId)?.await()?.getOrThrow()
            assertNotNull("Test animation must decode cleanly", decoded)
            assertEquals("Test animation must retain ground constraint", 1, decoded!!.constraints.size)
        }
        return fetcher
    }

    @Test
    fun seatedParentedAvatarTracksWorldRotationWhileSuppressingFloorPlaneAndSlopeRecompute() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val animId = UUID.randomUUID()
            val animFetcher = buildPreloadedAnimFetcher(scope, animId, encodeRaisedLegGroundConstrainedAnim())
            val scene = SceneStore()
            val seatedId = UUID.randomUUID()
            val unparentedId = UUID.randomUUID()
            val unrotatedId = UUID.randomUUID()

            val pos = Vec3(128f, 128f, 25f)
            val rot90 = Quat.aroundZ((Math.PI / 2.0).toFloat())
            val rot180 = Quat.aroundZ(Math.PI.toFloat())
            val groundOrigin = Vec3(pos.x, pos.y, pos.z - 0.9f)
            val normal0 = Vec3(-0.5f, 0f, 0.8660254f)
            val slopedPlane0 = Vec4(
                normal0.x,
                normal0.y,
                normal0.z,
                -normal0.dot(groundOrigin),
            )
            val normal180 = rot180.rotate(normal0)
            val slopedPlane180 = Vec4(
                normal180.x,
                normal180.y,
                normal180.z,
                -normal180.dot(groundOrigin),
            )
            val flatPlane = Vec4(0f, 0f, 1f, -24.1f)

            // Parent seat prim 100 rotated 180° in world space; seated avatar 10 has parent-local Quat.IDENTITY.
            scene.putForTest(
                SimObject(
                    localId = 100L,
                    fullId = UUID.randomUUID(),
                    pcode = PCode.PRIM,
                    position = pos,
                    rotation = rot180,
                ),
            )
            // Parent seat prim 200 at identity rotation for 0°-reference and unrotated-control seated avatars.
            scene.putForTest(
                SimObject(
                    localId = 200L,
                    fullId = UUID.randomUUID(),
                    pcode = PCode.PRIM,
                    position = pos,
                    rotation = Quat.IDENTITY,
                ),
            )
            val avatarScale = Vec3(0.45f, 0.6f, AvatarRig.REST_HEIGHT)
            val seatedAvatar = SimObject(
                localId = 10L,
                fullId = seatedId,
                parentId = 100L,
                pcode = PCode.AVATAR,
                position = Vec3.ZERO,
                scale = avatarScale,
                rotation = Quat.IDENTITY,
                collisionPlane = slopedPlane180,
            )
            scene.putForTest(seatedAvatar)
            scene.putForTest(
                SimObject(
                    localId = 20L,
                    fullId = unparentedId,
                    parentId = 200L,
                    pcode = PCode.AVATAR,
                    position = Vec3.ZERO,
                    scale = avatarScale,
                    rotation = Quat.IDENTITY,
                    collisionPlane = slopedPlane0,
                ),
            )
            scene.putForTest(
                SimObject(
                    localId = 30L,
                    fullId = unrotatedId,
                    parentId = 200L,
                    pcode = PCode.AVATAR,
                    position = Vec3.ZERO,
                    scale = avatarScale,
                    rotation = Quat.IDENTITY,
                    collisionPlane = slopedPlane180,
                ),
            )
            scene.applyAvatarAnimation(seatedId, listOf(animId))
            scene.applyAvatarAnimation(unparentedId, listOf(animId))
            scene.applyAvatarAnimation(unrotatedId, listOf(animId))

            val coordinator = SharedAvatarPoseCoordinator(animFetcher = animFetcher)
            val t0 = 1_000_000_000L
            coordinator.updatePoses(
                scene = scene,
                dt = 0.016f,
                nowNanos = t0,
                ownAvatarId = seatedId,
            )

            val expectedWorldRot = scene.interpolatedWorldTransform(seatedAvatar, t0)!!.second
            assertEquals(
                "Seated avatar lastAvatarRot must track parent-composed world rotation, not parent-local Quat.IDENTITY",
                expectedWorldRot,
                coordinator.stateFor(10L)!!.lastAvatarRot,
            )
            assertEquals(AvatarMotionPose.SIT, coordinator.stateFor(10L)!!.motion)

            // Floor collisionPlane is suppressed for parented avatars, so all three seated avatars keep identical
            // ungrounded foot positions regardless of differing sloped planes or parent rotation.
            val seatedFoot180 = coordinator.poseFor(10L)!!.jointPosition("L_FOOT")
            val seatedFoot0 = coordinator.poseFor(20L)!!.jointPosition("L_FOOT")
            val unrotatedControlFoot = coordinator.poseFor(30L)!!.jointPosition("L_FOOT")
            assertEquals(seatedFoot0.x, seatedFoot180.x, 1e-4f)
            assertEquals(seatedFoot0.y, seatedFoot180.y, 1e-4f)
            assertEquals(seatedFoot0.z, seatedFoot180.z, 1e-4f)
            assertEquals(unrotatedControlFoot.x, seatedFoot180.x, 1e-4f)
            assertEquals(unrotatedControlFoot.y, seatedFoot180.y, 1e-4f)
            assertEquals(unrotatedControlFoot.z, seatedFoot180.z, 1e-4f)

            // Rotating ONLY the parent prim on a sloped plane within active cadence (+4ms < 16ms)
            // updates lastAvatarRot without triggering an unnecessary slope recompute.
            val revBeforeParentTurn = coordinator.stateFor(10L)!!.poseRevision
            scene.putForTest(
                SimObject(
                    localId = 100L,
                    fullId = UUID.randomUUID(),
                    pcode = PCode.PRIM,
                    position = pos,
                    rotation = rot90,
                ),
            )
            val t1 = t0 + 4_000_000L
            coordinator.updatePoses(
                scene = scene,
                dt = 0.004f,
                nowNanos = t1,
                ownAvatarId = seatedId,
            )
            assertEquals(
                "Rotating parent prim of seated avatar with suppressed collisionPlane must not force slope recompute",
                revBeforeParentTurn,
                coordinator.stateFor(10L)!!.poseRevision,
            )
            assertEquals(
                scene.interpolatedWorldTransform(seatedAvatar, t1)!!.second,
                coordinator.stateFor(10L)!!.lastAvatarRot,
            )

            // Changing o.collisionPlane while seated also does not force a planeChanged recompute.
            scene.putForTest(seatedAvatar.copy(collisionPlane = flatPlane))
            val t2 = t1 + 4_000_000L
            coordinator.updatePoses(
                scene = scene,
                dt = 0.004f,
                nowNanos = t2,
                ownAvatarId = seatedId,
            )
            assertEquals(
                "Changing collisionPlane on a seated parented avatar must not force a pose recompute",
                revBeforeParentTurn,
                coordinator.stateFor(10L)!!.poseRevision,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun deadReckonedAngularVelocityUsesWorldRotationForSlopedGroundConstraintAndRecompute() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val animId = UUID.randomUUID()
            val animFetcher = buildPreloadedAnimFetcher(scope, animId, encodeRaisedLegGroundConstrainedAnim())
            val scene = SceneStore()
            val spinningId = UUID.randomUUID()
            val staticRefId = UUID.randomUUID()

            val pos = Vec3(128f, 128f, 25f)
            val flatPlane = Vec4(0f, 0f, 1f, -24.1f)
            val slopedNormal = Vec3(-0.5f, 0f, 0.8660254f)
            val groundOrigin = Vec3(pos.x, pos.y, pos.z - 0.9f)
            val slopedPlane = Vec4(
                slopedNormal.x,
                slopedNormal.y,
                slopedNormal.z,
                -slopedNormal.dot(groundOrigin),
            )

            val t0 = 1_000_000_000L
            val avatarScale = Vec3(0.45f, 0.6f, AvatarRig.REST_HEIGHT)
            val spinningOnFlat = SimObject(
                localId = 10L,
                fullId = spinningId,
                pcode = PCode.AVATAR,
                position = pos,
                scale = avatarScale,
                rotation = Quat.IDENTITY,
                angularVelocity = Vec3(0f, 0f, 2.0f),
                motionTimestampNanos = t0,
                collisionPlane = flatPlane,
            )
            scene.putForTest(spinningOnFlat)

            // Phase 1: throttling & lastAvatarRot tracking with dead-reckoned angular velocity (no custom anims).
            val throttleCoordinator = SharedAvatarPoseCoordinator()
            throttleCoordinator.updatePoses(
                scene = scene,
                dt = 0.016f,
                nowNanos = t0,
                ownAvatarId = spinningId,
            )
            val rev1 = throttleCoordinator.stateFor(10L)!!.poseRevision
            assertEquals(1L, rev1)

            // Advance 16ms (within idle cadence) with unchanged o.rotation == Quat.IDENTITY on a flat plane:
            // dead-reckoned rotation changes, lastAvatarRot updates, but flat plane must NOT force recompute.
            val t1 = t0 + 16_000_000L
            throttleCoordinator.updatePoses(
                scene = scene,
                dt = 0.016f,
                nowNanos = t1,
                ownAvatarId = spinningId,
            )
            val expectedRotT1 = scene.interpolatedWorldTransform(spinningOnFlat, t1)!!.second
            assertNotEquals("Dead-reckoned rotation must advance beyond Quat.IDENTITY", Quat.IDENTITY, expectedRotT1)
            assertEquals(expectedRotT1, throttleCoordinator.stateFor(10L)!!.lastAvatarRot)
            assertEquals(
                "Dead-reckoned angular velocity on a flat plane must not force an idle pose recompute",
                rev1,
                throttleCoordinator.stateFor(10L)!!.poseRevision,
            )

            // Switch to sloped plane (triggers recompute via planeChanged), then advance another 16ms
            // with unchanged o.rotation == Quat.IDENTITY: dead-reckoned rotation must trigger immediate recompute.
            val spinningOnSlope = spinningOnFlat.copy(collisionPlane = slopedPlane)
            scene.putForTest(spinningOnSlope)
            val t2 = t1 + 16_000_000L
            throttleCoordinator.updatePoses(
                scene = scene,
                dt = 0.016f,
                nowNanos = t2,
                ownAvatarId = spinningId,
            )
            val revOnSlope = throttleCoordinator.stateFor(10L)!!.poseRevision
            assertEquals(rev1 + 1L, revOnSlope)

            val t3 = t2 + 16_000_000L
            throttleCoordinator.updatePoses(
                scene = scene,
                dt = 0.016f,
                nowNanos = t3,
                ownAvatarId = spinningId,
            )
            val expectedRotT3 = scene.interpolatedWorldTransform(spinningOnSlope, t3)!!.second
            assertEquals(expectedRotT3, throttleCoordinator.stateFor(10L)!!.lastAvatarRot)
            assertEquals(
                "Dead-reckoned angular velocity on a sloped plane must trigger immediate pose recompute",
                revOnSlope + 1L,
                throttleCoordinator.stateFor(10L)!!.poseRevision,
            )

            // Phase 2: verify ground constraint projection uses dead-reckoned world rotation at t0 + 500ms.
            val tEval = t0 + 500_000_000L
            val expectedDeadReckonedRot = scene.interpolatedWorldTransform(spinningOnSlope, tEval)!!.second
            val unrotatedControlId = UUID.randomUUID()
            scene.putForTest(
                SimObject(
                    localId = 20L,
                    fullId = staticRefId,
                    pcode = PCode.AVATAR,
                    position = pos,
                    scale = avatarScale,
                    rotation = expectedDeadReckonedRot,
                    collisionPlane = slopedPlane,
                ),
            )
            scene.putForTest(
                SimObject(
                    localId = 30L,
                    fullId = unrotatedControlId,
                    pcode = PCode.AVATAR,
                    position = pos,
                    scale = avatarScale,
                    rotation = Quat.IDENTITY,
                    collisionPlane = slopedPlane,
                ),
            )
            scene.applyAvatarAnimation(spinningId, listOf(animId))
            scene.applyAvatarAnimation(staticRefId, listOf(animId))
            scene.applyAvatarAnimation(unrotatedControlId, listOf(animId))

            val animCoordinator = SharedAvatarPoseCoordinator(animFetcher = animFetcher)
            animCoordinator.updatePoses(
                scene = scene,
                dt = 0.016f,
                nowNanos = tEval,
                ownAvatarId = spinningId,
            )
            val deadReckonedFoot = animCoordinator.poseFor(10L)!!.jointPosition("L_FOOT")
            val staticRefFoot = animCoordinator.poseFor(20L)!!.jointPosition("L_FOOT")
            val unrotatedControlFoot = animCoordinator.poseFor(30L)!!.jointPosition("L_FOOT")
            assertEquals("Dead-reckoned avatar L_FOOT.x must match static avatar at extrapolated yaw", staticRefFoot.x, deadReckonedFoot.x, 1e-4f)
            assertEquals("Dead-reckoned avatar L_FOOT.y must match static avatar at extrapolated yaw", staticRefFoot.y, deadReckonedFoot.y, 1e-4f)
            assertEquals("Dead-reckoned avatar L_FOOT.z must match static avatar at extrapolated yaw", staticRefFoot.z, deadReckonedFoot.z, 1e-4f)
            assertTrue(
                "Dead-reckoned avatar L_FOOT must diverge from unrotated Quat.IDENTITY ground projection",
                (deadReckonedFoot - unrotatedControlFoot).length() > 0.02f,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun nonSelfCadenceMultiplierAndResolveSkinCadenceRespectDegradationPriorityAndBatterySaver() {
        val base = SharedAvatarPoseCoordinator.ACTIVE_SKIN_INTERVAL_NS

        // FULL tier always stays 1x unless battery saver is enabled.
        for (priority in GovernorDegradationPriority.entries) {
            assertEquals(1L, nonSelfCadenceMultiplier(false, AdaptiveFrameGovernor.BudgetTier.FULL, priority))
            assertEquals(3L, nonSelfCadenceMultiplier(true, AdaptiveFrameGovernor.BudgetTier.FULL, priority))
        }

        // BALANCED tier: PROTECT_AVATARS stays 1x, BALANCED & PROTECT_WORLD throttle 2x.
        assertEquals(1L, nonSelfCadenceMultiplier(false, AdaptiveFrameGovernor.BudgetTier.BALANCED, GovernorDegradationPriority.PROTECT_AVATARS))
        assertEquals(2L, nonSelfCadenceMultiplier(false, AdaptiveFrameGovernor.BudgetTier.BALANCED, GovernorDegradationPriority.BALANCED))
        assertEquals(2L, nonSelfCadenceMultiplier(false, AdaptiveFrameGovernor.BudgetTier.BALANCED, GovernorDegradationPriority.PROTECT_WORLD))

        // CONSERVE tier: PROTECT_AVATARS throttles 2x, BALANCED & PROTECT_WORLD throttle 3x.
        assertEquals(2L, nonSelfCadenceMultiplier(false, AdaptiveFrameGovernor.BudgetTier.CONSERVE, GovernorDegradationPriority.PROTECT_AVATARS))
        assertEquals(3L, nonSelfCadenceMultiplier(false, AdaptiveFrameGovernor.BudgetTier.CONSERVE, GovernorDegradationPriority.BALANCED))
        assertEquals(3L, nonSelfCadenceMultiplier(false, AdaptiveFrameGovernor.BudgetTier.CONSERVE, GovernorDegradationPriority.PROTECT_WORLD))

        // Battery saver takes precedence over PROTECT_AVATARS across all governor tiers.
        for (tier in AdaptiveFrameGovernor.BudgetTier.entries) {
            assertEquals(3L, nonSelfCadenceMultiplier(true, tier, GovernorDegradationPriority.PROTECT_AVATARS))
        }

        // resolveSkinCadenceNs forwards priority for non-self and leaves self untouched.
        assertEquals(
            base,
            resolveSkinCadenceNs(
                baseCadenceNs = base,
                isSelf = false,
                isJellyDolled = false,
                camDistSq = 16f,
                batterySaverEnabled = false,
                governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
            ),
        )
        assertEquals(
            base * 2L,
            resolveSkinCadenceNs(
                baseCadenceNs = base,
                isSelf = false,
                isJellyDolled = false,
                camDistSq = 16f,
                batterySaverEnabled = false,
                governorTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
            ),
        )
        assertEquals(
            base * 3L,
            resolveSkinCadenceNs(
                baseCadenceNs = base,
                isSelf = false,
                isJellyDolled = false,
                camDistSq = 16f,
                batterySaverEnabled = true,
                governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
            ),
        )
        assertEquals(
            base,
            resolveSkinCadenceNs(
                baseCadenceNs = base,
                isSelf = true,
                isJellyDolled = false,
                camDistSq = 16f,
                batterySaverEnabled = true,
                governorTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                degradationPriority = GovernorDegradationPriority.PROTECT_WORLD,
            ),
        )
    }

    @Test
    fun protectAvatarsPreservesRemoteAvatarAndWornAnimeshCadenceWhileKeepingWorldAnimeshBalanced() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val remoteId = UUID.randomUUID()
        val wornAnimeshId = UUID.randomUUID()
        val worldAnimeshId = UUID.randomUUID()
        val animId = UUID.randomUUID()
        val camPos = Vec3(128f, 128f, 25f)

        scene.putForTest(SimObject(localId = 10L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 130f, 25f)))
        scene.putForTest(SimObject(localId = 20L, fullId = remoteId, pcode = PCode.AVATAR, position = Vec3(128f, 132f, 25f)))
        scene.putForTest(
            SimObject(
                localId = 200L,
                fullId = wornAnimeshId,
                parentId = 20L,
                attachmentPoint = 1,
                pcode = PCode.PRIM,
                position = Vec3.ZERO,
                isAnimesh = true,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 300L,
                fullId = worldAnimeshId,
                pcode = PCode.PRIM,
                position = Vec3(128f, 133f, 25f),
                isAnimesh = true,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            ),
        )
        scene.applyAvatarAnimation(remoteId, listOf(animId))
        scene.applyObjectAnimation(wornAnimeshId, listOf(animId))
        scene.applyObjectAnimation(worldAnimeshId, listOf(animId))

        val coordinator = SharedAvatarPoseCoordinator()
        val activeNs = SharedAvatarPoseCoordinator.ACTIVE_SKIN_INTERVAL_NS
        var now = 1_000_000_000L

        // Initial frame computes all poses.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = now,
            ownAvatarId = selfId,
            cameraPos = camPos,
            governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )
        assertEquals(1L, coordinator.stateFor(20L)!!.poseRevision)
        assertEquals(1L, coordinator.animeshPoseRevision(200L))
        assertEquals(1L, coordinator.animeshPoseRevision(300L))

        // BALANCED + PROTECT_AVATARS: after 1x active interval, remote avatar & worn animesh update (1x),
        // while world animesh stays on BALANCED (2x).
        now += activeNs
        coordinator.updatePoses(
            scene = scene,
            dt = 0.034f,
            nowNanos = now,
            ownAvatarId = selfId,
            cameraPos = camPos,
            governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )
        assertEquals("Remote avatar should update at 1x under BALANCED + PROTECT_AVATARS", 2L, coordinator.stateFor(20L)!!.poseRevision)
        assertEquals("Worn animesh should update at 1x under BALANCED + PROTECT_AVATARS", 2L, coordinator.animeshPoseRevision(200L))
        assertEquals("World animesh must remain throttled to 2x under BALANCED + PROTECT_AVATARS", 1L, coordinator.animeshPoseRevision(300L))

        // After another 1x interval (total 2x since world animesh's last update), world animesh updates.
        now += activeNs
        coordinator.updatePoses(
            scene = scene,
            dt = 0.034f,
            nowNanos = now,
            ownAvatarId = selfId,
            cameraPos = camPos,
            governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )
        assertEquals(3L, coordinator.stateFor(20L)!!.poseRevision)
        assertEquals(3L, coordinator.animeshPoseRevision(200L))
        assertEquals(2L, coordinator.animeshPoseRevision(300L))

        // CONSERVE + PROTECT_AVATARS: after 2x active interval, remote avatar & worn animesh update (2x),
        // while world animesh remains throttled to 3x.
        now += activeNs * 2L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.067f,
            nowNanos = now,
            ownAvatarId = selfId,
            cameraPos = camPos,
            governorTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )
        assertEquals("Remote avatar should update at 2x under CONSERVE + PROTECT_AVATARS", 4L, coordinator.stateFor(20L)!!.poseRevision)
        assertEquals("Worn animesh should update at 2x under CONSERVE + PROTECT_AVATARS", 4L, coordinator.animeshPoseRevision(200L))
        assertEquals("World animesh must remain throttled to 3x under CONSERVE + PROTECT_AVATARS", 2L, coordinator.animeshPoseRevision(300L))

        // After 1 more interval (total 3x for world animesh), world animesh updates while remote/worn wait for 2x.
        now += activeNs
        coordinator.updatePoses(
            scene = scene,
            dt = 0.034f,
            nowNanos = now,
            ownAvatarId = selfId,
            cameraPos = camPos,
            governorTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )
        assertEquals(4L, coordinator.stateFor(20L)!!.poseRevision)
        assertEquals(4L, coordinator.animeshPoseRevision(200L))
        assertEquals(3L, coordinator.animeshPoseRevision(300L))

        // Battery Saver overrides PROTECT_AVATARS (3x for remote avatar and worn animesh as well).
        // At 2x elapsed since their last update (rev 4), both must stay throttled; at 3x elapsed, both update.
        now += activeNs
        coordinator.updatePoses(
            scene = scene,
            dt = 0.034f,
            nowNanos = now,
            ownAvatarId = selfId,
            cameraPos = camPos,
            batterySaverEnabled = true,
            governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )
        assertEquals("Battery saver must enforce 3x on remote avatar even with PROTECT_AVATARS", 4L, coordinator.stateFor(20L)!!.poseRevision)
        assertEquals("Battery saver must enforce 3x on worn animesh even with PROTECT_AVATARS", 4L, coordinator.animeshPoseRevision(200L))

        now += activeNs
        coordinator.updatePoses(
            scene = scene,
            dt = 0.034f,
            nowNanos = now,
            ownAvatarId = selfId,
            cameraPos = camPos,
            batterySaverEnabled = true,
            governorTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            degradationPriority = GovernorDegradationPriority.PROTECT_AVATARS,
        )
        assertEquals("Remote avatar should update once 3x battery saver interval elapses", 5L, coordinator.stateFor(20L)!!.poseRevision)
        assertEquals("Worn animesh should update once 3x battery saver interval elapses", 5L, coordinator.animeshPoseRevision(200L))
    }
}
