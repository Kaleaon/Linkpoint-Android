package app.linkpoint.macrobenchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Measures Compose login UI and Filament 3D viewport camera-pan frame pacing
 * (P50, P90, P95, P99 frame durations and overruns) using [FrameTimingMetric].
 *
 * When benchmarking against an external `:mockgrid` instance on a developer machine:
 *   1. `./gradlew :mockgrid:run --args="127.0.0.1"` (with `adb reverse tcp:9000 tcp:9000`
 *      and `adb reverse tcp:9001 tcp:9001` for USB devices, or `--args="10.0.2.2"` on emulator).
 *   2. `./gradlew :macrobenchmark:connectedBenchmarkAndroidTest`
 */
@RunWith(AndroidJUnit4::class)
class FrameTimingBenchmark {
    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun loginScreenFrameTiming() {
        val iterations = BenchmarkConfig.resolveIterations(BenchmarkConfig.DEFAULT_FRAME_ITERATIONS)
        benchmarkRule.measureRepeated(
            packageName = BenchmarkConfig.TARGET_PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.None(),
            iterations = iterations,
            startupMode = StartupMode.WARM,
            setupBlock = {
                pressHome()
                startActivityAndWait()
                assertTrue(
                    "Expected Linkpoint login screen to appear before measuring frame timing",
                    BenchmarkConfig.waitForLoginScreen(device),
                )
            },
        ) {
            val gridSelector = device.findObject(By.res(BenchmarkConfig.TAG_LOGIN_GRID_SELECTOR))
            if (gridSelector != null) {
                gridSelector.click()
                device.waitForIdle()
                val _ = device.pressBack()
                device.waitForIdle()
            }
            val nameInput = device.findObject(By.res(BenchmarkConfig.TAG_LOGIN_NAME_INPUT))
            if (nameInput != null) {
                nameInput.click()
                nameInput.text = BenchmarkConfig.resolveAvatarName()
                device.waitForIdle()
            }
            val scrollable = device.findObject(By.scrollable(true))
            if (scrollable != null) {
                scrollable.setGestureMargin(device.displayWidth / 5)
                val _ = scrollable.fling(Direction.DOWN)
                device.waitForIdle()
                val _ = scrollable.fling(Direction.UP)
                device.waitForIdle()
            }
        }
    }

    @Test
    fun mockGridViewportCameraPanFrameTiming() {
        val iterations = BenchmarkConfig.resolveIterations(BenchmarkConfig.DEFAULT_FRAME_ITERATIONS)
        benchmarkRule.measureRepeated(
            packageName = BenchmarkConfig.TARGET_PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.None(),
            iterations = iterations,
            startupMode = StartupMode.WARM,
            setupBlock = {
                pressHome()
                startActivityAndWait()
                assertTrue(
                    "Expected Linkpoint to connect to MockGrid and render world_surface_view",
                    BenchmarkConfig.loginToMockGridAndWaitForViewport(device),
                )
            },
        ) {
            BenchmarkConfig.performViewportCameraPan(device)
        }
    }
}
