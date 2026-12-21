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
 * rendering (`CROWDED_AVATARS`), and active camera pan.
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
            }
        } finally {
            BenchmarkConfig.forceStopTargetApp()
        }
    }

    private fun androidx.benchmark.macro.MacrobenchmarkScope.exerciseLoopbackWorkload(
        workload: BenchmarkWorkload,
        backend: BenchmarkBackend,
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
                "Expected Linkpoint ${workload.argValue} viewport during baseline profile collection " +
                    "(${server.diagnosticSummary()})",
                BenchmarkConfig.waitForViewport(device),
            )
            BenchmarkConfig.performViewportCameraPan(device)
        }
    }
}
