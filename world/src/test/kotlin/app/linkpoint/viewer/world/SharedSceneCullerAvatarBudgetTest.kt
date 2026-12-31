package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.AvatarRenderOverride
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
    fun `remote avatars and attachments stay visible beyond shrunken world draw distance up to maxAvatarDistanceMeters`() {
        val selfId = UUID.randomUUID()
        val midAvId = UUID.randomUUID()
        val beyondAvId = UUID.randomUUID()

        // Camera at X=128, world draw distance = 64m, maxAvatarDistanceMeters = 108.8m (PROTECT_AVATARS in CONSERVE).
        val selfAv = avatar(localId = 1L, fullId = selfId, pos = Vec3(130f, 128f, 25f))
        val selfAtt = prim(localId = 2L, parentId = selfAv.localId, pos = Vec3.ZERO, attachmentPoint = 2)
        val midAv = avatar(localId = 3L, fullId = midAvId, pos = Vec3(213f, 128f, 25f)) // 85m from cam
        val midAtt = prim(localId = 4L, parentId = midAv.localId, pos = Vec3.ZERO, attachmentPoint = 2)
        val beyondAv = avatar(localId = 5L, fullId = beyondAvId, pos = Vec3(243f, 128f, 25f)) // 115m from cam
        val beyondAtt = prim(localId = 6L, parentId = beyondAv.localId, pos = Vec3.ZERO, attachmentPoint = 2)
        val nearWorldPrim = prim(localId = 7L, pos = Vec3(178f, 128f, 25f)) // 50m from cam
        val farWorldPrim = prim(localId = 8L, pos = Vec3(213f, 128f, 25f)) // 85m from cam

        val scene = SceneStore().apply {
            listOf(selfAv, selfAtt, midAv, midAtt, beyondAv, beyondAtt, nearWorldPrim, farWorldPrim).forEach { putForTest(it) }
        }

        fun assertExpandedAvatarRange(result: SceneCullingResult) {
            val drawnIds = result.candidates.map { it.obj.localId }.toSet()
            assertTrue("Self avatar stays visible", selfAv.localId in drawnIds)
            assertTrue("Self attachment stays visible", selfAtt.localId in drawnIds)
            assertTrue("Remote avatar between world and avatar draw distance stays visible", midAv.localId in drawnIds)
            assertTrue("Remote attachment between world and avatar draw distance stays visible", midAtt.localId in drawnIds)
            assertFalse("Remote avatar beyond maxAvatarDistanceMeters is culled", beyondAv.localId in drawnIds)
            assertFalse("Remote attachment beyond maxAvatarDistanceMeters is culled", beyondAtt.localId in drawnIds)
            assertTrue("Remote avatar beyond maxAvatarDistanceMeters recorded in culledAvatarIds", beyondAv.localId in result.culledAvatarIds)
            assertTrue("World prim within world draw distance stays visible", nearWorldPrim.localId in drawnIds)
            assertFalse("World prim past world draw distance is culled even when maxAvatarDistanceMeters is larger", farWorldPrim.localId in drawnIds)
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
        assertExpandedAvatarRange(indexed)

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
        assertExpandedAvatarRange(unindexed)
    }

    @Test
    fun `multi-prim attachment linksets stay intact and rank by rigged child then max prim radius then rootId`() {
        val selfId = UUID.randomUUID()
        val remoteId = UUID.randomUUID()
        val riggedMeshId = UUID.randomUUID()
        val rigidMeshId = UUID.randomUUID()

        val selfAv = avatar(localId = 1L, fullId = selfId)
        val remoteAv = avatar(localId = 2L, fullId = remoteId, pos = Vec3(130f, 128f, 25f))

        // Linkset A (root 100): unrigged small root + rigged child -> MUST rank #1 (rigged linkset).
        val linkARoot = prim(localId = 100L, parentId = remoteAv.localId, pos = Vec3.ZERO, attachmentPoint = 2, scale = Vec3(0.1f, 0.1f, 0.1f), meshAssetId = rigidMeshId)
        val linkAChildRigged = prim(localId = 101L, parentId = linkARoot.localId, pos = Vec3(0.05f, 0f, 0f), scale = Vec3(0.15f, 0.15f, 0.15f), meshAssetId = riggedMeshId)
        val linkAChildDecor = prim(localId = 102L, parentId = linkARoot.localId, pos = Vec3(-0.05f, 0f, 0f), scale = Vec3(0.08f, 0.08f, 0.08f))

        // Linkset B (root 200): unrigged small root + large unrigged child -> ranks #2 (largest max prim radius).
        val linkBRoot = prim(localId = 200L, parentId = remoteAv.localId, pos = Vec3.ZERO, attachmentPoint = 3, scale = Vec3(0.2f, 0.2f, 0.2f), meshAssetId = rigidMeshId)
        val linkBChildLarge = prim(localId = 201L, parentId = linkBRoot.localId, pos = Vec3(0f, 0.1f, 0f), scale = Vec3(1.6f, 1.6f, 1.6f), meshAssetId = rigidMeshId)

        // Linkset C (root 300): unrigged medium linkset (2 prims) -> ranks #3, dropped completely when cap = 2.
        val linkCRoot = prim(localId = 300L, parentId = remoteAv.localId, pos = Vec3.ZERO, attachmentPoint = 4, scale = Vec3(0.6f, 0.6f, 0.6f), meshAssetId = rigidMeshId)
        val linkCChild = prim(localId = 301L, parentId = linkCRoot.localId, pos = Vec3(0f, -0.1f, 0f), scale = Vec3(0.5f, 0.5f, 0.5f))

        // Linkset D (root 400): unrigged small single-prim -> ranks #4, dropped when cap = 2.
        val linkDRoot = prim(localId = 400L, parentId = remoteAv.localId, pos = Vec3.ZERO, attachmentPoint = 5, scale = Vec3(0.25f, 0.25f, 0.25f))

        val scene = SceneStore().apply {
            listOf(
                selfAv,
                remoteAv,
                linkDRoot,
                linkCRoot,
                linkCChild,
                linkBRoot,
                linkBChildLarge,
                linkARoot,
                linkAChildRigged,
                linkAChildDecor,
            ).forEach { putForTest(it) }
        }
        val scratch = SharedSceneCuller.Scratch()
        val isRigged: (UUID) -> Boolean = { it == riggedMeshId }

        fun assertLinksetCap(result: SceneCullingResult) {
            val drawnIds = result.candidates.map { it.obj.localId }.toSet()
            // Cap = 2 linksets keeps ALL 5 prims of Linkset A (100,101,102) and Linkset B (200,201)
            // and drops ALL 3 prims of Linkset C (300,301) and Linkset D (400).
            val remoteAttIds = setOf(100L, 101L, 102L, 200L, 201L, 300L, 301L, 400L)
            assertEquals(setOf(100L, 101L, 102L, 200L, 201L), remoteAttIds.filter { it in drawnIds }.toSet())
            assertEquals("Dropped prim count should equal all prims of dropped linksets", 3, result.culledCount)
        }

        val indexed = SharedSceneCuller.collectCandidates(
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
            maxAttachmentsPerAvatar = 2,
            isRiggedMesh = isRigged,
        )
        assertLinksetCap(indexed)

        // Unindexed pass with interleaved linkset child order
        val interleaved = listOf(
            selfAv,
            remoteAv,
            linkAChildDecor,
            linkCChild,
            linkBRoot,
            linkDRoot,
            linkARoot,
            linkBChildLarge,
            linkCRoot,
            linkAChildRigged,
        )
        val unindexed = SharedSceneCuller.collectCandidates(
            all = interleaved,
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
            maxAttachmentsPerAvatar = 2,
            isRiggedMesh = isRigged,
        )
        assertLinksetCap(unindexed)
    }

    @Test
    fun `always render override exempts remote avatar from attachment cap in both culling paths`() {
        val selfId = UUID.randomUUID()
        val alwaysRenderId = UUID.randomUUID()
        val regularId = UUID.randomUUID()

        val selfAv = avatar(localId = 1L, fullId = selfId)
        val alwaysAv = avatar(localId = 2L, fullId = alwaysRenderId, pos = Vec3(130f, 128f, 25f))
        val alwaysAtt1 = prim(localId = 21L, parentId = alwaysAv.localId, pos = Vec3.ZERO, attachmentPoint = 2, scale = Vec3(0.4f, 0.4f, 0.4f))
        val alwaysAtt2 = prim(localId = 22L, parentId = alwaysAv.localId, pos = Vec3.ZERO, attachmentPoint = 3, scale = Vec3(0.3f, 0.3f, 0.3f))
        val alwaysAtt3 = prim(localId = 23L, parentId = alwaysAv.localId, pos = Vec3.ZERO, attachmentPoint = 4, scale = Vec3(0.2f, 0.2f, 0.2f))

        val regularAv = avatar(localId = 3L, fullId = regularId, pos = Vec3(132f, 128f, 25f))
        val regularAtt1 = prim(localId = 31L, parentId = regularAv.localId, pos = Vec3.ZERO, attachmentPoint = 2, scale = Vec3(0.5f, 0.5f, 0.5f))
        val regularAtt2 = prim(localId = 32L, parentId = regularAv.localId, pos = Vec3.ZERO, attachmentPoint = 3, scale = Vec3(0.3f, 0.3f, 0.3f))
        val regularAtt3 = prim(localId = 33L, parentId = regularAv.localId, pos = Vec3.ZERO, attachmentPoint = 4, scale = Vec3(0.1f, 0.1f, 0.1f))

        val scene = SceneStore().apply {
            listOf(
                selfAv,
                alwaysAv, alwaysAtt1, alwaysAtt2, alwaysAtt3,
                regularAv, regularAtt1, regularAtt2, regularAtt3,
            ).forEach { putForTest(it) }
        }
        val overrides = mapOf(alwaysRenderId to AvatarRenderOverride.ALWAYS_RENDER)
        val scratch = SharedSceneCuller.Scratch()

        fun assertAlwaysRenderExempt(result: SceneCullingResult) {
            val drawnIds = result.candidates.map { it.obj.localId }.toSet()
            assertEquals(
                "ALWAYS_RENDER resident must keep all attachments even when alwaysShowFriends is false",
                setOf(21L, 22L, 23L),
                setOf(21L, 22L, 23L).filter { it in drawnIds }.toSet(),
            )
            assertEquals(
                "Non-exempt resident must still be capped to 1 attachment",
                setOf(31L),
                setOf(31L, 32L, 33L).filter { it in drawnIds }.toSet(),
            )
        }

        val indexed = SharedSceneCuller.collectCandidates(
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
            maxAttachmentsPerAvatar = 1,
            alwaysShowFriends = false,
            avatarOverrides = overrides,
        )
        assertAlwaysRenderExempt(indexed)

        val unindexed = SharedSceneCuller.collectCandidates(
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
            maxAttachmentsPerAvatar = 1,
            alwaysShowFriends = false,
            avatarOverrides = overrides,
        )
        assertAlwaysRenderExempt(unindexed)
    }
}
