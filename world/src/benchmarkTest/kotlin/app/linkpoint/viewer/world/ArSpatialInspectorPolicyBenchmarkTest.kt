package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic pure-JVM microbenchmark for [ArSpatialInspectorRenderer] tier-policy, shader
 * routing, and frame-rate cap helpers across device tiers, thermal headroom tiers, and power modes:
 * - [resolveArSpatialInspectorRenderProfile]
 * - [resolveArInspectorFaceShader]
 * - [resolveArInspectorFrameRateCap]
 */
class ArSpatialInspectorPolicyBenchmarkTest {
    @Test
    fun benchmarkArSpatialInspectorPolicyHelpers() {
        val tiers = DeviceTier.entries.toTypedArray()
        val thermalTiers = ThermalHeadroomTier.entries.toTypedArray()
        val gameModes = AndroidGameMode.entries.toTypedArray()
        val shaders = WorldRenderOptimization.FilamentFaceShader.entries.toTypedArray()
        val powerStates = arrayOf(
            DevicePowerState(),
            DevicePowerState(appBatterySaver = true),
            DevicePowerState(thermalThrottling = true),
            DevicePowerState(thermalHeadroom = 0.82f),
            DevicePowerState(gameMode = AndroidGameMode.BATTERY),
            DevicePowerState(gameMode = AndroidGameMode.PERFORMANCE, isCharging = true),
        )

        val highProfile = resolveArSpatialInspectorRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = true,
            batterySaverEnabled = false,
            thermalTier = ThermalHeadroomTier.NORMAL,
            gameMode = AndroidGameMode.STANDARD,
        )
        assertTrue("High-end normal profile should enable shadows", highProfile.shadowsEnabled)
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.BLEND_LIT,
            resolveArInspectorFaceShader(
                shader = WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT,
                allowScreenSpaceRefraction = false,
                allowLitBlend = true,
            ),
        )
        assertEquals(
            FrameRateCap.FPS_30,
            resolveArInspectorFrameRateCap(
                arModeActive = true,
                profile = highProfile,
                powerState = DevicePowerState(thermalThrottling = true),
            ),
        )

        val precomputedProfiles = ArrayList<ArSpatialInspectorRenderProfile>(tiers.size * thermalTiers.size * 2)
        for (tier in tiers) {
            for (thermal in thermalTiers) {
                precomputedProfiles += resolveArSpatialInspectorRenderProfile(
                    deviceTier = tier,
                    postProcessingSupported = true,
                    batterySaverEnabled = false,
                    thermalTier = thermal,
                    gameMode = AndroidGameMode.STANDARD,
                )
                precomputedProfiles += resolveArSpatialInspectorRenderProfile(
                    deviceTier = tier,
                    postProcessingSupported = false,
                    batterySaverEnabled = true,
                    thermalTier = thermal,
                    gameMode = AndroidGameMode.BATTERY,
                )
            }
        }

        fun runRenderProfileSweep(rounds: Int): Long {
            var acc = 0L
            for (r in 0 until rounds) {
                for (tier in tiers) {
                    for (postProc in 0..1) {
                        val pp = postProc == 1
                        for (battery in 0..1) {
                            val bs = battery == 1
                            for (thermal in thermalTiers) {
                                for (mode in gameModes) {
                                    val profile = resolveArSpatialInspectorRenderProfile(
                                        deviceTier = tier,
                                        postProcessingSupported = pp,
                                        batterySaverEnabled = bs,
                                        thermalTier = thermal,
                                        gameMode = mode,
                                    )
                                    acc += profile.shadowMapSize.toLong() +
                                        profile.ssaoQuality.ordinal.toLong() +
                                        profile.resolutionProfile.maxScale.toBits().toLong() +
                                        if (profile.capTo30Fps) 1L else 0L
                                }
                            }
                        }
                    }
                }
            }
            return acc
        }

        fun runShaderAndCapSweep(rounds: Int): Long {
            var acc = 0L
            for (r in 0 until rounds) {
                for (profile in precomputedProfiles) {
                    for (shader in shaders) {
                        val routed = resolveArInspectorFaceShader(
                            shader = shader,
                            allowScreenSpaceRefraction = profile.screenSpaceRefractionEnabled,
                            allowLitBlend = profile.allowLitBlend,
                        )
                        acc += routed.ordinal.toLong()
                    }
                    for (powerState in powerStates) {
                        val arCap = resolveArInspectorFrameRateCap(
                            arModeActive = true,
                            profile = profile,
                            powerState = powerState,
                        )
                        val orbitCap = resolveArInspectorFrameRateCap(
                            arModeActive = false,
                            profile = profile,
                            powerState = powerState,
                        )
                        acc += arCap.ordinal.toLong() + orbitCap.ordinal.toLong()
                    }
                }
            }
            return acc
        }

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        // Warmup JIT with matching batch sizes so C2 compiles before sampling
        repeat(40) {
            blackhole.consume(runRenderProfileSweep(rounds = 20))
            blackhole.consume(runShaderAndCapSweep(rounds = 80))
        }

        val samples = 35
        val profileNs = LongArray(samples)
        val shaderCapNs = LongArray(samples)

        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            val profileAcc = runRenderProfileSweep(rounds = 20)
            profileNs[s] = System.nanoTime() - t0
            blackhole.consume(profileAcc)

            val t1 = System.nanoTime()
            val shaderCapAcc = runShaderAndCapSweep(rounds = 80)
            shaderCapNs[s] = System.nanoTime() - t1
            blackhole.consume(shaderCapAcc)
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples * 2L)
        assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "ArSpatialInspectorPolicyBenchmarkTest",
            metric = "resolve_render_profile_3600_states",
            samplesNanos = profileNs,
        )
        BenchmarkReporter.recordNanos(
            suite = "ArSpatialInspectorPolicyBenchmarkTest",
            metric = "resolve_face_shader_and_fps_cap_batch",
            samplesNanos = shaderCapNs,
            unit = "us/pass",
            scaleDivisor = 1_000.0,
        )
    }
}
