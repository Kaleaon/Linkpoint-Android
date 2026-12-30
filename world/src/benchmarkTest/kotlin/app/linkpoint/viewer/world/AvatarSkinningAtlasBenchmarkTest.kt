package app.linkpoint.viewer.world

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.LlMesh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic pure-JVM microbenchmarks for [AvatarSkinningAtlas]:
 * - Slice allocation, structural [AvatarSkinningAtlas.SkinSliceKey] deduplication, and release
 *   lifecycle (`acquire` + `release`) using stub buffer tokens.
 * - Steady-state per-pose dirty coalescing and single-call-per-slab batched staging uploads
 *   (`markSliceDirty` + `flushDirtySlabs`).
 */
class AvatarSkinningAtlasBenchmarkTest {

    private fun buildSyntheticSkin(
        seed: Int,
        jointCount: Int,
    ): LlMesh.MeshSkin {
        val jointNames = ArrayList<String>(jointCount)
        val inverseBind = ArrayList<FloatArray>(jointCount)
        val scaleX = 1.0f + (seed % 7) * 0.04f
        val scaleY = 0.88f + (seed % 5) * 0.03f
        val scaleZ = 1.05f + (seed % 3) * 0.05f
        for (j in 0 until jointCount) {
            val _ = jointNames.add("mBenchJoint$j")
            val m = FloatArray(16)
            m[0] = scaleX
            m[5] = scaleY
            m[10] = scaleZ
            m[15] = 1f
            m[12] = (seed + j) * 0.01f
            val _ = inverseBind.add(m)
        }
        val bindShape = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
        return LlMesh.MeshSkin(
            jointNames = jointNames,
            bindShape = bindShape,
            inverseBind = inverseBind,
            altInverseBind = null,
            pelvisOffset = null,
        )
    }

    @Test
    fun benchmarkAcquireDedupReleaseAndBatchedSlabFlush() {
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        val boneCount = 20
        val uniqueSkinCount = 12
        val totalAttachmentCount = 24
        val skins = Array(totalAttachmentCount) { idx ->
            // Second half structurally duplicates the first half with distinct MeshSkin instances
            // to exercise SkinSliceKey hashing and deep structural deduplication.
            buildSyntheticSkin(seed = idx % uniqueSkinCount, jointCount = boneCount)
        }

        // Benchmark 1: acquire (with deduplication) + release lifecycle
        var nextBufferToken = 0
        var destroyedBufferCount = 0
        var lifecycleUploadSink = 0L
        val lifecycleAtlas = AvatarSkinningAtlas<Int>(
            createBuffer = { ++nextBufferToken },
            destroyBuffer = { destroyedBufferCount++ },
            uploadMatrices = { bufferToken, data, count, offset ->
                lifecycleUploadSink += bufferToken.toLong() + data.limit().toLong() + count.toLong() + offset.toLong()
            },
        )
        val handleScratch = arrayOfNulls<AvatarSkinningAtlas.SliceHandle<Int>>(totalAttachmentCount)
        val lifecycleAvatarId = 1_001L
        val lifecycleIterationsPerSample = 20

        fun runLifecyclePass(): Long {
            var acc = 0L
            for (i in 0 until totalAttachmentCount) {
                val handle = lifecycleAtlas.acquire(
                    avatarLocalId = lifecycleAvatarId,
                    skin = skins[i],
                    activeJointIndices = null,
                    boneCount = boneCount,
                )
                handleScratch[i] = handle
                acc += handle.offset.toLong() + handle.boneCount.toLong() + handle.buffer.toLong()
            }
            acc += lifecycleAtlas.uniqueSliceCountForAvatar(lifecycleAvatarId).toLong()
            for (i in 0 until totalAttachmentCount) {
                val handle = handleScratch[i]!!
                lifecycleAtlas.release(handle)
                handleScratch[i] = null
            }
            return acc
        }

        // Verify deduplication and clean teardown before timing.
        val verifyCheck = runLifecyclePass()
        assertTrue("Expected positive lifecycle checksum", verifyCheck > 0L)
        assertEquals(0, lifecycleAtlas.activeSlabCount)
        assertTrue("Expected slab buffer destruction after releasing all handles", destroyedBufferCount > 0)

        val warmupIterations = 30
        val sampleCount = 40

        repeat(warmupIterations) {
            var acc = 0L
            for (iter in 0 until lifecycleIterationsPerSample) {
                acc += runLifecyclePass()
            }
            blackhole.consume(acc)
        }

        val lifecycleSamplesNs = LongArray(sampleCount)
        for (s in 0 until sampleCount) {
            val startNs = System.nanoTime()
            var acc = 0L
            for (iter in 0 until lifecycleIterationsPerSample) {
                acc += runLifecyclePass()
            }
            lifecycleSamplesNs[s] = System.nanoTime() - startNs
            blackhole.consume(acc)
        }
        assertEquals(0, lifecycleAtlas.activeSlabCount)
        lifecycleAtlas.clear()

        // Benchmark 2: markSliceDirty + flushDirtySlabs across 4 avatars (24 unique slices, 48 handles)
        val avatarCount = 4
        val uniqueSlicesPerAvatar = 6
        val handlesPerAvatar = 12
        var flushUploadSink = 0L
        var flushBufferToken = 0
        val flushAtlas = AvatarSkinningAtlas<Int>(
            createBuffer = { ++flushBufferToken },
            destroyBuffer = { },
            uploadMatrices = { bufferToken, data, count, offset ->
                flushUploadSink += bufferToken.toLong() + data.limit().toLong() + count.toLong() + offset.toLong()
            },
        )

        val pose = AvatarRig.computePose(1.85f)
        val allHandles = ArrayList<AvatarSkinningAtlas.SliceHandle<Int>>(avatarCount * handlesPerAvatar)
        for (a in 0 until avatarCount) {
            val avatarId = 2_000L + a.toLong()
            for (h in 0 until handlesPerAvatar) {
                val skinIdx = (a * 3 + (h % uniqueSlicesPerAvatar)) % uniqueSkinCount
                val handle = flushAtlas.acquire(
                    avatarLocalId = avatarId,
                    skin = skins[skinIdx],
                    activeJointIndices = null,
                    boneCount = boneCount,
                )
                val _ = allHandles.add(handle)
            }
        }
        assertEquals(avatarCount, flushAtlas.activeSlabCount)

        // Zero-allocation deterministic flattener reusing the atlas scratch array.
        val flatten: (LlMesh.MeshSkin, app.linkpoint.core.scene.AvatarPose, IntArray?, FloatArray?) -> FloatArray =
            { skin, _, _, scratch ->
                val floatsNeeded = skin.jointNames.size * SharedBoneStagingBuffer.FLOATS_PER_BONE
                val out = if (scratch != null && scratch.size >= floatsNeeded) scratch else FloatArray(floatsNeeded)
                val invBind = skin.inverseBind
                var dst = 0
                for (j in invBind.indices) {
                    System.arraycopy(invBind[j], 0, out, dst, SharedBoneStagingBuffer.FLOATS_PER_BONE)
                    dst += SharedBoneStagingBuffer.FLOATS_PER_BONE
                }
                out
            }

        var poseRevision = 1L
        val framesPerSample = 50

        fun runFlushBatch(): Long {
            var uploads = 0L
            for (f in 0 until framesPerSample) {
                val rev = poseRevision++
                for (i in allHandles.indices) {
                    flushAtlas.markSliceDirty(allHandles[i], pose, rev)
                }
                uploads += flushAtlas.flushDirtySlabs(flatten = flatten).toLong()
            }
            return uploads
        }

        // Warmup flush path so stagingDirectBuffer and flattenScratch are allocated outside timing.
        repeat(warmupIterations) {
            val uploads = runFlushBatch()
            assertEquals(avatarCount.toLong() * framesPerSample.toLong(), uploads)
            blackhole.consume(uploads)
        }

        val flushSamplesNs = LongArray(sampleCount)
        for (s in 0 until sampleCount) {
            val startNs = System.nanoTime()
            val uploads = runFlushBatch()
            flushSamplesNs[s] = System.nanoTime() - startNs
            assertEquals(avatarCount.toLong() * framesPerSample.toLong(), uploads)
            blackhole.consume(uploads)
        }

        for (i in allHandles.indices) {
            flushAtlas.release(allHandles[i])
        }
        assertEquals(0, flushAtlas.activeSlabCount)
        flushAtlas.clear()

        blackhole.consume(lifecycleUploadSink)
        blackhole.consume(flushUploadSink)
        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount > 0L)
        assertNotEquals("Blackhole state should advance", initialBlackholeState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "AvatarSkinningAtlasBenchmarkTest",
            metric = "acquire_dedup_and_release_24_attachments",
            samplesNanos = lifecycleSamplesNs,
            unit = "us/pass",
            scaleDivisor = 1_000.0 * lifecycleIterationsPerSample,
        )
        BenchmarkReporter.recordNanos(
            suite = "AvatarSkinningAtlasBenchmarkTest",
            metric = "mark_dirty_and_flush_slabs_4_avatars_24_slices",
            samplesNanos = flushSamplesNs,
            unit = "us/pass",
            scaleDivisor = 1_000.0 * framesPerSample,
        )
    }
}
