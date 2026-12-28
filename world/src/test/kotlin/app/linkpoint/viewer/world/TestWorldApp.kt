package app.linkpoint.viewer.world

import android.app.Application
import app.linkpoint.core.TestResetRegistry

/**
 * Robolectric test [Application] for `:world` unit tests.
 *
 * Centralizes teardown of `:world` process-global singletons and drains [TestResetRegistry]
 * so worker JVMs stay isolated under `forkEvery = 300`.
 */
class TestWorldApp : Application() {
    override fun onTerminate() {
        runBestEffortTeardown { RenderBackendProbe.resetGpuRendererCacheForTests() }
        runBestEffortTeardown { MobileMaterialCompiler.resetForTests() }
        runBestEffortTeardown { NativeJ2kDecoder.resetTelemetry() }
        runBestEffortTeardown { TestResetRegistry.drain() }
        super.onTerminate()
    }

    private inline fun runBestEffortTeardown(action: () -> Unit) {
        try {
            action()
        } catch (_: Throwable) {
            // Best-effort cleanup during Robolectric teardown.
        }
    }
}
