package app.linkpoint.viewer.world

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.AvatarPose
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.LlMesh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic pure-JVM microbenchmarks for [AvatarSkinningAtlas]:
 * - [AvatarSkinningAtlas.acquire], [AvatarSkinningAtlas.SkinSliceKey] deduplication, and
 *   [AvatarSkinningAtlas.release] across avatar and Animesh pools using stub buffer tokens
 * - [AvatarSkinningAtlas.markSliceDirty] and batched [AvatarSkinningAtlas.flushDirtySlabs] across
 *   multiple avatars with shared and unique rigged attachment slices
 */
class AvatarSkinningAtlasBenchmarkTest {

    private fun buildSyntheticSkin(variant: Int, jointCount: Int): LlMesh.MeshSkin {
        val baseJointNames = AvatarBodyMesh.SKIN.jointNames
        val names = ArrayList<String>(jointCount)
        val inverseBind = ArrayList<FloatArray>(jointCount)
        for (j in 0 until jointCount) {
            val _ = names.add(baseJointNames[j % baseJointNames.size])
            val tx = (variant + 1) * 0.01f + j * 0.002f
            val ty = (variant % 5) * 0.015f
            val tz = j * 0.001f
            val _ = inverseBind.add(
                floatArrayOf(
                    1f, 0f, 0f, 0f,
                    0f, 1f, 0f, 0f,
                    0f, 0f, 1f, 0f,
                    tx, ty, tz, 1f,
                ),
            )
        }
        val bindShape = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
        return LlMesh.MeshSkin(
            jointNames = names,
            bindShape = bindShape,
            inverseBind = inverseBind,
            altInverseBind = null,
            pelvisOffset = if ((variant and 1) == 0) null else 0.05f * (variant + 1),
        )
    }

    @Test
    fun benchmarkAcquireDedupFlushAndRelease() {
        val uniqueSkinCount = 8
        val boneCounts = intArrayOf(26, 20, 16, 24, 18, 12, 22, 14)
        val skins = Array(uniqueSkinCount) { idx ->
            buildSyntheticSkin(variant = idx, jointCount = boneCounts[idx])
        }
        val activeJointIndices = Array(uniqueSkinCount) { idx ->
            if ((idx and 1) == 0) null else IntArray(boneCounts[idx]) { j -> j }
        }
        val poses = Array(4) { idx ->
            AvatarRig.computePose(1.65f + idx * 0.1f)
        }

        // Pre-allocate deterministic flattened palettes per skin so flushDirtySlabs timing isolates
        // atlas dirty coalescing, shadow-palette copy, direct staging, and batched upload dispatch.
        val flatten: (LlMesh.MeshSkin, AvatarPose, IntArray?, FloatArray?) -> FloatArray =
            { skin, pose, activeJoints, scratch ->
                val count = activeJoints?.size ?: skin.jointNames.size
                val needed = count * SharedBoneStagingBuffer.FLOATS_PER_BONE
                val out = if (scratch != null && scratch.size >= needed) scratch else FloatArray(needed)
                val heightBias = pose.pelvisZ * 0.01f
                var base = 0
                for (b in 0 until count) {
                    out[base] = 1f
                    out[base + 1] = 0f
                    out[base + 2] = 0f
                    out[base + 3] = 0f
                    out[base + 4] = 0f
                    out[base + 5] = 1f
                    out[base + 6] = 0f
                    out[base + 7] = 0f
                    out[base + 8] = 0f
                    out[base + 9] = 0f
                    out[base + 10] = 1f
                    out[base + 11] = 0f
                    out[base + 12] = heightBias
                    out[base + 13] = b * 0.005f
                    out[base + 14] = 0f
                    out[base + 15] = 1f
                    base += SharedBoneStagingBuffer.FLOATS_PER_BONE
                }
                out
            }

        var nextBufferToken = 1
        var uploadedBytesAcc = 0L
        var destroyedBuffers = 0
        val lifecycleAtlas = AvatarSkinningAtlas<Int>(
            createBuffer = { _ -> nextBufferToken++ },
            destroyBuffer = { _ -> destroyedBuffers++ },
            uploadMatrices = { token, data, boneCount, offset ->
                uploadedBytesAcc += token.toLong() + data.limit().toLong() + boneCount.toLong() + offset.toLong()
            },
        )

        // Behavioral sanity check: deduplication shares slices for identical keys and cleans up on release.
        val testHandleA = lifecycleAtlas.acquire(
            avatarLocalId = 100L,
            skin = skins[0],
            activeJointIndices = activeJointIndices[0],
            boneCount = boneCounts[0],
        )
        val testHandleB = lifecycleAtlas.acquire(
            avatarLocalId = 100L,
            skin = skins[0],
            activeJointIndices = activeJointIndices[0],
            boneCount = boneCounts[0],
        )
        assertEquals(testHandleA.offset, testHandleB.offset)
        assertEquals(1, lifecycleAtlas.uniqueSliceCountForAvatar(100L))
        lifecycleAtlas.release(testHandleA)
        lifecycleAtlas.release(testHandleB)
        assertEquals(0, lifecycleAtlas.activePoolCount)
        assertEquals(0, lifecycleAtlas.activeSlabCount)

        // Pre-allocate handle scratch array for acquire/dedup/release passes.
        val attachmentsPerPass = 24
        val passHandles = arrayOfNulls<AvatarSkinningAtlas.SliceHandle<Int>>(attachmentsPerPass)
        val rebindNoOp: (Int, Int) -> Unit = { _, _ -> }

        fun runAcquireDedupAndReleaseBatch(passes: Int): Long {
            var acc = 0L
            for (p in 0 until passes) {
                for (i in 0 until attachmentsPerPass) {
                    val isAnimesh = i >= 18
                    val ownerKind = if (isAnimesh) {
                        AvatarSkinningAtlas.PoolOwnerKind.ANIMESH
                    } else {
                        AvatarSkinningAtlas.PoolOwnerKind.AVATAR
                    }
                    val ownerId = if (isAnimesh) 5_000L + (i % 2) else 1_000L + (i % 3)
                    // Intentionally repeat skin indices to exercise reference-counted slice deduplication.
                    val skinIdx = i % uniqueSkinCount
                    val handle = lifecycleAtlas.acquire(
                        ownerKind = ownerKind,
                        ownerLocalId = ownerId,
                        skin = skins[skinIdx],
                        activeJointIndices = activeJointIndices[skinIdx],
                        boneCount = boneCounts[skinIdx],
                    )
                    lifecycleAtlas.bind(handle, rebindNoOp)
                    passHandles[i] = handle
                    acc += handle.offset.toLong() + handle.boneCount.toLong()
                }
                acc += lifecycleAtlas.activeSlabCount.toLong()
                for (i in attachmentsPerPass - 1 downTo 0) {
                    val handle = passHandles[i]!!
                    lifecycleAtlas.release(handle)
                    passHandles[i] = null
                }
            }
            return acc + destroyedBuffers.toLong()
        }

        // Steady-state atlas for markSliceDirty + flushDirtySlabs across 6 avatars (4 handles each, 2 deduplicated).
        val flushAtlas = AvatarSkinningAtlas<Int>(
            createBuffer = { _ -> nextBufferToken++ },
            destroyBuffer = { _ -> destroyedBuffers++ },
            uploadMatrices = { token, data, boneCount, offset ->
                uploadedBytesAcc += token.toLong() + data.limit().toLong() + boneCount.toLong() + offset.toLong()
            },
        )
        val avatarCount = 6
        val handlesPerAvatar = 4
        val steadyHandles = ArrayList<AvatarSkinningAtlas.SliceHandle<Int>>(avatarCount * handlesPerAvatar)
        for (a in 0 until avatarCount) {
            val avatarId = 2_000L + a
            for (h in 0 until handlesPerAvatar) {
                // Handles 0 and 1 share the same skin (deduplicated); 2 and 3 are unique.
                val skinIdx = if (h <= 1) a % uniqueSkinCount else (a + h) % uniqueSkinCount
                val handle = flushAtlas.acquire(
                    avatarLocalId = avatarId,
                    skin = skins[skinIdx],
                    activeJointIndices = activeJointIndices[skinIdx],
                    boneCount = boneCounts[skinIdx],
                )
                val _ = steadyHandles.add(handle)
            }
        }
        assertEquals(avatarCount, flushAtlas.activeAvatarCount)

        var poseRevision = 1L
        fun runMarkDirtyAndFlushBatch(ticks: Int): Long {
            var uploads = 0L
            for (t in 0 until ticks) {
                val rev = poseRevision++
                val pose = poses[t and 3]
                for (i in steadyHandles.indices) {
                    flushAtlas.markSliceDirty(steadyHandles[i], pose, rev)
                }
                uploads += flushAtlas.flushDirtySlabs(flatten).toLong()
            }
            return uploads + uploadedBytesAcc
        }

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        try {
            // Warmup JIT
            repeat(30) {
                blackhole.consume(runAcquireDedupAndReleaseBatch(passes = 10))
                blackhole.consume(runMarkDirtyAndFlushBatch(ticks = 20))
            }

            val sampleCount = 40
            val acquirePassesPerSample = 20
            val flushTicksPerSample = 40
            val acquireSamplesNs = LongArray(sampleCount)
            val flushSamplesNs = LongArray(sampleCount)

            for (s in 0 until sampleCount) {
                val t0 = System.nanoTime()
                val acquireAcc = runAcquireDedupAndReleaseBatch(passes = acquirePassesPerSample)
                acquireSamplesNs[s] = System.nanoTime() - t0
                blackhole.consume(acquireAcc)

                val t1 = System.nanoTime()
                val flushAcc = runMarkDirtyAndFlushBatch(ticks = flushTicksPerSample)
                flushSamplesNs[s] = System.nanoTime() - t1
                blackhole.consume(flushAcc)
            }

            assertEquals(0, lifecycleAtlas.activePoolCount)
            val flushed = blackhole.flush()
            assertTrue("Expected blackhole consumption", blackhole.consumedCount >= sampleCount * 2L)
            assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

            BenchmarkReporter.recordAllocations(
                suite = "AvatarSkinningAtlasBenchmarkTest",
                metric = "mark_dirty_and_flush_6_avatars_24_slices_alloc_bytes",
                sampleCount = sampleCount,
                warmupPasses = 4,
                maxAllowedBytes = 1_024L,
            ) {
                blackhole.consume(runMarkDirtyAndFlushBatch(ticks = 1))
            }

            BenchmarkReporter.recordNanos(
                suite = "AvatarSkinningAtlasBenchmarkTest",
                metric = "acquire_dedup_and_release_24_attachments",
                samplesNanos = acquireSamplesNs,
                unit = "us/pass",
                scaleDivisor = 1_000.0 * acquirePassesPerSample,
            )
            BenchmarkReporter.recordNanos(
                suite = "AvatarSkinningAtlasBenchmarkTest",
                metric = "mark_dirty_and_flush_6_avatars_24_slices",
                samplesNanos = flushSamplesNs,
                unit = "us/pass",
                scaleDivisor = 1_000.0 * flushTicksPerSample,
            )
        } finally {
            lifecycleAtlas.clear()
            flushAtlas.clear()
        }
    }
}
