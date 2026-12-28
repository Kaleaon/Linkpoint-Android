package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaCameraTextureOverride
import app.linkpoint.viewer.world.shared.SceneCullingResult
import app.linkpoint.viewer.world.shared.SharedSceneCuller
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class RlvaCameraAndVisionRendererParityTest {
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
    fun camAvDistCullsRemoteAvatarsAndAttachmentsBeyondLimitWhilePreservingSelfAndWorldPrims() {
        val selfId = UUID.randomUUID()
        val nearId = UUID.randomUUID()
        val farId = UUID.randomUUID()

        // Camera at (128, 128, 25)
        val selfAv = avatar(localId = 1L, fullId = selfId, pos = Vec3(140f, 128f, 25f))
        val selfAtt = prim(localId = 2L, parentId = selfAv.localId, pos = Vec3.ZERO, attachmentPoint = 2)
        val nearAv = avatar(localId = 3L, fullId = nearId, pos = Vec3(131f, 128f, 25f)) // 3m away
        val nearAtt = prim(localId = 4L, parentId = nearAv.localId, pos = Vec3.ZERO, attachmentPoint = 2)
        val farAv = avatar(localId = 5L, fullId = farId, pos = Vec3(138f, 128f, 25f)) // 10m away
        val farAtt = prim(localId = 6L, parentId = farAv.localId, pos = Vec3.ZERO, attachmentPoint = 2)
        val farWorldPrim = prim(localId = 10L, pos = Vec3(142f, 128f, 25f)) // 14m away

        val scene = SceneStore().apply {
            putForTest(selfAv)
            putForTest(selfAtt)
            putForTest(nearAv)
            putForTest(nearAtt)
            putForTest(farAv)
            putForTest(farAtt)
            putForTest(farWorldPrim)
        }

        fun assertCamAvDistResult(result: SceneCullingResult) {
            val drawnIds = result.candidates.map { it.obj.localId }.toSet()
            assertTrue("Self avatar must stay visible even beyond camavdist", selfAv.localId in drawnIds)
            assertTrue("Self attachment must stay visible", selfAtt.localId in drawnIds)
            assertTrue("Near remote avatar within camavdist must stay visible", nearAv.localId in drawnIds)
            assertTrue("Near remote attachment within camavdist must stay visible", nearAtt.localId in drawnIds)
            assertTrue("World prim must not be culled by camavdist", farWorldPrim.localId in drawnIds)
            assertFalse("Far remote avatar beyond camavdist must be culled", farAv.localId in drawnIds)
            assertFalse("Far remote avatar attachment must be culled", farAtt.localId in drawnIds)
            assertTrue("Far remote avatar must be recorded in culledAvatarIds", farAv.localId in result.culledAvatarIds)
        }

        // Indexed overload
        assertCamAvDistResult(
            SharedSceneCuller.collectCandidates(
                scene = scene,
                camX = 128f,
                camY = 128f,
                camZ = 25f,
                drawDistanceMeters = 128f,
                culler = null,
                filter = RenderDebugFilter(),
                selfLocalId = selfAv.localId,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                selfAvatarId = selfId,
                maxAvatarDistanceMeters = 5f,
            ),
        )

        // Flat-list overload
        assertCamAvDistResult(
            SharedSceneCuller.collectCandidates(
                all = scene.snapshot(),
                scene = scene,
                camX = 128f,
                camY = 128f,
                camZ = 25f,
                drawDistanceMeters = 128f,
                culler = null,
                filter = RenderDebugFilter(),
                selfLocalId = selfAv.localId,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                selfAvatarId = selfId,
                maxAvatarDistanceMeters = 5f,
            ),
        )
    }

    @Test
    fun camTexturesOverridesWorldFacesAndExemptsHuds() {
        val baseTex = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val overrideTex = UUID.fromString("11111111-2222-3333-4444-555555555555")

        // Inactive or null override passes through original texture.
        assertEquals(baseTex, resolveRlvaEffectiveTextureId(baseTex, null, isHud = false))
        assertEquals(baseTex, resolveRlvaEffectiveTextureId(baseTex, RlvaCameraTextureOverride(active = false), isHud = false))

        // Active blank override returns null for world faces, preserves HUD faces.
        assertNull(resolveRlvaEffectiveTextureId(baseTex, RlvaCameraTextureOverride(active = true, textureId = null), isHud = false))
        assertEquals(baseTex, resolveRlvaEffectiveTextureId(baseTex, RlvaCameraTextureOverride(active = true, textureId = null), isHud = true))

        // Active UUID override substitutes texture for world faces, preserves HUD faces.
        assertEquals(
            overrideTex,
            resolveRlvaEffectiveTextureId(baseTex, RlvaCameraTextureOverride(active = true, textureId = overrideTex), isHud = false),
        )
        assertEquals(
            baseTex,
            resolveRlvaEffectiveTextureId(baseTex, RlvaCameraTextureOverride(active = true, textureId = overrideTex), isHud = true),
        )
    }
}
