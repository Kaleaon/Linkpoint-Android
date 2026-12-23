package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AssetBlacklistStore
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.GriefGuardCoordinator
import app.linkpoint.core.scene.PCode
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
}
