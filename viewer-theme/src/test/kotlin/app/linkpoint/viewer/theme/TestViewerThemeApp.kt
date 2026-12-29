package app.linkpoint.viewer.theme

import android.app.Application
import app.linkpoint.core.TestResetRegistry

/**
 * Robolectric test [Application] for `:viewer-theme` unit tests.
 *
 * Drains [TestResetRegistry] during teardown so shared JVM workers stay clean under
 * `forkEvery = 300`.
 */
class TestViewerThemeApp : Application() {
    override fun onTerminate() {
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
