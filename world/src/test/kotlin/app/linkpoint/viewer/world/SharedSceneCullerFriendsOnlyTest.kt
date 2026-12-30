package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.RenderDebugFilter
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
    fun isolatingNonFriendAvatarOrAttachmentRendersItWhenFriendsOnlyAndBeyondAvatarDrawDistance() {
        val selfId = UUID.randomUUID()
        val friendId = UUID.randomUUID()
        val strangerId = UUID.randomUUID()

        val selfAv = avatar(localId = 1L, fullId = selfId, pos = Vec3(128f, 128f, 25f))
        val friendAv = avatar(localId = 2L, fullId = friendId, pos = Vec3(130f, 128f, 25f))
        // Place stranger 40m away from camera (beyond 15m avatar draw distance).
        val strangerAv = avatar(localId = 5L, fullId = strangerId, pos = Vec3(166f, 128f, 25f))
        val strangerAtt = prim(localId = 6L, parentId = strangerAv.localId, pos = Vec3.ZERO, attachmentPoint = 2)

        val scene = SceneStore().apply {
            putForTest(selfAv)
            putForTest(friendAv)
            putForTest(strangerAv)
            putForTest(strangerAtt)
        }

        val isolateAvatarFilter = RenderDebugFilter(renderFriendsOnly = true, isolatedLocalId = strangerAv.localId)
        val isolateAttachmentFilter = RenderDebugFilter(renderFriendsOnly = true, isolatedLocalId = strangerAtt.localId)

        fun collectIndexed(filter: RenderDebugFilter): Set<Long> = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = 126f,
            camY = 128f,
            camZ = 26f,
            drawDistanceMeters = 128f,
            culler = null,
            filter = filter,
            selfLocalId = selfAv.localId,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            selfAvatarId = selfId,
            friendAvatarIds = setOf(friendId),
            maxAvatarDistanceMeters = 15f,
        ).candidates.map { it.obj.localId }.toSet()

        fun collectListScan(filter: RenderDebugFilter): Set<Long> = SharedSceneCuller.collectCandidates(
            all = scene.snapshot(),
            scene = scene,
            camX = 126f,
            camY = 128f,
            camZ = 26f,
            drawDistanceMeters = 128f,
            culler = null,
            filter = filter,
            selfLocalId = selfAv.localId,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            selfAvatarId = selfId,
            friendAvatarIds = setOf(friendId),
            maxAvatarDistanceMeters = 15f,
        ).candidates.map { it.obj.localId }.toSet()

        val indexedAvatarIds = collectIndexed(isolateAvatarFilter)
        val listAvatarIds = collectListScan(isolateAvatarFilter)
        assertTrue("Indexed culler must draw isolated non-friend avatar", strangerAv.localId in indexedAvatarIds)
        assertFalse("Indexed culler must isolate only target avatar", friendAv.localId in indexedAvatarIds)
        assertTrue("List-scan culler must draw isolated non-friend avatar", strangerAv.localId in listAvatarIds)
        assertFalse("List-scan culler must isolate only target avatar", friendAv.localId in listAvatarIds)

        val indexedAttIds = collectIndexed(isolateAttachmentFilter)
        val listAttIds = collectListScan(isolateAttachmentFilter)
        assertTrue("Indexed culler must draw isolated non-friend attachment", strangerAtt.localId in indexedAttIds)
        assertFalse("Indexed culler must not draw non-isolated stranger avatar when isolating attachment", strangerAv.localId in indexedAttIds)
        assertTrue("List-scan culler must draw isolated non-friend attachment", strangerAtt.localId in listAttIds)
        assertFalse("List-scan culler must not draw non-isolated stranger avatar when isolating attachment", strangerAv.localId in listAttIds)
    }
}
