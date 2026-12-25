package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.scene.MouselookSelfVisibilitySnapshot
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class FilamentSelfAvatarResolutionTest {
    private fun avatar(
        localId: Long,
        fullId: UUID,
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

    private fun prim(
        localId: Long,
        fullId: UUID,
        pos: Vec3 = Vec3(64f, 64f, 22f),
    ): SimObject = SimObject(
        localId = localId,
        fullId = fullId,
        parentId = 0L,
        pcode = PCode.PRIM,
        position = pos,
        rotation = Quat.IDENTITY,
        scale = Vec3(1f, 1f, 1f),
        params = PrimParams(),
    )

    @Test
    fun `resolveLiveSelfAvatar returns live avatar matching selfId`() {
        val selfId = UUID(1L, 100L)
        val otherId = UUID(1L, 200L)
        val selfAv = avatar(localId = 10L, fullId = selfId)
        val otherAv = avatar(localId = 20L, fullId = otherId)
        val scene = SceneStore().apply {
            putForTest(selfAv)
            putForTest(otherAv)
        }

        val resolved = resolveLiveSelfAvatar(scene, selfId)

        assertEquals(10L, resolved?.localId)
        assertEquals(selfId, resolved?.fullId)
        assertTrue(resolved?.isAvatar == true)
    }

    @Test
    fun `resolveLiveSelfAvatar returns null when selfId is null or absent from scene`() {
        val selfId = UUID(2L, 100L)
        val otherId = UUID(2L, 200L)
        val scene = SceneStore().apply {
            putForTest(avatar(localId = 10L, fullId = otherId))
        }

        assertNull(resolveLiveSelfAvatar(scene, null))
        assertNull(resolveLiveSelfAvatar(scene, selfId))
    }

    @Test
    fun `resolveLiveSelfAvatar rejects non-avatar prim reusing prior localId or fullId`() {
        val selfId = UUID(3L, 100L)
        val primReusingLocalId = prim(localId = 10L, fullId = UUID(9L, 999L))
        val scene = SceneStore().apply {
            putForTest(primReusingLocalId)
        }

        assertNull(resolveLiveSelfAvatar(scene, selfId))

        // Even if a non-avatar object carries the same fullId, it must not be treated as the self avatar.
        val primWithMatchingFullId = prim(localId = 11L, fullId = selfId)
        scene.putForTest(primWithMatchingFullId)

        assertNull(resolveLiveSelfAvatar(scene, selfId))
    }

    @Test
    fun `region crossing with recycled localId clears stale id until new self avatar arrives`() {
        val selfId = UUID(4L, 100L)
        val oldSelf = avatar(localId = 10L, fullId = selfId, pos = Vec3(128f, 128f, 25f))
        val scene = SceneStore().apply {
            putForTest(oldSelf)
        }

        assertEquals(10L, resolveLiveSelfAvatar(scene, selfId)?.localId)

        // Simulate region crossing: scene clears and a non-avatar prim in the new region reuses localId = 10L.
        scene.clear()
        val recycledPrim = prim(localId = 10L, fullId = UUID(4L, 555L), pos = Vec3(10f, 10f, 21f))
        scene.putForTest(recycledPrim)

        val beforeArrival = resolveLiveSelfAvatar(scene, selfId)
        assertNull(beforeArrival)

        // Mouselook snapshot using refreshed ownLocalId (null) must not hide the unrelated prim at localId = 10L.
        val snapshotBeforeArrival = MouselookSelfVisibilitySnapshot.resolve(
            scene = scene,
            isMouselook = true,
            visibility = MouselookSelfVisibility.HIDE_ALL,
            selfLocalId = beforeArrival?.localId,
            selfAvatarId = selfId,
            isHeadRiggedMesh = { false },
        )
        assertNull(snapshotBeforeArrival.selfLocalId)
        assertFalse(snapshotBeforeArrival.isSelfAvatar(recycledPrim.localId, recycledPrim.fullId))

        // Self avatar arrives in the new region with a new localId.
        val newSelf = avatar(localId = 42L, fullId = selfId, pos = Vec3(200f, 200f, 30f))
        scene.putForTest(newSelf)

        val afterArrival = resolveLiveSelfAvatar(scene, selfId)
        assertEquals(42L, afterArrival?.localId)
        assertEquals(Vec3(200f, 200f, 30f), afterArrival?.position)

        val snapshotAfterArrival = MouselookSelfVisibilitySnapshot.resolve(
            scene = scene,
            isMouselook = true,
            visibility = MouselookSelfVisibility.HIDE_ALL,
            selfLocalId = afterArrival?.localId,
            selfAvatarId = selfId,
            isHeadRiggedMesh = { false },
            previous = snapshotBeforeArrival,
        )
        assertEquals(42L, snapshotAfterArrival.selfLocalId)
        assertFalse(snapshotAfterArrival.isSelfAvatar(recycledPrim.localId, recycledPrim.fullId))
        assertTrue(snapshotAfterArrival.isSelfAvatar(newSelf.localId, newSelf.fullId))
    }
}
