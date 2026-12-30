package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.SceneCullingResult
import app.linkpoint.viewer.world.shared.SharedSceneCuller
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class SharedSceneCullerAvatarBudgetTest {
    private fun prim(
        localId: Long,
        fullId: UUID = UUID(0L, localId),
        parentId: Long = 0L,
        pos: Vec3 = Vec3(128f, 128f, 25f),
        scale: Vec3 = Vec3(1f, 1f, 1f),
        attachmentPoint: Int = 0,
        meshAssetId: UUID? = null,
    ): SimObject = SimObject(
        localId = localId,
        fullId = fullId,
        parentId = parentId,
        pcode = PCode.PRIM,
        position = pos,
        rotation = Quat.IDENTITY,
        scale = scale,
        params = PrimParams(),
        sculpt = meshAssetId?.let { SculptInfo(assetId = it, type = 5) },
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
    fun `both culler passes deterministically cap remote avatar attachments prioritizing rigged then radius then localId`() {
        val selfId = UUID.randomUUID()
        val friendId = UUID.randomUUID()
        val strangerId = UUID.randomUUID()
        val riggedMeshId = UUID.randomUUID()
        val rigidMeshId = UUID.randomUUID()

        val selfAv = avatar(localId = 1L, fullId = selfId)
        val selfAtt1 = prim(localId = 11L, parentId = selfAv.localId, pos = Vec3.ZERO, attachmentPoint = 2, scale = Vec3(0.2f, 0.2f, 0.2f))
        val selfAtt2 = prim(localId = 12L, parentId = selfAv.localId, pos = Vec3.ZERO, attachmentPoint = 3, scale = Vec3(0.2f, 0.2f, 0.2f))
        val selfAtt3 = prim(localId = 13L, parentId = selfAv.localId, pos = Vec3.ZERO, attachmentPoint = 4, scale = Vec3(0.2f, 0.2f, 0.2f))

        val friendAv = avatar(localId = 2L, fullId = friendId, pos = Vec3(130f, 128f, 25f))
        val friendAtt1 = prim(localId = 21L, parentId = friendAv.localId, pos = Vec3.ZERO, attachmentPoint = 2)
        val friendAtt2 = prim(localId = 22L, parentId = friendAv.localId, pos = Vec3.ZERO, attachmentPoint = 3)
        val friendAtt3 = prim(localId = 23L, parentId = friendAv.localId, pos = Vec3.ZERO, attachmentPoint = 4)

        val strangerAv = avatar(localId = 3L, fullId = strangerId, pos = Vec3(132f, 128f, 25f))
        // 5 attachments: 1 small rigged mesh (id=35), 1 large rigid (id=34), 2 equal-medium rigids (id=32, 33), 1 tiny rigid (id=31)
        val strangerTiny = prim(localId = 31L, parentId = strangerAv.localId, pos = Vec3.ZERO, attachmentPoint = 2, scale = Vec3(0.1f, 0.1f, 0.1f), meshAssetId = rigidMeshId)
        val strangerMedLowId = prim(localId = 32L, parentId = strangerAv.localId, pos = Vec3.ZERO, attachmentPoint = 3, scale = Vec3(0.5f, 0.5f, 0.5f), meshAssetId = rigidMeshId)
        val strangerMedHighId = prim(localId = 33L, parentId = strangerAv.localId, pos = Vec3.ZERO, attachmentPoint = 4, scale = Vec3(0.5f, 0.5f, 0.5f), meshAssetId = rigidMeshId)
        val strangerLarge = prim(localId = 34L, parentId = strangerAv.localId, pos = Vec3.ZERO, attachmentPoint = 5, scale = Vec3(1.5f, 1.5f, 1.5f), meshAssetId = rigidMeshId)
        val strangerRigged = prim(localId = 35L, parentId = strangerAv.localId, pos = Vec3.ZERO, attachmentPoint = 6, scale = Vec3(0.2f, 0.2f, 0.2f), meshAssetId = riggedMeshId)

        val scene = SceneStore().apply {
            listOf(
                selfAv, selfAtt1, selfAtt2, selfAtt3,
                friendAv, friendAtt1, friendAtt2, friendAtt3,
                strangerAv, strangerTiny, strangerMedLowId, strangerMedHighId, strangerLarge, strangerRigged,
            ).forEach { putForTest(it) }
        }
        val scratch = SharedSceneCuller.Scratch()
        val isRigged: (UUID) -> Boolean = { it == riggedMeshId }

        fun assertCapBehavior(result: SceneCullingResult) {
            val drawnIds = result.candidates.map { it.obj.localId }.toSet()
            // Self avatar is always exempt from attachment cap.
            assertTrue(selfAtt1.localId in drawnIds)
            assertTrue(selfAtt2.localId in drawnIds)
            assertTrue(selfAtt3.localId in drawnIds)

            // Stranger is capped to 3: rigged (35), largest rigid (34), then tie-breaker lowest localId (32).
            val strangerKept = setOf(31L, 32L, 33L, 34L, 35L).filter { it in drawnIds }.toSet()
            assertEquals(setOf(35L, 34L, 32L), strangerKept)

            // Friend is exempt when alwaysShowFriends = true.
            val friendKeptCount = setOf(21L, 22L, 23L).count { it in drawnIds }
            assertEquals(3, friendKeptCount)
        }

        // Indexed pass with cap = 3 and alwaysShowFriends = true
        val indexedResult = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = 126f,
            camY = 128f,
            camZ = 26f,
            drawDistanceMeters = 128f,
            culler = null,
            filter = RenderDebugFilter(),
            selfLocalId = selfAv.localId,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            selfAvatarId = selfId,
            scratch = scratch,
            friendAvatarIds = setOf(friendId),
            maxAttachmentsPerAvatar = 3,
            isRiggedMesh = isRigged,
            alwaysShowFriends = true,
        )
        assertCapBehavior(indexedResult)

        // Unindexed pass with cap = 3 and alwaysShowFriends = true (reusing same Scratch)
        val unindexedResult = SharedSceneCuller.collectCandidates(
            all = scene.snapshot(),
            scene = scene,
            camX = 126f,
            camY = 128f,
            camZ = 26f,
            drawDistanceMeters = 128f,
            culler = null,
            filter = RenderDebugFilter(),
            selfLocalId = selfAv.localId,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            selfAvatarId = selfId,
            scratch = scratch,
            friendAvatarIds = setOf(friendId),
            maxAttachmentsPerAvatar = 3,
            isRiggedMesh = isRigged,
            alwaysShowFriends = true,
        )
        assertCapBehavior(unindexedResult)

        // With cap = 2 and alwaysShowFriends = false, friend is also capped to 2 attachments.
        val friendCappedIndexed = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = 126f,
            camY = 128f,
            camZ = 26f,
            drawDistanceMeters = 128f,
            culler = null,
            filter = RenderDebugFilter(),
            selfLocalId = selfAv.localId,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            selfAvatarId = selfId,
            scratch = scratch,
            friendAvatarIds = setOf(friendId),
            maxAttachmentsPerAvatar = 2,
            isRiggedMesh = isRigged,
            alwaysShowFriends = false,
        )
        val friendDrawn = setOf(21L, 22L, 23L).filter { id -> friendCappedIndexed.candidates.any { it.obj.localId == id } }.toSet()
        assertEquals(setOf(21L, 22L), friendDrawn)
        val selfDrawn = setOf(11L, 12L, 13L).filter { id -> friendCappedIndexed.candidates.any { it.obj.localId == id } }.toSet()
        assertEquals(setOf(11L, 12L, 13L), selfDrawn)
    }

    @Test
    fun `remote avatar draw distance culls distant avatars without affecting world prims or self avatar`() {
        val selfId = UUID.randomUUID()
        val nearAvId = UUID.randomUUID()
        val farAvId = UUID.randomUUID()

        val selfAv = avatar(localId = 1L, fullId = selfId, pos = Vec3(180f, 128f, 25f))
        val selfAtt = prim(localId = 2L, parentId = selfAv.localId, pos = Vec3.ZERO, attachmentPoint = 2)
        val nearAv = avatar(localId = 3L, fullId = nearAvId, pos = Vec3(145f, 128f, 25f))
        val nearAtt = prim(localId = 4L, parentId = nearAv.localId, pos = Vec3.ZERO, attachmentPoint = 2)
        val farAv = avatar(localId = 5L, fullId = farAvId, pos = Vec3(190f, 128f, 25f))
        val farAtt = prim(localId = 6L, parentId = farAv.localId, pos = Vec3.ZERO, attachmentPoint = 2)
        val farWorldPrim = prim(localId = 7L, pos = Vec3(190f, 128f, 25f))

        val scene = SceneStore().apply {
            listOf(selfAv, selfAtt, nearAv, nearAtt, farAv, farAtt, farWorldPrim).forEach { putForTest(it) }
        }

        fun assertDrawDistance(result: SceneCullingResult) {
            val drawnIds = result.candidates.map { it.obj.localId }.toSet()
            assertTrue("Self avatar stays visible beyond avatarDrawDistance", selfAv.localId in drawnIds)
            assertTrue("Self attachment stays visible beyond avatarDrawDistance", selfAtt.localId in drawnIds)
            assertTrue("Near remote avatar stays visible", nearAv.localId in drawnIds)
            assertTrue("Near remote attachment stays visible", nearAtt.localId in drawnIds)
            assertTrue("World prim beyond avatarDrawDistance stays visible", farWorldPrim.localId in drawnIds)
            assertFalse("Far remote avatar is culled", farAv.localId in drawnIds)
            assertFalse("Far remote attachment is culled", farAtt.localId in drawnIds)
            assertTrue("Far remote avatar recorded in culledAvatarIds", farAv.localId in result.culledAvatarIds)
        }

        val indexed = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = 128f,
            camY = 128f,
            camZ = 26f,
            drawDistanceMeters = 128f,
            culler = null,
            filter = RenderDebugFilter(),
            selfLocalId = selfAv.localId,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            selfAvatarId = selfId,
            maxAvatarDistanceMeters = 32f,
        )
        assertDrawDistance(indexed)

        val unindexed = SharedSceneCuller.collectCandidates(
            all = scene.snapshot(),
            scene = scene,
            camX = 128f,
            camY = 128f,
            camZ = 26f,
            drawDistanceMeters = 128f,
            culler = null,
            filter = RenderDebugFilter(),
            selfLocalId = selfAv.localId,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            selfAvatarId = selfId,
            maxAvatarDistanceMeters = 32f,
        )
        assertDrawDistance(unindexed)
    }

    @Test
    fun `maxAvatarDistanceMeters exceeding drawDistanceMeters keeps remote avatars and body attachments while culling world prims`() {
        val selfId = UUID.randomUUID()
        val midAvatarId = UUID.randomUUID()
        val tooFarAvatarId = UUID.randomUUID()

        val selfAv = avatar(localId = 100L, fullId = selfId, pos = Vec3(128f, 128f, 25f))
        // Remote avatar at 90m: beyond shrunk world drawDistanceMeters (64m), within maxAvatarDistanceMeters (108.8m).
        val protectedAv = avatar(localId = 200L, fullId = midAvatarId, pos = Vec3(218f, 128f, 25f))
        val protectedAtt = prim(localId = 201L, parentId = protectedAv.localId, pos = Vec3.ZERO, attachmentPoint = 2)
        // Remote avatar at 120m: beyond maxAvatarDistanceMeters (108.8m).
        val tooFarAv = avatar(localId = 300L, fullId = tooFarAvatarId, pos = Vec3(248f, 128f, 25f))
        val tooFarAtt = prim(localId = 301L, parentId = tooFarAv.localId, pos = Vec3.ZERO, attachmentPoint = 2)
        // World prim at 90m: beyond world drawDistanceMeters (64m), must still be culled.
        val farWorldPrim = prim(localId = 400L, pos = Vec3(218f, 130f, 25f))
        // World prim at 40m: within world drawDistanceMeters (64m), must stay visible.
        val nearWorldPrim = prim(localId = 401L, pos = Vec3(168f, 128f, 25f))

        val scene = SceneStore().apply {
            listOf(selfAv, protectedAv, protectedAtt, tooFarAv, tooFarAtt, farWorldPrim, nearWorldPrim).forEach {
                putForTest(it)
            }
        }

        fun assertDecoupledCulling(result: SceneCullingResult) {
            val drawnIds = result.candidates.map { it.obj.localId }.toSet()
            assertTrue("Self avatar stays visible", selfAv.localId in drawnIds)
            assertTrue("Protected remote avatar beyond world drawDist stays visible", protectedAv.localId in drawnIds)
            assertTrue("Protected remote avatar attachment beyond world drawDist stays visible", protectedAtt.localId in drawnIds)
            assertFalse("Remote avatar beyond maxAvatarDistanceMeters is culled", tooFarAv.localId in drawnIds)
            assertFalse("Remote attachment beyond maxAvatarDistanceMeters is culled", tooFarAtt.localId in drawnIds)
            assertTrue("Remote avatar beyond maxAvatarDistanceMeters recorded in culledAvatarIds", tooFarAv.localId in result.culledAvatarIds)
            assertFalse("World prim beyond shrunk world drawDistanceMeters is culled", farWorldPrim.localId in drawnIds)
            assertTrue("World prim within shrunk world drawDistanceMeters stays visible", nearWorldPrim.localId in drawnIds)
        }

        val indexed = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = 128f,
            camY = 128f,
            camZ = 26f,
            drawDistanceMeters = 64f,
            culler = null,
            filter = RenderDebugFilter(),
            selfLocalId = selfAv.localId,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            selfAvatarId = selfId,
            maxAvatarDistanceMeters = 108.8f,
        )
        assertDecoupledCulling(indexed)

        val unindexed = SharedSceneCuller.collectCandidates(
            all = scene.snapshot(),
            scene = scene,
            camX = 128f,
            camY = 128f,
            camZ = 26f,
            drawDistanceMeters = 64f,
            culler = null,
            filter = RenderDebugFilter(),
            selfLocalId = selfAv.localId,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            selfAvatarId = selfId,
            maxAvatarDistanceMeters = 108.8f,
        )
        assertDecoupledCulling(unindexed)
    }
}
