package app.linkpoint.viewer.ui

import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Hud2dProtectedDragPreviewTest {
    @Test
    fun narrowViewportFindsOpenGridSlotWhenTopEndCannotBeClearedByLeftOrDownShift() {
        val clusterId = Hud2dClusterId.CHAT_BAR
        val candidate = Hud2dClusterPosition(0.5f, 0f)
        val protected = HudRect(130f, 8f, 160f, 60f)
        val clusters = listOf(
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(clusterId, 150f, 100f, candidate),
        )
        val preview = WorldHudSlotLayout.resolveDragPreview(
            clusterId = clusterId,
            candidatePosition = candidate,
            clusterWidthDp = 150f,
            clusterHeightDp = 100f,
            viewportWidthDp = 320f,
            viewportHeightDp = 150f,
            clusters = clusters,
            protectedTopEndBounds = protected,
        )
        assertTrue(preview.rawBounds.overlaps(protected))
        assertTrue(preview.wasDeflected)
        assertFalse("Preview must not cover protected top-end controls", preview.placement.bounds.overlaps(protected))
        val committed = clusters.map { it.copy(customPosition = preview.placement.snappedPosition) }
        val afterDrop = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = 320f,
            viewportHeightDp = 150f,
            clusters = committed,
            protectedTopEndBounds = protected,
        ).getValue(clusterId)
        assertEquals(preview.placement.bounds, afterDrop.bounds)
        assertFalse(afterDrop.bounds.overlaps(protected))

        val originalSolve = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = 320f,
            viewportHeightDp = 150f,
            clusters = clusters,
            protectedTopEndBounds = protected,
        ).getValue(clusterId)
        assertFalse("Live solver must also search for an open grid slot", originalSolve.bounds.overlaps(protected))
    }
}
