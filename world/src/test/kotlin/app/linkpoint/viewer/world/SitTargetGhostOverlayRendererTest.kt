package app.linkpoint.viewer.world

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SitTargetAvatarHeight
import app.linkpoint.core.scene.SitTargetGhostInstance
import app.linkpoint.core.scene.SitTargetGhostPreview
import app.linkpoint.core.scene.SitTargetPosture
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesSitTargetGhostOverlayRenderer
import app.linkpoint.viewer.world.shared.GpuMemoryBreakdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SitTargetGhostOverlayRendererTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun filamentOverlayStartsEmptyAndAbandonResetsState() {
        val renderer = FilamentSitTargetGhostOverlayRenderer()
        assertEquals(0L, renderer.estimatedGeometryBytes)
        assertEquals(0, renderer.activeEntityCount)
        assertEquals(0, renderer.activeDrawCalls)
        assertEquals(0, renderer.activeTriangleCount)
        assertTrue(renderer.entities.isEmpty())

        val handles = HashSet<Long>()
        renderer.collectActiveMaterialHandles(
            out = handles,
            instanceOf = { error("No entities should be queried when empty") },
            primitiveCountOf = { error("No primitives should be queried when empty") },
            materialHandleAt = { _, _ -> error("No materials should be queried when empty") },
        )
        assertTrue(handles.isEmpty())

        renderer.abandonCpuOnly()
        assertEquals(0L, renderer.estimatedGeometryBytes)
        assertEquals(0, renderer.activeEntityCount)
        assertEquals(0, renderer.activeDrawCalls)
        assertEquals(0, renderer.activeTriangleCount)
    }

    @Test
    fun glesOverlayStartsEmptyAndHandlesNullProgramAndResetSafely() {
        val renderer = GlesSitTargetGhostOverlayRenderer()
        assertEquals(0L, renderer.estimatedGeometryBytes)

        renderer.syncAndDraw(
            program = null,
            viewProj = FloatArray(16),
            whiteTextureId = 0,
            preview = SitTargetGhostPreview(
                instances = listOf(
                    SitTargetGhostInstance(
                        linkNumber = 1,
                        primLocalId = 10L,
                        worldPosition = Vec3(0f, 0f, 0.77f),
                        worldRotation = Quat.IDENTITY,
                        posture = SitTargetPosture.CHAIR,
                        height = SitTargetAvatarHeight.AVERAGE,
                        isActive = true,
                    ),
                ),
            ),
            isEs3 = false,
            directToneMap = false,
        )
        assertEquals(0L, renderer.estimatedGeometryBytes)

        renderer.resetAfterContextLoss()
        renderer.clearGpuResources()
        renderer.destroy()
        assertEquals(0L, renderer.estimatedGeometryBytes)
    }

    @Test
    fun gpuMemoryBreakdownIncludesSitTargetGhostOverlayGeometryBytes() {
        val breakdown = GpuMemoryBreakdown.populate(
            out = GpuMemoryBreakdown(),
            cachedTextureBytes = 0L,
            mediaTextureBytes = 0L,
            sharedGeometryCacheBytes = 1000L,
            ownedDrawnGeometryBytes = 0L,
            environmentGeometryBytes = 0L,
            waterPrimGeometryBytes = 0L,
            parcelOverlayGeometryBytes = 0L,
            hudGeometryBytes = 0L,
            shadowTargetBytes = 0L,
            postTargetBytes = 0L,
            waterReflectionTargetBytes = 0L,
            sitTargetGhostOverlayGeometryBytes = 8192L,
        )
        assertEquals(9192L, breakdown.geometryBytes)
        assertEquals(9192L, breakdown.totalBytes)
    }
}
