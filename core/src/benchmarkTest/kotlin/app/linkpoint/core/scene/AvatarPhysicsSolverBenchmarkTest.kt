package app.linkpoint.core.scene

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * Deterministic JVM benchmark for [AvatarPhysicsSolver.stepInto] covering all 6 active
 * `WearableType.PHYSICS` spring-mass-damper channels under smooth chest and pelvis motion.
 */
class AvatarPhysicsSolverBenchmarkTest {

    @Test
    fun benchmarkStepIntoAllSixChannelsActive() {
        val profile = AvatarPhysicsProfile(
            breastBounce = AvatarPhysicsChannelParams(
                mass = 0.45f,
                gravity = 6.0f,
                drag = 2.0f,
                maxEffect = 1.6f,
                spring = 28.0f,
                gain = 32.0f,
                damping = 0.25f,
            ),
            breastCleavage = AvatarPhysicsChannelParams(
                mass = 0.45f,
                gravity = 6.0f,
                drag = 2.0f,
                maxEffect = 1.2f,
                spring = 24.0f,
                gain = 26.0f,
                damping = 0.28f,
            ),
            breastSway = AvatarPhysicsChannelParams(
                mass = 0.45f,
                gravity = 6.0f,
                drag = 2.0f,
                maxEffect = 1.3f,
                spring = 22.0f,
                gain = 28.0f,
                damping = 0.22f,
            ),
            bellyBounce = AvatarPhysicsChannelParams(
                mass = 0.60f,
                gravity = 4.5f,
                drag = 1.8f,
                maxEffect = 1.4f,
                spring = 20.0f,
                gain = 24.0f,
                damping = 0.30f,
            ),
            buttBounce = AvatarPhysicsChannelParams(
                mass = 0.55f,
                gravity = 5.0f,
                drag = 1.9f,
                maxEffect = 1.5f,
                spring = 25.0f,
                gain = 28.0f,
                damping = 0.26f,
            ),
            buttSway = AvatarPhysicsChannelParams(
                mass = 0.55f,
                gravity = 5.0f,
                drag = 1.9f,
                maxEffect = 1.1f,
                spring = 19.0f,
                gain = 24.0f,
                damping = 0.24f,
            ),
        )
        assertTrue("Expected all-channel physics profile to be active", profile.isActive)

        // Precompute a smooth cyclic walking/bouncing trajectory whose per-frame displacement
        // stays strictly below 0.15m (well below AvatarPhysicsSolver.TELEPORT_JUMP_DIST_SQ = 4.0f).
        val trajectorySteps = 128
        val chestPosX = FloatArray(trajectorySteps)
        val chestPosY = FloatArray(trajectorySteps)
        val chestPosZ = FloatArray(trajectorySteps)
        val chestRotX = FloatArray(trajectorySteps)
        val chestRotY = FloatArray(trajectorySteps)
        val chestRotZ = FloatArray(trajectorySteps)
        val chestRotW = FloatArray(trajectorySteps)
        val pelvisPosX = FloatArray(trajectorySteps)
        val pelvisPosY = FloatArray(trajectorySteps)
        val pelvisPosZ = FloatArray(trajectorySteps)
        val pelvisRotX = FloatArray(trajectorySteps)
        val pelvisRotY = FloatArray(trajectorySteps)
        val pelvisRotZ = FloatArray(trajectorySteps)
        val pelvisRotW = FloatArray(trajectorySteps)

        for (i in 0 until trajectorySteps) {
            val phase = (i.toDouble() * 2.0 * Math.PI / trajectorySteps).toFloat()
            val forward = sin(phase) * 0.45f
            val sway = cos(phase * 2f) * 0.14f
            val bounce = sin(phase * 2f) * 0.08f
            val yawHalf = sin(phase) * 0.18f
            val chestPitchHalf = cos(phase * 2f) * 0.05f

            pelvisPosX[i] = 128f + forward
            pelvisPosY[i] = 128f + sway
            pelvisPosZ[i] = 25.95f + bounce
            pelvisRotX[i] = 0f
            pelvisRotY[i] = 0f
            pelvisRotZ[i] = sin(yawHalf)
            pelvisRotW[i] = cos(yawHalf)

            chestPosX[i] = 128f + forward + sin(phase * 2f) * 0.03f
            chestPosY[i] = 128f + sway * 1.15f
            chestPosZ[i] = 26.35f + bounce * 1.10f
            val cy = cos(yawHalf)
            val sy = sin(yawHalf)
            val cp = cos(chestPitchHalf)
            val sp = sin(chestPitchHalf)
            chestRotX[i] = 0f
            chestRotY[i] = sp * cy
            chestRotZ[i] = cp * sy
            chestRotW[i] = cp * cy
        }

        val solver = AvatarPhysicsSolver()
        val workspace = AvatarPoseWorkspace()
        val dtSeconds = 1f / 30f
        val effectiveDetail = 1.0f
        val warmupIterations = 6_000
        val sampleCount = 40
        val stepsPerSample = 500
        var frameIndex = 0
        var sink = 0L

        repeat(warmupIterations) {
            val idx = frameIndex % trajectorySteps
            frameIndex++
            val active = solver.stepInto(
                profile = profile,
                dtSeconds = dtSeconds,
                effectiveDetail = effectiveDetail,
                chestPosX = chestPosX[idx],
                chestPosY = chestPosY[idx],
                chestPosZ = chestPosZ[idx],
                chestRotX = chestRotX[idx],
                chestRotY = chestRotY[idx],
                chestRotZ = chestRotZ[idx],
                chestRotW = chestRotW[idx],
                pelvisPosX = pelvisPosX[idx],
                pelvisPosY = pelvisPosY[idx],
                pelvisPosZ = pelvisPosZ[idx],
                pelvisRotX = pelvisRotX[idx],
                pelvisRotY = pelvisRotY[idx],
                pelvisRotZ = pelvisRotZ[idx],
                pelvisRotW = pelvisRotW[idx],
                workspace = workspace,
            )
            if (active) {
                sink += workspace.physicsOffsets[2].toBits().toLong()
            }
        }

        assertTrue("Expected workspace.hasPhysicsOffsets after warmup", workspace.hasPhysicsOffsets)
        assertTrue("Expected solver.hasActiveMotion() after warmup", solver.hasActiveMotion())
        for (ch in 0 until AvatarPhysicsSolver.CHANNEL_COUNT) {
            assertTrue(
                "Expected finite channel output for channel $ch",
                solver.channelOutput(ch).isFinite(),
            )
        }

        val samplesNanos = LongArray(sampleCount)
        for (s in 0 until sampleCount) {
            val start = System.nanoTime()
            var localSink = 0L
            for (b in 0 until stepsPerSample) {
                val idx = frameIndex % trajectorySteps
                frameIndex++
                val active = solver.stepInto(
                    profile = profile,
                    dtSeconds = dtSeconds,
                    effectiveDetail = effectiveDetail,
                    chestPosX = chestPosX[idx],
                    chestPosY = chestPosY[idx],
                    chestPosZ = chestPosZ[idx],
                    chestRotX = chestRotX[idx],
                    chestRotY = chestRotY[idx],
                    chestRotZ = chestRotZ[idx],
                    chestRotW = chestRotW[idx],
                    pelvisPosX = pelvisPosX[idx],
                    pelvisPosY = pelvisPosY[idx],
                    pelvisPosZ = pelvisPosZ[idx],
                    pelvisRotX = pelvisRotX[idx],
                    pelvisRotY = pelvisRotY[idx],
                    pelvisRotZ = pelvisRotZ[idx],
                    pelvisRotW = pelvisRotW[idx],
                    workspace = workspace,
                )
                if (active) {
                    localSink += workspace.physicsOffsets[(b % AvatarPoseWorkspace.PHYSICS_SLOT_COUNT) * 3 + 2]
                        .toBits()
                        .toLong()
                }
            }
            samplesNanos[s] = System.nanoTime() - start
            sink = sink xor localSink
        }

        val blackhole = BenchmarkBlackhole()
        blackhole.consume(sink)
        val _ = blackhole.flush()
        assertTrue(blackhole.consumedCount > 0L)
        assertTrue("Expected workspace.hasPhysicsOffsets after timed loop", workspace.hasPhysicsOffsets)

        BenchmarkReporter.recordAllocations(
            suite = "AvatarPhysicsSolverBenchmarkTest",
            metric = "step_6_channels_active_alloc_bytes",
            sampleCount = sampleCount,
            warmupPasses = 6,
            maxAllowedBytes = 0L,
        ) { pass ->
            val idx = (frameIndex + pass) % trajectorySteps
            val active = solver.stepInto(
                profile = profile,
                dtSeconds = dtSeconds,
                effectiveDetail = effectiveDetail,
                chestPosX = chestPosX[idx],
                chestPosY = chestPosY[idx],
                chestPosZ = chestPosZ[idx],
                chestRotX = chestRotX[idx],
                chestRotY = chestRotY[idx],
                chestRotZ = chestRotZ[idx],
                chestRotW = chestRotW[idx],
                pelvisPosX = pelvisPosX[idx],
                pelvisPosY = pelvisPosY[idx],
                pelvisPosZ = pelvisPosZ[idx],
                pelvisRotX = pelvisRotX[idx],
                pelvisRotY = pelvisRotY[idx],
                pelvisRotZ = pelvisRotZ[idx],
                pelvisRotW = pelvisRotW[idx],
                workspace = workspace,
            )
            blackhole.consume(if (active) workspace.physicsOffsets[2].toBits() else 0)
        }

        BenchmarkReporter.recordNanos(
            suite = "AvatarPhysicsSolverBenchmarkTest",
            metric = "step_6_channels_active",
            samplesNanos = samplesNanos,
            unit = "ms",
        )
    }
}
