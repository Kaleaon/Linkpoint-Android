package app.linkpoint.viewer.world

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.RenderMetadataOverlay
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesFrameCounters
import app.linkpoint.viewer.world.gles.GlesOverlayBufferOps
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesRenderMetadataOverlayRenderer
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.shared.RenderMetadataColorRgba
import app.linkpoint.viewer.world.shared.RenderMetadataLineBatch
import app.linkpoint.viewer.world.shared.RenderMetadataOverlayFramePlan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.nio.Buffer
import java.nio.ByteBuffer
import java.util.UUID

class FilamentTelemetryNeighborsAndOverlaysTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val stubHttp = object : Http {
        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(501, ByteArray(0))

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(501, ByteArray(0))
    }

    private fun withSession(block: (ViewerSession) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(stubHttp, scope)
        try {
            block(session)
        } finally {
            scope.cancel()
        }
    }

    private data class FakeDrawnObject(
        val faceIndexCounts: IntArray,
        val appliedHidden: BooleanArray,
    )

    @Test
    fun accumulateDrawnCollectionLoadFiltersHiddenFacesAcrossRootAndNeighborRegions() {
        val rootDrawn = listOf(
            FakeDrawnObject(
                faceIndexCounts = intArrayOf(36, 18, 24),
                appliedHidden = booleanArrayOf(false, true, false),
            ),
            FakeDrawnObject(
                faceIndexCounts = intArrayOf(12),
                appliedHidden = BooleanArray(0),
            ),
        )
        val neighborDrawn = listOf(
            FakeDrawnObject(
                faceIndexCounts = intArrayOf(30, 60, 15),
                appliedHidden = booleanArrayOf(true, false),
            ),
            FakeDrawnObject(
                faceIndexCounts = intArrayOf(9, 9),
                appliedHidden = booleanArrayOf(true, true),
            ),
        )

        var calls = 2 // simulated staticInstancePool.totalDrawCalls
        var tris = 100 // simulated staticInstancePool.totalTriangleCount
        accumulateDrawnCollectionLoad(
            entries = rootDrawn,
            faceCountOf = { it.faceIndexCounts.size },
            faceIndexCountAt = { obj, i -> obj.faceIndexCounts[i] },
            appliedHiddenOf = { it.appliedHidden },
        ) { faceTris ->
            calls++
            tris += faceTris
        }
        accumulateDrawnCollectionLoad(
            entries = neighborDrawn,
            faceCountOf = { it.faceIndexCounts.size },
            faceIndexCountAt = { obj, i -> obj.faceIndexCounts[i] },
            appliedHiddenOf = { it.appliedHidden },
        ) { faceTris ->
            calls++
            tris += faceTris
        }

        // Root visible: faces 0 (12 tris), 2 (8 tris), 0 (4 tris) => 3 calls, 24 tris.
        // Neighbor visible: face 1 (20 tris), face 2 (5 tris, beyond hidden.size) => 2 calls, 25 tris.
        // Static pool: 2 calls, 100 tris.
        assertEquals(7, calls)
        assertEquals(149, tris)
    }

    @Test
    fun populateFilamentFrameDrawLoadSumsNeighborTerrainsAndActiveOverlaysOnly() {
        val acc = FilamentDrawLoadAccumulator()

        // 1. Single-region scene with overlays disabled and allocated-but-hidden pools.
        val baseline = populateFilamentFrameDrawLoad(
            out = acc,
            primAndAvatarDrawCalls = 30,
            primAndAvatarTriangles = 9_000,
            rootTerrainDrawCalls = 4,
            rootTerrainTriangles = 8_192,
            neighborTerrainDrawCalls = 0,
            neighborTerrainTriangles = 0,
            skyAndWaterDrawCalls = 3,
            skyAndWaterTriangles = 900,
            particleDrawCalls = 2,
            particleTriangles = 200,
            hudDrawCalls = 1,
            hudTriangles = 40,
            parcelOverlayFaceCount = 0,
            parcelOverlayTriangles = 0,
            physicsOverlayDrawCalls = 0,
            physicsOverlayTriangles = 0,
            arrayGhostOverlayDrawCalls = 0,
            arrayGhostOverlayTriangles = 0,
            renderMetadataOverlayDrawCalls = 0,
            beaconAddedToScene = false,
            beaconEntity = 99,
            beaconFaceIndexCount = 72,
            categoryBeaconInScene = listOf(false, false, false),
            objectUpdateBlipInScene = listOf(false, false),
            objectUpdateBlipFaceIndexCount = 36,
        )
        assertEquals(acc, baseline)
        assertEquals(40, acc.drawCalls)
        assertEquals(18_332, acc.triangleCount)

        // 2. Multi-region scene with neighbor terrains + active overlays + mixed active/hidden pools.
        val _ = populateFilamentFrameDrawLoad(
            out = acc,
            primAndAvatarDrawCalls = 30,
            primAndAvatarTriangles = 9_000,
            rootTerrainDrawCalls = 4,
            rootTerrainTriangles = 8_192,
            neighborTerrainDrawCalls = 6,
            neighborTerrainTriangles = 12_288,
            skyAndWaterDrawCalls = 3,
            skyAndWaterTriangles = 900,
            particleDrawCalls = 2,
            particleTriangles = 200,
            hudDrawCalls = 1,
            hudTriangles = 40,
            parcelOverlayFaceCount = 3,
            parcelOverlayTriangles = 480,
            physicsOverlayDrawCalls = 4, // e.g., 2 TRIANGLES fill + 2 LINES wire
            physicsOverlayTriangles = 240,
            arrayGhostOverlayDrawCalls = 6, // e.g., 3 TRIANGLES fill + 3 LINES wire
            arrayGhostOverlayTriangles = 360,
            renderMetadataOverlayDrawCalls = 2, // 2 active LINES slots, 0 triangles
            beaconAddedToScene = true,
            beaconEntity = 99,
            beaconFaceIndexCount = 72, // 24 tris
            categoryBeaconInScene = listOf(true, false, true, false), // 2 active => 2 calls, 48 tris
            objectUpdateBlipInScene = listOf(false, true, true, false), // 2 active => 2 calls, 24 tris
            objectUpdateBlipFaceIndexCount = 36, // 12 tris each
        )
        // Base passes: 30 + (4 + 6) + 3 + 2 + 1 = 46 calls; 9000 + (8192 + 12288) + 900 + 200 + 40 = 30620 tris.
        // Overlays: 3 + 4 + 6 + 2 + 1 (beacon) + 2 (cat beacons) + 2 (blips) = 20 calls;
        //           480 + 240 + 360 + 0 + 24 + 48 + 24 = 1176 tris.
        assertEquals(66, acc.drawCalls)
        assertEquals(31_796, acc.triangleCount)

        // 3. beaconAddedToScene = true with beaconEntity = 0 must not count a beacon draw call.
        val _ = populateFilamentFrameDrawLoad(
            out = acc,
            primAndAvatarDrawCalls = 0,
            primAndAvatarTriangles = 0,
            rootTerrainDrawCalls = 0,
            rootTerrainTriangles = 0,
            neighborTerrainDrawCalls = 0,
            neighborTerrainTriangles = 0,
            skyAndWaterDrawCalls = 0,
            skyAndWaterTriangles = 0,
            particleDrawCalls = 0,
            particleTriangles = 0,
            hudDrawCalls = 0,
            hudTriangles = 0,
            parcelOverlayFaceCount = 0,
            parcelOverlayTriangles = 0,
            physicsOverlayDrawCalls = 0,
            physicsOverlayTriangles = 0,
            arrayGhostOverlayDrawCalls = 0,
            arrayGhostOverlayTriangles = 0,
            renderMetadataOverlayDrawCalls = 0,
            beaconAddedToScene = true,
            beaconEntity = 0,
            beaconFaceIndexCount = 72,
            categoryBeaconInScene = emptyList(),
            objectUpdateBlipInScene = emptyList(),
            objectUpdateBlipFaceIndexCount = 36,
        )
        assertEquals(0, acc.drawCalls)
        assertEquals(0, acc.triangleCount)
    }

    @Test
    fun filamentRenderMetadataOverlaySlotPoolCountsOnlySlotsWithActiveVertices() {
        val ops = RecordingSlotOps()
        val pool = FilamentRenderMetadataOverlaySlotPool(ops)
        assertEquals(0, pool.activeDrawCalls)

        val maskBoth = RenderMetadataOverlay.BOUNDING_BOXES.bit or RenderMetadataOverlay.AVATAR_JOINTS.bit
        pool.applyPlan(
            activeGeoMask = maskBoth,
            plan = RenderMetadataOverlayFramePlan(
                batches = listOf(
                    syntheticBatch(RenderMetadataOverlay.BOUNDING_BOXES, segmentCount = 12),
                    syntheticBatch(RenderMetadataOverlay.AVATAR_JOINTS, segmentCount = 24),
                ),
                signature = 1L,
                totalSegmentCount = 36,
                collectedObjectCount = 1,
                collectedNormalNeedleCount = 0,
                collectedAvatarCount = 1,
                collectedLightCount = 0,
                collectedProbeCount = 0,
            ),
        )
        assertEquals(2, pool.activeSlotCount)
        assertEquals(2, pool.activeDrawCalls)

        // When one enabled overlay produces 0 segments, its persistent slot remains allocated
        // with activeVertexCount == 0 and must not be counted in activeDrawCalls.
        pool.applyPlan(
            activeGeoMask = maskBoth,
            plan = RenderMetadataOverlayFramePlan(
                batches = listOf(
                    syntheticBatch(RenderMetadataOverlay.BOUNDING_BOXES, segmentCount = 12),
                ),
                signature = 2L,
                totalSegmentCount = 12,
                collectedObjectCount = 1,
                collectedNormalNeedleCount = 0,
                collectedAvatarCount = 0,
                collectedLightCount = 0,
                collectedProbeCount = 0,
            ),
        )
        assertEquals(2, pool.activeSlotCount)
        assertEquals(1, pool.activeDrawCalls)

        // Empty plan hides all remaining enabled slots -> 0 active draw calls even while slots persist.
        pool.applyPlan(activeGeoMask = maskBoth, plan = RenderMetadataOverlayFramePlan.EMPTY)
        assertEquals(2, pool.activeSlotCount)
        assertEquals(0, pool.activeDrawCalls)

        // clear() destroys all slots and keeps activeDrawCalls at 0.
        pool.clear()
        assertEquals(0, pool.activeSlotCount)
        assertEquals(0, pool.activeDrawCalls)
    }

    @Test
    fun glesRenderMetadataOverlayRendererRecordsLinesDrawCallWhenActive() {
        withSession { session ->
            val glOps = RecordingGlesOverlayBufferOps()
            val renderer = GlesRenderMetadataOverlayRenderer(session, glOps)
            val program = GlesProgram(
                id = GlesShaderProgramId.PARTICLE,
                handle = 1,
                glslVersionLabel = "300 es",
                maxBones = 0,
            )
            val viewProj = FloatArray(16)
            val counters = GlesFrameCounters()

            // 1. Disabled overlay records 0 draw calls.
            renderer.syncAndDraw(
                program = program,
                viewProj = viewProj,
                whiteTextureId = 1,
                filter = RenderDebugFilter(),
                cameraPos = Vec3.ZERO,
                cameraForward = Vec3(1f, 0f, 0f),
                maxDrawDistanceMeters = 64f,
                nowNanos = 1_000_000_000L,
                linearOutput = false,
                avatarPoseProvider = { null },
                meshFacesProvider = { null },
                counters = counters,
            )
            assertEquals(0, counters.drawCalls)
            assertEquals(0, counters.triangleCount)

            // 2. Enabled overlay on an empty scene records 0 draw calls.
            val bboxFilter = RenderDebugFilter(
                renderMetadataMask = RenderMetadataOverlay.BOUNDING_BOXES.bit,
            )
            renderer.syncAndDraw(
                program = program,
                viewProj = viewProj,
                whiteTextureId = 1,
                filter = bboxFilter,
                cameraPos = Vec3.ZERO,
                cameraForward = Vec3(1f, 0f, 0f),
                maxDrawDistanceMeters = 64f,
                nowNanos = 2_000_000_000L,
                linearOutput = false,
                avatarPoseProvider = { null },
                meshFacesProvider = { null },
                counters = counters,
            )
            assertEquals(0, counters.drawCalls)
            assertEquals(0, counters.triangleCount)

            // 3. Enabled overlay with a scene object records 1 LINES draw call and 0 triangles.
            session.scene.putForTest(
                SimObject(
                    localId = 101L,
                    fullId = UUID(0L, 101L),
                    position = Vec3(5f, 0f, 0f),
                    scale = Vec3(1f, 1f, 1f),
                ),
            )
            renderer.syncAndDraw(
                program = program,
                viewProj = viewProj,
                whiteTextureId = 1,
                filter = bboxFilter,
                cameraPos = Vec3.ZERO,
                cameraForward = Vec3(1f, 0f, 0f),
                maxDrawDistanceMeters = 64f,
                nowNanos = 3_000_000_000L,
                linearOutput = false,
                avatarPoseProvider = { null },
                meshFacesProvider = { null },
                counters = counters,
            )
            assertEquals(1, counters.drawCalls)
            assertEquals(0, counters.triangleCount)

            // 4. Subsequent frame with cached plan also records 1 draw call and 0 triangles.
            renderer.syncAndDraw(
                program = program,
                viewProj = viewProj,
                whiteTextureId = 1,
                filter = bboxFilter,
                cameraPos = Vec3.ZERO,
                cameraForward = Vec3(1f, 0f, 0f),
                maxDrawDistanceMeters = 64f,
                nowNanos = 3_016_000_000L,
                linearOutput = false,
                avatarPoseProvider = { null },
                meshFacesProvider = { null },
                counters = counters,
            )
            assertEquals(2, counters.drawCalls)
            assertEquals(0, counters.triangleCount)

            // 5. Omitting counters (default null) succeeds cleanly.
            renderer.syncAndDraw(
                program = program,
                viewProj = viewProj,
                whiteTextureId = 1,
                filter = bboxFilter,
                cameraPos = Vec3.ZERO,
                cameraForward = Vec3(1f, 0f, 0f),
                maxDrawDistanceMeters = 64f,
                nowNanos = 3_032_000_000L,
                linearOutput = false,
                avatarPoseProvider = { null },
                meshFacesProvider = { null },
            )
            assertEquals(2, counters.drawCalls)
            renderer.destroy()
        }
    }

    private fun syntheticBatch(overlay: RenderMetadataOverlay, segmentCount: Int): RenderMetadataLineBatch {
        val endpoints = FloatArray(segmentCount * 6) { idx -> (idx % 13).toFloat() * 0.5f }
        return RenderMetadataLineBatch(
            overlay = overlay,
            color = RenderMetadataColorRgba(0.2f, 0.8f, 1.0f, 1.0f),
            endpoints = endpoints,
            segmentCount = segmentCount,
        )
    }

    private class RecordingSlotOps : FilamentOverlaySlotOps<Int> {
        private var nextId = 1

        override fun createSlot(
            vertexCapacity: Int,
            usesUintIndices: Boolean,
            color: RenderMetadataColorRgba,
        ): Int = nextId++

        override fun uploadVerticesAndSetCount(
            slot: Int,
            vertexData: ByteBuffer,
            activeVertexCount: Int,
        ) = Unit

        override fun setActiveVertexCount(
            slot: Int,
            activeVertexCount: Int,
        ) = Unit

        override fun destroySlot(slot: Int) = Unit
    }

    private class RecordingGlesOverlayBufferOps : GlesOverlayBufferOps {
        private var nextId = 1

        override fun genBuffer(): Int = nextId++

        override fun deleteBuffer(vbo: Int) = Unit

        override fun bindArrayBuffer(vbo: Int) = Unit

        override fun bufferData(sizeBytes: Int, data: Buffer?, usage: Int) = Unit

        override fun bufferSubData(offsetBytes: Int, sizeBytes: Int, data: Buffer) = Unit
    }
}
