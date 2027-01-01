package app.linkpoint.core

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.AvatarMotionPose
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.ClassicVertexMorphWeights
import app.linkpoint.core.scene.MeshSkinner
import app.linkpoint.core.scene.VisualParams
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Pure-JVM benchmark for [AvatarBodyMesh.skinFor] across deterministic posed avatar frames
 * (both neutral and non-neutral [ClassicVertexMorphWeights]) and [VisualParams.decode].
 */
class AvatarBodyMeshSkinningBenchmarkTest {

    private fun buildNonNeutralVisualParams(): ByteArray {
        val morphParamIds = intArrayOf(
            VisualParams.PARAM_ID_EYELASH_LENGTH,
            VisualParams.PARAM_ID_EYE_POP,
            VisualParams.PARAM_ID_EAR_ANGLE,
            VisualParams.PARAM_ID_ATTACHED_EARLOBES,
            VisualParams.PARAM_ID_CHIN_CLEFT,
            VisualParams.PARAM_ID_JOWLS,
            VisualParams.PARAM_ID_UPPER_CHIN_CLEFT,
        )
        var params = VisualParams.defaultParams()
        for (i in morphParamIds.indices) {
            val spec = VisualParams.EDITABLE_SLIDERS.first { it.id == morphParamIds[i] }
            val value = if (i % 2 == 0) 0.9f else 0.15f
            params = VisualParams.writeSlider(params, spec, value)
        }
        return params
    }

    @Test
    fun benchmarkAvatarBodyMeshSkinningAcrossPosedFrames() {
        val motions = AvatarMotionPose.entries
        val frameCount = 10
        val poses = List(frameCount) { idx ->
            val motion = motions[idx % motions.size]
            val phase = (idx * 0.17f) % 1.0f
            AvatarRig.computePose(1.8f, idx * 0.3f, motion, phase)
        }

        val scratch = MeshSkinner.CpuSkinScratch()
        val nonNeutralParams = buildNonNeutralVisualParams()
        val decodedShape = VisualParams.decode(nonNeutralParams)
        val vertexMorphs = decodedShape.vertexMorphs
        assertFalse("Expected non-neutral classic vertex morph weights", vertexMorphs.isNeutral)

        // Verify bind faces and skinned output sanity before timing.
        val expectedFaceCount = AvatarBodyMesh.FACES.size
        val sanityNeutralFaces = AvatarBodyMesh.skinFor(poses.first(), scratch)
        val sanityMorphedFaces = AvatarBodyMesh.skinFor(poses.first(), scratch, vertexMorphs)
        assertEquals(expectedFaceCount, sanityNeutralFaces.size)
        assertEquals(expectedFaceCount, sanityMorphedFaces.size)
        assertTrue(sanityNeutralFaces.all { it.vertexCount > 20 })
        assertTrue(sanityMorphedFaces.all { it.vertexCount > 20 })

        var maxHeadDelta = 0f
        val neutralHeadPos = sanityNeutralFaces[AvatarBodyMesh.FACE_HEAD_LOWER].positions
        val morphedHeadPos = sanityMorphedFaces[AvatarBodyMesh.FACE_HEAD_LOWER].positions
        for (i in neutralHeadPos.indices) {
            val delta = abs(morphedHeadPos[i] - neutralHeadPos[i])
            if (delta > maxHeadDelta) maxHeadDelta = delta
        }
        assertTrue("Expected morphed skinning to deform head vertices (maxDelta=$maxHeadDelta)", maxHeadDelta > 1e-4f)

        val blackhole = BenchmarkBlackhole()
        val samples = 60
        // Amortize timer, GC, and OS scheduler jitter by running multiple 10-frame batches per
        // timed sample in dedicated warmup+measure phases, then scaling back to ms per 10 frames.
        val neutralBatchesPerSample = 40
        val morphedBatchesPerSample = 25
        val decodeOpsPerBatch = 100
        val decodeBatchesPerSample = 4

        val neutralBatchSamplesNs = LongArray(samples)
        val morphedBatchSamplesNs = LongArray(samples)
        val decodeSamplesNs = LongArray(samples)
        var checksum = 0f
        val initialBlackholeState = blackhole.flush()

        // Phase 1: Neutral skinning warmup + measurement
        repeat(350) {
            for (pose in poses) {
                val skinned = AvatarBodyMesh.skinFor(pose, scratch)
                assertEquals(expectedFaceCount, skinned.size)
                blackhole.consume(skinned[0].positions[0])
            }
        }
        for (s in 0 until samples) {
            val tNeutral0 = System.nanoTime()
            repeat(neutralBatchesPerSample) {
                for (pose in poses) {
                    val skinned = AvatarBodyMesh.skinFor(pose, scratch)
                    val firstPos = skinned[0].positions[0]
                    checksum += firstPos
                    blackhole.consume(firstPos)
                }
            }
            neutralBatchSamplesNs[s] = System.nanoTime() - tNeutral0
        }

        // Phase 2: Non-neutral VisualParams.decode warmup + measurement
        repeat(250) {
            val morph = VisualParams.decode(nonNeutralParams)
            blackhole.consume(morph.vertexMorphs.jowls)
        }
        for (s in 0 until samples) {
            val tDecode0 = System.nanoTime()
            repeat(decodeBatchesPerSample * decodeOpsPerBatch) {
                val decoded = VisualParams.decode(nonNeutralParams)
                val morphSum = decoded.vertexMorphs.eyelashLength +
                    decoded.vertexMorphs.eyePop +
                    decoded.vertexMorphs.jowls
                checksum += morphSum
                blackhole.consume(morphSum)
            }
            decodeSamplesNs[s] = System.nanoTime() - tDecode0
        }

        // Phase 3: Morphed skinning warmup + measurement
        repeat(200) {
            for (pose in poses) {
                val skinned = AvatarBodyMesh.skinFor(pose, scratch, vertexMorphs)
                assertEquals(expectedFaceCount, skinned.size)
                blackhole.consume(skinned[0].positions[0])
            }
        }
        for (s in 0 until samples) {
            val tMorphed0 = System.nanoTime()
            repeat(morphedBatchesPerSample) {
                for (pose in poses) {
                    val skinned = AvatarBodyMesh.skinFor(pose, scratch, vertexMorphs)
                    val firstPos = skinned[0].positions[0]
                    checksum += firstPos
                    blackhole.consume(firstPos)
                }
            }
            morphedBatchSamplesNs[s] = System.nanoTime() - tMorphed0
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected finite skinning checksum", checksum.isFinite())
        assertTrue("Expected blackhole to consume skinned vertices", blackhole.consumedCount > 0L)
        assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)

        val allocSamples = 30
        BenchmarkReporter.recordAllocations(
            suite = "AvatarBodyMeshSkinningBenchmarkTest",
            metric = "skin_system_avatar_10_frames_alloc_bytes",
            sampleCount = allocSamples,
            warmupPasses = 5,
            maxAllowedBytes = 420_000L,
        ) {
            for (i in 0 until poses.size) {
                val skinned = AvatarBodyMesh.skinFor(poses[i], scratch)
                blackhole.consume(skinned[0].positions[0])
            }
        }
        BenchmarkReporter.recordAllocations(
            suite = "AvatarBodyMeshSkinningBenchmarkTest",
            metric = "skin_system_avatar_morphed_10_frames_alloc_bytes",
            sampleCount = allocSamples,
            warmupPasses = 5,
            maxAllowedBytes = 670_000L,
        ) {
            for (i in 0 until poses.size) {
                val skinned = AvatarBodyMesh.skinFor(poses[i], scratch, vertexMorphs)
                blackhole.consume(skinned[0].positions[0])
            }
        }

        BenchmarkReporter.recordNanos(
            suite = "AvatarBodyMeshSkinningBenchmarkTest",
            metric = "skin_system_avatar_10_frames",
            samplesNanos = neutralBatchSamplesNs,
            unit = "ms",
            scaleDivisor = 1_000_000.0 * neutralBatchesPerSample,
        )
        BenchmarkReporter.recordNanos(
            suite = "AvatarBodyMeshSkinningBenchmarkTest",
            metric = "decode_non_neutral_visual_params_100ops",
            samplesNanos = decodeSamplesNs,
            unit = "ms",
            scaleDivisor = 1_000_000.0 * decodeBatchesPerSample,
        )
        BenchmarkReporter.recordNanos(
            suite = "AvatarBodyMeshSkinningBenchmarkTest",
            metric = "skin_system_avatar_morphed_10_frames",
            samplesNanos = morphedBatchSamplesNs,
            unit = "ms",
            scaleDivisor = 1_000_000.0 * morphedBatchesPerSample,
        )
    }
}
