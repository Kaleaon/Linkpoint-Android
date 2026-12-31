package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainPatch
import app.linkpoint.core.terrain.TerrainRebuildThrottle
import app.linkpoint.viewer.world.TerrainChunkGrid
import app.linkpoint.viewer.world.TerrainLodPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SharedTerrainChunkSchedulerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()
    private data class FakeChunk(
        val id: Int,
        val chunkIdx: Int,
        val vertexCount: Int,
        val indexCount: Int,
    )

    private class RecordingSink : SharedTerrainChunkSink<FakeChunk> {
        private var nextId = 1
        val events = mutableListOf<String>()
        val uploadedFaces = mutableListOf<MeshFace>()
        val destroyedChunkIds = mutableListOf<Int>()
        var allowInPlaceUpdate = true
        var failUploadForChunk: (Int) -> Boolean = { false }
        var resetCount = 0

        override fun chunkVertexCount(chunk: FakeChunk): Int = chunk.vertexCount

        override fun chunkIndexCount(chunk: FakeChunk): Int = chunk.indexCount

        override fun updateChunkVertices(
            chunkIdx: Int,
            chunk: FakeChunk,
            face: MeshFace,
        ): Boolean {
            events += "update:$chunkIdx:${chunk.id}"
            return allowInPlaceUpdate
        }

        override fun uploadChunk(
            chunkIdx: Int,
            face: MeshFace,
        ): FakeChunk? {
            events += "upload:$chunkIdx"
            uploadedFaces += face
            if (failUploadForChunk(chunkIdx)) {
                return null
            }
            return FakeChunk(
                id = nextId++,
                chunkIdx = chunkIdx,
                vertexCount = face.vertexCount,
                indexCount = face.indices.size,
            )
        }

        override fun destroyChunk(
            chunkIdx: Int,
            chunk: FakeChunk,
        ) {
            events += "destroy:$chunkIdx:${chunk.id}"
            destroyedChunkIds += chunk.id
        }

        override fun uploadComposition(
            heights: FloatArray,
            size: Int,
            info: TerrainInfo?,
            gridX: Int,
            gridY: Int,
            dirtyPatches: BooleanArray?,
            fullUpload: Boolean,
        ): Boolean = true

        override fun onReset() {
            resetCount++
        }
    }

    private fun testInfo(): TerrainInfo = TerrainInfo(
        detailTextureIds = List(4) { FaceAppearance.NULL_ID },
        startHeights = floatArrayOf(10f, 12f, 11f, 13f),
        heightRanges = floatArrayOf(36f, 40f, 38f, 42f),
    )

    private fun heightmapWithPatches(vararg patches: Pair<Int, Int>): Heightmap {
        val h = Heightmap()
        for ((px, py) in patches) {
            h.put(TerrainPatch(px, py, FloatArray(256) { 20f }))
        }
        return h
    }

    @Test
    fun destroyBeforeUploadTrueDestroysPreviousBeforeUploadingAndClearsSlotOnFailure() {
        val h = heightmapWithPatches(0 to 0)
        val info = testInfo()
        val sink = RecordingSink()
        val scheduler = SharedTerrainChunkScheduler(
            sink = sink,
            throttle = TerrainRebuildThrottle(cooldownNanos = 1_000_000_000L),
            destroyBeforeUpload = true,
            continueOnUploadFailure = false,
            reuseScratchForUpload = false,
        )

        val builtInitial = scheduler.update(
            h = h,
            info = info,
            gridX = 1000,
            gridY = 1000,
            nowNanos = 0L,
            step = TerrainLodPolicy.STEP_FULL,
            maxChunksPerFrame = TerrainChunkGrid.CHUNK_COUNT,
        )
        assertTrue(builtInitial > 0)
        val firstChunk = scheduler.chunkAt(0)
        assertNotNull(firstChunk)

        // Trigger a stride change so rebuildChunk must replace chunk 0 (different vertex count).
        sink.events.clear()
        val rebuiltOnStrideChange = scheduler.update(
            h = h,
            info = info,
            gridX = 1000,
            gridY = 1000,
            nowNanos = TerrainLodPolicy.MIN_STRIDE_REBUILD_INTERVAL_NANOS + 100L,
            step = TerrainLodPolicy.STEP_MEDIUM,
            maxChunksPerFrame = 1,
        )
        assertEquals(1, rebuiltOnStrideChange)
        assertEquals(
            "destroyBeforeUpload=true must destroy old chunk before uploading replacement",
            listOf("destroy:0:${firstChunk!!.id}", "upload:0"),
            sink.events,
        )

        // When upload fails on a subsequent replacement, slot 0 is already cleared.
        val secondChunk = scheduler.chunkAt(0)!!
        sink.events.clear()
        sink.failUploadForChunk = { it == 0 }
        val rebuiltOnFailure = scheduler.update(
            h = h,
            info = info,
            gridX = 1000,
            gridY = 1000,
            nowNanos = TerrainLodPolicy.MIN_STRIDE_REBUILD_INTERVAL_NANOS * 2 + 200L,
            step = TerrainLodPolicy.STEP_COARSE,
            maxChunksPerFrame = 1,
        )
        assertEquals(0, rebuiltOnFailure)
        assertEquals(listOf("destroy:0:${secondChunk.id}", "upload:0"), sink.events)
        assertNull("Slot must be cleared when destroyBeforeUpload=true and upload fails", scheduler.chunkAt(0))
        assertTrue("Failed chunk remains pending for retry", scheduler.pendingChunkCount > 0)
    }

    @Test
    fun destroyBeforeUploadFalseUploadsBeforeDestroyingAndPreservesPreviousOnFailure() {
        val h = heightmapWithPatches(0 to 0)
        val info = testInfo()
        val sink = RecordingSink()
        val scheduler = SharedTerrainChunkScheduler(
            sink = sink,
            throttle = TerrainRebuildThrottle(cooldownNanos = 1_000_000_000L),
            destroyBeforeUpload = false,
            continueOnUploadFailure = true,
            reuseScratchForUpload = true,
        )

        val builtInitial = scheduler.update(
            h = h,
            info = info,
            gridX = 1000,
            gridY = 1000,
            nowNanos = 0L,
            step = TerrainLodPolicy.STEP_FULL,
            maxChunksPerFrame = TerrainChunkGrid.CHUNK_COUNT,
        )
        assertTrue(builtInitial > 0)
        val firstChunk = scheduler.chunkAt(0)!!

        // Trigger a stride change with upload succeeding: upload must happen before destroy.
        sink.events.clear()
        val rebuiltOnStrideChange = scheduler.update(
            h = h,
            info = info,
            gridX = 1000,
            gridY = 1000,
            nowNanos = TerrainLodPolicy.MIN_STRIDE_REBUILD_INTERVAL_NANOS + 100L,
            step = TerrainLodPolicy.STEP_MEDIUM,
            maxChunksPerFrame = 1,
        )
        assertEquals(1, rebuiltOnStrideChange)
        assertEquals(
            "destroyBeforeUpload=false must upload replacement before destroying old chunk",
            listOf("upload:0", "destroy:0:${firstChunk.id}"),
            sink.events,
        )

        // When upload fails, previous chunk must stay live and not be destroyed.
        val secondChunk = scheduler.chunkAt(0)!!
        sink.events.clear()
        sink.failUploadForChunk = { it == 0 }
        val rebuiltOnFailure = scheduler.update(
            h = h,
            info = info,
            gridX = 1000,
            gridY = 1000,
            nowNanos = TerrainLodPolicy.MIN_STRIDE_REBUILD_INTERVAL_NANOS * 2 + 200L,
            step = TerrainLodPolicy.STEP_COARSE,
            maxChunksPerFrame = 1,
        )
        assertEquals(0, rebuiltOnFailure)
        assertEquals(listOf("upload:0"), sink.events)
        assertSame("Previous chunk must remain live on upload failure", secondChunk, scheduler.chunkAt(0))
        assertTrue("Failed chunk remains pending for retry", scheduler.pendingChunkCount > 0)
    }

    @Test
    fun continueOnUploadFailureControlsSameFrameDrainContinuation() {
        val h = heightmapWithPatches(0 to 0, 2 to 0, 4 to 0)
        val info = testInfo()

        // continueOnUploadFailure = false (Filament): stops immediately on first failure.
        val stopSink = RecordingSink().apply {
            failUploadForChunk = { it == 0 }
        }
        val stopScheduler = SharedTerrainChunkScheduler(
            sink = stopSink,
            throttle = TerrainRebuildThrottle(cooldownNanos = 1_000_000_000L),
            destroyBeforeUpload = true,
            continueOnUploadFailure = false,
            reuseScratchForUpload = false,
        )
        val stopRebuilt = stopScheduler.update(
            h = h,
            info = info,
            gridX = 1000,
            gridY = 1000,
            nowNanos = 0L,
            maxChunksPerFrame = TerrainChunkGrid.CHUNK_COUNT,
        )
        assertEquals(0, stopRebuilt)
        assertEquals(listOf("upload:0"), stopSink.events)

        // continueOnUploadFailure = true (GLES): skips chunk 0 for the rest of the frame and drains other dirty chunks.
        val continueSink = RecordingSink().apply {
            failUploadForChunk = { it == 0 }
        }
        val continueScheduler = SharedTerrainChunkScheduler(
            sink = continueSink,
            throttle = TerrainRebuildThrottle(cooldownNanos = 1_000_000_000L),
            destroyBeforeUpload = false,
            continueOnUploadFailure = true,
            reuseScratchForUpload = true,
        )
        val continueRebuilt = continueScheduler.update(
            h = h,
            info = info,
            gridX = 1000,
            gridY = 1000,
            nowNanos = 0L,
            maxChunksPerFrame = TerrainChunkGrid.CHUNK_COUNT,
        )
        assertTrue("Other dirty chunks must drain when continueOnUploadFailure=true", continueRebuilt >= 2)
        assertEquals(
            "Failed chunk 0 must be attempted only once in the same frame",
            1,
            continueSink.events.count { it == "upload:0" },
        )
        assertEquals(1, continueScheduler.pendingChunkCount)
    }

    @Test
    fun reuseScratchForUploadControlsMeshFacePoolingOnFullUploads() {
        val h = heightmapWithPatches(0 to 0, 2 to 0)
        val info = testInfo()

        val pooledSink = RecordingSink()
        val pooledScheduler = SharedTerrainChunkScheduler(
            sink = pooledSink,
            throttle = TerrainRebuildThrottle(cooldownNanos = 1_000_000_000L),
            destroyBeforeUpload = false,
            continueOnUploadFailure = true,
            reuseScratchForUpload = true,
        )
        val pooledRebuilt = pooledScheduler.update(
            h = h,
            info = info,
            gridX = 1000,
            gridY = 1000,
            nowNanos = 0L,
            maxChunksPerFrame = 2,
        )
        assertEquals(2, pooledRebuilt)
        assertEquals(2, pooledSink.uploadedFaces.size)
        assertSame(
            "reuseScratchForUpload=true must reuse the pooled MeshFace for matching chunk shapes",
            pooledSink.uploadedFaces[0],
            pooledSink.uploadedFaces[1],
        )

        val freshSink = RecordingSink()
        val freshScheduler = SharedTerrainChunkScheduler(
            sink = freshSink,
            throttle = TerrainRebuildThrottle(cooldownNanos = 1_000_000_000L),
            destroyBeforeUpload = true,
            continueOnUploadFailure = false,
            reuseScratchForUpload = false,
        )
        val freshRebuilt = freshScheduler.update(
            h = h,
            info = info,
            gridX = 1000,
            gridY = 1000,
            nowNanos = 0L,
            maxChunksPerFrame = 2,
        )
        assertEquals(2, freshRebuilt)
        assertEquals(2, freshSink.uploadedFaces.size)
        assertNotSame(
            "reuseScratchForUpload=false must allocate a fresh MeshFace per upload",
            freshSink.uploadedFaces[0],
            freshSink.uploadedFaces[1],
        )
    }

    @Test
    fun resetWithoutDestroyClearsSlotsWithoutCallingDestroyChunk() {
        val h = heightmapWithPatches(0 to 0, 2 to 0)
        val info = testInfo()
        val sink = RecordingSink()
        val scheduler = SharedTerrainChunkScheduler(
            sink = sink,
            throttle = TerrainRebuildThrottle(cooldownNanos = 1_000_000_000L),
            destroyBeforeUpload = false,
            continueOnUploadFailure = true,
            reuseScratchForUpload = true,
        )
        val rebuilt = scheduler.update(
            h = h,
            info = info,
            gridX = 1000,
            gridY = 1000,
            nowNanos = 0L,
            maxChunksPerFrame = TerrainChunkGrid.CHUNK_COUNT,
        )
        assertTrue(rebuilt > 0)
        assertTrue(scheduler.isReady)

        scheduler.reset(destroyChunks = false)
        assertFalse(scheduler.isReady)
        assertEquals(0, scheduler.activeChunkCount)
        assertEquals(0, scheduler.pendingChunkCount)
        assertTrue("reset(destroyChunks = false) must not call destroyChunk", sink.destroyedChunkIds.isEmpty())
        assertEquals(1, sink.resetCount)
    }

    @Test
    fun resolveMaxChunksPerFrameMatchesDeviceBudgetAndBatteryPolicy() {
        assertEquals(
            SharedTerrainChunkScheduler.DEFAULT_MAX_CHUNKS_PER_FRAME,
            SharedTerrainChunkScheduler.resolveMaxChunksPerFrame(
                deviceTier = DeviceTier.STANDARD,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                batterySaverEnabled = false,
            ),
        )
        assertEquals(
            SharedTerrainChunkScheduler.BALANCED_MAX_CHUNKS_PER_FRAME,
            SharedTerrainChunkScheduler.resolveMaxChunksPerFrame(
                deviceTier = DeviceTier.STANDARD,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                batterySaverEnabled = false,
            ),
        )
        assertEquals(
            SharedTerrainChunkScheduler.CONSTRAINED_MAX_CHUNKS_PER_FRAME,
            SharedTerrainChunkScheduler.resolveMaxChunksPerFrame(
                deviceTier = DeviceTier.STANDARD,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                batterySaverEnabled = false,
            ),
        )
        assertEquals(
            SharedTerrainChunkScheduler.CONSTRAINED_MAX_CHUNKS_PER_FRAME,
            SharedTerrainChunkScheduler.resolveMaxChunksPerFrame(
                deviceTier = DeviceTier.CONSTRAINED,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                batterySaverEnabled = false,
            ),
        )
        assertEquals(
            SharedTerrainChunkScheduler.CONSTRAINED_MAX_CHUNKS_PER_FRAME,
            SharedTerrainChunkScheduler.resolveMaxChunksPerFrame(
                deviceTier = DeviceTier.STANDARD,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                batterySaverEnabled = true,
            ),
        )
    }
}
