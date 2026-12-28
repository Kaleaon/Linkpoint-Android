package app.linkpoint.viewer.world

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.FlexiScratchBuffers
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

/**
 * Deterministic pure-JVM microbenchmark for [FilamentFlexiStepper.step], measuring per-frame
 * visibility/distance gating, flexible prim vertex deformation, and bounding-box aggregation
 * across 48 flexible prims.
 */
class FlexiStepperBenchmarkTest {
    private class FakeFlexiDrawable(
        val baseFaces: List<MeshFace>,
        val faceSlots: List<Int>,
        val worldCenterPos: Vec3,
        val worldCenterRot: Quat,
        val worldHalfExtents: Vec3,
        val scale: Vec3,
        var boundsChecksum: Long = 0L,
    )

    @Test
    fun benchmarkFlexiStepperDeformation() {
        val scene = SceneStore()
        val flexIds = LinkedHashSet<Long>(48)
        val drawn = HashMap<Long, FakeFlexiDrawable>(48)
        val baseMesh = PrimVolume.build(PrimParams(), detail = 8).faces
        val faceSlots = List(baseMesh.size) { it }

        for (i in 0 until 48) {
            val localId = 4_000L + i.toLong()
            val angle = -0.6f + (i % 12) * 0.1f
            val dist = 6f + (i / 12) * 5f
            val pos = Vec3(128f + sin(angle) * dist, 128f + cos(angle) * dist, 25f + (i % 3) * 0.5f)
            val scale = Vec3(0.4f, 0.4f, 2.2f)
            val flex = FlexibleParams(
                softness = 2 + (i % 2),
                gravity = 0.4f,
                drag = 2.0f,
                wind = 1.2f,
                tension = 1.5f,
            )
            scene.putForTest(
                SimObject(
                    localId = localId,
                    fullId = UUID(0x9100L, localId),
                    pcode = PCode.PRIM,
                    position = pos,
                    rotation = Quat.IDENTITY,
                    scale = scale,
                    params = PrimParams(),
                    flexible = flex,
                ),
            )
            val _ = flexIds.add(localId)
            drawn[localId] = FakeFlexiDrawable(
                baseFaces = baseMesh,
                faceSlots = faceSlots,
                worldCenterPos = pos,
                worldCenterRot = Quat.IDENTITY,
                worldHalfExtents = Vec3(scale.x * 0.5f, scale.y * 0.5f, scale.z * 0.5f),
                scale = scale,
            )
        }

        val camPos = floatArrayOf(128f, 124f, 26f)
        val frustumCuller = FrustumCuller.fromCamera(
            pose = CameraPose(
                eye = Vec3(camPos[0], camPos[1], camPos[2]),
                center = Vec3(128f, 148f, 25f),
                up = Vec3(0f, 0f, 1f),
                fovYDegrees = 60f,
            ),
            aspect = 16f / 9f,
            near = 0.25f,
            far = 128f,
        )
        val scratch = FlexiScratchBuffers()
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        var frameCounter = 0L
        fun runFlexiStepBatch(frames: Int): Long {
            var acc = 0L
            for (f in 0 until frames) {
                val frameIdx = frameCounter++
                val updated = FilamentFlexiStepper.step(
                    flexDrawnIds = flexIds,
                    drawn = drawn,
                    scene = scene,
                    elapsedSeconds = frameIdx * (1f / 60f),
                    camPos = camPos,
                    frustumCuller = frustumCuller,
                    frameIndex = frameIdx,
                    stepDivisor = 1,
                    scratch = scratch,
                    baseFlexMeshOf = { it.baseFaces },
                    facesOf = { it.faceSlots },
                    worldCenterPosOf = { it.worldCenterPos },
                    worldCenterRotOf = { it.worldCenterRot },
                    worldHalfExtentsOf = { it.worldHalfExtents },
                    scaleOf = { it.scale },
                    updateFaceVertices = { _, written, positions, _, _, _, outBounds ->
                        if (written <= 0) {
                            false
                        } else {
                            outBounds[0] = positions[0]
                            outBounds[1] = positions[1]
                            outBounds[2] = positions[2]
                            val last = (written - 1) * 3
                            outBounds[3] = positions[last]
                            outBounds[4] = positions[last + 1]
                            outBounds[5] = positions[last + 2]
                            true
                        }
                    },
                    onObjectBoundsUpdated = { d, minX, minY, minZ, maxX, maxY, maxZ ->
                        d.boundsChecksum = minX.toBits().toLong() xor
                            minY.toBits().toLong() xor
                            minZ.toBits().toLong() xor
                            maxX.toBits().toLong() xor
                            maxY.toBits().toLong() xor
                            maxZ.toBits().toLong()
                        acc += d.boundsChecksum
                    },
                )
                acc += updated.toLong()
            }
            return acc
        }

        // Sanity check that flexi prims are actually stepped.
        val sanityAcc = runFlexiStepBatch(frames = 1)
        assertNotEquals("Expected non-zero flexi step checksum", 0L, sanityAcc)

        // Warmup JIT thoroughly so HotSpot C2 compilation settles before timed sampling.
        repeat(40) {
            blackhole.consume(runFlexiStepBatch(frames = 10))
        }

        val samples = 45
        val batchesPerSample = 4
        val stepSamplesNs = LongArray(samples)
        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            val acc = runFlexiStepBatch(frames = 10 * batchesPerSample)
            stepSamplesNs[s] = System.nanoTime() - t0
            blackhole.consume(acc)
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples.toLong())
        assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "FlexiStepperBenchmarkTest",
            metric = "step_48_flexi_prims_10_frames",
            samplesNanos = stepSamplesNs,
            scaleDivisor = 1_000_000.0 * batchesPerSample,
        )
    }
}
