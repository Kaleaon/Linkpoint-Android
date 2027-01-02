package app.linkpoint.macrobenchmark

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generates split ART Startup and Baseline Profiles covering Linkpoint's critical user journeys:
 * - [generateStartupProfile] (`includeInStartupProfile = true`): cold launch to the login screen.
 * - [generateBaselineProfile] (`includeInStartupProfile = false`): local region login, 3D viewport
 *   initialization, PBR material + multi-LOD mesh streaming (`DENSE_PBR`), crowded rigged avatar
 *   rendering (`CROWDED_AVATARS`), sparse baseline (`SPARSE_BASELINE`), cross-region teleport
 *   churn (`TELEPORT_CHURN`), combined heavy-scene streaming (`HEAVY_COMBINED`), and seamless
 *   border crossing (`REGION_CROSSING`) across Filament OpenGL ES, standalone OpenGL ES, and
 *   hardware-gated Filament Vulkan.
 *
 * Run on a connected Android 13+ (API 33+) device or rooted/ATD emulator:
 *   ./gradlew :macrobenchmark:connectedBenchmarkAndroidTest \
 *     -Pandroid.testInstrumentationRunnerArguments.class=app.linkpoint.macrobenchmark.BaselineProfileGenerator
 *
 * Promote the resulting `*generateBaselineProfile*baseline-prof.txt` into
 * `app/src/main/baseline-prof.txt` and `*generateStartupProfile*startup-prof.txt` into
 * `app/src/main/startup-prof.txt` so `androidx.profileinstaller` installs them in `release`
 * and `benchmark` builds.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val baselineProfileRule = BaselineProfileRule()

    @Test
    fun generateStartupProfile() {
        try {
            baselineProfileRule.collect(
                packageName = BenchmarkConfig.TARGET_PACKAGE,
                includeInStartupProfile = true,
            ) {
                BenchmarkConfig.grantNotificationPermission(device)
                pressHome()
                startActivityAndWait { intent ->
                    BenchmarkConfig.applyBenchmarkModeExtras(intent)
                }
                assertTrue(
                    "Expected Linkpoint login screen during startup profile collection",
                    BenchmarkConfig.waitForLoginScreen(device),
                )
            }
        } finally {
            BenchmarkConfig.forceStopTargetApp()
        }
    }

    @Test
    fun generateBaselineProfile() {
        val probe = BenchmarkConfig.probeHardwareVulkan11Support(
            InstrumentationRegistry.getInstrumentation().targetContext,
        )
        val hardwareVulkanSupported = probe.isHardwareVulkan11Supported
        if (BenchmarkConfig.resolveRequireHardwareVulkan()) {
            assertTrue(
                "Hardware Vulkan required (linkpoint.requireHardwareVulkan=true), " +
                    "but BaselineProfileGenerator is running on a software emulator",
                !probe.isSoftwareEmulator,
            )
            assertTrue(
                "Hardware Vulkan required (linkpoint.requireHardwareVulkan=true), " +
                    "but hardware Vulkan 1.1+ is unavailable or denylisted " +
                    "(vulkan11=${probe.isVulkan11OrHigher}, hwLevel=${probe.hardwareLevel}, " +
                    "denylisted=${probe.isDenylisted}, model=${probe.deviceModel}, board=${probe.board})",
                hardwareVulkanSupported,
            )
        }
        val loopbackWorkloads = LOOPBACK_WORKLOADS
        try {
            baselineProfileRule.collect(
                packageName = BenchmarkConfig.TARGET_PACKAGE,
                includeInStartupProfile = false,
            ) {
                BenchmarkConfig.grantNotificationPermission(device)
                pressHome()
                startActivityAndWait { intent ->
                    BenchmarkConfig.applyBenchmarkModeExtras(intent)
                }
                assertTrue(
                    "Expected Linkpoint login screen during baseline profile collection",
                    BenchmarkConfig.waitForLoginScreen(device),
                )
                assertTrue(
                    "Expected Linkpoint local region viewport during baseline profile collection",
                    BenchmarkConfig.loginToMockGridAndWaitForViewport(device),
                )
                BenchmarkConfig.performViewportCameraPan(device)

                for (workload in loopbackWorkloads) {
                    exerciseLoopbackWorkload(
                        workload = workload,
                        backend = BenchmarkBackend.FILAMENT,
                        filamentApi = BenchmarkFilamentApi.OPENGL_ES,
                    )
                }
                for (workload in loopbackWorkloads) {
                    exerciseLoopbackWorkload(
                        workload = workload,
                        backend = BenchmarkBackend.OPENGL_ES,
                    )
                }
                if (hardwareVulkanSupported) {
                    for (workload in loopbackWorkloads) {
                        exerciseLoopbackWorkload(
                            workload = workload,
                            backend = BenchmarkBackend.FILAMENT,
                            filamentApi = BenchmarkFilamentApi.VULKAN,
                        )
                    }
                }
            }
        } finally {
            BenchmarkConfig.forceStopTargetApp()
        }
    }

    private fun androidx.benchmark.macro.MacrobenchmarkScope.exerciseLoopbackWorkload(
        workload: BenchmarkWorkload,
        backend: BenchmarkBackend,
        filamentApi: BenchmarkFilamentApi = BenchmarkFilamentApi.AUTO,
    ) {
        BenchmarkConfig.forceStopTargetApp()
        BenchmarkWorkloadServer(workload = workload).start().use { server ->
            pressHome()
            startActivityAndWait { intent ->
                BenchmarkConfig.applyBenchmarkExtras(
                    intent = intent,
                    backend = backend,
                    workload = workload,
                    loginUrl = server.loginUrl,
                    filamentApi = filamentApi,
                )
            }
            val backendLabel = if (backend == BenchmarkBackend.FILAMENT) {
                "${backend.argValue}-${filamentApi.argValue}"
            } else {
                backend.argValue
            }
            assertTrue(
                "Expected Linkpoint $backendLabel/${workload.argValue} viewport during baseline profile collection " +
                    "(${server.diagnosticSummary()})",
                BenchmarkConfig.waitForViewport(device),
            )
            if (workload == BenchmarkWorkload.TELEPORT_CHURN && server.regions.size > 1) {
                BenchmarkConfig.triggerBenchmarkTeleport(device, server.regions[1].name)
            } else if (workload == BenchmarkWorkload.REGION_CROSSING && server.regions.size > 1) {
                val sourceRegionIndex = server.activeRegion.index
                val targetRegionIndex = (sourceRegionIndex + 1) % server.regions.size
                server.enableNeighbourSimulator(
                    targetRegionIndex = targetRegionIndex,
                    sourceRegionIndex = sourceRegionIndex,
                )
                assertTrue(
                    "Expected child circuit pre-warm via EnableSimulator for region $targetRegionIndex " +
                        "during $backendLabel/${workload.argValue} baseline profile collection " +
                        "(${server.diagnosticSummary()})",
                    server.waitForChildCircuitPrewarm(targetRegionIndex),
                )
                val prevSeedCount = server.seedRequestCount
                val prevCompletedCrossings = server.completedRegionCrossingCount
                server.triggerRegionCrossing(
                    targetRegionIndex = targetRegionIndex,
                    sourceRegionIndex = sourceRegionIndex,
                )
                assertTrue(
                    "Expected CrossedRegion handoff to region $targetRegionIndex " +
                        "during $backendLabel/${workload.argValue} baseline profile collection " +
                        "(active=${server.activeRegion.index}, seed=${server.seedRequestCount}/${prevSeedCount + 1}, " +
                        "crossings=${server.completedRegionCrossingCount}/${prevCompletedCrossings + 1}, " +
                        "${server.diagnosticSummary()})",
                    server.waitForRegionCrossingTransition(
                        expectedRegionIndex = targetRegionIndex,
                        minSeedCount = prevSeedCount + 1,
                        minCompletedCrossings = prevCompletedCrossings + 1,
                    ),
                )
            }
            BenchmarkConfig.performViewportCameraPan(device)
        }
    }

    companion object {
        internal val LOOPBACK_WORKLOADS: List<BenchmarkWorkload> = listOf(
            BenchmarkWorkload.DENSE_PBR,
            BenchmarkWorkload.CROWDED_AVATARS,
            BenchmarkWorkload.SPARSE_BASELINE,
            BenchmarkWorkload.TELEPORT_CHURN,
            BenchmarkWorkload.HEAVY_COMBINED,
            BenchmarkWorkload.REGION_CROSSING,
        )
    }
}
