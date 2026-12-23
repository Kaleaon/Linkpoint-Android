package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AssetBlacklistStore
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.GriefGuardCoordinator
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.RenderTierPolicy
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

class SharedAvatarPoseCoordinatorCrowdCapTest {
    private val camPos = Vec3(128f, 128f, 25f)

    @Test
    fun `30-avatar scene caps non-impostor non-self avatars to tier limit by camera distance`() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        scene.putForTest(
            SimObject(
                localId = 1L,
                fullId = selfId,
                pcode = PCode.AVATAR,
                position = Vec3(128f, 129f, 25f),
            ),
        )
        val otherLocalIds = (1..30).map { idx ->
            val localId = 100L + idx
            scene.putForTest(
                SimObject(
                    localId = localId,
                    fullId = UUID.randomUUID(),
                    pcode = PCode.AVATAR,
                    position = Vec3(128f, 128f + idx * 1.5f, 25f),
                ),
            )
            localId
        }

        val coordinator = SharedAvatarPoseCoordinator()
        val versionBefore = coordinator.jellyDollStateVersion
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxNonImpostorAvatars = 6,
        )

        assertFalse("Self avatar must never be JellyDolled", coordinator.isJellyDolled(1L))
        val nonImpostorOthers = otherLocalIds.filter { !coordinator.isJellyDolled(it) }
        val demotedOthers = otherLocalIds.filter { coordinator.isJellyDolled(it) }
        assertEquals(6, nonImpostorOthers.size)
        assertEquals(24, demotedOthers.size)
        assertEquals(otherLocalIds.take(6), nonImpostorOthers)
        assertTrue(
            "JellyDoll state version must increment when crowd-cap demotions occur",
            coordinator.jellyDollStateVersion > versionBefore,
        )
    }

    @Test
    fun `ALWAYS_RENDER override exempts distant friend unless quarantined or forceJellyDollNonSelf`() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val friendId = UUID.randomUUID()
        scene.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 129f, 25f)))
        for (i in 1..10) {
            scene.putForTest(
                SimObject(
                    localId = 100L + i,
                    fullId = UUID.randomUUID(),
                    pcode = PCode.AVATAR,
                    position = Vec3(128f, 128f + i * 2f, 25f),
                ),
            )
        }
        // Distant friend beyond all 10 other avatars.
        scene.putForTest(
            SimObject(
                localId = 200L,
                fullId = friendId,
                pcode = PCode.AVATAR,
                position = Vec3(128f, 170f, 25f),
            ),
        )

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.avatarOverrides = mapOf(friendId to AvatarRenderOverride.ALWAYS_RENDER)

        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxNonImpostorAvatars = 4,
        )

        assertFalse("ALWAYS_RENDER friend must be exempt from crowd-cap demotion", coordinator.isJellyDolled(200L))
        val nonImpostorNonSelf = (101L..110L).count { !coordinator.isJellyDolled(it) } +
            if (!coordinator.isJellyDolled(200L)) 1 else 0
        assertEquals("Total non-impostor non-self avatars stays within cap of 4", 4, nonImpostorNonSelf)

        // Enabling forceJellyDollNonSelf overrides ALWAYS_RENDER.
        coordinator.forceJellyDollNonSelf = true
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_016_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxNonImpostorAvatars = 4,
        )
        assertTrue("forceJellyDollNonSelf must demote ALWAYS_RENDER friend", coordinator.isJellyDolled(200L))
        assertFalse("Self avatar remains exempt under forceJellyDollNonSelf", coordinator.isJellyDolled(1L))

        // Clearing forceJellyDollNonSelf and quarantining via GriefGuard still JellyDolls the friend.
        coordinator.forceJellyDollNonSelf = false
        val guard = GriefGuardCoordinator(blacklistStore = AssetBlacklistStore())
        val _ = guard.recordAvatarComplexity(
            avatarId = friendId,
            report = AvatarComplexityReport(
                avatarId = friendId,
                localId = 200L,
                score = 500_000,
                attachmentCount = 1,
                triangleEstimate = 200_000,
                isJellyDoll = true,
                isCrasherSpike = true,
            ),
        )
        coordinator.griefGuard = guard
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_032_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxNonImpostorAvatars = 4,
        )
        assertTrue("GriefGuard quarantine must override ALWAYS_RENDER", coordinator.isJellyDolled(200L))
    }

    @Test
    fun `distance hysteresis prevents boundary avatars from flickering`() {
        var nowNanos = 1_000_000_000L
        val scene = SceneStore(clockNanos = { nowNanos })
        val selfId = UUID.randomUUID()
        val avAId = UUID.randomUUID()
        val avBId = UUID.randomUUID()
        scene.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 129f, 25f)))
        scene.putForTest(SimObject(localId = 10L, fullId = avAId, pcode = PCode.AVATAR, position = Vec3(128f, 138f, 25f))) // 10.0m
        scene.putForTest(SimObject(localId = 20L, fullId = avBId, pcode = PCode.AVATAR, position = Vec3(128f, 138.5f, 25f))) // 10.5m

        val coordinator = SharedAvatarPoseCoordinator()

        // Frame 1: cap = 1 -> A (10.0m) kept, B (10.5m) demoted.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = nowNanos,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxNonImpostorAvatars = 1,
        )
        assertFalse(coordinator.isJellyDolled(10L))
        assertTrue(coordinator.isJellyDolled(20L))

        // Frame 2: B steps slightly closer (9.5m vs A's 10.0m, diff 0.5m < 2.0m hysteresis) -> no swap!
        nowNanos += 1_000_000_000L
        scene.putForTest(SimObject(localId = 20L, fullId = avBId, pcode = PCode.AVATAR, position = Vec3(128f, 137.5f, 25f)))
        nowNanos += 1_000_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = nowNanos,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxNonImpostorAvatars = 1,
        )
        assertFalse("Hysteresis must keep A non-impostor on minor distance jitter", coordinator.isJellyDolled(10L))
        assertTrue("Hysteresis must keep B demoted until it clears margin", coordinator.isJellyDolled(20L))

        // Frame 3: B moves clearly closer (7.5m vs A's 10.0m, diff 2.5m > 2.0m hysteresis) -> clean promotion!
        nowNanos += 1_000_000_000L
        scene.putForTest(SimObject(localId = 20L, fullId = avBId, pcode = PCode.AVATAR, position = Vec3(128f, 135.5f, 25f)))
        nowNanos += 1_000_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = nowNanos,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxNonImpostorAvatars = 1,
        )
        assertTrue("A must demote once B clears hysteresis margin", coordinator.isJellyDolled(10L))
        assertFalse("B must promote once it clears hysteresis margin", coordinator.isJellyDolled(20L))
    }

    @Test
    fun `world Animesh is capped by distance, freezes overflow pose, and pauses under forceJellyDollNonSelf`() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        scene.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 129f, 25f)))

        val animeshIds = (1..8).map { idx ->
            val localId = 500L + idx
            val fullId = UUID.randomUUID()
            scene.putForTest(
                SimObject(
                    localId = localId,
                    fullId = fullId,
                    pcode = PCode.PRIM,
                    position = Vec3(128f, 128f + idx * 2f, 25f),
                    sculpt = SculptInfo(UUID.randomUUID(), type = 5),
                    isAnimesh = true,
                ),
            )
            scene.applyObjectAnimation(fullId, listOf(UUID.randomUUID()))
            localId
        }

        val coordinator = SharedAvatarPoseCoordinator()
        // Frame 1: cap at 3 active world Animesh.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.050f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxActiveWorldAnimesh = 3,
        )
        assertEquals(3, coordinator.activeWorldAnimeshCount())
        for (id in animeshIds.take(3)) {
            assertFalse("Closest 3 world Animesh must be active", coordinator.isWorldAnimeshFrozen(id))
        }
        for (id in animeshIds.drop(3)) {
            assertTrue("Overflow world Animesh must be frozen", coordinator.isWorldAnimeshFrozen(id))
        }

        val activeBefore = animeshIds.take(3).map { coordinator.animeshPoseRevision(it) }
        val frozenBefore = animeshIds.drop(3).map { coordinator.animeshPoseRevision(it) }

        // Frame 2 (200ms later): active world Animesh advance poseRevision; frozen ones stay frozen.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.200f,
            nowNanos = 1_200_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxActiveWorldAnimesh = 3,
        )
        animeshIds.take(3).forEachIndexed { idx, id ->
            assertTrue(
                "Active world Animesh $id must advance poseRevision",
                coordinator.animeshPoseRevision(id) > activeBefore[idx],
            )
        }
        animeshIds.drop(3).forEachIndexed { idx, id ->
            assertEquals(
                "Frozen world Animesh $id must stay frozen in last pose",
                frozenBefore[idx],
                coordinator.animeshPoseRevision(id),
            )
        }

        // Frame 3: forceJellyDollNonSelf pauses ALL world Animesh even with unrestricted cap.
        val revsBeforePanic = animeshIds.map { coordinator.animeshPoseRevision(it) }
        coordinator.forceJellyDollNonSelf = true
        coordinator.updatePoses(
            scene = scene,
            dt = 0.200f,
            nowNanos = 1_400_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxActiveWorldAnimesh = Int.MAX_VALUE,
        )
        assertEquals(0, coordinator.activeWorldAnimeshCount())
        animeshIds.forEachIndexed { idx, id ->
            assertTrue("All world Animesh must freeze under forceJellyDollNonSelf", coordinator.isWorldAnimeshFrozen(id))
            assertEquals(revsBeforePanic[idx], coordinator.animeshPoseRevision(id))
        }
    }

    @Test
    fun `alwaysShowFriends exempts high-ARC friends and deduplicates equal friend UUID sets`() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val friendId = UUID.randomUUID()
        val strangerId = UUID.randomUUID()

        scene.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 129f, 25f)))
        scene.putForTest(SimObject(localId = 2L, fullId = friendId, pcode = PCode.AVATAR, position = Vec3(128f, 132f, 25f)))
        scene.putForTest(SimObject(localId = 3L, fullId = strangerId, pcode = PCode.AVATAR, position = Vec3(128f, 134f, 25f)))
        scene.putForTest(
            SimObject(
                localId = 20L,
                fullId = UUID.randomUUID(),
                parentId = 2L,
                attachmentPoint = 2,
                pcode = PCode.PRIM,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 30L,
                fullId = UUID.randomUUID(),
                parentId = 3L,
                attachmentPoint = 2,
                pcode = PCode.PRIM,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            ),
        )

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.maxAvatarComplexity = 50_000
        coordinator.friendAvatarIds = setOf(friendId)
        val versionAfterFriendsSet = coordinator.complexitySettingsVersion

        // Assigning a new Set instance with identical UUIDs must NOT increment complexitySettingsVersion.
        coordinator.friendAvatarIds = HashSet(listOf(friendId))
        assertEquals(
            "Equal friend UUID sets must not increment complexitySettingsVersion",
            versionAfterFriendsSet,
            coordinator.complexitySettingsVersion,
        )

        // With alwaysShowFriends = false, both high-ARC friend and stranger are JellyDolled.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            triangleLookup = { 30_000 },
        )
        assertTrue(coordinator.isJellyDolled(2L))
        assertTrue(coordinator.isJellyDolled(3L))

        // Enabling alwaysShowFriends increments version and immediately un-JellyDolls the friend only.
        coordinator.alwaysShowFriends = true
        assertTrue(coordinator.complexitySettingsVersion > versionAfterFriendsSet)
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_016_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            triangleLookup = { 30_000 },
        )
        assertFalse("Friend must render fully when alwaysShowFriends is enabled", coordinator.isJellyDolled(2L))
        assertTrue("Stranger must remain JellyDolled when alwaysShowFriends is enabled", coordinator.isJellyDolled(3L))

        // Explicit ALWAYS_JELLYDOLL still throttles the friend.
        coordinator.avatarOverrides = mapOf(friendId to AvatarRenderOverride.ALWAYS_JELLYDOLL)
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_032_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            triangleLookup = { 30_000 },
        )
        assertTrue("Explicit ALWAYS_JELLYDOLL must override alwaysShowFriends", coordinator.isJellyDolled(2L))
    }

    @Test
    fun `15 exempt avatars under cap of 6 keeps 6 closest non-impostor and demotes 9 farthest`() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        scene.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 129f, 25f)))

        val friendIds = HashSet<UUID>()
        val overrides = HashMap<UUID, AvatarRenderOverride>()
        val exemptLocalIds = (1..15).map { idx ->
            val localId = 300L + idx
            val fullId = UUID.randomUUID()
            scene.putForTest(
                SimObject(
                    localId = localId,
                    fullId = fullId,
                    pcode = PCode.AVATAR,
                    position = Vec3(128f, 128f + idx * 2f, 25f),
                ),
            )
            // Mix of ALWAYS_RENDER and alwaysShowFriends (test all-friends and all-ALWAYS_RENDER bounds)
            friendIds += fullId
            localId
        }

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.alwaysShowFriends = true
        coordinator.friendAvatarIds = friendIds
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxNonImpostorAvatars = 6,
        )

        assertFalse("Self avatar must never be JellyDolled", coordinator.isJellyDolled(1L))
        val keptFriends = exemptLocalIds.filter { !coordinator.isJellyDolled(it) }
        val demotedFriends = exemptLocalIds.filter { coordinator.isJellyDolled(it) }
        assertEquals(6, keptFriends.size)
        assertEquals(9, demotedFriends.size)
        assertEquals(exemptLocalIds.take(6), keptFriends)

        // Same bound holds when all 15 are marked ALWAYS_RENDER.
        for (idx in 1..15) {
            val fullId = scene.get(300L + idx)!!.fullId!!
            overrides[fullId] = AvatarRenderOverride.ALWAYS_RENDER
        }
        coordinator.avatarOverrides = overrides
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_016_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxNonImpostorAvatars = 6,
        )
        val keptAlwaysRender = exemptLocalIds.filter { !coordinator.isJellyDolled(it) }
        val demotedAlwaysRender = exemptLocalIds.filter { coordinator.isJellyDolled(it) }
        assertEquals(6, keptAlwaysRender.size)
        assertEquals(9, demotedAlwaysRender.size)
        assertEquals(exemptLocalIds.take(6), keptAlwaysRender)
    }

    @Test
    fun `mixed priority scene ranks ALWAYS_RENDER ahead of friends ahead of closer strangers`() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        scene.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 129f, 25f)))

        // 10 strangers very close to camera (2m..11m)
        val strangerLocalIds = (1..10).map { idx ->
            val localId = 100L + idx
            scene.putForTest(
                SimObject(
                    localId = localId,
                    fullId = UUID.randomUUID(),
                    pcode = PCode.AVATAR,
                    position = Vec3(128f, 128f + idx + 1f, 25f),
                ),
            )
            localId
        }

        // 4 friends at mid distance (20m, 22m, 24m, 26m)
        val friendIds = HashSet<UUID>()
        val friendLocalIds = (1..4).map { idx ->
            val localId = 200L + idx
            val fullId = UUID.randomUUID()
            friendIds += fullId
            scene.putForTest(
                SimObject(
                    localId = localId,
                    fullId = fullId,
                    pcode = PCode.AVATAR,
                    position = Vec3(128f, 146f + idx * 2f, 25f),
                ),
            )
            localId
        }

        // 2 ALWAYS_RENDER avatars farthest away (40m, 45m)
        val overrides = HashMap<UUID, AvatarRenderOverride>()
        val alwaysRenderLocalIds = (1..2).map { idx ->
            val localId = 300L + idx
            val fullId = UUID.randomUUID()
            overrides[fullId] = AvatarRenderOverride.ALWAYS_RENDER
            scene.putForTest(
                SimObject(
                    localId = localId,
                    fullId = fullId,
                    pcode = PCode.AVATAR,
                    position = Vec3(128f, 163f + idx * 5f, 25f),
                ),
            )
            localId
        }

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.alwaysShowFriends = true
        coordinator.friendAvatarIds = friendIds
        coordinator.avatarOverrides = overrides

        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxNonImpostorAvatars = 5,
        )

        for (id in alwaysRenderLocalIds) {
            assertFalse("ALWAYS_RENDER avatar $id must be kept non-impostor", coordinator.isJellyDolled(id))
        }
        for (id in friendLocalIds.take(3)) {
            assertFalse("Closest 3 friends ($id) must be kept non-impostor", coordinator.isJellyDolled(id))
        }
        assertTrue("4th farthest friend must be demoted when cap is 5", coordinator.isJellyDolled(friendLocalIds[3]))
        for (id in strangerLocalIds) {
            assertTrue("All closer strangers ($id) must be demoted behind higher-priority exempt avatars", coordinator.isJellyDolled(id))
        }
    }

    @Test
    fun `boundary friends separated by less than hysteresis margin do not flicker across frames`() {
        var nowNanos = 1_000_000_000L
        val scene = SceneStore(clockNanos = { nowNanos })
        val selfId = UUID.randomUUID()
        val friendAId = UUID.randomUUID()
        val friendBId = UUID.randomUUID()
        scene.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 129f, 25f)))
        scene.putForTest(SimObject(localId = 10L, fullId = friendAId, pcode = PCode.AVATAR, position = Vec3(128f, 138f, 25f))) // 10.0m
        scene.putForTest(SimObject(localId = 20L, fullId = friendBId, pcode = PCode.AVATAR, position = Vec3(128f, 138.5f, 25f))) // 10.5m

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.alwaysShowFriends = true
        coordinator.friendAvatarIds = setOf(friendAId, friendBId)

        // Frame 1: cap = 1 -> Friend A (10.0m) kept, Friend B (10.5m) demoted.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = nowNanos,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxNonImpostorAvatars = 1,
        )
        assertFalse(coordinator.isJellyDolled(10L))
        assertTrue(coordinator.isJellyDolled(20L))

        // Frame 2: Friend B steps 1.0m closer (9.5m vs A's 10.0m, diff 0.5m < 2.0m hysteresis) -> no swap.
        nowNanos += 1_000_000_000L
        scene.putForTest(SimObject(localId = 20L, fullId = friendBId, pcode = PCode.AVATAR, position = Vec3(128f, 137.5f, 25f)))
        nowNanos += 1_000_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = nowNanos,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxNonImpostorAvatars = 1,
        )
        assertFalse("Hysteresis must keep friend A non-impostor on minor jitter", coordinator.isJellyDolled(10L))
        assertTrue("Hysteresis must keep friend B demoted until it clears 2.0m margin", coordinator.isJellyDolled(20L))

        // Frame 3: Friend B moves clearly closer (7.5m vs A's 10.0m, diff 2.5m > 2.0m) -> clean swap.
        nowNanos += 1_000_000_000L
        scene.putForTest(SimObject(localId = 20L, fullId = friendBId, pcode = PCode.AVATAR, position = Vec3(128f, 135.5f, 25f)))
        nowNanos += 1_000_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = nowNanos,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxNonImpostorAvatars = 1,
        )
        assertTrue("Friend A must demote once friend B clears hysteresis margin", coordinator.isJellyDolled(10L))
        assertFalse("Friend B must promote once it clears hysteresis margin", coordinator.isJellyDolled(20L))
    }

    @Test
    fun `unrestricted crowd cap keeps all friends and ALWAYS_RENDER avatars non-impostor regardless of count`() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        scene.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 129f, 25f)))

        val friendIds = HashSet<UUID>()
        val overrides = HashMap<UUID, AvatarRenderOverride>()
        val allIds = (1..25).map { idx ->
            val localId = 400L + idx
            val fullId = UUID.randomUUID()
            scene.putForTest(
                SimObject(
                    localId = localId,
                    fullId = fullId,
                    pcode = PCode.AVATAR,
                    position = Vec3(128f, 128f + idx * 2f, 25f),
                ),
            )
            if (idx <= 10) {
                overrides[fullId] = AvatarRenderOverride.ALWAYS_RENDER
            } else {
                friendIds += fullId
            }
            localId
        }

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.alwaysShowFriends = true
        coordinator.friendAvatarIds = friendIds
        coordinator.avatarOverrides = overrides

        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            maxNonImpostorAvatars = RenderTierPolicy.UNRESTRICTED_MAX_NON_IMPOSTOR_AVATARS,
            exemptMaxAvatarComplexity = RenderTierPolicy.UNRESTRICTED_EXEMPT_MAX_AVATAR_COMPLEXITY,
        )

        for (id in allIds) {
            assertFalse("Unrestricted cap must keep exempt avatar $id non-impostor", coordinator.isJellyDolled(id))
        }
    }

    @Test
    fun `exemptMaxAvatarComplexity demotes over-ceiling exempt friend and releases when unrestricted`() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val friendId = UUID.randomUUID()
        scene.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 129f, 25f)))
        scene.putForTest(SimObject(localId = 2L, fullId = friendId, pcode = PCode.AVATAR, position = Vec3(128f, 132f, 25f)))
        scene.putForTest(
            SimObject(
                localId = 20L,
                fullId = UUID.randomUUID(),
                parentId = 2L,
                attachmentPoint = 2,
                pcode = PCode.PRIM,
                sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            ),
        )

        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.maxAvatarComplexity = 35_000
        coordinator.alwaysShowFriends = true
        coordinator.friendAvatarIds = setOf(friendId)

        // 45,000 tris -> 114,150 ARC: exceeds 100k exempt safety ceiling -> JellyDolled.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            triangleLookup = { 45_000 },
            exemptMaxAvatarComplexity = 100_000,
        )
        assertTrue("Friend above exemptMaxAvatarComplexity must JellyDoll", coordinator.isJellyDolled(2L))

        // When exemptMaxAvatarComplexity relaxes to 0 (unrestricted), ARC re-evaluates and releases friend.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_016_000_000L,
            ownAvatarId = selfId,
            cameraPos = camPos,
            triangleLookup = { 45_000 },
            exemptMaxAvatarComplexity = RenderTierPolicy.UNRESTRICTED_EXEMPT_MAX_AVATAR_COMPLEXITY,
        )
        assertFalse("Friend must release when exemptMaxAvatarComplexity becomes unrestricted", coordinator.isJellyDolled(2L))
    }
}
