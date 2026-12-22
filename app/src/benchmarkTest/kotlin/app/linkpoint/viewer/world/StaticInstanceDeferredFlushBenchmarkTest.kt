package app.linkpoint.viewer.world

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Opt-in wall-clock microbenchmark comparing eager per-member static-instance uploads/bounds
 * (O(K * N)) against deferred single-flush batching via [StaticInstanceDirtyBatchCoordinator]
 * (O(K + N)) across single-batch and multi-batch 64-member workloads.
 * Run explicitly via `./gradlew :app:benchmarkTest --tests "*StaticInstanceDeferredFlushBenchmarkTest"`.
 */
class StaticInstanceDeferredFlushBenchmarkTest {

    private class BenchmarkBatch(
        override val memberCount: Int,
        override val localHalfExtents: Vec3 = Vec3(0.5f, 0.5f, 0.5f),
    ) : StaticInstanceDirtyBatch {
        override val transforms: FloatArray = FloatArray(memberCount * 16)
        override val memberBoundRadii: FloatArray = FloatArray(memberCount)
        override var transformsDirty: Boolean = false
        override var boundsDirty: Boolean = false
        val uploadedGpuCopy: FloatArray = FloatArray(memberCount * 16)
        val uploadedBounds: FloatArray = FloatArray(6)

        init {
            val tmp = FloatArray(16)
            for (idx in 0 until memberCount) {
                val _ = Geometry.transform(
                    idx.toFloat() * 1.5f,
                    0f,
                    0f,
                    0f,
                    0f,
                    0f,
                    1f,
                    1f,
                    1f,
                    1f,
                    out = tmp,
                )
                System.arraycopy(tmp, 0, transforms, idx * 16, 16)
                memberBoundRadii[idx] = StaticInstancingPolicy.computeBoundRadius(1f, 1f, 1f, localHalfExtents)
            }
        }
    }

    private fun runEagerFrame(
        batch: BenchmarkBatch,
        frameOffset: Float,
        blackhole: BenchmarkBlackhole,
    ): Pair<Int, Int> {
        val scratchTx = FloatArray(16)
        val scratchBounds = FloatArray(6)
        var uploadCount = 0
        var boundsScanCount = 0
        for (idx in 0 until batch.memberCount) {
            val _ = Geometry.transform(
                idx.toFloat() * 1.5f + frameOffset,
                frameOffset * 0.25f,
                -frameOffset * 0.5f,
                0f,
                0f,
                0f,
                1f,
                1f,
                1f,
                1f,
                out = scratchTx,
            )
            val base = idx * 16
            System.arraycopy(scratchTx, 0, batch.transforms, base, 16)
            batch.memberBoundRadii[idx] = StaticInstancingPolicy.computeBoundRadius(1f, 1f, 1f, batch.localHalfExtents)
            // Eager per-member full-batch upload + union-bounds scan (O(K * N)).
            System.arraycopy(batch.transforms, 0, batch.uploadedGpuCopy, 0, batch.transforms.size)
            uploadCount++
            val bounds = StaticInstancingPolicy.computeUnionBounds(
                batch.transforms,
                batch.memberBoundRadii,
                batch.memberCount,
                scratchBounds,
            )
            System.arraycopy(bounds, 0, batch.uploadedBounds, 0, 6)
            boundsScanCount++
        }
        blackhole.consume(batch.uploadedGpuCopy[batch.uploadedGpuCopy.lastIndex - 3])
        blackhole.consume(batch.uploadedBounds[0])
        return uploadCount to boundsScanCount
    }

    private fun runDeferredFrame(
        coordinator: StaticInstanceDirtyBatchCoordinator<BenchmarkBatch>,
        batch: BenchmarkBatch,
        frameOffset: Float,
        blackhole: BenchmarkBlackhole,
    ): Pair<Int, Int> {
        var uploadCount = 0
        var boundsScanCount = 0
        for (idx in 0 until batch.memberCount) {
            val _ = coordinator.stageMemberTransform(
                batch = batch,
                memberIndex = idx,
                posX = idx.toFloat() * 1.5f + frameOffset,
                posY = frameOffset * 0.25f,
                posZ = -frameOffset * 0.5f,
                rotX = 0f,
                rotY = 0f,
                rotZ = 0f,
                rotW = 1f,
                scaleX = 1f,
                scaleY = 1f,
                scaleZ = 1f,
            )
        }
        val _ = coordinator.flushDirtyBatches(
            onUploadTransforms = { b ->
                System.arraycopy(b.transforms, 0, b.uploadedGpuCopy, 0, b.transforms.size)
                blackhole.consume(b.uploadedGpuCopy[b.uploadedGpuCopy.lastIndex - 3])
                uploadCount++
            },
            onUpdateBounds = { b, bounds ->
                System.arraycopy(bounds, 0, b.uploadedBounds, 0, 6)
                blackhole.consume(b.uploadedBounds[0])
                boundsScanCount++
            },
        )
        return uploadCount to boundsScanCount
    }

    private fun runDeferredMultiBatchFrame(
        coordinator: StaticInstanceDirtyBatchCoordinator<BenchmarkBatch>,
        batches: List<BenchmarkBatch>,
        frameOffset: Float,
        blackhole: BenchmarkBlackhole,
    ): Int {
        for (batchIdx in batches.indices) {
            val batch = batches[batchIdx]
            val batchOffset = frameOffset + batchIdx * 10f
            for (idx in 0 until batch.memberCount) {
                val _ = coordinator.stageMemberTransform(
                    batch = batch,
                    memberIndex = idx,
                    posX = idx.toFloat() * 1.5f + batchOffset,
                    posY = batchOffset * 0.25f,
                    posZ = -batchOffset * 0.5f,
                    rotX = 0f,
                    rotY = 0f,
                    rotZ = 0f,
                    rotW = 1f,
                    scaleX = 1f,
                    scaleY = 1f,
                    scaleZ = 1f,
                )
            }
        }
        return coordinator.flushDirtyBatches(
            onUploadTransforms = { b ->
                System.arraycopy(b.transforms, 0, b.uploadedGpuCopy, 0, b.transforms.size)
                blackhole.consume(b.uploadedGpuCopy[b.uploadedGpuCopy.lastIndex - 3])
            },
            onUpdateBounds = { b, bounds ->
                System.arraycopy(bounds, 0, b.uploadedBounds, 0, 6)
                blackhole.consume(b.uploadedBounds[0])
            },
        )
    }

    @Test
    fun deferredSingleFlushBeatsEagerPerMemberUploadOn64MemberBatch() {
        val memberCount = StaticInstancingPolicy.MAX_INSTANCES_PER_BATCH
        val multiBatchCount = 4
        val eagerBatch = BenchmarkBatch(memberCount)
        val deferredBatch = BenchmarkBatch(memberCount)
        val multiBatches = List(multiBatchCount) { BenchmarkBatch(memberCount) }
        val coordinator = StaticInstanceDirtyBatchCoordinator<BenchmarkBatch>()
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        // Verify exact flush counts and identical final bounds on a single frame.
        val (eagerUploads, eagerScans) = runEagerFrame(eagerBatch, frameOffset = 1f, blackhole = blackhole)
        val (deferredUploads, deferredScans) = runDeferredFrame(coordinator, deferredBatch, frameOffset = 1f, blackhole = blackhole)
        val multiFlushed = runDeferredMultiBatchFrame(coordinator, multiBatches, frameOffset = 1f, blackhole = blackhole)
        assertEquals(64, eagerUploads)
        assertEquals(64, eagerScans)
        assertEquals(1, deferredUploads)
        assertEquals(1, deferredScans)
        assertEquals(multiBatchCount, multiFlushed)
        assertEquals(0, coordinator.dirtyBatchCount)
        for (i in 0 until 6) {
            assertEquals(eagerBatch.uploadedBounds[i], deferredBatch.uploadedBounds[i], 1e-4f)
        }

        // Warmup JIT across single-batch and multi-batch paths.
        val framesPerRun = 200
        for (f in 0 until framesPerRun) {
            val _ = runEagerFrame(eagerBatch, frameOffset = (f + 2).toFloat(), blackhole = blackhole)
            val _ = runDeferredFrame(coordinator, deferredBatch, frameOffset = (f + 2).toFloat(), blackhole = blackhole)
            val _ = runDeferredMultiBatchFrame(coordinator, multiBatches, frameOffset = (f + 2).toFloat(), blackhole = blackhole)
        }

        val runs = 25
        val eagerTimingsNs = LongArray(runs)
        val deferredTimingsNs = LongArray(runs)
        val multiBatchTimingsNs = LongArray(runs)
        for (run in 0 until runs) {
            val baseOffset = (run + 1) * 1000f
            val eagerStart = System.nanoTime()
            for (f in 0 until framesPerRun) {
                val _ = runEagerFrame(eagerBatch, frameOffset = baseOffset + f, blackhole = blackhole)
            }
            eagerTimingsNs[run] = System.nanoTime() - eagerStart

            val deferredStart = System.nanoTime()
            for (f in 0 until framesPerRun) {
                val _ = runDeferredFrame(coordinator, deferredBatch, frameOffset = baseOffset + f, blackhole = blackhole)
            }
            deferredTimingsNs[run] = System.nanoTime() - deferredStart

            val multiStart = System.nanoTime()
            for (f in 0 until framesPerRun) {
                val flushed = runDeferredMultiBatchFrame(coordinator, multiBatches, frameOffset = baseOffset + f, blackhole = blackhole)
                blackhole.consume(flushed)
            }
            multiBatchTimingsNs[run] = System.nanoTime() - multiStart
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected blackhole to consume flushed outputs", blackhole.consumedCount > 0L)
        assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)

        eagerTimingsNs.sort()
        deferredTimingsNs.sort()
        multiBatchTimingsNs.sort()
        val eagerMedianUs = eagerTimingsNs[runs / 2] / (framesPerRun * 1_000.0)
        val deferredMedianUs = deferredTimingsNs[runs / 2] / (framesPerRun * 1_000.0)
        val multiBatchMedianUs = multiBatchTimingsNs[runs / 2] / (framesPerRun * 1_000.0)
        BenchmarkReporter.recordNanos(
            suite = "StaticInstanceDeferredFlushBenchmarkTest",
            metric = "deferred_flush_64_members",
            samplesNanos = deferredTimingsNs,
            unit = "us/frame",
            scaleDivisor = framesPerRun * 1_000.0,
        )
        BenchmarkReporter.recordNanos(
            suite = "StaticInstanceDeferredFlushBenchmarkTest",
            metric = "eager_flush_64_members",
            samplesNanos = eagerTimingsNs,
            unit = "us/frame",
            scaleDivisor = framesPerRun * 1_000.0,
        )
        BenchmarkReporter.recordNanos(
            suite = "StaticInstanceDeferredFlushBenchmarkTest",
            metric = "deferred_flush_4x64_multi_batch",
            samplesNanos = multiBatchTimingsNs,
            unit = "us/frame",
            scaleDivisor = framesPerRun * 1_000.0,
        )
        assertTrue(
            "Expected deferred single-flush (${"%.2f".format(deferredMedianUs)} us/frame) to be faster than eager per-member flush (${"%.2f".format(eagerMedianUs)} us/frame)",
            deferredMedianUs < eagerMedianUs,
        )
        assertTrue(
            "Expected deferred 64-member flush median < 25.0 us/frame, was ${"%.2f".format(deferredMedianUs)} us/frame",
            deferredMedianUs < 25.0,
        )
        assertTrue(
            "Expected deferred 4x64 multi-batch flush median < 100.0 us/frame, was ${"%.2f".format(multiBatchMedianUs)} us/frame",
            multiBatchMedianUs < 100.0,
        )
    }
}
