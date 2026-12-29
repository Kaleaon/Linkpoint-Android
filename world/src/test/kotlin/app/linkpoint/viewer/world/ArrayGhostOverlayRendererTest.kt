package app.linkpoint.viewer.world

import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.ProceduralArrayGhostPreview
import app.linkpoint.viewer.world.gles.GlesArrayGhostOverlayRenderer
import org.junit.Assert.assertEquals
import org.junit.Test

class ArrayGhostOverlayRendererTest {
    @Test
    fun filamentOverlayStartsEmptyAndAbandonResetsState() {
        val renderer = FilamentArrayGhostOverlayRenderer()
        assertEquals(0L, renderer.estimatedGeometryBytes)
        assertEquals(0, renderer.activeEntityCount)

        renderer.abandonCpuOnly()
        assertEquals(0L, renderer.estimatedGeometryBytes)
        assertEquals(0, renderer.activeEntityCount)
    }

    @Test
    fun glesOverlayStartsEmptyAndIgnoresNullOrEmptyPreviewWithoutContext() {
        val renderer = GlesArrayGhostOverlayRenderer()
        assertEquals(0L, renderer.estimatedGeometryBytes)

        val identity = FloatArray(16)
        renderer.syncAndDraw(
            program = null,
            viewProj = identity,
            whiteTextureId = 0,
            preview = null,
            isEs3 = true,
            directToneMap = false,
        )
        renderer.syncAndDraw(
            program = null,
            viewProj = identity,
            whiteTextureId = 0,
            preview = ProceduralArrayGhostPreview(
                params = PrimParams(),
                instances = emptyList(),
            ),
            isEs3 = true,
            directToneMap = false,
        )
        assertEquals(0L, renderer.estimatedGeometryBytes)

        renderer.resetAfterContextLoss()
        renderer.clearGpuResources()
        renderer.destroy()
        assertEquals(0L, renderer.estimatedGeometryBytes)
    }
}
