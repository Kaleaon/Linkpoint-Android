package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedPlanarMirror
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.RenderSettingBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class SharedAvatarCrowdPolicyVisibilityTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val eye = Vec3(128f, 128f, 25f)

    private fun lookingNorthPose(cameraEye: Vec3 = eye): CameraPose = CameraPose(
        eye = cameraEye,
        center = Vec3(cameraEye.x, cameraEye.y + 10f, cameraEye.z),
        up = Vec3(0f, 0f, 1f),
        fovYDegrees = 60f,
    )

    private fun lookingNorthCuller(cameraEye: Vec3 = eye, far: Float = 128f): FrustumCuller = FrustumCuller.fromCamera(
        pose = lookingNorthPose(cameraEye),
        aspect = 16f / 9f,
        near = 0.25f,
        far = far,
    )

    private fun mirrorReflectingBehindCamera(cameraEye: Vec3 = eye): SecondaryPassVisibilityVolumes {
        val mirror = ResolvedPlanarMirror(
            localId = 900L,
            planePoint = Vec3(cameraEye.x, cameraEye.y + 6f, cameraEye.z),
            planeNormal = Vec3(0f, -1f, 0f),
            scale = Vec3(6f, 0.1f, 4f),
            clipDistance = 0.1f,
            ambiance = 0f,
            isDynamic = true,
            distSq = 36f,
        )
        return SecondaryPassVisibilityVolumes().apply {
            planarMirrorFrustum = SecondaryPassVisibilityVolumes.buildPlanarMirrorFrustum(
                cameraPose = lookingNorthPose(cameraEye),
                mirror = mirror,
                cullFovDegrees = 68f,
                aspect = 16f / 9f,
                cameraNear = 0.25f,
                far = 128f,
            )
        }
    }

    @Test
    fun `resolveCrowdDemotedAvatars skips off-screen avatars so visible ones keep cap slots`() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        scene.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 129f, 25f)))

        // 6 closer avatars behind the camera (-Y: 5m..10m behind)
        val behindIds = (1..6).map { idx ->
            val id = 100L + idx
            scene.putForTest(
                SimObject(
                    localId = id,
                    fullId = UUID.randomUUID(),
                    pcode = PCode.AVATAR,
                    position = Vec3(128f, 128f - 4f - idx, 25f),
                ),
            )
            id
        }
        // 4 farther avatars in front of the camera (+Y: 16m..22m ahead)
        val visibleIds = (1..4).map { idx ->
            val id = 200L + idx
            scene.putForTest(
                SimObject(
                    localId = id,
                    fullId = UUID.randomUUID(),
                    pcode = PCode.AVATAR,
                    position = Vec3(128f, 128f + 14f + idx * 2f, 25f),
                ),
            )
            id
        }

        val coordinator = SharedAvatarPoseCoordinator()
        val culler = lookingNorthCuller()
        coordinator.resolveCrowdDemotedAvatars(
            avatars = scene.avatars(),
            scene = scene,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = eye,
            maxNonImpostorAvatars = 4,
            frustumCuller = culler,
        )

        for (id in visibleIds) {
            assertFalse("Visible avatar $id must not be demoted", id in coordinator.crowdDemotedAvatarIds)
        }
        for (id in behindIds) {
            assertTrue("Off-screen avatar $id must be marked demoted when skipped", id in coordinator.crowdDemotedAvatarIds)
        }

        // Null frustumCuller falls back to distance-only ranking without crashing.
        coordinator.resolveCrowdDemotedAvatars(
            avatars = scene.avatars(),
            scene = scene,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = eye,
            maxNonImpostorAvatars = 4,
            frustumCuller = null,
        )
        assertEquals(6, coordinator.crowdDemotedAvatarIds.size)
        for (id in behindIds.take(4)) {
            assertFalse("Distance-only fallback keeps 4 closest avatars", id in coordinator.crowdDemotedAvatarIds)
        }
        for (id in visibleIds) {
            assertTrue("Distance-only fallback demotes farther avatars", id in coordinator.crowdDemotedAvatarIds)
        }
    }

    @Test
    fun `MATCH_WORLD draw distance prevents distant priority and friend avatars from demoting visible in-range avatars`() {
        val quality = SharedAvatarQualityPolicy.resolve(
            tierPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD),
            budget = AdaptiveFrameGovernor(deviceTier = DeviceTier.STANDARD).currentSnapshot,
            worldLodFactor = 1.0f,
            worldDrawDistanceMeters = 64f,
            userAvatarDrawDistanceMeters = RenderSettingBounds.AVATAR_DRAW_DISTANCE_MATCH_WORLD,
        )
        assertNull(
            "MATCH_WORLD at full budget resolves effectiveAvatarDrawDistanceMeters to null",
            quality.effectiveAvatarDrawDistanceMeters,
        )

        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val distantAlwaysRenderId = UUID.randomUUID()
        val distantFriendId = UUID.randomUUID()
        scene.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 129f, 25f)))

        // 2 visible standard avatars within 64m world draw distance (12m, 16m).
        scene.putForTest(SimObject(localId = 10L, fullId = UUID.randomUUID(), pcode = PCode.AVATAR, position = Vec3(128f, 140f, 25f)))
        scene.putForTest(SimObject(localId = 11L, fullId = UUID.randomUUID(), pcode = PCode.AVATAR, position = Vec3(128f, 144f, 25f)))

        // 2 priority/friend avatars inside the frustum direction but beyond 64m world draw distance (80m, 90m).
        scene.putForTest(SimObject(localId = 20L, fullId = distantAlwaysRenderId, pcode = PCode.AVATAR, position = Vec3(128f, 208f, 25f)))
        scene.putForTest(SimObject(localId = 21L, fullId = distantFriendId, pcode = PCode.AVATAR, position = Vec3(128f, 218f, 25f)))

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.alwaysShowFriends = true
        coordinator.friendAvatarIds = setOf(distantFriendId)
        coordinator.avatarOverrides = mapOf(distantAlwaysRenderId to AvatarRenderOverride.ALWAYS_RENDER)

        val culler = lookingNorthCuller(far = 128f)
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = eye,
            frustumCuller = culler,
            maxNonImpostorAvatars = 2,
            maxAvatarDistanceMeters = quality.effectiveAvatarDrawDistanceMeters,
            worldDrawDistanceMeters = 64f,
        )

        assertFalse("In-range visible avatar 10 must stay non-demoted", coordinator.isJellyDolled(10L))
        assertFalse("In-range visible avatar 11 must stay non-demoted", coordinator.isJellyDolled(11L))
        assertTrue("Out-of-range ALWAYS_RENDER avatar must be marked demoted", coordinator.isJellyDolled(20L))
        assertTrue("Out-of-range friend avatar must be marked demoted", coordinator.isJellyDolled(21L))
    }

    @Test
    fun `avatars and world animesh visible only in secondaryVisibility reflection volume stay eligible for crowd slots`() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        scene.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 129f, 25f)))

        // Reflected avatar behind camera at y = 120 (inside mirror frustum) and unreflected off-screen avatar far to the side.
        scene.putForTest(SimObject(localId = 10L, fullId = UUID.randomUUID(), pcode = PCode.AVATAR, position = Vec3(128f, 120f, 25f)))
        scene.putForTest(SimObject(localId = 11L, fullId = UUID.randomUUID(), pcode = PCode.AVATAR, position = Vec3(180f, 120f, 25f)))
        // One visible avatar in front of camera.
        scene.putForTest(SimObject(localId = 12L, fullId = UUID.randomUUID(), pcode = PCode.AVATAR, position = Vec3(128f, 138f, 25f)))

        // Reflected world animesh behind camera at y = 120 and unreflected off-screen animesh at x = 180.
        val reflectedAnimeshUuid = UUID.randomUUID()
        val hiddenAnimeshUuid = UUID.randomUUID()
        scene.putForTest(
            SimObject(
                localId = 50L,
                fullId = reflectedAnimeshUuid,
                pcode = PCode.PRIM,
                position = Vec3(128f, 120f, 25f),
                isAnimesh = true,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 51L,
                fullId = hiddenAnimeshUuid,
                pcode = PCode.PRIM,
                position = Vec3(180f, 120f, 25f),
                isAnimesh = true,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            ),
        )
        scene.applyObjectAnimation(reflectedAnimeshUuid, listOf(UUID.randomUUID()))
        scene.applyObjectAnimation(hiddenAnimeshUuid, listOf(UUID.randomUUID()))

        val mainCuller = lookingNorthCuller()
        val secondary = mirrorReflectingBehindCamera()
        assertFalse(mainCuller.intersectsSphere(128f, 120f, 25f, 2.0f))
        assertTrue(secondary.intersectsAny(128f, 120f, 25f, 2.0f))
        assertFalse(secondary.intersectsAny(180f, 120f, 25f, 2.0f))

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = eye,
            frustumCuller = mainCuller,
            secondaryVisibility = secondary,
            maxNonImpostorAvatars = 2,
            maxActiveWorldAnimesh = 1,
            worldDrawDistanceMeters = 128f,
        )

        assertFalse("Main-frustum avatar must stay active", coordinator.isJellyDolled(12L))
        assertFalse("Mirror-reflected avatar must remain eligible and non-demoted", coordinator.isJellyDolled(10L))
        assertTrue("Unreflected off-screen avatar must be demoted", coordinator.isJellyDolled(11L))

        assertFalse("Mirror-reflected world animesh must stay active", coordinator.isWorldAnimeshFrozen(50L))
        assertTrue("Unreflected off-screen world animesh must be frozen", coordinator.isWorldAnimeshFrozen(51L))
    }

    @Test
    fun `resolveCrowdFrozenWorldAnimesh filters by frustum, worldDrawDistanceMeters, and animeshCullRadiusLookup`() {
        val scene = SceneStore()
        // 4 closer animesh behind camera (-Y: 5m..8m behind)
        val behindIds = (1..4).map { idx ->
            val id = 300L + idx
            val fullId = UUID.randomUUID()
            scene.putForTest(
                SimObject(
                    localId = id,
                    fullId = fullId,
                    pcode = PCode.PRIM,
                    position = Vec3(128f, 128f - 4f - idx, 25f),
                    isAnimesh = true,
                    sculpt = SculptInfo(UUID.randomUUID(), type = 5),
                ),
            )
            scene.applyObjectAnimation(fullId, listOf(UUID.randomUUID()))
            id
        }
        // 2 visible animesh in front of camera (+Y: 16m, 20m ahead)
        val visibleIds = (1..2).map { idx ->
            val id = 400L + idx
            val fullId = UUID.randomUUID()
            scene.putForTest(
                SimObject(
                    localId = id,
                    fullId = fullId,
                    pcode = PCode.PRIM,
                    position = Vec3(128f, 128f + 12f + idx * 4f, 25f),
                    isAnimesh = true,
                    sculpt = SculptInfo(UUID.randomUUID(), type = 5),
                ),
            )
            scene.applyObjectAnimation(fullId, listOf(UUID.randomUUID()))
            id
        }
        // 1 visible-direction animesh beyond world draw distance (90m ahead)
        val farAnimeshId = 450L
        scene.putForTest(
            SimObject(
                localId = farAnimeshId,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(128f, 218f, 25f),
                isAnimesh = true,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            ),
        )

        val coordinator = SharedAvatarPoseCoordinator()
        val culler = lookingNorthCuller(far = 128f)
        val roots = scene.animeshObjects().toList()

        coordinator.resolveCrowdFrozenWorldAnimesh(
            animeshRoots = roots,
            scene = scene,
            nowNanos = 1_000_000_000L,
            cameraPos = eye,
            maxActiveWorldAnimesh = 2,
            frustumCuller = culler,
            worldDrawDistanceMeters = 64f,
        )

        for (id in visibleIds) {
            assertFalse("Visible in-range world animesh $id must stay active", id in coordinator.crowdFrozenAnimeshIds)
        }
        for (id in behindIds) {
            assertTrue("Off-screen world animesh $id must be marked frozen", id in coordinator.crowdFrozenAnimeshIds)
        }
        assertTrue("Out-of-range world animesh must be marked frozen", farAnimeshId in coordinator.crowdFrozenAnimeshIds)

        // When animeshCullRadiusLookup gives the first behind-camera animesh (at 5m behind) a large posed radius (6.5m)
        // that reaches into the frustum, it becomes eligible and wins a slot ahead of the farther visible animesh (20m).
        val wideRadiusId = behindIds.first()
        coordinator.resolveCrowdFrozenWorldAnimesh(
            animeshRoots = roots,
            scene = scene,
            nowNanos = 1_000_000_000L,
            cameraPos = eye,
            maxActiveWorldAnimesh = 2,
            frustumCuller = culler,
            worldDrawDistanceMeters = 64f,
            animeshCullRadiusLookup = { id -> if (id == wideRadiusId) 6.5f else null },
        )
        assertFalse(
            "Animesh intersecting frustum via animeshCullRadiusLookup must stay active",
            wideRadiusId in coordinator.crowdFrozenAnimeshIds,
        )
        assertFalse("Closest front animesh keeps the 2nd slot", visibleIds[0] in coordinator.crowdFrozenAnimeshIds)
        assertTrue("Farther front animesh yields to closer frustum-intersecting animesh", visibleIds[1] in coordinator.crowdFrozenAnimeshIds)
    }

    @Test
    fun `both updatePoses overloads apply identical frustum and draw-distance crowd gating for avatars and animesh`() {
        fun buildScene(): Triple<SceneStore, UUID, List<Long>> {
            val scene = SceneStore()
            val selfId = UUID.randomUUID()
            scene.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 129f, 25f)))
            // 6 closer avatars behind camera
            for (idx in 1..6) {
                scene.putForTest(
                    SimObject(
                        localId = 100L + idx,
                        fullId = UUID.randomUUID(),
                        pcode = PCode.AVATAR,
                        position = Vec3(128f, 128f - 4f - idx, 25f),
                    ),
                )
            }
            // 4 visible avatars in front of camera
            val visibleAvatarIds = (1..4).map { idx ->
                val id = 200L + idx
                scene.putForTest(
                    SimObject(
                        localId = id,
                        fullId = UUID.randomUUID(),
                        pcode = PCode.AVATAR,
                        position = Vec3(128f, 128f + 14f + idx * 2f, 25f),
                    ),
                )
                id
            }
            // 4 closer world animesh behind camera
            for (idx in 1..4) {
                val id = 300L + idx
                val fullId = UUID.randomUUID()
                scene.putForTest(
                    SimObject(
                        localId = id,
                        fullId = fullId,
                        pcode = PCode.PRIM,
                        position = Vec3(128f, 128f - 4f - idx, 25f),
                        isAnimesh = true,
                        sculpt = SculptInfo(UUID.randomUUID(), type = 5),
                    ),
                )
                scene.applyObjectAnimation(fullId, listOf(UUID.randomUUID()))
            }
            // 2 visible world animesh in front of camera
            for (idx in 1..2) {
                val id = 400L + idx
                val fullId = UUID.randomUUID()
                scene.putForTest(
                    SimObject(
                        localId = id,
                        fullId = fullId,
                        pcode = PCode.PRIM,
                        position = Vec3(128f, 128f + 14f + idx * 3f, 25f),
                        isAnimesh = true,
                        sculpt = SculptInfo(UUID.randomUUID(), type = 5),
                    ),
                )
                scene.applyObjectAnimation(fullId, listOf(UUID.randomUUID()))
            }
            return Triple(scene, selfId, visibleAvatarIds)
        }

        val culler = lookingNorthCuller()

        // Overload 1: indexed updatePoses(scene = ...)
        val (indexedScene, indexedSelfId, indexedVisibleAvatars) = buildScene()
        val indexedCoord = SharedAvatarPoseCoordinator()
        indexedCoord.updatePoses(
            scene = indexedScene,
            dt = 0.050f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = indexedSelfId,
            cameraPos = eye,
            frustumCuller = culler,
            maxNonImpostorAvatars = 4,
            maxActiveWorldAnimesh = 2,
            worldDrawDistanceMeters = 64f,
        )

        // Overload 2: list-based updatePoses(all = ..., scene = ...)
        val (listScene, listSelfId, listVisibleAvatars) = buildScene()
        val listCoord = SharedAvatarPoseCoordinator()
        listCoord.updatePoses(
            all = listScene.snapshot(),
            scene = listScene,
            dt = 0.050f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = listSelfId,
            cameraPos = eye,
            frustumCuller = culler,
            maxNonImpostorAvatars = 4,
            maxActiveWorldAnimesh = 2,
            worldDrawDistanceMeters = 64f,
        )

        for ((label, coord, visibleAvatars) in listOf(
            Triple("indexed", indexedCoord, indexedVisibleAvatars),
            Triple("list", listCoord, listVisibleAvatars),
        )) {
            assertFalse("$label: self avatar stays non-demoted", coord.isJellyDolled(1L))
            for (id in visibleAvatars) {
                assertFalse("$label: visible avatar $id must stay non-demoted", coord.isJellyDolled(id))
            }
            for (id in 101L..106L) {
                assertTrue("$label: off-screen avatar $id must be demoted", coord.isJellyDolled(id))
            }
            assertEquals("$label: active world animesh count must be 2", 2, coord.activeWorldAnimeshCount())
            assertFalse("$label: visible animesh 401 must stay active", coord.isWorldAnimeshFrozen(401L))
            assertFalse("$label: visible animesh 402 must stay active", coord.isWorldAnimeshFrozen(402L))
            for (id in 301L..304L) {
                assertTrue("$label: off-screen animesh $id must be frozen", coord.isWorldAnimeshFrozen(id))
            }
        }
    }

    @Test
    fun `active avatar and world animesh moving off-screen are evicted immediately instead of keeping stale slots`() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val remoteId = UUID.randomUUID()
        val animeshId = UUID.randomUUID()

        scene.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 129f, 25f)))
        scene.putForTest(SimObject(localId = 10L, fullId = remoteId, pcode = PCode.AVATAR, position = Vec3(128f, 138f, 25f)))
        scene.putForTest(
            SimObject(
                localId = 50L,
                fullId = animeshId,
                pcode = PCode.PRIM,
                position = Vec3(128f, 138f, 25f),
                isAnimesh = true,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            ),
        )
        scene.applyObjectAnimation(animeshId, listOf(UUID.randomUUID()))

        val coordinator = SharedAvatarPoseCoordinator()
        val culler = lookingNorthCuller()

        // Frame 1: both are in front of the camera -> both active (even with cap = 4 and cap = 2).
        coordinator.updatePoses(
            scene = scene,
            dt = 0.050f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = eye,
            frustumCuller = culler,
            maxNonImpostorAvatars = 4,
            maxActiveWorldAnimesh = 2,
            worldDrawDistanceMeters = 64f,
        )
        assertFalse(coordinator.isJellyDolled(10L))
        assertFalse(coordinator.isWorldAnimeshFrozen(50L))
        assertEquals(1, coordinator.activeWorldAnimeshCount())

        // Frame 2: both move behind the camera -> must be demoted/frozen even though 0 visible candidates remain.
        scene.putForTest(SimObject(localId = 10L, fullId = remoteId, pcode = PCode.AVATAR, position = Vec3(128f, 118f, 25f)))
        scene.putForTest(
            SimObject(
                localId = 50L,
                fullId = animeshId,
                pcode = PCode.PRIM,
                position = Vec3(128f, 118f, 25f),
                isAnimesh = true,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            ),
        )
        coordinator.updatePoses(
            scene = scene,
            dt = 0.200f,
            nowNanos = 1_200_000_000L,
            ownAvatarId = selfId,
            cameraPos = eye,
            frustumCuller = culler,
            maxNonImpostorAvatars = 4,
            maxActiveWorldAnimesh = 2,
            worldDrawDistanceMeters = 64f,
        )
        assertTrue("Off-screen avatar must not keep stale active slot", coordinator.isJellyDolled(10L))
        assertTrue("Off-screen world animesh must not keep stale active slot", coordinator.isWorldAnimeshFrozen(50L))
        assertEquals(0, coordinator.activeWorldAnimeshCount())
    }

    @Test
    fun `isolated avatar remains exempt from frustum and world draw distance crowd demotion`() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val isolatedId = UUID.randomUUID()
        scene.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 129f, 25f)))
        // Isolated avatar behind camera and beyond 64m world draw distance (80m behind).
        scene.putForTest(SimObject(localId = 20L, fullId = isolatedId, pcode = PCode.AVATAR, position = Vec3(128f, 48f, 25f)))

        val coordinator = SharedAvatarPoseCoordinator()
        val culler = lookingNorthCuller()
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = eye,
            frustumCuller = culler,
            maxNonImpostorAvatars = 2,
            isolatedLocalId = 20L,
            worldDrawDistanceMeters = 64f,
        )

        assertFalse("Isolated avatar must remain exempt from frustum and draw-distance demotion", coordinator.isJellyDolled(20L))
    }
}
