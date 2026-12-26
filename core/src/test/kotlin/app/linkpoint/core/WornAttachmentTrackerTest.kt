package app.linkpoint.core

import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class WornAttachmentTrackerTest {
    @Test
    fun remoteAttachmentWithSameItemIdCannotSupplyOurPointBeforeSelfArrives() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val otherId = UUID.randomUUID()
        val shared = UUID.randomUUID()
        val tracker = WornAttachmentTracker()
        scene.putForTest(SimObject(localId = 200L, fullId = otherId, pcode = PCode.AVATAR))
        scene.putForTest(
            SimObject(
                localId = 201L,
                fullId = UUID.randomUUID(),
                parentId = 200L,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                attachItemId = shared,
            ),
        )

        assertNull("No self scene root means no live self point", tracker.resolvePointId(shared, scene, selfId))
        assertNull(tracker.resolvePointId(shared, scene, null))
        assertNull(tracker.resolvePointId(shared, scene, Messages.NULL_UUID))
        tracker.recordFallback(shared, attachmentPt = 39)
        assertEquals(39, tracker.resolvePointId(shared, scene, selfId))
        assertEquals(setOf(shared), tracker.itemIdsAtPoint(39, scene, selfId))
        assertTrue(tracker.itemIdsAtPoint(AttachmentPoint.HUD_CENTER, scene, selfId).isEmpty())

        // Once our actual avatar and attachment arrive, the live point wins over the fallback.
        scene.putForTest(SimObject(localId = 100L, fullId = selfId, pcode = PCode.AVATAR))
        scene.putForTest(
            SimObject(
                localId = 101L,
                fullId = UUID.randomUUID(),
                parentId = 100L,
                attachmentPoint = 6,
                attachItemId = shared,
            ),
        )
        assertEquals(6, tracker.resolvePointId(shared, scene, selfId))
        assertEquals(setOf(shared), tracker.itemIdsAtPoint(6, scene, selfId))
        assertTrue(tracker.itemIdsAtPoint(39, scene, selfId).isEmpty())
    }

    @Test
    fun remoteAttachmentCannotConfirmOurPendingDefaultPoint() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val shared = UUID.randomUUID()
        val linkId = UUID.randomUUID()
        val fallbackItemId = UUID.randomUUID()
        val reconciler = AttachmentStateReconciler()
        scene.putForTest(SimObject(localId = 200L, fullId = UUID.randomUUID(), pcode = PCode.AVATAR))
        scene.putForTest(
            SimObject(
                localId = 201L,
                fullId = UUID.randomUUID(),
                parentId = 200L,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                attachItemId = shared,
            ),
        )
        reconciler.tracker.recordFallback(fallbackItemId, attachmentPt = 39)
        val candidates = listOf(shared, linkId, fallbackItemId)
        val resolveTarget = { id: UUID -> if (id == linkId) shared else id }
        reconciler.recordBatchPendingAttach(candidates, scene, selfId, resolveTarget)
        assertEquals(
            "Both direct and link IDs must remain unknown until our own attachment or fallback is observed",
            setOf(shared, linkId),
            reconciler.snapshotPendingUnknownPointItemIds(),
        )

        scene.putForTest(SimObject(localId = 100L, fullId = selfId, pcode = PCode.AVATAR))
        scene.putForTest(
            SimObject(
                localId = 101L,
                fullId = UUID.randomUUID(),
                parentId = 100L,
                attachmentPoint = 6,
                attachItemId = shared,
            ),
        )
        reconciler.recordBatchPendingAttach(candidates, scene, selfId, resolveTarget)
        assertTrue(reconciler.snapshotPendingUnknownPointItemIds().isEmpty())
        assertEquals(6, reconciler.resolvePointId(shared, scene, selfId))
    }
}
