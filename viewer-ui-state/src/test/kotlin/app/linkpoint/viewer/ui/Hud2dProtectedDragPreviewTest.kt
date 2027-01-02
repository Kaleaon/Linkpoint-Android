package app.linkpoint.viewer.ui

import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.Hud2dGridDensity
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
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

    @Test
    fun dragPreviewAndCommitParityRespectAllFourGridDensityPresets() {
        val clusterId = Hud2dClusterId.MINIMAP
        val candidate = Hud2dClusterPosition(0.37f, 0.62f)
        val clusters = listOf(
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(clusterId, 120f, 120f, candidate),
        )
        for (density in Hud2dGridDensity.entries) {
            val settings = HudOverlayLayoutSettings.DEFAULT.withGridDensity(density)
            val preview = WorldHudSlotLayout.resolveDragPreview(
                clusterId = clusterId,
                candidatePosition = candidate,
                clusterWidthDp = 120f,
                clusterHeightDp = 120f,
                viewportWidthDp = 1280f,
                viewportHeightDp = 800f,
                clusters = clusters,
                layoutSettings = settings,
            )
            val expectedSnapped = candidate.snapped(columns = density.columns, rows = density.rows)
            assertEquals("X should snap to ${density.key}", expectedSnapped.x, preview.placement.snappedPosition.x, 1e-3f)
            assertEquals("Y should snap to ${density.key}", expectedSnapped.y, preview.placement.snappedPosition.y, 1e-3f)

            val committed = clusters.map { it.copy(customPosition = preview.placement.snappedPosition) }
            val afterDrop = WorldHudSlotLayout.solve2dClusterLayout(
                viewportWidthDp = 1280f,
                viewportHeightDp = 800f,
                clusters = committed,
                layoutSettings = settings,
            ).getValue(clusterId)
            assertEquals("Bounds must match preview for ${density.key}", preview.placement.bounds.left, afterDrop.bounds.left, 0.5f)
            assertEquals("Bounds must match preview for ${density.key}", preview.placement.bounds.top, afterDrop.bounds.top, 0.5f)
        }
    }

    @Test
    fun freeformModePreservesExactNormalizedCoordinatesWhileKeepingCollisionAndTopEndProtection() {
        val clusterId = Hud2dClusterId.MINIMAP
        val freeformCandidate = Hud2dClusterPosition(0.371f, 0.619f)
        val settings = HudOverlayLayoutSettings.DEFAULT
            .withGridDensity(Hud2dGridDensity.FINE)
            .withSnapToGrid(false)
        val clusters = listOf(
            WorldHudSlotLayout.Hud2dClusterLayoutSpec(clusterId, 120f, 120f, freeformCandidate),
        )

        val preview = WorldHudSlotLayout.resolveDragPreview(
            clusterId = clusterId,
            candidatePosition = freeformCandidate,
            clusterWidthDp = 120f,
            clusterHeightDp = 120f,
            viewportWidthDp = 1280f,
            viewportHeightDp = 800f,
            clusters = clusters,
            layoutSettings = settings,
        )
        assertEquals(freeformCandidate.x, preview.placement.snappedPosition.x, 1e-3f)
        assertEquals(freeformCandidate.y, preview.placement.snappedPosition.y, 1e-3f)

        val committed = clusters.map { it.copy(customPosition = preview.placement.snappedPosition) }
        val afterDrop = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = 1280f,
            viewportHeightDp = 800f,
            clusters = committed,
            layoutSettings = settings,
        ).getValue(clusterId)
        assertEquals(preview.placement.bounds.left, afterDrop.bounds.left, 0.5f)
        assertEquals(preview.placement.bounds.top, afterDrop.bounds.top, 0.5f)

        // Top-End protection and sibling overlap avoidance stay active when snapToGrid = false.
        val protected = HudRect(1140f, 8f, 1272f, 80f)
        val blockedPreview = WorldHudSlotLayout.resolveDragPreview(
            clusterId = clusterId,
            candidatePosition = Hud2dClusterPosition(1f, 0f),
            clusterWidthDp = 120f,
            clusterHeightDp = 120f,
            viewportWidthDp = 1280f,
            viewportHeightDp = 800f,
            clusters = listOf(
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(clusterId, 120f, 120f, Hud2dClusterPosition(1f, 0f)),
            ),
            layoutSettings = settings,
            protectedTopEndBounds = protected,
        )
        assertTrue(blockedPreview.wasDeflected)
        assertFalse("Freeform mode must still clear protected Top-End bounds", blockedPreview.placement.bounds.overlaps(protected))
    }

    @Test
    fun directionalNudgeStepsByActiveGridDensityEvenWhenSnapToGridIsOff() {
        val clusterId = Hud2dClusterId.MINIMAP
        val viewportW = 1280f
        val viewportH = 800f
        for (density in Hud2dGridDensity.entries) {
            for (snapToGrid in listOf(true, false)) {
                val settings = HudOverlayLayoutSettings.DEFAULT
                    .withGridDensity(density)
                    .withSnapToGrid(snapToGrid)
                val safeArea = WorldHudSlotLayout.compute2dSafeArea(
                    viewportWidthDp = viewportW,
                    viewportHeightDp = viewportH,
                    layoutSettings = settings,
                )
                val context = WorldHudSlotLayout.Hud2dDragPreviewContext(
                    viewportWidthDp = viewportW,
                    viewportHeightDp = viewportH,
                    safeArea = safeArea,
                    clusters = listOf(
                        WorldHudSlotLayout.Hud2dClusterLayoutSpec(clusterId, 100f, 100f, Hud2dClusterPosition(0f, 0f)),
                    ),
                    resolvedSiblingBounds = emptyMap(),
                    layoutSettings = settings,
                )
                val result = WorldHudSlotLayout.resolveDirectionalNudge(
                    clusterId = clusterId,
                    currentSnappedPosition = Hud2dClusterPosition(0f, 0f),
                    dxCells = 1,
                    dyCells = 0,
                    clusterWidthDp = 100f,
                    clusterHeightDp = 100f,
                    context = context,
                )
                assertTrue("Nudge right should move for ${density.key} snap=$snapToGrid", result.moved)
                assertEquals(
                    "Nudge right should step 1/${density.columns} for ${density.key} snap=$snapToGrid",
                    1f / density.columns.toFloat(),
                    result.position.x,
                    1e-4f,
                )
                assertEquals(1 to 0, result.position.cellIndices(density.columns, density.rows))
            }
        }
    }
}
