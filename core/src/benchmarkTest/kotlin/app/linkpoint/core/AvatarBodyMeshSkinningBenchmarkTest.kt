package app.linkpoint.core

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.AvatarMotionPose
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.MeshSkinner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM benchmark for [AvatarBodyMesh.skinFor] across deterministic posed avatar frames.
 */
class AvatarBodyMeshSkinningBenchmarkTest {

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

        // Verify bind faces and skinned output sanity before timing.
        val expectedFaceCount = AvatarBodyMesh.FACES.size
        val sanityFaces = AvatarBodyMesh.skinFor(poses.first(), scratch)
        assertEquals(expectedFaceCount, sanityFaces.size)
        assertTrue(sanityFaces.all { it.vertexCount > 20 })

        // Warmup JIT to steady-state compilation on the exact timed skinFor(pose, scratch) path.
        val warmupBlackhole = BenchmarkBlackhole()
        repeat(100) {
            for (pose in poses) {
                val skinned = AvatarBodyMesh.skinFor(pose, scratch)
                assertEquals(expectedFaceCount, skinned.size)
                warmupBlackhole.consume(skinned[0].positions[0])
            }
        }
        assertTrue("Expected warmup blackhole to consume skinned vertices", warmupBlackhole.flush() != 0L || warmupBlackhole.consumedCount > 0L)

        val samples = 80
        val batchSamplesNs = LongArray(samples)
        var checksum = 0f
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            for (pose in poses) {
                val skinned = AvatarBodyMesh.skinFor(pose, scratch)
                val firstPos = skinned[0].positions[0]
                checksum += firstPos
                blackhole.consume(firstPos)
            }
            batchSamplesNs[s] = System.nanoTime() - t0
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected finite skinning checksum", checksum.isFinite())
        assertTrue("Expected blackhole to consume skinned vertices", blackhole.consumedCount > 0L)
        assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)

        BenchmarkReporter.recordNanos(
            suite = "AvatarBodyMeshSkinningBenchmarkTest",
            metric = "skin_system_avatar_10_frames",
            samplesNanos = batchSamplesNs,
            unit = "ms",
        )
    }
}
