package app.linkpoint.viewer.world

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.FramePerformanceTelemetry
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.RenderMetadataOverlay
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesFrameCounters
import app.linkpoint.viewer.world.gles.GlesOverlayBufferOps
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesRenderMetadataOverlayRenderer
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.shared.FpsWindowRollover
import app.linkpoint.viewer.world.shared.FramePacingTelemetry
import app.linkpoint.viewer.world.shared.RenderMetadataColorRgba
import app.linkpoint.viewer.world.shared.RenderMetadataLineBatch
import app.linkpoint.viewer.world.shared.RenderMetadataOverlayFramePlan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.Buffer
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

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

    private data class FakeStaticBatch(
        val memberIds: LongArray,
        val activeCount: Int,
        val faceIndexCounts: IntArray,
        val castShadows: Boolean,
    )

    @Test
    fun visibleDrawnAndStaticPoolHelpersFilterByVisibleCandidateIds() {
        val drawnMap = linkedMapOf(
            1L to FakeDrawnObject(faceIndexCounts = intArrayOf(36, 18), appliedHidden = booleanArrayOf(false, false)),
            2L to FakeDrawnObject(faceIndexCounts = intArrayOf(60), appliedHidden = booleanArrayOf(false)),
            3L to FakeDrawnObject(faceIndexCounts = intArrayOf(90, 30), appliedHidden = booleanArrayOf(true, false)),
        )
        val visibleIds = setOf(1L, 3L)

        var drawnCalls = 0
        var drawnTris = 0
        accumulateVisibleDrawnMapLoad(
            entries = drawnMap,
            visibleKeys = visibleIds,
            faceCountOf = { it.faceIndexCounts.size },
            faceIndexCountAt = { obj, i -> obj.faceIndexCounts[i] },
            appliedHiddenOf = { it.appliedHidden },
        ) { _, faceTris ->
            drawnCalls++
            drawnTris += faceTris
        }
        // Object 1: 12 + 6 = 18 tris (2 calls); Object 2 culled; Object 3: face 0 hidden, face 1 = 10 tris (1 call).
        assertEquals(3, drawnCalls)
        assertEquals(28, drawnTris)

        val batches = listOf(
            FakeStaticBatch(
                memberIds = longArrayOf(10L, 11L, StaticInstancingPolicy.VACANT_SLOT_MEMBER_ID),
                activeCount = 2,
                faceIndexCounts = intArrayOf(36, 24), // 12 + 8 = 20 tris per instance
                castShadows = true,
            ),
            FakeStaticBatch(
                memberIds = longArrayOf(20L, 21L),
                activeCount = 2,
                faceIndexCounts = intArrayOf(30), // 10 tris per instance
                castShadows = false,
            ),
        )
        var staticCalls = 0
        var staticTris = 0
        accumulateVisibleStaticPoolLoad(
            forEachBatch = { action -> batches.forEach(action) },
            visibleLocalIds = setOf(10L),
            memberIdsOf = { it.memberIds },
            activeCountOf = { it.activeCount },
            faceCountOf = { it.faceIndexCounts.size },
            faceIndexCountAt = { batch, i -> batch.faceIndexCounts[i] },
        ) { _, batchCalls, batchTris ->
            staticCalls += batchCalls
            staticTris += batchTris
        }
        // Only batch 0 has 1 visible member (10L): 2 face draw calls, 20 tris. Batch 1 is fully culled.
        assertEquals(2, staticCalls)
        assertEquals(20, staticTris)
    }

    @Test
    fun refreshVisibleCandidateIdsFromFrustumUpdatesOnCameraRotationWithoutSceneSync() {
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = 100L,
                fullId = UUID.randomUUID(),
                position = Vec3(0f, 15f, 25f),
                scale = Vec3(1f, 1f, 1f),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 200L,
                fullId = UUID.randomUUID(),
                position = Vec3(0f, -15f, 25f),
                scale = Vec3(1f, 1f, 1f),
            ),
        )
        val residentIds = listOf(100L, 200L)
        val visibleIds = HashSet<Long>()

        // Camera looking +Y sees object 100L only.
        val sigNorth = computeFilamentCameraDrawLoadSignature(
            camX = 0f,
            camY = 0f,
            camZ = 25f,
            targetX = 0f,
            targetY = 10f,
            targetZ = 25f,
            fovDegrees = 60f,
        )
        val northCuller = FrustumCuller.fromCamera(
            pose = CameraPose(
                eye = Vec3(0f, 0f, 25f),
                center = Vec3(0f, 10f, 25f),
                up = Vec3(0f, 0f, 1f),
                fovYDegrees = 60f,
            ),
            aspect = 16f / 9f,
            near = 0.25f,
            far = 128f,
        )
        assertTrue(refreshVisibleCandidateIdsFromFrustum(scene, residentIds, northCuller, visibleIds))
        assertEquals(setOf(100L), visibleIds)

        // Calling again with unchanged frustum reports no change.
        assertFalse(refreshVisibleCandidateIdsFromFrustum(scene, residentIds, northCuller, visibleIds))

        // Rotating camera to -Y changes signature and swaps visible candidate set to 200L.
        val sigSouth = computeFilamentCameraDrawLoadSignature(
            camX = 0f,
            camY = 0f,
            camZ = 25f,
            targetX = 0f,
            targetY = -10f,
            targetZ = 25f,
            fovDegrees = 60f,
        )
        assertNotEquals(sigNorth, sigSouth)
        val southCuller = FrustumCuller.fromCamera(
            pose = CameraPose(
                eye = Vec3(0f, 0f, 25f),
                center = Vec3(0f, -10f, 25f),
                up = Vec3(0f, 0f, 1f),
                fovYDegrees = 60f,
            ),
            aspect = 16f / 9f,
            near = 0.25f,
            far = 128f,
        )
        assertTrue(refreshVisibleCandidateIdsFromFrustum(scene, residentIds, southCuller, visibleIds))
        assertEquals(setOf(200L), visibleIds)
    }

    @Test
    fun populateFilamentFrameDrawLoadSeparatesMainAndOffscreenPassesAndSumsTotals() {
        val acc = FilamentDrawLoadAccumulator()
        val _ = populateFilamentFrameDrawLoad(
            out = acc,
            primAndAvatarDrawCalls = 40,
            primAndAvatarTriangles = 12_000,
            rootTerrainDrawCalls = 4,
            rootTerrainTriangles = 4_000,
            neighborTerrainDrawCalls = 0,
            neighborTerrainTriangles = 0,
            skyAndWaterDrawCalls = 2,
            skyAndWaterTriangles = 500,
            particleDrawCalls = 1,
            particleTriangles = 100,
            hudDrawCalls = 1,
            hudTriangles = 20,
            parcelOverlayFaceCount = 0,
            parcelOverlayTriangles = 0,
            physicsOverlayDrawCalls = 0,
            physicsOverlayTriangles = 0,
            arrayGhostOverlayDrawCalls = 0,
            arrayGhostOverlayTriangles = 0,
            renderMetadataOverlayDrawCalls = 0,
            beaconAddedToScene = false,
            beaconEntity = 0,
            beaconFaceIndexCount = 0,
            categoryBeaconInScene = emptyList(),
            objectUpdateBlipInScene = emptyList(),
            objectUpdateBlipFaceIndexCount = 0,
            shadowCasterDrawCalls = 25,
            shadowCasterTriangles = 8_000,
            sunShadowCascadeCount = 2,
            projectorShadowSlotCount = 1,
            localProbeSceneRedraw = true,
            planarMirrorRedraw = false,
            waterPlanarReflectionRedraw = true,
            refractionPassCount = 1,
            sceneDepthRedraw = true,
        )

        // Main pass: 40 + 4 + 2 + 1 + 1 = 48 calls; 12_000 + 4_000 + 500 + 100 + 20 = 16_620 tris.
        assertEquals(48, acc.mainPassDrawCalls)
        assertEquals(16_620, acc.mainPassTriangleCount)

        // Offscreen:
        // - Shadows: (2 sun + 1 projector = 3) * (25 + 4 = 29 calls, 8_000 + 4_000 = 12_000 tris) => 87 calls, 36_000 tris
        // - Reflection/Probe/Refraction: (1 probe + 1 water + 1 refraction = 3) * (40 + 4 + 2 = 46 calls, 16_500 tris) => 138 calls, 49_500 tris
        // - Scene depth: 1 * (40 + 4 = 44 calls, 16_000 tris)
        // Total offscreen: 87 + 138 + 44 = 269 calls; 36_000 + 49_500 + 16_000 = 101_500 tris.
        assertEquals(269, acc.offscreenDrawCalls)
        assertEquals(101_500, acc.offscreenTriangleCount)
        assertEquals(acc.mainPassDrawCalls + acc.offscreenDrawCalls, acc.drawCalls)
        assertEquals(acc.mainPassTriangleCount + acc.offscreenTriangleCount, acc.triangleCount)
    }

    @Test
    fun nonSyncCameraRotationRefreshesDrawLoadAtMostOncePerStatsRolloverWindow() {
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = 100L,
                fullId = UUID.randomUUID(),
                position = Vec3(0f, 15f, 25f),
                scale = Vec3(1f, 1f, 1f),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 200L,
                fullId = UUID.randomUUID(),
                position = Vec3(0f, -15f, 25f),
                scale = Vec3(1f, 1f, 1f),
            ),
        )
        val drawnResidentIds = listOf(100L)
        val staticResidentIds = listOf(200L)
        val visibleIds = hashSetOf(100L)
        val northPose = CameraPose(
            eye = Vec3(0f, 0f, 25f),
            center = Vec3(0f, 10f, 25f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        var lastSignature = computeFilamentCameraDrawLoadSignature(
            camX = northPose.eye.x,
            camY = northPose.eye.y,
            camZ = northPose.eye.z,
            targetX = northPose.center.x,
            targetY = northPose.center.y,
            targetZ = northPose.center.z,
            fovDegrees = 60f,
        )
        var hasSnapshot = true
        var recomputeCount = 0
        var cachedMainCalls = 5
        var cachedMainTris = 1_000
        var cachedOffscreenCalls = 2
        var cachedOffscreenTris = 400
        val telemetry = FramePacingTelemetry(
            windowSize = 64,
            drawTelemetryScope = FramePerformanceTelemetry.DRAW_SCOPE_CULLED_CPU_ESTIMATE,
        )

        var fpsClockNanos = 1_000_000_000L
        var frames = 0
        val frameStepNanos = (FpsWindowRollover.WINDOW_THRESHOLD_NANOS + 59L) / 60L
        var rolloverCount = 0
        var lastRolloverSnapshot: FramePacingTelemetry.Snapshot? = null

        // Simulate 60 non-sync frames orbiting smoothly from +Y (north) to -Y (south).
        for (i in 1..60) {
            val frameTimeNanos = fpsClockNanos + i * frameStepNanos
            val angleRad = (Math.PI * i) / 60.0
            val pose = CameraPose(
                eye = Vec3(0f, 0f, 25f),
                center = Vec3((10.0 * sin(angleRad)).toFloat(), (10.0 * cos(angleRad)).toFloat(), 25f),
                up = Vec3(0f, 0f, 1f),
                fovYDegrees = 60f,
            )
            // Non-sync frames record cached counters in O(1) without scanning the scene.
            telemetry.recordRenderLoopFrame(
                frameDurationNanos = frameStepNanos,
                deadlineMissed = false,
                syncNanos = 0L,
                avatarSkinNanos = 0L,
                uiNanos = 0L,
                swapNanos = 0L,
                drawCalls = cachedMainCalls,
                triangleCount = cachedMainTris,
                textureBytes = 0L,
                geometryBytes = 0L,
                shadowBufferBytes = 0L,
                offscreenDrawCalls = cachedOffscreenCalls,
                offscreenTriangleCount = cachedOffscreenTris,
            )
            frames++

            val sample = FpsWindowRollover.evaluate(
                frames = frames,
                fpsClockNanos = fpsClockNanos,
                frameTimeNanos = frameTimeNanos,
            )
            if (sample != null) {
                rolloverCount++
                val culler = FrustumCuller.fromCamera(
                    pose = pose,
                    aspect = 16f / 9f,
                    near = 0.25f,
                    far = 128f,
                )
                val refreshed = refreshVisibleDrawLoadIfCameraChanged(
                    pose = pose,
                    fovDegrees = 60f,
                    lastCameraSignature = lastSignature,
                    hasVisibleCandidateSnapshot = hasSnapshot,
                    scene = scene,
                    drawnResidentIds = drawnResidentIds,
                    staticResidentIds = staticResidentIds,
                    culler = culler,
                    outVisibleIds = visibleIds,
                    onSignatureUpdated = { lastSignature = it },
                    onSnapshotEstablished = { hasSnapshot = true },
                    recomputeDrawnLoadMetrics = {
                        recomputeCount++
                        cachedMainCalls = if (200L in visibleIds) 12 else 0
                        cachedMainTris = if (200L in visibleIds) 3_600 else 0
                        cachedOffscreenCalls = if (200L in visibleIds) 4 else 0
                        cachedOffscreenTris = if (200L in visibleIds) 1_200 else 0
                    },
                )
                assertTrue(refreshed)
                telemetry.recordDrawLoad(
                    drawCalls = cachedMainCalls,
                    triangleCount = cachedMainTris,
                    offscreenDrawCalls = cachedOffscreenCalls,
                    offscreenTriangleCount = cachedOffscreenTris,
                )
                lastRolloverSnapshot = telemetry.snapshot(frameTimeNanos)
                frames = 0
                fpsClockNanos = frameTimeNanos
            } else {
                // Between rollovers, no frustum scan or metric recomputation has occurred.
                assertEquals(0, recomputeCount)
            }
        }

        assertEquals(1, rolloverCount)
        assertEquals(1, recomputeCount)
        assertEquals(setOf(200L), visibleIds)
        val published = requireNotNull(lastRolloverSnapshot)
        assertEquals(12, published.mainPassDrawCalls)
        assertEquals(3_600, published.mainPassTriangleCount)
        assertEquals(4, published.offscreenDrawCalls)
        assertEquals(1_200, published.offscreenTriangleCount)
        assertEquals(16, published.drawCalls)
        assertEquals(4_800, published.triangleCount)
    }

    @Test
    fun diagnosticsSnapshotRefreshesDrawLoadImmediatelyAfterCameraRotationAndSkipsWhenStationary() {
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = 100L,
                fullId = UUID.randomUUID(),
                position = Vec3(0f, 15f, 25f),
                scale = Vec3(1f, 1f, 1f),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 200L,
                fullId = UUID.randomUUID(),
                position = Vec3(0f, -15f, 25f),
                scale = Vec3(1f, 1f, 1f),
            ),
        )
        // Include an unrelated occluded-hysteresis ID (999L) to ensure non-resident entries are preserved.
        val visibleIds = hashSetOf(100L, 999L)
        val northPose = CameraPose(
            eye = Vec3(0f, 0f, 25f),
            center = Vec3(0f, 10f, 25f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val southPose = CameraPose(
            eye = Vec3(0f, 0f, 25f),
            center = Vec3(0f, -10f, 25f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val southCuller = FrustumCuller.fromCamera(
            pose = southPose,
            aspect = 16f / 9f,
            near = 0.25f,
            far = 128f,
        )
        var lastSignature = computeFilamentCameraDrawLoadSignature(
            camX = northPose.eye.x,
            camY = northPose.eye.y,
            camZ = northPose.eye.z,
            targetX = northPose.center.x,
            targetY = northPose.center.y,
            targetZ = northPose.center.z,
            fovDegrees = 60f,
        )
        var hasSnapshot = true
        var recomputeCount = 0
        val telemetry = FramePacingTelemetry(
            windowSize = 16,
            drawTelemetryScope = FramePerformanceTelemetry.DRAW_SCOPE_CULLED_CPU_ESTIMATE,
        )
        telemetry.recordRenderLoopFrame(
            frameDurationNanos = 16_000_000L,
            deadlineMissed = false,
            syncNanos = 0L,
            avatarSkinNanos = 0L,
            uiNanos = 0L,
            swapNanos = 0L,
            drawCalls = 5,
            triangleCount = 1_000,
            textureBytes = 0L,
            geometryBytes = 0L,
            shadowBufferBytes = 0L,
            offscreenDrawCalls = 2,
            offscreenTriangleCount = 400,
        )

        // Immediate diagnostics capture after rotating south refreshes draw load before snapshot().
        val firstRefresh = refreshVisibleDrawLoadIfCameraChanged(
            pose = southPose,
            fovDegrees = 60f,
            lastCameraSignature = lastSignature,
            hasVisibleCandidateSnapshot = hasSnapshot,
            scene = scene,
            drawnResidentIds = listOf(100L),
            staticResidentIds = listOf(200L),
            culler = southCuller,
            outVisibleIds = visibleIds,
            onSignatureUpdated = { lastSignature = it },
            onSnapshotEstablished = { hasSnapshot = true },
            recomputeDrawnLoadMetrics = {
                recomputeCount++
                telemetry.recordDrawLoad(
                    drawCalls = 18,
                    triangleCount = 5_400,
                    offscreenDrawCalls = 6,
                    offscreenTriangleCount = 1_800,
                )
            },
        )
        assertTrue(firstRefresh)
        assertEquals(1, recomputeCount)
        assertEquals(setOf(200L, 999L), visibleIds)
        val diagSnap = telemetry.snapshot(nowNanos = 500_000_000L)
        assertEquals(18, diagSnap.mainPassDrawCalls)
        assertEquals(5_400, diagSnap.mainPassTriangleCount)
        assertEquals(6, diagSnap.offscreenDrawCalls)
        assertEquals(1_800, diagSnap.offscreenTriangleCount)
        assertEquals(24, diagSnap.drawCalls)
        assertEquals(7_200, diagSnap.triangleCount)

        // Second diagnostics capture at the same camera pose skips rescanning in O(1).
        val secondRefresh = refreshVisibleDrawLoadIfCameraChanged(
            pose = southPose,
            fovDegrees = 60f,
            lastCameraSignature = lastSignature,
            hasVisibleCandidateSnapshot = hasSnapshot,
            scene = scene,
            drawnResidentIds = listOf(100L),
            staticResidentIds = listOf(200L),
            culler = southCuller,
            outVisibleIds = visibleIds,
            onSignatureUpdated = { lastSignature = it },
            onSnapshotEstablished = { hasSnapshot = true },
            recomputeDrawnLoadMetrics = { recomputeCount++ },
        )
        assertFalse(secondRefresh)
        assertEquals(1, recomputeCount)
    }
}
