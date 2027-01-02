package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.BackgroundFramePrepWorker
import app.linkpoint.viewer.world.shared.SceneCullingResult
import app.linkpoint.viewer.world.shared.SharedSceneCuller
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class SharedSceneCullerFriendsOnlyTest {
    private fun prim(
        localId: Long,
        fullId: UUID = UUID(0L, localId),
        parentId: Long = 0L,
        pos: Vec3 = Vec3(128f, 128f, 25f),
        attachmentPoint: Int = 0,
    ): SimObject = SimObject(
        localId = localId,
        fullId = fullId,
        parentId = parentId,
        pcode = PCode.PRIM,
        position = pos,
        rotation = Quat.IDENTITY,
        scale = Vec3(1f, 1f, 1f),
        params = PrimParams(),
        attachmentPoint = attachmentPoint,
    )

    private fun avatar(
        localId: Long,
        fullId: UUID = UUID(1L, localId),
        pos: Vec3 = Vec3(128f, 128f, 25f),
    ): SimObject = SimObject(
        localId = localId,
        fullId = fullId,
        parentId = 0L,
        pcode = PCode.AVATAR,
        position = pos,
        rotation = Quat.IDENTITY,
        scale = Vec3(0.5f, 0.5f, 1.8f),
        params = PrimParams(),
    )

    @Test
    fun bothCullerOverloadsHideStrangersAndAttachmentsKeepSelfFriendsAndWorldAndReactToFriendUpdates() {
        val selfId = UUID.randomUUID()
        val friendId = UUID.randomUUID()
        val strangerId = UUID.randomUUID()

        val selfAv = avatar(localId = 1L, fullId = selfId)
        val selfAtt = prim(localId = 2L, parentId = selfAv.localId, pos = Vec3.ZERO, attachmentPoint = 2)
        val friendAv = avatar(localId = 3L, fullId = friendId, pos = Vec3(130f, 128f, 25f))
        val friendAtt = prim(localId = 4L, parentId = friendAv.localId, pos = Vec3.ZERO, attachmentPoint = 2)
        val strangerAv = avatar(localId = 5L, fullId = strangerId, pos = Vec3(132f, 128f, 25f))
        val strangerAtt = prim(localId = 6L, parentId = strangerAv.localId, pos = Vec3.ZERO, attachmentPoint = 2)
        val worldPrim = prim(localId = 10L, pos = Vec3(134f, 128f, 25f))

        val scene = SceneStore().apply {
            putForTest(selfAv)
            putForTest(selfAtt)
            putForTest(friendAv)
            putForTest(friendAtt)
            putForTest(strangerAv)
            putForTest(strangerAtt)
            putForTest(worldPrim)
        }
        val friendsOnlyFilter = RenderDebugFilter(renderFriendsOnly = true)
        val initialFriends = setOf(friendId)

        fun assertFriendsOnlyResult(result: SceneCullingResult) {
            val drawnIds = result.candidates.map { it.obj.localId }.toSet()
            assertTrue("Self avatar must stay visible", selfAv.localId in drawnIds)
            assertTrue("Self attachment must stay visible", selfAtt.localId in drawnIds)
            assertTrue("Friend avatar must stay visible", friendAv.localId in drawnIds)
            assertTrue("Friend attachment must stay visible", friendAtt.localId in drawnIds)
            assertTrue("World prim must stay visible", worldPrim.localId in drawnIds)
            assertFalse("Stranger avatar must be hidden", strangerAv.localId in drawnIds)
            assertFalse("Stranger attachment must be hidden", strangerAtt.localId in drawnIds)
            assertTrue("Stranger avatar must be recorded in culledAvatarIds", strangerAv.localId in result.culledAvatarIds)
        }

        // Indexed overload
        assertFriendsOnlyResult(
            SharedSceneCuller.collectCandidates(
                scene = scene,
                camX = 126f,
                camY = 128f,
                camZ = 26f,
                drawDistanceMeters = 128f,
                culler = null,
                filter = friendsOnlyFilter,
                selfLocalId = selfAv.localId,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                selfAvatarId = selfId,
                friendAvatarIds = initialFriends,
            ),
        )

        // List-scan overload
        assertFriendsOnlyResult(
            SharedSceneCuller.collectCandidates(
                all = scene.snapshot(),
                scene = scene,
                camX = 126f,
                camY = 128f,
                camZ = 26f,
                drawDistanceMeters = 128f,
                culler = null,
                filter = friendsOnlyFilter,
                selfLocalId = selfAv.localId,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                selfAvatarId = selfId,
                friendAvatarIds = initialFriends,
            ),
        )

        // Adding the stranger as a friend reveals them on the next cull without toggling filter off
        val updatedFriends = setOf(friendId, strangerId)
        val afterAddFriend = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = 126f,
            camY = 128f,
            camZ = 26f,
            drawDistanceMeters = 128f,
            culler = null,
            filter = friendsOnlyFilter,
            selfLocalId = selfAv.localId,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            selfAvatarId = selfId,
            friendAvatarIds = updatedFriends,
        )
        val afterAddIds = afterAddFriend.candidates.map { it.obj.localId }.toSet()
        assertTrue(strangerAv.localId in afterAddIds)
        assertTrue(strangerAtt.localId in afterAddIds)

        // Turning renderFriendsOnly off restores all non-friend avatars immediately
        val afterDisable = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = 126f,
            camY = 128f,
            camZ = 26f,
            drawDistanceMeters = 128f,
            culler = null,
            filter = RenderDebugFilter(renderFriendsOnly = false),
            selfLocalId = selfAv.localId,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            selfAvatarId = selfId,
            friendAvatarIds = initialFriends,
        )
        val afterDisableIds = afterDisable.candidates.map { it.obj.localId }.toSet()
        assertTrue(strangerAv.localId in afterDisableIds)
        assertTrue(strangerAtt.localId in afterDisableIds)
    }

    @Test
    fun bothCullerOverloadsRenderIsolatedNonFriendAvatarOrAttachmentWhileRenderFriendsOnlyIsTrue() {
        val selfId = UUID.randomUUID()
        val friendId = UUID.randomUUID()
        val strangerId = UUID.randomUUID()

        val selfAv = avatar(localId = 1L, fullId = selfId)
        val friendAv = avatar(localId = 3L, fullId = friendId, pos = Vec3(130f, 128f, 25f))
        val strangerAv = avatar(localId = 5L, fullId = strangerId, pos = Vec3(132f, 128f, 25f))
        val strangerAtt = prim(localId = 6L, parentId = strangerAv.localId, pos = Vec3.ZERO, attachmentPoint = 2)

        val scene = SceneStore().apply {
            putForTest(selfAv)
            putForTest(friendAv)
            putForTest(strangerAv)
            putForTest(strangerAtt)
        }
        val friends = setOf(friendId)

        // Isolate non-friend avatar while renderFriendsOnly is active
        val isolateAvatarFilter = RenderDebugFilter(renderFriendsOnly = true, isolatedLocalId = strangerAv.localId)
        val indexedAvatarResult = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = 126f,
            camY = 128f,
            camZ = 26f,
            drawDistanceMeters = 128f,
            culler = null,
            filter = isolateAvatarFilter,
            selfLocalId = selfAv.localId,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            selfAvatarId = selfId,
            friendAvatarIds = friends,
        )
        assertTrue(
            "Indexed culler must render isolated non-friend avatar under renderFriendsOnly",
            indexedAvatarResult.candidates.map { it.obj.localId } == listOf(strangerAv.localId),
        )
        val listAvatarResult = SharedSceneCuller.collectCandidates(
            all = scene.snapshot(),
            scene = scene,
            camX = 126f,
            camY = 128f,
            camZ = 26f,
            drawDistanceMeters = 128f,
            culler = null,
            filter = isolateAvatarFilter,
            selfLocalId = selfAv.localId,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            selfAvatarId = selfId,
            friendAvatarIds = friends,
        )
        assertTrue(
            "List-scan culler must render isolated non-friend avatar under renderFriendsOnly",
            listAvatarResult.candidates.map { it.obj.localId } == listOf(strangerAv.localId),
        )

        // Isolate non-friend attachment while renderFriendsOnly is active
        val isolateAttachmentFilter = RenderDebugFilter(renderFriendsOnly = true, isolatedLocalId = strangerAtt.localId)
        val indexedAttachmentResult = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = 126f,
            camY = 128f,
            camZ = 26f,
            drawDistanceMeters = 128f,
            culler = null,
            filter = isolateAttachmentFilter,
            selfLocalId = selfAv.localId,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            selfAvatarId = selfId,
            friendAvatarIds = friends,
        )
        assertTrue(
            "Indexed culler must render isolated non-friend attachment under renderFriendsOnly",
            indexedAttachmentResult.candidates.map { it.obj.localId } == listOf(strangerAtt.localId),
        )
        val listAttachmentResult = SharedSceneCuller.collectCandidates(
            all = scene.snapshot(),
            scene = scene,
            camX = 126f,
            camY = 128f,
            camZ = 26f,
            drawDistanceMeters = 128f,
            culler = null,
            filter = isolateAttachmentFilter,
            selfLocalId = selfAv.localId,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            selfAvatarId = selfId,
            friendAvatarIds = friends,
        )
        assertTrue(
            "List-scan culler must render isolated non-friend attachment under renderFriendsOnly",
            listAttachmentResult.candidates.map { it.obj.localId } == listOf(strangerAtt.localId),
        )
    }

    @Test
    fun backgroundFramePrepWorkerInvalidatesCacheOnFriendIdsVersionOrFilterChange() {
        val selfId = UUID.randomUUID()
        val friendId = UUID.randomUUID()
        val strangerId = UUID.randomUUID()
        val selfAv = avatar(localId = 1L, fullId = selfId)
        val strangerAv = avatar(localId = 2L, fullId = strangerId, pos = Vec3(130f, 128f, 25f))
        val scene = SceneStore().apply {
            putForTest(selfAv)
            putForTest(strangerAv)
        }
        val camPos = Vec3(126f, 128f, 26f)
        val filterOn = RenderDebugFilter(renderFriendsOnly = true)
        val worker = BackgroundFramePrepWorker(threadName = "test-friends-only-prep")
        try {
            worker.schedule(
                scene = scene,
                camPos = camPos,
                drawDistanceMeters = 128f,
                culler = null,
                filter = filterOn,
                selfLocalId = selfAv.localId,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                selfAvatarId = selfId,
                friendAvatarIds = setOf(friendId),
                friendIdsVersion = 1L,
            )

            assertTrue(
                "Scheduled request must count as fresh or in-flight for matching friendIdsVersion",
                worker.hasFreshOrInFlight(
                    sceneVersion = scene.structuralVersion,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filterOn,
                    selfLocalId = selfAv.localId,
                    friendIdsVersion = 1L,
                ),
            )
            assertFalse(
                "Changed friendIdsVersion must invalidate fresh/in-flight cache",
                worker.hasFreshOrInFlight(
                    sceneVersion = scene.structuralVersion,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filterOn,
                    selfLocalId = selfAv.localId,
                    friendIdsVersion = 2L,
                ),
            )
            assertFalse(
                "Toggled renderFriendsOnly must invalidate fresh/in-flight cache",
                worker.hasFreshOrInFlight(
                    sceneVersion = scene.structuralVersion,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = RenderDebugFilter(renderFriendsOnly = false),
                    selfLocalId = selfAv.localId,
                    friendIdsVersion = 1L,
                ),
            )
            assertNull(
                "consumeIfFresh must reject mismatched friendIdsVersion",
                worker.consumeIfFresh(
                    sceneVersion = scene.structuralVersion,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filterOn,
                    selfLocalId = selfAv.localId,
                    friendIdsVersion = 2L,
                ),
            )

            // Verify PreparedScene.matches rejects stale friendIdsVersion and toggled renderFriendsOnly
            val snap = BackgroundFramePrepWorker.PreparedScene(
                sceneVersion = scene.structuralVersion,
                camPos = camPos,
                drawDistanceMeters = 128f,
                isMouselook = false,
                filter = filterOn,
                selfLocalId = selfAv.localId,
                culling = SceneCullingResult(emptyList(), 0, 0, 0, emptySet()),
                friendIdsVersion = 1L,
            )
            assertTrue(
                snap.matches(
                    sceneVersion = scene.structuralVersion,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filterOn,
                    selfLocalId = selfAv.localId,
                    friendIdsVersion = 1L,
                ),
            )
            assertFalse(
                snap.matches(
                    sceneVersion = scene.structuralVersion,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filterOn,
                    selfLocalId = selfAv.localId,
                    friendIdsVersion = 2L,
                ),
            )
            assertFalse(
                snap.matches(
                    sceneVersion = scene.structuralVersion,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = RenderDebugFilter(renderFriendsOnly = false),
                    selfLocalId = selfAv.localId,
                    friendIdsVersion = 1L,
                ),
            )
        } finally {
            worker.shutdown()
        }
    }

    @Test
    fun bothCullerOverloadsKeepAlwaysRenderNonFriendsVisibleUnderFriendsOnlyAndAvatarDrawDistanceWithinWorldCap() {
        val selfId = UUID.randomUUID()
        val pinnedNearId = UUID.randomUUID()
        val pinnedFarWorldId = UUID.randomUUID()
        val jellyStrangerId = UUID.randomUUID()
        val autoStrangerId = UUID.randomUUID()

        // Camera at x=100, drawDistanceMeters=64m, maxAvatarDistanceMeters=20m.
        val selfAv = avatar(localId = 1L, fullId = selfId, pos = Vec3(102f, 128f, 25f))
        // ALWAYS_RENDER non-friend at 35m (beyond 20m avatar cap, within 64m world cap).
        val pinnedAv = avatar(localId = 2L, fullId = pinnedNearId, pos = Vec3(135f, 128f, 25f))
        val pinnedAtt = prim(localId = 3L, parentId = pinnedAv.localId, pos = Vec3.ZERO, attachmentPoint = 2)
        // ALWAYS_RENDER non-friend at 80m (beyond 64m outer world draw distance -> must still cull).
        val pinnedBeyondWorldAv = avatar(localId = 4L, fullId = pinnedFarWorldId, pos = Vec3(180f, 128f, 25f))
        val pinnedBeyondWorldAtt = prim(localId = 5L, parentId = pinnedBeyondWorldAv.localId, pos = Vec3.ZERO, attachmentPoint = 2)
        // ALWAYS_JELLYDOLL and AUTO non-friends within 10m -> must stay hidden under renderFriendsOnly.
        val jellyAv = avatar(localId = 6L, fullId = jellyStrangerId, pos = Vec3(108f, 128f, 25f))
        val autoAv = avatar(localId = 7L, fullId = autoStrangerId, pos = Vec3(110f, 128f, 25f))

        val scene = SceneStore().apply {
            putForTest(selfAv)
            putForTest(pinnedAv)
            putForTest(pinnedAtt)
            putForTest(pinnedBeyondWorldAv)
            putForTest(pinnedBeyondWorldAtt)
            putForTest(jellyAv)
            putForTest(autoAv)
        }
        val overrides = mapOf(
            pinnedNearId to AvatarRenderOverride.ALWAYS_RENDER,
            pinnedFarWorldId to AvatarRenderOverride.ALWAYS_RENDER,
            jellyStrangerId to AvatarRenderOverride.ALWAYS_JELLYDOLL,
            autoStrangerId to AvatarRenderOverride.AUTO,
        )
        val friendsOnlyFilter = RenderDebugFilter(renderFriendsOnly = true)

        fun assertAlwaysRenderCulling(result: SceneCullingResult) {
            val drawnIds = result.candidates.map { it.obj.localId }.toSet()
            assertTrue("ALWAYS_RENDER non-friend within world cap must stay visible", pinnedAv.localId in drawnIds)
            assertTrue("ALWAYS_RENDER non-friend attachment within world cap must stay visible", pinnedAtt.localId in drawnIds)
            assertFalse("ALWAYS_RENDER non-friend beyond world drawDistanceMeters must still cull", pinnedBeyondWorldAv.localId in drawnIds)
            assertFalse("ALWAYS_RENDER attachment beyond world drawDistanceMeters must still cull", pinnedBeyondWorldAtt.localId in drawnIds)
            assertFalse("ALWAYS_JELLYDOLL non-friend must remain hidden under renderFriendsOnly", jellyAv.localId in drawnIds)
            assertFalse("AUTO non-friend must remain hidden under renderFriendsOnly", autoAv.localId in drawnIds)
        }

        // Indexed overload
        assertAlwaysRenderCulling(
            SharedSceneCuller.collectCandidates(
                scene = scene,
                camX = 100f,
                camY = 128f,
                camZ = 26f,
                drawDistanceMeters = 64f,
                culler = null,
                filter = friendsOnlyFilter,
                selfLocalId = selfAv.localId,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                selfAvatarId = selfId,
                friendAvatarIds = emptySet(),
                maxAvatarDistanceMeters = 20f,
                avatarOverrides = overrides,
            ),
        )

        // List-scan overload
        assertAlwaysRenderCulling(
            SharedSceneCuller.collectCandidates(
                all = scene.snapshot(),
                scene = scene,
                camX = 100f,
                camY = 128f,
                camZ = 26f,
                drawDistanceMeters = 64f,
                culler = null,
                filter = friendsOnlyFilter,
                selfLocalId = selfAv.localId,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                selfAvatarId = selfId,
                friendAvatarIds = emptySet(),
                maxAvatarDistanceMeters = 20f,
                avatarOverrides = overrides,
            ),
        )

        // Explicit showOtherAvatars=false / showOtherAttachments=false debug toggles still hide ALWAYS_RENDER
        val hideOthersFilter = RenderDebugFilter(
            renderFriendsOnly = true,
            showOtherAvatars = false,
            showOtherAttachments = false,
        )
        val hiddenResult = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = 100f,
            camY = 128f,
            camZ = 26f,
            drawDistanceMeters = 64f,
            culler = null,
            filter = hideOthersFilter,
            selfLocalId = selfAv.localId,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            selfAvatarId = selfId,
            friendAvatarIds = emptySet(),
            maxAvatarDistanceMeters = 20f,
            avatarOverrides = overrides,
        )
        val hiddenDrawnIds = hiddenResult.candidates.map { it.obj.localId }.toSet()
        assertFalse("Explicit showOtherAvatars=false must still hide ALWAYS_RENDER avatar", pinnedAv.localId in hiddenDrawnIds)
        assertFalse("Explicit showOtherAttachments=false must still hide ALWAYS_RENDER attachment", pinnedAtt.localId in hiddenDrawnIds)
    }
}
