package app.linkpoint.macrobenchmark

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generates an ART Baseline Profile covering Linkpoint's critical user journeys:
 * cold launch to login screen, local region login, 3D viewport initialization,
 * PBR material + multi-LOD mesh streaming (`DENSE_PBR`), crowded rigged avatar
 * rendering (`CROWDED_AVATARS`), cross-region teleport churn (`TELEPORT_CHURN`),
 * OpenGL ES fallback rendering (`OPENGL_ES`), conditional Filament Vulkan rendering
 * (`FILAMENT_VULKAN` on physical hardware), and active camera pan.
 *
 * Run on a connected Android 13+ (API 33+) device or rooted/ATD emulator:
 *   ./gradlew :macrobenchmark:connectedBenchmarkAndroidTest \
 *     -Pandroid.testInstrumentationRunnerArguments.class=app.linkpoint.macrobenchmark.BaselineProfileGenerator
 *
 * Copy the resulting `*-baseline-prof.txt` output into `app/src/main/baseline-prof.txt`
 * so `androidx.profileinstaller` installs it in `release` and `benchmark` builds.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val baselineProfileRule = BaselineProfileRule()

    @Test
    fun generateBaselineProfile() {
        val isSoftwareEmulator = BenchmarkConfig.isSoftwareEmulatorBuild()
        val requireHardwareVulkan = BenchmarkConfig.resolveRequireHardwareVulkan()
        if (requireHardwareVulkan) {
            assertTrue(
                "Hardware Vulkan required (linkpoint.requireHardwareVulkan=true), " +
                    "but BaselineProfileGenerator is running on a software emulator",
                !isSoftwareEmulator,
            )
        }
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
                    "Expected Linkpoint login screen during baseline profile collection",
                    BenchmarkConfig.waitForLoginScreen(device),
                )
                assertTrue(
                    "Expected Linkpoint local region viewport during baseline profile collection",
                    BenchmarkConfig.loginToMockGridAndWaitForViewport(device),
                )
                BenchmarkConfig.performViewportCameraPan(device)

                exerciseLoopbackWorkload(
                    workload = BenchmarkWorkload.DENSE_PBR,
                    backend = BenchmarkBackend.FILAMENT,
                )
                exerciseLoopbackWorkload(
                    workload = BenchmarkWorkload.CROWDED_AVATARS,
                    backend = BenchmarkBackend.FILAMENT,
                )
                exerciseLoopbackWorkload(
                    workload = BenchmarkWorkload.TELEPORT_CHURN,
                    backend = BenchmarkBackend.FILAMENT,
                    triggerTeleport = true,
                )
                exerciseLoopbackWorkload(
                    workload = BenchmarkWorkload.DENSE_PBR,
                    backend = BenchmarkBackend.OPENGL_ES,
                )
                if (!isSoftwareEmulator) {
                    exerciseLoopbackWorkload(
                        workload = BenchmarkWorkload.DENSE_PBR,
                        backend = BenchmarkBackend.FILAMENT_VULKAN,
                    )
                }
            }
        } finally {
            BenchmarkConfig.forceStopTargetApp()
        }
    }

    private fun androidx.benchmark.macro.MacrobenchmarkScope.exerciseLoopbackWorkload(
        workload: BenchmarkWorkload,
        backend: BenchmarkBackend,
        triggerTeleport: Boolean = false,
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
                )
            }
            assertTrue(
                "Expected Linkpoint ${backend.argValue}/${workload.argValue} viewport during baseline profile collection " +
                    "(${server.diagnosticSummary()})",
                BenchmarkConfig.waitForViewport(device),
            )
            if (triggerTeleport && server.regions.size > 1) {
                BenchmarkConfig.triggerBenchmarkTeleport(device, server.regions[1].name)
            }
            BenchmarkConfig.performViewportCameraPan(device)
        }
    }
}
