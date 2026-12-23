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
 * Primary benchmarks run with [CompilationMode.Partial] backed by
 * `app/src/main/baseline-prof.txt`, alongside a [CompilationMode.None] cold-start
 * smoke case for uncompiled comparison.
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
        measureStartup(StartupMode.COLD, CompilationMode.Partial())
    }

    @Test
    fun startupWarm() {
        measureStartup(StartupMode.WARM, CompilationMode.Partial())
    }

    @Test
    fun startupColdUncompiled() {
        measureStartup(StartupMode.COLD, CompilationMode.None())
    }

    private fun measureStartup(
        mode: StartupMode,
        compilationMode: CompilationMode,
    ) {
        val iterations = resolveStartupIterations(
            BenchmarkConfig.resolveIterations(BenchmarkConfig.DEFAULT_STARTUP_ITERATIONS),
        )
        benchmarkRule.measureRepeated(
            packageName = BenchmarkConfig.TARGET_PACKAGE,
            metrics = listOf(StartupTimingMetric()),
            compilationMode = compilationMode,
            iterations = iterations,
            startupMode = mode,
            setupBlock = {
                pressHome()
            },
        ) {
            startActivityAndWait { intent ->
                BenchmarkConfig.applyBenchmarkModeExtras(intent)
            }
            assertTrue(
                "Expected Linkpoint login UI to render after ${mode.name} start ($compilationMode)",
                BenchmarkConfig.waitForLoginScreen(device),
            )
        }
    }

    companion object {
        internal const val MIN_STARTUP_ITERATIONS = 5

        /**
         * Enforce at least [MIN_STARTUP_ITERATIONS] samples so CI runs passing
         * `linkpoint.benchmark.iterations=3` still satisfy `report_benchmarks.py`'s
         * `DEFAULT_MIN_SAMPLES = 5` floor with zero `insufficient_samples` warnings.
         */
        internal fun resolveStartupIterations(requestedIterations: Int): Int = requestedIterations.coerceAtLeast(MIN_STARTUP_ITERATIONS)
    }
}
