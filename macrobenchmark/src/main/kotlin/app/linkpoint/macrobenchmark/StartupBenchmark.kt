package app.linkpoint.macrobenchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Measures Linkpoint cold-start and warm-start latency (TTID and TTFD) against
 * the release-like profileable `benchmark` build.
 *
 * Run locally on a connected physical device:
 *   ./gradlew :macrobenchmark:connectedBenchmarkAndroidTest
 *
 * Run on the managed Pixel 6 API 34 ATD emulator (smoke/trend only):
 *   ./gradlew :macrobenchmark:pixel6Api34AtdBenchmarkAndroidTest \
 *     -Pandroid.testoptions.manageddevices.emulator.gpu=swiftshader_indirect \
 *     -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR
 */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {
    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun startupCold() {
        measureStartup(StartupMode.COLD)
    }

    @Test
    fun startupWarm() {
        measureStartup(StartupMode.WARM)
    }

    private fun measureStartup(mode: StartupMode) {
        val iterations = BenchmarkConfig.resolveIterations(BenchmarkConfig.DEFAULT_STARTUP_ITERATIONS)
        benchmarkRule.measureRepeated(
            packageName = BenchmarkConfig.TARGET_PACKAGE,
            metrics = listOf(StartupTimingMetric()),
            compilationMode = CompilationMode.None(),
            iterations = iterations,
            startupMode = mode,
            setupBlock = {
                pressHome()
            },
        ) {
            startActivityAndWait()
            assertTrue(
                "Expected Linkpoint login UI to render after ${mode.name} start",
                BenchmarkConfig.waitForLoginScreen(device),
            )
        }
    }
}
