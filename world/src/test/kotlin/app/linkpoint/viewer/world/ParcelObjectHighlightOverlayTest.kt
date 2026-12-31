package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesParcelObjectHighlightOverlayRenderer
import app.linkpoint.viewer.world.shared.ParcelObjectHighlightCollector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class ParcelObjectHighlightOverlayTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun collectorResolvesMatchingPrimsSkipsAvatarsAndAttachmentsAndCapsByDeviceTier() {
        val scene = SceneStore()
        val ids = LinkedHashSet<Long>()

        // Add 150 world prims at increasing distances from camera (128, 128, 25)
        for (i in 1..150) {
            val localId = i.toLong()
            scene.putForTest(
                SimObject(
                    localId = localId,
                    fullId = UUID(0L, localId),
                    pcode = PCode.PRIM,
                    position = Vec3(128f + i * 0.5f, 128f, 25f),
                    rotation = Quat.IDENTITY,
                    scale = Vec3(1f, 2f, 3f),
                ),
            )
            ids += localId
        }
        // Add an avatar and an attachment — both must be excluded
        scene.putForTest(
            SimObject(
                localId = 9001L,
                fullId = UUID(0L, 9001L),
                pcode = PCode.AVATAR,
                position = Vec3(128.1f, 128f, 25f),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 9002L,
                fullId = UUID(0L, 9002L),
                pcode = PCode.PRIM,
                position = Vec3(128.2f, 128f, 25f),
                attachmentPoint = 2,
            ),
        )
        ids += 9001L
        ids += 9002L
        ids += 99999L // missing from scene

        val cameraPos = Vec3(128f, 128f, 25f)

        val constrained = ParcelObjectHighlightCollector.collect(
            scene = scene,
            highlightedLocalIds = ids,
            cameraPos = cameraPos,
            maxRangeMeters = 256f,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertEquals(ParcelObjectHighlightCollector.MAX_OBJECTS_CONSTRAINED, constrained.targets.size)
        assertEquals(150, constrained.totalMatchedCount)
        assertEquals(1L, constrained.targets.first().localId)
        assertTrue(constrained.targets.none { it.localId == 9001L || it.localId == 9002L })
        // Scale is slightly inflated to avoid z-fighting
        assertTrue(constrained.targets.first().scale.x > 1f)
        assertTrue(constrained.targets.first().scale.y > 2f)
        assertTrue(constrained.targets.first().scale.z > 3f)

        val standard = ParcelObjectHighlightCollector.collect(
            scene = scene,
            highlightedLocalIds = ids,
            cameraPos = cameraPos,
            maxRangeMeters = 256f,
            deviceTier = DeviceTier.STANDARD,
        )
        assertEquals(ParcelObjectHighlightCollector.MAX_OBJECTS_STANDARD, standard.targets.size)

        val highEnd = ParcelObjectHighlightCollector.collect(
            scene = scene,
            highlightedLocalIds = ids,
            cameraPos = cameraPos,
            maxRangeMeters = 256f,
            deviceTier = DeviceTier.HIGH_END,
        )
        assertEquals(ParcelObjectHighlightCollector.MAX_OBJECTS_HIGH_END, highEnd.targets.size)
    }

    @Test
    fun filamentAndGlesOverlayRenderersAllocateZeroGpuBytesWhenEmptyAndClearCleanly() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val session = ViewerSession(UrlConnectionHttp(), scope)
        try {
            val filamentOverlay = FilamentParcelObjectHighlightOverlayRenderer(session)
            assertEquals(0L, filamentOverlay.estimatedGeometryBytes)
            assertEquals(0, filamentOverlay.activeDrawCalls)
            assertEquals(0, filamentOverlay.activeTriangleCount)
            assertEquals(0, filamentOverlay.activeTargetCount)

            val glesOverlay = GlesParcelObjectHighlightOverlayRenderer(session)
            assertEquals(0L, glesOverlay.estimatedGeometryBytes)
            assertEquals(0, glesOverlay.activeTargetCount)
            glesOverlay.syncAndDraw(
                program = null,
                viewProj = FloatArray(16),
                whiteTextureId = 0,
                highlightedLocalIds = emptySet(),
                cameraPos = Vec3(128f, 128f, 25f),
                maxDrawDistanceMeters = 128f,
                deviceTier = DeviceTier.STANDARD,
                nowNanos = 1_000_000_000L,
                isEs3 = true,
                directToneMap = false,
            )
            assertEquals(0L, glesOverlay.estimatedGeometryBytes)
            assertEquals(0, glesOverlay.activeTargetCount)

            glesOverlay.clearGpuResources()
            glesOverlay.resetAfterContextLoss()
            glesOverlay.destroy()
            assertEquals(0L, glesOverlay.estimatedGeometryBytes)
        } finally {
            scope.cancel()
        }
    }
}
