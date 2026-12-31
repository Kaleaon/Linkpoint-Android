package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureAnimParams
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedTextureAnimPolicy
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

/**
 * Deterministic pure-JVM microbenchmark for [SharedTextureAnimPolicy] and
 * [FilamentTextureAnimStepper.step], measuring per-frame cadence/distance culling policy
 * evaluation and UV stepping across 64 multi-face animated prims.
 */
class TextureAnimStepperBenchmarkTest {

    private class FakeAnimatedDrawable(
        val faceIndices: IntArray,
        val appearances: List<FaceAppearance>,
        val worldCenterPos: Vec3,
        val worldCenterRot: Quat,
        val worldHalfExtents: Vec3,
    ) {
        val appliedUvCache: FloatArray = FilamentTextureAnimStepper.createAppliedUvCache(faceIndices.size)
        var checksum: Long = 0L
    }

    @Test
    fun benchmarkTextureAnimPolicyAndFilamentStepper() {
        val scene = SceneStore()
        val animIds = ArrayList<Long>(64)
        val drawn = HashMap<Long, FakeAnimatedDrawable>(64)
        val defaultAppearance = FaceAppearance(
            textureId = FaceAppearance.NULL_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            offsetU = 0f,
            offsetV = 0f,
            rotation = 0f,
        )
        val faceIndices = intArrayOf(0, 1, 2, 3)
        val appearances = List(faceIndices.size) { idx ->
            defaultAppearance.copy(
                repeatU = 1f + idx * 0.25f,
                repeatV = 1f + idx * 0.125f,
            )
        }

        val centers = Array(256) { i ->
            val angle = -0.8f + (i % 16) * 0.1f
            val dist = 6f + (i / 16) * 8f
            Vec3(128f + sin(angle) * dist, 128f + cos(angle) * dist, 25f + (i % 4) * 0.5f)
        }
        val halfExtents = Vec3(0.75f, 0.75f, 0.75f)

        for (i in 0 until 64) {
            val localId = 12_000L + i.toLong()
            val pos = centers[i]
            val mode = when (i % 3) {
                0 -> TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.SMOOTH
                1 -> TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.ROTATE or TextureAnimParams.SMOOTH
                else -> TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.PING_PONG
            }
            val anim = TextureAnimParams(
                mode = mode,
                face = TextureAnimParams.ALL_SIDES,
                sizeX = 4,
                sizeY = 4,
                start = 0f,
                length = 16f,
                rate = 2.0f + (i % 5) * 0.5f,
            )
            scene.putForTest(
                SimObject(
                    localId = localId,
                    fullId = UUID(0x9200L, localId),
                    pcode = PCode.PRIM,
                    position = pos,
                    rotation = Quat.IDENTITY,
                    scale = Vec3(1.5f, 1.5f, 1.5f),
                    params = PrimParams(),
                    textureAnim = anim,
                ),
            )
            val _ = animIds.add(localId)
            drawn[localId] = FakeAnimatedDrawable(
                faceIndices = faceIndices,
                appearances = appearances,
                worldCenterPos = pos,
                worldCenterRot = Quat.IDENTITY,
                worldHalfExtents = halfExtents,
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
        val uvScratch = FloatArray(TextureAnimParams.UV_SCRATCH_SIZE)
        val budgetTiers = AdaptiveFrameGovernor.BudgetTier.entries
        val deviceTiers = DeviceTier.entries
        val blackhole = BenchmarkBlackhole()
        val initialState = blackhole.flush()

        fun runPolicyPass(frames: Int): Long {
            var acc = 0L
            for (frame in 0 until frames) {
                val tier = budgetTiers[frame % budgetTiers.size]
                val devTier = deviceTiers[(frame / 3) % deviceTiers.size]
                val divisor = SharedTextureAnimPolicy.resolveWorldStepDivisor(
                    tier = tier,
                    batterySaverEnabled = (frame and 15) == 0,
                    thermalPressure = if ((frame and 7) == 0) ThermalPressure.THROTTLING else ThermalPressure.NONE,
                    deviceTier = devTier,
                )
                val maxDist = SharedTextureAnimPolicy.resolveMaxDistanceMeters(
                    effectiveDrawDistanceMeters = 128f,
                    tier = tier,
                    batterySaverEnabled = (frame and 15) == 0,
                    deviceTier = devTier,
                )
                for (i in centers.indices) {
                    val localId = 12_000L + i.toLong()
                    if (SharedTextureAnimPolicy.shouldStepOnFrame(localId, frame.toLong(), divisor) &&
                        SharedTextureAnimPolicy.isWithinDistance(
                            center = centers[i],
                            halfExtents = halfExtents,
                            camX = camPos[0],
                            camY = camPos[1],
                            camZ = camPos[2],
                            maxDistanceMeters = maxDist,
                        )
                    ) {
                        acc += localId
                    }
                }
            }
            return acc
        }

        var frameCounter = 0L
        fun runStepperPass(frames: Int): Long {
            var acc = 0L
            val maxDist = SharedTextureAnimPolicy.resolveMaxDistanceMeters(
                effectiveDrawDistanceMeters = 128f,
                tier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            )
            val divisor = SharedTextureAnimPolicy.resolveWorldStepDivisor(
                tier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            )
            for (f in 0 until frames) {
                val frameIdx = frameCounter++
                val updated = FilamentTextureAnimStepper.step(
                    texAnimDrawnIds = animIds,
                    drawn = drawn,
                    scene = scene,
                    elapsedSeconds = frameIdx * (1f / 60f),
                    frustumCuller = frustumCuller,
                    uvScratch = uvScratch,
                    defaultAppearance = defaultAppearance,
                    faceCountOf = { it.faceIndices.size },
                    faceIndexOf = { d, slot -> d.faceIndices[slot] },
                    appearanceOf = { d, slot -> d.appearances[slot] },
                    worldCenterPosOf = { it.worldCenterPos },
                    worldCenterRotOf = { it.worldCenterRot },
                    worldHalfExtentsOf = { it.worldHalfExtents },
                    ensureAppliedUvCacheOf = { it.appliedUvCache },
                    applyFaceUv = { d, _, ru, rv, ou, ov, rot ->
                        val bits = ru.toBits().toLong() xor
                            rv.toBits().toLong() xor
                            ou.toBits().toLong() xor
                            ov.toBits().toLong() xor
                            rot.toBits().toLong()
                        d.checksum = d.checksum xor bits
                        acc += bits
                        true
                    },
                    camPos = camPos,
                    frameIndex = frameIdx,
                    stepDivisor = divisor,
                    maxDistanceMeters = maxDist,
                )
                acc += updated.toLong()
            }
            return acc
        }

        val sanityPolicy = runPolicyPass(frames = 60)
        val sanityStepper = runStepperPass(frames = 20)
        assertNotEquals("Expected non-zero policy checksum", 0L, sanityPolicy)
        assertNotEquals("Expected non-zero texture anim stepper checksum", 0L, sanityStepper)

        repeat(40) {
            blackhole.consume(runPolicyPass(frames = 30))
            blackhole.consume(runStepperPass(frames = 10))
        }

        val samples = 45
        val batchesPerSample = 4
        val policySamplesNs = LongArray(samples)
        val stepperSamplesNs = LongArray(samples)
        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            var acc0 = 0L
            repeat(batchesPerSample) {
                acc0 = acc0 xor runPolicyPass(frames = 60)
            }
            policySamplesNs[s] = System.nanoTime() - t0
            blackhole.consume(acc0)

            val t1 = System.nanoTime()
            var acc1 = 0L
            repeat(batchesPerSample) {
                acc1 = acc1 xor runStepperPass(frames = 20)
            }
            stepperSamplesNs[s] = System.nanoTime() - t1
            blackhole.consume(acc1)
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= (samples * 2).toLong())
        assertNotEquals("Blackhole accumulator should advance", initialState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "TextureAnimStepperBenchmarkTest",
            metric = "policy_cadence_and_distance_cull_256_prims_60_frames",
            samplesNanos = policySamplesNs,
            scaleDivisor = 1_000_000.0 * batchesPerSample,
        )
        BenchmarkReporter.recordNanos(
            suite = "TextureAnimStepperBenchmarkTest",
            metric = "step_64_animated_prims_20_frames",
            samplesNanos = stepperSamplesNs,
            scaleDivisor = 1_000_000.0 * batchesPerSample,
        )
    }
}
