package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesParcelHighlightOverlayRenderer
import app.linkpoint.viewer.world.shared.ParcelHighlightOverlayCollector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class ParcelHighlightOverlayRendererTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun collectorEmitsRootsPromotesChildrenSkipsAvatarsAndBoundsByDeviceTier() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(UrlConnectionHttp(), scope)
        try {
            val rootId = 1001L
            val childId = 1002L
            val avatarId = 1003L
            val attachId = 1004L
            session.scene.putForTest(
                SimObject(
                    localId = rootId,
                    fullId = UUID.randomUUID(),
                    pcode = PCode.PRIM,
                    position = Vec3(10f, 10f, 20f),
                    rotation = Quat.IDENTITY,
                    scale = Vec3(2f, 3f, 4f),
                ),
            )
            session.scene.putForTest(
                SimObject(
                    localId = childId,
                    fullId = UUID.randomUUID(),
                    parentId = rootId,
                    pcode = PCode.PRIM,
                    position = Vec3(1f, 0f, 0f),
                    rotation = Quat.IDENTITY,
                    scale = Vec3(1f, 1f, 1f),
                ),
            )
            session.scene.putForTest(
                SimObject(
                    localId = avatarId,
                    fullId = UUID.randomUUID(),
                    pcode = PCode.AVATAR,
                    position = Vec3(11f, 10f, 20f),
                    rotation = Quat.IDENTITY,
                    scale = Vec3(0.5f, 0.5f, 1.8f),
                ),
            )
            session.scene.putForTest(
                SimObject(
                    localId = attachId,
                    fullId = UUID.randomUUID(),
                    pcode = PCode.PRIM,
                    attachmentPoint = 1,
                    position = Vec3(11f, 10f, 20f),
                    rotation = Quat.IDENTITY,
                    scale = Vec3(0.2f, 0.2f, 0.2f),
                ),
            )

            // Both rootId and childId promote to the same root; avatar and attachment are excluded.
            val targets = ParcelHighlightOverlayCollector.collect(
                scene = session.scene,
                highlightedLocalIds = setOf(rootId, childId, avatarId, attachId),
                cameraPos = Vec3(0f, 0f, 20f),
                deviceTier = DeviceTier.STANDARD,
            )
            assertEquals(1, targets.size)
            assertEquals(rootId, targets[0].localId)
            assertTrue(targets[0].scale.x > 2f)
            assertTrue(targets[0].scale.y > 3f)
            assertTrue(targets[0].scale.z > 4f)

            // Populate > CONSTRAINED limit and verify tier bounding keeps nearest objects.
            val manyIds = LinkedHashSet<Long>()
            for (i in 1..120) {
                val id = 2000L + i
                manyIds += id
                session.scene.putForTest(
                    SimObject(
                        localId = id,
                        fullId = UUID.randomUUID(),
                        pcode = PCode.PRIM,
                        position = Vec3(i.toFloat(), 0f, 20f),
                        rotation = Quat.IDENTITY,
                        scale = Vec3(1f, 1f, 1f),
                    ),
                )
            }
            val constrainedTargets = ParcelHighlightOverlayCollector.collect(
                scene = session.scene,
                highlightedLocalIds = manyIds,
                cameraPos = Vec3(0f, 0f, 20f),
                deviceTier = DeviceTier.CONSTRAINED,
            )
            assertEquals(ParcelHighlightOverlayCollector.MAX_HIGHLIGHTS_CONSTRAINED, constrainedTargets.size)
            assertEquals(2001L, constrainedTargets.first().localId)

            val standardTargets = ParcelHighlightOverlayCollector.collect(
                scene = session.scene,
                highlightedLocalIds = manyIds,
                cameraPos = Vec3(0f, 0f, 20f),
                deviceTier = DeviceTier.STANDARD,
            )
            assertEquals(ParcelHighlightOverlayCollector.MAX_HIGHLIGHTS_STANDARD, standardTargets.size)

            val highEndTargets = ParcelHighlightOverlayCollector.collect(
                scene = session.scene,
                highlightedLocalIds = manyIds,
                cameraPos = Vec3(0f, 0f, 20f),
                deviceTier = DeviceTier.HIGH_END,
            )
            assertEquals(120, highEndTargets.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun filamentAndGlesHighlightRenderersStartEmptyCollectTargetsAndReleaseOnClear() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(UrlConnectionHttp(), scope)
        try {
            val objId = 5001L
            session.scene.putForTest(
                SimObject(
                    localId = objId,
                    fullId = UUID.randomUUID(),
                    pcode = PCode.PRIM,
                    position = Vec3(128f, 128f, 25f),
                    rotation = Quat.IDENTITY,
                    scale = Vec3(4f, 4f, 3f),
                ),
            )

            val filament = FilamentParcelHighlightOverlayRenderer(session)
            assertEquals(0L, filament.estimatedGeometryBytes)
            assertEquals(0, filament.activeEntityCount)
            assertEquals(0, filament.activeDrawCalls)
            assertEquals(0, filament.activeTriangleCount)
            val handles = HashSet<Long>()
            filament.collectActiveMaterialHandles(
                out = handles,
                instanceOf = { error("No entities should be queried when empty") },
                primitiveCountOf = { error("No primitives should be queried when empty") },
                materialHandleAt = { _, _ -> error("No materials should be queried when empty") },
            )
            assertTrue(handles.isEmpty())

            val filamentTargets = filament.collectTargets(setOf(objId), Vec3(120f, 120f, 25f), DeviceTier.STANDARD)
            assertEquals(1, filamentTargets.size)
            assertEquals(objId, filamentTargets[0].localId)
            filament.abandonCpuOnly()
            assertEquals(0L, filament.estimatedGeometryBytes)
            assertEquals(0, filament.activeEntityCount)

            val gles = GlesParcelHighlightOverlayRenderer(session)
            assertEquals(0L, gles.estimatedGeometryBytes)
            assertEquals(0, gles.lastTargetCount)
            val glesTargets = gles.collectTargets(setOf(objId), Vec3(120f, 120f, 25f), DeviceTier.STANDARD)
            assertEquals(1, glesTargets.size)
            assertEquals(objId, glesTargets[0].localId)
            gles.syncAndDraw(
                program = null,
                viewProj = FloatArray(16),
                whiteTextureId = 0,
                highlightedLocalIds = emptySet(),
                cameraPos = Vec3(120f, 120f, 25f),
                deviceTier = DeviceTier.STANDARD,
                isEs3 = true,
                directToneMap = false,
            )
            assertEquals(0L, gles.estimatedGeometryBytes)
            assertEquals(0, gles.lastTargetCount)
            gles.resetAfterContextLoss()
            assertEquals(0L, gles.estimatedGeometryBytes)
            gles.destroy()
            assertEquals(0L, gles.estimatedGeometryBytes)
        } finally {
            scope.cancel()
        }
    }
}
